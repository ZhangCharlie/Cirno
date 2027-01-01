package io.github.adkimsm.cirno.utils;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipFile;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.reflect.CakeReflection;

/**
 * Xposed 模块识别（结果缓存，豁免检查不重复读包）：
 * 经典模块 AndroidManifest meta-data "xposedmodule"（经 PM 内部接口带 GET_META_DATA 读）；
 * 新式 libxposed 模块 APK 内 META-INF/xposed/module.prop 或 java_init.list；
 * 经典 assets/xposed_init 一并认。缓存键含 sourceDir，应用更新换包自动失效。
 */
public final class XposedModuleDetector {
    private static final ConcurrentHashMap<String, Boolean> CACHE = new ConcurrentHashMap<>();

    private XposedModuleDetector() {
    }

    public static boolean isXposedModule(AppRecord record) {
        if (record == null) return false;
        String prefix = record.getPackageName() + "#" + record.getUserId() + "#";
        for (var e : CACHE.entrySet())
            if (e.getKey().startsWith(prefix)) return e.getValue();
        ApplicationInfo info = fetchInfo(record);
        String sourceDir = info == null ? null : info.sourceDir;
        String key = record.getPackageName() + "#" + record.getUserId() + "#" + sourceDir;
        return CACHE.computeIfAbsent(key, k -> detect(record, info, sourceDir));
    }

    private static boolean detect(AppRecord record, ApplicationInfo info, String sourceDir) {
        try {
            if (info != null && info.metaData != null && info.metaData.containsKey("xposedmodule"))
                return true;
            if (hasMetaData(record)) return true;
            if (sourceDir != null) {
                try (ZipFile zip = new ZipFile(sourceDir)) {
                    return zip.getEntry("META-INF/xposed/module.prop") != null
                            || zip.getEntry("META-INF/xposed/java_init.list") != null
                            || zip.getEntry("assets/xposed_init") != null;
                }
            }
        } catch (Throwable ignored) {
            // 识别失败按非模块处理，不阻塞冻结决策
        }
        return false;
    }

    private static boolean hasMetaData(AppRecord record) {
        String prefix = record.getPackageName() + "#" + record.getUserId() + "#";
        for (var e : CACHE.entrySet())
            if (e.getKey().startsWith(prefix)) return e.getValue();
        ApplicationInfo info = fetchInfo(record);
        return info != null && info.metaData != null
                && info.metaData.containsKey("xposedmodule");
    }

    private static ApplicationInfo fetchInfo(AppRecord record) {
        try {
            Class<?> globals = CakeReflection.findClass("android.app.AppGlobals", null);
            Object service = CakeReflection.callStaticMethod(globals, "getPackageManager");
            int flags = PackageManager.GET_META_DATA
                    | PackageManager.MATCH_DIRECT_BOOT_AWARE
                    | PackageManager.MATCH_DIRECT_BOOT_UNAWARE;
            ApplicationInfo info = (ApplicationInfo) (Build.VERSION.SDK_INT <= 32
                    ? CakeReflection.callMethod(service, "getApplicationInfo",
                            new Class<?>[]{String.class, int.class, int.class},
                            record.getPackageName(), flags, record.getUserId())
                    : CakeReflection.callMethod(service, "getApplicationInfo",
                            new Class<?>[]{String.class, long.class, int.class},
                            record.getPackageName(), (long) flags, record.getUserId()));
            return info;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
