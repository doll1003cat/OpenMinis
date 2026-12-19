package com.openminis.app.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-hunyuan-stable-prefix-id] Who receives the stable prefix identifiers,
 * and with what value.
 *
 * The behaviour is opt-in by host: only WorkBuddy reverse-proxy gateways get
 * `X-Conversation-ID` / `X-Session-ID` and a session-anchored prompt_cache_key.
 * Every other provider is byte-for-byte unchanged. Two silent failure modes
 * are pinned: leaking the id to a lookalike host, and emitting a draft
 * placeholder that flips to a real UUID after the first turn (cache never hits).
 */
class StablePrefixIdHeaderTest {

    private val SID = "3f2a1c7e-9b04-4d55-8e21-0a7c6f5b3d19"

    // ── Host gating: only opted-in gateways ────────────────────────────────

    @Test
    fun `workbuddy gateway hosts are matched`() {
        assertTrue(StablePrefixIdHeader.matches("https://wb-gateway.bug177155.workers.dev/v1"))
        assertTrue(StablePrefixIdHeader.matches("https://wb-gateway-6503.bug177155.workers.dev/v1"))
        assertTrue(StablePrefixIdHeader.matches("https://wb-gateway-exp.markyuan444.workers.dev"))
    }

    @Test
    fun `lookalike hosts are not matched`() {
        assertFalse(StablePrefixIdHeader.matches("https://bug177155.workers.dev.evil.example.com/v1"))
        assertFalse(StablePrefixIdHeader.matches("https://not-bug177155.workers.dev/v1"))
        assertFalse(StablePrefixIdHeader.matches("https://relay.example.com/bug177155.workers.dev/v1"))
    }

    @Test
    fun `ordinary providers are not matched`() {
        for (url in listOf(
            "https://api.openai.com/v1",
            "https://api.deepseek.com/v1",
            "https://opencode.ai/zen/go/v1",
            "http://192.168.1.10:11434/v1",
        )) {
            assertFalse("ordinary provider must not match: $url", StablePrefixIdHeader.matches(url))
        }
    }

    // ── Value shape ─────────────────────────────────────────────────────────

    @Test
    fun `value is the persisted uuid in 32 hex`() {
        assertEquals("3f2a1c7e9b044d558e210a7c6f5b3d19", StablePrefixIdHeader.value(SID))
    }

    @Test
    fun `draft and empty ids emit no value`() {
        assertEquals(null, StablePrefixIdHeader.value(null))
        assertEquals(null, StablePrefixIdHeader.value(""))
        assertEquals(null, StablePrefixIdHeader.value("  "))
        assertEquals(null, StablePrefixIdHeader.value("__new__a1b2"))
        assertEquals(null, StablePrefixIdHeader.value("__new__a1b2__fld__work"))
    }

    // ── headersFor composes gate + value ────────────────────────────────────

    @Test
    fun `headers only for matched host with persisted id`() {
        val h = StablePrefixIdHeader.headersFor("https://wb-gateway.bug177155.workers.dev/v1", SID)
        assertEquals("3f2a1c7e9b044d558e210a7c6f5b3d19", h[StablePrefixIdHeader.CONVERSATION_ID])
        assertEquals(h[StablePrefixIdHeader.CONVERSATION_ID], h[StablePrefixIdHeader.SESSION_ID])
    }

    @Test
    fun `no headers for non-matching host even with a valid id`() {
        assertTrue(StablePrefixIdHeader.headersFor("https://api.openai.com/v1", SID).isEmpty())
    }

    @Test
    fun `no headers for draft id even on a matched host`() {
        assertTrue(StablePrefixIdHeader.headersFor("https://wb-gateway.bug177155.workers.dev/v1", "__new__x").isEmpty())
    }

    // ── Red-team regressions ────────────────────────────────────────────────

    @Test
    fun `bare gateway domain is matched, not only subdomains`() {
        assertTrue(StablePrefixIdHeader.matches("https://bug177155.workers.dev/v1"))
        assertTrue(StablePrefixIdHeader.matches("https://markyuan444.workers.dev"))
    }

    @Test
    fun `openrouter and other fixed-base providers never match (B2)`() {
        for (url in listOf(
            "https://openrouter.ai/api/v1",
            "https://api.x.ai/v1",
            "https://api.githubcopilot.com/v1",
        )) assertFalse("fixed-base provider must not match: $url", StablePrefixIdHeader.matches(url))
    }

    @Test
    fun `userinfo spoof does not match (L1)`() {
        assertFalse(StablePrefixIdHeader.matches("https://bug177155.workers.dev@evil.com/v1"))
        assertFalse(StablePrefixIdHeader.matches("https://evil.com@bug177155.workers.dev/v1"))
    }

    @Test
    fun `malformed ids emit no value (H7)`() {
        assertEquals(null, StablePrefixIdHeader.value("not-a-uuid"))
        assertEquals(null, StablePrefixIdHeader.value("3f2a1c7e9b044d558e210a7c6f5b3d1")) // 31 hex
        assertEquals(null, StablePrefixIdHeader.value("zzzzzzzz-zzzz-zzzz-zzzz-zzzzzzzzzzzz"))
    }

    @Test
    fun `already stripped 32-hex is accepted`() {
        assertEquals("3f2a1c7e9b044d558e210a7c6f5b3d19", StablePrefixIdHeader.value("3f2a1c7e9b044d558e210a7c6f5b3d19"))
    }

    @Test
    fun `header value equals body key source for a valid id`() {
        // Both body prompt_cache_key and the headers read value(sessionId).
        val h = StablePrefixIdHeader.headersFor("https://bug177155.workers.dev/v1", SID)
        assertEquals(StablePrefixIdHeader.value(SID), h[StablePrefixIdHeader.CONVERSATION_ID])
    }
}
