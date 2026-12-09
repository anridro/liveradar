package io.github.anridro.liveradar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** После перезагрузки и обновления приложения — снова включить фоновые проверки. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        CheckJob.schedule(context);
        LiveWidget.updateAll(context);
    }
}
