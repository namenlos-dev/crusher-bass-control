"""Cross-platform (Windows & Linux) Classic Bluetooth SPP RFCOMM manager
for Skullcandy Crusher ANC 2 (Channel 9 AT commands + Channel 11 Opus voice stream).
"""

from __future__ import annotations

import logging
import queue
import re
import socket
import subprocess
import sys
import threading
import time
from dataclasses import dataclass
from typing import Callable, List, Optional, Tuple

logger = logging.getLogger(__name__)

SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
RFCOMM_CHANNEL_CONTROL = 9
RFCOMM_CHANNEL_VOICE = 11

TARGET_NAME = "Crusher ANC 2"
TARGET_MAC_PREFIX = "30:E1:AA"

MIN_PACKET_INTERVAL_S = 0.050  # 50 ms
MIN_LEVEL_DELTA = 3
ACK_TIMEOUT_S = 0.120          # 120 ms

OPUS_FRAME_SIZE = 40
OPUS_TOC_BYTE = 0xB8

_LEVEL_FRAC_RE = re.compile(r"level:\s*(\d+)\s*/\s*(\d+)", re.IGNORECASE)
_LEVEL_PLAIN_RE = re.compile(r"level:\s*(\d+)", re.IGNORECASE)
_MAC_COLON_RE = re.compile(r"([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})")
_MAC_PLAIN_RE = re.compile(r"([0-9A-Fa-f]{12})")


@dataclass
class PairedBluetoothDevice:
    name: str
    mac: str


def format_mac(raw: str) -> str:
    clean = re.sub(r"[^0-9A-Fa-f]", "", raw).upper()
    if len(clean) == 12:
        return ":".join(clean[i : i + 2] for i in range(0, 12, 2))
    return raw.strip().upper()


def matches_crusher_device(name: str, mac: str) -> bool:
    return (TARGET_NAME.lower() in name.lower()) or mac.upper().startswith(TARGET_MAC_PREFIX)


def parse_crusher_level_percent(line: str) -> Optional[int]:
    m = _LEVEL_FRAC_RE.search(line)
    if m:
        num = int(m.group(1))
        den = max(1, int(m.group(2)))
        return max(0, min(100, int(round((num * 100.0) / den))))
    m2 = _LEVEL_PLAIN_RE.search(line)
    if m2:
        return max(0, min(100, int(m2.group(1))))
    return None


def should_send_level(
    new_level: int,
    last_sent_level: int,
    now_s: float,
    last_sent_time_s: float,
    force: bool = False,
) -> bool:
    clamped = max(0, min(100, int(new_level)))
    if force:
        return True
    if (now_s - last_sent_time_s) < MIN_PACKET_INTERVAL_S:
        return False
    if clamped == 0:
        return last_sent_level != 0
    return abs(clamped - last_sent_level) >= MIN_LEVEL_DELTA


def discover_paired_crusher_devices() -> List[PairedBluetoothDevice]:
    """Finds paired Skullcandy Crusher ANC 2 devices on Windows or Linux without extra packages."""
    devices: List[PairedBluetoothDevice] = []
    seen: set[str] = set()

    if sys.platform == "win32":
        try:
            ps_cmd = (
                "Get-PnpDevice -Class Bluetooth | "
                "Where-Object { $_.InstanceId -match 'BTHENUM\\\\DEV_([0-9A-Fa-f]{12})' } | "
                "ForEach-Object { \"$($_.FriendlyName)|$($Matches[1])\" }"
            )
            out = subprocess.check_output(
                ["powershell", "-NoProfile", "-Command", ps_cmd],
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=6,
            )
            for line in out.splitlines():
                if "|" not in line:
                    continue
                name, raw_mac = line.split("|", 1)
                mac = format_mac(raw_mac)
                if mac not in seen and matches_crusher_device(name, mac):
                    seen.add(mac)
                    devices.append(PairedBluetoothDevice(name=name.strip() or TARGET_NAME, mac=mac))
        except Exception as exc:
            logger.debug("Windows Bluetooth device scan failed: %s", exc)
    else:
        for cmd in (["bluetoothctl", "devices", "Paired"], ["bluetoothctl", "devices"]):
            try:
                out = subprocess.check_output(cmd, stderr=subprocess.DEVNULL, text=True, timeout=5)
                for line in out.splitlines():
                    # Format: Device 30:E1:AA:XX:XX:XX Crusher ANC 2
                    m = _MAC_COLON_RE.search(line)
                    if not m:
                        continue
                    mac = m.group(1).upper()
                    name = line.split(mac, 1)[-1].strip() or TARGET_NAME
                    if mac not in seen and matches_crusher_device(name, mac):
                        seen.add(mac)
                        devices.append(PairedBluetoothDevice(name=name, mac=mac))
                if devices:
                    break
            except Exception:
                continue

    return devices


class CrusherBluetoothManager:
    """Non-blocking RFCOMM Channel 9 (AT commands) + Channel 11 (Opus voice) manager."""

    def __init__(
        self,
        on_state_changed: Optional[Callable[[str, str], None]] = None,
        on_level_sent: Optional[Callable[[int], None]] = None,
        on_wheel_scroll: Optional[Callable[[int], None]] = None,
    ) -> None:
        self.on_state_changed = on_state_changed
        self.on_level_sent = on_level_sent
        self.on_wheel_scroll = on_wheel_scroll

        self._lock = threading.RLock()
        self._sock: Optional[socket.socket] = None
        self._voice_sock: Optional[socket.socket] = None
        self._connected_mac: Optional[str] = None
        self._connected_name: str = TARGET_NAME

        self._stop_event = threading.Event()
        self._voice_stop_event = threading.Event()

        self._reader_thread: Optional[threading.Thread] = None
        self._writer_thread: Optional[threading.Thread] = None
        self._voice_thread: Optional[threading.Thread] = None

        self._raw_queue: "queue.Queue[Tuple[str, Optional[threading.Event], List[str]]]" = queue.Queue()
        self._incoming_lines: "queue.Queue[str]" = queue.Queue(maxsize=128)

        self._latest_level_lock = threading.Lock()
        self._pending_level: Optional[Tuple[int, bool]] = None

        self._last_sent_level: int = -1
        self._last_sent_time_s: float = 0.0

        # Exact headset internal level baseline for deterministic Crusher Wheel scrolling
        self._suppress_wheel_until_s: float = 0.0
        self._headset_level_baseline: int = -1
        self._last_wheel_event_s: float = 0.0
        self._last_reported_state: Optional[str] = None
        self._ignore_next_level_after_state: bool = False

    @property
    def is_connected(self) -> bool:
        return self._sock is not None and not self._stop_event.is_set()

    def connect(self, mac_address: Optional[str] = None, device_name: str = TARGET_NAME) -> bool:
        with self._lock:
            self.disconnect()

            target_mac = format_mac(mac_address) if mac_address else ""
            target_name = device_name
            if not target_mac:
                found = discover_paired_crusher_devices()
                if not found:
                    self._emit_state("error", "Keine gekoppelten Crusher ANC 2 gefunden (MAC manuell eingeben)")
                    return False
                target_mac = found[0].mac
                target_name = found[0].name

            if not hasattr(socket, "AF_BLUETOOTH"):
                self._emit_state("error", "Python-Build ohne AF_BLUETOOTH-Unterstützung")
                return False

            self._emit_state("connecting", f"Verbinde mit {target_name} ({target_mac})…")

            try:
                sock = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
                sock.settimeout(6.0)
                sock.connect((target_mac, RFCOMM_CHANNEL_CONTROL))
                sock.settimeout(0.5)

                self._sock = sock
                self._connected_mac = target_mac
                self._connected_name = target_name
                self._stop_event.clear()
                self._last_sent_level = -1
                self._last_sent_time_s = 0.0
                self._headset_level_baseline = -1
                self._suppress_wheel_until_s = time.monotonic() + 0.9

                self._reader_thread = threading.Thread(target=self._reader_loop, daemon=True)
                self._writer_thread = threading.Thread(target=self._writer_loop, daemon=True)
                self._reader_thread.start()
                self._writer_thread.start()

                self.send_raw_sync("AT.CRUSHER=on\r\n")
                self.send_raw_sync("AT.CRUSHER?\r\n")
                self._suppress_wheel_until_s = time.monotonic() + 0.25

                self._emit_state("connected", f"Verbunden • {target_mac}")
                return True
            except Exception as exc:
                logger.error("Bluetooth RFCOMM connect failed: %s", exc)
                self._close_sockets()
                self._emit_state("error", f"Verbindung fehlgeschlagen: {exc}")
                return False

    def enqueue_level(self, level: int, force: bool = False) -> None:
        if not self.is_connected:
            return
        clamped = max(0, min(100, int(level)))
        with self._latest_level_lock:
            self._pending_level = (clamped, force)

    def send_zero_level(self) -> None:
        if not self.is_connected:
            if self.on_level_sent:
                self.on_level_sent(0)
            return
        self._raw_queue.put(("AT.CRUSHER=level,0\r\n", None, []))
        self._last_sent_level = 0
        self._headset_level_baseline = 0
        if self.on_level_sent:
            self.on_level_sent(0)

    def send_raw_sync(self, payload: str, timeout_s: float = 0.4) -> str:
        done = threading.Event()
        result_holder: List[str] = []
        self._raw_queue.put((payload, done, result_holder))
        done.wait(timeout=timeout_s)
        return result_holder[0] if result_holder else ""

    def start_voice_stream(
        self,
        on_opus_frame: Callable[[bytes], None],
        on_closed: Optional[Callable[[Optional[str]], None]] = None,
    ) -> bool:
        if not self.is_connected or not self._connected_mac:
            return False

        self.stop_voice_stream()
        try:
            vsock = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
            vsock.settimeout(5.0)
            vsock.connect((self._connected_mac, RFCOMM_CHANNEL_VOICE))
            vsock.settimeout(0.5)
            self._voice_sock = vsock
            self._voice_stop_event.clear()

            self.send_raw_sync("AT.UIVOICE=enable\r\n")
            self.send_raw_sync("AT.UIVOICE=start,spp\r\n")

            self._voice_thread = threading.Thread(
                target=self._voice_reader_loop,
                args=(vsock, on_opus_frame, on_closed),
                daemon=True,
            )
            self._voice_thread.start()
            return True
        except Exception as exc:
            logger.error("Failed to open RFCOMM Channel 11 voice stream: %s", exc)
            self.stop_voice_stream()
            if on_closed:
                on_closed(str(exc))
            return False

    def stop_voice_stream(self) -> None:
        self._voice_stop_event.set()
        if self.is_connected and self._voice_sock is not None:
            try:
                self._raw_queue.put(("AT.UIVOICE=stop,spp\r\n", None, []))
            except Exception:
                pass
        if self._voice_sock is not None:
            try:
                self._voice_sock.close()
            except Exception:
                pass
            self._voice_sock = None

    def disconnect(self) -> None:
        with self._lock:
            self.stop_voice_stream()
            if self._sock is not None:
                try:
                    self._sock.sendall(b"AT.CRUSHER=level,0\r\n")
                    time.sleep(0.05)
                except Exception:
                    pass
            self._stop_event.set()
            self._close_sockets()
            if self.on_level_sent:
                self.on_level_sent(0)
            self._emit_state("disconnected", "Getrennt • Bereit für SPP")

    def _close_sockets(self) -> None:
        if self._voice_sock is not None:
            try:
                self._voice_sock.close()
            except Exception:
                pass
            self._voice_sock = None
        if self._sock is not None:
            try:
                self._sock.close()
            except Exception:
                pass
            self._sock = None
        self._connected_mac = None

    def _emit_state(self, status: str, detail: str) -> None:
        if self.on_state_changed:
            self.on_state_changed(status, detail)

    def _reader_loop(self) -> None:
        buf = b""
        while not self._stop_event.is_set() and self._sock is not None:
            try:
                chunk = self._sock.recv(512)
                if not chunk:
                    break
                buf += chunk
                while b"\n" in buf:
                    raw_line, buf = buf.split(b"\n", 1)
                    line = raw_line.decode("ascii", errors="ignore").strip()
                    if line:
                        try:
                            self._incoming_lines.put_nowait(line)
                        except queue.Full:
                            pass
                        self._handle_potential_wheel_line(line)
            except socket.timeout:
                continue
            except OSError:
                break

        if not self._stop_event.is_set():
            self._stop_event.set()
            self._close_sockets()
            self._emit_state("disconnected", "Verbindung getrennt")

    def _handle_potential_wheel_line(self, line: str) -> None:
        now = time.monotonic()
        lower = line.lower()

        if lower.startswith("state:"):
            state_val = lower.split("state:", 1)[1].strip()
            if (
                now >= self._suppress_wheel_until_s
                and self._last_reported_state is not None
                and self._last_reported_state != state_val
            ):
                self._ignore_next_level_after_state = True
            self._last_reported_state = state_val
            return

        reported = parse_crusher_level_percent(line)
        if reported is None:
            return

        if now < self._suppress_wheel_until_s:
            self._headset_level_baseline = reported
            return

        if self._ignore_next_level_after_state:
            self._ignore_next_level_after_state = False
            self._headset_level_baseline = reported
            return

        if self._headset_level_baseline < 0:
            self._headset_level_baseline = reported
            self._last_wheel_event_s = now
            return

        if (now - self._last_wheel_event_s) < 0.080 and reported == self._headset_level_baseline:
            return

        ref = self._headset_level_baseline
        if reported > ref:
            direction = +1
        elif reported < ref:
            direction = -1
        elif reported >= 95:
            direction = +1
        elif reported <= 5:
            direction = -1
        else:
            direction = 0

        self._headset_level_baseline = reported
        self._last_wheel_event_s = now

        if direction != 0 and self.on_wheel_scroll:
            self.on_wheel_scroll(direction)

    def _writer_loop(self) -> None:
        while not self._stop_event.is_set() and self._sock is not None:
            # 1. Priority raw commands
            try:
                payload, done_evt, holder = self._raw_queue.get_nowait()
                resp = self._transmit_and_wait_ack(payload)
                holder.append(resp)
                if done_evt is not None:
                    done_evt.set()
                continue
            except queue.Empty:
                pass

            # 2. Latest conflated level update
            level_item: Optional[Tuple[int, bool]] = None
            with self._latest_level_lock:
                if self._pending_level is not None:
                    level_item = self._pending_level
                    self._pending_level = None

            if level_item is not None:
                lvl, force = level_item
                now = time.monotonic()
                if should_send_level(lvl, self._last_sent_level, now, self._last_sent_time_s, force):
                    self._transmit_and_wait_ack(f"AT.CRUSHER=level,{lvl}\r\n")
                    self._last_sent_level = lvl
                    self._headset_level_baseline = lvl
                    if self.on_level_sent:
                        self.on_level_sent(lvl)
                elif lvl != self._last_sent_level and (now - self._last_sent_time_s) < MIN_PACKET_INTERVAL_S:
                    wait_s = max(0.005, MIN_PACKET_INTERVAL_S - (now - self._last_sent_time_s))
                    time.sleep(wait_s)
                    with self._latest_level_lock:
                        if self._pending_level is None:
                            self._pending_level = level_item
                continue

            time.sleep(0.010)

    def _transmit_and_wait_ack(self, payload: str) -> str:
        sock = self._sock
        if sock is None:
            return ""

        elapsed = time.monotonic() - self._last_sent_time_s
        if elapsed < MIN_PACKET_INTERVAL_S:
            time.sleep(MIN_PACKET_INTERVAL_S - elapsed)

        # Drain stale lines
        while True:
            try:
                self._incoming_lines.get_nowait()
            except queue.Empty:
                break

        try:
            sock.sendall(payload.encode("ascii"))
            self._last_sent_time_s = time.monotonic()

            deadline = self._last_sent_time_s + ACK_TIMEOUT_S
            collected: List[str] = []
            while True:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    break
                try:
                    line = self._incoming_lines.get(timeout=remaining)
                    collected.append(line)
                    if line.upper() == "OK" or line.upper().endswith("OK"):
                        break
                except queue.Empty:
                    break
            return " | ".join(collected)
        except OSError:
            return ""

    def _voice_reader_loop(
        self,
        vsock: socket.socket,
        on_opus_frame: Callable[[bytes], None],
        on_closed: Optional[Callable[[Optional[str]], None]],
    ) -> None:
        acc = bytearray()
        reason: Optional[str] = None
        try:
            while not self._voice_stop_event.is_set():
                try:
                    data = vsock.recv(640)
                    if not data:
                        break
                except socket.timeout:
                    continue

                acc.extend(data)
                while len(acc) >= OPUS_FRAME_SIZE:
                    if acc[0] != OPUS_TOC_BYTE:
                        idx = acc.find(bytes([OPUS_TOC_BYTE]), 1)
                        if idx < 0:
                            acc.clear()
                            break
                        del acc[:idx]
                        if len(acc) < OPUS_FRAME_SIZE:
                            break
                    frame = bytes(acc[:OPUS_FRAME_SIZE])
                    del acc[:OPUS_FRAME_SIZE]
                    on_opus_frame(frame)
        except OSError as exc:
            if not self._voice_stop_event.is_set():
                reason = str(exc)
        finally:
            if on_closed:
                on_closed(reason)
