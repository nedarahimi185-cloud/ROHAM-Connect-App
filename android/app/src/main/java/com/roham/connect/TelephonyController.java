package com.roham.connect;

import android.app.role.RoleManager;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.SignalStrength;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class TelephonyController {
    public interface Listener {
        void onIncomingCall(String callId, String number, String name);
        void onCallState(String callId, String state, String number, String name);
    }

    private final Context context;
    private final Listener listener;
    private final TelecomManager telecomManager;
    private final TelephonyManager telephonyManager;
    private final Map<String, String> nameCache = new HashMap<>();
    private boolean defaultDialer;
    private boolean phoneReceiverRegistered;
    private String incomingCallId;
    private String incomingNumber;
    private String incomingName;
    private boolean incomingActive;
    private String pendingOutgoingCallId;
    private String pendingOutgoingNumber;
    private boolean pendingOutgoingActive;

    private final BroadcastReceiver phoneStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null) return;
            String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
            String number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
            if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
                if (incomingCallId == null) {
                    incomingCallId = UUID.randomUUID().toString();
                    incomingNumber = (number == null || number.isEmpty()) ? "Unknown" : number;
                    incomingName = lookupName(incomingNumber);
                    incomingActive = false;
                    listener.onIncomingCall(incomingCallId, incomingNumber, incomingName);
                }
            } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
                if (incomingCallId != null && !incomingActive) {
                    incomingActive = true;
                    listener.onCallState(incomingCallId, "active", incomingNumber, incomingName);
                } else if (pendingOutgoingCallId != null && !pendingOutgoingActive) {
                    pendingOutgoingActive = true;
                    listener.onCallState(pendingOutgoingCallId, "active", pendingOutgoingNumber, lookupName(pendingOutgoingNumber));
                }
            } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {
                if (incomingCallId != null) {
                    String endState = incomingActive ? "ended" : "missed";
                    listener.onCallState(incomingCallId, endState, incomingNumber, incomingName);
                    incomingCallId = null;
                    incomingNumber = null;
                    incomingName = null;
                    incomingActive = false;
                }
                if (pendingOutgoingCallId != null) {
                    listener.onCallState(pendingOutgoingCallId, "ended", pendingOutgoingNumber, lookupName(pendingOutgoingNumber));
                    pendingOutgoingCallId = null;
                    pendingOutgoingNumber = null;
                    pendingOutgoingActive = false;
                }
            }
        }
    };

    public TelephonyController(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.telecomManager = (TelecomManager) this.context.getSystemService(Context.TELECOM_SERVICE);
        this.telephonyManager = (TelephonyManager) this.context.getSystemService(Context.TELEPHONY_SERVICE);
    }

    public void start() {
        updateDefaultDialer();
    }

    public void stop() {
        unregisterPhoneReceiver();
    }

    public void updateDefaultDialer() {
        String pkg = null;
        if (telecomManager != null) {
            try {
                pkg = telecomManager.getDefaultDialerPackage();
            } catch (Exception ignored) {}
        }
        boolean nowDefault = context.getPackageName().equals(pkg);
        if (nowDefault == defaultDialer && phoneReceiverRegistered == !nowDefault) {
            return;
        }
        defaultDialer = nowDefault;
        if (defaultDialer) {
            unregisterPhoneReceiver();
        } else {
            registerPhoneReceiver();
        }
    }

    private void registerPhoneReceiver() {
        if (phoneReceiverRegistered) return;
        try {
            context.registerReceiver(phoneStateReceiver, new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED));
            phoneReceiverRegistered = true;
        } catch (Exception exception) {
            AppLog.e("Phone state receiver failed", exception);
        }
    }

    private void unregisterPhoneReceiver() {
        if (!phoneReceiverRegistered) return;
        try {
            context.unregisterReceiver(phoneStateReceiver);
        } catch (Exception ignored) {}
        phoneReceiverRegistered = false;
    }

    public boolean dial(String callId, String number) {
        if (telecomManager == null) {
            AppPrefs.setError(context, "Telecom service is not available");
            return false;
        }
        try {
            pendingOutgoingCallId = callId;
            pendingOutgoingNumber = number;
            pendingOutgoingActive = false;
            Intent intent = new Intent();
            Uri uri = Uri.fromParts("tel", number, null);
            android.os.Bundle extras = new android.os.Bundle();
            android.os.Bundle outgoing = new android.os.Bundle();
            outgoing.putString("roham_call_id", callId);
            extras.putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, outgoing);
            PhoneAccountHandle account = null;
            try {
                account = telecomManager.getUserSelectedOutgoingPhoneAccount();
                if (account == null) {
                    List<PhoneAccountHandle> accounts = telecomManager.getCallCapablePhoneAccounts();
                    if (accounts != null && !accounts.isEmpty()) {
                        account = accounts.get(0);
                    }
                }
            } catch (Exception ignored) {}
            if (account != null) {
                extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account);
            }
            telecomManager.placeCall(uri, extras);
            return true;
        } catch (Exception exception) {
            AppLog.e("placeCall failed", exception);
            pendingOutgoingCallId = null;
            pendingOutgoingNumber = null;
            pendingOutgoingActive = false;
            AppPrefs.setError(context, "Call failed: " + exception.getMessage());
            return false;
        }
    }

    public void answer(String callId) {
        try {
            if (defaultDialer && InCallServiceImpl.isAvailable()) {
                InCallServiceImpl.answer(callId);
                return;
            }
            if (telecomManager != null) {
                telecomManager.acceptRingingCall();
            }
        } catch (Exception exception) {
            AppLog.e("Answer failed", exception);
            AppPrefs.setError(context, "Could not answer: " + exception.getMessage());
        }
    }

    public void end(String callId, boolean reject) {
        try {
            if (defaultDialer && InCallServiceImpl.isAvailable()) {
                InCallServiceImpl.end(callId, reject);
                return;
            }
            if (telecomManager != null) {
                telecomManager.endCall();
            }
        } catch (Exception exception) {
            AppLog.e("End call failed", exception);
            AppPrefs.setError(context, "Could not end the call: " + exception.getMessage());
        }
    }

    public void hold(String callId, boolean hold) {
        try {
            if (defaultDialer && InCallServiceImpl.isAvailable()) {
                InCallServiceImpl.hold(callId, hold);
            }
        } catch (Exception exception) {
            AppLog.e("Hold failed", exception);
        }
    }

    public void dtmf(String callId, String digits) {
        try {
            if (defaultDialer && InCallServiceImpl.isAvailable()) {
                InCallServiceImpl.dtmf(callId, digits);
            }
        } catch (Exception exception) {
            AppLog.e("DTMF failed", exception);
        }
    }

    public void sendSms(String requestId, String number, String body) {
        SmsSender.send(context, requestId, number, body);
    }

    public JSONObject getDeviceStatus() {
        JSONObject status = new JSONObject();
        try {
            int battery = 0;
            boolean charging = false;
            Intent batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batteryIntent != null) {
                int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0) {
                    battery = Math.round(level * 100f / scale);
                }
                int chargeState = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                charging = chargeState == BatteryManager.BATTERY_STATUS_CHARGING ||
                        chargeState == BatteryManager.BATTERY_STATUS_FULL;
            }
            status.put("battery", battery);
            status.put("charging", charging);

            int signal = 0;
            String carrier = "";
            String network = "";
            String simState = "UNKNOWN";
            try {
                if (telephonyManager != null) {
                    SignalStrength strength = telephonyManager.getSignalStrength();
                    if (strength != null) {
                        signal = Math.max(0, Math.min(4, strength.getLevel()));
                    }
                    carrier = telephonyManager.getNetworkOperatorName();
                    network = networkName(telephonyManager.getDataNetworkType());
                    simState = simStateName(telephonyManager.getSimState());
                }
            } catch (Exception exception) {
                AppLog.d("Telephony status unavailable: " + exception.getMessage());
            }
            status.put("signal", signal);
            status.put("carrier", carrier == null ? "" : carrier);
            status.put("network", network == null ? "" : network);
            status.put("simState", simState == null ? "UNKNOWN" : simState);
            status.put("name", (Build.MANUFACTURER + " " + Build.MODEL).trim());
            status.put("audioMode", AppPrefs.getAudioMode(context));
            status.put("audioDetail", AppPrefs.getAudioDetail(context));
            status.put("l2capReady", AppPrefs.isL2capReady(context));
            boolean smsRole = isSmsRole();
            boolean dialerRole = isDialerRole();
            status.put("smsRole", smsRole);
            status.put("dialerRole", dialerRole);
            status.put("contactsPermission", hasPermission(android.Manifest.permission.READ_CONTACTS));
            AppPrefs.setRoles(context, smsRole, dialerRole);
        } catch (Exception exception) {
            AppLog.e("Device status failed", exception);
        }
        return status;
    }

    public JSONObject getContacts() {
        JSONObject result = new JSONObject();
        try {
            JSONArray array = new JSONArray();
            if (!hasPermission(android.Manifest.permission.READ_CONTACTS)) {
                result.put("contacts", array);
                result.put("permissionRequired", true);
                return result;
            }
            Map<String, ContactEntry> map = new LinkedHashMap<>();
            ContentResolver resolver = context.getContentResolver();
            String[] projection = new String[]{
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID
            };
            try (Cursor cursor = resolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    projection,
                    null,
                    null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC")) {
                if (cursor != null) {
                    int nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
                    int numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
                    int idIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID);
                    while (cursor.moveToNext() && map.size() < 1800) {
                        String name = nameIndex >= 0 ? cursor.getString(nameIndex) : null;
                        String number = numberIndex >= 0 ? cursor.getString(numberIndex) : null;
                        long contactId = idIndex >= 0 ? cursor.getLong(idIndex) : 0L;
                        if (name == null || name.trim().isEmpty() || number == null || number.trim().isEmpty()) continue;
                        String id = String.valueOf(contactId);
                        ContactEntry entry = map.get(id);
                        if (entry == null) {
                            entry = new ContactEntry(id, name.trim());
                            map.put(id, entry);
                        }
                        entry.numbers.add(number.trim());
                    }
                }
            }
            List<ContactEntry> entries = new ArrayList<>(map.values());
            Collections.sort(entries, (a, b) -> a.name.compareToIgnoreCase(b.name));
            for (ContactEntry entry : entries) {
                JSONObject object = new JSONObject();
                object.put("id", entry.id);
                object.put("name", entry.name);
                JSONArray numbers = new JSONArray();
                for (String number : entry.numbers) {
                    numbers.put(number);
                    nameCache.put(normalizeNumber(number), entry.name);
                }
                object.put("numbers", numbers);
                array.put(object);
            }
            result.put("contacts", array);
            result.put("permissionRequired", false);
        } catch (Exception exception) {
            AppLog.e("Contacts query failed", exception);
            try {
                result.put("contacts", new JSONArray());
                result.put("permissionRequired", !hasPermission(android.Manifest.permission.READ_CONTACTS));
            } catch (Exception ignored) {}
        }
        return result;
    }

    public JSONObject getCallLog() {
        JSONObject result = new JSONObject();
        try {
            JSONArray array = new JSONArray();
            if (!hasPermission(android.Manifest.permission.READ_CALL_LOG)) {
                result.put("calls", array);
                return result;
            }
            ContentResolver resolver = context.getContentResolver();
            String[] projection = new String[]{
                    CallLog.Calls._ID,
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE,
                    CallLog.Calls.DURATION
            };
            try (Cursor cursor = resolver.query(
                    CallLog.Calls.CONTENT_URI,
                    projection,
                    null,
                    null,
                    CallLog.Calls.DATE + " DESC")) {
                if (cursor != null) {
                    int idIndex = cursor.getColumnIndex(CallLog.Calls._ID);
                    int numberIndex = cursor.getColumnIndex(CallLog.Calls.NUMBER);
                    int nameIndex = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME);
                    int typeIndex = cursor.getColumnIndex(CallLog.Calls.TYPE);
                    int dateIndex = cursor.getColumnIndex(CallLog.Calls.DATE);
                    int durationIndex = cursor.getColumnIndex(CallLog.Calls.DURATION);
                    int count = 0;
                    while (cursor.moveToNext() && count < 500) {
                        String number = numberIndex >= 0 ? cursor.getString(numberIndex) : null;
                        if (number == null) number = "";
                        JSONObject item = new JSONObject();
                        item.put("id", "cl-" + (idIndex >= 0 ? cursor.getLong(idIndex) : count));
                        item.put("number", number);
                        String name = nameIndex >= 0 ? cursor.getString(nameIndex) : null;
                        if (name != null && !name.isEmpty()) item.put("name", name);
                        int type = typeIndex >= 0 ? cursor.getInt(typeIndex) : CallLog.Calls.OUTGOING_TYPE;
                        String typeName;
                        if (type == CallLog.Calls.MISSED_TYPE) {
                            typeName = "missed";
                        } else if (type == CallLog.Calls.INCOMING_TYPE) {
                            typeName = "incoming";
                        } else {
                            typeName = "outgoing";
                        }
                        item.put("type", typeName);
                        item.put("ts", dateIndex >= 0 ? cursor.getLong(dateIndex) : 0L);
                        item.put("duration", durationIndex >= 0 ? cursor.getInt(durationIndex) : 0);
                        array.put(item);
                        count++;
                    }
                }
            }
            result.put("calls", array);
        } catch (Exception exception) {
            AppLog.e("Call log query failed", exception);
            try {
                result.put("calls", new JSONArray());
            } catch (Exception ignored) {}
        }
        return result;
    }

    public JSONObject getSmsHistory() {
        JSONObject result = new JSONObject();
        try {
            JSONArray array = new JSONArray();
            if (!hasPermission(android.Manifest.permission.READ_SMS)) {
                result.put("messages", array);
                return result;
            }
            List<SMSItem> items = new ArrayList<>();
            ContentResolver resolver = context.getContentResolver();
            String[] projection = new String[]{"_id", "address", "body", "date", "type", "read"};
            try (Cursor cursor = resolver.query(
                    Uri.parse("content://sms"),
                    projection,
                    null,
                    null,
                    "date DESC")) {
                if (cursor != null) {
                    int idIndex = cursor.getColumnIndex("_id");
                    int addressIndex = cursor.getColumnIndex("address");
                    int bodyIndex = cursor.getColumnIndex("body");
                    int dateIndex = cursor.getColumnIndex("date");
                    int typeIndex = cursor.getColumnIndex("type");
                    int readIndex = cursor.getColumnIndex("read");
                    while (cursor.moveToNext() && items.size() < 650) {
                        String address = addressIndex >= 0 ? cursor.getString(addressIndex) : null;
                        String body = bodyIndex >= 0 ? cursor.getString(bodyIndex) : null;
                        if (address == null || address.isEmpty() || body == null) continue;
                        int type = typeIndex >= 0 ? cursor.getInt(typeIndex) : Telephony.Sms.MESSAGE_TYPE_INBOX;
                        boolean outgoing = type == Telephony.Sms.MESSAGE_TYPE_SENT ||
                                type == Telephony.Sms.MESSAGE_TYPE_OUTBOX ||
                                type == Telephony.Sms.MESSAGE_TYPE_FAILED ||
                                type == Telephony.Sms.MESSAGE_TYPE_QUEUED;
                        long id = idIndex >= 0 ? cursor.getLong(idIndex) : items.size();
                        long date = dateIndex >= 0 ? cursor.getLong(dateIndex) : 0L;
                        boolean read = readIndex >= 0 && cursor.getInt(readIndex) != 0;
                        items.add(new SMSItem(id, address, body, date, outgoing, read));
                    }
                }
            }
            Collections.reverse(items);
            Map<String, String> resolvedNames = new HashMap<>();
            for (SMSItem item : items) {
                JSONObject object = new JSONObject();
                object.put("id", "sms-" + item.id);
                object.put("number", item.address);
                String name;
                if (resolvedNames.containsKey(item.address)) {
                    name = resolvedNames.get(item.address);
                } else {
                    name = lookupName(item.address);
                    resolvedNames.put(item.address, name);
                }
                if (name != null && !name.isEmpty()) object.put("name", name);
                object.put("body", item.body);
                object.put("ts", item.date);
                object.put("outgoing", item.outgoing);
                object.put("read", item.read);
                array.put(object);
            }
            result.put("messages", array);
        } catch (Exception exception) {
            AppLog.e("SMS history query failed", exception);
            try {
                result.put("messages", new JSONArray());
            } catch (Exception ignored) {}
        }
        return result;
    }

    public String lookupName(String number) {
        if (number == null || number.isEmpty()) return null;
        String key = normalizeNumber(number);
        if (key.isEmpty()) return null;
        if (nameCache.containsKey(key)) {
            return nameCache.get(key);
        }
        String name = null;
        try {
            if (hasPermission(android.Manifest.permission.READ_CONTACTS)) {
                Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
                try (Cursor cursor = context.getContentResolver().query(
                        uri,
                        new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME},
                        null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        name = cursor.getString(0);
                    }
                }
            }
        } catch (Exception ignored) {}
        nameCache.put(key, name);
        return name;
    }

    private static String normalizeNumber(String number) {
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < number.length(); index++) {
            char character = number.charAt(index);
            if (Character.isDigit(character) || character == '+') {
                builder.append(character);
            }
        }
        return builder.toString();
    }

    private boolean isSmsRole() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager roles = context.getSystemService(RoleManager.class);
                return roles != null && roles.isRoleHeld(RoleManager.ROLE_SMS);
            }
        } catch (Exception ignored) {}
        return false;
    }

    private boolean isDialerRole() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager roles = context.getSystemService(RoleManager.class);
                return roles != null && roles.isRoleHeld(RoleManager.ROLE_DIALER);
            }
        } catch (Exception ignored) {}
        return false;
    }

    private boolean hasPermission(String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private static String simStateName(int state) {
        switch (state) {
            case TelephonyManager.SIM_STATE_READY:
                return "READY";
            case TelephonyManager.SIM_STATE_ABSENT:
                return "ABSENT";
            case TelephonyManager.SIM_STATE_PIN_REQUIRED:
                return "PIN_REQUIRED";
            case TelephonyManager.SIM_STATE_PUK_REQUIRED:
                return "PUK_REQUIRED";
            case TelephonyManager.SIM_STATE_NETWORK_LOCKED:
                return "NETWORK_LOCKED";
            case TelephonyManager.SIM_STATE_NOT_READY:
                return "NOT_READY";
            case TelephonyManager.SIM_STATE_PERM_DISABLED:
                return "PERM_DISABLED";
            case TelephonyManager.SIM_STATE_CARD_IO_ERROR:
                return "CARD_IO_ERROR";
            default:
                return "UNKNOWN";
        }
    }

    private static String networkName(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_LTE:
                return "LTE";
            case TelephonyManager.NETWORK_TYPE_NR:
                return "5G";
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_UMTS:
                return "3G";
            case TelephonyManager.NETWORK_TYPE_EDGE:
            case TelephonyManager.NETWORK_TYPE_GPRS:
                return "2G";
            case TelephonyManager.NETWORK_TYPE_GSM:
                return "GSM";
            case TelephonyManager.NETWORK_TYPE_UNKNOWN:
            default:
                return "";
        }
    }

    private static final class ContactEntry {
        final String id;
        final String name;
        final List<String> numbers = new ArrayList<>();

        ContactEntry(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    private static final class SMSItem {
        final long id;
        final String address;
        final String body;
        final long date;
        final boolean outgoing;
        final boolean read;

        SMSItem(long id, String address, String body, long date, boolean outgoing, boolean read) {
            this.id = id;
            this.address = address;
            this.body = body;
            this.date = date;
            this.outgoing = outgoing;
            this.read = read;
        }
    }
}
