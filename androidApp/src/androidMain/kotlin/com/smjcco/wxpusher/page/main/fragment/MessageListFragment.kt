package com.smjcco.wxpusher.page.main.fragment

import android.R.*
import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import com.smjcco.wxpusher.biz.subscribe.WxpCodeWordMatch
import com.smjcco.wxpusher.biz.subscribe.WxpSubscribeLinkManager
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TextView.OnEditorActionListener
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.smjcco.wxpusher.base.common.WxpToastUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.smjcco.wxpusher.custom.BouncyTouchHelper
import com.smjcco.wxpusher.custom.CompanionPrefs
import com.smjcco.wxpusher.custom.CompanionArtwork
import com.scwang.smart.refresh.footer.ClassicsFooter
import com.scwang.smart.refresh.header.ClassicsHeader
import com.scwang.smart.refresh.layout.SmartRefreshLayout
import com.scwang.smart.refresh.layout.api.RefreshLayout
import com.scwang.smart.refresh.layout.listener.OnRefreshListener
import com.smjcco.wxpusher.R
import com.smjcco.wxpusher.WxpConfig
import com.smjcco.wxpusher.app.IAppForegroundListener
import com.smjcco.wxpusher.app.WxpAppForegroundObserver
import com.smjcco.wxpusher.base.WxpBaseMvpFragment
import com.smjcco.wxpusher.base.common.WxpDateTimeUtils
import com.smjcco.wxpusher.base.common.WxpDialogParams
import com.smjcco.wxpusher.base.common.WxpDialogUtils
import com.smjcco.wxpusher.bean.DevicePlatform
import com.smjcco.wxpusher.dialog.ActionSheetDialogFragment
import com.smjcco.wxpusher.dialog.ActionSheetItem
import com.smjcco.wxpusher.page.main.WxpMainActivity
import com.smjcco.wxpusher.page.messagelist.IWxpMessageListPresenter
import com.smjcco.wxpusher.page.messagelist.IWxpMessageListView
import com.smjcco.wxpusher.page.messagelist.WxpCheckAppMsgReasonResp
import com.smjcco.wxpusher.page.messagelist.WxpListBannerResp
import com.smjcco.wxpusher.page.messagelist.WxpMessageListMessage
import com.smjcco.wxpusher.page.messagelist.WxpMessageListPresenter
import com.smjcco.wxpusher.page.messagelist.WxpMessageListReq
import com.smjcco.wxpusher.page.web.WxpWebViewActivity
import com.smjcco.wxpusher.push.IMessageArrivalListener
import com.smjcco.wxpusher.push.IPushTokenChangedListener
import com.smjcco.wxpusher.push.PushChannel
import com.smjcco.wxpusher.push.PushManager
import com.smjcco.wxpusher.push.PushPlatformState
import com.smjcco.wxpusher.push.VendorGuideSource
import com.smjcco.wxpusher.push.VendorSubscribeGuide
import com.smjcco.wxpusher.push.WxpMessageArrivalNotifier
import com.smjcco.wxpusher.utils.DeviceUtils
import com.smjcco.wxpusher.utils.PermissionUtils
import com.smjcco.wxpusher.utils.WxpJumpPageUtils

/**
 * 消息列表Fragment
 * 对应iOS中的MessageListViewController
 */
class MessageListFragment : WxpBaseMvpFragment<IWxpMessageListPresenter>(), IWxpMessageListView,
    ITabMenuProvider, IPushTokenChangedListener, IMessageArrivalListener, IAppForegroundListener {

    private lateinit var refreshLayout: SmartRefreshLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyIllustration: ImageView
    private lateinit var emptyText: TextView
    private lateinit var emptyActionButton: MaterialButton
    private lateinit var emptyCodeWordEntry: View
    private lateinit var adapter: MessageListAdapter
    private lateinit var searchEditText: EditText
    private lateinit var searchCancelBtn: TextView
    private lateinit var searchBarContainer: LinearLayout
    private lateinit var codeWordMatchRow: View
    private var codeWordMatch: WxpCodeWordMatch? = null

    private var messageList = mutableListOf<WxpMessageListMessage>()
    //上一次渲染时的数据副本，用于 DiffUtil 比较。presenter 会原地修改 read 字段，所以必须存副本
    private var renderedSnapshot: List<WxpMessageListMessage> = emptyList()
    private var openAppFirstRefresh = true

    //列表页不可见时收到了厂商到达信号，等回到列表页时再拉取，避免后台发请求
    private var pendingSignal = false


    private lateinit var refreshHeader: ClassicsHeader

    private lateinit var batteryBanner: View
    private lateinit var bannerBtn: MaterialButton
    private lateinit var bannerCloseImg: AppCompatImageView

    private lateinit var notePermissionBanner: View
    private lateinit var notePermissionTv: TextView
    private lateinit var notePermissionBtn: MaterialButton
    private lateinit var notePermissionCloseImg: AppCompatImageView


    private lateinit var listNoteBanner: View
    private lateinit var listNoteBannerTv: TextView
    private lateinit var listNoteBannerMore: View

    // 批量操作相关
    private lateinit var batchActionBar: View
    private lateinit var batchActionMarkRead: View
    private lateinit var batchActionMarkUnread: View
    private lateinit var batchActionDelete: View

    // 多选顶部栏
    private lateinit var batchTopBar: View
    private lateinit var batchTopBarClose: View
    private lateinit var batchTopBarTitle: TextView
    private lateinit var batchTopBarSelectAll: TextView

    private var selectionMode: Boolean = false
    private val selectedIds: MutableSet<Long> = mutableSetOf()

    companion object {
        private const val MAX_BATCH_SELECT = 200
    }


    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_message_list, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initViews(view)
        CompanionArtwork.observe(viewLifecycleOwner, requireContext()) {
            CompanionArtwork.display(emptyIllustration, it?.empty, R.drawable.ic_tab_companion)
        }
        setupRefreshLayout()
        setupRecyclerView()
        presenter.init()
        //打开就刷新一次
        refreshLayout.autoRefresh()
        refreshBanner()
        refreshNotePermissionBanner()
        //监听pushToken变化，刷新banner
        PushManager.addPushTokenChangedListener(this)
        //监听推送到达和回到前台，把新消息合并进列表
        WxpMessageArrivalNotifier.addListener(this)
        WxpAppForegroundObserver.addListener(this)
    }

    override fun onPushToken(platform: DevicePlatform, pushToken: String) {
        if (platform == DevicePlatform.Android) {
            refreshBanner()
        }
    }

    override fun onMessageArrived(message: WxpMessageListMessage) {
        //纯内存插入，不发请求，在后台也直接插入，回到前台就能看到
        presenter.onPushMessageArrived(message)
    }

    override fun onMessageSignal(source: String) {
        if (isResumed) {
            presenter.onPushSignal()
        } else {
            //列表页不可见（在其他tab、二级页或后台），先记下来，回到列表页时再拉
            pendingSignal = true
        }
    }

    override fun onAppForeground() {
        //回前台的拉取已经包含了期间到达的消息，不用再因为信号多拉一次
        pendingSignal = false
        presenter.onAppForeground()
    }

    override fun onResume() {
        super.onResume()
        refreshBanner()
        refreshNotePermissionBanner()
        presenter.fetchListBanner()
        presenter.recheckCodeWordMatch()
        if (pendingSignal) {
            pendingSignal = false
            presenter.onPushSignal()
        }
    }

    override fun onDestroyView() {
        //ViewPager2 可能只回收 view，不能等到 onDestroy 才取消监听
        WxpMessageArrivalNotifier.removeListener(this)
        WxpAppForegroundObserver.removeListener(this)
        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        PushManager.removePushTokenChangedListener(this)
    }

    private fun initViews(view: View) {
        refreshLayout = view.findViewById(R.id.refresh_layout)
        recyclerView = view.findViewById(R.id.recycler_view)
        emptyIllustration = view.findViewById(R.id.empty_illustration)
        emptyText = view.findViewById(R.id.empty_text)
        emptyActionButton = view.findViewById(R.id.empty_action_button)
        BouncyTouchHelper.attach(emptyActionButton, 0.95f)
        emptyActionButton.setOnClickListener {
            // 打开「去体验发送消息」引导页
            WxpJumpPageUtils.jumpToWebUrl("${WxpConfig.appFeUrl}/app/#/send-test-guide", activity)
        }
        emptyCodeWordEntry = view.findViewById(R.id.empty_code_word_entry)
        emptyCodeWordEntry.setOnClickListener {
            WxpJumpPageUtils.jumpToWebUrl(WxpSubscribeLinkManager.codeWordPageUrl(), activity)
        }
        searchEditText = view.findViewById(R.id.search_edit_text)
        searchCancelBtn = view.findViewById(R.id.search_cancel_btn)
        searchBarContainer = view.findViewById(R.id.search_bar_container)
        codeWordMatchRow = view.findViewById(R.id.code_word_match_row)
        codeWordMatchRow.setOnClickListener {
            codeWordMatch?.let {
                WxpJumpPageUtils.jumpToWebUrl(WxpSubscribeLinkManager.pageUrlForCodeWordMatch(it), activity)
            }
        }
        //banner
        batteryBanner = view.findViewById(R.id.battery_banner)
        bannerBtn = view.findViewById(R.id.main_banner_btn)
        bannerCloseImg = view.findViewById(R.id.main_banner_close)

        notePermissionBanner = view.findViewById(R.id.note_permission_banner)
        notePermissionTv = view.findViewById(R.id.note_permission_banner_text)
        notePermissionBtn = view.findViewById(R.id.note_permission_banner_btn)
        notePermissionCloseImg = view.findViewById(R.id.note_permission_banner_close)

        listNoteBanner = view.findViewById(R.id.list_banner)
        listNoteBannerTv = view.findViewById(R.id.list_banner_text)
        listNoteBannerMore = view.findViewById(R.id.list_banner_more)

        batchActionBar = view.findViewById(R.id.batch_action_bar)
        batchActionMarkRead = view.findViewById(R.id.batch_action_mark_read)
        batchActionMarkUnread = view.findViewById(R.id.batch_action_mark_unread)
        batchActionDelete = view.findViewById(R.id.batch_action_delete)
        batchActionMarkRead.setOnClickListener { onBatchMarkReadClicked(true) }
        batchActionMarkUnread.setOnClickListener { onBatchMarkReadClicked(false) }
        batchActionDelete.setOnClickListener { onBatchDeleteClicked() }

        batchTopBar = view.findViewById(R.id.batch_top_bar)
        batchTopBarClose = view.findViewById(R.id.batch_top_bar_close)
        batchTopBarTitle = view.findViewById(R.id.batch_top_bar_title)
        batchTopBarSelectAll = view.findViewById(R.id.batch_top_bar_select_all)
        batchTopBarClose.setOnClickListener { exitSelectionMode() }
        batchTopBarSelectAll.setOnClickListener { toggleSelectAll() }
        // 输入框获取焦点时显示取消按钮
        searchEditText.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                searchCancelBtn.visibility = View.VISIBLE
            }
        }
        // 点击取消按钮
        searchCancelBtn.setOnClickListener {
            searchEditText.clearFocus()
            searchEditText.setText("")
            searchCancelBtn.visibility = View.GONE
            // 隐藏键盘
            val imm = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(searchEditText.windowToken, 0)
            presenter.searchIfChanged("")
        }
        // 输入框点击键盘搜索
        searchEditText.setOnEditorActionListener(OnEditorActionListener { v, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val key = searchEditText.text.toString()
                presenter.searchIfChanged(key)
                // 隐藏键盘
                val imm =
                    context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(searchEditText.windowToken, 0)
                searchEditText.clearFocus()
                return@OnEditorActionListener true
            }
            false
        })
    }


    /**
     * 初始化banner的显示
     */
    private fun refreshBanner() {
        //如果是非厂商通道，并且没有忽略电池优化，就提醒用户关闭电池优化
        if (PushPlatformState.getEffectivePushChannel() == PushChannel.WEBSOCKET) {
            if (!DeviceUtils.isIgnoringBatteryOptimizations()) {
                batteryBanner.visibility = View.VISIBLE
                bannerBtn.setOnClickListener {
                    WxpJumpPageUtils.jumpToSystemIgnoreBatteryOptimizationSettings(
                        activity
                    )
                }
                bannerCloseImg.setOnClickListener {
                    batteryBanner.visibility = View.GONE
                }
            } else {
                batteryBanner.visibility = View.GONE
            }
        } else {
            batteryBanner.visibility = View.GONE
        }
    }

    /**
     * 刷新没有权限时候的消息banner提醒
     */
    private fun refreshNotePermissionBanner() {
        val hasNotePermission = PermissionUtils.hasNotificationPermission(activity)
        val subscribeGuide = VendorSubscribeGuide.current()
        if (hasNotePermission && subscribeGuide != null && subscribeGuide.needGuide(activity)) {
            //小米、vivo 订阅通道没开，只读本地状态；从系统设置回来 onResume 会重新检查
            showVendorSubscribeBanner(subscribeGuide)
        } else if (hasNotePermission) {
            //在消息权限正确的前提下，检查是否可以接收到消息
            notePermissionBanner.visibility = View.GONE
            presenter.fetchCheckReason()
        } else {
            notePermissionBanner.setOnClickListener(null)
            notePermissionBanner.visibility = View.VISIBLE
            notePermissionTv.visibility = View.VISIBLE
            notePermissionTv.text = resources.getString(R.string.note_permission_banner_text)
            notePermissionBtn.text = "去打开"
            notePermissionBtn.visibility = View.VISIBLE
            notePermissionBtn.setOnClickListener {
                if (activity is WxpMainActivity) {
                    val mainActivity = activity as WxpMainActivity
                    mainActivity.permissionRequest()
                }
            }
            notePermissionCloseImg.setImageResource(R.drawable.ic_close)
            notePermissionCloseImg.setOnClickListener {
                notePermissionBanner.visibility = View.GONE
                //关闭banner，在坚持后端接收状态
                presenter.fetchCheckReason()
            }
        }
    }

    /** 小米、vivo 订阅通道没开，点击后申请授权，失败时引导去设置。 */
    private fun showVendorSubscribeBanner(guide: VendorSubscribeGuide) {
        val openGuide = View.OnClickListener {
            activity?.let { guide.showGuide(it, VendorGuideSource.BANNER) }
        }
        notePermissionBanner.setOnClickListener(openGuide)
        notePermissionBanner.visibility = View.VISIBLE
        notePermissionTv.visibility = View.VISIBLE
        notePermissionTv.text = guide.getBannerText()
        notePermissionBtn.text = "去开启"
        notePermissionBtn.visibility = View.VISIBLE
        notePermissionBtn.setOnClickListener(openGuide)
        notePermissionCloseImg.setImageResource(R.drawable.ic_close)
        notePermissionCloseImg.setOnClickListener {
            notePermissionBanner.visibility = View.GONE
            presenter.fetchCheckReason()
        }
    }

    private fun setupRefreshLayout() {
        // 设置下拉刷新监听器
        refreshLayout.setOnRefreshListener(object : OnRefreshListener {
            override fun onRefresh(refreshLayout: RefreshLayout) {
                val scene = if (openAppFirstRefresh) {
                    WxpMessageListReq.SceneAutoRefresh
                } else {
                    WxpMessageListReq.SceneManual
                }
                presenter.refresh(scene)
                // 刷新一次以后，就不再是打开app第一次刷新了
                openAppFirstRefresh = false
            }
        })

        // 设置刷新头
        refreshHeader = ClassicsHeader(context)
        refreshHeader.setPrimaryColorId(R.color.PageBg1)
        refreshHeader.setAccentColorId(R.color.text_fit_theme_second)
        refreshHeader.setLastUpdateText(presenter.getTipsOfLastRefreshTime())
        refreshLayout.setRefreshHeader(refreshHeader)

        // 设置刷新尾（用于加载更多）
        val refreshFooter = ClassicsFooter(context)
        refreshLayout.setRefreshFooter(refreshFooter)

        // 设置加载更多监听器
        refreshLayout.setOnLoadMoreListener { refreshLayout ->
            presenter.loadMore()
        }
    }

    private fun setupRecyclerView() {
        adapter = MessageListAdapter { message ->
            openMessage(message)
        }
        recyclerView.layoutManager = LinearLayoutManager(context)
        recyclerView.adapter = adapter
    }

    private fun openMessage(message: WxpMessageListMessage) {
        // 点击消息项，打开网页
        val urlString = message.url.trim()
        if (urlString.isNotEmpty()) {
            // 消息详情页允许展示广告（最终是否展示由后端开关控制），对照 iOS showAd=true
            WxpJumpPageUtils.jumpToWebUrl(urlString, activity, showAd = true)
            // 标记消息为已读
            message.read = true
            (activity as? WxpMainActivity)?.updateMessageUnreadBadge(messageList.count { !it.read })
            val position = messageList.indexOf(message)
            if (position >= 0) {
                adapter.notifyItemChanged(position)
            } else {
                adapter.notifyDataSetChanged()
            }
        }

    }

    override fun showMessageRefreshing(refreshing: Boolean) {
        if (!refreshing) {
            refreshLayout.finishRefresh()
            loadDataFinish()
        }
    }

    override fun showMessageMoreLoading(loading: Boolean, hasMore: Boolean) {
        if (!loading) {
            refreshLayout.finishLoadMore()
        }
        // 如果没有更多数据，禁用加载更多
        refreshLayout.setNoMoreData(!hasMore)
    }

    override fun onMessageList(data: List<WxpMessageListMessage>) {
        //更新前记录位置：在顶部时，插入新消息后滚回顶部让它露出来；往下翻了就保持不动
        val wasAtTop = !recyclerView.canScrollVertically(-1)
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager
        val firstVisibleId = layoutManager?.findFirstVisibleItemPosition()
            ?.let { messageList.getOrNull(it)?.messageId }

        val newSnapshot = data.map { it.copy() }
        val diffResult = DiffUtil.calculateDiff(MessageDiffCallback(renderedSnapshot, newSnapshot))
        messageList.clear()
        messageList.addAll(data)
        renderedSnapshot = newSnapshot
        //局部更新，不用 notifyDataSetChanged，否则插入新消息时已经往下翻的内容会整体跳动
        diffResult.dispatchUpdatesTo(adapter)

        //列表被整体替换（增量拉取发现断层）时，原来看到的位置已经不存在了，也回到顶部
        val positionGone = firstVisibleId != null && data.none { it.messageId <= firstVisibleId }
        if (!selectionMode && (wasAtTop || positionGone)) {
            recyclerView.scrollToPosition(0)
        }
        refreshHeader.setLastUpdateText(presenter.getTipsOfLastRefreshTime())
        updateEmptyState()
        (activity as? WxpMainActivity)?.updateMessageUnreadBadge(data.count { !it.read })
    }

    override fun onFeedback() {
        // 震动反馈
        DeviceUtils.vibrator()
    }

    override fun onOpenSubscribeManagerPage(url: String) {
        activity?.let {
            WxpWebViewActivity.start(it, url)
        }
    }

    override fun createPresenter(): IWxpMessageListPresenter {
        return WxpMessageListPresenter(this)
    }

    private fun loadDataFinish() {
        refreshLayout.finishRefresh()
        updateEmptyState()
    }

    /**
     * 显示/隐藏空状态
     * 推送插入、增量拉取也会更新列表，这时下拉刷新可能还在进行，不能顺带结束刷新动画
     */
    private fun updateEmptyState() {
        val emptyVisibility = if (messageList.isEmpty()) View.VISIBLE else View.GONE
        emptyIllustration.visibility = emptyVisibility
        emptyText.visibility = emptyVisibility
        emptyActionButton.visibility = emptyVisibility
        emptyCodeWordEntry.visibility = emptyVisibility
    }

    /**
     * 按 messageId 比较新旧列表
     */
    private class MessageDiffCallback(
        private val oldList: List<WxpMessageListMessage>,
        private val newList: List<WxpMessageListMessage>,
    ) : DiffUtil.Callback() {
        override fun getOldListSize(): Int = oldList.size

        override fun getNewListSize(): Int = newList.size

        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition].messageId == newList[newItemPosition].messageId
        }

        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition] == newList[newItemPosition]
        }
    }

    override fun onCheckReason(data: WxpCheckAppMsgReasonResp?) {
        if (data == null || data.code <= 0) {
            notePermissionBanner.visibility = View.GONE
            return
        }
        notePermissionBanner.visibility = View.VISIBLE
        notePermissionTv.visibility = View.VISIBLE
        notePermissionTv.text = data.reason
        notePermissionBtn.visibility = View.GONE

        view?.let {
            val drawable =
                ContextCompat.getDrawable(requireContext(), R.drawable.ic_arrow_forward)
            val colorControlNormal = MaterialColors.getColor(it, attr.colorControlNormal)
            drawable?.setTint(colorControlNormal)
            notePermissionCloseImg.setImageDrawable(drawable)
        }
        notePermissionBanner.setOnClickListener {
            // 厂商通道异常时直接引导用户手动切换，其他异常继续使用原排查页面。
            if (data.code == 20002
                && PushPlatformState.getEffectivePushChannel() == PushChannel.VENDOR
            ) {
                WxpToastUtils.showToast("当前推送通道异常，请尝试切换推送通道")
                WxpJumpPageUtils.jumpToPushChannelSetting(activity)
            } else {
                WxpJumpPageUtils.jumpToWebUrl(
                    url = WxpConfig.appFeUrl + "/app/?code=${data.code}#/no-message",
                    activity = activity
                )
            }
        }

    }

    override fun onCodeWordMatch(match: WxpCodeWordMatch?) {
        codeWordMatch = match
        if (match == null) {
            codeWordMatchRow.visibility = View.GONE
            return
        }
        codeWordMatchRow.findViewById<TextView>(R.id.code_word_match_name).text = match.name
        codeWordMatchRow.findViewById<TextView>(R.id.code_word_match_type).text =
            if (match.type == 1) "应用 · 单发" else "主题 · 群发"
        val action = codeWordMatchRow.findViewById<TextView>(R.id.code_word_match_action)
        if (match.subscribed) {
            action.text = "已订阅"
            action.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_fit_theme_second))
        } else {
            action.text = "去订阅"
            action.setTextColor(ContextCompat.getColor(requireContext(), R.color.AccentColor))
        }
        //多选态隐藏，退出时再按 codeWordMatch 恢复
        codeWordMatchRow.visibility = if (selectionMode) View.GONE else View.VISIBLE
    }

    override fun onListBanner(data: WxpListBannerResp?) {
        if (data == null) {
            listNoteBanner.visibility = View.GONE
            return
        }
        listNoteBanner.visibility = View.VISIBLE
        listNoteBannerTv.text = data.title
        listNoteBannerMore.visibility = View.VISIBLE
        listNoteBanner.setOnClickListener {
            val params = WxpDialogParams()
            params.title = data.title
            params.message = data.desc
            params.leftText = "不再显示"
            params.leftBlock = { presenter.closeListBanner(data.id) }
            if (data.url.isNullOrEmpty()) {
                params.rightText = "我知道了"
            } else {
                params.rightText = "查看详情"
                params.rightBlock = {
                    WxpJumpPageUtils.jumpToWebUrl(url = data.url!!, activity = activity)
                }
            }
            WxpDialogUtils.showDialog(params)
        }
    }

    /**
     * 消息列表适配器
     */
    private inner class MessageListAdapter(
        private val onItemClick: (WxpMessageListMessage) -> Unit
    ) : RecyclerView.Adapter<MessageListAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_message, parent, false)
            BouncyTouchHelper.attach(view, 0.97f)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(messageList[position])
        }

        override fun getItemCount(): Int = messageList.size

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val messageCard: MaterialCardView = itemView.findViewById(R.id.message_card)
            private val selectCheckbox: CheckBox = itemView.findViewById(R.id.select_checkbox)
            private val unreadDot: View = itemView.findViewById(R.id.unread_dot)
            private val messageTitle: TextView = itemView.findViewById(R.id.message_title)
            private val linkIcon: View = itemView.findViewById(R.id.link_icon)
            private val sourceLabel: TextView = itemView.findViewById(R.id.source_label)
            private val dateLabel: TextView = itemView.findViewById(R.id.date_label)

            fun bind(message: WxpMessageListMessage) {
                val ctx = itemView.context
                val accentColor = CompanionPrefs.primaryColor(ctx)
                val badgeBg = if (CompanionPrefs.isSkyTheme(ctx)) {
                    R.drawable.bg_cute_badge_sky
                } else {
                    R.drawable.bg_cute_badge_rose
                }
                val defaultStroke = ContextCompat.getColor(ctx, R.color.cream_card_stroke)

                messageTitle.text = message.summary
                sourceLabel.text = "来自 · ${message.name ?: "未知"}"
                sourceLabel.setBackgroundResource(badgeBg)
                sourceLabel.setTextColor(accentColor)
                dateLabel.text = WxpDateTimeUtils.formatDateTime(message.createTime)

                // 设置未读状态与卡片柔光描边
                unreadDot.backgroundTintList = ColorStateList.valueOf(accentColor)
                unreadDot.visibility = if (message.read) View.GONE else View.VISIBLE
                messageCard.strokeColor = if (!message.read) accentColor else defaultStroke
                messageCard.strokeWidth = if (!message.read) (1.3f * ctx.resources.displayMetrics.density).toInt() else (1f * ctx.resources.displayMetrics.density).toInt()

                // 设置链接图标
                val sourceUrl = message.sourceUrl?.trim() ?: ""
                val showLink = sourceUrl.isNotEmpty()
                linkIcon.visibility = if (showLink && !selectionMode) View.VISIBLE else View.GONE

                if (showLink) {
                    linkIcon.setOnClickListener {
                        WxpJumpPageUtils.jumpToWebUrl(sourceUrl, activity)
                    }
                }

                // 多选模式下的复选框状态
                if (selectionMode) {
                    selectCheckbox.visibility = View.VISIBLE
                    selectCheckbox.isChecked = message.messageId in selectedIds
                } else {
                    selectCheckbox.visibility = View.GONE
                    selectCheckbox.isChecked = false
                }

                // 设置点击事件
                itemView.setOnClickListener {
                    if (selectionMode) {
                        toggleItemSelection(message)
                    } else {
                        onItemClick(message)
                    }
                }
                //长按事件
                itemView.setOnLongClickListener {
                    if (selectionMode) {
                        // 多选模式下长按也切换选择
                        toggleItemSelection(message)
                        return@setOnLongClickListener true
                    }
                    val readOptText = if (message.read) {
                        "标记未读"
                    } else {
                        "标记已读"
                    }
                    val readOpt = ActionSheetItem(readOptText, {
                        presenter.markMessageReadStatus(message.messageId, !message.read)
                    })
                    val removeOpt = ActionSheetItem("删除", {
                        presenter.deleteById(message.messageId)
                    })
                    val multiSelectOpt = ActionSheetItem(
                        getString(R.string.message_list_batch_select),
                        {
                            enterSelectionMode(message.messageId)
                        }
                    )
                    val actionList = listOf(
                        listOf(readOpt, removeOpt, multiSelectOpt)
                    )
                    activity?.let {
                        ActionSheetDialogFragment(actionList).show(
                            it.supportFragmentManager,
                            "${MessageListFragment::class.simpleName}_option"
                        )
                    }
                    return@setOnLongClickListener true
                }
            }
        }
    }

    // 实现ITabMenuProvider接口
    override fun getMenuResId(): Int {
        return R.menu.menu_message_list
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.menu_subscription_manager -> {
                // 打开订阅管理页面
                WxpJumpPageUtils.jumpToWebUrl(
                    "${WxpConfig.appFeUrl}/app/#/subscribe-list",
                    requireActivity()
                )
                true
            }

            R.id.menu_code_word -> {
                WxpJumpPageUtils.jumpToWebUrl(WxpSubscribeLinkManager.codeWordPageUrl(), requireActivity())
                true
            }

            R.id.menu_scan_subscribe -> {
                // 扫码添加订阅 - 可以实现扫码功能或跳转到添加订阅页面
                WxpJumpPageUtils.jumpToScan(requireActivity())
                true
            }

            R.id.menu_mark_all_read -> {
                // 标记所有消息为已读
                presenter.markMessageReadStatus(null, true)
                true
            }

            R.id.menu_batch_select -> {
                enterSelectionMode(null)
                true
            }

            R.id.menu_delete_all -> {
                presenter.deleteAll()
                true
            }

            R.id.menu_send_test -> {
                // 打开体验发送消息页面
                WxpJumpPageUtils.jumpToWebUrl(
                    "${WxpConfig.appFeUrl}/app/#/send-test-guide",
                    requireActivity()
                )
                true
            }

            else -> false
        }
    }

    // ---------- 多选模式 ----------

    private fun enterSelectionMode(preselectId: Long?) {
        if (selectionMode) {
            if (preselectId != null) {
                // 已经在多选模式，追加预选
                toggleSelection(preselectId)
            }
            return
        }
        selectionMode = true
        selectedIds.clear()
        preselectId?.let { selectedIds.add(it) }
        refreshLayout.isEnabled = false
        batchTopBar.visibility = View.VISIBLE
        // 多选态隐藏 banner 与搜索栏，让顶部工具栏完整呈现
        view?.findViewById<View>(R.id.banner)?.visibility = View.GONE
        searchBarContainer.visibility = View.GONE
        codeWordMatchRow.visibility = View.GONE
        batchActionBar.visibility = View.VISIBLE
        updateSelectionTitle()
        updateBatchActionBarState()
        adapter.notifyDataSetChanged()
    }

    private fun exitSelectionMode() {
        if (!selectionMode) {
            return
        }
        selectionMode = false
        selectedIds.clear()
        refreshLayout.isEnabled = true
        batchTopBar.visibility = View.GONE
        // 恢复 banner 与搜索栏，banner 的子卡片仍按自身 visibility 展示
        view?.findViewById<View>(R.id.banner)?.visibility = View.VISIBLE
        searchBarContainer.visibility = View.VISIBLE
        codeWordMatchRow.visibility = if (codeWordMatch != null) View.VISIBLE else View.GONE
        batchActionBar.visibility = View.GONE
        adapter.notifyDataSetChanged()
    }

    /**
     * 切换单条消息的选中状态（由 itemView 点击触发）
     */
    private fun toggleItemSelection(message: WxpMessageListMessage) {
        val messageId = message.messageId
        if (messageId in selectedIds) {
            selectedIds.remove(messageId)
        } else {
            if (selectedIds.size >= MAX_BATCH_SELECT) {
                WxpToastUtils.showToast(getString(R.string.message_list_action_limit_toast))
                return
            }
            selectedIds.add(messageId)
        }
        updateSelectionTitle()
        updateBatchActionBarState()
        adapter.notifyDataSetChanged()
    }

    /**
     * 切换选中状态（按 id，用于 preselect 场景）
     */
    private fun toggleSelection(messageId: Long) {
        if (messageId in selectedIds) {
            selectedIds.remove(messageId)
        } else {
            if (selectedIds.size >= MAX_BATCH_SELECT) {
                WxpToastUtils.showToast(getString(R.string.message_list_action_limit_toast))
                return
            }
            selectedIds.add(messageId)
        }
        updateSelectionTitle()
        updateBatchActionBarState()
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionTitle() {
        batchTopBarTitle.text = getString(
            R.string.message_list_action_selected_count,
            selectedIds.size
        )
        val allSelected = messageList.isNotEmpty() &&
            (selectedIds.size >= messageList.size || selectedIds.size >= MAX_BATCH_SELECT)
        batchTopBarSelectAll.text = getString(
            if (allSelected) R.string.message_list_action_deselect_all
            else R.string.message_list_action_select_all
        )
    }

    private fun updateBatchActionBarState() {
        val enabled = selectedIds.isNotEmpty()
        batchActionMarkRead.isEnabled = enabled
        batchActionMarkUnread.isEnabled = enabled
        batchActionDelete.isEnabled = enabled
        val alpha = if (enabled) 1.0f else 0.4f
        batchActionMarkRead.alpha = alpha
        batchActionMarkUnread.alpha = alpha
        batchActionDelete.alpha = alpha
    }

    /**
     * 顶部栏"全选/取消全选"切换
     */
    private fun toggleSelectAll() {
        val allSelected = messageList.isNotEmpty() &&
            (selectedIds.size >= messageList.size || selectedIds.size >= MAX_BATCH_SELECT)
        if (allSelected) {
            deselectAll()
        } else {
            selectAll()
        }
    }

    /**
     * 全选 - 超过 200 只选前 200 条
     */
    private fun selectAll() {
        selectedIds.clear()
        val overLimit = messageList.size > MAX_BATCH_SELECT
        val targets = if (overLimit) {
            messageList.subList(0, MAX_BATCH_SELECT)
        } else {
            messageList
        }
        targets.forEach { selectedIds.add(it.messageId) }
        if (overLimit) {
            WxpToastUtils.showToast(getString(R.string.message_list_action_limit_toast))
        }
        updateSelectionTitle()
        updateBatchActionBarState()
        adapter.notifyDataSetChanged()
    }

    private fun deselectAll() {
        selectedIds.clear()
        updateSelectionTitle()
        updateBatchActionBarState()
        adapter.notifyDataSetChanged()
    }

    private fun onBatchMarkReadClicked(read: Boolean) {
        if (selectedIds.isEmpty()) {
            WxpToastUtils.showToast(getString(R.string.message_list_action_none_selected))
            return
        }
        val ids = selectedIds.toList()
        presenter.markMessageReadStatusBatch(ids, read)
        exitSelectionMode()
    }

    private fun onBatchDeleteClicked() {
        if (selectedIds.isEmpty()) {
            WxpToastUtils.showToast(getString(R.string.message_list_action_none_selected))
            return
        }
        val ids = selectedIds.toList()
        // 用户点击确认后再退出多选态，确认弹窗期间仍能看到已选条目
        presenter.deleteByIds(ids) {
            exitSelectionMode()
        }
    }

}
