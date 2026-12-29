package com.smjcco.wxpusher.custom

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume

object CompanionAuth {
    enum class Status(val message: String) {
        READY("设备已通过会话验证"),
        PAIRING_REQUIRED("请先输入陪伴站配对码"),
        PAIRING_REJECTED("配对码无效、已使用或已过期"),
        DEVICE_REVOKED("设备授权已失效，请重新配对"),
        NETWORK_ERROR("无法连接陪伴站，请检查网络后重试"),
        SERVER_ERROR("陪伴站暂时无法建立会话，请稍后重试"),
        STORAGE_ERROR("无法保存设备凭据，请重新申请配对码"),
        INVALID_SITE("陪伴站须使用有效的 HTTPS 网址"),
    }

    private const val COOKIE_NAME = "qr_device_session"
    private const val KEY_ALIAS = "companion_device_token"
    private val pairingCode = Regex("^[A-Za-z0-9_-]{32}$")
    private val deviceToken = Regex("^[A-Za-z0-9_-]{43}$")
    private val lastStatus = ConcurrentHashMap<String, Status>()
    private val json = "application/json".toMediaType()
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    fun origin(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return null
        }
        return parsed.newBuilder().encodedPath("/").query(null).fragment(null)
            .build().toString().removeSuffix("/")
    }

    fun accessLabel(context: Context, origin: String): String =
        lastStatus[origin]?.message ?: if (prefs(context).contains(origin)) {
            "已配对，打开陪伴页验证会话"
        } else {
            Status.PAIRING_REQUIRED.message
        }

    fun recordStatus(origin: String, status: Status) {
        lastStatus[origin] = status
    }

    fun singlePairedOrigin(context: Context): String? =
        prefs(context).all.keys.mapNotNull(::origin).distinct().singleOrNull()

    suspend fun fetchArtwork(context: Context, origin: String, maxBytes: Long): ByteArray? {
        val token = storedToken(context, origin) ?: return null
        val reply = request(origin, "/api/auth/device-artwork", token = token, maxBytes = maxBytes)
        return reply?.takeIf { it.code == 200 }?.body
    }

    suspend fun pair(context: Context, origin: String, code: String): Status {
        if (!pairingCode.matches(code)) {
            return Status.PAIRING_REJECTED
        }
        val label = "WxPusher · ${Build.MODEL}".filterNot(Char::isISOControl).take(80)
        val body = JSONObject().put("code", code).put("label", label).toString()
        val reply = request(origin, "/api/auth/device-pair", body) ?: return Status.NETWORK_ERROR
        if (reply.code == 401 || reply.code == 422) {
            return Status.PAIRING_REJECTED
        }
        val token = runCatching { JSONObject(reply.body.decodeToString()).optString("device_token") }.getOrNull()
        if (reply.code !in 200..299 || token == null || !deviceToken.matches(token)) {
            return Status.SERVER_ERROR
        }
        val saved = withContext(Dispatchers.IO) {
            runCatching { writeToken(context, origin, token) }.getOrDefault(false)
        }
        return if (saved) Status.READY else Status.STORAGE_ERROR
    }

    suspend fun startSession(context: Context, origin: String): Status {
        val token = storedToken(context, origin) ?: return Status.PAIRING_REQUIRED
        val reply = request(origin, "/api/auth/device-session", "{}", token) ?: return Status.NETWORK_ERROR
        if (reply.code == 401) {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (readToken(context, origin) == token) {
                        prefs(context).edit().remove(origin).commit()
                    }
                }
            }
            return Status.DEVICE_REVOKED
        }
        if (reply.code !in 200..299) {
            return Status.SERVER_ERROR
        }
        val url = origin.toHttpUrlOrNull() ?: return Status.INVALID_SITE
        val header = reply.cookies.firstOrNull { value ->
            Cookie.parse(url, value)?.let {
                it.name == COOKIE_NAME && it.secure && it.httpOnly && it.hostOnly && it.path == "/"
            } == true
        } ?: return Status.SERVER_ERROR
        val accepted = withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                CookieManager.getInstance().setCookie(origin, header) { success ->
                    continuation.resume(success)
                }
            }
        }
        return if (accepted) Status.READY else Status.SERVER_ERROR
    }

    private suspend fun storedToken(context: Context, origin: String): String? = withContext(Dispatchers.IO) {
        runCatching { readToken(context, origin) }.getOrNull()
    }

    private data class Reply(val code: Int, val body: ByteArray, val cookies: List<String>)

    private class AuthRequestBody(private val payload: RequestBody) : RequestBody() {
        override fun contentType() = payload.contentType()
        override fun contentLength() = payload.contentLength()
        // A connection may be retried before sending. Do not replay a consumed pairing code.
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)
    }

    private suspend fun request(
        origin: String,
        path: String,
        body: String? = null,
        token: String? = null,
        maxBytes: Long = 4096,
    ): Reply? = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(origin + path)
            .apply {
                if (body != null) {
                    post(AuthRequestBody(body.toRequestBody(json)))
                }
                if (token != null) {
                    header("Authorization", "Bearer $token")
                }
            }
            .build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    Log.w("CompanionAuth", "$path: ${e.javaClass.simpleName}")
                }
                continuation.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val reply = response.use {
                    try {
                        val content = it.peekBody(maxBytes + 1).bytes()
                        if (content.size <= maxBytes) Reply(it.code, content, it.headers("Set-Cookie")) else null
                    } catch (e: IOException) {
                        Log.w("CompanionAuth", "$path response: ${e.javaClass.simpleName}")
                        null
                    }
                }
                continuation.resume(reply)
            }
        })
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences("companion_device_credentials", Context.MODE_PRIVATE)

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private fun writeToken(context: Context, origin: String, token: String): Boolean {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(origin.toByteArray())
        val encrypted = cipher.doFinal(token.toByteArray())
        val encoded = listOf(cipher.iv, encrypted).joinToString(".") {
            Base64.encodeToString(it, Base64.NO_WRAP)
        }
        return prefs(context).edit().putString(origin, encoded).commit()
    }

    private fun readToken(context: Context, origin: String): String? {
        val parts = prefs(context).getString(origin, null)?.split('.') ?: return null
        if (parts.size != 2) {
            return null
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        cipher.updateAAD(origin.toByteArray())
        return cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)).decodeToString()
    }
}
