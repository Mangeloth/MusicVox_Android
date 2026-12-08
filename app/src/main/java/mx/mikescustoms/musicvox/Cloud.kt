package mx.mikescustoms.musicvox

// Música en la nube: Dropbox, Google Drive, OneDrive y WebDAV (Nextcloud, discos en red…)
//
// Igual que en iPhone: MusicVox guarda solo la lista de tus canciones en la nube. Al tocar una se
// descarga (unos segundos) y suena con todo el motor de audio. Quedan en un caché con límite de
// espacio, o fijas «sin conexión» si las marcas.

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class CloudKind(val title: String) {
    DROPBOX("Dropbox"), GDRIVE("Google Drive"), ONEDRIVE("OneDrive"), WEBDAV("WebDAV");
    val usesOAuth get() = this != WEBDAV
}

class CloudAccount(
    val id: String, val kind: CloudKind, var label: String, var rootId: String = "", var rootName: String = "",
    val serverUrl: String? = null, val user: String? = null, var lastSync: Long = 0, var count: Int = 0
) {
    fun json() = JSONObject().apply {
        put("id", id); put("kind", kind.name); put("label", label); put("rootId", rootId); put("rootName", rootName)
        serverUrl?.let { put("serverUrl", it) }; user?.let { put("user", it) }; put("lastSync", lastSync); put("count", count)
    }
    companion object {
        fun from(o: JSONObject) = CloudAccount(o.getString("id"), CloudKind.valueOf(o.getString("kind")), o.optString("label"), o.optString("rootId"),
            o.optString("rootName"), o.optStr("serverUrl"), o.optStr("user"), o.optLong("lastSync"), o.optInt("count"))
    }
}

/** Un archivo de audio en la nube, con lo que sabemos de él. */
class CloudFile(
    val account: String, val fileId: String, var path: String, var name: String, val size: Long, val modified: Long,
    var title: String? = null, var artist: String? = null, var album: String? = null, var albumArtist: String? = null,
    var genre: String? = null, var year: Int? = null, var track: Int? = null, var duration: Double? = null, var art: String? = null
) {
    val trackId get() = "c:$account:$fileId"
    val ext get() = name.substringAfterLast('.', "").lowercase()
    fun json() = JSONObject().apply {
        put("account", account); put("fileId", fileId); put("path", path); put("name", name); put("size", size); put("modified", modified)
        title?.let { put("title", it) }; artist?.let { put("artist", it) }; album?.let { put("album", it) }; albumArtist?.let { put("albumArtist", it) }
        genre?.let { put("genre", it) }; year?.let { put("year", it) }; track?.let { put("track", it) }; duration?.let { put("duration", it) }; art?.let { put("art", it) }
    }
    companion object {
        fun from(o: JSONObject) = CloudFile(o.getString("account"), o.getString("fileId"), o.optString("path"), o.optString("name"), o.optLong("size"), o.optLong("modified"),
            o.optStr("title"), o.optStr("artist"), o.optStr("album"), o.optStr("albumArtist"), o.optStr("genre"),
            if (o.has("year")) o.getInt("year") else null, if (o.has("track")) o.getInt("track") else null,
            if (o.has("duration")) o.getDouble("duration") else null, o.optStr("art"))
    }
}

class CloudEntry(val id: String, val name: String, val isFolder: Boolean, val size: Long, val modified: Long, val path: String)

class CloudSecret(var access: String? = null, var refresh: String? = null, var expiry: Long = 0, var password: String? = null) {
    fun json() = JSONObject().apply { access?.let { put("access", it) }; refresh?.let { put("refresh", it) }; put("expiry", expiry); password?.let { put("password", it) } }
    companion object { fun from(o: JSONObject) = CloudSecret(o.optStr("access"), o.optStr("refresh"), o.optLong("expiry"), o.optStr("password")) }
}

class CloudError(message: String, val isAuth: Boolean = false, val code: Int = 0) : Exception(message) {
    companion object {
        fun auth() = CloudError("Hay que volver a iniciar sesión.", isAuth = true)
        fun http(c: Int) = CloudError(if (c == 401 || c == 403) "El servicio rechazó el acceso ($c)." else "El servidor respondió $c.", code = c)
        fun parse() = CloudError("Respuesta inesperada del servicio.")
    }
}

// MARK: Claves de cada servicio (las registra el usuario, gratis)

object CloudKeys {
    private val p get() = CloudStore.prefs
    var dropbox: String get() = p.getString("cloudKeyDropbox", "") ?: ""; set(v) { p.edit().putString("cloudKeyDropbox", v.trim()).apply() }
    var google: String get() = p.getString("cloudKeyGoogle", "") ?: ""; set(v) { p.edit().putString("cloudKeyGoogle", v.trim()).apply() }
    /** Google pide el «secreto» a los clientes de escritorio (en Android se usa ese tipo de cliente). */
    var googleSecret: String get() = p.getString("cloudKeyGoogleSecret", "") ?: ""; set(v) { p.edit().putString("cloudKeyGoogleSecret", v.trim()).apply() }
    var microsoft: String get() = p.getString("cloudKeyMicrosoft", "") ?: ""; set(v) { p.edit().putString("cloudKeyMicrosoft", v.trim()).apply() }
    fun key(k: CloudKind) = when (k) { CloudKind.DROPBOX -> dropbox; CloudKind.GDRIVE -> google; CloudKind.ONEDRIVE -> microsoft; CloudKind.WEBDAV -> "" }
    fun ready(k: CloudKind) = key(k).isNotEmpty() && (k != CloudKind.GDRIVE || googleSecret.isNotEmpty())
}

// MARK: Red

object Net {
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", "MusicVox/1.4 (Android)").build()) }.build()

    fun form(params: Map<String, String>) = FormBody.Builder().apply { params.forEach { (k, v) -> add(k, v) } }.build()

    fun bytes(r: Request): ByteArray = client.newCall(r).execute().use { resp ->
        if (!resp.isSuccessful && resp.code != 207) throw CloudError.http(resp.code)
        resp.body?.bytes() ?: ByteArray(0)
    }

    fun json(r: Request): JSONObject = try { JSONObject(String(bytes(r))) } catch (e: CloudError) { throw e } catch (_: Exception) { throw CloudError.parse() }
}

private fun parseIso(s: String?): Long = try { if (s.isNullOrEmpty()) 0 else Instant.parse(s).toEpochMilli() } catch (_: Exception) { 0 }
private fun parseRfc1123(s: String?): Long = try { if (s.isNullOrEmpty()) 0 else ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() } catch (_: Exception) { 0 }
private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
private fun JSONObject.list(k: String) = optJSONArray(k)?.let { a -> List(a.length()) { a.optJSONObject(it) }.filterNotNull() } ?: emptyList()

// MARK: Inicio de sesión (OAuth con PKCE, sin secretos dentro de la app)

object CloudAuth {
    private class Pending(val kind: CloudKind, val verifier: String, val redirect: String, val cb: (CloudSecret?, String?) -> Unit)
    private var pending: Pending? = null
    private val work = Executors.newCachedThreadPool()

    private fun random(n: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val r = SecureRandom()
        return String(CharArray(n) { chars[r.nextInt(chars.length)] })
    }
    private fun challenge(v: String) = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(v.toByteArray()), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    fun tokenUrl(k: CloudKind) = when (k) {
        CloudKind.DROPBOX -> "https://api.dropboxapi.com/oauth2/token"
        CloudKind.GDRIVE -> "https://oauth2.googleapis.com/token"
        else -> "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
    }

    /** Abre la página del servicio para que el usuario dé permiso. `cb` recibe los permisos o un mensaje de error (null = cancelado). */
    fun signIn(act: MainActivity, k: CloudKind, cb: (CloudSecret?, String?) -> Unit) {
        val verifier = random(64)
        if (k == CloudKind.GDRIVE) {
            // Google ya no deja a las apps de Android usar direcciones propias: recibimos la respuesta en el propio teléfono.
            val server = try { ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) } catch (e: Exception) { cb(null, "No se pudo preparar el inicio de sesión."); return }
            val redirect = "http://127.0.0.1:${server.localPort}"
            pending = Pending(k, verifier, redirect, cb)
            work.execute { listenLoopback(server) }
            open(act, k, redirect, verifier)
        } else {
            val redirect = if (k == CloudKind.DROPBOX) "musicvox://dropbox" else "musicvox://onedrive"
            pending = Pending(k, verifier, redirect, cb)
            open(act, k, redirect, verifier)
        }
    }

    private fun open(act: MainActivity, k: CloudKind, redirect: String, verifier: String) {
        val q = linkedMapOf("client_id" to CloudKeys.key(k), "response_type" to "code", "redirect_uri" to redirect,
            "code_challenge" to challenge(verifier), "code_challenge_method" to "S256")
        val base = when (k) {
            CloudKind.DROPBOX -> { q["token_access_type"] = "offline"; "https://www.dropbox.com/oauth2/authorize" }
            CloudKind.GDRIVE -> { q["scope"] = "https://www.googleapis.com/auth/drive.readonly"; q["access_type"] = "offline"; q["prompt"] = "consent"; "https://accounts.google.com/o/oauth2/v2/auth" }
            else -> { q["scope"] = "Files.Read User.Read offline_access"; "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize" }
        }
        val url = base + "?" + q.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
        try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { pending = null; act.toast("No hay navegador para iniciar sesión.") }
    }

    /** Respuesta de Dropbox u OneDrive (musicvox://…). Devuelve true si era para nosotros. */
    fun handleRedirect(uri: Uri): Boolean {
        val p = pending ?: return false
        if (uri.scheme != "musicvox" || p.kind == CloudKind.GDRIVE) return false
        val code = uri.getQueryParameter("code")
        if (code == null) {
            pending = null
            val msg = uri.getQueryParameter("error_description") ?: uri.getQueryParameter("error")
            p.cb(null, msg)
            return true
        }
        work.execute { exchange(p, code) }
        return true
    }

    private fun listenLoopback(server: ServerSocket) {
        try {
            server.soTimeout = 5 * 60_000
            server.accept().use { s ->
                val line = s.getInputStream().bufferedReader().readLine() ?: ""
                val query = line.substringAfter("?", "").substringBefore(" ")
                val params = query.split("&").mapNotNull { kv -> kv.split("=", limit = 2).takeIf { it.size == 2 }?.let { URLDecoder.decode(it[0], "UTF-8") to URLDecoder.decode(it[1], "UTF-8") } }.toMap()
                val html = "<html><head><meta name='viewport' content='width=device-width'><meta charset='utf-8'></head><body style='font-family:sans-serif;background:#0B0B0D;color:#fff;text-align:center;padding:40px'>" +
                    "<h2>Listo</h2><p>Ya puedes volver a MusicVox.</p><p><a style='color:#FF7A59;font-size:20px' href='musicvox://google'>Volver a MusicVox</a></p></body></html>"
                val body = html.toByteArray()
                s.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                }
                val p = pending ?: return
                val code = params["code"]
                if (code == null) { pending = null; onMain { p.cb(null, params["error_description"] ?: params["error"]) }; return }
                exchange(p, code)
            }
        } catch (_: Exception) {
            pending?.let { p -> if (p.kind == CloudKind.GDRIVE) { pending = null; onMain { p.cb(null, null) } } }
        } finally { try { server.close() } catch (_: Exception) {} }
    }

    private fun exchange(p: Pending, code: String) {
        pending = null
        val params = mutableMapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to p.redirect,
            "client_id" to CloudKeys.key(p.kind), "code_verifier" to p.verifier)
        if (p.kind == CloudKind.ONEDRIVE) params["scope"] = "Files.Read User.Read offline_access"
        if (p.kind == CloudKind.GDRIVE && CloudKeys.googleSecret.isNotEmpty()) params["client_secret"] = CloudKeys.googleSecret
        try {
            val o = Net.json(Request.Builder().url(tokenUrl(p.kind)).post(Net.form(params)).build())
            val access = o.optStr("access_token") ?: throw CloudError.parse()
            val exp = o.optLong("expires_in", 3600)
            val s = CloudSecret(access, o.optStr("refresh_token"), System.currentTimeMillis() + (exp - 60) * 1000)
            onMain { p.cb(s, null) }
        } catch (e: Exception) { onMain { p.cb(null, e.message ?: "Error") } }
    }
}

// MARK: Cliente de cada servicio (llamadas bloqueantes: usar fuera del hilo principal)

class CloudClient(val account: CloudAccount) {
    private var secret = CloudStore.secret(account.id) ?: CloudSecret()

    /** Permiso de acceso vigente (lo renueva si venció). */
    @Synchronized fun token(): String {
        if (account.kind == CloudKind.WEBDAV) return ""
        val s = secret
        s.access?.let { if (s.expiry > System.currentTimeMillis()) return it }
        val refresh = s.refresh ?: throw CloudError.auth()
        val params = mutableMapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to CloudKeys.key(account.kind))
        if (account.kind == CloudKind.ONEDRIVE) params["scope"] = "Files.Read User.Read offline_access"
        if (account.kind == CloudKind.GDRIVE && CloudKeys.googleSecret.isNotEmpty()) params["client_secret"] = CloudKeys.googleSecret
        val o = try { Net.json(Request.Builder().url(CloudAuth.tokenUrl(account.kind)).post(Net.form(params)).build()) }
                catch (e: CloudError) { if (e.code == 400 || e.code == 401) throw CloudError.auth() else throw e }
        val access = o.optStr("access_token") ?: throw CloudError.auth()
        s.access = access
        s.expiry = System.currentTimeMillis() + (o.optLong("expires_in", 3600) - 60) * 1000
        o.optStr("refresh_token")?.let { s.refresh = it }
        CloudStore.saveSecret(s, account.id)
        return access
    }

    private fun authorized(b: Request.Builder): Request {
        if (account.kind == CloudKind.WEBDAV) {
            val raw = "${account.user ?: ""}:${secret.password ?: ""}"
            b.header("Authorization", "Basic " + Base64.encodeToString(raw.toByteArray(), Base64.NO_WRAP))
        } else b.header("Authorization", "Bearer " + token())
        return b.build()
    }

    private fun json(b: Request.Builder) = Net.json(authorized(b))
    private fun jsonBody(o: JSONObject) = o.toString().toRequestBody("application/json".toMediaType())

    /** Nombre de la cuenta (correo) para mostrarlo. */
    fun whoAmI(): String? = try {
        when (account.kind) {
            CloudKind.DROPBOX -> json(Request.Builder().url("https://api.dropboxapi.com/2/users/get_current_account").post("null".toRequestBody("application/json".toMediaType()))).optStr("email")
            CloudKind.GDRIVE -> json(Request.Builder().url("https://www.googleapis.com/drive/v3/about?fields=user")).optJSONObject("user")?.optStr("emailAddress")
            CloudKind.ONEDRIVE -> json(Request.Builder().url("https://graph.microsoft.com/v1.0/me")).let { it.optStr("userPrincipalName") ?: it.optStr("mail") }
            CloudKind.WEBDAV -> account.user
        }
    } catch (_: Exception) { null }

    /** Contenido de una carpeta. `folder` vacío = raíz. */
    fun list(folder: String, parentPath: String = ""): List<CloudEntry> = when (account.kind) {
        CloudKind.DROPBOX -> dropboxList(folder, false)
        CloudKind.GDRIVE -> driveList(folder.ifEmpty { "root" }, parentPath)
        CloudKind.ONEDRIVE -> {
            val base = if (folder.isEmpty()) "https://graph.microsoft.com/v1.0/me/drive/root/children" else "https://graph.microsoft.com/v1.0/me/drive/items/$folder/children"
            oneDriveList("$base?\$top=500&\$select=id,name,size,file,folder,lastModifiedDateTime", parentPath)
        }
        CloudKind.WEBDAV -> webdavList(folder)
    }

    // Dropbox
    fun dropboxList(path: String, recursive: Boolean): List<CloudEntry> {
        val out = mutableListOf<CloudEntry>()
        var o = json(Request.Builder().url("https://api.dropboxapi.com/2/files/list_folder")
            .post(jsonBody(JSONObject().put("path", path).put("recursive", recursive).put("limit", 2000))))
        while (true) {
            for (e in o.list("entries")) {
                val tag = e.optString(".tag")
                if (tag != "file" && tag != "folder") continue
                val name = e.optStr("name") ?: continue
                val display = e.optStr("path_display") ?: name
                var rel = display
                if (path.isNotEmpty() && display.lowercase().startsWith(path.lowercase())) rel = display.substring(path.length)
                rel = rel.removePrefix("/")
                out.add(CloudEntry(if (tag == "folder") display else (e.optStr("id") ?: display), name, tag == "folder", e.optLong("size"), parseIso(e.optStr("server_modified")), rel))
            }
            if (!o.optBoolean("has_more")) break
            val cursor = o.optStr("cursor") ?: break
            o = json(Request.Builder().url("https://api.dropboxapi.com/2/files/list_folder/continue").post(jsonBody(JSONObject().put("cursor", cursor))))
        }
        return out
    }

    // Google Drive
    private fun driveList(id: String, parentPath: String): List<CloudEntry> {
        val out = mutableListOf<CloudEntry>()
        var page: String? = null
        do {
            var url = "https://www.googleapis.com/drive/v3/files?q=" + enc("'$id' in parents and trashed=false") +
                "&fields=" + enc("nextPageToken,files(id,name,mimeType,size,modifiedTime)") + "&pageSize=1000"
            page?.let { url += "&pageToken=" + enc(it) }
            val o = json(Request.Builder().url(url))
            for (f in o.list("files")) {
                val fid = f.optStr("id") ?: continue; val name = f.optStr("name") ?: continue
                out.add(CloudEntry(fid, name, f.optString("mimeType") == "application/vnd.google-apps.folder", f.optString("size").toLongOrNull() ?: 0,
                    parseIso(f.optStr("modifiedTime")), if (parentPath.isEmpty()) name else "$parentPath/$name"))
            }
            page = o.optStr("nextPageToken")
        } while (page != null)
        return out
    }

    // OneDrive
    private fun oneDriveList(start: String, parentPath: String): List<CloudEntry> {
        val out = mutableListOf<CloudEntry>()
        var url: String? = start
        while (url != null) {
            val o = json(Request.Builder().url(url))
            for (f in o.list("value")) {
                val fid = f.optStr("id") ?: continue; val name = f.optStr("name") ?: continue
                out.add(CloudEntry(fid, name, f.has("folder"), f.optLong("size"), parseIso(f.optStr("lastModifiedDateTime")), if (parentPath.isEmpty()) name else "$parentPath/$name"))
            }
            url = o.optStr("@odata.nextLink")
        }
        return out
    }

    // WebDAV
    private val webdavBase get() = account.serverUrl?.let { Uri.parse(it) }
    private fun webdavUrl(path: String): String? {
        val base = account.serverUrl ?: return null
        if (path.startsWith("http")) return path
        if (path.startsWith("/")) { val b = Uri.parse(base); return "${b.scheme}://${b.encodedAuthority}$path" }
        return base
    }

    private fun webdavList(folder: String): List<CloudEntry> {
        val url = webdavUrl(folder) ?: throw CloudError("Dirección inválida.")
        val body = "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"
        val req = authorized(Request.Builder().url(url).method("PROPFIND", body.toRequestBody("application/xml".toMediaType())).header("Depth", "1"))
        val items = WebDAVParser.parse(Net.bytes(req))
        val selfPath = Uri.decode(Uri.parse(url).path ?: "").trim('/')
        val base = Uri.decode(webdavBase?.path ?: "")
        return items.mapNotNull { i ->
            val p = if (i.href.startsWith("http")) (Uri.parse(i.href).encodedPath ?: i.href) else i.href
            val decoded = Uri.decode(p)
            if (decoded.trim('/') == selfPath) return@mapNotNull null
            val name = decoded.trimEnd('/').substringAfterLast('/')
            var rel = decoded
            if (base.isNotEmpty() && rel.startsWith(base)) rel = rel.substring(base.length)
            CloudEntry(p, name, i.collection, i.size, i.modified, rel.trim('/'))
        }
    }

    /** Descarga (completa o solo el inicio con `range`) a un archivo local. */
    fun download(f: CloudFile, range: Int? = null, dest: File): Boolean = try {
        val b = when (account.kind) {
            CloudKind.DROPBOX -> {
                val arg = JSONObject().put("path", f.fileId).toString()
                // Dropbox pide escapar lo que no sea ASCII en este encabezado.
                val escaped = buildString { for (ch in arg) if (ch.code < 128) append(ch) else append(String.format("\\u%04x", ch.code)) }
                Request.Builder().url("https://content.dropboxapi.com/2/files/download").post(ByteArray(0).toRequestBody(null)).header("Dropbox-API-Arg", escaped)
            }
            CloudKind.GDRIVE -> Request.Builder().url("https://www.googleapis.com/drive/v3/files/${f.fileId}?alt=media")
            CloudKind.ONEDRIVE -> Request.Builder().url("https://graph.microsoft.com/v1.0/me/drive/items/${f.fileId}/content")
            CloudKind.WEBDAV -> Request.Builder().url(webdavUrl(f.fileId) ?: throw CloudError("Dirección inválida."))
        }
        range?.let { b.header("Range", "bytes=0-${it - 1}") }
        val client = if (range == null) Net.client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build() else Net.client
        client.newCall(authorized(b)).execute().use { resp ->
            if (!resp.isSuccessful) false
            else {
                dest.parentFile?.mkdirs()
                resp.body?.byteStream()?.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
                true
            }
        }
    } catch (_: Exception) { dest.delete(); false }
}

/** Lectura mínima de la respuesta PROPFIND de WebDAV. */
object WebDAVParser {
    class Item { var href = ""; var collection = false; var size = 0L; var modified = 0L }

    fun parse(d: ByteArray): List<Item> {
        val out = mutableListOf<Item>()
        val f = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val p = f.newPullParser()
        p.setInput(d.inputStream(), null)
        var cur: Item? = null
        var text = StringBuilder()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> { text = StringBuilder(); when (p.name) { "response" -> cur = Item(); "collection" -> cur?.collection = true } }
                XmlPullParser.TEXT -> text.append(p.text)
                XmlPullParser.END_TAG -> {
                    val t = text.toString().trim()
                    when (p.name) {
                        "href" -> cur?.href = t
                        "getcontentlength" -> cur?.size = t.toLongOrNull() ?: 0
                        "getlastmodified" -> cur?.modified = parseRfc1123(t)
                        "response" -> { cur?.let { out.add(it) }; cur = null }
                    }
                    text = StringBuilder()
                }
            }
            ev = p.next()
        }
        return out
    }
}

// MARK: Almacén: cuentas, índice, caché y sin conexión

object CloudStore {
    const val CHANGED = "cloud"
    val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "aif", "aiff", "flac", "alac", "m4b", "mp4", "ogg", "opus")

    lateinit var prefs: android.content.SharedPreferences
    private lateinit var secrets: android.content.SharedPreferences
    private lateinit var app: Context
    private lateinit var dir: File; private lateinit var artDir: File; private lateinit var cacheDir: File; private lateinit var offlineDir: File

    var accounts: List<CloudAccount> = emptyList(); private set
    private val index = HashMap<String, MutableList<CloudFile>>()
    private val lock = Any()
    private val queue = Executors.newSingleThreadExecutor()
    private val net = Executors.newFixedThreadPool(3)
    /** Mensaje de estado por cuenta mientras se sincroniza. */
    val status = HashMap<String, String>()
    val syncing = HashSet<String>()
    private val downloads = HashMap<String, MutableList<(File?) -> Unit>>()
    var offlineProgress: Pair<Int, Int>? = null; private set

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefs = ctx.getSharedPreferences("cloud", Context.MODE_PRIVATE)
        secrets = ctx.getSharedPreferences("cloud_secrets", Context.MODE_PRIVATE)
        dir = File(ctx.filesDir, "Cloud"); artDir = File(dir, "art"); offlineDir = File(ctx.filesDir, "CloudOffline"); cacheDir = File(ctx.cacheDir, "cloud")
        listOf(dir, artDir, offlineDir, cacheDir).forEach { it.mkdirs() }
        try { val a = JSONArray(File(dir, "accounts.json").readText()); accounts = List(a.length()) { CloudAccount.from(a.getJSONObject(it)) } } catch (_: Exception) {}
        for (a in accounts) try {
            val arr = JSONArray(indexFile(a.id).readText())
            index[a.id] = MutableList(arr.length()) { CloudFile.from(arr.getJSONObject(it)) }
        } catch (_: Exception) {}
    }

    private fun post() = Events.post(CHANGED)
    private fun indexFile(id: String) = File(dir, "index-$id.json")

    var cacheLimitGB: Double
        get() = prefs.getFloat("cloudCacheGB", 0f).toDouble().takeIf { it > 0 } ?: 2.0
        set(v) { prefs.edit().putFloat("cloudCacheGB", v.toFloat()).apply(); trim(); post() }
    private var pinned: Set<String>
        get() = prefs.getStringSet("cloudPinned", emptySet())?.toSet() ?: emptySet()
        set(v) { prefs.edit().putStringSet("cloudPinned", v).apply() }

    // Cuentas
    fun secret(id: String): CloudSecret? = secrets.getString("acc.$id", null)?.let { try { CloudSecret.from(JSONObject(it)) } catch (_: Exception) { null } }
    fun saveSecret(s: CloudSecret?, id: String) { secrets.edit().apply { if (s == null) remove("acc.$id") else putString("acc.$id", s.json().toString()) }.apply() }

    private fun saveAccounts() {
        val arr = JSONArray(); synchronized(lock) { accounts.forEach { arr.put(it.json()) } }
        File(dir, "accounts.json").writeText(arr.toString())
        post()
    }

    fun add(a: CloudAccount, s: CloudSecret) { saveSecret(s, a.id); synchronized(lock) { accounts = accounts + a }; saveAccounts() }
    fun update(a: CloudAccount) { synchronized(lock) { accounts = accounts.map { if (it.id == a.id) a else it } }; saveAccounts() }
    fun account(id: String) = synchronized(lock) { accounts.firstOrNull { it.id == id } }

    fun remove(id: String) {
        val files: List<CloudFile>
        synchronized(lock) { accounts = accounts.filter { it.id != id }; files = index.remove(id) ?: emptyList() }
        files.forEach { removeLocal(it) }
        pinned = pinned.filter { !it.startsWith("c:$id:") }.toSet()
        indexFile(id).delete()
        saveSecret(null, id)
        saveAccounts()
        LibraryStore.reload(app)
    }

    // Biblioteca
    fun allFiles(): List<CloudFile> = synchronized(lock) { index.values.flatten() }
    fun artFile(f: CloudFile): File? = f.art?.let { File(artDir, it) }?.takeIf { it.exists() }
    fun kindOf(f: CloudFile) = account(f.account)?.kind

    // Caché y sin conexión
    private fun fileName(f: CloudFile): String {
        val safe = f.trackId.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("")
        return safe.takeLast(120) + "." + f.ext.ifEmpty { "m4a" }
    }
    fun localFile(f: CloudFile): File? {
        File(offlineDir, fileName(f)).takeIf { it.exists() }?.let { return it }
        return File(cacheDir, fileName(f)).takeIf { it.exists() }
    }
    fun isPinned(trackId: String) = trackId in pinned
    private fun removeLocal(f: CloudFile) { File(offlineDir, fileName(f)).delete(); File(cacheDir, fileName(f)).delete() }

    /** Archivo listo para sonar: si no está, lo descarga. `cb` llega en el hilo principal. */
    fun fetch(f: CloudFile, cb: (File?) -> Unit) {
        localFile(f)?.let { it.setLastModified(System.currentTimeMillis()); cb(it); return }
        val acc = account(f.account) ?: run { cb(null); return }
        val key = f.trackId
        synchronized(lock) {
            downloads[key]?.let { it.add(cb); return }
            downloads[key] = mutableListOf(cb)
        }
        val pin = isPinned(key)
        val dest = File(if (pin) offlineDir else cacheDir, fileName(f))
        val tmp = File(cacheDir, fileName(f) + ".part")
        net.execute {
            val ok = CloudClient(acc).download(f, dest = tmp)
            var result: File? = null
            if (ok) { dest.delete(); if (tmp.renameTo(dest)) result = dest } else tmp.delete()
            result?.let { learnFromDownload(f, it) }
            val cbs = synchronized(lock) { downloads.remove(key) ?: mutableListOf() }
            if (!pin) trim()
            onMain { cbs.forEach { it(result) } }
        }
    }

    /** Con el archivo completo ya podemos leer la duración y datos exactos. */
    private fun learnFromDownload(f: CloudFile, file: File) {
        queue.execute {
            synchronized(lock) {
                index[f.account]?.firstOrNull { it.fileId == f.fileId }?.let { applyTags(file, it, full = true) }
            }
            saveIndex(f.account)
        }
    }

    fun cacheUsage(): Triple<Long, Long, Int> {
        val c = cacheDir.listFiles()?.sumOf { it.length() } ?: 0L
        val off = offlineDir.listFiles() ?: emptyArray()
        return Triple(c, off.sumOf { it.length() }, off.size)
    }

    /** Borra lo más viejo del caché hasta quedar bajo el límite. */
    fun trim() {
        queue.execute {
            val files = (cacheDir.listFiles() ?: emptyArray()).filter { !it.name.endsWith(".part") }.sortedBy { it.lastModified() }
            var total = files.sumOf { it.length() }
            val limit = (cacheLimitGB * 1_073_741_824).toLong()
            if (total <= limit) return@execute
            for (f in files) {
                if (total <= limit) break
                if (System.currentTimeMillis() - f.lastModified() < 120_000) continue  // probablemente sonando ahora
                total -= f.length(); f.delete()
            }
            post()
        }
    }

    fun clearCache() { cacheDir.deleteRecursively(); cacheDir.mkdirs(); post() }

    /** Fija canciones sin conexión y las descarga una por una. */
    fun pin(tracks: List<Track>) {
        val files = tracks.mapNotNull { it.cloud }
        if (files.isEmpty()) return
        pinned = pinned + files.map { it.trackId }
        // Lo que ya estaba en caché pasa a la carpeta fija.
        for (f in files) { val c = File(cacheDir, fileName(f)); if (c.exists()) c.renameTo(File(offlineDir, fileName(f))) }
        val pending = files.filter { localFile(it) == null }
        offlineProgress = 0 to pending.size
        post()
        downloadSequential(pending, 0)
    }

    private fun downloadSequential(list: List<CloudFile>, done: Int) {
        val f = list.firstOrNull() ?: run { offlineProgress = null; post(); return }
        if (!isPinned(f.trackId)) { downloadSequential(list.drop(1), done + 1); return }
        fetch(f) {
            offlineProgress = (done + 1) to (offlineProgress?.second ?: list.size)
            post()
            downloadSequential(list.drop(1), done + 1)
        }
    }

    fun unpin(tracks: List<Track>) {
        val files = tracks.mapNotNull { it.cloud }
        pinned = pinned - files.map { it.trackId }.toSet()
        for (f in files) { val o = File(offlineDir, fileName(f)); if (o.exists()) o.renameTo(File(cacheDir, fileName(f))) }
        trim(); post()
    }

    fun unpinAll() {
        pinned = emptySet()
        offlineDir.listFiles()?.forEach { it.renameTo(File(cacheDir, it.name)) }
        trim(); post()
    }

    // MARK: Sincronizar (leer la lista de canciones de la carpeta elegida)

    private fun setStatus(id: String, s: String?) { synchronized(lock) { if (s == null) status.remove(id) else status[id] = s }; post() }

    fun autoSync() { for (a in accounts) if (System.currentTimeMillis() - a.lastSync > 12 * 3600_000L && a.rootName.isNotEmpty()) sync(a.id) }

    fun sync(id: String) {
        val acc = account(id) ?: return
        synchronized(lock) { if (!syncing.add(id)) return }
        setStatus(id, "Leyendo carpetas…")
        net.execute {
            val client = CloudClient(acc)
            val entries = try { collect(client, acc) } catch (e: Exception) {
                synchronized(lock) { syncing.remove(id) }
                setStatus(id, "No se pudo sincronizar: " + (e.message ?: "error"))
                return@execute
            }
            val audio = entries.filter { !it.isFolder && it.name.substringAfterLast('.', "").lowercase() in audioExtensions }
            val old = synchronized(lock) { (index[id] ?: mutableListOf()).associateBy { it.fileId } }
            val list = mutableListOf<CloudFile>()
            val fresh = mutableListOf<Int>()
            for (e in audio) {
                val o = old[e.id]
                if (o != null && o.size == e.size) { o.path = e.path; o.name = e.name; list.add(o); continue }
                val f = CloudFile(id, e.id, e.path, e.name, e.size, e.modified)
                guessFromPath(f)
                fresh.add(list.size); list.add(f)
            }
            synchronized(lock) { index[id] = list }
            saveIndex(id)
            account(id)?.let { a -> a.lastSync = System.currentTimeMillis(); a.count = list.size; update(a) }
            onMain { LibraryStore.reload(app) }
            // Lee las etiquetas de las nuevas bajando solo el inicio de cada archivo.
            fresh.forEachIndexed { n, i ->
                setStatus(id, "Leyendo datos de canciones nuevas… ${n + 1} de ${fresh.size}")
                val f = synchronized(lock) { index[id]?.getOrNull(i) } ?: return@forEachIndexed
                val tmp = File(app.cacheDir, UUID.randomUUID().toString() + "." + f.ext.ifEmpty { "mp3" })
                if (client.download(f, 1_048_576, tmp)) synchronized(lock) { applyTags(tmp, f, full = false) }
                tmp.delete()
                if ((n + 1) % 25 == 0) { saveIndex(id); onMain { LibraryStore.reload(app) } }
            }
            synchronized(lock) { syncing.remove(id) }
            saveIndex(id)
            setStatus(id, null)
            onMain { LibraryStore.reload(app) }
        }
    }

    private fun collect(client: CloudClient, acc: CloudAccount): List<CloudEntry> {
        // Dropbox entrega todo el árbol en una sola consulta.
        if (acc.kind == CloudKind.DROPBOX) return client.dropboxList(acc.rootId, true)
        val all = mutableListOf<CloudEntry>()
        val pending = ArrayDeque(listOf(acc.rootId to ""))
        var folders = 0
        while (pending.isNotEmpty()) {
            val (folder, path) = pending.removeFirst()
            for (i in client.list(folder, path)) if (i.isFolder) pending.add(i.id to i.path) else all.add(i)
            folders++
            setStatus(acc.id, "Leyendo carpetas… $folders · ${all.size} archivos")
        }
        return all
    }

    private fun saveIndex(id: String) {
        val arr = JSONArray(); synchronized(lock) { index[id]?.forEach { arr.put(it.json()) } }
        try { indexFile(id).writeText(arr.toString()) } catch (_: Exception) {}
    }

    /** Sin etiquetas: «Artista/Álbum/01 - Canción.mp3». */
    fun guessFromPath(f: CloudFile) {
        val parts = f.path.split("/").filter { it.isNotEmpty() }
        var name = f.name.substringBeforeLast('.')
        Regex("^\\s*(\\d{1,3})[\\s._-]+").find(name)?.let { m -> f.track = m.groupValues[1].toIntOrNull(); name = name.substring(m.range.last + 1) }
        val dash = name.indexOf(" - ")
        if (dash >= 0 && parts.size < 3) { f.artist = name.substring(0, dash).trim(); name = name.substring(dash + 3) }
        f.title = name.trim()
        if (parts.size >= 2) f.album = parts[parts.size - 2]
        if (parts.size >= 3) { f.artist = f.artist ?: parts[parts.size - 3]; f.albumArtist = parts[parts.size - 3] }
    }

    private fun applyTags(file: File, f: CloudFile, full: Boolean) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            fun m(k: Int) = r.extractMetadata(k)?.nonEmpty()
            m(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { f.title = it }
            m(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { f.artist = it }
            m(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { f.album = it }
            m(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.let { f.albumArtist = it }
            m(MediaMetadataRetriever.METADATA_KEY_GENRE)?.let { f.genre = it }
            m(MediaMetadataRetriever.METADATA_KEY_YEAR)?.take(4)?.toIntOrNull()?.takeIf { it > 0 }?.let { f.year = it }
                ?: m(MediaMetadataRetriever.METADATA_KEY_DATE)?.take(4)?.toIntOrNull()?.takeIf { it > 0 }?.let { f.year = it }
            m(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let { f.track = it }
            if (full) m(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }?.let { f.duration = it / 1000.0 }
            if (f.art == null) r.embeddedPicture?.let { bytes ->
                val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@let
                val s = minOf(600f / maxOf(b.width, 1), 1f)
                val small = Bitmap.createScaledBitmap(b, maxOf(1, (b.width * s).toInt()), maxOf(1, (b.height * s).toInt()), true)
                val name = UUID.randomUUID().toString() + ".jpg"
                File(artDir, name).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                f.art = name
            }
        } catch (_: Exception) {} finally { try { r.release() } catch (_: Exception) {} }
    }
}

// MARK: Canción de la nube dentro de la biblioteca

val Track.isCloud get() = cloud != null
/** true si es de la nube y todavía no está en el equipo. */
val Track.isRemote get() = cloud?.let { CloudStore.localFile(it) == null } ?: false

fun Track.Companion.fromCloud(f: CloudFile): Track {
    val artist = f.artist?.nonEmpty() ?: "Artista desconocido"
    val mime = when (f.ext) { "mp3" -> "audio/mpeg"; "flac" -> "audio/flac"; "m4a", "m4b", "mp4", "aac", "alac" -> "audio/mp4"; "wav" -> "audio/wav"; "ogg" -> "audio/ogg"; "opus" -> "audio/opus"; else -> "audio/" + f.ext }
    return Track(f.trackId, Uri.EMPTY, f.title?.nonEmpty() ?: f.name.substringBeforeLast('.'), artist, f.album?.nonEmpty() ?: "Álbum desconocido",
        f.albumArtist?.nonEmpty() ?: artist, f.genre ?: "", f.year ?: 0, f.duration ?: 0.0, f.track ?: 0, 1, f.modified, 0L, f.path, mime, cloud = f)
}

/** Texto de origen para la carátula trasera y el panel de tablet. */
fun Track.originLabel(): String = cloud?.let { f -> (CloudStore.kindOf(f)?.title?.uppercase() ?: "NUBE") + if (isRemote) " · EN LA NUBE" else "" } ?: "ARCHIVO"
