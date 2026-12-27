@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.metrolist.android.MainActivity
import com.metrolist.android.extensions.findActivity
import com.metrolist.android.utils.startActivitySafely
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
import com.metrolist.shared.ui.components.signInBlockedByOfflineMode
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
import kotlinx.coroutines.Job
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

private enum class LoginStage {
    Authenticating,
    CheckingAccounts,
    SelectingAccount,
    BrowsingAccounts,
    SwitchingAccount,
    Completing,
}

internal data class AuthData(
    val cookie: String,
    val visitorData: String,
    val dataSyncId: String,
    val authUser: String,
)

internal suspend fun awaitLoginAuthData(
    cookie: String?,
    visitorData: Deferred<String?>,
    dataSyncId: Deferred<String?>,
    authUser: Deferred<String?>,
): AuthData? =
    withTimeoutOrNull(5_000) {
        fun String?.configValue() = this?.takeUnless { it.isBlank() || it == "null" || it == "undefined" }
        val visitor = visitorData.await().configValue()
        if (cookie.isNullOrEmpty() || !hasSupportedYouTubeAuthCookie(cookie) || visitor == null) return@withTimeoutOrNull null
        AuthData(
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
    BLOCK,
}

internal fun loginNavigationAction(
    url: String,
    isPopup: Boolean,
): LoginNavigationAction {
    if (isPopup && url.equals("about:blank", ignoreCase = true)) {
        return LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW
    }
    val uri = runCatching { Url(url) }.getOrNull() ?: return LoginNavigationAction.BLOCK
    if (uri.protocol.name != "https" || uri.host.isEmpty() || uri.port != 443 || uri.user != null || uri.password != null) {
        return LoginNavigationAction.BLOCK
    }
    // Workspace accounts can redirect to an institution's identity provider.
    return if (isPopup) LoginNavigationAction.LOAD_IN_MAIN_WEBVIEW else LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW
}

internal fun isYouTubeMusicUrl(url: String?): Boolean {
    val uri = runCatching { Url(url ?: return false) }.getOrNull() ?: return false
    return uri.protocol.name == "https" &&
        uri.host.equals("music.youtube.com", ignoreCase = true) &&
        uri.port == 443 &&
        uri.user == null &&
        uri.password == null
}

internal fun extractSafeIntentFallbackUrl(url: String): String? {
    if (!url.startsWith("intent://", ignoreCase = true)) return null
    val fallback =
        runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }
            .getOrNull()
            ?.getStringExtra("browser_fallback_url")
            ?: return null
    val uri = runCatching { Url(fallback) }.getOrNull() ?: return null
    if (uri.host.equals("play.google.com", ignoreCase = true)) return null
    return fallback.takeIf {
        it.isNotBlank() && loginNavigationAction(it, isPopup = false) == LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW
    }
}

internal fun shouldIgnoreLoginWebViewError(
    errorCode: Int,
    description: CharSequence?,
    url: String?,
): Boolean {
    if (errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME) return true
    val text = description?.toString().orEmpty()
    if (text.contains("ERR_ABORTED", ignoreCase = true) || text.contains("ERR_UNKNOWN_URL_SCHEME", ignoreCase = true)) {
        return true
    }
    return url != null && !url.startsWith("https://", ignoreCase = true)
}

private fun cleanLoginUserAgent(raw: String): String = raw.replace("; wv)", ")")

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
    if (signInBlockedByOfflineMode(onNavigateBack)) return
    BlockScreenshots()

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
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

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val popupWebViews = remember { mutableSetOf<WebView>() }
    var pendingAccounts by remember { mutableStateOf<List<AccountsListResponse.Account>?>(null) }
    var selectedAccount by remember { mutableStateOf<AccountsListResponse.Account?>(null) }
    var pendingAuthData by remember { mutableStateOf<AuthData?>(null) }
    var activeAuthJob by remember { mutableStateOf<Job?>(null) }
    var finishDispatched by remember { mutableStateOf(false) }
    var switchingAccountNavigated by remember { mutableStateOf(false) }

    val initialLoginUrl =
        if (isSwitchingChannel) {
            "https://music.youtube.com"
        } else {
            "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"
        }

    fun restartIntoApp() {
        if (finishDispatched) return
        finishDispatched = true
        val launchIntent =
            (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(context, MainActivity::class.java))
                .apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
        if (context.startActivitySafely(launchIntent)) {
            context.findActivity()?.finish()
        } else {
            finishDispatched = false
            errorMessage = loginError
            loginStage = LoginStage.Authenticating
        }
    }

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
        pendingAuthData = null
        switchingAccountNavigated = false
        loginStage = LoginStage.SwitchingAccount
        webViewRef?.loadUrl(absoluteUrl)
    }

    suspend fun extractAuthData(webView: WebView?): AuthData? {
        val view = webView ?: return null
        if (!isYouTubeMusicUrl(view.url)) return null
        val cookie = CookieManager.getInstance().getCookie("https://music.youtube.com")

        fun readConfig(key: String): Deferred<String?> {
            val result = CompletableDeferred<String?>()
            view.evaluateJavascript(
                "window.location.origin === 'https://music.youtube.com' && window.yt && window.yt.config_ ? window.yt.config_.$key : null",
            ) { value ->
                result.complete(runCatching { (Json.parseToJsonElement(value) as? JsonPrimitive)?.contentOrNull }.getOrNull())
            }
            return result
        }

        return awaitLoginAuthData(cookie, readConfig("VISITOR_DATA"), readConfig("DATASYNC_ID"), readConfig("SESSION_INDEX")).also {
            YtLogger.w(
                "LoginScreen",
                "Sign-in data cookie=${!cookie.isNullOrEmpty()} sapisid=${hasSupportedYouTubeAuthCookie(cookie.orEmpty())} " +
                    "extracted=${it != null}",
            )
        }
    }

    suspend fun extractAuthDataWithRetry(
        webView: WebView?,
        maxAttempts: Int = 20,
        retryDelayMs: Long = 250L,
    ): AuthData? {
        repeat(maxAttempts) { attempt ->
            currentCoroutineContext().ensureActive()
            val view = webView ?: return null
            if (!isYouTubeMusicUrl(view.url)) return null
            CookieManager.getInstance().flush()
            extractAuthData(view)?.let { return it }
            if (attempt < maxAttempts - 1) delay(retryDelayMs.milliseconds)
        }
        return null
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
                loadUrl("about:blank")
                clearHistory()
                clearCache(true)
                clearFormData()
            }
            CookieManager.getInstance().flush()

            delay(300.milliseconds)

            if (isSwitchingChannel) {
                onNavigateBack()
            } else {
                restartIntoApp()
            }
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

            LoginNavigationAction.BLOCK -> {
                disposePopup(parent, popup)
                true
            }
        }

    DisposableEffect(Unit) {
        onDispose {
            activeAuthJob?.cancel()
            popupWebViews.toList().forEach(WebView::disposeLoginWebView)
            popupWebViews.clear()
            webViewRef?.disposeLoginWebView()
        }
    }

    fun onPageFinishedForLogin(
        url: String?,
        completeSignIn: Boolean = false,
    ): Boolean {
        val onYtm = isYouTubeMusicUrl(url)
        onYouTubeMusic = onYtm
        if (!onYtm) return false
        if (activeAuthJob?.isActive == true) return false
        YtLogger.w("LoginScreen", "Sign-in page loaded stage=$loginStage manual=$completeSignIn")

        return when (loginStage) {
            LoginStage.Authenticating -> {
                CookieManager.getInstance().flush()
                val hasAuthCookie =
                    hasSupportedYouTubeAuthCookie(CookieManager.getInstance().getCookie("https://music.youtube.com").orEmpty())
                if (!completeSignIn && !hasAuthCookie) return false
                errorMessage = null
                loginStage = LoginStage.CheckingAccounts
                activeAuthJob =
                    coroutineScope.launch {
                        val authData =
                            extractAuthDataWithRetry(webViewRef) ?: run {
                                if (completeSignIn || isYouTubeMusicUrl(webViewRef?.url)) {
                                    errorMessage = getString(Res.string.authentication_data_extraction_failed)
                                }
                                loginStage = LoginStage.Authenticating
                                return@launch
                            }
                        checkAvailableAccounts(authData)
                    }
                true
            }

            LoginStage.SwitchingAccount, LoginStage.BrowsingAccounts -> {
                if (loginStage == LoginStage.BrowsingAccounts && !completeSignIn) return false
                if (loginStage == LoginStage.SwitchingAccount && !completeSignIn) {
                    if (!switchingAccountNavigated) return false
                    CookieManager.getInstance().flush()
                    val hasAuthCookie =
                        hasSupportedYouTubeAuthCookie(CookieManager.getInstance().getCookie("https://music.youtube.com").orEmpty())
                    if (!hasAuthCookie) return false
                }
                errorMessage = null
                loginStage = LoginStage.Completing
                activeAuthJob =
                    coroutineScope.launch {
                        val authData =
                            extractAuthDataWithRetry(webViewRef) ?: run {
                                if (completeSignIn || isYouTubeMusicUrl(webViewRef?.url)) {
                                    errorMessage = getString(Res.string.authentication_data_extraction_failed)
                                }
                                loginStage = LoginStage.Authenticating
                                return@launch
                            }
                        finalizeLogin(authData)
                    }
                true
            }

            else -> {
                false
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
                    IconButton(
                        onClick = { if (!finishDispatched) onNavigateBack() },
                        enabled = !finishDispatched,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
                actions = {
                    // Single-page navigation into YouTube Music may never finish a page load, so let the user finish sign-in.
                    if (loginStage == LoginStage.BrowsingAccounts || (loginStage == LoginStage.Authenticating && onYouTubeMusic)) {
                        TextButton(
                            onClick = { onPageFinishedForLogin(webViewRef?.url, completeSignIn = true) },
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
                                        errorMessage = null
                                        val onYtm = isYouTubeMusicUrl(url)
                                        onYouTubeMusic = onYtm
                                        if (!onYtm) pendingAuthData = null
                                        if (loginStage == LoginStage.SwitchingAccount) switchingAccountNavigated = true
                                    }

                                    override fun onPageFinished(
                                        view: WebView,
                                        url: String?,
                                    ) {
                                        isLoading = false
                                        onPageFinishedForLogin(url)
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        super.doUpdateVisitedHistory(view, url, isReload)
                                        val onYtm = isYouTubeMusicUrl(url)
                                        onYouTubeMusic = onYtm
                                        if (onYtm && loginStage == LoginStage.Authenticating) {
                                            onPageFinishedForLogin(url)
                                        }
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
                                        if (
                                            loginStage == LoginStage.CheckingAccounts ||
                                            loginStage == LoginStage.Completing ||
                                            loginStage == LoginStage.SelectingAccount ||
                                            finishDispatched
                                        ) {
                                            return
                                        }
                                        if (shouldIgnoreLoginWebViewError(error.errorCode, error.description, request.url?.toString())) {
                                            return
                                        }
                                        val currentUrl = view.url
                                        val hasAuthCookie =
                                            hasSupportedYouTubeAuthCookie(
                                                CookieManager.getInstance().getCookie("https://music.youtube.com").orEmpty(),
                                            )
                                        if (
                                            loginStage == LoginStage.Authenticating &&
                                            isYouTubeMusicUrl(currentUrl) &&
                                            hasAuthCookie &&
                                            onPageFinishedForLogin(currentUrl)
                                        ) {
                                            return
                                        }
                                        scope.launch { errorMessage = getString(Res.string.page_load_failed_with_error, error.description) }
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
                                        if (uri.scheme.equals("intent", ignoreCase = true)) {
                                            val fallback = extractSafeIntentFallbackUrl(uri.toString())
                                            if (fallback != null) {
                                                view.loadUrl(fallback)
                                            } else {
                                                Timber.tag("LoginScreen").w("Blocked intent sign-in navigation to %s", uri.host)
                                            }
                                            return true
                                        }
                                        val action = loginNavigationAction(uri.toString(), isPopup = false)
                                        if (action == LoginNavigationAction.BLOCK) {
                                            Timber.tag("LoginScreen").w("Blocked sign-in navigation to %s", uri.host)
                                        }
                                        return action != LoginNavigationAction.LOAD_IN_CURRENT_WEBVIEW
                                    }
                                }
                            settings.configureForLogin(cleanLoginUserAgent(WebSettings.getDefaultUserAgent(webViewContext)))
                            CookieManager.getInstance().apply {
                                setAcceptCookie(true)
                                setAcceptThirdPartyCookies(webView, true)
                            }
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
                                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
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
                            loadUrl(initialLoginUrl)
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

            if (loginStage == LoginStage.CheckingAccounts || loginStage == LoginStage.Completing) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ContainedLoadingIndicator()
                    }
                }
            }

            if (
                tvWarningAccepted &&
                isLoading &&
                errorMessage == null &&
                loginStage != LoginStage.SelectingAccount &&
                loginStage != LoginStage.CheckingAccounts &&
                loginStage != LoginStage.Completing
            ) {
                ContainedLoadingIndicator(
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            errorMessage?.let { error ->
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Button(
                                onClick = {
                                    errorMessage = null
                                    loginStage = LoginStage.Authenticating
                                    val currentUrl = webViewRef?.url
                                    if (currentUrl.isNullOrBlank() || currentUrl == "about:blank") {
                                        webViewRef?.loadUrl(initialLoginUrl)
                                    } else {
                                        webViewRef?.reload()
                                    }
                                },
                                modifier = Modifier.padding(top = 16.dp),
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(stringResource(Res.string.retry))
                            }
                        }
                    }
                }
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
                                    if (account.isSelected || account.selectionDataSyncId("") != null) {
                                        loginStage = LoginStage.Completing
                                        activeAuthJob =
                                            coroutineScope.launch {
                                                val authData =
                                                    (if (isYouTubeMusicUrl(webViewRef?.url)) extractAuthDataWithRetry(webViewRef) ?: pendingAuthData else null)
                                                        ?: run {
                                                        errorMessage = getString(Res.string.authentication_data_extraction_failed)
                                                        loginStage = LoginStage.Authenticating
                                                        return@launch
                                                    }
                                                val identity = account.selectionDataSyncId(authData.dataSyncId)
                                                if (identity != null) {
                                                    finalizeLogin(authData.copy(dataSyncId = identity), accounts)
                                                } else if (!account.signinUrl.isNullOrBlank()) {
                                                    navigateToSignInUrl(account.signinUrl)
                                                } else {
                                                    errorMessage = loginError
                                                    loginStage = LoginStage.Authenticating
                                                }
                                            }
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

    BackHandler(
        enabled = webViewRef?.canGoBack() == true && errorMessage == null && loginStage == LoginStage.Authenticating && !finishDispatched,
    ) {
        webViewRef?.goBack()
    }
}
