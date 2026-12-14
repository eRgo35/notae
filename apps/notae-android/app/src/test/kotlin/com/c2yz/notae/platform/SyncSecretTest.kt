package com.c2yz.notae.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The kept sync secret, through a fake [SecretBox]: the Keystore exists only on a device. */
class SyncSecretTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "sync-secret.bin")

    @Test
    fun round_trips() {
        val store = SyncSecretStore(file, FakeBox)
        assertNull(store.load())

        store.save("https://sync.notae.c2yz.com", SEED)

        // Sealed on disk, not plain.
        assertFalse(SEED in file.readBytes().decodeToString())
        assertEquals(SyncSecret("https://sync.notae.c2yz.com", SEED), SyncSecretStore(file, FakeBox).load())

        store.forget()
        assertFalse(file.exists())
        assertNull(store.load())
    }

    @Test
    fun unopenable_file_is_deleted_and_off() {
        file.writeBytes(byteArrayOf(1, 2, 3))

        assertNull(SyncSecretStore(file, FakeBox).load())
        assertFalse(file.exists())
    }

    /** Flips every bit after a one-byte mark; anything without the mark does not open. */
    private object FakeBox : SecretBox {
        private const val MARK: Byte = 0x5A

        override fun seal(plain: ByteArray): ByteArray = byteArrayOf(MARK) + plain.map { (it.toInt() xor 0xFF).toByte() }

        override fun open(sealed: ByteArray): ByteArray? =
            if (sealed.firstOrNull() == MARK) sealed.drop(1).map { (it.toInt() xor 0xFF).toByte() }.toByteArray() else null
    }

    private companion object {
        const val SEED = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
    }
}
