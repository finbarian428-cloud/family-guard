package com.familyguard.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class Config {
    static final String ROLE_CONTROL = "control";
    static final String ROLE_CONTROLLED = "controlled";

    private static final String PREFS = "family_guard";

    private Config() {}

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isConfigured(Context ctx) {
        return prefs(ctx).getBoolean("configured", false);
    }

    static String role(Context ctx) {
        return prefs(ctx).getString("role", "");
    }

    static boolean isControl(Context ctx) {
        return ROLE_CONTROL.equals(role(ctx));
    }

    /**
     * Switch role in place (v1.10 切换监控端/被监控端）: only role and
     * (optionally) device name change. Family code, password hash, comm
     * key, deviceId, blacklist, device registry and screenshots are all
     * preserved, so no re-pairing is needed after a switch.
     */
    static void setRole(Context ctx, String role, String deviceName) {
        SharedPreferences.Editor e = prefs(ctx).edit()
                .putString("role", role)
                .putBoolean("configured", true)
                .putBoolean("service_enabled", true);
        if (deviceName != null && deviceName.trim().length() > 0) {
            e.putString("device_name", deviceName.trim());
        }
        e.apply();
    }

    static String deviceName(Context ctx) {
        return prefs(ctx).getString("device_name", "我的设备");
    }

    static void setDeviceName(Context ctx, String name) {
        if (name != null && name.trim().length() > 0) {
            prefs(ctx).edit().putString("device_name", name.trim()).apply();
        }
    }

    // ----- control-end notification preferences (settings page, v2.0) -----

    static boolean notifyAlerts(Context ctx) {
        return prefs(ctx).getBoolean("notify_alerts", true);
    }

    static void setNotifyAlerts(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("notify_alerts", on).apply();
    }

    static boolean offlineAlerts(Context ctx) {
        return prefs(ctx).getBoolean("offline_alerts", true);
    }

    static void setOfflineAlerts(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("offline_alerts", on).apply();
    }

    // ----- 小终端 (v1.4.0, control end, per-device, default OFF) -----
    // A desk/wall ESP32 terminal shows a status summary so monitoring
    // does not occupy a phone. Default off: most families have no
    // terminal, and turning it on starts broadcasting an encrypted
    // summary (device names, current apps, battery, alerts — never
    // screenshots) on the LAN and the relay, so it should be an
    // explicit choice on the monitoring device that owns the summary.

    static boolean terminalEnabled(Context ctx) {
        return prefs(ctx).getBoolean("terminal_enabled", false);
    }

    static void setTerminalEnabled(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("terminal_enabled", on).apply();
    }

    // ----- 远程息屏锁屏方式 (v1.4.6, control end, per-device) -----
    // "admin" = 第三方锁屏 (device-admin lockNow; next unlock may
    // demand the PIN/password and refuse fingerprint/face).
    // "gesture" = 系统双击锁屏 (go home, double-tap a blank area of
    // the desktop; needs the tablet's own 双击空白处锁屏 setting on,
    // unlock behaves exactly like the user locked it by hand).
    // Stored on the monitoring device that sends the command, so
    // each parent phone keeps its own choice.
    static final String SCREEN_OFF_ADMIN = "admin";
    static final String SCREEN_OFF_GESTURE = "gesture";

    static String screenOffMode(Context ctx, String deviceId) {
        String v = null;
        if (deviceId != null && deviceId.length() > 0) {
            v = prefs(ctx).getString(
                    "screen_off_mode_" + deviceId, null);
        }
        if (v == null) {
            v = prefs(ctx).getString("screen_off_mode",
                    SCREEN_OFF_ADMIN);
        }
        return SCREEN_OFF_GESTURE.equals(v) ? v : SCREEN_OFF_ADMIN;
    }

    static void setScreenOffMode(Context ctx, String deviceId,
            String mode) {
        String key = deviceId != null && deviceId.length() > 0
                ? "screen_off_mode_" + deviceId : "screen_off_mode";
        prefs(ctx).edit().putString(key,
                SCREEN_OFF_GESTURE.equals(mode)
                        ? SCREEN_OFF_GESTURE : SCREEN_OFF_ADMIN).apply();
    }

    // ----- screenshot retention (control end, v2.1) -----
    // Screenshots are view-once patrol images, not an archive: only the
    // latest per device is ever kept, and it auto-expires per this
    // setting. "view_once" = delete after fullscreen viewing (and any
    // leftover after 1h), "1h" = keep 1 hour (default), "keep" = keep
    // latest until replaced or manually deleted.
    static final String SHOT_KEEP_VIEW_ONCE = "view_once";
    static final String SHOT_KEEP_1H = "1h";
    static final String SHOT_KEEP_LATEST = "keep";

    static String screenshotRetention(Context ctx) {
        return prefs(ctx).getString("screenshot_retention", SHOT_KEEP_1H);
    }

    static void setScreenshotRetention(Context ctx, String value) {
        prefs(ctx).edit().putString("screenshot_retention", value).apply();
    }

    static String screenshotRetentionLabel(Context ctx) {
        String v = screenshotRetention(ctx);
        if (SHOT_KEEP_VIEW_ONCE.equals(v)) return "看完即删";
        if (SHOT_KEEP_LATEST.equals(v)) return "保留最近一张";
        return "保留 1 小时";
    }

    // ----- transport mode (v2.2 LAN-first hybrid) -----
    // "auto" = LAN direct preferred, MQTT internet relay as fallback
    // (default). "lan" = LAN only, never touch the internet relay.
    // "internet" = MQTT relay only (pre-v2.2 behaviour).
    static final String TRANSPORT_AUTO = "auto";
    static final String TRANSPORT_LAN = "lan";
    static final String TRANSPORT_INTERNET = "internet";

    /** 局域网下放宽验证 (v3.3.0): default on. When LAN-direct,
     *  routine settings accept 操作密码 / 30-min sessions so the
     *  main password can be very long. Blacklist + password
     *  change/backup/pairing/anti-uninstall stay strict. */
    static boolean lanRelaxedAuth(Context ctx) {
        return prefs(ctx).getBoolean("lan_relaxed_auth", true);
    }

    static void setLanRelaxedAuth(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("lan_relaxed_auth", on).apply();
    }

    static String transportMode(Context ctx) {
        return prefs(ctx).getString("transport_mode", TRANSPORT_AUTO);
    }

    static String transportModeLabel(Context ctx) {
        return transportModeLabelOf(transportMode(ctx));
    }

    static String transportModeLabelOf(String m) {
        if (TRANSPORT_LAN.equals(m)) return "仅局域网";
        if (TRANSPORT_INTERNET.equals(m)) return "仅互联网";
        return "自动（局域网优先）";
    }

    /** Optional self-hosted MQTT broker (host "" = public defaults). */
    static String customMqttHost(Context ctx) {
        return prefs(ctx).getString("mqtt_host", "").trim();
    }

    static int customMqttPort(Context ctx) {
        int p = prefs(ctx).getInt("mqtt_port", 1883);
        return p >= 1 && p <= 65535 ? p : 1883;
    }

    // ----- communication settings family sync (v2.5.1) -----
    // {mode, custom broker host/port, version, updatedAt, origin}
    // syncs family-wide on the sync topic like the 操作密码 record:
    // change on one device (op PIN / main password gated), every
    // device applies the newer version and restarts its transport.
    // Last-writer-wins by (version, originDeviceId); version is a
    // millisecond timestamp bumped past anything already seen.

    static long commModeVersion(Context ctx) {
        return prefs(ctx).getLong("comm_mode_version", 0);
    }

    static long commModeUpdatedAt(Context ctx) {
        return prefs(ctx).getLong("comm_mode_updated_at", 0);
    }

    static String commModeOrigin(Context ctx) {
        return prefs(ctx).getString("comm_mode_origin", "");
    }

    private static long nextCommModeVersion(Context ctx) {
        return Math.max(System.currentTimeMillis(),
                commModeVersion(ctx) + 1);
    }

    /**
     * Pre-v2.5.1 non-default settings were chosen deliberately, so
     * stamp them version 1 to win over untouched defaults (version
     * 0); any real v2.5.1 change carries a millisecond version.
     */
    static void ensureCommModeVersion(Context ctx) {
        if (commModeVersion(ctx) == 0
                && (!TRANSPORT_AUTO.equals(transportMode(ctx))
                    || customMqttHost(ctx).length() > 0)) {
            prefs(ctx).edit()
                    .putLong("comm_mode_version", 1)
                    .putLong("comm_mode_updated_at", 1)
                    .putString("comm_mode_origin", deviceId(ctx))
                    .apply();
        }
    }

    /** Local change: bump version; caller broadcasts the sync. */
    static void setTransportMode(Context ctx, String mode) {
        long version = nextCommModeVersion(ctx);
        prefs(ctx).edit()
                .putString("transport_mode", mode)
                .putLong("comm_mode_version", version)
                .putLong("comm_mode_updated_at", version)
                .putString("comm_mode_origin", deviceId(ctx))
                .apply();
    }

    /** Local change: bump version; caller broadcasts the sync. */
    static void setCustomMqtt(Context ctx, String host, int port) {
        long version = nextCommModeVersion(ctx);
        prefs(ctx).edit()
                .putString("mqtt_host", host == null ? "" : host.trim())
                .putInt("mqtt_port", port)
                .putLong("comm_mode_version", version)
                .putLong("comm_mode_updated_at", version)
                .putString("comm_mode_origin", deviceId(ctx))
                .apply();
    }

    /** Apply a synced comm record if newer. True when changed. */
    static boolean applyCommModeSync(Context ctx, String mode,
                                     String host, int port,
                                     long version, long updatedAt,
                                     String origin) {
        if (version <= 0) return false;
        if (!TRANSPORT_AUTO.equals(mode)
                && !TRANSPORT_LAN.equals(mode)
                && !TRANSPORT_INTERNET.equals(mode)) return false;
        if (origin == null) origin = "";
        long curVersion = commModeVersion(ctx);
        String curOrigin = commModeOrigin(ctx);
        boolean newer = version > curVersion
                || (version == curVersion
                    && origin.compareTo(curOrigin) > 0);
        if (!newer) return false;
        prefs(ctx).edit()
                .putString("transport_mode", mode)
                .putString("mqtt_host", host == null ? "" : host.trim())
                .putInt("mqtt_port",
                        port >= 1 && port <= 65535 ? port : 1883)
                .putLong("comm_mode_version", version)
                .putLong("comm_mode_updated_at",
                        updatedAt > 0 ? updatedAt : version)
                .putString("comm_mode_origin", origin)
                .apply();
        return true;
    }


    // ----- 家长自称 (v2.5.2) -----
    // How the parent refers to themselves in the reminder popup /
    // notification: 来自{自称}的提醒， with the 自称 word bold orange.
    // Default 家长； presets 爸爸/妈妈/家长 or custom (max 8 chars).
    // PER-DEVICE, deliberately NOT synced: 爸爸's phone says 爸爸,
    // 妈妈's phone says 妈妈. Stored locally only; each show_message
    // command carries this device's senderTitle and the tablet
    // displays that. Changing it is op-PIN/main-password gated.
    static final String DEFAULT_PARENT_NAME = "家长";
    static final int PARENT_NAME_MAX = 8;
    /** Orange used to highlight the 自称 word (#F57C00). */
    static final int PARENT_NAME_COLOR = 0xFFF57C00;

    /** Trim, strip control chars/newlines, cap at 8 code points. */
    static String sanitizeParentName(String name) {
        if (name == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F) continue;
            sb.append(c);
        }
        String s = sb.toString().trim();
        if (s.codePointCount(0, s.length()) > PARENT_NAME_MAX) {
            s = s.substring(0, s.offsetByCodePoints(0, PARENT_NAME_MAX))
                    .trim();
        }
        return s;
    }

    static String parentName(Context ctx) {
        String s = sanitizeParentName(
                prefs(ctx).getString("parent_name", ""));
        return s.length() > 0 ? s : DEFAULT_PARENT_NAME;
    }

    /** 来自{自称}的提醒 with the 自称 word bold + orange. */
    static CharSequence reminderTitle(String name) {
        String n = sanitizeParentName(name);
        if (n.length() == 0) n = DEFAULT_PARENT_NAME;
        String title = "来自" + n + "的提醒";
        android.text.SpannableString span =
                new android.text.SpannableString(title);
        int start = 2;
        int end = start + n.length();
        span.setSpan(new android.text.style.ForegroundColorSpan(
                        PARENT_NAME_COLOR),
                start, end,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new android.text.style.StyleSpan(
                        android.graphics.Typeface.BOLD),
                start, end,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }

    static CharSequence reminderTitle(Context ctx) {
        return reminderTitle(parentName(ctx));
    }

    /** Local-only change (per-device, never synced). */
    static void setParentName(Context ctx, String name) {
        String n = sanitizeParentName(name);
        if (n.length() == 0) n = DEFAULT_PARENT_NAME;
        prefs(ctx).edit().putString("parent_name", n).apply();
    }

    /**
     * Stable unique id for this device. An already-stored id is always kept
     * (upgrading must not create a duplicate entry on the control end).
     * For a fresh install the id is derived from ANDROID_ID, which is
     * scoped to this signing key + user and survives uninstall/reinstall,
     * so reinstalling the tablet app reuses the same control-end entry
     * instead of leaving a stale duplicate behind.
     */
    static String deviceId(Context ctx) {
        String id = prefs(ctx).getString("device_id", null);
        if (id == null || id.length() == 0) {
            String androidId = null;
            try {
                androidId = Settings.Secure.getString(
                        ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            } catch (Exception ignored) {}
            // 9774d56d682e549c is the well-known broken/emulator ANDROID_ID.
            if (androidId != null && androidId.length() > 0
                    && !"9774d56d682e549c".equals(androidId)) {
                id = "aid-" + Crypto.sha256Hex(
                        "familyguard-device:" + androidId).substring(0, 32);
            } else {
                id = UUID.randomUUID().toString();
            }
            prefs(ctx).edit().putString("device_id", id).apply();
        }
        return id;
    }

    // ----- control end: registry of known controlled devices -----
    // Stored as one JSON object: { deviceId: {name,last_seen,offline_notified,state:{...}} }

    static String devicesJson(Context ctx) {
        return prefs(ctx).getString("devices", "{}");
    }

    static void setDevicesJson(Context ctx, String json) {
        prefs(ctx).edit().putString("devices", json).apply();
    }

    static String selectedDeviceId(Context ctx) {
        return prefs(ctx).getString("selected_device_id", "");
    }

    static void setSelectedDeviceId(Context ctx, String id) {
        prefs(ctx).edit().putString("selected_device_id", id).apply();
    }

    // ----- remote warning message （发提醒， v2.5, control end) -----
    // Recent custom texts (JSON array, newest first, max 6) so the
    // parent can re-send a phrase with one tap; vibrate/sound toggles
    // remembered between sends.

    static java.util.List<String> recentMessages(Context ctx) {
        java.util.List<String> out = new ArrayList<String>();
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    prefs(ctx).getString("recent_messages", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "");
                if (s.length() > 0) out.add(s);
            }
        } catch (Exception ignored) {}
        return out;
    }

    static void addRecentMessage(Context ctx, String text) {
        if (text == null) return;
        String t = text.trim();
        if (t.length() == 0) return;
        java.util.List<String> list = recentMessages(ctx);
        list.remove(t);
        list.add(0, t);
        while (list.size() > 6) list.remove(list.size() - 1);
        prefs(ctx).edit().putString("recent_messages",
                new org.json.JSONArray(list).toString()).apply();
    }

    // ----- 提醒预设 (editable, family-synced, v3.0.1) -----
    // Shared by both parents: edit/add/delete/reorder/reset on any
    // control device syncs encrypted (version/ts LWW like 操作密码).
    // Recent custom texts above stay per-device and separate.
    static final String[] DEFAULT_MESSAGE_PRESETS = {
            "赶紧学习，别看没用的", "专心写作业",
            "休息一下眼睛，看看远处", "还有 10 分钟就结束",
            "放下设备，过来吃饭", "该睡觉了，关设备吧"};

    static java.util.List<String> messagePresets(Context ctx) {
        java.util.List<String> out = new ArrayList<String>();
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    prefs(ctx).getString("message_presets", ""));
            for (int i = 0; i < arr.length(); i++) {
                String t = arr.optString(i, "").trim();
                if (t.length() > 0) out.add(t);
            }
        } catch (Exception ignored) {}
        if (out.isEmpty()) {
            for (String d : DEFAULT_MESSAGE_PRESETS) out.add(d);
        }
        return out;
    }

    static long messagePresetsVersion(Context ctx) {
        return prefs(ctx).getLong("message_presets_version", 0);
    }

    static String messagePresetsOrigin(Context ctx) {
        return prefs(ctx).getString("message_presets_origin", "");
    }

    /** Local edit: store + bump version; caller broadcasts sync. */
    static void setMessagePresets(Context ctx,
                                  java.util.List<String> presets) {
        long version = Math.max(System.currentTimeMillis(),
                messagePresetsVersion(ctx) + 1);
        prefs(ctx).edit()
                .putString("message_presets",
                        new org.json.JSONArray(presets).toString())
                .putLong("message_presets_version", version)
                .putString("message_presets_origin", deviceId(ctx))
                .apply();
    }

    static boolean applyMessagePresetsSync(Context ctx,
            java.util.List<String> presets, long version,
            String origin) {
        if (version <= 0 || presets == null || presets.isEmpty()) {
            return false;
        }
        if (origin == null) origin = "";
        long cur = messagePresetsVersion(ctx);
        boolean newer = version > cur || (version == cur
                && origin.compareTo(messagePresetsOrigin(ctx)) > 0);
        if (!newer) return false;
        prefs(ctx).edit()
                .putString("message_presets",
                        new org.json.JSONArray(presets).toString())
                .putLong("message_presets_version", version)
                .putString("message_presets_origin", origin)
                .apply();
        return true;
    }

    static boolean messageVibrate(Context ctx) {
        return prefs(ctx).getBoolean("message_vibrate", true);
    }

    static boolean messageSound(Context ctx) {
        return prefs(ctx).getBoolean("message_sound", true);
    }

    static void setMessageAlertPrefs(Context ctx, boolean vibrate,
                                     boolean sound) {
        prefs(ctx).edit()
                .putBoolean("message_vibrate", vibrate)
                .putBoolean("message_sound", sound)
                .apply();
    }

    // ----- credential strength (v2.5 security hardening) -----
    // The comm key is derived from password + family code, so a weak
    // password/family code is the main attack surface (anyone who can
    // reach the relay topic can try to guess offline). Score 0..4.

    private static final String[] COMMON_PATTERNS = {
            "123456", "12345678", "123456789", "111111", "000000",
            "password", "qwerty", "abc123", "888888", "666666",
            "123123", "654321", "woaini", "5201314", "family",
            "home2024", "home2025", "home2026"
    };

    static boolean isCommonPattern(String s) {
        if (s == null) return true;
        String low = s.toLowerCase(java.util.Locale.US);
        for (String c : COMMON_PATTERNS) {
            if (low.equals(c) || low.contains(c)) return true;
        }
        // All same char, or simple ascending/descending run.
        boolean same = true;
        for (int i = 1; i < low.length(); i++) {
            if (low.charAt(i) != low.charAt(0)) same = false;
        }
        if (same && low.length() > 1) return true;
        String runs = "0123456789abcdefghijklmnopqrstuvwxyz";
        if (low.length() >= 6 && (runs.contains(low)
                || new StringBuilder(runs).reverse().toString()
                        .contains(low))) {
            return true;
        }
        return false;
    }

    /** 0=很弱 1=弱 2=中等 3=强 4=很强 */
    static int strengthScore(String s) {
        if (s == null || s.length() == 0) return 0;
        int score = 0;
        if (s.length() >= 8) score++;
        if (s.length() >= 12) score++;
        boolean lower = false, upper = false, digit = false, other = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') lower = true;
            else if (c >= 'A' && c <= 'Z') upper = true;
            else if (c >= '0' && c <= '9') digit = true;
            else other = true;
        }
        int classes = (lower ? 1 : 0) + (upper ? 1 : 0)
                + (digit ? 1 : 0) + (other ? 1 : 0);
        if (classes >= 2) score++;
        if (classes >= 3) score++;
        if (isCommonPattern(s)) score = Math.min(score, 1);
        if (s.length() < 8) score = Math.min(score, 1);
        return Math.min(4, score);
    }

    static String strengthLabel(int score) {
        switch (score) {
            case 0: return "很弱";
            case 1: return "弱";
            case 2: return "中等";
            case 3: return "强";
            default: return "很强";
        }
    }

    /** One-tap random family code: 12 chars, unambiguous alphabet. */
    static String generateFamilyCode() {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
        byte[] rnd = Crypto.randomBytes(12);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i == 4 || i == 8) sb.append('-');
            sb.append(alphabet.charAt(
                    (rnd[i] & 0xff) % alphabet.length()));
        }
        return sb.toString();
    }

    /**
     * Three locally generated strong-password options (v2.5.1
     * 推荐强密码）, SecureRandom only, never leaves the device
     * except inside the encrypted password-reset push:
     *  [0] 16-char mixed (lower/upper/digit/symbol)
     *  [1] passphrase: pronounceable syllable groups + digits,
     *      separated by '-', easy to type on a tablet
     *  [2] 12-char mixed
     * Ambiguous glyphs (0/O, 1/l/I) are excluded for typing.
     */
    static String[] generateStrongPasswords() {
        java.security.SecureRandom rnd = new java.security.SecureRandom();
        return new String[]{
                mixedPassword(rnd, 16),
                passphrasePassword(rnd),
                mixedPassword(rnd, 12)};
    }

    private static String mixedPassword(java.security.SecureRandom rnd,
                                        int len) {
        String[] classes = {
                "abcdefghjkmnpqrstuvwxyz",
                "ABCDEFGHJKMNPQRSTUVWXYZ",
                "23456789",
                "!@#$%*-_=+?"};
        StringBuilder all = new StringBuilder();
        for (String c : classes) all.append(c);
        char[] out = new char[len];
        int i = 0;
        // Guarantee every class appears (twice for the 16-char one).
        int guaranteed = len >= 16 ? 2 : 1;
        for (int g = 0; g < guaranteed; g++) {
            for (String c : classes) {
                out[i++] = c.charAt(rnd.nextInt(c.length()));
            }
        }
        while (i < len) {
            out[i++] = all.charAt(rnd.nextInt(all.length()));
        }
        for (int j = len - 1; j > 0; j--) { // Fisher-Yates
            int k = rnd.nextInt(j + 1);
            char t = out[j]; out[j] = out[k]; out[k] = t;
        }
        return new String(out);
    }

    private static String passphrasePassword(
            java.security.SecureRandom rnd) {
        String consonants = "bdfgkmnprstvz";
        String vowels = "aeiu";
        StringBuilder sb = new StringBuilder();
        // 4 groups x 2 syllables (70 options each) + 2 digits:
        // ~55 bits, all lowercase/digits/'-' for easy tablet typing.
        for (int g = 0; g < 4; g++) {
            if (g > 0) sb.append('-');
            for (int syl = 0; syl < 2; syl++) {
                sb.append(consonants.charAt(
                        rnd.nextInt(consonants.length())));
                sb.append(vowels.charAt(rnd.nextInt(vowels.length())));
            }
        }
        sb.append('-');
        sb.append(2 + rnd.nextInt(8));
        sb.append(2 + rnd.nextInt(8));
        return sb.toString();
    }

    /** Stored strength of the current password (-1 = unknown, set
     *  before v2.5; flagged in 安全自检， never locks the user out). */
    static int passwordStrength(Context ctx) {
        return prefs(ctx).getInt("pw_strength", -1);
    }

    static int familyCodeStrength(Context ctx) {
        String fc = familyCode(ctx);
        if (fc.length() == 0) return -1;
        return strengthScore(fc);
    }

    // ----- security stats: rejected / decrypt-failed (v2.5) -----
    // Timestamps of rejected inbound messages (decrypt failure,
    // replay, expired, future-dated, malformed), pruned to 24h.
    // Burst detection + 安全自检 read from here.

    static void recordRejected(Context ctx) {
        long now = System.currentTimeMillis();
        java.util.List<Long> list = rejectedTimestamps(ctx);
        list.add(now);
        StringBuilder sb = new StringBuilder();
        for (Long t : list) {
            if (now - t > 24L * 3600 * 1000) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(t);
        }
        prefs(ctx).edit()
                .putString("rejected_ts", sb.toString())
                .putInt("rejected_total",
                        prefs(ctx).getInt("rejected_total", 0) + 1)
                .putLong("rejected_last_at", now)
                .apply();
    }

    static java.util.List<Long> rejectedTimestamps(Context ctx) {
        java.util.List<Long> out = new ArrayList<Long>();
        String raw = prefs(ctx).getString("rejected_ts", "");
        if (raw.length() == 0) return out;
        for (String part : raw.split(",")) {
            try { out.add(Long.parseLong(part)); }
            catch (Exception ignored) {}
        }
        return out;
    }

    static int rejectedCountSince(Context ctx, long windowMs) {
        long cutoff = System.currentTimeMillis() - windowMs;
        int n = 0;
        for (Long t : rejectedTimestamps(ctx)) {
            if (t >= cutoff) n++;
        }
        return n;
    }

    static int rejectedTotal(Context ctx) {
        return prefs(ctx).getInt("rejected_total", 0);
    }

    static long rejectedLastAt(Context ctx) {
        return prefs(ctx).getLong("rejected_last_at", 0);
    }

    // ----- persisted anti-replay nonce cache (v2.5) -----
    // mid -> first-seen ts, pruned to 10 minutes / 500 entries, so a
    // captured command replayed after process death is still caught.

    static boolean markNonceIfNew(Context ctx, String mid) {
        if (mid == null || mid.length() == 0) return true;
        long now = System.currentTimeMillis();
        org.json.JSONObject cache;
        try {
            cache = new org.json.JSONObject(
                    prefs(ctx).getString("nonce_cache", "{}"));
        } catch (Exception e) {
            cache = new org.json.JSONObject();
        }
        if (cache.has(mid)) return false;
        try {
            cache.put(mid, now);
            // Prune old / excess entries.
            java.util.List<String> keys = new ArrayList<String>();
            java.util.Iterator<String> it = cache.keys();
            while (it.hasNext()) keys.add(it.next());
            for (String k : keys) {
                if (now - cache.optLong(k, 0) > 10 * 60 * 1000L) {
                    cache.remove(k);
                }
            }
            while (cache.length() > 500) {
                String oldest = null;
                long oldestTs = Long.MAX_VALUE;
                java.util.Iterator<String> it2 = cache.keys();
                while (it2.hasNext()) {
                    String k = it2.next();
                    if (k.equals(mid)) continue;
                    long ts = cache.optLong(k, 0);
                    if (ts < oldestTs) {
                        oldestTs = ts;
                        oldest = k;
                    }
                }
                if (oldest == null) break;
                cache.remove(oldest);
            }
        } catch (Exception ignored) {}
        prefs(ctx).edit().putString("nonce_cache", cache.toString())
                .apply();
        return true;
    }

    static boolean serviceEnabled(Context ctx) {
        return prefs(ctx).getBoolean("service_enabled", true);
    }

    static void setServiceEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean("service_enabled", enabled).apply();
    }

    static void save(Context ctx, String role, String deviceName, String familyCode, String password) {
        byte[] pwSalt = Crypto.randomBytes(16);
        byte[] pwHash = Crypto.pbkdf2(password.toCharArray(), pwSalt, 60000, 256);
        byte[] commKey = Crypto.deriveCommKey(password, familyCode);
        String topicBase = "fg1/" + Crypto.sha256Hex("familyguard-topic:" + familyCode).substring(0, 32);
        prefs(ctx).edit()
                .putBoolean("configured", true)
                .putBoolean("service_enabled", true)
                .putString("role", role)
                .putString("device_id", deviceId(ctx))
                .putString("device_name", deviceName)
                .putString("pw_salt", Crypto.b64(pwSalt))
                .putString("pw_hash", Crypto.b64(pwHash))
                .putString("comm_key", Crypto.b64(commKey))
                .putString("topic_base", topicBase)
                // Stored from v2.4 so password reset can re-derive the
                // comm key; older installs are asked once and verified
                // against topic_base before anything changes.
                .putString("family_code", familyCode)
                .putInt("pw_strength", strengthScore(password))
                .apply();
    }

    static String familyCode(Context ctx) {
        return prefs(ctx).getString("family_code", "");
    }

    /** Does this family code match the one this device paired with? */
    static boolean familyCodeMatches(Context ctx, String familyCode) {
        if (familyCode == null || familyCode.length() == 0) return false;
        String expected = "fg1/" + Crypto.sha256Hex(
                "familyguard-topic:" + familyCode).substring(0, 32);
        return expected.equals(prefs(ctx).getString("topic_base", ""));
    }

    // ----- password epoch + comm-key rotation (v2.4 忘记密码重置） -----
    // Changing the family password rotates the comm key (derived from
    // password+family code). During rotation both sides keep the other
    // key as a time-boxed fallback candidate for decrypting/beacon
    // auth, so acks in either key and lagging offline tablets still
    // get through; publishing always uses the current key.

    static int pwEpoch(Context ctx) {
        return prefs(ctx).getInt("pw_epoch", 0);
    }

    static byte[] prevCommKey(Context ctx) {
        long until = prefs(ctx).getLong("prev_key_until", 0);
        if (System.currentTimeMillis() > until) return null;
        String k = prefs(ctx).getString("prev_comm_key", null);
        return k == null ? null : Crypto.unb64(k);
    }

    static void setPrevCommKey(Context ctx, byte[] key, long windowMs) {
        if (key == null) return;
        prefs(ctx).edit()
                .putString("prev_comm_key", Crypto.b64(key))
                .putLong("prev_key_until",
                        System.currentTimeMillis() + windowMs)
                .apply();
    }

    static void clearPrevCommKey(Context ctx) {
        prefs(ctx).edit().remove("prev_comm_key")
                .remove("prev_key_until").apply();
    }

    /** Current key first, then the rotation fallback if still valid. */
    static List<byte[]> commKeyCandidates(Context ctx) {
        List<byte[]> out = new ArrayList<byte[]>();
        byte[] cur = commKey(ctx);
        if (cur != null) out.add(cur);
        byte[] prev = prevCommKey(ctx);
        if (prev != null) out.add(prev);
        return out;
    }

    /**
     * Apply a new family password on this device: fresh password hash,
     * comm key re-derived from new password + family code, old key kept
     * as decrypt fallback for 24h (lagging devices / in-flight acks).
     */
    static void applyPassword(Context ctx, String newPassword,
                              String familyCode, int epoch) {
        byte[] oldKey = commKey(ctx);
        byte[] pwSalt = Crypto.randomBytes(16);
        byte[] pwHash = Crypto.pbkdf2(newPassword.toCharArray(),
                pwSalt, 60000, 256);
        byte[] newKey = Crypto.deriveCommKey(newPassword, familyCode);
        SharedPreferences.Editor e = prefs(ctx).edit()
                .putString("pw_salt", Crypto.b64(pwSalt))
                .putString("pw_hash", Crypto.b64(pwHash))
                .putString("comm_key", Crypto.b64(newKey))
                .putString("family_code", familyCode)
                .putInt("pw_strength", strengthScore(newPassword))
                .putInt("pw_epoch", epoch);
        if (oldKey != null) {
            e.putString("prev_comm_key", Crypto.b64(oldKey))
                    .putLong("prev_key_until", System.currentTimeMillis()
                            + 24L * 3600 * 1000);
        }
        e.apply();
    }

    // ----- pending family password reset (control end) -----
    // JSON: {requestId, epoch, newPassword, familyCode, targets:[ids],
    // done:[ids], switchedOwn:bool, ts}. Persisted so a reset survives
    // process death and lagging tablets get re-pushed when they report.

    static String pendingPwReset(Context ctx) {
        return prefs(ctx).getString("pending_pw_reset", null);
    }

    static void setPendingPwReset(Context ctx, String json) {
        if (json == null) {
            prefs(ctx).edit().remove("pending_pw_reset").apply();
        } else {
            prefs(ctx).edit().putString("pending_pw_reset", json).apply();
        }
    }

    // ----- app icon cache (control end, v2.4) -----
    // pkg -> base64 PNG (96px) + its hash, so state heartbeats only
    // carry hashes and icons travel once per package change.

    static String cachedIcon(Context ctx, String pkg) {
        if (pkg == null || pkg.length() == 0) return null;
        return prefs(ctx).getString("icon_" + pkg, null);
    }

    static String cachedIconHash(Context ctx, String pkg) {
        if (pkg == null || pkg.length() == 0) return "";
        return prefs(ctx).getString("iconhash_" + pkg, "");
    }

    static void cacheIcon(Context ctx, String pkg, String b64) {
        if (pkg == null || pkg.length() == 0 || b64 == null
                || b64.length() == 0 || b64.length() > 60000) return;
        prefs(ctx).edit()
                .putString("icon_" + pkg, b64)
                .putString("iconhash_" + pkg,
                        Crypto.sha256Hex(b64).substring(0, 16))
                .apply();
    }

    // ----- 操作密码 secondary PIN (v2.4; family-wide sync v2.5.1) -----
    // Optional PIN gating sensitive actions on control devices
    // (blacklist entry/changes, role switch, delete device, remote
    // close/blacklist, screenshot, message, comm-mode change).
    // Default off; set/change/disable requires the main password.
    // Unlock session lasts 5 minutes (enforced in MainActivity) and
    // is cleared on leaving 黑名单 / going to background.
    //
    // Sync: the PIN record {enabled, salt, PBKDF2 hash, version,
    // updatedAt, originDeviceId} is broadcast encrypted on the sync
    // topic (LAN + MQTT) whenever it changes on any device; every
    // family device stores it (controlled tablets too, so switching
    // a tablet to 监控端 keeps the same 操作密码）. Only the salted
    // hash ever travels, never the plaintext PIN. Conflicts are
    // last-writer-wins by (version, originDeviceId): version is a
    // millisecond timestamp bumped past any version already seen,
    // so a change made after receiving another always wins; truly
    // simultaneous changes resolve deterministically by origin id.
    // Disabling keeps a versioned tombstone (enabled=false, no
    // salt/hash) so an older "enabled" sync cannot resurrect it.

    static boolean opPinEnabled(Context ctx) {
        return prefs(ctx).getBoolean("op_pin_enabled", false)
                && prefs(ctx).getString("op_pin_hash", null) != null;
    }

    static long opPinVersion(Context ctx) {
        return prefs(ctx).getLong("op_pin_version", 0);
    }

    static long opPinUpdatedAt(Context ctx) {
        return prefs(ctx).getLong("op_pin_updated_at", 0);
    }

    static String opPinOrigin(Context ctx) {
        return prefs(ctx).getString("op_pin_origin", "");
    }

    static String opPinSaltB64(Context ctx) {
        String v = prefs(ctx).getString("op_pin_salt", "");
        return v == null ? "" : v;
    }

    static String opPinHashB64(Context ctx) {
        String v = prefs(ctx).getString("op_pin_hash", "");
        return v == null ? "" : v;
    }

    // ----- 操作密码保护范围 (v2.5.1, configurable scope) -----
    // Which action categories require the 操作密码. Defaults:
    // blacklist / remote close / role+delete ON, screenshot /
    // message OFF (convenience patrol actions). Password reset,
    // 操作密码 change, comm-mode/broker change and security
    // one-tap fixes are ALWAYS protected (no toggle). Scope rides
    // inside the op_pin_sync record, so it syncs family-wide with
    // the same version/LWW rules; changing a toggle bumps the
    // record version and rebroadcasts (hash unchanged).
    static final String SCOPE_BLACKLIST = "blacklist";
    static final String SCOPE_REMOTE_CLOSE = "remote_close";
    static final String SCOPE_SCREENSHOT = "screenshot";
    static final String SCOPE_MESSAGE = "message";
    static final String SCOPE_ROLE_DELETE = "role_delete";
    static final String SCOPE_RULES = "rules";
    static final String SCOPE_ALWAYS = "always";

    static boolean opPinScopeDefault(String category) {
        return SCOPE_BLACKLIST.equals(category)
                || SCOPE_REMOTE_CLOSE.equals(category)
                || SCOPE_RULES.equals(category)
                || SCOPE_ROLE_DELETE.equals(category)
                || SCOPE_ALWAYS.equals(category);
    }

    static boolean opPinScope(Context ctx, String category) {
        if (SCOPE_ALWAYS.equals(category)) return true;
        return prefs(ctx).getBoolean("op_scope_" + category,
                opPinScopeDefault(category));
    }

    /**
     * Local scope change: store + bump sync version. Returns true
     * when the caller should broadcast. If this device has never
     * seen an 操作密码 record (version 0), do NOT bump/broadcast:
     * the record would look like a fresh "disabled" tombstone and
     * could switch off a PIN another device set meanwhile. The
     * scope then syncs with the next real PIN record instead.
     */
    static boolean setOpPinScope(Context ctx, String category,
                                 boolean on) {
        if (SCOPE_ALWAYS.equals(category)) return false;
        ensureOpPinVersion(ctx);
        if (opPinVersion(ctx) == 0) {
            prefs(ctx).edit()
                    .putBoolean("op_scope_" + category, on)
                    .apply();
            return false;
        }
        long version = nextOpPinVersion(ctx);
        prefs(ctx).edit()
                .putBoolean("op_scope_" + category, on)
                .putLong("op_pin_version", version)
                .putLong("op_pin_updated_at", version)
                .putString("op_pin_origin", deviceId(ctx))
                .apply();
        return true;
    }

    /** Next local version: now, but always past anything seen. */
    private static long nextOpPinVersion(Context ctx) {
        return Math.max(System.currentTimeMillis(),
                opPinVersion(ctx) + 1);
    }

    /**
     * Pre-v2.5.1 installs may hold an enabled PIN with no version.
     * Stamp it version 1 (origin = this device) so it can sync to
     * family devices that have none; any real v2.5.1 change carries
     * a millisecond version and wins over it.
     */
    static void ensureOpPinVersion(Context ctx) {
        if (opPinVersion(ctx) == 0 && opPinEnabled(ctx)) {
            prefs(ctx).edit()
                    .putLong("op_pin_version", 1)
                    .putLong("op_pin_updated_at", 1)
                    .putString("op_pin_origin", deviceId(ctx))
                    .apply();
        }
    }

    static void setOpPin(Context ctx, String pin) {
        byte[] salt = Crypto.randomBytes(16);
        byte[] hash = Crypto.pbkdf2(pin.toCharArray(), salt, 60000, 256);
        long version = nextOpPinVersion(ctx);
        prefs(ctx).edit()
                .putBoolean("op_pin_enabled", true)
                .putString("op_pin_salt", Crypto.b64(salt))
                .putString("op_pin_hash", Crypto.b64(hash))
                .putLong("op_pin_version", version)
                .putLong("op_pin_updated_at", version)
                .putString("op_pin_origin", deviceId(ctx))
                .apply();
    }

    static void clearOpPin(Context ctx) {
        long version = nextOpPinVersion(ctx);
        prefs(ctx).edit()
                .putBoolean("op_pin_enabled", false)
                .remove("op_pin_salt").remove("op_pin_hash")
                .putLong("op_pin_version", version)
                .putLong("op_pin_updated_at", version)
                .putString("op_pin_origin", deviceId(ctx))
                .apply();
    }

    /**
     * Apply a synced PIN record if it is newer than ours
     * (last-writer-wins by version, origin id breaks ties).
     * Returns true when local state changed.
     */
    static boolean applyOpPinSync(Context ctx, boolean enabled,
                                  String saltB64, String hashB64,
                                  long version, long updatedAt,
                                  String origin,
                                  java.util.Map<String, Boolean> scope) {
        if (version <= 0) return false;
        if (origin == null) origin = "";
        long curVersion = opPinVersion(ctx);
        String curOrigin = opPinOrigin(ctx);
        boolean newer = version > curVersion
                || (version == curVersion
                    && origin.compareTo(curOrigin) > 0);
        if (!newer) return false;
        if (enabled && (saltB64 == null || saltB64.length() == 0
                || hashB64 == null || hashB64.length() == 0)) {
            return false; // enabled record must carry salt+hash
        }
        SharedPreferences.Editor e = prefs(ctx).edit()
                .putBoolean("op_pin_enabled", enabled)
                .putLong("op_pin_version", version)
                .putLong("op_pin_updated_at",
                        updatedAt > 0 ? updatedAt : version)
                .putString("op_pin_origin", origin);
        if (enabled) {
            e.putString("op_pin_salt", saltB64)
             .putString("op_pin_hash", hashB64);
        } else {
            e.remove("op_pin_salt").remove("op_pin_hash");
        }
        if (scope != null) {
            for (java.util.Map.Entry<String, Boolean> en
                    : scope.entrySet()) {
                if (!SCOPE_ALWAYS.equals(en.getKey())) {
                    e.putBoolean("op_scope_" + en.getKey(),
                            en.getValue());
                }
            }
        }
        e.apply();
        return true;
    }

    static boolean checkOpPin(Context ctx, String pin) {
        if (pin == null || !opPinEnabled(ctx)) return false;
        String saltB64 = prefs(ctx).getString("op_pin_salt", null);
        String hashB64 = prefs(ctx).getString("op_pin_hash", null);
        if (saltB64 == null || hashB64 == null) return false;
        byte[] calc = Crypto.pbkdf2(pin.toCharArray(),
                Crypto.unb64(saltB64), 60000, 256);
        byte[] expected = Crypto.unb64(hashB64);
        if (calc.length != expected.length) return false;
        int diff = 0;
        for (int i = 0; i < calc.length; i++) diff |= calc[i] ^ expected[i];
        return diff == 0;
    }

    static boolean checkPassword(Context ctx, String password) {
        if (password == null) return false;
        String saltB64 = prefs(ctx).getString("pw_salt", null);
        String hashB64 = prefs(ctx).getString("pw_hash", null);
        if (saltB64 == null || hashB64 == null) return false;
        byte[] calc = Crypto.pbkdf2(password.toCharArray(), Crypto.unb64(saltB64), 60000, 256);
        byte[] expected = Crypto.unb64(hashB64);
        if (calc.length != expected.length) return false;
        int diff = 0;
        for (int i = 0; i < calc.length; i++) diff |= calc[i] ^ expected[i];
        return diff == 0;
    }

    static byte[] commKey(Context ctx) {
        String k = prefs(ctx).getString("comm_key", null);
        return k == null ? null : Crypto.unb64(k);
    }

    static String stateTopic(Context ctx) {
        return prefs(ctx).getString("topic_base", "fg1/none") + "/state";
    }

    static String cmdTopic(Context ctx) {
        return prefs(ctx).getString("topic_base", "fg1/none") + "/cmd";
    }

    /**
     * Family-wide sync topic (v2.5.1 操作密码同步）: every device,
     * control or controlled, subscribes and publishes here, unlike
     * state (controlled -> control) and cmd (control -> controlled).
     */
    static String syncTopic(Context ctx) {
        return prefs(ctx).getString("topic_base", "fg1/none") + "/sync";
    }

    /**
     * 小终端 topic (v1.4.0): the monitoring device publishes an
     * encrypted status summary here (retained on the relay, plus a
     * LAN UDP broadcast copy); the ESP32 terminal subscribes and
     * decrypts with the domain-separated terminal key (Kterm).
     * Summary only — screenshots/live frames never go to the terminal.
     * v1.4.2: terminalTopic+"/cmd" is the reverse channel — the
     * terminal publishes remind/close commands there (plus a LAN
     * UDP copy), the monitoring device subscribes and executes.
     */
    static String terminalTopic(Context ctx) {
        return prefs(ctx).getString("topic_base", "fg1/none") + "/terminal";
    }

    static Set<String> blacklist(Context ctx) {
        Set<String> s = prefs(ctx).getStringSet("blacklist", null);
        return s == null ? new HashSet<String>() : new HashSet<String>(s);
    }

    static void setBlacklist(Context ctx, Set<String> set) {
        prefs(ctx).edit().putStringSet("blacklist", new HashSet<String>(set)).apply();
    }

    /**
     * Blacklist master switch (v2.4 黑名单管理）: on = listed apps are
     * auto-closed + alerted; off = list is kept but not enforced, so a
     * parent can temporarily lift it without losing the selection.
     * Default true, so pre-v2.4 installs keep enforcing their list.
     */
    static boolean blacklistEnabled(Context ctx) {
        return prefs(ctx).getBoolean("blacklist_enabled", true);
    }

    static void setBlacklistEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean("blacklist_enabled", enabled).apply();
    }

    // ----- control end: per-device app-list cache (v2.4) -----
    // JSON per device: {ts, apps:[{l,p,s,x}], blacklist:[pkg...],
    // enabled:bool, pending:bool}. Lets the 黑名单 page render instantly
    // and keep showing the last known list while the tablet is offline.

    static String appListCache(Context ctx, String deviceId) {
        if (deviceId == null || deviceId.length() == 0) return null;
        return prefs(ctx).getString("applist_" + deviceId, null);
    }

    static void setAppListCache(Context ctx, String deviceId, String json) {
        if (deviceId == null || deviceId.length() == 0) return;
        prefs(ctx).edit().putString("applist_" + deviceId, json).apply();
    }

    static void clearAppListCache(Context ctx, String deviceId) {
        if (deviceId == null || deviceId.length() == 0) return;
        prefs(ctx).edit().remove("applist_" + deviceId).apply();
    }

    // ----- control end: blacklist edits waiting for the tablet -----
    // JSON map: {deviceId: {enabled, packages:[...], ts}}. Persisted so
    // edits made while the tablet/phone is offline are pushed on the
    // next connection instead of being lost with the writer queue.

    static String pendingBlacklistSyncs(Context ctx) {
        return prefs(ctx).getString("pending_blacklist_syncs", "{}");
    }

    static void setPendingBlacklistSyncs(Context ctx, String json) {
        prefs(ctx).edit().putString("pending_blacklist_syncs", json).apply();
    }

    // ----- maintenance mode (password-unlocked timed window) -----

    static void startMaintenance(Context ctx, int minutes) {
        prefs(ctx).edit()
                .putLong("maintenance_until", System.currentTimeMillis() + minutes * 60000L)
                .apply();
    }

    static void endMaintenance(Context ctx) {
        prefs(ctx).edit().putLong("maintenance_until", 0).apply();
    }

    static long maintenanceRemainingMs(Context ctx) {
        return prefs(ctx).getLong("maintenance_until", 0) - System.currentTimeMillis();
    }

    static boolean maintenanceActive(Context ctx) {
        return maintenanceRemainingMs(ctx) > 0;
    }
}
