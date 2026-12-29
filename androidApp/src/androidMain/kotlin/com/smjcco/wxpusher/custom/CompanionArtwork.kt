package com.smjcco.wxpusher.custom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

object CompanionArtwork {
    data class Images(val left: Bitmap, val right: Bitmap, val together: Bitmap, val empty: Bitmap)

    private data class CachedSite(val origin: String?, val images: Images?)

    private const val MAX_BYTES = 512L * 1024
    private const val MAX_IMAGE_SIDE = 2048
    private val active = MutableStateFlow(CachedSite(null, null))
    private val cacheLock = Mutex()

    fun display(view: ImageView, image: Bitmap?, fallback: Int) {
        if (image == null) {
            view.setImageResource(fallback)
        } else {
            view.setImageBitmap(image)
        }
    }

    fun observe(owner: LifecycleOwner, context: Context, render: (Images?) -> Unit) {
        val appContext = context.applicationContext
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                refresh(appContext)
                active.collect { render(it.images) }
            }
        }
    }

    suspend fun refresh(context: Context, downloadMissing: Boolean = false) {
        val origin = CompanionAuth.origin(CompanionPrefs.getHomeUrl(context))
        withContext(Dispatchers.IO) {
            cacheLock.withLock {
                if (origin == null) {
                    active.value = CachedSite(null, null)
                    return@withLock
                }
                if (active.value.origin == origin && active.value.images != null) {
                    return@withLock
                }
                val file = cacheFile(context, origin)
                val cached = read(file)?.let(::decode)
                val images = cached ?: if (downloadMissing) {
                    CompanionAuth.fetchArtwork(context, origin, MAX_BYTES)?.let { bytes ->
                        decode(bytes)?.takeIf { write(file, bytes) }
                    }
                } else {
                    null
                }
                if (CompanionAuth.origin(CompanionPrefs.getHomeUrl(context)) == origin) {
                    active.value = CachedSite(origin, images)
                }
            }
        }
    }

    private fun cacheFile(context: Context, origin: String): AtomicFile {
        val digest = MessageDigest.getInstance("SHA-256").digest(origin.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it) }
        return AtomicFile(File(context.noBackupFilesDir, "companion-artwork/$name.json"))
    }

    private fun read(file: AtomicFile): ByteArray? = try {
        if (file.baseFile.length() <= MAX_BYTES) file.readFully() else null
    } catch (_: IOException) {
        null
    }

    private fun write(file: AtomicFile, bytes: ByteArray): Boolean {
        val output = try {
            file.startWrite()
        } catch (_: IOException) {
            return false
        }
        return try {
            output.write(bytes)
            file.finishWrite(output)
            true
        } catch (_: IOException) {
            file.failWrite(output)
            false
        }
    }

    private fun decode(payload: ByteArray): Images? {
        val json = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return null
        if (json.optInt("format") != 1) {
            return null
        }
        val images = json.optJSONObject("images") ?: return null
        val left = decodeImage(images.optString("left")) ?: return null
        val right = decodeImage(images.optString("right")) ?: return null
        val together = decodeImage(images.optString("together")) ?: return null
        val empty = decodeImage(images.optString("empty")) ?: return null
        return Images(left, right, together, empty)
    }

    private fun decodeImage(encoded: String): Bitmap? {
        val bytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull() ?: return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outMimeType != "image/webp" || options.outWidth !in 1..MAX_IMAGE_SIDE ||
            options.outHeight !in 1..MAX_IMAGE_SIDE
        ) {
            return null
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
