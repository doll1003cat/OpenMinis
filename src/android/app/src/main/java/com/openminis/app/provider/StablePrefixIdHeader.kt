package com.openminis.app.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * [T-hunyuan-stable-prefix-id] Attach a stable, per-conversation prefix
 * identifier to requests bound for a WorkBuddy reverse-proxy gateway.
 *
 * Why gated on the host:
 *   The upstream prompt cache is keyed by a conversation identifier. Without
 *   one, every turn is a fresh cache entry and hy-family models never hit the
 *   prefix cache (measured 0% → 95%+ when the three conversation headers are
 *   present). The identifier is derived from the persisted conversation UUID,
 *   so it is stable across turns, model switches, retries and — critically —
 *   context compaction, which rewrites the first user message and therefore
 *   breaks any key derived from message content.
 *
 *   Sending this to every user-configured endpoint would hand a stable
 *   per-conversation identifier to third parties (a tracking vector), and a
 *   strict-schema gateway may reject the extra `prompt_cache_key` body field
 *   outright. So the behaviour is opt-in by host: only the WorkBuddy
 *   reverse-proxy domains below receive it. Every other provider is byte for
 *   byte unchanged.
 *
 * Why host equality / dot-anchored suffix rather than `contains`:
 *   A substring test also matches attacker-controlled hosts such as
 *   `bug177155.workers.dev.evil.com`; parsing the URL and anchoring the suffix
 *   with a leading dot prevents that.
 */
object StablePrefixIdHeader {

    /** Conversation-level affinity key; the upstream prompt-cache key. */
    const val CONVERSATION_ID = "X-Conversation-ID"
    /** Routing affinity (same user's turns to the same inference instance). */
    const val SESSION_ID = "X-Session-ID"

    /**
     * WorkBuddy reverse-proxy gateway domains that receive the identifiers.
     * Add a domain here to opt a gateway in; nothing else is affected.
     */
    private val ALLOWED_DOMAINS = listOf(
        "bug177155.workers.dev",
        "markyuan444.workers.dev",
    )

    /** True only when [baseUrl] points at an opted-in WorkBuddy gateway. */
    fun matches(baseUrl: String?): Boolean {
        val raw = baseUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val normalized = if (raw.contains("://")) raw else "https://$raw"
        val host = normalized.toHttpUrlOrNull()?.host ?: return false
        return ALLOWED_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }
    }

    /**
     * The stable prefix id: the persisted conversation UUID in 32-hex form
     * (dashes removed), matching the shape upstream conversation headers use.
     *
     * Returns null for a missing, draft (`__new__…`) or malformed id — a
     * wrong-but-present value would silently poison the upstream cache, so no
     * value is better than an unstable one. Accepts both the canonical
     * 8-4-4-4-12 UUID and an already-stripped 32-hex value (e.g. restored
     * sessions); anything else is rejected (H7).
     */
    private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val HEX32_RE = Regex("^[0-9a-fA-F]{32}$")

    fun value(sessionId: String?): String? {
        val id = sessionId?.trim().orEmpty()
        if (id.isEmpty() || id.startsWith("__")) return null
        if (!UUID_RE.matches(id) && !HEX32_RE.matches(id)) return null
        return id.replace("-", "").lowercase()
    }

    /** The headers to merge, or empty for a non-matching host / unstable id. */
    fun headersFor(baseUrl: String?, sessionId: String?): Map<String, String> {
        if (!matches(baseUrl)) return emptyMap()
        val id = value(sessionId) ?: return emptyMap()
        return mapOf(
            CONVERSATION_ID to id,
            SESSION_ID to id,
        )
    }
}
