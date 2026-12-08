package mx.mikescustoms.musicvox

import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/** Tarjeta de cristal con título y texto. */
class InfoCard(val act: MainActivity) : GlassLayout(act) {
    val title = act.semibold(17f, 4)
    val body = act.label(14f, false, 20)
    init {
        val s = act.vstack(6.dp); s.add(title); s.add(body)
        s.setPadding(16.dp, 14.dp, 16.dp, 14.dp)
        addView(s)
        listen(Events.SETTINGS) { refresh() }
        refresh()
    }
    fun refresh() { val t = Theme.current; title.setTextColor(t.fg); body.setTextColor(t.fg2) }
}

// MARK: Inicio

class HomeScreen(act: MainActivity) : ListScreen(act) {
    override val title = "MusicVox"
    private val summary = InfoCard(act)
    private val shuffleAll = PillButton(act, "Aleatorio de toda la biblioteca", 44).apply { isOn = true }
    private val mixSection = act.semibold(13f).apply { text = "MEZCLAS PARA TI" }
    private val mixRow = act.hstack(14.dp)
    private val mixScroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(mixRow) }
    private val statsLink = act.semibold(15f).apply { text = "Ver tus estadísticas ›"; setPadding(0, 10.dp, 0, 4.dp) }
    private val recentSection = act.semibold(13f).apply { text = "AGREGADAS RECIENTEMENTE" }
    private val device = act.label(11f, false, 3)

    override fun buildHeader(h: LinearLayout) {
        h.add(summary, top = 8.dp)
        h.add(shuffleAll, top = 6.dp)
        shuffleAll.setOnClickListener {
            val all = LibraryStore.tracks
            if (all.isNotEmpty()) PlayerEngine.play(all, all.indices.random(), true)
        }
        h.add(mixSection, top = 24.dp)
        h.add(mixScroll, MATCH, 186.dp, top = 4.dp)
        h.add(statsLink)
        statsLink.setOnClickListener { push(StatsScreen(act)) }
        h.add(recentSection, top = 20.dp)
        h.listen(Events.LIBRARY) { libraryChanged() }
        libraryChanged()
    }

    private var recent: List<Track> = emptyList()

    override fun rows(): List<Row> {
        val list = recent
        val out = list.mapIndexed<Track, Row> { i, t -> Row.Song(t, list, i) }.toMutableList()
        val v = Build.VERSION.RELEASE
        val ram = (android.app.ActivityManager.MemoryInfo().also { (act.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it) }.totalMem / 1_073_741_824.0)
        device.text = "MusicVox ${act.packageManager.getPackageInfo(act.packageName, 0).versionName} · ${Build.MANUFACTURER} ${Build.MODEL} · Android $v · ${"%.1f".format(ram)} GB" + if (Settings.lite) " · modo ligero" else ""
        device.setPadding(20.dp, 28.dp, 20.dp, 0)
        out.add(Row.Custom(device))
        return out
    }

    private fun libraryChanged() {
        val lib = LibraryStore
        when {
            lib.loading && lib.tracks.isEmpty() -> { summary.title.text = "Leyendo tu música…"; summary.body.text = " " }
            !lib.hasPermission -> { summary.title.text = "Sin permiso para tu música"; summary.body.text = "Toca aquí para dar permiso a MusicVox de leer la música de tu teléfono." }
            lib.tracks.isEmpty() -> { summary.title.text = "Tu biblioteca está vacía"; summary.body.text = "Copia música (MP3, M4A, FLAC, WAV…) a tu teléfono, por ejemplo a la carpeta Música, y vuelve a abrir MusicVox." }
            else -> {
                summary.title.text = "${lib.tracks.size} canciones · ${lib.albums.size} álbumes · ${lib.artists.size} artistas"
                summary.body.text = "Toda la música guardada en tu teléfono."
            }
        }
        summary.setOnClickListener { if (!lib.hasPermission) act.openAppSettings() }
        shuffleAll.visibility = if (lib.tracks.isEmpty()) View.GONE else View.VISIBLE
        buildMixes()
        recent = lib.recentlyAdded(8)
        recentSection.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
        if (built) reload()
    }

    private fun buildMixes() {
        mixRow.removeAllViews()
        val mixes = Mixes.all()
        mixSection.visibility = if (mixes.isEmpty()) View.GONE else View.VISIBLE
        mixScroll.visibility = mixSection.visibility
        for (m in mixes) mixRow.add(MixCard(act, m).apply { setOnClickListener { push(TrackListScreen(act, m.name, m.detail, m.tracks)) } }, 140.dp, 186.dp)
    }

    override fun onShow() { super.onShow(); if (built) buildMixes() }

    override fun applyTheme() {
        super.applyTheme()
        val t = Theme.current
        listOf(mixSection, recentSection).forEach { it.setTextColor(t.fg2) }
        statsLink.setTextColor(t.accentText); device.setTextColor(t.fg3)
    }
}

/** Tarjeta de mezcla: mosaico de 4 carátulas con el nombre encima. */
class MixCard(act: MainActivity, m: Mixes.Mix) : LinearLayout(act) {
    init {
        orientation = VERTICAL
        val art = MosaicView(act, m.tracks, 12f.dp)
        addView(art, LayoutParams(140.dp, 140.dp))
        val t = Theme.current
        add(act.semibold(14f).apply { text = m.name; setTextColor(t.fg) }, top = 8.dp)
        add(act.label(12f).apply { text = m.detail; setTextColor(t.fg2) }, top = 2.dp)
        isClickable = true
    }
}

/** Mosaico 2×2 con las carátulas de los primeros 4 álbumes distintos (o una sola si hay menos). */
class MosaicView(act: MainActivity, tracks: List<Track>, radius: Float) : View(act) {
    private val imgs = arrayOfNulls<Bitmap>(4)
    private val albums = tracks.distinctBy { it.albumKey }.take(4)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val ph = albums.map { PlaceholderDrawable(it.album) }
    init {
        outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, radius) } }
        clipToOutline = true
        albums.forEachIndexed { i, t -> ArtworkCache.image(t, 160) { b -> imgs[i] = b; invalidate() } }
    }
    override fun onDraw(c: Canvas) {
        if (albums.isEmpty()) { PlaceholderDrawable("♪").apply { setBounds(0, 0, width, height) }.draw(c); return }
        val cells = if (albums.size >= 4) 2 else 1
        val s = width / cells
        for (i in 0 until cells * cells) {
            val r = Rect((i % cells) * s, (i / cells) * s, (i % cells + 1) * s, (i / cells + 1) * s)
            val b = imgs[i]
            if (b != null) c.drawBitmap(b, null, r, paint) else ph[i].apply { bounds = r }.draw(c)
        }
    }
}

// MARK: Biblioteca

class LibraryScreen(act: MainActivity, startMode: Int = 1) : ListScreen(act) {
    override val title = "Biblioteca"
    private var mode = startMode   // 0 canciones, 1 álbumes, 2 artistas, 3 carpetas
    private var query = ""
    private val count = act.label(13f)
    private val segments = Segments(act, listOf("Canciones", "Álbumes", "Artistas", "Carpetas"), startMode) { mode = it; reload() }
    private val search = SearchField(act, "Buscar canción, artista o álbum") { query = it; reload() }
    private val playAll = PillButton(act, "Reproducir todo")
    private val shuffle = PillButton(act, "⤮  Aleatorio").apply { isOn = true }
    private val actions = act.hstack(10.dp)
    private val empty = InfoCard(act)
    private val emptyWrap by lazy { android.widget.FrameLayout(act).apply { addView(empty); setPadding(20.dp, 12.dp, 20.dp, 0) } }
    private var songs: List<Track> = emptyList()

    fun focusSearch() {
        search.edit.requestFocus()
        (act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(search.edit, 0)
    }

    override fun buildHeader(h: LinearLayout) {
        val carousel = act.semibold(15f).apply { text = "Carrusel"; setOnClickListener { act.present(CoverFlowScreen(act)) } }
        val importBtn = act.semibold(15f).apply { text = "Importar"; setOnClickListener { act.importMusic() } }
        trailing.addView(importBtn); trailing.addView(carousel)
        h.add(count)
        h.add(segments, top = 4.dp)
        h.add(search)
        actions.add(playAll, 0, 36.dp, 1f); actions.add(shuffle, 0, 36.dp, 1f)
        h.add(actions)
        playAll.setOnClickListener { if (songs.isNotEmpty()) PlayerEngine.play(songs, 0, false) }
        shuffle.setOnClickListener { if (songs.isNotEmpty()) PlayerEngine.play(songs, songs.indices.random(), true) }
        h.listen(Events.LIBRARY) { reload() }
    }

    override fun rows(): List<Row> {
        val lib = LibraryStore
        val q = query.sortKey()
        fun m(vararg s: String) = q.isEmpty() || s.any { it.sortKey().contains(q) }
        songs = lib.tracks.filter { m(it.title, it.artist, it.album) }
        count.text = if (lib.tracks.isEmpty()) " " else "${lib.tracks.size} canciones · ${lib.albums.size} álbumes"
        val isEmpty = lib.tracks.isEmpty() && !lib.loading
        actions.visibility = if (isEmpty || mode != 0 || songs.isEmpty()) View.GONE else View.VISIBLE
        playAll.text = if (q.isEmpty()) "Reproducir todo" else "Reproducir ${songs.size}"
        if (isEmpty) {
            if (!lib.hasPermission) { empty.title.text = "Sin permiso para tu música"; empty.body.text = "Toca aquí y activa «Música y audio» en los permisos de MusicVox." }
            else { empty.title.text = "Aún no hay música"; empty.body.text = "Copia canciones (MP3, M4A, FLAC, WAV…) a la carpeta Música de tu teléfono, o toca «Importar» para traerlas desde Archivos, Drive o una memoria USB." }
            empty.setOnClickListener { if (!lib.hasPermission) act.openAppSettings() }
            return listOf(Row.Custom(emptyWrap))
        }
        return when (mode) {
            0 -> songs.mapIndexed { i, t -> Row.Song(t, songs, i) }
            1 -> lib.albums.filter { m(it.title, it.artist) }.map { Row.AlbumTile(it) }
            2 -> lib.artists.filter { m(it.name) }.map { a ->
                Row.Item(a.name, "${a.albums.size} álbum${if (a.albums.size == 1) "" else "es"} · ${a.tracks.size} canciones", track = a.albums.first().first) { push(ArtistScreen(act, a)) }
            }
            else -> folderRows(m = { s -> m(s) })
        }
    }

    private fun folderRows(m: (String) -> Boolean): List<Row> {
        val groups = LibraryStore.tracks.groupBy { File(it.path).parent ?: "" }
        return groups.entries.sortedBy { File(it.key).name.sortKey() }.filter { m(File(it.key).name) }.map { (dir, list) ->
            Row.Item(File(dir).name.ifEmpty { "Raíz" }, "${list.size} canciones · ${dir.removePrefix("/storage/emulated/0")}", icon = Icons.folder()) {
                push(TrackListScreen(act, File(dir).name, dir.removePrefix("/storage/emulated/0"), list.sortedWith(compareBy({ it.path })), numbered = false))
            }
        }
    }

    override fun applyTheme() {
        super.applyTheme()
        val t = Theme.current
        count.setTextColor(t.fg2)
        for (i in 0 until trailing.childCount) (trailing.getChildAt(i) as? TextView)?.setTextColor(t.accentText)
    }

    init { adapter.onAlbum = { push(AlbumScreen(act, it)) } }
}

/** Lista simple de canciones con título, detalle y botones Reproducir/Aleatorio. */
open class TrackListScreen(act: MainActivity, override val title: String, private val subtitle: String?, var tracks: List<Track>, private val numbered: Boolean = false) : ListScreen(act) {
    protected val sub = act.label(14f, false, 2)
    override fun buildHeader(h: LinearLayout) {
        sub.text = subtitle; sub.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
        h.add(sub)
        val row = act.hstack(10.dp)
        val play = PillButton(act, "Reproducir").apply { setOnClickListener { if (tracks.isNotEmpty()) PlayerEngine.play(tracks, 0) } }
        val shuf = PillButton(act, "⤮  Aleatorio").apply { isOn = true; setOnClickListener { if (tracks.isNotEmpty()) PlayerEngine.play(tracks, tracks.indices.random(), true) } }
        row.add(play, 0, 36.dp, 1f); row.add(shuf, 0, 36.dp, 1f)
        h.add(row, top = 6.dp)
        offlineButton(act) { tracks }?.let { h.add(it, MATCH, 36.dp, top = 4.dp) }
    }
    override fun rows(): List<Row> = tracks.mapIndexed { i, t -> Row.Song(t, tracks, i, numbered) }
    override fun applyTheme() { super.applyTheme(); sub.setTextColor(Theme.current.fg2) }
}

/** Álbum: carátula grande, datos y canciones numeradas. */
class AlbumScreen(act: MainActivity, val album: Album) : ListScreen(act) {
    override val title get() = album.title
    private val art = ArtworkView(act, 14f.dp)
    private val info = act.label(14f, false, 3)
    override fun buildHeader(h: LinearLayout) {
        titleView.maxLines = 3; titleView.textSize = 24f
        trailing.addView(act.semibold(15f).apply { text = "Editar"; setOnClickListener { push(AlbumMetadataScreen(act, album.tracks)) } })
        h.addView(art, 0, LinearLayout.LayoutParams(220.dp, 220.dp).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = 4.dp; bottomMargin = 8.dp })
        art.load(album.first, 900, album.title)
        h.add(info)
        val row = act.hstack(10.dp)
        row.add(PillButton(act, "Reproducir").apply { setOnClickListener { PlayerEngine.play(album.tracks, 0) } }, 0, 36.dp, 1f)
        row.add(PillButton(act, "⤮  Aleatorio").apply { isOn = true; setOnClickListener { PlayerEngine.play(album.tracks, album.tracks.indices.random(), true) } }, 0, 36.dp, 1f)
        h.add(row, top = 6.dp)
        offlineButton(act) { album.tracks }?.let { h.add(it, MATCH, 36.dp, top = 4.dp) }
        h.listen(Events.LIBRARY) { art.load(album.first, 900, album.title); reload() }
    }
    override fun rows(): List<Row> {
        val total = album.tracks.sumOf { it.duration }
        val parts = listOfNotNull(album.artist, album.year.takeIf { it > 0 }?.toString(), album.first.genre.ifEmpty { null }, "${album.tracks.size} canciones · ${(total / 60).toInt()} min")
        info.text = parts.joinToString(" · ")
        return album.tracks.mapIndexed { i, t -> Row.Song(t, album.tracks, i, numbered = true, subtitle = t.artist.takeIf { it != album.artist } ?: formatTime(t.duration)) }
    }
    override fun applyTheme() { super.applyTheme(); info.setTextColor(Theme.current.fg2); (trailing.getChildAt(0) as? TextView)?.setTextColor(Theme.current.accentText) }
}

/** Artista: sus álbumes en cuadrícula y botón de aleatorio. */
class ArtistScreen(act: MainActivity, val artist: Artist) : ListScreen(act) {
    override val title get() = artist.name
    override fun buildHeader(h: LinearLayout) {
        titleView.maxLines = 2; titleView.textSize = 28f
        val row = act.hstack(10.dp)
        row.add(PillButton(act, "Reproducir").apply { setOnClickListener { PlayerEngine.play(artist.tracks, 0) } }, 0, 36.dp, 1f)
        row.add(PillButton(act, "⤮  Aleatorio").apply { isOn = true; setOnClickListener { val t = artist.tracks; PlayerEngine.play(t, t.indices.random(), true) } }, 0, 36.dp, 1f)
        h.add(row, top = 6.dp)
        adapter.onAlbum = { push(AlbumScreen(act, it)) }
    }
    override fun rows(): List<Row> = artist.albums.map { Row.AlbumTile(it, it.year.takeIf { y -> y > 0 }?.toString() ?: "${it.tracks.size} canciones") }
}

fun Icons.folder() = IconDrawable(false, 2f) { p ->
    p.moveTo(3f, 6f); p.lineTo(9.5f, 6f); p.lineTo(11.5f, 8f); p.lineTo(21f, 8f); p.lineTo(21f, 19f); p.lineTo(3f, 19f); p.close()
}
