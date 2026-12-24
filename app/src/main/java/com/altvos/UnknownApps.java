package com.altvos;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

// Loaded only on API 26+ (see ApiCompat.canInstall / installPermissionSettings).
final class UnknownApps {
    private UnknownApps() { }

    static boolean canRequest(Activity host) {
        return host.getPackageManager().canRequestPackageInstalls();
    }

    static Intent settingsIntent(Activity host) {
        return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + host.getPackageName()));
    }
}
