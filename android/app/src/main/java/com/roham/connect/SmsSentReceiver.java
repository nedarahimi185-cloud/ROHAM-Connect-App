package com.roham.connect;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class SmsSentReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String requestId = intent.getStringExtra("requestId");
        int partIndex = intent.getIntExtra("partIndex", 0);
        if (requestId != null) {
            SmsSender.onPartResult(context, requestId, partIndex, getResultCode());
        }
        RohamService.start(context);
    }
}
