"""Cross-platform system audio loopback capture (Windows WASAPI / Linux PipeWire-Pulse / macOS BlackHole)."""

from __future__ import annotations

import logging
import sys
import threading
import time
from typing import Callable, Optional

import numpy as np

logger = logging.getLogger(__name__)


class SystemAudioCapture:
    """Captures real-time system playback audio (Spotify, YouTube, Games) on Windows & Linux."""

    def __init__(
        self,
        on_pcm_frame: Callable[[np.ndarray, int, float], None],
        on_error: Optional[Callable[[str], None]] = None,
        fft_size: int = 2048,
    ) -> None:
        self.on_pcm_frame = on_pcm_frame
        self.on_error = on_error
        self.fft_size = fft_size

        self._stop_event = threading.Event()
        self._rebind_event = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self._running = False
        self._stereo_balance: float = 0.0  # -1.0 (Left) .. 0.0 (Center) .. +1.0 (Right)

    def request_rebind(self) -> None:
        """Signals the capture loop to cleanly close and re-open on the current default output device."""
        self._rebind_event.set()

    def set_stereo_balance(self, balance: float) -> None:
        self._stereo_balance = max(-1.0, min(1.0, float(balance)))

    def _mix_channels(self, frame_2d: np.ndarray) -> np.ndarray:
        if frame_2d.shape[1] < 2:
            return frame_2d[:, 0]
        bal = self._stereo_balance
        if abs(bal) < 0.01:
            return frame_2d.mean(axis=1)
        lw = 1.0 - max(0.0, bal)
        rw = 1.0 + min(0.0, bal)
        norm = max(0.001, lw + rw)
        return (frame_2d[:, 0] * lw + frame_2d[:, 1] * rw) / norm

    @property
    def is_running(self) -> bool:
        return self._running

    def start(self) -> None:
        if self._running:
            return
        self._stop_event.clear()
        self._running = True
        target = self._run_windows_wasapi if sys.platform == "win32" else self._run_linux_loopback
        self._thread = threading.Thread(target=target, daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        self._running = False
        if self._thread is not None:
            self._thread.join(timeout=1.5)
            self._thread = None

    def _run_windows_wasapi(self) -> None:
        try:
            import pyaudiowpatch as pyaudio  # type: ignore
        except ImportError:
            # Fallback to sounddevice default input if pyaudiowpatch isn't installed
            self._run_linux_loopback()
            return

        retry_delay_s = 1.0
        try:
            while not self._stop_event.is_set():
                self._rebind_event.clear()
                pa = None
                stream = None
                try:
                    pa = pyaudio.PyAudio()
                    wasapi_info = pa.get_host_api_info_by_type(pyaudio.paWASAPI)
                    default_out_idx = int(wasapi_info["defaultOutputDevice"])
                    if default_out_idx < 0:
                        raise OSError("Kein Standard-Ausgabegerät gefunden")
                    default_speakers = pa.get_device_info_by_index(default_out_idx)
                    speaker_name = str(default_speakers.get("name", ""))

                    if not default_speakers.get("isLoopbackDevice", False):
                        matched = None
                        for loopback in pa.get_loopback_device_info_generator():
                            if speaker_name and speaker_name in str(loopback.get("name", "")):
                                matched = loopback
                                break
                        if matched is not None:
                            default_speakers = matched

                    sample_rate = max(8000, int(default_speakers["defaultSampleRate"]))
                    channels = max(1, int(default_speakers["maxInputChannels"]))
                    hop = 1024
                    ring = np.zeros(self.fft_size, dtype=np.float32)

                    stream = pa.open(
                        format=pyaudio.paFloat32,
                        channels=channels,
                        rate=sample_rate,
                        input=True,
                        input_device_index=int(default_speakers["index"]),
                        frames_per_buffer=hop,
                    )

                    logger.info(
                        "Windows WASAPI Loopback started: %s (%d Hz, %d ch)",
                        default_speakers["name"],
                        sample_rate,
                        channels,
                    )
                    retry_delay_s = 1.0
                    if self.on_error:
                        self.on_error("")  # Clear any previous recovery banner

                    while not self._stop_event.is_set() and not self._rebind_event.is_set():
                        raw = stream.read(hop, exception_on_overflow=False)
                        samples = np.frombuffer(raw, dtype=np.float32)
                        if channels > 1:
                            samples = self._mix_channels(samples.reshape(-1, channels))
                        ring = np.roll(ring, -len(samples))
                        ring[-len(samples) :] = samples
                        self.on_pcm_frame(ring.copy(), sample_rate, time.monotonic() * 1000.0)
                except Exception as exc:
                    if self._stop_event.is_set():
                        break
                    logger.warning("Windows WASAPI loopback interrupted (%s) — auto-recovering in %.1fs…", exc, retry_delay_s)
                    if self.on_error:
                        self.on_error(f"Audio-Loopback wird wiederhergestellt… ({exc})")
                    self._stop_event.wait(retry_delay_s)
                    retry_delay_s = min(3.0, retry_delay_s + 0.5)
                finally:
                    if stream is not None:
                        try:
                            stream.stop_stream()
                            stream.close()
                        except Exception:
                            pass
                    if pa is not None:
                        try:
                            pa.terminate()
                        except Exception:
                            pass
                if self._rebind_event.is_set() and not self._stop_event.is_set():
                    logger.info("Rebinding Windows WASAPI Loopback to current default output device…")
                    self._stop_event.wait(0.35)
        finally:
            self._running = False

    def _run_linux_loopback(self) -> None:
        try:
            import sounddevice as sd  # type: ignore
        except ImportError:
            self._running = False
            if self.on_error:
                self.on_error("sounddevice nicht installiert (pip install sounddevice)")
            return

        retry_delay_s = 1.0
        try:
            while not self._stop_event.is_set():
                self._rebind_event.clear()
                try:
                    device_index = None
                    devices = sd.query_devices()
                    if sys.platform == "darwin":
                        macos_loopback_keywords = ("blackhole", "soundflower", "loopback", "vb-cable")
                        for idx, dev in enumerate(devices):
                            name = str(dev.get("name", "")).lower()
                            if dev.get("max_input_channels", 0) > 0 and any(k in name for k in macos_loopback_keywords):
                                device_index = idx
                                break
                        if device_index is None and self.on_error:
                            self.on_error(
                                "macOS Loopback (BlackHole 2ch) nicht gefunden – installiere via 'brew install blackhole-2ch' "
                                "und wähle ein Multi-Output-Gerät (Crusher ANC 2 + BlackHole 2ch)."
                            )
                    else:
                        for idx, dev in enumerate(devices):
                            name = str(dev.get("name", "")).lower()
                            if dev.get("max_input_channels", 0) > 0 and ("monitor" in name or "pipewire" in name or "pulse" in name):
                                device_index = idx
                                if "monitor" in name:
                                    break

                    dev_info = sd.query_devices(device_index, "input") if device_index is not None else sd.query_devices(kind="input")
                    sample_rate = int(dev_info["default_samplerate"])
                    channels = min(2, max(1, int(dev_info["max_input_channels"])))
                    hop = 1024
                    ring = np.zeros(self.fft_size, dtype=np.float32)

                    def callback(indata, frames, time_info, status):
                        nonlocal ring
                        if self._stop_event.is_set():
                            return
                        mono = self._mix_channels(indata) if indata.ndim > 1 else indata.flatten()
                        ring = np.roll(ring, -len(mono))
                        ring[-len(mono) :] = mono
                        self.on_pcm_frame(ring.copy(), sample_rate, time.monotonic() * 1000.0)

                    with sd.InputStream(
                        device=device_index,
                        channels=channels,
                        samplerate=sample_rate,
                        blocksize=hop,
                        dtype="float32",
                        callback=callback,
                    ):
                        logger.info("Audio capture started: %s (%d Hz)", dev_info["name"], sample_rate)
                        retry_delay_s = 1.0
                        if self.on_error:
                            self.on_error("")
                        while not self._stop_event.is_set() and not self._rebind_event.is_set():
                            time.sleep(0.05)
                except Exception as exc:
                    if self._stop_event.is_set():
                        break
                    logger.warning("Audio capture interrupted (%s) — auto-recovering in %.1fs…", exc, retry_delay_s)
                    if self.on_error:
                        self.on_error(f"Audio-Capture wird wiederhergestellt… ({exc})")
                    self._stop_event.wait(retry_delay_s)
                    retry_delay_s = min(3.0, retry_delay_s + 0.5)
        finally:
            self._running = False
