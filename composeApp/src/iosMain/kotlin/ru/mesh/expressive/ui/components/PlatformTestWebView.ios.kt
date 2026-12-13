@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ru.mesh.expressive.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.ObjCSignatureOverride
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieDomain
import platform.Foundation.NSHTTPCookieMaximumAge
import platform.Foundation.NSHTTPCookieName
import platform.Foundation.NSHTTPCookiePath
import platform.Foundation.NSHTTPCookieSecure
import platform.Foundation.NSHTTPCookieValue
import platform.Foundation.NSSelectorFromString
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.UIKit.UIApplication
import platform.UIKit.UIBarButtonItem
import platform.UIKit.UIBarButtonSystemItem
import platform.UIKit.UIColor
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UINavigationController
import platform.UIKit.UIRectEdgeNone
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.WebKit.WKHTTPCookieStore
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObject
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

@Composable
actual fun rememberPlatformTestWebViewController(): PlatformTestWebViewController {
    return remember { PlatformTestWebViewController(supportsAiExtraction = false) }
}

/**
 * The web page is shown on a NATIVE full-screen UINavigationController instead of a Compose UIKitView
 * inside a Compose Dialog: there the page could not be scrolled on iPhone (testers report: page
 * freezes). A native screen gives normal WKWebView touch handling. The composable only keeps the
 * lifecycle (present / reload / dismiss) and draws a plain background underneath.
 */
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
    val hostState = remember { mutableStateOf<NativeTestWebHost?>(null) }

    LaunchedEffect(isDarkTheme, hostState.value) {
        hostState.value?.applyTheme(isDarkTheme)
    }

    DisposableEffect(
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
        val host = NativeTestWebHost(
            title = title,
            url = url,
            authToken = authToken,
            contingentGuid = contingentGuid,
            isCollege = isCollege,
            apiSchoolUrl = apiSchoolUrl,
            apiBaseUrl = apiBaseUrl,
            epguSessionId = epguSessionId,
            epguAccessToken = epguAccessToken,
            epguUserId = epguUserId,
            isDarkTheme = isDarkTheme,
            onProgress = { value -> progressState.value(value) },
            onLoading = { value -> loadingState.value(value) },
            onError = { value -> errorState.value(value) },
            onCloseRequested = { controller.requestClose() }
        )
        hostState.value = host
        controller.onReload = { host.reload() }
        host.present()
        onDispose {
            controller.onReload = null
            host.dismiss()
            if (hostState.value === host) hostState.value = null
        }
    }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
}

private class NativeTestWebActions(
    private val onClose: () -> Unit,
    private val onReload: () -> Unit
) : NSObject() {
    @ObjCAction
    fun closeTapped() {
        onClose()
    }

    @ObjCAction
    fun reloadTapped() {
        onReload()
    }
}

private class NativeTestWebHost(
    private val title: String,
    private val url: String,
    private val authToken: String,
    private val contingentGuid: String,
    private val isCollege: Boolean,
    private val apiSchoolUrl: String,
    private val apiBaseUrl: String,
    private val epguSessionId: String,
    private val epguAccessToken: String,
    private val epguUserId: String,
    private val isDarkTheme: Boolean,
    private val onProgress: (Int) -> Unit,
    private val onLoading: (Boolean) -> Unit,
    private val onError: (String?) -> Unit,
    private val onCloseRequested: () -> Unit
) {
    private var navigation: UINavigationController? = null
    private var webView: WKWebView? = null
    private var navigationDelegate: MeshTestWebViewNavigationDelegate? = null
    private var actions: NativeTestWebActions? = null
    private var cancelled = false

    fun present() {
        val requestUrl = NSURL.URLWithString(url)
        if (requestUrl == null) {
            onLoading(false)
            onProgress(0)
            onError("Некорректная ссылка для теста")
            return
        }
        // The Compose dialog is still being presented at this point; wait for it so UIKit does not
        // refuse a second presentation.
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 400_000_000L), dispatch_get_main_queue()) {
            if (!cancelled) show(requestUrl)
        }
    }

    private fun show(requestUrl: NSURL) {
        val screen = UIViewController()
        screen.title = title.ifBlank { "Задание" }
        screen.edgesForExtendedLayout = UIRectEdgeNone
        screen.view.backgroundColor = if (isDarkTheme) UIColor.blackColor else UIColor.whiteColor

        val cookieTargets = listOf(
            apiSchoolUrl,
            apiBaseUrl,
            "https://school.mos.ru",
            "https://uchebnik.mos.ru"
        ).distinct()
        val allowedHosts = if (authToken.isNotBlank()) {
            cookieTargets.mapNotNull(::hostFor).toSet()
        } else {
            emptySet()
        }
        val configuration = WKWebViewConfiguration()
        // A bare WKWebView has no "Version/.. Safari/.." in its user agent; many school services (and their
        // anti-bot filters) answer "access blocked" to it. Identify as mobile Safari.
        configuration.applicationNameForUserAgent = "Version/18.0 Mobile/15E148 Safari/604.1"
        configuration.userContentController.addUserScript(
            WKUserScript(
                buildDocumentStartScript(allowedHosts, isDarkTheme),
                WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                true
            )
        )
        val web = WKWebView(frame = screen.view.bounds, configuration = configuration)
        web.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        web.allowsBackForwardNavigationGestures = true
        val delegate = MeshTestWebViewNavigationDelegate(
            onProgress = onProgress,
            onLoading = onLoading,
            onError = onError
        )
        web.navigationDelegate = delegate
        screen.view.addSubview(web)
        webView = web
        navigationDelegate = delegate

        val handler = NativeTestWebActions(
            onClose = onCloseRequested,
            onReload = { reload() }
        )
        actions = handler
        // KVC keeps the native navigation buttons available despite the missing UIKit property binding.
        val navigationItem = screen.valueForKey("navigationItem") as? NSObject
        navigationItem?.setValue(
            UIBarButtonItem(
                UIBarButtonSystemItem.UIBarButtonSystemItemClose,
                handler,
                NSSelectorFromString("closeTapped")
            ),
            forKey = "leftBarButtonItem"
        )
        navigationItem?.setValue(
            UIBarButtonItem(
                UIBarButtonSystemItem.UIBarButtonSystemItemRefresh,
                handler,
                NSSelectorFromString("reloadTapped")
            ),
            forKey = "rightBarButtonItem"
        )

        val nav = UINavigationController(rootViewController = screen)
        nav.modalPresentationStyle = UIModalPresentationFullScreen
        nav.overrideUserInterfaceStyle = if (isDarkTheme) {
            UIUserInterfaceStyle.UIUserInterfaceStyleDark
        } else {
            UIUserInterfaceStyle.UIUserInterfaceStyleLight
        }
        navigation = nav
        topViewController()?.presentViewController(nav, animated = true, completion = null)

        onLoading(true)
        onProgress(0)
        val cookieSpecs = buildCookieSpecs(
            authToken = authToken,
            contingentGuid = contingentGuid,
            isCollege = isCollege,
            apiSchoolUrl = apiSchoolUrl,
            apiBaseUrl = apiBaseUrl,
            epguSessionId = epguSessionId,
            epguAccessToken = epguAccessToken,
            epguUserId = epguUserId
        )
        loadAfterCookies(web, requestUrl, cookieSpecs)
    }

    fun reload() {
        val web = webView ?: return
        onError(null)
        onLoading(true)
        onProgress(0)
        web.reload()
    }

    fun applyTheme(dark: Boolean) {
        webView?.evaluateJavaScript(buildThemeScript(dark), completionHandler = null)
        navigation?.overrideUserInterfaceStyle = if (dark) {
            UIUserInterfaceStyle.UIUserInterfaceStyleDark
        } else {
            UIUserInterfaceStyle.UIUserInterfaceStyleLight
        }
    }

    fun dismiss() {
        cancelled = true
        val nav = navigation
        navigation = null
        webView?.stopLoading()
        webView?.navigationDelegate = null
        webView = null
        if (nav != null && nav.presentingViewController != null) {
            nav.dismissViewControllerAnimated(true, completion = null)
        }
    }

    private fun topViewController(): UIViewController? {
        var top: UIViewController = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return null
        while (true) {
            val next = top.presentedViewController ?: break
            top = next
        }
        return top
    }
}

private data class TestWebCookie(
    val name: String,
    val value: String,
    val domain: String,
    val secure: Boolean = true,
    val expiresImmediately: Boolean = false
)

private val meshCookieRoots = listOf(
    "mos.ru",
    "mosreg.ru",
    "tatar.ru",
    "admoblkaluga.ru",
    "05edu.ru",
    "72to.ru",
    "yanao.ru",
    "edu35.ru",
    "mso51.ru",
    "tvobr.ru",
    "edurb.ru"
)

private fun hostFor(url: String): String? =
    NSURL.URLWithString(url)?.host?.lowercase()?.takeIf { it.isNotBlank() }

private fun meshCookieDomain(host: String): String? =
    meshCookieRoots.firstOrNull { root -> host == root || host.endsWith(".$root") }?.let { ".$it" }

private fun buildCookieSpecs(
    authToken: String,
    contingentGuid: String,
    isCollege: Boolean,
    apiSchoolUrl: String,
    apiBaseUrl: String,
    epguSessionId: String,
    epguAccessToken: String,
    epguUserId: String
): List<TestWebCookie> {
    val cookies = mutableListOf<TestWebCookie>()
    val epguSession = epguSessionId.trim()
    val epguToken = epguAccessToken.trim()
    val epguUser = epguUserId.trim()
    if (epguSession.isNotBlank() || epguToken.isNotBlank() || epguUser.isNotBlank()) {
        if (epguSession.isNotBlank()) cookies += TestWebCookie("sp_session", epguSession, ".gosuslugi.ru")
        if (epguToken.isNotBlank()) cookies += TestWebCookie("acc_t", epguToken, ".gosuslugi.ru")
        if (epguUser.isNotBlank()) cookies += TestWebCookie("u", epguUser, ".gosuslugi.ru")
    }

    if (authToken.isNotBlank()) {
        val targets = listOf(
            apiSchoolUrl,
            apiBaseUrl,
            "https://school.mos.ru",
            "https://uchebnik.mos.ru"
        ).distinct()
        val rolePair = if (isCollege) "2:32" else "2:1"
        targets.mapNotNull(::hostFor).forEach { host ->
            val sharedDomain = meshCookieDomain(host)
            val clearDomains = buildList {
                add(host)
                if (sharedDomain != null && sharedDomain != host) add(sharedDomain)
            }
            clearDomains.forEach { domain ->
                cookies += TestWebCookie("auth_token", "", domain, expiresImmediately = true)
                cookies += TestWebCookie("token", "", domain, expiresImmediately = true)
            }
            val cookieDomain = sharedDomain ?: host
            cookies += TestWebCookie("aupd_token", authToken, cookieDomain)
            cookies += TestWebCookie("aupd_current_role", rolePair, cookieDomain)
            if (contingentGuid.isNotBlank()) {
                cookies += TestWebCookie("student_person_id", contingentGuid, cookieDomain)
            }
        }
    }

    return cookies.distinct()
}

private fun toNativeCookie(spec: TestWebCookie): NSHTTPCookie? {
    val properties = mutableMapOf<Any?, Any?>(
        NSHTTPCookieName to spec.name,
        NSHTTPCookieValue to spec.value,
        NSHTTPCookieDomain to spec.domain,
        NSHTTPCookiePath to "/"
    )
    if (spec.secure) properties[NSHTTPCookieSecure] = "TRUE"
    if (spec.expiresImmediately) properties[NSHTTPCookieMaximumAge] = "0"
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
    private val onProgress: (Int) -> Unit,
    private val onLoading: (Boolean) -> Unit,
    private val onError: (String?) -> Unit
) : NSObject(), WKNavigationDelegateProtocol {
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
