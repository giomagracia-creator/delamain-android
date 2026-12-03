package com.delamain.ops.bridge

import com.delamain.ops.data.ActionTier
import com.delamain.ops.data.ActionType
import com.delamain.ops.data.EvaluatedAction
import com.delamain.ops.data.ProposedAction

/**
 * Safety rules for everything Claude does on the phone.
 * Tier 1 runs automatically, Tier 2 needs approval (per action or per task), Tier 3 is never allowed.
 */
object PolicyEngine {

    /** Apps Delamain never looks at or touches: banking, payments, crypto, password managers, authenticators. */
    private val builtInBlockedPackages = setOf(
        "com.chase.sig.android", "com.wf.wellsfargomobile", "com.infonow.bofa", "com.citi.citimobile",
        "com.usbank.mobilebanking", "com.td", "com.rbc.mobile.android", "com.bmo.mobile",
        "com.scotiabank.banking", "com.cibc.android.mobi", "com.konylabs.capitalone", "com.ally.MobileBanking",
        "com.venmo", "com.squareup.cash", "com.paypal.android.p2pmobile", "com.zellepay.zelle",
        "com.coinbase.android", "com.robinhood.android", "com.wealthsimple", "com.wealthsimple.trade",
        "com.google.android.apps.walletnfcrel", "com.samsung.android.spay", "com.samsung.android.samsungpass",
        "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.authy.authy",
        "com.x8bit.bitwarden", "com.onepassword.android", "com.lastpass.lpandroid", "com.dashlane"
    )

    /** Whole words that identify financial or security apps by package/app name. */
    private val blockedNameWords = Regex(
        "\\b(bank|banking|credit ?union|authenticator|password ?manager|crypto|coinbase|robinhood|venmo|cash ?app|zelle|paypal|bitwarden|1password|lastpass)\\b",
        RegexOption.IGNORE_CASE
    )

    /** Text that looks like a one-time code or verification flow. Never typed, sent or forwarded. */
    private val secretContent = Regex(
        "\\b(otp|2fa|one[- ]time (pass)?code|verification code|security code|auth(entication)? code|passcode|pin code|cvv|card number)\\b",
        RegexOption.IGNORE_CASE
    )

    private val protectedFromUninstall = setOf(
        "com.delamain.ops", "com.android.settings", "com.android.vending",
        "com.google.android.gms", "com.android.systemui", "com.samsung.android.dialer"
    )

    /** Extra package names the user blocked in the Brain tab. */
    @Volatile
    var userBlockedPackages: Set<String> = emptySet()

    fun isPackageBlocked(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty()) return false
        return builtInBlockedPackages.any { pkg == it.lowercase() || pkg.startsWith(it.lowercase() + ".") } ||
            userBlockedPackages.any { pkg == it.lowercase() } ||
            blockedNameWords.containsMatchIn(pkg.replace('.', ' '))
    }

    fun isUninstallProtected(appOrPackage: String): Boolean {
        val lower = appOrPackage.lowercase()
        return isAppNameBlocked(appOrPackage) || lower == "delamain" || protectedFromUninstall.any { lower.contains(it) }
    }

    private fun isAppNameBlocked(appOrPackage: String): Boolean =
        isPackageBlocked(appOrPackage) || blockedNameWords.containsMatchIn(appOrPackage)

    fun evaluate(action: ProposedAction): EvaluatedAction {
        fun blocked(reason: String) = EvaluatedAction(action, ActionTier.TIER_3_BLOCKED, reason)

        val appTarget = action.type in setOf(
            ActionType.OPEN_APP, ActionType.INSTALL_PLAY_APP, ActionType.UNINSTALL_APP
        )
        if (appTarget && isAppNameBlocked(action.target)) {
            return blocked("Banking, payment, crypto, password and authenticator apps are off-limits. The user handles those.")
        }

        val writesText = action.type in setOf(
            ActionType.SEND_SMS, ActionType.REPLY_NOTIFICATION, ActionType.UI_TYPE_TEXT,
            ActionType.OPEN_APP, ActionType.DRIVE_GROK_APP, ActionType.TRIGGER_GROK_BOT
        )
        if (writesText && secretContent.containsMatchIn(action.payload)) {
            return blocked("That text looks like a password or verification code. Delamain never types, sends or forwards those.")
        }

        if (action.type == ActionType.UNINSTALL_APP && isUninstallProtected(action.target)) {
            return blocked("Delamain won't uninstall itself or core system apps.")
        }

        return when (action.type) {
            ActionType.READ_RECENT_SMS,
            ActionType.READ_CALL_LOG,
            ActionType.READ_SCREEN,
            ActionType.LOOK_AT_SCREEN,
            ActionType.UI_WAIT,
            ActionType.DRAFT_MESSAGE,
            ActionType.READ_APP_SKILL,
            ActionType.READ_NOTIFICATIONS,
            ActionType.LOG_FEEDBACK,
            ActionType.SAVE_APP_SKILL,
            ActionType.SAVE_MEMORY -> EvaluatedAction(action, ActionTier.TIER_1_AUTO, "Looking or remembering only.")

            ActionType.SEND_SMS,
            ActionType.REPLY_NOTIFICATION,
            ActionType.PLACE_CALL,
            ActionType.OPEN_APP,
            ActionType.OPEN_LINK,
            ActionType.TRIGGER_GROK_BOT,
            ActionType.DRIVE_GROK_APP,
            ActionType.INSTALL_PLAY_APP,
            ActionType.UNINSTALL_APP,
            ActionType.UI_TAP_TEXT,
            ActionType.UI_TYPE_TEXT,
            ActionType.UI_TAP_ELEMENT,
            ActionType.UI_TAP_POINT,
            ActionType.UI_SWIPE,
            ActionType.UI_SCROLL,
            ActionType.UI_PRESS_BUTTON -> EvaluatedAction(action, ActionTier.TIER_2_CONFIRM, "Acts on the phone; needs your OK.")

            ActionType.UNKNOWN -> blocked("Unrecognized action.")
        }
    }
}
