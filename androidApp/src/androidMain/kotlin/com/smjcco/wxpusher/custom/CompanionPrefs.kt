package com.smjcco.wxpusher.custom

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.smjcco.wxpusher.R
import com.smjcco.wxpusher.base.common.WxpToastUtils
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 专属陪伴定制偏好存储（独立 SharedPreferences，不干扰原版 WxPusher 协议与登录键值）。
 */
object CompanionPrefs {

    private const val PREF_NAME = "companion_custom_prefs"
    private const val KEY_HOME_URL = "companion_home_url"
    private const val KEY_LAUNCH_HOME = "companion_launch_home"
    private const val KEY_THEME_MODE = "companion_theme_mode"

    const val THEME_ROSE = "rose"
    const val THEME_SKY = "sky"

    enum class Change { HOME_URL, LAUNCH_TAB, NATIVE_THEME, WEB_THEME }

    interface Listener {
        fun onCompanionPrefsChanged(change: Change)
    }

    private val listeners = CopyOnWriteArraySet<Listener>()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    private fun notifyListeners(change: Change) {
        listeners.forEach { it.onCompanionPrefsChanged(change) }
    }

    fun getHomeUrl(context: Context): String {
        val saved = prefs(context).getString(KEY_HOME_URL, null)
        return saved ?: CompanionAuth.singlePairedOrigin(context)?.let { "$it/" }.orEmpty()
    }

    fun setHomeUrl(context: Context, rawUrl: String): String {
        val normalized = normalizeUrl(rawUrl).orEmpty()
        prefs(context).edit().putString(KEY_HOME_URL, normalized).apply()
        notifyListeners(Change.HOME_URL)
        return normalized
    }

    fun isLaunchHomeDefault(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_LAUNCH_HOME, getHomeUrl(context).isNotBlank())
    }

    fun setLaunchHomeDefault(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LAUNCH_HOME, enabled).apply()
        notifyListeners(Change.LAUNCH_TAB)
    }

    fun getThemeMode(context: Context): String {
        val mode = prefs(context).getString(KEY_THEME_MODE, THEME_ROSE)
        return if (mode == THEME_SKY) THEME_SKY else THEME_ROSE
    }

    fun toggleThemeMode(context: Context): String {
        val next = if (getThemeMode(context) == THEME_ROSE) THEME_SKY else THEME_ROSE
        prefs(context).edit().putString(KEY_THEME_MODE, next).apply()
        notifyListeners(Change.NATIVE_THEME)
        return next
    }

    fun setThemeModeFromWeb(context: Context, mode: String) {
        val safe = if (mode == THEME_SKY) THEME_SKY else THEME_ROSE
        if (getThemeMode(context) == safe) {
            return
        }
        prefs(context).edit().putString(KEY_THEME_MODE, safe).apply()
        notifyListeners(Change.WEB_THEME)
    }

    fun isSkyTheme(context: Context): Boolean = getThemeMode(context) == THEME_SKY

    fun themeDisplayName(context: Context): String {
        return if (isSkyTheme(context)) "云境天蓝" else "围巾暖粉"
    }

    fun primaryColor(context: Context): Int {
        val resId = if (isSkyTheme(context)) R.color.sky_primary else R.color.rose_primary
        return ContextCompat.getColor(context, resId)
    }

    fun softContainerColor(context: Context): Int {
        val resId = if (isSkyTheme(context)) R.color.sky_container else R.color.rose_container
        return ContextCompat.getColor(context, resId)
    }

    fun mainThemeRes(context: Context): Int {
        return if (isSkyTheme(context)) R.style.AppTheme_Main_Sky else R.style.AppTheme_Main
    }

    fun normalizeUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return null
        }
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        return withScheme.takeIf { CompanionAuth.origin(it) != null }
    }

    fun showEditHomeUrlDialog(context: Context, onSaved: ((String) -> Unit)? = null) {
        val dp = context.resources.displayMetrics.density
        val padH = (22 * dp).toInt()
        val padTop = (12 * dp).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padTop, padH, 0)
        }

        val hintText = TextView(context).apply {
            text = "请输入陪伴站的 HTTPS 网址。切换到新站点时，需要在该站点重新配对。"
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.text_fit_theme_second))
            setPadding(0, 0, 0, (12 * dp).toInt())
        }

        val inputLayout = TextInputLayout(
            context,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            hint = "陪伴站网址"
            val r = 16f * dp
            setBoxCornerRadii(r, r, r, r)
        }

        val editText = TextInputEditText(inputLayout.context).apply {
            setText(getHomeUrl(context))
            setSelection(text?.length ?: 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            gravity = Gravity.CENTER_VERTICAL
        }
        inputLayout.addView(editText)
        container.addView(hintText)
        container.addView(inputLayout)

        MaterialAlertDialogBuilder(context)
            .setTitle("设置陪伴站网址")
            .setView(container)
            .setPositiveButton("保存生效") { _, _ ->
                val raw = editText.text?.toString().orEmpty()
                val normalized = normalizeUrl(raw)
                if (normalized == null) {
                    WxpToastUtils.showToast(CompanionAuth.Status.INVALID_SITE.message)
                    return@setPositiveButton
                }
                val saved = setHomeUrl(context, normalized)
                WxpToastUtils.showToast("陪伴站已切换到：$saved")
                onSaved?.invoke(saved)
            }
            .setNeutralButton("清除网址") { _, _ ->
                val saved = setHomeUrl(context, "")
                WxpToastUtils.showToast("已清除陪伴站网址")
                onSaved?.invoke(saved)
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
