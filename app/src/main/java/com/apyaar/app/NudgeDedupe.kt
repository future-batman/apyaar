package com.apyaar.app

/**
 * Firebase can hand the same message to a phone twice. This remembers the last few nudge ids so that
 * a repeat is ignored, and a heartbeat only ever buzzes once. Pure, so it is unit tested.
 */
object NudgeDedupe {
    const val KEEP = 10

    /** [seen] is the remembered ids (oldest first). Returns whether [key] is new, and the list to remember now. */
    fun check(seen: List<String>, key: String): Pair<Boolean, List<String>> {
        if (key.isEmpty()) return true to seen          // no id: cannot tell, so show it
        if (key in seen) return false to seen
        return true to (seen + key).takeLast(KEEP)
    }
}
