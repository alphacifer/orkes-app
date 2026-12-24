# Orkes for iPhone

The Orkes app for iPhone and iPad. It pairs with Orkes on your computer by QR code and controls it through a [tunnel](../README.md#get-started), encrypted end to end.

## Build and run

You need a Mac with Xcode 16 or later, a device with iOS 17 or later, and [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`). From this folder:

```bash
xcodegen generate
open Orkes.xcodeproj
```

In Xcode, choose your team under **Signing & Capabilities** for the Orkes target, pick your device and press **Run**.

`Orkes.xcodeproj`, `Info.plist` and the entitlements file are written from [project.yml](project.yml). Change that file, not the results, then generate again.

## Notifications

The app asks for push notifications, which need a paid Apple Developer team whose App ID has Push Notifications turned on. To build without them, delete the `aps-environment` line and the `properties:` line above it in `project.yml`, then generate again.

The tunnel sends the notifications, so it needs your APNs key. If you change the app's bundle id from `com.orkes.remote`, set the tunnel's `APNS_TOPIC` to the new one. An app run from Xcode also needs `APNS_SANDBOX=1` on the tunnel.

## Test

The models and view models are a separate package, tested on the Mac without a simulator:

```bash
cd OrkesKit
swift test
```

## What is where

| Folder | What it holds |
| --- | --- |
| [Orkes](Orkes) | The app: its screens, the QR code scanner and push notifications |
| [OrkesKit/Sources/OrkesKit/Noise](OrkesKit/Sources/OrkesKit/Noise) | The encryption between the phone and the computer |
| [OrkesKit/Sources/OrkesKit/Pairing](OrkesKit/Sources/OrkesKit/Pairing) | Reading the QR code |
| [OrkesKit/Sources/OrkesKit/Protocol](OrkesKit/Sources/OrkesKit/Protocol) | The messages exchanged with Orkes |
| [OrkesKit/Sources/OrkesKit/Store](OrkesKit/Sources/OrkesKit/Store) | The phone's key and paired computers, kept in the Keychain |
| [OrkesKit/Sources/OrkesKit/Tunnel](OrkesKit/Sources/OrkesKit/Tunnel) | The connection through the tunnel |
| [OrkesKit/Sources/OrkesKit/ViewModels](OrkesKit/Sources/OrkesKit/ViewModels) | What each screen shows and does |
