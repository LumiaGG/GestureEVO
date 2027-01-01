package io.github.lumiagg.gestureevo.inspire

/**
 * Geometry knobs for the Big Bang panel that have to be known synchronously in `onCreate`.
 *
 * `HammerActivity` applies its margins before the first layout pass, so the value cannot be
 * read from DataStore there without blocking the main thread. [EvoApplication] seeds it once at
 * startup, and the settings page updates it the moment the slider moves, so the next press uses
 * the new value immediately.
 */
object HammerAppearance {

    /** Horizontal gap between the panel and the screen edge, in dp. */
    const val KEY_SIDE_INSET_DP = "hammer_side_inset_dp"

    /** The classic look: a 12dp gutter on both sides. */
    const val DEFAULT_SIDE_INSET_DP = 12

    /** 0 is allowed: the panel then spans the full screen width. */
    const val MAX_SIDE_INSET_DP = 12

    @Volatile
    var sideInsetDp: Int = DEFAULT_SIDE_INSET_DP
}
