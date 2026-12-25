package com.altvos;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.Display;
import android.view.InputDevice;
import android.widget.EditText;
import java.util.ArrayList;
import java.util.Locale;
import java.util.TimeZone;

// The Android side owns only device queries and actions. Navigation lives in Rust.
final class DeviceSettings {
    static final class Row {
        final String label, value, action;
        final int signal; // -1 connected, 0 no indicator, 1..4 signal bars
        Row(String label, String value, String action) {
            this(label, value, action, 0);
        }
        Row(String label, String value, String action, int signal) {
            this.signal = signal;
            this.label = label;
            this.value = value;
            this.action = action;
        }
    }

    private final LauncherActivity host;
    private final SharedPreferences prefs;
    private final AudioManager audio;
    private final ArrayList<Row> rows = new ArrayList<>();
    private static final String VENDOR = "com.slimbox.tv.settings";
    private static final String MITV = "com.xiaomi.mitv.settings";
    private static final String INPUT_COMMAND = "inputSourceCommand";
    static final String DEFAULT_INPUT_COMMAND =
            "am broadcast -a com.xiaomi.mitv.settings.INPUTSOURCE_POPUP -n com.xiaomi.mitv.settings/.SettingsBroadcastReceiver";
    private static final String[] FLAGS = {"shelf", "glass", "zoom", "clock", "youtube"};

    DeviceSettings(LauncherActivity host) {
        this.host = host;
        prefs = host.getPreferences(Activity.MODE_PRIVATE);
        audio = host.getSystemService(AudioManager.class);
    }

    int flags() {
        int bits = 0;
        for (int i = 0; i < FLAGS.length; i++) {
            if (prefs.getBoolean(FLAGS[i], true)) bits |= 1 << i;
        }
        return bits | (host.walls.enabled() ? 32 : 0) | (host.walls.value("dim") << 6)
                | (prefs.getBoolean("weather", true) ? 128 : 0);
    }

    private static String on(boolean value) { return value ? "开" : "关"; }
    private void add(String label, String value, String action) {
        rows.add(new Row(label, value == null ? "" : value, action));
    }
    private void info(String label, String value) { add(label, value, ""); }
    private void page(String label, String page) { add(label, "", "page:" + page); }
    private void toggle(String label, String key) {
        add(label, on(prefs.getBoolean(key, true)), "toggle:" + key);
    }

    // On the W2 firmware SlimBOX MainSettings crashes and USER_SETTINGS immediately exits.
    static final boolean W2 = "W2".equalsIgnoreCase(Build.MODEL) && Build.VERSION.SDK_INT == 30;
    private static final String TV = "com.android.tv.settings";
    private static final String ANDROID = "com.android.settings";

    boolean available(Intent target) {
        ResolveInfo result = host.getPackageManager().resolveActivity(target, PackageManager.MATCH_DEFAULT_ONLY);
        return result != null && result.activityInfo != null && result.activityInfo.exported
                && (result.activityInfo.permission == null ||
                host.checkSelfPermission(result.activityInfo.permission) == PackageManager.PERMISSION_GRANTED);
    }

    private Intent preferred(Intent target, String first, String second) {
        for (String pkg : new String[]{first, second}) {
            Intent candidate = new Intent(target).setPackage(pkg);
            if (available(candidate)) return candidate;
        }
        return target;
    }

    private Intent intent(String action) {
        if (action.startsWith("app:")) return preferred(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", action.substring(4), null)), W2 ? ANDROID : TV, W2 ? TV : ANDROID);
        if (action.equals(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                || action.equals(Settings.ACTION_MEMORY_CARD_SETTINGS))
            return preferred(new Intent(action), ANDROID, TV);
        if (W2 && (action.equals(Settings.ACTION_WIFI_SETTINGS) || action.equals(Settings.ACTION_SOUND_SETTINGS)
                || action.equals(Settings.ACTION_SECURITY_SETTINGS)))
            return preferred(new Intent(action), ANDROID, TV);
        if (action.equals("sleepSettings")) {
            Intent sleep = new Intent().setClassName(TV, TV + ".device.display.daydream.DaydreamActivity");
            return available(sleep) ? sleep : new Intent(Settings.ACTION_SETTINGS);
        }
        if (action.equals("vendor")) return new Intent(Intent.ACTION_MAIN)
                .setClassName(VENDOR, VENDOR + ".MainSettings");
        if (action.equals("write")) return new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.fromParts("package", host.getPackageName(), null));
        return new Intent(action);
    }

    private void system(String label, String action) { system(label, "", action); }
    private void system(String label, String value, String action) {
        if (W2 && action.equals("vendor")) return;
        if (available(intent(action))) add(label, value, action);
        else if (!value.isEmpty()) info(label, value);
    }

    private void network() {
        ConnectivityManager cm = host.getSystemService(ConnectivityManager.class);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = cm.getNetworkCapabilities(active);
        String type = caps == null ? "未连接" :
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "Ethernet" :
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" :
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? "VPN" : "已连接";
        system("网络和互联网", type, Settings.ACTION_WIFI_SETTINGS);
        if (caps != null) {
            info("互联网访问", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ? "支持" : "未验证");
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                String ssid = host.network();
                if (!ssid.isEmpty()) info("网络名称", ssid);
            }
            LinkProperties props = cm.getLinkProperties(active);
            if (props != null) {
                for (LinkAddress address : props.getLinkAddresses()) {
                    if (address.getAddress() instanceof java.net.Inet4Address)
                        info("IP 地址", address.getAddress().getHostAddress());
                }
                for (java.net.InetAddress address : props.getDnsServers()) {
                    if (address instanceof java.net.Inet4Address) info("DNS", address.getHostAddress());
                }
            }
        }
        system("VPN", ApiCompat.ACTION_VPN_SETTINGS);
        system("无线网络", Settings.ACTION_WIRELESS_SETTINGS);
    }

    private void storage() {
        StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
        info("内部存储", Formatter.formatFileSize(host, fs.getTotalBytes()));
        info("可用", Formatter.formatFileSize(host, fs.getAvailableBytes()));
        info("已占用", Formatter.formatFileSize(host, fs.getTotalBytes() - fs.getAvailableBytes()));
        system("存储管理", Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
        system("外接存储", Settings.ACTION_MEMORY_CARD_SETTINGS);
    }

    private static final String ORIGINAL = "originalScreenTimeout";
    private static final int[] MINUTES = {0, 5, 15, 30, 60, 120, 240};

    private Integer timeout(boolean sleep) {
        try {
            return sleep ? Settings.Secure.getInt(host.getContentResolver(), "sleep_timeout")
                    : Settings.System.getInt(host.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT);
        } catch (Settings.SettingNotFoundException | SecurityException unavailable) {
            return null;
        }
    }

    static String duration(Integer ms) {
        if (ms == null) return "未知";
        if (ms < 0 || ms == Integer.MAX_VALUE) return "无限制";
        if (ms < 1000) return ms + "  毫秒";
        if (ms % 60000 != 0) return ms / 1000 + "  秒";
        return ms % 3600000 == 0 ? ms / 3600000 + "  小时" : ms / 60000 + "  分钟";
    }

    private void sleepRows() {
        Integer screen = timeout(false), sleep = timeout(true);
        system("屏保", Settings.ACTION_DREAM_SETTINGS);
        String sleepValue = sleep != null && sleep == 0 ? "无限制" : duration(sleep);
        // W2 TvSettings crashes creating DaydreamActivity even though it is exported.
        if (W2) info("设备休眠", sleepValue);
        else system("设备休眠", sleepValue, "sleepSettings");
        add("屏幕关闭", duration(screen), "page:interval");
        if (sleep != null && sleep > 0 && screen != null && (screen < 0 || sleep < screen))
            info("受休眠定时器限制", duration(sleep));
        if (prefs.contains(ORIGINAL) && Settings.System.canWrite(host))
            add("恢复屏幕关闭时间", duration(prefs.getInt(ORIGINAL, 0)), "timeout:restore");
    }

    private void intervalRows() {
        Integer screen = timeout(false);
        if (screen != null && Settings.System.canWrite(host)) {
            boolean matched = false;
            for (int minutes : MINUTES) {
                boolean checked = minutes == 0 ? screen < 0 || screen == Integer.MAX_VALUE
                                               : screen == minutes * 60000;
                String label = minutes == 0 ? "从不" : minutes < 60 ? minutes + "  分钟"
                        : minutes == 60 ? " 1 小时" : minutes / 60 + "  小时";
                add(label, checked ? "✓" : "", "timeout:" + minutes);
                matched |= checked;
            }
            if (!matched) info(duration(screen), "✓");
        } else {
            if (!Settings.System.canWrite(host)) system("允许修改定时器", "write");
            system("屏幕设置", Settings.ACTION_DISPLAY_SETTINGS);
        }
    }

    private boolean changeTimeout(String action) {
        Integer current = timeout(false);
        if (current == null || !Settings.System.canWrite(host)) return false;
        boolean restore = action.equals("timeout:restore");
        if (restore && !prefs.contains(ORIGINAL)) return false;
        int target;
        if (restore) target = prefs.getInt(ORIGINAL, 0);
        else if (action.equals("timeout:0")) target = Integer.MAX_VALUE;
        else target = Integer.parseInt(action.substring(8)) * 60000;
        if (current != target) {
            if (!Settings.System.putInt(host.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, target))
                return false;
            if (!restore && !prefs.contains(ORIGINAL)) prefs.edit().putInt(ORIGINAL, current).apply();
            if (!Integer.valueOf(target).equals(timeout(false))) return false;
        }
        if (restore) prefs.edit().remove(ORIGINAL).apply();
        return true;
    }

    private void populate(String page) {
        switch (page) {
            case "root":
                page("常规", "general");
                page("用户与账号", "accounts");
                page("视频与音频", "media");
                page("外观", "look");
                page("壁纸", "wall");
                page("屏保与休眠", "sleep");
                page("通知", "notifications");
                page("遥控器与设备", "remotes");
                page("无障碍功能", "access");
                page("应用", "apps");
                page("网络", "network");
                page("存储", "storage");
                page("系统", "system");
                break;
            case "general":
                page("关于本机", "about");
                page("外观", "look");
                add("屏幕关闭", duration(timeout(false)), "page:interval");
                system("语言和地区", Locale.getDefault().getDisplayLanguage(), Settings.ACTION_LOCALE_SETTINGS);
                system("键盘", Settings.ACTION_INPUT_METHOD_SETTINGS);
                system("日期和时间", host.clockText(), Settings.ACTION_DATE_SETTINGS);
                info("时区", TimeZone.getDefault().getID());
                system("隐私", ApiCompat.ACTION_PRIVACY_SETTINGS);
                system("安全", Settings.ACTION_SECURITY_SETTINGS);
                system("法律信息", ApiCompat.ACTION_SHOW_REGULATORY_INFO);
                break;
            case "about":
                info("制造商", Build.MANUFACTURER);
                info("型号", Build.MODEL);
                info("Android", Build.VERSION.RELEASE);
                info("API 版本", Integer.toString(Build.VERSION.SDK_INT));
                info("安全更新", Build.VERSION.SECURITY_PATCH);
                info("架构", Build.SUPPORTED_ABIS[0]);
                ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
                host.getSystemService(ActivityManager.class).getMemoryInfo(memory);
                info("运行内存", Formatter.formatFileSize(host, memory.totalMem));
                info("可用内存", Formatter.formatFileSize(host, memory.availMem));
                try {
                    info("altvOS", host.getPackageManager().getPackageInfo(host.getPackageName(), 0).versionName);
                } catch (PackageManager.NameNotFoundException ignored) { }
                system("Android 信息", Settings.ACTION_DEVICE_INFO_SETTINGS);
                break;
            case "accounts":
                if (!W2) system("用户", "android.settings.USER_SETTINGS");
                system("账号与同步", Settings.ACTION_SYNC_SETTINGS);
                system("添加账号", Settings.ACTION_ADD_ACCOUNT);
                break;
            case "wall":
                Wallpapers wall = host.walls;
                add("壁纸", on(wall.enabled()), "wall:enabled");
                toggle("Top Shelf", "shelf");
                add("来源", wall.local() ? "我的照片" : "Wallhaven", "wall:source");
                add("从磁盘选择", wall.value("count") + " / 12", "wall:pick");
                if (!wall.local()) add("分类", WallpaperPolicy.CATEGORIES[wall.value("category")], "wall:category");
                add("切换壁纸", WallpaperPolicy.PERIODS[wall.value("interval")], "wall:interval");
                add("变暗", wall.value("dim") * 10 + " %", "wall:dim");
                if (!wall.local() || wall.value("count") > 1) add("下一张壁纸", "", "wall:next");
                break;
            case "look":
                toggle("顶部推荐栏", "shelf");
                toggle("YouTube 品牌背景", "youtube");
                toggle("玻璃质感 Dock 栏", "glass");
                toggle("放大磁贴", "zoom");
                toggle("主屏幕时钟", "clock");
                toggle("显示天气", "weather");
                add("输入源调用指令", inputCommand(), "inputCommand");
                add("来自 Android 个人资料的照片", on(prefs.getBoolean("photo", false)
                        && host.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED), "toggle:photo");
                system("altvOS 权限", "app:" + host.getPackageName());
                break;
            case "media":
                Display.Mode mode = host.getWindowManager().getDefaultDisplay().getMode();
                system("屏幕", mode.getPhysicalWidth() + " × " + mode.getPhysicalHeight(), Settings.ACTION_DISPLAY_SETTINGS);
                info("刷新率", String.format(Locale.getDefault(), " %.2f 赫兹", mode.getRefreshRate()));
                info("HDR 支持", Build.VERSION.SDK_INT >= 24
                        && host.getWindowManager().getDefaultDisplay().getHdrCapabilities()
                        .getSupportedHdrTypes().length > 0 ? "支持" : "未声明");
                int volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                add("音量", volume + " / " + max, audio.isVolumeFixed() ? "" : "volume");
                system("声音设置", Settings.ACTION_SOUND_SETTINGS);
                system("屏幕投射", Settings.ACTION_CAST_SETTINGS);
                system("SlimBOX 视频与声音", "vendor");
                break;
            case "sleep": sleepRows(); break;
            case "interval": intervalRows(); break;
            case "notifications":
                system("Android 通知", "android.settings.NOTIFICATION_SETTINGS");
                info("altvOS 通知", Build.VERSION.SDK_INT >= 24
                        ? on(host.getSystemService(NotificationManager.class).areNotificationsEnabled()) : "支持");
                system("勿扰模式", "android.settings.ZEN_MODE_SETTINGS");
                system("通知访问权限", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                page("应用", "apps");
                break;
            case "remotes":
                system("蓝牙与配对", Settings.ACTION_BLUETOOTH_SETTINGS);
                system("实体键盘", ApiCompat.ACTION_HARD_KEYBOARD_SETTINGS);
                system("设备与 HDMI-CEC", "vendor");
                for (int id : InputDevice.getDeviceIds()) {
                    InputDevice device = InputDevice.getDevice(id);
                    if (device != null && !device.isVirtual() && (Build.VERSION.SDK_INT < 29 || device.isExternal()))
                        info("设备", device.getName());
                }
                break;
            case "access":
                system("无障碍", Settings.ACTION_ACCESSIBILITY_SETTINGS);
                system("字幕", Settings.ACTION_CAPTIONING_SETTINGS);
                system("文字大小", "android.settings.FONT_SIZE");
                break;
            case "apps":
                system("全部 Android 应用", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS);
                system("默认应用", ApiCompat.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
                system("主屏幕", ApiCompat.ACTION_HOME_SETTINGS);
                system("altvOS", "app:" + host.getPackageName());
                LauncherActivity.AppEntry[] apps = host.installedApps();
                java.util.Arrays.sort(apps, (a,b) -> a.title.compareToIgnoreCase(b.title));
                for (LauncherActivity.AppEntry app : apps) {
                    if (app.info != null) add(app.title, "", "app:" + app.packageName);
                }
                break;
            case "network": network(); break;
            case "storage": storage(); break;
            case "system":
                page("关于本机", "about");
                add("初始设置向导", "altvOS", "setup");
                system("系统更新", "android.settings.SYSTEM_UPDATE_SETTINGS");
                system("安全", Settings.ACTION_SECURITY_SETTINGS);
                system("SlimBOX 设置", "vendor");
                system("开发者选项", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
                info("重启与重置", "在 Android 菜单中");
                break;
        }
        if (!page.equals("root") && !page.equals("interval"))
            system("全部 Android 设置", Settings.ACTION_SETTINGS);
    }

    Row[] list(String page) {
        rows.clear();
        try { populate(page); }
        catch (RuntimeException unavailable) {
            add("Android 设置", "", Settings.ACTION_SETTINGS);
        }
        return rows.toArray(new Row[0]);
    }

    private boolean installed(String packageName) {
        try {
            host.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException absent) { return false; }
    }

    private boolean mitv() { return installed(MITV); }

    String inputCommand() {
        return prefs.getString(INPUT_COMMAND, DEFAULT_INPUT_COMMAND);
    }

    private void toast(String text) {
        host.runOnUiThread(() -> android.widget.Toast.makeText(host, text, android.widget.Toast.LENGTH_LONG).show());
    }

    private boolean shell(String command) {
        String cmd = command.trim();
        // On Android 6.0 an app uid cannot send to USER_ALL (-2) implicitly;
        // pin am broadcast/start to the foreground user unless configured otherwise.
        if ((cmd.startsWith("am broadcast ") || cmd.startsWith("am start "))
                && !cmd.contains("--user "))
            cmd = cmd.replaceFirst("^am (broadcast|start) ", "am $1 --user 0 ");
        try {
            Process process = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", cmd});
            process.getOutputStream().close();
            process.getErrorStream().close();
            process.getInputStream().close();
            return process.waitFor() == 0;
        } catch (Exception unavailable) { return false; }
    }

    private void editInputCommand() {
        host.runOnUiThread(() -> {
            if (host.isFinishing() || host.isDestroyed()) return;
            EditText field = new EditText(host);
            field.setInputType(InputType.TYPE_CLASS_TEXT);
            field.setSingleLine(true);
            field.setText(inputCommand());
            field.setSelection(field.getText().length());
            new AlertDialog.Builder(host)
                    .setTitle("输入源调用指令")
                    .setMessage("填写 adb shell 命令，用于将输入源按钮适配到当前设备")
                    .setView(field)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("保存", (dialog, which) -> {
                        String value = field.getText().toString().trim();
                        if (value.isEmpty()) value = DEFAULT_INPUT_COMMAND;
                        prefs.edit().putString(INPUT_COMMAND, value).apply();
                    })
                    .show();
        });
    }

    boolean apply(String action, int direction) {
        try {
            if (action.startsWith("wall:")) return host.walls.apply(action.substring(5), direction);
            if (action.equals("inputCommand")) { editInputCommand(); return true; }
            if (action.equals("mitv:input")) return shell(inputCommand());
            if (action.equals("airReceiver") || action.equals("openDisplay")) {
                String pkg = action.equals("airReceiver") ? "com.softmedia.receiver" : "com.peetzweg.opendisplay";
                if (!installed(pkg)) { toast("请安装 " + pkg); return true; }
                return shell(action.equals("airReceiver")
                        ? "am start -n com.softmedia.receiver/.app.SettingActivity"
                        : "am start -n com.peetzweg.opendisplay/app.opendisplay.android.ui.MainActivity");
            }
            if (action.startsWith("mitv:") && mitv()) {
                String activity = action.equals("mitv:adb") ? ".entry.SecurityActivity" : ".entry.MainActivity";
                host.startActivity(new Intent().setClassName(MITV, MITV + activity)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            }
            if (action.equals(Settings.ACTION_SOUND_SETTINGS) && mitv()) {
                // AOSP com.android.settings crashes on MiTV4A (SeekBar NPE);
                // MiTV settings exposes its sound popup via broadcast.
                host.sendBroadcast(new Intent("com.xiaomi.mitv.settings.sound_settings").setPackage(MITV));
                return true;
            }
            if (action.startsWith("toggle:")) {
                String key = action.substring(7);
                if (key.equals("photo")) {
                    boolean granted = host.checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                            == PackageManager.PERMISSION_GRANTED;
                    prefs.edit().putBoolean(key, !granted || !prefs.getBoolean(key, false)).apply();
                    if (!granted) host.requestPhoto();
                } else prefs.edit().putBoolean(key, !prefs.getBoolean(key, true)).apply();
            } else if (action.equals("volume")) {
                if (direction == 0) return apply(Settings.ACTION_SOUND_SETTINGS, 0);
                else audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
            } else if (action.startsWith("timeout:")) {
                return changeTimeout(action);
            } else {
                host.startActivity(intent(action));
            }
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }
}
