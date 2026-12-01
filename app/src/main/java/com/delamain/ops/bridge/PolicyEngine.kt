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

    fun isPackageBlocked(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return blockedKeywords.any { lower.contains(it) }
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

        return when (action.type) {
            ActionType.READ_RECENT_SMS,
            ActionType.READ_CALL_LOG,
            ActionType.SAVE_MEMORY -> EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_1_AUTO,
                policyReason = "Read-only or local memory update."
            )

            ActionType.SEND_SMS,
            ActionType.REPLY_NOTIFICATION,
            ActionType.PLACE_CALL,
            ActionType.OPEN_APP,
            ActionType.TRIGGER_GROK_BOT -> EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_2_CONFIRM,
                policyReason = "External communication or app control requires explicit user approval."
            )

            ActionType.UNKNOWN -> EvaluatedAction(
                action = action,
                tier = ActionTier.TIER_3_BLOCKED,
                policyReason = "Unrecognized action type."
            )
        }
    }
}
