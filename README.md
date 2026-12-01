# Delamain Ops — Samsung Galaxy S25 Ultra Multi-AI Harness

A **100% on-phone native Android (Kotlin + Jetpack Compose)** operations assistant modeled after a Head-of-Operations AI. It unifies **Claude, Grok, Grok Bot, ChatGPT, and DeepSeek** behind a single voice + holographic interface with **shared persistent memory**, **SMS/RCS & call controls**, an **Accessibility app bridge**, and **3-tier safety guardrails**—no home PC or VPN required.

---

## Features (v1.0)

- **120Hz Holographic Delamain Core (`HologramAvatar.kt`):** Procedural cyan holographic avatar reacting to Idle, Listening, Thinking/Council, Speaking, and Tier-2 Approval states (with an easy drop-in upgrade path for custom `.mp4` face clips).
- **Unified Multi-AI Orchestrator (`DelamainOrchestrator.kt`):** One **OpenRouter** API key stored encrypted in Android Keystore (`SecureVault.kt`) powers:
  - **Auto-Delegate Mode:** Routes each task to the optimal specialist sub-core.
  - **Council Consensus Mode:** Queries Claude, Grok, ChatGPT, and DeepSeek in parallel, then synthesizes one unified recommendation (with expandable sub-core reports).
  - **Grok Bot Support:** Supports custom Grok Bot system personas, optional direct webhook URLs, or launching the on-device Grok app.
- **Shared Persistent Memory (`DelamainDatabase.kt`):** Local SQLite database storing projects, contacts, preferences, captured incoming messages, and safety audit logs—injected into every AI call so you never repeat yourself.
- **Galaxy S25 Ultra Phone Bridge:**
  - `PhoneBridge.kt`: Native SMS read/send (`SmsManager`), Call Log reading, Contacts lookup, and Dialer/Call launching.
  - `DelamainNotificationListener.kt`: Captures incoming SMS/RCS/app messages and caches `RemoteInput` direct-reply handles for RCS replies.
  - `DelamainAccessibilityService.kt`: Foundation for reading active non-sensitive screens and interacting with third-party apps (e.g., Grok/Claude apps).
  - `DelamainForegroundService.kt`: Lightweight persistent service to resist Samsung One UI background throttling.
- **3-Tier Safety Engine (`PolicyEngine.kt`):**
  - **Tier 1 (Auto):** Read-only checks & saving memory.
  - **Tier 2 (Confirm First):** Sending SMS/RCS, placing calls, opening/driving apps (requires explicit Approve tap).
  - **Tier 3 (Hard-Blocked):** Banking, payments, password managers, and 2FA/OTP codes.

---

## Automated APK Build & Vercel Download Portal

### 1. Push to GitHub (Auto-Builds Your `.apk`)
1. Create a new GitHub repository (e.g., `delamain-android`).
2. Push this folder to the `main` branch.
3. GitHub Actions (`.github/workflows/build-apk.yml`) automatically installs JDK 17 + Gradle 8.9, compiles `delamain-ops-latest.apk`, and publishes it to **GitHub Releases (`latest`)**.

### 2. Deploy the 1-Tap Portal to Vercel
1. In `portal/index.html`, replace `YOUR_GITHUB_USERNAME/delamain-android` with your actual GitHub `username/repo`.
2. Import the GitHub repo in **Vercel** and set the **Root Directory** to `portal`.
3. Open your live Vercel URL on your **Samsung Galaxy S25 Ultra** and tap **DOWNLOAD LATEST .APK**.

### 3. First-Time Setup on Your Galaxy S25 Ultra
1. Install the downloaded `.apk` (enable *Install unknown apps* for your browser when prompted).
2. Open **Delamain Ops -> Setup**.
3. Paste your **OpenRouter API Key** (from [openrouter.ai/keys](https://openrouter.ai/keys)) and tap **Save AI & Vault Settings**.
4. Tap buttons **1 through 4** in the S25 Ultra Bridge Setup section (SMS/Calls/Mic, Notification Access for RCS, Accessibility Service, and One UI Battery -> **Unrestricted**).
