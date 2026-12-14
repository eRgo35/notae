package com.c2yz.notae.platform

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals bytes so that only this app on this device can open them. */
interface SecretBox {
    fun seal(plain: ByteArray): ByteArray

    /** The bytes [seal] was given, or null when [sealed] does not open (another device's, or damaged). */
    fun open(sealed: ByteArray): ByteArray?
}

/**
 * A [SecretBox] with an AES-256 GCM key that never leaves the Android Keystore: a fresh 12-byte IV for each seal,
 * written before the ciphertext. The key is made at the first seal.
 */
class KeystoreSecretBox(private val alias: String = "notae-sync") : SecretBox {
    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        val iv = cipher.iv
        if (iv.size != IV_BYTES) throw GeneralSecurityException("a ${iv.size}-byte IV")
        return iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray? = try {
        val key = key()
        if (key == null || sealed.size < IV_BYTES + TAG_BITS / 8) {
            null
        } else {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        }
    } catch (error: GeneralSecurityException) {
        Log.w(TAG, "the sync secret does not open", error)
        null
    }

    private fun key(): SecretKey? {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return store.getKey(alias, null) as? SecretKey
    }

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG = "Notae"
    }
}

/** What sync needs to come back on at the next start: the server and the chain's seed, in hex. */
data class SyncSecret(val server: String, val seedHex: String)

/**
 * The [SyncSecret] in [file] (`filesDir/sync-secret.bin`), sealed by [box]. A file that does not open is deleted, and
 * sync stays off. Blocking: call it on `Dispatchers.IO`.
 */
class SyncSecretStore(private val file: File, private val box: SecretBox) {
    fun load(): SyncSecret? {
        if (!file.exists()) return null
        val plain = try {
            box.open(file.readBytes())
        } catch (error: IOException) {
            Log.w(TAG, "cannot read the sync secret", error)
            null
        }
        // An address never holds a line break.
        val parts = plain?.decodeToString()?.split('\n')
        val secret = parts?.takeIf { it.size == 2 }?.let { (server, seed) -> SyncSecret(server, seed) }
        if (secret == null) file.delete()
        return secret
    }

    /** Written beside [file] and moved into place, so a crash leaves the old secret or the new one. */
    fun save(server: String, seedHex: String) {
        val part = File(file.path + ".part")
        part.writeBytes(box.seal("$server\n$seedHex".encodeToByteArray()))
        if (!part.renameTo(file)) {
            part.delete()
            throw IOException("cannot move the sync secret into place")
        }
    }

    fun forget() {
        file.delete()
    }

    private companion object {
        const val TAG = "Notae"
    }
}
