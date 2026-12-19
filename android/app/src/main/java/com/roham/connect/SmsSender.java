package com.roham.connect;

import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;
import android.telephony.SmsManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public final class SmsSender {
    private static final class Pending {
        final String number;
        final String body;
        final int parts;
        final boolean[] results;
        int completed = 0;
        boolean success = true;

        Pending(String number, String body, int parts) {
            this.number = number;
            this.body = body;
            this.parts = parts;
            this.results = new boolean[parts];
        }
    }

    private static final Map<String, Pending> pending = new HashMap<>();

    private SmsSender() {}

    public static void send(Context context, String requestId, String number, String body) {
        try {
            SmsManager manager = SmsManager.getDefault();
            ArrayList<String> parts = manager.divideMessage(body);
            if (parts == null || parts.isEmpty()) {
                parts = new ArrayList<>();
                parts.add(body);
            }
            synchronized (pending) {
                pending.put(requestId, new Pending(number, body, parts.size()));
            }
            if (parts.size() == 1) {
                PendingIntent sent = sentIntent(context, requestId, 0);
                manager.sendTextMessage(number, null, parts.get(0), sent, null);
            } else {
                ArrayList<PendingIntent> intents = new ArrayList<>();
                for (int index = 0; index < parts.size(); index++) {
                    intents.add(sentIntent(context, requestId, index));
                }
                manager.sendMultipartTextMessage(number, null, parts, intents, null);
            }
        } catch (Exception exception) {
            AppLog.e("SMS send failed", exception);
            synchronized (pending) {
                pending.remove(requestId);
            }
            RohamRuntime.emitSmsStatus(requestId, "failed");
        }
    }

    private static PendingIntent sentIntent(Context context, String requestId, int index) {
        Intent intent = new Intent(context, SmsSentReceiver.class);
        intent.putExtra("requestId", requestId);
        intent.putExtra("partIndex", index);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        int requestCode = (requestId.hashCode() * 31) + index;
        return PendingIntent.getBroadcast(context, requestCode, intent, flags);
    }

    public static void onPartResult(Context context, String requestId, int partIndex, int resultCode) {
        Pending current;
        boolean finished = false;
        boolean success = false;
        synchronized (pending) {
            current = pending.get(requestId);
            if (current == null) return;
            if (partIndex >= 0 && partIndex < current.parts && !current.results[partIndex]) {
                current.results[partIndex] = true;
                current.completed++;
                if (resultCode != android.app.Activity.RESULT_OK) {
                    current.success = false;
                }
            }
            if (current.completed >= current.parts) {
                finished = true;
                success = current.success;
                pending.remove(requestId);
            }
        }
        if (finished) {
            if (success) {
                insertSent(context, current.number, current.body);
                RohamRuntime.emitSmsStatus(requestId, "sent");
            } else {
                RohamRuntime.emitSmsStatus(requestId, "failed");
            }
        }
    }

    private static void insertSent(Context context, String number, String body) {
        try {
            boolean isDefault = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                android.app.role.RoleManager roles = context.getSystemService(android.app.role.RoleManager.class);
                isDefault = roles != null && roles.isRoleHeld(android.app.role.RoleManager.ROLE_SMS);
            }
            if (!isDefault) return;
            ContentValues values = new ContentValues();
            values.put("address", number);
            values.put("body", body);
            values.put("date", System.currentTimeMillis());
            values.put("type", Telephony.Sms.MESSAGE_TYPE_SENT);
            values.put("read", 1);
            values.put("seen", 1);
            ContentResolver resolver = context.getContentResolver();
            resolver.insert(Uri.parse("content://sms/sent"), values);
        } catch (Exception exception) {
            AppLog.e("Sent SMS insert failed", exception);
        }
    }
}
