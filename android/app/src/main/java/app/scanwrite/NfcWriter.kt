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

    /** A problem retrying won't fix. [noFormat] = formatting won't fix it either (link too long). */
    private class Permanent(message: String, val noFormat: Boolean = false) : Exception(message)

    fun write(tag: Tag, url: String): Result {
        val message = NdefMessage(arrayOf(NdefRecord.createUri(url)))
        var last: Exception? = null

        // 1. Normal NDEF write. Some cards need a second go, so retry once on an I/O error.
        for (attempt in 1..2) {
            try {
                writeOnce(tag, message)
                return Result.Ok
            } catch (e: Permanent) {
                last = e
                break
            } catch (e: Exception) {
                last = e
            }
        }

        // 2. Still failing: format the card's memory and write the link directly
        //    (NTAG / Ultralight cards, like NFC Tools' "Format memory" then write).
        if (NtagFormatter.canHandle(tag) && !(last is Permanent && (last as Permanent).noFormat)) {
            for (attempt in 1..2) {
                try {
                    NtagFormatter.formatAndWrite(tag, message)
                    return Result.Ok
                } catch (e: Exception) {
                    if (attempt == 2) {
                        return Result.Failed(explain(last) + "\nFormatting didn't help either: " + (e.message ?: e.javaClass.simpleName))
                    }
                }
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
                    throw Permanent("The link is too long for this card ($size of ${it.maxSize} bytes).", noFormat = true)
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
        is Permanent -> e.message ?: "Write failed"
        is TagLostException -> "The card moved away too soon. Hold it still on the phone and try again."
        is FormatException -> "The card's memory looks damaged or unformatted."
        is IOException -> "Couldn't write the card (${e.message ?: "I/O error"}). Try again."
        null -> "Write failed"
        else -> "Write failed: ${e.message ?: e.javaClass.simpleName}"
    }
}
