package zx;

import java.nio.charset.StandardCharsets;

// The denominator is elapsed time on the receiver, including radio jitter.
// Keep four half-second buckets. Exclude the first packet at the left edge.
final class StreamStats {
    private static final String[] CODECS = {"", "LDAC", "AAC", "aptX", "SBC"};
    private final long[] times = new long[4], totals = new long[4];
    private int next, rate, bps;
    private long since, bytes, last, report;
    private boolean pairing;
    private String name = "", codec = "";

    private void reset() {
        next = 0;
        java.util.Arrays.fill(times, 0);
        last = report = since = bytes = bps = 0;
    }

    boolean event(int type, byte[] p, long now) {
        switch (type) {
            case 5:
                if (p.length != 4 || p[0] < 1 || p[0] >= CODECS.length) return false;
                codec = CODECS[p[0]];
                rate = ((p[1]&255)<<16) | ((p[2]&255)<<8) | (p[3]&255);
                reset();
                return true;
            case 7: reset(); return true;
            case 8: pairing = true; return true;
            case 9:
                name = new String(p, StandardCharsets.UTF_8)
                        .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").trim();
                if (p.length != 0) return true;
                // A physical disconnect can precede stream release.
            case 10: codec = ""; rate = 0; reset(); return true;
            case 11: pairing = false; return true;
            case 12:
                if (p.length != 2 || rate == 0) return false;
                if (last == 0 || now-last > 1500) {
                    reset();
                    since = last = report = now;
                    return true;
                }
                bytes += ((p[0]&255)<<8) | (p[1]&255);
                last = now;
                if (now-report < 500) return false;
                long start = times[next] >= since ? times[next] : since;
                long delta = bytes - (times[next] >= since ? totals[next] : 0);
                bps = (int)(8000L * delta / (now-start));
                times[next] = report = now;
                totals[next] = bytes;
                next = (next + 1) % times.length;
                return true;
            default: return false;
        }
    }

    String snapshot() {
        return "BTNAME="+name+"\nBTCODEC="+codec+"\nBTRATE="+rate+
            "\nBTBPS="+bps+"\nBTLAST="+last+"\nBTPAIR="+(pairing ? 1 : 0)+"\n";
    }
}
