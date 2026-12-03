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

    private data class Param(val name: String, val description: String, val required: Boolean = true, val type: String = "string")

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
            "look_at_screen", ActionType.LOOK_AT_SCREEN,
            "Take a screenshot of the phone and get a numbered list of on-screen elements with their positions. Do this before acting in an app.",
            emptyList()
        ) { ProposedAction(type = ActionType.LOOK_AT_SCREEN, target = "screen") },

        ToolSpec(
            "tap_element", ActionType.UI_TAP_ELEMENT,
            "Tap an element by its [number] from the latest look_at_screen. Set long_press for a press-and-hold.",
            listOf(
                Param("element", "Element number from the latest look", type = "integer"),
                Param("long_press", "Press and hold instead of a tap", required = false, type = "boolean")
            )
        ) {
            ProposedAction(
                type = ActionType.UI_TAP_ELEMENT, target = it.str("element"),
                payload = if (it.str("long_press") == "true") "long" else ""
            )
        },

        ToolSpec(
            "tap_point", ActionType.UI_TAP_POINT,
            "Tap at x,y in screenshot pixels. Use only when the target has no element number.",
            listOf(
                Param("x", "X in screenshot pixels", type = "number"),
                Param("y", "Y in screenshot pixels", type = "number"),
                Param("long_press", "Press and hold instead of a tap", required = false, type = "boolean")
            )
        ) {
            ProposedAction(
                type = ActionType.UI_TAP_POINT, target = "${it.str("x")},${it.str("y")}",
                payload = if (it.str("long_press") == "true") "long" else ""
            )
        },

        ToolSpec(
            "swipe", ActionType.UI_SWIPE,
            "Swipe from one point to another (screenshot pixels), e.g. to dismiss, drag or flip pages.",
            listOf(
                Param("x1", "Start X", type = "number"), Param("y1", "Start Y", type = "number"),
                Param("x2", "End X", type = "number"), Param("y2", "End Y", type = "number")
            )
        ) {
            ProposedAction(
                type = ActionType.UI_SWIPE,
                target = "${it.str("x1")},${it.str("y1")},${it.str("x2")},${it.str("y2")}"
            )
        },

        ToolSpec(
            "scroll", ActionType.UI_SCROLL,
            "Scroll the screen to reveal more content. Direction is where you want to see more: up, down, left or right.",
            listOf(Param("direction", "up, down, left or right"))
        ) { ProposedAction(type = ActionType.UI_SCROLL, target = it.str("direction")) },

        ToolSpec(
            "press_button", ActionType.UI_PRESS_BUTTON,
            "Press a system button: back, home, recents, notifications or quick_settings.",
            listOf(Param("button", "back, home, recents, notifications or quick_settings"))
        ) { ProposedAction(type = ActionType.UI_PRESS_BUTTON, target = it.str("button")) },

        ToolSpec(
            "wait", ActionType.UI_WAIT,
            "Wait for the screen to finish loading, then look again.",
            listOf(Param("seconds", "1 to 8", type = "number"))
        ) { ProposedAction(type = ActionType.UI_WAIT, target = it.str("seconds")) },

        ToolSpec(
            "read_notifications", ActionType.READ_NOTIFICATIONS,
            "Read the most recent incoming notifications (texts, chats, emails) with their reply keys. Only when the task needs them.",
            emptyList()
        ) { ProposedAction(type = ActionType.READ_NOTIFICATIONS, target = "notifications") },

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
            "log_feedback", ActionType.LOG_FEEDBACK,
            "Learn from the user. kind=lesson: a short rule for how to work with them next time (e.g. \"Reply in one line.\"). kind=issue: a pain point or bug they hit (what went wrong, where).",
            listOf(
                Param("kind", "lesson or issue"),
                Param("text", "One short sentence")
            )
        ) { ProposedAction(type = ActionType.LOG_FEEDBACK, target = it.str("kind"), payload = it.str("text")) },

        ToolSpec(
            "read_app_skill", ActionType.READ_APP_SKILL,
            "Read your playbook for an app (where things are, how to do common jobs). It's also added automatically when you open the app.",
            listOf(Param("app", "App name or package, e.g. Grok"))
        ) { ProposedAction(type = ActionType.READ_APP_SKILL, target = it.str("app")) },

        ToolSpec(
            "save_app_skill", ActionType.SAVE_APP_SKILL,
            "Save what you learned about driving an app. mode=add appends one short dated tip (default). mode=replace rewrites the whole playbook (use after a full 'learn this app' exploration: layout, navigation, accounts, how to send prompts, how to read answers, common jobs).",
            listOf(
                Param("app", "App name or package"),
                Param("content", "The tip (add) or the full playbook in markdown (replace)"),
                Param("mode", "add or replace", required = false)
            )
        ) {
            ProposedAction(
                type = ActionType.SAVE_APP_SKILL, target = it.str("app"),
                payload = it.str("content"), accountLabel = it.str("mode").ifBlank { "add" }
            )
        },

        ToolSpec(
            "draft_message", ActionType.DRAFT_MESSAGE,
            "Show the user a draft of a text, reply or email before anything is sent to a real person. Always do this first; only send after the user says send in a later message.",
            listOf(
                Param("channel", "text, reply, email or chat"),
                Param("to", "Recipient name or number"),
                Param("text", "The exact message")
            )
        ) {
            ProposedAction(
                type = ActionType.DRAFT_MESSAGE, target = it.str("to"),
                payload = it.str("text"), accountLabel = it.str("channel")
            )
        },

        ToolSpec(
            "send_sms", ActionType.SEND_SMS,
            "Send an SMS that the user already reviewed as a draft and told you to send.",
            listOf(
                Param("to", "Phone number or exact contact name. Never invent a number."),
                Param("message", "Exact text to send")
            )
        ) { ProposedAction(type = ActionType.SEND_SMS, target = it.str("to"), payload = it.str("message")) },

        ToolSpec(
            "reply_to_notification", ActionType.REPLY_NOTIFICATION,
            "Send a reply to an incoming message using its directReplyKey, only after the user reviewed the draft and said send.",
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
            "Start a phone call the user asked for.",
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
            "open_link", ActionType.OPEN_LINK,
            "Open a link in the right app: https:// pages, geo:0,0?q=PLACE (Maps search), google.navigation:q=PLACE (directions), mailto:, sms: (draft only), tel: (dialer only), market://.",
            listOf(Param("uri", "The full link or URI"))
        ) { ProposedAction(type = ActionType.OPEN_LINK, target = it.str("uri")) },

        ToolSpec(
            "tap_text", ActionType.UI_TAP_TEXT,
            "Tap the on-screen item whose visible text or description matches. Prefer tap_element when you have a number.",
            listOf(Param("text", "Visible text or accessibility label to tap"))
        ) { ProposedAction(type = ActionType.UI_TAP_TEXT, target = it.str("text")) },

        ToolSpec(
            "type_text", ActionType.UI_TYPE_TEXT,
            "Type into the focused text box (tap the box first if needed). Replaces its text unless append is true.",
            listOf(
                Param("text", "Exact text to type"),
                Param("append", "Add to the existing text instead of replacing it", required = false, type = "boolean"),
                Param("press_enter", "Press enter/search/send on the keyboard afterwards", required = false, type = "boolean")
            )
        ) {
            ProposedAction(
                type = ActionType.UI_TYPE_TEXT,
                target = listOfNotNull(
                    "append".takeIf { _ -> it.str("append") == "true" },
                    "enter".takeIf { _ -> it.str("press_enter") == "true" }
                ).joinToString(","),
                payload = it.str("text")
            )
        },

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
            "Open Google Play for an app and tap Install, when the user asked for it.",
            listOf(Param("app", "App name or Play package id"))
        ) { ProposedAction(type = ActionType.INSTALL_PLAY_APP, target = it.str("app")) },

        ToolSpec(
            "uninstall_app", ActionType.UNINSTALL_APP,
            "Uninstall an app, only when the user asked for it.",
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
                                put("type", p.type)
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
