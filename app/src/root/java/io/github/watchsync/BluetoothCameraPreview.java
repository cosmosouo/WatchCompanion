package io.github.watchsync;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Captures only Xiaomi Camera's active preview surface and streams it to one bonded watch. */
final class BluetoothCameraPreview {
    private static final int SIZE = CameraPreviewWire.SIZE;
    private static final int FPS = 30;
    private static final long FRAME_PERIOD = 1000L / FPS;
    private static final int BIT_RATE = 700_000;
    private static final int I_FRAME_INTERVAL_SEC = 2;
    private static final int MAX_PENDING_FRAMES = 2;
    private static final long SOURCE_REFRESH_PERIOD_MS = 500L;
    private static final int MAX_PACKET = 512 * 1024;
    static final int CONNECT_ATTEMPTS = 24;
    static final int MAX_SURFACE_MISSES = 20;
    static final int MAX_READ_FAILURES = 15;
    static final int MAX_ENCODER_RECOVERIES = 4;
    private final Context context;
    private final String address;
    private final Supplier<SurfaceView> source;
    private final BooleanSupplier cameraActive;
    private final Consumer<String> state;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("Watch7 camera encoder");
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean keyRequested = new AtomicBoolean();
    private final AtomicBoolean interruptionSeen = new AtomicBoolean();
    private final AtomicInteger readFailures = new AtomicInteger();
    private final LinkedBlockingQueue<byte[]> sendQueue = new LinkedBlockingQueue<>();
    private final AtomicInteger pendingFrames = new AtomicInteger();
    private final AtomicInteger backpressureSkips = new AtomicInteger();
    private final Runnable startupTimeout = () -> finish("failed");
    private volatile BluetoothSocket control;
    private volatile BluetoothSocket media;
    private volatile Thread writerThread;
    private volatile boolean paused;
    private volatile long firstPts = -1;
    private volatile long lastFrameStartMs;
    private volatile SurfaceView cachedView;
    private volatile boolean cachedCameraActive = true;
    private Handler worker;
    private Bitmap bitmap;
    private Surface encoderSurface;
    private MediaCodec encoder;
    private OutputStream video;
    private long lastTimestampUs;
    private boolean awaitingKeyFrame = true;
    private int sequence;
    private byte[] parameterSets = new byte[0];
    private int surfaceMisses;
    private int encoderRecoveries;
    private long statsWindowStartMs;
    private int statsFrames;
    private long statsBytes;
    private long statsSendMs;
    private final AtomicInteger copyCount = new AtomicInteger();
    private final java.util.concurrent.atomic.AtomicLong copyTotalMs = new java.util.concurrent.atomic.AtomicLong();
    private final Runnable refreshSourceTask = this::refreshSourceOnMain;

    BluetoothCameraPreview(Context context, String address, Supplier<SurfaceView> source,
            BooleanSupplier cameraActive, Consumer<String> state) {
        this.context = context;
        this.address = address;
        this.source = source;
        this.cameraActive = cameraActive;
        this.state = state;
    }

    static boolean shouldTerminateOnTransientCaptureError(boolean streamedOnce, boolean cameraActive,
            int consecutiveErrors, int threshold) {
        if (streamedOnce && cameraActive) return false;
        return consecutiveErrors >= threshold;
    }

    static long nextFrameTimestampUs(long firstPtsUs, long samplePtsUs, long lastTimestampUs) {
        if (firstPtsUs < 0L) return 0L;
        long delta = Math.max(1L, samplePtsUs - firstPtsUs);
        return Math.max(lastTimestampUs + 1L, delta);
    }

    static long nextSampleDelayMs(long frameStartMs, long nowMs, long framePeriodMs) {
        if (frameStartMs <= 0L || nowMs < frameStartMs) return framePeriodMs;
        long elapsed = nowMs - frameStartMs;
        return Math.max(0L, framePeriodMs - elapsed);
    }

    static boolean bluetoothAllowed(Context context) {
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    void start() {
        thread.start();
        worker = new Handler(thread.getLooper());
        main.postDelayed(startupTimeout, 18_000);
        worker.post(this::prepare);
    }

    private void prepare() {
        if (closed.get()) return;
        try {
            if (bondedDevice() == null) {
                DiagnosticLog.cameraError("bluetooth_prepare", new IOException("Watch not bonded or permission unavailable"));
                finish("failed");
                return;
            }
            DiagnosticLog.camera("bluetooth_prepare", "configure encoder");
            configureEncoder(false);
            bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            signal("ready");
            worker.postDelayed(this::connect, 250);
        } catch (Exception e) {
            fail(e);
        }
    }

    private void configureEncoder(boolean preferSoftware) throws IOException {
        MediaFormat lowLatencyFormat = buildEncoderFormat(true);
        try {
            startEncoder(preferSoftware, lowLatencyFormat);
        } catch (RuntimeException lowLatencyError) {
            Log.w("WatchSync", "Low-latency encoder config rejected, falling back to base config", lowLatencyError);
            startEncoder(preferSoftware, buildEncoderFormat(false));
        }
    }

    private static MediaFormat buildEncoderFormat(boolean lowLatency) {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, SIZE, SIZE);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
        format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC);
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        if (lowLatency) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            format.setInteger(MediaFormat.KEY_LATENCY, 1);
            format.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        }
        return format;
    }

    private void startEncoder(boolean preferSoftware, MediaFormat format) throws IOException {
        MediaCodec next = createAvcEncoder(preferSoftware);
        Surface nextSurface = null;
        try {
            next.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            nextSurface = next.createInputSurface();
            next.start();
            encoder = next;
            encoderSurface = nextSurface;
            parameterSets = new byte[0];
            awaitingKeyFrame = true;
            keyRequested.set(true);
        } catch (RuntimeException e) {
            if (nextSurface != null) nextSurface.release();
            try { next.release(); } catch (RuntimeException ignored) { }
            throw e;
        }
    }

    private static MediaCodec createAvcEncoder(boolean preferSoftware) throws IOException {
        if (preferSoftware) {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!info.isEncoder() || !info.isSoftwareOnly()) continue;
                for (String type : info.getSupportedTypes()) {
                    if (MediaFormat.MIMETYPE_VIDEO_AVC.equalsIgnoreCase(type)) {
                        return MediaCodec.createByCodecName(info.getName());
                    }
                }
            }
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
    }

    @SuppressLint("MissingPermission")
    private BluetoothDevice bondedDevice() {
        if (!bluetoothAllowed(context) || !BluetoothAdapter.checkBluetoothAddress(address)) return null;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) return null;
        BluetoothDevice peer = adapter.getRemoteDevice(address);
        return peer.getBondState() == BluetoothDevice.BOND_BONDED ? peer : null;
    }

    private void connect() {
        if (closed.get()) return;
        try {
            BluetoothDevice peer = bondedDevice();
            if (peer == null) throw new IOException("Camera peer is no longer bonded");
            connectSocket(peer, CameraPreviewWire.CONTROL, true);
            connectSocket(peer, CameraPreviewWire.MEDIA, false);
            if (closed.get()) return;
            DiagnosticLog.camera("bluetooth_connected", "control and media sockets connected");
            video = media.getOutputStream();
            Thread writer = new Thread(this::writeLoop, "Watch7 camera writer");
            writerThread = writer;
            writer.start();
            new Thread(this::readControl, "Watch7 camera control").start();
            main.post(() -> {
                refreshSourceOnMain();
                sampleSoon(0);
            });
        } catch (Exception e) {
            fail(e);
        }
    }

    private void refreshSourceOnMain() {
        if (closed.get()) return;
        cachedCameraActive = cameraActive.getAsBoolean();
        cachedView = source.get();
        main.postDelayed(refreshSourceTask, SOURCE_REFRESH_PERIOD_MS);
    }

    private void writeLoop() {
        OutputStream out = video;
        statsWindowStartMs = SystemClock.uptimeMillis();
        try {
            while (!closed.get()) {
                byte[] packet = sendQueue.poll(250, TimeUnit.MILLISECONDS);
                if (packet == null) continue;
                pendingFrames.decrementAndGet();
                if (closed.get()) break;
                if (paused) continue;
                long sendStart = SystemClock.uptimeMillis();
                out.write(packet);
                out.flush();
                recordSentPacket(packet.length, SystemClock.uptimeMillis() - sendStart);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            fail(e);
        }
    }

    private void recordSentPacket(int bytes, long sendMs) {
        statsFrames++;
        statsBytes += bytes;
        statsSendMs += sendMs;
        long now = SystemClock.uptimeMillis();
        long elapsedMs = now - statsWindowStartMs;
        if (elapsedMs >= 5_000L && statsFrames > 0) {
            double fps = (statsFrames * 1000.0) / elapsedMs;
            long avgBytes = statsBytes / statsFrames;
            long avgSendMs = statsSendMs / statsFrames;
            int skips = backpressureSkips.getAndSet(0);
            int copies = copyCount.getAndSet(0);
            long totalCopyMs = copyTotalMs.getAndSet(0L);
            long avgCopyMs = copies > 0 ? totalCopyMs / copies : 0L;
            DiagnosticLog.camera("stream_stats", String.format(Locale.US,
                "fps=%.1f avgBytes=%d avgCopyMs=%d avgSendMs=%d skips=%d",
                fps, avgBytes, avgCopyMs, avgSendMs, skips));
            statsWindowStartMs = now;
            statsFrames = 0;
            statsBytes = 0;
            statsSendMs = 0;
        }
    }

    @SuppressLint("MissingPermission")
    private void connectSocket(BluetoothDevice peer, UUID service, boolean isControl) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < CONNECT_ATTEMPTS && !closed.get(); attempt++) {
            BluetoothSocket socket = peer.createRfcommSocketToServiceRecord(service);
            if (isControl) control = socket;
            else media = socket;
            try {
                if (closed.get()) throw new IOException("Camera preview was closed");
                socket.connect();
                return;
            } catch (IOException e) {
                closeSocket(socket);
                last = e;
                if (!closed.get()) SystemClock.sleep(250);
            }
        }
        throw new IOException("Watch7 RFCOMM service unavailable", last);
    }

    private void readControl() {
        BluetoothSocket socket = control;
        try (var input = new DataInputStream(socket.getInputStream())) {
            OutputStream replies = socket.getOutputStream();
            while (!closed.get()) {
                switch (CameraPreviewWire.readControl(input)) {
                    case "KPA_" -> CameraPreviewWire.sendControl(replies, "KPAR");
                    case "PAUS" -> paused = true;
                    case "RESU" -> {
                        keyRequested.set(true);
                        paused = false;
                    }
                    case "IDR_" -> keyRequested.set(true);
                    case "EOS_" -> {
                        CameraPreviewWire.sendControl(replies, "EOSR");
                        finish("closed");
                    }
                    default -> { /* Receiver reports do not drive the encoder. */ }
                }
            }
        } catch (Exception e) {
            fail(e);
        }
    }

    private void sampleSoon(long delay) {
        Handler target = worker;
        if (!closed.get() && target != null) target.postDelayed(this::sample, delay);
    }

    private void sample() {
        if (closed.get()) return;
        SurfaceView view = cachedView;
        if (view == null || !view.getHolder().getSurface().isValid()) {
            main.post(this::refreshSourceOnceOnMain);
            interruptionSeen.set(true);
            if (shouldTerminateOnTransientCaptureError(firstPts >= 0L, cachedCameraActive,
                    ++surfaceMisses, MAX_SURFACE_MISSES)) {
                finish("closed");
            } else {
                sampleSoon(FRAME_PERIOD);
            }
            return;
        }
        if (paused) {
            sampleSoon(FRAME_PERIOD);
            return;
        }
        if (pendingFrames.get() >= MAX_PENDING_FRAMES) {
            backpressureSkips.incrementAndGet();
            sampleSoon(8);
            return;
        }
        Rect frame = new Rect(view.getHolder().getSurfaceFrame());
        int side = Math.min(frame.width(), frame.height());
        if (side < 2) {
            interruptionSeen.set(true);
            if (shouldTerminateOnTransientCaptureError(firstPts >= 0L, cachedCameraActive,
                    ++surfaceMisses, MAX_SURFACE_MISSES)) {
                finish("failed");
            } else {
                sampleSoon(FRAME_PERIOD);
            }
            return;
        }
        surfaceMisses = 0;
        Rect crop = new Rect((frame.width() - side) / 2, (frame.height() - side) / 2,
            (frame.width() + side) / 2, (frame.height() + side) / 2);
        lastFrameStartMs = SystemClock.uptimeMillis();
        try {
            PixelCopy.request(view, crop, bitmap, this::onPixelCopy, worker);
        } catch (RuntimeException e) {
            main.post(this::refreshSourceOnceOnMain);
            interruptionSeen.set(true);
            int failures = readFailures.incrementAndGet();
            if (shouldTerminateOnTransientCaptureError(firstPts >= 0L, cachedCameraActive,
                    failures, MAX_READ_FAILURES)) {
                fail(e);
            } else {
                sampleSoon(FRAME_PERIOD);
            }
        }
    }

    private void refreshSourceOnceOnMain() {
        if (closed.get()) return;
        cachedCameraActive = cameraActive.getAsBoolean();
        cachedView = source.get();
    }

    private void onPixelCopy(int result) {
        if (closed.get()) return;
        if (result == PixelCopy.SUCCESS && !paused) {
            readFailures.set(0);
            if (interruptionSeen.getAndSet(false)) keyRequested.set(true);
            try {
                if (keyRequested.getAndSet(false) || sequence == 1 || sequence == 4) {
                    Bundle request = new Bundle();
                    request.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                    encoder.setParameters(request);
                }
                Canvas canvas = encoderSurface.lockHardwareCanvas();
                try { canvas.drawBitmap(bitmap, 0f, 0f, null); }
                finally { encoderSurface.unlockCanvasAndPost(canvas); }
                drain();
            } catch (RuntimeException e) {
                if (!closed.get() && recoverEncoder(e)) {
                    sampleSoon(FRAME_PERIOD);
                    return;
                }
                fail(e);
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (lastFrameStartMs > 0L && now >= lastFrameStartMs) {
                copyCount.incrementAndGet();
                copyTotalMs.addAndGet(now - lastFrameStartMs);
            }
            sampleSoon(nextSampleDelayMs(lastFrameStartMs, now, FRAME_PERIOD));
            return;
        } else if (result != PixelCopy.SUCCESS) {
            interruptionSeen.set(true);
            int failures = readFailures.incrementAndGet();
            if (failures == 1) Log.w("WatchSync", "Watch7 preview surface copy returned " + result);
            if (shouldTerminateOnTransientCaptureError(firstPts >= 0L, cachedCameraActive,
                    failures, MAX_READ_FAILURES)) {
                fail(new IOException("Xiaomi preview surface copy failed: " + result));
                return;
            }
        }
        sampleSoon(FRAME_PERIOD);
    }

    private boolean recoverEncoder(RuntimeException cause) {
        if (encoderRecoveries >= MAX_ENCODER_RECOVERIES) return false;
        encoderRecoveries++;
        Log.w("WatchSync", "Watch7 camera encoder interrupted; recovering (" + encoderRecoveries + ")", cause);
        releaseEncoderOnly();
        try {
            configureEncoder(true);
            return true;
        } catch (Exception e) {
            Log.w("WatchSync", "Watch7 camera encoder recovery failed", e);
            return false;
        }
    }

    static byte[] prependParameterSetsIfNeeded(byte[] frame, byte[] parameterSets) {
        if (frame == null || parameterSets == null || parameterSets.length == 0) return frame;
        if (startsWithSpsNal(frame)) return frame;
        return append(parameterSets, frame);
    }

    private static boolean startsWithSpsNal(byte[] data) {
        if (data.length >= 5 && data[0] == 0 && data[1] == 0 && data[2] == 0 && data[3] == 1) {
            return (data[4] & 0x1F) == 7;
        }
        if (data.length >= 4 && data[0] == 0 && data[1] == 0 && data[2] == 1) {
            return (data[3] & 0x1F) == 7;
        }
        return false;
    }

    private void drain() {
        var info = new MediaCodec.BufferInfo();
        boolean firstDequeue = true;
        while (!closed.get() && !paused) {
            int index = encoder.dequeueOutputBuffer(info, firstDequeue ? 4_000 : 0);
            firstDequeue = false;
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat format = encoder.getOutputFormat();
                parameterSets = append(bufferBytes(format.getByteBuffer("csd-0")), bufferBytes(format.getByteBuffer("csd-1")));
                continue;
            }
            if (index < 0) return;
            try {
                if (info.size <= 0 || info.size > MAX_PACKET) continue;
                ByteBuffer output = encoder.getOutputBuffer(index);
                if (output == null) continue;
                output.position(info.offset).limit(info.offset + info.size);
                byte[] data = bufferBytes(output);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    if (parameterSets.length == 0) parameterSets = data;
                    continue;
                }
                boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                if (awaitingKeyFrame && !key) continue;
                if (key) data = prependParameterSetsIfNeeded(data, parameterSets);
                long timestamp = nextFrameTimestampUs(firstPts, info.presentationTimeUs, lastTimestampUs);
                if (closed.get() || paused) return;
                byte[] packet = CameraPreviewWire.framePacket(data, key, timestamp, sequence++);
                pendingFrames.incrementAndGet();
                sendQueue.offer(packet);
                lastTimestampUs = timestamp;
                awaitingKeyFrame = false;
                if (firstPts < 0) {
                    firstPts = info.presentationTimeUs;
                    main.removeCallbacks(startupTimeout);
                    DiagnosticLog.camera("streaming", "first encoded frame sent");
                    signal("streaming");
                }
            } finally {
                encoder.releaseOutputBuffer(index, false);
            }
        }
    }

    private static byte[] bufferBytes(ByteBuffer buffer) {
        if (buffer == null) return new byte[0];
        ByteBuffer read = buffer.duplicate();
        byte[] bytes = new byte[read.remaining()];
        read.get(bytes);
        return bytes;
    }

    private static byte[] append(byte[] first, byte[] second) {
        byte[] combined = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, combined, first.length, second.length);
        return combined;
    }

    private void signal(String phase) {
        main.post(() -> {
            if (!closed.get()) state.accept(phase);
        });
    }

    void close() { finish("closed"); }

    private void fail(Exception error) {
        if (!closed.get()) {
            DiagnosticLog.cameraError("preview_failed", error);
            Log.w("WatchSync", "Watch7 camera preview failed", error);
        }
        finish("failed");
    }

    private void finish(String phase) {
        if (!closed.compareAndSet(false, true)) return;
        main.removeCallbacks(startupTimeout);
        main.removeCallbacks(refreshSourceTask);
        sendQueue.clear();
        pendingFrames.set(0);
        closeSocket(media);
        closeSocket(control);
        Thread writer = writerThread;
        if (writer != null) writer.interrupt();
        if (worker != null) worker.post(this::releaseEncoder);
        main.post(() -> state.accept(phase));
    }

    private void releaseEncoderOnly() {
        try {
            if (encoder != null) {
                try { encoder.stop(); } catch (IllegalStateException ignored) { }
                try { encoder.release(); } catch (RuntimeException ignored) { }
                encoder = null;
            }
        } finally {
            if (encoderSurface != null) {
                encoderSurface.release();
                encoderSurface = null;
            }
        }
    }

    private void releaseEncoder() {
        try {
            releaseEncoderOnly();
        } finally {
            thread.quitSafely();
        }
    }

    boolean canCapture() { return !closed.get() && !paused; }

    private static void closeSocket(BluetoothSocket socket) {
        if (socket == null) return;
        try { socket.close(); } catch (IOException ignored) { }
    }
}
