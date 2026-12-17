package se.gbgbatel.fjarrkontroll

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Trycker på den stora Spela-knappen när fjärrkontrollen just har öppnat en länk
 * (spellista, album, bok), eller på Live-knappen i Gemini. Gör ingenting annars.
 */
class PlayClicker : AccessibilityService() {

    companion object {
        @Volatile private var instance: PlayClicker? = null
        @Volatile private var pendingPkg: String? = null
        @Volatile private var deadline = 0L
        @Volatile private var mode = 0   // 0 = Spela, 1 = Gemini Live, 2 = röstläge (ChatGPT)
        @Volatile var clicked = false
            private set

        fun isEnabled(ctx: Context): Boolean {
            val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            return s.split(':').any { it.startsWith(ctx.packageName + "/") && it.endsWith("PlayClicker") }
        }

        /** Vänta på att [pkg] visar en Spela-knapp och tryck på den (inom [ms]). */
        fun arm(pkg: String, ms: Long = 10_000, liveButton: Boolean = false, voiceButton: Boolean = false) {
            mode = if (voiceButton) 2 else if (liveButton) 1 else 0
            clicked = false
            dumped = false
            DebugLog.log("Klickaren väntar på $pkg (läge ${if (voiceButton) "röst" else if (liveButton) "live" else "spela"}), igång=${instance != null}")
            pendingPkg = pkg
            deadline = System.currentTimeMillis() + ms
        }

        fun disarm() { pendingPkg = null }

        /** Paketet för fönstret som syns just nu (null om tjänsten är av). */
        fun activePkg(): String? = try { instance?.rootInActiveWindow?.packageName?.toString() } catch (_: Exception) { null }

        fun poke() {
            if (instance == null) DebugLog.log("Klickaren: tillgänglighetstjänsten är inte igång (instance=null)")
            instance?.tryClick()
        }
        private var dumped = false

        /** Stänger röstläget i [pkg]: trycker på Avsluta/Stäng om den syns, annars Tillbaka (och Hem som sista utväg). */
        suspend fun closeVoice(pkg: String): Boolean {
            val i = instance ?: return false
            if (i.clickStop(pkg)) { DebugLog.log("Stängde röstläget i $pkg via knapp"); return true }
            for (n in 0 until 3) {
                if (activePkg() != pkg) return true
                i.performGlobalAction(GLOBAL_ACTION_BACK)
                kotlinx.coroutines.delay(600)
            }
            if (activePkg() == pkg) i.performGlobalAction(GLOBAL_ACTION_HOME)
            DebugLog.log("Stängde röstläget i $pkg via Tillbaka/Hem")
            return true
        }
    }

    private val stopRe = Regex("""(^|\s)(avsluta|stäng|end|close|stop|stopp)(\s|$)""")
    fun clickStop(pkg: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        val q = ArrayDeque<AccessibilityNodeInfo>(); q.add(root)
        var k = 0
        while (q.isNotEmpty() && k < 3000) {
            val n = q.removeFirst(); k++
            val l = label(n)
            if (l.isNotEmpty() && l.length <= 30 && n.isVisibleToUser && stopRe.containsMatchIn(l)) {
                var t: AccessibilityNodeInfo? = n
                while (t != null && !t.isClickable) t = t.parent
                if (t != null && t.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return false
    }

    private val exact = setOf(
        "spela", "spela upp", "play", "lyssna", "lyssna nu", "starta", "fortsätt", "fortsätt lyssna",
        "resume", "listen", "listen now", "blanda och spela", "shuffle play", "spela upp allt", "play all"
    )

    override fun onServiceConnected() { instance = this; DebugLog.log("Tillgänglighetstjänsten ansluten") }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        val p = pendingPkg ?: return
        if (System.currentTimeMillis() > deadline) { pendingPkg = null; return }
        if (e?.packageName?.toString() != p) return
        tryClick()
    }

    private val liveRe = Regex("""(^|\s)live($|\s)""")
    private fun isLive(l: String) = l.length <= 40 && !l.contains("avsluta") && !l.contains("end ") && !l.contains("skriv") && !l.contains("dikter") && !l.contains("typ") &&
        (liveRe.containsMatchIn(l) || l.contains("gemini live") || l.contains("prata") || l.startsWith("talk") || l.contains("röstsamtal") || l.contains("voice chat"))
    private fun stopWord(l: String) = listOf("avsluta", "stäng", "stopp", "end ", "stop", "close", "exit").any { l.contains(it) }
    private fun isVoice(l: String) = l.length <= 40 && !stopWord(l) &&
        !l.contains("dikter") && !l.contains("dictat") && !l.contains("tal till text") && !l.contains("speech to text") && !l.contains("skriv") &&
        (l.contains("röst") || l.contains("voice") || l.contains("prata") || l.contains("samtal") || l.startsWith("tala") || l.startsWith("talk") || l.startsWith("speak"))
    private fun isPlay(l: String) = l in exact || l.startsWith("spela ") || l.startsWith("play ") || l.startsWith("lyssna ")

    private fun label(n: AccessibilityNodeInfo): String =
        ((n.contentDescription ?: n.text)?.toString() ?: "").trim().lowercase()

    fun tryClick() {
        val p = pendingPkg ?: return
        val root = rootInActiveWindow ?: run { DebugLog.log("Klickaren: inget aktivt fönster"); return }
        if (root.packageName?.toString() != p) {
            if (!dumped) DebugLog.log("Klickaren: aktivt fönster är ${root.packageName}, väntar på $p")
            return
        }
        val screen = Rect().also { root.getBoundsInScreen(it) }
        val limit = if (mode != 0) screen.bottom + 1.0 else screen.top + screen.height() * 0.72   // inte minispelaren längst ner

        var best: AccessibilityNodeInfo? = null
        var bestTop = Int.MAX_VALUE
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < 3000) {
            val n = queue.removeFirst()
            seen++
            val l = label(n)
            if (l.isNotEmpty() && n.isVisibleToUser && (when (mode) { 1 -> isLive(l); 2 -> isVoice(l); else -> isPlay(l) })) {
                val r = Rect().also { n.getBoundsInScreen(it) }
                if (r.centerY() < limit && r.top < bestTop) { best = n; bestTop = r.top }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        if (best == null && !dumped) {
            dumped = true
            val seenLabels = LinkedHashSet<String>()
            val q2 = ArrayDeque<AccessibilityNodeInfo>(); q2.add(root)
            var k = 0
            while (q2.isNotEmpty() && k < 3000) {
                val n = q2.removeFirst(); k++
                val l = label(n)
                if (l.isNotEmpty() && n.isVisibleToUser) {
                    val r = Rect().also { n.getBoundsInScreen(it) }
                    seenLabels.add("\"$l\"@${r.centerY()}")
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { q2.add(it) }
            }
            DebugLog.log("Klickaren hittade ingen knapp i $p. Klickbara texter: " + seenLabels.take(70).joinToString(", "))
        }
        var target = best ?: return
        while (!target.isClickable) target = target.parent ?: return
        DebugLog.log("Klickaren trycker på \"${label(best!!)}\" i $p")
        if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            clicked = true
            pendingPkg = null
        }
    }
}
