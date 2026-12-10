# Sola

Sola is a lightweight Android chat client for a self-hosted chat/agent server. Think of it as a minimal, bring-your-own-server chat app: you point it at a server URL, authenticate with a password, and then have ongoing AI conversations from your phone.

## What it does

- **Connect to a server**: Enter the endpoint URL and password on the login screen. The connection can be remembered for next time.
- **Chat sessions**: Browse, create, rename, and archive conversation sessions.
- **Messages**: Send messages and receive streamed responses, with the conversation history kept on the server and paginated as you scroll.
- **Appearances**: Material 3 theming with a persistent high-contrast appearance option.

## Architecture

A single-module app (`:app`) built with Kotlin and Jetpack Compose, following a simple layered structure:

```
app/src/main/java/com/phpizza/sola/
├── MainActivity.kt        # Entry point; sets the theme and shows the login screen
├── data/
│   ├── model/             # Domain models (ChatSession, ChatMessage, MessageSender)
│   ├── network/           # Retrofit API service, DTOs, and OkHttp client setup
│   ├── repository/        # ChatRepository interface + network and in-memory implementations
│   └── auth/              # Server URL/session preferences
└── ui/
    ├── login/             # Login screen + ViewModel
    ├── chat/              # Chat screen, components, ViewModel, and UI state
    └── theme/             # Material 3 theme, typography, and appearance settings
```

- **UI layer**: Compose screens driven by ViewModels exposing state via `StateFlow`. Screens live in `ui/`, with UI state kept alongside the UI.
- **Data layer**: A `ChatRepository` abstraction isolates the UI from the backend. `NetworkChatRepository` talks to the server through a Retrofit service (`api/v1/sessions`, `api/v1/runs`, etc.), while an in-memory implementation backs previews and tests.
- **Networking**: OkHttp + Retrofit with Gson, token-based authorization, and HTTP logging disabled in release builds.

## Building

Use the Gradle wrapper from the repository root (requires the Android SDK; configure via `local.properties`):

```bash
./gradlew :app:assembleDebug      # build the debug APK
./gradlew :app:installDebug       # install on a device or emulator
./gradlew :app:testDebugUnitTest  # run JVM unit tests
```

The app supports API 26 and above and targets the latest SDK. Server URLs and credentials are configured at runtime through the login flow — nothing sensitive is stored in the repository.