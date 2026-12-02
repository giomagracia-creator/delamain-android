package com.delamain.ops.ai

import com.delamain.ops.ai.ClaudeClient.Companion.str
import com.delamain.ops.data.ActionType
import com.delamain.ops.data.ProposedAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The phone abilities Claude can call. Each tool maps onto an existing [ActionType],
 * so PolicyEngine and the audit log keep working unchanged.
 */
object DelamainTools {

    private data class Param(val name: String, val description: String, val required: Boolean = true)

    private data class ToolSpec(
        val name: String,
        val type: ActionType,
        val description: String,
        val params: List<Param>,
        val toAction: (JsonObject) -> ProposedAction
    )

    private val specs = listOf(
        ToolSpec(
            "save_memory", ActionType.SAVE_MEMORY,
            "Save a durable fact about the user (a project, contact, preference or ops note) so it is remembered in future conversations.",
            listOf(
                Param("category", "One of: project, contact, preference, ops"),
                Param("content", "The fact, in one concise sentence")
            )
        ) { ProposedAction(type = ActionType.SAVE_MEMORY, target = it.str("category"), payload = it.str("content")) },

        ToolSpec(
            "read_screen", ActionType.READ_SCREEN,
            "Read the text currently visible on the phone screen and which app is in front.",
            emptyList()
        ) { ProposedAction(type = ActionType.READ_SCREEN, target = "active_window") },

        ToolSpec(
            "read_recent_sms", ActionType.READ_RECENT_SMS,
            "Read the most recent SMS messages on the phone.",
            emptyList()
        ) { ProposedAction(type = ActionType.READ_RECENT_SMS, target = "sms") },

        ToolSpec(
            "read_call_log", ActionType.READ_CALL_LOG,
            "Read the most recent calls on the phone.",
            emptyList()
        ) { ProposedAction(type = ActionType.READ_CALL_LOG, target = "calls") },

        ToolSpec(
            "send_sms", ActionType.SEND_SMS,
            "Send an SMS. The user always confirms before it is sent.",
            listOf(
                Param("to", "Phone number or exact contact name. Never invent a number."),
                Param("message", "Exact text to send")
            )
        ) { ProposedAction(type = ActionType.SEND_SMS, target = it.str("to"), payload = it.str("message")) },

        ToolSpec(
            "reply_to_notification", ActionType.REPLY_NOTIFICATION,
            "Reply to an incoming message (SMS/RCS/chat app) using its directReplyKey from the context. The user always confirms first.",
            listOf(
                Param("sender", "Who you are replying to"),
                Param("notification_key", "The exact directReplyKey shown in context"),
                Param("message", "Exact reply text")
            )
        ) {
            ProposedAction(
                type = ActionType.REPLY_NOTIFICATION, target = it.str("sender"),
                payload = it.str("message"), notificationKey = it.str("notification_key")
            )
        },

        ToolSpec(
            "place_call", ActionType.PLACE_CALL,
            "Start a phone call. The user always confirms first.",
            listOf(Param("to", "Phone number or exact contact name. Never invent a number."))
        ) { ProposedAction(type = ActionType.PLACE_CALL, target = it.str("to")) },

        ToolSpec(
            "open_app", ActionType.OPEN_APP,
            "Open an installed app by name or package, optionally typing text into its first input box.",
            listOf(
                Param("app", "App name or package, e.g. \"Grok\", \"Messages\", \"com.openai.chatgpt\""),
                Param("type_text", "Optional text to type after it opens", required = false)
            )
        ) { ProposedAction(type = ActionType.OPEN_APP, target = it.str("app"), payload = it.str("type_text")) },

        ToolSpec(
            "tap_text", ActionType.UI_TAP_TEXT,
            "Tap the on-screen button, tab or label whose visible text or description matches.",
            listOf(Param("text", "Visible text or accessibility label to tap"))
        ) { ProposedAction(type = ActionType.UI_TAP_TEXT, target = it.str("text")) },

        ToolSpec(
            "type_text", ActionType.UI_TYPE_TEXT,
            "Type text into the input field on screen.",
            listOf(Param("text", "Exact text to type"))
        ) { ProposedAction(type = ActionType.UI_TYPE_TEXT, target = "input", payload = it.str("text")) },

        ToolSpec(
            "ask_grok_app", ActionType.DRIVE_GROK_APP,
            "Open the Grok app on the phone, optionally switch to one of the user's signed-in accounts, send a prompt and read back what is visible.",
            listOf(
                Param("prompt", "Exact prompt to send to Grok"),
                Param("account_label", "Optional signed-in account name/handle to switch to first", required = false)
            )
        ) {
            ProposedAction(
                type = ActionType.DRIVE_GROK_APP, payload = it.str("prompt"),
                accountLabel = it.str("account_label")
            )
        },

        ToolSpec(
            "install_app", ActionType.INSTALL_PLAY_APP,
            "Open Google Play for an app and tap Install. The user always confirms first.",
            listOf(Param("app", "App name or Play package id"))
        ) { ProposedAction(type = ActionType.INSTALL_PLAY_APP, target = it.str("app")) },

        ToolSpec(
            "uninstall_app", ActionType.UNINSTALL_APP,
            "Uninstall an installed app. The user always confirms first.",
            listOf(Param("app", "Installed app name or package id"))
        ) { ProposedAction(type = ActionType.UNINSTALL_APP, target = it.str("app")) }
    )

    private val byName = specs.associateBy { it.name }

    val definitions: JsonArray = buildJsonArray {
        specs.forEach { spec ->
            add(buildJsonObject {
                put("name", spec.name)
                put("description", spec.description)
                put("input_schema", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        spec.params.forEach { p ->
                            put(p.name, buildJsonObject {
                                put("type", "string")
                                put("description", p.description)
                            })
                        }
                    })
                    put("required", buildJsonArray {
                        spec.params.filter { it.required }.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.name)) }
                    })
                })
            })
        }
    }

    /** Converts a tool call into a ProposedAction, or null if Claude named an unknown tool. */
    fun toAction(call: ToolCall): ProposedAction? =
        byName[call.name]?.toAction?.invoke(call.input)?.copy(toolUseId = call.id, reason = call.name)
}
