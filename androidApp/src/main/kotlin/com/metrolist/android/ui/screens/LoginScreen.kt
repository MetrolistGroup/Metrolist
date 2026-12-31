@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.util.AndroidRuntimeException
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.metrolist.android.ui.webViewSignInBlocked
import com.metrolist.innertubex.models.response.AccountsListResponse
import com.metrolist.shared.auth.AccountDiscoveryAction
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.auth.accountDiscoveryAction
import com.metrolist.shared.auth.hasSupportedYouTubeAuthCookie
import com.metrolist.shared.auth.selectionDataSyncId
import com.metrolist.shared.auth.singleAccountDataSyncId
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.authentication_data_extraction_failed
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.channel_switch_browse_hint
import com.metrolist.shared.generated.resources.choose_youtube_channel
import com.metrolist.shared.generated.resources.choose_youtube_channel_description
import com.metrolist.shared.generated.resources.complete_sign_in
import com.metrolist.shared.generated.resources.continue_action
import com.metrolist.shared.generated.resources.error
import com.metrolist.shared.generated.resources.login_failed_with_error
import com.metrolist.shared.generated.resources.login_webview_unavailable
import com.metrolist.shared.generated.resources.page_load_failed_with_error
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.sign_in_on_tv
import com.metrolist.shared.generated.resources.sign_in_to_youtube_music
import com.metrolist.shared.generated.resources.switch_youtube_channel
import com.metrolist.shared.generated.resources.token_login
import com.metrolist.shared.generated.resources.tv_sign_in_warning
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.AccountPickerList
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.sanitizeDataSyncId
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.utils.BlockScreenshots
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.logging.YtLogger
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private enum class LoginStage {
    Authenticating,
    CheckingAccounts,
    SelectingAccount,
    BrowsingAccounts,
    SwitchingAccount,
    Completing,
}

private val ATTEMPT_STAGES = setOf(LoginStage.CheckingAccounts, LoginStage.SelectingAccount, LoginStage.Completing)

internal data class AuthData(
    val cookie: String,
    val visitorData: String,
    val dataSyncId: String,
    val authUser: String,
)

private suspend fun awaitLoginAuthData(
    cookie: String,
    visitorData: Deferred<String?>,
    dataSyncId: Deferred<String?>,
    authUser: Deferred<String?>,
): AuthData? {
    fun String?.configValue() = this?.takeUnless { it.isBlank() || it == "null" || it == "undefined" }
    val visitor = visitorData.await().configValue() ?: return null
    return AuthData(
        cookie,
        visitor,
        dataSyncId
            .await()
            .configValue()
            ?.let(::sanitizeDataSyncId)
            .orEmpty(),
        authUser.await().configValue().orEmpty(),
    )
}

internal enum class LoginNavigationAction {
    LOAD_IN_CURRENT_WEBVIEW,
    LOAD_IN_MAIN_WEBVIEW,
    LOAD_DESKTOP_SITE,
    BLOCK,
}

// YouTube Music sends some Android browsers to its Play Store page instead of the web player.
private fun opensYouTubeMusicApp(url: String): Boolean =
    url.startsWith("https://play.google.com/store/", ignoreCase = true) ||
        url.startsWith("market://", ignoreCase = true) ||
        (url.startsWith("intent:", ignoreCase = true) && "package=com.google.android.apps.youtube.music;" in url)

internal fun loginNavigationAction(
    url: String,
    isPopup: Boolean,
): LoginNavigationAction {
    if (isPopup && url.equals("about:blank", ignoreCase = true)) {
        return LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW
    }
    if (opensYouTubeMusicApp(url)) return LoginNavigationAction.LOAD_DESKTOP_SITE
    val uri = runCatching { Url(url) }.getOrNull() ?: return LoginNavigationAction.BLOCK
    if (uri.protocol.name != "https" || uri.host.isEmpty() || uri.port != 443 || uri.user != null || uri.password != null) {
        return LoginNavigationAction.BLOCK
    }
    // Workspace accounts can redirect to an institution's identity provider.
    return if (isPopup) LoginNavigationAction.LOAD_IN_MAIN_WEBVIEW else LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW
}

private fun isYouTubeMusicUrl(url: String?): Boolean {
    val uri = runCatching { Url(url ?: return false) }.getOrNull() ?: return false
    return uri.protocol.name == "https" && uri.host == "music.youtube.com" && uri.port == 443 && uri.user == null && uri.password == null
}

private fun youTubeMusicCookie(): String? =
    CookieManager.getInstance().getCookie(YOUTUBE_MUSIC_URL)?.takeIf(::hasSupportedYouTubeAuthCookie)

// The host of an institution's identity provider can identify the user, and event logs are posted publicly.
private fun loginHostForLog(url: String?): String {
    val host = runCatching { Url(url.orEmpty()).host.lowercase() }.getOrNull().orEmpty()
    val isKnown = listOf("google.com", "youtube.com").any { host == it || host.endsWith(".$it") }
    return if (isKnown) host else "other"
}

/** The user agent Chromium sends for "Desktop site", so the claimed engine and version stay true. */
private fun desktopUserAgent(mobileUserAgent: String): String =
    mobileUserAgent
        .replaceFirst(Regex("""\([^)]*\)"""), "(X11; Linux x86_64)")
        .replace(Regex("""Version/\S+ """), "")
        .replace(" Mobile ", " ")

@SuppressLint("SetJavaScriptEnabled")
private fun WebSettings.configureForLogin(userAgent: String) {
    javaScriptEnabled = true
    domStorageEnabled = true
    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    allowFileAccess = false
    allowContentAccess = false
    setSupportZoom(true)
    builtInZoomControls = true
    displayZoomControls = false
    cacheMode = WebSettings.LOAD_DEFAULT
    setSupportMultipleWindows(true)
    userAgentString = userAgent
}

private fun WebView.disposeLoginWebView() {
    stopLoading()
    removeAllViews()
    destroy()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoginScreen(
    onNavigateBack: () -> Unit,
    onNavigateToTokenLogin: () -> Unit,
    isSwitchingChannel: Boolean = false,
) {
    if (webViewSignInBlocked(onNavigateBack, onNavigateToTokenLogin)) return
    BlockScreenshots()

    val scope = rememberCoroutineScope()
    val authManager = AuthManager()
    val coroutineScope = rememberCoroutineScope()
    var loginStage by remember { mutableStateOf(LoginStage.Authenticating) }
    var isLoading by remember { mutableStateOf(true) }
    var onYouTubeMusic by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val loginError = stringResource(Res.string.login_failed_with_error, stringResource(Res.string.error))
    val isTv = LocalIsTv.current
    var tvWarningAccepted by remember { mutableStateOf(!isTv) }
    val tvWebViewFocusRequester = remember { FocusRequester() }

    var canGoBack by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val popupWebViews = remember { mutableSetOf<WebView>() }
    var pendingAccounts by remember { mutableStateOf<List<AccountsListResponse.Account>?>(null) }
    var selectedAccount by remember { mutableStateOf<AccountsListResponse.Account?>(null) }
    var pendingAuthData by remember { mutableStateOf<AuthData?>(null) }
    var accountSwitchStarted by remember { mutableStateOf(false) }
    var accountSwitchUrl by remember { mutableStateOf<String?>(null) }
    var attemptPageError by remember { mutableStateOf<String?>(null) }

    val webViewUnavailable = stringResource(Res.string.login_webview_unavailable)

    fun createLoginWebView(context: Context): WebView? =
        try {
            WebView(context)
        } catch (e: AndroidRuntimeException) {
            Timber.tag("LoginScreen").w(e, "Could not start WebView")
            isLoading = false
            errorMessage = webViewUnavailable
            null
        }

    fun navigateToSignInUrl(signinUrl: String?) {
        val url = signinUrl ?: return
        val absoluteUrl =
            when {
                url.startsWith("http://") || url.startsWith("https://") -> url
                url.startsWith("/") -> "https://music.youtube.com$url"
                else -> "https://music.youtube.com/$url"
            }
        accountSwitchStarted = false
        accountSwitchUrl = absoluteUrl
        loginStage = LoginStage.SwitchingAccount
        webViewRef?.loadUrl(absoluteUrl)
    }

    /** A running attempt reports its own result. An error with Retry on top of it would start a second attempt. */
    fun showPageError(message: String) {
        if (loginStage in ATTEMPT_STAGES) attemptPageError = message else errorMessage = message
    }

    fun loadDesktopSite(webView: WebView) {
        val userAgent = desktopUserAgent(WebSettings.getDefaultUserAgent(webView.context))
        val alreadyLoaded = webView.settings.userAgentString == userAgent
        YtLogger.w("LoginScreen", "Sign-in redirected to the YouTube Music app stage=$loginStage retry=${!alreadyLoaded}")
        accountSwitchStarted = false
        if (alreadyLoaded) {
            isLoading = false
            scope.launch { showPageError(getString(Res.string.authentication_data_extraction_failed)) }
            return
        }
        webView.settings.userAgentString = userAgent
        // The home page would still show the previous account during a switch.
        webView.loadUrl(accountSwitchUrl ?: YOUTUBE_MUSIC_URL)
    }

    suspend fun readAuthData(view: WebView): AuthData? {
        val cookie = youTubeMusicCookie() ?: return null

        fun readConfig(key: String): Deferred<String?> {
            val result = CompletableDeferred<String?>()
            view.evaluateJavascript(
                "window.location.origin === 'https://music.youtube.com' && document.readyState !== 'loading' && " +
                    "window.yt && window.yt.config_ ? window.yt.config_.$key : null",
            ) { value ->
                result.complete(runCatching { (Json.parseToJsonElement(value) as? JsonPrimitive)?.contentOrNull }.getOrNull())
            }
            return result
        }

        return awaitLoginAuthData(cookie, readConfig("VISITOR_DATA"), readConfig("DATASYNC_ID"), readConfig("SESSION_INDEX"))
    }

    // Sign-in starts when the page is committed, before its inline scripts have set the whole config.
    suspend fun extractAuthData(): AuthData? {
        val view = webViewRef ?: return null
        val authData =
            withTimeoutOrNull(10.seconds) {
                var result: AuthData? = null
                while (result == null && isYouTubeMusicUrl(view.url)) {
                    result = readAuthData(view)
                    if (result == null) delay(250.milliseconds)
                }
                result
            }
        YtLogger.w(
            "LoginScreen",
            "Sign-in data authCookie=${youTubeMusicCookie() != null} host=${loginHostForLog(view.url)} extracted=${authData != null}",
        )
        if (authData == null) {
            // A page that redirected away reports its own progress, so only a failed or stuck one is an error.
            errorMessage = attemptPageError
                ?: if (isYouTubeMusicUrl(view.url)) getString(Res.string.authentication_data_extraction_failed) else null
            loginStage = LoginStage.Authenticating
        }
        return authData
    }

    suspend fun finalizeLogin(
        authData: AuthData,
        discoveredAccounts: List<AccountsListResponse.Account> = emptyList(),
    ) {
        currentCoroutineContext().ensureActive()
        loginStage = LoginStage.Completing
        try {
            if (
                !authManager.validateAndSaveCredentials(
                    cookie = authData.cookie,
                    visitorData = authData.visitorData,
                    dataSyncId = authData.dataSyncId,
                    authUser = authData.authUser,
                    discoveredAccounts = discoveredAccounts,
                )
            ) {
                errorMessage = loginError
                loginStage = LoginStage.Authenticating
                return
            }
            SongLikeState.refreshLikesFromRemoteAsync()

            webViewRef?.apply {
                stopLoading()
                clearHistory()
                clearCache(true)
                clearFormData()
            }
            onNavigateBack()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("LoginScreen", "Login failed type=${e::class.simpleName}")
            errorMessage = loginError
            loginStage = LoginStage.Authenticating
        }
    }

    suspend fun checkAvailableAccounts(authData: AuthData) {
        loginStage = LoginStage.CheckingAccounts
        val accounts =
            try {
                authManager.fetchAccounts(
                    cookie = authData.cookie,
                    visitorData = authData.visitorData,
                    dataSyncId = authData.dataSyncId,
                    authUser = authData.authUser,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }

        YtLogger.w("LoginScreen", "Sign-in found ${accounts.size} accounts")
        when (accountDiscoveryAction(accounts.size, isSwitchingChannel)) {
            AccountDiscoveryAction.SELECT_ACCOUNT -> {
                pendingAuthData = authData
                pendingAccounts = accounts
                selectedAccount = accounts.firstOrNull { it.isSelected } ?: accounts.firstOrNull()
                loginStage = LoginStage.SelectingAccount
            }

            AccountDiscoveryAction.BROWSE_ACCOUNTS -> {
                loginStage = LoginStage.BrowsingAccounts
                errorMessage = attemptPageError
            }

            AccountDiscoveryAction.COMPLETE_LOGIN -> {
                val dataSyncId = singleAccountDataSyncId(authData.dataSyncId, accounts)
                finalizeLogin(authData.copy(dataSyncId = dataSyncId), accounts)
            }
        }
    }

    fun disposePopup(
        parent: WebView,
        popup: WebView,
    ) {
        parent.post {
            if (popupWebViews.remove(popup)) popup.disposeLoginWebView()
        }
    }

    fun handlePopupNavigation(
        parent: WebView,
        popup: WebView,
        url: String,
    ): Boolean =
        when (loginNavigationAction(url, isPopup = true)) {
            LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW -> {
                false
            }

            LoginNavigationAction.LOAD_IN_MAIN_WEBVIEW -> {
                parent.loadUrl(url)
                disposePopup(parent, popup)
                true
            }

            LoginNavigationAction.LOAD_DESKTOP_SITE -> {
                loadDesktopSite(parent)
                disposePopup(parent, popup)
                true
            }

            LoginNavigationAction.BLOCK -> {
                disposePopup(parent, popup)
                true
            }
        }

    DisposableEffect(Unit) {
        onDispose {
            popupWebViews.toList().forEach(WebView::disposeLoginWebView)
            popupWebViews.clear()
            webViewRef?.disposeLoginWebView()
        }
    }

    fun continueSignIn(
        url: String?,
        requestedByUser: Boolean = false,
    ) {
        onYouTubeMusic = isYouTubeMusicUrl(url)
        // An error stays until the user retries. A late event of the failed page must not start another attempt.
        if (!onYouTubeMusic || (errorMessage != null && !requestedByUser)) return
        if (youTubeMusicCookie() == null) {
            if (requestedByUser) scope.launch { errorMessage = getString(Res.string.authentication_data_extraction_failed) }
            return
        }

        when (loginStage) {
            LoginStage.Authenticating -> {
                errorMessage = null
                attemptPageError = null
                accountSwitchUrl = null
                loginStage = LoginStage.CheckingAccounts
                coroutineScope.launch { extractAuthData()?.let { checkAvailableAccounts(it) } }
            }

            LoginStage.SwitchingAccount, LoginStage.BrowsingAccounts -> {
                // The page of the previous account can still report events until the switch starts loading.
                if (loginStage == LoginStage.BrowsingAccounts && !requestedByUser) return
                if (loginStage == LoginStage.SwitchingAccount && !accountSwitchStarted) return
                val previousIdentity = pendingAuthData?.dataSyncId.orEmpty().takeIf { loginStage == LoginStage.SwitchingAccount }
                errorMessage = null
                attemptPageError = null
                loginStage = LoginStage.Completing
                coroutineScope.launch {
                    val authData = extractAuthData() ?: return@launch
                    // The chosen row had no identity to compare with, but the page must have left the previous account.
                    if (!previousIdentity.isNullOrBlank() && authData.dataSyncId in setOf("", previousIdentity)) {
                        YtLogger.w("LoginScreen", "Account switch kept the previous account")
                        errorMessage = loginError
                        loginStage = LoginStage.Authenticating
                        return@launch
                    }
                    finalizeLogin(authData)
                }
            }

            else -> {
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(if (isSwitchingChannel) Res.string.switch_youtube_channel else Res.string.sign_in_to_youtube_music),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, shapes = IconButtonDefaults.shapes()) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
                actions = {
                    if (loginStage == LoginStage.BrowsingAccounts || (loginStage == LoginStage.Authenticating && onYouTubeMusic)) {
                        TextButton(
                            onClick = { continueSignIn(webViewRef?.url, requestedByUser = true) },
                            enabled = !isLoading,
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.complete_sign_in)) }
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
            )
        },
        bottomBar = {
            if (loginStage == LoginStage.BrowsingAccounts) {
                Text(
                    stringResource(Res.string.channel_switch_browse_hint, stringResource(Res.string.complete_sign_in)),
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                )
            }
        },
    ) { paddingValues ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            if (tvWarningAccepted && (errorMessage == null || webViewRef != null)) {
                AndroidView(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (isTv) {
                                    Modifier
                                        .focusRequester(tvWebViewFocusRequester)
                                        .onFocusChanged { focusState ->
                                            if (focusState.hasFocus) {
                                                webViewRef?.requestFocus(View.FOCUS_DOWN)
                                            }
                                        }.focusable()
                                } else {
                                    Modifier
                                },
                            ),
                    factory = { webViewContext ->
                        val webView = createLoginWebView(webViewContext) ?: return@AndroidView View(webViewContext)
                        webView.apply {
                            if (isTv) {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                                post { requestFocus(View.FOCUS_DOWN) }
                            }
                            webViewRef = this
                            webViewClient =
                                object : WebViewClient() {
                                    override fun onPageStarted(
                                        view: WebView,
                                        url: String?,
                                        favicon: Bitmap?,
                                    ) {
                                        super.onPageStarted(view, url, favicon)
                                        isLoading = true
                                        accountSwitchStarted = true
                                        YtLogger.w("LoginScreen", "Sign-in page host=${loginHostForLog(url)} stage=$loginStage")
                                    }

                                    override fun onPageFinished(
                                        view: WebView,
                                        url: String?,
                                    ) {
                                        isLoading = false
                                        continueSignIn(url)
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        super.doUpdateVisitedHistory(view, url, isReload)
                                        canGoBack = view.canGoBack()
                                        // In-page navigation into YouTube Music may never finish a page load.
                                        continueSignIn(url)
                                    }

                                    override fun onReceivedError(
                                        view: WebView,
                                        request: WebResourceRequest?,
                                        error: WebResourceError,
                                    ) {
                                        super.onReceivedError(view, request, error)
                                        Timber.tag("LoginScreen").e(
                                            "WebView error: ${error.description} (${error.errorCode}) for ${request?.url?.host}",
                                        )
                                        if (request?.isForMainFrame != true) return
                                        YtLogger.w(
                                            "LoginScreen",
                                            "Sign-in page failed code=${error.errorCode} host=${loginHostForLog(request.url?.toString())}",
                                        )
                                        scope.launch { showPageError(getString(Res.string.page_load_failed_with_error, error.description)) }
                                        isLoading = false
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean {
                                        if (!request.isForMainFrame) return false
                                        return handleNavigation(view, request.url)
                                    }

                                    private fun handleNavigation(
                                        view: WebView,
                                        uri: Uri,
                                    ): Boolean {
                                        val action = loginNavigationAction(uri.toString(), isPopup = false)
                                        if (action == LoginNavigationAction.LOAD_DESKTOP_SITE) {
                                            loadDesktopSite(view)
                                        } else if (action == LoginNavigationAction.BLOCK) {
                                            Timber.tag("LoginScreen").w("Blocked sign-in navigation to %s", uri.host)
                                        }
                                        return action != LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW
                                    }
                                }
                            settings.configureForLogin(WebSettings.getDefaultUserAgent(webViewContext))
                            webChromeClient =
                                object : WebChromeClient() {
                                    override fun onCreateWindow(
                                        view: WebView,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message,
                                    ): Boolean {
                                        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                                        val popup =
                                            createLoginWebView(view.context)?.apply {
                                                settings.configureForLogin(view.settings.userAgentString)
                                                webViewClient =
                                                    object : WebViewClient() {
                                                        override fun onPageStarted(
                                                            popupView: WebView,
                                                            url: String?,
                                                            favicon: Bitmap?,
                                                        ) {
                                                            super.onPageStarted(popupView, url, favicon)
                                                            url?.let {
                                                                handlePopupNavigation(
                                                                    parent = view,
                                                                    popup = popupView,
                                                                    url = it,
                                                                )
                                                            }
                                                        }

                                                        override fun shouldOverrideUrlLoading(
                                                            popupView: WebView,
                                                            request: WebResourceRequest,
                                                        ): Boolean {
                                                            if (!request.isForMainFrame) return false
                                                            return handlePopupNavigation(
                                                                parent = view,
                                                                popup = popupView,
                                                                url = request.url.toString(),
                                                            )
                                                        }
                                                    }
                                            } ?: return false
                                        popupWebViews += popup
                                        transport.webView = popup
                                        resultMsg.sendToTarget()
                                        return true
                                    }
                                }
                            isLoading = true
                            loadUrl(
                                if (isSwitchingChannel) {
                                    YOUTUBE_MUSIC_URL
                                } else {
                                    "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"
                                },
                            )
                        }
                    },
                )
                if (isTv) {
                    LaunchedEffect(tvWarningAccepted) {
                        delay(100.milliseconds)
                        val _ = runCatching { tvWebViewFocusRequester.requestFocus() }
                        webViewRef?.post { webViewRef?.requestFocus(View.FOCUS_DOWN) }
                    }
                }
            }

            PopupVisibility(visible = !tvWarningAccepted) {
                AlertDialog(
                    onDismissRequest = onNavigateBack,
                    outlineActions = false,
                    title = { Text(stringResource(Res.string.sign_in_on_tv)) },
                    text = { Text(stringResource(Res.string.tv_sign_in_warning)) },
                    dismissButton = {
                        Row {
                            TextButton(
                                onClick = onNavigateToTokenLogin,
                                modifier = Modifier.tvFocusHighlight(RoundedCornerShape(100.dp)),
                                shapes = ButtonDefaults.shapes(),
                            ) { Text(stringResource(Res.string.token_login)) }
                            TextButton(
                                onClick = onNavigateBack,
                                modifier = Modifier.tvFocusHighlight(RoundedCornerShape(100.dp)),
                                shapes = ButtonDefaults.shapes(),
                            ) { Text(stringResource(Res.string.cancel)) }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = { tvWarningAccepted = true },
                            modifier =
                                Modifier.tvFocusHighlight(
                                    RoundedCornerShape(100.dp),
                                ),
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.continue_action)) }
                    },
                )
            }

            val isCompleting = loginStage in ATTEMPT_STAGES && loginStage != LoginStage.SelectingAccount
            val error = errorMessage
            if (error != null) {
                LoginCover {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(
                        onClick = {
                            errorMessage = null
                            accountSwitchUrl = null
                            loginStage = LoginStage.Authenticating
                            webViewRef?.reload()
                        },
                        modifier = Modifier.padding(top = 16.dp),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(Res.string.retry))
                    }
                }
            } else if (isCompleting) {
                LoginCover { ContainedLoadingIndicator() }
            } else if (tvWarningAccepted && isLoading && loginStage != LoginStage.SelectingAccount) {
                ContainedLoadingIndicator(modifier = Modifier.align(Alignment.Center))
            }

            if (loginStage == LoginStage.SelectingAccount) {
                val accounts = pendingAccounts
                if (accounts != null) {
                    AlertDialog(
                        onDismissRequest = onNavigateBack,
                        title = { Text(stringResource(Res.string.choose_youtube_channel)) },
                        text = {
                            Column(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                            ) {
                                Text(
                                    text = stringResource(Res.string.choose_youtube_channel_description),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(16.dp))
                                Column(
                                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                                ) {
                                    AccountPickerList(
                                        accounts = accounts,
                                        selectedAccount = selectedAccount,
                                        onAccountSelected = { selectedAccount = it },
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val account = selectedAccount ?: return@Button
                                    val authData = pendingAuthData ?: return@Button
                                    val identity = account.selectionDataSyncId(authData.dataSyncId)
                                    if (identity != null) {
                                        loginStage = LoginStage.Completing
                                        coroutineScope.launch { finalizeLogin(authData.copy(dataSyncId = identity), accounts) }
                                    } else if (!account.signinUrl.isNullOrBlank()) {
                                        navigateToSignInUrl(account.signinUrl)
                                    } else {
                                        errorMessage = loginError
                                        loginStage = LoginStage.Authenticating
                                    }
                                },
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(stringResource(Res.string.continue_action))
                            }
                        },
                    )
                }
            }
        }
    }

    BackHandler(enabled = canGoBack && errorMessage == null && loginStage == LoginStage.Authenticating) {
        webViewRef?.goBack()
    }
}

/** Hides the page while it must not be used, and keeps text on top of it readable. */
@Composable
private fun LoginCover(content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            content = content,
        )
    }
}

private const val YOUTUBE_MUSIC_URL = "https://music.youtube.com"
