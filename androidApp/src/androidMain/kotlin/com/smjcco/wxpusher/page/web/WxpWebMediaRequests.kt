package com.smjcco.wxpusher.page.web

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import com.smjcco.wxpusher.base.common.WxpToastUtils
import java.io.File
import java.io.IOException

class WxpWebCaptureProvider : FileProvider()

internal class WxpWebMediaRequests(private val fragment: Fragment) {
    private var dialog: AlertDialog? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraRequest: PermissionRequest? = null
    private var captureFile: File? = null
    private var captureUri: Uri? = null
    private var waitingForResult = false

    private val picker = fragment.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        waitingForResult = false
        val data = result.data
        val uris = if (result.resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) {
                List(clip.itemCount) { index -> clip.getItemAt(index).uri }.filterNotNull()
            } else {
                listOfNotNull(data.data)
            }
        } else {
            emptyList()
        }
        finishFile(uris.filter(::isPickerUri).takeIf { it.isNotEmpty() }?.toTypedArray())
    }

    private val capture = fragment.registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        waitingForResult = false
        val uri = captureUri.takeIf { saved && (captureFile?.length() ?: 0L) > 0L }
        clearCapture(delete = uri == null || fileCallback == null)
        finishFile(uri?.let { arrayOf(it) })
    }

    private val capturePermission = fragment.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        waitingForResult = false
        if (granted && fileCallback != null) {
            openCamera()
        } else {
            finishFile(null)
        }
    }

    private val webPermission = fragment.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        waitingForResult = false
        finishCameraRequest(granted)
    }

    fun chooseFile(callback: ValueCallback<Array<Uri>>, params: FileChooserParams) {
        val context = fragment.context
        if (context == null || waitingForResult || dialog != null || fileCallback != null) {
            callback.onReceiveValue(null)
            return
        }

        fileCallback = callback
        val acceptsImagesOnly = params.acceptTypes.isNotEmpty() &&
            params.acceptTypes.all { it.startsWith("image/", ignoreCase = true) }
        if (params.mode != FileChooserParams.MODE_OPEN || !acceptsImagesOnly) {
            openPicker(params)
        } else if (params.isCaptureEnabled) {
            requestCapturePermission()
        } else {
            dialog = AlertDialog.Builder(context)
                .setTitle("选择图片来源")
                .setItems(arrayOf("拍照", "从相册选择")) { _, index ->
                    dialog = null
                    if (index == 0) {
                        requestCapturePermission()
                    } else {
                        openPicker(params)
                    }
                }
                .setOnCancelListener {
                    dialog = null
                    finishFile(null)
                }
                .show()
        }
    }

    fun requestCamera(request: PermissionRequest, pageUrl: String?) {
        val context = fragment.context
        val page = pageUrl?.toUri()
        val origin = request.origin
        if (context == null || dialog != null || waitingForResult || page == null ||
            origin.scheme != "https" || origin.host.isNullOrBlank() ||
            page.scheme != origin.scheme || !origin.host.equals(page.host, ignoreCase = true) ||
            httpsPort(origin) != httpsPort(page) ||
            !request.resources.contentEquals(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
        ) {
            request.deny()
            return
        }

        cameraRequest = request
        dialog = AlertDialog.Builder(context)
            .setMessage("允许 ${origin.encodedAuthority} 使用摄像头？")
            .setPositiveButton("允许") { _, _ ->
                dialog = null
                if (hasCameraPermission()) {
                    finishCameraRequest(true)
                } else {
                    launch { webPermission.launch(Manifest.permission.CAMERA) }
                }
            }
            .setNegativeButton("拒绝") { _, _ ->
                dialog = null
                finishCameraRequest(false)
            }
            .setOnCancelListener {
                dialog = null
                finishCameraRequest(false)
            }
            .show()
    }

    fun cancelCameraRequest(request: PermissionRequest) {
        if (cameraRequest === request) {
            cameraRequest = null
            dialog?.dismiss()
            dialog = null
        }
    }

    fun cancel() {
        dialog?.dismiss()
        dialog = null
        finishFile(null)
        finishCameraRequest(false)
    }

    private fun openPicker(params: FileChooserParams) {
        launch { picker.launch(params.createIntent()) }
    }

    private fun requestCapturePermission() {
        if (hasCameraPermission()) {
            openCamera()
        } else {
            launch { capturePermission.launch(Manifest.permission.CAMERA) }
        }
    }

    private fun openCamera() {
        val context = fragment.requireContext()
        try {
            val directory = File(context.cacheDir, "web-capture")
            directory.mkdirs()
            val file = File.createTempFile("capture-", ".jpg", directory)
            captureFile = file
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.web-capture", file)
            captureUri = uri
            launch { capture.launch(uri) }
        } catch (_: IOException) {
            clearCapture(delete = true)
            finishFile(null)
            WxpToastUtils.showToast("无法保存拍摄的照片")
        }
    }

    private fun launch(action: () -> Unit) {
        waitingForResult = true
        try {
            action()
        } catch (_: ActivityNotFoundException) {
            waitingForResult = false
            clearCapture(delete = true)
            finishFile(null)
            finishCameraRequest(false)
            WxpToastUtils.showToast("找不到可以完成此操作的应用")
        }
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(fragment.requireContext(), Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun isPickerUri(uri: Uri): Boolean {
        val context = fragment.context ?: return false
        val authority = uri.authority ?: return false
        if (uri.scheme != "content") {
            return false
        }
        val provider = context.packageManager.resolveContentProvider(authority, 0)
        return provider?.packageName != context.packageName
    }

    private fun clearCapture(delete: Boolean) {
        if (delete) {
            captureFile?.delete()
        }
        captureFile = null
        captureUri = null
    }

    private fun finishFile(uris: Array<Uri>?) {
        val callback = fileCallback
        fileCallback = null
        callback?.onReceiveValue(uris)
    }

    private fun finishCameraRequest(granted: Boolean) {
        val request = cameraRequest ?: return
        cameraRequest = null
        if (granted) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
        } else {
            request.deny()
        }
    }

    private fun httpsPort(uri: Uri): Int {
        return uri.port.takeIf { it != -1 } ?: 443
    }
}
