package com.sbar.statusbar;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.animation.DecelerateInterpolator;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Systemless status bar tweaks for OriginOS / vivo SystemUI.
 *
 * Position: widens the left/right content insets reported by
 * StatusBarContentInsetsProviderImpl, which moves the clock and the
 * battery/status icons inward, away from the screen edges.
 *
 * Size: the status bar icon/clock views are scaled. Dimension resources are
 * also scaled, but only with the values that were active when SystemUI
 * started; live changes are applied as a relative view transform, which is
 * what allows "Apply" to work without restarting SystemUI.
 *
 * Settings are written by the companion app and read through its
 * ContentProvider. Pressing "Apply" sends a broadcast; the module re-reads
 * the values and applies them in place.
 */
public class SbarModule implements IXposedHookLoadPackage {

    private static final String TAG = "Sbar";
    private static final String SYSTEMUI = "com.android.systemui";
    private static final String PLUGIN = "com.vivo.systemuiplugin";
    private static final String APP_PACKAGE = "com.sbar.statusbar";

    /*
     * The camera island is a window owned by the separate
     * com.vivo.systemuiplugin:island process. Only that process is hooked for
     * the persistent idle pill; everything else stays untouched.
     */
    private static final String ISLAND_STATE =
            "com.vivo.island.controller.IslandWindowState";
    private static final String ISLAND_CONTROLLER =
            "com.vivo.island.controller.IslandWindowControllerImpl";
    private static final String ISLAND_ANIMATOR =
            "com.vivo.island.animation.ContainerAnimatorCommon";
    private static final String ISLAND_VIEW =
            "com.vivo.island.view.IslandWindowView";
    private static final String ISLAND_SERVICE =
            "com.vivo.island.IslandService";
    private static final String ISLAND_TOUCH_REGION =
            "com.vivo.island.IslandTouchableRegionManager";

    /* System UI classes used both by the hooks and by target detection. */
    private static final String STATUS_BAR_INSETS_PROVIDER =
            "com.android.systemui.statusbar.layout.StatusBarContentInsetsProviderImpl";
    private static final String STATUS_BAR_VIEW_CLASS =
            "com.android.systemui.statusbar.phone.PhoneStatusBarView";

    private static volatile boolean sIslandHooked = false;
    private static volatile Class<?> sIslandStateClass;
    private static volatile Class<?> sIslandTouchRegionClass;
    private static volatile boolean sPillAppliedLogged = false;
    private static volatile boolean sForceLogged = false;

    /** Settings read from the provider (1 = enabled). */
    private static volatile boolean sIslandPrefEnabled = true;
    private static volatile boolean sIslandTouchReaction = false;
    private static volatile boolean sClockSeconds = false;
    private static volatile int sIslandWidthPct = 100;
    private static volatile int sIslandHeightPct = 100;
    private static volatile int sIslandYDp = 0;
    private static volatile float sIslandBaseY = -1f;
    private static volatile boolean sIslandYLogged = false;
    private static volatile boolean sIslandConfigLoaded = false;
    private static volatile boolean sIslandConfigReceiverRegistered = false;
    private static volatile boolean sIslandConfigLoading = false;

    /** The live island controller and animator, captured from their hooks. */
    private static volatile WeakReference<Object> sIslandController =
            new WeakReference<Object>(null);
    private static volatile WeakReference<Object> sIslandAnimator =
            new WeakReference<Object>(null);

    /*
     * Touch reaction on the idle pill (press shrink + long-press haptic).
     * This runs on the native island view without touching the layout or
     * consuming any gestures.
     */
    private static volatile boolean sIslandPressed = false;
    private static volatile float sIslandDownX;
    private static volatile float sIslandDownY;
    private static volatile Runnable sIslandLongPressRunnable;
    private static volatile Handler sIslandHandler;
    private static volatile WeakReference<View> sIslandPressView =
            new WeakReference<View>(null);

    /*
     * Stock only binds the island service when the first island data arrives,
     * so without data the island window does not even exist. The module keeps
     * its own binding alive; Android then keeps the :island process running
     * and the native window can stay visible as the idle pill.
     */
    private static volatile boolean sIslandBindStarted = false;
    private static volatile ServiceConnection sIslandConnection;
    private static volatile boolean sIslandBindLogged = false;

    private static final int TYPE_ICON = 0;
    private static final int TYPE_CLOCK = 1;

    private static final int CONFIG_LEN = 10;

    /*
     * Dimension resources that control the size of status bar icons.
     * Resolved by name at runtime so the module survives SystemUI updates.
     */
    private static final String[] ICON_DIMENS = {
            "vivo_status_bar_icon_size_os5_0",
            "vivo_status_bar_icon_size",
            "vivo_status_bar_battery_icon_width_custom",
            "status_bar_icon_size",
            "status_bar_icon_size_sp",
            "status_bar_system_icons_height",
            "status_bar_bindable_icon_size",
            "status_bar_icon_drawing_size",
            "status_bar_icon_drawing_size_dark",
            "status_bar_battery_icon_width",
            "status_bar_battery_icon_height",
            "status_bar_battery_unified_icon_width",
            "status_bar_battery_unified_icon_height",
            "status_bar_mobile_signal_size",
            "status_bar_mobile_signal_size_updated",
            "status_bar_mobile_container_height",
            "status_bar_mobile_container_height_updated",
            "status_bar_mobile_inout_container_size",
            "status_bar_wifi_signal_size",
            "status_bar_wifi_inout_container_size",
            "status_bar_connected_device_bt_indicator_size",
    };

    private static final String[] CLOCK_DIMENS = {
            "status_bar_clock_size",
            "vivo_statusbar_clock_text_size",
            "vivo_statusbar_clock_text_size_os5_0",
    };

    /** Views that should follow the icon size setting. */
    private static final String[] ICON_VIEW_CLASSES = {
            "com.android.systemui.statusbar.StatusBarIconView",
            "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarIconView",
            "com.vivo.systemui.statusbar.network.VivoMobileSignal",
            "com.vivo.systemui.statusbar.network.VivoVolteIcon",
            "com.vivo.systemui.battery.VivoBatteryIconBaseView",
    };

    /** Views that should follow the clock size setting. */
    private static final String[] CLOCK_VIEW_CLASSES = {
            "com.android.systemui.statusbar.policy.Clock",
            "com.vivo.systemui.statusbar.widget.SideClock",
    };

    private static volatile boolean sInited = false;
    private static volatile boolean sDimsResolved = false;
    private static final Set<Integer> sIconDimIds = new HashSet<Integer>();
    private static final Set<Integer> sClockDimIds = new HashSet<Integer>();

    private static Context sContext;
    private static WeakReference<Object> sProvider = new WeakReference<Object>(null);

    /** Weak registry of status bar views and their kind (icon/clock). */
    private static final Map<View, Integer> sViews =
            Collections.synchronizedMap(new WeakHashMap<View, Integer>());

    /** Top-level status bar views that apply the content insets as padding. */
    private static final Map<View, Boolean> sBarViews =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());

    /*
     * Scales used by the Resources hook. They are frozen at the values that
     * were active when SystemUI started, so every view (including ones
     * created later) always has the same base size. Live changes are applied
     * on top as a view transform.
     */
    private static float sBaseIconScale = 1.00f;
    private static float sBaseClockScale = 1.00f;

    /** Current (target) scales. */
    private static float sIconScale = 1.10f;
    private static float sClockScale = 1.00f;

    private static float sInsetLeftDp = 8f;
    private static float sInsetRightDp = 8f;

    private static final View.OnLayoutChangeListener sLayoutListener =
            new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    applyViewScale(v);
                }
            };

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        ClassLoader classLoader = lpparam.classLoader;

        /*
         * The targets are chosen by what the loaded process contains, not by a
         * fixed package name: OriginOS builds name System UI and the island
         * plugin differently, so the module finds them itself. The manifest
         * declares the default scope (xposedscope), so LSPosed pre-selects the
         * right packages when the module is enabled; if the user picks extra
         * apps in scope, nothing happens there because no matching classes
         * exist.
         */
        if (isIslandProcess(lpparam)) {
            XposedBridge.log(TAG + ": island process detected: "
                    + lpparam.processName + " (" + lpparam.packageName + ")");
            try {
                XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.thisObject instanceof Context) {
                            ensureIslandHookEnv((Context) param.thisObject);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": island app hook failed: " + t);
            }
            hookIsland(classLoader);
            return;
        }

        if (!hasClass(classLoader, STATUS_BAR_INSETS_PROVIDER)
                && !hasClass(classLoader, STATUS_BAR_VIEW_CLASS)) {
            return;
        }
        XposedBridge.log(TAG + ": System UI detected: "
                + lpparam.processName + " (" + lpparam.packageName + ")");

        try {
            XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Context) {
                        init((Context) param.thisObject);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": failed to hook Application.onCreate: " + t);
        }
    }

    /**
     * The island code lives in the System UI plugin. Its classes are the
     * detection marker, so a renamed package is still found; the hooks only
     * activate when the island controller is actually created, which keeps the
     * plugin's other processes untouched.
     */
    private static boolean isIslandProcess(XC_LoadPackage.LoadPackageParam lpparam) {
        return hasClass(lpparam.classLoader, ISLAND_STATE);
    }

    /** True if the class is present in the process that was just loaded. */
    private static boolean hasClass(ClassLoader loader, String name) {
        try {
            Class.forName(name, false, loader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void init(Context context) {
        if (sInited) {
            return;
        }
        sInited = true;

        sContext = context.getApplicationContext();
        if (sContext == null) {
            sContext = context;
        }

        boolean loaded = loadConfig(sContext);
        sBaseIconScale = sIconScale;
        sBaseClockScale = sClockScale;

        XposedBridge.log(TAG + ": loaded left=" + sInsetLeftDp + " right=" + sInsetRightDp
                + " icon=" + sIconScale + " clock=" + sClockScale);

        ClassLoader classLoader = context.getClassLoader();
        hookInsets(classLoader);
        hookDimens();
        hookViewConstructors(classLoader);
        hookStatusBarView(classLoader);
        registerControlReceiver(sContext);
        syncIslandService(sContext);

        if (!loaded) {
            // The companion app may not have started yet right after boot.
            scheduleConfigRetry(sContext);
        }
    }

    /* ------------------------------------------------------------------ */
    /* configuration                                                       */
    /* ------------------------------------------------------------------ */

    private static boolean loadConfig(Context context) {
        final Context ctx = context;
        final int[] values = new int[CONFIG_LEN];
        for (int i = 0; i < CONFIG_LEN; i++) {
            values[i] = -1;
        }

        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                readProvider(ctx, values, true);
            }
        }, "sbar-config");
        reader.start();
        try {
            reader.join(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        applyValues(values);
        return isStatusConfigComplete(values);
    }

    /**
     * Retries reading the provider for a few seconds after boot, in case the
     * companion app process was still cold-starting when SystemUI came up.
     * If values arrive late, they are applied in place.
     */
    private static void scheduleConfigRetry(final Context context) {
        Thread retry = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 12; i++) {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException e) {
                        return;
                    }
                    final int[] values = new int[CONFIG_LEN];
                    for (int v = 0; v < CONFIG_LEN; v++) {
                        values[v] = -1;
                    }
                    readProvider(context, values, false);
                    if (!isStatusConfigComplete(values)) {
                        continue;
                    }
                    applyValues(values);
                    XposedBridge.log(TAG + ": config loaded late left=" + sInsetLeftDp
                            + " right=" + sInsetRightDp
                            + " icon=" + sIconScale + " clock=" + sClockScale);
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            applyInsetsLive();
                            applySizeLive();
                            syncIslandService(context);
                        }
                    });
                    return;
                }
                XposedBridge.log(TAG + ": config provider gave no values, using defaults");
            }
        }, "sbar-config-retry");
        retry.start();
    }

    private static void reloadConfigSync(Context context) {
        int[] values = new int[CONFIG_LEN];
        for (int i = 0; i < CONFIG_LEN; i++) {
            values[i] = -1;
        }
        readProvider(context, values, true);
        applyValues(values);
    }

    private static void readProvider(Context context, int[] values, boolean logFailure) {
        Cursor cursor = null;
        try {
            Uri uri = Uri.parse("content://" + Config.AUTHORITY + "/config");
            cursor = context.getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int count = cursor.getColumnCount();
                for (int i = 0; i < CONFIG_LEN && i < count; i++) {
                    values[i] = cursor.getInt(i);
                }
            }
        } catch (Throwable t) {
            if (logFailure) {
                XposedBridge.log(TAG + ": config provider unavailable: " + t);
            }
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean isStatusConfigComplete(int[] values) {
        return values[0] >= 0 && values[1] >= 0 && values[2] >= 0 && values[3] >= 0;
    }

    private static void applyValues(int[] values) {
        if (isStatusConfigComplete(values)) {
            sInsetLeftDp = clamp(values[0], 0f, 100f, 8f);
            sInsetRightDp = clamp(values[1], 0f, 100f, 8f);
            sIconScale = clamp(values[2] / 100f, 0.20f, 3.00f, 1.10f);
            sClockScale = clamp(values[3] / 100f, 0.20f, 3.00f, 1.00f);
        } else {
            float legacyInset = getFloatProp("persist.sbar.inset_dp", 8f);
            sInsetLeftDp = clamp(getFloatProp("persist.sbar.inset_left_dp", legacyInset),
                    0f, 100f, 8f);
            sInsetRightDp = clamp(getFloatProp("persist.sbar.inset_right_dp", legacyInset),
                    0f, 100f, 8f);
            sIconScale = clamp(getFloatProp("persist.sbar.icon_scale", 1.10f),
                    0.20f, 3.00f, 1.00f);
            sClockScale = clamp(getFloatProp("persist.sbar.clock_scale", 1.00f),
                    0.20f, 3.00f, 1.00f);
        }

        if (values.length > 4 && values[4] >= 0) {
            sIslandPrefEnabled = values[4] != 0;
            sIslandConfigLoaded = true;
        }
        if (values.length > 5 && values[5] >= 0) {
            sIslandTouchReaction = values[5] != 0;
            sIslandConfigLoaded = true;
        }
        if (values.length > 6 && values[6] >= 0) {
            sClockSeconds = values[6] != 0;
        }
        if (values.length > 7 && values[7] >= 0) {
            sIslandWidthPct = (int) clamp(values[7], Config.ISLAND_SIZE_MIN,
                    Config.ISLAND_WIDTH_MAX, Config.DEF_ISLAND_WIDTH);
        }
        if (values.length > 8 && values[8] >= 0) {
            sIslandHeightPct = (int) clamp(values[8], Config.ISLAND_SIZE_MIN,
                    Config.ISLAND_HEIGHT_MAX, Config.DEF_ISLAND_HEIGHT);
        }
        if (values.length > 9 && values[9] >= 0) {
            sIslandYDp = (int) clamp(values[9], Config.ISLAND_Y_MIN,
                    Config.ISLAND_Y_MAX, Config.DEF_ISLAND_Y);
        }
        if (sIslandConfigLoaded) {
            // The legacy property remains an emergency master switch.
            if (getIntProp("persist.sbar.island_enabled", 1) == 0) {
                sIslandPrefEnabled = false;
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* position                                                            */
    /* ------------------------------------------------------------------ */

    private static void hookInsets(ClassLoader classLoader) {
        try {
            Class<?> provider = XposedHelpers.findClass(
                    STATUS_BAR_INSETS_PROVIDER, classLoader);

            Set<XC_MethodHook.Unhook> hooked = XposedBridge.hookAllMethods(
                    provider, "getAndSetCalculatedAreaForRotation", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object result = param.getResult();
                            if (!(result instanceof Rect)) {
                                return;
                            }

                            sProvider = new WeakReference<Object>(param.thisObject);

                            if (!sDimsResolved && param.thisObject != null) {
                                try {
                                    Object ctx = XposedHelpers.getObjectField(
                                            param.thisObject, "context");
                                    if (ctx instanceof Context) {
                                        resolveDims(((Context) ctx).getResources());
                                    }
                                } catch (Throwable ignored) {
                                }
                            }

                            applyInsetsToRect((Rect) result, param.args);
                        }
                    });

            if (hooked != null && !hooked.isEmpty()) {
                XposedBridge.log(TAG + ": insets hooked");
            } else {
                XposedBridge.log(TAG + ": insets method not found");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": insets hook failed: " + t);
        }
    }

    private static void applyInsetsToRect(Rect rect, Object[] args) {
        float density = 3.5f;
        if (args != null && args.length > 2 && args[2] instanceof Resources) {
            density = ((Resources) args[2]).getDisplayMetrics().density;
        }

        int leftPx = Math.round(sInsetLeftDp * density);
        int rightPx = Math.round(sInsetRightDp * density);
        if (leftPx <= 0 && rightPx <= 0) {
            XposedBridge.log(TAG + ": insets rect untouched l=" + rect.left
                    + " r=" + rect.right + " (0 dp)");
            return;
        }
        if (rect.width() <= leftPx + rightPx + 8) {
            return;
        }
        rect.left += leftPx;
        rect.right -= rightPx;
        XposedBridge.log(TAG + ": insets applied " + sInsetLeftDp + "/" + sInsetRightDp
                + " dp -> rect l=" + rect.left + " r=" + rect.right);
    }

    /* ------------------------------------------------------------------ */
    /* size                                                                */
    /* ------------------------------------------------------------------ */

    private static void hookDimens() {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.args == null || param.args.length == 0) {
                    return;
                }
                Object arg0 = param.args[0];
                if (!(arg0 instanceof Integer)) {
                    return;
                }
                int id = (Integer) arg0;

                if (!sDimsResolved) {
                    Object self = param.thisObject;
                    if (self instanceof Resources) {
                        resolveDims((Resources) self);
                    }
                }

                float scale;
                if (sIconDimIds.contains(id)) {
                    scale = sBaseIconScale;
                } else if (sClockDimIds.contains(id)) {
                    scale = sBaseClockScale;
                } else {
                    return;
                }
                if (scale == 1.0f) {
                    return;
                }

                Object result = param.getResult();
                if (result instanceof Integer) {
                    int value = (Integer) result;
                    int scaled = Math.round(value * scale);
                    if (scaled != value) {
                        param.setResult(scaled);
                    }
                } else if (result instanceof Float) {
                    param.setResult(((Float) result) * scale);
                }
            }
        };

        try {
            XposedBridge.hookAllMethods(Resources.class, "getDimensionPixelSize", hook);
            XposedBridge.hookAllMethods(Resources.class, "getDimensionPixelOffset", hook);
            XposedBridge.hookAllMethods(Resources.class, "getDimension", hook);
            XposedBridge.log(TAG + ": dimens hooked");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": dimens hook failed: " + t);
        }
    }

    private static void hookViewConstructors(ClassLoader classLoader) {
        int hooked = 0;
        for (String className : ICON_VIEW_CLASSES) {
            hooked += hookViewClass(classLoader, className, TYPE_ICON);
        }
        for (String className : CLOCK_VIEW_CLASSES) {
            hooked += hookViewClass(classLoader, className, TYPE_CLOCK);
        }
        XposedBridge.log(TAG + ": tracked view classes: " + hooked);
    }

    private static int hookViewClass(ClassLoader classLoader, String className, final int type) {
        try {
            Class<?> clazz = XposedHelpers.findClass(className, classLoader);
            XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        trackView((View) param.thisObject, type);
                    }
                }
            });
            return 1;
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": no view class " + className + ": " + t);
            return 0;
        }
    }

    /**
     * The status bar applies the content insets as padding in
     * {@code PhoneStatusBarView.updateSafeInsets()}. That method only runs on
     * configuration changes and at startup, so live "Apply" must call it
     * explicitly after the insets provider was updated.
     */
    private static void hookStatusBarView(ClassLoader classLoader) {
        try {
            Class<?> clazz = XposedHelpers.findClass(
                    STATUS_BAR_VIEW_CLASS,
                    classLoader);
            XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        sBarViews.put((View) param.thisObject, Boolean.TRUE);
                    }
                }
            });
            XposedBridge.log(TAG + ": status bar view hooked");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": status bar view hook failed: " + t);
        }
    }

    private static void trackView(View view, int type) {
        if (sViews.containsKey(view)) {
            return;
        }
        sViews.put(view, type);
        view.addOnLayoutChangeListener(sLayoutListener);
        applyViewScale(view);
    }

    private static void applyViewScale(View view) {
        if (view == null) {
            return;
        }
        Integer type = sViews.get(view);
        if (type == null) {
            return;
        }

        float target = type == TYPE_CLOCK ? sClockScale : sIconScale;
        float base = type == TYPE_CLOCK ? sBaseClockScale : sBaseIconScale;
        float factor = base > 0.01f ? target / base : target;
        if (factor < 0.20f) {
            factor = 0.20f;
        } else if (factor > 3.00f) {
            factor = 3.00f;
        }

        int width = view.getWidth();
        int height = view.getHeight();
        if (width > 0) {
            view.setPivotX(width / 2f);
        }
        if (height > 0) {
            view.setPivotY(height / 2f);
        }
        view.setScaleX(factor);
        view.setScaleY(factor);
    }

    private static void applySizeLive() {
        List<View> views;
        synchronized (sViews) {
            views = new ArrayList<View>(sViews.keySet());
        }
        for (View view : views) {
            applyViewScale(view);
        }
    }

    private static void resolveDims(Resources res) {
        if (sDimsResolved || res == null) {
            return;
        }
        synchronized (SbarModule.class) {
            if (sDimsResolved) {
                return;
            }
            int found = 0;
            for (String name : ICON_DIMENS) {
                int id = resolve(res, name);
                if (id != 0) {
                    sIconDimIds.add(id);
                    found++;
                }
            }
            for (String name : CLOCK_DIMENS) {
                int id = resolve(res, name);
                if (id != 0) {
                    sClockDimIds.add(id);
                    found++;
                }
            }
            if (found > 0) {
                sDimsResolved = true;
                XposedBridge.log(TAG + ": resolved " + found + " dimens"
                        + " (icons=" + sIconDimIds.size()
                        + ", clock=" + sClockDimIds.size() + ")");
            }
        }
    }

    private static int resolve(Resources res, String name) {
        try {
            return res.getIdentifier(name, "dimen", SYSTEMUI);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /* ------------------------------------------------------------------ */
    /* apply                                                               */
    /* ------------------------------------------------------------------ */

    private static void registerControlReceiver(final Context context) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String action = intent != null ? intent.getAction() : null;

                if (Config.ACTION_PING.equals(action)) {
                    sendAck(ctx, Config.ACK_PING);
                    return;
                }

                if (Config.ACTION_RESTART.equals(action)) {
                    XposedBridge.log(TAG + ": restart requested");
                    sendAck(ctx, Config.ACK_RESTART);
                    scheduleRestart();
                    return;
                }

                XposedBridge.log(TAG + ": apply requested (no restart)");
                reloadConfigSync(ctx);
                applyClockSeconds(ctx);
                applyInsetsLive();
                applySizeLive();
                forwardApplyToPlugin(ctx);
                syncIslandService(ctx);
                XposedBridge.log(TAG + ": applied left=" + sInsetLeftDp + " right=" + sInsetRightDp
                        + " icon=" + sIconScale + " clock=" + sClockScale
                        + " island=" + islandEnabled() + " seconds=" + sClockSeconds
                        + " pill=" + sIslandWidthPct + "x" + sIslandHeightPct);
                sendAck(ctx, Config.ACK_APPLY);
            }
        };

        try {
            IntentFilter filter = new IntentFilter(Config.ACTION_APPLY);
            filter.addAction(Config.ACTION_RESTART);
            filter.addAction(Config.ACTION_PING);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            XposedBridge.log(TAG + ": control receiver registered");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": control receiver failed: " + t);
        }
    }

    private static void sendAck(Context context, String reason) {
        try {
            Intent ack = new Intent(Config.ACTION_ACK);
            ack.setPackage(APP_PACKAGE);
            ack.putExtra(Config.EXTRA_ACK_REASON, reason);
            context.sendBroadcast(ack);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": ack failed: " + t);
        }
    }

    /**
     * Mirrors the clock-seconds switch into {@code Settings.Secure}, where both
     * the stock status bar clock and the island update monitor listen for it.
     * SystemUI already holds WRITE_SECURE_SETTINGS, so no app permission is
     * needed.
     */
    private static void applyClockSeconds(Context context) {
        try {
            android.content.ContentResolver resolver = context.getContentResolver();
            int target = sClockSeconds ? 1 : 0;
            int current = android.provider.Settings.Secure.getInt(
                    resolver, Config.K_CLOCK_SECONDS, 0);
            if (current != target) {
                android.provider.Settings.Secure.putInt(
                        resolver, Config.K_CLOCK_SECONDS, target);
                XposedBridge.log(TAG + ": clock seconds -> " + target);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": clock seconds failed: " + t);
        }
    }

    /** Tells the island process that the settings changed. */
    private static void forwardApplyToPlugin(Context context) {
        try {
            Intent intent = new Intent(Config.ACTION_APPLY);
            intent.setPackage(PLUGIN);
            context.sendBroadcast(intent);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island apply forward failed: " + t);
        }
    }

    /**
     * Recomputes the cached status bar content area, notifies listeners and
     * makes the status bar view re-apply its padding, which moves the clock
     * and icons in place.
     */
    private static void applyInsetsLive() {
        Object provider = sProvider.get();
        if (provider != null) {
            try {
                XposedHelpers.callMethod(provider, "onDensityOrFontScaleChanged");
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": live insets refresh failed: " + t);
            }
        } else {
            XposedBridge.log(TAG + ": insets provider not captured yet");
        }

        List<View> bars;
        synchronized (sBarViews) {
            bars = new ArrayList<View>(sBarViews.keySet());
        }
        int updated = 0;
        for (View bar : bars) {
            if (bar == null) {
                continue;
            }
            try {
                XposedHelpers.callMethod(bar, "updateSafeInsets");
                updated++;
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": bar padding update failed: " + t);
            }
        }
        XposedBridge.log(TAG + ": live insets views=" + updated);
    }

    private static void scheduleRestart() {
        Thread restart = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(600);
                } catch (InterruptedException ignored) {
                }
                Process.killProcess(Process.myPid());
            }
        }, "sbar-restart");
        restart.start();
    }

    /* ------------------------------------------------------------------ */
    /* camera island                                                       */
    /* ------------------------------------------------------------------ */

    /**
     * Loads the module settings inside the island process and starts
     * listening for live "Apply" requests. The island process is separate
     * from System UI, so it needs its own copy of the configuration.
     */
    private static void ensureIslandHookEnv(Context context) {
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        if (sContext == null) {
            sContext = app;
        }
        registerIslandControlReceiver(app);

        if (sIslandConfigLoaded || sIslandConfigLoading) {
            return;
        }
        sIslandConfigLoading = true;

        final Context ctx = app;
        final boolean loaded = loadConfig(ctx);
        sIslandConfigLoading = false;
        sIslandConfigLoaded = true;

        XposedBridge.log(TAG + ": island config loaded (provider=" + loaded
                + ", enabled=" + sIslandPrefEnabled
                + ", touch=" + sIslandTouchReaction + ")");

        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                applyIslandStateLive();
            }
        });

        if (!loaded) {
            scheduleIslandConfigRetry(ctx);
        }
    }

    /** Non-blocking variant used when the controller appears before init. */
    private static void ensureIslandHookEnvAsync(Context context) {
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        if (sContext == null) {
            sContext = app;
        }
        registerIslandControlReceiver(app);
        if (sIslandConfigLoaded || sIslandConfigLoading) {
            return;
        }
        sIslandConfigLoading = true;

        final Context ctx = app;
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                boolean loaded = loadConfig(ctx);
                sIslandConfigLoading = false;
                sIslandConfigLoaded = true;
                XposedBridge.log(TAG + ": island config loaded async (provider=" + loaded
                        + ", enabled=" + sIslandPrefEnabled
                        + ", touch=" + sIslandTouchReaction + ")");
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        applyIslandStateLive();
                    }
                });
                if (!loaded) {
                    scheduleIslandConfigRetry(ctx);
                }
            }
        }, "sbar-island-config");
        reader.start();
    }

    private static void scheduleIslandConfigRetry(final Context context) {
        Thread retry = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 10; i++) {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException e) {
                        return;
                    }
                    final int[] values = new int[CONFIG_LEN];
                    for (int v = 0; v < CONFIG_LEN; v++) {
                        values[v] = -1;
                    }
                    readProvider(context, values, false);
                    if (values[4] < 0 && values[5] < 0) {
                        continue;
                    }
                    applyValues(values);
                    XposedBridge.log(TAG + ": island config loaded late (enabled="
                            + sIslandPrefEnabled + ", touch=" + sIslandTouchReaction + ")");
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            applyIslandStateLive();
                        }
                    });
                    return;
                }
            }
        }, "sbar-island-config-retry");
        retry.start();
    }

    private static void registerIslandControlReceiver(final Context context) {
        if (sIslandConfigReceiverRegistered) {
            return;
        }
        sIslandConfigReceiverRegistered = true;

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String action = intent != null ? intent.getAction() : null;
                if (!Config.ACTION_APPLY.equals(action)) {
                    return;
                }
                reloadConfigSync(ctx);
                XposedBridge.log(TAG + ": island apply received (enabled="
                        + islandEnabled() + ", touch=" + islandTouchReactionEnabled() + ")");
                applyIslandStateLive();
            }
        };

        try {
            IntentFilter filter = new IntentFilter(Config.ACTION_APPLY);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            XposedBridge.log(TAG + ": island control receiver registered");
        } catch (Throwable t) {
            sIslandConfigReceiverRegistered = false;
            XposedBridge.log(TAG + ": island control receiver failed: " + t);
        }
    }

    /** Applies the current on/off state to the live island window. */
    private static void applyIslandStateLive() {
        boolean enabled = islandEnabled();
        boolean show = canShowIsland();
        if (!show) {
            cancelIslandPress();
        }
        setIslandStateForced(show);

        Object controller = sIslandController.get();
        if (controller != null) {
            try {
                XposedHelpers.callMethod(controller, "forceIslandVisible", show);
                XposedBridge.log(TAG + ": island live state=" + show);
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": island live state failed: " + t);
            }
        }

        if (show) {
            refreshIslandPill();
        }
        refreshIslandTouchRegion();
    }

    /** Recomputes the touchable region after the reaction setting changed. */
    private static void refreshIslandTouchRegion() {
        Class<?> touchRegion = sIslandTouchRegionClass;
        if (touchRegion == null) {
            return;
        }
        try {
            Method getInstance = touchRegion.getMethod("getInstance");
            Object manager = getInstance.invoke(null);
            if (manager != null) {
                // Both methods are private in the stock manager; Xposed can
                // still reach them and this recomputes the region in place.
                XposedHelpers.callMethod(manager, "calculateTouchableRegion");
                XposedHelpers.callMethod(manager, "notifyIslandTouchableRegionToHost");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island touch refresh failed: " + t);
        }
    }

    private static void setIslandStateForced(boolean forced) {
        Class<?> stateClass = sIslandStateClass;
        if (stateClass == null) {
            return;
        }
        try {
            XposedHelpers.setStaticBooleanField(stateClass, "mIslandDataExist", forced);
            XposedHelpers.setStaticBooleanField(stateClass, "mForceIslandVisible", forced);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island state force failed: " + t);
        }
    }

    private static void captureIslandController(Object controller) {
        if (controller == null) {
            return;
        }
        Object current = sIslandController.get();
        if (current != controller) {
            sIslandController = new WeakReference<Object>(controller);
        }
        if (!sIslandConfigLoaded && !sIslandConfigLoading) {
            Context context = null;
            try {
                Object value = XposedHelpers.getObjectField(controller, "mContext");
                if (value instanceof Context) {
                    context = (Context) value;
                }
            } catch (Throwable ignored) {
            }
            if (context != null) {
                ensureIslandHookEnvAsync(context);
            }
        }
    }

    /**
     * Makes the native OriginOS island a permanently visible black pill.
     *
     * The stock island only draws while there is island data; without data it
     * collapses to a 20 dp circle hidden into the camera cutout. Two things
     * are done here:
     *
     *  1. the controller is not allowed to hide the island view while the
     *     screen is awake in portrait;
     *  2. while the island state is STATE_NONE, the native capsule bounds are
     *     replaced with a 104 x capsule-height pill, so the very same native
     *     drawing/animating code renders the idle pill and still animates to
     *     the expanded layout when real island data arrives.
     *
     * Nothing is drawn on top: the native window, its black paint and all of
     * its animations stay in charge.
     */
    private static void hookIsland(ClassLoader classLoader) {
        if (sIslandHooked) {
            return;
        }
        synchronized (SbarModule.class) {
            if (sIslandHooked) {
                return;
            }
            sIslandHooked = true;

            try {
                sIslandStateClass = XposedHelpers.findClass(ISLAND_STATE, classLoader);
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": island state class missing: " + t);
            }

            try {
                Class<?> controller = XposedHelpers.findClass(ISLAND_CONTROLLER, classLoader);

                /*
                 * The native visibility condition is
                 * (force || !statusBarVisible || portrait) && islandDataExist
                 * && !aod. Feeding it our own "data exists" state is what keeps
                 * the window on screen between real island sessions; the stock
                 * code then runs its normal show/hide animation itself.
                 * When the user turns the island off in the app we clear the
                 * flags again so the unmodified stock logic can hide it.
                 */
                XposedBridge.hookAllMethods(controller, "apply", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        captureIslandController(param.thisObject);
                        if (canShowIsland()) {
                            forceIslandState();
                        } else {
                            setIslandStateForced(false);
                        }
                    }
                });

                XposedBridge.hookAllMethods(controller, "applyVisible", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        captureIslandController(param.thisObject);
                        forceIslandVisible(param.thisObject);
                        applyIslandYOffset(param.thisObject);
                    }
                });

                /*
                 * Vertical position: the island lives in its own window, so the
                 * Y setting is applied to the window LayoutParams right before
                 * the native code pushes them to WindowManager.
                 */
                XposedBridge.hookAllMethods(controller, "applyHeight", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        applyIslandYOffset(param.thisObject);
                    }
                });
                XposedBridge.log(TAG + ": island height hook installed");

                XposedBridge.hookAllMethods(controller, "applyIslandViewGoneIfNeed",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (canShowIsland()) {
                                    param.setResult(null);
                                }
                            }
                        });

                XposedBridge.hookAllMethods(controller, "checkVisibleForNoData",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (canShowIsland()) {
                                    param.setResult(null);
                                }
                            }
                        });

                XposedBridge.log(TAG + ": island controller hooked");
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": island controller hook failed: " + t);
            }

            try {
                Class<?> animator = XposedHelpers.findClass(ISLAND_ANIMATOR, classLoader);
                XposedBridge.hookAllMethods(animator, "calculateBounds", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        applyIdlePill(param);
                    }
                });
                XposedBridge.log(TAG + ": island animator hooked");
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": island animator hook failed: " + t);
            }

            /*
             * Optional press feedback on the idle pill. The hook only observes
             * the event after the native view handled it, so panel swipes and
             * all stock gestures keep working exactly as before.
             */
            try {
                Class<?> islandView = XposedHelpers.findClass(ISLAND_VIEW, classLoader);
                XposedBridge.hookAllMethods(islandView, "dispatchTouchEvent",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                handleIslandTouchReaction(param);
                            }
                        });
                XposedBridge.log(TAG + ": island view touch hooked");
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": island view touch hook failed: " + t);
            }

            /*
             * In STATE_NONE the stock manager removes its internal-insets
             * listener, which makes the whole 1260 x 168 px island window
             * touchable and blocks the status bar gestures. Keep the listener
             * installed: the native code then limits touches to the current
             * capsule bounds (the idle pill, or the expanded island).
             */
            try {
                Class<?> touchRegion =
                        XposedHelpers.findClass(ISLAND_TOUCH_REGION, classLoader);
                sIslandTouchRegionClass = touchRegion;
                XposedBridge.hookAllMethods(touchRegion, "updateTouchableRegion",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!islandEnabled() || param.args.length == 0) {
                                    return;
                                }
                                if (Boolean.FALSE.equals(param.args[0])) {
                                    param.args[0] = Boolean.TRUE;
                                }
                            }
                        });
                /*
                 * The stock code only installs the internal-insets listener
                 * when the first real island data arrives (state 0 -> capsule).
                 * With no data the listener is never installed, so our forced
                 * visible window keeps its default full-frame touchable region
                 * and swallows status bar swipes. Install it right after init.
                 */
                XposedBridge.hookAllMethods(touchRegion, "init",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                if (!islandEnabled()) {
                                    return;
                                }
                                try {
                                    XposedHelpers.callMethod(param.thisObject,
                                            "updateTouchableRegion", true);
                                    XposedBridge.log(TAG
                                            + ": island touch region listener installed");
                                } catch (Throwable t) {
                                    XposedBridge.log(TAG
                                            + ": island touch region install failed: " + t);
                                }
                            }
                        });
                /*
                 * In the idle state the pill is normally touch-transparent,
                 * so the status bar receives swipes even when the gesture
                 * starts on the pill. When the press reaction is enabled the
                 * native pill region stays active instead; the native gesture
                 * code still forwards panel drags, so pulling down works.
                 */
                XposedBridge.hookAllMethods(touchRegion, "calculateTouchableRegion",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                if (!islandEnabled()
                                        || islandTouchReactionEnabled()
                                        || !(param.getResult() instanceof android.graphics.Region)) {
                                    return;
                                }
                                try {
                                    int state = XposedHelpers.getIntField(
                                            param.thisObject, "mIslandState");
                                    if (state == 0) {
                                        ((android.graphics.Region) param.getResult()).setEmpty();
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        });
                XposedBridge.log(TAG + ": island touch region hooked");
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": island touch region hook failed: " + t);
            }
        }
    }

    private static volatile int sIslandBindGen = 0;

    private static void syncIslandService(Context context) {
        if (sIslandConfigLoaded && islandEnabled()) {
            bindIslandService(context);
        } else {
            unbindIslandService();
        }
    }

    /**
     * Binds the island service and keeps the binding for the lifetime of
     * SystemUI. Bound services cannot be destroyed by the system while a
     * client is attached, which is exactly what the resident pill needs.
     */
    private static void bindIslandService(final Context context) {
        if (sIslandBindStarted || !sIslandConfigLoaded || !islandEnabled()) {
            return;
        }
        sIslandBindStarted = true;

        final int generation = ++sIslandBindGen;
        final Handler handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(new Runnable() {
            private int attempts = 0;

            @Override
            public void run() {
                if (generation != sIslandBindGen || !islandEnabled()) {
                    return;
                }
                attempts++;
                try {
                    Intent intent = new Intent();
                    intent.setComponent(new ComponentName(PLUGIN, ISLAND_SERVICE));
                    ServiceConnection connection = new ServiceConnection() {
                        @Override
                        public void onServiceConnected(ComponentName name, IBinder service) {
                            if (!sIslandBindLogged) {
                                sIslandBindLogged = true;
                                XposedBridge.log(TAG + ": island service bound");
                            }
                        }

                        @Override
                        public void onServiceDisconnected(ComponentName name) {
                            XposedBridge.log(TAG + ": island service disconnected");
                        }
                    };
                    boolean ok = context.bindService(intent, connection,
                            Context.BIND_AUTO_CREATE);
                    if (ok) {
                        if (generation == sIslandBindGen) {
                            sIslandConnection = connection;
                        } else {
                            try {
                                context.unbindService(connection);
                            } catch (Throwable ignored) {
                            }
                        }
                        return;
                    }
                } catch (Throwable t) {
                    XposedBridge.log(TAG + ": island bind failed: " + t);
                }
                if (attempts < 40) {
                    handler.postDelayed(this, 3000);
                }
            }
        }, 2000);
    }

    /** Drops the binding so the island process can go away when disabled. */
    private static void unbindIslandService() {
        sIslandBindGen++;
        sIslandBindStarted = false;
        ServiceConnection connection = sIslandConnection;
        sIslandConnection = null;
        if (connection == null) {
            return;
        }
        Context context = sContext;
        if (context == null) {
            return;
        }
        try {
            context.unbindService(connection);
            XposedBridge.log(TAG + ": island service unbound");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island unbind failed: " + t);
        }
    }

    /**
     * Marks the island as having data so that the native controller shows its
     * window. The flag is only a visibility input; the actual capsule content
     * stays whatever the real island state is (STATE_NONE -> idle pill).
     */
    private static void forceIslandState() {
        if (!canShowIsland()) {
            return;
        }
        setIslandStateForced(true);
    }

    private static boolean canShowIsland() {
        return islandEnabled() && isPortrait() && !isAod();
    }

    /**
     * The pill is a portrait-only feature: the stock status bar hides the island
     * in landscape and only leaves the camera cutout itself, so the module must
     * not keep forcing it there. Native state is the source of truth; the
     * application resources are only a fallback before the first rotation.
     */
    private static boolean isPortrait() {
        Class<?> stateClass = sIslandStateClass;
        if (stateClass != null) {
            try {
                return XposedHelpers.getStaticBooleanField(stateClass, "mPortrait");
            } catch (Throwable ignored) {
            }
        }
        Context context = sContext;
        if (context != null) {
            try {
                return context.getResources().getConfiguration().orientation
                        == android.content.res.Configuration.ORIENTATION_PORTRAIT;
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    private static boolean isAod() {
        Class<?> stateClass = sIslandStateClass;
        if (stateClass == null) {
            return false;
        }
        try {
            return XposedHelpers.getStaticBooleanField(stateClass, "mEnterAod");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean islandEnabled() {
        // The legacy property stays as an emergency master switch.
        if (getIntProp("persist.sbar.island_enabled", 1) == 0) {
            return false;
        }
        return sIslandPrefEnabled;
    }

    private static boolean islandTouchReactionEnabled() {
        return islandEnabled() && sIslandTouchReaction;
    }

    private static void forceIslandVisible(Object controller) {
        if (controller == null || !canShowIsland()) {
            return;
        }
        try {
            Object viewObject = XposedHelpers.getObjectField(controller, "mIslandView");
            if (!(viewObject instanceof View)) {
                return;
            }
            View view = (View) viewObject;
            if (view.getResources().getConfiguration().orientation
                    != android.content.res.Configuration.ORIENTATION_PORTRAIT) {
                return;
            }

            boolean controllerVisible =
                    XposedHelpers.getBooleanField(controller, "mVisible");
            if (controllerVisible && view.getVisibility() == View.VISIBLE) {
                // The native controller is already showing (or animating) it.
                return;
            }

            boolean needShow = view.getVisibility() != View.VISIBLE
                    || view.getAlpha() < 0.99f;
            if (needShow) {
                view.animate().cancel();
                view.setAlpha(1f);
                view.setVisibility(View.VISIBLE);

                Object container = XposedHelpers.getObjectField(view, "capsuleContainer");
                if (container != null) {
                    XposedHelpers.callMethod(container, "requestContentUpdate");
                }
                if (!sForceLogged) {
                    sForceLogged = true;
                    XposedBridge.log(TAG + ": island forced visible");
                }
            }
            XposedHelpers.setBooleanField(controller, "mVisible", true);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island show failed: " + t);
        }
    }

    /**
     * Replaces the STATE_NONE capsule with the idle pill. The method gets the
     * main and sub {@code CapsuleBoundary} objects plus the target state.
     * Only the main boundary is widened (like the reference implementation);
     * the sub capsule is a small circle inside it, so their union is one pill.
     */
    private static void applyIdlePill(XC_MethodHook.MethodHookParam param) {
        try {
            Object[] args = param.args;
            if (args == null || args.length < 3 || args[0] == null) {
                return;
            }
            if (!(args[2] instanceof Integer)) {
                return;
            }
            int targetState = (Integer) args[2];
            if (targetState != 0) {
                cancelIslandPress();
                return;
            }
            if (!canShowIsland()) {
                cancelIslandPress();
                return;
            }

            Object animator = param.thisObject;
            if (animator != null) {
                sIslandAnimator = new WeakReference<Object>(animator);
            }
            int capsuleHeight = XposedHelpers.getIntField(animator, "mCapsuleHeight");
            if (capsuleHeight <= 0) {
                return;
            }

            Object container = XposedHelpers.getObjectField(animator, "mContainer");
            if (!(container instanceof View)) {
                return;
            }
            View view = (View) container;
            if (view.getResources().getConfiguration().orientation
                    != android.content.res.Configuration.ORIENTATION_PORTRAIT) {
                return;
            }

            float widthScale = sIslandWidthPct / 100f;
            float heightScale = sIslandHeightPct / 100f;
            float halfWidth = pillHalfWidthPx(view) * widthScale;
            float halfHeight = capsuleHeight * heightScale / 2f;

            setFloatField(args[0], "left", halfWidth);
            setFloatField(args[0], "right", halfWidth);
            setFloatField(args[0], "top", halfHeight);
            setFloatField(args[0], "bottom", halfHeight);
            setFloatField(args[0], "xOffset", 0f);
            setFloatField(args[0], "yOffset", 0f);

            /*
             * The sub capsule is the small circle inside the pill. It has to
             * follow the height scale too, otherwise it would keep the native
             * diameter and the pill could never get shorter than stock.
             */
            if (args.length > 1 && args[1] != null) {
                float subRadius = Math.max(
                        getFloatField(args[1], "left"),
                        getFloatField(args[1], "right")) * heightScale;
                setFloatField(args[1], "left", subRadius);
                setFloatField(args[1], "right", subRadius);
                setFloatField(args[1], "top", halfHeight);
                setFloatField(args[1], "bottom", halfHeight);
            }

            if (!sPillAppliedLogged) {
                sPillAppliedLogged = true;
                XposedBridge.log(TAG + ": island idle pill halfWidth=" + halfWidth
                        + " halfHeight=" + halfHeight
                        + " scale=" + sIslandWidthPct + "x" + sIslandHeightPct);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island pill failed: " + t);
        }
    }

    /** Recomputes the pill after the width/height settings changed. */
    private static void refreshIslandPill() {
        Object animator = sIslandAnimator.get();
        if (animator == null) {
            return;
        }
        try {
            XposedHelpers.callMethod(animator, "updateCapsuleBounds");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island pill refresh failed: " + t);
        }
    }

    /**
     * Moves the native island window vertically. The stock window is anchored
     * to the top edge, so a positive offset pushes the pill down while keeping
     * its horizontal centering and the camera cutout untouched.
     */
    private static void applyIslandYOffset(Object controller) {
        if (controller == null) {
            return;
        }
        try {
            Object lp = XposedHelpers.getObjectField(controller, "mLpChanged");
            if (lp == null) {
                return;
            }
            if (sIslandBaseY < 0f) {
                if (sIslandYDp == 0) {
                    // Keep the stock position completely untouched.
                    return;
                }
                Object live = XposedHelpers.getObjectField(controller, "mLp");
                sIslandBaseY = (float) XposedHelpers.getIntField(
                        live != null ? live : lp, "y");
            }
            int y = Math.round(sIslandBaseY + sIslandYDp * densityOf(controller));
            XposedHelpers.setIntField(lp, "y", y);
            if (!sIslandYLogged) {
                sIslandYLogged = true;
                XposedBridge.log(TAG + ": island y base=" + sIslandBaseY
                        + " setting=" + sIslandYDp + " -> " + y);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": island y offset failed: " + t);
        }
    }

    private static float densityOf(Object controller) {
        try {
            Object ctx = XposedHelpers.getObjectField(controller, "mContext");
            if (ctx instanceof Context) {
                return ((Context) ctx).getResources().getDisplayMetrics().density;
            }
        } catch (Throwable ignored) {
        }
        Context context = sContext;
        if (context != null) {
            return context.getResources().getDisplayMetrics().density;
        }
        return 3.5f;
    }

    /** Half of the native idle island width (52 dp on this device). */
    private static float pillHalfWidthPx(View view) {
        Resources res = view.getResources();
        int id = res.getIdentifier("atom_is1and_min_width_half", "dimen", PLUGIN);
        if (id == 0) {
            id = res.getIdentifier("atom_island_min_width_half", "dimen", PLUGIN);
        }
        if (id != 0) {
            return res.getDimensionPixelSize(id);
        }
        return 52f * res.getDisplayMetrics().density;
    }

    /* ------------------------------------------------------------------ */
    /* island press reaction                                               */
    /* ------------------------------------------------------------------ */

    /**
     * Observes touches on the island window: the pill shrinks slightly while
     * the finger is down and a long press fires the native long-press haptic.
     * The event is never consumed, so the stock gesture handling (including
     * pulling down the notification panel) is untouched.
     */
    private static void handleIslandTouchReaction(XC_MethodHook.MethodHookParam param) {
        if (!islandTouchReactionEnabled()) {
            if (sIslandPressed) {
                cancelIslandPress();
            }
            return;
        }
        if (param.args == null || param.args.length == 0
                || !(param.args[0] instanceof MotionEvent)) {
            return;
        }

        int state = islandStateOf(param.thisObject);
        if (state != 0) {
            if (sIslandPressed) {
                cancelIslandPress();
            }
            return;
        }

        MotionEvent event = (MotionEvent) param.args[0];
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            View container = islandContainerOf(param.thisObject);
            if (container == null) {
                return;
            }
            sIslandPressed = true;
            sIslandDownX = event.getRawX();
            sIslandDownY = event.getRawY();
            sIslandPressView = new WeakReference<View>(container);
            animateIslandPress(container, 0.90f, 90);
            scheduleIslandLongPress(container);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (!sIslandPressed) {
                return;
            }
            View container = sIslandPressView.get();
            if (container == null) {
                cancelIslandPress();
                return;
            }
            float dx = event.getRawX() - sIslandDownX;
            float dy = event.getRawY() - sIslandDownY;
            int slop = ViewConfiguration.get(container.getContext()).getScaledTouchSlop();
            if (dx * dx + dy * dy > (float) slop * (float) slop) {
                cancelIslandPress();
            }
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            cancelIslandPress();
        }
    }

    private static int islandStateOf(Object islandView) {
        try {
            Object controller = XposedHelpers.getObjectField(islandView, "stateController");
            if (controller != null) {
                Object state = XposedHelpers.callMethod(controller, "getState");
                if (state instanceof Integer) {
                    return (Integer) state;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static View islandContainerOf(Object islandView) {
        try {
            Object container = XposedHelpers.getObjectField(islandView, "capsuleContainer");
            if (container instanceof View) {
                return (View) container;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void animateIslandPress(View container, float scale, long duration) {
        try {
            int width = container.getWidth();
            int height = container.getHeight();
            if (width > 0 && height > 0) {
                container.setPivotX(width / 2f);
                container.setPivotY(height / 2f);
            }
            container.animate().cancel();
            container.animate()
                    .scaleX(scale)
                    .scaleY(scale)
                    .setDuration(duration)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } catch (Throwable ignored) {
        }
    }

    private static void scheduleIslandLongPress(final View container) {
        cancelIslandLongPress();
        Runnable runnable = new Runnable() {
            @Override
            public void run() {
                if (!sIslandPressed || !islandTouchReactionEnabled()) {
                    return;
                }
                try {
                    container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                } catch (Throwable ignored) {
                }
            }
        };
        sIslandLongPressRunnable = runnable;
        int timeout;
        try {
            timeout = ViewConfiguration.get(container.getContext()).getLongPressTimeout();
        } catch (Throwable t) {
            timeout = 500;
        }
        islandHandler().postDelayed(runnable, timeout);
    }

    private static void cancelIslandLongPress() {
        Runnable runnable = sIslandLongPressRunnable;
        sIslandLongPressRunnable = null;
        if (runnable != null) {
            try {
                islandHandler().removeCallbacks(runnable);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void cancelIslandPress() {
        sIslandPressed = false;
        cancelIslandLongPress();

        View container = sIslandPressView.get();
        sIslandPressView = new WeakReference<View>(null);
        if (container == null) {
            return;
        }
        animateIslandPress(container, 1f, 190);
    }

    private static Handler islandHandler() {
        Handler handler = sIslandHandler;
        if (handler == null) {
            synchronized (SbarModule.class) {
                handler = sIslandHandler;
                if (handler == null) {
                    handler = new Handler(Looper.getMainLooper());
                    sIslandHandler = handler;
                }
            }
        }
        return handler;
    }

    private static void setFloatField(Object target, String name, float value) {
        if (target == null) {
            return;
        }
        XposedHelpers.setFloatField(target, name, value);
    }

    private static float getFloatField(Object target, String name) {
        return target == null ? 0f : XposedHelpers.getFloatField(target, name);
    }

    /* ------------------------------------------------------------------ */
    /* helpers                                                             */
    /* ------------------------------------------------------------------ */

    private static float clamp(float value, float min, float max, float fallback) {
        if (Float.isNaN(value) || value < min || value > max) {
            return fallback;
        }
        return value;
    }

    private static float getFloatProp(String key, float def) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object value = get.invoke(null, key, Float.toString(def));
            if (value != null) {
                return Float.parseFloat(value.toString().trim());
            }
        } catch (Throwable ignored) {
        }
        return def;
    }

    private static int getIntProp(String key, int def) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object value = get.invoke(null, key, Integer.toString(def));
            if (value != null) {
                return Integer.parseInt(value.toString().trim());
            }
        } catch (Throwable ignored) {
        }
        return def;
    }
}
