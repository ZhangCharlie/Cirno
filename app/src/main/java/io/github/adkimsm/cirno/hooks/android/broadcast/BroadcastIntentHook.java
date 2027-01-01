package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Intent;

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
                    + " action=" + action + " ts=" + System.currentTimeMillis());
            postPushUnfreeze(packageName, userId);
        });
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
