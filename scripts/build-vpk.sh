#!/bin/bash
# Builds dist/PhoneShine.vpk. Uses $VITASDK if it is set, otherwise the official vitasdk/vitasdk Docker image.
set -e; cd "$(dirname "$0")/.."; mkdir -p build/vita dist
CMD='cmake -S vita -B build/vita -DCMAKE_BUILD_TYPE=Release >/dev/null && cmake --build build/vita -j4 && cp build/vita/PhoneShine.vpk dist/'
if [ -n "$VITASDK" ]; then sh -c "$CMD"
else docker run --rm -v "$PWD:/src" -w /src -u "$(id -u):$(id -g)" vitasdk/vitasdk sh -c "$CMD"; fi
ls -l dist/PhoneShine.vpk
