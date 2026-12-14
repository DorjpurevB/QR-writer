package app.scanwrite

import android.app.Application
import android.content.Context

/** Saves the reason if the app crashes, and shows it on the next start. */
object CrashLog {
    private const val KEY = "lastCrash"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            val where = e.stackTrace.firstOrNull { it.className.startsWith("app.scanwrite") }
            val text = "${e.javaClass.simpleName}: ${e.message ?: ""}" + (where?.let { " at ${it.fileName}:${it.lineNumber}" } ?: "")
            app.getSharedPreferences("scanwrite", Context.MODE_PRIVATE).edit().putString(KEY, text).commit()
            previous?.uncaughtException(thread, e)
        }
    }

    /** Returns the last crash once, then forgets it. */
    fun takeLast(context: Context): String? {
        val sp = context.getSharedPreferences("scanwrite", Context.MODE_PRIVATE)
        val text = sp.getString(KEY, null) ?: return null
        sp.edit().remove(KEY).apply()
        return text
    }
}
