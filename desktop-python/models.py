"""Data models, 10-band EQ presets, and JSON persistence for Crusher Bass Control Desktop."""

from __future__ import annotations

import base64
import json
import math
import uuid
from dataclasses import asdict, dataclass, field
from enum import Enum
from pathlib import Path
from typing import Dict, List, Optional, Tuple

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


class MediaContextCategory(str, Enum):
    MUSIC = "Music"
    VIDEO = "Video / Cinema"
    VOICE = "Voice / Calls"


BASS_OFF_PRESET_ID = "__BASS_OFF__"
PRESET_SHARE_PREFIX = "CRUSHER1:"
PRESET_PACK_SHARE_PREFIX = "CRUSHER_PACK1:"
PRESET_SCHEMA_VERSION = 1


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
    haptic_protection_enabled: bool = False
    auto_context_enabled: bool = False
    context_preset_map: Dict[str, str] = field(default_factory=dict)
    game_telemetry_enabled: bool = False
    start_at_launch: bool = False
    start_minimized: bool = False
    minimize_to_tray_on_close: bool = True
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
            "haptic_protection_enabled": self.haptic_protection_enabled,
            "auto_context_enabled": self.auto_context_enabled,
            "context_preset_map": dict(self.context_preset_map),
            "game_telemetry_enabled": self.game_telemetry_enabled,
            "start_at_launch": self.start_at_launch,
            "start_minimized": self.start_minimized,
            "minimize_to_tray_on_close": self.minimize_to_tray_on_close,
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
            haptic_protection_enabled=bool(data.get("haptic_protection_enabled", False)),
            auto_context_enabled=bool(data.get("auto_context_enabled", False)),
            context_preset_map={
                str(k): str(v)
                for k, v in (data.get("context_preset_map") or {}).items()
            },
            game_telemetry_enabled=bool(data.get("game_telemetry_enabled", False)),
            start_at_launch=bool(data.get("start_at_launch", False)),
            start_minimized=bool(data.get("start_minimized", False)),
            minimize_to_tray_on_close=bool(data.get("minimize_to_tray_on_close", True)),
            threshold_db=base_thr,
            auto_threshold_sensitivity=float(data.get("auto_threshold_sensitivity", 0.45)),
            attack_ms=float(data.get("attack_ms", 25.0)),
            release_ms=float(data.get("release_ms", 180.0)),
        )


    def applying_preset_tuning(self, preset_cfg: "BassEngineConfig") -> "BassEngineConfig":
        """Applies only DSP tuning fields from preset_cfg, preserving all global user settings."""
        merged = BassEngineConfig.from_dict(self.to_dict())
        merged.control_points = [FrequencyControlPoint(p.frequency_hz, p.boost_percent) for p in preset_cfg.control_points]
        merged.threshold_points = [FrequencyControlPoint(p.frequency_hz, p.boost_percent) for p in preset_cfg.threshold_points]
        merged.control_mode = preset_cfg.control_mode
        merged.threshold_mode = preset_cfg.threshold_mode
        merged.auto_profile = preset_cfg.auto_profile
        merged.threshold_db = preset_cfg.threshold_db
        merged.auto_threshold_sensitivity = preset_cfg.auto_threshold_sensitivity
        merged.attack_ms = preset_cfg.attack_ms
        merged.release_ms = preset_cfg.release_ms
        return merged


@dataclass
class BassPreset:
    id: str
    name: str
    config: BassEngineConfig
    is_built_in: bool = False


def export_preset_payload(preset: BassPreset) -> dict:
    """Builds the cross-platform v1 preset JSON dict (compatible with Android PresetShareCodec)."""
    cfg = preset.config
    ctrl = sorted(cfg.control_points, key=lambda p: p.frequency_hz)
    thr = sorted(cfg.threshold_points, key=lambda p: p.frequency_hz)
    return {
        "schemaVersion": PRESET_SCHEMA_VERSION,
        "type": "crusher_preset",
        "name": preset.name.strip() or "Imported Preset",
        "controlPoints": [{"frequencyHz": float(p.frequency_hz), "boostPercent": float(p.boost_percent)} for p in ctrl],
        "thresholdPoints": [{"frequencyHz": float(p.frequency_hz), "boostPercent": float(p.boost_percent)} for p in thr],
        "thresholdDb": float(cfg.threshold_db),
        "attackMs": float(cfg.attack_ms),
        "releaseMs": float(cfg.release_ms),
        "controlMode": cfg.control_mode.name,
        "thresholdMode": cfg.threshold_mode.name,
        "autoProfile": cfg.auto_profile.name,
        "autoThresholdSensitivity": float(cfg.auto_threshold_sensitivity),
    }


def export_preset_json(preset: BassPreset) -> str:
    return json.dumps(export_preset_payload(preset), indent=2, ensure_ascii=False)


def export_preset_share_code(preset: BassPreset) -> str:
    compact = json.dumps(export_preset_payload(preset), separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    encoded = base64.urlsafe_b64encode(compact).decode("ascii").rstrip("=")
    return f"{PRESET_SHARE_PREFIX}{encoded}"


def export_presets_json(presets: List[BassPreset]) -> str:
    if not presets:
        raise ValueError("Select at least one preset to export")
    if len(presets) == 1:
        return export_preset_json(presets[0])
    pack = {
        "schemaVersion": PRESET_SCHEMA_VERSION,
        "type": "crusher_preset_pack",
        "presets": [export_preset_payload(p) for p in presets],
    }
    return json.dumps(pack, indent=2, ensure_ascii=False)


def export_presets_share_code(presets: List[BassPreset]) -> str:
    if not presets:
        raise ValueError("Select at least one preset to export")
    if len(presets) == 1:
        return export_preset_share_code(presets[0])
    pack = {
        "schemaVersion": PRESET_SCHEMA_VERSION,
        "type": "crusher_preset_pack",
        "presets": [export_preset_payload(p) for p in presets],
    }
    compact = json.dumps(pack, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    encoded = base64.urlsafe_b64encode(compact).decode("ascii").rstrip("=")
    return f"{PRESET_PACK_SHARE_PREFIX}{encoded}"


def _parse_single_preset_dict(data: object) -> Tuple[Optional[BassPreset], Optional[str]]:
    if not isinstance(data, dict):
        return None, "Preset JSON must be an object"
    if data.get("schemaVersion") != PRESET_SCHEMA_VERSION:
        return None, f"Unsupported schemaVersion: {data.get('schemaVersion')}"
    if data.get("type") != "crusher_preset":
        return None, f"Invalid preset type: {data.get('type')}"
    name = str(data.get("name", "")).strip()
    if not name or len(name) > 64:
        return None, "Preset name must be 1..64 characters"

    raw_ctrl = data.get("controlPoints")
    if not isinstance(raw_ctrl, list) or len(raw_ctrl) != len(DEFAULT_CONTROL_FREQUENCIES_HZ):
        return None, f"Expected {len(DEFAULT_CONTROL_FREQUENCIES_HZ)} controlPoints"

    def _finite(v: object, default: float) -> Optional[float]:
        try:
            f = float(v)  # type: ignore[arg-type]
            return None if (math.isnan(f) or math.isinf(f)) else f
        except Exception:
            return None

    clean_ctrl: List[FrequencyControlPoint] = []
    for idx, item in enumerate(raw_ctrl):
        if not isinstance(item, dict):
            return None, "Invalid controlPoint entry"
        boost = _finite(item.get("boostPercent", item.get("boost_percent")), 0.0)
        if boost is None:
            return None, "Invalid NaN/Inf boostPercent"
        clean_ctrl.append(FrequencyControlPoint(DEFAULT_CONTROL_FREQUENCIES_HZ[idx], max(0.0, min(100.0, boost))))

    thr_db = _finite(data.get("thresholdDb", -32.0), -32.0)
    atk_ms = _finite(data.get("attackMs", 25.0), 25.0)
    rel_ms = _finite(data.get("releaseMs", 180.0), 180.0)
    sens = _finite(data.get("autoThresholdSensitivity", 0.45), 0.45)
    if thr_db is None or atk_ms is None or rel_ms is None or sens is None:
        return None, "Invalid NaN/Inf threshold or envelope value"

    thr_db = max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, thr_db))
    raw_thr = data.get("thresholdPoints")
    if isinstance(raw_thr, list) and len(raw_thr) == len(DEFAULT_CONTROL_FREQUENCIES_HZ):
        clean_thr: List[FrequencyControlPoint] = []
        for idx, item in enumerate(raw_thr):
            val = _finite(item.get("boostPercent", item.get("boost_percent")) if isinstance(item, dict) else None, thr_db)
            if val is None:
                return None, "Invalid thresholdPoint value"
            clean_thr.append(
                FrequencyControlPoint(DEFAULT_CONTROL_FREQUENCIES_HZ[idx], max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, val)))
            )
    else:
        clean_thr = [FrequencyControlPoint(hz, thr_db) for hz in DEFAULT_CONTROL_FREQUENCIES_HZ]

    def _enum_by_name(enum_cls, raw_val, fallback):
        s = str(raw_val or "").strip().upper()
        for member in enum_cls:
            if member.name.upper() == s or str(member.value).upper() == s:
                return member
        return fallback

    cfg = BassEngineConfig(
        control_points=clean_ctrl,
        threshold_points=clean_thr,
        control_mode=_enum_by_name(BassControlMode, data.get("controlMode"), BassControlMode.AUTO_THRESHOLD),
        threshold_mode=_enum_by_name(ThresholdMode, data.get("thresholdMode"), ThresholdMode.AUTO),
        auto_profile=_enum_by_name(AutoBassProfile, data.get("autoProfile"), AutoBassProfile.AUTO),
        threshold_db=thr_db,
        auto_threshold_sensitivity=max(0.0, min(1.0, sens)),
        attack_ms=max(MIN_ATTACK_MS, min(MAX_ATTACK_MS, atk_ms)),
        release_ms=max(MIN_RELEASE_MS, min(MAX_RELEASE_MS, rel_ms)),
    )
    return BassPreset(id="imported_preview", name=name, config=cfg, is_built_in=False), None


def import_presets_from_string(raw_input: str) -> Tuple[Optional[List[BassPreset]], Optional[str]]:
    """Parses & validates single presets (CRUSHER1:/JSON) or multi-preset packs (CRUSHER_PACK1:/JSON)."""
    trimmed = (raw_input or "").strip()
    if not trimmed:
        return None, "Empty preset input"
    try:
        upper = trimmed.upper()
        if upper.startswith(PRESET_PACK_SHARE_PREFIX):
            b64 = trimmed[len(PRESET_PACK_SHARE_PREFIX):].strip()
            if not b64:
                return None, "Missing Base64 payload"
            padded = b64 + "=" * ((4 - len(b64) % 4) % 4)
            json_text = base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8")
        elif upper.startswith(PRESET_SHARE_PREFIX):
            b64 = trimmed[len(PRESET_SHARE_PREFIX):].strip()
            if not b64:
                return None, "Missing Base64 payload"
            padded = b64 + "=" * ((4 - len(b64) % 4) % 4)
            json_text = base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8")
        else:
            json_text = trimmed
        data = json.loads(json_text)
    except Exception as exc:
        return None, f"Invalid format: {exc}"

    if not isinstance(data, dict):
        return None, "Preset JSON must be an object"
    if data.get("type") == "crusher_preset_pack":
        if data.get("schemaVersion") != PRESET_SCHEMA_VERSION:
            return None, f"Unsupported schemaVersion: {data.get('schemaVersion')}"
        raw_list = data.get("presets")
        if not isinstance(raw_list, list) or not raw_list:
            return None, "Preset pack is empty"
        parsed: List[BassPreset] = []
        for item in raw_list:
            p, err = _parse_single_preset_dict(item)
            if err or p is None:
                return None, err or "Invalid preset in pack"
            parsed.append(p)
        return parsed, None

    single, err = _parse_single_preset_dict(data)
    if err or single is None:
        return None, err
    return [single], None


def import_preset_from_string(raw_input: str) -> Tuple[Optional[BassPreset], Optional[str]]:
    """Backwards-compatible single-preset importer."""
    presets, err = import_presets_from_string(raw_input)
    if err or not presets:
        return None, err
    return presets[0], None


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

    # ------------------------------------------------------------------
    # Visual Block-Based Plugin Rules (Cross-Platform JSON AST v1)
    # ------------------------------------------------------------------

    def list_plugins(self) -> List["PluginRule"]:
        rules: List[PluginRule] = []
        for raw in self._data.get("plugins", []):
            try:
                rules.append(validate_plugin_rule(PluginRule.from_dict(raw)))
            except Exception:
                continue
        return rules

    def save_plugins(self, rules: List["PluginRule"]) -> None:
        cleaned = [validate_plugin_rule(r).to_dict() for r in rules]
        self._data["plugins"] = cleaned
        self._save()

    def load_voice_control_enabled(self) -> bool:
        return bool(self._data.get("voice_control_enabled", False))

    def save_voice_control_enabled(self, enabled: bool) -> None:
        self._data["voice_control_enabled"] = bool(enabled)
        self._save()


# ---------------------------------------------------------------------------
# Cross-Platform Visual Block-Based Plugin Builder (Shared JSON AST v1)
# ---------------------------------------------------------------------------

PLUGIN_SHARE_PREFIX = "CRUSHER_PLUGIN1:"
PLUGIN_SCHEMA_VERSION = 1
PLUGIN_MAX_BLOCKS = 64
PLUGIN_MAX_DEPTH = 4
PLUGIN_MIN_DELAY_MS = 50
PLUGIN_MAX_DELAY_MS = 10_000

VALID_PLUGIN_TRIGGERS = {
    "VOICE_PHRASE",
    "BUTTON_SINGLE",
    "BUTTON_DOUBLE",
    "BUTTON_TRIPLE",
    "BUTTON_LONG",
    "WHEEL_UP",
    "WHEEL_DOWN",
    "ON_CONNECT",
    "BATTERY_BELOW",
}
VALID_PLUGIN_CONDITIONS = {
    "ACTIVE_PRESET_IS",
    "BASS_IS_ON",
    "BATTERY_BELOW",
    "MEDIA_CATEGORY_IS",
    "DEVICE_BATTERY_BELOW",
    "DEVICE_CHARGING",
    "FOREGROUND_APP_IS",
    "TIME_BETWEEN",
}
VALID_PLUGIN_BLOCK_TYPES = {
    "IF_ELSE",
    "WAIT_DELAY",
    "CYCLE_PRESETS",
    "APPLY_PRESET",
    "TOGGLE_BASS",
    "ADJUST_PARAMETER",
    "MEDIA_CONTROL",
    "LAUNCH_TARGET",
    "SHOW_NOTIFICATION",
    "AUDIO_FEEDBACK",
}
VALID_BASS_ACTIONS = {"TOGGLE", "ON", "OFF"}
VALID_MEDIA_ACTIONS = {"PLAY_PAUSE", "NEXT", "PREVIOUS", "VOLUME_UP", "VOLUME_DOWN"}
VALID_FEEDBACK_KINDS = {"CHIME", "TTS"}
VALID_PARAM_TARGETS = {
    "THRESHOLD_DB",
    "ATTACK_MS",
    "RELEASE_MS",
    *(f"BAND_{i}" for i in range(10)),
}


@dataclass
class PluginTrigger:
    kind: str = "VOICE_PHRASE"
    phrase: str = ""
    threshold_percent: int = 20

    def to_dict(self) -> dict:
        return {
            "kind": self.kind,
            "phrase": self.phrase,
            "thresholdPercent": int(self.threshold_percent),
        }

    @classmethod
    def from_dict(cls, data: dict) -> "PluginTrigger":
        if not isinstance(data, dict):
            raise ValueError("Plugin trigger must be an object")
        return cls(
            kind=str(data.get("kind", "VOICE_PHRASE")),
            phrase=str(data.get("phrase", "")),
            threshold_percent=int(data.get("thresholdPercent", 20)),
        )


@dataclass
class PluginBlock:
    id: str = ""
    type: str = "TOGGLE_BASS"
    condition_kind: str = "BASS_IS_ON"
    condition_value: str = ""
    condition_value_2: str = ""
    condition_int: int = 20
    then_blocks: List["PluginBlock"] = field(default_factory=list)
    else_blocks: List["PluginBlock"] = field(default_factory=list)
    delay_ms: int = 500
    preset_names: List[str] = field(default_factory=list)
    preset_name: str = ""
    bass_action: str = "TOGGLE"
    param_target: str = "THRESHOLD_DB"
    delta: float = 0.0
    media_action: str = "PLAY_PAUSE"
    target_uri: str = ""
    title: str = ""
    message: str = ""
    feedback_kind: str = "CHIME"

    def to_dict(self) -> dict:
        return {
            "id": self.id,
            "type": self.type,
            "conditionKind": self.condition_kind,
            "conditionValue": self.condition_value,
            "conditionValue2": self.condition_value_2,
            "conditionInt": int(self.condition_int),
            "thenBlocks": [b.to_dict() for b in self.then_blocks],
            "elseBlocks": [b.to_dict() for b in self.else_blocks],
            "delayMs": int(self.delay_ms),
            "presetNames": list(self.preset_names),
            "presetName": self.preset_name,
            "bassAction": self.bass_action,
            "paramTarget": self.param_target,
            "delta": round(float(self.delta), 3),
            "mediaAction": self.media_action,
            "targetUri": self.target_uri,
            "title": self.title,
            "message": self.message,
            "feedbackKind": self.feedback_kind,
        }

    @classmethod
    def from_dict(cls, data: dict) -> "PluginBlock":
        if not isinstance(data, dict):
            raise ValueError("Plugin block must be an object")
        if "type" not in data:
            raise ValueError("Plugin block missing required 'type' field")
        return cls(
            id=str(data.get("id", "")),
            type=str(data["type"]),
            condition_kind=str(data.get("conditionKind", "BASS_IS_ON")),
            condition_value=str(data.get("conditionValue", "")),
            condition_value_2=str(data.get("conditionValue2", "")),
            condition_int=int(data.get("conditionInt", 20)),
            then_blocks=[cls.from_dict(b) for b in (data.get("thenBlocks") or [])],
            else_blocks=[cls.from_dict(b) for b in (data.get("elseBlocks") or [])],
            delay_ms=int(data.get("delayMs", 500)),
            preset_names=[str(x) for x in (data.get("presetNames") or [])],
            preset_name=str(data.get("presetName", "")),
            bass_action=str(data.get("bassAction", "TOGGLE")),
            param_target=str(data.get("paramTarget", "THRESHOLD_DB")),
            delta=float(data.get("delta", 0.0)),
            media_action=str(data.get("mediaAction", "PLAY_PAUSE")),
            target_uri=str(data.get("targetUri", "")),
            title=str(data.get("title", "")),
            message=str(data.get("message", "")),
            feedback_kind=str(data.get("feedbackKind", "CHIME")),
        )


@dataclass
class PluginRule:
    schema_version: int = PLUGIN_SCHEMA_VERSION
    type: str = "crusher_plugin"
    id: str = field(default_factory=lambda: f"plugin_{uuid.uuid4().hex[:8]}")
    name: str = "New Automation"
    enabled: bool = True
    trigger: PluginTrigger = field(default_factory=PluginTrigger)
    blocks: List[PluginBlock] = field(default_factory=list)

    def to_dict(self) -> dict:
        return {
            "schemaVersion": int(self.schema_version),
            "type": self.type,
            "id": self.id,
            "name": self.name,
            "enabled": bool(self.enabled),
            "trigger": self.trigger.to_dict(),
            "blocks": [b.to_dict() for b in self.blocks],
        }

    @classmethod
    def from_dict(cls, data: dict) -> "PluginRule":
        if not isinstance(data, dict):
            raise ValueError("Plugin JSON must be an object")
        for req in ("schemaVersion", "type", "trigger", "blocks"):
            if req not in data:
                raise ValueError(f"Missing required plugin field: {req}")
        if not isinstance(data["blocks"], list):
            raise ValueError("Plugin 'blocks' must be a list")
        return cls(
            schema_version=int(data["schemaVersion"]),
            type=str(data["type"]),
            id=str(data.get("id") or f"plugin_{uuid.uuid4().hex[:8]}"),
            name=str(data.get("name", "")),
            enabled=bool(data.get("enabled", True)),
            trigger=PluginTrigger.from_dict(data["trigger"]),
            blocks=[PluginBlock.from_dict(b) for b in data["blocks"]],
        )


def _validate_blocks(blocks: List[PluginBlock], depth: int, counter: List[int]) -> List[PluginBlock]:
    if depth > PLUGIN_MAX_DEPTH:
        raise ValueError(f"Plugin nesting exceeds max depth ({PLUGIN_MAX_DEPTH})")
    out: List[PluginBlock] = []
    for blk in blocks:
        counter[0] += 1
        if counter[0] > PLUGIN_MAX_BLOCKS:
            raise ValueError(f"Plugin exceeds max block count ({PLUGIN_MAX_BLOCKS})")
        btype = str(blk.type).upper()
        if btype not in VALID_PLUGIN_BLOCK_TYPES:
            raise ValueError(f"Invalid plugin block type: {blk.type}")
        ckind = str(blk.condition_kind).upper()
        if ckind not in VALID_PLUGIN_CONDITIONS:
            raise ValueError(f"Invalid conditionKind: {blk.condition_kind}")
        bass_act = str(blk.bass_action).upper()
        if bass_act not in VALID_BASS_ACTIONS:
            raise ValueError(f"Invalid bassAction: {blk.bass_action}")
        media_act = str(blk.media_action).upper()
        if media_act not in VALID_MEDIA_ACTIONS:
            raise ValueError(f"Invalid mediaAction: {blk.media_action}")
        fb_kind = str(blk.feedback_kind).upper()
        if fb_kind not in VALID_FEEDBACK_KINDS:
            raise ValueError(f"Invalid feedbackKind: {blk.feedback_kind}")
        ptarget = str(blk.param_target).upper()
        if ptarget not in VALID_PARAM_TARGETS:
            raise ValueError(f"Invalid paramTarget: {blk.param_target}")
        if math.isnan(blk.delta) or math.isinf(blk.delta):
            raise ValueError("Block delta must be finite")
        then_b = _validate_blocks(blk.then_blocks, depth + 1, counter) if btype == "IF_ELSE" else []
        else_b = _validate_blocks(blk.else_blocks, depth + 1, counter) if btype == "IF_ELSE" else []
        out.append(
            PluginBlock(
                id=(blk.id.strip() or f"blk_{uuid.uuid4().hex[:6]}"),
                type=btype,
                condition_kind=ckind,
                condition_value=blk.condition_value.strip(),
                condition_value_2=blk.condition_value_2.strip(),
                condition_int=max(1, min(100, int(blk.condition_int))),
                then_blocks=then_b,
                else_blocks=else_b,
                delay_ms=max(PLUGIN_MIN_DELAY_MS, min(PLUGIN_MAX_DELAY_MS, int(blk.delay_ms))),
                preset_names=[s.strip() for s in blk.preset_names if s.strip()][:12],
                preset_name=blk.preset_name.strip(),
                bass_action=bass_act,
                param_target=ptarget,
                delta=max(-1000.0, min(1000.0, float(blk.delta))),
                media_action=media_act,
                target_uri=blk.target_uri.strip(),
                title=blk.title.strip(),
                message=blk.message.strip(),
                feedback_kind=fb_kind,
            )
        )
    return out


def validate_plugin_rule(rule: PluginRule) -> PluginRule:
    if int(rule.schema_version) != PLUGIN_SCHEMA_VERSION:
        raise ValueError(f"Unsupported plugin schemaVersion: {rule.schema_version}")
    if rule.type != "crusher_plugin":
        raise ValueError(f"Invalid plugin type: {rule.type}")
    name = rule.name.strip()
    if not name or len(name) > 64:
        raise ValueError("Plugin name must be 1..64 characters")
    tkind = str(rule.trigger.kind).upper()
    if tkind not in VALID_PLUGIN_TRIGGERS:
        raise ValueError(f"Invalid trigger kind: {rule.trigger.kind}")
    phrase = rule.trigger.phrase.strip()[:64]
    if tkind == "VOICE_PHRASE" and not phrase:
        raise ValueError("Voice phrase trigger requires a non-empty phrase")
    clean_trigger = PluginTrigger(
        kind=tkind,
        phrase=phrase,
        threshold_percent=max(1, min(99, int(rule.trigger.threshold_percent))),
    )
    counter = [0]
    clean_blocks = _validate_blocks(rule.blocks, 0, counter)
    return PluginRule(
        schema_version=PLUGIN_SCHEMA_VERSION,
        type="crusher_plugin",
        id=(rule.id.strip() or f"plugin_{uuid.uuid4().hex[:8]}"),
        name=name,
        enabled=bool(rule.enabled),
        trigger=clean_trigger,
        blocks=clean_blocks,
    )


def export_plugin_json(rule: PluginRule) -> str:
    clean = validate_plugin_rule(rule)
    return json.dumps(clean.to_dict(), indent=2, ensure_ascii=False)


def export_plugin_share_code(rule: PluginRule) -> str:
    clean = validate_plugin_rule(rule)
    raw = json.dumps(clean.to_dict(), separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    encoded = base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")
    return f"{PLUGIN_SHARE_PREFIX}{encoded}"


def import_plugin_from_string(text: str) -> PluginRule:
    trimmed = (text or "").strip()
    if not trimmed:
        raise ValueError("Empty plugin input")
    if trimmed.upper().startswith(PLUGIN_SHARE_PREFIX):
        b64 = trimmed[len(PLUGIN_SHARE_PREFIX):].strip()
        if not b64:
            raise ValueError("Missing Base64 payload")
        padded = b64 + "=" * ((4 - len(b64) % 4) % 4)
        raw = base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8")
        data = json.loads(raw)
    else:
        data = json.loads(trimmed)
    return validate_plugin_rule(PluginRule.from_dict(data))
