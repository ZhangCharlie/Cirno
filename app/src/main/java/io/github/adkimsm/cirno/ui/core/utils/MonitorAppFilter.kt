package io.github.adkimsm.cirno.ui.core.utils

/**
 * 运行列表可见性：用户应用正常显示；系统应用默认不冻结、不进运行列表，
 * 仅当其黑名单开关开启（解除不冻结限制）时才显示。
 * 无 ApplicationInfo 的条目 systemApp 为 false，按用户应用保留，避免误藏。
 */
object MonitorAppFilter {
    @JvmStatic
    fun shouldShow(systemApp: Boolean, blackApp: Boolean): Boolean = !systemApp || blackApp
}
