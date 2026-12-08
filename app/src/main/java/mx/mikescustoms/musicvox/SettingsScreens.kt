package mx.mikescustoms.musicvox

import android.content.Context
import android.graphics.*
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pantalla con columna de cristal y scroll (equivalente a BaseViewController). */
abstract class FormScreen(act: MainActivity) : Screen(act) {
    abstract val title: String
    protected val col = act.vstack(14.dp)
    private val titleV = act.label(32f, true)
    private val back = IconButton(act, Icons.chevronLeft(), 40, 24)
    private val themed = mutableListOf<() -> Unit>()

    override fun build(): View {
        val scroll = ScrollView(act).apply { clipToPadding = false; isFillViewport = true }
        val outer = FrameLayout(act)
        col.setPadding(20.dp, 0, 20.dp, 24.dp)
        back.onTap { pop() }
        col.add(back, 40.dp, 40.dp)
        col.add(titleV)
        titleV.text = title
        fill()
        outer.addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER_HORIZONTAL))
        scroll.addView(outer)
        act.onInsets {
            scroll.setPadding(padLeft, padTop, padRight, padBottom + 16.dp)
            val w = (if (act.tabletChrome != null && overlay == null) act.contentWidth else act.rootLayout.width) - padLeft - padRight
            (col.layoutParams as? FrameLayout.LayoutParams)?.width = if (w > 680.dp) 640.dp else MATCH
        }
        col.listen(Events.SETTINGS) { applyTheme() }
        applyTheme()
        return scroll
    }

    override fun onShow() { back.visibility = if (nav.screens.firstOrNull() !== this || overlay != null) View.VISIBLE else View.GONE }

    abstract fun fill()

    fun themed(cb: () -> Unit) { themed.add(cb); cb() }

    open fun applyTheme() {
        val t = Theme.current
        titleV.setTextColor(t.fg); back.tint = t.accentText
        themed.forEach { it() }
    }

    fun section(text: String) = act.semibold(13f).apply { this.text = text.uppercase(); themed { setTextColor(Theme.current.fg2) } }

    fun card(content: View, padV: Int = 4.dp): GlassLayout = GlassLayout(act).apply {
        content.setPadding(14.dp, padV, 14.dp, padV)
        addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    fun switchRow(title: String, sub: String, value: Boolean, change: (Boolean) -> Unit): View {
        val t = act.semibold(16f, 3).apply { text = title }
        val s = act.label(12f, false, 6).apply { text = sub }
        val texts = act.vstack(2.dp); texts.add(t); texts.add(s)
        val sw = Switch(act).apply { isChecked = value; setOnCheckedChangeListener { _, v -> change(v) } }
        val row = act.hstack(12.dp); row.add(texts, 0, WRAP, 1f); row.add(sw, WRAP, WRAP)
        row.setPadding(0, 10.dp, 0, 10.dp)
        themed {
            val th = Theme.current
            t.setTextColor(th.fg); s.setTextColor(th.fg2)
            sw.thumbTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.WHITE, if (th.dark) hex(0xCCCCCC) else Color.WHITE))
            sw.trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Theme.accent, th.track))
        }
        return row
    }

    fun menuRow(title: String, detail: String, action: () -> Unit): View {
        val t = act.semibold(16f).apply { text = title }
        val d = act.label(12f, false, 4).apply { text = detail; if (detail.isEmpty()) visibility = View.GONE }
        val ch = act.label(24f).apply { text = "›" }
        val texts = act.vstack(2.dp); texts.add(t); texts.add(d)
        val row = act.hstack(10.dp); row.add(texts, 0, WRAP, 1f); row.add(ch, WRAP, WRAP)
        row.setPadding(0, 12.dp, 0, 12.dp)
        row.setOnClickListener { action() }
        themed { val th = Theme.current; t.setTextColor(th.fg); d.setTextColor(th.fg2); ch.setTextColor(th.fg3) }
        return row
    }

    fun divided(vararg rows: View): LinearLayout {
        val v = act.vstack()
        rows.forEachIndexed { i, r ->
            if (i > 0) v.add(View(act).apply { themed { setBackgroundColor(Theme.current.line) } }, MATCH, 1)
            v.add(r)
        }
        return v
    }

    fun pillGrid(items: List<View>, columns: Int): LinearLayout {
        val v = act.vstack(8.dp)
        items.chunked(columns).forEach { chunk ->
            val r = act.hstack(8.dp)
            for (k in 0 until columns) r.add(chunk.getOrNull(k) ?: Space(act), 0, 36.dp, 1f)
            v.add(r)
        }
        return v
    }

    fun note(text: String) = act.label(12f, false, 8).apply { this.text = text; themed { setTextColor(Theme.current.fg3) } }
}

// MARK: Ajustes

class SettingsScreen(act: MainActivity) : FormScreen(act) {
    override val title = "Ajustes"
    override fun fill() {
        col.add(card(divided(
            menuRow("Apariencia", "Tema, fondo animado, paleta y modo ligero") { push(AppearanceScreen(act)) },
            menuRow("Audio", "Ecualizador, fundido, volumen parejo, velocidad y temporizador") { push(AudioScreen(act)) },
            menuRow("Completar biblioteca", "Buscar carátulas y datos faltantes en internet") { push(BulkMetadataScreen(act)) },
            menuRow("Música en la nube", "Dropbox, Google Drive, OneDrive y WebDAV (Nextcloud, discos en red)") { push(CloudScreen(act)) },
            menuRow("Fuentes de carátulas", "Deezer, iTunes, MusicBrainz, Discogs y Last.fm") { push(CoverSourcesScreen(act)) },
            menuRow("Estadísticas", "Lo que más escuchas y cuánto tiempo") { push(StatsScreen(act)) }
        )))
        col.add(card(divided(
            menuRow("Importar canciones", "Desde Archivos, Google Drive o una memoria USB") { act.importMusic() },
            menuRow("Volver a leer la biblioteca", "Si agregaste música y no aparece") {
                val before = LibraryStore.tracks.map { it.id }.toSet()
                act.toast("Leyendo tu biblioteca…")
                LibraryStore.reload(act)
                var off: (() -> Unit)? = null
                off = Events.on(Events.LIBRARY) {
                    off?.invoke()
                    val after = LibraryStore.tracks.map { it.id }.toSet()
                    val added = (after - before).size; val removed = (before - after).size
                    var msg = "Listo: ${after.size} canciones"
                    if (added > 0) msg += " · $added nuevas"
                    if (removed > 0) msg += " · $removed ya no están"
                    if (added == 0 && removed == 0) msg += " · sin cambios"
                    act.toast(msg)
                }
            },
            menuRow("Borrar caché de audio", "Copias temporales de canciones de la nube") { CloudStore.clearCache(); act.toast("Caché borrada") },
            menuRow("Permisos", "Música y notificaciones de MusicVox") { act.openAppSettings() }
        )))
        val v = act.packageManager.getPackageInfo(act.packageName, 0).versionName
        col.add(note("MusicVox $v · Mike's Customs · STG").apply { gravity = Gravity.CENTER }, top = 8.dp)
    }
}

class AppearanceScreen(act: MainActivity) : FormScreen(act) {
    override val title = "Apariencia"
    private val themeButtons = mutableListOf<Pair<PillButton, Boolean>>()
    private val levelButtons = mutableListOf<Pair<PillButton, Double>>()
    private val paletteButtons = mutableListOf<Pair<PillButton, STGPalette>>()
    private val animButtons = mutableListOf<Pair<PillButton, STGAnimation>>()
    private val modeButton = PillButton(act, "Animación ▾", 34)

    override fun fill() {
        col.add(section("Tema"))
        val tr = act.hstack(8.dp)
        for ((name, dark) in listOf("Oscuro" to true, "Claro" to false)) {
            val b = PillButton(act, name).apply { setOnClickListener { Settings.dark = dark } }
            themeButtons.add(b to dark); tr.add(b, 0, 36.dp, 1f)
        }
        col.add(tr)
        // Fondo
        col.add(section("Fondo"))
        val ft = act.semibold(16f).apply { text = "Fondo" }
        val fd = act.label(12f, false, 4)
        val texts = act.vstack(2.dp); texts.add(ft); texts.add(fd)
        val bgRow = act.hstack(12.dp); bgRow.add(texts, 0, WRAP, 1f); bgRow.add(modeButton, WRAP, 34.dp)
        bgRow.setPadding(0, 10.dp, 0, 10.dp)
        modeButton.setOnClickListener {
            val cur = Settings.backgroundMode
            act.actionSheet("Fondo", BackgroundMode.values().map { m -> (if (m == cur) "✓ " else "") + m.title to { Settings.backgroundMode = m } })
        }
        themed { val th = Theme.current; ft.setTextColor(th.fg); fd.setTextColor(th.fg2); fd.text = Settings.backgroundMode.detail; modeButton.text = "${Settings.backgroundMode.title} ▾" }
        col.add(card(divided(bgRow,
            switchRow("Reactivo a la música", "Los graves mueven las luces grandes y los agudos encienden destellos chicos. Sin música, muestra un ritmo de ejemplo.", Settings.reactive) { Settings.reactive = it },
            switchRow("Colores de la portada", "La animación toma los colores de la carátula que suena, en lugar de la paleta.", Settings.coverColors) { Settings.coverColors = it },
            switchRow("Modo ligero", "Menos cuadros por segundo y cristal más sólido. Recomendado en teléfonos con poca memoria.", Settings.lite) { Settings.lite = it }
        )))
        col.add(section("Intensidad"))
        val lr = act.hstack(8.dp)
        for ((name, v) in listOf("Baja" to 0.4, "Media" to 0.7, "Alta" to 1.0)) {
            val b = PillButton(act, name).apply { setOnClickListener { Settings.level = v } }
            levelButtons.add(b to v); lr.add(b, 0, 36.dp, 1f)
        }
        col.add(lr)
        col.add(section("Paleta"))
        col.add(pillGrid(STGPalette.values().map { p ->
            PillButton(act, p.key.lowercase().replaceFirstChar { it.uppercase() }).apply { setOnClickListener { Settings.palette = p }; paletteButtons.add(this to p) }
        }, 4))
        col.add(section("Animación"))
        col.add(pillGrid(STGAnimation.values().map { a ->
            PillButton(act, a.title).apply { setOnClickListener { Settings.animation = a }; animButtons.add(this to a) }
        }, 4))
        col.add(note("Los cambios se guardan solos y se aplican en toda la app."))
    }

    override fun applyTheme() {
        super.applyTheme()
        themeButtons.forEach { (b, d) -> b.isOn = Settings.dark == d }
        levelButtons.forEach { (b, v) -> b.isOn = abs(Settings.level - v) < 0.05 }
        paletteButtons.forEach { (b, p) -> b.isOn = Settings.palette == p }
        animButtons.forEach { (b, a) -> b.isOn = Settings.animation == a }
    }
}

class AudioScreen(act: MainActivity) : FormScreen(act) {
    override val title = "Audio"
    private val presetButtons = mutableListOf<Pair<PillButton, String>>()
    private val xfButtons = mutableListOf<Pair<PillButton, Double>>()
    private val sleepButtons = mutableListOf<Pair<PillButton, Int>>()
    private val graph = EQGraphView(act)
    private val speedV = act.semibold(15f).apply { gravity = Gravity.CENTER }
    private val pitchV = act.semibold(15f).apply { gravity = Gravity.CENTER }
    private val sleepStatus = act.label(13f)

    override fun fill() {
        col.add(section("Ecualizador"))
        col.add(card(switchRow("Ecualizador", "10 bandas. Elige un preset o arma el tuyo en «Personal».", AudioSettings.eqOn) { AudioSettings.eqOn = it }))
        col.add(pillGrid(EQPreset.all.map { p ->
            PillButton(act, p.name).apply {
                setOnClickListener {
                    if (p.id == "custom" && AudioSettings.presetId != "custom") AudioSettings.customGains = AudioSettings.currentGains
                    AudioSettings.presetId = p.id; AudioSettings.eqOn = true
                }
                presetButtons.add(this to p.id)
            }
        }, 3))
        graph.onChange = { i, g ->
            val gains = if (AudioSettings.presetId == "custom") AudioSettings.customGains else AudioSettings.currentGains.copyOf()
            gains[i] = g
            if (AudioSettings.presetId != "custom") AudioSettings.presetId = "custom"
            AudioSettings.eqOn = true
            AudioSettings.customGains = gains
        }
        col.add(card(act.vstack(4.dp).apply {
            add(note("+12 dB")); add(graph, MATCH, 180.dp); add(note("−12 dB · arrastra cada barra para armar «Personal»"))
        }, 10.dp))
        col.add(section("Entre canciones"))
        col.add(pillGrid(listOf("Sin pausas" to 0.0, "2 s" to 2.0, "4 s" to 4.0, "6 s" to 6.0, "8 s" to 8.0, "12 s" to 12.0).map { (n, v) ->
            PillButton(act, n).apply { setOnClickListener { AudioSettings.crossfade = v }; xfButtons.add(this to v) }
        }, 3))
        col.add(card(switchRow("Volumen parejo", "Iguala el volumen entre canciones y álbumes. Se mide cada canción la primera vez que suena.", AudioSettings.normalize) { AudioSettings.normalize = it }))
        col.add(section("Velocidad y tono"))
        col.add(card(divided(
            stepper("Velocidad", "Sin cambiar el tono", speedV, { AudioSettings.speed = maxOf(0.5, ((AudioSettings.speed - 0.05) * 100).roundToInt() / 100.0) },
                { AudioSettings.speed = minOf(2.0, ((AudioSettings.speed + 0.05) * 100).roundToInt() / 100.0) }),
            stepper("Tono", "Medios tonos, sin cambiar la velocidad", pitchV, { AudioSettings.pitch = maxOf(-6.0, AudioSettings.pitch - 1) },
                { AudioSettings.pitch = minOf(6.0, AudioSettings.pitch + 1) })
        )))
        col.add(PillButton(act, "Volver a normal", 32).apply { setOnClickListener { AudioSettings.speed = 1.0; AudioSettings.pitch = 0.0 } }, WRAP, 32.dp)
        col.add(section("Temporizador para dormir"))
        col.add(pillGrid(listOf("Apagado" to 0, "15 min" to 15, "30 min" to 30, "45 min" to 45, "1 h" to 60, "Fin de canción" to -1).map { (n, v) ->
            PillButton(act, n).apply {
                setOnClickListener { when (v) { 0 -> PlayerEngine.setSleepTimer(null); -1 -> PlayerEngine.setSleepAtTrackEnd(); else -> PlayerEngine.setSleepTimer(v) } }
                sleepButtons.add(this to v)
            }
        }, 3))
        col.add(sleepStatus)
        col.listen(AudioSettings.CHANGED) { applyTheme() }
        col.listen(Events.PLAYER) { applyTheme() }
    }

    private fun stepper(title: String, sub: String, value: TextView, minus: () -> Unit, plus: () -> Unit): View {
        val t = act.semibold(16f).apply { text = title }
        val s = act.label(12f).apply { text = sub }
        val texts = act.vstack(2.dp); texts.add(t); texts.add(s)
        fun btn(x: String, cb: () -> Unit) = PillButton(act, x, 34).apply { setOnClickListener { cb() } }
        val row = act.hstack(8.dp)
        row.add(texts, 0, WRAP, 1f); row.add(btn("−", minus), 44.dp, 34.dp); row.add(value, 58.dp, WRAP); row.add(btn("+", plus), 44.dp, 34.dp)
        row.setPadding(0, 10.dp, 0, 10.dp)
        themed { val th = Theme.current; t.setTextColor(th.fg); s.setTextColor(th.fg2); value.setTextColor(th.fg) }
        return row
    }

    override fun applyTheme() {
        super.applyTheme()
        val a = AudioSettings
        presetButtons.forEach { (b, id) -> b.isOn = a.eqOn && a.presetId == id }
        graph.gains = a.currentGains
        graph.alpha = if (a.eqOn) 1f else 0.4f
        xfButtons.forEach { (b, v) -> b.isOn = abs(a.crossfade - v) < 0.01 }
        speedV.text = if (abs(a.speed - 1) < 0.001) "1×" else "%.2f×".format(a.speed)
        val p = a.pitch.roundToInt()
        pitchV.text = if (p == 0) "0" else if (p > 0) "+$p" else "−${-p}"
        val sl = PlayerEngine.sleepAt
        sleepButtons.forEach { (b, v) -> b.isOn = when (v) { 0 -> sl == null && !PlayerEngine.sleepAtTrackEnd; -1 -> PlayerEngine.sleepAtTrackEnd; else -> false } }
        sleepStatus.text = when {
            sl != null -> "La música se pausará a las ${SimpleDateFormat("h:mm a", Locale("es", "MX")).format(Date(sl))}."
            PlayerEngine.sleepAtTrackEnd -> "La música se pausará al terminar la canción actual."
            else -> " "
        }
        sleepStatus.setTextColor(Theme.current.fg2)
    }
}

/** Gráfica del ecualizador: 10 barras que se arrastran de −12 a +12 dB (pasos de 0.5). */
class EQGraphView(ctx: Context) : View(ctx) {
    var gains = FloatArray(10); set(v) { field = v.copyOf(); invalidate() }
    var onChange: ((Int, Float) -> Unit)? = null
    private var active: Int? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelH = 16.dp.toFloat()
    private fun areaTop() = 9.dp.toFloat()
    private fun areaH() = height - labelH - 18.dp
    private fun midY() = areaTop() + areaH() / 2
    private fun x(i: Int) = width * (i + 0.5f) / 10
    private fun y(g: Float) = midY() - g / 12 * areaH() / 2

    override fun onDraw(c: Canvas) {
        val th = Theme.current
        p.color = withAlpha(Color.GRAY, 0.35f); c.drawRect(4f, midY(), width - 4f, midY() + 1, p)
        p.textSize = 10f.dp; p.textAlign = Paint.Align.CENTER
        for (i in 0 until 10) {
            val cx = x(i); val ky = y(gains[i])
            p.color = th.track; c.drawRoundRect(cx - 2.dp, areaTop(), cx + 2.dp, areaTop() + areaH(), 2f.dp, 2f.dp, p)
            p.color = Theme.accent; c.drawRoundRect(cx - 3.dp, minOf(ky, midY()), cx + 3.dp, maxOf(ky, midY()), 3f.dp, 3f.dp, p)
            p.color = black(0.25f); c.drawCircle(cx, ky + 1.dp, 9f.dp, p)
            p.color = th.fg; c.drawCircle(cx, ky, 9f.dp, p)
            p.color = th.fg2; c.drawText(EQPreset.labels[i], cx, height - 3f.dp, p)
        }
    }

    private fun gainAt(yy: Float): Float {
        val v = (midY() - yy) / (areaH() / 2) * 12
        return (v.coerceIn(-12f, 12f) * 2).roundToInt() / 2f
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { active = (e.x / width * 10).toInt().coerceIn(0, 9); parent.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {}
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { active?.let { onChange?.invoke(it, gains[it]) }; active = null; return true }
        }
        active?.let { i -> val g = gainAt(e.y); if (g != gains[i]) { gains[i] = g; invalidate() } }
        return true
    }
}

// MARK: Estadísticas

class StatsScreen(act: MainActivity) : FormScreen(act) {
    override val title = "Estadísticas"
    override fun fill() {
        val today = PlayStats.secondsSince(1) / 60; val week = PlayStats.secondsSince(7) / 60; val month = PlayStats.secondsSince(30) / 60
        val totals = act.hstack(8.dp)
        for ((n, v) in listOf("Hoy" to today, "7 días" to week, "30 días" to month)) {
            val c = InfoCard(act); c.title.text = "${v.roundToInt()} min"; c.body.text = n
            totals.add(c, 0, WRAP, 1f)
        }
        col.add(totals)
        col.add(section("Minutos por día (últimas 2 semanas)"))
        col.add(card(BarsView(act, PlayStats.dailyMinutes(14)), 12.dp), MATCH, 170.dp)
        col.add(section("Más escuchadas"))
        val top = PlayStats.topTracks(15)
        if (top.isEmpty()) col.add(note("Aún no hay reproducciones. Una canción cuenta al pasar 30 segundos o la mitad."))
        val box = act.vstack()
        top.forEachIndexed { i, (id, e) ->
            val r = act.hstack(12.dp)
            val n = act.semibold(14f).apply { text = "${i + 1}"; gravity = Gravity.CENTER }
            val t = act.semibold(15f).apply { text = e.title }
            val s = act.label(12f).apply { text = "${e.artist} · ${e.plays} ${if (e.plays == 1) "vez" else "veces"}" }
            val texts = act.vstack(2.dp); texts.add(t); texts.add(s)
            r.add(n, 28.dp, WRAP); r.add(texts, 0, WRAP, 1f)
            r.setPadding(0, 8.dp, 0, 8.dp)
            r.setOnClickListener { LibraryStore.track(id)?.let { PlayerEngine.play(listOf(it)) } }
            themed { val th = Theme.current; n.setTextColor(th.accentText); t.setTextColor(th.fg); s.setTextColor(th.fg2) }
            box.add(r)
        }
        col.add(card(box))
    }
}

class BarsView(ctx: Context, private val data: List<Pair<Date, Double>>) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val f = SimpleDateFormat("d", Locale("es", "MX"))
    override fun onDraw(c: Canvas) {
        val th = Theme.current
        val maxV = maxOf(data.maxOfOrNull { it.second } ?: 0.0, 1.0)
        val n = data.size; val w = width.toFloat() / n; val bottom = height - 16.dp.toFloat()
        p.textSize = 10f.dp; p.textAlign = Paint.Align.CENTER
        data.forEachIndexed { i, (d, v) ->
            val h = (v / maxV * (bottom - 8.dp)).toFloat()
            p.color = if (i == n - 1) Theme.accent else withAlpha(Theme.accent, 0.55f)
            c.drawRoundRect(i * w + w * 0.2f, bottom - maxOf(h, 2f), i * w + w * 0.8f, bottom, 3f.dp, 3f.dp, p)
            p.color = th.fg3; c.drawText(f.format(d), i * w + w / 2, height - 2f.dp, p)
        }
    }
}
