package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.PowerManager;

import java.lang.reflect.Method;
import java.util.List;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.ActivityManagerService;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.threads.FreezerHandler;

public class BroadcastIntentHook extends MethodHook {
    private static final String ACTIVITY_MANAGER_SERVICE = "com.android.server.am.ActivityManagerService";
    private static final String BROADCAST_CONTROLLER = "com.android.server.am.BroadcastController";
    private static final String TARGET_METHOD = "broadcastIntentLocked";

    public BroadcastIntentHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                target("ActivityManagerService", ACTIVITY_MANAGER_SERVICE),
                target("BroadcastController", BROADCAST_CONTROLLER)
        };
    }

    private HookTarget target(String label, String className) {
        return HookTarget.resolve(label + "#" + TARGET_METHOD,
                classLoader -> {
                    Class<?> clazz = CakeReflection.findClassIfExists(className, classLoader);
                    Method method = clazz == null ? null : findLongestBroadcastIntentLocked(clazz);
                    if (method == null) {
                        Log.i("未找到 " + label + "." + TARGET_METHOD + " 方法");
                        return List.of();
                    }
                    return List.of(method);
                },
                executable -> createHookCallback((Method) executable));
    }

    private static CakeHooker.Callback createHookCallback(Method method) {
        // broadcastIntentLocked 是持 AMS 锁的最热路径之一：
        // 参数下标在 hook 安装时一次性解析，避免每次广播都克隆参数类型数组做线性扫描
        Class<?>[] paramTypes = method.getParameterTypes();
        int intentIdx = -1;
        int userIdIdx = -1;
        for (int i = 0; i < paramTypes.length; i++) {
            if (paramTypes[i] == Intent.class && intentIdx < 0) {
                intentIdx = i;
            }
            if (paramTypes[i] == int.class && i > 3) {
                userIdIdx = i;
            }
        }

        final int intentIndex = intentIdx;
        final int userIdIndex = userIdIdx;

        return CakeHooker.before(callback -> {
            if (intentIndex < 0 || userIdIndex < 0) {
                return;
            }

            Intent intent = (Intent) callback.getArg(intentIndex);
            if (intent == null) {
                return;
            }

            String action = intent.getAction();
            if (action == null) {
                return;
            }

            // FCM / UnifiedPush / Meizu 任一命中即处理
            // （原条件 !c2dm || unified || meizu 使后两者永远过不了，是死代码）
            boolean isFcm = action.endsWith(".android.c2dm.intent.RECEIVE");
            if (!isFcm
                    && !action.equals("org.unifiedpush.android.connector.MESSAGE")
                    && !action.equals("com.meizu.flyme.push.intent.MESSAGE")) {
                return;
            }

            String packageName = intent.getComponent() == null
                    ? intent.getPackage()
                    : intent.getComponent().getPackageName();
            if (packageName == null) {
                return;
            }

            int userId = (int) callback.getArg(userIdIndex);
            // 同步回调里立即打到达日志（Log 内部异步落盘，不阻塞 AMS 锁路径），
            // 带毫秒时间戳与解冻行对比延迟；无论是否冻结/解冻都打
            Log.i((isFcm ? "FCM 推送到达" : "推送到达")
                    + " package=" + packageName + " userId=" + userId
                    + " action=" + action + pushPriority(intent)
                    + " ts=" + System.currentTimeMillis());
            acquirePushWakeLock();
            postPushUnfreeze(packageName, userId);
        });
    }


    /**
     * 推送优先级（判断息屏延迟是否普通优先级被 Doze 延后）：
     * FCM extras 里 google.priority=high/normal，priority_reduced 表示被降级，
     * 其他推送通道可能用 priority。取到的都打原始值，没有打 unknown。
     */
    private static String pushPriority(Intent intent) {
        try {
            Bundle extras = intent.getExtras();
            if (extras == null) {
                return " priority=unknown";
            }
            StringBuilder sb = new StringBuilder();
            for (String key : new String[]{"google.priority", "priority",
                    "google.priority_reduced"}) {
                if (extras.containsKey(key)) {
                    Object value = extras.get(key);
                    sb.append(' ').append(key).append('=').append(value);
                }
            }
            return sb.length() == 0 ? " priority=unknown" : sb.toString();
        } catch (Throwable ignored) {
            return " priority=unknown";
        }
    }


    private static volatile PowerManager.WakeLock pushWakeLock;

    /**
     * 推送到达同步拿 partial wakelock（15 秒超时自动释放）：
     * 息屏时 CPU 可能在解冻任务/日志落盘跑完前重新挂起，
     * 表现为解锁后才看到到达日志。thawHandler 本身已是前台优先级，
     * 缺的是不让 CPU 睡回去这一段。
     */
    private static void acquirePushWakeLock() {
        try {
            PowerManager.WakeLock wakeLock = pushWakeLock;
            if (wakeLock == null) {
                Context context = ActivityManagerService.getContext();
                if (context == null) {
                    return;
                }
                PowerManager powerManager =
                        (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                if (powerManager == null) {
                    return;
                }
                wakeLock = powerManager.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "Cirno:PushWake");
                wakeLock.setReferenceCounted(false);
                pushWakeLock = wakeLock;
            }
            wakeLock.acquire(15_000L);
        } catch (Throwable ignored) {
            // wakelock 失败不影响推送解冻本身
        }
    }

    private static void postPushUnfreeze(String packageName, int userId) {
        // 推送解冻在解冻队列中优先级最高：插队到最前，不被其他解冻任务堵
        FreezerHandler.postThawTask(
                FreezerHandler.thawKey("push", packageName, userId), () -> {
            try {
                AppRecord appRecord = AppService.get(packageName, userId);
                if (appRecord == null) {
                    return;
                }

                FreezerService.temporaryUnfreezeIfNeed(
                        appRecord,
                        FreezerService.REASON_MESSAGE_PUSH,
                        1000L * AppConfigs.getPushWakeFreezeDelay(
                                packageName, userId, GlobalVars.globalSettings.pushWakeFreezeDelay)
                );
            } catch (Throwable throwable) {
                Log.w("广播异步处理推送 package=" + packageName + " userId=" + userId, throwable);
            }
        }, true);
    }

    private static Method findLongestBroadcastIntentLocked(Class<?> clazz) {
        Method longest = null;
        for (Method method : clazz.getDeclaredMethods()) {
            if (method.getName().equals(TARGET_METHOD)) {
                if (longest == null || method.getParameterTypes().length > longest.getParameterTypes().length) {
                    longest = method;
                }
            }
        }
        return longest;
    }
}
