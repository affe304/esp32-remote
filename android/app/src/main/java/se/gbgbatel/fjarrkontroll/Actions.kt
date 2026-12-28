package se.gbgbatel.fjarrkontroll

/** Vad en snabbvalsknapp gör. param/name beror på typen. */
enum class ActionType(val title: String, val hint: String) {
    APP("Öppna app och spela", "Öppnar appen och startar uppspelningen"),
    LINK("Öppna bok, spellista eller länk", "Klistra in en länk från Storytel, Spotify m.fl."),
    NOW_PLAYING("Läs upp vad som spelas", "Säger appens namn och titeln"),
    TIME("Läs upp klockan", "Säger tid och datum"),
    BATTERY("Läs upp batteri", "Telefonens och fjärrkontrollens batteri"),
    SLEEP("Sovtimer", "Pausar efter valt antal minuter, tryck igen för att stänga av"),
    SEEK_FWD("Hoppa framåt", "Hoppar fram i boken eller låten"),
    SEEK_BACK("Hoppa bakåt", "Hoppar bakåt i boken eller låten"),
    PLAY_PAUSE("Play/paus", "Samma som play-knappen"),
    NEXT("Nästa", "Nästa låt eller kapitel"),
    PREV("Föregående", "Föregående låt eller kapitel"),
    CALL("Ring en kontakt", "Ringer upp direkt"),
    VOICE("Röstassistent", "Startar ChatGPT:s röstläge så att man kan prata fritt (annars Gemini/Google)"),
    PLANE("Flygplan över oss", "Säger vilket plan som är närmast ovanför (öppna flygdata, kräver internet och plats)"),
    AIRPORT("Flygplats: säkerhetsmeddelande", "Läser upp ett säkerhetsmeddelande på svenska och engelska"),
    AUDIOBOOK("Ljudbok från telefonen", "Spelar en ljudbok (mp3, m4b m.fl.) som ligger på telefonen, minns var du slutade"),
    NONE("Ingenting", "Knappen gör inget"),
}

/** Knappar på handkontrollen som har ett långt tryck (fjärrens namn i "LONG B1" osv.). */
val LONG_SLOTS: List<String> = listOf("B1", "B2", "B3", "B4", "B5", "PLAY", "NEXT", "PREV")

fun longSlotName(slot: String): String = when (slot) {
    "PLAY" -> "play"
    "NEXT" -> "nästa"
    "PREV" -> "föregående"
    else -> "knapp ${slot.drop(1)}"
}

data class ButtonAction(val type: ActionType, val param: String = "", val name: String = "") {
    fun serialize(): String = listOf(type.name, param, name).joinToString(SEP)

    companion object {
        private const val SEP = "\u001F"
        fun parse(s: String?): ButtonAction? {
            if (s.isNullOrEmpty()) return null
            val p = s.split(SEP)
            val t = runCatching { ActionType.valueOf(p[0]) }.getOrNull() ?: return null
            return ButtonAction(t, p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
        }
    }

    /** Kort beskrivning för appens lista. */
    fun describe(appName: (String) -> String): String = when (type) {
        ActionType.APP -> "App: ${if (param.isBlank()) "ingen vald" else appName(param)}"
        ActionType.LINK -> "Länk: ${name.ifBlank { param }}"
        ActionType.CALL -> "Ring: ${name.ifBlank { param }}"
        ActionType.AUDIOBOOK -> "Ljudbok: ${name.ifBlank { "ingen vald" }}"
        ActionType.SLEEP -> "Sovtimer ${param.ifBlank { "30" }} min"
        ActionType.SEEK_FWD -> "Hoppa fram ${param.ifBlank { "30" }} s"
        ActionType.SEEK_BACK -> "Hoppa bak ${param.ifBlank { "30" }} s"
        else -> type.title
    }

    /** Förslag på text för fjärrkontrollens skärm (bara ASCII). */
    fun suggestedLabel(appName: (String) -> String): String = cleanLabel(
        when (type) {
            ActionType.APP -> appName(param)
            ActionType.LINK -> name.ifBlank { "Lank" }
            ActionType.CALL -> "Ring ${name.ifBlank { param }}"
            ActionType.SLEEP -> "Sov ${param.ifBlank { "30" }} min"
            ActionType.SEEK_FWD -> "+${param.ifBlank { "30" }} s"
            ActionType.SEEK_BACK -> "-${param.ifBlank { "30" }} s"
            ActionType.NOW_PLAYING -> "Vad spelas"
            ActionType.TIME -> "Klockan"
            ActionType.BATTERY -> "Batteri"
            ActionType.PLANE -> "Flygplan"
            ActionType.AIRPORT -> "Flygplats"
            ActionType.AUDIOBOOK -> "Ljudbok"
            ActionType.PLAY_PAUSE -> "Play/paus"
            ActionType.NEXT -> "Nasta"
            ActionType.PREV -> "Foregaende"
            ActionType.VOICE -> "Assistent"
            ActionType.NONE -> " "
        }
    )
}
