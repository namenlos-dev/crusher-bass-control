"""Interactive 4-Step Personal Bass Profile Wizard (A/B Sound Check) for Desktop (PySide6)."""

from __future__ import annotations

from typing import Callable, List, Optional

try:
    from PySide6.QtCore import Qt, QTimer
    from PySide6.QtWidgets import (
        QDialog,
        QFrame,
        QHBoxLayout,
        QLabel,
        QLineEdit,
        QProgressBar,
        QPushButton,
        QSlider,
        QVBoxLayout,
        QWidget,
    )
    from spectrum_widget import SpectrumCurveCanvas, ToggleSwitch
except ImportError:  # Headless CI / unit-test environments without PySide6
    Qt = QTimer = None  # type: ignore[assignment]
    QDialog = object  # type: ignore[assignment,misc]
    QFrame = QHBoxLayout = QLabel = QLineEdit = QProgressBar = None  # type: ignore[assignment]
    QPushButton = QSlider = QVBoxLayout = QWidget = None  # type: ignore[assignment]
    SpectrumCurveCanvas = ToggleSwitch = None  # type: ignore[assignment]

from haptic_lab import HapticLabController
from models import (
    BassControlMode,
    BassEngineConfig,
    DEFAULT_CONTROL_FREQUENCIES_HZ,
    FrequencyControlPoint,
    ThresholdMode,
)


def build_wizard_config(
    base_config: BassEngineConfig,
    step1_choice: str,   # "SUB" | "KICK" | "BLEND"
    step2_choice: str,   # "WARM" | "CLARITY"
    drop_intensity: int, # 0 .. 100
) -> BassEngineConfig:
    """Computes the 10-band curve, threshold, attack & release from the 4-step wizard choices."""
    sub_curve = [100.0, 98.0, 94.0, 86.0, 46.0, 26.0, 14.0, 6.0, 0.0, 0.0]
    kick_curve = [54.0, 70.0, 82.0, 92.0, 100.0, 94.0, 78.0, 36.0, 12.0, 4.0]

    if step1_choice == "SUB":
        curve = list(sub_curve)
        attack_ms, release_ms = 34.0, 400.0
    elif step1_choice == "KICK":
        curve = list(kick_curve)
        attack_ms, release_ms = 24.0, 205.0
    else:  # BLEND
        curve = [(a + b) * 0.5 for a, b in zip(sub_curve, kick_curve)]
        attack_ms, release_ms = 28.0, 300.0

    # Step 2: Mid-Bass Warmth (105-165 Hz: indices 7, 8, 9) vs Vocal Clarity
    if step2_choice == "WARM":
        curve[7] = min(100.0, curve[7] + 18.0)
        curve[8] = min(100.0, curve[8] + 22.0)
        curve[9] = min(100.0, curve[9] + 16.0)
    else:  # CLARITY
        curve[7] = round(curve[7] * 0.30, 1)
        curve[8] = round(curve[8] * 0.15, 1)
        curve[9] = 0.0

    # Step 3: Preferred Drop Intensity (0..100%) -> threshold_db, sensitivity & gain scale
    frac = max(0.0, min(1.0, float(drop_intensity) / 100.0))
    threshold_db = round(-16.0 - frac * 26.0, 1)  # -16 dB (subtle) .. -42 dB (intense)
    sensitivity = round(0.85 - frac * 0.70, 2)
    gain_scale = 0.60 + frac * 0.45

    scaled = [max(0.0, min(100.0, round(v * gain_scale, 1))) for v in curve]
    ctrl_pts = [FrequencyControlPoint(hz, scaled[i]) for i, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ)]
    thr_pts = [FrequencyControlPoint(hz, threshold_db) for hz in DEFAULT_CONTROL_FREQUENCIES_HZ]

    cfg = BassEngineConfig.from_dict(base_config.to_dict())
    cfg.control_points = ctrl_pts
    cfg.threshold_points = thr_pts
    cfg.control_mode = BassControlMode.AUTO_THRESHOLD
    cfg.threshold_mode = ThresholdMode.KICK if step1_choice == "KICK" else ThresholdMode.BOOST
    cfg.threshold_db = threshold_db
    cfg.auto_threshold_sensitivity = sensitivity
    cfg.attack_ms = attack_ms
    cfg.release_ms = release_ms
    cfg.gaming_mode = False
    return cfg


class ProfileWizardDialog(QDialog):
    """4-step A/B Sound Check wizard with seamless demo bass loops or live external audio."""

    def __init__(
        self,
        base_config: BassEngineConfig,
        haptic_lab: HapticLabController,
        on_preview_config: Callable[[BassEngineConfig], None],
        on_save_preset: Callable[[str, BassEngineConfig], None],
        get_live_level: Callable[[], int],
        strings: dict,
        parent: Optional[QWidget] = None,
    ) -> None:
        super().__init__(parent)
        self._original_config = BassEngineConfig.from_dict(base_config.to_dict())
        self._haptic_lab = haptic_lab
        self._on_preview_config = on_preview_config
        self._on_save_preset = on_save_preset
        self._get_live_level = get_live_level
        self._s = strings

        self._step = 0  # 0..3
        self._step1 = "SUB"
        self._step2 = "CLARITY"
        self._intensity = 65
        self._use_live_audio = False
        self._saved = False

        self.setWindowTitle(strings.get("wizard_title", "Personal Bass Profile Wizard"))
        self.setMinimumWidth(560)
        self.setModal(True)

        self._build_ui()
        self._update_step_ui()
        self._apply_live_preview()
        self._sync_audio_source()

        self._meter_timer = QTimer(self)
        self._meter_timer.timeout.connect(self._tick_meter)
        self._meter_timer.start(45)

    def _build_ui(self) -> None:
        lay = QVBoxLayout(self)
        lay.setContentsMargins(18, 16, 18, 16)
        lay.setSpacing(12)

        # Header + audio source toggle
        hdr = QHBoxLayout()
        self.step_title_lbl = QLabel("")
        self.step_title_lbl.setStyleSheet("font-size: 16px; font-weight: 700; color: #F3F4F6;")
        hdr.addWidget(self.step_title_lbl, 1)

        src_lbl = QLabel(self._s.get("wizard_live_audio", "Live External Audio"))
        src_lbl.setObjectName("Muted")
        self.live_audio_switch = ToggleSwitch(False)
        self.live_audio_switch.toggled.connect(self._on_audio_source_toggled)
        hdr.addWidget(src_lbl)
        hdr.addWidget(self.live_audio_switch)
        lay.addLayout(hdr)

        self.step_desc_lbl = QLabel("")
        self.step_desc_lbl.setObjectName("Muted")
        self.step_desc_lbl.setWordWrap(True)
        lay.addWidget(self.step_desc_lbl)

        # Demo loop selector row
        self.loop_row_widget = QWidget()
        lr = QHBoxLayout(self.loop_row_widget)
        lr.setContentsMargins(0, 0, 0, 0)
        lr.setSpacing(6)
        lr_lbl = QLabel(self._s.get("wizard_demo_loop", "Demo Loop:"))
        lr_lbl.setObjectName("Muted")
        lr.addWidget(lr_lbl)
        self._loop_buttons: dict[str, QPushButton] = {}
        for kind, label in (
            ("sub_drop", "Sub-Bass Drop (20–45 Hz)"),
            ("punchy_kick", "Punchy Kick (55–90 Hz)"),
            ("warm_mid", "Warm Mid-Bass (105–165 Hz)"),
        ):
            b = QPushButton(label)
            b.setObjectName("Chip")
            b.clicked.connect(lambda _=False, k=kind: self._select_demo_loop(k))
            lr.addWidget(b, 1)
            self._loop_buttons[kind] = b
        lay.addWidget(self.loop_row_widget)

        # Step content container
        self.step_box = QFrame()
        self.step_box.setObjectName("Card")
        sb_lay = QVBoxLayout(self.step_box)
        sb_lay.setContentsMargins(16, 14, 16, 14)
        sb_lay.setSpacing(10)

        # Step 1 widgets
        self.step1_widget = QWidget()
        s1 = QHBoxLayout(self.step1_widget)
        s1.setSpacing(8)
        self.btn_s1_sub = QPushButton("A: Sub-Bass (20–45 Hz)\nRelease ~400 ms")
        self.btn_s1_sub.setObjectName("ModeTile")
        self.btn_s1_sub.clicked.connect(lambda: self._set_step1("SUB"))
        self.btn_s1_kick = QPushButton("B: Kick-Punch (55–85 Hz)\nFast Attack 24 ms")
        self.btn_s1_kick.setObjectName("ModeTile")
        self.btn_s1_kick.clicked.connect(lambda: self._set_step1("KICK"))
        self.btn_s1_blend = QPushButton("Blend 50/50\nBalanced Sub + Kick")
        self.btn_s1_blend.setObjectName("ModeTile")
        self.btn_s1_blend.clicked.connect(lambda: self._set_step1("BLEND"))
        s1.addWidget(self.btn_s1_sub, 1)
        s1.addWidget(self.btn_s1_kick, 1)
        s1.addWidget(self.btn_s1_blend, 1)
        sb_lay.addWidget(self.step1_widget)

        # Step 2 widgets
        self.step2_widget = QWidget()
        s2 = QHBoxLayout(self.step2_widget)
        s2.setSpacing(8)
        self.btn_s2_warm = QPushButton("A: Mid-Bass Warmth\nBoosted 105–165 Hz")
        self.btn_s2_warm.setObjectName("ModeTile")
        self.btn_s2_warm.clicked.connect(lambda: self._set_step2("WARM"))
        self.btn_s2_clarity = QPushButton("B: Vocal Clarity\nClean Upper Bass Cut")
        self.btn_s2_clarity.setObjectName("ModeTile")
        self.btn_s2_clarity.clicked.connect(lambda: self._set_step2("CLARITY"))
        s2.addWidget(self.btn_s2_warm, 1)
        s2.addWidget(self.btn_s2_clarity, 1)
        sb_lay.addWidget(self.step2_widget)

        # Step 3 widgets
        self.step3_widget = QWidget()
        s3 = QVBoxLayout(self.step3_widget)
        s3.setSpacing(8)
        s3_hdr = QHBoxLayout()
        s3_lbl = QLabel(self._s.get("wizard_drop_intensity", "Preferred Drop Intensity"))
        self.intensity_val_lbl = QLabel("65%")
        self.intensity_val_lbl.setStyleSheet("font-family: Consolas; font-weight: 700; color: #F3F4F6;")
        s3_hdr.addWidget(s3_lbl, 1)
        s3_hdr.addWidget(self.intensity_val_lbl)
        s3.addLayout(s3_hdr)

        self.intensity_slider = QSlider(Qt.Horizontal)
        self.intensity_slider.setRange(0, 100)
        self.intensity_slider.setValue(65)
        self.intensity_slider.valueChanged.connect(self._on_intensity_changed)
        s3.addWidget(self.intensity_slider)

        self.intensity_map_lbl = QLabel("")
        self.intensity_map_lbl.setObjectName("Muted")
        s3.addWidget(self.intensity_map_lbl)
        sb_lay.addWidget(self.step3_widget)

        # Step 4 widgets (Summary & Save)
        self.step4_widget = QWidget()
        s4 = QVBoxLayout(self.step4_widget)
        s4.setSpacing(8)
        self.preview_canvas = SpectrumCurveCanvas(lambda _i, _v: None, lambda _i, _v: None)
        self.preview_canvas.setFixedHeight(175)
        s4.addWidget(self.preview_canvas)

        self.summary_stats_lbl = QLabel("")
        self.summary_stats_lbl.setStyleSheet("font-family: Consolas; font-size: 12px; color: #D1D5DB;")
        s4.addWidget(self.summary_stats_lbl)

        name_row = QHBoxLayout()
        name_row.addWidget(QLabel(self._s.get("preset_name", "Preset Name:")))
        self.name_edit = QLineEdit("Personal Profile")
        name_row.addWidget(self.name_edit, 1)
        s4.addLayout(name_row)
        sb_lay.addWidget(self.step4_widget)

        lay.addWidget(self.step_box)

        # Live Haptic Trigger Indicator (visible across all steps)
        meter_row = QHBoxLayout()
        m_lbl = QLabel(self._s.get("wizard_live_trigger", "Live Haptic Trigger"))
        m_lbl.setObjectName("Muted")
        self.live_meter_val = QLabel("0 / 100")
        self.live_meter_val.setStyleSheet("font-family: Consolas; font-weight: 600; color: #F59E0B;")
        meter_row.addWidget(m_lbl, 1)
        meter_row.addWidget(self.live_meter_val)
        lay.addLayout(meter_row)

        self.live_meter_bar = QProgressBar()
        self.live_meter_bar.setRange(0, 100)
        self.live_meter_bar.setValue(0)
        self.live_meter_bar.setTextVisible(False)
        self.live_meter_bar.setFixedHeight(7)
        lay.addWidget(self.live_meter_bar)

        # Navigation buttons
        nav = QHBoxLayout()
        self.btn_back = QPushButton(self._s.get("btn_back", "Back"))
        self.btn_back.setObjectName("Chip")
        self.btn_back.clicked.connect(self._on_back)
        self.btn_cancel = QPushButton(self._s.get("btn_cancel", "Cancel"))
        self.btn_cancel.setObjectName("Chip")
        self.btn_cancel.clicked.connect(self.reject)
        self.btn_next = QPushButton(self._s.get("btn_next", "Next"))
        self.btn_next.setObjectName("PrimaryBtn")
        self.btn_next.clicked.connect(self._on_next_or_save)
        nav.addWidget(self.btn_back)
        nav.addStretch(1)
        nav.addWidget(self.btn_cancel)
        nav.addWidget(self.btn_next)
        lay.addLayout(nav)

    def _current_config(self) -> BassEngineConfig:
        return build_wizard_config(self._original_config, self._step1, self._step2, self._intensity)

    def _apply_live_preview(self) -> None:
        cfg = self._current_config()
        self._on_preview_config(cfg)
        self.intensity_map_lbl.setText(
            f"Threshold: {cfg.threshold_db:.1f} dB  •  Attack: {cfg.attack_ms:.0f} ms  •  Release: {cfg.release_ms:.0f} ms"
        )
        self.summary_stats_lbl.setText(
            f"Threshold: {cfg.threshold_db:.1f} dB   |   Attack: {cfg.attack_ms:.0f} ms   |   Release: {cfg.release_ms:.0f} ms"
        )
        self.preview_canvas.update_data(
            spectrum=[],
            control_points=cfg.control_points,
            threshold_points=cfg.threshold_points,
            avg_threshold_db=cfg.threshold_db,
            is_auto_threshold=False,
            is_full_auto=False,
            signature_label=None,
        )

    def _select_demo_loop(self, kind: str) -> None:
        self._active_loop = kind
        if not self._use_live_audio:
            self._haptic_lab.start_demo_loop(kind)
        for k, btn in self._loop_buttons.items():
            btn.setProperty("selectedBlue", k == kind)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

    def _sync_audio_source(self) -> None:
        self.loop_row_widget.setVisible(not self._use_live_audio)
        if self._use_live_audio:
            self._haptic_lab.stop_demo_loop()
        else:
            default_loop = "warm_mid" if self._step == 1 else ("punchy_kick" if self._step1 == "KICK" else "sub_drop")
            self._select_demo_loop(default_loop)

    def _on_audio_source_toggled(self, checked: bool) -> None:
        self._use_live_audio = bool(checked)
        self._sync_audio_source()

    def _set_step1(self, choice: str) -> None:
        self._step1 = choice
        self._refresh_choice_styles()
        self._apply_live_preview()
        if not self._use_live_audio:
            self._select_demo_loop("punchy_kick" if choice == "KICK" else "sub_drop")

    def _set_step2(self, choice: str) -> None:
        self._step2 = choice
        self._refresh_choice_styles()
        self._apply_live_preview()

    def _on_intensity_changed(self, value: int) -> None:
        self._intensity = int(value)
        self.intensity_val_lbl.setText(f"{self._intensity}%")
        self._apply_live_preview()

    def _refresh_choice_styles(self) -> None:
        for btn, active in (
            (self.btn_s1_sub, self._step1 == "SUB"),
            (self.btn_s1_kick, self._step1 == "KICK"),
            (self.btn_s1_blend, self._step1 == "BLEND"),
            (self.btn_s2_warm, self._step2 == "WARM"),
            (self.btn_s2_clarity, self._step2 == "CLARITY"),
        ):
            btn.setProperty("selectedOrange", active)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

    def _update_step_ui(self) -> None:
        titles = [
            self._s.get("wizard_step1_title", "Step 1/4 — Sub-Bass vs. Kick-Punch"),
            self._s.get("wizard_step2_title", "Step 2/4 — Mid-Bass Warmth vs. Vocal Clarity"),
            self._s.get("wizard_step3_title", "Step 3/4 — Drop Intensity & Threshold"),
            self._s.get("wizard_step4_title", "Step 4/4 — Summary & Save Preset"),
        ]
        descs = [
            self._s.get("wizard_step1_desc", "Toggle A/B in real time to choose deep sub-bass rumble or tight kick punch."),
            self._s.get("wizard_step2_desc", "Compare warm upper-bass body (105–165 Hz) against clean vocal clarity."),
            self._s.get("wizard_step3_desc", "Adjust how strongly drops trigger the Crusher haptic transducers."),
            self._s.get("wizard_step4_desc", "Review your custom 10-band curve and save it as a reusable preset."),
        ]
        self.step_title_lbl.setText(titles[self._step])
        self.step_desc_lbl.setText(descs[self._step])
        self.step1_widget.setVisible(self._step == 0)
        self.step2_widget.setVisible(self._step == 1)
        self.step3_widget.setVisible(self._step == 2)
        self.step4_widget.setVisible(self._step == 3)
        self.btn_back.setEnabled(self._step > 0)
        self.btn_next.setText(
            self._s.get("btn_save_apply", "Save & Apply") if self._step == 3 else self._s.get("btn_next", "Next")
        )
        self._refresh_choice_styles()
        if self._step == 1 and not self._use_live_audio:
            self._select_demo_loop("warm_mid")

    def _on_back(self) -> None:
        if self._step > 0:
            self._step -= 1
            self._update_step_ui()

    def _on_next_or_save(self) -> None:
        if self._step < 3:
            self._step += 1
            self._update_step_ui()
            self._apply_live_preview()
        else:
            name = self.name_edit.text().strip() or "Personal Profile"
            self._saved = True
            self._haptic_lab.stop_demo_loop()
            self._on_save_preset(name, self._current_config())
            self.accept()

    def _tick_meter(self) -> None:
        lvl = max(0, min(100, int(self._get_live_level())))
        self.live_meter_val.setText(f"{lvl} / 100")
        self.live_meter_bar.setValue(lvl)

    def closeEvent(self, event) -> None:
        self._meter_timer.stop()
        self._haptic_lab.stop_demo_loop()
        if not self._saved:
            self._on_preview_config(self._original_config)
        super().closeEvent(event)

    def reject(self) -> None:
        self._meter_timer.stop()
        self._haptic_lab.stop_demo_loop()
        if not self._saved:
            self._on_preview_config(self._original_config)
        super().reject()
