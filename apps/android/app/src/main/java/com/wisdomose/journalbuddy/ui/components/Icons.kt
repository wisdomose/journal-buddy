package com.wisdomose.journalbuddy.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as Lucide

/** The Lucide icons the frames name, from the Lucide package for Compose (com.composables:icons-lucide-android). */
object JbIcons {
    val keyRound = Lucide.drawable.lucide_ic_key_round
    val eye = Lucide.drawable.lucide_ic_eye
    val eyeOff = Lucide.drawable.lucide_ic_eye_off
    val circleAlert = Lucide.drawable.lucide_ic_circle_alert
    val timer = Lucide.drawable.lucide_ic_timer
    val wifiOff = Lucide.drawable.lucide_ic_wifi_off
    val smartphone = Lucide.drawable.lucide_ic_smartphone
    val chevronLeft = Lucide.drawable.lucide_ic_chevron_left
    val circleCheck = Lucide.drawable.lucide_ic_circle_check
    val circleX = Lucide.drawable.lucide_ic_circle_x
    val userRoundX = Lucide.drawable.lucide_ic_user_round_x
    val loaderCircle = Lucide.drawable.lucide_ic_loader_circle
    val mailOpen = Lucide.drawable.lucide_ic_mail_open
    val clockAlert = Lucide.drawable.lucide_ic_clock_alert
    val arrowRight = Lucide.drawable.lucide_ic_arrow_right
    val link2Off = Lucide.drawable.lucide_ic_link_2_off
    /** Lucide renamed "fingerprint" to "fingerprint-pattern"; the frame's icon is this one. */
    val fingerprint = Lucide.drawable.lucide_ic_fingerprint_pattern
    val shieldCheck = Lucide.drawable.lucide_ic_shield_check
    val logIn = Lucide.drawable.lucide_ic_log_in
    val cloudUpload = Lucide.drawable.lucide_ic_cloud_upload
    val plus = Lucide.drawable.lucide_ic_plus
    val logOut = Lucide.drawable.lucide_ic_log_out
}

@Composable
fun LucideIcon(@DrawableRes icon: Int, tint: Color, size: Dp = 17.dp, contentDescription: String? = null, modifier: Modifier = Modifier) {
    Icon(painterResource(icon), contentDescription, modifier.size(size), tint = tint)
}
