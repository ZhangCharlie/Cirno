package io.github.adkimsm.cirno.entity;

import android.os.IBinder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AppState {
    // activities = RESUMED 的 Activity token；pausedActivities = PAUSED 但窗口仍可见
    // （画中画/分屏/半透明覆盖）的 token。PAUSED 且窗口不可见不算前台：
    // 栈内非顶层 Activity 可能长期停在 PAUSED 不发 STOPPED（今日头条 MainActivity
    // 被 TikTokActivity 覆盖后切后台即如此），旧逻辑把 PAUSED 一律算可见会卡死前台。
    private final Set<IBinder> activities = new HashSet<>();
    private final Set<IBinder> pausedActivities = new HashSet<>();
    private final Set<IBinder> locationListeners = new HashSet<>();
    private final Set<Integer> interfaceIds = new HashSet<>();
    private final Set<Integer> recordingIds = new HashSet<>();
    private final Set<String> cameraIds = new HashSet<>();
    private final Set<IBinder> windowTokens = new HashSet<>();
    private final Set<IBinder> appVisibleWindowTokens = new HashSet<>();
    private final Set<IBinder> appOpVisibleWindowTokens = new HashSet<>();
    private volatile boolean visible = false;
    private volatile boolean location = false;
    private volatile boolean audio = false;
    private enum AudioStop { NONE, RESTORED, PENDING }
    private AudioStop audioStop = AudioStop.NONE;
    private long audioStopDeadlineUptime;
    private long temporaryFreezeUntil;
    private long pendingFreezeWhen;
    private boolean pendingFreezeTemporary;
    private volatile boolean recording = false;
    private volatile boolean camera = false;
    private volatile boolean overlay = false;
    private volatile boolean vpn = false;
    private volatile boolean networkActive = false;
    private volatile Runnable notificationTimeout;

    public synchronized boolean setVpn(boolean value) {
        if (vpn == value)
            return false;
        vpn = value;
        return true;
    }

    public synchronized boolean setNetworkActive(boolean value) {
        if (networkActive == value)
            return false;
        networkActive = value;
        return true;
    }

    public synchronized Runnable replaceNotificationTimeout(Runnable next) {
        Runnable old = notificationTimeout;
        notificationTimeout = next;
        return old;
    }

    public Runnable getNotificationTimeout() {
        return notificationTimeout;
    }

    private boolean updateVisibleLocked() {
        boolean now = !activities.isEmpty() || !pausedActivities.isEmpty();
        boolean changed = now != visible;
        visible = now;
        return changed;
    }

    /** ACTIVITY_RESUMED：进入前台。返回 visible 是否发生跃迁。 */
    public synchronized boolean addActivity(IBinder activity) {
        if (activity == null)
            return false;
        pausedActivities.remove(activity);
        activities.add(activity);
        return updateVisibleLocked();
    }

    /**
     * ACTIVITY_PAUSED：只有窗口仍可见（画中画/分屏/半透明覆盖）才保留前台；
     * 窗口不可见即退出前台集合。返回 visible 是否发生跃迁。
     */
    public synchronized boolean pauseActivity(IBinder activity, boolean windowVisible) {
        if (activity == null)
            return false;
        activities.remove(activity);
        if (windowVisible)
            pausedActivities.add(activity);
        else
            pausedActivities.remove(activity);
        return updateVisibleLocked();
    }

    /**
     * PAUSED 延迟对账：过渡期窗口可见性可能尚未落定，延迟后按系统实际
     * 可见性复核。只处理仍在 paused 集合的 token（已 RESUMED 的不受影响）。
     * 返回 visible 是否发生跃迁。
     */
    public synchronized boolean reconcilePausedActivity(IBinder activity, boolean windowVisible) {
        if (activity == null || !pausedActivities.contains(activity))
            return false;
        if (!windowVisible)
            pausedActivities.remove(activity);
        return updateVisibleLocked();
    }

    public synchronized boolean hasPausedActivity(IBinder activity) {
        return activity != null && pausedActivities.contains(activity);
    }

    public synchronized java.util.List<IBinder> pausedActivityTokens() {
        return new ArrayList<>(pausedActivities);
    }

    /** ACTIVITY_STOPPED/DESTROYED：从两个集合都移除。返回 visible 是否跃迁。 */
    public synchronized boolean removeActivity(IBinder activity) {
        if (activity == null)
            return false;
        activities.remove(activity);
        pausedActivities.remove(activity);
        return updateVisibleLocked();
    }

    public synchronized void replaceLocationSnapshot(Set<IBinder> listeners, boolean active) {
        locationListeners.clear();
        locationListeners.addAll(listeners);
        location = active;
    }

    public synchronized boolean replaceAudioSnapshot(Set<Integer> activeInterfaceIds,
            boolean active) {
        Set<Integer> activeIds = activeInterfaceIds == null
                ? Set.of() : new HashSet<>(activeInterfaceIds);
        boolean changed = !interfaceIds.equals(activeIds) || audio != active;
        interfaceIds.clear();
        interfaceIds.addAll(activeIds);
        audio = active;
        if (active) {
            audioStop = AudioStop.NONE;
            audioStopDeadlineUptime = 0;
        }
        return changed;
    }

    public synchronized boolean hasRestoredAudioStop() {
        return audioStop == AudioStop.RESTORED;
    }

    public synchronized boolean hasAudioStop() {
        return audioStop != AudioStop.NONE;
    }

    public synchronized void setAudioStopPending(boolean pending) {
        audioStop = pending ? AudioStop.PENDING : AudioStop.NONE;
        if (!pending)
            audioStopDeadlineUptime = 0;
    }

    public synchronized long getAudioStopDeadline() {
        return audioStopDeadlineUptime;
    }

    public synchronized void setAudioStopDeadline(long uptime) {
        audioStopDeadlineUptime = Math.max(0L, uptime);
    }

    public synchronized boolean hasAudioStopDeadline() {
        return audioStop != AudioStop.NONE && audioStopDeadlineUptime > 0;
    }

    public synchronized void setTemporaryFreezeUntil(long uptime) {
        // 临时解冻续期取最晚到期；0 是显式清除
        temporaryFreezeUntil = uptime == 0 ? 0 : Math.max(temporaryFreezeUntil, uptime);
    }

    public synchronized void setPendingFreeze(long when, boolean temporary) {
        pendingFreezeWhen = when;
        pendingFreezeTemporary = temporary;
    }

    public synchronized long getPendingFreezeWhen() {
        return pendingFreezeWhen;
    }

    public synchronized boolean isPendingFreezeTemporary() {
        return pendingFreezeTemporary;
    }

    public synchronized long getTemporaryFreezeUntil() {
        return temporaryFreezeUntil;
    }

    public synchronized boolean hasLaterTemporaryFreeze(long uptime, long delayMs) {
        return temporaryFreezeUntil - uptime > delayMs;
    }

    public synchronized void replaceRecordingSnapshot(Set<Integer> ids, boolean active) {
        recordingIds.clear();
        recordingIds.addAll(ids);
        recording = active;
    }

    public synchronized boolean addCameraId(String cameraId) {
        if (cameraId == null || !cameraIds.add(cameraId) || camera)
            return false;
        camera = true;
        return true;
    }

    public synchronized boolean removeCameraId(String cameraId) {
        if (cameraId == null || !cameraIds.remove(cameraId) || !cameraIds.isEmpty() || !camera)
            return false;
        camera = false;
        return true;
    }

    public synchronized boolean clearCameraIds() {
        if (cameraIds.isEmpty() && !camera)
            return false;
        cameraIds.clear();
        camera = false;
        return true;
    }

    public synchronized boolean addWindowToken(IBinder token, boolean appVisible,
            boolean appOpVisible) {
        if (token == null || !windowTokens.add(token))
            return false;
        if (appVisible)
            appVisibleWindowTokens.add(token);
        if (appOpVisible)
            appOpVisibleWindowTokens.add(token);
        boolean wasOverlay = overlay;
        updateOverlayState();
        return !wasOverlay && overlay;
    }

    public synchronized boolean setWindowAppVisibility(IBinder token, boolean visible) {
        if (token == null || !windowTokens.contains(token))
            return false;
        boolean changed = visible
                ? appVisibleWindowTokens.add(token)
                : appVisibleWindowTokens.remove(token);
        if (!changed)
            return false;
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay != overlay;
    }

    public synchronized boolean setWindowAppOpVisibility(IBinder token, boolean visible) {
        if (token == null || !windowTokens.contains(token))
            return false;
        boolean changed = visible
                ? appOpVisibleWindowTokens.add(token)
                : appOpVisibleWindowTokens.remove(token);
        if (!changed)
            return false;
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay != overlay;
    }

    public synchronized boolean removeWindowToken(IBinder token) {
        if (token == null || !windowTokens.remove(token))
            return false;
        appVisibleWindowTokens.remove(token);
        appOpVisibleWindowTokens.remove(token);
        boolean wasOverlay = overlay;
        updateOverlayState();
        return wasOverlay && !overlay;
    }

    private void updateOverlayState() {
        for (IBinder token : appVisibleWindowTokens) {
            if (appOpVisibleWindowTokens.contains(token)) {
                overlay = true;
                return;
            }
        }
        overlay = false;
    }

    public boolean isVisible() {
        return visible;
    }

    public boolean isLocation() {
        return location;
    }

    public boolean isAudio() {
        return audio;
    }

    public boolean isRecording() {
        return recording;
    }

    public boolean isCamera() {
        return camera;
    }

    public boolean isOverlay() {
        return overlay;
    }

    public boolean isVpn() {
        return vpn;
    }

    public boolean isNetworkActive() {
        return networkActive;
    }

    public boolean isWaitingNotification() {
        return notificationTimeout != null;
    }



    public synchronized Map<String, Object> saveState() {
        HashMap<String, Object> state = new HashMap<>();
        state.put("activities", new ArrayList<>(activities));
        state.put("pausedActivities", new ArrayList<>(pausedActivities));
        state.put("cameraIds", new ArrayList<>(cameraIds));
        state.put("windowTokens", new ArrayList<>(windowTokens));
        state.put("appVisibleWindowTokens", new ArrayList<>(appVisibleWindowTokens));
        state.put("appOpVisibleWindowTokens", new ArrayList<>(appOpVisibleWindowTokens));
        state.put("visible", visible);
        if (audioStop != AudioStop.NONE) {
            state.put("pendingAudioStop", true);
            state.put("audioStopDeadline", audioStopDeadlineUptime);
        }
        state.put("camera", camera);
        state.put("overlay", overlay);
        state.put("vpn", vpn);
        state.put("networkActive", networkActive);
        return state;
    }

    public synchronized void restoreState(Object savedState) {
        if (!(savedState instanceof Map<?, ?> state))
            return;

        activities.clear();
        pausedActivities.clear();
        locationListeners.clear();
        interfaceIds.clear();
        recordingIds.clear();
        cameraIds.clear();
        windowTokens.clear();
        appVisibleWindowTokens.clear();
        appOpVisibleWindowTokens.clear();

        for (Object value : getList(state, "activities")) {
            if (value instanceof IBinder)
                activities.add((IBinder) value);
        }
        for (Object value : getList(state, "pausedActivities")) {
            if (value instanceof IBinder)
                pausedActivities.add((IBinder) value);
        }
        for (Object value : getList(state, "cameraIds")) {
            if (value instanceof String)
                cameraIds.add((String) value);
        }
        // Window visibility is owned by WindowManagerService and must be re-established by fresh
        // addWindow()/setViewVisibility()/AppOps callbacks after a hot reload. Restoring old
        // tokens or visibility flags could grant an exemption before a window is visible.
        // visible 只由 token 集合派生，不信任旧布尔值：集合为空却 visible=true
        // 会让应用永久卡在「应用前台」不冻结。
        visible = !activities.isEmpty() || !pausedActivities.isEmpty();
        // Rebuild from live provider registrations, including death recipients, after reload.
        location = false;
        // Audio exemptions are rebuilt from live platform snapshots after reload.
        audio = false;
        audioStop = getBoolean(state, "pendingAudioStop") ? AudioStop.RESTORED : AudioStop.NONE;
        Object savedDeadline = state.get("audioStopDeadline");
        audioStopDeadlineUptime = audioStop != AudioStop.NONE && savedDeadline instanceof Number
                ? Math.max(0L, ((Number) savedDeadline).longValue()) : 0;
        // Rebuild from live recording states; old IDs/booleans are not trusted across reload.
        recording = false;
        camera = getBoolean(state, "camera") || !cameraIds.isEmpty();
        // Older versions only saved effective visibility. Do not infer either independent input
        // from that value; new visibility callbacks will reconcile restored windows.
        updateOverlayState();
        vpn = getBoolean(state, "vpn");
        networkActive = getBoolean(state, "networkActive");
        // A wait belongs to its original process lifetime and handler queue.
        notificationTimeout = null;
    }

    private static List<?> getList(Map<?, ?> state, String key) {
        Object value = state.get(key);
        return value instanceof List<?> ? (List<?>) value : List.of();
    }

    private static boolean getBoolean(Map<?, ?> state, String key) {
        Object value = state.get(key);
        return value instanceof Boolean && (Boolean) value;
    }
}
