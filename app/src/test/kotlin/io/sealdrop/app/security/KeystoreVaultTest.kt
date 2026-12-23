package io.sealdrop.app.security

import io.sealdrop.core.crypto.CryptoEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

private class InMemoryAesCipher : VaultCipher {
    private val key = CryptoEngine.generateFileKey()

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val iv = CryptoEngine.generateIv()
        val ct = CryptoEngine.encryptAesGcm(plaintext, key, iv)
        return iv + ct
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        val iv = blob.copyOfRange(0, 12)
        val ct = blob.copyOfRange(12, blob.size)
        return CryptoEngine.decryptAesGcm(ct, key, iv)
    }
}

class KeystoreVaultTest {
    @Test
    fun persistsDropsSettingsAndWipesCleanly() {
        val dir = Files.createTempDirectory("sealdrop-vault-test").toFile()
        try {
            val file = File(dir, "vault.bin")
            val cipher = InMemoryAesCipher()
            val vault = KeystoreVault(file, cipher)

            assertEquals("https://sealdrop.io", vault.state.value.serverUrl)
            assertTrue(vault.state.value.flagSecure)
            assertTrue(vault.state.value.drops.isEmpty())

            val entry = VaultDropEntry(
                dropId = "0123456789abcdef",
                label = "Invoices",
                origin = "https://sealdrop.io",
                keyExchange = "xwing-v1",
                privateKeyFragment = "xwing-v1.secret",
                dropUrl = "https://sealdrop.io/r/0123456789abcdef",
                ownerUrl = "https://sealdrop.io/r/0123456789abcdef/owner#privateKey=xwing-v1.secret",
                expiryPreset = "one-file",
                createdAtEpochMs = 1_700_000_000_000L,
            )
            vault.addDrop(entry)
            vault.updatePlusToken("  sdp_v1_test  ")
            vault.updateServerUrl("https://drop.example.com/")
            vault.updateFlagSecure(false)

            val reloaded = KeystoreVault(file, cipher)
            assertEquals(1, reloaded.state.value.drops.size)
            assertEquals("Invoices", reloaded.state.value.drops.first().label)
            assertEquals("sdp_v1_test", reloaded.state.value.plusToken)
            assertEquals("https://drop.example.com", reloaded.state.value.serverUrl)
            assertFalse(reloaded.state.value.flagSecure)

            reloaded.removeDrop(entry.dropId)
            assertTrue(reloaded.state.value.drops.isEmpty())

            reloaded.wipeAll()
            assertFalse(file.exists())
            assertNull(reloaded.state.value.plusToken)
            assertEquals("https://sealdrop.io", reloaded.state.value.serverUrl)
            assertTrue(reloaded.state.value.flagSecure)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptedVaultFallsBackToEmptyState() {
        val dir = Files.createTempDirectory("sealdrop-vault-corrupt").toFile()
        try {
            val file = File(dir, "vault.bin")
            file.writeBytes(ByteArray(40) { 0x42 })
            val vault = KeystoreVault(file, InMemoryAesCipher())
            assertTrue(vault.state.value.drops.isEmpty())
            assertEquals("https://sealdrop.io", vault.state.value.serverUrl)
        } finally {
            dir.deleteRecursively()
        }
    }
}
