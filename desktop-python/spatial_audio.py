"""Cross-platform 3D Sound / Spatial Audio controller for Crusher Bass Control Desktop.

- Linux (PulseAudio / PipeWire): attempts to load/unload `module-virtual-surround-sink`
  via `pactl` when available, with graceful fallback to the built-in Spatial Soundstage DSP.
- Windows / macOS: activates the built-in Spatial Soundstage haptic widening mode and
  reports OS Spatial Audio availability cleanly without requiring elevated permissions.
"""

from __future__ import annotations

import logging
import shutil
import subprocess
import sys
from dataclasses import dataclass
from typing import Optional

logger = logging.getLogger(__name__)


@dataclass
class SpatialAudioStatus:
    enabled: bool
    backend: str
    os_surround_active: bool = False


class DesktopSpatialAudioController:
    """Manages optional OS-level virtual surround + Spatial Soundstage state."""

    def __init__(self, platform: Optional[str] = None) -> None:
        self._platform = platform or sys.platform
        self._enabled = False
        self._pa_module_id: Optional[str] = None
        self._previous_sink: Optional[str] = None
        self._backend = "Spatial Soundstage DSP"

    @property
    def is_enabled(self) -> bool:
        return self._enabled

    def set_enabled(self, enabled: bool) -> SpatialAudioStatus:
        self._enabled = bool(enabled)
        if not self._enabled:
            self._disable_os_surround()
            self._backend = "Off"
            return SpatialAudioStatus(enabled=False, backend="Off", os_surround_active=False)

        if self._platform.startswith("linux"):
            if self._enable_linux_virtual_surround():
                self._backend = "PipeWire / PulseAudio 3D Surround"
                return SpatialAudioStatus(enabled=True, backend=self._backend, os_surround_active=True)
            self._backend = "Spatial Soundstage DSP"
            return SpatialAudioStatus(enabled=True, backend=self._backend, os_surround_active=False)

        if self._platform == "win32":
            self._backend = "Spatial Soundstage DSP (Windows Sonic ready)"
            return SpatialAudioStatus(enabled=True, backend=self._backend, os_surround_active=False)

        if self._platform == "darwin":
            self._backend = "Spatial Soundstage DSP (macOS Spatial ready)"
            return SpatialAudioStatus(enabled=True, backend=self._backend, os_surround_active=False)

        self._backend = "Spatial Soundstage DSP"
        return SpatialAudioStatus(enabled=True, backend=self._backend, os_surround_active=False)

    def cleanup(self) -> None:
        self._disable_os_surround()

    def _enable_linux_virtual_surround(self) -> bool:
        if not shutil.which("pactl"):
            return False
        if self._pa_module_id is not None:
            return True
        try:
            default_sink = subprocess.check_output(
                ["pactl", "get-default-sink"],
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=2,
            ).strip()
            self._previous_sink = default_sink or None

            cmd = [
                "pactl",
                "load-module",
                "module-virtual-surround-sink",
                "sink_name=crusher_3d_sound",
            ]
            if default_sink:
                cmd.append(f"master={default_sink}")
            mod_id = subprocess.check_output(
                cmd,
                stderr=subprocess.DEVNULL,
                text=True,
                timeout=3,
            ).strip()
            if mod_id.isdigit():
                self._pa_module_id = mod_id
                subprocess.run(
                    ["pactl", "set-default-sink", "crusher_3d_sound"],
                    stderr=subprocess.DEVNULL,
                    stdout=subprocess.DEVNULL,
                    timeout=2,
                    check=False,
                )
                logger.info("Linux virtual-surround-sink loaded (module %s)", mod_id)
                return True
        except Exception as exc:
            logger.debug("Linux virtual-surround-sink unavailable, using DSP fallback: %s", exc)
        return False

    def _disable_os_surround(self) -> None:
        if self._pa_module_id is None:
            return
        mod_id = self._pa_module_id
        self._pa_module_id = None
        if not shutil.which("pactl"):
            return
        try:
            if self._previous_sink:
                subprocess.run(
                    ["pactl", "set-default-sink", self._previous_sink],
                    stderr=subprocess.DEVNULL,
                    stdout=subprocess.DEVNULL,
                    timeout=2,
                    check=False,
                )
            subprocess.run(
                ["pactl", "unload-module", mod_id],
                stderr=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                timeout=2,
                check=False,
            )
            logger.info("Linux virtual-surround-sink unloaded (module %s)", mod_id)
        except Exception as exc:
            logger.debug("Failed unloading virtual-surround-sink: %s", exc)
