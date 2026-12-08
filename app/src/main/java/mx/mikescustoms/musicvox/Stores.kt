package mx.mikescustoms.musicvox

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** Datos propios que MusicVox pone encima de los del archivo (capa solo de la app, no toca los archivos). */
object MetadataStore {
    class Override(
        var title: String? = null, var artist: String? = null, var album: String? = null, var albumArtist: String? = null,
        var genre: String? = null, var year: Int? = null, var trackNumber: Int? = null, var cover: String? = null
    )

    private val items = HashMap<String, Override>()
    private lateinit var dir: File
    lateinit var coversDir: File; private set

    fun init(ctx: Context) {
        dir = ctx.filesDir
        coversDir = File(dir, "covers").apply { mkdirs() }
        val f = File(dir, "metadata.json")
        if (f.exists()) try {
            val o = JSONObject(f.readText())
            for (k in o.keys()) {
                val j = o.getJSONObject(k)
                items[k] = Override(j.optStr("title"), j.optStr("artist"), j.optStr("album"), j.optStr("albumArtist"),
                    j.optStr("genre"), j.optIntOrNull("year"), j.optIntOrNull("trackNumber"), j.optStr("cover"))
            }
        } catch (_: Exception) {}
    }

    fun override(id: String) = items[id]

    fun applyAll(list: List<Track>) = list.forEach { apply(it) }

    fun apply(t: Track) {
        val o = items[t.id] ?: return
        o.title?.let { t.title = it }; o.artist?.let { t.artist = it }; o.album?.let { t.album = it }
        o.albumArtist?.let { t.albumArtist = it }; o.genre?.let { t.genre = it }; o.year?.let { t.year = it }
        o.trackNumber?.let { t.trackNumber = it }
    }

    fun coverFile(t: Track): File? = items[t.id]?.cover?.let { File(coversDir, it) }?.takeIf { it.exists() }
    fun coverVersion(t: Track) = items[t.id]?.cover ?: ""
    fun hasCover(tracks: List<Track>) = tracks.any { items[it.id]?.cover != null }

    fun update(tracks: List<Track>, change: (Override, Track) -> Unit) {
        for (t in tracks) { val o = items.getOrPut(t.id) { Override() }; change(o, t) }
        tracks.forEach { apply(it) }
        save()
        LibraryStore.rebuild()
        Events.post(Events.LIBRARY)
    }

    fun setCover(img: Bitmap, tracks: List<Track>) {
        val side = minOf(maxOf(img.width, img.height), 1200)
        val k = side.toFloat() / maxOf(img.width, img.height)
        val r = Bitmap.createScaledBitmap(img, (img.width * k).toInt(), (img.height * k).toInt(), true)
        val name = UUID.randomUUID().toString() + ".jpg"
        File(coversDir, name).outputStream().use { r.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        ArtworkCache.invalidate()
        update(tracks) { o, _ -> o.cover = name }
    }

    fun removeCover(tracks: List<Track>) { ArtworkCache.invalidate(); update(tracks) { o, _ -> o.cover = null } }

    /** Quita todo lo que MusicVox agregó a estas canciones. */
    fun restore(tracks: List<Track>, ctx: Context) {
        tracks.forEach { items.remove(it.id) }
        save(); ArtworkCache.invalidate(); LibraryStore.reload(ctx)
    }

    private fun save() {
        val o = JSONObject()
        for ((k, v) in items) o.put(k, JSONObject().apply {
            v.title?.let { put("title", it) }; v.artist?.let { put("artist", it) }; v.album?.let { put("album", it) }
            v.albumArtist?.let { put("albumArtist", it) }; v.genre?.let { put("genre", it) }; v.year?.let { put("year", it) }
            v.trackNumber?.let { put("trackNumber", it) }; v.cover?.let { put("cover", it) }
        })
        File(dir, "metadata.json").writeText(o.toString())
        val used = items.values.mapNotNull { it.cover }.toSet()
        coversDir.listFiles()?.forEach { if (it.name !in used) it.delete() }
    }
}

fun JSONObject.optStr(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
fun JSONObject.optIntOrNull(k: String): Int? = if (has(k) && !isNull(k)) getInt(k) else null
fun JSONObject.optDoubleOrNull(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null

/** Estadísticas de escucha: reproducciones por canción y minutos por día. Mismo criterio que en iPhone. */
object PlayStats {
    class Entry(var plays: Int = 0, var seconds: Double = 0.0, var last: Long? = null, var title: String = "", var artist: String = "", var album: String = "")

    val entries = HashMap<String, Entry>()
    val daily = HashMap<String, Double>()
    private var currentId: String? = null
    private var sessionSeconds = 0.0
    private var sessionDuration = 0.0
    private var counted = false
    private var dirty = false
    private lateinit var file: File
    private val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "stats.json")
        if (file.exists()) try {
            val o = JSONObject(file.readText())
            val e = o.getJSONObject("entries")
            for (k in e.keys()) {
                val j = e.getJSONObject(k)
                entries[k] = Entry(j.optInt("plays"), j.optDouble("seconds", 0.0), if (j.has("last")) j.getLong("last") else null,
                    j.optString("title"), j.optString("artist"), j.optString("album"))
            }
            val d = o.getJSONObject("daily")
            for (k in d.keys()) daily[k] = d.getDouble(k)
        } catch (_: Exception) {}
        val tick = object : Runnable { override fun run() { save(); mainHandler.postDelayed(this, 15000) } }
        mainHandler.postDelayed(tick, 15000)
    }

    fun trackChanged(t: Track) {
        currentId = t.id; sessionSeconds = 0.0; sessionDuration = t.duration; counted = false
        val e = entries.getOrPut(t.id) { Entry() }
        e.title = t.title; e.artist = t.artist; e.album = t.album
    }

    /** Suma tiempo y cuenta una reproducción al pasar 30 s o la mitad de la canción. */
    fun listened(seconds: Double) {
        val id = currentId ?: return
        if (seconds <= 0 || seconds >= 5) return
        sessionSeconds += seconds
        entries[id]?.let { it.seconds += seconds }
        val d = day.format(Date())
        daily[d] = (daily[d] ?: 0.0) + seconds
        if (!counted && sessionSeconds >= minOf(30.0, maxOf(sessionDuration * 0.5, 5.0))) {
            counted = true
            entries[id]?.let { it.plays += 1; it.last = System.currentTimeMillis() }
        }
        dirty = true
    }

    fun plays(id: String) = entries[id]?.plays ?: 0
    fun lastPlayed(id: String) = entries[id]?.last

    fun secondsSince(days: Int): Double {
        val c = Calendar.getInstance()
        var total = 0.0
        repeat(days) { total += daily[day.format(c.time)] ?: 0.0; c.add(Calendar.DAY_OF_YEAR, -1) }
        return total
    }

    fun dailyMinutes(days: Int): List<Pair<Date, Double>> {
        val c = Calendar.getInstance(); c.add(Calendar.DAY_OF_YEAR, -(days - 1))
        return (0 until days).map { val d = c.time; val m = (daily[day.format(d)] ?: 0.0) / 60; c.add(Calendar.DAY_OF_YEAR, 1); d to m }
    }

    fun topTracks(limit: Int) = entries.filter { it.value.plays > 0 }.entries.sortedByDescending { it.value.plays }.take(limit)

    fun save() {
        if (!dirty) return
        dirty = false
        val e = JSONObject()
        for ((k, v) in entries) e.put(k, JSONObject().apply {
            put("plays", v.plays); put("seconds", v.seconds); v.last?.let { put("last", it) }
            put("title", v.title); put("artist", v.artist); put("album", v.album)
        })
        val d = JSONObject(); for ((k, v) in daily) d.put(k, v)
        try { file.writeText(JSONObject().put("entries", e).put("daily", d).toString()) } catch (_: Exception) {}
    }
}

/** Lista manual (como en Spotify): nombre, portada propia opcional y canciones en orden. */
class ManualPlaylist(val id: String, var name: String, var trackIds: MutableList<String>, var hasCover: Boolean = false, val created: Long = System.currentTimeMillis()) {
    val tracks get() = trackIds.mapNotNull { LibraryStore.track(it) }
}

object PlaylistStore {
    val manual = mutableListOf<ManualPlaylist>()
    private lateinit var dir: File
    val coversDir get() = File(dir, "listcovers").apply { mkdirs() }

    fun init(ctx: Context) {
        dir = ctx.filesDir
        val f = File(dir, "manual.json")
        if (f.exists()) try {
            val a = JSONArray(f.readText())
            for (i in 0 until a.length()) {
                val j = a.getJSONObject(i)
                val ids = j.getJSONArray("trackIds").let { arr -> MutableList(arr.length()) { arr.getString(it) } }
                manual.add(ManualPlaylist(j.getString("id"), j.getString("name"), ids, j.optBoolean("hasCover"), j.optLong("created")))
            }
        } catch (_: Exception) {}
    }

    fun save() {
        val a = JSONArray()
        manual.forEach { p -> a.put(JSONObject().put("id", p.id).put("name", p.name).put("trackIds", JSONArray(p.trackIds)).put("hasCover", p.hasCover).put("created", p.created)) }
        File(dir, "manual.json").writeText(a.toString())
        Events.post(Events.PLAYLISTS)
    }

    fun create(name: String, tracks: List<Track> = emptyList()): ManualPlaylist {
        val p = ManualPlaylist(UUID.randomUUID().toString(), name, tracks.map { it.id }.toMutableList())
        manual.add(0, p); save(); return p
    }

    fun add(tracks: List<Track>, to: ManualPlaylist) {
        for (t in tracks) if (t.id !in to.trackIds) to.trackIds.add(t.id)
        save()
    }

    fun delete(p: ManualPlaylist) { manual.remove(p); coverFile(p).delete(); save() }

    fun coverFile(p: ManualPlaylist) = File(coversDir, p.id + ".jpg")

    fun setCover(p: ManualPlaylist, img: Bitmap?) {
        if (img == null) { coverFile(p).delete(); p.hasCover = false }
        else {
            val side = minOf(img.width, img.height)
            val sq = Bitmap.createBitmap(img, (img.width - side) / 2, (img.height - side) / 2, side, side)
            val s = Bitmap.createScaledBitmap(sq, minOf(side, 900), minOf(side, 900), true)
            coverFile(p).outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            p.hasCover = true
        }
        save()
    }
}

// MARK: Listas inteligentes (mismas reglas que en iPhone)

class SmartRule(var field: Field, var op: Op, var value: String) {
    enum class Field(val label: String, val numeric: Boolean) {
        TITLE("Título", false), ARTIST("Artista", false), ALBUM("Álbum", false), GENRE("Género", false),
        YEAR("Año", true), PLAYS("Reproducciones", true), ADDED_DAYS("Días desde que se agregó", true),
        PLAYED_DAYS("Días sin escucharse", true), SOURCE("Origen (archivo / nube)", false), DURATION("Duración (minutos)", true);
        val key get() = when (this) { ADDED_DAYS -> "addedDays"; PLAYED_DAYS -> "playedDays"; else -> name.lowercase() }
        companion object { fun of(k: String) = values().firstOrNull { it.key == k } ?: TITLE }
    }
    enum class Op(val key: String, val label: String) {
        CONTAINS("contains", "contiene"), NOT_CONTAINS("notContains", "no contiene"), EQUALS("equals", "es"), GREATER("greater", "mayor que"), LESS("less", "menor que");
        companion object { fun of(k: String) = values().firstOrNull { it.key == k } ?: CONTAINS }
    }

    fun matches(t: Track): Boolean {
        if (field.numeric) {
            val now = System.currentTimeMillis()
            val v = when (field) {
                Field.YEAR -> t.year.toDouble()
                Field.PLAYS -> PlayStats.plays(t.id).toDouble()
                Field.ADDED_DAYS -> (now - t.dateAdded) / 86_400_000.0
                Field.PLAYED_DAYS -> PlayStats.lastPlayed(t.id)?.let { (now - it) / 86_400_000.0 } ?: 100_000.0
                else -> t.duration / 60
            }
            val x = value.replace(",", ".").toDoubleOrNull() ?: 0.0
            return when (op) { Op.GREATER -> v > x; Op.LESS -> v < x; Op.NOT_CONTAINS -> kotlin.math.abs(v - x) > 0.5; else -> kotlin.math.abs(v - x) < 0.5 }
        }
        val text = when (field) {
            Field.TITLE -> t.title; Field.ARTIST -> t.artist + " " + t.albumArtist; Field.ALBUM -> t.album; Field.GENRE -> t.genre
            else -> if (t.id.startsWith("c:")) "nube" else "archivo"
        }
        val a = text.sortKey(); val b = value.sortKey()
        return when (op) { Op.CONTAINS -> a.contains(b); Op.NOT_CONTAINS -> !a.contains(b); Op.EQUALS -> a == b; Op.GREATER -> a > b; Op.LESS -> a < b }
    }
}

class SmartPlaylist(val id: String = UUID.randomUUID().toString(), var name: String, var rules: MutableList<SmartRule>,
                    var matchAll: Boolean = true, var limit: Int = 0, var sort: Sort = Sort.RANDOM) {
    enum class Sort(val key: String, val label: String) {
        RANDOM("random", "Al azar"), MOST_PLAYED("mostPlayed", "Más escuchadas"), RECENTLY_ADDED("recentlyAdded", "Agregadas recientemente"),
        RECENTLY_PLAYED("recentlyPlayed", "Escuchadas recientemente"), TITLE("title", "Título"), ARTIST("artist", "Artista");
        companion object { fun of(k: String) = values().firstOrNull { it.key == k } ?: RANDOM }
    }

    fun tracks(all: List<Track>): List<Track> {
        var list = if (rules.isEmpty()) all else all.filter { t -> if (matchAll) rules.all { it.matches(t) } else rules.any { it.matches(t) } }
        list = when (sort) {
            Sort.RANDOM -> list.shuffled()
            Sort.MOST_PLAYED -> list.sortedByDescending { PlayStats.plays(it.id) }
            Sort.RECENTLY_ADDED -> list.sortedByDescending { it.dateAdded }
            Sort.RECENTLY_PLAYED -> list.sortedByDescending { PlayStats.lastPlayed(it.id) ?: 0L }
            Sort.TITLE -> list.sortedBy { it.title.lowercase() }
            Sort.ARTIST -> list.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.trackNumber }))
        }
        return if (limit > 0) list.take(limit) else list
    }
}

object SmartStore {
    val smart = mutableListOf<SmartPlaylist>()
    private lateinit var file: File

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "smart.json")
        if (file.exists()) try {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) {
                val j = a.getJSONObject(i)
                val r = j.getJSONArray("rules")
                val rules = MutableList(r.length()) { k -> r.getJSONObject(k).let { SmartRule(SmartRule.Field.of(it.getString("field")), SmartRule.Op.of(it.getString("op")), it.getString("value")) } }
                smart.add(SmartPlaylist(j.getString("id"), j.getString("name"), rules, j.optBoolean("matchAll", true), j.optInt("limit"), SmartPlaylist.Sort.of(j.optString("sort"))))
            }
            return
        } catch (_: Exception) {}
        smart.addAll(listOf(
            SmartPlaylist(name = "Más escuchadas", rules = mutableListOf(SmartRule(SmartRule.Field.PLAYS, SmartRule.Op.GREATER, "2")), limit = 50, sort = SmartPlaylist.Sort.MOST_PLAYED),
            SmartPlaylist(name = "Agregadas este mes", rules = mutableListOf(SmartRule(SmartRule.Field.ADDED_DAYS, SmartRule.Op.LESS, "30")), sort = SmartPlaylist.Sort.RECENTLY_ADDED),
            SmartPlaylist(name = "Nunca escuchadas", rules = mutableListOf(SmartRule(SmartRule.Field.PLAYS, SmartRule.Op.EQUALS, "0")), limit = 100, sort = SmartPlaylist.Sort.RANDOM),
            SmartPlaylist(name = "Mis archivos", rules = mutableListOf(SmartRule(SmartRule.Field.SOURCE, SmartRule.Op.EQUALS, "archivo")), sort = SmartPlaylist.Sort.ARTIST)
        ))
        save()
    }

    fun upsert(p: SmartPlaylist) { val i = smart.indexOfFirst { it.id == p.id }; if (i >= 0) smart[i] = p else smart.add(p); save() }
    fun delete(id: String) { smart.removeAll { it.id == id }; save() }

    fun save() {
        val a = JSONArray()
        smart.forEach { p ->
            val r = JSONArray(); p.rules.forEach { r.put(JSONObject().put("field", it.field.key).put("op", it.op.key).put("value", it.value)) }
            a.put(JSONObject().put("id", p.id).put("name", p.name).put("rules", r).put("matchAll", p.matchAll).put("limit", p.limit).put("sort", p.sort.key))
        }
        file.writeText(a.toString())
        Events.post(Events.PLAYLISTS)
    }
}

/** Mezclas automáticas a partir de la biblioteca y de lo que escuchas (iguales a iPhone). */
object Mixes {
    class Mix(val name: String, val detail: String, val tracks: List<Track>)

    fun all(): List<Mix> {
        val lib = LibraryStore.tracks
        if (lib.isEmpty()) return emptyList()
        val out = mutableListOf<Mix>()
        val fav = lib.filter { PlayStats.plays(it.id) > 0 }.sortedByDescending { PlayStats.plays(it.id) }
        if (fav.size >= 5) out.add(Mix("Tus favoritas", "Lo que más escuchas", fav.take(50).shuffled()))
        val month = 30 * 86_400_000L; val now = System.currentTimeMillis()
        val rediscover = lib.filter { t -> PlayStats.plays(t.id) >= 2 && (PlayStats.lastPlayed(t.id)?.let { now - it > month } ?: false) }
        if (rediscover.size >= 5) out.add(Mix("Redescubre", "Hace mucho que no suenan", rediscover.shuffled().take(50)))
        out.add(Mix("Recién llegadas", "Lo último que agregaste", lib.sortedByDescending { it.dateAdded }.take(40)))
        val unplayed = lib.filter { PlayStats.plays(it.id) == 0 }
        if (unplayed.size >= 5) out.add(Mix("Joyas sin escuchar", "Aún no les das play", unplayed.shuffled().take(50)))
        val byArtist = HashMap<String, Int>()
        for (t in fav) byArtist[t.albumArtist] = (byArtist[t.albumArtist] ?: 0) + PlayStats.plays(t.id)
        byArtist.maxByOrNull { it.value }?.key?.let { top ->
            val list = lib.filter { it.albumArtist == top }
            if (list.size >= 3) out.add(Mix("Mezcla de $top", "Tu artista más escuchado", list.shuffled()))
        }
        lib.filter { it.genre.isNotEmpty() }.groupBy { it.genre }.maxByOrNull { it.value.size }?.let { g ->
            if (g.value.size >= 8) out.add(Mix(g.key, "Tu género principal", g.value.shuffled().take(60)))
        }
        out.add(Mix("Al azar", "De toda tu biblioteca", lib.shuffled().take(60)))
        return out
    }
}
