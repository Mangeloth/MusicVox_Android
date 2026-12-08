#!/bin/bash
# Crea 3 álbumes de prueba (tonos cortos con datos y portada).
OUT=$1; mkdir -p "$OUT"
i=0
for A in "Luces de Neón|Los Amplificadores|ff7a59" "Mar Adentro|Carmen Salinas Trío|3a7bd5" "Electricidad Estática con un Nombre de Álbum Muy Largo|Banda Sonora Experimental|6bbf59"; do
  IFS='|' read -r ALB ART COL <<< "$A"; i=$((i+1))
  ffmpeg -loglevel error -y -f lavfi -i "color=c=0x$COL:s=600x600" -frames:v 1 "$OUT/cover$i.jpg"
  for n in 1 2 3 4 5; do
    ffmpeg -loglevel error -y -f lavfi -i "sine=frequency=$((220*n+i*30)):duration=20" -i "$OUT/cover$i.jpg" -map 0:a -map 1:v \
      -c:a libmp3lame -b:a 64k -c:v mjpeg -id3v2_version 3 -disposition:v attached_pic \
      -metadata title="Canción número $n de $ALB" -metadata artist="$ART" -metadata album="$ALB" -metadata track="$n" -metadata genre="Rock" -metadata date="2024" \
      "$OUT/a${i}_t$n.mp3"
  done
done
rm -f "$OUT"/cover*.jpg; ls "$OUT" | wc -l
