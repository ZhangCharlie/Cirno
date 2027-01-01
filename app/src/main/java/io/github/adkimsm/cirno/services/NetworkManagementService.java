package io.github.adkimsm.cirno.services;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.adkimsm.cirno.reflect.CakeReflection;
import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.log.Log;

/**
 * 冻结断网（Freezer 同款官方机制）：在 system_server 调
 * CachedAppOptimizer.postUidFrozenMessage(uid, frozen)，AMS 经
 * UidFrozenStateChangedCallback 分发到 tethering 进程的
 * ConnectivityService.handleFreezeNetworkCallbacks(uids, states)，
 * 由系统冻结该 uid 的网络回调并处理连接；解冻时发 frozen=false
 * 恢复。Cirno 直接 cgroup 冻结时 AMS 不知情，必须主动补发，
 * 否则服务器以为应用长连接还在线、延迟转 FCM。
 *
 * 只绕过网络解冻应用（networkMessageApps）；网速识别应用照常断。
 */
public class NetworkManagementService {
    public static volatile ClassLoader instance;
    private static volatile Object mNetdService;
    private static final Set<Integer> CUT_UIDS = ConcurrentHashMap.newKeySet();
    private static final java.util.Map<Integer, Long> LAST_FAIL_LOG_MS = new ConcurrentHashMap<>();

    private static boolean shouldLogFailure(int uid) {
        long now = android.os.SystemClock.uptimeMillis();
        Long last = LAST_FAIL_LOG_MS.get(uid);
        if (last != null && now - last < 60_000L)
            return false;
        LAST_FAIL_LOG_MS.put(uid, now);
        return true;
    }

    public static void setInstance(Object obj, ClassLoader classLoader) {
        instance = classLoader;
        mNetdService = CakeReflection.getObjectField(obj, "mNetdService");
    }

    public static ClassLoader getHostClassLoader() {
        return instance;
    }

    public static Object getNetdService() {
        return mNetdService;
    }

    public static void restoreState(ClassLoader classLoader, Object netdService) {
        instance = classLoader;
        mNetdService = netdService;
    }

    public static void clearForHotReload() {
        instance = null;
        mNetdService = null;
        // CUT_UIDS 不清：热重载后 reconcileNetworkCut 按冻结状态对账。
    }

    static boolean shouldCut(boolean enabled, boolean networkMessageAllowed, int uid) {
        return enabled && !networkMessageAllowed && uid > 0;
    }

    private static boolean postUidFrozen(int uid, boolean frozen) {
        Object optimizer = CachedAppOptimizer.getInstance();
        if (optimizer == null) {
            if (shouldLogFailure(uid))
                Log.w("冻结断网失败 uid=" + uid + " (CachedAppOptimizer 未就绪)");
            return false;
        }
        try {
            CakeReflection.callMethod(optimizer, "postUidFrozenMessage", uid, frozen);
            return true;
        } catch (Throwable e) {
            if (shouldLogFailure(uid))
                Log.e("冻结断网失败 uid=" + uid + " frozen=" + frozen, e);
            return false;
        }
    }

    /** 冻结成功后同步补发 uid frozen 通知（AMS 异步分发到 tethering）。 */
    public static boolean cutNetwork(AppRecord appRecord) {
        if (appRecord == null)
            return false;
        int uid = appRecord.getUid();
        if (!shouldCut(AppConfigs.isFreezeNetworkCutEnabled(),
                AppConfigs.isNetworkMessageAllowed(appRecord.getPackageName(), appRecord.getUserId()),
                uid)) {
            return false;
        }
        if (!postUidFrozen(uid, true))
            return false;
        if (CUT_UIDS.add(uid)) {
            Log.i("冻结断网 " + appRecord.getPackageNameWithUser() + " uid=" + uid);
        }
        return true;
    }

    /**
     * 解冻前同步补发 uid unfrozen 通知，恢复网络回调；
     * 必须在进程解冻前调用，推送解冻时应用醒来即可联网拉消息。
     */
    public static void restoreNetwork(AppRecord appRecord) {
        if (appRecord == null)
            return;
        int uid = appRecord.getUid();
        if (CUT_UIDS.remove(uid)) {
            postUidFrozen(uid, false);
            Log.i("恢复网络 " + appRecord.getPackageNameWithUser() + " uid=" + uid);
        }
    }

    public static boolean isCut(int uid) {
        return CUT_UIDS.contains(uid);
    }

    /** 配置变更/热重载对账：开关关恢复全部；开关开已冻补断、未冻残留恢复。 */
    public static void reconcileNetworkCut() {
        if (!AppConfigs.isFreezeNetworkCutEnabled()) {
            for (int uid : new ArrayList<>(CUT_UIDS)) {
                postUidFrozen(uid, false);
            }
            if (!CUT_UIDS.isEmpty()) {
                Log.i("冻结断网已关闭，恢复全部 " + CUT_UIDS.size() + " 个 uid");
                CUT_UIDS.clear();
            }
            return;
        }
        Set<Integer> frozenUids = ConcurrentHashMap.newKeySet();
        List<AppRecord> toCut = new ArrayList<>();
        for (AppRecord appRecord : AppService.getAllRecordsSnapshot()) {
            if (appRecord == null)
                continue;
            if (appRecord.isFrozen() || FreezerService.hasFrozenProcess(appRecord)) {
                frozenUids.add(appRecord.getUid());
                if (!CUT_UIDS.contains(appRecord.getUid()))
                    toCut.add(appRecord);
            }
        }
        for (AppRecord appRecord : toCut) {
            cutNetwork(appRecord);
        }
        for (int uid : new ArrayList<>(CUT_UIDS)) {
            if (!frozenUids.contains(uid)) {
                CUT_UIDS.remove(uid);
                postUidFrozen(uid, false);
            }
        }
    }
}
