// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import runtime.mobileagent.data.SecretInventory
import runtime.mobileagent.data.SqlConnection
import runtime.mobileagent.provider.SecretStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidSecretStore(
    private val context: Context,
    private val db: SqlConnection,
    private val keyAlias: String = KEY_ALIAS,
) : SecretStore {
    override suspend fun resolveForHost(ref: String): CharArray {
        val blob = SecretInventory(db).ciphertext(ref)
            ?: throw runtime.mobileagent.domain.AppException(
                runtime.mobileagent.domain.AppError(
                    runtime.mobileagent.domain.ErrorCode.SECRET_UNAVAILABLE,
                    "The saved provider key is missing. Save a key on the Providers screen.",
                    runtime.mobileagent.domain.RetryClass.USER_ACTION,
                    "secret",
                    ref,
                ),
            )
        return decrypt(blob).toCharArray()
    }

    fun put(ref: String, secret: CharArray) {
        SecretInventory(db).putActive(ref, seal(secret))
    }

    /** The new secret and its owner become visible together. A rejected binding rolls both back. */
    fun putAndBind(ref: String, secret: CharArray, bind: () -> Unit) {
        val ciphertext = seal(secret)
        db.transaction {
            SecretInventory(db).putActive(ref, ciphertext)
            bind()
        }
    }

    private fun seal(secret: CharArray): ByteArray {
        val bytes = String(secret).toByteArray(Charsets.UTF_8)
        try {
            return encrypt(bytes)
        } finally {
            bytes.fill(0)
            secret.fill('\u0000')
        }
    }

    fun inventory(): SecretInventory = SecretInventory(db)

    // A first-run save can now overlap another screen opening the same alias.
    private fun key(): SecretKey = synchronized(keyCreationLock) {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return@synchronized existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        gen.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val encoded = cipher.doFinal(plain)
        return iv + encoded
    }

    private fun decrypt(blob: ByteArray): String {
        val iv = blob.copyOfRange(0, 12)
        val encoded = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encoded), Charsets.UTF_8)
    }

    companion object {
        private val keyCreationLock = Any()
        private const val KEY_ALIAS = "runtime.mobileagent.secrets"
    }
}
