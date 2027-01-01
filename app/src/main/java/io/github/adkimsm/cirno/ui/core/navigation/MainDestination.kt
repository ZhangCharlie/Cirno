package io.github.adkimsm.cirno.ui.core.navigation

enum class MainTab {
    Info,
    Apps,
    Monitor,
    Settings,
    ;

    companion object {
        fun forActive(active: Boolean): List<MainTab> =
            if (active) listOf(Info, Monitor, Apps, Settings)
            else listOf(Info, Settings)
    }
}
