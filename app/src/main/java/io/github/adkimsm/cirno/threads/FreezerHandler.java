package io.github.adkimsm.cirno.threads;

import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.entity.AppState;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.FreezerService;

public class FreezerHandler {
    private static final int FREEZE = 0; // Also matches audio stop callbacks with the app token.
    static final int LOCATION_FREEZE = 1;
    // 冻结队列：冻结/复检消息在此串行执行
    public static final Handler handler = new Handler(Handlers.makeLooper("Freezer"));
    // 解冻队列：与冻结独立、前台优先级。解冻/恢复任务不排在冻结任务后面，
    // 冻结执行慢（豁免复检、cgroup 写入）不堵解冻。同应用冻/解由
    // synchronized(appRecord) 互斥，旧冻结消息执行前会复检豁免（含等待推送响应），
    // 临时解冻会先 removeAppMessage 取消待冻结消息，不会误冻刚解冻的应用。
    public static final Handler thawHandler = new Handler(Handlers.makeLooperForeground("Thaw"));

    // 解冻任务去重：同应用同类待执行任务只保留一个（保留最早入队者，推送延迟最低；
    // 临时解冻时长在执行时按当前配置计算，不存在旧参数覆盖新参数问题）。
    // token 用注册表保证同一 key 是同一对象，hasCallbacks 才能命中。
    private static final int THAW_WHAT = 0x7A57;
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> THAW_TOKENS =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean postThawTask(String key, Runnable task, boolean front) {
        Object token = THAW_TOKENS.computeIfAbsent(key, k -> new Object());
        synchronized (token) {
            if (thawHandler.hasMessages(THAW_WHAT, token))
                return false;
            Message message = Message.obtain(thawHandler, task);
            message.what = THAW_WHAT;
            message.obj = token;
            return front ? thawHandler.sendMessageAtFrontOfQueue(message)
                    : thawHandler.sendMessage(message);
        }
    }

    public static String thawKey(String kind, AppRecord record) {
        return kind + ":" + record.getPackageName() + ":" + record.getUserId();
    }

    public static String thawKey(String kind, String packageName, int userId) {
        return kind + ":" + packageName + ":" + userId;
    }

    public static void removeAppMessage(AppRecord appRecord) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            if (appRecord.getAppState() != state) return;
            handler.removeCallbacksAndMessages(appRecord);
            state.setPendingFreeze(0, false);
            state.setTemporaryFreezeUntil(0);
            // Removing queued messages does not erase an outstanding audio-stop obligation;
            // only new trusted playback, instance reset or the reached deadline may do that.
        }
    }

    public static void sendFreezeMessage(AppRecord appRecord) {
        sendFreezeMessage(appRecord, null);
    }

    public static void sendFreezeMessage(AppRecord appRecord, String reason) {
        sendFreezeMessageIfAbsent(appRecord, getFreezeDelayMs(), false, reason);
    }

    public static void sendTemporaryFreezeMessageIfAbsent(AppRecord appRecord, long delayMs) {
        sendTemporaryFreezeMessageIfAbsent(appRecord, delayMs, null);
    }

    public static void sendTemporaryFreezeMessageIfAbsent(AppRecord appRecord, long delayMs, String reason) {
        sendFreezeMessageIfAbsent(appRecord, delayMs, true, reason);
    }

    /**
     * 冻结任务带到期时间（uptime）。同应用只保留一个待执行冻结，合并口径：
     * 任一为临时解冻复冻（保护窗）时取最晚到期，保护窗只续不缩；
     * 两者都是普通冻结时取最早到期，不重复排队也不无谓推迟。
     * 显式缩短路径（定位结束/服务结束/音频停播）走 sendFreezeMessageDelayed，
     * 最新意图直接替换，不参与合并。
     */
    private static void sendFreezeMessageIfAbsent(AppRecord appRecord, long delayMs, boolean temporary, String reason) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            long now = SystemClock.uptimeMillis();
            long when = now + Math.max(0L, delayMs);
            boolean hasPending = handler.hasMessages(FREEZE, appRecord)
                    || handler.hasMessages(LOCATION_FREEZE, appRecord);
            if (hasPending && state.getPendingFreezeWhen() > now) {
                long merged = (temporary || state.isPendingFreezeTemporary())
                        ? Math.max(when, state.getPendingFreezeWhen())
                        : Math.min(when, state.getPendingFreezeWhen());
                if (merged == state.getPendingFreezeWhen())
                    return;
                postFreezeLocked(appRecord, state, FREEZE, merged,
                        temporary || state.isPendingFreezeTemporary(), reason);
                return;
            }
            if (hasPending)
                return;
            postFreezeLocked(appRecord, state, FREEZE, when, temporary, reason);
        }
    }

    public static void sendFreezeMessageIgnoreMessages(AppRecord appRecord) {
        sendFreezeMessageIgnoreMessages(appRecord, null);
    }

    public static void sendFreezeMessageIgnoreMessages(AppRecord appRecord, String reason) {
        sendFreezeMessageDelayed(appRecord, getFreezeDelayMs(), false, FREEZE, reason);
    }

    public static void sendTemporaryFreezeMessage(AppRecord appRecord, long delayMs) {
        sendTemporaryFreezeMessage(appRecord, delayMs, null);
    }

    public static void sendTemporaryFreezeMessage(AppRecord appRecord, long delayMs, String reason) {
        sendFreezeMessageDelayed(appRecord, delayMs, true, FREEZE, reason);
    }

    public static void sendLocationFreezeMessage(AppRecord appRecord, long delayMs) {
        sendLocationFreezeMessage(appRecord, delayMs, "定位复检");
    }

    public static void sendLocationFreezeMessage(AppRecord appRecord, long delayMs, String reason) {
        sendFreezeMessageDelayed(appRecord, delayMs, true, LOCATION_FREEZE, reason);
    }

    /** A removed registration or revoked exemption can shorten only its own pending retry. */
    public static void sendLocationEndedFreezeMessage(AppRecord appRecord) {
        sendLocationEndedFreezeMessage(appRecord, "定位结束");
    }

    public static void sendLocationEndedFreezeMessage(AppRecord appRecord, String reason) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            if (handler.hasMessages(FREEZE, appRecord)) return;
            long now = SystemClock.uptimeMillis();
            long delay = Math.max(0L, getFreezeDelayMs());
            if (handler.hasMessages(LOCATION_FREEZE, appRecord) && !state.hasLaterTemporaryFreeze(now, delay))
                return;
            postFreezeLocked(appRecord, state, FREEZE, now + delay, false, reason);
        }
    }

    /** Keep the original background delay unless a freeze attempt already waited for a service. */
    public static void sendServiceExecutionEndedFreezeMessage(AppRecord appRecord) {
        sendServiceExecutionEndedFreezeMessage(appRecord, "服务执行结束");
    }

    public static void sendServiceExecutionEndedFreezeMessage(AppRecord appRecord, String reason) {
        if (appRecord.isServiceFreezeDeferred()) {
            appRecord.setServiceFreezeDeferred(false);
            sendTemporaryFreezeMessage(appRecord, 0, reason);
        } else {
            sendFreezeMessage(appRecord, reason);
        }
    }

    public static void sendAudioThawTask(AppRecord appRecord, AppState expectedState,
            long evidenceRevision) {
        if (appRecord == null || expectedState == null)
            return;
        boolean posted = postThawTask(thawKey("audio", appRecord), () -> {
            if (appRecord.getAppState() == expectedState
                    && io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isCurrentActive(
                            appRecord, expectedState, evidenceRevision)) {
                long generation = io.github.adkimsm.cirno.services.AudioPlaybackEvidence
                        .currentPlaybackGeneration(appRecord, expectedState, evidenceRevision);
                if (generation < 0)
                    return;
                boolean pendingFreeze = handler.hasMessages(FREEZE, appRecord)
                        || handler.hasMessages(LOCATION_FREEZE, appRecord);
                boolean needsRestore = appRecord.isFrozen() || hasFrozenProcess(appRecord)
                        || pendingFreeze || expectedState.hasAudioStop();
                if (!needsRestore
                        && io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isThawCompleted(
                                appRecord, expectedState, evidenceRevision, generation))
                    return;
                io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                        io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.THAW_EXECUTED);
                try {
                    FreezerService.thaw(appRecord, "音频播放");
                    io.github.adkimsm.cirno.services.AudioPlaybackEvidence.markThawCompleted(
                            appRecord, expectedState, evidenceRevision, generation);
                } catch (Throwable error) {
                    Log.e("音频解冻", error);
                }
            }
        }, false);
        if (posted) {
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.THAW_POSTED);
        } else {
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            Log.w("音频解冻任务投递失败");
        }
    }

    private static boolean hasFrozenProcess(AppRecord appRecord) {
        for (io.github.adkimsm.cirno.virtuals.ProcessRecord processRecord
                : appRecord.getProcessRecords()) {
            if (processRecord != null && !processRecord.isDeathProcess()
                    && processRecord.isFrozen())
                return true;
        }
        return false;
    }

    /** Use the same token as background freezes so thaw and later protection can cancel this stop. */
    public static boolean postAudioStop(AppRecord appRecord, AppState state, Runnable task, long delayMs) {
        synchronized (state) {
            long now = SystemClock.uptimeMillis();
            long deadline = state.getAudioStopDeadline();
            long effectiveDelay = deadline > 0 ? Math.max(0L, deadline - now) : delayMs;
            if (deadline <= 0) {
                deadline = now + Math.max(0L, delayMs);
                state.setAudioStopDeadline(deadline);
            }
            if (appRecord.getAppState() != state
                    || state.hasLaterTemporaryFreeze(now, effectiveDelay))
                return false;
            handler.removeCallbacksAndMessages(appRecord);
            state.setTemporaryFreezeUntil(0);
            state.setAudioStopPending(true);
            boolean posted = handler.postAtTime(task, appRecord, now + Math.max(0L, effectiveDelay));
            if (!posted) {
                io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                        io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
                // Keep the obligation visible; retry once on the same worker if it is still alive.
                boolean retried = handler.post(() -> task.run());
                if (!retried)
                    Log.w("音频停播任务投递失败");
            }
            return posted;
        }
    }

    /**
     * Re-installs a missing stop successor at the original deadline without extending or
     * shortening the configured user delay.
     */
    public static boolean ensureAudioStopSuccessor(AppRecord appRecord, AppState state,
            long deadlineUptime) {
        return ensureAudioStopSuccessor(appRecord, state, deadlineUptime, "音频停播");
    }

    public static boolean ensureAudioStopSuccessor(AppRecord appRecord, AppState state,
            long deadlineUptime, String reason) {
        synchronized (state) {
            if (appRecord.getAppState() != state || !state.hasAudioStop()
                    || deadlineUptime <= 0)
                return false;
            long now = SystemClock.uptimeMillis();
            if (deadlineUptime <= now)
                return false;
            if (handler.hasMessages(FREEZE, appRecord)
                    || handler.hasMessages(LOCATION_FREEZE, appRecord))
                return true;
            Message message = Message.obtain(handler, () -> {
                try {
                    FreezerService.freezer(appRecord, state, reason);
                } catch (Throwable error) {
                    Log.e("Freezer", error);
                }
            });
            message.what = FREEZE;
            message.obj = appRecord;
            boolean posted = handler.sendMessageAtTime(message, deadlineUptime);
            if (!posted)
                Log.w("音频停播后继投递失败");
            return posted;
        }
    }

    public static void sendAudioFreezeTask(AppRecord appRecord, AppState expectedState,
            long evidenceRevision) {
        sendAudioFreezeTask(appRecord, expectedState, evidenceRevision, "音频豁免结束");
    }

    public static void sendAudioFreezeTask(AppRecord appRecord, AppState expectedState,
            long evidenceRevision, String reason) {
        if (appRecord == null || expectedState == null)
            return;
        boolean posted = handler.post(() -> {
            if (appRecord.getAppState() != expectedState
                    || expectedState.hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), 0))
                return;
            if (io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isCurrentInactive(
                    appRecord, expectedState, evidenceRevision)) {
                FreezerService.freezer(appRecord, expectedState, reason);
            } else if (io.github.adkimsm.cirno.services.AudioPlaybackEvidence.isCurrentInactiveStale(
                    appRecord, expectedState, evidenceRevision)) {
                // The final inactive state is still current for this exact instance; only the
                // 750ms freshness gate rejected a late queue. Re-evaluate all protections once.
                FreezerService.freezer(appRecord, expectedState, reason);
            }
        });
        if (!posted) {
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            Log.w("音频冻结任务投递失败");
        }
    }

    public static void waitForNotification(AppRecord record, AppState state, long interval) {
        synchronized (state) {
            if (record.getAppState() != state || state.isVisible()) return;
            Runnable timeout = new Runnable() {
                @Override public void run() { finishNotificationWait(record, state, this, "推送等待超时"); }
            };
            Runnable old = state.replaceNotificationTimeout(timeout);
            if (old != null) Handlers.notification.removeCallbacks(old);
            if (!Handlers.notification.postDelayed(timeout, Math.max(0L, interval))) timeout.run();
        }
    }

    public static void cancelNotificationWait(AppState state) {
        Runnable old = state.replaceNotificationTimeout(null);
        if (old != null) Handlers.notification.removeCallbacks(old);
    }

    public static void notificationReceived(AppRecord record) {
        AppState state = record.getAppState();
        Runnable timeout = state.getNotificationTimeout();
        if (timeout != null) finishNotificationWait(record, state, timeout, "推送响应结束");
    }

    private static void finishNotificationWait(AppRecord record, AppState state, Runnable timeout, String reason) {
        synchronized (state) {
            if (record.getAppState() != state || state.getNotificationTimeout() != timeout) return;
            cancelNotificationWait(state);
            if (!state.isVisible() && !state.hasLaterTemporaryFreeze(SystemClock.uptimeMillis(), getFreezeDelayMs()))
                sendFreezeMessageIgnoreMessages(record, reason);
        }
    }

    private static void sendFreezeMessageDelayed(AppRecord appRecord, long delayMs, boolean temporary, int what, String reason) {
        AppState state = appRecord.getAppState();
        synchronized (state) {
            if (appRecord.getAppState() != state) return;
            long now = SystemClock.uptimeMillis();
            if (what == LOCATION_FREEZE) {
                // A temporary wakeup already has a retry that will recheck location on expiry.
                if (!appRecord.isServiceFreezeDeferred() && state.hasLaterTemporaryFreeze(now, 0)
                        && handler.hasMessages(FREEZE, appRecord)) return;
                if (delayMs == Long.MAX_VALUE) {
                    removeAppMessage(appRecord);
                    return;
                }
            }
            postFreezeLocked(appRecord, state, what, now + Math.max(0L, delayMs), temporary, reason);
        }
    }

    private static void postFreezeLocked(AppRecord appRecord, AppState state, int what, long when, boolean temporary, String reason) {
        if (appRecord.getAppState() != state) return;
        handler.removeCallbacksAndMessages(appRecord);
        Message message = Message.obtain(handler, () -> {
            state.setPendingFreeze(0, false);
            try {
                FreezerService.freezer(appRecord, state, reason);
            } catch (Throwable error) {
                Log.e("Freezer", error);
            }
        });
        message.what = what;
        message.obj = appRecord;
        boolean posted = handler.sendMessageAtTime(message, when);
        state.setPendingFreeze(posted ? when : 0, posted && temporary);
        state.setTemporaryFreezeUntil(posted && temporary ? when : 0);
        if (!posted) {
            io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.count(
                    io.github.adkimsm.cirno.services.AudioPlaybackDiagnostics.Counter.POST_REJECTED);
            Log.w("冻结任务投递失败: " + appRecord.getPackageNameWithUser());
        }
    }

    /**
     * 每次实时读取冻结延时：
     * 旧实现缓存在 static final 字段，类加载早于配置载入时会永远为 0（失去防抖），
     * 且配置热更新永不生效。
     */
    public static long getFreezeDelayMs() {
        if (GlobalVars.globalSettings == null) {
            return 5_000L;
        }
        return 1000L * GlobalVars.globalSettings.freezeDelay;
    }
}
