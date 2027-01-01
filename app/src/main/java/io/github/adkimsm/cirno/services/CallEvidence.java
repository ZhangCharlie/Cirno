package io.github.adkimsm.cirno.services;

import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.configs.policy.PolicyKey;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.FreezerHandler;
import io.github.adkimsm.cirno.utils.PKGUtils;

/**
 * 通话证据：AudioService.setMode 的 mode 与 callingPackage。
 * 聊天软件 VoIP 通话设 MODE_IN_COMMUNICATION，系统电话设 MODE_IN_CALL
 * （来电响铃 MODE_RINGTONE），挂断恢复 MODE_NORMAL。签名按三星
 * Android 17 services.jar 核对：setMode(int, IBinder, String)。
 * 自动豁免，不设按应用开关：进入通话立即解冻，通话中跳过冻结，
 * 结束排复检冻结。
 */
public final class CallEvidence {
    // AudioManager 模式常量
    static final int MODE_NORMAL = 0;
    static final int MODE_RINGTONE = 1;
    static final int MODE_IN_CALL = 2;
    static final int MODE_IN_COMMUNICATION = 3;

    private static final ConcurrentHashMap<String, Integer> CALL_MODES = new ConcurrentHashMap<>();
    private static volatile boolean running;

    private CallEvidence() {}

    public static void start() {
        running = true;
    }

    public static void stopForHotReload() {
        running = false;
        CALL_MODES.clear();
    }

    static boolean isCallMode(int mode) {
        return mode == MODE_RINGTONE || mode == MODE_IN_CALL
                || mode == MODE_IN_COMMUNICATION;
    }

    public static boolean isExempt(AppRecord record) {
        if (!running || record == null) return false;
        Integer mode = CALL_MODES.get(PolicyKey.of(record.getPackageName(), record.getUserId()));
        // 进程已死但没恢复 NORMAL 的残留不豁免
        return mode != null && isCallMode(mode) && !record.getProcessRecords().isEmpty();
    }

    /** AudioService.setMode 回调：mode + 调用包名 + 调用 uid。 */
    public static void onSetMode(int mode, String packageName, int uid) {
        if (!running || packageName == null || packageName.isEmpty()) return;
        int userId = uid >= 0 ? PKGUtils.getUserId(uid) : 0;
        String key = PolicyKey.of(packageName, userId);
        if (isCallMode(mode)) {
            Integer previous = CALL_MODES.put(key, mode);
            if (previous != null && isCallMode(previous)) return;
            Log.i("通话开始 package=" + packageName + " userId=" + userId + " mode=" + mode);
            AppRecord record = AppService.peek(packageName, userId);
            if (record != null && record.isFrozen()) {
                FreezerHandler.postThawTask(FreezerHandler.thawKey("call", record),
                        () -> FreezerService.thaw(record, "通话中"), true);
            }
        } else if (mode == MODE_NORMAL) {
            Integer previous = CALL_MODES.remove(key);
            if (previous == null) return;
            Log.i("通话结束 package=" + packageName + " userId=" + userId);
            AppRecord record = AppService.peek(packageName, userId);
            if (record != null) {
                FreezerHandler.sendFreezeMessage(record, "通话结束");
            }
        }
    }
}
