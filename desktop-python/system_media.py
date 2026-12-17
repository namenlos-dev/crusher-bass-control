"""Cross-platform (Windows, Linux & macOS) media controls, Ding chime, and Text-to-Speech announcements."""

from __future__ import annotations

import logging
import math
import queue
import shutil
import subprocess
import sys
import threading
from typing import Optional

import numpy as np

logger = logging.getLogger(__name__)


def play_wake_ding() -> None:
    """Plays a bright 260 ms bell 'Ding!' chime asynchronously via sounddevice."""
    def _play() -> None:
        try:
            import sounddevice as sd  # type: ignore

            sr = 44_100
            dur_s = 0.26
            n = int(sr * dur_s)
            t = np.arange(n, dtype=np.float32) / sr
            progress = np.linspace(0.0, 1.0, n, dtype=np.float32)
            attack = np.minimum(1.0, t / 0.003)
            decay = np.exp(-progress * 4.2)
            env = attack * decay
            wave = (
                0.55 * np.sin(2.0 * math.pi * 1046.50 * t)
                + 0.30 * np.sin(2.0 * math.pi * 1567.98 * t)
                + 0.15 * np.sin(2.0 * math.pi * 2093.00 * t)
            )
            audio = (wave * env * 0.75).astype(np.float32)
            sd.play(audio, sr, blocking=True)
        except Exception as exc:
            logger.debug("play_wake_ding failed: %s", exc)

    threading.Thread(target=_play, daemon=True).start()


class SystemMediaController:
    """Controls system playback & volume cleanly on both Windows and Linux."""

    def __init__(self) -> None:
        self._paused_by_wake_word = False

    def is_playing(self) -> Optional[bool]:
        if sys.platform == "darwin":
            for app in ("Spotify", "Music"):
                try:
                    out = subprocess.check_output(
                        ["osascript", "-e", f'if application "{app}" is running then tell application "{app}" to player state as string'],
                        stderr=subprocess.DEVNULL,
                        text=True,
                        timeout=1.5,
                    ).strip().lower()
                    if out == "playing":
                        return True
                    if out in ("paused", "stopped"):
                        return False
                except Exception:
                    continue
            return None
        if sys.platform != "win32" and shutil.which("playerctl"):
            try:
                out = subprocess.check_output(
                    ["playerctl", "status"], stderr=subprocess.DEVNULL, text=True, timeout=1.5
                ).strip().lower()
                return out == "playing"
            except Exception:
                return None
        return None

    def pause_for_wake_word(self) -> None:
        playing = self.is_playing()
        if playing is False:
            self._paused_by_wake_word = False
            return
        self._paused_by_wake_word = True
        self.media_pause()

    def resume_if_paused_for_wake_word(self) -> None:
        if self._paused_by_wake_word:
            self._paused_by_wake_word = False
            self.media_play()

    def consume_wake_pause_flag(self) -> bool:
        was = self._paused_by_wake_word
        self._paused_by_wake_word = False
        return was

    def media_play_pause(self) -> None:
        if sys.platform == "win32":
            self._win_vk(0xB3)  # VK_MEDIA_PLAY_PAUSE
        elif sys.platform == "darwin":
            self._macos_media("playpause")
        elif shutil.which("playerctl"):
            subprocess.Popen(["playerctl", "play-pause"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def media_pause(self) -> None:
        if sys.platform == "win32":
            self._win_vk(0xB3)
        elif sys.platform == "darwin":
            self._macos_media("pause")
        elif shutil.which("playerctl"):
            subprocess.Popen(["playerctl", "pause"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def media_play(self) -> None:
        if sys.platform == "win32":
            self._win_vk(0xB3)
        elif sys.platform == "darwin":
            self._macos_media("play")
        elif shutil.which("playerctl"):
            subprocess.Popen(["playerctl", "play"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def media_next(self) -> None:
        if sys.platform == "win32":
            self._win_vk(0xB0)  # VK_MEDIA_NEXT_TRACK
        elif sys.platform == "darwin":
            self._macos_media("next track")
        elif shutil.which("playerctl"):
            subprocess.Popen(["playerctl", "next"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def media_previous(self) -> None:
        if sys.platform == "win32":
            self._win_vk(0xB1)  # VK_MEDIA_PREV_TRACK
        elif sys.platform == "darwin":
            self._macos_media("previous track")
        elif shutil.which("playerctl"):
            subprocess.Popen(["playerctl", "previous"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def volume_up(self) -> None:
        if sys.platform == "win32":
            self._win_vk(0xAF)  # VK_VOLUME_UP
        elif sys.platform == "darwin":
            subprocess.Popen(
                ["osascript", "-e", "set volume output volume ((output volume of (get volume settings)) + 6)"],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
        elif shutil.which("wpctl"):
            subprocess.Popen(["wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", "5%+"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        elif shutil.which("pactl"):
            subprocess.Popen(["pactl", "set-sink-volume", "@DEFAULT_SINK@", "+5%"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def volume_down(self) -> None:
        if sys.platform == "win32":
            self._win_vk(0xAE)  # VK_VOLUME_DOWN
        elif sys.platform == "darwin":
            subprocess.Popen(
                ["osascript", "-e", "set volume output volume ((output volume of (get volume settings)) - 6)"],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
        elif shutil.which("wpctl"):
            subprocess.Popen(["wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", "5%-"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        elif shutil.which("pactl"):
            subprocess.Popen(["pactl", "set-sink-volume", "@DEFAULT_SINK@", "-5%"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    @staticmethod
    def classify_app_name(app_name: str) -> Optional[str]:
        """Classifies a process/app name into 'MUSIC', 'VIDEO', 'VOICE', or None."""
        low = (app_name or "").lower()
        if any(k in low for k in ("discord", "zoom", "teams", "skype", "slack", "telegram", "whatsapp", "webex", "meet", "facetime")):
            return "VOICE"
        if any(k in low for k in ("netflix", "vlc", "mpv", "plex", "disney", "twitch", "youtube", "kodi", "mpc-hc", "potplayer", "quicktime")):
            return "VIDEO"
        if any(k in low for k in ("spotify", "music", "tidal", "deezer", "foobar", "itunes", "rhythmbox", "clementine", "aimp", "winamp", "soundcloud")):
            return "MUSIC"
        return None

    def detect_active_media_category(self) -> Optional[str]:
        """Detects active desktop audio session category ('MUSIC', 'VIDEO', 'VOICE') across Windows/Linux/macOS."""
        if sys.platform == "win32":
            # 1. Preferred: pycaw AudioUtilities active WASAPI sessions
            try:
                from pycaw.pycaw import AudioUtilities  # type: ignore

                sessions = AudioUtilities.GetAllSessions()
                found: list[str] = []
                for sess in sessions:
                    if getattr(sess, "State", 0) == 1 and sess.Process is not None:
                        cat = self.classify_app_name(sess.Process.name())
                        if cat:
                            found.append(cat)
                if "VOICE" in found:
                    return "VOICE"
                if "VIDEO" in found:
                    return "VIDEO"
                if "MUSIC" in found:
                    return "MUSIC"
            except Exception:
                pass
            return None

        if sys.platform == "darwin":
            try:
                out = subprocess.check_output(
                    ["osascript", "-e", 'tell application "System Events" to get name of every process whose background only is false'],
                    stderr=subprocess.DEVNULL,
                    text=True,
                    timeout=1.5,
                )
                cats = [c for p in out.split(",") if (c := self.classify_app_name(p.strip()))]
                for prio in ("VOICE", "VIDEO", "MUSIC"):
                    if prio in cats:
                        return prio
            except Exception:
                pass
            return None

        # Linux: PipeWire / PulseAudio sink-inputs
        if shutil.which("pactl"):
            try:
                out = subprocess.check_output(
                    ["pactl", "list", "sink-inputs"],
                    stderr=subprocess.DEVNULL,
                    text=True,
                    timeout=1.5,
                )
                cats = []
                for line in out.splitlines():
                    if "application.name" in line or "application.process.binary" in line:
                        cat = self.classify_app_name(line)
                        if cat:
                            cats.append(cat)
                for prio in ("VOICE", "VIDEO", "MUSIC"):
                    if prio in cats:
                        return prio
            except Exception:
                pass
        return None

    def get_host_system_info(self) -> dict:
        """Returns host time/date, laptop battery % & charging state, and foreground app name."""
        import datetime

        now = datetime.datetime.now()
        info: dict = {
            "time": now.strftime("%H:%M"),
            "date": now.strftime("%Y-%m-%d"),
            "device_battery": None,
            "device_charging": False,
            "foreground_app": None,
        }

        # 1. Host Battery & Charging State
        try:
            import psutil  # type: ignore

            bat = psutil.sensors_battery()
            if bat is not None:
                info["device_battery"] = int(round(bat.percent))
                info["device_charging"] = bool(bat.power_plugged)
        except Exception:
            if sys.platform == "win32":
                try:
                    import ctypes

                    class _SYSTEM_POWER_STATUS(ctypes.Structure):
                        _fields_ = [
                            ("ACLineStatus", ctypes.c_byte),
                            ("BatteryFlag", ctypes.c_byte),
                            ("BatteryLifePercent", ctypes.c_byte),
                            ("SystemStatusFlag", ctypes.c_byte),
                            ("BatteryLifeTime", ctypes.c_ulong),
                            ("BatteryFullLifeTime", ctypes.c_ulong),
                        ]

                    st = _SYSTEM_POWER_STATUS()
                    if ctypes.windll.kernel32.GetSystemPowerStatus(ctypes.byref(st)):
                        pct = int(st.BatteryLifePercent) & 0xFF
                        if 0 <= pct <= 100:
                            info["device_battery"] = pct
                        info["device_charging"] = (int(st.ACLineStatus) == 1)
                except Exception:
                    pass
            elif sys.platform == "darwin":
                try:
                    out = subprocess.check_output(["pmset", "-g", "batt"], text=True, timeout=1.5)
                    import re

                    m = re.search(r"(\d+)%", out)
                    if m:
                        info["device_battery"] = int(m.group(1))
                    info["device_charging"] = ("ac power" in out.lower() or "charging" in out.lower())
                except Exception:
                    pass
            else:
                try:
                    from pathlib import Path

                    for bat_dir in sorted(Path("/sys/class/power_supply").glob("BAT*")):
                        cap = (bat_dir / "capacity").read_text().strip()
                        status = (bat_dir / "status").read_text().strip().lower()
                        info["device_battery"] = int(cap)
                        info["device_charging"] = status in ("charging", "full")
                        break
                except Exception:
                    pass

        # 2. Active Foreground App (best-effort, graceful fallback)
        try:
            if sys.platform == "win32":
                import ctypes

                user32 = ctypes.windll.user32
                hwnd = user32.GetForegroundWindow()
                if hwnd:
                    pid = ctypes.c_ulong(0)
                    user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
                    if pid.value:
                        try:
                            import psutil  # type: ignore

                            info["foreground_app"] = psutil.Process(pid.value).name().removesuffix(".exe")
                        except Exception:
                            buf = ctypes.create_unicode_buffer(256)
                            user32.GetWindowTextW(hwnd, buf, 256)
                            if buf.value.strip():
                                info["foreground_app"] = buf.value.strip()
            elif sys.platform == "darwin":
                out = subprocess.check_output(
                    ["osascript", "-e", 'tell application "System Events" to get name of first application process whose frontmost is true'],
                    stderr=subprocess.DEVNULL,
                    text=True,
                    timeout=1.5,
                ).strip()
                if out:
                    info["foreground_app"] = out
            elif shutil.which("xdotool"):
                wid = subprocess.check_output(["xdotool", "getactivewindow"], stderr=subprocess.DEVNULL, text=True, timeout=1.0).strip()
                if wid:
                    name = subprocess.check_output(["xdotool", "getwindowname", wid], stderr=subprocess.DEVNULL, text=True, timeout=1.0).strip()
                    if name:
                        info["foreground_app"] = name
        except Exception:
            pass

        return info

    def open_spotify(self) -> None:
        try:
            if sys.platform == "win32":
                subprocess.Popen(["cmd", "/c", "start", "", "spotify:"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            elif sys.platform == "darwin":
                subprocess.Popen(["open", "-a", "Spotify"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            elif shutil.which("spotify"):
                subprocess.Popen(["spotify"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except Exception:
            pass
        self.media_play()

    @staticmethod
    def _macos_media(command: str) -> None:
        script = (
            f'if application "Spotify" is running then\n'
            f'  tell application "Spotify" to {command}\n'
            f'else if application "Music" is running then\n'
            f'  tell application "Music" to {command}\n'
            f'end if'
        )
        subprocess.Popen(["osascript", "-e", script], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    @staticmethod
    def _win_vk(vk_code: int) -> None:
        try:
            import ctypes

            user32 = ctypes.windll.user32
            user32.keybd_event(vk_code, 0, 0, 0)
            user32.keybd_event(vk_code, 0, 2, 0)  # KEYEVENTF_KEYUP
        except Exception as exc:
            logger.debug("Windows keybd_event failed: %s", exc)


class DesktopTtsSpeaker:
    """Non-blocking TTS queue announcing mode/preset changes (Windows SAPI5 / Linux espeak-ng/pyttsx3)."""

    def __init__(self) -> None:
        self._queue: "queue.Queue[Optional[str]]" = queue.Queue()
        self._thread = threading.Thread(target=self._worker, daemon=True)
        self._thread.start()

    def speak(self, text: str) -> None:
        if not text.strip():
            return
        # Drain older queued announcements so rapid wheel scrolling announces only the latest mode
        while True:
            try:
                self._queue.get_nowait()
            except queue.Empty:
                break
        self._queue.put(text.strip())

    def stop(self) -> None:
        self._queue.put(None)

    def _worker(self) -> None:
        engine = None
        if sys.platform != "darwin":
            try:
                import pyttsx3  # type: ignore

                engine = pyttsx3.init()
                engine.setProperty("rate", 175)
                for voice in engine.getProperty("voices") or []:
                    if "de" in str(getattr(voice, "id", "")).lower() or "german" in str(getattr(voice, "name", "")).lower():
                        engine.setProperty("voice", voice.id)
                        break
            except Exception:
                engine = None

        while True:
            text = self._queue.get()
            if text is None:
                break
            try:
                if sys.platform == "darwin" and shutil.which("say"):
                    subprocess.run(["say", text], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
                elif engine is not None:
                    engine.say(text)
                    engine.runAndWait()
                elif sys.platform != "win32" and shutil.which("espeak-ng"):
                    subprocess.run(["espeak-ng", "-v", "de", text], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
                elif sys.platform != "win32" and shutil.which("spd-say"):
                    subprocess.run(["spd-say", "-l", "de", text], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
            except Exception as exc:
                logger.debug("TTS speak error: %s", exc)
