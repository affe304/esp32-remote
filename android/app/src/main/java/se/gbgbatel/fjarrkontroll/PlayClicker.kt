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
            pendingPkg = pkg
            deadline = System.currentTimeMillis() + ms
        }

        fun disarm() { pendingPkg = null }

        fun poke() { instance?.tryClick() }
    }

    private val exact = setOf(
        "spela", "spela upp", "play", "lyssna", "lyssna nu", "starta", "fortsätt", "fortsätt lyssna",
        "resume", "listen", "listen now", "blanda och spela", "shuffle play", "spela upp allt", "play all"
    )

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        val p = pendingPkg ?: return
        if (System.currentTimeMillis() > deadline) { pendingPkg = null; return }
        if (e?.packageName?.toString() != p) return
        tryClick()
    }

    private val liveRe = Regex("""(^|\s)live($|\s)""")
    private fun isLive(l: String) = l.length <= 40 && liveRe.containsMatchIn(l) && !l.contains("avsluta") && !l.contains("end")
    private fun isVoice(l: String) = l.length <= 40 && (l.contains("röstläge") || l.contains("voice mode") ||
        l.contains("starta röst") || l.contains("start voice") || l == "röst" || l == "voice" || l.contains("röstchatt"))
    private fun isPlay(l: String) = l in exact || l.startsWith("spela ") || l.startsWith("play ") || l.startsWith("lyssna ")

    private fun label(n: AccessibilityNodeInfo): String =
        ((n.contentDescription ?: n.text)?.toString() ?: "").trim().lowercase()

    fun tryClick() {
        val p = pendingPkg ?: return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != p) return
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
        var target = best ?: return
        while (!target.isClickable) target = target.parent ?: return
        if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            clicked = true
            pendingPkg = null
        }
    }
}
