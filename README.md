# Nexa Talk

Nexa Talk is an Android app for local-network push-to-talk voice and text.

## Included in this build
- Kotlin + Jetpack Compose Android application.
- Local Wi-Fi / mobile-hotspot LAN text messaging using UDP broadcast.
- Live half-duplex voice transmission using PCM audio over IP multicast.
- Microphone permission prompt and Talk / Stop controls.
- No Firebase, account login, or paid API required for local-network mode.
- GitHub Actions debug APK build.

## How to use
1. Connect two or more Android phones to the same Wi-Fi router, or connect them to one phone's hotspot.
2. Open Nexa Talk on each phone and tap Connect.
3. Grant microphone permission when prompted.
4. Use Talk to transmit voice and Stop Talking to release.
5. Use Chats to send local text messages.

## Network limitations
All phones must be on the same reachable LAN. Some routers/hotspots block client-to-client traffic, UDP broadcast, or multicast; in that case voice/chat discovery may not work on that network. Use a normal Wi-Fi router or a hotspot that allows connected clients to communicate.

This build does not yet include cross-internet calling, TURN relay, Wi-Fi Direct, Bluetooth transport, file/image sharing, or persistent chat history. Those need separate implementations and testing. Audio multicast is not encrypted; use only on a trusted local network.

## Build
GitHub Actions workflow: **Build Nexa Talk APK**. It builds a debug APK with JDK 17 and Gradle 8.9.
