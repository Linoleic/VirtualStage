package com.virtualstage.daemon;

import android.annotation.SuppressLint;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;
import android.os.Process;
import android.util.Log;
import com.virtualstage.model.StageConstants;

/**
 * Resolves a {@link Context} whose packageName / opPackageName / AttributionSource
 * matches the current process UID (especially {@code com.android.shell} for UID 2000).
 */
@SuppressLint("PrivateApi")
final class StageContextHelper {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final String SHELL_PACKAGE = "com.android.shell";

    private StageContextHelper() {
    }

    static Context resolveContext(Context provided, boolean shizukuMode) {
        Context base = provided != null ? provided : obtainSystemContext();
        int uid = Process.myUid();
        if (!shizukuMode || uid == 0 || uid == Process.SYSTEM_UID) {
            return base;
        }
        if (SHELL_PACKAGE.equals(safePackageName(base))) {
            return base;
        }
        if (base != null) {
            try {
                Context shellCtx = base.createPackageContext(SHELL_PACKAGE, Context.CONTEXT_IGNORE_SECURITY);
                if (shellCtx != null && SHELL_PACKAGE.equals(safePackageName(shellCtx))) {
                    return shellCtx;
                }
            } catch (Throwable t) {
                Log.w(TAG, "createPackageContext(com.android.shell) failed: " + t.getMessage());
            }
        }
        if (base == null) {
            base = obtainSystemContext();
        }
        return base != null ? new ShellContextWrapper(base, SHELL_PACKAGE, uid) : null;
    }

    private static Context obtainSystemContext() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Object at = atClass.getMethod("currentActivityThread").invoke(null);
            if (at == null) {
                at = atClass.getMethod("systemMain").invoke(null);
            }
            return (Context) atClass.getMethod("getSystemContext").invoke(at);
        } catch (Throwable t) {
            Log.e(TAG, "obtainSystemContext failed: " + t.getMessage());
            return null;
        }
    }

    private static String safePackageName(Context ctx) {
        if (ctx == null) return "";
        try {
            String pkg = ctx.getPackageName();
            return pkg != null ? pkg : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static final class ShellContextWrapper extends ContextWrapper {
        private final String packageName;
        private final int uid;
        private final Object attributionSource;

        ShellContextWrapper(Context base, String packageName, int uid) {
            super(base);
            this.packageName = packageName;
            this.uid = uid;
            this.attributionSource = buildAttributionSource(uid, packageName);
        }

        private static Object buildAttributionSource(int uid, String pkg) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return null;
            }
            try {
                return new AttributionSource.Builder(uid).setPackageName(pkg).build();
            } catch (Throwable ignored) {
                return null;
            }
        }

        @Override
        public String getPackageName() {
            return packageName;
        }

        @Override
        public String getOpPackageName() {
            return packageName;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public AttributionSource getAttributionSource() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && attributionSource instanceof AttributionSource) {
                return (AttributionSource) attributionSource;
            }
            return super.getAttributionSource();
        }
    }
}
