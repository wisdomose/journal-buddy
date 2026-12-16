package com.wisdomose.journalbuddy.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavHostController
import com.wisdomose.journalbuddy.ui.theme.JbMotion

private typealias Enter = AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition
private typealias Exit = AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition

/**
 * The NavHost's transitions (see [JbMotion]). Navigation Compose's own default is a 700ms cross-fade
 * forward and back, and a fade plus a shrink to 70% for the back gesture.
 *
 * - Forward: Material shared axis. `SlideDirection.Start`/`End` follow the layout direction, so in a
 *   right-to-left language the new screen comes from the left.
 * - Back, whether a button, a back press or the gesture: the same, reversed. Navigation seeks the
 *   predictive-back transitions by the gesture's progress, so they are the pop ones: the screen follows
 *   the finger with the motion a tap would have played, and a cancelled gesture plays it backwards.
 * - A navigation that leaves nothing behind the new screen (signing in or out, Session ended) is not a
 *   step forward, so it fades through instead of sliding. `popUpTo` navigations count as forward in
 *   Navigation, which is why this is decided by what is left on the stack, not by the call.
 * - Switching tabs in the signed-in app (one tab's first screen to another's) fades through as well, both
 *   ways: tabs sit side by side, not one after another.
 */
internal class NavMotion(
    private val nav: NavHostController,
    private val slidePx: Int,
    /** A tab's first screen. Moving between two of them is a switch, not a step, so it fades through. */
    private val isTabRoot: (NavDestination) -> Boolean = { false },
) {
    private val slide = tween<IntOffset>(JbMotion.SCREEN_MILLIS, easing = JbMotion.Standard)

    /** Nothing behind the screen being shown: a switch of the whole stack, not a push. */
    private fun replacesStack() = nav.previousBackStackEntry == null

    private fun AnimatedContentTransitionScope<NavBackStackEntry>.switchesTab() =
        isTabRoot(initialState.destination) && isTabRoot(targetState.destination)

    // The offset given is a full-width slide in the right direction; keep its sign, not its size.
    private fun short(fullSlide: Int) = if (fullSlide < 0) -slidePx else slidePx

    private fun AnimatedContentTransitionScope<NavBackStackEntry>.slideIn(towards: SlideDirection) =
        slideIntoContainer(towards, slide, ::short) + JbMotion.fadeThroughIn

    private fun AnimatedContentTransitionScope<NavBackStackEntry>.slideOut(towards: SlideDirection) =
        slideOutOfContainer(towards, slide, ::short) + JbMotion.fadeThroughOut

    val enter: Enter = { if (replacesStack() || switchesTab()) JbMotion.fadeThroughIn else slideIn(SlideDirection.Start) }
    val exit: Exit = { if (replacesStack() || switchesTab()) JbMotion.fadeThroughOut else slideOut(SlideDirection.Start) }
    val popEnter: Enter = { if (switchesTab()) JbMotion.fadeThroughIn else slideIn(SlideDirection.End) }
    val popExit: Exit = { if (switchesTab()) JbMotion.fadeThroughOut else slideOut(SlideDirection.End) }
    val predictivePopEnter: AnimatedContentTransitionScope<NavBackStackEntry>.(swipeEdge: Int) -> EnterTransition =
        { popEnter() }
    val predictivePopExit: AnimatedContentTransitionScope<NavBackStackEntry>.(swipeEdge: Int) -> ExitTransition =
        { popExit() }
}

@Composable
internal fun rememberNavMotion(nav: NavHostController, isTabRoot: (NavDestination) -> Boolean = { false }): NavMotion {
    val density = LocalDensity.current
    return remember(nav, density) { NavMotion(nav, with(density) { JbMotion.SLIDE_DISTANCE.roundToPx() }, isTabRoot) }
}
