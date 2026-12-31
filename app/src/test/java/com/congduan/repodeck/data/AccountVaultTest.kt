package com.congduan.repodeck.data

import org.junit.Assert.*
import org.junit.Test

class AccountVaultTest {
    private val a1 = StoredAccount(1, "alice", "token-a")
    private val a2 = StoredAccount(2, "bob", "token-b")

    @Test fun upsertInsertsAndActivatesFirstAccount() {
        val vault = AccountVault().upsert(a1)
        assertEquals(listOf(a1), vault.accounts)
        assertEquals(1L, vault.activeId)
    }

    @Test fun upsertSecondAccountKeepsOrderAndActivatesIt() {
        val vault = AccountVault().upsert(a1).upsert(a2)
        assertEquals(listOf(a1, a2), vault.accounts)
        assertEquals(2L, vault.activeId)
    }

    @Test fun upsertExistingIdReplacesInPlaceAndActivates() {
        val vault = AccountVault().upsert(a1).upsert(a2)
            .upsert(StoredAccount(1, " alice-renamed ", "token-a2"))
        assertEquals(2, vault.accounts.size)
        assertEquals(StoredAccount(1, "alice-renamed", "token-a2"), vault.accounts[0])
        assertEquals(a2, vault.accounts[1])
        assertEquals(1L, vault.activeId)
    }

    @Test fun upsertIgnoresBlankToken() {
        val vault = AccountVault().upsert(a1)
        assertSame(vault, vault.upsert(StoredAccount(2, "bob", "   ")))
    }

    @Test fun activateExistingAndUnknownIds() {
        val vault = AccountVault().upsert(a1).upsert(a2)
        assertEquals(1L, vault.activate(1).activeId)
        assertSame(vault, vault.activate(99))
    }

    @Test fun renameUpdatesLoginOnlyAndKeepsTokenAndActive() {
        val vault = AccountVault().upsert(a1).upsert(a2).activate(1)
        val renamed = vault.rename(1, " alice-new ")
        assertEquals(listOf(StoredAccount(1, "alice-new", "token-a"), a2), renamed.accounts)
        assertEquals(1L, renamed.activeId)
        assertSame(vault, vault.rename(99, "ghost"))
        assertSame(vault, vault.rename(1, "   "))
    }

    @Test fun removeActivePromotesFirstRemaining() {
        val vault = AccountVault().upsert(a1).upsert(a2).upsert(StoredAccount(3, "carol", "token-c")).activate(2)
        val updated = vault.remove(2)
        assertEquals(listOf(a1, StoredAccount(3, "carol", "token-c")), updated.accounts)
        assertEquals(1L, updated.activeId)
    }

    @Test fun removeLastAccountClearsVault() {
        val updated = AccountVault().upsert(a1).remove(1)
        assertTrue(updated.accounts.isEmpty())
        assertNull(updated.activeId)
    }

    @Test fun removeNonActiveKeepsActiveId() {
        val vault = AccountVault().upsert(a1).upsert(a2)
        val updated = vault.remove(1)
        assertEquals(listOf(a2), updated.accounts)
        assertEquals(2L, updated.activeId)
    }

    @Test fun validatedDropsInvalidAndDuplicateEntries() {
        val vault = AccountVault(
            activeId = 2,
            accounts = listOf(
                StoredAccount(1, "alice", "token-a"),
                StoredAccount(2, "", "token-b"),
                StoredAccount(3, "carol", " "),
                StoredAccount(1, "alice-dup", "token-dup"),
                StoredAccount(4, "dave", "token-d"),
            ),
        ).validated()
        assertEquals(listOf(1L, 4L), vault.accounts.map { it.id })
        assertEquals("alice", vault.accounts[0].login)
        assertEquals(1L, vault.activeId)
    }

    @Test fun validatedResetsStaleActiveIdAndNullsWhenEmpty() {
        val stale = AccountVault(activeId = 99, accounts = listOf(a1, a2)).validated()
        assertEquals(1L, stale.activeId)
        val empty = AccountVault(activeId = 1, accounts = emptyList()).validated()
        assertNull(empty.activeId)
        assertTrue(empty.accounts.isEmpty())
    }

    @Test fun encodeDecodeRoundTrip() {
        val vault = AccountVault(activeId = 2, accounts = listOf(a1, a2))
        assertEquals(vault, AccountVault.decode(AccountVault.encode(vault)))
    }

    @Test fun decodeToleratesUnknownAndMissingFields() {
        val decoded = AccountVault.decode(
            """{"activeId":1,"extra":"ignored","accounts":[{"id":1,"login":"alice","token":"token-a","unknown":true}]}"""
        )
        assertEquals(1L, decoded.activeId)
        assertEquals(listOf(a1), decoded.accounts)
        assertEquals(AccountVault(), AccountVault.decode("{}"))
    }

    @Test fun decodeMalformedReturnsEmptyVault() {
        assertEquals(AccountVault(), AccountVault.decode("{not json"))
        assertEquals(AccountVault(), AccountVault.decode(""))
    }

    @Test fun summariesReflectOrderAndActiveFlag() {
        val vault = AccountVault().upsert(a1).upsert(a2).activate(1)
        assertEquals(
            listOf(
                AccountSummary(1, "alice", true),
                AccountSummary(2, "bob", false),
            ),
            vault.summaries(),
        )
    }
}
