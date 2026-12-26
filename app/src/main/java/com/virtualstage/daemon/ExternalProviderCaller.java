package com.virtualstage.daemon;

import android.annotation.SuppressLint;
import android.content.AttributionSource;
import android.content.Context;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;
import com.virtualstage.model.StageConstants;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Invokes an app's internal ContentProvider.call() from a privileged UID-0 app_process
 * daemon via ActivityManager's external provider API (always releasing the holder).
 */
@SuppressLint("PrivateApi")
final class ExternalProviderCaller {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final String CALLER_TAG = "VirtualStage";

    private ExternalProviderCaller() {}

    static Bundle call(
            Context systemContext,
            String authority,
            int userId,
            String method,
            String arg,
            Bundle extras
    ) {
        Object am = null;
        IBinder token = new Binder();
        boolean acquired = false;
        try {
            Class<?> amClass = Class.forName("android.app.ActivityManager");
            am = amClass.getMethod("getService").invoke(null);
            if (am == null) {
                Log.w(TAG, "ExternalProviderCaller: ActivityManager.getService() returned null");
                return null;
            }

            Object holder = acquireProviderExternal(am, authority, userId, token);
            if (holder == null) {
                Log.w(TAG, "ExternalProviderCaller: getContentProviderExternal returned null for " + authority);
                return null;
            }
            acquired = true;

            Field providerField = holder.getClass().getField("provider");
            Object provider = providerField.get(holder);
            if (provider == null) {
                Log.w(TAG, "ExternalProviderCaller: ContentProviderHolder.provider is null for " + authority);
                return null;
            }

            return invokeProviderCall(systemContext, provider, authority, method, arg, extras);
        } catch (Throwable t) {
            Log.w(TAG, "ExternalProviderCaller.call failed (" + authority + "/" + method + "): " + t.getMessage());
            return null;
        } finally {
            if (acquired && am != null) {
                releaseProviderExternal(am, authority, userId, token);
            }
        }
    }

    private static Object acquireProviderExternal(Object am, String authority, int userId, IBinder token)
            throws Exception {
        try {
            Method m4 = am.getClass().getMethod(
                    "getContentProviderExternal",
                    String.class, int.class, IBinder.class, String.class
            );
            return m4.invoke(am, authority, userId, token, CALLER_TAG);
        } catch (NoSuchMethodException e) {
            Method m3 = am.getClass().getMethod(
                    "getContentProviderExternal",
                    String.class, int.class, IBinder.class
            );
            return m3.invoke(am, authority, userId, token);
        }
    }

    private static void releaseProviderExternal(Object am, String authority, int userId, IBinder token) {
        try {
            Method mUser = am.getClass().getMethod(
                    "removeContentProviderExternalAsUser",
                    String.class, IBinder.class, int.class
            );
            mUser.invoke(am, authority, token, userId);
        } catch (NoSuchMethodException e) {
            try {
                Method mLegacy = am.getClass().getMethod(
                        "removeContentProviderExternal",
                        String.class, IBinder.class
                );
                mLegacy.invoke(am, authority, token);
            } catch (Throwable t) {
                Log.d(TAG, "ExternalProviderCaller release failed: " + t.getMessage());
            }
        } catch (Throwable t) {
            Log.d(TAG, "ExternalProviderCaller release failed: " + t.getMessage());
        }
    }

    private static Bundle invokeProviderCall(
            Context systemContext,
            Object provider,
            String authority,
            String method,
            String arg,
            Bundle extras
    ) throws Exception {
        Method[] methods = provider.getClass().getMethods();

        // API 31+: call(AttributionSource, String authority, String method, String arg, Bundle extras)
        if (Build.VERSION.SDK_INT >= 31) {
            for (Method m : methods) {
                if (!"call".equals(m.getName())) continue;
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 5
                        && AttributionSource.class.isAssignableFrom(params[0])
                        && params[1] == String.class
                        && params[2] == String.class
                        && params[3] == String.class
                        && params[4] == Bundle.class) {
                    AttributionSource attr = buildAttributionSource(systemContext);
                    Object res = m.invoke(provider, attr, authority, method, arg, extras);
                    return res instanceof Bundle ? (Bundle) res : null;
                }
            }
        }

        // API 30: call(String callingPkg, String attributionTag, String authority, String method, String arg, Bundle extras)
        for (Method m : methods) {
            if (!"call".equals(m.getName())) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 6
                    && params[0] == String.class
                    && params[1] == String.class
                    && params[2] == String.class
                    && params[3] == String.class
                    && params[4] == String.class
                    && params[5] == Bundle.class) {
                Object res = m.invoke(provider, "android", null, authority, method, arg, extras);
                return res instanceof Bundle ? (Bundle) res : null;
            }
        }

        // API 29: call(String callingPkg, String authority, String method, String arg, Bundle extras)
        for (Method m : methods) {
            if (!"call".equals(m.getName())) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 5
                    && params[0] == String.class
                    && params[1] == String.class
                    && params[2] == String.class
                    && params[3] == String.class
                    && params[4] == Bundle.class) {
                Object res = m.invoke(provider, "android", authority, method, arg, extras);
                return res instanceof Bundle ? (Bundle) res : null;
            }
        }

        throw new NoSuchMethodException("No compatible IContentProvider.call signature found");
    }

    private static AttributionSource buildAttributionSource(Context systemContext) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                return new AttributionSource.Builder(Process.myUid())
                        .setPackageName("android")
                        .build();
            } catch (Throwable ignored) {
                if (systemContext != null) {
                    return systemContext.getAttributionSource();
                }
            }
        }
        return null;
    }
}
