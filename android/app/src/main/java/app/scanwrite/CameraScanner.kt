package app.scanwrite

import android.graphics.Rect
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
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Camera preview + continuous recognition (CameraX + ML Kit, on-device, offline).
 *
 * Two modes: QR codes, or text (OCR) for the ISIC card number. Positions come back in
 * [previewView] coordinates, so only things whose centre is inside [aimBox] count.
 * [onFrame] runs on the UI thread for every analysed frame with everything recognised
 * in view ([all]) and what is inside the box ([inBox]): QR texts, or lines of text.
 * Tap to focus and pinch to zoom come with the camera controller.
 */
class CameraScanner(
    private val activity: AppCompatActivity,
    private val previewView: PreviewView,
    private val aimBox: () -> RectF?,
    private val onFrame: (mode: Mode, all: List<String>, inBox: List<String>) -> Unit,
) {
    enum class Mode { QR, TEXT }

    private val qr = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    )
    private val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val mainExecutor = ContextCompat.getMainExecutor(activity)
    private val controller = LifecycleCameraController(activity)

    var mode = Mode.QR
        set(value) {
            field = value
            setAnalyzer()
        }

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
        setAnalyzer()
        previewView.controller = controller
    }

    private fun setAnalyzer() {
        val current = mode
        val detector = if (current == Mode.QR) qr else ocr
        controller.clearImageAnalysisAnalyzer()
        controller.setImageAnalysisAnalyzer(
            mainExecutor,
            MlKitAnalyzer(listOf(detector), ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, mainExecutor) { result ->
                if (running && mode == current) {
                    // pairs of (text, position on screen)
                    val found: List<Pair<String, Rect?>> = if (current == Mode.QR) {
                        result.getValue(qr).orEmpty().mapNotNull { b -> b.rawValue?.let { it to b.boundingBox } }
                    } else {
                        result.getValue(ocr)?.textBlocks.orEmpty()
                            .flatMap { it.lines }
                            .map { it.text to it.boundingBox }
                    }
                    val box = aimBox()
                    val inBox = found.filter { (_, r) ->
                        r != null && (box == null || box.contains(r.exactCenterX(), r.exactCenterY()))
                    }.map { it.first }
                    onFrame(current, found.map { it.first }, inBox)
                }
            }
        )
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
        qr.close()
        ocr.close()
    }
}
