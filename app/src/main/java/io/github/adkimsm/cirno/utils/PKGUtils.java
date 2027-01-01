package io.github.adkimsm.cirno.utils;

import android.content.pm.ApplicationInfo;
import android.os.Process;
import android.os.UserHandle;

public class PKGUtils {
    public static int getUserId(int uid) {
        return UserHandle.getUserHandleForUid(uid).hashCode();
    }

    public static boolean isSystemApp(ApplicationInfo applicationInfo) {
        if (applicationInfo == null)
            return false;

        return isSystemApp(applicationInfo.uid, applicationInfo.flags);
    }

    public static boolean isSystemApp(int uid, int flags) {
        // uid<=0 means identity not yet populated (early/hot-reload record);
        // unknown must not classify a user app as system.
        if (uid <= 0)
            return false;
        return uid % 100_000 < Process.FIRST_APPLICATION_UID
                || (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }
}
