package com.roham.connect;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 1001;
    private static final int REQUEST_SMS_ROLE = 1002;
    private static final int REQUEST_DIALER_ROLE = 1003;
    private static final int REQUEST_BLUETOOTH = 1004;

    private static final int BG = Color.parseColor("#071018");
    private static final int CARD = Color.parseColor("#10202C");
    private static final int CARD_ALT = Color.parseColor("#0C1822");
    private static final int ACCENT = Color.parseColor("#1E88FF");
    private static final int TEAL = Color.parseColor("#00C8B4");
    private static final int GREEN = Color.parseColor("#2BC96A");
    private static final int ORANGE = Color.parseColor("#FF9B3D");
    private static final int RED = Color.parseColor("#F2545B");
    private static final int TEXT = Color.parseColor("#F4F8FC");
    private static final int MUTED = Color.parseColor("#9FB3C8");
    private static final int LINE = Color.parseColor("#1C3040");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences preferences;
    private SharedPreferences.OnSharedPreferenceChangeListener preferenceListener;

    private TextView statusTitle;
    private TextView statusDetail;
    private TextView pinText;
    private TextView bluetoothName;
    private TextView permissionText;
    private TextView smsRoleText;
    private TextView dialerRoleText;
    private TextView serviceText;
    private TextView batteryText;
    private TextView audioText;
    private TextView shizukuText;
    private TextView simText;
    private TextView backgroundText;
    private TextView errorText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        preferences = AppPrefs.prefs(this);
        setContentView(buildUi());
        preferenceListener = (sharedPreferences, key) -> refreshUi();
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        refreshUi();
        RohamService.start(this);
        ensureBluetooth();
        requestMissingPermissions(false);
        handler.postDelayed(this::refreshLoop, 1200);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
        if (preferences != null) {
            preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        }
        RohamService.start(this);
    }

    @Override
    protected void onDestroy() {
        if (preferences != null && preferenceListener != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void refreshLoop() {
        if (!isFinishing()) {
            refreshUi();
            handler.postDelayed(this::refreshLoop, 1500);
        }
    }

    private View buildUi() {
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(BG);
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(36));
        scrollView.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        TextView brand = text("ROHAM", 30, Color.WHITE, Typeface.BOLD);
        brand.setLetterSpacing(0.08f);
        root.addView(brand);

        TextView brandConnect = text("Connect", 30, TEAL, Typeface.BOLD);
        brandConnect.setLetterSpacing(0.08f);
        root.addView(brandConnect);

        TextView tagline = text("Your tablet's SIM, ready for your iPhone", 14, MUTED, Typeface.NORMAL);
        LinearLayout.LayoutParams taglineParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        taglineParams.topMargin = dp(4);
        taglineParams.bottomMargin = dp(18);
        root.addView(tagline, taglineParams);

        root.addView(statusCard());
        root.addView(errorCard());
        root.addView(permissionsCard());
        root.addView(rolesCard());
        root.addView(backgroundCard());
        root.addView(audioCard());
        root.addView(simCard());
        root.addView(footer());
        return scrollView;
    }

    private View statusCard() {
        LinearLayout card = card();
        TextView title = text("Bridge", 13, MUTED, Typeface.BOLD);
        title.setLetterSpacing(0.08f);
        title.setAllCaps(true);
        card.addView(title);

        statusTitle = text("Waiting for your iPhone", 22, TEXT, Typeface.BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.topMargin = dp(8);
        card.addView(statusTitle, titleParams);

        statusDetail = text("Keep Bluetooth on and open ROHAM Connect on your iPhone.", 14, MUTED, Typeface.NORMAL);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(4);
        card.addView(statusDetail, detailParams);

        LinearLayout pinBox = new LinearLayout(this);
        pinBox.setOrientation(LinearLayout.VERTICAL);
        pinBox.setGravity(Gravity.CENTER_HORIZONTAL);
        pinBox.setPadding(dp(16), dp(16), dp(16), dp(14));
        pinBox.setBackground(rounded(CARD_ALT, 18, LINE));
        LinearLayout.LayoutParams pinBoxParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pinBoxParams.topMargin = dp(16);
        card.addView(pinBox, pinBoxParams);

        TextView pinLabel = text("PAIRING PIN", 11, MUTED, Typeface.BOLD);
        pinLabel.setLetterSpacing(0.12f);
        pinBox.addView(pinLabel);

        pinText = text("000000", 40, TEXT, Typeface.BOLD);
        pinText.setLetterSpacing(0.14f);
        pinText.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        LinearLayout.LayoutParams pinParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pinParams.topMargin = dp(4);
        pinBox.addView(pinText, pinParams);

        TextView pinHint = text("Enter this code in ROHAM Connect on the iPhone", 12, MUTED, Typeface.NORMAL);
        pinHint.setGravity(Gravity.CENTER);
        pinBox.addView(pinHint);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams nameRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameRowParams.topMargin = dp(14);
        card.addView(nameRow, nameRowParams);

        TextView bluetoothLabel = text("Bluetooth advertising as", 13, MUTED, Typeface.NORMAL);
        nameRow.addView(bluetoothLabel);
        bluetoothName = text("ROHAM-0000", 13, TEAL, Typeface.BOLD);
        LinearLayout.LayoutParams bluetoothParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bluetoothParams.leftMargin = dp(8);
        nameRow.addView(bluetoothName, bluetoothParams);

        Button newPin = button("New pairing PIN", false);
        LinearLayout.LayoutParams newPinParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        newPinParams.topMargin = dp(14);
        card.addView(newPin, newPinParams);
        newPin.setOnClickListener(v -> {
            Intent intent = new Intent(this, RohamService.class);
            intent.putExtra(RohamService.EXTRA_ACTION, RohamService.ACTION_NEW_PIN);
            startForegroundService(intent);
            AppPrefs.clearError(this);
            handler.postDelayed(this::refreshUi, 200);
        });
        return card;
    }

    private View errorCard() {
        LinearLayout card = card();
        card.setBackground(rounded(Color.parseColor("#25141A"), 20, Color.parseColor("#44232B")));
        errorText = text("", 13, Color.parseColor("#FFB4B9"), Typeface.NORMAL);
        errorText.setVisibility(View.GONE);
        card.addView(errorText);
        return card;
    }

    private View permissionsCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("Permissions"));
        permissionText = text("", 14, TEXT, Typeface.NORMAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(10);
        card.addView(permissionText, params);

        Button grant = button("Grant missing permissions", true);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        buttonParams.topMargin = dp(12);
        card.addView(grant, buttonParams);
        grant.setOnClickListener(v -> requestMissingPermissions(true));
        return card;
    }

    private View rolesCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("Phone roles"));
        smsRoleText = roleRow(card, "Default SMS app");
        dialerRoleText = roleRow(card, "Default dialer");

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsParams.topMargin = dp(12);
        card.addView(buttons, buttonsParams);

        Button sms = button("Set as SMS app", false);
        LinearLayout.LayoutParams smsParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        smsParams.rightMargin = dp(5);
        buttons.addView(sms, smsParams);
        sms.setOnClickListener(v -> requestRole(RoleManager.ROLE_SMS, REQUEST_SMS_ROLE));

        Button dialer = button("Set as dialer", false);
        LinearLayout.LayoutParams dialerParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        dialerParams.leftMargin = dp(5);
        buttons.addView(dialer, dialerParams);
        dialer.setOnClickListener(v -> requestRole(RoleManager.ROLE_DIALER, REQUEST_DIALER_ROLE));

        TextView hint = text("The SMS role is required to receive texts on the iPhone. The dialer role enables full call controls such as hold and keypad.", 12, MUTED, Typeface.NORMAL);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = dp(10);
        card.addView(hint, hintParams);
        return card;
    }

    private View backgroundCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("Reliability"));
        serviceText = text("", 14, TEXT, Typeface.NORMAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(10);
        card.addView(serviceText, params);

        backgroundText = text("", 13, MUTED, Typeface.NORMAL);
        LinearLayout.LayoutParams bgParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bgParams.topMargin = dp(6);
        card.addView(backgroundText, bgParams);

        Button battery = button("Allow background running", true);
        LinearLayout.LayoutParams batteryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        batteryParams.topMargin = dp(12);
        card.addView(battery, batteryParams);
        battery.setOnClickListener(v -> openBatterySettings());

        Button huawei = button("Huawei auto-start settings", false);
        LinearLayout.LayoutParams huaweiParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        huaweiParams.topMargin = dp(8);
        card.addView(huawei, huaweiParams);
        huawei.setOnClickListener(v -> openHuaweiStartup());

        Button settings = button("Android app settings", false);
        LinearLayout.LayoutParams settingsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        settingsParams.topMargin = dp(8);
        card.addView(settings, settingsParams);
        settings.setOnClickListener(v -> openAppSettings());
        return card;
    }

    private View audioCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("Call audio"));
        audioText = text("", 14, TEXT, Typeface.NORMAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(10);
        card.addView(audioText, params);

        shizukuText = text("", 13, MUTED, Typeface.NORMAL);
        LinearLayout.LayoutParams shizukuParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shizukuParams.topMargin = dp(6);
        card.addView(shizukuText, shizukuParams);

        Button grant = button("Grant Shizuku access", true);
        LinearLayout.LayoutParams grantParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        grantParams.topMargin = dp(12);
        card.addView(grant, grantParams);
        grant.setOnClickListener(v -> requestShizuku());

        Button open = button("Open Shizuku", false);
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        openParams.topMargin = dp(8);
        card.addView(open, openParams);
        open.setOnClickListener(v -> openShizuku());

        TextView hint = text("On Android 10, full two-way call audio needs Shizuku or root. Install Shizuku on the tablet, start it once with ADB, then grant access here.", 12, MUTED, Typeface.NORMAL);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = dp(10);
        card.addView(hint, hintParams);
        return card;
    }

    private View simCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("SIM and device"));
        batteryText = text("", 14, TEXT, Typeface.NORMAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(10);
        card.addView(batteryText, params);
        simText = text("", 13, MUTED, Typeface.NORMAL);
        LinearLayout.LayoutParams simParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        simParams.topMargin = dp(6);
        card.addView(simText, simParams);
        return card;
    }

    private View footer() {
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        TextView brand = text("ROHAM Connect 1.0.0", 12, MUTED, Typeface.NORMAL);
        brand.setGravity(Gravity.CENTER);
        footer.addView(brand);
        return footer;
    }

    private TextView roleRow(LinearLayout parent, String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(8);
        parent.addView(row, rowParams);
        TextView title = text(label, 14, TEXT, Typeface.NORMAL);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = text("", 13, MUTED, Typeface.BOLD);
        row.addView(value);
        return value;
    }

    private void refreshUi() {
        if (statusTitle == null) return;
        String connection = AppPrefs.getConnection(this);
        String detail = AppPrefs.getDetail(this);
        if ("connected".equals(connection)) {
            statusTitle.setText("Connected to your iPhone");
            statusTitle.setTextColor(GREEN);
            statusDetail.setText("The encrypted Bluetooth link is active. Calls and texts are ready.");
        } else if ("error".equals(connection)) {
            statusTitle.setText("Bluetooth needs attention");
            statusTitle.setTextColor(ORANGE);
            statusDetail.setText(detail == null || detail.isEmpty() ? "Open Bluetooth settings and try again." : detail);
        } else {
            statusTitle.setText("Waiting for your iPhone");
            statusTitle.setTextColor(TEXT);
            statusDetail.setText("Keep Bluetooth on and open ROHAM Connect on your iPhone.");
        }
        pinText.setText(AppPrefs.getPin(this));
        bluetoothName.setText("ROHAM-" + shortId());

        String error = AppPrefs.getLastError(this);
        if (error != null && !error.trim().isEmpty()) {
            errorText.setText(error.trim());
            errorText.setVisibility(View.VISIBLE);
        } else {
            errorText.setVisibility(View.GONE);
        }

        ArrayList<String> missing = missingPermissions();
        if (missing.isEmpty()) {
            permissionText.setText("All required permissions are granted.");
            permissionText.setTextColor(GREEN);
        } else {
            permissionText.setText(missing.size() + " permission" + (missing.size() == 1 ? "" : "s") + " still missing. Tap below to grant them.");
            permissionText.setTextColor(ORANGE);
        }

        RoleManager roles = getSystemService(RoleManager.class);
        boolean smsHeld = roles != null && roles.isRoleHeld(RoleManager.ROLE_SMS);
        boolean dialerHeld = roles != null && roles.isRoleHeld(RoleManager.ROLE_DIALER);
        smsRoleText.setText(smsHeld ? "Active" : "Not set");
        smsRoleText.setTextColor(smsHeld ? GREEN : ORANGE);
        dialerRoleText.setText(dialerHeld ? "Active" : "Optional");
        dialerRoleText.setTextColor(dialerHeld ? GREEN : MUTED);

        serviceText.setText(AppPrefs.isServiceRunning(this) ? "Foreground bridge service is running." : "Bridge service is starting…");
        serviceText.setTextColor(AppPrefs.isServiceRunning(this) ? GREEN : MUTED);

        PowerManager power = getSystemService(PowerManager.class);
        boolean ignoring = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        backgroundText.setText(ignoring ? "Battery optimisation is off for ROHAM Connect." : "Battery optimisation is on. Android may pause Bluetooth in the background.");
        backgroundText.setTextColor(ignoring ? GREEN : MUTED);

        String audioMode = AppPrefs.getAudioMode(this);
        String audioDetail = AppPrefs.getAudioDetail(this);
        if ("full".equals(audioMode)) {
            audioText.setText("Full call audio is active. " + (audioDetail == null ? "" : audioDetail));
            audioText.setTextColor(GREEN);
        } else if ("limited".equals(audioMode)) {
            audioText.setText("Limited call audio. " + (audioDetail == null ? "" : audioDetail));
            audioText.setTextColor(ORANGE);
        } else {
            audioText.setText("Call audio starts when a call is active.");
            audioText.setTextColor(MUTED);
        }
        updateShizukuText();

        int battery = 0;
        boolean charging = false;
        Intent batteryIntent = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batteryIntent != null) {
            int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) battery = Math.round(level * 100f / scale);
            int state = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            charging = state == BatteryManager.BATTERY_STATUS_CHARGING || state == BatteryManager.BATTERY_STATUS_FULL;
        }
        batteryText.setText("Battery " + battery + "%" + (charging ? " · charging" : "") + " · " + Build.MANUFACTURER + " " + Build.MODEL);
        batteryText.setTextColor(battery <= 20 && !charging ? RED : TEXT);

        TelephonyManager tm = getSystemService(TelephonyManager.class);
        if (tm != null) {
            String carrier = tm.getNetworkOperatorName();
            int signal = 0;
            try {
                SignalStrength strength = tm.getSignalStrength();
                if (strength != null) signal = Math.max(0, Math.min(4, strength.getLevel()));
            } catch (Exception ignored) {}
            String network = networkName(tm.getDataNetworkType());
            String sim = simState(tm.getSimState());
            simText.setText("Carrier " + (carrier == null || carrier.isEmpty() ? "unknown" : carrier) +
                    " · Signal " + signal + "/4" +
                    (network.isEmpty() ? "" : " · " + network) +
                    " · SIM " + sim);
        } else {
            simText.setText("Telephony service is not available.");
        }
    }

    private void updateShizukuText() {
        if (!isShizukuInstalled()) {
            shizukuText.setText("Shizuku is not installed. Install it for full call audio.");
            shizukuText.setTextColor(ORANGE);
            return;
        }
        try {
            if (!Shizuku.pingBinder()) {
                shizukuText.setText("Shizuku is installed but not running. Start it once with ADB or root.");
                shizukuText.setTextColor(ORANGE);
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                shizukuText.setText("Shizuku is running and ROHAM Connect has access.");
                shizukuText.setTextColor(GREEN);
            } else {
                shizukuText.setText("Shizuku is running. Grant access to enable full call audio.");
                shizukuText.setTextColor(ORANGE);
            }
        } catch (Exception exception) {
            shizukuText.setText("Shizuku is installed but its service is not ready.");
            shizukuText.setTextColor(ORANGE);
        }
    }

    private void requestMissingPermissions(boolean force) {
        ArrayList<String> missing = missingPermissions();
        if (missing.isEmpty()) {
            refreshUi();
            return;
        }
        requestPermissions(missing.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    private ArrayList<String> missingPermissions() {
        ArrayList<String> missing = new ArrayList<>();
        String[] required = new String[]{
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.ANSWER_PHONE_CALLS,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.WRITE_CALL_LOG,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.READ_SMS,
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_MMS,
                Manifest.permission.RECEIVE_WAP_PUSH,
                Manifest.permission.RECORD_AUDIO
        };
        for (String permission : required) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                missing.add(permission);
            }
        }
        return missing;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSIONS) {
            refreshUi();
            RohamService.start(this);
        }
    }

    private void requestRole(String role, int requestCode) {
        RoleManager manager = getSystemService(RoleManager.class);
        if (manager == null) {
            showMessage("Phone roles", "Role Manager is not available on this Android version.");
            return;
        }
        if (!manager.isRoleAvailable(role)) {
            showMessage("Phone roles", "This role is not available on this device.");
            return;
        }
        if (manager.isRoleHeld(role)) {
            refreshUi();
            return;
        }
        startActivityForResult(manager.createRequestRoleIntent(role), requestCode);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_SMS_ROLE || requestCode == REQUEST_DIALER_ROLE || requestCode == REQUEST_BLUETOOTH) {
            handler.postDelayed(() -> {
                refreshUi();
                Intent intent = new Intent(this, RohamService.class);
                intent.putExtra(RohamService.EXTRA_ACTION, RohamService.ACTION_REFRESH);
                startForegroundService(intent);
            }, 350);
        }
    }

    private void ensureBluetooth() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            showMessage("Bluetooth", "Bluetooth is not available on this tablet.");
            return;
        }
        if (!adapter.isEnabled()) {
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_BLUETOOTH);
            } catch (Exception ignored) {}
        }
    }

    private void openBatterySettings() {
        try {
            PowerManager power = getSystemService(PowerManager.class);
            if (power != null && power.isIgnoringBatteryOptimizations(getPackageName())) {
                openAppSettings();
                return;
            }
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception exception) {
            openAppSettings();
        }
    }

    private void openHuaweiStartup() {
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
            ));
            startActivity(intent);
        } catch (Exception exception) {
            openAppSettings();
        }
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception ignored) {}
    }

    private void openShizuku() {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch != null) {
                startActivity(launch);
            } else {
                showMessage("Shizuku", "Install Shizuku on the tablet, then start it once with ADB or root.");
            }
        } catch (Exception exception) {
            showMessage("Shizuku", "Install Shizuku on the tablet, then start it once with ADB or root.");
        }
    }

    private void requestShizuku() {
        if (!isShizukuInstalled()) {
            showMessage("Shizuku", "Shizuku is not installed. Install Shizuku from shizuku.rikka.app or a trusted APK mirror, then start it once with ADB.");
            return;
        }
        try {
            if (!Shizuku.pingBinder()) {
                showMessage("Shizuku", "Shizuku is installed but not running. Open Shizuku and start it once with ADB or root, then come back.");
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                showMessage("Shizuku", "ROHAM Connect already has Shizuku access.");
                return;
            }
            Shizuku.requestPermission(2001);
            showMessage("Shizuku", "Approve the ROHAM Connect request in Shizuku. Full call audio will be ready for the next call.");
        } catch (Exception exception) {
            showMessage("Shizuku", "Shizuku did not answer. Open Shizuku once, then try again.");
        }
        handler.postDelayed(this::refreshUi, 700);
    }

    private boolean isShizukuInstalled() {
        try {
            getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private String shortId() {
        String id = AppPrefs.getDeviceId(this).replaceAll("[^A-Za-z0-9]", "");
        String suffix = id.length() >= 4 ? id.substring(id.length() - 4) : "0000";
        return suffix.toUpperCase();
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
            default:
                return "";
        }
    }

    private static String simState(int state) {
        switch (state) {
            case TelephonyManager.SIM_STATE_READY:
                return "ready";
            case TelephonyManager.SIM_STATE_ABSENT:
                return "absent";
            case TelephonyManager.SIM_STATE_PIN_REQUIRED:
                return "PIN required";
            case TelephonyManager.SIM_STATE_PUK_REQUIRED:
                return "PUK required";
            case TelephonyManager.SIM_STATE_NETWORK_LOCKED:
                return "network locked";
            default:
                return "not ready";
        }
    }

    private void showMessage(String title, String message) {
        new android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show();
    }

    private LinearLayout card() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(18), dp(18), dp(18), dp(18));
        layout.setBackground(rounded(CARD, 24, LINE));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(14);
        layout.setLayoutParams(params);
        return layout;
    }

    private TextView sectionTitle(String value) {
        TextView title = text(value, 13, MUTED, Typeface.BOLD);
        title.setAllCaps(true);
        title.setLetterSpacing(0.08f);
        return title;
    }

    private TextView text(String value, int sizeSp, int color, int style) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif", style));
        view.setLineSpacing(0f, 1.12f);
        return view;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        button.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        button.setTextColor(primary ? Color.WHITE : TEXT);
        button.setBackground(rounded(primary ? ACCENT : CARD_ALT, 14, primary ? ACCENT : LINE));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setStateListAnimator(null);
        button.setElevation(0);
        return button;
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        drawable.setStroke(Math.max(1, dp(1)), stroke);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
