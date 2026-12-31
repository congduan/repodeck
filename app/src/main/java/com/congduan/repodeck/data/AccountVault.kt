package com.congduan.repodeck.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class StoredAccount(val id: Long, val login: String, val token: String)

data class AccountSummary(val id: Long, val login: String, val active: Boolean)

@Serializable
data class AccountVault(
    val activeId: Long? = null,
    val accounts: List<StoredAccount> = emptyList(),
) {
    fun active(): StoredAccount? = accounts.firstOrNull { it.id == activeId }

    fun upsert(account: StoredAccount): AccountVault {
        if (account.token.isBlank()) return this
        val normalized = account.copy(login = account.login.trim())
        val index = accounts.indexOfFirst { it.id == normalized.id }
        val next = if (index >= 0) {
            accounts.toMutableList().apply { this[index] = normalized }
        } else {
            accounts + normalized
        }
        return copy(activeId = normalized.id, accounts = next)
    }

    fun activate(id: Long): AccountVault =
        if (accounts.any { it.id == id }) copy(activeId = id) else this

    /** Updates only the stored login of an existing account, keeping its token, position and active selection. */
    fun rename(id: Long, login: String): AccountVault {
        val trimmed = login.trim()
        if (trimmed.isBlank()) return this
        val index = accounts.indexOfFirst { it.id == id }
        if (index < 0) return this
        return copy(accounts = accounts.toMutableList().apply { this[index] = this[index].copy(login = trimmed) })
    }

    fun remove(id: Long): AccountVault {
        if (accounts.none { it.id == id }) return this
        val remaining = accounts.filterNot { it.id == id }
        val nextActive = if (activeId == id) remaining.firstOrNull()?.id else activeId
        return copy(activeId = nextActive, accounts = remaining)
    }

    fun validated(): AccountVault {
        val seen = mutableSetOf<Long>()
        val clean = accounts
            .filter { it.login.isNotBlank() && it.token.isNotBlank() }
            .filter { seen.add(it.id) }
        val nextActive = when {
            clean.isEmpty() -> null
            activeId != null && clean.any { it.id == activeId } -> activeId
            else -> clean.first().id
        }
        return copy(activeId = nextActive, accounts = clean)
    }

    fun summaries(): List<AccountSummary> =
        accounts.map { AccountSummary(id = it.id, login = it.login, active = it.id == activeId) }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        fun decode(raw: String): AccountVault = try {
            json.decodeFromString<AccountVault>(raw).validated()
        } catch (_: Exception) {
            AccountVault()
        }

        fun encode(vault: AccountVault): String = json.encodeToString(vault)
    }
}
