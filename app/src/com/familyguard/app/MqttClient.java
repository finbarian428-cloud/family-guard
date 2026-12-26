package com.familyguard.app;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Minimal MQTT 3.1.1 client: CONNECT / SUBSCRIBE / PUBLISH (QoS 0 and 1) /
 * PINGREQ. No third-party dependencies. One reader thread; writes are
 * synchronized. QoS 1 publishes block the calling (writer) thread until
 * the broker's PUBACK arrives or a timeout fires; the reader thread
 * completes the wait, and also PUBACKs incoming QoS 1 publishes.
 */
final class MqttClient {
    interface Listener {
        void onMessage(String topic, String payload);
        void onDisconnected(String reason);
    }

    private final String host;
    private final int port;
    private final Listener listener;
    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private volatile boolean running;
    private Thread readerThread;
    private Thread pingThread;
    private int packetId = 1;
    /** Last packet received (any type, incl. PINGRESP): half-open
     *  detection after Wi-Fi toggles, where the socket looks connected
     *  but is dead. */
    volatile long lastRxAt;
    /** In-flight QoS 1 publishes awaiting PUBACK, by packet id. */
    private final ConcurrentHashMap<Integer, AckWaiter> ackWaiters =
            new ConcurrentHashMap<Integer, AckWaiter>();
    private static final long PUBACK_TIMEOUT_MS = 8000L;

    private static class AckWaiter {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile boolean acked;
    }

    MqttClient(String host, int port, Listener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    boolean isConnected() {
        return running && socket != null && socket.isConnected() && !socket.isClosed();
    }

    /** Connected on paper but nothing received for a while: dead socket. */
    boolean isStale(long ms) {
        return isConnected() && lastRxAt > 0
                && System.currentTimeMillis() - lastRxAt > ms;
    }

    /** Blocking connect; call from a background thread. */
    void connect() throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 10000);
        socket.setSoTimeout(35000);
        socket.setTcpNoDelay(true);
        in = new DataInputStream(socket.getInputStream());
        out = new DataOutputStream(socket.getOutputStream());

        String clientId = "fg-" + Long.toHexString(new Random().nextLong() & Long.MAX_VALUE);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeUtf(body, "MQTT");
        body.write(4);          // protocol level 3.1.1
        body.write(0x02);       // clean session
        body.write(0); body.write(30); // keepalive 30s
        writeUtf(body, clientId);
        writePacket(0x10, body.toByteArray());

        int type = readPacketType();
        byte[] resp = readRemaining();
        if (type != 0x20 || resp.length < 2 || resp[1] != 0) {
            throw new IOException("MQTT CONNACK refused");
        }
        running = true;
        lastRxAt = System.currentTimeMillis();
        readerThread = new Thread(new Runnable() {
            @Override public void run() { readLoop(); }
        }, "mqtt-reader");
        readerThread.setDaemon(true);
        readerThread.start();
        pingThread = new Thread(new Runnable() {
            @Override public void run() { pingLoop(); }
        }, "mqtt-ping");
        pingThread.setDaemon(true);
        pingThread.start();
    }

    void subscribe(String topic) throws IOException {
        subscribe(topic, 1);
    }

    void subscribe(String topic, int qos) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int id = nextPacketId();
        body.write((id >> 8) & 0xff);
        body.write(id & 0xff);
        writeUtf(body, topic);
        body.write(qos); // requested QoS (broker may grant lower)
        writePacket(0x82, body.toByteArray());
    }

    void publish(String topic, String payload) throws IOException {
        publish(topic, payload, 0);
    }

    /**
     * Publish; for QoS 1, wait (on the caller's thread, holding no locks)
     * for the broker PUBACK. Throws on timeout/disconnect so the caller
     * can retry instead of silently losing the message — the old QoS 0
     * fire-and-forget path lost screenshot chunks on public brokers.
     */
    void publish(String topic, String payload, int qos) throws IOException {
        publish(topic, payload, qos, false);
    }

    /** Retained publish: broker keeps the last copy and hands it to
     *  new subscribers (小终端 summary, so a rebooted terminal shows
     *  the latest state immediately instead of waiting). */
    void publish(String topic, String payload, int qos, boolean retain)
            throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeUtf(body, topic);
        AckWaiter waiter = null;
        int id = 0;
        if (qos == 1) {
            id = nextPacketId();
            body.write((id >> 8) & 0xff);
            body.write(id & 0xff);
            waiter = new AckWaiter();
            ackWaiters.put(id, waiter);
        }
        body.write(payload.getBytes(StandardCharsets.UTF_8));
        try {
            writePacket((qos == 1 ? 0x32 : 0x30) | (retain ? 0x01 : 0),
                    body.toByteArray());
        } catch (IOException e) {
            if (waiter != null) ackWaiters.remove(id);
            throw e;
        }
        if (waiter == null) return;
        boolean done;
        try {
            done = waiter.latch.await(PUBACK_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ackWaiters.remove(id);
            throw new IOException("PUBACK wait interrupted");
        }
        ackWaiters.remove(id);
        if (!done || !waiter.acked) {
            throw new IOException(done ? "connection lost awaiting PUBACK"
                    : "PUBACK timeout");
        }
    }

    /** Release every QoS 1 waiter (connection going away). */
    private void failAckWaiters() {
        for (AckWaiter w : ackWaiters.values()) w.latch.countDown();
        ackWaiters.clear();
    }

    void disconnect() {
        running = false;
        failAckWaiters();
        try {
            if (out != null) writePacket(0xE0, new byte[0]);
        } catch (Exception ignored) {}
        closeQuietly();
    }

    private void closeQuietly() {
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
    }

    private synchronized int nextPacketId() {
        packetId = packetId % 65535 + 1;
        return packetId;
    }

    private synchronized void writePacket(int header, byte[] body) throws IOException {
        if (out == null) throw new IOException("not connected");
        out.write(header);
        writeRemainingLength(out, body.length);
        out.write(body);
        out.flush();
    }

    private static void writeRemainingLength(DataOutputStream out, int len) throws IOException {
        int x = len;
        do {
            int digit = x % 128;
            x /= 128;
            if (x > 0) digit |= 0x80;
            out.write(digit);
        } while (x > 0);
    }

    private static void writeUtf(ByteArrayOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.write((b.length >> 8) & 0xff);
        out.write(b.length & 0xff);
        out.write(b);
    }

    private int readPacketType() throws IOException {
        int b = in.read();
        if (b < 0) throw new IOException("connection closed");
        return b & 0xf0;
    }

    private byte[] readRemaining() throws IOException {
        int multiplier = 1;
        int length = 0;
        int digit;
        do {
            digit = in.read();
            if (digit < 0) throw new IOException("connection closed");
            length += (digit & 0x7f) * multiplier;
            multiplier *= 128;
            if (multiplier > 128 * 128 * 128) throw new IOException("bad remaining length");
        } while ((digit & 0x80) != 0);
        byte[] body = new byte[length];
        in.readFully(body);
        return body;
    }

    private void readLoop() {
        String reason = "连接断开";
        try {
            while (running) {
                int header = in.read();
                if (header < 0) throw new IOException("connection closed");
                int type = header & 0xf0;
                int qos = (header >> 1) & 0x03;
                byte[] body = readRemaining();
                lastRxAt = System.currentTimeMillis();
                if (type == 0x30 && body.length >= 2) { // PUBLISH
                    int topicLen = ((body[0] & 0xff) << 8) | (body[1] & 0xff);
                    int off = 2 + topicLen;
                    if (body.length >= off) {
                        String topic = new String(body, 2, topicLen, StandardCharsets.UTF_8);
                        if (qos > 0) {
                            // Packet id sits between topic and payload.
                            // (Not stripping it corrupts the payload and
                            // decryption then fails silently.)
                            if (body.length < off + 2) continue;
                            int pid = ((body[off] & 0xff) << 8) | (body[off + 1] & 0xff);
                            off += 2;
                            if (qos == 1) {
                                try {
                                    writePacket(0x40, new byte[]{
                                            (byte) ((pid >> 8) & 0xff), (byte) (pid & 0xff)});
                                } catch (Exception ignored) {}
                            }
                        }
                        String payload = new String(body, off,
                                body.length - off, StandardCharsets.UTF_8);
                        try {
                            listener.onMessage(topic, payload);
                        } catch (Exception ignored) {}
                    }
                } else if (type == 0x40 && body.length >= 2) { // PUBACK
                    int pid = ((body[0] & 0xff) << 8) | (body[1] & 0xff);
                    AckWaiter w = ackWaiters.remove(pid);
                    if (w != null) {
                        w.acked = true;
                        w.latch.countDown();
                    }
                }
                // PINGRESP / SUBACK etc: ignore
            }
        } catch (Exception e) {
            reason = e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            boolean wasRunning = running;
            running = false;
            failAckWaiters();
            closeQuietly();
            if (wasRunning) {
                try { listener.onDisconnected(reason); } catch (Exception ignored) {}
            }
        }
    }

    private void pingLoop() {
        while (running) {
            try {
                Thread.sleep(10000);
                if (running) writePacket(0xC0, new byte[0]); // PINGREQ
            } catch (Exception e) {
                closeQuietly();
                return;
            }
        }
    }
}
