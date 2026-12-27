# TrueNorth: Citizenship Test - Full Specification

**This file is the source of truth for how the app behaves.** It exists so that
nobody, human or AI, has to infer a specification from the code or invent one
from memory. If the code and this document disagree, that is a bug in one of
them, and the disagreement should be resolved explicitly rather than guessed at.

Last verified against the codebase: **2026-12-27**, for the guest mode change
(iOS 1.1 build 7, Android 1.0.10). Sections not touched by it were last verified
on 2026-10-18, commit `4d2eaf4`.

Everything below was read out of the source, not recalled.

---

## 1. What the app is

An independent study aid for the Canadian citizenship test. It is **not**
affiliated with the Government of Canada or IRCC, and every store listing and
in-app surface carries that disclaimer. Content is written from, and cites, the
official *Discover Canada* study guide, but reproduces none of its text.

### Store identities

The same app ships under three different names, which is deliberate and an easy
source of confusion:

| Where | Name |
|---|---|
| Internal / codebase / in-app wordmark | **TrueNorth: Citizenship Test** |
| Apple App Store | **Citizenship Test Canada** |
| Google Play | **Canadian Citizenship Test** |

- **Bundle / application ID (both platforms):** `com.truenorth.citizenshiptest`
- **Apple Team ID:** `KVQ37C284U`
- **Firebase project:** `truenorth-citizenship-test`

---

## 2. Platforms and stack

Kotlin Multiplatform with Compose Multiplatform. One shared UI and one shared
business layer; the platform modules are thin shells.

| Layer | Technology |
|---|---|
| UI | Compose Multiplatform (Material 3) |
| Navigation | `org.jetbrains.androidx.navigation:navigation-compose` |
| Auth + cloud data | Firebase via GitLive `dev.gitlive:firebase-auth` / `firebase-firestore` |
| Local database | Room 3 (`androidx.room3`) over bundled SQLite |
| Android billing | Play Billing |
| iOS billing | **StoreKit 1** (`SKPaymentQueue`), because StoreKit 2 is Swift-only and unreachable from Kotlin/Native cinterop |
| Android preferences | AndroidX DataStore |
| iOS preferences | `NSUserDefaults` |

Shared code lives in `shared/src/commonMain`. Platform specifics use
`expect`/`actual`, including `@Composable expect fun rememberX()` factories so
that `commonMain` never touches an Android Context or a UIViewController.

---

## 3. The question bank

Single source: `shared/src/commonMain/.../data/QuestionBank.kt`, roughly 6,250
lines and by far the largest file in the project.

### Totals, counted from source

| Metric | Value |
|---|---|
| **Total questions** | **589** |
| Multiple choice | 460 |
| True/False | 129 |
| Distinct topic groups (max possible test length) | **532** |
| Questions carrying an explicit `topicGroupId` | 357, forming 300 groups |
| Questions with a `flashcardText` override | 42 |

### By category

| Category (enum) | Display name | Questions |
|---|---|---|
| `HISTORY` | Canada's History | 135 |
| `GOVERNMENT` | How Canadians Govern | 132 |
| `ECONOMY_GEOGRAPHY` | Economy & Geography | 96 |
| `WHO_WE_ARE` | Who We Are | 81 |
| `RIGHTS_RESPONSIBILITIES` | Rights & Responsibilities | 78 |
| `SYMBOLS` | Canadian Symbols | 67 |

### Question model

```kotlin
data class Question(
    val id: Int,
    val category: Category,
    val type: QuestionType,          // MULTIPLE_CHOICE | TRUE_FALSE
    val text: String,
    val options: List<String>,
    val correctAnswerIndex: Int,
    val explanation: String,
    val topicGroupId: String = "q{id}",
    val flashcardText: String? = null
)
```

### Two non-obvious fields, both load-bearing

**`topicGroupId`** groups questions that test the *same underlying fact* in
different wordings. Test selection takes **at most one question per group**, so
a single test never asks the same fact twice, and repeat attempts rotate
naturally through phrasings. It defaults to a unique value per question, so a
question with no variants needs no attention. **Only give two questions the same
group when they are genuinely interchangeable.**

**`flashcardText`** is an alternative wording used *only* by Flash Cards.
Questions phrased "Which of the following is..." read fine in a practice test
where all four options are visible, but become meaningless on a flashcard
showing only the correct answer. Practice Test always uses `text` and ignores
this field.

### Selection algorithm

`QuestionBank.customTestSet(count, categories, questionType, restrictToIds)`:

1. Filter the pool by category, type and explicit id restriction
2. Group by `topicGroupId`
3. Shuffle the groups, take `count` of them
4. Pick one question at random from each chosen group

**If fewer than `count` groups match, the test is simply shorter.** Callers must
size their UI off the actual returned list, never off `count`.

`matchingQuestionCount(categories, questionType)` returns the number of distinct
groups matching the filters, i.e. the longest test currently possible.

### Flashcard eligibility

`flashcardEligible(category)` excludes **True/False questions whose correct
answer is "False"**. A card reading "ANSWER: False" teaches nothing and risks
being misremembered as the true statement. Those questions remain perfectly
usable in Practice Test, where all options are shown.

---

## 4. Features, screen by screen

Routes are defined in `navigation/Routes.kt`.

| Route | Screen | Free or paid |
|---|---|---|
| `home` | Home: stats row plus the menu | Free |
| `practice_test_setup` | Configure a test | Free, consumes the daily allowance |
| `practice_test` | The test itself, results, and answer review | Free, consumes the daily allowance |
| `study` | Category picker for Flash Cards | Free |
| `flashcard_deck/{categoryName}` | A flashcard deck | Free |
| `favorite_questions` | Starred questions | **Paid** |
| `smart_review` | Not a real destination, see below | **Paid** |
| `progress` | Scores, category breakdown, chart | Free |
| `info` | How the Real Test Works | Free |
| `settings` | Theme, account, feedback, about | Free |
| `paywall` | Pass comparison and purchase | Free |
| `sign_in` | Sign in or create an account, reached from the paywall, Settings or onboarding | Free |

**`SMART_REVIEW` is not a NavHost destination.** It exists as a route string
only so it can sit as an ordinary row in the Home menu list; `AppNavHost`
special-cases it and launches a filtered Practice Test session instead of
navigating anywhere.

### Home

A stats row (Tests Taken, Avg Score, Pass Rate, Days Left) over a menu: Practice
Test, Flash Cards, Favourite Questions, Smart Review, Progress, How the Real
Test Works, Settings. Smart Review's subtitle changes to show the count of
questions awaiting review.

### Practice Test

- Default length **20 questions**; the setup screen offers **10, 15, 20, 25, 30**
- Optional filters: categories, question type
- **45-minute timer**, turning a warning colour in the final **5 minutes**
- **Pass mark 75%**, matching the real test
- Feedback is immediate on each answer, not deferred to the end
- Every answer carries an explanation, usually with a *Discover Canada* page citation
- Afterwards: a results summary, a per-category breakdown, and a full answer review

### Scoring

`PASS_THRESHOLD_PERCENT = 75`. `computeHomeStats` returns tests taken, average
score, overall accuracy, and a pass rate computed over the **last 5 attempts**
(`RECENT_TESTS_WINDOW`). Category breakdown is sorted **ascending by percent**,
so the weakest category appears first.

### Smart Review (paid)

Builds a practice test from **only the questions the user most recently got
wrong**, capped at **30 questions** (`SMART_REVIEW_MAX_QUESTIONS`). Entering via
the Home menu while unsubscribed routes to the paywall.

### Flash Cards (free)

Per-category decks. Which cards have been seen is stored per account.

### Favourite Questions (paid)

Starring a question while unsubscribed routes to the paywall rather than
silently failing.

### Progress (free)

Overall numbers, a bar per category, and "Score Over Time". The chart has one dot
per finished test, evenly spaced, oldest on the left. Each dot shows its score and
is green at 75% or more, red below. The date is written under the first test of
each day. Percentages are on the left and the 75% pass mark is a dashed line. It
shows the last 30 tests, scrolls sideways when they do not fit, and opens on the
newest. A screen reader hears the scores and dates as a list. With fewer than two
tests it asks for another one instead.

### Settings

Theme mode, test date, subscription status, feedback (a `mailto:` link via
`LocalUriHandler`, not a platform intent), account deletion, and the
non-affiliation disclaimer.

The Account section depends on who is using the app. An account holder sees their
email, Sign Out and Delete Account. A guest sees "Guest", "Sign in or create
account" and "Erase My Data", and no Sign Out, because signing a guest out would
throw their progress away with no way back.

### Dialogs

`OnboardingDialog`, `PrivacyConsentDialog`, `TestDatePickerDialog`,
`ReportQuestionDialog`, and a `SpotlightTutorial` overlay.

---

## 5. Free versus paid

**Three free practice tests per day** (`DAILY_FREE_TESTS_LIMIT = 3` in
`UsageRepository.kt`, in both repositories). That constant is the only place the
number lives: the text on the paywall and in Settings is built from it by
`FreeTierText.kt`. Store listings, the landing page and the support page state
the number in words and have to be changed by hand.

The counter is
stored alongside the date it applies to, and any stored date other than today is
treated as zero used, so the allowance resets at local midnight without needing a
scheduled job.

| Feature | Free | Paid |
|---|---|---|
| Practice Tests | 3 per day | Unlimited |
| Flash Cards, all categories | Yes | Yes |
| Progress tracking | Yes | Yes |
| Test date countdown | Yes | Yes |
| How the Real Test Works | Yes | Yes |
| Report a question | Yes | Yes |
| **Favourite Questions** | No | Yes |
| **Smart Review** | No | Yes |

### Products

| Product ID | Duration | Price (CAD) |
|---|---|---|
| `truenorth_pass_1_month` | 30 days | $7.99 |
| `truenorth_pass_3_month` | 90 days | $14.99 |

**These are one-time, non-renewing passes, not subscriptions.** The marketing
copy promises no subscriptions, no auto-renewal and no surprise charges, and the
implementation has to match: purchases are **consumed or finished** after
entitlement is granted, never left permanently owned, or the store would refuse
to sell the same pass again after it expired.

On Apple they are created as **Non-Renewing Subscriptions**, which live under
**Subscriptions** in App Store Connect rather than under In-App Purchases.

---

## 6. Where data lives, and this is the part that matters

The single most important table in this document. **Storage is currently split
between the cloud and the device, and that split is the source of a known
defect** (section 10).

### In Firestore, document `users/{uid}`

| Field | Type | Purpose |
|---|---|---|
| `freeTestsUsedToday` | Int | Daily allowance counter |
| `freeTestDate` | String, `YYYY-MM-DD` | Date the counter applies to |
| `subscriptionExpiresAtMillis` | Long? | Pass expiry; null or past means no pass |
| `processedPurchaseTokens` | List of String | Replay guard, see section 7 |
| `testDateMillis` | Long? | The user's real test date, drives the countdown |
| `onboardingCompleted` | Boolean | |
| `privacyConsentGiven` | Boolean | |
| `favoriteQuestionIds` | List of Int | |
| `reviewedFlashcardIds` | List of Int | |
| `reportedQuestionIds` | List of Int | |

### In Firestore, collection `questionReports`

One document per report: `questionId`, `userId`, `reason`, `note`, `createdAt`
(server timestamp). Written in a **batch** together with the user's
`reportedQuestionIds` update, so the two land atomically.

### In Room, local to the device only

| Table | Columns | Holds |
|---|---|---|
| `test_attempts` | `id`, `timestampMillis`, `correctCount`, `totalQuestions` | One row per completed test |
| `category_stats` | `id`, `attemptId`, `category`, `correctCount`, `totalCount` | Per-category tallies for an attempt |
| `question_results` | `questionId` (PK), `wasCorrect`, `lastAttemptMillis` | **Most recent outcome only**, not full history |

`question_results` deliberately keeps only the latest result per question.
"Missed" means the last attempt was wrong; answering correctly later overwrites
the row and clears it from Smart Review.

### In platform preferences, local and not account-tied

`ThemePreferencesRepository` (theme mode), `PracticeTestPreferencesRepository`
(last-used test configuration), `FlashcardProgressRepository`, and
`ReviewPromptRepository` (the "have we already asked for a store review" flag,
deliberately per-install because an app-review prompt is a device concern).

---

## 7. Billing implementation

### Buying needs an account

A guest can look at the paywall but not buy. Tapping a pass opens the sign-in
screen first, with one line saying why: the pass is saved to the account, so it
survives a change of phone. The tapped product is held in `App.kt` (iOS and
shared) or `MainActivity.kt` (Android), above the per-user screen tree, because
signing in to an existing account changes the uid and rebuilds that tree.

After sign-in `actionForPendingPurchase()` decides what happens:

| Situation | Result |
|---|---|
| Still a guest, or prices not loaded yet | Wait |
| The account already has an active pass | Say so, do not open the store |
| Whether it has a pass cannot be checked | Ask them to tap the pass again |
| Otherwise | Open the store for the pass they tapped |

`handlePurchases()` does nothing for a guest. A purchase the store reports while
a guest is using the app stays unconsumed and is granted once they sign in.

`BillingRepository` is an `expect class` with a store-agnostic surface:
`connect()`, `queryProductPrices()`, `launchPurchase()`,
`queryExistingPurchases()`, `consumePurchase()`, plus a
`SharedFlow<PurchaseUpdate>`.

The flow is deliberately a `SharedFlow` rather than a per-collector
`callbackFlow`, because Play's `BillingClient` accepts exactly **one**
`PurchasesUpdatedListener` at build time.

### Grant order, which is not negotiable

1. A purchase resolves
2. `UsageRepository.grantPass(token, duration)` writes entitlement **in a Firestore transaction**
3. **Only then** `consumePurchase()`

Consuming first and failing the grant afterwards would make the purchase
unrecoverable, because the store forgets consumed purchases.

### Why `grantPass` is a transaction

A purchase token can resurface through `queryExistingPurchases()` after a process
death between granting and consuming, and two purchases resolving close together
could race and lose one grant. `processedPurchaseTokens` makes replaying the same
token a no-op instead of double-stacking time.

### Stacking

Buying while time remains extends from the **existing expiry**, not from now:
`max(now, currentExpiry) + duration`. A sanity clamp caps any expiry at
**400 days** out, so a future stacking bug cannot compound silently.

### Pricing display

Prices come from the store at runtime, never hardcoded, so they are already
correctly localised. The per-month line on the 3-month pass is computed from
real price micros divided by 3, **rounded not truncated**. An earlier truncation
bug displayed $14.99/3 as "$4.99" instead of "$5.00".

---

## 7b. Test history sync

Added 2026-11-01. Room remains the source of truth for every read in the app;
Firestore is a mirror that exists so history survives a change of phone.

**Firestore shape**

- `users/{uid}/attempts/{attemptId}` - one document per attempt, holding
  `timestampMillis`, `correctCount`, `totalQuestions`, and category stats
  denormalised as three parallel lists (`categoryNames`, `categoryCorrect`,
  `categoryTotal`). Three primitive lists rather than one list of maps because
  `List<String>` and `List<Long>` are the only collection shapes proven against
  GitLive's encoder in this codebase.
- `users/{uid}.missedQuestionIds` - the derived Smart Review set. On the user
  document rather than in a subcollection: bounded at 589 and read on every Home
  render, so it should arrive with the rest of the user document.
- `users/{uid}.historySchemaVersion` - currently 1.

`attemptId` is derived from the attempt's own contents
(`"{timestampMillis}-{correctCount}-{totalQuestions}"`), never a Firestore
auto-id. That is what makes uploads safe to retry and what lets two devices
merge to the union instead of duplicating.

**Four invariants. Breaking any of them loses user data.**

1. **Merge, never replace.** Restore inserts cloud attempts that are not already
   local and touches nothing else.
2. **Local question results win.** A question answered correctly on this device
   is not pushed back into Smart Review because an older cloud snapshot still
   lists it as missed.
3. **`syncMissedQuestionIds()` only runs after a successful restore.** It
   replaces the whole array, so running it on an unrestored device empties the
   account's Smart Review set.
4. **`sync_state.ownerUid` is checked before anything uploads.** Otherwise one
   person's history goes into another person's account.

**Who keeps the local history** (`LocalHistoryOwner.kt`, identical in both
repositories). `ownerUid` holds the uid for an account and `guest:` plus the uid
for a guest, so no schema change was needed.

| Recorded owner | Now using the app | Local history |
|---|---|---|
| Nobody | Anyone | Kept |
| The same user, guest or upgraded | Same uid | Kept |
| A guest | Any other user | Kept, all of it marked for upload to that user |
| An account | Any other user | Wiped |

The claim runs under a mutex before the first upload of a session, whichever of
the two callers gets there first. Signing out uploads first, and asks before
continuing if something could not be uploaded.

**Account deletion** must call `deleteAllCloudHistory()` before deleting the
user document. Firestore does not cascade.

**The native Android app implements this same feature separately.** It is a
different codebase reaching the same Firestore project, so the two must agree
on the collection path, the field names, the field types and the deterministic
document id, or a user moving between an Android phone and an iPhone gets
duplicated attempts or a wiped Smart Review queue. `TestHistorySync.kt` is a
literal copy in both repositories and the id format is pinned as a string
literal in both test suites. Changing one side means changing the other.

---

## 8. Authentication


Email and password, Google (both platforms) and Apple (iOS), via Firebase Auth.
**No sign-in is needed to use the app. An account is needed only to buy a pass.**

Everyone has a Firebase user. Someone who has not signed in has an anonymous
one, called a **guest** everywhere in the code. A guest has a uid like anyone
else, which is why the daily counter, favourites, flash cards, test date,
consent, history sync and question reports all work without a special case. The
Firestore rules needed no change either: they only compare uids.

This depends on the **Anonymous** provider being enabled in Firebase
Authentication. Without it every new install stops at the guest start screen.

### Guest start

`App.kt` shows `GuestStartScreen` whenever the current user is null, and
`AppNavHost` otherwise. It waits for Firebase to report the restored session
before creating a guest, because creating one replaces whoever is signed in. If
it cannot reach Firebase it says "Connect to the internet to get started" with a
Try again button. Firebase keeps the guest, so later launches skip all this and
work offline.

One case shows the sign-in screen instead: nobody is signed in, the user did not
sign out, and the local history belongs to an account. That is a lost session,
and starting a guest there would wipe history that may not have been uploaded.
The screen has a "Continue without an account" way past it.

### Upgrading a guest

Signing in links the credential to the guest, so the uid stays the same and
nothing moves. `linkOrSignIn()` handles the case where the credential already
belongs to an account:

1. Read the guest's favourites, reviewed flash cards, reported questions, test
   date and consent flags, while the rules still allow it.
2. Sign in to the existing account.
3. Merge: lists are unioned, the test date is used only if the account has none,
   and the account's free-test counter and pass are left alone.

A failed merge does not fail the sign-in. Local test history follows the rule in
section 7b.

Apple needs a second confirmation in that case. Firebase accepts an Apple token
once and the failed link uses it up, so the screen explains and asks again.

Linking does not fire Firebase's auth state listener, so `AuthRepository` has its
own refresh signal. Without it the app would say "Guest" until restarted.

`AuthRepository` also covers password reset, email verification, reload,
sign-out, account deletion and re-authentication. Signing out or deleting an
account leads to a fresh guest.

### Sign in with Google

`GoogleSignIn` is an `expect class` with the usual `rememberGoogleSignIn()`
companion. The Android actual uses Credential Manager
(`androidx.credentials` plus `googleid`), not the deprecated
`GoogleSignInClient`. The iOS actual goes through a Swift bridge, described
below. `AuthScreen` leaves the button out entirely when `isAvailable` is false.

Google and Apple have to ship together on iOS: under App Store review guideline
4.8, an iOS app that offers Google sign-in must also offer Sign in with Apple.

Three pieces of configuration sit outside the code, and none of them fail
loudly:

1. Both signing certificate SHA-1 fingerprints, app signing key and upload key,
   are registered in Firebase. Without them the sheet opens and then fails with
   a generic developer error.
2. The Google provider is enabled in Firebase Authentication.
3. `androidApp/google-services.json` is the copy downloaded after both of the
   above, because the google-services plugin generates
   `default_web_client_id` from its `client_type: 3` entry.

The ID passed to `GetSignInWithGoogleOption` is the **web** client ID. The
Android one yields a token that looks fine locally and is rejected at sign-in.
It is read with `resources.getIdentifier` rather than through `R`, because the
google-services plugin writes that string into the application module and
`shared` is a library module, whose `R` only carries its own resources.

Where an email/password account already exists for the same address, the
project links the two rather than rejecting the second, verified on real
accounts on 2026-11-03.

### Sign in with Apple

`AppleSignIn` is an `expect class` shaped like `GoogleSignIn` with the
platforms reversed: the iOS actual drives `ASAuthorizationController` from
`AuthenticationServices`, and the Android actual reports `isAvailable = false`.
`AuthScreen` shows each button only where its flag is true, so iOS gets Apple,
Google and email, Android gets Google and email, and the "or" divider appears
wherever either exists.

No Swift and no extra package. `AuthenticationServices` is Objective-C, so
Kotlin/Native reaches it through cinterop directly.

The nonce is the part to be careful with. A random value is generated per
request, its SHA-256 goes to Apple on the request, and the **raw** value goes
to Firebase alongside the identity token. Firebase checks that the hash
embedded in the token matches the raw value it was given, which is what makes
a stolen token useless to replay. `AppleCredential` carries both halves
together so they cannot be separated by accident; passing the hash where the
raw value belongs fails with an unhelpful error.

The delegate is held in a field, not a local. `ASAuthorizationController` keeps
only weak references to its delegate and presentation provider, so a local
would be collected while the sheet was still open and no callback would ever
arrive.

It needs the **Sign In with Apple** capability on the Xcode target, which
creates `iosApp.entitlements`, and the matching capability on the App ID in
the Apple Developer portal. Neither of those is a code change in this repo.

### Google sign-in on iOS

Google ships a Swift-only API, so unlike Apple this one cannot be reached from
Kotlin/Native through cinterop. GitLive exposes `signInWithCredential` but no
`signInWithProvider`, so Firebase's own web OAuth flow is not an option
either, and hand-rolling OAuth would mean adding an HTTP client this project
does not otherwise need.

So the native call stays in Swift and only the tokens cross back: the
identity token Firebase verifies, and the access token alongside it. Firebase
has no use for the second one, but GitLive's iOS `GoogleAuthProvider` calls
`requireNotNull` on it where its Android counterpart accepts either token
alone, so omitting it fails the sign-in before Firebase is reached.
`GoogleSignInHandler` is a Kotlin interface implemented by `GoogleSignInBridge`
in `iOSApp.swift` and registered on `IosGoogleSignIn.handler` during
`iOSApp.init`, before any Compose code runs. `GoogleSignIn.isAvailable` reads
that field, so a build where registration failed hides the button instead of
showing one that throws.

The interface takes one callback per outcome rather than one callback
with several parameters. A Kotlin lambda taking a nullable String plus a
Boolean reaches Swift with boxed types such as `KotlinBoolean`, and this is a
boundary no single compiler checks end to end.

Three pieces of configuration outside the Kotlin:

- `CFBundleURLTypes` in `iosApp/Info.plist` carries the `REVERSED_CLIENT_ID`
  from `GoogleService-Info.plist` verbatim. Google leaves the app for Safari
  and returns through that scheme.
- `ContentView` calls `GIDSignIn.sharedInstance.handle(url)` from `onOpenURL`.
  Without it the user signs in, returns, and nothing happens.
- The client ID is read from `FirebaseApp.app()?.options.clientID`, not
  repeated as `GIDClientID` in Info.plist, so it cannot drift from the config
  file after a re-download.

### Three other behaviours worth knowing

- **Email-verified status is cached client-side.** There is no push when the
  user clicks the link in their inbox, so anything displaying verification
  status must call `reloadCurrentUser()` first.
- **Account deletion requires a recent sign-in.** If the session is stale,
  Firebase throws a re-authentication-required error; the caller must prompt for
  the password via `reauthenticate()` and retry.
- **Keyboard handling is explicit, not inherited.** The form column carries
  `.imePadding()`, without which the bottom of the form (including the only
  link to sign up) sits under the keyboard unreachably. The password fields
  switch from `KeyboardType.Password` to `KeyboardType.Text` while the password
  is revealed, because iOS flags a `Password` keyboard as secure text entry and
  disables the drag-to-move-cursor gesture in secure fields.

---

## 9. Design system

| Token | Value | Use |
|---|---|---|
| `CanadaRed` | `#D80621` | Primary brand colour, in-app |
| `CanadaRedLight` | `#FF6B78` | Dark-theme primary |
| `CanadaRedContainerLight` | `#FFDAD9` | |
| `CanadaRedContainerDark` | `#6E0016` | |
| `Charcoal` | `#1C1B1F` | |
| `OffWhite` | `#FFFBFE` | |
| `DarkBackground` | `#121212` | |
| `DarkSurface` | `#1C1B1F` | |
| `LightOnDark` | `#E6E1E5` | |

**The app icon uses a different red: `#B6061A`**, noticeably deeper than
`CanadaRed`. Anything sitting flush against the icon should use `#B6061A`.

The icon itself is a white outlined maple leaf with a four-point north star at
its centre, on that red field. Master at `icon-source/TrueNorth Logo 2026.png`.

Theme modes: `LIGHT`, `DARK`, `SYSTEM`, stored per device, not per account.

Store marketing frames use a vertical gradient from `#E0332A` to `#A71519`,
sampled from the original Play screenshots. See
`tools/make-store-screenshots.ps1`.

---

## 10. Known limitations and accepted risks

**Record these rather than rediscovering them.**

### Test history does not sync across devices - FIXED

Was: `test_attempts`, `category_stats` and `question_results` were Room-local,
so a user who changed phone kept their pass, favourites, flashcard progress and
test date but lost **test history, the progress chart, the category breakdown,
and Smart Review**. Smart Review is a **paid** feature, so a paying customer
saw it empty on a new device with no explanation.

Fixed in this app on 2026-11-01 (section 7b) and in the native Android app on
2026-11-23, version 1.0.9. The Android database upgrade is covered by an
instrumented test in that repository.

**Guests are the exception.** Nothing a guest does survives a new phone or a
reinstall unless they sign in first.

### The free limit can be reset by a guest

Erasing data or reinstalling gives a new guest and three new tests. Accepted: the
goal of guest mode is people using the app, and closing the gap would need device
fingerprinting. Counting a free test also needs the network, so a test finished
offline is not counted.

**What still does not survive a phone change**, and is accepted: the flashcard
last-viewed position, the saved practice test configuration, and the theme.
The first two are small enough that restoring them is worth less than the code
to do it, and the theme is deliberately per-device.

### Entitlement is client-trusted

There is no backend. Grants are written client-side straight to Firestore. A
technically motivated user editing Firestore could award themselves a pass. This
is the same trust model already used for the daily free-test counter, and was
accepted deliberately given the no-backend constraint. Server-side receipt
validation would need Cloud Functions plus the Play Developer API and the App
Store Server API.

### Auth errors are swallowed

The auth screen reports "Something went wrong. Please try again." for every
failure. This is why a misconfigured Firebase API key restriction broke all new
sign-ups for seven weeks in 2026 without anyone noticing.

### iOS unit tests cannot run

`:shared:iosSimulatorArm64Test` fails at link time with
`ld: framework 'FirebaseCore' not found`. The native Firebase frameworks come
from Swift Package Manager inside the Xcode project, so Gradle cannot see them
when linking a standalone Kotlin/Native test binary. The same tests pass against
the Android target, and the logic under test is pure common code.

### iOS review prompt is a no-op

`requestReviewFlow()` does nothing on iOS, because StoreKit's review request
needs a UIWindowScene that shared code cannot reach.

---

### Orphaned guests

A guest who signs in to an existing account, or uninstalls, leaves an anonymous
Firebase user and its document behind. Nobody can reach them and they are small.
Accepted.

## 11. Platform-specific gotchas

- **The native Android release build is shrunk by R8 from 1.0.10.** Debug builds
  are not, so a missing keep rule only shows up in a release build. Code that is
  reached by name at runtime can fail there without a build error. Test sign-in,
  history and a pass from the internal testing track before every production release.
- **The Xcode project uses `PBXFileSystemSynchronizedRootGroup`.** Any file
  dropped into `iosApp/iosApp/` is automatically in the target with no
  `project.pbxproj` entry. Never use File then Add Files there; just put the file
  in place. Doing otherwise creates duplicates like `PrivacyInfo 2.xcprivacy`.
- **Release signing on iOS is manual**, using the `TrueNorth App Store`
  provisioning profile and an Apple Distribution certificate. Automatic signing
  cannot work because the team has no registered devices.
- **`PrivacyInfo.xcprivacy` declares `NSUserDefaults` under reason `CA92.1`.**
  Required, because five iOS files use `NSUserDefaults`, which Apple classes as a
  required-reason API.
- **Android has two separate icons.** The 512x512 in Play Console is listing art
  only; the home-screen icon comes from the manifest's `android:icon`. Apple has
  no such split, which is why an iOS icon change needs a full rebuild.
- **Xcode build phases never source a shell profile.** The Run Script phase
  resolves `JAVA_HOME` itself, because an exported one only exists in Terminal.

---

## 12. Public-facing URLs and contact details

All four web pages are a GitHub Pages site served from the separate repo
**`DefNotJak/truenorth-privacy-policy`**, which is *not* this repository. Editing
them means editing that repo, and GitHub Pages republishes in about a minute.

| Page | URL | Linked from |
|---|---|---|
| Privacy Policy | `https://defnotjak.github.io/truenorth-privacy-policy/` | App Store Connect privacy field, Play listing, `PrivacyConsentDialog` |
| Terms of Service | `https://defnotjak.github.io/truenorth-privacy-policy/terms-of-service.html` | `PrivacyConsentDialog`, footer of the other pages |
| Delete your account | `https://defnotjak.github.io/truenorth-privacy-policy/delete-account.html` | Play Data safety deletion URL, privacy policy |
| Support | `https://defnotjak.github.io/truenorth-privacy-policy/support.html` | App Store Connect Support URL |

The Support page carries an FAQ (password reset, account deletion, reporting a
wrong answer, what the passes include) and the contact email. Note its title
uses the **App Store** name, "Citizenship Test Canada", while the other three use
the internal name.

### Government links shown inside the app

| URL | Where |
|---|---|
| `https://www.canada.ca/en/immigration-refugees-citizenship/services/canadian-citizenship/test.html` | `InfoScreen`, `SettingsScreen` |
| `https://www.canada.ca/en/immigration-refugees-citizenship/corporate/publications-manuals/discover-canada.html` | Play listing copy |

### Contact

| Purpose | Value |
|---|---|
| In-app feedback, support, data requests | `t.north.apps@gmail.com` (`FEEDBACK_EMAIL` in `SettingsScreen`) |
| EU DSA trader phone, publicly displayed | `+1 647-600-9949` (a voip.ms line forwarding to mobile) |
| EU DSA trader address, publicly displayed | 6-2160 Highway 7, Suite 234, Vaughan, ON L4K 1W6 (a virtual mailbox, deliberately not the home address) |

### Standing rule for these pages

**Every one of them must stay platform-neutral about purchases.** They were
written when only Android existed, and all three originally said purchases were
handled by Google Play Billing. On an iOS listing that invites a **Guideline
3.1.1** question about non-Apple payment, which is a slow and painful rejection.
Wording should name whichever store the app was downloaded from, Google Play on
Android or the App Store on iOS. Check this whenever any of the four is edited.

---

## 13. Maintaining this document

Update it in the same commit as any change to: the question bank's size or
structure, where a piece of data is stored, the free/paid split, pricing or
product IDs, who needs an account and when, the scoring or selection rules, or anything in section 10.

A specification that drifts from the code is worse than none, because it gets
trusted.
