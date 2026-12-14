package app.scanwrite

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import java.io.IOException
import java.nio.charset.Charset

/**
 * The menu's card tools, like NFC Tools: read a card's details, erase it, format its memory.
 * Blocking: call from the NFC reader thread.
 */
object NfcTools {

    enum class Action(val title: String, val prompt: String, val done: String) {
        READ("Read card", "Tap a card to read it", "Card read"),
        ERASE("Erase card", "Tap the card to erase", "Card erased"),
        FORMAT("Format memory", "Tap the card to format", "Memory formatted"),
    }

    /** Runs [action] on [tag]. Returns text to show (READ) or a short note. Throws on failure. */
    fun run(action: Action, tag: Tag): String = when (action) {
        Action.READ -> read(tag)
        Action.ERASE -> { erase(tag); "The card now holds an empty NDEF message." }
        Action.FORMAT -> { format(tag); "User memory cleared and set up for NDEF." }
    }

    // ---------- Read ----------

    fun read(tag: Tag): String {
        val lines = mutableListOf<String>()
        val techs = tag.techList.map { it.substringAfterLast('.') }
        lines += "Tag type: " + (NtagFormatter.chipName(tag) ?: guessType(tag))
        lines += "Technologies: " + techs.joinToString(", ")
        lines += "Serial number: " + hex(tag.id, ":")

        NfcA.get(tag)?.let { a ->
            val atqa = a.atqa.reversedArray() // shown big-endian like NFC Tools
            lines += "ATQA: 0x" + hex(atqa, "")
            lines += "SAK: 0x" + String.format("%02X", a.sak.toInt() and 0xFF)
        }
        MifareClassic.get(tag)?.let { lines += "MIFARE Classic: ${it.size} bytes, ${it.sectorCount} sectors" }
        IsoDep.get(tag)?.let { lines += "ISO-DEP (ISO 14443-4)" }

        val ndef = Ndef.get(tag)
        if (ndef == null) {
            lines += ""
            lines += if (NdefFormatable.get(tag) != null) "NDEF: not formatted yet (blank card)"
            else "NDEF: not supported by this card"
            return lines.joinToString("\n")
        }

        lines += "Data format: " + ndefType(ndef.type)
        lines += "Writable: " + if (ndef.isWritable) "Yes" else "No"
        lines += "Can be made read-only: " + if (ndef.canMakeReadOnly()) "Yes" else "No"

        // Read the message fresh from the card; fall back to what Android cached on tap.
        val message: NdefMessage? = try {
            ndef.use { it.connect(); it.ndefMessage }
        } catch (_: Exception) {
            ndef.cachedNdefMessage
        }
        val used = message?.byteArrayLength ?: 0
        lines += "Size: $used / ${ndef.maxSize} bytes"
        lines += ""

        val records = message?.records.orEmpty().filter { it.tnf != NdefRecord.TNF_EMPTY }
        if (records.isEmpty()) {
            lines += "Records: none (empty card)"
        } else {
            lines += "Records (${records.size}):"
            records.forEachIndexed { i, r -> lines += "#${i + 1} " + describe(r) }
        }
        return lines.joinToString("\n")
    }

    private fun describe(r: NdefRecord): String {
        val type = String(r.type, Charsets.US_ASCII)
        return when {
            r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_URI) ||
                r.tnf == NdefRecord.TNF_ABSOLUTE_URI ->
                "URI: " + (r.toUri()?.toString() ?: hex(r.payload, " "))
            r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_TEXT) ->
                "Text: " + decodeText(r.payload)
            r.tnf == NdefRecord.TNF_MIME_MEDIA ->
                "MIME $type: " + String(r.payload, Charsets.UTF_8).take(200)
            r.tnf == NdefRecord.TNF_EXTERNAL_TYPE ->
                "External $type: " + String(r.payload, Charsets.UTF_8).take(200)
            else -> "TNF ${r.tnf} type '$type': " + hex(r.payload, " ").take(200)
        }
    }

    private fun decodeText(p: ByteArray): String {
        if (p.isEmpty()) return ""
        val status = p[0].toInt()
        val langLen = status and 0x3F
        val charset = if ((status and 0x80) != 0) Charset.forName("UTF-16") else Charsets.UTF_8
        val lang = String(p, 1, langLen, Charsets.US_ASCII)
        return String(p, 1 + langLen, p.size - 1 - langLen, charset) + " ($lang)"
    }

    private fun ndefType(t: String?) = when (t) {
        Ndef.NFC_FORUM_TYPE_1 -> "NFC Forum Type 1"
        Ndef.NFC_FORUM_TYPE_2 -> "NFC Forum Type 2"
        Ndef.NFC_FORUM_TYPE_3 -> "NFC Forum Type 3"
        Ndef.NFC_FORUM_TYPE_4 -> "NFC Forum Type 4"
        Ndef.MIFARE_CLASSIC -> "MIFARE Classic"
        else -> t ?: "unknown"
    }

    private fun guessType(tag: Tag): String {
        val techs = tag.techList.map { it.substringAfterLast('.') }
        return when {
            "MifareClassic" in techs -> "MIFARE Classic"
            "MifareUltralight" in techs -> "MIFARE Ultralight / NTAG"
            "IsoDep" in techs -> "ISO 14443-4"
            "NfcV" in techs -> "ISO 15693 (NFC-V)"
            "NfcF" in techs -> "FeliCa (NFC-F)"
            else -> techs.firstOrNull() ?: "unknown"
        }
    }

    private fun hex(b: ByteArray, sep: String) = b.joinToString(sep) { String.format("%02X", it.toInt() and 0xFF) }

    // ---------- Erase / format ----------

    private val emptyMessage = NdefMessage(arrayOf(NdefRecord(NdefRecord.TNF_EMPTY, null, null, null)))

    /** Erase: write an empty NDEF message (what NFC Tools' "Erase tag" does). */
    fun erase(tag: Tag) {
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            try {
                ndef.use {
                    it.connect()
                    if (!it.isWritable) throw IOException("This card is locked (read-only).")
                    it.writeNdefMessage(emptyMessage)
                }
                return
            } catch (e: Exception) {
                if (!NtagFormatter.canHandle(tag)) throw e
            }
        }
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            formatable.use { it.connect(); it.format(emptyMessage) }
            return
        }
        if (NtagFormatter.canHandle(tag)) {
            NtagFormatter.formatMemory(tag)
            return
        }
        throw IOException("This card type can't be erased here.")
    }

    /** Format memory: clear all user memory and set it up for NDEF (NTAG / Ultralight). */
    fun format(tag: Tag) {
        if (NtagFormatter.canHandle(tag)) {
            NtagFormatter.formatMemory(tag)
            return
        }
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            formatable.use { it.connect(); it.format(emptyMessage) }
            return
        }
        // Other NDEF cards: the closest thing is an empty message.
        erase(tag)
    }
}
