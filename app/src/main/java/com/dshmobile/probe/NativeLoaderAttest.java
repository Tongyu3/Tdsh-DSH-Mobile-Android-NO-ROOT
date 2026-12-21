package com.dshmobile.probe;

import android.content.Context;

/**
 * Public open-compile stub for {@code NativeLoaderAttest}.
 *
 * <p>The production attestation seed and proprietary {@code tdsh-loader} build toolchain
 * are maintained in the private {@code tdsh-loader-core} repository (Copyright (c) 2026 Tongyu3,
 * All Rights Reserved; see {@code LICENSES/TDSH-LOADER-PROPRIETARY.txt}).
 *
 * <p>Community builds from this public repository compile cleanly using this stub and can use
 * {@code COMPAT_PROOT} and {@code EXPRESS_SU} modes out of the box. Authorized partners with
 * access to {@code tdsh-loader-core} generate the matching {@code assets/tdsh-loader} and
 * {@code NativeLoaderAttest.java} via {@code build_tdsh_loader.py --brand-config ... --emit-java ...}.
 */
public final class NativeLoaderAttest {

    public static final String OWNER = "Tongyu3";
    public static final String PARTNER_TAG = "public-stub";
    public static final String FINGERPRINT_TAG = "unconfigured-public-stub";
    public static final boolean ENFORCE_BINDING = true;

    private NativeLoaderAttest() { }

    public static boolean isAuthorizedPackage(Context ctx) {
        return false;
    }

    public static String runtimeCertSha256(Context ctx) {
        return "";
    }

    public static String computeHostAttest(Context ctx) {
        return "";
    }
}
