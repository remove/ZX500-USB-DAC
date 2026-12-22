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
    private final String[] names = {"",""}, codecs = {"",""};
    private final int[] rates = new int[2];
    private int focus;

    private static boolean validSlot(byte b) { return b==0 || b==1; }
    private void format(int i, byte[] p, int offset) {
        codecs[i]=CODECS[p[offset]];
        rates[i]=((p[offset+1]&255)<<16) | ((p[offset+2]&255)<<8) | (p[offset+3]&255);
        if(i==focus) { rate=rates[i]; reset(); }
    }

    private void reset() {
        next = 0;
        java.util.Arrays.fill(times, 0);
        last = report = since = bytes = bps = 0;
    }

    boolean event(int type, byte[] p, long now) {
        switch (type) {
            case 5:
                if (p.length!=5 || !validSlot(p[4]) || p[0]<1 || p[0]>=CODECS.length) return false;
                focus=p[4];
                format(focus,p,0);
                return true;
            case 7: reset(); return true;
            case 8: pairing = false; return true;
            case 9: {
                if (p.length<1 || !validSlot(p[0])) return false;
                int i=p[0];
                if (p.length>1) {
                    String name = new String(p,1,p.length-1,StandardCharsets.UTF_8)
                            .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").trim();
                    if (!name.isEmpty()) names[i]=name;
                    if (names[focus].isEmpty()) focus=i;
                } else {
                    names[i]=codecs[i]="";
                    rates[i]=0;
                    if (focus==i) { focus=1-i; rate=rates[focus]; reset(); }
                }
                return true;
            }
            case 10:
                if (p.length!=5 || !validSlot(p[0]) || p[1]<0 || p[1]>=CODECS.length) return false;
                format(p[0],p,1);
                return true;
            case 11: pairing = p.length == 1 && p[0] == 1; return true;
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
        return "BTNAME="+names[focus]+"\nBTOTHER="+names[1-focus]+"\nBTSLOT="+(focus+1)+
            "\nBTMULTI=1\nBTCODEC="+codecs[focus]+"\nBTRATE="+rate+
            "\nBTBPS="+bps+"\nBTLAST="+last+"\nBTPAIR="+(pairing ? 1 : 0)+"\n";
    }
}
