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

### Phone-First Projects

#### Open-Source
* **[VibeApp](https://github.com/Skykai521/VibeApp)** An open-source Android app that generates, compiles, and installs native Java + XML APKs but does not generate full Kotlin/Gradle projects. Includes a version history with undo snapshots. Unfortenatly requires an API key or a local Ollama server to run. Very quick setup times compared to AppCoder.
* **[iappyxOS](https://github.com/iappyx/iappyxOS)** An open-source (MIT licence - very nice) on-device Android app builder that independently arrived at the same conclusion as AppCoder that making manual copy-paste into any AI chat (Claude, ChatGPT, Gemini) is the recommended default. Instead of compiling native Kotlin/Java projects, it injects AI-generated HTML/JS into a pre-built WebView shell APK with 37 native hardware bridges (camera, GPS, NFC, BLE, SQLite, widgets) and signs it on-device for near-instant builds.
 
#### Closed-Source
*  **[Kiki.dev (formerly Appacella)](https://www.kiki.dev/)** A closed-source website for coding smartphone apps. It has 30 free iterations a month and 5 per day. Build time is fast and similar to this project. It uses an additional [Expo Go App](https://play.google.com/store/apps/details?id=host.exp.exponent) to transfer the built app to your phone. Quality was not as good during my testing, but they could easily upgrade to better models. 
*  **[Rork](https://rork.com)** Similar website also using the additional [Expo Go App](https://play.google.com/store/apps/details?id=host.exp.exponent).
*  **[Anything](https://www.createanything.com/)** Similar website also using the Expo Go App. They allow you to choose the latest coding models like Claude 3.5 Sonnet which should be able to create good code. However, in my testing, the resulting Tetris app I built for testing purposes was not working well despite very long generation times. They are also free of charge for the first few apps.
*  **[Essential Apps Beta (Nothing Phone)](https://playground.nothing.tech/apps)** Is as of today (Feb. 22, 2026) still behind a waiting list and seems to be a Nothing phone exclusive application. Some more info can be found [here](https://nothing.community/en/d/52739-essential-apps-enters-beta).

### 💻 Alternative Full IDEs or Software (mostly focused on programmers, some at casual users too) 

* [Cursor](https://www.cursor.com/), [OpenAl Codex](https://developers.openai.com/codex), [Devin by Cognition](https://app.devin.ai/), [Windsurf by Cognition](https://windsurf.com/editor), [Github Copilot](https://github.com/features/copilot), [Gemini Code Assist](https://codeassist.google/), [Claude Code](https://www.anthropic.com/claude-code), [Cline](https://cline.bot/), [Trae](https://www.trae.ai/), [Augment Code](https://www.augmentcode.com/), [Roo Code](https://github.com/RooCodeInc/Roo-Code), [Void](https://voideditor.com/), [Zed](https://zed.dev/), [Aider](https://aider.chat/), [Lovable](https://lovable.dev/), [Bolt](https://bolt.new/), [Firebase Studio](https://firebase.studio/), [Manus](https://manus.im/guest), [Junie](https://jb.gg/try_junie​), [LocalSite-ai](https://github.com/weise25/LocalSite-ai), [Base44](https://base44.com/), [Alibaba's Qoder](https://qoder.com/), [Vercel's v0](https://www.v0.app), [Replit](https://replit.com/ai), [Replit Agent 3](https://replit.com/agent3), [CreateAnything](https://www.createanything.com/), [Google's Jules](https://jules.google.com), [Z-AI’s GLM Coding](https://chat.z.ai/), [Factory AI](https://app.factory.ai/), [Blitzy](https://blitzy.com/), [Abacus.ai Deep Agent](https://deepagent-desktop.abacus.ai/), [Emergent](https://app.emergent.sh/landing), [Kilo Code](https://kilocode.ai/), [Warp Code](https://www.warp.dev), [Athas Code Editor](https://athas.dev/), [Zoer](https://zoer.ai/), [LingGuang](http://www.lingguang.com/), [Open Code](https://github.com/anomalyco/opencode), [MeDo](https://medo.dev/), [Pi](https://pi.dev/)

### Further Noteworthy Projects
*  **[Kiwimake (AnyAppAgent)](https://github.com/maddada/AnyAppAgent)** Acompanion app on your PC runs Claude Code, compiles the APK, auto-fixes build failures, and pushes the finished app back to your phone. However it requires other hardware and doesnt run directly on the phone. (MIT licence - nice)
  
---

## 🛠️ For more serious Developers: Building AppCoder from Source

This section is for those who want to compile AppCoder from its source code. **If you just want to use and download the APK, you can skip this.**

Unfortunately, documentation is not available currently since too much is still changing. Here are some tips which I believe help in getting started if you really need to look into the code.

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

### 4. `### 🗺️ Where to find things in the code`
*Why change:* The codebase was modularized into `dialogs/ai/`—for example, `AppCoderSettingsStore.kt` now owns settings (not `FileEditorViewModel.kt`), and `GeminiHelper.kt` was split into `AiModelCatalog.kt` and `AiPayloadHelper.kt`.

**FIND** the existing table and **REPLACE WITH:**
```markdown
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
```

---

## 🔮 Future Ideas & Development Roadmap

This section outlines a roadmap of potential improvements and features for AppCoder. These are ideas I've collected over time. I don't know if or when we'll get there, but they all seem possible. Some ideas excite me more than others, and if vibe coding keeps improving as I expect, all these features might be written completely autonomously by LLMs soon.

**🧠 Core Intelligence & Context**
- **Persistent Conversation History:** Store generation history within project files so the AI remembers all previous changes, errors, and fixes, even after the app is reloaded.
- **Prompt Caching:** Implement context caching to avoid reloading and re-analyzing unchanged code, significantly reducing costs and generation time.

**🤖 Advanced Generation Strategies**
- **Multi-Model Routing:** Employ a "small-model-first" strategy for initial drafts and simple tasks, intelligently routing complex problems or reviews to more powerful, larger models. (Partly realized already)
- **Parallel Generation & A/B Testing:** Run multiple models (or the same model with different parameters) simultaneously to generate several versions of an app, allowing the user to choose the best one.
- **Automated Model Selection:** The system intelligently chooses the best model or combination of models based on the app's complexity, category, and historical performance data.
- **Model Performance Tracking:** Implement an internal ELO-style rating system that tracks which models and prompts succeed at which types of tasks to continuously optimize the selection process.
- **Refactoring & Modernization:** Analyze the user's existing projects and suggest or automatically apply improvements to code structure, dependencies, and style.
- **Backward Code Generation:** Plan the user's entire app architecture and skeleton first, then generate individual components in parallel using multiple LLMs for a potentially faster end-to-end process.

**🔧 Error Handling & Quality Assurance**
- **Test-Driven Development (TDD):** Automatically generate and run unit tests for logic and UI tests for user interactions before each build to catch regressions and validate functionality.
- **Security & Vulnerability Scanning:** Check for common security flaws like hardcoded credentials, insecure network requests, or data exposure, and suggest fixes.
- **Performance Profiling:** Automatically measure the generated app's memory usage, battery drain, and startup time, allowing the AI to suggest optimizations.
- **Unit Test Prototype App:** Build a test/prototype app first, allowing the user to try out different ideas like various slider versions or layouts, and use the feedback to iteratively improve the main app.

**💡 User Experience & Interface**
- **Interactive Chat & Brainstorming Mode:** Allow users to have a conversation with the AI to brainstorm and refine their app idea before committing to a full build.
- **Visual Prototyping:** Integrate an image model to generate mockups or a logo based on the app description, letting the user approve the visual design before code generation begins. Draw-a-UI allows users to sketch a simple wireframe of their app's interface, which a vision model then translates into a layout and functional components.
- **Voice Input:** Enable speech-to-text for describing the app and dictating modifications for a hands-free experience.
- **Localization & Accessibility:** Build apps with internationalization (multi-language support) from the start and automatically check for accessibility issues.
- **Live Preview Environment:** Instead of waiting for a full build, generate a web-based preview of the app that updates in near real-time as the user modifies their description.

**🚀 Expanding Capabilities**
- **Device Integration & Sensor Showcase:** Provide app templates with examples of how to access phone sensors (GPS, camera, accelerometer) or how to add safe login functionalities, making the resulting apps easier to build for the AI and safer because it uses tested code parts.
- **Hybrid Template System:** Combine the reliability of human-vetted code templates for common app structures with the flexibility of AI generation for custom features.
- **Code-to-Design Translation:** Use vision models to analyze a screenshot of the generated app and compare it against the user's initial request for a visual feedback loop.
- **Multimodal Prompts:** Let users combine text, images (for style reference), and audio clips (for sound effects or instructions) into a single, rich prompt for the AI.

**🌐 Community & Ecosystem**
- **Community App Marketplace:** Allow users to publish their successful apps to a shared space where others can use, remix, and build upon them.
- **Developer Marketplace:** Connect users who have a successful prototype with professional developers to take their app to the next level.

**📊 Analytics & Learning**
- **Automated Prompt Optimization:** Anonymously analyze which app descriptions lead to successful builds and use that data to refine system prompts.
- **Feature Complexity Estimator:** Before generation, analyze the user's prompt to predict the probability of a successful build and manage user expectations.
- **Cost & Time Calculator:** Provide a real-time estimate of the API costs and time required for the generation process based on the app's complexity.
- **Visual Dependency Graph:** Generate a simple visual map showing how the different files and components in the project connect to each other, helping users understand the app's architecture.
- **AI-Powered Feature Board:** Convert a user's initial complex description into a Kanban or Trello-like board of features. The user can then prioritize, and the AI builds one feature at a time, ensuring a more stable, incremental development process.

**🔬 Research Directions**
- **Agent Architecture Benchmarking:** Empirically compare different agentic approaches against monolithic generation for app creation tasks.
- **Cost-Benefit Analysis:** Determine if multi-step, cheap-model-first strategies are ultimately more economical and faster than using a single, powerful model from the start.
- **Autonomous Improvement Agent:** Design an agent that can autonomously scan GitHub, research papers, and app store trends to discover and implement better coding patterns and features into the AppCoder system itself.


## 📜 License

```text
AppCoder is based on AndroidIDE which is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

AndroidIDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License for more details.

You should have received a copy of the GNU General Public License along with AndroidIDE. If not, see <https://www.gnu.org/licenses/>.
