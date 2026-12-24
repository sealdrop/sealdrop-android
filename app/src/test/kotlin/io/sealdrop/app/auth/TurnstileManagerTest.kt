package io.sealdrop.app.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnstileManagerTest {
    @Test
    fun resolvesTokenAndIgnoresStaleRequestIds() = runBlocking {
        val manager = TurnstileManager()
        val deferred = async { manager.obtainToken("https://sealdrop.io", timeoutMs = 5_000L) }
        val req = waitForRequest(manager)
        assertFalse(req.isInteractive)

        // Stale IDs are ignored
        manager.onInteractive(req.id + 99)
        assertFalse(manager.activeRequest.value!!.isInteractive)
        manager.onError(req.id + 99, "600010")
        manager.onToken(req.id + 99, "wrong-token")

        manager.onInteractive(req.id)
        assertTrue(manager.activeRequest.value!!.isInteractive)

        manager.onToken(req.id, "  tok_valid_123  ")
        assertEquals("tok_valid_123", deferred.await())
        assertNull(manager.activeRequest.value)
    }

    @Test
    fun formatsErrorsAndHandlesUnavailableAndCancel() = runBlocking {
        val manager = TurnstileManager()
        assertEquals(
            "Verification failed (Turnstile 600010). Please try again.",
            TurnstileManager.formatError("600010"),
        )
        assertEquals(
            "Verification could not load. Check your connection and try again.",
            TurnstileManager.formatError("script load failed"),
        )

        val errDeferred = async { runCatching { manager.obtainToken("https://sealdrop.io", timeoutMs = 5_000L) } }
        val errReq = waitForRequest(manager)
        manager.onError(errReq.id, "300010")
        val err = errDeferred.await().exceptionOrNull()
        assertTrue(err is IllegalStateException)
        assertTrue(err!!.message!!.contains("300010"))

        val unavailDeferred = async { runCatching { manager.obtainToken("https://sealdrop.io", timeoutMs = 5_000L) } }
        val unavailReq = waitForRequest(manager)
        manager.onWebViewUnavailable(unavailReq.id, RuntimeException("no webview"))
        assertTrue(unavailDeferred.await().exceptionOrNull() is TurnstileUnavailableException)

        val cancelDeferred = async { runCatching { manager.obtainToken("https://sealdrop.io", timeoutMs = 5_000L) } }
        waitForRequest(manager)
        manager.cancel()
        assertTrue(cancelDeferred.await().exceptionOrNull() is CancellationException)
        assertNull(manager.activeRequest.value)
    }

    private suspend fun waitForRequest(manager: TurnstileManager): TurnstileRequest {
        repeat(100) {
            manager.activeRequest.value?.let { return it }
            kotlinx.coroutines.delay(5)
        }
        error("Timed out waiting for TurnstileRequest")
    }
}
