package se.gbgbatel.fjarrkontroll

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Felsökningslogg som kan delas från appen (senaste 300 raderna). */
object DebugLog {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)

    @Synchronized fun log(msg: String) {
        lines.addLast(fmt.format(Date()) + "  " + msg)
        while (lines.size > 300) lines.removeFirst()
        android.util.Log.d("Fjarrkontroll", msg)
    }

    @Synchronized fun text(): String = lines.joinToString("\n")
    @Synchronized fun clear() = lines.clear()
}
