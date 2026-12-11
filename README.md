<div align="center">

# Crusher Bass Control

**Real-time 10-band dynamic haptic bass controller, Auto-EQ & offline voice control for the Skullcandy Crusher ANC 2**
*Available for Android, Windows, Linux & macOS*

[![CI](https://github.com/namenlos-dev/crusher-bass-control/actions/workflows/ci.yml/badge.svg)](https://github.com/namenlos-dev/crusher-bass-control/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/namenlos-dev/crusher-bass-control?color=FF7A00&label=Release)](https://github.com/namenlos-dev/crusher-bass-control/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-2997FF.svg)](LICENSE)
[![Platforms](https://img.shields.io/badge/Platforms-Android%20%7C%20Windows%20%7C%20Linux%20%7C%20macOS-151A23.svg)](#quick-start)

[**Download Latest Android APK**](https://github.com/namenlos-dev/crusher-bass-control/releases/latest) · [**Desktop 1-Click Installer**](desktop-python/README.md) · [**Report a Bug**](https://github.com/namenlos-dev/crusher-bass-control/issues/new?template=bug_report.md) · [**Request a Feature**](https://github.com/namenlos-dev/crusher-bass-control/issues/new?template=feature_request.md)

</div>

---

## Why Crusher Bass Control?

Out of the box, the Skullcandy Crusher ANC 2 uses a fixed haptic bass slider — meaning vocals, guitars, and quiet passages often rumble unnecessarily while deep sub-bass drops could hit much harder.

**Crusher Bass Control** analyzes your live audio (`20–200 Hz`) in real time and dynamically drives the Crusher ANC 2 haptic motor over Bluetooth SPP (**RFCOMM Channel 9**), so the bass hits **only** on the exact frequencies and kicks you want — automatically adapting to every song.

```mermaid
flowchart LR
    A["Live System Audio"] --> B["Real-Time FFT (20-200 Hz)"]
    B --> C["10-Band Auto EQ + Multipoint Threshold"]
    C --> D["Attack / Release Envelope"]
    D --> E["Bluetooth SPP (RFCOMM Ch. 9)"]
    E --> F["Crusher ANC 2 Haptic Motor (0-100%)"]
```

---

## Key Features

- **Real-Time 10-Band Bass DSP (`20–165 Hz`)**
  - Interactive live spectrum canvas with draggable **10-band Boost Curve (`%`)** and **10-point Multipoint Threshold Curve (`dB`)**.
  - Smooth Attack/Release envelope follower with punchy 14 dB headroom scaling.
- **3 Control Modes (`Full-Auto`, `Auto-THR`, `Manual`)**
  - **Auto EQ (in Full-Auto):** Detects each song's bass signature and smoothly switches between **Only Subbass**, **Tiefbass**, **Kick-Punch**, **Kick-Bass**, **Mid-Bass**, **Warm**, and **Balanced** (or select any profile manually).
  - **4 Multipoint Threshold Modes (`Auto`, `Boost`, `Kick`, `Soft`):**
    - **Boost:** Keeps deep bass (`20–70 Hz`) open while gating upper bass (`85–165 Hz`).
    - **Kick:** Isolates the single dominant kick frequency (`28–105 Hz`) with a narrow V-notch and snappy envelope (`≤ 14 ms / 130 ms`).
    - **Soft:** Selective threshold with gentle output cap (`~42 %`) and smooth envelope (`≥ 46 ms / 260 ms`) for calm/acoustic tracks.
    - **Auto:** Automatically switches between `Soft`, `Kick`, and `Boost` per song with hysteresis and instant song-change reset.
- **Physical Crusher Wheel Integration**
  - Tracks the headset's internal level baseline to detect wheel direction cleanly: adjusts threshold in Manual mode, or cycles profiles/modes (with TTS announcement), adjusts volume, or tunes auto-sensitivity in Auto modes.
- **Headset Controls (RFCOMM Ch. 9 AT & Ch. 21 Airoha RACE)**
  - **ANC & Stay-Aware (Talk-Through):** Switch between ANC, Stay-Aware, and Off, plus adjustable **ANC / Stay-Aware Level (`0–100 %`, `-20 dB..0 dB`)**.
  - **On-Device EQ Presets:** Switch directly between **Music**, **Bass Boost**, **Podcast**, and **Custom** EQ on the headset.
  - **Multipoint Pairing Toggle:** Enable or disable 2-device multipoint connection directly from the app.
  - **12-Gesture Button Mapping:** Customize all 12 headset button actions (`Vol+`, `Mid`, `Vol-`, `Wheel 2×`).
- **Multi-Language UI (`System Auto`, `Deutsch`, `English`, `Español`, `Français`)**
  - Instant in-app language switcher in both Android and Desktop apps (persisted in settings).
- **Offline Voice Control (RFCOMM Channel 11 — Opus + Vosk)**
  - Decodes the headset's native 16 kHz Opus voice stream (`TOC 0xB8`, 8 × 40-byte frames) 100% offline.
  - Direct commands (*Pause, Next, Previous, Volume Up/Down*) + wakeword **„Computer“** with bell chime and 5-second command window (*Bass on/off, Auto EQ, Kick-Punch, Tiefbass, Spotify*, etc.).
- **Native Cross-Platform Support**
  - **Android 12+:** Kotlin, Jetpack Compose, Material 3, Foreground Service.
  - **Windows:** Native `socket.AF_BLUETOOTH` + WASAPI Loopback (`pyaudiowpatch`).
  - **Linux:** Native `socket.AF_BLUETOOTH` + PipeWire/PulseAudio Monitor (`sounddevice`).
  - **macOS:** Native Apple `IOBluetooth` (`pyobjc-framework-IOBluetooth`) + BlackHole 2ch Loopback + AppleScript media & `say` TTS.

---

## Quick Start

### 1. Android App (Android 12+ / API 31+)

1. Download the latest **`CrusherBassControl-vX.Y.Z.apk`** from [**GitHub Releases**](https://github.com/namenlos-dev/crusher-bass-control/releases/latest) and install it.
2. Connect your **Skullcandy Crusher ANC 2** via Bluetooth, open the app, grant Bluetooth & Audio permissions, and tap **Connect**.

To build from source (JDK 17+ & Android SDK 35):
```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

### 2. Desktop App (Windows, Linux & macOS)

Pair your **Skullcandy Crusher ANC 2** normally in your OS Bluetooth settings first.

- **Windows:** Double-click [`desktop-python/install.bat`](desktop-python/install.bat) (auto-installs Python, `.venv`, updated `pip`, all packages & launchers), then start via `launch_windows.bat` or `launch_windows_silent.vbs`.
- **Linux / macOS:**
  ```bash
  cd desktop-python
  chmod +x install.sh
  ./install.sh
  ```
  Then run `./launch_linux.sh` (Linux) or double-click `launch_macos.command` (macOS).

See [`desktop-python/README.md`](desktop-python/README.md) for detailed OS setup notes (including macOS BlackHole 2ch multi-output setup).

---

## Crusher ANC 2 Bluetooth SPP Protocol

Documented via live Bluetooth HCI snooping (`btsnoop`):

| Channel | Purpose | Commands / Format |
| :--- | :--- | :--- |
| **RFCOMM 9** | Haptic, ANC & Buttons (AT) | `AT.CRUSHER=on/level,<0..100>`, `AT.UIAUDIO=anc,on/off \| transparency,on`, `AT.UI=used/set,headset,<btn>,<action>`, `AT.UIVOICE=...` |
| **RFCOMM 11** | Headset Microphone Stream | 320-byte packets = 8 × 40-byte raw RFC 6716 Opus frames (`TOC 0xB8`, CELT WB, 16 kHz, Mono, 20 ms) |
| **RFCOMM 21** | Airoha AB1568 RACE (Binary) | ANC/Stay-Aware Gain (`06 0E`), On-Device EQ Presets (`00 09` / `01 09`), Multipoint (`82 2C` / `83 2C`) |

---

## Project Structure

```text
.
├── app/                     # Android app (Kotlin, Jetpack Compose, MinSDK 31, TargetSDK 35)
├── desktop-python/          # Cross-platform Desktop app (Python 3.10+, PySide6)
│   ├── install.bat          # 1-click Windows installer
│   ├── install.sh           # 1-click Linux & macOS installer
│   ├── install.py           # Cross-platform core installer
│   ├── main.py              # PySide6 GUI application
│   ├── boost_engine.py      # 10-band DSP, Auto EQ & 4-mode Multipoint Threshold engine
│   ├── bluetooth_manager.py # RFCOMM Ch. 9 & 11 (AF_BLUETOOTH + macOS IOBluetooth)
│   ├── audio_capture.py     # WASAPI (Win) / PipeWire-Pulse (Linux) / BlackHole (macOS)
│   ├── system_media.py      # Cross-platform media keys, volume & TTS
│   ├── i18n.py              # Multi-language strings (DE / EN / ES / FR)
│   └── voice_control.py     # Offline Opus (PyAV) + Vosk voice command engine
├── .github/workflows/ci.yml # Automated Android & Python CI tests
├── LICENSE                  # MIT License
├── NOTICE                   # Trademark & affiliation notice
└── THIRD_PARTY_LICENSES.md  # Full third-party attributions
```

---

## Contributing

Contributions, translations, new presets, and protocol discoveries for other Skullcandy models are very welcome! See [CONTRIBUTING.md](CONTRIBUTING.md) to get started.

If you find this project useful, consider giving it a **Star** ⭐ so other Crusher ANC 2 owners can find it!

## Disclaimer

This is an unofficial open-source community project and is **not** affiliated with, endorsed by, or connected to Skullcandy, Inc.

## License

This project is licensed under the [MIT License](LICENSE).
See [NOTICE](NOTICE) for trademark disclosures and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for all third-party library attributions.
