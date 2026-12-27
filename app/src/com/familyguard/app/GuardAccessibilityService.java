package com.familyguard.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.accessibilityservice.GestureDescription;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

import org.json.JSONObject;

public class GuardAccessibilityService extends AccessibilityService {
    static volatile GuardAccessibilityService instance;

    /** After the service connects the user is usually still standing on the
     *  accessibility settings page they just used to switch it on. Never
     *  bounce dangerous settings pages during this setup grace period. */
    private static final long SETUP_GRACE_MS = 3 * 60 * 1000L;
    /** Anti-tamper HOME at most once per this interval. */
    private static final long BOUNCE_DEBOUNCE_MS = 10000L;

    private long connectedAt = System.currentTimeMillis();
    private long lastTamperAt;
    private long lastBounceAt;
    /** After a bounce, suppress further dangerous-page bounces until a
     *  regular (non-settings, non-launcher) app or our own UI has been
     *  foreground, so the guard can never loop-minimize the user. */
    private boolean bounceSuppressed;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        connectedAt = System.currentTimeMillis();
        bounceSuppressed = false;
        lastBounceAt = 0;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int eventType = event.getEventType();
        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            GuardService.onWindowsChanged(getApplicationContext());
            return;
        }
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        if (pkg.length() == 0) return;

        Context ctx = getApplicationContext();
        CharSequence classCs = event.getClassName();
        String className = classCs == null ? "" : classCs.toString();

        // Our own UI is always safe: never bounce it, and seeing it clears
        // any tamper/bounce suppression state.
        if (pkg.equals(getPackageName())) {
            bounceSuppressed = false;
            GuardService.onForegroundHint(ctx, pkg, className);
            GuardService.onWindowsChanged(ctx);
            return;
        }

        boolean dangerous = isDangerousSettingsPage(pkg, event.getClassName());
        if (!dangerous) {
            // A regular app coming to the foreground re-arms the bounce.
            // Launcher/systemui do not: they are what HOME lands on, and
            // clearing there would let a settings task re-trigger instantly.
            if (!isSettingsLikePackage(pkg) && !isLauncherOrSystemUi(pkg)) {
                bounceSuppressed = false;
            }
            GuardService.onForegroundHint(ctx, pkg, className);
            GuardService.onWindowsChanged(ctx);
            return;
        }

        // Dangerous settings page. Bounce only when fully armed: controlled
        // end, configured, maintenance inactive, setup grace over, not
        // suppressed, and debounced.
        long now = System.currentTimeMillis();
        boolean armed = !Config.isControl(ctx)
                && Config.isConfigured(ctx)
                && !Config.maintenanceActive(ctx)
                && now - connectedAt >= SETUP_GRACE_MS
                && !bounceSuppressed
                && now - lastBounceAt >= BOUNCE_DEBOUNCE_MS;
        if (!armed) {
            // Setup grace / maintenance / suppression: let the user stay on
            // this page (they are probably mid-setup). Still report it.
            GuardService.onForegroundHint(ctx, pkg, className);
            GuardService.onWindowsChanged(ctx);
            return;
        }
        lastBounceAt = now;
        bounceSuppressed = true;
        performGlobalAction(GLOBAL_ACTION_HOME);
        if (now - lastTamperAt > 10000) {
            lastTamperAt = now;
            GuardService.publishTamperAlert(ctx);
        }
    }

    private boolean isSettingsLikePackage(String pkg) {
        return "com.android.settings".equals(pkg)
                || "com.miui.securitycenter".equals(pkg)
                || "com.miui.packageinstaller".equals(pkg)
                || "com.android.packageinstaller".equals(pkg)
                || "com.google.android.packageinstaller".equals(pkg);
    }

    private boolean isLauncherOrSystemUi(String pkg) {
        return "com.android.systemui".equals(pkg)
                || "com.miui.home".equals(pkg)
                || pkg.contains("launcher");
    }

    /**
     * Settings / security-center pages that can force-stop, uninstall, or
     * revoke the guard's permissions. Class names vary by OEM, so match on
     * package + class-name keywords.
     */
    private boolean isDangerousSettingsPage(String pkg, CharSequence classCs) {
        if (!isSettingsLikePackage(pkg)) return false;
        if (classCs == null) return false;
        String cls = classCs.toString().toLowerCase(Locale.US);
        String[] keywords = {
                "appinfo", "installedapp", "appdetail", "manageapplication",
                "accessibility", "usageaccess", "deviceadmin", "adminsettings",
                "runningservice", "appops", "permission", "batteryoptimization",
                "uninstall", "packageinstaller", "applicationsettings",
                "appmanager", "autostart"
        };
        for (String k : keywords) {
            if (cls.contains(k)) return true;
        }
        return false;
    }


    // ---------- remote warning overlay （发提醒， v2.5) ----------
    // Full-screen dim + card over whatever app is in front, via
    // TYPE_ACCESSIBILITY_OVERLAY (no extra permission needed beyond
    // the accessibility service itself). The window belongs to our
    // package, so visible-apps/blacklist logic already excludes it;
    // a screenshot taken while it is up simply shows the overlay.

    interface MessageCallback {
        /** reason: confirmed / timeout / replaced / dismissed */
        void onMessageDone(String requestId, String reason);
    }

    private final Handler overlayHandler = new Handler(Looper.getMainLooper());
    private View overlayView;
    private String overlayRequestId = "";
    private MessageCallback overlayCallback;
    private final Runnable overlayTimeout = new Runnable() {
        @Override public void run() { dismissOverlay("timeout"); }
    };

    static boolean isOverlayShowing() {
        GuardAccessibilityService s = instance;
        return s != null && s.overlayView != null;
    }

    /**
     * Show the parent's warning over the current app. Returns false
     * when the accessibility service is not connected or the window
     * could not be added (caller falls back to a notification).
     * Must be called on the main thread.
     */
    static boolean showMessageOverlay(String text, String requestId,
                                      boolean vibrate, boolean sound,
                                      String senderTitle,
                                      MessageCallback callback) {
        GuardAccessibilityService s = instance;
        if (s == null) return false;
        return s.showOverlay(text, requestId, vibrate, sound,
                senderTitle, callback);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable roundedBg(int fill, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private boolean showOverlay(String text, String requestId,
                                boolean vibrate, boolean sound,
                                String senderTitle,
                                MessageCallback callback) {
        // A newer warning replaces the one on screen; the old one is
        // reported as replaced (not confirmed) to the control end.
        if (overlayView != null) dismissOverlay("replaced");
        if (hdOverlayView != null) dismissHdOverlay("replaced");
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return false;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xB3000000); // dimmed backdrop
        root.setClickable(true); // swallow taps behind the card

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(roundedBg(Color.WHITE, 24));
        card.setElevation(dp(8));
        card.setPadding(dp(28), dp(28), dp(28), dp(24));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_app_icon);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setContentDescription("学伴守护图标");
        card.addView(icon, new LinearLayout.LayoutParams(dp(64), dp(64)));

        TextView title = new TextView(this);
        // 来自{自称}的提醒， 自称 word bold orange (v2.5.2).
        title.setText(Config.reminderTitle(senderTitle));
        title.setTextSize(19);
        title.setTextColor(Color.rgb(100, 116, 139));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        card.addView(title);

        TextView body = new TextView(this);
        body.setText(text);
        body.setTextSize(28);
        body.setTypeface(Typeface.DEFAULT_BOLD);
        body.setTextColor(Color.rgb(15, 23, 42));
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(dp(4), 1.2f);
        ScrollView bodyScroll = new ScrollView(this);
        bodyScroll.addView(body);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                text.length() > 60 ? dp(300)
                        : LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.setMargins(0, dp(4), 0, dp(20));
        card.addView(bodyScroll, bodyLp);

        Button ok = new Button(this);
        ok.setText("知道了");
        ok.setTextSize(18);
        ok.setTextColor(Color.WHITE);
        ok.setAllCaps(false);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        ok.setBackground(roundedBg(Color.rgb(37, 99, 235), 14));
        ok.setMinHeight(dp(56));
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dismissOverlay("confirmed");
            }
        });
        card.addView(ok, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(screenW - dp(48), dp(560));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                cardW, FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        root.addView(card, cardLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            return false;
        }
        overlayView = root;
        overlayRequestId = requestId == null ? "" : requestId;
        overlayCallback = callback;
        overlayHandler.removeCallbacks(overlayTimeout);
        overlayHandler.postDelayed(overlayTimeout, 60000L);
        if (vibrate) vibrateAlert();
        if (sound) playAlertSound();
        return true;
    }

    /** Dismiss the overlay (if any) and report how it ended. Main thread. */
    private void dismissOverlay(String reason) {
        overlayHandler.removeCallbacks(overlayTimeout);
        View view = overlayView;
        String requestId = overlayRequestId;
        MessageCallback cb = overlayCallback;
        overlayView = null;
        overlayRequestId = "";
        overlayCallback = null;
        if (view != null) {
            try {
                WindowManager wm = (WindowManager)
                        getSystemService(WINDOW_SERVICE);
                if (wm != null) wm.removeView(view);
            } catch (Exception ignored) {}
        }
        if (cb != null && requestId.length() > 0) {
            try { cb.onMessageDone(requestId, reason); }
            catch (Exception ignored) {}
        }
    }

    // ---------- HD consent prompt overlay (v1.2.4) ----------
    // Background activity launch is silently blocked on many
    // ROMs and the full-screen-intent notification is not
    // auto-granted on Android 14+, so the system screen-capture
    // dialog never appeared. This card is the reliable visible
    // prompt (same window type as 发提醒）: the child's tap is a
    // real user interaction, and launching the consent activity
    // right after it is exempt from background-launch rules.

    interface HdPromptCallback {
        /** reason: shown / tapped / timeout / failed */
        void onHdPrompt(String sessionId, String reason);
    }

    private View hdOverlayView;
    private String hdOverlaySessionId = "";
    private HdPromptCallback hdOverlayCallback;
    private final Runnable hdOverlayTimeout = new Runnable() {
        @Override public void run() { dismissHdOverlay("timeout"); }
    };

    static boolean isHdPromptShowing() {
        GuardAccessibilityService s = instance;
        return s != null && s.hdOverlayView != null;
    }

    /** False only when accessibility is not connected; the card
     *  itself is posted to the main thread and reports shown /
     *  failed through the callback. */
    static boolean requestHdConsentOverlay(final String sessionId,
                                           final String requesterId,
                                           HdPromptCallback callback) {
        final GuardAccessibilityService s = instance;
        if (s == null) return false;
        s.overlayHandler.post(new Runnable() {
            @Override public void run() {
                s.showHdOverlay(sessionId, requesterId, callback);
            }
        });
        return true;
    }

    static void dismissHdConsentOverlay(final String reason) {
        final GuardAccessibilityService s = instance;
        if (s == null) return;
        s.overlayHandler.post(new Runnable() {
            @Override public void run() { s.dismissHdOverlay(reason); }
        });
    }

    private void showHdOverlay(final String sessionId,
                               final String requesterId,
                               HdPromptCallback callback) {
        if (hdOverlayView != null) dismissHdOverlay("replaced");
        if (overlayView != null) dismissOverlay("replaced");
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) {
            if (callback != null) callback.onHdPrompt(sessionId, "failed");
            return;
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xB3000000);
        root.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(roundedBg(Color.WHITE, 24));
        card.setElevation(dp(8));
        card.setPadding(dp(28), dp(28), dp(28), dp(24));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_app_icon);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setContentDescription("学伴守护图标");
        card.addView(icon, new LinearLayout.LayoutParams(dp(64), dp(64)));

        TextView title = new TextView(this);
        title.setText("家长请求高清实时画面");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.rgb(15, 23, 42));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(8));
        card.addView(title);

        TextView body = new TextView(this);
        body.setText("点“知道了”后，系统会再问一次是否允许共享整个屏幕，"
                + "点“允许/开始”即可。共享期间通知栏会显示提示，"
                + "也可以随时在通知栏停止。");
        body.setTextSize(16);
        body.setTextColor(Color.rgb(71, 85, 105));
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(dp(4), 1.2f);
        body.setPadding(0, 0, 0, dp(20));
        card.addView(body);

        Button allow = new Button(this);
        allow.setText("知道了");
        allow.setTextSize(18);
        allow.setTextColor(Color.WHITE);
        allow.setAllCaps(false);
        allow.setTypeface(Typeface.DEFAULT_BOLD);
        allow.setBackground(roundedBg(Color.rgb(37, 99, 235), 14));
        allow.setMinHeight(dp(56));
        allow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Launch FIRST, while this card (visible window)
                // and the tap (user interaction) still exist:
                // dismissing first throws away exactly the
                // background-launch exemption we rely on, and a
                // blocked launch throws no exception to catch.
                try {
                    Intent i = new Intent(
                            GuardAccessibilityService.this,
                            HdConsentActivity.class);
                    i.putExtra(HdConsentActivity.EXTRA_SESSION,
                            sessionId);
                    i.putExtra(HdConsentActivity.EXTRA_REQUESTER,
                            requesterId);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception ignored) {}
                dismissHdOverlay("tapped");
            }
        });
        card.addView(allow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(screenW - dp(48), dp(560));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                cardW, FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        root.addView(card, cardLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            if (callback != null) callback.onHdPrompt(sessionId, "failed");
            return;
        }
        hdOverlayView = root;
        hdOverlaySessionId = sessionId == null ? "" : sessionId;
        hdOverlayCallback = callback;
        overlayHandler.removeCallbacks(hdOverlayTimeout);
        overlayHandler.postDelayed(hdOverlayTimeout, 70000L);
        vibrateAlert();
        if (callback != null) callback.onHdPrompt(sessionId, "shown");
    }

    /** Main thread. */
    private void dismissHdOverlay(String reason) {
        overlayHandler.removeCallbacks(hdOverlayTimeout);
        View view = hdOverlayView;
        String sessionId = hdOverlaySessionId;
        HdPromptCallback cb = hdOverlayCallback;
        hdOverlayView = null;
        hdOverlaySessionId = "";
        hdOverlayCallback = null;
        if (view != null) {
            try {
                WindowManager wm = (WindowManager)
                        getSystemService(WINDOW_SERVICE);
                if (wm != null) wm.removeView(view);
            } catch (Exception ignored) {}
        }
        if (cb != null && sessionId.length() > 0) {
            try { cb.onHdPrompt(sessionId, reason); }
            catch (Exception ignored) {}
        }
    }

    private void vibrateAlert() {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            v.vibrate(VibrationEffect.createWaveform(
                    new long[]{0, 300, 150, 300}, -1));
        } catch (Exception ignored) {}
    }

    private void playAlertSound() {
        try {
            Uri uri = RingtoneManager.getDefaultUri(
                    RingtoneManager.TYPE_NOTIFICATION);
            if (uri == null) return;
            Ringtone r = RingtoneManager.getRingtone(this, uri);
            if (r == null) return;
            r.setAudioAttributes(new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(
                            android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            r.play();
        } catch (Exception ignored) {}
    }

    // ---------- pomodoro floating countdown (v3.4.5) ----------
    // Small draggable pill over other apps during focus phase.
    // Tap expands （收起 / 停止-家长输密码）; minimized state and
    // position persist across per-second updates. Break phase
    // uses the fullscreen rest page instead (GuardService hides
    // this window then).

    private View pomoFloatView;
    private TextView pomoFloatText;
    private LinearLayout pomoFloatButtons;
    private WindowManager.LayoutParams pomoFloatLp;
    private boolean pomoFloatExpanded;
    private long pomoFloatEndAt;
    private int pomoFloatCycle = 1;
    private final Runnable pomoFloatTick = new Runnable() {
        @Override public void run() {
            if (pomoFloatView == null) return;
            // v3.4.6: self-hide when the pomodoro behind this
            // window is gone, no longer in focus, or long past
            // its end (guard service dead, so nobody else will
            // take it down) — instead of a stuck 00:00 pill that
            // cannot be closed. The 10s grace lets the guard
            // service advance the phase at expiry first. A live
            // focus phase also re-syncs end/cycle from prefs.
            if (pomodoroFloatStale()) {
                hidePomodoroFloatInner();
                return;
            }
            refreshPomodoroFloatText();
            overlayHandler.postDelayed(this, 500L);
        }
    };

    private boolean pomodoroFloatStale() {
        String raw = Config.prefs(this).getString("pomo", "");
        if (raw == null || raw.length() == 0) return true;
        try {
            JSONObject pomo = new JSONObject(raw);
            if (!"focus".equals(pomo.optString("phase", ""))) {
                return true;
            }
            long endAt = pomo.optLong("phaseEndAt", 0);
            if (endAt <= 0
                    || System.currentTimeMillis() > endAt + 10000L) {
                return true;
            }
            pomoFloatEndAt = endAt;
            pomoFloatCycle = Math.max(1, pomo.optInt("cycle", 1));
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    static void showPomodoroFloat(long endAt, int cycle) {
        GuardAccessibilityService s = instance;
        if (s == null) return;
        s.overlayHandler.post(new Runnable() {
            @Override public void run() {
                GuardAccessibilityService svc = instance;
                if (svc != null) svc.showPomodoroFloatInner(endAt, cycle);
            }
        });
    }

    static void hidePomodoroFloat() {
        GuardAccessibilityService s = instance;
        if (s == null) return;
        s.overlayHandler.post(new Runnable() {
            @Override public void run() {
                GuardAccessibilityService svc = instance;
                if (svc != null) svc.hidePomodoroFloatInner();
            }
        });
    }

    private void refreshPomodoroFloatText() {
        if (pomoFloatText == null) return;
        long remain = Math.max(0L,
                pomoFloatEndAt - System.currentTimeMillis());
        long sec = (remain + 999L) / 1000L;
        pomoFloatText.setText("🍅 " + String.format(Locale.US,
                "%02d:%02d", sec / 60L, sec % 60L)
                + " 专注·第" + pomoFloatCycle + "轮"
                + (pomoFloatExpanded ? "" : " ›"));
    }

    private void showPomodoroFloatInner(long endAt, int cycle) {
        pomoFloatEndAt = endAt;
        pomoFloatCycle = Math.max(1, cycle);
        if (pomoFloatView != null) {
            refreshPomodoroFloatText();
            return;
        }
        WindowManager wm = (WindowManager)
                getSystemService(WINDOW_SERVICE);
        if (wm == null) return;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(roundedBg(Color.argb(235, 30, 41, 59), 999));
        root.setPadding(dp(14), dp(8), dp(14), dp(8));
        root.setElevation(dp(6));
        root.setContentDescription("番茄钟倒计时，点按展开，可拖动");

        pomoFloatText = new TextView(this);
        pomoFloatText.setTextSize(16);
        pomoFloatText.setTypeface(Typeface.DEFAULT_BOLD);
        pomoFloatText.setTextColor(Color.WHITE);
        pomoFloatText.setGravity(Gravity.CENTER);
        pomoFloatText.setMinHeight(dp(32));
        root.addView(pomoFloatText);

        pomoFloatButtons = new LinearLayout(this);
        pomoFloatButtons.setOrientation(LinearLayout.HORIZONTAL);
        pomoFloatButtons.setGravity(Gravity.CENTER);
        pomoFloatButtons.setVisibility(pomoFloatExpanded
                ? View.VISIBLE : View.GONE);
        Button collapse = new Button(this);
        collapse.setText("收起");
        collapse.setAllCaps(false);
        collapse.setTextSize(14);
        collapse.setTextColor(Color.WHITE);
        collapse.setBackground(roundedBg(
                Color.argb(90, 255, 255, 255), 999));
        collapse.setMinHeight(dp(44));
        collapse.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setPomodoroFloatExpanded(false);
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(6), dp(8), dp(2));
        pomoFloatButtons.addView(collapse, blp);
        Button stop = new Button(this);
        stop.setText("停止（家长）");
        stop.setAllCaps(false);
        stop.setTextSize(14);
        stop.setTypeface(Typeface.DEFAULT_BOLD);
        stop.setTextColor(Color.WHITE);
        stop.setBackground(roundedBg(Color.rgb(211, 47, 47), 999));
        stop.setMinHeight(dp(44));
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Password is verified on the pomodoro page.
                GuardService.openPomodoroStopPage(
                        GuardAccessibilityService.this);
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(6), 0, dp(2));
        pomoFloatButtons.addView(stop, slp);
        root.addView(pomoFloatButtons);

        int screenW = getResources().getDisplayMetrics().widthPixels;
        pomoFloatLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        pomoFloatLp.gravity = Gravity.TOP | Gravity.START;
        pomoFloatLp.x = Math.max(0, screenW - dp(210));
        pomoFloatLp.y = dp(90);

        root.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = pomoFloatLp.x; startY = pomoFloatLp.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = (int) (e.getRawX() - downX);
                        int dy = (int) (e.getRawY() - downY);
                        if (Math.abs(dx) > dp(8)
                                || Math.abs(dy) > dp(8)) moved = true;
                        if (moved) {
                            pomoFloatLp.x = startX + dx;
                            pomoFloatLp.y = Math.max(0, startY + dy);
                            try {
                                WindowManager w = (WindowManager)
                                        getSystemService(WINDOW_SERVICE);
                                if (w != null && pomoFloatView != null) {
                                    w.updateViewLayout(pomoFloatView,
                                            pomoFloatLp);
                                }
                            } catch (Exception ignored) {}
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            setPomodoroFloatExpanded(
                                    !pomoFloatExpanded);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        try {
            wm.addView(root, pomoFloatLp);
        } catch (Exception e) {
            pomoFloatView = null;
            return;
        }
        pomoFloatView = root;
        refreshPomodoroFloatText();
        overlayHandler.removeCallbacks(pomoFloatTick);
        overlayHandler.postDelayed(pomoFloatTick, 500L);
    }

    private void setPomodoroFloatExpanded(boolean expanded) {
        pomoFloatExpanded = expanded;
        if (pomoFloatButtons != null) {
            pomoFloatButtons.setVisibility(expanded
                    ? View.VISIBLE : View.GONE);
        }
        refreshPomodoroFloatText();
    }

    private void hidePomodoroFloatInner() {
        overlayHandler.removeCallbacks(pomoFloatTick);
        View view = pomoFloatView;
        pomoFloatView = null;
        pomoFloatText = null;
        pomoFloatButtons = null;
        if (view != null) {
            try {
                WindowManager wm = (WindowManager)
                        getSystemService(WINDOW_SERVICE);
                if (wm != null) wm.removeView(view);
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent intent) {
        hidePomodoroFloatInner();
        dismissOverlay("dismissed");
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        hidePomodoroFloatInner();
        dismissOverlay("dismissed");
        if (instance == this) instance = null;
        // If the process/task was killed, try to revive the guard
        // service (v2.5.3). Accessibility itself can only be
        // re-enabled by the system/user, not by the app.
        try {
            if (Config.isConfigured(this) && Config.serviceEnabled(this)) {
                GuardService.start(this);
            }
        } catch (Exception ignored) {}
        super.onDestroy();
    }

    // ---------- browser URL reporting (v3.3.0) ----------
    static final java.util.Set<String> BROWSER_PACKAGES =
            new java.util.HashSet<String>(java.util.Arrays.asList(
                    "com.android.chrome", "com.chrome.beta",
                    "com.microsoft.emmx", "org.mozilla.firefox",
                    "org.mozilla.fenix", "com.quark.browser",
                    "com.UCMobile", "com.tencent.mtt",
                    "com.miui.browser", "com.android.browser",
                    "com.huawei.browser", "mark.via",
                    "mark.via.gp", "com.sec.android.app.sbrowser",
                    "com.opera.browser", "com.brave.browser",
                    "com.vivo.browser", "com.heytap.browser",
                    "com.oppo.browser", "com.sogou.activity.src",
                    "com.baidu.searchbox"));
    private static final String[] URL_BAR_IDS = {
            "url_bar", "url_field", "address_bar", "omnibox",
            "search_box", "urlbar", "location_bar", "edit_url",
            "address", "url_edit", "toolbar_url"};
    private static final java.util.regex.Pattern URL_RE =
            java.util.regex.Pattern.compile(
                    "^(?:https?://)?([a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)+)"
                            + "((?:/[^\\s]*)?)$");
    private static String cachedUrl = "";
    private static String cachedUrlPkg = "";
    private static long cachedUrlAt;

    static boolean isBrowserPackage(String pkg) {
        return pkg != null && BROWSER_PACKAGES.contains(pkg);
    }

    /** Current browser domain+path (truncated), throttled 3s. */
    static String currentBrowserUrl(String pkg) {
        if (!isBrowserPackage(pkg)) return "";
        long now = System.currentTimeMillis();
        if (pkg.equals(cachedUrlPkg) && now - cachedUrlAt < 3000) {
            return cachedUrl;
        }
        GuardAccessibilityService s = instance;
        String found = "";
        if (s != null) {
            try {
                AccessibilityNodeInfo root =
                        s.getRootInActiveWindow();
                if (root != null) {
                    found = findUrlInTree(root, 0);
                    root.recycle();
                }
                if (found.length() == 0) {
                    for (AccessibilityWindowInfo w : s.getWindows()) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r == null) continue;
                        if (pkg.equals(String.valueOf(
                                r.getPackageName()))) {
                            found = findUrlInTree(r, 0);
                        }
                        r.recycle();
                        if (found.length() > 0) break;
                    }
                }
            } catch (Exception ignored) {}
        }
        cachedUrl = found;
        cachedUrlPkg = pkg;
        cachedUrlAt = now;
        return found;
    }

    private static String findUrlInTree(AccessibilityNodeInfo node,
                                        int depth) {
        if (node == null || depth > 12) return "";
        String best = "";
        try {
            String viewId = node.getViewIdResourceName();
            CharSequence text = node.getText();
            if (text != null) {
                String t = text.toString().trim();
                boolean urlBar = false;
                if (viewId != null) {
                    String id = viewId.toLowerCase(Locale.US);
                    for (String k : URL_BAR_IDS) {
                        if (id.contains(k)) { urlBar = true; break; }
                    }
                }
                String norm = normalizeUrl(t);
                if (norm.length() > 0 && (urlBar || depth <= 6)) {
                    if (urlBar) return norm;
                    best = norm;
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) continue;
                String r = findUrlInTree(child, depth + 1);
                child.recycle();
                if (r.length() > 0) return r;
            }
        } catch (Exception ignored) {}
        return best;
    }

    /** domain + truncated path, or "" if not URL-like. */
    static String normalizeUrl(String t) {
        if (t == null) return "";
        t = t.trim();
        if (t.length() < 4 || t.length() > 300
                || t.contains(" ") || t.contains("。")) return "";
        java.util.regex.Matcher m = URL_RE.matcher(t);
        if (!m.matches()) return "";
        String domain = m.group(1).toLowerCase(Locale.US);
        if (!domain.contains(".")) return "";
        String path = m.group(2) == null ? "" : m.group(2);
        if (path.length() > 40) path = path.substring(0, 40) + "…";
        if ("/".equals(path)) path = "";
        return domain + path;
    }

    // ---------- close floating / PiP windows (v3.3.5, reworked v3.4.0) ----------
    // HOME alone shrinks some apps (e.g. 豆包 on Xiaomi) into a
    // floating mini-window instead of closing them, and
    // killBackgroundProcesses cannot kill a still-visible window.
    //
    // Why v3.3.5 still failed on 豆包 (diagnosed from the code; the
    // window snapshot logged by GuardService on every close attempt
    // will confirm which of these it was on the real device):
    //  1. Only TYPE_APPLICATION windows were considered. An app-owned
    //     overlay window (SYSTEM_ALERT_WINDOW, e.g. a floating ball /
    //     mini player) shows up as TYPE_SYSTEM, so dismiss/tap/swipe
    //     never saw it AND isPackageWindowVisible() returned false,
    //     i.e. the close was acked as successful while the window was
    //     still on screen. Matching is now by root package name for
    //     every window type except input-method / our own overlay.
    //  2. The swipe-off gesture ended at x=-width / x=screenW+width.
    //     dispatchGesture coordinates must lie inside the display;
    //     out-of-display points are clipped/rejected by many ROMs, so
    //     the fling degraded into a slow drag that just moved the
    //     window. Endpoints are now clamped inside the screen and the
    //     stroke is short (fast fling, not a 280ms drag).
    //  3. The swipe was immediately followed by the next round's
    //     HOME global action, which can cancel the still-running
    //     gesture. Gestures now report completion and the caller
    //     waits for it (plus a verify poll) before the next step.
    //  4. clickCloseNode only searched the app's own node tree and
    //     required isClickable. MIUI/HyperOS freeform （小窗） and AOSP
    //     PiP draw their title bar / close X in a *system* window
    //     (SystemUI / launcher), not in the app tree, and the X node
    //     is often not itself clickable (its parent is, or only a
    //     coordinate tap works). The search now also covers system
    //     windows overlapping the app window, climbs to clickable
    //     parents, and falls back to tapping the node's bounds.
    //  5. ACTION_DISMISS was performed on the root unconditionally
    //     and any "true" (or any in-app 关闭 button, e.g. closing a
    //     banner) counted as success and suppressed the swipe. It is
    //     now only used when the node actually lists the action, and
    //     every step is verified by re-checking window visibility.
    //
    // Honest ROM limits: there is no public API to force-stop another
    // app or to close its freeform/PiP window. Everything here is
    // best-effort UI automation. Some ROMs hide PiP/freeform
    // decorations from accessibility entirely, ignore synthetic
    // gestures on system windows, or re-open the mini-window after
    // HOME. Automating Settings → App info → Force stop was
    // deliberately NOT implemented: our own anti-tamper bounce HOME's
    // out of exactly that page (unless maintenance mode is on, which
    // a remote close must not silently enable), the Settings UI
    // differs per OEM/Android version, and a mis-tap could force-stop
    // the wrong app or leave Settings open in front of the child.
    // When all steps fail the ack/log carry the window snapshot so
    // the failure is diagnosable instead of a bare "still there".

    static final int FLING_NEAREST_SIDE = 0;
    static final int FLING_BOTTOM = 1;
    static final int FLING_FAR_SIDE = 2;
    static final int FLING_TOP = 3;

    static boolean isA11yConnected() {
        return instance != null;
    }

    /** Window types that can belong to the target app. TYPE_SYSTEM
     *  covers app overlay windows; the root package name still has
     *  to match, so status bar / SystemUI never match a user app. */
    private static boolean isMatchableType(int type) {
        return type == AccessibilityWindowInfo.TYPE_APPLICATION
                || type == AccessibilityWindowInfo.TYPE_SYSTEM;
    }

    private static String rootPackage(AccessibilityNodeInfo root) {
        if (root == null || root.getPackageName() == null) return "";
        return root.getPackageName().toString();
    }

    /**
     * Is any window of pkg still on screen?
     * Returns 1 = visible, 0 = not visible, -1 = unknown
     * (accessibility not connected — callers must not claim success).
     */
    static int packageWindowState(String pkg) {
        GuardAccessibilityService s = instance;
        if (s == null || pkg == null) return -1;
        try {
            for (AccessibilityWindowInfo w : s.getWindows()) {
                if (!isMatchableType(w.getType())) continue;
                AccessibilityNodeInfo root = w.getRoot();
                boolean match = pkg.equals(rootPackage(root));
                if (root != null) root.recycle();
                if (!match) continue;
                Rect b = new Rect();
                w.getBoundsInScreen(b);
                if (b.width() > 0 && b.height() > 0) return 1;
            }
            return 0;
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * Window form of pkg's largest window (v3.4.2, drives how a
     * remote close is done): -1 unknown (no accessibility),
     * 0 no window, 1 normal window (fullscreen or split-screen —
     * one dimension spans the screen), 2 floating / PiP / freeform
     * small window (inset in both dimensions, or PiP mode, or an
     * app overlay window). Normal windows get the gentle
     * HOME + kill-background close; only form 2 gets the
     * recents-card task close.
     */
    static int packageWindowKind(String pkg) {
        GuardAccessibilityService s = instance;
        if (s == null || pkg == null) return -1;
        try {
            int screenW = Math.max(1, s.getResources()
                    .getDisplayMetrics().widthPixels);
            int screenH = Math.max(1, s.getResources()
                    .getDisplayMetrics().heightPixels);
            long screen = (long) screenW * screenH;
            Rect best = null;
            int bestType = -1;
            boolean bestPip = false;
            long bestArea = 0;
            for (AccessibilityWindowInfo w : s.getWindows()) {
                if (!isMatchableType(w.getType())) continue;
                AccessibilityNodeInfo root = w.getRoot();
                boolean match = pkg.equals(rootPackage(root));
                if (root != null) root.recycle();
                if (!match) continue;
                Rect b = new Rect();
                w.getBoundsInScreen(b);
                long area = (long) Math.max(0, b.width())
                        * Math.max(0, b.height());
                if (area > bestArea) {
                    bestArea = area;
                    best = b;
                    bestType = w.getType();
                    try {
                        bestPip = w.isInPictureInPictureMode();
                    } catch (Exception ignored) { bestPip = false; }
                }
            }
            if (best == null || bestArea == 0) return 0;
            if (bestPip) return 2;
            int pct = (int) Math.min(100, bestArea * 100 / screen);
            // App-owned overlay (floating ball / mini player).
            if (bestType == AccessibilityWindowInfo.TYPE_SYSTEM
                    && pct < 55) return 2;
            boolean spansW = best.width() >= screenW * 0.92f;
            boolean spansH = best.height() >= screenH * 0.92f;
            // Fullscreen spans both; split-screen spans one.
            if (spansW || spansH) return 1;
            // Inset in both dimensions: freeform / small window.
            if (pct < 70) return 2;
            return 1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** Any window for pkg still on screen (any size/type)? */
    static boolean isPackageWindowVisible(String pkg) {
        return packageWindowState(pkg) == 1;
    }

    /** Largest pkg window as % of screen area; -1 unknown, 0 none. */
    static int packageWindowAreaPercent(String pkg) {
        GuardAccessibilityService s = instance;
        if (s == null || pkg == null) return -1;
        try {
            long screen = Math.max(1L, (long) s.getResources()
                    .getDisplayMetrics().widthPixels
                    * s.getResources().getDisplayMetrics().heightPixels);
            long best = 0;
            for (AccessibilityWindowInfo w : s.getWindows()) {
                if (!isMatchableType(w.getType())) continue;
                AccessibilityNodeInfo root = w.getRoot();
                boolean match = pkg.equals(rootPackage(root));
                if (root != null) root.recycle();
                if (!match) continue;
                Rect b = new Rect();
                w.getBoundsInScreen(b);
                best = Math.max(best,
                        (long) Math.max(0, b.width())
                                * Math.max(0, b.height()));
            }
            return (int) Math.min(100, best * 100 / screen);
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * Compact snapshot for logs/acks: matching windows in detail,
     * every other window as type:pkg@bounds. This is what tells us
     * next time whether 豆包 is PiP, MIUI freeform, or an overlay.
     */
    static String describeWindows(String pkg) {
        GuardAccessibilityService s = instance;
        if (s == null) return "无障碍未连接";
        StringBuilder sb = new StringBuilder();
        try {
            for (AccessibilityWindowInfo w : s.getWindows()) {
                AccessibilityNodeInfo root = w.getRoot();
                String rp = rootPackage(root);
                Rect b = new Rect();
                w.getBoundsInScreen(b);
                if (pkg != null && pkg.equals(rp)) {
                    CharSequence cls = root == null ? null
                            : root.getClassName();
                    sb.append("[目标 type=").append(w.getType())
                            .append(' ').append(b.left).append(',')
                            .append(b.top).append('-').append(b.right)
                            .append(',').append(b.bottom)
                            .append(w.isFocused() ? " foc" : "")
                            .append(w.isActive() ? " act" : "")
                            .append(" cls=").append(cls == null ? "?"
                                    : cls.toString())
                            .append("] ");
                } else {
                    sb.append('t').append(w.getType()).append(':')
                            .append(rp.length() == 0 ? "?" : rp)
                            .append('@').append(b.left).append(',')
                            .append(b.top).append('-').append(b.right)
                            .append(',').append(b.bottom).append(' ');
                }
                if (root != null) root.recycle();
                if (sb.length() > 600) { sb.append("…"); break; }
            }
        } catch (Exception e) {
            sb.append("describe-error:").append(e.getMessage());
        }
        return sb.length() == 0 ? "无窗口" : sb.toString().trim();
    }

    /** Bounds of every matching window (largest first not guaranteed). */
    private java.util.List<Rect> matchingBounds(String pkg) {
        java.util.List<Rect> out = new java.util.ArrayList<Rect>();
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (!isMatchableType(w.getType())) continue;
                AccessibilityNodeInfo root = w.getRoot();
                boolean match = pkg.equals(rootPackage(root));
                if (root != null) root.recycle();
                if (!match) continue;
                Rect b = new Rect();
                w.getBoundsInScreen(b);
                if (b.width() > 0 && b.height() > 0) out.add(b);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /**
     * Window gestures should target: the floating/PiP mini-window if
     * there is one (smallest window that is at least ~1.5% of the
     * screen, so a tiny overlay ball doesn't steal the gesture from
     * a fullscreen window behind it), otherwise the largest window.
     */
    private Rect targetBoundsFor(String pkg) {
        java.util.List<Rect> all = matchingBounds(pkg);
        if (all.isEmpty()) return null;
        long screen = Math.max(1L, (long) getResources()
                .getDisplayMetrics().widthPixels
                * getResources().getDisplayMetrics().heightPixels);
        Rect largest = null, smallestReal = null;
        long largestArea = -1, smallestArea = Long.MAX_VALUE;
        for (Rect b : all) {
            long area = (long) b.width() * b.height();
            if (area > largestArea) { largestArea = area; largest = b; }
            if (area * 1000 >= screen * 15 && area < smallestArea) {
                smallestArea = area;
                smallestReal = b;
            }
        }
        return smallestReal != null ? smallestReal : largest;
    }

    // ----- node-level dismiss / close-button search -----

    private static class CloseCandidate {
        int score;
        String desc = "";
        Rect bounds;
        AccessibilityNodeInfo node; // retained copy, recycle after use
    }

    /** Words that make 关闭 mean something else （关闭广告 etc.). */
    private static final String[] CLOSE_EXCLUDE = {
            "广告", "通知", "声音", "提醒", "弹窗", "提示", "自动",
            "定位", "蓝牙", "流量", "字幕", "弹幕", "wifi", "wi-fi"};

    /**
     * Score a node as a window-close control; 0 = not one.
     * aggressive (small floating window): "contains 关闭" is enough.
     * Fullscreen: only exact 关闭/close or a close-y view id, so we
     * don't click an in-app button that merely closes a banner.
     */
    private static int closeScore(AccessibilityNodeInfo node,
                                  boolean aggressive) {
        CharSequence descCs = node.getContentDescription();
        CharSequence textCs = node.getText();
        String d = descCs == null ? "" : descCs.toString().trim();
        String t = textCs == null ? "" : textCs.toString().trim();
        String id = node.getViewIdResourceName();
        String idLow = id == null ? "" : id.toLowerCase(Locale.US);
        String both = (d + " " + t).toLowerCase(Locale.US);
        for (String ex : CLOSE_EXCLUDE) {
            if (both.contains(ex)) return 0;
        }
        if (d.equals("关闭") || t.equals("关闭")
                || d.equalsIgnoreCase("close")
                || t.equalsIgnoreCase("close")
                || d.contains("关闭小窗") || d.contains("退出小窗")
                || d.contains("关闭窗口") || d.contains("关闭悬浮窗")) {
            return 100;
        }
        if (idLow.contains("close") || idLow.contains("dismiss")
                || idLow.contains("exit_pip") || idLow.contains("pip_close")) {
            return 80;
        }
        if (aggressive && (d.contains("关闭") || t.contains("关闭")
                || both.contains("dismiss"))) {
            return 50;
        }
        return 0;
    }

    private static void findCloseNode(AccessibilityNodeInfo node,
                                      int depth, boolean aggressive,
                                      Rect nearBounds, int[] budget,
                                      CloseCandidate best) {
        if (node == null || depth > 14 || budget[0]-- <= 0) return;
        try {
            int score = closeScore(node, aggressive);
            if (score > best.score) {
                Rect b = new Rect();
                node.getBoundsInScreen(b);
                boolean usable = b.width() > 0 && b.height() > 0
                        && (nearBounds == null
                                || Rect.intersects(b, nearBounds));
                if (usable) {
                    if (best.node != null) best.node.recycle();
                    best.score = score;
                    CharSequence d = node.getContentDescription();
                    CharSequence t = node.getText();
                    best.desc = d != null && d.length() > 0
                            ? d.toString()
                            : (t == null ? "" : t.toString());
                    best.bounds = b;
                    best.node = AccessibilityNodeInfo.obtain(node);
                    if (score >= 100 && nearBounds == null) return;
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) continue;
                findCloseNode(child, depth + 1, aggressive, nearBounds,
                        budget, best);
                child.recycle();
            }
        } catch (Exception ignored) {}
    }

    /** Click the candidate, a clickable parent, or tap its centre. */
    private String actOnCloseCandidate(CloseCandidate c, String where) {
        if (c == null || c.node == null) return null;
        try {
            AccessibilityNodeInfo n = AccessibilityNodeInfo.obtain(c.node);
            for (int up = 0; up < 4 && n != null; up++) {
                if (n.isClickable() && n.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK)) {
                    String r = where + "关闭按钮「" + c.desc + "」"
                            + (up > 0 ? "(父节点)" : "");
                    n.recycle();
                    return r;
                }
                AccessibilityNodeInfo parent = n.getParent();
                n.recycle();
                n = parent;
            }
            if (n != null) n.recycle();
            if (c.bounds != null && c.bounds.width() > 0) {
                // Node exists but won't take ACTION_CLICK (common for
                // OEM PiP/freeform decorations): tap its centre.
                if (tapAt(c.bounds.centerX(), c.bounds.centerY(), null)) {
                    return where + "点按关闭按钮「" + c.desc + "」@"
                            + c.bounds.centerX() + ","
                            + c.bounds.centerY();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static boolean listsDismiss(AccessibilityNodeInfo node) {
        try {
            for (AccessibilityNodeInfo.AccessibilityAction a
                    : node.getActionList()) {
                if (a.getId()
                        == AccessibilityNodeInfo.ACTION_DISMISS) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * Try node-level dismiss/close on pkg's window(s), including the
     * system-drawn decoration window around a PiP/freeform window.
     * Returns a detail string for the log/ack ("none", "no-window",
     * "no-a11y", or what was actually actuated). "Actuated" is not
     * proof of closing — the caller verifies visibility afterwards.
     */
    static String dismissPackageWindowDetail(String pkg) {
        GuardAccessibilityService s = instance;
        if (s == null || pkg == null) return "no-a11y";
        try {
            java.util.List<Rect> bounds = s.matchingBounds(pkg);
            if (bounds.isEmpty()) return "no-window";
            int areaPct = packageWindowAreaPercent(pkg);
            boolean small = areaPct >= 0 && areaPct < 60;
            // 1) Root ACTION_DISMISS, only if actually offered.
            for (AccessibilityWindowInfo w : s.getWindows()) {
                if (!isMatchableType(w.getType())) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                boolean match = pkg.equals(rootPackage(root));
                boolean acted = match && listsDismiss(root)
                        && root.performAction(
                                AccessibilityNodeInfo.ACTION_DISMISS);
                root.recycle();
                if (acted) return "窗口ACTION_DISMISS";
            }
            // 2) Close node inside the app's own tree.
            CloseCandidate best = new CloseCandidate();
            for (AccessibilityWindowInfo w : s.getWindows()) {
                if (!isMatchableType(w.getType())) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                if (pkg.equals(rootPackage(root))) {
                    findCloseNode(root, 0, small, null,
                            new int[]{1200}, best);
                }
                root.recycle();
            }
            String r = s.actOnCloseCandidate(best, "");
            if (best.node != null) best.node.recycle();
            if (r != null) return r;
            // 3) Close node in a system/launcher decoration window
            //    overlapping (or just above) the app window: this is
            //    where MIUI freeform / AOSP PiP put the X.
            Rect target = s.targetBoundsFor(pkg);
            if (target == null) return "no-window";
            Rect near = new Rect(target);
            int pad = s.dp(64);
            near.inset(-pad, -pad);
            CloseCandidate sys = new CloseCandidate();
            for (AccessibilityWindowInfo w : s.getWindows()) {
                if (w.getType()
                        == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    continue;
                }
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                String rp = rootPackage(root);
                if (!pkg.equals(rp) && !rp.equals(s.getPackageName())) {
                    findCloseNode(root, 0, true, near,
                            new int[]{1200}, sys);
                }
                root.recycle();
            }
            r = s.actOnCloseCandidate(sys, "系统小窗条");
            if (sys.node != null) sys.node.recycle();
            if (r != null) return r;
            // 4) Any node offering ACTION_DISMISS in a small window
            //    (popup-style floating windows).
            if (small) {
                for (AccessibilityWindowInfo w : s.getWindows()) {
                    if (!isMatchableType(w.getType())) continue;
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root == null) continue;
                    boolean acted = pkg.equals(rootPackage(root))
                            && dismissAnyNode(root, 0, new int[]{600});
                    root.recycle();
                    if (acted) return "节点ACTION_DISMISS";
                }
            }
            return "none";
        } catch (Exception e) {
            return "error:" + e.getMessage();
        }
    }

    private static boolean dismissAnyNode(AccessibilityNodeInfo node,
                                          int depth, int[] budget) {
        if (node == null || depth > 12 || budget[0]-- <= 0) return false;
        try {
            if (listsDismiss(node) && node.performAction(
                    AccessibilityNodeInfo.ACTION_DISMISS)) {
                return true;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) continue;
                boolean r = dismissAnyNode(child, depth + 1, budget);
                child.recycle();
                if (r) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Try node-level dismiss/close on pkg's window(s). */
    static boolean dismissPackageWindow(String pkg) {
        String d = dismissPackageWindowDetail(pkg);
        return !"none".equals(d) && !"no-window".equals(d)
                && !"no-a11y".equals(d) && !d.startsWith("error:");
    }

    // ----- gestures (completion-aware, coordinates in-display) -----

    private boolean gesture(Path path, long durationMs,
                            final Runnable onDone) {
        try {
            GestureDescription.Builder b =
                    new GestureDescription.Builder();
            b.addStroke(new GestureDescription.StrokeDescription(
                    path, 0, durationMs));
            boolean ok = dispatchGesture(b.build(),
                    new GestureResultCallback() {
                        @Override public void onCompleted(
                                GestureDescription g) {
                            if (onDone != null) onDone.run();
                        }
                        @Override public void onCancelled(
                                GestureDescription g) {
                            if (onDone != null) onDone.run();
                        }
                    }, null);
            if (!ok && onDone != null) onDone.run();
            return ok;
        } catch (Exception e) {
            if (onDone != null) onDone.run();
            return false;
        }
    }

    private boolean gesture(Path path, long durationMs) {
        return gesture(path, durationMs, null);
    }

    private boolean tapAt(float x, float y, Runnable onDone) {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        Path p = new Path();
        p.moveTo(clamp(x, 1, screenW - 2), clamp(y, 1, screenH - 2));
        return gesture(p, 60, onDone);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * Tap the window to reveal PiP/freeform controls (incl. the
     * close button). topBar=false taps the centre (AOSP PiP);
     * topBar=true taps the title/handle bar near the top edge
     * (MIUI freeform, where a centre tap just interacts with the
     * app content or expands it).
     */
    static boolean tapPackageWindow(String pkg, boolean topBar,
                                    Runnable onDone) {
        GuardAccessibilityService s = instance;
        if (s == null || pkg == null) return false;
        Rect b = s.targetBoundsFor(pkg);
        if (b == null || b.width() <= 0) return false;
        float y = topBar
                ? b.top + Math.min(s.dp(20), b.height() / 4f)
                : b.centerY();
        return s.tapAt(b.centerX(), y, onDone);
    }

    static boolean tapPackageWindow(String pkg) {
        return tapPackageWindow(pkg, false, null);
    }

    /**
     * Tap the top-right corner inside the window, where MIUI
     * freeform / PiP controls put the close X once revealed. Last
     * resort before Recents: if the controls are not there this may
     * tap an app button instead, which is acceptable only because
     * we are closing the app anyway.
     */
    static boolean tapPackageWindowCorner(String pkg, Runnable onDone) {
        GuardAccessibilityService s = instance;
        if (s == null || pkg == null) return false;
        Rect b = s.targetBoundsFor(pkg);
        if (b == null || b.width() <= 0) return false;
        float inset = Math.min(s.dp(22), b.width() / 5f);
        float yInset = Math.min(s.dp(22), b.height() / 5f);
        return s.tapAt(b.right - inset, b.top + yInset, onDone);
    }

    /**
     * Fling the window toward an edge to dismiss it. Fast stroke
     * (130-170ms) ending just inside the display edge: PiP dismisses
     * on a fling to the bottom target, MIUI freeform/overlay balls
     * dismiss when flung to a side edge, and a slow drag to an
     * out-of-display point (v3.3.5) did neither. topBarStart starts
     * the drag on the title/handle bar instead of the content.
     */
    static boolean swipePackageWindowOff(String pkg, int direction,
                                         boolean topBarStart,
                                         Runnable onDone) {
        GuardAccessibilityService s = instance;
        if (s == null || pkg == null) return false;
        Rect b = s.targetBoundsFor(pkg);
        if (b == null || b.width() <= 0) return false;
        int screenW = s.getResources().getDisplayMetrics().widthPixels;
        int screenH = s.getResources().getDisplayMetrics().heightPixels;
        float startX = b.centerX();
        float startY = topBarStart
                ? b.top + Math.min(s.dp(16), b.height() / 4f)
                : b.centerY();
        boolean leftHalf = b.centerX() < screenW / 2;
        float endX = startX, endY = startY;
        switch (direction) {
            case FLING_BOTTOM:
                endX = screenW / 2f;
                endY = screenH - 3;
                break;
            case FLING_TOP:
                endY = 3;
                break;
            case FLING_FAR_SIDE:
                endX = leftHalf ? screenW - 3 : 3;
                break;
            case FLING_NEAREST_SIDE:
            default:
                endX = leftHalf ? 3 : screenW - 3;
                break;
        }
        Path p = new Path();
        p.moveTo(clamp(startX, 1, screenW - 2),
                clamp(startY, 1, screenH - 2));
        // Mid-point biased toward the start so the stroke
        // accelerates (fling) instead of dragging at constant speed.
        p.lineTo(startX + (endX - startX) * 0.35f,
                startY + (endY - startY) * 0.35f);
        p.lineTo(clamp(endX, 1, screenW - 2),
                clamp(endY, 1, screenH - 2));
        return s.gesture(p, 150, onDone);
    }

    static boolean swipePackageWindowOff(String pkg) {
        return swipePackageWindowOff(pkg, FLING_NEAREST_SIDE, false,
                null);
    }

    // ----- Recents card swipe-away -----

    private static boolean isRecentsHost(String pkg) {
        return "com.android.systemui".equals(pkg)
                || "com.miui.home".equals(pkg)
                || pkg.contains("launcher")
                || pkg.endsWith(".home")
                || pkg.contains("quickstep");
    }

    private static class CardCandidate {
        Rect card;
        String seen = "";
    }

    /**
     * Find the Recents card for label in the launcher/SystemUI tree.
     * The card node (or its title) carries the app label as text or
     * content description; climb to the largest ancestor that is
     * still card-sized. Also collects a few visible labels so a
     * "card not found" log shows what Recents actually contained.
     */
    private void findRecentsCard(AccessibilityNodeInfo node, int depth,
                                 String label, int screenW, int screenH,
                                 int[] budget, CardCandidate out,
                                 java.util.Set<String> seen) {
        if (node == null || depth > 14 || budget[0]-- <= 0) return;
        try {
            CharSequence descCs = node.getContentDescription();
            CharSequence textCs = node.getText();
            String d = descCs == null ? "" : descCs.toString().trim();
            String t = textCs == null ? "" : textCs.toString().trim();
            if (seen.size() < 8) {
                if (d.length() > 0 && d.length() <= 24) seen.add(d);
                if (t.length() > 0 && t.length() <= 24) seen.add(t);
            }
            boolean match = label.equals(d) || label.equals(t)
                    || d.startsWith(label + " ")
                    || d.startsWith(label + ",")
                    || d.startsWith(label + "，");
            if (match) {
                Rect b = new Rect();
                node.getBoundsInScreen(b);
                // Climb to the card: keep growing through ancestors
                // (title -> header -> card) until the parent would
                // be the full-screen Recents container.
                AccessibilityNodeInfo cur =
                        AccessibilityNodeInfo.obtain(node);
                for (int up = 0; up < 8; up++) {
                    AccessibilityNodeInfo parent = cur.getParent();
                    if (parent == null) break;
                    Rect pb = new Rect();
                    parent.getBoundsInScreen(pb);
                    cur.recycle();
                    cur = parent;
                    if (pb.width() > screenW * 0.98
                            || pb.height() > screenH * 0.92
                            || (long) pb.width() * pb.height()
                                    <= (long) b.width() * b.height()) {
                        break;
                    }
                    b = pb;
                }
                cur.recycle();
                if (b.width() > dp(80) && b.height() > dp(80)
                        && (out.card == null
                                || (long) b.width() * b.height()
                                        > (long) out.card.width()
                                                * out.card.height())) {
                    out.card = b;
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) continue;
                findRecentsCard(child, depth + 1, label, screenW,
                        screenH, budget, out, seen);
                child.recycle();
            }
        } catch (Exception ignored) {}
    }

    /**
     * In Recents: click the card's close X if present, else swipe
     * the card away (up = MIUI/HyperOS horizontal cards; sideways =
     * AOSP vertical list). Returns a detail string; the gesture is
     * async, onDone fires when it completes/cancels. Caller must
     * leave Recents (HOME) before verifying — while Recents is open
     * the app window is absent whether or not the card was removed.
     */
    static String swipeRecentsCardOff(String label, boolean sideways,
                                      Runnable onDone) {
        GuardAccessibilityService s = instance;
        if (s == null) return "no-a11y";
        if (label == null || label.length() == 0) return "no-label";
        try {
            int screenW =
                    s.getResources().getDisplayMetrics().widthPixels;
            int screenH =
                    s.getResources().getDisplayMetrics().heightPixels;
            CardCandidate cand = new CardCandidate();
            java.util.Set<String> seen =
                    new java.util.LinkedHashSet<String>();
            for (AccessibilityWindowInfo w : s.getWindows()) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                if (isRecentsHost(rootPackage(root))) {
                    s.findRecentsCard(root, 0, label, screenW, screenH,
                            new int[]{2000}, cand, seen);
                }
                root.recycle();
            }
            if (cand.card == null) {
                return "card-not-found seen=" + seen;
            }
            Rect card = cand.card;
            // Card close X (exact 关闭 inside the card) first.
            CloseCandidate close = new CloseCandidate();
            Rect near = new Rect(card);
            near.inset(-s.dp(24), -s.dp(24));
            for (AccessibilityWindowInfo w : s.getWindows()) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                if (isRecentsHost(rootPackage(root))) {
                    findCloseNode(root, 0, false, near,
                            new int[]{2000}, close);
                }
                root.recycle();
            }
            if (close.score >= 100) {
                String r = s.actOnCloseCandidate(close, "多任务卡片");
                if (close.node != null) close.node.recycle();
                if (r != null) {
                    if (onDone != null) onDone.run();
                    return r + " card=" + card;
                }
            } else if (close.node != null) {
                close.node.recycle();
            }
            Path p = new Path();
            float startX = card.centerX();
            float startY = card.centerY();
            float endX, endY;
            if (sideways) {
                endX = startX < screenW / 2 ? 3 : screenW - 3;
                endY = startY;
            } else {
                // Start low on the card, fling up past its top.
                startY = card.top + card.height() * 0.7f;
                endX = startX;
                endY = Math.max(3, card.top - card.height() / 2f);
            }
            p.moveTo(clamp(startX, 1, screenW - 2),
                    clamp(startY, 1, screenH - 2));
            p.lineTo(startX + (endX - startX) * 0.35f,
                    startY + (endY - startY) * 0.35f);
            p.lineTo(clamp(endX, 1, screenW - 2),
                    clamp(endY, 1, screenH - 2));
            boolean ok = s.gesture(p, 170, onDone);
            return (sideways ? "横划多任务卡片" : "上划多任务卡片")
                    + " card=" + card + (ok ? "" : " gesture-rejected");
        } catch (Exception e) {
            return "error:" + e.getMessage();
        }
    }

    static boolean goHome() {
        GuardAccessibilityService s = instance;
        if (s == null) return false;
        try {
            return s.performGlobalAction(GLOBAL_ACTION_HOME);
        } catch (Exception e) {
            return false;
        }
    }

    /** Remote screen-off fallback (v1.4.4): GLOBAL_ACTION_LOCK_SCREEN
     *  exists from API 28; minSdk is 26, so older systems report
     *  false and the caller relies on device-admin lockNow(). The
     *  return value only means the action was dispatched — the
     *  caller verifies the screen really went dark. */
    static boolean lockScreen() {
        if (Build.VERSION.SDK_INT < 28) return false;
        GuardAccessibilityService s = instance;
        if (s == null) return false;
        try {
            return s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        } catch (Exception e) {
            return false;
        }
    }

    /** 系统双击锁屏 (v1.4.6): go HOME, wait until the desktop is
     *  really foreground and stable, then double-tap a BLANK area
     *  of it — Guo: 双击桌面空白处锁屏，点到图标就锁不了（还会把
     *  应用打开）。The blank point is chosen from the launcher's
     *  own accessibility tree plus every floating/PiP window,
     *  scored by clearance from icon/widget bounds. If the
     *  desktop never settles or no point is safely clear, nothing
     *  is tapped (onDone(false)) — a stray tap on an icon is
     *  worse than not locking. Needs the tablet's own
     *  双击空白处锁屏 setting enabled; without it the double tap
     *  does nothing and the caller's verify step reports failure. */
    interface LockGestureCallback { void done(boolean dispatched); }

    static void doubleTapDesktopBlank(final LockGestureCallback cb) {
        final GuardAccessibilityService s = instance;
        if (s == null) { if (cb != null) cb.done(false); return; }
        s.performGlobalAction(GLOBAL_ACTION_HOME);
        final Handler h = new Handler(Looper.getMainLooper());
        final long deadline = System.currentTimeMillis() + 2800;
        final int[] stableSamples = {0};
        final Runnable[] step = new Runnable[1];
        step[0] = new Runnable() {
            @Override public void run() {
                if (!s.desktopForeground()) {
                    stableSamples[0] = 0;
                    if (System.currentTimeMillis() < deadline) {
                        h.postDelayed(step[0], 300);
                    } else if (cb != null) {
                        cb.done(false);
                    }
                    return;
                }
                // Two stable desktop samples 300ms apart: rotation /
                // home animation / folder closing must be over.
                if (++stableSamples[0] < 2) {
                    h.postDelayed(step[0], 300);
                    return;
                }
                float[] pt = s.findDesktopBlankPoint();
                if (pt == null) {
                    if (cb != null) cb.done(false);
                    return;
                }
                Path p1 = new Path();
                p1.moveTo(pt[0], pt[1]);
                Path p2 = new Path();
                p2.moveTo(pt[0], pt[1]);
                try {
                    GestureDescription.Builder b =
                            new GestureDescription.Builder();
                    b.addStroke(new GestureDescription.StrokeDescription(
                            p1, 0, 60));
                    b.addStroke(new GestureDescription.StrokeDescription(
                            p2, 220, 60));
                    boolean ok = s.dispatchGesture(b.build(),
                            new GestureResultCallback() {
                                @Override public void onCompleted(
                                        GestureDescription g) {
                                    if (cb != null) cb.done(true);
                                }
                                @Override public void onCancelled(
                                        GestureDescription g) {
                                    if (cb != null) cb.done(false);
                                }
                            }, null);
                    if (!ok && cb != null) cb.done(false);
                } catch (Exception e) {
                    if (cb != null) cb.done(false);
                }
            }
        };
        h.postDelayed(step[0], 700);
    }

    private boolean desktopForeground() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            CharSequence pkg = root.getPackageName();
            root.recycle();
            if (pkg == null) return false;
            String p = pkg.toString();
            return p.equals(homePackageName())
                    || p.contains("launcher")
                    || p.endsWith(".home");
        } catch (Exception e) {
            return false;
        }
    }

    private String cachedHomePkg = "";

    private String homePackageName() {
        if (cachedHomePkg.length() > 0) return cachedHomePkg;
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo ri = getPackageManager()
                    .resolveActivity(home,
                            android.content.pm.PackageManager
                                    .MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) {
                cachedHomePkg = ri.activityInfo.packageName;
                return cachedHomePkg;
            }
        } catch (Exception ignored) {}
        return "com.miui.home";
    }

    /** Coarse-grid search for a desktop point far from every
     *  icon/widget/floating window. Null when nothing is safely
     *  blank or the tree looks incomplete — never tap an icon. */
    private float[] findDesktopBlankPoint() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return null;
            int w = getResources().getDisplayMetrics().widthPixels;
            int h = getResources().getDisplayMetrics().heightPixels;
            float density = getResources()
                    .getDisplayMetrics().density;
            java.util.List<Rect> blocks =
                    new java.util.ArrayList<Rect>();
            int[] budget = {900};
            collectNodeBounds(root, blocks, 0, budget, w, h);
            root.recycle();
            if (budget[0] <= 0) return null; // tree truncated: unsafe
            // Floating / PiP / small windows over the desktop are
            // not in the launcher tree; avoid their bounds too.
            try {
                for (AccessibilityWindowInfo win : getWindows()) {
                    if (win.getType()
                            == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        AccessibilityNodeInfo r = win.getRoot();
                        String wp = r != null
                                && r.getPackageName() != null
                                ? r.getPackageName().toString() : "";
                        if (r != null) r.recycle();
                        if (wp.equals(homePackageName())
                                || wp.contains("launcher")) continue;
                    }
                    Rect wb = new Rect();
                    win.getBoundsInScreen(wb);
                    if (wb.width() > 0 && wb.height() > 0
                            && wb.width() < w) {
                        blocks.add(wb);
                    }
                }
            } catch (Exception ignored) {}
            if (blocks.size() < 3) return null; // tree looks incomplete
            // Expand every block: icon touch area extends past the
            // drawn bounds (label + cell padding).
            int pad = (int) (8 * density);
            for (Rect r : blocks) r.inset(-pad, -pad);
            float bestScore = -1;
            float[] best = null;
            for (float fx = 0.10f; fx <= 0.901f; fx += 0.05f) {
                for (float fy = 0.12f; fy <= 0.841f; fy += 0.04f) {
                    float x = fx * w, y = fy * h;
                    float minDist = Float.MAX_VALUE;
                    for (Rect r : blocks) {
                        float dx = x < r.left ? r.left - x
                                : x > r.right ? x - r.right : 0;
                        float dy = y < r.top ? r.top - y
                                : y > r.bottom ? y - r.bottom : 0;
                        float d = (float) Math.sqrt(dx * dx + dy * dy);
                        if (d < minDist) minDist = d;
                    }
                    if (minDist > bestScore) {
                        bestScore = minDist;
                        best = new float[]{x, y};
                    }
                }
            }
            float need = 28f * density;
            return bestScore >= need ? best : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static void collectNodeBounds(AccessibilityNodeInfo node,
            java.util.List<Rect> out, int depth, int[] budget,
            int screenW, int screenH) {
        if (node == null || depth > 14 || budget[0]-- <= 0) return;
        try {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            int w = r.width(), h = r.height();
            boolean hasText = (node.getText() != null
                    && node.getText().length() > 0)
                    || (node.getContentDescription() != null
                            && node.getContentDescription().length() > 0);
            // Icons/widgets: any clickable node that is not a
            // near-full-screen container, plus text leaves (icon
            // labels sit in the touch cell). Containers covering
            // most of the screen are the desktop itself.
            if (w > 0 && h > 0
                    && (long) w * h < (long) screenW * screenH * 2 / 5
                    && (node.isClickable() || node.isLongClickable()
                            || (hasText && node.getChildCount() == 0))) {
                out.add(r);
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) continue;
                collectNodeBounds(child, out, depth + 1, budget,
                        screenW, screenH);
                child.recycle();
            }
        } catch (Exception ignored) {}
    }

    static boolean goBack() {
        GuardAccessibilityService s = instance;
        if (s == null) return false;
        try {
            return s.performGlobalAction(GLOBAL_ACTION_BACK);
        } catch (Exception e) {
            return false;
        }
    }

    static boolean openRecents() {
        GuardAccessibilityService s = instance;
        if (s == null) return false;
        try {
            return s.performGlobalAction(GLOBAL_ACTION_RECENTS);
        } catch (Exception e) {
            return false;
        }
    }
}
