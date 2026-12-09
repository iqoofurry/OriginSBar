package com.sbar.statusbar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.AnimationUtils;

/**
 * Minimal Material 3 style slider: rounded track, active track, thumb that
 * gently grows while pressed, haptic ticks on each step.
 */
public class M3Slider extends View {

    public interface Listener {
        void onValueChanged(M3Slider slider, int value);

        void onValueConfirmed(M3Slider slider, int value);
    }

    private final M3 m3;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int min;
    private int max;
    private int value;
    private float animValue;

    private float thumbScale = 1f;
    private boolean dragging;
    private int gestureStartValue;

    private long lastTickAt;

    private Runnable settleTask;
    private Runnable thumbTask;

    private Listener listener;

    public M3Slider(Context context, M3 m3, int min, int max) {
        super(context);
        this.m3 = m3;
        this.min = min;
        this.max = max;
        this.value = min;
        this.animValue = min;

        trackPaint.setColor(m3.outlineVariant);
        activePaint.setColor(m3.primary);
        thumbRingPaint.setColor(m3.surfaceContainer);
        thumbPaint.setColor(m3.primary);

        setFocusable(true);
        setClickable(true);
        updateContentDescription();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public int getValue() {
        return value;
    }

    public void setValue(int newValue, boolean animate) {
        int clamped = Math.max(min, Math.min(max, newValue));
        if (clamped == value && animValue == clamped) {
            return;
        }
        value = clamped;
        if (animate) {
            animateTo(clamped, 220);
        } else {
            animValue = clamped;
            invalidate();
        }
        updateContentDescription();
        if (listener != null) {
            listener.onValueChanged(this, value);
        }
    }

    private void animateTo(float target, long duration) {
        if (settleTask != null) {
            removeCallbacks(settleTask);
        }
        final float from = animValue;
        final long start = AnimationUtils.currentAnimationTimeMillis();
        final Runnable frame = new Runnable() {
            @Override
            public void run() {
                long now = AnimationUtils.currentAnimationTimeMillis();
                float t = Math.min(1f, (now - start) / (float) duration);
                float eased = M3.FAST_OUT_SLOW_IN.getInterpolation(t);
                animValue = from + (target - from) * eased;
                invalidate();
                if (t < 1f) {
                    postOnAnimation(this);
                }
            }
        };
        settleTask = frame;
        postOnAnimation(frame);
    }

    private void updateContentDescription() {
        String text;
        if (max > 100) {
            text = String.format(java.util.Locale.US, "%.2f", value / 100f);
        } else {
            text = value + " dp";
        }
        setContentDescription(text);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int desired = m3.dp(48);
        setMeasuredDimension(width, resolveSize(desired, heightMeasureSpec));
    }

    private float trackStart() {
        return m3.dp(14);
    }

    private float trackEnd() {
        return getWidth() - m3.dp(14);
    }

    private float fraction(float v) {
        if (max == min) {
            return 0f;
        }
        return (v - min) / (float) (max - min);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float h = getHeight();
        float cy = h / 2f;
        float start = trackStart();
        float end = trackEnd();
        float thumbX = start + (end - start) * fraction(animValue);
        float trackH = m3.dp(6);
        float radius = trackH / 2f;

        // inactive track
        rect.set(start, cy - radius, end, cy + radius);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);

        // active track
        if (thumbX > start) {
            rect.set(start, cy - radius, thumbX, cy + radius);
            canvas.drawRoundRect(rect, radius, radius, activePaint);
        }

        // thumb ring + thumb
        float thumbRadius = m3.dp(10) * thumbScale;
        canvas.drawCircle(thumbX, cy, thumbRadius, thumbRingPaint);
        canvas.drawCircle(thumbX, cy, thumbRadius - m3.dp(1.6f), thumbPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                gestureStartValue = value;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                setPressed(true);
                animateThumb(1.4f, 160);
                updateFromTouch(event.getX());
                M3.hapticTick(this);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) {
                    updateFromTouch(event.getX());
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    dragging = false;
                    updateFromTouch(event.getX());
                    endDrag();
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    dragging = false;
                    endDrag();
                }
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void endDrag() {
        setPressed(false);
        animateThumb(1f, 220);
        invalidate();
        M3.hapticGestureEnd(this);
        if (listener != null && value != gestureStartValue) {
            listener.onValueConfirmed(this, value);
        }
    }

    private void animateThumb(float target, long duration) {
        if (thumbTask != null) {
            removeCallbacks(thumbTask);
        }
        final float from = thumbScale;
        final long start = AnimationUtils.currentAnimationTimeMillis();
        final Runnable frame = new Runnable() {
            @Override
            public void run() {
                long now = AnimationUtils.currentAnimationTimeMillis();
                float t = Math.min(1f, (now - start) / (float) duration);
                float eased = M3.EMPHASIZED.getInterpolation(t);
                thumbScale = from + (target - from) * eased;
                invalidate();
                if (t < 1f) {
                    postOnAnimation(this);
                }
            }
        };
        thumbTask = frame;
        postOnAnimation(frame);
    }

    private void updateFromTouch(float x) {
        float start = trackStart();
        float end = trackEnd();
        if (end <= start) {
            return;
        }
        float f = (x - start) / (end - start);
        f = Math.max(0f, Math.min(1f, f));
        int newValue = min + Math.round(f * (max - min));
        if (newValue == value) {
            return;
        }
        value = newValue;
        animValue = newValue;
        invalidate();
        updateContentDescription();

        long now = AnimationUtils.currentAnimationTimeMillis();
        if (now - lastTickAt > 35) {
            lastTickAt = now;
            M3.hapticTick(this);
        }
        if (listener != null) {
            listener.onValueChanged(this, value);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
