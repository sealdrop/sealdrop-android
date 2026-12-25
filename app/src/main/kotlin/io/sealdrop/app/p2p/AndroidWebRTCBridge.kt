package io.sealdrop.app.p2p

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import io.sealdrop.core.api.P2PIceServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class P2PSessionDescription(
    val type: String,
    val sdp: String? = null,
)

@Serializable
data class P2PIceCandidatePayload(
    val candidate: String? = null,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null,
)

/**
 * Mockable WebRTC DataChannel transport abstraction so `P2PSessionManager` is unit-testable on JVM
 * without pulling in native WebRTC `.so` binaries or Play Services.
 */
interface P2PWebRTCTransport {
    var onIceCandidate: ((P2PIceCandidatePayload) -> Unit)?
    var onConnectionStateChange: ((connectionState: String, iceConnectionState: String) -> Unit)?
    var onDataChannelOpen: (() -> Unit)?
    var onDataChannelClose: (() -> Unit)?
    var onDataChannelMessage: ((ByteArray) -> Unit)?
    var onBufferedAmountLow: (() -> Unit)?

    suspend fun prepare()
    suspend fun createPeerConnection(iceServers: List<P2PIceServer>, isOfferer: Boolean)
    suspend fun createOffer(iceRestart: Boolean): P2PSessionDescription
    suspend fun setRemoteOfferAndCreateAnswer(offer: P2PSessionDescription): P2PSessionDescription
    suspend fun setRemoteDescription(description: P2PSessionDescription)
    suspend fun addIceCandidate(candidate: P2PIceCandidatePayload)
    suspend fun sendFrames(frames: List<ByteArray>): Int
    suspend fun getBufferedAmount(): Int = 0
    suspend fun closePeerConnection()
    fun teardown()
}

/**
 * Zero-dependency WebRTC transport backed by a hidden system Chromium `WebView`.
 * Never receives master keys, signaling keys, or plaintext file bytes — only encrypted frames
 * and encrypted SDP/ICE messages exchanged via a single `@JavascriptInterface`.
 */
class AndroidWebViewWebRTCBridge(
    private val context: Context,
) : P2PWebRTCTransport {
    override var onIceCandidate: ((P2PIceCandidatePayload) -> Unit)? = null
    override var onConnectionStateChange: ((connectionState: String, iceConnectionState: String) -> Unit)? = null
    override var onDataChannelOpen: (() -> Unit)? = null
    override var onDataChannelClose: (() -> Unit)? = null
    override var onDataChannelMessage: ((ByteArray) -> Unit)? = null
    override var onBufferedAmountLow: (() -> Unit)? = null

    private val _webViewFlow = MutableStateFlow<WebView?>(null)
    val webViewFlow: StateFlow<WebView?> = _webViewFlow.asStateFlow()

    private val nextCallId = AtomicLong(0L)
    private val pendingCalls = ConcurrentHashMap<String, CompletableDeferred<String>>()

    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var readyDeferred: CompletableDeferred<Unit>? = null

    @Volatile
    private var isPrepared = false

    private val jsBridge = object {
        @JavascriptInterface
        fun onReady() {
            readyDeferred?.complete(Unit)
        }

        @JavascriptInterface
        fun onResult(callId: String, jsonResult: String) {
            pendingCalls.remove(callId)?.complete(jsonResult)
        }

        @JavascriptInterface
        fun onError(callId: String, errorMessage: String) {
            pendingCalls.remove(callId)?.completeExceptionally(
                IllegalStateException(errorMessage.ifBlank { "WebRTC bridge error." }),
            )
        }

        @JavascriptInterface
        fun onEvent(jsonEvent: String) {
            runCatching {
                val obj = JSONObject(jsonEvent)
                when (obj.optString("kind")) {
                    "ice" -> {
                        val mid = if (obj.isNull("sdpMid")) null else obj.optString("sdpMid")
                        val idx = if (obj.isNull("sdpMLineIndex")) null else obj.optInt("sdpMLineIndex")
                        onIceCandidate?.invoke(
                            P2PIceCandidatePayload(
                                candidate = obj.optString("candidate", ""),
                                sdpMid = mid,
                                sdpMLineIndex = idx,
                            ),
                        )
                    }
                    "connState" -> {
                        val conn = obj.optString("connectionState", "new")
                        val ice = obj.optString("iceConnectionState", "new")
                        onConnectionStateChange?.invoke(conn, ice)
                    }
                    "dcOpen" -> onDataChannelOpen?.invoke()
                    "dcClose" -> onDataChannelClose?.invoke()
                    "dcLow" -> onBufferedAmountLow?.invoke()
                    "dcMsg" -> {
                        val b64 = obj.optString("data", "")
                        if (b64.isNotEmpty()) {
                            val bytes = Base64.decode(b64, Base64.NO_WRAP)
                            onDataChannelMessage?.invoke(bytes)
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun prepare() {
        if (isPrepared && webView != null) return
        teardownInternal()

        val ready = CompletableDeferred<Unit>()
        readyDeferred = ready

        withContext(Dispatchers.Main.immediate) {
            val view = WebView(context).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                addJavascriptInterface(jsBridge, JS_BRIDGE_NAME)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val target = request?.url?.toString() ?: return true
                        return target != "about:blank" && !target.startsWith(BRIDGE_ORIGIN)
                    }
                }
                loadDataWithBaseURL(BRIDGE_ORIGIN, BRIDGE_HTML, "text/html", "UTF-8", null)
            }
            webView = view
            _webViewFlow.value = view
        }

        try {
            withTimeout(PREPARE_TIMEOUT_MS) {
                ready.await()
            }
            isPrepared = true
        } catch (err: TimeoutCancellationException) {
            teardown()
            throw IllegalStateException("WebRTC engine timed out while initializing.", err)
        } catch (err: Throwable) {
            teardown()
            throw err
        }
    }

    override suspend fun createPeerConnection(iceServers: List<P2PIceServer>, isOfferer: Boolean) {
        val serversArray = JSONArray()
        for (server in iceServers) {
            val obj = JSONObject()
            val urls = JSONArray()
            server.urls.forEach { urls.put(it) }
            obj.put("urls", urls)
            if (!server.username.isNullOrEmpty()) obj.put("username", server.username)
            if (!server.credential.isNullOrEmpty()) obj.put("credential", server.credential)
            serversArray.put(obj)
        }
        invokeJs(
            "window.sdCreatePC",
            listOf(serversArray.toString(), isOfferer.toString(), LOW_WATER_BYTES.toString()),
        )
    }

    override suspend fun createOffer(iceRestart: Boolean): P2PSessionDescription {
        val raw = invokeJs("window.sdCreateOffer", listOf(iceRestart.toString()))
        return decodeDescription(raw)
    }

    override suspend fun setRemoteOfferAndCreateAnswer(
        offer: P2PSessionDescription,
    ): P2PSessionDescription {
        val raw = invokeJs(
            "window.sdSetRemoteOfferAndCreateAnswer",
            listOf(JSONObject.quote(offer.type), JSONObject.quote(offer.sdp.orEmpty())),
        )
        return decodeDescription(raw)
    }

    override suspend fun setRemoteDescription(description: P2PSessionDescription) {
        invokeJs(
            "window.sdSetRemoteDescription",
            listOf(JSONObject.quote(description.type), JSONObject.quote(description.sdp.orEmpty())),
        )
    }

    override suspend fun addIceCandidate(candidate: P2PIceCandidatePayload) {
        val midArg = candidate.sdpMid?.let { JSONObject.quote(it) } ?: "null"
        val idxArg = candidate.sdpMLineIndex?.toString() ?: "null"
        invokeJs(
            "window.sdAddIceCandidate",
            listOf(JSONObject.quote(candidate.candidate.orEmpty()), midArg, idxArg),
        )
    }

    override suspend fun sendFrames(frames: List<ByteArray>): Int {
        if (frames.isEmpty()) return 0
        val arr = JSONArray()
        for (frame in frames) {
            arr.put(Base64.encodeToString(frame, Base64.NO_WRAP))
        }
        val raw = invokeJs("window.sdSendFrames", listOf(arr.toString()))
        return runCatching { JSONObject(raw).optInt("bufferedAmount", 0) }.getOrDefault(0)
    }

    override suspend fun getBufferedAmount(): Int {
        if (webView == null || !isPrepared) return 0
        return runCatching {
            val raw = invokeJs("window.sdGetBufferedAmount", emptyList(), timeoutMs = CLOSE_TIMEOUT_MS)
            JSONObject(raw).optInt("bufferedAmount", 0)
        }.getOrDefault(0)
    }

    override suspend fun closePeerConnection() {
        if (webView == null || !isPrepared) return
        runCatching {
            invokeJs("window.sdClosePC", emptyList(), timeoutMs = CLOSE_TIMEOUT_MS)
        }
    }

    override fun teardown() {
        teardownInternal()
    }

    private fun teardownInternal() {
        isPrepared = false
        readyDeferred?.cancel(CancellationException("WebRTC bridge closed."))
        readyDeferred = null
        val calls = pendingCalls.values.toList()
        pendingCalls.clear()
        calls.forEach { it.cancel(CancellationException("WebRTC bridge closed.")) }

        val existing = webView
        webView = null
        _webViewFlow.value = null
        if (existing != null) {
            val destroyAction = Runnable {
                runCatching { existing.removeJavascriptInterface(JS_BRIDGE_NAME) }
                runCatching {
                    existing.stopLoading()
                    existing.loadUrl("about:blank")
                    existing.clearHistory()
                    (existing.parent as? ViewGroup)?.removeView(existing)
                    existing.destroy()
                }
            }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                destroyAction.run()
            } else {
                existing.post(destroyAction)
            }
        }
    }

    private suspend fun invokeJs(
        fnName: String,
        jsArgs: List<String>,
        timeoutMs: Long = RPC_TIMEOUT_MS,
    ): String {
        val view = webView ?: throw IllegalStateException("WebRTC engine is not ready.")
        val callId = nextCallId.incrementAndGet().toString()
        val deferred = CompletableDeferred<String>()
        pendingCalls[callId] = deferred
        val argsWithId = buildString {
            append(JSONObject.quote(callId))
            for (arg in jsArgs) {
                append(',')
                append(arg)
            }
        }
        val script = "$fnName($argsWithId);"
        withContext(Dispatchers.Main.immediate) {
            if (webView !== view) {
                deferred.cancel(CancellationException("WebRTC bridge closed."))
            } else {
                view.evaluateJavascript(script, null)
            }
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pendingCalls.remove(callId)
        }
    }

    private fun decodeDescription(rawJson: String): P2PSessionDescription {
        val obj = JSONObject(rawJson)
        val type = obj.optString("type", "")
        require(type.isNotEmpty()) { "WebRTC engine returned an invalid session description." }
        val sdp = if (obj.isNull("sdp")) null else obj.optString("sdp")
        return P2PSessionDescription(type = type, sdp = sdp)
    }

    companion object {
        private const val JS_BRIDGE_NAME = "SealDropWebRTC"
        private const val BRIDGE_ORIGIN = "https://sealdrop.io"
        private const val LOW_WATER_BYTES = 262_144
        private const val PREPARE_TIMEOUT_MS = 15_000L
        private const val RPC_TIMEOUT_MS = 20_000L
        private const val CLOSE_TIMEOUT_MS = 5_000L

        private val BRIDGE_HTML = """
            <!doctype html>
            <html>
            <head><meta charset="utf-8"></head>
            <body>
            <script>
            (() => {
              let pc = null;
              let dc = null;
              let gen = 0;

              const postEvent = (payload) => {
                try { window.SealDropWebRTC.onEvent(JSON.stringify(payload)); } catch (_) {}
              };
              const resolveCall = (id, obj) => {
                try { window.SealDropWebRTC.onResult(String(id), JSON.stringify(obj == null ? {} : obj)); } catch (_) {}
              };
              const rejectCall = (id, err) => {
                try { window.SealDropWebRTC.onError(String(id), String(err && err.message ? err.message : err || 'error')); } catch (_) {}
              };

              const b64ToBytes = (b64) => {
                const bin = atob(b64);
                const out = new Uint8Array(bin.length);
                for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
                return out;
              };

              const bytesToB64 = (bytes) => {
                let bin = '';
                const step = 8192;
                for (let i = 0; i < bytes.length; i += step) {
                  const end = Math.min(i + step, bytes.length);
                  let chunk = '';
                  for (let j = i; j < end; j++) chunk += String.fromCharCode(bytes[j]);
                  bin += chunk;
                }
                return btoa(bin);
              };

              const detachDC = (ch) => {
                if (!ch) return;
                ch.onopen = null;
                ch.onmessage = null;
                ch.onclose = null;
                ch.onerror = null;
                ch.onbufferedamountlow = null;
                try { ch.close(); } catch (_) {}
              };

              const detachPC = (conn) => {
                if (!conn) return;
                conn.onicecandidate = null;
                conn.onconnectionstatechange = null;
                conn.oniceconnectionstatechange = null;
                conn.ondatachannel = null;
                try { conn.close(); } catch (_) {}
              };

              const wireDC = (ch, myGen, lowWater) => {
                ch.binaryType = 'arraybuffer';
                if (typeof lowWater === 'number') {
                  ch.bufferedAmountLowThreshold = lowWater;
                }
                ch.onopen = () => {
                  if (myGen === gen && ch === dc) postEvent({ kind: 'dcOpen' });
                };
                ch.onclose = () => {
                  if (myGen === gen && ch === dc) postEvent({ kind: 'dcClose' });
                };
                ch.onbufferedamountlow = () => {
                  if (myGen === gen && ch === dc) postEvent({ kind: 'dcLow' });
                };
                ch.onmessage = (ev) => {
                  if (myGen !== gen || ch !== dc) return;
                  if (ev.data instanceof ArrayBuffer) {
                    postEvent({ kind: 'dcMsg', data: bytesToB64(new Uint8Array(ev.data)) });
                  }
                };
                if (ch.readyState === 'open') postEvent({ kind: 'dcOpen' });
              };

              const closeInternal = () => {
                gen += 1;
                detachDC(dc);
                detachPC(pc);
                dc = null;
                pc = null;
              };

              window.sdClosePC = (id) => {
                try {
                  closeInternal();
                  resolveCall(id, { ok: true });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              window.sdCreatePC = (id, iceServers, isOfferer, lowWater) => {
                try {
                  closeInternal();
                  const myGen = gen;
                  const conn = new RTCPeerConnection({
                    iceServers: Array.isArray(iceServers) ? iceServers : []
                  });
                  pc = conn;

                  conn.onicecandidate = (ev) => {
                    if (myGen !== gen || conn !== pc || !ev.candidate) return;
                    const j = ev.candidate.toJSON();
                    postEvent({
                      kind: 'ice',
                      candidate: j.candidate || '',
                      sdpMid: j.sdpMid == null ? null : j.sdpMid,
                      sdpMLineIndex: j.sdpMLineIndex == null ? null : j.sdpMLineIndex
                    });
                  };

                  const emitState = () => {
                    if (myGen !== gen || conn !== pc) return;
                    postEvent({
                      kind: 'connState',
                      connectionState: conn.connectionState || 'new',
                      iceConnectionState: conn.iceConnectionState || 'new'
                    });
                  };
                  conn.onconnectionstatechange = emitState;
                  conn.oniceconnectionstatechange = emitState;

                  if (isOfferer) {
                    const ch = conn.createDataChannel('sealdrop-p2p', { ordered: true });
                    dc = ch;
                    wireDC(ch, myGen, lowWater);
                  } else {
                    conn.ondatachannel = (ev) => {
                      if (myGen !== gen || conn !== pc) return;
                      dc = ev.channel;
                      wireDC(dc, myGen, lowWater);
                    };
                  }
                  resolveCall(id, { ok: true });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              window.sdCreateOffer = async (id, iceRestart) => {
                try {
                  if (!pc) throw new Error('no peer connection');
                  const offer = await pc.createOffer(iceRestart ? { iceRestart: true } : undefined);
                  await pc.setLocalDescription(offer);
                  const ld = pc.localDescription || offer;
                  resolveCall(id, { type: ld.type, sdp: ld.sdp || '' });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              window.sdSetRemoteOfferAndCreateAnswer = async (id, type, sdp) => {
                try {
                  if (!pc) throw new Error('no peer connection');
                  await pc.setRemoteDescription({ type, sdp });
                  const answer = await pc.createAnswer();
                  await pc.setLocalDescription(answer);
                  const ld = pc.localDescription || answer;
                  resolveCall(id, { type: ld.type, sdp: ld.sdp || '' });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              window.sdSetRemoteDescription = async (id, type, sdp) => {
                try {
                  if (!pc) throw new Error('no peer connection');
                  await pc.setRemoteDescription({ type, sdp });
                  resolveCall(id, { ok: true });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              window.sdAddIceCandidate = async (id, candidate, sdpMid, sdpMLineIndex) => {
                try {
                  if (pc) {
                    await pc.addIceCandidate({ candidate, sdpMid, sdpMLineIndex });
                  }
                  resolveCall(id, { ok: true });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              window.sdSendFrames = (id, frames) => {
                try {
                  if (!dc || dc.readyState !== 'open') throw new Error('data channel not open');
                  for (let i = 0; i < frames.length; i++) {
                    dc.send(b64ToBytes(frames[i]));
                  }
                  resolveCall(id, { bufferedAmount: dc.bufferedAmount || 0 });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              window.sdGetBufferedAmount = (id) => {
                try {
                  resolveCall(id, { bufferedAmount: dc ? (dc.bufferedAmount || 0) : 0 });
                } catch (err) {
                  rejectCall(id, err);
                }
              };

              try { window.SealDropWebRTC.onReady(); } catch (_) {}
            })();
            </script>
            </body>
            </html>
        """.trimIndent()
    }
}
