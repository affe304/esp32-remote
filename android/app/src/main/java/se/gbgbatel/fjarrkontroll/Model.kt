package se.gbgbatel.fjarrkontroll

/** En snabbvalsknapp på ESP32:an. color = 0xRRGGBB, mod = HID-modifierare, key = HID-tangentkod. */
data class QuickButton(val label: String, val color: Int, val mod: Int, val key: Int)

data class Preset(val name: String, val mod: Int, val key: Int)

const val MOD_CTRL = 0x01
const val MOD_SHIFT = 0x02
const val MOD_ALT = 0x04
const val MOD_CMD = 0x08
const val MOD_HIDDEN = 0x80   // "visa ej": knappen döljs på skärmen, de andra blir större

val QuickButton.hidden: Boolean get() = (mod and MOD_HIDDEN) != 0

val PRESETS: List<Preset> = listOf(
    Preset("Musik (Cmd+P)", MOD_CMD, 0x13),
    Preset("Webbläsare (Cmd+B)", MOD_CMD, 0x05),
    Preset("Kontakter (Cmd+C)", MOD_CMD, 0x06),
    Preset("E-post (Cmd+E)", MOD_CMD, 0x08),
    Preset("Kalender (Cmd+L)", MOD_CMD, 0x0F),
    Preset("Meddelanden (Cmd+S)", MOD_CMD, 0x16),
) + (6..10).map { f -> Preset("F$f (Key Mapper)", 0, 0x3A + f - 1) }

val KEYS: List<Pair<String, Int>> =
    ('A'..'Z').mapIndexed { i, c -> c.toString() to (0x04 + i) } +
    "1234567890".mapIndexed { i, c -> c.toString() to (0x1E + i) } +
    (1..12).map { "F$it" to (0x3A + it - 1) }

val MODS: List<Pair<String, Int>> = listOf("Cmd" to MOD_CMD, "Ctrl" to MOD_CTRL, "Alt" to MOD_ALT, "Shift" to MOD_SHIFT)

val PALETTE: List<Int> = listOf(
    0xFF5528, 0xE8452C, 0xFFB400, 0x1EB954, 0x00A05A, 0x14A0A0,
    0x4FC1C6, 0x326EDC, 0x0A5CFF, 0x9650D2, 0xD24E9B, 0x6B7280,
)

val DEFAULTS: List<QuickButton> = listOf(
    QuickButton("Storytel", 0xFF5528, 0, 0x3F),
    QuickButton("Spotify", 0x1EB954, MOD_CMD, 0x13),
    QuickButton("Knapp 3", 0x326EDC, 0, 0x41),
    QuickButton("Knapp 4", 0x9650D2, 0, 0x42),
    QuickButton("Knapp 5", 0x14A0A0, 0, 0x43),
)

fun keyName(key: Int): String = KEYS.firstOrNull { it.second == key }?.first ?: "0x%02X".format(key)

fun comboName(mod: Int, key: Int): String {
    val parts = MODS.filter { (mod and it.second) != 0 }.map { it.first } + keyName(key)
    return parts.joinToString("+")
}

/** Skärmens teckensnitt har bara ASCII: åäö blir a/o, semikolon tas bort. */
fun cleanLabel(s: String): String = s
    .replace('å', 'a').replace('ä', 'a').replace('ö', 'o')
    .replace('Å', 'A').replace('Ä', 'A').replace('Ö', 'O').replace('é', 'e')
    .filter { it.code in 0x20..0x7E && it != ';' }
    .take(16)

fun QuickButton.toLine(): String =
    "%s;%06X;%d;%02X".format(label.ifEmpty { " " }, color and 0xFFFFFF, mod, key)

fun parseConfig(text: String): List<QuickButton?> =
    text.split('\n').take(5).map { line ->
        val p = line.split(';')
        if (p.size != 4) null else runCatching {
            QuickButton(p[0], p[1].toInt(16), p[2].toInt(), p[3].trim().toInt(16))
        }.getOrNull()
    }
