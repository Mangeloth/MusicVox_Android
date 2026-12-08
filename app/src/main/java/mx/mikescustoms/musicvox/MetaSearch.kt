package mx.mikescustoms.musicvox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Un álbum encontrado en internet. */
class AlbumCandidate(
    val source: Source, val id: String, val title: String, val artist: String, val year: Int, val genre: String,
    val trackCount: Int, val thumbUrl: String?, val coverUrl: String?, var region: String = "", var score: Double = 0.0
) {
    enum class Source(val label: String) { DEEZER("Deezer"), ITUNES("iTunes"), MUSICBRAINZ("MusicBrainz"), DISCOGS("Discogs"), LASTFM("Last.fm") }
    val sourceLabel get() = if (region.isEmpty()) source.label else "${source.label} ${region.uppercase()}"
    /** Qué tan seguido trae carátula esta fuente (para desempatar). */
    val coverTrust get() = when (source) { Source.ITUNES, Source.DEEZER -> 3; Source.DISCOGS -> 2; else -> 1 }
}

class AlbumDetails(val genre: String, val year: Int, val tracks: List<Triple<Int, Int, String>>)  // disco, número, título

/** Búsqueda de datos y carátulas en Deezer, iTunes, MusicBrainz, Discogs y Last.fm (igual que en iPhone). */
object MetaSearch {
    private val pool = Executors.newFixedThreadPool(6)
    private lateinit var prefs: android.content.SharedPreferences
    fun init(ctx: Context) { prefs = ctx.getSharedPreferences("meta", Context.MODE_PRIVATE) }

    var discogsToken: String get() = prefs.getString("discogsToken", "") ?: ""; set(v) { prefs.edit().putString("discogsToken", v.trim()).apply() }
    var lastfmKey: String get() = prefs.getString("lastfmKey", "") ?: ""; set(v) { prefs.edit().putString("lastfmKey", v.trim()).apply() }
    val itunesCountries = listOf("mx", "us", "es", "gb", "jp", "br", "ar", "de")

    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "MusicVox/1.0 (Android; uso personal)")
        return try { if (c.responseCode in 200..299) c.inputStream.bufferedReader().readText() else null } catch (_: Exception) { null } finally { c.disconnect() }
    }
    fun json(url: String): Any? = get(url)?.trim()?.let { s -> try { if (s.startsWith("[")) JSONArray(s) else JSONObject(s) } catch (_: Exception) { null } }
    fun image(url: String): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "MusicVox/1.0 (Android; uso personal)")
        return try { if (c.responseCode in 200..299) c.inputStream.use { BitmapFactory.decodeStream(it) } else null } catch (_: Exception) { null } finally { c.disconnect() }
    }
    private fun q(base: String, vararg kv: Pair<String, String>) = base + "?" + kv.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }
    private fun clean(a: String) = if (a == "Artista desconocido") "" else a
    private fun JSONObject.arr(k: String) = optJSONArray(k)?.let { a -> List(a.length()) { a.optJSONObject(it) }.filterNotNull() } ?: emptyList()
    private fun yearOf(s: String?) = s?.take(4)?.toIntOrNull() ?: 0

    /** Busca en todas las fuentes a la vez (en segundo plano) y ordena por parecido. */
    fun searchAlbums(album: String, artist: String, cb: (List<AlbumCandidate>) -> Unit) {
        pool.execute {
            val out = searchSync(album, artist)
            onMain { cb(out) }
        }
    }

    fun searchSync(album: String, artist: String): List<AlbumCandidate> {
        val jobs = mutableListOf<Callable<List<AlbumCandidate>>>(
            Callable { safe { deezer(album, artist) } }, Callable { safe { itunesAll(album, artist) } }, Callable { safe { musicbrainz(album, artist) } })
        if (discogsToken.isNotEmpty()) jobs.add(Callable { safe { discogs(album, artist) } })
        if (lastfmKey.isNotEmpty()) jobs.add(Callable { safe { lastfm(album, artist) } })
        val ex = Executors.newFixedThreadPool(jobs.size)
        val all = try { ex.invokeAll(jobs).flatMap { it.get() } } finally { ex.shutdown() }
        all.forEach { it.score = Similarity.score(album, artist, it) }
        return all.sortedWith { a, b -> if (Math.abs(a.score - b.score) < 0.02) b.coverTrust - a.coverTrust else b.score.compareTo(a.score) }
    }

    private fun safe(f: () -> List<AlbumCandidate>) = try { f() } catch (_: Exception) { emptyList() }

    private fun deezerList(o: Any?): List<AlbumCandidate> = (o as? JSONObject)?.arr("data")?.map { d ->
        AlbumCandidate(AlbumCandidate.Source.DEEZER, d.opt("id").toString(), d.optString("title"), d.optJSONObject("artist")?.optString("name") ?: "",
            0, "", d.optInt("nb_tracks"), d.optStr("cover_medium"), d.optStr("cover_xl") ?: d.optStr("cover_big"))
    } ?: emptyList()

    fun deezer(album: String, artist0: String): List<AlbumCandidate> {
        val artist = clean(artist0)
        val query = if (artist.isEmpty()) album else "artist:\"$artist\" album:\"$album\""
        val list = deezerList(json(q("https://api.deezer.com/search/album", "q" to query, "limit" to "10")))
        if (list.isEmpty() && artist.isNotEmpty()) return deezerList(json(q("https://api.deezer.com/search/album", "q" to "$artist $album", "limit" to "10")))
        return list
    }

    fun itunesAll(album: String, artist: String): List<AlbumCandidate> {
        val countries = itunesCountries.toMutableList()
        Locale.getDefault().country.lowercase().takeIf { it.isNotEmpty() && it !in countries }?.let { countries.add(0, it) }
        val ex = Executors.newFixedThreadPool(4)
        val all = try { ex.invokeAll(countries.map { c -> Callable { safe { itunes(album, artist, c) } } }).flatMap { it.get() } } finally { ex.shutdown() }
        val seen = HashSet<String>()
        return all.filter { seen.add(it.id) }
    }

    fun itunes(album: String, artist0: String, country: String): List<AlbumCandidate> {
        val artist = clean(artist0)
        val term = if (artist.isEmpty()) album else "$artist $album"
        val o = json(q("https://itunes.apple.com/search", "term" to term, "entity" to "album", "limit" to "8", "country" to country)) as? JSONObject ?: return emptyList()
        return o.arr("results").mapNotNull { d ->
            if (!d.has("collectionId")) return@mapNotNull null
            val thumb = d.optStr("artworkUrl100")
            AlbumCandidate(AlbumCandidate.Source.ITUNES, d.opt("collectionId").toString(), d.optString("collectionName"), d.optString("artistName"),
                yearOf(d.optString("releaseDate")), d.optString("primaryGenreName"), d.optInt("trackCount"), thumb,
                thumb?.replace("100x100bb", "1200x1200bb"), region = country)
        }
    }

    // MusicBrainz pide como máximo una consulta por segundo: se forman en fila.
    private var mbNext = 0L
    private fun mbJSON(url: String): Any? {
        val wait: Long
        synchronized(this) { val now = System.currentTimeMillis(); val start = maxOf(now, mbNext); mbNext = start + 1100; wait = start - now }
        if (wait > 0) Thread.sleep(wait)
        return json(url)
    }
    private fun lucene(s: String) = buildString { for (ch in s) { if ("+-&|!(){}[]^\"~*?:\\/".contains(ch)) append('\\'); append(ch) } }

    fun musicbrainz(album: String, artist0: String): List<AlbumCandidate> {
        val artist = clean(artist0)
        var query = "releasegroup:\"${lucene(album)}\""
        if (artist.isNotEmpty()) query += " AND artist:\"${lucene(artist)}\""
        val o = mbJSON(q("https://musicbrainz.org/ws/2/release-group/", "query" to query, "fmt" to "json", "limit" to "8")) as? JSONObject ?: return emptyList()
        return o.arr("release-groups").mapNotNull { d ->
            val id = d.optStr("id") ?: return@mapNotNull null
            val credit = d.arr("artist-credit").joinToString("") { it.optString("name") + it.optString("joinphrase") }
            AlbumCandidate(AlbumCandidate.Source.MUSICBRAINZ, id, d.optString("title"), credit, yearOf(d.optString("first-release-date")), "", 0,
                "https://coverartarchive.org/release-group/$id/front-250", "https://coverartarchive.org/release-group/$id/front-1200")
        }
    }

    fun discogs(album: String, artist0: String): List<AlbumCandidate> {
        val artist = clean(artist0)
        val params = mutableListOf("release_title" to album, "type" to "release", "per_page" to "10", "token" to discogsToken)
        if (artist.isNotEmpty()) params.add("artist" to artist)
        val o = json(q("https://api.discogs.com/database/search", *params.toTypedArray())) as? JSONObject ?: return emptyList()
        return o.arr("results").mapNotNull { d ->
            val full = d.optString("title")
            var a = artist; var t = full
            full.indexOf(" - ").takeIf { it >= 0 }?.let { a = full.substring(0, it); t = full.substring(it + 3) }
            // Discogs agrega «(2)» a artistas con nombre repetido.
            a = a.replace(Regex(" \\(\\d+\\)$"), "")
            val cover = d.optStr("cover_image") ?: return@mapNotNull null
            if (cover.contains("spacer.gif")) return@mapNotNull null
            val style = d.optJSONArray("style")?.optString(0) ?: d.optJSONArray("genre")?.optString(0) ?: ""
            AlbumCandidate(AlbumCandidate.Source.DISCOGS, d.opt("id").toString(), t, a, d.optString("year").toIntOrNull() ?: 0, style, 0, d.optStr("thumb") ?: cover, cover)
        }
    }

    private fun lastfmImage(a: JSONArray?): String? {
        if (a == null) return null
        val list = List(a.length()) { a.getJSONObject(it) }
        val u = (list.firstOrNull { it.optString("size") == "extralarge" } ?: list.lastOrNull())?.optString("#text")
        return u?.takeIf { it.isNotEmpty() && !it.contains("2a96cbd8b46e442fc41c2b86b821562f") }
    }

    fun lastfm(album: String, artist0: String): List<AlbumCandidate> {
        val artist = clean(artist0)
        val o = json(q("https://ws.audioscrobbler.com/2.0/", "method" to "album.search", "album" to (if (artist.isEmpty()) album else "$artist $album"),
            "api_key" to lastfmKey, "format" to "json", "limit" to "10")) as? JSONObject ?: return emptyList()
        val data = o.optJSONObject("results")?.optJSONObject("albummatches")?.arr("album") ?: return emptyList()
        return data.mapNotNull { d ->
            val img = lastfmImage(d.optJSONArray("image")) ?: return@mapNotNull null
            val name = d.optString("name"); val art = d.optString("artist")
            AlbumCandidate(AlbumCandidate.Source.LASTFM, art + "\u001F" + name, name, art, 0, "", 0, img, img.replace("/300x300/", "/"))
        }
    }

    fun detailsSync(c: AlbumCandidate): AlbumDetails = try {
        when (c.source) {
            AlbumCandidate.Source.DEEZER -> {
                val d = json("https://api.deezer.com/album/${c.id}") as? JSONObject ?: JSONObject()
                val genre = d.optJSONObject("genres")?.arr("data")?.firstOrNull()?.optString("name") ?: ""
                val tracks = d.optJSONObject("tracks")?.arr("data")?.mapIndexed { i, t -> Triple(1, i + 1, t.optString("title")) } ?: emptyList()
                AlbumDetails(genre, yearOf(d.optString("release_date")), tracks)
            }
            AlbumCandidate.Source.ITUNES -> {
                val d = json(q("https://itunes.apple.com/lookup", "id" to c.id, "entity" to "song")) as? JSONObject
                val tracks = d?.arr("results")?.filter { it.optString("wrapperType") == "track" }?.map { Triple(it.optInt("discNumber", 1), it.optInt("trackNumber"), it.optString("trackName")) } ?: emptyList()
                AlbumDetails(c.genre, c.year, tracks)
            }
            AlbumCandidate.Source.MUSICBRAINZ -> {
                val rel = (mbJSON(q("https://musicbrainz.org/ws/2/release", "release-group" to c.id, "inc" to "recordings+genres", "fmt" to "json", "limit" to "1")) as? JSONObject)?.arr("releases")?.firstOrNull() ?: JSONObject()
                val genre = rel.arr("genres").firstOrNull()?.optString("name")?.split(" ")?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } ?: ""
                val tracks = mutableListOf<Triple<Int, Int, String>>()
                rel.arr("media").forEachIndexed { di, m -> m.arr("tracks").forEach { t -> tracks.add(Triple(m.optInt("position", di + 1), t.optInt("position"), t.optString("title"))) } }
                AlbumDetails(genre, c.year, tracks)
            }
            AlbumCandidate.Source.DISCOGS -> {
                val d = json(q("https://api.discogs.com/releases/${c.id}", "token" to discogsToken)) as? JSONObject ?: JSONObject()
                val tracks = d.arr("tracklist").filter { it.optString("type_", "track") == "track" }.mapIndexed { i, t -> Triple(1, i + 1, t.optString("title")) }
                AlbumDetails(c.genre, d.optInt("year", c.year).takeIf { it > 0 } ?: c.year, tracks)
            }
            AlbumCandidate.Source.LASTFM -> {
                val a = (json(q("https://ws.audioscrobbler.com/2.0/", "method" to "album.getinfo", "artist" to c.artist, "album" to c.title, "api_key" to lastfmKey, "format" to "json")) as? JSONObject)?.optJSONObject("album") ?: JSONObject()
                val genre = a.optJSONObject("tags")?.arr("tag")?.firstOrNull()?.optString("name")?.replaceFirstChar { it.uppercase() } ?: ""
                val tr = a.optJSONObject("tracks")
                val list = tr?.arr("track")?.takeIf { it.isNotEmpty() } ?: listOfNotNull(tr?.optJSONObject("track"))
                AlbumDetails(genre, 0, list.mapIndexed { i, t -> Triple(1, t.optJSONObject("@attr")?.optInt("rank", i + 1) ?: (i + 1), t.optString("name")) })
            }
        }
    } catch (_: Exception) { AlbumDetails(c.genre, c.year, emptyList()) }

    /** Descarga la primera carátula que exista de la lista (salta las que no tengan imagen). */
    fun firstImage(urls: List<String>): Bitmap? {
        for (u in urls) { val b = try { image(u) } catch (_: Exception) { null }; if (b != null && b.width >= 100) return b }
        return null
    }

    /** Solo la carátula del resultado, sin tocar los datos. */
    fun applyCover(c: AlbumCandidate, tracks: List<Track>, cb: (Boolean) -> Unit) {
        pool.execute {
            val img = firstImage(listOfNotNull(c.coverUrl, c.thumbUrl))
            onMain { if (img != null) MetadataStore.setCover(img, tracks); cb(img != null) }
        }
    }

    /** Aplica un resultado: datos del álbum, carátula y números de pista que falten. */
    fun apply(c: AlbumCandidate, tracks: List<Track>, coverFallbacks: List<AlbumCandidate> = emptyList(), cb: (Boolean) -> Unit) {
        pool.execute {
            val det = detailsSync(c)
            val img = firstImage((listOf(c) + coverFallbacks).mapNotNull { it.coverUrl })
            onMain {
                MetadataStore.update(tracks) { o, t ->
                    o.album = c.title; o.albumArtist = c.artist
                    if (t.artist == "Artista desconocido") o.artist = c.artist
                    if (det.year > 0 || c.year > 0) o.year = if (det.year > 0) det.year else c.year
                    val g = det.genre.ifEmpty { c.genre }
                    if (g.isNotEmpty()) o.genre = g
                    if (t.trackNumber == 0) {
                        det.tracks.maxByOrNull { Similarity.text(t.title, it.third) }?.let { m -> if (Similarity.text(t.title, m.third) > 0.6) o.trackNumber = m.second }
                    }
                }
                if (img != null) MetadataStore.setCover(img, tracks)
                cb(true)
            }
        }
    }
}

/** Parecido entre textos (0…1), sin acentos, mayúsculas ni lo que va entre paréntesis. */
object Similarity {
    fun normalize(s: String): String {
        var t = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        t = t.replace(Regex("\\([^)]*\\)"), "").replace(Regex("\\[[^]]*]"), "")
        t = t.replace("&", " and ")
        t = t.map { if (it.isLetterOrDigit() || it.isWhitespace()) it else ' ' }.joinToString("")
        return t.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun text(a: String, b: String): Double {
        val x = normalize(a); val y = normalize(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        if (x.contains(y) || y.contains(x)) return 0.85
        val sa = x.split(" ").toSet(); val sb = y.split(" ").toSet()
        val uni = (sa + sb).size
        return if (uni > 0) (sa intersect sb).size.toDouble() / uni else 0.0
    }

    fun score(album: String, artist: String, c: AlbumCandidate): Double {
        val unknown = artist.isEmpty() || artist == "Artista desconocido"
        val a = text(album, c.title)
        return if (unknown) a * 0.8 else a * 0.6 + text(artist, c.artist) * 0.4
    }
}
