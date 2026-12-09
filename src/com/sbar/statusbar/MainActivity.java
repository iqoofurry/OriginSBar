package com.sbar.statusbar;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.AnimationUtils;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * OriginSBar settings screen, Material 3 style: tonal surfaces, custom
 * sliders, haptic ticks and smooth state transitions.
 */
public class MainActivity extends Activity {

    private static final long ACK_TIMEOUT_MS = 4000;
    private static final long PING_TIMEOUT_MS = 2500;

    private static final int KIND_DP = 0;
    private static final int KIND_SCALE = 1;
    private static final int KIND_PERCENT = 2;
    private static final int KIND_WIDTH_DP = 3;

    private static final int MODULE_CHECKING = 0;
    private static final int MODULE_ACTIVE = 1;
    private static final int MODULE_INACTIVE = 2;

    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private M3 m3;
    private SharedPreferences mPrefs;

    private SliderRow rLeft;
    private SliderRow rRight;
    private SliderRow rIcon;
    private SliderRow rClock;
    private SliderRow rIslandWidth;
    private SliderRow rIslandHeight;
    private SliderRow rIslandY;

    private M3Switch sIsland;
    private M3Switch sIslandTouch;
    private M3Switch sClockSeconds;

    private LinearLayout mBanner;
    private GradientDrawable mBannerBg;
    private GradientDrawable mBannerBadge;
    private TextView mBannerIcon;
    private TextView mBannerTitle;
    private TextView mBannerSub;

    private TextView mStatus;
    private GradientDrawable mStatusBg;
    private int mStatusBgColor;
    private ValueAnimator mStatusAnimator;

    private TextView mApply;
    private TextView mReset;
    private TextView mRestart;

    private boolean mReceiverRegistered;
    private boolean mRestartRequested;
    private boolean mBusy;

    private final Runnable mTimeout = new Runnable() {
        @Override
        public void run() {
            setBusy(false);
            setStatus("Модуль не ответил. Проверьте, что OriginSBar включён в LSPosed "
                            + "и System UI отмечен в области видимости.",
                    m3.errorBg, m3.errorFg, true);
            mStatus.performHapticFeedback(HapticFeedbackConstants.REJECT);
        }
    };

    private final Runnable mPingTimeout = new Runnable() {
        @Override
        public void run() {
            setModuleStatus(MODULE_INACTIVE);
        }
    };

    private final BroadcastReceiver mAckReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String reason = intent != null
                    ? intent.getStringExtra(Config.EXTRA_ACK_REASON) : null;

            if (Config.ACK_PING.equals(reason)) {
                // Health check only: the module is alive. Nothing was applied,
                // so keep the current status line and show no confirmation.
                mHandler.removeCallbacks(mPingTimeout);
                setModuleStatus(MODULE_ACTIVE);
                return;
            }

            mHandler.removeCallbacks(mTimeout);
            mHandler.removeCallbacks(mPingTimeout);
            setModuleStatus(MODULE_ACTIVE);
            setBusy(false);
            if (mRestartRequested) {
                mRestartRequested = false;
                setStatus("System UI перезапущен", m3.successBg, m3.successFg, true);
                M3.vibrate(MainActivity.this, VibrationEffect.EFFECT_HEAVY_CLICK);
            } else {
                setStatus("Применено ✓", m3.successBg, m3.successFg, true);
                M3.vibrate(MainActivity.this, VibrationEffect.EFFECT_CLICK);
            }
        }
    };

    /* ------------------------------------------------------------------ */
    /* lifecycle                                                           */
    /* ------------------------------------------------------------------ */

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        m3 = M3.of(this);
        mPrefs = getSharedPreferences(Config.PREFS, MODE_PRIVATE);

        setContentView(buildUi());
        setupWindow();
        loadPrefs();
        animateIn();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!mReceiverRegistered) {
            IntentFilter filter = new IntentFilter(Config.ACTION_ACK);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(mAckReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(mAckReceiver, filter);
            }
            mReceiverRegistered = true;
        }
        pingModule();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mHandler.removeCallbacks(mPingTimeout);
        if (mReceiverRegistered) {
            unregisterReceiver(mAckReceiver);
            mReceiverRegistered = false;
        }
    }

    @Override
    protected void onDestroy() {
        mHandler.removeCallbacks(mTimeout);
        mHandler.removeCallbacks(mPingTimeout);
        super.onDestroy();
    }

    private void setupWindow() {
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(m3.surface));
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            try {
                WindowInsetsController controller = window.getInsetsController();
                if (controller != null) {
                    int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    controller.setSystemBarsAppearance(m3.dark ? 0 : light, light);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* ui                                                                  */
    /* ------------------------------------------------------------------ */

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(m3.surface);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int side = m3.dp(20);
        root.setPadding(side, m3.dp(12), side, m3.dp(40));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- header ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);

        TextView eyebrow = new TextView(this);
        eyebrow.setText("ORIGINSBAR");
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        eyebrow.setLetterSpacing(0.14f);
        eyebrow.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        eyebrow.setTextColor(m3.primary);
        header.addView(eyebrow);

        TextView title = new TextView(this);
        title.setText("Статус-бар");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        title.setTextColor(m3.onSurface);
        header.addView(title, topMargin(2));

        TextView subtitle = new TextView(this);
        subtitle.setText("Положение и размер элементов");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        subtitle.setTextColor(m3.onSurfaceVariant);
        header.addView(subtitle, topMargin(4));

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- module status banner ----
        root.addView(buildModuleBanner(), topMargin(16));

        // ---- controls card ----
        LinearLayout controls = card();
        controls.addView(sectionLabel("ПОЛОЖЕНИЕ"));

        rLeft = addSliderBlock(controls, "Слева", Config.INSET_MIN, Config.INSET_MAX, KIND_DP);
        rRight = addSliderBlock(controls, "Справа", Config.INSET_MIN, Config.INSET_MAX, KIND_DP);

        TextView sizeLabel = sectionLabel("РАЗМЕР");
        controls.addView(sizeLabel, topMargin(22));

        rIcon = addSliderBlock(controls, "Значки", Config.SCALE_MIN, Config.SCALE_MAX,
                KIND_SCALE);
        rClock = addSliderBlock(controls, "Часы", Config.SCALE_MIN, Config.SCALE_MAX,
                KIND_SCALE);
        sClockSeconds = addSwitchBlock(controls, "Секунды в часах",
                "Показывать секунды в часах статус-бара");
        root.addView(controls, topMargin(16));

        // ---- island card ----
        LinearLayout islandCard = card();
        islandCard.addView(sectionLabel("ОСТРОВОК"));
        sIsland = addSwitchBlock(islandCard, "Показывать островок",
                "Постоянная чёрная пилюля вокруг камеры, как в системе");
        sIslandTouch = addSwitchBlock(islandCard, "Отклик на касание",
                "Лёгкое сжатие пилюли при нажатии и вибрация при удержании");

        islandCard.addView(sectionLabel("РАЗМЕР ПИЛЮЛИ"), topMargin(22));
        rIslandWidth = addSliderBlock(islandCard, "Ширина",
                Config.ISLAND_SIZE_MIN, Config.ISLAND_WIDTH_MAX, KIND_WIDTH_DP);
        rIslandHeight = addSliderBlock(islandCard, "Высота",
                Config.ISLAND_SIZE_MIN, Config.ISLAND_HEIGHT_MAX, KIND_PERCENT);
        rIslandY = addSliderBlock(islandCard, "По вертикали",
                Config.ISLAND_Y_MIN, Config.ISLAND_Y_MAX, KIND_DP);

        root.addView(islandCard, topMargin(16));

        // ---- buttons (fixed bottom bar) ----
        mApply = makeButton("Применить", Style.FILLED);
        mApply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M3.hapticConfirm(v);
                applySettings();
            }
        });

        mReset = makeButton("Сбросить", Style.TONAL);
        mReset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M3.hapticConfirm(v);
                resetSettings();
            }
        });

        mRestart = makeButton("Рестарт", Style.OUTLINED);
        mRestart.setContentDescription("Перезапустить System UI");
        mRestart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M3.hapticConfirm(v);
                restartSystemUi();
            }
        });

        // ---- status ----
        mStatus = new TextView(this);
        mStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        mStatus.setLineSpacing(m3.dp(2), 1f);
        mStatus.setPadding(m3.dp(16), m3.dp(13), m3.dp(16), m3.dp(13));
        mStatusBg = m3.rounded(m3.secondaryContainer, 16);
        mStatusBgColor = m3.secondaryContainer;
        mStatus.setBackground(mStatusBg);
        mStatus.setTextColor(m3.onSecondaryContainer);
        mStatus.setText("Настройте значения и нажмите «Применить».");
        root.addView(mStatus, topMargin(20));

        // ---- hint ----
        TextView hint = new TextView(this);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTextColor(m3.onSurfaceVariant);
        hint.setLineSpacing(m3.dp(3), 1f);
        hint.setText("«Применить» действует сразу, без перезапуска System UI. "
                + "0 dp — без сдвига, 1.00× — исходный размер.\n\n"
                + "«Рестарт» нужен только если какой-то элемент не обновился "
                + "на лету.\n\n"
                + "Модуль должен быть включён в LSPosed, а в области видимости — "
                + "System UI (com.android.systemui).");
        root.addView(hint, topMargin(16));

        // ---- fixed bottom bar so the buttons never scroll away ----
        final LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(m3.surface);
        shell.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View divider = new View(this);
        divider.setBackgroundColor(withAlpha(m3.outlineVariant, 0x66));
        shell.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, m3.dp(1))));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(m3.surface);
        bottom.setPadding(side, m3.dp(10), side, m3.dp(10));

        mApply.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mReset.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mRestart.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);

        // Apply first: it stays above the secondary buttons.
        bottom.addView(mApply, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, m3.dp(56)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
                0, m3.dp(56), 1f);
        row.addView(mReset, resetParams);

        LinearLayout.LayoutParams restartParams = new LinearLayout.LayoutParams(
                0, m3.dp(56), 1f);
        restartParams.leftMargin = m3.dp(10);
        row.addView(mRestart, restartParams);

        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = m3.dp(10);
        bottom.addView(row, rowParams);

        shell.addView(bottom, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Handle the system bars once, on the real content root. Child views
        // then never need their own inset logic, and nothing can end up under
        // the status or navigation bar.
        shell.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(0, bars.top, 0, bars.bottom);
                return WindowInsets.CONSUMED;
            }
        });

        return shell;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(m3.dp(20), m3.dp(18), m3.dp(20), m3.dp(18));
        card.setBackground(m3.rounded(m3.surfaceContainer, 28));
        card.setElevation(m3.dp(1));
        return card;
    }

    /** Big status card: green check when System UI answered, red cross otherwise. */
    private View buildModuleBanner() {
        mBanner = new LinearLayout(this);
        mBanner.setOrientation(LinearLayout.HORIZONTAL);
        mBanner.setGravity(Gravity.CENTER_VERTICAL);
        mBanner.setPadding(m3.dp(16), m3.dp(14), m3.dp(16), m3.dp(14));
        mBannerBg = m3.rounded(m3.secondaryContainer, 22);
        mBanner.setBackground(mBannerBg);

        mBannerBadge = new GradientDrawable();
        mBannerBadge.setShape(GradientDrawable.OVAL);
        mBannerBadge.setColor(withAlpha(m3.onSecondaryContainer, 0x24));

        mBannerIcon = new TextView(this);
        mBannerIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        mBannerIcon.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mBannerIcon.setGravity(Gravity.CENTER);
        mBannerIcon.setTextColor(m3.onSecondaryContainer);
        mBannerIcon.setBackground(mBannerBadge);
        mBanner.addView(mBannerIcon, new LinearLayout.LayoutParams(m3.dp(40), m3.dp(40)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);

        mBannerTitle = new TextView(this);
        mBannerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        mBannerTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mBannerTitle.setTextColor(m3.onSecondaryContainer);
        texts.addView(mBannerTitle);

        mBannerSub = new TextView(this);
        mBannerSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        mBannerSub.setTextColor(m3.onSecondaryContainer);
        mBannerSub.setLineSpacing(m3.dp(2), 1f);
        texts.addView(mBannerSub, topMargin(2));

        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.leftMargin = m3.dp(14);
        mBanner.addView(texts, textParams);

        setModuleStatus(MODULE_CHECKING);
        return mBanner;
    }

    private void setModuleStatus(int status) {
        if (mBanner == null) {
            return;
        }
        int bg;
        int fg;
        String icon;
        String title;
        String sub;
        if (status == MODULE_ACTIVE) {
            bg = m3.successBg;
            fg = m3.successFg;
            icon = "✓";
            title = "Модуль активен";
            sub = "System UI отвечает на запросы";
        } else if (status == MODULE_INACTIVE) {
            bg = m3.errorBg;
            fg = m3.errorFg;
            icon = "✕";
            title = "Модуль неактивен";
            sub = "Проверьте LSPosed и область видимости System UI";
        } else {
            bg = m3.secondaryContainer;
            fg = m3.onSecondaryContainer;
            icon = "…";
            title = "Проверяю модуль…";
            sub = "Отправляю запрос в System UI";
        }
        mBannerBg.setColor(bg);
        mBannerBadge.setColor(withAlpha(fg, 0x24));
        mBannerIcon.setText(icon);
        mBannerIcon.setTextColor(fg);
        mBannerTitle.setText(title);
        mBannerTitle.setTextColor(fg);
        mBannerSub.setText(sub);
        mBannerSub.setTextColor(withAlpha(fg, 0xB3));
    }

    private void pingModule() {
        if (mBanner == null) {
            return;
        }
        setModuleStatus(MODULE_CHECKING);
        Intent ping = new Intent(Config.ACTION_PING);
        ping.setPackage("com.android.systemui");
        sendBroadcast(ping);
        mHandler.removeCallbacks(mPingTimeout);
        mHandler.postDelayed(mPingTimeout, PING_TIMEOUT_MS);
    }

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setLetterSpacing(0.12f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(m3.onSurfaceVariant);
        return tv;
    }

    private static final class SliderRow {
        final M3Slider slider;
        final ValueLabel value;

        SliderRow(M3Slider slider, ValueLabel value) {
            this.slider = slider;
            this.value = value;
        }
    }

    private SliderRow addSliderBlock(LinearLayout parent, String label,
                                     int min, int max, final int kind) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setTextColor(m3.onSurface);
        header.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ValueLabel value = new ValueLabel(this, m3,
                new ValueLabel.Formatter() {
                    @Override
                    public String format(int v) {
                        return formatValue(v, kind);
                    }
                });
        header.addView(value);

        block.addView(header, topMargin(16));

        M3Slider slider = new M3Slider(this, m3, min, max);
        block.addView(slider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, m3.dp(48)));

        parent.addView(block);
        return new SliderRow(slider, value);
    }

    private M3Switch addSwitchBlock(LinearLayout parent, String title, String summary) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, m3.dp(14), 0, m3.dp(2));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);

        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setTextColor(m3.onSurface);
        text.addView(name);

        TextView desc = new TextView(this);
        desc.setText(summary);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        desc.setTextColor(m3.onSurfaceVariant);
        desc.setLineSpacing(m3.dp(2), 1f);
        text.addView(desc, topMargin(2));

        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        M3Switch toggle = new M3Switch(this, m3);
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toggleParams.leftMargin = m3.dp(16);
        row.addView(toggle, toggleParams);

        parent.addView(row);
        return toggle;
    }

    private enum Style {FILLED, TONAL, OUTLINED}

    private TextView makeButton(String text, Style style) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);

        int radius = 28;
        if (style == Style.FILLED) {
            button.setTextColor(m3.onPrimary);
            button.setBackground(m3.ripple(m3.primary, radius,
                    withAlpha(m3.onPrimary, 0x33)));
            button.setElevation(m3.dp(2));
        } else if (style == Style.TONAL) {
            button.setTextColor(m3.onSecondaryContainer);
            button.setBackground(m3.ripple(m3.secondaryContainer, radius,
                    withAlpha(m3.onSecondaryContainer, 0x33)));
        } else {
            button.setTextColor(m3.primary);
            GradientDrawable content = m3.outlined(Color.TRANSPARENT, m3.outline, radius, 1);
            RippleDrawable ripple = new RippleDrawable(
                    ColorStateList.valueOf(withAlpha(m3.primary, 0x33)), content, null);
            button.setBackground(ripple);
        }

        button.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent event) {
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        v.animate().cancel();
                        v.animate().scaleX(0.97f).scaleY(0.97f)
                                .setDuration(110).setInterpolator(M3.EMPHASIZED).start();
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        v.animate().cancel();
                        v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(200).setInterpolator(M3.FAST_OUT_SLOW_IN).start();
                        break;
                }
                return false;
            }
        });
        return button;
    }

    private LinearLayout.LayoutParams buttonParams(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, m3.dp(56));
        lp.topMargin = m3.dp(topDp);
        return lp;
    }

    private LinearLayout.LayoutParams topMargin(int dp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = m3.dp(dp);
        return lp;
    }

    /* ------------------------------------------------------------------ */
    /* values                                                              */
    /* ------------------------------------------------------------------ */

    private void loadPrefs() {
        int left = clampInt(mPrefs.getInt(Config.K_LEFT, Config.DEF_LEFT),
                Config.INSET_MIN, Config.INSET_MAX);
        int right = clampInt(mPrefs.getInt(Config.K_RIGHT, Config.DEF_RIGHT),
                Config.INSET_MIN, Config.INSET_MAX);
        int icon = clampInt(mPrefs.getInt(Config.K_ICON, Config.DEF_ICON),
                Config.SCALE_MIN, Config.SCALE_MAX);
        int clock = clampInt(mPrefs.getInt(Config.K_CLOCK, Config.DEF_CLOCK),
                Config.SCALE_MIN, Config.SCALE_MAX);
        int islandWidth = clampInt(mPrefs.getInt(Config.K_ISLAND_WIDTH,
                        Config.DEF_ISLAND_WIDTH), Config.ISLAND_SIZE_MIN, Config.ISLAND_WIDTH_MAX);
        int islandHeight = clampInt(mPrefs.getInt(Config.K_ISLAND_HEIGHT,
                        Config.DEF_ISLAND_HEIGHT), Config.ISLAND_SIZE_MIN, Config.ISLAND_HEIGHT_MAX);
        int islandY = clampInt(mPrefs.getInt(Config.K_ISLAND_Y,
                        Config.DEF_ISLAND_Y), Config.ISLAND_Y_MIN, Config.ISLAND_Y_MAX);

        rLeft.slider.setValue(left, false);
        rRight.slider.setValue(right, false);
        rIcon.slider.setValue(icon, false);
        rClock.slider.setValue(clock, false);
        rIslandWidth.slider.setValue(islandWidth, false);
        rIslandHeight.slider.setValue(islandHeight, false);
        rIslandY.slider.setValue(islandY, false);

        updateValueLabel(rLeft.value, left, KIND_DP, false);
        updateValueLabel(rRight.value, right, KIND_DP, false);
        updateValueLabel(rIcon.value, icon, KIND_SCALE, false);
        updateValueLabel(rClock.value, clock, KIND_SCALE, false);
        updateValueLabel(rIslandWidth.value, islandWidth, KIND_WIDTH_DP, false);
        updateValueLabel(rIslandHeight.value, islandHeight, KIND_PERCENT, false);
        updateValueLabel(rIslandY.value, islandY, KIND_DP, false);

        bindSlider(rLeft, KIND_DP);
        bindSlider(rRight, KIND_DP);
        bindSlider(rIcon, KIND_SCALE);
        bindSlider(rClock, KIND_SCALE);
        bindSlider(rIslandWidth, KIND_WIDTH_DP);
        bindSlider(rIslandHeight, KIND_PERCENT);
        bindSlider(rIslandY, KIND_DP);

        sIsland.setChecked(mPrefs.getInt(Config.K_ISLAND, Config.DEF_ISLAND) != 0, false);
        sIslandTouch.setChecked(
                mPrefs.getInt(Config.K_ISLAND_TOUCH, Config.DEF_ISLAND_TOUCH) != 0, false);
        sClockSeconds.setChecked(readClockSeconds() != 0, false);
        bindSwitches();
        updateIslandDependent();

    }

    /** The system may change the value itself, so read the live setting. */
    private int readClockSeconds() {
        try {
            return Settings.Secure.getInt(getContentResolver(), Config.K_CLOCK_SECONDS,
                    mPrefs.getInt(Config.K_CLOCK_SECONDS, Config.DEF_CLOCK_SECONDS));
        } catch (Throwable t) {
            return mPrefs.getInt(Config.K_CLOCK_SECONDS, Config.DEF_CLOCK_SECONDS);
        }
    }

    private void bindSwitches() {
        sIsland.setOnCheckedChangeListener(new M3Switch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(M3Switch view, boolean checked) {
                updateIslandDependent();
                applyToggles();
            }
        });
        sIslandTouch.setOnCheckedChangeListener(new M3Switch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(M3Switch view, boolean checked) {
                applyToggles();
            }
        });
        sClockSeconds.setOnCheckedChangeListener(new M3Switch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(M3Switch view, boolean checked) {
                applyToggles();
            }
        });
    }

    private void updateIslandDependent() {
        boolean islandOn = sIsland.isChecked();
        boolean active = islandOn && !mBusy;
        sIslandTouch.setEnabled(active);
        sIslandTouch.animate().cancel();
        sIslandTouch.animate().alpha(islandOn ? (mBusy ? 0.55f : 1f) : 0.4f)
                .setDuration(180).setInterpolator(M3.FAST_OUT_SLOW_IN).start();
    }

    private void applyToggles() {
        mPrefs.edit()
                .putInt(Config.K_ISLAND, sIsland.isChecked() ? 1 : 0)
                .putInt(Config.K_ISLAND_TOUCH, sIslandTouch.isChecked() ? 1 : 0)
                .putInt(Config.K_CLOCK_SECONDS, sClockSeconds.isChecked() ? 1 : 0)
                .commit();

        mRestartRequested = false;
        setBusy(true);
        setStatus("Применяю…", m3.secondaryContainer, m3.onSecondaryContainer, true);
        send(Config.ACTION_APPLY);
        scheduleTimeout();
    }

    private void bindSlider(final SliderRow row, final int kind) {
        row.slider.setListener(new M3Slider.Listener() {
            @Override
            public void onValueChanged(M3Slider slider, int value) {
                updateValueLabel(row.value, value, kind, true);
            }

            @Override
            public void onValueConfirmed(M3Slider slider, int value) {
            }
        });
    }

    private void updateValueLabel(ValueLabel view, int value, int kind, boolean animate) {
        view.setValue(formatValue(value, kind), value, animate);
    }

    private String formatValue(int value, int kind) {
        if (kind == KIND_SCALE) {
            return String.format(Locale.US, "%.2f×", value / 100f);
        } else if (kind == KIND_PERCENT) {
            return value + " %";
        } else if (kind == KIND_WIDTH_DP) {
            return Math.round(Config.ISLAND_BASE_WIDTH_DP * value / 100f) + " dp";
        } else {
            return value + " dp";
        }
    }

    /* ------------------------------------------------------------------ */
    /* actions                                                             */
    /* ------------------------------------------------------------------ */

    private void applySettings() {
        int left = rLeft.slider.getValue();
        int right = rRight.slider.getValue();
        int icon = rIcon.slider.getValue();
        int clock = rClock.slider.getValue();
        int islandWidth = rIslandWidth.slider.getValue();
        int islandHeight = rIslandHeight.slider.getValue();
        int islandY = rIslandY.slider.getValue();

        mPrefs.edit()
                .putInt(Config.K_LEFT, left)
                .putInt(Config.K_RIGHT, right)
                .putInt(Config.K_ICON, icon)
                .putInt(Config.K_CLOCK, clock)
                .putInt(Config.K_ISLAND, sIsland.isChecked() ? 1 : 0)
                .putInt(Config.K_ISLAND_TOUCH, sIslandTouch.isChecked() ? 1 : 0)
                .putInt(Config.K_CLOCK_SECONDS, sClockSeconds.isChecked() ? 1 : 0)
                .putInt(Config.K_ISLAND_WIDTH, islandWidth)
                .putInt(Config.K_ISLAND_HEIGHT, islandHeight)
                .putInt(Config.K_ISLAND_Y, islandY)
                .commit();

        mRestartRequested = false;
        setBusy(true);
        setStatus("Применяю…", m3.secondaryContainer, m3.onSecondaryContainer, true);
        send(Config.ACTION_APPLY);
        scheduleTimeout();
    }

    private void resetSettings() {
        rLeft.slider.setValue(Config.INSET_MIN, true);
        rRight.slider.setValue(Config.INSET_MIN, true);
        rIcon.slider.setValue(100, true);
        rClock.slider.setValue(100, true);
        rIslandWidth.slider.setValue(Config.DEF_ISLAND_WIDTH, true);
        rIslandHeight.slider.setValue(Config.DEF_ISLAND_HEIGHT, true);
        rIslandY.slider.setValue(Config.DEF_ISLAND_Y, true);
        sIsland.setChecked(Config.DEF_ISLAND != 0, true);
        sIslandTouch.setChecked(Config.DEF_ISLAND_TOUCH != 0, true);
        sClockSeconds.setChecked(Config.DEF_CLOCK_SECONDS != 0, true);
        updateIslandDependent();
        applySettings();
    }

    private void restartSystemUi() {
        mRestartRequested = true;
        setBusy(true);
        setStatus("Перезапускаю System UI…", m3.secondaryContainer,
                m3.onSecondaryContainer, true);
        send(Config.ACTION_RESTART);
        scheduleTimeout();
    }

    private void scheduleTimeout() {
        mHandler.removeCallbacks(mTimeout);
        mHandler.postDelayed(mTimeout, ACK_TIMEOUT_MS);
    }

    private void send(String action) {
        Intent intent = new Intent(action);
        intent.setPackage("com.android.systemui");
        sendBroadcast(intent);

        /*
         * The island is drawn by a separate process. Broadcast to it as well
         * so the pill toggles react immediately even before System UI relays
         * the request.
         */
        if (Config.ACTION_APPLY.equals(action)) {
            Intent island = new Intent(action);
            island.setPackage("com.vivo.systemuiplugin");
            sendBroadcast(island);
        }
    }

    private void setBusy(boolean busy) {
        mBusy = busy;
        setEnabled(mApply, !busy);
        setEnabled(mReset, !busy);
        setEnabled(mRestart, !busy);
        setEnabled(rLeft.slider, !busy);
        setEnabled(rRight.slider, !busy);
        setEnabled(rIcon.slider, !busy);
        setEnabled(rClock.slider, !busy);
        setEnabled(rIslandWidth.slider, !busy);
        setEnabled(rIslandHeight.slider, !busy);
        setEnabled(rIslandY.slider, !busy);
        setEnabled(sIsland, !busy);
        setEnabled(sClockSeconds, !busy);
        updateIslandDependent();
    }

    private void setEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.animate().cancel();
        view.animate().alpha(enabled ? 1f : 0.55f).setDuration(180)
                .setInterpolator(M3.FAST_OUT_SLOW_IN).start();
    }

    /* ------------------------------------------------------------------ */
    /* status + motion                                                     */
    /* ------------------------------------------------------------------ */

    private void setStatus(final String text, final int bgColor, final int fgColor,
                           boolean animate) {
        if (!animate) {
            mStatus.setText(text);
            mStatus.setTextColor(fgColor);
            mStatusBg.setColor(bgColor);
            mStatusBgColor = bgColor;
            return;
        }
        mStatus.animate().cancel();
        mStatus.animate().alpha(0f).translationY(m3.dp(6)).setDuration(90)
                .setInterpolator(M3.EMPHASIZED)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        mStatus.setText(text);
                        mStatus.setTextColor(fgColor);
                        animateStatusColor(bgColor);
                        mStatus.setTranslationY(m3.dp(-6));
                        mStatus.animate().alpha(1f).translationY(0f)
                                .setDuration(220).setInterpolator(M3.FAST_OUT_SLOW_IN).start();
                    }
                }).start();
    }

    private void animateStatusColor(final int target) {
        if (mStatusAnimator != null) {
            mStatusAnimator.cancel();
        }
        ValueAnimator animator = ValueAnimator.ofObject(new ArgbEvaluator(),
                mStatusBgColor, target);
        animator.setDuration(240);
        animator.setInterpolator(M3.FAST_OUT_SLOW_IN);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                int color = (Integer) animation.getAnimatedValue();
                mStatusBg.setColor(color);
                mStatusBgColor = color;
            }
        });
        mStatusAnimator = animator;
        animator.start();
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private void animateIn() {
        ViewGroup root = findRoot();
        if (root != null) {
            int delay = 0;
            for (int i = 0; i < root.getChildCount(); i++) {
                View child = root.getChildAt(i);
                if (child == mApply || child == mStatus) {
                    continue;
                }
                animateChild(child, delay);
                delay += 55;
            }
        }
        animateChild(mStatus, 300);
    }

    private ViewGroup findRoot() {
        View content = findViewById(android.R.id.content);
        if (content instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) content;
            if (group.getChildCount() > 0) {
                View child = group.getChildAt(0);
                if (child instanceof ScrollView) {
                    View inner = ((ScrollView) child).getChildAt(0);
                    if (inner instanceof ViewGroup) {
                        return (ViewGroup) inner;
                    }
                }
            }
        }
        return null;
    }

    private void animateChild(View view, int delay) {
        if (view == null) {
            return;
        }
        view.setAlpha(0f);
        view.setTranslationY(m3.dp(18));
        view.animate().alpha(1f).translationY(0f)
                .setStartDelay(delay)
                .setDuration(420)
                .setInterpolator(M3.FAST_OUT_SLOW_IN)
                .start();
    }

    /* ------------------------------------------------------------------ */
    /* helpers                                                             */
    /* ------------------------------------------------------------------ */

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
