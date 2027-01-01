package se.gbgbatel.fjarrkontroll

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Egen ljudbokspelare för filer som ligger på telefonen (mp3, m4a, m4b ...).
 * Minns var man slutade. Styrs av fjärrkontrollens knappar via MediaActions.
 */
object Audiobook {
    /** Sant när ljudboken är den som fjärrens play/nästa/föregående ska styra. */
    @Volatile var owns = false

    private var mp: MediaPlayer? = null
    private var files: List<Uri> = emptyList()
    private var index = 0
    private var key = ""
    private var saveJob: Job? = null
    /** Användaren vill lyssna. Spelaren själv svarar nej precis när en fil tar slut, så den går inte att fråga vid filbyte. */
    @Volatile private var wantPlay = false
    private var focusReq: AudioFocusRequest? = null
    private var appCtx: Context? = null

    val isPlaying: Boolean get() = try { mp?.isPlaying == true } catch (e: Exception) { false }
    val isLoaded: Boolean get() = mp != null

    data class Book(val id: String, val title: String, val uris: List<Uri>, val durs: List<Int> = emptyList()) {
        val totalMs: Int get() = durs.sum()
    }

    fun keyOf(uris: List<Uri>) = uris.joinToString("|").hashCode().toString()

    /** Filnamn sorterade så att "kap 2" kommer före "kap 10". */
    fun naturalSort(c: Context, uris: List<Uri>): List<Uri> =
        uris.sortedBy { displayName(c, it).lowercase().replace(Regex("\\d+")) { m -> m.value.padStart(8, '0') } }

    fun library(c: Context): List<Book> = try {
        val a = JSONArray(sp(c).getString("library", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val uris = parse(o.getString("uris"))
            val durs = o.optString("durs", "").split(",").mapNotNull { it.toIntOrNull() }.takeIf { it.size == uris.size } ?: emptyList()
            Book(o.getString("id"), o.getString("title"), uris, durs)
        }
    } catch (e: Exception) { emptyList() }

    /** Skyddar läs-ändra-spara av biblioteket. Skilt från spelarens lås, så att en lång hämtning aldrig blockerar knappar eller borttagning. */
    private val libLock = Any()

    private fun editLibrary(c: Context, f: (List<Book>) -> List<Book>) = synchronized(libLock) { saveLibrary(c, f(library(c))) }

    private fun saveLibrary(c: Context, l: List<Book>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("uris", serialize(it.uris)).put("durs", it.durs.joinToString(","))) }
        sp(c).edit().putString("library", a.toString()).apply()
    }

    /** Längd i ms för varje fil. Körs på bakgrundstråd. */
    fun durations(c: Context, uris: List<Uri>): List<Int> = uris.map { u ->
        try {
            val r = MediaMetadataRetriever()
            r.setDataSource(c, u)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
            r.release()
            d
        } catch (e: Exception) { DebugLog.log("Längd saknas: ${e.message}"); 0 }
    }

    /** Fyller i längderna för en bok som saknar dem (äldre böcker). */
    fun ensureDurations(c: Context, b: Book) {
        if (b.durs.size == b.uris.size) return
        val d = durations(c, b.uris)
        editLibrary(c) { l -> l.map { if (it.id == b.id) it.copy(durs = d) else it } }
    }

    private val coverCache = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    /** Omslagsbild som ligger inbäddad i första filen, annars null. Körs på bakgrundstråd. */
    fun cover(c: Context, b: Book): Bitmap? {
        coverCache[b.id]?.let { return it }
        return try {
            val r = MediaMetadataRetriever()
            r.setDataSource(c, b.uris[0])
            val bytes = r.embeddedPicture
            r.release()
            bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = 2 }) }?.also { coverCache[b.id] = it }
        } catch (e: Exception) { null }
    }

    /** Några få långa filer i en mapp är separata böcker (sagor), många korta är kapitel i samma bok. */
    private fun looksSeparate(durs: List<Int>) = durs.size in 2..40 && durs.all { it > 0 } && durs.average() >= 20 * 60_000

    private fun fileTitle(c: Context, u: Uri) = cleanTitle(displayName(c, u))

    private fun hasCover(c: Context, b: Book) = try {
        val r = MediaMetadataRetriever()
        r.setDataSource(c, b.uris[0])
        val has = r.embeddedPicture != null
        r.release()
        has
    } catch (e: Exception) { false }

    /**
     * Lägger till filer som en bok, eller som en bok per fil när de ser ut att vara separata böcker.
     * En hämtad bok som redan finns behålls med sin plats, och den nya kopian raderas.
     * fromLink: filerna kommer från en delad länk. Då ersätter en ny inläsning av samma bok den gamla.
     * Returnerar titlarna på det som faktiskt är nytt. Körs på bakgrundstråd.
     */
    fun addBooks(c: Context, title: String, uris: List<Uri>, skipRemoved: Boolean = false, fromLink: Boolean = false): List<String> {
        val durs = durations(c, uris)
        val new = if (looksSeparate(durs) || uris.size == 1)
            uris.mapIndexed { i, u -> Book(keyOf(listOf(u)), fileTitle(c, u), listOf(u), listOf(durs[i])) }
        else listOf(Book(keyOf(uris), title, uris, durs))
        val s = sp(c)
        fun norm(b: Book) = BookFiles.norm(fileTitle(c, b.uris[0]))
        fun own(b: Book) = b.uris.size == 1 && b.uris[0].scheme == "file"
        val removed = (s.getStringSet("removed", null) ?: emptySet()).map { BookFiles.norm(it) }
        val added = ArrayList<String>()
        synchronized(libLock) {
        var lib = library(c)
        for (n in new) {
            if (lib.any { it.id == n.id }) continue
            val name = norm(n)
            val dup = lib.firstOrNull { it.uris.size == n.uris.size && it.totalMs == n.totalMs &&
                (norm(it) == name || n.uris.size == 1 && n.totalMs >= 10 * 60_000 && BookFiles.related(fileTitle(c, it.uris[0]), fileTitle(c, n.uris[0]))) }
            val gone = skipRemoved && name in removed && lib.none { norm(it) == name } || "$name|${n.totalMs}" in (s.getStringSet("replaced", null) ?: emptySet())
            val old = if (!fromLink || !own(n) || gone) null
                else if (dup != null) dup.takeIf { own(it) && !hasCover(c, it) && hasCover(c, n) }       // samma ljud, men nu med omslag
                else lib.firstOrNull { own(it) && norm(it) == name && it.totalMs > 0 && n.totalMs > 0 }   // ny inläsning
            when {
                // Byt inte fil mitt i lyssningen, det görs vid nästa synk.
                old != null && old.id == key && isPlaying -> deleteOwnFiles(n)
                old != null -> { lib = lib.map { if (it.id == old.id) swap(c, old, n) else it }; saveLibrary(c, lib); deleteOwnFiles(old); added += n.title }
                dup != null || gone -> deleteOwnFiles(n)
                else -> { lib = lib + n; added += n.title }
            }
        }
        saveLibrary(c, lib)
        }
        return added
    }

    /** Låter den nya filen ta över den gamla bokens plats, och namnet om man har bytt det. */
    private fun swap(c: Context, old: Book, new: Book): Book {
        val s = sp(c)
        if (old.id == key) { release(c, save = true); owns = false; key = ""; files = emptyList(); BookSession.update(c) }
        val e = s.edit()
        if (s.getBoolean("${old.id}.done", false)) e.putBoolean("${new.id}.done", true)
        else e.putInt("${new.id}.p", BookFiles.scale(s.getInt("${old.id}.p", 0), old.totalMs, new.totalMs))
        if (s.getString("last", null) == old.id) e.putString("last", new.id)
        if (old.totalMs != new.totalMs)
            e.putStringSet("replaced", (s.getStringSet("replaced", null) ?: emptySet()) + "${BookFiles.norm(fileTitle(c, old.uris[0]))}|${old.totalMs}")
        e.remove("${old.id}.i").remove("${old.id}.p").remove("${old.id}.done").apply()
        DebugLog.log("Ljudbok: ${old.title} ersatt av en ny inläsning")
        return if (old.title == fileTitle(c, old.uris[0])) new else new.copy(title = old.title)
    }

    fun sorted(l: List<Book>) = l.sortedBy { it.title.lowercase().replace(Regex("\\d+")) { m -> m.value.padStart(8, '0') } }

    fun lastId(c: Context): String? = sp(c).getString("last", null)

    /** Delade mappar som appen själv hämtar nya böcker från. */
    fun links(c: Context): Set<String> = sp(c).getStringSet("links", null) ?: emptySet()
    fun setLinks(c: Context, l: Set<String>) = sp(c).edit().putStringSet("links", l).apply()

    fun autoFetch(c: Context) = sp(c).getBoolean("autoFetch", true)
    fun setAutoFetch(c: Context, on: Boolean) = sp(c).edit().putBoolean("autoFetch", on).apply()

    /** Hämtar från alla sparade länkar. Returnerar titlarna på nya böcker. Körs på bakgrundstråd. */
    fun fetchNew(c: Context, progress: (Int) -> Unit): List<String> {
        val all = links(c)
        var err: Exception? = null
        var ok = 0
        val new = all.flatMap { url ->
            try {
                download(c, url, progress).flatMap { (title, files) -> addBooks(c, title, files, skipRemoved = true, fromLink = true) }.also { ok++ }
            } catch (e: Exception) { DebugLog.log("Hämtning: ${e.message}"); err = e; emptyList() }   // en död länk ska inte stoppa de andra
        }
        if (ok == 0) err?.let { throw it }
        return new
    }

    /**
     * Automatisk synk, bara på wifi och inte medan en bok spelar. Dropbox lämnar bara ut hela mappen på en gång,
     * så en liten mapp (under 200 MB) kollas var tredje timme och en stor en gång per natt.
     * Anropas av tjänsten några gånger i minuten.
     */
    fun autoSync(c: Context) {
        if (links(c).isEmpty() || !autoFetch(c) || isPlaying || BookFetch.status != null || !syncing.compareAndSet(false, true)) return
        try { syncIfDue(c) } finally { syncing.set(false) }
    }

    private val syncing = java.util.concurrent.atomic.AtomicBoolean(false)

    fun onWifi(c: Context): Boolean {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    private fun syncIfDue(c: Context) {
        val s = sp(c)
        val since = System.currentTimeMillis() - s.getLong("fetchAt", 0)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val due = if (s.getLong("fetchBytes", 0) < 200_000_000L) since > 3 * 3600_000L else since > 12 * 3600_000L && hour in 2..5
        if (!due) return
        if (!onWifi(c)) return
        s.edit().putLong("fetchAt", System.currentTimeMillis()).apply()
        try { DebugLog.log("Ljudbokssynk, nya: ${fetchNew(c) {}}") } catch (e: Exception) { DebugLog.log("Ljudbokssynk: ${e.message}") }
    }

    /** Kopierar delade filer till appens lagring (åtkomsten till en delad fil är bara tillfällig). Körs på bakgrundstråd. */
    fun importShared(c: Context, uris: List<Uri>): Pair<String, List<Uri>> {
        val dir = java.io.File(c.filesDir, "books/" + System.currentTimeMillis()).also { it.mkdirs() }
        try {
            val out = naturalSort(c, uris).mapIndexed { i, u ->
                var name = displayName(c, u).replace(Regex("[/\\\\:*?\"<>|]"), "_")
                if (!isAudioName(name)) name += ".mp3"
                val f = java.io.File(dir, (i + 1).toString().padStart(4, '0') + "_" + name)
                (c.contentResolver.openInputStream(u) ?: throw java.io.IOException("filen kan inte läsas")).use { inp -> f.outputStream().use { inp.copyTo(it) } }
                Uri.fromFile(f)
            }
            return fileTitle(c, out[0]) to out
        } catch (e: Exception) { dir.deleteRecursively(); throw e }
    }

    fun rename(c: Context, id: String, title: String) =
        editLibrary(c) { l -> l.map { if (it.id == id) it.copy(title = title) else it } }

    /** Gör varje fil till en egen bok. Platsen i den fil man var i följer med. */
    fun split(c: Context, id: String) {
        val b = library(c).firstOrNull { it.id == id } ?: return
        if (b.uris.size < 2) return
        if (id == key) { pause(); release(c, save = false); owns = false; key = "" }
        val s = sp(c)
        val at = s.getInt("$id.i", 0)
        val e = s.edit()
        val parts = b.uris.mapIndexed { i, u ->
            val k = keyOf(listOf(u))
            if (i == at) e.putInt("$k.p", s.getInt("$id.p", 0))
            if (i < at) e.putBoolean("$k.done", true)
            if (i == at && s.getString("last", null) == id) e.putString("last", k)
            Book(k, fileTitle(c, u), listOf(u), listOf(b.durs.getOrElse(i) { 0 }))
        }
        e.remove("$id.i").remove("$id.p").remove("$id.done").apply()
        editLibrary(c) { l -> l.flatMap { if (it.id == id) parts else listOf(it) } }
    }

    /**
     * Fyller i längder som saknas och delar upp mappar som lades in innan appen kunde skilja på bok och kapitel.
     * Returnerar sant om en klump togs bort, så att mappen behöver hämtas på nytt.
     */
    fun upgrade(c: Context): Boolean {
        // Äldre versioner tog med undermappar och programfiler, och då blev hela den delade mappen en enda bok.
        val lumps = if (links(c).isEmpty()) emptyList() else library(c).filter { b -> b.uris.size > 1 && b.uris.any { it.scheme == "file" && !BookFiles.isAudio(it.path ?: "") } }
        if (lumps.isNotEmpty()) {
            lumps.forEach { DebugLog.log("Ljudbok: tar bort klumpen ${it.title}"); removeBook(c, it.id) }
            sp(c).edit().remove("fetchAt").remove("fetchBytes").apply()
        }
        library(c).forEach { ensureDurations(c, it) }
        if (!sp(c).getBoolean("splitDone", false)) {
            library(c).filter { looksSeparate(it.durs) }.forEach { split(c, it.id) }
            sp(c).edit().putBoolean("splitDone", true).apply()
        }
        return lumps.isNotEmpty()
    }

    private fun deleteOwnFiles(b: Book) = b.uris.forEach { u ->
        if (u.scheme == "file") try {
            java.io.File(u.path!!).let { f -> f.delete(); f.parentFile?.takeIf { it.listFiles()?.isEmpty() == true }?.delete() }
        } catch (_: Exception) {}
    }

    /** Tar bort boken ur biblioteket och raderar filerna om appen själv har sparat dem. Körs på bakgrundstråd. */
    fun removeBook(c: Context, id: String) {
        if (id == key) { wantPlay = false; release(c, save = false); owns = false; key = ""; files = emptyList(); BookSession.update(c) }
        val b = library(c).firstOrNull { it.id == id } ?: return
        // Kom ihåg borttagna böcker, så att den automatiska hämtningen inte lägger tillbaka dem.
        val name = fileTitle(c, b.uris[0])
        synchronized(libLock) {
            val s = sp(c)
            val e = s.edit()
            // Gäller bara en bok i en fil. En klump heter som sin första saga, och den ska gå att hämta igen.
            if (b.uris.size == 1) e.putStringSet("removed", (s.getStringSet("removed", null) ?: emptySet()) + name)
            e.remove("$id.i").remove("$id.p").remove("$id.done").apply()
            saveLibrary(c, library(c).filter { it.id != id })
        }
        deleteOwnFiles(b)
        DebugLog.log("Ljudbok borttagen: ${b.title}")
    }

    /** Boken en knapp ska starta. Tomt val, eller en bok som inte längre finns i biblioteket, betyder den man lyssnar på nu. */
    fun bookFor(c: Context, param: String): Book? {
        if (!sp(c).getBoolean("splitDone", false)) upgrade(c)
        val id = if (param.isBlank()) null else keyOf(parse(param))
        return library(c).firstOrNull { it.id == id } ?: lastBook(c)
    }

    /**
     * Engångsbyte: en ensam bokknapp var låst till den bok som valdes när den ställdes in och startade alltid om den.
     * Nu följer den med till boken man lyssnar på. Har man flera bokknappar rörs bara de som pekar på en borttagen bok.
     */
    fun followCurrent(c: Context, prefs: AppPrefs) {
        if (sp(c).getBoolean("followDone", false)) return
        val ids = library(c).map { it.id }.toSet()
        val short = (0 until 5).filter { prefs.action(it).type == ActionType.AUDIOBOOK && prefs.action(it).param.isNotBlank() }
        val long = LONG_SLOTS.filter { s -> prefs.longAction(s)?.let { it.type == ActionType.AUDIOBOOK && it.param.isNotBlank() } == true }
        val single = short.size + long.size == 1
        val now = ButtonAction(ActionType.AUDIOBOOK, "", CURRENT)
        short.forEach { if (single || keyOf(parse(prefs.action(it).param)) !in ids) prefs.setAction(it, now) }
        long.forEach { if (single || keyOf(parse(prefs.longAction(it)!!.param)) !in ids) prefs.setLongAction(it, now) }
        sp(c).edit().putBoolean("followDone", true).apply()
    }

    const val CURRENT = "den du lyssnar på"

    fun lastBook(c: Context): Book? {
        val id = sp(c).getString("last", null)
        val l = sorted(library(c))
        val at = l.indexOfFirst { it.id == id }
        // Ingen känd senaste bok: helst en påbörjad, annars första som inte är klar.
        if (at < 0) return l.firstOrNull { sp(c).getInt("${it.id}.p", 0) > 5000 || sp(c).getInt("${it.id}.i", 0) > 0 }
            ?: l.firstOrNull { !sp(c).getBoolean("${it.id}.done", false) } ?: l.firstOrNull()
        // Är den senaste boken slut fortsätter knappen med nästa som inte är klar.
        if (sp(c).getBoolean("$id.done", false)) l.drop(at + 1).firstOrNull { !sp(c).getBoolean("${it.id}.done", false) }?.let { return it }
        return l[at]
    }

    /** Ljudfilerna i en mapp (Storage Access Framework-träd), i filnamnsordning. Returnerar (mappnamn, filer). */
    fun folderFiles(c: Context, tree: Uri): Pair<String, List<Uri>> {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val ext = listOf(".mp3", ".m4a", ".m4b", ".aac", ".ogg", ".opus", ".wav", ".flac")
        val out = ArrayList<Pair<String, Uri>>()
        c.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use {
            while (it.moveToNext()) {
                val name = it.getString(1) ?: continue
                val mime = it.getString(2) ?: ""
                if (mime.startsWith("audio/") || ext.any { e -> name.lowercase().endsWith(e) })
                    out += name to DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
            }
        }
        val folder = try {
            c.contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, docId), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (e: Exception) { null } ?: "Ljudbok"
        val sorted = out.sortedBy { it.first.lowercase().replace(Regex("\\d+")) { m -> m.value.padStart(8, '0') } }.map { it.second }
        return folder to sorted
    }

    /** Dropbox-länkar delas med dl=0 (webbsida); dl=1 ger själva filen (en mapp blir en zip). */
    fun directUrl(u: String): String {
        val t = u.trim()
        if (!t.contains("dropbox.com")) return t
        return if (Regex("([?&])dl=\\d").containsMatchIn(t)) t.replace(Regex("([?&])dl=\\d"), "$1dl=1")
        else t + (if (t.contains("?")) "&" else "?") + "dl=1"
    }

    fun isFolderLink(u: String) = u.contains("dropbox.com") && (u.contains("/scl/fo/") || u.contains("/sh/"))

    private fun headerName(cd: String?): String? {
        if (cd == null) return null
        Regex("filename\\*=(?:UTF-8|utf-8)''([^;]+)").find(cd)?.let { return java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }
        Regex("filename=\"?([^\";]+)\"?").find(cd)?.let { return it.groupValues[1] }
        return null
    }

    private fun isAudioName(n: String) = BookFiles.isAudio(n)

    /**
     * Hämtar en delad länk (Dropbox m.fl.) till appens egen lagring. En zip (delad mapp) packas upp.
     * Returnerar (titel, filer) för varje bok eller mapp med böcker. Körs på bakgrundstråd. progress får hämtade MB.
     */
    fun download(c: Context, url: String, progress: (Int) -> Unit): List<Pair<String, List<Uri>>> {
        val dir = java.io.File(c.filesDir, "books/" + System.currentTimeMillis()).also { it.mkdirs() }
        try {
            val con = java.net.URL(directUrl(url)).openConnection() as java.net.HttpURLConnection
            con.connectTimeout = 20000; con.readTimeout = 30000; con.instanceFollowRedirects = true
            con.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Fjarrkontroll")
            if (con.responseCode !in 200..299) throw java.io.IOException("Servern svarade ${con.responseCode}")
            var name = headerName(con.getHeaderField("Content-Disposition")) ?: java.net.URLDecoder.decode(con.url.path.substringAfterLast('/'), "UTF-8").ifBlank { "ljudbok" }
            name = name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
            val tmp = java.io.File(dir, "download.tmp")
            var total = 0L
            con.inputStream.use { inp -> tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var n: Int
                while (inp.read(buf).also { n = it } > 0) { out.write(buf, 0, n); total += n; progress((total / 1_000_000).toInt()) }
            } }
            if (isFolderLink(url)) sp(c).edit().putLong("fetchBytes", total).putLong("fetchAt", System.currentTimeMillis()).apply()
            val head = ByteArray(4)
            val got = tmp.inputStream().use { it.read(head) }
            val magicZip = got == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() == 3 && head[3].toInt() == 4
            DebugLog.log("Hämtade $total byte, namn=$name, typ=${con.contentType}, zip-signatur=$magicZip")
            if (!magicZip && got >= 1 && head[0] == '<'.code.toByte()) throw java.io.IOException("Länken gav en webbsida, inte filer")
            if (!magicZip) {
                if (!isAudioName(name)) name += ".mp3"
                val f = java.io.File(dir, name); tmp.renameTo(f)
                return listOf(cleanTitle(name) to listOf(Uri.fromFile(f)))
            }
            // Android 14+ avvisar zip-poster med konstiga sökvägar (t.ex. ".." i filnamn). Vi använder bara filnamnet själva.
            if (android.os.Build.VERSION.SDK_INT >= 34) try { dalvik.system.ZipPathValidator.clearCallback() } catch (_: Throwable) {}
            val out = ArrayList<Pair<String, List<Uri>>>()
            // ZipFile läser filregistret sist i zippen, så det klarar Dropboxs strömmade zippar (ZipInputStream tappar ofta filer där).
            java.util.zip.ZipFile(tmp).use { z ->
                val names = z.entries().toList().filter { !it.isDirectory }.map { it.name }
                val groups = BookFiles.groups(names)
                val kept = groups.flatMap { it.second }.toSet()
                DebugLog.log("Zip: ${kept.size} av ${names.size} filer är ljudböcker. Hoppade över: " + names.filter { it !in kept }.take(30).joinToString(", "))
                var no = 0
                groups.forEach { (folder, paths) ->
                    val files = paths.map { p ->
                        val base = p.substringAfterLast('/').substringAfterLast('\\')
                        val f = java.io.File(dir, (++no).toString().padStart(4, '0') + "_" + base.replace(Regex("[/\\\\:*?\"<>|]"), "_"))
                        z.getInputStream(z.getEntry(p)).use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                        p to f
                    }
                    // Sorteras på sökvägen (utan löpnumret), så att "kap 2" kommer före "kap 10" och "CD 1" före "CD 2".
                    val sorted = files.sortedBy { it.first.lowercase().replace(Regex("\\d+")) { m -> m.value.padStart(8, '0') } }
                    out += (folder ?: cleanTitle(name)) to sorted.map { Uri.fromFile(it.second) }
                }
            }
            tmp.delete()
            if (out.isEmpty()) throw java.io.IOException("Länken innehöll inga ljudfiler")
            return out
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    // Läge för gränssnittet
    val currentId: String get() = key
    val positionMs: Int get() = try { mp?.currentPosition ?: 0 } catch (e: Exception) { 0 }
    val durationMs: Int get() = try { mp?.duration ?: 0 } catch (e: Exception) { 0 }
    val fileNo: Int get() = index + 1
    val fileCount: Int get() = files.size

    fun seekTo(ms: Int) { try { mp?.seekTo(ms.coerceIn(0, durationMs)); appCtx?.let { c -> sp(c).edit().putInt("$key.i", index).putInt("$key.p", ms.coerceIn(0, durationMs)).apply(); BookSession.update(c, ms) } } catch (_: Exception) {} }

    fun fmt(ms: Int): String {
        val t = ms / 1000
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    private fun sp(c: Context) = c.getSharedPreferences("audiobook", Context.MODE_PRIVATE)

    fun serialize(uris: List<Uri>): String = uris.joinToString("|") { it.toString() }
    fun parse(s: String): List<Uri> = s.split("|").filter { it.isNotBlank() }.map { Uri.parse(it) }

    fun displayName(c: Context, u: Uri): String = if (u.scheme == "file") {
        java.io.File(u.path ?: "").name.replace(Regex("^\\d{4}_"), "")   // hämtade filer har ett löpnummer först
    } else try {
        c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: u.lastPathSegment ?: "Ljudbok"
    } catch (e: Exception) { "Ljudbok" }

    fun cleanTitle(n: String): String = n.substringBeforeLast('.').replace('_', ' ').trim()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            DebugLog.log("Ljudbok: tappade ljudfokus ($change), pausar")
            if (change == AudioManager.AUDIOFOCUS_LOSS) focusReq = null
            pause()
        }
    }

    private fun requestFocus(c: Context) {
        if (focusReq != null) return
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs())
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusReq = req
        am.requestAudioFocus(req)
    }

    private fun abandonFocus(c: Context) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        focusReq?.let { am.abandonAudioFocusRequest(it) }
        focusReq = null
    }

    private fun attrs() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Öppnar fil nr i i listan och hoppar till ms. Måste köras utanför huvudtråden (kan ta en stund). */
    @Synchronized
    private fun load(c: Context, i: Int, posMs: Int): Boolean {
        release(c, save = false, keepFocus = true)     // ljudfokus behålls vid filbyte, annars kan spelaren pausa sig själv
        val p = MediaPlayer()
        return try {
            p.setAudioAttributes(attrs())
            p.setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK)
            p.setDataSource(c, files[i])
            p.prepare()
            if (posMs in 1 until p.duration) p.seekTo(posMs)
            p.setOnCompletionListener { if (mp === p) onDone() }
            p.setOnErrorListener { _, w, e -> DebugLog.log("Ljudbok: fel $w/$e"); true }
            mp = p
            index = i
            DebugLog.log("Ljudbok: fil ${i + 1}/${files.size} från ${posMs / 1000} s")
            true
        } catch (e: Exception) {
            DebugLog.log("Ljudbok: kunde inte öppna fil: ${e.javaClass.simpleName} ${e.message}")
            try { p.release() } catch (_: Exception) {}
            false
        }
    }

    private fun onDone() {
        val c = appCtx ?: return
        if (index + 1 < files.size) {
            DebugLog.log("Ljudbok: nästa fil ${index + 2}/${files.size}")
            if (load(c, index + 1, 0)) resume(c)
        } else {
            DebugLog.log("Ljudbok: slut")
            wantPlay = false
            sp(c).edit().putBoolean("$key.done", true).remove("$key.i").remove("$key.p").apply()
            release(c, save = false)
            BookSession.update(c)
        }
    }

    private fun startSaving(c: Context) {
        saveJob?.cancel()
        saveJob = RemoteLink.scope.launch {
            while (true) { delay(5000); save(c) }
        }
    }

    private fun save(c: Context) {
        val p = mp ?: return
        try { sp(c).edit().putInt("$key.i", index).putInt("$key.p", p.currentPosition).apply() } catch (_: Exception) {}
    }

    @Synchronized
    private fun release(c: Context, save: Boolean, keepFocus: Boolean = false) {
        saveJob?.cancel(); saveJob = null
        if (save) save(c)
        try { mp?.release() } catch (_: Exception) {}
        mp = null
        if (!keepFocus) abandonFocus(c)
    }

    /**
     * Förbereder boken. Samma bok som redan spelar: pausa. Returnerar (vad som ska sägas, ska uppspelning startas efteråt).
     * Anroparen säger texten och anropar sedan resume(). Körs på en bakgrundstråd.
     */
    fun toggleBook(c: Context, uris: List<Uri>): Pair<String, Boolean> {
        appCtx = c.applicationContext
        if (uris.isEmpty()) return "Ingen ljudbok vald" to false
        val k = uris.joinToString("|").hashCode().toString()
        if (isLoaded && k == key) {
            sp(c).edit().putString("last", k).apply()
            return if (isPlaying) { pause(); "Pausad" to false } else { owns = true; bookTitle(c) to true }
        }
        wantPlay = false
        key = k
        files = uris
        val s = sp(c)
        s.edit().putString("last", k).apply()
        if (s.getBoolean("$k.done", false)) s.edit().remove("$k.done").putInt("$k.i", 0).putInt("$k.p", 0).apply()
        speed = s.getFloat("speed", 1f)
        val i = s.getInt("$k.i", 0).coerceIn(0, uris.size - 1)
        val pos = s.getInt("$k.p", 0)
        if (!load(c, i, pos)) { key = ""; return "Kunde inte öppna ljudboken" to false }
        owns = true
        val min = pos / 60000
        return (if (pos > 5000) "${bookTitle(c)}. Fortsätter efter $min minuter" else "${bookTitle(c)}. Börjar från början") to true
    }

    fun resume(c: Context) {
        val p = mp ?: return
        owns = true
        wantPlay = true
        requestFocus(c)
        try { p.start(); applySpeed(); startSaving(c); BookSession.update(c) } catch (e: Exception) { DebugLog.log("Ljudbok start: ${e.message}") }
    }

    @Volatile var speed = 1f
    fun speedNow(c: Context): Float = sp(c).getFloat("speed", 1f)

    private fun applySpeed() {
        try { mp?.let { it.playbackParams = it.playbackParams.setSpeed(speed) } } catch (e: Exception) { DebugLog.log("Hastighet: ${e.message}") }
    }

    fun setSpeed(c: Context, f: Float) {
        speed = f
        sp(c).edit().putFloat("speed", f).apply()
        if (isPlaying) applySpeed()
        BookSession.update(c)
    }

    private var sleepJob: Job? = null
    @Volatile private var sleepEnd = 0L

    fun setSleep(minutes: Int) {
        sleepJob?.cancel(); sleepJob = null; sleepEnd = 0
        if (minutes > 0) {
            sleepEnd = System.currentTimeMillis() + minutes * 60_000L
            sleepJob = RemoteLink.scope.launch { delay(minutes * 60_000L); pause(); sleepEnd = 0 }
        }
    }

    fun sleepLeftMin(): Int = if (sleepEnd == 0L) 0 else ((sleepEnd - System.currentTimeMillis()) / 60_000 + 1).toInt()

    /** Plats i hela boken (ms), levande om boken spelas, annars den sparade. */
    fun bookPos(c: Context, b: Book): Int {
        val s = sp(c)
        if (s.getBoolean("${b.id}.done", false)) return b.totalMs
        val live = b.id == key && mp != null
        val i = if (live) index else s.getInt("${b.id}.i", 0)
        val p = if (live) positionMs else s.getInt("${b.id}.p", 0)
        return b.durs.take(i).sum() + p
    }

    /** Hoppa till en plats i hela boken. Körs på bakgrundstråd. */
    fun seekTotal(c: Context, b: Book, ms: Int) {
        var rem = ms.coerceIn(0, b.totalMs)
        var i = 0
        while (i < b.durs.size - 1 && rem >= b.durs[i]) { rem -= b.durs[i]; i++ }
        if (b.id == key && isLoaded) {
            if (i == index) seekTo(rem)
            else { val was = wantPlay; if (load(c, i, rem)) { if (was) resume(c) else save(c) } }
        } else sp(c).edit().putInt("${b.id}.i", i).putInt("${b.id}.p", rem).remove("${b.id}.done").apply()
    }

    /** Nästa (delta=1) eller föregående (delta=-1) fil. Föregående går först till filens början. Körs på bakgrundstråd. */
    fun skipFile(c: Context, delta: Int) {
        if (!isLoaded) return
        if (delta < 0 && positionMs > 3000) { seekTo(0); return }
        val n = index + delta
        if (n !in files.indices) { if (delta < 0) seekTo(0); return }
        val was = wantPlay
        if (load(c, n, 0)) { if (was) resume(c) else save(c) }
    }

    fun fmtHm(ms: Int): String {
        val m = (ms / 60000).coerceAtLeast(0)
        return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
    }

    fun pause() {
        wantPlay = false
        val c = appCtx
        try { if (mp?.isPlaying == true) mp?.pause() } catch (_: Exception) {}
        saveJob?.cancel(); saveJob = null
        if (c != null) { save(c); BookSession.update(c) }
    }

    /** Play/paus när ljudboken styr. */
    fun toggle(c: Context) { if (isPlaying) pause() else resume(c) }

    fun seekBy(deltaMs: Int) {
        val p = mp ?: return
        try {
            val dur = p.duration
            val t = p.currentPosition + deltaMs
            val c = appCtx
            if (t < 0 && index > 0 && c != null) {            // bakåt förbi filens början: föregående fil
                val was = wantPlay
                if (load(c, index - 1, 0)) { val d = mp!!.duration; mp?.seekTo((d + t).coerceAtLeast(0)); if (was) resume(c) }
                return
            }
            if (t >= dur && c != null) {                       // framåt förbi slutet: nästa fil, annars stanna strax före slutet
                if (index + 1 < files.size) { val was = wantPlay; if (load(c, index + 1, 0)) { if (was) resume(c) else save(c) } }
                else seekTo((dur - 1000).coerceAtLeast(0))
                return
            }
            seekTo(t.coerceAtLeast(0))
        } catch (e: Exception) { DebugLog.log("Ljudbok seek: ${e.message}") }
    }

    /** Hoppa till fil nr i i boken som är laddad. Körs på bakgrundstråd. */
    fun goToFile(c: Context, i: Int) { if (isLoaded && i in files.indices && load(c, i, 0)) resume(c) }

    /** Bokens namn i biblioteket (för låsskärmen), annars filens. */
    fun bookTitle(c: Context): String = library(c).firstOrNull { it.id == key }?.title ?: title(c)

    fun title(c: Context): String =
        if (files.isEmpty()) "Ljudbok" else cleanTitle(displayName(c, files[index]))

    fun status(c: Context): String {
        val p = mp ?: return "Ingen ljudbok"
        val min = try { p.currentPosition / 60000 } catch (e: Exception) { 0 }
        return "${if (isPlaying) "" else "Pausad. "}Ljudbok, ${title(c)}. $min minuter in."
    }

    /** Annan app tar över: pausa och släpp styrningen. */
    fun yield() {
        pause()
        owns = false
    }
}
