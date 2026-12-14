package app.scanwrite

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.scanwrite.databinding.ActivityMainBinding

/**
 * One screen: scan a QR code, tap the card, the link is written, back to the camera.
 *
 * States: SCANNING -> (CONFIRM) -> WAITING_CARD -> WRITING -> WRITTEN -> SCANNING
 *                                                        \-> FAILED -> Retry / Cancel
 * PAUSED = camera turned off with the Camera button.
 */
class MainActivity : AppCompatActivity() {

    enum class State { SCANNING, PAUSED, CONFIRM, WAITING_CARD, WRITING, WRITTEN, FAILED }

    private lateinit var ui: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var feedback: Feedback
    private lateinit var scanner: QrScanner
    private var nfc: NfcAdapter? = null
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var state = State.SCANNING
    @Volatile private var pendingUrl: String? = null

    /** A code we just handled; ignored until it has been out of view for a moment. */
    private var ignoredCode: String? = null
    private var ignoredLastSeen = 0L
    private var lastWarnedText: String? = null

    private val zoomSteps = floatArrayOf(1f, 2f, 3f)

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else showStatus("Camera permission is needed. Tap here to allow it.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        // Android 15 draws apps under the status and navigation bars: keep our UI clear of them.
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = Prefs(this)
        feedback = Feedback(this)
        nfc = NfcAdapter.getDefaultAdapter(this)
        scanner = QrScanner(this, ui.preview, ::onFrame)

        ui.confirmFirst.isChecked = prefs.confirmFirst
        ui.confirmFirst.setOnCheckedChangeListener { _, on -> prefs.confirmFirst = on }
        ui.cameraBtn.setOnClickListener { toggleCamera() }
        ui.lensBtn.setOnClickListener { nextLens() }
        ui.zoomBtn.setOnClickListener { nextZoom() }
        ui.nfcBanner.setOnClickListener { startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
        ui.status.setOnClickListener { if (!hasCameraPermission()) requestCameraOrOpenSettings() }
        updateCount()
        updateCameraButtons()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (state) {
                    State.SCANNING, State.PAUSED -> finish()
                    State.WRITING -> Unit
                    else -> backToScanning()
                }
            }
        })
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        resumed = true
        checkNfc()
        holdNfc()
        if (state == State.SCANNING) startCamera()
        CrashLog.takeLast(this)?.let { showStatus("Last time the app stopped:\n$it") }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) holdNfc()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        try { nfc?.disableReaderMode(this) } catch (_: Exception) {}
        try { nfc?.disableForegroundDispatch(this) } catch (_: Exception) {}
        scanner.stop()
    }

    /**
     * Keep every card tap for this app, so Android's own "New tag scanned" screen never takes it.
     * Two layers: reader mode (main), plus foreground dispatch as a fallback in case the phone
     * drops reader mode (seen on Samsung while the camera opens/closes). Safe to call repeatedly.
     */
    private fun holdNfc() {
        val adapter = nfc ?: return
        if (!resumed || !adapter.isEnabled) return
        try {
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getActivity(
                this, 0,
                Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags
            )
            adapter.enableForegroundDispatch(this, pi, null, null)
        } catch (_: Exception) {}
        try {
            adapter.enableReaderMode(
                this, ::onTag,
                NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                    NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or
                    NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250) }
            )
        } catch (_: Exception) {}
    }

    /** Fallback path: a card that came through foreground dispatch instead of reader mode. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val tag: Tag? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        }
        if (tag != null) Thread { onTag(tag) }.start()
        holdNfc()
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        scanner.close()
        feedback.release()
    }

    // ---------- Camera ----------

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        if (!hasCameraPermission()) {
            askCamera.launch(Manifest.permission.CAMERA)
            return
        }
        scanner.start(prefs.lensIndex, prefs.zoom)
        ui.aim.visibility = View.VISIBLE
        showStatus("Point the camera at a QR code")
    }

    private fun requestCameraOrOpenSettings() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            askCamera.launch(Manifest.permission.CAMERA)
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    private fun toggleCamera() {
        if (state == State.PAUSED) {
            state = State.SCANNING
            startCamera()
        } else if (state == State.SCANNING) {
            state = State.PAUSED
            scanner.stop()
            ui.aim.visibility = View.INVISIBLE
            showStatus("Camera is off")
        }
        updateCameraButtons()
    }

    private fun nextLens() {
        prefs.lensIndex = (prefs.lensIndex + 1) % scanner.backCameraCount.coerceAtLeast(1)
        if (state == State.SCANNING) scanner.start(prefs.lensIndex, prefs.zoom)
        updateCameraButtons()
    }

    private fun nextZoom() {
        val i = zoomSteps.indexOfFirst { it == prefs.zoom }
        prefs.zoom = zoomSteps[(i + 1) % zoomSteps.size]
        scanner.setZoom(prefs.zoom)
        updateCameraButtons()
    }

    private fun updateCameraButtons() {
        ui.cameraBtn.text = if (state == State.PAUSED) "Camera on" else "Camera off"
        ui.lensBtn.text = "Lens ${prefs.lensIndex + 1}"
        ui.zoomBtn.text = "${prefs.zoom.toInt()}×"
    }

    /** Every analysed frame, with the QR texts in view. */
    private fun onFrame(codes: List<String>) {
        val now = SystemClock.elapsedRealtime()
        val ignored = ignoredCode
        if (ignored != null) {
            if (ignored in codes) ignoredLastSeen = now
            else if (now - ignoredLastSeen > 1000) ignoredCode = null
        }
        if (state != State.SCANNING) return

        val code = codes.firstOrNull { it != ignoredCode } ?: return
        val url = Links.fromQr(code)
        if (url == null) {
            if (code != lastWarnedText) {
                lastWarnedText = code
                feedback.tick()
                showStatus("This QR code has no link:\n${code.take(80)}")
                main.postDelayed({ if (state == State.SCANNING) showStatus("Point the camera at a QR code") }, 2500)
            }
            return
        }
        ignoredCode = code
        ignoredLastSeen = now
        if (prefs.confirmFirst) showConfirm(url) else waitForCard(url)
    }

    // ---------- Write flow ----------

    private fun showConfirm(url: String) {
        state = State.CONFIRM
        pendingUrl = url
        scanner.stop()
        showPanel("🔗", "Write this link?", url, "",
            primary = "Write" to { waitForCard(url) },
            secondary = "Skip" to { backToScanning() })
    }

    private fun waitForCard(url: String) {
        pendingUrl = url
        state = State.WAITING_CARD
        scanner.stop() // camera off while writing, back on after
        holdNfc()
        main.postDelayed({ if (state == State.WAITING_CARD) holdNfc() }, 400)
        feedback.tick()
        showPanel("📶", "Tap your card", url, "Hold the card flat on the back of the phone",
            primary = null,
            secondary = "Cancel" to { backToScanning() })
    }

    /** NFC reader thread. */
    private fun onTag(tag: Tag) {
        val url: String
        synchronized(this) {
            if (state != State.WAITING_CARD) return
            url = pendingUrl ?: return
            state = State.WRITING
        }
        main.post { showPanel("⏳", "Writing…", url, "Keep the card still", null, null) }

        when (val result = NfcWriter.write(tag, url)) {
            is NfcWriter.Result.Ok -> main.post { onWritten(url) }
            is NfcWriter.Result.Failed -> main.post { onFailed(url, result.reason) }
        }
    }

    private fun onWritten(url: String) {
        state = State.WRITTEN
        prefs.writtenCount += 1
        updateCount()
        feedback.success()
        showPanel("✅", "Written", url, "", null, null)
        ui.panel.setBackgroundColor(0xF21B5E20.toInt())
        // Keep holding NFC for a moment so the card isn't read again, then back to the camera.
        main.postDelayed({ if (state == State.WRITTEN) backToScanning() }, 1500)
    }

    private fun onFailed(url: String, reason: String) {
        state = State.FAILED
        feedback.error()
        showPanel("❌", "Write failed", url, reason,
            primary = "Retry" to { waitForCard(url) },
            secondary = "Cancel" to { backToScanning() })
    }

    private fun backToScanning() {
        pendingUrl = null
        ui.panel.visibility = View.GONE
        state = State.SCANNING
        updateCameraButtons()
        startCamera()
        main.postDelayed({ holdNfc() }, 400)
    }

    // ---------- UI helpers ----------

    private fun showPanel(
        icon: String,
        title: String,
        url: String,
        detail: String,
        primary: Pair<String, () -> Unit>?,
        secondary: Pair<String, () -> Unit>?,
    ) {
        ui.panel.setBackgroundColor(0xF2101418.toInt())
        ui.panel.visibility = View.VISIBLE
        ui.panelIcon.text = icon
        ui.panelTitle.text = title
        ui.panelUrl.text = url
        ui.panelDetail.text = detail
        ui.panelDetail.visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
        bindButton(ui.primaryBtn, primary)
        bindButton(ui.secondaryBtn, secondary)
    }

    private fun bindButton(button: android.widget.Button, action: Pair<String, () -> Unit>?) {
        if (action == null) {
            button.visibility = View.GONE
            button.setOnClickListener(null)
        } else {
            button.visibility = View.VISIBLE
            button.text = action.first
            button.setOnClickListener { action.second() }
        }
    }

    private fun showStatus(text: String) {
        ui.status.text = text
    }

    private fun updateCount() {
        ui.count.text = "Written: ${prefs.writtenCount}"
    }

    private fun checkNfc() {
        val adapter = nfc
        when {
            adapter == null -> {
                ui.nfcBanner.text = "This phone has no NFC, so cards can't be written."
                ui.nfcBanner.visibility = View.VISIBLE
            }
            !adapter.isEnabled -> {
                ui.nfcBanner.text = "NFC is off. Tap here to turn it on."
                ui.nfcBanner.visibility = View.VISIBLE
            }
            else -> ui.nfcBanner.visibility = View.GONE
        }
    }
}
