# Crusher Bass Control — Desktop (Windows, Linux & macOS)

Cross-platform Python/PySide6 Companion App for the **Skullcandy Crusher ANC 2** featuring a refined **Matte-Obsidian & Brushed-Silver 3-Column Bento UI**.

## Features
- **Native Bluetooth SPP (RFCOMM Channels 9, 11 & 21):** `socket.AF_BLUETOOTH` on Windows & Linux, native **Apple `IOBluetooth` (`pyobjc-framework-IOBluetooth`)** on macOS (cached Objective-C delegate supporting simultaneous Ch. 9/11/21).
- **Auto-Connect & Persistent Voice Control:** Automatically connects on launch (with 12 s background retry while disconnected) and restores your Channel-11 offline voice control state as soon as the headphones connect.
- **Real-Time System Audio Loopback:** Windows WASAPI (`pyaudiowpatch`), Linux PipeWire/PulseAudio Monitor (`sounddevice`), and macOS **BlackHole 2ch** with 2048-point FFT.
- **10-Band Haptic Bass DSP & Multipoint Threshold (`20–165 Hz`):** Glowing platinum live spectrum canvas with **Full-Auto (Auto EQ + 7 profiles)**, **Auto-THR**, **Manual**, and **4 Threshold Modes** (*Auto, Boost, Kick, Soft*).
- **Full Headset Controls & 5-Band Hardware Custom EQ (Airoha AB1568 RACE):**
  - **ANC / Stay-Aware / Off** + adjustable strength (`0–100 %`).
  - **On-Device EQ (`Music`, `Bass Boost`, `Podcast`, `Custom`)** + **5-Band Custom Hardware PEQ Editor** (`60 Hz, 250 Hz, 1 kHz, 4 kHz, 12 kHz`) with 6 built-in presets (*Flat, Bass Boost, V-Shape, Warm, Vocal Clarity, Treble Air*) and user-saved presets.
  - **Multipoint Pairing (2 Devices)** & **12-Gesture Button Mapping**.
- **Extras & App Controls:**
  - **DSP Bass Boost** (headset chip Bass Boost EQ + low-end lift) & **3D Sound** (Linux PipeWire/PulseAudio virtual surround + cross-platform Spatial Soundstage).
  - **Start at Launch** (Windows `HKCU\...\Run`, Linux `~/.config/autostart/`, macOS `~/Library/LaunchAgents/`) & **Open minimized** to System Tray (`--minimized`).
  - **Multi-Language UI:** `System`, `Deutsch`, `English`, `Español`, `Français`.
- **Offline Voice Control (Channel 11 Opus via PyAV + Vosk):** Direct commands (*Pause, Next, Previous, Volume Up/Down*) + wakeword **„Computer“** with bell chime.

## Automatic Installation (Recommended)

The installer checks for Python 3.10+ (installing it if missing), creates `.venv`, upgrades `pip`, installs all packages from `requirements.txt`, and generates ready-to-use launchers for **Windows, Linux, and macOS**.

### Windows
Double-click **`install.bat`** (or run `.\install.bat` in terminal).
- **Launch:** Double-click **`launch_windows.bat`** (with console) or **`launch_windows_silent.vbs`** (background / tray).

### Linux & macOS
```bash
chmod +x install.sh
./install.sh
```
- **Linux:** Run `./launch_linux.sh` or double-click **`CrusherBassControl.desktop`**.
- **macOS:** Double-click **`launch_macos.command`** (for live system audio capture on macOS, install `brew install blackhole-2ch` and select a Multi-Output Device combining *Crusher ANC 2 + BlackHole 2ch*).

### Platform-Independent (if Python 3.10+ is already installed)
```bash
python install.py
```

*(Pair your Crusher ANC 2 in your OS Bluetooth settings first.)*
