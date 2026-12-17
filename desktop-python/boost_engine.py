"""10-Band Frequency Boost DSP Engine with 10-Point Multipoint Threshold Curve,
Threshold Modes (Auto / Boost / Kick / Soft), Full-Auto Song Signature,
and Attack/Release Envelope Follower.
"""

from __future__ import annotations

import math
import threading
from dataclasses import dataclass
from typing import Dict, List, Optional, Tuple

import numpy as np

from models import (
    AutoBassProfile,
    BassEngineConfig,
    DEFAULT_CONTROL_FREQUENCIES_HZ,
    FrequencyControlPoint,
    MAX_DB,
    MAX_RELEASE_MS,
    MAX_THRESHOLD_DB,
    MIN_DB,
    MIN_THRESHOLD_DB,
    SPECTRUM_MAX_HZ,
    SPECTRUM_MIN_HZ,
    ThresholdMode,
)

DISPLAY_BIN_COUNT = 37  # 20 Hz .. 200 Hz in 5 Hz steps
# Compensates for Windows WASAPI post-volume loopback & 2048-pt Hanning FFT bin width
# vs Android Visualizer(0)'s full-scale 1024-pt FFT so Desktop hits as hard as Mobile.
BROADBAND_FFT_GAIN_DB = 17.0


@dataclass
class SpectrumBin:
    frequency_hz: float
    db: float
    normalized_level: float
    curve_boost_percent: float
    threshold_db: float
    is_triggering: bool


@dataclass
class EngineAnalysisFrame:
    target_level: int
    raw_target_level: float
    peak_db: float
    effective_threshold_db: float
    effective_threshold_points: List[FrequencyControlPoint]
    active_threshold_mode_label: Optional[str]
    effective_attack_ms: float
    effective_release_ms: float
    effective_control_points: List[FrequencyControlPoint]
    detected_signature_label: Optional[str]
    dominant_frequency_hz: float
    display_spectrum: List[SpectrumBin]


class _MultipointThresholdController:
    """Computes the 10-point multipoint threshold curve for Boost, Kick, Soft, and Auto modes.

    - BOOST: Low threshold across sub-bass/bass (20–70 Hz), high gate on upper bands (85–165 Hz)
      so only real bass is amplified strongly.
    - KICK: Finds the single strongest bass/kick frequency in the current song and notches ONLY
      that frequency's threshold down while raising all other 9 bands so only that kick pokes through.
    - SOFT: Selective, gentle threshold with capped Crusher output (~42%) and silky envelope for
      calm, acoustic, or non-bass-heavy songs.
    - AUTO: Automatically switches between BOOST, KICK, and SOFT based on the song's live bass
      energy, punchiness, and spectral concentration (with hysteresis & instant song-change reset).
    """

    WINDOW_CAPACITY = 160
    SILENCE_GATE_DB = -52.0
    TRACK_CHANGE_SILENCE_MS = 500.0
    MIN_AUTO_THRESHOLD_DB = -52.0
    MAX_AUTO_THRESHOLD_DB = -1.0
    DEFAULT_INITIAL_DB = -34.0

    # Upper-band gate offsets for BOOST mode across [20, 28, 36, 45, 55, 70, 85, 105, 130, 165 Hz]
    _BOOST_BAND_OFFSETS = np.array(
        [-2.0, -2.0, -1.5, -1.0, 0.0, 2.5, 7.0, 12.0, 16.0, 20.0], dtype=np.float32
    )

    def __init__(self, band_count: int) -> None:
        self._n = band_count
        self._buf = np.zeros((self.WINDOW_CAPACITY, band_count), dtype=np.float32)
        self._count = 0
        self._write_idx = 0
        self._silence_start_ms = -1.0
        self._smoothed_dbs = np.full(band_count, self.DEFAULT_INITIAL_DB, dtype=np.float32)
        self._last_update_ms = -1.0

        # Hysteresis state for AUTO switching between BOOST / KICK / SOFT / FPM
        self._auto_resolved_mode: ThresholdMode = ThresholdMode.BOOST
        self._candidate_mode: ThresholdMode = ThresholdMode.BOOST
        self._candidate_frames: int = 0
        self._last_picked_freqs_hz: List[int] = []

    def reset(self) -> None:
        self._count = 0
        self._write_idx = 0
        self._silence_start_ms = -1.0
        self._smoothed_dbs.fill(self.DEFAULT_INITIAL_DB)
        self._last_update_ms = -1.0
        self._auto_resolved_mode = ThresholdMode.BOOST
        self._candidate_mode = ThresholdMode.BOOST
        self._candidate_frames = 0
        self._last_picked_freqs_hz = []

    @property
    def picked_frequencies_hz(self) -> List[int]:
        return list(self._last_picked_freqs_hz)

    def update(
        self,
        band_dbs: np.ndarray,
        peak_bass_db: float,
        requested_mode: ThresholdMode,
        sensitivity: float,
        timestamp_ms: float,
    ) -> Tuple[np.ndarray, ThresholdMode, float, bool]:
        """Returns (10-band threshold_dbs, resolved_mode, output_scale, did_song_reset)."""
        if peak_bass_db <= self.SILENCE_GATE_DB:
            reset_triggered = False
            if self._silence_start_ms < 0:
                self._silence_start_ms = timestamp_ms
            elif (timestamp_ms - self._silence_start_ms) >= self.TRACK_CHANGE_SILENCE_MS and self._count > 0:
                self._count = 0
                self._write_idx = 0
                self._candidate_frames = 0
                reset_triggered = True
            self._last_update_ms = timestamp_ms
            resolved = self._auto_resolved_mode if requested_mode == ThresholdMode.AUTO else requested_mode
            scale = 0.42 if resolved == ThresholdMode.SOFT else 1.0
            return self._smoothed_dbs.copy(), resolved, scale, reset_triggered

        self._silence_start_ms = -1.0
        self._buf[self._write_idx] = band_dbs
        self._write_idx = (self._write_idx + 1) % self.WINDOW_CAPACITY
        if self._count < self.WINDOW_CAPACITY:
            self._count += 1

        active = self._buf[: self._count]  # shape: (count, 10)
        floor_dbs = np.percentile(active, 25, axis=0)
        p70_dbs = np.percentile(active, 70, axis=0)
        peak_dbs = np.percentile(active, 92, axis=0)
        spans = np.maximum(3.0, peak_dbs - floor_dbs)

        # Determine resolved mode (BOOST / KICK / SOFT)
        if requested_mode == ThresholdMode.AUTO:
            resolved = self._classify_song_mode(floor_dbs, peak_dbs, spans)
        else:
            resolved = requested_mode

        sens = max(0.0, min(1.0, sensitivity))
        sens_bias_db = (sens - 0.45) * 14.0  # user sensitivity slider nudges curve cleanly

        if resolved == ThresholdMode.BOOST:
            # Amplify bass (20–70 Hz), gate out upper bass/mids (85–165 Hz)
            base_frac = 0.14 + sens * 0.45
            targets = floor_dbs + base_frac * spans + self._BOOST_BAND_OFFSETS
            output_scale = 1.0

        elif resolved == ThresholdMode.KICK:
            # Find the single strongest bass/kick band (focusing on 28–105 Hz, indices 1..7)
            # weighted by both peak loudness and transient punch (span)
            kick_scores = peak_dbs.copy()
            kick_scores[0] -= 3.0
            kick_scores[8:] -= 12.0  # avoid locking onto vocal/snare fundamentals at 130-165 Hz
            kick_scores += spans * 0.45
            dom_idx = int(np.argmax(kick_scores))

            # Raise ALL other bands high above their peaks so ONLY the dominant kick frequency pokes out
            targets = np.minimum(-1.0, peak_dbs + 8.0)
            # Carve a sharp notch at the dominant kick frequency so its kicks break cleanly above threshold
            kick_thr = p70_dbs[dom_idx] - 2.5 + sens_bias_db * 0.6
            targets[dom_idx] = kick_thr
            # Gently slope immediate neighbors slightly above their peaks so the notch is narrow & surgical
            if dom_idx - 1 >= 0:
                targets[dom_idx - 1] = min(-1.0, peak_dbs[dom_idx - 1] + 3.5 + max(0.0, sens_bias_db * 0.4))
            if dom_idx + 1 < self._n:
                targets[dom_idx + 1] = min(-1.0, peak_dbs[dom_idx + 1] + 3.5 + max(0.0, sens_bias_db * 0.4))
            output_scale = 1.0

        elif resolved == ThresholdMode.FPM:
            # Frequency Picking Mode (FPM): automatically pick 2-3 standout bass frequencies
            # (20..105 Hz) by peak energy, dynamic punch, and local prominence, and cut all other bands.
            scores = peak_dbs.copy() + spans * 0.40
            for b in range(self._n):
                left_pk = peak_dbs[b - 1] if b > 0 else -999.0
                right_pk = peak_dbs[b + 1] if b < self._n - 1 else -999.0
                if peak_dbs[b] >= left_pk and peak_dbs[b] >= right_pk:
                    scores[b] += 2.0
            scores[0] -= 1.5
            if self._n > 8:
                scores[8] -= 9.0
            if self._n > 9:
                scores[9:] -= 14.0

            bass_limit = min(8, self._n)
            primary_idx = int(np.argmax(scores[:bass_limit]))
            picked = [primary_idx]
            primary_peak = float(peak_dbs[primary_idx])

            # Pick up to 2 additional distinct non-adjacent bass bands within 9 dB of primary
            while len(picked) < 3:
                best_idx = -1
                best_score = -1e9
                for b in range(bass_limit):
                    if b in picked:
                        continue
                    if any(abs(b - p) <= 1 for p in picked):
                        continue
                    if peak_dbs[b] >= primary_peak - 9.0 and peak_dbs[b] > -36.0:
                        if scores[b] > best_score:
                            best_score = float(scores[b])
                            best_idx = b
                if best_idx < 0:
                    break
                picked.append(best_idx)

            # Ensure at least 2 picked bands if a strong secondary band exists
            if len(picked) < 2:
                best_idx = -1
                best_score = -1e9
                for b in range(bass_limit):
                    if b in picked:
                        continue
                    if peak_dbs[b] >= primary_peak - 11.0 and peak_dbs[b] > -36.0:
                        if scores[b] > best_score:
                            best_score = float(scores[b])
                            best_idx = b
                if best_idx >= 0:
                    picked.append(best_idx)

            picked.sort()
            targets = np.minimum(-1.0, peak_dbs + 8.5)
            for b in picked:
                offset = -2.2 if b == primary_idx else -1.2
                targets[b] = p70_dbs[b] + offset + sens_bias_db * 0.65

            self._last_picked_freqs_hz = [
                int(round(DEFAULT_CONTROL_FREQUENCIES_HZ[b]))
                for b in picked
                if b < len(DEFAULT_CONTROL_FREQUENCIES_HZ)
            ]
            output_scale = 1.0

        else:  # ThresholdMode.SOFT
            # Selective threshold for calm/non-bass-heavy songs + gentle capped Crusher bass
            base_frac = 0.44 + sens * 0.36
            targets = floor_dbs + base_frac * spans + np.array(
                [1.0, 0.5, 0.0, 0.0, 1.5, 3.5, 6.0, 10.0, 14.0, 18.0], dtype=np.float32
            )
            output_scale = 0.42

        targets = np.clip(targets, self.MIN_AUTO_THRESHOLD_DB, self.MAX_AUTO_THRESHOLD_DB)

        if self._last_update_ms < 0 or self._count <= 6:
            self._smoothed_dbs[:] = targets
        else:
            dt_ms = max(1.0, min(500.0, timestamp_ms - self._last_update_ms))
            tau_ms = 260.0 if self._count < 35 else 1100.0
            alpha = 1.0 - math.exp(-dt_ms / tau_ms)
            self._smoothed_dbs += alpha * (targets - self._smoothed_dbs)
        self._last_update_ms = timestamp_ms
        self._smoothed_dbs = np.clip(
            self._smoothed_dbs, self.MIN_AUTO_THRESHOLD_DB, self.MAX_AUTO_THRESHOLD_DB
        )
        return self._smoothed_dbs.copy(), resolved, output_scale, False

    def _classify_song_mode(
        self,
        floor_dbs: np.ndarray,
        peak_dbs: np.ndarray,
        spans: np.ndarray,
    ) -> ThresholdMode:
        """Automatically picks SOFT, KICK, or BOOST from the song's live bass signature."""
        bass_peaks = peak_dbs[:7]   # 20..85 Hz
        bass_spans = spans[:7]
        max_bass_peak = float(np.max(bass_peaks))
        median_bass_peak = float(np.median(bass_peaks))
        peak_concentration = max_bass_peak - median_bass_peak  # high = 1 dominant kick frequency
        max_span = float(np.max(bass_spans))
        mean_bass_floor = float(np.mean(floor_dbs[:6]))

        # 1. Calm / acoustic / non-bass-heavy song -> SOFT
        if max_bass_peak < -18.0 or (mean_bass_floor < -38.0 and max_bass_peak < -13.0):
            candidate = ThresholdMode.SOFT
        # 2. Dominant single kick frequency with punchy transients -> KICK
        elif peak_concentration >= 5.5 and max_span >= 10.0:
            candidate = ThresholdMode.KICK
        # 3. Multiple distinct standout bass peaks -> FPM (Frequency Picking Mode)
        elif peak_concentration >= 3.5 and max_span >= 8.0:
            candidate = ThresholdMode.FPM
        # 4. Full-bodied / sub-bass heavy song -> BOOST
        else:
            candidate = ThresholdMode.BOOST

        if candidate == self._candidate_mode:
            self._candidate_frames += 1
        else:
            self._candidate_mode = candidate
            self._candidate_frames = 1

        # Fast lock during first 1.5s of a new song, smooth ~2s hysteresis afterwards
        required_frames = 10 if self._count < 35 else 40
        if self._candidate_frames >= required_frames:
            self._auto_resolved_mode = self._candidate_mode

        return self._auto_resolved_mode

    def recent_dynamic_span_db(self) -> float:
        if self._count < 4:
            return 8.0
        active = self._buf[: self._count]
        peaks = np.max(active, axis=1)
        return max(1.0, float(np.percentile(peaks, 92) - np.percentile(peaks, 25)))


_PROFILE_WEIGHTS: Dict[AutoBassProfile, List[float]] = {
    AutoBassProfile.BALANCED: [0.95, 0.96, 0.95, 0.90, 0.84, 0.72, 0.58, 0.42, 0.25, 0.12],
    AutoBassProfile.ONLY_SUBBASS: [1.00, 1.00, 0.96, 0.85, 0.30, 0.08, 0.00, 0.00, 0.00, 0.00],
    AutoBassProfile.DEEP_BASS: [1.00, 1.00, 0.98, 0.90, 0.72, 0.48, 0.28, 0.14, 0.04, 0.00],
    AutoBassProfile.KICK_BASS: [0.50, 0.68, 0.86, 0.96, 1.00, 0.92, 0.76, 0.42, 0.18, 0.06],
    AutoBassProfile.KICK_PUNCH: [0.38, 0.58, 0.80, 0.95, 1.00, 0.96, 0.82, 0.45, 0.18, 0.05],
    AutoBassProfile.MID_BASS: [0.18, 0.28, 0.44, 0.62, 0.80, 0.96, 1.00, 0.92, 0.68, 0.38],
    AutoBassProfile.WARM: [0.82, 0.88, 0.92, 0.92, 0.88, 0.82, 0.74, 0.60, 0.42, 0.22],
}

_PROFILE_ENVELOPE_BIAS: Dict[AutoBassProfile, Tuple[float, float]] = {
    AutoBassProfile.BALANCED: (0.0, 0.0),
    AutoBassProfile.ONLY_SUBBASS: (4.0, 40.0),
    AutoBassProfile.DEEP_BASS: (6.0, 65.0),
    AutoBassProfile.KICK_BASS: (-6.0, -45.0),
    AutoBassProfile.KICK_PUNCH: (-12.0, -85.0),
    AutoBassProfile.MID_BASS: (-4.0, -25.0),
    AutoBassProfile.WARM: (14.0, 95.0),
}

_DEFAULT_BASE_BOOST = [88.0, 88.0, 85.0, 80.0, 72.0, 58.0, 44.0, 28.0, 16.0, 8.0]


class _FullAutoSignatureAdapter:
    SILENCE_GATE_DB = -52.0
    CALIBRATION_FRAMES = 14
    SHIFT_DETECT_FRAMES = 22
    SHIFT_THRESHOLD_NORM = 0.28

    def __init__(self) -> None:
        self._n = len(DEFAULT_CONTROL_FREQUENCIES_HZ)
        self._song_ema = np.zeros(self._n, dtype=np.float32)
        self._fast_ema = np.zeros(self._n, dtype=np.float32)
        self._boosts = np.array(_DEFAULT_BASE_BOOST, dtype=np.float32)
        self._attack_ms = 22.0
        self._release_ms = 180.0
        self._active_frames = 0
        self._shift_frames = 0
        self._last_ms = -1.0
        self._auto_resolved_profile = AutoBassProfile.BALANCED
        self._candidate_profile = AutoBassProfile.BALANCED
        self._candidate_frames = 0

    def reset(self) -> None:
        self._song_ema.fill(0.0)
        self._fast_ema.fill(0.0)
        self._boosts = np.array(_DEFAULT_BASE_BOOST, dtype=np.float32)
        self._attack_ms = 22.0
        self._release_ms = 180.0
        self._active_frames = 0
        self._shift_frames = 0
        self._last_ms = -1.0
        self._auto_resolved_profile = AutoBassProfile.BALANCED
        self._candidate_profile = AutoBassProfile.BALANCED
        self._candidate_frames = 0

    def _classify_best_profile(self, peak_bass_db: float, punchiness: float) -> AutoBassProfile:
        e = self._song_ema
        # 10 bands: 0=20, 1=28, 2=36, 3=45, 4=55, 5=70, 6=85, 7=105, 8=130, 9=165 Hz
        sub_energy = float(np.mean(e[0:3]))          # 20..36 Hz
        low_bass_energy = float(np.mean(e[2:5]))     # 36..55 Hz
        kick_energy = float(np.mean(e[4:7]))         # 55..85 Hz
        mid_bass_energy = float(np.mean(e[6:10]))    # 85..165 Hz
        low_sum = float(np.mean(e[0:4]))             # 20..45 Hz
        upper_sum = float(np.mean(e[6:10]))          # 85..165 Hz

        max_band_energy = float(np.max(e))
        if punchiness < 0.28 and (peak_bass_db < -14.0 or max_band_energy < 0.45):
            candidate = AutoBassProfile.WARM
        elif sub_energy > kick_energy * 1.15 and sub_energy > mid_bass_energy * 1.35 and low_sum > upper_sum * 1.55:
            candidate = AutoBassProfile.ONLY_SUBBASS
        elif low_bass_energy > mid_bass_energy * 1.25 and sub_energy >= kick_energy * 0.90 and punchiness < 0.65:
            candidate = AutoBassProfile.DEEP_BASS
        elif kick_energy >= sub_energy * 0.88 and kick_energy >= mid_bass_energy * 1.05 and punchiness >= 0.55:
            candidate = AutoBassProfile.KICK_PUNCH
        elif kick_energy >= sub_energy * 0.92 and kick_energy >= mid_bass_energy * 1.05:
            candidate = AutoBassProfile.KICK_BASS
        elif mid_bass_energy > sub_energy * 1.20 and mid_bass_energy > kick_energy * 1.02:
            candidate = AutoBassProfile.MID_BASS
        else:
            candidate = AutoBassProfile.BALANCED

        if candidate == self._candidate_profile:
            self._candidate_frames += 1
        else:
            self._candidate_profile = candidate
            self._candidate_frames = 1

        required_frames = 10 if self._active_frames < 35 else 45
        if self._candidate_frames >= required_frames:
            self._auto_resolved_profile = self._candidate_profile
        return self._auto_resolved_profile

    def update(
        self,
        band_dbs: np.ndarray,
        peak_bass_db: float,
        dynamic_span_db: float,
        profile: AutoBassProfile,
        timestamp_ms: float,
    ) -> Tuple[List[FrequencyControlPoint], float, float, str]:
        if peak_bass_db <= self.SILENCE_GATE_DB:
            self._last_ms = timestamp_ms
            return self._snapshot(profile)

        dt_ms = 40.0 if self._last_ms < 0 else max(1.0, min(400.0, timestamp_ms - self._last_ms))
        self._last_ms = timestamp_ms

        norm = np.clip((band_dbs - MIN_DB) / (MAX_DB - MIN_DB), 0.0, 1.0)

        if self._active_frames == 0:
            self._song_ema[:] = norm
            self._fast_ema[:] = norm
        else:
            fast_alpha = 1.0 - math.exp(-dt_ms / 400.0)
            song_tau = 550.0 if self._active_frames < 50 else 3500.0
            song_alpha = 1.0 - math.exp(-dt_ms / song_tau)

            self._fast_ema += fast_alpha * (norm - self._fast_ema)
            mean_diff = float(np.mean(np.abs(self._fast_ema - self._song_ema)))

            if self._active_frames > 60 and mean_diff > self.SHIFT_THRESHOLD_NORM:
                self._shift_frames += 1
                if self._shift_frames >= self.SHIFT_DETECT_FRAMES:
                    self.reset()
                    self._song_ema[:] = norm
                    self._fast_ema[:] = norm
                    self._active_frames = 1
                    return self._snapshot(profile)
            else:
                self._shift_frames = max(0, self._shift_frames - 1)

            self._song_ema += song_alpha * (norm - self._song_ema)

        self._active_frames += 1

        punchiness = max(0.0, min(1.0, (dynamic_span_db - 6.0) / 14.0))
        resolved_profile = (
            self._classify_best_profile(peak_bass_db, punchiness)
            if profile == AutoBassProfile.AUTO
            else profile
        )

        weights = np.array(_PROFILE_WEIGHTS[resolved_profile], dtype=np.float32)
        max_band = max(0.08, float(np.max(self._song_ema)))
        rel = np.clip(self._song_ema / max_band, 0.0, 1.0)
        target_boosts = np.clip((26.0 + rel * 74.0) * weights, 0.0, 100.0)

        atk_bias, rel_bias = _PROFILE_ENVELOPE_BIAS[resolved_profile]
        target_attack = max(8.0, min(65.0, 34.0 - punchiness * 20.0 + atk_bias))
        target_release = max(75.0, min(420.0, 255.0 - punchiness * 125.0 + rel_bias))

        adapt_tau = 400.0 if self._active_frames < 45 else 1800.0
        adapt_alpha = 1.0 - math.exp(-dt_ms / adapt_tau)
        self._boosts += adapt_alpha * (target_boosts - self._boosts)
        self._attack_ms += adapt_alpha * (target_attack - self._attack_ms)
        self._release_ms += adapt_alpha * (target_release - self._release_ms)

        if self._active_frames < self.CALIBRATION_FRAMES:
            label = f"Kalibriere ({profile.value})…"
        elif profile == AutoBassProfile.AUTO:
            label = f"Auto EQ → {resolved_profile.value}"
        else:
            label = profile.value

        pts = [
            FrequencyControlPoint(hz, float(np.clip(self._boosts[i], 0.0, 100.0)))
            for i, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ)
        ]
        return pts, self._attack_ms, self._release_ms, label

    def _snapshot(self, profile: AutoBassProfile) -> Tuple[List[FrequencyControlPoint], float, float, str]:
        if self._active_frames < self.CALIBRATION_FRAMES:
            label = f"Warte ({profile.value})…"
        elif profile == AutoBassProfile.AUTO:
            label = f"Auto EQ → {self._auto_resolved_profile.value} • Stille"
        else:
            label = f"{profile.value} • Stille"
        pts = [
            FrequencyControlPoint(hz, float(np.clip(self._boosts[i], 0.0, 100.0)))
            for i, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ)
        ]
        return pts, self._attack_ms, self._release_ms, label


class FrequencyBoostEngine:
    """Processes real-time mono float PCM frames into a smoothed 0..100 Crusher haptic level."""

    def __init__(self, initial_config: Optional[BassEngineConfig] = None) -> None:
        self._lock = threading.RLock()
        self._config = initial_config or BassEngineConfig()
        self._threshold_ctrl = _MultipointThresholdController(len(DEFAULT_CONTROL_FREQUENCIES_HZ))
        self._full_auto = _FullAutoSignatureAdapter()
        self._envelope = 0.0
        self._last_ts_ms = -1.0
        self._prev_bass_dbs: Optional[np.ndarray] = None
        self._flux_ema = 0.0
        self._stabilizer_peak_ema = 75.0
        self._aftershock_level = 0.0
        self._aftershock_ts_ms = -1.0
        self._sub_hold_ema = 0.0
        self._battery_percent: Optional[int] = None
        self._display_freqs = np.linspace(SPECTRUM_MIN_HZ, SPECTRUM_MAX_HZ, DISPLAY_BIN_COUNT, dtype=np.float32)
        self._control_freqs = np.array(DEFAULT_CONTROL_FREQUENCIES_HZ, dtype=np.float32)

    def update_config(self, config: BassEngineConfig) -> None:
        with self._lock:
            self._config = config

    def get_config(self) -> BassEngineConfig:
        with self._lock:
            return self._config

    def set_battery_percent(self, percent: Optional[int]) -> None:
        with self._lock:
            self._battery_percent = None if percent is None else max(0, min(100, int(percent)))

    def low_battery_scale_factor(self) -> float:
        cfg = self._config
        if not cfg.haptic_protection_enabled:
            return 1.0
        bat = self._battery_percent
        if bat is None or bat > 25:
            return 1.0
        frac = max(0.0, min(1.0, (max(5, min(25, bat)) - 5) / 20.0))
        return 0.55 + frac * 0.45

    def reset_envelope(self) -> None:
        with self._lock:
            self._envelope = 0.0
            self._last_ts_ms = -1.0
            self._prev_bass_dbs = None
            self._flux_ema = 0.0
            self._stabilizer_peak_ema = 75.0
            self._aftershock_level = 0.0
            self._aftershock_ts_ms = -1.0
            self._sub_hold_ema = 0.0
            self._threshold_ctrl.reset()
            self._full_auto.reset()

    def on_new_song_detected(self) -> None:
        with self._lock:
            self._threshold_ctrl.reset()
            self._full_auto.reset()

    def interpolate_boost_at(
        self,
        frequency_hz: float,
        control_points: Optional[List[FrequencyControlPoint]] = None,
    ) -> float:
        pts = control_points if control_points is not None else self._config.control_points
        if not pts or frequency_hz < SPECTRUM_MIN_HZ or frequency_hz > SPECTRUM_MAX_HZ:
            return 0.0
        if frequency_hz <= pts[0].frequency_hz:
            return max(0.0, min(100.0, pts[0].boost_percent))
        if frequency_hz >= pts[-1].frequency_hz:
            span = max(1.0, SPECTRUM_MAX_HZ - pts[-1].frequency_hz)
            frac = max(0.0, min(1.0, (SPECTRUM_MAX_HZ - frequency_hz) / span))
            return max(0.0, min(100.0, pts[-1].boost_percent * frac))
        for i in range(len(pts) - 1):
            left, right = pts[i], pts[i + 1]
            if left.frequency_hz <= frequency_hz <= right.frequency_hz:
                span = max(0.001, right.frequency_hz - left.frequency_hz)
                t = (frequency_hz - left.frequency_hz) / span
                return max(0.0, min(100.0, left.boost_percent + t * (right.boost_percent - left.boost_percent)))
        return 0.0

    def interpolate_threshold_at(
        self,
        frequency_hz: float,
        threshold_points: List[FrequencyControlPoint],
    ) -> float:
        if not threshold_points:
            return self._config.threshold_db
        if frequency_hz <= threshold_points[0].frequency_hz:
            return max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, threshold_points[0].boost_percent))
        if frequency_hz >= threshold_points[-1].frequency_hz:
            return max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, threshold_points[-1].boost_percent))
        for i in range(len(threshold_points) - 1):
            left, right = threshold_points[i], threshold_points[i + 1]
            if left.frequency_hz <= frequency_hz <= right.frequency_hz:
                span = max(0.001, right.frequency_hz - left.frequency_hz)
                t = (frequency_hz - left.frequency_hz) / span
                val = left.boost_percent + t * (right.boost_percent - left.boost_percent)
                return max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, val))
        return self._config.threshold_db

    def process_pcm(self, mono_samples: np.ndarray, sample_rate_hz: int, timestamp_ms: float) -> EngineAnalysisFrame:
        with self._lock:
            cfg = self._config
            n = len(mono_samples)
            if n < 64 or sample_rate_hz <= 0:
                return self._empty_frame(cfg)

            window = np.hanning(n).astype(np.float32)
            windowed = mono_samples.astype(np.float32) * window
            fft_mag = np.abs(np.fft.rfft(windowed)) * (2.0 / np.sum(window))
            freqs = np.fft.rfftfreq(n, d=1.0 / sample_rate_hz)

            dbs = np.clip(
                20.0 * np.log10(np.maximum(fft_mag, 1e-4)) + BROADBAND_FFT_GAIN_DB,
                MIN_DB,
                MAX_DB,
            )

            bin_dbs = np.interp(self._display_freqs, freqs, dbs)
            band_dbs = np.interp(self._control_freqs, freqs, dbs)
            peak_db = float(np.max(bin_dbs))

            # 1. Multipoint 10-band Threshold (Auto / Boost / Kick / Soft vs Manual)
            output_scale = 1.0
            resolved_thr_mode: Optional[ThresholdMode] = None
            thr_mode_label: Optional[str] = None

            if cfg.is_auto_threshold_active:
                auto_thr_arr, resolved_thr_mode, output_scale, song_reset = self._threshold_ctrl.update(
                    band_dbs=band_dbs,
                    peak_bass_db=peak_db,
                    requested_mode=cfg.threshold_mode,
                    sensitivity=cfg.auto_threshold_sensitivity,
                    timestamp_ms=timestamp_ms,
                )
                effective_threshold_points = [
                    FrequencyControlPoint(hz, float(auto_thr_arr[i]))
                    for i, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ)
                ]
                effective_threshold_avg = float(np.mean(auto_thr_arr))
                picked_hz = self._threshold_ctrl.picked_frequencies_hz
                if resolved_thr_mode == ThresholdMode.FPM and picked_hz:
                    resolved_lbl = f"FPM ({'/'.join(str(f) for f in picked_hz)} Hz)"
                else:
                    resolved_lbl = resolved_thr_mode.value
                thr_mode_label = (
                    f"AUTO → {resolved_lbl}"
                    if cfg.threshold_mode == ThresholdMode.AUTO
                    else resolved_lbl
                )
            else:
                song_reset = False
                effective_threshold_points = list(cfg.threshold_points)
                effective_threshold_avg = float(
                    np.mean([p.boost_percent for p in effective_threshold_points])
                )

            if song_reset:
                self._full_auto.reset()

            # 2. Curve + Envelope (User vs Full-Auto)
            if cfg.is_full_auto_active:
                effective_points, eff_attack, eff_release, sig_label = self._full_auto.update(
                    band_dbs=band_dbs,
                    peak_bass_db=peak_db,
                    dynamic_span_db=self._threshold_ctrl.recent_dynamic_span_db(),
                    profile=cfg.auto_profile,
                    timestamp_ms=timestamp_ms,
                )
            else:
                effective_points = cfg.control_points
                eff_attack = cfg.attack_ms
                eff_release = cfg.release_ms
                sig_label = None

            # Shape envelope gently for SOFT mode or snappily for KICK mode
            if resolved_thr_mode == ThresholdMode.SOFT:
                eff_attack = max(eff_attack, 46.0)
                eff_release = max(eff_release, 260.0)
            elif resolved_thr_mode == ThresholdMode.KICK:
                eff_attack = min(eff_attack, 14.0)
                eff_release = min(eff_release, 130.0)

            # Gaming Mode: ultra-fast explosion/gunshot transient impact (20-70 Hz)
            # with strict voice-chat/footstep gating above 100 Hz so dialogue never rumbles
            if cfg.gaming_mode:
                gaming_boosts = (98.0, 100.0, 96.0, 86.0, 68.0, 42.0, 18.0, 4.0, 0.0, 0.0)
                gaming_thr_offsets = (-2.0, -2.0, -1.5, -1.0, 0.0, 2.0, 6.0, 14.0, 22.0, 24.0)
                effective_points = [
                    FrequencyControlPoint(hz, gaming_boosts[i])
                    for i, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ)
                ]
                effective_threshold_points = [
                    FrequencyControlPoint(
                        p.frequency_hz,
                        max(-52.0, min(-1.0, p.boost_percent + gaming_thr_offsets[i])),
                    )
                    for i, p in enumerate(effective_threshold_points)
                ]
                effective_threshold_avg = float(
                    np.mean([p.boost_percent for p in effective_threshold_points])
                )
                eff_attack = 8.0
                eff_release = 110.0
                output_scale = 1.0
                sig_label = "Gaming Mode • Impact"
                thr_mode_label = "Gaming"

            # 3D Sound spatial bloom: subtly widens haptic release tail for out-of-head immersion
            if cfg.spatial_3d_enabled and not cfg.gaming_mode:
                eff_release = min(MAX_RELEASE_MS, eff_release * 1.22)

            dsp_scale = 1.15 if cfg.dsp_bass_boost else 1.0

            display_bins: List[SpectrumBin] = []
            max_weighted = 0.0
            weighted_sum = 0.0
            active_count = 0
            dominant_freq = 0.0

            for i in range(DISPLAY_BIN_COUNT):
                f_hz = float(self._display_freqs[i])
                db = float(bin_dbs[i])
                boost = self.interpolate_boost_at(f_hz, effective_points)
                bin_thr = self.interpolate_threshold_at(f_hz, effective_threshold_points)

                above = db > bin_thr and boost > 0.5
                if above:
                    # Punchy 10 dB headroom + 0.80 gamma curve matches Mobile Visualizer intensity
                    # even when Windows system/app volume is below 100%
                    headroom = min(10.0, max(3.0, MAX_DB - bin_thr))
                    excess = max(0.0, min(1.0, (db - bin_thr) / headroom))
                    excess = excess ** 0.80
                    weighted = excess * boost * output_scale
                    weighted_sum += weighted
                    active_count += 1
                    if weighted > max_weighted:
                        max_weighted = weighted
                        dominant_freq = f_hz

                norm = max(0.0, min(1.0, (db - MIN_DB) / (MAX_DB - MIN_DB)))
                display_bins.append(
                    SpectrumBin(
                        frequency_hz=f_hz,
                        db=db,
                        normalized_level=norm,
                        curve_boost_percent=boost,
                        threshold_db=bin_thr,
                        is_triggering=above,
                    )
                )

            mean_active = (weighted_sum / active_count) if active_count > 0 else 0.0
            raw_target = max(0.0, min(100.0, (max_weighted * 0.85 + mean_active * 0.15) * dsp_scale))

            # 3. Optional Smart Haptic DSP Enhancers
            # 3a. Positive bass spectral flux (20-105 Hz) for Onset/Drop Boost & Explosion Aftershock
            bass_slice = band_dbs[:8]
            pos_flux = 0.0
            if self._prev_bass_dbs is not None:
                diff = bass_slice - self._prev_bass_dbs
                pos_flux = float(np.mean(np.maximum(0.0, diff)))
            self._prev_bass_dbs = bass_slice.copy()
            self._flux_ema = self._flux_ema * 0.88 + pos_flux * 0.12

            if cfg.onset_drop_boost and raw_target > 5.0:
                # Sudden drop/kick transient above rolling flux baseline gets instant punch boost
                flux_spike = max(0.0, pos_flux - self._flux_ema * 1.15)
                sens_thr = max(0.5, min(3.5, cfg.onset_sensitivity))
                max_boost = max(5.0, min(35.0, cfg.onset_boost_strength))
                if flux_spike > sens_thr:
                    raw_target = min(100.0, raw_target + min(max_boost, (flux_spike - sens_thr * 0.5) * 3.6))
                elif pos_flux < 0.6 and raw_target < 65.0:
                    # Slightly restrain flat sustained build-up so the real drop hits harder
                    raw_target *= 0.90

            if cfg.haptic_stabilizer and raw_target > 6.0:
                # Track rolling active peak and normalize toward user target punch
                if raw_target > self._stabilizer_peak_ema:
                    self._stabilizer_peak_ema = self._stabilizer_peak_ema * 0.85 + raw_target * 0.15
                else:
                    self._stabilizer_peak_ema = self._stabilizer_peak_ema * 0.992 + raw_target * 0.008
                target_pct = max(60.0, min(100.0, cfg.stabilizer_target))
                max_gain = max(1.0, min(2.0, cfg.stabilizer_max_gain))
                stab_gain = max(0.70, min(max_gain, target_pct / max(30.0, self._stabilizer_peak_ema)))
                raw_target = min(100.0, raw_target * stab_gain)

            if cfg.explosion_aftershock:
                # Huge sub-bass (20-55 Hz) impact triggers a user-tunable decaying aftershock tail
                sub_peak_db = float(np.max(band_dbs[:5]))
                trig_thr = max(55.0, min(90.0, cfg.aftershock_threshold))
                decay_ms = max(150.0, min(900.0, cfg.aftershock_decay_ms))
                if raw_target >= trig_thr and sub_peak_db > -14.0 and pos_flux >= 2.0:
                    self._aftershock_level = max(self._aftershock_level, min(94.0, raw_target * 0.92))
                    self._aftershock_ts_ms = timestamp_ms
                elif self._aftershock_level > 1.0 and self._aftershock_ts_ms >= 0.0:
                    dt_after = max(1.0, min(250.0, timestamp_ms - self._aftershock_ts_ms))
                    self._aftershock_ts_ms = timestamp_ms
                    self._aftershock_level *= math.exp(-dt_after / decay_ms)
                    if self._aftershock_level < 2.0:
                        self._aftershock_level = 0.0
                raw_target = max(raw_target, self._aftershock_level)

            # 4. Haptic Safety Limiter (20-45 Hz sustained clipping protection) & Low-Battery Scaling
            if cfg.haptic_protection_enabled:
                sub_20_45_peak = float(np.max(band_dbs[:4]))  # 20, 28, 36, 45 Hz
                sub_norm = max(0.0, min(1.0, (sub_20_45_peak + 40.0) / 40.0))
                self._sub_hold_ema = self._sub_hold_ema * 0.90 + sub_norm * 0.10
                if raw_target > 72.0 and self._sub_hold_ema > 0.65:
                    raw_target = min(86.0, 72.0 + (raw_target - 72.0) * 0.42)
                bat_scale = self.low_battery_scale_factor()
                if bat_scale < 0.999:
                    raw_target = max(0.0, min(100.0, raw_target * bat_scale))

            smoothed = self._apply_envelope(raw_target, timestamp_ms, eff_attack, eff_release)
            return EngineAnalysisFrame(
                target_level=max(0, min(100, int(round(smoothed)))),
                raw_target_level=raw_target,
                peak_db=peak_db,
                effective_threshold_db=effective_threshold_avg,
                effective_threshold_points=effective_threshold_points,
                active_threshold_mode_label=thr_mode_label,
                effective_attack_ms=eff_attack,
                effective_release_ms=eff_release,
                effective_control_points=effective_points,
                detected_signature_label=sig_label,
                dominant_frequency_hz=dominant_freq,
                display_spectrum=display_bins,
            )

    def _apply_envelope(self, raw_target: float, timestamp_ms: float, attack_ms: float, release_ms: float) -> float:
        if self._last_ts_ms < 0:
            self._last_ts_ms = timestamp_ms
            self._envelope = raw_target
            return self._envelope

        dt_ms = max(1.0, min(250.0, timestamp_ms - self._last_ts_ms))
        self._last_ts_ms = timestamp_ms
        # Keep attack snappy (8 ms floor) so short kicks & gunshots reach full 90-100% impact
        # while still smoothing out instantaneous 0->100 step clicks.
        eff_tau = max(8.0, attack_ms) if raw_target > self._envelope else max(20.0, release_ms)
        alpha = 1.0 - math.exp(-dt_ms / eff_tau)
        next_val = self._envelope + alpha * (raw_target - self._envelope)
        max_step = max(45.0, dt_ms * 2.2)
        delta = next_val - self._envelope
        if delta > max_step:
            next_val = self._envelope + max_step
        elif delta < -max_step:
            next_val = self._envelope - max_step
        self._envelope = next_val
        if raw_target == 0.0 and self._envelope < 0.75:
            self._envelope = 0.0
        self._envelope = max(0.0, min(100.0, self._envelope))
        return self._envelope

    def _empty_frame(self, cfg: BassEngineConfig) -> EngineAnalysisFrame:
        bins = [
            SpectrumBin(
                frequency_hz=float(f),
                db=MIN_DB,
                normalized_level=0.0,
                curve_boost_percent=self.interpolate_boost_at(float(f), cfg.control_points),
                threshold_db=self.interpolate_threshold_at(float(f), cfg.threshold_points),
                is_triggering=False,
            )
            for f in self._display_freqs
        ]
        return EngineAnalysisFrame(
            target_level=0,
            raw_target_level=0.0,
            peak_db=MIN_DB,
            effective_threshold_db=cfg.threshold_db,
            effective_threshold_points=list(cfg.threshold_points),
            active_threshold_mode_label=cfg.threshold_mode.value if cfg.is_auto_threshold_active else None,
            effective_attack_ms=cfg.attack_ms,
            effective_release_ms=cfg.release_ms,
            effective_control_points=cfg.control_points,
            detected_signature_label="Warte auf Song…" if cfg.is_full_auto_active else None,
            dominant_frequency_hz=0.0,
            display_spectrum=bins,
        )
