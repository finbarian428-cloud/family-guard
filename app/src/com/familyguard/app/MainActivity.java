package com.familyguard.app;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ContentValues;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Environment;
import android.os.Process;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * UI layer, v2.0 professional redesign following Material Design 3:
 * top app bar (title + role subtitle + overflow menu), bottom
 * navigation bar with 3-4 icon+label destinations and an active
 * indicator pill, grouped settings list, in-app help and about pages.
 * Design tokens: color roles (primary/on-primary/surface/background/
 * error), 8dp spacing grid, M3-ish type scale, 48dp+ touch targets.
 * All monitoring logic lives in GuardService; this is presentation.
 */
public class MainActivity extends Activity {
    // ---- color roles ----
    private static int C_BG = Color.rgb(245, 247, 250);        // background
    private static int C_CARD = Color.WHITE;                   // surface
    private static int C_SURFACE = Color.WHITE;                // outline-button surface (theme-aware)
    private static int C_PRIMARY = Color.rgb(37, 99, 235);     // primary
    private static int C_PRIMARY_DARK = Color.rgb(29, 78, 216);
    private static int C_PRIMARY_SOFT = Color.rgb(239, 246, 255); // primary-container
    private static int C_TEXT = Color.rgb(15, 23, 42);         // on-surface
    private static int C_TEXT2 = Color.rgb(100, 116, 139);     // on-surface-variant
    private static int C_BORDER = Color.rgb(226, 232, 240);    // outline-variant
    private static int C_INPUT_BG = Color.rgb(248, 250, 252);
    private static int C_GREEN = Color.rgb(22, 163, 74);
    private static int C_GREEN_SOFT = Color.rgb(220, 252, 231);
    private static int C_AMBER = Color.rgb(217, 119, 6);
    private static int C_AMBER_SOFT = Color.rgb(254, 243, 199);
    private static int C_RED = Color.rgb(211, 47, 47);         // #D32F2F 正红（关闭）
    private static int C_BLACK_BTN = Color.rgb(17, 24, 39);   // #111827 近黑（拉黑）
    private static int C_RED_SOFT = Color.rgb(254, 226, 226);
    private static int C_ORANGE = Color.rgb(234, 88, 12);
    private static int C_TAB_BG = Color.rgb(232, 237, 243);
    private static int C_TAB_TEXT = Color.rgb(100, 116, 139);
    private static int C_PRIMARY_BTN = Color.rgb(37, 99, 235); // filled-button bg (white text both modes)
    private static int C_GREEN_TX = Color.rgb(22, 163, 74);
    private static int C_AMBER_TX = Color.rgb(180, 83, 9);
    private static int C_RED_TX = Color.rgb(185, 28, 28);
    private static boolean nightMode;

    // ---- navigation pages ----
    private static final String PAGE_MONITOR = "monitor";
    private static final String PAGE_SHOT = "shot";
    private static final String PAGE_BLACKLIST = "blacklist";
    private static final String PAGE_LOG = "log";
    private static final String PAGE_STATUS = "status";
    private static final String PAGE_PERMS = "perms";
    private static final String PAGE_SETTINGS = "settings";
    private static final String PAGE_HELP = "help";
    private static final String PAGE_ABOUT = "about";
    private static final String PAGE_SECURITY = "security";
    private static final String PAGE_RULES = "rules";
    private static final String PAGE_BRIEF = "brief";
    private static final String PAGE_AUDIT = "audit";   // 操作日志 (own page, v3.0.1)
    private static final String PAGE_BACKUP = "backup"; // 配置备份 (own page, v3.0.1)
    private static final String PAGE_CHANGELOG = "changelog"; // 更新日志 (v3.2.2)

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, View> pages = new HashMap<String, View>();
    private final List<LinearLayout> navItems = new ArrayList<LinearLayout>();
    private final List<String> navPageIds = new ArrayList<String>();
    private FrameLayout pageContainer;
    private LinearLayout bottomNav;
    private TextView appBarTitle, appBarSubtitle;
    private Button appBarBack;
    private String currentPage = PAGE_MONITOR;
    private String subPage = null; // page pushed over a main page
    private String subPageTitle = "";
    private String subPageParent = null; // main page to return to
    /** Back stack of pushed pages: {pageId, title, parentPage}. */
    private final java.util.List<String[]> navStack =
            new ArrayList<String[]>();

    private TextView tvConn, tvApp, tvPkg, tvLog, tvControlledStatus;
    // v3.4.5: monitored-end home pomodoro card
    private TextView tvPomoLocalStatus;
    private Button[] pomoLocalButtons;
    private ImageView ivAppIcon;
    private String ivAppIconPkg = "";
    private TextView tvStats, tvVisibleTitle;
    private TextView chipDevice, chipDur, chipScreen, chipBattery;
    private Button[] commSegButtons;
    private Button wlQuickButton;
    // v3.4.3 home switch rows （黑名单 / 白名单模式+白名单）
    private TextView blHomeSub, studyHomeSub;
    private Switch blHomeSwitch, studyHomeSwitch;
    private boolean homeSwitchSuppress;
    private Button appCloseButton, appBlacklistButton;
    private TextView tvAppActionNote;
    // v1.4.4: 远程息屏 button + status line on the 管控 page, kept
    // so the label flips to 设备已息屏 when the ack/state arrives
    // without rebuilding the page under the user.
    private Button screenOffButton;
    private TextView tvScreenOffStatus;
    private Button[] screenOffModeButtons;
    // v1.4.6 double-tap confirm: first tap arms, second executes;
    // arm expires after 4s so a stale confirm cannot fire later.
    private long screenOffArmedAt;
    private String screenOffArmedDevice = "";
    private long screenOffPendingUntil;
    private TextView tvScreenOffCaption;
    private Button screenshotButton, shotPageButton, saveShotButton, deleteShotButton;
    private Button messageButton;
    private Button liveButton;
    // Live viewer dialog state (null when not watching).
    private Dialog liveDialog;
    private ZoomImageView liveZoom;
    private SurfaceView liveSurface;
    private String liveViewerMode = LiveStream.MODE_SILENT;
    private TextView liveTitle, liveMeta;
    private LinearLayout liveTopBar;
    private Button liveFullButton;
    private boolean liveFullscreen;
    private boolean liveBarsVisible = true;
    private boolean livePrevPortrait = true;
    private boolean liveRestoreOrientationPending;
    private boolean pendingHomeRebuild;
    private long liveShownSeq;
    private long liveFpsBaseCount;
    private long liveFpsBaseAt;
    /** Terminal viewer message shown; ticker must not overwrite it. */
    private boolean liveViewerEnded;
    private Switch studyQuickSwitch;
    private TextView studyQuickText;
    private boolean studyQuickSuppress;
    private TextView tvMessageStatus;
    private TextView tvShotStatus, tvShotMeta, tvShotDevice;
    /** Completion already auto-opened (static: survives rotation). */
    private static long autoOpenedShotAt = 0;
    private ImageView ivShot;
    private String shownShotKey = "";
    private BroadcastReceiver receiver;
    private Button[] permButtons;
    private Button maintButton;
    private LinearLayout visibleList;
    private LinearLayout deviceSelector;
    private ScrollView logScroll;
    private String lastLogText = null;
    private boolean animateNextTab;
    private String lastVisibleJson = "";
    private String lastSelectorKey = "";
    private boolean setupRoleControlled;

    // ---- 黑名单 page state (v2.4) ----
    private LinearLayout blDeviceChips, blList;
    private Switch blSwitch;
    private TextView blCount, blStatus, blSwitchSub, blLockStatus;
    private EditText blSearch;
    private Button blRefreshButton;
    private String blLoadedDeviceId = "";
    private long blLoadedCacheTs;
    private JSONArray blApps = new JSONArray();
    private final Set<String> blSelected = new HashSet<String>();
    private boolean blEnabled = true;
    private boolean blDirty;          // local edits not yet acked
    private boolean blSuppressSwitch; // programmatic switch updates
    private String blQuery = "";
    private String blListSignature = "";
    private long blRequestSentAt;     // app-list request in flight
    /** 操作密码 unlock session (control end, v2.4): 5 minutes.
     *  v2.5.1: entering 黑名单 always asks fresh; leaving that page
     *  or backgrounding the app clears the session immediately. */
    private static long opPinUnlockedUntil;
    /** Main-password fallback session when 操作密码 is not enabled
     *  but a protected category is on (v2.5.1): same 5-min rules. */
    private static long mainPwUnlockedUntil;
    private long seenRemoteOpPinVersion;
    private long lastRulesRefreshAt;
    private boolean extDialogShowing;
    private long seenRemoteCommVersion;
    private String lastNonBlacklistPage = PAGE_MONITOR;
    private boolean opPinDialogShowing;
    private boolean restoringSubPage;
    private long blSyncSentAt;        // blacklist sync in flight
    private final Runnable blSyncRunnable = new Runnable() {
        @Override public void run() { syncBlacklistNow(); }
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshVisiblePage();
            handler.postDelayed(this, 1000);
        }
    };

    /** Live updates only touch the visible page (efficiency + no jank). */
    private void refreshVisiblePage() {
        updateLiveViewer();
        // 操作密码 changed on another family device and synced here:
        // drop any live unlock session and refresh so the
        // 已开启（全家同步）/未开启 state is never stale.
        long remoteVer = GuardService.opPinRemoteSyncVersion;
        if (remoteVer != 0 && remoteVer != seenRemoteOpPinVersion) {
            seenRemoteOpPinVersion = remoteVer;
            opPinUnlockedUntil = 0;
            if (Config.isConfigured(this) && subPage == null) {
                showHome();
                return;
            }
        }
        long remoteCommVer = GuardService.commRemoteSyncVersion;
        if (remoteCommVer != 0
                && remoteCommVer != seenRemoteCommVersion) {
            seenRemoteCommVersion = remoteCommVer;
            if (Config.isConfigured(this) && subPage == null) {
                showHome();
                return;
            }
        }
        if (!Config.isConfigured(this)) return;
        if (subPage != null) {
            // Pushed pages that show live data still refresh;
            // everything else stays put (no rebuild under the user).
            if (PAGE_LOG.equals(subPage)) updateLogView();
            else if (PAGE_PERMS.equals(subPage)) updateControlledStatus();
            // v3.4.2: 黑名单管理 is a pushed sub-page; without this
            // the 1s ticker never refreshed it, so an app added
            // from the monitor page (or a fresh app-list reply)
            // never appeared in the list while it was open.
            else if (PAGE_BLACKLIST.equals(subPage)) {
                updateBlacklistPage();
            }
            return;
        }
        paintNav(); // keep the 🔒 blacklist tab state current
        maybeShowExtensionDialog();
        if (Config.isControl(this)) {
            GuardService.checkScreenshotTimeout(this);
            if (PAGE_MONITOR.equals(currentPage) || PAGE_SHOT.equals(currentPage)) {
                updateDashboard();
            } else if (PAGE_BLACKLIST.equals(currentPage)) {
                updateBlacklistPage();
            } else if (PAGE_RULES.equals(currentPage)) {
                paintScreenOffButton();
            } else if (PAGE_LOG.equals(currentPage)) {
                updateLogView();
            }
        } else if (PAGE_STATUS.equals(currentPage) || PAGE_PERMS.equals(currentPage)) {
            updateControlledStatus();
        }
    }

    // ---------- lifecycle ----------

    /** 深色模式跟随系统 (v3.0): swap design tokens before building UI. */
    private void initThemeColors() {
        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        nightMode = night;
        // Set every token in both branches: these are static and
        // survive activity recreation, so toggling dark->light in
        // system settings must not leave dark tokens behind (v3.2.4).
        if (night) {
            C_BG = Color.rgb(15, 23, 42);
            C_CARD = Color.rgb(30, 41, 59);
            C_SURFACE = Color.rgb(51, 65, 85);
            C_PRIMARY = Color.rgb(96, 165, 250);
            C_PRIMARY_DARK = Color.rgb(147, 197, 253);
            C_PRIMARY_SOFT = Color.rgb(30, 58, 95);
            C_TEXT = Color.rgb(241, 245, 249);
            C_TEXT2 = Color.rgb(148, 163, 184);
            C_BORDER = Color.rgb(51, 65, 85);
            C_INPUT_BG = Color.rgb(15, 23, 42);
            C_GREEN_SOFT = Color.rgb(20, 60, 40);
            C_AMBER_SOFT = Color.rgb(80, 55, 10);
            C_RED_SOFT = Color.rgb(80, 25, 25);
            C_TAB_BG = Color.rgb(30, 41, 59);
            C_TAB_TEXT = Color.rgb(148, 163, 184);
            C_PRIMARY_BTN = Color.rgb(37, 99, 235);
            C_GREEN_TX = Color.rgb(74, 222, 128);
            C_AMBER_TX = Color.rgb(251, 191, 36);
            C_RED_TX = Color.rgb(248, 113, 113);
        } else {
            C_BG = Color.rgb(245, 247, 250);
            C_CARD = Color.WHITE;
            C_SURFACE = Color.WHITE;
            C_PRIMARY = Color.rgb(37, 99, 235);
            C_PRIMARY_DARK = Color.rgb(29, 78, 216);
            C_PRIMARY_SOFT = Color.rgb(239, 246, 255);
            C_TEXT = Color.rgb(15, 23, 42);
            C_TEXT2 = Color.rgb(100, 116, 139);
            C_BORDER = Color.rgb(226, 232, 240);
            C_INPUT_BG = Color.rgb(248, 250, 252);
            C_GREEN_SOFT = Color.rgb(220, 252, 231);
            C_AMBER_SOFT = Color.rgb(254, 243, 199);
            C_RED_SOFT = Color.rgb(254, 226, 226);
            C_TAB_BG = Color.rgb(232, 237, 243);
            C_TAB_TEXT = Color.rgb(100, 116, 139);
            C_PRIMARY_BTN = Color.rgb(37, 99, 235);
            C_GREEN_TX = Color.rgb(22, 163, 74);
            C_AMBER_TX = Color.rgb(180, 83, 9);
            C_RED_TX = Color.rgb(185, 28, 28);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initThemeColors();
        try {
            getWindow().setStatusBarColor(C_CARD);
            getWindow().setNavigationBarColor(C_CARD);
            boolean night = (getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            getWindow().getDecorView().setSystemUiVisibility(
                    night ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        } catch (Exception ignored) {}
        // Patrol screenshots are view-once: drop expired ones on start
        // (service also cleans periodically while running).
        GuardService.cleanupExpiredScreenshots(this);
        applyRecentsVisibility();
        if (Config.isConfigured(this)) {
            if (Config.serviceEnabled(this)) {
                try { GuardService.start(this); } catch (Exception ignored) {}
            }
            currentPage = Config.isControl(this) ? PAGE_MONITOR : PAGE_STATUS;
            showHome();
        } else {
            showSetup();
        }
    }

    /**
     * Controlled tablets: hide this app from recents/multitasking
     * so it cannot be swiped away there (v2.5.3). Control devices
     * stay visible as usual. Re-applied on resume, which also
     * covers role switches.
     */
    private void applyRecentsVisibility() {
        try {
            boolean hide = Config.isConfigured(this)
                    && !Config.isControl(this);
            ActivityManager am = (ActivityManager)
                    getSystemService(ACTIVITY_SERVICE);
            if (am == null) return;
            for (ActivityManager.AppTask task : am.getAppTasks()) {
                task.setExcludeFromRecents(hide);
            }
        } catch (Exception ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyRecentsVisibility();
        // Xiaomi may have killed the service while we were backgrounded.
        if (Config.isConfigured(this) && Config.serviceEnabled(this)) {
            try { GuardService.start(this); } catch (Exception ignored) {}
            GuardService.requestOpPinSync(this);
            GuardService.requestCommModeSync(this);
            GuardService.requestPresetsSync(this);
            if (Config.isControl(this)) {
                GuardService.requestReportNow(this);
            }
        }
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                refreshVisiblePage();
            }
        };
        IntentFilter filter = new IntentFilter(GuardService.ACTION_UPDATE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
        handler.post(ticker);
        // 黑名单 viewing is free (v3.3.2): returning from background
        // shows the page again; only modifications ask 操作密码.
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Leaving the app stops the live stream: never keep
        // pulling frames nobody is watching.
        closeLiveViewer(true);
        handler.removeCallbacks(ticker);
        if (receiver != null) {
            try { unregisterReceiver(receiver); } catch (Exception ignored) {}
            receiver = null;
        }
        // Backgrounding locks sensitive actions again (v2.5.1).
        clearOpPinSession();
    }

    @Override
    protected void onStop() {
        super.onStop();
        clearOpPinSession();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Manifest handles orientation|screenSize (no recreation), so
        // rebuild the layout ourselves: portrait phone <-> landscape
        // tablet layouts differ (bottom nav vs rail, one vs two
        // columns). currentPage and the stored device selection are
        // preserved; setup form is left alone to keep typed input.
        if (liveRestoreOrientationPending
                && newConfig.orientation
                        == Configuration.ORIENTATION_PORTRAIT) {
            liveRestoreOrientationPending = false;
            try {
                setRequestedOrientation(
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            } catch (Exception ignored) {}
        }
        if (liveDialog != null) {
            // Rotating into/out of 横屏满屏 must not rebuild the
            // whole home UI under the viewer mid-animation;
            // rebuild once when the viewer closes.
            pendingHomeRebuild = true;
            return;
        }
        if (Config.isConfigured(this)) {
            String sp = subPage;
            String spTitle = subPageTitle;
            String spParent = subPageParent;
            java.util.List<String[]> stack =
                    new ArrayList<String[]>(navStack);
            showHome();
            if (sp != null) {
                restoringSubPage = true;
                try {
                    openSubPage(sp, spTitle);
                    subPageParent = spParent;
                    navStack.clear();
                    navStack.addAll(stack);
                } finally {
                    restoringSubPage = false;
                }
            }
        }
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    /** One back behavior for system back and the app-bar arrow:
     *  pushed page -> its parent menu; main tab -> home tab;
     *  home tab -> exit. Never jumps over the parent menu. */
    private void handleBack() {
        if (subPage != null) {
            closeSubPage();
        } else if (!isDefaultPage(currentPage)) {
            selectPage(Config.isControl(this) ? PAGE_MONITOR : PAGE_STATUS);
        } else {
            super.onBackPressed();
        }
    }

    private boolean isDefaultPage(String page) {
        return PAGE_MONITOR.equals(page) || PAGE_STATUS.equals(page);
    }

    // ---------- design helpers (tokens) ----------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    /** Top-corners-only rounded bg for browser-style tabs. */
    private GradientDrawable roundedTop(int fill, int radiusDp,
                                        int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        float r = dp(radiusDp);
        d.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private int darken(int color) {
        return Color.rgb((int) (Color.red(color) * 0.88f),
                (int) (Color.green(color) * 0.88f),
                (int) (Color.blue(color) * 0.88f));
    }

    /** Rounded background with ripple + darker pressed state layer. */
    private Drawable pressable(int fill, int radiusDp, int stroke, int strokeDp) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed},
                rounded(darken(fill), radiusDp, stroke, strokeDp));
        s.addState(new int[]{android.R.attr.state_focused},
                rounded(darken(fill), radiusDp, stroke, strokeDp));
        s.addState(new int[]{}, rounded(fill, radiusDp, stroke, strokeDp));
        int ripple = Color.argb(48, Color.red(C_PRIMARY),
                Color.green(C_PRIMARY), Color.blue(C_PRIMARY));
        return new RippleDrawable(ColorStateList.valueOf(ripple), s,
                rounded(Color.WHITE, radiusDp, 0, 0));
    }

    private int widthDp() {
        return (int) (getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density);
    }

    private int heightDp() {
        return (int) (getResources().getDisplayMetrics().heightPixels
                / getResources().getDisplayMetrics().density);
    }

    /** Wide layout (navigation rail + two-column pages):
     *  - tablet landscape / large window (>=840dp, Material expanded)
     *  - phone landscape (width >=600dp while landscape): height is
     *    scarce, so two panes side by side keep visible apps on the
     *    first screen instead of one stretched scrolling column.
     *  Tablet portrait stays single-column but width-capped/centered
     *  via sidePadDp()+column(); phone portrait is the compact
     *  single column. Rotation rebuilds via onConfigurationChanged,
     *  preserving currentPage, selected device (persisted) and
     *  screenshot state (service-side pending + stored latest file). */
    private boolean isWide() {
        int w = widthDp();
        return w >= 840 || (w >= 600 && w > heightDp());
    }

    /** Monitor page side padding per form factor: phone portrait
     *  12dp (density), tablet portrait 48dp (centered, not stretched),
     *  wide handled by column(). */
    private int monitorSidePadDp() {
        return widthDp() >= 600 ? 48 : 12;
    }

    private int sidePadDp() {
        return isWide() ? 24 : widthDp() >= 600 ? 48 : 16;
    }

    /** Page content column, width-capped and centered on wide screens
     *  so text lines and cards don't stretch across a tablet. */
    private LinearLayout column() {
        return column(920);
    }

    private LinearLayout column(int maxWidthDp) {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(sidePadDp()), dp(16), dp(sidePadDp()), dp(24));
        if (isWide()) {
            int avail = widthDp() - 88; // navigation rail
            int w = Math.min(avail, maxWidthDp);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    dp(w), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            ll.setLayoutParams(lp);
        }
        return ll;
    }

    /** ScrollView capped at a max height so dialog content scrolls
     *  instead of clipping in tablet/phone landscape (v3.0.1).
     *  Footer buttons are outside the scroll area and stay visible. */
    private static class MaxHeightScrollView extends ScrollView {
        int maxHeightPx;
        MaxHeightScrollView(Context c) { super(c); }
        @Override protected void onMeasure(int wSpec, int hSpec) {
            int cap = maxHeightPx > 0 ? maxHeightPx
                    : MeasureSpec.getSize(hSpec);
            int capped = MeasureSpec.makeMeasureSpec(
                    Math.min(MeasureSpec.getSize(hSpec), cap),
                    MeasureSpec.AT_MOST);
            super.onMeasure(wSpec, capped);
        }
    }

    /** Wrap dialog content in a height-capped scroll container:
     *  total dialog stays within ~85% of screen height even in
     *  landscape (800dp tall -> content <= ~520dp + title/buttons). */
    private View dialogScroll(View content) {
        if (content instanceof ScrollView) {
            return capDialogScroll((ScrollView) content);
        }
        MaxHeightScrollView sv = new MaxHeightScrollView(this);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        sv.maxHeightPx = Math.max(dp(140),
                (int) (screenH * 0.85f) - dp(170));
        sv.setFillViewport(false);
        sv.addView(content);
        return sv;
    }

    private ScrollView capDialogScroll(ScrollView sv) {
        // Existing scroll dialogs: cap height on short (landscape)
        // screens so title + footer buttons never get pushed out.
        if (heightDp() < 700) {
            ViewGroup.LayoutParams lp = sv.getLayoutParams();
            if (lp == null) {
                lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            lp.height = Math.max(dp(140),
                    (int) (getResources().getDisplayMetrics()
                            .heightPixels * 0.85f) - dp(170));
            sv.setLayoutParams(lp);
        }
        return sv;
    }

    private ScrollView scroll(View content) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(C_BG);
        sv.setFillViewport(true);
        sv.addView(content);
        return sv;
    }

    /** Two-column row for wide pages; weights sum is caller's choice. */
    private LinearLayout wideRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        return row;
    }

    private LinearLayout wideColumn(float weight, boolean first) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        if (!first) lp.setMargins(dp(16), 0, 0, 0);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView text(CharSequence s, int sp, int color,
                          boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLineSpacing(0, 1.18f);
        return tv;
    }

    /** Section header: primary label, M3 settings style. */
    private View sectionTitle(String s) {
        TextView tv = text(s, 14, C_PRIMARY, true);
        tv.setPadding(dp(4), dp(20), dp(4), dp(8));
        return tv;
    }

    private TextView caption(String s) {
        TextView tv = text(s, 13, C_TEXT2, false);
        tv.setLineSpacing(0, 1.35f);
        tv.setPadding(0, dp(4), 0, dp(8));
        return tv;
    }


    /** White rounded surface card, tonal border, light elevation. */
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(C_CARD, 16, C_BORDER, 1));
        c.setElevation(dp(1));
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        c.setLayoutParams(lp);
        return c;
    }

    private Button button(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(fg);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        boolean outline = bg == C_SURFACE;
        int fill = bg == C_PRIMARY ? C_PRIMARY_BTN : bg;
        boolean blackBtn = bg == C_BLACK_BTN && nightMode;
        b.setBackground(pressable(fill, 14,
                outline || blackBtn ? C_BORDER : fill,
                outline || blackBtn ? 1 : 0));
        b.setElevation(outline ? 0 : dp(2));
        b.setMinHeight(dp(52));
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        b.setMaxLines(2);
        b.setEllipsize(TextUtils.TruncateAt.END);
        // WRAP_CONTENT height: a fixed 52dp clipped the second line of
        // long labels (删除此设备…) at large font sizes.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    /** Theme-proof switch/checkbox tint (OEM dark tracks vanish). */
    private void tintToggle(CompoundButton b) {
        try {
            int[][] states = {{android.R.attr.state_checked}, {}};
            if (b instanceof Switch) {
                ((Switch) b).setThumbTintList(
                        new android.content.res.ColorStateList(
                                states,
                                new int[]{C_GREEN, C_TEXT2}));
                ((Switch) b).setTrackTintList(
                        new android.content.res.ColorStateList(
                                states,
                                new int[]{C_GREEN_SOFT, Color.rgb(148, 163, 184)}));
            }
            if (b instanceof CheckBox) {
                b.setButtonTintList(new android.content.res.ColorStateList(
                        states, new int[]{C_PRIMARY_BTN, C_TEXT2}));
            }
        } catch (Exception ignored) {}
    }

    private Button smallButton(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setTextColor(fg);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(pressable(bg, 10, bg, 0));
        b.setMinHeight(dp(40));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(6), 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    /** Compact one-row action button for the dense monitor page. */
    private Button compactActionButton(String label, int bg, int fg, float weight) {
        Button b = button(label, bg, fg);
        b.setTextSize(14);
        try {
            b.setAutoSizeTextTypeUniformWithConfiguration(
                    11, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        } catch (Exception ignored) {}
        b.setMinHeight(dp(44));
        b.setPadding(dp(4), dp(6), dp(4), dp(6));
        b.setMaxLines(1);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(lp);
        return b;
    }

    /** v3.4.1: tinted action button — light tinted background per
     *  function, colored text + line icon, uniform 48dp/radius 12.
     *  No big saturated fill, no plain white, no emoji. */
    private Button tintedActionButton(String label, String icon,
                                      int softBg, int fg, float weight) {
        Button b = compactActionButton(label, softBg, fg, weight);
        b.setBackground(pressable(softBg, 12, softBg, 0));
        b.setElevation(0);
        b.setMinHeight(dp(48));
        if (icon != null) {
            android.graphics.drawable.Drawable d =
                    Icons.drawable(this, icon, fg, 16);
            b.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null);
            b.setCompoundDrawablePadding(dp(4));
        }
        return b;
    }

    // ---------- modern dialog styling (v2.5.1) ----------
    // Stock AlertDialog buttons are small old-style text buttons.
    // Every dialog gets: rounded card window, 52dp rounded primary
    // button (filled, white bold), secondary cancel/neutral as
    // outlined text buttons. Reminder dialog additionally uses a
    // bottom-sheet card with its own 56dp full-width send button.

    /** Paint the stock AlertDialog panel with our card color and
     *  title/message with our text colors. The panel background
     *  comes from the (possibly OEM-overridden) theme and stayed
     *  white in dark mode while our custom-view text used the
     *  near-white dark token -> invisible text (v3.2.4). Only the
     *  outer panel containers (depth <= 2) are repainted; custom
     *  content deeper down keeps its own backgrounds. */
    private void paintDialogSurface(AlertDialog dialog) {
        Window w = dialog.getWindow();
        if (w == null) return;
        View decor = w.getDecorView();
        decor.setBackground(rounded(C_CARD, 20, C_BORDER, 1));
        paintPanelLevel(decor, 0);
        TextView title = (TextView) dialog.findViewById(
                android.R.id.title);
        if (title != null) title.setTextColor(C_TEXT);
        TextView message = (TextView) dialog.findViewById(
                android.R.id.message);
        if (message != null) message.setTextColor(C_TEXT2);
        // Stock single-choice/items list: recolor rows (theme text
        // may clash with our repainted panel on OEM ROMs).
        try {
            android.widget.ListView lv = dialog.getListView();
            if (lv != null) {
                lv.setBackgroundColor(C_CARD);
                lv.post(new Runnable() {
                    @Override public void run() {
                        for (int i = 0; i < lv.getChildCount(); i++) {
                            paintTextDeep(lv.getChildAt(i));
                        }
                    }
                });
            }
        } catch (Exception ignored) {}
    }

    private void paintTextDeep(View v) {
        if (v instanceof TextView && !(v instanceof Button)) {
            ((TextView) v).setTextColor(C_TEXT);
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                paintTextDeep(vg.getChildAt(i));
            }
        }
    }

    private void paintPanelLevel(View v, int depth) {
        if (v instanceof ViewGroup) {
            if (depth > 0 && depth <= 3) {
                v.setBackgroundColor(C_CARD);
            }
            if (depth < 3) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    paintPanelLevel(vg.getChildAt(i), depth + 1);
                }
            }
        }
    }

    private void styleDialogWindow(AlertDialog dialog, boolean bottomSheet) {
        Window w = dialog.getWindow();
        if (w == null) return;
        paintDialogSurface(dialog);
        if (bottomSheet) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(C_CARD);
            float r = dp(24);
            bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            w.setBackgroundDrawable(bg);
            w.setGravity(Gravity.BOTTOM);
            int sheetW = Math.min(
                    getResources().getDisplayMetrics().widthPixels,
                    dp(640));
            w.setLayout(sheetW,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setSoftInputMode(WindowManager.LayoutParams
                    .SOFT_INPUT_ADJUST_RESIZE);
        } else {
            w.setBackgroundDrawable(rounded(C_CARD, 20, C_BORDER, 1));
            int width = Math.min(dp(440),
                    (int) (getResources().getDisplayMetrics().widthPixels
                            * 0.92f));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void styleDialogButtons(AlertDialog dialog, int primaryColor) {
        int[] kinds = {AlertDialog.BUTTON_POSITIVE,
                AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL};
        // Three buttons (or long labels) in one row squeeze the text
        // into ellipses (仍…/去选白…, v3.3.5): stack them vertically,
        // full width, primary first.
        int visibleCount = 0;
        int labelChars = 0;
        for (int kind : kinds) {
            Button b = dialog.getButton(kind);
            if (b != null && b.getVisibility() == View.VISIBLE) {
                visibleCount++;
                if (b.getText() != null) labelChars += b.getText().length();
            }
        }
        boolean stack = visibleCount >= 3 || labelChars > 13;
        if (stack) {
            Button first = null;
            for (int kind : kinds) {
                Button b = dialog.getButton(kind);
                if (b != null && b.getVisibility() == View.VISIBLE) {
                    first = b;
                    break;
                }
            }
            if (first != null
                    && first.getParent() instanceof LinearLayout) {
                LinearLayout row = (LinearLayout) first.getParent();
                row.setOrientation(LinearLayout.VERTICAL);
                // Drop the stock spacer views, reorder primary ->
                // neutral -> negative top to bottom.
                int[] order = {AlertDialog.BUTTON_POSITIVE,
                        AlertDialog.BUTTON_NEUTRAL,
                        AlertDialog.BUTTON_NEGATIVE};
                java.util.List<Button> ordered =
                        new java.util.ArrayList<Button>();
                for (int kind : order) {
                    Button b = dialog.getButton(kind);
                    if (b != null
                            && b.getVisibility() == View.VISIBLE) {
                        ordered.add(b);
                    }
                }
                for (int i = row.getChildCount() - 1; i >= 0; i--) {
                    View child = row.getChildAt(i);
                    if (!(child instanceof Button)) {
                        row.removeViewAt(i);
                    }
                }
                for (Button b : ordered) row.removeView(b);
                for (Button b : ordered) row.addView(b);
            }
        }
        for (int kind : kinds) {
            Button b = dialog.getButton(kind);
            if (b == null || b.getVisibility() != View.VISIBLE) continue;
            boolean primary = kind == AlertDialog.BUTTON_POSITIVE;
            b.setAllCaps(false);
            b.setTextSize(16);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setMinHeight(dp(50));
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setSingleLine(true);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setPadding(dp(10), dp(8), dp(10), dp(8));
            // No elevation: its shadow was clipped by the stock
            // button panel, cutting off the buttons' top edge (v2.5.4).
            b.setElevation(0);
            b.setStateListAnimator(null);
            if (primary) {
                b.setTextColor(Color.WHITE);
                int fill = primaryColor == C_PRIMARY
                        ? C_PRIMARY_BTN : primaryColor;
                b.setBackground(pressable(fill, 14, fill, 0));
            } else {
                b.setTextColor(kind == AlertDialog.BUTTON_NEUTRAL
                        ? C_RED : C_TEXT2);
                b.setBackground(pressable(C_SURFACE, 14, C_BORDER, 1));
            }
            ViewGroup.LayoutParams lp = b.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams llp =
                        (LinearLayout.LayoutParams) lp;
                if (stack) {
                    llp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    llp.weight = 0f;
                    llp.setMargins(dp(4), dp(3), dp(4), dp(3));
                } else {
                    llp.width = 0;
                    llp.weight = primary ? 1.4f : 1f;
                    llp.setMargins(dp(4), 0, dp(4), 0);
                }
                llp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                b.setLayoutParams(llp);
            }
            // Give the button row real breathing room and stop every
            // ancestor from clipping the rounded corners.
            android.view.ViewParent parent = b.getParent();
            int depth = 0;
            while (parent instanceof ViewGroup && depth < 4) {
                ViewGroup vg = (ViewGroup) parent;
                vg.setClipChildren(false);
                vg.setClipToPadding(false);
                if (depth == 0) {
                    vg.setPadding(dp(14), dp(10), dp(14), dp(16));
                }
                parent = vg.getParent();
                depth++;
            }
        }
    }

    /** Focus the first input in a dialog and pop the keyboard. */
    private void focusFirstInput(AlertDialog dialog) {
        if (dialog.getWindow() == null) return;
        final EditText et = findFirstEditText(
                dialog.getWindow().getDecorView());
        if (et == null) return;
        dialog.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                        | WindowManager.LayoutParams
                                .SOFT_INPUT_ADJUST_RESIZE);
        et.postDelayed(new Runnable() {
            @Override public void run() {
                et.requestFocus();
                try {
                    et.setSelection(et.getText().length());
                } catch (Exception ignored) {}
                InputMethodManager imm = (InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(et,
                            InputMethodManager.SHOW_IMPLICIT);
                }
            }
        }, 80);
    }

    private EditText findFirstEditText(View v) {
        // Prefer the first password field (e.g. reset dialog puts
        // family code first, but the password is what you type).
        java.util.List<EditText> all = new java.util.ArrayList<EditText>();
        collectEditTexts(v, all);
        for (EditText et : all) {
            int t = et.getInputType();
            int variation = t & InputType.TYPE_MASK_VARIATION;
            if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation
                            == InputType.TYPE_NUMBER_VARIATION_PASSWORD) {
                return et;
            }
        }
        return all.isEmpty() ? null : all.get(0);
    }

    private void collectEditTexts(View v, java.util.List<EditText> out) {
        if (v instanceof EditText && v.getVisibility() == View.VISIBLE
                && v.isEnabled()) {
            out.add((EditText) v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectEditTexts(vg.getChildAt(i), out);
            }
        }
    }

    /** Show + modern-style an AlertDialog in one call. */
    private AlertDialog showStyled(AlertDialog dialog, int primaryColor) {
        dialog.show();
        styleDialogWindow(dialog, false);
        styleDialogButtons(dialog, primaryColor);
        focusFirstInput(dialog);
        return dialog;
    }

    /**
     * No auto-focus / no auto keyboard (v3.4.2): for inputs that
     * are not the point of the screen — 发提醒 (presets first),
     * blacklist/whitelist search. The field starts unfocusable so
     * neither the dialog nor the page switch can land focus on it
     * and pop the keyboard; tapping it makes it focusable, focuses
     * it and shows the keyboard. Password dialogs keep the
     * auto-focus behaviour via focusFirstInput.
     */
    private void armNoAutoFocus(final EditText et) {
        if (et == null) return;
        et.clearFocus();
        et.setFocusable(false);
        et.setFocusableInTouchMode(false);
        et.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (!v.isFocusable()) {
                    v.setFocusable(true);
                    v.setFocusableInTouchMode(true);
                    v.requestFocus();
                    InputMethodManager imm = (InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(v,
                                InputMethodManager.SHOW_IMPLICIT);
                    }
                }
                return false;
            }
        });
    }

    /** showStyled variant that never auto-focuses an input. */
    private AlertDialog showStyledNoAutoFocus(AlertDialog dialog,
                                              int primaryColor) {
        dialog.show();
        styleDialogWindow(dialog, false);
        styleDialogButtons(dialog, primaryColor);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                            | WindowManager.LayoutParams
                                    .SOFT_INPUT_ADJUST_RESIZE);
            dialog.getWindow().getDecorView().clearFocus();
        }
        return dialog;
    }

    /** Modern confirm dialog: big filled primary + secondary cancel. */
    private void confirmDialog(String title, String message,
                               String positiveLabel, int primaryColor,
                               final Runnable onOk,
                               final Runnable onCancel) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(positiveLabel,
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(
                                    DialogInterface d, int w) {
                                if (onOk != null) onOk.run();
                            }
                        })
                .setNegativeButton("取消",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(
                                    DialogInterface d, int w) {
                                if (onCancel != null) onCancel.run();
                            }
                        })
                .create();
        showStyled(dialog, primaryColor);
    }

    private EditText input(String hint, boolean password) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(C_TEXT2);
        et.setTextSize(16);
        et.setTextColor(C_TEXT);
        et.setSingleLine(true);
        et.setPadding(dp(14), dp(13), dp(14), dp(13));
        et.setBackground(rounded(C_INPUT_BG, 12, C_BORDER, 1));
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        et.setLayoutParams(lp);
        return et;
    }

    /** App icon badge (v2.3: shield+tablet artwork, replaces the
     *  old 守 character). textSp kept for call-site compatibility. */
    private ImageView badge(int sizeDp, int textSp) {
        ImageView b = new ImageView(this);
        b.setImageResource(R.drawable.ic_app_icon);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setContentDescription("学伴守护图标");
        b.setElevation(dp(2));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return b;
    }

    /** Small rounded stat chip: equal-weight cell in a 2x2 grid so the
     *  four stats always align on narrow phone widths. */
    private TextView chip(String s) {
        TextView tv = text(s, 13, C_TEXT, false);
        tv.setBackground(rounded(C_PRIMARY_SOFT, 999, C_BORDER, 1));
        tv.setPadding(dp(8), dp(6), dp(8), dp(6));
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout chipRow(TextView a, TextView b) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(a);
        row.addView(b);
        return row;
    }

    private TextView pill() {
        TextView tv = text("", 14, C_TEXT, true);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        tv.setLayoutParams(lp);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private void stylePill(TextView tv, int fill, int fg) {
        tv.setBackground(rounded(fill, 999, fill, 0));
        tv.setTextColor(fg);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private String versionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private long versionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    // ---------- app shell: top app bar + pages + bottom navigation ----------

    private void showHome() {
        pages.clear();
        navItems.clear();
        navPageIds.clear();
        subPage = null;
        subPageTitle = "";
        subPageParent = null;
        navStack.clear();
        lastSelectorKey = "";
        lastVisibleJson = "";
        shownShotKey = "";
        lastLogText = null;
        boolean control = Config.isControl(this);
        if (control) {
            tvControlledStatus = null;
            tvPomoLocalStatus = null;
            pomoLocalButtons = null;
            maintButton = null;
            permButtons = null;
        } else {
            tvConn = tvApp = tvPkg = tvLog = null;
            ivAppIcon = null;
            logScroll = null;
            chipDevice = chipDur = chipScreen = chipBattery = null;
            tvStats = tvVisibleTitle = null;
            screenshotButton = shotPageButton = saveShotButton = deleteShotButton = null;
            messageButton = null;
            liveButton = null;
            tvMessageStatus = null;
            commSegButtons = null;
            wlQuickButton = null;
            blHomeSub = studyHomeSub = null;
            blHomeSwitch = studyHomeSwitch = null;
            appCloseButton = appBlacklistButton = null;
            tvAppActionNote = null;
            screenOffButton = null;
            tvScreenOffStatus = null;
            screenOffModeButtons = null;
            screenOffArmedAt = 0;
            screenOffArmedDevice = "";
            tvScreenOffCaption = null;
            deviceSelector = null;
            visibleList = null;
            blDeviceChips = null;
            blList = null;
            blSwitch = null;
            blCount = blStatus = blSwitchSub = blLockStatus = null;
            blSearch = null;
            blRefreshButton = null;
            blListSignature = "";
        }
        if (control && !(PAGE_MONITOR.equals(currentPage) || PAGE_SHOT.equals(currentPage)
                || PAGE_BLACKLIST.equals(currentPage) || PAGE_RULES.equals(currentPage)
                || PAGE_BRIEF.equals(currentPage)
                || PAGE_SETTINGS.equals(currentPage))) {
            currentPage = PAGE_MONITOR;
        }
        if (!control && !(PAGE_STATUS.equals(currentPage) || PAGE_PERMS.equals(currentPage)
                || PAGE_SETTINGS.equals(currentPage))) {
            currentPage = PAGE_STATUS;
        }

        boolean wide = isWide();
        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(C_BG);
        // Wide (tablet landscape): Material navigation rail on the left,
        // app bar + page on the right. Portrait phone: app bar, page,
        // bottom navigation bar.
        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        if (wide) {
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(buildNav(control, true));
            mainCol.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            root.addView(mainCol);
        } else {
            root.setOrientation(LinearLayout.VERTICAL);
            mainCol = root;
        }
        mainCol.addView(buildAppBar(control));

        pageContainer = new FrameLayout(this);
        pageContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        mainCol.addView(pageContainer);

        if (control) {
            pages.put(PAGE_MONITOR, buildMonitorPage());
            pages.put(PAGE_SHOT, buildShotPage());
            pages.put(PAGE_BLACKLIST, buildBlacklistPage());
            pages.put(PAGE_RULES, buildRulesPage());
            pages.put(PAGE_BRIEF, buildBriefPage());
            pages.put(PAGE_LOG, buildLogPage());
        } else {
            pages.put(PAGE_STATUS, buildStatusPage());
            pages.put(PAGE_PERMS, buildPermsPage());
        }
        pages.put(PAGE_LOG, buildLogPage());
        pages.put(PAGE_AUDIT, buildAuditPage());
        pages.put(PAGE_BACKUP, buildBackupPage());
        pages.put(PAGE_SETTINGS, buildSettingsPage());
        pages.put(PAGE_HELP, buildHelpPage());
        pages.put(PAGE_ABOUT, buildAboutPage());
        pages.put(PAGE_CHANGELOG, buildChangelogPage());
        pages.put(PAGE_SECURITY, buildSecurityPage());
        for (View p : pages.values()) {
            p.setVisibility(View.GONE);
            pageContainer.addView(p, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }

        if (!wide) root.addView(buildNav(control, false));
        setContentView(root);
        selectPage(currentPage);
    }

    /** M3 small top app bar: badge, title + role subtitle, overflow menu. */
    private View buildAppBar(final boolean control) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(C_CARD);
        bar.setElevation(dp(2));
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));

        appBarBack = new Button(this);
        appBarBack.setText("←");
        appBarBack.setTextSize(20);
        appBarBack.setTextColor(C_TEXT);
        appBarBack.setAllCaps(false);
        appBarBack.setBackground(pressable(C_TAB_BG, 999, C_TAB_BG, 0));
        appBarBack.setMinWidth(0);
        appBarBack.setMinimumWidth(0);
        appBarBack.setMinHeight(0);
        appBarBack.setMinimumHeight(0);
        appBarBack.setPadding(0, 0, 0, 0);
        appBarBack.setLayoutParams(new LinearLayout.LayoutParams(
                dp(48), dp(48)));
        appBarBack.setVisibility(View.GONE);
        appBarBack.setContentDescription("返回");
        appBarBack.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { handleBack(); }
        });
        bar.addView(appBarBack);

        LinearLayout badgeWrap = new LinearLayout(this);
        badgeWrap.setPadding(dp(8), 0, dp(12), 0);
        badgeWrap.addView(badge(40, 18));
        bar.addView(badgeWrap);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        appBarTitle = text("学伴守护", 20, C_TEXT, true);
        appBarTitle.setSingleLine(true);
        appBarTitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(appBarTitle);
        appBarSubtitle = text(roleSubtitle(control), 13, C_TEXT2, false);
        appBarSubtitle.setSingleLine(true);
        appBarSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(appBarSubtitle);
        bar.addView(texts);

        return bar;
    }

    private String roleSubtitle(boolean control) {
        return (control ? "监控端 · " : "被监控端 · ") + Config.deviceName(this);
    }

    /** M3 navigation: bottom bar on phones, side rail (88dp) on wide
     *  tablet windows. 3-4 destinations, icon + label always shown,
     *  active destination gets a pill indicator. */
    private View buildNav(boolean control, boolean rail) {
        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(rail
                ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(C_CARD);
        bottomNav.setElevation(dp(8));
        if (rail) {
            bottomNav.setPadding(dp(8), dp(16), dp(8), dp(16));
            bottomNav.setLayoutParams(new LinearLayout.LayoutParams(
                    dp(88), ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            bottomNav.setPadding(dp(8), dp(8), dp(8), dp(8));
        }
        if (control) {
            // v3.4.0 subtraction: 4 destinations. 截图/黑名单 are
            // pushed sub-pages from 监控/管控, not duplicate tabs.
            addNavItem(PAGE_MONITOR, "eye", "监控");
            addNavItem(PAGE_RULES, "lock", "管控");
            addNavItem(PAGE_BRIEF, "chart", "简报");
            addNavItem(PAGE_SETTINGS, "gear", "设置");
        } else {
            addNavItem(PAGE_STATUS, "shield", "状态");
            addNavItem(PAGE_PERMS, "check", "权限");
            addNavItem(PAGE_SETTINGS, "gear", "设置");
        }
        return bottomNav;
    }

    private void addNavItem(final String pageId, String icon, String label) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setClickable(true);
        item.setContentDescription(label);
        boolean rail = bottomNav.getOrientation() == LinearLayout.VERTICAL;
        if (rail) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(6), 0, dp(6));
            item.setLayoutParams(lp);
        } else {
            item.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        item.setPadding(dp(4), dp(4), dp(4), dp(4));

        ImageView iconTv = new ImageView(this);
        iconTv.setImageDrawable(Icons.drawable(this, icon, C_TEXT2, 24));
        iconTv.setPadding(dp(16), dp(3), dp(16), dp(3));
        iconTv.setTag("icon");
        iconTv.setTag(R.id.tag_icon_name, icon);
        item.addView(iconTv);
        TextView labelTv = text(label, 13, C_TEXT2, false);
        labelTv.setGravity(Gravity.CENTER);
        labelTv.setSingleLine(true);
        labelTv.setTag("label");
        item.addView(labelTv);

        item.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selectPage(pageId); }
        });
        navItems.add(item);
        navPageIds.add(pageId);
        bottomNav.addView(item);
    }

    private void paintNav() {
        for (int i = 0; i < navItems.size(); i++) {
            boolean active = navPageIds.get(i).equals(currentPage) && subPage == null;
            LinearLayout item = navItems.get(i);
            ImageView iconTv = (ImageView) item.findViewWithTag("icon");
            TextView labelTv = (TextView) item.findViewWithTag("label");
            // Active indicator pill behind the icon (M3 navigation bar).
            iconTv.setBackground(active
                    ? rounded(C_PRIMARY_SOFT, 999, C_PRIMARY_SOFT, 0) : null);
            Object iconName = iconTv.getTag(R.id.tag_icon_name);
            iconTv.setImageDrawable(Icons.drawable(this,
                    iconName == null ? "dot" : iconName.toString(),
                    active ? C_PRIMARY_DARK : C_TEXT2, 24));
            labelTv.setTextColor(active ? C_TEXT : C_TEXT2);
            labelTv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void selectPage(String pageId) {
        // Pushed-only pages must never become a main tab (that lost
        // the parent menu and made back jump to 监控): route them
        // through the back stack instead.
        if (PAGE_AUDIT.equals(pageId)) { openSubPage(pageId, "操作日志"); return; }
        if (PAGE_BACKUP.equals(pageId)) { openSubPage(pageId, "配置备份"); return; }
        if (PAGE_LOG.equals(pageId)) { openSubPage(pageId, "事件日志"); return; }
        if (PAGE_HELP.equals(pageId)) { openSubPage(pageId, "使用说明"); return; }
        if (PAGE_ABOUT.equals(pageId)) { openSubPage(pageId, "关于"); return; }
        if (PAGE_CHANGELOG.equals(pageId)) { openSubPage(pageId, "更新日志"); return; }
        if (PAGE_SECURITY.equals(pageId)) { openSubPage(pageId, "安全自检"); return; }
        if (PAGE_SHOT.equals(pageId)) { openSubPage(pageId, "截图巡查"); return; }
        if (PAGE_BLACKLIST.equals(pageId)) { openSubPage(pageId, "黑名单管理"); return; }
        // 黑名单/白名单 viewing needs no password (v3.3.2);
        // operation password is asked only on actual modification.
        if (PAGE_BLACKLIST.equals(currentPage)
                && !PAGE_BLACKLIST.equals(pageId)) {
            clearOpPinSession();
        }
        showPageInternal(pageId);
    }

    private void showPageInternal(String pageId) {
        subPage = null;
        subPageTitle = "";
        subPageParent = null;
        navStack.clear();
        currentPage = pageId;
        if (!PAGE_BLACKLIST.equals(pageId)) {
            lastNonBlacklistPage = pageId;
        }
        for (Map.Entry<String, View> e : pages.entrySet()) {
            e.getValue().setVisibility(
                    e.getKey().equals(pageId) ? View.VISIBLE : View.GONE);
        }
        // App-bar arrow mirrors system back: visible whenever back
        // goes somewhere inside the app (non-home tab -> home tab).
        if (appBarBack != null) {
            appBarBack.setVisibility(isDefaultPage(pageId)
                    ? View.GONE : View.VISIBLE);
        }
        if (appBarTitle != null) appBarTitle.setText("学伴守护");
        if (appBarSubtitle != null) {
            appBarSubtitle.setText(roleSubtitle(Config.isControl(this)));
        }
        paintNav();
        refreshVisiblePage();
    }

    /** Push a page over the current one with a proper back stack:
     *  设置 -> 操作日志/配置备份/事件日志/安全自检/使用说明/关于，
     *  管控 -> 操作日志， etc. Back returns to the parent menu. */
    private void openSubPage(String pageId, String title) {
        if (!restoringSubPage && PAGE_BLACKLIST.equals(currentPage)
                && subPage == null) {
            clearOpPinSession();
        }
        if (pageId.equals(subPage)) return;
        if (!restoringSubPage) {
            if (subPage != null) {
                navStack.add(new String[]{subPage, subPageTitle,
                        subPageParent});
            }
            subPageParent = currentPage;
        }
        subPage = pageId;
        subPageTitle = title;
        rebuildDynamicPage(pageId);
        for (Map.Entry<String, View> e : pages.entrySet()) {
            e.getValue().setVisibility(
                    e.getKey().equals(pageId) ? View.VISIBLE : View.GONE);
        }
        if (appBarBack != null) appBarBack.setVisibility(View.VISIBLE);
        if (appBarTitle != null) appBarTitle.setText(title);
        if (appBarSubtitle != null) {
            appBarSubtitle.setText("学伴守护 v" + versionName());
        }
        paintNav();
        if (PAGE_LOG.equals(pageId)) updateLogView();
        if (PAGE_PERMS.equals(pageId)) updateControlledStatus();
        if (PAGE_BLACKLIST.equals(pageId)) {
            // Search must not grab focus / pop the keyboard on
            // open; the parent taps it when they want to search.
            armNoAutoFocus(blSearch);
            // Refresh on open (v3.4.2): show the latest cached
            // selection immediately, then pull the device's truth
            // (throttled so reopening in quick succession does not
            // spam app-list requests).
            updateBlacklistPage();
            if (System.currentTimeMillis() - blRequestSentAt > 5000) {
                requestAppList(false);
            }
        }
    }

    private void closeSubPage() {
        if (subPage == null) return;
        if (!navStack.isEmpty()) {
            String[] prev = navStack.remove(navStack.size() - 1);
            subPage = prev[0];
            subPageTitle = prev[1];
            subPageParent = prev[2];
            rebuildDynamicPage(subPage);
            for (Map.Entry<String, View> e : pages.entrySet()) {
                e.getValue().setVisibility(
                        e.getKey().equals(subPage)
                                ? View.VISIBLE : View.GONE);
            }
            if (appBarBack != null) {
                appBarBack.setVisibility(View.VISIBLE);
            }
            if (appBarTitle != null) appBarTitle.setText(subPageTitle);
            paintNav();
            return;
        }
        String parent = subPageParent != null ? subPageParent
                : (Config.isControl(this) ? PAGE_MONITOR : PAGE_STATUS);
        subPage = null;
        subPageTitle = "";
        subPageParent = null;
        selectPage(parent);
    }

    /** Pages whose content must be fresh every time they open
     *  (audit log, backup status, event log, security check). */
    private void rebuildDynamicPage(String pageId) {
        View fresh = null;
        if (PAGE_AUDIT.equals(pageId)) fresh = buildAuditPage();
        else if (PAGE_BACKUP.equals(pageId)) fresh = buildBackupPage();
        else if (PAGE_LOG.equals(pageId)) fresh = buildLogPage();
        else if (PAGE_SECURITY.equals(pageId)) fresh = buildSecurityPage();
        if (fresh == null || pageContainer == null) return;
        View old = pages.get(pageId);
        if (old != null) pageContainer.removeView(old);
        fresh.setVisibility(View.GONE);
        pageContainer.addView(fresh, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pages.put(pageId, fresh);
    }

    // ---------- setup (first run / re-setup) ----------

    private void showSetup() {
        tvConn = tvApp = tvPkg = tvLog = tvControlledStatus = null;
        ivAppIcon = null;
        chipDevice = chipDur = chipScreen = chipBattery = null;
            tvStats = tvVisibleTitle = null;
        LinearLayout ll = column();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(8), 0, dp(8));
        head.addView(badge(48, 20));
        LinearLayout headTexts = new LinearLayout(this);
        headTexts.setOrientation(LinearLayout.VERTICAL);
        headTexts.setPadding(dp(12), 0, 0, 0);
        headTexts.addView(text("学伴守护", 24, C_TEXT, true));
        headTexts.addView(text("设备看设备 · 实时守护", 13, C_TEXT2, false));
        head.addView(headTexts);
        ll.addView(head);
        ll.addView(caption("同一应用装在所有安卓设备上。家长的设备选“监控端”，每台设备都选“被监控端”；"
                + "所有设备的家庭码和密码必须完全一致，设备之间靠设备名称区分。"));

        // v3.2.1 从备份恢复：first install can restore directly from
        // a backup file / pasted code / backup QR — no need to set up
        // family code + password first just to reach 设置→配置备份.
        LinearLayout restoreCard = card();
        restoreCard.addView(text("从备份恢复（换机/重装）", 16,
                C_TEXT, true));
        restoreCard.addView(caption("以前导出过配置备份？直接选备份"
                + "文件（或粘贴备份码、扫备份二维码），输主密码，"
                + "选好这台设备是监控端还是被监控端，家庭码、"
                + "黑名单和全部规则一次恢复，不用先手动设置。"));
        Button restoreBtn = button("从备份文件恢复", C_PRIMARY,
                Color.WHITE);
        restoreBtn.setMinHeight(dp(56));
        restoreBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                restoreFromBackupFlow();
            }
        });
        restoreCard.addView(restoreBtn);
        ll.addView(restoreCard);

        // v3.2.0 扫码加入家庭：new device scans the pairing QR shown
        // on an already-configured parent phone instead of typing
        // family code + rules by hand.
        LinearLayout pairCard = card();
        pairCard.addView(text("扫码加入家庭（推荐）", 16, C_TEXT, true));
        pairCard.addView(caption("家里已有设备设置好了？在家长设备打开"
                + "“设置→显示配对二维码”，用这台设备扫一下，选好"
                + "监控端/被监控端、输一次主密码，家庭码和全部规则"
                + "自动带过来，不用手填。"));
        Button pairBtn = button("扫码加入家庭", C_PRIMARY, Color.WHITE);
        pairBtn.setMinHeight(dp(56));
        pairBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(MainActivity.this,
                        QrScanActivity.class);
                startActivityForResult(i, 7005);
            }
        });
        pairCard.addView(pairBtn);
        ll.addView(pairCard);
        ll.addView(caption("没有备份、也没有可扫的设备，或这是家里"
                + "第一台设备，就在下面手动设置。"));

        setupRoleControlled = Config.ROLE_CONTROLLED.equals(Config.role(this));
        ll.addView(sectionTitle("这台设备是"));
        final LinearLayout roleControl = roleCard("📱  监控端", "家长设备 · 查看和远程关闭设备应用");
        final LinearLayout roleControlled = roleCard("💻  被监控端", "被监控设备 · 上报正在使用的应用");
        ll.addView(roleControl);
        ll.addView(roleControlled);
        final Runnable paintRoles = new Runnable() {
            @Override public void run() {
                paintRoleCard(roleControl, !setupRoleControlled);
                paintRoleCard(roleControlled, setupRoleControlled);
            }
        };
        roleControl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setupRoleControlled = false;
                paintRoles.run();
            }
        });
        roleControlled.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setupRoleControlled = true;
                paintRoles.run();
            }
        });
        paintRoles.run();

        LinearLayout form = card();
        form.addView(text("设备名称", 15, C_TEXT, true));
        form.addView(caption("被监控端必填：每台设备起不同名字，如“孩子的设备”“客厅设备”，监控端靠它区分设备"));
        final EditText etName = input("例如：孩子的设备 / 客厅设备 / 爸爸的设备", false);
        String existingName = Config.deviceName(this);
        if (!"我的设备".equals(existingName)) etName.setText(existingName);
        form.addView(etName);

        form.addView(text("家庭码", 15, C_TEXT, true));
        form.addView(caption("所有设备填一模一样的。家庭码+密码决定加密密钥，"
                + "越长越随机越安全，建议点下面按钮随机生成一个（记下来，"
                + "每台设备填同一个）"));
        final EditText etFamily = input("家庭码，至少 8 位", false);
        form.addView(etFamily);
        final TextView tvFamilyStrength = text("", 13, C_TEXT2, false);
        form.addView(tvFamilyStrength);
        Button genFamily = button("随机生成家庭码", C_SURFACE, C_PRIMARY);
        genFamily.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String code = Config.generateFamilyCode();
                etFamily.setText(code);
                etFamily.setSelection(code.length());
                toast("已生成，请记下来：所有设备都要填这个家庭码");
            }
        });
        form.addView(genFamily);

        form.addView(text("密码", 15, C_TEXT, true));
        form.addView(caption("所有设备填一模一样的，至少 8 位、字母+数字混合；"
                + "改设置和停止监控服务都要它。弱密码是最大的安全风险，"
                + "不要用 123456、生日等常见组合。"
                + "忘记时可用监控端在“设置→重置家庭密码”下发新密码。"
                + "想不出强密码可点下方“推荐强密码”"));
        final EditText etPw = input("密码（至少 8 位）", true);
        form.addView(etPw);
        final TextView tvPwStrength = text("", 13, C_TEXT2, false);
        form.addView(tvPwStrength);
        TextWatcher strengthWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                paintStrength(tvFamilyStrength,
                        etFamily.getText().toString().trim(), "家庭码");
                paintStrength(tvPwStrength,
                        etPw.getText().toString(), "密码");
            }
        };
        etFamily.addTextChangedListener(strengthWatcher);
        etPw.addTextChangedListener(strengthWatcher);
        final EditText etPw2 = input("再输入一次密码", true);
        form.addView(etPw2);
        form.addView(strongPasswordPanel(etPw, etPw2));
        ll.addView(form);

        Button save = button("保存并启动监控服务", C_PRIMARY, Color.WHITE);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String role = setupRoleControlled
                        ? Config.ROLE_CONTROLLED : Config.ROLE_CONTROL;
                String name = etName.getText().toString().trim();
                if (name.length() == 0 && setupRoleControlled) {
                    toast("请给这台设备起个名字，如：孩子的设备");
                    return;
                }
                if (name.length() == 0) name = "家长设备";
                String family = etFamily.getText().toString().trim();
                String pw = etPw.getText().toString();
                String pw2 = etPw2.getText().toString();
                if (family.length() < 8) {
                    toast("家庭码至少 8 位，建议点“随机生成家庭码”");
                    return;
                }
                if (Config.strengthScore(family) < 2) {
                    toast("家庭码太弱：请用更长、更随机的组合，"
                            + "或点“随机生成家庭码”");
                    return;
                }
                if (pw.length() < 8) { toast("密码至少 8 位"); return; }
                if (Config.strengthScore(pw) < 2) {
                    toast("密码太弱：请用 8 位以上、字母+数字混合，"
                            + "不要用 123456、生日等常见组合");
                    return;
                }
                if (!pw.equals(pw2)) { toast("两次密码不一致"); return; }
                Config.save(MainActivity.this, role, name, family, pw);
                try {
                    stopService(new Intent(MainActivity.this, GuardService.class));
                } catch (Exception ignored) {}
                GuardService.start(MainActivity.this);
                toast("已保存，监控服务已启动");
                currentPage = setupRoleControlled ? PAGE_STATUS : PAGE_MONITOR;
                showHome();
            }
        });
        ll.addView(save);
        ll.addView(caption("提示：被监控端保存后，还要到“权限”页逐项打开使用情况访问、"
                + "无障碍等权限，实时检测和远程关闭才能工作。"));
        setContentView(scroll(ll));
    }

    private String timeAgo(long ts) {
        long sec = Math.max(0, (System.currentTimeMillis() - ts) / 1000);
        if (sec < 60) return sec + " 秒前";
        if (sec < 3600) return (sec / 60) + " 分钟前";
        if (sec < 86400) return (sec / 3600) + " 小时前";
        return (sec / 86400) + " 天前";
    }

    /** Strength meter line: ■■■□□ 中等 + guidance when weak. */
    private void paintStrength(TextView tv, String value, String label) {
        if (value == null || value.length() == 0) {
            tv.setText("");
            return;
        }
        int score = Config.strengthScore(value);
        StringBuilder bars = new StringBuilder();
        for (int i = 0; i < 4; i++) bars.append(i < score ? "■" : "□");
        String hint = "";
        if (Config.isCommonPattern(value)) {
            hint = " · 这是常见弱组合，很容易被猜到";
        } else if (value.length() < 8) {
            hint = " · 至少 8 位";
        } else if (score < 3) {
            hint = " · 加长或混合大小写/数字/符号更安全";
        }
        tv.setText(label + "强度：" + bars + " "
                + Config.strengthLabel(score) + hint);
        tv.setTextColor(score <= 1 ? C_RED
                : score == 2 ? C_ORANGE : C_GREEN);
    }

    private LinearLayout roleCard(String title, String desc) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        c.setLayoutParams(lp);
        c.setClickable(true);
        c.addView(text(title, 17, C_TEXT, true));
        c.addView(text(desc, 13, C_TEXT2, false));
        return c;
    }

    private void paintRoleCard(LinearLayout c, boolean selected) {
        c.setBackground(pressable(selected ? C_PRIMARY_SOFT : C_CARD, 16,
                selected ? C_PRIMARY : C_BORDER, selected ? 2 : 1));
        c.setElevation(selected ? dp(2) : 0);
    }

    // ---------- control end: 监控 page ----------

    private View buildMonitorPage() {
        LinearLayout ll = column(1280);
        // v2.3 density pass: the monitor page is a glanceable status
        // board, so portrait uses tighter page padding and no large
        // connection pill. Status lives in the device tabs plus one
        // slim line under them; split-screen rows must be visible
        // without scrolling on a typical phone.
        if (!isWide()) ll.setPadding(dp(monitorSidePadDp()), dp(8),
                dp(monitorSidePadDp()), dp(16));

        // v3.3.1 layout order: comm-mode segmented control (global)
        // ABOVE device tabs; device tabs browser-style, selected
        // tab merges into the content sheet below (same C_CARD
        // background, no gap/divider), unselected tabs recessed.
        LinearLayout commSeg = new LinearLayout(this);
        commSeg.setOrientation(LinearLayout.HORIZONTAL);
        commSeg.setBackground(rounded(C_TAB_BG, 10, C_BORDER, 1));
        commSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        segLp.setMargins(0, dp(2), 0, dp(6));
        commSeg.setLayoutParams(segLp);
        final String[] segModes = {Config.TRANSPORT_LAN,
                Config.TRANSPORT_AUTO, Config.TRANSPORT_INTERNET};
        final String[] segLabels = {"局域网", "自动", "互联网"};
        commSegButtons = new Button[3];
        for (int i = 0; i < 3; i++) {
            final String mode = segModes[i];
            Button b = new Button(this);
            b.setText(segLabels[i]);
            b.setTextSize(13);
            b.setAllCaps(false);
            b.setMinHeight(dp(32));
            b.setMinWidth(0);
            b.setPadding(dp(4), 0, dp(4), 0);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    0, dp(32), 1f);
            blp.setMargins(dp(2), 0, dp(2), 0);
            b.setLayoutParams(blp);
            b.setContentDescription("通信方式：" + segLabels[i]);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (mode.equals(Config.transportMode(
                            MainActivity.this))) {
                        toast("已经是" + Config.transportModeLabel(
                                MainActivity.this));
                        return;
                    }
                    requireCommChangeAuth(new Runnable() {
                        @Override public void run() {
                            confirmTransportModeChange(mode, true);
                        }
                    });
                }
            });
            commSegButtons[i] = b;
            commSeg.addView(b);
        }
        paintCommSeg();
        ll.addView(commSeg);

        // Browser-style device tabs: strip has no track background;
        // tabs sit on the page background, selected tab is C_CARD
        // and overlaps the sheet's top border by 2dp so it merges.
        deviceSelector = new LinearLayout(this);
        deviceSelector.setOrientation(LinearLayout.HORIZONTAL);
        deviceSelector.setGravity(Gravity.BOTTOM);
        deviceSelector.setPadding(dp(6), 0, dp(6), 0);
        HorizontalScrollView selectorScroll = new HorizontalScrollView(this);
        selectorScroll.setHorizontalScrollBarEnabled(false);
        selectorScroll.setFillViewport(true);
        selectorScroll.addView(deviceSelector);
        LinearLayout.LayoutParams selLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        selLp.setMargins(0, 0, 0, 0);
        selectorScroll.setLayoutParams(selLp);
        ll.addView(selectorScroll);

        // Content sheet belonging to the selected tab.
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        // No stroke: a top border would draw a divider line under
        // the selected tab, breaking the fused tab+sheet look.
        sheet.setBackground(rounded(C_CARD, 16, 0, 0));
        sheet.setPadding(dp(10), dp(8), dp(10), dp(10));
        LinearLayout.LayoutParams sheetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sheetLp.setMargins(0, -dp(1), 0, 0);
        sheet.setLayoutParams(sheetLp);
        ll.addView(sheet);

        // Landscape: two columns inside the fused sheet — left
        // status + focused app + visible apps, right system
        // functions + functional blocks. Portrait: left==right==
        // sheet, same views stack in order. Tablet landscape is
        // max-width centered via column(1280).
        LinearLayout left, right;
        if (isWide()) {
            LinearLayout row = wideRow();
            left = wideColumn(1.1f, true);
            right = wideColumn(1f, false);
            row.addView(left);
            row.addView(right);
            sheet.addView(row);
        } else {
            left = sheet;
            right = sheet;
        }

        tvConn = text("", 13, C_TEXT2, false);
        tvConn.setSingleLine(true);
        tvConn.setEllipsize(TextUtils.TruncateAt.END);
        tvConn.setGravity(Gravity.CENTER);
        tvConn.setPadding(dp(8), dp(5), dp(8), dp(5));
        LinearLayout.LayoutParams connLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        connLp.setMargins(0, dp(2), 0, dp(2));
        tvConn.setLayoutParams(connLp);
        left.addView(tvConn);

        // Compact current-app card: name + package on one row, stats
        // as one inline line on portrait (2x2 chips only when wide).
        LinearLayout nowCard = card();
        nowCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout nowRow = new LinearLayout(this);
        nowRow.setOrientation(LinearLayout.HORIZONTAL);
        nowRow.setGravity(Gravity.CENTER_VERTICAL);
        ivAppIcon = appIconView("", null, 40);
        ivAppIconPkg = "";
        nowRow.addView(ivAppIcon);
        tvApp = text("等待设备上报…", 20, C_TEXT, true);
        tvApp.setSingleLine(true);
        tvApp.setEllipsize(TextUtils.TruncateAt.END);
        tvApp.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nowRow.addView(tvApp);
        tvPkg = text("", 13, C_TEXT2, false);
        tvPkg.setGravity(Gravity.END);
        tvPkg.setTypeface(Typeface.MONOSPACE);
        tvPkg.setSingleLine(true);
        tvPkg.setEllipsize(TextUtils.TruncateAt.END);
        tvPkg.setPadding(dp(8), 0, 0, 0);
        tvPkg.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Package name is engineering detail: hidden by default,
        // long-press app name copies it (v3.4.0).
        tvPkg.setVisibility(View.GONE);
        nowRow.addView(tvPkg);
        tvApp.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                String pkg = tvPkg.getText().toString();
                if (pkg.length() > 0) {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                    "package", pkg));
                    toast("已复制包名");
                }
                return true;
            }
        });
        nowCard.addView(nowRow);
        tvStats = text("已用 — · 屏幕 — · 电量 —", 13, C_TEXT2, false);
        tvStats.setGravity(Gravity.CENTER);
        tvStats.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        tvStats.setSingleLine(true);
        tvStats.setEllipsize(TextUtils.TruncateAt.END);
        tvStats.setPadding(0, dp(4), 0, 0);
        nowCard.addView(tvStats);
        // One-line stats in every orientation: landscape height is
        // scarce, key actions should fit without scrolling.
        chipDevice = chipDur = chipScreen = chipBattery = null;
        // Per-focused-app actions live on the app card itself
        // (right-aligned under the app name), separate level from
        // system functions （截图/发提醒） below.
        LinearLayout appActionRow = new LinearLayout(this);
        appActionRow.setOrientation(LinearLayout.HORIZONTAL);
        appActionRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        View appActionSpacer = new View(this);
        appActionSpacer.setLayoutParams(new LinearLayout.LayoutParams(
                0, dp(1), 1f));
        appActionRow.addView(appActionSpacer);
        appCloseButton = compactActionButton("关闭", C_RED,
                Color.WHITE, 0.8f);
        appCloseButton.setContentDescription("关闭当前应用");
        appCloseButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sendAction("close_current");
            }
        });
        appActionRow.addView(appCloseButton);
        appBlacklistButton = compactActionButton("加入黑名单",
                C_SURFACE, C_RED, 1f);
        appBlacklistButton.setContentDescription("加入黑名单");
        appBlacklistButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sendAction("blacklist_close");
            }
        });
        appActionRow.addView(appBlacklistButton);
        nowCard.addView(appActionRow);
        tvAppActionNote = text("系统应用不能关闭/拉黑", 13, C_TEXT2, false);
        tvAppActionNote.setGravity(Gravity.END);
        tvAppActionNote.setPadding(dp(4), dp(4), dp(4), 0);
        tvAppActionNote.setVisibility(View.GONE);
        nowCard.addView(tvAppActionNote);
        left.addView(nowCard);

        // No blue section title: visible-app rows speak for themselves.
        tvVisibleTitle = null;
        visibleList = new LinearLayout(this);
        visibleList.setOrientation(LinearLayout.VERTICAL);
        left.addView(visibleList);

        // v3.4.8: 截图/发提醒 are two separate function blocks.
        // Portrait: each a full-width long button in its own card,
        // stacked; the long-press hint lives inside the screenshot
        // button text, no hint line below. Wide/landscape: side by
        // side in one card to save height.
        screenshotButton = tintedActionButton("截图巡查（长按查看）",
                "camera", C_PRIMARY_SOFT, C_PRIMARY, 1f);
        screenshotButton.setContentDescription(
                "截图巡查，点按截图，长按查看最近截图");
        screenshotButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestScreenshot(); }
        });
        screenshotButton.setOnLongClickListener(
                new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        selectPage(PAGE_SHOT);
                        return true;
                    }
                });
        // 实时画面 sits beside 截图巡查 (same family: look at the
        // screen). Portrait: the two share the screenshot card row
        // so homepage height does not grow; landscape: three across.
        liveButton = tintedActionButton("实时画面", "eye",
                C_GREEN_SOFT, C_GREEN_TX, 1f);
        liveButton.setContentDescription(
                "实时画面，只在局域网可用，点按全屏看设备当前画面");
        liveButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openLiveView(); }
        });
        messageButton = tintedActionButton("发提醒", "chat",
                C_AMBER_SOFT, C_AMBER_TX, 1f);
        // v1.0.0: these long buttons carry the page's main
        // actions - larger bold text so type matches button size
        // (was 14sp in a 52dp button, looked empty).
        for (Button b : new Button[]{screenshotButton, liveButton,
                messageButton}) {
            b.setTextSize(17);
            b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            try {
                b.setAutoSizeTextTypeUniformWithConfiguration(
                        12, 17, 1,
                        android.util.TypedValue.COMPLEX_UNIT_SP);
            } catch (Exception ignored) {}
            b.setPadding(dp(8), dp(10), dp(8), dp(10));
            b.setMinHeight(dp(48));
        }
        messageButton.setContentDescription("发提醒");
        messageButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMessageDialog(); }
        });
        tvMessageStatus = text("", 13, C_TEXT2, false);
        tvMessageStatus.setPadding(dp(4), dp(6), dp(4), dp(2));
        tvMessageStatus.setVisibility(View.GONE);
        if (isWide()) {
            LinearLayout actions = card();
            actions.setPadding(dp(9), dp(8), dp(9), dp(8));
            LinearLayout actionRow = new LinearLayout(this);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            actionRow.setGravity(Gravity.CENTER_VERTICAL);
            actionRow.addView(screenshotButton);
            actionRow.addView(liveButton);
            actionRow.addView(messageButton);
            actions.addView(actionRow);
            actions.addView(tvMessageStatus);
            right.addView(actions);
        } else {
            // v1.1.1 portrait: 截图巡查（长按查看） full-width row
            // (half-width truncated the label on real devices even
            // with autosize); 实时画面 + 发提醒 half/half below.
            // Width audit at 360dp, fontScale 1.3: full row inner
            // ~316dp; label 9 glyphs at 17sp*1.3 bold ~200dp + icon
            // 20dp + padding 16dp fits with margin. Half buttons
            // ~152dp inner; 4 glyphs ~88dp + icon/padding fits.
            LinearLayout shotCard = card();
            shotCard.setPadding(dp(9), dp(8), dp(9), dp(8));
            LinearLayout.LayoutParams shotLp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            shotLp.setMargins(dp(3), dp(3), dp(3), dp(3));
            screenshotButton.setLayoutParams(shotLp);
            shotCard.addView(screenshotButton);
            LinearLayout halfRow = new LinearLayout(this);
            halfRow.setOrientation(LinearLayout.HORIZONTAL);
            halfRow.setGravity(Gravity.CENTER_VERTICAL);
            for (Button b : new Button[]{liveButton, messageButton}) {
                b.setMinHeight(dp(48));
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                b.setLayoutParams(lp);
                halfRow.addView(b);
            }
            shotCard.addView(halfRow);
            shotCard.addView(tvMessageStatus);
            right.addView(shotCard);
        }

        // v3.4.3: home switch rows (user request). No 今日简报
        // shortcut — bottom nav already has 简报. Two full rows:
        // 黑名单 (tap = manage list, right switch = intercept
        // master) and 白名单模式+白名单 integrated (tap = 管控页
        // whitelist/study management, right switch = study on/off,
        // sub-line shows whitelist count + state).
        LinearLayout homeCard = card();
        homeCard.setPadding(dp(9), dp(8), dp(9), dp(8));
        blHomeSub = text("", 13, C_TEXT2, false);
        blHomeSwitch = new Switch(this);
        tintToggle(blHomeSwitch);
        blHomeSwitch.setContentDescription("黑名单拦截开关");
        blHomeSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        if (homeSwitchSuppress) return;
                        final boolean target = on;
                        // Revert until 操作密码 passes (same gate as
                        // 黑名单管理页 master switch).
                        paintListQuickButtons();
                        requireOpPin(Config.SCOPE_BLACKLIST,
                                new Runnable() {
                            @Override public void run() {
                                toggleBlacklistMasterFromHome(target);
                            }
                        });
                    }
                });
        homeCard.addView(homeSwitchRow("ban", C_RED_TX, C_RED_SOFT,
                "黑名单模式", blHomeSub, blHomeSwitch,
                "黑名单管理，点按打开名单，右侧开关控制拦截",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        selectPage(PAGE_BLACKLIST);
                    }
                }));
        studyHomeSub = text("", 13, C_TEXT2, false);
        studyHomeSwitch = new Switch(this);
        tintToggle(studyHomeSwitch);
        studyHomeSwitch.setContentDescription("白名单模式开关");
        studyHomeSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        if (homeSwitchSuppress) return;
                        // Revert first; toggleStudyMode handles the
                        // empty-whitelist dialog + password gate, and
                        // paint refreshes from saved rules.
                        paintListQuickButtons();
                        toggleStudyMode(on);
                    }
                });
        LinearLayout studyRow = homeSwitchRow("book", C_GREEN_TX,
                C_GREEN_SOFT, "白名单模式", studyHomeSub,
                studyHomeSwitch,
                "白名单模式，点按去管控页设置，右侧开关控制白名单模式",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        selectPage(PAGE_RULES);
                    }
                });
        LinearLayout.LayoutParams studyLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        studyLp.setMargins(0, dp(8), 0, 0);
        studyRow.setLayoutParams(studyLp);
        homeCard.addView(studyRow);
        paintListQuickButtons();
        right.addView(homeCard);
        return scroll(ll);
    }

    // ---------- control end: 截图 page ----------

    private View buildShotPage() {
        LinearLayout ll = column(1200);
        ll.addView(sectionTitle("截图巡查"));
        ll.addView(caption("看设备当前画面，点图片全屏放大。需开启无障碍；"
                + "息屏或防截屏页面截不到，会提示原因。"));
        // Wide tablet: controls left, image right. Portrait: one card.
        LinearLayout controls = card();
        LinearLayout imageCard = card();
        tvShotDevice = text("当前设备：—", 15, C_TEXT, true);
        controls.addView(tvShotDevice);
        shotPageButton = button("截取当前画面", C_PRIMARY, Color.WHITE);
        shotPageButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestScreenshot(); }
        });
        controls.addView(shotPageButton);
        tvShotStatus = text("", 14, C_TEXT2, false);
        tvShotStatus.setPadding(0, dp(4), 0, dp(4));
        controls.addView(tvShotStatus);
        ivShot = new ImageView(this);
        ivShot.setAdjustViewBounds(true);
        ivShot.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ivShot.setBackground(rounded(C_INPUT_BG, 12, C_BORDER, 1));
        ivShot.setContentDescription("设备截图，点按全屏放大");
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        ivLp.setMargins(0, dp(8), 0, dp(8));
        ivShot.setLayoutParams(ivLp);
        ivShot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showScreenshotLarge(); }
        });
        tvShotMeta = caption("");
        saveShotButton = button("保存到相册", C_SURFACE, C_PRIMARY);
        saveShotButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveScreenshotToGallery(); }
        });
        deleteShotButton = button("删除截图", C_SURFACE, C_RED);
        deleteShotButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { deleteCurrentScreenshot(); }
        });
        if (isWide()) {
            controls.addView(tvShotMeta);
            controls.addView(saveShotButton);
            controls.addView(deleteShotButton);
            imageCard.addView(ivShot);
            LinearLayout row = wideRow();
            LinearLayout left = wideColumn(1f, true);
            LinearLayout right = wideColumn(1.4f, false);
            left.addView(controls);
            right.addView(imageCard);
            row.addView(left);
            row.addView(right);
            ll.addView(row);
        } else {
            controls.addView(ivShot);
            controls.addView(tvShotMeta);
            controls.addView(saveShotButton);
            controls.addView(deleteShotButton);
            ll.addView(controls);
        }
        ll.addView(caption("图片经加密通道回传，只保存在这台设备上；每台设备只保留最近一张，"
                + "默认 1 小时后自动删除（可在“设置”页改成看完即删/保留最近一张），"
                + "也可以点“删除截图”立即删掉。"));
        return scroll(ll);
    }

    // ---------- control end: 黑名单 page (v2.4 黑名单管理） ----------
    // Proactive management: pull the selected tablet's launchable app
    // list, tick apps into its blacklist, and flip a master switch
    // (off = list kept, enforcement lifted). Edits sync as a full set
    // (debounced) with an ack; offline edits persist and push on the
    // next connection. Each tablet has its own independent list.

    private View buildBlacklistPage() {
        LinearLayout ll = column(920);
        if (!isWide()) ll.setPadding(dp(monitorSidePadDp()), dp(8),
                dp(monitorSidePadDp()), dp(12));

        // Device switcher chips (same selection as the monitor tabs).
        blDeviceChips = new LinearLayout(this);
        blDeviceChips.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.addView(blDeviceChips);
        ll.addView(chipsScroll);

        // Master switch card.
        LinearLayout switchCard = card();
        switchCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        blLockStatus = text("", 13, C_TEXT2, true);
        blLockStatus.setPadding(0, 0, 0, dp(6));
        switchCard.addView(blLockStatus);
        LinearLayout switchRow = new LinearLayout(this);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout switchTexts = new LinearLayout(this);
        switchTexts.setOrientation(LinearLayout.VERTICAL);
        switchTexts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        switchTexts.addView(text("黑名单拦截", 16, C_TEXT, true));
        blSwitchSub = text("", 13, C_TEXT2, false);
        switchTexts.addView(blSwitchSub);
        switchRow.addView(switchTexts);
        blSwitch = new Switch(this);
        tintToggle(blSwitch);
        blSwitch.setContentDescription("黑名单拦截开关");
        blSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        if (blSuppressSwitch) return;
                        final boolean target = on;
                        // Revert until 操作密码 (if set) passes.
                        blSuppressSwitch = true;
                        blSwitch.setChecked(blEnabled);
                        blSuppressSwitch = false;
                        requireOpPin(Config.SCOPE_BLACKLIST, new Runnable() {
                            @Override public void run() {
                                blEnabled = target;
                                blDirty = true;
                                paintBlacklistHeader();
                                scheduleBlacklistSync();
                                toast(target
                                        ? "黑名单拦截已开启，名单内应用将被自动关闭"
                                        : "黑名单拦截已关闭，名单保留、暂时不拦截");
                            }
                        });
                    }
                });
        switchRow.addView(blSwitch);
        switchCard.addView(switchRow);
        blCount = text("", 13, C_TEXT2, false);
        blCount.setPadding(0, dp(4), 0, 0);
        switchCard.addView(blCount);
        blStatus = text("", 13, C_TEXT2, false);
        switchCard.addView(blStatus);
        ll.addView(switchCard);

        // Search + bulk actions.
        blSearch = input("搜索应用", false);
        armNoAutoFocus(blSearch);
        blSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s,
                    int a, int b, int c) {
                blQuery = s == null ? "" : s.toString().trim()
                        .toLowerCase(Locale.US);
                rebuildBlacklistRows(true);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        ll.addView(blSearch);
        LinearLayout blSysRow = new LinearLayout(this);
        blSysRow.setOrientation(LinearLayout.HORIZONTAL);
        blSysRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView blSysLabel = text("显示系统应用（默认只列安装的应用）",
                14, C_TEXT2, false);
        blSysLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        blSysRow.addView(blSysLabel);
        Switch blSysSwitch = new Switch(this);
        tintToggle(blSysSwitch);
        blSysSwitch.setChecked(blShowSystem);
        blSysSwitch.setContentDescription("显示系统应用");
        blSysSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        blShowSystem = on;
                        rebuildBlacklistRows(true);
                    }
                });
        blSysRow.addView(blSysSwitch);
        ll.addView(blSysRow);
        ll.addView(caption("桌面、系统界面（音量/通知）、输入法、"
                + "电话等系统必需组件始终允许，不会出现在名单里，"
                + "也不能拉黑。⭐常用应用排在最前，"
                + "长按应用可置顶/取消置顶。"));

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        Button selectAll = compactActionButton("全选", C_SURFACE, C_PRIMARY, 1f);
        selectAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmSelectAllBlacklist(); }
        });
        actionRow.addView(selectAll);
        Button clearSel = compactActionButton("清空选择", C_SURFACE, C_RED, 1f);
        clearSel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmClearBlacklist(); }
        });
        actionRow.addView(clearSel);
        blRefreshButton = compactActionButton("刷新列表", C_SURFACE, C_PRIMARY, 1f);
        blRefreshButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestAppList(true);
            }
        });
        actionRow.addView(blRefreshButton);
        ll.addView(actionRow);

        // App rows in their own fixed window (page itself never grows).
        ScrollView listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(true);
        listScroll.setScrollbarFadingEnabled(false);
        listScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        listScroll.setBackground(rounded(C_BG, 12, C_BORDER, 1));
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.setMargins(0, dp(6), 0, 0);
        listScroll.setLayoutParams(listLp);
        blList = new LinearLayout(this);
        blList.setOrientation(LinearLayout.VERTICAL);
        blList.setPadding(dp(8), dp(6), dp(14), dp(6));
        listScroll.addView(blList);
        ll.addView(listScroll);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(C_BG);
        wrap.addView(ll);
        return wrap;
    }

    /** Refresh header + rows; called by the 1s ticker while visible. */
    private void updateBlacklistPage() {
        if (blList == null) return;
        String deviceId = resolvedSelectedDeviceId();
        rebuildBlacklistChips(deviceId);
        // Load (or reload) the cached app list for the selected device.
        String cached = deviceId.length() == 0
                ? null : Config.appListCache(this, deviceId);
        long cacheTs = 0;
        boolean cachePending = false;
        if (cached != null) {
            try {
                JSONObject c = new JSONObject(cached);
                cacheTs = c.optLong("ts", 0);
                cachePending = c.optBoolean("pending", false);
            } catch (Exception ignored) {}
        }
        boolean deviceChanged = !deviceId.equals(blLoadedDeviceId);
        if (deviceChanged || (!blDirty && cacheTs != blLoadedCacheTs)) {
            loadBlacklistCache(deviceId, cached);
        } else if (blDirty && cacheTs != blLoadedCacheTs
                && cached != null) {
            // Local edits not yet acked: do not reload over them,
            // but merge in anything newer from the device/cache
            // (e.g. an app just added from the monitor page) and
            // take the fresher app list (v3.4.2).
            try {
                JSONObject c = new JSONObject(cached);
                JSONArray apps = c.optJSONArray("apps");
                if (apps != null && apps.length() > 0) blApps = apps;
                JSONArray bl = c.optJSONArray("blacklist");
                if (bl != null) {
                    for (int i = 0; i < bl.length(); i++) {
                        String pkg = bl.optString(i, "");
                        if (pkg.length() > 0
                                && !isKnownProtectedPackage(pkg)) {
                            blSelected.add(pkg);
                        }
                    }
                }
                blLoadedCacheTs = cacheTs;
                blListSignature = "";
            } catch (Exception ignored) {}
        }
        // v3.4.1: auto-refresh on open when the cache is stale
        // (>60s) or missing, so newly installed apps appear without
        // hunting for the refresh button. Throttled to once/20s.
        if (deviceId.length() > 0
                && (cached == null
                        || System.currentTimeMillis() - cacheTs > 60000)
                && System.currentTimeMillis() - blRequestSentAt > 20000) {
            requestAppList(false);
        }
        // Sync ack arrived (pending cleared by the service).
        if (blDirty && !cachePending && blSyncSentAt > 0
                && cacheTs >= blLoadedCacheTs) {
            // Only trust it once the cache reflects a synced state.
            try {
                JSONObject c = cached == null ? null : new JSONObject(cached);
                if (c != null && c.optLong("syncedTs", 0) >= blSyncSentAt) {
                    blDirty = false;
                    blSyncSentAt = 0;
                    toast("黑名单已同步到设备");
                }
            } catch (Exception ignored) {}
        }
        // Sync taking too long while the tablet looks online: tell the
        // parent and re-push (idempotent full set).
        if (blDirty && blSyncSentAt > 0
                && System.currentTimeMillis() - blSyncSentAt > 20000) {
            JSONObject entry = selectedDeviceEntry();
            boolean online = entry != null && System.currentTimeMillis()
                    - entry.optLong("last_seen", 0) <= 60000;
            if (online) {
                toast("黑名单同步超时，正在重试（设备可能版本太旧，请更新被监控端）");
                syncBlacklistNow();
            }
        }
        paintBlacklistHeader();
        rebuildBlacklistRows(false);
    }

    private void loadBlacklistCache(String deviceId, String cached) {
        blLoadedDeviceId = deviceId;
        blApps = new JSONArray();
        blSelected.clear();
        blEnabled = true;
        blLoadedCacheTs = 0;
        blDirty = false;
        blSyncSentAt = 0;
        blListSignature = "";
        if (cached != null) {
            try {
                JSONObject c = new JSONObject(cached);
                blLoadedCacheTs = c.optLong("ts", 0);
                JSONArray apps = c.optJSONArray("apps");
                if (apps != null) blApps = apps;
                JSONArray bl = c.optJSONArray("blacklist");
                if (bl != null) {
                    for (int i = 0; i < bl.length(); i++) {
                        String p = bl.optString(i, "");
                        if (p.length() > 0
                                && !isKnownProtectedPackage(p)) {
                            blSelected.add(p);
                        }
                    }
                }
                blEnabled = c.optBoolean("enabled", true);
                blDirty = c.optBoolean("pending", false);
            } catch (Exception ignored) {}
        } else {
            // No app list yet: fall back to the state report's switch.
            JSONObject entry = selectedDeviceEntry();
            JSONObject st = entry == null ? null : entry.optJSONObject("state");
            if (st != null && st.has("blacklistEnabled")) {
                blEnabled = st.optBoolean("blacklistEnabled", true);
            }
        }
    }

    private void rebuildBlacklistChips(final String selectedId) {
        if (blDeviceChips == null) return;
        JSONObject devices = knownDevices();
        StringBuilder sig = new StringBuilder(selectedId);
        java.util.List<String> ids = new ArrayList<String>();
        java.util.Iterator<String> keys = devices.keys();
        while (keys.hasNext()) ids.add(keys.next());
        java.util.Collections.sort(ids);
        long now = System.currentTimeMillis();
        for (String id : ids) {
            JSONObject e = devices.optJSONObject(id);
            sig.append('|').append(id).append(':')
                    .append(e == null ? "" : e.optString("name", ""))
                    .append(':').append(e != null
                            && now - e.optLong("last_seen", 0) <= 60000 ? 1 : 0);
        }
        if (sig.toString().equals(blDeviceChips.getTag())) return;
        blDeviceChips.setTag(sig.toString());
        blDeviceChips.removeAllViews();
        if (ids.isEmpty()) {
            blDeviceChips.addView(text("暂无设备，等设备上报后出现在这里",
                    13, C_TEXT2, false));
            return;
        }
        for (final String id : ids) {
            JSONObject e = devices.optJSONObject(id);
            if (e == null) continue;
            boolean selected = id.equals(selectedId);
            boolean online = now - e.optLong("last_seen", 0) <= 60000;
            Button chip = smallButton(
                    (online ? "● " : "○ ") + e.optString("name", "设备"),
                    selected ? C_PRIMARY : C_CARD,
                    selected ? Color.WHITE : C_TEXT);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Config.setSelectedDeviceId(MainActivity.this, id);
                    lastSelectorKey = "";
                    lastVisibleJson = "";
                    updateBlacklistPage();
                }
            });
            blDeviceChips.addView(chip);
        }
    }

    private void paintBlacklistHeader() {
        if (blSwitch == null) return;
        if (blLockStatus != null) {
            if (!Config.opPinScope(this, Config.SCOPE_BLACKLIST)) {
                blLockStatus.setText("🚫 黑名单保护已关闭（在“设置→操作密码"
                        + "保护范围”可重新开启，建议开启）");
                blLockStatus.setTextColor(C_ORANGE);
            } else if (categoryUnlocked(Config.SCOPE_BLACKLIST)) {
                blLockStatus.setText("👀 查看免密；修改黑名单时需输操作密码");
                blLockStatus.setTextColor(C_GREEN);
            } else if (!Config.opPinEnabled(this)) {
                blLockStatus.setText("🚫 未设置操作密码：修改黑名单需先输"
                        + "主密码（建议在设置里开启操作密码）");
                blLockStatus.setTextColor(C_RED);
            } else {
                blLockStatus.setText("👀 查看免密；修改黑名单时需输操作密码");
                blLockStatus.setTextColor(C_RED);
            }
        }
        JSONObject entry = selectedDeviceEntry();
        String name = entry == null ? "—" : entry.optString("name", "设备");
        blSuppressSwitch = true;
        blSwitch.setChecked(blEnabled);
        blSuppressSwitch = false;
        blSwitch.setEnabled(entry != null);
        blSwitchSub.setText(blEnabled
                ? "开启中：名单内应用一打开就自动关闭并提醒（「" + name + "」）"
                : "已关闭：名单保留，暂时不拦截（「" + name + "」）");
        int overlap = listOverlapPkgs(
                blLoadedDeviceId.length() > 0
                        ? blLoadedDeviceId
                        : resolvedSelectedDeviceId()).size();
        blCount.setText("已拉黑 " + blSelected.size() + " 个应用"
                + (blApps.length() > 0 ? " · 共 " + blApps.length() + " 个应用" : "")
                + (overlap > 0
                        ? " · ⚠ " + overlap + " 个与白名单冲突，点带⚠的应用处理"
                        : ""));
        blCount.setTextColor(overlap > 0 ? C_ORANGE : C_TEXT2);
        String status;
        if (entry == null) {
            status = "还没有设备上报，先等设备出现在监控页";
        } else if (blApps.length() == 0) {
            status = blRequestSentAt > 0
                    ? "正在向「" + name + "」获取应用列表…"
                    : "点“刷新列表”获取「" + name + "」的应用列表";
        } else if (blDirty) {
            boolean online = System.currentTimeMillis()
                    - entry.optLong("last_seen", 0) <= 60000;
            status = online ? "同步中…（改动会自动同步到设备）"
                    : "设备当前离线，改动已保存，上线后自动同步";
        } else {
            String when = blLoadedCacheTs > 0
                    ? new SimpleDateFormat("HH:mm", Locale.CHINA)
                            .format(new Date(blLoadedCacheTs)) : "—";
            status = "列表更新于 " + when + " · 勾选即拉黑，取消勾选即解除";
        }
        blStatus.setText(status);
        if (blRefreshButton != null) {
            boolean fetching = blRequestSentAt > 0
                    && System.currentTimeMillis() - blRequestSentAt < 20000
                    && blApps.length() == 0;
            blRefreshButton.setText(fetching ? "获取中…" : "刷新列表");
        }
    }

    private void rebuildBlacklistRows(boolean force) {
        if (blList == null) return;
        StringBuilder sig = new StringBuilder();
        sig.append(blLoadedDeviceId).append('|').append(blQuery)
                .append(blShowSystem ? "|sys" : "")
                .append('|').append(blApps.length())
                .append('|').append(blLoadedCacheTs);
        java.util.List<String> sel = new ArrayList<String>(blSelected);
        java.util.Collections.sort(sel);
        for (String p : sel) sig.append('|').append(p);
        java.util.List<String> wlSig = new ArrayList<String>(
                whitelistSet(blLoadedDeviceId));
        java.util.Collections.sort(wlSig);
        for (String p : wlSig) sig.append("|w:").append(p);
        for (String p : commonApps(blLoadedDeviceId)) {
            sig.append("|f:").append(p);
        }
        if (!force && sig.toString().equals(blListSignature)) return;
        blListSignature = sig.toString();
        blList.removeAllViews();
        if (blApps.length() == 0 && blSelected.isEmpty()) {
            TextView empty = text("还没有应用列表。确认设备在线，点“刷新列表”再试。",
                    13, C_TEXT2, false);
            empty.setPadding(dp(8), dp(12), dp(8), dp(12));
            blList.addView(empty);
            return;
        }
        final java.util.List<String> common =
                commonApps(blLoadedDeviceId);
        java.util.List<JSONObject> rows = new ArrayList<JSONObject>();
        for (int i = 0; i < blApps.length(); i++) {
            JSONObject o = blApps.optJSONObject(i);
            if (o == null) continue;
            // Protected system apps are not offered for blacklisting.
            if (o.optInt("x", 0) == 1
                    || isKnownProtectedPackage(o.optString("p", ""))) {
                blSelected.remove(o.optString("p", ""));
                continue;
            }
            // v3.4.0: system apps hidden unless toggled on
            // (already-blacklisted ones stay visible to unblock).
            if (!blShowSystem && o.optInt("s", 0) == 1
                    && !blSelected.contains(o.optString("p", ""))
                    && !common.contains(o.optString("p", ""))) {
                continue;
            }
            if (blQuery.length() > 0 && !appMatches(
                    o.optString("l", ""), o.optString("p", ""),
                    blQuery)) continue;
            rows.add(o);
        }
        // Blacklisted apps missing from the app list (stale cache,
        // just added from the monitor page, or filtered out) must
        // still show, checked, so they can be seen and unblocked
        // (v3.4.2). Protected packages never show.
        {
            java.util.Set<String> inApps = new HashSet<String>();
            for (int i = 0; i < blApps.length(); i++) {
                JSONObject o = blApps.optJSONObject(i);
                if (o != null) inApps.add(o.optString("p", ""));
            }
            java.util.Set<String> synthetic =
                    new java.util.HashSet<String>(blSelected);
            synthetic.addAll(common);
            for (String pkg : synthetic) {
                if (inApps.contains(pkg)
                        || isKnownProtectedPackage(pkg)) continue;
                String label = appLabelFromCache(pkg);
                if (blQuery.length() > 0
                        && !appMatches(label, pkg, blQuery)) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("p", pkg);
                    o.put("l", label);
                    o.put("s", 0);
                    o.put("x", 0);
                    rows.add(o);
                } catch (Exception ignored) {}
            }
        }
        java.util.Collections.sort(rows, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                boolean ba = blSelected.contains(a.optString("p", ""));
                boolean bb = blSelected.contains(b.optString("p", ""));
                if (ba != bb) return ba ? -1 : 1;
                int xa = a.optInt("x", 0), xb = b.optInt("x", 0);
                if (xa != xb) return xa - xb;
                int sa = a.optInt("s", 0), sb = b.optInt("s", 0);
                if (sa != sb) return sa - sb;
                return a.optString("l", "").compareTo(b.optString("l", ""));
            }
        });
        if (rows.isEmpty()) {
            TextView empty = text("没有匹配“" + blQuery + "”的应用",
                    13, C_TEXT2, false);
            empty.setPadding(dp(8), dp(12), dp(8), dp(12));
            blList.addView(empty);
            return;
        }
        // 常用 section first (pinned/recent/listed order), then
        // 全部应用 without repeating the common ones.
        java.util.List<JSONObject> commonRows =
                new ArrayList<JSONObject>();
        java.util.List<JSONObject> restRows =
                new ArrayList<JSONObject>();
        for (String pkg : common) {
            for (JSONObject o : rows) {
                if (pkg.equals(o.optString("p", ""))) {
                    commonRows.add(o);
                    break;
                }
            }
        }
        for (JSONObject o : rows) {
            if (!commonRows.contains(o)) restRows.add(o);
        }
        java.util.List<JSONObject> displayRows =
                new ArrayList<JSONObject>(commonRows);
        displayRows.addAll(restRows);
        final int commonCount = commonRows.size();
        for (int rowIdx = 0; rowIdx < displayRows.size(); rowIdx++) {
            JSONObject o = displayRows.get(rowIdx);
            if (rowIdx == 0 && commonCount > 0) {
                TextView h = text("⭐ 常用应用（长按应用可置顶/取消置顶）",
                        13, C_TEXT2, true);
                h.setPadding(dp(4), dp(8), dp(4), dp(2));
                blList.addView(h);
            }
            if (rowIdx == commonCount && commonCount > 0
                    && !restRows.isEmpty()) {
                TextView h = text("全部应用", 13, C_TEXT2, true);
                h.setPadding(dp(4), dp(10), dp(4), dp(2));
                blList.addView(h);
            }
            final String pkg = o.optString("p", "");
            String label = o.optString("l", pkg);
            boolean system = o.optInt("s", 0) == 1;
            boolean protectedPkg = o.optInt("x", 0) == 1;
            boolean checked = blSelected.contains(pkg);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(rounded(
                    checked ? C_RED_SOFT : C_CARD, 12,
                    checked ? C_ORANGE : C_BORDER, checked ? 2 : 1));
            row.setPadding(dp(10), dp(7), dp(10), dp(7));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.setMargins(0, dp(3), 0, dp(3));
            row.setLayoutParams(rowLp);

            CheckBox cb = new CheckBox(this);
            tintToggle(cb);
            cb.setChecked(checked);
            cb.setEnabled(!protectedPkg);
            cb.setContentDescription("拉黑" + label);
            row.addView(cb);
            row.addView(appIconView(pkg, o.optString("i", ""), 32));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView labelTv = text(label
                    + (isPinnedApp(blLoadedDeviceId, pkg)
                            ? " 📌" : ""), 15,
                    protectedPkg ? C_TEXT2 : C_TEXT, checked);
            labelTv.setSingleLine(true);
            labelTv.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(labelTv);
            boolean inWhitelist = whitelistSet(blLoadedDeviceId)
                    .contains(pkg);
            if (inWhitelist) {
                texts.addView(text(checked
                        ? "⚠冲突：也在白名单 · 点按处理"
                        : "在白名单里 · 勾选将移到黑名单",
                        13, C_ORANGE, true));
            } else if (system || checked) {
                texts.addView(text(checked ? "已加入黑名单" : "系统应用",
                        13, checked ? C_AMBER_TX : C_TEXT2, false));
            }
            row.addView(texts);

            if (!protectedPkg) {
                final String rowLabel = label;
                final boolean rowInWhitelist = inWhitelist;
                View.OnClickListener toggle = new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        // Undo the checkbox's own visual toggle until
                        // 操作密码 passes (cancel must not look applied).
                        if (v instanceof CheckBox) {
                            ((CheckBox) v).setChecked(
                                    blSelected.contains(pkg));
                        }
                        if (blSelected.contains(pkg) && rowInWhitelist) {
                            // Pre-existing overlap: resolve either way.
                            showStyled(new AlertDialog.Builder(
                                    MainActivity.this)
                                    .setTitle("名单冲突")
                                    .setMessage("「" + rowLabel
                                            + "」同时在黑名单和白名单里，"
                                            + "现在按黑名单拦截。保留哪边？")
                                    .setPositiveButton("保留黑名单",
                                            new DialogInterface
                                                    .OnClickListener() {
                                        @Override public void onClick(
                                                DialogInterface d, int w) {
                                            requireOpPin(Config.SCOPE_RULES,
                                                    new Runnable() {
                                                @Override public void run() {
                                                    recordFavToggle(
                                                            blLoadedDeviceId, pkg);
                                                    applyWhitelistRemoval(
                                                            blLoadedDeviceId,
                                                            java.util.Collections
                                                                    .singleton(pkg),
                                                            "保留黑名单，移出白名单："
                                                                    + rowLabel);
                                                    rebuildBlacklistRows(true);
                                                    paintListQuickButtons();
                                                    toast("已移出白名单，保留黑名单");
                                                }
                                            });
                                        }
                                    })
                                    .setNeutralButton("移出黑名单",
                                            new DialogInterface
                                                    .OnClickListener() {
                                        @Override public void onClick(
                                                DialogInterface d, int w) {
                                            requireOpPin(
                                                    Config.SCOPE_BLACKLIST,
                                                    new Runnable() {
                                                @Override public void run() {
                                                    blSelected.remove(pkg);
                                                    recordFavToggle(
                                                            blLoadedDeviceId, pkg);
                                                    blDirty = true;
                                                    paintBlacklistHeader();
                                                    rebuildBlacklistRows(true);
                                                    scheduleBlacklistSync();
                                                    toast("已移出黑名单，保留白名单");
                                                }
                                            });
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .create(), C_PRIMARY);
                            return;
                        }
                        if (!blSelected.contains(pkg) && rowInWhitelist) {
                            // Move prompt; cancel = checkbox reverts.
                            showStyled(new AlertDialog.Builder(
                                    MainActivity.this)
                                    .setTitle("移到黑名单？")
                                    .setMessage("「" + rowLabel
                                            + "」现在在白名单里。移到黑名单后"
                                            + "会同时从白名单移除，同一应用"
                                            + "只能留一边。")
                                    .setPositiveButton("移到黑名单",
                                            new DialogInterface
                                                    .OnClickListener() {
                                        @Override public void onClick(
                                                DialogInterface d, int w) {
                                            requireOpPin(Config.SCOPE_RULES,
                                                    new Runnable() {
                                                @Override public void run() {
                                                    requireOpPin(
                                                            Config.SCOPE_BLACKLIST,
                                                            new Runnable() {
                                                        @Override public void
                                                                run() {
                                                            blSelected.add(pkg);
                                                            recordFavToggle(
                                                                    blLoadedDeviceId, pkg);
                                                            blDirty = true;
                                                            applyWhitelistRemoval(
                                                                    blLoadedDeviceId,
                                                                    java.util.Collections
                                                                            .singleton(pkg),
                                                                    "移到黑名单，移出白名单："
                                                                            + rowLabel);
                                                            paintBlacklistHeader();
                                                            rebuildBlacklistRows(true);
                                                            scheduleBlacklistSync();
                                                            paintListQuickButtons();
                                                            toast("已移到黑名单");
                                                        }
                                                    });
                                                }
                                            });
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .create(), C_RED);
                            return;
                        }
                        requireOpPin(Config.SCOPE_BLACKLIST, new Runnable() {
                            @Override public void run() {
                                if (blSelected.contains(pkg)) {
                                    blSelected.remove(pkg);
                                } else blSelected.add(pkg);
                                recordFavToggle(blLoadedDeviceId, pkg);
                                blDirty = true;
                                paintBlacklistHeader();
                                rebuildBlacklistRows(true);
                                scheduleBlacklistSync();
                            }
                        });
                    }
                };
                row.setClickable(true);
                row.setOnClickListener(toggle);
                cb.setOnClickListener(toggle);
                row.setOnLongClickListener(
                        new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        boolean pinned = togglePinnedApp(
                                blLoadedDeviceId, pkg);
                        toast(pinned
                                ? "已置顶到常用应用：" + rowLabel
                                : "已取消置顶：" + rowLabel);
                        rebuildBlacklistRows(true);
                        return true;
                    }
                });
            }
            blList.addView(row);
        }
    }

    private void requestAppList(boolean manual) {
        String deviceId = resolvedSelectedDeviceId();
        JSONObject entry = selectedDeviceEntry();
        if (deviceId.length() == 0 || entry == null) {
            if (manual) toast("还没有设备上报，先等设备出现在监控页");
            return;
        }
        blRequestSentAt = System.currentTimeMillis();
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("action", "app_list_request");
            cmd.put("targetDeviceId", deviceId);
            cmd.put("requestId", UUID.randomUUID().toString());
            cmd.put("ts", System.currentTimeMillis());
            GuardService.sendCommand(this, cmd);
            if (manual) {
                toast("已向「" + entry.optString("name", "设备")
                        + "」请求应用列表");
            }
        } catch (Exception ignored) {}
        paintBlacklistHeader();
    }

    private void confirmSelectAllBlacklist() {
        requireOpPin(Config.SCOPE_BLACKLIST, new Runnable() {
            @Override public void run() { confirmSelectAllBlacklistInner(); }
        });
    }

    private void confirmSelectAllBlacklistInner() {
        int count = 0;
        for (int i = 0; i < blApps.length(); i++) {
            JSONObject o = blApps.optJSONObject(i);
            if (o != null && o.optInt("x", 0) == 0) count++;
        }
        if (count == 0) { toast("暂无可拉黑的应用，先刷新列表"); return; }
        final java.util.Set<String> conflicts =
                new java.util.HashSet<String>();
        {
            java.util.Set<String> wl = whitelistSet(blLoadedDeviceId);
            for (int i = 0; i < blApps.length(); i++) {
                JSONObject o = blApps.optJSONObject(i);
                if (o != null && o.optInt("x", 0) == 0
                        && wl.contains(o.optString("p", ""))) {
                    conflicts.add(o.optString("p", ""));
                }
            }
        }
        showStyled(new AlertDialog.Builder(this)
                .setTitle("全选拉黑？")
                .setMessage("将把列表中 " + count + " 个应用全部加入黑名单"
                        + (blEnabled ? "，拦截开启时它们一打开就会被关闭。"
                                : "（拦截开关当前关闭，开启后才会拦截）。")
                        + (conflicts.isEmpty() ? ""
                                : "其中 " + conflicts.size()
                                        + " 个在白名单里，会同时从白名单移除。"))
                .setPositiveButton("全选", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final Runnable applyAll = new Runnable() {
                            @Override public void run() {
                                for (int i = 0; i < blApps.length(); i++) {
                                    JSONObject o = blApps.optJSONObject(i);
                                    if (o != null && o.optInt("x", 0) == 0) {
                                        blSelected.add(
                                                o.optString("p", ""));
                                    }
                                }
                                if (!conflicts.isEmpty()) {
                                    applyWhitelistRemoval(
                                            blLoadedDeviceId, conflicts,
                                            "全选拉黑，移出白名单 "
                                                    + conflicts.size()
                                                    + " 个应用");
                                }
                                blDirty = true;
                                paintBlacklistHeader();
                                rebuildBlacklistRows(true);
                                scheduleBlacklistSync();
                                paintListQuickButtons();
                            }
                        };
                        if (conflicts.isEmpty()) applyAll.run();
                        else requireOpPin(Config.SCOPE_RULES, applyAll);
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_BLACK_BTN);
    }

    private void confirmClearBlacklist() {
        requireOpPin(Config.SCOPE_BLACKLIST, new Runnable() {
            @Override public void run() { confirmClearBlacklistInner(); }
        });
    }

    private void confirmClearBlacklistInner() {
        if (blSelected.isEmpty()) { toast("黑名单已经是空的"); return; }
        showStyled(new AlertDialog.Builder(this)
                .setTitle("清空黑名单列表？")
                .setMessage("将移除全部 " + blSelected.size()
                        + " 个已拉黑应用（拦截开关状态不变）。"
                        + "之后想再拉黑需要重新勾选。")
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        blSelected.clear();
                        blDirty = true;
                        paintBlacklistHeader();
                        rebuildBlacklistRows(true);
                        scheduleBlacklistSync();
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_RED);
    }

    /** Debounce edits, then push the full set + switch to the tablet. */
    private void scheduleBlacklistSync() {
        handler.removeCallbacks(blSyncRunnable);
        handler.postDelayed(blSyncRunnable, 600);
    }

    private void syncBlacklistNow() {
        String deviceId = blLoadedDeviceId.length() > 0
                ? blLoadedDeviceId : resolvedSelectedDeviceId();
        if (deviceId.length() == 0) return;
        long now = System.currentTimeMillis();
        blSyncSentAt = now;
        try {
            JSONArray packages = new JSONArray();
            for (String p : blSelected) packages.put(p);
            // Persist the pending edit first: if the tablet or phone is
            // offline it is pushed on the next connection (service
            // flush), and the cache keeps the parent's selection.
            JSONObject all = new JSONObject(
                    Config.pendingBlacklistSyncs(this));
            JSONObject pending = new JSONObject();
            pending.put("enabled", blEnabled);
            pending.put("packages", packages);
            pending.put("ts", now);
            all.put(deviceId, pending);
            Config.setPendingBlacklistSyncs(this, all.toString());
            JSONObject cache = new JSONObject();
            cache.put("ts", blLoadedCacheTs > 0 ? blLoadedCacheTs : now);
            cache.put("apps", blApps);
            cache.put("blacklist", packages);
            cache.put("enabled", blEnabled);
            cache.put("pending", true);
            Config.setAppListCache(this, deviceId, cache.toString());

            JSONObject cmd = new JSONObject();
            cmd.put("action", "blacklist_sync");
            cmd.put("targetDeviceId", deviceId);
            cmd.put("requestId", UUID.randomUUID().toString());
            cmd.put("enabled", blEnabled);
            cmd.put("packages", packages);
            cmd.put("syncTs", now);
            cmd.put("ts", now);
            GuardService.sendCommand(this, cmd);
        } catch (Exception ignored) {}
        paintBlacklistHeader();
    }

    // ---------- control end: 日志 page ----------

    // ---------- v3.0 管控 / 简报 pages ----------

    private interface RulesEdit {
        void edit(JSONObject rules) throws Exception;
    }

    private interface SetDone {
        void done(java.util.Set<String> set);
    }

    private JSONObject selectedState() {
        JSONObject entry = selectedDeviceEntry();
        return entry == null ? null : entry.optJSONObject("state");
    }

    private String selectedDeviceName() {
        JSONObject entry = selectedDeviceEntry();
        return entry == null ? "设备" : entry.optString("name", "设备");
    }

    private void paintStudyQuick() {
        if (studyQuickSwitch == null || studyQuickText == null) return;
        String id = resolvedSelectedDeviceId();
        boolean on = id.length() > 0 && Rules.get(this, id)
                .optBoolean("studyOn", false);
        JSONObject state = selectedState();
        boolean applied = state != null
                && state.optBoolean("studyOn", false) == on;
        studyQuickSuppress = true;
        studyQuickSwitch.setChecked(on);
        studyQuickSuppress = false;
        studyQuickText.setText("📚 白名单模式"
                + (on && !applied ? "（同步中）" : ""));
        studyQuickText.setTextColor(on ? C_GREEN_TX : C_TEXT2);
        studyQuickText.setTypeface(on
                ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        try {
            int[][] states = {{android.R.attr.state_checked}, {}};
            studyQuickSwitch.setThumbTintList(
                    new android.content.res.ColorStateList(states,
                            new int[]{C_GREEN, C_TEXT2}));
            studyQuickSwitch.setTrackTintList(
                    new android.content.res.ColorStateList(states,
                            new int[]{C_GREEN_SOFT, C_BORDER}));
        } catch (Exception ignored) {}
    }

    /** Paint comm segmented control selected state (v3.3.1). */
    private void paintCommSeg() {
        if (commSegButtons == null) return;
        String[] modes = {Config.TRANSPORT_LAN, Config.TRANSPORT_AUTO,
                Config.TRANSPORT_INTERNET};
        String cur = Config.transportMode(this);
        for (int i = 0; i < 3; i++) {
            Button b = commSegButtons[i];
            if (b == null) continue;
            boolean sel = modes[i].equals(cur);
            String[] labels = {"局域网", "自动", "互联网"};
            // Radio-style indicator: green lit dot when selected.
            b.setText((sel ? "🟢 " : "○ ") + labels[i]);
            b.setBackground(pressable(sel ? C_PRIMARY_SOFT : C_TAB_BG, 8,
                    sel ? C_PRIMARY_SOFT : C_TAB_BG, 0));
            b.setTextColor(sel ? C_PRIMARY : C_TEXT2);
            b.setTypeface(sel ? Typeface.DEFAULT_BOLD
                    : Typeface.DEFAULT);
        }
    }

    /** Black/whitelist counts on the 2x2 grid buttons. */

    /** Critical system packages that must never be closed/blacklisted
     *  (control-side mirror of GuardService.isProtectedPackage, so old
     *  peers that don't report pkgProtected are still guarded). */
    static boolean isKnownProtectedPackage(String pkg) {
        // Mirror of GuardService.isKnownEssentialPackage: desktop,
        // SystemUI (volume/notifications), IME, Settings, permission
        // controller, phone/dialer, installer etc. are always
        // allowed and are never offered for black/white lists.
        return GuardService.isKnownEssentialPackage(pkg);
    }

    /** 关闭/拉黑 only for regular apps; system apps get an explanation. */
    private void paintAppActionButtons(boolean show, boolean protectedPkg) {
        if (appCloseButton != null) {
            appCloseButton.setVisibility(
                    show && !protectedPkg ? View.VISIBLE : View.GONE);
        }
        if (appBlacklistButton != null) {
            appBlacklistButton.setVisibility(
                    show && !protectedPkg ? View.VISIBLE : View.GONE);
        }
        if (tvAppActionNote != null) {
            tvAppActionNote.setVisibility(
                    show && protectedPkg ? View.VISIBLE : View.GONE);
        }
    }

    /** One full-width home row (v3.4.3): icon + title/sub (tap
     *  opens management) + chevron + green switch on the right.
     *  Switch consumes its own taps, row tap never toggles. */
    private LinearLayout homeSwitchRow(String icon, int iconColor,
            int softBg, String title, TextView sub, Switch sw,
            String desc, View.OnClickListener rowClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(pressable(softBg, 12, softBg, 0));
        row.setPadding(dp(12), dp(8), dp(8), dp(8));
        row.setMinimumHeight(dp(60));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(desc);
        row.setOnClickListener(rowClick);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(Icons.drawable(this, icon, iconColor, 22));
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(
                dp(32), ViewGroup.LayoutParams.WRAP_CONTENT);
        iv.setLayoutParams(ivLp);
        row.addView(iv);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = text(title, 16, C_TEXT, true);
        t.setSingleLine(true);
        texts.addView(t);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(sub);
        row.addView(texts);
        TextView chev = text("›", 20, C_TEXT2, false);
        chev.setPadding(dp(2), 0, dp(2), 0);
        row.addView(chev);
        sw.setMinimumHeight(dp(48));
        row.addView(sw);
        return row;
    }

    /** Home 黑名单 master toggle: same sync path as 黑名单管理页.
     *  Needs the cached list first — pushing an empty package set
     *  would wipe the device blacklist, so without cache we guide
     *  to the management page instead of guessing. */
    private void toggleBlacklistMasterFromHome(boolean target) {
        String id = resolvedSelectedDeviceId();
        if (id.length() == 0) {
            toast("还没有设备上报，先等设备出现在监控页");
            paintListQuickButtons();
            return;
        }
        String cached = Config.appListCache(this, id);
        if (cached == null) {
            toast("先点“黑名单”打开管理页获取一次名单，再回来开关拦截");
            paintListQuickButtons();
            return;
        }
        if (!id.equals(blLoadedDeviceId)) loadBlacklistCache(id, cached);
        blEnabled = target;
        blDirty = true;
        scheduleBlacklistSync();
        GuardService.audit(this, (target ? "开启黑名单拦截" : "关闭黑名单拦截")
                + "（" + selectedDeviceName() + "）");
        paintListQuickButtons();
        toast(target ? "黑名单拦截已开启，名单内应用将被自动关闭"
                : "黑名单拦截已关闭，名单保留、暂时不拦截");
    }

    private void paintListQuickButtons() {
        String id = resolvedSelectedDeviceId();
        JSONObject r = id.length() > 0 ? Rules.get(this, id) : null;
        if (blHomeSwitch != null && blHomeSub != null) {
            int n = 0;
            Boolean enabled = null;
            try {
                String cached = id.length() > 0
                        ? Config.appListCache(this, id) : null;
                if (cached != null) {
                    JSONObject c = new JSONObject(cached);
                    JSONArray bl = c.optJSONArray("blacklist");
                    if (bl != null) n = bl.length();
                    if (c.has("enabled")) {
                        enabled = c.optBoolean("enabled", true);
                    }
                }
            } catch (Exception ignored) {}
            // Unsaved home/page edit wins over cache/state.
            if (id.length() > 0 && id.equals(blLoadedDeviceId)
                    && blDirty) {
                enabled = blEnabled;
                n = blSelected.size();
            }
            if (enabled == null) {
                JSONObject st = selectedState();
                enabled = st != null && st.has("blacklistEnabled")
                        ? st.optBoolean("blacklistEnabled", true)
                        : Boolean.TRUE;
            }
            homeSwitchSuppress = true;
            blHomeSwitch.setChecked(enabled);
            homeSwitchSuppress = false;
            blHomeSwitch.setEnabled(id.length() > 0);
            // Short sub-line: arrow already says tap-to-manage;
            // long suffix truncated at phone width (v3.4.4).
            int overlapHome = id.length() == 0 ? 0
                    : listOverlapPkgs(id).size();
            blHomeSub.setText(id.length() == 0
                    ? "还没有设备上报"
                    : "黑名单" + n + "个·"
                            + (enabled ? "拦截中" : "已关闭")
                            + (overlapHome > 0
                                    ? "·⚠冲突" + overlapHome : ""));
            blHomeSub.setTextColor(enabled ? C_TEXT2 : C_ORANGE);
        }
        if (wlQuickButton != null) {
            int n = whitelistSet(id).size();
            wlQuickButton.setText("白名单管理（已选 " + n + " 个）");
            wlQuickButton.setBackground(pressable(
                    n == 0 ? C_ORANGE : C_SURFACE, 14,
                    n == 0 ? C_ORANGE : C_SURFACE, 0));
            wlQuickButton.setTextColor(n == 0 ? Color.WHITE : C_PRIMARY);
        }
        if (studyHomeSwitch != null && studyHomeSub != null) {
            boolean on = r != null && r.optBoolean("studyOn", false);
            int wl = whitelistSet(id).size();
            JSONObject st = selectedState();
            boolean applied = st != null
                    && st.optBoolean("studyOn", false) == on;
            homeSwitchSuppress = true;
            studyHomeSwitch.setChecked(on);
            homeSwitchSuppress = false;
            studyHomeSwitch.setEnabled(id.length() > 0);
            if (id.length() == 0) {
                studyHomeSub.setText("还没有设备上报");
                studyHomeSub.setTextColor(C_TEXT2);
            } else if (wl == 0) {
                studyHomeSub.setText("白名单0个·去选应用");
                studyHomeSub.setTextColor(C_ORANGE);
            } else {
                studyHomeSub.setText("白名单" + wl + "个·"
                        + (on ? (applied ? "已开启" : "同步中…")
                                : "未开启"));
                studyHomeSub.setTextColor(on ? C_GREEN_TX : C_TEXT2);
            }
        }
    }


    // ---------- 黑/白名单冲突：同一应用只能在一边 ----------
    // Checking an app into one list while it sits in the other
    // prompts 移到…？ and removes it from the other on confirm;
    // cancel leaves both lists untouched. Pre-existing overlaps
    // (old versions / backup restore) get a ⚠冲突 badge in both
    // list UIs and a tap-to-resolve dialog. Password gates are
    // unchanged: each side's edit still passes its own category.

    private java.util.Set<String> whitelistSet(String deviceId) {
        if (deviceId == null || deviceId.length() == 0) {
            return new java.util.HashSet<String>();
        }
        java.util.Set<String> out = Rules.stringSet(
                Rules.get(this, deviceId).optJSONArray("whitelist"));
        java.util.Iterator<String> it = out.iterator();
        while (it.hasNext()) {
            if (isKnownProtectedPackage(it.next())) it.remove();
        }
        return out;
    }

    // ---------- 常用应用 (frequently toggled apps) ----------
    // Per monitored device, kept on this control end only (no sync
    // needed): pinned apps (long-press to pin/unpin) first, then
    // recently toggled, then apps currently on either list. Shown
    // as a 常用 section at the top of the blacklist page and the
    // whitelist picker so the parent rarely scrolls the full list.

    private JSONObject favData(String deviceId) {
        try {
            return new JSONObject(Config.prefs(this).getString(
                    "fav_apps_" + deviceId, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void saveFavData(String deviceId, JSONObject d) {
        if (deviceId == null || deviceId.length() == 0) return;
        Config.prefs(this).edit().putString(
                "fav_apps_" + deviceId, d.toString()).apply();
    }

    private java.util.List<String> favList(String deviceId, String key) {
        java.util.List<String> out = new ArrayList<String>();
        JSONArray arr = favData(deviceId).optJSONArray(key);
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String pkg = arr.optString(i, "");
                if (pkg.length() > 0 && !out.contains(pkg)
                        && !isKnownProtectedPackage(pkg)) {
                    out.add(pkg);
                }
            }
        }
        return out;
    }

    private boolean isPinnedApp(String deviceId, String pkg) {
        return favList(deviceId, "pinned").contains(pkg);
    }

    /** Long-press: pin/unpin as 常用. Returns true if now pinned. */
    private boolean togglePinnedApp(String deviceId, String pkg) {
        if (isKnownProtectedPackage(pkg)) return false;
        JSONObject d = favData(deviceId);
        java.util.List<String> pinned = favList(deviceId, "pinned");
        boolean nowPinned;
        if (pinned.contains(pkg)) {
            pinned.remove(pkg);
            nowPinned = false;
        } else {
            pinned.add(0, pkg);
            nowPinned = true;
        }
        try {
            JSONArray arr = new JSONArray();
            for (String x : pinned) arr.put(x);
            d.put("pinned", arr);
        } catch (Exception ignored) {}
        saveFavData(deviceId, d);
        return nowPinned;
    }

    /** Record a successful black/white toggle for 常用 ordering. */
    private void recordFavToggle(String deviceId, String pkg) {
        if (deviceId == null || deviceId.length() == 0
                || isKnownProtectedPackage(pkg)) return;
        JSONObject d = favData(deviceId);
        java.util.List<String> recent = favList(deviceId, "recent");
        recent.remove(pkg);
        recent.add(0, pkg);
        while (recent.size() > 30) recent.remove(recent.size() - 1);
        try {
            JSONArray arr = new JSONArray();
            for (String x : recent) arr.put(x);
            d.put("recent", arr);
        } catch (Exception ignored) {}
        saveFavData(deviceId, d);
    }

    /**
     * Ordered 常用 packages for a device: pinned, then recently
     * toggled, then currently on either list. Capped so the
     * section never swallows the page.
     */
    private java.util.List<String> commonApps(String deviceId) {
        java.util.List<String> out = new ArrayList<String>();
        for (String pkg : favList(deviceId, "pinned")) {
            if (!out.contains(pkg)) out.add(pkg);
        }
        for (String pkg : favList(deviceId, "recent")) {
            if (!out.contains(pkg)) out.add(pkg);
        }
        java.util.List<String> listed = new ArrayList<String>();
        listed.addAll(blacklistSet(deviceId));
        listed.addAll(whitelistSet(deviceId));
        JSONObject lims = Rules.get(this, deviceId)
                .optJSONObject("limits");
        if (lims != null) {
            java.util.Iterator<String> kit = lims.keys();
            while (kit.hasNext()) listed.add(kit.next());
        }
        java.util.Collections.sort(listed);
        for (String pkg : listed) {
            if (!out.contains(pkg)
                    && !isKnownProtectedPackage(pkg)) {
                out.add(pkg);
            }
        }
        while (out.size() > 15) out.remove(out.size() - 1);
        return out;
    }

    private java.util.Set<String> blacklistSet(String deviceId) {
        java.util.Set<String> out = new java.util.HashSet<String>();
        if (deviceId == null || deviceId.length() == 0) return out;
        if (deviceId.equals(blLoadedDeviceId)) {
            out.addAll(blSelected);
            return out;
        }
        try {
            String cached = Config.appListCache(this, deviceId);
            if (cached != null) {
                JSONArray bl = new JSONObject(cached)
                        .optJSONArray("blacklist");
                if (bl != null) {
                    for (int i = 0; i < bl.length(); i++) {
                        String pkg = bl.optString(i, "");
                        if (pkg.length() > 0) out.add(pkg);
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private java.util.Set<String> listOverlapPkgs(String deviceId) {
        java.util.Set<String> both = whitelistSet(deviceId);
        both.retainAll(blacklistSet(deviceId));
        return both;
    }

    /** Remove from whitelist + sync + audit. Caller gates RULES. */
    private void applyWhitelistRemoval(String deviceId,
            java.util.Collection<String> pkgs, String auditText) {
        try {
            JSONObject rules = Rules.get(this, deviceId);
            java.util.Set<String> wl = Rules.stringSet(
                    rules.optJSONArray("whitelist"));
            if (wl.removeAll(pkgs)) {
                rules.put("whitelist", Rules.toArray(wl));
                Rules.saveEdited(this, deviceId, rules);
                GuardService.syncRules(this, deviceId);
            }
            GuardService.audit(this, auditText
                    + "（" + selectedDeviceName() + "）");
        } catch (Exception ignored) {}
    }

    /** Remove from blacklist + sync. Caller gates BLACKLIST. */
    private void applyBlacklistRemoval(String deviceId,
            java.util.Collection<String> pkgs) {
        String cached = Config.appListCache(this, deviceId);
        if (!deviceId.equals(blLoadedDeviceId)) {
            loadBlacklistCache(deviceId, cached);
        }
        if (blSelected.removeAll(pkgs)) {
            blDirty = true;
            scheduleBlacklistSync();
        }
        paintBlacklistHeader();
        rebuildBlacklistRows(true);
        paintListQuickButtons();
    }

    private void openWhitelistPicker() {
        final String deviceId = resolvedSelectedDeviceId();
        final java.util.Set<String> removals =
                new java.util.HashSet<String>();
        final java.util.Set<String> initialWl = whitelistSet(deviceId);
        appPickerDialog("选择白名单应用（打开白名单模式后只能用这些）",
                initialWl,
                new SetDone() {
                    @Override public void done(
                            final java.util.Set<String> set) {
                        for (String pkg : set) {
                            if (!initialWl.contains(pkg)) {
                                recordFavToggle(deviceId, pkg);
                            }
                        }
                        for (String pkg : initialWl) {
                            if (!set.contains(pkg)) {
                                recordFavToggle(deviceId, pkg);
                            }
                        }
                        // Apps moved in from the blacklist leave it
                        // too (blacklist gate first, then rules gate
                        // inside editRules; cancelling either leaves
                        // the whitelist edit unapplied).
                        final java.util.Set<String> moveOut =
                                new java.util.HashSet<String>(removals);
                        moveOut.retainAll(set);
                        final Runnable apply = new Runnable() {
                            @Override public void run() {
                                editRules("修改白名单（" + set.size()
                                        + " 个应用）", new RulesEdit() {
                                    @Override public void edit(
                                            JSONObject r)
                                            throws Exception {
                                        r.put("whitelist",
                                                Rules.toArray(set));
                                    }
                                });
                            }
                        };
                        if (moveOut.isEmpty()) {
                            apply.run();
                        } else {
                            requireOpPin(Config.SCOPE_BLACKLIST,
                                    new Runnable() {
                                @Override public void run() {
                                    applyBlacklistRemoval(deviceId,
                                            moveOut);
                                    GuardService.audit(
                                            MainActivity.this,
                                            "移到白名单，移出黑名单 "
                                                    + moveOut.size()
                                                    + " 个应用（"
                                                    + selectedDeviceName()
                                                    + "）");
                                    apply.run();
                                }
                            });
                        }
                    }
                },
                blacklistSet(deviceId), "黑名单", "白名单", removals,
                true);
    }

    /** Toggle study mode with empty-whitelist guidance. */
    private void toggleStudyMode(final boolean on) {
        String id = resolvedSelectedDeviceId();
        java.util.Set<String> wl = whitelistSet(id);
        if (on && wl.isEmpty()) {
            showStyled(new AlertDialog.Builder(this)
                    .setTitle("先选白名单应用")
                    .setMessage("白名单模式开启后，只允许白名单里的"
                            + "学习应用，其他应用打开就退回桌面。"
                            + "现在白名单是空的，直接开启的话设备上"
                            + "学习应用都打不开（桌面、音量、输入法等"
                            + "系统必需组件仍可正常使用）。"
                            + "建议先选好学习应用"
                            + "（如作业帮、豆包、词典）。")
                    .setPositiveButton("去选应用",
                            new DialogInterface.OnClickListener() {
                                @Override public void onClick(
                                        DialogInterface d, int w) {
                                    openWhitelistPicker();
                                }
                            })
                    .setNeutralButton("仍要开启",
                            new DialogInterface.OnClickListener() {
                                @Override public void onClick(
                                        DialogInterface d, int w) {
                                    applyStudyMode(true);
                                }
                            })
                    .setNegativeButton("取消", null)
                    .create(), C_PRIMARY);
            return;
        }
        applyStudyMode(on);
    }

    private void applyStudyMode(final boolean on) {
        editRules(on ? "开启白名单模式" : "关闭白名单模式",
                new RulesEdit() {
                    @Override public void edit(JSONObject r)
                            throws Exception {
                        r.put("studyOn", on);
                    }
                });
    }

    /** Gate + apply a rules edit for the selected tablet, sync + audit. */
    private void editRules(final String auditText, final RulesEdit edit) {
        requireOpPin(Config.SCOPE_RULES, new Runnable() {
            @Override public void run() {
                final String deviceId = resolvedSelectedDeviceId();
                if (deviceId.length() == 0) {
                    toast("还没有设备上报，先等设备出现在监控页");
                    return;
                }
                try {
                    JSONObject rules = Rules.get(MainActivity.this, deviceId);
                    edit.edit(rules);
                    Rules.saveEdited(MainActivity.this, deviceId, rules);
                    GuardService.syncRules(MainActivity.this, deviceId);
                    GuardService.audit(MainActivity.this,
                            auditText + "（" + selectedDeviceName() + "）");
                    JSONObject st = selectedState();
                    long wantVer = rules.optLong("version", 0);
                    boolean applied = st != null
                            && st.optLong("rulesVersion", 0) >= wantVer
                            && wantVer > 0;
                    toast(applied ? "✅ 已保存，设备已生效"
                            : "已保存，正在同步到设备（待设备确认）");
                    String stay = currentPage;
                    showHome();
                    selectPage(PAGE_MONITOR.equals(stay)
                            ? PAGE_MONITOR : PAGE_RULES);
                } catch (Exception e) {
                    toast("保存失败：" + e.getMessage());
                }
            }
        });
    }

    private void sendTargetCommand(JSONObject cmd) {
        try {
            cmd.put("targetDeviceId", resolvedSelectedDeviceId());
            cmd.put("ts", System.currentTimeMillis());
        } catch (Exception ignored) {}
        if (!GuardService.sendCommand(this, cmd)) {
            toast("发送失败：服务未运行或设备离线");
        }
    }

    /** v1.4.4: reflect the selected device's screen state on the
     *  远程息屏 button. Unknown state (no report yet) never claims
     *  已息屏. The button stays tappable while 已息屏 so a stale
     *  state can always re-send; the device acks 设备已经息屏. */
    private void paintScreenOffButton() {
        if (screenOffButton != null) {
            JSONObject state = selectedState();
            boolean off = state != null
                    && !state.optBoolean("screen", true);
            boolean armed = System.currentTimeMillis()
                    - screenOffArmedAt < 4000 && screenOffArmedAt > 0
                    && resolvedSelectedDeviceId()
                            .equals(screenOffArmedDevice);
            boolean pending = System.currentTimeMillis()
                    < screenOffPendingUntil && !off;
            // Red filled (Guo: 白底不行，颜色红一点), white text.
            // Armed confirm state is darker red + explicit label.
            int bg = armed ? Color.rgb(153, 27, 27) : C_RED;
            screenOffButton.setBackground(pressable(bg, 14, bg, 0));
            screenOffButton.setTextColor(Color.WHITE);
            screenOffButton.setText(armed ? "再点一次确认息屏"
                    : pending ? "已发送，等待设备确认"
                    : off ? "设备已息屏" : "远程息屏");
            screenOffButton.setContentDescription(off
                    ? "设备已息屏，再点两次可重新发送息屏指令"
                    : armed ? "再点一次确认息屏"
                    : "远程息屏，点两次确认，让设备黑屏锁屏");
            if (tvScreenOffStatus != null) {
                tvScreenOffStatus.setVisibility(
                        off ? View.VISIBLE : View.GONE);
            }
        }
        if (screenOffModeButtons != null) {
            String[] modes = {Config.SCREEN_OFF_ADMIN,
                    Config.SCREEN_OFF_GESTURE};
            String[] labels = {"第三方锁屏", "系统双击锁屏"};
            String cur = Config.screenOffMode(this,
                    resolvedSelectedDeviceId());
            for (int i = 0; i < 2; i++) {
                Button b = screenOffModeButtons[i];
                if (b == null) continue;
                boolean sel = modes[i].equals(cur);
                // No emoji/radio glyphs: they render at different
                // sizes and made the two halves look mismatched
                // (Guo screenshot v1.4.6). Selected = soft fill +
                // primary outline + bold, same shape both sides.
                b.setText(labels[i]);
                b.setBackground(pressable(
                        sel ? (nightMode ? C_SURFACE : C_CARD)
                                : C_BG, 8,
                        sel ? C_PRIMARY : C_BG, sel ? 1 : 0));
                b.setElevation(sel ? dp(1) : 0);
                b.setTextColor(sel ? C_PRIMARY : C_TEXT2);
                b.setTypeface(sel ? Typeface.DEFAULT_BOLD
                        : Typeface.DEFAULT);
                b.setContentDescription("锁屏方式：" + labels[i]
                        + (sel ? "，当前已选" : ""));
            }
            if (tvScreenOffCaption != null) {
                tvScreenOffCaption.setText(
                        Config.SCREEN_OFF_GESTURE.equals(cur)
                        ? "点两下确认息屏，防误触，不用输密码。"
                                + "会先回桌面再双击空白处（避开图标），"
                                + "当前应用退到后台；解锁和自己双击"
                                + "锁屏一样。被监控设备要先开“双击空白处"
                                + "锁屏”并开启无障碍服务。"
                        : "点两下确认息屏，防误触，不用输密码。"
                                + "孩子按电源键还能再打开，这不是关机。"
                                + "第三方锁屏下次解锁可能要输密码、"
                                + "指纹/人脸用不了；介意的话选"
                                + "系统双击锁屏。");
            }
        }
    }

    /** Title+switch on one row, explanation full-width below.
     *  The switch gets a fixed 56dp slot with no padding: the
     *  stock Switch measured wider than its track on some ROMs
     *  and the track ran past the card edge, looking clipped
     *  (Guo screenshot v1.4.6, 白名单模式 switch). */
    private LinearLayout switchLine(String title, String sub, boolean on,
                                    CompoundButton.OnCheckedChangeListener l) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView titleTv = text(title, 16, C_TEXT, true);
        titleTv.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(titleTv);
        Switch sw = new Switch(this);
        tintToggle(sw);
        sw.setChecked(on);
        sw.setPadding(0, 0, 0, 0);
        sw.setSwitchMinWidth(dp(48));
        sw.setThumbTextPadding(0);
        sw.setContentDescription(title + "开关");
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                dp(56), dp(48));
        swLp.setMargins(dp(12), 0, 0, 0);
        sw.setLayoutParams(swLp);
        sw.setOnCheckedChangeListener(l);
        top.addView(sw);
        line.addView(top);
        if (sub != null && sub.length() > 0) {
            TextView subTv = text(sub, 13, C_TEXT2, false);
            subTv.setLineSpacing(0, 1.35f);
            subTv.setPadding(0, dp(2), 0, dp(4));
            line.addView(subTv);
        }
        return line;
    }

    private View buildRulesPage() {
        LinearLayout ll = column(920);
        ll.addView(sectionTitle("管控 · " + selectedDeviceName()));
        ll.addView(caption("对选中设备生效（在监控页顶部切换设备）。"
                + "规则加密同步到设备，离线也照常执行。"));
        String deviceId = resolvedSelectedDeviceId();
        final JSONObject rules = Rules.get(this, deviceId);
        JSONObject state = selectedState();

        LinearLayout screenOffCard = card();
        // 远程息屏 (v1.4.5 top of 管控; v1.4.6 red button, double-tap
        // confirm instead of operation PIN, lock-mode switch beside
        // it — Guo: 单独功能方便按、不用操作密码点两下防误触、
        // 第三方锁屏影响解锁所以要能选系统双击锁屏).
        tvScreenOffStatus = text("🌙 设备已息屏", 15, C_TEXT2, true);
        tvScreenOffStatus.setPadding(0, 0, 0, dp(8));
        screenOffCard.addView(tvScreenOffStatus);
        LinearLayout screenOffRow = new LinearLayout(this);
        screenOffRow.setOrientation(LinearLayout.HORIZONTAL);
        screenOffButton = compactActionButton("远程息屏",
                C_RED, Color.WHITE, 1f);
        screenOffButton.setMinHeight(dp(56));
        // Flush with the segmented control and caption below:
        // compactActionButton's 3dp margins made every row in
        // this card start/end at a different x.
        LinearLayout.LayoutParams soLp =
                (LinearLayout.LayoutParams)
                        screenOffButton.getLayoutParams();
        soLp.setMargins(0, 0, 0, 0);
        screenOffButton.setLayoutParams(soLp);
        try {
            screenOffButton
                    .setAutoSizeTextTypeUniformWithConfiguration(
                            12, 16, 1,
                            android.util.TypedValue
                                    .COMPLEX_UNIT_SP);
        } catch (Exception ignored) {}
        screenOffButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Old controlled ends silently ignore screen_off;
                // say so up front instead of pretending it sent.
                JSONObject st = selectedState();
                int vc = st == null ? 0
                        : st.optInt("appVersionCode", 0);
                if (vc > 0 && vc < 68) {
                    toast("被监控端是旧版，请先更新到 v1.4.4");
                    return;
                }
                if (Config.SCREEN_OFF_GESTURE.equals(
                        Config.screenOffMode(MainActivity.this,
                                resolvedSelectedDeviceId()))) {
                    long stateTs = st == null ? 0
                            : st.optLong("ts", 0);
                    if (vc < 70) {
                        toast(vc == 0
                                ? "还没收到设备状态，"
                                        + "等设备上报后再试"
                                : "系统双击锁屏需要被监控端"
                                        + "更新到 v1.4.6");
                        return;
                    }
                    if (stateTs > 0 && System.currentTimeMillis()
                            - stateTs > 120000L) {
                        toast("设备状态太旧，等设备上报后再试");
                        return;
                    }
                }
                if (System.currentTimeMillis()
                        < screenOffPendingUntil) {
                    toast("息屏指令已发送，等待设备确认");
                    return;
                }
                long now = System.currentTimeMillis();
                if (screenOffArmedAt == 0
                        || now - screenOffArmedAt >= 4000
                        || !resolvedSelectedDeviceId()
                                .equals(screenOffArmedDevice)) {
                    // First tap only arms the confirm state,
                    // bound to this device.
                    screenOffArmedAt = now;
                    screenOffArmedDevice =
                            resolvedSelectedDeviceId();
                    paintScreenOffButton();
                    handler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (System.currentTimeMillis()
                                    - screenOffArmedAt >= 4000) {
                                screenOffArmedAt = 0;
                                paintScreenOffButton();
                            }
                        }
                    }, 4100);
                    return;
                }
                screenOffArmedAt = 0;
                screenOffArmedDevice = "";
                screenOffPendingUntil = now + 8000;
                paintScreenOffButton();
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        paintScreenOffButton();
                    }
                }, 8100);
                try {
                    JSONObject cmd = new JSONObject();
                    cmd.put("action", "screen_off");
                    cmd.put("mode", Config.screenOffMode(
                            MainActivity.this,
                            resolvedSelectedDeviceId()));
                    sendTargetCommand(cmd);
                    GuardService.audit(MainActivity.this,
                            "远程息屏（"
                                    + selectedDeviceName() + "）");
                    toast("已发送息屏指令");
                } catch (Exception ignored) {}
            }
        });
        screenOffRow.addView(screenOffButton);
        screenOffCard.addView(screenOffRow);
        // Lock-mode segmented switch, saved on this monitoring
        // device and sent with the command.
        LinearLayout modeSeg = new LinearLayout(this);
        modeSeg.setOrientation(LinearLayout.HORIZONTAL);
        modeSeg.setBackground(rounded(C_BG, 12, C_BORDER, 1));
        modeSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams modeLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        // Secondary control: inset + shorter than the red
        // primary button above it (Guo: 级别不该同级).
        modeLp.setMargins(dp(24), dp(8), dp(24), 0);
        modeSeg.setLayoutParams(modeLp);
        final String[] soModes = {Config.SCREEN_OFF_ADMIN,
                Config.SCREEN_OFF_GESTURE};
        final String[] soLabels = {"第三方锁屏", "系统双击锁屏"};
        screenOffModeButtons = new Button[2];
        for (int i = 0; i < 2; i++) {
            final String mode = soModes[i];
            Button b = new Button(this);
            b.setText(soLabels[i]);
            b.setTextSize(12);
            b.setAllCaps(false);
            b.setMinHeight(dp(40));
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            try {
                b.setAutoSizeTextTypeUniformWithConfiguration(
                        10, 12, 1,
                        android.util.TypedValue.COMPLEX_UNIT_SP);
            } catch (Exception ignored) {}
            b.setPadding(dp(8), 0, dp(8), 0);
            // Exactly equal halves: 0 width + weight 1 each,
            // one 4dp centre gap, 4dp container padding outside.
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(0, dp(40), 1f);
            blp.setMargins(i == 0 ? 0 : dp(2), 0,
                    i == 0 ? dp(2) : 0, 0);
            b.setLayoutParams(blp);
            b.setContentDescription("锁屏方式：" + soLabels[i]);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Config.setScreenOffMode(MainActivity.this,
                            resolvedSelectedDeviceId(), mode);
                    screenOffArmedAt = 0;
                    screenOffArmedDevice = "";
                    paintScreenOffButton();
                    toast(Config.SCREEN_OFF_GESTURE.equals(mode)
                            ? "已选系统双击锁屏（需平板开"
                                    + "“双击空白处锁屏”）"
                            : "已选第三方锁屏");
                }
            });
            screenOffModeButtons[i] = b;
            modeSeg.addView(b);
        }
        screenOffCard.addView(modeSeg);
        tvScreenOffCaption = caption("");
        tvScreenOffCaption.setPadding(0, dp(8), 0, 0);
        screenOffCard.addView(tvScreenOffCaption);
        paintScreenOffButton();
        ll.addView(screenOffCard);

        // 白名单模式
        LinearLayout study = card();
        study.addView(switchLine("白名单模式",
                "打开后只能使用白名单APP，其他打开就退回桌面",
                rules.optBoolean("studyOn", false),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, final boolean on) {
                        b.setChecked(rules.optBoolean("studyOn", false));
                        toggleStudyMode(on);
                    }
                }));
        java.util.Set<String> whitelist = whitelistSet(deviceId);
        Button wlBtn = button("设置白名单（已选 "
                + whitelist.size() + " 个） ›",
                whitelist.isEmpty() ? C_ORANGE : C_PRIMARY,
                Color.WHITE);
        wlBtn.setMinHeight(dp(56));
        wlBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openWhitelistPicker();
            }
        });
        study.addView(wlBtn);
        study.addView(caption("桌面、系统界面（音量/通知）、输入法、"
                + "电话等系统必需组件始终允许，不用选，"
                + "也不会被黑名单拦截。"));
        boolean studyOn = rules.optBoolean("studyOn", false);
        boolean studyApplied = state != null
                && state.optBoolean("studyOn", false) == studyOn;
        study.addView(caption(studyOn
                ? (studyApplied
                        ? "✅ 设备已生效：白名单模式开启中，白名单外应用会被拦截。"
                        : "⏳ 已保存，正在同步到设备，设备上报后这里会显示已生效。")
                : "白名单模式已关闭。开启前请先在上面选好白名单应用。"));
        ll.addView(study);

        // 应用限时
        ll.addView(sectionTitle("应用限时"));
        LinearLayout limitCard = card();
        JSONObject limits = rules.optJSONObject("limits");
        if (limits == null || limits.length() == 0) {
            limitCard.addView(text("还没有限时应用。比如给豆包设每天 40 分钟、"
                    + "单次 20 分钟，到时自动关闭，孩子可申请延时。",
                    14, C_TEXT2, false));
        } else {
            java.util.Iterator<String> it = limits.keys();
            while (it.hasNext()) {
                final String pkg = it.next();
                JSONObject lim = limits.optJSONObject(pkg);
                if (lim == null) continue;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(4), 0, dp(4));
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                texts.addView(text(lim.optString("label", pkg),
                        16, C_TEXT, true));
                texts.addView(text("每天 "
                        + (lim.optInt("dailyMin", 0) > 0
                                ? lim.optInt("dailyMin", 0) + " 分钟" : "不限")
                        + " · 单次 "
                        + (lim.optInt("sessionMin", 0) > 0
                                ? lim.optInt("sessionMin", 0) + " 分钟" : "不限"),
                        13, C_TEXT2, false));
                row.addView(texts);
                final String rowLabel = lim.optString("label", pkg);
                row.setClickable(true);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        limitDialog(pkg, rowLabel);
                    }
                });
                Button edit = smallButton("修改", C_PRIMARY_SOFT, C_PRIMARY);
                edit.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        limitDialog(pkg, Rules.get(MainActivity.this,
                                resolvedSelectedDeviceId())
                                .optJSONObject("limits")
                                .optJSONObject(pkg)
                                .optString("label", pkg));
                    }
                });
                row.addView(edit);
                Button del = smallButton("删除", C_SURFACE, C_RED);
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        confirmDialog("删除限时？",
                                "删除后「" + rowLabel
                                        + "」不再限时。",
                                "删除", C_RED, new Runnable() {
                                    @Override public void run() {
                                        editRules("删除限时：" + rowLabel,
                                                new RulesEdit() {
                                            @Override public void edit(
                                                    JSONObject r)
                                                    throws Exception {
                                                JSONObject lims = r
                                                        .optJSONObject(
                                                                "limits");
                                                if (lims != null) {
                                                    lims.remove(pkg);
                                                }
                                            }
                                        });
                                    }
                                }, null);
                    }
                });
                row.addView(del);
                limitCard.addView(row);
            }
        }
        Button addLimit = button("＋ 添加 / 管理限时应用", C_PRIMARY, Color.WHITE);
        addLimit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final java.util.Set<String> initial =
                        new java.util.HashSet<String>();
                JSONObject curLims = Rules.get(MainActivity.this,
                        resolvedSelectedDeviceId())
                        .optJSONObject("limits");
                if (curLims != null) {
                    java.util.Iterator<String> kit = curLims.keys();
                    while (kit.hasNext()) initial.add(kit.next());
                }
                appPickerDialog("选择限时应用（打勾 = 已限时）",
                        initial, new SetDone() {
                            @Override public void done(
                                    java.util.Set<String> set) {
                                java.util.List<String> added =
                                        new ArrayList<String>();
                                java.util.Set<String> removed =
                                        new java.util.HashSet<String>();
                                for (String pkg : set) {
                                    if (!initial.contains(pkg)) {
                                        added.add(pkg);
                                    }
                                }
                                for (String pkg : initial) {
                                    if (!set.contains(pkg)) {
                                        removed.add(pkg);
                                    }
                                }
                                if (added.isEmpty()
                                        && removed.isEmpty()) {
                                    toast("没有变化：打勾的是已限时应用，"
                                            + "取消勾选再点确定可删除限时；"
                                            + "改时长点列表里的「修改」");
                                    return;
                                }
                                if (added.isEmpty()) {
                                    final java.util.Set<String> rm =
                                            removed;
                                    editRules("删除限时（" + rm.size()
                                            + " 个应用）",
                                            new RulesEdit() {
                                        @Override public void edit(
                                                JSONObject r)
                                                throws Exception {
                                            JSONObject lims = r
                                                    .optJSONObject(
                                                            "limits");
                                            if (lims != null) {
                                                for (String pkg : rm) {
                                                    lims.remove(pkg);
                                                }
                                            }
                                        }
                                    });
                                    return;
                                }
                                limitDialogFor(added, removed, null);
                            }
                        }, null, null, null, null, true,
                        "打勾 = 已限时，排在最前；新勾选的应用点确定后"
                                + "设置时长，取消勾选再点确定 = 删除限时。"
                                + "⭐常用应用排在最前，长按可置顶。");
            }
        });
        limitCard.addView(addLimit);
        ll.addView(limitCard);

        // 关注名单 + 使用时段
        ll.addView(sectionTitle("提醒与时段"));
        LinearLayout misc = card();
        java.util.Set<String> watch =
                Rules.stringSet(rules.optJSONArray("watch"));
        Button watchBtn = button("开应用提醒名单（" + watch.size()
                + " 个） ›", C_SURFACE, C_PRIMARY);
        watchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                appPickerDialog("选择关注应用（打开就通知你）",
                        Rules.stringSet(Rules.get(MainActivity.this,
                                resolvedSelectedDeviceId())
                                .optJSONArray("watch")),
                        new SetDone() {
                            @Override public void done(
                                    final java.util.Set<String> set) {
                                editRules("修改开应用提醒名单", new RulesEdit() {
                                    @Override public void edit(JSONObject r)
                                            throws Exception {
                                        r.put("watch", Rules.toArray(set));
                                    }
                                });
                            }
                        });
            }
        });
        misc.addView(watchBtn);
        misc.addView(switchLine("使用时段",
                rules.optBoolean("windowOn", false)
                        ? "已开启：" + rules.optString("windowStart", "07:00")
                                + "–" + rules.optString("windowEnd", "21:30")
                                + " 外只允许白名单/时钟/词典"
                        : "开启后时段外只允许白名单、时钟、词典类应用",
                rules.optBoolean("windowOn", false),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, final boolean on) {
                        b.setChecked(rules.optBoolean("windowOn", false));
                        if (on) {
                            windowDialog();
                        } else {
                            editRules("关闭使用时段", new RulesEdit() {
                                @Override public void edit(JSONObject r)
                                        throws Exception {
                                    r.put("windowOn", false);
                                }
                            });
                        }
                    }
                }));
        if (rules.optBoolean("windowOn", false)) {
            Button winBtn = button("修改时段（"
                    + rules.optString("windowStart", "07:00") + "–"
                    + rules.optString("windowEnd", "21:30") + "）",
                    C_SURFACE, C_PRIMARY);
            winBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { windowDialog(); }
            });
            misc.addView(winBtn);
        }
        ll.addView(misc);

        // 远程休息 + 番茄钟
        ll.addView(sectionTitle("休息与专注"));
        LinearLayout rest = card();
        long restUntil = state == null ? 0 : state.optLong("restUntil", 0);
        if (restUntil > System.currentTimeMillis()) {
            rest.addView(text("设备休息中，还剩约 "
                    + Math.max(1, (restUntil - System.currentTimeMillis())
                            / 60000 + 1) + " 分钟",
                    15, C_ORANGE, true));
        }
        long pomoEndAt = state == null ? 0
                : state.optLong("pomoEndAt", 0);
        if (pomoEndAt > System.currentTimeMillis()) {
            boolean pomoBreak = state != null && "break".equals(
                    state.optString("pomoPhase", ""));
            rest.addView(text("🍅 番茄钟" + (pomoBreak ? "休息中" : "专注中")
                    + " · 第" + (state == null ? 1
                            : state.optInt("pomoCycle", 1))
                    + "轮 · 还剩约 " + Math.max(1,
                            (pomoEndAt - System.currentTimeMillis())
                                    / 60000 + 1) + " 分钟",
                    15, C_RED, true));
        }
        LinearLayout restRow = new LinearLayout(this);
        restRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] restMins = {5, 10, 20};
        for (final int m : restMins) {
            Button b = compactActionButton(m + "分钟",
                    C_ORANGE, Color.WHITE, 1f);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    requireOpPin(Config.SCOPE_RULES, new Runnable() {
                        @Override public void run() {
                            try {
                                JSONObject cmd = new JSONObject();
                                cmd.put("action", "rest_start");
                                cmd.put("minutes", m);
                                sendTargetCommand(cmd);
                                GuardService.audit(MainActivity.this,
                                        "远程休息 " + m + " 分钟（"
                                                + selectedDeviceName() + "）");
                                toast("已发送休息指令");
                            } catch (Exception ignored) {}
                        }
                    });
                }
            });
            restRow.addView(b);
        }
        Button restStop = compactActionButton("结束休息",
                C_SURFACE, C_PRIMARY, 1f);
        restStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requireOpPin(Config.SCOPE_RULES, new Runnable() {
                    @Override public void run() {
                        try {
                            JSONObject cmd = new JSONObject();
                            cmd.put("action", "rest_stop");
                            sendTargetCommand(cmd);
                            toast("已结束休息");
                        } catch (Exception ignored) {}
                    }
                });
            }
        });
        rest.addView(restRow);
        LinearLayout restStopRow = new LinearLayout(this);
        restStopRow.setOrientation(LinearLayout.HORIZONTAL);
        restStopRow.addView(restStop);
        rest.addView(restStopRow);
        LinearLayout pomoRow = new LinearLayout(this);
        pomoRow.setOrientation(LinearLayout.HORIZONTAL);
        Button pomo = compactActionButton("番茄钟 25+5",
                C_RED, Color.WHITE, 1.4f);
        pomo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requireOpPin(Config.SCOPE_RULES, new Runnable() {
                    @Override public void run() {
                        try {
                            JSONObject cmd = new JSONObject();
                            cmd.put("action", "pomodoro_start");
                            cmd.put("focusMin", 25);
                            cmd.put("breakMin", 5);
                            sendTargetCommand(cmd);
                            GuardService.audit(MainActivity.this,
                                    "开始番茄钟（" + selectedDeviceName() + "）");
                            toast("番茄钟已发送到设备");
                        } catch (Exception ignored) {}
                    }
                });
            }
        });
        pomoRow.addView(pomo);
        Button pomoStop = compactActionButton("停止番茄钟",
                C_SURFACE, C_PRIMARY, 1f);
        pomoStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requireOpPin(Config.SCOPE_RULES, new Runnable() {
                    @Override public void run() {
                        try {
                            JSONObject cmd = new JSONObject();
                            cmd.put("action", "pomodoro_stop");
                            sendTargetCommand(cmd);
                            toast("番茄钟已停止");
                        } catch (Exception ignored) {}
                    }
                });
            }
        });
        pomoRow.addView(pomoStop);
        rest.addView(pomoRow);
        ll.addView(rest);

        // 今日用量
        ll.addView(sectionTitle("今日用量 · " + selectedDeviceName()));
        ll.addView(usageCard(state));

        // 操作日志: dedicated page (v3.0.1), not a list buried at
        // the bottom of 管控. Preview latest 3 + clear entry.
        ll.addView(sectionTitle("操作日志（谁改了什么）"));
        LinearLayout auditCard = card();
        JSONArray audit = Rules.auditLog(this);
        if (audit.length() == 0) {
            auditCard.addView(text("暂无记录。改规则、远程休息、批准延时等"
                    + "敏感操作会记在这里并同步全家。", 14, C_TEXT2, false));
        } else {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                    "MM-dd HH:mm", Locale.CHINA);
            for (int i = 0; i < audit.length() && i < 3; i++) {
                JSONObject e = audit.optJSONObject(i);
                if (e == null) continue;
                auditCard.addView(text(fmt.format(new java.util.Date(
                        e.optLong("ts", 0))) + "  " + e.optString("who", "家长")
                        + "（" + e.optString("device", "") + "）"
                        + e.optString("action", ""), 13, C_TEXT, false));
            }
        }
        Button auditBtn = button("查看全部操作日志 ›", C_PRIMARY, Color.WHITE);
        auditBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openSubPage(PAGE_AUDIT, "操作日志");
            }
        });
        auditCard.addView(auditBtn);
        ll.addView(auditCard);
        return scroll(ll);
    }

    /** System components parents don't care about in 简报. */
    private boolean isSystemComponent(String pkg, String label,
                                      boolean sysFlag) {
        String[] keep = {"com.android.settings",
                "com.miui.fileexplorer", "com.android.documentsui",
                "com.android.camera", "com.miui.gallery",
                "com.android.deskclock", "com.miui.clock",
                "com.miui.calculator", "com.android.calculator2",
                "com.android.browser", "com.miui.browser"};
        for (String k : keep) if (k.equals(pkg)) return false;
        if (isKnownProtectedPackage(pkg)) return true;
        String[] badLabels = {"IntentResolver", "应用包管理组件",
                "安全服务", "系统界面", "安全键盘", "系统界面组件"};
        for (String b : badLabels) {
            if (label != null && label.contains(b)) return true;
        }
        if (pkg.startsWith("com.android.")
                || pkg.startsWith("com.miui.")
                || pkg.startsWith("com.xiaomi.")
                || pkg.contains("inputmethod")
                || pkg.contains(".ime")) return true;
        return sysFlag;
    }

    private LinearLayout usageCard(JSONObject state) {
        LinearLayout c = card();
        JSONArray usage = state == null ? null
                : state.optJSONArray("usageToday");
        if (usage == null || usage.length() == 0) {
            c.addView(text("暂无今日用量数据（开始使用后统计，"
                    + "随状态上报）。", 14, C_TEXT2, false));
            return c;
        }
        boolean showSystem = Config.prefs(this)
                .getBoolean("usage_show_system", false);
        // Cached app list sys flags as fallback for old peers.
        java.util.Set<String> sysPkgs = new java.util.HashSet<String>();
        JSONArray cached = cachedApps();
        for (int i = 0; i < cached.length(); i++) {
            JSONObject o = cached.optJSONObject(i);
            if (o != null && o.optInt("s", 0) == 1) {
                sysPkgs.add(o.optString("p", ""));
            }
        }
        java.util.List<JSONObject> rows =
                new java.util.ArrayList<JSONObject>();
        int systemSec = 0;
        int total = 0;
        for (int i = 0; i < usage.length(); i++) {
            JSONObject u = usage.optJSONObject(i);
            if (u == null) continue;
            int sec = u.optInt("sec", 0);
            total += sec;
            String pkg = u.optString("pkg", "");
            boolean sys = isSystemComponent(pkg,
                    u.optString("label", ""),
                    u.optBoolean("sys", false) || sysPkgs.contains(pkg));
            if (sys && !showSystem) {
                systemSec += sec;
            } else {
                rows.add(u);
            }
        }
        int max = 1;
        for (JSONObject u : rows) {
            max = Math.max(max, u.optInt("sec", 0));
        }
        if (!showSystem) max = Math.max(max, systemSec);
        c.addView(text("今日总计 " + Rules.fmtDuration(total)
                + (state.optInt("blockedToday", 0) > 0
                        ? " · 拦截 " + state.optInt("blockedToday", 0) + " 次"
                        : "")
                + (state.optInt("remindersConfirmedToday", 0) > 0
                        ? " · 提醒已确认 "
                                + state.optInt("remindersConfirmedToday", 0)
                                + " 次" : ""),
                15, C_TEXT, true));
        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView toggleLabel = text("显示系统应用", 13, C_TEXT2, false);
        toggleLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        toggleRow.addView(toggleLabel);
        Switch sysSwitch = new Switch(this);
        tintToggle(sysSwitch);
        sysSwitch.setPadding(0, 0, 0, 0);
        sysSwitch.setSwitchMinWidth(dp(48));
        sysSwitch.setThumbTextPadding(0);
        LinearLayout.LayoutParams sysSwLp =
                new LinearLayout.LayoutParams(dp(56), dp(48));
        sysSwLp.setMargins(dp(12), 0, 0, 0);
        sysSwitch.setLayoutParams(sysSwLp);
        sysSwitch.setChecked(showSystem);
        sysSwitch.setContentDescription("显示系统应用");
        sysSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        Config.prefs(MainActivity.this).edit()
                                .putBoolean("usage_show_system", on)
                                .apply();
                        showHome();
                    }
                });
        toggleRow.addView(sysSwitch);
        c.addView(toggleRow);
        int shown = 0;
        for (JSONObject u : rows) {
            if (shown++ >= 12) break;
            addUsageRow(c, u.optString("label", u.optString("pkg", "")),
                    u.optInt("sec", 0), max, C_PRIMARY);
        }
        if (!showSystem && systemSec > 0) {
            addUsageRow(c, "系统/其他", systemSec, max, C_TEXT2);
        }
        if (rows.isEmpty() && systemSec == 0) {
            c.addView(text("今天还没有应用用量。", 14, C_TEXT2, false));
        }
        return c;
    }

    private void addUsageRow(LinearLayout c, String label, int sec,
                             int max, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));
        TextView labelTv = text(label, 14, C_TEXT, false);
        labelTv.setSingleLine(true);
        labelTv.setEllipsize(TextUtils.TruncateAt.END);
        labelTv.setLayoutParams(new LinearLayout.LayoutParams(
                dp(110), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(labelTv);
        // Weight-proportional fill: width always scales to max,
        // no post-layout measurement (v3.4.1 tiny-bar fix).
        LinearLayout barWrap = new LinearLayout(this);
        barWrap.setOrientation(LinearLayout.HORIZONTAL);
        barWrap.setBackground(rounded(C_TAB_BG, 7, C_BORDER, 0));
        barWrap.setLayoutParams(new LinearLayout.LayoutParams(
                0, dp(14), 1f));
        float frac = max <= 0 ? 0f : (float) sec / max;
        View fill = new View(this);
        fill.setBackground(rounded(color, 7, color, 0));
        barWrap.addView(fill, new LinearLayout.LayoutParams(
                0, dp(14), Math.max(0.02f, frac)));
        View spacer = new View(this);
        barWrap.addView(spacer, new LinearLayout.LayoutParams(
                0, dp(14), Math.max(0f, 1f - frac)));
        row.addView(barWrap);
        TextView dur = text(Rules.fmtDuration(sec), 13, C_TEXT2, false);
        dur.setPadding(dp(8), 0, 0, 0);
        row.addView(dur);
        c.addView(row);
    }

    private View buildBriefPage() {
        LinearLayout ll = column(920);
        ll.addView(sectionTitle("每日简报 · " + selectedDeviceName()));
        JSONObject state = selectedState();
        ll.addView(usageCard(state));

        JSONArray domains = state == null ? null
                : state.optJSONArray("topDomains");
        if (domains != null && domains.length() > 0) {
            ll.addView(sectionTitle("今日浏览网站"));
            LinearLayout dc = card();
            for (int i = 0; i < domains.length(); i++) {
                JSONObject d = domains.optJSONObject(i);
                if (d == null) continue;
                dc.addView(text("" + d.optString("domain", "")
                        + " · " + d.optInt("count", 0) + " 次",
                        15, C_TEXT, false));
            }
            ll.addView(dc);
        }

        ll.addView(sectionTitle("最近 7 天用量"));
        LinearLayout week = card();
        JSONArray totals = state == null ? null
                : state.optJSONArray("weekTotals");
        if (totals == null || totals.length() == 0) {
            week.addView(text("暂无数据，开始使用后统计。",
                    14, C_TEXT2, false));
        } else {
            int max = 1;
            for (int i = 0; i < totals.length(); i++) {
                max = Math.max(max, totals.optInt(i, 0));
            }
            LinearLayout bars = new LinearLayout(this);
            bars.setOrientation(LinearLayout.HORIZONTAL);
            bars.setGravity(Gravity.BOTTOM);
            String[] dayNames = {"6天前", "5天前", "4天前", "3天前",
                    "前天", "昨天", "今天"};
            for (int i = 0; i < totals.length() && i < 7; i++) {
                int sec = totals.optInt(i, 0);
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
                col.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                col.addView(text(sec > 0 ? Rules.fmtDuration(sec) : "—",
                        13, C_TEXT2, false));
                View bar = new View(this);
                boolean today = i == totals.length() - 1;
                bar.setBackground(rounded(
                        today ? C_PRIMARY : C_BORDER,
                        6, today ? C_PRIMARY : C_BORDER, 0));
                int h = Math.max(dp(6), (int) (dp(110)
                        * ((float) sec / max)));
                LinearLayout.LayoutParams barLp =
                        new LinearLayout.LayoutParams(dp(26), h);
                barLp.setMargins(0, dp(4), 0, dp(4));
                bar.setLayoutParams(barLp);
                col.addView(bar);
                col.addView(text(dayNames[Math.min(i, 6)],
                        13, i == totals.length() - 1
                                ? C_PRIMARY : C_TEXT2,
                        i == totals.length() - 1));
                bars.addView(col);
            }
            week.addView(bars);
        }
        ll.addView(week);

        ll.addView(sectionTitle("简报推送"));
        LinearLayout push = card();
        push.addView(switchLine("每晚推送简报",
                "到点把今天各设备用量汇总发一条通知（本机）",
                Config.prefs(this).getBoolean("briefing_on", true),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        Config.prefs(MainActivity.this).edit()
                                .putBoolean("briefing_on", on).apply();
                        toast(on ? "简报推送已开启" : "简报推送已关闭");
                    }
                }));
        Button timeBtn = button("推送时间："
                + Config.prefs(this).getString("briefing_time", "21:00"),
                C_SURFACE, C_PRIMARY);
        timeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { briefingTimeDialog(); }
        });
        push.addView(timeBtn);
        ll.addView(push);
        return scroll(ll);
    }

    private void briefingTimeDialog() {
        final EditText et = input("如 21:00", false);
        et.setText(Config.prefs(this).getString("briefing_time", "21:00"));
        et.setInputType(InputType.TYPE_CLASS_DATETIME
                | InputType.TYPE_DATETIME_VARIATION_TIME);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        showStyled(new AlertDialog.Builder(this)
                .setTitle("简报推送时间")
                .setView(dialogScroll(box))
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String v = et.getText().toString().trim();
                        if (!v.matches("\\d{1,2}:\\d{2}")) {
                            toast("格式不对，如 21:00");
                            return;
                        }
                        Config.prefs(MainActivity.this).edit()
                                .putString("briefing_time", v)
                                .remove("last_briefing_date").apply();
                        toast("简报时间已设为 " + v);
                        showHome();
                        selectPage(PAGE_BRIEF);
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    private String appLabelFromCache(String pkg) {
        JSONArray apps = cachedApps();
        for (int i = 0; i < apps.length(); i++) {
            JSONObject o = apps.optJSONObject(i);
            if (o != null && pkg.equals(o.optString("p", ""))) {
                return o.optString("l", pkg);
            }
        }
        return pkg;
    }

    private JSONArray cachedApps() {
        String deviceId = resolvedSelectedDeviceId();
        String cached = deviceId.length() == 0 ? null
                : Config.appListCache(this, deviceId);
        if (cached == null) return new JSONArray();
        try {
            JSONArray apps = new JSONObject(cached).optJSONArray("apps");
            return apps == null ? new JSONArray() : apps;
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    /** Search match: label, package, full pinyin, pinyin initials
     *  (e.g. 欧拉讲题 matches oulajiangti / oljt). */
    private boolean appMatches(String label, String pkg, String q) {
        if (q == null || q.length() == 0) return true;
        String hay = (label + " " + pkg).toLowerCase(Locale.US);
        if (hay.contains(q)) return true;
        try {
            String py = android.icu.text.Transliterator
                    .getInstance("Han-Latin/Names; Latin-ASCII")
                    .transliterate(label).toLowerCase(Locale.US)
                    .replaceAll("[^a-z]", " ");
            String full = py.replace(" ", "");
            if (full.contains(q)) return true;
            StringBuilder initials = new StringBuilder();
            for (String part : py.split(" +")) {
                if (part.length() > 0) initials.append(part.charAt(0));
            }
            return initials.toString().contains(q);
        } catch (Exception e) {
            return false;
        }
    }

    /** Checkbox app picker from the tablet's cached app list. */
    private void appPickerDialog(String title,
                                 final java.util.Set<String> initial,
                                 final SetDone done) {
        appPickerDialog(title, initial, done, null, null, null, null);
    }

    /** Picker with opposite-list conflict handling: checking an
     *  app that sits in conflictSet prompts 移到targetName？;
     *  confirmed moves are collected in conflictRemovals for the
     *  caller to apply (gated) on 确定. Existing overlaps show a
     *  ⚠冲突 badge and tap-to-resolve. */
    private void appPickerDialog(String title,
                                 final java.util.Set<String> initial,
                                 final SetDone done,
                                 final java.util.Set<String> conflictSet,
                                 final String conflictName,
                                 final String targetName,
                                 final java.util.Set<String>
                                         conflictRemovals) {
        appPickerDialog(title, initial, done, conflictSet,
                conflictName, targetName, conflictRemovals, false, null);
    }

    private void appPickerDialog(String title,
                                 final java.util.Set<String> initial,
                                 final SetDone done,
                                 final java.util.Set<String> conflictSet,
                                 final String conflictName,
                                 final String targetName,
                                 final java.util.Set<String>
                                         conflictRemovals,
                                 final boolean showCommon) {
        appPickerDialog(title, initial, done, conflictSet,
                conflictName, targetName, conflictRemovals, showCommon,
                null);
    }

    private void appPickerDialog(String title,
                                 final java.util.Set<String> initial,
                                 final SetDone done,
                                 final java.util.Set<String> conflictSet,
                                 final String conflictName,
                                 final String targetName,
                                 final java.util.Set<String>
                                         conflictRemovals,
                                 final boolean showCommon,
                                 final String pickerNote) {
        final String pickerDeviceId = resolvedSelectedDeviceId();
        JSONArray apps = cachedApps();
        if (apps.length() == 0) {
            requestAppList(true);
            toast("正在向设备获取应用列表，几秒后再点一次");
            return;
        }
        final java.util.Set<String> selected =
                new java.util.HashSet<String>(initial);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        final EditText search = input("搜索应用（支持拼音首字母）", false);
        armNoAutoFocus(search);
        box.addView(search);
        // v3.4.1: auto-refresh on open + manual refresh; the list
        // updates in place when the fresh list arrives.
        final TextView refreshStatus = text("正在向设备获取最新应用列表…",
                13, C_TEXT2, false);
        LinearLayout refreshRow = new LinearLayout(this);
        refreshRow.setOrientation(LinearLayout.HORIZONTAL);
        refreshRow.setGravity(Gravity.CENTER_VERTICAL);
        refreshStatus.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        refreshRow.addView(refreshStatus);
        Button refreshBtn = smallButton("↻ 刷新列表", C_SURFACE, C_PRIMARY);
        refreshBtn.setMinHeight(dp(44));
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                refreshStatus.setText("正在向设备获取最新应用列表…");
                requestAppList(false);
            }
        });
        refreshRow.addView(refreshBtn);
        box.addView(refreshRow);
        requestAppList(false);
        // v3.4.0: only user-installed apps by default.
        final boolean[] showSystem = {false};
        LinearLayout sysRow = new LinearLayout(this);
        sysRow.setOrientation(LinearLayout.HORIZONTAL);
        sysRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView sysLabel = text("显示系统应用", 14, C_TEXT2, false);
        sysLabel.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sysRow.addView(sysLabel);
        final Switch sysSwitch = new Switch(this);
        tintToggle(sysSwitch);
        sysSwitch.setContentDescription("显示系统应用");
        sysRow.addView(sysSwitch);
        box.addView(sysRow);
        if (showCommon) {
            TextView note = text(pickerNote != null ? pickerNote
                    : "桌面、系统界面（音量/通知）、输入法、"
                    + "电话等系统必需组件始终允许，不用选。"
                    + "⭐常用应用排在最前，长按应用可置顶/取消置顶。",
                    13, C_TEXT2, false);
            note.setPadding(0, dp(2), 0, dp(2));
            box.addView(note);
        }
        if (conflictSet != null) {
            int overlap = 0;
            for (String pkg : initial) {
                if (conflictSet.contains(pkg)) overlap++;
            }
            if (overlap > 0) {
                TextView warn = text("⚠ 有 " + overlap + " 个应用同时在"
                        + conflictName + "和" + targetName
                        + "里（冲突，黑名单优先拦截）。点带⚠的应用"
                        + "可以处理，同一应用只能留一边。",
                        13, C_ORANGE, true);
                warn.setPadding(0, dp(4), 0, dp(4));
                box.addView(warn);
            }
        }
        // v1.4.8: the list takes all remaining dialog height
        // (weight), and the picker box is NOT wrapped in another
        // scroll container below. Nested scrolling pushed the
        // whole list below the fold: only the search box was
        // visible and the list looked search-only.
        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        box.addView(sv);
        final java.util.List<JSONObject> rows =
                new java.util.ArrayList<JSONObject>();
        final Runnable loadRows = new Runnable() {
            @Override public void run() {
                rows.clear();
                JSONArray fresh = cachedApps();
                for (int i = 0; i < fresh.length(); i++) {
                    JSONObject o = fresh.optJSONObject(i);
                    if (o != null && o.optInt("x", 0) != 1
                            && !isKnownProtectedPackage(
                                    o.optString("p", ""))) {
                        rows.add(o);
                    }
                }
                java.util.Collections.sort(rows,
                        new java.util.Comparator<JSONObject>() {
                            @Override public int compare(JSONObject a,
                                    JSONObject b) {
                                boolean sa = selected.contains(
                                        a.optString("p", ""));
                                boolean sb = selected.contains(
                                        b.optString("p", ""));
                                if (sa != sb) return sa ? -1 : 1;
                                return a.optString("l", "").compareTo(
                                        b.optString("l", ""));
                            }
                        });
            }
        };
        loadRows.run();
        final Runnable rebuild = new Runnable() {
            @Override public void run() {
                list.removeAllViews();
                String q = search.getText().toString().trim()
                        .toLowerCase(Locale.US);
                java.util.List<String> common = showCommon
                        ? commonApps(pickerDeviceId)
                        : new ArrayList<String>();
                java.util.List<JSONObject> visible =
                        new ArrayList<JSONObject>();
                for (JSONObject o : rows) {
                    String vp = o.optString("p", "");
                    if (!showSystem[0] && o.optInt("s", 0) == 1
                            && !selected.contains(vp)
                            && !common.contains(vp)) continue;
                    if (!appMatches(o.optString("l", vp), vp, q)) {
                        continue;
                    }
                    visible.add(o);
                }
                java.util.List<JSONObject> ordered =
                        new ArrayList<JSONObject>();
                // Already-selected (checked) apps first, then
                // 常用, then the rest — same as black/white lists.
                for (JSONObject o : visible) {
                    if (selected.contains(o.optString("p", ""))) {
                        ordered.add(o);
                    }
                }
                for (String pkg : common) {
                    for (JSONObject o : visible) {
                        if (pkg.equals(o.optString("p", ""))
                                && !ordered.contains(o)) {
                            ordered.add(o);
                            break;
                        }
                    }
                }
                int commonCount = ordered.size();
                for (JSONObject o : visible) {
                    if (!ordered.contains(o)) ordered.add(o);
                }
                for (int rowIdx = 0; rowIdx < ordered.size();
                        rowIdx++) {
                    JSONObject o = ordered.get(rowIdx);
                    if (showCommon && rowIdx == 0 && commonCount > 0) {
                        TextView h = text("⭐ 常用 / 已选应用",
                                13, C_TEXT2, true);
                        h.setPadding(dp(4), dp(6), dp(4), dp(2));
                        list.addView(h);
                    }
                    if (showCommon && rowIdx == commonCount
                            && commonCount > 0
                            && ordered.size() > commonCount) {
                        TextView h = text("全部应用",
                                13, C_TEXT2, true);
                        h.setPadding(dp(4), dp(8), dp(4), dp(2));
                        list.addView(h);
                    }
                    final String pkg = o.optString("p", "");
                    String label = o.optString("l", pkg);
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(6), dp(5), dp(6), dp(5));
                    CheckBox cb = new CheckBox(MainActivity.this);
                    tintToggle(cb);
                    cb.setChecked(selected.contains(pkg));
                    row.addView(cb);
                    row.addView(appIconView(pkg, o.optString("i", ""), 30));
                    boolean inConflict = conflictSet != null
                            && conflictSet.contains(pkg)
                            && !(conflictRemovals != null
                                    && conflictRemovals.contains(pkg));
                    TextView tv = text(label
                            + (showCommon && isPinnedApp(
                                    pickerDeviceId, pkg) ? " 📌" : "")
                            + (o.optInt("s", 0) == 1 ? "（系统应用）" : "")
                            + (inConflict
                                    ? (selected.contains(pkg)
                                            ? "（⚠冲突：也在" + conflictName
                                                    + "）"
                                            : "（在" + conflictName + "）")
                                    : ""),
                            15, inConflict ? C_ORANGE : C_TEXT,
                            inConflict && selected.contains(pkg));
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    tv.setLayoutParams(new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    row.addView(tv);
                    final String rowLabel = label;
                    View.OnClickListener toggle =
                            new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    boolean inConflict = conflictSet != null
                                            && conflictSet.contains(pkg)
                                            && !(conflictRemovals != null
                                                    && conflictRemovals
                                                            .contains(pkg));
                                    if (!selected.contains(pkg)
                                            && inConflict) {
                                        // Move prompt; cancel = checkbox
                                        // stays unchecked (rebuild).
                                        showStyled(new AlertDialog.Builder(
                                                MainActivity.this)
                                                .setTitle("移到"
                                                        + targetName + "？")
                                                .setMessage("「" + rowLabel
                                                        + "」现在在"
                                                        + conflictName
                                                        + "里。移到"
                                                        + targetName
                                                        + "后会同时从"
                                                        + conflictName
                                                        + "移除，同一应用"
                                                        + "只能留一边。")
                                                .setPositiveButton("移到"
                                                        + targetName,
                                                        new DialogInterface
                                                                .OnClickListener() {
                                                    @Override public void
                                                            onClick(
                                                            DialogInterface d,
                                                            int w) {
                                                        selected.add(pkg);
                                                        if (conflictRemovals
                                                                != null) {
                                                            conflictRemovals
                                                                    .add(pkg);
                                                        }
                                                        run();
                                                    }
                                                })
                                                .setNegativeButton("取消",
                                                        new DialogInterface
                                                                .OnClickListener() {
                                                    @Override public void
                                                            onClick(
                                                            DialogInterface d,
                                                            int w) {
                                                        run();
                                                    }
                                                })
                                                .create(), C_PRIMARY);
                                        run();
                                        return;
                                    }
                                    if (selected.contains(pkg)
                                            && inConflict) {
                                        // Pre-existing overlap: resolve.
                                        showStyled(new AlertDialog.Builder(
                                                MainActivity.this)
                                                .setTitle("名单冲突")
                                                .setMessage("「" + rowLabel
                                                        + "」同时在"
                                                        + conflictName
                                                        + "和" + targetName
                                                        + "里，现在按"
                                                        + conflictName
                                                        + "拦截。保留哪边？")
                                                .setPositiveButton("保留"
                                                        + targetName,
                                                        new DialogInterface
                                                                .OnClickListener() {
                                                    @Override public void
                                                            onClick(
                                                            DialogInterface d,
                                                            int w) {
                                                        if (conflictRemovals
                                                                != null) {
                                                            conflictRemovals
                                                                    .add(pkg);
                                                        }
                                                        run();
                                                    }
                                                })
                                                .setNeutralButton("移出"
                                                        + targetName,
                                                        new DialogInterface
                                                                .OnClickListener() {
                                                    @Override public void
                                                            onClick(
                                                            DialogInterface d,
                                                            int w) {
                                                        selected.remove(pkg);
                                                        run();
                                                    }
                                                })
                                                .setNegativeButton("取消",
                                                        new DialogInterface
                                                                .OnClickListener() {
                                                    @Override public void
                                                            onClick(
                                                            DialogInterface d,
                                                            int w) {
                                                        run();
                                                    }
                                                })
                                                .create(), C_PRIMARY);
                                        run();
                                        return;
                                    }
                                    if (selected.contains(pkg)) {
                                        selected.remove(pkg);
                                        if (conflictRemovals != null) {
                                            conflictRemovals.remove(pkg);
                                        }
                                    } else selected.add(pkg);
                                    run();
                                }
                            };
                    row.setClickable(true);
                    row.setOnClickListener(toggle);
                    cb.setOnClickListener(toggle);
                    if (showCommon) {
                        row.setOnLongClickListener(
                                new View.OnLongClickListener() {
                            @Override public boolean onLongClick(
                                    View v) {
                                boolean pinned = togglePinnedApp(
                                        pickerDeviceId, pkg);
                                toast(pinned
                                        ? "已置顶到常用应用：" + rowLabel
                                        : "已取消置顶：" + rowLabel);
                                run();
                                return true;
                            }
                        });
                    }
                    list.addView(row);
                }
                if (list.getChildCount() == 0) {
                    list.addView(text("没有匹配的应用", 14, C_TEXT2, false));
                }
            }
        };
        sysSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        showSystem[0] = on;
                        rebuild.run();
                    }
                });
        rebuild.run();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s,
                    int a, int b, int c) { rebuild.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        // Poll for the refreshed list (20s) and update in place.
        final long[] seenTs = {0};
        try {
            String c0 = Config.appListCache(this,
                    resolvedSelectedDeviceId());
            if (c0 != null) seenTs[0] = new JSONObject(c0).optLong("ts", 0);
        } catch (Exception ignored) {}
        final int[] polls = {0};
        final Runnable poll = new Runnable() {
            @Override public void run() {
                if (++polls[0] > 20) {
                    refreshStatus.setText("列表如有缺失，点“刷新列表”再试");
                    return;
                }
                long ts = 0;
                try {
                    String c = Config.appListCache(MainActivity.this,
                            resolvedSelectedDeviceId());
                    if (c != null) {
                        ts = new JSONObject(c).optLong("ts", 0);
                    }
                } catch (Exception ignored) {}
                if (ts > seenTs[0] && ts > 0) {
                    seenTs[0] = ts;
                    loadRows.run();
                    rebuild.run();
                    refreshStatus.setText("列表已更新（" + rows.size()
                            + " 个应用）");
                    return;
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.postDelayed(poll, 1000);
        // Fixed-height box: header rows + full app list visible
        // immediately, scrolling inside the list only.
        box.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(dp(320), (int) (getResources()
                        .getDisplayMetrics().heightPixels * 0.72f))));
        showStyledNoAutoFocus(new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        done.done(selected);
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    private void limitDialog(final String pkg, final String label) {
        java.util.List<String> one = new ArrayList<String>();
        one.add(pkg);
        limitDialogFor(one, new java.util.HashSet<String>(), label);
    }

    /** Set/edit limit for one or more apps; removals (unchecked in
     *  the picker) are deleted in the same save. */
    private void limitDialogFor(final java.util.List<String> pkgs,
            final java.util.Set<String> removals,
            final String singleLabel) {
        if (pkgs.isEmpty()) return;
        final String pkg = pkgs.get(0);
        final String label = pkgs.size() == 1
                ? (singleLabel != null ? singleLabel
                        : appLabelFromCache(pkg))
                : pkgs.size() + " 个应用";
        JSONObject rules = Rules.get(this, resolvedSelectedDeviceId());
        JSONObject limits = rules.optJSONObject("limits");
        JSONObject cur = limits == null ? null : limits.optJSONObject(pkg);
        if (pkgs.size() > 1) cur = null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("给「" + label + "」设限时，0 = 不限。"
                + "到时自动关闭，孩子可在设备上申请多用 10 分钟。"
                + (removals.isEmpty() ? ""
                        : "保存时同时删除 " + removals.size()
                                + " 个已取消勾选应用的限时。"),
                14, C_TEXT2, false));
        final EditText daily = input("每天上限（分钟），如 40", false);
        daily.setInputType(InputType.TYPE_CLASS_NUMBER);
        daily.setText(String.valueOf(cur == null ? 40
                : cur.optInt("dailyMin", 0)));
        box.addView(text("每天上限（分钟）", 14, C_TEXT, true));
        box.addView(daily);
        final EditText session = input("单次上限（分钟），如 20", false);
        session.setInputType(InputType.TYPE_CLASS_NUMBER);
        session.setText(String.valueOf(cur == null ? 20
                : cur.optInt("sessionMin", 0)));
        box.addView(text("单次上限（分钟）", 14, C_TEXT, true));
        box.addView(session);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(label + " 限时")
                .setView(dialogScroll(box))
                .setPositiveButton("确定保存",
                        new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final int dailyMin = parseIntSafe(
                                daily.getText().toString(), 0);
                        final int sessionMin = parseIntSafe(
                                session.getText().toString(), 0);
                        for (String p : pkgs) {
                            recordFavToggle(
                                    resolvedSelectedDeviceId(), p);
                        }
                        editRules("设置限时：" + label + " 每天" + dailyMin
                                + "分/单次" + sessionMin + "分",
                                new RulesEdit() {
                                    @Override public void edit(JSONObject r)
                                            throws Exception {
                                        JSONObject lims =
                                                r.optJSONObject("limits");
                                        if (lims == null) {
                                            lims = new JSONObject();
                                            r.put("limits", lims);
                                        }
                                        for (String p : removals) {
                                            lims.remove(p);
                                        }
                                        for (String p : pkgs) {
                                            if (dailyMin <= 0
                                                    && sessionMin <= 0) {
                                                lims.remove(p);
                                            } else {
                                                JSONObject e =
                                                        new JSONObject();
                                                e.put("dailyMin", dailyMin);
                                                e.put("sessionMin",
                                                        sessionMin);
                                                e.put("label",
                                                        appLabelFromCache(p));
                                                lims.put(p, e);
                                            }
                                        }
                                    }
                                });
                    }
                })
                .setNegativeButton("取消", null);
        if (cur != null) {
            b.setNeutralButton("删除限时",
                    new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            editRules("删除限时：" + label, new RulesEdit() {
                                @Override public void edit(JSONObject r)
                                        throws Exception {
                                    JSONObject lims =
                                            r.optJSONObject("limits");
                                    if (lims != null) lims.remove(pkg);
                                }
                            });
                        }
                    });
        }
        showStyled(b.create(), C_PRIMARY);
    }

    private int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s.trim()); }
        catch (Exception e) { return def; }
    }

    private void windowDialog() {
        JSONObject rules = Rules.get(this, resolvedSelectedDeviceId());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("时段外只允许学习白名单、时钟、词典类应用，"
                + "其他打开会显示休息页。", 14, C_TEXT2, false));
        final EditText start = input("开始，如 07:00", false);
        start.setText(rules.optString("windowStart", "07:00"));
        start.setInputType(InputType.TYPE_CLASS_DATETIME
                | InputType.TYPE_DATETIME_VARIATION_TIME);
        box.addView(text("开始时间", 14, C_TEXT, true));
        box.addView(start);
        final EditText end = input("结束，如 21:30", false);
        end.setText(rules.optString("windowEnd", "21:30"));
        end.setInputType(InputType.TYPE_CLASS_DATETIME
                | InputType.TYPE_DATETIME_VARIATION_TIME);
        box.addView(text("结束时间", 14, C_TEXT, true));
        box.addView(end);
        showStyled(new AlertDialog.Builder(this)
                .setTitle("使用时段")
                .setView(dialogScroll(box))
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String s = start.getText().toString().trim();
                        final String e = end.getText().toString().trim();
                        if (!s.matches("\\d{1,2}:\\d{2}")
                                || !e.matches("\\d{1,2}:\\d{2}")) {
                            toast("时间格式不对，如 07:00");
                            return;
                        }
                        editRules("设置使用时段 " + s + "–" + e,
                                new RulesEdit() {
                                    @Override public void edit(JSONObject r)
                                            throws Exception {
                                        r.put("windowOn", true);
                                        r.put("windowStart", s);
                                        r.put("windowEnd", e);
                                    }
                                });
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    /** Child asked for +10 min: approve/deny dialog on control. */
    private void maybeShowExtensionDialog() {
        if (extDialogShowing || !Config.isControl(this)) return;
        String raw = Config.prefs(this).getString("ext_pending", "");
        if (raw.length() == 0) return;
        final JSONObject pend;
        try { pend = new JSONObject(raw); }
        catch (Exception e) { return; }
        if (System.currentTimeMillis() - pend.optLong("ts", 0)
                > 10 * 60000L) {
            Config.prefs(this).edit().remove("ext_pending").apply();
            return;
        }
        extDialogShowing = true;
        final String pkg = pend.optString("pkg", "");
        final String label = pend.optString("label", pkg);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("申请多用 10 分钟")
                .setMessage("「" + pend.optString("deviceName", "设备")
                        + "」的 " + label + " 已到限时，孩子申请多用 10 分钟。")
                .setPositiveButton("批准 +10 分钟",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d,
                                                          int w) {
                                extensionDecision(pend, pkg, label, true);
                            }
                        })
                .setNegativeButton("不批准",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d,
                                                          int w) {
                                extensionDecision(pend, pkg, label, false);
                            }
                        })
                .create();
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                extDialogShowing = false;
            }
        });
        showStyled(dialog, C_PRIMARY);
    }

    private void extensionDecision(JSONObject pend, String pkg,
                                   String label, boolean approve) {
        Config.prefs(this).edit().remove("ext_pending").apply();
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("action", "extension_decision");
            cmd.put("pkg", pkg);
            cmd.put("approve", approve);
            cmd.put("targetDeviceId", pend.optString("deviceId", ""));
            cmd.put("ts", System.currentTimeMillis());
            GuardService.sendCommand(this, cmd);
        } catch (Exception ignored) {}
        GuardService.audit(this, (approve ? "批准" : "拒绝")
                + "延时 10 分钟：" + label);
        toast(approve ? "已批准多用 10 分钟" : "已拒绝延时");
    }

    // ---------- v3.0 配置备份导入导出 ----------

    private String pendingBackupBlob = "";
    private Bitmap pendingQrBitmap;

    private void showBackupDialog() {
        openSubPage(PAGE_BACKUP, "配置备份");
    }

    /** Installs configured before v2.4 never stored the family code,
     *  so their backups/pairing QRs came out without it and restore
     *  failed as 备份不完整. Ask once, verify against topic_base,
     *  store it, then proceed (v3.2.3). */
    private void ensureFamilyCode(final Runnable next) {
        if (Config.familyCode(this).length() > 0) { next.run(); return; }
        final EditText et = input("填当初设置时用的家庭码", false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(caption("这台设备是旧版本设置的，应用里没存"
                + "家庭码。填一次并验证通过后，备份和配对二维码"
                + "才会完整。"));
        box.addView(et);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("先补填家庭码")
                .setView(dialogScroll(box))
                .setPositiveButton("验证并继续", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dlg, C_PRIMARY);
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String fc = et.getText().toString().trim();
                        if (!Config.familyCodeMatches(
                                MainActivity.this, fc)) {
                            toast("家庭码不对，请填当初设置时用的"
                                    + "那个（和主密码一起设的）");
                            return;
                        }
                        Config.prefs(MainActivity.this).edit()
                                .putString("family_code", fc).apply();
                        dlg.dismiss();
                        next.run();
                    }
                });
    }

    /** 查看家庭码 (v1.4.1): main password first, then show the
     *  stored family code with one-tap copy (terminal provisioning /
     *  pairing). Old installs that never stored it go through the
     *  ensureFamilyCode backfill-verify flow first. */
    private void showFamilyCode() {
        askPassword(new Runnable() {
            @Override public void run() {
                ensureFamilyCode(new Runnable() {
                    @Override public void run() {
                        final String fc = Config.familyCode(
                                MainActivity.this);
                        LinearLayout box = new LinearLayout(
                                MainActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(20), dp(8), dp(20), 0);
                        TextView tv = text(fc, 22, C_TEXT, true);
                        tv.setTextIsSelectable(true);
                        box.addView(tv);
                        box.addView(caption("给小终端配网或新设备"
                                + "配对时填这个家庭码，主密码填"
                                + "当初设置的那个。不要发给外人。"));
                        showStyled(new AlertDialog.Builder(
                                MainActivity.this)
                                .setTitle("家庭码")
                                .setView(dialogScroll(box))
                                .setPositiveButton("复制家庭码",
                                        new DialogInterface
                                                .OnClickListener() {
                                            @Override public void onClick(
                                                    DialogInterface d,
                                                    int w) {
                                                ClipboardManager cm =
                                                        (ClipboardManager)
                                                        getSystemService(
                                                                Context.CLIPBOARD_SERVICE);
                                                if (cm != null) {
                                                    cm.setPrimaryClip(
                                                            ClipData.newPlainText(
                                                                    "家庭码", fc));
                                                    toast("家庭码已复制");
                                                }
                                            }
                                        })
                                .setNegativeButton("关闭", null)
                                .create(), C_PRIMARY);
                    }
                });
            }
        });
    }

    private void exportBackupFlow() {
        ensureFamilyCode(new Runnable() {
            @Override public void run() { exportBackupFlowInner(); }
        });
    }

    private void exportBackupFlowInner() {
        final EditText et = input("输入主密码（用于加密备份）", true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        final AlertDialog exportDlg = new AlertDialog.Builder(this)
                .setTitle("导出备份（第 1 步）")
                .setMessage("输入主密码生成加密备份，下一步选保存方式。"
                        + "导入时也要输这个主密码。")
                .setView(dialogScroll(box))
                .setPositiveButton("生成备份",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d,
                                                          int w) {
                                String pw = et.getText().toString();
                                if (!Config.checkPassword(
                                        MainActivity.this, pw)) {
                                    int n = GuardService.reportPwFailure(
                                            MainActivity.this);
                                    toast(n >= 5 ? "主密码错误，已锁定"
                                            : "主密码错误");
                                    return;
                                }
                                try {
                                    pendingBackupBlob = Backup.encrypt(pw,
                                            Backup.exportJson(
                                                    MainActivity.this));
                                    GuardService.audit(MainActivity.this,
                                            "导出配置备份");
                                    exportDestinationDialog();
                                } catch (Exception e) {
                                    toast("生成备份失败：" + e.getMessage());
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .create();
        showStyled(exportDlg, C_PRIMARY);
        // Wrong password keeps the dialog open for retry instead of
        // silently closing with no 确定/下一步 (v3.0.1).
        exportDlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String pw = et.getText().toString();
                        if (!Config.checkPassword(
                                MainActivity.this, pw)) {
                            int n = GuardService.reportPwFailure(
                                    MainActivity.this);
                            toast(n >= 5 ? "主密码错误，已锁定"
                                    : "主密码错误，请重新输入");
                            return;
                        }
                        try {
                            pendingBackupBlob = Backup.encrypt(pw,
                                    Backup.exportJson(
                                            MainActivity.this));
                            GuardService.audit(MainActivity.this,
                                    "导出配置备份");
                            exportDlg.dismiss();
                            exportDestinationDialog();
                        } catch (Exception e) {
                            toast("生成备份失败：" + e.getMessage());
                        }
                    }
                });
    }

    private void exportDestinationDialog() {
        String[] items = {"保存到文件", "分享发送（微信/邮箱/网盘）",
                "显示二维码（新设备扫码导入）"};
        showStyled(new AlertDialog.Builder(this)
                .setTitle("导出备份（第 2 步）：保存到哪里？")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (w == 0) {
                            try {
                                Intent i = new Intent(
                                        Intent.ACTION_CREATE_DOCUMENT);
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                i.setType("text/plain");
                                String date = new java.text.SimpleDateFormat(
                                        "yyyyMMdd", Locale.CHINA)
                                        .format(new java.util.Date());
                                i.putExtra(Intent.EXTRA_TITLE,
                                        "学伴守护备份-" + date + ".fgbak");
                                startActivityForResult(i, 7001);
                            } catch (Exception e) {
                                toast("无法打开文件保存：" + e.getMessage());
                            }
                        } else if (w == 1) {
                            Intent i = new Intent(Intent.ACTION_SEND);
                            i.setType("text/plain");
                            i.putExtra(Intent.EXTRA_SUBJECT,
                                    "学伴守护配置备份（主密码加密）");
                            i.putExtra(Intent.EXTRA_TEXT, pendingBackupBlob);
                            startActivity(Intent.createChooser(i,
                                    "分享配置备份"));
                            backupDoneDialog("✅ 备份已生成",
                                    "已打开分享面板，请在分享里选微信/"
                                    + "邮箱/网盘发送保存。备份用主密码"
                                    + "加密，导入时需输主密码。");
                        } else {
                            showBackupQr();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    private void showBackupQr() {
        try {
            boolean[][] modules = QrCode.encode(pendingBackupBlob);
            int n = modules.length;
            int qrTarget = Math.min(dp(280), (int) (getResources()
                        .getDisplayMetrics().heightPixels * 0.5f));
            int scale = Math.max(3, qrTarget / (n + 8));
            int size = (n + 8) * scale;
            Bitmap bmp = Bitmap.createBitmap(size, size,
                    Bitmap.Config.ARGB_8888);
            bmp.eraseColor(Color.WHITE);
            android.graphics.Canvas canvas =
                    new android.graphics.Canvas(bmp);
            android.graphics.Paint paint = new android.graphics.Paint();
            paint.setColor(Color.BLACK);
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    if (modules[y][x]) {
                        canvas.drawRect((x + 4) * scale, (y + 4) * scale,
                                (x + 5) * scale, (y + 5) * scale, paint);
                    }
                }
            }
            pendingQrBitmap = bmp;
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setAdjustViewBounds(true);
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(dp(20), dp(8), dp(20), 0);
            box.addView(iv);
            box.addView(text("在新设备打开学伴守护 → 设置 → 配置备份 → "
                    + "导入 → 扫码导入，扫这个二维码，再输主密码。",
                    14, C_TEXT2, false));
            showStyled(new AlertDialog.Builder(this)
                    .setTitle("备份二维码")
                    .setView(dialogScroll(box))
                    .setPositiveButton("完成",
                            new DialogInterface.OnClickListener() {
                                @Override public void onClick(
                                        DialogInterface d, int w) {
                                    backupDoneDialog("✅ 备份二维码已生成",
                                            "用新设备扫码导入，或点"
                                            + "“保存图片”存下二维码。");
                                }
                            })
                    .setNeutralButton("保存图片",
                            new DialogInterface.OnClickListener() {
                                @Override public void onClick(
                                        DialogInterface d, int w) {
                                    try {
                                        Intent i = new Intent(
                                                Intent.ACTION_CREATE_DOCUMENT);
                                        i.addCategory(
                                                Intent.CATEGORY_OPENABLE);
                                        i.setType("image/png");
                                        i.putExtra(Intent.EXTRA_TITLE,
                                                "学伴守护备份二维码.png");
                                        startActivityForResult(i, 7004);
                                    } catch (Exception e) {
                                        toast("无法保存图片："
                                                + e.getMessage());
                                    }
                                }
                            })
                    .setNegativeButton("取消", null)
                    .create(), C_PRIMARY);
        } catch (Exception e) {
            toast("配置太多，二维码放不下，请改用保存文件或分享");
        }
    }

    private void importBackupFlow() {
        importBackupFlow(false);
    }

    /** First-install restore entry (v3.2.1): same three sources,
     *  but the flow ends by choosing role/name and entering home
     *  instead of returning to 设置. */
    private void restoreFromBackupFlow() {
        importBackupFlow(true);
    }

    private void importBackupFlow(final boolean firstSetup) {
        String[] items = {"从备份文件恢复", "粘贴备份码",
                "扫备份二维码（用相机扫）"};
        if (!firstSetup) {
            items = new String[]{"从文件导入", "粘贴备份码",
                    "扫码导入（用相机扫）"};
        }
        showStyled(new AlertDialog.Builder(this)
                .setTitle(firstSetup ? "💾 从备份恢复" : "📥 导入备份")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (w == 0) {
                            try {
                                Intent i = new Intent(
                                        Intent.ACTION_OPEN_DOCUMENT);
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                i.setType("*/*");
                                startActivityForResult(i,
                                        firstSetup ? 7007 : 7002);
                            } catch (Exception e) {
                                toast("无法打开文件选择：" + e.getMessage());
                            }
                        } else if (w == 1) {
                            pasteBackupDialog(firstSetup);
                        } else {
                            // Built-in scanner (v3.1.1): no external
                            // scanner app needed.
                            Intent i = new Intent(MainActivity.this,
                                    QrScanActivity.class);
                            startActivityForResult(i,
                                    firstSetup ? 7006 : 7003);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    private void pasteBackupDialog() {
        pasteBackupDialog(false);
    }

    private void pasteBackupDialog(final boolean firstSetup) {
        final EditText et = input("粘贴备份码（FGBAK1. 开头）", false);
        et.setSingleLine(false);
        et.setMinLines(4);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        showStyled(new AlertDialog.Builder(this)
                .setTitle("粘贴备份码")
                .setView(dialogScroll(box))
                .setPositiveButton("下一步",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d,
                                                          int w) {
                                decryptBackupFlow(
                                        et.getText().toString().trim(),
                                        firstSetup);
                            }
                        })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    private void decryptBackupFlow(final String blob) {
        decryptBackupFlow(blob, false);
    }

    private void decryptBackupFlow(final String blob,
                                   final boolean firstSetup) {
        if (blob != null && blob.startsWith(Backup.PREFIX_PAIRING + ".")) {
            toast(firstSetup
                    ? "这是配对二维码，不是备份：请点“扫码加入家庭”扫它"
                    : "这是配对二维码，不是备份：请在新设备首次设置点"
                            + "“扫码加入家庭”扫它");
            return;
        }
        if (blob == null || !blob.startsWith("FGBAK1.")) {
            toast("这不是学伴守护备份码");
            return;
        }
        final EditText et = input("输入主密码解密备份", true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("解密备份")
                .setView(dialogScroll(box))
                .setPositiveButton("解密", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dlg, C_PRIMARY);
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String pw = et.getText().toString();
                        try {
                            JSONObject root = Backup.decrypt(pw, blob);
                            dlg.dismiss();
                            previewImportDialog(root, pw, firstSetup);
                        } catch (Exception e) {
                            // Keep dialog open for retry.
                            toast("解密失败：主密码不对或备份已损坏，"
                                    + "请重新输入");
                        }
                    }
                });
    }

    private void previewImportDialog(final JSONObject root) {
        previewImportDialog(root, null, false);
    }

    private void previewImportDialog(final JSONObject root,
                                     final String pw,
                                     final boolean firstSetup) {
        String warn = "";
        if (!firstSetup && !root.optString("familyCode", "")
                .equals(Config.familyCode(this))) {
            warn = "\n\n⚠ 备份的家庭码和本机不同：导入规则后，"
                    + "设备需用备份里的家庭码+主密码重新配对才能同步。";
        }
        showStyled(new AlertDialog.Builder(this)
                .setTitle(firstSetup ? "确认用这份备份恢复？"
                        : "确认导入这份备份？")
                .setMessage(Backup.previewText(root) + warn
                        + (firstSetup
                                ? "\n\n下一步选这台设备是监控端还是"
                                        + "被监控端，恢复完成直接"
                                        + "进入应用，不用再手动设置"
                                        + "家庭码和密码。"
                                : "\n\n导入将覆盖本机黑名单、管控规则、"
                                        + "操作密码、通信方式，并同步"
                                        + "到设备。"))
                .setPositiveButton(firstSetup ? "下一步" : "导入",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d,
                                                          int w) {
                                if (firstSetup) {
                                    restoreRoleDialog(root, pw);
                                    return;
                                }
                                try {
                                    Backup.applyImport(
                                            MainActivity.this, root);
                                    backupDoneDialog("✅ 备份已导入",
                                            "配置已恢复，正在同步到设备。"
                                            + "如家庭码不同，设备需用备份"
                                            + "家庭码+主密码重新配对。");
                                } catch (Exception e) {
                                    toast("导入失败：" + e.getMessage());
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    /** First-install restore, last step (v3.2.1): pick role + name,
     *  then save family code/password from the backup, apply rules,
     *  start service and enter home — mirroring pairing join. */
    private void restoreRoleDialog(final JSONObject root,
                                   final String pw) {
        String[] items = {"📱 监控端（家长设备）",
                "💻 被监控端（被监控设备）"};
        showStyled(new AlertDialog.Builder(this)
                .setTitle("这台设备是？")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        restoreNameDialog(root, pw, w == 1);
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    private void restoreNameDialog(final JSONObject root,
                                   final String pw,
                                   final boolean controlled) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("设备名称", 15, C_TEXT, true));
        box.addView(caption(controlled
                ? "每台设备起不同名字，家长设备靠它区分设备。"
                : "这台家长设备的名字。"));
        final EditText etName = input(controlled
                ? "例如：孩子的设备 / 客厅设备" : "例如：爸爸的设备",
                false);
        String existingName = Config.deviceName(this);
        if (!"我的设备".equals(existingName)) etName.setText(existingName);
        box.addView(etName);
        // Backups exported by installs configured before v2.4 have
        // no familyCode stored; let the user type it instead of
        // rejecting the whole backup as 备份不完整 (v3.2.3).
        final boolean needFamily =
                root.optString("familyCode", "").length() == 0;
        final EditText etFamily = input("填原来设置的家庭码", false);
        if (needFamily) {
            box.addView(text("家庭码", 15, C_TEXT, true));
            box.addView(caption("这份备份是旧版本导出的，里面没有"
                    + "家庭码。请填当初设置时用的家庭码，"
                    + "其他设置照常恢复。"));
            box.addView(etFamily);
        }
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(controlled ? "💻 作为被监控端恢复"
                        : "📱 作为监控端恢复")
                .setView(dialogScroll(box))
                .setPositiveButton("恢复并进入", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dlg, C_PRIMARY);
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String name = etName.getText().toString().trim();
                        if (name.length() == 0 && controlled) {
                            toast("请给这台设备起个名字，如：孩子的设备");
                            return;
                        }
                        if (name.length() == 0) name = "家长设备";
                        String family = root.optString("familyCode", "");
                        if (family.length() == 0) {
                            family = etFamily.getText().toString().trim();
                        }
                        if (family.length() == 0) {
                            toast("请填家庭码（当初设置时用的那个）");
                            return;
                        }
                        if (pw == null) {
                            toast("备份内容不完整，请重新选择备份");
                            dlg.dismiss();
                            return;
                        }
                        try {
                            Config.save(MainActivity.this,
                                    controlled ? Config.ROLE_CONTROLLED
                                            : Config.ROLE_CONTROL,
                                    name, family, pw);
                            Backup.applyImport(MainActivity.this, root);
                            try {
                                stopService(new Intent(
                                        MainActivity.this,
                                        GuardService.class));
                            } catch (Exception ignored) {}
                            GuardService.start(MainActivity.this);
                            GuardService.audit(MainActivity.this,
                                    "从备份恢复（"
                                    + (controlled ? "被监控端"
                                            : "监控端") + "）");
                        } catch (Exception e) {
                            toast("恢复失败：" + e.getMessage());
                            return;
                        }
                        dlg.dismiss();
                        currentPage = controlled ? PAGE_STATUS
                                : PAGE_MONITOR;
                        showHome();
                        showStyled(new AlertDialog.Builder(
                                MainActivity.this)
                                .setTitle("已从备份恢复")
                                .setMessage(controlled
                                        ? "家庭码和规则已恢复。"
                                                + "最后一步：到“权限”页"
                                                + "逐项打开使用情况访问、"
                                                + "无障碍、通知，再到系统设置里"
                                                + "允许自启动/后台运行、"
                                                + "电池优化选不限制"
                                                + "（各品牌叫法不同），"
                                                + "最后开启设备管理员"
                                                + "防卸载，家长设备就能"
                                                + "看到这台设备了。"
                                        : "家庭码、黑名单和管控规则"
                                                + "已恢复，设备上线后"
                                                + "会在监控页出现。")
                                .setPositiveButton("知道了", null)
                                .create(), C_PRIMARY);
                    }
                });
    }

    // ---------- v3.2.0 扫码配对加入家庭 ----------

    private Runnable pairingCountdown;

    /** Control side: verify main password, then show a pairing QR
     *  (full config, main-password encrypted, 10-minute expiry). */
    private void showPairingQrFlow() {
        ensureFamilyCode(new Runnable() {
            @Override public void run() { showPairingQrFlowInner(); }
        });
    }

    private void showPairingQrFlowInner() {
        final EditText et = input("输入主密码（用于加密配对二维码）", true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("显示配对二维码")
                .setMessage("新设备扫码后还要输主密码才能加入。"
                        + "二维码 5 分钟内有效，过期自动失效。")
                .setView(dialogScroll(box))
                .setPositiveButton("生成二维码", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dlg, C_PRIMARY);
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String pw = et.getText().toString();
                        if (!Config.checkPassword(
                                MainActivity.this, pw)) {
                            int n = GuardService.reportPwFailure(
                                    MainActivity.this);
                            toast(n >= 5 ? "主密码错误，已锁定"
                                    : "主密码错误，请重新输入");
                            return;
                        }
                        dlg.dismiss();
                        showPairingQr(pw);
                    }
                });
    }

    /** Generate a fresh 5-minute pairing QR and show it with a
     *  countdown; on expiry the QR greys out and the button becomes
     *  重新生成 (password already verified this session). */
    private void showPairingQr(final String pw) {
        final long expiresAt = System.currentTimeMillis()
                + 5 * 60 * 1000L;
        final boolean[][] modules;
        try {
            String pairingId = java.util.UUID.randomUUID().toString();
            String blob = Backup.encryptPairing(pw,
                    Backup.exportPairingJson(this, pairingId, expiresAt));
            Config.prefs(this).edit()
                    .putString("last_pairing_id", pairingId)
                    .putLong("last_pairing_expires", expiresAt)
                    .apply();
            GuardService.audit(this, "显示配对二维码（5 分钟有效）");
            modules = QrCode.encode(blob);
        } catch (Exception e) {
            toast("配置太多，二维码放不下，请改用配置备份文件"
                    + "在新设备导入");
            return;
        }
        int n = modules.length;
        int qrTarget = Math.min(dp(280), (int) (getResources()
                        .getDisplayMetrics().heightPixels * 0.5f));
            int scale = Math.max(3, qrTarget / (n + 8));
        int size = (n + 8) * scale;
        Bitmap bmp = Bitmap.createBitmap(size, size,
                Bitmap.Config.ARGB_8888);
        bmp.eraseColor(Color.WHITE);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setColor(Color.BLACK);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (modules[y][x]) {
                    canvas.drawRect((x + 4) * scale, (y + 4) * scale,
                            (x + 5) * scale, (y + 5) * scale, paint);
                }
            }
        }
        final ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true);
        final TextView tvCount = text("", 15, C_ORANGE, true);
        tvCount.setGravity(Gravity.CENTER);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(iv);
        box.addView(tvCount);
        box.addView(text("在新设备打开学伴守护，首次设置点"
                + "“扫码加入家庭”扫这个码，再选角色、输主密码。\n"
                + "⚠ 不要截图发给外人：扫到的人输对主密码就能"
                + "加入这个家庭。", 14, C_TEXT2, false));
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("配对二维码")
                .setView(dialogScroll(box))
                .setPositiveButton("完成", null)
                .setNeutralButton("重新生成", null)
                .create();
        showStyled(dlg, C_PRIMARY);
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        showPairingQr(pw);
                    }
                });
        pairingCountdown = new Runnable() {
            @Override public void run() {
                long left = expiresAt - System.currentTimeMillis();
                if (!dlg.isShowing()) return;
                if (left <= 0) {
                    iv.setAlpha(0.15f);
                    tvCount.setTextColor(C_RED);
                    tvCount.setText("⌛ 二维码已过期，点“重新生成”"
                            + "显示新的");
                    return;
                }
                long sec = left / 1000;
                tvCount.setText("⏳ 还剩 " + (sec / 60) + " 分 "
                        + (sec % 60) + " 秒过期");
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(pairingCountdown);
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (pairingCountdown != null) {
                    handler.removeCallbacks(pairingCountdown);
                    pairingCountdown = null;
                }
            }
        });
    }

    /** New-device side: scanned a code -> pick role -> password. */
    private void pairingJoinFlow(final String blob) {
        if (blob != null && blob.startsWith("FGBAK1.")) {
            toast("这是备份二维码，不是配对二维码：请在家长设备"
                    + "“设置→显示配对二维码”重新显示一个");
            return;
        }
        if (blob == null || !blob.startsWith(Backup.PREFIX_PAIRING + ".")) {
            toast("这不是学伴守护配对二维码");
            return;
        }
        String[] items = {"📱 监控端（家长设备）",
                "💻 被监控端（被监控设备）"};
        showStyled(new AlertDialog.Builder(this)
                .setTitle("这台设备是？")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        pairingPasswordDialog(blob, w == 1);
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    private void pairingPasswordDialog(final String blob,
                                       final boolean controlled) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("设备名称", 15, C_TEXT, true));
        final EditText etName = input(controlled
                ? "例如：孩子的设备 / 客厅设备" : "例如：爸爸的设备",
                false);
        String existingName = Config.deviceName(this);
        if (!"我的设备".equals(existingName)) etName.setText(existingName);
        box.addView(etName);
        box.addView(text("主密码", 15, C_TEXT, true));
        box.addView(caption("输家长设备设置的主密码，家庭码和规则"
                + "会自动带过来。"));
        final EditText etPw = input("输入主密码加入家庭", true);
        box.addView(etPw);
        box.addView(text("家庭码（一般不用填）", 15, C_TEXT, true));
        box.addView(caption("只有家长设备是旧版本设置、二维码里"
                + "没有家庭码时才需要填，平时留空。"));
        final EditText etFamilyJoin = input("家庭码（可留空）", false);
        box.addView(etFamilyJoin);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(controlled ? "💻 作为被监控端加入"
                        : "📱 作为监控端加入")
                .setView(dialogScroll(box))
                .setPositiveButton("加入家庭", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dlg, C_PRIMARY);
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String name = etName.getText().toString().trim();
                        if (name.length() == 0 && controlled) {
                            toast("请给这台设备起个名字，如：孩子的设备");
                            return;
                        }
                        if (name.length() == 0) name = "家长设备";
                        String pw = etPw.getText().toString();
                        JSONObject root;
                        try {
                            root = Backup.decrypt(pw, blob);
                        } catch (Exception e) {
                            toast("主密码不对，请重新输入");
                            return;
                        }
                        if (!root.optBoolean("pairing", false)) {
                            toast("这不是配对二维码，请在家长设备"
                                    + "重新显示配对二维码");
                            dlg.dismiss();
                            return;
                        }
                        if (root.optLong("expiresAt", 0)
                                < System.currentTimeMillis()) {
                            toast("配对二维码已过期，请在家长设备"
                                    + "重新显示一个再扫");
                            dlg.dismiss();
                            return;
                        }
                        String pairingId = root.optString("pairingId", "");
                        if (pairingId.length() > 0 && pairingId.equals(
                                Config.prefs(MainActivity.this)
                                        .getString("used_pairing_id", ""))) {
                            toast("这个配对二维码已经用过了，"
                                    + "请在家长设备重新显示一个");
                            dlg.dismiss();
                            return;
                        }
                        String family = root.optString("familyCode", "");
                        if (family.length() == 0) {
                            // QR shown by a pre-v2.4-configured device
                            // carries no family code; ask for it.
                            family = etFamilyJoin.getText()
                                    .toString().trim();
                        }
                        if (family.length() == 0) {
                            toast("请在上面填家庭码（家长设备当初"
                                    + "设置时用的那个）再点加入");
                            return;
                        }
                        try {
                            Config.save(MainActivity.this,
                                    controlled ? Config.ROLE_CONTROLLED
                                            : Config.ROLE_CONTROL,
                                    name, family, pw);
                            Backup.applyImport(MainActivity.this, root);
                            Config.prefs(MainActivity.this).edit()
                                    .putString("used_pairing_id", pairingId)
                                    .apply();
                            try {
                                stopService(new Intent(
                                        MainActivity.this,
                                        GuardService.class));
                            } catch (Exception ignored) {}
                            GuardService.start(MainActivity.this);
                            GuardService.audit(MainActivity.this,
                                    "扫码加入家庭（"
                                    + (controlled ? "被监控端"
                                            : "监控端") + "）");
                        } catch (Exception e) {
                            toast("加入失败：" + e.getMessage());
                            return;
                        }
                        dlg.dismiss();
                        currentPage = controlled ? PAGE_STATUS
                                : PAGE_MONITOR;
                        showHome();
                        showStyled(new AlertDialog.Builder(
                                MainActivity.this)
                                .setTitle("已加入家庭")
                                .setMessage(controlled
                                        ? "家庭码和规则已带过来。"
                                                + "最后一步：到“权限”页"
                                                + "逐项打开使用情况访问、"
                                                + "无障碍、通知，再到系统设置里"
                                                + "允许自启动/后台运行、"
                                                + "电池优化选不限制"
                                                + "（各品牌叫法不同），"
                                                + "最后开启设备管理员"
                                                + "防卸载，家长设备就能"
                                                + "看到这台设备了。"
                                        : "家庭码、黑名单和管控规则"
                                                + "已带过来，设备上线后"
                                                + "会在监控页出现。")
                                .setPositiveButton("知道了", null)
                                .create(), C_PRIMARY);
                    }
                });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            if (requestCode == 7001) {
                toast("已取消保存，备份未导出");
            } else if (requestCode == 7004) {
                toast("已取消保存二维码图片");
            } else if ((requestCode == 7003 || requestCode == 7005
                    || requestCode == 7006)
                    && data != null
                    && data.getBooleanExtra("SCAN_DENIED", false)) {
                toast(requestCode == 7005
                        ? "没给相机权限就扫不了码，可在下面手动填"
                                + "家庭码和密码设置"
                        : "没给相机权限就扫不了码，可改用从文件导入"
                                + "或粘贴备份码");
            } else if (requestCode == 7005) {
                toast("已取消扫码加入");
            } else if (requestCode == 7002 || requestCode == 7003
                    || requestCode == 7006 || requestCode == 7007) {
                toast("已取消导入");
            }
            return;
        }
        try {
            if (requestCode == 7001 && data.getData() != null) {
                OutputStream out = getContentResolver()
                        .openOutputStream(data.getData());
                if (out != null) {
                    out.write(pendingBackupBlob.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
                    out.close();
                    backupDoneDialog("✅ 备份已保存到文件",
                            "备份文件已保存（主密码加密）。"
                            + "换设备时从这个文件导入，输主密码恢复。");
                }
            } else if ((requestCode == 7002 || requestCode == 7007)
                    && data.getData() != null) {
                java.io.InputStream in = getContentResolver()
                        .openInputStream(data.getData());
                if (in != null) {
                    ByteArrayOutputStreamRead read =
                            new ByteArrayOutputStreamRead(in);
                    in.close();
                    decryptBackupFlow(read.text.trim(),
                            requestCode == 7007);
                }
            } else if (requestCode == 7004 && data.getData() != null) {
                OutputStream out = getContentResolver()
                        .openOutputStream(data.getData());
                if (out != null && pendingQrBitmap != null) {
                    pendingQrBitmap.compress(
                            Bitmap.CompressFormat.PNG, 100, out);
                    out.close();
                    backupDoneDialog("✅ 二维码图片已保存",
                            "备份二维码图片已保存，新设备扫码"
                            + "或从图片识别导入。");
                }
            } else if (requestCode == 7003 || requestCode == 7006) {
                String contents = data.getStringExtra("SCAN_RESULT");
                if (contents != null) {
                    decryptBackupFlow(contents.trim(),
                            requestCode == 7006);
                }
            } else if (requestCode == 7005) {
                String contents = data.getStringExtra("SCAN_RESULT");
                if (contents != null) pairingJoinFlow(contents.trim());
            }
        } catch (Exception e) {
            toast("操作失败：" + e.getMessage());
        }
    }

    private static class ByteArrayOutputStreamRead {
        final String text;
        ByteArrayOutputStreamRead(java.io.InputStream in) throws Exception {
            java.io.ByteArrayOutputStream bos =
                    new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            text = new String(bos.toByteArray(),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
    }


    /** 操作日志 dedicated page (v3.0.1): opened from 设置 and 管控，
     *  back returns to whichever parent opened it. */
    private View buildAuditPage() {
        LinearLayout ll = column();
        ll.addView(sectionTitle("操作日志（谁改了什么）"));
        ll.addView(caption("改规则、远程关闭/拉黑、休息、批准延时、"
                + "导入导出备份等敏感操作会记在这里，全家加密同步。"
                + "最新记录在最上方。"));
        LinearLayout c = card();
        JSONArray audit = Rules.auditLog(this);
        if (audit.length() == 0) {
            c.addView(text("暂无记录。", 14, C_TEXT2, false));
        } else {
            java.text.SimpleDateFormat fmt =
                    new java.text.SimpleDateFormat(
                            "yyyy-MM-dd HH:mm", Locale.CHINA);
            for (int i = 0; i < audit.length() && i < 100; i++) {
                JSONObject e = audit.optJSONObject(i);
                if (e == null) continue;
                TextView row = text(fmt.format(new java.util.Date(
                        e.optLong("ts", 0))) + "  "
                        + e.optString("who", "家长") + "（"
                        + e.optString("device", "") + "）"
                        + e.optString("action", ""), 14, C_TEXT, false);
                row.setPadding(0, dp(5), 0, dp(5));
                c.addView(row);
                if (i < audit.length() - 1 && i < 99) c.addView(divider());
            }
        }
        ll.addView(c);
        return scroll(ll);
    }

    private String lastBackupResult = "";

    /** 配置备份 dedicated page (v3.0.1): clear export/import entry
     *  with step guidance and last-result status; back -> 设置. */
    private View buildBackupPage() {
        LinearLayout ll = column();
        ll.addView(sectionTitle("配置备份导入导出"));
        LinearLayout intro = card();
        intro.addView(text("备份包含家庭码、黑名单、管控规则、"
                + "操作密码校验信息、通信方式，用主密码加密，"
                + "不含截图和明文密码。换设备时在新设备导入即可恢复。",
                15, C_TEXT, false));
        if (lastBackupResult.length() > 0) {
            TextView st = text("" + lastBackupResult, 14, C_GREEN, true);
            st.setPadding(0, dp(10), 0, 0);
            intro.addView(st);
        }
        ll.addView(intro);

        ll.addView(sectionTitle("扫码配对新设备"));
        LinearLayout pair = card();
        pair.addView(caption("给家里新增安卓设备用：在这台设备显示"
                + "配对二维码，新设备首次设置点“扫码加入家庭”扫它，"
                + "选角色、输主密码就完成，家庭码和规则自动带过去。"
                + "二维码 5 分钟过期，不要截图发给外人。"));
        Button pairBtn = button("显示配对二维码", C_PRIMARY, Color.WHITE);
        pairBtn.setMinHeight(dp(56));
        pairBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requireOpPin(Config.SCOPE_ALWAYS, new Runnable() {
                    @Override public void run() { showPairingQrFlow(); }
                });
            }
        });
        pair.addView(pairBtn);
        ll.addView(pair);

        ll.addView(sectionTitle("导出备份"));
        LinearLayout exp = card();
        exp.addView(caption("第 1 步输主密码生成备份，第 2 步选保存到"
                + "文件、分享发送或显示二维码。完成会明确提示。"));
        Button exportBtn = button("导出备份", C_PRIMARY, Color.WHITE);
        exportBtn.setMinHeight(dp(56));
        exportBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requireOpPin(Config.SCOPE_ALWAYS, new Runnable() {
                    @Override public void run() { exportBackupFlow(); }
                });
            }
        });
        exp.addView(exportBtn);
        ll.addView(exp);

        ll.addView(sectionTitle("导入备份"));
        LinearLayout imp = card();
        imp.addView(caption("从文件、粘贴备份码或扫码导入；解密后先"
                + "预览内容，确认才覆盖本机配置并同步到设备。"));
        Button importBtn = button("导入备份", C_SURFACE, C_PRIMARY);
        importBtn.setMinHeight(dp(56));
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requireOpPin(Config.SCOPE_ALWAYS, new Runnable() {
                    @Override public void run() { importBackupFlow(); }
                });
            }
        });
        imp.addView(importBtn);
        ll.addView(imp);
        return scroll(ll);
    }

    /** Clear completion feedback for backup flows; 完成 returns to
     *  the backup page (refreshing its status line). */
    private void backupDoneDialog(String title, String message) {
        lastBackupResult = message;
        showStyled(new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("完成",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(
                                    DialogInterface d, int w) {
                                if (PAGE_BACKUP.equals(subPage)) {
                                    rebuildDynamicPage(PAGE_BACKUP);
                                    View pg = pages.get(PAGE_BACKUP);
                                    if (pg != null) {
                                        pg.setVisibility(View.VISIBLE);
                                    }
                                }
                            }
                        })
                .create(), C_PRIMARY);
    }

    private View buildLogPage() {
        LinearLayout ll = column();
        ll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        ll.addView(sectionTitle("事件记录"));
        ll.addView(caption("最新记录在最上方；在框内上下滑动查看（最多保留 60 条）"));
        LinearLayout logCard = card();
        logCard.setPadding(dp(12), dp(10), dp(6), dp(10));
        logCard.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        // v1.4.8: this page is rebuilt on every open with a fresh
        // empty tvLog; without clearing the cache, updateLogView
        // saw "unchanged" text and left the new view blank
        // whenever no new event had arrived since last viewing.
        lastLogText = null;
        tvLog = text("", 13, C_TEXT, false);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setLineSpacing(dp(3), 1.1f);
        tvLog.setPadding(dp(2), dp(2), dp(12), dp(2));
        // Fixed window filling the page: log scrolls inside with a
        // persistent scrollbar, the page itself never grows.
        logScroll = new ScrollView(this);
        logScroll.setVerticalScrollBarEnabled(true);
        logScroll.setScrollbarFadingEnabled(false);
        logScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        logScroll.setBackground(rounded(C_INPUT_BG, 12, C_BORDER, 1));
        logScroll.addView(tvLog);
        logScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        logCard.addView(logScroll);
        ll.addView(logCard);
        Button clearLog = button("清空事件记录", C_SURFACE, C_RED);
        clearLog.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showStyled(new AlertDialog.Builder(MainActivity.this)
                        .setTitle("清空事件记录？")
                        .setMessage("将删除本机保存的全部事件记录，此操作不可恢复。")
                        .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                Config.prefs(MainActivity.this).edit()
                                        .putString("event_log", "").apply();
                                lastLogText = null;
                                updateLogView();
                                toast("事件记录已清空");
                            }
                        })
                        .setNegativeButton("取消", null)
                        .create(), C_RED);
            }
        });
        ll.addView(clearLog);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(C_BG);
        wrap.addView(ll);
        return wrap;
    }

    private void sendAction(String action) {
        sendAction(action, null);
    }

    private String currentFocusPkg() {
        JSONObject entry = selectedDeviceEntry();
        JSONObject st = entry == null ? null
                : entry.optJSONObject("state");
        return st == null ? "" : st.optString("pkg", "");
    }

    private void styleDangerButton(AlertDialog dlg) {
        try {
            Button b = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
            if (b != null) {
                b.setBackground(pressable(C_RED, 12, C_RED, 0));
                b.setTextColor(Color.WHITE);
            }
        } catch (Exception ignored) {}
    }

    private View undoBar;

    /** Snackbar-ish undo for 关闭： 5s window to reopen the app. */
    private void showUndoCloseBar(final String pkg) {
        hideUndoBar();
        if (pageContainer == null || pkg == null
                || pkg.length() == 0) {
            toast("已发送关闭");
            return;
        }
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(rounded(C_TEXT, 12, C_TEXT, 0));
        bar.setPadding(dp(16), dp(8), dp(8), dp(8));
        bar.setElevation(dp(6));
        TextView msg = text("已关闭「" + appLabelFromCache(pkg) + "」",
                14, C_CARD, false);
        msg.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(msg);
        Button undo = new Button(this);
        undo.setText("撤销");
        undo.setTextSize(14);
        undo.setTextColor(C_AMBER);
        undo.setAllCaps(false);
        undo.setBackground(pressable(C_TEXT, 999, C_TEXT, 0));
        undo.setMinHeight(dp(44));
        undo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hideUndoBar();
                try {
                    JSONObject cmd = new JSONObject();
                    cmd.put("action", "open_app");
                    cmd.put("targetDeviceId",
                            resolvedSelectedDeviceId());
                    cmd.put("pkg", pkg);
                    cmd.put("ts", System.currentTimeMillis());
                    GuardService.sendCommand(MainActivity.this, cmd);
                    toast("已重新打开");
                } catch (Exception ignored) {}
            }
        });
        bar.addView(undo);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        lp.setMargins(dp(16), 0, dp(16), dp(16));
        bar.setLayoutParams(lp);
        undoBar = bar;
        pageContainer.addView(bar);
        handler.postDelayed(new Runnable() {
            @Override public void run() { hideUndoBar(); }
        }, 5000);
    }

    private void hideUndoBar() {
        if (undoBar != null && undoBar.getParent() != null) {
            ((ViewGroup) undoBar.getParent()).removeView(undoBar);
        }
        undoBar = null;
    }

    private boolean blacklistConfirmShown;
    private boolean blShowSystem;
    private TextView wizardProgress;

    /**
     * Mirror a monitor-page 加入黑名单 into local state immediately
     * (v3.4.2): app-list cache (so 黑名单管理 and the shortcut
     * count show it), any pending full-set sync (so a later flush
     * cannot overwrite the tablet and drop it), and the blacklist
     * page selection if that device is loaded. Then pull the
     * device's truth with a short delay, after it has applied
     * the add.
     */
    private void optimisticBlacklistAdd(String deviceId, String pkg) {
        if (deviceId == null || deviceId.length() == 0
                || pkg == null || pkg.length() == 0) return;
        try {
            String cached = Config.appListCache(this, deviceId);
            JSONObject cache = cached == null
                    ? new JSONObject() : new JSONObject(cached);
            if (!cache.has("ts")) {
                cache.put("ts", System.currentTimeMillis());
            }
            JSONArray apps = cache.optJSONArray("apps");
            if (apps == null) {
                apps = new JSONArray();
                cache.put("apps", apps);
            }
            boolean inApps = false;
            for (int i = 0; i < apps.length(); i++) {
                JSONObject o = apps.optJSONObject(i);
                if (o != null && pkg.equals(o.optString("p", ""))) {
                    inApps = true;
                    break;
                }
            }
            if (!inApps) {
                // Not in the cached list yet (new install / stale
                // cache): add a placeholder row so the blacklisted
                // app is visible and can be unblocked; the next
                // app-list reply replaces it with full data.
                JSONObject o = new JSONObject();
                o.put("p", pkg);
                String label = appLabelFromCache(pkg);
                if (pkg.equals(label)) {
                    JSONObject st = selectedState();
                    if (st != null && pkg.equals(st.optString("pkg", ""))) {
                        label = st.optString("label", pkg);
                    }
                }
                o.put("l", label);
                o.put("s", 0);
                o.put("x", 0);
                apps.put(o);
            }
            JSONArray bl = cache.optJSONArray("blacklist");
            if (bl == null) {
                bl = new JSONArray();
                cache.put("blacklist", bl);
            }
            boolean inBl = false;
            for (int i = 0; i < bl.length(); i++) {
                if (pkg.equals(bl.optString(i, ""))) inBl = true;
            }
            if (!inBl) bl.put(pkg);
            Config.setAppListCache(this, deviceId, cache.toString());
        } catch (Exception ignored) {}
        try {
            JSONObject all = new JSONObject(
                    Config.pendingBlacklistSyncs(this));
            JSONObject pending = all.optJSONObject(deviceId);
            if (pending != null) {
                JSONArray packages = pending.optJSONArray("packages");
                if (packages == null) {
                    packages = new JSONArray();
                    pending.put("packages", packages);
                }
                boolean has = false;
                for (int i = 0; i < packages.length(); i++) {
                    if (pkg.equals(packages.optString(i, ""))) has = true;
                }
                if (!has) packages.put(pkg);
                all.put(deviceId, pending);
                Config.setPendingBlacklistSyncs(this, all.toString());
            }
        } catch (Exception ignored) {}
        if (deviceId.equals(blLoadedDeviceId)) {
            blSelected.add(pkg);
            blListSignature = "";
            paintBlacklistHeader();
            rebuildBlacklistRows(true);
        }
        paintListQuickButtons();
        handler.postDelayed(new Runnable() {
            @Override public void run() { requestAppList(false); }
        }, 1500);
    }

    private void sendAction(final String action, final String targetPkg) {
        // v3.4.0: 拉黑 is destructive — confirm first (once).
        if ("blacklist_close".equals(action) && !blacklistConfirmShown) {
            final String movePkg = targetPkg == null
                    || targetPkg.length() == 0 ? currentFocusPkg()
                    : targetPkg;
            String label = appLabelFromCache(movePkg);
            final boolean inWhitelist = whitelistSet(
                    resolvedSelectedDeviceId()).contains(movePkg);
            AlertDialog dlg = new AlertDialog.Builder(this)
                    .setTitle(inWhitelist ? "移到黑名单？" : "加入黑名单？")
                    .setMessage("「" + label + "」将被关闭，之后也无法打开，"
                            + "直到你在黑名单管理里解除。"
                            + (inWhitelist
                                    ? "它现在在白名单里，会同时从白名单移除。"
                                    : "")
                            + "确定吗？")
                    .setPositiveButton(inWhitelist
                            ? "移到黑名单" : "加入黑名单",
                            new DialogInterface.OnClickListener() {
                        public void onClick(
                                DialogInterface d, int w) {
                            final Runnable go = new Runnable() {
                                @Override public void run() {
                                    blacklistConfirmShown = true;
                                    try {
                                        sendAction(action, targetPkg);
                                    } finally {
                                        blacklistConfirmShown = false;
                                    }
                                }
                            };
                            if (inWhitelist) {
                                requireOpPin(Config.SCOPE_RULES,
                                        new Runnable() {
                                    @Override public void run() {
                                        applyWhitelistRemoval(
                                                resolvedSelectedDeviceId(),
                                                java.util.Collections
                                                        .singleton(movePkg),
                                                "移到黑名单，移出白名单："
                                                        + appLabelFromCache(
                                                                movePkg));
                                        go.run();
                                    }
                                });
                            } else go.run();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .create();
            showStyled(dlg, C_RED);
            styleDangerButton(dlg);
            return;
        }
        if ("close_current".equals(action)
                || "blacklist_close".equals(action)) {
            String checkPkg = targetPkg == null ? "" : targetPkg;
            boolean protectedPkg = isKnownProtectedPackage(checkPkg)
                    && checkPkg.length() > 0;
            if (checkPkg.length() == 0) {
                JSONObject entry0 = selectedDeviceEntry();
                JSONObject st0 = entry0 == null ? null
                        : entry0.optJSONObject("state");
                if (st0 != null) {
                    checkPkg = st0.optString("pkg", "");
                    protectedPkg = st0.optBoolean("pkgProtected", false)
                            || isKnownProtectedPackage(checkPkg);
                }
            }
            if (protectedPkg) {
                toast("系统应用不能关闭/拉黑");
                return;
            }
        }
        if (("close_current".equals(action)
                || "blacklist_close".equals(action))
                && !categoryUnlocked(Config.SCOPE_REMOTE_CLOSE)) {
            requireOpPin(Config.SCOPE_REMOTE_CLOSE, new Runnable() {
                @Override public void run() {
                    sendAction(action, targetPkg);
                }
            });
            return;
        }
        try {
            String targetId = resolvedSelectedDeviceId();
            if (targetId.length() == 0) {
                toast("还没有设备上报，先等设备出现在顶部列表里");
                return;
            }
            JSONObject cmd = new JSONObject();
            cmd.put("action", action);
            cmd.put("targetDeviceId", targetId);
            String pkg = targetPkg == null ? "" : targetPkg;
            if (pkg.length() == 0) {
                JSONObject entry = selectedDeviceEntry();
                if (entry != null) {
                    JSONObject st = entry.optJSONObject("state");
                    if (st != null) pkg = st.optString("pkg", "");
                }
            }
            cmd.put("pkg", pkg);
            cmd.put("ts", System.currentTimeMillis());
            if (GuardService.sendCommand(this, cmd)) {
                GuardService.audit(this,
                        ("blacklist_close".equals(action)
                                ? "远程拉黑 " : "远程关闭 ")
                                + appLabelFromCache(pkg)
                                + "（" + selectedDeviceName() + "）");
                // Passive add while the master switch is off: the app
                // joins the list but won't be auto-blocked until the
                // switch is turned back on in 黑名单管理.
                boolean blOff = false;
                if ("blacklist_close".equals(action)) {
                    JSONObject st = null;
                    JSONObject entry = selectedDeviceEntry();
                    if (entry != null) st = entry.optJSONObject("state");
                    if (st != null && st.has("blacklistEnabled")
                            && !st.optBoolean("blacklistEnabled", true)) {
                        blOff = true;
                    }
                    String cached = Config.appListCache(this, targetId);
                    if (cached != null) {
                        try {
                            if (!new JSONObject(cached)
                                    .optBoolean("enabled", true)) blOff = true;
                        } catch (Exception ignored) {}
                    }
                }
                if ("close_current".equals(action)) {
                    showUndoCloseBar(pkg);
                } else {
                    // Reflect the add locally at once (v3.4.2):
                    // previously only the tablet knew, so
                    // 黑名单管理 kept showing the stale cached list
                    // without the app just added here.
                    optimisticBlacklistAdd(targetId, pkg);
                    toast(blOff ? "已加入黑名单（拦截开关关闭中，开启后生效）"
                            : "已加入黑名单");
                }
            } else toast("监控服务未运行，正在启动，请稍后再试");
        } catch (Exception e) {
            toast("发送失败：" + e.getMessage());
        }
    }

    // ---------- remote warning message （发提醒， v2.5) ----------

    // Presets are editable + family-synced (Config.messagePresets);
    // defaults live in Config.DEFAULT_MESSAGE_PRESETS.

    /** Preset chips + custom text + vibrate/sound toggles; the warning
     *  pops full-screen over whatever the tablet is showing. */
    private void showMessageDialog() {
        if (!categoryUnlocked(Config.SCOPE_MESSAGE)) {
            requireOpPin(Config.SCOPE_MESSAGE, new Runnable() {
                @Override public void run() { showMessageDialog(); }
            });
            return;
        }
        final String targetId = resolvedSelectedDeviceId();
        JSONObject entry = selectedDeviceEntry();
        if (targetId.length() == 0 || entry == null) {
            toast("还没有设备上报，先等设备出现在顶部列表里");
            return;
        }
        if (entry.optBoolean("role_switched", false)) {
            toast("该设备已切换为监控端，不能发提醒");
            return;
        }
        final String name = entry.optString("name", "设备");

        // Modern bottom-sheet card (v2.5.1): header, large preset
        // chips, prominent custom input, fixed footer with a 56dp
        // full-width orange 发送提醒 button + secondary cancel.
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(14));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = text("", 22, C_ORANGE, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(rounded(C_AMBER_SOFT, 14, C_AMBER_SOFT, 0));
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        header.addView(icon);
        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        headerText.setPadding(dp(12), 0, 0, 0);
        headerText.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerText.addView(text("发提醒给「" + name + "」", 20, C_TEXT, true));
        headerText.addView(text("全屏弹到设备当前界面，孩子点“知道了”后你会收到确认",
                13, C_TEXT2, false));
        // Preview of the tablet title with this device's 家长自称
        // highlighted orange (v2.5.2, per-device).
        headerText.addView(text(
                parentTitlePreview("设备上显示：“", "”"),
                14, C_TEXT2, false));
        header.addView(headerText);
        root.addView(header);

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(0, dp(10), 0, dp(4));

        final EditText et = input("输入提醒内容，或点下面预设", false);
        // Presets first: no auto-focus, no keyboard until tapped.
        armNoAutoFocus(et);
        et.setSingleLine(false);
        et.setMinLines(2);
        et.setMaxLines(4);
        et.setMinHeight(dp(84));
        et.setTextSize(17);
        et.setPadding(dp(16), dp(14), dp(16), dp(14));
        et.setGravity(Gravity.TOP);
        et.setBackground(rounded(C_INPUT_BG, 16, C_ORANGE, 1));

        // Preset chips with a clear selected state.
        final java.util.List<Button> presetButtons =
                new java.util.ArrayList<Button>();
        final java.util.List<String> presetTexts =
                new java.util.ArrayList<String>();
        final Runnable[] paintPresets = new Runnable[1];
        paintPresets[0] = new Runnable() {
            @Override public void run() {
                String cur = et.getText().toString().trim();
                for (int i = 0; i < presetButtons.size(); i++) {
                    boolean sel = presetTexts.get(i).equals(cur);
                    Button chip = presetButtons.get(i);
                    chip.setTextColor(sel ? Color.WHITE : C_PRIMARY_DARK);
                    chip.setBackground(pressable(
                            sel ? C_ORANGE : C_PRIMARY_SOFT, 14,
                            sel ? C_ORANGE : C_BORDER, sel ? 0 : 1));
                }
            }
        };
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence cs,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence cs,
                    int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                paintPresets[0].run();
            }
        });

        LinearLayout presetHead = new LinearLayout(this);
        presetHead.setOrientation(LinearLayout.HORIZONTAL);
        presetHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView presetTitle = text("常用提醒（点按填入，长按编辑）",
                14, C_PRIMARY, true);
        presetTitle.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        presetHead.addView(presetTitle);
        Button editPresets = smallButton("编辑预设", C_PRIMARY_SOFT,
                C_PRIMARY_DARK);
        editPresets.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openPresetManager();
            }
        });
        presetHead.addView(editPresets);
        ll.addView(presetHead);
        final java.util.List<String> presets = Config.messagePresets(this);
        for (int i = 0; i < presets.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < Math.min(i + 2, presets.size()); j++) {
                final int presetIdx = j;
                final String preset = presets.get(j);
                Button chip = compactActionButton(preset, C_PRIMARY_SOFT,
                        C_PRIMARY_DARK, 1f);
                chip.setTextSize(15);
                chip.setMinHeight(dp(56));
                chip.setMaxLines(2);
                chip.setSingleLine(false);
                chip.setPadding(dp(10), dp(8), dp(10), dp(8));
                LinearLayout.LayoutParams lp =
                        (LinearLayout.LayoutParams) chip.getLayoutParams();
                lp.height = dp(56);
                lp.setMargins(dp(4), dp(4), dp(4), dp(4));
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        et.setText(preset);
                        et.setSelection(preset.length());
                    }
                });
                chip.setOnLongClickListener(
                        new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        openPresetManager(presetIdx);
                        return true;
                    }
                });
                presetButtons.add(chip);
                presetTexts.add(preset);
                row.addView(chip);
            }
            ll.addView(row);
        }

        java.util.List<String> recent = Config.recentMessages(this);
        if (!recent.isEmpty()) {
            ll.addView(text("最近用过（点按复用）", 14, C_PRIMARY, true));
            for (final String r : recent) {
                Button chip = button(r, C_SURFACE, C_TEXT);
                chip.setTextSize(15);
                chip.setMinHeight(dp(52));
                chip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        et.setText(r);
                        et.setSelection(r.length());
                    }
                });
                ll.addView(chip);
            }
        }

        ll.addView(text("自定义提醒", 14, C_PRIMARY, true));
        ll.addView(et);
        ll.addView(caption("设备离线时提醒保留 5 分钟，过期不再弹出；"
                + "息屏/锁屏时解锁后弹出。"));

        LinearLayout toggleCard = new LinearLayout(this);
        toggleCard.setOrientation(LinearLayout.VERTICAL);
        toggleCard.setBackground(rounded(C_INPUT_BG, 14, C_BORDER, 1));
        toggleCard.setPadding(dp(14), dp(4), dp(14), dp(4));
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tcLp.setMargins(0, dp(8), 0, dp(4));
        toggleCard.setLayoutParams(tcLp);
        final Switch swVibrate = new Switch(this);
        tintToggle(swVibrate);
        swVibrate.setText("震动提醒");
        swVibrate.setTextSize(16);
        swVibrate.setTextColor(C_TEXT);
        swVibrate.setChecked(Config.messageVibrate(this));
        swVibrate.setMinHeight(dp(52));
        toggleCard.addView(swVibrate);
        final Switch swSound = new Switch(this);
        tintToggle(swSound);
        swSound.setText("提示音");
        swSound.setTextSize(16);
        swSound.setTextColor(C_TEXT);
        swSound.setChecked(Config.messageSound(this));
        swSound.setMinHeight(dp(52));
        toggleCard.addView(swSound);
        ll.addView(toggleCard);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(ll);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        // Cap height so the footer stays visible in landscape.
        int screenH = getResources().getDisplayMetrics().heightPixels;
        scrollLp.height = Math.max(dp(80), Math.min(dp(460),
                (int) (screenH * 0.85f) - dp(270)));
        scroll.setLayoutParams(scrollLp);
        root.addView(scroll);

        Button send = button("发送提醒", C_ORANGE, Color.WHITE);
        send.setTextSize(17);
        send.setMinHeight(dp(56));
        send.setBackground(pressable(C_ORANGE, 16, C_ORANGE, 0));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sendLp.setMargins(0, dp(12), 0, dp(2));
        send.setLayoutParams(sendLp);
        root.addView(send);
        Button cancel = button("取消", C_SURFACE, C_TEXT2);
        cancel.setTextSize(16);
        cancel.setMinHeight(dp(48));
        cancel.setBackground(pressable(C_SURFACE, 14, C_BORDER, 1));
        cancel.setElevation(0);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.setMargins(0, dp(4), 0, 0);
        cancel.setLayoutParams(cancelLp);
        root.addView(cancel);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(root)
                .create();
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        send.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String text = et.getText().toString().trim();
                if (text.length() == 0) {
                    toast("先选一条预设或输入提醒内容");
                    return;
                }
                boolean vibrate = swVibrate.isChecked();
                boolean sound = swSound.isChecked();
                Config.setMessageAlertPrefs(
                        MainActivity.this, vibrate, sound);
                String err = GuardService.requestShowMessage(
                        MainActivity.this, targetId, name,
                        text, vibrate, sound);
                if (err != null) {
                    toast(err);
                    return;
                }
                boolean isPreset = false;
                for (String preset : Config.messagePresets(
                        MainActivity.this)) {
                    if (preset.equals(text)) isPreset = true;
                }
                if (!isPreset) {
                    Config.addRecentMessage(MainActivity.this, text);
                }
                toast("提醒已发给「" + name + "」");
                dialog.dismiss();
                updateDashboard();
            }
        });
        dialog.show();
        styleDialogWindow(dialog, true);
        // No auto-focus / keyboard: presets are the first thing
        // to use; tapping the input brings the keyboard up.
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                            | WindowManager.LayoutParams
                                    .SOFT_INPUT_ADJUST_RESIZE);
            dialog.getWindow().getDecorView().clearFocus();
        }
    }


    // ---------- 提醒预设管理 (v3.0.1) ----------
    // Edit/add/delete/reorder/reset; every change saves + syncs
    // family-wide encrypted. Gated by 操作密码 per SCOPE_MESSAGE
    // protection scope (default off = no PIN, like sending).

    private void openPresetManager() { openPresetManager(-1); }

    private void openPresetManager(final int editIndex) {
        requireOpPin(Config.SCOPE_MESSAGE, new Runnable() {
            @Override public void run() {
                showPresetManager(editIndex);
            }
        });
    }

    private void savePresets(java.util.List<String> presets,
                             String auditText) {
        Config.setMessagePresets(this, presets);
        GuardService.broadcastPresetsSync(this);
        GuardService.audit(this, auditText);
    }

    private void showPresetManager(final int editIndex) {
        final java.util.List<String> presets =
                Config.messagePresets(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        box.addView(caption("爸爸妈妈共用同一份预设，修改自动同步全家。"
                + "点 ✎ 改文字，↑↓ 调顺序，🗑 删除。"));
        for (int i = 0; i < presets.size(); i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(3), 0, dp(3));
            TextView tv = text(presets.get(i), 15, C_TEXT, false);
            tv.setMaxLines(2);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(tv);
            row.addView(presetIconBtn("↑", idx > 0,
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    java.util.Collections.swap(presets, idx, idx - 1);
                    savePresets(presets, "调整提醒预设顺序");
                    showPresetManager(-1);
                }
            }));
            row.addView(presetIconBtn("↓", idx < presets.size() - 1,
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    java.util.Collections.swap(presets, idx, idx + 1);
                    savePresets(presets, "调整提醒预设顺序");
                    showPresetManager(-1);
                }
            }));
            row.addView(presetIconBtn("✎", true,
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    editPresetText(presets, idx);
                }
            }));
            row.addView(presetIconBtn("🗑", presets.size() > 1,
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String removed = presets.remove(idx);
                    savePresets(presets, "删除提醒预设：" + removed);
                    toast("已删除预设");
                    showPresetManager(-1);
                }
            }));
            box.addView(row);
            if (i < presets.size() - 1) box.addView(divider());
        }
        Button add = button("＋ 添加一条预设", C_PRIMARY, Color.WHITE);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                editPresetText(presets, -1);
            }
        });
        box.addView(add);
        Button reset = button("恢复默认预设", C_SURFACE, C_TEXT2);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                confirmDialog("恢复默认预设？",
                        "将把提醒预设恢复为出厂 6 条，并同步到全家设备。",
                        "恢复默认", C_PRIMARY, new Runnable() {
                    @Override public void run() {
                        java.util.List<String> def =
                                new ArrayList<String>();
                        for (String d : Config.DEFAULT_MESSAGE_PRESETS) {
                            def.add(d);
                        }
                        savePresets(def, "恢复默认提醒预设");
                        toast("已恢复默认预设");
                        showPresetManager(-1);
                    }
                }, null);
            }
        });
        box.addView(reset);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("提醒预设管理")
                .setView(dialogScroll(box))
                .setPositiveButton("完成", null)
                .create();
        showStyled(dialog, C_ORANGE);
        // Reopening after each edit replaces the previous manager.
        if (presetManagerDialog != null
                && presetManagerDialog.isShowing()) {
            presetManagerDialog.dismiss();
        }
        presetManagerDialog = dialog;
        if (editIndex >= 0 && editIndex < presets.size()) {
            editPresetText(presets, editIndex);
        }
    }

    private AlertDialog presetManagerDialog;

    private Button presetIconBtn(String label, boolean enabled,
                                 View.OnClickListener listener) {
        Button b = smallButton(label, C_PRIMARY_SOFT, C_PRIMARY_DARK);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(44));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        blp.setMargins(dp(2), 0, 0, 0);
        b.setLayoutParams(blp);
        b.setContentDescription("↑".equals(label) ? "上移"
                : "↓".equals(label) ? "下移"
                : "✎".equals(label) ? "编辑" : "删除");
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.35f);
        if (enabled) b.setOnClickListener(listener);
        return b;
    }

    private void editPresetText(
            final java.util.List<String> presets, final int idx) {
        final EditText et = input("输入提醒内容", false);
        et.setSingleLine(false);
        et.setMinLines(2);
        if (idx >= 0) {
            et.setText(presets.get(idx));
            et.setSelection(et.getText().length());
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(idx >= 0 ? "✎ 编辑预设" : "＋ 添加预设")
                .setView(dialogScroll(box))
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dialog, C_ORANGE);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String t = et.getText().toString().trim();
                        if (t.length() == 0) {
                            toast("提醒内容不能为空");
                            return;
                        }
                        if (idx >= 0) presets.set(idx, t);
                        else presets.add(t);
                        savePresets(presets,
                                (idx >= 0 ? "修改" : "添加")
                                        + "提醒预设：" + t);
                        dialog.dismiss();
                        toast("预设已保存，正在同步全家");
                        showPresetManager(-1);
                    }
                });
    }

    // ---------- screenshot patrol （截图巡查） ----------

    private void requestScreenshot() {
        if (!categoryUnlocked(Config.SCOPE_SCREENSHOT)) {
            requireOpPin(Config.SCOPE_SCREENSHOT, new Runnable() {
                @Override public void run() { requestScreenshot(); }
            });
            return;
        }
        String targetId = resolvedSelectedDeviceId();
        JSONObject entry = selectedDeviceEntry();
        if (targetId.length() == 0 || entry == null) {
            toast("还没有设备上报，先等设备出现在顶部列表里");
            return;
        }
        if (GuardService.screenshotPending()) {
            toast("正在截取，请等这次完成");
            return;
        }
        String name = entry.optString("name", "设备");
        if (GuardService.requestScreenshot(this, targetId, name)) {
            toast("已向「" + name + "」请求截图，截好后会自动打开给你看");
        }
        updateDashboard();
    }

    // ---------- live screen stream （实时画面， LAN only) ----------

    private void openLiveView() {
        // Same password level as screenshot patrol (default free).
        if (!categoryUnlocked(Config.SCOPE_SCREENSHOT)) {
            requireOpPin(Config.SCOPE_SCREENSHOT, new Runnable() {
                @Override public void run() { openLiveView(); }
            });
            return;
        }
        String targetId = resolvedSelectedDeviceId();
        JSONObject entry = selectedDeviceEntry();
        if (targetId.length() == 0 || entry == null) {
            toast("还没有设备上报，先等设备出现在顶部列表里");
            return;
        }
        if (entry.optBoolean("role_switched", false)) {
            toast("该设备已切换为监控端，不能看它的实时画面");
            return;
        }
        String name = entry.optString("name", "设备");
        // Stale duplicate record (same name, never直连） while the
        // real device is直连 under a newer id: use the live one
        // instead of failing against the ghost entry (v1.2.1).
        if (!GuardService.lanConnectedTo(targetId)) {
            String liveId = GuardService
                    .connectedPeerIdForName(name, targetId);
            if (liveId.length() > 0) {
                Config.setSelectedDeviceId(this, liveId);
                targetId = liveId;
                toast("已切换到正在直连的「" + name + "」");
            }
        }
        showLiveModeChoice(targetId, name);
    }

    /** 静默 vs 高清 (v1.2.0): both LAN-only, last choice marked. */
    private void showLiveModeChoice(final String targetId,
                                    final String name) {
        final String last = Config.prefs(this).getString(
                "live_mode_last", LiveStream.MODE_SILENT);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        Button silent = new Button(this);
        silent.setText("静默模式（约 1 帧/秒，无弹窗）"
                + (LiveStream.MODE_SILENT.equals(last)
                        ? " · 上次用的" : ""));
        silent.setAllCaps(false);
        silent.setTextSize(16);
        silent.setMinHeight(dp(56));
        Button hd = new Button(this);
        hd.setText("高清模式（流畅，设备会弹录屏确认）"
                + (LiveStream.MODE_HD.equals(last)
                        ? " · 上次用的" : ""));
        hd.setAllCaps(false);
        hd.setTextSize(16);
        hd.setMinHeight(dp(56));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        silent.setLayoutParams(lp);
        hd.setLayoutParams(lp);
        box.addView(silent);
        box.addView(hd);
        TextView note = text("两种都只在同一 Wi-Fi（局域网）可用，"
                + "画面不保存。静默看满 5 分钟自动停；"
                + "高清看满 10 分钟自动停，设备上会显示"
                + "“正在共享屏幕给家长”，也能在设备上停止。",
                13, C_TEXT2, false);
        note.setPadding(0, dp(6), 0, dp(2));
        box.addView(note);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("「" + name + "」实时画面")
                .setView(box)
                .setNegativeButton("取消", null)
                .create();
        silent.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                startLiveViewMode(targetId, name,
                        LiveStream.MODE_SILENT);
            }
        });
        hd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                startLiveViewMode(targetId, name, LiveStream.MODE_HD);
            }
        });
        showStyledNoAutoFocus(dialog, C_GREEN);
    }

    private void startLiveViewMode(String targetId, String name,
                                   String mode) {
        Config.prefs(this).edit().putString("live_mode_last", mode)
                .apply();
        String err = GuardService.startLiveView(this, targetId, name,
                mode);
        if (err.length() > 0) {
            toast(err);
            return;
        }
        showLiveViewer(name, mode);
    }

    private void showLiveViewer(String name, String mode) {
        closeLiveViewer(false);
        liveViewerMode = mode;
        final Dialog dialog = new Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        liveDialog = dialog;
        liveShownSeq = 0;
        liveViewerEnded = false;
        liveFullscreen = false;
        liveBarsVisible = true;
        liveFpsBaseCount = 0;
        liveFpsBaseAt = System.currentTimeMillis();
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        View.OnClickListener toggleBars = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (liveFullscreen) setLiveBarsVisible(!liveBarsVisible);
            }
        };
        root.setOnClickListener(toggleBars);
        if (LiveStream.isHd(mode)) {
            liveSurface = new SurfaceView(this);
            liveSurface.setContentDescription("设备高清实时画面，满屏时点按隐藏或显示控制条");
            liveSurface.getHolder().addCallback(
                    new SurfaceHolder.Callback() {
                        @Override public void surfaceCreated(
                                SurfaceHolder holder) {
                            GuardService.attachHdSurface(
                                    holder.getSurface());
                        }
                        @Override public void surfaceChanged(
                                SurfaceHolder holder, int format,
                                int width, int height) {
                            GuardService.attachHdSurface(
                                    holder.getSurface());
                        }
                        @Override public void surfaceDestroyed(
                                SurfaceHolder holder) {
                            GuardService.detachHdSurface(
                                    holder.getSurface());
                        }
                    });
            FrameLayout.LayoutParams slp =
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            Gravity.CENTER);
            liveSurface.setOnClickListener(toggleBars);
            root.addView(liveSurface, slp);
        } else {
            liveZoom = new ZoomImageView(this, null);
            liveZoom.setContentDescription("设备实时画面，双指缩放，满屏时点按隐藏或显示控制条");
            liveZoom.onSingleTap = new Runnable() {
                @Override public void run() {
                    if (liveFullscreen) setLiveBarsVisible(!liveBarsVisible);
                }
            };
            root.addView(liveZoom, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }

        LinearLayout topBar = new LinearLayout(this);
        liveTopBar = topBar;
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(10), dp(8), dp(10));
        topBar.setBackgroundColor(Color.argb(160, 0, 0, 0));
        liveTitle = text("「" + name + "」· "
                + (LiveStream.isHd(mode) ? "高清" : "静默"),
                16, Color.WHITE, true);
        liveTitle.setSingleLine(true);
        liveTitle.setEllipsize(TextUtils.TruncateAt.END);
        liveTitle.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topBar.addView(liveTitle);
        Button full = new Button(this);
        liveFullButton = full;
        full.setText("横屏满屏");
        full.setTextSize(14);
        full.setTextColor(Color.WHITE);
        full.setAllCaps(false);
        full.setBackground(pressable(
                Color.argb(120, 255, 255, 255), 999,
                Color.argb(120, 255, 255, 255), 0));
        full.setMinHeight(dp(48));
        full.setPadding(dp(12), dp(6), dp(12), dp(6));
        full.setContentDescription("横屏满屏观看实时画面");
        full.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setLiveFullscreen(!liveFullscreen);
            }
        });
        topBar.addView(full);
        Button close = new Button(this);
        close.setText("✕ 关闭");
        close.setTextSize(16);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setTextColor(Color.WHITE);
        close.setAllCaps(false);
        close.setBackground(pressable(C_RED, 999, C_RED, 0));
        close.setMinHeight(dp(48));
        close.setMinWidth(dp(76));
        close.setPadding(dp(16), dp(6), dp(16), dp(6));
        close.setContentDescription("关闭实时画面");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        topBar.addView(close);
        root.addView(topBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        liveMeta = text("正在连接…", 14,
                Color.argb(230, 255, 255, 255), false);
        liveMeta.setGravity(Gravity.CENTER);
        liveMeta.setMaxLines(14);
        liveMeta.setEllipsize(TextUtils.TruncateAt.END);
        liveMeta.setPadding(dp(12), dp(10), dp(12), dp(14));
        liveMeta.setBackgroundColor(Color.argb(140, 0, 0, 0));
        root.addView(liveMeta, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // Closing the viewer (button or back) stops the stream
        // immediately; frames are never saved.
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                boolean superseded = liveDialog != null
                        && liveDialog != dialog;
                if (liveDialog == dialog) {
                    liveDialog = null;
                    liveZoom = null;
                    liveSurface = null;
                    liveTitle = null;
                    liveMeta = null;
                    liveTopBar = null;
                    liveFullButton = null;
                }
                if (!superseded) {
                    exitLiveFullscreenUi();
                    GuardService.stopLiveView(MainActivity.this);
                    if (pendingHomeRebuild
                            && Config.isConfigured(MainActivity.this)) {
                        pendingHomeRebuild = false;
                        showHome();
                    }
                }
            }
        });
        dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override public boolean onKey(DialogInterface d,
                    int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP
                        && liveFullscreen) {
                    setLiveFullscreen(false);
                    return true;
                }
                return false;
            }
        });
        dialog.setContentView(root);
        dialog.show();
        updateLiveViewer();
    }

    private void closeLiveViewer(boolean stopStream) {
        if (liveDialog != null) {
            Dialog d = liveDialog;
            liveDialog = null;
            liveZoom = null;
            liveSurface = null;
            liveTitle = null;
            liveMeta = null;
            liveTopBar = null;
            liveFullButton = null;
            exitLiveFullscreenUi();
            try { d.dismiss(); } catch (Exception ignored) {}
        }
        if (stopStream) GuardService.stopLiveView(this);
    }


    /** 横屏满屏: landscape + immersive system bars; the video
     *  letterboxes to fill the screen keeping aspect. Tap the
     *  picture to hide/show the control bars; back or the button
     *  exits and restores orientation. Stream session untouched. */
    private void setLiveFullscreen(boolean on) {
        if (liveDialog == null) return;
        if (on && !liveFullscreen) {
            livePrevPortrait = getResources().getConfiguration()
                    .orientation
                    == Configuration.ORIENTATION_PORTRAIT;
            liveRestoreOrientationPending = false;
        }
        liveFullscreen = on;
        if (liveFullButton != null) {
            liveFullButton.setText(on ? "退出满屏" : "横屏满屏");
            liveFullButton.setContentDescription(on
                    ? "退出横屏满屏" : "横屏满屏观看实时画面");
        }
        setLiveBarsVisible(true);
        try {
            if (on) {
                setRequestedOrientation(ActivityInfo
                        .SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            } else if (livePrevPortrait) {
                // Force back to portrait first (sensor alone would
                // stay landscape while held sideways), then release
                // the lock once portrait is reached.
                liveRestoreOrientationPending = true;
                setRequestedOrientation(ActivityInfo
                        .SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            } else {
                setRequestedOrientation(ActivityInfo
                        .SCREEN_ORIENTATION_UNSPECIFIED);
            }
        } catch (Exception ignored) {}
        applyLiveImmersive(on);
    }

    private void exitLiveFullscreenUi() {
        if (!liveFullscreen) return;
        liveFullscreen = false;
        liveBarsVisible = true;
        try {
            if (livePrevPortrait) {
                liveRestoreOrientationPending = true;
                setRequestedOrientation(ActivityInfo
                        .SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            } else {
                setRequestedOrientation(ActivityInfo
                        .SCREEN_ORIENTATION_UNSPECIFIED);
            }
        } catch (Exception ignored) {}
        applyLiveImmersive(false);
    }

    private void setLiveBarsVisible(boolean visible) {
        liveBarsVisible = visible;
        int vis = visible ? View.VISIBLE : View.GONE;
        if (liveTopBar != null) liveTopBar.setVisibility(vis);
        if (liveMeta != null) liveMeta.setVisibility(vis);
    }

    private void applyLiveImmersive(boolean on) {
        try {
            Window w = liveDialog != null
                    ? liveDialog.getWindow() : getWindow();
            if (w == null) return;
            View decor = w.getDecorView();
            if (on) {
                decor.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            } else {
                decor.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        } catch (Exception ignored) {}
    }

    /** Refresh the live viewer from GuardService state. Called on
     *  every service broadcast (frame arrival) and the 1s ticker
     *  (countdown / timeouts). No-op when not watching. */
    private void updateLiveViewer() {
        if (liveDialog == null || liveMeta == null) return;
        if (liveViewerEnded) {
            if (LiveStream.isHd(liveViewerMode)) fitLiveSurface();
            return;
        }
        long now = System.currentTimeMillis();
        // Session limits, enforced monitor-side too.
        if (GuardService.liveViewActive()
                && LiveStream.sessionExpired(liveViewerMode,
                        GuardService.liveStartedAt, now)) {
            GuardService.stopLiveView(this);
            liveViewerEnded = true;
            setLiveBarsVisible(true);
            liveMeta.setText("已看满 "
                    + (LiveStream.isHd(liveViewerMode) ? "10" : "5")
                    + " 分钟，实时画面自动停止，"
                    + "想继续看请关掉后重新点“实时画面”");
            return;
        }
        if (GuardService.liveViewActive()
                && LiveStream.firstFrameTimedOut(liveViewerMode,
                        GuardService.liveStartedAt,
                        GuardService.liveFirstFrameAt, now)) {
            String stage = GuardService.liveStage;
            GuardService.stopLiveView(this);
            liveViewerEnded = true;
            setLiveBarsVisible(true);
            liveMeta.setText((LiveStream.isHd(liveViewerMode)
                    ? "一直没有画面：设备可能还没点“允许”共享屏幕，"
                            + "或被监控端还是旧版本，请更新被监控端"
                            + "后再试（也要确认它亮屏）"
                    : "一直没有画面：请确认被监控端已更新、亮屏、"
                            + "无障碍已开启")
                    + (stage.length() > 0
                            ? "\n卡在：" + stage : ""));
            return;
        }
        if (LiveStream.isHd(liveViewerMode)) {
            fitLiveSurface();
        }
        byte[] jpeg = GuardService.liveFrameJpeg;
        long seq = GuardService.liveFrameSeq;
        if (jpeg != null && seq != liveShownSeq && liveZoom != null) {
            Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0,
                    jpeg.length);
            if (bmp != null) {
                liveZoom.setFrameBitmap(bmp);
                liveShownSeq = seq;
            }
        }
        if ("error".equals(GuardService.liveState)) {
            setLiveBarsVisible(true);
            liveMeta.setText(GuardService.liveError.length() > 0
                    ? GuardService.liveError : "实时画面已停止");
            return;
        }
        if (GuardService.liveFirstFrameAt == 0) {
            liveMeta.setText(GuardService.liveStatusNote.length() > 0
                    ? GuardService.liveStatusNote
                    : "正在连接「" + GuardService.liveDeviceName
                            + "」…（局域网直连）");
            return;
        }
        // Actual fps over a rolling window (system screenshot
        // rate-limit usually caps this around 1-2 fps).
        long count = GuardService.liveFrameCount;
        double fps = 0;
        if (now - liveFpsBaseAt >= 3000L) {
            fps = (count - liveFpsBaseCount) * 1000.0
                    / Math.max(1L, now - liveFpsBaseAt);
            liveFpsBaseCount = count;
            liveFpsBaseAt = now;
        }
        long ageSec = Math.max(0L,
                (now - GuardService.liveLastFrameAt) / 1000L);
        long remain = LiveStream.remainingSec(liveViewerMode,
                GuardService.liveStartedAt, now);
        StringBuilder sb = new StringBuilder();
        sb.append(LiveStream.isHd(liveViewerMode)
                ? "高清实时画面 · 局域网 · 不保存"
                : "静默实时画面 · 局域网 · 不保存");
        if (fps > 0) {
            sb.append(" · 约 ").append(String.format(Locale.CHINA,
                    "%.1f", fps)).append(" 帧/秒");
        }
        if (ageSec >= 3) sb.append(" · 画面 ").append(ageSec)
                .append(" 秒前");
        if (GuardService.liveStatusNote.length() > 0) {
            sb.append(" · ").append(GuardService.liveStatusNote);
        }
        sb.append(" · 还可看 ").append(remain / 60).append(":")
                .append(String.format(Locale.CHINA, "%02d", remain % 60));
        liveMeta.setText(sb.toString());
    }

    /** Keep HD video aspect: letterbox the SurfaceView. */
    private void fitLiveSurface() {
        if (liveSurface == null || liveDialog == null) return;
        int vw = GuardService.hdVideoWidth();
        int vh = GuardService.hdVideoHeight();
        View parent = (View) liveSurface.getParent();
        if (vw <= 0 || vh <= 0 || parent == null) return;
        int pw = parent.getWidth();
        int ph = parent.getHeight();
        if (pw <= 0 || ph <= 0) return;
        float scale = Math.min((float) pw / vw, (float) ph / vh);
        int w = Math.max(1, Math.round(vw * scale));
        int h = Math.max(1, Math.round(vh * scale));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)
                liveSurface.getLayoutParams();
        if (lp.width != w || lp.height != h) {
            lp.width = w;
            lp.height = h;
            lp.gravity = Gravity.CENTER;
            liveSurface.setLayoutParams(lp);
        }
    }

    private void paintShotButton(Button b, JSONObject entry, boolean pending) {
        if (b == null) return;
        boolean switched = entry != null && entry.optBoolean("role_switched", false);
        // Monitor-page button is one of three in a compact row, so its
        // stage labels are short; the 截图 page keeps full wording.
        boolean compact = b == screenshotButton;
        if (pending) {
            b.setEnabled(false);
            if (GuardService.shotTotalChunks > 0) {
                b.setText("接收中 " + GuardService.shotReceivedChunks
                        + "/" + GuardService.shotTotalChunks + "…");
            } else if ("started".equals(GuardService.shotStage)) {
                b.setText(compact ? "截取中…" : "设备已收到，正在截取…");
            } else {
                b.setText(compact ? "等待确认…" : "请求已发，等待设备确认…");
            }
        } else {
            b.setEnabled(entry != null && !switched);
            b.setText(switched ? (compact ? "已切换角色" : "该设备已切换为监控端")
                    : b == shotPageButton ? "截取当前画面"
                    : "截图巡查（长按查看）");
        }
    }

    private void updateScreenshotUi(JSONObject entry, String selName) {
        String selId = entry == null ? "" : resolvedSelectedDeviceId();
        boolean pending = GuardService.screenshotPending();
        paintShotButton(screenshotButton, entry, pending);
        paintShotButton(shotPageButton, entry, pending);
        if (liveButton != null) {
            boolean switched = entry != null
                    && entry.optBoolean("role_switched", false);
            liveButton.setEnabled(entry != null && !switched);
            liveButton.setText("实时画面");
        }
        if (tvShotDevice != null) {
            tvShotDevice.setText(entry == null
                    ? "当前设备：暂无（等设备上报）"
                    : "当前设备：「" + selName + "」"
                            + (entry.optBoolean("role_switched", false)
                                    ? "（已切换为监控端）" : ""));
        }
        if (tvShotStatus != null) {
            if (pending) {
                long waited = Math.max(0,
                        (System.currentTimeMillis() - GuardService.shotPendingSince) / 1000);
                String shotVia = "lan".equals(GuardService.shotTransport)
                        ? "（局域网直连）"
                        : "mqtt".equals(GuardService.shotTransport)
                                ? "（互联网中转）" : "";
                tvShotStatus.setText(GuardService.shotTotalChunks > 0
                        ? "正在接收「" + GuardService.shotPendingDeviceName
                                + "」的截图" + shotVia + " "
                                + GuardService.shotReceivedChunks
                                + "/" + GuardService.shotTotalChunks + "（已等 " + waited + " 秒）"
                        : "started".equals(GuardService.shotStage)
                        ? "「" + GuardService.shotPendingDeviceName
                                + "」已收到命令，正在截取回传…（已等 " + waited + " 秒）"
                        : "截图请求已发，等待「" + GuardService.shotPendingDeviceName
                                + "」确认收到…（已等 " + waited + " 秒）");
                tvShotStatus.setTextColor(C_AMBER);
            } else if (GuardService.shotLastError.length() > 0) {
                tvShotStatus.setText("❌ " + GuardService.shotLastError);
                tvShotStatus.setTextColor(C_RED);
            } else {
                tvShotStatus.setText("点“截取当前画面”，这里会显示选中设备的当前画面。");
                tvShotStatus.setTextColor(C_TEXT2);
            }
        }

        // Latest stored screenshot for the selected device.
        File file = selId.length() == 0 ? null : GuardService.screenshotFile(this, selId);
        long ts = selId.length() == 0 ? 0 : GuardService.latestScreenshotTs(this, selId);
        boolean hasShot = file != null && file.exists() && file.length() > 0;
        // v3.4.7: a screenshot just arrived -> open the viewer
        // page immediately instead of leaving the user to hunt.
        if (GuardService.shotCompletedAt > autoOpenedShotAt
                && GuardService.shotCompletedAt > 0) {
            autoOpenedShotAt = GuardService.shotCompletedAt;
            if (GuardService.shotCompletedDeviceId.equals(selId)
                    && hasShot) {
                toast("已收到「" + selName + "」的截图");
                selectPage(PAGE_SHOT);
            }
        }
        String key = selId + "|" + ts + "|" + (hasShot ? file.lastModified() : 0);
        if (!key.equals(shownShotKey)) {
            shownShotKey = key;
            if (hasShot) {
                Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bmp != null) {
                    ivShot.setImageBitmap(bmp);
                    ivShot.setVisibility(View.VISIBLE);
                } else {
                    ivShot.setVisibility(View.GONE);
                    hasShot = false;
                }
            } else {
                ivShot.setImageBitmap(null);
                ivShot.setVisibility(View.GONE);
            }
            if (tvShotMeta != null) {
                tvShotMeta.setText(hasShot
                        ? "「" + selName + "」· 拍摄于 "
                                + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                                        .format(new Date(ts))
                                + " · 点图片全屏放大（双指缩放）"
                        : (entry == null ? "还没有设备，先等设备上报"
                                : "「" + selName + "」还没有截图，点“截取当前画面”截一张"));
            }
            if (saveShotButton != null) {
                saveShotButton.setVisibility(hasShot ? View.VISIBLE : View.GONE);
            }
            if (deleteShotButton != null) {
                deleteShotButton.setVisibility(hasShot ? View.VISIBLE : View.GONE);
            }
        }
    }

    /** Fullscreen in-app viewer: pinch zoom, drag pan, double-tap
     *  toggle — no need to save to the album just to read the text. */
    private void showScreenshotLarge() {
        final String selId = resolvedSelectedDeviceId();
        if (selId.length() == 0) return;
        File file = GuardService.screenshotFile(this, selId);
        if (!file.exists()) return;
        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bmp == null) { toast("截图文件读取失败"); return; }
        JSONObject entry = selectedDeviceEntry();
        String name = entry == null ? "设备" : entry.optString("name", "设备");
        long ts = GuardService.latestScreenshotTs(this, selId);

        final Dialog dialog = new Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        ZoomImageView zoom = new ZoomImageView(this, bmp);
        root.addView(zoom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(10), dp(8), dp(10));
        topBar.setBackgroundColor(Color.argb(160, 0, 0, 0));
        TextView title = text("「" + name + "」 "
                + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)
                        .format(new Date(ts)), 16, Color.WHITE, true);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topBar.addView(title);
        Button close = new Button(this);
        close.setText("✕ 关闭");
        close.setTextSize(15);
        close.setTextColor(Color.WHITE);
        close.setAllCaps(false);
        close.setBackground(pressable(Color.rgb(51, 65, 85), 999,
                Color.rgb(51, 65, 85), 0));
        close.setMinHeight(dp(44));
        close.setPadding(dp(16), dp(6), dp(16), dp(6));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        Button delete = new Button(this);
        delete.setText("🗑 删除");
        delete.setTextSize(15);
        delete.setTextColor(Color.WHITE);
        delete.setAllCaps(false);
        delete.setBackground(pressable(C_RED, 999, C_RED, 0));
        delete.setMinHeight(dp(44));
        delete.setPadding(dp(16), dp(6), dp(16), dp(6));
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        delLp.setMargins(0, 0, dp(8), 0);
        delete.setLayoutParams(delLp);
        delete.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                GuardService.deleteStoredScreenshot(MainActivity.this, selId);
                shownShotKey = "";
                toast("截图已删除");
                dialog.dismiss();
                updateDashboard();
            }
        });
        topBar.addView(delete);
        topBar.addView(close);
        // 看完即删： closing the fullscreen viewer deletes the image.
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (Config.SHOT_KEEP_VIEW_ONCE.equals(
                        Config.screenshotRetention(MainActivity.this))) {
                    GuardService.deleteStoredScreenshot(
                            MainActivity.this, selId);
                    shownShotKey = "";
                    updateDashboard();
                }
            }
        });
        root.addView(topBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        TextView hint = text("双指缩放 · 拖动查看 · 双击放大/还原", 13,
                Color.argb(220, 255, 255, 255), false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(12), dp(8), dp(12), dp(14));
        root.addView(hint, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        dialog.setContentView(root);
        dialog.show();
    }

    /**
     * Minimal pinch-zoom ImageView (no third-party deps): fit-center
     * base scale, pinch to zoom around the focal point, drag to pan
     * with bounds clamping, double-tap toggles fit / 2.5x.
     */
    private class ZoomImageView extends ImageView {
        private final Matrix matrix = new Matrix();
        private final ScaleGestureDetector scaleDetector;
        private final GestureDetector gestureDetector;
        private float baseScale = 1f;
        private float lastX, lastY;
        private boolean dragging;
        private int frameW, frameH;
        Runnable onSingleTap;

        ZoomImageView(Context ctx, Bitmap bmp) {
            super(ctx);
            setScaleType(ScaleType.MATRIX);
            if (bmp != null) {
                frameW = bmp.getWidth();
                frameH = bmp.getHeight();
                setImageBitmap(bmp);
            }
            scaleDetector = new ScaleGestureDetector(ctx,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScale(ScaleGestureDetector d) {
                            float cur = currentScale();
                            float target = Math.max(baseScale,
                                    Math.min(baseScale * 6f,
                                            cur * d.getScaleFactor()));
                            float factor = target / cur;
                            matrix.postScale(factor, factor,
                                    d.getFocusX(), d.getFocusY());
                            clamp();
                            setImageMatrix(matrix);
                            return true;
                        }
                    });
            gestureDetector = new GestureDetector(ctx,
                    new GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (onSingleTap != null) onSingleTap.run();
                        return true;
                    }
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                            if (currentScale() > baseScale * 1.05f) {
                                fit();
                            } else {
                                float factor = (baseScale * 2.5f)
                                        / currentScale();
                                matrix.postScale(factor, factor,
                                        e.getX(), e.getY());
                                clamp();
                                setImageMatrix(matrix);
                            }
                            return true;
                        }
                    });
        }

        /** Live stream: swap in the newest frame. Same size keeps
         *  the current zoom/pan; a size change (rotation on the
         *  other end) refits. Old bitmap is left for GC (the
         *  ImageView may still be drawing it this frame). */
        void setFrameBitmap(Bitmap bmp) {
            if (bmp == null) return;
            boolean sizeChanged = bmp.getWidth() != frameW
                    || bmp.getHeight() != frameH;
            frameW = bmp.getWidth();
            frameH = bmp.getHeight();
            setImageBitmap(bmp);
            if (sizeChanged || getWidth() == 0) {
                if (getWidth() > 0) fit();
            } else {
                clamp();
                setImageMatrix(matrix);
            }
        }

        private float currentScale() {
            float[] v = new float[9];
            matrix.getValues(v);
            return v[Matrix.MSCALE_X];
        }

        private void fit() {
            if (getDrawable() == null || getWidth() == 0) return;
            int bw = getDrawable().getIntrinsicWidth();
            int bh = getDrawable().getIntrinsicHeight();
            if (bw <= 0 || bh <= 0) return;
            baseScale = Math.min((float) getWidth() / bw,
                    (float) getHeight() / bh);
            matrix.reset();
            matrix.postScale(baseScale, baseScale);
            matrix.postTranslate((getWidth() - bw * baseScale) / 2f,
                    (getHeight() - bh * baseScale) / 2f);
            setImageMatrix(matrix);
        }

        private void clamp() {
            if (getDrawable() == null) return;
            RectF rect = new RectF(0, 0,
                    getDrawable().getIntrinsicWidth(),
                    getDrawable().getIntrinsicHeight());
            matrix.mapRect(rect);
            float dx = 0, dy = 0;
            if (rect.width() <= getWidth()) {
                dx = (getWidth() - rect.width()) / 2f - rect.left;
            } else if (rect.left > 0) {
                dx = -rect.left;
            } else if (rect.right < getWidth()) {
                dx = getWidth() - rect.right;
            }
            if (rect.height() <= getHeight()) {
                dy = (getHeight() - rect.height()) / 2f - rect.top;
            } else if (rect.top > 0) {
                dy = -rect.top;
            } else if (rect.bottom < getHeight()) {
                dy = getHeight() - rect.bottom;
            }
            matrix.postTranslate(dx, dy);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            // First layout or rotation while at fit scale: refit.
            // Zoomed in: keep the zoom, just re-clamp to new bounds.
            if (ow == 0 || currentScale() <= baseScale * 1.05f) fit();
            else { clamp(); setImageMatrix(matrix); }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            scaleDetector.onTouchEvent(e);
            gestureDetector.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX();
                    lastY = e.getY();
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (dragging && !scaleDetector.isInProgress()
                            && e.getPointerCount() == 1) {
                        matrix.postTranslate(e.getX() - lastX,
                                e.getY() - lastY);
                        clamp();
                        setImageMatrix(matrix);
                    }
                    lastX = e.getX();
                    lastY = e.getY();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    break;
                default:
                    break;
            }
            return true;
        }
    }

    private void deleteCurrentScreenshot() {
        String selId = resolvedSelectedDeviceId();
        if (selId.length() == 0) { toast("没有选中的设备"); return; }
        GuardService.deleteStoredScreenshot(this, selId);
        shownShotKey = "";
        toast("截图已删除");
        updateDashboard();
    }

    private void saveScreenshotToGallery() {
        String selId = resolvedSelectedDeviceId();
        if (selId.length() == 0) { toast("没有选中的设备"); return; }
        File file = GuardService.screenshotFile(this, selId);
        if (!file.exists()) { toast("还没有截图可保存"); return; }
        JSONObject entry = selectedDeviceEntry();
        String name = entry == null ? "设备" : entry.optString("name", "设备");
        long ts = GuardService.latestScreenshotTs(this, selId);
        String fileName = "学伴守护截图_" + name + "_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA)
                        .format(new Date(ts > 0 ? ts : System.currentTimeMillis()))
                + ".jpg";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/学伴守护");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        MediaStore.Images.Media.getContentUri(
                                MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
                if (uri == null) throw new Exception("相册写入失败");
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new Exception("相册写入失败");
                try { copyFile(file, out); } finally { out.close(); }
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
                toast("已保存到相册（Pictures/学伴守护）");
            } else {
                if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{
                            Manifest.permission.WRITE_EXTERNAL_STORAGE}, 43);
                    toast("请允许存储权限后再点保存");
                    return;
                }
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES), "学伴守护");
                if (!dir.exists()) dir.mkdirs();
                File dest = new File(dir, fileName);
                OutputStream out = new FileOutputStream(dest);
                try { copyFile(file, out); } finally { out.close(); }
                android.media.MediaScannerConnection.scanFile(
                        this, new String[]{dest.getAbsolutePath()},
                        new String[]{"image/jpeg"}, null);
                toast("已保存到相册（Pictures/学伴守护）");
            }
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
        }
    }

    private void copyFile(File src, OutputStream out) throws Exception {
        FileInputStream in = new FileInputStream(src);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            in.close();
        }
    }
    // ---------- multi-device registry (control end) ----------

    private JSONObject knownDevices() {
        try { return new JSONObject(Config.devicesJson(this)); }
        catch (Exception e) { return new JSONObject(); }
    }

    /** Stored selection if still known, else most recently active device. */
    private String resolvedSelectedDeviceId() {
        JSONObject devices = knownDevices();
        String stored = Config.selectedDeviceId(this);
        if (stored.length() > 0 && devices.has(stored)) return stored;
        String best = "";
        long bestSeen = -1;
        java.util.Iterator<String> keys = devices.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            JSONObject entry = devices.optJSONObject(id);
            long seen = entry == null ? 0 : entry.optLong("last_seen", 0);
            if (seen > bestSeen) { bestSeen = seen; best = id; }
        }
        if (best.length() > 0) Config.setSelectedDeviceId(this, best);
        return best;
    }

    private JSONObject selectedDeviceEntry() {
        String id = resolvedSelectedDeviceId();
        if (id.length() == 0) return null;
        return knownDevices().optJSONObject(id);
    }

    /** Settings entry for 删除设备 (v3.3.1, moved off monitor page). */
    private void showDeleteDevicePicker() {
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            java.util.List<String> ids = new ArrayList<String>();
            java.util.List<String> names = new ArrayList<String>();
            java.util.Iterator<String> keys = devices.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                JSONObject e = devices.optJSONObject(id);
                ids.add(id);
                names.add(e == null ? "设备"
                        : e.optString("name", "设备"));
            }
            if (ids.isEmpty()) {
                toast("没有可删除的设备");
                return;
            }
            final String[] labels = names.toArray(new String[0]);
            showStyled(new AlertDialog.Builder(this)
                    .setTitle("删除哪台设备？")
                    .setItems(labels,
                            new DialogInterface.OnClickListener() {
                                @Override public void onClick(
                                        DialogInterface d, int which) {
                                    confirmDeleteDevice(ids.get(which),
                                            labels[which]);
                                }
                            })
                    .setNegativeButton("取消", null)
                    .create(), C_RED);
        } catch (Exception e) {
            toast("读取设备列表失败");
        }
    }

    private void confirmDeleteDevice(final String id, final String name) {
        if (!categoryUnlocked(Config.SCOPE_ROLE_DELETE)) {
            requireOpPin(Config.SCOPE_ROLE_DELETE, new Runnable() {
                @Override public void run() { confirmDeleteDevice(id, name); }
            });
            return;
        }
        showStyled(new AlertDialog.Builder(this)
                .setTitle("删除设备「" + name + "」？")
                .setMessage("将把「" + name + "」从这台设备的设备列表中移除。"
                        + "这不会卸载设备上的应用，也不会停止设备的守护；"
                        + "如果那台设备之后又上报，它会作为新设备重新出现。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        deleteDevice(id, name);
                    }
                })
                .setNegativeButton("取消", null)
                .create(), C_RED);
    }

    private void deleteDevice(String id, String name) {
        try {
            JSONObject devices = knownDevices();
            devices.remove(id);
            Config.setDevicesJson(this, devices.toString());
            GuardService.deleteStoredScreenshot(this, id);
            Config.clearAppListCache(this, id);
            try {
                JSONObject pending = new JSONObject(
                        Config.pendingBlacklistSyncs(this));
                pending.remove(id);
                Config.setPendingBlacklistSyncs(this, pending.toString());
            } catch (Exception ignored) {}
            if (id.equals(blLoadedDeviceId)) blLoadedDeviceId = "";
            if (id.equals(Config.selectedDeviceId(this))) {
                Config.setSelectedDeviceId(this, "");
            }
            lastSelectorKey = "";
            lastVisibleJson = "";
            toast("已删除设备「" + name + "」");
            updateDashboard();
        } catch (Exception e) {
            toast("删除失败：" + e.getMessage());
        }
    }

    private void rebuildDeviceSelector() {
        if (deviceSelector == null) return;
        final JSONObject devices = knownDevices();
        String selectedId = resolvedSelectedDeviceId();
        long now = System.currentTimeMillis();
        boolean waiting = !GuardService.anyTransportConnected()
                || (GuardService.mqttConnected
                        && GuardService.connectedSince > 0
                        && now - GuardService.connectedSince < 30000
                        && GuardService.lanLinkCount() == 0);
        StringBuilder sig = new StringBuilder(selectedId)
                .append(waiting ? "|waiting" : "|live")
                .append(GuardService.networkAvailable ? "|net" : "|nonet");
        java.util.List<String> ids = new java.util.ArrayList<String>();
        java.util.Iterator<String> keys = devices.keys();
        while (keys.hasNext()) ids.add(keys.next());
        java.util.Collections.sort(ids, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                JSONObject ea = devices.optJSONObject(a);
                JSONObject eb = devices.optJSONObject(b);
                String na = ea == null ? a : ea.optString("name", a);
                String nb = eb == null ? b : eb.optString("name", b);
                return na.compareTo(nb);
            }
        });
        for (String id : ids) {
            JSONObject e = devices.optJSONObject(id);
            if (e == null) continue;
            boolean online = now - e.optLong("last_seen", 0) <= 60000;
            JSONObject st = e.optJSONObject("state");
            sig.append('|').append(id).append(':').append(e.optString("name", ""))
                    .append(':').append(online ? 1 : 0)
                    .append(':').append(GuardService.lanConnectedTo(id) ? 1 : 0)
                    .append(':').append(e.optBoolean("role_switched", false) ? 1 : 0)
                    .append(':').append(st == null ? "" : st.optString("label", ""))
                    .append(st != null && st.optBoolean("studyOn", false) ? ":study" : "")
                    .append(st != null && st.optLong("restUntil", 0) > now ? ":rest" : "")
                    .append(st != null && st.optLong("pomoEndAt", 0) > now
                            ? ":pomo" + st.optString("pomoPhase", "")
                                    + ((st.optLong("pomoEndAt", 0) - now)
                                            / 60000)
                            : "")
                    .append(':').append(st != null && Config.cachedIcon(this,
                            st.optString("pkg", "")) != null ? 1 : 0);
        }
        if (sig.toString().equals(lastSelectorKey)) return;
        lastSelectorKey = sig.toString();
        deviceSelector.removeAllViews();
        // Tab widths: equal share of the strip for up to 3 devices
        // (the common 2-tablet case splits exactly in half); more
        // devices get fixed-width tabs and the strip scrolls sideways.
        // Tabs span the sheet width (full content width).
        int stripInner = getResources().getDisplayMetrics().widthPixels
                - dp((isWide() ? sidePadDp() : monitorSidePadDp()) * 2)
                - dp(12);
        int count = Math.max(1, ids.size());
        int tabWidth = count <= 3
                ? (stripInner - dp(4) * (count - 1)) / count
                : dp(150);
        // v1.0.0 fix: badge row only when some tab needs it; otherwise
        // tabs shrink to title height (no blank second row).
        boolean anyBadge = false;
        for (String bid : ids) {
            JSONObject be = devices.optJSONObject(bid);
            if (be == null) continue;
            boolean bonline = now - be.optLong("last_seen", 0) <= 60000;
            JSONObject bst = be.optJSONObject("state");
            if (be.optBoolean("role_switched", false) || !bonline
                    || (bst != null && (bst.optLong("restUntil", 0) > now
                    || bst.optLong("pomoEndAt", 0) > now
                    || bst.optBoolean("studyOn", false)))) {
                anyBadge = true; break;
            }
        }
        if (ids.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(14), dp(8), dp(14), dp(8));
            empty.setBackground(roundedTop(C_CARD, 14, 0, 0));
            empty.setLayoutParams(new LinearLayout.LayoutParams(
                    stripInner, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView emptyTitle = text("暂无设备", 15, C_TEXT, true);
            emptyTitle.setGravity(Gravity.CENTER);
            empty.addView(emptyTitle);
            TextView emptySub = text("设备设置好被控制端后，会自动出现在这里",
                    13, C_TEXT2, false);
            emptySub.setGravity(Gravity.CENTER);
            empty.addView(emptySub);
            deviceSelector.addView(empty);
            return;
        }
        for (int idx = 0; idx < ids.size(); idx++) {
            final String id = ids.get(idx);
            JSONObject e = devices.optJSONObject(id);
            if (e == null) continue;
            boolean online = now - e.optLong("last_seen", 0) <= 60000;
            JSONObject st = e.optJSONObject("state");
            String cur = st == null ? "" : st.optString("label", "");
            boolean selected = id.equals(selectedId);
            boolean switched = e.optBoolean("role_switched", false);
            final String deviceName = e.optString("name", "设备");

            // One tab: dot + name, current app underneath, underline
            // indicator. Selected = raised white pill, unselected =
            // flat on the track so the active tab is obvious.
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(dp(8), dp(5), dp(8), dp(5));
            // Selected: same C_CARD as sheet, top corners only,
            // bottom overlaps sheet border (merge). Unselected:
            // recessed C_TAB_BG, shorter (top margin), muted.
            // Selected tab: no stroke/elevation, same fill as sheet
            // and overlapping it, so tab+page are truly one piece
            // (stroke bottom edge read as a divider line).
            tab.setBackground(selected
                    ? roundedTop(C_CARD, 14, 0, 0)
                    : roundedTop(C_TAB_BG, 12, C_BORDER, 1));
            tab.setElevation(0);
            tab.setClickable(true);
            tab.setContentDescription("设备标签：" + deviceName
                    + (switched ? "，已切换为监控端"
                            : online ? (GuardService.lanConnectedTo(id)
                                    ? "，已连接，局域网" : "，已连接，互联网")
                            : "，离线")
                    + (selected ? "，已选中" : ""));
            // v3.4.1: every tab the same height/top edge — a badge
            // （已离线/白名单模式中） on one device must not make its
            // tab taller than the others.
            // v1.1.0: 58dp clipped the badge text vertically on
            // real devices (status column + badge + padding exceed
            // it, worse with larger system font). Height now fits
            // both rows and grows with font scale; all tabs share
            // it so tops stay aligned.
            float fontScale = getResources().getConfiguration().fontScale;
            int tabHeightDp = anyBadge
                    ? Math.round(64 * Math.max(1f, fontScale))
                    : Math.round(46 * Math.max(1f, fontScale));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    tabWidth, dp(tabHeightDp));
            lp.setMargins(idx > 0 ? dp(4) : 0, 0, 0,
                    selected ? -dp(2) : 0);
            tab.setLayoutParams(lp);

            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER);
            // Status column at tab top-left: green/red dot (connected/
            // offline) with WiFi (LAN) or cloud (internet relay)
            // icon underneath it.
            LinearLayout statusCol = new LinearLayout(this);
            statusCol.setOrientation(LinearLayout.VERTICAL);
            statusCol.setGravity(Gravity.CENTER);
            TextView dot = text("●", 10,
                    switched ? C_AMBER : online ? C_GREEN : C_RED, false);
            dot.setGravity(Gravity.CENTER);
            dot.setIncludeFontPadding(false);
            statusCol.addView(dot);
            if (!switched && online) {
                boolean lanDot = GuardService.lanConnectedTo(id);
                ImageView transportDot = new ImageView(this);
                transportDot.setImageDrawable(Icons.drawable(this,
                        lanDot ? "wifi" : "cloud",
                        lanDot ? C_GREEN : C_AMBER, 14));
                transportDot.setContentDescription(
                        lanDot ? "局域网连接" : "互联网连接");
                statusCol.addView(transportDot);
            }
            titleRow.addView(statusCol);
            TextView nameTv = text(deviceName, 15,
                    selected ? C_TEXT : C_TAB_TEXT, selected);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            nameTv.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            nameTv.setGravity(Gravity.CENTER);
            titleRow.addView(nameTv);
            tab.addView(titleRow);

            // v3.4.0: tab = status dot + name + persistent badge
            // （学习中/休息中/离线/监控端）, no current-app repeat.
            String badge = null;
            int badgeColor = C_TEXT2;
            if (switched) {
                badge = "监控端";
            } else if (!online) {
                badge = waiting ? "等待连接" : "离线";
                badgeColor = C_RED_TX;
            } else if (st != null
                    && st.optLong("restUntil", 0)
                            > System.currentTimeMillis()) {
                badge = "休息中";
                badgeColor = C_AMBER_TX;
            } else if (st != null
                    && st.optLong("pomoEndAt", 0)
                            > System.currentTimeMillis()) {
                boolean pomoBreak = "break".equals(
                        st.optString("pomoPhase", ""));
                badge = (pomoBreak ? "番茄休息·还剩" : "番茄专注·还剩")
                        + Math.max(1, (st.optLong("pomoEndAt", 0)
                                - System.currentTimeMillis()) / 60000 + 1)
                        + "分";
                badgeColor = C_RED;
            } else if (st != null && st.optBoolean("studyOn", false)) {
                badge = "白名单模式中";
                badgeColor = C_GREEN_TX;
            }
            if (badge == null && anyBadge) {
                // Reserve the badge row so titles align across tabs.
                TextView spacer = text(" ", 13, C_TEXT2, false);
                spacer.setPadding(dp(8), dp(2), dp(8), dp(2));
                spacer.setIncludeFontPadding(false);
                LinearLayout.LayoutParams slp =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                slp.setMargins(0, dp(3), 0, dp(1));
                slp.gravity = Gravity.CENTER_HORIZONTAL;
                spacer.setLayoutParams(slp);
                tab.addView(spacer);
            }
            if (badge != null) {
                TextView badgeTv = text(badge, 13, badgeColor, true);
                badgeTv.setGravity(Gravity.CENTER);
                badgeTv.setSingleLine(true);
                badgeTv.setPadding(dp(8), dp(2), dp(8), dp(2));
                badgeTv.setIncludeFontPadding(false);
                badgeTv.setBackground(rounded(C_SURFACE, 999,
                        C_BORDER, 1));
                LinearLayout.LayoutParams blp2 =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                blp2.setMargins(0, dp(3), 0, dp(1));
                blp2.gravity = Gravity.CENTER_HORIZONTAL;
                badgeTv.setLayoutParams(blp2);
                tab.addView(badgeTv);
            }

            tab.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // Switching device stops any live view first, so
                    // frames can never land on the wrong device tab.
                    closeLiveViewer(true);
                    Config.setSelectedDeviceId(MainActivity.this, id);
                    lastSelectorKey = "";
                    lastVisibleJson = "";
                    animateNextTab = true;
                    updateDashboard();
                }
            });
            tab.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    confirmDeleteDevice(id, deviceName);
                    return true;
                }
            });
            deviceSelector.addView(tab);
            if (selected && animateNextTab) {
                animateNextTab = false;
                tab.setAlpha(0.45f);
                tab.animate().alpha(1f).setDuration(180).start();
            }
        }
    }

    /** App icon view from inline base64 or the per-package cache;
     *  generic placeholder when missing (old-version peer). */
    private ImageView appIconView(String pkg, String inlineB64, int sizeDp) {
        ImageView iv = new ImageView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                dp(sizeDp), dp(sizeDp));
        lp.setMargins(0, 0, dp(8), 0);
        iv.setLayoutParams(lp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        setAppIcon(iv, pkg, inlineB64);
        return iv;
    }

    private void setAppIcon(ImageView iv, String pkg, String inlineB64) {
        if (iv == null) return;
        String b64 = inlineB64 != null && inlineB64.length() > 0
                ? inlineB64 : Config.cachedIcon(this, pkg);
        Bitmap bmp = null;
        if (b64 != null && b64.length() > 0) {
            try {
                byte[] raw = android.util.Base64.decode(b64,
                        android.util.Base64.NO_WRAP);
                bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            } catch (Exception ignored) {}
        }
        if (bmp != null) {
            iv.setImageBitmap(bmp);
        } else {
            iv.setImageResource(android.R.drawable.sym_def_app_icon);
        }
    }

    private void updateDashboard() {
        if (tvApp == null) return;
        try {
            rebuildDeviceSelector();
            JSONObject entry = selectedDeviceEntry();
            long lastSeen = entry == null ? 0 : entry.optLong("last_seen", 0);
            String selName = entry == null ? "" : entry.optString("name", "设备");
            long nowMs = System.currentTimeMillis();
            String selIdForTransport = resolvedSelectedDeviceId();
            boolean lanSel = GuardService.lanConnectedTo(selIdForTransport);
            boolean controlConnected = GuardService.anyTransportConnected();
            boolean grace = !controlConnected
                    || (!lanSel && GuardService.mqttConnected
                            && GuardService.connectedSince > 0
                            && nowMs - GuardService.connectedSince < 30000);
            boolean switched = entry != null
                    && entry.optBoolean("role_switched", false);
            boolean offline = !switched && !grace && lastSeen > 0
                    && nowMs - lastSeen > 60000;
            JSONObject statePeek = entry == null ? null : entry.optJSONObject("state");
            boolean recentsNow = statePeek != null
                    && statePeek.optBoolean("recents", false) && !offline && !switched;
            int batteryPeek = statePeek == null ? -1 : statePeek.optInt("battery", -1);
            // Slim status line (v2.3): normal state is one quiet line;
            // only abnormal states get a coloured banner background.
            // No constantly-ticking "N秒前上报" (user feedback):
            // connection state lives on the device tab (dot +
            // WiFi/cloud icon); this line only appears for
            // abnormal states, without seconds.
            boolean connLineVisible = true;
            String conn;
            if (switched) {
                conn = "🔄 " + selName + "已切换为监控端，不再上报";
                stylePill(tvConn, C_AMBER_SOFT, C_AMBER_TX);
            } else if (!GuardService.networkAvailable) {
                conn = "○ 网络已断开，等待恢复（不是设备离线）";
                stylePill(tvConn, C_AMBER_SOFT, C_AMBER_TX);
            } else if (!controlConnected) {
                conn = "○ 正在重新连接…（不是设备离线）";
                stylePill(tvConn, C_AMBER_SOFT, C_AMBER_TX);
            } else if (offline) {
                conn = "⚠ " + selName + "离线（可能被划掉/强停）";
                stylePill(tvConn, C_RED_SOFT, C_RED_TX);
            } else if (recentsNow) {
                conn = "⚠ " + selName + "停在多任务界面，可看到应用缩略图";
                stylePill(tvConn, C_AMBER_SOFT, C_AMBER_TX);
            } else if (grace && (lastSeen == 0 || nowMs - lastSeen > 60000)) {
                conn = "● 已连接，正在等待设备连接…";
                stylePill(tvConn, C_AMBER_SOFT, C_AMBER_TX);
            } else if (entry == null) {
                conn = "● 已连接，等待设备连接…";
                tvConn.setBackground(null);
                tvConn.setTextColor(C_TEXT2);
            } else {
                // Normal: tab dot + WiFi/cloud icon say it all;
                // battery stays in the app card stats line.
                conn = "";
                connLineVisible = false;
            }
            tvConn.setText(conn);
            tvConn.setVisibility(connLineVisible
                    ? View.VISIBLE : View.GONE);
            paintStudyQuick();
            paintCommSeg();
            paintListQuickButtons();
            JSONObject stateObj = entry == null ? null : entry.optJSONObject("state");
            String last = stateObj == null ? null : stateObj.toString();
            if (last == null) {
                tvApp.setText("等待设备上报…");
                tvApp.setTextColor(C_TEXT);
                tvPkg.setText("");
                ivAppIconPkg = "";
                setAppIcon(ivAppIcon, "", null);
                if (chipDevice != null) chipDevice.setText("📟 设备 —");
                if (chipDur != null) chipDur.setText("⏱ 已用 —");
                if (chipScreen != null) chipScreen.setText("☀ 屏幕 —");
                if (chipBattery != null) chipBattery.setText("🔋 电量 —");
                if (tvStats != null) tvStats.setText("⏱ 已用 — · ☀ 屏幕 — · 🔋 电量 —");
                paintAppActionButtons(false, false);
            }
            if (last != null) {
                JSONObject obj = new JSONObject(last);
                String label = obj.optString("label", "未知");
                String pkg = obj.optString("pkg", "");
                long since = obj.optLong("since", 0);
                boolean screen = obj.optBoolean("screen", true);
                int battery = obj.optInt("battery", -1);
                String device = obj.optString("deviceName", obj.optString("device", "设备"));
                boolean recents = obj.optBoolean("recents", false);
                tvApp.setText(switched ? "已切换为监控端"
                        : offline ? selName + "已离线"
                        : screen ? label : "屏幕已熄灭");
                tvApp.setTextColor(offline ? C_RED
                        : switched || recents ? C_AMBER : C_TEXT);
                String browserUrl = obj.optString("browserUrl", "");
                tvPkg.setText(browserUrl.length() > 0
                        ? "正在浏览 " + browserUrl : pkg);
                String iconPkg = switched || recents ? "" : pkg;
                if (!iconPkg.equals(ivAppIconPkg)
                        || Config.cachedIcon(this, iconPkg) != null) {
                    ivAppIconPkg = iconPkg;
                    setAppIcon(ivAppIcon, iconPkg, null);
                }
                long durSec = since > 0 ? Math.max(0, (System.currentTimeMillis() - since) / 1000) : 0;
                String dur = durSec >= 3600
                        ? (durSec / 3600) + " 小时 " + ((durSec % 3600) / 60) + " 分"
                        : durSec >= 60 ? (durSec / 60) + " 分 " + (durSec % 60) + " 秒"
                        : durSec + " 秒";
                if (chipDevice != null) chipDevice.setText("📟 " + device);
                if (chipDur != null) chipDur.setText("⏱ 已用 " + dur);
                if (chipScreen != null) chipScreen.setText(screen ? "☀ 屏幕亮" : "🌙 屏幕灭");
                if (chipBattery != null) {
                    chipBattery.setText(battery >= 0 ? "🔋 电量 " + battery + "%" : "🔋 电量 —");
                }
                boolean protectedPkg = obj.optBoolean("pkgProtected", false)
                        || isKnownProtectedPackage(pkg);
                paintAppActionButtons(screen && !switched && !offline,
                        protectedPkg);
                if (tvStats != null) {
                    tvStats.setText("⏱ 已用" + dur
                            + (screen ? " · ☀ 屏幕亮" : " · 🌙 屏幕灭")
                            + (battery >= 0 ? " · 🔋 电量" + battery + "%" : " · 🔋 电量—"));
                }
            }
            if (messageButton != null) {
                messageButton.setEnabled(entry != null && !switched);
            }
            if (tvMessageStatus != null) {
                String ms = GuardService.lastMessageStatus;
                tvMessageStatus.setText(ms);
                tvMessageStatus.setVisibility(
                        ms.length() > 0 ? View.VISIBLE : View.GONE);
            }
            updateVisibleList(last);
            updateScreenshotUi(entry, selName);
            updateLogView();
        } catch (Exception ignored) {}
    }

    /**
     * Refresh the log window only when the log changed. Newest entry is
     * at the top (appendLog prepends); auto-scroll to the top only if
     * the user is already near it, so reading history is not yanked.
     */
    private void updateLogView() {
        if (tvLog == null || logScroll == null) return;
        String logText = Config.prefs(this).getString("event_log", "");
        if (logText == null || logText.length() == 0) logText = "暂无记录";
        if (logText.equals(lastLogText)) return;
        boolean nearTop = lastLogText == null || logScroll.getScrollY() <= dp(48);
        lastLogText = logText;
        tvLog.setText(logText);
        if (nearTop) {
            logScroll.post(new Runnable() {
                @Override public void run() { logScroll.scrollTo(0, 0); }
            });
        }
    }

    private int cachedIconCount(JSONArray arr) {
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && Config.cachedIcon(this,
                    o.optString("package", "")) != null) n++;
        }
        return n;
    }

    private void updateVisibleList(String lastStateJson) {
        if (visibleList == null) return;
        try {
            JSONArray arr = null;
            if (lastStateJson != null) {
                arr = new JSONObject(lastStateJson).optJSONArray("visibleApps");
            }
            if (tvVisibleTitle != null) {
                tvVisibleTitle.setText(arr == null || arr.length() == 0
                        ? "当前可见应用"
                        : "当前可见应用（" + arr.length() + "）");
            }
            String iconSig = "";
            if (lastStateJson != null) {
                JSONObject ih = new JSONObject(lastStateJson)
                        .optJSONObject("iconHashes");
                if (ih != null) iconSig = ih.toString();
            }
            String key = Config.selectedDeviceId(this) + "|"
                    + (arr == null ? "" : arr.toString()) + "|" + iconSig
                    + "|" + (arr == null ? 0 : cachedIconCount(arr));
            if (key.equals(lastVisibleJson)) return;
            lastVisibleJson = key;
            visibleList.removeAllViews();
            if (arr == null || arr.length() == 0) {
                LinearLayout empty = card();
                empty.setPadding(dp(14), dp(10), dp(14), dp(10));
                empty.addView(text("只看到一个应用在用。开启无障碍后，分屏和小窗也会显示在这里",
                        13, C_TEXT2, false));
                visibleList.addView(empty);
                return;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                final String pkg = o.optString("package", "");
                String label = o.optString("label", pkg);
                boolean focused = o.optBoolean("focused", false);
                int area = o.optInt("areaPercent", 0);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(rounded(C_CARD, 12, C_BORDER, 1));
                row.setElevation(dp(1));
                row.setPadding(dp(12), dp(7), dp(10), dp(7));
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.setMargins(0, dp(3), 0, dp(3));
                row.setLayoutParams(rowLp);

                row.addView(appIconView(pkg, null, 34));
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView labelTv = text(label, 15, C_TEXT, focused);
                labelTv.setSingleLine(true);
                labelTv.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(labelTv);
                boolean isRecentsRow = pkg.startsWith("__");
                // v3.4.1: no "当前焦点" label — the big card above
                // already shows the foreground app; in split/floating
                // the list just shows every visible app with its
                // share of the screen, focused only slightly bolder.
                texts.addView(text(isRecentsRow
                        ? "多任务界面 · 应用缩略图可见"
                        : "约占屏 " + area + "%", 13,
                        isRecentsRow ? C_AMBER : C_TEXT2, false));
                row.addView(texts);
                if (isRecentsRow) {
                    visibleList.addView(row);
                    continue;
                }
                if (o.optBoolean("protected", false)
                        || isKnownProtectedPackage(pkg)) {
                    TextView note = text("系统应用不能关闭/拉黑",
                            13, C_TEXT2, false);
                    note.setSingleLine(true);
                    row.addView(note);
                    visibleList.addView(row);
                    continue;
                }

                Button bClose = smallButton("关闭", C_RED, Color.WHITE);
                bClose.setTextSize(13);
                bClose.setMinHeight(dp(44));
                bClose.setPadding(dp(12), dp(4), dp(12), dp(4));
                bClose.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        sendAction("close_current", pkg);
                    }
                });
                row.addView(bClose);

                Button bBlack = smallButton("加入黑名单", C_SURFACE, C_RED);
                bBlack.setTextSize(13);
                bBlack.setMinHeight(dp(44));
                bBlack.setPadding(dp(12), dp(4), dp(12), dp(4));
                bBlack.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        sendAction("blacklist_close", pkg);
                    }
                });
                row.addView(bBlack);
                visibleList.addView(row);
            }
        } catch (Exception ignored) {}
    }


    // ---------- controlled end: 状态 page ----------

    private View buildStatusPage() {
        LinearLayout ll = column(1200);
        LinearLayout left, right;
        if (isWide()) {
            LinearLayout row = wideRow();
            left = wideColumn(1.15f, true);
            right = wideColumn(1f, false);
            row.addView(left);
            row.addView(right);
            ll.addView(row);
        } else {
            left = ll;
            right = ll;
        }
        left.addView(sectionTitle("运行状态"));
        LinearLayout statusCard = card();
        tvControlledStatus = text("", 15, C_TEXT, false);
        tvControlledStatus.setLineSpacing(dp(4), 1.15f);
        tvControlledStatus.setPadding(0, dp(4), 0, dp(4));
        statusCard.addView(tvControlledStatus);
        left.addView(statusCard);

        // v3.4.5: start a pomodoro right here, no password.
        // Stopping early still needs the parent password
        // (floating window / pomodoro page). Monitor side sees
        // the state via the normal state report + badge.
        right.addView(sectionTitle("番茄钟 · 专注计时"));
        LinearLayout pomoCard = card();
        tvPomoLocalStatus = text("", 15, C_TEXT, false);
        tvPomoLocalStatus.setLineSpacing(dp(4), 1.15f);
        pomoCard.addView(tvPomoLocalStatus);
        LinearLayout pomoLocalRow = new LinearLayout(this);
        pomoLocalRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[][] pomoChoices = {{15, 5}, {25, 5}, {40, 10}, {50, 10}};
        pomoLocalButtons = new Button[pomoChoices.length];
        for (int i = 0; i < pomoChoices.length; i++) {
            final int focus = pomoChoices[i][0];
            final int rest = pomoChoices[i][1];
            Button b = compactActionButton(focus + "+" + rest,
                    C_RED, Color.WHITE, 1f);
            b.setContentDescription("开始番茄钟，专注" + focus
                    + "分钟，休息" + rest + "分钟");
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    GuardService.startPomodoroLocal(
                            MainActivity.this, focus, rest);
                    toast("番茄钟已开始，专注 " + focus + " 分钟");
                    updateControlledStatus();
                }
            });
            pomoLocalButtons[i] = b;
            pomoLocalRow.addView(b);
        }
        pomoCard.addView(pomoLocalRow);
        pomoCard.addView(caption("点时长直接开始，不用输密码。专注时屏幕上有"
                + "可拖动的倒计时小窗；提前停止要家长输密码。"
                + "家长设备上会同步显示番茄钟状态。"));
        right.addView(pomoCard);

        right.addView(sectionTitle("维护模式"));
        LinearLayout maintCard = card();
        maintCard.addView(caption("平时打开能关闭守护的设置页（应用信息、无障碍、使用情况访问、"
                + "设备管理员等）会被自动退回桌面，并通知家长设备。家长要改设置时，"
                + "先输密码进入维护模式，5 分钟内这些页面可以正常打开；"
                + "停用设备管理员也只能在维护模式里做。"));
        maintButton = button("", C_PRIMARY, Color.WHITE);
        maintButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (Config.maintenanceActive(MainActivity.this)) {
                    Config.endMaintenance(MainActivity.this);
                    toast("维护模式已结束，设置页重新锁定");
                    updateControlledStatus();
                } else {
                    askPassword(new Runnable() {
                        @Override public void run() {
                            toast("维护模式已开启，5 分钟内可打开设置页");
                            updateControlledStatus();
                        }
                    });
                }
            }
        });
        maintCard.addView(maintButton);
        right.addView(maintCard);

        LinearLayout tipCard = card();
        tipCard.setBackground(rounded(C_AMBER_SOFT, 16, Color.rgb(253, 224, 171), 1));
        tipCard.addView(text("还要手动做（防后台被杀）", 15, C_TEXT, true));
        tipCard.addView(caption("到系统设置 → 应用 → 学伴守护，允许“自启动/后台运行”，"
                + "电池/省电选“无限制/不优化”（各品牌叫法不同，"
                + "如自启动、后台运行、电池优化）。不做这步，后台容易被系统杀掉。\n"
                + "防被关掉还要三步：①“权限”页开启“设备管理员防卸载”；"
                + "②如果系统有“应用锁”，用它把系统“设置”锁上；③本应用在被监控端"
                + "不会出现在多任务界面里，划不掉；万一被强停，服务会自恢复，"
                + "家长设备也会收到“已离线（可能被划掉/强停）”报警。"));
        left.addView(tipCard);
        return scroll(ll);
    }

    // ---------- controlled end: 权限 page ----------

    private View buildPermsPage() {
        LinearLayout ll = column(1200);
        LinearLayout left, right;
        if (isWide()) {
            LinearLayout row = wideRow();
            left = wideColumn(1.15f, true);
            right = wideColumn(1f, false);
            row.addView(left);
            row.addView(right);
            ll.addView(row);
        } else {
            left = ll;
            right = ll;
        }
        left.addView(sectionTitle("设置向导 · 开启权限"));
        wizardProgress = text("", 15, C_PRIMARY, true);
        wizardProgress.setPadding(dp(4), dp(4), dp(4), dp(4));
        left.addView(wizardProgress);
        left.addView(caption("按顺序逐项打开，回来会自动打勾。点按钮会先输密码进入维护模式"
                + "（5 分钟），再打开系统设置页——这是防关闭保护，避免设置页被自动退回桌面。"
                + "没开完也能先用，但对应功能不生效。"));
        LinearLayout permCard = card();
        Button bUsage = permButton();
        bUsage.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ensureMaintenanceThen(new Runnable() {
                    @Override public void run() {
                        openSettings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                    }
                });
            }
        });
        permCard.addView(bUsage);

        Button bA11y = permButton();
        bA11y.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ensureMaintenanceThen(new Runnable() {
                    @Override public void run() {
                        toast("找到“学伴守护”并打开");
                        openSettings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    }
                });
            }
        });
        permCard.addView(bA11y);

        Button bNotif = permButton();
        bNotif.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestNotifications(); }
        });
        permCard.addView(bNotif);

        Button bBattery = permButton();
        bBattery.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ensureMaintenanceThen(new Runnable() {
                    @Override public void run() {
                        try {
                            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                            i.setData(Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Exception e) {
                            openSettings(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        }
                    }
                });
            }
        });
        permCard.addView(bBattery);

        Button bAdmin = permButton();
        bAdmin.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleDeviceAdmin(); }
        });
        permCard.addView(bAdmin);

        Button bFullScreen = permButton();
        bFullScreen.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ensureMaintenanceThen(new Runnable() {
                    @Override public void run() {
                        if (Build.VERSION.SDK_INT >= 34) {
                            try {
                                Intent i = new Intent(
                                        Settings
                                        .ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT);
                                i.setData(Uri.parse("package:"
                                        + getPackageName()));
                                startActivity(i);
                                return;
                            } catch (Exception ignored) {}
                        }
                        Intent i = new Intent(
                                Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                        i.putExtra(Settings.EXTRA_APP_PACKAGE,
                                getPackageName());
                        openSettings(i);
                    }
                });
            }
        });
        permCard.addView(bFullScreen);
        left.addView(permCard);
        permButtons = new Button[]{bUsage, bA11y, bNotif, bBattery,
                bAdmin, bFullScreen};

        right.addView(sectionTitle("每项权限是干什么的"));
        LinearLayout explain = card();
        explain.addView(caption("• 使用情况访问：检测当前正在用的应用（基础）\n"
                + "• 无障碍服务：打开瞬间发现、分屏/小窗检测、远程关闭退回桌面、截图巡查\n"
                + "• 通知权限：守护运行与提醒通知\n"
                + "• 电池优化白名单：防止后台被系统杀掉\n"
                + "• 设备管理员防卸载：开启后学伴守护不能被直接卸载，想卸载必须先输密码进维护模式停用它；未开启时孩子长按图标就能卸载（必须开启）\n"
                + "• 全屏通知：高清实时画面确认、发提醒在锁屏/息屏时能全屏弹出（安卓 14 起要手动允许；不允许也能用，高清确认会以悬浮卡弹出）"));
        right.addView(explain);
        return scroll(ll);
    }

    /** Permission checklist row-button: left aligned, status colored in update. */
    private Button permButton() {
        Button b = new Button(this);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setBackground(pressable(C_INPUT_BG, 12, C_BORDER, 1));
        b.setMinHeight(dp(52));
        b.setMaxLines(2);
        b.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private void paintPerm(Button b, boolean ok, String label) {
        b.setText((ok ? "✓  " : "✗  ") + label + "   ›");
        b.setTextColor(ok ? C_GREEN_TX : C_RED_TX);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(pressable(ok ? C_GREEN_SOFT : C_RED_SOFT, 12,
                C_BORDER, 1));
    }

    private void updateControlledStatus() {
        if (tvControlledStatus == null) return;
        String conn = !GuardService.networkAvailable
                ? "○ 网络已断开，等待恢复（恢复后自动重连）"
                : GuardService.lanStatusText(this);
        long pubOk = GuardService.lastPublishOkAt;
        String pub = pubOk == 0 ? "最近上报成功：尚未"
                : "最近上报成功：" + Math.max(0,
                        (System.currentTimeMillis() - pubOk) / 1000) + " 秒前（"
                + new SimpleDateFormat("HH:mm:ss", Locale.CHINA)
                        .format(new Date(pubOk)) + "）";
        if (GuardService.lastPublishError.length() > 0) {
            pub += "\n最近上报错误：" + GuardService.lastPublishError;
        }
        String cur = GuardService.currentLabel.length() > 0
                ? GuardService.currentLabel : "（等待检测）";
        long maintMs = Config.maintenanceRemainingMs(this);
        boolean adminOn = isDeviceAdminActive();
        tvControlledStatus.setText(conn
                + (adminOn ? "\n🛡 设备管理员防卸载：已开启 · 不能直接卸载"
                        : "\n⚠ 设备管理员防卸载：未开启 · 现在可以被卸载，孩子长按图标就能删掉！请到“权限”页开启")
                + (maintMs > 0 ? "\n🔓 维护模式中，还剩 " + (maintMs / 60000) + " 分 "
                        + ((maintMs % 60000) / 1000) + " 秒" : "\n🔒 防关闭保护中")
                + "\n" + pub
                + "\n当前前台应用：" + cur
                + "\n最近截图巡查：" + (GuardService.lastShotAttemptAt == 0
                        ? "尚未收到过截图命令"
                        : new SimpleDateFormat("HH:mm:ss", Locale.CHINA)
                                .format(new Date(GuardService.lastShotAttemptAt))
                                + " " + GuardService.lastShotResult)
                + "\n黑名单应用数：" + Config.blacklist(this).size()
                + "\n监控服务（后台运行）：" + (GuardService.instance != null
                        ? "运行中（正在上报并接收远程命令）"
                        : "已停止（不再上报，监控端会显示离线）"));
        if (tvPomoLocalStatus != null) {
            String pomoRaw = Config.prefs(this).getString("pomo", "");
            boolean pomoRunning = false;
            String pomoLine = "还没开始。选一个时长，开始专注吧。";
            if (pomoRaw.length() > 0) {
                try {
                    JSONObject pomo = new JSONObject(pomoRaw);
                    long endAt = pomo.optLong("phaseEndAt", 0);
                    long remainMin = Math.max(1,
                            (endAt - System.currentTimeMillis())
                                    / 60000 + 1);
                    pomoRunning = endAt > System.currentTimeMillis();
                    pomoLine = pomoRunning
                            ? ("🍅 " + ("break".equals(
                                    pomo.optString("phase", "focus"))
                                    ? "休息中" : "专注中")
                                    + " · 第" + pomo.optInt("cycle", 1)
                                    + "轮 · 还剩约 " + remainMin
                                    + " 分钟（提前停止需家长密码）")
                            : "这一轮快结束了…";
                } catch (Exception ignored) {}
            }
            tvPomoLocalStatus.setText(pomoLine);
            if (pomoLocalButtons != null) {
                for (Button b : pomoLocalButtons) {
                    if (b != null) {
                        b.setEnabled(!pomoRunning);
                        b.setAlpha(pomoRunning ? 0.45f : 1f);
                    }
                }
            }
        }
        if (maintButton != null) {
            long ms = Config.maintenanceRemainingMs(this);
            maintButton.setText(ms > 0
                    ? "🔓 结束维护模式（还剩 " + (ms / 60000) + " 分 " + ((ms % 60000) / 1000) + " 秒）"
                    : "🔒 进入维护模式（输密码，5 分钟）");
            int bg = ms > 0 ? C_AMBER : C_PRIMARY;
            maintButton.setBackground(pressable(bg, 14, bg, 0));
        }
        if (permButtons != null) {
            boolean p0 = hasUsageAccess();
            boolean p1 = isAccessibilityEnabled();
            boolean p2 = notificationsEnabled();
            boolean p3 = ignoringBattery();
            paintPerm(permButtons[0], p0, "第1步 使用情况访问（看正在用的应用）");
            paintPerm(permButtons[1], p1, "第2步 无障碍服务（分屏/小窗/截图/关闭）");
            paintPerm(permButtons[2], p2, "第3步 通知权限（守护运行提醒）");
            paintPerm(permButtons[3], p3, "第4步 电池优化白名单（防后台被杀）");
            boolean p5 = fullScreenIntentAllowed();
            if (wizardProgress != null) {
                int done = (p0 ? 1 : 0) + (p1 ? 1 : 0) + (p2 ? 1 : 0)
                        + (p3 ? 1 : 0) + (adminOn ? 1 : 0);
                wizardProgress.setText(done >= 5
                        ? "全部完成，这台设备已上线，去监控端看看"
                        : "已完成 " + done + " / 5 步（第 6 步可选）");
                wizardProgress.setTextColor(done >= 5
                        ? C_GREEN_TX : C_PRIMARY);
            }
            if (permButtons.length > 4) {
                paintPerm(permButtons[4], adminOn,
                        adminOn ? "第5步 设备管理员防卸载：已开启（点此停用，需维护模式）"
                                : "第5步 设备管理员防卸载：未开启，孩子长按就能删（点此开启）");
            }
            if (permButtons.length > 5) {
                paintPerm(permButtons[5], p5,
                        "第6步（可选）全屏通知（息屏时高清确认/提醒全屏弹出）");
            }
        }
    }

    // ---------- 设置 page (grouped settings list, M3 pattern) ----------

    private LinearLayout settingsGroup() {
        LinearLayout g = card();
        g.setPadding(dp(8), dp(8), dp(8), dp(8));
        return g;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(C_BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.setMargins(dp(52), 0, dp(8), 0);
        v.setLayoutParams(lp);
        return v;
    }

    /**
     * Settings row: leading icon, title + supporting text.
     * Chevron + ripple only when listener != null (row really opens
     * something); pure info rows (listener == null, e.g. 关于 page
     * 版本/包名/版权说明） are plain, non-clickable, no arrow — an
     * arrow there falsely implies tappable. Info rows support
     * long-press to copy the value (handy for version/package).
     */
    private String iconNameFor(String emoji) {
        if (emoji == null) return "dot";
        if (emoji.contains("🛡")) return "shield";
        if (emoji.contains("🔐") || emoji.contains("🔒")) return "lock";
        if (emoji.contains("🔑")) return "key";
        if (emoji.contains("💬")) return "chat";
        if (emoji.contains("🗑")) return "trash";
        if (emoji.contains("📶") || emoji.contains("📡")) return "wifi";
        if (emoji.contains("🖥")) return "server";
        if (emoji.contains("🔄")) return "refresh";
        if (emoji.contains("🏷")) return "tag";
        if (emoji.contains("💾") || emoji.contains("📦")) return "copy";
        if (emoji.contains("📷") || emoji.contains("📸")) return "camera";
        if (emoji.contains("📖")) return "book";
        if (emoji.contains("📋") || emoji.contains("🧾")) return "list";
        if (emoji.contains("📬") || emoji.contains("🔔")) return "bell";
        if (emoji.contains("🌐")) return "cloud";
        if (emoji.contains("🏠")) return "home";
        if (emoji.contains("📴")) return "moon";
        if (emoji.contains("✓")) return "check";
        if (emoji.contains("ℹ")) return "info";
        if (emoji.contains("🆕")) return "doc";
        if (emoji.contains("🔢")) return "key";
        if (emoji.contains("⚙")) return "gear";
        return "dot";
    }

    private ImageView lineIcon(String emojiOrName, int color) {
        ImageView iv = new ImageView(this);
        String name = emojiOrName != null
                && emojiOrName.matches("[a-z]+")
                ? emojiOrName : iconNameFor(emojiOrName);
        iv.setImageDrawable(Icons.drawable(this, name, color, 24));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(40),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return iv;
    }

    private View settingRow(String icon, final String title,
                            final CharSequence subtitle,
                            boolean danger, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(10), dp(8), dp(10));
        row.setMinimumHeight(dp(56));
        if (listener != null) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setBackground(pressable(C_CARD, 12, C_CARD, 0));
            row.setOnClickListener(listener);
        } else {
            row.setClickable(false);
            row.setLongClickable(true);
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    String value = subtitle == null ? ""
                            : subtitle.toString();
                    if (value.length() == 0) return false;
                    ClipboardManager cm = (ClipboardManager)
                            getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText(title, value));
                        toast("已复制" + title);
                    }
                    return true;
                }
            });
        }
        row.setTag("setting:" + title + " "
                + (subtitle == null ? "" : subtitle.toString()));
        row.addView(lineIcon(icon, danger ? C_RED : C_PRIMARY));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text(title, 16, danger ? C_RED : C_TEXT, false));
        if (subtitle != null && subtitle.length() > 0) {
            texts.addView(text(subtitle, 13, C_TEXT2, false));
        }
        row.addView(texts);
        if (listener != null) {
            row.addView(text("›", 20, C_TEXT2, false));
        }
        return row;
    }

    /** Settings switch row: whole row toggles, supporting text explains. */
    private View switchRow(String icon, String title, String subtitleOn,
                           String subtitleOff, boolean checked,
                           final CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(10), dp(8), dp(10));
        row.setMinimumHeight(dp(56));
        row.setTag("setting:" + title + " " + subtitleOn + subtitleOff);
        row.addView(lineIcon(icon, C_PRIMARY));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text(title, 16, C_TEXT, false));
        final TextView sub = text(checked ? subtitleOn : subtitleOff, 13, C_TEXT2, false);
        texts.addView(sub);
        row.addView(texts);
        final Switch sw = new Switch(this);
        tintToggle(sw);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                sub.setText(on ? subtitleOn : subtitleOff);
                listener.onCheckedChanged(b, on);
            }
        });
        row.addView(sw);
        row.setClickable(true);
        row.setBackground(pressable(C_CARD, 12, C_CARD, 0));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.setChecked(!sw.isChecked()); }
        });
        return row;
    }

    private void filterSettings(LinearLayout root, String q) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof EditText) continue;
            if (child instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) child;
                boolean any = q.length() == 0;
                for (int j = 0; j < group.getChildCount(); j++) {
                    View row = group.getChildAt(j);
                    Object tag = row.getTag();
                    if (tag instanceof String
                            && ((String) tag).startsWith("setting:")) {
                        boolean show = q.length() == 0
                                || ((String) tag).toLowerCase(Locale.US)
                                        .contains(q);
                        row.setVisibility(show
                                ? View.VISIBLE : View.GONE);
                        if (show) any = true;
                    }
                }
                child.setVisibility(any ? View.VISIBLE : View.GONE);
            } else {
                child.setVisibility(q.length() == 0
                        ? View.VISIBLE : View.GONE);
            }
        }
    }

    private View buildSettingsPage() {
        final boolean control = Config.isControl(this);
        final LinearLayout ll = column();
        EditText settingsSearch = input("搜索设置", false);
        settingsSearch.setContentDescription("搜索设置");
        ll.addView(settingsSearch);
        settingsSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s,
                    int a, int b, int c) {
                filterSettings(ll, s == null ? ""
                        : s.toString().trim().toLowerCase(Locale.US));
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        // One status card for role + monitoring service (v2.4): the old
        // parallel 切换角色 / 启动·停止守护服务 menu rows confused users.
        ll.addView(sectionTitle("守护与角色"));
        LinearLayout g1 = settingsGroup();
        boolean svcRunning = Config.serviceEnabled(this)
                && GuardService.instance != null;
        TextView statusLine = text((svcRunning ? "● " : "○ ")
                + "当前角色：" + (control ? "监控端" : "被监控端")
                + "（" + Config.deviceName(this) + "）· 监控服务"
                + (svcRunning ? "运行中" : "已停止"),
                15, svcRunning ? C_GREEN : C_ORANGE, true);
        statusLine.setPadding(dp(8), dp(8), dp(8), dp(4));
        g1.addView(statusLine);
        // Role segmented control: tapping the other side starts the
        // password-gated switch flow.
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp(8), dp(4), dp(8), dp(4));
        Button segControl = compactActionButton("监控端",
                control ? C_PRIMARY : C_INPUT_BG,
                control ? Color.WHITE : C_TEXT2, 1f);
        Button segControlled = compactActionButton("被监控端",
                control ? C_INPUT_BG : C_PRIMARY,
                control ? C_TEXT2 : Color.WHITE, 1f);
        segControl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (Config.isControl(MainActivity.this)) {
                    toast("这台设备已经是监控端");
                } else startRoleSwitch();
            }
        });
        segControlled.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!Config.isControl(MainActivity.this)) {
                    toast("这台设备已经是被监控端");
                } else startRoleSwitch();
            }
        });
        seg.addView(segControl);
        seg.addView(segControlled);
        g1.addView(seg);
        TextView roleTip = caption(control
                ? "监控端：查看设备正在用的应用，可远程关闭、拉黑、截图巡查。切换角色需输密码，设置保留。"
                : "被监控端：实时上报正在用的应用，接受监控端的远程关闭、拉黑和截图巡查。切换角色需输密码，设置保留。");
        roleTip.setPadding(dp(8), 0, dp(8), dp(4));
        g1.addView(roleTip);
        g1.addView(divider());
        // Monitoring service toggle with plain-language consequence.
        final boolean[] svcSuppress = {false};
        g1.addView(switchRow("📡", "监控服务（后台运行）",
                "运行中：负责上报正在使用的应用、接收远程关闭/拉黑命令",
                "已停止：这台设备不再上报，监控端会显示离线，也不接受远程命令",
                svcRunning,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            CompoundButton b, boolean on) {
                        if (svcSuppress[0]) return;
                        if (on) {
                            Config.setServiceEnabled(
                                    MainActivity.this, true);
                            GuardService.start(MainActivity.this);
                            toast("监控服务已启动，开始上报");
                            showHome();
                        } else {
                            // Revert until the password passes.
                            svcSuppress[0] = true;
                            b.setChecked(true);
                            svcSuppress[0] = false;
                            askPassword(new Runnable() {
                                @Override public void run() {
                                    Config.setServiceEnabled(
                                            MainActivity.this, false);
                                    stopService(new Intent(
                                            MainActivity.this,
                                            GuardService.class));
                                    toast("监控服务已停止：不再上报，"
                                            + "监控端将显示离线");
                                    showHome();
                                }
                            });
                        }
                    }
                }));
        if (!control) {
            g1.addView(divider());
            boolean adminOn = isDeviceAdminActive();
            g1.addView(settingRow("🛡", "设备管理员防卸载",
                    adminOn
                            ? "已开启 · 不能直接卸载。想卸载必须先输密码进维护模式停用它"
                            : "⚠ 未开启 · 现在可以被卸载，孩子长按图标就能删掉，点此开启",
                    !adminOn,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            toggleDeviceAdmin();
                        }
                    }));
        }
        g1.addView(divider());
        g1.addView(settingRow("🏷", "设备名称", Config.deviceName(this)
                        + "（点此修改，需输密码）", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { editDeviceName(); }
                }));
        g1.addView(divider());
        // 家长自称 (v2.5.2): per-device, NOT synced — 爸爸's phone
        // says 爸爸, 妈妈's says 妈妈; rides in each reminder.
        g1.addView(settingRow("💬", "家长自称（本机）",
                parentTitlePreview("设备提醒显示“",
                        "” · 每台设备各自设置，不同步（点此修改，需输密码）"),
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        editParentName();
                    }
                }));
        if (control) {
            g1.addView(divider());
            g1.addView(settingRow("🗑", "删除设备",
                    "删除已配对的设备记录（监控页长按设备标签也可以删）",
                    false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showDeleteDevicePicker();
                        }
                    }));
        }
        ll.addView(g1);

        ll.addView(sectionTitle("密码与恢复"));
        LinearLayout gPw = settingsGroup();
        if (control) {
            String resetSub = GuardService.pwResetStatus.length() > 0
                    ? GuardService.pwResetStatus
                            + "（点此查看每台同步状态/重新下发）"
                    : "忘记设备密码时，用这台已配对的设备下发新密码到所有设备";
            gPw.addView(settingRow("🔑", "重置家庭密码（忘记密码时用）",
                    resetSub, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (Config.pendingPwReset(
                                    MainActivity.this) != null) {
                                showPwResetStatusDialog();
                            } else {
                                showPasswordReset();
                            }
                        }
                    }));
            gPw.addView(divider());
            boolean pinOn = Config.opPinEnabled(this);
            gPw.addView(settingRow("🔐", "操作密码（防孩子拿家长设备乱改）",
                    pinOn
                            ? "已开启（全家同步）：按下方保护范围验证（默认黑名单/远程关闭/角色删除需输，截图/发提醒不输）。所有监控端共用同一个"
                            : "未开启（建议开启）：开启后按保护范围验证敏感操作，并自动同步到家里所有设备；未开启时敏感设置改输主密码",
                    false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            manageOpPin();
                        }
                    }));
            gPw.addView(divider());
            gPw.addView(settingRow("🔐", "操作密码保护范围",
                    opPinScopeSummary() + "（点此调整，自动同步全家）",
                    false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showOpPinScopeDialog();
                        }
                    }));
            gPw.addView(divider());
            gPw.addView(switchRow("🏠", "局域网下放宽验证",
                    "已开启：局域网直连时日常设置只需操作密码，"
                            + "解锁 30 分钟有效，主密码可以设得很长。"
                            + "黑名单、改密码、备份导出、配对二维码、"
                            + "关防卸载仍严格验证",
                    "已关闭：所有验证都按严格模式（5 分钟）",
                    Config.lanRelaxedAuth(this),
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(
                                CompoundButton b, boolean on) {
                            Config.setLanRelaxedAuth(
                                    MainActivity.this, on);
                            toast(on ? "局域网下放宽验证已开启"
                                    : "局域网下放宽验证已关闭");
                        }
                    }));
            gPw.addView(divider());
        } else {
            boolean pinOn = Config.opPinEnabled(this);
            gPw.addView(settingRow("🔐", "操作密码（全家同步）",
                    pinOn
                            ? "已开启（全家同步）：由监控端设置，这台设备也已保存；切换为监控端后修改黑名单等敏感操作需输它"
                            : "未开启：在家长设备（监控端）“设置→密码与恢复”开启后会自动同步到这台设备",
                    false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            GuardService.requestOpPinSync(
                                    MainActivity.this);
                            toast("正在与家里其他设备同步操作密码状态…");
                        }
                    }));
            gPw.addView(divider());
        }
        gPw.addView(settingRow("👁", "查看家庭码",
                "给小终端配网或新设备配对时填（需输主密码，可复制）", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showFamilyCode();
                    }
                }));
        gPw.addView(divider());
        gPw.addView(settingRow("🔄", "重新设置家庭码 / 密码",
                "所有设备必须填一致，改完要逐台同步（需输当前密码）", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        requireOpPinThenMain(new Runnable() {
                            @Override public void run() { showSetup(); }
                        });
                    }
                }));
        ll.addView(gPw);

        ll.addView(sectionTitle("通信方式"));
        LinearLayout gNet = settingsGroup();
        gNet.addView(settingRow("📶", "通信方式（全家同步）",
                Config.transportModeLabel(this)
                        + " · " + GuardService.lanStatusText(this)
                        + " · 改动自动同步到所有设备", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        chooseTransportMode();
                    }
                }));
        gNet.addView(divider());
        String customHost = Config.customMqttHost(this);
        gNet.addView(settingRow("🖥", "自定义中转服务器（全家同步）",
                customHost.length() > 0
                        ? customHost + ":" + Config.customMqttPort(this)
                                + "（自建 Mosquitto/EMQX，点此修改，自动同步）"
                        : "未设置，使用公共服务器 broker.emqx.io，点此自建（自动同步）",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        editCustomBroker();
                    }
                }));
        gNet.addView(divider());
        gNet.addView(settingRow("🔄", "通信设置同步状态",
                "查看每台设备已同步/待同步；离线设备回来后自动补同步",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showCommSyncStatusDialog();
                    }
                }));
        ll.addView(gNet);
        TextView netTip = caption("在家同一 Wi-Fi 下自动局域网直连（快、"
                + "截图更高清、不经过互联网）；不在同一网络时自动走互联网"
                + "中转，服务器只能看到加密内容。通信方式和自定义服务器"
                + "在任意一台改动后自动同步到全家设备。"
                + "如果只在家里用，推荐选“仅局域网”：完全不经过互联网，"
                + "最私密；代价是出门在外就看不到设备状态，不在同一 Wi-Fi "
                + "的设备要回来后才同步。");
        netTip.setPadding(dp(8), dp(6), dp(8), 0);
        ll.addView(netTip);

        if (control) {
            ll.addView(sectionTitle("通知与提醒"));
            LinearLayout g2 = settingsGroup();
            g2.addView(switchRow("🔔", "提醒通知",
                    "黑名单拦截、防关闭触碰等会发通知",
                    "已关闭：只记录在“日志”页，不发通知",
                    Config.notifyAlerts(this),
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                            Config.setNotifyAlerts(MainActivity.this, on);
                            toast(on ? "提醒通知已开启" : "提醒通知已关闭（日志仍记录）");
                        }
                    }));
            g2.addView(divider());
            g2.addView(switchRow("📴", "离线报警",
                    "设备超过 60 秒无上报时发通知",
                    "已关闭：离线只记录在“日志”页",
                    Config.offlineAlerts(this),
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                            Config.setOfflineAlerts(MainActivity.this, on);
                            toast(on ? "离线报警已开启" : "离线报警已关闭（日志仍记录）");
                        }
                    }));
            g2.addView(divider());
            g2.addView(switchRow("📟", "小终端显示",
                    "把设备状态摘要加密发给桌面小终端显示，黑名单拦截时终端响铃（不发截图）；终端上也能发提醒、关闭当前应用。只在一台监控手机打开",
                    "已关闭：小终端收不到状态，也不能发提醒/关闭应用。打开后按提示给终端配网。只在一台监控手机打开",
                    Config.terminalEnabled(this),
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                            Config.setTerminalEnabled(MainActivity.this, on);
                            if (on) {
                                GuardService.requestTerminalPublish();
                                showStyled(new AlertDialog.Builder(
                                        MainActivity.this)
                                    .setTitle("给小终端配网")
                                    .setMessage("1. 终端开机显示“请配网”后，"
                                        + "手机连热点 XuebanTerminal\n"
                                        + "2. 浏览器打开 192.168.4.1\n"
                                        + "3. 填家里 WiFi、家庭码和主密码，保存\n\n"
                                        + "只在一台监控手机打开这个开关，"
                                        + "两台都开终端会来回跳。")
                                    .setPositiveButton("知道了", null)
                                    .create(), C_PRIMARY);
                            } else {
                                GuardService.clearTerminalRetained();
                                toast("小终端显示已关闭");
                            }
                        }
                    }));
            if (Config.terminalEnabled(this)) {
                g2.addView(divider());
                g2.addView(settingRow("📟", "小终端发送状态",
                        GuardService.terminalDiagText()
                                + (ignoringBattery() ? ""
                                    : "。⚠ 电池未设为不限制，手机后台可能被系统冻结导致终端数据旧，点此设置"),
                        false,
                        new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                if (!ignoringBattery()) {
                                    try {
                                        Intent i = new Intent(Settings
                                                .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                                        i.setData(Uri.parse("package:"
                                                + getPackageName()));
                                        startActivity(i);
                                    } catch (Exception e) {
                                        openSettings(new Intent(Settings
                                                .ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                                    }
                                    toast("选“允许”后，再到系统设置→应用→学伴守护→省电策略选“无限制”、打开自启动");
                                } else {
                                    GuardService.requestTerminalPublish();
                                    toast("已立即发送一次，稍等几秒看终端");
                                    showHome();
                                    selectPage(PAGE_SETTINGS);
                                }
                            }
                        }));
            }
            g2.addView(divider());
            g2.addView(settingRow("📸", "截图保留",
                    Config.screenshotRetentionLabel(this)
                            + " · 每台设备只保留最近一张，点此修改", false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            chooseScreenshotRetention();
                        }
                    }));
            g2.addView(divider());
            g2.addView(settingRow("📬", "系统通知权限",
                    notificationsEnabled() ? "已允许" : "未允许，点此打开", false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { requestNotifications(); }
                    }));
            g2.addView(divider());
            g2.addView(settingRow("💬", "提醒预设管理",
                    "编辑发提醒的常用语（增删/排序），全家同步，爸爸妈妈共用",
                    false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            openPresetManager();
                        }
                    }));
            ll.addView(g2);
        } else {
            ll.addView(sectionTitle("权限与保护"));
            LinearLayout g2 = settingsGroup();
            g2.addView(settingRow("✓", "权限清单",
                    "使用情况访问、无障碍、设备管理员防卸载等逐项检查", false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { openSubPage(PAGE_PERMS, "权限清单"); }
                    }));
            ll.addView(g2);
        }

        ll.addView(sectionTitle("安全与帮助"));
        LinearLayout g4 = settingsGroup();
        g4.addView(settingRow("📶", "局域网诊断",
                "本机地址、设备直连状态、最近发现和连接失败原因（实时画面连不上时看这里）",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showLanDiagnostics();
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("🛡", "安全自检",
                "家庭码/密码强度、操作密码、通信方式、防卸载、无障碍、异常消息",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_SECURITY, "安全自检");
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("📷", "显示配对二维码",
                "新设备扫码加入家庭：选角色、输主密码，家庭码和规则自动带过去（5 分钟有效）",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        requireOpPin(Config.SCOPE_ALWAYS, new Runnable() {
                            @Override public void run() {
                                showPairingQrFlow();
                            }
                        });
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("💾", "配置备份导入导出",
                "主密码加密备份：保存文件、分享发送或二维码；换设备扫码导入恢复",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_BACKUP, "配置备份");
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("🧾", "操作日志",
                "谁（爸爸/妈妈设备）什么时候改了规则、批准了延时，全家同步可查",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_AUDIT, "操作日志");
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("📋", "事件日志",
                "设备上下线、拦截、提醒确认等事件记录", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_LOG, "事件日志");
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("📖", "使用说明", "快速上手、权限、截图巡查、常见问题", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_HELP, "使用说明");
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("ℹ", "关于学伴守护",
                "版本 v" + versionName() + "（" + versionCode() + "）", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_ABOUT, "关于");
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("🆕", "更新日志",
                "查看每个版本新增和改进的功能", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_CHANGELOG, "更新日志");
                    }
                }));
        g4.addView(divider());
        g4.addView(settingRow("❤", "支持开发（自愿捐赠）",
                "觉得好用可以请开发者喝杯咖啡，完全自愿", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showDonateDialog();
                    }
                }));
        ll.addView(g4);

        TextView footer = caption("学伴守护 v" + versionName()
                + " · © 2026 学伴守护 · 家庭自用");
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(24), 0, dp(8));
        ll.addView(footer);
        return scroll(ll);
    }

    private void showLanDiagnostics() {
        showStyled(new AlertDialog.Builder(this)
                .setTitle("局域网诊断")
                .setMessage(GuardService.lanDiagnosticsText(this))
                .setPositiveButton("重新检测",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(
                                    DialogInterface d, int w) {
                                GuardService.kickAllLanReconnect();
                                toast("正在重新发现局域网设备…");
                                new android.os.Handler(
                                        android.os.Looper.getMainLooper())
                                        .postDelayed(new Runnable() {
                                    @Override public void run() {
                                        showLanDiagnostics();
                                    }
                                }, 2500L);
                            }
                        })
                .setNegativeButton("关闭", null)
                .create(), C_PRIMARY);
    }

    private void chooseScreenshotRetention() {
        final String[] values = {Config.SHOT_KEEP_VIEW_ONCE,
                Config.SHOT_KEEP_1H, Config.SHOT_KEEP_LATEST};
        final String[] labels = {"看完即删（全屏看完关闭就删）",
                "保留 1 小时（默认，到期自动删）",
                "保留最近一张（直到新截图替换或手动删除）"};
        String cur = Config.screenshotRetention(this);
        int checked = 1;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(cur)) checked = i;
        }
        showStyled(new AlertDialog.Builder(this)
                .setTitle("截图保留")
                .setSingleChoiceItems(labels, checked,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                Config.setScreenshotRetention(
                                        MainActivity.this, values[which]);
                                GuardService.cleanupExpiredScreenshots(
                                        MainActivity.this);
                                d.dismiss();
                                toast("截图保留：" + labels[which]);
                                showHome();
                                selectPage(PAGE_SETTINGS);
                            }
                        })
                .setNegativeButton("取消", null)
                .create(), C_PRIMARY);
    }

    /** Per-device comm-settings sync lines （已同步/待同步）. */
    private java.util.List<String> commSyncStatusLines() {
        java.util.List<String> lines = new ArrayList<String>();
        lines.add("本机：" + Config.transportModeLabel(this)
                + " ✅ 当前设置");
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            java.util.Iterator<String> keys = devices.keys();
            long ownVersion = Config.commModeVersion(this);
            long now = System.currentTimeMillis();
            while (keys.hasNext()) {
                String id = keys.next();
                JSONObject e = devices.optJSONObject(id);
                if (e == null) continue;
                String name = e.optString("name", "设备");
                JSONObject st = e.optJSONObject("state");
                long peerVersion = st == null ? -1
                        : st.optLong("commModeVersion", -1);
                String peerMode = st == null ? ""
                        : st.optString("commMode", "");
                boolean online = now - e.optLong("last_seen", 0) < 90000;
                String status;
                if (peerVersion < 0) {
                    status = "⏳ 待同步（旧版本未上报通信设置，"
                            + "升级后自动同步）";
                } else if (peerVersion >= ownVersion) {
                    status = "✅ 已同步（"
                            + Config.transportModeLabelOf(peerMode) + "）";
                } else if (online) {
                    status = "⏳ 待同步（在线，正在同步…）";
                } else {
                    status = "⏳ 待同步（离线，回来后自动同步）";
                }
                lines.add("「" + name + "」：" + status + " · "
                        + GuardService.transportLabelForDevice(id)
                        + (online ? "" : " · 离线"));
            }
        } catch (Exception ignored) {}
        return lines;
    }

    private void showCommSyncStatusDialog() {
        GuardService.requestCommModeSync(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        for (String line : commSyncStatusLines()) {
            box.addView(text(line, 15, C_TEXT, false));
        }
        box.addView(caption("通信方式和自定义中转服务器在任意一台设备改动后，"
                + "会自动同步到家里所有设备；离线或暂时联系不上的设备，"
                + "回来后自动补同步。其他监控端同理，上线后自动同步。"));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        showStyled(new AlertDialog.Builder(this)
                .setTitle("通信设置同步状态")
                .setView(dialogScroll(scroll))
                .setPositiveButton("完成", null)
                .create(), C_PRIMARY);
    }

    /** Names of known devices not currently LAN-linked. */
    private String nonLanDeviceNames() {
        StringBuilder sb = new StringBuilder();
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            java.util.Iterator<String> keys = devices.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                JSONObject e = devices.optJSONObject(id);
                if (e == null || GuardService.lanConnectedTo(id)) continue;
                if (sb.length() > 0) sb.append("、");
                sb.append("「").append(e.optString("name", "设备"))
                        .append("」");
            }
        } catch (Exception ignored) {}
        return sb.toString();
    }

    /**
     * Confirm a comm-mode change with the catch-22 warning:
     * switching to 仅局域网/仅互联网 can strand devices that are
     * only reachable on the other path until they return to it.
     */
    private void confirmTransportModeChange(final String mode) {
        confirmTransportModeChange(mode, false);
    }

    private void confirmTransportModeChange(final String mode,
                                            final boolean stayMonitor) {
        if (mode.equals(Config.transportMode(this))) {
            toast("已经是" + Config.transportModeLabel(this));
            return;
        }
        String label = Config.transportModeLabelOf(mode);
        StringBuilder msg = new StringBuilder();
        msg.append("改成“").append(label)
                .append("”后，新设置会同步到家里所有设备")
                .append("（含自定义中转服务器），不用逐台改。\n\n");
        if (Config.TRANSPORT_LAN.equals(mode)) {
            String nonLan = nonLanDeviceNames();
            msg.append("⚠ 仅局域网只在同一 Wi-Fi 下通信。");
            if (nonLan.length() > 0) {
                msg.append("现在不在同一局域网/离线的设备：")
                        .append(nonLan)
                        .append("。切换时会先通过当前连接把新设置发给它们；")
                        .append("没收到的要等回到同一 Wi-Fi 才同步，")
                        .append("在此之前无法通信（显示离线）。")
                        .append("想切回自动，也要等同一 Wi-Fi 或在那台")
                        .append("设备上手动改。");
            } else {
                msg.append("出门在外将看不到设备；不在同一 Wi-Fi 的")
                        .append("设备要回来后才同步，在此之前无法通信。");
            }
        } else if (Config.TRANSPORT_INTERNET.equals(mode)) {
            msg.append("⚠ 仅互联网始终走中转服务器，不再局域网直连。")
                    .append("没有互联网的设备（只连局域网/断网）收不到")
                    .append("新设置、同步后也无法通信，要等它联网或")
                    .append("手动改回后才恢复。");
        } else {
            msg.append("自动模式在家走局域网直连、出门走中转，")
                    .append("设备回来后都会自动补同步，一般不会失联。");
        }
        msg.append("\n\n当前各设备同步状态：\n");
        for (String line : commSyncStatusLines()) {
            msg.append(line).append("\n");
        }
        confirmDialog("切换为" + label + "？", msg.toString(),
                "确认切换并同步", C_PRIMARY, new Runnable() {
                    @Override public void run() {
                        Config.setTransportMode(MainActivity.this, mode);
                        GuardService.applyCommModeChange(
                                MainActivity.this);
                        toast("通信方式已改为"
                                + Config.transportModeLabel(
                                        MainActivity.this)
                                + "，正在同步到家里所有设备");
                        showHome();
                        selectPage(stayMonitor
                                ? PAGE_MONITOR : PAGE_SETTINGS);
                    }
                }, null);
    }

    /** Transport mode picker; always-protected category. */
    private void chooseTransportMode() {
        Runnable show = new Runnable() {
            @Override public void run() {
                final String[] values = {Config.TRANSPORT_AUTO,
                        Config.TRANSPORT_LAN, Config.TRANSPORT_INTERNET};
                final String[] labels = {
                        "自动（局域网优先，默认）：在家直连，出门走中转",
                        "仅局域网：只在同一 Wi-Fi 下通信，不上互联网",
                        "仅互联网：始终走中转服务器"};
                String cur = Config.transportMode(MainActivity.this);
                int checked = 0;
                for (int i = 0; i < values.length; i++) {
                    if (values[i].equals(cur)) checked = i;
                }
                showStyled(new AlertDialog.Builder(MainActivity.this)
                        .setTitle("通信方式")
                        .setSingleChoiceItems(labels, checked,
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        d.dismiss();
                                        confirmTransportModeChange(
                                                values[which]);
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .create(), C_PRIMARY);
            }
        };
        requireCommChangeAuth(show);
    }

    /** Comm-mode/broker changes: 操作密码 on control end (when set),
     *  main password on controlled end. */
    private void requireCommChangeAuth(Runnable show) {
        // Always-protected category: 操作密码 when enabled, else
        // main password. Applies on controlled devices too.
        requireOpPin(Config.SCOPE_ALWAYS, show);
    }

    /** Custom MQTT broker editor; password-gated on controlled end. */
    private void editCustomBroker() {
        Runnable show = new Runnable() {
            @Override public void run() {
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(20), dp(8), dp(20), 0);
                box.addView(caption("自建 Mosquitto/EMQX 时填服务器地址。"
                        + "保存后会自动同步到家里所有设备，不用逐台填；"
                        + "连不上时自动回退公共服务器。留空 = 只用公共服务器。"
                        + "⚠ 地址填错时，仅靠中转的设备可能暂时联系不上，"
                        + "回来同一局域网后自动补同步。"));
                final EditText etHost = input("服务器地址，如 192.168.1.10 或 mqtt.example.com",
                        false);
                etHost.setText(Config.customMqttHost(MainActivity.this));
                box.addView(etHost);
                final EditText etPort = input("端口（默认 1883）", false);
                etPort.setInputType(InputType.TYPE_CLASS_NUMBER);
                etPort.setText(String.valueOf(
                        Config.customMqttPort(MainActivity.this)));
                box.addView(etPort);
                final AlertDialog dialog = new AlertDialog.Builder(
                        MainActivity.this)
                        .setTitle("自定义中转服务器")
                        .setView(dialogScroll(box))
                        .setPositiveButton("保存", null)
                        .setNeutralButton("清除",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int w) {
                                        Config.setCustomMqtt(
                                                MainActivity.this, "", 1883);
                                        GuardService.applyCommModeChange(
                                                MainActivity.this);
                                        toast("已清除，改用公共服务器，"
                                                + "正在同步到家里所有设备");
                                        showHome();
                                        selectPage(PAGE_SETTINGS);
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .create();
                showStyled(dialog, C_PRIMARY);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                String host = etHost.getText().toString().trim();
                                int port = 1883;
                                try {
                                    port = Integer.parseInt(
                                            etPort.getText().toString().trim());
                                } catch (Exception ignored) {}
                                if (host.length() > 0
                                        && (port < 1 || port > 65535)) {
                                    toast("端口要在 1–65535 之间");
                                    return;
                                }
                                Config.setCustomMqtt(MainActivity.this,
                                        host, port);
                                GuardService.applyCommModeChange(
                                        MainActivity.this);
                                dialog.dismiss();
                                toast((host.length() > 0
                                        ? "中转服务器已设为 " + host + ":" + port
                                        : "已改用公共服务器")
                                        + "，正在同步到家里所有设备");
                                showHome();
                                selectPage(PAGE_SETTINGS);
                            }
                        });
            }
        };
        requireCommChangeAuth(show);
    }

    private void editDeviceName() {
        askPasswordRoutine(new Runnable() {
            @Override public void run() {
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(20), dp(8), dp(20), 0);
                final EditText et = input("设备名称，如：孩子的设备", false);
                et.setText(Config.deviceName(MainActivity.this));
                et.setSelection(et.getText().length());
                box.addView(et);
                box.addView(caption(Config.isControl(MainActivity.this)
                        ? "监控端名称只在本机显示。"
                        : "新名称会在下一次上报时同步到监控端。"));
                final AlertDialog dialog = new AlertDialog.Builder(MainActivity.this)
                        .setTitle("修改设备名称")
                        .setView(dialogScroll(box))
                        .setPositiveButton("保存", null)
                        .setNegativeButton("取消", null)
                        .create();
                showStyled(dialog, C_PRIMARY);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                String name = et.getText().toString().trim();
                                if (name.length() == 0) {
                                    toast("设备名称不能为空");
                                    return;
                                }
                                Config.setDeviceName(MainActivity.this, name);
                                dialog.dismiss();
                                toast("设备名称已改为「" + name + "」");
                                showHome();
                            }
                        });
            }
        });
    }

    /** "before + 来自{自称}的提醒（自称橙色加粗） + after" preview. */
    private CharSequence parentTitlePreview(String before, String after) {
        android.text.SpannableStringBuilder b =
                new android.text.SpannableStringBuilder();
        b.append(before);
        b.append(Config.reminderTitle(this));
        b.append(after);
        return b;
    }

    /**
     * 家长自称 (v2.5.2): per-device, deliberately NOT synced —
     * 爸爸's phone says 爸爸, 妈妈's phone says 妈妈. Stored locally
     * only and sent as senderTitle with each reminder. Changing it
     * always requires the 操作密码 (or main password when no
     * 操作密码 is set), like other sensitive settings.
     */
    private void editParentName() {
        requireOpPin(Config.SCOPE_ALWAYS, new Runnable() {
            @Override public void run() { showParentNameDialog(); }
        });
    }

    private void showParentNameDialog() {
        final String[] presets = {"爸爸", "妈妈", "家长"};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("这台设备发提醒时，设备上会显示“来自{自称}的提醒”，"
                + "自称橙色加粗，孩子一眼能看出是谁发的。"
                + "每台设备各自设置、不全家同步：爸爸设备设“爸爸”，"
                + "妈妈设备设“妈妈”。", 15, C_TEXT, false));

        // Live preview card, same title the tablet will show.
        final TextView preview = text(
                Config.reminderTitle(this), 20, C_TEXT2, false);
        preview.setGravity(Gravity.CENTER);
        preview.setPadding(dp(16), dp(14), dp(16), dp(14));
        preview.setBackground(rounded(C_AMBER_SOFT, 14, C_ORANGE, 1));
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pvLp.setMargins(0, dp(12), 0, dp(12));
        preview.setLayoutParams(pvLp);
        box.addView(preview);

        final EditText et = input("自定义自称，如：老爸 / 奶奶", false);
        et.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(
                        Config.PARENT_NAME_MAX)});
        et.setText(Config.parentName(this));
        et.setSelection(et.getText().length());
        et.setTextSize(17);
        et.setMinHeight(dp(56));

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        final java.util.List<Button> presetButtons =
                new java.util.ArrayList<Button>();
        final Runnable[] paintPresets = new Runnable[1];
        paintPresets[0] = new Runnable() {
            @Override public void run() {
                String cur = et.getText().toString().trim();
                for (int i = 0; i < presetButtons.size(); i++) {
                    boolean sel = presets[i].equals(cur);
                    Button chip = presetButtons.get(i);
                    chip.setTextColor(sel ? Color.WHITE : C_PRIMARY_DARK);
                    chip.setBackground(pressable(
                            sel ? C_ORANGE : C_PRIMARY_SOFT, 14,
                            sel ? C_ORANGE : C_BORDER, sel ? 0 : 1));
                }
            }
        };
        for (final String preset : presets) {
            Button chip = compactActionButton(preset, C_PRIMARY_SOFT,
                    C_PRIMARY_DARK, 1f);
            chip.setTextSize(16);
            chip.setMinHeight(dp(52));
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) chip.getLayoutParams();
            lp.height = dp(52);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    et.setText(preset);
                    et.setSelection(preset.length());
                }
            });
            presetButtons.add(chip);
            presetRow.addView(chip);
        }
        box.addView(presetRow);
        box.addView(et);
        box.addView(caption("点上面预设或自己输入，最多 "
                + Config.PARENT_NAME_MAX + " 个字；只改这台设备，"
                + "其他设备不受影响。"));
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence cs,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence cs,
                    int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                preview.setText(Config.reminderTitle(
                        e.toString()));
                paintPresets[0].run();
            }
        });
        paintPresets[0].run();

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("家长自称（本机）")
                .setView(dialogScroll(box))
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dialog, C_ORANGE);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String name = Config.sanitizeParentName(
                                et.getText().toString());
                        if (name.length() == 0) {
                            toast("自称不能为空，选一个预设或输入自定义词");
                            return;
                        }
                        Config.setParentName(
                                MainActivity.this, name);
                        dialog.dismiss();
                        toast("家长自称已设为「" + name
                                + "」，本机发提醒将显示“来自" + name
                                + "的提醒”");
                        showHome();
                        selectPage(PAGE_SETTINGS);
                    }
                });
    }

    // ---------- 使用说明 page ----------

    private void helpSection(LinearLayout ll, String title, String body) {
        ll.addView(sectionTitle(title));
        LinearLayout c = card();
        TextView tv = text(body, 15, C_TEXT, false);
        tv.setLineSpacing(dp(4), 1.25f);
        c.addView(tv);
        ll.addView(c);
    }

    // ---------- 安全自检 (v2.5) ----------

    /** One check line: ✓/⚠ + title + detail + optional fix button. */
    private View securityRow(boolean ok, String title, String detail,
                             String fixLabel,
                             View.OnClickListener fix) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(10), dp(8), dp(10));
        row.setMinimumHeight(dp(56));
        TextView mark = text(ok ? "✓" : "⚠", 20,
                ok ? C_GREEN : C_ORANGE, true);
        mark.setGravity(Gravity.CENTER);
        mark.setLayoutParams(new LinearLayout.LayoutParams(dp(40),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(mark);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text(title, 16, C_TEXT, false));
        texts.addView(text(detail, 13, C_TEXT2, false));
        row.addView(texts);
        if (fixLabel != null && fix != null) {
            Button b = compactActionButton(fixLabel, C_PRIMARY_SOFT,
                    C_PRIMARY, 0f);
            b.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            b.setOnClickListener(fix);
            row.addView(b);
        }
        return row;
    }

    private View buildSecurityPage() {
        final boolean control = Config.isControl(this);
        LinearLayout ll = column();
        ll.addView(caption("逐项检查这台设备的安全状态。⚠ 不是故障，"
                + "是建议改进的地方，点右边按钮可直接处理。"));

        LinearLayout g = settingsGroup();

        int famScore = Config.familyCodeStrength(this);
        String famLen = Config.familyCode(this).length() > 0
                ? Config.familyCode(this).length() + " 位" : "未知长度";
        g.addView(securityRow(famScore >= 2,
                "家庭码强度：" + (famScore < 0 ? "未知"
                        : Config.strengthLabel(famScore)),
                famScore < 0
                        ? "旧版本设置的家庭码无法评估。家庭码+密码决定加密"
                                + "密钥，建议重新设置时用随机生成的长家庭码"
                        : "当前 " + famLen + "。家庭码+密码决定加密密钥，"
                                + "越长越随机，别人越难猜"
                                + (famScore >= 2 ? "" : "；建议换随机长家庭码（所有设备逐台同步）"),
                famScore >= 2 ? null : "去修改",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        requireOpPinThenMain(new Runnable() {
                            @Override public void run() { showSetup(); }
                        });
                    }
                }));
        g.addView(divider());

        int pwScore = Config.passwordStrength(this);
        g.addView(securityRow(pwScore >= 2,
                "密码强度：" + (pwScore < 0 ? "未知"
                        : Config.strengthLabel(pwScore)),
                pwScore < 0
                        ? "旧版本设置的密码无法评估。弱密码是最大的安全风险，"
                                + "建议重置为 8 位以上字母+数字混合"
                        : "弱密码是最大的安全风险：知道家庭码的人可以离线"
                                + "反复试密码。8 位以上、字母+数字混合更安全"
                                + (pwScore >= 2 ? "" : "；当前偏弱，建议重置"),
                control && pwScore < 2 ? "重置" : null,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showPasswordReset();
                    }
                }));
        g.addView(divider());

        if (control) {
            boolean pinOn = Config.opPinEnabled(this);
            g.addView(securityRow(pinOn,
                    "操作密码：" + (pinOn ? "已开启（全家同步）" : "未开启"),
                    pinOn ? opPinScopeSummary()
                            + "。孩子拿到解锁的设备也不能乱改；所有监控端共用同一个"
                            : "建议开启：孩子拿到你解锁的设备时，不能乱改黑名单、"
                                    + "远程关闭或切换角色",
                    pinOn ? null : "开启",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            manageOpPin();
                        }
                    }));
            g.addView(divider());
        }

        String mode = Config.transportMode(this);
        boolean lanOnly = Config.TRANSPORT_LAN.equals(mode);
        g.addView(securityRow(true,
                "通信方式：" + Config.transportModeLabel(this),
                lanOnly
                        ? "只走局域网，完全不经过互联网，最私密；出门在外看不到设备"
                        : "局域网优先，互联网中转兜底。中转服务器只能看到加密内容"
                                + "和收发时间/大小等元数据，看不到内容。"
                                + "只在家里用可改“仅局域网”",
                lanOnly ? null : "改仅局域网",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        requireCommChangeAuth(new Runnable() {
                            @Override public void run() {
                        showStyled(new AlertDialog.Builder(MainActivity.this)
                                .setTitle("改为仅局域网？")
                                .setMessage("改后完全不经过互联网，"
                                        + "只在同一 Wi-Fi 下通信，新设置会"
                                        + "同步到家里所有设备。出门在外将"
                                        + "看不到设备；不在同一 Wi-Fi/离线的"
                                        + "设备要回来后才同步，在此之前"
                                        + "无法通信。")
                                .setPositiveButton("改为仅局域网",
                                        new DialogInterface.OnClickListener() {
                                            @Override public void onClick(
                                                    DialogInterface d, int w) {
                                                Config.setTransportMode(
                                                        MainActivity.this,
                                                        Config.TRANSPORT_LAN);
                                                GuardService.applyCommModeChange(
                                                        MainActivity.this);
                                                toast("已改为仅局域网，"
                                                        + "正在同步到家里所有设备");
                                                showHome();
                                                openSubPage(PAGE_SECURITY,
                                                        "安全自检");
                                            }
                                        })
                                .setNegativeButton("取消", null)
                                .create(), C_PRIMARY);
                            }
                        });
                    }
                }));
        g.addView(divider());

        if (!control) {
            boolean admin = isDeviceAdminActive();
            g.addView(securityRow(admin,
                    "设备管理员防卸载：" + (admin ? "已开启" : "未开启"),
                    admin ? "学伴守护不能被直接卸载，需输密码进维护模式才能停用"
                            : "未开启时孩子长按图标就能卸载，监控随之失效，强烈建议开启",
                    admin ? null : "开启",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            toggleDeviceAdmin();
                        }
                    }));
            g.addView(divider());
            boolean a11y = isAccessibilityEnabled();
            g.addView(securityRow(a11y,
                    "无障碍服务：" + (a11y ? "已开启" : "未开启"),
                    a11y ? "实时窗口检测、远程关闭、提醒弹窗、截图巡查可用"
                            : "未开启时分屏/悬浮窗检测、远程关闭、提醒弹窗和截图都不可用",
                    a11y ? null : "去开启",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            selectPage(PAGE_PERMS);
                        }
                    }));
            g.addView(divider());
        }

        int rejected24h = Config.rejectedCountSince(
                this, 24L * 3600 * 1000);
        int rejected5m = Config.rejectedCountSince(this, 5 * 60 * 1000L);
        long lastAt = Config.rejectedLastAt(this);
        g.addView(securityRow(rejected5m <= 10,
                "异常消息：24 小时内拒绝 " + rejected24h + " 条",
                "包括解密失败、过期/重放/伪造格式的消息，都会被直接丢弃"
                        + (lastAt > 0
                                ? "；最近一次 " + timeAgo(lastAt) : "")
                        + (rejected5m > 10
                                ? "。⚠ 短时间内异常很多，可能有人在试探密码，"
                                        + "请尽快重置为强密码并考虑改仅局域网"
                                : "。少量异常多为旧版本设备或网络重发，不用担心"),
                null, null));
        ll.addView(g);

        ll.addView(sectionTitle("安全说明（大白话）"));
        LinearLayout g2 = settingsGroup();
        TextView threat = text(
                "• 所有消息都用家庭码+密码派生的密钥加密（AES-GCM）。"
                        + "互联网中转服务器只能看到密文，以及谁在什么时间"
                        + "发了多大的包，看不到内容，也改不了内容"
                        + "（改了会被校验拒绝）。\n"
                        + "• 最大的风险是弱密码/弱家庭码：知道家庭码的人"
                        + "可以拿着密文离线反复猜密码。所以密码要长、"
                        + "要混合，不要用生日和 123456。\n"
                        + "• 每条消息带时间戳和一次性编号：过期的、重复"
                        + "重放的、时间对不上的消息都会被拒绝，截获旧命令"
                        + "也无法重播。\n"
                        + "• 设备本身要设锁屏密码，并建议开启操作密码，"
                        + "防止孩子拿解锁的设备乱改设置。\n"
                        + "• 只在家里用时选“仅局域网”，数据完全不出家门。",
                14, C_TEXT2, false);
        threat.setPadding(dp(12), dp(12), dp(12), dp(12));
        g2.addView(threat);
        ll.addView(g2);
        return scroll(ll);
    }

    private View buildHelpPage() {
        LinearLayout ll = column();
        helpSection(ll, "快速上手",
                "1. 设备和每台设备都安装本应用。\n"
                + "2. 家长设备选“监控端”，每台设备选“被监控端”，设备名称各起一个不同的"
                + "（如“孩子的设备”“客厅设备”）。\n"
                + "3. 所有设备的家庭码和密码必须填得完全一致。\n"
                + "4. 设备到“权限”页逐项打开权限（全部 ✓）；再到系统设置里"
                + "允许自启动/后台运行、电池优化选不限制"
                + "（各品牌叫法不同，监控端也要）。\n"
                + "5. 回到设备“监控”页，顶部标签里应出现设备，点标签切换查看。");
        helpSection(ll, "功能总览",
                "• 实时监控：看孩子设备正在用的应用，分屏、小窗、画中画、多任务界面都能看到，浏览器还能看到正在浏览的网站。\n"
                + "• 远程关闭/拉黑：普通应用退回桌面，小窗也能关掉；黑名单应用一打开就自动拦截，首页开关一键开/关。\n"
                + "• 截图巡查：点按截图、长按查看，抽查允许的应用里在聊什么，截图自动删除。\n"
                + "• 实时画面：在家同一 Wi-Fi 时点“实时画面”，可选静默模式（约每秒 1 帧、无弹窗，5 分钟自动停）或高清模式（流畅，设备会弹录屏确认，10 分钟自动停）；观看时可点“横屏满屏”横过来满屏看；只走局域网、不保存，不在同一网络时用不了，请用截图巡查。\n"
                + "• 发提醒：全屏弹窗到孩子设备上，可编辑预设话术，孩子点“知道了”你能看到确认。\n"
                + "• 白名单模式：开启后只能用白名单里的应用，首页开关一键开/关。桌面、系统界面（音量/通知）、输入法、电话等系统必需组件始终允许，不用选。\n"
                + "• 常用应用：黑名单页和白名单选择里，常用应用排在最前（置顶、最近勾选过的、已在名单里的），长按应用可置顶/取消置顶，不用每次翻全部列表。\n"
                + "• 应用限时/使用时段：每天和单次上限、可用时间段，孩子可申请延时、你批准。\n"
                + "• 远程休息/番茄钟：全屏休息倒计时；番茄钟有倒计时小窗，孩子也能自己开始。\n"
                + "• 远程息屏：管控页最上面红色按钮点两下确认，孩子设备立刻黑屏锁屏；旁边可选第三方锁屏或系统双击锁屏（回桌面双击空白处，解锁和平时一样，需平板开“双击空白处锁屏”）；孩子按电源键还能再打开，不是关机。\n"
                + "• 每日简报：今日各应用用量、拦截次数、最近7天趋势，可每晚推送汇总。\n"
                + "• 关注与新装提醒：关注的应用一打开就通知，新装应用立刻通知。\n"
                + "• 安全：主密码+操作密码、防卸载、操作日志、配置加密备份、扫码加入家庭。\n"
                + "• 连接：同一 Wi-Fi 走局域网直连，不在同一网络自动互联网中转（加密），不用注册账号。");
        helpSection(ll, "监控与远程操作",
                "• “监控”页顶部是设备标签：左上角绿灯=已连接、红灯=离线，灯下 WiFi 图标=局域网连接、云图标=互联网连接；只有异常时标签下方才出现提醒行。当前应用卡片下方是已用时长/屏幕/电量。\n"
                + "• “当前可见应用”包含分屏、小窗、画中画并标明约占屏比例，"
                + "每个应用可单独关闭或拉黑。当前应用卡片、可见应用行、设备标签和"
                + "黑名单列表都带应用图标，一眼能认出是哪个应用"
                + "（图标由设备提取小图发送、设备缓存，不拖慢心跳上报；"
                + "没有图标时显示通用占位图）。\n"
                + "• 关闭、拉黑只作用于选中的设备。黑名单应用只要出现在任何窗口，"
                + "就会被自动退回桌面并通知家长。\n"
                + "• “黑名单”页可以主动管理：先获取选中设备的应用列表，勾选要拉黑的应用；"
                + "顶部有拦截总开关，关掉后名单保留、暂时不拦截，再打开立即恢复。"
                + "每台设备名单独立，改动自动同步，设备离线时先保存、上线后自动推送。"
                + "系统设置、桌面等保护应用不可拉黑。\n"
                + "• 上报频率：每秒检测，应用变化立即上报，10 秒一次心跳。\n"
                + "• 孩子上滑停在多任务界面（能看到各应用缩略图）时，监控页会显示"
                + "“多任务界面（可看到应用缩略图）”，并给家长发一次提醒；"
                + "这和停在桌面是两种状态，分得清。");
        helpSection(ll, "安卓设备通用",
                "学伴守护不分手机和平板：任何安卓设备都能当监控端，"
                + "也都能当被监控端，一台设备可以监控多台设备。"
                + "角色只分监控端/被监控端，设备名字自己起"
                + "（如大pad、小pad）。");
        helpSection(ll, "局域网下放宽验证",
                "设置→密码与恢复里的开关（默认开）：局域网直连时，"
                + "日常设置只需操作密码，解锁 30 分钟有效，所以主密码"
                + "可以设得很长、平时不用输。黑名单每次改动、"
                + "改密码、备份导出、配对二维码、关防卸载仍严格验证；"
                + "走互联网中转时自动恢复严格模式。");
        helpSection(ll, "通信方式（局域网优先）",
                "在家各设备连同一 Wi-Fi 时，状态、命令和截图走局域网"
                + "直连（监控页显示绿色“局域网直连”），不经过互联网，"
                + "速度快、截图更高清；不在同一网络时自动改走互联网中转"
                + "（显示琥珀色“互联网中转”），中转服务器只能看到加密内容。"
                + "切换 Wi-Fi、开关飞行模式后会自动重连，约 30 秒内恢复，"
                + "不用重启应用。\n"
                + "监控页顶部有“局域网 / 自动 / 互联网”分段开关，点选即可切换（需验证）；“设置”页也可改："
                + "自动（默认）/仅局域网/仅互联网，"
                + "也可填自建 Mosquitto/EMQX 服务器地址（连不上自动回退"
                + "公共服务器）。改动需验证（操作密码/主密码），并自动同步"
                + "到家里所有设备，不用逐台改；“通信设置同步状态”可看每台"
                + "已同步/待同步。⚠ 切到仅局域网时，不在同一 Wi-Fi/离线的"
                + "设备要回来后才同步，在此之前无法通信；切到仅互联网时，"
                + "没互联网的设备同理。切换前会弹窗列出可能失联的设备。"
                + "注意：路由器开启 AP 隔离、或设备开了 VPN 时，局域网直连"
                + "可能发现不了对方，会自动走中转，功能不受影响。");
        helpSection(ll, "截图巡查",
                "在“监控”页或“截图”页点截图按钮，几秒后显示选中设备的当前画面。"
                + "点图片进入全屏查看：双指缩放、拖动、双击放大/还原，"
                + "不用保存到相册也能看清文字；想留档再点保存到相册。"
                + "截图是看完就删的巡查图：每台设备只保留最近一张，默认 1 小时后自动删除，"
                + "也可在“设置”页改成看完即删/保留最近一张，或点“删除截图”立即删。"
                + "用来抽查孩子在豆包等允许的应用里到底在聊什么。\n"
                + "要求：设备无障碍已开启、系统 Android 11 以上。息屏、防截屏页面（如支付页）"
                + "截不到，会提示原因。覆盖安装新版后若提示无截图权限，"
                + "请在设备上把“学伴守护”无障碍关掉再重新打开一次。");
        helpSection(ll, "实时画面",
                "监控页点“实时画面”，先选模式（会记住上次用的）："
                + "静默模式约每秒 1 帧、设备上无弹窗、双指可缩放，"
                + "看满 5 分钟自动停；高清模式流畅很多，但设备上会弹"
                + "系统录屏确认，要点“允许”才开始，共享期间设备通知栏"
                + "会显示“正在共享屏幕给家长”，也能在设备上停止，"
                + "看满 10 分钟自动停。两种都只在家里同一 Wi-Fi"
                + "（局域网直连）时可用，画面只在局域网内加密传输、"
                + "不保存到任何设备，关掉窗口立即停。"
                + "不在同一网络（互联网中转）时用不了实时画面，"
                + "请改用截图巡查。两台设备都要更新到同一版本。");
        helpSection(ll, "权限说明（被监控端）",
                "• 使用情况访问：检测当前应用。\n"
                + "• 无障碍服务：打开瞬间发现、分屏/小窗检测、远程关闭、截图巡查。\n"
                + "• 通知权限、电池优化白名单：保证后台稳定运行。\n"
                + "• 设备管理员防卸载：必须开启。开启后学伴守护不能被直接卸载，"
                + "想卸载必须先输密码进维护模式停用它；未开启时孩子长按图标就能卸载。"
                + "停用时家长设备会收到提醒。\n"
                + "• 监控服务（后台运行）：负责上报正在使用的应用、接收远程关闭/拉黑命令。"
                + "在“设置→守护与角色”里可启停，停止需输密码；停止后这台设备不再上报，"
                + "监控端会显示离线。\n"
                + "点权限按钮会先要求输密码进入维护模式（5 分钟）再打开设置页，这是防关闭保护。");
        helpSection(ll, "守护与角色（设置页第一张卡）",
                "“设置”页第一张卡把角色、监控服务和防卸载放在一起："
                + "顶部显示当前角色和监控服务运行中/已停止；点“监控端/被监控端”"
                + "切换角色（两个方向都要输密码，孩子自己切不出去）；"
                + "“监控服务（后台运行）”开关负责上报和接收远程命令，停止需输密码，"
                + "停止后不再上报、监控端显示离线；被监控端还有一行“设备管理员防卸载”，"
                + "开启后不能被直接卸载，未开启时孩子长按图标就能删。\n"
                + "切换角色后家庭码、密码、设备编号和设置都保留，不用重新配对，也能再切回来。"
                + "设备切成监控端后，其他监控端会收到通知并标明，不会误报离线。"
                + "注意：如果这是家里唯一的监控端，切换后就没有设备能查看设备了。");
        helpSection(ll, "忘记密码怎么办",
                "• 还记得家庭码、监控端还在：不用输旧密码。在家长设备"
                + "“设置→密码与恢复→重置家庭密码”，填家庭码和新密码，"
                + "新密码会自动下发到本机和所有设备（离线设备上线后补推），"
                + "之后所有设备解锁都用新密码。重置和首次设置时可点"
                + "“推荐强密码”：本机随机生成 3 个选项（16 位混合/好记好输的"
                + "音节组/12 位混合），点按填入、可复制，请保存到密码管理器"
                + "或记下来。新密码用旧密钥加密下发；旧密码弱或可能泄露时，"
                + "建议改“仅局域网”后在家里重置。离线设备同步前无法与已切换"
                + "新密码的设备正常通信，上线自动补推后恢复；重置后点"
                + "“重置家庭密码”可看每台的已同步/待同步状态并重新下发。\n"
                + "• 操作密码（建议开启）：在“设置→密码与恢复”开启，"
                + "“操作密码保护范围”可逐项开关哪些操作要验证：默认黑名单管理"
                + "（查看免密，改名单/拦截开关时输）、远程关闭/拉黑、"
                + "切换角色/删除设备需验证；截图巡查、发提醒默认不验证"
                + "（方便随时巡查，可打开）。改密码/通信方式/安全自检一键修复"
                + "始终验证，不能关。解锁后 5 分钟内不用重复输，但离开黑名单页"
                + "或切到后台立即重新锁定。设置/修改/关闭操作密码需先输操作密码"
                + "（已开启时）再输主密码。未开启操作密码时，受保护的敏感设置"
                + "改输主密码，不会裸奔。\n"
                + "• 操作密码全家同步：在任意一台监控端设置/修改/关闭后，"
                + "会自动同步到家里所有设备（被监控设备也保存，切换为监控端后"
                + "直接生效），所有监控端共用同一个，不用逐台设置。同步只传"
                + "加密后的校验信息，不传操作密码本身。设备离线时，回来后"
                + "自动补同步；两台设备同时修改时，以最后修改的那次为准。"
                + "保护范围的开关也随操作密码一起全家同步。\n"
                + "• 家庭码也忘了、或所有设备都进不去：没有后门，只能逐台到系统设置里"
                + "停用“设备管理员防卸载”后清除应用数据或卸载重装，再重新配对"
                + "（黑名单等设置会丢失）。所以请把家庭码和密码记在安全的地方。");
        helpSection(ll, "发提醒（远程警告弹窗）",
                "监控页选中设备后点橙色“发提醒”：可点预设（预设可编辑：发提醒弹窗点“编辑预设”或长按预设，也可在“设置→提醒预设管理”增删/排序/恢复默认，全家同步；默认有赶紧学习、专心写作业、"
                + "休息眼睛、吃饭、睡觉等）或自己输入，自定义内容会记住最近用过的，"
                + "下次点按复用；可开关震动和提示音。提醒会全屏弹到设备当前界面上"
                + "（盖住正在用的应用），孩子点“知道了”后设备日志显示“孩子已确认”；"
                + "60 秒没点自动消失，设备显示“超时未确认”。\n"
                + "设备息屏/锁屏时提醒先排队并通知，5 分钟内解锁会弹出；"
                + "设备离线超过 5 分钟提醒自动过期，不会事后突然弹出，"
                + "设备显示“未送达/已过期”。同一台设备两次提醒至少间隔 5 秒。"
                + "设备无障碍未开启时改用全屏通知显示，效果弱一些，"
                + "建议保持无障碍开启。\n"
                + "提醒标题是“来自{自称}的提醒”，自称橙色加粗显示。"
                + "在“设置→守护与角色→家长自称（本机）”可改成爸爸/"
                + "妈妈或自定义词（最多 8 个字，需输密码）。"
                + "自称是每台设备各自的、不全家同步：爸爸设备设爸爸、"
                + "妈妈设备设妈妈，孩子一看就知道是谁发的。");
        helpSection(ll, "安全自检与密码强度",
                "“设置→安全与帮助→安全自检”逐项检查：家庭码/密码强度、"
                + "操作密码、通信方式、防卸载、无障碍、异常消息数量，"
                + "并给出改进建议和一键处理。\n"
                + "家庭码+密码决定加密密钥：中转服务器只能看到密文和收发时间/大小，"
                + "看不到内容；最大的风险是弱密码被离线猜中，所以密码至少 8 位、"
                + "字母+数字混合，家庭码建议用设置时随机生成的长串。"
                + "旧的弱密码不会被锁在门外，但自检会标出来，建议重置。\n"
                + "每条消息带时间戳和一次性编号，过期/重放/伪造的消息会被拒绝；"
                + "短时间内异常消息很多时会报警并限速。只在家里用时，"
                + "把通信方式改成“仅局域网”最私密。");
        helpSection(ll, "防关闭与离线报警",
                "停服务、改设置、换角色都要密码；没输密码打开能关闭守护的设置页会被退回桌面"
                + "并通知家长。被监控端不会出现在多任务界面里，孩子划不掉它；"
                + "服务被杀后会靠看门狗/开机自启自动恢复。设备超过 60 秒无上报，"
                + "设备会收到“已离线（可能被划掉/强停）”报警"
                + "（可在“设置”页关闭通知，日志仍会记录）。\n"
                + "请在设备上做齐：开启“设备管理员防卸载”；允许自启动/后台运行、"
                + "电池优化选不限制（各品牌叫法不同）；"
                + "系统有“应用锁”时用它锁上系统“设置”。\n"
                + "上限：没有设备所有者（Device Owner）模式时，设置里强行停止、"
                + "安全模式、关机、恢复出厂无法完全拦截，只能报警+自恢复。"
                + "设备所有者模式最强，但要恢复出厂后用电脑 ADB 设置，暂不默认，"
                + "需要时找开发者协助。");
        helpSection(ll, "管控：白名单模式/限时/时段",
                "底部“管控”页对选中的设备设置，规则加密同步到设备、"
                + "离线也照常执行；改规则默认需操作密码（保护范围里可调）。\n"
                + "• 白名单模式：开启后只允许白名单应用（桌面、系统界面（音量/通知）、输入法、电话等系统必需组件始终允许，不用选，也不能拉黑），其他应用（含分屏/小窗）"
                + "打开就退回桌面并通知你。监控页也有快捷开关。\n"
                + "• 应用限时：给某个应用设每天上限和单次上限（如豆包每天40分/单次20分）。"
                + "快到时设备先弹窗提醒（还剩约5分钟），到时自动关闭并拦住重开；"
                + "孩子可在设备上点“申请多用10分钟”，你设备会弹窗批准/拒绝。\n"
                + "• 使用时段：如 07:00–21:30，时段外只允许白名单、时钟、词典类，"
                + "其他显示休息页。\n"
                + "• 关注名单：名单里的应用一打开就通知你（5分钟内不重复）。"
                + "设备新装应用也会立刻通知。\n"
                + "• 远程休息：让设备全屏显示休息倒计时 5/10/20 分钟，"
                + "期间用不了其他应用；可提前结束，设备上家长输密码也能结束。\n"
                + "• 远程息屏：管控页最上面红色按钮点两下确认，"
                + "设备立刻黑屏锁屏，按钮会变成“设备已息屏”，不用输密码；"
                + "孩子按电源键还能再打开，不是关机。"
                + "按钮下可选锁屏方式：第三方锁屏（下次解锁可能要输密码）"
                + "或系统双击锁屏（回桌面双击空白处、避开图标，"
                + "解锁和平时一样，需平板开“双击空白处锁屏”"
                + "并开启无障碍服务）。\n"
                + "• 番茄钟：专注+休息循环（如25+5），专注时设备上有可拖动的倒计时小窗，点开可收起、提前停止要家长输密码；休息阶段是全屏休息页。孩子也能在被监控端首页自己选时长开始，不用输密码。监控端设备标签会显示番茄钟状态。");
        helpSection(ll, "今日用量与每日简报",
                "设备在本地统计每个应用的可见使用时长，随状态上报。"
                + "“管控”页底部和“简报”页能看今日各应用用量条、总时长、"
                + "拦截次数、提醒确认次数，以及最近7天用量柱状图。"
                + "“简报”页可开启每晚推送（默认21:00），到点把各设备今日汇总"
                + "发一条通知。统计从开始使用后累计。");
        helpSection(ll, "扫码加入家庭",
                "家里新增安卓设备不用手填家庭码：已设置好的家长设备打开"
                + "“设置→显示配对二维码”（需验证操作密码+主密码），"
                + "新设备首次设置点“扫码加入家庭”扫码，选监控端/被监控端、"
                + "起设备名、输一次主密码，家庭码、黑名单、管控规则、"
                + "操作密码、通信方式自动带过来。二维码主密码加密、"
                + "5 分钟过期（界面有倒计时，过期点“重新生成”），"
                + "不要截图发给外人。被监控端加入后还要到“权限”页"
                + "逐项打开无障碍等权限。");
        helpSection(ll, "配置备份导入导出",
                "“设置→安全与帮助→配置备份导入导出”：备份包含家庭码、黑名单、"
                + "管控规则、操作密码校验信息、通信方式，用主密码加密（不含截图，"
                + "不含明文密码）。可保存为文件、分享到微信/邮箱/网盘，"
                + "或显示二维码。换设备/重装时：新设备首次设置直接点"
                + "“从备份恢复”，选备份文件（或粘贴备份码、扫备份二维码），"
                + "输主密码、预览确认、选监控端/被监控端就恢复完成，"
                + "不用先手动设置家庭码和密码。已设置好的设备也可在"
                + "“设置→配置备份”导入覆盖并同步到设备。"
                + "备份文件被人拿到、没有主密码也解不开；但仍请妥善保存。");
        helpSection(ll, "操作日志与输错密码告警",
                "改规则、远程关闭/拉黑、休息、批准延时、导入导出备份等敏感操作"
                + "会记入操作日志（谁的设备、什么时间、做了什么），在“设置→操作日志”或管控页底部入口查看，"
                + "全家同步。操作密码/主密码连续输错5次会锁定5分钟，"
                + "并通知家里其他监控设备，防孩子拿设备试密码。"
                + "界面深色模式跟随系统，晚上自动变暗。");
        helpSection(ll, "常见问题",
                "• 设备开游戏设备不显示：看两边是否都“已连接”、设备“最近上报”是否在十几秒内；"
                + "监控端也要允许自启动/后台运行、电池优化选不限制。\n"
                + "• 显示设备离线：先看是不是“控制端重连中”，那不是设备离线，等几秒自动刷新。\n"
                + "• 还能卸载：说明“设备管理员防卸载”没开启（未开启时孩子长按图标就能删），"
                + "到设备“权限”页或“设置→守护与角色”开启后再试。\n"
                + "• 忘记密码：家长设备“设置→重置家庭密码”下发新密码（需记得家庭码）；"
                + "家庭码也忘了只能逐台停用设备管理员防卸载后清数据重装。\n"
                + "• 重复设备：长按顶部设备标签，或到“设置→删除设备”删掉旧条目。\n"
                + "• 截图超时：看提示卡在哪一步；各设备版本尽量保持一致，"
                + "设备无障碍关掉重开一次。\n"
                + "• 设备横屏：界面会自动切换成双栏+侧边导航，旋转不丢当前页面和选中设备。\n"
                + "• 关 Wi-Fi 再打开显示离线：新版会自动重连（约 30 秒内恢复），"
                + "界面先显示“网络已断开，等待恢复”，这不是设备离线；"
                + "若一直不恢复，确认两边通信方式设置一致。");
        return scroll(ll);
    }

    /** 支持开发：微信收款码大图，捐赠完全自愿。 */
    private void showDonateDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        ImageView qr = new ImageView(this);
        qr.setImageResource(R.drawable.donate_qr);
        qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qr.setAdjustViewBounds(true);
        qr.setContentDescription("微信收款码");
        int w = getResources().getDisplayMetrics().widthPixels;
        int size = Math.min(dp(300), (int) (w * 0.78f));
        qr.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        box.addView(qr);
        TextView tip = caption("微信扫一扫即可捐赠\n感谢支持，捐赠完全自愿，不影响任何功能。");
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(12), 0, dp(4));
        box.addView(tip);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("支持开发（自愿捐赠）")
                .setView(box)
                .setPositiveButton("关闭", null)
                .create();
        showStyled(dialog, C_PRIMARY);
    }

    // ---------- 关于 page ----------

    private View buildAboutPage() {
        LinearLayout ll = column();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.setPadding(0, dp(24), 0, dp(16));
        head.addView(badge(72, 32));
        TextView name = text("学伴守护", 24, C_TEXT, true);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(12), 0, dp(2));
        head.addView(name);
        TextView ver = text("版本 v" + versionName() + "（" + versionCode() + "）",
                14, C_TEXT2, false);
        ver.setGravity(Gravity.CENTER);
        head.addView(ver);
        ll.addView(head);

        LinearLayout desc = card();
        desc.addView(caption("家长设备实时查看设备正在用的应用（含分屏/小窗），"
                + "可远程关闭、拉黑、截图巡查、发提醒弹窗；白名单模式、应用限时、"
                + "使用时段、远程休息、番茄钟、每日简报一应俱全。密码保护、"
                + "防关闭、防卸载，一台设备可守护多台设备。"));
        ll.addView(desc);

        ll.addView(sectionTitle("应用信息"));
        LinearLayout g = settingsGroup();
        g.addView(settingRow("🏷", "应用名称", "学伴守护", false, null));
        g.addView(divider());
        g.addView(settingRow("🔢", "版本号",
                "v" + versionName() + "（versionCode " + versionCode() + "）", false, null));
        g.addView(divider());
        g.addView(settingRow("📦", "包名", getPackageName(), false, null));
        g.addView(divider());
        g.addView(settingRow("🔄", "当前角色",
                (Config.isControl(this) ? "监控端" : "被监控端")
                        + " · " + Config.deviceName(this), false, null));
        ll.addView(g);
        TextView copyHint = caption("以上为信息展示，长按任意一行可复制内容。");
        copyHint.setPadding(dp(4), dp(6), dp(4), 0);
        ll.addView(copyHint);

        ll.addView(sectionTitle("版本记录"));
        LinearLayout gLog = settingsGroup();
        gLog.addView(settingRow("🆕", "更新日志",
                "查看每个版本新增和改进的功能", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openSubPage(PAGE_CHANGELOG, "更新日志");
                    }
                }));
        ll.addView(gLog);

        ll.addView(sectionTitle("通信与隐私"));
        LinearLayout g2 = settingsGroup();
        g2.addView(settingRow("🔐", "加密通道",
                "状态、命令与截图均经 AES-GCM 加密后传输", false, null));
        g2.addView(divider());
        g2.addView(settingRow("📶", "局域网直连",
                "同一 Wi-Fi 下设备间直接通信，不经过互联网（优先）",
                false, null));
        g2.addView(divider());
        g2.addView(settingRow("🌐", "互联网中转",
                "不在同一网络时经 MQTT 服务器转发，中转方只能看到密文；"
                        + "可在设置里换成自建服务器", false, null));
        g2.addView(divider());
        g2.addView(settingRow("⚙", "当前通信方式",
                Config.transportModeLabel(this) + " · "
                        + GuardService.lanStatusText(this), false, null));
        g2.addView(divider());
        g2.addView(settingRow("💾", "本地数据",
                "设置与最近截图只保存在本机，不上传云端账号", false, null));
        ll.addView(g2);

        TextView copy = caption("© 2026 学伴守护 · 家庭自用\n"
                + "本应用为家庭自制工具，仅供自家设备守护使用。");
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(0, dp(24), 0, dp(8));
        ll.addView(copy);
        return scroll(ll);
    }
    // ---------- 更新日志 page (v3.2.2) ----------

    /** Feature-only version history, newest first. Plain language;
     *  no internal/technical details. */
    private View buildChangelogPage() {
        LinearLayout ll = column();
        TextView intro = caption("这里记录每个版本新增和改进的功能，"
                + "正式版之后的变化记录在这里。");
        ll.addView(intro);
        String[][] entries = {
            {"v1.4.9", "应用限时更好管理：已限时的应用在选择列表里打着勾排在最前，搜索也能看到打勾；取消勾选点确定即可删除限时，新勾选的应用点确定后设置时长。限时列表里每行可直接点开修改，也有删除按钮，设置时长对话框有明确的「确定保存」。只需更新监控端，被监控端不用更新。"},
            {"v1.4.8", "白名单模式更懂系统：截图、蓝牙、文件选择等系统功能组件始终允许，不会被白名单拦下，也不用加进白名单。选择白名单应用时打开就能看到全部应用列表上下滑动勾选，搜索只是辅助。事件日志每次打开都稳定显示。监控端和被监控端都要更新到这一版（白名单放行系统组件在被监控端生效）。"},
            {"v1.4.7", "管控页界面整理：锁屏方式两个选项左右等宽、选中样子统一，白名单等开关不再贴着卡片边缘，说明文字行距更舒展。只需更新监控端，被监控端不用更新。"},
            {"v1.4.6", "远程息屏改成红色大按钮，点两下确认防误触，不用再输操作密码。按钮下可选择锁屏方式：第三方锁屏，或系统双击锁屏（自动回桌面、双击空白处避开图标，解锁和平时一样，需要平板先打开“双击空白处锁屏”）。小终端同步更快：孩子关掉应用回桌面，终端能更快跟上。红色按钮、点两下确认、终端提速只更新监控端即可；系统双击锁屏和回桌面同步需要被监控端也更新到这一版。"},
            {"v1.4.5", "远程息屏移到管控页最上面，单独一个大按钮，不用再翻到休息与专注里找。小终端推送更快：手机一收到设备状态变化就立刻发给终端，设置里的小终端发送状态能看到上次发送的触发原因和最近收到设备状态的时间，终端慢时能分清是手机没收到还是没发出去。只需更新监控端，被监控端不用更新（远程息屏本身仍需被监控端在 v1.4.4 以上）。"},
            {"v1.4.4", "新增远程息屏：管控页“休息与专注”里点“远程息屏”，孩子设备立刻黑屏锁屏，不用走到跟前按电源键。设备已经息屏时按钮会显示“设备已息屏”。孩子按电源键还能再打开，这不是关机。监控端和被监控端都要更新到这一版才能用。小终端推送改为状态变化才发、没变化每30秒发一次保底，终端开机不用等；设置里能看到小终端发送状态，后台被系统冻结时有提示。"},
            {"v1.4.3", "小终端显示更可靠：只要开关开着，监控端就持续把最新状态发给小终端，终端随时开机都能很快收到，不用再把开关关掉重开。只需更新监控端，被监控端不用更新。"},
            {"v1.4.2", "小终端升级：终端详情页新增今日用量（今日总时长、用量前三的应用、今日拦截次数）和番茄钟状态；终端上可直接发提醒、关闭孩子当前应用（关闭前要在终端上再点一次确认，系统应用不能关），每次执行都记在日志和操作日志里。只需更新监控端，被监控端不用更新。"},
            {"v1.4.1", "设置→密码与恢复新增“查看家庭码”：输主密码后显示当初设置的家庭码并可一键复制，给小终端配网或新设备配对时不用再凭记忆填。只需更新监控端，被监控端不用更新。"},
            {"v1.4.0", "新增桌面小终端：监控端设置里打开“小终端显示”后，设备状态摘要（正在用什么、用了多久、电量、黑/白名单状态）加密发给桌面小终端大字显示，黑名单拦截时终端响铃提醒，不用一直占着手机看。摘要不含截图。只需更新监控端，被监控端不用更新。"},
            {"v1.3.0", "实时画面正式可用：静默模式无弹窗约每秒一帧，高清模式共享整个屏幕、画面流畅，切换应用也能连续看到。观看时新增“横屏满屏”按钮，横过来满屏看，满屏时点画面可隐藏控制条。黑/白名单常用应用排在最前，长按可置顶。桌面、系统界面（音量/通知）、输入法、电话等系统必需组件始终允许，不用选。界面文案为各品牌安卓通用说法。监控端更新即可用横屏满屏，被监控端不用更新。"},
            {"v1.2.5", "高清实时画面直接共享整个屏幕：新系统之前会让孩子选一个应用共享，选完就只能看那个应用，切换应用就看不到了。这一版系统确认改为整个屏幕，点允许后孩子切换任何应用、回桌面都能连续看到，不用再选应用。设备上的确认卡也简化为只有一个“知道了”按钮，点完直接进系统确认。被监控设备更新这一版即可生效，监控端不用更新也能看。"},
            {"v1.2.4", "修复高清实时画面在被监控设备上不弹录屏确认的问题：后台直接拉起确认框会被很多系统静默拦截，全屏通知在新系统上默认也没权限。这一版改为先在设备上弹出确认卡（和发提醒一样的悬浮卡），点“允许共享屏幕”后再弹系统录屏确认；全屏通知同时发送作息屏/锁屏兜底。监控端能看到设备确认到哪一步（已弹出/已点允许/未允许/失败原因），局域网诊断里也新增高清确认阶段和权限状态。被监控端权限向导新增第 6 步“全屏通知”。被监控设备必须更新这一版高清确认才会弹出，监控端更新后能看到确认阶段。"},
            {"v1.2.3", "继续修复实时画面连不上、应用变卡的问题：找到根源是本机在主线程写局域网连接被系统拒绝，自己把健康直连反复掐断（诊断里断开次数高达几百次）。这一版所有局域网发送改走专用线程；对方拒绝连接时会说明原因，诊断里能看到“对方拒绝原因”；连不上时自动放慢重试，不再反复拨号把应用拖卡。监控端和被监控端都建议更新到这一版。"},
            {"v1.2.2", "修复实时画面一直提示“直连闪断”的问题：两台设备不再同时互相拨号抢连接，已有健康直连时不再被新连接替换；连接偶尔更换时画面会话自动续上，不用重看；设备确认消息双路发送，不会因为一次连接更换丢失。局域网诊断新增实时画面目标、确认状态、已收帧数和最近断开原因，诊断能直接定位。建议监控端和被监控端都更新到这一版。"},
            {"v1.2.1", "修复实时画面明明在同一局域网、诊断也显示已直连却提示断开的问题：直连闪断时不再放弃，自动重新连接并续上画面；连接改走固定端口并绑定 Wi-Fi 网络，开着 VPN 也不容易被带偏；两台设备会互相拨号找对方。连不上时会说清具体卡在哪一步（没找到地址/拨号失败/设备没确认/确认了没画面），旧的重复设备记录会标明并自动切到正在直连的那台。建议监控端和被监控端都更新。"},
            {"v1.2.0", "实时画面新增高清模式：点“实时画面”可选静默模式（约每秒 1 帧、无弹窗）或高清模式（流畅，设备上会弹系统录屏确认，点允许才开始，共享期间通知栏有提示、也能在设备上停止）。两种都只走局域网、加密传输、不保存；静默 5 分钟、高清 10 分钟自动停，会记住上次用的模式。界面文案改为各品牌安卓通用说法（自启动/后台运行/电池优化各品牌叫法不同）。两台设备都要更新到 v1.2.0 才能用高清模式。"},
            {"v1.1.1", "修复实时画面在局域网也连不上的问题：连接假死时自动断开重连；记住设备上次的局域网地址，广播找不到时直接连、单播找；还能通过中转先打招呼、让设备反过来连（画面仍只走局域网）。设置里新增“局域网诊断”，连不上时能看到具体原因。监控页按钮重排：截图巡查（长按查看）整行显示，不再截断，实时画面和发提醒并排在下面。"},
            {"v1.1.0", "新增实时画面：在家同一 Wi-Fi 时，监控页点“实时画面”就能连续看孩子设备屏幕（只走局域网、不保存、5 分钟自动停；画面约每秒一两帧）。黑/白名单里常用应用排在最前，长按可置顶，不用每次在全部应用里翻。桌面、系统界面（音量/通知）、输入法、电话等系统必需组件始终允许，不用选，白名单模式下也能回桌面、调音量。修复：局域网直连暂时断开时实时画面会自动重连（开着 VPN 时会给出提示）；看过实时画面后截图巡查不再误报太频繁；设备标签上的状态字不再被裁掉。"},
            {"v1.0.0", "学伴守护正式版。实时查看孩子设备正在用的应用（分屏、小窗、画中画都能看到），远程关闭/拉黑，截图巡查，发提醒弹窗，白名单模式，黑名单模式，应用限时与申请延时，使用时段，远程休息，番茄钟，今日用量与每日简报。局域网优先、不用注册账号，数据加密传输。全部功能说明见“设置→使用说明”。"},
        };
        for (String[] e : entries) {
            ll.addView(sectionTitle(e[0]));
            LinearLayout c = card();
            TextView tv = text(e[1], 15, C_TEXT, false);
            tv.setLineSpacing(dp(4), 1.25f);
            c.addView(tv);
            ll.addView(c);
        }
        TextView footer = caption("学伴守护 v" + versionName());
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(24), 0, dp(8));
        ll.addView(footer);
        return scroll(ll);
    }

    // ---------- role switch / password-gated actions ----------

    private void startRoleSwitch() {
        // 操作密码 first on the control end (child grabbing the parent
        // phone must not flip roles), then main password both ways
        // (askPassword also starts maintenance, which the
        // controlled->control path ends again after switching).
        if (Config.opPinScope(this, Config.SCOPE_ROLE_DELETE)
                && Config.opPinEnabled(this) && !opPinSessionValid()) {
            requireOpPin(Config.SCOPE_ROLE_DELETE, new Runnable() {
                @Override public void run() { startRoleSwitch(); }
            });
            return;
        }
        askPassword(new Runnable() {
            @Override public void run() { confirmRoleSwitch(); }
        });
    }

    private void confirmRoleSwitch() {
        final boolean toControlled = Config.isControl(this);
        String name = Config.deviceName(this);
        boolean offline = !GuardService.anyTransportConnected();
        if (!toControlled) {
            String msg = "切换后，这台设备（" + name + "）将停止上报、不再接受远程关闭/"
                    + "黑名单/截图巡查，改为可以查看和控制其他设备。\n\n"
                    + "其他监控端会收到“" + name + "已切换为监控端”的通知，"
                    + "不会把它误判为离线。"
                    + (offline ? "\n\n当前未连接：切换先在本机生效，通知会在联网后自动补发。" : "");
            showStyled(new AlertDialog.Builder(this)
                    .setTitle("切换为监控端？")
                    .setMessage(msg)
                    .setPositiveButton("确认切换", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            doRoleSwitch(Config.ROLE_CONTROL, null);
                        }
                    })
                    .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            // Password check opened maintenance; cancelling
                            // the switch should re-lock settings pages.
                            Config.endMaintenance(MainActivity.this);
                            updateControlledStatus();
                        }
                    })
                    .create(), C_PRIMARY);
            return;
        }
        // Control -> controlled: needs a device name for other control
        // ends to identify this device; prefill existing name or model.
        String prefill = name;
        if (prefill.length() == 0 || "我的设备".equals(prefill)
                || "家长设备".equals(prefill)) {
            prefill = Build.MODEL == null ? "" : Build.MODEL;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text("切换后，这台设备将实时上报正在用的应用，并接受其他监控端的"
                + "远程关闭、黑名单和截图巡查；切换后按权限清单逐项打开权限才能完整工作。\n\n"
                + "⚠ 如果这是家里唯一的监控端，切换后将没有设备能查看/控制设备"
                + "（之后可以再切回来，切换要输密码）。"
                + (offline ? "\n\n当前未连接：切换先在本机生效，联网后会自动开始上报。" : ""),
                15, C_TEXT, false));
        box.addView(text("设备名称（其他监控端靠它区分）", 15, C_TEXT, true));
        final EditText etName = input("例如：孩子的设备 / 客厅设备", false);
        etName.setText(prefill);
        etName.setSelection(etName.getText().length());
        box.addView(etName);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("切换为被监控端？")
                .setView(dialogScroll(box))
                .setPositiveButton("确认切换", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dialog, C_PRIMARY);
        // Validate name without dismissing the dialog on empty input.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String newName = etName.getText().toString().trim();
                        if (newName.length() == 0) {
                            toast("请给这台设备起个名字，如：孩子的设备");
                            return;
                        }
                        dialog.dismiss();
                        doRoleSwitch(Config.ROLE_CONTROLLED, newName);
                    }
                });
    }

    private void doRoleSwitch(String newRole, String newName) {
        GuardService.switchRole(this, newRole, newName);
        boolean control = Config.ROLE_CONTROL.equals(newRole);
        toast(control ? "已切换为监控端" : "已切换为被监控端，请到“权限”页逐项打开权限");
        currentPage = control ? PAGE_MONITOR : PAGE_PERMS;
        showHome(); // rebuild UI for the new role, no app restart needed
    }


    // ---------- 操作密码 secondary PIN (control end, v2.4) ----------
    // Optional PIN so a child who grabs the parent phone cannot lift
    // the blacklist / switch roles / delete devices / screenshot.
    // Default off (existing flow unchanged); unlock lasts 5 minutes.

    /** LAN-direct + toggle on + not internet-only mode. */
    private boolean lanRelaxedNow() {
        return Config.lanRelaxedAuth(this)
                && !Config.TRANSPORT_INTERNET.equals(
                        Config.transportMode(this))
                && GuardService.anyLanLink();
    }

    private long authSessionMs() {
        return (lanRelaxedNow() ? 30 : 5) * 60 * 1000L;
    }

    /** Quick comm-mode switch from monitor status line (v3.3.0):
     *  segmented 自动/仅局域网/仅互联网， op-PIN gated, family
     *  sync + catch-22 confirm via confirmTransportModeChange. */
    private void showQuickCommMode() {
        requireCommChangeAuth(new Runnable() {
            @Override public void run() {
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(20), dp(8), dp(20), dp(4));
                box.addView(caption("当前："
                        + Config.transportModeLabel(MainActivity.this)
                        + " · " + GuardService.lanStatusText(
                                MainActivity.this)
                        + "。改动会同步到家里所有设备。"));
                LinearLayout seg = new LinearLayout(MainActivity.this);
                seg.setOrientation(LinearLayout.HORIZONTAL);
                final String[] values = {Config.TRANSPORT_AUTO,
                        Config.TRANSPORT_LAN,
                        Config.TRANSPORT_INTERNET};
                final String[] labels = {"自动", "仅局域网", "仅互联网"};
                String cur = Config.transportMode(MainActivity.this);
                final AlertDialog[] holder = new AlertDialog[1];
                for (int i = 0; i < values.length; i++) {
                    final String mode = values[i];
                    boolean sel = mode.equals(cur);
                    Button b = compactActionButton(labels[i],
                            sel ? C_PRIMARY : C_SURFACE,
                            sel ? Color.WHITE : C_TEXT, 1f);
                    b.setMinHeight(dp(52));
                    b.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (holder[0] != null) holder[0].dismiss();
                            confirmTransportModeChange(mode);
                        }
                    });
                    seg.addView(b);
                }
                box.addView(seg);
                box.addView(caption("自动：在家直连、出门走中转（推荐）。"
                        + "仅局域网：只在同一 Wi-Fi 通信，不上互联网。"
                        + "仅互联网：始终走中转服务器。"));
                AlertDialog dialog = new AlertDialog.Builder(
                        MainActivity.this)
                        .setTitle("通信方式")
                        .setView(dialogScroll(box))
                        .setNegativeButton("取消", null)
                        .create();
                holder[0] = dialog;
                showStyled(dialog, C_PRIMARY);
            }
        });
    }

    private boolean opPinSessionValid() {
        return System.currentTimeMillis() < opPinUnlockedUntil;
    }

    private boolean mainPwSessionValid() {
        return System.currentTimeMillis() < mainPwUnlockedUntil;
    }

    /**
     * Is this action category currently unlocked? Category off in
     * 保护范围 = no verification at all (e.g. screenshot/message by
     * default). Category on = 操作密码 session when a PIN is set,
     * else main-password fallback session (no unprotected path).
     */
    private boolean categoryUnlocked(String category) {
        if (!Config.opPinScope(this, category)) return true;
        return Config.opPinEnabled(this)
                ? opPinSessionValid() : mainPwSessionValid();
    }

    /** Lock sensitive actions again (leaving 黑名单 / background). */
    private void clearOpPinSession() {
        opPinUnlockedUntil = 0;
        mainPwUnlockedUntil = 0;
        paintNav();
        if (blLockStatus != null && PAGE_BLACKLIST.equals(currentPage)) {
            paintBlacklistHeader();
        }
    }

    /**
     * Gate an action by category （保护范围）: off = run now; on =
     * 操作密码 when enabled, main password otherwise.
     */
    private void requireOpPin(String category, final Runnable onOk) {
        requireSensitive(category, onOk, null, false);
    }

    /**
     * Gate only when an 操作密码 actually exists (password reset:
     * the family-code check inside is the fallback credential, so
     * a forgotten main password must not lock the parent out).
     */
    private void requireOpPinOnly(String category, final Runnable onOk) {
        if (!Config.opPinScope(this, category)
                || !Config.opPinEnabled(this) || opPinSessionValid()) {
            onOk.run();
            return;
        }
        requireOpPinInternal(onOk, null, false,
                "这项操作需要操作密码（解锁后 5 分钟内不用重复输；"
                        + "离开黑名单页或切到后台后会重新锁定）。");
    }

    private void requireSensitive(String category, final Runnable onOk,
                                  final Runnable onCancel,
                                  boolean forceFresh) {
        // Blacklist: viewing is free; every modification verifies
        // fresh, even in LAN-relaxed mode (low frequency, high stakes).
        if (Config.SCOPE_BLACKLIST.equals(category)) {
            forceFresh = true;
        }
        if (!Config.opPinScope(this, category)) {
            onOk.run();
            return;
        }
        if (Config.opPinEnabled(this)) {
            requireOpPinInternal(onOk, onCancel, forceFresh,
                    forceFresh
                            ? "修改黑名单需要操作密码。查看不用输，"
                                    + "每次改动都要输。"
                            : "这项操作需要操作密码（解锁后 "
                                    + (lanRelaxedNow() ? "30" : "5")
                                    + " 分钟内"
                                    + "不用重复输；离开黑名单页或切到"
                                    + "后台后会重新锁定）。");
        } else if (!forceFresh && mainPwSessionValid()) {
            onOk.run();
        } else {
            // No 操作密码 set: sensitive categories fall back to
            // the main password instead of being unprotected.
            askPasswordInternal(onOk, onCancel,
                    forceFresh
                            ? "未设置操作密码，修改黑名单需输主密码。"
                                    + "查看不用输；建议在设置里开启"
                                    + "操作密码，更方便。"
                            : "未设置操作密码，这项操作需输主密码"
                                    + "（解锁后 5 分钟内不用重复输）。",
                    true);
        }
    }

    private void requireOpPinInternal(final Runnable onOk,
                                      final Runnable onCancel,
                                      boolean forceFresh,
                                      String message) {
        if (!Config.opPinEnabled(this)
                || (!forceFresh && opPinSessionValid())) {
            onOk.run();
            return;
        }
        if (Rules.pwLocked(this)) {
            toast("密码输错次数过多，已锁定，请 "
                    + Math.max(1, Rules.pwLockRemainMs(this) / 60000 + 1)
                    + " 分钟后再试");
            if (onCancel != null) onCancel.run();
            return;
        }
        if (opPinDialogShowing) return;
        opPinDialogShowing = true;
        final boolean[] passed = {false};
        final EditText et = input("请输入操作密码", true);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setMinHeight(dp(56));
        et.setTextSize(18);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(et);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("操作密码")
                .setMessage(message)
                .setView(dialogScroll(wrap))
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (Config.checkOpPin(MainActivity.this,
                                et.getText().toString())) {
                            Rules.clearPwFailures(MainActivity.this);
                            passed[0] = true;
                            opPinUnlockedUntil = System.currentTimeMillis()
                                    + authSessionMs();
                            onOk.run();
                        } else {
                            int n = GuardService.reportPwFailure(
                                    MainActivity.this);
                            toast(n >= 5
                                    ? "操作密码错误，已锁定 5 分钟并通知家长设备"
                                    : "操作密码错误（连续错 5 次将锁定）");
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                opPinDialogShowing = false;
                paintNav();
                // Cancel / wrong PIN / back: caller returns to the
                // previous page; protected content was never shown.
                if (!passed[0] && onCancel != null) onCancel.run();
            }
        });
        showStyled(dialog, C_PRIMARY);
    }

    /** One-line 保护范围 summary for settings rows. */
    private String opPinScopeSummary() {
        return "黑名单管理" + scopeMark(Config.SCOPE_BLACKLIST)
                + " · 远程关闭/拉黑" + scopeMark(Config.SCOPE_REMOTE_CLOSE)
                + " · 截图巡查" + scopeMark(Config.SCOPE_SCREENSHOT)
                + " · 发提醒" + scopeMark(Config.SCOPE_MESSAGE)
                + " · 管控规则" + scopeMark(Config.SCOPE_RULES)
                + " · 切换角色/删除设备"
                + scopeMark(Config.SCOPE_ROLE_DELETE)
                + "；改密码/通信方式/家长自称始终验证";
    }

    private String scopeMark(String category) {
        return Config.opPinScope(this, category) ? " ✓需验证" : " 不验证";
    }

    /**
     * 操作密码保护范围 settings: per-category toggles, synced
     * family-wide. Changing toggles itself requires 操作密码
     * (or main password when no PIN is set).
     */
    private void showOpPinScopeDialog() {
        requireOpPin(Config.SCOPE_ALWAYS, new Runnable() {
            @Override public void run() { showOpPinScopeDialogInner(); }
        });
    }

    private void showOpPinScopeDialogInner() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        box.addView(text("哪些操作需要先输操作密码（未设置操作密码时"
                + "改输主密码）。改动会同步到家里所有设备。",
                14, C_TEXT2, false));
        String[][] rows = {
                {Config.SCOPE_BLACKLIST, "🚫 黑名单管理",
                        "查看黑名单/白名单不用输；改名单、拦截总开关时才输"},
                {Config.SCOPE_REMOTE_CLOSE, "⛔ 远程关闭/拉黑",
                        "在监控页远程关闭或拉黑设备上的应用"},
                {Config.SCOPE_SCREENSHOT, "📸 截图巡查",
                        "默认不验证，方便随时巡查；开启后截图前要输密码"},
                {Config.SCOPE_MESSAGE, "💬 发提醒",
                        "默认不验证，方便随时提醒；开启后发提醒前要输密码"},
                {Config.SCOPE_RULES, "📚 管控规则",
                        "白名单模式开关、改白名单、应用限时、使用时段、远程休息、番茄钟（查看白名单不用输）"},
                {Config.SCOPE_ROLE_DELETE, "🔄 切换角色/删除设备",
                        "切换监控端/被监控端、删除设备列表条目"},
        };
        for (final String[] row : rows) {
            final String category = row[0];
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(6), 0, dp(6));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            texts.addView(text(row[1], 16, C_TEXT, true));
            texts.addView(text(row[2], 13, C_TEXT2, false));
            line.addView(texts);
            Switch sw = new Switch(this);
            tintToggle(sw);
            sw.setChecked(Config.opPinScope(this, category));
            sw.setMinHeight(dp(52));
            sw.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(
                                CompoundButton b, boolean on) {
                            boolean sync = Config.setOpPinScope(
                                    MainActivity.this, category, on);
                            if (sync) {
                                GuardService.broadcastOpPinSync(
                                        MainActivity.this);
                            }
                            toast(sync
                                    ? "保护范围已更新，正在同步到家里所有设备"
                                    : "保护范围已保存（操作密码同步后"
                                            + "会一并同步到家里所有设备）");
                        }
                    });
            line.addView(sw);
            box.addView(line);
            box.addView(divider());
        }
        LinearLayout always = new LinearLayout(this);
        always.setOrientation(LinearLayout.HORIZONTAL);
        always.setGravity(Gravity.CENTER_VERTICAL);
        always.setPadding(0, dp(6), 0, dp(6));
        LinearLayout alwaysTexts = new LinearLayout(this);
        alwaysTexts.setOrientation(LinearLayout.VERTICAL);
        alwaysTexts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        alwaysTexts.addView(text("改密码/通信方式/家长自称（始终验证）",
                16, C_TEXT, true));
        alwaysTexts.addView(text("重置家庭密码、修改/关闭操作密码、"
                + "改通信方式/中转服务器、安全自检一键修复："
                + "这些不能关，防止孩子解除保护。", 13, C_TEXT2, false));
        always.addView(alwaysTexts);
        Switch swAlways = new Switch(this);
        tintToggle(swAlways);
        swAlways.setChecked(true);
        swAlways.setEnabled(false);
        swAlways.setMinHeight(dp(52));
        always.addView(swAlways);
        box.addView(always);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("操作密码保护范围")
                .setView(dialogScroll(scroll))
                .setPositiveButton("完成", null)
                .create();
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                showHome();
                selectPage(PAGE_SETTINGS);
            }
        });
        showStyled(dialog, C_PRIMARY);
    }

    /** Set/change/disable 操作密码： 操作密码 (when set) + main. */
    private void manageOpPin() {
        if (Config.opPinEnabled(this) && !opPinSessionValid()) {
            requireOpPinOnly(Config.SCOPE_ALWAYS, new Runnable() {
                @Override public void run() { manageOpPin(); }
            });
            return;
        }
        askPassword(new Runnable() {
            @Override public void run() {
                boolean enabled = Config.opPinEnabled(MainActivity.this);
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(20), dp(8), dp(20), 0);
                box.addView(text("开启后按“保护范围”验证：默认黑名单管理"
                        + "（查看免密、改动时输）、远程关闭/拉黑、切换角色/删除设备"
                        + "需输操作密码，截图巡查、发提醒默认不输（方便巡查，"
                        + "可在保护范围里打开）；改密码/通信方式/家长自称始终验证。"
                        + "解锁后 5 分钟内不用重复输，但离开黑名单页或切到后台"
                        + "会立即重新锁定。防止孩子拿到家长设备后私自解除黑名单。"
                        + "建议开启。\n"
                        + "设置/修改/关闭后会自动同步到家里所有设备"
                        + "（含被监控设备），所有监控端共用同一个操作密码；"
                        + "离线设备回来后自动补同步。",
                        14, C_TEXT2, false));
                final EditText et1 = input("设置操作密码（4-8 位数字）", true);
                et1.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                        | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                final EditText et2 = input("再输一次确认", true);
                et2.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                        | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                box.addView(et1);
                box.addView(et2);
                AlertDialog.Builder b = new AlertDialog.Builder(MainActivity.this)
                        .setTitle(enabled ? "修改操作密码" : "开启操作密码")
                        .setView(dialogScroll(box))
                        .setPositiveButton(enabled ? "保存修改" : "开启", null)
                        .setNegativeButton("取消", null);
                if (enabled) {
                    b.setNeutralButton("关闭操作密码",
                            new DialogInterface.OnClickListener() {
                                @Override public void onClick(
                                        DialogInterface d, int w) {
                                    Config.clearOpPin(MainActivity.this);
                                    opPinUnlockedUntil = 0;
                                    GuardService.broadcastOpPinSync(
                                            MainActivity.this);
                                    toast("操作密码已关闭，正在同步到家里所有设备");
                                    showHome();
                                }
                            });
                }
                final AlertDialog dialog = b.create();
                showStyled(dialog, C_PRIMARY);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                String pin = et1.getText().toString().trim();
                                if (pin.length() < 4 || pin.length() > 8) {
                                    toast("操作密码请设 4-8 位数字");
                                    return;
                                }
                                if (!pin.equals(et2.getText().toString().trim())) {
                                    toast("两次输入不一致");
                                    return;
                                }
                                Config.setOpPin(MainActivity.this, pin);
                                opPinUnlockedUntil = System.currentTimeMillis()
                                        + 5 * 60 * 1000;
                                GuardService.broadcastOpPinSync(
                                        MainActivity.this);
                                dialog.dismiss();
                                toast("操作密码已开启（全家同步），敏感操作需要先输它");
                                showHome();
                            }
                        });
            }
        });
    }

    /**
     * 推荐强密码 panel (v2.5.1, setup + password reset): three
     * locally generated options (SecureRandom, see Config) —
     * 16-char mixed / easy-to-type passphrase / 12-char mixed.
     * Tap 使用 fills both password fields; 复制 copies with a
     * save-it warning; 换一批 regenerates.
     */
    private LinearLayout strongPasswordPanel(final EditText pw1,
                                             final EditText pw2) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        options.setVisibility(View.GONE);
        final Button toggle = button("推荐强密码（本机随机生成）",
                C_SURFACE, C_PRIMARY);
        toggle.setMinHeight(dp(52));
        panel.addView(toggle);
        panel.addView(options);
        final Runnable[] regenerate = new Runnable[1];
        regenerate[0] = new Runnable() {
            @Override public void run() {
                options.removeAllViews();
                String[] labels = {
                        "① 16 位混合 · 最强",
                        "② 好记好输 · 音节组+数字，适合在设备上输入",
                        "③ 12 位混合"};
                String[] passwords = Config.generateStrongPasswords();
                for (int i = 0; i < passwords.length; i++) {
                    final String pw = passwords[i];
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setBackground(rounded(C_INPUT_BG, 14, C_BORDER, 1));
                    row.setPadding(dp(14), dp(10), dp(14), dp(10));
                    LinearLayout.LayoutParams rlp =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.setMargins(0, dp(4), 0, dp(4));
                    row.setLayoutParams(rlp);
                    int score = Config.strengthScore(pw);
                    row.addView(text(labels[i] + " · 强度 "
                            + Config.strengthLabel(score),
                            13, C_PRIMARY, true));
                    TextView tvPw = text(pw, 17, C_TEXT, true);
                    tvPw.setTypeface(Typeface.MONOSPACE);
                    tvPw.setTextIsSelectable(true);
                    tvPw.setPadding(0, dp(4), 0, dp(6));
                    row.addView(tvPw);
                    LinearLayout btns = new LinearLayout(MainActivity.this);
                    btns.setOrientation(LinearLayout.HORIZONTAL);
                    Button use = compactActionButton("使用这个",
                            C_PRIMARY, Color.WHITE, 1f);
                    use.setMinHeight(dp(48));
                    use.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            pw1.setText(pw);
                            pw2.setText(pw);
                            toast("已填入。⚠ 请先保存到密码管理器或记下来："
                                    + "同步后所有设备都要用新密码");
                        }
                    });
                    btns.addView(use);
                    Button copy = compactActionButton("复制",
                            C_SURFACE, C_PRIMARY, 0.6f);
                    copy.setMinHeight(dp(48));
                    copy.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            ClipboardManager cm = (ClipboardManager)
                                    getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText(
                                        "学伴守护新密码", pw));
                            }
                            toast("已复制。⚠ 请保存到密码管理器/记下来，"
                                    + "同步后所有设备都要用新密码；"
                                    + "粘贴保存后建议清空剪贴板");
                        }
                    });
                    btns.addView(copy);
                    row.addView(btns);
                    options.addView(row);
                }
                Button again = button("↻ 换一批", C_SURFACE, C_PRIMARY);
                again.setMinHeight(dp(48));
                again.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        regenerate[0].run();
                    }
                });
                options.addView(again);
                options.addView(caption("⚠ 推荐密码在本机随机生成，不会上传。"
                        + "选好后请保存到密码管理器或记下来：同步完成后"
                        + "所有设备解锁都要用新密码，忘了只能再次重置。"));
            }
        };
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (options.getVisibility() == View.GONE) {
                    options.setVisibility(View.VISIBLE);
                    if (options.getChildCount() == 0) regenerate[0].run();
                    toggle.setText("🎲 推荐强密码（点此收起）");
                } else {
                    options.setVisibility(View.GONE);
                    toggle.setText("🎲 推荐强密码（本机随机生成）");
                }
            }
        });
        return panel;
    }

    /** Per-device password-reset sync status + retry push. */
    private void showPwResetStatusDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        String pendingJson = Config.pendingPwReset(this);
        boolean hasPending = pendingJson != null;
        if (GuardService.pwResetStatus.length() > 0) {
            box.addView(text(GuardService.pwResetStatus, 14, C_TEXT, true));
        }
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            java.util.Set<String> done = new HashSet<String>();
            java.util.List<String> targets = new ArrayList<String>();
            boolean switchedOwn = !hasPending;
            if (hasPending) {
                JSONObject pending = new JSONObject(pendingJson);
                switchedOwn = pending.optBoolean("switchedOwn", false);
                JSONArray t = pending.optJSONArray("targets");
                if (t != null) {
                    for (int i = 0; i < t.length(); i++) {
                        targets.add(t.optString(i));
                    }
                }
                JSONArray d = pending.optJSONArray("done");
                if (d != null) {
                    for (int i = 0; i < d.length(); i++) {
                        done.add(d.optString(i));
                    }
                }
            } else {
                java.util.Iterator<String> keys = devices.keys();
                while (keys.hasNext()) {
                    String id = keys.next();
                    JSONObject e = devices.optJSONObject(id);
                    if (e != null && !e.optBoolean("role_switched", false)) {
                        targets.add(id);
                    }
                }
            }
            box.addView(text("本机：" + (switchedOwn
                    ? "✅ 已同步（已切换为新密码）"
                    : "⏳ 待同步（等第一台设备确认后自动切换）"),
                    15, C_TEXT, false));
            long now = System.currentTimeMillis();
            for (String id : targets) {
                JSONObject e = devices.optJSONObject(id);
                String name = e == null ? id
                        : e.optString("name", "设备");
                String status;
                if (done.contains(id)) {
                    status = "✅ 已同步";
                } else if (!hasPending) {
                    JSONObject st = e == null ? null
                            : e.optJSONObject("state");
                    int epoch = st == null ? -1
                            : st.optInt("pwEpoch", -1);
                    status = epoch >= Config.pwEpoch(this)
                            ? "✅ 已同步"
                            : "⏳ 待同步（尚未上报新密码状态）";
                } else if (e != null
                        && now - e.optLong("last_seen", 0) < 90000) {
                    status = "⏳ 待同步（在线，等待确认）";
                } else {
                    status = "⏳ 待同步（离线，上线后自动补推；"
                            + "同步前它无法与已切换新密码的设备正常通信）";
                }
                box.addView(text("「" + name + "」：" + status,
                        15, C_TEXT, false));
            }
            if (targets.isEmpty()) {
                box.addView(text("没有已知的被监控设备。",
                        15, C_TEXT2, false));
            }
        } catch (Exception ignored) {}
        box.addView(caption("离线设备回来后会自动收到新密码并同步，"
                + "不用在设备上手动输入；在此之前它会显示离线/收不到命令，"
                + "同步完成后自动恢复。"));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("家庭密码同步状态")
                .setView(dialogScroll(scroll))
                .setNegativeButton("关闭", null);
        if (hasPending) {
            b.setPositiveButton("重新下发",
                    new DialogInterface.OnClickListener() {
                        @Override public void onClick(
                                DialogInterface d, int w) {
                            requireOpPinOnly(Config.SCOPE_ALWAYS,
                                    new Runnable() {
                                @Override public void run() {
                                    GuardService.retryPasswordReset(
                                            MainActivity.this);
                                    toast(GuardService.pwResetStatus);
                                    showHome();
                                    selectPage(PAGE_SETTINGS);
                                }
                            });
                        }
                    });
        }
        showStyled(b.create(), C_PRIMARY);
    }

    /**
     * 忘记密码重置 (control end): push a new family password to all
     * known tablets + this phone. No old password needed (this phone is
     * already paired); 操作密码 gates it when set. Family code is
     * verified against the pairing before anything changes.
     */
    private void showPasswordReset() {
        if (Config.opPinEnabled(this) && !opPinSessionValid()) {
            requireOpPinOnly(Config.SCOPE_ALWAYS, new Runnable() {
                @Override public void run() { showPasswordReset(); }
            });
            return;
        }
        final java.util.List<String> targets =
                new java.util.ArrayList<String>();
        StringBuilder names = new StringBuilder();
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            java.util.Iterator<String> it = devices.keys();
            while (it.hasNext()) {
                String id = it.next();
                JSONObject e = devices.optJSONObject(id);
                if (e == null || e.optBoolean("role_switched", false)) continue;
                targets.add(id);
                if (names.length() > 0) names.append("、");
                names.append("「").append(e.optString("name", "设备"))
                        .append("」");
            }
        } catch (Exception ignored) {}
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text(targets.isEmpty()
                ? "没有已知的被监控设备，将只修改本机密码。"
                : "将把新密码同步到本机和所有设备（" + names + "），"
                        + "不用输旧密码。设备确认后本机自动切换；"
                        + "离线的设备上线后自动补推。之后所有设备解锁都用新密码。",
                14, C_TEXT2, false));
        box.addView(caption("安全说明：新密码在本机生成/输入，用旧密钥加密后"
                + "下发，中转服务器只能看到密文。如果旧密码很弱或可能已泄露，"
                + "建议先把通信方式改成“仅局域网”、在家里同一 Wi-Fi 下再重置。"
                + "离线设备在同步前无法与已切换新密码的设备正常通信"
                + "（会显示离线/收不到命令），上线自动补推同步后恢复。"));
        final EditText etFamily = input("家庭码（配对时填的那个）", false);
        String stored = Config.familyCode(this);
        if (stored.length() > 0) etFamily.setText(stored);
        final EditText etPw1 = input("新密码（至少 8 位，字母+数字混合）", true);
        final EditText etPw2 = input("再输一次新密码", true);
        box.addView(etFamily);
        box.addView(etPw1);
        final TextView tvResetStrength = text("", 13, C_TEXT2, false);
        box.addView(tvResetStrength);
        etPw1.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                paintStrength(tvResetStrength,
                        etPw1.getText().toString(), "新密码");
            }
        });
        box.addView(etPw2);
        box.addView(strongPasswordPanel(etPw1, etPw2));
        ScrollView resetScroll = new ScrollView(this);
        resetScroll.addView(box);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("重置家庭密码")
                .setView(dialogScroll(resetScroll))
                .setPositiveButton("下发新密码", null)
                .setNegativeButton("取消", null)
                .create();
        showStyled(dialog, C_PRIMARY);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String pw = etPw1.getText().toString();
                        if (!pw.equals(etPw2.getText().toString())) {
                            toast("两次新密码不一致");
                            return;
                        }
                        String err = GuardService.startPasswordReset(
                                MainActivity.this,
                                etFamily.getText().toString().trim(),
                                pw, targets);
                        if (err != null) { toast(err); return; }
                        dialog.dismiss();
                        toast(GuardService.pwResetStatus);
                        showHome();
                        selectPage(PAGE_SETTINGS);
                        if (Config.pendingPwReset(MainActivity.this)
                                != null) {
                            showPwResetStatusDialog();
                        }
                    }
                });
    }

    /** 操作密码 (when set) first, then main password. */
    private void requireOpPinThenMain(final Runnable onOk) {
        if (Config.opPinEnabled(this) && !opPinSessionValid()) {
            requireOpPinOnly(Config.SCOPE_ALWAYS, new Runnable() {
                @Override public void run() { askPassword(onOk); }
            });
        } else {
            askPassword(onOk);
        }
    }

    private void askPassword(final Runnable onOk) {
        askPasswordInternal(onOk, null, null, false);
    }

    /** Routine settings auth: in LAN-relaxed mode 操作密码 (or a
     *  live 30-min main session) suffices, so the main password
     *  can be very long. Strict ops keep askPassword(). */
    private void askPasswordRoutine(final Runnable onOk) {
        if (lanRelaxedNow() && Config.opPinEnabled(this)) {
            requireOpPinOnly(Config.SCOPE_ALWAYS, onOk);
        } else if (lanRelaxedNow() && mainPwSessionValid()) {
            onOk.run();
        } else {
            askPasswordInternal(onOk, null,
                    lanRelaxedNow()
                            ? "局域网直连中：输一次主密码后 30 分钟内"
                                    + "日常设置不用重复输；开启操作密码"
                                    + "后日常设置只需操作密码。"
                            : null,
                    true);
        }
    }

    private void askPasswordInternal(final Runnable onOk,
                                     final Runnable onCancel,
                                     String message,
                                     final boolean setMainSession) {
        final EditText et = input("请输入主密码", true);
        et.setMinHeight(dp(56));
        et.setTextSize(18);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(et);
        final boolean[] passed = {false};
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("密码验证")
                .setView(dialogScroll(wrap))
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (Config.checkPassword(MainActivity.this, et.getText().toString())) {
                            Rules.clearPwFailures(MainActivity.this);
                            passed[0] = true;
                            Config.startMaintenance(MainActivity.this, 5);
                            if (setMainSession || lanRelaxedNow()) {
                                mainPwUnlockedUntil =
                                        System.currentTimeMillis()
                                                + authSessionMs();
                            }
                            onOk.run();
                        } else {
                            int n = GuardService.reportPwFailure(
                                    MainActivity.this);
                            toast(n >= 5
                                    ? "密码错误，已锁定 5 分钟并通知家长设备"
                                    : "密码错误（连续错 5 次将锁定）");
                        }
                    }
                })
                .setNegativeButton("取消", null);
        if (message != null) b.setMessage(message);
        AlertDialog dialog = b.create();
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (!passed[0] && onCancel != null) onCancel.run();
            }
        });
        showStyled(dialog, C_PRIMARY);
    }

    /**
     * Run action only inside the password-unlocked maintenance window.
     * ALWAYS ask for the password first (askPassword starts the 5-minute
     * maintenance window before running the action), even when the
     * accessibility service is not enabled yet: the settings page we are
     * about to open is exactly the page the anti-tamper guard bounces, so
     * maintenance must already be active before the settings intent fires.
     * Skipping this when accessibility was off caused an infinite-minimize
     * loop the moment the user switched the service on (v1.3 bug).
     */
    private void ensureMaintenanceThen(final Runnable action) {
        if (Config.maintenanceActive(this)) {
            action.run();
        } else {
            toast("先输密码进入维护模式，再打开设置页");
            askPassword(action);
        }
    }

    private boolean isDeviceAdminActive() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager)
                    getSystemService(DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(
                    GuardDeviceAdminReceiver.component(this));
        } catch (Exception e) {
            return false;
        }
    }

    private void toggleDeviceAdmin() {
        if (isDeviceAdminActive()) {
            // Deactivation only inside password-unlocked maintenance mode.
            ensureMaintenanceThen(new Runnable() {
                @Override public void run() {
                    showStyled(new AlertDialog.Builder(MainActivity.this)
                            .setTitle("停用设备管理员防卸载？")
                            .setMessage("停用后，学伴守护就可以被直接卸载"
                                    + "（长按图标即可删除），监控将随之失效。")
                            .setPositiveButton("停用", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    try {
                                        DevicePolicyManager dpm = (DevicePolicyManager)
                                                getSystemService(DEVICE_POLICY_SERVICE);
                                        if (dpm != null) {
                                            dpm.removeActiveAdmin(
                                                    GuardDeviceAdminReceiver.component(
                                                            MainActivity.this));
                                        }
                                        toast("设备管理员防卸载已停用，现在可以卸载学伴守护");
                                    } catch (Exception e) {
                                        toast("停用失败：" + e.getMessage());
                                    }
                                    updateControlledStatus();
                                }
                            })
                            .setNegativeButton("取消", null)
                            .create(), C_RED);
                }
            });
        } else {
            ensureMaintenanceThen(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
                        i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                                GuardDeviceAdminReceiver.component(MainActivity.this));
                        i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                "开启后学伴守护不能被直接卸载，防止孩子随手关掉守护。");
                        startActivity(i);
                    } catch (Exception e) {
                        toast("无法打开设备管理员设置：" + e.getMessage());
                    }
                }
            });
        }
    }

    // ---------- permission helpers ----------

    private void openSettings(Intent intent) {
        try {
            startActivity(intent);
        } catch (Exception e) {
            toast("无法打开该设置页，请从系统设置里找");
        }
    }

    private boolean hasUsageAccess() {
        try {
            AppOpsManager aom = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = aom.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), getPackageName());
            } else {
                mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isAccessibilityEnabled() {
        try {
            String enabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            String needle = getPackageName() + "/" + GuardAccessibilityService.class.getName();
            String shortNeedle = getPackageName() + "/.GuardAccessibilityService";
            return enabled.contains(needle) || enabled.contains(shortNeedle);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean fullScreenIntentAllowed() {
        if (Build.VERSION.SDK_INT < 34) return true;
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            return nm != null && nm.canUseFullScreenIntent();
        } catch (Exception e) {
            return false;
        }
    }

    private boolean notificationsEnabled() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 42);
        } else {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            openSettings(i);
        }
    }

    private boolean ignoringBattery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }
}
