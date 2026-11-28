package io.github.xnick417x.hatch.feature.onboarding

// The steps of the first-run introduction, in the order they are shown.
enum class OnboardingPage { WELCOME, HOW_IT_WORKS, STORAGE, NOTIFICATIONS, READY }

// Android 13 is the first version where apps have to ask before posting notifications.
internal const val NOTIFICATION_PERMISSION_SDK = 33

// Which pages a device sees. Before Android 13 notifications are allowed by default, so a page asking for them would only confuse.
fun onboardingPages(sdkInt: Int): List<OnboardingPage> =
    OnboardingPage.entries.filter { it != OnboardingPage.NOTIFICATIONS || sdkInt >= NOTIFICATION_PERMISSION_SDK }

// The archive kinds the welcome page lists.
enum class FormatLabel { ZIP, SEVEN_ZIP, RAR, TAR, TAR_GZ, TAR_XZ, SPLIT }

// RAR support is a build option of the engine, so it is only advertised when the engine has it.
fun supportedFormats(rar: Boolean): List<FormatLabel> =
    FormatLabel.entries.filter { it != FormatLabel.RAR || rar }

// Whether the person may move past a page. Storage access is the one step that needs an answer: either the permission, or an explicit "Not now" so they have read what they lose.
fun canAdvance(page: OnboardingPage, storageGranted: Boolean, storageDeferred: Boolean): Boolean =
    page != OnboardingPage.STORAGE || storageGranted || storageDeferred

// Android never says outright that a permission was refused for good. After we have asked at least once, a refusal with no rationale to show means the system dialog will not appear again and only the settings page can help.
fun notificationsBlocked(granted: Boolean, asked: Boolean, showRationale: Boolean): Boolean =
    !granted && asked && !showRationale
