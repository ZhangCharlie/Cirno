package io.github.adkimsm.cirno.configs.settings;

import com.google.gson.annotations.SerializedName;

public class GlobalSettings {
    public static final String BATTERY_OPT_MODE_APP = "app";
    public static final String BATTERY_OPT_MODE_DISABLED = "disabled";
    public static final String LOG_LEVEL_NONE = "none";
    public static final String LOG_LEVEL_INFO = "info";
    public static final String LOG_LEVEL_DEBUG = "debug";
    public static final String FREEZER_MODE_UID = "uid";
    public static final String FREEZER_MODE_FROZEN = "frozen";
    public static final String HOOK_TYPE_AUTO = "auto";
    public static final String HOOK_TYPE_MILLET = "millet";
    public static final String HOOK_TYPE_HANS = "hans";
    public static final String HOOK_TYPE_VIVO = "vivo";
    public static final String HOOK_TYPE_REKERNEL = "rekernel";
    public static final String HOOK_TYPE_REKERNEL_X = "rekernel-x";
    public static final String HOOK_TYPE_REKERNEL_EBPF = "rekernel-ebpf";
    public static final String HOOK_TYPE_NKBINDER = "nkbinder";

    public int netlinkUnit;
    public String hookType = HOOK_TYPE_AUTO;
    public String freezerMode = FREEZER_MODE_UID;
    public int freezeDelay = 5;
    // 开机冻结：systemReady 时对开机被系统拉起的应用按 freezeDelay 排冻结
    public boolean bootFreeze = true;
    // 忽略 AMS Binder：AMS 派发 Service 执行（服务执行保护）时不解冻、不延后冻结。
    // 这是全局默认行为，分应用 amsBinderOverrideApps 为反向例外。
    public boolean ignoreAmsBinder = false;
    // 冻结断网：冻结成功后同步销毁该 uid 的全部 socket（TCP 发 RST），
    // 服务器立即感知断开转走 FCM；无持久防火墙状态，解冻无需恢复等待，
    // 应用醒来直接重连。默认开，networkMessageApps 分应用例外不切。
    public boolean freezeNetworkCut = true;
    // 仅推送广播唤醒后的保护窗时长（秒），不含 binder/网络等临时解冻
    @SerializedName(value = "pushWakeFreezeDelay", alternate = {"wakeFreezeDelay"})
    public int pushWakeFreezeDelay = 30;
    public int networkSpeedThreshold = 102400;
    public String batteryOptimizationMode = BATTERY_OPT_MODE_DISABLED;
    public String logLevel = LOG_LEVEL_INFO;

    public static GlobalSettings ensureInitialized(GlobalSettings settings) {
        if (settings == null) {
            return new GlobalSettings();
        }
        if (settings.hookType == null) {
            settings.hookType = HOOK_TYPE_AUTO;
        }
        if ("all_user_apps".equals(settings.batteryOptimizationMode)
                || "clear_user_apps".equals(settings.batteryOptimizationMode)) {
            settings.batteryOptimizationMode = BATTERY_OPT_MODE_DISABLED;
        } else if (!BATTERY_OPT_MODE_APP.equals(settings.batteryOptimizationMode)
                && !BATTERY_OPT_MODE_DISABLED.equals(settings.batteryOptimizationMode)) {
            settings.batteryOptimizationMode = BATTERY_OPT_MODE_DISABLED;
        }
        if (!FREEZER_MODE_FROZEN.equals(settings.freezerMode) && !FREEZER_MODE_UID.equals(settings.freezerMode)) {
            settings.freezerMode = FREEZER_MODE_UID;
        }
        // 数值下限钳制：手工编辑 JSON 写入负值/0 不应破坏冻结防抖与轮询节奏
        if (settings.freezeDelay < 0) {
            settings.freezeDelay = 5;
        }
        if (settings.pushWakeFreezeDelay < 1) {
            settings.pushWakeFreezeDelay = 30;
        }
        if (settings.networkSpeedThreshold < 1) {
            settings.networkSpeedThreshold = 102400;
        }
        if (!LOG_LEVEL_NONE.equals(settings.logLevel)
                && !LOG_LEVEL_INFO.equals(settings.logLevel)
                && !LOG_LEVEL_DEBUG.equals(settings.logLevel)) {
            settings.logLevel = LOG_LEVEL_INFO;
        }
        return settings;
    }
}
