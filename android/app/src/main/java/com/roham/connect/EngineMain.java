package com.roham.connect;

import android.os.Process;

import java.io.DataInputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

public final class EngineMain {
    private EngineMain() {}

    public static void main(String[] args) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        FileOutputStream stdout = new FileOutputStream(FileDescriptor.out);
        DataInputStream stdin = new DataInputStream(new FileInputStream(FileDescriptor.in));
        final Object writeLock = new Object();

        AudioCore core = new AudioCore(true, new AudioCore.Listener() {
            @Override
            public void onDownlink(short[] samples) {
                byte[] pcm = Adpcm.pcm16ToBytesLe(samples);
                byte[] header = FrameCodec.intToBE(pcm.length);
                synchronized (writeLock) {
                    try {
                        stdout.write(header);
                        stdout.write(pcm);
                        stdout.flush();
                    } catch (IOException exception) {
                        AppLog.e("Engine stdout failed", exception);
                    }
                }
            }

            @Override
            public void onStatus(String mode, String detail) {
                String safeDetail = detail == null ? "" : detail.replace('\n', ' ').replace('\r', ' ');
                System.err.println("STATUS:" + mode + ":" + safeDetail);
                System.err.flush();
            }
        });

        core.start();
        Runtime.getRuntime().addShutdownHook(new Thread(core::stop));
        try {
            while (true) {
                byte[] lengthBytes = new byte[4];
                stdin.readFully(lengthBytes);
                int length = FrameCodec.getIntBE(lengthBytes);
                if (length <= 0 || length > 64 * 1024) {
                    continue;
                }
                byte[] pcm = new byte[length];
                stdin.readFully(pcm);
                short[] samples = Adpcm.bytesLeToPcm16(pcm, pcm.length);
                if (samples.length > 0) {
                    core.writeUplink(samples);
                }
            }
        } catch (Exception exception) {
            AppLog.d("Engine input closed: " + exception.getMessage());
        } finally {
            core.stop();
        }
    }
}
