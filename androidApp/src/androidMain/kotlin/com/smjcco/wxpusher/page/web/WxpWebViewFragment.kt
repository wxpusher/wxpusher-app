package com.smjcco.wxpusher.page.web

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context.CLIPBOARD_SERVICE
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.smjcco.wxpusher.R
import com.smjcco.wxpusher.ad.WxpBannerAdView
import com.smjcco.wxpusher.ad.WxpPangleAdManager
import com.smjcco.wxpusher.base.WxpBaseFragment
import com.smjcco.wxpusher.biz.ad.WxpAdManager
import com.smjcco.wxpusher.base.biz.WxpAppDataService
import com.smjcco.wxpusher.base.common.ApplicationUtils
import com.smjcco.wxpusher.base.common.WxpBaseInfoService
import com.smjcco.wxpusher.base.common.WxpDialogParams
import com.smjcco.wxpusher.base.common.WxpDialogUtils
import com.smjcco.wxpusher.base.common.WxpLogUtils
import com.smjcco.wxpusher.base.common.WxpToastUtils
import com.smjcco.wxpusher.dialog.ActionSheetDialogFragment
import com.smjcco.wxpusher.dialog.ActionSheetItem
import com.smjcco.wxpusher.page.main.CurrentTabProvider
import com.smjcco.wxpusher.page.web.bridge.BridgeContext
import com.smjcco.wxpusher.page.web.bridge.WxpWebBridgeManager
import com.smjcco.wxpusher.utils.DeviceUtils
import com.smjcco.wxpusher.web.AppFeVersionManager
import com.smjcco.wxpusher.web.WxpWebHostPolicy
import com.smjcco.wxpusher.wxapi.WxpWeixinOpenManager
import com.tencent.mm.opensdk.modelmsg.SendMessageToWX
import java.util.concurrent.Executors

open class WxpWebViewFragment : WxpBaseFragment() {
    companion object Companion {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_SHOW_AD = "extra_show_ad"
        private const val DEVICE_TOKEN_KEY = "deviceToken"
        private const val DEVICE_PLATFORM_KEY = "platform"
        private const val DEVICE_VERSION_NAME_KEY = "versionName"
        private const val FRAME_SAFE_KEY = "wxpFrameSafe"
        private const val JS_BRIDGE_NAME = "wxpusher"
        const val OPTION_MENU_COPY_LINK = "copy_link"
        const val OPTION_MENU_WEIXIN_SHARE = "weixin_share"
        const val OPTION_MENU_SHARE = "share"
        const val OPTION_MENU_OPEN_BROWSER = "open_browser"
        val SUPPORTED_OPTION_MENU_KEYS = setOf(
            OPTION_MENU_COPY_LINK,
            OPTION_MENU_WEIXIN_SHARE,
            OPTION_MENU_SHARE,
            OPTION_MENU_OPEN_BROWSER
        )

        fun newInstance(url: String, showAd: Boolean = false): WxpWebViewFragment {
            val fragment = WxpWebViewFragment()
            val args = Bundle()
            args.putString(EXTRA_URL, url)
            args.putBoolean(EXTRA_SHOW_AD, showAd)
            fragment.arguments = args
            return fragment
        }
    }

    // Views
    private lateinit var webView: WebView
    private val mediaRequests = WxpWebMediaRequests(this)
    private lateinit var progressBar: ProgressBar
    private lateinit var thirdPartyBannerView: LinearLayout

    // 穿山甲底部 Banner 广告（仅消息详情页 showAd=true 时请求，最终是否展示由后端开关控制）
    private lateinit var adContainerView: LinearLayout
    private var adBannerView: WxpBannerAdView? = null
    private var showAd = false
    private var adRequested = false

    //浏览器操作按钮
    private lateinit var webOptBannerView: View
    private lateinit var backButton: ImageButton
    private lateinit var forwardButton: ImageButton
    private lateinit var refreshButton: ImageButton
    private lateinit var closeButton: ImageButton

    // Properties
    private var targetUrl: String = ""
    private var showThirdPartyBanner = true
    private var lastLoadRequest: String? = null
    private var webDescription: String? = null
    private var optionMenuVisibleOverride: Boolean? = null
    private var optionMenuItemsOverride: Set<String>? = null
    private var bottomBarVisibleOverride: Boolean? = null
    private lateinit var bridgeContext: BridgeContext
    private lateinit var webBridgeManager: WxpWebBridgeManager

    /** 原生桥是否只对主 frame 开放，见 installJsBridge */
    private var bridgeFrameSafe = false

    /** addWebMessageListener 的回调在主线程，桥消息放到这个线程顺序处理（和 addJavascriptInterface 的 JavaBridge 线程一致） */
    private val bridgeExecutor = Executors.newSingleThreadExecutor()

    //图片长按菜单
    private var imageActionSheetDialogFragment: ActionSheetDialogFragment? = null


    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_webview, container, false)
    }

    fun getActivityHost(): AppCompatActivity? {
        if (activity == null) {
            return null
        }
        if (activity is AppCompatActivity) {
            return activity as AppCompatActivity?
        }
        return null
    }

    /**
     * 收口更新 Activity 标题：仅在允许更新时（当前为独立 Web 页或本 Fragment 为当前 Tab）才设置标题，
     * 避免在 ViewPager 中非当前 Tab 的网页加载完成后覆盖当前 Tab 的标题。
     */
    protected fun updateActivityTitle(title: String) {
        val act = activity ?: return
        val provider = act as? CurrentTabProvider
        if (provider != null && !provider.isFragmentCurrentTab(this)) {
            return
        }
        act.title = title
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI(view)
        setupWebView()
        targetUrl = arguments?.getString(EXTRA_URL) ?: ""
        showAd = arguments?.getBoolean(EXTRA_SHOW_AD, false) ?: false
        if (targetUrl.isEmpty()) {
            return
        }
        loadWebContentWithVersionCheck(targetUrl)
        loadAdIfNeeded()
    }

    open fun setupUI(view: View) {
        // 设置标题
        updateActivityTitle("")
        getActivityHost()?.supportActionBar?.setDisplayHomeAsUpEnabled(true)

        // 初始化视图
        webView = view.findViewById(R.id.webView)
        progressBar = view.findViewById(R.id.progressBar)
        thirdPartyBannerView = view.findViewById(R.id.thirdPartyBannerView)
        adContainerView = view.findViewById(R.id.adContainerView)
        webOptBannerView = view.findViewById(R.id.webOptionView)
        backButton = view.findViewById(R.id.backButton)
        forwardButton = view.findViewById(R.id.forwardButton)
        refreshButton = view.findViewById(R.id.refreshButton)
        closeButton = view.findViewById(R.id.closeButton)

        // 设置按钮点击事件
        backButton.setOnClickListener { onBackButtonClicked() }
        forwardButton.setOnClickListener { onForwardButtonClicked() }
        refreshButton.setOnClickListener { onRefreshButtonClicked() }
        closeButton.setOnClickListener { onCloseButtonClicked() }

        // 设置第三方内容banner点击事件
        thirdPartyBannerView.setOnClickListener { showThirdPartyContentAlert() }
    }

    private fun setupWebView() {
        val webSettings = webView.settings
        // WebView 有独立的文字缩放，按网页设计字号显示，保留手势缩放。
        webSettings.textZoom = 100
        webSettings.javaScriptEnabled = true
        webSettings.domStorageEnabled = true
        webSettings.loadWithOverviewMode = true
        webSettings.useWideViewPort = true
        webSettings.setSupportZoom(true)
        webSettings.builtInZoomControls = true
        webSettings.displayZoomControls = false
        webSettings.setSupportMultipleWindows(false)
        webSettings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

        // 设置User-Agent
        webSettings.userAgentString = webSettings.userAgentString + "/WxPusher-Android"

        initializeWebBridge()
        installJsBridge()

        webView.webViewClient = createWebViewClient()
        webView.webChromeClient = createWebChromeClient()

        // 设置长按监听器，用于检测图片长按事件
        webView.setOnLongClickListener { view ->
            handleWebViewLongClick(view as WebView)
        }
    }

    /**
     * 注入 H5 调用的 window.wxpusher.postMessage(json)，H5 侧写法不变。
     *
     * 消息详情页正文放在沙箱 iframe 里（monorepo docs/message-detail-sandbox-design.md 第 6.3 节），桥必须只对主 frame 开放：
     * - 支持 WEB_MESSAGE_LISTENER：用 addWebMessageListener，只有白名单源的 frame 才会注入对象，回调里再丢弃非主 frame 的消息
     *   （白名单域名的子 frame，例如 app-fe 内嵌的详情页外壳）。沙箱 iframe 是不透明源，根本拿不到对象
     * - 不支持的老 WebView：退回 addJavascriptInterface（所有 frame 都能调），加载白名单页面时带 wxpFrameSafe: 0，服务端对正文走受限模式
     */
    private fun installJsBridge() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, JS_BRIDGE_NAME, bridgeOriginRules()) { _, message, _, isMainFrame, _ ->
                val data = message.data
                if (!isMainFrame || data == null) {
                    return@addWebMessageListener
                }
                // 回调在主线程；和 addJavascriptInterface 一样放到单独的线程顺序处理，桥处理逻辑的线程环境不变
                runCatching { bridgeExecutor.execute { handleBridgeMessage(data) } } // 页面销毁后线程池已关闭，丢弃即可
            }
            bridgeFrameSafe = true
        } else {
            webView.addJavascriptInterface(WxpWebBridgeInterface(), JS_BRIDGE_NAME)
            bridgeFrameSafe = false
        }
        bridgeContext.frameSafe = bridgeFrameSafe
    }

    /**
     * addWebMessageListener 的源规则：白名单域名的 https / http 默认端口；本地调试 IP 额外放开 app-fe 开发服务器的 3000 端口
     */
    private fun bridgeOriginRules(): Set<String> {
        val rules = mutableSetOf<String>()
        for (host in WxpWebHostPolicy.DEFAULT_WHITELIST_HOSTS) {
            rules.add("https://$host")
            rules.add("http://$host")
            if (host.first().isDigit()) {
                rules.add("http://$host:3000")
            }
        }
        return rules
    }

    private fun handleBridgeMessage(messageJson: String) {
        if (!::webBridgeManager.isInitialized) {
            return
        }
        runCatching {
            webBridgeManager.onMessage(messageJson)
        }.onFailure {
            WxpLogUtils.w(message = "处理WebBridge消息失败", throwable = it)
        }
    }

    private fun initializeWebBridge() {
        webBridgeManager = WxpWebBridgeManager(
            context = createBridgeContext()
        )
    }

    private fun createBridgeContext(): BridgeContext {
        bridgeContext = BridgeContext(
            fragment = this,
            webView = webView
        )
        return bridgeContext
    }

    /**
     * 处理WebView长按事件
     * 使用HitTestResult检测是否点击了图片
     */
    private fun handleWebViewLongClick(webView: WebView): Boolean {
        val hitTestResult = webView.hitTestResult
        val type = hitTestResult.type

        // 检测是否为图片类型
        if (type == WebView.HitTestResult.IMAGE_TYPE ||
            type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        ) {
            val imageUrl = hitTestResult.extra
            if (!imageUrl.isNullOrBlank()) {
                handleImageLongPress(imageUrl)
            }
            return true
        }
        return false
    }

    private fun createWebViewClient(): WebViewClient {
        return object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                val uri = url.toUri()
                val scheme = uri.scheme?.lowercase()

                // 标准web协议直接在WebView中加载
                val webSchemes = listOf("http", "https", "about", "file")
                return if (webSchemes.contains(scheme)) {
                    // 如果是白名单域名，需要添加token header
                    if (isHostInWhitelist(uri.host)) {
                        val newRequest = createRequestWithTokenIfNeeded(url)
                        if (lastLoadRequest != url) {
                            if (::bridgeContext.isInitialized) {
                                bridgeContext.updateCurrentUrl(url)
                            }
                            view?.loadUrl(url, newRequest)
                            lastLoadRequest = url
                            return true
                        }
                    }
                    false
                } else {
                    // 非标准协议，调用系统处理
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, uri)
                        startActivity(intent)
                    } catch (e: Exception) {
                        WxpToastUtils.showToast("无法打开链接，reason=${e.message}")
                        WxpLogUtils.w(message = "打开连接失败,url=${uri}", throwable = e)
                    }
                    true
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                mediaRequests.cancel()
                if (::bridgeContext.isInitialized) {
                    bridgeContext.updateCurrentUrl(url)
                }
                webDescription = ""
                progressBar.visibility = View.VISIBLE
                progressBar.progress = 0

                // 检查是否需要显示第三方内容banner
                checkAndShowThirdPartyBanner(url)

                // 如果是订阅管理页面，隐藏菜单
                updateMenuVisibility(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                progressBar.visibility = View.GONE

                // 获取网页描述，分享的时候可以用到
                view?.evaluateJavascript(
                    "(function() { var meta = document.querySelector('meta[name=\"description\"]'); return meta ? meta.content : ''; })();"
                ) { value ->
                    if (!value.isNullOrBlank() && value != "null") {
                        var desc = value
                        if (desc.startsWith("\"") && desc.endsWith("\"")) {
                            desc = desc.substring(1, desc.length - 1)
                        }
                        desc = desc.replace("\\\"", "\"").replace("\\\\", "\\")
                        if (desc.isNotBlank()) {
                            webDescription = desc
                        }
                    }
                }

                // 设置网页标题
                val webTitle = view?.title
                updateActivityTitle(if (!webTitle.isNullOrEmpty()) webTitle else "网页内容")

                // 检查第三方内容banner
                checkAndShowThirdPartyBanner(url)

                // 更新按钮状态
                updateWebOptionBtnStatus()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    Log.d("WxpWebViewActivity", "onReceivedError: " + error?.description)
                    progressBar.visibility = View.GONE
                    updateActivityTitle("加载失败")
                    WxpToastUtils.showToast("加载失败")
                    updateWebOptionBtnStatus()
                }
            }
        }
    }

    private fun createWebChromeClient(): WebChromeClient {
        return object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                mediaRequests.chooseFile(filePathCallback, fileChooserParams)
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                mediaRequests.requestCamera(request, webView.url)
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                mediaRequests.cancelCameraRequest(request)
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                progressBar.progress = newProgress
                if (newProgress >= 100) {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                updateActivityTitle(if (!title.isNullOrBlank()) title else "网页内容")
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // 处理target="_blank"链接
                val transport = resultMsg?.obj as? WebView.WebViewTransport
                transport?.webView = view
                resultMsg?.sendToTarget()
                return true
            }

            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                val params = WxpDialogParams(
                    title = message,
                    rightText = "我知道了",
                    rightBlock = { result?.confirm() }
                )
                WxpDialogUtils.showDialog(params)
                return true
            }
        }
    }

    fun loadWebContent(targetUrl: String) {
        if (::bridgeContext.isInitialized) {
            bridgeContext.updateCurrentUrl(targetUrl)
        }
        val headers = createRequestWithTokenIfNeeded(targetUrl)
        webView.loadUrl(targetUrl, headers)
    }

    private fun loadWebContentWithVersionCheck(url: String) {
        if (!shouldCheckAppFeVersion(url)) {
            loadWebContent(url)
            return
        }
        val pendingVersion = AppFeVersionManager.consumePendingRefreshVersion(url)
        val finalUrl = if (!pendingVersion.isNullOrBlank()) {
            clearWebViewCacheForVersionUpdate(pendingVersion)
            AppFeVersionManager.appendVersionParam(url, pendingVersion)
        } else {
            url
        }
        loadWebContent(finalUrl)
    }

    private fun clearWebViewCacheForVersionUpdate(remoteVersion: String) {
        webView.clearCache(true)
        webView.clearHistory()
        WxpLogUtils.i(
            "WxpWebViewFragment",
            "app_fe版本更新触发缓存清理, remote=$remoteVersion"
        )
    }

    private fun shouldCheckAppFeVersion(url: String): Boolean {
        val uri = url.toUri()
        val host = uri.host
        val path = uri.path ?: return false
        if (!isHostInWhitelist(host)) {
            return false
        }
        return path.contains("/app")
    }

    private fun isHostInWhitelist(host: String?): Boolean {
        return WxpWebHostPolicy.isHostInWhitelist(host)
    }

    private fun createRequestWithTokenIfNeeded(url: String): Map<String, String> {
        val headers = mutableMapOf<String, String>()
        val uri = url.toUri()

        if (isHostInWhitelist(uri.host)) {
            val loginInfo = WxpAppDataService.getLoginInfo()
            val deviceToken = loginInfo?.deviceToken ?: ""
            val versionName = WxpBaseInfoService.getAppVersionName()
            // WebView 请求头描述的是 App FE 所处的客户端环境，不用于选择后端推送通道。
            val platform = WxpBaseInfoService.getClientPlatform()

            headers[DEVICE_TOKEN_KEY] = deviceToken
            headers[DEVICE_VERSION_NAME_KEY] = versionName
            headers[DEVICE_PLATFORM_KEY] = platform
            if (!bridgeFrameSafe) {
                // 老 WebView 的桥对所有 frame 开放，告诉服务端消息详情页正文走受限模式
                headers[FRAME_SAFE_KEY] = "0"
            }
        }

        return headers
    }

    private fun checkAndShowThirdPartyBanner(url: String?) {
        if (url == null) return

        val uri = url.toUri()
        if (isHostInWhitelist(uri.host)) {
            hideBanner()
        } else {
            showBanner()
        }
    }

    private fun showBanner() {
        if (!showThirdPartyBanner) return

        thirdPartyBannerView.visibility = View.VISIBLE
    }

    private fun hideBanner() {
        thirdPartyBannerView.visibility = View.GONE
    }

    /**
     * 仅消息详情页（showAd=true）才请求广告：先问后端开关，放行后才初始化穿山甲 SDK 并加载 Banner，
     * 不展示广告的用户全程不会初始化 SDK。对照 iOS WxpWebViewController.loadAdIfNeeded。
     */
    private fun loadAdIfNeeded() {
        if (!showAd || adRequested) return
        adRequested = true
        WxpAdManager.fetchAdConfig(WxpBannerAdView.messageDetailSlotId) { resp ->
            if (resp?.showAd != true || view == null) return@fetchAdConfig
            WxpPangleAdManager.ensureStarted { ready ->
                // 初始化期间页面可能已关闭
                if (ready && view != null) {
                    loadBannerAd()
                }
            }
        }
    }

    private fun loadBannerAd() {
        if (adBannerView != null) return
        val host = getActivityHost() ?: return
        val banner = WxpBannerAdView(host)
        banner.callback = object : WxpBannerAdView.Callback {
            override fun onAdRendered(adView: WxpBannerAdView, heightPx: Int) {
                val lp = adContainerView.layoutParams
                lp.height = heightPx
                adContainerView.layoutParams = lp
                adContainerView.visibility = View.VISIBLE
            }

            override fun onAdFailed(adView: WxpBannerAdView) {
                hideAdContainer()
            }

            override fun onAdClosed(adView: WxpBannerAdView) {
                hideAdContainer()
            }
        }
        adContainerView.removeAllViews()
        adContainerView.addView(
            banner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        )
        adBannerView = banner
        banner.loadAd(WxpBannerAdView.messageDetailSlotId, webView.width)
    }

    private fun hideAdContainer() {
        adContainerView.visibility = View.GONE
        val lp = adContainerView.layoutParams
        lp.height = 0
        adContainerView.layoutParams = lp
    }

    private fun updateMenuVisibility(url: String?) {
        applyWebChromeVisibility(url)
    }

    private fun applyWebChromeVisibility(url: String?) {
        val resolvedUrl = url ?: (webView.url ?: targetUrl)
        activity?.invalidateOptionsMenu()
        webOptBannerView.visibility = if (resolveBottomBarVisible(resolvedUrl)) View.VISIBLE else View.GONE
    }

    private fun resolveOptionMenuVisible(url: String?): Boolean {
        optionMenuVisibleOverride?.let {
            return it
        }
        if (url.isNullOrBlank()) {
            return true
        }
        val uri = url.toUri()
        return !(isHostInWhitelist(uri.host) && uri.path?.contains("wxuser") == true)
    }

    private fun resolveBottomBarVisible(url: String?): Boolean {
        bottomBarVisibleOverride?.let {
            return it
        }
        if (url.isNullOrBlank()) {
            return true
        }
        val uri = url.toUri()
        return !(isHostInWhitelist(uri.host) && uri.path?.contains("app") == true)
    }

    private fun resolveEnabledOptionMenuItems(): Set<String> {
        val overrideItems = optionMenuItemsOverride
        return if (overrideItems == null) {
            SUPPORTED_OPTION_MENU_KEYS
        } else {
            overrideItems.intersect(SUPPORTED_OPTION_MENU_KEYS)
        }
    }

    private fun optionMenuKeyToItemId(optionKey: String): Int? {
        return when (optionKey) {
            OPTION_MENU_COPY_LINK -> R.id.action_copy_link
            OPTION_MENU_WEIXIN_SHARE -> R.id.action_weixin_share
            OPTION_MENU_SHARE -> R.id.action_share
            OPTION_MENU_OPEN_BROWSER -> R.id.action_open_browser
            else -> null
        }
    }

    fun setOptionMenuVisibleOverride(visible: Boolean?) {
        activity?.runOnUiThread {
            optionMenuVisibleOverride = visible
            val currentUrl = if (::webView.isInitialized) webView.url ?: targetUrl else targetUrl
            applyWebChromeVisibility(currentUrl)
        }
    }

    fun setOptionMenuItemsOverride(options: Set<String>?) {
        activity?.runOnUiThread {
            optionMenuItemsOverride = options?.intersect(SUPPORTED_OPTION_MENU_KEYS)
            val currentUrl = if (::webView.isInitialized) webView.url ?: targetUrl else targetUrl
            applyWebChromeVisibility(currentUrl)
        }
    }

    fun setBottomBarVisibleOverride(visible: Boolean?) {
        activity?.runOnUiThread {
            bottomBarVisibleOverride = visible
            val currentUrl = if (::webView.isInitialized) webView.url ?: targetUrl else targetUrl
            applyWebChromeVisibility(currentUrl)
        }
    }

    private fun updateWebOptionBtnStatus() {
        backButton.isEnabled = webView.canGoBack()
        backButton.alpha = if (webView.canGoBack()) 1.0f else 0.5f

        forwardButton.isEnabled = webView.canGoForward()
        forwardButton.alpha = if (webView.canGoForward()) 1.0f else 0.5f
    }

    // 按钮点击事件
    private fun onBackButtonClicked() {
        if (webView.canGoBack()) {
            webView.goBack()
        }
    }

    private fun onForwardButtonClicked() {
        if (webView.canGoForward()) {
            webView.goForward()
        }
    }

    private fun onRefreshButtonClicked() {
        webView.reload()
    }

    open fun onCloseButtonClicked() {
        activity?.finish()
    }

    /** 供桥调用：关闭当前 WebView 承载页 */
    fun closeWebPage() {
        activity?.runOnUiThread {
            activity?.finish()
        }
    }

    private fun showThirdPartyContentAlert() {
        val params = WxpDialogParams(
            title = "第三方内容提示",
            message = "当前页面包含第三方提供的内容。这些内容由第三方独立提供和维护，与WxPusher无关。请谨慎对待页面中的信息，WxPusher不对第三方内容的准确性、安全性或合法性承担责任。\n\n如果您对内容有疑问或遇到问题，请直接联系内容提供方。",
            rightText = "我知道了"
        )
        WxpDialogUtils.showDialog(params)
    }


    /**
     * 创建菜单的时候，调用webview创建
     */
    fun onActivityCreateOptionsMenu(menu: Menu?, menuInflater: MenuInflater): Boolean {
        val url = webView.url ?: targetUrl
        if (!resolveOptionMenuVisible(url)) {
            return false
        }
        val enabledOptionKeys = resolveEnabledOptionMenuItems()
        if (enabledOptionKeys.isEmpty()) {
            return false
        }

        menuInflater.inflate(R.menu.webview_menu, menu)
        val enabledItemIds = enabledOptionKeys.mapNotNull { optionMenuKeyToItemId(it) }.toSet()
        val allItemIds = SUPPORTED_OPTION_MENU_KEYS.mapNotNull { optionMenuKeyToItemId(it) }
        allItemIds.forEach { itemId ->
            if (!enabledItemIds.contains(itemId)) {
                menu?.removeItem(itemId)
            }
        }
        return true
    }

    /**
     * 当菜单被点击的时候
     */
    fun onActivityOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    activity?.finish()
                }
                true
            }

            R.id.action_copy_link -> {
                copyLinkToClipboard()
                true
            }

            R.id.action_weixin_share -> {
                weixinShareURL()
                true
            }

            R.id.action_share -> {
                shareURL()
                true
            }

            R.id.action_open_browser -> {
                openInBrowser()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun copyLinkToClipboard() {
        val url = webView.url ?: targetUrl
        val clipboard = context?.getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("网页链接", url)
        clipboard.setPrimaryClip(clip)
        WxpToastUtils.showToast("复制成功")
    }

    private fun weixinShareURL() {
        val url = webView.url ?: targetUrl
        //获取网页截图
        val bitmap = createBitmap(webView.width, webView.height)
        val canvas = Canvas(bitmap)
        webView.draw(canvas)

        WxpWeixinOpenManager.shareWebPage(
            url = url,
            title = webView.title ?: "网页内容",
            description = if (webDescription.isNullOrEmpty()) "" else webDescription!!, // 使用获取到的描述,
            thumbBitmap = bitmap,
            scene = SendMessageToWX.Req.WXSceneSession
        ) { response, error ->
            if (error != null) {
                WxpToastUtils.showToast("分享失败: ${error.message}")
                return@shareWebPage
            }
        }
    }

    private fun shareURL() {
        val url = webView.url ?: targetUrl
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivity(Intent.createChooser(intent, "分享链接"))
    }

    private fun openInBrowser() {
        val url = webView.url ?: targetUrl
        try {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            startActivity(intent)
        } catch (e: Exception) {
            WxpToastUtils.showToast("无法打开浏览器")
            WxpLogUtils.w(message = "无法在浏览器中打开,url=${url}", throwable = e)
        }
    }

    /**
     * 是否处理了返回事件，处理了返回true，不需要外部再处理
     */
    fun onBackPressed(): Boolean {
        if (webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        bridgeExecutor.shutdown()
        webView.destroy()
    }

    /**
     * JavaScript接口类，处理来自WebView的消息
     */
    inner class WxpWebBridgeInterface {

        /**
         * 接收来自JavaScript的消息
         * JavaScript调用方式: window.wxpusher.postMessage(JSON.stringify({action: 'payRequest', data: {...}}))
         */
        @JavascriptInterface
        fun postMessage(messageJson: String) {
            handleBridgeMessage(messageJson)
        }
    }

    /**
     * 处理图片长按事件
     */
    private fun handleImageLongPress(imageUrl: String) {
        if (imageUrl.isBlank()) {
            return
        }
        WxpLogUtils.d(message = "图片长按: $imageUrl")
        // 显示菜单
        showImageActionSheet(imageUrl)
    }

    /**
     * 显示图片操作菜单
     */
    private fun showImageActionSheet(imageUrl: String) {
        val saveImageItem = ActionSheetItem("保存图片") {
            saveImage(imageUrl)
        }

//        val scanQrCodeItem = ActionSheetItem("扫描二维码") {
//            // TODO: 实现扫描二维码功能
//            WxpToastUtils.showToast("扫描二维码功能待实现")
//        }

        val actionList = listOf(
            listOf(saveImageItem)
        )
        imageActionSheetDialogFragment?.dismiss()
        imageActionSheetDialogFragment = ActionSheetDialogFragment(actionList)
        imageActionSheetDialogFragment?.show(
            requireActivity().supportFragmentManager,
            "image_action_sheet"
        )
        DeviceUtils.vibrator()
    }

    /**
     * 保存图片到相册
     */
    private fun saveImage(imageUrl: String) {
        WxpToastUtils.showToast("正在保存...")
        WxpImageSaveHelper(ApplicationUtils.getApplication())
            .saveImageToGallery(
                imageUrl = imageUrl,
                onSuccess = {
                    WxpToastUtils.showToast("保存成功")
                },
                onError = { errorMessage ->
                    WxpToastUtils.showToast(errorMessage)
                }
            )
    }

    override fun onDestroyView() {
        mediaRequests.cancel()
        adBannerView?.destroy()
        adBannerView = null
        webView.stopLoading()
        webView.setWebChromeClient(null)
        webView.destroy()
        super.onDestroyView()
    }

}
