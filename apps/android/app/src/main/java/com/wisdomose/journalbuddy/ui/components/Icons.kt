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
    val layoutGrid = Lucide.drawable.lucide_ic_layout_grid
    val list = Lucide.drawable.lucide_ic_list
    val calendar = Lucide.drawable.lucide_ic_calendar
    val menu = Lucide.drawable.lucide_ic_menu
    val search = Lucide.drawable.lucide_ic_search
    val slidersHorizontal = Lucide.drawable.lucide_ic_sliders_horizontal
    val arrowUpRight = Lucide.drawable.lucide_ic_arrow_up_right
    val arrowDownRight = Lucide.drawable.lucide_ic_arrow_down_right
    val arrowDownLeft = Lucide.drawable.lucide_ic_arrow_down_left
    val chevronDown = Lucide.drawable.lucide_ic_chevron_down
    val chevronRight = Lucide.drawable.lucide_ic_chevron_right
    val calculator = Lucide.drawable.lucide_ic_calculator
    val listChecks = Lucide.drawable.lucide_ic_list_checks
    val images = Lucide.drawable.lucide_ic_images
    val smile = Lucide.drawable.lucide_ic_smile
    val receipt = Lucide.drawable.lucide_ic_receipt
    val check = Lucide.drawable.lucide_ic_check
    val x = Lucide.drawable.lucide_ic_x
    val wallet = Lucide.drawable.lucide_ic_wallet
    val settings2 = Lucide.drawable.lucide_ic_settings_2
    val circleSlash = Lucide.drawable.lucide_ic_circle_slash
    val ellipsis = Lucide.drawable.lucide_ic_ellipsis
    val pencil = Lucide.drawable.lucide_ic_pencil
    val trash2 = Lucide.drawable.lucide_ic_trash_2
    val folder = Lucide.drawable.lucide_ic_folder
    val folderPlus = Lucide.drawable.lucide_ic_folder_plus
    val notebookPen = Lucide.drawable.lucide_ic_notebook_pen
    val tag = Lucide.drawable.lucide_ic_tag
    val globe = Lucide.drawable.lucide_ic_globe
    val clock = Lucide.drawable.lucide_ic_clock
    val ruler = Lucide.drawable.lucide_ic_ruler
    val dollarSign = Lucide.drawable.lucide_ic_dollar_sign
    val mail = Lucide.drawable.lucide_ic_mail
    val lock = Lucide.drawable.lucide_ic_lock
    val laptop = Lucide.drawable.lucide_ic_laptop
    val cloudOff = Lucide.drawable.lucide_ic_cloud_off
    val clipboardCheck = Lucide.drawable.lucide_ic_clipboard_check
    val imagePlus = Lucide.drawable.lucide_ic_image_plus
    val copy = Lucide.drawable.lucide_ic_copy
    val chartNoAxesColumn = Lucide.drawable.lucide_ic_chart_no_axes_column
    val bookOpen = Lucide.drawable.lucide_ic_book_open
    val gitBranchPlus = Lucide.drawable.lucide_ic_git_branch_plus
    val ban = Lucide.drawable.lucide_ic_ban
    val minus = Lucide.drawable.lucide_ic_minus
    val arrowUp = Lucide.drawable.lucide_ic_arrow_up
    val arrowDown = Lucide.drawable.lucide_ic_arrow_down
    val columns3 = Lucide.drawable.lucide_ic_columns_3
    val bookmark = Lucide.drawable.lucide_ic_bookmark
    val trendingUp = Lucide.drawable.lucide_ic_trending_up
    val shield = Lucide.drawable.lucide_ic_shield
    val hourglass = Lucide.drawable.lucide_ic_hourglass
    val target = Lucide.drawable.lucide_ic_target
    val fileText = Lucide.drawable.lucide_ic_file_text
    /** Lucide renamed "file-bar-chart" (the More frame's Reports icon) to "file-chart-column-increasing". */
    val fileChart = Lucide.drawable.lucide_ic_file_chart_column_increasing
    val download = Lucide.drawable.lucide_ic_download
    val printer = Lucide.drawable.lucide_ic_printer
    val share2 = Lucide.drawable.lucide_ic_share_2
}

@Composable
fun LucideIcon(@DrawableRes icon: Int, tint: Color, size: Dp = 17.dp, contentDescription: String? = null, modifier: Modifier = Modifier) {
    Icon(painterResource(icon), contentDescription, modifier.size(size), tint = tint)
}
