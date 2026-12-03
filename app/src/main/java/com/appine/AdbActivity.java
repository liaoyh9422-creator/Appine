package com.appine;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import com.appine.device.DeviceAccess;

/** Old ADB entry point: the ADB screen now lives with Shizuku and Root in DeviceAccessActivity. */
public class AdbActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DeviceAccess.init(this);
        DeviceAccess.setMode(this, DeviceAccess.Mode.ADB);
        startActivity(new Intent(this, DeviceAccessActivity.class));
        finish();
    }
}
