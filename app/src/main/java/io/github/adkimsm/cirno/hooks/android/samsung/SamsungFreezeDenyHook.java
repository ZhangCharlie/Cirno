package io.github.adkimsm.cirno.hooks.android.samsung;

import java.lang.reflect.Field;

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
        CakeHooker.Callback skipFreezeResult = new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                callback.returnAndSkip(resolveFreezeSkipDisable());
            }
        };
        CakeHooker.Callback skipFalse = skipCallback(false);
        CakeHooker.Callback skipVoid = skipCallback(null);
        return new HookTarget[] {
                HookTarget.method(FREECESS_CONTROLLER, "freeze",
                        new Object[]{int.class, int.class, int.class, String.class}, skipFreezeResult),
                HookTarget.method(FREECESS_CONTROLLER, "freezeLocked",
                        new Object[]{int.class, FREECESS_PKG_STATUS, String.class}, skipFreezeResult),
                HookTarget.method(FREECESS_CONTROLLER, "freezeInnerLocked",
                        new Object[]{int.class, FREECESS_PKG_STATUS, String.class}, skipFreezeResult),
                HookTarget.method(FREECESS_CONTROLLER, "freezeAllProcesses",
                        new Object[]{int.class, java.util.ArrayList.class}, skipFalse),
                HookTarget.method(FREECESS_CONTROLLER, "freezeTargetProcess",
                        new Object[]{int.class, String.class}, skipFalse),
                HookTarget.method(FREECESS_CONTROLLER, "freezeForCalmMode",
                        new Object[]{FREECESS_PKG_STATUS, String.class}, skipFalse),
                HookTarget.method(FREECESS_CONTROLLER, "requestProcessFrozen",
                        new Object[]{int.class, Integer.class, boolean.class}, skipFalse),
                HookTarget.method(FREECESS_CONTROLLER, "killPkgForCalmMode",
                        new Object[]{int.class, String.class}, skipFalse),
                HookTarget.method(FREECESS_CONTROLLER, "enterOLAF",
                        new Object[]{int.class, int.class, String.class, String.class}, skipVoid),
                HookTarget.method(FREECESS_CONTROLLER, "triggerCalmMode",
                        new Object[]{java.util.ArrayList.class}, skipVoid)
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

    private static CakeHooker.Callback skipCallback(Object result) {
        return new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.BeforeHookCallback callback) {
                callback.returnAndSkip(result);
            }
        };
    }

    @Override
    public boolean isIgnoreError() {
        return !SystemChecker.isSamsung(classLoader);
    }
}
