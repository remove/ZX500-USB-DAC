#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -f "$tmp/drift-test" "$tmp/resampler-test"; rmdir "$tmp"' EXIT
for test in drift-test resampler-test; do
    "${CC:-cc}" -O2 -Wall -Wextra -Werror -fsanitize=address,undefined \
        -fno-sanitize-recover=all "tests/$test.c" -lm -o "$tmp/$test"
    "$tmp/$test"
done
