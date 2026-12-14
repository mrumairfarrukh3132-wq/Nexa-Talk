# Nexa Talk

Nexa Talk is an Android app for local-network push-to-talk voice and text.

## Implemented in this source revision
- Kotlin + Jetpack Compose Android application.
- Local Wi-Fi / mobile-hotspot LAN text messaging using UDP broadcast.
- Live half-duplex voice transmission using PCM audio over IP multicast.
- Press-and-hold push-to-talk control; transmission stops on release.
- Local chat history saved on the phone (last 300 messages).
- Microphone permission prompt and connection controls.
- Separate audio transmit socket and receive multicast socket.
- Automatic local engine cleanup when the app screen is disposed.
- No Firebase, account login, or paid API required for local-network mode.
- GitHub Actions debug APK build.

## How to use
1. Connect two or more Android phones to the same Wi-Fi router, or connect them to one phone's hotspot.
2. Open Nexa Talk on each phone and tap Connect.
3. Grant microphone permission.
4. Press and hold the TALK circle while speaking; release to stop.
5. Use Chats to send local text messages. The local chat history is retained on the device.

## Network and security limitations
All phones must be on the same reachable LAN. Some routers/hotspots block client-to-client traffic, UDP broadcast, or multicast; in that case voice/chat may not work on that network. Audio and chat are not encrypted in this LAN prototype; use only on a trusted local network.

## Not yet implemented
- Cross-internet calling between different Wi-Fi/mobile networks. This requires a signaling service and usually a TURN relay; a SIM card without mobile data/internet cannot bridge separate networks.
- Bluetooth and Wi-Fi Direct transports.
- Private/group rooms, verified user directory, delivery/read receipts.
- Voice-note recording, image/file sharing, and remote push notifications.
- Background calling service and production-grade encrypted transport.

## Build
GitHub Actions workflow: **Build Nexa Talk APK**. It builds a debug APK with JDK 17 and Gradle 8.9.
