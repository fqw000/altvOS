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
            add("Включить «altvOS · Меню питания»", "", Settings.ACTION_ACCESSIBILITY_SETTINGS);
            return;
        }
        add("Выключить", "", "q:3");
        if (rebootIntent(settings) != null) add("Перезагрузить", "", "q:restart");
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
                        state == TvInputManager.INPUT_STATE_DISCONNECTED ? "Нет сигнала" : "",
                        "q:input:" + input.getId());
            }
        }
        if (menu.isEmpty()) add("Нет доступных HDMI-входов", "", "");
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
                    add("Меню питания", PowerMenuService.ready() ? "Готово" : "Настроить", "q:3");
                    add("Служба питания", PowerMenuService.ready() ? "Вкл." : "Выкл.", Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    break;
                case 4: networks(panel); break;
                case 5:
                    NotificationManager n = host.getSystemService(NotificationManager.class);
                    int filter = n.getCurrentInterruptionFilter();
                    String mode = filter == 1 ? "Выкл." : filter == 2 ? "Приоритет" :
                            filter == 3 ? "Тишина" : filter == 4 ? "Будильники" : "Неизвестно";
                    add("Не беспокоить", mode, "");
                    if (n.isNotificationPolicyAccessGranted()) {
                        add("Приоритетные", "", "q:priority");
                        add("Снять ограничение altvOS", "", "q:normal");
                    } else add("Разрешить управление", "", Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                    section("Правила Android", id);
                    break;
                case 6:
                    for (Row r : settings.list("media")) if (r.label.equals("Громкость")) {
                        add("Громкость   − / +", r.value, r.action);
                    }
                    section("Параметры звука", id);
                    for (AudioDeviceInfo d : host.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS))
                        add("Выход", d.getProductName().toString(), "");
                    break;
                case 7:
                    for (Row r : settings.list("sleep")) menu.add(r);
                    break;
                case 8:
                    for (Row r : settings.list("remotes")) menu.add(r);
                    BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                    if (adapter != null) {
                        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT))
                            add("Показать сопряжённые", "", "q:bluetooth");
                        else if (adapter.isEnabled()) {
                            for (android.bluetooth.BluetoothDevice d : adapter.getBondedDevices())
                                add("Сопряжено", d.getName()==null ? "Bluetooth" : d.getName(), "q:8");
                        } else add("Bluetooth", "Выкл.", "q:8");
                    }
                    break;
                case 9:
                    for (Row r : settings.list("access")) menu.add(r);
                    AccessibilityManager manager = host.getSystemService(AccessibilityManager.class);
                    for (android.accessibilityservice.AccessibilityServiceInfo service :
                            manager.getEnabledAccessibilityServiceList(-1))
                        add(service.getResolveInfo().loadLabel(host.getPackageManager()).toString(), "Вкл.", "q:9");
                    break;
                case 10:
                    if (panel) { inputs(); break; }
                    if (host.hasParentalControls()) section("Родительский контроль", id);
                    add("Защита устройства", host.getSystemService(android.app.KeyguardManager.class).isDeviceSecure()
                            ? "Настроена" : "Нет блокировки", Settings.ACTION_SECURITY_SETTINGS);
                    add("Конфиденциальность", "", ApiCompat.ACTION_PRIVACY_SETTINGS);
                    break;
                case 11:
                    String term = query;
                    add("Найти приложение", term, "q:search");
                    section("Поиск Android", id);
                    if (!term.isEmpty()) {
                        for (LauncherActivity.AppEntry a : host.installedApps())
                            if (a.info != null && a.title.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT)))
                                add(a.title, "", "q:launch:" + a.packageName);
                        if (menu.size()==2) add("Совпадений нет", "", "");
                    }
                    break;
            }
        } catch (RuntimeException unavailable) { add("Нет доступа к данным", "", ""); }
        if (menu.isEmpty()) section("Открыть в Android", id);
        return menu.toArray(new Row[0]);
    }

    private WifiManager wifi() { return host.getApplicationContext().getSystemService(WifiManager.class); }

    private void networks(boolean panel) {
        WifiManager wifi = wifi();
        String name = host.network();
        if (!target.isEmpty() && target.equals(name)) { status = "Подключено"; target = ""; }
        if (panel) {
            if (!name.isEmpty()) menu.add(new Row(name, "Подключено", "q:4", -1));
        } else add("Подключение", host.connection(), "");
        if (!status.isEmpty() && !(panel && status.equals("Подключено"))) add(status, "", "");
        if (!panel) section("Настроить Wi-Fi в Android", 4);
        if (wifi == null || !wifi.isWifiEnabled()) { add("Wi-Fi", "Выкл.", "q:4"); return; }
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            if (panel) {
                boolean retry = host.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION);
                add("Разрешить поиск сетей", "", retry ? "q:wifiPermission" : "app:" + host.getPackageName());
                section("Настройки Wi-Fi", 4);
                return;
            }
            add("Разрешить поиск сетей", "", "q:location");
            add("Разрешения altvOS", "", "app:" + host.getPackageName());
            return;
        }
        if (Build.VERSION.SDK_INT>=28 && !host.getSystemService(LocationManager.class).isLocationEnabled()) {
            add("Включить геолокацию", "", Settings.ACTION_LOCATION_SOURCE_SETTINGS);
            return;
        }
        if (!panel) add("Обновить список", "", "q:scan");
        ArrayList<ScanResult> scans = new ArrayList<>(wifi.getScanResults());
        scans.sort((a,b) -> Integer.compare(b.level,a.level));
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
                menu.add(new Row(ssid, type.equals("open") ? "Открытая" : "", action,
                        1 + WifiManager.calculateSignalLevel(scan.level, 4)));
            } else {
                add(ssid, (ssid.equals(name) ? "В сети " : type.equals("open") ? "Открытая " : "") +
                        scan.level + " дБм", action);
            }
        }
        if (panel) {
            add(seen.isEmpty() ? "Искать сети" : "Обновить список", "", "q:refreshWifi");
            section("Настройки Wi-Fi", 4);
        } else if (seen.isEmpty()) add("Нет видимых сетей", "", "");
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
                    status = wifi().startScan() ? "Поиск запрошен" : "Последние результаты Android";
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
                .setTitle(search ? "Найти приложение" : ssid)
                .setNegativeButton("Отмена", (dialog,which) -> hideKeyboard(text))
                .setOnCancelListener(dialog -> hideKeyboard(text))
                .setPositiveButton(search ? "Найти" : "Продолжить", (dialog,which) -> {
                    hideKeyboard(text);
                    if (search) query = text.getText().toString().trim();
                    else if (Build.VERSION.SDK_INT >= 30) {
                        target = ssid;
                        WifiJoiner.join(host, type, ssid, text.getText().toString());
                    }
                });
        if (open) builder.setMessage("Добавить открытую сеть Wi-Fi?");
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
