package io.sealdrop.app.auth

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.sealdrop.app.R
import io.sealdrop.app.theme.SealColors

private const val JS_BRIDGE_NAME = "SealDropTurnstile"
private const val TURNSTILE_HOST = "challenges.cloudflare.com"

private class TurnstileJsBridge(
    private val requestId: Long,
    private val manager: TurnstileManager,
) {
    @JavascriptInterface
    fun onSuccess(token: String) {
        manager.onToken(requestId, token)
    }

    @JavascriptInterface
    fun onInteractive() {
        manager.onInteractive(requestId)
    }

    @JavascriptInterface
    fun onError(detail: String) {
        manager.onError(requestId, detail)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TurnstileOverlayHost(
    request: TurnstileRequest,
    manager: TurnstileManager,
) {
    val context = LocalContext.current
    val allowedHost = remember(request.origin) {
        runCatching { Uri.parse(request.origin).host?.lowercase() }.getOrNull()
    }

    val webViewResult = remember(request.id) {
        runCatching {
            WebView(context).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                runCatching {
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                }
                addJavascriptInterface(TurnstileJsBridge(request.id, manager), JS_BRIDGE_NAME)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        webReq: WebResourceRequest?,
                    ): Boolean {
                        val uri = webReq?.url ?: return true
                        val scheme = uri.scheme?.lowercase() ?: return true
                        val host = uri.host?.lowercase() ?: return true
                        val allowed = scheme == "https" &&
                            (host == TURNSTILE_HOST || (allowedHost != null && host == allowedHost))
                        return !allowed
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        webReq: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (webReq?.isForMainFrame == true) {
                            manager.onError(request.id, "network")
                        }
                    }
                }
                loadDataWithBaseURL(
                    request.origin,
                    TurnstileManager.turnstileHtml(request.siteKey),
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        }
    }

    val webView = webViewResult.getOrNull()
    if (webView == null) {
        val cause = webViewResult.exceptionOrNull()
        LaunchedEffect(request.id) {
            manager.onWebViewUnavailable(request.id, cause)
        }
        return
    }

    DisposableEffect(request.id) {
        onDispose {
            runCatching { webView.removeJavascriptInterface(JS_BRIDGE_NAME) }
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }
    }

    if (request.isInteractive) {
        BackHandler { manager.cancel() }
    }

    // Keep the exact same WebView mounted at full card dimensions so Cloudflare runs
    // unthrottled without reloading when switching from silent to interactive mode.
    val backdropModifier = if (request.isInteractive) {
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(enabled = false) {}
    } else {
        Modifier
            .fillMaxSize()
            .alpha(0.01f)
    }

    Box(
        modifier = backdropModifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(340.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(SealColors.BgRaised)
                .border(1.dp, SealColors.Border, RoundedCornerShape(24.dp))
                .padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Verification",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Complete the check to continue.",
                color = SealColors.TextSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            AndroidView(
                factory = { webView },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, SealColors.Border, RoundedCornerShape(14.dp))
                    .clickable(enabled = request.isInteractive) { manager.cancel() }
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = SealColors.TextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
