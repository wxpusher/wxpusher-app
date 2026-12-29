package com.smjcco.wxpusher.page.main

import android.Manifest
import android.content.Intent
import androidx.core.net.toUri
import com.smjcco.wxpusher.biz.link.WxpLinkClassifier
import com.smjcco.wxpusher.biz.link.WxpLinkType
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.widget.ImageView
import androidx.lifecycle.lifecycleScope
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.appbar.MaterialToolbar
import com.smjcco.wxpusher.R
import com.smjcco.wxpusher.base.WxpBaseActivity
import com.smjcco.wxpusher.base.biz.WxpAppDataService
import com.smjcco.wxpusher.base.common.WxpLogUtils
import com.smjcco.wxpusher.base.common.WxpSaveService
import com.smjcco.wxpusher.base.common.WxpToastUtils
import com.smjcco.wxpusher.base.common.flush
import com.smjcco.wxpusher.biz.notify.WxpNotifyClickResolver
import com.smjcco.wxpusher.biz.subscribe.WxpSubscribeLinkManager
import com.smjcco.wxpusher.biz.tab.WxpTabConfig
import com.smjcco.wxpusher.biz.tab.WxpTabConfigStore
import com.smjcco.wxpusher.biz.version.WxpVersionCheckManager
import com.smjcco.wxpusher.common.WxpSaveKey
import com.smjcco.wxpusher.custom.CompanionPrefs
import com.smjcco.wxpusher.custom.CompanionArtwork
import com.smjcco.wxpusher.page.main.fragment.CompanionWebFragment
import kotlinx.coroutines.launch
import com.smjcco.wxpusher.page.main.fragment.ITabMenuProvider
import com.smjcco.wxpusher.page.main.fragment.MessageListFragment
import com.smjcco.wxpusher.page.main.fragment.ProfileFragment
import com.smjcco.wxpusher.page.main.fragment.WxpExtFuncFragment
import com.smjcco.wxpusher.page.main.fragment.WxpProviderListFragment
import com.smjcco.wxpusher.push.PushManager
import com.smjcco.wxpusher.push.VendorSubscribeGuide
import com.smjcco.wxpusher.push.ws.alert.WsAlertPlayer
import com.smjcco.wxpusher.push.ws.keepalive.KeepWsAliveServiceStarter
import com.smjcco.wxpusher.utils.PermissionRequester
import com.smjcco.wxpusher.utils.PermissionUtils
import com.smjcco.wxpusher.utils.ThreadUtils
import com.smjcco.wxpusher.utils.WxpJumpPageUtils
import com.xiaomi.mipush.sdk.MiPushMessage
import com.xiaomi.mipush.sdk.PushMessageHelper
import nl.joery.animatedbottombar.AnimatedBottomBar

/**
 * app 首页 - 使用 ViewPager2 + 悬浮胶囊 AnimatedBottomBar 实现 Tab 切换，
 * 首屏默认展示「陪伴主页」网站，完整保留原版消息列表、个人中心与通知直达/透明中转能力。
 */
class WxpMainActivity : WxpBaseActivity(), CurrentTabProvider, CompanionPrefs.Listener {

    override fun isFragmentCurrentTab(fragment: Fragment): Boolean {
        return pagerAdapter.getFragmentAt(viewPager.currentItem) == fragment
    }

    private lateinit var appBar: View
    private lateinit var toolbar: MaterialToolbar
    private lateinit var toolbarTitleText: TextView
    private lateinit var viewPager: ViewPager2
    private lateinit var bottomBarCapsule: View
    private lateinit var bottomBar: AnimatedBottomBar
    private lateinit var pagerAdapter: MainPagerAdapter
    private var currentMenuProvider: ITabMenuProvider? = null
    private var currentMenu: Menu? = null

    // 底部 tab 枚举与当前有序列表
    private enum class MainTab { COMPANION_HOME, MESSAGE_LIST, MARKET, EXT_FUNC, PROFILE }

    private var tabs: List<MainTab> = emptyList()
    private var appliedTabConfig: WxpTabConfig? = null
    private var appliedThemeMode: String = CompanionPrefs.THEME_ROSE
    private var kvListenerId: Int = -1
    private var lastUnreadCount: Int = 0
    private var isSyncingBottomBar = false

    private var permissionRequester: PermissionRequester? = null

    companion object {
        const val INTENT_KEY_URL = "url"
        const val INTENT_KEY_SOURCE_URL = "sourceUrl"
        const val INTENT_KEY_SUBSCRIBE_INTENT_ID = "subscribeIntentId"
        private const val KEY_SELECTED_TAB = "selected_tab_index"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedThemeMode = CompanionPrefs.getThemeMode(this)
        setTheme(CompanionPrefs.mainThemeRes(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main_activity)

        initViews()
        // 订阅链接拉起：先记下来，没登录时登录完成回到首页再打开
        val hasSubscribeLink = captureSubscribeLink(intent)

        if (checkAppStatus()) {
            finish()
            return
        }

        setupTabListeners()
        val initialTabOverride = savedInstanceState?.getInt(KEY_SELECTED_TAB, -1) ?: -1
        rebuildTabs(WxpTabConfigStore.read(), initialTabOverride)
        setupKvListener()
        CompanionPrefs.addListener(this)

        setUpPermissionRequester()
        setupBackHandler()

        onIntent(intent)
        addOnNewIntentListener {
            captureSubscribeLink(it)
            onIntent(it)
        }
        if (!hasSubscribeLink) {
            WxpSubscribeLinkManager.checkRestoreOnce(WxpSubscribeFactors.collect(this))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::viewPager.isInitialized) {
            outState.putInt(KEY_SELECTED_TAB, viewPager.currentItem)
        }
        super.onSaveInstanceState(outState)
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val currentFrag = if (::pagerAdapter.isInitialized) {
                    pagerAdapter.getFragmentAt(viewPager.currentItem)
                } else null
                if (currentFrag is CompanionWebFragment && currentFrag.goBackIfPossible()) {
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
    }

    private fun captureSubscribeLink(intent: Intent?): Boolean {
        if (intent == null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            return false
        }
        val intentId = intent.getStringExtra(INTENT_KEY_SUBSCRIBE_INTENT_ID)
        val pageUrl = if (!intentId.isNullOrEmpty()) {
            WxpSubscribeLinkManager.pageUrlForIntent(intentId)
        } else {
            WxpSubscribeLinkManager.toPageUrl(intent.data?.toString())
        } ?: return false
        WxpSubscribeLinkManager.savePending(pageUrl)
        intent.removeExtra(INTENT_KEY_SUBSCRIBE_INTENT_ID)
        intent.data = null
        return true
    }

    fun permissionRequest() {
        if (permissionRequester == null) {
            PermissionUtils.gotoNotificationSettingPage()
        } else {
            permissionRequester?.request {
                if (!it) {
                    WxpToastUtils.showToast("你拒绝了通知权限，将无法给你发送通知提醒")
                }
            }
        }
    }

    private fun setUpPermissionRequester() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return
        }

        permissionRequester = PermissionRequester(
            this, Manifest.permission.POST_NOTIFICATIONS,
            "需要发送通知权限",
            "WxPusher是一个消息推送平台，当有新消息到达的时候，我们会第一时间给你发送通知，因此需要你授予发送通知的权限，否则我们无法发送消息通知，你可能会因此遗漏消息，是否授予权限？",
            "缺少必须的通知权限",
            "本应用核心功能是发送消息通知，缺少通知权限会导致你无法收到消息通知。\n\n打开方式：点击“去设置”-“通知管理”-打开允许通知"
        ) {
            PermissionUtils.gotoNotificationSettingPage()
        }
    }

    private fun onIntent(intent: Intent?) {
        WxpSubscribeLinkManager.consumePending()?.let {
            WxpJumpPageUtils.jumpToWebUrl(it, this)
            return
        }
        if (intent == null) {
            return
        }
        val url = getNotifyClickParam(intent, INTENT_KEY_URL)
        if (url.isNullOrEmpty()) {
            return
        }
        openNotifyClickUrl(url, getNotifyClickParam(intent, INTENT_KEY_SOURCE_URL))
    }

    private fun getNotifyClickParam(intent: Intent, key: String): String? {
        val extraValue = intent.getStringExtra(key)
        if (!extraValue.isNullOrEmpty()) {
            return extraValue
        }

        val queryValue = intent.data?.getQueryParameter(key)
        if (!queryValue.isNullOrEmpty()) {
            return queryValue
        }

        val miPushMessage =
            intent.getSerializableExtra(PushMessageHelper.KEY_MESSAGE) as MiPushMessage?
        return miPushMessage?.extra?.get(key)
    }

    private fun openNotifyClickUrl(url: String, sourceUrl: String?) {
        val target = WxpNotifyClickResolver.resolve(url, sourceUrl) ?: return
        // 直接唤起外部协议，无法唤起时回到原消息详情。
        if (WxpLinkClassifier.classify(target.url) == WxpLinkType.EXTERNAL) {
            val opened = runCatching {
                val externalIntent = Intent(Intent.ACTION_VIEW, target.url.toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(externalIntent)
                true
            }.getOrDefault(false)
            if (opened) {
                moveTaskToBack(true)
                return
            }
            target.fallbackUrl?.let { detailUrl ->
                WxpJumpPageUtils.jumpToWebUrl(detailUrl, this)
                return
            }
        }
        WxpJumpPageUtils.jumpToWebUrl(target.url, this, fallbackUrl = target.fallbackUrl)
    }

    private fun checkAppStatus(): Boolean {
        if (!WxpSaveService.get(WxpSaveKey.UserHasAgreement, false)) {
            WxpJumpPageUtils.jumpToUserAgreement(this)
            finish()
            return true
        }
        val token = WxpAppDataService.getLoginInfo()?.deviceToken
        if (token.isNullOrEmpty()) {
            WxpJumpPageUtils.jumpToLogin(this)
            return true
        }
        return false
    }

    private fun initViews() {
        appBar = findViewById(R.id.main_app_bar)
        toolbar = findViewById(R.id.main_toolbar)
        toolbarTitleText = findViewById(R.id.toolbar_title_text)
        viewPager = findViewById(R.id.view_pager)
        bottomBarCapsule = findViewById(R.id.bottom_bar_capsule)
        bottomBar = findViewById(R.id.bottom_bar)
        val companionIcon = findViewById<ImageView>(R.id.toolbar_couple_avatar)
        CompanionArtwork.observe(this, this) {
            CompanionArtwork.display(companionIcon, it?.together, R.mipmap.ic_launcher)
        }

        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayShowTitleEnabled(false)

        tintCompanionChrome()

        // 适配全面屏底部手势导航栏间距
        val baseBottomMargin = (6 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(bottomBarCapsule) { view, insets ->
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val lp = view.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            if (lp != null) {
                lp.bottomMargin = baseBottomMargin + navBars.bottom
                view.layoutParams = lp
            }
            insets
        }
    }

    // 根据配置构建有序 tab 列表：陪伴(首屏) → 消息 → 消息市场(可配) → 扩展功能(可配) → 我的
    private fun buildTabs(config: WxpTabConfig): List<MainTab> {
        val list = mutableListOf(MainTab.COMPANION_HOME, MainTab.MESSAGE_LIST)
        if (config.market) {
            list.add(MainTab.MARKET)
        }
        if (config.extFunc) {
            list.add(MainTab.EXT_FUNC)
        }
        list.add(MainTab.PROFILE)
        return list
    }

    private fun tabTitle(tab: MainTab): String = when (tab) {
        MainTab.COMPANION_HOME -> getString(R.string.tab_companion_home)
        MainTab.MESSAGE_LIST -> getString(R.string.tab_messages)
        MainTab.MARKET -> getString(R.string.tab_market)
        MainTab.EXT_FUNC -> getString(R.string.tab_ext_func)
        MainTab.PROFILE -> getString(R.string.tab_profile)
    }

    private fun tabHeaderTitle(tab: MainTab): String = when (tab) {
        MainTab.COMPANION_HOME -> getString(R.string.app_name)
        MainTab.MESSAGE_LIST -> "消息收件箱"
        MainTab.MARKET -> "消息市场"
        MainTab.EXT_FUNC -> "扩展功能"
        MainTab.PROFILE -> "陪伴档案"
    }

    private fun tabIcon(tab: MainTab): Int = when (tab) {
        MainTab.COMPANION_HOME -> R.drawable.ic_tab_companion
        MainTab.MESSAGE_LIST -> R.drawable.ic_tab_message
        MainTab.MARKET -> R.drawable.ic_cloud
        MainTab.EXT_FUNC -> R.drawable.ic_ext_func
        MainTab.PROFILE -> R.drawable.ic_tab_profile
    }

    private fun tabViewId(tab: MainTab): Int = when (tab) {
        MainTab.COMPANION_HOME -> 1001
        MainTab.MESSAGE_LIST -> 1002
        MainTab.MARKET -> 1003
        MainTab.EXT_FUNC -> 1004
        MainTab.PROFILE -> 1005
    }

    private fun setupTabListeners() {
        // 禁止 ViewPager 横向手势滑动，避免与陪伴页 Atropos 3D 卡片倾斜滑动冲突
        viewPager.isUserInputEnabled = false

        bottomBar.setOnTabSelectListener(object : AnimatedBottomBar.OnTabSelectListener {
            override fun onTabSelected(
                lastIndex: Int,
                lastTab: AnimatedBottomBar.Tab?,
                newIndex: Int,
                newTab: AnimatedBottomBar.Tab
            ) {
                if (isSyncingBottomBar) return
                if (newIndex in tabs.indices && viewPager.currentItem != newIndex) {
                    viewPager.setCurrentItem(newIndex, false)
                }
                applyTabChrome(newIndex)
            }

            override fun onTabReselected(index: Int, tab: AnimatedBottomBar.Tab) {
                val frag = pagerAdapter.getFragmentAt(index)
                if (frag is CompanionWebFragment) {
                    frag.reloadHome(showMask = false)
                }
            }
        })

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                if (position in tabs.indices && bottomBar.selectedIndex != position) {
                    isSyncingBottomBar = true
                    bottomBar.selectTabAt(position, animate = true)
                    isSyncingBottomBar = false
                }
                viewPager.post {
                    applyTabChrome(position)
                }
            }
        })
    }

    private fun applyTabChrome(position: Int) {
        val tab = tabs.getOrNull(position) ?: return
        val immersive = tab == MainTab.COMPANION_HOME
        appBar.visibility = if (immersive) View.GONE else View.VISIBLE
        toolbarTitleText.text = tabHeaderTitle(tab)
        updateMenuForCurrentTab(position)
    }

    private fun rebuildTabs(config: WxpTabConfig, selectedIndexOverride: Int = -1) {
        appliedTabConfig = config
        tabs = buildTabs(config)
        pagerAdapter = MainPagerAdapter(this)
        viewPager.adapter = pagerAdapter
        viewPager.offscreenPageLimit = tabs.size.coerceAtLeast(3)

        isSyncingBottomBar = true
        while (bottomBar.tabCount > 0) {
            bottomBar.removeTabAt(0)
        }
        tabs.forEach { tab ->
            bottomBar.addTab(
                bottomBar.createTab(
                    iconRes = tabIcon(tab),
                    title = tabTitle(tab),
                    id = tabViewId(tab)
                )
            )
        }

        val defaultIndex = if (CompanionPrefs.isLaunchHomeDefault(this)) {
            0
        } else {
            tabs.indexOf(MainTab.MESSAGE_LIST).coerceAtLeast(0)
        }
        val targetIndex = if (selectedIndexOverride in tabs.indices) selectedIndexOverride else defaultIndex
        viewPager.setCurrentItem(targetIndex, false)
        bottomBar.selectTabAt(targetIndex, animate = false)
        isSyncingBottomBar = false

        applyTabChrome(targetIndex)
        updateMessageUnreadBadge(lastUnreadCount)
    }

    fun updateMessageUnreadBadge(unreadCount: Int) {
        lastUnreadCount = unreadCount
        if (!::bottomBar.isInitialized) return
        val msgIndex = tabs.indexOf(MainTab.MESSAGE_LIST)
        if (msgIndex < 0 || msgIndex >= bottomBar.tabCount) return
        if (unreadCount > 0) {
            val label = if (unreadCount > 99) "99+" else unreadCount.toString()
            bottomBar.setBadgeAtTabIndex(msgIndex, AnimatedBottomBar.Badge(label))
        } else {
            bottomBar.clearBadgeAtTabIndex(msgIndex)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.clear()
        currentMenu = menu

        currentMenuProvider?.let { menuProvider ->
            val menuResId = menuProvider.getMenuResId()
            if (menuResId != 0) {
                menuInflater.inflate(menuResId, menu)
                menuProvider.onMenuCreated(menu)
            }
        }

        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        currentMenuProvider?.let { menuProvider ->
            if (menuProvider.onMenuItemSelected(item)) {
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun updateMenuForCurrentTab(position: Int) {
        val fragment = pagerAdapter.getFragmentAt(position)
        currentMenuProvider = if (fragment is ITabMenuProvider) fragment else null
        invalidateOptionsMenu()
    }

    override fun onResume() {
        super.onResume()
        if (CompanionPrefs.getThemeMode(this) != appliedThemeMode) {
            recreate()
            return
        }
        WsAlertPlayer.stopAll()
        PushManager.showOpenNoteRemindSettingDialog(this)
        KeepWsAliveServiceStarter.start(this)
        WxpVersionCheckManager.onAppForeground()
        ThreadUtils.runOnMainThread({
            if (!isFinishing && !isDestroyed) {
                VendorSubscribeGuide.current()?.autoPromptIfNeeded(this)
            }
        }, 1500L)
    }

    private fun setupKvListener() {
        kvListenerId = WxpSaveService.addListener { key ->
            if (key == WxpTabConfigStore.TAB_CONFIG_KEY) {
                refreshTabsIfConfigChanged()
            }
        }
    }

    private fun refreshTabsIfConfigChanged() {
        val applied = appliedTabConfig ?: return
        val latest = WxpTabConfigStore.read()
        if (applied == latest) {
            return
        }
        val currentTab = tabs.getOrNull(viewPager.currentItem)
        val fallbackIndex = tabs.indexOf(MainTab.MESSAGE_LIST).coerceAtLeast(0)
        val targetIndex = currentTab?.let { buildTabs(latest).indexOf(it) }?.takeIf { it >= 0 } ?: fallbackIndex
        rebuildTabs(latest, targetIndex)
    }

    fun showCompanionHome() {
        val index = tabs.indexOf(MainTab.COMPANION_HOME)
        if (index >= 0) {
            viewPager.setCurrentItem(index, false)
        }
    }

    private fun tintCompanionChrome() {
        val primaryColor = CompanionPrefs.primaryColor(this)
        bottomBar.tabColorSelected = primaryColor
        bottomBar.indicatorColor = primaryColor
        bottomBar.badgeBackgroundColor = primaryColor
    }

    override fun onCompanionPrefsChanged(change: CompanionPrefs.Change) {
        if (change == CompanionPrefs.Change.HOME_URL) {
            lifecycleScope.launch { CompanionArtwork.refresh(this@WxpMainActivity) }
        }
        val latest = CompanionPrefs.getThemeMode(this)
        if (latest == appliedThemeMode || isFinishing || isDestroyed) {
            return
        }
        if (change == CompanionPrefs.Change.WEB_THEME) {
            appliedThemeMode = latest
            tintCompanionChrome()
        } else if (change == CompanionPrefs.Change.NATIVE_THEME) {
            recreate()
        }
    }

    override fun onPause() {
        super.onPause()
        WxpLogUtils.flush()
    }

    override fun onDestroy() {
        CompanionPrefs.removeListener(this)
        if (kvListenerId >= 0) {
            WxpSaveService.removeListener(kvListenerId)
            kvListenerId = -1
        }
        super.onDestroy()
    }

    private inner class MainPagerAdapter(
        activity: AppCompatActivity
    ) : FragmentStateAdapter(activity) {

        override fun getItemCount(): Int = tabs.size

        override fun createFragment(position: Int): Fragment {
            return when (tabs[position]) {
                MainTab.COMPANION_HOME -> CompanionWebFragment()
                MainTab.MESSAGE_LIST -> MessageListFragment()
                MainTab.MARKET -> WxpProviderListFragment()
                MainTab.EXT_FUNC -> WxpExtFuncFragment()
                MainTab.PROFILE -> ProfileFragment()
            }
        }

        fun getFragmentAt(position: Int): Fragment? {
            return try {
                val fragmentId = getItemId(position)
                supportFragmentManager.findFragmentByTag("f$fragmentId")
            } catch (e: Exception) {
                null
            }
        }
    }
}
