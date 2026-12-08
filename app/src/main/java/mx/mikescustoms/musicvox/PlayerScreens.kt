package mx.mikescustoms.musicvox

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.DateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.min

/** Pantalla «Reproduciendo»: portada tipo carrusel (deslizar cambia de canción, tocar voltea a la info). */
class NowPlayingScreen(act: MainActivity) : Overlay(act) {
    private val bg = STGBackgroundView(act)
    private val artHost = FrameLayout(act)
    private val art = ArtworkView(act, 14f.dp)
    private val prevArt = ArtworkView(act, 14f.dp)
    private val nextArt = ArtworkView(act, 14f.dp)
    private val back = FrameLayout(act)
    private val backStack = act.vstack()
    private var flipped = false
    private var shownId: String? = null
    private val source = act.semibold(12f)
    private val titleL = act.label(22f, true, 2)
    private val artistL = act.label(17f)
    private val seek = SeekBar(act)
    private val elapsed = act.semibold(12f)
    private val remaining = act.semibold(12f).apply { gravity = Gravity.END }
    private val playB = IconButton(act, Icons.play(), 72, 44)
    private val prevB = IconButton(act, Icons.previous(), 60, 34)
    private val nextB = IconButton(act, Icons.next(), 60, 34)
    private val shuffleB = IconButton(act, Icons.shuffle(), 44)
    private val repeatB = IconButton(act, Icons.repeatAll(), 44)
    private val repeatOne = act.label(9f, true).apply { text = "1"; gravity = Gravity.CENTER }
    private val closeB = IconButton(act, Icons.chevronDown(), 44)
    private val lyricsB = IconButton(act, Icons.lyrics(), 44)
    private val queueB = IconButton(act, Icons.queue(), 44)
    private val castB = IconButton(act, Icons.cast(), 44)
    private val audioB = IconButton(act, Icons.audio(), 44)
    private val moreB = IconButton(act, Icons.more(), 44)
    private var scrubbing = false
    private val lyrics = LyricsView(act)
    private var showingLyrics = false
    private lateinit var column: LinearLayout

    override fun build(): View {
        val root = FrameLayout(act)
        root.isClickable = true
        root.addView(bg, FrameLayout.LayoutParams(MATCH, MATCH))

        // Portada
        for (a in listOf(prevArt, nextArt)) { a.alpha = 0f; artHost.addView(a, FrameLayout.LayoutParams(MATCH, MATCH)) }
        artHost.addView(art, FrameLayout.LayoutParams(MATCH, MATCH))
        back.visibility = View.GONE
        back.outlineProvider = ViewOutlineProvider.BACKGROUND; back.clipToOutline = true
        backStack.setPadding(22.dp, 16.dp, 22.dp, 16.dp)
        back.addView(backStack, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER_VERTICAL))
        artHost.addView(back, FrameLayout.LayoutParams(MATCH, MATCH))
        setupGestures()

        column = act.vstack()
        column.add(artHost, MATCH, 0)
        val info = act.vstack(4.dp); info.add(source); info.add(titleL); info.add(artistL)
        column.add(info, top = 26.dp)
        seek.max = 1000
        seek.progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
        seek.setPadding(0, 0, 0, 0)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) showTimes(p / 1000.0 * PlayerEngine.duration) }
            override fun onStartTrackingTouch(s: SeekBar) { scrubbing = true }
            override fun onStopTrackingTouch(s: SeekBar) { PlayerEngine.seek(s.progress / 1000.0 * PlayerEngine.duration); scrubbing = false }
        })
        column.add(seek, MATCH, 28.dp, top = 14.dp)
        val times = act.hstack(); times.add(elapsed, 0, WRAP, 1f); times.add(remaining, 0, WRAP, 1f)
        column.add(times, top = 4.dp)
        val controls = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        val rep = FrameLayout(act); rep.addView(repeatB); rep.addView(repeatOne, FrameLayout.LayoutParams(44.dp, 44.dp))
        for ((i, v) in listOf(shuffleB, prevB, playB, nextB, rep).withIndex()) {
            if (i > 0) controls.addView(Space(act), LinearLayout.LayoutParams(0, 1, 1f))
            controls.addView(v)
        }
        column.add(controls, top = 18.dp)
        val tools = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        for ((i, v) in listOf(lyricsB, queueB, castB, audioB, moreB).withIndex()) {
            if (i > 0) tools.addView(Space(act), LinearLayout.LayoutParams(0, 1, 1f))
            tools.addView(v)
        }
        column.add(tools, top = 14.dp)
        root.addView(column, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
        lyrics.visibility = View.GONE
        root.addView(lyrics, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(closeB, FrameLayout.LayoutParams(44.dp, 44.dp))

        act.onInsets { layout(root) }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) root.post { layout(root) } }

        closeB.onTap { close() }
        playB.onTap { PlayerEngine.togglePlay() }
        prevB.onTap { PlayerEngine.previous() }
        nextB.onTap { PlayerEngine.next() }
        shuffleB.onTap { PlayerEngine.toggleShuffle() }
        repeatB.onTap { PlayerEngine.cycleRepeat() }
        lyricsB.onTap { toggleLyrics() }
        queueB.onTap { act.present(QueueScreen(act)) }
        castB.onTap { openOutputPicker() }
        audioB.onTap { act.present(ScreenOverlay(act, AudioScreen(act))) }
        moreB.onTap { showMore() }

        root.listen(Events.PLAYER) { refresh() }
        root.listen(Events.SETTINGS) { refresh() }
        root.listen(Events.TICK) { progress() }
        refresh()
        return root
    }

    /** Columna centrada de hasta 460 dp; la portada se ajusta al espacio que quede. */
    private fun layout(root: View) {
        val w = root.width; val h = root.height
        if (w == 0) return
        (closeB.layoutParams as FrameLayout.LayoutParams).apply { topMargin = act.insetTop + 4.dp; leftMargin = act.insetLeft + 12.dp }
        val colW = min(w - act.insetLeft - act.insetRight - 56.dp, 460.dp)
        (column.layoutParams as FrameLayout.LayoutParams).apply { width = colW; topMargin = act.insetTop + 32.dp; bottomMargin = act.insetBottom }
        // Lo que ocupa todo menos la portada:
        column.getChildAt(0).layoutParams.height = 0
        column.measure(View.MeasureSpec.makeMeasureSpec(colW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val rest = column.measuredHeight
        val avail = h - act.insetTop - act.insetBottom - 48.dp - 24.dp - rest
        artHost.layoutParams.height = min(colW, maxOf(avail, 120.dp))
        artHost.layoutParams.width = artHost.layoutParams.height
        (artHost.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL
        (lyrics.layoutParams as FrameLayout.LayoutParams).apply { topMargin = act.insetTop + 52.dp; bottomMargin = act.insetBottom + rest - 26.dp; leftMargin = (w - colW) / 2 - 8.dp; rightMargin = leftMargin }
        column.requestLayout(); lyrics.requestLayout(); closeB.requestLayout()
    }

    // MARK: Carrusel y vuelta

    private fun neighbors(): Pair<Int?, Int?> {
        val p = PlayerEngine; val n = p.queue.size
        if (n <= 1) return null to null
        val prev = if (p.index > 0) p.index - 1 else if (p.repeatMode == PlayerEngine.Repeat.ALL) n - 1 else null
        val next = if (p.index + 1 < n) p.index + 1 else if (p.repeatMode == PlayerEngine.Repeat.ALL) 0 else null
        return prev to next
    }

    private fun loadNeighbors() {
        val (pv, nx) = neighbors(); val q = PlayerEngine.queue
        if (pv != null) prevArt.load(q[pv], 900, q[pv].album) else prevArt.setImageDrawable(null)
        if (nx != null) nextArt.load(q[nx], 900, q[nx].album) else nextArt.setImageDrawable(null)
    }

    private fun setSlide(dx: Float) {
        val w = maxOf(artHost.width, 1).toFloat(); val gap = 24.dp
        val k = min(abs(dx) / w, 1f)
        art.translationX = dx; art.scaleX = 1 - 0.12f * k; art.scaleY = art.scaleX
        back.translationX = dx; back.scaleX = art.scaleX; back.scaleY = art.scaleX
        prevArt.translationX = dx - w - gap; nextArt.translationX = dx + w + gap
        val ps = 0.88f + 0.12f * (if (dx > 0) k else 0f); prevArt.scaleX = ps; prevArt.scaleY = ps
        val ns = 0.88f + 0.12f * (if (dx < 0) k else 0f); nextArt.scaleX = ns; nextArt.scaleY = ns
        prevArt.alpha = if (dx > 0) 0.4f + 0.6f * k else 0f
        nextArt.alpha = if (dx < 0) 0.4f + 0.6f * k else 0f
    }

    private fun setupGestures() {
        var downX = 0f; var downY = 0f; var dragging = false; var decided = false
        var vt: VelocityTracker? = null
        artHost.setOnTouchListener { v, e ->
            val w = maxOf(v.width, 1).toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = false; decided = false; vt = VelocityTracker.obtain(); vt?.addMovement(e) }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    val dx0 = e.rawX - downX; val dy0 = e.rawY - downY
                    if (!decided && (abs(dx0) > 10.dp || abs(dy0) > 10.dp)) {
                        decided = true
                        // Solo arrastra si el gesto es más horizontal que vertical.
                        dragging = abs(dx0) > abs(dy0)
                        if (dragging) { v.parent.requestDisallowInterceptTouchEvent(true); if (flipped) flip(false); loadNeighbors() }
                    }
                    if (dragging) setSlide(resist(dx0))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val vel = (vt?.xVelocity ?: 0f) / resources().displayMetrics.density
                    vt?.recycle(); vt = null
                    if (!decided && e.actionMasked == MotionEvent.ACTION_UP) { flip(true); return@setOnTouchListener true }
                    if (dragging) {
                        val dx = resist(e.rawX - downX)
                        val (pv, nx) = neighbors()
                        val goNext = nx != null && (dx < -w * 0.28f || (vel < -600 && dx < 0))
                        val goPrev = pv != null && (dx > w * 0.28f || (vel > 600 && dx > 0))
                        val target = if (goNext) nx else if (goPrev) pv else null
                        if (target == null) animateSlide(dx, 0f, 350) { prevArt.alpha = 0f; nextArt.alpha = 0f }
                        else {
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            val incoming = if (goNext) nextArt else prevArt
                            animateSlide(dx, if (goNext) -(w + 24.dp) else w + 24.dp, 280) {
                                art.setImageDrawable(incoming.drawable)
                                setSlide(0f); prevArt.alpha = 0f; nextArt.alpha = 0f
                                shownId = PlayerEngine.queue[target].id
                                PlayerEngine.jump(target)
                                loadNeighbors()
                            }
                        }
                    }
                }
            }
            true
        }
    }

    private fun resources() = act.resources

    private fun resist(dx: Float): Float {
        val (pv, nx) = neighbors()
        return if ((dx > 0 && pv == null) || (dx < 0 && nx == null)) dx * 0.3f else dx
    }

    private fun animateSlide(from: Float, to: Float, ms: Long, end: () -> Unit) {
        ValueAnimator.ofFloat(from, to).apply {
            duration = ms; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { setSlide(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { end() } })
            start()
        }
    }

    private fun flip(animated: Boolean) {
        flipped = !flipped
        if (flipped) PlayerEngine.current?.let { fillBack(it) }
        val from: View = if (flipped) art else back
        val to: View = if (flipped) back else art
        if (!animated) { from.visibility = View.GONE; to.visibility = View.VISIBLE; return }
        val dir = if (flipped) -1f else 1f
        artHost.cameraDistance = 8000 * act.resources.displayMetrics.density
        from.cameraDistance = artHost.cameraDistance; to.cameraDistance = artHost.cameraDistance
        from.animate().rotationY(90f * dir).setDuration(250).setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
            from.visibility = View.GONE; from.rotationY = 0f
            to.rotationY = -90f * dir; to.visibility = View.VISIBLE
            to.animate().rotationY(0f).setDuration(250).setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }

    private fun fillBack(t: Track) {
        val th = Theme.current
        backStack.removeAllViews()
        fun add(text: String, size: Float, bold: Boolean, color: Int, lines: Int = 1, top: Int = 6.dp) =
            backStack.add(act.label(size, bold, lines).apply { this.text = text; setTextColor(color) }, top = if (backStack.childCount == 0) 0 else top)
        fun row(k: String, v: String) {
            val r = act.hstack(12.dp)
            r.add(act.label(13f).apply { text = k; setTextColor(th.fg3) }, WRAP, WRAP)
            r.add(act.semibold(13f).apply { text = v; setTextColor(th.fg); gravity = Gravity.END }, 0, WRAP, 1f)
            backStack.add(r, top = 6.dp)
        }
        add("CANCIÓN", 11f, true, th.accentText)
        add(t.title, 20f, true, th.fg, 2)
        add(t.artist, 15f, false, th.fg2)
        backStack.add(View(act).apply { setBackgroundColor(withAlpha(th.fg3, 0.3f)) }, MATCH, 1.dp, top = 10.dp, bottom = 4.dp)
        row("Álbum", t.album)
        if (t.albumArtist.isNotEmpty() && t.albumArtist != t.artist) row("Artista del álbum", t.albumArtist)
        if (t.year > 0) row("Año", "${t.year}")
        if (t.genre.isNotEmpty()) row("Género", t.genre)
        if (t.trackNumber > 0) row("Pista", if (t.discNumber > 1) "${t.trackNumber} · disco ${t.discNumber}" else "${t.trackNumber}")
        row("Duración", formatTime(t.duration))
        val origin = if (t.isCloud) "Nube" else "Archivo"
        row("Formato", if (t.format.isEmpty()) origin else "${t.format} · $origin")
        val plays = PlayStats.plays(t.id)
        row("Reproducciones", if (plays == 0) "Primera vez" else "$plays")
        PlayStats.lastPlayed(t.id)?.let { row("Última vez", DateFormat.getDateInstance(DateFormat.MEDIUM, Locale("es", "MX")).format(Date(it))) }
        add("Toca para voltear", 11f, false, th.fg3, top = 14.dp).let { (it as TextView).gravity = Gravity.CENTER }
    }

    // MARK: Letra, salida de audio, más opciones

    private fun toggleLyrics() {
        showingLyrics = !showingLyrics
        if (showingLyrics) lyrics.show(PlayerEngine.current)
        lyrics.visibility = View.VISIBLE
        val a = if (showingLyrics) 0f else 1f
        lyrics.animate().alpha(if (showingLyrics) 1f else 0f).setDuration(250).withEndAction { lyrics.visibility = if (showingLyrics) View.VISIBLE else View.GONE }.start()
        for (v in listOf(artHost, titleL, artistL, source)) v.animate().alpha(a).setDuration(250).start()
        refresh()
    }

    private fun openOutputPicker() = openOutputPicker(act)

    private fun showMore() {
        val t = PlayerEngine.current ?: return
        val album = LibraryStore.albums.firstOrNull { a -> a.tracks.any { it.id == t.id } }
        val albumTracks = album?.tracks ?: listOf(t)
        act.actionSheet("${t.title}\n${t.artist} — ${t.album}", listOf(
            "Datos y carátula del álbum" to { album?.let { act.present(ScreenOverlay(act, AlbumMetadataScreen(act, it.tracks))) } ?: Unit },
            "Agregar a una lista…" to { PlaylistPicker.present(act, listOf(t)) },
            "Tocar el álbum completo" to { val i = albumTracks.indexOfFirst { it.id == t.id }; if (i >= 0) PlayerEngine.play(albumTracks, i) },
            "Buscar la letra otra vez" to { LyricsStore.remove(t); if (!showingLyrics) toggleLyrics() else lyrics.show(t) },
            "Temporizador para dormir" to { act.present(ScreenOverlay(act, AudioScreen(act))) }
        ))
    }

    private fun refresh() {
        val p = PlayerEngine; val th = Theme.current
        val t = p.current
        if (t == null) { titleL.text = "Nada en reproducción"; artistL.text = null; return }
        titleL.text = t.title
        artistL.text = "${t.artist} — ${t.album}"
        source.text = t.originLabel() + if (t.format.isNotEmpty() && !t.isRemote) " · ${t.format}" else ""
        if (shownId != t.id || art.drawable == null) { art.load(t, 900, t.album) }
        if (shownId != t.id) { shownId = t.id; loadNeighbors() }
        if (flipped) fillBack(t)
        back.background = roundRect(if (th.dark) hex(0x17171B) else hex(0xF2F2F4), 14f.dp)
        titleL.setTextColor(th.fg); artistL.setTextColor(th.fg2); source.setTextColor(th.accentText)
        elapsed.setTextColor(th.fg2); remaining.setTextColor(th.fg2)
        seek.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(th.track)
        seek.thumbTintList = android.content.res.ColorStateList.valueOf(th.fg)
        for (b in listOf(playB, prevB, nextB, closeB)) b.tint = th.fg
        playB.iconDrawable = if (p.isPlaying) Icons.pause() else Icons.play()
        shuffleB.tint = if (p.shuffle) th.accentText else th.fg3
        repeatB.tint = if (p.repeatMode == PlayerEngine.Repeat.OFF) th.fg3 else th.accentText
        repeatOne.visibility = if (p.repeatMode == PlayerEngine.Repeat.ONE) View.VISIBLE else View.GONE
        repeatOne.setTextColor(th.accentText); repeatOne.translationY = 0.5f.dp
        for (b in listOf(queueB, castB, audioB, moreB)) b.tint = th.fg2
        lyricsB.tint = if (showingLyrics) th.accentText else th.fg2
        if (showingLyrics) lyrics.show(t)
        lyrics.applyTheme()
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

    override fun back(): Boolean { if (showingLyrics) { toggleLyrics(); return true }; return false }
}

/** Selector de salida del sistema (Bluetooth, bocinas, Chromecast) cuando existe; si no, ajustes de Bluetooth. */
fun openOutputPicker(act: MainActivity) {
        // Selector de salida del sistema (Bluetooth, bocinas, Chromecast) cuando existe; si no, ajustes de Bluetooth.
        val tries = listOf(
            Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").setPackage("com.android.systemui").putExtra("package_name", act.packageName),
            Intent("android.settings.panel.action.MEDIA_OUTPUT"),
            Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
        )
        for (i in tries) {
            try {
                if (i.action == "com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG") { if (Build.VERSION.SDK_INT >= 30) { act.sendBroadcast(i); return } else continue }
                act.startActivity(i); return
            } catch (_: Exception) {}
        }
    }

/** Envuelve una pantalla normal para mostrarla encima de todo, con su propia pila. */
class ScreenOverlay(act: MainActivity, private val first: Screen) : Overlay(act) {
    private lateinit var stack: NavStack
    override fun build(): View {
        val root = FrameLayout(act)
        root.isClickable = true
        root.addView(STGBackgroundView(act), FrameLayout.LayoutParams(MATCH, MATCH))
        first.overlay = this
        stack = NavStack(act, first)
        root.addView(stack.host, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }
    override fun back(): Boolean = stack.pop()
}

/** La cola: lo que suena y lo que sigue. Tocar salta; deslizar quita; mantener presionado y arrastrar mueve. */
class QueueScreen(act: MainActivity) : Overlay(act) {
    private lateinit var listV: RecyclerView
    private val titleV = act.label(32f, true).apply { text = "A continuación" }
    private val closeV = act.semibold(16f).apply { text = "Listo"; setPadding(8.dp, 8.dp, 8.dp, 8.dp) }
    private val sub = act.label(13f)

    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = PlayerEngine.queue.size
        override fun onCreateViewHolder(p: ViewGroup, vt: Int) = object : RecyclerView.ViewHolder(TrackRowView(act)) {}
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            val q = PlayerEngine.queue
            val t = q[i]
            val sub = if (i == PlayerEngine.index) "Sonando ahora" else if (i < PlayerEngine.index) "Ya sonó · ${t.artist}" else t.artist
            (h.itemView as TrackRowView).bind(Row.Song(t, q, i, subtitle = sub), { PlayerEngine.jump(h.bindingAdapterPosition) }, { trackMenu(act, listOf(t)) })
            h.itemView.alpha = if (i < PlayerEngine.index) 0.5f else 1f
        }
    }

    override fun build(): View {
        val root = FrameLayout(act); root.isClickable = true
        root.addView(STGBackgroundView(act), FrameLayout.LayoutParams(MATCH, MATCH))
        listV = RecyclerView(act).apply { layoutManager = LinearLayoutManager(act); clipToPadding = false; this.adapter = this@QueueScreen.adapter }
        val head = act.vstack(4.dp).apply { setPadding(20.dp, 0, 20.dp, 8.dp) }
        val top = act.hstack(); top.add(titleV, 0, WRAP, 1f); top.add(closeV, WRAP, WRAP)
        head.add(top); head.add(sub)
        val col = act.vstack(); col.add(head); col.add(listV, MATCH, 0, 1f)
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        act.onInsets { col.setPadding(act.insetLeft, act.insetTop + 12.dp, act.insetRight, 0); listV.setPadding(0, 0, 0, act.insetBottom + 16.dp) }
        closeV.setOnClickListener { close() }
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.LEFT) {
            override fun getSwipeDirs(rv: RecyclerView, vh: RecyclerView.ViewHolder) = if (vh.bindingAdapterPosition == PlayerEngine.index) 0 else super.getSwipeDirs(rv, vh)
            override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
                PlayerEngine.move(a.bindingAdapterPosition, b.bindingAdapterPosition)
                adapter.notifyItemMoved(a.bindingAdapterPosition, b.bindingAdapterPosition); return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) { PlayerEngine.remove(vh.bindingAdapterPosition) }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) { super.clearView(rv, vh); adapter.notifyDataSetChanged() }
        }).attachToRecyclerView(listV)
        root.listen(Events.PLAYER) { refresh() }
        root.listen(Events.SETTINGS) { refresh() }
        refresh()
        listV.post { (listV.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(PlayerEngine.index, 0) }
        return root
    }

    private fun refresh() {
        val th = Theme.current
        titleV.setTextColor(th.fg); closeV.setTextColor(th.accentText); sub.setTextColor(th.fg2)
        val rest = PlayerEngine.queue.size - PlayerEngine.index - 1
        sub.text = "${PlayerEngine.queue.size} canciones · ${maxOf(rest, 0)} por sonar" + if (PlayerEngine.shuffle) " · aleatorio" else ""
        adapter.notifyDataSetChanged()
    }
}
