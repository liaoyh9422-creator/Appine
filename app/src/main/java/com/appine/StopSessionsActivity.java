package com.appine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;

/**
 * Translucent confirmation opened from the terminal notification's stop action.
 * Closing all sessions is destructive, so it always asks first.
 */
public class StopSessionsActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.notification_stop_confirm_title)
                .setMessage(R.string.notification_stop_confirm_message)
                .setPositiveButton(R.string.notification_stop, (d, which) -> {
                    startService(new Intent(this, TerminalService.class)
                            .setAction(TerminalService.ACTION_STOP));
                    finish();
                })
                .setNegativeButton(android.R.string.cancel, (d, which) -> finish())
                .setOnCancelListener(d -> finish())
                .create();
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
    }
}
