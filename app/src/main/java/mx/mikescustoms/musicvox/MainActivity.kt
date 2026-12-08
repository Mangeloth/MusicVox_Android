package mx.mikescustoms.musicvox

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MusicVoxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashCatcher.install(this)
        // Si hay un error pendiente de mostrar, arrancar con cuidado para no volver a caer antes de enseñarlo.
        if (CrashCatcher.pending(this) != null) { try { startAll() } catch (_: Throwable) {}; return }
        startAll()
    }

    private fun startAll() {
        Settings.init(this); AudioSettings.init(this); Loudness.init(this)
        ArtworkCache.ctx = this
        MetaSearch.init(this); CloudStore.init(this)
        MetadataStore.init(this); PlayStats.init(this); PlaylistStore.init(this); SmartStore.init(this)
        PlayerEngine.init(this)
    }
}

/** Una pantalla dentro de una pestaña (equivalente a un UIViewController dentro de un UINavigationController). */
abstract class Screen(val act: MainActivity) {
    lateinit var nav: NavStack
    var root: View? = null
    /** Si la pantalla se muestra encima de todo (ScreenOverlay), atrás en la primera pantalla cierra el overlay. */
    var overlay: Overlay? = null
    abstract fun build(): View
    open fun onShow() {}
    fun view(): View = root ?: build().also { root = it }
    val ctx get() = act
    fun push(s: Screen) = nav.push(s)
    /** Márgenes para el contenido: en tablet la pila vive dentro de la columna central. */
    /** Metida dentro de una tarjeta (Reproduciendo de tablet): sin márgenes de pantalla. */
    var embedded = false
    val padTop get() = if (embedded) 8.dp else if (overlay == null && act.tabletChrome != null) act.tabletChrome!!.contentTop else act.insetTop
    val padLeft get() = if (embedded || (overlay == null && act.tabletChrome != null)) 0 else act.insetLeft
    val padRight get() = if (embedded || (overlay == null && act.tabletChrome != null)) 0 else act.insetRight
    val padBottom get() = if (embedded) 0 else if (overlay == null && act.tabletChrome != null) act.tabletChrome!!.contentBottom else act.bottomChrome
    fun pop() { if (!nav.pop()) overlay?.let { act.dismiss(it) } }
}

/** Pila de pantallas de una pestaña, con animación de deslizamiento como en iOS. */
class NavStack(val act: MainActivity, rootScreen: Screen) {
    val host = FrameLayout(act)
    val screens = mutableListOf<Screen>()
    init { push(rootScreen, false) }

    fun push(s: Screen, animated: Boolean = true) {
        s.nav = this
        val v = s.view()
        (v.parent as? ViewGroup)?.removeView(v)
        host.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        val prev = screens.lastOrNull()?.root
        screens.add(s)
        s.onShow()
        if (animated && prev != null) {
            v.translationX = host.width.toFloat()
            v.animate().translationX(0f).setDuration(280).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            prev.animate().translationX(-host.width * 0.3f).alpha(0f).setDuration(280).withEndAction { prev.visibility = View.GONE; prev.translationX = 0f; prev.alpha = 1f }.start()
        } else prev?.visibility = View.GONE
    }

    fun pop(): Boolean {
        if (screens.size <= 1) return false
        val top = screens.removeAt(screens.size - 1)
        val v = top.root!!
        val prev = screens.last()
        prev.root?.let { p -> p.visibility = View.VISIBLE; p.translationX = -host.width * 0.3f; p.animate().translationX(0f).setDuration(260).start() }
        prev.onShow()
        v.animate().translationX(host.width.toFloat()).setDuration(260).withEndAction { host.removeView(v) }.start()
        return true
    }

    /** Cambia toda la pila por una pantalla nueva (barra lateral de tablet). */
    fun setRoot(s: Screen) {
        screens.forEach { it.root?.let { v -> host.removeView(v) } }
        screens.clear()
        push(s, false)
    }

    fun popToRoot() { while (screens.size > 1) { val s = screens.removeAt(screens.size - 1); host.removeView(s.root) }; screens[0].root?.visibility = View.VISIBLE; screens[0].onShow() }
}

class MainActivity : Activity() {
    lateinit var rootLayout: FrameLayout
    private lateinit var background: STGBackgroundView
    private lateinit var content: FrameLayout
    lateinit var tabBar: TabBar
    private lateinit var mini: MiniPlayer
    private val stacks = mutableListOf<NavStack>()
    var selected = 1; private set
    private val overlays = mutableListOf<Overlay>()
    var insetTop = 0; private set
    var insetBottom = 0; private set
    var insetLeft = 0; private set
    var insetRight = 0; private set
    private val insetListeners = mutableListOf<() -> Unit>()
    /** En tablet (ancho mínimo de 600 dp): barra lateral + contenido + panel, como en iPad. */
    var tabletChrome: TabletChrome? = null; private set
    val contentWidth get() = if (::content.isInitialized && content.width > 0) content.width else rootLayout.width
    fun notifyInsets() = insetListeners.forEach { it() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashCatcher.pending(this)?.let { CrashCatcher.show(this, it); return }
        // Pantalla completa, incluida la zona del notch.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) { window.isNavigationBarContrastEnforced = false; window.isStatusBarContrastEnforced = false }

        rootLayout = FrameLayout(this)
        background = STGBackgroundView(this)
        rootLayout.addView(background, FrameLayout.LayoutParams(MATCH, MATCH))
        content = FrameLayout(this)
        rootLayout.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        mini = MiniPlayer(this).apply { visibility = View.GONE; setOnClickListener { openNowPlaying() } }
        rootLayout.addView(mini, FrameLayout.LayoutParams(MATCH, 60.dp, Gravity.BOTTOM))
        tabBar = TabBar(this) { select(it) }
        rootLayout.addView(tabBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        setContentView(rootLayout)
        intent?.data?.let { CloudAuth.handleRedirect(it) }
        mainHandler.postDelayed({ CloudStore.autoSync() }, 4000)

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, ins ->
            val bars = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insetTop = bars.top; insetBottom = bars.bottom; insetLeft = bars.left; insetRight = bars.right
            tabBar.setPadding(insetLeft, 0, insetRight, insetBottom)
            tabletChrome?.layout() ?: layoutMini()
            insetListeners.forEach { it() }
            ins
        }

        if (resources.configuration.smallestScreenWidthDp >= 600) {
            tabBar.visibility = View.GONE
            val chrome = TabletChrome(this, content, mini)
            tabletChrome = chrome
            val stack = NavStack(this, LibraryScreen(this, 1))
            chrome.stack = stack
            stacks.add(stack)
            content.addView(stack.host, FrameLayout.LayoutParams(MATCH, MATCH))
            selected = 0
            chrome.install(rootLayout)
        } else {
            stacks.add(NavStack(this, HomeScreen(this)))
            stacks.add(NavStack(this, LibraryScreen(this)))
            stacks.add(NavStack(this, PlaylistsScreen(this)))
            stacks.add(NavStack(this, SettingsScreen(this)))
            for (s in stacks) { content.addView(s.host, FrameLayout.LayoutParams(MATCH, MATCH)); s.host.visibility = View.GONE }
            select(1)
        }

        rootLayout.listen(Events.SETTINGS) { applyTheme() }
        rootLayout.listen(Events.PLAYER) { playerChanged() }
        applyTheme()
        requestLibrary()
        intent?.getStringExtra("demo")?.let { d -> mainHandler.postDelayed({ demo(d) }, 2500) }
    }

    fun currentStack() = stacks[selected]

    fun onInsets(cb: () -> Unit) { insetListeners.add(cb); cb() }

    /** Espacio que ocupan abajo la barra de pestañas y el mini reproductor. */
    val bottomChrome get() = if (tabletChrome != null) insetBottom else tabBar.barHeight + insetBottom + if (mini.visibility == View.VISIBLE) 70.dp else 0

    private fun layoutMini() {
        val lp = mini.layoutParams as FrameLayout.LayoutParams
        lp.bottomMargin = tabBar.barHeight + insetBottom + 6.dp
        lp.leftMargin = insetLeft + 10.dp; lp.rightMargin = insetRight + 10.dp
        mini.layoutParams = lp
    }

    fun select(i: Int) {
        if (tabletChrome != null) return
        if (i == selected && stacks[i].host.visibility == View.VISIBLE) { stacks[i].popToRoot(); return }
        stacks.forEachIndexed { k, s -> s.host.visibility = if (k == i) View.VISIBLE else View.GONE }
        selected = i
        tabBar.setSelected(i)
        stacks[i].screens.lastOrNull()?.onShow()
    }

    private fun playerChanged() {
        if (tabletChrome != null) return
        val show = PlayerEngine.current != null
        if ((mini.visibility == View.VISIBLE) != show) {
            mini.visibility = if (show) View.VISIBLE else View.GONE
            insetListeners.forEach { it() }
        }
    }

    private fun applyTheme() {
        val dark = Settings.dark
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    // MARK: Pantallas encima de todo (reproductor, cola, editores)

    fun present(o: Overlay) {
        overlays.add(o)
        val v = o.view()
        rootLayout.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        v.translationY = rootLayout.height.toFloat()
        v.animate().translationY(0f).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator(2.2f)).start()
        o.onShow()
    }

    fun dismiss(o: Overlay, then: (() -> Unit)? = null) {
        if (!overlays.remove(o)) return
        val v = o.root ?: return
        v.animate().translationY(rootLayout.height.toFloat()).setDuration(260).withEndAction { rootLayout.removeView(v); o.onClose(); then?.invoke() }.start()
    }

    fun openNowPlaying() {
        if (overlays.any { it is NowPlayingScreen || it is TabletNowPlayingScreen }) return
        present(if (tabletChrome != null) TabletNowPlayingScreen(this) else NowPlayingScreen(this))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        overlays.lastOrNull()?.let { if (!it.back()) dismiss(it); return }
        if (stacks[selected].pop()) return
        if (tabletChrome == null && selected != 1) { select(1); return }
        moveTaskToBack(true)
    }

    /** En teléfono, girar a horizontal abre el carrusel de portadas; volver a vertical lo cierra (como en iPhone). */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.smallestScreenWidthDp >= 600) return
        val top = overlays.lastOrNull()
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            if (top !is CoverFlowScreen && LibraryStore.albums.isNotEmpty()) present(CoverFlowScreen(this).also { it.auto = true })
        } else if (top is CoverFlowScreen && top.auto) dismiss(top)
    }

    // MARK: Permiso para leer la música

    private fun requestLibrary() {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        val wanted = mutableListOf(perm)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        LibraryStore.hasPermission = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
        LibraryStore.reload(this)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 7)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        LibraryStore.hasPermission = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
        LibraryStore.reload(this)
    }

    fun openAppSettings() {
        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
    }

    // Resultado del selector de imágenes (portadas).
    private var imageCallback: ((android.graphics.Bitmap?) -> Unit)? = null
    fun pickImage(files: Boolean = false, cb: (android.graphics.Bitmap?) -> Unit) {
        imageCallback = cb
        val i = if (files) Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
                else Intent(Intent.ACTION_PICK).apply { type = "image/*" }
        startActivityForResult(Intent.createChooser(i, "Elegir imagen"), 41)
    }

    /** Foto con la cámara para la portada de un disco. La app de cámara guarda la foto completa en un archivo nuestro. */
    private var photoFile: java.io.File? = null
    fun takePhoto(cb: (android.graphics.Bitmap?) -> Unit) {
        imageCallback = cb
        val f = java.io.File(cacheDir, "camara/portada.jpg").apply { parentFile?.mkdirs(); delete() }
        photoFile = f
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.archivos", f)
        val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivityForResult(i, 44) } catch (_: Exception) { imageCallback = null; toast("No hay una app de cámara") }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.data?.let { CloudAuth.handleRedirect(it) }
        intent?.getStringExtra("demo")?.let { demo(it) }
    }

    /** Solo en compilaciones de prueba: abre una pantalla concreta para las capturas automáticas. */
    fun demo(what: String) {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0 || !::tabBar.isInitialized) return
        while (overlays.isNotEmpty()) { val o = overlays.removeAt(overlays.size - 1); o.root?.let { rootLayout.removeView(it) } }
        val album = LibraryStore.albums.firstOrNull()
        fun playAlbum() { album?.let { if (PlayerEngine.current == null) PlayerEngine.play(it.tracks, 0) } }
        when {
            what.startsWith("tab") -> { stacks.forEach { it.popToRoot() }; select(what.removePrefix("tab").toInt()) }
            what == "album" -> album?.let { select(1); currentStack().push(AlbumScreen(this, it)) }
            what == "now" -> { playAlbum(); openNowPlaying() }
            what == "carrusel" -> present(CoverFlowScreen(this))
            what == "carrusel_rep" -> { playAlbum(); present(CoverFlowScreen(this).also { c -> mainHandler.postDelayed({ c.showPlayer() }, 600) }) }
            what == "carrusel_libro" -> present(CoverFlowScreen(this).also { c -> mainHandler.postDelayed({ c.demoFlip() }, 900) })
            what == "audio" -> present(ScreenOverlay(this, AudioScreen(this)))
            what == "nube" -> present(ScreenOverlay(this, CloudScreen(this)))
            what == "stats" -> present(ScreenOverlay(this, StatsScreen(this)))
            what == "datos" -> album?.let { present(ScreenOverlay(this, AlbumMetadataScreen(this, it.tracks))) }
        }
    }

    /** Elegir canciones para importar (Archivos, Drive, USB…). */
    fun importMusic() {
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 43)
            toast("Da permiso para guardar y vuelve a tocar «Importar»")
            return
        }
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try { startActivityForResult(i, 42) } catch (_: Exception) { toast("No hay una app de archivos disponible") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42) {
            if (resultCode != RESULT_OK || data == null) return
            val uris = mutableListOf<android.net.Uri>()
            data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) } ?: data.data?.let { uris.add(it) }
            Importer.run(this, uris)
            return
        }
        if (requestCode == 44) {
            val cb = imageCallback; imageCallback = null
            val f = photoFile
            val bmp = if (resultCode == RESULT_OK && f != null && f.length() > 0) {
                // Reduce la foto a un tamaño de portada (las de cámara pesan mucho) y la endereza.
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.path, o)
                var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 1400) s *= 2
                val raw = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })
                val rot = try { when (androidx.exifinterface.media.ExifInterface(f.path).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f } } catch (_: Exception) { 0f }
                if (raw != null && rot != 0f) android.graphics.Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, android.graphics.Matrix().apply { postRotate(rot) }, true) else raw
            } else null
            cb?.invoke(bmp); return
        }
        if (requestCode == 41) {
            val cb = imageCallback; imageCallback = null
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null) { cb?.invoke(null); return }
            val bmp = try { contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
            cb?.invoke(bmp)
        }
    }

    override fun onStop() { super.onStop(); PlayStats.save() }
}

/** Pantalla a pantalla completa que entra desde abajo (como un modal de iOS). */
abstract class Overlay(val act: MainActivity) {
    var root: View? = null
    abstract fun build(): View
    fun view(): View = root ?: build().also { root = it }
    open fun onShow() {}
    open fun onClose() {}
    /** Devuelve true si manejó «atrás» por sí misma. */
    open fun back(): Boolean = false
    fun close() = act.dismiss(this)
}

/** Barra de pestañas translúcida. */
class TabBar(ctx: MainActivity, val onSelect: (Int) -> Unit) : LinearLayout(ctx) {
    private val items = mutableListOf<Pair<IconDrawable, TextView>>()
    val barHeight = 56.dp
    init {
        orientation = HORIZONTAL
        val titles = listOf("Inicio" to Icons.home(), "Biblioteca" to Icons.library(), "Listas" to Icons.playlists(), "Ajustes" to Icons.settings())
        titles.forEachIndexed { i, (t, ic) ->
            val col = ctx.vstack().apply { gravity = Gravity.CENTER; isClickable = true; setOnClickListener { onSelect(i) } }
            val img = android.widget.ImageView(ctx).apply { setImageDrawable(ic) }
            col.add(img, 24.dp, 24.dp, gravity = Gravity.CENTER_HORIZONTAL)
            val l = ctx.semibold(10f).apply { text = t; gravity = Gravity.CENTER }
            col.add(l, top = 3.dp)
            addView(col, LayoutParams(0, barHeight, 1f))
            items.add(ic to l)
        }
        listen(Events.SETTINGS) { refresh() }
        refresh()
    }
    private var sel = 1
    fun setSelected(i: Int) { sel = i; refresh() }
    private fun refresh() {
        val t = Theme.current
        // Casi opaca: Android no difumina lo que pasa por debajo como iOS, así que el texto de atrás se encimaría.
        setBackgroundColor(if (t.dark) hex(0x0E0E12, 0.96f) else hex(0xF4F4F7, 0.96f))
        items.forEachIndexed { i, (ic, l) -> val c = if (i == sel) t.accentText else t.fg2; ic.color = c; l.setTextColor(c) }
    }
}

/** Mini reproductor sobre la barra de pestañas. */
class MiniPlayer(ctx: MainActivity) : GlassLayout(ctx, 16f.dp) {
    private val art = ArtworkView(ctx, 8f.dp)
    private val title = ctx.semibold(14f)
    private val subtitle = ctx.label(12f)
    private val play = IconButton(ctx, Icons.play(), 40)
    private val next = IconButton(ctx, Icons.next(), 40)
    private val bar = View(ctx).apply { setBackgroundColor(Theme.accent) }

    init {
        val row = ctx.hstack(10.dp)
        row.add(art, 42.dp, 42.dp)
        val texts = ctx.vstack(1.dp)
        texts.add(title); texts.add(subtitle)
        row.add(texts, 0, WRAP, 1f)
        row.add(play, 40.dp, 40.dp); row.add(next, 40.dp, 40.dp)
        row.setPadding(10.dp, 0, 6.dp, 0)
        addView(row, LayoutParams(MATCH, MATCH))
        addView(bar, LayoutParams(0, 2.dp, Gravity.BOTTOM))
        play.onTap { PlayerEngine.togglePlay() }
        next.onTap { PlayerEngine.next() }
        isClickable = true
        listen(Events.PLAYER) { reload() }
        listen(Events.SETTINGS) { reload() }
        reload()
        listen(Events.TICK) { progress() }
    }

    private fun reload() {
        val p = PlayerEngine; val t = Theme.current
        title.text = p.current?.title
        subtitle.text = p.current?.let { "${it.artist} · ${it.album}" }
        title.setTextColor(t.fg); subtitle.setTextColor(t.fg2)
        // Casi opaco: flota encima de las listas y Android no difumina lo de atrás.
        background = roundRect(if (t.dark) hex(0x1C1C22, 0.97f) else hex(0xFFFFFF, 0.97f), radius, t.line, maxOf(1, (0.5f.dp).toInt()))
        play.tint = t.fg; next.tint = t.fg
        play.iconDrawable = if (p.isPlaying) Icons.pause() else Icons.play()
        art.load(p.current, 120, p.current?.album ?: "♪")
        progress()
    }

    private fun progress() {
        val p = PlayerEngine
        val f = if (p.duration > 0) (p.currentTime / p.duration).toFloat().coerceIn(0f, 1f) else 0f
        val lp = bar.layoutParams; lp.width = (width * f).toInt(); bar.layoutParams = lp
    }
}
