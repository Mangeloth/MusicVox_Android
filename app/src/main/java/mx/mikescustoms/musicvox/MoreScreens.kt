package mx.mikescustoms.musicvox

import android.graphics.Outline
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.*
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/** Carrusel de portadas a pantalla completa (como el Cover Flow del iPod). Tocar una portada la voltea y muestra las canciones. */
class CoverFlowScreen(act: MainActivity) : Overlay(act) {
    private val albums = LibraryStore.albums
    private lateinit var rv: RecyclerView
    private val titleL = act.label(20f, true).apply { gravity = Gravity.CENTER }
    private val artistL = act.label(15f).apply { gravity = Gravity.CENTER }
    private val closeB = IconButton(act, Icons.chevronDown(), 44)
    private var centered = -1
    private val back = AlbumBackPanel(act)
    private var flipped: Int? = null
    /** Se abrió solo al girar el teléfono. */
    var auto = false
    private val tablet = act.tabletChrome != null
    private val player = LandscapePlayerView(act)
    private val nowPill = PillButton(act, "Reproduciendo ›", 34)
    private val mini = MiniPlayer(act).apply { setOnClickListener { act.openNowPlaying() } }
    private lateinit var info: LinearLayout
    var showingPlayer = false; private set

    override fun build(): View {
        val root = FrameLayout(act); root.isClickable = true
        root.addView(STGBackgroundView(act), FrameLayout.LayoutParams(MATCH, MATCH))
        rv = RecyclerView(act)
        val lm = LinearLayoutManager(act, LinearLayoutManager.HORIZONTAL, false)
        rv.layoutManager = lm
        rv.clipToPadding = false
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = albums.size
            override fun onCreateViewHolder(p: ViewGroup, vt: Int) = object : RecyclerView.ViewHolder(ArtworkView(act, 6f.dp)) {}
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                val side = coverSide()
                h.itemView.layoutParams = RecyclerView.LayoutParams(side, side)
                (h.itemView as ArtworkView).load(albums[i].first, 600, albums[i].title)
                h.itemView.setOnClickListener { if (i == centered) flip(i) else rv.smoothScrollBy(((h.itemView.left + h.itemView.width / 2) - rv.width / 2), 0) }
            }
        }
        LinearSnapHelper().attachToRecyclerView(rv)
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() { override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) { transform() } })
        root.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        info = act.vstack(4.dp); info.add(titleL); info.add(artistL)
        root.addView(info, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        back.visibility = View.GONE
        root.addView(back, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        player.visibility = View.GONE; player.alpha = 0f
        player.onBack = { hidePlayer() }
        root.addView(player, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(closeB, FrameLayout.LayoutParams(44.dp, 44.dp))
        root.addView(nowPill, FrameLayout.LayoutParams(WRAP, 34.dp, Gravity.TOP or Gravity.END))
        nowPill.setOnClickListener { showPlayer() }
        // Tablet: mini reproductor arriba a la derecha, como en iPad.
        if (tablet) root.addView(mini, FrameLayout.LayoutParams(320.dp, 56.dp, Gravity.TOP or Gravity.END))
        closeB.onTap { close() }
        act.onInsets {
            (closeB.layoutParams as FrameLayout.LayoutParams).apply { topMargin = act.insetTop + 4.dp; leftMargin = act.insetLeft + 12.dp }
            (nowPill.layoutParams as? FrameLayout.LayoutParams)?.apply { topMargin = act.insetTop + 10.dp; rightMargin = act.insetRight + 14.dp }
            (mini.layoutParams as? FrameLayout.LayoutParams)?.apply { topMargin = act.insetTop + 8.dp; rightMargin = act.insetRight + 18.dp }
            (info.layoutParams as FrameLayout.LayoutParams).bottomMargin = act.insetBottom + 28.dp
            root.requestLayout()
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) root.post {
                val side = coverSide(); val pad = (root.width - side) / 2
                rv.setPadding(pad, 0, pad, 0)
                // Fila de portadas centrada entre el botón de arriba y el título del álbum.
                val top = act.insetTop + if (tablet) 80.dp else 56.dp
                val bottom = root.height - act.insetBottom - 28.dp - info.height - 12.dp
                val rvH = side + 24.dp
                (rv.layoutParams as FrameLayout.LayoutParams).apply { height = rvH; gravity = Gravity.TOP; topMargin = top + maxOf((bottom - top - rvH) / 2, 0) }
                (back.layoutParams as FrameLayout.LayoutParams).apply { width = min(root.width - 48.dp, 420.dp); height = min(root.height - act.insetTop - act.insetBottom - 120.dp, 520.dp) }
                rv.adapter?.notifyDataSetChanged(); back.requestLayout()
                val cur = PlayerEngine.current?.albumKey
                val start = albums.indexOfFirst { it.key == cur }.coerceAtLeast(0)
                lm.scrollToPositionWithOffset(start, 0); rv.post { transform() }
            }
        }
        root.listen(Events.SETTINGS) { themeChanged() }
        root.listen(Events.PLAYER) { themeChanged() }
        themeChanged()
        return root
    }

    private fun themeChanged() {
        titleL.setTextColor(Theme.current.fg); artistL.setTextColor(Theme.current.fg2); closeB.tint = Theme.current.fg
        val playing = PlayerEngine.current != null
        nowPill.visibility = if (!tablet && playing && !showingPlayer && flipped == null) View.VISIBLE else View.GONE
        mini.visibility = if (tablet && playing) View.VISIBLE else View.GONE
    }

    /** Portadas a la medida de la pantalla: más chicas en teléfonos chicos, sin pasarse en tablet. */
    private fun coverSide(): Int {
        val r = act.rootLayout
        val avail = min(r.width, r.height - act.insetTop - act.insetBottom - 110.dp)
        return (avail * if (tablet) 0.5f else 0.6f).toInt().coerceIn(120.dp, 420.dp)
    }

    /** Igual que el iPod: al elegir una canción pasa al reproductor horizontal (en tablet, al Reproduciendo de tablet). */
    private fun picked() {
        mainHandler.postDelayed({
            if (flipped != null) unflip()
            if (tablet) act.openNowPlaying() else mainHandler.postDelayed({ showPlayer() }, 260)
        }, 250)
    }

    fun showPlayer() {
        if (PlayerEngine.current == null || showingPlayer) return
        if (tablet) { act.openNowPlaying(); return }
        showingPlayer = true
        player.visibility = View.VISIBLE
        player.refresh()
        player.animate().alpha(1f).setDuration(300).start()
        rv.animate().alpha(0f).setDuration(300).start(); info.animate().alpha(0f).setDuration(300).start()
        themeChanged()
    }

    private fun hidePlayer() {
        if (!showingPlayer) return
        showingPlayer = false
        // Vuelve con la portada de lo que está sonando al centro.
        val cur = PlayerEngine.current?.albumKey
        val i = albums.indexOfFirst { it.key == cur }
        if (i >= 0) { (rv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(i, 0); rv.post { transform() } }
        player.animate().alpha(0f).setDuration(300).withEndAction { player.visibility = View.GONE }.start()
        rv.animate().alpha(1f).setDuration(300).start(); info.animate().alpha(1f).setDuration(300).start()
        themeChanged()
    }

    /** Las portadas de los lados giran en 3D y se encogen, como en el iPod. */
    private fun transform() {
        val mid = rv.width / 2f
        var best = -1; var bestD = Float.MAX_VALUE
        for (k in 0 until rv.childCount) {
            val v = rv.getChildAt(k)
            val c = (v.left + v.right) / 2f
            val d = (c - mid) / v.width
            val ad = min(abs(d), 1f)
            v.cameraDistance = 6000 * act.resources.displayMetrics.density
            v.rotationY = -sign(d) * 60f * ad
            v.scaleX = 1 - 0.25f * ad; v.scaleY = v.scaleX
            val near = d.coerceIn(-1f, 1f)
            // Las de los lados se enciman, como una fila de discos.
            v.translationX = -near * v.width * 0.25f - (d - near) * v.width * 0.55f
            v.translationZ = -abs(d)
            v.alpha = if (abs(d) > 4) 0f else 1f - 0.12f * min(abs(d), 4f)
            if (abs(d) < bestD) { bestD = abs(d); best = rv.getChildAdapterPosition(v) }
        }
        if (best != centered && best >= 0) {
            centered = best
            titleL.text = albums[best].title; artistL.text = albums[best].artist
            rv.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun flip(i: Int) {
        flipped = i
        back.show(albums[i], { unflip() }) { picked() }
        back.visibility = View.VISIBLE
        themeChanged()
        back.rotationY = -90f; back.cameraDistance = 8000 * act.resources.displayMetrics.density
        back.animate().rotationY(0f).setDuration(320).start()
        rv.animate().alpha(0.15f).setDuration(250).start()
    }

    private fun unflip() {
        flipped = null
        back.animate().rotationY(90f).setDuration(250).withEndAction { back.visibility = View.GONE; back.rotationY = 0f }.start()
        rv.animate().alpha(if (showingPlayer) 0f else 1f).setDuration(250).start()
        themeChanged()
    }

    override fun back(): Boolean {
        if (flipped != null) { unflip(); return true }
        if (showingPlayer) { hidePlayer(); return true }
        return false
    }
}

/** Reverso del álbum en el carrusel: título y lista de canciones para tocar. */
class AlbumBackPanel(val act: MainActivity) : GlassLayout(act, 16f.dp) {
    private val title = act.label(18f, true, 2)
    private val sub = act.label(13f)
    private val list = act.vstack()
    private val flipB = IconButton(act, Icons.flipBack(), 40)
    init {
        val col = act.vstack(4.dp).apply { setPadding(16.dp, 12.dp, 16.dp, 12.dp) }
        val top = act.hstack(); val texts = act.vstack(2.dp); texts.add(title); texts.add(sub)
        top.add(texts, 0, WRAP, 1f); top.add(flipB, 40.dp, 40.dp)
        col.add(top)
        col.add(ScrollView(act).apply { addView(list) }, MATCH, 0, 1f, top = 8.dp)
        addView(col, LayoutParams(MATCH, MATCH))
        isClickable = true
    }
    fun show(a: Album, onBack: () -> Unit, onPick: () -> Unit = {}) {
        val th = Theme.current
        title.text = a.title; title.setTextColor(th.fg)
        sub.text = listOfNotNull(a.artist, a.year.takeIf { it > 0 }?.toString()).joinToString(" · "); sub.setTextColor(th.fg2)
        flipB.tint = th.accentText; flipB.onTap(onBack)
        list.removeAllViews()
        a.tracks.forEachIndexed { i, t ->
            val r = act.hstack(10.dp)
            r.add(act.semibold(13f).apply { text = if (t.trackNumber > 0) "${t.trackNumber}" else "•"; setTextColor(th.fg3); gravity = Gravity.CENTER }, 26.dp, WRAP)
            r.add(act.label(15f).apply { text = t.title; setTextColor(if (PlayerEngine.current?.id == t.id) th.accentText else th.fg) }, 0, WRAP, 1f)
            r.add(act.label(12f).apply { text = formatTime(t.duration); setTextColor(th.fg3) }, WRAP, WRAP)
            r.setPadding(0, 10.dp, 0, 10.dp)
            r.setOnClickListener { PlayerEngine.play(a.tracks, i); show(a, onBack, onPick); onPick() }
            list.add(r)
        }
    }
}

/** Portada con reflejo debajo, que se desvanece hacia abajo (como el iPod). */
class ReflectedArt(act: MainActivity) : FrameLayout(act) {
    val art = ArtworkView(act, 6f.dp)
    private val refl = ArtworkView(act, 6f.dp)
    private val fadeHolder = object : FrameLayout(act) {
        private val fade = android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
        init { setLayerType(LAYER_TYPE_HARDWARE, null); setWillNotDraw(false) }
        override fun dispatchDraw(c: android.graphics.Canvas) {
            super.dispatchDraw(c)
            fade.shader = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat(), intArrayOf(android.graphics.Color.BLACK, android.graphics.Color.TRANSPARENT), floatArrayOf(0f, 0.4f), android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fade)
        }
    }
    init {
        refl.scaleY = -1f; refl.alpha = 0.25f
        fadeHolder.addView(refl, LayoutParams(MATCH, MATCH))
        addView(fadeHolder); addView(art)
    }
    fun load(t: Track?, size: Int, fallback: String) { art.load(t, size, fallback); refl.load(t, size, fallback) }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val side = r - l
        art.layout(0, 0, side, side)
        fadeHolder.layout(0, side + 3.dp, side, side + 3.dp + side)
        refl.layout(0, 0, side, side)
    }
    override fun onMeasure(w: Int, h: Int) {
        val side = MeasureSpec.getSize(w)
        val ms = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
        art.measure(ms, ms); fadeHolder.measure(ms, ms); refl.measure(ms, ms)
        setMeasuredDimension(side, (side * 1.3f).toInt())
    }
}

/** Reproductor horizontal estilo iPod: portada inclinada con reflejo a la izquierda y controles a la derecha. */
class LandscapePlayerView(private val act: MainActivity) : FrameLayout(act) {
    private val artHolder = ReflectedArt(act)
    private val lyrics = LyricsView(act)
    private var showingLyrics = false
    private val position = act.semibold(12f)
    private val title = act.label(26f, true, 2)
    private val artist = act.label(16f)
    private val seek = SeekBar(act).apply { max = 1000 }
    private val elapsed = act.semibold(12f); private val remaining = act.semibold(12f).apply { gravity = Gravity.END }
    private val play = IconButton(act, Icons.play(), 64, 36)
    private val prev = IconButton(act, Icons.previous(), 52, 28)
    private val next = IconButton(act, Icons.next(), 52, 28)
    private val shuffleB = IconButton(act, Icons.shuffle(), 44, 24)
    private val repeatB = IconButton(act, Icons.repeatAll(), 44, 24)
    private val repeatOne = act.label(9f, true).apply { text = "1"; gravity = Gravity.CENTER }
    private val lyricsPill = PillButton(act, "Letra", 34)
    private val queuePill = PillButton(act, "Cola", 34)
    private val routeB = IconButton(act, Icons.cast(), 36, 20)
    private val backPill = PillButton(act, "‹ Carrusel", 34)
    private val column = act.vstack()
    private var scrubbing = false
    var onBack: (() -> Unit)? = null

    init {
        isClickable = true
        addView(artHolder); addView(lyrics)
        lyrics.alpha = 0f; lyrics.visibility = View.GONE
        repeatB.addView(repeatOne, LayoutParams(WRAP, WRAP, Gravity.CENTER))
        val times = act.hstack(); times.add(elapsed, 0, WRAP, 1f); times.add(remaining, 0, WRAP, 1f)
        val controls = act.hstack().apply { gravity = Gravity.CENTER_VERTICAL }
        listOf(shuffleB, prev, play, next, repeatB).forEachIndexed { i, b -> if (i > 0) controls.add(View(act), 0, 1, 1f); controls.add(b, WRAP, WRAP) }
        val pills = act.hstack(10.dp).apply { gravity = Gravity.CENTER_VERTICAL }
        pills.add(lyricsPill, WRAP, 34.dp); pills.add(queuePill, WRAP, 34.dp); pills.add(routeB, 52.dp, 36.dp); pills.add(backPill, WRAP, 34.dp)
        column.add(position); column.add(title); column.add(artist, bottom = 18.dp)
        column.add(seek); column.add(times, top = 2.dp, bottom = 10.dp)
        column.add(controls, bottom = 14.dp)
        column.add(android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(pills) })
        addView(column)
        play.onTap { PlayerEngine.togglePlay() }
        prev.onTap { PlayerEngine.previous() }
        next.onTap { PlayerEngine.next() }
        shuffleB.onTap { PlayerEngine.toggleShuffle() }
        repeatB.onTap { PlayerEngine.cycleRepeat() }
        routeB.onTap { openOutputPicker(act) }
        lyricsPill.setOnClickListener { toggleLyrics() }
        queuePill.setOnClickListener { act.present(QueueScreen(act)) }
        backPill.setOnClickListener { onBack?.invoke() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) showTimes(p / 1000.0 * PlayerEngine.duration) }
            override fun onStartTrackingTouch(s: SeekBar?) { scrubbing = true }
            override fun onStopTrackingTouch(s: SeekBar?) { PlayerEngine.seek(seek.progress / 1000.0 * PlayerEngine.duration); scrubbing = false }
        })
        // Deslizar a la derecha regresa al carrusel.
        val swipe = android.view.GestureDetector(act, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 != null && e2.x - e1.x > 80.dp && abs(vx) > abs(vy)) { onBack?.invoke(); return true }
                return false
            }
        })
        setOnTouchListener { _, e -> swipe.onTouchEvent(e); false }
        listen(Events.PLAYER) { refresh() }
        listen(Events.SETTINGS) { refresh() }
        listen(Events.TICK) { progress() }
        act.onInsets { requestLayout() }
    }

    override fun onMeasure(w: Int, h: Int) {
        val W = MeasureSpec.getSize(w); val H = MeasureSpec.getSize(h)
        setMeasuredDimension(W, H)
        val gl = act.insetLeft; val gr = act.insetRight; val gt = act.insetTop; val gb = act.insetBottom
        val gh = H - gt - gb
        if (W > H) {
            val side = min(gh * 0.66f, W * 0.34f).toInt()
            artHolder.measure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val colW = W - gr - 28.dp - (W / 2 - 40.dp)
            column.measure(MeasureSpec.makeMeasureSpec(colW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(gh - 16.dp, MeasureSpec.AT_MOST))
            lyrics.measure(MeasureSpec.makeMeasureSpec(W / 2 - 52.dp - gl - 12.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(gh - 12.dp, MeasureSpec.EXACTLY))
        } else {
            // Vertical (teléfono derecho): portada arriba, controles abajo.
            val colW = W - gl - gr - 48.dp
            column.measure(MeasureSpec.makeMeasureSpec(colW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(gh, MeasureSpec.AT_MOST))
            val side = min(colW * 0.8f, (gh - column.measuredHeight - 60.dp) / 1.15f).toInt().coerceAtLeast(80.dp)
            artHolder.measure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            lyrics.measure(MeasureSpec.makeMeasureSpec(colW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((side * 1.1f).toInt(), MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val W = r - l; val H = b - t
        val gl = act.insetLeft; val gt = act.insetTop; val gh = H - gt - act.insetBottom
        val side = artHolder.measuredWidth
        if (W > H) {
            val cx = gl + (W / 2 - 40.dp - gl) / 2
            val top = gt + maxOf(((gh - side * 1.22f) / 2).toInt(), 6.dp)
            artHolder.layout(cx - side / 2, top, cx + side / 2, top + artHolder.measuredHeight)
            artHolder.pivotX = side / 2f; artHolder.pivotY = side / 2f
            artHolder.cameraDistance = 900 * 8 * resources.displayMetrics.density
            artHolder.rotationY = 14.4f
            val cl = W / 2 - 40.dp
            val ct = gt + maxOf((gh - column.measuredHeight) / 2, 8.dp)
            column.layout(cl, ct, cl + column.measuredWidth, ct + column.measuredHeight)
            lyrics.layout(gl + 12.dp, gt + 6.dp, gl + 12.dp + lyrics.measuredWidth, gt + 6.dp + lyrics.measuredHeight)
        } else {
            artHolder.rotationY = 0f
            val total = (side * 1.1f).toInt() + 24.dp + column.measuredHeight
            val top = gt + maxOf((gh - total) / 2, 12.dp)
            artHolder.layout((W - side) / 2, top, (W + side) / 2, top + artHolder.measuredHeight)
            val cl = gl + 24.dp; val ct = top + (side * 1.1f).toInt() + 24.dp
            column.layout(cl, ct, cl + column.measuredWidth, ct + column.measuredHeight)
            lyrics.layout(cl, top, cl + lyrics.measuredWidth, top + lyrics.measuredHeight)
        }
    }

    private fun toggleLyrics() {
        showingLyrics = !showingLyrics
        if (showingLyrics) lyrics.show(PlayerEngine.current)
        lyrics.visibility = View.VISIBLE
        lyrics.animate().alpha(if (showingLyrics) 1f else 0f).setDuration(250).withEndAction { if (!showingLyrics) lyrics.visibility = View.GONE }.start()
        artHolder.animate().alpha(if (showingLyrics) 0f else 1f).setDuration(250).start()
        refresh()
    }

    fun refresh() {
        val p = PlayerEngine; val th = Theme.current
        title.setTextColor(th.fg); artist.setTextColor(th.fg2); position.setTextColor(th.fg3)
        elapsed.setTextColor(th.fg2); remaining.setTextColor(th.fg2)
        seek.progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
        seek.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(th.track)
        seek.thumbTintList = android.content.res.ColorStateList.valueOf(th.fg)
        listOf(play, prev, next, routeB).forEach { it.tint = th.fg }
        routeB.background = roundRect(th.glass2, 18f.dp)
        play.iconDrawable = if (p.isPlaying) Icons.pause() else Icons.play()
        shuffleB.tint = if (p.shuffle) th.accentText else th.fg3
        repeatB.tint = if (p.repeatMode == PlayerEngine.Repeat.OFF) th.fg3 else th.accentText
        repeatOne.visibility = if (p.repeatMode == PlayerEngine.Repeat.ONE) View.VISIBLE else View.GONE
        repeatOne.setTextColor(th.accentText)
        lyricsPill.isOn = showingLyrics
        lyrics.applyTheme()
        val t = p.current
        if (t == null) { title.text = "Nada en reproducción"; artist.text = null; position.text = null; return }
        title.text = t.title; artist.text = t.artist
        position.text = "${p.index + 1} de ${p.queue.size} · ${t.album}"
        artHolder.load(t, 600, t.album)
        if (showingLyrics) lyrics.show(t)
        progress()
    }

    private fun progress() {
        if (scrubbing) return
        val p = PlayerEngine
        seek.progress = if (p.duration > 0) (p.currentTime / p.duration * 1000).toInt() else 0
        if (showingLyrics) lyrics.update(p.currentTime)
        showTimes(p.currentTime)
    }

    private fun showTimes(t: Double) {
        elapsed.text = formatTime(t)
        remaining.text = "-" + formatTime(maxOf(PlayerEngine.duration - t, 0.0))
    }
}
