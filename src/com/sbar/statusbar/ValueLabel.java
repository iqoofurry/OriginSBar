package com.sbar.statusbar;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;

/**
 * Value badge with an odometer roll: only the digits that actually change move
 * vertically (up when the value grows, down when it shrinks), the suffix
 * ("dp", "%", "×") stays put and the digits fade into the capsule at its
 * edges. While the user drags, values snap instantly; the slow roll plays when
 * the drag ends.
 */
public class ValueLabel extends View {

    /** Formats a numeric slider value into the badge text. */
    public interface Formatter {
        String format(int value);
    }

    private static final long FINALE_MS = 380;
    private static final float FADE_INTO_LINE = 0.15f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GradientDrawable background;
    private final Formatter formatter;
    private final int textColor;
    private final int padX;
    private final int padY;

    private int shaderHeight = -1;

    private String current = "";
    private String previous;
    private float progress = 1f;
    private boolean upwards = true;
    private int lastValue = Integer.MIN_VALUE;
    private int instantPreviousValue = Integer.MIN_VALUE;

    private int currentWidth;
    private int targetWidth;
    private int fromWidth;
    private ValueAnimator animator;
    private ValueAnimator widthAnimator;

    public ValueLabel(Context context, M3 m3, Formatter formatter) {
        super(context);
        this.formatter = formatter;
        padX = m3.dp(12);
        padY = m3.dp(4);

        textColor = m3.onPrimaryContainer;
        paint.setColor(textColor);
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13,
                getResources().getDisplayMetrics()));
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        // Tabular digits keep every place value in a fixed column.
        paint.setFontFeatureSettings("tnum");

        background = m3.rounded(m3.primaryContainer, 10);
    }

    /**
     * @param animate {@code false} while the user is dragging (instant to keep
     *                the number under the thumb), {@code true} for a roll.
     */
    public void setValue(String text, int value, boolean animate) {
        if (!animate) {
            setInstant(text, value);
            return;
        }
        if (text.equals(current) && progress >= 1f) {
            lastValue = value;
            return;
        }
        String from = current;
        int fromValue = lastValue;
        lastValue = value;
        roll(from, fromValue, text, value, 120);
    }

    /** Plays the slow roll once the user lets go of the slider. */
    public void settle() {
        if (lastValue == Integer.MIN_VALUE
                || instantPreviousValue == Integer.MIN_VALUE
                || lastValue == instantPreviousValue) {
            return;
        }
        // Only the last step rolls, so releasing never rewinds the readout.
        int fromValue = lastValue > instantPreviousValue
                ? lastValue - 1 : lastValue + 1;
        if (fromValue == lastValue) {
            return;
        }
        String from = formatter.format(fromValue);
        if (!from.equals(current)) {
            roll(from, fromValue, current, lastValue, FINALE_MS);
        }
    }

    private void setInstant(String text, int value) {
        if (text.equals(current) && progress >= 1f) {
            lastValue = value;
            return;
        }
        instantPreviousValue = lastValue;
        lastValue = value;

        if (animator != null && animator.isRunning()) {
            animator.cancel();
        }
        animator = null;
        progress = 1f;
        previous = null;

        current = text;
        targetWidth = measureWidth(text);
        if (currentWidth == 0) {
            currentWidth = targetWidth;
        } else {
            animateWidth(targetWidth);
        }
        setContentDescription(text);
        requestLayout();
        invalidate();
    }

    /** Grows/shrinks the capsule smoothly when a digit count changes (99→100). */
    private void animateWidth(int target) {
        if (widthAnimator != null) {
            widthAnimator.cancel();
        }
        if (currentWidth == target) {
            return;
        }
        final int from = currentWidth;
        widthAnimator = ValueAnimator.ofFloat(0f, 1f);
        widthAnimator.setDuration(140);
        widthAnimator.setInterpolator(M3.FAST_OUT_SLOW_IN);
        widthAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float p = (Float) animation.getAnimatedValue();
                currentWidth = Math.round(from + (target - from) * p);
                requestLayout();
                invalidate();
            }
        });
        widthAnimator.start();
    }

    private void roll(String fromText, int fromValue, String toText, int toValue,
                      long duration) {
        if (animator != null && animator.isRunning()) {
            animator.cancel();
        }
        if (widthAnimator != null) {
            widthAnimator.cancel();
        }
        animator = null;

        previous = fromText;
        current = toText;
        upwards = toValue >= fromValue;
        progress = 0f;
        targetWidth = measureWidth(toText);
        fromWidth = currentWidth > 0 ? currentWidth : measureWidth(fromText);
        currentWidth = fromWidth;
        setContentDescription(toText);

        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(M3.FAST_OUT_SLOW_IN);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                progress = (Float) animation.getAnimatedValue();
                currentWidth = Math.round(fromWidth + (targetWidth - fromWidth) * progress);
                invalidate();
                requestLayout();
            }
        });
        animator.start();
    }

    private int measureWidth(String text) {
        return (int) Math.ceil(paint.measureText(text)) + padX * 2;
    }

    private static int coreEnd(String text) {
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.') {
                i++;
            } else {
                break;
            }
        }
        return i;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        Paint.FontMetrics fm = paint.getFontMetrics();
        int textHeight = (int) Math.ceil(fm.descent - fm.ascent);
        int desiredHeight = textHeight + padY * 2;

        if (targetWidth == 0) {
            targetWidth = measureWidth(current);
            currentWidth = targetWidth;
        }
        int width = resolveSize(Math.max(1, currentWidth), widthMeasureSpec);
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        background.setBounds(0, 0, w, h);
        background.draw(canvas);

        Paint.FontMetrics fm = paint.getFontMetrics();
        float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
        float right = w - padX;

        if (previous == null || progress >= 1f) {
            paint.setShader(null);
            canvas.drawText(current, right - paint.measureText(current), baseline, paint);
            return;
        }

        // Fade the rolling digits into the capsule as they reach its edges.
        applyEdgeFade(h, baseline, fm);

        String newCore = current.substring(0, coreEnd(current));
        String suffix = current.substring(newCore.length());
        String oldCore = previous.substring(0, coreEnd(previous));

        float suffixWidth = paint.measureText(suffix);
        float coreRight = right - suffixWidth;
        canvas.drawText(suffix, coreRight, baseline, paint);

        int oldLen = oldCore.length();
        int newLen = newCore.length();
        int count = Math.max(oldLen, newLen);

        // Lay out place values from the right so the ones column never moves.
        float[] slotWidth = new float[count];
        float[] slotCenter = new float[count];
        char[] oldChars = new char[count];
        char[] newChars = new char[count];

        float cursor = coreRight;
        for (int i = 0; i < count; i++) {
            char o = i < oldLen ? oldCore.charAt(oldLen - 1 - i) : 0;
            char n = i < newLen ? newCore.charAt(newLen - 1 - i) : 0;
            oldChars[i] = o;
            newChars[i] = n;

            float width = paint.measureText(String.valueOf(n != 0 ? n : o));
            slotWidth[i] = width;
            cursor -= width;
            slotCenter[i] = cursor + width / 2f;
        }

        float lineHeight = fm.descent - fm.ascent;
        for (int i = 0; i < count; i++) {
            char o = oldChars[i];
            char n = newChars[i];
            if (o == n) {
                if (n != 0) {
                    drawCell(canvas, n, slotCenter[i], baseline, 0f);
                }
                continue;
            }
            if (o != 0) {
                drawCell(canvas, o, slotCenter[i], baseline,
                        upwards ? -progress * lineHeight : progress * lineHeight);
            }
            if (n != 0) {
                drawCell(canvas, n, slotCenter[i], baseline,
                        upwards ? (1f - progress) * lineHeight
                                : -(1f - progress) * lineHeight);
            }
        }
    }

    private void applyEdgeFade(int h, float baseline, Paint.FontMetrics fm) {
        if (h == shaderHeight && paint.getShader() != null) {
            return;
        }
        shaderHeight = h;

        float line = fm.descent - fm.ascent;
        float top = baseline + fm.ascent + line * FADE_INTO_LINE;
        float bottom = baseline + fm.descent - line * FADE_INTO_LINE;
        float topStop = Math.max(0.001f, Math.min(0.997f, top / h));
        float bottomStop = Math.max(topStop + 0.001f, Math.min(0.999f, bottom / h));

        int transparent = textColor & 0x00FFFFFF;
        paint.setShader(new LinearGradient(0f, 0f, 0f, h,
                new int[]{transparent, textColor, textColor, transparent},
                new float[]{0f, topStop, bottomStop, 1f},
                Shader.TileMode.CLAMP));
    }

    private void drawCell(Canvas canvas, char ch, float centerX, float baseline, float dy) {
        String s = String.valueOf(ch);
        float w = paint.measureText(s);
        canvas.drawText(s, centerX - w / 2f, baseline + dy, paint);
    }
}
