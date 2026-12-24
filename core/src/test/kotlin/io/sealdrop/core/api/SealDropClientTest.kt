package io.sealdrop.core.api

import com.sun.net.httpserver.HttpServer
import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.CryptoEngine
import io.sealdrop.core.crypto.FileMetadata
import io.sealdrop.core.crypto.HandoffCrypto
import io.sealdrop.core.crypto.XWingCrypto
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

class SealDropClientTest {
    private lateinit var server: HttpServer
    private lateinit var client: SealDropClient
    private val blobs = ConcurrentHashMap<String, ByteArray>()
    private val capturedHeaders = ConcurrentHashMap<String, String>()

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/cli/config") { ex ->
            capturedHeaders["plus"] = ex.requestHeaders.getFirst("X-SealDrop-Plus-Token") ?: ""
            val port = server.address.port
            val body = """{"upload_authorization_required":true,"verification_url":"http://127.0.0.1:$port/cli/authorize","max_file_size_bytes":2147483648,"free_max_file_size_bytes":2147483648,"plus_active":false}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/api/send/") { ex ->
            val path = ex.requestURI.path
            capturedHeaders["grant"] = ex.requestHeaders.getFirst("X-CLI-Upload-Grant") ?: ""
            capturedHeaders["secret"] = ex.requestHeaders.getFirst("X-CLI-Device-Secret") ?: ""
            capturedHeaders["delete"] = ex.requestHeaders.getFirst("X-Delete-Token") ?: ""
            when {
                path == "/api/send/init" -> {
                    val body = """{"file_id":"0123456789abcdef0123456789abcdef","expires_at":"2027-01-01T00:00:00Z","delete_token":"deltok"}""".toByteArray()
                    ex.sendResponseHeaders(201, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path.contains("/part/") -> {
                    blobs[path] = ex.requestBody.readBytes()
                    val body = """{"ok":true}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path.endsWith("/complete") -> {
                    val body = """{"ok":true}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path.endsWith("/status") -> {
                    val body = """{"status":"active","remaining_downloads":1,"storage_cleaned":false,"expires_at":"2027-01-01T00:00:00Z"}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path.endsWith("/blob") -> {
                    val data = blobs["/api/send/0123456789abcdef0123456789abcdef/part/0"] ?: ByteArray(0)
                    ex.sendResponseHeaders(200, data.size.toLong())
                    ex.responseBody.use { it.write(data) }
                }
                ex.requestMethod == "DELETE" -> {
                    val body = """{"ok":true}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                else -> ex.sendResponseHeaders(404, 0)
            }
        }
        server.createContext("/api/receive/") { ex ->
            val path = ex.requestURI.path
            capturedHeaders["receive-grant"] = ex.requestHeaders.getFirst("X-CLI-Upload-Grant") ?: ""
            when {
                path == "/api/receive/init" -> {
                    val body = """{"drop_id":"fedcba9876543210fedcba9876543210"}""".toByteArray()
                    ex.sendResponseHeaders(201, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path == "/api/receive/fedcba9876543210fedcba9876543210" -> {
                    val body = """{"drop_id":"fedcba9876543210fedcba9876543210","key_exchange":"xwing-v1","public_key":"pk","expires_at":"2027-01-01T00:00:00Z","max_files":3,"received_file_count":0,"is_open":true}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                else -> ex.sendResponseHeaders(404, 0)
            }
        }
        server.createContext("/api/open-links") { ex ->
            when (ex.requestMethod) {
                "POST" -> {
                    if (ex.requestURI.path.endsWith("/consume")) {
                        ex.sendResponseHeaders(204, -1)
                    } else {
                        val body = """{"handoff_id":"A7KP2M","expires_at":"2027-01-01T00:00:00Z"}""".toByteArray()
                        ex.sendResponseHeaders(201, body.size.toLong())
                        ex.responseBody.use { it.write(body) }
                    }
                }
                else -> ex.sendResponseHeaders(404, 0)
            }
        }
        server.createContext("/api/quota-429") { ex ->
            ex.responseHeaders.add("Retry-After", "120")
            val body = """{"error":"rate_limit_exceeded"}""".toByteArray()
            ex.sendResponseHeaders(429, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        client = SealDropClient("http://127.0.0.1:${server.address.port}")
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `sends headers, streams parts, handles receive init, handoff, and structured errors`() {
        val cfg = client.getCliConfig("sdp_v1.test")
        assertTrue(cfg.uploadAuthorizationRequired)
        assertEquals("sdp_v1.test", capturedHeaders["plus"])

        val (nonce, secret) = client.newAuthNonce()
        val authUrl = client.buildBrowserAuthUrl(cfg, nonce, secret, 1L, "receive", "sdp_v1.test")
        assertTrue(authUrl.contains("expiry_preset=receive"))
        assertTrue(!authUrl.contains("#plus="))

        val sendAuthUrl = client.buildBrowserAuthUrl(cfg, nonce, secret, 3L * 1024 * 1024 * 1024, "open-once", "sdp_v1.test")
        assertTrue(sendAuthUrl.contains("#plus=sdp_v1.test"))

        val grant = BrowserAuthGrant("a".repeat(32), "b".repeat(43))
        val initRes = client.initSend(
            SendInitRequest(12, "open-once", "meta", "miv", "fiv", 1, wantDeleteLink = true),
            authGrant = grant,
        )
        assertEquals("a".repeat(32), capturedHeaders["grant"])
        assertEquals("b".repeat(43), capturedHeaders["secret"])

        val partFile = File.createTempFile("sealdrop-test-", ".part")
        try {
            val bytes = byteArrayOf(1, 2, 3, 4, 5)
            partFile.writeBytes(bytes)
            client.uploadSendPart(initRes.fileId, 0, partFile)
            client.completeSend(initRes.fileId)
            val downloaded = client.downloadSendBlob(initRes.fileId) { it.readBytes() }
            assertArrayEquals(bytes, downloaded)
        } finally {
            partFile.delete()
        }

        val status = client.getSendStatus(initRes.fileId, initRes.deleteToken!!)
        assertEquals("active", status.status)
        assertEquals("deltok", capturedHeaders["delete"])
        client.deleteSend(initRes.fileId, initRes.deleteToken)

        val kp = XWingCrypto.generateOwnerKeyPair()
        val recvRes = client.initReceive(ReceiveInitRequest(kp.publicKey, "xwing-v1", "one-file"), authGrant = grant)
        assertEquals("fedcba9876543210fedcba9876543210", recvRes.dropId)
        assertEquals("a".repeat(32), capturedHeaders["receive-grant"])

        val handoff = HandoffCrypto.encryptHandoffUrl("https://sealdrop.io/s/${initRes.fileId}#key=${Base64Url.encode(CryptoEngine.generateFileKey())}")
        val created = client.createOpenLink(
            CreateOpenLinkRequest(handoff.encryptedPayload, handoff.payloadIv, handoff.kdfSalt, handoff.kdfIterations),
        )
        assertEquals("A7KP2M", created.handoffId)
        client.consumeOpenLink("A7KP2M")
        assertTrue(CryptoEngine.encryptMetadata(FileMetadata("a", "text/plain", 1), CryptoEngine.generateFileKey(), CryptoEngine.generateIv()).isNotEmpty())
    }

    @Test
    fun `rejects untrusted verificationUrl, control chars in headers, and supports cancelAll`() {
        val (nonce, secret) = client.newAuthNonce()
        val crossOrigin = CliConfigResponse(
            uploadAuthorizationRequired = true,
            verificationUrl = "https://evil.example/cli/authorize",
            maxFileSizeBytes = 2L * 1024 * 1024 * 1024,
        )
        assertTrue(runCatching { client.buildBrowserAuthUrl(crossOrigin, nonce, secret, 100L, "open-once") }.isFailure)

        val intentScheme = crossOrigin.copy(verificationUrl = "intent://evil/#Intent;end")
        assertTrue(runCatching { client.buildBrowserAuthUrl(intentScheme, nonce, secret, 100L, "open-once") }.isFailure)

        assertTrue(runCatching { client.getPlusStatus("sdp_v1.bad\ntoken") }.isFailure)
        client.cancelAll()
    }
}
