"""Channel-11 Raw Opus Decoder + Offline German Vosk Voice Engine ("Computer" + direct commands)."""

from __future__ import annotations

import json
import logging
import time
import urllib.request
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Optional

from models import AutoBassProfile

logger = logging.getLogger(__name__)

VOSK_MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip"
VOSK_MODEL_DIR_NAME = "vosk-model-small-de-0.15"


@dataclass
class VoiceCommand:
    kind: str
    label: str
    profile: Optional[AutoBassProfile] = None


class VoiceCommandParser:
    WAKE_PATTERNS = ("computer", "komputer")

    @classmethod
    def contains_wake_word(cls, raw_text: str) -> bool:
        t = raw_text.lower().strip()
        return any(p in t for p in cls.WAKE_PATTERNS)

    @classmethod
    def strip_wake_word(cls, raw_text: str) -> str:
        t = raw_text.lower().strip()
        for p in cls.WAKE_PATTERNS:
            idx = t.find(p)
            if idx >= 0:
                return t[idx + len(p) :].strip()
        return t

    @classmethod
    def parse_direct_command(cls, raw_text: str) -> Optional[VoiceCommand]:
        t = raw_text.lower().strip()
        if not t or len(t.split()) > 3:
            return None
        if t in ("pause", "stopp", "stop", "anhalten"):
            return VoiceCommand("media_pause", "Pause")
        if t in ("weiter", "nächster", "nächster song", "next", "skip"):
            return VoiceCommand("media_next", "Weiter")
        if t in ("zurück", "vorheriger", "vorheriger song", "previous"):
            return VoiceCommand("media_prev", "Zurück")
        if t in ("lauter", "volume up"):
            return VoiceCommand("volume_up", "Lauter")
        if t in ("leiser", "volume down"):
            return VoiceCommand("volume_down", "Leiser")
        return None

    @classmethod
    def parse_command(cls, raw_text: str) -> Optional[VoiceCommand]:
        t = raw_text.lower().strip()
        if not t:
            return None
        if (
            t == "aus"
            or t.endswith(" aus")
            or " aus " in t
            or any(k in t for k in ("bass aus", "pass aus", "was aus", "bach auf", "bass auf", "was auf", "pass auf", "haptik aus", "crusher aus"))
        ):
            return VoiceCommand("bass_pause", "Bass aus")
        if (
            t in ("an", "ein")
            or t.endswith(" an")
            or " an " in t
            or t.endswith(" ein")
            or any(k in t for k in ("bass an", "pass an", "was an", "haptik an", "crusher an"))
        ):
            return VoiceCommand("bass_resume", "Bass an")
        if any(k in t for k in ("auto eq", "auto e q", "auto profil", "automatik eq", "eq auto")):
            return VoiceCommand("set_profile", "Profil: Auto EQ", AutoBassProfile.AUTO)
        if any(k in t for k in ("punch", "punsch", "pant")):
            return VoiceCommand("set_profile", "Profil: Kick-Punch", AutoBassProfile.KICK_PUNCH)
        if any(k in t for k in ("kick", "klick", "kicken")):
            return VoiceCommand("set_profile", "Profil: Kick-Bass", AutoBassProfile.KICK_BASS)
        if any(k in t for k in ("sub", "suppe", "only sub", "nur sub")):
            return VoiceCommand("set_profile", "Profil: Only Subbass", AutoBassProfile.ONLY_SUBBASS)
        if any(k in t for k in ("tief", "deep")):
            return VoiceCommand("set_profile", "Profil: Tiefbass", AutoBassProfile.DEEP_BASS)
        if any(k in t for k in ("mid", "mit bass", "mit pass", "mittel")):
            return VoiceCommand("set_profile", "Profil: Mid-Bass", AutoBassProfile.MID_BASS)
        if "warm" in t:
            return VoiceCommand("set_profile", "Profil: Warm", AutoBassProfile.WARM)
        if any(k in t for k in ("balanced", "balance", "ausgewogen", "normal")):
            return VoiceCommand("set_profile", "Profil: Balanced", AutoBassProfile.BALANCED)
        if any(k in t for k in ("full auto", "vollautomatik", "automatik", "auto")):
            return VoiceCommand("bass_full_auto", "Full-Auto")
        if any(k in t for k in ("pause", "stopp", "stop", "anhalten")):
            return VoiceCommand("media_pause", "Pause")
        if any(k in t for k in ("weiter", "nächst", "skip", "next")):
            return VoiceCommand("media_next", "Weiter")
        if any(k in t for k in ("zurück", "vorher", "previous", "back")):
            return VoiceCommand("media_prev", "Zurück")
        if any(k in t for k in ("lauter", "volume up", "hoch")):
            return VoiceCommand("volume_up", "Lauter")
        if any(k in t for k in ("leiser", "volume down", "runter")):
            return VoiceCommand("volume_down", "Leiser")
        if any(k in t for k in ("spotify", "spott", "musik")):
            return VoiceCommand("open_spotify", "Spotify")
        if any(k in t for k in ("play", "abspielen", "fortsetzen", "start")):
            return VoiceCommand("media_play", "Abspielen")
        return None


class VoskModelManager:
    def __init__(self, base_dir: Optional[Path] = None) -> None:
        self.base_dir = base_dir or (Path.home() / ".crusher_bass_control")
        self.base_dir.mkdir(parents=True, exist_ok=True)
        self.model_dir = self.base_dir / VOSK_MODEL_DIR_NAME

    def is_ready(self) -> bool:
        return (self.model_dir / "am" / "final.mdl").exists() and (self.model_dir / "conf" / "model.conf").exists()

    def download_and_extract(self, on_progress: Optional[Callable[[float], None]] = None) -> Path:
        if self.is_ready():
            if on_progress:
                on_progress(1.0)
            return self.model_dir

        zip_path = self.base_dir / f"{VOSK_MODEL_DIR_NAME}.zip"
        try:
            if on_progress:
                on_progress(0.02)

            def _reporthook(blocks: int, block_size: int, total_size: int) -> None:
                if on_progress and total_size > 0:
                    frac = min(1.0, (blocks * block_size) / total_size)
                    on_progress(0.02 + frac * 0.83)

            urllib.request.urlretrieve(VOSK_MODEL_URL, zip_path, reporthook=_reporthook)

            with zipfile.ZipFile(zip_path, "r") as zf:
                zf.extractall(self.base_dir)
            zip_path.unlink(missing_ok=True)

            if not self.is_ready():
                raise RuntimeError("Entpacktes Vosk-Modell unvollständig")
            if on_progress:
                on_progress(1.0)
            return self.model_dir
        except Exception:
            zip_path.unlink(missing_ok=True)
            raise


class OpusFrameDecoder:
    """Decodes 40-byte raw RFC 6716 Opus frames (TOC 0xB8, 16 kHz Mono 20 ms) to 16-bit PCM.

    Uses PyAV (`av`, which bundles FFmpeg + libopus on Windows & Linux) first,
    and falls back to `opuslib` if system libopus is installed.
    """

    def __init__(self) -> None:
        self._av_codec = None
        self._av_resampler = None
        self._opuslib_decoder = None

    def start(self) -> bool:
        self.release()
        # 1. Try PyAV (ships bundled libopus inside the wheel — works out of the box on Windows!)
        try:
            import av  # type: ignore

            codec = av.CodecContext.create("opus", "r")
            codec.sample_rate = 16_000
            codec.layout = "mono"
            resampler = av.AudioResampler(format="s16", layout="mono", rate=16_000)
            self._av_codec = codec
            self._av_resampler = resampler
            logger.info("OpusFrameDecoder initialized via PyAV (bundled libopus)")
            return True
        except Exception as av_exc:
            logger.debug("PyAV Opus decoder unavailable (%s), trying opuslib…", av_exc)

        # 2. Fallback to opuslib (uses system libopus / opus.dll)
        try:
            import opuslib  # type: ignore

            self._opuslib_decoder = opuslib.Decoder(16_000, 1)
            logger.info("OpusFrameDecoder initialized via opuslib")
            return True
        except Exception as exc:
            logger.error(
                "No Opus decoder available. Install PyAV via 'pip install av' (bundled libopus): %s",
                exc,
            )
            self.release()
            return False

    def decode_frame(self, frame: bytes) -> Optional[bytes]:
        if self._av_codec is not None and self._av_resampler is not None:
            try:
                import av  # type: ignore

                pkt = av.Packet(frame)
                out = bytearray()
                for decoded in self._av_codec.decode(pkt):
                    for resampled in self._av_resampler.resample(decoded):
                        out.extend(bytes(resampled.planes[0]))
                return bytes(out) if out else None
            except Exception:
                return None

        if self._opuslib_decoder is not None:
            try:
                # 20 ms at 16 kHz = 320 samples
                return self._opuslib_decoder.decode(frame, 320)
            except Exception:
                return None

        return None

    def release(self) -> None:
        self._av_codec = None
        self._av_resampler = None
        self._opuslib_decoder = None


class SkullVoiceEngine:
    PLING_GUARD_S = 0.34
    COMMAND_WINDOW_S = 5.0
    DIRECT_COOLDOWN_S = 0.90

    def __init__(
        self,
        on_status: Callable[[str, str], None],
        on_wake_word: Callable[[], None],
        on_timeout: Callable[[], None],
        on_command: Callable[[VoiceCommand], None],
        on_custom_transcript: Optional[Callable[[str], bool]] = None,
    ) -> None:
        self.on_status = on_status
        self.on_wake_word = on_wake_word
        self.on_timeout = on_timeout
        self.on_command = on_command
        self.on_custom_transcript = on_custom_transcript

        self._model = None
        self._rec = None
        self._ignore_until_s = 0.0
        self._pending_reset = False
        self._window_until_s = 0.0
        self._last_direct_s = 0.0
        self._last_transcript = ""

    def start(self, model_dir: Path) -> bool:
        self.release()
        try:
            from vosk import KaldiRecognizer, Model, SetLogLevel  # type: ignore

            SetLogLevel(-1)
            self._model = Model(str(model_dir))
            self._rec = KaldiRecognizer(self._model, 16_000)
            self._ignore_until_s = 0.0
            self._pending_reset = False
            self._window_until_s = 0.0
            self._last_direct_s = 0.0
            self._last_transcript = ""
            self.on_status("listening_wake", "Aktiv • Sage „Computer“ oder Direktbefehl")
            return True
        except Exception as exc:
            logger.error("Failed to start Vosk: %s", exc)
            self.on_status("error", f"Vosk-Fehler: {exc}")
            return False

    def accept_pcm_16k(self, pcm_bytes: bytes) -> None:
        if self._rec is None or not pcm_bytes:
            return

        now = time.monotonic()
        if now < self._ignore_until_s:
            return

        if self._pending_reset:
            self._pending_reset = False
            self._last_transcript = ""
            self._rec.Reset()

        if self._window_until_s > 0 and now > self._window_until_s:
            self._window_until_s = 0.0
            self._last_transcript = ""
            self.on_timeout()
            self.on_status("listening_wake", "Aktiv • Sage „Computer“ oder Direktbefehl")

        is_final = self._rec.AcceptWaveform(pcm_bytes)
        raw_json = self._rec.Result() if is_final else self._rec.PartialResult()
        key = "text" if is_final else "partial"
        try:
            text = str(json.loads(raw_json).get(key, "")).strip()
        except Exception:
            text = ""
        if not text:
            return

        in_window = self._window_until_s > now
        if in_window:
            cleaned = VoiceCommandParser.strip_wake_word(text) or text
            if cleaned != self._last_transcript:
                self._last_transcript = cleaned
                self.on_status("listening_cmd", f"Höre: „{cleaned}“")
            cmd = VoiceCommandParser.parse_command(cleaned)
            if cmd is not None:
                self._trigger(cmd)
                self._rec.Reset()
            elif self.on_custom_transcript and self.on_custom_transcript(cleaned):
                self._window_until_s = 0.0
                self._last_transcript = ""
                self.on_status("executed", f"Plugin: {cleaned}")
                self._rec.Reset()
            return

        if (now - self._last_direct_s) >= self.DIRECT_COOLDOWN_S and self.on_custom_transcript:
            if self.on_custom_transcript(text):
                self._last_direct_s = now
                self.on_status("executed", f"Plugin: {text}")
                self._rec.Reset()
                return

        if VoiceCommandParser.contains_wake_word(text):
            rem = VoiceCommandParser.strip_wake_word(text)
            inline = VoiceCommandParser.parse_command(rem)
            self.on_wake_word()
            if inline is not None:
                self._trigger(inline)
                self._ignore_until_s = now + self.PLING_GUARD_S
                self._pending_reset = True
            else:
                self._ignore_until_s = now + self.PLING_GUARD_S
                self._pending_reset = True
                self._window_until_s = now + self.PLING_GUARD_S + self.COMMAND_WINDOW_S
                self._last_transcript = ""
                self.on_status("listening_cmd", "Ding! Warte 5 s auf Befehl…")
            self._rec.Reset()
            return

        if (now - self._last_direct_s) >= self.DIRECT_COOLDOWN_S:
            direct = VoiceCommandParser.parse_direct_command(text)
            if direct is not None:
                self._last_direct_s = now
                self._trigger(direct)
                self._rec.Reset()

    def _trigger(self, cmd: VoiceCommand) -> None:
        self._window_until_s = 0.0
        self._last_transcript = ""
        self.on_status("executed", f"Ausgeführt: {cmd.label}")
        self.on_command(cmd)

    def release(self) -> None:
        self._rec = None
        self._model = None
        self._window_until_s = 0.0


class SystemMicVoiceCapture:
    """16 kHz Mono 16-bit PCM microphone fallback via sounddevice when RFCOMM Ch. 11 is unavailable."""

    def __init__(self, on_pcm_16k: Callable[[bytes], None]) -> None:
        self._on_pcm_16k = on_pcm_16k
        self._stream = None

    def start(self) -> bool:
        self.stop()
        try:
            import sounddevice as sd  # type: ignore

            def _cb(indata, frames, time_info, status) -> None:
                if indata:
                    self._on_pcm_16k(bytes(indata))

            self._stream = sd.RawInputStream(
                samplerate=16_000,
                blocksize=1600,  # 100 ms chunks at 16 kHz
                channels=1,
                dtype="int16",
                callback=_cb,
            )
            self._stream.start()
            logger.info("SystemMicVoiceCapture started (16 kHz Mono PCM fallback)")
            return True
        except Exception as exc:
            logger.warning("SystemMicVoiceCapture failed: %s", exc)
            self.stop()
            return False

    def stop(self) -> None:
        if self._stream is not None:
            try:
                self._stream.stop()
                self._stream.close()
            except Exception:
                pass
            self._stream = None
