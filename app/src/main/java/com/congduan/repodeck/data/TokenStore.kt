package com.congduan.repodeck.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES/GCM with non-exportable Android Keystore key. Only ciphertext persists. */
class TokenStore(context: Context) : CredentialStore {
    private val prefs = context.getSharedPreferences("repo_deck_credentials", Context.MODE_PRIVATE)
    private val alias = "repodeck.token.v1"
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(): SecretKey {
        val existing = keyStore().getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        }.generateKey()
    }

    override fun readVault(): AccountVault {
        val iv = prefs.getString("vault_iv", null) ?: return AccountVault()
        val ciphertext = prefs.getString("vault_ct", null) ?: return AccountVault()
        return try {
            val plain = decrypt(iv, ciphertext)
            AccountVault.decode(plain)
        } catch (_: Exception) { clearAll(); AccountVault() }
    }

    override fun writeVault(vault: AccountVault): Boolean {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(AccountVault.encode(vault).encodeToByteArray())
        return prefs.edit()
            .putString("vault_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("vault_ct", Base64.encodeToString(data, Base64.NO_WRAP))
            .remove("iv")
            .remove("ciphertext")
            .commit()
    }

    override fun readLegacyToken(): String? {
        val iv = prefs.getString("iv", null) ?: return null
        val ciphertext = prefs.getString("ciphertext", null) ?: return null
        return try {
            decrypt(iv, ciphertext)
        } catch (_: Exception) { clearAll(); null }
    }

    override fun clearAll(): Boolean {
        // Removing either the ciphertext or the key makes the old token unrecoverable.
        val removedCiphertext = prefs.edit().clear().commit()
        val removedKey = runCatching { keyStore().deleteEntry(alias) }.isSuccess
        return removedCiphertext || removedKey
    }

    private fun decrypt(iv: String, ciphertext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)).decodeToString()
    }
}
