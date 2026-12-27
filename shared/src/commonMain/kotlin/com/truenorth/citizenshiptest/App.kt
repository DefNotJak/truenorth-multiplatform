package com.truenorth.citizenshiptest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.truenorth.citizenshiptest.data.AuthRepository
import com.truenorth.citizenshiptest.data.ThemeMode
import com.truenorth.citizenshiptest.data.rememberBillingRepository
import com.truenorth.citizenshiptest.data.rememberTestResultsRepository
import com.truenorth.citizenshiptest.data.rememberThemePreferencesRepository
import com.truenorth.citizenshiptest.navigation.AppNavHost
import com.truenorth.citizenshiptest.ui.screens.GuestStartScreen
import com.truenorth.citizenshiptest.ui.theme.TrueNorthTheme
import kotlinx.coroutines.launch

@Composable
fun App() {
    val themePreferences = rememberThemePreferencesRepository()
    val authRepository = remember { AuthRepository() }
    val testResultsRepository = rememberTestResultsRepository()
    val billingRepository = rememberBillingRepository()
    val scope = rememberCoroutineScope()
    val themeMode by themePreferences.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
    val currentUser by authRepository.currentUser.collectAsState(initial = authRepository.currentUserSnapshot)
    // The pass a guest tapped before being asked to sign in. Lives out here
    // because signing in to an existing account changes the uid and rebuilds
    // everything below, and the purchase has to survive that.
    var pendingPurchaseProductId by rememberSaveable { mutableStateOf<String?>(null) }

    TrueNorthTheme(themeMode = themeMode) {
        val user = currentUser
        if (user == null) {
            GuestStartScreen(authRepository = authRepository, dao = testResultsRepository.dao)
        } else {
            // A different uid gets a completely fresh screen tree. Reusing the
            // old one would leave callbacks around that still write to the
            // previous user's document.
            key(user.uid) {
                AppNavHost(
                    themeMode = themeMode,
                    onThemeModeChange = { mode -> scope.launch { themePreferences.setThemeMode(mode) } },
                    user = user,
                    authRepository = authRepository,
                    repository = testResultsRepository,
                    billingRepository = billingRepository,
                    pendingPurchaseProductId = pendingPurchaseProductId,
                    onPendingPurchaseChange = { pendingPurchaseProductId = it }
                )
            }
        }
    }
}
