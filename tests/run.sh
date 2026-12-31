#!/bin/bash
# Phone code (Java) against Vita code (C), over loopback with packet loss. Needs: JDK, gcc, libsodium-dev, ffmpeg.
set -e; cd "$(dirname "$0")"; B=${B:-/tmp/phoneshine-test}; mkdir -p $B
unset _JAVA_OPTIONS
javac -d $B/j $(find ../host/core -name '*.java') *.java 2>&1 | grep -v Picked || true
gcc -O1 -g -fsanitize=address,undefined -Wall -Wextra client.c ../vita/core/ps_proto.c -lsodium -o $B/client
java -cp $B/j UnitTest 2>/dev/null
for prof in baseline high; do
[ -f $B/$prof.h264 ] || ffmpeg -v error -f lavfi -i testsrc2=s=960x544:r=60:d=6 -pix_fmt yuv420p -c:v libx264 -profile:v $prof -bf 0 -g 60 -b:v 6M -preset veryfast -x264-params repeat-headers=1:aud=0:sliced-threads=0 $B/$prof.h264
done
CODE=ABCDEFGH2345
run() { # name file loss code port
  port=$5; java -cp $B/j TestHost $port $CODE $B/$2.h264 60 > $B/$1.log 2>/dev/null & local h=$!
  sleep 1.5; $B/client $port $4 5 $3 $B/$1.out.h264 $B/$1.pcm > $B/$1.txt 2>&1; sleep .3; kill $h
}
run clean baseline 0 $CODE 47901 & run loss1 high 1 $CODE 47902 & run loss8 baseline 8 $CODE 47903 & run badkey baseline 0 ABCDEFGH2346 47904 & wait
for t in clean loss1 loss8 badkey; do echo "== $t: $(tail -3 $B/$t.txt | tr '\n' ' ')"; sort $B/$t.log | uniq -c | sort -rn | head -6
  [ $t = badkey ] || echo "decode: $(ffmpeg -v error -i $B/$t.out.h264 -f null - 2>&1 | wc -l) errors, $(ffprobe -v error -count_frames -show_entries stream=nb_read_frames,has_b_frames,profile -of csv=p=0 $B/$t.out.h264)"
done
ffmpeg -v error -y -f s16le -ar 48000 -ac 2 -i $B/clean.pcm -af astats=measure_perchannel=none -f null - 2>&1 | head -3
