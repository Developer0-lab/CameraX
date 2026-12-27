package com.developer0.claritycamera

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var focusRing: FocusRing
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var shutterSound: MediaActionSound
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null
    private var frontCamera = false
    private var lastSavedUri: Uri? = null
    private var faceAssistEnabled = true
    private var shutterSoundEnabled = true
    private var lastFaceStatusAt = 0L
    private var detector: FaceDetector? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.CAMERA] == true &&
            (Build.VERSION.SDK_INT > Build.VERSION_CODES.P || results[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true)
        if (granted) startCamera() else {
            statusText.text = "Camera permission is required"
            Toast.makeText(this, "Allow camera access to use Clarity Camera", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("clarity_settings", MODE_PRIVATE)
        shutterSoundEnabled = prefs.getBoolean("shutter_sound", true)
        faceAssistEnabled = prefs.getBoolean("face_assist", true)
        cameraExecutor = Executors.newSingleThreadExecutor()
        shutterSound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }
        detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .build()
        )
        buildInterface()
        if (hasRequiredPermissions()) startCamera() else requestRequiredPermissions()
    }

    private fun buildInterface() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF050609.toInt()) }
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            setBackgroundColor(0xFF101216.toInt())
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        focusRing = FocusRing(this)
        root.addView(focusRing, FrameLayout.LayoutParams(-1, -1))
        previewView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                focusAt(event.x, event.y)
                true
            } else true
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(12))
            background = gradient(0xDD080A0E.toInt(), 0x00080A0E, 0)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(this).apply {
            text = "CLARITY"
            textSize = 18f
            letterSpacing = 0.16f
            setTextColor(0xFFE0BD76.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val spacer = View(this)
        val settings = pillButton("⚙  SETTINGS") { showSettings() }
        topRow.addView(brand)
        topRow.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        topRow.addView(settings)
        statusText = TextView(this).apply {
            text = "Starting camera…"
            textSize = 11f
            letterSpacing = 0.04f
            setTextColor(0xFFE7E8EA.toInt())
            setPadding(0, dp(8), 0, 0)
        }
        top.addView(topRow)
        top.addView(statusText)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(18), dp(18), dp(22))
            background = gradient(0x00080A0E, 0xF2080A0E.toInt(), 0)
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val gallery = controlButton("▧", "GALLERY") { openGallery() }
        val shutter = TextView(this).apply {
            text = ""
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFE1BD76.toInt())
                setStroke(dp(5), 0x55FFFFFF)
            }
            elevation = dp(5).toFloat()
            contentDescription = "Take photo"
            setOnClickListener { takePhoto(this) }
        }
        val flip = controlButton("⟳", "FLIP") {
            frontCamera = !frontCamera
            startCamera()
        }
        controls.addView(gallery, LinearLayout.LayoutParams(0, dp(76), 1f))
        controls.addView(shutter, LinearLayout.LayoutParams(dp(72), dp(72)))
        controls.addView(flip, LinearLayout.LayoutParams(0, dp(76), 1f))
        val hint = TextView(this).apply {
            text = "TAP ANYWHERE TO FOCUS     •     MANUAL SHUTTER"
            textSize = 9f
            letterSpacing = 0.10f
            gravity = Gravity.CENTER
            setTextColor(0xFFBFC2C7.toInt())
            setPadding(0, dp(13), 0, 0)
        }
        bottom.addView(controls)
        bottom.addView(hint)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun controlButton(symbol: String, label: String, action: () -> Unit): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setOnClickListener { action() }
            isClickable = true
        }
        val icon = TextView(this).apply {
            text = symbol
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(0xFFF5F1E8.toInt())
        }
        val caption = TextView(this).apply {
            text = label
            textSize = 9f
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setTextColor(0xFFC8C9CC.toInt())
        }
        wrapper.addView(icon)
        wrapper.addView(caption)
        return wrapper
    }

    private fun pillButton(label: String, action: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 10f
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            setTextColor(0xFFE9D5A9.toInt())
            setPadding(dp(13), dp(9), dp(13), dp(9))
            background = GradientDrawable().apply {
                setColor(0x33232323)
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), 0x66D7B56D)
            }
            setOnClickListener { action() }
        }

    private fun showSettings() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(4))
        }
        val sound = CheckBox(this).apply {
            text = "Shutter sound"
            isChecked = shutterSoundEnabled
            setTextColor(0xFF202124.toInt())
            textSize = 15f
        }
        val face = CheckBox(this).apply {
            text = "Offline face assist"
            isChecked = faceAssistEnabled
            setTextColor(0xFF202124.toInt())
            textSize = 15f
        }
        content.addView(sound)
        content.addView(face)
        AlertDialog.Builder(this)
            .setTitle("Camera settings")
            .setView(content)
            .setPositiveButton("SAVE") { _, _ ->
                shutterSoundEnabled = sound.isChecked
                faceAssistEnabled = face.isChecked
                getSharedPreferences("clarity_settings", MODE_PRIVATE).edit()
                    .putBoolean("shutter_sound", shutterSoundEnabled)
                    .putBoolean("face_assist", faceAssistEnabled)
                    .apply()
                statusText.text = if (faceAssistEnabled) "Face assist enabled" else "Tap screen to focus"
                startCamera()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun gradient(topColor: Int, bottomColor: Int, radius: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topColor, bottomColor)).apply {
            cornerRadius = dp(radius).toFloat()
        }

    private fun hasRequiredPermissions(): Boolean {
        val cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val storageGranted = Build.VERSION.SDK_INT > Build.VERSION_CODES.P ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        return cameraGranted && storageGranted
    }

    private fun requestRequiredPermissions() {
        val permissions = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else arrayOf(Manifest.permission.CAMERA)
        permissionLauncher.launch(permissions)
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                if (!provider.hasCamera(selector)) {
                    frontCamera = false
                    statusText.text = "Selected camera unavailable"
                    return@addListener
                }
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setJpegQuality(95)
                    .build()

                val useAnalysis = faceAssistEnabled && !frontCamera
                val analysis = if (useAnalysis) ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(android.util.Size(640, 480))
                    .build() else null

                analysis?.setAnalyzer(cameraExecutor) { proxy ->
                    val mediaImage = proxy.image
                    if (mediaImage == null) {
                        proxy.close()
                    } else {
                        val input = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
                        detector?.process(input)
                            ?.addOnSuccessListener { faces ->
                                val now = System.currentTimeMillis()
                                if (now - lastFaceStatusAt > 1500L) {
                                    lastFaceStatusAt = now
                                    runOnUiThread {
                                        if (faces.isNotEmpty()) statusText.text = "Face detected  •  Tap to refine focus"
                                        else statusText.text = "Live preview  •  Face assist ready"
                                    }
                                }
                            }
                            ?.addOnCompleteListener { proxy.close() } ?: proxy.close()
                    }
                }

                provider.unbindAll()
                camera = if (analysis != null) {
                    provider.bindToLifecycle(this, selector, preview, imageCapture, analysis)
                } else {
                    provider.bindToLifecycle(this, selector, preview, imageCapture)
                }
                statusText.text = "Live camera preview"
            } catch (e: Exception) {
                statusText.text = "Unable to start camera preview"
                Toast.makeText(this, e.localizedMessage ?: "Camera error", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun focusAt(x: Float, y: Float) {
        if (previewView.width <= 0 || previewView.height <= 0) return
        focusRing.showAt(x, y)
        try {
            val point = previewView.meteringPointFactory.createPoint(x, y)
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
            camera?.cameraControl?.startFocusAndMetering(action)
                ?.addListener({
                    runOnUiThread { focusRing.setFocused(true) }
                }, ContextCompat.getMainExecutor(this))
        } catch (_: Exception) {
            statusText.text = "Tap focus unavailable on this camera"
        }
    }

    private fun takePhoto(button: View) {
        val capture = imageCapture ?: return
        button.isEnabled = false
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "CLARITY_$stamp.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ClarityCamera")
            }
        }
        val options = ImageCapture.OutputFileOptions.Builder(
            contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ).build()
        capture.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    lastSavedUri = output.savedUri
                    if (shutterSoundEnabled) shutterSound.play(MediaActionSound.SHUTTER_CLICK)
                    button.isEnabled = true
                    Toast.makeText(this@MainActivity, "Photo saved to Pictures/ClarityCamera", Toast.LENGTH_SHORT).show()
                }
                override fun onError(exception: ImageCaptureException) {
                    button.isEnabled = true
                    Toast.makeText(this@MainActivity, "Capture failed: ${exception.message}", Toast.LENGTH_LONG).show()
                }
            })
    }

    private fun openGallery() {
        try {
            startActivity(Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
        } catch (_: Exception) {
            val uri = lastSavedUri
            if (uri != null) startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            else Toast.makeText(this, "No gallery app found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        detector?.close()
        shutterSound.release()
    }

    private class FocusRing(context: android.content.Context) : View(context) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFD978.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * resources.displayMetrics.density
        }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFD978.toInt()
            strokeWidth = 2.2f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
        }
        private var cx = 0f
        private var cy = 0f
        private var visibleUntil = 0L
        private var focused = false

        fun showAt(x: Float, y: Float) {
            cx = x
            cy = y
            focused = false
            visibleUntil = System.currentTimeMillis() + 1600L
            visibility = VISIBLE
            invalidate()
            postDelayed({ if (System.currentTimeMillis() >= visibleUntil) visibility = INVISIBLE }, 1700L)
        }

        fun setFocused(value: Boolean) {
            focused = value
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (visibility != VISIBLE) return
            val d = 34f * resources.displayMetrics.density
            ringPaint.color = if (focused) 0xFF75E0A1.toInt() else 0xFFFFD978.toInt()
            tickPaint.color = ringPaint.color
            canvas.drawCircle(cx, cy, d, ringPaint)
            val inset = d * 0.72f
            val outer = d * 1.22f
            canvas.drawLine(cx - outer, cy, cx - inset, cy, tickPaint)
            canvas.drawLine(cx + inset, cy, cx + outer, cy, tickPaint)
            canvas.drawLine(cx, cy - outer, cx, cy - inset, tickPaint)
            canvas.drawLine(cx, cy + inset, cx, cy + outer, tickPaint)
        }
    }
}
