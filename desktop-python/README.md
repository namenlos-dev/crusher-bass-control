# Crusher Bass Control — Desktop (Windows, Linux & macOS)

Python-Desktop-Version von **Crusher Bass Control** für die **Skullcandy Crusher ANC 2**.

## Features
- **Bluetooth SPP (RFCOMM Channel 9 & 11)** nativ auf allen Plattformen: `socket.AF_BLUETOOTH` auf Windows & Linux, **Apple `IOBluetooth` (`pyobjc-framework-IOBluetooth`)** auf macOS.
- **Echtzeit-Systemaudio-Loopback** (Windows WASAPI via `pyaudiowpatch`, Linux PipeWire/PulseAudio Monitor via `sounddevice`, macOS via **BlackHole 2ch** + Multi-Output-Gerät) mit hochauflösender 2048-Punkt-FFT.
- **10-Band EQ & 10-Punkt Multipoint-Threshold (20–165 Hz)** im interaktiven Live-Visualizer (Schwarz mit Orange- und Blau-Akzenten).
- **Full-Auto / Auto-THR / Manuell** inkl. **Auto EQ** + 7 Profilen (*Balanced, Only Subbass, Tiefbass, Kick-Bass, Kick-Punch, Mid-Bass, Warm*) und **4 Threshold-Modi** (*Auto, Boost, Kick, Soft*).
- **Crusher Bass-Regler (Kopfhörer-Wheel)** mit exakter `headsetLevelBaseline`-Richtungserkennung (Threshold im Manuellen Modus; Modi/Presets mit TTS-Ansage, Lautstärke oder Sensitivität in Auto-Modi).
- **Offline-Sprachsteuerung über Channel 11 (Opus via PyAV + Vosk)**: Direktbefehle (*Pause, Weiter, Zurück, Lauter, Leiser*) + Wakeword **„Computer“** mit Ding-Sound & 5-Sekunden-Fenster.

## Automatische Installation (empfohlen)

Der Installer prüft automatisch, ob Python 3.10+ vorhanden ist (und installiert Python bei Bedarf automatisch), erstellt `.venv`, aktualisiert `pip`, installiert alle Pakete aus `requirements.txt` und erzeugt fertige Start-Skripte für **Windows, Linux und macOS**.

### Windows
Doppelklick auf **`install.bat`** (oder im Terminal `.\install.bat`).
- **Starten nach Installation:** Doppelklick auf **`launch_windows.bat`** (mit Fehlerkonsole) oder **`launch_windows_silent.vbs`** (ohne Konsolenfenster).

### Linux & macOS
```bash
chmod +x install.sh
./install.sh
```
- **Starten auf Linux:** `./launch_linux.sh` oder Doppelklick auf **`CrusherBassControl.desktop`**.
- **Starten auf macOS:** Doppelklick auf **`launch_macos.command`**.

### Wenn Python bereits installiert ist (plattformunabhängig)
```bash
python install.py
```

*(Die Crusher ANC 2 müssen zuvor normal im Betriebssystem per Bluetooth gekoppelt sein.)*
