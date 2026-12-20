# PC Connect Android

A standalone Android Studio Kotlin/Jetpack Compose foundation for a future PC Connect Windows remote-control client. Package: `com.pcconnect.android`.

## Current status

This is a UI and local-data foundation, not a functioning remote desktop client. It currently provides:

- A Material 3 Compose interface with Hosts, Remote Session, and Settings sections.
- Manual host entry with display name, host name/IP address, and an optional explicitly supplied port.
- A saved endpoint list persisted locally in app-private SharedPreferences.
- Pure Kotlin input validation with JVM unit tests.
- Explicit `Not connected` status and a remote display placeholder that says **No active stream yet**. No video, screenshot, sample feed, discovery, or network connection is simulated.

Automatic Windows host discovery, pairing/authentication, transport, remote screen capture/streaming, input forwarding, clipboard, and audio are **not implemented**. Adding a host only saves user-entered endpoint information; it does not prove the PC exists or is paired. There are no credentials, network permissions, connection attempts, or background capture in this project.

## Build

Requirements: Android Studio with Android SDK Platform 35 installed, Android Build Tools for API 35, and JDK 17 or newer. This sandbox has Java 21 and the Gradle 8.9 wrapper, but **does not have an Android SDK**. The `:app:testDebugUnitTest` task was attempted and stopped before compilation with `SDK location not found`; no APK or test result is claimed.

1. Open this `android` directory in Android Studio.
2. Allow Gradle to sync and download the declared plugins/dependencies.
3. Ensure SDK 35 is installed (SDK Manager) and choose a device/emulator with API 26 or newer.
4. Build and run the `app` configuration.

From the project directory, use the included Gradle 8.9 wrapper:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

On Windows use `gradlew.bat` with the same task names. The project uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21 with its Compose compiler plugin, compile/target SDK 35, minimum SDK 26, and Compose BOM 2024.12.01. Java/Kotlin bytecode targets Java 17.

## Security and privacy notes

Saved host names, addresses, and optional ports are stored only in this app's private SharedPreferences. They are not credentials. No cleartext-traffic opt-in, network permission, TLS exception, trust-all certificate handler, or hidden capture path is present. No protocol is selected or implemented. Before adding remote access, design explicit pairing and threat-model the protocol, authenticate both peers, validate certificates/keys normally, minimize stored secrets, and make capture/session state user-visible. Do not treat a manually entered address as consent or authentication.

## Roadmap

1. Define the Windows host protocol and an authenticated, explicit pairing flow.
2. Implement a secure, testable connection layer and truthful lifecycle/status reporting.
3. Add opt-in discovery only after specifying its transport, consent, and LAN behavior.
4. Implement visible, user-started screen capture/streaming and explicit session controls.
5. Add remote input, clipboard, and audio only with appropriate permissions and security review.
6. Expand unit, instrumentation, protocol, and security tests; verify behavior against a real Windows host.

No roadmap item should be interpreted as an existing capability.
