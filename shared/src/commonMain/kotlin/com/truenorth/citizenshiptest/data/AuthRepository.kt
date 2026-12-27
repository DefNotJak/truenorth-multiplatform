package com.truenorth.citizenshiptest.data

import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.auth.AuthCredential
import dev.gitlive.firebase.auth.EmailAuthProvider
import dev.gitlive.firebase.auth.FirebaseAuthInvalidCredentialsException
import dev.gitlive.firebase.auth.FirebaseAuthRecentLoginRequiredException
import dev.gitlive.firebase.auth.FirebaseAuthUserCollisionException
import dev.gitlive.firebase.auth.FirebaseUser
import dev.gitlive.firebase.auth.GoogleAuthProvider
import dev.gitlive.firebase.auth.OAuthProvider
import dev.gitlive.firebase.auth.auth
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

// Both of these prove the address belongs to the user before we ever see it.
private val PROVIDERS_THAT_VERIFY_EMAIL = setOf("google.com", "apple.com")

/**
 * Who is using the app, and how a guest becomes an account.
 *
 * Everyone has a Firebase user. Someone who has not signed in has an anonymous
 * one, called a guest everywhere in this codebase. Signing in links the
 * credential to that same user where possible, so the uid and everything
 * stored under it stay put.
 */
class AuthRepository {
    private val auth = Firebase.auth

    /**
     * Bumped after changes Firebase does not announce. Its auth state listener
     * fires on sign-in and sign-out only. Linking a guest to an account keeps
     * the same user, so the listener stays silent and the app would go on
     * showing "Guest" until it was restarted.
     */
    private val refresh = MutableStateFlow(0)

    /**
     * Whether the current absence of a user is something the user chose. Kept in
     * memory only: if the process dies at that exact moment the worst case is a
     * sign-in screen with a way past it.
     */
    var leftOnPurpose = false
        private set

    val currentUserSnapshot: AppUser? get() = auth.currentUser?.toAppUser()

    val currentUser: Flow<AppUser?> =
        combine(auth.authStateChanged, refresh) { _, _ -> currentUserSnapshot }.distinctUntilChanged()

    private fun FirebaseUser.toAppUser() = AppUser(
        uid = uid,
        // An account that started as a guest can have the address only on the
        // provider it linked, not on the user itself.
        email = email?.takeIf { it.isNotBlank() }
            ?: providerData.firstNotNullOfOrNull { info -> info.email?.takeIf { it.isNotBlank() } },
        isGuest = isAnonymous,
        isEmailVerified = isEmailVerified || providerData.any { it.providerId in PROVIDERS_THAT_VERIFY_EMAIL }
    )

    /**
     * Makes sure there is a user, creating a guest if there is none.
     *
     * Waits for Firebase to report its restored session before deciding.
     * Creating a guest replaces whoever is signed in, so acting on a "nobody
     * yet" that only means "still loading" would sign a real user out.
     */
    suspend fun startAsGuest() {
        if (awaitRestoredUser() != null) return
        auth.signInAnonymously()
    }

    /** The user Firebase restored from the last launch, or null if there is none. */
    suspend fun awaitRestoredUser(): AppUser? = auth.authStateChanged.first()?.toAppUser()

    /**
     * Creates an account from an email and password.
     *
     * If the address already has one and the password is right, this signs in
     * to it, because that is plainly what the person wanted. If the password is
     * wrong they get the original "already exists" error, not a confusing
     * "incorrect password" on a form that says Create Account.
     *
     * The verification email is sent from here rather than from the screen,
     * because the screen is gone the moment the account exists. It is best
     * effort: Settings has a button to send it again.
     */
    suspend fun signUp(email: String, password: String) = withContext(NonCancellable) {
        val guest = auth.currentUser?.takeIf { it.isAnonymous }
        if (guest == null) {
            auth.createUserWithEmailAndPassword(email, password)
            sendVerificationQuietly()
        } else {
            var collision: Exception? = null
            val outcome = try {
                linkOrSignIn(
                    link = { guest.linkWithCredential(EmailAuthProvider.credential(email, password)) },
                    isAlreadyInUse = { e -> isAlreadyInUse(e).also { if (it) collision = e } },
                    signInToExisting = {
                        leaveGuestFor(guest) { auth.signInWithEmailAndPassword(email, password) }
                    }
                )
            } catch (e: FirebaseAuthInvalidCredentialsException) {
                throw collision ?: e
            }
            if (outcome == SignInOutcome.LINKED) sendVerificationQuietly()
        }
        signedIn()
    }

    /** Signs in to an account that already exists, taking a guest's study data along. */
    suspend fun signIn(email: String, password: String) = withContext(NonCancellable) {
        val guest = auth.currentUser?.takeIf { it.isAnonymous }
        if (guest == null) {
            auth.signInWithEmailAndPassword(email, password)
        } else {
            leaveGuestFor(guest) { auth.signInWithEmailAndPassword(email, password) }
        }
        signedIn()
    }

    /**
     * Trades a Google ID token from [GoogleSignIn.requestCredential] for an
     * account, creating it on first use.
     *
     * Where an email/password account already exists for the same address, this
     * project is configured to link the two rather than reject the second one,
     * so someone who signed up with a password can later tap the Google button
     * and land in the same account.
     */
    suspend fun signInWithGoogle(credential: GoogleCredential) {
        val firebaseCredential = GoogleAuthProvider.credential(credential.idToken, credential.accessToken)
        useCredential(firebaseCredential, credentialForExisting = { firebaseCredential })
    }

    /**
     * Trades an Apple identity token for an account, creating it on first use.
     *
     * The raw nonce goes with it: Apple embedded its SHA-256 in the token, and
     * Firebase rejects the sign-in unless the two agree. Passing the hash here
     * instead of the raw value fails, which is a confusing error to debug, so
     * [AppleCredential] carries both halves together on purpose.
     *
     * Takes a way to ask for a credential rather than a credential, because a
     * returning user needs two. Firebase accepts an Apple token once, and the
     * attempt to link it to the guest uses it up even though it fails. Firebase
     * does attach a replacement to that error, but GitLive does not expose it.
     * [onConfirmAgain] runs before the second sheet so the screen can say why.
     */
    suspend fun signInWithApple(
        requestCredential: suspend () -> AppleCredential,
        onConfirmAgain: () -> Unit
    ) {
        suspend fun request(): AuthCredential = requestCredential().let {
            OAuthProvider.credential(providerId = "apple.com", idToken = it.idToken, rawNonce = it.rawNonce)
        }
        useCredential(request(), credentialForExisting = { onConfirmAgain(); request() })
    }

    private suspend fun useCredential(
        credential: AuthCredential,
        credentialForExisting: suspend () -> AuthCredential
    ) {
        val guest = auth.currentUser?.takeIf { it.isAnonymous }
        if (guest == null) {
            withContext(NonCancellable) { auth.signInWithCredential(credential) }
        } else {
            linkOrSignIn(
                link = { withContext(NonCancellable) { guest.linkWithCredential(credential) } },
                isAlreadyInUse = ::isAlreadyInUse,
                signInToExisting = {
                    val fresh = credentialForExisting()
                    withContext(NonCancellable) {
                        leaveGuestFor(guest) { auth.signInWithCredential(fresh) }
                    }
                }
            )
        }
        signedIn()
    }

    /**
     * Callers run this in [NonCancellable]. Signing in to another uid rebuilds
     * the whole screen tree, which cancels the coroutine that started it, and
     * that would drop the merge half way.
     */
    private suspend fun leaveGuestFor(guest: FirebaseUser, signIn: suspend () -> Unit) {
        moveGuestIntoAccount(
            readGuestData = { GuestDataRepository(guest.uid).read() },
            signIn = signIn,
            mergeIntoAccount = { data ->
                auth.currentUser?.let { account -> GuestDataRepository(account.uid).merge(data) }
            }
        )
    }

    private fun isAlreadyInUse(e: Exception): Boolean = e is FirebaseAuthUserCollisionException

    private fun signedIn() {
        leftOnPurpose = false
        refresh.update { it + 1 }
    }

    private suspend fun sendVerificationQuietly() {
        try {
            sendEmailVerification()
        } catch (e: Exception) {
            // The account exists either way. Settings can send it again.
        }
    }

    suspend fun sendPasswordResetEmail(email: String) {
        auth.sendPasswordResetEmail(email)
    }

    suspend fun sendEmailVerification() {
        val user = auth.currentUser ?: return
        user.sendEmailVerification()
    }

    /**
     * FirebaseUser caches isEmailVerified client-side - it only reflects reality
     * right after sign-in/sign-up or after this reload, not continuously (there's
     * no push notification when the user clicks the link in their inbox).
     * Callers that display verification status should reload before reading it.
     */
    suspend fun reloadCurrentUser() {
        val user = auth.currentUser ?: return
        user.reload()
        refresh.update { it + 1 }
    }

    /** The app starts a fresh guest as soon as this lands. */
    suspend fun signOut() {
        leftOnPurpose = true
        auth.signOut()
    }

    /**
     * Requires a fresh sign-in per Firebase's security model. If the user's session isn't
     * recent enough, this throws a re-authentication-required error - callers should
     * prompt for the password via [reauthenticate] and retry.
     *
     * A guest has nothing to re-authenticate with, so for them signing out is the
     * fallback. Their data is already gone by then, and what remains is an empty
     * anonymous user nobody can reach.
     */
    suspend fun deleteAccount() {
        val user = auth.currentUser ?: return
        val wasGuest = user.isAnonymous
        leftOnPurpose = true
        try {
            user.delete()
        } catch (e: FirebaseAuthRecentLoginRequiredException) {
            if (!wasGuest) {
                leftOnPurpose = false
                throw e
            }
            auth.signOut()
        } catch (e: Exception) {
            leftOnPurpose = false
            throw e
        }
    }

    suspend fun reauthenticate(password: String) {
        val user = auth.currentUser ?: return
        val email = user.email ?: return
        val credential = EmailAuthProvider.credential(email, password)
        user.reauthenticate(credential)
    }
}
