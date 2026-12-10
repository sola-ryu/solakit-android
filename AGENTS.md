# Repository Guidelines

## Project Structure & Module Organization

Sola is a single-module Android chat app built with Kotlin and Jetpack Compose. Application code lives in `app/src/main/java/com/phpizza/sola/`:

- `data/`: domain models, Retrofit API services and DTOs, repositories, and server preferences.
- `ui/`: login and chat screens, view models, reusable chat components, and theme settings.
- `MainActivity.kt`: application entry point.

Android resources are in `app/src/main/res/`, with platform configuration in `app/src/main/AndroidManifest.xml`. JVM tests live in `app/src/test/`; device tests live in `app/src/androidTest/`. Dependency versions are centralized in `gradle/libs.versions.toml`.

## Build, Test, and Development Commands

Use the checked-in Gradle wrapper from the repository root. Configure the Android SDK through Android Studio or untracked `local.properties`. The daemon toolchain is configured for JDK 25; the app targets SDK 37 and supports API 26 onward.

- `./gradlew :app:assembleDebug`: build the debug APK.
- `./gradlew :app:installDebug`: install on a connected device or emulator; launch through Android Studio or the device launcher.
- `./gradlew :app:testDebugUnitTest`: run JVM unit tests.
- `./gradlew :app:connectedDebugAndroidTest`: run instrumented tests on a device or emulator.
- `./gradlew :app:lintDebug`: run Android Lint.

## Coding Style & Naming Conventions

Follow existing Kotlin style: four-space indentation, `UpperCamelCase` types and composable functions, `lowerCamelCase` properties and ordinary functions, and `UPPER_SNAKE_CASE` constants. Keep filenames aligned with their main type, such as `ChatViewModel.kt`. Keep networking in `data/network`, repository behavior in `data/repository`, and screen state alongside its UI. Use Android Studio formatting; no standalone formatter is configured.

## Testing Guidelines

Use JUnit 4 for JVM tests and AndroidX JUnit, Espresso, or Compose testing APIs for device tests. Name classes `*Test` and use descriptive methods such as `getSessions_fetchesFromNetwork`. Follow the existing fake API service pattern for repository tests. Cover changed behavior and failure cases; no coverage threshold is configured.

## Commit & Pull Request Guidelines

Existing commits use short, imperative subjects, such as “Add persistent high-contrast appearance mode.” Follow that convention and keep changes focused. PRs should explain the behavior change, link relevant issues, and record validation commands and results. Include screenshots for UI changes.

## Security & Configuration

Keep SDK paths and credentials out of commits. Configure server URLs and tokens through the login flow. Preserve authorization-header redaction and disabled HTTP logging in release builds.
