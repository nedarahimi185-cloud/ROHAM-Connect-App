package com.roham.connect;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class BleServer {
    public static final UUID SERVICE_UUID = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C01");
    public static final UUID CONTROL_NOTIFY = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C02");
    public static final UUID CONTROL_WRITE = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C03");
    public static final UUID DATA_NOTIFY = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C04");
    public static final UUID DATA_WRITE = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C05");
    public static final UUID AUDIO_NOTIFY = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C06");
    public static final UUID AUDIO_WRITE = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C07");
    public static final UUID PSM_UUID = UUID.fromString("8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C08");
    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB");

    public static final int CHANNEL_CONTROL = 0;
    public static final int CHANNEL_DATA = 1;
    public static final int CHANNEL_AUDIO = 2;

    public interface Listener {
        void onFrame(int channel, byte[] payload);
        void onConnected(String name);
        void onDisconnected();
        void onL2cap(boolean ready);
        void onPsm(int psm);
        void onError(String message);
    }

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final FrameCodec.Fragmenter controlFragmenter = new FrameCodec.Fragmenter();
    private final FrameCodec.Fragmenter dataFragmenter = new FrameCodec.Fragmenter();
    private final FrameCodec.Fragmenter audioFragmenter = new FrameCodec.Fragmenter();
    private final FrameCodec.Reassembler controlReassembler = new FrameCodec.Reassembler();
    private final FrameCodec.Reassembler dataReassembler = new FrameCodec.Reassembler();
    private final FrameCodec.Reassembler audioReassembler = new FrameCodec.Reassembler();
    private final PriorityBlockingQueue<NotifyJob> notifyQueue = new PriorityBlockingQueue<>();
    private final AtomicLong notifySequence = new AtomicLong();
    private final AtomicReference<CountDownLatch> notificationLatch = new AtomicReference<>();

    private BluetoothManager manager;
    private BluetoothAdapter adapter;
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattService service;
    private BluetoothGattCharacteristic controlNotifyCharacteristic;
    private BluetoothGattCharacteristic dataNotifyCharacteristic;
    private BluetoothGattCharacteristic audioNotifyCharacteristic;
    private BluetoothDevice device;
    private Thread notifyThread;
    private Thread l2capAcceptThread;
    private Thread l2capReadThread;
    private BluetoothServerSocket l2capServer;
    private BluetoothSocket l2capSocket;
    private InputStream l2capInput;
    private OutputStream l2capOutput;
    private volatile boolean running = false;
    private volatile boolean l2capReady = false;
    private volatile int mtu = 23;
    private volatile int psm = 0;
    private String bleName = "ROHAM";
    private boolean advertising = false;

    public BleServer(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean start() {
        if (running) return true;
        manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) {
            listener.onError("Bluetooth is not available");
            return false;
        }
        if (!adapter.isEnabled()) {
            try {
                adapter.enable();
            } catch (Exception exception) {
                AppLog.e("Bluetooth enable failed", exception);
            }
            if (!adapter.isEnabled()) {
                listener.onError("Bluetooth is off");
                return false;
            }
        }
        running = true;
        bleName = buildBleName();
        startL2capServer();
        server = manager.openGattServer(context, gattCallback);
        if (server == null) {
            listener.onError("The Bluetooth service could not start");
            running = false;
            return false;
        }
        service = buildService();
        server.addService(service);
        startNotifyThread();
        return true;
    }

    public void stop() {
        running = false;
        stopAdvertising();
        closeL2cap();
        if (l2capServer != null) {
            try {
                l2capServer.close();
            } catch (Exception ignored) {}
            l2capServer = null;
        }
        if (notifyThread != null) {
            notifyThread.interrupt();
            notifyThread = null;
        }
        if (server != null) {
            try {
                server.close();
            } catch (Exception ignored) {}
            server = null;
        }
        device = null;
        service = null;
    }

    public String getBleName() {
        return bleName;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isConnected() {
        return device != null;
    }

    public int getMtu() {
        return mtu;
    }

    public boolean isL2capReady() {
        return l2capReady;
    }

    public int getPsm() {
        return psm;
    }

    private String buildBleName() {
        String id = AppPrefs.getDeviceId(context).replaceAll("[^A-Za-z0-9]", "");
        String suffix = id.length() >= 4 ? id.substring(id.length() - 4) : "0000";
        return "ROHAM-" + suffix.toUpperCase();
    }

    private BluetoothGattService buildService() {
        BluetoothGattService gattService = new BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        controlNotifyCharacteristic = notifyCharacteristic(CONTROL_NOTIFY);
        dataNotifyCharacteristic = notifyCharacteristic(DATA_NOTIFY);
        audioNotifyCharacteristic = notifyCharacteristic(AUDIO_NOTIFY);
        gattService.addCharacteristic(controlNotifyCharacteristic);
        gattService.addCharacteristic(writeCharacteristic(CONTROL_WRITE));
        gattService.addCharacteristic(dataNotifyCharacteristic);
        gattService.addCharacteristic(writeCharacteristic(DATA_WRITE));
        gattService.addCharacteristic(audioNotifyCharacteristic);
        gattService.addCharacteristic(writeCharacteristic(AUDIO_WRITE));

        BluetoothGattCharacteristic psmCharacteristic = new BluetoothGattCharacteristic(
                PSM_UUID,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
        );
        psmCharacteristic.setValue(new byte[]{(byte) (psm & 0xFF), (byte) ((psm >> 8) & 0xFF)});
        gattService.addCharacteristic(psmCharacteristic);
        return gattService;
    }

    private BluetoothGattCharacteristic notifyCharacteristic(UUID uuid) {
        BluetoothGattCharacteristic characteristic = new BluetoothGattCharacteristic(
                uuid,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ
        );
        BluetoothGattDescriptor descriptor = new BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE
        );
        descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        characteristic.addDescriptor(descriptor);
        return characteristic;
    }

    private BluetoothGattCharacteristic writeCharacteristic(UUID uuid) {
        return new BluetoothGattCharacteristic(
                uuid,
                BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
        );
    }

    private void startAdvertising() {
        if (!running || adapter == null || advertiser != null) return;
        advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) {
            listener.onError("Bluetooth LE advertising is not available");
            return;
        }
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true)
                .setTimeout(0)
                .build();
        AdvertiseData data = new AdvertiseData.Builder()
                .addServiceUuid(new ParcelUuid(SERVICE_UUID))
                .addManufacturerData(0x524F, new byte[]{0x01})
                .setIncludeTxPowerLevel(false)
                .setIncludeDeviceName(false)
                .build();
        AdvertiseData response = new AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .build();
        try {
            advertiser.startAdvertising(settings, data, response, advertiseCallback);
        } catch (Exception exception) {
            AppLog.e("Advertising failed", exception);
            advertiser = null;
            listener.onError("Bluetooth advertising could not start");
        }
    }

    private void stopAdvertising() {
        if (advertiser != null) {
            try {
                advertiser.stopAdvertising(advertiseCallback);
            } catch (Exception ignored) {}
            advertiser = null;
        }
        advertising = false;
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            advertising = true;
        }

        @Override
        public void onStartFailure(int errorCode) {
            advertising = false;
            AppLog.e("Advertising failed with code " + errorCode);
            if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE) {
                advertiser = null;
                try {
                    advertiser = adapter.getBluetoothLeAdvertiser();
                    AdvertiseSettings settings = new AdvertiseSettings.Builder()
                            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                            .setConnectable(true)
                            .setTimeout(0)
                            .build();
                    AdvertiseData data = new AdvertiseData.Builder()
                            .addServiceUuid(new ParcelUuid(SERVICE_UUID))
                            .setIncludeDeviceName(false)
                            .build();
                    AdvertiseData response = new AdvertiseData.Builder()
                            .setIncludeDeviceName(true)
                            .build();
                    advertiser.startAdvertising(settings, data, response, this);
                } catch (Exception exception) {
                    AppLog.e("Advertising fallback failed", exception);
                }
            } else if (errorCode != ADVERTISE_FAILED_ALREADY_STARTED) {
                listener.onError("Bluetooth advertising failed");
            }
        }
    };

    private final BluetoothGattServerCallback gattCallback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (service != null && service.getUuid().equals(SERVICE_UUID)) {
                    startAdvertising();
                }
            } else {
                listener.onError("The Bluetooth service could not be added");
            }
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice newDevice, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                device = newDevice;
                mtu = 23;
                controlReassembler.reset();
                dataReassembler.reset();
                audioReassembler.reset();
                stopAdvertising();
                listener.onConnected(newDevice.getName() == null ? bleName : newDevice.getName());
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                device = null;
                closeL2cap();
                listener.onDisconnected();
                startAdvertising();
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice newDevice, int newMtu) {
            mtu = Math.max(23, newMtu);
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice newDevice, int requestId, int offset, BluetoothGattCharacteristic characteristic) {
            byte[] value = new byte[]{0, 0};
            if (characteristic.getUuid().equals(PSM_UUID)) {
                value = new byte[]{(byte) (psm & 0xFF), (byte) ((psm >> 8) & 0xFF)};
            }
            if (offset > value.length) {
                server.sendResponse(newDevice, requestId, BluetoothGatt.GATT_SUCCESS, offset, new byte[0]);
            } else {
                int length = value.length - offset;
                byte[] response = new byte[length];
                System.arraycopy(value, offset, response, 0, length);
                server.sendResponse(newDevice, requestId, BluetoothGatt.GATT_SUCCESS, offset, response);
            }
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice newDevice, int requestId, BluetoothGattCharacteristic characteristic,
                                                 boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            if (responseNeeded) {
                server.sendResponse(newDevice, requestId, BluetoothGatt.GATT_SUCCESS, offset, value);
            }
            if (value == null) return;
            UUID uuid = characteristic.getUuid();
            byte[] complete = null;
            int channel = -1;
            if (uuid.equals(CONTROL_WRITE)) {
                complete = controlReassembler.add(value);
                channel = CHANNEL_CONTROL;
            } else if (uuid.equals(DATA_WRITE)) {
                complete = dataReassembler.add(value);
                channel = CHANNEL_DATA;
            } else if (uuid.equals(AUDIO_WRITE)) {
                complete = audioReassembler.add(value);
                if (complete != null && complete.length > 0 && complete[0] == 0x02) {
                    byte[] stripped = new byte[complete.length - 1];
                    System.arraycopy(complete, 1, stripped, 0, stripped.length);
                    complete = stripped;
                }
                channel = CHANNEL_AUDIO;
            }
            if (complete != null) {
                int finalChannel = channel;
                byte[] finalPayload = complete;
                mainHandler.post(() -> listener.onFrame(finalChannel, finalPayload));
            }
        }

        @Override
        public void onDescriptorWriteRequest(BluetoothDevice newDevice, int requestId, BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            if (responseNeeded) {
                server.sendResponse(newDevice, requestId, BluetoothGatt.GATT_SUCCESS, offset, value);
            }
        }

        @Override
        public void onNotificationSent(BluetoothDevice newDevice, int status) {
            CountDownLatch latch = notificationLatch.getAndSet(null);
            if (latch != null) {
                latch.countDown();
            }
        }
    };

    public boolean sendControl(byte[] envelope) {
        return sendFramed(controlNotifyCharacteristic, envelope, 0, controlFragmenter);
    }

    public boolean sendData(byte[] envelope) {
        return sendFramed(dataNotifyCharacteristic, envelope, 2, dataFragmenter);
    }

    public boolean sendAudio(byte[] sealed) {
        if (l2capReady) {
            return sendL2cap(sealed);
        }
        byte[] envelope = new byte[1 + sealed.length];
        envelope[0] = 0x02;
        System.arraycopy(sealed, 0, envelope, 1, sealed.length);
        return sendFramed(audioNotifyCharacteristic, envelope, 1, audioFragmenter);
    }

    private boolean sendFramed(BluetoothGattCharacteristic characteristic, byte[] payload, int priority, FrameCodec.Fragmenter fragmenter) {
        if (device == null || server == null || characteristic == null || payload == null) {
            return false;
        }
        int chunkSize = Math.max(8, mtu - 3 - 4);
        List<byte[]> fragments = fragmenter.fragments(payload, chunkSize);
        for (byte[] chunk : fragments) {
            notifyQueue.offer(new NotifyJob(characteristic, chunk, priority, notifySequence.incrementAndGet()));
        }
        return true;
    }

    private void startNotifyThread() {
        notifyThread = new Thread(() -> {
            while (running) {
                NotifyJob job;
                try {
                    job = notifyQueue.take();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    break;
                }
                BluetoothDevice current = device;
                if (current == null || server == null) {
                    continue;
                }
                CountDownLatch latch = new CountDownLatch(1);
                notificationLatch.set(latch);
                try {
                    job.characteristic.setValue(job.data);
                    server.notifyCharacteristicChanged(current, job.characteristic, false);
                } catch (Exception exception) {
                    AppLog.e("Bluetooth notify failed", exception);
                    notificationLatch.set(null);
                    continue;
                }
                try {
                    latch.await(65, TimeUnit.MILLISECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "roham-notify");
        notifyThread.start();
    }

    private void startL2capServer() {
        try {
            l2capServer = adapter.listenUsingInsecureL2capChannel();
            if (l2capServer == null) {
                psm = 0;
                listener.onPsm(0);
                return;
            }
            psm = l2capServer.getPsm();
            listener.onPsm(psm);
            l2capAcceptThread = new Thread(() -> {
                while (running) {
                    BluetoothSocket socket;
                    try {
                        socket = l2capServer.accept();
                    } catch (Exception exception) {
                        if (running) {
                            AppLog.d("L2CAP accept ended: " + exception.getMessage());
                        }
                        break;
                    }
                    if (socket == null) continue;
                    closeL2capSocketOnly();
                    l2capSocket = socket;
                    try {
                        l2capInput = socket.getInputStream();
                        l2capOutput = socket.getOutputStream();
                        l2capReady = true;
                        listener.onL2cap(true);
                        readL2capLoop();
                    } catch (Exception exception) {
                        AppLog.e("L2CAP stream failed", exception);
                    } finally {
                        l2capReady = false;
                        listener.onL2cap(false);
                        closeL2capSocketOnly();
                    }
                }
            }, "roham-l2cap-accept");
            l2capAcceptThread.start();
        } catch (Exception exception) {
            psm = 0;
            AppLog.e("L2CAP server failed", exception);
            listener.onPsm(0);
        }
    }

    private void readL2capLoop() throws Exception {
        InputStream input = l2capInput;
        if (input == null) return;
        while (running && l2capReady) {
            byte[] header = readExactly(input, 4);
            if (header == null) break;
            int length = FrameCodec.getIntBE(header);
            if (length <= 0 || length > 64 * 1024) continue;
            byte[] sealed = readExactly(input, length);
            if (sealed == null) break;
            mainHandler.post(() -> listener.onFrame(CHANNEL_AUDIO, sealed));
        }
    }

    private byte[] readExactly(InputStream input, int count) throws Exception {
        byte[] result = new byte[count];
        int offset = 0;
        while (offset < count) {
            int read = input.read(result, offset, count - offset);
            if (read <= 0) return null;
            offset += read;
        }
        return result;
    }

    private boolean sendL2cap(byte[] sealed) {
        OutputStream output = l2capOutput;
        if (!l2capReady || output == null || sealed == null) return false;
        synchronized (this) {
            try {
                output.write(FrameCodec.intToBE(sealed.length));
                output.write(sealed);
                output.flush();
                return true;
            } catch (Exception exception) {
                AppLog.e("L2CAP write failed", exception);
                l2capReady = false;
                listener.onL2cap(false);
                closeL2capSocketOnly();
                return false;
            }
        }
    }

    private void closeL2capSocketOnly() {
        try {
            if (l2capInput != null) l2capInput.close();
        } catch (Exception ignored) {}
        try {
            if (l2capOutput != null) l2capOutput.close();
        } catch (Exception ignored) {}
        try {
            if (l2capSocket != null) l2capSocket.close();
        } catch (Exception ignored) {}
        l2capInput = null;
        l2capOutput = null;
        l2capSocket = null;
    }

    private void closeL2cap() {
        boolean wasReady = l2capReady;
        l2capReady = false;
        closeL2capSocketOnly();
        if (wasReady) {
            listener.onL2cap(false);
        }
    }

    private static final class NotifyJob implements Comparable<NotifyJob> {
        final BluetoothGattCharacteristic characteristic;
        final byte[] data;
        final int priority;
        final long sequence;

        NotifyJob(BluetoothGattCharacteristic characteristic, byte[] data, int priority, long sequence) {
            this.characteristic = characteristic;
            this.data = data;
            this.priority = priority;
            this.sequence = sequence;
        }

        @Override
        public int compareTo(NotifyJob other) {
            int result = Integer.compare(this.priority, other.priority);
            if (result != 0) return result;
            return Long.compare(this.sequence, other.sequence);
        }
    }
}
