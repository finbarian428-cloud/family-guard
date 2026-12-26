package com.familyguard.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Full-screen fallback for the remote warning message （发提醒， v2.5)
 * when the accessibility overlay is unavailable (accessibility off).
 * Launched via a heads-up notification's full-screen intent; shows
 * the same card as the overlay and reports confirmed/timeout back
 * through GuardService. Auto-dismisses after 60s untouched.
 */
public class MessageActivity extends Activity {
    static final String EXTRA_TEXT = "message_text";
    static final String EXTRA_REQUEST_ID = "message_request_id";
    static final String EXTRA_SENDER_TITLE = "message_sender_title";

    private String requestId = "";
    private boolean reported;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = new Runnable() {
        @Override public void run() { finishWith("timeout"); }
    };

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // API 27+ methods; minSdk is 26, guard against NoSuchMethodError.
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        Intent intent = getIntent();
        String text = intent == null ? "" : intent.getStringExtra(EXTRA_TEXT);
        requestId = intent == null ? ""
                : intent.getStringExtra(EXTRA_REQUEST_ID);
        if (requestId == null) requestId = "";
        if (text == null || text.length() == 0) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xE6000000);
        root.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(24));
        card.setBackground(bg);
        card.setElevation(dp(8));
        card.setPadding(dp(28), dp(28), dp(28), dp(24));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_app_icon);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setContentDescription("学伴守护图标");
        boolean landscape = getResources().getDisplayMetrics().widthPixels
                > getResources().getDisplayMetrics().heightPixels;
        int iconSize = landscape ? dp(40) : dp(64);
        card.addView(icon, new LinearLayout.LayoutParams(
                iconSize, iconSize));

        TextView title = new TextView(this);
        // 来自{自称}的提醒， 自称 word bold orange (v2.5.2).
        String senderTitle = intent == null ? ""
                : intent.getStringExtra(EXTRA_SENDER_TITLE);
        title.setText(Config.reminderTitle(senderTitle));
        title.setTextSize(19);
        title.setTextColor(Color.rgb(100, 116, 139));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        card.addView(title);

        TextView body = new TextView(this);
        body.setText(text);
        body.setTextSize(landscape ? 22 : 28);
        body.setTypeface(Typeface.DEFAULT_BOLD);
        body.setTextColor(Color.rgb(15, 23, 42));
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(dp(4), 1.2f);
        ScrollView bodyScroll = new ScrollView(this);
        bodyScroll.addView(body);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int bodyMax = Math.max(dp(80),
                (int) (screenH * 0.85f) - dp(260));
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                text.length() > 60 ? Math.min(dp(300), bodyMax)
                        : ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.setMargins(0, dp(4), 0, dp(20));
        card.addView(bodyScroll, bodyLp);

        Button ok = new Button(this);
        ok.setText("知道了");
        ok.setTextSize(18);
        ok.setTextColor(Color.WHITE);
        ok.setAllCaps(false);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable okBg = new GradientDrawable();
        okBg.setColor(Color.rgb(37, 99, 235));
        okBg.setCornerRadius(dp(14));
        ok.setBackground(okBg);
        ok.setMinHeight(dp(56));
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishWith("confirmed"); }
        });
        card.addView(ok, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(screenW - dp(48), dp(560));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        root.addView(card, cardLp);
        setContentView(root);

        handler.postDelayed(timeout, 60000L);
    }

    private void finishWith(String reason) {
        if (!reported) {
            reported = true;
            handler.removeCallbacks(timeout);
            GuardService.onFallbackMessageDone(requestId, reason);
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        // Back counts as seen-but-not-confirmed; don't let it vanish
        // without the control end hearing about it.
        finishWith("timeout");
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(timeout);
        if (!reported && requestId.length() > 0) {
            reported = true;
            GuardService.onFallbackMessageDone(requestId, "dismissed");
        }
        super.onDestroy();
    }
}
