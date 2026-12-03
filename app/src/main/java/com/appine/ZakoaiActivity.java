package com.appine;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.appine.ui.UiTheme;
import com.appine.zakoai.ZakoaiService;

/**
 * Manual start/stop page for the bundled zakoai-proxy. The console opens in the system
 * browser so the web app keeps its normal cookie/localStorage behaviour.
 */
public class ZakoaiActivity extends Activity {
    private static final String CONSOLE_URL = "http://127.0.0.1:1990/";

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView statusView;
    private TextView logView;
    private TextView startButton;
    private TextView stopButton;
    private ZakoaiService service;
    private boolean bound;

    private final ZakoaiService.Listener listener = () -> runOnUiThread(this::render);

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((ZakoaiService.LocalBinder) binder).getService();
            bound = true;
            service.setListener(listener);
            render();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            service = null;
            render();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_zakoai);

        statusView = findViewById(R.id.tv_zakoai_status);
        logView = findViewById(R.id.tv_zakoai_log);
        startButton = findViewById(R.id.btn_zakoai_start);
        stopButton = findViewById(R.id.btn_zakoai_stop);
        TextView openButton = findViewById(R.id.btn_zakoai_open);
        TextView back = findViewById(R.id.btn_zakoai_back);

        statusView.setTextColor(android.graphics.Color.parseColor(UiTheme.C_TEXT));
        logView.setTextColor(android.graphics.Color.parseColor(UiTheme.C_DIM));
        back.setOnClickListener(v -> finish());
        startButton.setOnClickListener(v -> startService(ZakoaiService.ACTION_START));
        stopButton.setOnClickListener(v -> stopService());
        openButton.setOnClickListener(v -> openConsole());
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        bindService(new Intent(this, ZakoaiService.class), connection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        if (bound) {
            ZakoaiService current = service;
            if (current != null) current.setListener(null);
            unbindService(connection);
            bound = false;
            service = null;
        }
        super.onStop();
    }

    private void startService(String action) {
        Intent intent = new Intent(this, ZakoaiService.class).setAction(action);
        ContextCompat.startForegroundService(this, intent);
    }

    private void stopService() {
        ZakoaiService current = service;
        if (current != null) current.stopProxy();
        startService(ZakoaiService.ACTION_STOP);
    }

    private void openConsole() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(CONSOLE_URL)));
        } catch (ActivityNotFoundException failure) {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private void render() {
        ZakoaiService current = service;
        if (current == null) {
            statusView.setText("服务未连接");
            startButton.setEnabled(true);
            stopButton.setEnabled(false);
            return;
        }
        statusView.setText(current.getStatus());
        startButton.setEnabled(!current.isRunning() && !current.isPreparing());
        stopButton.setEnabled(current.isRunning() || current.isPreparing());
        startButton.setAlpha(startButton.isEnabled() ? 1f : 0.45f);
        stopButton.setAlpha(stopButton.isEnabled() ? 1f : 0.45f);

        String log = current.getLog();
        if (log == null || log.isEmpty()) {
            logView.setText("等待启动…");
        } else {
            logView.setText(log);
        }
        if (logView.getParent() instanceof View) {
            ((View) logView.getParent()).post(() -> {
                View parent = (View) logView.getParent();
                if (parent instanceof android.widget.ScrollView) {
                    ((android.widget.ScrollView) parent).fullScroll(View.FOCUS_DOWN);
                }
            });
        }
    }
}
