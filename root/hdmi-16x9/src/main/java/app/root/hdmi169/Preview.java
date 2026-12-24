package app.root.hdmi169;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

// Plays what the test display received, so the menu shows what a TV would.
final class Preview extends MediaCodec.Callback implements TestDisplay.Viewer {
    private static final long WAIT_MS = 200;
    private final BlockingQueue<Integer> free = new LinkedBlockingQueue<>();
    private final HandlerThread thread = new HandlerThread("hdmi169-preview");
    private final Surface surface;
    private MediaCodec codec;
    private boolean started;

    Preview(Surface surface, VideoMode mode) throws Exception {
        this.surface = surface;
        thread.start();
        try {
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.setCallback(this, new Handler(thread.getLooper()));
            codec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, mode.width, mode.height), surface, null, 0);
            codec.start();
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    @Override
    public synchronized void picture(byte[] data, int length, boolean key) {
        if (codec == null || !started && !key) return;
        try {
            Integer in = free.poll(WAIT_MS, TimeUnit.MILLISECONDS);
            started = in != null;
            if (!started) return;
            codec.getInputBuffer(in).put(data, 0, length);
            codec.queueInputBuffer(in, 0, length, System.nanoTime() / 1000, 0);
        } catch (RuntimeException | InterruptedException e) {
            close();
        }
    }

    @Override
    public void onInputBufferAvailable(MediaCodec from, int index) {
        free.add(index);
    }

    @Override
    public void onOutputBufferAvailable(MediaCodec from, int index, MediaCodec.BufferInfo info) {
        try {
            from.releaseOutputBuffer(index, true);
        } catch (IllegalStateException ignored) {
        }
    }

    @Override
    public void onError(MediaCodec from, MediaCodec.CodecException e) {
        close();
    }

    @Override
    public void onOutputFormatChanged(MediaCodec from, MediaFormat format) {
    }

    synchronized void close() {
        if (codec != null) codec.release();
        codec = null;
        surface.release();
        thread.quit();
    }
}
