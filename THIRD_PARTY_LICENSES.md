# Third-Party Licenses

**Crusher Bass Control** itself is licensed under the [MIT License](LICENSE).
Both the Android app and the Python desktop app rely on the following third-party open-source libraries, which remain under their respective licenses.

---

## Android App (`app/`)

| Component | License | Source / Notes |
| :--- | :--- | :--- |
| **Kotlin Standard Library & Coroutines** | Apache-2.0 | JetBrains / Kotlin Foundation |
| **AndroidX & Jetpack Compose / Material 3** | Apache-2.0 | Google / Android Open Source Project |
| **kotlinx.serialization** | Apache-2.0 | JetBrains |
| **Vosk Android (`com.alphacephei:vosk-android`)** | Apache-2.0 | Alpha Cephei Inc. — offline speech recognition |
| **Concentus (`io.github.jaredmdobson:concentus`)** | BSD-3-Clause | Pure-Java/Kotlin Opus decoder |
| **JUnit 4** *(test only)* | EPL-1.0 | JUnit Team |

---

## Desktop App (`desktop-python/`)

> Note: Python packages are installed dynamically into a local `.venv` via `pip` and are not vendored inside this repository.

| Component | License | Source / Notes |
| :--- | :--- | :--- |
| **PySide6 (Qt for Python)** | LGPL-3.0 / GPL-2.0+ | The Qt Company — dynamically imported GUI framework |
| **NumPy** | BSD-3-Clause | NumPy Developers — FFT & numerical DSP |
| **sounddevice** | MIT | Matthias Geier — PortAudio Python bindings (Linux/macOS) |
| **PyAudioWPatch** | MIT | s0d3s — Windows WASAPI Loopback audio capture |
| **PyObjC (`pyobjc-framework-IOBluetooth`)** | MIT | Ronald Oussoren — native macOS Classic Bluetooth RFCOMM driver |
| **Vosk (`vosk`)** | Apache-2.0 | Alpha Cephei Inc. — offline speech recognition |
| **PyAV (`av`)** | BSD-3-Clause | PyAV Contributors (bundles FFmpeg / `libopus` under LGPL-2.1+ / BSD-3-Clause) |
| **pyttsx3** | MPL-2.0 | Offline cross-platform text-to-speech |

---

## Optional Runtime Models

- **Vosk German Small Model (`vosk-model-small-de-0.15`)**: Downloaded on demand by the user at runtime from [alphacephei.com/vosk/models](https://alphacephei.com/vosk/models) under **Apache-2.0**.
