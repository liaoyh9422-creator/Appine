package com.appine;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationManagerCompat;

import com.appine.adb.AdbConnectManager;
import com.appine.device.DeviceAccess;
import com.appine.device.RootShell;
import com.appine.device.ShizukuShell;
import com.appine.ui.UiTheme;

import java.util.List;

/**
 * Device access, laid out like AntiGem's ADB Connect screen: one mode picker and, for each mode,
 * a status card and numbered steps. ADB uses Ubuntu's adb, Shizuku uses its user service, Root
 * uses the phone's su.
 */
public class DeviceAccessActivity extends Activity {
    private static final int REQ_NOTIFICATIONS = 101;

    private AdbConnectManager adb;
    private AdbConnectManager.Listener adbListener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int tick;

    private TextView modeAdb;
    private TextView modeShizuku;
    private TextView modeRoot;
    private TextView modeHint;
    private TextView modeTerminal;
    private LinearLayout adbSection;
    private LinearLayout shizukuSection;
    private LinearLayout rootSection;

    private TextView adbIcon;
    private TextView adbStatusTitle;
    private TextView adbStatusSub;
    private TextView btnAdbRefresh;
    private TextView adbMessage;
    private TextView step1Num;
    private TextView step1Badge;
    private TextView adbState;
    private TextView adbVersion;
    private TextView btnAdbInstall;
    private ProgressBar adbInstallProgress;
    private TextView adbInstallLog;
    private TextView adbInstallError;
    private TextView step2Num;
    private TextView wirelessBadge;
    private TextView checkDevIcon;
    private TextView checkDevState;
    private TextView checkWirelessIcon;
    private TextView checkWirelessState;
    private TextView wirelessHint;
    private TextView btnOpenWireless;
    private TextView step3Num;
    private TextView step3Badge;
    private LinearLayout notificationWarning;
    private TextView btnAllowNotifications;
    private TextView pairingStatus;
    private TextView btnStartPairing;
    private TextView btnStopPairing;
    private TextView btnOpenWirelessPair;
    private TextView btnToggleManual;
    private LinearLayout manualPairing;
    private EditText manualPort;
    private EditText manualCode;
    private TextView btnPairManual;
    private TextView step4Num;
    private TextView connectBadge;
    private EditText adbHost;
    private EditText adbPort;
    private TextView btnConnect;
    private TextView btnCancelConnect;
    private TextView btnDisconnect;
    private TextView connectBusy;
    private Switch switchAutoReconnect;
    private Switch switchAutoWireless;
    private TextView autoWirelessWarning;
    private TextView idleLabel;
    private LinearLayout idleChoices;
    private TextView adbDevicesTitle;
    private LinearLayout adbDevices;
    private TextView adbTerminalHint;

    private TextView shizukuIcon;
    private TextView shizukuStatusTitle;
    private TextView shizukuStatusSub;
    private TextView stepShizuku1Num;
    private TextView stepShizuku1Badge;
    private TextView btnInstallShizuku;
    private TextView stepShizuku2Num;
    private TextView stepShizuku2Badge;
    private TextView btnStartShizuku;
    private TextView stepShizuku3Num;
    private TextView stepShizuku3Badge;
    private TextView shizukuDenied;
    private TextView btnAllowShizuku;
    private TextView btnRunShizuku;
    private TextView shizukuTestResult;
    private TextView shizukuTerminalHint;

    private TextView rootIcon;
    private TextView rootStatusTitle;
    private TextView rootStatusSub;
    private TextView stepRootBadge;
    private TextView rootMessage;
    private TextView btnCheckRoot;
    private TextView btnRunRoot;
    private TextView rootTestResult;
    private TextView rootTerminalHint;

    private boolean devOptionsOn;
    private boolean wirelessOn;
    private boolean notificationsOn;
    private boolean manualOpen;
    private boolean hostInitialized;
    private boolean rootChecking;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_device_access);
        DeviceAccess.init(this);
        adb = AdbConnectManager.get(this);

        bindViews();
        styleStaticViews();
        bindActions();

        adbListener = this::renderAdb;
        updateSystemBits();
        render();
        if (DeviceAccess.getMode() == DeviceAccess.Mode.ADB) adb.refreshAndConnect(true);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        adb.addListener(adbListener);
        handler.post(ticker);
    }

    @Override
    protected void onStop() {
        adb.removeListener(adbListener);
        handler.removeCallbacks(ticker);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateSystemBits();
        render();
        // Pick up an adb or plugin change made while this screen was in the background.
        if (DeviceAccess.getMode() == DeviceAccess.Mode.ADB
                && !Boolean.TRUE.equals(adb.getState().installing)) {
            adb.refresh(true);
        }
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick++;
            updateSystemBits();
            if (DeviceAccess.getMode() == DeviceAccess.Mode.ADB) {
                AdbConnectManager.State state = adb.getState();
                if (tick % 4 == 0 && Boolean.TRUE.equals(state.adbInstalled)
                        && state.busy == null && !state.installing) {
                    adb.refresh(true);
                }
            }
            render();
            handler.postDelayed(this, 1500);
        }
    };

    private void bindViews() {
        modeAdb = findViewById(R.id.mode_adb);
        modeShizuku = findViewById(R.id.mode_shizuku);
        modeRoot = findViewById(R.id.mode_root);
        modeHint = findViewById(R.id.tv_mode_hint);
        modeTerminal = findViewById(R.id.tv_mode_terminal);
        adbSection = findViewById(R.id.adb_section);
        shizukuSection = findViewById(R.id.shizuku_section);
        rootSection = findViewById(R.id.root_section);

        adbIcon = findViewById(R.id.tv_adb_icon);
        adbStatusTitle = findViewById(R.id.tv_adb_status_title);
        adbStatusSub = findViewById(R.id.tv_adb_status_sub);
        btnAdbRefresh = findViewById(R.id.btn_adb_refresh);
        adbMessage = findViewById(R.id.tv_adb_message);
        step1Num = findViewById(R.id.step1_num);
        step1Badge = findViewById(R.id.step1_badge);
        adbState = findViewById(R.id.tv_adb_state);
        adbVersion = findViewById(R.id.tv_adb_version);
        btnAdbInstall = findViewById(R.id.btn_adb_install);
        adbInstallProgress = findViewById(R.id.pb_adb_install);
        adbInstallLog = findViewById(R.id.tv_adb_install_log);
        adbInstallError = findViewById(R.id.tv_adb_install_error);
        step2Num = findViewById(R.id.step2_num);
        wirelessBadge = findViewById(R.id.tv_wireless_badge);
        checkDevIcon = findViewById(R.id.check_dev_icon);
        checkDevState = findViewById(R.id.check_dev_state);
        checkWirelessIcon = findViewById(R.id.check_wireless_icon);
        checkWirelessState = findViewById(R.id.check_wireless_state);
        wirelessHint = findViewById(R.id.tv_wireless_hint);
        btnOpenWireless = findViewById(R.id.btn_open_wireless);
        step3Num = findViewById(R.id.step3_num);
        step3Badge = findViewById(R.id.tv_pairing_badge);
        notificationWarning = findViewById(R.id.layout_notification_warning);
        btnAllowNotifications = findViewById(R.id.btn_allow_notifications);
        pairingStatus = findViewById(R.id.tv_pairing_status);
        btnStartPairing = findViewById(R.id.btn_start_pairing);
        btnStopPairing = findViewById(R.id.btn_stop_pairing);
        btnOpenWirelessPair = findViewById(R.id.btn_open_wireless_pair);
        btnToggleManual = findViewById(R.id.btn_toggle_manual);
        manualPairing = findViewById(R.id.manual_pairing);
        manualPort = findViewById(R.id.et_manual_port);
        manualCode = findViewById(R.id.et_manual_code);
        btnPairManual = findViewById(R.id.btn_pair_manual);
        step4Num = findViewById(R.id.step4_num);
        connectBadge = findViewById(R.id.tv_connect_badge);
        adbHost = findViewById(R.id.et_adb_host);
        adbPort = findViewById(R.id.et_adb_port);
        btnConnect = findViewById(R.id.btn_connect);
        btnCancelConnect = findViewById(R.id.btn_cancel_connect);
        btnDisconnect = findViewById(R.id.btn_disconnect);
        connectBusy = findViewById(R.id.tv_connect_busy);
        switchAutoReconnect = findViewById(R.id.switch_auto_reconnect);
        switchAutoWireless = findViewById(R.id.switch_auto_wireless);
        autoWirelessWarning = findViewById(R.id.tv_auto_wireless_warning);
        idleLabel = findViewById(R.id.tv_idle_label);
        idleChoices = findViewById(R.id.idle_choices);
        adbDevicesTitle = findViewById(R.id.tv_adb_devices_title);
        adbDevices = findViewById(R.id.adb_devices);
        adbTerminalHint = findViewById(R.id.tv_adb_terminal_hint);

        shizukuIcon = findViewById(R.id.tv_shizuku_icon);
        shizukuStatusTitle = findViewById(R.id.tv_shizuku_status_title);
        shizukuStatusSub = findViewById(R.id.tv_shizuku_status_sub);
        stepShizuku1Num = findViewById(R.id.step_shizuku1_num);
        stepShizuku1Badge = findViewById(R.id.step_shizuku1_badge);
        btnInstallShizuku = findViewById(R.id.btn_install_shizuku);
        stepShizuku2Num = findViewById(R.id.step_shizuku2_num);
        stepShizuku2Badge = findViewById(R.id.step_shizuku2_badge);
        btnStartShizuku = findViewById(R.id.btn_start_shizuku);
        stepShizuku3Num = findViewById(R.id.step_shizuku3_num);
        stepShizuku3Badge = findViewById(R.id.step_shizuku3_badge);
        shizukuDenied = findViewById(R.id.tv_shizuku_denied);
        btnAllowShizuku = findViewById(R.id.btn_allow_shizuku);
        btnRunShizuku = findViewById(R.id.btn_run_shizuku);
        shizukuTestResult = findViewById(R.id.tv_shizuku_test_result);
        shizukuTerminalHint = findViewById(R.id.tv_shizuku_terminal_hint);

        rootIcon = findViewById(R.id.tv_root_icon);
        rootStatusTitle = findViewById(R.id.tv_root_status_title);
        rootStatusSub = findViewById(R.id.tv_root_status_sub);
        stepRootBadge = findViewById(R.id.step_root_badge);
        rootMessage = findViewById(R.id.tv_root_message);
        btnCheckRoot = findViewById(R.id.btn_check_root);
        btnRunRoot = findViewById(R.id.btn_run_root);
        rootTestResult = findViewById(R.id.tv_root_test_result);
        rootTerminalHint = findViewById(R.id.tv_root_terminal_hint);
    }

    private void styleStaticViews() {
        findViewById(R.id.btn_device_back).setOnClickListener(v -> finish());
        styleMode(modeAdb);
        styleMode(modeShizuku);
        styleMode(modeRoot);
        stylePrimary(btnAdbInstall);
        stylePrimary(btnStartPairing);
        stylePrimary(btnConnect);
        stylePrimary(btnPairManual);
        stylePrimary(btnInstallShizuku);
        stylePrimary(btnAllowShizuku);
        stylePrimary(btnCheckRoot);
        styleSecondary(btnAdbRefresh);
        styleSecondary(btnOpenWireless);
        styleSecondary(btnOpenWirelessPair);
        styleSecondary(btnStopPairing);
        styleSecondary(btnCancelConnect);
        styleSecondary(btnDisconnect);
        styleSecondary(btnStartShizuku);
        styleSecondary(btnRunShizuku);
        styleSecondary(btnRunRoot);
        styleSecondary(findViewById(R.id.btn_shizuku_refresh));
        styleSecondary(findViewById(R.id.btn_root_refresh));
        styleLink(btnToggleManual);
        styleLink(btnAllowNotifications);
        styleEdit(adbHost);
        styleEdit(adbPort);
        styleEdit(manualPort);
        styleEdit(manualCode);
        manualPort.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        manualCode.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        adbPort.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        styleText(adbVersion);
        styleText(adbInstallLog);
        styleText(shizukuTestResult);
        styleText(rootTestResult);
        styleText(rootMessage);
        styleText(pairingStatus);
        adbHost.setText(adb.getState().host);
        hostInitialized = true;
        step1Num.setTag("1");
        step2Num.setTag("2");
        step3Num.setTag("3");
        step4Num.setTag("4");
        stepShizuku1Num.setTag("1");
        stepShizuku2Num.setTag("2");
        stepShizuku3Num.setTag("3");
        ((TextView) findViewById(R.id.step_root_num)).setTag("1");
    }

    private void bindActions() {
        modeAdb.setOnClickListener(v -> selectMode(DeviceAccess.Mode.ADB));
        modeShizuku.setOnClickListener(v -> selectMode(DeviceAccess.Mode.SHIZUKU));
        modeRoot.setOnClickListener(v -> selectMode(DeviceAccess.Mode.ROOT));

        btnAdbRefresh.setOnClickListener(v -> {
            adb.refreshAndConnect(false);
            toast("正在刷新");
        });
        btnAdbInstall.setOnClickListener(v -> adb.installAdb());
        btnOpenWireless.setOnClickListener(v -> openWirelessSettings());
        btnOpenWirelessPair.setOnClickListener(v -> openWirelessSettings());
        btnStartPairing.setOnClickListener(v -> startPairing());
        btnStopPairing.setOnClickListener(v -> adb.stopPairing(this));
        btnAllowNotifications.setOnClickListener(v -> askNotifications());
        btnToggleManual.setOnClickListener(v -> {
            manualOpen = !manualOpen;
            manualPairing.setVisibility(manualOpen ? View.VISIBLE : View.GONE);
            btnToggleManual.setText(manualOpen ? "隐藏手动配对" : "改为手动配对");
        });
        btnPairManual.setOnClickListener(v -> {
            String portText = manualPort.getText().toString().trim();
            String code = manualCode.getText().toString().trim();
            if (portText.isEmpty() || code.length() != 6) {
                toast("输入端口和 6 位配对码");
                return;
            }
            int port;
            try { port = Integer.parseInt(portText); } catch (Throwable ignored) { toast("端口不对"); return; }
            adb.pairManually(this, port, code);
        });
        btnConnect.setOnClickListener(v -> {
            String host = adbHost.getText().toString().trim();
            if (!host.isEmpty()) adb.setHost(host);
            Integer port = null;
            String text = adbPort.getText().toString().trim();
            if (!text.isEmpty()) {
                try { port = Integer.parseInt(text); } catch (Throwable ignored) {}
            }
            adb.connect(port);
        });
        btnCancelConnect.setOnClickListener(v -> adb.cancelConnect());
        btnDisconnect.setOnClickListener(v -> adb.disconnectAll());
        switchAutoReconnect.setOnClickListener(v -> adb.setAutoReconnect(switchAutoReconnect.isChecked()));
        switchAutoWireless.setOnClickListener(v -> adb.setAutoWireless(switchAutoWireless.isChecked()));

        btnInstallShizuku.setOnClickListener(v -> ShizukuShell.openShizuku(this));
        btnStartShizuku.setOnClickListener(v -> ShizukuShell.openShizuku(this));
        btnAllowShizuku.setOnClickListener(v -> {
            if (!ShizukuShell.isInstalled(this) || !ShizukuShell.isRunning()) {
                ShizukuShell.openShizuku(this);
                return;
            }
            if (!ShizukuShell.requestPermission()) ShizukuShell.openShizuku(this);
            handler.postDelayed(this::render, 1500);
        });
        btnRunShizuku.setOnClickListener(v -> runTest(DeviceAccess.Mode.SHIZUKU, shizukuTestResult));
        findViewById(R.id.btn_shizuku_refresh).setOnClickListener(v -> {
            ShizukuShell.refresh();
            render();
        });

        btnCheckRoot.setOnClickListener(v -> checkRoot());
        btnRunRoot.setOnClickListener(v -> runTest(DeviceAccess.Mode.ROOT, rootTestResult));
        findViewById(R.id.btn_root_refresh).setOnClickListener(v -> checkRoot());
    }

    private void selectMode(DeviceAccess.Mode mode) {
        DeviceAccess.setMode(this, mode);
        if (mode == DeviceAccess.Mode.ADB) adb.refreshAndConnect(true);
        render();
    }

    private void updateSystemBits() {
        devOptionsOn = AdbConnectManager.isDeveloperOptionsOn(this);
        wirelessOn = AdbConnectManager.isWirelessDebuggingOn(this);
        notificationsOn = NotificationManagerCompat.from(this).areNotificationsEnabled();
    }

    private void render() {
        DeviceAccess.Mode mode = DeviceAccess.getMode();
        styleModeState(modeAdb, mode == DeviceAccess.Mode.ADB);
        styleModeState(modeShizuku, mode == DeviceAccess.Mode.SHIZUKU);
        styleModeState(modeRoot, mode == DeviceAccess.Mode.ROOT);
        adbSection.setVisibility(mode == DeviceAccess.Mode.ADB ? View.VISIBLE : View.GONE);
        shizukuSection.setVisibility(mode == DeviceAccess.Mode.SHIZUKU ? View.VISIBLE : View.GONE);
        rootSection.setVisibility(mode == DeviceAccess.Mode.ROOT ? View.VISIBLE : View.GONE);

        switch (mode) {
            case SHIZUKU:
                modeHint.setText("通过 Shizuku App 获得 shell 权限，不需要配对。需要安装并启动 Shizuku。");
                modeTerminal.setText("终端里用 rish、appine-device。");
                renderShizuku();
                break;
            case ROOT:
                modeHint.setText("通过手机的 su 获得 root 权限，只有已 Root 的手机可用。");
                modeTerminal.setText("终端里用 android-su、appine-device。");
                renderRoot();
                break;
            case ADB:
            default:
                modeHint.setText("通过无线调试配对，命令以 shell 用户运行，不需要 Root。");
                modeTerminal.setText("终端里直接用 adb、appine-device。");
                renderAdb(adb.getState());
                break;
        }
    }

    // ---------------- ADB ----------------

    private void renderAdb(AdbConnectManager.State state) {
        if (DeviceAccess.getMode() != DeviceAccess.Mode.ADB) return;
        boolean installed = Boolean.TRUE.equals(state.adbInstalled);
        AdbConnectManager.Device connected = state.connectedDevice();

        if (state.adbBroken != null) {
            setStatusIcon(adbIcon, "×", UiTheme.C_RED, R.drawable.bg_circle_red);
            adbStatusTitle.setText("adb 无法运行");
            adbStatusSub.setText("点下面修复 adb");
        } else if (state.adbInstalled == null) {
            setStatusIcon(adbIcon, "…", UiTheme.C_BLUE, R.drawable.bg_circle_blue);
            adbStatusTitle.setText("正在检查 adb");
            adbStatusSub.setText("检查 Ubuntu 里的 adb");
        } else if (Boolean.FALSE.equals(state.adbInstalled)) {
            setStatusIcon(adbIcon, "!", UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
            adbStatusTitle.setText("adb 未安装");
            adbStatusSub.setText("安装 Ubuntu 里的 adb 和 fastboot");
        } else if (connected != null) {
            setStatusIcon(adbIcon, "✓", UiTheme.C_GREEN, R.drawable.bg_circle_green);
            adbStatusTitle.setText("已连接");
            adbStatusSub.setText(connected.serial);
        } else if (state.busy != null) {
            setStatusIcon(adbIcon, "…", UiTheme.C_BLUE, R.drawable.bg_circle_blue);
            adbStatusTitle.setText("正在连接");
            adbStatusSub.setText(state.busy);
        } else {
            setStatusIcon(adbIcon, "!", UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
            adbStatusTitle.setText("未连接");
            adbStatusSub.setText(state.pairedOnce ? "打开无线调试后会自动连接" : "先配对一次，之后自动连接");
        }
        btnAdbRefresh.setText(state.refreshing ? "刷新中" : "刷新");
        btnAdbRefresh.setEnabled(!state.refreshing);

        if (state.message == null || state.message.isEmpty()) {
            adbMessage.setVisibility(View.GONE);
        } else {
            adbMessage.setVisibility(View.VISIBLE);
            adbMessage.setText(state.message);
            adbMessage.setTextColor(Color.parseColor(state.isError ? UiTheme.C_RED : UiTheme.C_GREEN));
            adbMessage.setBackground(UiTheme.roundRect(this,
                    state.isError ? UiTheme.C_RED_BG : UiTheme.C_GREEN_BG,
                    state.isError ? UiTheme.C_RED : UiTheme.C_GREEN, 1, 8));
        }

        // Step 1
        setStepDone(step1Num, installed);
        step1Badge.setVisibility(installed || state.installing || state.adbBroken != null ? View.VISIBLE : View.GONE);
        if (installed) {
            setBadge(step1Badge, "已安装", UiTheme.C_GREEN);
            adbState.setText("Ubuntu 里的 adb 已就绪。Agent 和终端都使用它。");
            adbVersion.setVisibility(View.VISIBLE);
            adbVersion.setText(state.adbVersion == null ? "adb" : state.adbVersion);
            btnAdbInstall.setVisibility(View.GONE);
        } else if (state.adbInstalled == null) {
            step1Badge.setVisibility(View.VISIBLE);
            setBadge(step1Badge, "检查中", UiTheme.C_BLUE);
            adbState.setText("正在检查 Ubuntu 里的 adb…");
            adbVersion.setVisibility(View.GONE);
            btnAdbInstall.setVisibility(View.GONE);
        } else if (state.installing) {
            setBadge(step1Badge, "安装中", UiTheme.C_BLUE);
            adbState.setText("正在通过 apt 安装 adb 和 fastboot…");
            adbVersion.setVisibility(View.GONE);
            btnAdbInstall.setVisibility(View.GONE);
        } else if (state.adbBroken != null) {
            setBadge(step1Badge, "异常", UiTheme.C_RED);
            adbState.setText("adb 已安装但无法启动。点下面重新安装/修复。");
            adbVersion.setVisibility(View.GONE);
            btnAdbInstall.setVisibility(View.VISIBLE);
            btnAdbInstall.setText("修复 adb");
        } else {
            step1Badge.setVisibility(View.GONE);
            adbState.setText("Ubuntu 里还没有 adb。安装 Ubuntu 官方的 adb 和 fastboot。");
            adbVersion.setVisibility(View.GONE);
            btnAdbInstall.setVisibility(View.VISIBLE);
            btnAdbInstall.setText("安装 adb 和 fastboot");
        }
        adbInstallProgress.setVisibility(state.installing ? View.VISIBLE : View.GONE);
        if (state.installing || !state.installLog.isEmpty()) {
            adbInstallLog.setVisibility(View.VISIBLE);
            adbInstallLog.setText(joinLast(state.installLog, 12));
        } else {
            adbInstallLog.setVisibility(View.GONE);
        }
        if (state.installError != null) {
            adbInstallError.setVisibility(View.VISIBLE);
            adbInstallError.setText(state.installError);
        } else {
            adbInstallError.setVisibility(View.GONE);
        }

        // Step 2
        boolean wirelessReady = devOptionsOn && wirelessOn;
        setStepDone(step2Num, wirelessReady);
        setCheckRow(checkDevIcon, checkDevState, devOptionsOn);
        setCheckRow(checkWirelessIcon, checkWirelessState, wirelessOn);
        wirelessBadge.setVisibility(wirelessReady ? View.VISIBLE : View.GONE);
        if (wirelessReady) setBadge(wirelessBadge, "已开启", UiTheme.C_GREEN);
        if (!AdbConnectManager.isWirelessDebuggingSupported()) {
            wirelessHint.setText("无线调试需要 Android 11 及以上。");
        } else if (!devOptionsOn) {
            wirelessHint.setText("先打开开发者选项：设置 → 关于手机 → 连点版本号。");
        } else if (!wirelessOn) {
            wirelessHint.setText("在开发者选项里打开“无线调试”。");
        } else {
            wirelessHint.setText("无线调试已开启。每次打开端口都会变，Appine 会自动查找。");
        }
        btnOpenWireless.setText(devOptionsOn ? "打开无线调试" : "打开关于手机");

        // Step 3
        AdbConnectManager.Pairing pairing = state.pairing;
        boolean pairingActive = pairing.kind == AdbConnectManager.Pairing.Kind.SEARCHING
                || pairing.kind == AdbConnectManager.Pairing.Kind.READY
                || pairing.kind == AdbConnectManager.Pairing.Kind.IN_PROGRESS;
        setStepDone(step3Num, state.pairedOnce);
        if (state.pairedOnce) {
            step3Badge.setVisibility(View.VISIBLE);
            setBadge(step3Badge, "已配对", UiTheme.C_GREEN);
        } else if (pairingActive) {
            step3Badge.setVisibility(View.VISIBLE);
            setBadge(step3Badge, pairing.kind == AdbConnectManager.Pairing.Kind.IN_PROGRESS ? "配对中" : "等待输入", UiTheme.C_YELLOW);
        } else {
            step3Badge.setVisibility(View.GONE);
        }
        if (!notificationsOn) {
            notificationWarning.setVisibility(View.VISIBLE);
        } else {
            notificationWarning.setVisibility(View.GONE);
        }
        String pairingText = null;
        String pairingColor = UiTheme.C_BLUE;
        switch (pairing.kind) {
            case SEARCHING:
                pairingText = "等待配对对话框…请保持无线调试页面打开";
                break;
            case READY:
                pairingText = "已找到配对服务，端口 " + pairing.port + "。在通知栏输入配对码。";
                break;
            case IN_PROGRESS:
                pairingText = "正在配对 " + state.host + ":" + pairing.port + "…";
                break;
            case PAIRED:
                pairingText = "配对成功，之后不用再配对";
                pairingColor = UiTheme.C_GREEN;
                break;
            case FAILED:
                pairingText = pairing.message;
                pairingColor = UiTheme.C_RED;
                break;
            default:
                break;
        }
        if (pairingText == null) {
            pairingStatus.setVisibility(View.GONE);
        } else {
            pairingStatus.setVisibility(View.VISIBLE);
            pairingStatus.setText(pairingText);
            pairingStatus.setTextColor(Color.parseColor(pairingColor));
        }
        btnStartPairing.setEnabled(installed && wirelessReady && pairing.kind != AdbConnectManager.Pairing.Kind.IN_PROGRESS);
        btnStartPairing.setText(state.pairedOnce ? "重新配对" : "开始配对");
        btnStartPairing.setVisibility(pairingActive ? View.GONE : View.VISIBLE);
        btnStopPairing.setVisibility(pairingActive ? View.VISIBLE : View.GONE);

        // Step 4
        setStepDone(step4Num, connected != null);
        connectBadge.setVisibility(connected != null ? View.VISIBLE : View.GONE);
        if (connected != null) setBadge(connectBadge, "已连接", UiTheme.C_GREEN);
        if (!hostInitialized && adbHost.getText().toString().isEmpty()) {
            adbHost.setText(state.host);
            hostInitialized = true;
        }
        btnConnect.setEnabled(installed && state.busy == null);
        btnCancelConnect.setVisibility(state.busy != null ? View.VISIBLE : View.GONE);
        btnDisconnect.setVisibility(connected != null && state.busy == null ? View.VISIBLE : View.GONE);
        connectBusy.setText(state.busy == null ? "" : state.busy);

        switchAutoReconnect.setOnCheckedChangeListener(null);
        switchAutoReconnect.setChecked(state.autoReconnect);
        switchAutoWireless.setOnCheckedChangeListener(null);
        switchAutoWireless.setChecked(state.autoWireless && state.secureSettings);
        switchAutoWireless.setEnabled(!state.grantingSecureSettings);
        if (state.grantingSecureSettings) {
            autoWirelessWarning.setVisibility(View.VISIBLE);
            autoWirelessWarning.setText("正在申请 WRITE_SECURE_SETTINGS…");
        } else if (state.autoWireless && !state.secureSettings) {
            autoWirelessWarning.setVisibility(View.VISIBLE);
            autoWirelessWarning.setText("WRITE_SECURE_SETTINGS 权限丢失，点开关重新授予。");
        } else {
            autoWirelessWarning.setVisibility(View.GONE);
        }
        boolean showIdle = state.autoWireless && state.secureSettings;
        idleLabel.setVisibility(showIdle ? View.VISIBLE : View.GONE);
        idleChoices.setVisibility(showIdle ? View.VISIBLE : View.GONE);
        if (showIdle) renderIdleChoices(state.wirelessIdleOffMin);

        renderDevices(state.devices);
        adbTerminalHint.setText(connected != null
                ? "在 Ubuntu 终端里直接运行 adb，不需要额外前缀。"
                : "先在 Ubuntu 里安装 adb，并完成配对和连接。");
    }

    private void renderIdleChoices(int selected) {
        idleChoices.removeAllViews();
        for (int minutes : AdbConnectManager.WIRELESS_IDLE_OFF_CHOICES) {
            TextView choice = new TextView(this);
            choice.setText(minutes == 0 ? "关" : minutes + " 分钟");
            choice.setTextSize(12f);
            choice.setGravity(Gravity.CENTER);
            choice.setPadding(UiTheme.dp(this, 9), UiTheme.dp(this, 6),
                    UiTheme.dp(this, 9), UiTheme.dp(this, 6));
            boolean active = minutes == selected;
            choice.setTextColor(Color.parseColor(active ? UiTheme.C_BLUE : UiTheme.C_TEXT));
            choice.setBackground(UiTheme.roundRect(this,
                    active ? UiTheme.C_BLUE_BG : UiTheme.C_SURFACE_ALT,
                    active ? UiTheme.C_BLUE : UiTheme.C_BORDER, 1, 6));
            choice.setClickable(true);
            choice.setFocusable(true);
            choice.setOnClickListener(v -> adb.setWirelessIdleOff(minutes));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, UiTheme.dp(this, 6), 0);
            idleChoices.addView(choice, params);
        }
    }

    private void renderDevices(List<AdbConnectManager.Device> devices) {
        adbDevices.removeAllViews();
        adbDevicesTitle.setVisibility(devices.isEmpty() ? View.GONE : View.VISIBLE);
        for (AdbConnectManager.Device device : devices) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, UiTheme.dp(this, 5), 0, UiTheme.dp(this, 5));

            TextView serial = new TextView(this);
            serial.setText(device.serial);
            serial.setTextColor(Color.parseColor(UiTheme.C_TEXT));
            serial.setTextSize(12.5f);
            serial.setTypeface(Typeface.MONOSPACE);
            row.addView(serial, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView pill = new TextView(this);
            boolean online = "device".equals(device.state);
            pill.setText(device.state);
            pill.setTextSize(10f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setTextColor(Color.parseColor(online ? UiTheme.C_GREEN : UiTheme.C_YELLOW));
            pill.setBackground(UiTheme.roundRect(this,
                    online ? UiTheme.C_GREEN_BG : UiTheme.C_YELLOW_BG, null, 0, 5));
            pill.setPadding(UiTheme.dp(this, 7), UiTheme.dp(this, 3),
                    UiTheme.dp(this, 7), UiTheme.dp(this, 3));
            row.addView(pill);

            TextView off = new TextView(this);
            off.setText("断开");
            off.setTextColor(Color.parseColor(UiTheme.C_BLUE));
            off.setTextSize(11.5f);
            off.setPadding(UiTheme.dp(this, 10), UiTheme.dp(this, 3),
                    UiTheme.dp(this, 2), UiTheme.dp(this, 3));
            off.setClickable(true);
            off.setOnClickListener(v -> adb.disconnect(device.serial));
            row.addView(off);

            adbDevices.addView(row);
        }
    }

    // ---------------- Shizuku ----------------

    private void renderShizuku() {
        // suppress unused warning for the getter style
        boolean installed = ShizukuShell.isInstalled(this);
        boolean running = ShizukuShell.isRunning();
        boolean tooOld = ShizukuShell.isTooOld();
        boolean granted = ShizukuShell.isGranted();
        boolean denied = ShizukuShell.isDenied();
        int uid = ShizukuShell.getUid();
        int version = ShizukuShell.getVersion();

        if (!installed) {
            setStatusIcon(shizukuIcon, "!", UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
            shizukuStatusTitle.setText("Shizuku 未安装");
            shizukuStatusSub.setText("点下面获取并安装 Shizuku");
        } else if (!running) {
            setStatusIcon(shizukuIcon, "!", UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
            shizukuStatusTitle.setText("Shizuku 未运行");
            shizukuStatusSub.setText("在 Shizuku App 里启动");
        } else if (tooOld) {
            setStatusIcon(shizukuIcon, "×", UiTheme.C_RED, R.drawable.bg_circle_red);
            shizukuStatusTitle.setText("Shizuku 版本太旧");
            shizukuStatusSub.setText("需要 v11 以上");
        } else if (!granted) {
            setStatusIcon(shizukuIcon, "!", UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
            shizukuStatusTitle.setText("需要授权");
            shizukuStatusSub.setText("允许 Appine 使用 Shizuku");
        } else {
            setStatusIcon(shizukuIcon, "✓", UiTheme.C_GREEN, R.drawable.bg_circle_green);
            shizukuStatusTitle.setText("Shizuku 已就绪");
            shizukuStatusSub.setText("命令以 " + (uid == 0 ? "root" : uid == 2000 ? "shell" : "uid " + uid)
                    + " 运行 · v" + version);
        }

        setStepDone(stepShizuku1Num, installed);
        stepShizuku1Badge.setVisibility(installed ? View.VISIBLE : View.GONE);
        if (installed) setBadge(stepShizuku1Badge, "已安装", UiTheme.C_GREEN);
        btnInstallShizuku.setVisibility(installed ? View.GONE : View.VISIBLE);

        setStepDone(stepShizuku2Num, running);
        stepShizuku2Badge.setVisibility(running ? View.VISIBLE : View.GONE);
        if (running) setBadge(stepShizuku2Badge, "运行中", UiTheme.C_GREEN);
        btnStartShizuku.setVisibility(installed && !running ? View.VISIBLE : View.GONE);

        setStepDone(stepShizuku3Num, granted);
        stepShizuku3Badge.setVisibility(granted ? View.VISIBLE : View.GONE);
        if (granted) setBadge(stepShizuku3Badge, "已允许", UiTheme.C_GREEN);
        shizukuDenied.setVisibility(denied ? View.VISIBLE : View.GONE);
        btnAllowShizuku.setVisibility(granted ? View.GONE : View.VISIBLE);
        btnAllowShizuku.setEnabled(running && !tooOld);
        btnRunShizuku.setEnabled(granted);
        shizukuTerminalHint.setText(granted
                ? "rish 通过 Appine 以 " + (uid == 0 ? "root" : "shell") + " 用户执行，Appine 需要保持运行。"
                : "授权后可以在终端里用 rish。");
    }

    // ---------------- Root ----------------

    private void renderRoot() {
        RootShell.State state = RootShell.getState();
        switch (state) {
            case GRANTED:
                setStatusIcon(rootIcon, "✓", UiTheme.C_GREEN, R.drawable.bg_circle_green);
                rootStatusTitle.setText("Root 已授权");
                rootStatusSub.setText("命令通过 su 以 root 运行");
                break;
            case CHECKING:
                setStatusIcon(rootIcon, "…", UiTheme.C_BLUE, R.drawable.bg_circle_blue);
                rootStatusTitle.setText("正在检查");
                rootStatusSub.setText("在 Root 管理器里允许 Appine");
                break;
            case DENIED:
                setStatusIcon(rootIcon, "×", UiTheme.C_RED, R.drawable.bg_circle_red);
                rootStatusTitle.setText("Root 被拒绝");
                rootStatusSub.setText("在 Magisk / KernelSU / APatch 里允许 Appine");
                break;
            case NO_SU:
                setStatusIcon(rootIcon, "×", UiTheme.C_RED, R.drawable.bg_circle_red);
                rootStatusTitle.setText("没有 su");
                rootStatusSub.setText("这台手机没有 Root");
                break;
            default:
                setStatusIcon(rootIcon, "!", UiTheme.C_YELLOW, R.drawable.bg_circle_yellow);
                rootStatusTitle.setText("还没检查 Root");
                rootStatusSub.setText("点下面的“检查 Root”");
                break;
        }
        setStepDone(findViewById(R.id.step_root_num), state == RootShell.State.GRANTED);
        stepRootBadge.setVisibility(state == RootShell.State.UNKNOWN ? View.GONE : View.VISIBLE);
        if (state != RootShell.State.UNKNOWN) {
            String label;
            String color;
            switch (state) {
                case GRANTED: label = "已授权"; color = UiTheme.C_GREEN; break;
                case CHECKING: label = "检查中"; color = UiTheme.C_BLUE; break;
                case DENIED: label = "被拒绝"; color = UiTheme.C_RED; break;
                default: label = "没有 su"; color = UiTheme.C_RED; break;
            }
            setBadge(stepRootBadge, label, color);
        }
        String message = RootShell.notReadyMessage();
        rootMessage.setVisibility(message == null ? View.GONE : View.VISIBLE);
        if (message != null) {
            rootMessage.setText(message);
            rootMessage.setTextColor(Color.parseColor(
                    state == RootShell.State.GRANTED ? UiTheme.C_GREEN : UiTheme.C_RED));
        }
        btnCheckRoot.setEnabled(!rootChecking && state != RootShell.State.CHECKING);
        btnCheckRoot.setText(rootChecking || state == RootShell.State.CHECKING
                ? "检查中…" : state == RootShell.State.GRANTED ? "再检查一次" : "检查 Root");
        btnRunRoot.setEnabled(state == RootShell.State.GRANTED);
        rootTerminalHint.setText(state == RootShell.State.GRANTED
                ? "android-su 通过手机 su 以 root 执行，Appine 需要保持运行。"
                : "授权 Root 后可以在终端里用 android-su。");
    }

    // ---------------- actions ----------------

    private void startPairing() {
        if (!notificationsOn && Build.VERSION.SDK_INT >= 33) {
            askNotifications();
        }
        adb.startPairing(this);
        adb.openWirelessDebuggingSettings(this);
    }

    private void openWirelessSettings() {
        AdbConnectManager.openWirelessDebuggingSettings(this);
    }

    private void checkRoot() {
        if (rootChecking) return;
        rootChecking = true;
        renderRoot();
        new Thread(() -> {
            RootShell.check();
            runOnUiThread(() -> {
                rootChecking = false;
                render();
            });
        }, "appine-root-check").start();
    }

    private void runTest(DeviceAccess.Mode mode, TextView resultView) {
        resultView.setVisibility(View.VISIBLE);
        resultView.setText("…");
        new Thread(() -> {
            DeviceAccess.Result result = DeviceAccess.shell(this, "id", 20, mode);
            String text = result.output == null || result.output.trim().isEmpty()
                    ? "exit code " + result.exitCode : result.output.trim();
            runOnUiThread(() -> resultView.setText(text));
        }, "appine-device-test").start();
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            return;
        }
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        } else {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
        }
        try {
            startActivity(intent);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            updateSystemBits();
            render();
        }
    }

    // ---------------- looks ----------------

    private void styleMode(TextView view) {
        view.setTextSize(13f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleModeState(TextView view, boolean selected) {
        if (selected) {
            view.setTextColor(Color.parseColor(UiTheme.C_BLUE));
            view.setBackground(UiTheme.roundRect(this, UiTheme.C_BLUE_BG, UiTheme.C_BLUE, 1, 8));
        } else {
            view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
            view.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        }
    }

    private void stylePrimary(TextView view) {
        view.setTextColor(Color.WHITE);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleSecondary(TextView view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleLink(TextView view) {
        view.setTextColor(Color.parseColor(UiTheme.C_BLUE));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleEdit(EditText view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(13f);
    }

    private void styleText(TextView view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
    }

    private void setStatusIcon(TextView view, String symbol, String color, int background) {
        if (!symbol.equals(view.getText().toString())) view.setText(symbol);
        view.setTextColor(Color.parseColor(color));
        view.setBackgroundResource(background);
    }

    private void setStepDone(TextView number, boolean done) {
        if (done) {
            number.setText("✓");
            number.setTextColor(Color.parseColor(UiTheme.C_GREEN));
            number.setBackgroundResource(R.drawable.bg_circle_green);
        } else {
            Object tag = number.getTag();
            number.setText(tag == null ? "" : tag.toString());
            number.setTextColor(Color.parseColor(UiTheme.C_BLUE));
            number.setBackgroundResource(R.drawable.bg_circle_blue);
        }
    }

    private void setBadge(TextView view, String text, String color) {
        view.setText(text);
        view.setTextColor(Color.parseColor(color));
        String background;
        if (UiTheme.C_GREEN.equals(color)) background = UiTheme.C_GREEN_BG;
        else if (UiTheme.C_RED.equals(color)) background = UiTheme.C_RED_BG;
        else if (UiTheme.C_BLUE.equals(color)) background = UiTheme.C_BLUE_BG;
        else background = UiTheme.C_YELLOW_BG;
        view.setBackground(UiTheme.roundRect(this, background, null, 0, 5));
    }

    private void setCheckRow(TextView icon, TextView state, boolean on) {
        icon.setText(on ? "●" : "○");
        icon.setTextColor(Color.parseColor(on ? UiTheme.C_GREEN : UiTheme.C_DIM));
        state.setText(on ? "已开启" : "未开启");
        state.setTextColor(Color.parseColor(on ? UiTheme.C_GREEN : UiTheme.C_DIM));
    }

    private static String joinLast(List<String> lines, int count) {
        if (lines == null || lines.isEmpty()) return "";
        int start = Math.max(0, lines.size() - count);
        StringBuilder builder = new StringBuilder();
        for (int i = start; i < lines.size(); i++) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(lines.get(i));
        }
        return builder.toString();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
