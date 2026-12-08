package mx.mikescustoms.musicvox

import android.content.ContentValues
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.util.concurrent.Executors

/**
 * Importa canciones elegidas en Archivos (Drive, USB, Descargas…) a la carpeta «Música/MusicVox/Importadas»
 * del teléfono, para que aparezcan en la biblioteca igual que las demás.
 */
object Importer {
    private val work = Executors.newSingleThreadExecutor()

    fun run(act: MainActivity, uris: List<Uri>) {
        if (uris.isEmpty()) return
        act.toast(if (uris.size == 1) "Importando 1 canción…" else "Importando ${uris.size} canciones…")
        val cr = act.contentResolver
        work.execute {
            var count = 0
            val scan = mutableListOf<String>()
            for (u in uris) {
                try {
                    val name = cr.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        ?: u.lastPathSegment?.substringAfterLast('/') ?: "cancion"
                    val mime = cr.getType(u) ?: "audio/*"
                    if (Build.VERSION.SDK_INT >= 29) {
                        val v = ContentValues().apply {
                            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                            put(MediaStore.Audio.Media.MIME_TYPE, mime)
                            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/MusicVox/Importadas")
                            put(MediaStore.Audio.Media.IS_PENDING, 1)
                        }
                        val dest = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) ?: continue
                        cr.openInputStream(u)?.use { i -> cr.openOutputStream(dest)?.use { o -> i.copyTo(o) } }
                        cr.update(dest, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "MusicVox/Importadas")
                        dir.mkdirs()
                        var target = File(dir, name); var n = 2
                        while (target.exists()) { target = File(dir, "${name.substringBeforeLast('.')} $n.${name.substringAfterLast('.', "mp3")}"); n++ }
                        cr.openInputStream(u)?.use { i -> target.outputStream().use { o -> i.copyTo(o) } }
                        scan.add(target.absolutePath)
                    }
                    count++
                } catch (_: Exception) {}
            }
            val finish = {
                onMain {
                    LibraryStore.reload(act)
                    act.toast(if (count == 1) "1 canción importada" else "$count canciones importadas")
                }
            }
            if (scan.isEmpty()) finish()
            else {
                var left = scan.size
                MediaScannerConnection.scanFile(act, scan.toTypedArray(), null) { _, _ -> synchronized(this) { left--; if (left == 0) finish() } }
            }
        }
    }
}
