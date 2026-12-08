# MusicVox para Android

Versión Android de MusicVox (STG · Mike's Customs). Debe verse y funcionar igual que la versión de iPhone (`MusicVox_iOs`).

- Android 8 o más nuevo.
- Kotlin con vistas clásicas, Media3 (ExoPlayer) para el audio.
- Cada push a `main` compila el APK en GitHub Actions: **Actions → APK → artefacto «MusicVox-apk»**.

## 1.4.8 (primera versión Android)
- Biblioteca del teléfono: canciones, álbumes, artistas y carpetas, con búsqueda y «Reproducir todo» / «Aleatorio».
- Reproductor con portada tipo carrusel (deslizar cambia de canción) y vuelta para ver la info; letras sincronizadas (LRCLIB y archivos .lrc).
- Motor de audio con dos pistas: fundido entre canciones, ecualizador de 10 bandas, volumen parejo, velocidad y tono, temporizador para dormir.
- Notificación con controles y pantalla de bloqueo.
- Listas normales (nombre y portada propios) e inteligentes; mezclas en Inicio; estadísticas.
- Fondo: Nada / Animación (8 animaciones, 7 paletas, reactivo a graves y agudos, colores de la portada) / Portada desenfocada.
- Carrusel de portadas y edición de datos y carátula del álbum.
- Datos y carátulas desde internet: Deezer, iTunes (8 países), MusicBrainz y, con clave gratis, Discogs y Last.fm. «Completar biblioteca» revisa muchos álbumes de una vez; «Fuentes de carátulas» guarda las claves.
- Música en la nube: Dropbox, Google Drive, OneDrive y WebDAV (Nextcloud, discos en red). Las canciones aparecen con ☁, se bajan al tocarlas y se pueden dejar «sin conexión». Caché con límite de espacio.
  - Diferencia con iPhone: en Android, Google pide un cliente tipo «App de escritorio» (ID + secreto). Dropbox y OneDrive usan las mismas claves que el iPhone.
- Importar canciones desde Archivos, Drive o USB (se copian a Música/MusicVox/Importadas).
- Tablet (7" o más): barra lateral + contenido + panel de reproducción, como en iPad. En vertical la barra se abre con «☰ MusicVox».
