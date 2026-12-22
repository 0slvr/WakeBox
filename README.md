<div align="center">

<img src="docs/icon.png" width="96" alt="WakeBox icon">

# WakeBox

**Wake your PC from anywhere. No port forwarding, no static IP.**

[![Latest release](https://img.shields.io/github/v/release/0slvr/WakeBox?label=version)](https://github.com/0slvr/WakeBox/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/0slvr/WakeBox/total)](https://github.com/0slvr/WakeBox/releases)
![Android 5.0+](https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white)

[**Download APK**](https://github.com/0slvr/WakeBox/releases/latest) · [Setup](#-quick-start) · [Troubleshooting](#-pc-not-waking) · [العربية](README.ar.md)

</div>

---

## How it works

Your phone sends a signed command over the internet to a **home box**: any Android device that stays on at home, such as a TV box or an old phone. The box then sends a Wake-on-LAN magic packet to your PC.

```mermaid
flowchart LR
    A[📱 Your phone] -- signed command --> B[☁️ Message server]
    B --> C[📦 Home box]
    C -- Wake-on-LAN --> D[💻 Your PC]
    A -. same Wi-Fi: direct .-> D
```

The message server is Firebase Realtime Database, with [ntfy.sh](https://ntfy.sh) (or your own ntfy server) as backup.

## ✨ Features

- **One-tap wake** from the app, a home-screen widget, a shortcut or a Quick Settings tile
- **Confirmation** that the PC actually started
- **Schedules** that run on the home box, even when your phone is off
- **Multiple PCs, boxes and homes**
- **Easy pairing** with a QR code or a short one-time code
- **Offline-home alerts** and power-cut detection
- **Direct mode** on the same Wi-Fi, including a no-account guest mode
- **Simple and Advanced** modes
- English, العربية, فارسی and Türkçe

## 🚀 Quick start

**You need:** a PC with Wake-on-LAN (wired Ethernet recommended), an Android device that stays on at home, and your Android phone (Android 5.0+).

1. Install the APK on both Android devices.
2. On the home device, choose **The box at home** and allow background running.
3. On your phone, choose **My phone** and scan the QR code shown on the box.
4. Add your PC with **Find my PC automatically**, or type its MAC address.
5. Shut the PC down and tap wake.

## 🔧 PC not waking?

| Where | Setting |
|---|---|
| BIOS/UEFI | Enable **Wake on LAN** / **Power On By PCI-E** |
| BIOS/UEFI | Disable **ErP / EuP / Deep Sleep** |
| Windows power options | Turn off **Fast startup** |
| Network adapter → Power Management | Allow the device to wake the computer |
| Network adapter → Advanced | Enable **Wake on Magic Packet** |

## 🔒 Security

- Commands are signed, and old or replayed commands are rejected.
- The pairing QR code changes every 2 minutes and works only once.

## 🛠 Build from source

Requires JDK 17 and Gradle 8.11.1.

```bash
gradle assembleGithubDebug     # GitHub build (self-updating)
gradle bundlePlayRelease       # Google Play bundle
```

Release signing reads `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. For Google sign-in, see [GOOGLE_SIGNIN.md](GOOGLE_SIGNIN.md).
