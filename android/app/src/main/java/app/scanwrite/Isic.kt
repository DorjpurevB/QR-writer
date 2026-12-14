package app.scanwrite

/**
 * ISIC card number: read from OCR text, and turned into the link to write.
 * Format: one letter, 12 digits, one letter, e.g. "S976000000635H" (printed "S 976 000 000 635 H").
 */
object Isic {
    private val pattern = Regex("[A-Z][0-9O]{12}[A-Z]")

    /** Finds an ISIC number in one line of OCR text, or null. Returns it without spaces. */
    fun findNumber(line: String): String? {
        val compact = line.uppercase().replace(Regex("[\\s.-]"), "")
        val m = pattern.find(compact) ?: return null
        val v = m.value
        // OCR often reads 0 as O inside the digits.
        return "${v.first()}${v.substring(1, 13).replace('O', '0')}${v.last()}"
    }

    /** Pretty form for the screen: "S 420 123 456 789 A". */
    fun format(number: String): String =
        "${number.first()} ${number.substring(1, 13).chunked(3).joinToString(" ")} ${number.last()}"

    /** The link to write for this number, e.g. https://membro.mn/isic/S976000000635H */
    fun linkFor(number: String): String = "https://membro.mn/isic/$number"
}
