package com.jev.probe.core.kb

import com.jev.probe.core.Msg
import kotlin.math.max

/**
 * Pure in-memory rolling session memory keyed by `(appPkg, normalizedTitle)`.
 *
 * Solves cross-screen context loss without writing anything to disk:
 * - As the user chats across 2-3 screens and taps ↻ to re-capture, earlier
 *   messages that scrolled off the top are stitched seamlessly with the
 *   current screen using fuzzy OCR-tolerant overlap matching.
 * - Strictly isolated per `(pkg, contactTitle)` so switching to another person
 *   never leaks context from the previous chat.
 * - Expires automatically after [TTL_MS] of inactivity.
 */
object SessionHistoryBuffer {

    private data class Key(val pkg: String, val titleKey: String)
    private data class Entry(
        val messages: MutableList<Msg> = ArrayList(),
        var updatedAt: Long = 0L
    )

    private const val MAX_MESSAGES = 36
    private const val MAX_SESSIONS = 24
    private const val TTL_MS = 60L * 60L * 1000L // 60 minutes

    private val lock = Any()
    private val sessions = LinkedHashMap<Key, Entry>()

    /**
     * Records [currentScreen] for `(pkg, title)` and returns ONLY the earlier
     * messages that appeared BEFORE the current screen (chronological, oldest
     * first), so callers can pass them as `[上文回顾]` without duplicating
     * what is currently visible.
     */
    fun recordAndGetPrior(
        pkg: String,
        title: String?,
        currentScreen: List<Msg>,
        nowMs: Long = System.currentTimeMillis()
    ): List<Msg> {
        val clean = currentScreen.filter { it.text.isNotBlank() }
        if (clean.isEmpty()) return emptyList()
        val normTitle = KbStore.normalizeName(title)
        if (normTitle.isEmpty()) return emptyList()

        val key = Key(pkg.trim(), normTitle)
        synchronized(lock) {
            pruneExpired(nowMs)
            val entry = sessions[key]
            if (entry == null) {
                if (sessions.size >= MAX_SESSIONS) {
                    val oldest = sessions.keys.firstOrNull()
                    if (oldest != null) sessions.remove(oldest)
                }
                sessions[key] = Entry(
                    messages = ArrayList(clean.takeLast(MAX_MESSAGES)),
                    updatedAt = nowMs
                )
                return emptyList()
            }

            // Refresh LRU order
            sessions.remove(key)
            sessions[key] = entry
            entry.updatedAt = nowMs

            val stored = entry.messages
            if (stored.isEmpty()) {
                stored.addAll(clean.takeLast(MAX_MESSAGES))
                return emptyList()
            }

            // Find the largest overlap k where the last k messages in `stored`
            // match the first k messages in `clean` (tolerant to minor OCR jitter).
            val overlap = findTailHeadOverlap(stored, clean)
            if (overlap > 0) {
                val prior = stored.subList(0, stored.size - overlap).toList()
                val newTail = clean.drop(overlap)
                if (newTail.isNotEmpty()) {
                    stored.addAll(newTail)
                    trimToMax(stored)
                }
                return prior
            }

            // Check if the entire `clean` screen is already a contiguous slice inside `stored`
            // (e.g. user scrolled up or tapped refresh without new messages).
            val sliceStart = findContainedSlice(stored, clean)
            if (sliceStart >= 0) {
                return stored.subList(0, sliceStart).toList()
            }

            // No direct overlap (e.g. user chatted >1 full screen between taps):
            // keep the previous messages as prior context and append the new screen.
            val prior = stored.toList()
            stored.addAll(clean)
            trimToMax(stored)
            return prior
        }
    }

    /** Clears all in-memory sessions (used on service destroy / tests / privacy wipe). */
    fun clearAll() = synchronized(lock) { sessions.clear() }

    private fun pruneExpired(nowMs: Long) {
        val it = sessions.entries.iterator()
        while (it.hasNext()) {
            if (nowMs - it.next().value.updatedAt > TTL_MS) it.remove()
        }
    }

    private fun trimToMax(list: MutableList<Msg>) {
        while (list.size > MAX_MESSAGES) list.removeAt(0)
    }

    private fun findTailHeadOverlap(stored: List<Msg>, current: List<Msg>): Int {
        val maxK = minOf(stored.size, current.size)
        for (k in maxK downTo 1) {
            var allMatch = true
            for (i in 0 until k) {
                if (!sameMessage(stored[stored.size - k + i], current[i])) {
                    allMatch = false
                    break
                }
            }
            if (allMatch) return k
        }
        return 0
    }

    private fun findContainedSlice(stored: List<Msg>, current: List<Msg>): Int {
        if (current.size > stored.size) return -1
        for (start in (stored.size - current.size) downTo 0) {
            var allMatch = true
            for (i in current.indices) {
                if (!sameMessage(stored[start + i], current[i])) {
                    allMatch = false
                    break
                }
            }
            if (allMatch) return start
        }
        return -1
    }

    /** OCR-tolerant equality: same side + normalized text exact or high similarity. */
    internal fun sameMessage(a: Msg, b: Msg): Boolean {
        if (a.side != b.side) return false
        val na = normalizeForMatch(a.text)
        val nb = normalizeForMatch(b.text)
        if (na.isEmpty() || nb.isEmpty()) return false
        if (na == nb) return true
        // For longer messages (>= 6 chars), tolerate 1-2 OCR character glitches.
        val maxLen = max(na.length, nb.length)
        if (maxLen < 6) return false
        if (kotlin.math.abs(na.length - nb.length) > 2) return false
        return levenshtein(na, nb) <= max(1, maxLen / 8)
    }

    private fun normalizeForMatch(s: String): String =
        s.lowercase().filter { it.isLetterOrDigit() }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }
}
