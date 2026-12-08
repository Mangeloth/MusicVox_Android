package mx.mikescustoms.musicvox

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import java.net.URLEncoder
import java.util.concurrent.Executors

private val metaWork = Executors.newSingleThreadExecutor()

/** Campo de texto con el estilo de la app. */
fun FormScreen.textField(value: String, type: Int = InputType.TYPE_CLASS_TEXT, hint: String = ""): EditText {
    val e = EditText(act).apply { setText(value); setSingleLine(); inputType = type; textSize = 15f; setPadding(12.dp, 0, 12.dp, 0); this.hint = hint }
    themed { val th = Theme.current; e.setTextColor(th.fg); e.setHintTextColor(th.fg3); e.background = roundRect(th.glass2, 10f.dp, th.line, 1) }
    return e
}

fun FormScreen.labeled(label: String, field: View, width: Int = 56): View {
    val l = act.label(12f).apply { text = label }
    themed { l.setTextColor(Theme.current.fg2) }
    val r = act.hstack(8.dp); r.add(l, width.dp, WRAP); r.add(field, 0, 38.dp, 1f)
    return r
}

/** Datos del álbum: buscar en internet, editar a mano y carátula. Todo queda solo en MusicVox. */
class AlbumMetadataScreen(act: MainActivity, private val tracks: List<Track>) : FormScreen(act) {
    override val title = "Datos del álbum"
    private val art = ArtworkView(act, 10f.dp)
    private val current = act.label(14f, false, 4)
    private val coverPreview = ArtworkView(act, 8f.dp)
    private val status = act.label(13f, false, 4).apply { visibility = View.GONE }
    private val results = act.vstack(8.dp)
    private lateinit var searchAlbum: EditText
    private lateinit var searchArtist: EditText
    private lateinit var albumF: EditText
    private lateinit var artistF: EditText
    private lateinit var yearF: EditText
    private lateinit var genreF: EditText
    private val numberFields = mutableListOf<EditText>()
    private val songFields = mutableListOf<EditText>()
    private val removeCover = PillButton(act, "Quitar la mía")

    override fun fill() {
        val rep = tracks.first()
        val albumArtist = rep.albumArtist.nonEmpty() ?: rep.artist
        // Encabezado: carátula y datos actuales
        val head = act.hstack(14.dp); head.add(art, 84.dp, 84.dp); head.add(current, 0, WRAP, 1f)
        col.add(head)
        themed { current.setTextColor(Theme.current.fg) }
        val mark = act.label(18f, true).apply { text = "✓"; setTextColor(hex(0x34C759)) }
        val noteRow = act.hstack(10.dp); noteRow.add(mark, WRAP, WRAP)
        noteRow.add(note("Todo se guarda al momento y solo en MusicVox, no dentro de tus archivos. Puedes restaurar cuando quieras.").apply { themed { setTextColor(Theme.current.fg2) } }, 0, WRAP, 1f)
        col.add(card(noteRow, 10.dp))

        // 1 · Buscar en internet
        col.add(section("1 · Buscar en internet"))
        searchAlbum = textField(rep.album); searchArtist = textField(albumArtist)
        val s1 = act.vstack(8.dp)
        s1.add(labeled("Álbum", searchAlbum)); s1.add(labeled("Artista", searchArtist))
        s1.add(note("¿No aparece? Corrige aquí cómo buscarlo: solo cambia la búsqueda, no tus datos."))
        s1.add(PillButton(act, "Buscar en todas las fuentes", 40).apply { isOn = true; setOnClickListener { search() } }, MATCH, 40.dp)
        col.add(card(s1, 12.dp))
        themed { status.setTextColor(Theme.current.fg2) }
        col.add(status); col.add(results)

        // 2 · Editar a mano
        col.add(section("2 · Editar a mano"))
        albumF = textField(""); artistF = textField(""); yearF = textField("", InputType.TYPE_CLASS_NUMBER); genreF = textField("")
        val s2 = act.vstack(8.dp)
        s2.add(labeled("Álbum", albumF)); s2.add(labeled("Artista", artistF))
        val yg = act.hstack(10.dp); yg.add(labeled("Año", yearF, 40), 0, WRAP, 0.8f); yg.add(labeled("Género", genreF, 54), 0, WRAP, 1.2f)
        s2.add(yg)
        s2.add(act.semibold(12f).apply { text = if (tracks.size == 1) "Canción" else "Canciones"; themed { setTextColor(Theme.current.fg2) } }, top = 6.dp)
        tracks.forEachIndexed { i, _ ->
            val n = textField("", InputType.TYPE_CLASS_NUMBER, "${i + 1}").apply { gravity = Gravity.CENTER }
            val t = textField("")
            numberFields.add(n); songFields.add(t)
            val r = act.hstack(8.dp); r.add(n, 48.dp, 38.dp); r.add(t, 0, 38.dp, 1f)
            s2.add(r)
        }
        s2.add(PillButton(act, "Guardar cambios", 40).apply { isOn = true; setOnClickListener { saveManual() } }, MATCH, 40.dp, top = 6.dp)
        col.add(card(s2, 12.dp))

        // 3 · Carátula
        col.add(section("3 · Carátula"))
        val photos = PillButton(act, "Fotos").apply { setOnClickListener { act.pickImage { b -> b?.let { saveCover(it) } } } }
        val files = PillButton(act, "Archivos").apply { setOnClickListener { act.pickImage(files = true) { b -> if (b != null) saveCover(b) else Unit } } }
        val paste = PillButton(act, "Pegar").apply { setOnClickListener { pasteCover() } }
        val embedded = PillButton(act, "De una canción").apply { setOnClickListener { pickEmbedded() } }
        removeCover.setOnClickListener { MetadataStore.removeCover(tracks); refreshHeader(); act.toast("Volvió la carátula original") }
        val hasCamera = act.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)
        val camera = PillButton(act, "Cámara").apply { isEnabled = hasCamera; alpha = if (hasCamera) 1f else 0.4f; setOnClickListener { act.takePhoto { b -> b?.let { saveCover(it) } } } }
        val grid = pillGrid(listOf(photos, camera, files, paste, embedded, removeCover), 2)
        val top = act.hstack(12.dp); top.add(coverPreview, 76.dp, 76.dp); top.add(grid, 0, WRAP, 1f)
        val s3 = act.vstack(10.dp)
        s3.add(top)
        s3.add(PillButton(act, "Buscar imagen en Google").apply { setOnClickListener { openGoogle() } }, MATCH, 36.dp)
        s3.add(note("Si no está en ninguna fuente: búscala en Google, mantén presionada la imagen › Copiar, regresa y toca «Pegar». También sirve copiar el enlace de una imagen."))
        col.add(card(s3, 12.dp))

        val restore = act.semibold(14f).apply { text = "Restaurar originales"; setPadding(0, 10.dp, 0, 10.dp) }
        themed { restore.setTextColor(Theme.current.accentText) }
        restore.setOnClickListener {
            act.confirm("Restaurar originales", "Se quitan la carátula y todos los datos que cambiaste en MusicVox para este álbum.", "Restaurar") { MetadataStore.restore(tracks, act); pop() }
        }
        col.add(restore, WRAP, WRAP, top = 8.dp)
        refreshHeader(); fillManual()
    }

    private fun refreshHeader() {
        val rep = tracks.first()
        art.load(rep, 400, rep.album); coverPreview.load(rep, 400, rep.album)
        val extra = mutableListOf<String>()
        if (rep.year > 0) extra.add("${rep.year}")
        if (rep.genre.isNotEmpty()) extra.add(rep.genre)
        extra.add("${tracks.size} ${if (tracks.size == 1) "canción" else "canciones"}")
        current.text = listOf(rep.album, rep.albumArtist.nonEmpty() ?: rep.artist, extra.joinToString(" · ")).joinToString("\n")
        val mine = MetadataStore.hasCover(tracks)
        removeCover.isEnabled = mine; removeCover.alpha = if (mine) 1f else 0.4f
    }

    private fun fillManual() {
        val rep = tracks.first()
        albumF.setText(rep.album); artistF.setText(rep.albumArtist.nonEmpty() ?: rep.artist)
        yearF.setText(if (rep.year > 0) "${rep.year}" else ""); genreF.setText(rep.genre)
        tracks.forEachIndexed { i, t -> numberFields[i].setText(if (t.trackNumber > 0) "${t.trackNumber}" else ""); songFields[i].setText(t.title) }
    }

    private fun saveManual() {
        val album = albumF.text.toString().nonEmpty(); val artist = artistF.text.toString().nonEmpty()
        val year = yearF.text.toString().toIntOrNull(); val genre = genreF.text.toString().nonEmpty()
        val per = tracks.mapIndexed { i, t ->
            val title = songFields[i].text.toString().nonEmpty(); val num = numberFields[i].text.toString().toIntOrNull()
            t.id to Pair(title?.takeIf { it != t.title }, num?.takeIf { it != t.trackNumber })
        }.toMap()
        MetadataStore.update(tracks) { o, t ->
            album?.let { if (it != t.album) o.album = it }
            artist?.let { if (it != t.albumArtist) o.albumArtist = it }
            year?.let { if (it != t.year) o.year = it }
            genre?.let { if (it != t.genre) o.genre = it }
            per[t.id]?.let { (title, num) -> title?.let { o.title = it }; num?.let { o.trackNumber = it } }
        }
        refreshHeader()
        act.toast("Guardado en MusicVox")
    }

    private fun search() {
        status.visibility = View.VISIBLE
        status.text = "Buscando en Deezer, iTunes (varios países), MusicBrainz" + (if (MetaSearch.discogsToken.isEmpty()) "" else ", Discogs") + (if (MetaSearch.lastfmKey.isEmpty()) "" else ", Last.fm") + "…"
        results.removeAllViews()
        MetaSearch.searchAlbums(searchAlbum.text.toString(), searchArtist.text.toString()) { list ->
            status.text = if (list.isEmpty()) "Sin resultados. Prueba escribir el álbum o el artista de otra forma (sin «Deluxe», sin acentos, solo una palabra clave…)." else "Elige el que corresponda:"
            list.take(24).forEach { results.add(resultRow(it)) }
        }
    }

    private fun resultRow(c: AlbumCandidate): View {
        val th = Theme.current
        val thumb = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = roundRect(th.glass2, 8f.dp); clipToOutline = true }
        c.thumbUrl?.let { u -> metaWork.execute { val b = try { MetaSearch.image(u) } catch (_: Exception) { null }; onMain { b?.let { thumb.setImageBitmap(it) } } } }
        val t = act.semibold(15f, 2).apply { text = c.title; setTextColor(th.fg) }
        val info = mutableListOf(c.artist)
        if (c.year > 0) info.add("${c.year}")
        if (c.trackCount > 0) info.add("${c.trackCount} canciones")
        info.add(c.sourceLabel)
        val d = act.label(12f, false, 2).apply { text = info.joinToString(" · "); setTextColor(th.fg2) }
        val buttons = act.hstack(8.dp)
        buttons.add(PillButton(act, "Usar todo", 30).apply { isOn = true; textSize = 12f; setOnClickListener { useAll(c) } }, WRAP, 30.dp)
        buttons.add(PillButton(act, "Solo carátula", 30).apply { textSize = 12f; setOnClickListener { useCover(c) } }, WRAP, 30.dp)
        val texts = act.vstack(2.dp); texts.add(t); texts.add(d); texts.add(buttons, top = 6.dp)
        val row = act.hstack(12.dp); row.add(thumb, 60.dp, 60.dp); row.add(texts, 0, WRAP, 1f)
        return card(row, 10.dp)
    }

    private fun useAll(c: AlbumCandidate) {
        status.text = "Aplicando ${c.title}…"
        MetaSearch.apply(c, tracks) {
            status.text = "Listo: se usaron los datos y la carátula de ${c.sourceLabel}."
            fillManual(); refreshHeader(); act.toast("Álbum actualizado")
        }
    }

    private fun useCover(c: AlbumCandidate) {
        status.text = "Descargando carátula…"
        MetaSearch.applyCover(c, tracks) { ok ->
            status.text = if (ok) "Listo: solo se cambió la carátula." else "No se pudo descargar la carátula."
            refreshHeader(); if (ok) act.toast("Carátula guardada")
        }
    }

    private fun saveCover(b: Bitmap, msg: String = "Carátula guardada") { MetadataStore.setCover(b, tracks); refreshHeader(); act.toast(msg) }

    /** Pega una imagen copiada o descarga la de un enlace copiado. */
    private fun pasteCover() {
        val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val item = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        item?.uri?.let { u ->
            val b = try { act.contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
            if (b != null) { saveCover(b, "Carátula pegada"); return }
        }
        val text = item?.text?.toString()?.trim() ?: ""
        if (!text.startsWith("http")) { act.toast("No hay imagen ni enlace copiado"); return }
        status.visibility = View.VISIBLE
        status.text = "Descargando la imagen del enlace…"
        metaWork.execute {
            val b = try { MetaSearch.image(text) } catch (_: Exception) { null }
            onMain {
                if (b != null) { status.text = "Listo: carátula desde el enlace."; saveCover(b, "Carátula pegada") }
                else status.text = "Ese enlace no es una imagen. En Google, abre la imagen y elige «Copiar» o «Copiar dirección de la imagen»."
            }
        }
    }

    /** Usa la carátula que ya viene dentro de alguna canción del álbum. */
    private fun pickEmbedded() {
        metaWork.execute {
            val found = tracks.mapNotNull { t -> ArtworkCache.embedded(t, 900)?.let { t to it } }
            onMain {
                when {
                    found.isEmpty() -> act.toast("Ninguna canción trae carátula propia")
                    found.size == 1 -> saveCover(found[0].second)
                    else -> act.actionSheet("Carátula de una canción", found.take(12).map { (t, b) -> t.title to { saveCover(b) } })
                }
            }
        }
    }

    private fun openGoogle() {
        val q = "${searchArtist.text} ${searchAlbum.text} album cover"
        act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?tbm=isch&q=" + URLEncoder.encode(q, "UTF-8"))))
    }
}

/** Completar biblioteca: busca carátula y datos para muchos álbumes de una vez. */
class BulkMetadataScreen(act: MainActivity) : FormScreen(act) {
    override val title = "Completar biblioteca"
    private var onlyMissing = true
    private var running = false
    private var cancelled = false
    private val start = PillButton(act, "Empezar", 44).apply { isOn = true }
    private val progress = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent) }
    private val status = act.label(13f, false, 4)
    private val log = act.vstack(6.dp)

    override fun fill() {
        col.add(act.label(14f, false, 8).apply { text = "Busca en Deezer, iTunes y MusicBrainz la carátula, el año y el género de cada álbum. Si el resultado coincide claramente se aplica solo; si hay duda queda en «Revisar» para que elijas tú."; themed { setTextColor(Theme.current.fg2) } })
        col.add(card(switchRow("Solo álbumes sin carátula", "Apágalo para revisar también los que ya tienen.", onlyMissing) { onlyMissing = it; countPending() }))
        col.add(start, MATCH, 44.dp)
        start.setOnClickListener { if (running) cancelled = true else begin() }
        col.add(progress, MATCH, 8.dp)
        themed { status.setTextColor(Theme.current.fg2); progress.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Theme.current.track) }
        col.add(status); col.add(log)
        countPending()
    }

    private fun pending(cb: (List<Album>) -> Unit) {
        val albums = LibraryStore.albums.toList(); val missing = onlyMissing
        metaWork.execute {
            val list = albums.filter { a -> !missing || !ArtworkCache.hasArtwork(a.first) }
            onMain { cb(list) }
        }
    }

    private fun countPending() {
        if (running) return
        status.text = "Contando álbumes…"
        pending { list -> if (!running) { status.text = if (list.isEmpty()) "No hay álbumes pendientes con estas opciones." else "${list.size} álbumes por revisar."; progress.progress = 0 } }
    }

    private fun begin() {
        running = true; cancelled = false
        start.text = "Detener"
        log.removeAllViews()
        pending { list -> process(list, 0, 0, 0) }
    }

    private fun process(list: List<Album>, i: Int, applied: Int, review: Int) {
        if (i >= list.size || cancelled) {
            running = false; start.text = "Empezar"
            status.text = (if (cancelled) "Detenido. " else "Terminado. ") + "$applied álbumes completados, $review para revisar."
            ArtworkCache.invalidate(); Events.post(Events.LIBRARY)
            return
        }
        val a = list[i]
        progress.progress = (i * 1000 / maxOf(list.size, 1))
        status.text = "${i + 1} de ${list.size}: ${a.title}"
        MetaSearch.searchAlbums(a.title, a.artist) { results ->
            fun next(outcome: Int) {
                addLog(a, outcome)
                // Pausa corta para no saturar los servicios.
                mainHandler.postDelayed({ process(list, i + 1, applied + if (outcome == 0) 1 else 0, review + if (outcome == 1) 1 else 0) }, 600)
            }
            val best = results.firstOrNull()
            if (best == null) { next(2); return@searchAlbums }
            val trackOK = best.trackCount == 0 || Math.abs(best.trackCount - a.tracks.size) <= maxOf(3, a.tracks.size / 2)
            if (best.score >= 0.8 && trackOK && a.title != "Álbum desconocido") {
                val alts = results.drop(1).filter { it.score >= 0.7 }.sortedByDescending { it.coverTrust }.take(6)
                MetaSearch.apply(best, a.tracks, alts) { next(0) }
            } else next(1)
        }
    }

    private fun addLog(a: Album, o: Int) {
        val th = Theme.current
        val t = act.semibold(14f).apply { text = a.title; setTextColor(th.fg) }
        val d = act.label(12f).apply { setTextColor(th.fg2); text = when (o) { 0 -> "✓ Completado · ${a.artist}"; 1 -> "Revisar · toca para elegir"; else -> "Sin resultados · ${a.artist}" } }
        val s = act.vstack(1.dp); s.add(t); s.add(d); s.setPadding(0, 4.dp, 0, 4.dp)
        if (o != 0) s.setOnClickListener { push(AlbumMetadataScreen(act, a.tracks)) }
        log.addView(s, 0)
    }
}

/** Fuentes de carátulas: qué servicios se consultan y claves opcionales de Discogs y Last.fm. */
class CoverSourcesScreen(act: MainActivity) : FormScreen(act) {
    override val title = "Fuentes de carátulas"
    override fun fill() {
        col.add(section("Siempre activas"))
        val on = act.vstack(12.dp)
        for ((t, d) in listOf("Deezer" to "Catálogo grande, carátulas en alta calidad.",
            "iTunes · 8 países" to "México, EE. UU., España, Reino Unido, Japón, Brasil, Argentina y Alemania. Muchos discos solo están en una tienda.",
            "MusicBrainz" to "Enciclopedia libre: discos raros, independientes y ediciones viejas (carátulas de Cover Art Archive).")) on.add(block(t, d))
        col.add(card(on, 12.dp))
        col.add(section("Con clave gratis (opcional)"), top = 8.dp)
        col.add(keyCard("Discogs", "La base más grande de vinilos y ediciones locales. Entra a tu cuenta de Discogs › Configuración › Desarrolladores › «Generar token» y pégalo aquí.",
            MetaSearch.discogsToken, "Token personal", "https://www.discogs.com/settings/developers") { MetaSearch.discogsToken = it })
        col.add(keyCard("Last.fm", "Ayuda con algunos discos que faltan en otros lados. Crea una «API account» en Last.fm (nombre y descripción cualquiera) y pega la «API key».",
            MetaSearch.lastfmKey, "API key", "https://www.last.fm/api/account/create") { MetaSearch.lastfmKey = it })
        col.add(section("Si no aparece en ninguna"), top = 8.dp)
        col.add(card(block("Desde la pantalla del álbum", "En «3 · Carátula» puedes usar Fotos, la cámara, Archivos, pegar una imagen o enlace copiado, la carátula que traiga una canción, o buscarla en Google."), 12.dp))
    }

    private fun block(t: String, d: String): View {
        val a = act.semibold(15f).apply { text = t }; val b = act.label(12f, false, 8).apply { text = d }
        themed { a.setTextColor(Theme.current.fg); b.setTextColor(Theme.current.fg2) }
        return act.vstack(2.dp).apply { add(a); add(b) }
    }

    private fun keyCard(t: String, d: String, value: String, hint: String, link: String, save: (String) -> Unit): View {
        val f = textField(value, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, hint).apply { typeface = android.graphics.Typeface.MONOSPACE }
        f.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { save(s.toString()) }
        })
        val open = act.semibold(13f).apply { text = "Abrir página para sacar la clave ›"; setPadding(0, 6.dp, 0, 6.dp); setOnClickListener { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }
        themed { open.setTextColor(Theme.current.accentText) }
        val s = act.vstack(8.dp); s.add(block(t, d)); s.add(f, MATCH, 40.dp); s.add(open)
        return card(s, 12.dp)
    }
}
