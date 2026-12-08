package mx.mikescustoms.musicvox

import android.graphics.*
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

/** Portada de una lista: foto propia o mosaico 2×2 de los primeros 4 álbumes. */
object PlaylistCover {
    private val cache = HashMap<String, Bitmap>()
    fun forget() = cache.clear()

    fun load(p: ManualPlaylist, size: Int, cb: (Bitmap?) -> Unit) {
        val key = "${p.id}#$size#${p.trackIds.take(12).joinToString()}#${p.hasCover}"
        cache[key]?.let { cb(it); return }
        if (p.hasCover) {
            BitmapFactory.decodeFile(PlaylistStore.coverFile(p).path)?.let { cache[key] = it; cb(it); return }
        }
        val seen = HashSet<String>(); val picks = mutableListOf<Track>()
        for (t in p.tracks) { if (picks.size >= 4) break; if (seen.add(t.album.lowercase() + "|" + t.artist.lowercase())) picks.add(t) }
        if (picks.isEmpty()) { cb(null); return }
        val tile = if (picks.size >= 4) size / 2 else size
        val imgs = arrayOfNulls<Bitmap>(picks.size); var left = picks.size
        picks.forEachIndexed { i, t ->
            ArtworkCache.image(t, tile) { b ->
                imgs[i] = b; left--
                if (left == 0) {
                    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    val c = Canvas(out); val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                    val n = if (picks.size >= 4) 4 else 1
                    for (k in 0 until n) {
                        val r = if (n == 4) Rect((k % 2) * tile, (k / 2) * tile, (k % 2 + 1) * tile, (k / 2 + 1) * tile) else Rect(0, 0, size, size)
                        val b2 = imgs[k]
                        if (b2 != null) c.drawBitmap(b2, null, r, paint) else PlaceholderDrawable(picks[k].album).apply { bounds = r }.draw(c)
                    }
                    cache[key] = out; cb(out)
                }
            }
        }
    }
}

/** «Agregar a una lista…» desde cualquier menú. */
object PlaylistPicker {
    fun present(act: MainActivity, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val title = if (tracks.size == 1) "Agregar «${tracks[0].title}» a…" else "Agregar ${tracks.size} canciones a…"
        val opts = mutableListOf<Pair<String, () -> Unit>>("+ Lista nueva…" to {
            act.askText("Lista nueva", placeholder = "Nombre de la lista") { name -> val p = PlaylistStore.create(name, tracks); act.toast("Agregada a «${p.name}»") }
        })
        for (p in PlaylistStore.manual.take(12)) opts.add(p.name to {
            val before = p.trackIds.size; PlaylistStore.add(tracks, p)
            act.toast(if (p.trackIds.size == before) "Ya estaba en «${p.name}»" else "Agregada a «${p.name}»")
        })
        act.actionSheet(title, opts)
    }
}

// MARK: Pestaña Listas

class PlaylistsScreen(act: MainActivity) : ListScreen(act) {
    override val title = "Listas"
    override fun buildHeader(h: LinearLayout) {
        trailing.addView(act.semibold(16f).apply { text = "+ Nueva"; setOnClickListener { newList() } })
        h.listen(Events.PLAYLISTS) { reload() }
        h.listen(Events.LIBRARY) { reload() }
    }

    private fun newList() = act.actionSheet("Nueva lista", listOf(
        "Lista normal" to { act.askText("Lista nueva", placeholder = "Nombre de la lista") { push(ManualPlaylistScreen(act, PlaylistStore.create(it))) } },
        "Lista inteligente" to { push(SmartEditorScreen(act, null)) }
    ))

    override fun rows(): List<Row> {
        val out = mutableListOf<Row>()
        if (PlaylistStore.manual.isNotEmpty()) {
            out.add(Row.Section("Mis listas"))
            for (p in PlaylistStore.manual) {
                val n = p.tracks.size
                var img: Bitmap? = null
                PlaylistCover.load(p, 120) { b -> if (img == null && b != null) { img = b; list.post { adapter.notifyDataSetChanged() } } }
                out.add(Row.Item(p.name, "$n ${if (n == 1) "canción" else "canciones"}", image = { img },
                    onLong = { act.confirm("¿Borrar «${p.name}»?", "Las canciones siguen en tu biblioteca.", "Borrar") { PlaylistStore.delete(p) } }) { push(ManualPlaylistScreen(act, p)) })
            }
        }
        if (SmartStore.smart.isNotEmpty()) {
            out.add(Row.Section("Inteligentes"))
            for (p in SmartStore.smart) {
                val list = p.tracks(LibraryStore.tracks)
                out.add(Row.Item(p.name, "Inteligente · ${list.size} canciones", icon = smartIcon(),
                    onLong = { push(SmartEditorScreen(act, p)) }) { push(SmartListScreen(act, p)) })
            }
        }
        return out
    }

    override fun applyTheme() { super.applyTheme(); (trailing.getChildAt(0) as? TextView)?.setTextColor(Theme.current.accentText) }
}

fun smartIcon() = IconDrawable(false, 2f) { p ->
    p.moveTo(12f, 3f); p.lineTo(14f, 9f); p.lineTo(20f, 9.5f); p.lineTo(15.5f, 13.5f); p.lineTo(17f, 20f); p.lineTo(12f, 16.5f)
    p.lineTo(7f, 20f); p.lineTo(8.5f, 13.5f); p.lineTo(4f, 9.5f); p.lineTo(10f, 9f); p.close()
}

class SmartListScreen(act: MainActivity, private val p: SmartPlaylist) : TrackListScreen(act, p.name, "Lista inteligente", p.tracks(LibraryStore.tracks)) {
    override fun buildHeader(h: LinearLayout) {
        super.buildHeader(h)
        trailing.addView(act.semibold(15f).apply { text = "Editar"; setTextColor(Theme.current.accentText); setOnClickListener { push(SmartEditorScreen(act, p)) } })
        h.listen(Events.PLAYLISTS) { tracks = p.tracks(LibraryStore.tracks); titleView.text = p.name; reload() }
    }
    override val title get() = p.name
}

// MARK: Lista normal (como Spotify)

class ManualPlaylistScreen(act: MainActivity, private val p: ManualPlaylist) : ListScreen(act) {
    override val title = ""
    private val cover = ImageView(act)
    private val name = act.label(22f, true, 2).apply { gravity = Gravity.CENTER }
    private val info = act.label(12f).apply { gravity = Gravity.CENTER }
    private val emptyL = act.label(13f, false, 4).apply { gravity = Gravity.CENTER; text = "Lista vacía. Toca «+ Agregar» para elegir canciones, o mantén presionada una canción en tu biblioteca y elige «Agregar a una lista…»." }
    private var reordering = false
    private val doneB = act.semibold(15f).apply { text = "Listo"; visibility = View.GONE; setOnClickListener { setReordering(false) } }
    private var touch: ItemTouchHelper? = null

    override fun buildHeader(h: LinearLayout) {
        titleView.visibility = View.GONE
        trailing.addView(doneB)
        h.gravity = Gravity.CENTER_HORIZONTAL
        val box = FrameLayout(act)
        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        cover.outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 14f.dp) } }
        cover.clipToOutline = true
        box.addView(cover, FrameLayout.LayoutParams(220.dp, 220.dp))
        val pencil = act.label(16f, true).apply { text = "✎"; gravity = Gravity.CENTER; setTextColor(Theme.onAccent); background = roundRect(Theme.accent, 17f.dp) }
        box.addView(pencil, FrameLayout.LayoutParams(34.dp, 34.dp, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, 8.dp, 8.dp) })
        box.setOnClickListener { coverMenu() }
        h.add(box, 220.dp, 220.dp, gravity = Gravity.CENTER_HORIZONTAL)
        h.add(name, top = 10.dp); name.setOnClickListener { rename() }
        h.add(info)
        val r1 = act.hstack(12.dp)
        r1.add(PillButton(act, "Reproducir", 40).apply { isOn = true; setOnClickListener { if (p.tracks.isNotEmpty()) PlayerEngine.play(p.tracks) } }, 0, 40.dp, 1f)
        r1.add(PillButton(act, "Aleatorio", 40).apply { setOnClickListener { val t = p.tracks; if (t.isNotEmpty()) PlayerEngine.play(t, t.indices.random(), true) } }, 0, 40.dp, 1f)
        h.add(r1, top = 8.dp)
        offlineButton(act) { p.tracks }?.let { h.add(it, MATCH, 36.dp, top = 4.dp) }
        val r2 = act.hstack(12.dp)
        r2.add(PillButton(act, "+ Agregar").apply { setOnClickListener { openPicker() } }, 0, 36.dp, 1f)
        r2.add(PillButton(act, "Editar").apply { setOnClickListener { editMenu() } }, 0, 36.dp, 1f)
        h.add(r2)
        h.add(emptyL, top = 6.dp)
        h.listen(Events.PLAYLISTS) { if (!reordering) reload() }
        h.listen(Events.LIBRARY) { reload() }
    }

    override fun build(): View {
        val v = super.build()
        touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT) {
            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
                if (vh.bindingAdapterPosition < 1) return 0
                return makeMovementFlags(if (reordering) ItemTouchHelper.UP or ItemTouchHelper.DOWN else 0, ItemTouchHelper.LEFT)
            }
            override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
                val from = a.bindingAdapterPosition - 1; val to = b.bindingAdapterPosition - 1
                if (to < 0) return false
                val ids = p.tracks.map { it.id }.toMutableList()
                ids.add(to, ids.removeAt(from)); p.trackIds = ids
                adapter.rows = listOf(Row.Custom(header)) + songRows()
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {
                val t = p.tracks.getOrNull(vh.bindingAdapterPosition - 1) ?: return
                p.trackIds.remove(t.id); PlaylistStore.save(); act.toast("Quitada de «${p.name}»")
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) { super.clearView(rv, vh); if (reordering) PlaylistStore.save() }
            override fun isLongPressDragEnabled() = reordering
        }).also { it.attachToRecyclerView(list) }
        return v
    }

    private fun songRows(): List<Row> { val t = p.tracks; return t.mapIndexed { i, tr -> Row.Song(tr, t, i, subtitle = "${tr.artist} — ${tr.album}") } }

    override fun rows(): List<Row> {
        name.text = p.name
        val t = p.tracks; val mins = (t.sumOf { it.duration } / 60).toInt()
        info.text = if (t.isEmpty()) "Sin canciones" else "${t.size} ${if (t.size == 1) "canción" else "canciones"} · $mins min"
        emptyL.visibility = if (t.isEmpty()) View.VISIBLE else View.GONE
        cover.setImageDrawable(PlaceholderDrawable(p.name))
        PlaylistCover.load(p, 600) { b -> if (b != null) cover.setImageBitmap(b) }
        return songRows()
    }

    private fun coverMenu() {
        val opts = mutableListOf<Pair<String, () -> Unit>>("Elegir foto…" to { act.pickImage { b -> if (b != null) { PlaylistStore.setCover(p, b); PlaylistCover.forget() } } })
        if (p.hasCover) opts.add("Usar mosaico de carátulas" to { PlaylistStore.setCover(p, null); PlaylistCover.forget() })
        act.actionSheet("Portada de la lista", opts)
    }

    private fun rename() = act.askText("Nombre de la lista", p.name, "Nombre de la lista") { p.name = it; PlaylistStore.save() }

    private fun editMenu() {
        val opts = mutableListOf<Pair<String, () -> Unit>>("Cambiar nombre" to { rename() }, "Cambiar portada" to { coverMenu() })
        if (p.tracks.size > 1) opts.add("Ordenar y quitar canciones" to { setReordering(true) })
        opts.add("Borrar lista" to { act.confirm("¿Borrar «${p.name}»?", "Las canciones siguen en tu biblioteca.", "Borrar") { PlaylistStore.delete(p); pop() } })
        act.actionSheet(p.name, opts)
    }

    private fun setReordering(on: Boolean) {
        reordering = on
        doneB.visibility = if (on) View.VISIBLE else View.GONE
        doneB.setTextColor(Theme.current.accentText)
        if (on) act.toast("Mantén presionada una canción y arrástrala. Desliza a la izquierda para quitarla.")
        else { PlaylistStore.save(); reload() }
    }

    private fun openPicker() {
        val picker = TrackPickerScreen(act, p.trackIds.toSet()) { chosen ->
            val before = p.trackIds.size; PlaylistStore.add(chosen, p)
            val n = p.trackIds.size - before
            if (n > 0) act.toast(if (n == 1) "1 canción agregada" else "$n canciones agregadas")
        }
        act.present(ScreenOverlay(act, picker))
    }

    init { adapter.onSongLong = { r -> if (!reordering) trackMenu(act, listOf(r.track), listOf("Quitar de esta lista" to { p.trackIds.remove(r.track.id); PlaylistStore.save() })) } }

    override fun applyTheme() {
        super.applyTheme()
        val t = Theme.current
        name.setTextColor(t.fg); info.setTextColor(t.fg2); emptyL.setTextColor(t.fg2)
    }
}

/** Elegir canciones para una lista: búsqueda y selección múltiple con ✓. */
class TrackPickerScreen(act: MainActivity, private val excluding: Set<String>, private val done: (List<Track>) -> Unit) : ListScreen(act) {
    override val title = "Agregar canciones"
    override val showsBack = true
    private var query = ""
    private val chosen = LinkedHashSet<String>()
    private val addB = PillButton(act, "Agregar").apply { isOn = true }

    override fun buildHeader(h: LinearLayout) {
        titleView.textSize = 26f
        h.add(SearchField(act, "Buscar canción, artista o álbum") { query = it; reload() })
        h.add(addB, MATCH, 36.dp)
        addB.setOnClickListener { val list = chosen.mapNotNull { LibraryStore.track(it) }; overlay?.let { act.dismiss(it) }; if (list.isNotEmpty()) done(list) }
        adapter.onSong = { r -> if (r.track.id in excluding) Unit else { if (!chosen.add(r.track.id)) chosen.remove(r.track.id); refreshButton(); adapter.notifyItemChanged(r.index + 1) } }
        adapter.onSongLong = {}
        refreshButton()
    }

    private fun refreshButton() { addB.text = if (chosen.isEmpty()) "Elige canciones" else "Agregar ${chosen.size}" }

    override fun rows(): List<Row> {
        val list = LibraryStore.search(query)
        return list.mapIndexed { i, t ->
            val mark = when { t.id in excluding -> "✓ Ya está en la lista · "; t.id in chosen -> "✓ Elegida · "; else -> "" }
            Row.Song(t, list, i, subtitle = mark + "${t.artist} — ${t.album}")
        }
    }
}

// MARK: Editor de lista inteligente

class SmartEditorScreen(act: MainActivity, existing: SmartPlaylist?) : ListScreen(act) {
    override val title = if (existing == null) "Lista inteligente" else "Editar lista"
    private val p = existing?.let { SmartPlaylist(it.id, it.name, it.rules.map { r -> SmartRule(r.field, r.op, r.value) }.toMutableList(), it.matchAll, it.limit, it.sort) }
        ?: SmartPlaylist(name = "Lista nueva", rules = mutableListOf(SmartRule(SmartRule.Field.ARTIST, SmartRule.Op.CONTAINS, "")))
    private val isNew = existing == null
    private val rulesBox = act.vstack(8.dp)
    private val preview = act.label(13f)
    private val nameE = EditText(act)

    override fun buildHeader(h: LinearLayout) {
        titleView.textSize = 26f
        trailing.addView(act.semibold(16f).apply { text = "Guardar"; setTextColor(Theme.current.accentText); setOnClickListener { save() } })
        nameE.setText(p.name); nameE.setSingleLine(); nameE.setTextColor(Theme.current.fg); nameE.textSize = 18f
        nameE.background = roundRect(Theme.current.glass2, 12f.dp); nameE.setPadding(14.dp, 0, 14.dp, 0)
        h.add(section("NOMBRE")); h.add(nameE, MATCH, 46.dp)
        h.add(section("REGLAS"), top = 10.dp)
        val matchSeg = Segments(act, listOf("Cumplir todas", "Cumplir alguna"), if (p.matchAll) 0 else 1) { p.matchAll = it == 0; updatePreview() }
        h.add(matchSeg)
        h.add(rulesBox)
        h.add(PillButton(act, "+ Agregar regla").apply { setOnClickListener { p.rules.add(SmartRule(SmartRule.Field.GENRE, SmartRule.Op.CONTAINS, "")); buildRules() } }, MATCH, 36.dp)
        h.add(section("ORDEN"), top = 10.dp)
        val sortB = PillButton(act, p.sort.label + " ▾")
        sortB.setOnClickListener { act.actionSheet("Ordenar por", SmartPlaylist.Sort.values().map { s -> s.label to { p.sort = s; sortB.text = s.label + " ▾"; updatePreview() } }) }
        h.add(sortB, MATCH, 36.dp)
        h.add(section("LÍMITE"), top = 10.dp)
        val limits = listOf(0, 25, 50, 100, 250)
        h.add(Segments(act, limits.map { if (it == 0) "Sin límite" else "$it" }, limits.indexOf(p.limit).coerceAtLeast(0)) { p.limit = limits[it]; updatePreview() })
        h.add(preview, top = 10.dp)
        if (!isNew) h.add(PillButton(act, "Borrar lista").apply { setTextColor(hex(0xFF5A5A)); setOnClickListener {
            act.confirm("¿Borrar «${p.name}»?", null, "Borrar") { SmartStore.delete(p.id); nav.popToRoot() } } }, MATCH, 36.dp, top = 14.dp)
        buildRules()
    }

    private fun section(t: String) = act.semibold(13f).apply { text = t; setTextColor(Theme.current.fg2) }

    private fun buildRules() {
        rulesBox.removeAllViews()
        val th = Theme.current
        p.rules.forEachIndexed { i, r ->
            val card = GlassLayout(act, 14f.dp)
            val col = act.vstack(6.dp).apply { setPadding(12.dp, 10.dp, 12.dp, 10.dp) }
            val top = act.hstack(8.dp)
            val fieldB = PillButton(act, r.field.label + " ▾")
            fieldB.setOnClickListener { act.actionSheet("Campo", SmartRule.Field.values().map { f -> f.label to { r.field = f; if (f.numeric && r.op in listOf(SmartRule.Op.CONTAINS, SmartRule.Op.NOT_CONTAINS)) r.op = SmartRule.Op.GREATER; buildRules() } }) }
            val opB = PillButton(act, r.op.label + " ▾")
            opB.setOnClickListener { act.actionSheet("Condición", SmartRule.Op.values().map { o -> o.label to { r.op = o; buildRules() } }) }
            top.add(fieldB, 0, 34.dp, 1f); top.add(opB, WRAP, 34.dp)
            val x = act.semibold(18f).apply { text = "×"; setTextColor(th.fg3); setPadding(8.dp, 0, 4.dp, 0); setOnClickListener { p.rules.removeAt(i); buildRules() } }
            top.add(x, WRAP, WRAP)
            col.add(top)
            val value = EditText(act).apply {
                setText(r.value); setSingleLine(); setTextColor(th.fg); setHintTextColor(th.fg3); hint = if (r.field.numeric) "Número" else "Texto"
                inputType = if (r.field.numeric) android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL else android.text.InputType.TYPE_CLASS_TEXT
                background = roundRect(th.glass2, 10f.dp); setPadding(12.dp, 0, 12.dp, 0)
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) { r.value = s.toString(); updatePreview() }
                })
            }
            col.add(value, MATCH, 40.dp)
            card.addView(col)
            rulesBox.add(card)
        }
        updatePreview()
    }

    private fun updatePreview() {
        preview.text = "Coinciden ${p.tracks(LibraryStore.tracks).size} canciones ahora mismo."
        preview.setTextColor(Theme.current.fg2)
    }

    private fun save() {
        p.name = nameE.text.toString().trim().ifEmpty { "Lista inteligente" }
        SmartStore.upsert(p)
        pop()
    }

    override fun rows(): List<Row> = emptyList()
}
