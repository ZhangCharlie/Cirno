package io.github.adkimsm.cirno.hooks.android.activity;

import android.app.usage.UsageEvents;
import android.os.Build;
import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.BackgroundStartProtection;
import io.github.adkimsm.cirno.services.OomAdjService;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.FreezeExemptionChecker;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.ActivityRecord;

public class ActivityStatsHook extends MethodHook {
    private static final int EVENT_ACTIVITY_DESTROYED = UsageEvents.Event.ACTIVITY_STOPPED + 1;
    // PAUSED 时窗口可见性可能还在过渡（切后台动画/半透明覆盖），延迟对账兜底：
    // 栈内非顶层 Activity 可能长期 PAUSED 不发 STOPPED，只靠 STOPPED 清前台会卡死。
    private static final long PAUSED_RECONCILE_DELAY_MS = 2000;
    private static final Map<IBinder, ActivityRecord> ACTIVITY_RECORDS = new ConcurrentHashMap<>();
    private volatile Method isVisibleMethod;
    private volatile boolean isVisibleMethodResolved;

    public ActivityStatsHook(ClassLoader classLoader) {
        super(classLoader);
    }

    public static void clearForApp(String packageName, int userId) {
        if (packageName == null || ACTIVITY_RECORDS.isEmpty())
            return;
        ACTIVITY_RECORDS.values().removeIf(
                record -> record.getUserId() == userId && packageName.equals(record.getPackageName()));
    }

    public static void clearAll() {
        ACTIVITY_RECORDS.clear();
    }

    @Override
    protected void onUnhooked() {
        clearAll();
    }

    private static boolean isTrackedEvent(int event) {
        return event == UsageEvents.Event.ACTIVITY_RESUMED
                || event == UsageEvents.Event.ACTIVITY_PAUSED
                || event == UsageEvents.Event.ACTIVITY_STOPPED
                || event == EVENT_ACTIVITY_DESTROYED;
    }

    /** ActivityRecord.isVisible()/mVisible：系统侧窗口实际可见性（签名经三星 services.jar 核对）。 */
    private boolean isWindowVisible(Object activityObject) {
        try {
            if (!isVisibleMethodResolved) {
                isVisibleMethod = CakeReflection.findMethodExactIfExists(
                        activityObject.getClass(), "isVisible");
                isVisibleMethodResolved = true;
            }
            if (isVisibleMethod != null) {
                Object result = isVisibleMethod.invoke(activityObject);
                if (result instanceof Boolean visible)
                    return visible;
            }
        } catch (Throwable ignored) {
        }
        try {
            return CakeReflection.getBooleanField(activityObject, "mVisible");
        } catch (Throwable ignored) {
            // 读不到可见性时保守按可见处理，避免误冻画中画/分屏；
            // STOPPED/DESTROYED 仍会清，延迟对账也会再读一次。
            return true;
        }
    }

    private void onVisibilityTransition(AppRecord appRecord) {
        if (appRecord.getAppState().isVisible()) {
            FreezerHandler.cancelNotificationWait(appRecord.getAppState());
            FreezerService.thaw(appRecord, "进入前台");
        } else {
            OomAdjService.applyForAppAsync(appRecord);
            // 永不冻结类（系统非黑名单/白名单/Xposed 模块）不排冻结
            if (!FreezeExemptionChecker.isNeverFrozen(appRecord))
                FreezerHandler.sendFreezeMessage(appRecord, "进入后台");
        }
    }

    /**
     * 应用级延迟对账：任务切后台时栈内下层 Activity 可能不再发 PAUSED/STOPPED，
     * 其 token 会残留在 paused 集合。任一 Activity PAUSED/STOPPED 后延迟复核
     * 该应用全部 paused token 的系统实际窗口可见性，不可见的清掉。
     */
    private void schedulePausedReconcile(AppRecord appRecord) {
        AppState state = appRecord.getAppState();
        if (state.pausedActivityTokens().isEmpty())
            return;
        FreezerHandler.handler.postDelayed(() -> {
            if (appRecord.getAppState() != state)
                return;
            boolean changed = false;
            for (IBinder pausedToken : state.pausedActivityTokens()) {
                ActivityRecord pausedRecord = ACTIVITY_RECORDS.get(pausedToken);
                boolean windowVisible = pausedRecord != null
                        && isWindowVisible(pausedRecord.getInstance());
                changed |= state.reconcilePausedActivity(pausedToken, windowVisible);
            }
            if (changed && !state.isVisible()
                    && !FreezeExemptionChecker.isNeverFrozen(appRecord)) {
                // 永不冻结类只维护 visible 状态，不打对账日志、不排冻结
                Log.i("前台对账: " + appRecord.getPackageName()
                        + " PAUSED 后窗口不可见，清前台排冻结");
                onVisibilityTransition(appRecord);
            }
        }, PAUSED_RECONCILE_DELAY_MS);
    }

    @Override
    protected HookTarget[] getTargets() {
        Class<?> activityRecordClass = CakeReflection.findClassIfExists("com.android.server.wm.ActivityRecord", classLoader);
        Field tokenField = activityRecordClass == null ? null : CakeReflection.findFieldIfExists(activityRecordClass, "token");
        return new HookTarget[] {
                HookTarget.methodWithFallback("com.android.server.wm.ActivityTaskManagerService", "updateActivityUsageStats",
                        new Object[]{"com.android.server.wm.ActivityRecord", int.class},
                        SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                                ? new Object[]{int.class, "com.android.server.wm.ActivityRecord"} : null, CakeHooker.before(callback -> {
                    Object arg0 = callback.getArg(0);
                    boolean eventFirst = arg0 instanceof Integer;
                    int event = (int) (eventFirst ? arg0 : callback.getArg(1));

                    if (!isTrackedEvent(event))
                        return;

                    Object activityObject = eventFirst ? callback.getArg(1) : arg0;
                    if (activityObject == null)
                        return;

                    IBinder token;
                    try {
                        token = (IBinder) (tokenField != null
                                ? tokenField.get(activityObject)
                                : CakeReflection.getObjectField(activityObject, "token"));
                    } catch (IllegalAccessException e) {
                        token = null;
                    }
                    if (token == null)
                        return;

                    boolean resumed = event == UsageEvents.Event.ACTIVITY_RESUMED;
                    boolean paused = event == UsageEvents.Event.ACTIVITY_PAUSED;
                    ActivityRecord activityRecord;
                    if (resumed || paused) {
                        activityRecord = ACTIVITY_RECORDS.computeIfAbsent(token,
                                k -> new ActivityRecord(activityObject));
                    } else {
                        activityRecord = ACTIVITY_RECORDS.remove(token);
                        if (activityRecord == null) {
                            // RESUMED 可能在 hook 就绪前发生、map 里没记录：
                            // 不能直接 return，否则 token 残留在 visible 集合里卡死前台。
                            activityRecord = new ActivityRecord(activityObject);
                        }
                    }

                    AppRecord appRecord = activityRecord.toAppRecord();
                    if (appRecord == null)
                        return;

                    AppState state = appRecord.getAppState();
                    boolean changed;
                    if (resumed) {
                        changed = state.addActivity(token);
                    } else if (paused) {
                        changed = state.pauseActivity(token, isWindowVisible(activityObject));
                        schedulePausedReconcile(appRecord);
                    } else {
                        changed = state.removeActivity(token);
                        schedulePausedReconcile(appRecord);
                    }

                    if (state.isVisible())
                        BackgroundStartProtection.onActivityVisible(appRecord, state);

                    if (!changed)
                        return;

                    onVisibilityTransition(appRecord);
                }))
        };
    }

}
