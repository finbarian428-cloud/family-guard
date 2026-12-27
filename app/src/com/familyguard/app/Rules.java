package com.familyguard.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * v3.0 管控规则 + 用量统计 + 操作日志 (local storage layer).
 *
 * Rules are per controlled tablet:
 *   {studyOn, whitelist[], limits{pkg:{dailyMin,sessionMin,label}},
 *    watch[], windowOn, windowStart, windowEnd,
 *    version, updatedAt, origin}
 * Stored as one JSON map deviceId -> rules in prefs "rules_map".
 * Control ends keep every tablet's rules; a tablet keeps its own
 * (under its deviceId) and enforces them locally, so enforcement
 * works even while offline. Sync rides the encrypted sync topic
 * (GuardService rules_sync), last-writer-wins by version.
 *
 * Usage is tracked on the tablet itself (visible seconds per app
 * per day, 8 days kept) and reported in state messages; the
 * control end renders 今日用量 / 每日简报 / 周趋势 from that.
 */
final class Rules {
    private Rules() {}

    // ---------- rules storage ----------

    static JSONObject emptyRules() {
        JSONObject r = new JSONObject();
        try {
            r.put("studyOn", false);
            r.put("whitelist", new JSONArray());
            r.put("limits", new JSONObject());
            r.put("watch", new JSONArray());
            r.put("windowOn", false);
            r.put("windowStart", "07:00");
            r.put("windowEnd", "21:30");
            r.put("version", 0);
            r.put("updatedAt", 0);
            r.put("origin", "");
        } catch (Exception ignored) {}
        return r;
    }

    private static JSONObject rulesMap(Context ctx) {
        try {
            return new JSONObject(Config.prefs(ctx)
                    .getString("rules_map", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static JSONObject get(Context ctx, String deviceId) {
        JSONObject r = rulesMap(ctx).optJSONObject(deviceId);
        return r == null ? emptyRules() : r;
    }

    static long version(Context ctx, String deviceId) {
        return get(ctx, deviceId).optLong("version", 0);
    }

    /** Save locally (no version bump). */
    static void put(Context ctx, String deviceId, JSONObject rules) {
        try {
            JSONObject map = rulesMap(ctx);
            map.put(deviceId, rules);
            Config.prefs(ctx).edit()
                    .putString("rules_map", map.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Local edit: bump version, stamp origin, save. Returns rules. */
    static JSONObject saveEdited(Context ctx, String deviceId,
                                 JSONObject rules) {
        try {
            long v = Math.max(rules.optLong("version", 0),
                    version(ctx, deviceId)) + 1;
            rules.put("version", v);
            rules.put("updatedAt", System.currentTimeMillis());
            rules.put("origin", Config.deviceId(ctx));
        } catch (Exception ignored) {}
        put(ctx, deviceId, rules);
        return rules;
    }

    /** Apply a synced rules object if newer. True if applied. */
    static boolean applySync(Context ctx, String deviceId,
                             JSONObject incoming) {
        if (incoming == null) return false;
        JSONObject cur = get(ctx, deviceId);
        long inV = incoming.optLong("version", 0);
        long curV = cur.optLong("version", 0);
        if (inV < curV) return false;
        if (inV == curV) {
            // Tie-break by origin id so all devices converge.
            String inO = incoming.optString("origin", "");
            String curO = cur.optString("origin", "");
            if (inO.compareTo(curO) <= 0) return false;
        }
        put(ctx, deviceId, incoming);
        return true;
    }

    static Set<String> stringSet(JSONArray arr) {
        Set<String> out = new HashSet<String>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "");
                if (s.length() > 0) out.add(s);
            }
        }
        return out;
    }

    static JSONArray toArray(Set<String> set) {
        JSONArray arr = new JSONArray();
        List<String> list = new ArrayList<String>(set);
        java.util.Collections.sort(list);
        for (String s : list) arr.put(s);
        return arr;
    }

    // ---------- usage tracking (tablet side) ----------

    static String todayKey() {
        return dayKey(System.currentTimeMillis());
    }

    static String dayKey(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new Date(ts));
    }

    private static JSONObject usageDays(Context ctx) {
        try {
            return new JSONObject(Config.prefs(ctx)
                    .getString("usage_days", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void saveUsageDays(Context ctx, JSONObject days) {
        // Prune to the last 8 days.
        try {
            Calendar cal = Calendar.getInstance();
            cal.add(Calendar.DAY_OF_YEAR, -8);
            String cutoff = dayKey(cal.getTimeInMillis());
            Iterator<String> it = days.keys();
            List<String> drop = new ArrayList<String>();
            while (it.hasNext()) {
                String k = it.next();
                if (k.compareTo(cutoff) < 0) drop.add(k);
            }
            for (String k : drop) days.remove(k);
        } catch (Exception ignored) {}
        Config.prefs(ctx).edit()
                .putString("usage_days", days.toString()).apply();
    }

    private static JSONObject dayObj(JSONObject days, String day) {
        JSONObject d = days.optJSONObject(day);
        if (d == null) {
            d = new JSONObject();
            try { days.put(day, d); } catch (Exception ignored) {}
        }
        return d;
    }

    /** Add visible seconds for an app today. */
    static void addUsage(Context ctx, String pkg, String label, int sec) {
        JSONObject days = usageDays(ctx);
        JSONObject d = dayObj(days, todayKey());
        try {
            JSONObject apps = d.optJSONObject("apps");
            if (apps == null) { apps = new JSONObject(); d.put("apps", apps); }
            JSONObject e = apps.optJSONObject(pkg);
            if (e == null) { e = new JSONObject(); apps.put(pkg, e); }
            e.put("sec", e.optInt("sec", 0) + sec);
            if (label != null && label.length() > 0) e.put("label", label);
        } catch (Exception ignored) {}
        saveUsageDays(ctx, days);
    }

    static int usageSecToday(Context ctx, String pkg) {
        JSONObject d = usageDays(ctx).optJSONObject(todayKey());
        if (d == null) return 0;
        JSONObject apps = d.optJSONObject("apps");
        if (apps == null) return 0;
        JSONObject e = apps.optJSONObject(pkg);
        return e == null ? 0 : e.optInt("sec", 0);
    }

    /** Extension bonus seconds granted today for an app. */
    static int bonusSecToday(Context ctx, String pkg) {
        JSONObject d = usageDays(ctx).optJSONObject(todayKey());
        if (d == null) return 0;
        JSONObject b = d.optJSONObject("bonus");
        return b == null ? 0 : b.optInt(pkg, 0);
    }

    static void addBonus(Context ctx, String pkg, int sec) {
        JSONObject days = usageDays(ctx);
        JSONObject d = dayObj(days, todayKey());
        try {
            JSONObject b = d.optJSONObject("bonus");
            if (b == null) { b = new JSONObject(); d.put("bonus", b); }
            b.put(pkg, b.optInt(pkg, 0) + sec);
        } catch (Exception ignored) {}
        saveUsageDays(ctx, days);
    }

    static void bumpCounter(Context ctx, String key) {
        JSONObject days = usageDays(ctx);
        JSONObject d = dayObj(days, todayKey());
        try { d.put(key, d.optInt(key, 0) + 1); } catch (Exception ignored) {}
        saveUsageDays(ctx, days);
    }

    static int counterToday(Context ctx, String key) {
        JSONObject d = usageDays(ctx).optJSONObject(todayKey());
        return d == null ? 0 : d.optInt(key, 0);
    }

    /** [{pkg,label,sec}] for today, sorted desc. */
    static JSONArray usageTodayJson(Context ctx) {
        JSONArray out = new JSONArray();
        JSONObject d = usageDays(ctx).optJSONObject(todayKey());
        if (d == null) return out;
        JSONObject apps = d.optJSONObject("apps");
        if (apps == null) return out;
        List<JSONObject> list = new ArrayList<JSONObject>();
        Iterator<String> it = apps.keys();
        while (it.hasNext()) {
            String pkg = it.next();
            JSONObject e = apps.optJSONObject(pkg);
            if (e == null || e.optInt("sec", 0) <= 0) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("pkg", pkg);
                o.put("label", e.optString("label", pkg));
                o.put("sec", e.optInt("sec", 0));
                boolean sys = false;
                try {
                    android.content.pm.ApplicationInfo ai = ctx
                            .getPackageManager()
                            .getApplicationInfo(pkg, 0);
                    sys = (ai.flags & android.content.pm
                            .ApplicationInfo.FLAG_SYSTEM) != 0
                            && (ai.flags & android.content.pm
                            .ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)
                            == 0;
                } catch (Exception ignored) { sys = true; }
                o.put("sys", sys);
                list.add(o);
            } catch (Exception ignored) {}
        }
        java.util.Collections.sort(list,
                new java.util.Comparator<JSONObject>() {
                    @Override public int compare(JSONObject a, JSONObject b) {
                        return b.optInt("sec", 0) - a.optInt("sec", 0);
                    }
                });
        for (int i = 0; i < list.size() && i < 30; i++) out.put(list.get(i));
        return out;
    }

    /** Total visible seconds for each of the last 7 days (oldest first). */
    static JSONArray weekTotalsJson(Context ctx) {
        JSONArray out = new JSONArray();
        JSONObject days = usageDays(ctx);
        Calendar cal = Calendar.getInstance();
        for (int i = 6; i >= 0; i--) {
            Calendar c = (Calendar) cal.clone();
            c.add(Calendar.DAY_OF_YEAR, -i);
            JSONObject d = days.optJSONObject(dayKey(c.getTimeInMillis()));
            int total = 0;
            if (d != null) {
                JSONObject apps = d.optJSONObject("apps");
                if (apps != null) {
                    Iterator<String> it = apps.keys();
                    while (it.hasNext()) {
                        JSONObject e = apps.optJSONObject(it.next());
                        if (e != null) total += e.optInt("sec", 0);
                    }
                }
            }
            out.put(total);
        }
        return out;
    }

    static String fmtDuration(int sec) {
        if (sec < 60) return sec + "秒";
        int min = sec / 60;
        if (min < 60) return min + "分钟";
        return (min / 60) + "小时" + (min % 60 > 0 ? (min % 60) + "分" : "");
    }

    // ---------- audit log （操作日志） ----------

    static JSONArray auditLog(Context ctx) {
        try {
            return new JSONArray(Config.prefs(ctx)
                    .getString("audit_log", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    /** Append if id not present. Returns true if added. */
    static synchronized boolean auditAdd(Context ctx, JSONObject entry) {
        JSONArray arr = auditLog(ctx);
        String id = entry.optString("id", "");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e != null && id.length() > 0
                    && id.equals(e.optString("id", ""))) return false;
        }
        JSONArray out = new JSONArray();
        out.put(entry);
        for (int i = 0; i < arr.length() && out.length() < 200; i++) {
            out.put(arr.opt(i));
        }
        Config.prefs(ctx).edit()
                .putString("audit_log", out.toString()).apply();
        return true;
    }

    static JSONObject auditEntry(Context ctx, String action) {
        JSONObject e = new JSONObject();
        try {
            e.put("id", Config.deviceId(ctx) + ":"
                    + System.currentTimeMillis() + ":"
                    + (int) (Math.random() * 100000));
            e.put("ts", System.currentTimeMillis());
            e.put("who", Config.parentName(ctx));
            e.put("device", Config.deviceName(ctx));
            e.put("action", action);
        } catch (Exception ignored) {}
        return e;
    }

    // ---------- password failure lockout ----------

    static boolean pwLocked(Context ctx) {
        return System.currentTimeMillis()
                < Config.prefs(ctx).getLong("pw_lock_until", 0);
    }

    static long pwLockRemainMs(Context ctx) {
        return Math.max(0, Config.prefs(ctx)
                .getLong("pw_lock_until", 0) - System.currentTimeMillis());
    }

    /** Record a failure; returns count. 5 -> lock 5 minutes. */
    static int recordPwFailure(Context ctx) {
        int n = Config.prefs(ctx).getInt("pw_fail_count", 0) + 1;
        android.content.SharedPreferences.Editor ed =
                Config.prefs(ctx).edit().putInt("pw_fail_count", n);
        if (n >= 5) {
            ed.putLong("pw_lock_until",
                    System.currentTimeMillis() + 5 * 60 * 1000L);
            ed.putInt("pw_fail_count", 0);
        }
        ed.apply();
        return n;
    }

    static void clearPwFailures(Context ctx) {
        Config.prefs(ctx).edit().putInt("pw_fail_count", 0).apply();
    }

    // ---------- time window ----------

    static int parseHm(String hm, int defMin) {
        try {
            String[] p = hm.split(":");
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        } catch (Exception e) {
            return defMin;
        }
    }

    static boolean insideWindow(String start, String end) {
        Calendar cal = Calendar.getInstance();
        int now = cal.get(Calendar.HOUR_OF_DAY) * 60
                + cal.get(Calendar.MINUTE);
        int s = parseHm(start, 7 * 60);
        int e = parseHm(end, 21 * 60 + 30);
        if (s == e) return true; // equal = no restriction
        if (s < e) return now >= s && now < e;
        return now >= s || now < e; // overnight window
    }
}
