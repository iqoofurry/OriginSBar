package com.sbar.statusbar;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Compact Material 3 switch: a 52 x 32 dp track with a 24 dp thumb.
 * Built by hand so it matches the rest of the settings screen exactly.
 */
final class M3Switch extends FrameLayout {

    interface OnCheckedChangeListener {
        void onCheckedChanged(M3Switch view, boolean checked);
    }

    private final M3 m3;
    private final View track;
    private final View thumb;
    private final GradientDrawable trackBg;
    private final GradientDrawable thumbBg;

    private boolean checked;
    private OnCheckedChangeListener listener;

    M3Switch(Context context, M3 m3) {
        super(context);
        this.m3 = m3;

        setClickable(true);
        setFocusable(true);
        setClipChildren(false);

        track = new View(context);
        trackBg = m3.rounded(m3.surfaceContainerHigh, 16);
        track.setBackground(trackBg);
        addView(track, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        thumb = new View(context);
        thumbBg = new GradientDrawable();
        thumbBg.setShape(GradientDrawable.OVAL);
        thumbBg.setColor(m3.outline);
        thumb.setBackground(thumbBg);
        thumb.setElevation(m3.dp(1));
        LayoutParams thumbParams = new LayoutParams(m3.dp(24), m3.dp(24));
        thumbParams.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        thumbParams.leftMargin = m3.dp(4);
        addView(thumb, thumbParams);

        GradientDrawable mask = m3.rounded(0xFFFFFFFF, 16);
        setForeground(new RippleDrawable(
                ColorStateList.valueOf(withAlpha(m3.onSurface, 0x33)), null, mask));

        updateColors(false);

        super.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle();
            }
        });
    }

    void setOnCheckedChangeListener(OnCheckedChangeListener listener) {
        this.listener = listener;
    }

    boolean isChecked() {
        return checked;
    }

    void setChecked(boolean checked, boolean animate) {
        if (this.checked == checked) {
            if (!animate) {
                updateColors(false);
            }
            return;
        }
        this.checked = checked;
        updateColors(animate);
    }

    void toggle() {
        setChecked(!checked, true);
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if (listener != null) {
            listener.onCheckedChanged(this, checked);
        }
    }

    private void updateColors(boolean animate) {
        trackBg.setColor(checked ? m3.primary : m3.surfaceContainerHigh);
        thumbBg.setColor(checked ? m3.onPrimary : m3.outline);

        float x = checked ? m3.dp(20) : 0f;
        thumb.animate().cancel();
        if (animate) {
            thumb.animate().translationX(x)
                    .setDuration(190)
                    .setInterpolator(M3.FAST_OUT_SLOW_IN)
                    .start();
        } else {
            thumb.setTranslationX(x);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(m3.dp(52), widthMeasureSpec);
        int height = resolveSize(m3.dp(32), heightMeasureSpec);
        setMeasuredDimension(width, height);

        int exactWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        int exactHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            LayoutParams lp = (LayoutParams) child.getLayoutParams();
            int childWidth = lp.width == LayoutParams.MATCH_PARENT
                    ? width : Math.max(0, lp.width);
            int childHeight = lp.height == LayoutParams.MATCH_PARENT
                    ? height : Math.max(0, lp.height);
            child.measure(
                    MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY));
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
