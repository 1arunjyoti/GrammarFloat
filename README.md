# GrammarFloat - AI-Powered Grammar Correction and Text Enhancement for Android

|                        App Screen 1                         |                         App Screen 2                         |                         Options Screen                          |                         Overlay                          |
|:-----------------------------------------------------------:|:------------------------------------------------------------:|:---------------------------------------------------------------:|:--------------------------------------------------------:|
| <img src="assets/screenshots/app_screen.png" height="400"/> | <img src="assets/screenshots/app_screen2.png" height="400"/> | <img src="assets/screenshots/options_screen.png" height="400"/> | <img src="assets/screenshots/overlay.png" height="400"/> |

## Project Description

GrammarFloat is a native Android application that enhances the system-wide text selection context menu by adding a **"Check Grammar"** option. When a user long-presses text in any app and selects this option, a floating overlay panel appears without forcing the user to leave their current app. 

The application offers powerful AI-driven text enhancements:
- **Grammar Correction:** Instantly checks and suggests grammatical corrections.
- **Explain Correction:** Provides detailed explanations of why specific grammatical changes were made.
- **Writing Tools:** Allows users to dynamically change the tone of their text to suit different contexts (e.g., professional, casual, confident).

### Key Features
- **Zero Context Switching:** The original app remains visible and interactive behind the floating overlay.
- **In-Place Replacement:** Automatically swaps the selected text with the corrected version in editable fields, with an automatic clipboard fallback.
- **Floating Button Integration:** An optional floating button powered by an accessibility service for a more seamless and continuous experience.
- **App Exclusion:** Customize which apps should hide the floating button.
- **Manual Check:** Perform manual grammar checks directly within the main application.
- **Quick Settings Tile:** Perform manual grammar checks directly from the Quick Settings panel on a floating window without opening the app.
- **Material 3 Design:** A fully redesigned user interface following Google's Material 3 Expressive guidelines.
- **Privacy-First:** User API keys are stored locally using encrypted storage. The app communicates directly with AI providers without any intermediary backend servers.
- **Provider Choice:** Supports multiple major AI providers (Anthropic, OpenAI, Gemini) plus any **OpenAI-compatible** endpoint (OpenRouter, Groq, Together, DeepSeek, Mistral, xAI, Ollama, LM Studio, vLLM, …) so users can choose their preferred model.

## Tech Requirements

- **Language:** Kotlin (Java 17 compatibility)
- **Minimum SDK:** API 26 (Android 8.0)
- **Target & Compile SDK:** API 36
- **Build System:** Gradle (Kotlin DSL `.kts`)
- **UI Toolkit:** XML Views + ViewBinding
- **Core Dependencies:**
  - `androidx.core:core-ktx`
  - `androidx.appcompat:appcompat`
  - `com.google.android.material:material`
  - `androidx.security:security-crypto` (for encrypted API key storage)
  - `com.squareup.okhttp3:okhttp` (direct HTTP client for AI APIs)
  - `org.jetbrains.kotlinx:kotlinx-serialization-json`
  - `org.jetbrains.kotlinx:kotlinx-coroutines-android`

## Architecture

The application is built around a transient, service-based architecture located under the `app.grammarfloat.pro` namespace:

1. **`ProcessTextActivity`**: 
   - An invisible activity that acts as the entry point when the user selects "Check Grammar" from the context menu.
   - Handles the `ACTION_PROCESS_TEXT` intent, verifies overlay permissions, and launches the foreground overlay service.
   - Listens for broadcasts to perform in-place text replacement or fallback to a clipboard copy if the source app clears its selection.
2. **`GrammarAccessibilityService`**:
   - An optional accessibility service that monitors text selection events globally to provide a seamless floating button ("Check Grammar").
   - Integrates with the app exclusion list to hide the floating button in specific apps.
3. **`OverlayService`**: 
   - Runs as a foreground service to stay alive while processing AI requests.
   - Manages the `OverlayPanelController` to draw the floating panel over other apps.
4. **`OverlayPanelController`**: 
   - Located in the `ui` package, it inflates and controls the overlay view.
   - Manages view state transitions and user interactions (Replace, Copy, Explain, Adjust Tone).
5. **`ManualCheckActivity` & `ExcludedAppsActivity`**:
   - Dedicated activities for manually checking text without relying on system context menus, and for managing the app exclusion list.
6. **`GrammarRepository` & Polymorphic API Clients**:
   - Abstraction layer (`GrammarRepository`) for managing API calls cleanly.
   - The `ApiClient` interface supports `checkGrammar`, `explainCorrection`, and `adjustTone`.
   - Handled dynamically by `ApiClientFactory` returning the user's selected provider implementation (`AnthropicApiClient`, `OpenAiApiClient`, `GeminiApiClient`, or `OpenAiCompatibleApiClient`).
   - `OpenAiCompatibleApiClient` targets the widely implemented `/chat/completions` shape and takes a user-supplied base URL, so any OpenAI-compatible service works without code changes.

## Installation Guide

Since GrammarFloat is not currently available on the Google Play Store, you must compile and side-load the APK onto your Android device.

1. **Build the APK**:
   Run the following command to generate a debug APK:
   ```bash
   ./gradlew assembleDebug
   ```
   The generated APK will be located at `app/build/outputs/apk/debug/app-debug.apk`.

2. **Install the APK**:
   Transfer the APK to your Android device and open it to install. 
   *(Note: You may need to enable "Install unknown apps" for your file manager or browser).*

3. **Google Play Protect Warning**:
   During installation, Google Play Protect will likely flag the app as "Unsafe" or "Unknown developer". This happens because the app requests permissions (like Accessibility Service and System Alert Window) and is self-signed/sideloaded.
   - To bypass this, tap **"More details"** on the warning prompt.
   - Tap **"Install anyway"** to proceed with the installation.
   - Alternatively, temporarily disable Play Protect in the Google Play Store settings.
   - You can also install the app directly via ADB (`adb install <path-to-apk>`).

> [!WARNING]
> **Disclaimer:** While this application is open-source and completely safe (all AI communication happens directly from your device), it requests system permissions to function. Please review the source code if you have any concerns. Sideloading apps is done entirely at your own risk.

## How to Use the App

1. **Initial Setup:** Open the GrammarFloat app from your launcher. Grant the required "Draw over other apps" permission and enter your preferred AI provider's API key. You can also enable the "Accessibility Service" in your device settings to activate the seamless floating button.
2. **Checking Grammar:**
   - **Context Menu:** Go to any application, long-press to select text, and tap **"Check Grammar"** from the system context menu.
   - **Floating Button:** If the Accessibility Service is enabled, simply select text in any app and tap the floating button that appears nearby.
   - **Manual Check:** Open the GrammarFloat app and use the **Manual Check** feature to paste or type text directly for correction.
3. **Review and Action:** A floating panel will appear showing the suggested corrections. 
   - Tap **Replace** to automatically swap the text in your current app.
   - Tap **Copy** to copy the corrected text.
   - Use the extra tools in the panel to ask for an **Explanation** or to **Adjust Tone**.
   - Tap outside the panel or the close button to dismiss it.
4. **App Exclusions:** If the floating button gets in the way in certain apps, use the **Excluded Apps** menu in the main application to disable the button for those specific applications.
5. **Model ID:** The app allows you to select different AI models from your chosen provider. You can change the model by entering the model id provided by the selected provider in the settings.

### Reasoning Effort

The **Reasoning effort** setting controls how much the model thinks before answering. It applies to every provider and is stored per provider:

| Provider | API field | Available levels |
|----------|-----------|------------------|
| Anthropic | `output_config.effort` | Low, Medium, High, XHigh, Max |
| OpenAI | `reasoning.effort` | None, Minimal, Low, Medium, High, XHigh, Max |
| Gemini | `thinking_level` (3.x) / `thinkingConfig.thinkingBudget` (2.5) | Minimal, Low, Medium, High, XHigh |
| Custom | `reasoning_effort` | None, Minimal, Low, Medium, High, XHigh, Max |

**Default** uses the app's fast setting for grammar checks: `none` for OpenAI's `gpt-6-luna`, `low` for Anthropic (its minimum — Anthropic has no `none`), and the model's own `minimal` for Gemini. Lower levels are faster and cheaper. Some models accept only a subset of levels (for example, OpenAI's GPT-6 Astra/Sol reject `none`), so pick a level the model supports.

### Using a Custom OpenAI-Compatible Provider

Select **Custom (OpenAI-compatible)** in the provider dropdown, then fill in:

| Field | Example | Notes |
|-------|---------|-------|
| Base URL | `https://openrouter.ai/api/v1` | Include the version path. A full `.../chat/completions` URL also works. |
| Model ID | `openai/gpt-4o-mini` | Required — there is no default for custom endpoints. |
| Reasoning effort | `None` | Optional. See [Reasoning Effort](#reasoning-effort) above. |
| API Key | `sk-or-...` | Optional for local servers that do not require auth. |

The app calls `POST <base-url>/chat/completions` with a standard `Authorization: Bearer <key>` header. This works with OpenRouter, Groq, Together, DeepSeek, Mistral, xAI, Sarvam AI, and local servers such as Ollama (`http://localhost:11434/v1`), LM Studio (`http://localhost:1234/v1`), and vLLM. For local servers, use `http://` and make sure the phone can reach the host (same network or `adb reverse`).

**Sarvam AI example:** Base URL `https://api.sarvam.ai/v1`, Model ID `sarvam-105b` (or `sarvam-105b-conversations`), API key from the Sarvam dashboard. `sarvam-105b` enables reasoning by default, which makes grammar checks slower — set **Reasoning effort** to **None** to disable it.

## How to Maintain the Project

- **Adding New AI Providers:** To add a new provider, create a new class implementing the `ApiClient` interface in the `api` package, add the provider to the `Provider` enum, and update the `ApiClientFactory` and `SettingsActivity` UI.
- **Handling Android Updates:** Pay close attention to background service and window overlay restrictions in future Android versions.

## Permissions

| Permission                             | Purpose                                                                    |
|----------------------------------------|----------------------------------------------------------------------------|
| `SYSTEM_ALERT_WINDOW`                  | Draw floating overlay panel on top of other apps                           |
| `FOREGROUND_SERVICE`                   | Keep OverlayService alive during AI API calls                              |
| `FOREGROUND_SERVICE_SPECIAL_USE`       | Required on Android 14+ for foreground service type declaration            |
| `INTERNET`                             | Communicate directly with AI providers (Anthropic, OpenAI, Gemini)         |
| `POST_NOTIFICATIONS`                   | Show manual checker bubble notification (Android 13+)                      |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Prevent Android from killing the accessibility service                     |
| `BIND_ACCESSIBILITY_SERVICE`           | System permission for the optional accessibility service (floating button) |
| `BIND_QUICK_SETTINGS_TILE`             | System permission for the Quick Settings tile                              |

## Known Issues / Limitations

- **Banking / Sensitive Apps May Fail to Launch:** Having the GrammarFloat accessibility service enabled can prevent certain banking apps, password managers, and other high-security apps from opening. These apps detect active accessibility services and block launch as a security measure. Workaround: Disable the GrammarFloat accessibility service in Android Settings → Accessibility before using such apps, or add them to the exclusion list (though exclusion may not prevent the launch block on all apps).
- **Accessibility Service Conflicts:** Enabling the GrammarFloat accessibility service may interfere with other accessibility services (e.g., screen readers, automation apps). Disable if you experience issues.
- **Android Version Restrictions:**
  - `SYSTEM_ALERT_WINDOW` permission must be granted manually on Android 6.0+.
  - `FOREGROUND_SERVICE_SPECIAL_USE` requires Android 14+.
- **API Key Management:** Users must provide their own API keys for AI providers. Keys are stored locally encrypted but are transmitted to the respective AI provider during requests.
- **No Offline Mode:** All grammar checking requires an active internet connection to reach AI provider APIs.

## Privacy Policy

GrammarFloat is designed with privacy as a core principle:

- **No Data Collection:** The app does not collect, store, or transmit any personal data, usage analytics, or crash reports to any third party (including the developer).
- **Local API Key Storage:** Your AI provider API keys are stored locally on your device using Android's encrypted `EncryptedSharedPreferences`. They never leave your device except when making direct API calls to your chosen provider.
- **Direct AI Communication:** Text you send for grammar checking is transmitted **directly from your device** to the AI provider you selected (Anthropic, OpenAI, Google Gemini, or any custom OpenAI-compatible endpoint you configure). The developer has no access to this data.
- **No Intermediary Servers:** There are no backend servers, proxies, or logging infrastructure operated by the developer.
- **Permissions:** The app requests only the permissions strictly required for its functionality (overlay, accessibility, internet, notifications). See the [Permissions](#permissions) section for details.
- **Open Source:** The full source code is available for audit. You can verify the privacy claims by inspecting the code.

**Data Shared with AI Providers:** When you use grammar correction, explanation, or tone adjustment features, the selected text and your prompt are sent to the configured AI provider's API.

See [SECURITY.md](SECURITY.md) for vulnerability reporting guidelines.

## Reporting Issues / Feature Requests

For **functional bugs**, **feature requests**, or **general questions**, use [GitHub Issues](https://github.com/1arunjyoti/GrammarFloat/issues):

1. Search existing issues first to avoid duplicates
2. Click "New Issue"
3. Choose the appropriate template (Bug Report, Feature Request, or Question)
4. Provide:
   - **Device/OS**: Android version, device model
   - **App Version**: Git commit hash or build date
   - **Steps to Reproduce**: Clear, minimal steps
   - **Expected vs Actual Behavior**
   - **Logs**: `adb logcat` output if relevant (filter: `GrammarFloat` or package name)
   - **Screenshots/Video**: If applicable

**Do not** use Issues for security vulnerabilities — see [SECURITY.md](SECURITY.md).

## Contributing

Pull requests are welcome! Please:
1. Fork the repo
2. Create a feature branch (`git checkout -b feature/your-feature`)
3. Follow existing code style (Kotlin, XML, Gradle KTS)
4. Write tests for new functionality
5. Ensure `./gradlew testDebugUnitTest` and `./gradlew connectedAndroidTest` pass
6. Submit a PR with a clear description

## Useful and Important Commands

Here are standard Gradle commands for building and testing the app:

**Build a debug APK:**
```bash
./gradlew assembleDebug
```

**Run unit tests:**
```bash
./gradlew testDebugUnitTest
```

**Run instrumented tests:**
```bash
./gradlew connectedAndroidTest
```

**Clean the project:**
```bash
./gradlew clean
```

**Build a signed release APK (Requires keystore configuration):**
```bash
./gradlew assembleRelease
```

## Releasing

See [RELEASING.md](RELEASING.md) for the full procedure, including required secrets and troubleshooting.

**Build a signed APK locally** (bumps the version, builds, verifies the signature):

```powershell
.\release.ps1                 # patch bump: 2.5.7 -> 2.5.8
.\release.ps1 -Bump minor     # 2.5.7 -> 2.6.0
.\release.ps1 -DryRun         # preview without changing anything
```

**Publish through CI** by pushing a tag containing `--release`:

```bash
git tag v2.6.0--release
git push origin v2.6.0--release
```

The release body comes from the matching `## <version>` section in [CHANGELOG.md](CHANGELOG.md); if that section is missing, GitHub's auto-generated notes are used.

