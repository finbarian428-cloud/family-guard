package com.familyguard.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * v3.0 配置备份：export/import the whole family configuration as one
 * main-password-encrypted blob (file / share / QR). Contains family
 * code, blacklist, per-tablet rules （白名单模式/限时/时段/关注名单）,
 * 操作密码 salt+hash+保护范围， comm mode + custom relay, briefing
 * prefs. Never contains screenshots or plaintext passwords.
 * Format: FGBAK1.<b64 salt>.<b64 iv+ciphertext(gzip(json))>
 *
 * v3.2.0 扫码配对：same payload + pairing flag / pairingId /
 * expiresAt, but a distinct FGPAIR1 prefix so backup import (and
 * old versions) reject it and the 10-minute expiry cannot be
 * bypassed by importing a pairing QR as a plain backup.
 */
final class Backup {
    private Backup() {}

    static JSONObject exportJson(Context ctx) throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", "familyguard");
        root.put("backupVersion", 1);
        root.put("exportedAt", System.currentTimeMillis());
        root.put("fromDevice", Config.deviceName(ctx));
        root.put("familyCode", Config.familyCode(ctx));
        JSONObject bl = new JSONObject();
        bl.put("enabled", Config.blacklistEnabled(ctx));
        bl.put("list", Rules.toArray(Config.blacklist(ctx)));
        root.put("blacklist", bl);
        root.put("rulesMap", new JSONObject(Config.prefs(ctx)
                .getString("rules_map", "{}")));
        JSONObject pin = new JSONObject();
        pin.put("enabled", Config.opPinEnabled(ctx));
        pin.put("salt", Config.opPinSaltB64(ctx));
        pin.put("hash", Config.opPinHashB64(ctx));
        JSONObject scopes = new JSONObject();
        String[] cats = {Config.SCOPE_BLACKLIST, Config.SCOPE_REMOTE_CLOSE,
                Config.SCOPE_SCREENSHOT, Config.SCOPE_MESSAGE,
                Config.SCOPE_ROLE_DELETE, Config.SCOPE_RULES};
        for (String c : cats) scopes.put(c, Config.opPinScope(ctx, c));
        pin.put("scopes", scopes);
        root.put("opPin", pin);
        JSONObject comm = new JSONObject();
        comm.put("mode", Config.transportMode(ctx));
        comm.put("host", Config.customMqttHost(ctx));
        comm.put("port", Config.customMqttPort(ctx));
        root.put("comm", comm);
        root.put("messagePresets", new JSONArray(
                Config.messagePresets(ctx)));
        root.put("briefingOn", Config.prefs(ctx)
                .getBoolean("briefing_on", true));
        root.put("briefingTime", Config.prefs(ctx)
                .getString("briefing_time", "21:00"));
        return root;
    }

    static final String PREFIX_BACKUP = "FGBAK1";
    static final String PREFIX_PAIRING = "FGPAIR1";

    /** Pairing payload: full backup config + one-time id + expiry. */
    static JSONObject exportPairingJson(Context ctx, String pairingId,
                                        long expiresAt) throws Exception {
        JSONObject root = exportJson(ctx);
        root.put("pairing", true);
        root.put("pairingId", pairingId);
        root.put("expiresAt", expiresAt);
        return root;
    }

    static String encrypt(String password, JSONObject json) throws Exception {
        return encryptAs(PREFIX_BACKUP, password, json);
    }

    static String encryptPairing(String password, JSONObject json)
            throws Exception {
        return encryptAs(PREFIX_PAIRING, password, json);
    }

    private static String encryptAs(String prefix, String password,
                                    JSONObject json) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(bos);
        gz.write(json.toString().getBytes(StandardCharsets.UTF_8));
        gz.close();
        byte[] salt = Crypto.randomBytes(16);
        byte[] key = Crypto.pbkdf2(password.toCharArray(), salt, 120000, 256);
        String ct = Crypto.encryptToBase64(key,
                Crypto.b64(bos.toByteArray()));
        return prefix + "." + Crypto.b64(salt) + "." + ct;
    }

    static JSONObject decrypt(String password, String blob) throws Exception {
        String[] parts = blob.trim().split("\\.");
        if (parts.length != 3 || (!PREFIX_BACKUP.equals(parts[0])
                && !PREFIX_PAIRING.equals(parts[0]))) {
            throw new IllegalArgumentException("不是学伴守护备份");
        }
        byte[] key = Crypto.pbkdf2(password.toCharArray(),
                Crypto.unb64(parts[1]), 120000, 256);
        String gzB64 = Crypto.decryptFromBase64(key, parts[2]);
        byte[] gz = Crypto.unb64(gzB64);
        GZIPInputStream in = new GZIPInputStream(
                new ByteArrayInputStream(gz));
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        JSONObject root = new JSONObject(
                new String(bos.toByteArray(), StandardCharsets.UTF_8));
        if (!"familyguard".equals(root.optString("app", ""))) {
            throw new IllegalArgumentException("不是学伴守护备份");
        }
        return root;
    }

    static String previewText(JSONObject root) {
        long at = root.optLong("exportedAt", 0);
        String when = at > 0 ? new java.text.SimpleDateFormat(
                "yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new java.util.Date(at)) : "未知时间";
        JSONObject bl = root.optJSONObject("blacklist");
        int blCount = bl == null ? 0
                : (bl.optJSONArray("list") == null ? 0
                        : bl.optJSONArray("list").length());
        JSONObject rules = root.optJSONObject("rulesMap");
        int ruleDevices = rules == null ? 0 : rules.length();
        JSONObject pin = root.optJSONObject("opPin");
        return "来自「" + root.optString("fromDevice", "未知设备") + "」· "
                + when + "\n家庭码：" + (root.optString("familyCode", "")
                        .length() > 0
                        ? root.optString("familyCode", "")
                        : "（旧备份未包含，恢复时手动补填）")
                + "\n黑名单 " + blCount + " 个应用 · "
                + ruleDevices + " 台设备的管控规则 · 操作密码"
                + (pin != null && pin.optBoolean("enabled", false)
                        ? "已开启" : "未开启");
    }

    /**
     * Apply an imported backup. Family code mismatch is reported by
     * caller before this (preview shows it). Rules are merged with a
     * version bump so they win sync and propagate to tablets.
     */
    static void applyImport(Context ctx, JSONObject root) throws Exception {
        JSONObject bl = root.optJSONObject("blacklist");
        if (bl != null) {
            Config.setBlacklist(ctx,
                    Rules.stringSet(bl.optJSONArray("list")));
            Config.setBlacklistEnabled(ctx,
                    bl.optBoolean("enabled", true));
        }
        JSONObject rules = root.optJSONObject("rulesMap");
        if (rules != null) {
            Iterator<String> it = rules.keys();
            while (it.hasNext()) {
                String deviceId = it.next();
                JSONObject r = rules.optJSONObject(deviceId);
                if (r == null) continue;
                Rules.saveEdited(ctx, deviceId, r);
                GuardService.syncRules(ctx, deviceId);
            }
        }
        JSONObject pin = root.optJSONObject("opPin");
        if (pin != null) {
            Map<String, Boolean> scopes = new HashMap<String, Boolean>();
            JSONObject sc = pin.optJSONObject("scopes");
            if (sc != null) {
                Iterator<String> it = sc.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    scopes.put(k, sc.optBoolean(k, false));
                }
            }
            long version = Math.max(System.currentTimeMillis(),
                    Config.opPinVersion(ctx) + 1);
            boolean applied = Config.applyOpPinSync(ctx,
                    pin.optBoolean("enabled", false),
                    pin.optString("salt", ""), pin.optString("hash", ""),
                    version, version, Config.deviceId(ctx), scopes);
            if (applied) GuardService.broadcastOpPinSync(ctx);
        }
        JSONObject comm = root.optJSONObject("comm");
        if (comm != null) {
            Config.setTransportMode(ctx, comm.optString("mode",
                    Config.transportMode(ctx)));
            Config.setCustomMqtt(ctx, comm.optString("host", ""),
                    comm.optInt("port", 1883));
            GuardService.applyCommModeChange(ctx);
        }
        JSONArray presets = root.optJSONArray("messagePresets");
        if (presets != null && presets.length() > 0) {
            java.util.List<String> list =
                    new java.util.ArrayList<String>();
            for (int i = 0; i < presets.length(); i++) {
                String t = presets.optString(i, "").trim();
                if (t.length() > 0) list.add(t);
            }
            if (!list.isEmpty()) {
                Config.setMessagePresets(ctx, list);
                GuardService.broadcastPresetsSync(ctx);
            }
        }
        Config.prefs(ctx).edit()
                .putBoolean("briefing_on",
                        root.optBoolean("briefingOn", true))
                .putString("briefing_time",
                        root.optString("briefingTime", "21:00"))
                .apply();
        GuardService.audit(ctx, "导入配置备份（来自"
                + root.optString("fromDevice", "未知设备") + "）");
    }
}
