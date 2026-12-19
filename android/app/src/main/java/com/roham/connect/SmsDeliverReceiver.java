package com.roham.connect;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsMessage;

public final class SmsDeliverReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            SmsMessage[] messages = android.provider.Telephony.Sms.Intents.getMessagesFromIntent(intent);
            SmsIngestor.ingest(context, messages);
        } catch (Exception exception) {
            AppLog.e("SMS delivery failed", exception);
        }
        RohamService.start(context);
    }
}
