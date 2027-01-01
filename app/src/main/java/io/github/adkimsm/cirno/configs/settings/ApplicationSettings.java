package io.github.adkimsm.cirno.configs.settings;

import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class ApplicationSettings {
    public Set<String> blackApps = new HashSet<>();
    public Set<String> backgroundPlayApps = new HashSet<>();
    public Set<String> locationUseApps = new HashSet<>();
    public Set<String> bluetoothApps = new HashSet<>();
    public Set<String> ignoreBinderApps = new HashSet<>();
    // AMS Binder 例外集合：在集合内 = 与全局 ignoreAmsBinder 相反
    public Set<String> amsBinderOverrideApps = new HashSet<>();
    public Set<String> whiteApps = new HashSet<>();
    public Set<String> networkMessageApps = new HashSet<>();
    public Set<String> networkSpeedApps = new HashSet<>();
    public Set<String> ongoingNotificationApps = new HashSet<>();
    public Set<String> blockAutostartApps = new HashSet<>();
    public Set<String> frozenProcessExclusions = new HashSet<>();
    public Set<String> killedProcesses = new HashSet<>();
    public Map<String, Integer> backgroundOomAdjApps = new HashMap<>();
    public Map<String, Boolean> batteryOptimizationApps = new HashMap<>();
    // 按应用覆盖推送唤醒冻结延迟（秒，1-120）；无条目 = 跟随全局 pushWakeFreezeDelay
    public Map<String, Integer> pushWakeFreezeDelayApps = new HashMap<>();
    // 按应用定时解冻：key 存在即启用，value 为冻结后到临时解冻的间隔（分钟）
    public Map<String, Integer> scheduledThawIntervalApps = new HashMap<>();
    // 按应用定时解冻的临时解冻时长（秒）；无条目用默认 30 秒
    public Map<String, Integer> scheduledThawDurationApps = new HashMap<>();

    public static ApplicationSettings ensureInitialized(ApplicationSettings settings) {
        ApplicationSettings target = settings == null ? new ApplicationSettings() : settings;

        if (target.blackApps == null) target.blackApps = new HashSet<>();
        if (target.backgroundPlayApps == null) target.backgroundPlayApps = new HashSet<>();
        if (target.locationUseApps == null) target.locationUseApps = new HashSet<>();
        if (target.bluetoothApps == null) target.bluetoothApps = new HashSet<>();
        if (target.ignoreBinderApps == null) target.ignoreBinderApps = new HashSet<>();
        if (target.amsBinderOverrideApps == null) target.amsBinderOverrideApps = new HashSet<>();
        if (target.whiteApps == null) target.whiteApps = new HashSet<>();
        if (target.networkMessageApps == null) target.networkMessageApps = new HashSet<>();
        if (target.networkSpeedApps == null) target.networkSpeedApps = new HashSet<>();
        if (target.ongoingNotificationApps == null) target.ongoingNotificationApps = new HashSet<>();
        if (target.blockAutostartApps == null) target.blockAutostartApps = new HashSet<>();
        if (target.frozenProcessExclusions == null) target.frozenProcessExclusions = new HashSet<>();
        if (target.killedProcesses == null) target.killedProcesses = new HashSet<>();
        if (target.backgroundOomAdjApps == null) target.backgroundOomAdjApps = new HashMap<>();
        if (target.batteryOptimizationApps == null) target.batteryOptimizationApps = new HashMap<>();
        if (target.pushWakeFreezeDelayApps == null) target.pushWakeFreezeDelayApps = new HashMap<>();
        if (target.scheduledThawIntervalApps == null) target.scheduledThawIntervalApps = new HashMap<>();
        if (target.scheduledThawDurationApps == null) target.scheduledThawDurationApps = new HashMap<>();

        return target;
    }
}
