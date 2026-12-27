package com.developer0.claritycamera

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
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
    private lateinit var captureButton: TextView
    private lateinit var switchButton: TextView
    private lateinit var faceOverlay: FaceOverlay
    private lateinit var cameraExecutor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null
    private var frontCamera = false
    private var lastSavedUri: Uri? = null
    private var lastMeteringAt = 0L
    private var faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .build()
    )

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
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildInterface()
        if (hasRequiredPermissions()) {
            startCamera()
        } else {
            requestRequiredPermissions()
        }
    }

    private fun buildInterface() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF08090C.toInt()) }
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        faceOverlay = FaceOverlay(this)
        root.addView(faceOverlay, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(12))
            setBackgroundColor(0x6608090C)
        }
        val brand = TextView(this).apply {
            text = "CLARITY  /  CAMERA"
            textSize = 13f
            letterSpacing = 0.18f
            setTextColor(0xFFD7B56D.toInt())
        }
        statusText = TextView(this).apply {
            text = "Preparing camera…"
            textSize = 12f
            setTextColor(0xFFE7E7E7.toInt())
            setPadding(0, dp(7), 0, 0)
        }
        top.addView(brand)
        top.addView(statusText)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(18), dp(20), dp(26))
            setBackgroundColor(0x9908090C.toInt())
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val galleryButton = controlText("GALLERY", 12f) {
            openLastPhoto()
        }
        switchButton = controlText("FLIP", 12f) {
            frontCamera = !frontCamera
            startCamera()
        }
        captureButton = TextView(this).apply {
            text = "●"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(0xFFD7B56D.toInt())
            setPadding(dp(20), 0, dp(20), 0)
            setOnClickListener { takePhoto() }
            contentDescription = "Take photo"
        }
        controls.addView(galleryButton, LinearLayout.LayoutParams(0, dp(58), 1f))
        controls.addView(captureButton, LinearLayout.LayoutParams(dp(100), dp(64)))
        controls.addView(switchButton, LinearLayout.LayoutParams(0, dp(58), 1f))
        val hint = TextView(this).apply {
            text = "MANUAL SHUTTER     •     OFFLINE FACE ASSIST"
            textSize = 9f
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setTextColor(0xFFB6B6B6.toInt())
            setPadding(0, dp(10), 0, 0)
        }
        bottom.addView(controls)
        bottom.addView(hint)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun controlText(label: String, size: Float, action: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = size
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setTextColor(0xFFF2F2F2.toInt())
            setOnClickListener { action() }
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
                    .build()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(android.util.Size(640, 480))
                    .build()
                analysis.setAnalyzer(cameraExecutor) { proxy ->
                    val mediaImage = proxy.image
                    if (mediaImage == null) {
                        proxy.close()
                    } else {
                        val input = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
                        faceDetector.process(input)
                            .addOnSuccessListener { faces ->
                                runOnUiThread {
                                    faceOverlay.faceCount = faces.size
                                    faceOverlay.invalidate()
                                    if (faces.isNotEmpty()) meterOnFace(faces[0].boundingBox, proxy.width, proxy.height)
                                    statusText.text = if (faces.isEmpty()) "Ready  •  Offline face assist active" else
                                        "Face detected  •  Exposure and focus priority"
                                }
                            }
                            .addOnFailureListener {
                                runOnUiThread { statusText.text = "Camera ready  •  Face assist unavailable" }
                            }
                            .addOnCompleteListener { proxy.close() }
                    }
                }
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, preview, imageCapture, analysis)
                statusText.text = "Ready  •  Offline face assist active"
            } catch (e: Exception) {
                statusText.text = "Unable to start camera"
                Toast.makeText(this, e.localizedMessage ?: "Camera error", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun meterOnFace(box: Rect, imageWidth: Int, imageHeight: Int) {
        val now = System.currentTimeMillis()
        if (now - lastMeteringAt < 1300L || previewView.width == 0 || previewView.height == 0) return
        lastMeteringAt = now
        val x = (box.exactCenterX() / imageWidth.toFloat()).coerceIn(0.08f, 0.92f) * previewView.width
        val y = (box.exactCenterY() / imageHeight.toFloat()).coerceIn(0.08f, 0.92f) * previewView.height
        try {
            val point = previewView.meteringPointFactory.createPoint(x, y)
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            ).setAutoCancelDuration(2, TimeUnit.SECONDS).build()
            camera?.cameraControl?.startFocusAndMetering(action)
            val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange
            if (range != null && range.contains(1)) {
                camera?.cameraControl?.setExposureCompensationIndex(1)
            }
        } catch (_: Exception) {
            // Some camera implementations do not expose face-region metering.
        }
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        captureButton.isEnabled = false
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "CLARITY_$stamp.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ClarityCamera")
            }
        }
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val options = ImageCapture.OutputFileOptions.Builder(contentResolver, collection, values).build()
        capture.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    lastSavedUri = output.savedUri
                    captureButton.isEnabled = true
                    Toast.makeText(this@MainActivity, "Photo saved to Pictures/ClarityCamera", Toast.LENGTH_SHORT).show()
                }
                override fun onError(exception: ImageCaptureException) {
                    captureButton.isEnabled = true
                    Toast.makeText(this@MainActivity, "Capture failed: ${exception.message}", Toast.LENGTH_LONG).show()
                }
            })
    }

    private fun openLastPhoto() {
        try {
            startActivity(Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
        } catch (_: Exception) {
            val uri = lastSavedUri
            if (uri != null) {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } else {
                Toast.makeText(this, "No gallery app found", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        faceDetector.close()
    }

    private class FaceOverlay(context: android.content.Context) : View(context) {
        var faceCount: Int = 0
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFD7B56D.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f * resources.displayMetrics.density
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (faceCount > 0) {
                val w = width * 0.42f
                val h = height * 0.34f
                val cx = width / 2f
                val cy = height * 0.43f
                canvas.drawRoundRect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2, 18f, 18f, paint)
            }
        }
    }
}
