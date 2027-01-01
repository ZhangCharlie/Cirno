package io.github.adkimsm.cirno.hooks.android.activity;

import android.os.Build;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.rekernel.ReKernel;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.services.MonitorBinderHub;
import io.github.adkimsm.cirno.services.NetworkSpeedMonitor;
import io.github.adkimsm.cirno.services.NetworkStateMonitor;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;
import io.github.adkimsm.cirno.services.AppService;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.FrozenRW;
import io.github.adkimsm.cirno.utils.InputMethodData;
import io.github.adkimsm.cirno.utils.ReflectUtils;
import io.github.adkimsm.cirno.utils.SystemChecker;

public class ActivityManagerSystemReadyHook extends MethodHook {
    public ActivityManagerSystemReadyHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        String ams = "com.android.server.am.ActivityManagerService";
        Class<?> service = CakeReflection.findClassIfExists(ams, classLoader);
        Object[] params = ReflectUtils.findParameterTypesOrDefault(service, "systemReady", Runnable.class);
        if (SystemChecker.isSamsung(classLoader) && Build.VERSION.SDK_INT >= 37
                && service != null && CakeReflection.findMethodExactIfExists(service, "systemReady", params) == null) {
            java.lang.reflect.Method candidate = null;
            for (java.lang.reflect.Method method : service.getDeclaredMethods()) {
                if (!method.getName().equals("systemReady") || method.getParameterCount() != 2) continue;
                Class<?>[] types = method.getParameterTypes();
                if (!Runnable.class.isAssignableFrom(types[0]) || !types[1].getName().equals("com.android.server.utils.TimingsTraceAndSlog")) continue;
                if (candidate != null) {
                    candidate = null;
                    break;
                }
                candidate = method;
            }
            if (candidate != null) params = candidate.getParameterTypes();
        }
        return new HookTarget[] {
                HookTarget.method(ams, "systemReady", params,
                        new CakeHooker.Callback() {
            @Override
            public void call(CakeHooker.AfterHookCallback callback) {
                FrozenRW.ensureFrozenCgroups();
                MonitorBinderHub.setBootCompleted();
                MonitorBinderHub.ensureBinderRegistered("ActivityManagerService.systemReady");
                NetworkSpeedMonitor.init();
                NetworkStateMonitor.init();
                ReKernel.syncMonitorNetApps();
                AudioPlaybackEvidence.refreshAll(AppService.getAllRecordsSnapshot());
                io.github.adkimsm.cirno.services.LocationEvidence.onSystemReady();
                io.github.adkimsm.cirno.services.RecordingEvidence.onSystemReady();
                io.github.adkimsm.cirno.services.ServiceExecutionEvidence.rebuildFromSystem();
                InputMethodData.initFromSettingsWithRetry();
                NotificationExemptionHandler.onSystemReady();
                io.github.adkimsm.cirno.master.AndroidHooks.completeComponentStartRecovery();
                scheduleBootFreeze();
            }
        })
        };
    }


    /**
     * 开机冻结：systemReady 时已在运行的应用（开机被系统拉起、进程启动时
     * Cirno 还没就绪而没排上冻结的）统一按 freezeDelay 排一次冻结检查。
     * 走现有冻结消息与豁免复检：前台可见、白名单、系统应用默认不冻结、
     * 定位/蓝牙等豁免命中都会跳过；systemReady 之后被拉起的应用
     * 由进程启动路径排冻结，不依赖这里。
     */
    private static void scheduleBootFreeze() {
        if (GlobalVars.globalSettings == null || !GlobalVars.globalSettings.bootFreeze) {
            Log.i("开机冻结: 全局开关关闭，跳过");
            return;
        }
        int scheduled = 0;
        for (AppRecord record : AppService.getAllRecordsSnapshot()) {
            if (record.getProcessRecords().isEmpty() || record.isFrozen()) continue;
            FreezerHandler.sendFreezeMessage(record, "开机冻结");
            scheduled++;
        }
        Log.i("开机冻结: 已为 " + scheduled + " 个应用排冻结检查");
    }
}
