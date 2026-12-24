package com.familyguard.app;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;

/**
 * Monitor end H.264 decoder for 高清实时画面 (v1.2.0).
 *
 * Frames arrive on the LAN reader thread (already decrypted by
 * GuardService) and are fed straight to a hardware decoder
 * rendering into the viewer's SurfaceView. Nothing is written to
 * disk and frames never go through the UI broadcast (30/s would
 * churn the whole monitor page); the viewer label is refreshed by
 * the existing 1s ticker instead.
 *
 * The surface may not exist yet when the first frames land (viewer
 * is opening) and is destroyed/recreated on monitor rotation, so
 * frames are buffered briefly and the decoder is re-pointed with
 * setOutputSurface, asking the tablet for a fresh keyframe.
 */
final class HdPlayer {
    static class Frame {
        byte[] data;
        long ptsUs;
        int flags;
        int w;
        int h;
        boolean config;
    }

    private static final int MAX_QUEUED = 90;
    private static final int MAX_QUEUED_BYTES = 6 * 1024 * 1024;

    private final ArrayDeque<Frame> queue = new ArrayDeque<Frame>();
    private int queuedBytes;
    private Surface surface;
    private MediaCodec codec;
    private int codecW;
    private int codecH;
    private byte[] csd0;
    private byte[] csd1;
    private boolean needKeyframe = true;
    private boolean needReconfigure;
    private Thread thread;
    private volatile boolean released;
    private volatile long renderedFrames;
    private volatile int videoW;
    private volatile int videoH;

    synchronized void attachSurface(Surface s) {
        surface = s;
        if (codec != null && s != null && s.isValid()) {
            try {
                codec.setOutputSurface(s);
                needKeyframe = true;
                GuardService.requestHdKeyframe();
            } catch (Exception e) {
                releaseCodecLocked();
                needKeyframe = true;
                GuardService.requestHdKeyframe();
            }
        }
        notifyAll();
    }

    synchronized void detachSurface(Surface s) {
        if (surface == s) surface = null;
    }

    long renderedFrames() { return renderedFrames; }
    int videoWidth() { return videoW; }
    int videoHeight() { return videoH; }

    /** Called on the LAN reader thread; never blocks it for long. */
    void feed(Frame f) {
        synchronized (this) {
            if (released || f == null || f.data == null) return;
            if (f.config) {
                // Codec config (SPS/PPS): remember for (re)configure
                // and drop any stale queued frames from old size.
                queue.clear();
                queuedBytes = 0;
                videoW = f.w;
                videoH = f.h;
                if (codec != null && (f.w != codecW || f.h != codecH)) {
                    // Released on the decode thread, not here:
                    // MediaCodec is not safe to stop mid-dequeue.
                    needReconfigure = true;
                }
                needKeyframe = false;
            }
            queue.addLast(f);
            queuedBytes += f.data.length;
            // Latest wins under pressure: drop to the next keyframe
            // instead of building latency.
            while (queue.size() > MAX_QUEUED
                    || queuedBytes > MAX_QUEUED_BYTES) {
                Frame dropped = queue.pollFirst();
                if (dropped == null) break;
                queuedBytes -= dropped.data.length;
                if (!dropped.config) needKeyframe = true;
            }
            if (thread == null) {
                thread = new Thread(new Runnable() {
                    @Override public void run() { decodeLoop(); }
                }, "hd-decoder");
                thread.setDaemon(true);
                thread.start();
            }
            notifyAll();
        }
    }

    void release() {
        Thread t;
        synchronized (this) {
            released = true;
            queue.clear();
            queuedBytes = 0;
            surface = null;
            releaseCodecLocked();
            t = thread;
            thread = null;
            notifyAll();
        }
        if (t != null) t.interrupt();
    }

    private void releaseCodecLocked() {
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            codec = null;
            codecW = 0;
            codecH = 0;
        }
    }

    private Frame take() throws InterruptedException {
        synchronized (this) {
            while (!released && queue.isEmpty()) wait(500L);
            if (released) return null;
            Frame f = queue.pollFirst();
            if (f != null) queuedBytes -= f.data.length;
            return f;
        }
    }

    private boolean ensureCodec(Frame first) {
        synchronized (this) {
            if (codec != null) return true;
            if (surface == null || !surface.isValid()) return false;
            int w = first.w > 0 ? first.w : videoW;
            int h = first.h > 0 ? first.h : videoH;
            if (w <= 0 || h <= 0) return false;
            try {
                MediaFormat fmt = MediaFormat.createVideoFormat(
                        MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
                if (csd0 != null) {
                    fmt.setByteBuffer("csd-0", ByteBuffer.wrap(csd0));
                }
                if (csd1 != null) {
                    fmt.setByteBuffer("csd-1", ByteBuffer.wrap(csd1));
                }
                fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,
                        LiveStream.HD_MAX_ACCEPT_BYTES);
                MediaCodec c = MediaCodec.createDecoderByType(
                        MediaFormat.MIMETYPE_VIDEO_AVC);
                c.configure(fmt, surface, null, 0);
                c.start();
                codec = c;
                codecW = w;
                codecH = h;
                return true;
            } catch (Exception e) {
                releaseCodecLocked();
                return false;
            }
        }
    }

    private void decodeLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!released) {
            Frame f;
            try {
                f = take();
            } catch (InterruptedException e) {
                return;
            }
            if (f == null) continue;
            if (f.config) {
                synchronized (this) {
                    if (needReconfigure) {
                        needReconfigure = false;
                        releaseCodecLocked();
                    }
                }
                // Split SPS/PPS if both arrived in one buffer: the
                // encoder sends csd as Annex-B; keep whole blob as
                // csd-0 (decoders accept concatenated SPS+PPS) and
                // also feed it through once configured.
                synchronized (this) {
                    csd0 = f.data;
                    csd1 = null;
                    videoW = f.w;
                    videoH = f.h;
                }
                if (!ensureCodec(f)) {
                    // No surface yet: keep config at head of queue.
                    synchronized (this) {
                        if (!released) {
                            queue.addFirst(f);
                            queuedBytes += f.data.length;
                        }
                    }
                    sleepQuiet(100L);
                    continue;
                }
            }
            boolean isKey = (f.flags
                    & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            synchronized (this) {
                if (needKeyframe && !isKey && !f.config) continue;
                if (isKey) needKeyframe = false;
            }
            if (!ensureCodec(f)) {
                synchronized (this) {
                    if (!released && (f.config || isKey)) {
                        queue.addFirst(f);
                        queuedBytes += f.data.length;
                    } else {
                        needKeyframe = true;
                    }
                }
                sleepQuiet(100L);
                continue;
            }
            MediaCodec c;
            synchronized (this) { c = codec; }
            if (c == null) continue;
            try {
                int inIdx = c.dequeueInputBuffer(20000L);
                if (inIdx >= 0) {
                    ByteBuffer in = c.getInputBuffer(inIdx);
                    if (in != null) {
                        in.clear();
                        in.put(f.data, 0,
                                Math.min(f.data.length, in.capacity()));
                        c.queueInputBuffer(inIdx, 0,
                                Math.min(f.data.length, in.capacity()),
                                f.ptsUs, f.config
                                        ? MediaCodec
                                                .BUFFER_FLAG_CODEC_CONFIG
                                        : 0);
                    }
                } else {
                    synchronized (this) { needKeyframe = true; }
                    GuardService.requestHdKeyframe();
                }
                // Drain every ready output, render immediately.
                int outIdx;
                while ((outIdx = c.dequeueOutputBuffer(info, 0L))
                        >= 0) {
                    c.releaseOutputBuffer(outIdx, true);
                    renderedFrames++;
                }
            } catch (Exception e) {
                synchronized (this) {
                    releaseCodecLocked();
                    needKeyframe = true;
                }
                GuardService.requestHdKeyframe();
                sleepQuiet(200L);
            }
        }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
