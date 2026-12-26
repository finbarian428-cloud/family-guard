package com.familyguard.app;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Transparent trampoline for the 高清实时画面 screen-capture
 * consent (v1.2.0). Android requires a foreground activity to ask
 * for MediaProjection permission; the system dialog itself tells
 * the child the screen will be shared, and denying it simply
 * reports back to the parent instead of starting anything.
 *
 * The consent intent/token is single-use on Android 14+, so this
 * activity is launched fresh for every HD session and finishes
 * immediately after handing the result to HdCaptureService.
 */
public class HdConsentActivity extends Activity {
    static final String EXTRA_SESSION = "hd_session";
    static final String EXTRA_REQUESTER = "hd_requester";
    private static final int REQ_CAPTURE = 7201;

    /** Last session whose consent UI actually came up (background
     *  activity launch can be silently blocked; GuardService
     *  falls back to a full-screen-intent notification). */
    static volatile String startedSessionId = "";
    static volatile long startedAt;

    private String sessionId = "";
    private String requesterId = "";
    private boolean answered;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = new Runnable() {
        @Override public void run() {
            if (!answered) {
                answered = true;
                GuardService.onHdConsentResult(sessionId, requesterId,
                        false, true);
                finish();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        if (intent != null) {
            sessionId = intent.getStringExtra(EXTRA_SESSION);
            requesterId = intent.getStringExtra(EXTRA_REQUESTER);
            if (sessionId == null) sessionId = "";
            if (requesterId == null) requesterId = "";
        }
        if (!GuardService.isHdSessionCurrent(sessionId)) {
            // Stale notification tap / dead session: never pop
            // a system dialog for a session that already ended.
            finish();
            return;
        }
        // Nobody taps 允许 for a minute: give up so the parent is
        // not left staring at a spinner (and no stale dialog pops
        // up later out of nowhere).
        startedSessionId = sessionId;
        startedAt = System.currentTimeMillis();
        GuardService.onHdConsentShown(sessionId, requesterId);
        handler.postDelayed(timeout, LiveStream.HD_CONSENT_TIMEOUT_MS);
        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                    getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mpm == null) throw new IllegalStateException("no mpm");
            startActivityForResult(createCaptureIntent(mpm),
                    REQ_CAPTURE);
        } catch (Exception e) {
            if (!answered) {
                answered = true;
                handler.removeCallbacks(timeout);
                GuardService.onHdConsentLaunchFailed(sessionId,
                        requesterId,
                        e.getClass().getSimpleName());
                GuardService.onHdConsentResult(sessionId, requesterId,
                        false, false);
            }
            finish();
        }
    }

    /**
     * Android 14+ plain createScreenCaptureIntent() shows the
     * partial screen-sharing picker (choose a single app), which
     * is wrong here: the parent needs the whole screen, whatever
     * app the child switches to. Asking for the default-display
     * config makes the system consent cover the entire screen
     * only, with no per-app choice. Older systems have no
     * partial sharing, so the plain intent already means the
     * whole screen there. If a ROM rejects the config variant,
     * fall back to the plain intent rather than failing HD.
     */
    private static Intent createCaptureIntent(
            MediaProjectionManager mpm) {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                return mpm.createScreenCaptureIntent(
                        MediaProjectionConfig
                                .createConfigForDefaultDisplay());
            } catch (Throwable ignored) {
                // Trimmed ROMs can throw LinkageError here, not
                // just Exception. Fall through to plain intent.
            }
        }
        return mpm.createScreenCaptureIntent();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAPTURE || answered) {
            finish();
            return;
        }
        answered = true;
        handler.removeCallbacks(timeout);
        if (resultCode == RESULT_OK && data != null) {
            // Hand the single-use token straight to the capture
            // service while we are still foreground (Android 14
            // foreground-service start order rules).
            HdCaptureService.start(this, resultCode, data,
                    sessionId, requesterId);
            GuardService.onHdConsentResult(sessionId, requesterId,
                    true, false);
        } else {
            GuardService.onHdConsentResult(sessionId, requesterId,
                    false, false);
        }
        finish();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String sid = intent == null ? null
                : intent.getStringExtra(EXTRA_SESSION);
        if (sid != null && !sid.equals(sessionId)
                && GuardService.isHdSessionCurrent(sid)) {
            // New session reusing this activity: restart fresh
            // so the result reports the right session.
            Intent fresh = new Intent(this, HdConsentActivity.class);
            fresh.putExtra(EXTRA_SESSION, sid);
            fresh.putExtra(EXTRA_REQUESTER,
                    intent.getStringExtra(EXTRA_REQUESTER));
            answered = true;
            handler.removeCallbacks(timeout);
            startActivity(fresh);
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(timeout);
        super.onDestroy();
    }
}
