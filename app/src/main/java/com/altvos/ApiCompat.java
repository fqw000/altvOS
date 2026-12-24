package com.altvos;

// Intent actions introduced after API 23 are kept as plain strings so that the
// core launcher code contains no hard references to newer SDK symbols.
// Behaviour that genuinely requires a newer API lives in isolated helper classes
// (HomeRole, WifiJoiner) which are only loaded on devices that satisfy their
// minimum API level.
final class ApiCompat {
    static final String ACTION_VPN_SETTINGS = "android.settings.VPN_SETTINGS";
    static final String ACTION_HARD_KEYBOARD_SETTINGS = "android.settings.HARD_KEYBOARD_SETTINGS";
    static final String ACTION_PRIVACY_SETTINGS = "android.settings.PRIVACY_SETTINGS";
    static final String ACTION_SHOW_REGULATORY_INFO = "android.settings.SHOW_REGULATORY_INFO";
    static final String ACTION_HOME_SETTINGS = "android.settings.HOME_SETTINGS";
    static final String ACTION_MANAGE_DEFAULT_APPS_SETTINGS = "android.settings.MANAGE_DEFAULT_APPS_SETTINGS";
    static final String ACTION_WIFI_ADD_NETWORKS = "android.settings.WIFI_ADD_NETWORKS";
    static final String EXTRA_WIFI_NETWORK_LIST = "android.provider.extra.WIFI_NETWORK_LIST";
    static final String EXTRA_WIFI_NETWORK_RESULT_LIST = "android.provider.extra.WIFI_NETWORK_RESULT_LIST";
    static final int MATCH_SYSTEM_ONLY = 0x00100000; // API 24
    static final int ADD_WIFI_RESULT_SUCCESS = 0;
    static final int ADD_WIFI_RESULT_ALREADY_EXISTS = 2;

    private ApiCompat() { }
}
