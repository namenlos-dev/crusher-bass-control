"""Data models, 10-band EQ presets, and JSON persistence for Crusher Bass Control Desktop."""

from __future__ import annotations

import json
import uuid
from dataclasses import asdict, dataclass, field
from enum import Enum
from pathlib import Path
from typing import List, Optional

DEFAULT_CONTROL_FREQUENCIES_HZ: List[float] = [
    20.0, 28.0, 36.0, 45.0, 55.0, 70.0, 85.0, 105.0, 130.0, 165.0
]

MIN_DB = -60.0
MAX_DB = 0.0
MIN_THRESHOLD_DB = -55.0
MAX_THRESHOLD_DB = 0.0
MIN_ATTACK_MS = 5.0
MAX_ATTACK_MS = 300.0
MIN_RELEASE_MS = 20.0
MAX_RELEASE_MS = 800.0
SPECTRUM_MIN_HZ = 20.0
SPECTRUM_MAX_HZ = 200.0


class BassControlMode(str, Enum):
    MANUAL = "MANUAL"
    AUTO_THRESHOLD = "AUTO_THRESHOLD"
    FULL_AUTO = "FULL_AUTO"


class AutoBassProfile(str, Enum):
    AUTO = "Auto EQ"
    BALANCED = "Balanced"
    ONLY_SUBBASS = "Only Subbass"
    DEEP_BASS = "Tiefbass"
    KICK_BASS = "Kick-Bass"
    KICK_PUNCH = "Kick-Punch"
    MID_BASS = "Mid-Bass"
    WARM = "Warm"


class CrusherWheelAction(str, Enum):
    CYCLE_AUTO_PROFILES = "Modi/Presets"
    VOLUME = "Lautstärke"
    AUTO_SENSITIVITY = "Sensitivität"


class ThresholdMode(str, Enum):
    AUTO = "Auto"
    BOOST = "Boost"
    KICK = "Kick"
    SOFT = "Soft"
    FPM = "FPM"


class AppLanguage(str, Enum):
    SYSTEM = "System"
    DE = "Deutsch"
    EN = "English"
    ES = "Español"
    FR = "Français"


@dataclass
class FrequencyControlPoint:
    frequency_hz: float
    boost_percent: float  # 0.0 .. 100.0


@dataclass
class BassEngineConfig:
    control_points: List[FrequencyControlPoint] = field(
        default_factory=lambda: [
            FrequencyControlPoint(hz, 65.0) for hz in DEFAULT_CONTROL_FREQUENCIES_HZ
        ]
    )
    # 10-point multipoint threshold curve (in dB, -55.0 .. 0.0) across the same 10 frequencies
    threshold_points: List[FrequencyControlPoint] = field(
        default_factory=lambda: [
            FrequencyControlPoint(hz, -32.0) for hz in DEFAULT_CONTROL_FREQUENCIES_HZ
        ]
    )
    control_mode: BassControlMode = BassControlMode.FULL_AUTO
    auto_profile: AutoBassProfile = AutoBassProfile.AUTO
    threshold_mode: ThresholdMode = ThresholdMode.AUTO
    wheel_control_enabled: bool = False
    wheel_action: CrusherWheelAction = CrusherWheelAction.AUTO_SENSITIVITY
    language: AppLanguage = AppLanguage.SYSTEM
    dsp_bass_boost: bool = False
    spatial_3d_enabled: bool = False
    gaming_mode: bool = False
    onset_drop_boost: bool = False
    haptic_stabilizer: bool = False
    explosion_aftershock: bool = False
    onset_sensitivity: float = 1.8       # 0.5 .. 3.5 (lower = triggers on softer transients)
    onset_boost_strength: float = 22.0   # 5.0 .. 35.0 (% extra punch on drops)
    stabilizer_target: float = 88.0      # 60.0 .. 100.0 (%)
    stabilizer_max_gain: float = 1.45    # 1.0 .. 2.0x
    aftershock_threshold: float = 76.0   # 55.0 .. 90.0 (%)
    aftershock_decay_ms: float = 420.0   # 150.0 .. 900.0 ms
    haptic_balance: float = 0.0          # -1.0 (Left) .. 0.0 (Center) .. +1.0 (Right)
    game_telemetry_enabled: bool = False
    start_at_launch: bool = False
    start_minimized: bool = False
    threshold_db: float = -32.0  # Master offset / average threshold (-55..0 dB)
    auto_threshold_sensitivity: float = 0.45
    attack_ms: float = 25.0
    release_ms: float = 180.0

    @property
    def is_auto_threshold_active(self) -> bool:
        return self.control_mode in (BassControlMode.AUTO_THRESHOLD, BassControlMode.FULL_AUTO)

    @property
    def is_full_auto_active(self) -> bool:
        return self.control_mode == BassControlMode.FULL_AUTO

    def to_dict(self) -> dict:
        return {
            "control_points": [asdict(p) for p in self.control_points],
            "threshold_points": [asdict(p) for p in self.threshold_points],
            "control_mode": self.control_mode.value,
            "auto_profile": self.auto_profile.name,
            "threshold_mode": self.threshold_mode.name,
            "wheel_control_enabled": self.wheel_control_enabled,
            "wheel_action": self.wheel_action.name,
            "language": self.language.name,
            "dsp_bass_boost": self.dsp_bass_boost,
            "spatial_3d_enabled": self.spatial_3d_enabled,
            "gaming_mode": self.gaming_mode,
            "onset_drop_boost": self.onset_drop_boost,
            "haptic_stabilizer": self.haptic_stabilizer,
            "explosion_aftershock": self.explosion_aftershock,
            "onset_sensitivity": self.onset_sensitivity,
            "onset_boost_strength": self.onset_boost_strength,
            "stabilizer_target": self.stabilizer_target,
            "stabilizer_max_gain": self.stabilizer_max_gain,
            "aftershock_threshold": self.aftershock_threshold,
            "aftershock_decay_ms": self.aftershock_decay_ms,
            "haptic_balance": self.haptic_balance,
            "game_telemetry_enabled": self.game_telemetry_enabled,
            "start_at_launch": self.start_at_launch,
            "start_minimized": self.start_minimized,
            "threshold_db": self.threshold_db,
            "auto_threshold_sensitivity": self.auto_threshold_sensitivity,
            "attack_ms": self.attack_ms,
            "release_ms": self.release_ms,
        }

    @classmethod
    def from_dict(cls, data: dict) -> "BassEngineConfig":
        raw_pts = data.get("control_points", [])
        pts = [
            FrequencyControlPoint(float(p["frequency_hz"]), float(p["boost_percent"]))
            for p in raw_pts
        ]
        if len(pts) != len(DEFAULT_CONTROL_FREQUENCIES_HZ):
            pts = [FrequencyControlPoint(hz, 65.0) for hz in DEFAULT_CONTROL_FREQUENCIES_HZ]

        base_thr = float(data.get("threshold_db", -32.0))
        raw_thr_pts = data.get("threshold_points", [])
        thr_pts = [
            FrequencyControlPoint(float(p["frequency_hz"]), float(p["boost_percent"]))
            for p in raw_thr_pts
        ]
        if len(thr_pts) != len(DEFAULT_CONTROL_FREQUENCIES_HZ):
            thr_pts = [FrequencyControlPoint(hz, base_thr) for hz in DEFAULT_CONTROL_FREQUENCIES_HZ]

        try:
            mode = BassControlMode(data.get("control_mode", BassControlMode.FULL_AUTO.value))
        except ValueError:
            mode = BassControlMode.FULL_AUTO

        try:
            profile = AutoBassProfile[data.get("auto_profile", "AUTO")]
        except KeyError:
            profile = AutoBassProfile.AUTO

        try:
            thr_mode = ThresholdMode[data.get("threshold_mode", "AUTO")]
        except KeyError:
            thr_mode = ThresholdMode.AUTO

        try:
            wheel = CrusherWheelAction[data.get("wheel_action", "AUTO_SENSITIVITY")]
        except KeyError:
            wheel = CrusherWheelAction.AUTO_SENSITIVITY

        try:
            language = AppLanguage[data.get("language", "SYSTEM")]
        except KeyError:
            language = AppLanguage.SYSTEM

        return cls(
            control_points=pts,
            threshold_points=thr_pts,
            control_mode=mode,
            auto_profile=profile,
            threshold_mode=thr_mode,
            wheel_control_enabled=bool(data.get("wheel_control_enabled", False)),
            wheel_action=wheel,
            language=language,
            dsp_bass_boost=bool(data.get("dsp_bass_boost", False)),
            spatial_3d_enabled=bool(data.get("spatial_3d_enabled", False)),
            gaming_mode=bool(data.get("gaming_mode", False)),
            onset_drop_boost=bool(data.get("onset_drop_boost", False)),
            haptic_stabilizer=bool(data.get("haptic_stabilizer", False)),
            explosion_aftershock=bool(data.get("explosion_aftershock", False)),
            onset_sensitivity=float(data.get("onset_sensitivity", 1.8)),
            onset_boost_strength=float(data.get("onset_boost_strength", 22.0)),
            stabilizer_target=float(data.get("stabilizer_target", 88.0)),
            stabilizer_max_gain=float(data.get("stabilizer_max_gain", 1.45)),
            aftershock_threshold=float(data.get("aftershock_threshold", 76.0)),
            aftershock_decay_ms=float(data.get("aftershock_decay_ms", 420.0)),
            haptic_balance=float(data.get("haptic_balance", 0.0)),
            game_telemetry_enabled=bool(data.get("game_telemetry_enabled", False)),
            start_at_launch=bool(data.get("start_at_launch", False)),
            start_minimized=bool(data.get("start_minimized", False)),
            threshold_db=base_thr,
            auto_threshold_sensitivity=float(data.get("auto_threshold_sensitivity", 0.45)),
            attack_ms=float(data.get("attack_ms", 25.0)),
            release_ms=float(data.get("release_ms", 180.0)),
        )


@dataclass
class BassPreset:
    id: str
    name: str
    config: BassEngineConfig
    is_built_in: bool = False


def _make_points(*boosts: float) -> List[FrequencyControlPoint]:
    return [
        FrequencyControlPoint(hz, boosts[i] if i < len(boosts) else 0.0)
        for i, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ)
    ]


BUILTIN_PRESETS: List[BassPreset] = [
    BassPreset(
        id="builtin_subbass_only",
        name="Subbass Only (20–45 Hz)",
        is_built_in=True,
        config=BassEngineConfig(
            control_points=_make_points(100, 100, 96, 88, 32, 8, 0, 0, 0, 0),
            control_mode=BassControlMode.AUTO_THRESHOLD,
            threshold_db=-30.0,
            attack_ms=20.0,
            release_ms=210.0,
        ),
    ),
    BassPreset(
        id="builtin_cinema",
        name="Kinomodus",
        is_built_in=True,
        config=BassEngineConfig(
            control_points=_make_points(98, 95, 90, 82, 70, 55, 42, 30, 18, 8),
            control_mode=BassControlMode.AUTO_THRESHOLD,
            threshold_db=-35.0,
            attack_ms=35.0,
            release_ms=340.0,
        ),
    ),
    BassPreset(
        id="builtin_linear",
        name="Linear",
        is_built_in=True,
        config=BassEngineConfig(
            control_points=_make_points(65, 65, 65, 65, 65, 65, 65, 65, 65, 65),
            control_mode=BassControlMode.AUTO_THRESHOLD,
            threshold_db=-32.0,
            attack_ms=25.0,
            release_ms=180.0,
        ),
    ),
    BassPreset(
        id="builtin_club_punch",
        name="Club Punch",
        is_built_in=True,
        config=BassEngineConfig(
            control_points=_make_points(70, 82, 94, 96, 90, 76, 55, 35, 15, 5),
            control_mode=BassControlMode.AUTO_THRESHOLD,
            threshold_db=-28.0,
            attack_ms=12.0,
            release_ms=135.0,
        ),
    ),
    BassPreset(
        id="builtin_gaming",
        name="Gaming (Impact)",
        is_built_in=True,
        config=BassEngineConfig(
            control_points=_make_points(98, 100, 96, 86, 68, 42, 18, 4, 0, 0),
            control_mode=BassControlMode.AUTO_THRESHOLD,
            threshold_mode=ThresholdMode.KICK,
            gaming_mode=True,
            threshold_db=-28.0,
            attack_ms=8.0,
            release_ms=110.0,
        ),
    ),
]


@dataclass
class CustomEqPreset:
    id: str
    name: str
    gains_db: List[float]  # 5 bands: [60, 250, 1000, 4000, 12000] Hz (-12.0 .. +12.0 dB)
    is_built_in: bool = False


BUILTIN_CUSTOM_EQ_PRESETS: List[CustomEqPreset] = [
    CustomEqPreset("eq_flat", "Flat", [0.0, 0.0, 0.0, 0.0, 0.0], True),
    CustomEqPreset("eq_bass", "Bass Boost", [7.0, 3.0, 0.0, 1.0, 2.0], True),
    CustomEqPreset("eq_vshape", "V-Shape", [6.0, -2.0, -3.0, 2.0, 5.0], True),
    CustomEqPreset("eq_warm", "Warm", [4.0, 3.0, 1.0, -1.0, -2.0], True),
    CustomEqPreset("eq_vocal", "Vocal Clarity", [-2.0, -1.0, 4.0, 5.0, 2.0], True),
    CustomEqPreset("eq_treble", "Treble Air", [0.0, 0.0, 1.0, 4.0, 7.0], True),
]


class PresetStorage:
    """Persists active config, custom presets, and last connected MAC in ~/.crusher_bass_control."""

    def __init__(self, base_dir: Optional[Path] = None) -> None:
        self.base_dir = base_dir or (Path.home() / ".crusher_bass_control")
        self.base_dir.mkdir(parents=True, exist_ok=True)
        self.state_file = self.base_dir / "state.json"
        self._data: dict = self._load()

    def _load(self) -> dict:
        if not self.state_file.exists():
            return {}
        try:
            return json.loads(self.state_file.read_text(encoding="utf-8"))
        except Exception:
            return {}

    def _save(self) -> None:
        try:
            self.state_file.write_text(
                json.dumps(self._data, indent=2, ensure_ascii=False),
                encoding="utf-8",
            )
        except Exception:
            pass

    def load_active_config(self) -> BassEngineConfig:
        raw = self._data.get("active_config")
        if isinstance(raw, dict):
            return BassEngineConfig.from_dict(raw)
        return BassEngineConfig()

    def load_active_preset_id(self) -> Optional[str]:
        return self._data.get("active_preset_id")

    def save_active_config(self, config: BassEngineConfig, preset_id: Optional[str] = None) -> None:
        self._data["active_config"] = config.to_dict()
        self._data["active_preset_id"] = preset_id
        self._save()

    def load_last_mac(self) -> str:
        return str(self._data.get("last_mac", ""))

    def save_last_mac(self, mac: str) -> None:
        self._data["last_mac"] = mac.strip().upper()
        self._save()

    def load_voice_control_enabled(self) -> bool:
        return bool(self._data.get("voice_control_enabled", False))

    def save_voice_control_enabled(self, enabled: bool) -> None:
        self._data["voice_control_enabled"] = bool(enabled)
        self._save()

    def list_presets(self) -> List[BassPreset]:
        custom: List[BassPreset] = []
        for item in self._data.get("custom_presets", []):
            try:
                custom.append(
                    BassPreset(
                        id=item["id"],
                        name=item["name"],
                        config=BassEngineConfig.from_dict(item["config"]),
                        is_built_in=False,
                    )
                )
            except Exception:
                continue
        return list(BUILTIN_PRESETS) + custom

    def add_custom_preset(self, name: str, config: BassEngineConfig) -> BassPreset:
        preset = BassPreset(
            id=f"custom_{uuid.uuid4().hex[:10]}",
            name=name.strip(),
            config=config,
            is_built_in=False,
        )
        raw_list = list(self._data.get("custom_presets", []))
        raw_list.append({"id": preset.id, "name": preset.name, "config": config.to_dict()})
        self._data["custom_presets"] = raw_list
        self._data["active_config"] = config.to_dict()
        self._data["active_preset_id"] = preset.id
        self._save()
        return preset

    def delete_custom_preset(self, preset_id: str) -> None:
        raw_list = [
            p for p in self._data.get("custom_presets", []) if p.get("id") != preset_id
        ]
        self._data["custom_presets"] = raw_list
        if self._data.get("active_preset_id") == preset_id:
            self._data["active_preset_id"] = None
        self._save()

    # ------------------------------------------------------------------ On-Device 5-Band Custom EQ Presets
    def load_custom_eq_gains(self) -> List[float]:
        raw = self._data.get("custom_eq_gains")
        if isinstance(raw, list) and len(raw) == 5:
            return [max(-12.0, min(12.0, float(v))) for v in raw]
        return [0.0, 0.0, 0.0, 0.0, 0.0]

    def save_custom_eq_gains(self, gains_db: List[float], active_eq_preset_id: Optional[str] = None) -> None:
        self._data["custom_eq_gains"] = [
            max(-12.0, min(12.0, round(float(gains_db[i] if i < len(gains_db) else 0.0), 2)))
            for i in range(5)
        ]
        self._data["active_custom_eq_preset_id"] = active_eq_preset_id
        self._save()

    def load_active_custom_eq_preset_id(self) -> Optional[str]:
        return self._data.get("active_custom_eq_preset_id")

    def list_custom_eq_presets(self) -> List[CustomEqPreset]:
        custom: List[CustomEqPreset] = []
        for item in self._data.get("custom_eq_presets", []):
            try:
                gains = item["gains_db"]
                if len(gains) == 5:
                    custom.append(
                        CustomEqPreset(
                            id=str(item["id"]),
                            name=str(item["name"]),
                            gains_db=[max(-12.0, min(12.0, float(v))) for v in gains],
                            is_built_in=False,
                        )
                    )
            except Exception:
                continue
        return list(BUILTIN_CUSTOM_EQ_PRESETS) + custom

    def add_custom_eq_preset(self, name: str, gains_db: List[float]) -> CustomEqPreset:
        clean_gains = [
            max(-12.0, min(12.0, round(float(gains_db[i] if i < len(gains_db) else 0.0), 2)))
            for i in range(5)
        ]
        preset = CustomEqPreset(
            id=f"eq_custom_{uuid.uuid4().hex[:8]}",
            name=name.strip(),
            gains_db=clean_gains,
            is_built_in=False,
        )
        raw_list = list(self._data.get("custom_eq_presets", []))
        raw_list.append({"id": preset.id, "name": preset.name, "gains_db": preset.gains_db})
        self._data["custom_eq_presets"] = raw_list
        self._data["custom_eq_gains"] = clean_gains
        self._data["active_custom_eq_preset_id"] = preset.id
        self._save()
        return preset

    def delete_custom_eq_preset(self, preset_id: str) -> None:
        raw_list = [
            p for p in self._data.get("custom_eq_presets", []) if p.get("id") != preset_id
        ]
        self._data["custom_eq_presets"] = raw_list
        if self._data.get("active_custom_eq_preset_id") == preset_id:
            self._data["active_custom_eq_preset_id"] = None
        self._save()
