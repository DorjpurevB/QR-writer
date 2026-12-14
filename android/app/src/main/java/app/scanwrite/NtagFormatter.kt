package app.scanwrite

import android.nfc.NdefMessage
import android.nfc.Tag
import android.nfc.tech.MifareUltralight
import java.io.IOException

/**
 * Low-level "format memory, then write" for NTAG213/215/216 and MIFARE Ultralight cards,
 * the same as NFC Tools' Format: writes the NDEF header (capability container, page 3)
 * and the link straight into the card's pages, then reads it back.
 * Used when Android can't write a card the normal way (empty, damaged or odd memory).
 */
object NtagFormatter {

    fun canHandle(tag: Tag) = MifareUltralight.get(tag) != null

    fun formatAndWrite(tag: Tag, message: NdefMessage) {
        val ul = MifareUltralight.get(tag) ?: throw IOException("Not an NTAG/Ultralight card")
        ul.use {
            it.connect()
            it.timeout = 1000
            val ccSize = capacityCode(it)
            val dataBytes = ccSize * 8

            val tlv = tlvFor(message)
            if (tlv.size > dataBytes) {
                throw IOException("The link is too long for this card (${tlv.size} of $dataBytes bytes)")
            }

            // Capability container: E1 = NDEF, 10 = version 1.0, size, 00 = read/write.
            // These bits can only be turned on, never off, so skip it if it's already right.
            val cc = it.readPages(3).copyOfRange(0, 4)
            val wanted = byteArrayOf(0xE1.toByte(), 0x10, ccSize.toByte(), 0x00)
            if (!cc.contentEquals(wanted)) it.writePage(3, wanted)

            // NDEF message from page 4 on.
            for (i in tlv.indices step 4) {
                it.writePage(4 + i / 4, tlv.copyOfRange(i, i + 4))
            }

            // Read back and compare.
            val back = ByteArray(tlv.size)
            var page = 4
            while ((page - 4) * 4 < tlv.size) {
                val chunk = it.readPages(page) // 4 pages = 16 bytes
                val offset = (page - 4) * 4
                System.arraycopy(chunk, 0, back, offset, minOf(16, tlv.size - offset))
                page += 4
            }
            if (!back.contentEquals(tlv)) throw IOException("Card did not keep the link after formatting")
        }
    }

    /**
     * "Format memory" like NFC Tools: NDEF header + empty NDEF message, and every other
     * user page cleared to zero. Takes a second or two on big cards: hold still.
     */
    fun formatMemory(tag: Tag) {
        val ul = MifareUltralight.get(tag) ?: throw IOException("Not an NTAG/Ultralight card")
        ul.use {
            it.connect()
            it.timeout = 1000
            val ccSize = capacityCode(it)
            val cc = it.readPages(3).copyOfRange(0, 4)
            val wanted = byteArrayOf(0xE1.toByte(), 0x10, ccSize.toByte(), 0x00)
            if (!cc.contentEquals(wanted)) it.writePage(3, wanted)
            it.writePage(4, byteArrayOf(0x03, 0x00, 0xFE.toByte(), 0x00))
            val lastPage = 4 + ccSize * 8 / 4 - 1
            val zero = ByteArray(4)
            for (page in 5..lastPage) it.writePage(page, zero)
        }
    }

    /** Chip name from GET_VERSION, e.g. "NTAG215", or null if unknown. */
    fun chipName(tag: Tag): String? {
        val ul = MifareUltralight.get(tag) ?: return null
        return try {
            ul.use {
                it.connect()
                val v = it.transceive(byteArrayOf(0x60))
                if (v.size < 7) return null
                val ntag = (v[2].toInt() and 0xFF) == 0x04
                when (v[6].toInt() and 0xFF) {
                    0x0F -> if (ntag) "NTAG213" else null
                    0x11 -> if (ntag) "NTAG215" else null
                    0x13 -> if (ntag) "NTAG216" else null
                    0x0B -> if (ntag) "NTAG210" else "MIFARE Ultralight EV1 (MF0UL11)"
                    0x0E -> if (ntag) "NTAG212" else "MIFARE Ultralight EV1 (MF0UL21)"
                    else -> null
                }
            }
        } catch (_: Exception) {
            when (ul.type) {
                MifareUltralight.TYPE_ULTRALIGHT_C -> "MIFARE Ultralight C"
                MifareUltralight.TYPE_ULTRALIGHT -> "MIFARE Ultralight"
                else -> null
            }
        }
    }

    /** NDEF data area size / 8, as the capability container stores it. */
    private fun capacityCode(ul: MifareUltralight): Int {
        val version = try { ul.transceive(byteArrayOf(0x60)) } catch (_: Exception) { null }
        if (version != null && version.size >= 7) {
            when (version[6].toInt() and 0xFF) {
                0x0F -> return 0x12 // NTAG213: 144 bytes
                0x11 -> return 0x3E // NTAG215: 496 bytes
                0x13 -> return 0x6D // NTAG216: 872 bytes
                0x0E -> return 0x10 // NTAG212 / Ultralight EV1 (128 bytes)
                0x0B -> return 0x06 // NTAG210 / Ultralight EV1 (48 bytes)
            }
        }
        // GET_VERSION may break the connection on older cards: reconnect.
        if (!ul.isConnected) ul.connect()
        return if (ul.type == MifareUltralight.TYPE_ULTRALIGHT_C) 0x12 else 0x06
    }

    /** NDEF TLV: 03, length, message, FE terminator, padded to whole 4-byte pages. */
    private fun tlvFor(message: NdefMessage): ByteArray {
        val ndef = message.toByteArray()
        val header = if (ndef.size < 0xFF) byteArrayOf(0x03, ndef.size.toByte())
        else byteArrayOf(0x03, 0xFF.toByte(), (ndef.size shr 8).toByte(), ndef.size.toByte())
        val raw = header + ndef + byteArrayOf(0xFE.toByte())
        val padded = (raw.size + 3) / 4 * 4
        return raw.copyOf(padded)
    }
}
