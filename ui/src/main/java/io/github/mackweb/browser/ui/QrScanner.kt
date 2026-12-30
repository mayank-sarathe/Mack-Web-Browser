package io.github.mackweb.browser.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.ExternalLinks
import io.github.mackweb.browser.engine.QrScan

/**
 * The address bar's QR scanner: the platform camera (no added library) read on the device with ZXing. The camera is on only
 * while the scanner is on screen. What was read is shown first, with the host in bold; nothing opens by itself.
 */
class QrScanner(
    private val context: Context, private val theme: ChromeTheme, private val host: BrowserHost, private val model: TabsModel,
    private val tabs: TabController, private val signals: UiSignals, private val inCall: () -> Boolean, private val hidden: (EngineTab) -> Boolean,
) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private var scanner: Dialog? = null
    private var result: Dialog? = null

    val available = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    fun start() {
        val tab = model.current ?: return
        if (hidden(tab)) return
        if (inCall()) { signals.toast(context.getString(R.string.camera_in_call)); return } // opening it would take it from the page
        val id = tab.id
        val private = tab.isPrivate
        if (host.hasPermission(Manifest.permission.CAMERA)) open(id, private)
        else host.requestPermissions(arrayOf(Manifest.permission.CAMERA)) { granted ->
            if (!granted) signals.toast(context.getString(R.string.camera_needed))
            else if (model.current?.let { it.id == id && !hidden(it) } == true) open(id, private)
        }
    }

    /** Called when Mack is no longer in front: the camera goes off. */
    fun closeCamera() { scanner?.dismiss(); scanner = null }

    /** Called when Mack is left or locked: the result is a window of its own and would stay above the lock screen. */
    fun dismiss() { closeCamera(); result?.dismiss(); result = null }

    private fun open(tabId: Int, private: Boolean) {
        dismiss()
        val dialog = Dialog(context, android.R.style.Theme_Material_NoActionBar)
        val preview = TextureView(context)
        val camera = Camera(preview) { text -> if (scanner === dialog) { closeCamera(); show(text, tabId, private) } }
        val failed = { if (scanner === dialog) { closeCamera(); signals.toast(context.getString(R.string.camera_unavailable)) } }
        camera.onFailed = failed

        val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK); keepScreenOn = true }
        root.addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val frame = View(context).apply { background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(2), Color.WHITE); cornerRadius = dp(16).toFloat() } }
        val side = (minOf(context.resources.displayMetrics.widthPixels, context.resources.displayMetrics.heightPixels) * .65f).toInt()
        root.addView(frame, FrameLayout.LayoutParams(side, side, Gravity.CENTER))
        val bars = FrameLayout(context) // text and button stay clear of the system bars
        bars.addView(kit.text(context.getString(R.string.point_camera), 15f, Color.WHITE, true).apply { setShadowLayer(6f, 0f, 0f, Color.BLACK); setPadding(dp(16), dp(16), dp(16), 0) },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        bars.addView(kit.smallButton(context.getString(R.string.cancel)) { closeCamera() }.apply { minHeight = dp(48); minimumHeight = dp(48); background = kit.popover() },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(20) })
        root.addView(bars, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bars.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom); insets
        }

        preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = camera.open(surface)
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = camera.fit()
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { camera.close(); return true }
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.BLACK))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            if (private) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        dialog.setOnDismissListener { camera.close(); if (scanner === dialog) scanner = null }
        scanner = dialog
        dialog.show()
    }

    private fun show(text: String, tabId: Int, private: Boolean) {
        val read = QrScan.read(text)
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val heading = read.host ?: read.payee
        heading?.let { col.addView(kit.text(it, 18f, kit.ink, true)) }
        col.addView(kit.text(read.shown, 13f, kit.mute).apply { setPadding(0, dp(if (heading != null) 8 else 0), 0, 0) })
        val url = read.url
        val buttons = listOfNotNull(
            url?.let { StyledDialog.Btn(context.getString(R.string.open), StyledDialog.Btn.Kind.PRIMARY) { openLink(it, tabId, private) } },
            read.upi?.let { StyledDialog.Btn(context.getString(R.string.open_payment_app), StyledDialog.Btn.Kind.PRIMARY) { pay(it) } },
            StyledDialog.Btn(context.getString(R.string.ctx_copy), if (url == null && read.upi == null) StyledDialog.Btn.Kind.PRIMARY else StyledDialog.Btn.Kind.PLAIN) { copy(read.text) },
            StyledDialog.Btn(context.getString(R.string.cancel)),
        )
        result = StyledDialog.choices(context, kit, if (url != null) context.getString(R.string.scanned_link) else context.getString(R.string.scanned_code), content = col, buttons = buttons)
            .also { if (private) it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    /** Hands a UPI code to the payment app, with the same hardening as a `upi:` link on a page. Nothing is paid from here. */
    private fun pay(uri: String) {
        val link = ExternalLinks.parse(uri) ?: return
        val intent = ExternalLinkPrompt.intentFor(link, context.packageName) ?: return
        try { context.startActivity(intent) } catch (_: Exception) { signals.toast(context.getString(R.string.no_app_for_link)) }
    }

    /** Opens in the tab that asked. A code scanned from a private tab is never opened anywhere else. */
    private fun openLink(url: String, tabId: Int, private: Boolean) {
        val tab = model.current
        if (tab != null && tab.id == tabId && !hidden(tab)) tab.loadUrl(url)
        else if (!private) tabs.openTab(url)
    }

    private fun copy(text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(context.getString(R.string.qr_code), text))
        signals.toast(context.getString(R.string.copied))
    }

    /**
     * One run of the camera: a preview for the screen and small frames for the decoder. Everything happens on its own thread,
     * and [close] may come at any moment, including while the device is still opening.
     */
    private inner class Camera(private val view: TextureView, private val onText: (String) -> Unit) {
        var onFailed: () -> Unit = {}
        private val thread = HandlerThread("qr-camera").apply { start() }
        private val handler = Handler(thread.looper)
        @Volatile private var closed = false
        private var opening = false
        private var device: CameraDevice? = null
        private var session: CameraCaptureSession? = null
        private var reader: ImageReader? = null
        private var surface: Surface? = null
        private var buffer: Size? = null
        private var sensor = 90
        private var luma = ByteArray(0)

        @SuppressLint("MissingPermission") // asked for in start()
        fun open(texture: SurfaceTexture) {
            handler.post {
                if (closed) return@post
                try {
                    val manager = context.getSystemService(CameraManager::class.java)
                    val id = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK }
                        ?: manager.cameraIdList.firstOrNull() ?: return@post fail()
                    val info = manager.getCameraCharacteristics(id)
                    val map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return@post fail()
                    sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                    fun best(sizes: Array<Size>?) = sizes?.filter { it.width <= 1920 && it.height <= 1080 }?.minByOrNull { kotlin.math.abs(it.width * it.height - 1280 * 720) }
                    val show = best(map.getOutputSizes(SurfaceTexture::class.java)) ?: return@post fail()
                    val read = best(map.getOutputSizes(ImageFormat.YUV_420_888)) ?: return@post fail()
                    texture.setDefaultBufferSize(show.width, show.height)
                    surface = Surface(texture); buffer = show
                    view.post { fit() }
                    reader = ImageReader.newInstance(read.width, read.height, ImageFormat.YUV_420_888, 2).apply { setOnImageAvailableListener(::frame, handler) }
                    opening = true
                    manager.openCamera(id, object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) { opening = false; device = camera; if (closed) release() else run(camera) }
                        override fun onDisconnected(camera: CameraDevice) { opening = false; device = camera; if (closed) release() else fail() }
                        override fun onError(camera: CameraDevice, error: Int) { opening = false; device = camera; if (closed) release() else fail() }
                    }, handler)
                } catch (_: Exception) { opening = false; fail() } // no access, camera taken by another app, or the surface is already gone
            }
        }

        private fun run(camera: CameraDevice) {
            val screen = surface ?: return
            val frames = reader?.surface ?: return
            try {
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(screen); addTarget(frames)
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }
                camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(screen), OutputConfiguration(frames)),
                    { handler.post(it) }, object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (closed) return
                            session = s
                            try { s.setRepeatingRequest(request.build(), null, handler) } catch (_: Exception) { fail() }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) = fail()
                    }))
            } catch (_: Exception) { fail() }
        }

        private fun frame(source: ImageReader) {
            if (closed) return
            val text = try {
                source.acquireLatestImage()?.use { image ->
                    val plane = image.planes[0] // the brightness plane is all a QR code needs
                    val size = plane.rowStride * image.height
                    if (luma.size != size) luma = ByteArray(size)
                    val data = plane.buffer
                    data.get(luma, 0, minOf(size, data.remaining())) // the last row may stop short of the stride
                    QrScan.decode(luma, plane.rowStride, image.width, image.height)
                }
            } catch (_: IllegalStateException) { null } ?: return
            release() // one code per scan
            view.post { onText(text) }
        }

        /** Keeps the picture undistorted and upright. Main thread. */
        fun fit() {
            val size = buffer ?: return
            if (view.width == 0 || view.height == 0) return
            val turn = when (view.display?.rotation) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
            val f = QrScan.previewFit(view.width, view.height, size.width, size.height, sensor, turn)
            val x = view.width / 2f
            val y = view.height / 2f
            view.setTransform(Matrix().apply { postScale(f.scaleX, f.scaleY, x, y); postRotate(f.degrees.toFloat(), x, y); postScale(f.cover, f.cover, x, y) })
        }

        private fun fail() { release(); view.post { onFailed() } }

        fun close() { handler.post { release() } }

        /** Camera thread only. While the device is still opening, the thread stays until it answers, so it can be closed. */
        private fun release() {
            closed = true
            runCatching { session?.close() }; session = null
            runCatching { device?.close() }; device = null
            runCatching { reader?.close() }; reader = null
            surface?.release(); surface = null
            if (!opening) thread.quitSafely()
        }
    }
}
