package com.zx.dac;

import java.util.Locale;

/** Metrics from successive ALSA capture pointers. Never infer traffic from an open PCM. */
final class StreamReadings {
    private long previous = -1;
    private double time;
    private int rate;

    void reset() { previous = -1; }

    int usb(int hz, String pointer, String seconds) {
        try {
            long current = Long.parseLong(pointer);
            double now = Double.parseDouble(seconds);
            double duration = now-time;
            long frames = current-previous;
            boolean continuous = previous >= 0 && time > 0 && rate == hz && hz > 0 && duration >= 0.4
                    && duration < 5 && frames > 0 && frames <= hz*duration*1.15;
            previous = current;
            time = now;
            rate = hz;
            // Each incoming USB frame contains two packed 24-bit samples.
            return continuous ? (int)Math.round(frames*48.0/duration) : 0;
        } catch (NumberFormatException e) {
            reset();
            return 0;
        }
    }

    static String bitrate(int bps) {
        if (bps <= 0) return "—";
        return bps >= 1000000 ? String.format(Locale.ROOT,"%.2f Mbps",bps/1e6)
                              : Math.round(bps/1000.0)+" kbps";
    }

    static boolean fresh(long last, long now) {
        return last > 0 && now >= last && now-last < 2000;
    }
}
