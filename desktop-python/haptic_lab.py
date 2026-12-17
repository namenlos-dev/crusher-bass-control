"""Haptic Lab for Desktop:
- Audio-plane low-frequency sine pulse, 20->120 Hz resonance sweep, and L/R stereo test
- Smart Priority coordination (briefly pauses live FFT bass during a pulse, then restores)
- Haptic Metronome (BPM) & Countdown Timer
- Local HTTP Game Telemetry Server (127.0.0.1:42891) supporting CS2 Game State Integration
  (POST /cs2) and generic webhook pulses (POST /haptic/pulse).
"""

from __future__ import annotations

import json
import logging
import math
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Callable, Optional

import numpy as np

logger = logging.getLogger(__name__)

# Gentle -14 dB output amplitude so pulses vibrate the Crusher haptic transducers cleanly
# without being loud on the main 40 mm audio drivers.
PULSE_AMPLITUDE = 0.20
SAMPLE_RATE_HZ = 48000
TELEMETRY_HOST = "127.0.0.1"
TELEMETRY_PORT = 42891

CS2_GSI_CFG = """"Crusher Bass Control GSI"
{
    "uri" "http://127.0.0.1:42891/cs2"
    "timeout" "5.0"
    "buffer" "0.1"
    "throttle" "0.1"
    "heartbeat" "30.0"
    "data"
    {
        "player_state" "1"
        "round" "1"
        "bomb" "1"
    }
}
"""


def _play_stereo_pcm(stereo: np.ndarray, sample_rate: int = SAMPLE_RATE_HZ) -> None:
    """Plays float32 stereo PCM [-1..1] to the default output device (prefers sounddevice, falls back to pyaudiowpatch)."""
    try:
        import sounddevice as sd  # type: ignore

        sd.play(stereo, samplerate=sample_rate, blocking=True)
        return
    except Exception:
        pass

    try:
        import pyaudiowpatch as pyaudio  # type: ignore

        pa = pyaudio.PyAudio()
        try:
            stream = pa.open(
                format=pyaudio.paFloat32,
                channels=2,
                rate=sample_rate,
                output=True,
            )
            try:
                stream.write(stereo.astype(np.float32).tobytes())
            finally:
                stream.stop_stream()
                stream.close()
        finally:
            pa.terminate()
    except Exception as exc:
        logger.warning("Haptic audio playback unavailable: %s", exc)


def synthesize_pulse(
    freq_hz: float = 45.0,
    duration_ms: int = 240,
    pan: float = 0.0,
    amplitude: float = PULSE_AMPLITUDE,
    sample_rate: int = SAMPLE_RATE_HZ,
) -> np.ndarray:
    """Generates a click-free cosine-ramped stereo sine burst. pan: -1.0 (Left), 0.0 (Both), +1.0 (Right)."""
    n = max(64, int(sample_rate * (duration_ms / 1000.0)))
    t = np.arange(n, dtype=np.float32) / float(sample_rate)
    wave = np.sin(2.0 * math.pi * float(freq_hz) * t).astype(np.float32)

    fade = min(n // 4, int(sample_rate * 0.018))
    if fade > 1:
        ramp = 0.5 * (1.0 - np.cos(np.linspace(0.0, math.pi, fade, dtype=np.float32)))
        wave[:fade] *= ramp
        wave[-fade:] *= ramp[::-1]

    wave *= float(amplitude)
    pan_clamped = max(-1.0, min(1.0, float(pan)))
    left_gain = 1.0 if pan_clamped <= 0.0 else (1.0 - pan_clamped)
    right_gain = 1.0 if pan_clamped >= 0.0 else (1.0 + pan_clamped)

    stereo = np.zeros((n, 2), dtype=np.float32)
    stereo[:, 0] = wave * left_gain
    stereo[:, 1] = wave * right_gain
    return stereo


def synthesize_sweep(
    start_hz: float = 20.0,
    end_hz: float = 120.0,
    duration_s: float = 3.5,
    pan: float = 0.0,
    amplitude: float = PULSE_AMPLITUDE,
    sample_rate: int = SAMPLE_RATE_HZ,
) -> np.ndarray:
    """Generates a smooth logarithmic 20 -> 120 Hz frequency sweep with optional L/R pan."""
    n = max(128, int(sample_rate * duration_s))
    t = np.arange(n, dtype=np.float64) / float(sample_rate)
    k = (end_hz / max(1.0, start_hz)) ** (1.0 / max(0.1, duration_s))
    phase = 2.0 * math.pi * start_hz * ((k ** t) - 1.0) / math.log(k)
    wave = np.sin(phase).astype(np.float32)

    fade = min(n // 8, int(sample_rate * 0.04))
    if fade > 1:
        ramp = 0.5 * (1.0 - np.cos(np.linspace(0.0, math.pi, fade, dtype=np.float32)))
        wave[:fade] *= ramp
        wave[-fade:] *= ramp[::-1]

    wave *= float(amplitude)
    pan_clamped = max(-1.0, min(1.0, float(pan)))
    left_gain = 1.0 if pan_clamped <= 0.0 else (1.0 - pan_clamped)
    right_gain = 1.0 if pan_clamped >= 0.0 else (1.0 + pan_clamped)
    return np.column_stack((wave * left_gain, wave * right_gain))


def synthesize_demo_loop(
    kind: str = "sub_drop",
    sample_rate: int = SAMPLE_RATE_HZ,
) -> np.ndarray:
    """Synthesizes a seamless 2.0 s stereo PCM demo bass loop for the Personal Bass Profile Wizard.
    Kinds: 'sub_drop' (20-45 Hz), 'punchy_kick' (55-90 Hz), 'warm_mid' (105-165 Hz).
    """
    duration_s = 2.0
    n = int(sample_rate * duration_s)
    t = np.arange(n, dtype=np.float64) / float(sample_rate)
    beat_s = 0.5  # 120 BPM (4 beats per 2.0 s loop)
    beat_t = np.mod(t, beat_s)

    if kind == "punchy_kick":
        env = np.exp(-beat_t * 10.5)
        freq = 56.0 + 34.0 * np.exp(-beat_t * 28.0)
        wave = np.sin(2.0 * math.pi * freq * beat_t) * env * 0.45
    elif kind == "warm_mid":
        env = 0.35 + 0.65 * np.exp(-beat_t * 5.0)
        base = 0.65 * np.sin(2.0 * math.pi * 120.0 * t) + 0.35 * np.sin(2.0 * math.pi * 150.0 * t)
        wave = base * env * 0.36
    else:  # sub_drop (20-45 Hz)
        half_t = np.mod(t, 1.0)
        env = np.where(half_t < 0.04, half_t / 0.04, np.exp(-(half_t - 0.04) * 2.4))
        sub = 0.70 * np.sin(2.0 * math.pi * 34.0 * t) + 0.30 * np.sin(2.0 * math.pi * 42.0 * t)
        wave = sub * env * 0.48

    w32 = wave.astype(np.float32)
    return np.column_stack((w32, w32))


class HapticLabController:
    """Coordinates Smart Priority haptic pulses, calibration sweeps, metronome, timer, and CS2/webhook telemetry."""

    def __init__(
        self,
        set_haptic_level: Callable[[int, bool], None],
        on_status: Optional[Callable[[str], None]] = None,
    ) -> None:
        self._set_haptic_level = set_haptic_level
        self._on_status = on_status

        self._override_lock = threading.Lock()
        self._override_until_s: float = 0.0
        self._play_lock = threading.Lock()

        # Metronome state
        self._metro_stop = threading.Event()
        self._metro_thread: Optional[threading.Thread] = None
        self._metro_bpm: int = 100

        # Timer state
        self._timer_stop = threading.Event()
        self._timer_thread: Optional[threading.Thread] = None

        # Wizard Demo Bass Loop state
        self._demo_stop = threading.Event()
        self._demo_thread: Optional[threading.Thread] = None
        self._demo_kind: Optional[str] = None

        # Telemetry HTTP server (CS2 GSI + generic webhook)
        self._httpd: Optional[ThreadingHTTPServer] = None
        self._http_thread: Optional[threading.Thread] = None
        self._last_cs2_hp: int = 100
        self._last_cs2_kills: int = 0
        self._last_cs2_flashed: int = 0
        self._last_cs2_bomb: str = ""
        self._last_heartbeat_s: float = 0.0

    @property
    def is_override_active(self) -> bool:
        with self._override_lock:
            return time.monotonic() < self._override_until_s

    @property
    def is_metronome_running(self) -> bool:
        return self._metro_thread is not None and self._metro_thread.is_alive()

    @property
    def is_telemetry_running(self) -> bool:
        return self._httpd is not None

    def _begin_override(self, duration_s: float) -> None:
        with self._override_lock:
            self._override_until_s = max(self._override_until_s, time.monotonic() + duration_s)

    def _emit_status(self, msg: str) -> None:
        if self._on_status:
            try:
                self._on_status(msg)
            except Exception:
                pass

    def trigger_pulse(
        self,
        freq_hz: float = 45.0,
        duration_ms: int = 240,
        intensity: int = 85,
        pan: float = 0.0,
        repeat: int = 1,
        gap_ms: int = 120,
        label: Optional[str] = None,
    ) -> None:
        """Runs a Smart Priority haptic pulse in a background thread."""
        def _worker() -> None:
            if not self._play_lock.acquire(blocking=False):
                return
            try:
                total_s = (duration_ms * repeat + gap_ms * max(0, repeat - 1)) / 1000.0 + 0.25
                self._begin_override(total_s)
                if label:
                    self._emit_status(label)
                pcm = synthesize_pulse(freq_hz=freq_hz, duration_ms=duration_ms, pan=pan)
                for idx in range(repeat):
                    self._set_haptic_level(max(0, min(100, int(intensity))), True)
                    time.sleep(0.055)  # let AT.CRUSHER=level settle before audio burst
                    _play_stereo_pcm(pcm)
                    if idx + 1 < repeat:
                        self._set_haptic_level(0, True)
                        time.sleep(gap_ms / 1000.0)
                self._set_haptic_level(0, True)
            finally:
                self._play_lock.release()

        threading.Thread(target=_worker, daemon=True).start()

    def run_resonance_sweep(
        self,
        intensity: int = 85,
        pan: float = 0.0,
        on_sweep_freq: Optional[Callable[[int], None]] = None,
    ) -> None:
        """Plays a 20 -> 120 Hz logarithmic sweep (3.5 s) with live frequency progress callbacks."""
        def _worker() -> None:
            if not self._play_lock.acquire(blocking=False):
                return
            stop_tracker = threading.Event()
            try:
                duration_s = 3.5
                self._begin_override(duration_s + 0.5)
                self._emit_status("Sweep: 20 Hz")
                pcm = synthesize_sweep(20.0, 120.0, duration_s=duration_s, pan=pan)
                self._set_haptic_level(max(0, min(100, int(intensity))), True)
                time.sleep(0.06)

                def _track_freq() -> None:
                    t0 = time.monotonic()
                    while not stop_tracker.is_set():
                        elapsed = time.monotonic() - t0
                        frac = max(0.0, min(1.0, elapsed / duration_s))
                        cur_hz = int(round(20.0 * ((120.0 / 20.0) ** frac)))
                        self._emit_status(f"Sweep: {cur_hz} Hz")
                        if on_sweep_freq:
                            try:
                                on_sweep_freq(cur_hz)
                            except Exception:
                                pass
                        if frac >= 1.0 or stop_tracker.wait(0.055):
                            break

                tracker = threading.Thread(target=_track_freq, daemon=True)
                tracker.start()
                _play_stereo_pcm(pcm)
                stop_tracker.set()
                tracker.join(timeout=0.2)
                self._set_haptic_level(0, True)
                if on_sweep_freq:
                    try:
                        on_sweep_freq(0)
                    except Exception:
                        pass
                self._emit_status("Sweep abgeschlossen")
            finally:
                stop_tracker.set()
                self._play_lock.release()

        threading.Thread(target=_worker, daemon=True).start()

    def run_lr_stereo_test(self, freq_hz: float = 45.0, intensity: int = 90) -> None:
        """Plays a Left-only then Right-only 45 Hz pulse to test whether hardware haptics are stereo or mono-summed."""
        def _worker() -> None:
            if not self._play_lock.acquire(blocking=False):
                return
            try:
                self._begin_override(1.9)
                self._set_haptic_level(max(0, min(100, int(intensity))), True)
                time.sleep(0.06)
                self._emit_status(f"L/R Test: Links ({int(freq_hz)} Hz)…")
                _play_stereo_pcm(synthesize_pulse(freq_hz=freq_hz, duration_ms=420, pan=-1.0))
                time.sleep(0.35)
                self._emit_status(f"L/R Test: Rechts ({int(freq_hz)} Hz)…")
                _play_stereo_pcm(synthesize_pulse(freq_hz=freq_hz, duration_ms=420, pan=1.0))
                self._set_haptic_level(0, True)
                self._emit_status("L/R Test fertig")
            finally:
                self._play_lock.release()

        threading.Thread(target=_worker, daemon=True).start()

    # --- Metronome ---

    def start_metronome(self, bpm: int, freq_hz: float = 45.0, intensity: int = 80, pan: float = 0.0) -> None:
        self.stop_metronome()
        self._metro_bpm = max(40, min(180, int(bpm)))
        self._metro_stop.clear()

        def _loop() -> None:
            pcm = synthesize_pulse(freq_hz=freq_hz, duration_ms=110, pan=pan)
            self._emit_status(f"Metronome: {self._metro_bpm} BPM")
            while not self._metro_stop.is_set():
                interval = 60.0 / float(self._metro_bpm)
                t0 = time.monotonic()
                self._begin_override(min(interval, 0.35))
                self._set_haptic_level(max(0, min(100, int(intensity))), True)
                _play_stereo_pcm(pcm)
                self._set_haptic_level(0, True)
                rem = interval - (time.monotonic() - t0)
                if rem > 0 and self._metro_stop.wait(rem):
                    break
            self._emit_status("Metronome gestoppt")

        self._metro_thread = threading.Thread(target=_loop, daemon=True)
        self._metro_thread.start()

    def stop_metronome(self) -> None:
        self._metro_stop.set()
        if self._metro_thread is not None:
            self._metro_thread.join(timeout=0.6)
            self._metro_thread = None

    # --- Countdown Timer ---

    def start_timer(self, minutes: int, on_tick: Optional[Callable[[int], None]] = None) -> None:
        self.stop_timer()
        total_sec = max(5, int(minutes) * 60)
        self._timer_stop.clear()

        def _loop() -> None:
            remaining = total_sec
            while remaining > 0 and not self._timer_stop.is_set():
                if on_tick:
                    on_tick(remaining)
                if self._timer_stop.wait(1.0):
                    return
                remaining -= 1
            if not self._timer_stop.is_set():
                if on_tick:
                    on_tick(0)
                self.trigger_pulse(
                    freq_hz=45.0,
                    duration_ms=260,
                    intensity=92,
                    repeat=3,
                    gap_ms=160,
                    label="Timer fertig!",
                )

        self._timer_thread = threading.Thread(target=_loop, daemon=True)
        self._timer_thread.start()

    def stop_timer(self) -> None:
        self._timer_stop.set()
        if self._timer_thread is not None:
            self._timer_thread.join(timeout=0.5)
            self._timer_thread = None

    # --- Seamless Demo Bass Loops (Profile Wizard) ---

    @property
    def is_demo_loop_running(self) -> bool:
        return self._demo_thread is not None and self._demo_thread.is_alive()

    def start_demo_loop(self, kind: str = "sub_drop") -> None:
        self.stop_demo_loop()
        self._demo_kind = kind
        self._demo_stop.clear()
        loop_pcm = synthesize_demo_loop(kind=kind)

        def _loop() -> None:
            chunk_frames = 2400  # 50 ms chunks for glitch-free stop/switch
            total = len(loop_pcm)
            pos = 0
            try:
                import sounddevice as sd  # type: ignore

                with sd.OutputStream(samplerate=SAMPLE_RATE_HZ, channels=2, dtype="float32") as stream:
                    while not self._demo_stop.is_set():
                        end = pos + chunk_frames
                        if end <= total:
                            block = loop_pcm[pos:end]
                            pos = end % total
                        else:
                            part1 = loop_pcm[pos:]
                            rem = chunk_frames - len(part1)
                            block = np.vstack((part1, loop_pcm[:rem]))
                            pos = rem
                        stream.write(block)
                return
            except Exception:
                pass

            try:
                import pyaudiowpatch as pyaudio  # type: ignore

                pa = pyaudio.PyAudio()
                try:
                    stream = pa.open(format=pyaudio.paFloat32, channels=2, rate=SAMPLE_RATE_HZ, output=True)
                    try:
                        while not self._demo_stop.is_set():
                            end = pos + chunk_frames
                            if end <= total:
                                block = loop_pcm[pos:end]
                                pos = end % total
                            else:
                                part1 = loop_pcm[pos:]
                                rem = chunk_frames - len(part1)
                                block = np.vstack((part1, loop_pcm[:rem]))
                                pos = rem
                            stream.write(block.astype(np.float32).tobytes())
                    finally:
                        stream.stop_stream()
                        stream.close()
                finally:
                    pa.terminate()
            except Exception as exc:
                logger.warning("Demo loop playback unavailable: %s", exc)

        self._demo_thread = threading.Thread(target=_loop, daemon=True)
        self._demo_thread.start()

    def stop_demo_loop(self) -> None:
        self._demo_stop.set()
        self._demo_kind = None
        if self._demo_thread is not None:
            self._demo_thread.join(timeout=0.5)
            self._demo_thread = None

    # --- Game Telemetry HTTP Server (CS2 GSI + Generic Webhook) ---

    def start_telemetry_server(self) -> bool:
        if self._httpd is not None:
            return True

        controller = self

        class _Handler(BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: object) -> None:
                return  # keep console quiet

            def do_POST(self) -> None:
                length = int(self.headers.get("Content-Length", "0") or "0")
                raw = self.rfile.read(min(length, 65536))
                try:
                    data = json.loads(raw.decode("utf-8", errors="ignore")) if raw else {}
                except Exception:
                    data = {}

                if self.path.startswith("/cs2"):
                    controller._handle_cs2_gsi(data)
                elif self.path.startswith("/haptic/pulse"):
                    controller.trigger_pulse(
                        freq_hz=float(data.get("freq", 45.0)),
                        duration_ms=int(data.get("duration_ms", 220)),
                        intensity=int(data.get("intensity", 85)),
                        pan=float(data.get("pan", 0.0)),
                        repeat=max(1, min(5, int(data.get("repeat", 1)))),
                        label="Webhook Haptic Pulse",
                    )

                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(b'{"ok":true}')

        try:
            self._httpd = ThreadingHTTPServer((TELEMETRY_HOST, TELEMETRY_PORT), _Handler)
            self._http_thread = threading.Thread(target=self._httpd.serve_forever, daemon=True)
            self._http_thread.start()
            self._emit_status(f"Telemetry aktiv: http://{TELEMETRY_HOST}:{TELEMETRY_PORT}")
            logger.info("Game Telemetry server listening on http://%s:%d", TELEMETRY_HOST, TELEMETRY_PORT)
            return True
        except Exception as exc:
            logger.error("Failed to start telemetry server: %s", exc)
            self._httpd = None
            self._emit_status(f"Telemetry Fehler: {exc}")
            return False

    def stop_telemetry_server(self) -> None:
        if self._httpd is not None:
            try:
                self._httpd.shutdown()
                self._httpd.server_close()
            except Exception:
                pass
            self._httpd = None
            self._http_thread = None

    def _handle_cs2_gsi(self, payload: dict) -> None:
        player = payload.get("player") or {}
        state = player.get("state") or {}
        hp = int(state.get("health", self._last_cs2_hp))
        flashed = int(state.get("flashed", 0))
        kills = int(state.get("round_kills", self._last_cs2_kills))
        bomb_state = str((payload.get("round") or {}).get("bomb", ""))

        # 1. Damage taken -> punchy thump
        if hp < self._last_cs2_hp and hp > 0:
            dmg = self._last_cs2_hp - hp
            self.trigger_pulse(freq_hz=38.0, duration_ms=180, intensity=min(98, 65 + dmg), label=f"CS2: -{dmg} HP")
        # 2. Flashbang -> sharp double thump
        elif flashed > 80 and self._last_cs2_flashed <= 80:
            self.trigger_pulse(freq_hz=55.0, duration_ms=140, intensity=88, repeat=2, gap_ms=80, label="CS2: Flashbang")
        # 3. Kill / Headshot -> crisp confirmation thump
        elif kills > self._last_cs2_kills:
            self.trigger_pulse(freq_hz=48.0, duration_ms=130, intensity=78, label="CS2: Kill")
        # 4. Bomb exploded -> heavy explosion rumble
        elif bomb_state == "exploded" and self._last_cs2_bomb != "exploded":
            self.trigger_pulse(freq_hz=32.0, duration_ms=550, intensity=100, label="CS2: C4 Explosion")
        # 5. Low-HP heartbeat pulse (<= 25 HP, every 1.4 s)
        elif 0 < hp <= 25 and (time.monotonic() - self._last_heartbeat_s) >= 1.4:
            self._last_heartbeat_s = time.monotonic()
            self.trigger_pulse(freq_hz=42.0, duration_ms=110, intensity=72, repeat=2, gap_ms=130, label=f"CS2: Low HP ({hp})")

        self._last_cs2_hp = hp
        self._last_cs2_kills = kills
        self._last_cs2_flashed = flashed
        self._last_cs2_bomb = bomb_state

    def shutdown(self) -> None:
        self.stop_demo_loop()
        self.stop_metronome()
        self.stop_timer()
        self.stop_telemetry_server()
