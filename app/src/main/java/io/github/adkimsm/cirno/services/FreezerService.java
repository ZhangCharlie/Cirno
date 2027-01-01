package io.github.adkimsm.cirno.services;

import android.system.Os;
import android.system.OsConstants;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.FreezeExemption;
import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.hooks.android.xiaomi.XiaomiHooks;
import io.github.adkimsm.cirno.hooks.android.vivo.VivoHooks;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.threads.Handlers;
import io.github.adkimsm.cirno.utils.ForceAppStandbyListener;
import io.github.adkimsm.cirno.utils.FreezeExemptionChecker;
import io.github.adkimsm.cirno.utils.FrozenRW;
import io.github.adkimsm.cirno.utils.PKGUtils;
import io.github.adkimsm.cirno.virtuals.ProcessRecord;

public class FreezerService {
    public static final String REASON_MESSAGE_PUSH = "推送唤醒";
    private static final String DEFAULT_FREEZE_REASON = "后台冻结";
    private static final String DEFAULT_THAW_REASON = "常规解冻";
    // 瞬态豁免（网速活跃）没有可靠的事件源保证之后重新触发冻结，定期重试兜底
    private static final long TRANSIENT_EXEMPTION_RECHECK_MS = 10_000L;
    private static final Set<Integer> VENDOR_MONITORED_NET_UIDS = ConcurrentHashMap.newKeySet();

    public static boolean shouldLogApp(AppRecord appRecord) {
        if (appRecord == null)
            return false;
        return shouldLogApp(
                appRecord.isSystemApp(),
                AppConfigs.isBlackApp(appRecord.getPackageName(), appRecord.getUserId()));
    }

    static boolean shouldLogApp(boolean systemApp, boolean blacklisted) {
        return !systemApp || blacklisted;
    }

    /**
     * 冻结与解冻改为按 AppRecord 加锁：
     * 不同应用之间的冻结/解冻不再互相串行（旧实现的全局 static synchronized
     * 会让前台切换应用的 thaw 等待其它应用完整的 freezer 流程，造成可感知卡顿）。
     */
    public static void freezer(AppRecord appRecord) {
        freezer(appRecord, DEFAULT_FREEZE_REASON);
    }

    public static void freezer(AppRecord appRecord, String reason) {
        if (appRecord != null) freezer(appRecord, appRecord.getAppState(), reason);
    }

    public static void freezer(AppRecord appRecord, AppState expectedState) {
        freezer(appRecord, expectedState, DEFAULT_FREEZE_REASON);
    }

    private record FreezePassResult(boolean aborted, boolean hasFrozenProcess,
                                    int newlyFrozenCount, int killedCount) {
        private static final FreezePassResult ABORTED = new FreezePassResult(true, false, 0, 0);
    }

    public static void freezer(AppRecord appRecord, AppState expectedState, String reason) {
        if (appRecord == null || appRecord.getAppState() != expectedState)
            return;

        ServiceExecutionEvidence.preflightFreeze(appRecord);
        String freezeReason = normalizeReason(reason, DEFAULT_FREEZE_REASON);

        synchronized (appRecord) {
            // A dequeued retry can outlive the last process while waiting for this lock.
            if (appRecord.getAppState() != expectedState) return;
            long epoch = BackgroundStartRuntime.currentEpoch();
            if (shouldDeferOrSkipFreezeLocked(appRecord, expectedState, epoch))
                return;

            FreezePassResult pass = freezeProcessesLocked(appRecord, expectedState, epoch);
            if (pass.aborted())
                return;

            if (!pass.hasFrozenProcess()) {
                appRecord.setFrozen(false);
                if (pass.killedCount() > 0 && shouldLogApp(appRecord)) {
                    Log.d("杀死进程 " + appRecord.getPackageNameWithUser()
                            + " (" + freezeReason + ", " + pass.killedCount() + "个进程)");
                }
                return;
            }

            completeFreezeLocked(appRecord, freezeReason, pass.newlyFrozenCount(), pass.killedCount());
        }
    }

    private static boolean shouldDeferOrSkipFreezeLocked(AppRecord appRecord, AppState expectedState, long epoch) {
        long remainingProtectionMs = BackgroundStartProtection.remainingMs(appRecord.getPackageName(),
                appRecord.getUserId(), appRecord, appRecord.getAppState(), epoch);
        if (remainingProtectionMs > 0) {
            logFreezeSkip(appRecord,
                    "延后冻结 " + appRecord.getPackageNameWithUser()
                            + " (后台启动保护, 剩余" + remainingProtectionMs + "ms)");
            FreezerHandler.sendTemporaryFreezeMessage(appRecord, remainingProtectionMs, "后台启动保护到期");
            return true;
        }

        long serviceRemaining = ServiceExecutionEvidence.remaining(appRecord);
        // 忽略 AMS Binder 时服务执行不延后冻结，直接走正常豁免复检
        if (serviceRemaining > 0 && !AppConfigs.isAmsBinderIgnored(
                appRecord.getPackageName(), appRecord.getUserId())) {
            appRecord.setServiceFreezeDeferred(true);
            logFreezeSkip(appRecord,
                    "延后冻结 " + appRecord.getPackageNameWithUser()
                            + " (服务执行保护, 剩余" + serviceRemaining + "ms)");
            FreezerHandler.sendTemporaryFreezeMessage(appRecord, serviceRemaining, "服务执行保护到期");
            return true;
        }
        appRecord.setServiceFreezeDeferred(false);

        FreezeExemption exemption = FreezeExemptionChecker.check(appRecord);
        if (exemption != null) {
            handleFreezeExemptionLocked(appRecord, exemption);
            return true;
        }

        // A confirmed stop keeps its original absolute deadline even if an old retry or
        // ordinary freeze message was dequeued before the stop successor was installed.
        boolean audioStillAllowed = AppConfigs.isBackgroundPlayAllowed(
                appRecord.getPackageName(), appRecord.getUserId());
        if (appRecord.getAppState() == expectedState && appRecord.getAppState().hasAudioStop()) {
            if (!audioStillAllowed) {
                appRecord.getAppState().setAudioStopPending(false);
            } else {
                long audioDeadline = appRecord.getAppState().getAudioStopDeadline();
                if (audioDeadline > 0) {
                    long nowUptime = android.os.SystemClock.uptimeMillis();
                    if (AudioPlaybackEvidencePolicy.stopDeadlineReached(audioDeadline, nowUptime)) {
                        appRecord.getAppState().setAudioStopPending(false);
                    } else {
                        long remaining = Math.max(0L, audioDeadline - nowUptime);
                        logFreezeSkip(appRecord,
                                "延后冻结 " + appRecord.getPackageNameWithUser()
                                        + " (音频停播宽限, 剩余" + remaining + "ms)");
                        FreezerHandler.ensureAudioStopSuccessor(appRecord,
                                appRecord.getAppState(), audioDeadline, "音频停播");
                        return true;
                    }
                }
            }
        }

        if (AudioPlaybackEvidence.requestFreezeDefer(appRecord, expectedState)) {
            logFreezeSkip(appRecord,
                    "延后冻结 " + appRecord.getPackageNameWithUser() + " (音频状态复核中)");
            return true;
        }
        return false;
    }

    private static void handleFreezeExemptionLocked(AppRecord appRecord, FreezeExemption exemption) {
        if (exemption == FreezeExemption.NETWORK_SPEED) {
            logFreezeSkip(appRecord,
                    "延后冻结 " + appRecord.getPackageNameWithUser()
                            + " (网速传输中, " + TRANSIENT_EXEMPTION_RECHECK_MS + "ms后复检)");
            FreezerHandler.sendTemporaryFreezeMessage(appRecord, TRANSIENT_EXEMPTION_RECHECK_MS, "网速复检");
        } else if (exemption == FreezeExemption.AUDIO) {
            logFreezeSkip(appRecord,
                    "跳过冻结 " + appRecord.getPackageNameWithUser() + " (播放音频中)");
            // Trusted playback is refreshed by player/session events and on-demand
            // P1.4 deferral; candidate/UNKNOWN states retain their bounded recheck chain.
        } else if (exemption == FreezeExemption.BLUETOOTH) {
            long remaining = BluetoothEvidence.remainingMs(appRecord);
            logFreezeSkip(appRecord,
                    "延后冻结 " + appRecord.getPackageNameWithUser()
                            + " (使用蓝牙中, " + remaining + "ms后复检)");
            FreezerHandler.sendTemporaryFreezeMessage(appRecord, remaining, "蓝牙复检");
        } else if (exemption == FreezeExemption.CALL) {
            // 通话中跳过冻结，通话结束事件排复检，不在此排期
            logFreezeSkip(appRecord,
                    "跳过冻结 " + appRecord.getPackageNameWithUser() + " (通话中)");
        } else if (exemption == FreezeExemption.RECORDING) {
            long remaining = RecordingEvidence.remainingMs(appRecord);
            logFreezeSkip(appRecord,
                    "延后冻结 " + appRecord.getPackageNameWithUser()
                            + " (录音中, " + remaining + "ms后复检)");
            FreezerHandler.sendTemporaryFreezeMessage(appRecord, remaining, "录音复检");
        } else if (exemption == FreezeExemption.LOCATION) {
            if (appRecord.getLocationEvidenceSnapshot().expiresAt() != Long.MAX_VALUE) {
                long remaining = LocationEvidence.remainingMs(appRecord);
                logFreezeSkip(appRecord,
                        "延后冻结 " + appRecord.getPackageNameWithUser()
                                + " (定位中, " + remaining + "ms后复检)");
                FreezerHandler.sendLocationFreezeMessage(appRecord, remaining, "定位复检");
            } else {
                logFreezeSkip(appRecord,
                        "跳过冻结 " + appRecord.getPackageNameWithUser() + " (定位中)");
            }
        } else {
            logFreezeSkip(appRecord,
                    "跳过冻结 " + appRecord.getPackageNameWithUser()
                            + " (" + exemptionLabel(exemption) + ")");
        }
    }

    private static FreezePassResult freezeProcessesLocked(AppRecord appRecord, AppState expectedState, long epoch) {
        boolean hasFrozenProcess = false;
        int newlyFrozenCount = 0;
        int killedCount = 0;
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (appRecord.getAppState() != expectedState)
                return FreezePassResult.ABORTED;
            if (processRecord.isDeathProcess())
                continue;

            // Media controls can publish protection without waiting for this AppRecord lock.
            // Recheck before the next process write. Publication after this check cannot
            // retract that write; recovery follows on the same freezer worker.
            long protectionRemaining = BackgroundStartProtection.remainingMs(
                    appRecord.getPackageName(), appRecord.getUserId(), appRecord,
                    appRecord.getAppState(), epoch);
            if (protectionRemaining > 0) {
                appRecord.setFrozen(hasFrozenProcess(appRecord));
                logFreezeSkip(appRecord,
                        "延后冻结 " + appRecord.getPackageNameWithUser()
                                + " (后台启动保护, 剩余" + protectionRemaining + "ms)");
                FreezerHandler.sendTemporaryFreezeMessage(appRecord, protectionRemaining, "后台启动保护到期");
                return FreezePassResult.ABORTED;
            }

            long serviceRemaining = ServiceExecutionEvidence.remaining(appRecord);
            if (serviceRemaining > 0) {
                appRecord.setFrozen(hasFrozenProcess(appRecord));
                appRecord.setServiceFreezeDeferred(true);
                logFreezeSkip(appRecord,
                        "延后冻结 " + appRecord.getPackageNameWithUser()
                                + " (服务执行保护, 剩余" + serviceRemaining + "ms)");
                FreezerHandler.sendTemporaryFreezeMessage(appRecord, serviceRemaining, "服务执行保护到期");
                return FreezePassResult.ABORTED;
            }

            int behavior = AppConfigs.getProcessBehavior(appRecord.getPackageName(), appRecord.getUserId(), processRecord.getProcessName());
            if (behavior == AppConfigs.PROCESS_BEHAVIOR_KILL) {
                int pid = processRecord.getPid();
                try {
                    Os.kill(pid, OsConstants.SIGKILL);
                    killedCount++;
                } catch (Throwable e) {
                    Log.w("杀死进程失败 " + appRecord.getPackageNameWithUser() + " pid=" + pid, e);
                } finally {
                    ProcessService.removeProcessRecordWithoutThawIfCurrent(processRecord, "Cirno process kill");
                }
                continue;
            }

            if (behavior == AppConfigs.PROCESS_BEHAVIOR_NONE) {
                if (processRecord.isFrozen()) {
                    if (!thawProcess(processRecord)) {
                        hasFrozenProcess = true;
                    }
                }
                continue;
            }

            if (processRecord.isFrozen()) {
                hasFrozenProcess = true;
                continue;
            }

            long startTime = processRecord.ensureStartTime();
            FrozenRW.FreezeResult freezeResult = FrozenRW.frozenWithResult(
                    processRecord.getRunningUid(), processRecord.getPid(), startTime);
            if (freezeResult.succeeded()) {
                processRecord.markFrozen(freezeResult.mode(), freezeResult.path());
                hasFrozenProcess = true;
                newlyFrozenCount++;
            }
        }
        return new FreezePassResult(false, hasFrozenProcess, newlyFrozenCount, killedCount);
    }

    private static void completeFreezeLocked(AppRecord appRecord, String freezeReason,
                                             int newlyFrozenCount, int killedCount) {
        boolean networkMessageAllowed = AppConfigs.isNetworkMessageAllowed(appRecord.getPackageName(), appRecord.getUserId());

        if (!networkMessageAllowed) {
            Handlers.alarms.post(() -> {
                try {
                    ForceAppStandbyListener.removeAlarmsForUid(appRecord);
                } catch (Exception e) {
                    Log.e("移除警报失败", e);
                }
            });
        }

        appRecord.setFrozen(true);
        if (newlyFrozenCount > 0) {
            ScheduledThawService.onFrozen(appRecord);
        }
        if ((newlyFrozenCount > 0 || killedCount > 0) && shouldLogApp(appRecord)) {
            if (newlyFrozenCount > 0 && killedCount > 0) {
                Log.d("冻结 " + appRecord.getPackageNameWithUser()
                        + " (" + freezeReason + ", 冻结" + newlyFrozenCount
                        + "个进程, 杀死" + killedCount + "个进程)");
            } else if (newlyFrozenCount > 0) {
                Log.d("冻结 " + appRecord.getPackageNameWithUser()
                        + " (" + freezeReason + ", " + newlyFrozenCount + "个进程)");
            } else {
                Log.d("杀死进程 " + appRecord.getPackageNameWithUser()
                        + " (" + freezeReason + ", " + killedCount + "个进程)");
            }
        }
        AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.ACTUAL_FREEZE);
        NetworkSpeedMonitor.onProcessesChanged(appRecord);

        // 冻结断网：进程已停住，同步销毁全部 socket（TCP 发 RST），
        // 服务器立即感知断开转走 FCM。同步执行不排队，避免解冻抢先
        // 后误杀已恢复应用的连接；解冻路径在进程解冻前同步恢复状态。
        NetworkManagementService.cutNetwork(appRecord);

        if (networkMessageAllowed) {
            startVendorNetworkMonitor(appRecord);
        }
    }

    private static boolean hasVendorNetworkMonitor() {
        return XiaomiHooks.isAvailable() || VivoHooks.isAvailable();
    }

    private static void addVendorNetworkMonitorUid(int uid) {
        if (XiaomiHooks.isAvailable()) {
            GreezeManagerServiceWrapper.monitorNet(uid);
        } else if (VivoHooks.isAvailable()) {
            VivoFreezeNetCtrlWrapper.startTrackerUid(uid);
        }
        VENDOR_MONITORED_NET_UIDS.add(uid);
    }

    private static void removeVendorNetworkMonitorUid(int uid) {
        if (XiaomiHooks.isAvailable()) {
            GreezeManagerServiceWrapper.clearMonitorNet(uid);
        } else if (VivoHooks.isAvailable()) {
            VivoFreezeNetCtrlWrapper.stopTrackerUid(uid);
        }
        VENDOR_MONITORED_NET_UIDS.remove(uid);
    }

    private static void startVendorNetworkMonitor(AppRecord appRecord) {
        if (!hasVendorNetworkMonitor() || appRecord == null)
            return;
        int uid = appRecord.getUid();
        if (!VENDOR_MONITORED_NET_UIDS.contains(uid)) {
            addVendorNetworkMonitorUid(uid);
        }
    }

    private static void stopVendorNetworkMonitor(AppRecord appRecord) {
        if (!hasVendorNetworkMonitor() || appRecord == null)
            return;
        int uid = appRecord.getUid();
        if (!VENDOR_MONITORED_NET_UIDS.contains(uid))
            return;
        for (AppRecord sibling : AppService.peekByUid(uid)) {
            if (sibling == null || sibling == appRecord)
                continue;
            if ((sibling.isFrozen() || hasFrozenProcess(sibling))
                    && AppConfigs.isNetworkMessageAllowed(sibling.getPackageName(), sibling.getUserId())) {
                return;
            }
        }
        removeVendorNetworkMonitorUid(uid);
    }

    public static void syncVendorNetworkMonitor() {
        if (!hasVendorNetworkMonitor())
            return;
        Set<Integer> desiredUids = new HashSet<>();
        for (AppRecord appRecord : AppService.getAllRecordsSnapshot()) {
            if (appRecord == null)
                continue;
            if ((appRecord.isFrozen() || hasFrozenProcess(appRecord))
                    && AppConfigs.isNetworkMessageAllowed(appRecord.getPackageName(), appRecord.getUserId())) {
                desiredUids.add(appRecord.getUid());
            }
        }
        reconcileVendorMonitoredUids(
                VENDOR_MONITORED_NET_UIDS,
                desiredUids,
                FreezerService::addVendorNetworkMonitorUid,
                FreezerService::removeVendorNetworkMonitorUid);
    }

    public static void resetVendorNetworkMonitorState() {
        VENDOR_MONITORED_NET_UIDS.clear();
    }

    public static void reconcileVendorMonitoredUids(
            Set<Integer> monitored,
            Set<Integer> desired,
            IntConsumer addMonitor,
            IntConsumer removeMonitor) {
        for (int uid : desired) {
            if (!monitored.contains(uid)) {
                addMonitor.accept(uid);
            }
        }
        for (int uid : new ArrayList<>(monitored)) {
            if (!desired.contains(uid)) {
                removeMonitor.accept(uid);
            }
        }
    }

    public static void thaw(AppRecord appRecord) {
        thaw(appRecord, DEFAULT_THAW_REASON);
    }

    public static void thaw(AppRecord appRecord, String reason) {
        if (appRecord == null)
            return;

        FreezerHandler.removeAppMessage(appRecord);
        thawProcesses(appRecord, reason);
    }

    static void thawProcesses(AppRecord appRecord) {
        thawProcesses(appRecord, DEFAULT_THAW_REASON);
    }

    static void thawProcesses(AppRecord appRecord, String reason) {
        int thawedCount = thawProcessesInternal(appRecord);
        if (thawedCount > 0 && shouldLogApp(appRecord)) {
            Log.i("解冻 " + appRecord.getPackageNameWithUser()
                    + " (" + normalizeReason(reason, DEFAULT_THAW_REASON)
                    + ", " + thawedCount + "个进程)");
        }
    }

    private static int thawProcessesInternal(AppRecord appRecord) {
        synchronized (appRecord) {
            appRecord.setServiceFreezeDeferred(false);
            boolean hadFrozenProcess = hasFrozenProcess(appRecord);
            // 解冻前同步恢复网络状态（无持久规则，零等待），
            // 保证进程醒来第一时间能联网拉消息；未冻残留状态一并清掉。
            NetworkManagementService.restoreNetwork(appRecord);
            if (!appRecord.isFrozen() && !hadFrozenProcess)
                return 0;

            stopVendorNetworkMonitor(appRecord);

            int thawedCount = 0;
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (!processRecord.isFrozen())
                    continue;
                if (processRecord.isDeathProcess()) {
                    FrozenRW.forgetFrozenMove(processRecord.getLastKnownPid(), processRecord.getStartTime());
                    processRecord.clearFrozen();
                    continue;
                }

                if (thawProcess(processRecord)) {
                    thawedCount++;
                }
            }

            appRecord.setFrozen(hasFrozenProcess(appRecord));
            if (hadFrozenProcess && !appRecord.isFrozen()) {
                ScheduledThawService.onThawed(appRecord);
                AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.THAW_ACTUAL);
            }
            NetworkSpeedMonitor.onProcessesChanged(appRecord);
            return thawedCount;
        }
    }

    public static List<AppRecord> getFrozenRecordsSnapshot() {
        List<AppRecord> records = new ArrayList<>();
        for (AppRecord appRecord : AppService.getAllRecordsSnapshot()) {
            if (appRecord != null && (appRecord.isFrozen() || hasFrozenProcess(appRecord)))
                records.add(appRecord);
        }
        return records;
    }

    public static void thawRecords(List<AppRecord> appRecords) {
        thawRecords(appRecords, DEFAULT_THAW_REASON);
    }

    public static void thawRecords(List<AppRecord> appRecords, String reason) {
        for (AppRecord appRecord : appRecords) {
            if (appRecord != null && (appRecord.isFrozen() || hasFrozenProcess(appRecord)))
                thaw(appRecord, reason);
        }
    }

    /**
     * 配置变更复检：取消豁免（如关蓝牙开关）后，未冻应用若已无豁免，
     * 排 freezeDelay 后冻结复检，并清掉临时解冻倒计时——否则蓝牙 5 分钟
     * 临时复冻窗会让状态一直卡「临时解冻中」。推送等待窗由 checker 豁免保护，
     * 不受影响；剩余临时窗不超过 freezeDelay 的不打扰。
     */
    public static void recheckUnfrozenAfterConfigChange(String reason) {
        long now = android.os.SystemClock.uptimeMillis();
        long delay = io.github.adkimsm.cirno.threads.FreezerHandler.getFreezeDelayMs();
        for (AppRecord appRecord : AppService.getAllRecordsSnapshot()) {
            if (appRecord == null || appRecord.isFrozen()) continue;
            if (FreezeExemptionChecker.check(appRecord) != null) continue;
            long until = appRecord.getAppState().getTemporaryFreezeUntil();
            if (until > now && until - now <= delay) continue;
            io.github.adkimsm.cirno.threads.FreezerHandler
                    .sendFreezeMessageIgnoreMessages(appRecord, reason);
        }
    }

    public static void thawExemptFrozenRecords(String reason) {
        String displayReason = normalizeReason(reason, DEFAULT_THAW_REASON);
        for (AppRecord appRecord : getFrozenRecordsSnapshot()) {
            if (appRecord == null)
                continue;
            if (FreezeExemptionChecker.checkIgnoringFrozen(appRecord) != null) {
                thaw(appRecord, displayReason);
                continue;
            }
            thawExcludedProcesses(appRecord, displayReason);
        }
    }

    public static void reconcileAfterConfigChange(ApplicationSettings oldApps, ApplicationSettings newApps) {
        for (AppRecord appRecord : AppService.getAllRecordsSnapshot()) {
            if (appRecord == null)
                continue;
            boolean hasFrozen = appRecord.isFrozen() || hasFrozenProcess(appRecord);
            FreezeExemption exemption = FreezeExemptionChecker.checkIgnoringFrozen(appRecord);
            if (exemption != null) {
                if (hasFrozen) {
                    thaw(appRecord, "配置变更豁免解冻");
                } else if (shouldCancelPendingFreeze(exemption)) {
                    FreezerHandler.removeAppMessage(appRecord);
                }
                continue;
            }

            if (hasFrozen) {
                thawExcludedProcesses(appRecord, "配置变更豁免进程解冻");
            }

            List<String> aliveProcesses = new ArrayList<>();
            boolean hasActionableProcess = false;
            String pkg = appRecord.getPackageName();
            int userId = appRecord.getUserId();
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (processRecord == null || processRecord.isDeathProcess())
                    continue;
                String processName = processRecord.getProcessName();
                if (processName != null) {
                    aliveProcesses.add(processName);
                }
                int behavior = AppConfigs.getProcessBehavior(pkg, userId, processName);
                if (behavior == AppConfigs.PROCESS_BEHAVIOR_KILL
                        || (behavior == AppConfigs.PROCESS_BEHAVIOR_FREEZE && !processRecord.isFrozen())) {
                    hasActionableProcess = true;
                }
            }

            if (hasActionableProcess
                    && shouldTriggerFreezeOnConfigChange(pkg, userId, aliveProcesses, oldApps, newApps)) {
                FreezerHandler.sendFreezeMessage(appRecord, "配置变更触发冻结");
            }
        }
    }

    public static boolean shouldCancelPendingFreeze(FreezeExemption exemption) {
        if (exemption == null) {
            return false;
        }
        return switch (exemption) {
            case VISIBLE, WHITELIST, INPUT, AUTOFILL, CREDENTIAL, ACCESSIBILITY,
                    SYSTEM, CAMERA, OVERLAY, VPN, ONGOING_NOTIFICATION -> true;
            default -> false;
        };
    }

    public static boolean shouldTriggerFreezeOnConfigChange(
            String pkg,
            int userId,
            Collection<String> aliveProcessNames,
            ApplicationSettings oldApps,
            ApplicationSettings newApps) {
        if (pkg == null || pkg.isEmpty() || oldApps == null || newApps == null) {
            return false;
        }
        String appKey = PolicyKey.of(pkg, userId);
        if (containsKey(oldApps.whiteApps, appKey) && !containsKey(newApps.whiteApps, appKey)) {
            return true;
        }
        if (!containsKey(oldApps.blackApps, appKey) && containsKey(newApps.blackApps, appKey)) {
            return true;
        }
        if ((containsKey(oldApps.backgroundPlayApps, appKey) && !containsKey(newApps.backgroundPlayApps, appKey))
                || (containsKey(oldApps.locationUseApps, appKey) && !containsKey(newApps.locationUseApps, appKey))
                || (containsKey(oldApps.networkSpeedApps, appKey) && !containsKey(newApps.networkSpeedApps, appKey))
                || (containsKey(oldApps.ongoingNotificationApps, appKey) && !containsKey(newApps.ongoingNotificationApps, appKey))) {
            return true;
        }
        if (aliveProcessNames != null) {
            for (String processName : aliveProcessNames) {
                if (processName == null)
                    continue;
                String procKey = appKey + "#" + processName;
                if (containsKey(oldApps.frozenProcessExclusions, procKey)
                        && !containsKey(newApps.frozenProcessExclusions, procKey)) {
                    return true;
                }
                if (!containsKey(oldApps.killedProcesses, procKey)
                        && containsKey(newApps.killedProcesses, procKey)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean containsKey(Set<String> set, String key) {
        return set != null && set.contains(key);
    }

    private static void thawExcludedProcesses(AppRecord appRecord, String reason) {
        int thawedCount = 0;
        synchronized (appRecord) {
            boolean hadFrozenProcess = hasFrozenProcess(appRecord);
            for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
                if (processRecord == null || !processRecord.isFrozen())
                    continue;
                if (processRecord.isDeathProcess()) {
                    FrozenRW.forgetFrozenMove(processRecord.getLastKnownPid(), processRecord.getStartTime());
                    processRecord.clearFrozen();
                    continue;
                }
                int behavior = AppConfigs.getProcessBehavior(
                        appRecord.getPackageName(), appRecord.getUserId(), processRecord.getProcessName());
                if (behavior != AppConfigs.PROCESS_BEHAVIOR_NONE)
                    continue;
                if (thawProcess(processRecord)) {
                    thawedCount++;
                }
            }
            if (thawedCount > 0) {
                appRecord.setFrozen(hasFrozenProcess(appRecord));
                if (hadFrozenProcess && !appRecord.isFrozen()) {
                    NetworkManagementService.restoreNetwork(appRecord);
                    stopVendorNetworkMonitor(appRecord);
                    AudioPlaybackDiagnostics.count(AudioPlaybackDiagnostics.Counter.THAW_ACTUAL);
                }
                NetworkSpeedMonitor.onProcessesChanged(appRecord);
            }
        }
        if (thawedCount > 0 && shouldLogApp(appRecord)) {
            Log.i("解冻 " + appRecord.getPackageNameWithUser()
                    + " (" + reason + ", 豁免进程" + thawedCount + "个)");
        }
    }

    public static void freezeRecords(List<AppRecord> appRecords) {
        freezeRecords(appRecords, DEFAULT_FREEZE_REASON);
    }

    public static void freezeRecords(List<AppRecord> appRecords, String reason) {
        for (AppRecord appRecord : appRecords) {
            if (appRecord != null && !appRecord.isFrozen())
                freezer(appRecord, reason);
        }
    }

    public static void temporaryUnfreezeIfNeed(int uid, String reason, long interval) {
        temporaryUnfreezeIfNeed(uid, reason, interval, false);
    }

    /** binder 来源的临时解冻：开启「无视 Binder」的应用不解冻。 */
    public static void temporaryUnfreezeForBinder(int uid, String reason, long interval) {
        temporaryUnfreezeIfNeed(uid, reason, interval, true);
    }

    private static void temporaryUnfreezeIfNeed(int uid, String reason, long interval,
            boolean binder) {
        List<AppRecord> appRecords = AppService.getByUid(uid);
        if (appRecords.isEmpty())
            return;

        for (AppRecord appRecord : appRecords) {
            if (appRecord == null)
                continue;

            temporaryUnfreezeIfNeed(appRecord, reason, interval, binder);
        }
    }

    public static void temporaryUnfreezeIfNeed(String packageName, int userId, String reason, long interval) {
        temporaryUnfreezeIfNeed(AppService.get(packageName, userId), reason, interval);
    }

    public static void temporaryUnfreezeIfNeed(AppRecord appRecord, String reason, long interval) {
        temporaryUnfreezeIfNeed(appRecord, reason, interval, false);
    }

    /** binder 来源的临时解冻：开启「无视 Binder」的应用不解冻。 */
    public static void temporaryUnfreezeForBinder(AppRecord appRecord, String reason,
            long interval) {
        temporaryUnfreezeIfNeed(appRecord, reason, interval, true);
    }

    private static void temporaryUnfreezeIfNeed(AppRecord appRecord, String reason,
            long interval, boolean binder) {
        if (appRecord == null)
            return;

        if (binder && AppConfigs.isIgnoreBinder(appRecord.getPackageName(),
                appRecord.getUserId())) {
            if (shouldLogApp(appRecord)) {
                Log.d("无视 Binder 解冻 " + appRecord.getPackageNameWithUser()
                        + " (" + normalizeReason(reason, DEFAULT_THAW_REASON) + ")");
            }
            return;
        }

        boolean blacklisted = AppConfigs.isBlackApp(appRecord.getPackageName(), appRecord.getUserId());
        if (!blacklisted && appRecord.isSystem()) {
            if (appRecord.isFrozen() || hasFrozenProcess(appRecord)) {
                thaw(appRecord, normalizeReason(reason, DEFAULT_THAW_REASON));
            }
            return;
        }

        AppState state = appRecord.getAppState();
        boolean push = Objects.equals(reason, REASON_MESSAGE_PUSH) || Objects.equals(reason, "MESSAGE PUSH");
        if (push && state.isVisible()) return;
        String displayReason = push ? REASON_MESSAGE_PUSH : normalizeReason(reason, DEFAULT_THAW_REASON);

        if (push) {
            synchronized (state) {
                if (appRecord.getAppState() != state || state.isVisible()) return;
                FreezerHandler.removeAppMessage(appRecord);
                FreezerHandler.waitForNotification(appRecord, state, interval);
            }
            int thawedCount = thawProcessesInternal(appRecord);
            if (thawedCount > 0 && shouldLogApp(appRecord)) {
                Log.i("临时解冻 " + appRecord.getPackageNameWithUser()
                        + " (" + displayReason + ", 等待通知最长" + interval + "ms, " + thawedCount
                        + "个进程) ts=" + System.currentTimeMillis());
            }
        } else {
            FreezerHandler.removeAppMessage(appRecord);
            int thawedCount = thawProcessesInternal(appRecord);
            if (thawedCount > 0 && shouldLogApp(appRecord)) {
                Log.i("临时解冻 " + appRecord.getPackageNameWithUser()
                        + " (" + displayReason + ", " + interval + "ms, " + thawedCount + "个进程)");
            }
            FreezerHandler.sendTemporaryFreezeMessage(appRecord, interval, "临时解冻到期: " + displayReason);
        }
    }

    private static void logFreezeSkip(AppRecord appRecord, String message) {
        if (shouldLogApp(appRecord)) {
            Log.d(message);
        }
    }

    static String exemptionLabel(FreezeExemption exemption) {
        if (exemption == null)
            return "未知";
        return switch (exemption) {
            case VISIBLE -> "应用前台";
            case WHITELIST -> "白名单";
            case INPUT -> "当前输入法";
            case AUTOFILL -> "自动填充服务";
            case CREDENTIAL -> "通行密钥服务";
            case ACCESSIBILITY -> "无障碍服务";
            case SYSTEM -> "系统应用";
            case XPOSED -> "Xposed 模块";
            case WAITING_PUSH_RESPONSE -> "等待推送响应";
            case AUDIO -> "播放音频中";
            case LOCATION -> "定位中";
            case BLUETOOTH -> "使用蓝牙中";
            case RECORDING -> "录音中";
            case CALL -> "通话中";
            case CAMERA -> "使用摄像头中";
            case OVERLAY -> "显示悬浮窗中";
            case VPN -> "使用VPN服务中";
            case NETWORK_SPEED -> "网速传输中";
            case ONGOING_NOTIFICATION -> "常驻通知";
            case TEMPORARY_THAW -> "临时解冻中";
            case SERVICE_EXECUTION -> "服务执行保护";
            case BACKGROUND_START -> "后台启动保护";
            case WAITING_FROZEN -> "等待冻结";
            case UNKNOWN -> "未知";
        };
    }

    private static String normalizeReason(String reason, String fallback) {
        return (reason == null || reason.isEmpty()) ? fallback : reason;
    }

    private static boolean thawProcess(ProcessRecord processRecord) {
        int pid = processRecord.getLastKnownPid();
        if (pid <= 0) {
            processRecord.clearFrozen();
            return true;
        }
        if (FrozenRW.thaw(
                processRecord.getRunningUid(),
                pid,
                processRecord.getStartTime(),
                processRecord.getFrozenMode(),
                processRecord.getFrozenPath())) {
            processRecord.clearFrozen();
            return true;
        }
        return false;
    }

    static boolean hasFrozenProcess(AppRecord appRecord) {
        for (ProcessRecord processRecord : appRecord.getProcessRecords()) {
            if (processRecord != null && !processRecord.isDeathProcess() && processRecord.isFrozen()) {
                return true;
            }
        }
        return false;
    }
}
