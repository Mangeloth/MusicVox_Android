package mx.mikescustoms.musicvox

import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.*

// Versión «pro» para tablet (igual que en iPad): barra lateral + contenido + panel de reproducción.

sealed class SideItem {
    object Home : SideItem(); object Songs : SideItem(); object Albums : SideItem(); object Artists : SideItem(); object Folders : SideItem()
    object Carousel : SideItem(); object AllLists : SideItem(); object Stats : SideItem(); object SettingsItem : SideItem()
    data class Smart(val i: Int) : SideItem()
    data class Manual(val id: String) : SideItem()
}

/** Íconos de la barra lateral (mismos trazos que en iPad). */
object SidebarIcons {
    private fun s(b: (Path) -> Unit) = IconDrawable(false, 2f, b)
    private fun Path.line(vararg p: Float) { moveTo(p[0], p[1]); var i = 2; while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 } }
    fun icon(item: SideItem): IconDrawable? = when (item) {
        SideItem.Home -> Icons.home()
        SideItem.Songs -> s { it.addOval(4f, 14f, 11f, 20f, Path.Direction.CW); it.line(11f, 17f, 11f, 4f, 19f, 6.5f) }
        SideItem.Albums -> s { it.addOval(3f, 3f, 21f, 21f, Path.Direction.CW); it.addOval(10f, 10f, 14f, 14f, Path.Direction.CW) }
        SideItem.Artists -> s { it.addOval(8f, 3.5f, 16f, 11.5f, Path.Direction.CW); it.moveTo(4f, 20.5f); it.cubicTo(5f, 13f, 19f, 13f, 20f, 20.5f) }
        SideItem.Folders -> s { it.line(3f, 6f, 9.5f, 6f, 11.5f, 8.5f, 21f, 8.5f, 21f, 19f, 3f, 19f); it.close() }
        SideItem.Carousel -> s {
            it.addRoundRect(8f, 5f, 16f, 19f, 1f, 1f, Path.Direction.CW)
            it.line(5.5f, 7f, 2.5f, 8.5f, 2.5f, 15.5f, 5.5f, 17f); it.line(18.5f, 7f, 21.5f, 8.5f, 21.5f, 15.5f, 18.5f, 17f)
        }
        SideItem.AllLists -> s { for (y in listOf(6f, 12f, 18f)) { it.line(4f, y, 4.5f, y); it.line(9f, y, 20f, y) } }
        SideItem.Stats -> s { it.line(5f, 20f, 5f, 13f); it.line(10f, 20f, 10f, 5f); it.line(15f, 20f, 15f, 10f); it.line(20f, 20f, 20f, 15f) }
        SideItem.SettingsItem -> Icons.settings()
        else -> null
    }
}

class SidebarButton(act: MainActivity, title: String, private val color: Int?, small: Boolean, private val icon: IconDrawable?) : LinearLayout(act) {
    private val mark = ImageView(act)
    private val label = act.label(if (small) 13f else 14f)
    var selectedItem = false; set(v) { field = v; refresh() }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(10.dp, 0, 8.dp, 0)
        icon?.let { mark.setImageDrawable(it) }
        if (color != null) mark.background = roundRect(color, 5f.dp)
        addView(mark, LayoutParams(18.dp, 18.dp))
        label.text = title
        addView(label, LayoutParams(0, WRAP, 1f).apply { marginStart = 10.dp })
        isClickable = true
        listen(Events.SETTINGS) { refresh() }
        refresh()
    }
    private fun refresh() {
        val t = Theme.current
        background = if (selectedItem) roundRect(t.glass2, 9f.dp) else null
        label.setTextColor(if (color == null || selectedItem) t.fg else t.fg2)
        label.typeface = android.graphics.Typeface.create(if (selectedItem) "sans-serif-medium" else "sans-serif", android.graphics.Typeface.NORMAL)
        icon?.color = if (selectedItem) t.accentText else t.fg2
    }
}

class SidebarView(private val act: MainActivity) : GlassLayout(act, 20f.dp) {
    var onSelect: ((SideItem) -> Unit)? = null
    var onSearch: (() -> Unit)? = null
    private val column = act.vstack(2.dp)
    private val listsStack = act.vstack(2.dp)
    private val buttons = mutableListOf<Pair<SidebarButton, SideItem>>()
    private val logo = act.label(22f, true).apply { text = "MusicVox" }
    private val searchB = act.label(13f).apply { text = "  ⌕  Buscar"; gravity = Gravity.CENTER_VERTICAL }
    private val sections = mutableListOf<TextView>()
    var current: SideItem = SideItem.Albums; private set

    init {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        column.setPadding(12.dp, 18.dp, 12.dp, 14.dp)
        scroll.addView(column)
        addView(scroll, LayoutParams(MATCH, MATCH))
        column.add(logo, bottom = 10.dp)
        searchB.setOnClickListener { onSearch?.invoke() }
        column.add(searchB, MATCH, 34.dp, bottom = 12.dp)
        column.add(section("Biblioteca"))
        for ((t, i) in listOf("Inicio" to SideItem.Home, "Canciones" to SideItem.Songs, "Álbumes" to SideItem.Albums, "Artistas" to SideItem.Artists,
            "Carpetas" to SideItem.Folders, "Carrusel" to SideItem.Carousel)) column.add(button(t, i), MATCH, 34.dp)
        column.add(section("Listas"), top = 12.dp)
        column.add(listsStack)
        column.add(section("Más"), top = 12.dp)
        column.add(button("Estadísticas", SideItem.Stats), MATCH, 34.dp)
        column.add(button("Ajustes", SideItem.SettingsItem), MATCH, 34.dp)
        listen(Events.PLAYLISTS) { reloadLists() }
        listen(Events.SETTINGS) { themed() }
        reloadLists(); themed()
        select(SideItem.Albums, false)
    }

    private fun section(t: String) = act.semibold(11f).apply { text = t.uppercase(); setPadding(4.dp, 0, 0, 4.dp); sections.add(this) }

    private fun button(t: String, item: SideItem, color: Int? = null, small: Boolean = false): SidebarButton {
        val b = SidebarButton(act, t, color, small, if (color == null) SidebarIcons.icon(item) else null)
        b.setOnClickListener { select(item) }
        buttons.add(b to item)
        return b
    }

    private fun reloadLists() {
        buttons.removeAll { it.second is SideItem.Smart || it.second is SideItem.Manual || it.second == SideItem.AllLists }
        listsStack.removeAllViews()
        val palette = listOf(0xFF5AA0, 0x00E0C0, 0xFFD23F, 0x6B5BFF, 0xC8FF00, 0xFF7A1F).map { hex(it) }
        val mine = PlaylistStore.manual.take(6)
        mine.forEachIndexed { i, p -> listsStack.add(button(p.name, SideItem.Manual(p.id), palette[i % palette.size], true), MATCH, 34.dp) }
        SmartStore.smart.take(maxOf(8 - mine.size, 3)).forEachIndexed { i, p -> listsStack.add(button(p.name, SideItem.Smart(i), palette[(i + mine.size) % palette.size], true), MATCH, 34.dp) }
        listsStack.add(button("Todas las listas", SideItem.AllLists, small = true), MATCH, 34.dp)
        select(current, false)
    }

    fun select(item: SideItem, notify: Boolean = true) {
        if (item != SideItem.Carousel) current = item
        buttons.forEach { (b, i) -> b.selectedItem = i == current }
        if (notify) onSelect?.invoke(item)
    }

    private fun themed() {
        val t = Theme.current
        logo.setTextColor(t.fg)
        sections.forEach { it.setTextColor(t.fg3) }
        searchB.background = roundRect(t.glass2, 10f.dp); searchB.setTextColor(t.fg3)
    }
}

/** Panel derecho: lo que suena, controles y lo que sigue. */
class NowPlayingPanel(private val act: MainActivity) : GlassLayout(act, 20f.dp) {
    var onExpand: (() -> Unit)? = null
    var onHide: (() -> Unit)? = null
    private val art = ArtworkView(act, 12f.dp)
    private val title = act.label(18f, true, 2)
    private val subtitle = act.label(13f)
    private val seek = SeekBar(act).apply { max = 1000 }
    private val elapsed = act.label(11f); private val remaining = act.label(11f).apply { gravity = Gravity.END }
    private val play = IconButton(act, Icons.play(), 52, 28)
    private val prev = IconButton(act, Icons.previous(), 44, 22)
    private val next = IconButton(act, Icons.next(), 44, 22)
    private val shuffleB = IconButton(act, Icons.shuffle(), 40, 22)
    private val repeatB = IconButton(act, Icons.repeatAll(), 40, 22)
    private val upNext = act.semibold(11f).apply { text = "A CONTINUACIÓN" }
    private val openB = act.semibold(12f).apply { text = "Abrir" }
    private val hideB = act.semibold(12f).apply { text = "Ocultar ›" }
    private val list = act.vstack()
    private val empty = act.label(14f).apply { text = "Elige algo para escuchar"; gravity = Gravity.CENTER }
    private val top = act.vstack(4.dp)
    private var scrubbing = false

    init {
        val col = act.vstack()
        col.setPadding(16.dp, 16.dp, 16.dp, 0)
        val artBox = object : FrameLayout(act) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)
        }
        artBox.addView(art, LayoutParams(MATCH, MATCH))
        art.setOnClickListener { if (PlayerEngine.current != null) onExpand?.invoke() }
        top.add(artBox, bottom = 8.dp)
        top.add(title); top.add(subtitle, bottom = 4.dp)
        top.add(seek)
        val times = act.hstack(); times.add(elapsed, 0, WRAP, 1f); times.add(remaining, 0, WRAP, 1f)
        top.add(times)
        val controls = act.hstack()
        controls.gravity = Gravity.CENTER_VERTICAL
        listOf(shuffleB, prev, play, next, repeatB).forEachIndexed { i, b ->
            if (i > 0) controls.add(View(act), 0, 1, 1f)
            controls.add(b, WRAP, WRAP)
        }
        top.add(controls, bottom = 6.dp)
        val head = act.hstack(12.dp)
        head.add(upNext, 0, WRAP, 1f); head.add(openB, WRAP, WRAP); head.add(hideB, WRAP, WRAP)
        top.add(head)
        col.add(top)
        val scroll = ScrollView(act)
        scroll.addView(list)
        col.add(scroll, MATCH, 0, 1f)
        addView(col, LayoutParams(MATCH, MATCH))
        addView(empty, LayoutParams(MATCH, WRAP, Gravity.CENTER))

        play.onTap { PlayerEngine.togglePlay() }
        prev.onTap { PlayerEngine.previous() }
        next.onTap { PlayerEngine.next() }
        shuffleB.onTap { PlayerEngine.toggleShuffle() }
        repeatB.onTap { PlayerEngine.cycleRepeat() }
        openB.setOnClickListener { onExpand?.invoke() }
        hideB.setOnClickListener { onHide?.invoke() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) elapsed.text = formatTime(p / 1000.0 * PlayerEngine.duration) }
            override fun onStartTrackingTouch(s: SeekBar?) { scrubbing = true }
            override fun onStopTrackingTouch(s: SeekBar?) { PlayerEngine.seek(seek.progress / 1000.0 * PlayerEngine.duration); scrubbing = false }
        })
        listen(Events.PLAYER) { reload() }
        listen(Events.SETTINGS) { reload() }
        listen(Events.TICK) { progress() }
        reload()
    }

    private fun reload() {
        val p = PlayerEngine; val th = Theme.current
        val t = p.current
        top.visibility = if (t == null) View.GONE else View.VISIBLE
        list.visibility = top.visibility
        empty.visibility = if (t == null) View.VISIBLE else View.GONE
        empty.setTextColor(th.fg2)
        title.setTextColor(th.fg); subtitle.setTextColor(th.fg2); upNext.setTextColor(th.fg3)
        elapsed.setTextColor(th.fg3); remaining.setTextColor(th.fg3)
        seek.progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
        seek.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(th.track)
        seek.thumbTintList = android.content.res.ColorStateList.valueOf(th.fg)
        listOf(play, prev, next).forEach { it.tint = th.fg }
        shuffleB.tint = if (p.shuffle) th.accentText else th.fg3
        repeatB.tint = if (p.repeatMode == PlayerEngine.Repeat.OFF) th.fg3 else th.accentText
        openB.setTextColor(th.accentText); hideB.setTextColor(th.accentText)
        play.iconDrawable = if (p.isPlaying) Icons.pause() else Icons.play()
        if (t != null) {
            title.text = t.title
            subtitle.text = "${t.artist} — ${t.album}"
            art.load(t, 900, t.album)
        }
        list.removeAllViews()
        if (t != null) for (i in (p.index + 1) until minOf(p.queue.size, p.index + 41)) list.add(upRow(p.queue[i], i), MATCH, 50.dp)
        progress()
    }

    private fun upRow(t: Track, i: Int): View {
        val th = Theme.current
        val r = act.hstack(10.dp)
        r.setPadding(0, 0, 4.dp, 0)
        val a = ArtworkView(act, 6f.dp); a.load(t, 160, t.album)
        r.add(a, 38.dp, 38.dp)
        val texts = act.vstack(1.dp)
        texts.add(act.semibold(14f).apply { text = t.title; setTextColor(th.fg) })
        texts.add(act.label(12f).apply { text = t.artist; setTextColor(th.fg2) })
        r.add(texts, 0, WRAP, 1f)
        r.setOnClickListener { PlayerEngine.jump(i) }
        return r
    }

    private fun progress() {
        if (scrubbing) return
        val p = PlayerEngine
        seek.progress = if (p.duration > 0) (p.currentTime / p.duration * 1000).toInt() else 0
        elapsed.text = formatTime(p.currentTime)
        remaining.text = "-" + formatTime(maxOf(p.duration - p.currentTime, 0.0))
    }
}

/**
 * Pantalla principal en tablet. Horizontal amplio: tres columnas. Vertical: barra lateral escondida
 * (botón «☰ MusicVox») y reproductor abajo.
 */
class TabletChrome(private val act: MainActivity, private val content: FrameLayout, private val mini: View) {
    val sidebar = SidebarView(act)
    val panel = NowPlayingPanel(act)
    private val panelButton = PillButton(act, "‹ Panel", 32)
    private val menuButton = act.label(17f, true).apply { text = "☰  MusicVox"; gravity = Gravity.CENTER_VERTICAL }
    private val dim = View(act).apply { setBackgroundColor(black(0.55f)); alpha = 0f; visibility = View.GONE }
    private val prefs = act.getSharedPreferences("tablet", 0)
    private var panelHidden = prefs.getBoolean("panelHidden", false)
    private var sidebarOpen = false
    lateinit var stack: NavStack
    val sideW = 236.dp
    private val panelW = 288.dp
    private val m = 12.dp

    /** Lo que cubre el contenido por arriba/abajo (para el relleno de las listas). */
    var contentTop = 0; private set
    var contentBottom = 0; private set
    var showMini = false; private set

    val wide get() = act.rootLayout.width >= 900.dp

    fun install(root: FrameLayout) {
        root.addView(panelButton, FrameLayout.LayoutParams(96.dp, 32.dp))
        root.addView(panel, FrameLayout.LayoutParams(panelW, MATCH))
        dim.setOnClickListener { setSidebar(false) }
        root.addView(dim, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(sidebar, FrameLayout.LayoutParams(sideW, MATCH))
        root.addView(menuButton, FrameLayout.LayoutParams(200.dp, 40.dp))
        menuButton.setOnClickListener { setSidebar(true) }
        sidebar.onSelect = { show(it) }
        sidebar.onSearch = { search() }
        panel.onExpand = { act.openNowPlaying() }
        panel.onHide = { setPanel(true) }
        panelButton.setOnClickListener { setPanel(false) }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob -> if (r - l != or_ - ol || b - t != ob - ot) root.post { layout() } }
        root.listen(Events.PLAYER) { layout() }
        root.listen(Events.SETTINGS) { menuButton.setTextColor(Theme.current.fg) }
        menuButton.setTextColor(Theme.current.fg)
    }

    fun layout() {
        val root = act.rootLayout
        val w = root.width; val h = root.height
        if (w == 0) return
        val top = maxOf(act.insetTop, m); val bottom = h - maxOf(act.insetBottom, m)
        val hasTrack = PlayerEngine.current != null
        fun place(v: View, x: Int, y: Int, width: Int, height: Int) {
            val lp = v.layoutParams as FrameLayout.LayoutParams
            lp.width = width; lp.height = height; lp.leftMargin = x; lp.topMargin = y; lp.gravity = Gravity.TOP or Gravity.START
            v.layoutParams = lp
        }
        if (wide) {
            place(sidebar, act.insetLeft + m, top, sideW, bottom - top)
            sidebar.translationX = 0f
            menuButton.visibility = View.GONE
            dim.visibility = View.GONE; sidebarOpen = false
        } else {
            place(sidebar, act.insetLeft + m, top, sideW, bottom - top)
            sidebar.translationX = if (sidebarOpen) 0f else -(sideW + m + act.insetLeft + 20.dp).toFloat()
            menuButton.visibility = View.VISIBLE
            place(menuButton, act.insetLeft + 20.dp, top, 200.dp, 40.dp)
        }
        val showPanel = wide && !panelHidden
        panel.visibility = if (showPanel) View.VISIBLE else View.GONE
        if (showPanel) place(panel, w - act.insetRight - m - panelW, top, panelW, bottom - top)
        val left = if (wide) act.insetLeft + m + sideW + 8.dp else act.insetLeft
        val right = if (showPanel) w - act.insetRight - m - panelW - 8.dp else w - act.insetRight
        showMini = hasTrack && !showPanel
        mini.visibility = if (showMini) View.VISIBLE else View.GONE
        panelButton.visibility = if (showMini && wide) View.VISIBLE else View.GONE
        if (showMini) {
            val pbW = if (wide) 96.dp else 0
            val mw = right - left - 20.dp - (if (pbW > 0) pbW + 10.dp else 0)
            place(mini, left + 10.dp, bottom - 64.dp, mw, 64.dp)
            place(panelButton, left + 10.dp + mw + 10.dp, bottom - 32.dp - 16.dp, pbW, 32.dp)
        }
        // Vertical: el contenido empieza debajo de «☰ MusicVox» para que «Atrás» no quede encima.
        val contentY = if (wide) 0 else top + 42.dp
        place(content, left, contentY, right - left, h - contentY)
        contentTop = if (wide) act.insetTop else 0
        contentBottom = (h - bottom) + if (showMini) 76.dp else 0
        act.notifyInsets()
    }

    private fun setSidebar(open: Boolean) {
        sidebarOpen = open
        dim.visibility = View.VISIBLE
        dim.animate().alpha(if (open) 1f else 0f).setDuration(280).withEndAction { if (!open) dim.visibility = View.GONE }.start()
        sidebar.animate().translationX(if (open) 0f else -(sideW + m + act.insetLeft + 20.dp).toFloat()).setDuration(280).start()
        menuButton.animate().alpha(if (open) 0f else 1f).setDuration(200).start()
    }

    private fun setPanel(hidden: Boolean) {
        panelHidden = hidden
        prefs.edit().putBoolean("panelHidden", hidden).apply()
        layout()
    }

    fun show(item: SideItem) {
        if (!wide && sidebarOpen) setSidebar(false)
        val s: Screen = when (item) {
            SideItem.Home -> HomeScreen(act)
            SideItem.Songs -> LibraryScreen(act, 0)
            SideItem.Albums -> LibraryScreen(act, 1)
            SideItem.Artists -> LibraryScreen(act, 2)
            SideItem.Folders -> LibraryScreen(act, 3)
            is SideItem.Smart -> {
                val p = SmartStore.smart.getOrNull(item.i) ?: return
                SmartListScreen(act, p)
            }
            is SideItem.Manual -> {
                val p = PlaylistStore.manual.firstOrNull { it.id == item.id } ?: return
                ManualPlaylistScreen(act, p)
            }
            SideItem.AllLists -> PlaylistsScreen(act)
            SideItem.Carousel -> { act.present(CoverFlowScreen(act)); return }
            SideItem.Stats -> StatsScreen(act)
            SideItem.SettingsItem -> SettingsScreen(act)
        }
        stack.setRoot(s)
    }

    private fun search() {
        sidebar.select(SideItem.Songs, false)
        show(SideItem.Songs)
        (stack.screens.firstOrNull() as? LibraryScreen)?.focusSearch()
    }
}

/** Reproduciendo a pantalla completa en tablet: portada y controles a la izquierda; letra, cola o ecualizador a la derecha. */
class TabletNowPlayingScreen(act: MainActivity) : Overlay(act) {
    private val art = ArtworkView(act, 16f.dp)
    private val source = act.semibold(12f)
    private val titleL = act.label(28f, true, 2)
    private val artistL = act.label(16f)
    private val seek = SeekBar(act).apply { max = 1000 }
    private val elapsed = act.label(12f); private val remaining = act.label(12f).apply { gravity = Gravity.END }
    private val play = IconButton(act, Icons.play(), 68, 40)
    private val prev = IconButton(act, Icons.previous(), 56, 32)
    private val next = IconButton(act, Icons.next(), 56, 32)
    private val shuffleB = IconButton(act, Icons.shuffle(), 44, 24)
    private val repeatB = IconButton(act, Icons.repeatAll(), 44, 24)
    private val repeatOne = act.label(9f, true).apply { text = "1"; gravity = Gravity.CENTER }
    private val closeB = IconButton(act, Icons.chevronDown(), 44, 26)
    private val left = act.vstack(6.dp)
    private val tabs = listOf("Letra", "A continuación", "Ecualizador").map { PillButton(act, it, 34) }
    private val outputB = IconButton(act, Icons.cast(), 34, 20)
    private val moreB = PillButton(act, "⋯", 34)
    private val card = GlassLayout(act, 20f.dp)
    private val lyrics = LyricsView(act)
    private var embeddedView: View? = null
    private val eqCard = GlassLayout(act, 20f.dp)
    private val eqGraph = EQGraphView(act)
    private val eqTitle = act.semibold(13f).apply { text = "Ecualizador" }
    private val eqPreset = act.semibold(12f).apply { gravity = Gravity.END }
    private var tab = 0
    private var scrubbing = false
    private lateinit var root: FrameLayout

    override fun build(): View {
        root = FrameLayout(act); root.isClickable = true
        root.addView(STGBackgroundView(act), FrameLayout.LayoutParams(MATCH, MATCH))
        val artBox = object : FrameLayout(act) { override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w) }
        artBox.addView(art, FrameLayout.LayoutParams(MATCH, MATCH))
        left.add(artBox, bottom = 12.dp)
        left.add(source); left.add(titleL); left.add(artistL, bottom = 8.dp)
        left.add(seek)
        val times = act.hstack(); times.add(elapsed, 0, WRAP, 1f); times.add(remaining, 0, WRAP, 1f)
        left.add(times, bottom = 4.dp)
        repeatB.addView(repeatOne, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        val controls = act.hstack()
        listOf(shuffleB, prev, play, next, repeatB).forEachIndexed { i, b -> if (i > 0) controls.add(View(act), 0, 1, 1f); controls.add(b, WRAP, WRAP) }
        left.add(controls)
        root.addView(left, FrameLayout.LayoutParams(100, WRAP))
        tabs.forEachIndexed { i, b -> b.setOnClickListener { select(i) }; root.addView(b, FrameLayout.LayoutParams(WRAP, 34.dp)) }
        root.addView(outputB, FrameLayout.LayoutParams(34.dp, 34.dp))
        root.addView(moreB, FrameLayout.LayoutParams(44.dp, 34.dp))
        card.addView(lyrics, FrameLayout.LayoutParams(MATCH, MATCH).apply { setMargins(12.dp, 12.dp, 12.dp, 12.dp) })
        root.addView(card, FrameLayout.LayoutParams(100, 100))
        val eqCol = act.vstack(2.dp).apply { setPadding(10.dp, 12.dp, 10.dp, 6.dp) }
        val eqHead = act.hstack(); eqHead.add(eqTitle, 0, WRAP, 1f); eqHead.add(eqPreset, 0, WRAP, 1f)
        eqHead.setPadding(8.dp, 0, 8.dp, 0)
        eqCol.add(eqHead); eqCol.add(eqGraph, MATCH, 0, 1f)
        eqCard.addView(eqCol, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(eqCard, FrameLayout.LayoutParams(100, 132.dp))
        root.addView(closeB, FrameLayout.LayoutParams(44.dp, 44.dp))

        closeB.onTap { close() }
        play.onTap { PlayerEngine.togglePlay() }
        prev.onTap { PlayerEngine.previous() }
        next.onTap { PlayerEngine.next() }
        shuffleB.onTap { PlayerEngine.toggleShuffle() }
        repeatB.onTap { PlayerEngine.cycleRepeat() }
        outputB.onTap { openOutputPicker(act) }
        moreB.setOnClickListener { showMore() }
        eqGraph.onChange = { i, g ->
            val gains = if (AudioSettings.presetId == "custom") AudioSettings.customGains else AudioSettings.currentGains.copyOf()
            gains[i] = g
            if (AudioSettings.presetId != "custom") AudioSettings.presetId = "custom"
            AudioSettings.eqOn = true
            AudioSettings.customGains = gains
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) elapsed.text = formatTime(p / 1000.0 * PlayerEngine.duration) }
            override fun onStartTrackingTouch(s: SeekBar?) { scrubbing = true }
            override fun onStopTrackingTouch(s: SeekBar?) { PlayerEngine.seek(seek.progress / 1000.0 * PlayerEngine.duration); scrubbing = false }
        })
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob -> if (r - l != or_ - ol || b - t != ob - ot) root.post { layout() } }
        act.onInsets { root.post { layout() } }
        root.listen(Events.PLAYER) { refresh() }
        root.listen(Events.SETTINGS) { refresh() }
        root.listen(Events.TICK) { progress() }
        root.listen(AudioSettings.CHANGED) { eqChanged() }
        select(0)
        return root
    }

    private fun place(v: View, x: Int, y: Int, w: Int, h: Int) {
        val lp = v.layoutParams as FrameLayout.LayoutParams
        lp.leftMargin = x; lp.topMargin = y; lp.width = w; lp.height = h; lp.gravity = Gravity.TOP or Gravity.START
        v.layoutParams = lp
    }

    private fun layout() {
        val w = root.width; val h = root.height
        if (w == 0) return
        place(closeB, act.insetLeft + 16.dp, maxOf(act.insetTop, 12.dp), 44.dp, 44.dp)
        val landscape = w > h
        val top = maxOf(act.insetTop, 12.dp) + 48.dp; val bottom = h - maxOf(act.insetBottom, 20.dp)
        // Columna izquierda
        val leftW = if (landscape) minOf(420.dp, (w * 0.4f).toInt()) else minOf(340.dp, (w * 0.44f).toInt())
        val leftX = act.insetLeft + if (landscape) 56.dp else 28.dp
        left.measure(View.MeasureSpec.makeMeasureSpec(leftW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val lh = minOf(left.measuredHeight, bottom - top)
        place(left, leftX, top + maxOf((bottom - top - lh) / 2, 0), leftW, lh)
        // Columna derecha
        val rx = leftX + leftW + if (landscape) 52.dp else 28.dp
        val rw = w - act.insetRight - 28.dp - rx
        val barY = maxOf(act.insetTop, 12.dp) + 5.dp
        place(moreB, w - act.insetRight - 28.dp - 44.dp, barY, 44.dp, 34.dp)
        place(outputB, w - act.insetRight - 28.dp - 44.dp - 46.dp, barY, 34.dp, 34.dp)
        tabs[1].text = if (rw < 400.dp) "Cola" else "A continuación"
        val natural = tabs.sumOf { it.paint.measureText(it.text.toString()).toInt() + 36.dp } + (tabs.size - 1) * 8.dp
        var x = rx
        for (t in tabs) {
            val tw = if (natural > rw) (rw - (tabs.size - 1) * 8.dp) / tabs.size else t.paint.measureText(t.text.toString()).toInt() + 36.dp
            place(t, x, top - 6.dp, tw, 34.dp); x += tw + 8.dp
        }
        val eqH = 132.dp
        eqCard.visibility = if (tab == 2) View.GONE else View.VISIBLE
        val cardBottom = if (tab == 2) bottom else bottom - eqH - 14.dp
        place(card, rx, top + 42.dp, rw, cardBottom - top - 42.dp)
        place(eqCard, rx, bottom - eqH, rw, eqH)
    }

    private fun select(i: Int) {
        tab = i
        tabs.forEachIndexed { k, b -> b.isOn = k == i }
        embeddedView?.let { card.removeView(it) }; embeddedView = null
        lyrics.visibility = if (i == 0) View.VISIBLE else View.GONE
        when (i) {
            0 -> lyrics.show(PlayerEngine.current)
            1 -> embed(QueuePanel(act))
            2 -> { val s = AudioScreen(act); s.embedded = true; embed(NavStack(act, s).host) }
        }
        refresh()
        root.post { layout() }
    }

    private fun embed(v: View) { card.addView(v, FrameLayout.LayoutParams(MATCH, MATCH)); embeddedView = v }

    private fun eqChanged() {
        val th = Theme.current
        eqGraph.gains = AudioSettings.currentGains
        eqPreset.text = if (AudioSettings.eqOn) (EQPreset.all.firstOrNull { it.id == AudioSettings.presetId }?.name ?: "Personal") else "Apagado"
        eqPreset.setTextColor(th.accentText); eqTitle.setTextColor(th.fg)
        eqGraph.alpha = if (AudioSettings.eqOn) 1f else 0.5f
    }

    private fun refresh() {
        val p = PlayerEngine; val th = Theme.current
        titleL.setTextColor(th.fg); artistL.setTextColor(th.fg2); source.setTextColor(th.accentText)
        elapsed.setTextColor(th.fg3); remaining.setTextColor(th.fg3)
        seek.progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
        seek.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(th.track)
        seek.thumbTintList = android.content.res.ColorStateList.valueOf(th.fg)
        listOf(play, prev, next, closeB, outputB).forEach { it.tint = th.fg }
        outputB.background = roundRect(th.glass2, 17f.dp)
        shuffleB.tint = if (p.shuffle) th.accentText else th.fg3
        repeatB.tint = if (p.repeatMode == PlayerEngine.Repeat.OFF) th.fg3 else th.accentText
        repeatOne.visibility = if (p.repeatMode == PlayerEngine.Repeat.ONE) View.VISIBLE else View.GONE
        repeatOne.setTextColor(th.accentText)
        play.iconDrawable = if (p.isPlaying) Icons.pause() else Icons.play()
        lyrics.applyTheme()
        eqChanged()
        val t = p.current
        if (t == null) { titleL.text = "Nada en reproducción"; artistL.text = null; source.text = null; return }
        titleL.text = t.title
        artistL.text = "${t.artist} — ${t.album}"
        source.text = "${p.index + 1} DE ${p.queue.size} · ${t.originLabel()}"
        art.load(t, 900, t.album)
        if (tab == 0) lyrics.show(t)
        progress()
    }

    private fun progress() {
        if (scrubbing) return
        val p = PlayerEngine
        seek.progress = if (p.duration > 0) (p.currentTime / p.duration * 1000).toInt() else 0
        if (tab == 0) lyrics.update(p.currentTime)
        elapsed.text = formatTime(p.currentTime)
        remaining.text = "-" + formatTime(maxOf(p.duration - p.currentTime, 0.0))
    }

    private fun showMore() {
        val t = PlayerEngine.current ?: return
        val album = LibraryStore.albums.firstOrNull { a -> a.tracks.any { it.id == t.id } }
        val albumTracks = album?.tracks ?: listOf(t)
        act.actionSheet("${t.title}\n${t.artist} — ${t.album}", listOf(
            "Datos y carátula del álbum" to { album?.let { act.present(ScreenOverlay(act, AlbumMetadataScreen(act, it.tracks))) } ?: Unit },
            "Agregar a una lista…" to { PlaylistPicker.present(act, listOf(t)) },
            "Tocar el álbum completo" to { val i = albumTracks.indexOfFirst { it.id == t.id }; if (i >= 0) PlayerEngine.play(albumTracks, i) },
            "Buscar la letra otra vez" to { LyricsStore.remove(t); select(0); lyrics.show(null); lyrics.show(t) },
            "Temporizador para dormir" to { select(2) }
        ))
    }
}

/** La cola dentro de la tarjeta de Reproduciendo (tablet): tocar salta, arrastrar reordena, deslizar quita. */
class QueuePanel(private val act: MainActivity) : FrameLayout(act) {
    private val listV = androidx.recyclerview.widget.RecyclerView(act)
    private val adapter = object : androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
        override fun getItemCount() = PlayerEngine.queue.size
        override fun onCreateViewHolder(p: android.view.ViewGroup, vt: Int) = object : androidx.recyclerview.widget.RecyclerView.ViewHolder(TrackRowView(act)) {}
        override fun onBindViewHolder(h: androidx.recyclerview.widget.RecyclerView.ViewHolder, i: Int) {
            val q = PlayerEngine.queue
            val t = q[i]
            val sub = if (i == PlayerEngine.index) "Sonando ahora" else if (i < PlayerEngine.index) "Ya sonó · ${t.artist}" else t.artist
            (h.itemView as TrackRowView).bind(Row.Song(t, q, i, subtitle = sub), { PlayerEngine.jump(h.bindingAdapterPosition) }, { trackMenu(act, listOf(t)) })
            h.itemView.alpha = if (i < PlayerEngine.index) 0.5f else 1f
        }
    }
    init {
        listV.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(act)
        listV.adapter = adapter
        listV.setPadding(0, 8.dp, 0, 8.dp); listV.clipToPadding = false
        addView(listV, LayoutParams(MATCH, MATCH))
        androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            androidx.recyclerview.widget.ItemTouchHelper.UP or androidx.recyclerview.widget.ItemTouchHelper.DOWN, androidx.recyclerview.widget.ItemTouchHelper.LEFT) {
            override fun getSwipeDirs(rv: androidx.recyclerview.widget.RecyclerView, vh: androidx.recyclerview.widget.RecyclerView.ViewHolder) =
                if (vh.bindingAdapterPosition == PlayerEngine.index) 0 else super.getSwipeDirs(rv, vh)
            override fun onMove(rv: androidx.recyclerview.widget.RecyclerView, a: androidx.recyclerview.widget.RecyclerView.ViewHolder, b: androidx.recyclerview.widget.RecyclerView.ViewHolder): Boolean {
                PlayerEngine.move(a.bindingAdapterPosition, b.bindingAdapterPosition)
                adapter.notifyItemMoved(a.bindingAdapterPosition, b.bindingAdapterPosition); return true
            }
            override fun onSwiped(vh: androidx.recyclerview.widget.RecyclerView.ViewHolder, dir: Int) { PlayerEngine.remove(vh.bindingAdapterPosition) }
            override fun clearView(rv: androidx.recyclerview.widget.RecyclerView, vh: androidx.recyclerview.widget.RecyclerView.ViewHolder) { super.clearView(rv, vh); adapter.notifyDataSetChanged() }
        }).attachToRecyclerView(listV)
        listen(Events.PLAYER) { adapter.notifyDataSetChanged() }
        listen(Events.SETTINGS) { adapter.notifyDataSetChanged() }
        listV.post { (listV.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(PlayerEngine.index, 0) }
    }
}
