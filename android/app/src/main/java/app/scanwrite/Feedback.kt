package app.scanwrite

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Vibrate and beep. */
class Feedback(context: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            (context.getSystemService(Context.VIBRATOR_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    private val tone = try { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) } catch (_: Exception) { null }

    fun success() {
        vibrate(longArrayOf(0, 120, 80, 120))
        tone?.startTone(ToneGenerator.TONE_PROP_ACK, 200)
    }

    fun error() {
        vibrate(longArrayOf(0, 400))
        tone?.startTone(ToneGenerator.TONE_PROP_NACK, 300)
    }

    fun tick() = vibrate(longArrayOf(0, 40))

    private fun vibrate(pattern: LongArray) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(pattern, -1)
        }
    }

    fun release() = tone?.release()
}
