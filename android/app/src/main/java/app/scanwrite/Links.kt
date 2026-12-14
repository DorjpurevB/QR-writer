package app.scanwrite

/** Decides whether a scanned QR text is a link we can write. */
object Links {
    private val withScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://\\S+$")

    /** Returns the link to write, or null if the text is not a link. */
    fun fromQr(text: String): String? {
        val t = text.trim()
        return when {
            withScheme.matches(t) -> t
            t.startsWith("www.", ignoreCase = true) && !t.contains(' ') -> "https://$t"
            else -> null
        }
    }
}
