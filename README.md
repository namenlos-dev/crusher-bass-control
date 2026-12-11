<div align="center">

# Crusher Bass Control

**Open-source Companion App for the Skullcandy Crusher ANC 2 — Real-time 10-band haptic bass DSP, 5-band hardware Custom EQ, ANC/Button controls & offline voice control**
*Available for Android, Windows, Linux & macOS*

[![CI](https://github.com/namenlos-dev/crusher-bass-control/actions/workflows/ci.yml/badge.svg)](https://github.com/namenlos-dev/crusher-bass-control/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/namenlos-dev/crusher-bass-control?color=ECEEF2&label=Release&labelColor=131417)](https://github.com/namenlos-dev/crusher-bass-control/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-34D399.svg)](LICENSE)
[![Platforms](https://img.shields.io/badge/Platforms-Android%20%7C%20Windows%20%7C%20Linux%20%7C%20macOS-131417.svg)](#quick-start)

[**Download Latest Android APK**](https://github.com/namenlos-dev/crusher-bass-control/releases/latest) · [**Desktop 1-Click Installer**](desktop-python/README.md) · [**Report a Bug**](https://github.com/namenlos-dev/crusher-bass-control/issues/new?template=bug_report.md) · [**Request a Feature**](https://github.com/namenlos-dev/crusher-bass-control/issues/new?template=feature_request.md)

</div>

---

## Why Crusher Bass Control?

Out of the box, the Skullcandy Crusher ANC 2 uses a fixed haptic bass slider — meaning vocals, guitars, and quiet passages often rumble unnecessarily while deep sub-bass drops could hit much harder.

**Crusher Bass Control** analyzes your live audio (`20–200 Hz`) in real time and dynamically drives the Crusher ANC 2 haptic motor over Bluetooth SPP (**RFCOMM Channel 9**), while giving you full native control over the headset's **Airoha AB1568 DSP** (**RFCOMM Channel 21**) and **offline Opus voice stream** (**RFCOMM Channel 11**).

```mermaid
flowchart LR
    A["Live System Audio"] --> B["Real-Time FFT (20-200 Hz)"]
    B --> C["10-Band Auto EQ + Multipoint Threshold"]
    C --> D["Attack / Release Envelope"]
    D --> E["Bluetooth SPP (RFCOMM Ch. 9 / 11 / 21)"]
    E --> F["Crusher ANC 2 Haptics & AB1568 DSP"]
```

---

## Key Features

- **Unified Companion Design (Matte Obsidian & Brushed Silver)**
  - **Android:** Hero Headset Card (headphones render, live Haptic Ring, telemetry, Connect/Pause) above a clean **2×3 rounded-square tile grid** (**Bass Control**, **On-Device EQ**, **ANC**, **Voice Control**, **Extras**, **Settings**) opening dedicated sub-pages with zero endless scrolling.
  - **Desktop:** Responsive **3-column Bento dashboard** with custom pill toggle switches, glowing platinum spectrum curve, system tray integration, and hardware metadata readout.
- **Real-Time 10-Band Haptic Bass DSP (`20–165 Hz`)**
  - Interactive live spectrum canvas with draggable **10-band Boost Curve (`%`)** and **10-point Multipoint Threshold Curve (`dB`)**, plus built-in & user-saved **Bass Presets**.
  - **3 Control Modes (`Full-Auto`, `Auto-THR`, `Manual`)**:
    - **Auto EQ (in Full-Auto):** Detects each song's bass signature and smoothly switches between **Only Subbass**, **Tiefbass**, **Kick-Punch**, **Kick-Bass**, **Mid-Bass**, **Warm**, and **Balanced**.
    - **4 Multipoint Threshold Modes (`Auto`, `Boost`, `Kick`, `Soft`):** Automatically adapts per track with hysteresis and instant song-change reset.
- **5-Band On-Device Hardware Custom EQ & Presets (RFCOMM Ch. 21 RACE)**
  - Switch between **Music**, **Bass Boost**, **Podcast**, and **Custom** EQ directly on the headset chip.
  - **5-Band Custom Hardware PEQ Studio (`60 Hz, 250 Hz, 1 kHz, 4 kHz, 12 kHz`, `-12..+12 dB`):** Encodes real-time 24-bit Q23/Q22/Q20 HiFi3 DSP biquads (`RACE 0x0E03`) for 44.1 kHz & 48 kHz, saves UI values to headset NVKey (`RACE 0x0E2B`), and reads back stored values on connect (`NVKey 0xEF00`).
  - Includes **6 built-in EQ presets** (*Flat, Bass Boost, V-Shape, Warm, Vocal Clarity, Treble Air*) plus unlimited user-saved Custom EQ presets.
- **Full Headset Controls (RFCOMM Ch. 9 AT & Ch. 21 RACE)**
  - **ANC & Stay-Aware (Talk-Through):** Switch between ANC, Stay-Aware, and Off, plus adjustable **ANC / Stay-Aware Level (`0–100 %`, `-20 dB..0 dB`)**.
  - **Multipoint Pairing Toggle:** Enable or disable 2-device multipoint connection.
  - **12-Gesture Button Mapping:** Customize all 12 headset button actions (`Vol+`, `Mid`, `Vol-`, `Wheel 2×`).
  - **Physical Crusher Wheel *(In Development — off by default)*:** Optional wheel remapping for Threshold, Modes/Presets, Volume, or Auto-Sensitivity.
- **Extras: DSP Bass Boost & 3D Sound**
  - **DSP Bass Boost:** Activates the headset chip's hardware Bass Boost EQ + low-end DSP lift while remembering and restoring your previous EQ when toggled off.
  - **3D Sound:** Spatial haptic release widening + Linux PipeWire/PulseAudio virtual surround sink (`Desktop`) and standard OEM-agnostic Android `Spatializer` API 32+ status & system sound settings shortcut (`Android`).
- **Auto-Connect, Start at Launch & Persistent Offline Voice Control**
  - **Auto-Connect:** Automatically connects when Crusher ANC 2 is already connected (on app launch, via Android `ACTION_ACL_CONNECTED` background receiver, and via Desktop startup/periodic retry).
  - **Desktop Autostart & System Tray:** Cross-platform **Start at Launch** (`Windows` Registry Run, `Linux` XDG Autostart, `macOS` LaunchAgent) + **Open minimized** to tray.
  - **Offline Voice Control (RFCOMM Channel 11 — Opus + Vosk):** Remembers your enabled state across restarts and auto-starts on connect. Direct commands (*Pause, Next, Previous, Volume Up/Down*) + wakeword **„Computer“** with chime (*Bass on/off, Auto EQ, Kick-Punch, Tiefbass, Spotify*, etc.).
- **Multi-Language UI (`System Auto`, `Deutsch`, `English`, `Español`, `Français`)**
  - Instant in-app language switcher across both Android and Desktop.

---

## Quick Start

### 1. Android App (Android 12+ / API 31+)

1. Download the latest **`CrusherBassControl-vX.Y.Z.apk`** from [**GitHub Releases**](https://github.com/namenlos-dev/crusher-bass-control/releases/latest) and install it.
2. Connect your **Skullcandy Crusher ANC 2** via Bluetooth, open the app, and grant Bluetooth & Audio permissions — the app automatically connects to your headset.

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

Documented via live Bluetooth HCI snooping (`btsnoop`) & Airoha RACE inspection:

| Channel | Purpose | Commands / Format |
| :--- | :--- | :--- |
| **RFCOMM 9** | Haptic, ANC & Buttons (AT) | `AT.CRUSHER=on/level,<0..100>`, `AT.UIAUDIO=anc,on/off \| transparency,on`, `AT.UI=used/set,headset,<btn>,<action>`, `AT.UIVOICE=...` |
| **RFCOMM 11** | Headset Microphone Stream | 320-byte packets = 8 × 40-byte raw RFC 6716 Opus frames (`TOC 0xB8`, CELT WB, 16 kHz, Mono, 20 ms) |
| **RFCOMM 21** | Airoha AB1568 RACE (Binary) | ANC/Stay-Aware Gain (`06 0E`), On-Device EQ (`00 09` / `01 09`), 5-Band Custom PEQ (`03 0E` Realtime Biquads, `2B 0E` Save UI, `00 0A 00 EF` Read UI), Multipoint (`82 2C` / `83 2C`) |

---

## Project Structure

```text
.
├── app/                     # Android app (Kotlin, Jetpack Compose, MinSDK 31, TargetSDK 35)
├── desktop-python/          # Cross-platform Desktop app (Python 3.10+, PySide6)
│   ├── install.bat          # 1-click Windows installer
│   ├── install.sh           # 1-click Linux & macOS installer
│   ├── install.py           # Cross-platform core installer
│   ├── main.py              # PySide6 3-column Bento Companion UI & System Tray
│   ├── spectrum_widget.py   # Custom ToggleSwitch, Headphones Hero, Ring Gauge & Spectrum Canvas
│   ├── boost_engine.py      # 10-band DSP, Auto EQ & 4-mode Multipoint Threshold engine
│   ├── bluetooth_manager.py # RFCOMM Ch. 9/11/21 (AF_BLUETOOTH + macOS IOBluetooth + Airoha RACE)
│   ├── audio_capture.py     # WASAPI (Win) / PipeWire-Pulse (Linux) / BlackHole (macOS)
│   ├── spatial_audio.py     # Cross-platform 3D Sound / PipeWire virtual surround controller
│   ├── autostart.py         # Cross-platform Start-at-Launch (Win Registry / Linux XDG / macOS LaunchAgent)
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
