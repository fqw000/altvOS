package com.altvos;

import android.Manifest;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.EditText;
import com.altvos.DeviceSettings.Row;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;

final class QuickControls {
    static final int ADD = 82;
    private final LauncherActivity host;
    private volatile String status = "";
    private volatile String query = "";
    private volatile String target = "";
    private final ArrayList<Row> menu = new ArrayList<>();

    QuickControls(LauncherActivity host) { this.host = host; }

    private boolean granted(String key) {
        return host.checkSelfPermission(key) == PackageManager.PERMISSION_GRANTED;
    }

    private void add(String title, String value, String action) {
        menu.add(new Row(title, value, action));
    }

    private void section(String title, int id) { add(title, "", "q:" + id); }

    static final int WIFI_PERMISSION = 83;
    private boolean askedWifi;

    // Enter once per click. rows() also runs on the periodic refresh.
    void enterWifi() {
        try {
            if (wifi() != null && wifi().isWifiEnabled()) {
                if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) afterPermission();
                else if (!askedWifi) requestWifi();
            }
        } catch (RuntimeException unavailable) {
            // The panel can still offer system settings.
        }
    }

    private void requestWifi() {
        askedWifi = true;
        host.runOnUiThread(() -> {
            host.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION}, WIFI_PERMISSION);
        });
    }

    void afterPermission() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return;
        try {
            if (wifi() != null) wifi().startScan();
        } catch (RuntimeException ignored) {
            // Android may throttle scans. Keep the last available results.
        }
    }

    private Intent rebootIntent(DeviceSettings settings) {
        Intent restart = new Intent("com.android.tv.settings.REBOOT_DEVICE")
                .setPackage("com.android.tv.settings");
        int flags = PackageManager.MATCH_DEFAULT_ONLY
                | (Build.VERSION.SDK_INT >= 24 ? ApiCompat.MATCH_SYSTEM_ONLY : 0);
        return host.getPackageManager().resolveActivity(restart, flags) != null
                && settings.available(restart) ? restart : null;
    }

    private void power(DeviceSettings settings) {
        if (!PowerMenuService.ready()) {
            add("开启「altvOS · 电源菜单」", "", Settings.ACTION_ACCESSIBILITY_SETTINGS);
            return;
        }
        add("关机", "", "q:3");
        if (rebootIntent(settings) != null) add("重启", "", "q:restart");
    }

    private Intent inputIntent(TvInputInfo input) {
        return new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(input.getId()));
    }

    private boolean selectable(TvInputInfo input) {
        return input != null && input.getType() == TvInputInfo.TYPE_HDMI && input.getParentId() == null
                && (Build.VERSION.SDK_INT < 24 || !input.isHidden(host))
                && host.settings().available(inputIntent(input));
    }

    // Only physical inputs on this Android device. CEC children share a port.
    private void inputs() {
        TvInputManager manager = host.getSystemService(TvInputManager.class);
        if (manager != null) {
            for (TvInputInfo input : manager.getTvInputList()) {
                if (!selectable(input)) continue;
                CharSequence label = Build.VERSION.SDK_INT >= 24 ? input.loadCustomLabel(host) : null;
                if (label == null) label = input.loadLabel(host);
                int state = manager.getInputState(input.getId());
                add(label == null ? "HDMI" : label.toString(),
                        state == TvInputManager.INPUT_STATE_DISCONNECTED ? "无信号" : "",
                        "q:input:" + input.getId());
            }
        }
        if (menu.isEmpty()) add("无可用 HDMI 输入", "", "");
    }

    private boolean selectInput(String id) {
        TvInputManager manager = host.getSystemService(TvInputManager.class);
        TvInputInfo input = manager == null ? null : manager.getTvInputInfo(id);
        if (!selectable(input)) return false;
        host.startActivity(inputIntent(input));
        return true;
    }

    Row[] rows(int id, DeviceSettings settings, boolean panel) {
        menu.clear();
        try {
            switch (id) {
                case 2:
                    for (Row r : settings.list("look")) if (r.action.equals("toggle:photo")) menu.add(r);
                    for (Row r : settings.list("accounts")) menu.add(r);
                    break;
                case 3:
                    if (panel) { power(settings); break; }
                    add("电源菜单", PowerMenuService.ready() ? "完成" : "设置", "q:3");
                    add("电源服务", PowerMenuService.ready() ? "开" : "关", Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    break;
                case 4: networks(panel); break;
                case 5:
                    NotificationManager n = host.getSystemService(NotificationManager.class);
                    int filter = n.getCurrentInterruptionFilter();
                    String mode = filter == 1 ? "关" : filter == 2 ? "优先级" :
                            filter == 3 ? "静音" : filter == 4 ? "闹钟" : "未知";
                    add("勿扰模式", mode, "");
                    if (n.isNotificationPolicyAccessGranted()) {
                        add("优先", "", "q:priority");
                        add("解除 altvOS 限制", "", "q:normal");
                    } else add("允许控制", "", Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                    section("Android 规则", id);
                    break;
                case 6:
                    for (Row r : settings.list("media")) if (r.label.equals("音量")) {
                        // OK opens the MiTV sound settings popup; left/right adjusts volume.
                        add("音量   − / +", r.value, "volume");
                    }
                    // First output device identifies the current audio sink (e.g. MITV4A).
                    for (AudioDeviceInfo d : host.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                        CharSequence name = d.getProductName();
                        add("设备名称", name == null ? "" : name.toString(), "");
                        break;
                    }
                    add("airReceiver", "", "airReceiver");
                    add("OpenDisplay", "", "openDisplay");
                    break;
                case 7:
                    for (Row r : settings.list("sleep")) menu.add(r);
                    break;
                case 8:
                    for (Row r : settings.list("remotes")) menu.add(r);
                    BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                    if (adapter != null) {
                        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT))
                            add("显示已配对设备", "", "q:bluetooth");
                        else if (adapter.isEnabled()) {
                            for (android.bluetooth.BluetoothDevice d : adapter.getBondedDevices())
                                add("已配对", d.getName()==null ? "Bluetooth" : d.getName(), "q:8");
                        } else add("Bluetooth", "关", "q:8");
                    }
                    break;
                case 9:
                    for (Row r : settings.list("access")) menu.add(r);
                    AccessibilityManager manager = host.getSystemService(AccessibilityManager.class);
                    for (android.accessibilityservice.AccessibilityServiceInfo service :
                            manager.getEnabledAccessibilityServiceList(-1))
                        add(service.getResolveInfo().loadLabel(host.getPackageManager()).toString(), "开", "q:9");
                    break;
                case 10:
                    if (panel) { inputs(); break; }
                    if (host.hasParentalControls()) section("家长控制", id);
                    add("设备保护", host.getSystemService(android.app.KeyguardManager.class).isDeviceSecure()
                            ? "已设置" : "无锁定", Settings.ACTION_SECURITY_SETTINGS);
                    add("隐私", "", ApiCompat.ACTION_PRIVACY_SETTINGS);
                    break;
                case 11:
                    String term = query;
                    add("查找应用", term, "q:search");
                    section("Android 搜索", id);
                    if (!term.isEmpty()) {
                        for (LauncherActivity.AppEntry a : host.installedApps())
                            if (a.info != null && a.title.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT)))
                                add(a.title, "", "q:launch:" + a.packageName);
                        if (menu.size()==2) add("无匹配结果", "", "");
                    }
                    break;
            }
        } catch (RuntimeException unavailable) { add("无数据访问权限", "", ""); }
        if (menu.isEmpty()) section("在 Android 中打开", id);
        return menu.toArray(new Row[0]);
    }

    private WifiManager wifi() { return host.getApplicationContext().getSystemService(WifiManager.class); }

    private void networks(boolean panel) {
        WifiManager wifi = wifi();
        String name = host.network();
        if (!target.isEmpty() && target.equals(name)) { status = "已连接"; target = ""; }
        if (panel) {
            if (!name.isEmpty()) menu.add(new Row(name, "已连接", "q:4", -1));
        } else add("连接", host.connection(), "");
        if (!status.isEmpty() && !(panel && status.equals("已连接"))) add(status, "", "");
        if (!panel) section("在 Android 中设置 Wi-Fi", 4);
        if (wifi == null || !wifi.isWifiEnabled()) { add("Wi-Fi", "关", "q:4"); return; }
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            if (panel) {
                boolean retry = host.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION);
                add("允许搜索网络", "", retry ? "q:wifiPermission" : "app:" + host.getPackageName());
                section("Wi-Fi 设置", 4);
                return;
            }
            add("允许搜索网络", "", "q:location");
            add("altvOS 权限", "", "app:" + host.getPackageName());
            return;
        }
        if (Build.VERSION.SDK_INT>=28 && !host.getSystemService(LocationManager.class).isLocationEnabled()) {
            add("开启定位服务", "", Settings.ACTION_LOCATION_SOURCE_SETTINGS);
            return;
        }
        if (!panel) add("刷新列表", "", "q:scan");
        ArrayList<ScanResult> scans = new ArrayList<>(wifi.getScanResults());
        // ArrayList.sort(Comparator) requires API 24; Collections.sort works on API 23.
        java.util.Collections.sort(scans, (a,b) -> Integer.compare(b.level,a.level));
        HashSet<String> seen = new HashSet<>();
        for (ScanResult scan : scans) {
            String ssid = scan.SSID;
            if (ssid == null || ssid.isEmpty()) continue;
            String caps = scan.capabilities;
            String type = caps.contains("PSK") ? "psk" : caps.contains("SAE") ? "sae" :
                    caps.matches(".*(WEP|EAP|OWE|WAPI|RSN|WPA).*") ? "system" : "open";
            if (panel && ssid.equals(name)) continue;
            if (!seen.add(type+":"+ssid)) continue;
            String action = Build.VERSION.SDK_INT < 30 || type.equals("system") ? "q:4" : "q:join:"+type+":"+ssid;
            if (panel) {
                menu.add(new Row(ssid, type.equals("open") ? "开放" : "", action,
                        1 + WifiManager.calculateSignalLevel(scan.level, 4)));
            } else {
                add(ssid, (ssid.equals(name) ? "已连接 " : type.equals("open") ? "开放 " : "") +
                        scan.level + "  分贝毫瓦", action);
            }
        }
        if (panel) {
            add(seen.isEmpty() ? "搜索网络" : "刷新列表", "", "q:refreshWifi");
            section("Wi-Fi 设置", 4);
        } else if (seen.isEmpty()) add("未发现网络", "", "");
    }

    boolean apply(String action) {
        try {
            switch (action) {
                case "wifiPermission": requestWifi(); return true;
                case "refreshWifi": afterPermission(); return true;
                case "restart":
                    Intent restart = rebootIntent(host.settings());
                    if (restart == null || !PowerMenuService.ready()) return false;
                    host.startActivity(restart);
                    return true;
                case "location":
                    host.runOnUiThread(() -> host.requestPermissions(new String[]{
                            Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION},80));
                    return true;
                case "bluetooth":
                    host.runOnUiThread(() -> host.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},81));
                    return true;
                case "scan":
                    status = wifi().startScan() ? "已请求搜索" : "Android 最近搜索结果";
                    return true;
                case "priority": case "normal":
                    host.getSystemService(NotificationManager.class).setInterruptionFilter(
                            action.equals("normal") ? NotificationManager.INTERRUPTION_FILTER_ALL :
                                    NotificationManager.INTERRUPTION_FILTER_PRIORITY);
                    return true;
                case "search":
                    host.runOnUiThread(() -> editor(null,null));
                    return true;
                default:
                    if (action.startsWith("input:")) return selectInput(action.substring(6));
                    if (action.startsWith("join:")) {
                        String[] parts = action.split(":",3);
                        host.runOnUiThread(() -> editor(parts[1],parts[2]));
                        return true;
                    }
                    if (action.startsWith("launch:")) {
                        for (LauncherActivity.AppEntry a : host.installedApps()) {
                            if (a.info!=null && a.packageName.equals(action.substring(7))) {
                                host.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(a.category)
                                        .setClassName(a.packageName,a.activityName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                return true;
                            }
                        }
                        return false;
                    }
                    return host.control(Integer.parseInt(action));
            }
        } catch (RuntimeException unavailable) { return false; }
    }

    private void hideKeyboard(EditText field) {
        if (field.getWindowToken()!=null)
            host.getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(field.getWindowToken(),0);
    }

    private void editor(String type, String ssid) {
        if (host.isFinishing() || host.isDestroyed()) return;
        boolean search = type==null;
        boolean open = "open".equals(type);
        EditText text = new EditText(host);
        text.setInputType(InputType.TYPE_CLASS_TEXT | (search ? 0 : InputType.TYPE_TEXT_VARIATION_PASSWORD));
        text.setSaveEnabled(false);
        text.setSingleLine(true);
        text.setImeOptions(search ? android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                : android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        if (search) { text.setText(query); text.selectAll(); }
        AlertDialog.Builder builder = new AlertDialog.Builder(host)
                .setTitle(search ? "查找应用" : ssid)
                .setNegativeButton("取消", (dialog,which) -> hideKeyboard(text))
                .setOnCancelListener(dialog -> hideKeyboard(text))
                .setPositiveButton(search ? "查找" : "继续", (dialog,which) -> {
                    hideKeyboard(text);
                    if (search) query = text.getText().toString().trim();
                    else if (Build.VERSION.SDK_INT >= 30) {
                        target = ssid;
                        WifiJoiner.join(host, type, ssid, text.getText().toString());
                    }
                });
        if (open) builder.setMessage("添加开放 Wi-Fi 网络？");
        else builder.setView(text);
        AlertDialog dialog = builder.show();
        if (!open) {
            text.setOnEditorActionListener((v, action, key) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                        && action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                return true;
            });
            text.requestFocus();
            dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
    }

    void result(int result, Intent data) {
        if (result != android.app.Activity.RESULT_OK) target = "";
        status = WifiJoiner.result(result, data);
    }
}
