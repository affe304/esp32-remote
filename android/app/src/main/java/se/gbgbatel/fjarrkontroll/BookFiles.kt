package se.gbgbatel.fjarrkontroll

/** Regler för vilka filer i en hämtad mapp som är böcker. Ren logik utan Android, så att den går att testa för sig. */
object BookFiles {
    private val ext = listOf(".mp3", ".m4a", ".m4b", ".aac", ".ogg", ".opus", ".wav", ".flac")
    private val disc = Regex("^(cd|disc|disk|skiva|del|part)[ _-]*\\d+$", RegexOption.IGNORE_CASE)

    fun isAudio(name: String) = name.lowercase().let { n -> ext.any { n.endsWith(it) } }

    private fun parts(path: String) = path.split('/', '\\').filter { it.isNotBlank() && it != "." }

    /**
     * Ljudfilerna i en mapp, en grupp per bok: (undermappens namn eller null, sökvägar).
     * Ligger det ljud överst räknas bara det. Undermappar är då arkiv, arbetsfiler och liknande.
     * Finns ljudet bara i undermappar blir varje undermapp en egen grupp, utom "CD 1", "CD 2" som hör ihop.
     */
    fun groups(paths: List<String>): List<Pair<String?, List<String>>> {
        val audio = paths.filter { p ->
            val x = parts(p)
            x.isNotEmpty() && isAudio(x.last()) && x.none { it == "__MACOSX" || it.startsWith(".") }
        }
        if (audio.isEmpty()) return emptyList()
        val depth = audio.minOf { parts(it).size }
        val byFolder = audio.filter { parts(it).size == depth }.groupBy { parts(it).dropLast(1) }
        if (byFolder.size == 1 || byFolder.keys.all { disc.matches(it.last()) }) return listOf(null to byFolder.values.flatten())
        return byFolder.map { (dir, files) -> dir.last() to files }
    }

    /** Samma saga oavsett "Saga 7" eller "Saga 07", å eller a, stora eller små bokstäver. */
    fun norm(title: String): String = java.text.Normalizer.normalize(title.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("0*(\\d+)"), "$1").replace(Regex("[^a-z0-9]+"), " ").trim()

    private val generic = setOf("saga", "ljudbok", "kapitel", "del", "och", "den", "som")
    private fun words(title: String) = norm(title).split(' ').filter { it.length >= 3 && it !in generic }.toSet()

    /** Samma bok med lite olika namn: "Hur allting började - ljudbok 1" och "Saga 01 - Hur allting började". */
    fun related(a: String, b: String): Boolean {
        val x = words(a); val y = words(b)
        return x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size >= minOf(2, x.size, y.size)
    }

    /** Platsen i en ny inläsning som är längre eller kortare än den gamla. */
    fun scale(pos: Int, oldMs: Int, newMs: Int): Int =
        if (oldMs <= 0) 0 else (pos.toLong() * newMs / oldMs).toInt().coerceIn(0, newMs)
}
