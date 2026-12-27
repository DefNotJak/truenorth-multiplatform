package com.truenorth.citizenshiptest.ui.screens

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.gitlive.firebase.FirebaseNetworkException
import dev.gitlive.firebase.auth.FirebaseAuthInvalidCredentialsException
import dev.gitlive.firebase.auth.FirebaseAuthInvalidUserException
import dev.gitlive.firebase.auth.FirebaseAuthUserCollisionException
import dev.gitlive.firebase.auth.FirebaseAuthWeakPasswordException
import com.truenorth.citizenshiptest.data.AuthRepository
import com.truenorth.citizenshiptest.data.AppleSignInCancelled
import com.truenorth.citizenshiptest.data.GoogleSignInCancelled
import com.truenorth.citizenshiptest.data.NoGoogleAccountOnDevice
import com.truenorth.citizenshiptest.data.rememberAppleSignIn
import com.truenorth.citizenshiptest.data.rememberGoogleSignIn
import org.jetbrains.compose.resources.painterResource
import truenorth.shared.generated.resources.Res
import truenorth.shared.generated.resources.ic_google_logo
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AuthScreen(
    authRepository: AuthRepository,
    message: String? = null,
    startWithSignUp: Boolean = false,
    closeLabel: String = "Not now",
    onClose: () -> Unit
) {
    var isSignUp by rememberSaveable { mutableStateOf(startWithSignUp) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val parkFocusHere = remember { FocusRequester() }
    val googleSignIn = rememberGoogleSignIn()
    val appleSignIn = rememberAppleSignIn()

    // Both calls, deliberately, everywhere the keyboard should go away.
    // clearFocus() ends the text input session, which on some devices and
    // keyboards also hides the IME and on others does not, leaving the keyboard
    // sitting over a form that no longer has focus. hide() asks the IME
    // directly. Neither one is reliable alone across the range of Android
    // keyboards people actually use.
    fun dismissKeyboard() {
        // Park focus on a target that cannot type, rather than clearing it.
        //
        // clearFocus() genuinely clears it, and then the focus system hands it
        // straight back to the first focusable on screen, which is the email
        // field, which reopens the keyboard one frame later. Measured on a
        // Galaxy A5 running Android 8: focus false at +7ms, focus true again at
        // +26ms. Parking it somewhere harmless is what makes it stick. Never
        // reproduced on a tall modern phone, so do not simplify this back.
        parkFocusHere.requestFocus()
        keyboardController?.hide()
    }
    // Compose Multiplatform has no isImeVisible in commonMain, so read the
    // inset directly. This also tracks the show/hide animation rather than
    // flipping at the end of it, so the header leaves as the keyboard arrives.
    val density = LocalDensity.current
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0

    val canSubmit = !isLoading && email.isNotBlank() && password.isNotBlank() &&
        (!isSignUp || confirmPassword.isNotBlank())

    // Shared by the submit button and the keyboard's Done key, so the form can
    // be sent without reaching for a button that may be under the keyboard.
    fun submit() {
        errorMessage = null
        if (isSignUp) {
            val complexityError = passwordComplexityError(password)
            if (complexityError != null) {
                errorMessage = complexityError
                return
            }
            if (password != confirmPassword) {
                errorMessage = "Passwords don't match."
                return
            }
        }
        dismissKeyboard()
        isLoading = true
        scope.launch {
            try {
                if (isSignUp) {
                    authRepository.signUp(email.trim(), password)
                } else {
                    authRepository.signIn(email.trim(), password)
                }
            } catch (e: Exception) {
                errorMessage = friendlyAuthErrorMessage(e)
            } finally {
                isLoading = false
            }
        }
    }

    fun continueWithApple() {
        errorMessage = null
        dismissKeyboard()
        isLoading = true
        scope.launch {
            try {
                authRepository.signInWithApple(
                    requestCredential = { appleSignIn.requestCredential() },
                    onConfirmAgain = {
                        infoMessage = "You already have an account. Confirm with Apple once more to sign in to it."
                    }
                )
            } catch (e: AppleSignInCancelled) {
                // Backing out of the sheet is a decision, not a failure.
            } catch (e: Exception) {
                errorMessage = friendlyAuthErrorMessage(e)
            } finally {
                isLoading = false
                infoMessage = null
            }
        }
    }

    // One button for both sign-in and sign-up. Google already knows whether
    // this person has an account with us, so asking them to pick first, the way
    // the email form does, would be asking a question we can answer ourselves.
    fun continueWithGoogle() {
        errorMessage = null
        dismissKeyboard()
        isLoading = true
        scope.launch {
            try {
                authRepository.signInWithGoogle(googleSignIn.requestCredential())
            } catch (e: GoogleSignInCancelled) {
                // Backing out of the sheet is a decision, not a failure.
            } catch (e: NoGoogleAccountOnDevice) {
                errorMessage = "There's no Google account on this device. " +
                    "Add one in Android Settings, or sign in with your email and password."
            } catch (e: Exception) {
                errorMessage = friendlyAuthErrorMessage(e)
            } finally {
                isLoading = false
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // Shrinks the scroll viewport by the keyboard's height. Without
                // it the column has no idea the keyboard exists, so the bottom
                // of the form sits under it and scrolling cannot reach it -
                // including, on the sign-in screen, the only link to sign up.
                .imePadding()
                // Tap any empty area to put the keyboard away, which also
                // brings the header back. Every other app does this, and once
                // the form stopped needing to scroll it was the only thing
                // left making the screen feel stuck.
                //
                // pointerInput rather than clickable: clickable would give the
                // whole screen click semantics, so TalkBack would announce the
                // entire form as one big button. Text fields consume their own
                // taps, so tapping a field still focuses it as before.
                .verticalScroll(rememberScrollState())
                // AFTER verticalScroll, not before, and the order is the whole fix.
                //
                // Within one modifier chain the later entry is the inner one and
                // sees pointer events first. With this placed before the scroll,
                // the scrollable node saw every touch first, and on a screen
                // where the form actually overflows it claims the gesture, so
                // the tap detector never fired. That is why this worked on a
                // tall phone, where the form fits and the scroll has no range,
                // and did nothing at all on a short one.
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { dismissKeyboard() })
                }
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // The header is the first thing to go when the keyboard is up. At
            // that moment it is decoration, and on a shorter phone or at a
            // larger display size it is the difference between the whole form
            // fitting above the keyboard and the user having to scroll a login
            // form, which nobody expects to have to do. imePadding() alone only
            // makes the form reachable; this is what makes it visible.
            //
            // Nothing is lost by hiding it: the fields are labelled and the
            // button says either Sign In or Create Account.
            // Invisible, and not decoration: this is where focus goes when the
            // keyboard is dismissed. See dismissKeyboard() above.
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .focusRequester(parkFocusHere)
                    .focusable()
            )

            if (!keyboardVisible) {
                Text(
                    text = "TrueNorth",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = message ?: if (isSignUp) {
                        "Create an account to keep your progress if you change phone"
                    } else {
                        "Sign in to pick up where you left off"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 24.dp)
                )

                // Above the form, not below it, because for most people it is
                // the shorter path and they should see it before they start
                // typing. It sits inside the keyboard check with the header for
                // the same reason the header does: once someone is typing in
                // the email field they will not reach for this, and on a 640dp
                // screen the space it costs is the space the form needs.
                //
                // Absent entirely on iOS, where isAvailable is false. See
                // GoogleSignIn in commonMain for why.
                // Apple's guidelines want black on light and white on dark,
                // which is what onSurface/surface already give us, and they
                // follow the app's own theme setting rather than the system's.
                if (appleSignIn.isAvailable) {
                    Button(
                        onClick = { continueWithApple() },
                        enabled = !isLoading,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.onSurface,
                            contentColor = MaterialTheme.colorScheme.surface
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // U+F8FF renders as the Apple logo in the system font.
                        // Written as an escape so the source file stays ASCII
                        // and no editor or tool can mangle it in transit.
                        Text("  Sign in with Apple")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                if (googleSignIn.isAvailable) {
                    OutlinedButton(
                        onClick = { continueWithGoogle() },
                        enabled = !isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_google_logo),
                            contentDescription = null,
                            // Unspecified, or Material recolours the
                            // four-colour mark to the theme's content colour,
                            // which Google's brand guidelines do not allow.
                            tint = Color.Unspecified
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Continue with Google")
                    }
                }

                // Outside both checks: the divider separates the social
                // buttons from the email form, so it belongs to whichever of
                // them exists on this platform, not to Google specifically.
                if (appleSignIn.isAvailable || googleSignIn.isAvailable) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp)
                    ) {
                        HorizontalDivider(modifier = Modifier.weight(1f))
                        Text(
                            text = "or",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                        HorizontalDivider(modifier = Modifier.weight(1f))
                    }
                }
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it; errorMessage = null },
                label = { Text("Email") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next
                ),
                keyboardActions = KeyboardActions(
                    onNext = { focusManager.moveFocus(FocusDirection.Down) }
                ),
                // Tells the password manager what this field holds. Without a
                // content type the field is invisible to Google Password
                // Manager and iCloud Keychain, so they never offer to save or
                // fill it, and the user types everything by hand. That absence
                // is most of why this screen felt dated.
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.Username + ContentType.EmailAddress }
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it; errorMessage = null },
                label = { Text("Password") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    // KeyboardType.Password makes iOS flag the field as secure text
                    // entry, and iOS disables the keyboard drag-to-move-cursor
                    // gesture in secure fields. Once the user has revealed the
                    // password there is nothing left to hide, so drop to a plain
                    // text keyboard and the gesture comes back.
                    keyboardType = if (passwordVisible) KeyboardType.Text else KeyboardType.Password,
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None,
                    imeAction = if (isSignUp) ImeAction.Next else ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    onDone = { if (canSubmit) submit() }
                ),
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (passwordVisible) "Hide password" else "Show password"
                        )
                    }
                },
                // NewPassword when signing up, Password when signing in. This
                // is the distinction that makes a manager offer to *generate
                // and save* a password on one screen and *fill* it on the
                // other, rather than doing the wrong one of the two.
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentType = if (isSignUp) ContentType.NewPassword else ContentType.Password
                    }
            )

            if (isSignUp) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; errorMessage = null },
                    label = { Text("Confirm Password") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (passwordVisible) KeyboardType.Text else KeyboardType.Password,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (canSubmit) submit() }
                    ),
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentType = ContentType.NewPassword }
                )
            }

            if (infoMessage != null) {
                Text(
                    text = infoMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            if (errorMessage != null) {
                Text(
                    text = errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { submit() },
                enabled = canSubmit,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.height(20.dp), strokeWidth = 2.dp)
                } else {
                    Text(if (isSignUp) "Create Account" else "Sign In")
                }
            }

            TextButton(onClick = { isSignUp = !isSignUp; errorMessage = null; confirmPassword = "" }) {
                Text(
                    if (isSignUp) "Already have an account? Sign In" else "Don't have an account? Sign Up"
                )
            }

            if (!isSignUp) {
                TextButton(onClick = {
                    if (email.isBlank()) {
                        scope.launch { snackbarHostState.showSnackbar("Enter your email above first") }
                    } else {
                        scope.launch {
                            try {
                                authRepository.sendPasswordResetEmail(email.trim())
                                snackbarHostState.showSnackbar("Password reset email sent")
                            } catch (e: Exception) {
                                snackbarHostState.showSnackbar(friendlyAuthErrorMessage(e))
                            }
                        }
                    }
                }) {
                    Text("Forgot password?")
                }
            }

            // Hidden with the header while typing, for the same reason: on a
            // 640dp screen the form needs the room. Disabled while a sign-in is
            // running, because leaving would not stop it.
            if (!keyboardVisible) {
                TextButton(onClick = onClose, enabled = !isLoading) {
                    Text(closeLabel)
                }
            }
        }
    }
}

internal fun passwordComplexityError(password: String): String? {
    return when {
        password.length < 8 -> "Password must be at least 8 characters."
        !password.any { it.isDigit() } -> "Password must include at least one number."
        !password.any { it.isLetter() } -> "Password must include at least one letter."
        else -> null
    }
}

internal const val PURCHASE_SIGN_IN_MESSAGE =
    "Sign in to buy a pass. It's saved to your account, so you keep it if you change phone."

internal fun friendlyAuthErrorMessage(e: Exception): String {
    // Type-based, not error-code-string-based - GitLive's Firebase SDK exposes a
    // real typed exception hierarchy, and the underlying platform SDK's raw error
    // code/format isn't guaranteed consistent between Android and iOS.
    return when (e) {
        is FirebaseAuthInvalidCredentialsException -> "Incorrect email or password."
        is FirebaseAuthUserCollisionException -> "An account already exists with that email."
        is FirebaseAuthWeakPasswordException -> "Password should be at least 6 characters."
        is FirebaseAuthInvalidUserException -> "No account found with that email."
        is FirebaseNetworkException -> "No internet connection. Check it and try again."
        else -> "Something went wrong. Please try again."
    }
}
