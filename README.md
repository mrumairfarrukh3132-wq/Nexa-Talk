# Nexa Talk

Nexa Talk is an Android-first, offline-first push-to-talk and messaging project.

## Planned communication
- Same Wi-Fi / mobile hotspot: local network voice and text without internet.
- Bluetooth: nearby device messaging and supported audio experiments.
- Wi-Fi Direct: peer-to-peer local connection.
- Internet mode: communication across different networks requires a signaling/backend service and may require TURN relay infrastructure.

## Current project status
- Android Kotlin + Jetpack Compose project scaffold.
- Initial dark UI with Talk, Chats, and Settings navigation.
- GitHub Actions workflow builds a debug APK.
- IMPORTANT: The current Talk button is UI-only. Live microphone streaming, device discovery, chat transport, Bluetooth, and Wi-Fi Direct are not implemented yet.

## Build
Run gradle assembleDebug with JDK 17 and Gradle 8.9, or run the Build Nexa Talk APK workflow from GitHub Actions.
