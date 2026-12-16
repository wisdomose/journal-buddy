package com.wisdomose.journalbuddy.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.wisdomose.journalbuddy.links.EmailLink
import com.wisdomose.journalbuddy.links.EmailLinkKind
import com.wisdomose.journalbuddy.ui.auth.AddPasskeyScreen
import com.wisdomose.journalbuddy.ui.auth.CreateAccountScreen
import com.wisdomose.journalbuddy.ui.auth.EmailLinkScreen
import com.wisdomose.journalbuddy.ui.auth.ForgotPasswordScreen
import com.wisdomose.journalbuddy.ui.auth.ForgotSentScreen
import com.wisdomose.journalbuddy.ui.auth.SessionEndedScreen
import com.wisdomose.journalbuddy.ui.auth.SetNewPasswordScreen
import com.wisdomose.journalbuddy.ui.auth.SignInScreen
import com.wisdomose.journalbuddy.ui.auth.VerifyEmailScreen
import com.wisdomose.journalbuddy.ui.main.MainShell
import com.wisdomose.journalbuddy.ui.appContainer
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.serialization.Serializable

// Type-safe routes. Navigation looks an enum argument's class up by its fully-qualified name at
// runtime, so every enum used here must carry androidx.annotation.@Keep or the minified release
// crashes on launch (EmailLinkKind did). Strings, numbers and booleans need nothing.
@Serializable data object SignInRoute
@Serializable data object CreateAccountRoute
@Serializable data class VerifyEmailRoute(val email: String, val code: String? = null)
@Serializable data class ForgotPasswordRoute(val email: String = "")
@Serializable data class ForgotSentRoute(val email: String)
@Serializable data class SetNewPasswordRoute(val email: String, val code: String)
@Serializable data class EmailLinkRoute(val kind: EmailLinkKind, val email: String, val code: String) {
    fun toLink() = EmailLink(kind, email, code)
}
@Serializable data object AddPasskeyRoute
@Serializable data object SessionEndedRoute
@Serializable data object HomeRoute

/** Leaves the sign-in screens behind: Back from the signed-in app doesn't return to them. */
fun NavHostController.goSignedIn(offerPasskey: Boolean) {
    navigate(if (offerPasskey) AddPasskeyRoute else HomeRoute) { popUpTo(0) { inclusive = true } }
}

fun NavHostController.goSignIn() {
    navigate(SignInRoute) { popUpTo(0) { inclusive = true } }
}

@Composable
fun AppNavHost(nav: NavHostController, signedIn: Boolean) {
    val motion = rememberNavMotion(nav)
    NavHost(
        nav,
        startDestination = if (signedIn) HomeRoute else SignInRoute,
        enterTransition = motion.enter,
        exitTransition = motion.exit,
        popEnterTransition = motion.popEnter,
        popExitTransition = motion.popExit,
        predictivePopEnterTransition = motion.predictivePopEnter,
        predictivePopExitTransition = motion.predictivePopExit,
    ) {
        composable<SignInRoute> {
            SignInScreen(
                onSignedIn = nav::goSignedIn,
                onUnverified = { nav.navigate(VerifyEmailRoute(it)) },
                onForgot = { nav.navigate(ForgotPasswordRoute(it)) },
                onCreateAccount = { nav.navigate(CreateAccountRoute) },
            )
        }
        composable<CreateAccountRoute> {
            CreateAccountScreen(
                onBack = { nav.popBackStack() },
                onCreated = { nav.navigate(VerifyEmailRoute(it)) },
                onSignIn = { nav.goSignIn() },
            )
        }
        composable<VerifyEmailRoute> { entry ->
            val route = entry.toRoute<VerifyEmailRoute>()
            VerifyEmailScreen(
                email = route.email,
                prefilledCode = route.code,
                onBack = { if (!nav.popBackStack()) nav.goSignIn() },
                onChangeEmail = { nav.navigate(CreateAccountRoute) { popUpTo<SignInRoute>() } },
                onVerified = nav::goSignedIn,
            )
        }
        composable<ForgotPasswordRoute> { entry ->
            ForgotPasswordScreen(
                initialEmail = entry.toRoute<ForgotPasswordRoute>().email,
                onBack = { nav.popBackStack() },
                onSent = { nav.navigate(ForgotSentRoute(it)) },
                onSignIn = { nav.goSignIn() },
            )
        }
        composable<ForgotSentRoute> { entry ->
            val email = entry.toRoute<ForgotSentRoute>().email
            ForgotSentScreen(
                email = email,
                onBack = { nav.popBackStack() },
                onChangeEmail = { nav.popBackStack() },
                onCodeAccepted = { code -> nav.navigate(SetNewPasswordRoute(email, code)) },
            )
        }
        composable<SetNewPasswordRoute> { entry ->
            val route = entry.toRoute<SetNewPasswordRoute>()
            SetNewPasswordScreen(
                email = route.email,
                code = route.code,
                onBack = { if (!nav.popBackStack()) nav.goSignIn() },
                onDone = { nav.goSignedIn(offerPasskey = false) },
            )
        }
        composable<EmailLinkRoute> { entry ->
            val link = entry.toRoute<EmailLinkRoute>().toLink()
            EmailLinkScreen(
                link = link,
                onValid = {
                    val next: Any = when (link.kind) {
                        EmailLinkKind.Verify -> VerifyEmailRoute(link.email, link.code)
                        EmailLinkKind.Reset -> SetNewPasswordRoute(link.email, link.code)
                    }
                    nav.navigate(next) { popUpTo<EmailLinkRoute> { inclusive = true } }
                },
                onResent = {
                    val next: Any = when (link.kind) {
                        EmailLinkKind.Verify -> VerifyEmailRoute(link.email)
                        EmailLinkKind.Reset -> ForgotSentRoute(link.email)
                    }
                    nav.navigate(next) { popUpTo<EmailLinkRoute> { inclusive = true } }
                },
                onSignIn = { nav.goSignIn() },
            )
        }
        composable<AddPasskeyRoute> {
            // Opened from Account & security it returns there; offered after sign-in it is the only
            // screen, so it moves on to the app.
            AddPasskeyScreen(onFinished = { if (!nav.popBackStack()) nav.navigate(HomeRoute) { popUpTo(0) { inclusive = true } } })
        }
        composable<SessionEndedRoute> {
            val dao = appContainer().database.dao()
            val unsynced by remember(dao) { dao.unsyncedTradeCount() }.collectAsState(0)
            SessionEndedScreen(
                unsyncedTrades = unsynced,
                onSignedIn = { nav.goSignedIn(offerPasskey = false) },
                onUseEmail = { nav.goSignIn() },
            )
        }
        composable<HomeRoute> {
            MainShell(
                onSignedOut = { nav.goSignIn() },
                onAddPasskey = { nav.navigate(AddPasskeyRoute) },
            )
        }
    }
}
