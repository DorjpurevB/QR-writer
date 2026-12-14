package app.scanwrite

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.RectF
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
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.scanwrite.databinding.ActivityMainBinding

/**
 * One screen: scan a QR code, tap the card, the link is written, back to the camera.
 *
 * States: SCANNING -> WAITING_CARD -> WRITING -> WRITTEN -> SCANNING
 *                                           \-> FAILED -> Retry / Cancel
 * Only things inside the on-screen box are scanned. Bottom buttons switch between
 * QR codes and the ISIC card number (OCR).
 */
class MainActivity : AppCompatActivity() {

    enum class State { SCANNING, WAITING_CARD, WRITING, WRITTEN, FAILED, TOOL, TOOL_BUSY, TOOL_DONE }

    private lateinit var ui: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var feedback: Feedback
    private lateinit var scanner: CameraScanner
    private var nfc: NfcAdapter? = null
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var state = State.SCANNING
    @Volatile private var pendingUrl: String? = null
    /** Menu tool waiting for a card (read / erase / format), in state TOOL. */
    @Volatile private var toolAction: NfcTools.Action? = null

    /** A code we just handled; ignored until it has been out of view for a moment. */
    private var ignoredCode: String? = null
    private var ignoredLastSeen = 0L
    private var lastWarnedText: String? = null
    /** ISIC number seen in the previous frame: a number must show up twice in a row to count. */
    private var isicCandidate: String? = null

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
        scanner = CameraScanner(this, ui.preview, ::aimBoxInPreview, ::onFrame)
        ui.modeQr.setOnClickListener { setMode(CameraScanner.Mode.QR) }
        ui.modeIsic.setOnClickListener { setMode(CameraScanner.Mode.TEXT) }
        ui.menuBtn.setOnClickListener { showMenu() }
        showModeButtons()

        ui.nfcBanner.setOnClickListener { startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
        ui.status.setOnClickListener { if (!hasCameraPermission()) requestCameraOrOpenSettings() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (state) {
                    State.SCANNING -> finish()
                    State.WRITING, State.TOOL_BUSY -> Unit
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
        scanner.start()
        ui.aim.visibility = View.VISIBLE
        showStatus(idleText())
    }

    private fun requestCameraOrOpenSettings() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            askCamera.launch(Manifest.permission.CAMERA)
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    // ---------- Mode: QR code or ISIC number ----------

    private fun setMode(mode: CameraScanner.Mode) {
        if (scanner.mode == mode) return
        scanner.mode = mode
        ignoredCode = null
        isicCandidate = null
        lastWarnedText = null
        showModeButtons()
        if (state == State.SCANNING) showStatus(idleText())
    }

    private fun showModeButtons() {
        val qr = scanner.mode == CameraScanner.Mode.QR
        val on = ColorStateList.valueOf(0xFF1E88E5.toInt())
        val off = ColorStateList.valueOf(0xFF424242.toInt())
        ui.modeQr.backgroundTintList = if (qr) on else off
        ui.modeIsic.backgroundTintList = if (qr) off else on
        // Square box for QR codes, a wide strip for the card number line.
        val d = resources.displayMetrics.density
        val lp = ui.aim.layoutParams
        lp.width = ((if (qr) 240 else 320) * d).toInt()
        lp.height = ((if (qr) 240 else 90) * d).toInt()
        ui.aim.layoutParams = lp
    }

    private fun idleText() =
        if (scanner.mode == CameraScanner.Mode.QR) "Point the camera at a QR code"
        else "Fit the ISIC card number inside the box"

    /** The aim box, in the camera preview's coordinates. */
    private fun aimBoxInPreview(): RectF? {
        val aim = ui.aim
        if (aim.width == 0) return null
        val x = aim.left - ui.preview.left.toFloat()
        val y = aim.top - ui.preview.top.toFloat()
        return RectF(x, y, x + aim.width, y + aim.height)
    }

    /** Every analysed frame: everything recognised in view, and what is inside the aim box. */
    private fun onFrame(mode: CameraScanner.Mode, all: List<String>, inBox: List<String>) {
        if (mode == CameraScanner.Mode.TEXT) {
            onIsicFrame(all.mapNotNull(Isic::findNumber), inBox.mapNotNull(Isic::findNumber))
            return
        }
        val codes = all
        val now = SystemClock.elapsedRealtime()
        val ignored = ignoredCode
        if (ignored != null) {
            if (ignored in codes) ignoredLastSeen = now
            else if (now - ignoredLastSeen > 1000) ignoredCode = null
        }
        if (state != State.SCANNING) return

        val code = inBox.firstOrNull { it != ignoredCode } ?: return
        val url = Links.fromQr(code)
        if (url == null) {
            if (code != lastWarnedText) {
                lastWarnedText = code
                feedback.tick()
                showStatus("This QR code has no link:\n${code.take(80)}")
                main.postDelayed({ if (state == State.SCANNING) showStatus(idleText()) }, 2500)
            }
            return
        }
        ignoredCode = code
        ignoredLastSeen = now
        waitForCard(url)
    }

    private fun onIsicFrame(numbers: List<String>, inBox: List<String>) {
        val now = SystemClock.elapsedRealtime()
        val ignored = ignoredCode
        if (ignored != null) {
            if (ignored in numbers) ignoredLastSeen = now
            else if (now - ignoredLastSeen > 1000) ignoredCode = null
        }
        if (state != State.SCANNING) return

        val number = inBox.firstOrNull { it != ignoredCode }
        if (number == null || number != isicCandidate) {
            isicCandidate = number // must be read the same way twice in a row
            return
        }
        isicCandidate = null
        ignoredCode = number
        ignoredLastSeen = now
        waitForCard(Isic.linkFor(number))
    }

    // ---------- Write flow ----------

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
        var url: String? = null
        var tool: NfcTools.Action? = null
        synchronized(this) {
            if (state == State.TOOL) {
                tool = toolAction ?: return
                state = State.TOOL_BUSY
            } else {
                if (state != State.WAITING_CARD) return
                url = pendingUrl ?: return
                state = State.WRITING
            }
        }
        tool?.let { runTool(it, tag); return }
        val link = url ?: return
        writeLink(link, tag)
    }

    /** NFC reader thread. */
    private fun writeLink(url: String, tag: Tag) {
        main.post { showPanel("⏳", "Writing…", url, "Keep the card still", null, null) }

        when (val result = NfcWriter.write(tag, url)) {
            is NfcWriter.Result.Ok -> main.post { onWritten(url) }
            is NfcWriter.Result.Failed -> main.post { onFailed(url, result.reason) }
        }
    }

    private fun onWritten(url: String) {
        state = State.WRITTEN
        prefs.writtenCount += 1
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

    // ---------- Menu tools: read / erase / format (like NFC Tools) ----------

    private fun showMenu() {
        val popup = PopupMenu(this, ui.menuBtn)
        NfcTools.Action.entries.forEachIndexed { i, a -> popup.menu.add(0, i, i, a.title) }
        popup.setOnMenuItemClickListener { item ->
            startTool(NfcTools.Action.entries[item.itemId])
            true
        }
        popup.show()
    }

    private fun startTool(action: NfcTools.Action) {
        toolAction = action
        pendingUrl = null
        state = State.TOOL
        scanner.stop()
        holdNfc()
        main.postDelayed({ if (state == State.TOOL) holdNfc() }, 400)
        val detail = if (action == NfcTools.Action.READ) "Hold the card flat on the back of the phone"
        else "Everything on the card will be deleted. Hold it still until it's done."
        showPanel("📶", action.prompt, "", detail, null, "Cancel" to { backToScanning() })
    }

    /** NFC reader thread (called from onTag). */
    private fun runTool(action: NfcTools.Action, tag: Tag) {
        main.post { showPanel("⏳", "${action.title}…", "", "Keep the card still", null, null) }
        try {
            val text = NfcTools.run(action, tag)
            main.post { onToolDone(action, text) }
        } catch (e: Exception) {
            val reason = when (e) {
                is android.nfc.TagLostException -> "The card moved away too soon. Hold it still and try again."
                else -> e.message ?: e.javaClass.simpleName
            }
            main.post { onToolFailed(action, reason) }
        }
    }

    private fun onToolDone(action: NfcTools.Action, text: String) {
        state = State.TOOL_DONE
        feedback.success()
        val again = (if (action == NfcTools.Action.READ) "Read another" else "Another card") to { startTool(action) }
        if (action == NfcTools.Action.READ) {
            showPanel("💳", action.done, "", "", again, "Close" to { backToScanning() }, info = text)
        } else {
            showPanel("✅", action.done, "", text, again, "Close" to { backToScanning() })
        }
    }

    private fun onToolFailed(action: NfcTools.Action, reason: String) {
        state = State.TOOL_DONE
        feedback.error()
        showPanel("❌", "${action.title} failed", "", reason,
            "Retry" to { startTool(action) }, "Close" to { backToScanning() })
    }

    private fun backToScanning() {
        toolAction = null
        pendingUrl = null
        ui.panel.visibility = View.GONE
        state = State.SCANNING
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
        info: String? = null,
    ) {
        ui.panel.setBackgroundColor(0xF2101418.toInt())
        ui.panel.visibility = View.VISIBLE
        ui.panelIcon.text = icon
        ui.panelTitle.text = title
        ui.panelUrl.text = url
        ui.panelUrl.visibility = if (url.isEmpty()) View.GONE else View.VISIBLE
        ui.panelInfo.text = info ?: ""
        ui.panelInfoScroll.visibility = if (info == null) View.GONE else View.VISIBLE
        ui.panelInfoScroll.scrollTo(0, 0)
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
