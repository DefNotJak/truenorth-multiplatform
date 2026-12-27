package com.truenorth.citizenshiptest.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.truenorth.citizenshiptest.data.AuthRepository
import com.truenorth.citizenshiptest.data.db.TestAttemptDao
import com.truenorth.citizenshiptest.data.isAccountOwnerKey
import dev.gitlive.firebase.FirebaseNetworkException
import kotlinx.coroutines.CancellationException

private enum class GuestStartState { LOADING, OFFLINE, FAILED, SESSION_LOST, SIGN_IN }

/**
 * Shown only while nobody is signed in, not even as a guest: the first launch,
 * and the moment after signing out or erasing data. It starts a guest and gets
 * out of the way, so normally it is a spinner nobody notices.
 */
@Composable
fun GuestStartScreen(authRepository: AuthRepository, dao: TestAttemptDao) {
    var state by remember { mutableStateOf(GuestStartState.LOADING) }
    var attempt by remember { mutableIntStateOf(0) }
    var skipSessionCheck by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(attempt) {
        state = GuestStartState.LOADING
        if (authRepository.awaitRestoredUser() != null) return@LaunchedEffect
        // Someone had an account here and did not sign out. Starting a guest
        // now would wipe their history, so give them the chance to come back.
        val sessionWasLost = !skipSessionCheck && !authRepository.leftOnPurpose &&
            isAccountOwnerKey(dao.getOwnerUid())
        if (sessionWasLost) {
            state = GuestStartState.SESSION_LOST
            return@LaunchedEffect
        }
        try {
            authRepository.startAsGuest()
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseNetworkException) {
            state = GuestStartState.OFFLINE
        } catch (e: Exception) {
            state = GuestStartState.FAILED
        }
    }

    when (state) {
        GuestStartState.LOADING -> Scaffold { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
            }
        }
        GuestStartState.OFFLINE -> GuestStartProblem(
            message = "Connect to the internet to get started",
            onTryAgain = { attempt++ },
            onSignIn = null
        )
        // Not a network problem, so trying again may not help. Signing in uses a
        // different path and might.
        GuestStartState.FAILED -> GuestStartProblem(
            message = "Something went wrong. Please try again.",
            onTryAgain = { attempt++ },
            onSignIn = { state = GuestStartState.SIGN_IN }
        )
        GuestStartState.SESSION_LOST -> AuthScreen(
            authRepository = authRepository,
            message = "You've been signed out. Sign in again to get back to your progress.",
            closeLabel = "Continue without an account",
            onClose = {
                skipSessionCheck = true
                attempt++
            }
        )
        GuestStartState.SIGN_IN -> AuthScreen(
            authRepository = authRepository,
            closeLabel = "Back",
            onClose = { attempt++ }
        )
    }
}

@Composable
private fun GuestStartProblem(
    message: String,
    onTryAgain: () -> Unit,
    onSignIn: (() -> Unit)?
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "TrueNorth",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(onClick = onTryAgain, modifier = Modifier.fillMaxWidth()) {
                Text("Try again")
            }
            if (onSignIn != null) {
                TextButton(onClick = onSignIn) {
                    Text("Sign in instead")
                }
            }
        }
    }
}
