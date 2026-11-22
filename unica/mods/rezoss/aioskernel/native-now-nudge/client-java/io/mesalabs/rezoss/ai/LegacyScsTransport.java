package io.mesalabs.rezoss.ai;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import java.util.List;

/** Older PCC platforms use the existing, system-checked service binding path. */
public final class LegacyScsTransport {
    private static final String CLIENT = "com.samsung.android.smartsuggestions";
    private static final String SERVER = "com.samsung.android.aicore";
    private static final String SERVICE = SERVER + ".ondevice.OnDeviceService";
    private static final String ACTION = "visual.intent.action.BIND_ON_DEVICE_SERVICE";
    private static final String PERMISSION = SERVER + ".permission.BIND_ON_DEVICE_SERVICE";
    private LegacyScsTransport() {}

    private static ComponentName legacyService(Context context) {
        try {
            // A present but unusable new API is not grounds for downgrading transport.
            try {
                Class.forName("android.app.ondeviceintelligence.GatewaySession", false,
                        Context.class.getClassLoader());
                return null;
            } catch (ClassNotFoundException olderPlatform) {
                // Continue only for the explicitly enabled, verified local integration.
            }
            if (context == null || !CLIENT.equals(context.getPackageName())) return null;
            int uid = Process.myUid() % 100000;
            if (uid < 30000 || uid > 39999) return null;
            if (Settings.Global.getInt(context.getContentResolver(), "rezoss_now_nudge_native", 0) != 1
                    || Settings.Global.getInt(context.getContentResolver(), "rezoss_aios_v73_backend", 0) != 1)
                return null;
            PackageManager pm = context.getPackageManager();
            ApplicationInfo client = pm.getApplicationInfo(CLIENT, 0);
            if ((client.flags & ApplicationInfo.FLAG_SYSTEM) == 0 || !client.enabled) return null;
            Intent intent = new Intent(ACTION).setPackage(SERVER);
            List<ResolveInfo> services = pm.queryIntentServices(intent, 0);
            if (services.size() != 1) return null;
            ServiceInfo service = services.get(0).serviceInfo;
            if (service == null || !SERVER.equals(service.packageName) || !SERVICE.equals(service.name)
                    || !service.enabled || !service.exported || service.applicationInfo == null
                    || !service.applicationInfo.enabled
                    || (service.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                    || !PERMISSION.equals(service.permission)
                    || pm.checkPermission(PERMISSION, CLIENT) != PackageManager.PERMISSION_GRANTED
                    || pm.checkSignatures(CLIENT, SERVER) != PackageManager.SIGNATURE_MATCH)
                return null;
            return new ComponentName(SERVER, SERVICE);
        } catch (Exception | LinkageError unavailable) {
            Log.w("RezossScsTransport", "legacy service validation unavailable");
            return null;
        }
    }

    public static boolean supportsGatewaySession(Context context) {
        boolean legacy = legacyService(context) != null;
        if (legacy) Log.i("RezossScsTransport", "using system-checked legacy SamsungAiCore binding");
        return !legacy;
    }

    public static Intent pinService(Context context, Intent original) {
        ComponentName service = legacyService(context);
        if (service == null) return original;
        // Never inherit a different action, target, selector, flags, or extras.
        return new Intent(ACTION).setComponent(service);
    }
}
