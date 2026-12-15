package com.aksonocr.receipt.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.aksonocr.receipt.ReceiptApp
import com.aksonocr.receipt.ReceiptPipeline
import com.aksonocr.receipt.capture.AutoCaptureTimer
import com.aksonocr.receipt.capture.Bitmaps
import com.aksonocr.receipt.capture.ImageProxyGray
import com.aksonocr.receipt.capture.PaperGate
import com.aksonocr.receipt.capture.PaperIssue
import com.aksonocr.receipt.capture.PaperResult
import com.aksonocr.receipt.model.ReceiptJson
import java.io.File
import java.util.concurrent.Executors

/**
 * Camera screen: watch the frame, gate it on paper placement/quality, then capture once and hand
 * the crop to [ReceiptPipeline]. No OCR runs while aiming — only the cheap gate.
 */
class MainActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlay: CaptureOverlayView
    private lateinit var statusText: TextView
    private lateinit var captureButton: Button

    private val app: ReceiptApp get() = application as ReceiptApp
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val captureExecutor = Executors.newSingleThreadExecutor()
    private val pipeline by lazy { ReceiptPipeline(app) }

    @Volatile private var imageCapture: ImageCapture? = null
    @Volatile private var lastGate: PaperResult? = null
    @Volatile private var busy = false

    // Auto capture: the gate has to hold for a few seconds before the shutter fires on its own.
    @Volatile private var autoCaptureMillis = AutoCaptureTimer.DEFAULT_HOLD_MILLIS
    @Volatile private var autoCapture = AutoCaptureTimer(autoCaptureMillis, SystemClock::elapsedRealtime)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startCamera() else statusText.text = "ต้องอนุญาตให้ใช้กล้องก่อน"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        val seconds = app.settingsStore.load().autoCaptureSeconds
        autoCaptureMillis = if (seconds <= 0) 0L else seconds * 1000L
        autoCapture = AutoCaptureTimer(
            if (autoCaptureMillis > 0L) autoCaptureMillis else AutoCaptureTimer.DEFAULT_HOLD_MILLIS,
            SystemClock::elapsedRealtime,
        )
        if (::statusText.isInitialized && !busy) {
            statusText.text = describe(lastGate, null)
        }
    }

    private fun buildUi() {
        val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
        val root = FrameLayout(this)
        previewView = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(matchParent, matchParent)
        }
        overlay = CaptureOverlayView(this).apply {
            layoutParams = FrameLayout.LayoutParams(matchParent, matchParent)
        }

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xAA000000.toInt())
            setPadding(24, 20, 24, 28)
        }
        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            text = "เล็งกระดาษให้อยู่ในกรอบ"
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val settingsButton = Button(this).apply {
            text = "ตั้งค่า AI"
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        captureButton = Button(this).apply {
            text = "ถ่ายใบเสร็จ"
            isEnabled = false
            setOnClickListener { capture() }
        }
        row.addView(settingsButton)
        row.addView(captureButton)
        bottom.addView(statusText)
        bottom.addView(row)

        root.addView(previewView)
        root.addView(overlay)
        root.addView(
            bottom,
            FrameLayout.LayoutParams(matchParent, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM
            },
        )
        setContentView(root)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(analysisExecutor, ::analyzeFrame)
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        capture,
                        analysis,
                    )
                    imageCapture = capture
                } catch (error: Exception) {
                    statusText.text = "เปิดกล้องไม่สำเร็จ: ${error.message}"
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    private fun analyzeFrame(proxy: ImageProxy) {
        try {
            if (busy) return
            val frame = ImageProxyGray.toFrame(proxy) ?: return
            val gray = frame.gray
            val result = PaperGate.evaluate(gray, frame.saturation)
            lastGate = result
            val timer = autoCapture
            val state = if (autoCaptureMillis > 0L) timer.onFrame(result.passed) else AutoCaptureTimer.off()
            val rotation = proxy.imageInfo.rotationDegrees
            runOnUiThread {
                overlay.update(result, gray.width, gray.height, rotation, state.progress)
                captureButton.isEnabled = result.passed && !busy
                statusText.text = describe(result, state)
            }
            if (state.triggered) runOnUiThread { capture() }
        } catch (error: Exception) {
            runOnUiThread { statusText.text = "ตรวจเฟรมไม่ได้: ${error.message}" }
        } finally {
            proxy.close()
        }
    }

    private fun describe(result: PaperResult?, state: AutoCaptureTimer.State?): String {
        if (result == null) return "เล็งกระดาษให้อยู่ในกรอบ"
        if (result.passed) {
            if (autoCaptureMillis > 0L && state != null && state.remainingMillis > 0L) {
                return String.format(
                    java.util.Locale.US,
                    "พร้อมถ่ายใน %.1f วิ — ถือนิ่ง ๆ",
                    state.remainingMillis / 1000f,
                )
            }
            return String.format(
                java.util.Locale.US,
                "พร้อมถ่าย · คมชัด %.0f · เอียง %.1f°",
                result.metrics.sharpness,
                result.metrics.skewDegrees,
            )
        }
        val labels = result.issues.map { issue ->
            when (issue) {
                PaperIssue.NO_PAPER -> "ไม่พบกระดาษ"
                PaperIssue.TOO_SMALL -> "กระดาษเล็ก/อยู่ไกลไป"
                PaperIssue.EDGE_CUT_OFF -> "ขอบกระดาษหลุดกรอบ — ขยับให้เห็นครบ"
                PaperIssue.SKEWED -> "วางกระดาษให้ตรง"
                PaperIssue.BLURRY -> "ภาพเบลอ — นิ่งขึ้น"
                PaperIssue.GLARE -> "มีแสงสะท้อน"
                PaperIssue.SHADOW -> "มีเงาทับ"
            }
        }
        return String.format(
            java.util.Locale.US,
            "%s (คมชัด %.0f · แสงจ้า %.0f%% · เงา %.0f%%)",
            labels.joinToString(" · "),
            result.metrics.sharpness,
            result.metrics.glareRatio * 100f,
            result.metrics.shadowRatio * 100f,
        )
    }

    private fun capture() {
        if (busy) return
        val capture = imageCapture ?: return
        if (lastGate?.passed != true) {
            statusText.text = describe(lastGate, null)
            return
        }
        busy = true
        autoCapture.reset()
        captureButton.isEnabled = false
        statusText.text = "กำลังอ่านใบเสร็จ..."
        val file = File(cacheDir, "receipt-capture.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(
            options,
            captureExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    processCapture(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    fail("ถ่ายไม่สำเร็จ: ${exception.message}")
                }
            },
        )
    }

    private fun processCapture(file: File) {
        try {
            val bitmap = Bitmaps.decodeJpeg(file.readBytes()) ?: run {
                fail("อ่านไฟล์ภาพไม่ได้")
                return
            }
            val frame = Bitmaps.toFrame(bitmap, Bitmaps.GATE_MAX_SIDE)
            val gray = frame.gray
            val gateOnStill = PaperGate.evaluate(gray, frame.saturation)
            val scaleX = bitmap.width.toFloat() / gray.width.toFloat()
            val scaleY = bitmap.height.toFloat() / gray.height.toFloat()
            val quad = gateOnStill.quad?.scaled(scaleX, scaleY)
            val crop = if (quad != null) Bitmaps.cropToQuad(bitmap, quad) else null
            // Never recycle the source before the fallback downscale has read it.
            val target = crop ?: Bitmaps.downscale(bitmap, Bitmaps.CROP_MAX_SIDE)
            bitmap.recycle()
            val settings = app.settingsStore.load()
            val result = pipeline.process(target, settings)
            target.recycle()
            val intent = Intent(this, ResultActivity::class.java).apply {
                putExtra(ResultActivity.EXTRA_JSON, ReceiptJson.encode(result.receipt))
                putExtra(ResultActivity.EXTRA_SOURCE, result.source)
                putExtra(ResultActivity.EXTRA_NOTE, result.note.orEmpty())
                putExtra(
                    ResultActivity.EXTRA_ISSUES,
                    result.validation.issues.map { it.name }.toTypedArray(),
                )
                putStringArrayListExtra(
                    ResultActivity.EXTRA_NOTES,
                    ArrayList(result.validation.notes),
                )
            }
            runOnUiThread {
                busy = false
                captureButton.isEnabled = true
                autoCapture.reset()
                statusText.text = describe(lastGate, null)
                startActivity(intent)
            }
        } catch (error: Exception) {
            fail("อ่านใบเสร็จล้มเหลว: ${error.message}")
        }
    }

    private fun fail(message: String) {
        busy = false
        autoCapture.reset()
        runOnUiThread {
            captureButton.isEnabled = lastGate?.passed == true
            statusText.text = message
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExecutor.shutdown()
        captureExecutor.shutdown()
    }
}
