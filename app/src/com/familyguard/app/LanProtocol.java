package com.familyguard.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure-Java LAN wire protocol helpers (no Android dependencies, so the
 * frame codec / beacon auth / dedupe logic can be unit-tested on a JVM).
 *
 * Discovery beacon (UDP broadcast, plaintext but authenticated):
 *   FG1|deviceId|role|tcpPort|nameB64|tag
 *   tag = HMAC-SHA256(commKey, "FG1|deviceId|role|tcpPort|nameB64")
 * The family code and password never appear on the wire; a peer that
 * does not know the comm key cannot forge a valid beacon or hello.
 *
 * TCP frames: 4-byte big-endian length + UTF-8 payload, payload is one of
 *   hello|deviceId|role|nameB64|tag   (tag over "hello|deviceId|role")
 *   msg|msgId|ackFlag|topic|payloadB64 (payload is AES-GCM ciphertext)
 *   ack|msgId
 *   ping|ts / pong|ts
 */
final class LanProtocol {
    static final int BEACON_PORT = 39127;
    /** Fixed TCP listen port (v1.2.1): an ephemeral port changed on
     *  every LAN restart, so a peer's remembered/reverse-dial target
     *  went stale exactly when recovery needed it. Fallbacks follow. */
    static final int TCP_PORT = 39128;
    static final int[] TCP_PORT_FALLBACKS = {39128, 39129, 39130, 0};

    // ---------- LAN address candidates (v1.2.1, JVM-testable) ----------

    /** RFC1918 private IPv4 only: a reported cellular/VPN address
     *  must never overwrite a known LAN address. */
    static boolean isPrivateIpv4(String ip) {
        if (ip == null) return false;
        String[] p = ip.trim().split("\\.");
        if (p.length != 4) return false;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            try { o[i] = Integer.parseInt(p[i]); }
            catch (NumberFormatException e) { return false; }
            if (o[i] < 0 || o[i] > 255) return false;
        }
        if (o[0] == 10) return true;
        if (o[0] == 172 && o[1] >= 16 && o[1] <= 31) return true;
        return o[0] == 192 && o[1] == 168;
    }

    /** Interface names that are never the home LAN: VPN tunnels,
     *  cellular, PPP. Their addresses/broadcasts poisoned candidate
     *  lists and beacon targets when a VPN was up. */
    static boolean isLanInterfaceName(String name) {
        if (name == null || name.length() == 0) return false;
        String n = name.toLowerCase(java.util.Locale.US);
        if (n.startsWith("tun") || n.startsWith("ppp")
                || n.startsWith("rmnet") || n.startsWith("ccmni")
                || n.startsWith("pdp") || n.startsWith("dummy")) {
            return false;
        }
        return n.startsWith("wlan") || n.startsWith("eth")
                || n.startsWith("ap") || n.startsWith("swlan")
                || n.startsWith("en");
    }

    /** Rank: wlan/eth first, then other LAN-ish, -1 = reject. */
    static int interfaceRank(String name) {
        if (!isLanInterfaceName(name)) return -1;
        String n = name.toLowerCase(java.util.Locale.US);
        if (n.startsWith("wlan") || n.startsWith("eth")) return 0;
        return 1;
    }

    /** Dedupe + keep private IPv4 only, order preserved, cap 4. */
    static java.util.List<String> cleanCandidates(
            java.util.List<String> in) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (in != null) {
            for (String ip : in) {
                if (ip == null) continue;
                ip = ip.trim();
                if (isPrivateIpv4(ip) && !out.contains(ip)) out.add(ip);
                if (out.size() >= 4) break;
            }
        }
        return out;
    }

    /** Same /24 as a reference address (typical home subnet). */
    static boolean sameSubnet24(String a, String b) {
        if (!isPrivateIpv4(a) || !isPrivateIpv4(b)) return false;
        return a.substring(0, a.lastIndexOf('.'))
                .equals(b.substring(0, b.lastIndexOf('.')));
    }
    static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;

    // ---------- connection churn guards (v1.2.2, JVM-testable) ----------
    // v1.2.1 live loop: both ends force-dialled on every flap,
    // duplicate links were installed then closed by the peer, the
    // resulting EOF read as another flap, and the 5s no-ack path
    // closed a link that was still receiving data. These decisions
    // break every leg of that loop.

    /** Data received this recently = link is alive, whatever an
     *  app-level ack timeout says. */
    static final long LINK_HEALTHY_RX_MS = 10000L;

    static boolean linkHealthy(boolean connected, long lastRx,
                               long now) {
        return connected && lastRx > 0
                && now - lastRx < LINK_HEALTHY_RX_MS;
    }

    /** Keep the existing link; reject a duplicate dial instead of
     *  replacing a healthy connection (replacement EOFs read as
     *  flash-disconnects on the other end). */
    static boolean keepExistingLink(boolean connected, long lastRx,
                                    long now) {
        return linkHealthy(connected, lastRx, now);
    }

    /** Only the smaller deviceId dials. Simultaneous dialling from
     *  both ends is what created the duplicate-link churn. */
    static boolean isDesignatedInitiator(String myId, String peerId) {
        return myId != null && peerId != null
                && myId.compareTo(peerId) < 0;
    }

    /** An ack timeout may only tear the link down when no data at
     *  all arrived since the send (true half-open). If reports /
     *  pongs are still arriving, the link is fine and only the
     *  app-level ack is missing — closing it manufactures a flap. */
    static boolean shouldCloseOnAckTimeout(long lastRx, long sentAt,
                                           long now) {
        return lastRx <= sentAt
                && now - Math.max(lastRx, sentAt) > 4000L;
    }

    /** Live session survives a socket replacement: only a real
     *  data stall (nothing received for this long) ends it. */
    static final long LIVE_STALL_MS = 20000L;

    /** Symmetric duplicate resolution: BOTH ends must keep the
     *  SAME socket. The link initiated by the designated
     *  initiator (smaller deviceId) wins on both ends; keeping
     *  merely the healthy/first link is asymmetric — cross-dial
     *  ends each keep a different socket and close each other's. */
    static boolean isPreferredLink(boolean initiatedByMe,
                                   String myId, String peerId) {
        return initiatedByMe == isDesignatedInitiator(myId, peerId);
    }

    /** New link replaces existing only when new is preferred and
     *  existing is not. Same-preference duplicates keep existing. */
    static boolean shouldReplaceLink(boolean existingPreferred,
                                     boolean newPreferred) {
        return newPreferred && !existingPreferred;
    }

    // ---------- v1.2.3: reconnect backoff + reject reasons ----------
    /** Exponential backoff with deterministic jitter: 1s,2s,4s...
     *  capped 30s. A peer that closes every dial immediately must
     *  not be re-dialled on every 3s beacon (310 disconnects and
     *  a laggy UI on the monitor phone). */
    static long backoffMs(int consecutiveFailures, long jitterSeed) {
        if (consecutiveFailures <= 0) return 0L;
        long base = 1000L << Math.min(consecutiveFailures - 1, 5);
        if (base > 30000L) base = 30000L;
        long jitter = Math.abs(jitterSeed % 500L);
        return base + jitter;
    }

    /** Accept-side: an existing link that has received nothing
     *  recently is stale even if its flag still says connected;
     *  a fresh dial must replace it, not be rejected as a
     *  duplicate forever. */
    static boolean existingLinkStale(boolean connected, long lastRx,
                                     long now) {
        return connected && (lastRx <= 0
                || now - lastRx > LINK_HEALTHY_RX_MS);
    }

    /** Reject frame sent before closing a dial, so the dialer
     *  diagnostics can say WHY instead of 对方关闭了连接. */
    static String buildReject(String code) {
        return "reject|" + (code == null ? "unknown" : code);
    }
    static String parseReject(String frame) {
        if (frame == null || !frame.startsWith("reject|")) return null;
        String code = frame.substring(7).trim();
        // Whitelist: unauthenticated frame, never let arbitrary
        // text into diagnostics.
        if ("duplicate".equals(code) || "auth".equals(code)
                || "self".equals(code) || "role".equals(code)) {
            return code;
        }
        return "unknown";
    }
    static String rejectReasonText(String code) {
        if ("duplicate".equals(code)) return "对方已有直连，拒绝重复连接";
        if ("auth".equals(code)) return "对方身份校验没通过（家庭码/密码不一致？）";
        if ("self".equals(code)) return "对方认为是自己，拒绝连接";
        if ("role".equals(code)) return "对方角色不接受连接";
        return "对方拒绝连接（" + code + "）";
    }

    static boolean liveStalled(long lastRxOrFrame, long now) {
        return lastRxOrFrame > 0
                && now - lastRxOrFrame > LIVE_STALL_MS;
    }

    private LanProtocol() {}

    // ---------- HMAC auth tag ----------

    static String hmacHex(byte[] key, String msg) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] d = mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static boolean tagEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) diff |= a.charAt(i) ^ b.charAt(i);
        return diff == 0;
    }

    // ---------- discovery beacon ----------

    static class Beacon {
        String deviceId;
        String role;
        int port;
        String name;
    }

    static String buildBeacon(byte[] key, String deviceId, String role,
                              int port, String name) {
        String nameB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString((name == null ? "" : name)
                        .getBytes(StandardCharsets.UTF_8));
        String safeId = deviceId == null ? "" : deviceId.replace("|", "_");
        String body = "FG1|" + safeId + "|" + role + "|" + port + "|" + nameB64;
        return body + "|" + hmacHex(key, body);
    }

    /** Parse + authenticate a beacon; null if malformed or tag invalid. */
    static Beacon parseBeacon(byte[] key, String text) {
        if (text == null) return null;
        String[] p = text.trim().split("\\|", -1);
        if (p.length != 6 || !"FG1".equals(p[0])) return null;
        String body = p[0] + "|" + p[1] + "|" + p[2] + "|" + p[3] + "|" + p[4];
        if (!tagEquals(hmacHex(key, body), p[5])) return null;
        Beacon b = new Beacon();
        b.deviceId = p[1];
        b.role = p[2];
        try {
            b.port = Integer.parseInt(p[3]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (b.deviceId.length() == 0 || b.port < 1 || b.port > 65535) return null;
        if (!"control".equals(b.role)
                && !"controlled".equals(b.role)) return null;
        try {
            b.name = new String(Base64.getUrlDecoder().decode(p[4]),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            b.name = "";
        }
        return b;
    }

    // ---------- hello handshake ----------

    static String buildHello(byte[] key, String deviceId, String role,
                             String name) {
        String nameB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString((name == null ? "" : name)
                        .getBytes(StandardCharsets.UTF_8));
        String safeId = deviceId == null ? ""
                : deviceId.replace("|", "_");
        return "hello|" + safeId + "|" + role + "|" + nameB64 + "|"
                + hmacHex(key, "hello|" + safeId + "|" + role
                        + "|" + nameB64);
    }

    /** Parse + authenticate a hello frame; null if invalid. */
    static Beacon parseHello(byte[] key, String frame) {
        if (frame == null) return null;
        String[] p = frame.split("\\|", -1);
        if (p.length != 5 || !"hello".equals(p[0])) return null;
        // Name is HMAC-covered (v3.3.0); accept legacy tag from
        // older peers during transition.
        if (!tagEquals(hmacHex(key,
                        "hello|" + p[1] + "|" + p[2] + "|" + p[3]), p[4])
                && !tagEquals(hmacHex(key,
                        "hello|" + p[1] + "|" + p[2]), p[4])) {
            return null;
        }
        Beacon b = new Beacon();
        b.deviceId = p[1];
        b.role = p[2];
        b.port = 0;
        if (b.deviceId.length() == 0) return null;
        if (!"control".equals(b.role)
                && !"controlled".equals(b.role)) return null;
        try {
            b.name = new String(Base64.getUrlDecoder().decode(p[3]),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            b.name = "";
        }
        return b;
    }

    // ---------- length-prefixed frames ----------

    static byte[] encodeFrame(String payload) {
        byte[] body = payload.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[4 + body.length];
        out[0] = (byte) ((body.length >> 24) & 0xff);
        out[1] = (byte) ((body.length >> 16) & 0xff);
        out[2] = (byte) ((body.length >> 8) & 0xff);
        out[3] = (byte) (body.length & 0xff);
        System.arraycopy(body, 0, out, 4, body.length);
        return out;
    }

    static void writeFrame(OutputStream out, String payload) throws IOException {
        out.write(encodeFrame(payload));
        out.flush();
    }

    /** Read one frame; null on clean EOF, IOException on truncation/oversize. */
    static String readFrame(InputStream in) throws IOException {
        byte[] head = new byte[4];
        int got = 0;
        while (got < 4) {
            int n = in.read(head, got, 4 - got);
            if (n < 0) {
                if (got == 0) return null;
                throw new IOException("truncated frame header");
            }
            got += n;
        }
        int len = ((head[0] & 0xff) << 24) | ((head[1] & 0xff) << 16)
                | ((head[2] & 0xff) << 8) | (head[3] & 0xff);
        if (len < 0 || len > MAX_FRAME_BYTES) {
            throw new IOException("frame too large: " + len);
        }
        byte[] body = new byte[len];
        got = 0;
        while (got < len) {
            int n = in.read(body, got, len - got);
            if (n < 0) throw new IOException("truncated frame body");
            got += n;
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    // ---------- message dedupe ----------

    /**
     * Bounded TTL set of seen message ids: a message delivered via both
     * LAN and MQTT (transition races, broadcast commands) is handled
     * exactly once. Thread-safe.
     */
    static class Dedupe {
        private final int cap;
        private final long ttlMs;
        private final LinkedHashMap<String, Long> seen =
                new LinkedHashMap<String, Long>();

        Dedupe(int cap, long ttlMs) {
            this.cap = cap;
            this.ttlMs = ttlMs;
        }

        /** True if this id is new (and records it); false if duplicate. */
        synchronized boolean markIfNew(String id, long now) {
            if (id == null || id.length() == 0) return true;
            Long prev = seen.get(id);
            if (prev != null && now - prev < ttlMs) return false;
            seen.remove(id); // refresh insertion order
            seen.put(id, now);
            Iterator<Map.Entry<String, Long>> it =
                    seen.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Long> e = it.next();
                if (now - e.getValue() >= ttlMs) it.remove();
            }
            while (seen.size() > cap) {
                Iterator<String> kit = seen.keySet().iterator();
                if (!kit.hasNext()) break;
                kit.next();
                kit.remove();
            }
            return true;
        }

        synchronized int size() { return seen.size(); }
    }
}
