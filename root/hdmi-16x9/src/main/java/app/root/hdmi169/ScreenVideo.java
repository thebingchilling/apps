package app.root.hdmi169;

import android.media.MediaCodec;
import android.media.MediaCodecInfo.CodecCapabilities;
import android.media.MediaCodecInfo.CodecProfileLevel;
import android.media.MediaCodecInfo.EncoderCapabilities;
import android.media.MediaFormat;
import android.os.Bundle;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.function.BiConsumer;

final class ScreenVideo implements CastSession.Video {
    private final BiConsumer<Surface, VideoMode> screen;
    private MediaCodec codec;
    private Surface surface;
    private Thread reader;
    private int bitRate;
    private volatile boolean stopped;

    ScreenVideo(BiConsumer<Surface, VideoMode> screen) {
        this.screen = screen;
    }

    @Override
    public boolean fullHd60() {
        MediaCodec encoder = null;
        try {
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            return encoder.getCodecInfo().getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).getVideoCapabilities()
                    .areSizeAndRateSupported(1920, 1080, 60);
        } catch (Exception e) {
            return false;
        } finally {
            if (encoder != null) encoder.release();
        }
    }

    @Override
    public void start(VideoMode mode, CastSession.Frames frames) throws Exception {
        MediaFormat plain = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, mode.width, mode.height);
        plain.setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface);
        bitRate = bitRate(mode);
        plain.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        plain.setInteger(MediaFormat.KEY_FRAME_RATE, mode.fps);
        plain.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        plain.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        plain.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, mode.fps);
        // A still screen gives no new pictures, and a TV takes the silence for a lost connection.
        plain.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        MediaFormat exact = new MediaFormat(plain);
        exact.setInteger(MediaFormat.KEY_BITRATE_MODE, EncoderCapabilities.BITRATE_MODE_CBR);
        exact.setInteger(MediaFormat.KEY_PRIORITY, 0);
        exact.setInteger(MediaFormat.KEY_PROFILE, mode.profile == VideoMode.PROFILE_HIGH
                ? CodecProfileLevel.AVCProfileConstrainedHigh : CodecProfileLevel.AVCProfileConstrainedBaseline);
        exact.setInteger(MediaFormat.KEY_LEVEL, mode.level == VideoMode.LEVEL_4_2 ? CodecProfileLevel.AVCLevel42
                : mode.level == VideoMode.LEVEL_4 ? CodecProfileLevel.AVCLevel4
                : mode.level == VideoMode.LEVEL_3_2 ? CodecProfileLevel.AVCLevel32 : CodecProfileLevel.AVCLevel31);
        MediaFormat baseline = new MediaFormat(plain);
        baseline.setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.AVCProfileBaseline);
        baseline.setInteger(MediaFormat.KEY_LEVEL, exact.getInteger(MediaFormat.KEY_LEVEL));
        try {
            configure(exact);
        } catch (Exception e) {
            codec.release();
            configure(baseline);
        }
        surface = codec.createInputSurface();
        codec.start();
        reader = new Thread(() -> read(frames), "hdmi169-video");
        reader.start();
        screen.accept(surface, mode);
    }

    private static int bitRate(VideoMode mode) {
        if (mode.height >= 1080) return mode.fps > 30 ? 10_000_000 : 8_000_000;
        if (mode.height >= 720) return mode.fps > 30 ? 6_000_000 : 4_000_000;
        return 2_500_000;
    }

    private void configure(MediaFormat format) throws Exception {
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
    }

    private void read(CastSession.Frames frames) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] config = new byte[0];
        try {
            while (!stopped) {
                int index = codec.dequeueOutputBuffer(info, 100_000);
                if (index < 0) continue;
                boolean setup = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                ByteBuffer buffer = codec.getOutputBuffer(index);
                buffer.position(info.offset).limit(info.offset + info.size);
                int before = key && !setup ? config.length : 0;
                byte[] data = new byte[before + info.size];
                System.arraycopy(config, 0, data, 0, before);
                buffer.get(data, before, info.size);
                codec.releaseOutputBuffer(index, false);
                if (setup) {
                    config = data;
                } else if (info.size > 0) {
                    frames.frame(data, info.presentationTimeUs, key);
                }
            }
        } catch (Throwable ignored) {
            // The session notices that the pictures stopped, and ends.
            frames.frame(null, 0, false);
        }
    }

    @Override
    public void keyFrame() {
        set(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
    }

    @Override
    public void quality(int percent) {
        set(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitRate / 100 * percent);
    }

    private void set(String parameter, int value) {
        Bundle now = new Bundle();
        now.putInt(parameter, value);
        try {
            codec.setParameters(now);
        } catch (IllegalStateException ignored) {
        }
    }

    @Override
    public void stop() {
        stopped = true;
        screen.accept(null, null);
        try {
            if (reader != null) reader.join(1_000);
        } catch (InterruptedException ignored) {
        }
        try {
            if (codec != null) codec.release();
        } finally {
            if (surface != null) surface.release();
        }
    }
}
