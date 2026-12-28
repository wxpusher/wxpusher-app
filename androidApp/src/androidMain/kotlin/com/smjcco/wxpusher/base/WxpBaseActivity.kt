package com.smjcco.wxpusher.base

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity

// 只覆盖系统字号缩放，保留显示密度、语言和深色模式等配置。
internal fun Context.withDefaultFontScale(): Context {
    return createConfigurationContext(Configuration().apply { fontScale = 1f })
}

open class WxpBaseActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withDefaultFontScale())
    }
}
