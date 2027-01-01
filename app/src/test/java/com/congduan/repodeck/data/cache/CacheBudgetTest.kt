package com.congduan.repodeck.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheBudgetTest {
    private val kib = 1024
    private val mib = 1024 * 1024

    @Test fun shouldStoreHonorsEntryBounds() {
        assertFalse(CacheBudget.shouldStore(0))
        assertTrue(CacheBudget.shouldStore(1))
        assertTrue(CacheBudget.shouldStore(256 * kib))
        assertFalse(CacheBudget.shouldStore(256 * kib + 1))
        assertFalse(CacheBudget.shouldStore(-1))
    }

    @Test fun noEvictionWhenTotalFits() {
        assertEquals(0, CacheBudget.evictions(emptyList(), 100))
        assertEquals(0, CacheBudget.evictions(listOf(100 * kib, 200 * kib), 300 * kib))
        val nearFull = CacheBudget.MAX_TOTAL_BYTES.toInt() - 1
        assertEquals(0, CacheBudget.evictions(listOf(nearFull), 1))
    }

    @Test fun evictsOldestEntryOnce() {
        val sizes = listOf(10 * mib, 10 * mib, 10 * mib)
        // 30 MiB + 4 MiB > 32 MiB, removing the oldest 10 MiB leaves 24 MiB.
        assertEquals(1, CacheBudget.evictions(sizes, 4 * mib))
    }

    @Test fun evictsAllEntriesWhenNeeded() {
        val sizes = listOf(31 * mib, 31 * mib)
        // 62 MiB + 2 MiB > 32 MiB; only removing both leaves 2 MiB.
        assertEquals(2, CacheBudget.evictions(sizes, 2 * mib))
    }

    @Test fun existingOverLimitStillEvictsUntilUnderCap() {
        val sizes = listOf(32 * mib, 1 * mib)
        // Existing total is already over the cap; dropping the oldest 32 MiB leaves 1 MiB + incoming.
        assertEquals(1, CacheBudget.evictions(sizes, 1024))
    }
}
