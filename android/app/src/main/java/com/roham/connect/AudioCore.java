package com.roham.connect;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Process;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public final class AudioCore {
    public interface Listener {
        void onDownlink(short[] samples);
        void onStatus(String mode, String detail);
    }

    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_SAMPLES = 480;
    private static final String FAKE_ADDRESS = "roham";
    private static final String FAKE_NAME = "ROHAM";

    private final boolean privileged;
    private final Listener listener;
    private final LinkedBlockingQueue<short[]> uplink = new LinkedBlockingQueue<>(48);

    private volatile boolean running = false;
    private volatile boolean muted = false;
    private volatile AudioRecord recorder;
    private volatile AudioTrack track;
    private volatile String sourceName = "none";
    private Thread captureThread;
    private Thread injectThread;
    private boolean fakeConnected = false;
    private boolean bgsOn = false;

    public AudioCore(boolean privileged, Listener listener) {
        this.privileged = privileged;
        this.listener = listener;
    }

    public boolean start() {
        if (running) return true;
        running = true;
        muted = false;
        listener.onStatus("starting", privileged ? "Privileged call audio" : "Built-in call audio");
        if (privileged) {
            enableBgs();
        }
        startInjectThread();
        startCaptureThread();
        return true;
    }

    public void writeUplink(short[] samples) {
        if (!running || samples == null || samples.length == 0) return;
        if (!uplink.offer(samples)) {
            uplink.poll();
            uplink.offer(samples);
        }
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public void stop() {
        if (!running) return;
        running = false;
        AudioRecord record = recorder;
        if (record != null) {
            try {
                record.stop();
            } catch (Exception ignored) {}
        }
        AudioTrack output = track;
        if (output != null) {
            try {
                output.stop();
            } catch (Exception ignored) {}
        }
        if (captureThread != null) {
            captureThread.interrupt();
        }
        if (injectThread != null) {
            injectThread.interrupt();
        }
        try {
            if (captureThread != null) captureThread.join(700);
            if (injectThread != null) injectThread.join(500);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        releaseRecorder();
        releaseTrack();
        if (privileged) {
            disableBgs();
        }
        sourceName = "none";
        listener.onStatus("stopped", "");
    }

    private void startCaptureThread() {
        captureThread = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            List<Integer> candidates = sourceCandidates();
            AudioRecord active = null;
            int activeSource = -1;
            while (running && active == null && !candidates.isEmpty()) {
                int source = candidates.remove(0);
                AudioRecord candidate = createRecorder(source);
                if (candidate != null) {
                    active = candidate;
                    activeSource = source;
                }
            }
            if (active == null) {
                listener.onStatus("limited", "No voice call capture source");
                return;
            }
            recorder = active;
            sourceName = sourceLabel(activeSource);
            listener.onStatus(privileged ? "engine" : "direct", "capture=" + sourceName);
            short[] buffer = new short[FRAME_SAMPLES];
            int silentFrames = 0;
            while (running) {
                int read;
                try {
                    read = active.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
                } catch (Exception exception) {
                    AppLog.e("AudioRecord read failed", exception);
                    break;
                }
                if (read < 0) {
                    break;
                }
                if (read == 0) {
                    continue;
                }
                short[] frame = new short[FRAME_SAMPLES];
                System.arraycopy(buffer, 0, frame, 0, Math.min(read, FRAME_SAMPLES));
                boolean silent = true;
                for (int index = 0; index < read; index++) {
                    if (frame[index] != 0) {
                        silent = false;
                        break;
                    }
                }
                if (silent) {
                    silentFrames++;
                } else {
                    silentFrames = 0;
                    listener.onStatus(privileged ? "engine" : "direct", "capture=" + sourceName);
                }
                if (silentFrames > 120 && !candidates.isEmpty()) {
                    break;
                }
                if (muted) {
                    frame = new short[FRAME_SAMPLES];
                }
                listener.onDownlink(frame);
            }
            if (recorder == active) {
                recorder = null;
            }
            safeRelease(active);
            if (running && !candidates.isEmpty()) {
                startCaptureThread();
            } else if (running && silentFrames > 120) {
                listener.onStatus("limited", "No audible call downlink on " + sourceName);
            }
        }, "roham-capture");
        captureThread.start();
    }

    private void startInjectThread() {
        injectThread = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            AudioTrack output = createTrack();
            if (output == null) {
                listener.onStatus("limited", "No call audio injection track");
                return;
            }
            track = output;
            try {
                output.play();
            } catch (Exception exception) {
                AppLog.e("AudioTrack play failed", exception);
                releaseTrack();
                listener.onStatus("limited", "Call audio injection could not start");
                return;
            }
            while (running) {
                short[] samples;
                try {
                    samples = uplink.poll(30, TimeUnit.MILLISECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    break;
                }
                if (samples == null) {
                    samples = new short[FRAME_SAMPLES];
                }
                if (muted) {
                    samples = new short[FRAME_SAMPLES];
                }
                try {
                    output.write(samples, 0, samples.length, AudioTrack.WRITE_BLOCKING);
                } catch (Exception exception) {
                    AppLog.e("AudioTrack write failed", exception);
                    break;
                }
            }
            if (track == output) {
                track = null;
            }
            safeRelease(output);
        }, "roham-inject");
        injectThread.start();
    }

    private List<Integer> sourceCandidates() {
        Set<Integer> set = new LinkedHashSet<>();
        int captureVoiceCall = reflectedAudioSource("CAPTURE_VOICE_CALL");
        int captureDownlink = reflectedAudioSource("CAPTURE_DOWNLINK");
        if (privileged) {
            addSource(set, captureVoiceCall);
            addSource(set, captureDownlink);
            addSource(set, MediaRecorder.AudioSource.VOICE_DOWNLINK);
            addSource(set, MediaRecorder.AudioSource.VOICE_CALL);
            addSource(set, MediaRecorder.AudioSource.VOICE_COMMUNICATION);
            addSource(set, MediaRecorder.AudioSource.MIC);
        } else {
            addSource(set, MediaRecorder.AudioSource.VOICE_CALL);
            addSource(set, MediaRecorder.AudioSource.VOICE_DOWNLINK);
            addSource(set, MediaRecorder.AudioSource.VOICE_COMMUNICATION);
            addSource(set, MediaRecorder.AudioSource.MIC);
        }
        return new ArrayList<>(set);
    }

    private void addSource(Set<Integer> set, int source) {
        if (source > 0) set.add(source);
    }

    private int reflectedAudioSource(String name) {
        try {
            Field field = MediaRecorder.AudioSource.class.getField(name);
            return field.getInt(null);
        } catch (Exception ignored) {
            return -1;
        }
    }

    private String sourceLabel(int source) {
        int captureVoiceCall = reflectedAudioSource("CAPTURE_VOICE_CALL");
        int captureDownlink = reflectedAudioSource("CAPTURE_DOWNLINK");
        if (source == captureVoiceCall && captureVoiceCall > 0) return "CAPTURE_VOICE_CALL";
        if (source == captureDownlink && captureDownlink > 0) return "CAPTURE_DOWNLINK";
        if (source == MediaRecorder.AudioSource.VOICE_DOWNLINK) return "VOICE_DOWNLINK";
        if (source == MediaRecorder.AudioSource.VOICE_CALL) return "VOICE_CALL";
        if (source == MediaRecorder.AudioSource.VOICE_COMMUNICATION) return "VOICE_COMMUNICATION";
        if (source == MediaRecorder.AudioSource.MIC) return "MIC";
        if (source == MediaRecorder.AudioSource.VOICE_RECOGNITION) return "VOICE_RECOGNITION";
        return "source-" + source;
    }

    private AudioRecord createRecorder(int source) {
        AudioRecord record = null;
        try {
            int minimum = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
            );
            if (minimum <= 0) minimum = 4096;
            int bufferSize = Math.max(minimum, FRAME_SAMPLES * 2 * 6);
            record = new AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
            );
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                safeRelease(record);
                return null;
            }
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                safeRelease(record);
                return null;
            }
            return record;
        } catch (Exception exception) {
            safeRelease(record);
            return null;
        }
    }

    private AudioTrack createTrack() {
        int callAssistant = reflectedUsage("USAGE_CALL_ASSISTANT");
        if (privileged && callAssistant > 0) {
            AudioTrack first = createTrack(callAssistant);
            if (first != null) return first;
        }
        AudioTrack second = createTrack(AudioAttributes.USAGE_VOICE_COMMUNICATION);
        if (second != null) return second;
        return createTrack(AudioAttributes.USAGE_MEDIA);
    }

    private int reflectedUsage(String name) {
        try {
            Field field = AudioAttributes.class.getField(name);
            return field.getInt(null);
        } catch (Exception ignored) {
            return -1;
        }
    }

    private AudioTrack createTrack(int usage) {
        AudioTrack output = null;
        try {
            int minimum = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
            );
            if (minimum <= 0) minimum = 4096;
            int bufferSize = Math.max(minimum, FRAME_SAMPLES * 2 * 6);
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            output = new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            if (output.getState() != AudioTrack.STATE_INITIALIZED) {
                safeRelease(output);
                return null;
            }
            return output;
        } catch (Exception exception) {
            safeRelease(output);
            return null;
        }
    }

    private void safeRelease(AudioRecord record) {
        if (record == null) return;
        try {
            record.release();
        } catch (Exception ignored) {}
    }

    private void safeRelease(AudioTrack output) {
        if (output == null) return;
        try {
            output.release();
        } catch (Exception ignored) {}
    }

    private void releaseRecorder() {
        AudioRecord current = recorder;
        recorder = null;
        safeRelease(current);
    }

    private void releaseTrack() {
        AudioTrack current = track;
        track = null;
        safeRelease(current);
    }

    private void enableBgs() {
        try {
            connectFakeHeadphone(true);
            setAudioParameters("BGS_ON");
            setAudioParameters("Set_BGS=1");
            setAudioParameters("BGS=1");
            setAudioParameters("Set_BGS_UL_Mute=0;Set_BGS_DL_Mute=1");
            bgsOn = true;
        } catch (Exception exception) {
            AppLog.e("MediaTek call audio route failed", exception);
        }
    }

    private void disableBgs() {
        try {
            setAudioParameters("Set_BGS_UL_Mute=1;Set_BGS_DL_Mute=1");
            setAudioParameters("BGS_OFF");
            setAudioParameters("Set_BGS=0");
            setAudioParameters("BGS=0");
        } catch (Exception exception) {
            AppLog.e("MediaTek call audio restore failed", exception);
        }
        try {
            connectFakeHeadphone(false);
        } catch (Exception exception) {
            AppLog.e("Fake headphone restore failed", exception);
        }
        bgsOn = false;
    }

    private void setAudioParameters(String values) {
        try {
            Class<?> audioSystem = Class.forName("android.media.AudioSystem");
            Method method = audioSystem.getMethod("setParameters", String.class);
            method.invoke(null, values);
        } catch (Exception exception) {
            AppLog.e("AudioSystem.setParameters failed: " + values, exception);
        }
    }

    private void connectFakeHeadphone(boolean connected) {
        try {
            Class<?> audioSystem = Class.forName("android.media.AudioSystem");
            Method target = null;
            for (Method method : audioSystem.getMethods()) {
                if (!method.getName().equals("setDeviceConnectionState")) continue;
                Class<?>[] parameters = method.getParameterTypes();
                if (parameters.length == 4 &&
                        parameters[0] == int.class &&
                        parameters[1] == int.class &&
                        parameters[2] == String.class &&
                        parameters[3] == String.class) {
                    target = method;
                    break;
                }
            }
            if (target == null) {
                return;
            }
            int state = connected ? 1 : 0;
            int type = AudioDeviceInfo.TYPE_WIRED_HEADSET;
            target.invoke(null, type, state, FAKE_ADDRESS, FAKE_NAME);
            fakeConnected = connected;
        } catch (Exception exception) {
            AppLog.e("Fake headphone connection failed", exception);
        }
    }
}
