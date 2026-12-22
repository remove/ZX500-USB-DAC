#!/bin/bash
# Local builds only. See README.md for third party terms and prerequisites.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(dirname "$here")
out=${ZX_BT_BUILD:-"$here/.build"}
mkdir -p "$out"
cd "$out"
out=$PWD
fetch() {
    local name=$1 url=$2 hash=$3
    if [[ ! -e "$name.archive" ]]; then
        curl -fsSL --retry 3 "$url" -o "$name.partial"
        mv "$name.partial" "$name.archive"
    fi
    echo "$hash  $name.archive" | shasum -a 256 -c -
    if [[ ! -e "$name/.$hash" ]]; then
        mkdir -p "$name"
        tar -xf "$name.archive" --strip-components=1 -C "$name"
        touch "$name/.$hash"
    fi
}
fetch btstack https://codeload.github.com/bluekitchen/btstack/tar.gz/51e11ce3692abfe31b4ee3d66cffdeb1ae1626f2 \
    3545d8c5230589ed90a24abcfc92abc7258d1666575df620087737b5acf9d319
fetch ldac https://codeload.github.com/O2C14/libldac-dec/tar.gz/8c15f53b97c8322c18cff3fddf6d7129dbd3d349 \
    bd4dbb8d658da0e43a669fc72d947ee9688bbd976640056ffcd0ba40bd75129f
fetch encoder https://codeload.github.com/wdv4758h/libldac/tar.gz/8bd45f45c0384e9ee3c06e8d9fac4be0bc355558 \
    5bbda1d74d9a37ba5785f1939e3854785f2682704a88176463d42eebd7440643
fetch ffmpeg https://ffmpeg.org/releases/ffmpeg-7.1.3.tar.xz \
    f0bf043299db9e3caacb435a712fc541fbb07df613c4b893e8b77e67baf3adbe
python3 "$here/isolate-seps.py"
python3 "$here/vectors.py" generate
"${DOCKER:-docker}" run --rm --network none --platform linux/arm64 -v "$out:/build" -v "$root:/src:ro" \
    -w /build "${IMAGE:-zx500-usb-dac:build}" bash /src/receiver/native.sh
python3 "$here/vectors.py" check
bash "$here/java.sh" "$out"
shasum -a 256 zx-sink receiver.jar > receiver.sha256
echo "Built in $out"
