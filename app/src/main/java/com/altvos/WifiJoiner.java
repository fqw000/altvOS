package com.altvos;

import android.app.Activity;
import android.content.Intent;
import android.net.wifi.WifiNetworkSuggestion;
import android.provider.Settings;
import android.widget.Toast;
import java.util.ArrayList;

// Loaded only on API 30+ from QuickControls.editor() / result().
final class WifiJoiner {
    private WifiJoiner() { }

    static void join(Activity host, String type, String ssid, String password) {
        try {
            WifiNetworkSuggestion.Builder b = new WifiNetworkSuggestion.Builder().setSsid(ssid);
            if ("psk".equals(type)) b.setWpa2Passphrase(password);
            else if ("sae".equals(type)) b.setWpa3Passphrase(password);
            ArrayList<WifiNetworkSuggestion> list = new ArrayList<>();
            list.add(b.build());
            host.startActivityForResult(new Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                    .putParcelableArrayListExtra(ApiCompat.EXTRA_WIFI_NETWORK_LIST, list),
                    QuickControls.ADD);
        } catch (IllegalArgumentException bad) {
            Toast.makeText(host, "请检查网络设置", Toast.LENGTH_LONG).show();
        } catch (RuntimeException unavailable) {
            // The panel shows the connection status on return.
        }
    }

    static String result(int result, Intent data) {
        if (result != Activity.RESULT_OK) return "已取消添加";
        ArrayList<Integer> codes = data == null ? null
                : data.getIntegerArrayListExtra(ApiCompat.EXTRA_WIFI_NETWORK_RESULT_LIST);
        if (codes == null || codes.isEmpty()) return "请检查连接";
        int code = codes.get(0);
        if (code == ApiCompat.ADD_WIFI_RESULT_SUCCESS) return "网络已保存";
        if (code == ApiCompat.ADD_WIFI_RESULT_ALREADY_EXISTS) return "已保存";
        return "无法添加网络";
    }
}
