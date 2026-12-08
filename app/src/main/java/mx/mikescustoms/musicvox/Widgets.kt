package mx.mikescustoms.musicvox

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import kotlin.math.max

/** Íconos dibujados a mano con los mismos trazos que en iPhone (cuadrícula de 24). */
class IconDrawable(private val filled: Boolean, private val lineWidth: Float = 2f, private val build: (Path) -> Unit) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    var color: Int = Color.WHITE; set(v) { field = v; invalidateSelf() }
    private val path = Path().also(build)
    var mirrored = false

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        c.save()
        c.translate(b.left + (b.width() - 24 * s) / 2, b.top + (b.height() - 24 * s) / 2)
        if (mirrored) { c.translate(24 * s, 0f); c.scale(-1f, 1f) }
        c.scale(s, s)
        paint.color = color
        paint.strokeWidth = lineWidth
        c.drawPath(path, paint)
        c.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

object Icons {
    private fun stroke(lw: Float = 2f, b: (Path) -> Unit) = IconDrawable(false, lw, b)
    private fun fill(b: (Path) -> Unit) = IconDrawable(true, 0f, b)
    private fun Path.line(vararg p: Float) { moveTo(p[0], p[1]); var i = 2; while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 } }
    private fun Path.tri(x: Float, w: Float, top: Float, bottom: Float) { val m = (top + bottom) / 2; moveTo(x, top); lineTo(x + w, m); lineTo(x, bottom); close() }

    fun home() = stroke { it.line(3f, 11f, 12f, 4f, 21f, 11f); it.line(5f, 10f, 5f, 20f, 19f, 20f, 19f, 10f) }
    fun library() = stroke { it.line(4f, 4f, 4f, 20f); it.line(9f, 4f, 9f, 20f); it.line(14f, 4.5f, 20f, 19.5f) }
    fun settings() = stroke {
        it.line(4f, 7f, 13f, 7f); it.line(19f, 7f, 20f, 7f); it.line(4f, 17f, 7f, 17f); it.line(13f, 17f, 20f, 17f)
        it.addOval(14f, 4f, 18f, 10f, Path.Direction.CW); it.addOval(8f, 14f, 12f, 20f, Path.Direction.CW)
    }
    fun playlists() = stroke {
        it.line(4f, 6f, 15f, 6f); it.line(4f, 11f, 15f, 11f); it.line(4f, 16f, 10f, 16f)
        it.addOval(13f, 15f, 17f, 19f, Path.Direction.CW); it.line(17f, 17f, 17f, 8f, 21f, 9f)
    }
    fun play() = fill { it.moveTo(7f, 4.5f); it.lineTo(19.5f, 12f); it.lineTo(7f, 19.5f); it.close() }
    fun pause() = fill { it.addRoundRect(6f, 4.5f, 10.2f, 19.5f, 1.2f, 1.2f, Path.Direction.CW); it.addRoundRect(13.8f, 4.5f, 18f, 19.5f, 1.2f, 1.2f, Path.Direction.CW) }
    fun next() = fill { it.tri(3f, 9f, 6f, 18f); it.tri(11f, 9f, 6f, 18f); it.addRect(19.5f, 6f, 21.5f, 18f, Path.Direction.CW) }
    fun previous() = next().also { it.mirrored = true }
    fun shuffle() = stroke {
        it.line(3f, 7f, 7f, 7f, 15f, 17f, 20f, 17f); it.line(3f, 17f, 7f, 17f, 15f, 7f, 20f, 7f)
        it.line(17f, 4f, 20f, 7f, 17f, 10f); it.line(17f, 14f, 20f, 17f, 17f, 20f)
    }
    fun repeatAll() = stroke {
        it.line(4f, 11f, 4f, 8f, 19f, 8f); it.line(16f, 5f, 19f, 8f, 16f, 11f)
        it.line(20f, 13f, 20f, 16f, 5f, 16f); it.line(8f, 13f, 5f, 16f, 8f, 19f)
    }
    fun lyrics() = stroke {
        it.addRoundRect(3.5f, 4.5f, 20.5f, 16.5f, 3f, 3f, Path.Direction.CW)
        it.line(8f, 16.5f, 7f, 20.5f, 12f, 16.5f); it.line(7.5f, 9f, 16.5f, 9f); it.line(7.5f, 12.5f, 13f, 12.5f)
    }
    fun queue() = stroke { it.line(4f, 6f, 20f, 6f); it.line(4f, 12f, 20f, 12f); it.line(4f, 18f, 13f, 18f); it.line(16f, 15.5f, 20f, 18f, 16f, 20.5f) }
    fun more() = fill { for (x in listOf(5f, 12f, 19f)) it.addOval(x - 1.8f, 10.2f, x + 1.8f, 13.8f, Path.Direction.CW) }
    fun chevronDown() = stroke { it.line(5f, 9f, 12f, 16f, 19f, 9f) }
    fun chevronLeft() = stroke { it.line(15f, 5f, 8f, 12f, 15f, 19f) }
    fun audio() = settings()
    fun plus() = stroke { it.line(12f, 5f, 12f, 19f); it.line(5f, 12f, 19f, 12f) }
    fun search() = stroke { it.addCircle(10.5f, 10.5f, 6f, Path.Direction.CW); it.line(15f, 15f, 20f, 20f) }
    fun cast() = stroke {
        it.addRoundRect(3f, 5f, 21f, 17f, 2f, 2f, Path.Direction.CW); it.line(8f, 21f, 16f, 21f); it.line(12f, 17f, 12f, 21f)
    }
    fun flipBack() = stroke {
        it.addArc(RectF(4.5f, 4.5f, 19.5f, 19.5f), -36f, 297f)
        it.line(18.2f, 4.6f, 18.3f, 8.6f, 14.3f, 8.4f)
    }
    fun check() = stroke(2.4f) { it.line(5f, 12.5f, 10f, 17.5f, 19f, 7f) }
}

// MARK: Ayudantes de vistas

fun Context.label(size: Float, bold: Boolean = false, lines: Int = 1): TextView = TextView(this).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
}

fun Context.semibold(size: Float, lines: Int = 1) = label(size, false, lines).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

fun roundRect(color: Int, radius: Float, stroke: Int = 0, strokeWidth: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (strokeWidth > 0) setStroke(strokeWidth, stroke)
}

/** Superficie de cristal: relleno translúcido + borde fino (en modo ligero, más opaco). */
open class GlassLayout(ctx: Context, var radius: Float = 18f.dp) : FrameLayout(ctx) {
    init { refreshGlass(); listen(Events.SETTINGS) { refreshGlass() } }
    fun refreshGlass() {
        val t = Theme.current
        background = roundRect(t.glass, radius, t.line, max(1, (0.5f.dp).toInt()))
        clipToOutline = true
    }
}

class IconButton(ctx: Context, val icon: IconDrawable, sizeDp: Int = 44, iconDp: Int = 24) : FrameLayout(ctx) {
    private val img = ImageView(ctx)
    var tint: Int = Color.WHITE; set(v) { field = v; iconDrawable.color = v }
    var iconDrawable: IconDrawable = icon; set(v) { field = v; v.color = tint; img.setImageDrawable(v) }
    init {
        img.setImageDrawable(icon)
        addView(img, LayoutParams(iconDp.dp, iconDp.dp, Gravity.CENTER))
        layoutParams = ViewGroup.LayoutParams(sizeDp.dp, sizeDp.dp)
        isClickable = true
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
        foreground = ta.getDrawable(0); ta.recycle()
    }
    fun onTap(cb: () -> Unit) = setOnClickListener { cb() }
}

/** Botón tipo píldora (opciones, «Reproducir todo», «Aleatorio»). */
class PillButton(ctx: Context, title: String, heightDp: Int = 36) : TextView(ctx) {
    var isOn = false; set(v) { field = v; refresh() }
    init {
        text = title
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(12.dp, 0, 12.dp, 0)
        minHeight = heightDp.dp; height = heightDp.dp
        maxLines = 1
        isClickable = true
        listen(Events.SETTINGS) { refresh() }
        refresh()
    }
    fun refresh() {
        val t = Theme.current
        background = roundRect(if (isOn) Theme.accent else t.glass2, height / 2f)
        setTextColor(if (isOn) Theme.onAccent else t.fg)
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); refresh() }
}

/** Carátula con esquinas redondeadas; si no hay, una tarjeta con la inicial. */
class ArtworkView(ctx: Context, private val radius: Float = 10f.dp) : ImageView(ctx) {
    private var token: String? = null
    init {
        scaleType = ScaleType.CENTER_CROP
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, radius) }
        }
        clipToOutline = true
    }

    fun load(t: Track?, size: Int, fallback: String) {
        setImageDrawable(PlaceholderDrawable(fallback))
        token = t?.id
        if (t == null) return
        ArtworkCache.image(t, size) { b -> if (token == t.id && b != null) setImageBitmap(b) }
    }
}

/** Marcador de carátula: degradado de la paleta con la inicial. */
class PlaceholderDrawable(private val text: String) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val b = bounds
        val pal = Settings.palette
        p.shader = LinearGradient(0f, 0f, b.width().toFloat(), b.height().toFloat(), pal.color(0.35f, 0.9f), pal.color(0.75f, 0.9f), Shader.TileMode.CLAMP)
        c.drawRect(b, p)
        p.shader = null
        p.color = white(0.85f)
        p.textSize = b.height() * 0.42f
        p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        p.textAlign = Paint.Align.CENTER
        val ch = text.trim().take(1).uppercase().ifEmpty { "♪" }
        c.drawText(ch, b.exactCenterX(), b.exactCenterY() - (p.descent() + p.ascent()) / 2, p)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

fun View.lp(w: Int, h: Int) = apply { layoutParams = ViewGroup.MarginLayoutParams(w, h) }
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun LinearLayout.add(v: View, w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0, gravity: Int = -1): View {
    val p = LinearLayout.LayoutParams(w, h, weight)
    p.topMargin = top; p.bottomMargin = bottom; p.marginStart = start; p.marginEnd = end
    if (gravity != -1) p.gravity = gravity
    addView(v, p)
    return v
}

fun Context.vstack(spacing: Int = 0) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; if (spacing > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = SpaceDrawable(spacing) } }
fun Context.hstack(spacing: Int = 0) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; if (spacing > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = SpaceDrawable(spacing) } }

class SpaceDrawable(private val s: Int) : Drawable() {
    override fun draw(c: Canvas) {}
    override fun getIntrinsicWidth() = s
    override fun getIntrinsicHeight() = s
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSPARENT
}

/** Menú de opciones en hoja inferior (equivalente al action sheet de iOS). */
fun Context.actionSheet(title: String?, options: List<Pair<String, () -> Unit>>, destructive: Set<Int> = emptySet()) {
    val b = android.app.AlertDialog.Builder(this, if (Theme.current.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
    if (title != null) b.setTitle(title)
    b.setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }
    b.setNegativeButton("Cancelar", null)
    b.show()
}

fun Context.askText(title: String, initial: String = "", placeholder: String = "", ok: String = "Guardar", cb: (String) -> Unit) {
    val input = EditText(this).apply { setText(initial); hint = placeholder; setSingleLine(); setSelection(initial.length) }
    val box = FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(input) }
    android.app.AlertDialog.Builder(this, if (Theme.current.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
        .setTitle(title).setView(box)
        .setPositiveButton(ok) { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(cb) }
        .setNegativeButton("Cancelar", null).show()
}

fun Context.confirm(title: String, message: String?, ok: String, cb: () -> Unit) {
    android.app.AlertDialog.Builder(this, if (Theme.current.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
        .setTitle(title).setMessage(message).setPositiveButton(ok) { _, _ -> cb() }.setNegativeButton("Cancelar", null).show()
}
