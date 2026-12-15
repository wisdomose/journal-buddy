package com.wisdomose.journalbuddy.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.JournalBuddyApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as JournalBuddyApp).container

/** A ViewModel built from the app container. */
@Composable
inline fun <reified VM : ViewModel> containerViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = appContainer()
    return viewModel(key = key, factory = viewModelFactory { initializer { create(container) } })
}

/** Seconds left until [untilMillis], once a second, ending at 0. */
fun secondsUntil(untilMillis: Long): Flow<Int> = flow {
    while (true) {
        val left = ((untilMillis - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)
        emit(left)
        if (left == 0) break
        delay(1000)
    }
}
