package com.familyguard.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Full-screen rest page shown on the controlled tablet for
 * 远程休息 / 番茄钟 / 限时到 / 使用时段外. Launched (and updated via
 * onNewIntent) by GuardService with extras:
 *   mode     "rest" | "pomodoro" | "limit" | "window"
 *   title    large heading (empty = per-mode default)
 *   subtitle plain-language explanation (empty = per-mode default)
 *   endAt    epoch ms when this page ends by itself, 0 = no countdown
 *   pkg      package the page is about (limit mode), may be empty
 *   appLabel display name of pkg, may be empty
 *   phase    pomodoro phase ("focus"/"break"/...), may be empty
 *
 * While visible it polls the "overlay_mode" pref every tick: when
 * GuardService clears it (parent ended it remotely, extension
 * granted, schedule moved on) this page finishes by itself. User
 * actions are reported through GuardService.onOverlayAction:
 *   "extension_request"  limit mode, 申请多用10分钟 tapped
 *   "parent_end"         家长结束 verified with 操作密码/主密码
 *   "expired"            countdown reached zero (then finish)
 * Back does nothing but toast; the only ways out are the countdown,
 * the parent password, or GuardService clearing overlay_mode.
 */
public class RestActivity extends Activity {
    static final String EXTRA_MODE = "mode";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_SUBTITLE = "subtitle";
    static final String EXTRA_END_AT = "endAt";
    static final String EXTRA_PKG = "pkg";
    static final String EXTRA_APP_LABEL = "appLabel";
    static final String EXTRA_PHASE = "phase";

    static final String MODE_REST = "rest";
    static final String MODE_POMODORO = "pomodoro";
    static final String MODE_LIMIT = "limit";
    static final String MODE_WINDOW = "window";

    private static final long TICK_MS = 500L;
    /** Startup grace before an empty overlay_mode means "ended":
     *  covers a launch that races the pref being written. Once a
     *  non-empty value has been seen, empty finishes immediately. */
    private static final long STARTUP_GRACE_MS = 3000L;
    private static final int MAX_PW_FAILURES = 5;

    private String mode = "";
    private String pkg = "";
    private String appLabel = "";
    private String phase = "";
    private long endAt;
    /** Full length of the current countdown, for the progress bar.
     *  Captured when a new endAt arrives; re-sent intents with the
     *  same endAt keep the original total so progress doesn't jump. */
    private long totalMs;

    private boolean extensionRequested;
    private boolean expiredSent;
    private boolean parentEnded;
    private boolean seenOverlayMode;
    private long createdAtMs;
    private int pwFailures;
    private boolean verifying;
    private AlertDialog pwDialog;
    private Toast toast;
    /** OnBackInvokedCallback on API 33+, held as Object so this
     *  class still loads on minSdk 26. */
    private Object backCallback;

    // Palette, chosen once from uiMode night in onCreate.
    private boolean night;
    private int cCard;
    private int cTitle;
    private int cSub;
    private int cTrack;
    private int cSecondaryBg;
    private int cSecondaryText;

    private TextView iconView;
    private TextView phaseView;
    private TextView titleView;
    private TextView subtitleView;
    private TextView appLabelView;
    private TextView countdownView;
    private ProgressBar progressBar;
    private TextView hintView;
    private Button extensionBtn;
    private Button parentBtn;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;
            // Remote end: GuardService clears overlay_mode and this
            // page takes itself down, whatever the countdown says.
            String overlayMode = Config.prefs(RestActivity.this)
                    .getString("overlay_mode", "");
            if (overlayMode != null && overlayMode.length() > 0) {
                seenOverlayMode = true;
            } else if (seenOverlayMode
                    || System.currentTimeMillis() - createdAtMs
                            > STARTUP_GRACE_MS) {
                finish();
                return;
            }
            updateCountdown();
            if (!isFinishing()) handler.postDelayed(this, TICK_MS);
        }
    };

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        createdAtMs = System.currentTimeMillis();
        // Keep the countdown visible; also show over the lock screen
        // like MessageActivity (API 27+ methods, minSdk is 26).
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (night) {
            cCard = Color.rgb(30, 41, 59);        // slate-800
            cTitle = Color.rgb(241, 245, 249);    // slate-100
            cSub = Color.rgb(148, 163, 184);      // slate-400
            cTrack = Color.rgb(51, 65, 85);       // slate-700
            cSecondaryBg = Color.rgb(51, 65, 85);
            cSecondaryText = Color.rgb(226, 232, 240);
        } else {
            cCard = Color.WHITE;
            cTitle = Color.rgb(15, 23, 42);       // slate-900
            cSub = Color.rgb(100, 116, 139);      // slate-500
            cTrack = Color.rgb(226, 232, 240);    // slate-200
            cSecondaryBg = Color.rgb(241, 245, 249);
            cSecondaryText = Color.rgb(51, 65, 85);
        }
        setContentView(buildUi());
        applyIntent(getIntent());
        handler.post(tick);
        // If predictive back is ever enabled in the manifest,
        // onBackPressed stops being called on API 33+; register
        // the callback too so back still only toasts.
        if (Build.VERSION.SDK_INT >= 33) {
            android.window.OnBackInvokedCallback cb =
                    new android.window.OnBackInvokedCallback() {
                        @Override public void onBackInvoked() {
                            onBackPressed();
                        }
                    };
            backCallback = cb;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher
                            .PRIORITY_DEFAULT, cb);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // New phase / extension granted / different app: refresh in
        // place instead of stacking a second copy of this page.
        applyIntent(intent);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) backCallback);
            backCallback = null;
        }
        if (pwDialog != null) {
            pwDialog.dismiss();
            pwDialog = null;
        }
        if (toast != null) toast.cancel();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Not a way out; say so kindly instead of ignoring silently.
        toast(MODE_LIMIT.equals(mode)
                ? "这个应用今天用满啦，先休息一下吧"
                : "还没到时间，先休息一下吧");
    }

    // ------------------------------------------------------------ UI

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(night
                ? Color.rgb(15, 23, 42)           // slate-900
                : Color.rgb(241, 245, 249));      // slate-100

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER);
        outer.setPadding(dp(24), dp(24), dp(24), dp(24));
        scroll.addView(outer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(cCard);
        cardBg.setCornerRadius(dp(28));
        card.setBackground(cardBg);
        card.setElevation(dp(6));
        card.setPadding(dp(32), dp(36), dp(32), dp(28));
        int screenW = getResources().getDisplayMetrics().widthPixels;
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                Math.min(screenW - dp(48), dp(560)),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.addView(card, cardLp);

        iconView = new TextView(this);
        iconView.setTextSize(44);
        iconView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                dp(92), dp(92));
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(iconView, iconLp);

        phaseView = new TextView(this);
        phaseView.setTextSize(14);
        phaseView.setTypeface(Typeface.DEFAULT_BOLD);
        phaseView.setGravity(Gravity.CENTER);
        phaseView.setPadding(dp(14), dp(5), dp(14), dp(5));
        LinearLayout.LayoutParams phaseLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        phaseLp.gravity = Gravity.CENTER_HORIZONTAL;
        phaseLp.setMargins(0, dp(16), 0, 0);
        card.addView(phaseView, phaseLp);

        titleView = new TextView(this);
        titleView.setTextSize(34);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextColor(cTitle);
        titleView.setGravity(Gravity.CENTER);
        titleView.setPadding(0, dp(14), 0, 0);
        card.addView(titleView, matchWrap());

        subtitleView = new TextView(this);
        subtitleView.setTextSize(17);
        subtitleView.setTextColor(cSub);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setLineSpacing(dp(3), 1.15f);
        subtitleView.setPadding(0, dp(10), 0, 0);
        card.addView(subtitleView, matchWrap());

        appLabelView = new TextView(this);
        appLabelView.setTextSize(15);
        appLabelView.setTextColor(cSub);
        appLabelView.setGravity(Gravity.CENTER);
        appLabelView.setPadding(0, dp(8), 0, 0);
        card.addView(appLabelView, matchWrap());

        countdownView = new TextView(this);
        countdownView.setTextSize(76);
        countdownView.setTypeface(Typeface.create(
                Typeface.MONOSPACE, Typeface.BOLD));
        countdownView.setTextColor(cTitle);
        countdownView.setGravity(Gravity.CENTER);
        countdownView.setPadding(0, dp(22), 0, 0);
        card.addView(countdownView, matchWrap());

        progressBar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(cTrack));
        LinearLayout.LayoutParams barLp = matchWrap();
        barLp.setMargins(dp(8), dp(14), dp(8), 0);
        barLp.height = dp(10);
        card.addView(progressBar, barLp);

        hintView = new TextView(this);
        hintView.setTextSize(14);
        hintView.setTextColor(cSub);
        hintView.setGravity(Gravity.CENTER);
        hintView.setPadding(0, dp(12), 0, dp(24));
        card.addView(hintView, matchWrap());

        extensionBtn = new Button(this);
        extensionBtn.setText("申请多用10分钟");
        extensionBtn.setTextSize(18);
        extensionBtn.setTypeface(Typeface.DEFAULT_BOLD);
        extensionBtn.setTextColor(Color.WHITE);
        extensionBtn.setAllCaps(false);
        extensionBtn.setMinHeight(dp(58));
        extensionBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestExtension(); }
        });
        LinearLayout.LayoutParams extLp = matchWrap();
        extLp.setMargins(0, 0, 0, dp(12));
        card.addView(extensionBtn, extLp);

        parentBtn = new Button(this);
        parentBtn.setText("家长结束");
        parentBtn.setTextSize(16);
        parentBtn.setTextColor(cSecondaryText);
        parentBtn.setAllCaps(false);
        parentBtn.setMinHeight(dp(54));
        GradientDrawable parentBg = new GradientDrawable();
        parentBg.setColor(cSecondaryBg);
        parentBg.setCornerRadius(dp(14));
        if (!night) parentBg.setStroke(dp(1), cTrack);
        parentBtn.setBackground(parentBg);
        parentBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askParentEnd(); }
        });
        card.addView(parentBtn, matchWrap());

        return scroll;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radiusDp));
        return bg;
    }

    /** Accent per mode: rest teal, pomodoro tomato orange,
     *  limit amber, window indigo. */
    private int accentColor() {
        if (MODE_REST.equals(mode)) return Color.rgb(13, 148, 136);
        if (MODE_POMODORO.equals(mode)) return Color.rgb(234, 88, 12);
        if (MODE_LIMIT.equals(mode)) return Color.rgb(217, 119, 6);
        if (MODE_WINDOW.equals(mode)) return Color.rgb(79, 70, 229);
        return Color.rgb(37, 99, 235);
    }

    private boolean isBreakPhase() {
        return "break".equals(phase) || "rest".equals(phase)
                || "long_break".equals(phase) || "休息".equals(phase);
    }

    private String phaseLabel() {
        if ("focus".equals(phase) || "work".equals(phase)
                || "专注".equals(phase)) return "🍅 专注时间";
        if ("long_break".equals(phase)) return "☕ 长休息";
        if (isBreakPhase()) return "☕ 休息时间";
        return "";
    }

    private String iconEmoji() {
        if (MODE_POMODORO.equals(mode)) return isBreakPhase() ? "☕" : "🍅";
        if (MODE_LIMIT.equals(mode)) return "⏰";
        if (MODE_WINDOW.equals(mode)) return "🕐";
        return "🌙"; // rest and anything unknown
    }

    private String defaultTitle() {
        if (MODE_POMODORO.equals(mode)) {
            return isBreakPhase() ? "休息一下" : "专心学习";
        }
        if (MODE_LIMIT.equals(mode)) return "今天用得够久啦";
        if (MODE_WINDOW.equals(mode)) return "现在不是使用时间";
        return "休息一下";
    }

    private String defaultSubtitle() {
        if (MODE_POMODORO.equals(mode)) {
            return isBreakPhase()
                    ? "站起来活动活动，看看远处，让眼睛休息一下。"
                    : "先专心把这一段学完，时间到了就可以休息啦。";
        }
        if (MODE_LIMIT.equals(mode)) {
            return "这个应用今天已经用满了，先停一停，活动一下吧。";
        }
        if (MODE_WINDOW.equals(mode)) {
            return "现在不在可以用的时间里，到了时间再来吧。";
        }
        return "家长让你先休息一会儿，时间到了就可以继续啦。";
    }

    // ------------------------------------------------------- extras

    private static String str(Intent intent, String key) {
        if (intent == null) return "";
        String v = intent.getStringExtra(key);
        return v == null ? "" : v;
    }

    private void applyIntent(Intent intent) {
        String newMode = str(intent, EXTRA_MODE);
        long newEndAt = intent == null ? 0L
                : intent.getLongExtra(EXTRA_END_AT, 0L);
        boolean changed = !newMode.equals(mode) || newEndAt != endAt;

        mode = newMode;
        pkg = str(intent, EXTRA_PKG);
        appLabel = str(intent, EXTRA_APP_LABEL);
        phase = str(intent, EXTRA_PHASE);
        endAt = newEndAt;
        if (changed) {
            // A fresh countdown (or a fresh page): progress starts
            // full again and 申请 can be tapped again.
            totalMs = endAt > 0
                    ? Math.max(endAt - System.currentTimeMillis(), 1L)
                    : 0L;
            extensionRequested = false;
            expiredSent = false;
        }

        int accent = accentColor();
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setShape(GradientDrawable.OVAL);
        iconBg.setColor(Color.argb(night ? 56 : 30,
                Color.red(accent), Color.green(accent), Color.blue(accent)));
        iconView.setBackground(iconBg);
        iconView.setText(iconEmoji());

        String chip = phaseLabel();
        phaseView.setText(chip);
        phaseView.setTextColor(accent);
        phaseView.setBackground(rounded(Color.argb(night ? 56 : 30,
                Color.red(accent), Color.green(accent),
                Color.blue(accent)), 999));
        phaseView.setVisibility(chip.length() > 0
                ? View.VISIBLE : View.GONE);

        String title = str(intent, EXTRA_TITLE);
        titleView.setText(title.length() > 0 ? title : defaultTitle());
        String subtitle = str(intent, EXTRA_SUBTITLE);
        subtitleView.setText(subtitle.length() > 0
                ? subtitle : defaultSubtitle());

        if (appLabel.length() > 0) {
            appLabelView.setText(MODE_LIMIT.equals(mode)
                    ? "「" + appLabel + "」今天已经用满啦"
                    : "「" + appLabel + "」");
            appLabelView.setVisibility(View.VISIBLE);
        } else {
            appLabelView.setVisibility(View.GONE);
        }

        boolean hasCountdown = endAt > 0;
        countdownView.setVisibility(hasCountdown
                ? View.VISIBLE : View.GONE);
        progressBar.setVisibility(hasCountdown
                ? View.VISIBLE : View.GONE);
        progressBar.setProgressTintList(
                android.content.res.ColorStateList.valueOf(accent));
        hintView.setText(hasCountdown
                ? "时间到了会自动结束，不用一直盯着"
                : "时间到了，这里会自动关掉");

        extensionBtn.setVisibility(MODE_LIMIT.equals(mode)
                ? View.VISIBLE : View.GONE);
        extensionBtn.setBackground(rounded(accent, 14));
        refreshExtensionBtn();

        updateCountdown();
    }

    private void refreshExtensionBtn() {
        extensionBtn.setEnabled(!extensionRequested);
        extensionBtn.setAlpha(extensionRequested ? 0.55f : 1f);
        extensionBtn.setText(extensionRequested
                ? "已申请，等家长同意…"
                : "申请多用10分钟");
    }

    // ---------------------------------------------------- countdown

    private void updateCountdown() {
        if (endAt <= 0 || expiredSent || parentEnded) return;
        long remaining = endAt - System.currentTimeMillis();
        if (remaining <= 0) {
            countdownView.setText("00:00");
            progressBar.setProgress(0);
            expire();
            return;
        }
        // Ceil so a fresh 10:00 doesn't instantly read 09:59.
        long totalSec = (remaining + 999L) / 1000L;
        countdownView.setText(String.format(Locale.US, "%02d:%02d",
                totalSec / 60L, totalSec % 60L));
        if (totalMs > 0) {
            long p = remaining * 1000L / totalMs;
            progressBar.setProgress((int) Math.max(0L,
                    Math.min(1000L, p)));
        }
    }

    /** v3.4.5: clear persisted overlay state synchronously before
     *  finishing, so no tick can resurrect this page and no stale
     *  flag suppresses the next reminder — even if the guard
     *  service is momentarily dead. */
    private void clearPersistedState(boolean parentStop) {
        android.content.SharedPreferences.Editor ed =
                Config.prefs(this).edit().remove("overlay_mode")
                        .remove("overlay_pkg");
        if (MODE_REST.equals(mode)) ed.remove("rest_until");
        if (MODE_POMODORO.equals(mode)) {
            ed.remove("pomo_show_until");
            if (parentStop) ed.remove("pomo");
        }
        ed.commit();
    }

    private void expire() {
        if (expiredSent || parentEnded) return;
        expiredSent = true;
        clearPersistedState(false);
        GuardService.onOverlayAction(this, "expired", pkg, mode);
        finish();
    }

    // ------------------------------------------------------ actions

    private void requestExtension() {
        if (extensionRequested) return;
        extensionRequested = true;
        refreshExtensionBtn();
        toast("已经告诉家长啦，等一下哦");
        GuardService.onOverlayAction(this, "extension_request",
                pkg, mode);
    }

    private void askParentEnd() {
        final boolean useOpPin = Config.opPinEnabled(this);
        if (!useOpPin
                && Config.prefs(this).getString("pw_hash", null) == null) {
            // No 操作密码 and no main password set: nothing exists to
            // verify against, don't trap the parent on this page.
            parentEnd();
            return;
        }
        if (pwDialog != null && pwDialog.isShowing()) return;
        pwFailures = 0;

        final EditText et = new EditText(this);
        et.setHint(useOpPin ? "请输入操作密码" : "请输入主密码");
        et.setSingleLine(true);
        et.setTextSize(18);
        et.setMinHeight(dp(56));
        et.setPadding(dp(16), dp(10), dp(16), dp(10));
        et.setInputType(useOpPin
                ? InputType.TYPE_CLASS_NUMBER
                        | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setTextColor(cTitle);
        et.setHintTextColor(cSub);
        GradientDrawable etBg = rounded(night
                ? Color.rgb(15, 23, 42) : Color.rgb(248, 250, 252), 12);
        etBg.setStroke(dp(1), night
                ? Color.rgb(51, 65, 85) : Color.rgb(203, 213, 225));
        et.setBackground(etBg);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(et);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("家长结束")
                .setMessage(useOpPin
                        ? "请输入操作密码，确认是家长在操作。"
                        : "未设置操作密码，请输入主密码，确认是家长在操作。")
                .setView(wrap)
                .setPositiveButton("确定", null)
                .setNegativeButton("取消", null)
                .create();
        pwDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (pwDialog == d) pwDialog = null;
            }
        });
        dialog.show();
        styleBareDialog(dialog);
        // Keep the dialog open on a wrong password instead of the
        // default dismiss-on-tap, so a typo doesn't mean reopening.
        final Button ok = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                verifyParent(et, ok, useOpPin);
            }
        });
        et.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override public boolean onEditorAction(
                            TextView v, int actionId,
                            android.view.KeyEvent event) {
                        if (actionId == EditorInfo.IME_ACTION_DONE) {
                            verifyParent(et, ok, useOpPin);
                            return true;
                        }
                        return false;
                    }
                });
        et.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
    }

    /** Paint stock dialog panel/title/message/buttons to match
     *  this activity's palette (OEM panels stay white in dark). */
    private void styleBareDialog(AlertDialog dialog) {
        try {
            if (dialog.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(cCard);
                bg.setCornerRadius(dp(20));
                dialog.getWindow().setBackgroundDrawable(bg);
            }
            TextView t = (TextView) dialog.findViewById(
                    android.R.id.title);
            if (t != null) t.setTextColor(cTitle);
            TextView m = (TextView) dialog.findViewById(
                    android.R.id.message);
            if (m != null) m.setTextColor(cSub);
            int[] kinds = {AlertDialog.BUTTON_POSITIVE,
                    AlertDialog.BUTTON_NEGATIVE};
            for (int kind : kinds) {
                Button b = dialog.getButton(kind);
                if (b == null) continue;
                b.setAllCaps(false);
                b.setMinHeight(dp(50));
                b.setTextSize(16);
                if (kind == AlertDialog.BUTTON_POSITIVE) {
                    b.setTextColor(Color.WHITE);
                    GradientDrawable bb = new GradientDrawable();
                    bb.setColor(Color.rgb(37, 99, 235));
                    bb.setCornerRadius(dp(14));
                    b.setBackground(bb);
                } else {
                    b.setTextColor(cSub);
                }
            }
        } catch (Exception ignored) {}
    }

    private void verifyParent(final EditText et, final Button ok,
                              final boolean useOpPin) {
        if (verifying) return;
        final String input = et.getText().toString();
        if (input.length() == 0) {
            toast(useOpPin ? "请先输入操作密码" : "请先输入主密码");
            return;
        }
        verifying = true;
        ok.setEnabled(false);
        ok.setText("验证中…");
        // PBKDF2 (60k rounds in Config) is too slow for the UI thread.
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean passed = useOpPin
                        ? Config.checkOpPin(RestActivity.this, input)
                        : Config.checkPassword(RestActivity.this, input);
                handler.post(new Runnable() {
                    @Override public void run() {
                        verifying = false;
                        if (isFinishing() || isDestroyed()) return;
                        ok.setEnabled(true);
                        ok.setText("确定");
                        if (passed) {
                            if (pwDialog != null) pwDialog.dismiss();
                            parentEnd();
                            return;
                        }
                        pwFailures++;
                        et.setText("");
                        if (pwFailures >= MAX_PW_FAILURES) {
                            if (pwDialog != null) pwDialog.dismiss();
                            toast("试的次数太多啦，请让家长来结束");
                        } else {
                            toast("密码不对，再试一次");
                        }
                    }
                });
            }
        }, "rest-pw-verify").start();
    }

    private void parentEnd() {
        if (parentEnded || expiredSent) return;
        parentEnded = true;
        clearPersistedState(true);
        GuardService.onOverlayAction(this, "parent_end", pkg, mode);
        finish();
    }

    private void toast(String text) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(this, text, Toast.LENGTH_SHORT);
        toast.show();
    }
}
