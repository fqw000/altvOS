package com.altvos;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;

// Loaded only on API 29+ (see SetupAssistant.home / request).
final class HomeRole {
    private HomeRole() { }

    static boolean isAvailable(Activity host) {
        RoleManager roles = host.getSystemService(RoleManager.class);
        return roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME);
    }

    static boolean isHome(Activity host) {
        RoleManager roles = host.getSystemService(RoleManager.class);
        return roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)
                && roles.isRoleHeld(RoleManager.ROLE_HOME);
    }

    static Intent requestIntent(Activity host) {
        RoleManager roles = host.getSystemService(RoleManager.class);
        return roles == null || !roles.isRoleAvailable(RoleManager.ROLE_HOME)
                ? null : roles.createRequestRoleIntent(RoleManager.ROLE_HOME);
    }
}
