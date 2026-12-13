package com.smjcco.wxpusher.page.main.fragment

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.smjcco.wxpusher.BuildConfig
import com.smjcco.wxpusher.R
import com.smjcco.wxpusher.WxpConfig
import com.smjcco.wxpusher.base.WxpBaseFragment
import com.smjcco.wxpusher.base.biz.WxpAppDataService
import com.smjcco.wxpusher.base.common.WxpBaseInfoService
import com.smjcco.wxpusher.base.common.WxpDialogParams
import com.smjcco.wxpusher.base.common.WxpDialogUtils
import com.smjcco.wxpusher.base.common.WxpToastUtils
import com.smjcco.wxpusher.biz.version.WxpVersionCheckManager
import com.smjcco.wxpusher.common.WxpConstants
import com.smjcco.wxpusher.push.PushChannelCoordinator
import com.smjcco.wxpusher.utils.PermissionUtils
import com.smjcco.wxpusher.utils.WxpJumpPageUtils

/**
 * 个人中心Fragment
 * 对应iOS中的WxpProfileViewController
 */
class ProfileFragment : WxpBaseFragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: ProfileAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_profile, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupUI(view)
        setupData()
    }

    override fun onResume() {
        super.onResume()
        // 从通道设置页返回后刷新当前设备实际使用的通道名称。
        if (::adapter.isInitialized) {
            setupData()
        }
    }

    private fun setupUI(view: View) {
        recyclerView = view.findViewById(R.id.recycler_view)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())

        adapter = ProfileAdapter { item ->
            item.action?.invoke()
        }
        recyclerView.adapter = adapter
    }

    private fun setupData() {
        val sectionData = mutableListOf<ProfileSection>()
        val loginInfo = WxpAppDataService.getLoginInfo()
        val uid = loginInfo?.uid ?: ""

        if (!BuildConfig.online) {
            sectionData.add(
                ProfileSection(
                    title = "测试菜单",
                    items = listOf(
                        ProfileItem(
                            title = "切换环境",
                            subtitle = WxpConfig.baseUrl,
                            hasArrow = true
                        ) {
                            WxpJumpPageUtils.jumpToTestPanel(requireActivity())
                        },
                        ProfileItem(
                            title = "测试页面",
                            subtitle = "打开app-fe测试页面",
                            hasArrow = true
                        ) {
                            WxpJumpPageUtils.jumpToWebUrl(
                                "${WxpConfig.appFeUrl}/app/#/app-upgrade",
                                activity
                            )
                        }
                    )
                ))
        }

        // 设备和账号
        sectionData.add(
            ProfileSection(
                title = "设备和账号",
                items = listOf(
                    ProfileItem(
                        title = "UID",
                        subtitle = if (uid.isEmpty()) "未登录" else uid,
                        hasArrow = true
                    ) {
                        copyToClipboard(uid, "UID复制成功")
                    },
                    ProfileItem(
                        title = "SPT",
                        subtitle = "查看和管理",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/spt",
                            activity
                        )
                    },
                    ProfileItem(
                        title = "账号信息",
                        subtitle = "管理账号",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToAccountDetail(requireActivity())
                    },
                    ProfileItem(
                        title = "开发者管理后台",
                        subtitle = "发送消息",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/manage",
                            activity
                        )
                    },
                    ProfileItem(
                        title = "推送渠道",
                        subtitle = "管理消息接收渠道",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/push-channel",
                            activity
                        )
                    }
                )
            ))


        // 消息管理
        sectionData.add(
            ProfileSection(
                title = "消息管理",
                items = listOf(
                    ProfileItem(
                        title = "我的订阅",
                        subtitle = "订阅的消息内容",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/subscribe-list",
                            activity
                        )
                    },
                    ProfileItem(
                        title = "添加订阅",
                        subtitle = "扫描添加订阅",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToScan(requireActivity())
                    },
                    ProfileItem(
                        title = "代理赚钱",
                        subtitle = "推广消息产品赚佣金",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/agent-overview",
                            activity
                        )
                    },
                    ProfileItem(
                        title = "消息开关",
                        subtitle = "总开关，控制是否接收消息",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/user-enable",
                            activity
                        )
                    },
                    ProfileItem(
                        title = "发送测试消息",
                        subtitle = "体验发送消息全流程",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/send-test-guide",
                            activity
                        )
                    }
                )
            ))
        // 通知提醒
        sectionData.add(
            ProfileSection(
                title = "通知提醒",
                items = listOf(
                    // 该入口只管理当前设备，不影响同一账号下的其他设备。
                    ProfileItem(
                        title = "推送通道和铃声",
                        subtitle = PushChannelCoordinator.getCurrentChannelName(),
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToPushChannelSetting(requireActivity())
                    },
                    ProfileItem(
                        title = "通知设置",
                        subtitle = "检查通知权限",
                        hasArrow = true
                    ) {
                        checkNotificationPermission()
                    },
                    ProfileItem(
                        title = "推送检查",
                        subtitle = "收不到消息的异常排查",
                        hasArrow = true
                    ) {
                        openPushCheckUrl()
                    }
                )
            ))

        // 通用
        sectionData.add(
            ProfileSection(
                title = "通用",
                items = listOf(
                    ProfileItem(
                        title = "底部标签设置",
                        subtitle = "自定义底部导航标签的显示",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/tab-setting",
                            activity
                        )
                    },
                    ProfileItem(
                        title = "通知点击设置",
                        subtitle = "点击通知时直接打开原文链接",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/notify-click-setting",
                            activity
                        )
                    },
                    ProfileItem(
                        title = "反馈建议",
                        subtitle = "欢迎你指导我们进步",
                        hasArrow = true
                    ) {
                        openFeedbackUrl()
                    },
                    ProfileItem(
                        title = "软件更新",
                        subtitle = WxpBaseInfoService.getAppVersionName(),
                        hasArrow = true
                    ) {
                        checkForUpdate()
                    },
                    ProfileItem(
                        title = "联系我们",
                        subtitle = "咨询和反馈问题",
                        hasArrow = true
                    ) {
                        WxpJumpPageUtils.jumpToWebUrl(
                            "${WxpConfig.appFeUrl}/app/#/contact",
                            activity
                        )
                    }
                )
            ))

        adapter.setData(sectionData, buildFooter())
        adapter.notifyDataSetChanged()
    }

    /** 页面底部的协议与备案号小字，跟随列表一起滚动 */
    private fun buildFooter(): ProfileFooter {
        return ProfileFooter(
            agreementText = "《用户和隐私协议》",
            recordText = "蜀ICP备14025423号-2A",
            onAgreementClick = { openUserAgreementUrl() },
            onRecordClick = { openRecordUrl() }
        )
    }

    private fun copyToClipboard(text: String, successMessage: String) {
        val clipboard =
            requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("WxPusher", text)
        clipboard.setPrimaryClip(clip)
        WxpToastUtils.showToast(successMessage)
    }

    private fun checkNotificationPermission() {
        val hasPermission = PermissionUtils.hasNotificationPermission(requireActivity())
        if (hasPermission) {
            WxpToastUtils.showToast("你已经打开通知权限")
            val params = WxpDialogParams(
                title = "提醒方式设置",
                message = "当前已经打开通知权限，你还可以设置锁屏显示、通知中心显示、横幅显示等，还可以设置通知的铃声。是否前往设置？",
                leftText = "取消",
                rightText = "去设置",
                rightBlock = {
                    PermissionUtils.gotoNotificationSettingPage()
                }
            )
            WxpDialogUtils.showDialog(params)
        } else {
            val params = WxpDialogParams(
                title = "异常提醒",
                message = "WxPusher必须要推送权限才能正常工作，请在【设置-WxPusher消息推送平台-通知】打开相关开关",
                leftText = "取消",
                rightText = "去设置",
                rightBlock = {
                    PermissionUtils.gotoNotificationSettingPage()
                }
            )
            WxpDialogUtils.showDialog(params)
        }
    }

    private fun openPushCheckUrl() {
        val url = "https://wxpusher.zjiecode.com/docs/open-app-note/index.html?brand=Android"
        WxpJumpPageUtils.jumpToWebUrl(url, requireActivity())
    }

    private fun openFeedbackUrl() {
        val url = "https://wj.qq.com/s2/22198188/cc95/"
        WxpJumpPageUtils.jumpToWebUrl(url, requireActivity())
    }

    private fun checkForUpdate() {
        WxpVersionCheckManager.onAppForeground(force = true)
    }

    private fun openUserAgreementUrl() {
        WxpJumpPageUtils.jumpToWebUrl(WxpConstants.PrivacyUrl, requireActivity())
    }

    private fun openRecordUrl() {
        val url = "https://beian.miit.gov.cn/"
        WxpJumpPageUtils.jumpToWebUrl(url, requireActivity())
    }

    // 数据模型类
    data class ProfileSection(
        val title: String,
        val items: List<ProfileItem>
    )

    data class ProfileItem(
        val title: String,
        val subtitle: String,
        val hasArrow: Boolean = false,
        val isEnabled: Boolean = true,
        val action: (() -> Unit)? = null
    )

    data class ProfileFooter(
        val agreementText: String,
        val recordText: String,
        val onAgreementClick: () -> Unit,
        val onRecordClick: () -> Unit
    )

    // RecyclerView适配器
    private class ProfileAdapter(
        private val onItemClick: (ProfileItem) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        companion object {
            private const val TYPE_HEADER = 0
            private const val TYPE_ITEM = 1
            private const val TYPE_FOOTER = 2
        }

        private val items = mutableListOf<Any>()


        fun setData(sections: List<ProfileSection>, footer: ProfileFooter? = null) {
            items.clear()
            sections.forEach { section ->
                items.add(section.title) // 添加section header
                items.addAll(section.items) // 添加section items
            }
            footer?.let { items.add(it) } // 底部协议和备案号
        }

        override fun getItemViewType(position: Int): Int {
            return when (items[position]) {
                is String -> TYPE_HEADER
                is ProfileFooter -> TYPE_FOOTER
                is ProfileItem -> TYPE_ITEM
                else -> TYPE_ITEM
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return when (viewType) {
                TYPE_HEADER -> {
                    val view = inflater.inflate(R.layout.item_profile_section_header, parent, false)
                    SectionHeaderViewHolder(view)
                }

                TYPE_FOOTER -> {
                    val view = inflater.inflate(R.layout.item_profile_footer, parent, false)
                    FooterViewHolder(view)
                }

                else -> {
                    val view = inflater.inflate(R.layout.item_profile, parent, false)
                    ItemViewHolder(view)
                }
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder) {
                is SectionHeaderViewHolder -> {
                    val title = items[position] as String
                    holder.bind(title)
                }

                is ItemViewHolder -> {
                    val item = items[position] as ProfileItem
                    // 检查是否是section中的最后一个item
                    val isLastInSection = isLastItemInSection(position)
                    holder.bind(item, onItemClick, isLastInSection)
                }

                is FooterViewHolder -> {
                    holder.bind(items[position] as ProfileFooter)
                }
            }
        }

        private fun isLastItemInSection(position: Int): Boolean {
            // 如果是最后一个item，肯定是section的最后一个
            if (position == items.size - 1) return true

            // 如果下一个item不是普通item（section header 或底部小字），说明当前item是section的最后一个
            if (position + 1 < items.size && items[position + 1] !is ProfileItem) return true

            return false
        }

        override fun getItemCount(): Int = items.size

        // Section Header ViewHolder
        private class SectionHeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val titleTextView: TextView = itemView.findViewById(R.id.tv_section_title)

            fun bind(title: String) {
                titleTextView.text = title
            }
        }

        // Footer ViewHolder：底部协议和备案号
        private class FooterViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val agreementTextView: TextView = itemView.findViewById(R.id.tv_footer_agreement)
            private val recordTextView: TextView = itemView.findViewById(R.id.tv_footer_record)

            fun bind(footer: ProfileFooter) {
                agreementTextView.text = footer.agreementText
                agreementTextView.setOnClickListener { footer.onAgreementClick() }
                recordTextView.text = footer.recordText
                recordTextView.setOnClickListener { footer.onRecordClick() }
            }
        }

        // Item ViewHolder
        private class ItemViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val titleTextView: TextView = itemView.findViewById(R.id.tv_title)
            private val subtitleTextView: TextView = itemView.findViewById(R.id.tv_subtitle)
            private val arrowImageView: ImageView = itemView.findViewById(R.id.iv_arrow)
            private val dividerView: View = itemView.findViewById(R.id.divider)

            fun bind(
                item: ProfileItem,
                onItemClick: (ProfileItem) -> Unit,
                isLastInSection: Boolean = false
            ) {
                titleTextView.text = item.title
                subtitleTextView.text = item.subtitle
                arrowImageView.visibility = if (item.hasArrow) View.VISIBLE else View.GONE

                // 控制分割线显示：如果是section中的最后一个item，隐藏分割线
                dividerView.visibility = if (isLastInSection) View.GONE else View.VISIBLE

                itemView.isEnabled = item.isEnabled
                itemView.alpha = if (item.isEnabled) 1.0f else 0.5f

                if (item.isEnabled) {
                    itemView.setOnClickListener {
                        onItemClick(item)
                    }
                } else {
                    itemView.setOnClickListener(null)
                    itemView.isClickable = false
                }
            }
        }
    }
}
