package com.delamain.ops.bridge

import com.delamain.ops.data.ActionTier
import com.delamain.ops.data.ActionType
import com.delamain.ops.data.EvaluatedAction
import com.delamain.ops.data.ProposedAction

object PolicyEngine {

    private val blockedKeywords = listOf(
        "bank", "chase", "wellsfargo", "bofa", "citibank", "venmo", "cashapp",
        "zelle", "paypal", "coinbase", "robinhood", "wallet", "authenticator",
        "1password", "bitwarden", "lastpass", "otp", "verification code", "2fa"
    )

    private val protectedUninstallKeywords = listOf(
        "delamain", "com.delamain.ops", "android.settings", "com.android.vending",
        "com.google.android.gms", "systemui", "samsung.android.dialer"
    )

    fun isPackageBlocked(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return blockedKeywords.any { lower.contains(it) }
    }

    fun isUninstallProtected(appOrPackage: String): Boolean {
        val lower = appOrPackage.lowercase()
        return blockedKeywords.any { lower.contains(it) } ||
            protectedUninstallKeywords.any { lower.contains(it) }
    }

    fun evaluate(action: ProposedAction): EvaluatedAction {
        val combined = "${action.target} ${action.payload} ${action.reason}".lowercase()
        if (blockedKeywords.any { combined.contains(it) }) {
            return EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_3_BLOCKED,
                policyReason = "Blocked by Tier 3 policy: financial, payment, password, or 2FA operations require manual control."
            )
        }

        if (action.type == ActionType.UNINSTALL_APP && isUninstallProtected(action.target)) {
            return EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_3_BLOCKED,
                policyReason = "Blocked by Tier 3 policy: cannot uninstall Delamain or core system/security apps."
            )
        }

        return when (action.type) {
            ActionType.READ_RECENT_SMS,
            ActionType.READ_CALL_LOG,
            ActionType.READ_SCREEN,
            ActionType.SAVE_MEMORY -> EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_1_AUTO,
                policyReason = "Read-only inspection or local memory update."
            )

            ActionType.SEND_SMS,
            ActionType.REPLY_NOTIFICATION,
            ActionType.PLACE_CALL,
            ActionType.OPEN_APP,
            ActionType.TRIGGER_GROK_BOT,
            ActionType.DRIVE_GROK_APP,
            ActionType.INSTALL_PLAY_APP,
            ActionType.UNINSTALL_APP,
            ActionType.UI_TAP_TEXT,
            ActionType.UI_TYPE_TEXT -> EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_2_CONFIRM,
                policyReason = "External communication, Play Store install/uninstall, or live app control requires explicit user approval."
            )

            ActionType.UNKNOWN -> EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_3_BLOCKED,
                policyReason = "Unrecognized action type."
            )
        }
    }
}
