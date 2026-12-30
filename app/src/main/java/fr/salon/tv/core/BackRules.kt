package fr.salon.tv.core

enum class BackAction { HIDE_POINTER, EXIT_FULLSCREEN, CLOSE_BAR, PAGE_BACK, GO_HOME, LEAVE_APP }

/** Back always goes one step outwards, so nobody gets stuck. */
object BackRules {
    fun next(
        onHome: Boolean,
        fullscreen: Boolean,
        pointerInVideo: Boolean,
        barOpen: Boolean,
        canGoBack: Boolean,
    ): BackAction = when {
        onHome -> BackAction.LEAVE_APP
        fullscreen && pointerInVideo -> BackAction.HIDE_POINTER
        fullscreen -> BackAction.EXIT_FULLSCREEN
        barOpen -> BackAction.CLOSE_BAR
        canGoBack -> BackAction.PAGE_BACK
        else -> BackAction.GO_HOME
    }
}
