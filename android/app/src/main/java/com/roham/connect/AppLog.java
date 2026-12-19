package com.roham.connect;

import android.util.Log;

public final class AppLog {
    private static final String TAG = "RohamConnect";

    private AppLog() {}

    public static void d(String message) {
        Log.d(TAG, message);
    }

    public static void e(String message) {
        Log.e(TAG, message);
    }

    public static void e(String message, Throwable throwable) {
        Log.e(TAG, message, throwable);
    }
}
