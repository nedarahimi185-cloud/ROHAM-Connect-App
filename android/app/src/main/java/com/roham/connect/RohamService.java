package com.roham.connect;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

public final class RohamService extends Service {
    private static final String CHANNEL_ID = "roham_service";
    private static final int NOTIFICATION_ID = 7001;
    public static final String EXTRA_ACTION = "roham_action";
    public static final String ACTION_START = "start";
    public static final String ACTION_REFRESH = "refresh";
    public static final String ACTION_NEW_PIN = "new_pin";
    public static final String ACTION_FORGET = "forget";

    private Handler mainHandler;
    private BleServer ble;
    private TelephonyController telephony;
    private AudioCore directAudio;
    private EngineBridge engine;
    private CryptoSession crypto;
    private boolean authenticated = false;
    private String pairSecret;
    private String pairedDeviceId;
    private String pendingAuthDeviceId;
    private String pendingAuthName;
    private String pendingAuthMode;
    private String iphoneName;
    private boolean callActive = false;
    private String activeCallId;
    private String activeCallNumber;
    private String activeCallName;
    private String audioTransport = "gatt";
    private boolean audioTransportRequested = false;
    private boolean audioRunning = false;
    private String audioMode = "off";
    private String audioDetail = "";
    private boolean l2capReady = false;
    private volatile boolean running = false;
    private final Adpcm.State downlinkState = new Adpcm.State();
    private int downlinkSequence = 0;
    private BroadcastReceiver smsReceivedReceiver;

    public static void start(Context context) {
        Intent intent = new Intent(context, RohamService.class);
        intent.putExtra(EXTRA_ACTION, ACTION_REFRESH);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        mainHandler = new Handler(Looper.getMainLooper());
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification(getString(R.string.notification_waiting)));
        AppPrefs.setServiceRunning(this, true);
        AppPrefs.setBridgeState(this, "advertising", "Waiting for your iPhone");
        pairSecret = AppPrefs.getPairedSecret(this);
        pairedDeviceId = AppPrefs.getPairedId(this);
        audioMode = AppPrefs.getAudioMode(this);
        audioDetail = AppPrefs.getAudioDetail(this);
        telephony = new TelephonyController(this, telephonyListener);
        telephony.start();
        RohamRuntime.setListener(runtimeListener);
        registerSmsReceiver();
        ble = new BleServer(this, bleListener);
        if (!ble.start()) {
            AppPrefs.setBridgeState(this, "error", "Bluetooth could not start");
            updateNotification();
        }
        updateNotification();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getStringExtra(EXTRA_ACTION);
        if (ACTION_NEW_PIN.equals(action)) {
            AppPrefs.rotatePin(this);
            updateNotification();
        } else if (ACTION_FORGET.equals(action)) {
            forgetPairing();
        } else if (ACTION_REFRESH.equals(action)) {
            telephony.updateDefaultDialer();
            if (ble == null || !ble.isRunning()) {
                if (ble != null) ble.stop();
                ble = new BleServer(this, bleListener);
                if (!ble.start()) {
                    AppPrefs.setBridgeState(this, "error", "Bluetooth could not start");
                }
            }
            updateNotification();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        stopAudio();
        if (telephony != null) {
            telephony.stop();
        }
        if (smsReceivedReceiver != null) {
            try {
                unregisterReceiver(smsReceivedReceiver);
            } catch (Exception ignored) {}
            smsReceivedReceiver = null;
        }
        if (ble != null) {
            ble.stop();
            ble = null;
        }
        RohamRuntime.clearListener(runtimeListener);
        AppPrefs.setServiceRunning(this, false);
        AppPrefs.setBridgeState(this, "stopped", "Service stopped");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void forgetPairing() {
        AppPrefs.clearPaired(this);
        pairSecret = null;
        pairedDeviceId = null;
        authenticated = false;
        crypto = null;
        pendingAuthDeviceId = null;
        pendingAuthName = null;
        pendingAuthMode = null;
        stopAudio();
        AppPrefs.setBridgeState(this, ble != null && ble.isConnected() ? "connected" : "advertising",
                "Waiting for pairing");
        updateNotification();
    }

    private void registerSmsReceiver() {
        smsReceivedReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                try {
                    SmsMessage[] messages = Telephony.Sms.Intents.getMessagesFromIntent(intent);
                    SmsIngestor.ingest(context, messages);
                } catch (Exception exception) {
                    AppLog.e("Dynamic SMS receiver failed", exception);
                }
            }
        };
        try {
            registerReceiver(smsReceivedReceiver, new IntentFilter("android.provider.Telephony.SMS_RECEIVED"));
        } catch (Exception exception) {
            AppLog.e("SMS receiver registration failed", exception);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription(getString(R.string.notification_channel_description));
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(String text) {
        Intent intent = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(text)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    private void updateNotification() {
        String text;
        if (callActive) {
            text = getString(R.string.notification_call);
        } else if (ble != null && ble.isConnected()) {
            text = getString(R.string.notification_connected);
        } else {
            text = getString(R.string.notification_waiting);
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification(text));
        }
    }

    private final BleServer.Listener bleListener = new BleServer.Listener() {
        @Override
        public void onFrame(int channel, byte[] payload) {
            if (channel == BleServer.CHANNEL_AUDIO) {
                handleAudioSealed(payload);
            } else {
                handleEnvelope(channel, payload);
            }
        }

        @Override
        public void onConnected(String name) {
            authenticated = false;
            crypto = null;
            pendingAuthDeviceId = null;
            pendingAuthName = null;
            pendingAuthMode = null;
            iphoneName = name;
            AppPrefs.setBridgeState(RohamService.this, "connected", "Connected to " + name);
            AppPrefs.setError(RohamService.this, null);
            sendHello();
            updateNotification();
        }

        @Override
        public void onDisconnected() {
            authenticated = false;
            crypto = null;
            pendingAuthDeviceId = null;
            pendingAuthName = null;
            pendingAuthMode = null;
            callActive = false;
            activeCallId = null;
            audioTransportRequested = false;
            stopAudio();
            l2capReady = false;
            AppPrefs.setL2capReady(RohamService.this, false);
            AppPrefs.setBridgeState(RohamService.this, "advertising", "Waiting for your iPhone");
            updateNotification();
        }

        @Override
        public void onL2cap(boolean ready) {
            l2capReady = ready;
            AppPrefs.setL2capReady(RohamService.this, ready);
            if (authenticated) {
                if (ready) {
                    audioTransport = "l2cap";
                    sendControlRaw(audioTransportJson("l2cap"));
                } else {
                    audioTransport = "gatt";
                    if (callActive) {
                        sendControlRaw(audioTransportJson("gatt"));
                    }
                }
            }
        }

        @Override
        public void onPsm(int value) {
            AppLog.d("PSM " + value);
        }

        @Override
        public void onError(String message) {
            AppPrefs.setError(RohamService.this, message);
            updateNotification();
        }
    };

    private JSONObject audioTransportJson(String transport) {
        JSONObject json = new JSONObject();
        try {
            json.put("type", "audio_transport");
            json.put("transport", transport);
        } catch (Exception ignored) {}
        return json;
    }

    private final TelephonyController.Listener telephonyListener = new TelephonyController.Listener() {
        @Override
        public void onIncomingCall(String callId, String number, String name) {
            handleCallEvent(callId, "incoming", number, name);
        }

        @Override
        public void onCallState(String callId, String state, String number, String name) {
            handleCallEvent(callId, state, number, name);
        }
    };

    private final RohamRuntime.Listener runtimeListener = new RohamRuntime.Listener() {
        @Override
        public void onCallEvent(String callId, String state, String number, String name) {
            handleCallEvent(callId, state, number, name);
        }

        @Override
        public void onSmsReceived(String id, String number, String name, String body, long timestamp) {
            if (!authenticated) return;
            try {
                JSONObject json = new JSONObject();
                json.put("type", "sms_received");
                json.put("id", id);
                json.put("number", number == null ? "" : number);
                if (name != null && !name.isEmpty()) json.put("name", name);
                json.put("body", body == null ? "" : body);
                json.put("ts", timestamp > 0 ? timestamp : System.currentTimeMillis());
                sendControl(json);
            } catch (Exception exception) {
                AppLog.e("SMS event failed", exception);
            }
        }

        @Override
        public void onSmsStatus(String requestId, String status) {
            if (!authenticated) return;
            try {
                JSONObject json = new JSONObject();
                json.put("type", "sms_status");
                json.put("requestId", requestId);
                json.put("status", status);
                sendControl(json);
            } catch (Exception exception) {
                AppLog.e("SMS status failed", exception);
            }
        }
    };

    private void handleCallEvent(String callId, String state, String number, String name) {
        if (callId == null) return;
        if ("incoming".equals(state)) {
            if (callId.equals(activeCallId) && !callActive) {
                return;
            }
            activeCallId = callId;
            activeCallNumber = number;
            activeCallName = name;
            callActive = false;
            if (authenticated) {
                try {
                    JSONObject json = new JSONObject();
                    json.put("type", "incoming_call");
                    json.put("callId", callId);
                    json.put("number", number == null ? "" : number);
                    if (name != null && !name.isEmpty()) json.put("name", name);
                    sendControl(json);
                } catch (Exception exception) {
                    AppLog.e("Incoming call event failed", exception);
                }
            }
            return;
        }
        if ("dialing".equals(state)) {
            activeCallId = callId;
            activeCallNumber = number;
            activeCallName = name;
            if (authenticated) {
                sendCallState(callId, "dialing", number, name);
            }
            return;
        }
        if ("active".equals(state)) {
            callActive = true;
            activeCallId = callId;
            activeCallNumber = number;
            activeCallName = name;
            if (authenticated) {
                sendCallState(callId, "active", number, name);
                if (audioTransportRequested) {
                    startAudio();
                }
            }
            updateNotification();
            return;
        }
        if ("held".equals(state)) {
            if (authenticated) {
                sendCallState(callId, "held", number, name);
            }
            return;
        }
        if ("ended".equals(state) || "missed".equals(state)) {
            if (callId.equals(activeCallId)) {
                callActive = false;
                activeCallId = null;
                audioTransportRequested = false;
                stopAudio();
            }
            if (authenticated) {
                sendCallState(callId, state, number, name);
            }
            updateNotification();
        }
    }

    private void sendCallState(String callId, String state, String number, String name) {
        try {
            JSONObject json = new JSONObject();
            json.put("type", "call_state");
            json.put("callId", callId);
            json.put("state", state);
            json.put("number", number == null ? "" : number);
            if (name != null && !name.isEmpty()) json.put("name", name);
            sendControl(json);
        } catch (Exception exception) {
            AppLog.e("Call state event failed", exception);
        }
    }

    private void sendHello() {
        try {
            JSONObject json = new JSONObject();
            json.put("type", "hello");
            json.put("v", 1);
            json.put("name", (Build.MANUFACTURER + " " + Build.MODEL).trim());
            json.put("deviceId", AppPrefs.getDeviceId(this));
            json.put("psm", ble == null ? 0 : ble.getPsm());
            json.put("l2cap", ble != null && ble.getPsm() > 0);
            json.put("pinRequired", AppPrefs.getPairedSecret(this) == null);
            sendPlain(json);
        } catch (Exception exception) {
            AppLog.e("Hello failed", exception);
        }
    }

    private void handleEnvelope(int channel, byte[] payload) {
        if (payload == null || payload.length == 0) return;
        int first = payload[0] & 0xFF;
        byte[] body = new byte[payload.length - 1];
        System.arraycopy(payload, 1, body, 0, body.length);
        if (first == 0x00) {
            try {
                JSONObject json = new JSONObject(new String(body, StandardCharsets.UTF_8));
                handlePlain(json);
            } catch (Exception exception) {
                AppLog.e("Plain message parse failed", exception);
            }
        } else if (first == 0x01) {
            if (crypto == null) return;
            CryptoSession.Channel cryptoChannel = channel == BleServer.CHANNEL_CONTROL
                    ? CryptoSession.Channel.CONTROL : CryptoSession.Channel.DATA;
            byte[] clear = crypto.open(body, cryptoChannel);
            if (clear == null) {
                if (!authenticated) {
                    crypto = null;
                    pendingAuthDeviceId = null;
                    pendingAuthName = null;
                    pendingAuthMode = null;
                    sendAuthFail("pin");
                }
                return;
            }
            try {
                JSONObject json = new JSONObject(new String(clear, StandardCharsets.UTF_8));
                handleEncrypted(json);
            } catch (Exception exception) {
                AppLog.e("Encrypted message parse failed", exception);
            }
        }
    }

    private void handlePlain(JSONObject json) {
        String type = json.optString("type", "");
        if ("auth_init".equals(type)) {
            handleAuthInit(json);
        }
    }

    private void handleAuthInit(JSONObject json) {
        try {
            String mode = json.optString("mode", "pin");
            String peerDeviceId = json.optString("deviceId", "");
            String peerName = json.optString("name", "iPhone");
            String publicKeyString = json.optString("publicKey", "");
            byte[] peerPublicKey = CryptoSession.fromBase64(publicKeyString);
            byte[] material;
            if ("secret".equals(mode)) {
                String storedId = AppPrefs.getPairedId(this);
                String storedSecret = AppPrefs.getPairedSecret(this);
                if (storedSecret == null || storedId == null || !storedId.equals(peerDeviceId)) {
                    sendAuthFail("pair_required");
                    return;
                }
                pairSecret = storedSecret;
                pairedDeviceId = storedId;
                material = CryptoSession.fromBase64(storedSecret);
            } else if ("pin".equals(mode)) {
                material = AppPrefs.getPin(this).getBytes(StandardCharsets.UTF_8);
            } else {
                sendAuthFail("unsupported");
                return;
            }
            java.security.KeyPair keyPair = CryptoSession.generateKeyPair();
            byte[] shared = CryptoSession.sharedSecret(keyPair.getPrivate(), peerPublicKey);
            byte[][] keys = CryptoSession.deriveKeys(shared, material);
            crypto = new CryptoSession(keys[0], keys[1], keys[2]);
            pendingAuthDeviceId = peerDeviceId;
            pendingAuthName = peerName;
            pendingAuthMode = mode;
            JSONObject response = new JSONObject();
            response.put("type", "auth_response");
            response.put("publicKey", CryptoSession.base64(CryptoSession.encodePublicKey(keyPair.getPublic())));
            response.put("mode", mode);
            sendPlain(response);
        } catch (Exception exception) {
            AppLog.e("auth_init failed", exception);
            crypto = null;
            sendAuthFail("unsupported");
        }
    }

    private void sendAuthFail(String reason) {
        try {
            JSONObject response = new JSONObject();
            response.put("type", "auth_fail");
            response.put("reason", reason);
            sendPlain(response);
        } catch (Exception exception) {
            AppLog.e("auth_fail failed", exception);
        }
    }

    private void handleEncrypted(JSONObject json) {
        String type = json.optString("type", "");
        if ("auth_proof".equals(type)) {
            handleAuthProof(json);
            return;
        }
        if (!authenticated) return;
        try {
            if ("sync_request".equals(type)) {
                sendSync(json.optString("what", "all"));
            } else if ("dial".equals(type)) {
                String callId = json.optString("callId", "");
                String number = json.optString("number", "");
                boolean ok = telephony.dial(callId, number);
                if (ok) {
                    activeCallId = callId;
                    activeCallNumber = number;
                    callActive = false;
                    sendCallState(callId, "dialing", number, null);
                } else {
                    sendCallState(callId, "ended", number, null);
                }
            } else if ("answer".equals(type)) {
                telephony.answer(json.optString("callId", ""));
            } else if ("reject".equals(type)) {
                telephony.end(json.optString("callId", ""), true);
            } else if ("end".equals(type)) {
                telephony.end(json.optString("callId", ""), false);
            } else if ("hold".equals(type)) {
                telephony.hold(json.optString("callId", ""), json.optBoolean("hold", false));
            } else if ("dtmf".equals(type)) {
                telephony.dtmf(json.optString("callId", ""), json.optString("digits", ""));
            } else if ("send_sms".equals(type)) {
                telephony.sendSms(
                        json.optString("requestId", ""),
                        json.optString("number", ""),
                        json.optString("body", "")
                );
            } else if ("set_audio_transport".equals(type)) {
                String requested = json.optString("transport", "gatt");
                if ("l2cap".equals(requested) && l2capReady) {
                    audioTransport = "l2cap";
                } else {
                    audioTransport = "gatt";
                }
                audioTransportRequested = true;
                sendControl(audioTransportJson(audioTransport));
                if (callActive) {
                    startAudio();
                }
            } else if ("ping".equals(type)) {
                JSONObject pong = new JSONObject();
                pong.put("type", "pong");
                pong.put("ts", System.currentTimeMillis());
                sendControl(pong);
            } else if ("unpair".equals(type)) {
                forgetPairing();
            }
        } catch (Exception exception) {
            AppLog.e("Control message failed", exception);
        }
    }

    private void handleAuthProof(JSONObject json) {
        try {
            String deviceIdValue = json.optString("deviceId", "");
            if (pendingAuthDeviceId == null || !deviceIdValue.equals(pendingAuthDeviceId)) {
                sendAuthFail("pin");
                authenticated = false;
                return;
            }
            boolean isNewPairing = "pin".equals(pendingAuthMode) || pairSecret == null;
            if (isNewPairing) {
                pairSecret = CryptoSession.base64(CryptoSession.randomBytes(32));
            }
            AppPrefs.setPaired(this, pendingAuthDeviceId, pairSecret, pendingAuthName);
            pairedDeviceId = pendingAuthDeviceId;
            authenticated = true;
            iphoneName = pendingAuthName;
            AppPrefs.setError(this, null);
            AppPrefs.setBridgeState(this, "connected", "Connected to " + (iphoneName == null ? "iPhone" : iphoneName));
            JSONObject status = telephony.getDeviceStatus();
            JSONObject ok = new JSONObject();
            ok.put("type", "auth_ok");
            ok.put("name", status.optString("name", Build.MODEL));
            ok.put("battery", status.optInt("battery", 0));
            ok.put("charging", status.optBoolean("charging", false));
            ok.put("signal", status.optInt("signal", 0));
            ok.put("carrier", status.optString("carrier", ""));
            ok.put("network", status.optString("network", ""));
            ok.put("simState", status.optString("simState", ""));
            ok.put("audioMode", audioMode);
            ok.put("audioDetail", audioDetail);
            ok.put("l2capReady", l2capReady && ble != null && ble.isL2capReady());
            ok.put("smsRole", status.optBoolean("smsRole", false));
            ok.put("dialerRole", status.optBoolean("dialerRole", false));
            ok.put("contactsPermission", status.optBoolean("contactsPermission", false));
            ok.put("pairSecret", pairSecret);
            sendControl(ok);
            AppPrefs.setAudioState(this, audioMode, audioDetail);
            updateNotification();
        } catch (Exception exception) {
            AppLog.e("auth_proof failed", exception);
            authenticated = false;
            sendAuthFail("pin");
        }
    }

    private void sendPlain(JSONObject json) {
        if (ble == null) return;
        byte[] data = json.toString().getBytes(StandardCharsets.UTF_8);
        byte[] envelope = new byte[1 + data.length];
        envelope[0] = 0x00;
        System.arraycopy(data, 0, envelope, 1, data.length);
        ble.sendControl(envelope);
    }

    private void sendControl(JSONObject json) {
        if (!authenticated || crypto == null) return;
        byte[] data = json.toString().getBytes(StandardCharsets.UTF_8);
        byte[] sealed = crypto.seal(data, CryptoSession.Channel.CONTROL);
        if (sealed == null) return;
        sendControlRawEnvelope(sealed);
    }

    private void sendControlRaw(JSONObject json) {
        if (!authenticated || crypto == null) return;
        byte[] data = json.toString().getBytes(StandardCharsets.UTF_8);
        byte[] sealed = crypto.seal(data, CryptoSession.Channel.CONTROL);
        if (sealed == null) return;
        sendControlRawEnvelope(sealed);
    }

    private void sendControlRawEnvelope(byte[] sealed) {
        if (ble == null) return;
        byte[] envelope = new byte[1 + sealed.length];
        envelope[0] = 0x01;
        System.arraycopy(sealed, 0, envelope, 1, sealed.length);
        ble.sendControl(envelope);
    }

    private void sendData(JSONObject json) {
        if (!authenticated || crypto == null || ble == null) return;
        byte[] data = json.toString().getBytes(StandardCharsets.UTF_8);
        byte[] sealed = crypto.seal(data, CryptoSession.Channel.DATA);
        if (sealed == null) return;
        byte[] envelope = new byte[1 + sealed.length];
        envelope[0] = 0x01;
        System.arraycopy(sealed, 0, envelope, 1, sealed.length);
        ble.sendData(envelope);
    }

    private void sendSync(String what) {
        if (what == null) what = "all";
        if ("all".equals(what) || "contacts".equals(what)) {
            JSONObject contacts = telephony.getContacts();
            try {
                contacts.put("type", "contacts");
            } catch (Exception ignored) {}
            sendData(contacts);
        }
        if ("all".equals(what) || "call_log".equals(what)) {
            JSONObject calls = telephony.getCallLog();
            try {
                calls.put("type", "call_log");
            } catch (Exception ignored) {}
            sendData(calls);
        }
        if ("all".equals(what) || "sms".equals(what)) {
            JSONObject messages = telephony.getSmsHistory();
            try {
                messages.put("type", "sms_history");
            } catch (Exception ignored) {}
            sendData(messages);
        }
    }

    private void sendDeviceStatus() {
        if (!authenticated) return;
        JSONObject status = telephony.getDeviceStatus();
        try {
            status.put("type", "device_status");
            status.put("audioMode", audioMode);
            status.put("audioDetail", audioDetail);
            status.put("l2capReady", l2capReady && ble != null && ble.isL2capReady());
        } catch (Exception ignored) {}
        sendControl(status);
    }

    private void startAudio() {
        if (audioRunning || !authenticated || !callActive || !audioTransportRequested) return;
        if (ble != null && "l2cap".equals(audioTransport) && !l2capReady) {
            audioTransport = "gatt";
            sendControlRaw(audioTransportJson("gatt"));
        }
        EngineBridge bridge = new EngineBridge(this, new EngineBridge.Listener() {
            @Override
            public void onDownlink(short[] samples) {
                handleDownlink(samples);
            }

            @Override
            public void onStatus(String mode, String detail) {
                handleAudioStatus(mode, detail);
            }
        });
        if (bridge.start()) {
            engine = bridge;
            audioRunning = true;
            audioMode = "full";
            audioDetail = "Shizuku call audio";
            AppPrefs.setAudioState(this, audioMode, audioDetail);
            sendDeviceStatus();
            return;
        }
        bridge.stop();
        AudioCore core = new AudioCore(false, new AudioCore.Listener() {
            @Override
            public void onDownlink(short[] samples) {
                handleDownlink(samples);
            }

            @Override
            public void onStatus(String mode, String detail) {
                handleAudioStatus(mode, detail);
            }
        });
        directAudio = core;
        core.start();
        audioRunning = true;
        audioMode = "limited";
        audioDetail = "Built-in call audio";
        AppPrefs.setAudioState(this, audioMode, audioDetail);
        sendDeviceStatus();
    }

    private void stopAudio() {
        audioRunning = false;
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        if (directAudio != null) {
            directAudio.stop();
            directAudio = null;
        }
        audioMode = "off";
        audioDetail = "";
        downlinkState.predictor = 0;
        downlinkState.stepIndex = 0;
        downlinkSequence = 0;
        AppPrefs.setAudioState(this, audioMode, audioDetail);
        if (authenticated) {
            sendDeviceStatus();
        }
    }

    private void handleAudioStatus(String mode, String detail) {
        if ("engine".equals(mode)) {
            audioMode = "full";
            audioDetail = detail == null ? "" : detail;
        } else if ("limited".equals(mode)) {
            audioMode = "limited";
            audioDetail = detail == null ? "" : detail;
        } else if ("direct".equals(mode)) {
            audioMode = "limited";
            audioDetail = detail == null ? "" : detail;
        } else if ("stopped".equals(mode)) {
            if (engine != null) {
                EngineBridge old = engine;
                engine = null;
                old.stop();
                audioRunning = false;
                if (callActive) {
                    AudioCore core = new AudioCore(false, new AudioCore.Listener() {
                        @Override
                        public void onDownlink(short[] samples) {
                            handleDownlink(samples);
                        }

                        @Override
                        public void onStatus(String coreMode, String coreDetail) {
                            handleAudioStatus(coreMode, coreDetail);
                        }
                    });
                    directAudio = core;
                    core.start();
                    audioRunning = true;
                    audioMode = "limited";
                    audioDetail = "Built-in call audio";
                } else {
                    audioMode = "off";
                    audioDetail = "";
                }
            } else if (directAudio != null) {
                directAudio = null;
                audioRunning = false;
                audioMode = "off";
                audioDetail = "";
            }
        }
        AppPrefs.setAudioState(this, audioMode, audioDetail);
        if (authenticated) {
            sendDeviceStatus();
        }
    }

    private void handleDownlink(short[] samples) {
        if (!audioRunning || !authenticated || crypto == null || ble == null || samples == null || samples.length == 0) {
            return;
        }
        boolean highQuality = "l2cap".equals(audioTransport) && l2capReady && ble.isL2capReady();
        short[] encoded = highQuality ? samples : Adpcm.resample(samples, 16000, 8000);
        int rateCode = highQuality ? Adpcm.RATE_16K : Adpcm.RATE_8K;
        long timestamp = System.currentTimeMillis();
        byte[] packet = Adpcm.encodePacket(encoded, rateCode, downlinkState, downlinkSequence++, timestamp);
        byte[] sealed = crypto.seal(packet, CryptoSession.Channel.AUDIO);
        if (sealed != null) {
            ble.sendAudio(sealed);
        }
    }

    private void handleAudioSealed(byte[] sealed) {
        if (crypto == null || !authenticated || sealed == null) return;
        byte[] packet = crypto.open(sealed, CryptoSession.Channel.AUDIO);
        if (packet == null) return;
        Adpcm.Decoded decoded = Adpcm.decodePacket(packet);
        if (decoded == null) return;
        short[] samples = decoded.samples;
        if (decoded.rateCode == Adpcm.RATE_8K) {
            samples = Adpcm.resample(samples, 8000, 16000);
        }
        if (samples.length == 0) return;
        if (engine != null) {
            engine.writeUplink(samples);
        } else if (directAudio != null) {
            directAudio.writeUplink(samples);
        }
    }
}
