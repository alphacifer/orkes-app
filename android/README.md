# android

The Orkes app for Android: it pairs with Orkes on the desktop by the QR code Orkes shows and controls it through the tunnel, encrypted end to end.

- **Kotlin only**, build scripts included (`*.gradle.kts`); screens in Jetpack Compose.
- **MVVM**: views read view models, which use the models; view models are tested without views.
- **Noise as the desktop and the iPhone app speak it**: `Noise_IKpsk2_25519_ChaChaPoly_SHA256` to pair and `Noise_IK_25519_ChaChaPoly_SHA256` to connect, with BouncyCastle's X25519 and ChaCha20-Poly1305 and the JDK's SHA-256, checked against the same published vectors.

| Folder (`app/src/main/kotlin/com/orkes/remote`) | What it holds |
| --- | --- |
| `noise` | `Identity` (an X25519 key pair), `Handshake` (the phone's side of both handshakes), `Session` (each message encrypted, in order) and `NoiseException`. |
| `pairing` | `PairingOffer`: the `orkes://pair` link the QR code holds. Its text never shows the token or the secret. |
| `protocol` | The JSON-RPC 2.0 messages inside a session: `Message`, `RpcError`, `PhoneIntro`, `DesktopHello`, `Project`; a project's files and changes (`Files.kt`) and its chats, their entries, permission requests and choices (`Chats.kt`). |
| `tunnel` | `PhoneSocket` and `SocketOpener` (one connection through the tunnel), `OkHttpSocketOpener` (it over OkHttp's WebSocket), `ConnectionException` (why the tunnel ended it), `DesktopConnection` (an open session: requests answered by id, a large answer joined from its `rpc.part`s, the desktop's notifications in order), and `RemoteClient`, the `RemoteLink` that pairs with a desktop, connects to it and says `hello`. |
| `store` | `PairedDesktop` (a desktop this phone paired with; its text never shows the token), `DesktopStore`, and `SecretFile`, a file encrypted with an Android Keystore key, which keeps the phone's identity (`PhoneIdentity`) and its desktops (`SecretDesktopStore`). |
| `viewmodels` | `DesktopsViewModel` (the paired desktops, each online with its projects, offline or removed in Orkes), `PairingViewModel` (scan, wait for Allow, keep the desktop), `ProjectViewModels.kt` (`DesktopSession`, one connection reused and opened again once when it drops; a folder, a file, the changes and a diff, read-only) and `ChatViewModels.kt` (the project's chats, and one chat or Orchestrator session followed live: send, stop, answer a permission request, choose its agents, models and who gets the next message). |
| `ui` | The Compose screens: `MainActivity`, `DesktopsScreen` (the desktops and the pages under them), `PairingScreen`, `QrScanner` (CameraX with ML Kit's barcode scanner, on the phone), `ProjectScreens.kt` (a project's files and changes) and `ChatScreens.kt` (its chats). |
| `push` | `Push` (the Firebase Cloud Messaging token, and the chat a tapped notification names) and `PushService`. Firebase starts only when the build has the `orkes.firebase.appId`, `apiKey`, `projectId` and `senderId` Gradle properties. |

The app's icon is an adaptive icon in `app/src/main/res` (`mipmap-anydpi/ic_launcher.xml`, with an image for each screen density), made from the desktop's app icon with its background drawn past the edges, since each phone cuts its own shape.

Tests live in `app/src/test`, mirroring those folders. `tunnel/FakeTunnel.kt` plays the desktop's side of Noise behind a tunnel that can be hostile: it answers with its own key, or changes, replays, reorders or drops the desktop's messages.

## Build and test

Prerequisites: JDK 21 and the Android SDK (platform 37.2, build tools 37.0.0), with `sdk.dir` in `local.properties` or `ANDROID_HOME` set. From `android`:

```sh
./gradlew testDebugUnitTest      # the unit tests, on the JVM
./gradlew assembleDebug          # the app
```

The wrapper fetches the Gradle it names and checks its SHA-256.
