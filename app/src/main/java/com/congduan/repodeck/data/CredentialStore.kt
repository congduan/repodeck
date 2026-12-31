package com.congduan.repodeck.data

/** Credential persistence seam so account flows can be unit-tested on the JVM. */
interface CredentialStore {
    fun readVault(): AccountVault
    fun writeVault(vault: AccountVault): Boolean
    fun readLegacyToken(): String?
    fun clearAll(): Boolean
}
