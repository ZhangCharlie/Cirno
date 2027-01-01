package io.github.adkimsm.cirno.hooks.android.samsung;

import android.os.SystemClock;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.utils.SystemChecker;

/**
 * 从源头拒绝三星 OneUI Freecess 的冻结请求。
 *
 * <p>三星设备上 system_server 内的 {@code com.android.server.am.FreecessController}
 * 会按自己的策略（息屏、OLAF、CalmMode 等）冻结应用，与 Cirno 抢写
 * cgroup.freeze 且状态记录互不知晓：Cirno 解冻后 Freecess 可能再次冻回，
 * Freecess 冻结的应用 Cirno 也不知道。
 *
 * <p>签名取自 Galaxy S23 Ultra（Android 17 / OneUI）services.jar 实测：
 * {@code freeze/freezeLocked/freezeInnerLocked} 返回 {@code FreezeResult} 枚举，
 * 其中已有 {@code FREEZE_SKIP_DISABLE} 一档，拒绝时原样返回该值，
 * 调用方走的正是“冻结被禁用”的既有分支。
 *
 * <p>与 {@code HonorFreezeDenyHook} 一致，本 hook 为三星设备常驻行为，
 * 与冻结后端无关：切换 Re-Kernel / nkBinder 时不卸载。
 * 只拒绝冻结，不拦截解冻——已存在的 Freecess 冻结仍可被正常释放。
 */
public class SamsungFreezeDenyHook extends MethodHook {
    private static final String FREECESS_CONTROLLER = "com.android.server.am.FreecessController";
    private static final String FREECESS_PKG_STATUS = "com.android.server.am.FreecessPkgStatus";
    private static final String FREEZE_RESULT = "com.android.server.am.FreezeResult";

    // 拦截日志打到 logcat，与 Freecess 自身日志同 tag 方便一起 grep 验证。
    // 限频聚合：同一入口+目标 60 秒内只打一条，其间次数累计在下一条里报。
    private static final String LOG_TAG = "FreecessController";
    private static final long LOG_INTERVAL_MS = 60_000L;
    private static final ConcurrentHashMap<String, long[]> logState = new ConcurrentHashMap<>();

    private volatile Object freezeSkipDisable;
    private volatile boolean freezeSkipDisableResolved;

    public SamsungFreezeDenyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        if (!SystemChecker.isSamsung(classLoader)) {
            return new HookTarget[0];
        }
        return new HookTarget[] {
                HookTarget.method(FREECESS_CONTROLLER, "freeze",
                        new Object[]{int.class, int.class, int.class, String.class}, skipCallback("freeze", true)),
                HookTarget.method(FREECESS_CONTROLLER, "freezeLocked",
                        new Object[]{int.class, FREECESS_PKG_STATUS, String.class}, skipCallback("freezeLocked", true)),
                HookTarget.method(FREECESS_CONTROLLER, "freezeInnerLocked",
                        new Object[]{int.class, FREECESS_PKG_STATUS, String.class}, skipCallback("freezeInnerLocked", true)),
                HookTarget.method(FREECESS_CONTROLLER, "freezeAllProcesses",
                        new Object[]{int.class, java.util.ArrayList.class}, skipCallback("freezeAllProcesses", false)),
                HookTarget.method(FREECESS_CONTROLLER, "freezeTargetProcess",
                        new Object[]{int.class, String.class}, skipCallback("freezeTargetProcess", false)),
                HookTarget.method(FREECESS_CONTROLLER, "freezeForCalmMode",
                        new Object[]{FREECESS_PKG_STATUS, String.class}, skipCallback("freezeForCalmMode", false)),
                HookTarget.method(FREECESS_CONTROLLER, "requestProcessFrozen",
                        new Object[]{int.class, Integer.class, boolean.class}, skipCallback("requestProcessFrozen", false)),
                HookTarget.method(FREECESS_CONTROLLER, "killPkgForCalmMode",
                        new Object[]{int.class, String.class}, skipCallback("killPkgForCalmMode", false)),
                HookTarget.method(FREECESS_CONTROLLER, "enterOLAF",
                        new Object[]{int.class, int.class, String.class, String.class}, skipCallback("enterOLAF", null)),
                HookTarget.method(FREECESS_CONTROLLER, "triggerCalmMode",
                        new Object[]{java.util.ArrayList.class}, skipCallback("triggerCalmMode", null))
        };
    }

    private Object resolveFreezeSkipDisable() {
        if (!freezeSkipDisableResolved) {
            synchronized (this) {
                if (!freezeSkipDisableResolved) {
                    try {
                        Class<?> clazz = CakeReflection.findClassIfExists(FREEZE_RESULT, classLoader);
                        if (clazz != null) {
                            Field field = clazz.getField("FREEZE_SKIP_DISABLE");
                            freezeSkipDisable = field.get(null);
                        }
                    } catch (Throwable ignored) {
                        freezeSkipDisable = null;
                    }
                    freezeSkipDisableResolved = true;
                }
            }
        }
        return freezeSkipDisable;
    }

    private CakeHooker.Callback skipCallback(String method, Object result) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                logIntercept(method, callback);
                callback.returnAndSkip("freeze".equals(method)
                        || "freezeLocked".equals(method)
                        || "freezeInnerLocked".equals(method)
                        ? resolveFreezeSkipDisable() : result);
            }
        };
    }

    private void logIntercept(String method, CakeHooker.BeforeHookCallback callback) {
        try {
            StringBuilder args = new StringBuilder();
            Object[] argArray = callback.getArgs();
            for (int i = 0; argArray != null && i < argArray.length; i++) {
                if (i > 0)
                    args.append(", ");
                args.append(describeArg(argArray[i]));
            }
            String detail = method + "(" + args + ")";
            long now = SystemClock.elapsedRealtime();
            long[] state = logState.computeIfAbsent(detail, k -> new long[]{0L, 0L});
            long suppressed;
            synchronized (state) {
                if (state[0] != 0 && now - state[0] < LOG_INTERVAL_MS) {
                    state[1]++;
                    return;
                }
                suppressed = state[1];
                state[0] = now;
                state[1] = 0;
            }
            android.util.Log.i(LOG_TAG, "Cirno deny Freecess " + detail
                    + (suppressed > 0 ? " (suppressed " + suppressed + " in last 60s)" : ""));
        } catch (Throwable ignored) {
        }
    }

    private static String describeArg(Object arg) {
        if (arg == null)
            return "null";
        if (arg instanceof Number || arg instanceof Boolean || arg instanceof String)
            return String.valueOf(arg);
        if (arg instanceof List<?> list)
            return "list[size=" + list.size() + "]";
        // FreecessPkgStatus 等对象：尽量取包名字段，取不到用类名
        for (String field : new String[]{"packageName", "mPackageName", "pkgName", "mPkgName"}) {
            try {
                Object value = CakeReflection.getObjectField(arg, field);
                if (value instanceof String pkg && !pkg.isEmpty())
                    return pkg;
            } catch (Throwable ignored) {
            }
        }
        return arg.getClass().getSimpleName();
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isSamsung(classLoader);
    }
}
