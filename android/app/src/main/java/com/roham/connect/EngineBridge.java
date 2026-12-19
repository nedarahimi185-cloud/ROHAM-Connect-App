package com.roham.connect;

import android.content.Context;
import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import rikka.shizuku.Shizuku;

public final class EngineBridge {
    public interface Listener {
        void onDownlink(short[] samples);
        void onStatus(String mode, String detail);
    }

    private final Context context;
    private final Listener listener;
    private Process process;
    private DataOutputStream input;
    private Thread stdoutThread;
    private Thread stderrThread;
    private volatile boolean running = false;
    private final Object writeLock = new Object();

    public EngineBridge(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean start() {
        if (running) return true;
        try {
            if (!Shizuku.pingBinder()) {
                listener.onStatus("limited", "Shizuku is not running");
                return false;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                listener.onStatus("limited", "Shizuku permission is not granted");
                return false;
            }
            String apkPath = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), 0).sourceDir;
            String command = "CLASSPATH='" + apkPath + "' app_process /system/bin com.roham.connect.EngineMain";
            process = launchProcess(new String[]{"sh", "-c", command}, null, null);
            if (process == null) {
                listener.onStatus("limited", "The call audio process did not start");
                return false;
            }
            input = new DataOutputStream(process.getOutputStream());
            running = true;
            startStdout();
            startStderr();
            listener.onStatus("engine", "engine=Shizuku");
            return true;
        } catch (Exception exception) {
            AppLog.e("EngineBridge start failed", exception);
            running = false;
            listener.onStatus("limited", "Shizuku engine: " + exception.getMessage());
            return false;
        }
    }

    private Process launchProcess(String[] command, String[] env, String directory) throws Exception {
        Method method = Shizuku.class.getDeclaredMethod(
                "newProcess",
                String[].class,
                String[].class,
                String.class
        );
        method.setAccessible(true);
        return (Process) method.invoke(null, command, env, directory);
    }

    private void startStdout() {
        stdoutThread = new Thread(() -> {
            DataInputStream stream = new DataInputStream(process.getInputStream());
            try {
                while (running) {
                    byte[] lengthBytes = new byte[4];
                    stream.readFully(lengthBytes);
                    int length = FrameCodec.getIntBE(lengthBytes);
                    if (length <= 0 || length > 64 * 1024) {
                        continue;
                    }
                    byte[] pcm = new byte[length];
                    stream.readFully(pcm);
                    short[] samples = Adpcm.bytesLeToPcm16(pcm, pcm.length);
                    if (samples.length > 0) {
                        listener.onDownlink(samples);
                    }
                }
            } catch (Exception exception) {
                if (running) {
                    AppLog.d("Engine stdout ended: " + exception.getMessage());
                }
            } finally {
                running = false;
                listener.onStatus("stopped", "Engine process ended");
            }
        }, "roham-engine-out");
        stdoutThread.start();
    }

    private void startStderr() {
        stderrThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("STATUS:")) {
                        String[] parts = line.split(":", 3);
                        if (parts.length >= 2) {
                            String mode = parts[1];
                            String detail = parts.length >= 3 ? parts[2] : "";
                            listener.onStatus(mode, detail);
                        }
                    } else {
                        AppLog.d("engine: " + line);
                    }
                }
            } catch (Exception exception) {
                AppLog.d("Engine stderr ended: " + exception.getMessage());
            }
        }, "roham-engine-err");
        stderrThread.start();
    }

    public void writeUplink(short[] samples) {
        if (!running || samples == null || samples.length == 0 || input == null) return;
        byte[] pcm = Adpcm.pcm16ToBytesLe(samples);
        synchronized (writeLock) {
            try {
                input.writeInt(pcm.length);
                input.write(pcm);
                input.flush();
            } catch (IOException exception) {
                AppLog.d("Engine stdin ended: " + exception.getMessage());
                running = false;
            }
        }
    }

    public void stop() {
        running = false;
        if (input != null) {
            try {
                input.close();
            } catch (Exception ignored) {}
        }
        if (process != null) {
            try {
                process.destroy();
            } catch (Exception ignored) {}
        }
        input = null;
        process = null;
    }
}
