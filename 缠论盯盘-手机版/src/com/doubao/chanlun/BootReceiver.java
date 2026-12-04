package com.doubao.chanlun;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (Store.auto(c)) {
            try { RefreshService.startAuto(c); } catch (Exception ignore) { }
            AlarmReceiver.schedule(c);
        }
        WidgetProvider.updateAll(c);
    }
}
