package app.root.hdmi169;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Arrays;

import io.github.libxposed.api.XposedModule;

// Takes what apps play off the phone's speaker and gives it to the display. Ringtones, alarms and calls stay on the phone.
final class ScreenSound implements CastSession.Sound {
    private static final String TAG = "HdmiAspect";
    private static final String POLICY = "android.media.audiopolicy.";
    private static final int RATE = 48_000;
    private static final int UNITS = 6;
    private static final int HEADER = 4;
    private static final int PIECE = UNITS * 80 * 4;
    private static final int MATCH_USAGE = 1;
    private static final int MATCH_UID = 4;
    private static final int LOOP_BACK = 2;
    private static final int NOTHING = -1;
    private static final int QUIET_PIECES = 1_000;
    private static final long DRIFT_US = 40_000;

    private final XposedModule module;
    private final Context context;
    private final AudioManager audio;
    private CastSession.Samples samples;
    private Object policy;
    private AudioRecord record;
    private volatile AudioTrack speaker;
    private volatile int only;
    private int taken = NOTHING;
    private boolean apart;
    private volatile boolean ended;

    ScreenSound(XposedModule module, Context context) {
        this.module = module;
        this.context = context;
        audio = context.getSystemService(AudioManager.class);
    }

    @Override
    public synchronized void start(CastSession.Samples to) {
        samples = to;
        retake();
    }

    // Only this app's sound; 0 for everything. Android's audio service can be slow, and this is System UI's main thread.
    void only(int uid) {
        only = uid;
        new Thread(this::retake, "hdmi169-retake").start();
    }

    private synchronized void retake() {
        int wanted = apart && !onTv() ? NOTHING : only;
        if (samples == null || taken == wanted) return;
        give();
        taken = wanted;
        if (wanted != NOTHING) take(wanted);
    }

    // For a display Android plays to by itself: this app's sound stays on it (0 for none), the rest goes to the phone.
    void keepOffTv(int uid) {
        only = uid;
        apart = true;
        audio.registerAudioDeviceCallback(devices, null);
        new Thread(() -> {
            try {
                synchronized (this) {
                    if (ended) return;
                    aloud();
                    AudioTrack track = speaker;
                    track.setStartThresholdInFrames(PIECE);
                    track.setPreferredDevice(output(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER));
                    start((unit, time) -> play(unit, HEADER));
                }
            } catch (Throwable t) {
                module.log(Log.ERROR, TAG, "all sound stays on the display", t);
            }
        }, "hdmi169-apart").start();
    }

    void endKeepOffTv() {
        ended = true;
        audio.unregisterAudioDeviceCallback(devices);
        new Thread(this::stop, "hdmi169-together").start();
    }

    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            only(only);
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            only(only);
        }
    };

    // With headphones on, Android plays everything there, and nothing has to move.
    private boolean onTv() {
        return output(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC) != null
                && output(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID) == null;
    }

    private AudioDeviceInfo output(int... types) {
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            for (int type : types) if (device.getType() == type) return device;
        }
        return null;
    }

    private void take(int uid) {
        try {
            Class<?> rules = Class.forName(POLICY + "AudioMixingRule$Builder");
            Object rule = rules.getConstructor().newInstance();
            Method add = rules.getMethod("addMixRule", int.class, Object.class);
            for (int usage : new int[] {AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN}) {
                add.invoke(rule, MATCH_USAGE, new AudioAttributes.Builder().setUsage(usage).build());
            }
            Method leave = rules.getMethod("excludeMixRule", int.class, Object.class);
            if (uid != 0 && !apart) add.invoke(rule, MATCH_UID, uid);
            else leave.invoke(rule, MATCH_UID, Process.myUid());
            if (uid != 0 && apart) leave.invoke(rule, MATCH_UID, uid);
            Class<?> mixes = Class.forName(POLICY + "AudioMix$Builder");
            Object builder = mixes.getConstructor(Class.forName(POLICY + "AudioMixingRule")).newInstance(rules.getMethod("build").invoke(rule));
            mixes.getMethod("setFormat", AudioFormat.class).invoke(builder, new AudioFormat.Builder().setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build());
            mixes.getMethod("setRouteFlags", int.class).invoke(builder, LOOP_BACK);
            Object mix = mixes.getMethod("build").invoke(builder);
            Class<?> policies = Class.forName(POLICY + "AudioPolicy$Builder");
            Object made = policies.getConstructor(Context.class).newInstance(context);
            policies.getMethod("addMix", mix.getClass()).invoke(made, mix);
            policies.getMethod("setLooper", Looper.class).invoke(made, Looper.getMainLooper());
            Object ready = policies.getMethod("build").invoke(made);
            int result = (int) AudioManager.class.getMethod("registerAudioPolicy", ready.getClass()).invoke(audio, ready);
            if (result != 0) throw new IllegalStateException("audio policy refused: " + result);
            policy = ready;
            record = (AudioRecord) ready.getClass().getMethod("createAudioRecordSink", mix.getClass()).invoke(ready, mix);
            record.startRecording();
            AudioRecord from = record;
            CastSession.Samples to = samples;
            new Thread(() -> read(from, to), "hdmi169-sound").start();
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "no sound on the display; it stays on the phone", t);
            give();
        }
    }

    private void read(AudioRecord from, CastSession.Samples to) {
        short[] piece = new short[PIECE / 2];
        short[] silence = new short[PIECE / 2];
        long next = 0;
        int quiet = 0;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            while (from.read(piece, 0, piece.length) == piece.length) {
                long began = (System.nanoTime() - PIECE / 4 * 1_000_000_000L / RATE) / 1000;
                // A steady clock: reads come in bursts, the sound didn't.
                if (Math.abs(began - next) > DRIFT_US) next = began;
                byte[] unit = new byte[HEADER + PIECE];
                unit[0] = (byte) 0xa0;
                unit[1] = UNITS;
                unit[3] = 2 << 3 | 1;
                ByteBuffer.wrap(unit, HEADER, PIECE).asShortBuffer().put(piece);
                quiet = Arrays.equals(piece, silence) ? quiet + 1 : 0;
                if (quiet < QUIET_PIECES) to.samples(unit, next);
                next += PIECE / 4 * 1_000_000L / RATE;
            }
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "sound stopped", t);
        }
        stopped(from);
    }

    private synchronized void stopped(AudioRecord from) {
        if (record != from) return;
        module.log(Log.WARN, TAG, "sound went back to the phone");
        give();
    }

    private void give() {
        AudioRecord old = record;
        record = null;
        Object registered = policy;
        policy = null;
        try {
            if (old != null) old.stop();
        } catch (RuntimeException ignored) {
        }
        try {
            if (registered != null) {
                AudioManager.class.getMethod("unregisterAudioPolicy", registered.getClass()).invoke(audio, registered);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            module.log(Log.ERROR, TAG, "sound not given back to the phone", e);
        }
        if (old != null) old.release();
    }

    @Override
    public synchronized void stop() {
        samples = null;
        give();
        AudioTrack track = speaker;
        speaker = null;
        if (track != null) track.release();
    }

    // The test display has no speaker of its own, so the phone's plays what arrived.
    synchronized void aloud() {
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(PIECE * 12).build();
        track.play();
        speaker = track;
    }

    // On the test display's receiving thread, so it never waits for the lock.
    void play(byte[] pcm) {
        play(pcm, 0);
    }

    private void play(byte[] pcm, int from) {
        AudioTrack track = speaker;
        if (track == null) return;
        short[] piece = new short[(pcm.length - from) / 2];
        ByteBuffer.wrap(pcm, from, pcm.length - from).asShortBuffer().get(piece);
        track.write(piece, 0, piece.length, AudioTrack.WRITE_NON_BLOCKING);
    }
}
