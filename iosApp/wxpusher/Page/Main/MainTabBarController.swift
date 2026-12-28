import UIKit
import Toaster
import shared
class MainTabBarController: UITabBarController {
    
    override func viewDidLoad() {
        super.viewDidLoad()
        
        //没有同意隐私协议
        if(!WxpSaveService.shared.get(key: WxpSaveKey.UserHasAgreement, value: false)){
            WxpJumpPageUtils.jumpToUserAgreement()
            return
        }
        //没有登录
        let deviceToken = WxpAppDataService.shared.getLoginInfo()?.deviceToken ?? ""
        if(deviceToken.isEmpty){
            WxpJumpPageUtils.jumpToLogin()
            return
        }
        navigationItem.largeTitleDisplayMode = .automatic

        setupViewControllers()
//        setupAppearance()
        setupKvListener()
        notificationPermissionRemind()
        setupListenBackToRegisterAPNs()
        openSubscribeLinkOrRestore()
          
//        self.delegate = self
    }
    
    
    // MARK: - 统一订阅链接

    /// 订阅链接（Universal Links / scheme）转成 H5 落地页地址；不是订阅链接返回 false
    @discardableResult
    static func handleSubscribeLink(_ link: String?, openNow: Bool) -> Bool {
        guard let pageUrl = WxpSubscribeLinkManager.shared.toPageUrl(link: link) else {
            return false
        }
        handleSubscribePageUrl(pageUrl, openNow: openNow)
        return true
    }

    /// 微信开放标签拉起：extinfo 是订阅意图 id
    static func handleSubscribeIntentId(_ intentId: String) {
        handleSubscribePageUrl(WxpSubscribeLinkManager.shared.pageUrlForIntent(intentId: intentId), openNow: true)
    }

    /// 先暂存；已登录且首页已在显示时立即打开，否则等首页（登录后）加载时打开
    static func handleSubscribePageUrl(_ pageUrl: String, openNow: Bool) {
        WxpSubscribeLinkManager.shared.savePending(pageUrl: pageUrl)
        guard openNow else {
            return
        }
        let deviceToken = WxpAppDataService.shared.getLoginInfo()?.deviceToken ?? ""
        let root = UIApplication.shared.connectedScenes
            .compactMap { ($0 as? UIWindowScene)?.windows.first { $0.isKeyWindow }?.rootViewController }
            .first
        if !deviceToken.isEmpty, root is MainTabBarController,
           let url = WxpSubscribeLinkManager.shared.consumePending() {
            WxpJumpPageUtils.jumpToWebUrl(url: url)
        }
    }

    /// 首页加载：有暂存的订阅链接就打开；没有就做一次安装后还原（每次安装只查一次）
    private func openSubscribeLinkOrRestore() {
        DispatchQueue.main.async {
            if let url = WxpSubscribeLinkManager.shared.consumePending() {
                WxpJumpPageUtils.jumpToWebUrl(url: url)
                return
            }
            WxpSubscribeLinkManager.shared.checkRestoreOnce(factors: MainTabBarController.collectSubscribeFactors())
        }
    }

    /// 和 H5 落地页口径一致：屏幕用 pt，竖屏短边为宽；iOS 网页拿不到机型，这里也不传
    private static func collectSubscribeFactors() -> WxpSubscribeIntentFactors {
        let size = UIScreen.main.bounds.size
        return WxpSubscribeIntentFactors(
            os: "ios",
            osVersion: UIDevice.current.systemVersion,
            model: nil,
            screenW: KotlinInt(int: Int32(min(size.width, size.height).rounded())),
            screenH: KotlinInt(int: Int32(max(size.width, size.height).rounded())),
            dpr: KotlinDouble(double: Double(UIScreen.main.scale)),
            netType: nil,
            lang: Locale.preferredLanguages.first,
            tz: TimeZone.current.identifier
        )
    }

    //底部 tab 类型
    private enum MainTab { case messageList, market, extFunc, profile }

    //已应用的 tab 配置快照，用于 diff：仅变化才重建
    private var appliedTabConfig: WxpTabConfig?
    //tab 导航控制器缓存：重建时复用已存在实例，保留其导航栈与状态（关键：不打断压栈中的配置页）
    private var tabControllerCache: [MainTab: UINavigationController] = [:]
    //KV 变更监听 id（保存即广播机制）
    private var kvListenerId: Int32 = -1

    //按配置构建有序 tab：消息列表(必) → 消息市场(可配) → 扩展功能(可配) → 我的(必)
    private func currentTabs(_ config: WxpTabConfig) -> [MainTab] {
        var tabs: [MainTab] = [.messageList]
        if config.market {
            tabs.append(.market)
        }
        if config.extFunc {
            tabs.append(.extFunc)
        }
        tabs.append(.profile)
        return tabs
    }

    private func makeTabNavController(_ tab: MainTab) -> UINavigationController {
        let vc: UIViewController
        let item: UITabBarItem
        switch tab {
        case .messageList:
            vc = MessageListViewController()
            item = UITabBarItem(title: "消息列表",
                                image: UIImage(systemName: "paperplane"),
                                selectedImage: UIImage(systemName: "paperplane.fill"))
        case .market:
            vc = WxpProviderListViewController()
            item = UITabBarItem(title: "消息市场",
                                image: UIImage(systemName: "cloud"),
                                selectedImage: UIImage(systemName: "cloud.fill"))
        case .extFunc:
            vc = WxpExtFuncViewController()
            item = UITabBarItem(title: "扩展功能",
                                image: UIImage(systemName: "square.grid.2x2"),
                                selectedImage: UIImage(systemName: "square.grid.2x2.fill"))
        case .profile:
            vc = WxpProfileViewController()
            item = UITabBarItem(title: "我的",
                                image: UIImage(systemName: "person"),
                                selectedImage: UIImage(systemName: "person.fill"))
        }
        vc.tabBarItem = item
        return UINavigationController(rootViewController: vc)
    }

    //取缓存的导航控制器，没有则新建并缓存
    private func navController(for tab: MainTab) -> UINavigationController {
        if let cached = tabControllerCache[tab] {
            return cached
        }
        let nav = makeTabNavController(tab)
        tabControllerCache[tab] = nav
        return nav
    }

    private func setupViewControllers() {
        applyTabs(WxpTabConfigStore.shared.read(), initial: true)
    }

    //增量重建：复用已存在的 tab 实例，只新增/移除变化的 tab，按 tab 身份保持选中项。
    //复用当前 tab 的导航控制器 → 其已压栈的配置页得以保留，保存即重建时用户无感。
    private func applyTabs(_ config: WxpTabConfig, initial: Bool) {
        let oldTabs = appliedTabConfig.map { currentTabs($0) } ?? []
        let selectedTab: MainTab? = (!initial && selectedIndex >= 0 && selectedIndex < oldTabs.count)
            ? oldTabs[selectedIndex] : nil
        appliedTabConfig = config
        let newTabs = currentTabs(config)
        //丢弃已移除 tab 的缓存实例
        for tab in tabControllerCache.keys where !newTabs.contains(tab) {
            tabControllerCache.removeValue(forKey: tab)
        }
        self.viewControllers = newTabs.map { navController(for: $0) }
        // iOS 14–16 不支持窗口级 traitOverrides，在各个标签的导航栈指定默认字号。
        if #unavailable(iOS 17.0) {
            let traits = UITraitCollection(preferredContentSizeCategory: .large)
            for controller in children {
                setOverrideTraitCollection(traits, forChild: controller)
            }
        }
        //恢复到原来所在 tab；若该 tab 已被隐藏，回落到消息列表
        if let sel = selectedTab, let idx = newTabs.firstIndex(of: sel) {
            selectedIndex = idx
        } else if !initial {
            selectedIndex = 0
        }
        self.title = viewControllers?[selectedIndex].title
    }

    //注册 KV 变更监听（保存即广播）：tab_config 变化即增量重建，未变不动。
    //回调已由共享层 runAtMainSuspend 切到主线程。
    private func setupKvListener() {
        kvListenerId = WxpSaveService.shared.addListener(listener: { [weak self] key in
            guard let self = self, key == "tab_config" else {
                return
            }
            self.refreshTabsIfConfigChanged()
        })
    }

    private func refreshTabsIfConfigChanged() {
        guard let applied = appliedTabConfig else {
            return
        }
        let latest = WxpTabConfigStore.shared.read()
        if applied.market == latest.market && applied.extFunc == latest.extFunc {
            return
        }
        applyTabs(latest, initial: false)
    }
    
    //没有权限的异常提醒
    private func notificationPermissionRemind(){
        WxpPermissionUtils.requestNotificationPermission { success in
            if(!success){
                let params = WxpDialogParams()
                params.title = "异常提醒"
                params.message = "WxPusher必须要推送权限才能正常工作，请在【设置-WxPusher消息推送平台-通知】打开通知开关"
                params.leftText = "取消"
                params.rightText = "去设置"
                params.rightBlock = {
                    WxpJumpPageUtils.openAppSettings()
                }
                WxpDialogUtils.showDialog(params: params)
            }
        }
    }
    
    private func setupListenBackToRegisterAPNs(){
        //用户感知用户返回前台，检查是否打开了通知权限，如果已经打开，需要进行一次注册，才能获取到APNs token
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleAppActive),
            name: UIApplication.didBecomeActiveNotification,
            object: nil
        )
    }
    
    //感知app返回到前台了
    @objc func handleAppActive() {
        //没有pushToken，说明用户最开始可能没有给通知栏权限，每次打开app都会进行提醒，用户可能会打开通知权限，因此检查一次，进行注册
        let pushToken = WxpAppDataService.shared.getPushToken()
        if(pushToken == nil || pushToken!.isEmpty){
            //当页面显示的时候，检查权限，进行一次APNs注册，避免去设置页面打开，回来以后，没有触发注册
            UNUserNotificationCenter.current().getNotificationSettings { settings in
                if settings.authorizationStatus == .authorized {
                    DispatchQueue.main.async {
                        UIApplication.shared.registerForRemoteNotifications()
                    }
                    return
                }
            }
            print("在首页注册APNs")
            return
        }
    }
    
    deinit {
        NotificationCenter.default.removeObserver(self)
        if kvListenerId >= 0 {
            WxpSaveService.shared.removeListener(id: kvListenerId)
        }
    }
    
//    private func setupAppearance() {
//        // 设置 TabBar 外观
//        if #available(iOS 15.0, *) {
//            let appearance = UITabBarAppearance()
//            appearance.configureWithOpaqueBackground()
//            tabBar.standardAppearance = appearance
//            tabBar.scrollEdgeAppearance = appearance
//        }
//        
//        // 设置导航栏外观
//        if #available(iOS 15.0, *) {
//            let appearance = UINavigationBarAppearance()
//            appearance.configureWithOpaqueBackground()
//            UINavigationBar.appearance().standardAppearance = appearance
//            UINavigationBar.appearance().scrollEdgeAppearance = appearance
//        }
//    }
}


//extension MainTabBarController: UITabBarControllerDelegate {
//    func tabBarController(_ tabBarController: UITabBarController, shouldSelect viewController: UIViewController) -> Bool {
//        // 如果搜索栏正在激活，阻止切换 Tab，需要先关闭搜索栏，再进行tab切换
//        if let searchController = navigationItem.searchController,
//           searchController.isActive {
//            searchController.dismiss(animated: true) {
//                if let index = tabBarController.viewControllers?.firstIndex(of: viewController) {
//                    tabBarController.selectedIndex = index
//                    tabBarController.title = viewController.title
//                }
//            }
//            return false
//        }
//        return true
//    }
//    
//    //将当前tab容器VC的标题，设置为当前选中的tab 子VC的标题
//    func tabBarController(_ tabBarController: UITabBarController, didSelect viewController: UIViewController) {
//        tabBarController.title = viewController.title
//    }
//}

/// 扩展功能 tab —— 原生 WebView 容器加载 app-fe 的九宫格入口页。
/// 与消息市场 tab（WxpProviderListViewController）结构一致。
class WxpExtFuncViewController: WxpWebViewController {

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        title = "扩展功能"
        // 默认隐藏底部 webview 操作栏：父类首次 applyWebMenuVisibility 时 url 还是 nil 会默认显示，
        // 直到网页加载/H5 异步 setWebBottomBarVisible(false) 才隐藏，造成打开瞬间闪烁。这里提前置为隐藏。
        setBottomBarVisibleOverride(false)
        loadPage()
    }

    private var pageUrl: String {
        return "\(WxpConfig.shared.appFeUrl)/app/#/ext-func"
    }

    //覆盖为空，避免网页标题改变影响 tab 标题
    override func setPageTitle(title: String) {
    }

    override func updateWebOptionBtnStatus() {
        super.updateWebOptionBtnStatus()
        closeButton.isEnabled = webView?.canGoBack ?? false
    }

    override func getLastBtnIcon() -> String {
        return "house"
    }

    @objc func loadPage() {
        guard let url = URL(string: pageUrl) else {
            return
        }
        webView?.load(URLRequest(url: url))
    }

    @objc override func closeButtonTapped() {
        loadPage()
    }
}
