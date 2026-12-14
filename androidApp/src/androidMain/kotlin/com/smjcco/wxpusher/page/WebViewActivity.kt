package com.smjcco.wxpusher.page

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import com.smjcco.wxpusher.base.biz.WxpAppDataService
import com.smjcco.wxpusher.base.common.WxpLogUtils
import com.smjcco.wxpusher.base.common.WxpSaveService
import com.smjcco.wxpusher.biz.link.WxpLinkClassifier
import com.smjcco.wxpusher.biz.link.WxpLinkType
import com.smjcco.wxpusher.biz.notify.WxpNotifyClickResolver
import com.smjcco.wxpusher.common.WxpSaveKey
import com.smjcco.wxpusher.page.main.WxpMainActivity


class WebViewActivity : ComponentActivity() {
    companion object {
        const val INTENT_KEY_URL = "url"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addOnNewIntentListener {
            openPageFromIntent(it)
        }
        openPageFromIntent(intent)
    }

    //主要是为了兼容oppo打开的协议，后期线上没有这种打开方式以后，就可以删除这个WebViewActivity
    private fun openPageFromIntent(intent: Intent?) {
        val url = intent?.getStringExtra(INTENT_KEY_URL)
        if (url.isNullOrEmpty()) {
            finish()
            return
        }
        //OPPO 推送的 action_parameters 会作为 extra 传进来，原文链接一起转给首页
        val sourceUrl = intent.getStringExtra(WxpMainActivity.INTENT_KEY_SOURCE_URL)
        if (tryOpenExternalDirectly(url, sourceUrl)) {
            finishWithoutAnimation()
            return
        }
        val mainIntent = Intent(this, WxpMainActivity::class.java)
        mainIntent.putExtra(WxpMainActivity.INTENT_KEY_URL, url)
        mainIntent.putExtra(WxpMainActivity.INTENT_KEY_SOURCE_URL, sourceUrl)
        startActivity(mainIntent)
        finishWithoutAnimation()
    }

    private fun tryOpenExternalDirectly(detailUrl: String, sourceUrl: String?): Boolean {
        if (!WxpSaveService.get(WxpSaveKey.UserHasAgreement, false)) {
            return false
        }
        if (WxpAppDataService.getLoginInfo()?.deviceToken.isNullOrEmpty()) {
            return false
        }
        val target = WxpNotifyClickResolver.resolve(detailUrl, sourceUrl) ?: return false
        if (WxpLinkClassifier.classify(target.url) != WxpLinkType.EXTERNAL) {
            return false
        }
        return runCatching {
            val externalIntent = Intent(Intent.ACTION_VIEW, target.url.toUri()).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(externalIntent)
            true
        }.getOrElse { e ->
            WxpLogUtils.w(message = "透明中转打开外部链接失败,url=${target.url}", throwable = e)
            false
        }
    }

    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
