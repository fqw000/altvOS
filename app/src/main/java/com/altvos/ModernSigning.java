package com.altvos;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

// Loaded only on API 28+ from GithubRelease.download().
final class ModernSigning {
    private ModernSigning() { }

    static int flags() { return PackageManager.GET_SIGNING_CERTIFICATES; }

    static Signature[] signers(PackageInfo info) {
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    static long code(PackageInfo info) { return info.getLongVersionCode(); }
}
