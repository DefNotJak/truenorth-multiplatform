package com.truenorth.citizenshiptest.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavType
import androidx.savedstate.read
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.truenorth.citizenshiptest.data.AppUser
import com.truenorth.citizenshiptest.data.AuthRepository
import com.truenorth.citizenshiptest.data.BillingProducts
import com.truenorth.citizenshiptest.data.BillingRepository
import com.truenorth.citizenshiptest.data.Category
import com.truenorth.citizenshiptest.data.CompletedPurchase
import com.truenorth.citizenshiptest.data.FavoriteQuestionsRepository
import com.truenorth.citizenshiptest.data.FlashcardReviewRepository
import com.truenorth.citizenshiptest.data.PendingPurchaseAction
import com.truenorth.citizenshiptest.data.PlanTapAction
import com.truenorth.citizenshiptest.data.ProductPrice
import com.truenorth.citizenshiptest.data.PurchaseUpdate
import com.truenorth.citizenshiptest.data.QuestionReportRepository
import com.truenorth.citizenshiptest.data.TestHistorySyncRepository
import com.truenorth.citizenshiptest.data.TestResultsRepository
import com.truenorth.citizenshiptest.data.ThemeMode
import com.truenorth.citizenshiptest.data.UsageRepository
import com.truenorth.citizenshiptest.data.UsageState
import com.truenorth.citizenshiptest.data.HomeStats
import com.truenorth.citizenshiptest.data.actionForPendingPurchase
import com.truenorth.citizenshiptest.data.actionForPlanTap
import com.truenorth.citizenshiptest.data.rememberPracticeTestPreferencesRepository
import com.truenorth.citizenshiptest.data.rememberReviewPromptRepository
import com.truenorth.citizenshiptest.ui.screens.AlreadyHasPassDialog
import com.truenorth.citizenshiptest.ui.screens.AuthScreen
import com.truenorth.citizenshiptest.ui.screens.FavoriteQuestionsScreen
import com.truenorth.citizenshiptest.ui.screens.FlashcardDeckScreen
import com.truenorth.citizenshiptest.ui.screens.HomeScreen
import com.truenorth.citizenshiptest.ui.screens.InfoScreen
import com.truenorth.citizenshiptest.ui.screens.PURCHASE_SIGN_IN_MESSAGE
import com.truenorth.citizenshiptest.ui.screens.PaywallScreen
import com.truenorth.citizenshiptest.ui.screens.PracticeTestConfig
import com.truenorth.citizenshiptest.ui.screens.PracticeTestScreen
import com.truenorth.citizenshiptest.ui.screens.PracticeTestSetupScreen
import com.truenorth.citizenshiptest.ui.screens.ProgressScreen
import com.truenorth.citizenshiptest.ui.screens.SettingsScreen
import com.truenorth.citizenshiptest.ui.screens.StudyScreen
import kotlinx.coroutines.launch

private const val SMART_REVIEW_MAX_QUESTIONS = 30

@Composable
fun AppNavHost(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    user: AppUser,
    authRepository: AuthRepository,
    repository: TestResultsRepository,
    billingRepository: BillingRepository,
    pendingPurchaseProductId: String?,
    onPendingPurchaseChange: (String?) -> Unit
) {
    val userId = user.uid
    val navController = rememberNavController()
    val usageRepository = remember(userId) { UsageRepository(userId) }
    val favoritesRepository = remember(userId) { FavoriteQuestionsRepository(userId) }
    val reviewRepository = remember(userId) { FlashcardReviewRepository(userId) }
    val reportRepository = remember(userId) { QuestionReportRepository(userId) }
    // Shares the DAO with `repository`, so both see the same local rows.
    // Rebuilt when a guest gets an account, so the local history is recorded as
    // belonging to an account from then on.
    val historySyncRepository = remember(userId, user.isGuest) {
        TestHistorySyncRepository(userId, user.isGuest, repository.dao)
    }
    val practiceTestPreferences = rememberPracticeTestPreferencesRepository()
    val savedPracticeConfig by practiceTestPreferences.config.collectAsState(initial = PracticeTestConfig())
    val reviewPromptRepository = rememberReviewPromptRepository()
    val scope = rememberCoroutineScope()
    val usageState by usageRepository.usageState.collectAsState(
        initial = UsageState(freeTestsUsedToday = 0, freeTestDate = null, subscriptionExpiresAtMillis = null)
    )

    // Read inside long-running collectors, which would otherwise keep the value
    // from when they started.
    val isGuest by rememberUpdatedState(user.isGuest)
    var productPrices by remember { mutableStateOf<Map<String, ProductPrice>>(emptyMap()) }

    // Grants entitlement for every purchase reported as complete, then consumes/
    // finishes it so the same one-time product can be bought again once the
    // time-limited pass expires. Only pops the Paywall if the user is actually on
    // it - a Success here can also come from startup/resume reconciliation while
    // the user is anywhere else in the app.
    //
    // Does nothing for a guest. The purchase stays unconsumed, so the store keeps
    // offering it, and it is granted once they sign in. Granting it here would
    // tie a paid pass to a user who disappears with the phone.
    suspend fun handlePurchases(purchases: List<CompletedPurchase>) {
        if (isGuest) return
        var grantedAny = false
        for (purchase in purchases) {
            val durationMillis = BillingProducts.DURATIONS_MILLIS[purchase.productId] ?: continue
            try {
                usageRepository.grantPass(purchase.purchaseToken, durationMillis)
                billingRepository.consumePurchase(purchase)
                grantedAny = true
            } catch (e: Exception) {
                // Leave unconsumed - the next reconciliation pass (resume/cold
                // start) will retry.
            }
        }
        if (grantedAny && navController.currentDestination?.route == Routes.PAYWALL) {
            navController.popBackStack()
        }
    }

    LaunchedEffect(Unit) {
        billingRepository.connect()
        productPrices = billingRepository.queryProductPrices()
        handlePurchases(billingRepository.queryExistingPurchases())
        billingRepository.purchaseUpdates.collect { update ->
            when (update) {
                is PurchaseUpdate.Success -> handlePurchases(update.purchases)
                is PurchaseUpdate.UserCancelled -> Unit
                is PurchaseUpdate.Error -> Unit
            }
        }
    }

    // A purchase can complete outside the live process (e.g. the user backgrounds
    // the app during the store's own purchase UI), so reconcile again on every
    // resume, not just once at cold start. Also when a guest signs in, for a
    // purchase that was waiting for exactly that.
    LifecycleResumeEffect(user.isGuest) {
        scope.launch {
            billingRepository.connect()
            handlePurchases(billingRepository.queryExistingPurchases())

            // Re-query prices, because the cold-start fetch above is otherwise
            // the only one for the life of the process. A first fetch that
            // fails on a dead network, or returns the wrong storefront's
            // prices, would then be displayed until the app is killed. The
            // storefront can also genuinely change under us when someone
            // switches their App Store region, and that happens while we are
            // backgrounded.
            //
            // Overwrite only on a non-empty result: queryProductPrices()
            // returns an empty map on failure, and replacing good prices with
            // nothing would turn a transient network blip into a paywall with
            // no prices on it.
            val refreshed = billingRepository.queryProductPrices()
            if (refreshed.isNotEmpty()) productPrices = refreshed
        }
        // Catches anything a process kill or a dead network left behind. A test
        // finished in aeroplane mode uploads here rather than being lost.
        scope.launch {
            try {
                historySyncRepository.uploadPending()
                historySyncRepository.syncMissedQuestionIds()
            } catch (e: Exception) {
                // Retried on the next resume.
            }
        }
        onPauseOrDispose { }
    }

    // Test history lives in Room, which is per-device, so a new phone starts
    // empty until this runs. Keyed on the repository rather than guarded by a
    // flag: LaunchedEffect already runs once per key, and there is one of these
    // per user, since a different account needs a different sync.
    //
    // Swallowed on purpose. Sync is a convenience layered over local storage
    // that has already succeeded, and the app has to work offline and on a
    // first launch before the Firestore rules have ever been exercised. Local
    // rows stay unsynced and the next resume retries them.
    LaunchedEffect(historySyncRepository) {
        try {
            historySyncRepository.syncForSignedInUser()
        } catch (e: Exception) {
            // Retried on resume.
        }
    }

    // Anything that opens the paywall afresh drops a purchase left over from a
    // sign-in the user backed out of. Without this, signing in later for some
    // other reason would throw a store sheet at them.
    val openPaywall: () -> Unit = {
        onPendingPurchaseChange(null)
        navController.navigate(Routes.PAYWALL)
    }
    val openSignIn: () -> Unit = {
        onPendingPurchaseChange(null)
        navController.navigate(Routes.SIGN_IN)
    }
    val onSelectPlan: (String) -> Unit = { productId ->
        when (actionForPlanTap(isGuest)) {
            PlanTapAction.SIGN_IN_FIRST -> {
                onPendingPurchaseChange(productId)
                navController.navigate(Routes.SIGN_IN)
            }
            PlanTapAction.OPEN_STORE -> billingRepository.launchPurchase(productId)
        }
    }

    // The guest on the sign-in screen just got an account and kept their uid, so
    // this tree is still here and only has to step back to where they came from.
    LaunchedEffect(user.isGuest) {
        if (!user.isGuest && navController.currentDestination?.route == Routes.SIGN_IN) {
            navController.popBackStack()
        }
    }

    val homeStats by repository.observeHomeStats()
        .collectAsState(initial = HomeStats(testsTaken = 0, averageScorePercent = null, accuracyPercent = null))
    val missedQuestionIds by repository.observeMissedQuestionIds().collectAsState(initial = emptySet())
    val favoriteQuestionIds by favoritesRepository.favoriteQuestionIds.collectAsState(initial = emptySet())
    val reviewedQuestionIds by reviewRepository.reviewedQuestionIds.collectAsState(initial = emptySet())
    val onCardViewed: (Int) -> Unit = { questionId ->
        if (questionId !in reviewedQuestionIds) {
            scope.launch { reviewRepository.markReviewed(questionId) }
        }
    }
    val onToggleFavorite: (Int) -> Unit = { questionId ->
        if (usageState.hasActiveSubscription) {
            scope.launch { favoritesRepository.setFavorite(questionId, questionId !in favoriteQuestionIds) }
        } else {
            openPaywall()
        }
    }
    val onSetTestDate: (Long?) -> Unit = { millis -> scope.launch { usageRepository.setTestDate(millis) } }
    val onOnboardingCompleted: () -> Unit = { scope.launch { usageRepository.markOnboardingCompleted() } }
    val reportedQuestionIds by reportRepository.reportedQuestionIds.collectAsState(initial = emptySet())
    val onReportQuestion: (Int, String, String) -> Unit = { questionId, reason, note ->
        scope.launch {
            // A failed write here (permissions, network) shouldn't crash the app over
            // a best-effort content-QA signal - the user already sees "Reported" as
            // soon as they submit, so there's no in-app feedback loop to update either.
            try {
                reportRepository.submitReport(questionId, reason, note)
            } catch (e: Exception) {
                // Swallow - reporting a question is non-critical.
            }
        }
    }
    var pendingTestConfig by remember { mutableStateOf(PracticeTestConfig()) }
    val onUpgradeClick: () -> Unit = openPaywall
    val onStartPracticeTest: () -> Unit = {
        if (usageState.hasFreeTestsRemaining) {
            pendingTestConfig = savedPracticeConfig
            navController.navigate(Routes.PRACTICE_TEST)
        } else {
            openPaywall()
        }
    }
    val onCustomizePracticeTest: () -> Unit = {
        if (usageState.hasFreeTestsRemaining) {
            navController.navigate(Routes.PRACTICE_TEST_SETUP)
        } else {
            openPaywall()
        }
    }
    val onStartSmartReview: () -> Unit = {
        if (!usageState.hasActiveSubscription) {
            openPaywall()
        } else if (missedQuestionIds.isNotEmpty()) {
            pendingTestConfig = PracticeTestConfig(
                questionCount = minOf(SMART_REVIEW_MAX_QUESTIONS, missedQuestionIds.size),
                restrictToIds = missedQuestionIds
            )
            navController.navigate(Routes.PRACTICE_TEST)
        }
        // Subscribed with 0 missed questions: no-op, the Home card already reads
        // "You're all caught up" so there's nothing useful to launch into.
    }

    // They signed in to an account that already existed, which has its own uid, so
    // this tree is brand new and sits on Home. Take them back to their purchase.
    // Effects run once composition is done, so NavHost has set its graph by then.
    LaunchedEffect(Unit) {
        val onHome = navController.currentDestination?.route == Routes.HOME
        if (pendingPurchaseProductId != null && !user.isGuest && onHome) {
            navController.navigate(Routes.PAYWALL)
        }
    }

    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            val homeStats by repository.observeHomeStats()
                .collectAsState(initial = HomeStats(testsTaken = 0, averageScorePercent = null, accuracyPercent = null))
            HomeScreen(
                stats = homeStats,
                testDateMillis = usageState.testDateMillis,
                onboardingCompleted = usageState.onboardingCompleted,
                privacyConsentGiven = usageState.privacyConsentGiven,
                isDataLoaded = usageState.isLoaded,
                hasActiveSubscription = usageState.hasActiveSubscription,
                missedQuestionCount = missedQuestionIds.size,
                isGuest = user.isGuest,
                onSignIn = openSignIn,
                onSetTestDate = { millis -> onSetTestDate(millis) },
                onOnboardingCompleted = onOnboardingCompleted,
                onPrivacyConsentGiven = { scope.launch { usageRepository.markPrivacyConsentGiven() } },
                onUpgradeClick = onUpgradeClick,
                onStartPracticeTest = onStartPracticeTest,
                onCustomizePracticeTest = onCustomizePracticeTest,
                onNavigate = { route ->
                    val needsPaywall = route == Routes.FAVORITE_QUESTIONS && !usageState.hasActiveSubscription
                    when {
                        route == Routes.SMART_REVIEW -> onStartSmartReview()
                        needsPaywall -> openPaywall()
                        else -> navController.navigate(route)
                    }
                }
            )
        }
        composable(Routes.PRACTICE_TEST_SETUP) {
            PracticeTestSetupScreen(
                initialConfig = savedPracticeConfig,
                onStart = { config ->
                    pendingTestConfig = config
                    scope.launch { practiceTestPreferences.saveConfig(config) }
                    navController.navigate(Routes.PRACTICE_TEST)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.PRACTICE_TEST) {
            PracticeTestScreen(
                config = pendingTestConfig,
                favoriteQuestionIds = favoriteQuestionIds,
                onToggleFavorite = onToggleFavorite,
                reportedQuestionIds = reportedQuestionIds,
                onReportQuestion = onReportQuestion,
                hasActiveSubscription = usageState.hasActiveSubscription,
                onUpgradeClick = onUpgradeClick,
                onBack = { navController.popBackStack() },
                onTestSaved = { correctCount, total, categoryTallies, questionResults ->
                    // Captured before the save below, not read after it - the Flow
                    // backing homeStats can reactively update fast enough that reading
                    // it post-save sometimes already reflects *this* attempt, not
                    // just prior ones, which would let the review ask fire on the
                    // very first test instead of the second.
                    val testsTakenBeforeThisOne = homeStats.testsTaken
                    scope.launch {
                        repository.saveAttempt(correctCount, total, categoryTallies)
                        repository.recordQuestionResults(questionResults)
                        // Counting needs the server, so offline this throws. The
                        // test itself is saved by now, and losing count of one
                        // free test is better than crashing on the results.
                        try {
                            usageRepository.incrementFreeTestsUsed()
                        } catch (e: Exception) {
                            // Not counted.
                        }
                        // Ask at a deliberately good moment - a pass, not the very
                        // first test - rather than on every completion.
                        val passed = total > 0 && (correctCount * 100 / total) >= 75
                        if (passed && testsTakenBeforeThisOne >= 1 && !reviewPromptRepository.hasRequestedReview()) {
                            reviewPromptRepository.markReviewRequested()
                            reviewPromptRepository.requestReviewFlow()
                        }
                        // Last, so a sync problem cannot delay the local save,
                        // the free-test counter or the review prompt. Reads the
                        // missed set back out of Room rather than from the
                        // collected state, which may not have recomposed yet.
                        try {
                            historySyncRepository.uploadPending()
                            historySyncRepository.syncMissedQuestionIds()
                        } catch (e: Exception) {
                            // Retried on the next resume.
                        }
                    }
                }
            )
        }
        composable(Routes.STUDY) {
            val categoryBreakdown by repository.observeCategoryBreakdown().collectAsState(initial = emptyList())
            StudyScreen(
                reviewedQuestionIds = reviewedQuestionIds,
                categoryBreakdown = categoryBreakdown,
                onCategoryClick = { category -> navController.navigate(Routes.flashcardDeck(category)) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(
            route = Routes.FLASHCARD_DECK,
            arguments = listOf(navArgument("categoryName") { type = NavType.StringType })
        ) { backStackEntry ->
            val categoryName = backStackEntry.arguments?.read { getStringOrNull("categoryName") }
            val category = Category.entries.first { it.name == categoryName }
            FlashcardDeckScreen(
                category = category,
                favoriteQuestionIds = favoriteQuestionIds,
                onToggleFavorite = onToggleFavorite,
                reportedQuestionIds = reportedQuestionIds,
                onReportQuestion = onReportQuestion,
                onCardViewed = onCardViewed,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.FAVORITE_QUESTIONS) {
            FavoriteQuestionsScreen(
                favoriteQuestionIds = favoriteQuestionIds,
                onToggleFavorite = onToggleFavorite,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.PROGRESS) {
            val homeStats by repository.observeHomeStats()
                .collectAsState(initial = HomeStats(testsTaken = 0, averageScorePercent = null, accuracyPercent = null))
            val categoryBreakdown by repository.observeCategoryBreakdown().collectAsState(initial = emptyList())
            val scoreHistory by repository.observeScoreHistory().collectAsState(initial = emptyList())
            ProgressScreen(
                stats = homeStats,
                categoryBreakdown = categoryBreakdown,
                scoreHistory = scoreHistory,
                onCategoryClick = { category -> navController.navigate(Routes.flashcardDeck(category)) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.INFO) {
            InfoScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onBack = { navController.popBackStack() },
                onUpgradeClick = onUpgradeClick,
                isGuest = user.isGuest,
                userEmail = user.email,
                isEmailVerified = user.isEmailVerified,
                onSignInClick = openSignIn,
                onSignOut = { force ->
                    // The next guest's claim wipes this account's local history,
                    // so make sure the cloud has all of it first.
                    val safeToLeave = force || historySyncRepository.uploadBeforeSignOut()
                    if (safeToLeave) authRepository.signOut()
                    safeToLeave
                },
                usageState = usageState,
                onSetTestDate = onSetTestDate,
                onDeleteAccount = {
                    // Before deleteUserData and while still signed in: Firestore
                    // does not cascade, so deleting the user document would
                    // orphan the attempts subcollection with nothing above it to
                    // show that it is still there.
                    historySyncRepository.deleteAllCloudHistory()
                    usageRepository.deleteUserData()
                    repository.clearAllData()
                    authRepository.deleteAccount()
                },
                onReauthenticate = { password -> authRepository.reauthenticate(password) },
                onResendVerificationEmail = { authRepository.sendEmailVerification() },
                onRefreshVerificationStatus = { authRepository.reloadCurrentUser() }
            )
        }
        composable(Routes.PAYWALL) {
            var notice by remember { mutableStateOf<String?>(null) }
            var showAlreadyHasPass by remember { mutableStateOf(false) }

            // Carries on with the purchase that sent them to sign in. Here rather
            // than at the top level so it only ever runs with the paywall on
            // screen, whichever of the two routes above led back to it.
            LaunchedEffect(pendingPurchaseProductId, user.isGuest, productPrices.isNotEmpty()) {
                val productId = pendingPurchaseProductId ?: return@LaunchedEffect
                val action = actionForPendingPurchase(
                    isGuest = user.isGuest,
                    pricesLoaded = productPrices.isNotEmpty(),
                    accountHasPass = {
                        // One bought earlier may still be waiting to be granted.
                        handlePurchases(billingRepository.queryExistingPurchases())
                        usageRepository.hasActivePassOnServer()
                    }
                )
                when (action) {
                    PendingPurchaseAction.WAIT -> return@LaunchedEffect
                    PendingPurchaseAction.OPEN_STORE -> billingRepository.launchPurchase(productId)
                    PendingPurchaseAction.ALREADY_HAS_PASS -> showAlreadyHasPass = true
                    PendingPurchaseAction.ASK_TO_TAP_AGAIN ->
                        notice = "You're signed in. Choose your pass again to continue."
                }
                onPendingPurchaseChange(null)
            }

            PaywallScreen(
                productPrices = productPrices,
                freeTestsRemaining = usageState.freeTestsRemainingToday,
                isGuest = user.isGuest,
                notice = notice,
                onSelectPlan = onSelectPlan,
                onClose = { navController.popBackStack() }
            )
            if (showAlreadyHasPass) {
                AlreadyHasPassDialog(onDismiss = {
                    showAlreadyHasPass = false
                    navController.popBackStack()
                })
            }
        }
        composable(Routes.SIGN_IN) {
            val isForPurchase = pendingPurchaseProductId != null
            AuthScreen(
                authRepository = authRepository,
                message = PURCHASE_SIGN_IN_MESSAGE.takeIf { isForPurchase },
                // Someone buying as a guest most likely has no account yet.
                // Someone coming from Settings or onboarding most likely does.
                startWithSignUp = isForPurchase,
                onClose = { navController.popBackStack() }
            )
        }
    }
}
