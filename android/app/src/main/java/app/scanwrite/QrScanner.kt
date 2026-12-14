package app.scanwrite

import android.graphics.RectF
import android.util.Size
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode

/**
 * Camera preview + continuous QR decoding (CameraX + ML Kit, on-device).
 *
 * Barcode positions come back in [previewView] coordinates, so we can tell whether a code
 * sits inside the on-screen aim box. [onFrame] runs on the UI thread for every analysed frame
 * with all QR texts in view and the ones whose centre is inside [aimBox].
 * Tap to focus and pinch to zoom come with the camera controller.
 */
class QrScanner(
    private val activity: AppCompatActivity,
    private val previewView: PreviewView,
    private val aimBox: () -> RectF?,
    private val onFrame: (all: List<String>, inBox: List<String>) -> Unit,
) {
    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    )
    private val mainExecutor = ContextCompat.getMainExecutor(activity)
    private val controller = LifecycleCameraController(activity)

    var running = false
        private set

    init {
        // First back camera = the main lens, which focuses close (the wide lens often can't).
        controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        controller.imageAnalysisResolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            ).build()
        controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        controller.setImageAnalysisAnalyzer(
            mainExecutor,
            MlKitAnalyzer(listOf(scanner), ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, mainExecutor) { result ->
                if (running) {
                    val codes = result.getValue(scanner).orEmpty()
                    val box = aimBox()
                    val all = codes.mapNotNull { it.rawValue }
                    val inBox = codes.filter { code ->
                        val r = code.boundingBox
                        r != null && (box == null || box.contains(r.exactCenterX(), r.exactCenterY()))
                    }.mapNotNull { it.rawValue }
                    onFrame(all, inBox)
                }
            }
        )
        previewView.controller = controller
    }

    fun start() {
        running = true
        controller.bindToLifecycle(activity)
    }

    fun stop() {
        running = false
        controller.unbind()
    }

    fun close() {
        stop()
        controller.clearImageAnalysisAnalyzer()
        scanner.close()
    }
}
