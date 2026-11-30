package com.smjcco.wxpusher.push.xiaomi

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import com.smjcco.wxpusher.base.common.ApplicationUtils
import com.smjcco.wxpusher.base.common.WxpLogUtils
import com.smjcco.wxpusher.base.common.WxpSaveService
import com.smjcco.wxpusher.base.common.WxpToastUtils
import com.smjcco.wxpusher.bean.DevicePlatform
import com.smjcco.wxpusher.config.ConfigManager
import com.smjcco.wxpusher.dialog.DialogManager
import com.smjcco.wxpusher.push.PushChannelCoordinator
import com.smjcco.wxpusher.push.VendorGuideSource
import com.smjcco.wxpusher.push.VendorSubscribeGuide
import com.smjcco.wxpusher.push.VendorSubscribeReason
import com.smjcco.wxpusher.push.VendorSubscribeState
import com.smjcco.wxpusher.utils.PermissionUtils
import com.smjcco.wxpusher.utils.ThreadUtils
import com.smjcco.wxpusher.utils.WxpJumpPageUtils
import com.xiaomi.mipush.sdk.MiPushClient

/**
 * 小米资讯订阅通道「订阅的通知提醒」（158071）的授权管理。
 *
 * 默认切换日后使用新订阅通道，上报 UNSUPPORTED 的设备继续使用个人订阅通道 135072。
 * 新订阅通道需要用户授权后才会展示通知。通用流程见 [VendorSubscribeGuide]，
 * 方案见 monorepo docs/xiaomi-push-subscribe-template-design.md。
 */
object XiaomiSubscribeManager : VendorSubscribeGuide() {
    private const val SUBSCRIBE_CHANNEL_ID = "158071"
    private const val LEGACY_CHANNEL_ID = "135072"

    /** 本机曾经授权成功过，用来区分「关掉了」和「从没开过」，卸载后自然清空。 */
    private const val KEY_EVER_GRANTED = "XiaomiSubscribe_EverGranted"


    // 系统弹窗返回码，见 SubscribeRemindManager
    private const val CODE_NOT_SUPPORT = -100
    private const val CODE_DEVICE_IDLE = -300
    private const val CODE_FREQUENCY_CONTROL = -500
    private const val CODE_NO_NOTIFICATION_PERMISSION = -800
    private const val CODE_NOT_SUPPORT_SYSTEM = -10001
    //获取 channel 信息失败，真机上拒绝授权、被频控之后会返回这个，重装也不会恢复
    private const val CODE_GET_CHANNEL_FAILED = -10003

    private var supportCache: Boolean? = null
    private var requesting = false

    override val platform = DevicePlatform.Android_XIAOMI
    override val vendorName = "xiaomi"
    override val settingTitle = "小米订阅通知授权"

    /** 升级后是否已经自动提醒过一次。 */
    override val autoPromptedKey = "XiaomiSubscribe_AutoPrompted"
    override val defaultLegacyCutoff = "2026-12-31T00:00:00+08:00"

    override fun isGuideEnabled(): Boolean = ConfigManager.getCurrentConfig().xiaomiSubscribe

    override fun legacyCutoffConfig(): String = ConfigManager.getCurrentConfig().xiaomiLegacyCutoff

    /** 本地通知类别 id，跟 MiPush SDK 创建的格式一致。 */
    private fun notificationChannelId(channelId: String): String =
        "mipush|${ApplicationUtils.getApplication().packageName}|$channelId"

    /**
     * 读取当前设备的授权状态。只在当前厂商是小米时有意义，其他厂商调用方不应该上报。
     */
    override fun currentState(): VendorSubscribeState {
        if (!isSupported()) {
            return VendorSubscribeState.UNSUPPORTED
        }
        val importance = subscribeChannelImportance()
        if (importance != null && importance != NotificationManager.IMPORTANCE_NONE) {
            WxpSaveService.set(KEY_EVER_GRANTED, true)
            return VendorSubscribeState.GRANTED
        }
        // 拒绝弹窗时系统可能也会建一个关着的通道，只有本机授权过才算「关掉了」
        return if (importance != null && WxpSaveService.get(KEY_EVER_GRANTED, false)) {
            VendorSubscribeState.DISABLED
        } else {
            VendorSubscribeState.DENIED
        }
    }

    /** 本地通知类别的 importance，通道不存在时返回空。 */
    override fun subscribeChannelImportance(): Int? {
        val manager = ApplicationUtils.getApplication()
            .getSystemService(NotificationManager::class.java) ?: return null
        return manager.getNotificationChannel(notificationChannelId(SUBSCRIBE_CHANNEL_ID))?.importance
    }

    override fun vendorEnvInfo(): String {
        val os = systemProperty("ro.mi.os.version.name") ?: systemProperty("ro.miui.ui.version.name")
        return "supported=${isSupported()} os=$os xmsf=${packageVersion("com.xiaomi.xmsf")}"
    }

    /** 系统是否支持订阅功能；读的是 xmsf 的 meta-data，进程内缓存。 */
    private fun isSupported(): Boolean {
        supportCache?.let { return it }
        val supported = runCatching {
            MiPushClient.checkSubscribeChannelSupport(ApplicationUtils.getApplication())
        }.getOrDefault(false)
        supportCache = supported
        return supported
    }

    /**
     * 铃声和通知设置始终指向不支持订阅功能的设备所用的旧类别。
     * 已授权或手动关闭过的设备指向新类别，未授权设备按切换时间选择。
     */
    fun getActiveNotificationChannelId(): String =
        notificationChannelId(activeNotificationCategoryId(currentState(), isLegacyCutoffPassed()))

    internal fun activeNotificationCategoryId(state: VendorSubscribeState, cutoffReached: Boolean): String =
        when (state) {
            VendorSubscribeState.UNSUPPORTED -> LEGACY_CHANNEL_ID
            VendorSubscribeState.GRANTED, VendorSubscribeState.DISABLED -> SUBSCRIBE_CHANNEL_ID
            VendorSubscribeState.DENIED -> if (cutoffReached) {
                SUBSCRIBE_CHANNEL_ID
            } else {
                LEGACY_CHANNEL_ID
            }
        }

    /** 当前通道对应的系统设置里的名字。 */
    fun getActiveNotificationChannelName(): String {
        return if (getActiveNotificationChannelId().endsWith(SUBSCRIBE_CHANNEL_ID)) {
            "订阅的通知提醒"
        } else {
            "订阅消息"
        }
    }

    override fun getBannerText(): String {
        return when {
            currentState() == VendorSubscribeState.DISABLED -> "小米订阅通知已关闭，收不到推送，点击开启"
            isLegacyCutoffPassed() -> "小米订阅通知未开启，收不到推送，点击开启"
            else -> "小米推送规则调整，请开启订阅通知，否则 12 月 31 日后收不到推送"
        }
    }

    /**
     * 先弹我们自己的说明，再拉起系统授权弹窗或者跳系统设置。
     *
     * - 本地还没有订阅通道：系统弹窗里的开关默认是关的，要先提醒用户「先打开开关再点允许」；
     * - 本地有通道但被关掉了：再调授权接口不会弹窗，只能去系统设置里打开。
     */
    override fun showGuide(activity: Activity, source: VendorGuideSource) {
        if (requesting || activity.isFinishing || activity.isDestroyed) {
            log("guide_skip", "source=${source.name} requesting=$requesting")
            return
        }
        val channelExists = subscribeChannelImportance() != null
        val message = if (channelExists) {
            "小米系统调整了推送规则，订阅类消息需要开启【订阅的通知提醒】才能收到，WxPusher 已第一时间完成适配。\n\n" +
                "检测到你关闭了【订阅的通知提醒】。\n\n开启方法：在接下来的设置页里，打开【允许通知】开关。\n\n" +
                "如果不开启，你会收不到消息推送，拒绝后想要再开启非常麻烦！"
        } else {
            "小米系统调整了推送规则，订阅类消息需要单独授权才能收到，WxPusher 已第一时间完成适配。\n\n" +
                "开启方法：在接下来的系统弹窗里，先打开【订阅的通知提醒】开关，再点击【允许】。\n\n" +
                "如果拒绝，你会收不到消息推送，拒绝后想要再开启非常麻烦！"
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle("开启小米订阅通知")
            .setMessage(message)
            .setPositiveButton("去开启") { dialog, _ ->
                dialog.dismiss()
                recordGuideClick("confirm")
                if (channelExists) {
                    openChannelSettings(activity)
                } else {
                    requestAuthorization(activity)
                }
            }
            .setNegativeButton("暂不") { dialog, _ ->
                dialog.dismiss()
                recordGuideClick("dismiss")
            }
            .setOnCancelListener { recordGuideClick("cancel") }
        if (isLegacyCutoffPassed()) {
            builder.setNeutralButton("切换推送通道") { dialog, _ ->
                dialog.dismiss()
                recordGuideClick("switch")
                WxpJumpPageUtils.jumpToPushChannelSetting(activity)
            }
        }
        val dialog = builder.create()
        // DialogManager 会排队，真正显示出来才算一次
        dialog.setOnShowListener { recordGuideShown(source, channelExists) }
        DialogManager.show(activity, dialog)
    }

    /** 调系统授权弹窗。频控（30 秒 1 次、单通道每月 2 次）由系统执行，超限回调 -500。 */
    private fun requestAuthorization(activity: Activity) {
        requesting = true
        recordRequestStart("channel=$SUBSCRIBE_CHANNEL_ID")
        runCatching {
            MiPushClient.requestSubscribeChannel(activity, arrayListOf(SUBSCRIBE_CHANNEL_ID)) { code, bundle ->
                ThreadUtils.runOnMainThread {
                    requesting = false
                    onAuthorizationResult(activity, code, bundle?.get("open_channel_result")?.toString())
                }
            }
        }.onFailure {
            requesting = false
            recordRequestError(it)
        }
    }

    private fun onAuthorizationResult(activity: Activity, code: Int, openChannelResult: String?) {
        if (code == CODE_NOT_SUPPORT || code == CODE_NOT_SUPPORT_SYSTEM) {
            supportCache = false
        }
        recordRequestResult(code.toString(), reasonOf(code), "result=$openChannelResult")
        // 以本地通道的实际开关为准，回调只是重新检测的时机
        PushChannelCoordinator.onVendorStateChanged()
        val state = currentState()
        if (state == VendorSubscribeState.GRANTED) {
            WxpToastUtils.showToast("已开启。之前设置的提醒铃声需要在「推送通道设置」里重新设置")
            return
        }
        if (activity.isFinishing || activity.isDestroyed) {
            return
        }
        when (code) {
            // 不在前台，等下次回到前台再提醒
            CODE_DEVICE_IDLE -> return
            CODE_NO_NOTIFICATION_PERMISSION -> {
                WxpToastUtils.showToast("请先打开应用的通知权限")
                PermissionUtils.gotoNotificationSettingPage()
                return
            }
        }
        if (subscribeChannelImportance() != null) {
            openChannelSettings(activity)
            return
        }
        // 没有通道，系统设置里没有可以打开的开关
        val message = when (code) {
            CODE_FREQUENCY_CONTROL ->
                "这是小米系统的限制：授权弹窗 30 秒内最多弹出 1 次，每月最多 2 次，这次授权被小米系统拦。\n\n" +
                    "可以稍后或下个月再试，也可以切换到 WebSocket 推送。"
            CODE_GET_CHANNEL_FAILED ->
                "这是小米系统的原因：获取订阅信息失败，这次没能弹出授权弹窗，可能是你之前拒绝过授权导致的。\n\n" +
                    "你可以清理【小米服务框架】的数据并且卸载再重新安装【WxPusher】后重新尝试，也可以切换到 WebSocket 推送。"
            else ->
                "你没有允许小米的订阅通知，可能会收不到消息推送。\n\n" +
                    "你可以清理【小米服务框架】的数据并且卸载再重新安装【WxPusher】后重新尝试，也可以切换到 WebSocket 推送。"
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("未开启小米订阅通知")
            .setMessage(message)
            .setPositiveButton("切换推送通道") { d, _ ->
                d.dismiss()
                WxpJumpPageUtils.jumpToPushChannelSetting(activity)
            }
            .setNegativeButton("知道了") { d, _ -> d.dismiss() }
            .create()
        DialogManager.show(activity, dialog)
    }

    /**
     * 授权回调对应的未授权原因。小米没有单独的「用户拒绝」回调码：
     * 没有报错（码不是负数）但通道还是没开，就当作用户在系统弹窗里拒绝了。
     */
    private fun reasonOf(code: Int): VendorSubscribeReason = when {
        currentState() == VendorSubscribeState.GRANTED -> VendorSubscribeReason.NONE
        code == CODE_FREQUENCY_CONTROL -> VendorSubscribeReason.VENDOR_LIMITED
        code == CODE_GET_CHANNEL_FAILED -> VendorSubscribeReason.CHANNEL_FAILED
        code == CODE_DEVICE_IDLE -> VendorSubscribeReason.NOT_FOREGROUND
        code == CODE_NO_NOTIFICATION_PERMISSION -> VendorSubscribeReason.NOTIFY_OFF
        code < 0 -> VendorSubscribeReason.ERROR
        else -> VendorSubscribeReason.SYSTEM_REJECTED
    }

    override fun openChannelSettings(activity: Activity) {
        val channelId = notificationChannelId(SUBSCRIBE_CHANNEL_ID)
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        runCatching { activity.startActivity(intent) }.onSuccess {
            recordSettingsOpened(channelId, true)
        }.onFailure {
            WxpLogUtils.w(VendorSubscribeGuide.LOG_TAG, "event=settings_open_failed vendor=$vendorName channelId=$channelId", throwable = it)
            PermissionUtils.gotoNotificationSettingPage()
            recordSettingsOpened(null, true)
        }
    }
}
