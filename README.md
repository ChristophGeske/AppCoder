# 📱 AppCoder: Turn Your App Ideas into Reality – Right On Your Phone!

**AppCoder** is a mobile Android app that empowers you to build your own native Android apps directly on your phone — no programming experience required! Describe your app in plain English (or by voice), and AppCoder builds, tests, and packages a real Android APK right on your device.

---

## 🚀 Get Started with AppCoder v2.1 (Alpha)

This video shows the background initial setup and building a first app from scratch. First-time setup runs automatically in the background (~10–15 minutes while you use other apps), and subsequent app builds typically take ~1–3 minutes.

<!-- TODO: Replace YOUR_NEW_VIDEO_ID with your new YouTube video ID -->
[![AppCoder - Setup & First App Build (Video Coming Soon)](https://img.youtube.com/vi/YOUR_NEW_VIDEO_ID/maxresdefault.jpg)](https://www.youtube.com/watch?v=YOUR_NEW_VIDEO_ID)

1. **⬇️ Download the APK:**
   - Go to the **[latest release page](https://github.com/ChristophGeske/AppCoder/releases)**.
   - Download **`app-arm64-v8a-release.apk`** (the single APK for modern 64-bit Android 9+ phones).

2. **⚙️ Automatic Background Setup:**
   - Launch AppCoder and grant the requested permissions (including Notifications).
   - AppCoder installs JDK 17 + Android SDK 34 and pre-warms the Gradle build cache automatically in the background. You can switch apps or lock your phone — a **"✅ AppCoder Setup Complete"** notification will pop up when it's ready.

3. **💬 Pick Your AI Mode (No API Key Required!):**
   - **AI Chat / Subscription Mode (Recommended Default):** Use your existing free or paid chat apps (**Gemini, ChatGPT, Claude, Google AI Studio**, or **any other AI chat**) via copy & paste. No API key or billing account needed.
   - **Direct API Mode (Optional):** If you prefer automated API calls, you can enter an API key (e.g., from [Google AI Studio](https://aistudio.google.com/apikey), Groq, OpenAI, Anthropic, or xAI) under **⚙ Settings**.

4. **🤓 Start Simple & Iterate:**
   - Start with a clean core version (e.g., a utility, tracker, or 2D game), build & test it, then add features step-by-step using **Modify**.

5. **📲 In-App Updates:**
   - AppCoder checks GitHub Releases automatically and lets you know inside the app when a newer version is available.

---

## 💡 What is AppCoder?

AppCoder transforms your plain-English descriptions into real, native Kotlin Android apps right on your phone using your favorite AI models (**Gemini, ChatGPT, Claude, Google AI Studio**, or **any other AI chat**—plus optional direct API access).

**Who is AppCoder for?**
- **Non-programmers:** Create working Android apps without subscriptions, computers, or coding knowledge — and share clean APKs directly with friends.
- **Experienced Developers:** Rapidly prototype ideas on the go, import GitHub repos, or export generated Android Studio projects to your desktop later.

**Key Capabilities:**
- **AI Chat Mode (Recommended Default):** Works directly with your existing free or paid chat apps (**Gemini, ChatGPT, Claude, AI Studio**, or **General / Any Chat**). AppCoder formats prompts automatically, hands off to your chat app, parses the reply, and compiles the APK locally on-device.
- **Direct API Mode (Optional):** Supports direct API calls (Google Gemini, Groq, OpenAI, Anthropic, xAI) with free live model discovery (0 tokens), custom model IDs, and a daily request counter. *(Note: Chat Mode currently offers better models and reliability for most free users.)*
- **Unattended Background Setup & Cache Pre-Warming:** First-time toolchain installation and initial Gradle dependency caching run automatically in the background with a wake-lock and notify you once AppCoder is ready — making your very first real app build much faster.
- **Voice Dictation, Custom Assets & Auto Vector Logos:** Describe apps by voice, attach your own images, sounds, music, or logos via **🖼 Assets** (automatically wired into the AI prompt), and let the AI design an editable vector launcher icon automatically.
- **Automated Unit Testing (Optional):** Runs AI-generated JUnit 4 unit tests right after compilation to catch logic bugs before installation, routing failures directly back to the AI Error Box (or letting you install anyway).
- **Runtime Crash & Logcat Capture (Dev Bridge):** Dev builds include an optional floating **AI Fix** button and crash reporter that sends runtime stack traces and Logcat logs straight back into AppCoder so the AI can fix crashes, not just compile errors.
- **Share Clean APKs & Editable Project Bundles:** Export friend-ready APKs with Dev Bridge stripped out via WhatsApp, Telegram, or Quick Share — or export/import full editable project bundles and **GitHub repositories**.
- **Realistic Complexity & Safe Rollbacks:** Utilities, trackers, sensor tools, and 2D games (like Snake or Tetris) often work on the first try. Larger apps work best step-by-step, backed by automatic verified version snapshots (`_v1`, `_v2`, …) for 1-tap rollbacks.

---

## ✨ Alternatives / Existing Tools

The space of programming helpers that use LLMs is relatively new and rapidly becoming crowded, as LLMs and programming are a natural match. The performance of LLMs on programming and math tasks is expected to improve significantly, with some experts predicting that all coding tasks will eventually be handled by LLMs. The main reason for this is that code can be automatically generated and checked, which results in lots of synthetic data available for training these LLMs.

The most well-known tools are IDEs with advanced LLM and agent integrations, designed to help both professional and beginner programmers generate better code more efficiently. Cursor and Copilot might be the most prominent examples, with many more being available. This project is similar to that idea, with the difference of running on the phone, being focused on Android alone, and being completely free and open source.

In contrast to programming helpers, no-code tools receive less attention, likely due to LLMs’ current limitations in common sense reasoning, which still requires human oversight. Currently, LLMs perform best at low-level tasks but are increasingly capable of implementing entire features. Non-programmers, who can manage higher-level design and testing, are becoming more effective collaborators for guiding these more capable LLMs. As LLMs continue to improve, a growing share of apps will be developed by non-programmers.

The focus of the AppCoder project is to target these non-programmers. Coding directly on a phone is not ideal when direct inline code modification is required, so professional developers will likely use a standard IDE instead. A desktop IDE is generally more powerful and flexible, but a phone-based IDE offers ease of use—and combined with an LLM that handles the coding, quickly building apps on mobile devices becomes possible.

### 📱 Alternative App Creation Tools

### Phone-First Projects (Build Directly on Your Phone)

#### Open-Source
*It's awesome to see a growing open-source community exploring how to build apps directly on mobile devices. Each of these projects takes a clever, distinct approach worth checking out:*

- **[iappyxOS](https://github.com/iappyx/iappyxOS)** — An open-source (MIT license) on-device Android app builder that independently arrived at the same conclusion as AppCoder: making manual copy-paste into any AI chat (Claude, ChatGPT, Gemini) the recommended default. Instead of compiling native Kotlin/Java projects, it injects AI-generated HTML/JS into a pre-built WebView shell APK with 37 native hardware bridges (camera, GPS, NFC, BLE, SQLite, widgets) and signs it on-device for near-instant builds.
- **[VibeApp](https://github.com/Skykai521/VibeApp)** — An open-source Android app that generates, compiles, and installs native Java + XML APKs (without full Kotlin/Gradle projects). Includes a version history with undo snapshots and very quick setup times compared to AppCoder, though it requires an API key or a local Ollama server to run.
- **[Mobile Harness](https://github.com/techjarves/Mobile-Harness)** — Open-source Android coding IDE running a rootless Ubuntu (PRoot) subsystem on-device with CLI coding agents (Claude Code, DeepSeek, Antigravity). Primarily focused on general developer workflows (Linux terminal, Node.js/Python/C++/PHP, and live web app previews), with an optional downloadable Android toolchain that can also compile and install APKs on-device. Unlike AppCoder's dedicated non-coder Kotlin workflow, it requires API keys or CLI accounts and is aimed at developers.

#### Closed-Source
- **[Essential Apps Beta (Nothing Phone)](https://playground.nothing.tech/apps)** — Nothing Phone-exclusive AI widget builder. Moved from a web tool into a dedicated native mobile app on Nothing phones in July 2026 and remains in beta (as of Oct. 2026), generating customizable homescreen widgets connected to native apps like calendar, camera, and gallery. More info can be found [here](https://nothing.community/en/d/52739-essential-apps-enters-beta) and in the [October 2026 update](https://nothing.community/d/63586-essential-apps-update-october-2026).
- **[Vibecode](https://www.vibecodeapp.com/)** — Closed-source AI app builder with a dedicated iPhone/iPad app (plus desktop/web) for creating native SwiftUI iPhone apps, React Native mobile apps, and web apps directly from your phone (compiled in the cloud).

### Desktop-Assisted Mobile Builders (Phone Remote + Computer)
- **[Bitrig](https://bitrig.com/)** — Closed-source Mac app (requires an Apple Silicon Mac and Xcode) that builds native Swift apps for Apple platforms using your own Claude/ChatGPT subscription or coding agents, paired with an optional iPhone/iPad remote app (`Bitrig Remote`) for building on the go.
- **[Kiwimake (AnyAppAgent)](https://github.com/maddada/AnyAppAgent)** — An open-source (MIT-licensed) companion setup where your PC runs Claude Code, compiles the APK, auto-fixes build failures, and pushes the finished app straight back to your phone (requires a companion computer rather than building standalone on-device).

### 💻 Alternative Full IDEs or Software (mostly focused on programmers, some at casual users too)

#### AI-Native Desktop IDEs & Code Editors
- **[Alibaba's Qoder](https://qoder.com/)** — Agentic coding platform and desktop IDE with repo-wide context, CLI, and cloud agents.
- **[Athas Code Editor](https://athas.dev/)** — Lightweight open-source Rust code editor with built-in Git, terminal, and multi-agent support.
- **[Cursor](https://www.cursor.com/)** — VS Code-based desktop IDE with AI autocomplete, chat, and multi-file agents.
- **[Google Antigravity](https://antigravity.google.com/)** — Google's agent-first desktop IDE for coding workflows.
- **[Trae](https://www.trae.ai/)** — ByteDance's AI-native desktop IDE featuring built-in coding agents.
- **[Void](https://voideditor.com/)** — **Discontinued (June 2026):** Former open-source VS Code fork supporting local models and bring-your-own API keys; the GitHub repository is archived and deprecated.
- **[Windsurf (now Devin Desktop by Cognition)](https://devin.ai/desktop)** — Rebranded from Windsurf to Devin Desktop in June 2026; Cognition's AI-native desktop IDE for managing local and cloud coding agents.
- **[Zed](https://zed.dev/)** — High-performance Rust code editor with native AI editing and agent integration.

#### IDE Extensions & Plugins
- **[Augment Code](https://www.augmentcode.com/)** — AI coding assistant and agent plugin built for large codebases.
- **[Cline](https://cline.bot/)** — Open-source autonomous coding agent extension for VS Code.
- **[Gemini Code Assist](https://codeassist.google/)** — Google's AI code completion and chat plugin for major IDEs.
- **[GitHub Copilot](https://github.com/features/copilot)** — AI autocomplete, chat, and coding agent integrated across editors and GitHub.
- **[Junie](https://jb.gg/try_junie)** — JetBrains' integrated AI coding agent for IntelliJ-family IDEs.
- **[Kilo Code](https://kilocode.ai/)** — Open-source, multi-model coding agent for VS Code, JetBrains, CLI, and cloud.
- **[Roo Code](https://github.com/RooCodeInc/Roo-Code)** — **Discontinued (May 15, 2026):** Former open-source VS Code coding agent extension; Cloud/Router services closed and the GitHub repository is archived.
- **[Zoo Code](https://github.com/Zoo-Code-Org/Zoo-Code)** — Open-source community continuation of Roo Code maintained after Roo Code's shutdown.

#### Terminal & CLI Coding Agents
- **[Aider](https://aider.chat/)** — Open-source terminal pair-programming tool with Git-aware edits (maintenance has slowed since May 2026).
- **[Claude Code](https://www.anthropic.com/claude-code)** — Anthropic's terminal-native agentic coding tool.
- **[Gemini CLI](https://github.com/google-gemini/gemini-cli)** — Google's open-source terminal coding agent.
- **[GitHub Copilot CLI](https://github.com/github/copilot-cli)** — GitHub's terminal-based AI coding agent.
- **[Goose](https://github.com/block/goose)** — Open-source extensible local developer agent by Block.
- **[Open Code](https://github.com/anomalyco/opencode)** — Open-source, provider-agnostic terminal and desktop coding agent.
- **[Pi](https://pi.dev/)** — Minimalist open-source terminal coding harness supporting 15+ providers and branching session trees.
- **[Qwen Code](https://github.com/QwenLM/qwen-code)** — Open-source terminal coding agent from Alibaba's Qwen team.
- **[Warp Code](https://www.warp.dev)** — AI-powered terminal and agentic coding environment with inline diffs.

#### Prompt-to-App Builders (Web & Mobile)
- **[a0.dev](https://a0.dev/)** — Cloud AI mobile builder (with a companion preview app) that generates React Native/Expo apps for iOS, Android (APK & Play Store), and web.
- **[Anything (CreateAnything)](https://www.createanything.com/)** — Similar website also using the Expo Go App. They allow you to choose modern coding models like Claude Sonnet, with a free tier for the first few apps, though in my testing a Tetris app struggled despite long generation times.
- **[Base44](https://base44.com/)** — Prompt-to-product web app builder with built-in database, auth, and hosting.
- **[Bolt](https://bolt.new/)** — Browser-based prompt-to-app platform for generating and running full-stack web apps.
- **[Dreamflow (by FlutterFlow)](https://dreamflow.app/)** — A visual and AI-agent builder for Flutter mobile apps (Android, iOS, and web) with real-time preview and full Flutter code export.
- **[Dyad](https://www.dyad.sh/)** — Free, local, open-source desktop AI app builder supporting cloud APIs and local models.
- **[Emergent](https://app.emergent.sh/landing)** — Prompt-to-app builder for full-stack web and mobile apps.
- **[Firebase Studio](https://firebase.studio/)** — **Discontinued (sunsetting March 22, 2027):** New workspace creation and signups closed June 22, 2026; Google directs users to Google AI Studio and Google Antigravity.
- **[Kiki.dev (formerly Appacella)](https://www.kiki.dev/)** — **Discontinued:** New project creation has ended and existing users can only open or export older projects. Previously a closed-source website for coding smartphone apps using the [Expo Go App](https://play.google.com/store/apps/details?id=host.exp.exponent).
- **[LingGuang](http://www.lingguang.com/)** — Ant Group's multimodal AI assistant (mobile app and web) that generates small interactive in-chat mini-apps ("Flash Apps") from plain descriptions.
- **[LocalSite-ai](https://github.com/weise25/LocalSite-ai)** — Open-source local web page and UI generator supporting Ollama, LM Studio, and cloud APIs.
- **[Lovable](https://lovable.dev/)** — Chat-driven full-stack web app builder with live previews and GitHub sync.
- **[MeDo](https://medo.dev/)** — Prompt-to-product builder for web and mobile apps with built-in backend, database, and hosting.
- **[Newly (formerly Natively)](https://newly.app/)** — Cloud AI website focused on generating React Native (Expo) mobile apps for iOS and Android.
- **[Replit](https://replit.com/ai)** — Browser-based coding environment with integrated AI app building and deployment.
- **[Rork](https://rork.com)** — Closed-source website for coding smartphone apps. Previously used the [Expo Go App](https://play.google.com/store/apps/details?id=host.exp.exponent), and moved new projects to native Swift (iOS) and native Kotlin (Android) tested on cloud simulators, with Android APK installs via QR code.
- **[Superapp](https://superapp.dev/)** — Browser and macOS AI builder for native Swift apps across Apple platforms (iPhone, iPad, Watch, Mac) plus matching websites, with automated App Store publishing.
- **[Vercel's v0](https://www.v0.app)** — Prompt-to-UI and full-stack web app generator tailored for Next.js and Vercel.
- **[Zoer](https://zoer.ai/)** — No-code full-stack web app generator with built-in database, authentication, and AI assistant.

#### Autonomous & Multi-Step Software Agents
- **[Abacus.ai Deep Agent](https://deepagent-desktop.abacus.ai/)** — General autonomous agent that builds full-stack apps, dashboards, and scheduled workflows.
- **[Blitzy](https://blitzy.com/)** — Enterprise autonomous software platform using long-horizon agents to build and validate large codebases.
- **[Devin by Cognition](https://app.devin.ai/)** — Autonomous cloud software engineer for end-to-end feature development and bug fixes.
- **[Factory AI](https://app.factory.ai/)** — Enterprise coding agents ("Droids") that plan, edit, test, and open PRs across IDE, CLI, and Slack.
- **[Google's Jules](https://jules.google.com)** — Asynchronous cloud coding agent that clones GitHub repos, writes fixes, and opens PRs.
- **[Manus](https://manus.im/guest)** — General-purpose autonomous cloud agent capable of coding, testing, and deploying apps.
- **[OpenAI Codex](https://developers.openai.com/codex)** — OpenAI's cloud and CLI software-engineering agent for parallel coding tasks.
- **[OpenHands](https://github.com/OpenHands/openhands)** — Open-source platform for autonomous AI software-development agents.
- **[Replit Agent 4 (formerly Replit Agent 3)](https://replit.com/)** — Replit's autonomous agent with parallel sub-agents and a design canvas for building web and mobile apps.
- **[Z-AI's GLM Coding](https://chat.z.ai/)** — Z.ai's coding-focused GLM models and agentic workspace that builds, lints, and tests projects live.

---

## 🛠️ For Developers: Building AppCoder from Source

This section is for those who want to compile AppCoder from its source code. **If you just want to use AppCoder, download the pre-built APK from Releases instead.**

1. **Clone this repository.**
2. **Connect your Android smartphone** to your computer.
3. **Open in Android Studio** (tested with **Android Studio Meerkat 2024.3.2**, **Gradle JDK: JDK 21**).
4. **Run tests or build:**
   - Unit tests: `./gradlew :core:app:testDebugUnitTest`
   - Release APK (`arm64-v8a`): configure signing and build the `release` variant.
5. **Troubleshooting:**
   - **Gradle build fails in Android Studio:** Retry the Gradle sync/build once.
   - **Generated app build fails during initial phone setup:** Uninstall and reinstall AppCoder to reset the local SDK toolchain cleanly.

---

## ⚙️ How AppCoder Works (The 4-Phase Pipeline)

AppCoder guides you through four focused phases (**Project Hub → Describe → Paste AI Code → Fix Error**) and defaults to a **One-Shot** strategy (generating the whole app in one reply, with optional multi-batching in **⚙ Settings** for very large projects):

### 1. Context Gathering 📂
- **New Apps:** AppCoder creates a standard Android/Gradle Kotlin skeleton project (`compileSdk 34`, `minSdk 21`, `targetSdk 34`) on your phone, including any user-attached images/audio from **🖼 Assets**.
- **Existing & Imported Apps:** AppCoder scans your project directory (or imported GitHub repo / bundle), skipping build folders and bundling only your actual source files (`.kt`, `.xml`, `.gradle`).

### 2. AI Code Generation 🧠
- **Chat / Subscription Mode (Default):** AppCoder bundles your prompt, project files, attached assets, and lightweight `===APPCODER_START===` file markers into your clipboard and hands off to your chosen chat app. Guardrails catch wrong-field pastes or accidental prompt echoes before touching any files.
- **Direct API Mode (Optional):** Sends the context directly using a strict JSON Schema, with automatic downgrade prompts on HTTP 429/503 errors.

### 3. Code Application, On-Device Build & Auto-Tests 💾
AppCoder applies the files (full writes, surgical patches, or deletions), optionally injects **Dev Bridge** for crash/Logcat capture, compiles the APK via the local ARM64 Gradle toolchain, and optionally runs generated **JUnit 4 unit tests** automatically before installing.

### 4. Install, Fix Loop & Clean Export 🛠️
- **✅ If build & tests succeed:** AppCoder saves a verified version snapshot (`_v1`, `_v2`, …) only when code actually changed, prompts to install the APK (even over other apps if overlay permission is enabled), and lets you export a clean **Shareable APK** (without Dev Bridge) or an **Editable Project Bundle**.
- **❌ If the build, tests, or runtime app fail:** Compiler errors, test failures, or Dev Bridge crash logs are routed directly into the **Fix Error** phase so you can send a targeted fix prompt back into your existing AI chat thread (or run API Auto-Fix).

```text
[ Project Hub ] ──▶ [ Describe App / Voice / Assets ] + [ Project Files ]
                                 │
                ┌────────────────┴────────────────┐
                ▼                                 ▼
      💬 AI Chat Mode (Default)          🌐 Direct API Mode
      (Copy prompt → Chat App →          (JSON Schema + Auto-
       Paste ===APPCODER_START===)        Downgrade on 429/503)
                └────────────────┬────────────────┘
                                 ▼
                💾 Files Written + Optional Dev Bridge
                                 │
                                 ▼
              ⚙️ Gradle On-Device Build + Optional Unit Tests
                  ┌──────────────┴──────────────┐
                  ▼                             ▼
       ❌ Build / Test / Crash          ✅ Build Succeeds
                  │                             │
                  ▼                             ▼
         [ Fix Error Phase ]            Save _vN Snapshot
       (Thread Fix Prompt / API         ──▶ Install APK
            Auto-Fix Loop)              ──▶ 📤 Export Clean APK / Bundle
```

### 🗺️ Where to Find Things in the Code

| I want to change... | Look at |
|---|---|
| Background initial setup, wake-lock & headless Gradle cache warm-up | `appcoder/setup/SetupForegroundService.kt`, `dialogs/ai/GradleCacheWarmupLauncher.kt`, `activities/OnboardingActivity.kt`, `activities/TerminalActivity.kt`, `terminal/IdeTerminalSessionClient.kt` |
| Main 4-phase AI screen, prompt placeholder & theme | `dialogs/FileEditorActivity.kt`, `dialogs/ai/ScrollablePlaceholderHelper.kt`, `res/layout/activity_file_editor.xml`, `res/values/colors_appcoder.xml`, `res/values/styles_appcoder.xml` |
| 4-phase UI controllers (Project Hub, Browser/Chat flow, Phase switching, Intents, Scroll) | `dialogs/ai/FileEditorProjectController.kt`, `FileEditorBrowserFlowController.kt`, `FileEditorSpotlightHelper.kt`, `FileEditorIntentHandler.kt`, `FileEditorScrollController.kt` |
| Voice dictation, user media assets & GitHub/bundle import-export | `dialogs/ai/FileEditorMediaAndImportDelegate.kt`, `dialogs/ai/AssetManagerHelper.kt` |
| Chat / Subscription Mode prompts, `===APPCODER_START===` parser & guardrails | `dialogs/ai/BrowserAiBridge.kt` |
| Model Picker sheet, Settings dialog, Onboarding, Hints & In-App Updates | `dialogs/ai/ModelPickerSheet.kt`, `AiAdvancedSettingsDialog.kt`, `AiOnboardingDialog.kt`, `AppCoderHintDialog.kt`, `AppCoderUpdateManager.kt` |
| Persistent settings, per-version drafts, batch state & cached live models | `dialogs/ai/AppCoderSettingsStore.kt` (`SharedPreferences "GeminiPrefs_AppCoder_VM"`) |
| Clean shareable APK export (strips Dev Bridge & shares via Android Sharesheet) | `dialogs/ai/ApkShareHelper.kt` |
| Automated post-build unit testing coordinator | `appcoder/testing/AutoTestFlowCoordinator.kt`, `appcoder/testing/AutoTestConfig.kt` |
| Screen state, browser apply pipeline & ViewModel bridge | `dialogs/FileEditorViewModel.kt`, `dialogs/ViewModelFileEditorBridge.kt` |
| API workflow coordinator, HTTP client & live model discovery | `dialogs/GeminiWorkflowCoordinator.kt`, `dialogs/GeminiHelper.kt`, `dialogs/ai/AiModelCatalog.kt`, `dialogs/ai/AiPayloadHelper.kt` |
| File scanning, writing, patching & Dev Bridge injection | `dialogs/ProjectFileUtils.kt`, `dialogs/ProjectOperationsHandler.kt` |
| Editor build orchestration, AI split panel, warm-up & build outcome delegates | `activities/editor/EditorHandlerActivity.kt`, `EditorAiSplitPanelController.kt`, `EditorWarmupCoordinator.kt`, `EditorBuildOutcomeCoordinator.kt`, `handlers/EditorBuildEventListener.kt` |
| Entry from home screen & external-chat return handling | `activities/MainActivity.kt` |
| HTTP/JSON libraries | `core/app/build.gradle.kts` (OkHttp 4.10.0; Android `org.json`) |

---

## 🔮 Future Ideas & Development Roadmap

This section outlines a roadmap of potential improvements and features for AppCoder — from near-term engineering goals to ambitious long-term experiments.

**🧠 Context, Memory & Version Control**
- **Git-Backed Diffs & Persistent History:** Integrate Git under the hood so the AI tracks clean diffs, past fixes, and full project history across sessions instead of resending entire files every time.
- **Smart Context Resets ("Roguelite Restarts"):** Detect when an LLM gets stuck optimizing a broken path, automatically start a fresh context window, and carry over only the verified working state and lessons learned so far.
- **Line-Numbered & Targeted Code Patching:** Send temporary line numbers or method-level anchors so models can output minimal, exact edits instead of rewriting whole files—cutting token usage and generation time.
- **Prompt Caching & Summarized Context:** Cache unchanged project files and summarize long error logs with a fast model before handing them to a larger model.
- **Feature & Ticket Graph:** Maintain a structured graph/checklist of requested features and past ideas so neither the user nor the AI forgets requirements across iterations.

**🤖 Smarter Generation & Multi-Model Strategies**
- **Automated Chat-App Handoff:** Optional on-device automation to open your chosen AI chat app, paste the prompt, and retrieve the reply automatically—removing manual copy-paste friction in Chat Mode.
- **Conservative Multi-Model Routing:** Let fast, cheap models draft boilerplate and apply patches while reserving stronger models for architecture planning, critical bug reviews, or escalating only when smaller models get stuck.
- **Cross-Provider Consensus & Parallel Builds:** Run tricky tasks across multiple models (e.g., Google, OpenAI, Anthropic) in parallel, run fast automated checks on each branch, and keep only the working version.
- **Automated Model Benchmarking & Routing:** Run background test suites across models and prompts to track real build/runtime success rates (an internal ELO) and recommend or auto-select the best model for each task.
- **Deterministic Hooks & Custom Project Rules:** Run programmatic checks (linters, schema validation, and reusable rules like preventing screen-rotation crashes) before wasting LLM tokens.
- **Scoped Editing Modes:** Let users restrict the AI to specific layers (e.g., *"only edit UI/visuals, lock core logic"*) for safer, more predictable modifications.

**🔧 Automated Testing & Security**
- **On-Device UI Testing Agent (App MCP / Overlay):** An automated testing overlay that launches the generated app, taps through screens, verifies interactive elements, and feeds failures straight back to the AI before stripping test hooks for release.
- **Visual Before/After & Onion-Skin Diff:** Side-by-side slider and pixel-highlight comparison of app screenshots before and after an AI change, plus letting users circle broken UI areas on a screenshot to request fixes.
- **Android Keystore Encryption:** Encrypt saved API keys with hardware-backed Android Keystore (AES-256-GCM).
- **Pre-Build Static, Security & Performance Checks:** Catch common issues (security flaws, missing permissions, memory leaks, infinite loops) before compiling or deploying.

**💡 User Experience & Creation Flow**
- **Interactive Brainstorming & Planning Mode:** Chat with the AI to refine an idea, break complex apps into an interactive feature board, and estimate complexity before starting the first build.
- **Fast Live Preview & Cloud Build Option:** Preview UI changes rapidly (e.g., via a lightweight web/HTML prototype) before committing to a full Gradle compile, plus optional cloud build offloading for slower phones.
- **Screenshot & Wireframe Input ("Draw-a-UI"):** Attach UI sketches or screenshots directly to prompts to guide layout generation.
- **Adaptive Skill Levels & Learning Mode:** Adjust explanations and controls for beginners vs. developers—including an educational mode that explains how your generated app's code works in plain language.
- **Real-Time Cost, Time & Usage Insights:** Estimate and display actual API cost, latency, and token usage per generation and per app.

**🚀 Templates, Capabilities & Ecosystem**
- **Starter Blueprints & Verified Sensor Modules:** One-tap starter blueprints and pre-tested building blocks for phone sensors (camera, GPS, gyroscope) and common app skeletons.
- **Community Remix Hub:** Discover and remix community-shared AppCoder project bundles directly on your phone.
- **Existing-App Discovery:** Optionally check if a well-built existing app already solves the user's request before building a simpler clone from scratch.
- **Personalized Micro-App Recommendations:** Learn from the apps a user builds and uses to suggest helpful micro-tools—and optionally retry previously failed app ideas when stronger models release.

**🔬 Long-Term Research Directions**
- **Harness & Agent Benchmarking:** Empirically compare monolithic prompting vs. multi-agent harnesses, diff-based workflows, and test-driven loops on real Android app creation tasks.
- **Human-in-the-Loop Optimization:** Measure the ideal balance between full autonomy and targeted user decisions depending on app complexity and reliability requirements.
- **Self-Improving AppCoder (Sandboxed):** Explore controlled self-improvement where an agent researches new coding patterns, runs AppCoder's own benchmark suite, and proposes verified improvements without risking regressions.

---

## 📜 License

```text
AppCoder is based on AndroidIDE which is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

AndroidIDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License for more details.

You should have received a copy of the GNU General Public License along with AndroidIDE. If not, see [https://www.gnu.org/licenses/](https://www.gnu.org/licenses/).
```
