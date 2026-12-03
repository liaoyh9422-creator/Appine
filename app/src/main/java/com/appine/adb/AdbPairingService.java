package com.appine.adb;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;

import androidx.core.app.RemoteInput;

/**
 * Foreground notification that asks for the Wireless debugging pairing code. It exists so the
 * user can pull down the notification shade while the Settings pairing dialog stays open.
 */
public class AdbPairingService extends Service {
    private static final String TAG = "AppineAdbPairing";
    public static final String ACTION_STOP = "com.appine.adb.action.STOP";
    public static final String ACTION_CODE = "com.appine.adb.action.CODE";

    @Override
    public void onCreate() {
        super.onCreate();
        AdbConnectManager.init(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AdbConnectManager manager = AdbConnectManager.get(this);
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            manager.stopPairing(this);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        startForeground(AdbConnectManager.PAIRING_NOTIFICATION_ID, manager.pairingNotification());

        if (intent != null && ACTION_CODE.equals(intent.getAction())) {
            Bundle results = RemoteInput.getResultsFromIntent(intent);
            if (results != null) {
                CharSequence text = results.getCharSequence(AdbConnectManager.KEY_PAIRING_CODE);
                if (text != null) manager.submitPairingCode(this, text.toString());
            }
            // Replace the input action with the "pairing…" state right away.
            manager.notifyPairingState();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
