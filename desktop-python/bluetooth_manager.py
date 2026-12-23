"""Cross-platform (Windows, Linux & macOS) Classic Bluetooth SPP RFCOMM manager
for Skullcandy Crusher ANC 2 (Channel 9 AT commands + Channel 11 Opus voice stream).

- Windows & Linux: Python's built-in socket.AF_BLUETOOTH (RFCOMM)
- macOS: Apple's native IOBluetooth framework via pyobjc-framework-IOBluetooth
"""

from __future__ import annotations

import logging
import math
import queue
import re
import socket
import struct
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
RFCOMM_CHANNEL_RACE = 21

HEADSET_BUTTONS: List[Tuple[str, str]] = [
    ("upper.click", "Vol+ 1×"),
    ("upper.click2", "Vol+ 2×"),
    ("upper.click3", "Vol+ 3×"),
    ("upper.hold_up", "Vol+ Hold"),
    ("centr.click2", "Mid 2×"),
    ("centr.click3", "Mid 3×"),
    ("centr.hold_up", "Mid Hold"),
    ("lower.click", "Vol- 1×"),
    ("lower.click2", "Vol- 2×"),
    ("lower.click3", "Vol- 3×"),
    ("lower.hold_up", "Vol- Hold"),
    ("rotor.click2", "Wheel 2×"),
]

HEADSET_BUTTON_ACTIONS: List[Tuple[str, str]] = [
    ("volume.up", "Volume +"),
    ("volume.down", "Volume -"),
    ("media.play_pause", "Play / Pause"),
    ("media.next", "Next Track"),
    ("media.prev", "Prev Track"),
    ("spotify.onetouch", "Spotify Tap"),
    ("assistant.toggle", "Voice Assistant"),
    ("remote.hid_volume_down", "Take Photo"),
    ("device.no_action", "Disabled"),
]

DEVICE_EQ_PRESETS: List[Tuple[int, str]] = [
    (1, "Music"),
    (2, "Bass Boost"),
    (3, "Podcast"),
    (4, "Custom"),
]

CUSTOM_EQ_FREQUENCIES_HZ: List[float] = [60.0, 250.0, 1000.0, 4000.0, 12000.0]
CUSTOM_EQ_Q: float = 0.91


def _pack_airoha_24bit(val_int24: int) -> bytes:
    """Packs a signed 24-bit fixed-point value into Airoha AB1568 HiFi3 format:
    bytes [0..1] = high 16 bits (LE), byte [2] = 0x00 pad, byte [3] = low 8 bits."""
    clamped = max(-0x800000, min(0x7FFFFF, int(round(val_int24))))
    u24 = clamped & 0xFFFFFF
    hi16 = (u24 >> 8) & 0xFFFF
    lo8 = u24 & 0xFF
    return struct.pack("<HBB", hi16, 0x00, lo8)


def _compute_peq_rescale_db(gains_db: List[float]) -> float:
    """Computes peak positive gain across 20..20000 Hz so Airoha DSP never clips."""
    peak_db = 0.0
    for f_test in (30.0, 60.0, 120.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 12000.0, 16000.0):
        total = 0.0
        for f0, g in zip(CUSTOM_EQ_FREQUENCIES_HZ, gains_db):
            # Approximate peaking bell magnitude at f_test
            ratio = (f_test / f0) - (f0 / f_test)
            weight = 1.0 / (1.0 + (CUSTOM_EQ_Q * ratio) ** 2)
            total += g * weight
        if total > peak_db:
            peak_db = total
    return max(0.0, peak_db)


def race_query_custom_peq_ui() -> bytes:
    """RACE NVKey read (0xEF00) for the headset's saved 5-band Custom EQ UI values."""
    return bytes([0x05, 0x5A, 0x06, 0x00, 0x00, 0x0A, 0x00, 0xEF, 0xE8, 0x03])


def parse_race_custom_peq_ui(packet: bytes) -> Optional[List[float]]:
    """Parses NVKey 0xEF00 response into 5 band gains (in dB) for [60, 250, 1000, 4000, 12000] Hz."""
    # Response: 05 5B BD 00 00 0A B9 00 <5 bytes prefix> <10 * 18-byte bands>
    if len(packet) < 13 + 5 * 18:
        return None
    if packet[0] != 0x05 or packet[1] != 0x5B or packet[4] != 0x00 or packet[5] != 0x0A:
        return None
    if packet[6] != 0xB9:
        return None
    gains: List[float] = []
    offset = 13
    for i in range(5):
        enabled = packet[offset]
        gain_x100 = struct.unpack_from("<i", packet, offset + 6)[0]
        gains.append(max(-12.0, min(12.0, round(gain_x100 / 100.0, 2))) if enabled else 0.0)
        offset += 18
    return gains


def race_save_custom_peq_ui(gains_db: List[float]) -> bytes:
    """Builds Airoha RACE 0x0E2B Save PEQ UI Data packet (10 band slots, 5 active)."""
    g5 = [max(-12.0, min(12.0, float(gains_db[i] if i < len(gains_db) else 0.0))) for i in range(5)]
    payload = bytearray(b"\x00\x00\x00\x00\x00")
    for f0, g in zip(CUSTOM_EQ_FREQUENCIES_HZ, g5):
        freq_x100 = int(round(f0 * 100.0))
        gain_x100 = int(round(g * 100.0))
        bw_x100 = int(round((f0 / CUSTOM_EQ_Q) * 100.0))
        q_x100 = int(round(CUSTOM_EQ_Q * 100.0))
        payload += struct.pack("<BBiiii", 1, 2, freq_x100, gain_x100, bw_x100, q_x100)
    # 5 unused slots
    for _ in range(5):
        payload += struct.pack("<BBiiii", 0, 2, 0, 0, 0, 0)
    rescale_x100 = int(round(_compute_peq_rescale_db(g5) * 100.0))
    payload += struct.pack("<ii", rescale_x100, rescale_x100)
    length = 2 + len(payload)  # 0x00C3 = 195
    return bytes([0x05, 0x5A, length & 0xFF, (length >> 8) & 0xFF, 0x2B, 0x0E]) + bytes(payload)


def _build_airoha_sr_biquad_block(gains_db: List[float], sample_rate_hz: float) -> bytes:
    """Builds the 106-byte (0x0035 words) 5-band HiFi3 biquad coefficient block for one sample rate.
    Matches official Skullcandy/Airoha AB1568 encoding byte-for-byte:
      - b0, b2, a2 in Q23 (1.0 -> 0x7FFFFF = ff 7f 00 ff)
      - b1, a1 in Q22 ([-2, +2) -> 2^22 scale)
      - Word 25 (output_gain) in Q20 (1.0 -> 0x100000 = 00 10 00 00)
    """
    order = [0, 4, 3, 2, 1]
    rescale_db = _compute_peq_rescale_db(gains_db)
    rescale_lin = 10.0 ** (-rescale_db / 20.0)

    out = bytearray(struct.pack("<H", 5))  # 5 biquad bands
    prod_b0 = 1.0
    for idx in order:
        f0 = CUSTOM_EQ_FREQUENCIES_HZ[idx]
        g = max(-12.0, min(12.0, float(gains_db[idx] if idx < len(gains_db) else 0.0)))
        A = 10.0 ** (g / 40.0)
        w0 = 2.0 * math.pi * f0 / sample_rate_hz
        alpha = math.sin(w0) / (2.0 * CUSTOM_EQ_Q)
        cos_w0 = math.cos(w0)

        b0 = 1.0 + alpha * A
        b1 = -2.0 * cos_w0
        b2 = 1.0 - alpha * A
        a0 = 1.0 + alpha / A
        a1 = -2.0 * cos_w0
        a2 = 1.0 - alpha / A

        prod_b0 *= (b0 / a0)

        out += _pack_airoha_24bit(1.0 * (1 << 23))
        out += _pack_airoha_24bit((b1 / b0) * (1 << 22))
        out += _pack_airoha_24bit((b2 / b0) * (1 << 23))
        out += _pack_airoha_24bit((a1 / a0) * (1 << 22))
        out += _pack_airoha_24bit((a2 / a0) * (1 << 23))

    # 4-byte global output gain scalar in Q20 (1.0 = 0x100000)
    total_gain = max(0.05, min(4.0, rescale_lin * prod_b0))
    out += _pack_airoha_24bit(total_gain * (1 << 20))
    return bytes(out)


def race_set_custom_peq_realtime(gains_db: List[float]) -> bytes:
    """Builds Airoha RACE 0x0E03 Realtime PEQ Update & Save packet for 44.1 kHz & 48 kHz."""
    g5 = [max(-12.0, min(12.0, float(gains_db[i] if i < len(gains_db) else 0.0))) for i in range(5)]
    sr441 = _build_airoha_sr_biquad_block(g5, 44100.0)
    sr480 = _build_airoha_sr_biquad_block(g5, 48000.0)
    words_441 = len(sr441) // 2
    words_480 = len(sr480) // 2

    payload = bytearray(b"\x00\x02\x00\x00\x00")
    payload += struct.pack("<BBH", 1, 0, words_441) + sr441
    payload += struct.pack("<BBH", 2, 0, words_480) + sr480
    length = 2 + len(payload)  # 0x00E3 = 227
    return bytes([0x05, 0x5A, length & 0xFF, (length >> 8) & 0xFF, 0x03, 0x0E]) + bytes(payload)


def race_query_eq() -> bytes:
    return bytes([0x05, 0x5A, 0x04, 0x00, 0x01, 0x09, 0x00, 0x00])


def race_set_eq(preset_index: int) -> bytes:
    idx = max(1, min(4, int(preset_index)))
    return bytes([0x05, 0x5A, 0x05, 0x00, 0x00, 0x09, 0x00, 0x00, idx])


def parse_race_eq_index(packet: bytes) -> Optional[int]:
    if len(packet) >= 10 and packet[0] == 0x05 and packet[1] == 0x5B and packet[4] == 0x01 and packet[5] == 0x09:
        return int(packet[9])
    return None


def race_query_multipoint() -> bytes:
    return bytes([0x05, 0x5A, 0x04, 0x00, 0x83, 0x2C, 0x10, 0x00])


def race_query_battery() -> bytes:
    """Airoha RACE_GET_BATTERY (0x0CD6, agent 0x00): 05 5A 03 00 D6 0C 00"""
    return bytes([0x05, 0x5A, 0x03, 0x00, 0xD6, 0x0C, 0x00])


def parse_race_battery_percent(packet: bytes) -> Optional[int]:
    """Parses Airoha battery indication: 05 5D 05 00 D6 0C 00 00 <pct> (e.g. 0x47 = 71%)."""
    if len(packet) < 9:
        return None
    for i in range(len(packet) - 8):
        if packet[i] == 0x05 and packet[i + 1] == 0x5D and packet[i + 4] == 0xD6 and packet[i + 5] == 0x0C:
            pct = packet[i + 8]
            if 0 <= pct <= 100:
                return int(pct)
    return None


def race_set_multipoint(enabled: bool) -> bytes:
    return bytes([0x05, 0x5A, 0x05, 0x00, 0x82, 0x2C, 0x10, 0x00, 0x01 if enabled else 0x00])


def parse_race_multipoint(packet: bytes) -> Optional[bool]:
    if len(packet) >= 10 and packet[0] == 0x05 and packet[1] == 0x5B and packet[4] == 0x83 and packet[5] == 0x2C:
        return packet[9] != 0
    return None


def race_select_anc_filter(is_stay_aware: bool) -> bytes:
    return bytes([0x05, 0x5A, 0x06, 0x00, 0x06, 0x0E, 0x00, 0x0A, 0x09 if is_stay_aware else 0x01, 0x00])


def race_set_anc_gain_db(gain_db: float) -> bytes:
    scaled = max(-2000, min(0, int(round(max(-20.0, min(0.0, float(gain_db))) * 100.0))))
    lo = scaled & 0xFF
    hi = (scaled >> 8) & 0xFF
    return bytes([0x05, 0x5A, 0x06, 0x00, 0x06, 0x0E, 0x00, 0x0F, lo, hi])


def level_percent_to_anc_gain_db(percent: int) -> float:
    p = max(0, min(100, int(percent)))
    return -20.0 + (p / 100.0) * 20.0

TARGET_NAME = "Crusher ANC 2"
TARGET_MAC_PREFIX = "30:E1:AA"

MIN_PACKET_INTERVAL_S = 0.075  # 75 ms (reduces Bluetooth ACL contention with A2DP audio)
MIN_LEVEL_DELTA = 4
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


def _discover_macos_crusher_devices() -> List[PairedBluetoothDevice]:
    """Discovers paired Crusher ANC 2 devices on macOS via IOBluetooth or system_profiler."""
    devices: List[PairedBluetoothDevice] = []
    seen: set[str] = set()

    # 1. Native IOBluetooth (fast & exact when pyobjc-framework-IOBluetooth is installed)
    try:
        import IOBluetooth  # type: ignore

        for dev in IOBluetooth.IOBluetoothDevice.pairedDevices() or []:
            name = str(dev.name() or TARGET_NAME)
            raw_addr = str(dev.addressString() or "")
            mac = format_mac(raw_addr)
            if mac and mac not in seen and matches_crusher_device(name, mac):
                seen.add(mac)
                devices.append(PairedBluetoothDevice(name=name.strip() or TARGET_NAME, mac=mac))
        if devices:
            return devices
    except Exception as exc:
        logger.debug("macOS IOBluetooth pairedDevices scan failed: %s", exc)

    # 2. Fallback: macOS built-in system_profiler SPBluetoothDataType
    try:
        out = subprocess.check_output(
            ["system_profiler", "SPBluetoothDataType"],
            stderr=subprocess.DEVNULL,
            text=True,
            timeout=6,
        )
        current_name = TARGET_NAME
        for raw_line in out.splitlines():
            line = raw_line.strip()
            if line.endswith(":") and not line.lower().startswith(("address:", "minor type:", "services:")):
                current_name = line[:-1].strip() or TARGET_NAME
            elif "address:" in line.lower():
                raw_mac = line.split(":", 1)[-1].strip()
                mac = format_mac(raw_mac)
                if len(mac) == 17 and mac not in seen and matches_crusher_device(current_name, mac):
                    seen.add(mac)
                    devices.append(PairedBluetoothDevice(name=current_name, mac=mac))
    except Exception as exc:
        logger.debug("macOS system_profiler Bluetooth scan failed: %s", exc)

    return devices


_MACOS_RFCOMM_DELEGATE_CLS = None


def _get_macos_rfcomm_delegate_cls():
    """Creates and caches the Objective-C IOBluetoothRFCOMMChannelDelegate class once
    so opening multiple RFCOMM channels (Ch. 9, 11, 21) never collides in PyObjC."""
    global _MACOS_RFCOMM_DELEGATE_CLS
    if _MACOS_RFCOMM_DELEGATE_CLS is not None:
        return _MACOS_RFCOMM_DELEGATE_CLS
    import objc  # type: ignore
    from Foundation import NSObject  # type: ignore

    class _CrusherRFCOMMDelegate(NSObject):
        @objc.typedSelector(b"v@:@^vQ")
        def rfcommChannelData_data_length_(self, rfcommChannel, dataPointer, dataLength):
            try:
                q = getattr(self, "_rx_queue", None)
                if q is not None and dataLength > 0 and dataPointer is not None:
                    if isinstance(dataPointer, (bytes, bytearray)):
                        chunk = bytes(dataPointer[:dataLength])
                    else:
                        chunk = bytes(memoryview(dataPointer)[:dataLength])
                    q.put_nowait(chunk)
            except Exception as exc:
                logger.debug("macOS IOBluetooth data callback error: %s", exc)

        def rfcommChannelClosed_(self, rfcommChannel):
            q = getattr(self, "_rx_queue", None)
            if q is not None:
                q.put_nowait(None)

    _MACOS_RFCOMM_DELEGATE_CLS = _CrusherRFCOMMDelegate
    return _MACOS_RFCOMM_DELEGATE_CLS


class _MacOSIOBluetoothSocket:
    """Socket-compatible wrapper around Apple's IOBluetoothRFCOMMChannel (Channel 9, 11 & 21)."""

    def __init__(self, mac_address: str, channel_id: int, connect_timeout_s: float = 6.0) -> None:
        self._mac = mac_address
        self._channel_id = int(channel_id)
        self._timeout_s: float = 0.5
        self._rx_queue: "queue.Queue[Optional[bytes]]" = queue.Queue()
        self._rx_buf = bytearray()
        self._tx_queue: "queue.Queue[Tuple[bytes, threading.Event, List[Optional[Exception]]]]" = queue.Queue()
        self._stop_event = threading.Event()
        self._closed = False

        connect_ready = threading.Event()
        connect_error: List[Optional[Exception]] = [None]

        self._thread = threading.Thread(
            target=self._runloop_worker,
            args=(connect_ready, connect_error),
            daemon=True,
        )
        self._thread.start()

        if not connect_ready.wait(timeout=connect_timeout_s):
            self.close()
            raise TimeoutError(f"macOS IOBluetooth RFCOMM Channel {channel_id} Timeout")
        if connect_error[0] is not None:
            self.close()
            raise connect_error[0]

    def _runloop_worker(
        self,
        connect_ready: threading.Event,
        connect_error: List[Optional[Exception]],
    ) -> None:
        channel = None
        try:
            import IOBluetooth  # type: ignore
            from Foundation import NSDate, NSRunLoop  # type: ignore

            delegate_cls = _get_macos_rfcomm_delegate_cls()
            delegate = delegate_cls.alloc().init()
            delegate._rx_queue = self._rx_queue
            addr_dashed = self._mac.replace(":", "-").lower()
            device = IOBluetooth.IOBluetoothDevice.deviceWithAddressString_(addr_dashed)
            if device is None:
                raise RuntimeError(f"Bluetooth-Gerät {self._mac} nicht gefunden (erst in macOS koppeln)")

            status, channel = device.openRFCOMMChannelSync_withChannelID_delegate_(
                None, self._channel_id, delegate
            )
            if status != 0 or channel is None:
                raise OSError(
                    f"IOBluetooth openRFCOMMChannel(ch={self._channel_id}) fehlgeschlagen "
                    f"(Status {status}; prüfe Systemeinstellungen → Datenschutz → Bluetooth)"
                )

            connect_ready.set()

            run_loop = NSRunLoop.currentRunLoop()
            while not self._stop_event.is_set() and channel.isOpen():
                # Drain outgoing writes on the RunLoop thread
                while True:
                    try:
                        payload, done_ev, err_holder = self._tx_queue.get_nowait()
                    except queue.Empty:
                        break
                    try:
                        res = channel.writeSync_length_(payload, len(payload))
                        if res != 0:
                            err_holder.append(OSError(f"IOBluetooth writeSync error {res}"))
                    except Exception as exc:
                        err_holder.append(exc)
                    finally:
                        done_ev.set()

                run_loop.runUntilDate_(NSDate.dateWithTimeIntervalSinceNow_(0.02))
        except ImportError:
            connect_error[0] = RuntimeError(
                "pyobjc-framework-IOBluetooth fehlt (pip install pyobjc-framework-IOBluetooth)"
            )
            connect_ready.set()
        except Exception as exc:
            if not connect_ready.is_set():
                connect_error[0] = exc
                connect_ready.set()
            else:
                logger.debug("macOS IOBluetooth RunLoop exited: %s", exc)
        finally:
            self._closed = True
            if channel is not None:
                try:
                    channel.closeChannel()
                except Exception:
                    pass
            self._rx_queue.put_nowait(None)

    def settimeout(self, timeout_s: float) -> None:
        self._timeout_s = max(0.01, float(timeout_s))

    def recv(self, bufsize: int) -> bytes:
        if self._rx_buf:
            out = bytes(self._rx_buf[:bufsize])
            del self._rx_buf[:bufsize]
            return out
        if self._closed:
            return b""
        try:
            chunk = self._rx_queue.get(timeout=self._timeout_s)
        except queue.Empty:
            raise socket.timeout("timed out")
        if chunk is None:
            self._closed = True
            return b""
        if len(chunk) <= bufsize:
            return chunk
        self._rx_buf.extend(chunk[bufsize:])
        return chunk[:bufsize]

    def sendall(self, data: bytes) -> None:
        if self._closed or self._stop_event.is_set():
            raise OSError("Bluetooth channel closed")
        done = threading.Event()
        err_holder: List[Optional[Exception]] = []
        self._tx_queue.put((bytes(data), done, err_holder))
        if not done.wait(timeout=2.0):
            raise socket.timeout("IOBluetooth write timed out")
        if err_holder and err_holder[0] is not None:
            raise err_holder[0]

    def close(self) -> None:
        self._closed = True
        self._stop_event.set()
        self._rx_queue.put_nowait(None)


def _open_rfcomm_channel(mac_address: str, channel_id: int, timeout_s: float = 6.0):
    """Opens a Classic Bluetooth RFCOMM channel on Windows, Linux, or macOS.

    Explicitly closes leaked sockets on error and retries once on Windows WSAEADDRINUSE (10048)
    in case a recently closed RFCOMM handle is still tearing down in the OS Bluetooth stack.
    """
    if sys.platform == "darwin":
        return _MacOSIOBluetoothSocket(mac_address, channel_id, connect_timeout_s=timeout_s)
    if not hasattr(socket, "AF_BLUETOOTH"):
        raise RuntimeError("Python-Build ohne AF_BLUETOOTH-Unterstützung")

    last_exc: Optional[Exception] = None
    for attempt in range(2):
        sock = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
        try:
            sock.settimeout(timeout_s)
            sock.connect((mac_address, channel_id))
            sock.settimeout(0.5)
            return sock
        except OSError as exc:
            last_exc = exc
            try:
                sock.close()
            except Exception:
                pass
            winerr = getattr(exc, "winerror", None)
            if winerr == 10048 and attempt == 0:
                logger.info("RFCOMM Ch.%d busy (WinError 10048), retrying after teardown pause…", channel_id)
                time.sleep(0.8)
                continue
            raise
    if last_exc is not None:
        raise last_exc
    raise OSError("Bluetooth RFCOMM connect failed")


def discover_paired_crusher_devices() -> List[PairedBluetoothDevice]:
    """Finds paired Skullcandy Crusher ANC 2 devices on Windows, Linux, or macOS."""
    devices: List[PairedBluetoothDevice] = []
    seen: set[str] = set()

    if sys.platform == "darwin":
        return _discover_macos_crusher_devices()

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
        on_headset_update: Optional[Callable[[str, object], None]] = None,
    ) -> None:
        self.on_state_changed = on_state_changed
        self.on_level_sent = on_level_sent
        self.on_wheel_scroll = on_wheel_scroll
        self.on_headset_update = on_headset_update

        self._lock = threading.RLock()
        self._race_lock = threading.RLock()
        self._sock: Optional[socket.socket] = None
        self._voice_sock: Optional[socket.socket] = None
        self._race_sock = None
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

            self._emit_state("connecting", f"Verbinde mit {target_name} ({target_mac})…")

            try:
                sock = _open_rfcomm_channel(target_mac, RFCOMM_CHANNEL_CONTROL, timeout_s=6.0)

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

                if self._stop_event.is_set() or self._sock is None:
                    self._emit_state(
                        "error",
                        "RFCOMM Ch. 9 aborted by headset (disconnect phone app / Skull-iQ first)",
                    )
                    return False

                self._emit_state("connected", target_mac)
                threading.Thread(target=self.query_headset_settings, daemon=True).start()
                return True
            except Exception as exc:
                logger.error("Bluetooth RFCOMM connect failed: %s", exc)
                self._close_sockets()
                if getattr(exc, "winerror", None) == 10048:
                    self._emit_state(
                        "error",
                        "Bluetooth Ch. 9 belegt (WinError 10048) — bitte Handy-App/Skull-iQ schließen oder Headset kurz aus- & einschalten",
                    )
                else:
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

    def set_crusher_enabled(self, enabled: bool) -> None:
        """Fully disables (AT.CRUSHER=off) or re-enables (AT.CRUSHER=on) the Crusher haptic motor."""
        if not self.is_connected:
            if not enabled and self.on_level_sent:
                self.on_level_sent(0)
            return
        self._suppress_wheel_until_s = time.monotonic() + 0.5
        if enabled:
            self._raw_queue.put(("AT.CRUSHER=on\r\n", None, []))
            self._last_sent_level = -1
        else:
            self._raw_queue.put(("AT.CRUSHER=level,0\r\n", None, []))
            self._raw_queue.put(("AT.CRUSHER=off\r\n", None, []))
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
            vsock = _open_rfcomm_channel(self._connected_mac, RFCOMM_CHANNEL_VOICE, timeout_s=5.0)
            self._voice_sock = vsock
            self._voice_stop_event.clear()

            self.send_raw_sync("AT.UIVOICE=enable\r\n", timeout_s=2.5)
            self.send_raw_sync("AT.UIVOICE=start,spp\r\n", timeout_s=2.5)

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
            if self._reader_thread is not None and self._reader_thread is not threading.current_thread():
                self._reader_thread.join(timeout=0.5)
                self._reader_thread = None
            if self.on_level_sent:
                self.on_level_sent(0)
            self._emit_state("disconnected", "Disconnected")

    def _close_sockets(self) -> None:
        if self._voice_sock is not None:
            try:
                self._voice_sock.close()
            except Exception:
                pass
            self._voice_sock = None
        if self._race_sock is not None:
            try:
                self._race_sock.close()
            except Exception:
                pass
            self._race_sock = None
        if self._sock is not None:
            try:
                self._sock.close()
            except Exception:
                pass
            self._sock = None
        self._connected_mac = None

    # ------------------------------------------------------------------ Headset Settings (Ch.9 AT + Ch.21 RACE)
    def _handle_headset_notification(self, line: str) -> None:
        if not self.on_headset_update:
            return
        low = line.lower()
        if low.startswith(".uiaudio:anc,on"):
            self.on_headset_update("anc_mode", "anc")
        elif low.startswith(".uiaudio:transparency,on"):
            self.on_headset_update("anc_mode", "stay_aware")
        elif low.startswith(".uiaudio:anc,off"):
            self.on_headset_update("anc_mode", "off")
        elif low.startswith(".ui:used,headset,"):
            rest = line.strip()[len(".UI:used,headset,") :]
            parts = rest.split(",")
            btn = parts[0].strip() if parts else ""
            act = parts[1].strip() if len(parts) > 1 and parts[1].strip() else "device.no_action"
            if btn:
                self.on_headset_update("button", (btn, act))
        elif low.startswith("model:"):
            v = line.split(":", 1)[1].strip()
            if v:
                self.on_headset_update("model", v)
        elif low.startswith("fwv:"):
            v = line.split(":", 1)[1].strip()
            if v:
                self.on_headset_update("fwv", v)
        elif low.startswith("chip:"):
            v = line.split(":", 1)[1].strip().upper()
            if v:
                self.on_headset_update("chip", v)
        elif low.startswith("sn:"):
            v = line.split(":", 1)[1].strip()
            if v:
                self.on_headset_update("sn", v)

    def _send_race_command(
        self,
        packet: bytes,
        read_response: bool = True,
        wait_for_battery: bool = False,
    ) -> Optional[bytes]:
        if not self.is_connected or not self._connected_mac:
            return None
        with self._race_lock:
            if self._race_sock is None:
                try:
                    self._race_sock = _open_rfcomm_channel(self._connected_mac, RFCOMM_CHANNEL_RACE, timeout_s=4.0)
                    self._race_sock.settimeout(0.5)
                except Exception as exc:
                    logger.warning("Airoha RACE Channel 21 unavailable: %s", exc)
                    self._race_sock = None
                    return None
            try:
                self._race_sock.sendall(packet)
                if not read_response:
                    return b""
                if not wait_for_battery:
                    return self._race_sock.recv(256)
                acc = bytearray()
                deadline = time.monotonic() + 0.65
                while time.monotonic() < deadline:
                    try:
                        chunk = self._race_sock.recv(256)
                        if not chunk:
                            break
                        acc.extend(chunk)
                        if parse_race_battery_percent(bytes(acc)) is not None:
                            return bytes(acc)
                    except socket.timeout:
                        break
                return bytes(acc) if acc else None
            except socket.timeout:
                return None
            except Exception as exc:
                logger.warning("RACE I/O error: %s", exc)
                try:
                    self._race_sock.close()
                except Exception:
                    pass
                self._race_sock = None
                return None

    def set_anc_mode(self, mode: str) -> None:
        if not self.is_connected:
            return
        cmd_map = {
            "anc": "AT.UIAUDIO=anc,on\r\n",
            "stay_aware": "AT.UIAUDIO=transparency,on\r\n",
            "off": "AT.UIAUDIO=anc,off\r\n",
        }
        cmd = cmd_map.get(mode)
        if cmd:
            self._raw_queue.put((cmd, None, []))

    def set_anc_level(self, mode: str, percent: int) -> None:
        if not self.is_connected:
            return
        is_stay_aware = mode == "stay_aware"
        gain_db = level_percent_to_anc_gain_db(percent)

        def _send():
            self._send_race_command(race_select_anc_filter(is_stay_aware), read_response=True)
            self._send_race_command(race_set_anc_gain_db(gain_db), read_response=True)

        threading.Thread(target=_send, daemon=True).start()

    def set_device_eq(self, preset_index: int) -> None:
        if not self.is_connected:
            return
        threading.Thread(
            target=self._send_race_command,
            args=(race_set_eq(preset_index), True),
            daemon=True,
        ).start()

    def set_custom_eq(self, gains_db: List[float]) -> None:
        """Selects Custom EQ (slot 4), saves 5-band UI values (0x0E2B), and uploads realtime DSP biquads (0x0E03)."""
        if not self.is_connected:
            return
        g5 = [max(-12.0, min(12.0, float(gains_db[i] if i < len(gains_db) else 0.0))) for i in range(5)]

        def _send():
            self._send_race_command(race_set_eq(4), read_response=True)
            self._send_race_command(race_save_custom_peq_ui(g5), read_response=True)
            self._send_race_command(race_set_custom_peq_realtime(g5), read_response=True)

        threading.Thread(target=_send, daemon=True).start()

    def set_multipoint(self, enabled: bool) -> None:
        if not self.is_connected:
            return
        threading.Thread(
            target=self._send_race_command,
            args=(race_set_multipoint(enabled), True),
            daemon=True,
        ).start()

    def query_battery(self) -> None:
        if not self.is_connected:
            return
        resp = self._send_race_command(race_query_battery(), read_response=True, wait_for_battery=True)
        if resp and self.on_headset_update:
            pct = parse_race_battery_percent(resp)
            if pct is not None:
                self.on_headset_update("battery", pct)

    def query_headset_settings(self) -> None:
        if not self.is_connected:
            return
        self._raw_queue.put(("AT.DEVINFO?\r\n", None, []))
        self.query_battery()
        eq_resp = self._send_race_command(race_query_eq(), read_response=True)
        if eq_resp and self.on_headset_update:
            idx = parse_race_eq_index(eq_resp)
            if idx in (1, 2, 3, 4):
                self.on_headset_update("eq", idx)
        peq_resp = self._send_race_command(race_query_custom_peq_ui(), read_response=True)
        if peq_resp and self.on_headset_update:
            gains = parse_race_custom_peq_ui(peq_resp)
            if gains is not None:
                self.on_headset_update("custom_eq", gains)
        mp_resp = self._send_race_command(race_query_multipoint(), read_response=True)
        if mp_resp and self.on_headset_update:
            mp = parse_race_multipoint(mp_resp)
            if mp is not None:
                self.on_headset_update("multipoint", mp)

    def query_button_mappings(self) -> None:
        if not self.is_connected:
            return

        def _query():
            for btn_id, _ in HEADSET_BUTTONS:
                if not self.is_connected:
                    break
                self.send_raw_sync(f"AT.UI=used,headset,{btn_id}\r\n", timeout_s=0.4)
                time.sleep(0.03)

        threading.Thread(target=_query, daemon=True).start()

    def set_button_mapping(self, button_id: str, action_id: str) -> None:
        if not self.is_connected:
            return
        self._raw_queue.put((f"AT.UI=set,headset,{button_id},{action_id}\r\n", None, []))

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
                        self._handle_headset_notification(line)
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
