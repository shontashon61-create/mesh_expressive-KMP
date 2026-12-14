@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ru.mesh.expressive.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieDomain
import platform.Foundation.NSHTTPCookieName
import platform.Foundation.NSHTTPCookiePath
import platform.Foundation.NSHTTPCookieSecure
import platform.Foundation.NSHTTPCookieValue
import platform.Foundation.NSError
import platform.darwin.NSObject
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.WKHTTPCookieStore
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import ru.mesh.expressive.data.remote.IosOriginPolicy
import ru.mesh.expressive.data.remote.RegionRegistry

@Composable
actual fun rememberPlatformTestWebViewController(): PlatformTestWebViewController {
    return remember { PlatformTestWebViewController(supportsAiExtraction = false) }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun PlatformTestWebView(
    url: String,
    title: String,
    authToken: String,
    contingentGuid: String,
    isCollege: Boolean,
    apiSchoolUrl: String,
    apiBaseUrl: String,
    isGosuslugiProvider: Boolean,
    epguSessionId: String,
    epguAccessToken: String,
    epguUserId: String,
    isDarkTheme: Boolean,
    controller: PlatformTestWebViewController,
    onProgressChanged: (Int) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    onErrorChanged: (String?) -> Unit,
    onAiPromptExtracted: (String) -> Unit,
    modifier: Modifier
) {
    val progressState = rememberUpdatedState(onProgressChanged)
    val loadingState = rememberUpdatedState(onLoadingChanged)
    val errorState = rememberUpdatedState(onErrorChanged)
    var webViewRef by remember { mutableStateOf<WKWebView?>(null) }
    var navigationDelegateRef by remember { mutableStateOf<MeshTestWebViewNavigationDelegate?>(null) }

    DisposableEffect(controller) {
        onDispose { controller.onReload = null }
    }

    LaunchedEffect(isDarkTheme, webViewRef) {
        webViewRef?.evaluateJavaScript(buildThemeScript(isDarkTheme), completionHandler = null)
    }

    key(
        url,
        authToken,
        contingentGuid,
        isCollege,
        apiSchoolUrl,
        apiBaseUrl,
        isGosuslugiProvider,
        epguSessionId,
        epguAccessToken,
        epguUserId
    ) {
        UIKitView(
            factory = {
                val region = RegionRegistry.currentRegion
                val approved = IosOriginPolicy.webHosts(region)
                val pageHost = IosOriginPolicy.host(url)?.takeIf { it in approved }
                val config = WKWebViewConfiguration().apply {
                    // Do not seed or reuse global WebKit cookies across profiles or regions.
                    websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
                }
                val webView = WKWebView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = config)
                webViewRef = webView
                val allowedHosts = setOfNotNull(pageHost)
                webView.configuration.userContentController.addUserScript(
                    WKUserScript(
                        buildDocumentStartScript(allowedHosts, isDarkTheme),
                        WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                        true
                    )
                )

                val delegate = MeshTestWebViewNavigationDelegate(
                    approvedHosts = approved,
                    onProgress = { value -> progressState.value(value) },
                    onLoading = { value -> loadingState.value(value) },
                    onError = { value -> errorState.value(value) }
                )
                webView.navigationDelegate = delegate
                navigationDelegateRef = delegate

                val requestUrl = NSURL.URLWithString(url)
                if (requestUrl == null || pageHost == null || requestUrl.host?.lowercase() != pageHost ||
                    region.apiSchoolUrl != apiSchoolUrl || region.apiBaseUrl != apiBaseUrl ||
                    region.isGosuslugiProvider != isGosuslugiProvider || region.isCollege != isCollege
                ) {
                    loadingState.value(false)
                    progressState.value(0)
                    errorState.value("Не удалось подтвердить адрес задания для выбранного региона")
                } else {
                    loadingState.value(true)
                    progressState.value(0)
                    val cookieSpecs = if (pageHost == region.apiHost || pageHost == region.portalHost ||
                        pageHost == "uchebnik.mos.ru"
                    ) buildCookieSpecs(
                        authToken = authToken,
                        contingentGuid = contingentGuid,
                        isCollege = isCollege,
                        pageHost = pageHost,
                        isGosuslugiProvider = isGosuslugiProvider,
                        epguSessionId = epguSessionId,
                        epguAccessToken = epguAccessToken,
                        epguUserId = epguUserId
                    ) else emptyList()
                    loadAfterCookies(webView, requestUrl, cookieSpecs)
                }
                webView
            },
            update = { webView ->
                controller.onReload = {
                    errorState.value(null)
                    loadingState.value(true)
                    progressState.value(0)
                    webView.reload()
                }
            },
            modifier = modifier.fillMaxSize()
        )
    }
}

private data class TestWebCookie(
    val name: String,
    val value: String,
    val domain: String
)

private fun buildCookieSpecs(
    authToken: String,
    contingentGuid: String,
    isCollege: Boolean,
    pageHost: String,
    isGosuslugiProvider: Boolean,
    epguSessionId: String,
    epguAccessToken: String,
    epguUserId: String
): List<TestWebCookie> = buildList {
    // Only the original document's verified host gets app cookies, never a parent domain.
    if (isGosuslugiProvider) {
        if (epguSessionId.isNotBlank()) add(TestWebCookie("sp_session", epguSessionId.trim(), pageHost))
        if (epguAccessToken.isNotBlank()) add(TestWebCookie("acc_t", epguAccessToken.trim(), pageHost))
        if (epguUserId.isNotBlank()) add(TestWebCookie("u", epguUserId.trim(), pageHost))
    } else if (authToken.isNotBlank()) {
        add(TestWebCookie("aupd_token", authToken, pageHost))
        add(TestWebCookie("aupd_current_role", if (isCollege) "2:32" else "2:1", pageHost))
        if (contingentGuid.isNotBlank()) add(TestWebCookie("student_person_id", contingentGuid, pageHost))
    }
}

private fun toNativeCookie(spec: TestWebCookie): NSHTTPCookie? {
    val properties = mutableMapOf<Any?, Any?>(
        NSHTTPCookieName to spec.name,
        NSHTTPCookieValue to spec.value,
        NSHTTPCookieDomain to spec.domain,
        NSHTTPCookiePath to "/"
    )
    properties[NSHTTPCookieSecure] = "TRUE"
    return NSHTTPCookie.cookieWithProperties(properties)
}

@OptIn(ExperimentalForeignApi::class)
private fun loadAfterCookies(
    webView: WKWebView,
    requestUrl: NSURL,
    cookieSpecs: List<TestWebCookie>
) {
    val request = NSURLRequest.requestWithURL(requestUrl)
    val cookies = cookieSpecs.mapNotNull(::toNativeCookie)
    if (cookies.isEmpty()) {
        webView.loadRequest(request)
        return
    }

    val cookieStore: WKHTTPCookieStore = webView.configuration.websiteDataStore.httpCookieStore
    var remaining = cookies.size
    var didLoad = false
    cookies.forEach { cookie ->
        cookieStore.setCookie(cookie) {
            remaining -= 1
            if (remaining <= 0 && !didLoad) {
                didLoad = true
                webView.loadRequest(request)
            }
        }
    }
}

private fun buildDocumentStartScript(allowedHosts: Set<String>, isDarkTheme: Boolean): String {
    val hostList = allowedHosts.joinToString(",") { "'${it.replace("\\", "\\\\").replace("'", "\\'")}'" }
    val colorScheme = if (isDarkTheme) "dark" else "light"
    return """
        (() => {
          const applyTheme = () => {
            if (document.documentElement) document.documentElement.style.colorScheme = '$colorScheme';
          };
          if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', applyTheme, { once: true });
          } else {
            applyTheme();
          }
          const host = (location.hostname || '').toLowerCase();
          if ([$hostList].includes(host)) {
            document.cookie = 'auth_token=; Path=/; Max-Age=0';
            document.cookie = 'token=; Path=/; Max-Age=0';
          }
        })();
    """.trimIndent()
}

private fun buildThemeScript(isDarkTheme: Boolean): String {
    val colorScheme = if (isDarkTheme) "dark" else "light"
    return "if (document.documentElement) document.documentElement.style.colorScheme = '$colorScheme';"
}

private class MeshTestWebViewNavigationDelegate(
    private val approvedHosts: Set<String>,
    private val onProgress: (Int) -> Unit,
    private val onLoading: (Boolean) -> Unit,
    private val onError: (String?) -> Unit
) : NSObject(), WKNavigationDelegateProtocol {
    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit
    ) {
        val target = decidePolicyForNavigationAction.request.URL
        val host = target?.absoluteString?.let(IosOriginPolicy::host)
        if (host != null && host in approvedHosts && target?.host?.lowercase() == host) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        } else {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
            if (decidePolicyForNavigationAction.targetFrame?.mainFrame != false) {
                onLoading(false)
                onProgress(0)
                onError("Переход на неподтверждённый адрес задания отменён")
            }
        }
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) {
        onError(null)
        onLoading(true)
        onProgress(5)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didCommitNavigation: WKNavigation?) {
        onProgress(60)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        onLoading(false)
        onProgress(100)
    }

    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        didFailProvisionalNavigation: WKNavigation?,
        withError: NSError
    ) {
        reportFailure(withError)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) {
        reportFailure(withError)
    }

    private fun reportFailure(error: NSError) {
        onLoading(false)
        onProgress(0)
        if (error.code.toInt() != -999) {
            onError("Не удалось открыть страницу: ${error.localizedDescription}")
        }
    }
}
