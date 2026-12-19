package com.roham.connect;

import android.app.role.RoleManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class SmsIngestor {
    private static final Set<String> seen = new HashSet<>();

    private SmsIngestor() {}

    public static void ingest(Context context, SmsMessage[] messages) {
        if (messages == null || messages.length == 0) return;
        StringBuilder bodyBuilder = new StringBuilder();
        String address = null;
        long timestamp = 0L;
        for (SmsMessage message : messages) {
            if (message == null) continue;
            if (address == null) address = message.getOriginatingAddress();
            if (timestamp == 0L) timestamp = message.getTimestampMillis();
            String part = message.getMessageBody();
            if (part != null) bodyBuilder.append(part);
        }
        if (address == null || address.isEmpty()) address = "Unknown";
        String body = bodyBuilder.toString();
        if (body.isEmpty()) return;
        String key = address + "|" + timestamp + "|" + body.hashCode();
        synchronized (seen) {
            if (seen.contains(key)) return;
            seen.add(key);
            if (seen.size() > 300) {
                seen.clear();
            }
        }
        String id = UUID.randomUUID().toString();
        String name = lookupName(context, address);
        insertInbox(context, address, body, timestamp);
        RohamRuntime.emitSms(id, address, name, body, timestamp);
    }

    private static void insertInbox(Context context, String address, String body, long timestamp) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager roles = context.getSystemService(RoleManager.class);
                if (roles == null || !roles.isRoleHeld(RoleManager.ROLE_SMS)) {
                    return;
                }
            }
            ContentValues values = new ContentValues();
            values.put("address", address);
            values.put("body", body);
            values.put("date", timestamp > 0 ? timestamp : System.currentTimeMillis());
            values.put("type", Telephony.Sms.MESSAGE_TYPE_INBOX);
            values.put("read", 0);
            values.put("seen", 0);
            ContentResolver resolver = context.getContentResolver();
            resolver.insert(Uri.parse("content://sms/inbox"), values);
        } catch (Exception exception) {
            AppLog.e("Inbox SMS insert failed", exception);
        }
    }

    private static String lookupName(Context context, String number) {
        try {
            if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return null;
            }
            Uri uri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number)
            );
            try (android.database.Cursor cursor = context.getContentResolver().query(
                    uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    return cursor.getString(0);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }
}
