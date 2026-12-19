package com.roham.connect;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class MmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        RohamService.start(context);
    }
}
