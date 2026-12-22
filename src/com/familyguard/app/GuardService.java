package com.familyguard.app;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.ColorSpace;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.util.Base64;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;

public class GuardService extends Service {
    static final String ACTION_UPDATE = "com.familyguard.app.UPDATE";
    private static final String CH_GUARD = "guard";
    private static final String CH_ALERT = "alerts";
    private static final int NOTIF_ID = 1001;
    private static final String[] BROKERS = {"broker.emqx.io", "test.mosquitto.org"};

    static volatile GuardService instance;
    static volatile boolean mqttConnected;
    /** When the current MQTT connection was established (0 = not connected). */
    static volatile long connectedSince;
    static volatile String currentBroker = "";
    /** Diagnostics: last successful MQTT publish (writer thread) and last error. */
    static volatile long lastPublishOkAt;
    static volatile String lastPublishError = "";
    static volatile String currentPackage = "";
    static volatile String currentLabel = "";
    static volatile long currentSince;
    /** Controlled end: child is sitting in the Recents/overview screen
     *  (app thumbnails visible) rather than on the home screen. */
    static final String RECENTS_LABEL = "多任务界面（可看到应用缩略图）";
    static volatile boolean inRecents;
    static volatile long recentsSince;
    /** Last accessibility window-state package+class (recents exit guard). */
    private volatile String lastWindowPkg = "";
    private volatile String lastWindowClass = "";

    // ---------- remote screenshot （截图巡查） state ----------
    // Control end: at most one pending request. Statics so MainActivity can
    // render progress; the latest finished image per device is kept as a
    // JPEG in app-private storage (see screenshotFile).
    static final long SCREENSHOT_TIMEOUT_MS = 90000L;
    static volatile String shotPendingRequestId = "";
    static volatile String shotPendingDeviceId = "";
    static volatile String shotPendingDeviceName = "";
    static volatile long shotPendingSince;
    static volatile int shotReceivedChunks;
    static volatile int shotTotalChunks;
    /** When the last chunk arrived (progress checks must not request
     *  resends of chunks that are simply still in flight). */
    static volatile long shotLastChunkAt;
    /** Last failure reason to show in UI ("" = none). */
    static volatile String shotLastError = "";
    /** Stage of pending request: "" / "sent" / "started" / "receiving". */
    static volatile String shotStage = "";
    /** v3.4.7: last completed screenshot, so the monitor UI can
     *  auto-open the viewer the moment it arrives (user could not
     *  find where screenshots went — the page was long-press only). */
    static volatile String shotCompletedDeviceId = "";
    static volatile String shotCompletedDeviceName = "";
    static volatile long shotCompletedAt = 0;
    static volatile int shotResendRounds;
    /** Controlled end: last screenshot attempt diagnostics for status card. */
    static volatile long lastShotAttemptAt;
    static volatile String lastShotResult = "";
    /** Reassembly buffers keyed by requestId (control end). */
    private final Map<String, ShotChunks> shotBuffers =
            new HashMap<String, ShotChunks>();
    /** Controlled end: rate limit, at most one capture per 3s. */
    private volatile long lastScreenshotAt;
    /** Controlled end: dedupe QoS 1 redelivery; cache last screenshot
     *  chunk JSONs ~240s for missing-chunk resend. */
    private volatile String shotInProgressRequestId = "";
    private volatile String shotCacheRequestId = "";
    /** Cached screenshot base64 JPEG for missing-chunk resend; chunks are
     *  re-cut per transport (64KB LAN / 12KB MQTT) at send time. */
    private volatile String shotCacheB64;
    private volatile long shotCacheCaptureTs;
    private volatile String shotCacheRequesterId = "";
    private volatile long shotCacheAt;
    /** Transport of the pending screenshot: "lan" / "mqtt" / "". */
    static volatile String shotTransport = "";
    private volatile String shotSendFailReportedFor = "";
    private static final ExecutorService shotExecutor =
            Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "screenshot");
                    t.setDaemon(true);
                    return t;
                }
            });

    private static class ShotChunks {
        String deviceId;
        String deviceName;
        long captureTs;
        String[] parts;
        int received;
    }

    // ---------- blacklist management （黑名单管理， v2.4) ----------
    // Control end reassembles chunked app-list replies by requestId
    // (same chunking idea as screenshots: ~12KB base64 pieces so the
    // MQTT relay path never sees one huge packet).
    private final Map<String, ShotChunks> appListBuffers =
            new HashMap<String, ShotChunks>();

    // ---------- remote warning message （发提醒， v2.5) ----------
    // Control end sends show_message; the tablet pops a full-screen
    // card over the current app (accessibility overlay, notification
    // full-screen fallback) and acks displayed/confirmed/timeout.
    // A warning is momentary: it expires 5 minutes after sending, so
    // an offline tablet never pops a stale "赶紧学习" hours later.
    static final long MESSAGE_EXPIRY_MS = 5 * 60 * 1000L;
    static final long MESSAGE_RATE_MS = 5000L;
    /** Latest send status line for the monitor page ("" = none). */
    static volatile String lastMessageStatus = "";
    private static class PendingMessage {
        String requestId;
        String deviceId;
        String deviceName;
        String text;
        long sentAt;
        long displayedAt;
    }
    /** Control end: warnings awaiting displayed/confirmed acks. */
    private static final Map<String, PendingMessage> pendingMessages =
            new ConcurrentHashMap<String, PendingMessage>();
    /** Control end: per-device rate limit (last send time). */
    private static final Map<String, Long> lastMessageSentAt =
            new ConcurrentHashMap<String, Long>();
    /** Controlled end: warning waiting for screen-on/unlock. */
    private JSONObject queuedMessage;
    private String queuedMessageRequester = "";
    /** Controlled end: dedupe redelivered show_message requestIds. */
    private final java.util.Set<String> handledMessageIds =
            java.util.Collections.synchronizedSet(
                    new java.util.LinkedHashSet<String>());
    /** Controlled end: warning currently on screen (overlay/fallback). */
    private String showingMessageId = "";
    private String showingMessageRequester = "";
    private String showingMessageSender = "";
    private long showingMessageAt;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile MqttClient mqtt;
    private volatile long serviceStartAt;

    // ---------- LAN transport (v2.2 LAN-first hybrid) ----------
    // UDP broadcast discovery (HMAC-authenticated beacon) + direct TCP
    // links carrying the same AES-GCM encrypted JSON as MQTT. Writer
    // routing prefers LAN per peer and falls back to MQTT; message ids
    // dedupe anything delivered via both paths.
    private static class LanPeer {
        String id;
        String name = "";
        String role = "";
        String host = "";
        int port;
        long firstSeen;
        long lastBeacon;
        long lastLogAt;
        volatile Socket socket;
        volatile OutputStream out;
        volatile boolean connected;
        volatile boolean connecting;
        volatile boolean initiatedByMe;
        volatile long connectedSince;
        volatile long lastRx;
        volatile long lastPingSent;
        final Object writeLock = new Object();
        final ConcurrentHashMap<String, CountDownLatch> ackWaiters =
                new ConcurrentHashMap<String, CountDownLatch>();
    }
    private final ConcurrentHashMap<String, LanPeer> lanPeers =
            new ConcurrentHashMap<String, LanPeer>();
    private final LanProtocol.Dedupe dedupe =
            new LanProtocol.Dedupe(2000, 10 * 60 * 1000L);
    private volatile int lanGeneration;
    private volatile ServerSocket lanServer;
    private volatile DatagramSocket lanBeaconSocket;
    private volatile int lanServerPort;
    private WifiManager.MulticastLock multicastLock;
    private Thread lanServerThread;
    private Thread lanBeaconThread;
    private long lastLanMaintenanceAt;
    private long lastLanRestartAt;

    // Network recovery: Wi-Fi toggle / airplane mode / Wi-Fi<->mobile
    // leaves half-open TCP sockets that look connected but are dead.
    // A ConnectivityManager callback forces full transport reconnect.
    static volatile boolean networkAvailable = true;
    private ConnectivityManager.NetworkCallback networkCallback;
    private final java.util.Set<Network> activeNetworks =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<Network>());
    private long lastForceReconnectAt;
    private final Runnable forceReconnectRunnable = new Runnable() {
        @Override public void run() { doForceReconnect(); }
    };
    private Thread connectThread;
    private Thread writerThread;
    private volatile boolean destroyed;
    private int backoffSec = 2;
    // All MQTT publishes go through this queue and a dedicated writer
    // thread. Publishing directly from the main thread (poll handler /
    // accessibility callbacks) throws NetworkOnMainThreadException on
    // Android, which used to silently drop every heartbeat/change report.
    private final LinkedBlockingDeque<Outbound> outQueue =
            new LinkedBlockingDeque<Outbound>();
    private static final List<String> pendingStaticCommands =
            new ArrayList<String>();

    private static class Outbound {
        final String topic;
        final String json;
        final String kind; // "state" is coalescible/droppable; others are not
        /** Screenshot requestId for chunk messages (failure reporting). */
        final String refId;
        /** Unique message id for LAN/MQTT dedupe (set at publish time). */
        String msgId = "";
        /** Encrypt with this key instead of the current comm key
         *  (password-reset push to a tablet still on the old key). */
        byte[] keyOverride;
        final long createdAt = System.currentTimeMillis();
        int attempts;
        Outbound(String topic, String json, String kind) {
            this(topic, json, kind, "");
        }
        Outbound(String topic, String json, String kind, String refId) {
            this.topic = topic; this.json = json; this.kind = kind;
            this.refId = refId == null ? "" : refId;
        }
        boolean droppable() { return "state".equals(kind); }
        /** Everything except heartbeat/state goes QoS 1: commands, acks,
         *  alerts and screenshot chunks must not vanish silently the way
         *  QoS 0 bursts did on public brokers. */
        int qos() { return droppable() ? 0 : 1; }
    }
    private long lastHeartbeat;
    private long lastAlertAt;
    private String lastAlertPkg = "";
    private final List<String> pendingCommands = new ArrayList<String>();
    private static volatile boolean pendingTamper;
    private static volatile String pendingTamperNote = "";
    private String lastVisibleSignature = "";
    private long lastVisibleCheckAt;
    /** Bumped on every role switch so a connect attempt that started
     *  under the old role cannot subscribe/assign itself afterwards. */
    private volatile int roleGeneration;
    /** ts of the persisted role_changed alert already queued in this
     *  process (avoid queueing it again on every reconnect). */
    private volatile long roleAlertQueuedTs;
    // 操作密码 family sync (v2.5.1) throttles + remote-apply marker
    // MainActivity watches to drop its unlock session when the PIN
    // changes under it.
    private volatile long lastOpPinSyncPushAt;
    private volatile long lastOpPinSyncPushVersion;
    private volatile long lastOpPinSyncRequestAt;
    static volatile long opPinRemoteSyncVersion;
    private volatile long lastCommSyncPushAt;
    private volatile long lastCommSyncPushVersion;
    private volatile long lastCommSyncRequestAt;
    static volatile long commRemoteSyncVersion;
    static volatile long presetsRemoteSyncVersion;
    private volatile long lastPresetsSyncPushAt;
    private volatile long lastPresetsSyncPushVersion;
    private volatile long lastPresetsSyncRequestAt;
    // v3.0 rules/usage enforcement state (controlled end)
    private final Map<String, Long> sessionStartAt = new HashMap<String, Long>();
    private final Map<String, Long> sessionLastSeenAt = new HashMap<String, Long>();
    private final Map<String, Integer> sessionBonusSec = new HashMap<String, Integer>();
    private final Map<String, Long> bounceAt = new HashMap<String, Long>();
    private final Map<String, Long> watchAlertAt = new HashMap<String, Long>();
    private final java.util.Set<String> limitWarned = new java.util.HashSet<String>();
    private String usageBufferPkg = "";
    private String usageBufferLabel = "";
    private int usageBufferSec;
    private String lastTickPkg = "";
    private long lastOverlayShowAt;
    private long lastBriefingCheckAt;
    private BroadcastReceiver packageReceiver;
    static volatile long rulesRemoteSyncVersion;

    // ---------- static entry points ----------

    static void start(Context ctx) {
        Intent i = new Intent(ctx, GuardService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    /** Called by the accessibility service on instant window changes (controlled end). */
    static void onForegroundHint(Context ctx, String pkg) {
        onForegroundHint(ctx, pkg, "");
    }

    static void onForegroundHint(Context ctx, String pkg, String className) {
        GuardService s = instance;
        if (s != null && !Config.isControl(ctx)) {
            s.handleForeground(pkg, true, className);
        }
    }

    /** Accessibility windows changed (split-screen / floating / PiP). */
    static void onWindowsChanged(Context ctx) {
        GuardService s = instance;
        if (s != null && !Config.isControl(ctx)) {
            s.handler.post(new Runnable() {
                @Override public void run() { s.refreshVisibleApps(); }
            });
        }
    }

    /** Controlled end: someone tried to open a page that could kill the guard. */
    static void publishTamperAlert(Context ctx) {
        publishTamperAlert(ctx, "");
    }

    static void publishTamperAlert(Context ctx, String note) {
        pendingTamper = true;
        pendingTamperNote = note == null ? "" : note;
        GuardService s = instance;
        if (s == null) {
            try { start(ctx); } catch (Exception ignored) {}
        } else {
            s.flushTamper();
        }
    }

    private void flushTamper() {
        if (Config.isControl(this)) {
            // Anti-tamper reporting is controlled-end only; after a switch
            // to 监控端 a stale pending alert must not be published as state.
            pendingTamper = false;
            pendingTamperNote = "";
            return;
        }
        if (pendingTamper) {
            // Tamper alerts are important: the writer queue holds them
            // until connected instead of dropping them.
            pendingTamper = false;
            String note = pendingTamperNote;
            pendingTamperNote = "";
            publishState("tamper", note);
        }
    }

    /** Control end: queue/publish a command JSON. Returns true if handed to the service. */
    static boolean sendCommand(Context ctx, JSONObject cmd) {
        GuardService s = instance;
        if (s == null) {
            // Service may have been killed in background (Xiaomi). Queue
            // the command statically; onCreate drains it, writer sends
            // it once connected.
            synchronized (pendingStaticCommands) {
                pendingStaticCommands.add(cmd.toString());
            }
            try { start(ctx); } catch (Exception ignored) {}
            return true;
        }
        synchronized (s.pendingCommands) {
            s.pendingCommands.add(cmd.toString());
        }
        s.flushCommands();
        return true;
    }

    /** Control end: ask every controlled tablet to report state now. */
    static boolean requestReportNow(Context ctx) {
        if (!Config.isControl(ctx)) return false;
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("action", "report_now");
            cmd.put("opPinVersion", Config.opPinVersion(ctx));
            cmd.put("opPinOrigin", Config.opPinOrigin(ctx));
            cmd.put("opPinEnabled", Config.opPinEnabled(ctx));
            cmd.put("commModeVersion", Config.commModeVersion(ctx));
            cmd.put("commModeOrigin", Config.commModeOrigin(ctx));
            cmd.put("commMode", Config.transportMode(ctx));
            cmd.put("ts", System.currentTimeMillis());
            return sendCommand(ctx, cmd);
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- 操作密码 family-wide sync (v2.5.1) ----------
    // The 操作密码 record {enabled, salt, PBKDF2 hash, version,
    // updatedAt, originDeviceId} lives on every family device
    // (controlled tablets too, so a role switch keeps it) and is
    // broadcast encrypted on the sync topic via LAN + MQTT whenever
    // it is set/changed/disabled on any device. Plaintext PIN never
    // travels. Returning/joining devices exchange versions (state /
    // report_now / sync request on MQTT connect + LAN link-up) and
    // the newer side pushes. Anti-replay is the existing nonce/ts
    // check plus monotonic version; conflicts are last-writer-wins
    // by (version, originDeviceId).

    /** Local PIN just changed: broadcast it to the whole family. */
    static void broadcastOpPinSync(Context ctx) {
        Config.ensureOpPinVersion(ctx);
        GuardService s = instance;
        if (s == null) {
            // Service dead: starting it re-runs the connect/link
            // exchange, which pushes our (newer) record.
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        s.publishOpPinSync(true);
    }

    /** Ask family peers for a newer 操作密码 record, if any. */
    static void requestOpPinSync(Context ctx) {
        GuardService s = instance;
        if (s == null) {
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        s.exchangeOpPinSync();
    }

    private void publishOpPinSync(boolean force) {
        Config.ensureOpPinVersion(this);
        Config.ensureCommModeVersion(this);
        long version = Config.opPinVersion(this);
        if (version <= 0) return; // never set anywhere we know of
        long now = System.currentTimeMillis();
        if (!force && version == lastOpPinSyncPushVersion
                && now - lastOpPinSyncPushAt < 8000) return;
        lastOpPinSyncPushAt = now;
        lastOpPinSyncPushVersion = version;
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "op_pin_sync");
            obj.put("enabled", Config.opPinEnabled(this));
            obj.put("salt", Config.opPinSaltB64(this));
            obj.put("hash", Config.opPinHashB64(this));
            obj.put("version", version);
            obj.put("updatedAt", Config.opPinUpdatedAt(this));
            obj.put("originDeviceId", Config.opPinOrigin(this));
            // 保护范围 rides in the same record (v2.5.1).
            String[] cats = {Config.SCOPE_BLACKLIST,
                    Config.SCOPE_REMOTE_CLOSE, Config.SCOPE_SCREENSHOT,
                    Config.SCOPE_MESSAGE, Config.SCOPE_ROLE_DELETE,
                    Config.SCOPE_RULES};
            for (String cat : cats) {
                obj.put("scope_" + cat, Config.opPinScope(this, cat));
            }
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", now);
            publishEncrypted(Config.syncTopic(this), obj.toString(),
                    "op_pin_sync");
        } catch (Exception ignored) {}
    }

    private void requestOpPinSyncNow() {
        long now = System.currentTimeMillis();
        if (now - lastOpPinSyncRequestAt < 8000) return;
        lastOpPinSyncRequestAt = now;
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "op_pin_sync_request");
            obj.put("opPinVersion", Config.opPinVersion(this));
            obj.put("opPinOrigin", Config.opPinOrigin(this));
            obj.put("opPinEnabled", Config.opPinEnabled(this));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", now);
            publishEncrypted(Config.syncTopic(this), obj.toString(),
                    "op_pin_sync_request");
        } catch (Exception ignored) {}
    }

    /**
     * Join/return exchange: push our record (peers apply only if
     * newer) and request theirs. Run on MQTT connect, LAN link-up
     * and role switch; both halves are throttled.
     */
    private void exchangeOpPinSync() {
        publishOpPinSync(false);
        requestOpPinSyncNow();
    }

    /** Peer advertised a version (state/report_now/request): converge. */
    private void maybeSyncOpPin(long peerVersion, String peerOrigin) {
        if (peerOrigin == null) peerOrigin = "";
        long ownVersion = Config.opPinVersion(this);
        String ownOrigin = Config.opPinOrigin(this);
        int cmp = ownVersion != peerVersion
                ? (ownVersion > peerVersion ? 1 : -1)
                : ownOrigin.compareTo(peerOrigin);
        if (cmp > 0) publishOpPinSync(false);
        else if (cmp < 0) requestOpPinSyncNow();
    }

    private void handleOpPinSyncMessage(JSONObject obj) {
        String type = obj.optString("type", "");
        if ("op_pin_sync".equals(type)) {
            boolean enabled = obj.optBoolean("enabled", false);
            long version = obj.optLong("version", 0);
            java.util.Map<String, Boolean> scope = null;
            String[] cats = {Config.SCOPE_BLACKLIST,
                    Config.SCOPE_REMOTE_CLOSE, Config.SCOPE_SCREENSHOT,
                    Config.SCOPE_MESSAGE, Config.SCOPE_ROLE_DELETE,
                    Config.SCOPE_RULES};
            for (String cat : cats) {
                if (obj.has("scope_" + cat)) {
                    if (scope == null) {
                        scope = new java.util.HashMap<String, Boolean>();
                    }
                    scope.put(cat, obj.optBoolean("scope_" + cat,
                            Config.opPinScopeDefault(cat)));
                }
            }
            boolean applied = Config.applyOpPinSync(this, enabled,
                    obj.optString("salt", ""), obj.optString("hash", ""),
                    version, obj.optLong("updatedAt", version),
                    obj.optString("originDeviceId", ""), scope);
            if (applied) {
                opPinRemoteSyncVersion = version;
                String from = obj.optString("deviceName", "其他设备");
                appendLog("🔐 操作密码已同步（"
                        + (enabled ? "已开启" : "已关闭")
                        + "，来自「" + from + "」）");
                broadcastUpdate();
            }
        } else if ("op_pin_sync_request".equals(type)) {
            maybeSyncOpPin(obj.optLong("opPinVersion", 0),
                    obj.optString("opPinOrigin", ""));
        }
    }

    // ---------- 提醒预设 family-wide sync (v3.0.1) ----------
    // Same encrypted sync topic + version/LWW rules as 操作密码，
    // so 爸爸/妈妈 phones share one preset list.

    static void broadcastPresetsSync(Context ctx) {
        GuardService s = instance;
        if (s == null) {
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        s.publishPresetsSync(true);
    }

    static void requestPresetsSync(Context ctx) {
        GuardService s = instance;
        if (s == null) {
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        s.exchangePresetsSync();
    }

    private void publishPresetsSync(boolean force) {
        long version = Config.messagePresetsVersion(this);
        if (version <= 0) return; // never edited anywhere we know
        long now = System.currentTimeMillis();
        if (!force && version == lastPresetsSyncPushVersion
                && now - lastPresetsSyncPushAt < 8000) return;
        lastPresetsSyncPushAt = now;
        lastPresetsSyncPushVersion = version;
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "presets_sync");
            obj.put("presets", new org.json.JSONArray(
                    Config.messagePresets(this)));
            obj.put("version", version);
            obj.put("originDeviceId", Config.messagePresetsOrigin(this));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", now);
            publishEncrypted(Config.syncTopic(this), obj.toString(),
                    "presets_sync");
        } catch (Exception ignored) {}
    }

    private void requestPresetsSyncNow() {
        long now = System.currentTimeMillis();
        if (now - lastPresetsSyncRequestAt < 8000) return;
        lastPresetsSyncRequestAt = now;
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "presets_sync_request");
            obj.put("presetsVersion", Config.messagePresetsVersion(this));
            obj.put("presetsOrigin", Config.messagePresetsOrigin(this));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", now);
            publishEncrypted(Config.syncTopic(this), obj.toString(),
                    "presets_sync_request");
        } catch (Exception ignored) {}
    }

    private void exchangePresetsSync() {
        publishPresetsSync(false);
        requestPresetsSyncNow();
    }

    private void maybeSyncPresets(long peerVersion, String peerOrigin) {
        if (peerOrigin == null) peerOrigin = "";
        long own = Config.messagePresetsVersion(this);
        int cmp = own != peerVersion ? (own > peerVersion ? 1 : -1)
                : Config.messagePresetsOrigin(this)
                        .compareTo(peerOrigin);
        if (cmp > 0) publishPresetsSync(false);
        else if (cmp < 0) requestPresetsSyncNow();
    }

    private void handlePresetsSyncMessage(JSONObject obj) {
        String type = obj.optString("type", "");
        if ("presets_sync".equals(type)) {
            java.util.List<String> list =
                    new java.util.ArrayList<String>();
            org.json.JSONArray arr = obj.optJSONArray("presets");
            if (arr != null) {
                for (int i = 0; i < arr.length() && i < 30; i++) {
                    String t = arr.optString(i, "").trim();
                    if (t.length() > 0 && t.length() <= 100) list.add(t);
                }
            }
            long version = obj.optLong("version", 0);
            if (Config.applyMessagePresetsSync(this, list, version,
                    obj.optString("originDeviceId", ""))) {
                presetsRemoteSyncVersion = version;
                appendLog("💬 提醒预设已同步（来自「"
                        + obj.optString("deviceName", "其他设备") + "」）");
                broadcastUpdate();
            }
        } else if ("presets_sync_request".equals(type)) {
            maybeSyncPresets(obj.optLong("presetsVersion", 0),
                    obj.optString("presetsOrigin", ""));
        }
    }

    // ---------- 通信方式 family-wide sync (v2.5.1) ----------
    // {mode, custom broker, version, updatedAt, origin} on the sync
    // topic, same LWW/version rules as 操作密码. Local change is
    // broadcast BEFORE the transport restarts (see
    // applyCommModeChange) so a relay-only peer still receives a
    // switch to 仅局域网， and a LAN peer receives 仅互联网； a peer
    // unreachable on the new mode catches up on reconnect via the
    // version exchange (state/report_now/sync request).

    /** Local comm change: broadcast first, restart transport after
     *  a short delay so the sync copy gets out on the old mode. */
    static void applyCommModeChange(Context ctx) {
        Config.ensureCommModeVersion(ctx);
        GuardService s = instance;
        if (s == null) {
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        s.publishCommModeSync(true);
        final GuardService svc = s;
        s.handler.postDelayed(new Runnable() {
            @Override public void run() {
                applyTransportSettings(svc);
                svc.exchangeCommModeSync();
            }
        }, 3000);
    }

    static void requestCommModeSync(Context ctx) {
        GuardService s = instance;
        if (s == null) {
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        s.exchangeCommModeSync();
    }

    private void publishCommModeSync(boolean force) {
        Config.ensureCommModeVersion(this);
        long version = Config.commModeVersion(this);
        if (version <= 0) return;
        long now = System.currentTimeMillis();
        if (!force && version == lastCommSyncPushVersion
                && now - lastCommSyncPushAt < 8000) return;
        lastCommSyncPushAt = now;
        lastCommSyncPushVersion = version;
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "comm_mode_sync");
            obj.put("mode", Config.transportMode(this));
            obj.put("mqttHost", Config.customMqttHost(this));
            obj.put("mqttPort", Config.customMqttPort(this));
            obj.put("version", version);
            obj.put("updatedAt", Config.commModeUpdatedAt(this));
            obj.put("originDeviceId", Config.commModeOrigin(this));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", now);
            publishEncrypted(Config.syncTopic(this), obj.toString(),
                    "comm_mode_sync");
        } catch (Exception ignored) {}
    }

    private void requestCommModeSyncNow() {
        long now = System.currentTimeMillis();
        if (now - lastCommSyncRequestAt < 8000) return;
        lastCommSyncRequestAt = now;
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "comm_mode_sync_request");
            obj.put("commModeVersion", Config.commModeVersion(this));
            obj.put("commModeOrigin", Config.commModeOrigin(this));
            obj.put("commMode", Config.transportMode(this));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", now);
            publishEncrypted(Config.syncTopic(this), obj.toString(),
                    "comm_mode_sync_request");
        } catch (Exception ignored) {}
    }

    private void exchangeCommModeSync() {
        publishCommModeSync(false);
        requestCommModeSyncNow();
    }

    private void maybeSyncCommMode(long peerVersion, String peerOrigin) {
        if (peerOrigin == null) peerOrigin = "";
        long ownVersion = Config.commModeVersion(this);
        String ownOrigin = Config.commModeOrigin(this);
        int cmp = ownVersion != peerVersion
                ? (ownVersion > peerVersion ? 1 : -1)
                : ownOrigin.compareTo(peerOrigin);
        if (cmp > 0) publishCommModeSync(false);
        else if (cmp < 0) requestCommModeSyncNow();
    }

    private void handleCommModeSyncMessage(JSONObject obj) {
        String type = obj.optString("type", "");
        if ("comm_mode_sync".equals(type)) {
            long version = obj.optLong("version", 0);
            boolean applied = Config.applyCommModeSync(this,
                    obj.optString("mode", ""),
                    obj.optString("mqttHost", ""),
                    obj.optInt("mqttPort", 1883),
                    version, obj.optLong("updatedAt", version),
                    obj.optString("originDeviceId", ""));
            if (applied) {
                commRemoteSyncVersion = version;
                String label = Config.transportModeLabel(this);
                String from = obj.optString("deviceName", "其他设备");
                appendLog("📡 通信设置已同步：" + label
                        + "（来自「" + from + "」）");
                handler.post(new Runnable() {
                    @Override public void run() {
                        android.widget.Toast.makeText(GuardService.this,
                                "通信设置已同步：" + Config
                                        .transportModeLabel(
                                                GuardService.this),
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                });
                broadcastUpdate();
                applyTransportSettings(this);
            }
        } else if ("comm_mode_sync_request".equals(type)) {
            maybeSyncCommMode(obj.optLong("commModeVersion", 0),
                    obj.optString("commModeOrigin", ""));
        }
    }

    // ---------- family password reset （忘记密码， v2.4) ----------
    // The control end is already paired/authenticated, so it can push a
    // new family password to controlled tablets without knowing the old
    // one. The comm key is derived from password+family code, so this
    // rotates the key on every device:
    //   1. control sends password_reset (encrypted under old key) to
    //      each known tablet, keeping the new key as decrypt fallback;
    //   2. tablet applies new password hash + new key (old key kept as
    //      24h fallback) and acks password_reset_ready;
    //   3. on first ready ack the control switches itself and sends
    //      password_reset_confirm under the new key;
    //   4. tablet clears its fallback and acks password_reset_done.
    // If no tablet acks, the control never switches (safe rollback:
    // nothing changed anywhere except tablets that did apply, which
    // still accept the old key). Offline tablets are re-pushed when
    // they next report with an older pwEpoch. Pending state persists
    // in Config so process death mid-reset is recoverable.

    static volatile String pwResetStatus = "";

    /** Returns null on success, else a user-facing error. */
    static String startPasswordReset(Context ctx, String familyCode,
                                     String newPassword,
                                     java.util.List<String> targetIds) {
        if (!Config.isControl(ctx)) return "只有监控端可以重置家庭密码";
        if (!Config.familyCodeMatches(ctx, familyCode)) {
            return "家庭码不正确（与当初配对时填的不一致）";
        }
        if (newPassword == null || newPassword.length() < 8) {
            return "新密码至少 8 位（建议字母+数字混合）";
        }
        if (Config.strengthScore(newPassword) < 2) {
            return "新密码太弱：请用 8 位以上、字母+数字混合，"
                    + "不要用 123456、生日等常见组合";
        }
        int epoch = Config.pwEpoch(ctx) + 1;
        if (targetIds == null || targetIds.isEmpty()) {
            Config.applyPassword(ctx, newPassword, familyCode, epoch);
            pwResetStatus = "本机密码已更新（没有已知的被监控设备）";
            return null;
        }
        try {
            JSONObject p = new JSONObject();
            p.put("requestId", UUID.randomUUID().toString());
            p.put("epoch", epoch);
            p.put("newPassword", newPassword);
            p.put("familyCode", familyCode);
            JSONArray t = new JSONArray();
            for (String id : targetIds) t.put(id);
            p.put("targets", t);
            p.put("done", new JSONArray());
            p.put("switchedOwn", false);
            p.put("ts", System.currentTimeMillis());
            Config.setPendingPwReset(ctx, p.toString());
            // Accept acks encrypted under the new key before we switch.
            Config.setPrevCommKey(ctx,
                    Crypto.deriveCommKey(newPassword, familyCode),
                    24L * 3600 * 1000);
            pwResetStatus = "已下发新密码，等待设备确认…";
            sendPwResetCommands(ctx, p, false);
            return null;
        } catch (Exception e) {
            return "重置启动失败：" + e.getMessage();
        }
    }

    private static void sendPwResetCommands(Context ctx, JSONObject p,
                                            boolean onlyLagging) {
        GuardService s = instance;
        try {
            JSONArray targets = p.optJSONArray("targets");
            JSONArray done = p.optJSONArray("done");
            java.util.Set<String> doneSet = new java.util.HashSet<String>();
            if (done != null) {
                for (int i = 0; i < done.length(); i++) {
                    doneSet.add(done.optString(i));
                }
            }
            boolean switched = p.optBoolean("switchedOwn", false);
            if (targets == null) return;
            for (int i = 0; i < targets.length(); i++) {
                String id = targets.optString(i);
                if (id.length() == 0 || doneSet.contains(id)) continue;
                JSONObject cmd = new JSONObject();
                cmd.put("action", "password_reset");
                cmd.put("requestId", p.optString("requestId"));
                cmd.put("epoch", p.optInt("epoch"));
                cmd.put("newPassword", p.optString("newPassword"));
                cmd.put("familyCode", p.optString("familyCode"));
                cmd.put("targetDeviceId", id);
                cmd.put("ts", System.currentTimeMillis());
                if (switched && s != null) {
                    // We already rotated; a lagging tablet still needs
                    // the command under the old key.
                    s.publishEncrypted(Config.cmdTopic(s), cmd.toString(),
                            "command", "", Config.prevCommKey(s));
                } else {
                    sendCommand(ctx, cmd);
                }
            }
        } catch (Exception ignored) {}
    }

    /** Re-push a pending reset (timeout / tablet back online). */
    static boolean retryPasswordReset(Context ctx) {
        String json = Config.pendingPwReset(ctx);
        if (json == null) return false;
        try {
            JSONObject p = new JSONObject(json);
            pwResetStatus = "正在重新下发新密码，等待设备确认…";
            sendPwResetCommands(ctx, p, true);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void handlePwResetAck(JSONObject obj, boolean done) {
        try {
            String json = Config.pendingPwReset(this);
            if (json == null) return;
            JSONObject p = new JSONObject(json);
            if (!p.optString("requestId")
                    .equals(obj.optString("requestId"))) return;
            String deviceId = obj.optString("deviceId", "");
            String deviceName = obj.optString("deviceName", "设备");
            if (!done) {
                // Tablet applied the new password+key. Switch ourselves
                // (once), then verify with a confirm under the new key.
                if (!p.optBoolean("switchedOwn", false)) {
                    Config.applyPassword(this, p.optString("newPassword"),
                            p.optString("familyCode"), p.optInt("epoch"));
                    p.put("switchedOwn", true);
                    Config.setPendingPwReset(this, p.toString());
                    appendLog("🔑 本机密码已切换为新密码，正在与设备验证");
                }
                JSONObject cmd = new JSONObject();
                cmd.put("action", "password_reset_confirm");
                cmd.put("requestId", p.optString("requestId"));
                cmd.put("targetDeviceId", deviceId);
                cmd.put("ts", System.currentTimeMillis());
                publishEncrypted(Config.cmdTopic(this), cmd.toString(),
                        "command");
                pwResetStatus = "「" + deviceName
                        + "」已应用新密码，正在验证新密钥…";
            } else {
                JSONArray doneArr = p.optJSONArray("done");
                if (doneArr == null) doneArr = new JSONArray();
                boolean seen = false;
                for (int i = 0; i < doneArr.length(); i++) {
                    if (deviceId.equals(doneArr.optString(i))) seen = true;
                }
                if (!seen) doneArr.put(deviceId);
                p.put("done", doneArr);
                JSONArray targets = p.optJSONArray("targets");
                int total = targets == null ? 0 : targets.length();
                if (doneArr.length() >= total) {
                    Config.setPendingPwReset(this, null);
                    byte[] prev = Config.prevCommKey(this);
                    if (prev != null) {
                        Config.setPrevCommKey(this, prev, 3600 * 1000);
                    }
                    pwResetStatus = "✅ 家庭密码重置完成，所有设备已同步新密码";
                    appendLog("🔑 " + pwResetStatus);
                    postAlertNotification("家庭密码重置完成",
                            "所有设备已同步新密码，之后解锁请用新密码", 2901);
                } else {
                    Config.setPendingPwReset(this, p.toString());
                    pwResetStatus = "「" + deviceName + "」已同步新密码（"
                            + doneArr.length() + "/" + total
                            + "），其余设备上线后自动补推";
                    appendLog("🔑 " + pwResetStatus);
                }
            }
            broadcastUpdate();
        } catch (Exception ignored) {}
    }

    /** Lagging tablet (older pwEpoch) reported: re-push the reset. */
    private final java.util.Map<String, Long> pwResetPushAt =
            new java.util.HashMap<String, Long>();

    private void maybePushPwReset(JSONObject obj, String deviceId) {
        try {
            if (obj.optInt("pwEpoch", 0) >= Config.pwEpoch(this)) return;
            String json = Config.pendingPwReset(this);
            if (json == null) return;
            long now = System.currentTimeMillis();
            Long last = pwResetPushAt.get(deviceId);
            if (last != null && now - last < 30000) return;
            pwResetPushAt.put(deviceId, now);
            JSONObject p = new JSONObject(json);
            if (!p.optBoolean("switchedOwn", false)) return;
            sendPwResetCommands(this, p, true);
        } catch (Exception ignored) {}
    }

    // ---------- role switching （切换监控端/被监控端， v1.10) ----------

    /**
     * Switch this device between 监控端 (control) and 被监控端
     * (controlled) without re-pairing: family code, password, deviceId,
     * device name, blacklist, registry and screenshots are preserved.
     * Caller (MainActivity) has already verified the password and shown
     * the consequences dialog. Works online or offline: a
     * controlled->control switch persists a role_changed alert that is
     * delivered (QoS 1) now or on the next connection, so other control
     * ends learn why this device stopped reporting instead of seeing a
     * mysterious offline.
     */
    static void switchRole(Context ctx, String newRole, String newDeviceName) {
        GuardService s = instance;
        if (s == null) {
            // Service not running: persist everything, then start it; the
            // fresh service connects under the new role and flushes the
            // persisted alert / publishes state on connect.
            if (!Config.isControl(ctx) && Config.ROLE_CONTROL.equals(newRole)) {
                persistRoleChangedAlert(ctx);
            }
            Config.setRole(ctx, newRole, newDeviceName);
            if (Config.ROLE_CONTROL.equals(newRole)) Config.endMaintenance(ctx);
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        s.applyRoleSwitch(newRole, newDeviceName);
    }

    /** Build + persist the role_changed alert JSON; returns its ts. */
    private static long persistRoleChangedAlert(Context ctx) {
        long ts = System.currentTimeMillis();
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "role_changed");
            obj.put("newRole", Config.ROLE_CONTROL);
            obj.put("deviceId", Config.deviceId(ctx));
            obj.put("deviceName", Config.deviceName(ctx));
            obj.put("device", Config.deviceName(ctx));
            obj.put("opPinVersion", Config.opPinVersion(ctx));
            obj.put("opPinOrigin", Config.opPinOrigin(ctx));
            obj.put("opPinEnabled", Config.opPinEnabled(ctx));
            obj.put("commModeVersion", Config.commModeVersion(ctx));
            obj.put("commModeOrigin", Config.commModeOrigin(ctx));
            obj.put("commMode", Config.transportMode(ctx));
            obj.put("ts", ts);
            Config.prefs(ctx).edit()
                    .putString("pending_role_alert", obj.toString())
                    .putLong("pending_role_alert_ts", ts)
                    .apply();
        } catch (Exception ignored) {}
        return ts;
    }

    /**
     * Queue the persisted role_changed alert if it has not been queued in
     * this process yet. It is cleared from prefs once the writer gets a
     * broker PUBACK (see deliver); receivers dedupe by ts, so a resend
     * after process death is harmless.
     */
    private void flushPendingRoleAlert() {
        String json = Config.prefs(this).getString("pending_role_alert", null);
        if (json == null || json.length() == 0) return;
        long ts = Config.prefs(this).getLong("pending_role_alert_ts", 0);
        if (ts == roleAlertQueuedTs) return; // already queued/delivering
        roleAlertQueuedTs = ts;
        publishEncrypted(Config.stateTopic(this), json, "role",
                String.valueOf(ts));
    }

    private void applyRoleSwitch(String newRole, String newDeviceName) {
        boolean wasControl = Config.isControl(this);
        boolean toControl = Config.ROLE_CONTROL.equals(newRole);
        if (wasControl == toControl) {
            // Same role (e.g. only renaming): just persist + refresh UI.
            Config.setRole(this, newRole, newDeviceName);
            broadcastUpdate();
            return;
        }
        roleGeneration++;

        // 1) Controlled -> control: announce before flipping, persisted
        //    so it survives offline/process death. Queued below after the
        //    queue cleanup so the cleanup cannot drop it.
        long alertTs = 0;
        if (!wasControl && toControl) {
            alertTs = persistRoleChangedAlert(this);
        }

        // 2) Drop stale role-specific work: queued state/commands/
        //    screenshot chunks from the old role must not leak into the
        //    new one. A queued role_changed alert is kept.
        java.util.Iterator<Outbound> it = outQueue.iterator();
        while (it.hasNext()) {
            Outbound q = it.next();
            if (!"role".equals(q.kind)) it.remove();
        }
        synchronized (pendingCommands) { pendingCommands.clear(); }
        synchronized (pendingStaticCommands) { pendingStaticCommands.clear(); }
        clearScreenshotState();
        queuedMessage = null;
        queuedMessageRequester = "";
        showingMessageId = "";
        showingMessageRequester = "";
        showingMessageSender = "";
        showingMessageAt = 0;
        pendingMessages.clear();
        lastMessageStatus = "";
        cancelMessageNotification();
        pendingTamper = false;
        pendingTamperNote = "";
        currentPackage = "";
        currentLabel = "";
        currentSince = 0;
        inRecents = false;
        lastVisibleSignature = "";
        lastHeartbeat = 0;
        lastAlertPkg = "";

        // 3) Flip the role (preserves pairing/settings), then queue the
        //    announcement. Writer holds it while offline; QoS 1 confirms.
        Config.setRole(this, newRole, newDeviceName);
        if (toControl) {
            Config.endMaintenance(this);
            if (alertTs > 0) flushPendingRoleAlert();
            appendLog("🔄 本机已切换为监控端，不再上报；"
                    + (anyTransportConnected() ? "已通知其他监控端"
                            : "当前离线，联网后会通知其他监控端"));
        } else {
            // Maintenance (started by the password check) stays active so
            // the parent can immediately open settings for the permission
            // checklist; anti-tamper re-arms when it expires.
            appendLog("🔄 本机已切换为被监控端「" + Config.deviceName(this)
                    + "」，开始上报");
        }

        // 4) Force a reconnect so the subscription swaps state<->cmd
        //    topic. connectLoop re-reads the role on every connect; the
        //    generation check stops an in-flight old-role connect from
        //    assigning itself. On connect, control asks tablets to
        //    report_now; controlled publishes state immediately, so
        //    other control ends discover it right away.
        MqttClient old = mqtt;
        mqtt = null;
        mqttConnected = false;
        connectedSince = 0;
        currentBroker = "";
        if (old != null) {
            try { old.disconnect(); } catch (Exception ignored) {}
        }
        backoffSec = 2;
        connectLoop();
        // LAN links survive the switch (bidirectional); re-beacon at
        // once so peers learn the new role, and connect to any
        // controlled peers we are not linked to yet.
        sendBeaconNow();
        maybeConnectAllPeers();
        // 操作密码 record survives the switch; re-exchange so this
        // device converges with the family in its new role too.
        exchangeOpPinSync();

        // 5) Foreground notification text follows the new role.
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildGuardNotification());
        } catch (Exception ignored) {}
        broadcastUpdate();
    }

    /** Clear all pending/cached screenshot state (role switch). */
    private void clearScreenshotState() {
        shotPendingRequestId = "";
        shotPendingDeviceId = "";
        shotPendingDeviceName = "";
        shotPendingSince = 0;
        shotReceivedChunks = 0;
        shotTotalChunks = 0;
        shotStage = "";
        shotResendRounds = 0;
        shotInProgressRequestId = "";
        shotCacheRequestId = "";
        shotCacheB64 = null;
        shotTransport = "";
        shotCacheAt = 0;
        synchronized (shotBuffers) { shotBuffers.clear(); }
    }

    // ---------- screenshot: control-end entry points ----------

    /** App-private file holding the latest screenshot for a device. */
    static File screenshotFile(Context ctx, String deviceId) {
        String safe = deviceId == null ? "unknown"
                : deviceId.replaceAll("[^A-Za-z0-9_-]", "_");
        File dir = new File(ctx.getFilesDir(), "screenshots");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, safe + ".jpg");
    }

    /** Capture time of the stored latest screenshot (0 = none). */
    static long latestScreenshotTs(Context ctx, String deviceId) {
        return Config.prefs(ctx).getLong("shot_ts_" + deviceId, 0);
    }

    private static volatile long lastShotCleanupAt;

    /**
     * Delete expired patrol screenshots per the retention setting
     * (control end). Only the latest per device is ever stored;
     * "1h" (default) and leftover "view_once" files expire 1 hour
     * after capture, "keep" never auto-expires. Returns count deleted.
     */
    static int cleanupExpiredScreenshots(Context ctx) {
        lastShotCleanupAt = System.currentTimeMillis();
        if (Config.SHOT_KEEP_LATEST.equals(Config.screenshotRetention(ctx))) {
            return 0;
        }
        int deleted = 0;
        try {
            File dir = new File(ctx.getFilesDir(), "screenshots");
            File[] files = dir.listFiles();
            if (files == null) return 0;
            long now = System.currentTimeMillis();
            for (File f : files) {
                String name = f.getName();
                if (!name.endsWith(".jpg")) continue;
                String deviceId = name.substring(0, name.length() - 4);
                long ts = latestScreenshotTs(ctx, deviceId);
                if (ts == 0) ts = f.lastModified();
                if (now - ts > 3600000L) {
                    deleteStoredScreenshot(ctx, deviceId);
                    deleted++;
                }
            }
        } catch (Exception ignored) {}
        if (deleted > 0) {
            GuardService svc = instance;
            if (svc != null) svc.broadcastUpdate();
        }
        return deleted;
    }

    /** Remove a device's stored screenshot (e.g. device deleted). */
    static void deleteStoredScreenshot(Context ctx, String deviceId) {
        try { screenshotFile(ctx, deviceId).delete(); } catch (Exception ignored) {}
        Config.prefs(ctx).edit()
                .remove("shot_ts_" + deviceId)
                .remove("shot_name_" + deviceId)
                .apply();
    }

    static boolean screenshotPending() {
        return shotPendingRequestId.length() > 0;
    }

    /**
     * Control end: request a screenshot from one selected tablet.
     * Returns false if a request is already pending.
     */
    static boolean requestScreenshot(Context ctx, String deviceId, String deviceName) {
        if (screenshotPending()) return false;
        String requestId = UUID.randomUUID().toString();
        shotPendingRequestId = requestId;
        shotPendingDeviceId = deviceId;
        shotPendingDeviceName = deviceName;
        shotPendingSince = System.currentTimeMillis();
        shotReceivedChunks = 0;
        shotTotalChunks = 0;
        shotLastChunkAt = shotPendingSince;
        shotLastError = "";
        shotStage = "sent";
        shotTransport = "";
        shotResendRounds = 0;
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("action", "screenshot");
            cmd.put("targetDeviceId", deviceId);
            cmd.put("requestId", requestId);
            cmd.put("ts", shotPendingSince);
            sendCommand(ctx, cmd);
        } catch (Exception e) {
            shotPendingRequestId = "";
            shotStage = "";
            shotLastError = "截图命令发送失败：" + e.getMessage();
            return false;
        }
        appendLog(ctx, "【" + deviceName + "】📸 截图巡查请求已发，等待设备确认");
        // Schedule stage checks on the main looper directly: they must run
        // even if the service instance is recreated meanwhile.
        final Context appCtx = ctx.getApplicationContext();
        Handler h = new Handler(Looper.getMainLooper());
        long[] checks = {12000L, 25000L, 40000L, 60000L, 80000L};
        for (final long delay : checks) {
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    checkScreenshotProgress(appCtx, requestId);
                }
            }, delay);
        }
        h.postDelayed(new Runnable() {
            @Override public void run() { checkScreenshotTimeout(appCtx); }
        }, SCREENSHOT_TIMEOUT_MS + 500);
        GuardService s = instance;
        if (s != null) s.broadcastUpdate();
        return true;
    }

    /**
     * Control end: send a warning message to one selected tablet.
     * Returns null on success, else a user-facing error (rate limit /
     * empty text). The command expires 5 minutes after sending: the
     * writer drops it instead of delivering a stale warning, and the
     * pending tracker reports 未送达/已过期 if no ack arrives.
     */
    static String requestShowMessage(Context ctx, String deviceId,
                                     String deviceName, String text,
                                     boolean vibrate, boolean sound) {
        if (text == null || text.trim().length() == 0) {
            return "提醒内容不能为空";
        }
        String trimmed = text.trim();
        if (trimmed.length() > 200) trimmed = trimmed.substring(0, 200);
        long now = System.currentTimeMillis();
        Long last = lastMessageSentAt.get(deviceId);
        if (last != null && now - last < MESSAGE_RATE_MS) {
            return "发得太频繁了，等几秒再发（每台设备 5 秒一条）";
        }
        lastMessageSentAt.put(deviceId, now);
        final String requestId = UUID.randomUUID().toString();
        PendingMessage pm = new PendingMessage();
        pm.requestId = requestId;
        pm.deviceId = deviceId;
        pm.deviceName = deviceName;
        pm.text = trimmed;
        pm.sentAt = now;
        pendingMessages.put(requestId, pm);
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("action", "show_message");
            cmd.put("targetDeviceId", deviceId);
            cmd.put("requestId", requestId);
            cmd.put("text", trimmed);
            // 家长自称 is per-device (v2.5.2, not synced): this
            // device's own word rides in the command as senderTitle
            // and the tablet shows 来自{senderTitle}的提醒.
            cmd.put("senderTitle", Config.parentName(ctx));
            cmd.put("vibrate", vibrate);
            cmd.put("sound", sound);
            cmd.put("ts", now);
            cmd.put("expiresAt", now + MESSAGE_EXPIRY_MS);
            // kind "message": writer drops it once expired (see deliver).
            GuardService svc = instance;
            if (svc != null) {
                svc.publishEncrypted(Config.cmdTopic(ctx), cmd.toString(),
                        "message", requestId);
            } else {
                sendCommand(ctx, cmd);
            }
        } catch (Exception e) {
            pendingMessages.remove(requestId);
            return "提醒发送失败：" + e.getMessage();
        }
        lastMessageStatus = "💬 提醒已发给「" + deviceName
                + "」，等待显示…";
        appendLog(ctx, "【" + deviceName + "】💬 "
                + Config.parentName(ctx) + "发提醒：" + trimmed);
        final Context appCtx = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                checkMessageExpiry(appCtx, requestId);
            }
        }, MESSAGE_EXPIRY_MS + 2000L);
        GuardService svc = instance;
        if (svc != null) svc.broadcastUpdate();
        return null;
    }

    /** No displayed-ack within the expiry window: 未送达/已过期. */
    private static void checkMessageExpiry(final Context ctx,
                                           final String requestId) {
        PendingMessage pm = pendingMessages.get(requestId);
        if (pm == null) return;
        if (pm.displayedAt > 0) {
            // Displayed but never confirmed: the tablet's 60s timeout
            // ack should have arrived; give it slack, then close out.
            if (System.currentTimeMillis() - pm.displayedAt < 90000L) {
                new Handler(Looper.getMainLooper()).postDelayed(
                        new Runnable() {
                            @Override public void run() {
                                checkMessageExpiry(ctx, requestId);
                            }
                        }, 30000L);
                return;
            }
            pendingMessages.remove(requestId);
            lastMessageStatus = "💬「" + pm.deviceName
                    + "」提醒已显示，但超时未确认";
            appendLog(ctx, "【" + pm.deviceName
                    + "】💬 提醒已显示，超时未确认：" + pm.text);
        } else {
            pendingMessages.remove(requestId);
            lastMessageStatus = "💬「" + pm.deviceName
                    + "」提醒未送达（5 分钟内设备未确认，已过期）";
            appendLog(ctx, "【" + pm.deviceName
                    + "】💬 提醒未送达/已过期（设备离线或未升级）："
                    + pm.text);
        }
        GuardService svc = instance;
        if (svc != null) svc.broadcastUpdate();
    }

    /**
     * Periodic progress check while a screenshot is pending: request
     * resend of missing chunks (tablet caches them ~240s), or re-send the
     * command if the tablet never confirmed receipt.
     */
    static void checkScreenshotProgress(Context ctx, String requestId) {
        if (!requestId.equals(shotPendingRequestId)) return;
        // Bigger (clearer) screenshots are ~30 paced chunks: while chunks
        // are still arriving, "missing" ones are just in flight — asking
        // for resends then only clogs the channel with duplicates.
        if (shotReceivedChunks > 0
                && System.currentTimeMillis() - shotLastChunkAt < 6000) {
            return;
        }
        GuardService s = instance;
        try {
            if (shotTotalChunks > 0 && shotReceivedChunks < shotTotalChunks
                    && s != null) {
                java.util.List<Integer> missing = new ArrayList<Integer>();
                synchronized (s.shotBuffers) {
                    ShotChunks buf = s.shotBuffers.get(requestId);
                    if (buf != null && buf.parts != null) {
                        for (int i = 0; i < buf.parts.length; i++) {
                            if (buf.parts[i] == null) missing.add(i);
                        }
                    }
                }
                if (!missing.isEmpty()) {
                    shotResendRounds++;
                    JSONObject cmd = new JSONObject();
                    cmd.put("action", "screenshot_resend");
                    cmd.put("targetDeviceId", shotPendingDeviceId);
                    cmd.put("requestId", requestId);
                    cmd.put("missing", new JSONArray(missing));
                    cmd.put("total", shotTotalChunks);
                    cmd.put("ts", System.currentTimeMillis());
                    sendCommand(ctx, cmd);
                    appendLog(ctx, "【" + shotPendingDeviceName
                            + "】📸 已收到 " + shotReceivedChunks + "/"
                            + shotTotalChunks + " 片，请求补发缺失的 "
                            + missing.size() + " 片");
                }
            } else if ("started".equals(shotStage) && shotReceivedChunks == 0) {
                shotResendRounds++;
                JSONObject cmd = new JSONObject();
                cmd.put("action", "screenshot_resend");
                cmd.put("targetDeviceId", shotPendingDeviceId);
                cmd.put("requestId", requestId);
                cmd.put("all", true);
                cmd.put("ts", System.currentTimeMillis());
                sendCommand(ctx, cmd);
                appendLog(ctx, "【" + shotPendingDeviceName
                        + "】📸 设备已确认截取但分片未到，请求整图补发");
            } else if ("sent".equals(shotStage)) {
                // No confirmation yet: re-send (tablet dedupes by requestId).
                shotResendRounds++;
                JSONObject cmd = new JSONObject();
                cmd.put("action", "screenshot");
                cmd.put("targetDeviceId", shotPendingDeviceId);
                cmd.put("requestId", requestId);
                cmd.put("ts", System.currentTimeMillis());
                sendCommand(ctx, cmd);
                appendLog(ctx, "【" + shotPendingDeviceName
                        + "】📸 设备尚未确认收到截图命令，重新发送");
            }
        } catch (Exception ignored) {}
        if (s != null) s.broadcastUpdate();
    }

    /** Fail the pending request if it has exceeded the timeout. */
    static void checkScreenshotTimeout(Context ctx) {
        if (!screenshotPending()) return;
        if (System.currentTimeMillis() - shotPendingSince < SCREENSHOT_TIMEOUT_MS) {
            return;
        }
        String name = shotPendingDeviceName;
        String requestId = shotPendingRequestId;
        int received = shotReceivedChunks;
        int total = shotTotalChunks;
        String stage = shotStage;
        shotPendingRequestId = "";
        shotReceivedChunks = 0;
        shotTotalChunks = 0;
        shotStage = "";
        if (total > 0) {
            shotLastError = "截图超时：只收到 " + received + "/" + total
                    + " 片（已请求补发 " + shotResendRounds
                    + " 次仍不全），网络丢包较严重，请重试";
        } else if ("started".equals(stage)) {
            shotLastError = "截图超时：设备已收到命令并开始截取，但图片分片"
                    + "一片都没传回来，请看设备状态卡的“最近截图巡查”";
        } else {
            shotLastError = "截图超时：设备一直没有确认收到命令（收到 0 片），"
                    + "请确认设备在线、已升级到同一版本后重试";
        }
        GuardService s = instance;
        if (s != null) {
            synchronized (s.shotBuffers) { s.shotBuffers.remove(requestId); }
        }
        appendLog(ctx, "【" + name + "】📸 截图巡查失败：超时（收到 "
                + received + "/" + total + " 片，阶段 " + stage + "）");
        if (s != null) s.broadcastUpdate();
    }

    // ---------- lifecycle ----------

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        serviceStartAt = System.currentTimeMillis();
        Config.ensureOpPinVersion(this);
        createChannels();
        startForeground(NOTIF_ID, buildGuardNotification());
        scheduleWatchdog();
        synchronized (pendingStaticCommands) {
            synchronized (pendingCommands) {
                pendingCommands.addAll(pendingStaticCommands);
            }
            pendingStaticCommands.clear();
        }
        startWriter();
        flushCommands();
        flushPendingBlacklistSyncs();
        if (!Config.TRANSPORT_INTERNET.equals(Config.transportMode(this))) {
            startLan();
        }
        connectLoop();
        registerNetworkCallback();
        registerPackageReceiver();
        handler.post(pollRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (instance == null) instance = this;
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Swiping the app away in recents must not end protection
        // (v2.5.3): service is stopWithTask=false + START_STICKY,
        // and we arm a 1-minute watchdog revival as backstop.
        // Parent stopping the service with password clears
        // service_enabled first, so that path stays stopped.
        if (Config.isConfigured(this) && Config.serviceEnabled(this)) {
            scheduleWatchdogOnce(60000);
            appendLog("应用任务被划掉，监控服务继续运行并已安排自检恢复");
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        handler.removeCallbacks(pollRunnable);
        handler.removeCallbacks(forceReconnectRunnable);
        unregisterNetworkCallback();
        if (packageReceiver != null) {
            try { unregisterReceiver(packageReceiver); } catch (Exception ignored) {}
            packageReceiver = null;
        }
        if (writerThread != null) writerThread.interrupt();
        stopLan();
        if (mqtt != null) mqtt.disconnect();
        if (instance == this) instance = null;
        mqttConnected = false;
        connectedSince = 0;
        currentBroker = "";
        // If we were killed (not stopped by the parent with password,
        // which clears service_enabled first), arrange a revival.
        if (Config.isConfigured(this) && Config.serviceEnabled(this)) {
            scheduleWatchdogOnce(5000);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannels() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel guard = new NotificationChannel(
                CH_GUARD, "监控服务（后台运行）", NotificationManager.IMPORTANCE_LOW);
        guard.setDescription("负责上报正在使用的应用、接收远程关闭/拉黑命令；停止后不再上报");
        nm.createNotificationChannel(guard);
        NotificationChannel alert = new NotificationChannel(
                CH_ALERT, "黑名单提醒", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("被控制端打开黑名单应用时提醒");
        nm.createNotificationChannel(alert);
    }

    private Notification buildGuardNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String roleText = Config.isControl(this) ? "监控端" : "被监控端";
        return new Notification.Builder(this, CH_GUARD)
                .setContentTitle("监控服务运行中（" + roleText + "）")
                .setContentText(Config.isControl(this)
                        ? "正在接收设备状态，黑名单打开时会提醒"
                        : "正在上报当前应用，请勿强制停止")
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    // ---------- watchdog ----------

    private PendingIntent watchdogIntent() {
        Intent i = new Intent(this, WatchdogReceiver.class);
        return PendingIntent.getBroadcast(this, 77, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void scheduleWatchdog() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            am.setRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 60000, 60000, watchdogIntent());
        } catch (Exception ignored) {}
    }

    private void scheduleWatchdogOnce(long delayMs) {
        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + delayMs, watchdogIntent());
        } catch (Exception ignored) {}
    }

    // ---------- MQTT connection management ----------

    private void connectLoop() {
        if (connectThread != null && connectThread.isAlive()) return;
        connectThread = new Thread(new Runnable() {
            @Override public void run() {
                while (!destroyed) {
                    if (Config.TRANSPORT_LAN.equals(
                            Config.transportMode(GuardService.this))) {
                        // 仅局域网： never touch the internet relay.
                        if (mqtt != null) {
                            try { mqtt.disconnect(); } catch (Exception ignored) {}
                            mqtt = null;
                        }
                        mqttConnected = false;
                        connectedSince = 0;
                        currentBroker = "";
                        sleepQuiet(2000);
                        continue;
                    }
                    if (mqtt != null && mqtt.isConnected()) {
                        sleepQuiet(2000);
                        continue;
                    }
                    // Deterministic broker order EVERY cycle: always try
                    // the primary first, fall back only if that connect
                    // fails. (Alternating brokers per reconnect could put
                    // phone and Pad on different public brokers, where
                    // they never see each other.)
                    boolean connected = false;
                    final int generation = roleGeneration;
                    // Custom self-hosted broker first (if set), then the
                    // public defaults as fallback. Deterministic order
                    // every cycle, same on all devices with same settings.
                    List<String[]> brokerList = new ArrayList<String[]>();
                    String customHost = Config.customMqttHost(GuardService.this);
                    if (customHost.length() > 0) {
                        brokerList.add(new String[]{customHost,
                                String.valueOf(Config.customMqttPort(
                                        GuardService.this))});
                    }
                    for (String h : BROKERS) {
                        if (!h.equals(customHost)) {
                            brokerList.add(new String[]{h, "1883"});
                        }
                    }
                    for (final String[] broker : brokerList) {
                        final String host = broker[0];
                        final int port = Integer.parseInt(broker[1]);
                        if (destroyed) break;
                        if (generation != roleGeneration) break; // role switched
                        try {
                            final MqttClient[] ref = new MqttClient[1];
                            final boolean[] announced = new boolean[1];
                            MqttClient client = new MqttClient(host, port,
                                    new MqttClient.Listener() {
                                @Override public void onMessage(String topic, String payload) {
                                    handleIncoming(topic, payload);
                                }
                                @Override public void onDisconnected(String reason) {
                                    if (mqtt != ref[0]) return; // stale client
                                    mqttConnected = false;
                                    connectedSince = 0;
                                    currentBroker = "";
                                    if (announced[0] && Config.isControl(GuardService.this)) {
                                        appendLog("🔌 控制端连接已断开，自动重连中");
                                    }
                                    broadcastUpdate();
                                }
                            });
                            ref[0] = client;
                            client.connect();
                            if (generation != roleGeneration) {
                                // Role switched mid-connect: this client
                                // would subscribe the old role's topic.
                                try { client.disconnect(); } catch (Exception ignored) {}
                                break;
                            }
                            String subTopic = Config.isControl(GuardService.this)
                                    ? Config.stateTopic(GuardService.this)
                                    : Config.cmdTopic(GuardService.this);
                            client.subscribe(subTopic);
                            // 操作密码 sync: all roles subscribe.
                            client.subscribe(Config.syncTopic(
                                    GuardService.this));
                            mqtt = client;
                            mqttConnected = true;
                            connectedSince = System.currentTimeMillis();
                            currentBroker = host;
                            announced[0] = true;
                            backoffSec = 2;
                            connected = true;
                            if (Config.isControl(GuardService.this)) {
                                appendLog("🔌 互联网中转已连接 " + host
                                        + "（局域网直连优先，中转兜底）");
                            }
                            broadcastUpdate();
                            flushCommands();
                            flushPendingBlacklistSyncs();
                            // Deliver a persisted role_changed alert from
                            // an offline switch before any new state, so
                            // receivers see events in switch order.
                            flushPendingRoleAlert();
                            exchangeOpPinSync();
                            exchangeCommModeSync();
                            exchangePresetsSync();
                            if (!Config.isControl(GuardService.this)) {
                                publishState("state");
                                flushTamper();
                            } else {
                                // Fresh connection: ask tablets to report
                                // immediately instead of waiting for the
                                // next heartbeat/change.
                                requestReportNow(GuardService.this);
                            }
                            break;
                        } catch (Exception e) {
                            lastPublishError = "连接 " + host + " 失败："
                                    + e.getClass().getSimpleName();
                            mqttConnected = false;
                            connectedSince = 0;
                            currentBroker = "";
                            broadcastUpdate();
                            // fall through to the fallback broker
                        }
                    }
                    if (!connected) {
                        sleepQuiet(backoffSec * 1000L);
                        backoffSec = Math.min(backoffSec * 2, 30);
                    }
                }
            }
        }, "mqtt-connect");
        connectThread.setDaemon(true);
        connectThread.start();
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    // ---------- outbound writer (never publish on the main thread) ----------

    private void startWriter() {
        if (writerThread != null && writerThread.isAlive()) return;
        writerThread = new Thread(new Runnable() {
            @Override public void run() {
                while (!destroyed) {
                    Outbound o;
                    try {
                        o = outQueue.take();
                    } catch (InterruptedException e) {
                        break;
                    }
                    if ("screenshot".equals(o.kind)) {
                        // Screenshot chunks are must-not-drop and keep their
                        // per-request order, but a burst of them must not
                        // starve heartbeat/state: slip one queued state
                        // message in before each chunk.
                        Outbound state = pollFirstDroppable();
                        if (state != null) deliver(state);
                    }
                    int result = deliver(o);
                    if ("screenshot".equals(o.kind) && result == 1) {
                        // Pace MQTT chunks: public brokers drop/disconnect
                        // on unpaced bursts (the v1.8 timeout cause).
                        // LAN chunks (result 2) need no pacing.
                        sleepQuiet(150);
                    }
                }
            }
        }, "mqtt-writer");
        writerThread.setDaemon(true);
        writerThread.start();
    }

    /** Remove and return the first queued droppable (state) message, if any. */
    private Outbound pollFirstDroppable() {
        java.util.Iterator<Outbound> it = outQueue.iterator();
        while (it.hasNext()) {
            Outbound q = it.next();
            if (q.droppable()) {
                it.remove();
                return q;
            }
        }
        return null;
    }

    /**
     * Deliver one queued message (writer thread only), LAN-first:
     * if a direct LAN link to the recipient peer(s) is up, send there
     * (important messages wait for the peer's app-level ack); MQTT
     * internet relay is the fallback, and also carries broadcast
     * messages to known peers that are not on the LAN. Message ids
     * dedupe anything that arrives via both paths.
     * Returns 2 = LAN, 1 = MQTT, 0 = dropped, -1 = requeued.
     */
    private int deliver(Outbound o) {
        // 操作密码 sync is versioned state, not a one-shot command:
        // a copy that cannot go out now is dropped, because the
        // connect/link exchange re-pushes a fresh copy on return
        // (and a >4min-old copy would fail anti-replay anyway).
        // It must never block the writer queue while offline.
        boolean opPinSync = "op_pin_sync".equals(o.kind)
                || "op_pin_sync_request".equals(o.kind)
                || "comm_mode_sync".equals(o.kind)
                || "comm_mode_sync_request".equals(o.kind)
                || "presets_sync".equals(o.kind)
                || "presets_sync_request".equals(o.kind);
        if (opPinSync && System.currentTimeMillis() - o.createdAt
                > 4 * 60 * 1000L) {
            return 0;
        }
        if ("message".equals(o.kind) && isExpiredMessage(o)) {
            // Stale warning: never pop it late. Tell the parent.
            onMessageExpiredInQueue(o.refId);
            broadcastUpdate();
            return 0;
        }
        String mode = Config.transportMode(this);
        boolean lanOnly = Config.TRANSPORT_LAN.equals(mode);
        boolean internetOnly = Config.TRANSPORT_INTERNET.equals(mode);
        byte[] key = o.keyOverride != null ? o.keyOverride
                : Config.commKey(this);
        if (key == null) {
            lastPublishError = "通信密钥未就绪";
            return 0;
        }
        String encrypted = null;
        boolean lanDelivered = false;
        boolean broadcastIncomplete = false;

        if (!internetOnly) {
            List<LanPeer> recipients = lanRecipients(o);
            broadcastIncomplete = hasUnlinkedKnownPeer(o, recipients);
            if (!recipients.isEmpty()) {
                try {
                    encrypted = Crypto.encryptToBase64(key, o.json);
                } catch (Exception e) {
                    lastPublishError = "加密失败：" + e.getClass().getSimpleName();
                    return 0;
                }
                lanDelivered = sendLan(o, recipients, encrypted);
                if (lanDelivered) {
                    lastPublishOkAt = System.currentTimeMillis();
                    lastPublishError = "";
                    if (!broadcastIncomplete || lanOnly || o.droppable()) {
                        clearRoleAlertIfDelivered(o);
                        broadcastUpdate();
                        return 2;
                    }
                    // Broadcast also owes unlinked known peers a copy via
                    // MQTT below; dedupe protects LAN recipients.
                } else if (lanOnly) {
                    return lanRetryOrDrop(o, "局域网直连发送失败");
                }
                // else fall through to MQTT fallback
            } else if (lanOnly) {
                if (opPinSync) return 0; // re-exchanged on link-up
                if (o.droppable()) {
                    lastPublishError = "仅局域网：暂无直连设备，状态上报已跳过";
                    return 0;
                }
                if (isStaleScreenshotChunk(o)
                        || System.currentTimeMillis() - o.createdAt > 300000L) {
                    return dropUndeliverable(o, "仅局域网：长时间无直连设备");
                }
                // Hold at head until a peer appears on the LAN.
                outQueue.offerFirst(o);
                sleepQuiet(500);
                return -1;
            }
        }

        // ---- MQTT internet relay path ----
        MqttClient client = mqtt;
        if (client == null || !client.isConnected()) {
            if (lanDelivered) {
                // LAN copy reached linked peers; the MQTT copy for
                // unlinked known peers can wait for reconnect, but do
                // not block the writer forever behind it.
                if (o.attempts < 3) {
                    o.attempts++;
                    outQueue.offerFirst(o);
                    sleepQuiet(1000);
                    return -1;
                }
                clearRoleAlertIfDelivered(o);
                broadcastUpdate();
                return 2;
            }
            if (opPinSync) return 0; // re-exchanged on reconnect
            if (o.droppable()) {
                lastPublishError = "未连接，状态上报已跳过（重连后自动上报）";
                return 0;
            }
            if (isStaleScreenshotChunk(o)) {
                lastPublishError = "截图分片已过期未发出，已丢弃";
                return 0;
            }
            outQueue.offerFirst(o);
            sleepQuiet(500);
            return -1;
        }
        try {
            if (encrypted == null) encrypted = Crypto.encryptToBase64(key, o.json);
            // QoS 1 for everything except state: publish() blocks this
            // writer thread until the broker PUBACKs (8s cap).
            client.publish(o.topic, encrypted, o.qos());
            clearRoleAlertIfDelivered(o);
            lastPublishOkAt = System.currentTimeMillis();
            lastPublishError = "";
            broadcastUpdate();
            return 1;
        } catch (Exception e) {
            lastPublishError = "上报失败：" + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? " " + e.getMessage() : "");
            mqttConnected = false;
            connectedSince = 0;
            currentBroker = "";
            try { client.disconnect(); } catch (Exception ignored) {}
            broadcastUpdate();
            if (lanDelivered && o.attempts >= 3) {
                clearRoleAlertIfDelivered(o);
                return 2;
            }
            if (!o.droppable() && o.attempts < 3) {
                o.attempts++;
                outQueue.offerFirst(o);
                sleepQuiet(1000);
                return -1;
            }
            if (lanDelivered) {
                clearRoleAlertIfDelivered(o);
                return 2;
            }
            return dropUndeliverable(o, "网络问题");
        }
    }

    /** show_message past its 5-minute expiry (checked in the writer
     *  so an offline-queued warning is dropped, not delivered late). */
    private boolean isExpiredMessage(Outbound o) {
        long expiresAt = o.createdAt + MESSAGE_EXPIRY_MS;
        try {
            long exp = new JSONObject(o.json).optLong("expiresAt", 0);
            if (exp > 0) expiresAt = exp;
        } catch (Exception ignored) {}
        return System.currentTimeMillis() > expiresAt;
    }

    private void onMessageExpiredInQueue(String requestId) {
        PendingMessage pm = pendingMessages.remove(requestId);
        if (pm != null) {
            lastMessageStatus = "💬「" + pm.deviceName
                    + "」提醒未送达（5 分钟内未连上设备，已过期）";
            appendLog("【" + pm.deviceName
                    + "】💬 提醒未送达/已过期（离线排队超时）："
                    + pm.text);
        }
    }

    private boolean isStaleScreenshotChunk(Outbound o) {
        return "screenshot".equals(o.kind)
                && o.refId.equals(shotCacheRequestId)
                && System.currentTimeMillis() - shotCacheAt > 240000L;
    }

    /** LAN send failed in lan-only mode: retry a few times, then drop. */
    private int lanRetryOrDrop(Outbound o, String why) {
        lastPublishError = why;
        if (!o.droppable() && o.attempts < 3) {
            o.attempts++;
            outQueue.offerFirst(o);
            sleepQuiet(1000);
            return -1;
        }
        return dropUndeliverable(o, why);
    }

    /** Final drop: unblock the queue, report screenshot failure once. */
    private int dropUndeliverable(Outbound o, String why) {
        if ("role".equals(o.kind)) {
            // Persisted alert stays; next connection queues it again.
            roleAlertQueuedTs = 0;
        }
        if ("screenshot".equals(o.kind) && o.refId.length() > 0
                && !o.refId.equals(shotSendFailReportedFor)) {
            shotSendFailReportedFor = o.refId;
            publishScreenshotFailed(o.refId,
                    "设备发送截图分片失败（" + why + "），请重试");
        }
        broadcastUpdate();
        return 0;
    }

    private void clearRoleAlertIfDelivered(Outbound o) {
        if ("role".equals(o.kind)
                && o.refId.equals(String.valueOf(Config.prefs(this)
                        .getLong("pending_role_alert_ts", 0)))) {
            Config.prefs(this).edit()
                    .remove("pending_role_alert")
                    .remove("pending_role_alert_ts")
                    .apply();
        }
    }

    private void publishEncrypted(String topic, String json) {
        publishEncrypted(topic, json, "important");
    }

    private void publishEncrypted(String topic, String json, String kind) {
        publishEncrypted(topic, json, kind, "");
    }

    private void publishEncrypted(String topic, String json, String kind,
            String refId) {
        publishEncrypted(topic, json, kind, refId, null);
    }

    private void publishEncrypted(String topic, String json, String kind,
            String refId, byte[] keyOverride) {
        // Stamp a fresh message id + sender at publish time (cached
        // screenshot chunks re-published on resend get a new id, while
        // writer retries of the same Outbound keep theirs, so a copy
        // delivered via LAN and retried via MQTT is deduped).
        String stamped = json;
        String msgId = UUID.randomUUID().toString();
        try {
            JSONObject obj = new JSONObject(json);
            obj.put("_mid", msgId);
            obj.put("_from", Config.deviceId(this));
            // Anti-replay (v2.5): send timestamp + sender version.
            // Receivers reject expired/future/duplicate messages;
            // _v lets them tell a stripped new-format message from a
            // genuinely old-version peer (legacy accepted in transition).
            obj.put("_ts", System.currentTimeMillis());
            obj.put("_v", 23);
            stamped = obj.toString();
        } catch (Exception ignored) {}
        Outbound o = new Outbound(topic, stamped, kind, refId);
        o.msgId = msgId;
        o.keyOverride = keyOverride;
        if (o.droppable()) {
            // Coalesce: only the latest state matters. Drop queued stale
            // state messages so a backed-up queue cannot delay alerts.
            java.util.Iterator<Outbound> it = outQueue.iterator();
            while (it.hasNext()) {
                Outbound q = it.next();
                if (q.droppable() && q.topic.equals(topic)) it.remove();
            }
        }
        outQueue.offerLast(o);
    }

    private void flushCommands() {
        List<String> toSend;
        synchronized (pendingCommands) {
            if (pendingCommands.isEmpty()) return;
            toSend = new ArrayList<String>(pendingCommands);
            pendingCommands.clear();
        }
        for (String cmd : toSend) {
            publishEncrypted(Config.cmdTopic(this), cmd, "command");
        }
    }

    private void handleIncoming(String topic, String payload) {
        handleIncoming(topic, payload, false, "");
    }

    // Anti-replay / anomaly state (v2.5): burst of decrypt failures
    // or invalid messages -> alert once, then rate-limit processing.
    private volatile long inboundRateLimitedUntil;
    private volatile long lastAnomalyAlertAt;

    private void recordRejectedAndMaybeAlert(String why) {
        Config.recordRejected(this);
        int recent = Config.rejectedCountSince(this, 5 * 60 * 1000L);
        if (recent > 10) {
            long now = System.currentTimeMillis();
            inboundRateLimitedUntil = now + 30000L;
            if (now - lastAnomalyAlertAt > 10 * 60 * 1000L) {
                lastAnomalyAlertAt = now;
                appendLog("🛡 安全提醒：5 分钟内收到 " + recent
                        + " 条无效/解密失败消息（" + why
                        + "），可能有人在试探密码或伪造命令，已暂时限速处理。"
                        + "请确认家庭码和密码足够强，必要时在设置里重置。");
                postAlertNotification("学伴守护安全提醒",
                        "短时间内收到多条无效消息，可能有人在试探密码/伪造命令，"
                                + "已暂时限速处理", 9200);
                if (!Config.isControl(this)) {
                    // Tell the parent phone too (throttled above).
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("type", "security_alert");
                        obj.put("note", "5 分钟内 " + recent
                                + " 条无效/解密失败消息，可能有人在试探密码或伪造命令");
                        obj.put("deviceId", Config.deviceId(this));
                        obj.put("deviceName", Config.deviceName(this));
                        obj.put("ts", now);
                        publishEncrypted(Config.stateTopic(this),
                                obj.toString(), "alert");
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private void handleIncoming(String topic, String payload,
                                boolean viaLan, String fromPeerId) {
        // Rate limit after an anomaly burst: drop silently for 30s.
        if (System.currentTimeMillis() < inboundRateLimitedUntil) return;
        try {
            // After a role switch a stale subscription/client may still
            // deliver the old role's topic briefly; only accept the topic
            // matching the current role.
            String expected = Config.isControl(this)
                    ? Config.stateTopic(this) : Config.cmdTopic(this);
            boolean syncTopic = Config.syncTopic(this).equals(topic);
            if (!syncTopic && !expected.equals(topic)) return;
            // Try current key, then the rotation fallback (password
            // reset in flight / lagging device still on the old key).
            String json = null;
            for (byte[] key : Config.commKeyCandidates(this)) {
                try {
                    json = Crypto.decryptFromBase64(key, payload);
                    break;
                } catch (Exception ignored) {}
            }
            if (json == null) {
                recordRejectedAndMaybeAlert("解密失败");
                return;
            }
            JSONObject obj;
            try {
                obj = new JSONObject(json);
            } catch (Exception e) {
                recordRejectedAndMaybeAlert("消息格式无效");
                return;
            }
            String from = obj.optString("_from", fromPeerId);
            if (from.length() > 0 && from.equals(Config.deviceId(this))) {
                return; // our own message echoed back
            }
            // ---- anti-replay (v2.5) ----
            // New-format messages carry _mid (nonce) + _ts + _v>=18.
            // Legacy peers (no _v) are accepted during transition;
            // a new-format message missing nonce/ts is treated as
            // stripped/forged and rejected.
            int senderVersion = obj.optInt("_v", 0);
            String mid = obj.optString("_mid", "");
            long msgTs = obj.optLong("_ts", 0);
            long now = System.currentTimeMillis();
            if (senderVersion >= 18 && (mid.length() == 0 || msgTs == 0)) {
                recordRejectedAndMaybeAlert("新版消息缺少防重放标记");
                return;
            }
            if (msgTs > 0) {
                if (msgTs - now > 5 * 60 * 1000L) {
                    recordRejectedAndMaybeAlert("消息时间超前过多");
                    return;
                }
                if (now - msgTs > 5 * 60 * 1000L) {
                    recordRejectedAndMaybeAlert("过期消息");
                    return;
                }
            }
            // Sensitive commands stricter: screenshot/message must be
            // fresh (their own ts), not just within the 5-min window.
            if (!Config.isControl(this)) {
                String action = obj.optString("action", "");
                // Screenshot: 2-min freshness. show_message has its
                // own 5-min expiresAt queue window (checked in
                // handleShowMessage), so it is not cut to 2 min here.
                if ("screenshot".equals(action)) {
                    long cmdTs = obj.optLong("ts", 0);
                    if (cmdTs > 0 && now - cmdTs > 2 * 60 * 1000L
                            && !"screenshot_resend".equals(action)) {
                        recordRejectedAndMaybeAlert("敏感命令已过期");
                        return;
                    }
                }
            }
            // Exactly-once across LAN + MQTT dual delivery, plus a
            // persisted nonce cache so replays after process death
            // are still caught. Duplicates are not counted as attacks.
            if (!dedupe.markIfNew(mid, now)) return;
            if (mid.length() > 0
                    && !Config.markNonceIfNew(this, mid)) {
                return;
            }
            if (syncTopic) {
                String syncType = obj.optString("type", "");
                if (syncType.startsWith("presets_sync")) {
                    handlePresetsSyncMessage(obj);
                } else if (syncType.startsWith("comm_mode_sync")) {
                    handleCommModeSyncMessage(obj);
                } else if (syncType.startsWith("rules_sync")) {
                    handleRulesSyncMessage(obj);
                } else if ("audit_entry".equals(syncType)) {
                    JSONObject entry = obj.optJSONObject("entry");
                    if (entry != null && Rules.auditAdd(this, entry)) {
                        broadcastUpdate();
                    }
                } else if ("pw_fail_alert".equals(syncType)) {
                    String who = obj.optString("deviceName", "某台设备");
                    appendLog("🔐 " + who + " 上密码连续输错 5 次，已锁定 5 分钟");
                    if (Config.isControl(this)) {
                        postAlertNotification("密码输错告警",
                                who + " 上连续输错密码 5 次，已锁定 5 分钟，请确认是不是孩子在试密码",
                                9300);
                    }
                    broadcastUpdate();
                } else {
                    handleOpPinSyncMessage(obj);
                }
            } else if (Config.isControl(this)) {
                handleStateMessage(obj);
            } else {
                handleCommand(obj, viaLan, from);
            }
        } catch (Exception ignored) {
            // Wrong family code/password or foreign traffic: ignore.
        }
    }

    // ---------- LAN transport: discovery + direct TCP links ----------
    //
    // Every device broadcasts an HMAC-authenticated UDP beacon every
    // ~3s (role, deviceId, name, TCP port; never family code/password)
    // and runs a TCP server. One direct link per device pair carries
    // the same AES-GCM encrypted JSON as MQTT, length-prefixed, with
    // app-level acks for important messages and ping/pong half-open
    // detection. Link initiator is deterministic (smaller deviceId)
    // to avoid duplicate sockets, with a fallback: if no link forms
    // within 8s of discovery the other side initiates too and the
    // duplicate is resolved in registerLanLink. AP isolation / VPN /
    // different subnets simply yield no peers -> MQTT fallback.

    /** Settings changed (mode / custom broker): restart transports. */
    static void applyTransportSettings(Context ctx) {
        GuardService s = instance;
        if (s == null) {
            try { start(ctx); } catch (Exception ignored) {}
            return;
        }
        String mode = Config.transportMode(s);
        if (Config.TRANSPORT_INTERNET.equals(mode)) {
            s.stopLan();
        } else {
            s.stopLan();
            s.startLan();
        }
        // Force MQTT reconnect so mode/custom-broker changes apply now;
        // connectLoop itself skips connecting in lan-only mode.
        MqttClient old = s.mqtt;
        s.mqtt = null;
        mqttConnected = false;
        connectedSince = 0;
        currentBroker = "";
        if (old != null) {
            try { old.disconnect(); } catch (Exception ignored) {}
        }
        s.backoffSec = 2;
        s.connectLoop();
        s.broadcastUpdate();
    }

    // ----- network recovery (Wi-Fi toggle / airplane / Wi-Fi<->mobile) -----

    private void registerNetworkCallback() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    activeNetworks.add(network);
                    networkAvailable = true;
                    scheduleForceReconnect();
                }
                @Override public void onLost(Network network) {
                    activeNetworks.remove(network);
                    if (activeNetworks.isEmpty()) {
                        // All networks gone: sockets are dead even if
                        // they look connected. Tear down now so UI
                        // shows 网络已断开 instead of stale online, and
                        // writers unblock instead of hanging.
                        networkAvailable = false;
                        tearDownTransports();
                        broadcastUpdate();
                    } else {
                        // e.g. Wi-Fi lost, mobile remains: reconnect
                        // over what is left.
                        scheduleForceReconnect();
                    }
                }
                @Override public void onLinkPropertiesChanged(
                        Network network,
                        android.net.LinkProperties linkProperties) {
                    // IP address changed on the same network: existing
                    // sockets/beacon bindings may be stale.
                    scheduleForceReconnect();
                }
            };
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                    .build();
            // Starting in airplane mode: no onLost will ever fire, so
            // seed availability from the current state.
            networkAvailable = cm.getActiveNetwork() != null;
            cm.registerNetworkCallback(request, networkCallback);
        } catch (Exception ignored) {
            // Callback unavailable: ping/stale detection still recovers.
        }
    }

    private void unregisterNetworkCallback() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm != null && networkCallback != null) {
                cm.unregisterNetworkCallback(networkCallback);
            }
        } catch (Exception ignored) {}
        networkCallback = null;
    }

    /** Debounced full reconnect after network changes settle. */
    private void scheduleForceReconnect() {
        // Registration immediately reports existing networks; the
        // transports were just started then, no need to churn.
        if (System.currentTimeMillis() - serviceStartAt < 4000) return;
        handler.removeCallbacks(forceReconnectRunnable);
        handler.postDelayed(forceReconnectRunnable, 800);
    }

    private void tearDownTransports() {
        for (LanPeer peer : lanPeers.values()) closeLanPeer(peer, null);
        MqttClient old = mqtt;
        mqtt = null;
        mqttConnected = false;
        connectedSince = 0;
        currentBroker = "";
        if (old != null) {
            try { old.disconnect(); } catch (Exception ignored) {}
        }
    }

    /**
     * Network came back / changed: rebuild BOTH transports from
     * scratch. Half-open sockets from before the toggle are the
     * classic "Wi-Fi back on but still offline forever" cause, so
     * nothing is reused: LAN server/beacon sockets restart (new IP /
     * port, re-beacon), MQTT disconnects and reconnects (re-subscribe;
     * controlled publishes state, control sends report_now — both
     * already wired into connect/register paths). Offline flags reset
     * so a stale 离线 does not linger after recovery.
     */
    private void doForceReconnect() {
        if (destroyed) return;
        long now = System.currentTimeMillis();
        if (now - lastForceReconnectAt < 3000) return;
        lastForceReconnectAt = now;
        tearDownTransports();
        if (!Config.TRANSPORT_INTERNET.equals(Config.transportMode(this))) {
            stopLan();
            startLan();
        }
        backoffSec = 2;
        connectLoop();
        // Reset stale offline marks; checkOffline's 30s grace after
        // reconnect decides afresh.
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            boolean changed = false;
            java.util.Iterator<String> keys = devices.keys();
            while (keys.hasNext()) {
                JSONObject e = devices.optJSONObject(keys.next());
                if (e != null && e.optBoolean("offline_notified", false)
                        && !e.optBoolean("role_switched", false)) {
                    e.put("offline_notified", false);
                    changed = true;
                }
            }
            if (changed) Config.setDevicesJson(this, devices.toString());
        } catch (Exception ignored) {}
        if (Config.isControl(this)) {
            appendLog("🔌 网络变化，正在重新连接（局域网+中转）");
        }
        broadcastUpdate();
    }

    static boolean anyTransportConnected() {
        if (mqttConnected) return true;
        GuardService s = instance;
        if (s == null) return false;
        for (LanPeer p : s.lanPeers.values()) {
            if (p.connected) return true;
        }
        return false;
    }

    static boolean anyLanLink() {
        GuardService s = instance;
        if (s == null) return false;
        for (LanPeer p : s.lanPeers.values()) {
            if (p.connected) return true;
        }
        return false;
    }

    static boolean lanConnectedTo(String deviceId) {
        GuardService s = instance;
        if (s == null || deviceId == null) return false;
        LanPeer p = s.lanPeers.get(deviceId);
        return p != null && p.connected;
    }

    static int lanLinkCount() {
        GuardService s = instance;
        if (s == null) return 0;
        int n = 0;
        for (LanPeer p : s.lanPeers.values()) if (p.connected) n++;
        return n;
    }

    /** Per-device transport label for UI: 局域网直连 / 互联网中转 / 未连接. */
    static String transportLabelForDevice(String deviceId) {
        if (lanConnectedTo(deviceId)) return "局域网直连";
        if (mqttConnected) return "互联网中转";
        return "未连接";
    }

    /** One-line transport status for controlled/settings UI. */
    static String lanStatusText(Context ctx) {
        int links = lanLinkCount();
        String mode = Config.transportModeLabel(ctx);
        if (links > 0) {
            return "● 局域网直连（已直连 " + links + " 台设备）· 通信方式："
                    + mode;
        }
        if (mqttConnected) {
            return "● 互联网中转（" + currentBroker + "）· 通信方式：" + mode
                    + "；同一 Wi-Fi 下会自动切换为局域网直连";
        }
        if (Config.TRANSPORT_LAN.equals(Config.transportMode(ctx))) {
            return "○ 仅局域网：尚未发现同一 Wi-Fi 下的设备，自动重试中";
        }
        return "○ 未连接/重连中，自动重连 · 通信方式：" + mode;
    }

    private void startLan() {
        final int gen = ++lanGeneration;
        // Multicast lock: some Xiaomi/Wi-Fi drivers drop broadcast
        // packets to sleeping apps without it.
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("familyguard-lan");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {}
        lanServerThread = new Thread(new Runnable() {
            @Override public void run() { lanServerLoop(gen); }
        }, "lan-server");
        lanServerThread.setDaemon(true);
        lanServerThread.start();
        lanBeaconThread = new Thread(new Runnable() {
            @Override public void run() { lanBeaconLoop(gen); }
        }, "lan-beacon");
        lanBeaconThread.setDaemon(true);
        lanBeaconThread.start();
    }

    private void stopLan() {
        lanGeneration++;
        try { if (lanServer != null) lanServer.close(); } catch (Exception ignored) {}
        try {
            if (lanBeaconSocket != null) lanBeaconSocket.close();
        } catch (Exception ignored) {}
        lanServer = null;
        lanBeaconSocket = null;
        lanServerPort = 0;
        for (LanPeer p : lanPeers.values()) closeLanPeer(p, null);
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {}
        multicastLock = null;
    }

    private void lanServerLoop(int gen) {
        ServerSocket server = null;
        try {
            server = new ServerSocket(0);
            server.setReuseAddress(true);
            lanServer = server;
            lanServerPort = server.getLocalPort();
            sendBeaconNow();
            while (!destroyed && gen == lanGeneration) {
                final Socket socket = server.accept();
                Thread t = new Thread(new Runnable() {
                    @Override public void run() { acceptLanSocket(socket, gen); }
                }, "lan-accept");
                t.setDaemon(true);
                t.start();
            }
        } catch (Exception ignored) {
            // Port/bind failure: LAN unavailable, MQTT fallback covers.
        } finally {
            try { if (server != null) server.close(); } catch (Exception ignored) {}
        }
    }

    private void acceptLanSocket(Socket socket, int gen) {
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            String frame = LanProtocol.readFrame(in);
            byte[] key = null;
            LanProtocol.Beacon hello = null;
            for (byte[] cand : Config.commKeyCandidates(this)) {
                hello = LanProtocol.parseHello(cand, frame);
                if (hello != null) { key = cand; break; }
            }
            if (hello == null || hello.deviceId.equals(Config.deviceId(this))) {
                socket.close();
                return;
            }
            LanProtocol.writeFrame(out, LanProtocol.buildHello(key,
                    Config.deviceId(this), Config.role(this),
                    Config.deviceName(this)));
            socket.setSoTimeout(0);
            LanPeer peer = peerFor(hello.deviceId);
            peer.name = hello.name;
            peer.role = hello.role;
            peer.host = socket.getInetAddress().getHostAddress();
            rememberKnownPeer(peer);
            if (registerLanLink(peer, socket, out, false)) {
                lanReaderLoop(peer, socket, in, gen);
            }
        } catch (Exception ignored) {
            try { socket.close(); } catch (Exception ignored2) {}
        }
    }

    private void lanBeaconLoop(int gen) {
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket(null);
            sock.setReuseAddress(true);
            sock.setBroadcast(true);
            sock.bind(new InetSocketAddress(LanProtocol.BEACON_PORT));
            sock.setSoTimeout(1000);
            lanBeaconSocket = sock;
        } catch (Exception e) {
            // Broadcast port unavailable (another app?): discovery off,
            // MQTT fallback covers. Still run ping/maintenance below
            // with a send-only socket if possible.
            try {
                sock = new DatagramSocket();
                sock.setBroadcast(true);
                lanBeaconSocket = sock;
            } catch (Exception ignored) {
                return;
            }
        }
        final DatagramSocket beaconSock = sock;
        Thread rx = new Thread(new Runnable() {
            @Override public void run() { lanBeaconReceiveLoop(beaconSock, gen); }
        }, "lan-beacon-rx");
        rx.setDaemon(true);
        rx.start();
        while (!destroyed && gen == lanGeneration) {
            sendBeacon(beaconSock);
            lanMaintenance();
            sleepQuiet(3000);
        }
        try { beaconSock.close(); } catch (Exception ignored) {}
    }

    private void lanBeaconReceiveLoop(DatagramSocket sock, int gen) {
        byte[] buf = new byte[2048];
        while (!destroyed && gen == lanGeneration) {
            try {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                sock.receive(packet);
                String text = new String(packet.getData(), 0,
                        packet.getLength(), StandardCharsets.UTF_8);
                LanProtocol.Beacon b = null;
                for (byte[] cand : Config.commKeyCandidates(this)) {
                    b = LanProtocol.parseBeacon(cand, text);
                    if (b != null) break;
                }
                if (b == null || b.deviceId.equals(Config.deviceId(this))) {
                    continue;
                }
                LanPeer peer = peerFor(b.deviceId);
                boolean roleChanged = !b.role.equals(peer.role);
                peer.name = b.name;
                peer.role = b.role;
                peer.host = packet.getAddress().getHostAddress();
                peer.port = b.port;
                peer.lastBeacon = System.currentTimeMillis();
                rememberKnownPeer(peer);
                if (roleChanged) broadcastUpdate();
                maybeConnectPeer(peer, gen);
            } catch (Exception ignored) {
                // Timeout tick or malformed packet: keep listening.
                if (sock.isClosed()) return;
            }
        }
    }

    private void sendBeaconNow() {
        DatagramSocket sock = lanBeaconSocket;
        if (sock != null) {
            final DatagramSocket s = sock;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { sendBeacon(s); }
            }, "lan-beacon-now");
            t.setDaemon(true);
            t.start();
        }
    }

    private void sendBeacon(DatagramSocket sock) {
        try {
            if (!Config.isConfigured(this) || lanServerPort == 0) return;
            if (Config.TRANSPORT_INTERNET.equals(Config.transportMode(this))) {
                return;
            }
            // During password rotation also beacon under the fallback
            // key so a not-yet-rotated peer can still discover us.
            java.util.List<byte[]> keys = Config.commKeyCandidates(this);
            if (keys.isEmpty()) return;
            for (byte[] key : keys) {
            String text = LanProtocol.buildBeacon(key, Config.deviceId(this),
                    Config.role(this), lanServerPort, Config.deviceName(this));
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            java.util.Set<String> targets = new java.util.HashSet<String>();
            targets.add("255.255.255.255");
            try {
                java.util.Enumeration<NetworkInterface> ifs =
                        NetworkInterface.getNetworkInterfaces();
                while (ifs != null && ifs.hasMoreElements()) {
                    NetworkInterface ni = ifs.nextElement();
                    if (!ni.isUp() || ni.isLoopback()) continue;
                    for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                        InetAddress bc = ia.getBroadcast();
                        if (bc != null) targets.add(bc.getHostAddress());
                    }
                }
            } catch (Exception ignored) {}
            for (String target : targets) {
                try {
                    sock.send(new DatagramPacket(data, data.length,
                            InetAddress.getByName(target),
                            LanProtocol.BEACON_PORT));
                } catch (Exception ignored) {}
            }
            }
        } catch (Exception ignored) {}
    }

    /** Ping links, drop half-open ones, retry connections. */
    private void lanMaintenance() {
        long now = System.currentTimeMillis();
        for (LanPeer peer : lanPeers.values()) {
            if (peer.connected) {
                if (now - peer.lastRx > 15000) {
                    // Half-open (Wi-Fi drop / peer slept): close so the
                    // next beacon reconnects and routing falls back.
                    closeLanPeer(peer, peer.socket);
                    broadcastUpdate();
                } else if (now - peer.lastPingSent >= 5000) {
                    peer.lastPingSent = now;
                    writeLanFrame(peer, "ping|" + now);
                }
            } else if (now - peer.lastBeacon < 20000) {
                maybeConnectPeer(peer, lanGeneration);
            }
        }
    }

    private LanPeer peerFor(String deviceId) {
        LanPeer peer = lanPeers.get(deviceId);
        if (peer == null) {
            peer = new LanPeer();
            peer.id = deviceId;
            peer.firstSeen = System.currentTimeMillis();
            LanPeer prev = lanPeers.putIfAbsent(deviceId, peer);
            if (prev != null) peer = prev;
        }
        return peer;
    }

    private void maybeConnectAllPeers() {
        for (LanPeer peer : lanPeers.values()) {
            maybeConnectPeer(peer, lanGeneration);
        }
    }

    private void maybeConnectPeer(final LanPeer peer, final int gen) {
        if (destroyed || gen != lanGeneration) return;
        if (Config.TRANSPORT_INTERNET.equals(Config.transportMode(this))) return;
        if (peer.connected || peer.connecting) return;
        if (peer.host.length() == 0 || peer.port == 0) return;
        boolean designated = Config.deviceId(this).compareTo(peer.id) < 0;
        if (!designated
                && System.currentTimeMillis() - peer.firstSeen < 8000) {
            return; // give the designated initiator first chance
        }
        peer.connecting = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { connectLanPeer(peer, gen); }
        }, "lan-connect");
        t.setDaemon(true);
        t.start();
    }

    private void connectLanPeer(LanPeer peer, int gen) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(peer.host, peer.port), 3000);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            byte[] key = Config.commKey(this);
            if (key == null) throw new Exception("no comm key");
            LanProtocol.writeFrame(out, LanProtocol.buildHello(key,
                    Config.deviceId(this), Config.role(this),
                    Config.deviceName(this)));
            String frame = LanProtocol.readFrame(in);
            LanProtocol.Beacon hello = null;
            for (byte[] cand : Config.commKeyCandidates(this)) {
                hello = LanProtocol.parseHello(cand, frame);
                if (hello != null) break;
            }
            if (hello == null || !hello.deviceId.equals(peer.id)) {
                throw new Exception("hello mismatch");
            }
            peer.name = hello.name;
            peer.role = hello.role;
            rememberKnownPeer(peer);
            socket.setSoTimeout(0);
            peer.connecting = false;
            if (registerLanLink(peer, socket, out, true)) {
                lanReaderLoop(peer, socket, in, gen);
            }
        } catch (Exception ignored) {
            peer.connecting = false;
            try { if (socket != null) socket.close(); } catch (Exception ignored2) {}
        }
    }

    /**
     * Install a link for a peer, resolving duplicates: the link
     * initiated by the smaller deviceId wins. Returns false if this
     * socket was the duplicate and has been closed.
     */
    private boolean registerLanLink(LanPeer peer, Socket socket,
                                    OutputStream out, boolean initiatedByMe) {
        boolean preferred = initiatedByMe
                == (Config.deviceId(this).compareTo(peer.id) < 0);
        synchronized (peer) {
            if (peer.connected && peer.socket != null
                    && peer.socket != socket) {
                boolean existingPreferred = peer.initiatedByMe
                        == (Config.deviceId(this).compareTo(peer.id) < 0);
                if (existingPreferred || !preferred) {
                    try { socket.close(); } catch (Exception ignored) {}
                    return false;
                }
                try { peer.socket.close(); } catch (Exception ignored) {}
            }
            peer.socket = socket;
            peer.out = out;
            peer.connected = true;
            peer.initiatedByMe = initiatedByMe;
            peer.connectedSince = System.currentTimeMillis();
            peer.lastRx = peer.connectedSince;
            peer.lastPingSent = 0;
        }
        long now = System.currentTimeMillis();
        if (now - peer.lastLogAt > 30000) {
            peer.lastLogAt = now;
            appendLog("📶 局域网直连：「" + peer.name + "」"
                    + (Config.ROLE_CONTROL.equals(peer.role)
                            ? "（监控端）" : "（被监控端）"));
        }
        // Fresh link: controlled reports at once; control asks for a
        // report so the dashboard is current without waiting for MQTT.
        if (Config.isControl(this)) {
            requestReportNow(this);
            flushPendingBlacklistSyncs();
        } else {
            publishState("state");
            flushTamper();
        }
        flushPendingRoleAlert();
        exchangeOpPinSync();
        exchangeCommModeSync();
        exchangePresetsSync();
        broadcastUpdate();
        return true;
    }

    private void lanReaderLoop(LanPeer peer, Socket socket,
                               InputStream in, int gen) {
        try {
            while (!destroyed && gen == lanGeneration) {
                String frame = LanProtocol.readFrame(in);
                if (frame == null) break;
                peer.lastRx = System.currentTimeMillis();
                String[] p = frame.split("\\|", 5);
                if (p.length == 0) continue;
                if ("ping".equals(p[0])) {
                    writeLanFrame(peer, "pong|" + System.currentTimeMillis());
                } else if ("pong".equals(p[0])) {
                    // lastRx updated above
                } else if ("ack".equals(p[0]) && p.length >= 2) {
                    CountDownLatch latch = peer.ackWaiters.remove(p[1]);
                    if (latch != null) latch.countDown();
                } else if ("msg".equals(p[0]) && p.length == 5) {
                    // msg|msgId|ackFlag|topic|payloadB64
                    if ("1".equals(p[2])) {
                        writeLanFrame(peer, "ack|" + p[1]);
                    }
                    handleIncoming(p[3], p[4], true, peer.id);
                }
            }
        } catch (Exception ignored) {
            // Link dropped; maintenance/beacon will reconnect.
        } finally {
            closeLanPeer(peer, socket);
            broadcastUpdate();
        }
    }

    private boolean writeLanFrame(LanPeer peer, String frame) {
        OutputStream out = peer.out;
        if (out == null || !peer.connected) return false;
        synchronized (peer.writeLock) {
            try {
                LanProtocol.writeFrame(out, frame);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    private void closeLanPeer(LanPeer peer, Socket onlyIf) {
        synchronized (peer) {
            if (onlyIf != null && peer.socket != onlyIf) return;
            peer.connected = false;
            Socket s = peer.socket;
            peer.socket = null;
            peer.out = null;
            peer.connectedSince = 0;
            try { if (s != null) s.close(); } catch (Exception ignored) {}
        }
        for (CountDownLatch latch : peer.ackWaiters.values()) {
            latch.countDown();
        }
        peer.ackWaiters.clear();
    }

    // ----- routing helpers (writer thread) -----

    private JSONObject outboundJson(Outbound o) {
        try {
            return new JSONObject(o.json);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Connected LAN peers this message should go to. */
    private List<LanPeer> lanRecipients(Outbound o) {
        List<LanPeer> out = new ArrayList<LanPeer>();
        JSONObject obj = outboundJson(o);
        String target = obj.optString("targetDeviceId", "");
        if (target.length() > 0) {
            LanPeer peer = lanPeers.get(target);
            if (peer != null && peer.connected) out.add(peer);
            return out;
        }
        boolean syncTopic = Config.syncTopic(this).equals(o.topic);
        String wantRole = Config.cmdTopic(this).equals(o.topic)
                ? Config.ROLE_CONTROLLED : Config.ROLE_CONTROL;
        for (LanPeer peer : lanPeers.values()) {
            if (peer.connected
                    && (syncTopic || wantRole.equals(peer.role))
                    && !peer.id.equals(Config.deviceId(this))) {
                out.add(peer);
            }
        }
        return out;
    }

    /**
     * Broadcast message: are there known peers of the destination role
     * without a LAN link? Then MQTT must also carry a copy for them.
     */
    private boolean hasUnlinkedKnownPeer(Outbound o, List<LanPeer> recipients) {
        JSONObject obj = outboundJson(o);
        if (obj.optString("targetDeviceId", "").length() > 0) return false;
        java.util.Set<String> linked = new java.util.HashSet<String>();
        for (LanPeer p : recipients) linked.add(p.id);
        long now = System.currentTimeMillis();
        boolean syncTopic = Config.syncTopic(this).equals(o.topic);
        if (syncTopic || Config.cmdTopic(this).equals(o.topic)) {
            // Known controlled tablets: registry + LAN-known peers.
            // Sync additionally owes every known family device.
            try {
                JSONObject devices = new JSONObject(Config.devicesJson(this));
                java.util.Iterator<String> keys = devices.keys();
                while (keys.hasNext()) {
                    String id = keys.next();
                    JSONObject e = devices.optJSONObject(id);
                    if (e != null && !linked.contains(id)
                            && (syncTopic
                                || !e.optBoolean("role_switched", false))
                            && now - e.optLong("last_seen", 0) < 7L * 86400000L) {
                        return true;
                    }
                }
            } catch (Exception ignored) {}
        }
        String wantRole = Config.cmdTopic(this).equals(o.topic)
                ? Config.ROLE_CONTROLLED : Config.ROLE_CONTROL;
        JSONObject known = knownPeersJson();
        java.util.Iterator<String> keys = known.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            JSONObject e = known.optJSONObject(id);
            if (e != null && (syncTopic
                        || wantRole.equals(e.optString("role", "")))
                    && !linked.contains(id)
                    && !id.equals(Config.deviceId(this))
                    && now - e.optLong("lastSeen", 0) < 86400000L) {
                return true;
            }
        }
        return false;
    }

    private JSONObject knownPeersJson() {
        try {
            return new JSONObject(Config.prefs(this)
                    .getString("lan_known_peers", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void rememberKnownPeer(LanPeer peer) {
        try {
            JSONObject known = knownPeersJson();
            JSONObject e = known.optJSONObject(peer.id);
            long now = System.currentTimeMillis();
            if (e != null
                    && peer.name.equals(e.optString("name", ""))
                    && peer.role.equals(e.optString("role", ""))
                    && now - e.optLong("lastSeen", 0) < 60000) {
                return; // avoid prefs churn on every 3s beacon
            }
            if (e == null) e = new JSONObject();
            e.put("name", peer.name);
            e.put("role", peer.role);
            e.put("lastSeen", now);
            known.put(peer.id, e);
            Config.prefs(this).edit()
                    .putString("lan_known_peers", known.toString()).apply();
        } catch (Exception ignored) {}
    }

    /**
     * Send one message to LAN recipients; important messages wait for
     * each peer's ack. Writer thread only. False = caller falls back
     * to MQTT (or retries in lan-only mode).
     */
    private boolean sendLan(Outbound o, List<LanPeer> recipients,
                            String encrypted) {
        boolean needAck = !o.droppable();
        String frame = "msg|" + o.msgId + "|" + (needAck ? "1" : "0")
                + "|" + o.topic + "|" + encrypted;
        List<LanPeer> waiting = new ArrayList<LanPeer>();
        List<CountDownLatch> latches = new ArrayList<CountDownLatch>();
        for (LanPeer peer : recipients) {
            CountDownLatch latch = null;
            if (needAck) {
                latch = new CountDownLatch(1);
                peer.ackWaiters.put(o.msgId, latch);
            }
            if (!writeLanFrame(peer, frame)) {
                if (latch != null) peer.ackWaiters.remove(o.msgId);
                closeLanPeer(peer, peer.socket);
                // Clean up waiters registered on earlier peers.
                for (int i = 0; i < waiting.size(); i++) {
                    waiting.get(i).ackWaiters.remove(o.msgId);
                }
                return false;
            }
            if (latch != null) {
                waiting.add(peer);
                latches.add(latch);
            }
        }
        if (!needAck) return true;
        long timeoutMs = "screenshot".equals(o.kind) ? 5000L : 3000L;
        long deadline = System.currentTimeMillis() + timeoutMs;
        for (int i = 0; i < latches.size(); i++) {
            long remain = deadline - System.currentTimeMillis();
            boolean acked = false;
            try {
                acked = remain > 0 && latches.get(i).await(
                        remain, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            waiting.get(i).ackWaiters.remove(o.msgId);
            if (!acked) {
                // Half-open or peer busy: drop the link so routing
                // falls back cleanly; dedupe covers late delivery.
                closeLanPeer(waiting.get(i), waiting.get(i).socket);
                for (int j = i + 1; j < waiting.size(); j++) {
                    waiting.get(j).ackWaiters.remove(o.msgId);
                }
                return false;
            }
        }
        return true;
    }

    // ---------- control end: receive state ----------

    private void handleStateMessage(JSONObject obj) {
        String type = obj.optString("type", "state");
        // Never register ourselves: after switching this device to
        // 监控端 it subscribes to the state topic and can receive its own
        // role_changed alert (or a state it published just before).
        String fromId = obj.optString("deviceId", "");
        if (fromId.length() > 0 && fromId.equals(Config.deviceId(this))) {
            return;
        }
        if (obj.has("opPinVersion")) {
            maybeSyncOpPin(obj.optLong("opPinVersion", 0),
                    obj.optString("opPinOrigin", ""));
        }
        if (obj.has("commModeVersion")) {
            maybeSyncCommMode(obj.optLong("commModeVersion", 0),
                    obj.optString("commModeOrigin", ""));
        }
        if ("role_changed".equals(type)) {
            handleRoleChanged(obj);
            return;
        }
        if ("screenshot_chunk".equals(type)) {
            handleScreenshotChunk(obj);
            return;
        }
        if ("screenshot_failed".equals(type)) {
            handleScreenshotFailed(obj);
            return;
        }
        if ("screenshot_started".equals(type)) {
            handleScreenshotStarted(obj);
            return;
        }
        if ("app_list_chunk".equals(type)) {
            handleAppListChunk(obj);
            return;
        }
        if ("blacklist_synced".equals(type)) {
            handleBlacklistSynced(obj);
            return;
        }
        if ("password_reset_ready".equals(type)) {
            handlePwResetAck(obj, false);
            return;
        }
        if ("password_reset_done".equals(type)) {
            handlePwResetAck(obj, true);
            return;
        }
        if ("message_ack".equals(type)) {
            handleMessageAck(obj);
            return;
        }
        if ("watch_alert".equals(type) || "app_installed".equals(type)
                || "rule_alert".equals(type)
                || "extension_request".equals(type)) {
            String dn = obj.optString("deviceName", "设备");
            String lb = obj.optString("label", obj.optString("pkg", ""));
            String note2 = obj.optString("note", "");
            int nid = 4000 + Math.abs(fromId.hashCode() % 400);
            if ("watch_alert".equals(type)) {
                appendLog("【" + dn + "】👀 打开了关注应用：" + lb);
                postAlertNotification(dn + "打开了关注应用", lb, nid);
            } else if ("app_installed".equals(type)) {
                appendLog("【" + dn + "】🆕 新装应用：" + lb);
                postAlertNotification(dn + "新装了应用", lb, nid + 1);
                // v3.4.1: cached app list is now stale — mark it and
                // pull a fresh one so pickers show the new app.
                markAppListStale(fromId);
                requestAppListFrom(fromId);
            } else if ("rule_alert".equals(type)) {
                appendLog("【" + dn + "】⛔ " + note2);
                postAlertNotification(dn + "管控拦截", note2, nid + 2);
            } else {
                appendLog("【" + dn + "】🙋 申请多用 10 分钟：" + lb);
                try {
                    JSONObject pend = new JSONObject();
                    pend.put("deviceId", fromId);
                    pend.put("deviceName", dn);
                    pend.put("pkg", obj.optString("pkg", ""));
                    pend.put("label", lb);
                    pend.put("ts", System.currentTimeMillis());
                    Config.prefs(this).edit()
                            .putString("ext_pending", pend.toString()).apply();
                } catch (Exception ignored) {}
                postAlertNotification(dn + "申请多用10分钟",
                        lb + " 已到限时，点开学伴守护批准或拒绝", nid + 3);
            }
            broadcastUpdate();
            return;
        }
        if ("app_icons".equals(type)) {
            ingestIcons(obj, obj.optString("deviceId", ""));
            broadcastUpdate();
            return;
        }
        long now = System.currentTimeMillis();
        String deviceId = obj.optString("deviceId", "");
        String deviceName = obj.optString("deviceName", obj.optString("device", "设备"));
        if (deviceId.length() == 0) deviceId = "legacy:" + deviceName;

        JSONObject devices;
        try { devices = new JSONObject(Config.devicesJson(this)); }
        catch (Exception e) { devices = new JSONObject(); }
        JSONObject entry = devices.optJSONObject(deviceId);
        boolean isNew = entry == null;
        String prevPkg = "";
        boolean prevRecents = false;
        if (entry != null) {
            JSONObject prevState = entry.optJSONObject("state");
            if (prevState != null) {
                prevPkg = prevState.optString("pkg", "");
                prevRecents = prevState.optBoolean("recents", false);
            }
        } else {
            entry = new JSONObject();
        }
        ingestIcons(obj, deviceId);
        obj.remove("icons"); // cached per-package; don't bloat registry
        try {
            entry.put("name", deviceName);
            entry.put("last_seen", now);
            entry.put("offline_notified", false);
            entry.put("state", obj);
            entry.put("state_ts", obj.optLong("ts", now));
            // Reporting again (e.g. switched back to 被监控端） clears the
            // switched-away mark; role_changed_ts stays for dedupe.
            entry.put("role_switched", false);
            devices.put(deviceId, entry);
        } catch (Exception ignored) {}
        Config.setDevicesJson(this, devices.toString());
        maybePushPwReset(obj, deviceId);
        // v3.0 rules exchange: push newer local, request newer remote.
        if (obj.has("rulesVersion")) {
            long remoteV = obj.optLong("rulesVersion", 0);
            long localV = Rules.version(this, deviceId);
            if (localV > remoteV) publishRulesSync(deviceId);
            else if (remoteV > localV) requestRulesSync(deviceId);
        }
        // Keep legacy single-device keys pointing at the most recent reporter.
        Config.prefs(this).edit()
                .putString("last_state", obj.toString())
                .putLong("last_seen", now)
                .putBoolean("offline_notified", false)
                .apply();

        String tag = "【" + deviceName + "】";
        int notifBase = 2000 + Math.abs(deviceId.hashCode() % 500) * 4;
        if (isNew) {
            appendLog("📱 发现新设备：" + deviceName);
            postAlertNotification("发现新设备：" + deviceName,
                    "已加入设备列表，可在控制端顶部切换查看", notifBase + 3);
        }
        String pkg = obj.optString("pkg", "");
        String label = obj.optString("label", pkg);
        String note = obj.optString("note", "");
        if ("security_alert".equals(type)) {
            String detail = note.length() > 0 ? note
                    : "收到多条无效消息，可能有人在试探密码或伪造命令";
            appendLog(tag + "🛡 安全提醒：" + detail);
            postAlertNotification(deviceName + "安全提醒", detail, 9200);
        } else if ("tamper".equals(type)) {
            String detail = note.length() > 0 ? note
                    : "有人试图打开能关闭守护的设置页，已拦截";
            appendLog(tag + "⚠ " + detail);
            postAlertNotification(deviceName + "防关闭保护被触碰",
                    detail, notifBase + 2);
        } else if ("alert".equals(type)) {
            appendLog(tag + "⚠ 黑名单拦截：" + label + (note.length() > 0 ? "（" + note + "）" : ""));
            postAlertNotification(deviceName + "打开了黑名单应用",
                    label + (note.length() > 0 ? "（" + note + "）" : "") + "，已自动退回桌面", notifBase + 1);
        } else if ("ack".equals(type)) {
            appendLog(tag + "✓ " + obj.optString("msg", "命令已执行"));
        } else if (obj.optBoolean("recents", false) && !prevRecents) {
            // Entered Recents/overview: app thumbnails are visible there,
            // unlike the home screen. Notify once per entry — heartbeats
            // while staying in recents have prevRecents=true and stay quiet.
            appendLog(tag + "⚠ 进入多任务界面（可看到应用缩略图）");
            postAlertNotification(deviceName + "停在多任务界面",
                    "「" + deviceName + "」上滑停在了多任务界面，"
                            + "可以看到各应用的缩略图画面", notifBase + 1);
        } else if (!pkg.equals(prevPkg) && pkg.length() > 0) {
            appendLog(tag + "打开：" + label);
        }
        broadcastUpdate();
    }

    /**
     * A controlled device switched itself to 监控端 (password-verified on
     * that device): mark its registry entry so it shows as switched away
     * instead of mysteriously offline, log + notify, and suppress the
     * offline alarm for it. Deduped by switch ts; a later state report
     * (switched back) clears the mark in handleStateMessage.
     */
    private void handleRoleChanged(JSONObject obj) {
        String deviceId = obj.optString("deviceId", "");
        if (deviceId.length() == 0) return;
        String deviceName = obj.optString("deviceName",
                obj.optString("device", "设备"));
        long ts = obj.optLong("ts", System.currentTimeMillis());
        JSONObject devices;
        try { devices = new JSONObject(Config.devicesJson(this)); }
        catch (Exception e) { devices = new JSONObject(); }
        JSONObject entry = devices.optJSONObject(deviceId);
        if (entry != null && entry.optLong("role_changed_ts", 0) == ts) {
            return; // duplicate delivery of the same switch
        }
        if (entry != null && entry.optLong("state_ts", 0) > ts) {
            // A newer state report already arrived (device switched back
            // before this alert was delivered): don't mark it away.
            try {
                entry.put("role_changed_ts", ts);
                devices.put(deviceId, entry);
                Config.setDevicesJson(this, devices.toString());
            } catch (Exception ignored) {}
            return;
        }
        if (entry == null) entry = new JSONObject();
        try {
            entry.put("name", deviceName);
            entry.put("last_seen", System.currentTimeMillis());
            entry.put("offline_notified", true); // not an offline event
            entry.put("role_switched", true);
            entry.put("role_changed_ts", ts);
            devices.put(deviceId, entry);
        } catch (Exception ignored) {}
        Config.setDevicesJson(this, devices.toString());
        if (deviceId.equals(shotPendingDeviceId) && screenshotPending()) {
            // Its screenshot chunks will never finish now; fail fast
            // instead of leaving the button spinning until timeout.
            shotPendingRequestId = "";
            shotReceivedChunks = 0;
            shotTotalChunks = 0;
            shotStage = "";
            shotLastError = "「" + deviceName + "」已切换为监控端，截图巡查已取消";
        }
        appendLog("【" + deviceName + "】🔄 已切换为监控端，不再上报");
        int notifId = 2000 + Math.abs(deviceId.hashCode() % 500) * 4;
        postAlertNotification(deviceName + "已切换为监控端",
                "「" + deviceName + "」已切换为监控端，不再上报状态", notifId + 3);
        broadcastUpdate();
    }

    // ---------- control end: blacklist app list / sync ack (v2.4) ----------

    private void markAppListStale(String deviceId) {
        try {
            String cached = Config.appListCache(this, deviceId);
            if (cached == null) return;
            JSONObject cache = new JSONObject(cached);
            cache.put("ts", 0);
            Config.setAppListCache(this, deviceId, cache.toString());
        } catch (Exception ignored) {}
    }

    private void requestAppListFrom(String deviceId) {
        if (deviceId == null || deviceId.length() == 0) return;
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("action", "app_list_request");
            cmd.put("targetDeviceId", deviceId);
            cmd.put("requestId",
                    java.util.UUID.randomUUID().toString());
            cmd.put("ts", System.currentTimeMillis());
            sendCommand(this, cmd);
        } catch (Exception ignored) {}
    }

    /** Reassemble a chunked app-list reply and cache it per device. */
    private void handleAppListChunk(JSONObject obj) {
        String requestId = obj.optString("requestId", "");
        String deviceId = obj.optString("deviceId", "");
        String deviceName = obj.optString("deviceName", "设备");
        int index = obj.optInt("index", -1);
        int total = obj.optInt("total", 0);
        String data = obj.optString("data", "");
        if (requestId.length() == 0 || deviceId.length() == 0
                || total < 1 || total > 100 || index < 0 || index >= total
                || data.length() == 0) {
            return;
        }
        touchDeviceLastSeen(deviceId);
        ShotChunks buf;
        boolean complete = false;
        synchronized (appListBuffers) {
            buf = appListBuffers.get(requestId);
            if (buf == null || buf.parts.length != total) {
                buf = new ShotChunks();
                buf.deviceId = deviceId;
                buf.deviceName = deviceName;
                buf.captureTs = obj.optLong("ts", System.currentTimeMillis());
                buf.parts = new String[total];
                buf.received = 0;
                appListBuffers.put(requestId, buf);
            }
            if (buf.parts[index] == null) {
                buf.parts[index] = data;
                buf.received++;
            }
            complete = buf.received >= total;
            if (complete) appListBuffers.remove(requestId);
        }
        if (!complete) return;
        try {
            StringBuilder sb = new StringBuilder();
            for (String part : buf.parts) sb.append(part);
            String json = new String(
                    Base64.decode(sb.toString(), Base64.NO_WRAP),
                    StandardCharsets.UTF_8);
            JSONObject payload = new JSONObject(json);
            JSONObject cache = new JSONObject();
            cache.put("ts", System.currentTimeMillis());
            cache.put("apps", payload.optJSONArray("apps") == null
                    ? new JSONArray() : payload.optJSONArray("apps"));
            cache.put("blacklist", payload.optJSONArray("blacklist") == null
                    ? new JSONArray() : payload.optJSONArray("blacklist"));
            cache.put("enabled", payload.optBoolean("enabled", true));
            cache.put("pending", false);
            // A pending offline edit for this device is newer than the
            // tablet's reply: keep the parent's selection and re-push
            // it instead of letting the stale reply overwrite it.
            JSONObject pending = pendingBlacklistSyncFor(deviceId);
            if (pending != null) {
                cache.put("blacklist", pending.optJSONArray("packages") == null
                        ? new JSONArray() : pending.optJSONArray("packages"));
                cache.put("enabled", pending.optBoolean("enabled", true));
                cache.put("pending", true);
            }
            Config.setAppListCache(this, deviceId, cache.toString());
            appendLog("【" + deviceName + "】🚫 应用列表已更新（"
                    + cache.optJSONArray("apps").length() + " 个应用，黑名单 "
                    + cache.optJSONArray("blacklist").length() + " 个，拦截"
                    + (cache.optBoolean("enabled", true) ? "开启" : "关闭") + "）");
            if (pending != null) flushPendingBlacklistSyncs();
        } catch (Exception ignored) {}
        broadcastUpdate();
    }

    /** Tablet applied a blacklist sync: update cache, clear pending. */
    private void handleBlacklistSynced(JSONObject obj) {
        String deviceId = obj.optString("deviceId", "");
        String deviceName = obj.optString("deviceName", "设备");
        if (deviceId.length() == 0) return;
        touchDeviceLastSeen(deviceId);
        boolean enabled = obj.optBoolean("enabled", true);
        JSONArray packages = obj.optJSONArray("packages");
        if (packages == null) packages = new JSONArray();
        long syncTs = obj.optLong("syncTs", 0);
        // Clear the persisted pending edit if this ack covers it.
        try {
            JSONObject all = new JSONObject(
                    Config.pendingBlacklistSyncs(this));
            JSONObject pending = all.optJSONObject(deviceId);
            if (pending != null && pending.optLong("ts", 0) <= syncTs) {
                all.remove(deviceId);
                Config.setPendingBlacklistSyncs(this, all.toString());
            }
        } catch (Exception ignored) {}
        // Reflect the tablet's truth in the cache (keep the app list).
        try {
            String cached = Config.appListCache(this, deviceId);
            JSONObject cache = cached == null
                    ? new JSONObject() : new JSONObject(cached);
            if (!cache.has("apps")) cache.put("apps", new JSONArray());
            if (!cache.has("ts")) cache.put("ts", System.currentTimeMillis());
            cache.put("blacklist", packages);
            cache.put("enabled", enabled);
            cache.put("pending", pendingBlacklistSyncFor(deviceId) != null);
            cache.put("syncedTs", System.currentTimeMillis());
            Config.setAppListCache(this, deviceId, cache.toString());
        } catch (Exception ignored) {}
        appendLog("【" + deviceName + "】🚫 黑名单已同步（" + packages.length()
                + " 个，拦截" + (enabled ? "开启" : "关闭") + "）");
        broadcastUpdate();
    }

    private JSONObject pendingBlacklistSyncFor(String deviceId) {
        try {
            return new JSONObject(Config.pendingBlacklistSyncs(this))
                    .optJSONObject(deviceId);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Push persisted blacklist edits (made while offline) to their
     * tablets. Called on MQTT connect and on LAN link-up; the writer
     * queue holds commands until a transport is actually available,
     * and the tablet acks with blacklist_synced, which clears the
     * persisted entry. Safe to call repeatedly: re-sending the same
     * full set is idempotent.
     */
    void flushPendingBlacklistSyncs() {
        if (!Config.isControl(this)) return;
        try {
            JSONObject all = new JSONObject(
                    Config.pendingBlacklistSyncs(this));
            java.util.Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                String deviceId = keys.next();
                JSONObject pending = all.optJSONObject(deviceId);
                if (pending == null) continue;
                JSONObject cmd = new JSONObject();
                cmd.put("action", "blacklist_sync");
                cmd.put("targetDeviceId", deviceId);
                cmd.put("requestId", UUID.randomUUID().toString());
                cmd.put("enabled", pending.optBoolean("enabled", true));
                cmd.put("packages", pending.optJSONArray("packages") == null
                        ? new JSONArray() : pending.optJSONArray("packages"));
                cmd.put("syncTs", pending.optLong("ts",
                        System.currentTimeMillis()));
                cmd.put("ts", System.currentTimeMillis());
                sendCommand(this, cmd);
            }
        } catch (Exception ignored) {}
    }

    // ---------- control end: screenshot reassembly ----------

    private void handleScreenshotChunk(JSONObject obj) {
        String requestId = obj.optString("requestId", "");
        if (requestId.length() == 0 || !requestId.equals(shotPendingRequestId)) {
            return; // stale chunk from an earlier/timed-out request
        }
        int index = obj.optInt("index", -1);
        int total = obj.optInt("total", 0);
        String data = obj.optString("data", "");
        if (total < 1 || total > 300 || index < 0 || index >= total
                || data.length() == 0) {
            return;
        }
        String deviceId = obj.optString("deviceId", shotPendingDeviceId);
        String deviceName = obj.optString("deviceName", shotPendingDeviceName);
        touchDeviceLastSeen(deviceId);
        ShotChunks buf;
        boolean complete = false;
        synchronized (shotBuffers) {
            buf = shotBuffers.get(requestId);
            if (buf == null || buf.parts.length != total) {
                buf = new ShotChunks();
                buf.deviceId = deviceId;
                buf.deviceName = deviceName;
                buf.captureTs = obj.optLong("ts", System.currentTimeMillis());
                buf.parts = new String[total];
                buf.received = 0;
                shotBuffers.put(requestId, buf);
            }
            if (buf.parts[index] == null) {
                buf.parts[index] = data;
                buf.received++;
                shotLastChunkAt = System.currentTimeMillis();
            }
            shotReceivedChunks = buf.received;
            shotTotalChunks = total;
            shotStage = "receiving";
            complete = buf.received >= total;
            if (complete) shotBuffers.remove(requestId);
        }
        if (!complete) {
            broadcastUpdate();
            return;
        }
        // All chunks in: join, decode, validate, persist as latest shot.
        try {
            StringBuilder sb = new StringBuilder();
            for (String part : buf.parts) sb.append(part);
            byte[] jpeg = Base64.decode(sb.toString(), Base64.NO_WRAP);
            Bitmap probe = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (probe == null) throw new Exception("图片数据损坏");
            probe.recycle();
            File file = screenshotFile(this, buf.deviceId);
            FileOutputStream fos = new FileOutputStream(file);
            try { fos.write(jpeg); } finally { fos.close(); }
            Config.prefs(this).edit()
                    .putLong("shot_ts_" + buf.deviceId, buf.captureTs)
                    .putString("shot_name_" + buf.deviceId, buf.deviceName)
                    .apply();
            shotPendingRequestId = "";
            shotReceivedChunks = 0;
            shotTotalChunks = 0;
            shotStage = "";
            shotLastError = "";
            shotCompletedDeviceId = buf.deviceId;
            shotCompletedDeviceName = buf.deviceName;
            shotCompletedAt = System.currentTimeMillis();
            appendLog("【" + buf.deviceName + "】📸 截图巡查成功（"
                    + Math.max(1, jpeg.length / 1024) + "KB）");
            int notifId = 9000 + Math.abs(buf.deviceId.hashCode() % 500);
            postAlertNotification(buf.deviceName + "截图巡查完成",
                    "打开学伴守护查看设备当前画面", notifId);
        } catch (Exception e) {
            shotPendingRequestId = "";
            shotReceivedChunks = 0;
            shotTotalChunks = 0;
            shotStage = "";
            shotLastError = "截图接收失败：" + e.getMessage() + "，请重试";
            appendLog("【" + buf.deviceName + "】📸 截图巡查失败：" + e.getMessage());
        }
        broadcastUpdate();
    }

    private void handleScreenshotStarted(JSONObject obj) {
        String requestId = obj.optString("requestId", "");
        String deviceId = obj.optString("deviceId", "");
        String deviceName = obj.optString("deviceName", shotPendingDeviceName);
        if (deviceId.length() > 0) touchDeviceLastSeen(deviceId);
        if (!requestId.equals(shotPendingRequestId)) return; // stale
        if (shotReceivedChunks == 0) shotStage = "started";
        String transport = obj.optString("transport", "");
        if (transport.length() > 0) shotTransport = transport;
        long expected = obj.optLong("expectedBytes", 0);
        appendLog("【" + deviceName + "】📸 设备已收到截图命令，正在截取"
                + ("lan".equals(transport) ? "（局域网直连"
                        + (expected > 0 ? "，约 " + Math.max(1, expected / 1024)
                                + "KB" : "") + "）"
                        : "mqtt".equals(transport) ? "（互联网中转）" : ""));
        broadcastUpdate();
    }

    private void handleScreenshotFailed(JSONObject obj) {
        String requestId = obj.optString("requestId", "");
        String deviceId = obj.optString("deviceId", "");
        String deviceName = obj.optString("deviceName", shotPendingDeviceName);
        if (deviceId.length() > 0) touchDeviceLastSeen(deviceId);
        if (requestId.length() > 0 && !requestId.equals(shotPendingRequestId)) {
            return; // stale failure for an old request
        }
        String reason = obj.optString("reason", "设备截图失败");
        shotPendingRequestId = "";
        shotReceivedChunks = 0;
        shotTotalChunks = 0;
        shotStage = "";
        shotLastError = reason;
        synchronized (shotBuffers) { shotBuffers.remove(requestId); }
        appendLog("【" + deviceName + "】📸 截图巡查失败：" + reason);
        broadcastUpdate();
    }

    /** Screenshot traffic proves the tablet is alive; refresh last_seen
     *  without clobbering its stored state. */
    private void touchDeviceLastSeen(String deviceId) {
        if (deviceId == null || deviceId.length() == 0) return;
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            JSONObject entry = devices.optJSONObject(deviceId);
            if (entry == null) return;
            entry.put("last_seen", System.currentTimeMillis());
            entry.put("offline_notified", false);
            Config.setDevicesJson(this, devices.toString());
        } catch (Exception ignored) {}
    }

    /** Control end: warning lifecycle acks from the tablet. */
    private void handleMessageAck(JSONObject obj) {
        String requestId = obj.optString("requestId", "");
        String deviceId = obj.optString("deviceId", "");
        String deviceName = obj.optString("deviceName", "设备");
        String stage = obj.optString("stage", "");
        String reason = obj.optString("reason", "");
        if (deviceId.length() > 0) touchDeviceLastSeen(deviceId);
        PendingMessage pm = pendingMessages.get(requestId);
        String text = pm != null ? pm.text : obj.optString("text", "");
        if ("displayed".equals(stage)) {
            if (pm != null) pm.displayedAt = System.currentTimeMillis();
            lastMessageStatus = "💬「" + deviceName + "」提醒已显示"
                    + (reason.length() > 0 ? "（" + reason + "）" : "")
                    + "，等待孩子确认…";
            appendLog("【" + deviceName + "】💬 提醒已显示"
                    + (reason.length() > 0 ? "（" + reason + "）" : "")
                    + "：" + text);
        } else if ("queued".equals(stage)) {
            lastMessageStatus = "💬「" + deviceName + "」"
                    + (reason.length() > 0 ? reason
                            : "设备息屏/锁屏，亮屏解锁后显示提醒");
            appendLog("【" + deviceName + "】💬 设备息屏/锁屏，"
                    + "亮屏解锁后显示提醒：" + text);
        } else if ("confirmed".equals(stage)) {
            pendingMessages.remove(requestId);
            lastMessageStatus = "💬「" + deviceName + "」孩子已确认提醒";
            appendLog("【" + deviceName + "】💬 孩子已确认提醒：" + text);
        } else if ("timeout".equals(stage)) {
            pendingMessages.remove(requestId);
            lastMessageStatus = "💬「" + deviceName
                    + "」提醒已显示，超时未确认";
            appendLog("【" + deviceName + "】💬 提醒超时未确认：" + text);
        } else if ("expired".equals(stage)) {
            pendingMessages.remove(requestId);
            lastMessageStatus = "💬「" + deviceName
                    + "」提醒已过期，未显示";
            appendLog("【" + deviceName + "】💬 提醒已过期未显示："
                    + text);
        } else if ("failed".equals(stage)) {
            pendingMessages.remove(requestId);
            lastMessageStatus = "💬「" + deviceName + "」提醒显示失败"
                    + (reason.length() > 0 ? "：" + reason : "");
            appendLog("【" + deviceName + "】💬 提醒显示失败"
                    + (reason.length() > 0 ? "（" + reason + "）" : "")
                    + "：" + text);
        }
        broadcastUpdate();
    }

    // ---------- controlled end: warning display （发提醒） ----------

    private void publishMessageAck(String requestId, String stage,
                                   String reason, String requesterId,
                                   String text) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "message_ack");
            obj.put("requestId", requestId);
            obj.put("stage", stage);
            if (reason != null && reason.length() > 0) {
                obj.put("reason", reason);
            }
            if (text != null && text.length() > 0) obj.put("text", text);
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            if (requesterId != null && requesterId.length() > 0) {
                obj.put("targetDeviceId", requesterId);
            }
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.stateTopic(this), obj.toString(), "ack");
        } catch (Exception ignored) {}
    }

    private boolean keyguardLocked() {
        try {
            KeyguardManager km = (KeyguardManager)
                    getSystemService(KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Controlled end: a warning arrived. Expired ones are acked and
     * dropped; screen-off/locked queues until unlock (within expiry)
     * with a notification; otherwise pop the overlay now.
     */
    private void handleShowMessage(JSONObject cmd, String fromPeerId) {
        // v3.4.5: a rest page ended locally (or any stale overlay
        // state) must never swallow the next reminder.
        healStaleOverlayState();
        String requestId = cmd.optString("requestId", "");
        String text = cmd.optString("text", "").trim();
        String requester = cmd.optString("_from", fromPeerId);
        long expiresAt = cmd.optLong("expiresAt", 0);
        if (requestId.length() == 0 || text.length() == 0) return;
        synchronized (handledMessageIds) {
            if (handledMessageIds.contains(requestId)) return;
            handledMessageIds.add(requestId);
            while (handledMessageIds.size() > 30) {
                java.util.Iterator<String> it =
                        handledMessageIds.iterator();
                it.next();
                it.remove();
            }
        }
        if (expiresAt > 0 && System.currentTimeMillis() > expiresAt) {
            publishMessageAck(requestId, "expired", "", requester, text);
            return;
        }
        if (!screenOn() || keyguardLocked()) {
            queuedMessage = cmd;
            queuedMessageRequester = requester;
            postMessageNotification(text, requestId, false,
                    senderTitleOf(cmd));
            publishMessageAck(requestId, "queued",
                    "设备息屏/锁屏，亮屏解锁后显示", requester, text);
            return;
        }
        displayWarning(cmd, requester);
    }

    /** Sender's 家长自称 from the command (per-device, v2.5.2);
     *  old control ends send none -> default 家长. */
    private String senderTitleOf(JSONObject cmd) {
        String n = Config.sanitizeParentName(
                cmd.optString("senderTitle", ""));
        return n.length() > 0 ? n : Config.DEFAULT_PARENT_NAME;
    }

    /** Pop the warning now: accessibility overlay, else notification
     *  with full-screen intent. Acks displayed/failed either way. */
    private void displayWarning(JSONObject cmd, String requester) {
        final String requestId = cmd.optString("requestId", "");
        final String text = cmd.optString("text", "").trim();
        boolean vibrate = cmd.optBoolean("vibrate", true);
        boolean sound = cmd.optBoolean("sound", true);
        final String senderTitle = senderTitleOf(cmd);
        showingMessageId = requestId;
        showingMessageRequester = requester;
        showingMessageSender = senderTitle;
        showingMessageAt = System.currentTimeMillis();
        boolean shown = GuardAccessibilityService.showMessageOverlay(
                text, requestId, vibrate, sound, senderTitle,
                new GuardAccessibilityService.MessageCallback() {
                    @Override public void onMessageDone(String id,
                                                        String reason) {
                        onWarningDone(id, reason);
                    }
                });
        if (shown) {
            publishMessageAck(requestId, "displayed", "", requester, text);
            return;
        }
        // Accessibility off/unavailable: heads-up + full-screen intent.
        boolean notified = postMessageNotification(text, requestId,
                true, senderTitle);
        if (notified) {
            publishMessageAck(requestId, "displayed",
                    "无障碍未开启，改用全屏通知显示", requester, text);
            // If the full-screen activity never opens (OEM limits),
            // close the loop as timeout instead of hanging forever.
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (requestId.equals(showingMessageId)) {
                        onWarningDone(requestId, "timeout");
                    }
                }
            }, 65000L);
        } else {
            showingMessageId = "";
            showingMessageRequester = "";
            showingMessageSender = "";
            showingMessageAt = 0;
            publishMessageAck(requestId, "failed",
                    "无障碍未开启且通知权限未开，无法弹出提醒",
                    requester, text);
        }
    }

    /** Overlay/fallback finished: confirmed / timeout / replaced. */
    private void onWarningDone(String requestId, String reason) {
        if (!requestId.equals(showingMessageId)) return;
        String requester = showingMessageRequester;
        String sender = showingMessageSender.length() > 0
                ? showingMessageSender : Config.DEFAULT_PARENT_NAME;
        showingMessageId = "";
        showingMessageRequester = "";
        showingMessageSender = "";
        showingMessageAt = 0;
        cancelMessageNotification();
        String stage = "confirmed".equals(reason)
                ? "confirmed" : "timeout";
        publishMessageAck(requestId, stage,
                "replaced".equals(reason) ? "被新提醒替换" : "",
                requester, "");
        if ("confirmed".equals(stage)) {
            Rules.bumpCounter(this, "reminders_confirmed");
        }
        appendLog("💬 " + sender + "的提醒"
                + ("confirmed".equals(stage)
                        ? "已确认" : "超时未确认"));
    }

    /** MessageActivity (fallback) reports back here. */
    static void onFallbackMessageDone(final String requestId,
                                      final String reason) {
        GuardService s = instance;
        if (s == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                GuardService svc = instance;
                if (svc != null) svc.onWarningDone(requestId, reason);
            }
        });
    }

    private static final int MESSAGE_NOTIF_ID = 9100;

    private boolean postMessageNotification(String text, String requestId,
                                            boolean fullScreen,
                                            String senderTitle) {
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return false;
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(
                            android.Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            Intent open = new Intent(this, MessageActivity.class);
            open.putExtra(MessageActivity.EXTRA_TEXT, text);
            open.putExtra(MessageActivity.EXTRA_REQUEST_ID, requestId);
            open.putExtra(MessageActivity.EXTRA_SENDER_TITLE,
                    senderTitle);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 9100, open,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = new Notification.Builder(this, CH_ALERT)
                    .setContentTitle(
                            Config.reminderTitle(senderTitle))
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle()
                            .bigText(text))
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setPriority(Notification.PRIORITY_HIGH);
            if (fullScreen) b.setFullScreenIntent(pi, true);
            nm.notify(MESSAGE_NOTIF_ID, b.build());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void cancelMessageNotification() {
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(MESSAGE_NOTIF_ID);
        } catch (Exception ignored) {}
    }

    /** Poll hook: show a queued warning once screen is on + unlocked;
     *  drop + ack it if it expired while waiting. */
    private void checkQueuedMessage() {
        if (queuedMessage == null) return;
        long expiresAt = queuedMessage.optLong("expiresAt", 0);
        if (expiresAt > 0 && System.currentTimeMillis() > expiresAt) {
            String requestId = queuedMessage.optString("requestId", "");
            String text = queuedMessage.optString("text", "");
            String requester = queuedMessageRequester;
            queuedMessage = null;
            queuedMessageRequester = "";
            cancelMessageNotification();
            publishMessageAck(requestId, "expired", "", requester, text);
            return;
        }
        if (screenOn() && !keyguardLocked()) {
            JSONObject cmd = queuedMessage;
            String requester = queuedMessageRequester;
            queuedMessage = null;
            queuedMessageRequester = "";
            cancelMessageNotification();
            displayWarning(cmd, requester);
        }
    }

    private void appendLog(String line) {
        appendLog(this, line);
    }

    static void appendLog(Context ctx, String line) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
        String old = Config.prefs(ctx).getString("event_log", "");
        String updated = time + "  " + line + (old.length() > 0 ? "\n" + old : "");
        String[] lines = updated.split("\n");
        if (lines.length > 60) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 60; i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines[i]);
            }
            updated = sb.toString();
        }
        Config.prefs(ctx).edit().putString("event_log", updated).apply();
    }

    private void postAlertNotification(String title, String text, int id) {
        // Settings toggle: alerts still land in the event log either way.
        if (!Config.notifyAlerts(this)) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH_ALERT)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try { nm.notify(id, n); } catch (Exception ignored) {}
    }

    // ---------- controlled end: detect + publish + enforce ----------

    private final Runnable pollRunnable = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            try {
                // Revive dead transport threads; drop half-open MQTT.
                if (writerThread == null || !writerThread.isAlive()) {
                    startWriter();
                }
                connectLoop();
                MqttClient m = mqtt;
                if (m != null && m.isStale(45000)) {
                    try { m.disconnect(); } catch (Exception ignored) {}
                    if (mqtt == m) {
                        mqtt = null;
                        mqttConnected = false;
                        connectedSince = 0;
                        currentBroker = "";
                    }
                    backoffSec = 2;
                    connectLoop();
                }
                if (!Config.TRANSPORT_INTERNET.equals(
                        Config.transportMode(GuardService.this))) {
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastLanMaintenanceAt >= 3000) {
                        lastLanMaintenanceAt = nowMs;
                        lanMaintenance();
                    }
                    if ((lanServerThread == null || !lanServerThread.isAlive()
                            || lanBeaconThread == null
                            || !lanBeaconThread.isAlive())
                            && nowMs - lastLanRestartAt > 10000) {
                        lastLanRestartAt = nowMs;
                        stopLan();
                        startLan();
                    }
                }
                if (Config.isControl(GuardService.this)) {
                    checkOffline();
                    checkBriefing();
                    if (System.currentTimeMillis() - lastShotCleanupAt > 60000) {
                        cleanupExpiredScreenshots(GuardService.this);
                    }
                } else {
                    flushTamper();
                    checkQueuedMessage();
                    tickRules();
                    refreshVisibleApps();
                    String pkg = foregroundFromUsageStats();
                    if (pkg != null && pkg.length() > 0) handleForeground(pkg, false);
                    long now = System.currentTimeMillis();
                    if (now - lastHeartbeat >= 10000) {
                        lastHeartbeat = now;
                        publishState("state");
                    }
                }
            } catch (Exception ignored) {}
            handler.postDelayed(this, 1000);
        }
    };

    private void checkOffline() {
        // Do not blame the Pad for silence while the control end itself
        // was disconnected/killed in background: only declare offline
        // after a transport has been continuously up for >=30s (during
        // which report_now + 10s heartbeats should have arrived). In
        // lan-only mode the service uptime is the reference; a device
        // with a live LAN link is by definition online.
        if (!networkAvailable) return; // our network is down, not the Pad
        boolean lanOnly = Config.TRANSPORT_LAN.equals(Config.transportMode(this));
        boolean mqttGrace = mqttConnected && connectedSince > 0
                && System.currentTimeMillis() - connectedSince >= 30000;
        if (!mqttGrace
                && !(lanOnly
                        && System.currentTimeMillis() - serviceStartAt >= 30000)) {
            return;
        }
        JSONObject devices;
        try { devices = new JSONObject(Config.devicesJson(this)); }
        catch (Exception e) { return; }
        boolean changed = false;
        java.util.Iterator<String> keys = devices.keys();
        while (keys.hasNext()) {
            String deviceId = keys.next();
            JSONObject entry = devices.optJSONObject(deviceId);
            if (entry == null) continue;
            if (entry.optBoolean("role_switched", false)) continue;
            if (lanConnectedTo(deviceId)) continue;
            long lastSeen = entry.optLong("last_seen", 0);
            if (lastSeen == 0) continue;
            long silentMs = System.currentTimeMillis() - lastSeen;
            if (silentMs > 60000 && !entry.optBoolean("offline_notified", false)) {
                String name = entry.optString("name", "设备");
                try { entry.put("offline_notified", true); } catch (Exception ignored) {}
                changed = true;
                appendLog("【" + name + "】⚠ 已离线（超过 60 秒无上报，可能被划掉/强停或断网）");
                int notifId = 2000 + Math.abs(deviceId.hashCode() % 500) * 4;
                if (Config.offlineAlerts(this)) postAlertNotification(name + "已离线（可能被划掉/强停）",
                        "超过 60 秒没有收到「" + name + "」上报", notifId);
            }
        }
        if (changed) {
            Config.setDevicesJson(this, devices.toString());
            broadcastUpdate();
        }
    }

    private String foregroundFromUsageStats() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
            if (usm == null) return null;
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(now - 15000, now);
            UsageEvents.Event event = new UsageEvents.Event();
            String last = null;
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                int t = event.getEventType();
                if (t == UsageEvents.Event.ACTIVITY_RESUMED
                        || t == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    last = event.getPackageName();
                }
            }
            return last;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Packages that must never be blacklisted or remotely closed: our own
     * app, system Settings, SystemUI, package installers, and the launcher.
     * Blacklisting Settings (easy to do by accident from the control end
     * while it is the foreground app during setup) would bounce every
     * settings visit to HOME and look like an infinite-minimize loop.
     */
    boolean isProtectedPackage(String pkg) {
        if (pkg == null || pkg.length() == 0) return true;
        if (pkg.equals(getPackageName())) return true;
        if ("com.android.settings".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.miui.securitycenter".equals(pkg)
                || "com.miui.packageinstaller".equals(pkg)
                || "com.android.packageinstaller".equals(pkg)
                || "com.google.android.packageinstaller".equals(pkg)
                || "com.miui.home".equals(pkg)
                || "com.android.permissioncontroller".equals(pkg)
                || "com.google.android.permissioncontroller".equals(pkg)
                || "com.android.phone".equals(pkg)
                || "com.android.server.telecom".equals(pkg)
                || "com.android.incallui".equals(pkg)
                || pkg.startsWith("com.android.inputmethod")
                || pkg.contains(".ime.")
                || pkg.endsWith(".ime")
                || pkg.contains("launcher")) {
            return true;
        }
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = getPackageManager()
                    .resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null
                    && pkg.equals(ri.activityInfo.packageName)) {
                return true;
            }
        } catch (Exception ignored) {}
        try {
            String ime = android.provider.Settings.Secure.getString(
                    getContentResolver(),
                    android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && ime.startsWith(pkg + "/")) return true;
        } catch (Exception ignored) {}
        return false;
    }

    /** Drop any protected packages that somehow got into the blacklist. */
    private Set<String> cleanBlacklist() {
        Set<String> set = Config.blacklist(this);
        boolean changed = false;
        java.util.Iterator<String> it = set.iterator();
        while (it.hasNext()) {
            if (isProtectedPackage(it.next())) {
                it.remove();
                changed = true;
            }
        }
        if (changed) Config.setBlacklist(this, set);
        return set;
    }

    void handleForeground(String pkg, boolean instant) {
        handleForeground(pkg, instant, "");
    }

    /**
     * Foreground tracking with Recents/overview detection. Swiping up and
     * staying in Recents shows app thumbnails — very different from the
     * home screen — so it is reported as its own state (RECENTS_LABEL +
     * "recents":true) and the control end alerts once per entry.
     * Detection: accessibility TYPE_WINDOW_STATE_CHANGED package+class
     * (e.g. com.miui.home / com.miui.home.recents.RecentsActivity on
     * Xiaomi, Quickstep RecentsActivity on AOSP), backed up by window
     * root class names in refreshVisibleApps(). UsageStats polling has
     * no class name and reports the launcher package while in Recents,
     * so a class-less launcher sighting must not downgrade recents to
     * 桌面； only a real home/launcher class or a regular app exits it.
     */
    void handleForeground(String pkg, boolean instant, String className) {
        if (pkg == null || pkg.length() == 0) return;
        String cls = className == null ? "" : className;
        if (cls.length() > 0) {
            lastWindowPkg = pkg;
            lastWindowClass = cls;
        }
        if (isRecentsWindow(pkg, cls)) {
            enterRecents(pkg);
            return;
        }
        if (pkg.equals(getPackageName())) {
            inRecents = false;
            // Our own UI: report as such but never blacklist ourselves.
            if (!pkg.equals(currentPackage)
                    || !currentLabel.startsWith("学伴守护")) {
                currentPackage = pkg;
                currentLabel = "学伴守护（设置界面）";
                currentSince = System.currentTimeMillis();
                publishState("state");
            }
            return;
        }
        if (isLauncherOrSystemUiPkg(pkg)) {
            if (inRecents && !isHomeClass(cls)) {
                // UsageStats poll / SystemUI overlay while in Recents:
                // keep the recents state until a real home class or a
                // regular app comes foreground.
                return;
            }
            boolean wasRecents = inRecents;
            inRecents = false;
            if (wasRecents || !pkg.equals(currentPackage)
                    || RECENTS_LABEL.equals(currentLabel)) {
                currentPackage = pkg;
                currentLabel = labelFor(pkg);
                currentSince = System.currentTimeMillis();
                publishState("state");
                broadcastUpdate();
            }
            return;
        }
        inRecents = false;
        boolean changed = !pkg.equals(currentPackage)
                || RECENTS_LABEL.equals(currentLabel);
        if (changed) {
            currentPackage = pkg;
            currentLabel = labelFor(pkg);
            currentSince = System.currentTimeMillis();
            publishState("state");
            broadcastUpdate();
        }
        // Blacklist enforcement on every sighting, not only on change.
        // Master switch off = list kept but not enforced (v2.4).
        if (Config.blacklistEnabled(this)
                && !isProtectedPackage(pkg) && cleanBlacklist().contains(pkg)) {
            long now = System.currentTimeMillis();
            closeApp(pkg);
            if (now - lastAlertAt > 5000 || !pkg.equals(lastAlertPkg)) {
                lastAlertAt = now;
                lastAlertPkg = pkg;
                publishState("alert");
            }
        }
    }

    private void enterRecents(String pkg) {
        boolean changed = !inRecents || !pkg.equals(currentPackage);
        inRecents = true;
        if (changed) {
            recentsSince = System.currentTimeMillis();
            currentPackage = pkg;
            currentLabel = RECENTS_LABEL;
            currentSince = recentsSince;
            publishState("state");
            broadcastUpdate();
        }
    }

    private boolean isLauncherOrSystemUiPkg(String pkg) {
        return "com.android.systemui".equals(pkg)
                || "com.miui.home".equals(pkg)
                || pkg.contains("launcher")
                || pkg.endsWith(".home");
    }

    /** Recents/overview window of a launcher or SystemUI. Class-name
     *  keywords cover Xiaomi (RecentsActivity), AOSP Quickstep
     *  (RecentsActivity), Samsung/OPPO/vivo overview variants. */
    static boolean isRecentsWindow(String pkg, String className) {
        if (pkg == null || className == null || className.length() == 0) {
            return false;
        }
        boolean host = "com.android.systemui".equals(pkg)
                || "com.miui.home".equals(pkg)
                || pkg.contains("launcher")
                || pkg.endsWith(".home")
                || pkg.contains("quickstep");
        if (!host) return false;
        String cls = className.toLowerCase(Locale.US);
        return cls.contains("recents")
                || cls.contains("overview")
                || cls.contains("recenttask")
                || cls.contains("taskswitch")
                || cls.contains("multitask")
                || cls.contains("recentapps");
    }

    /** A real home-screen class (exits recents), as opposed to a
     *  class-less UsageStats sighting or a SystemUI overlay. */
    private boolean isHomeClass(String className) {
        if (className == null || className.length() == 0) return false;
        String cls = className.toLowerCase(Locale.US);
        if (cls.contains("recents") || cls.contains("overview")) return false;
        return cls.contains("launcher") || cls.endsWith(".home")
                || cls.contains(".home.") || cls.contains("homescreen");
    }

    // ---------- multi-window (split-screen / floating / PiP / clones) ----------

    private static class VisibleApp {
        String pkg;
        String label;
        boolean focused;
        int areaPercent;
        int windowType;
        int windowCount;
    }

    private List<VisibleApp> collectVisibleApps() {
        Map<String, VisibleApp> byPkg = new LinkedHashMap<String, VisibleApp>();
        GuardAccessibilityService a11y = GuardAccessibilityService.instance;
        if (a11y == null) return new ArrayList<VisibleApp>(byPkg.values());
        List<AccessibilityWindowInfo> windows;
        try {
            windows = a11y.getWindows();
        } catch (Exception e) {
            return new ArrayList<VisibleApp>(byPkg.values());
        }
        if (windows == null) return new ArrayList<VisibleApp>(byPkg.values());
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        long screenArea = Math.max(1L, (long) screenW * screenH);
        for (AccessibilityWindowInfo w : windows) {
            try {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null || root.getPackageName() == null) continue;
                String pkg = root.getPackageName().toString();
                if (pkg.length() == 0 || pkg.equals(getPackageName())) continue;
                if (pkg.equals("com.android.systemui")
                        || pkg.contains("launcher") || pkg.equals("com.miui.home")) continue;
                Rect bounds = new Rect();
                w.getBoundsInScreen(bounds);
                long area = (long) Math.max(0, bounds.width())
                        * Math.max(0, bounds.height());
                int pct = (int) Math.min(100, area * 100 / screenArea);
                if (pct < 2) continue; // tiny overlay noise
                VisibleApp existing = byPkg.get(pkg);
                if (existing == null) {
                    VisibleApp va = new VisibleApp();
                    va.pkg = pkg;
                    va.label = labelFor(pkg);
                    va.focused = w.isFocused() || w.isActive();
                    va.areaPercent = pct;
                    va.windowType = w.getType();
                    va.windowCount = 1;
                    byPkg.put(pkg, va);
                } else {
                    // Same package in another window: cloned/dual-open app or
                    // a second window. Keep one entry, note the count.
                    existing.windowCount++;
                    existing.focused = existing.focused || w.isFocused() || w.isActive();
                    existing.areaPercent = Math.min(100,
                            Math.max(existing.areaPercent, pct));
                }
            } catch (Exception ignored) {}
        }
        List<VisibleApp> list = new ArrayList<VisibleApp>(byPkg.values());
        Collections.sort(list, new Comparator<VisibleApp>() {
            @Override public int compare(VisibleApp a, VisibleApp b) {
                if (a.focused != b.focused) return a.focused ? -1 : 1;
                return b.areaPercent - a.areaPercent;
            }
        });
        return list;
    }

    private JSONArray visibleAppsJson() {
        JSONArray arr = new JSONArray();
        try {
            if (inRecents) {
                JSONObject r = new JSONObject();
                r.put("label", RECENTS_LABEL);
                r.put("package", "__recents__");
                r.put("focused", true);
                r.put("areaPercent", 100);
                r.put("windowType", 0);
                r.put("windowCount", 1);
                arr.put(r);
            }
            for (VisibleApp va : collectVisibleApps()) {
                JSONObject o = new JSONObject();
                o.put("label", va.label + (va.windowCount > 1
                        ? "（多开×" + va.windowCount + "）" : ""));
                o.put("package", va.pkg);
                o.put("focused", va.focused);
                o.put("areaPercent", va.areaPercent);
                o.put("windowType", va.windowType);
                o.put("windowCount", va.windowCount);
                o.put("protected", isProtectedPackage(va.pkg));
                arr.put(o);
            }
        } catch (Exception ignored) {}
        return arr;
    }

    /** Any accessibility window whose root is a Recents/overview UI? */
    private boolean recentsWindowPresent() {
        GuardAccessibilityService a11y = GuardAccessibilityService.instance;
        if (a11y == null) return false;
        try {
            List<AccessibilityWindowInfo> windows = a11y.getWindows();
            if (windows == null) return false;
            for (AccessibilityWindowInfo w : windows) {
                try {
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root == null || root.getPackageName() == null) continue;
                    String pkg = root.getPackageName().toString();
                    CharSequence cls = root.getClassName();
                    if (isRecentsWindow(pkg, cls == null ? "" : cls.toString())) {
                        return true;
                    }
                    // Some OEMs title the recents window instead.
                    CharSequence title = w.getTitle();
                    if (title != null && isLauncherOrSystemUiPkg(pkg)) {
                        String t = title.toString();
                        if (t.contains("最近任务") || t.contains("多任务")
                                || t.toLowerCase(Locale.US).contains("recents")) {
                            return true;
                        }
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Detect visible-set changes, publish, and enforce blacklist on ANY window. */
    void refreshVisibleApps() {
        long now = System.currentTimeMillis();
        if (now - lastVisibleCheckAt < 250) return;
        lastVisibleCheckAt = now;
        // Backup recents detection from window roots (in case the
        // window-state event was missed), and exit when a regular app
        // is clearly full-screen focused again.
        if (recentsWindowPresent()) {
            enterRecents(currentPackage.length() > 0
                    && isLauncherOrSystemUiPkg(currentPackage)
                    ? currentPackage : "com.miui.home");
        }
        List<VisibleApp> visible = collectVisibleApps();
        if (inRecents
                && !isRecentsWindow(lastWindowPkg, lastWindowClass)) {
            // App windows behind Recents thumbnails can still look
            // focused/full-screen; only trust that as an exit when the
            // last window-state event was not itself Recents.
            for (VisibleApp va : visible) {
                if (va.focused && va.areaPercent >= 85) {
                    inRecents = false;
                    break;
                }
            }
        }
        if (visible.isEmpty() && !inRecents) return;
        StringBuilder sig = new StringBuilder(inRecents ? "R;" : "");
        for (VisibleApp va : visible) {
            sig.append(va.pkg).append(':').append(va.focused ? 1 : 0)
                    .append(':').append(va.areaPercent / 5).append(':')
                    .append(va.windowCount).append(';');
        }
        boolean changed = !sig.toString().equals(lastVisibleSignature);
        lastVisibleSignature = sig.toString();
        if (changed) publishState("state");
        // Blacklist: any visible window counts, focused or not.
        // Master switch off = no auto-close/alert, list retained.
        if (!Config.blacklistEnabled(this)) return;
        Set<String> blacklist = cleanBlacklist();
        for (VisibleApp va : visible) {
            if (!isProtectedPackage(va.pkg) && blacklist.contains(va.pkg)) {
                boolean partial = va.areaPercent < 85 || visible.size() > 1;
                String note = partial ? "分屏/小窗中发现" : "";
                currentPackage = va.pkg;
                currentLabel = va.label;
                closeApp(va.pkg);
                if (now - lastAlertAt > 5000 || !va.pkg.equals(lastAlertPkg)) {
                    lastAlertAt = now;
                    lastAlertPkg = va.pkg;
                    publishState("alert", note);
                }
                break;
            }
        }
    }

    private String labelFor(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            if (label != null && label.length() > 0) return label.toString();
        } catch (Exception ignored) {}
        if (pkg.contains("launcher") || pkg.contains("home")) return "桌面";
        return pkg;
    }

    private boolean screenOn() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isInteractive();
        } catch (Exception e) {
            return true;
        }
    }

    private int batteryPercent() {
        try {
            Intent i = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return -1;
            int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level < 0 || scale <= 0) return -1;
            return (int) (level * 100f / scale);
        } catch (Exception e) {
            return -1;
        }
    }

    // ---------- app icons (v2.4) ----------
    // Controlled end renders launcher icons to small PNGs, cached by
    // package. State carries icon hashes every time but the icon
    // payloads only when the visible package set changes; the control
    // end caches by package and requests any it is missing, so
    // heartbeats stay tiny on both LAN and MQTT.

    private final java.util.Map<String, String> iconCache =
            new java.util.HashMap<String, String>();
    private String lastIconSignature = "";
    private final java.util.Map<String, Long> iconRequestAt =
            new java.util.HashMap<String, Long>();

    private String iconB64(String pkg, int sizePx) {
        if (pkg == null || pkg.length() == 0 || pkg.startsWith("__")) {
            return "";
        }
        String key = pkg + "@" + sizePx;
        synchronized (iconCache) {
            String hit = iconCache.get(key);
            if (hit != null) return hit;
        }
        String out = "";
        try {
            Drawable d = getPackageManager().getApplicationIcon(pkg);
            Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx,
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            d.setBounds(0, 0, sizePx, sizePx);
            d.draw(canvas);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
            bmp.recycle();
            out = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
            if (out.length() > 45000) out = ""; // pathological icon: skip
        } catch (Exception ignored) {}
        synchronized (iconCache) { iconCache.put(key, out); }
        return out;
    }

    /** Add iconHashes (+ icons payload on package-set change) to state. */
    private void addIcons(JSONObject obj, JSONArray visible) {
        try {
            java.util.LinkedHashSet<String> pkgs =
                    new java.util.LinkedHashSet<String>();
            if (currentPackage != null && currentPackage.length() > 0
                    && !inRecents) {
                pkgs.add(currentPackage);
            }
            if (visible != null) {
                for (int i = 0; i < visible.length(); i++) {
                    JSONObject o = visible.optJSONObject(i);
                    if (o == null) continue;
                    String pkg = o.optString("package", "");
                    if (pkg.length() > 0 && !pkg.startsWith("__")) {
                        pkgs.add(pkg);
                    }
                }
            }
            JSONObject hashes = new JSONObject();
            for (String pkg : pkgs) {
                String b64 = iconB64(pkg, 96);
                if (b64.length() > 0) {
                    hashes.put(pkg, Crypto.sha256Hex(b64).substring(0, 16));
                }
            }
            obj.put("iconHashes", hashes);
            String sig = pkgs.toString();
            if (!sig.equals(lastIconSignature)) {
                lastIconSignature = sig;
                JSONObject icons = new JSONObject();
                for (String pkg : pkgs) {
                    String b64 = iconB64(pkg, 96);
                    if (b64.length() > 0) icons.put(pkg, b64);
                }
                if (icons.length() > 0) obj.put("icons", icons);
            }
        } catch (Exception ignored) {}
    }

    /** Control end: store icons from a state/app_icons message and
     *  request any whose hash we do not have cached. */
    private void ingestIcons(JSONObject obj, String deviceId) {
        try {
            JSONObject icons = obj.optJSONObject("icons");
            if (icons != null) {
                java.util.Iterator<String> it = icons.keys();
                while (it.hasNext()) {
                    String pkg = it.next();
                    Config.cacheIcon(this, pkg, icons.optString(pkg, ""));
                }
            }
            JSONObject hashes = obj.optJSONObject("iconHashes");
            if (hashes == null || deviceId == null
                    || deviceId.length() == 0) return;
            JSONArray missing = new JSONArray();
            java.util.Iterator<String> it = hashes.keys();
            long now = System.currentTimeMillis();
            while (it.hasNext()) {
                String pkg = it.next();
                if (hashes.optString(pkg, "")
                        .equals(Config.cachedIconHash(this, pkg))) continue;
                Long last = iconRequestAt.get(deviceId + "|" + pkg);
                if (last != null && now - last < 60000) continue;
                iconRequestAt.put(deviceId + "|" + pkg, now);
                missing.put(pkg);
            }
            if (missing.length() > 0) {
                JSONObject cmd = new JSONObject();
                cmd.put("action", "icon_request");
                cmd.put("packages", missing);
                cmd.put("targetDeviceId", deviceId);
                cmd.put("ts", now);
                publishEncrypted(Config.cmdTopic(this), cmd.toString(),
                        "command");
            }
        } catch (Exception ignored) {}
    }

    private String lastDomainRecorded = "";
    private long lastDomainRecordedAt;

    private void recordDomain(String url) {
        try {
            String domain = url.split("/")[0];
            long now = System.currentTimeMillis();
            if (domain.equals(lastDomainRecorded)
                    && now - lastDomainRecordedAt < 60000) return;
            lastDomainRecorded = domain;
            lastDomainRecordedAt = now;
            String day = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date(now));
            org.json.JSONObject all = new org.json.JSONObject(
                    Config.prefs(this).getString(
                            "domain_stats", "{}"));
            org.json.JSONObject today = all.optJSONObject(day);
            if (today == null) today = new org.json.JSONObject();
            today.put(domain, today.optInt(domain, 0) + 1);
            java.util.List<String> keys = new ArrayList<String>();
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) keys.add(it.next());
            for (String k : keys) {
                try {
                    long ts = new java.text.SimpleDateFormat(
                            "yyyy-MM-dd", java.util.Locale.US)
                            .parse(k).getTime();
                    if (now - ts > 2L * 86400000L) all.remove(k);
                } catch (Exception ignored) {}
            }
            all.put(day, today);
            Config.prefs(this).edit()
                    .putString("domain_stats", all.toString()).apply();
        } catch (Exception ignored) {}
    }

    private JSONArray topDomainsJson() {
        JSONArray out = new JSONArray();
        try {
            String day = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date());
            org.json.JSONObject all = new org.json.JSONObject(
                    Config.prefs(this).getString(
                            "domain_stats", "{}"));
            final org.json.JSONObject today = all.optJSONObject(day);
            if (today == null) return out;
            java.util.List<String> domains =
                    new ArrayList<String>();
            java.util.Iterator<String> it = today.keys();
            while (it.hasNext()) domains.add(it.next());
            java.util.Collections.sort(domains,
                    new java.util.Comparator<String>() {
                        @Override public int compare(String a, String b) {
                            return today.optInt(b, 0)
                                    - today.optInt(a, 0);
                        }
                    });
            for (int i = 0; i < domains.size() && i < 8; i++) {
                JSONObject o = new JSONObject();
                o.put("domain", domains.get(i));
                o.put("count", today.optInt(domains.get(i), 0));
                out.put(o);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void publishState(String type) {
        publishState(type, "");
    }

    private void publishState(String type, String note) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", type);
            if (note != null && note.length() > 0) obj.put("note", note);
            JSONArray visible = visibleAppsJson();
            obj.put("visibleApps", visible);
            addIcons(obj, visible);
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("device", Config.deviceName(this));
            obj.put("pkg", currentPackage);
            obj.put("pkgProtected", isProtectedPackage(currentPackage));
            obj.put("recents", inRecents);
            obj.put("label", inRecents ? RECENTS_LABEL
                    : currentLabel.length() > 0 ? currentLabel : "（等待检测）");
            obj.put("since", currentSince);
            obj.put("screen", screenOn());
            obj.put("battery", batteryPercent());
            obj.put("blacklistEnabled", Config.blacklistEnabled(this));
            obj.put("blacklistCount", cleanBlacklist().size());
            obj.put("pwEpoch", Config.pwEpoch(this));
            obj.put("appVersionCode", appVersionCode());
            obj.put("opPinVersion", Config.opPinVersion(this));
            obj.put("opPinOrigin", Config.opPinOrigin(this));
            obj.put("opPinEnabled", Config.opPinEnabled(this));
            obj.put("commModeVersion", Config.commModeVersion(this));
            obj.put("commModeOrigin", Config.commModeOrigin(this));
            obj.put("commMode", Config.transportMode(this));
            JSONObject myRules = Rules.get(this, Config.deviceId(this));
            obj.put("rulesVersion", myRules.optLong("version", 0));
            obj.put("studyOn", myRules.optBoolean("studyOn", false));
            String browserUrl = GuardAccessibilityService
                    .currentBrowserUrl(currentPackage);
            if (browserUrl.length() > 0) {
                obj.put("browserUrl", browserUrl);
                recordDomain(browserUrl);
            }
            obj.put("topDomains", topDomainsJson());
            obj.put("usageToday", Rules.usageTodayJson(this));
            obj.put("weekTotals", Rules.weekTotalsJson(this));
            obj.put("blockedToday", Rules.counterToday(this, "blocked"));
            obj.put("remindersConfirmedToday",
                    Rules.counterToday(this, "reminders_confirmed"));
            obj.put("restUntil", Config.prefs(this).getLong("rest_until", 0));
            // v3.4.5: pomodoro state for the monitor-side badge.
            try {
                String pomoRaw = Config.prefs(this).getString("pomo", "");
                if (pomoRaw.length() > 0) {
                    JSONObject pomo = new JSONObject(pomoRaw);
                    obj.put("pomoPhase", pomo.optString("phase", ""));
                    obj.put("pomoEndAt", pomo.optLong("phaseEndAt", 0));
                    obj.put("pomoCycle", pomo.optInt("cycle", 1));
                }
            } catch (Exception ignored) {}
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.stateTopic(this), obj.toString(), type);
        } catch (Exception ignored) {}
    }

    private void publishAck(String msg) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "ack");
            obj.put("msg", msg);
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("device", Config.deviceName(this));
            obj.put("pkg", currentPackage);
            obj.put("pkgProtected", isProtectedPackage(currentPackage));
            obj.put("recents", inRecents);
            obj.put("label", inRecents ? RECENTS_LABEL : currentLabel);
            obj.put("since", currentSince);
            obj.put("screen", screenOn());
            obj.put("battery", batteryPercent());
            obj.put("blacklistEnabled", Config.blacklistEnabled(this));
            obj.put("blacklistCount", cleanBlacklist().size());
            obj.put("pwEpoch", Config.pwEpoch(this));
            obj.put("appVersionCode", appVersionCode());
            obj.put("opPinVersion", Config.opPinVersion(this));
            obj.put("opPinOrigin", Config.opPinOrigin(this));
            obj.put("opPinEnabled", Config.opPinEnabled(this));
            obj.put("commModeVersion", Config.commModeVersion(this));
            obj.put("commModeOrigin", Config.commModeOrigin(this));
            obj.put("commMode", Config.transportMode(this));
            obj.put("visibleApps", visibleAppsJson());
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.stateTopic(this), obj.toString(), "ack");
        } catch (Exception ignored) {}
    }

    /** Real versionCode from the package, never hardcoded
     *  (hardcoded values went stale in v3.4.3/v3.4.7). */
    private int cachedVersionCode = -1;
    private int appVersionCode() {
        if (cachedVersionCode < 0) {
            try {
                cachedVersionCode = getPackageManager()
                        .getPackageInfo(getPackageName(), 0).versionCode;
            } catch (Exception e) {
                cachedVersionCode = 0;
            }
        }
        return cachedVersionCode;
    }

    // ---------- close an app for real, incl. floating/PiP (v3.4.0) ----------
    // Step machine: try one method, poll-verify the window is really
    // gone (two consecutive "not visible" checks), only then move on.
    // Every attempt is logged with the window snapshot, and the ack
    // carries a plain-language reason. See GuardAccessibilityService
    // for why v3.3.5 failed (overlay window type missed, out-of-
    // display swipe endpoints, HOME cancelling the swipe, system-
    // drawn close X not searched) and for the honest ROM limits:
    // no public API force-stops another app, and Settings force-stop
    // automation is deliberately not done (anti-tamper bounce +
    // maintenance-mode interplay + OEM UI variance).

    private static final int STEP_DISMISS = 0;
    private static final int STEP_HOME_KILL = 1;
    private static final int STEP_TAP_CENTER = 2;
    private static final int STEP_TAP_TOPBAR = 3;
    private static final int STEP_FLING_SIDE = 4;
    private static final int STEP_FLING_BOTTOM = 5;
    private static final int STEP_FLING_TOPBAR = 6;
    private static final int STEP_TAP_CORNER = 7;
    private static final int STEP_OPEN_THEN_BACK = 8;
    private static final int STEP_RECENTS_UP = 9;
    private static final int STEP_RECENTS_SIDE = 10;
    private static final int STEP_FINAL_KILL = 11;

    private static final String[] STEP_NAMES = {
            "节点关闭", "退回桌面（最小化）", "点开小窗控制条后关闭",
            "点小窗标题条后关闭", "把小窗甩到侧边", "把小窗甩到底部",
            "拖小窗标题条甩到侧边", "点小窗右上角关闭处",
            "打开应用后退出", "多任务界面上划卡片",
            "多任务界面横划卡片", "再次结束后台"};

    /** Close sequences already running, by package (blacklist
     *  enforcement re-fires on every sighting; late callers' callbacks
     *  are queued onto the running sequence instead of being told a
     *  false "already closed"). */
    private final Map<String, CloseTask> closingTasks =
            new HashMap<String, CloseTask>();

    private class CloseTask {
        final String pkg;
        final String label;
        final java.util.List<java.util.function.Consumer<Boolean>>
                doneCallbacks =
                new ArrayList<java.util.function.Consumer<Boolean>>();
        final java.util.List<java.util.function.Consumer<String>>
                reasonCallbacks =
                new ArrayList<java.util.function.Consumer<String>>();
        final StringBuilder trail = new StringBuilder();
        int step = -1;
        int seqIdx = -1;
        int[] sequence;
        boolean recentsTried;
        boolean sawWindow;
        /** No window seen but pkg is the reported foreground app:
         *  possibly an overlay a11y can't attribute. Don't declare
         *  success until HOME/kill + a Recents card check ran. */
        boolean needRecentsCheck;
        /** Recents was actually opened and searched for the card. */
        boolean recentsChecked;
        boolean finished;
        int goneChecks;
        /** v3.4.2: gentle close already retried once. */
        boolean gentleRetried;
        /** v3.4.2: gentle close shrank the app into a floating
         *  window, so the task-close sequence took over. */
        boolean escalatedToFloating;

        CloseTask(String pkg) {
            this.pkg = pkg;
            this.label = labelFor(pkg);
        }
    }

    private void closeApp(final String pkg) {
        closeApp(pkg, null, null);
    }

    private void closeApp(final String pkg,
                          final java.util.function.Consumer<Boolean> onDone) {
        closeApp(pkg, onDone, null);
    }

    /**
     * Close pkg for real, including floating/PiP mini-windows.
     * onDone: true only when verified no longer visible.
     * onReason: plain-language detail for the ack (which method
     * worked, or what was tried + the window snapshot).
     */
    private void closeApp(final String pkg,
                          final java.util.function.Consumer<Boolean> onDone,
                          final java.util.function.Consumer<String> onReason) {
        if (pkg == null || pkg.length() == 0
                || isProtectedPackage(pkg)) {
            if (onReason != null) onReason.accept("系统应用不能关闭");
            if (onDone != null) onDone.accept(Boolean.FALSE);
            return;
        }
        handler.post(new Runnable() {
            @Override public void run() {
                CloseTask task;
                synchronized (closingTasks) {
                    task = closingTasks.get(pkg);
                    if (task == null) {
                        task = new CloseTask(pkg);
                        closingTasks.put(pkg, task);
                    } else {
                        if (onDone != null) task.doneCallbacks.add(onDone);
                        if (onReason != null) {
                            task.reasonCallbacks.add(onReason);
                        }
                        return;
                    }
                }
                if (onDone != null) task.doneCallbacks.add(onDone);
                if (onReason != null) task.reasonCallbacks.add(onReason);
                int state = GuardAccessibilityService
                        .packageWindowState(pkg);
                task.sawWindow = state == 1;
                // v3.4.2: match the method to the window form.
                // Normal fullscreen / split-screen apps get the
                // original gentle close (HOME minimize only, v3.4.7: no background kill) —
                // v3.4.1 sent every app through the recents-card
                // task kill, which is far too aggressive for an
                // ordinary fullscreen app. Only a floating / PiP /
                // freeform small window goes straight for the task
                // card (the method that finally closed the 豆包
                // mini-window on the real device). If the gentle
                // close merely shrinks the app into a small window
                // (豆包 on Xiaomi does exactly that), nextCloseStep
                // escalates to the task-close sequence then.
                int kind = GuardAccessibilityService
                        .packageWindowKind(pkg);
                String form;
                if (kind == 2) {
                    form = "小窗/画中画，直接关任务";
                    task.sequence = floatingCloseSequence();
                } else if (kind == 1) {
                    form = "全屏/分屏，只退回桌面最小化，不结束后台";
                    task.sequence = new int[]{STEP_HOME_KILL};
                } else if (kind == 0 && !pkg.equals(currentPackage)) {
                    // No window and not the reported foreground app:
                    // already gone, nothing to force-close.
                    finishClose(task, true, "已不在屏幕上");
                    return;
                } else if (kind == 0) {
                    // Foreground claims this app but no window can
                    // be attributed (possible overlay): gentle
                    // first, then one recents-card check.
                    // v3.4.7: no recents-card kill for a normal
                    // app — HOME minimize is enough; the card
                    // swipe is reserved for floating/PiP.
                    form = "窗口不明确，只退回桌面最小化";
                    task.sequence = new int[]{STEP_HOME_KILL};
                } else {
                    // No accessibility: only HOME + kill can run.
                    form = "无障碍未连接，只退回桌面最小化";
                    task.sequence = new int[]{STEP_HOME_KILL};
                }
                task.needRecentsCheck = state == 0
                        && pkg.equals(currentPackage);
                appendLog("🚫 尝试关闭「" + task.label + "」（" + form
                        + "）窗口："
                        + GuardAccessibilityService.describeWindows(pkg));
                nextCloseStep(task);
            }
        });
    }

    /** Task-close sequence for floating/PiP/freeform windows:
     *  recents card first (what worked on the real device), then
     *  window-level fallbacks. Never used for a normal fullscreen
     *  or split-screen window unless a gentle close shrank it
     *  into a small window first (v3.4.2). */
    private static int[] floatingCloseSequence() {
        return new int[]{
                STEP_RECENTS_UP, STEP_RECENTS_SIDE,
                STEP_HOME_KILL, STEP_DISMISS,
                STEP_TAP_CENTER, STEP_TAP_TOPBAR,
                STEP_FLING_SIDE, STEP_FLING_BOTTOM,
                STEP_FLING_TOPBAR, STEP_TAP_CORNER,
                STEP_OPEN_THEN_BACK, STEP_FINAL_KILL};
    }

    private void nextCloseStep(final CloseTask task) {
        if (task.finished) return;
        task.seqIdx++;
        task.step = task.sequence == null
                || task.seqIdx >= task.sequence.length
                ? Integer.MAX_VALUE : task.sequence[task.seqIdx];
        task.goneChecks = 0;
        if (task.seqIdx >= (task.sequence == null
                ? 0 : task.sequence.length)) {
            int kind = GuardAccessibilityService
                    .packageWindowKind(task.pkg);
            // Gentle close shrank a fullscreen app into a floating
            // window instead of closing it: only now switch to
            // the task-close sequence (v3.4.2).
            if (kind == 2 && !task.escalatedToFloating) {
                task.escalatedToFloating = true;
                task.sequence = floatingCloseSequence();
                task.seqIdx = -1;
                appendLog("🚫 「" + task.label
                        + "」退回桌面后变成小窗，改用关任务方式");
                nextCloseStep(task);
                return;
            }
            // Still a normal window after HOME minimize: one more
            // gentle try (transition may have eaten the first),
            // never a task kill for a fullscreen/split app.
            if (kind == 1 && !task.gentleRetried
                    && !task.escalatedToFloating) {
                task.gentleRetried = true;
                task.sequence = new int[]{STEP_HOME_KILL};
                task.seqIdx = -1;
                nextCloseStep(task);
                return;
            }
            if (!GuardAccessibilityService.isA11yConnected()) {
                finishClose(task, false,
                        "无障碍服务未连接，只能退回桌面最小化，"
                                + "无法确认是否退下。请检查平板的无障碍开关");
                return;
            }
            finishClose(task, false,
                    "已依次尝试：" + task.trail
                            + (kind == 2 ? "，小窗仍在。窗口信息："
                                    : "，应用仍在屏幕上。窗口信息：")
                            + GuardAccessibilityService
                                    .describeWindows(task.pkg)
                            + (kind == 2
                                    ? "。请在平板上手动点小窗的关闭处"
                                    : ""));
            return;
        }
        // Without accessibility only HOME minimize can run; the rest
        // would be theatre. Finish honestly as unconfirmed.
        if (!GuardAccessibilityService.isA11yConnected()
                && task.step != STEP_HOME_KILL
                && task.step != STEP_FINAL_KILL) {
            // Skip window-targeted steps; HOME/kill steps in the
            // sequence still run, exhaustion reports unconfirmed.
            nextCloseStep(task);
            return;
        }
        // No attributable window but foreground claims this app:
        // skip window-targeted steps, HOME minimize only.
        if (task.needRecentsCheck
                && GuardAccessibilityService
                        .packageWindowState(task.pkg) == 0
                && task.step != STEP_HOME_KILL
                && task.step != STEP_RECENTS_UP
                && task.step != STEP_FINAL_KILL) {
            nextCloseStep(task);
            return;
        }
        final String stepName = STEP_NAMES[task.step];
        if (task.trail.length() > 0) task.trail.append("、");
        task.trail.append(stepName);
        switch (task.step) {
            case STEP_DISMISS: {
                String d = GuardAccessibilityService
                        .dismissPackageWindowDetail(task.pkg);
                logCloseAttempt(task, stepName, d);
                verifyClose(task, stepName, 900);
                break;
            }
            case STEP_HOME_KILL: {
                int pct = GuardAccessibilityService
                        .packageWindowAreaPercent(task.pkg);
                int kind = GuardAccessibilityService
                        .packageWindowKind(task.pkg);
                String d;
                if (kind != 2) {
                    // Normal fullscreen/split window (or unknown):
                    // HOME first — the gentle close. Note HOME is
                    // what shrinks 豆包 into a floating window on
                    // Xiaomi; if that happens, exhaustion of the
                    // gentle sequence escalates to task-close.
                    // (Split-screen is ~50% of the screen but is a
                    // normal window, so area alone must not skip
                    // HOME here — v3.4.2.)
                    d = goHomeAny() ? "已退回桌面" : "退回桌面失败";
                } else {
                    // Already a small floating window: HOME would
                    // not close it and only disturbs the app behind.
                    d = "已是小窗（占屏" + pct + "%），跳过退回桌面";
                }
                final String detail = d;
                final boolean floating = kind == 2;
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        // v3.4.7: normal fullscreen/split apps are
                        // only minimized (HOME) — killing the
                        // background process is unnecessary and
                        // loses the child's place. killBackground
                        // is reserved for floating/PiP windows.
                        if (floating) killBackground(task.pkg);
                        logCloseAttempt(task, stepName, detail
                                + (floating ? "，已结束后台"
                                        : "，未结束后台"));
                        verifyClose(task, stepName, 900);
                    }
                }, 600);
                break;
            }
            case STEP_TAP_CENTER:
            case STEP_TAP_TOPBAR: {
                if (GuardAccessibilityService
                        .packageWindowAreaPercent(task.pkg) >= 85) {
                    logCloseAttempt(task, stepName,
                            "仍是全屏，跳过小窗操作");
                    verifyClose(task, stepName, 300);
                    break;
                }
                boolean topBar = task.step == STEP_TAP_TOPBAR;
                boolean tapped = GuardAccessibilityService
                        .tapPackageWindow(task.pkg, topBar, null);
                if (!tapped) {
                    logCloseAttempt(task, stepName, "找不到小窗可点");
                    verifyClose(task, stepName, 300);
                    break;
                }
                // Controls (incl. system-drawn close X) appear after
                // the tap; give them time, then search again.
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        String d = GuardAccessibilityService
                                .dismissPackageWindowDetail(task.pkg);
                        logCloseAttempt(task, stepName, d);
                        verifyClose(task, stepName, 900);
                    }
                }, 700);
                break;
            }
            case STEP_FLING_SIDE:
            case STEP_FLING_BOTTOM:
            case STEP_FLING_TOPBAR: {
                if (GuardAccessibilityService
                        .packageWindowAreaPercent(task.pkg) >= 85) {
                    logCloseAttempt(task, stepName,
                            "仍是全屏，跳过小窗操作");
                    verifyClose(task, stepName, 300);
                    break;
                }
                int dir = task.step == STEP_FLING_BOTTOM
                        ? GuardAccessibilityService.FLING_BOTTOM
                        : GuardAccessibilityService.FLING_NEAREST_SIDE;
                boolean topBar = task.step == STEP_FLING_TOPBAR;
                boolean sent = GuardAccessibilityService
                        .swipePackageWindowOff(task.pkg, dir, topBar,
                                null);
                logCloseAttempt(task, stepName,
                        sent ? "手势已发出" : "找不到小窗可甩");
                // Verify only after the gesture had time to finish;
                // v3.3.5 fired HOME right after and cancelled it.
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        verifyClose(task, stepName, 900);
                    }
                }, 450);
                break;
            }
            case STEP_TAP_CORNER: {
                if (GuardAccessibilityService
                        .packageWindowAreaPercent(task.pkg) >= 85) {
                    logCloseAttempt(task, stepName,
                            "仍是全屏，跳过小窗操作");
                    verifyClose(task, stepName, 300);
                    break;
                }
                boolean tapped = GuardAccessibilityService
                        .tapPackageWindowCorner(task.pkg, null);
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        String d = GuardAccessibilityService
                                .dismissPackageWindowDetail(task.pkg);
                        logCloseAttempt(task, stepName,
                                (tapped ? "已点右上角，" : "找不到小窗，")
                                        + d);
                        verifyClose(task, stepName, 900);
                    }
                }, 600);
                break;
            }
            case STEP_OPEN_THEN_BACK: {
                // Expand the mini-window to fullscreen, then exit
                // with BACK (HOME would just shrink it again). The
                // app is already visible as a small window; this
                // briefly makes it fullscreen. Blacklist re-entry is
                // deduped via closingTasks.
                String launched = launchApp(task.pkg);
                if (launched == null) {
                    logCloseAttempt(task, stepName, "找不到启动入口");
                    verifyClose(task, stepName, 300);
                    break;
                }
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        boolean back = GuardAccessibilityService.goBack();
                        handler.postDelayed(new Runnable() {
                            @Override public void run() {
                                String d = GuardAccessibilityService
                                        .dismissPackageWindowDetail(
                                                task.pkg);
                                logCloseAttempt(task, stepName,
                                        "已打开并按返回键"
                                                + (back ? "" : "(返回失败)")
                                                + "，" + d);
                                verifyClose(task, stepName, 1000);
                            }
                        }, 800);
                    }
                }, 1600);
                break;
            }
            case STEP_RECENTS_UP:
            case STEP_RECENTS_SIDE: {
                final boolean sideways =
                        task.step == STEP_RECENTS_SIDE;
                if (!GuardAccessibilityService.openRecents()) {
                    logCloseAttempt(task, stepName, "打不开多任务界面");
                    verifyClose(task, stepName, 300);
                    break;
                }
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        String d = GuardAccessibilityService
                                .swipeRecentsCardOff(task.label,
                                        sideways, null);
                        if (!"no-a11y".equals(d)) {
                            task.recentsChecked = true;
                            task.recentsTried = true;
                        }
                        logCloseAttempt(task, stepName, d);
                        // Leave Recents before verifying: while it is
                        // open the app window is absent whether or
                        // not the card was actually removed, and the
                        // child would be left staring at thumbnails.
                        handler.postDelayed(new Runnable() {
                            @Override public void run() {
                                goHomeAny();
                                killBackground(task.pkg);
                                if (d.startsWith("card-not-found")
                                        && task.needRecentsCheck) {
                                    // No window, no card: it really
                                    // is gone.
                                    task.needRecentsCheck = false;
                                }
                                handler.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        verifyClose(task, stepName,
                                                900);
                                    }
                                }, 600);
                            }
                        }, 900);
                    }
                }, 1000);
                break;
            }
            case STEP_FINAL_KILL:
            default: {
                killBackground(task.pkg);
                logCloseAttempt(task, stepName, "已结束后台");
                verifyClose(task, stepName, 900);
                break;
            }
        }
    }

    /**
     * Poll until the window is gone (twice in a row, so a transition
     * frame doesn't count) or the step's budget runs out.
     */
    private void verifyClose(final CloseTask task,
                             final String stepName,
                             final long budgetMs) {
        if (task.finished) return;
        final long deadline = System.currentTimeMillis() + budgetMs;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (task.finished) return;
                int state = GuardAccessibilityService
                        .packageWindowState(task.pkg);
                if (state == 1) task.sawWindow = true;
                if (state == 0 && !task.needRecentsCheck) {
                    task.goneChecks++;
                    if (task.goneChecks >= 2) {
                        finishClose(task, true, task.sawWindow
                                ? "通过「" + stepName + "」关闭"
                                : "已不在屏幕上");
                        return;
                    }
                } else {
                    task.goneChecks = 0;
                }
                if (System.currentTimeMillis() >= deadline) {
                    if (state == 0 && task.needRecentsCheck
                            && task.recentsChecked) {
                        task.needRecentsCheck = false;
                        finishClose(task, true,
                                "窗口和多任务卡片都不在了");
                        return;
                    }
                    nextCloseStep(task);
                    return;
                }
                handler.postDelayed(this, 250);
            }
        }, 250);
    }

    private void finishClose(CloseTask task, boolean gone,
                             String reason) {
        if (task.finished) return;
        task.finished = true;
        synchronized (closingTasks) {
            closingTasks.remove(task.pkg);
        }
        appendLog((gone ? "✓ 已关闭「" : "⚠ 没能关闭「") + task.label
                + "」：" + reason);
        refreshVisibleApps();
        publishState("state");
        for (java.util.function.Consumer<String> cb
                : task.reasonCallbacks) {
            try { cb.accept(reason); } catch (Exception ignored) {}
        }
        for (java.util.function.Consumer<Boolean> cb
                : task.doneCallbacks) {
            try { cb.accept(Boolean.valueOf(gone)); }
            catch (Exception ignored) {}
        }
    }

    private void logCloseAttempt(CloseTask task, String stepName,
                                 String detail) {
        appendLog("🚫 关闭「" + task.label + "」尝试"
                + stepName + "：" + detail);
    }

    private void killBackground(String pkg) {
        try {
            ActivityManager am = (ActivityManager)
                    getSystemService(ACTIVITY_SERVICE);
            if (am != null && !pkg.equals(getPackageName())) {
                // Only kills background/cached processes; a visible
                // PiP/freeform/overlay window is unaffected, which
                // is why this is never the only step.
                am.killBackgroundProcesses(pkg);
            }
        } catch (Exception ignored) {}
    }

    /** HOME via accessibility, falling back to a HOME intent. */
    private boolean goHomeAny() {
        if (GuardAccessibilityService.goHome()) return true;
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Launch pkg's main activity. Returns a detail string, or null
     * when there is no launch entry / launch was refused (background
     * activity launch restrictions can still block this on some ROMs
     * despite the foreground service + accessibility service).
     */
    private String launchApp(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) {
                launch = new Intent(Intent.ACTION_MAIN);
                launch.addCategory(Intent.CATEGORY_LAUNCHER);
                launch.setPackage(pkg);
                ResolveInfo ri = pm.resolveActivity(launch, 0);
                if (ri == null || ri.activityInfo == null) return null;
                launch.setClassName(pkg, ri.activityInfo.name);
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(launch);
            return "已发出启动";
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- controlled end: commands ----------

    private void handleCommand(final JSONObject cmd, final boolean viaLan,
                               final String fromPeerId) {
        handler.post(new Runnable() {
            @Override public void run() {
                String targetId = cmd.optString("targetDeviceId", "");
                if (targetId.length() > 0
                        && !targetId.equals(Config.deviceId(GuardService.this))) {
                    return; // command addressed to another tablet
                }
                String action = cmd.optString("action", "");
                String pkg = cmd.optString("pkg", currentPackage);
                if ("report_now".equals(action) || "ping".equals(action)) {
                    if (cmd.has("opPinVersion")) {
                        maybeSyncOpPin(cmd.optLong("opPinVersion", 0),
                                cmd.optString("opPinOrigin", ""));
                    }
                    if (cmd.has("commModeVersion")) {
                        maybeSyncCommMode(
                                cmd.optLong("commModeVersion", 0),
                                cmd.optString("commModeOrigin", ""));
                    }
                    lastIconSignature = ""; // resend icons with state
                    // Re-detect before reporting so a game opened while
                    // the phone was away is reflected immediately.
                    refreshVisibleApps();
                    String fg = foregroundFromUsageStats();
                    if (fg != null && fg.length() > 0) handleForeground(fg, false);
                    lastHeartbeat = System.currentTimeMillis();
                    publishState("state");
                } else if ("open_app".equals(action)) {
                    // Undo-close from the control end: reopen the app
                    // that was just closed. Targeted-device check is
                    // at the top of handleCommand; only non-protected
                    // user apps may be opened this way.
                    final String target = cmd.optString("pkg", "");
                    if (target.length() == 0) {
                        publishAck("打开失败：没有指定应用");
                    } else if (isProtectedPackage(target)) {
                        publishAck("系统应用不能远程打开："
                                + labelFor(target));
                    } else if (launchApp(target) == null) {
                        appendLog("⚠ 远程打开失败（找不到启动入口）："
                                + labelFor(target));
                        publishAck("打开失败，找不到启动入口："
                                + labelFor(target));
                    } else {
                        appendLog("▶ 家长远程打开：" + labelFor(target));
                        boolean willReclose =
                                Config.blacklistEnabled(GuardService.this)
                                        && cleanBlacklist().contains(target);
                        publishAck("已打开：" + labelFor(target)
                                + (willReclose
                                        ? "（它还在黑名单里，拦截会马上再关掉；"
                                                + "想让孩子用请先移出黑名单）"
                                        : ""));
                        handler.postDelayed(new Runnable() {
                            @Override public void run() {
                                refreshVisibleApps();
                                publishState("state");
                            }
                        }, 1200);
                    }
                } else if ("close_current".equals(action)) {
                    final String target = pkg.length() > 0 ? pkg : currentPackage;
                    if (isProtectedPackage(target)) {
                        publishAck("系统应用不能关闭：" + labelFor(target));
                    } else {
                        final String[] reason = {""};
                        closeApp(target,
                                new java.util.function.Consumer<Boolean>() {
                            @Override public void accept(Boolean gone) {
                                publishAck((gone.booleanValue()
                                        ? "已关闭：" : "没能关闭：")
                                        + labelFor(target)
                                        + (reason[0].length() > 0
                                                ? "。" + reason[0] : ""));
                            }
                        }, new java.util.function.Consumer<String>() {
                            @Override public void accept(String r) {
                                reason[0] = r == null ? "" : r;
                            }
                        });
                    }
                } else if ("blacklist_close".equals(action)) {
                    final String target = pkg.length() > 0 ? pkg : currentPackage;
                    if (isProtectedPackage(target)) {
                        publishAck("系统应用不能加入黑名单：" + labelFor(target));
                    } else {
                        Set<String> set = cleanBlacklist();
                        set.add(target);
                        Config.setBlacklist(GuardService.this, set);
                        final boolean interceptOn =
                                Config.blacklistEnabled(GuardService.this);
                        final String[] reason = {""};
                        closeApp(target,
                                new java.util.function.Consumer<Boolean>() {
                            @Override public void accept(Boolean gone) {
                                publishAck("已加入黑名单"
                                        + (gone.booleanValue()
                                                ? "并关闭：" : "，但没能关闭：")
                                        + labelFor(target)
                                        + (reason[0].length() > 0
                                                ? "。" + reason[0] : "")
                                        + (gone.booleanValue() ? ""
                                                : "（拦截会继续尝试）")
                                        + (interceptOn ? ""
                                                : "（拦截开关关闭中，开启后才会自动拦截）"));
                            }
                        }, new java.util.function.Consumer<String>() {
                            @Override public void accept(String r) {
                                reason[0] = r == null ? "" : r;
                            }
                        });
                    }
                } else if ("clear_blacklist".equals(action)) {
                    // Legacy action: clear the list, keep the switch.
                    Config.setBlacklist(GuardService.this, new java.util.HashSet<String>());
                    publishAck("已清空黑名单列表");
                } else if ("icon_request".equals(action)) {
                    try {
                        JSONArray want = cmd.optJSONArray("packages");
                        JSONObject icons = new JSONObject();
                        if (want != null) {
                            for (int i = 0; i < want.length() && i < 20; i++) {
                                String wantPkg = want.optString(i);
                                String b64 = iconB64(wantPkg, 96);
                                if (b64.length() > 0) {
                                    icons.put(wantPkg, b64);
                                }
                            }
                        }
                        if (icons.length() > 0) {
                            JSONObject obj = new JSONObject();
                            obj.put("type", "app_icons");
                            obj.put("icons", icons);
                            obj.put("deviceId", Config.deviceId(
                                    GuardService.this));
                            obj.put("deviceName", Config.deviceName(
                                    GuardService.this));
                            obj.put("ts", System.currentTimeMillis());
                            publishEncrypted(Config.stateTopic(
                                    GuardService.this), obj.toString(), "ack");
                        }
                    } catch (Exception ignored) {}
                } else if ("app_list_request".equals(action)) {
                    String requester = cmd.optString("_from", fromPeerId);
                    sendAppList(cmd.optString("requestId", ""), requester);
                } else if ("blacklist_sync".equals(action)) {
                    applyBlacklistSync(cmd, fromPeerId);
                } else if ("password_reset".equals(action)) {
                    applyPasswordReset(cmd);
                } else if ("password_reset_confirm".equals(action)) {
                    Config.clearPrevCommKey(GuardService.this);
                    publishPwResetAck("password_reset_done",
                            cmd.optString("requestId", ""));
                    appendLog("🔑 家庭密码已更新并验证完成");
                } else if ("screenshot".equals(action)) {
                    String requester = cmd.optString("_from", fromPeerId);
                    handleScreenshotCommand(cmd.optString("requestId", ""),
                            viaLan, requester);
                } else if ("screenshot_resend".equals(action)) {
                    handleScreenshotResend(cmd, viaLan);
                } else if ("show_message".equals(action)) {
                    handleShowMessage(cmd, fromPeerId);
                } else if ("rest_start".equals(action)) {
                    int minutes = Math.max(1, cmd.optInt("minutes", 10));
                    long until = System.currentTimeMillis() + minutes * 60000L;
                    Config.prefs(GuardService.this).edit()
                            .putLong("rest_until", until).apply();
                    showOverlayPage("rest", "休息一下 👀",
                            "看看远处，放松眼睛。还剩", until, "", "");
                    appendLog("👀 家长开启远程休息 " + minutes + " 分钟");
                    publishAck("已进入休息 " + minutes + " 分钟");
                } else if ("rest_stop".equals(action)) {
                    endRestState();
                    publishAck("休息已提前结束");
                    publishState("state");
                } else if ("pomodoro_start".equals(action)) {
                    startPomodoro(cmd.optInt("focusMin", 25),
                            cmd.optInt("breakMin", 5));
                    publishAck("番茄钟已开始");
                } else if ("pomodoro_stop".equals(action)) {
                    endPomodoroState();
                    publishAck("番茄钟已停止");
                    publishState("state");
                } else if ("extension_decision".equals(action)) {
                    String epkg = cmd.optString("pkg", "");
                    boolean approve = cmd.optBoolean("approve", false);
                    if (approve) {
                        Rules.addBonus(GuardService.this, epkg, 600);
                        Integer sb = sessionBonusSec.get(epkg);
                        sessionBonusSec.put(epkg,
                                (sb == null ? 0 : sb.intValue()) + 600);
                        clearOverlayPage();
                        showLocalPopup("✅ 已批准多用 10 分钟，珍惜时间哦");
                        appendLog("🙋 家长批准延时 10 分钟：" + labelFor(epkg));
                    } else {
                        showLocalPopup("家长没有批准延时，先休息一下吧");
                        appendLog("🙋 家长拒绝延时：" + labelFor(epkg));
                    }
                    publishState("state");
                }
            }
        });
    }

    // ---------- controlled end: blacklist management (v2.4) ----------

    /**
     * Collect launchable installed apps and send them (chunked) to the
     * requesting control end, together with the current blacklist set
     * and master-switch state. Protected packages (own app, Settings,
     * launcher, SystemUI, installers) are flagged x=1 so the control
     * UI shows them non-selectable; they can never be blacklisted.
     * Pure system apps carry sys=true (and legacy s=1) so pickers
     * hide them by default; updated system apps count as user apps.
     */
    private void sendAppList(final String requestId, final String requesterId) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    PackageManager pm = getPackageManager();
                    Intent main = new Intent(Intent.ACTION_MAIN);
                    main.addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> resolved = pm.queryIntentActivities(
                            main, 0);
                    Map<String, JSONObject> byPkg =
                            new LinkedHashMap<String, JSONObject>();
                    for (ResolveInfo ri : resolved) {
                        try {
                            if (ri.activityInfo == null) continue;
                            String pkg = ri.activityInfo.packageName;
                            if (pkg == null || byPkg.containsKey(pkg)) continue;
                            ApplicationInfo ai = ri.activityInfo.applicationInfo;
                            CharSequence label = ri.loadLabel(pm);
                            JSONObject o = new JSONObject();
                            o.put("l", label == null || label.length() == 0
                                    ? pkg : label.toString());
                            o.put("p", pkg);
                            // Pure system app = preinstalled and never
                            // updated by the user. An updated system app
                            // (FLAG_UPDATED_SYSTEM_APP, e.g. a browser
                            // the user updated from the store) counts as
                            // a user-installed app: parents do want to
                            // blacklist/whitelist those, and hiding them
                            // by default made them unfindable.
                            // "sys":true lets the picker hide pure system
                            // apps by default; legacy "s" carries the
                            // same meaning for older control ends.
                            int flags = ai == null ? 0 : ai.flags;
                            boolean pureSystem =
                                    (flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                    && (flags & ApplicationInfo
                                            .FLAG_UPDATED_SYSTEM_APP) == 0;
                            o.put("sys", pureSystem);
                            o.put("s", pureSystem ? 1 : 0);
                            if ((flags & ApplicationInfo
                                    .FLAG_UPDATED_SYSTEM_APP) != 0) {
                                o.put("upd", true);
                            }
                            o.put("x", isProtectedPackage(pkg) ? 1 : 0);
                            String icon = iconB64(pkg, 48);
                            if (icon.length() > 0
                                    && icon.length() <= 16000) {
                                o.put("i", icon);
                            }
                            byPkg.put(pkg, o);
                        } catch (Exception ignored) {}
                    }
                    // v3.4.1: also include user-installed apps with
                    // no launcher entry (some learning apps only
                    // expose a deep-link activity) — they were
                    // missing from pickers entirely.
                    try {
                        for (ApplicationInfo ai : pm
                                .getInstalledApplications(0)) {
                            String pkg = ai.packageName;
                            if (pkg == null || byPkg.containsKey(pkg)) {
                                continue;
                            }
                            boolean pureSystem =
                                    (ai.flags
                                            & ApplicationInfo.FLAG_SYSTEM)
                                            != 0
                                    && (ai.flags & ApplicationInfo
                                            .FLAG_UPDATED_SYSTEM_APP)
                                            == 0;
                            if (pureSystem) continue;
                            CharSequence label = pm
                                    .getApplicationLabel(ai);
                            JSONObject o = new JSONObject();
                            o.put("l", label == null
                                    || label.length() == 0
                                    ? pkg : label.toString());
                            o.put("p", pkg);
                            o.put("sys", false);
                            o.put("s", 0);
                            o.put("x", isProtectedPackage(pkg) ? 1 : 0);
                            String icon = iconB64(pkg, 48);
                            if (icon.length() > 0
                                    && icon.length() <= 16000) {
                                o.put("i", icon);
                            }
                            byPkg.put(pkg, o);
                        }
                    } catch (Exception ignored) {}
                    List<JSONObject> apps =
                            new ArrayList<JSONObject>(byPkg.values());
                    Collections.sort(apps, new Comparator<JSONObject>() {
                        @Override public int compare(JSONObject a, JSONObject b) {
                            int xa = a.optInt("x", 0), xb = b.optInt("x", 0);
                            if (xa != xb) return xa - xb;
                            int sa = a.optInt("s", 0), sb = b.optInt("s", 0);
                            if (sa != sb) return sa - sb;
                            return a.optString("l", "")
                                    .compareTo(b.optString("l", ""));
                        }
                    });
                    JSONObject payload = new JSONObject();
                    JSONArray arr = new JSONArray();
                    for (JSONObject o : apps) arr.put(o);
                    payload.put("apps", arr);
                    JSONArray bl = new JSONArray();
                    for (String p : cleanBlacklist()) bl.put(p);
                    payload.put("blacklist", bl);
                    payload.put("enabled",
                            Config.blacklistEnabled(GuardService.this));
                    String b64 = Base64.encodeToString(
                            payload.toString().getBytes(
                                    StandardCharsets.UTF_8),
                            Base64.NO_WRAP);
                    int chunkSize = 12 * 1024;
                    int total = Math.max(1,
                            (b64.length() + chunkSize - 1) / chunkSize);
                    long ts = System.currentTimeMillis();
                    for (int i = 0; i < total; i++) {
                        int from = i * chunkSize;
                        int to = Math.min(b64.length(), from + chunkSize);
                        JSONObject obj = new JSONObject();
                        obj.put("type", "app_list_chunk");
                        obj.put("requestId", requestId);
                        obj.put("index", i);
                        obj.put("total", total);
                        obj.put("data", b64.substring(from, to));
                        obj.put("deviceId", Config.deviceId(GuardService.this));
                        obj.put("deviceName",
                                Config.deviceName(GuardService.this));
                        if (requesterId != null
                                && requesterId.length() > 0) {
                            obj.put("targetDeviceId", requesterId);
                        }
                        obj.put("ts", ts);
                        publishEncrypted(Config.stateTopic(GuardService.this),
                                obj.toString(), "important");
                    }
                } catch (Exception ignored) {}
            }
        }, "app-list").start();
    }

    /**
     * Apply a full blacklist set + master switch from the control end.
     * Protected packages are stripped. Re-enabling enforces at once
     * against whatever is currently visible. Acks with
     * blacklist_synced so the control end can clear its pending edit.
     */
    private void applyBlacklistSync(JSONObject cmd, String fromPeerId) {
        boolean enabled = cmd.optBoolean("enabled", true);
        JSONArray packages = cmd.optJSONArray("packages");
        Set<String> set = new java.util.HashSet<String>();
        if (packages != null) {
            for (int i = 0; i < packages.length(); i++) {
                String p = packages.optString(i, "");
                if (p.length() > 0 && !isProtectedPackage(p)) set.add(p);
            }
        }
        Config.setBlacklist(this, set);
        Config.setBlacklistEnabled(this, enabled);
        String requester = cmd.optString("_from", fromPeerId);
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "blacklist_synced");
            obj.put("requestId", cmd.optString("requestId", ""));
            obj.put("enabled", enabled);
            JSONArray arr = new JSONArray();
            for (String p : set) arr.put(p);
            obj.put("packages", arr);
            obj.put("syncTs", cmd.optLong("syncTs", 0));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            if (requester != null && requester.length() > 0) {
                obj.put("targetDeviceId", requester);
            }
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.stateTopic(this), obj.toString(), "ack");
        } catch (Exception ignored) {}
        publishState("state");
        if (enabled) {
            // Enforce immediately: visible windows + foreground app.
            refreshVisibleApps();
            if (currentPackage.length() > 0
                    && !isProtectedPackage(currentPackage)
                    && set.contains(currentPackage)) {
                handleForeground(currentPackage, true);
            }
        }
        broadcastUpdate();
    }

    // ---------- controlled end: password reset (v2.4) ----------

    private void publishPwResetAck(String type, String requestId) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", type);
            obj.put("requestId", requestId);
            obj.put("epoch", Config.pwEpoch(this));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.stateTopic(this), obj.toString(), "ack");
        } catch (Exception ignored) {}
    }

    /**
     * Apply a family password pushed by the paired control end. The
     * command arrived encrypted under the old comm key (only a paired
     * device could produce it); the family code must still match this
     * device's pairing. Idempotent: a re-push after we already applied
     * just re-acks.
     */
    private void applyPasswordReset(JSONObject cmd) {
        String requestId = cmd.optString("requestId", "");
        String newPassword = cmd.optString("newPassword", "");
        String familyCode = cmd.optString("familyCode", "");
        int epoch = cmd.optInt("epoch", 0);
        if (newPassword.length() < 6
                || !Config.familyCodeMatches(this, familyCode)) {
            return;
        }
        if (epoch < Config.pwEpoch(this)) return; // stale
        if (epoch == Config.pwEpoch(this)
                && Config.checkPassword(this, newPassword)) {
            publishPwResetAck("password_reset_ready", requestId);
            return;
        }
        Config.applyPassword(this, newPassword, familyCode, epoch);
        appendLog("🔑 监控端已重置家庭密码，本机已同步新密码");
        publishPwResetAck("password_reset_ready", requestId);
        publishState("state");
        broadcastUpdate();
    }

    // ---------- controlled end: screenshot capture ----------

    private void publishScreenshotFailed(String requestId, String reason) {
        lastShotResult = "失败：" + reason;
        if (requestId.equals(shotInProgressRequestId)) {
            shotInProgressRequestId = "";
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "screenshot_failed");
            obj.put("requestId", requestId);
            obj.put("reason", reason);
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            if (shotCacheRequesterId.length() > 0) {
                obj.put("targetDeviceId", shotCacheRequesterId);
            }
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.stateTopic(this), obj.toString(), "ack");
        } catch (Exception ignored) {}
    }

    /** LAN profile if the request arrived via LAN or a direct link to
     *  the requesting control end is up; MQTT profile otherwise. */
    private boolean screenshotLanProfile(boolean viaLan, String requesterId) {
        if (Config.TRANSPORT_INTERNET.equals(Config.transportMode(this))) {
            return false;
        }
        return viaLan || (requesterId != null && requesterId.length() > 0
                && lanConnectedTo(requesterId));
    }

    /** Immediate stage ack: lets the phone tell "command never arrived"
     *  apart from "capture/transfer stuck", and which transport/profile
     *  the image will use. */
    private void publishScreenshotStarted(String requestId, boolean lanProfile,
                                          String requesterId,
                                          long expectedBytes) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "screenshot_started");
            obj.put("requestId", requestId);
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("transport", lanProfile ? "lan" : "mqtt");
            if (expectedBytes > 0) obj.put("expectedBytes", expectedBytes);
            if (requesterId != null && requesterId.length() > 0) {
                obj.put("targetDeviceId", requesterId);
            }
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.stateTopic(this), obj.toString(), "ack");
        } catch (Exception ignored) {}
    }

    /** Cut cached base64 JPEG into chunk JSONs for one transport. */
    private List<String> buildShotChunks(String requestId, boolean lanProfile) {
        String b64 = shotCacheB64;
        List<String> out = new ArrayList<String>();
        if (b64 == null) return out;
        // LAN: 64KB chunks, no pacing. MQTT: 12KB chunks (~16KB on the
        // wire), paced — within public-broker packet/rate limits.
        int chunkSize = lanProfile ? 64 * 1024 : 12 * 1024;
        int total = (b64.length() + chunkSize - 1) / chunkSize;
        for (int i = 0; i < total; i++) {
            int from = i * chunkSize;
            int to = Math.min(b64.length(), from + chunkSize);
            try {
                JSONObject obj = new JSONObject();
                obj.put("type", "screenshot_chunk");
                obj.put("requestId", requestId);
                obj.put("index", i);
                obj.put("total", total);
                obj.put("data", b64.substring(from, to));
                obj.put("deviceId", Config.deviceId(this));
                obj.put("deviceName", Config.deviceName(this));
                if (shotCacheRequesterId.length() > 0) {
                    obj.put("targetDeviceId", shotCacheRequesterId);
                }
                obj.put("ts", shotCacheCaptureTs);
                out.add(obj.toString());
            } catch (Exception ignored) {}
        }
        return out;
    }

    private void handleScreenshotResend(final JSONObject cmd,
                                        boolean viaLan) {
        String requestId = cmd.optString("requestId", "");
        String requester = cmd.optString("_from", shotCacheRequesterId);
        if (shotCacheB64 == null || !requestId.equals(shotCacheRequestId)
                || System.currentTimeMillis() - shotCacheAt > 240000L) {
            publishScreenshotFailed(requestId,
                    "设备上的截图缓存已过期，请重新点截图巡查");
            return;
        }
        boolean lanProfile = screenshotLanProfile(viaLan, requester);
        publishScreenshotStarted(requestId, lanProfile, requester,
                shotCacheB64.length() * 3L / 4L);
        List<String> chunks = buildShotChunks(requestId, lanProfile);
        JSONArray missing = cmd.optJSONArray("missing");
        int sent = 0;
        if (cmd.optBoolean("all", false) || missing == null) {
            for (String json : chunks) {
                publishEncrypted(Config.stateTopic(this), json,
                        "screenshot", requestId);
                sent++;
            }
        } else {
            // Missing indexes refer to the chunking the control end
            // received; if this resend uses the other transport the
            // chunk count differs and reassembly restarts, so send all.
            boolean sameChunking = missing.length() == 0
                    || cmd.optInt("total", chunks.size()) == chunks.size();
            if (!sameChunking) {
                for (String json : chunks) {
                    publishEncrypted(Config.stateTopic(this), json,
                            "screenshot", requestId);
                    sent++;
                }
            } else {
                for (int i = 0; i < missing.length(); i++) {
                    int idx = missing.optInt(i, -1);
                    if (idx >= 0 && idx < chunks.size()) {
                        publishEncrypted(Config.stateTopic(this),
                                chunks.get(idx), "screenshot", requestId);
                        sent++;
                    }
                }
            }
        }
        lastShotResult = "已补发 " + sent + " 片（共 " + chunks.size()
                + " 片，" + (lanProfile ? "局域网直连" : "互联网中转") + "）";
        broadcastUpdate();
    }

    private void handleScreenshotCommand(final String requestId,
                                         final boolean viaLan,
                                         final String requesterId) {
        long now = System.currentTimeMillis();
        lastShotAttemptAt = now;
        final boolean lanProfile = screenshotLanProfile(viaLan, requesterId);
        if (requesterId != null && requesterId.length() > 0) {
            shotCacheRequesterId = requesterId;
        }
        // Dual-delivery / control re-send of same request: don't capture
        // twice; resend cached image if we have it.
        if (requestId.length() > 0
                && requestId.equals(shotCacheRequestId)
                && shotCacheB64 != null
                && now - shotCacheAt <= 240000L) {
            publishScreenshotStarted(requestId, lanProfile, requesterId,
                    shotCacheB64.length() * 3L / 4L);
            List<String> chunks = buildShotChunks(requestId, lanProfile);
            for (String json : chunks) {
                publishEncrypted(Config.stateTopic(this), json,
                        "screenshot", requestId);
            }
            lastShotResult = "重复命令，已重发缓存截图（"
                    + chunks.size() + " 片）";
            broadcastUpdate();
            return;
        }
        if (requestId.length() > 0
                && requestId.equals(shotInProgressRequestId)) {
            publishScreenshotStarted(requestId, lanProfile, requesterId, 0);
            return;
        }
        shotInProgressRequestId = requestId;
        lastShotResult = "已收到命令，正在截取…";
        publishScreenshotStarted(requestId, lanProfile, requesterId, 0);
        broadcastUpdate();
        if (now - lastScreenshotAt < 3000) {
            publishScreenshotFailed(requestId, "截图太频繁，请等几秒再试");
            return;
        }
        lastScreenshotAt = now;
        if (Build.VERSION.SDK_INT < 30) {
            publishScreenshotFailed(requestId,
                    "设备系统版本太低，截图巡查需要 Android 11 以上");
            return;
        }
        GuardAccessibilityService a11y = GuardAccessibilityService.instance;
        if (a11y == null) {
            publishScreenshotFailed(requestId,
                    "设备无障碍服务未开启，请在设备上开启“学伴守护”无障碍后再试");
            return;
        }
        if (!screenOn()) {
            publishScreenshotFailed(requestId, "设备屏幕已熄灭，截不到画面");
            return;
        }
        final long captureTs = now;
        try {
            a11y.takeScreenshot(Display.DEFAULT_DISPLAY, shotExecutor,
                    new android.accessibilityservice.AccessibilityService
                            .TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(android.accessibilityservice
                                .AccessibilityService.ScreenshotResult result) {
                            // Already on shotExecutor thread.
                            try {
                                sendScreenshotChunks(requestId, captureTs,
                                        result, lanProfile, requesterId);
                            } catch (Exception e) {
                                publishScreenshotFailed(requestId,
                                        "截图处理失败：" + e.getClass().getSimpleName());
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            publishScreenshotFailed(requestId,
                                    screenshotErrorReason(errorCode));
                        }
                    });
        } catch (Exception e) {
            publishScreenshotFailed(requestId,
                    "截图失败：" + e.getClass().getSimpleName()
                            + "，请在设备上重新开关一次无障碍服务");
        }
    }

    private String screenshotErrorReason(int errorCode) {
        // AccessibilityService.ERROR_TAKE_SCREENSHOT_*
        switch (errorCode) {
            case 6: // SECURE_WINDOW
                return "当前页面防截屏（如支付/密码页面），截不到画面";
            case 3: // INTERVAL_TIME_SHORT
                return "截图太频繁，系统限流，请稍后再试";
            case 2: // NO_ACCESSIBILITY_ACCESS
                return "无障碍没有截图权限，请在设备上重新开关一次“学伴守护”无障碍服务";
            case 4: // INVALID_DISPLAY
            case 5: // INVALID_WINDOW
                return "当前画面无法截图，请稍后再试";
            default: // INTERNAL_ERROR etc.
                return "设备截图失败（系统错误码 " + errorCode + "），请稍后再试";
        }
    }

    /** Compress + chunk + publish. Background thread only. */
    private void sendScreenshotChunks(String requestId, long captureTs,
            android.accessibilityservice.AccessibilityService.ScreenshotResult result,
            boolean lanProfile, String requesterId)
            throws Exception {
        HardwareBuffer buffer = result.getHardwareBuffer();
        ColorSpace colorSpace = result.getColorSpace();
        Bitmap bitmap = null;
        Bitmap scaled = null;
        try {
            Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, colorSpace);
            if (hardware == null) throw new Exception("wrapHardwareBuffer null");
            // Hardware bitmaps cannot be JPEG-compressed; copy to software.
            bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false);
            hardware.recycle();
            if (bitmap == null) throw new Exception("bitmap copy null");

            // Transport profile: LAN direct is fast, so near-original
            // quality (<=1920px wide, <=1.5MB). MQTT relay keeps the
            // v2.1 profile (<=1440px, <=600KB, paced small chunks).
            int maxWidth = lanProfile ? 1920 : 1440;
            int targetBytes = lanProfile ? 1536 * 1024 : 600 * 1024;
            int[] qualities = lanProfile
                    ? new int[]{90, 85, 80, 72}
                    : new int[]{85, 80, 72, 62};
            if (bitmap.getWidth() > maxWidth) {
                int h = Math.max(1, bitmap.getHeight() * maxWidth / bitmap.getWidth());
                scaled = Bitmap.createScaledBitmap(bitmap, maxWidth, h, true);
            } else {
                scaled = bitmap;
            }
            byte[] jpeg = compressJpeg(scaled, targetBytes, qualities);
            int guard = 0;
            while (jpeg.length > targetBytes && guard++ < 4
                    && scaled.getWidth() > 640) {
                int w = (int) (scaled.getWidth() * 0.8f);
                int h = Math.max(1, scaled.getHeight() * w / scaled.getWidth());
                Bitmap smaller = Bitmap.createScaledBitmap(scaled, w, h, true);
                if (scaled != bitmap) scaled.recycle();
                scaled = smaller;
                jpeg = compressJpeg(scaled, targetBytes, qualities);
            }

            String b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP);
            // Cache base64 (not chunks) so a resend over the other
            // transport can re-cut chunks at that transport's size.
            shotCacheRequestId = requestId;
            shotCacheB64 = b64;
            shotCacheCaptureTs = captureTs;
            if (requesterId != null && requesterId.length() > 0) {
                shotCacheRequesterId = requesterId;
            }
            shotCacheAt = System.currentTimeMillis();
            shotInProgressRequestId = "";
            publishScreenshotStarted(requestId, lanProfile, requesterId,
                    jpeg.length);
            List<String> chunkJsons = buildShotChunks(requestId, lanProfile);
            for (String json : chunkJsons) {
                publishEncrypted(Config.stateTopic(this), json,
                        "screenshot", requestId);
            }
            lastShotResult = "截取成功，正在回传 " + chunkJsons.size()
                    + " 片（" + Math.max(1, jpeg.length / 1024) + "KB，"
                    + (lanProfile ? "局域网直连" : "互联网中转") + "）";
            broadcastUpdate();
        } finally {
            if (scaled != null && scaled != bitmap && !scaled.isRecycled()) {
                scaled.recycle();
            }
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            try { buffer.close(); } catch (Exception ignored) {}
        }
    }

    /** JPEG quality ladder targeting <= targetBytes. */
    private byte[] compressJpeg(Bitmap bitmap, int targetBytes,
                                int[] qualities) {
        byte[] best = null;
        for (int q : qualities) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, out);
            best = out.toByteArray();
            if (best.length <= targetBytes) break;
        }
        return best;
    }

    // ---------- v3.0 rules sync / audit / pw-fail ----------

    static void syncRules(Context ctx, String targetDeviceId) {
        GuardService s = instance;
        if (s != null) s.publishRulesSync(targetDeviceId);
    }

    private void publishRulesSync(String targetDeviceId) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "rules_sync");
            obj.put("targetDeviceId", targetDeviceId);
            obj.put("rules", Rules.get(this, targetDeviceId));
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.syncTopic(this), obj.toString(), "sync");
        } catch (Exception ignored) {}
    }

    private void requestRulesSync(String targetDeviceId) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "rules_sync_request");
            obj.put("targetDeviceId", targetDeviceId);
            obj.put("deviceId", Config.deviceId(this));
            obj.put("deviceName", Config.deviceName(this));
            obj.put("ts", System.currentTimeMillis());
            publishEncrypted(Config.syncTopic(this), obj.toString(), "sync");
        } catch (Exception ignored) {}
    }

    private void handleRulesSyncMessage(JSONObject obj) {
        String type = obj.optString("type", "");
        String target = obj.optString("targetDeviceId", "");
        if (target.length() == 0) return;
        if ("rules_sync_request".equals(type)) {
            // Answer if we hold rules for that tablet (our own, or a
            // control end holding every tablet's rules).
            if (target.equals(Config.deviceId(this))
                    || Config.isControl(this)) {
                if (Rules.version(this, target) > 0) {
                    publishRulesSync(target);
                }
            }
            return;
        }
        JSONObject rules = obj.optJSONObject("rules");
        if (rules == null) return;
        boolean applied = Rules.applySync(this, target, rules);
        if (applied) {
            rulesRemoteSyncVersion = rules.optLong("version", 0);
            if (target.equals(Config.deviceId(this))) {
                appendLog("📚 管控规则已同步更新（白名单模式/限时/时段）");
                publishState("state");
            }
            broadcastUpdate();
        }
    }

    /** Audit a sensitive operation locally + sync to family. */
    static void audit(Context ctx, String action) {
        JSONObject entry = Rules.auditEntry(ctx, action);
        Rules.auditAdd(ctx, entry);
        GuardService s = instance;
        if (s != null) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("type", "audit_entry");
                obj.put("entry", entry);
                obj.put("deviceId", Config.deviceId(s));
                obj.put("deviceName", Config.deviceName(s));
                obj.put("ts", System.currentTimeMillis());
                s.publishEncrypted(Config.syncTopic(s),
                        obj.toString(), "sync");
            } catch (Exception ignored) {}
        }
    }

    /** Password failure from UI; 5th locks + alerts family. */
    static int reportPwFailure(Context ctx) {
        int n = Rules.recordPwFailure(ctx);
        if (n >= 5) {
            appendLog(ctx, "🔐 密码连续输错 5 次，已锁定 5 分钟");
            GuardService s = instance;
            if (s != null) {
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("type", "pw_fail_alert");
                    obj.put("deviceId", Config.deviceId(s));
                    obj.put("deviceName", Config.deviceName(s));
                    obj.put("ts", System.currentTimeMillis());
                    s.publishEncrypted(Config.syncTopic(s),
                            obj.toString(), "alert");
                } catch (Exception ignored) {}
            }
        }
        return n;
    }

    // ---------- v3.0 overlay pages （休息/番茄/限时/时段） ----------

    private void showOverlayPage(String mode, String title, String sub,
                                 long endAt, String pkg, String label) {
        // v3.4.6: persist pkg too (overlay_pkg), not just the Intent
        // extra, so tickRules can re-check a limit page later and
        // take it down when the parent raises/cancels the limit.
        Config.prefs(this).edit().putString("overlay_mode", mode)
                .putString("overlay_pkg", pkg == null ? "" : pkg).apply();
        long now = System.currentTimeMillis();
        if (now - lastOverlayShowAt < 8000) return;
        lastOverlayShowAt = now;
        try {
            Intent i = new Intent(this, RestActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra("mode", mode);
            i.putExtra("title", title);
            i.putExtra("subtitle", sub);
            i.putExtra("endAt", endAt);
            i.putExtra("pkg", pkg == null ? "" : pkg);
            i.putExtra("appLabel", label == null ? "" : label);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private void clearOverlayPage() {
        Config.prefs(this).edit().remove("overlay_mode")
                .remove("overlay_pkg").commit();
        lastOverlayShowAt = 0;
    }

    /** v3.4.5: end rest completely, however it ended (timeout /
     *  local password stop / remote cancel). Synchronous commit so
     *  the 1s tick can never resurrect the rest page or leave a
     *  stale overlay_mode suppressing later reminders. */
    private void endRestState() {
        Config.prefs(this).edit()
                .remove("rest_until")
                .remove("overlay_mode")
                .remove("overlay_pkg")
                .commit();
        lastOverlayShowAt = 0;
    }

    /** v3.4.5: end pomodoro completely + take the floating
     *  countdown window down. */
    private void endPomodoroState() {
        Config.prefs(this).edit()
                .remove("pomo")
                .remove("pomo_show_until")
                .remove("overlay_mode")
                .remove("overlay_pkg")
                .commit();
        lastOverlayShowAt = 0;
        GuardAccessibilityService.hidePomodoroFloat();
    }

    /** Current pomodoro phase ("focus"/"break"), or "" when no
     *  pomodoro is running / its state is unreadable (v3.4.6). */
    private String pomodoroPhase() {
        String raw = Config.prefs(this).getString("pomo", "");
        if (raw == null || raw.length() == 0) return "";
        try {
            return new JSONObject(raw).optString("phase", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** v3.4.5 self-heal before showing a reminder: drop overlay
     *  state whose backing timer is gone/expired, and a stuck
     *  "showing" flag whose overlay is no longer on screen. */
    private void healStaleOverlayState() {
        long now = System.currentTimeMillis();
        android.content.SharedPreferences prefs = Config.prefs(this);
        long restUntil = prefs.getLong("rest_until", 0);
        String mode = prefs.getString("overlay_mode", "");
        android.content.SharedPreferences.Editor ed = prefs.edit();
        boolean dirty = false;
        if (restUntil > 0 && restUntil <= now) {
            ed.remove("rest_until"); dirty = true;
            if ("rest".equals(mode)) {
                ed.remove("overlay_mode").remove("overlay_pkg");
                mode = "";
            }
        } else if ("rest".equals(mode) && restUntil == 0) {
            ed.remove("overlay_mode").remove("overlay_pkg");
            dirty = true; mode = "";
        }
        long pomoShowUntil = prefs.getLong("pomo_show_until", 0);
        if (pomoShowUntil > 0 && pomoShowUntil <= now) {
            // v3.4.6: an expired pomo_show_until is always dropped.
            // It only ever gated the break page, and it is not
            // expired while that page is legitimately showing, so
            // removing it can never close a live break page. The
            // old code also required pomo to be empty, which left
            // it behind into the next focus round, where the tick
            // then closed the parent stop-password page.
            ed.remove("pomo_show_until");
            dirty = true;
            // overlay_mode is cleared cautiously: during focus it
            // may be the stop-password page, which must stay. In
            // break (page should be gone) or with no pomodoro at
            // all, a pomodoro mode is stale and goes.
            if ("pomodoro".equals(mode)
                    && !"focus".equals(pomodoroPhase())) {
                ed.remove("overlay_mode").remove("overlay_pkg");
                mode = "";
            }
        }
        if (dirty) { ed.commit(); lastOverlayShowAt = 0; }
        if (showingMessageId.length() > 0 && showingMessageAt > 0
                && now - showingMessageAt > 70000
                && !GuardAccessibilityService.isOverlayShowing()) {
            showingMessageId = "";
            showingMessageRequester = "";
            showingMessageSender = "";
            showingMessageAt = 0;
        }
    }

    /** Force-show an overlay page, bypassing the 8s throttle
     *  (floating-window stop button must open the password page). */
    private void showOverlayPageForce(String mode, String title,
                                      String sub, long endAt,
                                      String pkg, String label) {
        lastOverlayShowAt = 0;
        showOverlayPage(mode, title, sub, endAt, pkg, label);
    }

    /** Floating pomodoro window tapped 停止: open the pomodoro
     *  page where 家长结束 verifies the password (v3.4.5). */
    static void openPomodoroStopPage(Context ctx) {
        GuardService s = instance;
        if (s == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                GuardService svc = instance;
                if (svc == null) return;
                try {
                    String raw = Config.prefs(svc).getString("pomo", "");
                    if (raw.length() == 0) {
                        GuardAccessibilityService.hidePomodoroFloat();
                        return;
                    }
                    JSONObject pomo = new JSONObject(raw);
                    svc.showOverlayPageForce("pomodoro", "🍅 番茄钟",
                            "提前停止需要家长输密码。还剩",
                            pomo.optLong("phaseEndAt", 0), "", "");
                } catch (Exception ignored) {}
            }
        });
    }

    /** RestActivity buttons. Mode is passed explicitly: the
     *  activity already cleared overlay_mode synchronously, and a
     *  tick may have overwritten it since (v3.4.5). */
    static void onOverlayAction(Context ctx, final String action,
                                final String pkg, final String modeIn) {
        GuardService s = instance;
        if (s == null) {
            // Service dead: still clear the persisted state so the
            // next start / next reminder is not stuck behind a
            // rest page that no longer exists.
            if (ctx != null && ("parent_end".equals(action)
                    || "expired".equals(action))) {
                android.content.SharedPreferences.Editor ed =
                        Config.prefs(ctx).edit().remove("overlay_mode")
                                .remove("overlay_pkg");
                if ("rest".equals(modeIn)) ed.remove("rest_until");
                if ("pomodoro".equals(modeIn)
                        && "parent_end".equals(action)) {
                    ed.remove("pomo").remove("pomo_show_until");
                }
                ed.commit();
            }
            return;
        }
        s.handler.post(new Runnable() {
            @Override public void run() {
                GuardService svc = instance;
                if (svc == null) return;
                String mode = modeIn != null && modeIn.length() > 0
                        ? modeIn
                        : Config.prefs(svc).getString("overlay_mode", "");
                if ("extension_request".equals(action)) {
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("type", "extension_request");
                        obj.put("pkg", pkg);
                        obj.put("label", svc.labelFor(pkg));
                        obj.put("deviceId", Config.deviceId(svc));
                        obj.put("deviceName", Config.deviceName(svc));
                        obj.put("ts", System.currentTimeMillis());
                        svc.publishEncrypted(Config.stateTopic(svc),
                                obj.toString(), "alert");
                    } catch (Exception ignored) {}
                    svc.appendLog("🙋 已向家长申请多用 10 分钟："
                            + svc.labelFor(pkg));
                } else if ("parent_end".equals(action)) {
                    // Parent verified on the tablet itself.
                    if ("rest".equals(mode)) {
                        svc.endRestState();
                    } else if ("window".equals(mode)) {
                        Config.prefs(svc).edit().putLong(
                                "window_bypass_until",
                                System.currentTimeMillis() + 30 * 60000L)
                                .apply();
                    } else if ("limit".equals(mode)) {
                        Rules.addBonus(svc, pkg, 600);
                        Integer sb = svc.sessionBonusSec.get(pkg);
                        svc.sessionBonusSec.put(pkg,
                                (sb == null ? 0 : sb.intValue()) + 600);
                    } else if ("pomodoro".equals(mode)) {
                        svc.endPomodoroState();
                    }
                    if (!"rest".equals(mode)
                            && !"pomodoro".equals(mode)) {
                        svc.clearOverlayPage();
                    }
                    audit(svc, "在设备上结束" + mode + "拦截（家长验证）");
                    svc.publishState("state");
                } else if ("expired".equals(action)) {
                    if ("rest".equals(mode)) {
                        svc.endRestState();
                        svc.showLocalPopup("👀 休息结束，可以继续啦");
                        svc.publishState("state");
                    } else if ("pomodoro".equals(mode)) {
                        // Break page timed out; pomodoro itself is
                        // advanced by tickPomodoro, just drop the page.
                        Config.prefs(svc).edit()
                                .remove("pomo_show_until").commit();
                        svc.clearOverlayPage();
                    } else {
                        svc.clearOverlayPage();
                    }
                }
            }
        });
    }

    private void showLocalPopup(String text) {
        boolean shown = GuardAccessibilityService.showMessageOverlay(
                text, "local:" + System.currentTimeMillis(), true, true,
                "学伴守护",
                new GuardAccessibilityService.MessageCallback() {
                    @Override public void onMessageDone(String id,
                                                        String reason) {}
                });
        if (!shown) {
            postAlertNotification("学伴守护", text, 9400);
        }
    }

    private void startPomodoro(int focusMin, int breakMin) {
        startPomodoro(focusMin, breakMin, "家长远程");
    }

    private void startPomodoro(int focusMin, int breakMin,
                               String source) {
        try {
            JSONObject pomo = new JSONObject();
            pomo.put("focusMin", Math.max(1, focusMin));
            pomo.put("breakMin", Math.max(1, breakMin));
            pomo.put("phase", "focus");
            pomo.put("phaseEndAt", System.currentTimeMillis()
                    + Math.max(1, focusMin) * 60000L);
            pomo.put("cycle", 1);
            Config.prefs(this).edit().putString("pomo", pomo.toString())
                    .apply();
        } catch (Exception ignored) {}
        appendLog("🍅 番茄钟开始（" + source + "）：专注 "
                + focusMin + " 分钟，休息 " + breakMin + " 分钟");
        showLocalPopup("🍅 番茄钟开始，专注 " + focusMin + " 分钟");
        updatePomodoroFloat();
        publishState("state");
    }

    /** v3.4.5: child/parent on the monitored device itself starts
     *  a pomodoro from its home page — no password to start.
     *  Stopping early still needs the password (floating window /
     *  pomodoro page 家长结束）. Monitor side sees it via state. */
    static void startPomodoroLocal(Context ctx, int focusMin,
                                   int breakMin) {
        GuardService s = instance;
        if (s != null) {
            final int f = focusMin, b = breakMin;
            s.handler.post(new Runnable() {
                @Override public void run() {
                    GuardService svc = instance;
                    if (svc != null) svc.startPomodoro(f, b, "本机");
                }
            });
            return;
        }
        // Service not running: persist + start it; its tick shows
        // the floating window and publishes state.
        try {
            JSONObject pomo = new JSONObject();
            pomo.put("focusMin", Math.max(1, focusMin));
            pomo.put("breakMin", Math.max(1, breakMin));
            pomo.put("phase", "focus");
            pomo.put("phaseEndAt", System.currentTimeMillis()
                    + Math.max(1, focusMin) * 60000L);
            pomo.put("cycle", 1);
            Config.prefs(ctx).edit()
                    .putString("pomo", pomo.toString()).commit();
            appendLog(ctx, "🍅 番茄钟开始（本机）：专注 "
                    + focusMin + " 分钟");
        } catch (Exception ignored) {}
        try { GuardService.start(ctx); } catch (Exception ignored) {}
    }

    /** Push current pomodoro countdown to the floating window
     *  (focus phase), or hide it (break fullscreen / not running). */
    private void updatePomodoroFloat() {
        String raw = Config.prefs(this).getString("pomo", "");
        if (raw.length() == 0) {
            GuardAccessibilityService.hidePomodoroFloat();
            return;
        }
        try {
            JSONObject pomo = new JSONObject(raw);
            String phase = pomo.optString("phase", "focus");
            long endAt = pomo.optLong("phaseEndAt", 0);
            long restUntil = Config.prefs(this)
                    .getLong("rest_until", 0);
            if (!"focus".equals(phase)
                    || restUntil > System.currentTimeMillis()) {
                // Break = fullscreen rest page; remote rest also
                // fullscreen. Floating window only during focus.
                GuardAccessibilityService.hidePomodoroFloat();
                return;
            }
            GuardAccessibilityService.showPomodoroFloat(
                    endAt, pomo.optInt("cycle", 1));
        } catch (Exception ignored) {}
    }

    private void tickPomodoro(long now) {
        String raw = Config.prefs(this).getString("pomo", "");
        if (raw.length() == 0) {
            GuardAccessibilityService.hidePomodoroFloat();
            return;
        }
        updatePomodoroFloat();
        try {
            JSONObject pomo = new JSONObject(raw);
            long endAt = pomo.optLong("phaseEndAt", 0);
            if (now < endAt) return;
            String phase = pomo.optString("phase", "focus");
            int focusMin = pomo.optInt("focusMin", 25);
            int breakMin = pomo.optInt("breakMin", 5);
            if ("focus".equals(phase)) {
                pomo.put("phase", "break");
                pomo.put("phaseEndAt", now + breakMin * 60000L);
                showOverlayPage("pomodoro", "🍅 专注完成！",
                        "休息 " + breakMin + " 分钟，看看远处。还剩",
                        now + breakMin * 60000L, "", "");
                Config.prefs(this).edit().putLong("pomo_show_until",
                        now + breakMin * 60000L).apply();
                appendLog("🍅 番茄钟：专注完成，进入休息");
            } else {
                pomo.put("phase", "focus");
                pomo.put("phaseEndAt", now + focusMin * 60000L);
                pomo.put("cycle", pomo.optInt("cycle", 1) + 1);
                // v3.4.6: the break page is over — clear its
                // show-until and mode synchronously, in the same
                // breath as the phase change. Leaving them behind
                // made the tick close the parent stop-password
                // page within a second in round 2+. Only a
                // pomodoro mode is cleared, so a rest/window/limit
                // page that took over meanwhile is not dismissed.
                android.content.SharedPreferences.Editor ed =
                        Config.prefs(this).edit()
                                .remove("pomo_show_until");
                if ("pomodoro".equals(Config.prefs(this)
                        .getString("overlay_mode", ""))) {
                    ed.remove("overlay_mode").remove("overlay_pkg");
                    lastOverlayShowAt = 0;
                }
                ed.commit();
                showLocalPopup("🍅 休息结束，开始第 "
                        + pomo.optInt("cycle", 1) + " 轮专注");
                appendLog("🍅 番茄钟：休息结束，新一轮专注");
            }
            Config.prefs(this).edit().putString("pomo", pomo.toString())
                    .apply();
            publishState("state");
        } catch (Exception ignored) {}
    }

    // ---------- v3.0 enforcement tick (controlled, 1s) ----------

    private boolean isClockLike(String pkg) {
        String p = pkg.toLowerCase(Locale.US);
        return p.contains("clock") || p.contains("deskclock")
                || p.contains("calendar") || p.contains("calculator")
                || p.contains("dictionary") || p.contains("dict");
    }

    private void bounce(String pkg, String note, boolean alert) {
        long now = System.currentTimeMillis();
        Long last = bounceAt.get(pkg);
        closeApp(pkg);
        if (last != null && now - last.longValue() < 30000) return;
        bounceAt.put(pkg, now);
        Rules.bumpCounter(this, "blocked");
        appendLog("⛔ " + note);
        if (alert) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("type", "rule_alert");
                obj.put("pkg", pkg);
                obj.put("label", labelFor(pkg));
                obj.put("note", note);
                obj.put("deviceId", Config.deviceId(this));
                obj.put("deviceName", Config.deviceName(this));
                obj.put("ts", now);
                publishEncrypted(Config.stateTopic(this),
                        obj.toString(), "alert");
            } catch (Exception ignored) {}
        }
    }

    private void flushUsageBuffer() {
        if (usageBufferSec > 0 && usageBufferPkg.length() > 0) {
            Rules.addUsage(this, usageBufferPkg, usageBufferLabel,
                    usageBufferSec);
        }
        usageBufferSec = 0;
        usageBufferPkg = "";
        usageBufferLabel = "";
    }

    /** v3.4.6: one shared app-limit calculation, used both to
     *  raise the limit page and to re-check (and take down) a
     *  limit page that is already up, so the two can never drift.
     *  Returns null when the app has no limit entry, else
     *  {dailyHit, sessionHit, usedSec, dailyCap, sessionSec,
     *  sessionCap, dailyMin, sessionMin} with hits as 1/0. Daily
     *  figures are today's usage + bonus; session figures are
     *  this session's length + session bonus. */
    private int[] limitState(JSONObject rules, String pkg, long now) {
        JSONObject limits = rules == null ? null
                : rules.optJSONObject("limits");
        JSONObject lim = limits == null ? null
                : limits.optJSONObject(pkg);
        if (lim == null) return null;
        int dailyMin = lim.optInt("dailyMin", 0);
        int sessionMin = lim.optInt("sessionMin", 0);
        int usedSec = Rules.usageSecToday(this, pkg)
                + (pkg.equals(usageBufferPkg) ? usageBufferSec : 0);
        int dailyCap = dailyMin * 60 + Rules.bonusSecToday(this, pkg);
        Long sStart = sessionStartAt.get(pkg);
        int sessionSec = sStart == null ? 0
                : (int) ((now - sStart.longValue()) / 1000);
        Integer sb = sessionBonusSec.get(pkg);
        int sessionCap = sessionMin * 60
                + (sb == null ? 0 : sb.intValue());
        return new int[] {
                dailyMin > 0 && usedSec >= dailyCap ? 1 : 0,
                sessionMin > 0 && sessionSec >= sessionCap ? 1 : 0,
                usedSec, dailyCap, sessionSec, sessionCap,
                dailyMin, sessionMin };
    }

    private void tickRules() {
        long now = System.currentTimeMillis();
        // 远程休息
        long restUntil = Config.prefs(this).getLong("rest_until", 0);
        if (restUntil > now) {
            GuardAccessibilityService.hidePomodoroFloat();
            showOverlayPage("rest", "休息一下 👀", "看看远处，放松眼睛。还剩",
                    restUntil, "", "");
            return;
        } else if (restUntil > 0) {
            // Timed out: clean fully even if overlay_mode was
            // overwritten meanwhile (v3.4.5 stale-state bug).
            endRestState();
            showLocalPopup("👀 休息结束，可以继续啦");
            publishState("state");
        }
        tickPomodoro(now);
        long pomoShowUntil = Config.prefs(this)
                .getLong("pomo_show_until", 0);
        if (pomoShowUntil > 0 && now >= pomoShowUntil) {
            // v3.4.6: always drop the expired marker itself (the
            // old code only cleared the page and left the marker
            // to fire again next round). During focus the
            // pomodoro page is the parent stop-password page —
            // never close it here; only in break, or with no
            // pomodoro running, is the page stale and taken down.
            // A rest/window/limit page that took over meanwhile
            // keeps its mode.
            Config.prefs(this).edit()
                    .remove("pomo_show_until").commit();
            if (!"focus".equals(pomodoroPhase())
                    && "pomodoro".equals(Config.prefs(this)
                            .getString("overlay_mode", ""))) {
                clearOverlayPage();
            }
        }

        JSONObject rules = Rules.get(this, Config.deviceId(this));
        // 时段结束/家长放行后自动撤掉时段休息页（覆盖页在前台时
        // currentPackage 是自家应用，下面的 regular 判断会提前返回）。
        if ("window".equals(Config.prefs(this)
                .getString("overlay_mode", ""))
                && (!rules.optBoolean("windowOn", false)
                    || now < Config.prefs(this)
                            .getLong("window_bypass_until", 0)
                    || Rules.insideWindow(
                            rules.optString("windowStart", "07:00"),
                            rules.optString("windowEnd", "21:30")))) {
            clearOverlayPage();
        }
        // v3.4.6: same self-take-down for the limit page. While it
        // is up, currentPackage is our own app and the !regular
        // return below skips the limit check, so a parent raising
        // or cancelling the limit (or a new day starting) could
        // never dismiss it. Re-check the persisted overlay_pkg
        // against current rules/usage/bonus every tick; an empty
        // overlay_pkg is a pre-v3.4.6 leftover — just let go.
        if ("limit".equals(Config.prefs(this)
                .getString("overlay_mode", ""))) {
            String limitPkg = Config.prefs(this)
                    .getString("overlay_pkg", "");
            int[] ls = limitPkg == null || limitPkg.length() == 0
                    ? null : limitState(rules, limitPkg, now);
            if (limitPkg == null || limitPkg.length() == 0
                    || ls == null || (ls[0] == 0 && ls[1] == 0)) {
                clearOverlayPage();
            }
        }
        String pkg = currentPackage;
        boolean regular = pkg != null && pkg.length() > 0
                && !pkg.equals(getPackageName())
                && !isLauncherOrSystemUiPkg(pkg) && !inRecents;

        // 用量统计 + 单次会话
        if (regular && screenOn()) {
            if (!pkg.equals(usageBufferPkg)) {
                flushUsageBuffer();
                usageBufferPkg = pkg;
                usageBufferLabel = currentLabel;
            }
            usageBufferSec++;
            if (usageBufferSec >= 5) flushUsageBuffer();
            Long seen = sessionLastSeenAt.get(pkg);
            if (seen == null || now - seen.longValue() > 60000
                    || !sessionStartAt.containsKey(pkg)) {
                if (seen == null || now - seen.longValue() > 60000) {
                    sessionStartAt.put(pkg, now);
                    sessionBonusSec.remove(pkg);
                }
            }
            sessionLastSeenAt.put(pkg, now);
        } else {
            flushUsageBuffer();
        }

        // 开应用提醒（关注名单）
        if (regular && !pkg.equals(lastTickPkg)) {
            java.util.Set<String> watch =
                    Rules.stringSet(rules.optJSONArray("watch"));
            if (watch.contains(pkg)) {
                Long last = watchAlertAt.get(pkg);
                if (last == null || now - last.longValue() > 5 * 60000L) {
                    watchAlertAt.put(pkg, now);
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("type", "watch_alert");
                        obj.put("pkg", pkg);
                        obj.put("label", labelFor(pkg));
                        obj.put("deviceId", Config.deviceId(this));
                        obj.put("deviceName", Config.deviceName(this));
                        obj.put("ts", now);
                        publishEncrypted(Config.stateTopic(this),
                                obj.toString(), "alert");
                    } catch (Exception ignored) {}
                }
            }
        }
        lastTickPkg = regular ? pkg : "";

        if (!regular) return;
        java.util.Set<String> whitelist =
                Rules.stringSet(rules.optJSONArray("whitelist"));

        // 使用时段
        if (rules.optBoolean("windowOn", false)
                && now >= Config.prefs(this)
                        .getLong("window_bypass_until", 0)
                && !Rules.insideWindow(rules.optString("windowStart", "07:00"),
                        rules.optString("windowEnd", "21:30"))) {
            if (!whitelist.contains(pkg) && !isClockLike(pkg)
                    && !isProtectedPackage(pkg)) {
                showOverlayPage("window", "🌙 现在是休息时段",
                        "可用时段 " + rules.optString("windowStart", "07:00")
                                + "–" + rules.optString("windowEnd", "21:30")
                                + "，学习应用和时钟仍可使用", 0, pkg,
                        labelFor(pkg));
                bounce(pkg, "使用时段外拦截：" + labelFor(pkg), false);
                return;
            }
        } else if ("window".equals(Config.prefs(this)
                .getString("overlay_mode", ""))) {
            clearOverlayPage();
        }

        // 白名单模式：白名单外全部拦截（含分屏/小窗可见应用）
        if (rules.optBoolean("studyOn", false)) {
            for (VisibleApp va : collectVisibleApps()) {
                if (!whitelist.contains(va.pkg)
                        && !isProtectedPackage(va.pkg)) {
                    bounce(va.pkg, "白名单模式拦截：" + va.label, true);
                    return;
                }
            }
            if (!whitelist.contains(pkg) && !isProtectedPackage(pkg)) {
                bounce(pkg, "白名单模式拦截：" + labelFor(pkg), true);
                return;
            }
        }

        // 应用限时 (shared calculation with the limit-page
        // re-check above, v3.4.6)
        int[] ls = limitState(rules, pkg, now);
        if (ls != null) {
            boolean dailyHit = ls[0] != 0;
            boolean sessionHit = ls[1] != 0;
            int usedSec = ls[2];
            int dailyCap = ls[3];
            int sessionSec = ls[4];
            int sessionCap = ls[5];
            int dailyMin = ls[6];
            int sessionMin = ls[7];
            if (dailyHit || sessionHit) {
                flushUsageBuffer();
                showOverlayPage("limit", "⏰ " + labelFor(pkg) + " 时间到啦",
                        dailyHit ? "今天的用量已达上限，明天再用吧"
                                : "这次用得够久了，休息一下再继续",
                        0, pkg, labelFor(pkg));
                bounce(pkg, "限时拦截：" + labelFor(pkg)
                        + (dailyHit ? "（每日上限）" : "（单次上限）"), true);
                return;
            }
            // 80% / 还剩5分钟提醒（每应用每天一次）
            String warnKey = Rules.todayKey() + ":" + pkg;
            if (!limitWarned.contains(warnKey)) {
                int remain = Integer.MAX_VALUE;
                if (dailyMin > 0) remain = Math.min(remain, dailyCap - usedSec);
                if (sessionMin > 0) {
                    remain = Math.min(remain, sessionCap - sessionSec);
                }
                boolean nearCap = remain <= 300;
                boolean eighty = (dailyMin > 0 && usedSec >= dailyCap * 0.8)
                        || (sessionMin > 0
                            && sessionSec >= sessionCap * 0.8);
                if (nearCap || eighty) {
                    limitWarned.add(warnKey);
                    showLocalPopup("⏰ " + labelFor(pkg) + " 还剩约 "
                            + Math.max(1, remain / 60)
                            + " 分钟，到时会自动关闭");
                }
            }
        }
    }

    // ---------- v3.0 新装应用提醒 ----------

    private void registerPackageReceiver() {
        if (packageReceiver != null) return;
        packageReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if (Config.isControl(GuardService.this)) return;
                if (intent.getBooleanExtra(
                        Intent.EXTRA_REPLACING, false)) return;
                try {
                    String pkg = intent.getData() == null ? ""
                            : intent.getData().getSchemeSpecificPart();
                    if (pkg == null || pkg.length() == 0
                            || pkg.equals(getPackageName())) return;
                    boolean removed = Intent.ACTION_PACKAGE_REMOVED
                            .equals(intent.getAction());
                    String label = labelFor(pkg);
                    appendLog(removed ? "🗑 已卸载应用：" + label
                            : "🆕 新装应用：" + label);
                    JSONObject obj = new JSONObject();
                    obj.put("type", "app_installed");
                    obj.put("pkg", pkg);
                    obj.put("label", label);
                    obj.put("deviceId", Config.deviceId(GuardService.this));
                    obj.put("deviceName", Config.deviceName(GuardService.this));
                    obj.put("ts", System.currentTimeMillis());
                    publishEncrypted(Config.stateTopic(GuardService.this),
                            obj.toString(), "alert");
                } catch (Exception ignored) {}
            }
        };
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
            f.addAction(Intent.ACTION_PACKAGE_REMOVED);
            f.addDataScheme("package");
            registerReceiver(packageReceiver, f);
        } catch (Exception ignored) {}
    }

    // ---------- v3.0 每日简报 (control) ----------

    private void checkBriefing() {
        long now = System.currentTimeMillis();
        if (now - lastBriefingCheckAt < 60000) return;
        lastBriefingCheckAt = now;
        if (!Config.prefs(this).getBoolean("briefing_on", true)) return;
        String hm = Config.prefs(this).getString("briefing_time", "21:00");
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60
                + cal.get(java.util.Calendar.MINUTE);
        if (nowMin < Rules.parseHm(hm, 21 * 60)) return;
        String today = Rules.todayKey();
        if (today.equals(Config.prefs(this)
                .getString("last_briefing_date", ""))) return;
        // Build summary from latest device states.
        StringBuilder sb = new StringBuilder();
        try {
            JSONObject devices = new JSONObject(Config.devicesJson(this));
            java.util.Iterator<String> keys = devices.keys();
            while (keys.hasNext()) {
                JSONObject entry = devices.optJSONObject(keys.next());
                if (entry == null) continue;
                JSONObject state = entry.optJSONObject("state");
                if (state == null) continue;
                JSONArray usage = state.optJSONArray("usageToday");
                int total = 0;
                String top = "";
                if (usage != null) {
                    for (int i = 0; i < usage.length(); i++) {
                        JSONObject u = usage.optJSONObject(i);
                        if (u == null) continue;
                        total += u.optInt("sec", 0);
                        if (i == 0) {
                            top = u.optString("label", "")
                                    + " " + Rules.fmtDuration(
                                            u.optInt("sec", 0));
                        }
                    }
                }
                if (sb.length() > 0) sb.append("；");
                sb.append(entry.optString("name", "设备"))
                        .append(" 今日 ").append(Rules.fmtDuration(total));
                if (top.length() > 0) sb.append("，最多 ").append(top);
                int blocked = state.optInt("blockedToday", 0);
                if (blocked > 0) sb.append("，拦截 ").append(blocked).append(" 次");
            }
        } catch (Exception ignored) {}
        Config.prefs(this).edit().putString("last_briefing_date", today)
                .apply();
        if (sb.length() == 0) return;
        appendLog("📊 每日简报：" + sb.toString());
        postAlertNotification("📊 今日设备简报", sb.toString(), 9500);
    }

    private void broadcastUpdate() {
        try {
            Intent i = new Intent(ACTION_UPDATE);
            i.setPackage(getPackageName());
            sendBroadcast(i);
        } catch (Exception ignored) {}
    }
}
