package ru.mesh.expressive.ui.platform

import ru.mesh.expressive.util.AppLog
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun PlatformAuthWebView(
    url: String,
    onDeepLinkCaptured: (String) -> Unit,
    onError: (String) -> Unit,
    onOpenExternalBrowser: () -> Unit
) {
    val context = LocalContext.current
    var pageProgress by remember { mutableIntStateOf(0) }
    var isPageLoading by remember { mutableStateOf(true) }
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    val webViewStateBundle = rememberSaveable { Bundle() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.saveState(webViewStateBundle)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        javaScriptCanOpenWindowsAutomatically = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        userAgentString = userAgentString.replace("; wv", "")
                    }
                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)
                    cookieManager.setAcceptThirdPartyCookies(this, true)

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val reqUri = request?.url ?: return false
                            if (reqUri.scheme == "dnevnik-mes" || reqUri.scheme == "diary-po" || reqUri.scheme == "gosuslugi-school") {
                                onDeepLinkCaptured(reqUri.toString())
                                return true
                            }
                            if (reqUri.scheme != "http" && reqUri.scheme != "https") {
                                try {
                                    val intent = Intent(Intent.ACTION_VIEW, reqUri).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                } catch (error: Exception) {
                                    AppLog.w("Android.openExternalAuth", error)
                                }
                                return true
                            }
                            return false
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            isPageLoading = true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            isPageLoading = false
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true) {
                                isPageLoading = false
                                onError("Ошибка загрузки (${error?.errorCode}): ${error?.description}")
                            }
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?
                        ) {
                            handler?.cancel()
                            val failedUrl = error?.url.orEmpty()
                            val currentMainUrl = view?.url.orEmpty()
                            val isMainFrameSslError = failedUrl.isNotBlank() &&
                                (failedUrl == currentMainUrl ||
                                    failedUrl.contains("login.mos.ru") ||
                                    failedUrl.contains("gosuslugi.ru") ||
                                    ru.mesh.expressive.data.remote.RegionRegistry.isKnownSchoolHost(
                                        Uri.parse(failedUrl).host.orEmpty()
                                    ))
                            if (isMainFrameSslError) {
                                isPageLoading = false
                                onError("Ошибка SSL сертификата (${error?.primaryError}): $failedUrl")
                            }
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            pageProgress = newProgress
                            if (newProgress >= 100) isPageLoading = false
                        }
                    }

                    webViewRef = this
                    lastLoadedUrl = url
                    if (!webViewStateBundle.isEmpty) {
                        restoreState(webViewStateBundle)
                    } else {
                        loadUrl(url)
                    }
                }
            },
            update = { webView ->
                if (url.isNotBlank() && lastLoadedUrl != url) {
                    lastLoadedUrl = url
                    webView.loadUrl(url)
                }
            }
        )

        if (isPageLoading && pageProgress < 100) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
            )
        }
    }
}
