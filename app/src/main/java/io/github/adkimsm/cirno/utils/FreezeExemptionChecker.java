package io.github.adkimsm.cirno.utils;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.FreezeExemption;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.handlers.NotificationExemptionHandler;
import io.github.adkimsm.cirno.services.AudioPlaybackEvidence;

public class FreezeExemptionChecker {
    /**
     * 检查应用是否豁免于冻结。
     * 返回豁免原因，null 表示应被冻结。
     *
     * 优先级：已冻结 → 等待通知 → 前台 → 无障碍 → 白名单 → 输入法 → 自动填充 → 通行密钥 → 系统应用 → 能力豁免
     * 黑名单只对系统应用有效，作用仅是解除系统应用默认不冻结的限制；
     * 白名单作用是不冻结，黑名单不覆盖白名单与能力豁免。
     */
    /**
     * 永不冻结类：白名单、系统应用（非黑名单）、Xposed 模块。
     * 这类应用不需要前台对账排冻结（visible 状态仍维护供显示）。
     * 黑名单系统应用不在此列，仍要对账。
     */
    public static boolean isNeverFrozen(AppRecord appRecord) {
        if (appRecord == null)
            return false;
        String pkg = appRecord.getPackageName();
        int userId = appRecord.getUserId();
        if (AppConfigs.isWhiteApp(pkg, userId))
            return true;
        boolean systemApp = PKGUtils.isSystemApp(appRecord.getApplicationInfo());
        if (systemApp && !AppConfigs.isBlackApp(pkg, userId))
            return true;
        return XposedModuleDetector.isXposedModule(appRecord);
    }

    public static FreezeExemption check(AppRecord appRecord) {
        if (appRecord == null || appRecord.isFrozen()) {
            return null;
        }
        return checkIgnoringFrozen(appRecord);
    }

    public static FreezeExemption checkIgnoringFrozen(AppRecord appRecord) {
        if (appRecord == null) {
            return null;
        }

        AppState appState = appRecord.getAppState();
        String pkg = appRecord.getPackageName();
        int userId = appRecord.getUserId();

        if (appState != null && appState.isWaitingNotification()) {
            return FreezeExemption.WAITING_PUSH_RESPONSE;
        }

        if (appState != null && appState.isVisible()) {
            return FreezeExemption.VISIBLE;
        }

        if (AccessibilityServiceData.isEnabledAccessibilityApp(pkg)) {
            return FreezeExemption.ACCESSIBILITY;
        }

        if (AppConfigs.isWhiteApp(pkg, userId)) {
            return FreezeExemption.WHITELIST;
        }

        if (InputMethodData.isCurrentInputMethod(appRecord)) {
            return FreezeExemption.INPUT;
        }

        if (AutofillData.hasActiveSession(appRecord)) {
            return FreezeExemption.AUTOFILL;
        }

        if (CredentialData.hasActiveSession(appRecord)) {
            return FreezeExemption.CREDENTIAL;
        }

        boolean systemApp = PKGUtils.isSystemApp(appRecord.getApplicationInfo());
        boolean blacklistedSystemApp = systemApp && AppConfigs.isBlackApp(pkg, userId);

        if (systemApp && !blacklistedSystemApp) {
            return FreezeExemption.SYSTEM;
        }

        // Xposed 模块自动豁免（与系统默认不冻结同级，用户应用模块也覆盖；
        // 黑名单只解除系统默认限制，不覆盖此豁免）
        if (XposedModuleDetector.isXposedModule(appRecord)) {
            return FreezeExemption.XPOSED;
        }


        if (NotificationExemptionHandler.isExempt(pkg, userId)) {
            return FreezeExemption.ONGOING_NOTIFICATION;
        }

        if (appState != null) {
            if (AppConfigs.isBackgroundPlayAllowed(pkg, userId)
                    && AudioPlaybackEvidence.isAudioExempt(appRecord)) {
                return FreezeExemption.AUDIO;
            }
            if (AppConfigs.isLocationUseAllowed(pkg, userId)
                    && io.github.adkimsm.cirno.services.LocationEvidence.isExempt(appRecord)) {
                return FreezeExemption.LOCATION;
            }
            if (AppConfigs.isBluetoothUseAllowed(pkg, userId)
                    && io.github.adkimsm.cirno.services.BluetoothEvidence.isExempt(appRecord)) {
                return FreezeExemption.BLUETOOTH;
            }
            if (io.github.adkimsm.cirno.services.CallEvidence.isExempt(appRecord)) {
                return FreezeExemption.CALL;
            }
            if (io.github.adkimsm.cirno.services.RecordingEvidence.isExempt(appRecord)) {
                return FreezeExemption.RECORDING;
            }
            if (appState.isCamera()) {
                return FreezeExemption.CAMERA;
            }
            if (appState.isOverlay()) {
                return FreezeExemption.OVERLAY;
            }
            if (appState.isVpn()) {
                return FreezeExemption.VPN;
            }
            if (AppConfigs.isNetworkSpeedAllowed(pkg, userId) && appState.isNetworkActive()) {
                return FreezeExemption.NETWORK_SPEED;
            }
        }

        return null;
    }
}
