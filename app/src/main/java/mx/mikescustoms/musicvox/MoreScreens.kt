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

/** Datos del álbum: corregir título, artista, año, género y carátula. Solo en MusicVox, no en tus archivos. */
class AlbumMetadataScreen(act: MainActivity, private val album: Album) : FormScreen(act) {
    override val title = "Datos del álbum"
    private val art = ArtworkView(act, 14f.dp)
    private val fields = mutableListOf<EditText>()

    override fun fill() {
        val rep = album.first
        col.add(note("Todo se guarda al momento y solo en MusicVox, no dentro de tus archivos. Puedes restaurar cuando quieras."))
        col.addView(art, LinearLayout.LayoutParams(200.dp, 200.dp).apply { gravity = Gravity.CENTER_HORIZONTAL })
        art.load(rep, 900, album.title)
        val cr = act.hstack(8.dp)
        cr.add(PillButton(act, "Elegir foto…").apply { setOnClickListener { act.pickImage { b -> if (b != null) { MetadataStore.setCover(b, album.tracks); art.load(rep, 900, album.title); act.toast("Carátula guardada") } } } }, 0, 36.dp, 1f)
        val rm = PillButton(act, "Quitar la mía").apply { setOnClickListener { MetadataStore.removeCover(album.tracks); art.load(rep, 900, album.title); visibility = View.GONE } }
        rm.visibility = if (MetadataStore.hasCover(album.tracks)) View.VISIBLE else View.GONE
        cr.add(rm, 0, 36.dp, 1f)
        col.add(cr)
        col.add(section("Datos"))
        val titleF = field("Álbum", rep.album, InputType.TYPE_CLASS_TEXT)
        val artistF = field("Artista del álbum", rep.albumArtist, InputType.TYPE_CLASS_TEXT)
        val yearF = field("Año", if (rep.year > 0) "${rep.year}" else "", InputType.TYPE_CLASS_NUMBER)
        val genreF = field("Género", rep.genre, InputType.TYPE_CLASS_TEXT)
        col.add(PillButton(act, "Guardar datos", 40).apply {
            isOn = true
            setOnClickListener {
                val t = titleF.text.toString().trim(); val a = artistF.text.toString().trim()
                val y = yearF.text.toString().toIntOrNull(); val g = genreF.text.toString().trim()
                MetadataStore.update(album.tracks) { o, tr ->
                    if (t.isNotEmpty() && t != tr.album) o.album = t
                    if (a.isNotEmpty() && a != tr.albumArtist) o.albumArtist = a
                    if (y != null && y != tr.year) o.year = y
                    if (g != tr.genre) o.genre = g
                }
                act.toast("Datos guardados")
            }
        }, MATCH, 40.dp)
        col.add(section("Restaurar"))
        col.add(PillButton(act, "Quitar todo lo que cambió MusicVox").apply {
            setOnClickListener { act.confirm("¿Restaurar el álbum?", "Vuelven los datos y la carátula originales de tus archivos.", "Restaurar") { MetadataStore.restore(album.tracks, act); pop() } }
        }, MATCH, 36.dp)
    }

    private fun field(label: String, value: String, type: Int): EditText {
        val l = act.label(12f).apply { text = label }
        val e = EditText(act).apply { setText(value); setSingleLine(); inputType = type; textSize = 16f; setPadding(14.dp, 0, 14.dp, 0) }
        themed { val th = Theme.current; l.setTextColor(th.fg2); e.setTextColor(th.fg); e.background = roundRect(th.glass2, 12f.dp) }
        col.add(l); col.add(e, MATCH, 44.dp)
        fields.add(e)
        return e
    }
}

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
        val info = act.vstack(4.dp); info.add(titleL); info.add(artistL)
        root.addView(info, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        back.visibility = View.GONE
        root.addView(back, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        root.addView(closeB, FrameLayout.LayoutParams(44.dp, 44.dp))
        closeB.onTap { close() }
        act.onInsets {
            (closeB.layoutParams as FrameLayout.LayoutParams).apply { topMargin = act.insetTop + 4.dp; leftMargin = act.insetLeft + 12.dp }
            (info.layoutParams as FrameLayout.LayoutParams).bottomMargin = act.insetBottom + 28.dp
            root.requestLayout()
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) root.post {
                val side = coverSide(); val pad = (root.width - side) / 2
                rv.setPadding(pad, 0, pad, 0)
                (back.layoutParams as FrameLayout.LayoutParams).apply { width = min(root.width - 48.dp, 420.dp); height = min(root.height - act.insetTop - act.insetBottom - 120.dp, 520.dp) }
                rv.adapter?.notifyDataSetChanged(); back.requestLayout()
                val cur = PlayerEngine.current?.albumKey
                val start = albums.indexOfFirst { it.key == cur }.coerceAtLeast(0)
                lm.scrollToPositionWithOffset(start, 0); rv.post { transform() }
            }
        }
        root.listen(Events.SETTINGS) { titleL.setTextColor(Theme.current.fg); artistL.setTextColor(Theme.current.fg2); closeB.tint = Theme.current.fg }
        titleL.setTextColor(Theme.current.fg); artistL.setTextColor(Theme.current.fg2); closeB.tint = Theme.current.fg
        return root
    }

    private fun coverSide(): Int { val r = act.rootLayout; return (min(r.width, r.height) * 0.55f).toInt().coerceAtMost(420.dp) }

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
        back.show(albums[i]) { unflip() }
        back.visibility = View.VISIBLE
        back.rotationY = -90f; back.cameraDistance = 8000 * act.resources.displayMetrics.density
        back.animate().rotationY(0f).setDuration(320).start()
        rv.animate().alpha(0.15f).setDuration(250).start()
    }

    private fun unflip() {
        flipped = null
        back.animate().rotationY(90f).setDuration(250).withEndAction { back.visibility = View.GONE; back.rotationY = 0f }.start()
        rv.animate().alpha(1f).setDuration(250).start()
    }

    override fun back(): Boolean { if (flipped != null) { unflip(); return true }; return false }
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
    fun show(a: Album, onBack: () -> Unit) {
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
            r.setOnClickListener { PlayerEngine.play(a.tracks, i); show(a, onBack) }
            list.add(r)
        }
    }
}
