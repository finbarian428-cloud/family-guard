package com.familyguard.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import java.nio.ByteBuffer;

/**
 * Controlled end 高清实时画面 capture (v1.2.0): MediaProjection ->
 * hardware H.264 encoder -> GuardService LAN channel.
 *
 * Runs as its own foreground service of type mediaProjection (the
 * system requires that type, a visible notification, and on
 * Android 14+ a fresh consent token per session). The child sees
 * both the system consent dialog and the ongoing notification
 * "正在共享屏幕给家长" with a stop action. No audio, nothing is
 * recorded to disk; encoded frames go only to the requesting
 * monitor over the LAN link (GuardService enforces that).
 */
public class HdCaptureService extends Service {
    static final String ACTION_START =
            "com.familyguard.app.HD_START";
    static final String ACTION_STOP =
            "com.familyguard.app.HD_STOP";
    private static final String CH_HD = "hd_share";
    private static final int NOTIF_ID = 1002;

    private static volatile HdCaptureService instance;

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private MediaCodec encoder;
    private Surface encoderSurface;
    private Thread drainThread;
    private volatile boolean running;
    private String sessionId = "";
    private String requesterId = "";
    private int encW;
    private int encH;
    private int bitrate;
    private long startedAt;
    private final Handler handler = new Handler(Looper.getMainLooper());

    static void start(Context ctx, int resultCode, Intent data,
                      String sessionId, String requesterId) {
        Intent i = new Intent(ctx, HdCaptureService.class);
        i.setAction(ACTION_START);
        i.putExtra("resultCode", resultCode);
        i.putExtra("data", data);
        i.putExtra(HdConsentActivity.EXTRA_SESSION, sessionId);
        i.putExtra(HdConsentActivity.EXTRA_REQUESTER, requesterId);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    static void stop(Context ctx) {
        HdCaptureService s = instance;
        if (s != null) {
            s.shutdown(true);
            s.stopSelf();
        } else {
            try {
                ctx.stopService(new Intent(ctx, HdCaptureService.class));
            } catch (Exception ignored) {}
        }
    }

    static boolean isRunning() {
        HdCaptureService s = instance;
        return s != null && s.running;
    }

    /** Monitor asked for a fresh keyframe (surface recreated /
     *  decoder reset). */
    static void requestKeyframe() {
        HdCaptureService s = instance;
        if (s == null || s.encoder == null) return;
        try {
            Bundle b = new Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            s.encoder.setParameters(b);
        } catch (Exception ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            // Child tapped 停止共享 on the notification.
            GuardService.onHdStoppedByUser(sessionId, requesterId);
            shutdown(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null) {
            sessionId = intent.getStringExtra(
                    HdConsentActivity.EXTRA_SESSION);
            requesterId = intent.getStringExtra(
                    HdConsentActivity.EXTRA_REQUESTER);
            if (sessionId == null) sessionId = "";
            if (requesterId == null) requesterId = "";
        }
        if (running) shutdown(true);
        // Foreground first, with the mediaProjection type, before
        // touching MediaProjection (Android 14 start-order rules).
        createChannel();
        Notification notif = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Exception e) {
            GuardService.onHdCaptureFailed(sessionId, requesterId,
                    "高清画面启动失败（前台服务被系统拦住），"
                            + "请在设备上打开学伴守护后重试");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent == null || !ACTION_START.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent data = intent.getParcelableExtra("data");
        instance = this;
        if (!startCapture(resultCode, data)) {
            shutdown(false);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private boolean startCapture(int resultCode, Intent data) {
        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                    getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mpm == null || data == null) return false;
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) return false;
            if (Build.VERSION.SDK_INT >= 34) {
                // Required before createVirtualDisplay on 14+.
                projection.registerCallback(
                        new MediaProjection.Callback() {
                            @Override public void onStop() {
                                GuardService.onHdStoppedByUser(
                                        sessionId, requesterId);
                                shutdown(false);
                                stopSelf();
                            }
                        }, handler);
            }
            int[] size = displaySize();
            int[] enc = LiveStream.hdEncodeSize(size[0], size[1]);
            encW = enc[0];
            encH = enc[1];
            bitrate = LiveStream.hdBitrate(encW, encH);
            if (!createEncoder()) return false;
            int dpi = displayDpi();
            // Consent is for the whole default display (see
            // HdConsentActivity); AUTO_MIRROR mirrors that entire
            // screen, including app switches and rotation resize
            // handled below without a second consent.
            virtualDisplay = projection.createVirtualDisplay(
                    "学伴守护高清画面", encW, encH, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    encoderSurface, null, handler);
            if (virtualDisplay == null) return false;
            running = true;
            startedAt = System.currentTimeMillis();
            GuardService.onHdCaptureStarted(sessionId, requesterId);
            drainThread = new Thread(new Runnable() {
                @Override public void run() { drainLoop(); }
            }, "hd-encoder");
            drainThread.setDaemon(true);
            drainThread.start();
            return true;
        } catch (Exception e) {
            GuardService.onHdCaptureFailed(sessionId, requesterId,
                    "高清画面启动失败（这台设备的录屏/编码不兼容），"
                            + "请改用静默模式");
            return false;
        }
    }

    private boolean createEncoder() {
        try {
            MediaFormat fmt = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities
                            .COLOR_FormatSurface);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE,
                    LiveStream.HD_FPS);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            // Low latency where the encoder supports it (API 30+ key
            // is just a format string on older versions, ignored).
            try {
                fmt.setInteger(MediaFormat.KEY_LATENCY, 1);
            } catch (Exception ignored) {}
            encoder = MediaCodec.createEncoderByType(
                    MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.configure(fmt, null, null,
                    MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoderSurface = encoder.createInputSurface();
            encoder.start();
            return true;
        } catch (Exception e) {
            releaseEncoder();
            return false;
        }
    }

    private void releaseEncoder() {
        if (encoder != null) {
            try { encoder.stop(); } catch (Exception ignored) {}
            try { encoder.release(); } catch (Exception ignored) {}
            encoder = null;
        }
        if (encoderSurface != null) {
            try { encoderSurface.release(); } catch (Exception ignored) {}
            encoderSurface = null;
        }
    }

    /**
     * Rotation/resize: keep the same VirtualDisplay (the consent
     * token is single-use on Android 14+, a second display would
     * need a second consent), resize it and swap in a fresh
     * encoder surface at the new aspect. Monitor gets a new codec
     * config and reconfigures its decoder.
     */
    private boolean restartEncoderForSize(int dispW, int dispH) {
        int[] enc = LiveStream.hdEncodeSize(dispW, dispH);
        if (enc[0] == encW && enc[1] == encH) return true;
        MediaCodec old = encoder;
        Surface oldSurface = encoderSurface;
        encW = enc[0];
        encH = enc[1];
        bitrate = LiveStream.hdBitrate(encW, encH);
        encoder = null;
        encoderSurface = null;
        if (!createEncoder()) {
            encoder = old;
            encoderSurface = oldSurface;
            return false;
        }
        try {
            if (virtualDisplay != null) {
                virtualDisplay.resize(encW, encH, displayDpi());
                virtualDisplay.setSurface(encoderSurface);
            }
        } catch (Exception ignored) {}
        if (old != null) {
            try { old.stop(); } catch (Exception ignored) {}
            try { old.release(); } catch (Exception ignored) {}
        }
        if (oldSurface != null) {
            try { oldSurface.release(); } catch (Exception ignored) {}
        }
        requestKeyframe();
        return true;
    }

    private void drainLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long lastSizeCheck = 0;
        long slowWrites = 0;
        while (running) {
            long now = System.currentTimeMillis();
            if (LiveStream.sessionExpired(LiveStream.MODE_HD,
                    startedAt, now)) {
                GuardService.onHdSessionTimeout(sessionId, requesterId);
                shutdown(true);
                stopSelf();
                return;
            }
            if (now - lastSizeCheck > 500L) {
                lastSizeCheck = now;
                int[] size = displaySize();
                int[] want = LiveStream.hdEncodeSize(size[0], size[1]);
                if (want[0] != encW || want[1] != encH) {
                    if (!restartEncoderForSize(size[0], size[1])) {
                        GuardService.onHdCaptureFailed(sessionId,
                                requesterId,
                                "设备旋转后高清画面恢复失败，"
                                        + "请重新点“实时画面”");
                        shutdown(true);
                        stopSelf();
                        return;
                    }
                    continue;
                }
            }
            MediaCodec enc = encoder;
            if (enc == null) {
                sleepQuiet(50L);
                continue;
            }
            int idx;
            try {
                idx = enc.dequeueOutputBuffer(info, 100000L);
            } catch (Exception e) {
                if (!running) return;
                continue;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                sendConfig(enc.getOutputFormat());
                continue;
            }
            if (idx < 0) continue;
            try {
                ByteBuffer buf = enc.getOutputBuffer(idx);
                if (buf != null && info.size > 0) {
                    byte[] data = new byte[info.size];
                    buf.position(info.offset);
                    buf.limit(info.offset + info.size);
                    buf.get(data);
                    boolean config = (info.flags
                            & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    long t0 = System.currentTimeMillis();
                    boolean ok = GuardService.sendHdFrame(sessionId,
                            requesterId, data, info.presentationTimeUs,
                            info.flags, encW, encH, config);
                    long writeMs = System.currentTimeMillis() - t0;
                    if (!ok) {
                        // LAN link gone / session replaced.
                        shutdown(false);
                        stopSelf();
                        return;
                    }
                    // Simple adaptive bitrate: sustained slow writes
                    // (weak Wi-Fi) step the encoder down instead of
                    // building a laggy queue.
                    if (writeMs > 120L) {
                        if (++slowWrites >= 10 && bitrate > 800000) {
                            bitrate = Math.max(800000,
                                    bitrate * 2 / 3);
                            applyBitrate();
                            slowWrites = 0;
                        }
                    } else if (slowWrites > 0) {
                        slowWrites--;
                    }
                }
            } catch (Exception e) {
                if (!running) return;
            } finally {
                try { enc.releaseOutputBuffer(idx, false); }
                catch (Exception ignored) {}
            }
        }
    }

    private void applyBitrate() {
        MediaCodec enc = encoder;
        if (enc == null) return;
        try {
            Bundle b = new Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate);
            enc.setParameters(b);
        } catch (Exception ignored) {}
    }

    private void sendConfig(MediaFormat fmt) {
        try {
            ByteBuffer csd0 = fmt.getByteBuffer("csd-0");
            ByteBuffer csd1 = fmt.getByteBuffer("csd-1");
            int len = (csd0 == null ? 0 : csd0.remaining())
                    + (csd1 == null ? 0 : csd1.remaining());
            if (len == 0) return;
            byte[] data = new byte[len];
            int off = 0;
            if (csd0 != null) {
                int n = csd0.remaining();
                csd0.get(data, off, n);
                off += n;
            }
            if (csd1 != null) {
                csd1.get(data, off, csd1.remaining());
            }
            GuardService.sendHdFrame(sessionId, requesterId, data, 0L,
                    MediaCodec.BUFFER_FLAG_CODEC_CONFIG,
                    encW, encH, true);
        } catch (Exception ignored) {}
    }

    private int[] displaySize() {
        try {
            WindowManager wm = (WindowManager)
                    getSystemService(WINDOW_SERVICE);
            Display d = wm.getDefaultDisplay();
            Point p = new Point();
            d.getRealSize(p);
            if (p.x > 0 && p.y > 0) return new int[]{p.x, p.y};
        } catch (Exception ignored) {}
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private int displayDpi() {
        try {
            return getResources().getDisplayMetrics().densityDpi;
        } catch (Exception e) {
            return 240;
        }
    }

    private synchronized void shutdown(boolean stopProjection) {
        if (!running && projection == null && encoder == null) {
            if (instance == this) instance = null;
            return;
        }
        running = false;
        Thread t = drainThread;
        drainThread = null;
        if (t != null && t != Thread.currentThread()) t.interrupt();
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (Exception ignored) {}
            virtualDisplay = null;
        }
        releaseEncoder();
        if (projection != null) {
            if (stopProjection) {
                try { projection.stop(); } catch (Exception ignored) {}
            }
            projection = null;
        }
        if (instance == this) instance = null;
        try { stopForeground(true); } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        shutdown(true);
        super.onDestroy();
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CH_HD,
                "高清实时画面", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("家长正在看这台设备的屏幕时显示");
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        Intent stop = new Intent(this, HdCaptureService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 2, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH_HD)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("正在共享屏幕给家长")
                .setContentText("高清实时画面进行中，点“停止共享”可结束")
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        "停止共享", stopPi).build())
                .setOngoing(true)
                .build();
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
