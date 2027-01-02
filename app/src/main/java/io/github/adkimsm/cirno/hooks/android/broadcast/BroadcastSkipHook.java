package io.github.adkimsm.cirno.hooks.android.broadcast;

import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Build;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.services.FreezerService;
import io.github.adkimsm.cirno.services.ProcessService;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class BroadcastSkipHook extends MethodHook {
    private static final String ACTION_FAIR_MEMORY_TRIM = "itgsa.intent.action.TRIM";
    private static final String ACTION_FAIR_MEMORY_KILL = "itgsa.intent.action.KILL";
    private static final long FAIR_MEMORY_UNFREEZE_INTERVAL_MS = 3000L;
    // 显式广播唤醒只需够投递与拉起 Activity：进前台后前台豁免接管，
    // 留在后台到期复冻复检，不需要长保护窗（与 binder 临时解冻一致）。
    private static final long EXPLICIT_WAKE_UNFREEZE_INTERVAL_MS = 3000L;

    public BroadcastSkipHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        Object[] params = targetParams();
        if (params == null)
            return new HookTarget[0];
        return new HookTarget[] {
                HookTarget.resolve(targetClass() + "#" + targetMethod(),
                        classLoader -> {
                            Class<?> clazz = CakeReflection.findClassIfExists(targetClass(), classLoader);
                            if (clazz == null)
                                return List.of();

                            Method method = CakeReflection.findMethodExactIfExists(clazz, targetMethod(), params);
                            if (method == null && SystemChecker.isVivo(classLoader) && Build.VERSION.SDK_INT >= 36)
                                method = findVivoFallback(clazz);
                            return method == null ? List.of() : List.of(method);
                        },
                        executable -> targetCallback())
        };
    }

    private String targetClass() {
        return "com.android.server.am.BroadcastSkipPolicy";
    }

    private String targetMethod() {
        return "shouldSkipMessage";
    }

    private Object[] targetParams() {
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37)
            return new Object[]{"com.android.server.am.BroadcastRecord", Object.class, boolean.class};
        // vivo Android 16+: 6 参数版本 (BroadcastRecord, BroadcastFilter, boolean, boolean, int, IVivoBroadcastQueueModern)
        if (SystemChecker.isVivo(classLoader) && Build.VERSION.SDK_INT >= 36)
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, boolean.class, int.class, "com.android.server.am.IVivoBroadcastQueueModern");
        // vivo 旧版本: 5 参数版本 (BroadcastRecord, BroadcastFilter, boolean, int, IVivoBroadcastQueueModern)
        if (SystemChecker.isVivo(classLoader))
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class, "com.android.server.am.IVivoBroadcastQueueModern");
        // Android 15+ 非 vivo: 3 参数版本 (BroadcastRecord, BroadcastFilter, boolean)
        if (Build.VERSION.SDK_INT >= 36)
            return ReflectUtils.findParameterTypesOrDefault(
                    CakeReflection.findClassIfExists(targetClass(), classLoader),
                    targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class);
        // Android 14 及以下: 2 参数版本 (BroadcastRecord, BroadcastFilter)
        return ReflectUtils.findParameterTypesOrDefault(
                CakeReflection.findClassIfExists(targetClass(), classLoader),
                targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter");
    }

    // 部分 vivo Android 16+ 机型只保留 5 参数版本 (BroadcastRecord, BroadcastFilter, boolean, int, IVivoBroadcastQueueModern)
    private Method findVivoFallback(Class<?> clazz) {
        Method method = CakeReflection.findMethodExactIfExists(
                clazz, targetMethod(), "com.android.server.am.BroadcastRecord", "com.android.server.am.BroadcastFilter", boolean.class, int.class, "com.android.server.am.IVivoBroadcastQueueModern");
        if (method == null || method.getReturnType() != String.class)
            return null;
        return method;
    }

    private CakeHooker.Callback targetCallback() {
        boolean samsungAndroid17 = SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37;
        Class<?> broadcastFilter = CakeReflection.findClassIfExists("com.android.server.am.BroadcastFilter", classLoader);
        Class<?> broadcastRecord = CakeReflection.findClassIfExists("com.android.server.am.BroadcastRecord", classLoader);
        Class<?> receiverList = CakeReflection.findClassIfExists("com.android.server.am.ReceiverList", classLoader);
        Field intentField = broadcastRecord == null ? null : CakeReflection.findFieldIfExists(broadcastRecord, "intent");
        Field receiverListField = broadcastFilter == null ? null : CakeReflection.findFieldIfExists(broadcastFilter, "receiverList");
        Field appField = receiverList == null ? null : CakeReflection.findFieldIfExists(receiverList, "app");
        return CakeHooker.after(callback -> {
            try {
                if (callback.result != null) {
                    return;
                }

                Object record = callback.getArg(0);
                if (record == null) {
                    return;
                }

                Object filter = callback.getArg(1);
                if (filter == null) {
                    return;
                }

                Intent intent0 = (Intent) (intentField != null
                        ? intentField.get(record)
                        : CakeReflection.getObjectField(record, "intent"));
                String action0 = intent0 == null ? null : intent0.getAction();

                // 清单接收器（ResolveInfo）：此前直接放行，广播 oneway binder
                // 投递到冻结进程队列堆积，队列满后 RemoteException，
                // 系统以 Can't deliver broadcast (UNDELIVERED_BROADCAST) 杀进程
                // （头条 03:46 实证）。冻结时跳过；推送/FairMemory 先同步解冻再放行；
                // 已验证的交互发送（通知点击/媒体键）放行，由恢复路径解冻。
                if (filter instanceof ResolveInfo resolveInfo) {
                    if (resolveInfo.activityInfo == null) return;
                    String pkg = resolveInfo.activityInfo.packageName;
                    int userId = CakeReflection.getIntField(record, "userId");
                    if (AppConfigs.isAutostartBlocked(pkg, userId)) {
                        callback.result = "Skipping deliver [Cirno]: autostart blocked";
                        return;
                    }
                    AppRecord appRecord = AppService.peek(pkg, userId);
                    if (appRecord == null || !appRecord.isFrozen()) return;
                    if (InteractionBroadcastHook.allowsManifestDelivery(record, resolveInfo)) return;
                    if (isPushBroadcast(action0)) {
                        FreezerService.temporaryUnfreezeIfNeed(appRecord,
                                FreezerService.REASON_MESSAGE_PUSH,
                                1000L * AppConfigs.getPushWakeFreezeDelay(pkg, userId,
                                        GlobalVars.globalSettings.pushWakeFreezeDelay));
                        return;
                    }
                    if (isFairMemoryBroadcast(action0)) {
                        FreezerService.temporaryUnfreezeIfNeed(appRecord,
                                "FairMemory广播(" + action0 + ")",
                                FAIR_MEMORY_UNFREEZE_INTERVAL_MS);
                        return;
                    }
                    // 显式组件广播 / SystemUI 定向广播是明确唤醒意图（通知点击
                    // PendingIntent 多为此类），跳过会让点通知唤醒不了应用。
                    // 先临时解冻再放行，投递到已解冻进程不会堆积被杀；
                    // 隐式系统广播（小部件更新等）继续跳过防 UNDELIVERED_BROADCAST。
                    String caller = null;
                    try { caller = (String) CakeReflection.getObjectField(record, "callerPackage"); }
                    catch (Throwable ignored) {}
                    String component = intent0 == null || intent0.getComponent() == null ? null : intent0.getComponent().flattenToShortString();
                    if (isExplicitWake(intent0 == null || intent0.getComponent() == null ? null : intent0.getComponent().getPackageName(), intent0 == null ? null : intent0.getPackage(), pkg, caller)) {
                        FreezerService.temporaryUnfreezeIfNeed(appRecord,
                                "显式广播唤醒(action=" + action0 + " sender=" + caller + " component=" + component + ")", EXPLICIT_WAKE_UNFREEZE_INTERVAL_MS);
                        return;
                    }
                    if (component != null) {
                        Log.d("跳过显式广播 " + pkg + " action=" + action0 + " sender=" + caller + " component=" + component);
                    }
                    callback.result = "Skipping deliver [Cirno]: frozen process (manifest)";
                    return;
                }

                if (samsungAndroid17 && (broadcastFilter == null || !broadcastFilter.isInstance(filter))) {
                    return;
                }

                Intent intent = (Intent) (intentField != null
                        ? intentField.get(record)
                        : CakeReflection.getObjectField(record, "intent"));
                String action = intent == null ? null : intent.getAction();

                if (isFairMemoryBroadcast(action)) {
                    postFairMemoryTemporaryUnfreeze(filter, action);
                }

                Object receiver = receiverListField != null
                        ? receiverListField.get(filter)
                        : CakeReflection.getObjectField(filter, "receiverList");
                if (receiver == null) {
                    return;
                }

                Object app = appField != null
                        ? appField.get(receiver)
                        : CakeReflection.getObjectField(receiver, "app");
                if (app == null) {
                    return;
                }

                if (InteractionBroadcastHook.allowsRegisteredDelivery(record, filter, app, -1, false)) return;

                ProcessRecord processRecord = ProcessService.getProcessRecord(app);
                if (processRecord == null) {
                    return;
                }

                String packageName = processRecord.getPackageName();
                int userId = processRecord.getUserId();
                if (AppConfigs.isAutostartBlocked(packageName, userId)) {
                    callback.result = "Skipping deliver [Cirno]: autostart blocked";
                    return;
                }

                if (processRecord.isFrozen()) {
                    if (isFairMemoryBroadcast(action)) {
                        return;
                    }
                    callback.result = "Skipping deliver [Cirno]: frozen process";
                }
            } catch (Exception e) {
                Log.e("BroadcastSkipHook 处理失败", e);
            }
        });
    }

    @Override
    public int getMinVersion() {
        return Build.VERSION_CODES.UPSIDE_DOWN_CAKE;
    }


    // 只有通知点击类才解冻：发送方必须是 SystemUI/android。
    // 应用自发显式广播（如微信 AlarmReceiver 周期闹钟，action=null，
    // 约 15 分钟一次）不解冻，跳过投递防 UNDELIVERED_BROADCAST 杀进程。
    public static boolean isExplicitWake(String componentPackage, String intentPackage,
                                         String pkg, String callerPackage) {
        if (pkg == null) return false;
        if (!"com.android.systemui".equals(callerPackage) && !"android".equals(callerPackage))
            return false;
        if (componentPackage != null) return pkg.equals(componentPackage);
        return pkg.equals(intentPackage);
    }

    private static boolean isPushBroadcast(String action) {
        return action != null && (action.endsWith(".android.c2dm.intent.RECEIVE")
                || action.equals("org.unifiedpush.android.connector.MESSAGE")
                || action.equals("com.meizu.flyme.push.intent.MESSAGE"));
    }

    private static boolean isFairMemoryBroadcast(String action) {
        return ACTION_FAIR_MEMORY_TRIM.equals(action) || ACTION_FAIR_MEMORY_KILL.equals(action);
    }

    private static void postFairMemoryTemporaryUnfreeze(Object filter, String action) {
        Handlers.broadcast.post(() -> {
            try {
                Object receiver = CakeReflection.getObjectField(filter, "receiverList");
                if (receiver == null) {
                    return;
                }

                Object app = CakeReflection.getObjectField(receiver, "app");
                if (app == null) {
                    return;
                }

                ProcessRecord processRecord = ProcessService.getProcessRecord(app);
                if (processRecord == null || !processRecord.isFrozen()) {
                    return;
                }

                FreezerService.temporaryUnfreezeIfNeed(
                        processRecord.getPackageName(),
                        processRecord.getUserId(),
                        "FairMemory广播(" + action + ")",
                        FAIR_MEMORY_UNFREEZE_INTERVAL_MS
                );
            } catch (Throwable throwable) {
                Log.e("FairMemory 广播临时解冻失败", throwable);
            }
        });
    }
}
