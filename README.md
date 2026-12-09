# Crusher Bass Control

Real-time dynamic haptic bass control for the **Skullcandy Crusher ANC 2** — available for **Android** (Kotlin / Jetpack Compose) and **Desktop** (Python / PySide6 for Windows, Linux & macOS).

Instead of a static haptic level, **Crusher Bass Control** analyzes the live audio spectrum (`20–200 Hz`) in real time and dynamically modulates the Crusher ANC 2 haptic motor over Bluetooth SPP (RFCOMM Channel 9), with optional offline voice control over RFCOMM Channel 11.

---

## Features

- **Real-Time 10-Band Bass DSP (`20–165 Hz`)**
  - Interactive live spectrum canvas with draggable **10-band Boost Curve (`%`)** and **10-point Multipoint Threshold Curve (`dB`)**.
  - Smooth Attack/Release envelope follower with punchy 14 dB headroom scaling.
- **3 Control Modes (`Full-Auto`, `Auto-THR`, `Manual`)**
  - **Auto EQ (in Full-Auto):** Automatically detects each song's spectral signature and switches smoothly between **Only Subbass**, **Tiefbass**, **Kick-Punch**, **Kick-Bass**, **Mid-Bass**, **Warm**, and **Balanced** (or select any profile manually).
  - **4 Multipoint Threshold Modes (`Auto`, `Boost`, `Kick`, `Soft`):**
    - **Boost:** Keeps deep bass (`20–70 Hz`) open while gating upper bass (`85–165 Hz`).
    - **Kick:** Isolates the single dominant kick frequency (`28–105 Hz`) with a narrow V-notch and snappy envelope (`≤ 14 ms / 130 ms`).
    - **Soft:** Selective threshold with gentle output cap (`~42 %`) and smooth envelope (`≥ 46 ms / 260 ms`) for calm/acoustic tracks.
    - **Auto:** Automatically switches between `Soft`, `Kick`, and `Boost` per song with hysteresis and instant song-change reset.
- **Physical Crusher Wheel Integration**
  - Tracks headset level baseline to detect wheel direction cleanly: adjusts threshold in Manual mode, or cycles profiles/modes, adjusts volume, or tunes auto-sensitivity in Auto modes.
- **Multi-Language UI (`System Auto`, `Deutsch`, `English`, `Español`, `Français`)**
  - Instant in-app language switcher in both Android and Desktop apps (persisted in settings).
- **Offline Voice Control (RFCOMM Channel 11 — Opus + Vosk)**
  - Decodes the headset's native 16 kHz Opus voice stream (`TOC 0xB8`, 8 × 40-byte frames) completely offline.
  - Direct commands (*Pause, Weiter, Zurück, Lauter, Leiser*) + wakeword **„Computer“** with bell chime and 5-second command window (*Bass an/aus, Auto EQ, Kick-Punch, Tiefbass, Spotify*, etc.).

---

## Project Structure

```text
.
├── app/                     # Android app (Kotlin, Jetpack Compose, MinSDK 31, TargetSDK 35)
├── desktop-python/          # Cross-platform Desktop app (Python 3.10+, PySide6)
│   ├── install.bat          # 1-click Windows installer (auto-installs Python, venv, pip & launchers)
│   ├── install.sh           # 1-click Linux / macOS installer
│   ├── install.py           # Cross-platform core installer
│   ├── main.py              # PySide6 GUI application
│   ├── boost_engine.py      # 10-band DSP, Auto EQ & 4-mode Multipoint Threshold engine
│   ├── bluetooth_manager.py # Native AF_BLUETOOTH RFCOMM Channel 9 & 11 manager
│   ├── audio_capture.py     # WASAPI Loopback (Windows) & PipeWire/PulseAudio (Linux)
│   └── voice_control.py     # Offline Opus (PyAV) + Vosk voice command engine
├── .github/workflows/ci.yml # CI workflow for Android & Python unit tests
└── README.md
```

---

## Quick Start

### 1. Desktop App (Windows, Linux & macOS)

Pair your **Skullcandy Crusher ANC 2** normally in your OS Bluetooth settings first.

- **Windows:** Double-click [`desktop-python/install.bat`](desktop-python/install.bat), then start via `launch_windows.bat` (or `launch_windows_silent.vbs` without a console window).
- **Linux / macOS:**
  ```bash
  cd desktop-python
  chmod +x install.sh
  ./install.sh
  ```
  Then run `./launch_linux.sh` (Linux) or double-click `launch_macos.command` (macOS).

See [`desktop-python/README.md`](desktop-python/README.md) for details.

### 2. Android App

Requires **Android 12+ (API 31)** and JDK 17+ / Android SDK 35.

```bash
# Run unit tests
./gradlew :app:testDebugUnitTest

# Build Release APK
./gradlew :app:assembleRelease
```

The built APK will be located at `app/build/outputs/apk/release/app-release.apk`.

---

## Crusher ANC 2 Bluetooth SPP Protocol

| Channel | Purpose | Commands / Format |
| :--- | :--- | :--- |
| **RFCOMM 9** | Haptic & Control (AT) | `AT.CRUSHER=on`, `AT.CRUSHER=level,<0..100>`, `AT.CRUSHER?`, `AT.UIVOICE=enable`, `AT.UIVOICE=start,spp` |
| **RFCOMM 11** | Headset Microphone Stream | 320-byte packets = 8 × 40-byte raw RFC 6716 Opus frames (`TOC 0xB8`, CELT WB, 16 kHz, Mono, 20 ms) |

---

## Disclaimer

This is an unofficial open-source community project and is **not** affiliated with, endorsed by, or connected to Skullcandy, Inc.

## License

This project is licensed under the [MIT License](LICENSE).
See [NOTICE](NOTICE) for trademark disclosures and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for all third-party library attributions.
