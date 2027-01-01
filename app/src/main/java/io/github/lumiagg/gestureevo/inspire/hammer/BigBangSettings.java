package io.github.lumiagg.gestureevo.inspire.hammer;

import android.content.Context;

/**
 * Minimal stand-in for Nova Text's settings object.
 *
 * Only the handful of values the ported Big Bang views read are kept; the rest of Nova Text's
 * preference model is not part of this port.
 */
public final class BigBangSettings {

    public static final String PREF_NAME = "bigbang";
    public static final String KEY_DEBUG_MODE = "debug_mode";

    private static final BigBangSettings INSTANCE = new BigBangSettings();

    public static BigBangSettings get(Context context) {
        return INSTANCE;
    }

    public boolean isCloseBigBangAfterCopyEnabled() {
        return false;
    }

    public int getWebSearchType() {
        return 0;
    }

    public int getDictSearchType() {
        return 0;
    }

    public int getGapRowHeightPercent() {
        return 100;
    }
}
