package com.wellsey.needowt

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** Looks through the camera for a barcode, or for the square on someone's invite. Nothing is recorded. */
class ScanActivity : Activity(), TextureView.SurfaceTextureListener {
    private val square by lazy { intent.getBooleanExtra("square", false) }
    private lateinit var view: TextureView
    private lateinit var words: TextView
    private lateinit var allow: View
    private var thread: HandlerThread? = null
    private var camera: CameraDevice? = null
    private var frames: ImageReader? = null
    private var size = Size(1280, 720)
    private var asked = false
    @Volatile private var found = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.windowInsetsController?.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        view = TextureView(this).apply { surfaceTextureListener = this@ScanActivity }
        words = label(if (square) "Point it at the square on their screen." else "Hold the barcode across the yellow line.", 18f, Color.WHITE, Font.BOLD).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        allow = primary("Allow the camera") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }.apply { visibility = View.GONE }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
            if (square) addView(View(context).apply { background = rounded(Color.TRANSPARENT, dp(18), dp(3), Pal.GLO) }, FrameLayout.LayoutParams(dp(250), dp(250), Gravity.CENTER))
            else addView(View(context).apply { setBackgroundColor(Pal.GLO) }, FrameLayout.LayoutParams(MATCH, dp(3), Gravity.CENTER).apply { marginStart = dp(28); marginEnd = dp(28) })
            addView(iconButton(Icon.Kind.BACK, "Back", Color.WHITE) { finish() }.apply { background = rounded(0x99000000.toInt(), dp(24)) }, FrameLayout.LayoutParams(dp(48), dp(48)).apply { setMargins(dp(12), dp(12), 0, 0) })
            addView(vbox().apply {
                setBackgroundColor(0xB3000000.toInt())
                pad(18, 16, 18, 18)
                addView(words, lp(MATCH, WRAP))
                addView(allow, lp(MATCH, WRAP).top(dp(12)))
                addView(quiet("Type it instead") { setResult(RESULT_OK, Intent().putExtra("code", "")); finish() }, lp(MATCH, WRAP).top(dp(12)))
            }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        })
    }

    private fun allowed() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        if (allowed()) start() else if (!asked) { asked = true; requestPermissions(arrayOf(Manifest.permission.CAMERA), 1) } else refused()
    }

    private fun refused() { words.text = "The camera isn't allowed yet."; allow.visibility = View.VISIBLE }

    override fun onPause() { stop(); super.onPause() }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = start()
    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = fit()
    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { stop(); return true }
    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}

    /** Fills the screen without stretching the picture, which arrives lying on its side. */
    private fun fit() {
        val w = view.width.toFloat(); val h = view.height.toFloat()
        if (w == 0f || h == 0f) return
        val shape = size.height.toFloat() / size.width
        val sx = maxOf(1f, h * shape / w)
        val sy = maxOf(1f, w / shape / h)
        view.setTransform(Matrix().apply { setScale(sx, sy, w / 2, h / 2) })
    }

    @SuppressLint("MissingPermission")
    private fun start() {
        if (!allowed() || !view.isAvailable || thread != null) return
        allow.visibility = View.GONE
        val cm = getSystemService(CameraManager::class.java)
        try {
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: cm.cameraIdList.firstOrNull()
                ?: return fail()
            val about = cm.getCameraCharacteristics(id)
            // Big enough to make out thin bars, small enough to look at several a second
            size = about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(ImageFormat.YUV_420_888)
                .filter { it.width in 640..1920 && it.height in 480..1080 }.minByOrNull { Math.abs(it.width * it.height - 1280 * 720) } ?: Size(640, 480)
            fit()
            val t = HandlerThread("scan").apply { start() }
            thread = t
            val h = Handler(t.looper)
            val eye = Eye(square)
            var y = ByteArray(0)
            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            frames = reader
            reader.setOnImageAvailableListener({ r ->
                val image = try { r.acquireLatestImage() } catch (e: IllegalStateException) { null } ?: return@setOnImageAvailableListener
                val code = image.use {
                    if (found) return@setOnImageAvailableListener
                    val p = it.planes[0]
                    val n = p.buffer.remaining()
                    if (y.size != n) y = ByteArray(n)
                    p.buffer.get(y)
                    eye.read(y, p.rowStride, it.width, it.height)
                }
                if (code != null && (square || code.length in 8..14 && code.all(Char::isDigit))) { found = true; runOnUiThread { done(code) } }
            }, h)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(c: CameraDevice) {
                    if (thread !== t) { c.close(); return }
                    camera = c
                    try {
                        val screen = Surface(view.surfaceTexture!!.apply { setDefaultBufferSize(size.width, size.height) })
                        val ask = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(screen)
                            addTarget(reader.surface)
                            if (about.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true)
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        }.build()
                        c.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(screen), OutputConfiguration(reader.surface)), { h.post(it) },
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s: CameraCaptureSession) { try { s.setRepeatingRequest(ask, null, h) } catch (e: Exception) { } }
                                override fun onConfigureFailed(s: CameraCaptureSession) = runOnUiThread { fail() }
                            }))
                    } catch (e: Exception) { runOnUiThread { fail() } }
                }
                override fun onDisconnected(c: CameraDevice) = c.close()
                override fun onError(c: CameraDevice, e: Int) { c.close(); runOnUiThread { fail() } }
            }, h)
        } catch (e: Exception) { fail() }
    }

    private fun fail() { words.text = "The camera isn't working right now. Another app may be using it." }

    private fun stop() {
        try { camera?.close() } catch (e: Exception) { }
        camera = null
        frames?.close()
        frames = null
        thread?.quitSafely()
        thread = null
    }

    private fun done(code: String) {
        if (isFinishing) return
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        setResult(RESULT_OK, Intent().putExtra("code", code))
        finish()
    }

    companion object {
        fun ask(ctx: Context, square: Boolean = false) = Intent(ctx, ScanActivity::class.java).putExtra("square", square)
    }
}
