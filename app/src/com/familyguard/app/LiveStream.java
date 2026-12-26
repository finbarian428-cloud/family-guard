package com.familyguard.app;

/**
 * Pure-Java helpers for the LAN low-fps live screen stream
 * （实时画面， v1.0.0 small fix). No Android dependencies so the
 * pacing / scaling / staleness logic can be unit-tested on a JVM.
 *
 * Frames come from AccessibilityService.takeScreenshot, which the
 * system rate-limits (ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT):
 * roughly one frame per 600ms-1s depending on ROM. The pacer
 * starts optimistic and backs off when the system says "too soon",
 * so the real frame rate settles at whatever the device allows
 * instead of failing in a hot loop.
 */
final class LiveStream {
    /** Long edge cap for a live frame (~720p). */
    static final int MAX_LONG_EDGE = 1280;
    /** JPEG byte budget per frame; above this, recompress smaller. */
    static final int MAX_FRAME_BYTES = 220 * 1024;
    /** Hard cap accepted on the monitor end (drop anything bigger). */
    static final int MAX_ACCEPT_BYTES = 400 * 1024;
    /** One viewing session auto-stops after this long. */
    static final long MAX_SESSION_MS = 5 * 60 * 1000L;
    /** No first frame within this window -> old version / failure. */
    static final long FIRST_FRAME_TIMEOUT_MS = 45000L; // v1.2.1: reconnect budget
    /** Frames older than this (by capture ts) are stale, drop them. */
    static final long STALE_FRAME_MS = 10000L;

    // ---- modes (v1.2.0): silent screenshot stream vs HD ----
    static final String MODE_SILENT = "silent";
    static final String MODE_HD = "hd";
    /** HD (MediaProjection+H.264) session cap: battery/heat. */
    static final long HD_MAX_SESSION_MS = 10 * 60 * 1000L;
    /** HD first frame waits for the consent tap on the tablet. */
    static final long HD_FIRST_FRAME_TIMEOUT_MS = 150000L;
    /** Consent dialog unanswered this long -> give up (v1.2.0). */
    static final long HD_CONSENT_TIMEOUT_MS = 60000L;
    static final int HD_MAX_LONG_EDGE = 1280;
    static final int HD_FPS = 30;
    /** Hard cap for one encoded access unit accepted on monitor. */
    static final int HD_MAX_ACCEPT_BYTES = 1024 * 1024;

    static boolean isHd(String mode) { return MODE_HD.equals(mode); }

    static long maxSessionMs(String mode) {
        return isHd(mode) ? HD_MAX_SESSION_MS : MAX_SESSION_MS;
    }

    static long firstFrameTimeoutMs(String mode) {
        return isHd(mode) ? HD_FIRST_FRAME_TIMEOUT_MS
                : FIRST_FRAME_TIMEOUT_MS;
    }

    /** Encode size: long edge capped, both dims even (H.264). */
    static int[] hdEncodeSize(int w, int h) {
        int[] s = scaledSize(w, h, HD_MAX_LONG_EDGE);
        int ew = Math.max(16, s[0] & ~1);
        int eh = Math.max(16, s[1] & ~1);
        return new int[]{ew, eh};
    }

    /** Target bitrate for the encode size (~0.09 bit/px/frame). */
    static int hdBitrate(int w, int h) {
        long px = (long) Math.max(16, w) * Math.max(16, h);
        long bps = px * HD_FPS * 9 / 100;
        if (bps < 800000L) bps = 800000L;
        if (bps > 4000000L) bps = 4000000L;
        return (int) bps;
    }

    static final long MIN_INTERVAL_MS = 700L;
    static final long MAX_INTERVAL_MS = 2000L;

    private LiveStream() {}

    /** Scale (w,h) so the long edge is at most maxLongEdge, keeping
     *  aspect; already-small sizes pass through unchanged. */
    static int[] scaledSize(int w, int h, int maxLongEdge) {
        if (w <= 0 || h <= 0) return new int[]{1, 1};
        int longest = Math.max(w, h);
        if (longest <= maxLongEdge) return new int[]{w, h};
        float f = (float) maxLongEdge / (float) longest;
        return new int[]{
                Math.max(1, Math.round(w * f)),
                Math.max(1, Math.round(h * f))};
    }

    /** Adaptive capture pacing: back off on system rate-limit,
     *  creep back toward the minimum on success. */
    static class Pacer {
        private long intervalMs = MIN_INTERVAL_MS;

        long intervalMs() { return intervalMs; }

        /** System said INTERVAL_TIME_SHORT: wait longer next time. */
        long onIntervalShort() {
            intervalMs = Math.min(MAX_INTERVAL_MS, intervalMs + 250L);
            return intervalMs;
        }

        /** A frame went out: ease back toward the floor. */
        long onSuccess() {
            intervalMs = Math.max(MIN_INTERVAL_MS, intervalMs - 50L);
            return intervalMs;
        }

        /** Delay before the next capture given how long this frame
         *  already took (capture+compress+send). Latest frame wins:
         *  never queue, just wait out the remainder of the interval. */
        long delayAfter(long frameWorkMs) {
            long rest = intervalMs - Math.max(0L, frameWorkMs);
            return Math.max(50L, rest);
        }
    }

    /** Monitor end: accept only frames for the live session, in
     *  order, and fresh. Anything else is a stale/wrong-device frame. */
    static boolean acceptFrame(String liveSessionId, String frameSessionId,
                               long seq, long lastSeq,
                               long captureTs, long now) {
        if (liveSessionId == null || liveSessionId.length() == 0) return false;
        if (!liveSessionId.equals(frameSessionId)) return false;
        if (seq <= lastSeq) return false;
        if (captureTs > 0 && now - captureTs > STALE_FRAME_MS) return false;
        // Clock skew tolerance: a frame stamped slightly in the
        // future is fine; far-future is not.
        if (captureTs > 0 && captureTs - now > STALE_FRAME_MS) return false;
        return true;
    }

    static boolean sessionExpired(long startedAt, long now) {
        return sessionExpired(MODE_SILENT, startedAt, now);
    }

    static boolean sessionExpired(String mode, long startedAt,
                                  long now) {
        return startedAt > 0
                && now - startedAt >= maxSessionMs(mode);
    }

    static boolean firstFrameTimedOut(long startedAt, long firstFrameAt,
                                      long now) {
        return firstFrameTimedOut(MODE_SILENT, startedAt,
                firstFrameAt, now);
    }

    static boolean firstFrameTimedOut(String mode, long startedAt,
                                      long firstFrameAt, long now) {
        return startedAt > 0 && firstFrameAt == 0
                && now - startedAt >= firstFrameTimeoutMs(mode);
    }

    /** Remaining whole seconds of a session, for the viewer label. */
    static long remainingSec(long startedAt, long now) {
        return remainingSec(MODE_SILENT, startedAt, now);
    }

    static long remainingSec(String mode, long startedAt, long now) {
        if (startedAt <= 0) return 0;
        long left = maxSessionMs(mode) - (now - startedAt);
        return Math.max(0L, (left + 999L) / 1000L);
    }
}
