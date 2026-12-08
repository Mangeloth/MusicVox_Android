package mx.mikescustoms.musicvox

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

private val cloudUi = Executors.newCachedThreadPool()

/** Botón «Dejar sin conexión» para listas con canciones de la nube (álbum, listas). Null si no hay ninguna. */
fun offlineButton(act: MainActivity, tracks: () -> List<Track>): PillButton? {
    if (tracks().none { it.isCloud }) return null
    val b = PillButton(act, "")
    fun refresh() {
        val c = tracks().filter { it.isCloud }
        val all = c.isNotEmpty() && c.all { CloudStore.isPinned(it.id) }
        val ready = c.count { CloudStore.isPinned(it.id) && !it.isRemote }
        b.text = if (all) (if (ready < c.size) "Bajando sin conexión… $ready de ${c.size}" else "✓ Sin conexión · quitar") else "Dejar sin conexión (${c.size})"
        b.isOn = all
    }
    b.setOnClickListener {
        val c = tracks().filter { it.isCloud }
        if (c.isNotEmpty() && c.all { CloudStore.isPinned(it.id) }) CloudStore.unpin(c) else CloudStore.pin(c)
        refresh()
    }
    b.listen(CloudStore.CHANGED) { refresh() }
    refresh()
    return b
}

/** Ajustes › Música en la nube. */
class CloudScreen(act: MainActivity) : FormScreen(act) {
    override val title = "Música en la nube"
    private val openKeys = HashSet<CloudKind>()
    private val body by lazy { act.vstack(14.dp) }
    private var editing = false

    override fun fill() {
        col.add(body)
        body.listen(CloudStore.CHANGED) { if (!editing) rebuild() }
        rebuild()
    }

    override fun applyTheme() { super.applyTheme(); if (body.childCount > 0) rebuild() }

    private fun text(t: String, size: Float, color: Int, semibold: Boolean = false, lines: Int = 20): TextView =
        (if (semibold) act.semibold(size, lines) else act.label(size, false, lines)).apply { text = t; setTextColor(color) }

    private fun sectionLabel(t: String) = act.semibold(13f).apply { text = t.uppercase(); setTextColor(Theme.current.fg2) }

    private fun glass(content: View, pad: Int = 12.dp) = GlassLayout(act).apply { content.setPadding(14.dp, pad, 14.dp, pad); addView(content) }

    private fun grid(items: List<View>, columns: Int): LinearLayout {
        val g = act.vstack(8.dp)
        items.chunked(columns).forEach { row ->
            val r = act.hstack(8.dp)
            row.forEach { r.add(it, 0, 40.dp, 1f) }
            repeat(columns - row.size) { r.add(View(act), 0, 40.dp, 1f) }
            g.add(r)
        }
        return g
    }

    private fun rebuild() {
        val th = Theme.current
        body.removeAllViews()
        body.add(text("Conecta una carpeta de música. Las canciones aparecen en tu biblioteca con una nube ☁︎; al tocar una se descarga en segundos y suena con el ecualizador y todo lo demás.", 13f, th.fg2))

        // Cuentas conectadas
        if (CloudStore.accounts.isNotEmpty()) {
            body.add(sectionLabel("Cuentas conectadas"), top = 8.dp)
            CloudStore.accounts.forEach { body.add(accountCard(it)) }
        }

        // Agregar
        body.add(sectionLabel("Agregar cuenta"), top = 8.dp)
        body.add(grid(CloudKind.values().map { k -> PillButton(act, k.title, 40).apply { setOnClickListener { connect(k) } } }, 2))
        body.add(text("WebDAV sirve para Nextcloud, ownCloud, discos en red (Synology, QNAP…), Box y otros: solo pide dirección, usuario y contraseña.", 12f, th.fg3))

        // Espacio
        body.add(sectionLabel("Espacio en el equipo"), top = 8.dp)
        body.add(spaceCard())

        // Claves
        body.add(sectionLabel("Claves de cada servicio"), top = 8.dp)
        body.add(text("Dropbox, Google y Microsoft piden que cada app tenga su propio registro (gratis, se hace una sola vez). Así tus datos van directo de tu nube a tu teléfono, sin servidores de por medio. Si ya las sacaste para el iPhone, Dropbox y OneDrive usan las mismas.", 12f, th.fg3))
        body.add(keyCard(CloudKind.DROPBOX, listOf(
            "Entra a dropbox.com/developers/apps › «Create app».",
            "Elige «Scoped access» y «Full Dropbox»; ponle cualquier nombre.",
            "Pestaña «Permissions»: marca files.metadata.read y files.content.read › «Submit».",
            "Pestaña «Settings», en «Redirect URIs» agrega:  musicvox://dropbox",
            "Copia la «App key» y pégala aquí."
        ), "https://www.dropbox.com/developers/apps", "App key"))
        body.add(keyCard(CloudKind.GDRIVE, listOf(
            "Entra a console.cloud.google.com y crea un proyecto (o usa el del iPhone).",
            "Busca «Google Drive API» y dale «Habilitar».",
            "En «Google Auth Platform»: tipo «Externo», tu nombre y correo; en «Público» agrégate como usuario de prueba.",
            "En «Clientes» › «Crear cliente» › tipo «App de escritorio» (en Android, Google pide este tipo).",
            "Copia el «ID de cliente» y el «Secreto del cliente» y pégalos aquí.",
            "Importante: en «Público» toca «Publicar app». Si se queda «en prueba», Google te pide volver a entrar cada 7 días. Al iniciar sesión saldrá «app no verificada»: toca «Avanzado › Ir a MusicVox»; es normal para apps personales."
        ), "https://console.cloud.google.com/apis/library/drive.googleapis.com", "Client ID (…apps.googleusercontent.com)"))
        body.add(keyCard(CloudKind.ONEDRIVE, listOf(
            "Entra a portal.azure.com › «Registros de aplicaciones» › «Nuevo registro».",
            "Tipo de cuenta: «Solo cuentas personales de Microsoft».",
            "URI de redirección: plataforma «Cliente público/nativo (móvil y escritorio)» con  musicvox://onedrive",
            "«Registrar» y copia el «Id. de aplicación (cliente)»; pégalo aquí."
        ), "https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade", "Application (client) ID"))
    }

    // MARK: Tarjetas

    private fun accountCard(a: CloudAccount): View {
        val th = Theme.current
        val v = act.vstack(3.dp)
        v.add(text(a.kind.title, 16f, th.fg, true, 1))
        v.add(text(a.label, 12f, th.fg2, lines = 1))
        v.add(text(if (a.rootName.isEmpty()) "Carpeta: aún no eliges (toca «Carpeta»)" else "Carpeta: ${a.rootName}", 13f, th.fg))
        var info = "${a.count} canciones"
        if (a.lastSync > 0) info += " · revisada " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale("es", "MX")).format(Date(a.lastSync))
        v.add(text(info, 12f, th.fg3))
        CloudStore.status[a.id]?.let { v.add(text(it, 12f, th.accentText, true)) }
        val busy = a.id in CloudStore.syncing
        val sync = PillButton(act, if (busy) "Revisando…" else "Sincronizar", 34).apply {
            isOn = true
            setOnClickListener { if (a.id !in CloudStore.syncing) { if (a.rootName.isEmpty()) pickFolder(a) else CloudStore.sync(a.id) } }
        }
        val folder = PillButton(act, "Carpeta", 34).apply { setOnClickListener { pickFolder(a) } }
        val remove = PillButton(act, "Quitar", 34).apply { setOnClickListener { confirmRemove(a) } }
        val row = act.hstack(8.dp)
        listOf(sync, folder, remove).forEach { row.add(it, 0, 34.dp, 1f) }
        v.add(row, top = 8.dp)
        return glass(v)
    }

    private fun spaceCard(): View {
        val th = Theme.current
        val (cache, off, offCount) = CloudStore.cacheUsage()
        fun fmt(b: Long) = Formatter.formatShortFileSize(act, b)
        val v = act.vstack(4.dp)
        v.add(text("Caché: ${fmt(cache)} de ${fmt((CloudStore.cacheLimitGB * 1_073_741_824).toLong())}", 15f, th.fg, true))
        v.add(text("Sin conexión: $offCount canciones · ${fmt(off)}. Esas no se borran solas.", 12f, th.fg2))
        CloudStore.offlineProgress?.let { (d, t) -> v.add(text("Bajando para sin conexión: $d de $t…", 12f, th.accentText, true)) }
        v.add(text("Límite del caché (lo escuchado hace más tiempo se borra primero):", 12f, th.fg3))
        v.add(grid(listOf(0.5, 1.0, 2.0, 5.0, 10.0, 20.0).map { gb ->
            PillButton(act, if (gb < 1) "500 MB" else "${gb.toInt()} GB", 32).apply {
                isOn = Math.abs(CloudStore.cacheLimitGB - gb) < 0.01
                setOnClickListener { CloudStore.cacheLimitGB = gb }
            }
        }, 3), top = 4.dp)
        val row = act.hstack(8.dp)
        row.add(PillButton(act, "Vaciar caché", 34).apply { setOnClickListener { CloudStore.clearCache(); act.toast("Caché vacío. Lo sin conexión se queda.") } }, 0, 34.dp, 1f)
        row.add(PillButton(act, "Quitar sin conexión", 34).apply { setOnClickListener { CloudStore.unpinAll(); act.toast("Ya nada está fijo; pasó al caché normal.") } }, 0, 34.dp, 1f)
        v.add(row, top = 8.dp)
        return glass(v)
    }

    private fun field(value: String, hint: String, save: (String) -> Unit): EditText {
        val th = Theme.current
        return EditText(act).apply {
            setText(value); this.hint = hint; setSingleLine(); textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(th.fg); setHintTextColor(th.fg3); background = roundRect(th.glass2, 9f.dp, th.line, 1); setPadding(10.dp, 0, 10.dp, 0)
            setOnFocusChangeListener { _, f -> editing = f }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { save(s.toString()) }
            })
        }
    }

    private fun keyCard(k: CloudKind, steps: List<String>, link: String, hint: String): View {
        val th = Theme.current
        val has = CloudKeys.ready(k)
        val v = act.vstack(8.dp)
        val head = act.hstack()
        head.add(text("${k.title}  ${if (has) "✓ clave lista" else "· falta clave"}", 15f, th.fg, true, 1), 0, WRAP, 1f)
        head.add(text(if (k in openKeys) "▾" else "▸", 15f, th.fg3, lines = 1), WRAP, WRAP)
        head.setPadding(0, 4.dp, 0, 4.dp)
        head.setOnClickListener { if (!openKeys.remove(k)) openKeys.add(k); editing = false; rebuild() }
        v.add(head)
        if (k in openKeys || !has) {
            steps.forEachIndexed { i, s -> v.add(text("${i + 1}. $s", 12f, th.fg2)) }
            v.add(field(CloudKeys.key(k), hint) { t -> when (k) { CloudKind.DROPBOX -> CloudKeys.dropbox = t; CloudKind.GDRIVE -> CloudKeys.google = t; CloudKind.ONEDRIVE -> CloudKeys.microsoft = t; else -> {} } }, MATCH, 38.dp)
            if (k == CloudKind.GDRIVE) v.add(field(CloudKeys.googleSecret, "Secreto del cliente") { CloudKeys.googleSecret = it }, MATCH, 38.dp)
            v.add(text("Abrir la página ›", 13f, th.accentText, true, 1).apply {
                setPadding(0, 4.dp, 0, 4.dp)
                setOnClickListener { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
            })
        }
        return glass(v, 10.dp)
    }

    // MARK: Conectar

    private fun connect(k: CloudKind) {
        if (k == CloudKind.WEBDAV) { connectWebDAV(); return }
        if (!CloudKeys.ready(k)) {
            openKeys.add(k); editing = false; rebuild()
            act.toast("Primero pega la clave de ${k.title} abajo, en «Claves de cada servicio». Ahí vienen los pasos.")
            return
        }
        CloudAuth.signIn(act, k) { secret, error ->
            if (secret == null) { if (error != null) act.toast("No se pudo conectar: $error"); return@signIn }
            val acc = CloudAccount(UUID.randomUUID().toString(), k, k.title)
            CloudStore.add(acc, secret)
            cloudUi.execute {
                CloudClient(acc).whoAmI()?.let { name -> onMain { CloudStore.account(acc.id)?.let { it.label = name; CloudStore.update(it) } } }
            }
            pickFolder(acc)
        }
    }

    private fun connectWebDAV() {
        val th = Theme.current
        val box = act.vstack(8.dp).apply { setPadding(20.dp, 8.dp, 20.dp, 0) }
        fun f(hint: String, type: Int) = EditText(act).apply { this.hint = hint; setSingleLine(); inputType = type; textSize = 15f }
        val url = f("https://servidor/remote.php/dav/files/usuario/", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val user = f("Usuario", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val pass = f("Contraseña", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        box.add(url); box.add(user); box.add(pass)
        android.app.AlertDialog.Builder(act, if (th.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle("WebDAV")
            .setMessage("Dirección del servidor (en Nextcloud: Ajustes de Archivos › WebDAV), tu usuario y contraseña. En Nextcloud usa una «contraseña de aplicación».")
            .setView(box)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Conectar") { _, _ ->
                var u = url.text.toString().trim()
                if (u.isNotEmpty() && !u.startsWith("http")) u = "https://$u"
                if (!u.endsWith("/")) u += "/"
                val host = Uri.parse(u).host
                if (u.length < 10 || host == null) { act.toast("Esa dirección no es válida."); return@setPositiveButton }
                val name = user.text.toString()
                val acc = CloudAccount(UUID.randomUUID().toString(), CloudKind.WEBDAV, "$name · $host", serverUrl = u, user = name)
                CloudStore.add(acc, CloudSecret(password = pass.text.toString()))
                cloudUi.execute {
                    val err = try { CloudClient(acc).list(""); null } catch (e: Exception) { e.message ?: "error" }
                    onMain {
                        if (err == null) pickFolder(acc)
                        else { CloudStore.remove(acc.id); act.toast("No se pudo entrar: $err") }
                    }
                }
            }.show()
    }

    private fun pickFolder(a: CloudAccount) {
        push(CloudFolderScreen(act, a, "", "", a.kind.title) { id, name ->
            CloudStore.account(a.id)?.let { acc ->
                acc.rootId = id; acc.rootName = name
                CloudStore.update(acc)
                while (nav.screens.lastOrNull() !== this && nav.screens.size > 1) nav.screens.last().pop()
                CloudStore.sync(acc.id)
                act.toast("Leyendo la carpeta «$name». Las canciones van apareciendo en tu biblioteca.")
            }
        })
    }

    private fun confirmRemove(a: CloudAccount) {
        act.confirm("Quitar ${a.kind.title}", "Sus canciones salen de tu biblioteca y se borran las descargas. En tu nube no se toca nada.", "Quitar") { CloudStore.remove(a.id) }
    }
}

/** Elegir la carpeta de música de una cuenta. */
class CloudFolderScreen(act: MainActivity, private val account: CloudAccount, private val folderId: String, private val path: String,
                        private val name: String, private val onPick: (String, String) -> Unit) : FormScreen(act) {
    override val title get() = name
    private val status = act.label(13f, false, 4)
    private val list = act.vstack()
    private val listCard by lazy { card(list, 2.dp) }

    override fun fill() {
        col.add(note("Entra a la carpeta donde guardas tu música y toca «Usar esta carpeta». También se leen las subcarpetas.").apply { themed { setTextColor(Theme.current.fg2) } })
        col.add(PillButton(act, "Usar esta carpeta", 42).apply { isOn = true; setOnClickListener { onPick(folderId, if (path.isEmpty()) "Toda la cuenta" else path) } }, MATCH, 42.dp)
        themed { status.setTextColor(Theme.current.fg3) }
        status.text = "Cargando…"
        col.add(status)
        listCard.visibility = View.GONE
        col.add(listCard)
        cloudUi.execute {
            val res = try { Result.success(CloudClient(account).list(folderId, path)) } catch (e: Exception) { Result.failure(e) }
            onMain { show(res) }
        }
    }

    private fun show(res: Result<List<CloudEntry>>) {
        val items = res.getOrElse { status.text = "No se pudo abrir: " + (it.message ?: "error"); return }
        val folders = items.filter { it.isFolder }.sortedBy { it.name.lowercase() }
        val audio = items.count { !it.isFolder && it.name.substringAfterLast('.', "").lowercase() in CloudStore.audioExtensions }
        status.text = "${folders.size} carpetas · $audio canciones aquí mismo"
        listCard.visibility = if (folders.isEmpty()) View.GONE else View.VISIBLE
        val views = folders.map { f ->
            val childPath = if (account.kind == CloudKind.DROPBOX) f.id else if (path.isEmpty()) f.name else "$path/${f.name}"
            menuRow("📁︎ " + f.name, "") { push(CloudFolderScreen(act, account, f.id, childPath, f.name, onPick)) }
        }
        list.removeAllViews()
        list.add(divided(*views.toTypedArray()))
    }
}
