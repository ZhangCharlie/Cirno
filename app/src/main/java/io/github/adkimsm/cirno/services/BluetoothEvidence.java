package io.github.adkimsm.cirno.services;

import android.os.SystemClock;

import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.PKGUtils;

/**
 * 蓝牙使用证据。蓝牙框架/服务不持有 start/finish 型 AppOp：
 * 扫描、连接、广播等操作由蓝牙服务经权限校验在 AppOpsService 里 note
 * OP_BLUETOOTH_SCAN / OP_BLUETOOTH_CONNECT / OP_BLUETOOTH_ADVERTISE，
 * 是瞬时记录而非持续状态。因此以「最近一次 note 后 5 分钟」为使用窗口，
 * 后续 note 刷新窗口；若某条路径用了 start/finish 型活跃 op，
 * 活跃期间无条件豁免。仅对开启按应用蓝牙开关的应用生效。
 */
public final class BluetoothEvidence {
    static final long NOTE_WINDOW_MS = 5 * 60_000L;
    private static final long SCHEDULE_THROTTLE_MS = 30_000L;

    private static final class State {
        volatile long lastNoteElapsed;
        volatile long lastScheduleElapsed;
        volatile int activeCount;
    }

    private static final ConcurrentHashMap<String, State> STATES = new ConcurrentHashMap<>();
    private static volatile boolean running;

    private BluetoothEvidence() {}

    public static void start() {
        running = true;
    }

    public static void stopForHotReload() {
        running = false;
        STATES.clear();
    }

    public static boolean isExempt(AppRecord record) {
        if (!running || record == null) return false;
        State state = STATES.get(PolicyKey.of(record.getPackageName(), record.getUserId()));
        return state != null && isExemptAt(state.activeCount, state.lastNoteElapsed,
                SystemClock.elapsedRealtime());
    }

    static boolean isExemptAt(int activeCount, long lastNoteElapsed, long now) {
        return activeCount > 0
                || (lastNoteElapsed > 0 && now - lastNoteElapsed < NOTE_WINDOW_MS);
    }

    public static long remainingMs(AppRecord record) {
        State state = record == null ? null
                : STATES.get(PolicyKey.of(record.getPackageName(), record.getUserId()));
        if (state == null) return 1L;
        return remainingAt(state.activeCount, state.lastNoteElapsed,
                SystemClock.elapsedRealtime());
    }

    static long remainingAt(int activeCount, long lastNoteElapsed, long now) {
        if (activeCount > 0) return NOTE_WINDOW_MS;
        return Math.max(1L, NOTE_WINDOW_MS - (now - lastNoteElapsed));
    }

    /** AppOps note：应用刚使用了一次蓝牙（扫描/连接/广播等）。 */
    public static void onNote(String packageName, int uid) {
        if (!running || packageName == null || uid < 0) return;
        int userId = PKGUtils.getUserId(uid);
        State state = STATES.computeIfAbsent(PolicyKey.of(packageName, userId),
                ignored -> new State());
        long now = SystemClock.elapsedRealtime();
        state.lastNoteElapsed = now;
        if (!AppConfigs.isBluetoothUseAllowed(packageName, userId)) return;
        AppRecord record = AppService.peek(packageName, userId);
        if (record == null) return;
        boolean frozen = record.isFrozen();
        if (!frozen && now - state.lastScheduleElapsed < SCHEDULE_THROTTLE_MS) return;
        state.lastScheduleElapsed = now;
        if (frozen) {
            Log.d("蓝牙使用解冻 " + record.getPackageNameWithUser());
            FreezerService.thaw(record, "蓝牙使用");
        }
        // 窗口到期复检：期间有新 note 会刷新 lastNote 并重新排期
        FreezerHandler.sendTemporaryFreezeMessage(record, NOTE_WINDOW_MS, "蓝牙复检");
    }

    /** start 型活跃 op 开始（若有路径使用）。 */
    public static void onActiveStart(String packageName, int uid) {
        if (!running || packageName == null || uid < 0) return;
        int userId = PKGUtils.getUserId(uid);
        State state = STATES.computeIfAbsent(PolicyKey.of(packageName, userId),
                ignored -> new State());
        synchronized (state) {
            state.activeCount++;
        }
        state.lastNoteElapsed = SystemClock.elapsedRealtime();
        if (!AppConfigs.isBluetoothUseAllowed(packageName, userId)) return;
        AppRecord record = AppService.peek(packageName, userId);
        if (record != null && record.isFrozen()) {
            Log.d("蓝牙使用解冻 " + record.getPackageNameWithUser());
            FreezerService.thaw(record, "蓝牙使用");
        }
    }

    /** start 型活跃 op 结束：回到 note 窗口口径，排冻结复检。 */
    public static void onActiveFinish(String packageName, int uid) {
        if (!running || packageName == null || uid < 0) return;
        int userId = PKGUtils.getUserId(uid);
        State state = STATES.get(PolicyKey.of(packageName, userId));
        if (state == null) return;
        synchronized (state) {
            if (state.activeCount > 0) state.activeCount--;
            if (state.activeCount > 0) return;
        }
        if (!AppConfigs.isBluetoothUseAllowed(packageName, userId)) return;
        AppRecord record = AppService.peek(packageName, userId);
        if (record != null) {
            FreezerHandler.sendTemporaryFreezeMessage(record,
                    remainingMs(record), "蓝牙复检");
        }
    }
}
