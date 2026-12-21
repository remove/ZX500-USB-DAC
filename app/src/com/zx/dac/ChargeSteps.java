package com.zx.dac;

/** The kernel accepts ceilings up to 95%. The last step restores Sony charging. */
final class ChargeSteps {
    static final int MIN = 50, STEP = 10, LAST = (100 - MIN) / STEP;
    static final int MIN_RESUME = 40, GAP = 5;

    static int index(int savedStop) {
        // Older apps and the shell can save intermediate values. Round down
        // for the preview, never turning a saved limit into unrestricted mode.
        return savedStop == 0 ? LAST : Math.max(0, Math.min(LAST - 1, (savedStop - MIN) / STEP));
    }

    static int percent(int index) {
        return MIN + index * STEP;
    }

    static int resume(int index, int custom) {
        int normal = percent(index) - GAP;
        return custom >= MIN_RESUME ? Math.min(custom, normal) : normal;
    }

    static String arguments(int index, int custom) {
        return index == LAST ? "off" : percent(index) + " " + resume(index, custom);
    }
}
