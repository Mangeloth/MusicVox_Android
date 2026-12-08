package mx.mikescustoms.musicvox

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View

/** Avisos de toda la app (equivalente a NotificationCenter de iOS). */
object Events {
    const val SETTINGS = "settings"
    const val PLAYER = "player"
    const val TICK = "tick"
    const val LIBRARY = "library"
    const val PLAYLISTS = "playlists"
    const val LOUDNESS = "loudness"

    private val listeners = HashMap<String, MutableList<() -> Unit>>()
    private val main = Handler(Looper.getMainLooper())

    fun on(name: String, cb: () -> Unit): () -> Unit {
        listeners.getOrPut(name) { mutableListOf() }.add(cb)
        return { listeners[name]?.remove(cb) }
    }

    /** Cuántas veces se ha avisado cada evento (para saber si una vista se perdió alguno mientras no estaba en pantalla). */
    private val counts = HashMap<String, Int>()
    fun count(name: String) = counts[name] ?: 0

    fun post(name: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { post(name) }; return }
        counts[name] = count(name) + 1
        listeners[name]?.toList()?.forEach { it() }
    }
}

/** Escucha un aviso solo mientras la vista está en pantalla. */
fun View.listen(name: String, cb: () -> Unit) {
    var off: (() -> Unit)? = null
    // -1: la primera vez que aparece en pantalla se actualiza (después del dibujo en curso).
    var seen = if (isAttachedToWindow) Events.count(name) else -1
    val wrapped = { seen = Events.count(name); cb() }
    if (isAttachedToWindow) off = Events.on(name, wrapped)
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            if (off == null) off = Events.on(name, wrapped)
            // Solo la primera vez o si hubo avisos mientras no estaba en pantalla, y después del dibujo en curso (nunca a la mitad de un layout).
            if (Events.count(name) != seen) v.post { if (v.isAttachedToWindow && Events.count(name) != seen) wrapped() }
        }
        override fun onViewDetachedFromWindow(v: View) { off?.invoke(); off = null }
    })
}

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density + 0.5f).toInt()
val Float.dp: Float get() = this * Resources.getSystem().displayMetrics.density
val Double.dp: Float get() = (this * Resources.getSystem().displayMetrics.density).toFloat()

fun hex(rgb: Int, alpha: Float = 1f): Int = Color.argb((alpha * 255).toInt().coerceIn(0, 255), (rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF)
fun withAlpha(c: Int, alpha: Float): Int = Color.argb((alpha * 255).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
fun white(alpha: Float) = Color.argb((alpha * 255).toInt(), 255, 255, 255)
fun black(alpha: Float) = Color.argb((alpha * 255).toInt(), 0, 0, 0)

enum class BackgroundMode(val key: String, val title: String, val detail: String) {
    NONE("none", "Nada", "Solo el color del tema. Gasta menos batería."),
    ANIMATION("animation", "Animación", "Luces en movimiento con la paleta y animación elegidas."),
    COVER("cover", "Portada", "La portada de la canción que suena, desenfocada y en movimiento lento.")
}

/** Ajustes de apariencia guardados en el teléfono. Al cambiar cualquiera se avisa con Events.SETTINGS. */
object Settings {
    private lateinit var d: SharedPreferences
    var isLowEndDevice = false; private set

    fun init(ctx: Context) {
        d = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        // Equipos con 2 GB de RAM o menos arrancan en modo ligero.
        isLowEndDevice = am.isLowRamDevice || mi.totalMem <= 2_200_000_000L
    }

    private fun notifyChange() = Events.post(Events.SETTINGS)

    var dark: Boolean
        get() = d.getBoolean("dark", true)
        set(v) { d.edit().putBoolean("dark", v).apply(); notifyChange() }
    var backgroundMode: BackgroundMode
        get() = BackgroundMode.values().firstOrNull { it.key == d.getString("bgMode", null) }
            ?: if (d.getBoolean("bgOn", true)) BackgroundMode.ANIMATION else BackgroundMode.NONE
        set(v) { d.edit().putString("bgMode", v.key).putBoolean("bgOn", v == BackgroundMode.ANIMATION).apply(); notifyChange() }
    val backgroundOn get() = backgroundMode == BackgroundMode.ANIMATION
    var coverColors: Boolean
        get() = d.getBoolean("coverColors", false)
        set(v) { d.edit().putBoolean("coverColors", v).apply(); notifyChange() }
    var reactive: Boolean
        get() = d.getBoolean("react", false)
        set(v) { d.edit().putBoolean("react", v).apply(); notifyChange() }
    var level: Double
        get() = d.getFloat("level", 0.7f).toDouble()
        set(v) { d.edit().putFloat("level", v.toFloat()).apply(); notifyChange() }
    var lite: Boolean
        get() = d.getBoolean("lite", isLowEndDevice)
        set(v) { d.edit().putBoolean("lite", v).apply(); notifyChange() }
    var palette: STGPalette
        get() = STGPalette.values().firstOrNull { it.key == d.getString("palette", "SUNSET") } ?: STGPalette.SUNSET
        set(v) { d.edit().putString("palette", v.key).apply(); notifyChange() }
    var animation: STGAnimation
        get() = STGAnimation.values().firstOrNull { it.key == d.getString("animation", "AURORA") } ?: STGAnimation.AURORA
        set(v) { d.edit().putString("animation", v.key).apply(); notifyChange() }
}

/** Colores de la interfaz según el tema claro u oscuro. El acento no cambia entre temas. */
class Theme(val dark: Boolean) {
    companion object {
        val current get() = Theme(Settings.dark)
        val accent = hex(0xFF7A59)
        val onAccent = hex(0x0B0B0D)
    }
    val accentText get() = if (dark) accent else hex(0xB8451F)
    val base get() = if (dark) hex(0x0B0B0D) else hex(0xEEEEF2)
    val fg get() = if (dark) hex(0xF4F4F5) else hex(0x111114)
    val fg2 get() = if (dark) hex(0xB9B9C2) else hex(0x45454F)
    val fg3 get() = if (dark) hex(0x8E8E98) else hex(0x5F5F69)
    val glassTint get() = if (dark) white(0.08f) else white(0.45f)
    val glassSolid get() = if (dark) hex(0x1A1A1F, 0.86f) else hex(0xFFFFFF, 0.82f)
    val glass2 get() = if (dark) white(0.12f) else white(0.75f)
    val line get() = if (dark) white(0.14f) else black(0.10f)
    val track get() = if (dark) white(0.18f) else black(0.14f)
    /** Superficie de cristal: sin desenfoque real en Android antiguo, un relleno translúcido un poco más denso. */
    val glass get() = if (Settings.lite) glassSolid else if (dark) hex(0x1C1C22, 0.62f) else hex(0xFFFFFF, 0.62f)
}

fun formatTime(seconds: Double): String {
    if (seconds.isNaN() || seconds.isInfinite() || seconds < 0) return "0:00"
    val s = seconds.toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

val mainHandler = Handler(Looper.getMainLooper())
fun onMain(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block) }
