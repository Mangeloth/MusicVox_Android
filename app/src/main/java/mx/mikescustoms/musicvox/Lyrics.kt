package mx.mikescustoms.musicvox

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.abs

/** Letra de una canción. Si está sincronizada, cada línea trae su tiempo. */
class Lyrics(val lines: List<Line>, val synced: Boolean, val source: String) {
    class Line(val time: Double?, val text: String)

    fun index(t: Double): Int? {
        if (!synced) return null
        var found: Int? = null
        for ((i, l) in lines.withIndex()) { val lt = l.time ?: continue; if (lt <= t + 0.15) found = i else break }
        return found
    }

    fun toJson(): String = JSONObject().put("synced", synced).put("source", source)
        .put("lines", JSONArray().apply { lines.forEach { put(JSONObject().put("text", it.text).apply { it.time?.let { t -> put("time", t) } }) } }).toString()

    companion object {
        fun fromJson(s: String): Lyrics {
            val o = JSONObject(s); val a = o.getJSONArray("lines")
            return Lyrics(List(a.length()) { a.getJSONObject(it).let { j -> Line(j.optDoubleOrNull("time"), j.getString("text")) } }, o.getBoolean("synced"), o.getString("source"))
        }

        /** Formato LRC: [mm:ss.xx] texto (admite varias marcas por línea y [offset:]). */
        fun parseLRC(text: String, source: String): Lyrics? {
            val out = mutableListOf<Line>()
            var offset = 0.0
            for (raw in text.lines()) {
                var line = raw
                val times = mutableListOf<Double>()
                while (line.startsWith("[")) {
                    val close = line.indexOf(']'); if (close < 0) break
                    val tag = line.substring(1, close); line = line.substring(close + 1)
                    if (tag.lowercase().startsWith("offset:")) { offset = (tag.drop(7).trim().toDoubleOrNull() ?: 0.0) / 1000; continue }
                    val parts = tag.split(":")
                    if (parts.size == 2) { val m = parts[0].toDoubleOrNull(); val s = parts[1].replace(",", ".").toDoubleOrNull(); if (m != null && s != null) times.add(m * 60 + s) }
                }
                val txt = line.trim()
                for (t in times) out.add(Line(maxOf(t - offset, 0.0), txt))
            }
            if (out.isEmpty()) return null
            out.sortBy { it.time ?: 0.0 }
            return Lyrics(out, true, source)
        }

        fun plain(text: String, source: String): Lyrics? {
            val lines = text.lines().map { Line(null, it.trim()) }
            return if (lines.any { it.text.isNotEmpty() }) Lyrics(lines, false, source) else null
        }
    }
}

/** Busca letras: guardadas, archivo .lrc junto a la canción y LRCLIB (internet). */
object LyricsStore {
    private val work = Executors.newSingleThreadExecutor()
    private val dir get() = File(ArtworkCache.ctx.filesDir, "lyrics").apply { mkdirs() }
    private fun cache(id: String) = File(dir, URLEncoder.encode(id, "UTF-8").takeLast(120) + ".json")

    fun lyrics(t: Track, forceOnline: Boolean = false, cb: (Lyrics?) -> Unit) {
        work.execute {
            if (!forceOnline) {
                try { val f = cache(t.id); if (f.exists()) { val l = Lyrics.fromJson(f.readText()); onMain { cb(if (l.lines.isEmpty()) null else l) }; return@execute } } catch (_: Exception) {}
                // .lrc junto al archivo
                try {
                    val lrc = File(t.path.substringBeforeLast('.') + ".lrc")
                    if (lrc.exists()) Lyrics.parseLRC(lrc.readText(), "Archivo .lrc")?.let { l -> store(l, t.id); onMain { cb(l) }; return@execute }
                } catch (_: Exception) {}
            }
            val r = try { lrclib(t) } catch (_: Exception) { null }
            if (r != null) store(r, t.id)
            onMain { cb(r) }
        }
    }

    fun remove(t: Track) { cache(t.id).delete() }
    private fun store(l: Lyrics, id: String) = try { cache(id).writeText(l.toJson()) } catch (_: Exception) {}

    private fun lrclib(t: Track): Lyrics? {
        if (t.artist == "Artista desconocido") return null
        fun q(vararg kv: Pair<String, String>) = kv.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }
        (fetch("https://lrclib.net/api/get?" + q("track_name" to t.title, "artist_name" to t.artist, "album_name" to t.album, "duration" to "${Math.round(t.duration)}")) as? JSONObject)
            ?.let { from(it) }?.let { return it }
        // Búsqueda más amplia si no hubo coincidencia exacta.
        val list = fetch("https://lrclib.net/api/search?" + q("track_name" to t.title, "artist_name" to t.artist)) as? JSONArray ?: return null
        val all = List(list.length()) { list.getJSONObject(it) }
        val close = all.filter { abs(it.optDouble("duration", 0.0) - t.duration) < 5 || t.duration == 0.0 }
        val best = close.firstOrNull { it.optString("syncedLyrics").isNotEmpty() && !it.isNull("syncedLyrics") } ?: close.firstOrNull() ?: all.firstOrNull()
        return best?.let { from(it) }
    }

    private fun from(d: JSONObject): Lyrics? {
        d.optStr("syncedLyrics")?.let { s -> Lyrics.parseLRC(s, "LRCLIB")?.let { return it } }
        return d.optStr("plainLyrics")?.let { Lyrics.plain(it, "LRCLIB") }
    }

    fun fetch(url: String): Any? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", "MusicVox/1.0 (Android; uso personal)")
        return try {
            if (c.responseCode !in 200..299) null else {
                val s = c.inputStream.bufferedReader().readText().trim()
                if (s.startsWith("[")) JSONArray(s) else JSONObject(s)
            }
        } catch (_: Exception) { null } finally { c.disconnect() }
    }
}

/** Letra en la pantalla Reproduciendo: resalta la línea actual y se mueve sola; tocar una línea salta ahí. */
class LyricsView(ctx: Context) : FrameLayout(ctx) {
    private val list = RecyclerView(ctx)
    private val message = ctx.label(15f, false, 6).apply { gravity = Gravity.CENTER }
    private val retry = ctx.semibold(14f).apply { text = "Buscar en internet otra vez"; gravity = Gravity.CENTER; setPadding(0, 10.dp, 0, 10.dp) }
    private var lyrics: Lyrics? = null
    private var current: Int? = null
    private var trackId: String? = null
    private var userScrolledAt = 0L
    private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = lyrics?.lines?.size ?: 0
        override fun onCreateViewHolder(p: ViewGroup, vt: Int) = object : RecyclerView.ViewHolder(ctx.label(19f, true, 10).apply {
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP); setPadding(8.dp, 8.dp, 8.dp, 8.dp)
        }) {}
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            val tv = h.itemView as TextView; val th = Theme.current
            val l = lyrics!!.lines[i]; val synced = lyrics!!.synced; val isCur = i == current
            tv.text = l.text.ifEmpty { "♪" }
            tv.textSize = if (synced) (if (isCur) 22f else 19f) else 17f
            tv.typeface = Typeface.create(if (synced) "sans-serif" else "sans-serif-medium", if (synced) Typeface.BOLD else Typeface.NORMAL)
            tv.setTextColor(if (!synced || isCur) th.fg else withAlpha(th.fg, 0.35f))
            tv.setOnClickListener { l.time?.let { PlayerEngine.seek(it); userScrolledAt = 0 } }
        }
    }

    init {
        list.layoutManager = LinearLayoutManager(ctx)
        list.adapter = adapter
        list.clipToPadding = false
        list.isVerticalScrollBarEnabled = false
        list.itemAnimator = null
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, s: Int) { if (s == RecyclerView.SCROLL_STATE_DRAGGING) userScrolledAt = SystemClock.uptimeMillis() }
        })
        addView(list, LayoutParams(MATCH, MATCH))
        val empty = ctx.vstack(10.dp); empty.add(message); empty.add(retry)
        addView(empty, LayoutParams(MATCH, WRAP, Gravity.CENTER).apply { leftMargin = 12.dp; rightMargin = 12.dp })
        retry.setOnClickListener { load(true) }
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val pad = (h * 0.4f).toInt(); list.setPadding(0, pad, 0, pad)
        fade.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT), floatArrayOf(0f, 0.12f, 0.88f, 1f), Shader.TileMode.CLAMP)
    }

    override fun dispatchDraw(c: Canvas) {
        val s = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        super.dispatchDraw(c)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fade)
        c.restoreToCount(s)
    }

    fun show(t: Track?) { if (t?.id == trackId) return; trackId = t?.id; load(false) }

    private fun load(force: Boolean) {
        lyrics = null; current = null; adapter.notifyDataSetChanged()
        applyTheme()
        retry.visibility = View.GONE
        val id = trackId; val t = PlayerEngine.current
        if (id == null || t == null || t.id != id) { message.text = ""; return }
        message.text = "Buscando letra…"
        LyricsStore.lyrics(t, force) { l ->
            if (trackId != id) return@lyrics
            lyrics = l
            message.text = if (l == null) "No encontré la letra de esta canción." else ""
            retry.visibility = if (l == null) View.VISIBLE else View.GONE
            adapter.notifyDataSetChanged()
            update(PlayerEngine.currentTime)
        }
    }

    fun update(time: Double) {
        val l = lyrics ?: return
        if (!l.synced) return
        val i = l.index(time)
        if (i == current) return
        val old = current; current = i
        old?.let { adapter.notifyItemChanged(it) }; i?.let { adapter.notifyItemChanged(it) }
        if (i != null && SystemClock.uptimeMillis() - userScrolledAt > 3000) {
            val s = object : LinearSmoothScroller(context) {
                override fun calculateDtToFit(vs: Int, ve: Int, bs: Int, be: Int, pref: Int) = (bs + (be - bs) / 2) - (vs + (ve - vs) / 2)
            }
            s.targetPosition = i
            list.layoutManager?.startSmoothScroll(s)
        }
    }

    fun applyTheme() { adapter.notifyDataSetChanged(); message.setTextColor(Theme.current.fg2); retry.setTextColor(Theme.current.accentText) }
}
