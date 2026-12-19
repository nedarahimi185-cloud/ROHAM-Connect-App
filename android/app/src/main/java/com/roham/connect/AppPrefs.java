package com.roham.connect;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;
import java.util.UUID;

public final class AppPrefs {
    private static final String PREFS = "roham_connect";
    private static final String KEY_PIN = "pin";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_PAIRED_ID = "paired_id";
    private static final String KEY_PAIRED_SECRET = "paired_secret";
    private static final String KEY_PAIRED_NAME = "paired_name";
    private static final String KEY_CONNECTION = "connection";
    private static final String KEY_DETAIL = "detail";
    private static final String KEY_AUDIO_MODE = "audio_mode";
    private static final String KEY_AUDIO_DETAIL = "audio_detail";
    private static final String KEY_LAST_ERROR = "last_error";
    private static final String KEY_SMS_ROLE = "sms_role";
    private static final String KEY_DIALER_ROLE = "dialer_role";
    private static final String KEY_SERVICE_RUNNING = "service_running";
    private static final String KEY_L2CAP = "l2cap";

    private AppPrefs() {}

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getPin(Context context) {
        SharedPreferences p = prefs(context);
        String pin = p.getString(KEY_PIN, null);
        if (pin == null || pin.length() != 6) {
            pin = generatePin();
            p.edit().putString(KEY_PIN, pin).apply();
        }
        return pin;
    }

    public static String rotatePin(Context context) {
        String pin = generatePin();
        prefs(context).edit().putString(KEY_PIN, pin).apply();
        return pin;
    }

    private static String generatePin() {
        SecureRandom random = new SecureRandom();
        int value = 100000 + random.nextInt(900000);
        return String.valueOf(value);
    }

    public static String getDeviceId(Context context) {
        SharedPreferences p = prefs(context);
        String value = p.getString(KEY_DEVICE_ID, null);
        if (value == null || value.isEmpty()) {
            value = UUID.randomUUID().toString();
            p.edit().putString(KEY_DEVICE_ID, value).apply();
        }
        return value;
    }

    public static String getPairedId(Context context) {
        return prefs(context).getString(KEY_PAIRED_ID, null);
    }

    public static String getPairedSecret(Context context) {
        return prefs(context).getString(KEY_PAIRED_SECRET, null);
    }

    public static String getPairedName(Context context) {
        return prefs(context).getString(KEY_PAIRED_NAME, null);
    }

    public static void setPaired(Context context, String id, String secret, String name) {
        prefs(context).edit()
                .putString(KEY_PAIRED_ID, id)
                .putString(KEY_PAIRED_SECRET, secret)
                .putString(KEY_PAIRED_NAME, name == null ? "iPhone" : name)
                .apply();
    }

    public static void clearPaired(Context context) {
        prefs(context).edit()
                .remove(KEY_PAIRED_ID)
                .remove(KEY_PAIRED_SECRET)
                .remove(KEY_PAIRED_NAME)
                .apply();
    }

    public static String getConnection(Context context) {
        return prefs(context).getString(KEY_CONNECTION, "advertising");
    }

    public static String getDetail(Context context) {
        return prefs(context).getString(KEY_DETAIL, "Waiting for your iPhone");
    }

    public static String getAudioMode(Context context) {
        return prefs(context).getString(KEY_AUDIO_MODE, "off");
    }

    public static String getAudioDetail(Context context) {
        return prefs(context).getString(KEY_AUDIO_DETAIL, "");
    }

    public static String getLastError(Context context) {
        return prefs(context).getString(KEY_LAST_ERROR, null);
    }

    public static void setError(Context context, String message) {
        prefs(context).edit().putString(KEY_LAST_ERROR, message == null ? "" : message).apply();
    }

    public static void clearError(Context context) {
        prefs(context).edit().remove(KEY_LAST_ERROR).apply();
    }

    public static boolean isSmsRole(Context context) {
        return prefs(context).getBoolean(KEY_SMS_ROLE, false);
    }

    public static boolean isDialerRole(Context context) {
        return prefs(context).getBoolean(KEY_DIALER_ROLE, false);
    }

    public static void setRoles(Context context, boolean sms, boolean dialer) {
        prefs(context).edit()
                .putBoolean(KEY_SMS_ROLE, sms)
                .putBoolean(KEY_DIALER_ROLE, dialer)
                .apply();
    }

    public static boolean isServiceRunning(Context context) {
        return prefs(context).getBoolean(KEY_SERVICE_RUNNING, false);
    }

    public static void setServiceRunning(Context context, boolean running) {
        prefs(context).edit().putBoolean(KEY_SERVICE_RUNNING, running).apply();
    }

    public static boolean isL2capReady(Context context) {
        return prefs(context).getBoolean(KEY_L2CAP, false);
    }

    public static void setL2capReady(Context context, boolean ready) {
        prefs(context).edit().putBoolean(KEY_L2CAP, ready).apply();
    }

    public static void setBridgeState(Context context, String connection, String detail) {
        prefs(context).edit()
                .putString(KEY_CONNECTION, connection)
                .putString(KEY_DETAIL, detail)
                .apply();
    }

    public static void setAudioState(Context context, String mode, String detail) {
        prefs(context).edit()
                .putString(KEY_AUDIO_MODE, mode)
                .putString(KEY_AUDIO_DETAIL, detail)
                .apply();
    }
}
