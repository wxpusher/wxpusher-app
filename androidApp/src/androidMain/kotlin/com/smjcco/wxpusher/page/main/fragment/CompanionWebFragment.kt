package com.smjcco.wxpusher.page.main.fragment

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.SslErrorHandler
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebMessageCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.scwang.smart.refresh.layout.SmartRefreshLayout
import com.smjcco.wxpusher.R
import com.smjcco.wxpusher.base.WxpBaseFragment
import com.smjcco.wxpusher.base.common.WxpToastUtils
import com.smjcco.wxpusher.custom.BouncyTouchHelper
import com.smjcco.wxpusher.custom.CompanionArtwork
import com.smjcco.wxpusher.custom.CompanionAuth
import com.smjcco.wxpusher.custom.CompanionPrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class CompanionWebFragment : WxpBaseFragment(), CompanionPrefs.Listener {
    private lateinit var refreshLayout: SmartRefreshLayout
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var loadingOverlay: View
    private lateinit var errorView: View
    private lateinit var errorTitle: TextView
    private lateinit var errorUrlText: TextView
    private lateinit var retryButton: MaterialButton
    private var webView: WebView? = null
    private var loadJob: Job? = null
    private var artworkJob: Job? = null
    private var renewalJob: Job? = null
    private var configuredUrl: String? = null
    private var pageUrl: String? = null
    private var pendingPageUrl: String? = null
    private var sessionStartedAt: Long? = null
    private var authRetryUsed = false
    private var pairingRequired = false
    private var bridgeOrigin: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inflater.inflate(R.layout.fragment_companion_web, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        refreshLayout = view.findViewById(R.id.companion_refresh_layout)
        webView = view.findViewById(R.id.companion_webview)
        progressBar = view.findViewById(R.id.companion_progress)
        loadingOverlay = view.findViewById(R.id.companion_loading_overlay)
        errorView = view.findViewById(R.id.companion_error_view)
        errorTitle = view.findViewById(R.id.companion_error_title)
        errorUrlText = view.findViewById(R.id.companion_error_url)
        retryButton = view.findViewById(R.id.btn_companion_retry)
        val editButton = view.findViewById<MaterialButton>(R.id.btn_companion_edit_url)
        val menuButton = view.findViewById<ImageButton>(R.id.btn_companion_menu)
        val loadingAvatar = view.findViewById<ImageView>(R.id.companion_loading_avatar)
        val errorArtwork = view.findViewById<ImageView>(R.id.companion_error_artwork)
        CompanionArtwork.observe(viewLifecycleOwner, requireContext()) { artwork ->
            CompanionArtwork.display(loadingAvatar, artwork?.together, R.drawable.ic_tab_companion)
            CompanionArtwork.display(errorArtwork, artwork?.empty, R.drawable.ic_tab_companion)
        }

        BouncyTouchHelper.attach(menuButton, 0.90f)
        BouncyTouchHelper.attach(retryButton, 0.95f)
        BouncyTouchHelper.attach(editButton, 0.95f)
        editButton.setOnClickListener { CompanionPrefs.showEditHomeUrlDialog(requireContext()) }
        retryButton.setOnClickListener {
            if (CompanionAuth.origin(CompanionPrefs.getHomeUrl(requireContext())) == null) {
                CompanionPrefs.showEditHomeUrlDialog(requireContext())
            } else if (pairingRequired) {
                showPairingDialog()
            } else {
                loadHome(force = true, showMask = true)
            }
        }
        refreshLayout.setEnableLoadMore(false)
        refreshLayout.setOnRefreshListener { reloadHome() }
        menuButton.setOnClickListener { anchor ->
            BouncyTouchHelper.pop(menuButton)
            PopupMenu(requireContext(), anchor).apply {
                menu.add(0, 1, 0, "刷新陪伴主页")
                menu.add(0, 2, 1, "配对陪伴站")
                menu.add(0, 3, 2, "修改陪伴网址")
                setOnMenuItemClickListener {
                    when (it.itemId) {
                        1 -> reloadHome()
                        2 -> showPairingDialog()
                        3 -> CompanionPrefs.showEditHomeUrlDialog(requireContext())
                    }
                    true
                }
            }.show()
        }
        setupWebView(requireNotNull(webView))
        CompanionPrefs.addListener(this)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(browser: WebView) {
        browser.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.PageBg1))
        browser.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false
            userAgentString = "$userAgentString QRelayCompanionApp/1.0"
        }
        browser.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            refreshLayout.setEnableRefresh(scrollY <= 0)
        }
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                val sameOrigin = CompanionAuth.origin(url.toString()) == bridgeOrigin && bridgeOrigin != null
                if (sameOrigin) {
                    if (request.isForMainFrame && request.isRedirect && pendingPageUrl != null) {
                        pendingPageUrl = pageKey(url.toString())
                    }
                    return false
                }
                if (request.isForMainFrame && request.hasGesture() && url.scheme in
                    setOf("https", "http", "qrelay", "mqq", "mqqapi", "mqqwpa")
                ) {
                    openExternal(url)
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (webView !== view || bridgeOrigin == null || CompanionAuth.origin(url) != bridgeOrigin) {
                    view.stopLoading()
                    return
                }
                if (pendingPageUrl != null && pendingPageUrl != pageKey(url)) {
                    return
                }
                if (loadJob?.isActive == true && pendingPageUrl == null) {
                    return
                }
                pendingPageUrl = null
                pageUrl = url
                progressBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!isCurrentPage(view, url)) {
                    return
                }
                authRetryUsed = false
                finishLoading(true)
                syncThemeToWeb()
            }

            override fun onReceivedHttpError(
                view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse
            ) {
                val url = request.url.toString()
                if (!request.isForMainFrame || !isCurrentPage(view, url)) {
                    return
                }
                val code = errorResponse.statusCode
                if (!authRetryUsed && (code == 401 || code == 403 || code == 404)) {
                    loadHome(force = true, showMask = false, target = url, retry = true)
                } else {
                    showError("陪伴页面加载失败（HTTP $code）")
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && isCurrentPage(view, request.url.toString())) {
                    showError("陪伴页面无法加载，请检查网络后重试")
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (isCurrentPage(view, error.url)) {
                    showError("无法验证陪伴站证书，请检查网址和服务器配置")
                }
            }
        }
        browser.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (webView === view && pageUrl != null && newProgress < 100) {
                    progressBar.setProgressCompat(newProgress, true)
                }
            }
        }
    }

    private fun setBridge(browser: WebView, origin: String?) {
        if (bridgeOrigin == origin) {
            return
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            if (bridgeOrigin != null) {
                WebViewCompat.removeWebMessageListener(browser, BRIDGE)
            }
            if (origin != null) {
                WebViewCompat.addWebMessageListener(browser, BRIDGE, setOf(origin)) {
                    view, message, sourceOrigin, isMainFrame, _ ->
                    if (webView === view && isMainFrame && message.type == WebMessageCompat.TYPE_STRING &&
                        bridgeOrigin == origin &&
                        CompanionAuth.origin(sourceOrigin.toString()) == origin &&
                        CompanionAuth.origin(view.url.orEmpty()) == origin
                    ) {
                        when (message.data) {
                            "dandan" -> CompanionPrefs.setThemeModeFromWeb(requireContext(), CompanionPrefs.THEME_SKY)
                            "muyu" -> CompanionPrefs.setThemeModeFromWeb(requireContext(), CompanionPrefs.THEME_ROSE)
                        }
                    }
                }
            }
        }
        bridgeOrigin = origin
    }

    private fun isCurrentPage(browser: WebView, url: String): Boolean =
        webView === browser && pendingPageUrl == null && pageUrl?.let(::pageKey) == pageKey(url)

    private fun pageKey(url: String): String =
        url.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build()?.toString() ?: url.substringBefore('#')

    private fun loadHome(
        force: Boolean = false,
        showMask: Boolean = false,
        target: String? = null,
        retry: Boolean = false,
        code: String? = null,
    ) {
        val browser = webView ?: return
        val ctx = requireContext().applicationContext
        val configured = CompanionPrefs.getHomeUrl(ctx)
        if (!force && configured == configuredUrl) {
            return
        }
        loadJob?.cancel()
        renewalJob?.cancel()
        sessionStartedAt = null
        pageUrl = null
        pendingPageUrl = null
        browser.stopLoading()
        authRetryUsed = retry
        pairingRequired = false
        if (configuredUrl != configured) {
            artworkJob?.cancel()
            browser.visibility = View.INVISIBLE
        }
        configuredUrl = configured
        errorView.visibility = View.GONE
        loadingOverlay.visibility = if (showMask) View.VISIBLE else View.GONE
        progressBar.setProgressCompat(15, false)
        progressBar.visibility = View.VISIBLE

        val origin = CompanionAuth.origin(configured)
        if (origin == null) {
            showError("请先设置陪伴站的 HTTPS 网址")
            return
        }
        setBridge(browser, origin)
        val page = target?.takeIf { CompanionAuth.origin(it) == origin } ?: configured
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val paired = code?.let { CompanionAuth.pair(ctx, origin, it) }
            val status = if (paired == null || paired == CompanionAuth.Status.READY) {
                CompanionAuth.startSession(ctx, origin)
            } else {
                paired
            }
            CompanionAuth.recordStatus(origin, status)
            if (status != CompanionAuth.Status.READY) {
                pairingRequired = status == CompanionAuth.Status.PAIRING_REQUIRED ||
                    status == CompanionAuth.Status.PAIRING_REJECTED ||
                    status == CompanionAuth.Status.DEVICE_REVOKED ||
                    status == CompanionAuth.Status.STORAGE_ERROR
                showError(status.message)
                return@launch
            }
            browser.visibility = View.VISIBLE
            val uri = Uri.parse(page)
            val url = if (uri.getQueryParameter("theme") == null) {
                uri.buildUpon().appendQueryParameter("theme", cardSlug()).toString()
            } else {
                page
            }
            pendingPageUrl = pageKey(url)
            sessionStartedAt = SystemClock.elapsedRealtime()
            browser.loadUrl(url)
            keepSessionFresh()
            if (artworkJob?.isActive != true) {
                artworkJob = viewLifecycleOwner.lifecycleScope.launch {
                    CompanionArtwork.refresh(ctx, downloadMissing = true)
                }
            }
        }
    }

    private fun keepSessionFresh() {
        val startedAt = sessionStartedAt ?: return
        val origin = bridgeOrigin ?: return
        if (!isResumed || renewalJob?.isActive == true) {
            return
        }
        val ctx = requireContext().applicationContext
        renewalJob = viewLifecycleOwner.lifecycleScope.launch {
            delay((RENEW_SESSION_AFTER_MS - (SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(0))
            while (isActive) {
                val status = CompanionAuth.startSession(ctx, origin)
                CompanionAuth.recordStatus(origin, status)
                when (status) {
                    CompanionAuth.Status.READY -> {
                        sessionStartedAt = SystemClock.elapsedRealtime()
                        delay(RENEW_SESSION_AFTER_MS)
                    }
                    CompanionAuth.Status.DEVICE_REVOKED, CompanionAuth.Status.PAIRING_REQUIRED -> {
                        pairingRequired = true
                        showError(status.message)
                        return@launch
                    }
                    else -> delay(60_000)
                }
            }
        }
    }

    fun reloadHome(showMask: Boolean = false) {
        val current = webView?.url?.takeIf { errorView.visibility != View.VISIBLE }
        val sameHome = context?.let { CompanionPrefs.getHomeUrl(it) } == configuredUrl
        loadHome(force = true, showMask = showMask, target = current?.takeIf { sameHome })
    }

    private fun showPairingDialog() {
        val ctx = requireContext()
        val origin = CompanionAuth.origin(CompanionPrefs.getHomeUrl(ctx))
        if (origin == null) {
            WxpToastUtils.showToast(CompanionAuth.Status.INVALID_SITE.message)
            return
        }
        val input = EditText(ctx).apply {
            hint = "一次性配对码"
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val container = FrameLayout(ctx).apply {
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(ctx).setTitle("配对陪伴站")
            .setMessage("请输入 $origin 的管理员生成的一次性配对码。")
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("配对") { _, _ ->
                if (CompanionAuth.origin(CompanionPrefs.getHomeUrl(ctx)) == origin) {
                    loadHome(force = true, showMask = true, code = input.text.toString().trim())
                }
            }.show()
    }

    private fun finishLoading(success: Boolean) {
        progressBar.visibility = View.GONE
        loadingOverlay.visibility = View.GONE
        refreshLayout.finishRefresh(success)
    }

    private fun showError(message: String) {
        pageUrl = null
        pendingPageUrl = null
        webView?.visibility = View.INVISIBLE
        val needsSite = CompanionAuth.origin(configuredUrl.orEmpty()) == null
        errorTitle.text = when {
            needsSite -> "设置陪伴站"
            pairingRequired -> getString(R.string.companion_pairing_title)
            else -> getString(R.string.companion_error_title)
        }
        errorUrlText.text = listOfNotNull(configuredUrl?.takeIf { it.isNotBlank() }, message).joinToString("\n")
        retryButton.text = when {
            needsSite -> "设置网址"
            pairingRequired -> "输入配对码"
            else -> getString(R.string.companion_retry)
        }
        errorView.visibility = View.VISIBLE
        finishLoading(false)
    }

    private fun openExternal(url: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
        }.onFailure {
            WxpToastUtils.showToast("暂无法打开此外部链接")
        }
    }

    private fun cardSlug(): String =
        if (CompanionPrefs.isSkyTheme(requireContext())) "dandan" else "muyu"

    private fun syncThemeToWeb() {
        val browser = webView ?: return
        if (bridgeOrigin == null || CompanionAuth.origin(browser.url.orEmpty()) != bridgeOrigin) {
            return
        }
        val slug = cardSlug()
        browser.evaluateJavascript(
            "window.__COMPANION_INITIAL_THEME='$slug';window.__setCompanionCardTheme?.('$slug');", null,
        )
    }

    fun goBackIfPossible(): Boolean {
        val browser = webView ?: return false
        if (!browser.canGoBack() || errorView.visibility == View.VISIBLE) {
            return false
        }
        browser.goBack()
        return true
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        loadHome(showMask = true)
        keepSessionFresh()
        syncThemeToWeb()
    }

    override fun onPause() {
        renewalJob?.cancel()
        webView?.onPause()
        super.onPause()
    }

    override fun onCompanionPrefsChanged(change: CompanionPrefs.Change) {
        if (isResumed) {
            when (change) {
                CompanionPrefs.Change.HOME_URL -> loadHome(showMask = true)
                CompanionPrefs.Change.NATIVE_THEME -> syncThemeToWeb()
                else -> Unit
            }
        }
    }

    override fun onDestroyView() {
        CompanionPrefs.removeListener(this)
        loadJob?.cancel()
        loadJob = null
        artworkJob?.cancel()
        artworkJob = null
        renewalJob?.cancel()
        renewalJob = null
        sessionStartedAt = null
        configuredUrl = null
        pageUrl = null
        pendingPageUrl = null
        webView?.let { browser ->
            setBridge(browser, null)
            browser.stopLoading()
            (browser.parent as? ViewGroup)?.removeView(browser)
            browser.destroy()
        }
        webView = null
        super.onDestroyView()
    }

    private companion object {
        const val BRIDGE = "CompanionBridge"
        const val RENEW_SESSION_AFTER_MS = 25 * 60 * 1000L
    }
}
