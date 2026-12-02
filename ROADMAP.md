# Delamain roadmap

Delamain is one harness on the phone: Claude is the brain, the phone is the body, and every other AI app (Grok, Grok Bot, ChatGPT, Gemini) is a tool Claude drives with your signed-in accounts.

## Phase 1 — Claude brain (v2.0.0-alpha1) ✅ in progress
- One brain: Anthropic Messages API with native tool use, vision and prompt caching (OpenRouter, Gemini, DeepSeek, xAI and OpenAI keys removed).
- Step loop: Claude acts, sees the result, and keeps going (max 15 steps per request) with a Stop button.
- Approvals: "Just this" or "Whole task". Sends, replies, calls, installs and uninstalls always ask. Banking, payments, password managers and 2FA stay hard-blocked.
- Attach up to 5 photos per message (Android photo picker, no extra permission).
- Multi-line input; Brain tab simplified to API key, model and app setup; restricted-settings hint for sideloaded installs.
- CI builds every branch; only `main` publishes the APK release.

## Phase 2 — Eyes and hands
- Screenshot + UI tree each step (AccessibilityService.takeScreenshot) sent to Claude.
- Full gestures: tap by coordinate/element, long-press, swipe, scroll, back, home, recents, type into focused field.
- Floating mascot overlay (accessibility overlay) that flies to each action, with a one-line narration bubble; tap for reasoning and alternative options.
- Hybrid vision: step mode by default; asks to go live (MediaProjection screen share, change-detected frames) when stuck.
- Editable blocked-apps list replacing keyword matching.

## Phase 3 — Mascot
- Original blocky, friendly character drawn in Compose, warm palette.
- Expressions: idle/happy, listening, thinking, talking (lip-sync to TTS), working, reading, needs-approval, done, error, sleepy.
- Futuristic minimal layout: Home / Activity / Brain.

## Phase 4 — Shared memory and project spaces (GitHub)
- Private `delamain-brain` repo: profile, people, projects, decisions, task log as markdown. On-phone SQLite cache, synced both ways.
- New project → Delamain creates a private GitHub repo from a standard template (README, docs/, tasks.md, decisions.md) and records it in delamain-brain, so every agent works from the same place.
- Uses a fine-grained GitHub token stored only on the phone.

## Phase 5 — App skills (driving other AI apps)
- One playbook per app in delamain-brain/skills/ (grok.md, grok-bot.md, chatgpt.md, gemini.md…): where buttons are, how to switch accounts, start new chats, attach files, read answers, pick models/modes.
- Claude reads the playbook before driving that app and updates it after each run with what worked and what changed.
- "Learn this app" mode: Delamain explores an app's screens with you watching and writes the first draft of its playbook.
- Hand-offs: send a prompt to another assistant, collect its answer, and log it to the project space.
