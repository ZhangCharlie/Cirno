package io.github.adkimsm.cirno.services;

import android.os.Handler;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.threads.Handlers;

/**
 * 按应用的定时解冻：应用每次被冻结后开始计时，间隔到点临时解冻一小段时间，
 * 临时解冻到期复冻后重新计时，形成周期。
 *
 * <p>周期内应用被其他方式解冻（推送、binder、前台、手动等）时取消本次计时；
 * 之后再次冻结会重新开始计时。配置关闭或应用进程全部消失时同样取消。
 */
public class ScheduledThawService {
    public static final String REASON = "定时解冻";

    private static final Handler handler = Handlers.makeHandlerBackground("ScheduledThaw");
    private static final ConcurrentHashMap<String, Long> generations = new ConcurrentHashMap<>();
    private static final AtomicLong nextGeneration = new AtomicLong();

    private ScheduledThawService() {
    }

    private static String key(AppRecord appRecord) {
        return appRecord.getPackageName() + "#" + appRecord.getUserId();
    }

    /** 应用刚被冻结（任意冻结路径汇聚点调用）：若已启用定时解冻，开始/重启计时。 */
    public static void onFrozen(AppRecord appRecord) {
        if (appRecord == null) return;
        if (!AppConfigs.isScheduledThawEnabled(appRecord.getPackageName(), appRecord.getUserId())) {
            cancel(appRecord);
            return;
        }
        int intervalMinutes = AppConfigs.getScheduledThawIntervalMinutes(
                appRecord.getPackageName(), appRecord.getUserId());
        schedule(appRecord, intervalMinutes * 60_000L);
    }

    /** 应用已被解冻（任意解冻路径汇聚点调用）：取消本次计时。 */
    public static void onThawed(AppRecord appRecord) {
        if (appRecord == null) return;
        cancel(appRecord);
    }

    public static void cancel(AppRecord appRecord) {
        String key = key(appRecord);
        if (generations.remove(key) != null) {
            handler.removeCallbacksAndMessages(key);
        }
    }

    /**
     * 配置变更/热重载后对齐计时器：已冻结且启用但无计时器的补上，
     * 已禁用或已解冻的取消。已有计时器不重置，避免改配置打乱周期。
     */
    public static void reconcile() {
        for (AppRecord appRecord : AppService.getAllRecordsSnapshot()) {
            if (appRecord == null) continue;
            boolean enabled = AppConfigs.isScheduledThawEnabled(
                    appRecord.getPackageName(), appRecord.getUserId());
            if (enabled && appRecord.isFrozen()) {
                if (!generations.containsKey(key(appRecord))) {
                    onFrozen(appRecord);
                }
            } else {
                cancel(appRecord);
            }
        }
    }

    private static void schedule(AppRecord appRecord, long delayMs) {
        String key = key(appRecord);
        long generation = nextGeneration.incrementAndGet();
        generations.put(key, generation);
        handler.removeCallbacksAndMessages(key);
        handler.postDelayed(() -> {
            if (!Long.valueOf(generation).equals(generations.get(key))) return;
            generations.remove(key);
            if (!appRecord.isFrozen()) return;
            if (!AppConfigs.isScheduledThawEnabled(appRecord.getPackageName(), appRecord.getUserId()))
                return;
            int durationSeconds = AppConfigs.getScheduledThawDurationSeconds(
                    appRecord.getPackageName(), appRecord.getUserId());
            if (FreezerService.shouldLogApp(appRecord)) {
                Log.i("定时解冻到期 " + appRecord.getPackageNameWithUser()
                        + " (临时解冻" + durationSeconds + "s)");
            }
            // 临时解冻到期后走正常冻结路径复冻，复冻时 onFrozen 会重新计时
            FreezerService.temporaryUnfreezeIfNeed(appRecord, REASON, durationSeconds * 1000L);
        }, key, Math.max(1000L, delayMs));
    }
}
