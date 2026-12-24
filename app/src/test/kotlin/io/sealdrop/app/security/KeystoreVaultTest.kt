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
    var keyDeleted = false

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

    override fun deleteKey() {
        keyDeleted = true
    }
}

class KeystoreVaultTest {
    @Test
    fun persistsDropsRecentSendsSettingsAndWipesCleanly() {
        val dir = Files.createTempDirectory("sealdrop-vault-test").toFile()
        try {
            val file = File(dir, "vault.bin")
            val cipher = InMemoryAesCipher()
            val vault = KeystoreVault(file, cipher)

            assertEquals("https://sealdrop.io", vault.state.value.serverUrl)
            assertTrue(vault.state.value.flagSecure)
            assertTrue(vault.state.value.rememberRecentSends)
            assertTrue(vault.state.value.drops.isEmpty())
            assertTrue(vault.state.value.recentSends.isEmpty())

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
            val sendRecord = VaultSendRecord(
                fileId = "abcdef0123456789",
                filename = "report.pdf",
                sizeBytes = 2048L,
                expiresAt = "2030-01-01T00:00:00.000Z",
                shareUrl = "https://sealdrop.io/s/abcdef0123456789#key=abc",
                deleteUrl = null,
                isProtected = true,
                hasNote = true,
                createdAtEpochMs = 1_700_000_000_000L,
            )
            vault.addDrop(entry)
            vault.renameDrop(entry.dropId, "Client docs")
            vault.addSend(sendRecord)
            vault.updatePlusToken("  sdp_v1.test  ", "https://drop.example.com")
            vault.updateServerUrl("https://drop.example.com/")
            vault.updateFlagSecure(false)

            val reloaded = KeystoreVault(file, cipher)
            assertFalse(reloaded.loadFailed.value)
            assertEquals(1, reloaded.state.value.drops.size)
            assertEquals("Client docs", reloaded.state.value.drops.first().label)
            assertEquals(1, reloaded.state.value.recentSends.size)
            assertEquals("report.pdf", reloaded.state.value.recentSends.first().filename)
            assertEquals("sdp_v1.test", reloaded.state.value.plusToken)
            assertEquals("https://drop.example.com", reloaded.state.value.plusTokenOrigin)
            assertEquals("https://drop.example.com", reloaded.state.value.serverUrl)
            assertFalse(reloaded.state.value.flagSecure)

            reloaded.updateServerUrl("https://other.example.com")
            assertNull(reloaded.state.value.plusToken)
            assertNull(reloaded.state.value.plusTokenOrigin)

            reloaded.removeSend(sendRecord.fileId)
            assertTrue(reloaded.state.value.recentSends.isEmpty())

            reloaded.addSend(sendRecord)
            reloaded.updateRememberRecentSends(false)
            assertFalse(reloaded.state.value.rememberRecentSends)
            assertTrue(reloaded.state.value.recentSends.isEmpty())

            reloaded.removeDrop(entry.dropId)
            assertTrue(reloaded.state.value.drops.isEmpty())

            reloaded.wipeAll()
            assertFalse(file.exists())
            assertNull(reloaded.state.value.plusToken)
            assertEquals("https://sealdrop.io", reloaded.state.value.serverUrl)
            assertTrue(reloaded.state.value.flagSecure)
            assertTrue(reloaded.state.value.rememberRecentSends)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptedVaultSetsLoadFailedAndRefusesOverwriteUntilWipe() {
        val dir = Files.createTempDirectory("sealdrop-vault-corrupt").toFile()
        try {
            val file = File(dir, "vault.bin")
            val original = ByteArray(40) { 0x42 }
            file.writeBytes(original)
            val cipher = InMemoryAesCipher()
            val vault = KeystoreVault(file, cipher)
            assertTrue(vault.loadFailed.value)
            assertTrue(vault.state.value.drops.isEmpty())
            assertTrue(vault.state.value.recentSends.isEmpty())
            assertEquals("https://sealdrop.io", vault.state.value.serverUrl)

            val overwriteFailed = runCatching { vault.updateFlagSecure(false) }.isFailure
            assertTrue(overwriteFailed)
            assertTrue(file.readBytes().contentEquals(original))

            vault.wipeAll()
            assertTrue(cipher.keyDeleted)
            assertFalse(vault.loadFailed.value)
            assertFalse(file.exists())
            vault.updateFlagSecure(false)
            assertTrue(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
