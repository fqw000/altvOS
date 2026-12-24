package com.altvos;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

// Intent actions introduced after API 23 are kept as plain strings so that the
// core launcher code contains no hard references to newer SDK symbols.
// Behaviour that genuinely requires a newer API lives in isolated helper classes
// (UnknownApps, HomeRole, WifiJoiner, ModernSigning) which are only loaded on
// devices that satisfy their minimum API level.
final class ApiCompat {
    static final String ACTION_VPN_SETTINGS = "android.settings.VPN_SETTINGS";
    static final String ACTION_HARD_KEYBOARD_SETTINGS = "android.settings.HARD_KEYBOARD_SETTINGS";
    static final String ACTION_PRIVACY_SETTINGS = "android.settings.PRIVACY_SETTINGS";
    static final String ACTION_SHOW_REGULATORY_INFO = "android.settings.SHOW_REGULATORY_INFO";
    static final String ACTION_HOME_SETTINGS = "android.settings.HOME_SETTINGS";
    static final String ACTION_MANAGE_DEFAULT_APPS_SETTINGS = "android.settings.MANAGE_DEFAULT_APPS_SETTINGS";
    static final String ACTION_MANAGE_UNKNOWN_APP_SOURCES = "android.settings.MANAGE_UNKNOWN_APP_SOURCES";
    static final String ACTION_WIFI_ADD_NETWORKS = "android.settings.WIFI_ADD_NETWORKS";
    static final String EXTRA_WIFI_NETWORK_LIST = "android.provider.extra.WIFI_NETWORK_LIST";
    static final String EXTRA_WIFI_NETWORK_RESULT_LIST = "android.provider.extra.WIFI_NETWORK_RESULT_LIST";
    static final int MATCH_SYSTEM_ONLY = 0x00100000; // API 24
    static final int ADD_WIFI_RESULT_SUCCESS = 0;
    static final int ADD_WIFI_RESULT_ALREADY_EXISTS = 2;

    private ApiCompat() { }

    // On API 23-25 there is no per-app install permission: the global
    // "Unknown sources" switch in Security settings governs APK installation.
    static boolean canInstall(Activity host) {
        return Build.VERSION.SDK_INT < 26 || UnknownApps.canRequest(host);
    }

    static Intent installPermissionSettings(Activity host) {
        return Build.VERSION.SDK_INT >= 26
                ? UnknownApps.settingsIntent(host)
                : new Intent(Settings.ACTION_SECURITY_SETTINGS);
    }
}
