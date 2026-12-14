package app.scanwrite

import android.nfc.FormatException
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import java.io.IOException

/**
 * Writes one link to an NFC card as an NDEF URI record.
 * Blocking: call it from the NFC reader thread, never the UI thread.
 */
object NfcWriter {

    sealed class Result {
        object Ok : Result()
        data class Failed(val reason: String) : Result()
    }

    /** A problem that another attempt won't fix (locked card, too small, wrong type). */
    private class Permanent(message: String) : Exception(message)

    fun write(tag: Tag, url: String): Result {
        val message = NdefMessage(arrayOf(NdefRecord.createUri(url)))
        var last: Exception? = null
        // Some cards need a second go; retry once on an I/O error.
        repeat(2) {
            try {
                writeOnce(tag, message)
                return Result.Ok
            } catch (e: Permanent) {
                return Result.Failed(e.message ?: "Write failed")
            } catch (e: Exception) {
                last = e
            }
        }
        return Result.Failed(explain(last))
    }

    private fun writeOnce(tag: Tag, message: NdefMessage) {
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            ndef.use {
                it.connect()
                if (!it.isWritable) throw Permanent("This card is locked (read-only).")
                val size = message.byteArrayLength
                if (size > it.maxSize) {
                    throw Permanent("The link is too long for this card ($size of ${it.maxSize} bytes).")
                }
                it.writeNdefMessage(message)
                // Read back to make sure the card really holds the link.
                val back = try { it.ndefMessage } catch (_: Exception) { null }
                if (back != null && !back.toByteArray().contentEquals(message.toByteArray())) {
                    throw IOException("Card did not keep the link")
                }
            }
            return
        }
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            // Blank card: format it with the link in one step.
            formatable.use {
                it.connect()
                it.format(message)
            }
            return
        }
        val techs = tag.techList.joinToString { it.substringAfterLast('.') }
        throw Permanent("This card type can't store a link (no NDEF). Card reports: $techs")
    }

    private fun explain(e: Exception?): String = when (e) {
        is TagLostException -> "The card moved away too soon. Hold it still on the phone and try again."
        is FormatException -> "The card's memory looks damaged or unformatted."
        is IOException -> "Couldn't write the card (${e.message ?: "I/O error"}). Try again."
        null -> "Write failed"
        else -> "Write failed: ${e.message ?: e.javaClass.simpleName}"
    }
}
