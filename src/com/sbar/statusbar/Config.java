package com.sbar.statusbar;

/** Shared constants for the on-device configuration. */
public final class Config {

    /** Name of the SharedPreferences file used by both the app and the provider. */
    public static final String PREFS = "sbar";

    public static final String K_LEFT = "inset_left_dp";
    public static final String K_RIGHT = "inset_right_dp";
    public static final String K_ICON = "icon_scale_pct";
    public static final String K_CLOCK = "clock_scale_pct";
    /** 1 = keep the native camera island visible as the idle pill. */
    public static final String K_ISLAND = "island_enabled";
    /** 1 = press feedback + long-press haptic on the idle pill. */
    public static final String K_ISLAND_TOUCH = "island_touch_reaction";
    /** 1 = show seconds in the status bar clock (Settings.Secure). */
    public static final String K_CLOCK_SECONDS = "clock_seconds";
    /** Idle pill width in percent of the native 104 dp pill. */
    public static final String K_ISLAND_WIDTH = "island_width_pct";
    /** Idle pill height in percent of the native capsule height. */
    public static final String K_ISLAND_HEIGHT = "island_height_pct";
    /** Vertical offset of the island window in dp (0 = stock position). */
    public static final String K_ISLAND_Y = "island_y_dp";

    public static final int DEF_LEFT = 8;
    public static final int DEF_RIGHT = 8;
    public static final int DEF_ICON = 110;   // percent -> 1.10x
    public static final int DEF_CLOCK = 100;  // percent -> 1.00x
    public static final int DEF_ISLAND = 1;
    public static final int DEF_ISLAND_TOUCH = 0;
    public static final int DEF_CLOCK_SECONDS = 0;
    public static final int DEF_ISLAND_WIDTH = 100;
    public static final int DEF_ISLAND_HEIGHT = 100;
    public static final int DEF_ISLAND_Y = 0;

    public static final int INSET_MIN = 0;
    public static final int INSET_MAX = 30;
    public static final int SCALE_MIN = 60;
    public static final int SCALE_MAX = 160;
    public static final int ISLAND_SIZE_MIN = 40;
    public static final int ISLAND_WIDTH_MAX = 200;
    /** Above 150 % the native idle window would clip the pill. */
    public static final int ISLAND_HEIGHT_MAX = 150;
    public static final int ISLAND_Y_MIN = 0;
    public static final int ISLAND_Y_MAX = 100;
    /** Total width of the stock idle pill, used for the dp label. */
    public static final int ISLAND_BASE_WIDTH_DP = 104;

    /** Broadcast sent by the app when the user presses "Apply" (applied live). */
    public static final String ACTION_APPLY = "com.sbar.statusbar.APPLY";
    /** Broadcast that asks the module to restart System UI. */
    public static final String ACTION_RESTART = "com.sbar.statusbar.RESTART";
    /** Broadcast sent back by the module once it received {@link #ACTION_APPLY}. */
    public static final String ACTION_ACK = "com.sbar.statusbar.ACK";
    /** Broadcast used by the app to check that the module is alive. */
    public static final String ACTION_PING = "com.sbar.statusbar.PING";

    /**
     * Reason attached to {@link #ACTION_ACK}. "ping" only confirms that the
     * module is alive; the app must not show it as an applied change.
     */
    public static final String EXTRA_ACK_REASON = "ack_reason";
    public static final String ACK_PING = "ping";
    public static final String ACK_APPLY = "apply";
    public static final String ACK_RESTART = "restart";

    /** Authority of the provider that exposes the current values to SystemUI. */
    public static final String AUTHORITY = "com.sbar.statusbar.config";

    private Config() {
    }
}
