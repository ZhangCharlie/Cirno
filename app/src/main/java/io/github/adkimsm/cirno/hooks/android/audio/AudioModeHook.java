package io.github.adkimsm.cirno.hooks.android.audio;

import android.os.Binder;
import android.os.IBinder;

import io.github.adkimsm.cirno.framework.HookTarget;
import io.github.adkimsm.cirno.framework.MethodHook;
import io.github.adkimsm.cirno.reflect.CakeHooker;
import io.github.adkimsm.cirno.services.CallEvidence;

/**
 * 监听 AudioService.setMode(int, IBinder, String)：聊天软件 VoIP 通话
 * 设 MODE_IN_COMMUNICATION、系统电话 MODE_IN_CALL，包名参数定位到应用。
 * 签名按三星 Android 17 services.jar 核对。
 */
public class AudioModeHook extends MethodHook {
    private static final String AUDIO_SERVICE = "com.android.server.audio.AudioService";

    public AudioModeHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    protected HookTarget[] getTargets() {
        return new HookTarget[] {
                HookTarget.method(AUDIO_SERVICE, "setMode",
                        new Object[]{int.class, IBinder.class, String.class},
                        new CakeHooker.Callback() {
                            @Override
                            public void call(CakeHooker.AfterHookCallback callback) {
                                if (callback.throwable != null) return;
                                Object mode = callback.getArg(0);
                                Object pkg = callback.getArg(2);
                                if (mode instanceof Integer m && pkg instanceof String p) {
                                    CallEvidence.onSetMode(m, p, Binder.getCallingUid());
                                }
                            }
                        }),
        };
    }
}
