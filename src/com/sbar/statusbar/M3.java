package com.sbar.statusbar;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.PathInterpolator;

/** Palette, drawables, motion and haptics helpers for the settings screen. */
final class M3 {

    static final PathInterpolator FAST_OUT_SLOW_IN =
            new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    static final PathInterpolator EMPHASIZED =
            new PathInterpolator(0.2f, 0f, 0f, 1f);

    final boolean dark;
    final float density;
    final float scaledDensity;

    final int surface;
    final int surfaceContainer;
    final int surfaceContainerHigh;
    final int primary;
    final int onPrimary;
    final int primaryContainer;
    final int onPrimaryContainer;
    final int secondaryContainer;
    final int onSecondaryContainer;
    final int onSurface;
    final int onSurfaceVariant;
    final int outline;
    final int outlineVariant;
    final int successBg;
    final int successFg;
    final int errorBg;
    final int errorFg;

    private M3(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        dark = mode == Configuration.UI_MODE_NIGHT_YES;
        density = context.getResources().getDisplayMetrics().density;
        scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;

        if (dark) {
            surface = 0xFF141218;
            surfaceContainer = 0xFF211F26;
            surfaceContainerHigh = 0xFF2B2930;
            primary = 0xFFD0BCFF;
            onPrimary = 0xFF381E72;
            primaryContainer = 0xFF4F378B;
            onPrimaryContainer = 0xFFEADDFF;
            secondaryContainer = 0xFF4A4458;
            onSecondaryContainer = 0xFFE8DEF8;
            onSurface = 0xFFE6E0E9;
            onSurfaceVariant = 0xFFCAC4D0;
            outline = 0xFF938F99;
            outlineVariant = 0xFF49454F;
            successBg = 0xFF1C3B24;
            successFg = 0xFFA6F0B6;
            errorBg = 0xFF5C1A17;
            errorFg = 0xFFF2B8B5;
        } else {
            surface = 0xFFFEF7FF;
            surfaceContainer = 0xFFF3EDF7;
            surfaceContainerHigh = 0xFFE8DEF8;
            primary = 0xFF6750A4;
            onPrimary = 0xFFFFFFFF;
            primaryContainer = 0xFFEADDFF;
            onPrimaryContainer = 0xFF21005D;
            secondaryContainer = 0xFFE8DEF8;
            onSecondaryContainer = 0xFF1D192B;
            onSurface = 0xFF1D1B20;
            onSurfaceVariant = 0xFF49454F;
            outline = 0xFF79747E;
            outlineVariant = 0xFFCAC4D0;
            successBg = 0xFFC8F0CE;
            successFg = 0xFF0A3D1A;
            errorBg = 0xFFF9DEDC;
            errorFg = 0xFF8C1D18;
        }
    }

    static M3 of(Context context) {
        return new M3(context);
    }

    int dp(float value) {
        return Math.round(value * density);
    }

    int sp(float value) {
        return Math.round(value * scaledDensity);
    }

    GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusDp * density);
        return d;
    }

    GradientDrawable outlined(int color, int strokeColor, float radiusDp, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusDp * density);
        d.setStroke(Math.max(1, Math.round(strokeDp * density)), strokeColor);
        return d;
    }

    RippleDrawable ripple(int contentColor, float radiusDp, int rippleColor) {
        GradientDrawable content = rounded(contentColor, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    /* ------------------------------------------------------------------ */
    /* haptics                                                             */
    /* ------------------------------------------------------------------ */

    static void hapticTick(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    static void hapticConfirm(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
    }

    static void hapticGestureEnd(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.GESTURE_END);
    }

    static void hapticReject(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.REJECT);
    }

    static void vibrate(Context context, int effect) {
        try {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager manager = (VibratorManager)
                        context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = manager != null ? manager.getDefaultVibrator() : null;
            } else {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createPredefined(effect));
            }
        } catch (Throwable ignored) {
        }
    }
}
