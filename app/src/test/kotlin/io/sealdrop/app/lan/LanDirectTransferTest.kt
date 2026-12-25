package io.sealdrop.app.lan

import io.sealdrop.app.security.VaultInboxEntry
import io.sealdrop.core.crypto.SealDropLinks
import io.sealdrop.core.crypto.XWingCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress

class LanDirectTransferTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loopbackEncryptedTransferVerifiesAndSavesFile() = runBlocking {
        val kp = XWingCrypto.generateOwnerKeyPair()
        val fp = SealDropLinks.computePublicKeyFingerprint(kp.publicKey)
        val inboxId = "a".repeat(32)
        val ownInbox = VaultInboxEntry(
            inboxId = inboxId,
            displayName = "Test Receiver",
            origin = "https://sealdrop.io",
            publicKey = kp.publicKey,
            fingerprint = fp,
            publicUrl = SealDropLinks.buildInboxLink(inboxId, fp),
            secretKeyFragment = kp.privateKeyFragment,
            ownerToken = "tok",
            ownerUrl = SealDropLinks.buildInboxOwnerLink(inboxId, kp.privateKeyFragment, "tok"),
            createdAtEpochMs = 1L,
        )

        val payload = ByteArray(140 * 1024) { idx -> ((idx * 29) and 0xFF).toByte() }
        val srcFile = tempFolder.newFile("lan-payload.bin").apply { writeBytes(payload) }
        val cacheDir = tempFolder.newFolder("lan-cache")
        var committedBytes: ByteArray? = null
        var committedName: String? = null

        val rxScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val txScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receiver = LanDirectTransfer(
            scope = rxScope,
            cacheDir = cacheDir,
            commitDownload = { file, name, _ ->
                committedBytes = file.readBytes()
                committedName = name
                null
            },
        )
        val sender = LanDirectTransfer(
            scope = txScope,
            cacheDir = cacheDir,
            commitDownload = { _, _, _ -> error("sender should not commit") },
        )

        try {
            val port = receiver.startServer { listOf(ownInbox) }
            assertNotNull(port)

            val sendDeferred = async(Dispatchers.IO) {
                sender.sendFileSuspend(
                    host = "127.0.0.1",
                    port = port!!,
                    targetInboxId = inboxId,
                    targetPublicKey = kp.publicKey,
                    stagedFile = srcFile,
                    displayName = "lan-payload.bin",
                    mimeType = "application/octet-stream",
                    senderName = "Pixel",
                    note = "Local Wi-Fi",
                )
            }

            awaitUntil("incoming LAN offer") { receiver.incomingOffer.value != null }
            val offer = receiver.incomingOffer.value!!
            assertEquals("lan-payload.bin", offer.manifest.filename)
            assertEquals("Pixel", offer.manifest.senderName)
            assertEquals("Local Wi-Fi", offer.manifest.note)
            assertEquals(payload.size.toLong(), offer.manifest.sizeBytes)

            val rxOk = receiver.acceptIncomingSuspend()
            val txOk = sendDeferred.await()

            assertTrue(rxOk)
            assertTrue(txOk)
            assertEquals("lan-payload.bin", committedName)
            assertArrayEquals(payload, committedBytes)
            assertEquals(LanTransferPhase.Completed(verified = true), receiver.transferState.value.phase)
            assertEquals(LanTransferPhase.Completed(verified = true), sender.transferState.value.phase)
            assertTrue(cacheDir.listFiles().orEmpty().none { it.name.startsWith("lan_recv_") })
        } finally {
            sender.stopAll()
            receiver.stopAll()
            txScope.cancel()
            rxScope.cancel()
        }
    }

    @Test
    fun declinedOfferSendsCancelAndClearsPendingState() = runBlocking {
        val kp = XWingCrypto.generateOwnerKeyPair()
        val fp = SealDropLinks.computePublicKeyFingerprint(kp.publicKey)
        val inboxId = "b".repeat(32)
        val ownInbox = VaultInboxEntry(
            inboxId = inboxId,
            displayName = "Test Receiver",
            origin = "https://sealdrop.io",
            publicKey = kp.publicKey,
            fingerprint = fp,
            publicUrl = SealDropLinks.buildInboxLink(inboxId, fp),
            secretKeyFragment = kp.privateKeyFragment,
            ownerToken = "tok",
            ownerUrl = SealDropLinks.buildInboxOwnerLink(inboxId, kp.privateKeyFragment, "tok"),
            createdAtEpochMs = 1L,
        )

        val srcFile = tempFolder.newFile("decline-me.txt").apply { writeText("secret") }
        val cacheDir = tempFolder.newFolder("lan-decline-cache")
        val rxScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val txScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receiver = LanDirectTransfer(
            scope = rxScope,
            cacheDir = cacheDir,
            commitDownload = { _, _, _ -> error("must not save declined file") },
        )
        val sender = LanDirectTransfer(
            scope = txScope,
            cacheDir = cacheDir,
            commitDownload = { _, _, _ -> error("sender should not commit") },
        )

        try {
            val port = receiver.startServer { listOf(ownInbox) }!!
            val sendDeferred = async(Dispatchers.IO) {
                sender.sendFileSuspend(
                    host = "127.0.0.1",
                    port = port,
                    targetInboxId = inboxId,
                    targetPublicKey = kp.publicKey,
                    stagedFile = srcFile,
                    displayName = "decline-me.txt",
                    mimeType = "text/plain",
                )
            }
            awaitUntil("incoming LAN offer to decline") { receiver.incomingOffer.value != null }
            receiver.declineIncomingSuspend()
            val txOk = sendDeferred.await()

            assertFalse(txOk)
            assertNull(receiver.incomingOffer.value)
            assertTrue(sender.transferState.value.phase is LanTransferPhase.Failed)
        } finally {
            sender.stopAll()
            receiver.stopAll()
            txScope.cancel()
            rxScope.cancel()
        }
    }

    @Test
    fun framingRejectsZeroAndOversizeFramesAndPublicAddresses() {
        val zeroOut = ByteArrayOutputStream().apply { DataOutputStream(this).writeInt(0) }
        assertThrows { LanDirectTransfer.readFrame(DataInputStream(ByteArrayInputStream(zeroOut.toByteArray()))) }

        val bigOut = ByteArrayOutputStream().apply { DataOutputStream(this).writeInt(131_073) }
        assertThrows { LanDirectTransfer.readFrame(DataInputStream(ByteArrayInputStream(bigOut.toByteArray()))) }

        assertTrue(LanDirectTransfer.isAllowedLanAddress(InetAddress.getByName("127.0.0.1")))
        assertTrue(LanDirectTransfer.isAllowedLanAddress(InetAddress.getByName("192.168.1.42")))
        assertTrue(LanDirectTransfer.isAllowedLanAddress(InetAddress.getByName("10.0.0.5")))
        assertTrue(LanDirectTransfer.isAllowedLanAddress(InetAddress.getByName("169.254.1.2")))
        assertTrue(LanDirectTransfer.isAllowedLanAddress(InetAddress.getByName("fd00::1")))
        assertFalse(LanDirectTransfer.isAllowedLanAddress(InetAddress.getByName("8.8.8.8")))
        assertFalse(LanDirectTransfer.isAllowedLanAddress(InetAddress.getByName("0.0.0.0")))
    }

    private suspend fun awaitUntil(label: String, timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(15L)
        }
        throw AssertionError("Timed out waiting for: $label")
    }

    private fun assertThrows(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: Throwable) {
            threw = true
        }
        assertTrue("Expected exception to be thrown", threw)
    }
}
