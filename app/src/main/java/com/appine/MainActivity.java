package com.appine;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.appine.icon.IconSwitcher;
import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ubuntu.SandboxTimeZone;
import com.appine.rootfs.UbuntuInstaller;
import com.appine.terminal.TerminalBridge;
import com.appine.ui.UiTheme;
import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Terminal-first host: the terminal owns the screen, the drawer owns sessions/settings,
 * and the service owns the actual PTY sessions.
 */
public class MainActivity extends Activity implements Host {
    private static final String PREFS = "appine_ui";
    private static final String PREF_FONT = "font_size";
    private static final String PREF_KEEP_SCREEN = "keep_screen";
    private static final String PREF_CURRENT = "current_session";
    private static final String PREF_NOTIF_ASKED = "notif_asked";
    private static final int REQUEST_NOTIFICATIONS = 7;
    private static final int MIN_FONT = 8;
    private static final int MAX_FONT = 32;
    /** Terminal text size in pixels (TerminalView.setTextSize takes px). */
    private static final int DEFAULT_FONT = 20;
    private static final int LEGACY_DEFAULT_FONT = 13;
    private static final String PREF_FONT_MIGRATED = "font_size_scaled_v2";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<TerminalService.SessionRecord> sessions = new ArrayList<>();

    private DrawerLayout drawerLayout;
    private RightSidebar rightSidebar;
    private ListView sessionList;
    private SessionAdapter sessionAdapter;
    private TerminalView terminalView;
    private TerminalBridge terminalBridge;
    private TextView overlay;
    private TextView drawerStatus;
    private TextView sessionCount;
    private TextView btnCtrl;
    private TextView btnAlt;
    private TextView btnKeepScreen;
    private FrameLayout onboardingOverlay;
    private ProgressBar onboardingProgress;
    private TextView onboardingStatus;
    private TextView onboardingPercent;
    private TextView onboardingMetric;
    private TextView onboardingLogButton;
    private TextView onboardingCancel;
    private TextView onboardingRetry;
    private ScrollView onboardingLogScroll;
    private TextView onboardingLog;
    private TextView onboardingCopyLog;
    private final StringBuilder installLog = new StringBuilder();
    private final SimpleDateFormat logTime = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private boolean onboardingLogOpen;

    private TerminalService service;
    private boolean bound;
    private String currentSessionId;
    private int fontSize = DEFAULT_FONT;
    private int appliedFontSize = -1;
    private SharedPreferences preferences;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            TerminalService.LocalBinder localBinder = (TerminalService.LocalBinder) binder;
            service = localBinder.getService();
            bound = true;
            service.setListener(serviceListener);
            service.setActivityClient(terminalBridge);
            refreshSessions();
            if (sessions.isEmpty() && !service.isCreating()) {
                createSession();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            service = null;
            showOverlay("Terminal service stopped", true);
        }
    };

    private final TerminalService.Listener serviceListener = new TerminalService.Listener() {
        @Override
        public void onSessionsChanged() {
            runOnUiThread(MainActivity.this::refreshSessions);
        }

        @Override
        public void onEngineStatus(String message, boolean error) {
            runOnUiThread(() -> {
                drawerStatus.setText(message == null || message.isEmpty()
                        ? I18n.get(I18n.Key.STATUS_READY) : message);
                if (error && !UbuntuInstaller.isInstalled(MainActivity.this)) {
                    showInstallFailure(message);
                    return;
                }
                if (message != null && !message.isEmpty()) {
                    showOverlay(message, error);
                } else if (!sessions.isEmpty()) {
                    hideOverlay();
                } else if (service != null && !service.isCreating()) {
                    showOverlay(I18n.get(I18n.Key.OVERLAY_NO_SESSION), false);
                }
            });
        }

        @Override
        public void onInstallProgress(int percent, String message) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                onboardingOverlay.setVisibility(View.VISIBLE);
                setDrawersLocked(true);
                onboardingStatus.setText(message == null || message.isEmpty()
                        ? "准备中" : message);
                onboardingRetry.setVisibility(View.GONE);
                onboardingCancel.setVisibility(View.VISIBLE);
                onboardingProgress.setIndeterminate(percent <= 0);
                if (percent > 0) {
                    onboardingProgress.setProgress(Math.max(0, Math.min(100, percent)));
                    onboardingPercent.setText(percent + "%");
                } else {
                    onboardingPercent.setText("");
                }
            });
        }

        @Override
        public void onInstallBytes(long done, long total, long bytesPerSecond) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (total <= 0) {
                    onboardingMetric.setText("");
                } else {
                    String text = formatBytes(done) + " / " + formatBytes(total);
                    if (bytesPerSecond > 0) text += " · " + formatBytes(bytesPerSecond) + "/s";
                    onboardingMetric.setText(text);
                }
            });
        }

        @Override
        public void onInstallLog(String line) {
            runOnUiThread(() -> appendInstallLog(line));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_main);

        I18n.init(this);
        I18n.setLanguage(this, I18n.Language.ZH_CN);
        IconSwitcher.sync(this);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        fontSize = preferences.getInt(PREF_FONT, DEFAULT_FONT);
        if (!preferences.getBoolean(PREF_FONT_MIGRATED, false)) {
            // 1.0.21 raised the default terminal font from 13px to 20px (1.5x).
            // Carry over anyone still sitting on the old default exactly once.
            if (fontSize == LEGACY_DEFAULT_FONT) {
                fontSize = DEFAULT_FONT;
                preferences.edit().putInt(PREF_FONT, fontSize).apply();
            }
            preferences.edit().putBoolean(PREF_FONT_MIGRATED, true).apply();
        }
        currentSessionId = preferences.getString(PREF_CURRENT, null);

        bindViews();
        setupTerminal();
        setupDrawer();
        buildKeybar();
        updateUiTexts();
        applyFontSize();
        applyKeepScreen();
        requestNotificationPermission();
        onboardingRetry.setOnClickListener(v -> retryInstallation());
        onboardingLogButton.setOnClickListener(v -> setOnboardingLogOpen(!onboardingLogOpen));
        onboardingCancel.setOnClickListener(v -> cancelInstallation());
        onboardingCopyLog.setOnClickListener(v -> copyInstallLog());
        boolean installed = UbuntuInstaller.isInstalled(this);
        Log.i("MainActivity", "onCreate: ubuntuInstalled=" + installed);
        if (installed) {
            onboardingOverlay.setVisibility(View.GONE);
            showOverlay(I18n.get(I18n.Key.OVERLAY_STARTING), false);
        } else {
            showOnboarding();
        }
        startAndBindService();
    }

    private void bindViews() {
        drawerLayout = findViewById(R.id.drawer_layout);
        sessionList = findViewById(R.id.session_list);
        terminalView = findViewById(R.id.terminal_view);
        overlay = findViewById(R.id.tv_overlay);
        drawerStatus = findViewById(R.id.tv_drawer_status);
        sessionCount = findViewById(R.id.tv_session_count);
        btnCtrl = null;
        btnAlt = null;
        btnKeepScreen = findViewById(R.id.btn_keep_screen);
        onboardingOverlay = findViewById(R.id.onboarding_overlay);
        onboardingProgress = findViewById(R.id.onboarding_progress);
        onboardingStatus = findViewById(R.id.onboarding_status);
        onboardingPercent = findViewById(R.id.onboarding_percent);
        onboardingMetric = findViewById(R.id.onboarding_metric);
        onboardingLogButton = findViewById(R.id.onboarding_log_button);
        onboardingCancel = findViewById(R.id.onboarding_cancel);
        onboardingRetry = findViewById(R.id.onboarding_retry);
        onboardingLogScroll = findViewById(R.id.onboarding_log_scroll);
        onboardingLog = findViewById(R.id.onboarding_log);
        onboardingCopyLog = findViewById(R.id.onboarding_copy_log);
    }

    private void setupTerminal() {
        terminalBridge = new TerminalBridge(this);
        terminalBridge.setTerminalView(terminalView);
        terminalBridge.setHost(increase -> adjustFont(increase ? 1 : -1));
        terminalBridge.setCallback(new TerminalBridge.SessionCallback() {
            @Override
            public void onTitleChanged(String title) {
                main.post(MainActivity.this::refreshSessions);
            }

            @Override
            public void onSessionFinished(int exitCode) {
                main.post(() -> {
                    if (sessions.isEmpty()) {
                        showOverlay(I18n.get(I18n.Key.OVERLAY_NO_SESSION), false);
                    }
                });
            }
        });
        terminalView.setBackgroundColor(Color.parseColor(UiTheme.C_BG));
        terminalView.requestFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void setupDrawer() {
        sessionAdapter = new SessionAdapter();
        sessionList.setAdapter(sessionAdapter);
        sessionList.setOnItemClickListener((parent, view, position, id) -> {
            TerminalService.SessionRecord record = sessionAdapter.getItem(position);
            attachSession(record);
            drawerLayout.closeDrawers();
        });
        sessionList.setOnItemLongClickListener((parent, view, position, id) -> {
            showSessionMenu(sessionAdapter.getItem(position));
            return true;
        });

        TextView btnNew = findViewById(R.id.btn_new_session);
        TextView btnKeyboard = findViewById(R.id.btn_keyboard);
        TextView btnExit = findViewById(R.id.btn_exit);
        TextView btnMore = findViewById(R.id.btn_more);

        styleDrawerButton(btnNew);
        styleDrawerButton(btnKeyboard);
        styleDrawerButton(btnKeepScreen);
        styleDrawerButton(btnExit);
        styleDrawerButton(btnMore);

        btnNew.setOnClickListener(v -> createSession());
        btnKeyboard.setOnClickListener(v -> toggleKeyboard());
        btnKeepScreen.setOnClickListener(v -> toggleKeepScreen());
        btnExit.setOnClickListener(v -> exitApp());
        btnMore.setOnClickListener(v -> startActivity(new Intent(this, MoreActivity.class)));

        drawerLayout.setScrimColor(0x99000000);
        drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerSlide(View drawerView, float slideOffset) {
                if (slideOffset <= 0.01f) return;
                if (drawerView.getId() == R.id.right_drawer) {
                    drawerLayout.closeDrawer(GravityCompat.START);
                } else {
                    drawerLayout.closeDrawer(GravityCompat.END);
                }
            }

            @Override
            public void onDrawerOpened(View drawerView) {
                if (drawerView.getId() == R.id.right_drawer) {
                    drawerLayout.closeDrawer(GravityCompat.START);
                } else {
                    drawerLayout.closeDrawer(GravityCompat.END);
                }
            }
        });
        rightSidebar = new RightSidebar(this,
                findViewById(R.id.right_tab_rail), findViewById(R.id.right_content), this);
    }

    /** Only one drawer may be open, and both stay locked until the terminal is ready. */
    private void setDrawersLocked(boolean locked) {
        int mode = locked
                ? DrawerLayout.LOCK_MODE_LOCKED_CLOSED
                : DrawerLayout.LOCK_MODE_UNLOCKED;
        drawerLayout.setDrawerLockMode(mode, GravityCompat.START);
        drawerLayout.setDrawerLockMode(mode, GravityCompat.END);
    }

    private void buildKeybar() {
        LinearLayout keybar = findViewById(R.id.keybar);
        keybar.removeAllViews();
        addKeyRow(keybar, "ESC", "/", "-", "HOME", "↑", "END", "PGUP");
        addKeyRow(keybar, "TAB", "CTRL", "ALT", "←", "↓", "→", "PGDN");
    }

    private void addKeyRow(LinearLayout parent, String... labels) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), 0, dp(2), 0);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        row.setLayoutParams(rowParams);
        for (String label : labels) {
            TextView key = createKey(label);
            LinearLayout.LayoutParams keyParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            keyParams.setMargins(dp(1), dp(1), dp(1), dp(1));
            key.setLayoutParams(keyParams);
            row.addView(key);
        }
        parent.addView(row);
    }

    private TextView createKey(String label) {
        TextView key = new TextView(this);
        key.setText(label);
        key.setTextSize(10f);
        key.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        key.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        key.setGravity(Gravity.CENTER);
        key.setIncludeFontPadding(false);
        key.setPadding(dp(2), 0, dp(2), 0);
        key.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 4));
        key.setClickable(true);
        key.setFocusable(true);
        if ("CTRL".equals(label)) btnCtrl = key;
        if ("ALT".equals(label)) btnAlt = key;
        key.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            handleKey(label);
        });
        if ("-".equals(label)) {
            key.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                handleKey("|");
                return true;
            });
        }
        return key;
    }

    private void handleKey(String key) {
        TerminalSession session = currentSession();
        switch (key) {
            case "ESC":
                terminalBridge.sendEscape(session);
                break;
            case "TAB":
                terminalBridge.sendTab(session);
                break;
            case "CTRL":
                terminalBridge.toggleControlKey();
                updateModifierStyles();
                break;
            case "ALT":
                terminalBridge.toggleAltKey();
                updateModifierStyles();
                break;
            case "/":
                terminalBridge.sendString(session, "/");
                break;
            case "-":
                terminalBridge.sendString(session, "-");
                break;
            case "|":
                terminalBridge.sendString(session, "|");
                break;
            case "←":
                terminalBridge.sendArrowLeft(session);
                break;
            case "↑":
                terminalBridge.sendArrowUp(session);
                break;
            case "↓":
                terminalBridge.sendArrowDown(session);
                break;
            case "→":
                terminalBridge.sendArrowRight(session);
                break;
            case "HOME":
                terminalBridge.sendString(session, "\u001B[H");
                break;
            case "END":
                terminalBridge.sendString(session, "\u001B[F");
                break;
            case "PGUP":
                terminalBridge.sendString(session, "\u001B[5~");
                break;
            case "PGDN":
                terminalBridge.sendString(session, "\u001B[6~");
                break;
            default:
                break;
        }
    }

    private void updateModifierStyles() {
        styleModifier(btnCtrl, terminalBridge.isControlKeyActive(), UiTheme.C_BLUE_BG, UiTheme.C_BLUE);
        styleModifier(btnAlt, terminalBridge.isAltKeyActive(), UiTheme.C_PURPLE_BG, UiTheme.C_PURPLE);
    }

    private void styleModifier(TextView key, boolean active, String activeBg, String activeStroke) {
        if (key == null) return;
        if (active) {
            key.setTextColor(Color.parseColor(activeStroke));
            key.setBackground(UiTheme.roundRect(this, activeBg, activeStroke, 1, 4));
        } else {
            key.setTextColor(Color.parseColor(UiTheme.C_TEXT));
            key.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 4));
        }
    }

    private TerminalSession currentSession() {
        return terminalView.getCurrentSession();
    }

    private void toggleKeyboard() {
        terminalView.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.toggleSoftInput(InputMethodManager.SHOW_IMPLICIT, 0);
        }
    }

    private void adjustFont(int delta) {
        fontSize = Math.max(MIN_FONT, Math.min(MAX_FONT, fontSize + delta));
        preferences.edit().putInt(PREF_FONT, fontSize).apply();
        applyFontSize();
    }

    private void applyFontSize() {
        if (appliedFontSize == fontSize) return;
        appliedFontSize = fontSize;
        terminalView.setTextSize(fontSize);
    }

    private void toggleKeepScreen() {
        boolean keep = !preferences.getBoolean(PREF_KEEP_SCREEN, false);
        preferences.edit().putBoolean(PREF_KEEP_SCREEN, keep).apply();
        applyKeepScreen();
    }

    private void applyKeepScreen() {
        boolean keep = preferences.getBoolean(PREF_KEEP_SCREEN, false);
        if (keep) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        btnKeepScreen.setText(I18n.get(I18n.Key.BTN_KEEP_SCREEN) + (keep ? "  ✓" : ""));
    }

    private void showOnboarding() {
        onboardingOverlay.setVisibility(View.VISIBLE);
        setDrawersLocked(true);
        onboardingStatus.setText("准备中");
        onboardingPercent.setText("");
        onboardingMetric.setText("");
        onboardingRetry.setVisibility(View.GONE);
        onboardingCancel.setVisibility(View.VISIBLE);
        onboardingLogButton.setVisibility(View.VISIBLE);
        onboardingProgress.setIndeterminate(true);
        onboardingProgress.setProgress(0);
        installLog.setLength(0);
        onboardingLog.setText("");
        setOnboardingLogOpen(false);
    }

    private void retryInstallation() {
        onboardingRetry.setVisibility(View.GONE);
        showOnboarding();
        if (service == null) {
            showOverlay("Terminal service is not connected", true);
            return;
        }
        createSession();
    }

    private void cancelInstallation() {
        if (service == null) return;
        onboardingCancel.setVisibility(View.GONE);
        onboardingStatus.setText("正在取消…");
        service.cancelInstallation();
    }

    private void showInstallFailure(String message) {
        boolean cancelled = message != null && message.contains("取消");
        onboardingStatus.setText(cancelled ? "已取消" : "安装失败");
        onboardingPercent.setText("");
        onboardingMetric.setText("");
        onboardingProgress.setIndeterminate(false);
        onboardingProgress.setProgress(0);
        onboardingCancel.setVisibility(View.GONE);
        onboardingRetry.setVisibility(View.VISIBLE);
        setOnboardingLogOpen(true);
    }

    private void appendInstallLog(String line) {
        if (line == null || line.trim().isEmpty()) return;
        String stamp = logTime.format(new Date());
        installLog.append(stamp).append("  ").append(line.trim()).append('\n');
        if (installLog.length() > 24_000) {
            int cut = installLog.length() - 24_000;
            int newline = installLog.indexOf("\n", cut);
            if (newline >= 0) installLog.delete(0, newline + 1);
        }
        onboardingLog.setText(installLog.toString());
        onboardingLogButton.setVisibility(View.VISIBLE);
        if (onboardingLogOpen) {
            onboardingLogScroll.post(() ->
                    onboardingLogScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void setOnboardingLogOpen(boolean open) {
        onboardingLogOpen = open;
        onboardingLogScroll.setVisibility(open ? View.VISIBLE : View.GONE);
        onboardingLogButton.setText(open ? "收起日志" : "查看日志");
        onboardingCopyLog.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) {
            onboardingLogScroll.post(() ->
                    onboardingLogScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void copyInstallLog() {
        ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) return;
        manager.setPrimaryClip(ClipData.newPlainText("Appine install log",
                installLog.length() == 0 ? onboardingLog.getText().toString() : installLog.toString()));
        Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
    }

    private String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
    }

    private void startAndBindService() {
        Intent intent = new Intent(this, TerminalService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        bindService(intent, connection, BIND_AUTO_CREATE);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(PREF_NOTIF_ASKED, false)) return;
        prefs.edit().putBoolean(PREF_NOTIF_ASKED, true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NOTIFICATIONS && service != null) {
            service.refreshNotification();
        }
    }

    private void refreshSessions() {
        if (isFinishing() || isDestroyed()) return;
        if (service == null) return;
        List<TerminalService.SessionRecord> latest = service.getSessions();
        sessions.clear();
        sessions.addAll(latest);
        sessionAdapter.setItems(sessions, currentSessionId);
        sessionCount.setText(I18n.get(I18n.Key.DRAWER_SESSIONS) + " (" + sessions.size() + ")");

        if (!sessions.isEmpty()) {
            onboardingOverlay.setVisibility(View.GONE);
            setDrawersLocked(false);
        } else if (!UbuntuInstaller.isInstalled(this)) {
            showOnboarding();
        }

        if (currentSessionId != null && findSession(currentSessionId) == null) {
            currentSessionId = null;
            preferences.edit().remove(PREF_CURRENT).apply();
            terminalView.attachSession(null);
        }

        if (sessions.isEmpty()) {
            terminalView.attachSession(null);
            if (service.isCreating()) {
                showOverlay(I18n.get(I18n.Key.OVERLAY_STARTING), false);
            } else {
                showOverlay(I18n.get(I18n.Key.OVERLAY_NO_SESSION), false);
            }
            return;
        }

        TerminalService.SessionRecord selected = currentSessionId == null ? null : findSession(currentSessionId);
        if (selected == null) selected = sessions.get(sessions.size() - 1);
        attachSession(selected);
    }

    private TerminalService.SessionRecord findSession(String id) {
        for (TerminalService.SessionRecord record : sessions) {
            if (record.id.equals(id)) return record;
        }
        return null;
    }

    private void attachSession(TerminalService.SessionRecord record) {
        if (record == null) {
            terminalView.attachSession(null);
            currentSessionId = null;
            preferences.edit().remove(PREF_CURRENT).apply();
            return;
        }
        if (record.id.equals(currentSessionId) && terminalView.getCurrentSession() == record.session) {
            sessionAdapter.setSelected(currentSessionId);
            hideOverlay();
            return;
        }
        terminalView.attachSession(record.session);
        applyFontSize();
        terminalView.requestFocus();
        currentSessionId = record.id;
        preferences.edit().putString(PREF_CURRENT, record.id).apply();
        sessionAdapter.setSelected(currentSessionId);
        onboardingOverlay.setVisibility(View.GONE);
        setDrawersLocked(false);
        hideOverlay();
    }

    private void createSession() {
        if (service == null) {
            showOverlay("Terminal service is not connected", true);
            return;
        }
        if (UbuntuInstaller.isInstalled(this)) {
            showOverlay(I18n.get(I18n.Key.OVERLAY_STARTING), false);
        } else {
            showOnboarding();
        }
        service.createSession(null, new TerminalService.SessionCallback() {
            @Override
            public void onCreated(TerminalService.SessionRecord record) {
                main.post(() -> {
                    refreshSessions();
                    attachSession(record);
                    drawerLayout.closeDrawers();
                });
            }

            @Override
            public void onError(String message) {
                main.post(() -> {
                    if (UbuntuInstaller.isInstalled(MainActivity.this)) {
                        showOverlay(message, true);
                    } else {
                        showInstallFailure(message);
                    }
                });
            }
        });
    }

    private void showSessionMenu(TerminalService.SessionRecord record) {
        if (record == null) return;
        new AlertDialog.Builder(this)
                .setTitle(record.label)
                .setItems(new String[]{"Rename", "Close"}, (dialog, which) -> {
                    if (which == 0) showRenameDialog(record);
                    else closeSession(record);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRenameDialog(TerminalService.SessionRecord record) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(record.label);
        input.setSelection(input.getText().length());
        input.setInputType(EditorInfo.TYPE_CLASS_TEXT);
        FrameLayout container = new FrameLayout(this);
        int padding = dp(16);
        container.setPadding(padding, padding / 2, padding, 0);
        container.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("Rename session")
                .setView(container)
                .setPositiveButton("OK", (dialog, which) -> {
                    if (service != null) service.renameSession(record.id, input.getText().toString());
                    refreshSessions();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void closeSession(TerminalService.SessionRecord record) {
        if (record == null) return;
        boolean wasCurrent = record.id.equals(currentSessionId);
        if (service != null) service.closeSession(record.id);
        if (wasCurrent) {
            currentSessionId = null;
            terminalView.attachSession(null);
            preferences.edit().remove(PREF_CURRENT).apply();
        }
        sessionAdapter.setSelected(currentSessionId);
        refreshSessions();
    }

    private void exitApp() {
        if (service != null) service.closeAllSessions();
        if (bound) {
            try {
                unbindService(connection);
            } catch (Exception ignored) {
            }
            bound = false;
        }
        stopService(new Intent(this, TerminalService.class));
        finish();
    }

    private void updateUiTexts() {
        TextView title = findViewById(R.id.tv_drawer_title);
        title.setText(I18n.get(I18n.Key.APP_TITLE));
        TextView btnNew = findViewById(R.id.btn_new_session);
        TextView btnKeyboard = findViewById(R.id.btn_keyboard);
        TextView btnExit = findViewById(R.id.btn_exit);
        btnNew.setText(I18n.get(I18n.Key.BTN_NEW_SESSION));
        btnKeyboard.setText(I18n.get(I18n.Key.BTN_KEYBOARD));
        btnExit.setText(I18n.get(I18n.Key.BTN_EXIT));
        btnKeepScreen.setText(I18n.get(I18n.Key.BTN_KEEP_SCREEN)
                + (preferences.getBoolean(PREF_KEEP_SCREEN, false) ? "  ✓" : ""));
        sessionCount.setText(I18n.get(I18n.Key.DRAWER_SESSIONS) + " (" + sessions.size() + ")");
        if (drawerStatus.getText() == null || drawerStatus.getText().length() == 0) {
            drawerStatus.setText(I18n.get(I18n.Key.STATUS_READY));
        }
    }

    private void styleDrawerButton(TextView button) {
        button.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        button.setTextSize(11f);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 6));
        button.setPadding(dp(8), dp(7), dp(8), dp(7));
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        button.setIncludeFontPadding(false);
    }

    private void showOverlay(String message, boolean error) {
        if (message == null || message.isEmpty()) {
            hideOverlay();
            return;
        }
        overlay.setText(message);
        overlay.setTextColor(Color.parseColor(error ? UiTheme.C_RED : UiTheme.C_TEXT));
        overlay.setBackground(UiTheme.roundRect(this,
                error ? UiTheme.C_RED_BG : UiTheme.C_SURFACE,
                error ? UiTheme.C_RED : UiTheme.C_BORDER, 1, 6));
        overlay.setVisibility(View.VISIBLE);
    }

    private void hideOverlay() {
        overlay.setVisibility(View.GONE);
    }

    private int dp(int value) {
        return UiTheme.dp(this, value);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (service != null) {
            service.setActivityClient(terminalBridge);
            service.setListener(serviceListener);
            refreshSessions();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        SandboxTimeZone.ensure(this);
        if (terminalView.getCurrentSession() != null) {
            terminalView.onScreenUpdated();
        }
    }

    @Override
    protected void onDestroy() {
        if (bound) {
            try {
                if (service != null) {
                    service.setActivityClient(null);
                    service.setListener(null);
                }
                unbindService(connection);
            } catch (Exception ignored) {
            }
            bound = false;
        }
        sidebarCommands.shutdownNow();
        if (rightSidebar != null) rightSidebar.release();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void runInTerminal(String command) {
        runInTerminal(command, true);
    }

    @Override
    public void runInTerminal(String command, boolean enter) {
        if (command == null || command.trim().isEmpty()) return;
        final String line = enter && !command.endsWith("\n") ? command + "\n" : command;
        runOnUiThread(() -> {
            TerminalSession session = terminalView.getCurrentSession();
            if (session != null && session.isRunning()) {
                byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
                session.write(bytes, 0, bytes.length);
                terminalView.requestFocus();
                return;
            }
            if (service == null) {
                toast("终端服务未连接");
                return;
            }
            service.createSession(null, new TerminalService.SessionCallback() {
                @Override
                public void onCreated(TerminalService.SessionRecord record) {
                    main.post(() -> {
                        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
                        record.session.write(bytes, 0, bytes.length);
                        refreshSessions();
                        attachSession(record);
                    });
                }

                @Override
                public void onError(String message) {
                    main.post(() -> toast(message));
                }
            });
        });
    }

    @Override
    public int sessionCount() {
        if (service != null) return service.getSessions().size();
        return sessions.size();
    }

    private final java.util.concurrent.ExecutorService sidebarCommands =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    @Override
    public void runCommand(String command, java.util.function.BiConsumer<Integer, String> callback) {
        if (command == null || command.trim().isEmpty()) {
            if (callback != null) callback.accept(64, "空命令");
            return;
        }
        sidebarCommands.execute(() -> {
            int exit;
            String output;
            try {
                com.appine.ubuntu.UbuntuShell.Result result =
                        com.appine.ubuntu.UbuntuShell.exec(MainActivity.this, command, 15, true, null);
                exit = result.exitCode;
                output = result.output;
            } catch (Throwable failure) {
                exit = -1;
                output = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            }
            final int code = exit;
            final String text = output;
            main.post(() -> {
                if (callback != null) callback.accept(code, text);
            });
        });
    }

    @Override
    public void runDetached(String command) {
        if (command == null || command.trim().isEmpty()) return;
        new Thread(() -> {
            try {
                com.appine.ubuntu.UbuntuShell.Task task =
                        com.appine.ubuntu.UbuntuShell.start(MainActivity.this, command, false, null);
                task.waitFor();
            } catch (Throwable failure) {
                android.util.Log.w("MainActivity", "detached command failed", failure);
            }
        }, "appine-service").start();
    }

    @Override
    public void toast(String text) {
        if (text == null || text.isEmpty()) return;
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
    }

    @Override
    public void onBackPressed() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
            drawerLayout.closeDrawers();
            return;
        }
        if (drawerLayout.isDrawerOpen(GravityCompat.END)) {
            drawerLayout.closeDrawer(GravityCompat.END);
            return;
        }
        if (terminalView.isSelectingText()) {
            terminalView.stopTextSelectionMode();
            return;
        }
        moveTaskToBack(true);
    }

    private final class SessionAdapter extends BaseAdapter {
        private final List<TerminalService.SessionRecord> items = new ArrayList<>();
        private String selectedId;

        void setItems(List<TerminalService.SessionRecord> records, String selectedId) {
            items.clear();
            items.addAll(records);
            this.selectedId = selectedId;
            notifyDataSetChanged();
        }

        void setSelected(String selectedId) {
            this.selectedId = selectedId;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public TerminalService.SessionRecord getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = getLayoutInflater().inflate(R.layout.item_session, parent, false);
            }
            TerminalService.SessionRecord record = getItem(position);
            TextView title = view.findViewById(R.id.session_title);
            TextView subtitle = view.findViewById(R.id.session_subtitle);
            title.setText(record.label);
            String detail = record.title;
            if (detail == null || detail.isEmpty()) {
                detail = record.isRunning()
                        ? (record.session == null ? "" : "PID " + record.session.getPid())
                        : "Exited" + (record.exitStatus >= 0 ? " (" + record.exitStatus + ")" : "");
            }
            subtitle.setText(detail);
            boolean selected = record.id.equals(selectedId);
            if (selected) {
                view.setBackground(UiTheme.roundRect(MainActivity.this,
                        UiTheme.C_SURFACE_ALT, UiTheme.C_BLUE, 1, 6));
            } else {
                view.setBackgroundColor(Color.TRANSPARENT);
            }
            title.setTextColor(Color.parseColor(record.isRunning() ? UiTheme.C_TEXT : UiTheme.C_DIM));
            subtitle.setTextColor(Color.parseColor(selected ? UiTheme.C_BLUE : UiTheme.C_DIM));
            return view;
        }
    }
}
