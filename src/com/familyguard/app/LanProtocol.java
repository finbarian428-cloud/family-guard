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
    static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;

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
