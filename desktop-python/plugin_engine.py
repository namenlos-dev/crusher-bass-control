"""Safe, non-blocking runtime engine for Visual Block-Based Plugin Rules (Desktop)."""

from __future__ import annotations

import logging
import threading
import time
from dataclasses import dataclass
from typing import Callable, Dict, List, Optional

from models import (
    PLUGIN_MAX_DEPTH,
    PLUGIN_MAX_DELAY_MS,
    PLUGIN_MIN_DELAY_MS,
    PluginBlock,
    PluginRule,
    validate_plugin_rule,
)

logger = logging.getLogger(__name__)


@dataclass
class PluginRuntimeState:
    active_preset_name: Optional[str] = None
    is_bass_active: bool = True
    battery_percent: Optional[int] = None
    media_category: Optional[str] = None
    current_time: str = ""
    current_date: str = ""
    device_battery_percent: Optional[int] = None
    is_device_charging: bool = False
    foreground_app: Optional[str] = None


AVAILABLE_PLUGIN_VARIABLES = [
    "{time}",
    "{date}",
    "{device_battery}",
    "{device_charging}",
    "{foreground_app}",
    "{headset_battery}",
    "{active_preset}",
    "{bass_state}",
]


def _parse_minutes_of_day(hhmm: str) -> Optional[int]:
    parts = (hhmm or "").strip().split(":")
    if len(parts) != 2:
        return None
    try:
        h, m = int(parts[0]), int(parts[1])
    except ValueError:
        return None
    if not (0 <= h <= 23 and 0 <= m <= 59):
        return None
    return h * 60 + m


def is_time_between(current_hhmm: str, start_hhmm: str, end_hhmm: str) -> bool:
    import datetime

    now_str = current_hhmm or datetime.datetime.now().strftime("%H:%M")
    cur = _parse_minutes_of_day(now_str)
    start = _parse_minutes_of_day(start_hhmm)
    end = _parse_minutes_of_day(end_hhmm)
    if cur is None or start is None or end is None:
        return False
    if start <= end:
        return start <= cur <= end
    return cur >= start or cur <= end


def interpolate_variables(template: str, state: PluginRuntimeState) -> str:
    if not template or "{" not in template:
        return template
    import datetime

    now = datetime.datetime.now()
    replacements = {
        "{time}": state.current_time or now.strftime("%H:%M"),
        "{date}": state.current_date or now.strftime("%Y-%m-%d"),
        "{device_battery}": str(state.device_battery_percent) if state.device_battery_percent is not None else "unknown",
        "{device_charging}": "charging" if state.is_device_charging else "discharging",
        "{foreground_app}": state.foreground_app or "unknown",
        "{headset_battery}": str(state.battery_percent) if state.battery_percent is not None else "unknown",
        "{active_preset}": state.active_preset_name or "Custom",
        "{bass_state}": "ON" if state.is_bass_active else "OFF",
    }
    out = template
    for token, val in replacements.items():
        # Case-insensitive replacement
        low = out.lower()
        idx = low.find(token)
        while idx != -1:
            out = out[:idx] + val + out[idx + len(token):]
            low = out.lower()
            idx = low.find(token, idx + len(val))
    return out


@dataclass
class PluginExecutionResult:
    rule_id: str
    executed_steps: int
    stopped_by_step_limit: bool = False
    skipped_due_to_recursion: bool = False


class PluginActionHost:
    """Callback interface implemented by the desktop app (or unit-test mocks)."""

    def get_state(self) -> PluginRuntimeState:
        return PluginRuntimeState()

    def apply_preset_by_name(self, preset_name: str) -> None:
        pass

    def set_bass_state(self, action: str) -> None:
        pass

    def adjust_parameter(self, param_target: str, delta: float) -> None:
        pass

    def perform_media_control(self, media_action: str) -> None:
        pass

    def launch_target(self, target_uri: str) -> None:
        pass

    def show_notification(self, title: str, message: str) -> None:
        pass

    def play_audio_feedback(self, feedback_kind: str, message: str) -> None:
        pass


class PluginRuntimeEngine:
    """Executes compiled visual block plugin rules safely with recursion guards and step caps."""

    def __init__(
        self,
        host: PluginActionHost,
        max_steps_per_run: int = 48,
        sleep_fn: Callable[[float], None] = time.sleep,
    ) -> None:
        self.host = host
        self.max_steps_per_run = max_steps_per_run
        self._sleep_fn = sleep_fn
        self._lock = threading.Lock()
        self._active_rule_ids: set[str] = set()
        self._cycle_indices: Dict[str, int] = {}

    def match_voice_rules(self, rules: List[PluginRule], transcript: str) -> List[PluginRule]:
        norm = (transcript or "").strip().lower()
        if not norm:
            return []
        return [
            r
            for r in rules
            if r.enabled
            and r.trigger.kind == "VOICE_PHRASE"
            and r.trigger.phrase.strip()
            and r.trigger.phrase.strip().lower() in norm
        ]

    def match_event_rules(self, rules: List[PluginRule], kind: str) -> List[PluginRule]:
        k = kind.upper()
        return [r for r in rules if r.enabled and r.trigger.kind == k]

    def match_battery_drop_rules(
        self,
        rules: List[PluginRule],
        previous_battery: Optional[int],
        new_battery: int,
    ) -> List[PluginRule]:
        matched: List[PluginRule] = []
        for r in rules:
            if not r.enabled or r.trigger.kind != "BATTERY_BELOW":
                continue
            thr = max(1, min(99, int(r.trigger.threshold_percent)))
            was_above = previous_battery is None or previous_battery >= thr
            if was_above and new_battery < thr:
                matched.append(r)
        return matched

    def execute_rule_async(self, rule: PluginRule) -> None:
        """Runs a rule on a background daemon thread so UI/DSP loops never block."""
        threading.Thread(target=self.execute_rule, args=(rule,), daemon=True).start()

    def execute_rule(self, rule: PluginRule) -> PluginExecutionResult:
        try:
            valid = validate_plugin_rule(rule)
        except Exception as exc:
            logger.warning("Skipping invalid plugin rule %s: %s", rule.id, exc)
            return PluginExecutionResult(rule.id, executed_steps=0)

        with self._lock:
            if valid.id in self._active_rule_ids:
                return PluginExecutionResult(
                    valid.id, executed_steps=0, skipped_due_to_recursion=True
                )
            self._active_rule_ids.add(valid.id)

        steps = [0]
        hit_limit = [False]
        try:
            self._exec_blocks(valid.id, valid.blocks, 0, steps, hit_limit)
        except Exception as exc:
            logger.error("Plugin rule '%s' execution error: %s", valid.name, exc)
        finally:
            with self._lock:
                self._active_rule_ids.discard(valid.id)

        return PluginExecutionResult(
            rule_id=valid.id,
            executed_steps=steps[0],
            stopped_by_step_limit=hit_limit[0],
        )

    def _exec_blocks(
        self,
        rule_id: str,
        blocks: List[PluginBlock],
        depth: int,
        steps: List[int],
        hit_limit: List[bool],
    ) -> None:
        if depth > PLUGIN_MAX_DEPTH:
            return
        for blk in blocks:
            if steps[0] >= self.max_steps_per_run:
                hit_limit[0] = True
                return
            steps[0] += 1
            btype = blk.type

            if btype == "IF_ELSE":
                branch = blk.then_blocks if self._eval_condition(blk) else blk.else_blocks
                self._exec_blocks(rule_id, branch, depth + 1, steps, hit_limit)
            elif btype == "WAIT_DELAY":
                ms = max(PLUGIN_MIN_DELAY_MS, min(PLUGIN_MAX_DELAY_MS, int(blk.delay_ms)))
                self._sleep_fn(ms / 1000.0)
            elif btype == "CYCLE_PRESETS":
                if blk.preset_names:
                    key = f"{rule_id}:{blk.id}"
                    with self._lock:
                        idx = self._cycle_indices.get(key, 0) % len(blk.preset_names)
                        self._cycle_indices[key] = (idx + 1) % len(blk.preset_names)
                    self.host.apply_preset_by_name(blk.preset_names[idx])
            elif btype == "APPLY_PRESET":
                if blk.preset_name.strip():
                    self.host.apply_preset_by_name(blk.preset_name.strip())
            elif btype == "TOGGLE_BASS":
                self.host.set_bass_state(blk.bass_action)
            elif btype == "ADJUST_PARAMETER":
                self.host.adjust_parameter(blk.param_target, float(blk.delta))
            elif btype == "MEDIA_CONTROL":
                self.host.perform_media_control(blk.media_action)
            elif btype == "LAUNCH_TARGET":
                if blk.target_uri.strip():
                    self.host.launch_target(blk.target_uri.strip())
            elif btype == "SHOW_NOTIFICATION":
                st = self.host.get_state()
                self.host.show_notification(
                    interpolate_variables(blk.title or "Crusher Automation", st),
                    interpolate_variables(blk.message, st),
                )
            elif btype == "AUDIO_FEEDBACK":
                st = self.host.get_state()
                self.host.play_audio_feedback(blk.feedback_kind, interpolate_variables(blk.message, st))

    def _eval_condition(self, blk: PluginBlock) -> bool:
        st = self.host.get_state()
        ckind = blk.condition_kind
        if ckind == "BASS_IS_ON":
            return bool(st.is_bass_active)
        if ckind == "ACTIVE_PRESET_IS":
            expected = blk.condition_value.strip().lower()
            return bool(expected and st.active_preset_name and st.active_preset_name.strip().lower() == expected)
        if ckind == "BATTERY_BELOW":
            if st.battery_percent is None:
                return False
            return int(st.battery_percent) < max(1, min(100, int(blk.condition_int)))
        if ckind == "MEDIA_CATEGORY_IS":
            expected = blk.condition_value.strip().upper()
            return bool(expected and st.media_category and st.media_category.strip().upper() == expected)
        if ckind == "DEVICE_BATTERY_BELOW":
            if st.device_battery_percent is None:
                return False
            return int(st.device_battery_percent) < max(1, min(100, int(blk.condition_int)))
        if ckind == "DEVICE_CHARGING":
            return bool(st.is_device_charging)
        if ckind == "FOREGROUND_APP_IS":
            expected = blk.condition_value.strip().lower()
            return bool(expected and st.foreground_app and expected in st.foreground_app.strip().lower())
        if ckind == "TIME_BETWEEN":
            return is_time_between(st.current_time, blk.condition_value, blk.condition_value_2)
        return False
