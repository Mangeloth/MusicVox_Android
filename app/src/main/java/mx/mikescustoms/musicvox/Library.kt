package mx.mikescustoms.musicvox

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import java.text.Normalizer
import java.util.concurrent.Executors

/** Una canción de la biblioteca (archivos del teléfono vía MediaStore, o de la nube). */
class Track(
    val id: String,
    private val fileUri: Uri,
    var title: String,
    var artist: String,
    var album: String,
    var albumArtist: String,
    var genre: String,
    var year: Int,
    val duration: Double,
    var trackNumber: Int,
    val discNumber: Int,
    val dateAdded: Long,
    val albumId: Long,
    val path: String,
    val mime: String,
    val cloud: CloudFile? = null
) {
    companion object
    /** Dónde está el audio. En la nube: el archivo bajado (o vacío si aún no está). */
    val uri: Uri get() = cloud?.let { f -> CloudStore.localFile(f)?.let { Uri.fromFile(it) } ?: Uri.EMPTY } ?: fileUri
    val albumKey get() = (albumArtist + "\u0001" + album).lowercase()
    val format: String get() = when {
        mime.contains("flac") -> "FLAC"
        mime.contains("mpeg") -> "MP3"
        mime.contains("mp4") || mime.contains("aac") || mime.contains("m4a") -> "AAC"
        mime.contains("wav") -> "WAV"
        mime.contains("ogg") -> "OGG"
        mime.contains("opus") -> "OPUS"
        else -> path.substringAfterLast('.', "").uppercase()
    }
}

class Album(val key: String, val title: String, val artist: String, val tracks: MutableList<Track>) {
    val year get() = tracks.maxOfOrNull { it.year } ?: 0
    val first get() = tracks.first()
}

class Artist(val name: String, val albums: MutableList<Album>) {
    val tracks get() = albums.flatMap { it.tracks }
}

fun String.nonEmpty(): String? = trim().ifEmpty { null }

/** Clave para ordenar y buscar sin acentos ni artículos («The», «El», «La»…). */
fun String.sortKey(): String {
    var s = Normalizer.normalize(lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
    for (a in listOf("the ", "el ", "la ", "los ", "las ")) if (s.startsWith(a)) { s = s.removePrefix(a); break }
    return s.trim()
}

/** Biblioteca unificada. Lee la música del teléfono y la ordena como en iPhone. */
object LibraryStore {
    var tracks: List<Track> = emptyList(); private set
    var albums: List<Album> = emptyList(); private set
    var artists: List<Artist> = emptyList(); private set
    var genres: List<Pair<String, List<Track>>> = emptyList(); private set
    var loading = false; private set
    var hasPermission = false
    private val byId = HashMap<String, Track>()
    private val worker = Executors.newSingleThreadExecutor()

    fun track(id: String) = byId[id]

    private var again = false

    fun reload(ctx: Context) {
        if (loading) { again = true; return }
        loading = true
        val app = ctx.applicationContext
        worker.execute {
            val local = if (hasPermission) try { scan(app) } catch (e: Exception) { emptyList() } else emptyList()
            val list = local + CloudStore.allFiles().map { Track.fromCloud(it) }
            onMain {
                tracks = list
                byId.clear(); list.forEach { byId[it.id] = it }
                ArtworkCache.forgetMissing()
                MetadataStore.applyAll(list)
                rebuild()
                loading = false
                Events.post(Events.LIBRARY)
                if (again) { again = false; reload(app) }
            }
        }
    }

    /** Vuelve a agrupar álbumes, artistas y géneros (tras editar datos). */
    fun rebuild() {
        val sorted = tracks.sortedWith(compareBy({ it.artist.sortKey() }, { it.album.sortKey() }, { it.discNumber }, { it.trackNumber }, { it.title.sortKey() }))
        val al = LinkedHashMap<String, Album>()
        for (t in sorted) al.getOrPut(t.albumKey) { Album(t.albumKey, t.album, t.albumArtist, mutableListOf()) }.tracks.add(t)
        al.values.forEach { a -> a.tracks.sortWith(compareBy({ it.discNumber }, { it.trackNumber }, { it.title.sortKey() })) }
        albums = al.values.sortedBy { it.title.sortKey() }
        val ar = LinkedHashMap<String, Artist>()
        for (a in al.values) ar.getOrPut(a.artist.lowercase()) { Artist(a.artist, mutableListOf()) }.albums.add(a)
        ar.values.forEach { it.albums.sortBy { a -> -a.year } }
        artists = ar.values.sortedBy { it.name.sortKey() }
        genres = tracks.filter { it.genre.isNotBlank() }.groupBy { it.genre.trim() }.toList().sortedBy { it.first.sortKey() }
        tracks = sorted.sortedBy { it.title.sortKey() }
    }

    private fun scan(ctx: Context): List<Track> {
        val out = ArrayList<Track>()
        val uri = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val cols = mutableListOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.MIME_TYPE
        )
        if (Build.VERSION.SDK_INT >= 30) { cols.add(MediaStore.Audio.Media.GENRE); cols.add(MediaStore.Audio.Media.ALBUM_ARTIST) }
        ctx.contentResolver.query(uri, cols.toTypedArray(), "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, null)?.use { c ->
            fun s(col: String) = c.getColumnIndex(col).let { if (it < 0) null else c.getString(it) }
            fun l(col: String) = c.getColumnIndex(col).let { if (it < 0) 0L else c.getLong(it) }
            while (c.moveToNext()) {
                val id = l(MediaStore.Audio.Media._ID)
                val artist = s(MediaStore.Audio.Media.ARTIST)?.takeIf { it != "<unknown>" }?.nonEmpty() ?: "Artista desconocido"
                val rawTrack = l(MediaStore.Audio.Media.TRACK).toInt()
                out.add(Track(
                    id = "m:$id",
                    fileUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                    title = s(MediaStore.Audio.Media.TITLE)?.nonEmpty() ?: "Sin título",
                    artist = artist,
                    album = s(MediaStore.Audio.Media.ALBUM)?.nonEmpty() ?: "Álbum desconocido",
                    albumArtist = (if (Build.VERSION.SDK_INT >= 30) s(MediaStore.Audio.Media.ALBUM_ARTIST)?.nonEmpty() else null) ?: artist,
                    genre = if (Build.VERSION.SDK_INT >= 30) s(MediaStore.Audio.Media.GENRE) ?: "" else "",
                    year = l(MediaStore.Audio.Media.YEAR).toInt(),
                    duration = l(MediaStore.Audio.Media.DURATION) / 1000.0,
                    // MediaStore guarda disco y pista juntos: 2005 = disco 2, pista 5.
                    trackNumber = rawTrack % 1000,
                    discNumber = maxOf(1, rawTrack / 1000),
                    dateAdded = l(MediaStore.Audio.Media.DATE_ADDED) * 1000,
                    albumId = l(MediaStore.Audio.Media.ALBUM_ID),
                    path = s(MediaStore.Audio.Media.DATA) ?: "",
                    mime = s(MediaStore.Audio.Media.MIME_TYPE) ?: ""
                ))
            }
        }
        return out
    }

    fun search(q: String): List<Track> {
        val k = q.sortKey()
        if (k.isEmpty()) return tracks
        return tracks.filter { it.title.sortKey().contains(k) || it.artist.sortKey().contains(k) || it.album.sortKey().contains(k) }
    }

    fun recentlyAdded(limit: Int = 20) = tracks.sortedByDescending { it.dateAdded }.take(limit)
}

/** Carátulas: memoria + carga en segundo plano. Usa la portada propia (si se editó) o la del archivo. */
object ArtworkCache {
    lateinit var ctx: Context
    private val mem = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val none = HashSet<String>()
    private val pool = Executors.newFixedThreadPool(2)

    fun cached(t: Track, size: Int): Bitmap? = mem.get(key(t, size))
    private fun key(t: Track, size: Int) = "${t.albumKey}|${bucket(size)}|${MetadataStore.coverVersion(t)}"
    private fun bucket(size: Int) = if (size <= 160) 160 else if (size <= 400) 400 else 900

    fun image(t: Track, size: Int, cb: (Bitmap?) -> Unit) {
        val k = key(t, size)
        mem.get(k)?.let { cb(it); return }
        if (none.contains(k)) { cb(null); return }
        val b = bucket(size)
        pool.execute {
            val bmp = try { load(t, b) } catch (e: Throwable) { null }
            onMain {
                if (bmp != null) mem.put(k, bmp) else none.add(k)
                cb(bmp)
            }
        }
    }

    fun invalidate() { mem.evictAll(); none.clear() }
    fun forgetMissing() { none.clear() }

    /** Carátula que trae el archivo mismo (sin la que puso MusicVox). Llamar fuera del hilo principal. */
    fun embedded(t: Track, size: Int): Bitmap? {
        if (t.isRemote) return null
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(ctx, t.uri); r.embeddedPicture?.let { decode(it, size) } } catch (_: Exception) { null } finally { try { r.release() } catch (_: Exception) {} }
    }

    /** ¿Tiene alguna carátula (propia o del archivo)? Llamar fuera del hilo principal. */
    fun hasArtwork(t: Track): Boolean = MetadataStore.coverFile(t) != null || try { load(t, 160) != null } catch (_: Throwable) { false }

    private fun load(t: Track, size: Int): Bitmap? {
        MetadataStore.coverFile(t)?.let { f -> decode(f.readBytes(), size)?.let { return it } }
        t.cloud?.let { c ->
            CloudStore.artFile(c)?.let { f -> decode(f.readBytes(), size)?.let { return it } }
            val local = CloudStore.localFile(c) ?: return null
            val r = MediaMetadataRetriever()
            try { r.setDataSource(local.absolutePath); r.embeddedPicture?.let { return decode(it, size) } } catch (_: Exception) {} finally { try { r.release() } catch (_: Exception) {} }
            return null
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try { return ctx.contentResolver.loadThumbnail(t.uri, Size(size, size), null) } catch (_: Exception) {}
        }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, t.uri)
            r.embeddedPicture?.let { return decode(it, size) }
        } catch (_: Exception) {} finally { try { r.release() } catch (_: Exception) {} }
        return null
    }

    private fun decode(bytes: ByteArray, size: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= size && o.outHeight / (s * 2) >= size) s *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        val side = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        return if (side > size) Bitmap.createScaledBitmap(sq, size, size, true) else sq
    }
}
