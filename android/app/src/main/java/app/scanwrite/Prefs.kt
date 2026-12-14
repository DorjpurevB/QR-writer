package app.scanwrite

import android.content.Context

/** Settings remembered on the phone. Add new ones here. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("scanwrite", Context.MODE_PRIVATE)

    var writtenCount: Int
        get() = sp.getInt("writtenCount", 0)
        set(v) = sp.edit().putInt("writtenCount", v).apply()
}
