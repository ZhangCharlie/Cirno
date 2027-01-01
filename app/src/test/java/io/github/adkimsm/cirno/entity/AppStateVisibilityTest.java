package io.github.adkimsm.cirno.entity;

import android.os.IBinder;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Map;

import static org.junit.Assert.*;

public class AppStateVisibilityTest {
    private static IBinder token() {
        return (IBinder) Proxy.newProxyInstance(
                AppStateVisibilityTest.class.getClassLoader(),
                new Class<?>[]{IBinder.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("hashCode"))
                        return System.identityHashCode(proxy);
                    if (method.getName().equals("equals"))
                        return proxy == args[0];
                    return null;
                });
    }

    @Test public void pausedInvisibleLeavesForeground() {
        AppState state = new AppState();
        IBinder main = token();
        assertTrue(state.addActivity(main));
        assertTrue(state.isVisible());
        // 切后台 PAUSED 且窗口不可见：立即退出前台，不等 STOPPED
        assertTrue(state.pauseActivity(main, false));
        assertFalse(state.isVisible());
    }

    @Test public void pausedVisibleKeepsForegroundUntilReconcile() {
        AppState state = new AppState();
        IBinder main = token();
        IBinder detail = token();
        state.addActivity(main);
        // 半透明详情页覆盖：Main PAUSED 但窗口仍可见，保留前台
        assertFalse(state.pauseActivity(main, true));
        state.addActivity(detail);
        assertTrue(state.isVisible());
        // 任务切后台：顶层 STOPPED，下层 Main 不再发事件，靠对账清除
        assertFalse(state.removeActivity(detail));
        assertTrue(state.isVisible());
        assertTrue(state.reconcilePausedActivity(main, false));
        assertFalse(state.isVisible());
    }

    @Test public void resumedAfterPauseNotClearedByReconcile() {
        AppState state = new AppState();
        IBinder main = token();
        state.addActivity(main);
        state.pauseActivity(main, true);
        state.addActivity(main);
        assertFalse(state.reconcilePausedActivity(main, false));
        assertTrue(state.isVisible());
    }

    @Test public void restoreDoesNotTrustStaleVisibleBoolean() {
        AppState state = new AppState();
        state.restoreState(Map.of("visible", true));
        assertFalse(state.isVisible());
    }
}
