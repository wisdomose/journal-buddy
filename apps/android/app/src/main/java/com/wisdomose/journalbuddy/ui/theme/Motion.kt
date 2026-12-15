package com.wisdomose.journalbuddy.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp

/**
 * Every animation in the app, from Material 3's motion tokens, so a screen change and a banner move
 * the same way everywhere. Three kinds, and nothing else:
 *
 * - **Shared axis** (moving forward and back in the stack; `NavMotion` in ui/navigation): the
 *   incoming screen slides [SLIDE_DISTANCE] in from the end edge while the outgoing one slides the
 *   same distance toward the start; reversed going back. The fades inside it are the fade-through's.
 * - **Fade through** ([fadeThrough]): the old content fades out over the first 35%, then the new
 *   fades in. For anything that replaces a whole screen without being a step forward: signing in or
 *   out, Session ended, a link check turning into its result, a form turning into "done".
 * - **Reveal** ([revealIn], [revealOut]): a banner or an error line opening and closing in place.
 *
 * The durations are scaled by the system animator duration scale, which Compose reads itself; with
 * "Remove animations" on, each one jumps to its end.
 */
object JbMotion {
    /** Material 3 "standard" easing, cubic-bezier(0.2, 0, 0, 1): quick to start, long settle. */
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Material 3 duration medium2: a whole screen changing. */
    const val SCREEN_MILLIS = 300

    /** The outgoing content is gone by 35% of [SCREEN_MILLIS]; the incoming fades in over the rest. */
    const val FADE_OUT_MILLIS = 105
    const val FADE_IN_MILLIS = SCREEN_MILLIS - FADE_OUT_MILLIS

    /** Material shared-axis slide distance: a nudge that shows direction, not a full-width slide. */
    val SLIDE_DISTANCE = 30.dp

    /** Material 3 duration short4: something small opening within a screen. */
    const val REVEAL_MILLIS = 200

    val fadeThroughIn: EnterTransition =
        fadeIn(tween(FADE_IN_MILLIS, delayMillis = FADE_OUT_MILLIS, easing = Standard))
    val fadeThroughOut: ExitTransition = fadeOut(tween(FADE_OUT_MILLIS, easing = Standard))

    /** For an `AnimatedContent` whose whole content is replaced. */
    fun fadeThrough(): ContentTransform = fadeThroughIn togetherWith fadeThroughOut

    val revealIn: EnterTransition =
        fadeIn(tween(REVEAL_MILLIS, easing = Standard)) +
            expandVertically(tween(REVEAL_MILLIS, easing = Standard), expandFrom = Alignment.Top)
    val revealOut: ExitTransition =
        fadeOut(tween(REVEAL_MILLIS, easing = Standard)) +
            shrinkVertically(tween(REVEAL_MILLIS, easing = Standard), shrinkTowards = Alignment.Top)
}
