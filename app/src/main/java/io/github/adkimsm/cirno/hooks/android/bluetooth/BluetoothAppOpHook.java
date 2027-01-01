package io.github.adkimsm.cirno.hooks.android.bluetooth;

import android.app.AppOpsManager;
import android.content.AttributionSource;
import android.os.IBinder;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.BluetoothEvidence;

/**
 * 监听 AppOpsService 中蓝牙 op（SCAN/CONNECT/ADVERTISE）的 note/start/finish。
 * 签名按三星 Android 17 services.jar 核对；op 码运行时从 AppOpsManager
 * 字段读取，读不到时用该机 framework.jar 核对的常量兜底。
 * 回调先按 op 码快速过滤，热路径开销只是一次整数比较。
 */
public class BluetoothAppOpHook extends MethodHook {
    private static final String APP_OPS_SERVICE = "com.android.server.appop.AppOpsService";

    private final int opBluetoothScan = opCode("OP_BLUETOOTH_SCAN", 77);
    private final int opBluetoothConnect = opCode("OP_BLUETOOTH_CONNECT", 111);
    private final int opBluetoothAdvertise = opCode("OP_BLUETOOTH_ADVERTISE", 114);

    public BluetoothAppOpHook(ClassLoader classLoader) {
        super(classLoader);
    }

    private static int opCode(String field, int fallback) {
        try {
            return CakeReflection.getStaticIntField(AppOpsManager.class, field);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private boolean isBluetoothOp(Object arg) {
        if (!(arg instanceof Integer code)) return false;
        return code == opBluetoothScan || code == opBluetoothConnect
                || code == opBluetoothAdvertise;
    }

    /** SyncNotedAppOp.getMode()：0=ALLOWED、4=FOREGROUND 才算真的用了蓝牙。 */
    private static boolean allowed(Object result) {
        if (result == null) return true;
        try {
            Object mode = CakeReflection.callMethod(result, "getMode");
            return mode instanceof Integer m && (m == 0 || m == 4);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private CakeHooker.Callback noteCallback(int codeIndex, int uidIndex, int pkgIndex) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                if (callback.throwable != null || !isBluetoothOp(callback.getArg(codeIndex)))
                    return;
                if (!allowed(callback.result)) return;
                Object uid = callback.getArg(uidIndex);
                Object pkg = callback.getArg(pkgIndex);
                if (uid instanceof Integer u && pkg instanceof String p)
                    BluetoothEvidence.onNote(p, u);
            }
        };
    }

    private CakeHooker.Callback noteProxyCallback() {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                if (callback.throwable != null || !isBluetoothOp(callback.getArg(0)))
                    return;
                if (!allowed(callback.result)) return;
                Object source = callback.getArg(1);
                String pkg = attributionPackage(source);
                int uid = attributionUid(source);
                if (pkg != null && uid >= 0) BluetoothEvidence.onNote(pkg, uid);
            }
        };
    }

    private CakeHooker.Callback activeCallback(boolean start, int codeIndex, int uidIndex,
            int pkgIndex) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                if (callback.throwable != null || !isBluetoothOp(callback.getArg(codeIndex)))
                    return;
                if (start && !allowed(callback.result)) return;
                Object uid = callback.getArg(uidIndex);
                Object pkg = callback.getArg(pkgIndex);
                if (uid instanceof Integer u && pkg instanceof String p) {
                    if (start) BluetoothEvidence.onActiveStart(p, u);
                    else BluetoothEvidence.onActiveFinish(p, u);
                }
            }
        };
    }

    private CakeHooker.Callback activeProxyCallback(boolean start) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                if (callback.throwable != null || !isBluetoothOp(callback.getArg(1)))
                    return;
                if (start && !allowed(callback.result)) return;
                Object source = callback.getArg(2);
                String pkg = attributionPackage(source);
                int uid = attributionUid(source);
                if (pkg == null || uid < 0) return;
                if (start) BluetoothEvidence.onActiveStart(pkg, uid);
                else BluetoothEvidence.onActiveFinish(pkg, uid);
            }
        };
    }

    private static String attributionPackage(Object source) {
        try {
            Object pkg = CakeReflection.callMethod(source, "getPackageName");
            if (pkg instanceof String p && !p.isEmpty()) return p;
            Object next = CakeReflection.callMethod(source, "getNext");
            return next == null ? null : attributionPackage(next);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int attributionUid(Object source) {
        try {
            Object uid = CakeReflection.callMethod(source, "getUid");
            if (uid instanceof Integer u && u >= 0) return u;
            Object next = CakeReflection.callMethod(source, "getNext");
            return next == null ? -1 : attributionUid(next);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method(APP_OPS_SERVICE, "noteOperation",
                        new Object[]{int.class, int.class, String.class, String.class,
                                boolean.class, String.class, boolean.class},
                        noteCallback(0, 1, 2)),
                HookTarget.method(APP_OPS_SERVICE, "noteOperationForDevice",
                        new Object[]{int.class, int.class, String.class, String.class,
                                int.class, boolean.class, String.class, boolean.class},
                        noteCallback(0, 1, 2)),
                HookTarget.method(APP_OPS_SERVICE, "noteOperationUnchecked",
                        new Object[]{int.class, int.class, String.class, String.class,
                                int.class, int.class, String.class, String.class,
                                int.class, int.class, boolean.class, String.class,
                                boolean.class, int.class},
                        noteCallback(0, 1, 2)),
                HookTarget.method(APP_OPS_SERVICE, "noteProxyOperation",
                        new Object[]{int.class, AttributionSource.class, boolean.class,
                                String.class, boolean.class, boolean.class},
                        noteProxyCallback()),
                HookTarget.method(APP_OPS_SERVICE, "startOperation",
                        new Object[]{IBinder.class, int.class, int.class, String.class,
                                String.class, boolean.class, boolean.class, String.class,
                                boolean.class, int.class, int.class},
                        activeCallback(true, 1, 2, 3)),
                HookTarget.method(APP_OPS_SERVICE, "startOperationForDevice",
                        new Object[]{IBinder.class, int.class, int.class, String.class,
                                String.class, int.class, boolean.class, boolean.class,
                                String.class, boolean.class, int.class, int.class},
                        activeCallback(true, 1, 2, 3)),
                HookTarget.method(APP_OPS_SERVICE, "startProxyOperation",
                        new Object[]{IBinder.class, int.class, AttributionSource.class,
                                boolean.class, boolean.class, String.class, boolean.class,
                                boolean.class, int.class, int.class, int.class},
                        activeProxyCallback(true)),
                HookTarget.method(APP_OPS_SERVICE, "finishOperation",
                        new Object[]{IBinder.class, int.class, int.class, String.class,
                                String.class},
                        activeCallback(false, 1, 2, 3)),
                HookTarget.method(APP_OPS_SERVICE, "finishOperationForDevice",
                        new Object[]{IBinder.class, int.class, int.class, String.class,
                                String.class, int.class},
                        activeCallback(false, 1, 2, 3)),
                HookTarget.method(APP_OPS_SERVICE, "finishProxyOperation",
                        new Object[]{IBinder.class, int.class, AttributionSource.class,
                                boolean.class},
                        activeProxyCallback(false)),
        };
    }
}
