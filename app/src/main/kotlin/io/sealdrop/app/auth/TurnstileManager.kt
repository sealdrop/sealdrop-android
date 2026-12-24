package io.sealdrop.app.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicLong

class TurnstileUnavailableException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

data class TurnstileRequest(
    val id: Long,
    val origin: String,
    val siteKey: String,
    val isInteractive: Boolean = false,
)

class TurnstileManager {
    private val lock = Any()
    private val nextId = AtomicLong(0L)
    private var pendingDeferred: CompletableDeferred<String>? = null

    private val _activeRequest = MutableStateFlow<TurnstileRequest?>(null)
    val activeRequest: StateFlow<TurnstileRequest?> = _activeRequest.asStateFlow()

    suspend fun obtainToken(
        origin: String,
        siteKey: String = DEFAULT_SITE_KEY,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deferred = CompletableDeferred<String>()
        val id = nextId.incrementAndGet()
        val previous: CompletableDeferred<String>?
        synchronized(lock) {
            previous = pendingDeferred
            pendingDeferred = deferred
            _activeRequest.value = TurnstileRequest(
                id = id,
                origin = origin.trimEnd('/'),
                siteKey = siteKey,
                isInteractive = false,
            )
        }
        previous?.cancel(CancellationException("Replaced by a newer verification request."))

        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (_: TimeoutCancellationException) {
            throw IllegalStateException("Verification timed out. Please check your connection and try again.")
        } finally {
            synchronized(lock) {
                if (_activeRequest.value?.id == id) {
                    _activeRequest.value = null
                    pendingDeferred = null
                }
            }
        }
    }

    fun onToken(requestId: Long, token: String) {
        val cleaned = token.trim()
        if (cleaned.isEmpty()) return
        val deferred: CompletableDeferred<String>?
        synchronized(lock) {
            if (_activeRequest.value?.id != requestId) return
            deferred = pendingDeferred
        }
        deferred?.complete(cleaned)
    }

    fun onInteractive(requestId: Long) {
        synchronized(lock) {
            val cur = _activeRequest.value ?: return
            if (cur.id != requestId || cur.isInteractive) return
            _activeRequest.value = cur.copy(isInteractive = true)
        }
    }

    fun onError(requestId: Long, detail: String) {
        val deferred: CompletableDeferred<String>?
        synchronized(lock) {
            if (_activeRequest.value?.id != requestId) return
            deferred = pendingDeferred
        }
        deferred?.completeExceptionally(IllegalStateException(formatError(detail)))
    }

    fun onWebViewUnavailable(requestId: Long, cause: Throwable? = null) {
        val deferred: CompletableDeferred<String>?
        synchronized(lock) {
            if (_activeRequest.value?.id != requestId) return
            deferred = pendingDeferred
        }
        deferred?.completeExceptionally(
            TurnstileUnavailableException("In-app verification unavailable.", cause),
        )
    }

    fun cancel() {
        val deferred: CompletableDeferred<String>?
        synchronized(lock) {
            deferred = pendingDeferred
            pendingDeferred = null
            _activeRequest.value = null
        }
        deferred?.cancel(CancellationException("Verification was cancelled."))
    }

    companion object {
        const val DEFAULT_SITE_KEY = "0x4AAAAAADgM6tUts1W1i5qZ"
        const val TIMEOUT_MS = 30_000L

        internal fun formatError(detail: String): String {
            val trimmed = detail.trim().trim(':')
            if (trimmed.isEmpty()) {
                return "Verification failed. Please try again."
            }
            if (trimmed.all { it.isDigit() }) {
                return "Verification failed (Turnstile $trimmed). Please try again."
            }
            return "Verification could not load. Check your connection and try again."
        }

        fun turnstileHtml(siteKey: String): String {
            val safeSiteKey = siteKey.replace(Regex("[^A-Za-z0-9_-]"), "")
            return """
                <!DOCTYPE html>
                <html>
                <head>
                    <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
                    <style>
                        html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: transparent; color-scheme: dark; }
                        body { display: flex; align-items: center; justify-content: center; overflow: hidden; }
                        #turnstile-container { width: 100%; display: flex; justify-content: center; }
                    </style>
                </head>
                <body>
                    <div id="turnstile-container">
                        <div class="cf-turnstile"
                             data-sitekey="$safeSiteKey"
                             data-callback="onTurnstileSuccess"
                             data-error-callback="onTurnstileError"
                             data-before-interactive-callback="onTurnstileInteractive"
                             data-after-interactive-callback="onTurnstileInteractiveDone"
                             data-appearance="interaction-only"
                             data-size="flexible"
                             data-theme="dark"></div>
                    </div>
                    <script>
                        function onTurnstileSuccess(token) {
                            try { window.SealDropTurnstile.onSuccess(String(token || '')); } catch (e) {}
                        }
                        function onTurnstileError(code) {
                            try { window.SealDropTurnstile.onError(String(code || '')); } catch (e) {}
                        }
                        function onTurnstileInteractive() {
                            try { window.SealDropTurnstile.onInteractive(); } catch (e) {}
                        }
                        function onTurnstileInteractiveDone() {}
                        window.onerror = function(message) {
                            onTurnstileError('js ' + message);
                        };
                        window.addEventListener('unhandledrejection', function(event) {
                            onTurnstileError('promise ' + (event.reason || 'error'));
                        });
                    </script>
                    <script>
                        (function() {
                            var script = document.createElement('script');
                            script.src = 'https://challenges.cloudflare.com/turnstile/v0/api.js';
                            script.async = true;
                            script.defer = true;
                            script.onerror = function() {
                                onTurnstileError('script load failed');
                            };
                            document.head.appendChild(script);
                        })();
                    </script>
                </body>
                </html>
            """.trimIndent()
        }
    }
}
