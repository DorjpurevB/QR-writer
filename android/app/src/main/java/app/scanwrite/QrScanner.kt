package app.scanwrite

import android.annotation.SuppressLint
import android.util.Size
import android.view.MotionEvent
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/**
 * Camera preview + continuous QR decoding (CameraX + ML Kit, on-device).
 * [onFrame] is called on the UI thread for every analysed frame with the QR texts in view
 * (empty list when none), so the caller can tell when a code has left the camera.
 */
class QrScanner(
    private val activity: AppCompatActivity,
    private val previewView: PreviewView,
    private val onFrame: (List<String>) -> Unit,
) {
    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    )
    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null

    var backCameraCount = 1
        private set
    var running = false
        private set

    init {
        enableTapToFocus()
    }

    /** Starts (or restarts) the camera on back lens [lensIndex] at [zoom]. */
    fun start(lensIndex: Int, zoom: Float) {
        running = true
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            provider = future.get()
            if (running) bind(lensIndex, zoom)
        }, ContextCompat.getMainExecutor(activity))
    }

    fun stop() {
        running = false
        provider?.unbindAll()
        camera = null
    }

    fun setZoom(zoom: Float) {
        val cam = camera ?: return
        val max = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
        cam.cameraControl.setZoomRatio(zoom.coerceIn(1f, max))
    }

    fun close() {
        stop()
        scanner.close()
        executor.shutdown()
    }

    private fun bind(lensIndex: Int, zoom: Float) {
        val p = provider ?: return
        p.unbindAll()

        // Back cameras in the phone's own order; the first is normally the main lens,
        // which focuses close (the wide lens often can't focus on a small QR code).
        val backs = CameraSelector.DEFAULT_BACK_CAMERA.filter(p.availableCameraInfos)
        backCameraCount = backs.size.coerceAtLeast(1)
        val selector = if (backs.isEmpty()) CameraSelector.DEFAULT_BACK_CAMERA
        else backs[lensIndex.mod(backs.size)].cameraSelector

        val preview = Preview.Builder().build()
        preview.setSurfaceProvider(previewView.surfaceProvider)

        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1920, 1080),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                        )
                    ).build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { analyze(it) }

        camera = try {
            p.bindToLifecycle(activity, selector, preview, analysis)
        } catch (e: Exception) {
            p.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }
        setZoom(zoom)
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null) {
            proxy.close()
            return
        }
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        scanner.process(image)
            .addOnSuccessListener { codes ->
                if (running) onFrame(codes.mapNotNull { it.rawValue })
            }
            .addOnCompleteListener { proxy.close() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun enableTapToFocus() {
        previewView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                val cam = camera
                if (cam != null) {
                    val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                    cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                }
            }
            true
        }
    }
}
