package se.gbgbatel.fjarrkontroll

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Logg över knapptryck på fjärren. Sparas bara i den här telefonen, 30 dagar bakåt. */
object PressLog {
    data class Press(val at: Long, val key: String, val what: String)

    private const val KEEP = 30 * 24 * 3600_000L
    private val sv = Locale("sv", "SE")
    private fun file(c: Context) = File(c.filesDir, "knapptryck.txt")
    fun time(t: Long): String = SimpleDateFormat("HH:mm", sv).format(Date(t))

    private fun keyName(k: String): String = when (k) {
        "PLAY" -> "Play/paus"; "NEXT" -> "Nästa"; "PREV" -> "Föregående"; "VOLUP" -> "Volym upp"; "VOLDN" -> "Volym ner"
        else -> if (k.length == 2 && k[0] == 'B') "Knapp ${k[1]}" else k
    }

    @Synchronized
    fun add(c: Context, evt: String) {
        val long = evt.startsWith("LONG ")
        val k = evt.removePrefix("LONG ").trim()
        if (k !in LONG_SLOTS && k != "VOLUP" && k != "VOLDN") return      // batteri m.m. är inga knapptryck
        try {
            val a = if (long) RemoteLink.prefs.longAction(k) else if (k[0] == 'B') RemoteLink.prefs.action(k[1] - '1') else null
            val what = a?.takeIf { it.type != ActionType.NONE }?.describe(RemoteLink.actions::appName) ?: ""
            file(c).appendText("${System.currentTimeMillis()}\t${keyName(k)}${if (long) ", långt" else ""}\t${what.replace('\t', ' ').replace('\n', ' ')}\n")
        } catch (e: Exception) { DebugLog.log("Knapplogg: ${e.message}") }
    }

    @Synchronized
    fun read(c: Context): List<Press> = try {
        val f = file(c)
        if (!f.exists()) emptyList() else {
            val lines = f.readLines()
            val min = System.currentTimeMillis() - KEEP
            val l = lines.mapNotNull { s -> s.split('\t').takeIf { it.size == 3 }?.let { p -> p[0].toLongOrNull()?.let { Press(it, p[1], p[2]) } } }
            val fresh = l.filter { it.at >= min }
            if (fresh.size < l.size) f.writeText(fresh.joinToString("") { "${it.at}\t${it.key}\t${it.what}\n" })
            fresh
        }
    } catch (e: Exception) { DebugLog.log("Knapplogg: ${e.message}"); emptyList() }

    @Synchronized fun clear(c: Context) { file(c).delete() }

    /** Ett tryck räknas till morgonen från klockan fyra; tidigare än så är det natt. */
    fun morning(day: List<Press>): Press? = day.firstOrNull { Calendar.getInstance().apply { timeInMillis = it.at }.get(Calendar.HOUR_OF_DAY) >= 4 }

    fun dayKey(t: Long): String = SimpleDateFormat("yyyyMMdd", sv).format(Date(t))
    fun firstToday(c: Context): String? { val d = dayKey(System.currentTimeMillis()); return morning(read(c).filter { dayKey(it.at) == d })?.let { time(it.at) } }

    fun dayName(t: Long): String = when (dayKey(t)) {
        dayKey(System.currentTimeMillis()) -> "I dag"
        dayKey(System.currentTimeMillis() - 24 * 3600_000L) -> "I går"
        else -> SimpleDateFormat("EEEE d MMMM", sv).format(Date(t)).replaceFirstChar { it.uppercase() }
    }
}

@Composable
fun PressLogView() {
    val ctx = LocalContext.current
    var gen by remember { mutableStateOf(0) }
    var ask by remember { mutableStateOf(false) }
    var openDay by remember { mutableStateOf<String?>(null) }
    val all by produceState<List<PressLog.Press>?>(null, RemoteLink.lastEvent, RemoteLink.resumeTick, gen) { value = withContext(Dispatchers.IO) { PressLog.read(ctx) } }
    val days = all?.groupBy { PressLog.dayKey(it.at) }?.toSortedMap(reverseOrder())
    if (days != null && days.isEmpty()) Panel {
        Text("Inga knapptryck än", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Note("Trycken loggas från och med nu när fjärren är ansluten till appen.")
    }
    days?.forEach { (k, l) ->
        val first = PressLog.morning(l)
        val night = l.filter { first == null || it.at < first.at }
        Panel {
            Column(Modifier.fillMaxWidth().clickable { openDay = if (openDay == k) null else k }) {
                Text(PressLog.dayName(l[0].at), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Muted)
                Row(Modifier.padding(vertical = 6.dp)) {
                    Column(Modifier.weight(1.3f)) {
                        Text(first?.let { PressLog.time(it.at) } ?: "–", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Text("Första tryck", fontSize = 13.sp, color = Muted)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(PressLog.time(l.last().at), fontSize = 28.sp)
                        Text("Senaste", fontSize = 13.sp, color = Muted)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${l.size}", fontSize = 28.sp)
                        Text("tryck", fontSize = 13.sp, color = Muted)
                    }
                }
                DayStrip(l)
                if (night.isNotEmpty()) Text("Under natten: " + night.map { PressLog.time(it.at) }.distinct().take(8).joinToString(", "), Modifier.padding(top = 8.dp), fontSize = 14.sp)
                Text(if (openDay == k) "Dölj trycken" else "Visa alla tryck", Modifier.padding(top = 8.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            }
            if (openDay == k) l.asReversed().take(200).forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text(PressLog.time(p.at), Modifier.width(56.dp), fontSize = 15.sp, color = Muted)
                    Column { Text(p.key, fontSize = 15.sp); if (p.what.isNotEmpty()) Text(p.what, fontSize = 13.sp, color = Muted) }
                }
            }
        }
    }
    if (!days.isNullOrEmpty()) {
        Note("Första tryck räknas från klockan fyra på morgonen. Loggen finns bara i den här telefonen och sparas i 30 dagar.")
        TextButton(onClick = { ask = true }) { Text("Rensa loggen") }
    }
    if (ask) AlertDialog({ ask = false }, title = { Text("Rensa loggen?") }, text = { Text("Alla sparade knapptryck tas bort.") },
        confirmButton = { TextButton({ ask = false; PressLog.clear(ctx); gen++ }) { Text("Rensa") } },
        dismissButton = { TextButton({ ask = false }) { Text("Avbryt") } })
}

/** Dygnet som en remsa, en stapel per halvtimme. */
@Composable
private fun DayStrip(l: List<PressLog.Press>) {
    val bins = IntArray(48).also { b -> l.forEach { p -> val c = Calendar.getInstance().apply { timeInMillis = p.at }; b[c.get(Calendar.HOUR_OF_DAY) * 2 + c.get(Calendar.MINUTE) / 30]++ } }
    val max = (bins.maxOrNull() ?: 1).coerceAtLeast(1)
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(36.dp)) {
        val w = size.width / 48
        for (i in 0 until 48) {
            val h = if (bins[i] == 0) 4.dp.toPx() else size.height * (0.35f + 0.65f * bins[i] / max)
            drawRoundRect(if (bins[i] == 0) off else on, Offset(i * w + w * 0.15f, size.height - h), Size(w * 0.7f, h), CornerRadius(w * 0.35f))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("00", "06", "12", "18", "24").forEach { Text(it, fontSize = 12.sp, color = Muted) }
    }
}
