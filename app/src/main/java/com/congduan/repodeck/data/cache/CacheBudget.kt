package com.congduan.repodeck.data.cache

/** Size limits keep offline cache writes bounded without blocking the UI. */
object CacheBudget {
    const val MAX_ENTRY_BYTES = 256 * 1024
    const val MAX_TOTAL_BYTES = 32L * 1024 * 1024

    fun shouldStore(sizeBytes: Int): Boolean = sizeBytes in 1..MAX_ENTRY_BYTES

    /** sizesOldestFirst is the existing per-scope usage ordered by lastAccessAt ascending. */
    fun evictions(sizesOldestFirst: List<Int>, incomingSize: Int): Int {
        var total = incomingSize.toLong() + sizesOldestFirst.sumOf { it.toLong() }
        if (total <= MAX_TOTAL_BYTES) return 0
        var removed = 0
        for (size in sizesOldestFirst) {
            if (total <= MAX_TOTAL_BYTES) break
            total -= size.toLong()
            removed++
        }
        return removed
    }
}
