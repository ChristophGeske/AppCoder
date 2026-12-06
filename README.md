# 📱 AppCoder: Turn Your App Ideas into Reality – Right On Your Phone!

**AppCoder** is a mobile Android app that empowers you to build your own Android apps directly on your phone — no programming experience required! You only need to describe your app and it will be built automatically.

---

## 🚀 Get Started with AppCoder v2.0 (Alpha)

This video shows the initial setup and a first app build. In total it will take around 25 minutes. Subsequent app builds should only take around 3 minutes.

[![AppCoder - How to install and initial app build](https://img.youtube.com/vi/E7-6UE0HlGc/maxresdefault.jpg)](https://www.youtube.com/watch?v=E7-6UE0HlGc)



1.  **⬇️ Download the APK:**
    - Go to the **[latest release page](https://github.com/ChristophGeske/AppCoder/releases)**
    - Download `app-arm64-v8a-dev.apk` (for almost all modern Android phones) or another `.apk` matching your device.

2.  **💬 Pick Your AI Mode (No API Key Required!):**
    - **AI Chat / Subscription Mode (Recommended Default):** Use your existing free or paid chat apps (**Gemini, ChatGPT, Claude, Google AI Studio**, or **any other AI chat**) via copy & paste. No API key or billing account needed.
    - **Direct API Mode (Optional):** If you prefer automated API calls, you can still enter an API key (e.g., from [Google AI Studio](https://aistudio.google.com/apikey), Groq, OpenAI, Anthropic, or xAI) under **⚙ Settings**.

3.  **📲 Install & Use AppCoder:**
    *   See the **[latest release page](https://github.com/ChristophGeske/AppCoder/releases)** for instructions.

4. **🤓 Keep it Simple:**
   * Stick to simple games and proof-of-concept apps, especially when you are just starting out.

5. **📲 Check Back for Updates:**
   * So many more improvements are possible to make this app better, so please check back later if you like this concept!

---

## 💡 What is AppCoder?

AppCoder transforms your plain English descriptions into working Android apps right on your phone using your favorite AI models (**Gemini, ChatGPT, Claude, Google AI Studio**, or **any other AI chat**—plus optional direct API access).

Simply describe your app idea, and AppCoder guides you through generating, building, fixing, and sharing the finished Android app.

**Who is AppCoder for?**
- **Non-programmers:** Create working Android apps without technical barriers, and even export clean APKs to share with friends.
- **Experienced Developers:** Rapidly prototype ideas on the go. Export the generated project from your phone to your desktop to continue development with desktop tools.

**What is AppCoder able to do?**

- **AI Chat Mode (Recommended Default):** Instead of relying on rate-limited or timeout-prone free APIs, AppCoder works directly with your existing free or subscription chat apps (**Gemini, ChatGPT, Claude, AI Studio**, or **General / Any Chat**). It formats prompts automatically, hands off to your chat app, parses the reply, and builds the APK on-device.
- **Direct API Mode (Optional):** Still supports direct API calls (Google Gemini, Groq, OpenAI, Anthropic, xAI) with free live model discovery (0 tokens), custom model IDs, and a daily request counter. *(Note: API mode is currently less tested across all providers, and free API tiers time out frequently—Chat Mode gives much better models and value for most users.)*
- **Runtime Crash & Logcat Capture (Dev Bridge):** Dev builds include an optional floating **AI Fix** button and crash reporter that automatically captures runtime stack traces and Logcat logs back into AppCoder so the AI can fix crashes, not just compile errors.
- **Share Clean APKs:** Once a version builds cleanly (`_v1`, `_v2`, …), you can export a friend-ready APK with Dev Bridge stripped out and send it directly via WhatsApp, Telegram, or Quick Share.
- **Realistic Complexity:** A Snake or Tetris game is around the complexity that often works "zero-shot" (on the first try) with modern chat models. Larger apps work best when built step-by-step, adding one feature at a time and relying on automatic verified version snapshots (`_v1`, `_v2`, …) for safe rollbacks.
- **Fast Iteration:** Generating code takes ~20–60 seconds depending on the model. *Tip: You can also iterate on a UI idea in Claude/ChatGPT first, then paste it into AppCoder to turn it into a native Android app.*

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

- **[iappyxOS](https://github.com/iappyx/iappyxOS)** — A open-source (MIT-licensed - very nice) on-device Android app builder that independently arrived at the same conclusion as AppCoder: making copy-paste with any AI chat (Claude, ChatGPT, Gemini) the default. Instead of compiling full native Kotlin/Gradle projects, it takes a clever approach—injecting AI-generated HTML/JS into a pre-built WebView shell APK with native hardware bridges (camera, GPS, NFC, BLE, SQLite, widgets) and signing it on-device for near-instant builds.
- **[VibeApp](https://github.com/Skykai521/VibeApp)** — An open-source Android app that generates, compiles, and installs native Java + XML APKs directly on-device, complete with version history and undo snapshots. By focusing on lightweight Java + XML instead of full Kotlin/Gradle projects, it achieves very fast setup times compared to AppCoder. It connects via API keys or even a local Ollama server for privacy-focused, self-hosted workflows.
- **[Mobile Harness](https://github.com/techjarves/Mobile-Harness)** — An open-source Android coding IDE that brings a full rootless Ubuntu (PRoot) subsystem on-device along with CLI coding agents (Claude Code, DeepSeek, Antigravity). It is a powerful environment for developers who want full Linux terminal workflows (Node.js, Python, C++, PHP, live web previews) with API-driven agents, and offers an optional downloadable Android toolchain to compile and install APKs right on the phone.


#### Open-Source
- **[iappyxOS](https://github.com/iappyx/iappyxOS)** An open-source (MIT licence - very nice) on-device Android app builder that independently arrived at the same conclusion as AppCoder that making manual copy-paste into any AI chat (Claude, ChatGPT, Gemini) is the recommended default. Instead of compiling native Kotlin/Java projects, it injects AI-generated HTML/JS into a pre-built WebView shell APK with 37 native hardware bridges (camera, GPS, NFC, BLE, SQLite, widgets) and signs it on-device for near-instant builds.
- **[VibeApp](https://github.com/Skykai521/VibeApp)** An open-source Android app that generates, compiles, and installs native Java + XML APKs but does not generate full Kotlin/Gradle projects. Includes a version history with undo snapshots. Unfortenatly requires an API key or a local Ollama server to run. Very quick setup times compared to AppCoder.
- **[Mobile Harness](https://github.com/techjarves/Mobile-Harness)** Open-source Android coding IDE running a rootless Ubuntu (PRoot) subsystem on-device with CLI coding agents (Claude Code, DeepSeek, Antigravity). Primarily focused on general developer workflows (Linux terminal, Node.js/Python/C++/PHP, and live web app previews), with an optional downloadable Android toolchain that can also compile and install APKs on-device—unlike AppCoder's dedicated native Kotlin workflow, it requires API keys, is aimed at developers.

#### Closed-Source
- **[Essential Apps Beta (Nothing Phone)](https://playground.nothing.tech/apps)** Nothing Phone-exclusive AI widget builder. Moved from a web tool into a dedicated native mobile app on Nothing phones in July 2026 and remains in beta (as of Oct. 2026), generating customizable homescreen widgets connected to native apps like calendar, camera, and gallery. More info can be found [here](https://nothing.community/en/d/52739-essential-apps-enters-beta) and in the [October 2026 update](https://nothing.community/d/63586-essential-apps-update-october-2026).
- **[Vibecode](https://www.vibecodeapp.com/)** Closed-source AI app builder with a dedicated iPhone/iPad app (plus desktop/web) for creating native SwiftUI iPhone apps, React Native mobile apps, and web apps directly from your phone (compiled in the cloud).

### Desktop-Assisted Mobile Builders (Phone Remote + Computer)
- **[Bitrig](https://bitrig.com/)** Closed-source Mac app (requires an Apple Silicon Mac and Xcode) that builds native Swift apps for Apple platforms using your own Claude/ChatGPT subscription or coding agents, paired with an optional iPhone/iPad remote app (`Bitrig Remote`) for building on the go.
- **[Kiwimake (AnyAppAgent)](https://github.com/maddada/AnyAppAgent)** — A neat open-source (MIT-licensed) companion setup where your PC runs Claude Code, compiles the APK, auto-fixes build failures, and pushes the finished app straight back to your phone. While it requires a companion computer rather than building standalone on-device.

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
- **[Anything (CreateAnything)](https://www.createanything.com/)** — Similar website also using the Expo Go App. They allow you to choose the latest coding models like Claude 3.5 Sonnet which should be able to create good code. However, in my testing, the resulting Tetris app I built for testing purposes was not working well despite very long generation times. They are also free of charge for the first few apps.
- **[Base44](https://base44.com/)** — Prompt-to-product web app builder with built-in database, auth, and hosting.
- **[Bolt](https://bolt.new/)** — Browser-based prompt-to-app platform for generating and running full-stack web apps.
- **[Dreamflow (by FlutterFlow)](https://dreamflow.app/)** — A visual and AI-agent builder for Flutter mobile apps (Android, iOS, and web) with real-time preview and full Flutter code export.
- **[Dyad](https://www.dyad.sh/)** — Free, local, open-source desktop AI app builder supporting cloud APIs and local models.
- **[Emergent](https://app.emergent.sh/landing)** — Prompt-to-app builder for full-stack web and mobile apps.
- **[Firebase Studio](https://firebase.studio/)** — **Discontinued (sunsetting March 22, 2027):** New workspace creation and signups closed June 22, 2026; Google directs users to Google AI Studio and Google Antigravity.
- **[Kiki.dev (formerly Appacella)](https://www.kiki.dev/)** — **Discontinued:** New project creation has ended and existing users can only open or export older projects. Previously a closed-source website for coding smartphone apps (with 30 free iterations a month and 5 per day) that used the [Expo Go App](https://play.google.com/store/apps/details?id=host.exp.exponent) to transfer the built app to your phone. Quality was not as good during my testing.
- **[LingGuang](http://www.lingguang.com/)** — Ant Group's multimodal AI assistant (mobile app and web) that generates small interactive in-chat mini-apps ("Flash Apps") from plain descriptions.
- **[LocalSite-ai](https://github.com/weise25/LocalSite-ai)** — Open-source local web page and UI generator supporting Ollama, LM Studio, and cloud APIs.
- **[Lovable](https://lovable.dev/)** — Chat-driven full-stack web app builder with live previews and GitHub sync.
- **[MeDo](https://medo.dev/)** — Prompt-to-product builder for web and mobile apps with built-in backend, database, and hosting.
- **[Newly (formerly Natively)](https://newly.app/)** — Cloud AI website focused on generating React Native (Expo) mobile apps for iOS and Android.
- **[Replit](https://replit.com/ai)** — Browser-based coding environment with integrated AI app building and deployment.
- **[Rork](https://rork.com)** — Closed-source website for coding smartphone apps. Previously used the [Expo Go App](https://play.google.com/store/apps/details?id=host.exp.exponent), but moved new projects to native Swift (iOS) and native Kotlin (Android) tested on cloud simulators, with Android APK installs via QR code.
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

## 🛠️ For more serious Developers: Building AppCoder from Source

This section is for those who want to compile AppCoder from its source code. **If you just want to use and download the APK, you can skip this.**

Unfortunately, documentation is not available currently but hare are some tips which I think help in getting started if you need to look into the code.

This might be interesting for you if you want to implement your own LLM API calls or if you want to implement advanced LLM agent features to improve the code generation like automated testing.

1.  **Clone this repository.**
2.  **Connect your Android smartphone** to your computer.
3.  **Build and install the AppCoder APK** onto your phone. Use **Android Studio Meerkat 2024.3.2** to match my setup and avoid version issues.
4.  **Development Setup Notes:**
    *   **Gradle JDK:** JDK 21.
5.  **Troubleshooting Builds from Source:**
    *   **Gradle build fails in Android Studio:** Try running the build process again.
    *   **Build of the *generated app* (by AppCoder) on the phone fails (during its terminal run):** Uninstall the partially built app and restart the build process within AppCoder.


## ⚙️ How AppCoder Works (The 4-Phase Pipeline)

AppCoder guides you through four focused phases (**Project Hub → Describe → Paste AI Code → Fix Error**) and defaults to a **One-Shot** strategy (generating the whole app in one reply, with optional multi-batching in **⚙ Settings** for very large projects):

### 1. Context Gathering 📂
- **New Apps:** AppCoder creates a standard Android/Gradle Kotlin skeleton project (`compileSdk 34`, `minSdk 21`, `targetSdk 34`) on your phone.
- **Existing Apps:** AppCoder scans your project directory, skipping build folders and bundling only your actual source files (`.kt`, `.xml`, `.gradle`).

### 2. AI Code Generation 🧠
- **Chat / Subscription Mode (Default):** AppCoder bundles your prompt, project files, and lightweight `===APPCODER_START===` file markers into your clipboard and hands off to your chosen chat app (or lets you paste into any chat). When you paste the reply back, guardrails catch wrong-field pastes or accidental prompt echoes before touching any files.
- **Direct API Mode (Optional):** Sends the context directly using a strict JSON Schema, with automatic downgrade prompts on HTTP 429/503 errors.

### 3. Code Application & On-Device Build 💾
AppCoder parses the files (full writes, surgical patches, or deletions), writes them to local storage, optionally injects **Dev Bridge** for crash/Logcat capture, and hands the project to the local Gradle daemon.

### 4. Install, Fix Loop & Clean Export 🛠️
- **✅ If the build succeeds:** AppCoder saves a verified version snapshot (`_v1`, `_v2`, …) only when code actually changed, prompts to install the APK (even over other apps if overlay permission is enabled), and lets you export a clean **Shareable APK** (without Dev Bridge) for friends.
- **❌ If the build fails or the app crashes at runtime:** Compiler errors or Dev Bridge crash logs are routed directly into the **Fix Error** phase so you can send a targeted fix prompt back into your existing AI chat thread (or run API Auto-Fix).

```text
[ Project Hub ] ──▶ [ Describe App / Changes ] + [ Project Files ]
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
                     ⚙️ Gradle On-Device Build
               ┌──────────────┴──────────────┐
               ▼                             ▼
       ❌ Build / Runtime Error       ✅ Build Succeeds
               │                             │
               ▼                             ▼
      [ Fix Error Phase ]            Save _vN Snapshot
    (Thread Fix Prompt / API         ──▶ Install APK
         Auto-Fix Loop)              ──▶ 📤 Export Clean APK
```

### 4. ### 🗺️ Where to find things in the code


| I want to change... | Look at |
|---|---|
| Main 4-phase AI screen & theme | `dialogs/FileEditorActivity.kt`, `res/layout/activity_file_editor.xml`, `res/values/colors_appcoder.xml`, `res/values/styles_appcoder.xml` |
| 4-phase UI controllers (Project Hub, Browser/Chat flow, Phase switching, Intents, Scroll) | `dialogs/ai/FileEditorProjectController.kt`, `FileEditorBrowserFlowController.kt`, `FileEditorSpotlightHelper.kt`, `FileEditorIntentHandler.kt`, `FileEditorScrollController.kt` |
| Chat / Subscription Mode prompts, `===APPCODER_START===` parser & guardrails | `dialogs/ai/BrowserAiBridge.kt` |
| Model Picker sheet, Settings dialog, Onboarding & Hint popups | `dialogs/ai/ModelPickerSheet.kt`, `AiAdvancedSettingsDialog.kt`, `AiOnboardingDialog.kt`, `AppCoderHintDialog.kt` |
| Persistent settings, per-version drafts, batch state & cached live models | `dialogs/ai/AppCoderSettingsStore.kt` (`SharedPreferences "GeminiPrefs_AppCoder_VM"`) |
| Clean shareable APK export (strips Dev Bridge & shares via Android Sharesheet) | `dialogs/ai/ApkShareHelper.kt` |
| Screen state, browser apply pipeline & ViewModel bridge | `dialogs/FileEditorViewModel.kt`, `dialogs/ViewModelFileEditorBridge.kt` |
| API workflow coordinator & prompts | `dialogs/GeminiWorkflowCoordinator.kt` |
| API HTTP client, live free model discovery & JSON schemas/parsers | `dialogs/GeminiHelper.kt`, `dialogs/ai/AiModelCatalog.kt`, `dialogs/ai/AiPayloadHelper.kt` |
| File scanning, writing, patching & Dev Bridge injection | `dialogs/ProjectFileUtils.kt` |
| Project creation from template, version snapshots & rollback | `dialogs/ProjectOperationsHandler.kt` |
| Auto-fix loop (API retry limit & state) | `dialogs/AutoFixStateManager.kt` |
| Build results, dirty-snapshot tracking, background install & Build Failed dialog | `handlers/EditorBuildEventListener.kt`, `activities/editor/EditorHandlerActivity.kt` |
| Entry from home screen & external-chat return handling | `activities/MainActivity.kt` |
| HTTP/JSON libraries | `core/app/build.gradle.kts` (OkHttp 4.10.0; Android `org.json`) |


---

## 🔮 Future Ideas & Development Roadmap

This section outlines a roadmap of potential improvements and features for AppCoder. These are ideas collected over time—some are near-term engineering goals, while others are ambitious long-term experiments. As LLMs and agentic coding keep improving, many of these may become practical sooner than others.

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
- **Deterministic Hooks & Custom Project Rules:** Run programmatic checks (linters, Checkstyle, schema validation, and reusable rules like preventing screen-rotation crashes) before wasting LLM tokens, keeping models strictly within guardrails.
- **Scoped Editing Modes:** Let users restrict the AI to specific layers (e.g., *"only edit UI/visuals, lock core logic"*) for safer, more predictable modifications.

**🔧 Automated Testing & Quality Assurance**
- **On-Device UI Testing Agent (App MCP / Overlay):** An automated testing overlay that launches the generated app, taps through screens, verifies interactive elements, and feeds failures straight back to the AI before stripping test hooks for release.
- **Persistent Regression Tests & Contracts:** Automatically generate unit/UI tests or behavioral contracts for every working feature and re-run them on every future edit so new changes never silently break existing functionality.
- **Visual Before/After & Onion-Skin Diff:** Side-by-side slider and pixel-highlight ("onion skin") comparison of app screenshots before and after an AI change, plus letting users circle broken UI areas on a screenshot to request fixes.
- **Pre-Build Static, Security & Performance Checks:** Catch common issues (security flaws, missing permissions, memory leaks, infinite loops) before compiling or deploying.

**💡 User Experience & Creation Flow**
- **Interactive Brainstorming & Planning Mode:** Chat with the AI to refine an idea, break complex apps into an interactive feature board, and estimate complexity/code size before starting the first build.
- **Fast Live Preview & Cloud Build Option:** Preview UI changes rapidly (e.g., via a lightweight web/HTML prototype) before committing to a full Gradle compile, plus optional cloud build offloading to cut wait times on slower phones.
- **Voice & Multimodal Input:** Describe apps and modifications via voice (including hands-free dictation), attach screenshots, UI wireframes ("Draw-a-UI"), logos, or audio assets directly to prompts.
- **Adaptive Skill Levels & Learning Mode:** Adjust explanations and controls for beginners vs. developers—including an educational mode that explains how your generated app's code works in plain language.
- **Real-Time Cost, Time & Usage Insights:** Estimate and display actual API cost, latency, and token usage per generation and per app.

**🚀 Templates, Capabilities & Ecosystem**
- **Hybrid Verified Templates & Sensor Modules:** Combine AI flexibility with human-vetted, pre-tested building blocks for phone sensors (camera, GPS, gyroscope), safe authentication, and common app skeletons.
- **Editable Project Sharing & Community Remixing:** Share not only standalone APKs, but editable AppCoder project bundles so friends or community members can open, inspect, and remix your app on their own phone.
- **Existing-App Discovery:** Optionally check if a well-built existing app already solves the user's request before building a simpler clone from scratch.
- **Personalized Micro-App Recommendations:** Learn from the apps a user builds and uses to suggest helpful, personalized micro-tools—and optionally retry previously failed app ideas automatically when stronger models release.

**🔬 Long-Term Research Directions**
- **Harness & Agent Benchmarking:** Empirically compare monolithic prompting vs. multi-agent harnesses, diff-based workflows, and test-driven loops on real Android app creation tasks.
- **Human-in-the-Loop Optimization:** Measure the ideal balance between full autonomy and targeted user decisions depending on app complexity and reliability requirements.
- **Self-Improving AppCoder (Sandboxed):** Explore controlled self-improvement where an agent researches new coding patterns, runs AppCoder's own benchmark suite, and proposes verified improvements without risking regressions.

## 📜 License

```text
AppCoder is based on AndroidIDE which is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

AndroidIDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License for more details.

You should have received a copy of the GNU General Public License along with AndroidIDE. If not, see <https://www.gnu.org/licenses/>.
