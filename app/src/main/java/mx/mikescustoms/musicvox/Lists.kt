package mx.mikescustoms.musicvox

import android.content.Context
import android.graphics.Rect
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Filas de las listas. Las carátulas de álbum ocupan una columna; lo demás, todo el ancho. */
sealed class Row {
    class Custom(val view: View) : Row()
    class Song(val track: Track, val list: List<Track>, val index: Int, val numbered: Boolean = false, val subtitle: String? = null) : Row()
    class AlbumTile(val album: Album, val subtitle: String? = null) : Row()
    class Item(val title: String, val subtitle: String?, val track: Track? = null, val icon: IconDrawable? = null,
               val image: (() -> android.graphics.Bitmap?)? = null, val chevron: Boolean = true, val onLong: (() -> Unit)? = null, val onTap: () -> Unit) : Row()
    class Section(val title: String) : Row()
}

class RowAdapter(val act: MainActivity) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var recycler: RecyclerView? = null
    override fun onAttachedToRecyclerView(rv: RecyclerView) { recycler = rv }
    override fun onDetachedFromRecyclerView(rv: RecyclerView) { recycler = null }
    var rows: List<Row> = emptyList()
        set(v) {
            field = v
            val rv = recycler
            // Cambiar los datos mientras la lista se está dibujando cierra la app: se deja para justo después.
            if (rv != null && rv.isComputingLayout) rv.post { notifyDataSetChanged() } else notifyDataSetChanged()
        }
    var onSong: ((Row.Song) -> Unit)? = null
    var onSongLong: ((Row.Song) -> Unit)? = null
    var onAlbum: ((Album) -> Unit)? = null
    var columns = 2

    private val customTypes = java.util.IdentityHashMap<View, Int>()
    private val customViews = HashMap<Int, View>()

    override fun getItemViewType(position: Int) = when (val r = rows[position]) {
        is Row.Custom -> customTypes.getOrPut(r.view) { (1000 + customTypes.size).also { customViews[it] = r.view } }
        is Row.Song -> 1; is Row.AlbumTile -> 2; is Row.Item -> 3; is Row.Section -> 4
    }
    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val v: View = when (viewType) {
            1 -> TrackRowView(act); 2 -> AlbumTileView(act); 3 -> ItemRowView(act)
            4 -> act.semibold(13f).apply { setPadding(20.dp, 22.dp, 20.dp, 8.dp) }
            else -> customViews.getValue(viewType).also { (it.parent as? ViewGroup)?.removeView(it) }
        }
        if (v.layoutParams == null) v.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        return object : RecyclerView.ViewHolder(v) {}
    }

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        when (val r = rows[position]) {
            is Row.Song -> (h.itemView as TrackRowView).bind(r, { onSong?.invoke(r) ?: PlayerEngine.play(r.list, r.index) }, { onSongLong?.invoke(r) ?: trackMenu(act, listOf(r.track)) })
            is Row.AlbumTile -> (h.itemView as AlbumTileView).bind(r.album, r.subtitle) { onAlbum?.invoke(r.album) }
            is Row.Item -> (h.itemView as ItemRowView).bind(r)
            is Row.Section -> (h.itemView as TextView).apply { text = r.title.uppercase(); setTextColor(Theme.current.fg2) }
            is Row.Custom -> {}
        }
    }

    fun layoutManager(): GridLayoutManager = GridLayoutManager(act, columns).apply {
        spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (rows.getOrNull(position) is Row.AlbumTile) 1 else spanCount
        }
    }
}

class TrackRowView(ctx: Context) : LinearLayout(ctx) {
    private val art = ArtworkView(ctx, 6f.dp)
    private val num = ctx.semibold(14f).apply { gravity = Gravity.CENTER }
    private val title = ctx.semibold(15f)
    private val sub = ctx.label(12f)
    private val dur = ctx.label(12f)
    private val playing = View(ctx)
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(20.dp, 0, 20.dp, 0)
        minimumHeight = 58.dp
        add(art, 44.dp, 44.dp); add(num, 30.dp, WRAP)
        val texts = ctx.vstack(2.dp); texts.add(title); texts.add(sub)
        add(texts, 0, WRAP, 1f, start = 12.dp)
        add(dur, WRAP, WRAP, start = 10.dp)
        layoutParams = RecyclerView.LayoutParams(MATCH, 58.dp)
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)); foreground = ta.getDrawable(0); ta.recycle()
    }
    fun bind(r: Row.Song, tap: () -> Unit, long: () -> Unit) {
        val t = Theme.current; val tr = r.track
        val isCurrent = PlayerEngine.current?.id == tr.id
        title.text = tr.title
        title.setTextColor(if (isCurrent) t.accentText else t.fg)
        sub.text = r.subtitle ?: "${tr.artist} · ${tr.album}"; sub.setTextColor(t.fg2)
        val d = formatTime(tr.duration)
        dur.text = if (tr.isCloud) (if (tr.isRemote) "☁\uFE0E " else if (CloudStore.isPinned(tr.id)) "⬇\uFE0E " else "") + d else d
        dur.setTextColor(t.fg3)
        if (r.numbered) { art.visibility = GONE; num.visibility = VISIBLE; num.text = if (tr.trackNumber > 0) "${tr.trackNumber}" else "•"; num.setTextColor(if (isCurrent) t.accentText else t.fg3) }
        else { art.visibility = VISIBLE; num.visibility = GONE; art.load(tr, 120, tr.album) }
        setOnClickListener { tap() }
        setOnLongClickListener { long(); true }
    }
}

class AlbumTileView(ctx: Context) : LinearLayout(ctx) {
    private val art = ArtworkView(ctx, 10f.dp)
    private val title = ctx.semibold(14f)
    private val sub = ctx.label(12f)
    init {
        orientation = VERTICAL
        setPadding(10.dp, 6.dp, 10.dp, 12.dp)
        addView(art, LayoutParams(MATCH, 0))
        add(title, top = 8.dp); add(sub, top = 2.dp)
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
    }
    override fun onMeasure(w: Int, h: Int) {
        val inner = MeasureSpec.getSize(w) - paddingLeft - paddingRight
        art.layoutParams.height = inner
        super.onMeasure(w, h)
    }
    fun bind(a: Album, subtitle: String?, tap: () -> Unit) {
        val t = Theme.current
        title.text = a.title; title.setTextColor(t.fg)
        sub.text = subtitle ?: a.artist; sub.setTextColor(t.fg2)
        art.load(a.first, 400, a.title)
        setOnClickListener { tap() }
    }
}

class ItemRowView(ctx: Context) : LinearLayout(ctx) {
    private val art = ArtworkView(ctx, 6f.dp)
    private val icon = android.widget.ImageView(ctx)
    private val title = ctx.semibold(15f)
    private val sub = ctx.label(12f)
    private val chevron = ctx.label(22f).apply { text = "›" }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(20.dp, 0, 20.dp, 0)
        add(art, 44.dp, 44.dp); add(icon, 28.dp, 28.dp, start = 8.dp, end = 8.dp)
        val texts = ctx.vstack(2.dp); texts.add(title); texts.add(sub)
        add(texts, 0, WRAP, 1f, start = 12.dp)
        add(chevron, WRAP, WRAP, start = 8.dp)
        layoutParams = RecyclerView.LayoutParams(MATCH, 58.dp)
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)); foreground = ta.getDrawable(0); ta.recycle()
    }
    fun bind(r: Row.Item) {
        val t = Theme.current
        title.text = r.title; title.setTextColor(t.fg)
        sub.text = r.subtitle; sub.visibility = if (r.subtitle.isNullOrEmpty()) GONE else VISIBLE; sub.setTextColor(t.fg2)
        chevron.visibility = if (r.chevron) VISIBLE else GONE; chevron.setTextColor(t.fg3)
        when {
            r.image != null -> { art.visibility = VISIBLE; icon.visibility = GONE; art.setImageDrawable(PlaceholderDrawable(r.title)); r.image.invoke()?.let { art.setImageBitmap(it) } }
            r.track != null -> { art.visibility = VISIBLE; icon.visibility = GONE; art.load(r.track, 120, r.title) }
            r.icon != null -> { art.visibility = GONE; icon.visibility = VISIBLE; r.icon.color = t.accentText; icon.setImageDrawable(r.icon) }
            else -> { art.visibility = GONE; icon.visibility = GONE }
        }
        setOnClickListener { r.onTap() }
        setOnLongClickListener { r.onLong?.invoke(); r.onLong != null }
    }
}

/** Pantalla con encabezado (título grande, botón atrás) y una lista debajo. Ocupa toda la pantalla. */
abstract class ListScreen(act: MainActivity) : Screen(act) {
    val adapter = RowAdapter(act)
    lateinit var list: RecyclerView
    val built get() = ::list.isInitialized
    lateinit var header: LinearLayout
    lateinit var titleView: TextView
    private lateinit var backButton: IconButton
    val trailing: LinearLayout by lazy { act.hstack(14.dp) }
    abstract val title: String
    open val showsBack get() = nav.screens.firstOrNull() !== this || overlay != null

    override fun build(): View {
        list = RecyclerView(act)
        list.clipToPadding = false
        list.adapter = adapter
        list.layoutManager = adapter.layoutManager()
        // Cuadrícula de álbumes a la medida: 2 columnas en teléfono, más en pantallas anchas (portadas de ~170 dp).
        list.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or_, _ ->
            if (r - l != or_ - ol) {
                val cols = ((r - l - v.paddingLeft - v.paddingRight) / 170.dp).coerceIn(2, 6)
                val lm = list.layoutManager as GridLayoutManager
                if (lm.spanCount != cols) v.post { lm.spanCount = cols; adapter.columns = cols }
            }
        }
        list.itemAnimator = null
        header = act.vstack(8.dp)
        backButton = IconButton(act, Icons.chevronLeft(), 40, 24).apply { onTap { pop() } }
        titleView = act.label(32f, true)
        val top = act.hstack()
        top.add(titleView, 0, WRAP, 1f)
        top.add(trailing, WRAP, WRAP)
        header.add(backButton, 40.dp, 40.dp)
        header.add(top)
        header.setPadding(20.dp, 0, 20.dp, 8.dp)
        buildHeader(header)
        adapter.rows = listOf(Row.Custom(header)) + rows()
        list.listen(Events.SETTINGS) { applyTheme(); adapter.notifyDataSetChanged() }
        list.listen(Events.PLAYER) { if (adapter.itemCount > 1) adapter.notifyItemRangeChanged(1, adapter.itemCount - 1) }
        act.onInsets { list.setPadding(padLeft, padTop, padRight, padBottom + 16.dp) }
        applyTheme()
        return list
    }

    override fun onShow() {
        if (::backButton.isInitialized) backButton.visibility = if (showsBack) View.VISIBLE else View.GONE
        if (::titleView.isInitialized) titleView.text = title
    }

    open fun buildHeader(h: LinearLayout) {}
    abstract fun rows(): List<Row>
    fun reload() { adapter.rows = listOf(Row.Custom(header)) + rows() }
    open fun applyTheme() {
        val t = Theme.current
        titleView.setTextColor(t.fg); titleView.text = title; backButton.tint = t.accentText
    }
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

/** Opciones de una canción o grupo: siguiente, a la cola, agregar a lista. */
fun trackMenu(act: MainActivity, tracks: List<Track>, extra: List<Pair<String, () -> Unit>> = emptyList()) {
    val single = tracks.singleOrNull()
    val opts = mutableListOf<Pair<String, () -> Unit>>(
        "Reproducir a continuación" to { PlayerEngine.playNext(tracks); act.toast("Suena a continuación") },
        "Agregar a la cola" to { PlayerEngine.enqueue(tracks); act.toast("Agregada a la cola") },
        "Agregar a una lista…" to { PlaylistPicker.present(act, tracks) }
    )
    if (single != null) {
        LibraryStore.albums.firstOrNull { it.key == single.albumKey }?.let { a -> opts.add("Ir al álbum" to { act.pushOnCurrent(AlbumScreen(act, a)) }) }
    }
    opts.addAll(extra)
    act.actionSheet(single?.title, opts)
}

fun MainActivity.pushOnCurrent(s: Screen) = currentStack().push(s)

/** Campo de búsqueda con estilo de cristal. */
class SearchField(ctx: Context, hint: String, val onChange: (String) -> Unit) : FrameLayout(ctx) {
    val edit = EditText(ctx)
    init {
        val t = Theme.current
        val ic = android.widget.ImageView(ctx).apply { setImageDrawable(Icons.search().also { it.color = t.fg2 }) }
        addView(ic, LayoutParams(20.dp, 20.dp, Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = 12.dp })
        edit.hint = hint
        edit.background = null
        edit.setSingleLine()
        edit.textSize = 15f
        edit.setPadding(40.dp, 0, 12.dp, 0)
        addView(edit, LayoutParams(MATCH, 40.dp))
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
        })
        listen(Events.SETTINGS) { style() }
        style()
    }
    private fun style() {
        val t = Theme.current
        background = roundRect(t.glass2, 12f.dp)
        edit.setTextColor(t.fg); edit.setHintTextColor(t.fg3)
    }
}

/** Fila de pestañas tipo «segmented control». */
class Segments(ctx: Context, val titles: List<String>, var selected: Int, val onChange: (Int) -> Unit) : LinearLayout(ctx) {
    private val views = titles.mapIndexed { i, s -> ctx.semibold(13f).apply { text = s; gravity = Gravity.CENTER; setOnClickListener { select(i) } } }
    init {
        orientation = HORIZONTAL
        setPadding(2.dp, 2.dp, 2.dp, 2.dp)
        views.forEach { addView(it, LayoutParams(0, 32.dp, 1f)) }
        listen(Events.SETTINGS) { refresh() }
        refresh()
    }
    fun select(i: Int) { selected = i; refresh(); onChange(i) }
    private fun refresh() {
        val t = Theme.current
        background = roundRect(t.glass2, 9f.dp)
        views.forEachIndexed { i, v ->
            v.background = if (i == selected) roundRect(if (t.dark) white(0.22f) else hex(0xFFFFFF), 7f.dp) else null
            v.setTextColor(if (i == selected) t.fg else t.fg2)
        }
    }
}

class GridSpacing : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {}
}
