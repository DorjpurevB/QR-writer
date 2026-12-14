package app.scanwrite

import android.content.Context

/** Settings remembered on the phone. Add new ones here. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("scanwrite", Context.MODE_PRIVATE)

    var confirmFirst: Boolean
        get() = sp.getBoolean("confirmFirst", false)
        set(v) = sp.edit().putBoolean("confirmFirst", v).apply()

    var writtenCount: Int
        get() = sp.getInt("writtenCount", 0)
        set(v) = sp.edit().putInt("writtenCount", v).apply()

    /** Index into the phone's back cameras; 0 is normally the main lens. */
    var lensIndex: Int
        get() = sp.getInt("lensIndex", 0)
        set(v) = sp.edit().putInt("lensIndex", v).apply()

    var zoom: Float
        get() = sp.getFloat("zoom", 1f)
        set(v) = sp.edit().putFloat("zoom", v).apply()
}
