"""Generate transport packets and check decoded duration, gain and stereo separation."""
from array import array
from math import sin, cos, pi, sqrt, isfinite
from pathlib import Path
import struct
import sys
import subprocess


def generate(codec, rate):
    fmt = "latm" if codec == "aac" else codec
    raw = subprocess.check_output([
        "ffmpeg", "-v", "error", "-f", "lavfi", "-i",
        f"aevalsrc=0.12*sin(2*PI*997*t)|0.12*sin(2*PI*733*t):s={rate}:d=1",
        "-ac", "2", "-c:a", codec, "-b:a", "256k", "-f", fmt, "-"])
    out = bytearray()
    seq = 0

    def packet(payload, stamp=0, marker=True):
        nonlocal seq
        if codec != "aptx":
            payload = struct.pack(">BBHII", 128, 96 | (128 if marker else 0), seq, stamp, 1) + payload
        out.extend(struct.pack(">H", len(payload)) + payload)
        seq += 1

    while raw:
        if codec == "aac":
            assert raw[0] == 0x56 and raw[1] >> 5 == 7
            n = 3 + (int.from_bytes(raw[1:3], "big") & 8191)
            stamp = seq * 1024
            if seq % 3 == 0:
                packet(raw[3:100], stamp, False)
                packet(raw[100:n], stamp)
            else:
                packet(raw[3:n], stamp)
        elif codec == "aptx":
            n = 640
            packet(raw[:n])
        else:
            assert raw[0] == 0x9c
            mode = raw[1] >> 2 & 3
            bands = 8 if raw[1] & 1 else 4
            blocks = 4 * (1 + (raw[1] >> 4 & 3))
            bits = blocks * raw[2] * (2 if mode == 1 else 1) + (bands if mode == 3 else 0)
            n = 4 + bands + (bits + 7) // 8
            packet(bytes([1]) + raw[:n])
        raw = raw[n:]
    Path(f"{codec}-{rate}.packets").write_bytes(out)


def check(base, hz):
    data = array("f", Path(base + ".pcm").read_bytes())
    assert hz * 1.9 < len(data) < hz * 2.2, (base, len(data))
    assert all(isfinite(x) and abs(x) <= 1 for x in data), base
    for channel, freq in enumerate((997, 733)):
        x = data[hz//8*2 + channel:hz*7//4:2]
        rms = sqrt(sum(s*s for s in x) / len(x))
        a = 2 * pi * freq / hz
        power = sum(sum(v*f(a*i) for i,v in enumerate(x)) ** 2 for f in (sin,cos))
        purity = sqrt(2*power) / (len(x) * max(rms, 1e-9))
        assert 0.065 < rms < 0.105 and purity > 0.96, (base, channel, rms, purity)
    print("PASS", base)


for codec in ("aac", "aptx", "sbc"):
    for rate in (44100, 48000):
        if sys.argv[1] == "generate":
            generate(codec, rate)
        else:
            check(f"{codec}-{rate}", rate)
if sys.argv[1] == "check":
    for rate in (44100, 48000, 88200, 96000):
        for q in range(3):
            check(f"ldac-{rate}-{q}", rate)
