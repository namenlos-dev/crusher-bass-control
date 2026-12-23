"""Crusher Bass Control Desktop (Windows & Linux) — Main PySide6 Application."""

from __future__ import annotations

import logging
import sys
import threading
from pathlib import Path
from typing import Dict, List, Optional

from PySide6.QtCore import Qt, QTimer, Signal, QObject
from PySide6.QtGui import QAction
from PySide6.QtWidgets import (
    QApplication,
    QCheckBox,
    QComboBox,
    QDialog,
    QFileDialog,
    QFrame,
    QGridLayout,
    QHBoxLayout,
    QInputDialog,
    QLabel,
    QLineEdit,
    QMainWindow,
    QMenu,
    QPlainTextEdit,
    QProgressBar,
    QPushButton,
    QScrollArea,
    QSlider,
    QStackedWidget,
    QStyle,
    QSystemTrayIcon,
    QVBoxLayout,
    QWidget,
)

from app_icon import build_crusher_icon, render_crusher_pixmap
from audio_capture import SystemAudioCapture
from autostart import is_autostart_enabled, set_autostart
from bluetooth_manager import (
    CrusherBluetoothManager,
    DEVICE_EQ_PRESETS,
    HEADSET_BUTTONS,
    HEADSET_BUTTON_ACTIONS,
    discover_paired_crusher_devices,
)
from boost_engine import EngineAnalysisFrame, FrequencyBoostEngine
from haptic_lab import CS2_GSI_CFG, HapticLabController, TELEMETRY_HOST, TELEMETRY_PORT
from i18n import get_strings
from spatial_audio import DesktopSpatialAudioController
from models import (
    AppLanguage,
    AutoBassProfile,
    BASS_OFF_PRESET_ID,
    BassControlMode,
    BassEngineConfig,
    BassPreset,
    CrusherWheelAction,
    CustomEqPreset,
    DEFAULT_CONTROL_FREQUENCIES_HZ,
    FrequencyControlPoint,
    MAX_ATTACK_MS,
    MAX_RELEASE_MS,
    MAX_THRESHOLD_DB,
    MIN_ATTACK_MS,
    MIN_RELEASE_MS,
    MIN_THRESHOLD_DB,
    MediaContextCategory,
    PluginRule,
    PresetStorage,
    ThresholdMode,
    export_preset_json,
    export_preset_share_code,
    export_presets_json,
    export_presets_share_code,
    import_preset_from_string,
    import_presets_from_string,
)
from plugin_builder import PluginBuilderDialog
from plugin_engine import PluginActionHost, PluginRuntimeEngine, PluginRuntimeState
from profile_wizard import ProfileWizardDialog
from qr_util import render_qr_pixmap
from spectrum_widget import (
    HapticRingGauge,
    HeadsetIllustrationWidget,
    SpectrumCurveCanvas,
    ToggleSwitch,
)
from system_media import DesktopTtsSpeaker, SystemMediaController, play_wake_ding
from voice_control import (
    OpusFrameDecoder,
    SkullVoiceEngine,
    SystemMicVoiceCapture,
    VoiceCommand,
    VoskModelManager,
)

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s: %(message)s")

STYLESHEET = """
QWidget {
    background-color: #0A0B0D;
    color: #F3F4F6;
    font-family: "Segoe UI", "Inter", sans-serif;
    font-size: 13px;
}
QScrollArea {
    background-color: #0A0B0D;
    border: none;
}
QScrollBar:vertical {
    background: transparent;
    width: 6px;
    margin: 4px 2px 4px 0px;
}
QScrollBar::handle:vertical {
    background: #262930;
    border-radius: 3px;
    min-height: 28px;
}
QScrollBar::handle:vertical:hover {
    background: #3B404C;
}
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical,
QScrollBar::add-page:vertical, QScrollBar::sub-page:vertical {
    background: transparent;
    height: 0px;
}
QScrollBar:horizontal {
    height: 0px;
    background: transparent;
}
QFrame#TopBar {
    background-color: #0A0B0D;
    border-bottom: 1px solid #181A1F;
}
QFrame#Card {
    background-color: #131417;
    border: 1px solid #212329;
    border-radius: 18px;
}
QFrame#InnerBox {
    background-color: #0E0F12;
    border: 1px solid #1E2026;
    border-radius: 12px;
}
QFrame#Hairline {
    background-color: #1E2026;
    max-height: 1px;
    min-height: 1px;
}
QLabel#BrandTitle {
    font-size: 14px;
    font-weight: 800;
    letter-spacing: 2.2px;
    color: #F3F4F6;
    background: transparent;
}
QLabel#BrandSub {
    font-size: 13px;
    font-weight: 400;
    color: #6B707D;
    background: transparent;
}
QLabel#Title {
    font-size: 22px;
    font-weight: 500;
    color: #F3F4F6;
    background: transparent;
}
QLabel#SectionTitle {
    font-size: 10px;
    font-weight: 700;
    letter-spacing: 1.8px;
    color: #686D7A;
    background: transparent;
}
QLabel#Muted {
    color: #7D828F;
    font-size: 11.5px;
    background: transparent;
}
QLabel#IconBadge {
    background-color: #1A1C21;
    border: 1px solid #262932;
    border-radius: 9px;
    color: #C8CDD6;
    font-size: 13px;
    font-weight: 700;
}
QLabel#MetaKey {
    color: #5C616E;
    font-size: 10px;
    font-weight: 700;
    letter-spacing: 1.2px;
    background: transparent;
}
QLabel#MetaVal {
    color: #D1D5DB;
    font-family: "Consolas", monospace;
    font-size: 11px;
    font-weight: 600;
    background: transparent;
}
QLabel#StatusPill {
    background-color: #131417;
    border: 1px solid #24272F;
    border-radius: 13px;
    padding: 4px 12px;
    font-size: 10.5px;
    font-weight: 700;
    letter-spacing: 1.2px;
    color: #7D828F;
}
QLabel#StatusPill[connected="true"] {
    background-color: #0E1A14;
    border: 1px solid #1C3B2B;
    color: #34D399;
}
QLabel#LevelBadge {
    background-color: #181A1F;
    border: 1px solid #262932;
    border-radius: 8px;
    padding: 3px 9px;
    font-family: "Consolas", monospace;
    font-size: 11.5px;
    font-weight: 600;
    color: #E5E7EB;
}
QLineEdit {
    background-color: #0E0F12;
    border: 1px solid #22252D;
    border-radius: 9px;
    padding: 6px 10px;
    color: #E5E7EB;
    font-family: "Consolas", monospace;
    font-size: 11.5px;
}
QLineEdit:focus {
    border-color: #5A606E;
}
QPushButton {
    background-color: #1A1C21;
    border: 1px solid #262932;
    border-radius: 10px;
    padding: 7px 12px;
    color: #C8CDD6;
    font-weight: 600;
    font-size: 12px;
}
QPushButton:hover {
    background-color: #20232A;
    border-color: #4A4F5C;
    color: #F3F4F6;
}
QPushButton#PrimaryOrange {
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #F3F4F8, stop:0.45 #C4C9D2, stop:0.58 #E6E9EF, stop:1 #A8AEB9);
    border: 1px solid #E5E7EB;
    color: #0B0C0E;
    font-weight: 700;
}
QPushButton#PrimaryOrange:hover {
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #FFFFFF, stop:0.5 #D8DCE4, stop:1 #C2C7D0);
}
QPushButton#Chip {
    background-color: #181A1F;
    border: 1px solid #242730;
    border-radius: 9px;
    padding: 6px 10px;
    font-size: 11.5px;
    font-weight: 600;
    color: #8E94A0;
}
QPushButton#Chip:hover {
    background-color: #1F2229;
    border-color: #464B58;
    color: #F3F4F6;
}
QPushButton#Chip[selectedOrange="true"], QPushButton#Chip[selectedBlue="true"] {
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #F4F5F8, stop:0.45 #C5CAD4, stop:0.58 #E8EBF1, stop:1 #A9AFB9);
    border: 1px solid #ECEEF2;
    color: #0A0B0D;
    font-weight: 700;
}
QPushButton#ModeTile {
    background-color: #181A1F;
    border: 1px solid #242730;
    border-radius: 12px;
    padding: 10px 12px;
    font-size: 12.5px;
    font-weight: 600;
    color: #B4B9C4;
    text-align: left;
}
QPushButton#ModeTile:hover {
    background-color: #1F2229;
    border-color: #484D5A;
    color: #F3F4F6;
}
QPushButton#ModeTile[selectedOrange="true"], QPushButton#ModeTile[selectedBlue="true"] {
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #F5F6F9, stop:0.42 #C2C7D1, stop:0.58 #EAECEF, stop:1 #A4AAB5);
    border: 1px solid #F3F4F6;
    color: #0A0B0D;
    font-weight: 700;
}
QProgressBar {
    background-color: #1A1C21;
    border: none;
    border-radius: 2px;
    height: 4px;
}
QProgressBar::chunk {
    background: qlineargradient(x1:0, y1:0, x2:1, y2:0, stop:0 #8D93A0, stop:1 #F3F4F6);
    border-radius: 2px;
}
QProgressBar#BlueBar::chunk {
    background-color: #34D399;
}
QSlider::groove:horizontal {
    height: 3px;
    background: #23262E;
    border-radius: 1.5px;
}
QSlider::sub-page:horizontal {
    background: #D8DCE4;
    border-radius: 1.5px;
}
QSlider::handle:horizontal {
    background: qlineargradient(x1:0, y1:0, x2:0, y2:1, stop:0 #FFFFFF, stop:1 #B6BCC7);
    border: 1px solid #E5E7EB;
    width: 12px;
    height: 12px;
    margin: -5px 0;
    border-radius: 6px;
}
QSlider#BlueSlider::sub-page:horizontal {
    background: #D8DCE4;
}
QSlider#BlueSlider::handle:horizontal {
    background: qlineargradient(x1:0, y1:0, x2:0, y2:1, stop:0 #FFFFFF, stop:1 #B6BCC7);
}
"""


class AppSignals(QObject):
    bt_state = Signal(str, str)
    level_sent = Signal(int)
    wheel_scroll = Signal(int)
    audio_error = Signal(str)
    voice_status = Signal(str, str)
    voice_download_progress = Signal(float)
    voice_command = Signal(object)
    headset_update = Signal(str, object)
    haptic_status = Signal(str)
    haptic_timer_tick = Signal(int)
    haptic_sweep_freq = Signal(int)


class CrusherDesktopWindow(QMainWindow):
    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("CRUSHER ANC 2 — Companion")
        self.app_icon = build_crusher_icon(export_dir=Path(__file__).resolve().parent)
        self.setWindowIcon(self.app_icon)
        self.resize(1240, 780)

        self.storage = PresetStorage()
        self.config: BassEngineConfig = self.storage.load_active_config()
        self.active_preset_id: Optional[str] = self.storage.load_active_preset_id()
        self.is_paused = False
        self.latest_frame: Optional[EngineAnalysisFrame] = None
        self.voice_enabled = self.storage.load_voice_control_enabled()
        self._user_manually_disconnected: bool = False
        self._auto_connect_busy: bool = False
        self.last_voice_cmd: str = ""
        self.anc_mode: str = "anc"
        self.anc_level_pct: int = 100
        self.stay_aware_level_pct: int = 100
        self.device_eq_idx: int = 1
        self._prev_eq_before_dsp: int = 1
        self.custom_eq_gains: List[float] = self.storage.load_custom_eq_gains()
        self.active_custom_eq_preset_id: Optional[str] = self.storage.load_active_custom_eq_preset_id()
        self.multipoint_enabled: bool = True
        self.headset_battery: Optional[int] = None
        self.headset_model: str = "S6CAW"
        self.headset_fwv: str = "5.1.0"
        self.headset_chip: str = "AB1568"
        self._last_auto_context_cat: Optional[str] = None
        self._last_sent_level: int = 0
        self.spatial_audio = DesktopSpatialAudioController()
        self.spatial_backend_label: str = ""
        self._force_quit: bool = False
        self.tray_icon: Optional[QSystemTrayIcon] = None

        # Reflect real OS autostart registration state on launch
        os_autostart = is_autostart_enabled()
        if os_autostart != self.config.start_at_launch:
            self.config.start_at_launch = os_autostart

        self.signals = AppSignals()
        self.signals.bt_state.connect(self._on_bt_state)
        self.signals.level_sent.connect(self._on_level_sent)
        self.signals.wheel_scroll.connect(self._on_wheel_scroll)
        self.signals.audio_error.connect(self._on_audio_error)
        self.signals.voice_status.connect(self._on_voice_status)
        self.signals.voice_download_progress.connect(self._on_voice_download_progress)
        self.signals.voice_command.connect(self._on_voice_command)
        self.signals.headset_update.connect(self._on_headset_update)
        self.signals.haptic_status.connect(self._on_haptic_lab_status)
        self.signals.haptic_timer_tick.connect(self._on_haptic_timer_tick)
        self.signals.haptic_sweep_freq.connect(self._on_haptic_sweep_freq)

        self.engine = FrequencyBoostEngine(self.config)
        self.bt = CrusherBluetoothManager(
            on_state_changed=lambda s, d: self.signals.bt_state.emit(s, d),
            on_level_sent=lambda lvl: self.signals.level_sent.emit(lvl),
            on_wheel_scroll=lambda d: self.signals.wheel_scroll.emit(d),
            on_headset_update=lambda k, v: self.signals.headset_update.emit(k, v),
        )
        self.haptic_lab = HapticLabController(
            set_haptic_level=lambda lvl, force: self.bt.enqueue_level(lvl, force=force) if self.bt.is_connected else None,
            on_status=lambda msg: self.signals.haptic_status.emit(msg),
        )
        self.audio = SystemAudioCapture(
            on_pcm_frame=self._on_audio_pcm,
            on_error=lambda msg: self.signals.audio_error.emit(msg),
        )
        self.media = SystemMediaController()
        self.tts = DesktopTtsSpeaker()
        self.vosk_manager = VoskModelManager()
        self.opus_decoder: Optional[OpusFrameDecoder] = None
        self.voice_engine: Optional[SkullVoiceEngine] = None
        self.mic_voice_capture: Optional[SystemMicVoiceCapture] = None
        self._voice_boot_lock = threading.Lock()
        self._voice_generation = 0
        self.plugins: List[PluginRule] = self.storage.list_plugins()
        self._last_battery_for_plugins: Optional[int] = None
        self.plugin_runtime = self._create_plugin_runtime()

        self._build_ui()
        self._setup_tray()
        self._apply_language()
        if self.config.spatial_3d_enabled:
            st = self.spatial_audio.set_enabled(True)
            self.spatial_backend_label = st.backend
        if self.config.game_telemetry_enabled:
            self.haptic_lab.start_telemetry_server()
        self.audio.set_stereo_balance(self.config.haptic_balance)
        self._refresh_all_controls()
        self._tick_ui()

        # Start system audio loopback immediately so the live spectrum works right away
        self.audio.start()

        # 30 FPS UI timer to repaint spectrum & readouts smoothly without blocking audio thread
        self._ui_timer = QTimer(self)
        self._ui_timer.timeout.connect(self._tick_ui)
        self._ui_timer.start(33)

        # Auto-connect on startup & periodically while disconnected (unless user manually disconnected)
        self._auto_connect_timer = QTimer(self)
        self._auto_connect_timer.timeout.connect(self._try_auto_connect)
        self._auto_connect_timer.start(12000)
        QTimer.singleShot(1200, self._try_auto_connect)
        if self.voice_enabled and self.vosk_manager.is_ready():
            QTimer.singleShot(2500, self._start_voice_pipeline)

        # Poll headset battery every 60 seconds while connected
        self._battery_timer = QTimer(self)
        self._battery_timer.timeout.connect(self._poll_headset_battery)
        self._battery_timer.start(60000)

        # Poll active media context every 4 seconds when Auto-Profile Switching is enabled
        self._context_timer = QTimer(self)
        self._context_timer.timeout.connect(self._poll_media_context)
        self._context_timer.start(4000)

    # ------------------------------------------------------------------ UI setup
    def _build_ui(self) -> None:
        outer = QWidget()
        outer_lay = QVBoxLayout(outer)
        outer_lay.setContentsMargins(0, 0, 0, 0)
        outer_lay.setSpacing(0)

        # Sleek EVO-Companion style Top Header Bar
        top_bar = QFrame()
        top_bar.setObjectName("TopBar")
        tb_lay = QHBoxLayout(top_bar)
        tb_lay.setContentsMargins(20, 10, 20, 10)
        tb_lay.setSpacing(10)

        brand_icon = QLabel()
        brand_icon.setPixmap(render_crusher_pixmap(26))
        brand_icon.setFixedSize(26, 26)
        brand_icon.setStyleSheet("background: transparent;")
        brand = QLabel("CRUSHER ANC 2")
        brand.setObjectName("BrandTitle")
        brand_sub = QLabel("Companion")
        brand_sub.setObjectName("BrandSub")
        tb_lay.addWidget(brand_icon)
        tb_lay.addWidget(brand)
        tb_lay.addWidget(brand_sub)
        tb_lay.addStretch(1)

        # Clean top navigation pill bar for the Center Studio tabs
        nav_wrap = QFrame()
        nav_wrap.setStyleSheet(
            "background-color: #131417; border: 1px solid #22252D; border-radius: 11px;"
        )
        nav_lay = QHBoxLayout(nav_wrap)
        nav_lay.setContentsMargins(4, 3, 4, 3)
        nav_lay.setSpacing(4)
        self.nav_buttons: List[QPushButton] = []
        for idx, label in enumerate(("Bass Control", "On-Device EQ", "ANC & Headset", "Extras & Lab")):
            nb = QPushButton(label)
            nb.setObjectName("Chip")
            nb.setProperty("selectedBlue", idx == 0)
            nb.clicked.connect(lambda _=False, i=idx: self._select_center_tab(i))
            nav_lay.addWidget(nb)
            self.nav_buttons.append(nb)
        tb_lay.addWidget(nav_wrap)
        tb_lay.addStretch(1)

        self.lang_combo = QComboBox()
        self.lang_combo.setStyleSheet(
            "QComboBox { background-color: #141518; color: #D1D5DB; border: 1px solid #262930; "
            "border-radius: 8px; padding: 4px 10px; font-weight: 600; font-size: 12px; } "
            "QComboBox QAbstractItemView { background-color: #141518; color: #F3F4F6; "
            "selection-background-color: #2A2D35; border: 1px solid #262930; }"
        )
        for lang in AppLanguage:
            self.lang_combo.addItem(lang.value, lang.name)
        idx = list(AppLanguage).index(self.config.language)
        self.lang_combo.setCurrentIndex(idx)
        self.lang_combo.currentIndexChanged.connect(self._on_language_changed)
        tb_lay.addWidget(self.lang_combo)

        self.top_status_pill = QLabel("● DISCONNECTED")
        self.top_status_pill.setObjectName("StatusPill")
        tb_lay.addWidget(self.top_status_pill)
        outer_lay.addWidget(top_bar)

        # Responsive 3-Column Bento Dashboard inside ScrollArea
        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setFrameShape(QFrame.NoFrame)
        outer_lay.addWidget(scroll, 1)

        root = QWidget()
        scroll.setWidget(root)
        bento = QHBoxLayout(root)
        bento.setContentsMargins(16, 14, 16, 16)
        bento.setSpacing(14)

        # Left Sidebar (Always Visible): Connected Headset + Voice Control + App Settings
        left_col = QVBoxLayout()
        left_col.setSpacing(14)
        left_col.addWidget(self._build_header_card())
        left_col.addWidget(self._build_voice_card())
        left_col.addWidget(self._build_app_card())
        left_col.addStretch(1)
        left_wrap = QWidget()
        left_wrap.setLayout(left_col)
        left_wrap.setMinimumWidth(285)
        left_wrap.setMaximumWidth(320)

        # Main Studio Area (Wide 4-Tab Workspace: Bass Control | On-Device EQ | ANC & Headset | Extras & Lab)
        self.center_stack = QStackedWidget()

        # Page 0: Bass Control (Full-width Live Spectrum on top + 2-column Fine-Tuning & Presets below)
        bass_page = QWidget()
        bp_lay = QVBoxLayout(bass_page)
        bp_lay.setContentsMargins(0, 0, 0, 0)
        bp_lay.setSpacing(14)
        bp_lay.addWidget(self._build_spectrum_card())
        bass_bottom = QHBoxLayout()
        bass_bottom.setSpacing(14)
        bass_bottom.addWidget(self._build_tuning_card(), 3)
        presets_col = QVBoxLayout()
        presets_col.setSpacing(14)
        presets_col.addWidget(self._build_presets_card())
        presets_col.addStretch(1)
        presets_wrap = QWidget()
        presets_wrap.setLayout(presets_col)
        presets_wrap.setMinimumWidth(265)
        presets_wrap.setMaximumWidth(340)
        bass_bottom.addWidget(presets_wrap, 2)
        bp_lay.addLayout(bass_bottom)
        bp_lay.addStretch(1)
        self.center_stack.addWidget(bass_page)

        # Page 1: Dedicated On-Device EQ + 5-Band Custom Hardware PEQ Studio
        eq_page = QWidget()
        eqp_lay = QVBoxLayout(eq_page)
        eqp_lay.setContentsMargins(0, 0, 0, 0)
        eqp_lay.setSpacing(14)
        eqp_lay.addWidget(self._build_on_device_eq_card())
        eqp_lay.addStretch(1)
        self.center_stack.addWidget(eq_page)

        # Page 2: ANC / Stay-Aware + Multipoint + 12-Gesture Button Mapping
        hs_page = QWidget()
        hsp_lay = QVBoxLayout(hs_page)
        hsp_lay.setContentsMargins(0, 0, 0, 0)
        hsp_lay.setSpacing(14)
        hsp_lay.addWidget(self._build_headset_settings_card())
        hsp_lay.addStretch(1)
        self.center_stack.addWidget(hs_page)

        # Page 3: Extras & Lab (Balanced 2-Column Bento Grid: Audio & Safety | Creators & Haptic Lab)
        extras_page = QWidget()
        ex_lay = QHBoxLayout(extras_page)
        ex_lay.setContentsMargins(0, 0, 0, 0)
        ex_lay.setSpacing(14)
        ex_left_col = QVBoxLayout()
        ex_left_col.setSpacing(14)
        ex_left_col.addWidget(self._build_extras_audio_safety_card())
        ex_left_col.addStretch(1)
        ex_right_col = QVBoxLayout()
        ex_right_col.setSpacing(14)
        ex_right_col.addWidget(self._build_extras_creators_lab_card())
        ex_right_col.addStretch(1)
        ex_lay.addLayout(ex_left_col, 1)
        ex_lay.addLayout(ex_right_col, 1)
        self.center_stack.addWidget(extras_page)

        self.center_stack.setMinimumWidth(620)

        bento.addWidget(left_wrap)
        bento.addWidget(self.center_stack, 1)

        self.setCentralWidget(outer)

    def _select_center_tab(self, idx: int) -> None:
        self.center_stack.setCurrentIndex(idx)
        for i, btn in enumerate(self.nav_buttons):
            btn.setProperty("selectedBlue", i == idx)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

    def _card(self) -> QFrame:
        f = QFrame()
        f.setObjectName("Card")
        return f

    def _hairline(self) -> QFrame:
        line = QFrame()
        line.setObjectName("Hairline")
        return line

    def _icon_badge(self, glyph: str) -> QLabel:
        lbl = QLabel(glyph)
        lbl.setObjectName("IconBadge")
        lbl.setFixedSize(32, 32)
        lbl.setAlignment(Qt.AlignCenter)
        return lbl

    def _build_header_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(18, 16, 18, 16)
        lay.setSpacing(10)

        eyebrow = QLabel("CONNECTED HEADSET")
        eyebrow.setObjectName("SectionTitle")
        lay.addWidget(eyebrow)

        title = QLabel("Crusher ANC 2")
        title.setObjectName("Title")
        lay.addWidget(title)

        self.status_label = QLabel("firmware 5.1.0 • S6CAW")
        self.status_label.setObjectName("Muted")
        self.status_label.setWordWrap(True)
        lay.addWidget(self.status_label)

        # Matte obsidian headphones hero illustration
        self.headset_visual = HeadsetIllustrationWidget()
        lay.addWidget(self.headset_visual)

        # Ring gauge + 3-row telemetry (exact EVO Companion layout)
        gauge_row = QHBoxLayout()
        gauge_row.setSpacing(14)
        self.haptic_ring = HapticRingGauge()
        gauge_row.addWidget(self.haptic_ring)

        meta_grid = QGridLayout()
        meta_grid.setContentsMargins(0, 6, 0, 6)
        meta_grid.setVerticalSpacing(6)
        meta_grid.setHorizontalSpacing(8)

        k1 = QLabel("OUTPUT")
        k1.setObjectName("MetaKey")
        self.level_badge = QLabel("0 / 100")
        self.level_badge.setObjectName("MetaVal")
        self.level_badge.setAlignment(Qt.AlignRight | Qt.AlignVCenter)

        k2 = QLabel("MODE")
        k2.setObjectName("MetaKey")
        self.meta_mode_val = QLabel("Full-Auto")
        self.meta_mode_val.setObjectName("MetaVal")
        self.meta_mode_val.setAlignment(Qt.AlignRight | Qt.AlignVCenter)

        k3 = QLabel("STREAM")
        k3.setObjectName("MetaKey")
        self.meta_stream_val = QLabel("Live FFT")
        self.meta_stream_val.setObjectName("MetaVal")
        self.meta_stream_val.setAlignment(Qt.AlignRight | Qt.AlignVCenter)

        meta_grid.addWidget(k1, 0, 0)
        meta_grid.addWidget(self.level_badge, 0, 1)
        meta_grid.addWidget(k2, 1, 0)
        meta_grid.addWidget(self.meta_mode_val, 1, 1)
        meta_grid.addWidget(k3, 2, 0)
        meta_grid.addWidget(self.meta_stream_val, 2, 1)
        gauge_row.addLayout(meta_grid, 1)
        lay.addLayout(gauge_row)

        self.level_bar = QProgressBar()
        self.level_bar.setRange(0, 100)
        self.level_bar.setValue(0)
        self.level_bar.setTextVisible(False)
        lay.addWidget(self.level_bar)

        lay.addWidget(self._hairline())

        mac_row = QHBoxLayout()
        mac_row.setSpacing(6)
        self.mac_input = QLineEdit(self.storage.load_last_mac())
        self.mac_input.setPlaceholderText("MAC (Auto 30:E1:AA…)")
        mac_row.addWidget(self.mac_input, 1)

        self.scan_btn = QPushButton("Suchen")
        self.scan_btn.clicked.connect(self._on_scan_clicked)
        mac_row.addWidget(self.scan_btn)
        lay.addLayout(mac_row)

        btn_row = QHBoxLayout()
        btn_row.setSpacing(8)
        self.connect_btn = QPushButton("Verbinden")
        self.connect_btn.setObjectName("PrimaryOrange")
        self.connect_btn.clicked.connect(self._on_connect_toggle)
        btn_row.addWidget(self.connect_btn, 1)
        lay.addLayout(btn_row)

        # Bass Control master toggle (truly powers Crusher motor OFF via AT.CRUSHER=off when disabled)
        bc_box = QFrame()
        bc_box.setObjectName("InnerBox")
        bc_row = QHBoxLayout(bc_box)
        bc_row.setContentsMargins(12, 8, 12, 8)
        bc_row.setSpacing(8)
        self.bass_control_lbl = QLabel("Bass Control")
        self.bass_control_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        bc_row.addWidget(self.bass_control_lbl, 1)
        self.bass_control_toggle = ToggleSwitch(not self.is_paused)
        self.bass_control_toggle.toggled.connect(lambda checked: self._set_bass_control_enabled(checked))
        bc_row.addWidget(self.bass_control_toggle, 0, Qt.AlignVCenter)
        lay.addWidget(bc_box)

        self.audio_err_label = QLabel("")
        self.audio_err_label.setStyleSheet("color: #BFA16A; background: transparent; font-size: 11px;")
        self.audio_err_label.setWordWrap(True)
        self.audio_err_label.hide()
        lay.addWidget(self.audio_err_label)

        return card

    def _build_spectrum_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(14, 14, 14, 14)
        lay.setSpacing(8)

        hdr = QHBoxLayout()
        self.spectrum_title_lbl = QLabel("Live-Spektrum & Boost-Kurve")
        self.spectrum_title_lbl.setObjectName("SectionTitle")
        hdr.addWidget(self.spectrum_title_lbl, 1)

        self.edit_boost_btn = QPushButton("Boost")
        self.edit_boost_btn.setObjectName("Chip")
        self.edit_boost_btn.clicked.connect(lambda: self._set_canvas_edit_target("boost"))
        hdr.addWidget(self.edit_boost_btn)

        self.edit_thr_btn = QPushButton("Threshold")
        self.edit_thr_btn.setObjectName("Chip")
        self.edit_thr_btn.clicked.connect(lambda: self._set_canvas_edit_target("threshold"))
        hdr.addWidget(self.edit_thr_btn)

        self.sliders_toggle_btn = QPushButton("10-Band Slider")
        self.sliders_toggle_btn.setObjectName("Chip")
        self.sliders_toggle_btn.clicked.connect(self._toggle_eq_sliders)
        hdr.addWidget(self.sliders_toggle_btn)
        lay.addLayout(hdr)

        self._canvas_edit_target = "boost"
        self.canvas = SpectrumCurveCanvas(
            on_boost_point_changed=self._on_curve_point_dragged,
            on_threshold_point_changed=self._on_threshold_point_dragged,
        )
        lay.addWidget(self.canvas)

        # 2x5 readout grid for 10 bands (sleek matte obsidian cells)
        grid = QGridLayout()
        grid.setSpacing(5)
        self.band_value_labels: List[QLabel] = []
        for idx, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ):
            cell = QFrame()
            cell.setStyleSheet("background-color: #0E0F12; border: 1px solid #1C1E24; border-radius: 8px;")
            cl = QVBoxLayout(cell)
            cl.setContentsMargins(4, 4, 4, 4)
            cl.setSpacing(1)
            f_lbl = QLabel(f"{int(hz)}Hz")
            f_lbl.setAlignment(Qt.AlignCenter)
            f_lbl.setStyleSheet("color: #6B707D; font-size: 10px; font-family: Consolas; background: transparent;")
            v_lbl = QLabel("65%")
            v_lbl.setAlignment(Qt.AlignCenter)
            v_lbl.setStyleSheet("color: #E5E7EB; font-size: 11.5px; font-weight: 600; font-family: Consolas; background: transparent;")
            cl.addWidget(f_lbl)
            cl.addWidget(v_lbl)
            self.band_value_labels.append(v_lbl)
            grid.addWidget(cell, idx // 5, idx % 5)
        lay.addLayout(grid)

        # Optional 10-band fine sliders
        self.eq_sliders_container = QWidget()
        eq_lay = QVBoxLayout(self.eq_sliders_container)
        eq_lay.setContentsMargins(0, 6, 0, 0)
        eq_lay.setSpacing(4)
        self.band_sliders: List[QSlider] = []
        self.band_slider_readouts: List[QLabel] = []
        for idx, hz in enumerate(DEFAULT_CONTROL_FREQUENCIES_HZ):
            row = QHBoxLayout()
            lbl = QLabel(f"{int(hz):3d} Hz")
            lbl.setStyleSheet("font-family: Consolas; color: #98A4B5; background: transparent;")
            sl = QSlider(Qt.Horizontal)
            sl.setRange(0, 100)
            sl.valueChanged.connect(lambda val, i=idx: self._on_eq_slider_changed(i, float(val)))
            val_lbl = QLabel("65%")
            val_lbl.setFixedWidth(38)
            val_lbl.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
            val_lbl.setStyleSheet("font-family: Consolas; font-weight: bold; background: transparent;")
            row.addWidget(lbl)
            row.addWidget(sl, 1)
            row.addWidget(val_lbl)
            eq_lay.addLayout(row)
            self.band_sliders.append(sl)
            self.band_slider_readouts.append(val_lbl)
        self.eq_sliders_container.hide()
        lay.addWidget(self.eq_sliders_container)

        return card

    def _build_tuning_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(16, 14, 16, 14)
        lay.setSpacing(10)

        hdr = QHBoxLayout()
        self.tuning_title_lbl = QLabel("Modus & Feintuning")
        self.tuning_title_lbl.setObjectName("SectionTitle")
        hdr.addWidget(self.tuning_title_lbl, 1)

        self.recal_btn = QPushButton("Neu kalibrieren")
        self.recal_btn.setObjectName("Chip")
        self.recal_btn.clicked.connect(lambda: self.engine.on_new_song_detected())
        hdr.addWidget(self.recal_btn)
        lay.addLayout(hdr)

        # 3-Way Mode selector (large brushed-silver ModeTiles)
        mode_row = QHBoxLayout()
        mode_row.setSpacing(8)
        self.mode_buttons: Dict[BassControlMode, QPushButton] = {}
        for mode, label in (
            (BassControlMode.FULL_AUTO, "Full-Auto"),
            (BassControlMode.AUTO_THRESHOLD, "Auto-THR"),
            (BassControlMode.MANUAL, "Manuell"),
        ):
            btn = QPushButton(label)
            btn.setObjectName("ModeTile")
            btn.clicked.connect(lambda _=False, m=mode: self._select_mode(m))
            mode_row.addWidget(btn, 1)
            self.mode_buttons[mode] = btn
        lay.addLayout(mode_row)

        # 7 Full-Auto Profile buttons (2 rows)
        self.profile_container = QWidget()
        p_grid = QGridLayout(self.profile_container)
        p_grid.setContentsMargins(0, 0, 0, 0)
        p_grid.setSpacing(6)
        self.profile_buttons: Dict[AutoBassProfile, QPushButton] = {}
        for i, prof in enumerate(AutoBassProfile):
            btn = QPushButton(prof.value)
            btn.setObjectName("Chip")
            btn.clicked.connect(lambda _=False, p=prof: self._select_auto_profile(p))
            p_grid.addWidget(btn, i // 4, i % 4)
            self.profile_buttons[prof] = btn
        lay.addWidget(self.profile_container)

        # Threshold Mode Selector: Auto | Boost | Kick | Soft
        self.thr_mode_container = QWidget()
        tm_lay = QVBoxLayout(self.thr_mode_container)
        tm_lay.setContentsMargins(0, 2, 0, 2)
        tm_lay.setSpacing(5)
        self.thr_mode_hint_lbl = QLabel("Threshold-Modus (Auto wechselt je nach Song-Signatur)")
        self.thr_mode_hint_lbl.setObjectName("Muted")
        tm_lay.addWidget(self.thr_mode_hint_lbl)
        tm_row = QHBoxLayout()
        tm_row.setSpacing(6)
        self.thr_mode_buttons: Dict[ThresholdMode, QPushButton] = {}
        for tm in ThresholdMode:
            b = QPushButton(tm.value)
            b.setObjectName("Chip")
            if tm == ThresholdMode.FPM:
                b.setToolTip("Frequency Picking Mode (FPM): picks 2–3 standout bass frequencies and cuts the rest")
            b.clicked.connect(lambda _=False, m=tm: self._select_threshold_mode(m))
            tm_row.addWidget(b, 1)
            self.thr_mode_buttons[tm] = b
        tm_lay.addLayout(tm_row)
        lay.addWidget(self.thr_mode_container)

        # Threshold / Auto-Sensitivity slider
        thr_hdr = QHBoxLayout()
        self.thr_title_lbl = QLabel("Auto-Sensitivität")
        self.thr_val_lbl = QLabel("45%")
        self.thr_val_lbl.setStyleSheet("font-family: Consolas; color: #E5E7EB; font-weight: 600; background: transparent;")
        thr_hdr.addWidget(self.thr_title_lbl, 1)
        thr_hdr.addWidget(self.thr_val_lbl)
        lay.addLayout(thr_hdr)

        self.thr_slider = QSlider(Qt.Horizontal)
        self.thr_slider.valueChanged.connect(self._on_thr_slider_changed)
        lay.addWidget(self.thr_slider)

        # Full-Auto live ATK/REL status bar (matte obsidian pill)
        self.full_auto_env_lbl = QLabel("ATK 22 ms • REL 180 ms")
        self.full_auto_env_lbl.setStyleSheet(
            "background-color: #0E0F12; border: 1px solid #1E2026; border-radius: 9px; padding: 7px 11px; "
            "font-family: Consolas; font-size: 11.5px; color: #C8CDD6;"
        )
        lay.addWidget(self.full_auto_env_lbl)

        # Manual Attack / Release sliders
        self.env_sliders_container = QWidget()
        env_lay = QVBoxLayout(self.env_sliders_container)
        env_lay.setContentsMargins(0, 0, 0, 0)
        env_lay.setSpacing(6)

        atk_hdr = QHBoxLayout()
        self.atk_title_lbl = QLabel("Attack (Ansprechzeit)")
        atk_hdr.addWidget(self.atk_title_lbl, 1)
        self.atk_val_lbl = QLabel("25 ms")
        self.atk_val_lbl.setStyleSheet("font-family: Consolas; color: #E5E7EB; font-weight: 600; background: transparent;")
        atk_hdr.addWidget(self.atk_val_lbl)
        env_lay.addLayout(atk_hdr)

        self.atk_slider = QSlider(Qt.Horizontal)
        self.atk_slider.setObjectName("BlueSlider")
        self.atk_slider.setRange(int(MIN_ATTACK_MS), int(MAX_ATTACK_MS))
        self.atk_slider.valueChanged.connect(self._on_attack_changed)
        env_lay.addWidget(self.atk_slider)

        rel_hdr = QHBoxLayout()
        self.rel_title_lbl = QLabel("Release (Ausklingzeit)")
        rel_hdr.addWidget(self.rel_title_lbl, 1)
        self.rel_val_lbl = QLabel("180 ms")
        self.rel_val_lbl.setStyleSheet("font-family: Consolas; color: #E5E7EB; font-weight: 600; background: transparent;")
        rel_hdr.addWidget(self.rel_val_lbl)
        env_lay.addLayout(rel_hdr)

        self.rel_slider = QSlider(Qt.Horizontal)
        self.rel_slider.setRange(int(MIN_RELEASE_MS), int(MAX_RELEASE_MS))
        self.rel_slider.valueChanged.connect(self._on_release_changed)
        env_lay.addWidget(self.rel_slider)

        lay.addWidget(self.env_sliders_container)

        # Smart Haptics DSP Enhancers (Onset/Drop Boost, Stabilizer, Explosion Aftershock)
        sh_box = QFrame()
        sh_box.setObjectName("InnerBox")
        sh_lay = QVBoxLayout(sh_box)
        sh_lay.setContentsMargins(12, 10, 12, 10)
        sh_lay.setSpacing(6)
        sh_hdr = QHBoxLayout()
        sh_lbl = QLabel("SMART HAPTICS (DSP)")
        sh_lbl.setObjectName("SectionTitle")
        sh_hdr.addWidget(sh_lbl, 1)
        self.smart_adv_btn = QPushButton("⚙")
        self.smart_adv_btn.setObjectName("Chip")
        self.smart_adv_btn.setFixedSize(28, 24)
        self.smart_adv_btn.setToolTip("Advanced Smart Haptics DSP settings")
        self.smart_adv_btn.clicked.connect(self._on_toggle_smart_adv_panel)
        sh_hdr.addWidget(self.smart_adv_btn)
        sh_lay.addLayout(sh_hdr)

        sh_row = QHBoxLayout()
        sh_row.setSpacing(6)
        self.onset_boost_btn = QPushButton("Onset / Drop")
        self.onset_boost_btn.setObjectName("Chip")
        self.onset_boost_btn.setToolTip("Detects sudden kick/drop transients via spectral flux for harder drops")
        self.onset_boost_btn.clicked.connect(self._on_onset_boost_toggle)
        sh_row.addWidget(self.onset_boost_btn, 1)

        self.stabilizer_btn = QPushButton("Stabilizer")
        self.stabilizer_btn.setObjectName("Chip")
        self.stabilizer_btn.setToolTip("Normalizes haptic punch across quiet and loud tracks")
        self.stabilizer_btn.clicked.connect(self._on_stabilizer_toggle)
        sh_row.addWidget(self.stabilizer_btn, 1)

        self.aftershock_btn = QPushButton("Aftershock")
        self.aftershock_btn.setObjectName("Chip")
        self.aftershock_btn.setToolTip("Extends a decaying rumble tail after huge sub-bass explosions")
        self.aftershock_btn.clicked.connect(self._on_aftershock_toggle)
        sh_row.addWidget(self.aftershock_btn, 1)
        sh_lay.addLayout(sh_row)

        # Collapsible Advanced Smart Haptics DSP tuning panel
        self.smart_adv_panel = QWidget()
        adv_lay = QVBoxLayout(self.smart_adv_panel)
        adv_lay.setContentsMargins(0, 6, 0, 2)
        adv_lay.setSpacing(5)

        def _adv_row(title: str, lo: int, hi: int, val: int, fmt: str, cb):
            r_hdr = QHBoxLayout()
            l_t = QLabel(title)
            l_t.setObjectName("Muted")
            l_v = QLabel(fmt)
            l_v.setStyleSheet("font-family: Consolas; font-size: 11px; color: #E5E7EB; background: transparent;")
            r_hdr.addWidget(l_t, 1)
            r_hdr.addWidget(l_v)
            adv_lay.addLayout(r_hdr)
            sl = QSlider(Qt.Horizontal)
            sl.setRange(lo, hi)
            sl.setValue(val)
            sl.valueChanged.connect(cb)
            adv_lay.addWidget(sl)
            return sl, l_v

        self.adv_onset_sens_sl, self.adv_onset_sens_lbl = _adv_row(
            "Onset Sensitivity", 5, 35, int(round(self.config.onset_sensitivity * 10)),
            f"{self.config.onset_sensitivity:.1f}", self._on_adv_smart_changed
        )
        self.adv_onset_str_sl, self.adv_onset_str_lbl = _adv_row(
            "Drop Boost Strength", 5, 35, int(round(self.config.onset_boost_strength)),
            f"+{int(round(self.config.onset_boost_strength))}%", self._on_adv_smart_changed
        )
        self.adv_stab_tgt_sl, self.adv_stab_tgt_lbl = _adv_row(
            "Stabilizer Target", 60, 100, int(round(self.config.stabilizer_target)),
            f"{int(round(self.config.stabilizer_target))}%", self._on_adv_smart_changed
        )
        self.adv_stab_gain_sl, self.adv_stab_gain_lbl = _adv_row(
            "Stabilizer Max Gain", 100, 200, int(round(self.config.stabilizer_max_gain * 100)),
            f"{self.config.stabilizer_max_gain:.2f}×", self._on_adv_smart_changed
        )
        self.adv_after_thr_sl, self.adv_after_thr_lbl = _adv_row(
            "Aftershock Trigger", 55, 90, int(round(self.config.aftershock_threshold)),
            f"{int(round(self.config.aftershock_threshold))}%", self._on_adv_smart_changed
        )
        self.adv_after_dec_sl, self.adv_after_dec_lbl = _adv_row(
            "Aftershock Decay", 150, 900, int(round(self.config.aftershock_decay_ms)),
            f"{int(round(self.config.aftershock_decay_ms))} ms", self._on_adv_smart_changed
        )
        adv_reset_btn = QPushButton("Reset Smart Defaults")
        adv_reset_btn.setObjectName("Chip")
        adv_reset_btn.clicked.connect(self._on_reset_smart_defaults)
        adv_lay.addWidget(adv_reset_btn)
        self.smart_adv_panel.hide()
        sh_lay.addWidget(self.smart_adv_panel)
        lay.addWidget(sh_box)

        # Crusher Bass Wheel assignment box (In Development — OFF by default)
        wheel_box = QFrame()
        wheel_box.setObjectName("InnerBox")
        w_lay = QVBoxLayout(wheel_box)
        w_lay.setContentsMargins(12, 10, 12, 10)
        w_lay.setSpacing(6)
        w_hdr = QHBoxLayout()
        self.wheel_title_lbl = QLabel("Crusher Bass-Regler (In Development)")
        self.wheel_title_lbl.setStyleSheet("font-weight: 600; font-size: 12px; color: #D1D5DB; background: transparent;")
        w_hdr.addWidget(self.wheel_title_lbl, 1)
        self.wheel_toggle_btn = ToggleSwitch(self.config.wheel_control_enabled)
        self.wheel_toggle_btn.toggled.connect(lambda _c: self._on_wheel_toggle())
        w_hdr.addWidget(self.wheel_toggle_btn)
        w_lay.addLayout(w_hdr)

        self.wheel_hint_lbl = QLabel("")
        self.wheel_hint_lbl.setObjectName("Muted")
        w_lay.addWidget(self.wheel_hint_lbl)

        self.wheel_btn_container = QWidget()
        wb_row = QHBoxLayout(self.wheel_btn_container)
        wb_row.setContentsMargins(0, 0, 0, 0)
        wb_row.setSpacing(6)
        self.wheel_buttons: Dict[CrusherWheelAction, QPushButton] = {}
        for act in CrusherWheelAction:
            b = QPushButton(act.value)
            b.setObjectName("Chip")
            b.clicked.connect(lambda _=False, a=act: self._select_wheel_action(a))
            wb_row.addWidget(b, 1)
            self.wheel_buttons[act] = b
        w_lay.addWidget(self.wheel_btn_container)
        lay.addWidget(wheel_box)

        return card

    def _build_extras_audio_safety_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(18, 16, 18, 16)
        lay.setSpacing(12)

        self.extras_title_lbl = QLabel("EXTRAS & SAFETY")
        self.extras_title_lbl.setObjectName("SectionTitle")
        lay.addWidget(self.extras_title_lbl)

        # 1. DSP Bass Boost
        dsp_row = QHBoxLayout()
        dsp_row.setSpacing(12)
        dsp_row.addWidget(self._icon_badge("~"), 0, Qt.AlignTop)
        dsp_text = QVBoxLayout()
        dsp_text.setSpacing(2)
        self.dsp_boost_title_lbl = QLabel("DSP Bass Boost")
        self.dsp_boost_title_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        self.dsp_boost_desc_lbl = QLabel("Digital lift in the headset chip, separate from the Sensory Bass slider.")
        self.dsp_boost_desc_lbl.setObjectName("Muted")
        self.dsp_boost_desc_lbl.setWordWrap(True)
        dsp_text.addWidget(self.dsp_boost_title_lbl)
        dsp_text.addWidget(self.dsp_boost_desc_lbl)
        dsp_row.addLayout(dsp_text, 1)
        self.dsp_boost_btn = ToggleSwitch(self.config.dsp_bass_boost)
        self.dsp_boost_btn.toggled.connect(lambda _c: self._on_dsp_bass_boost_toggle())
        dsp_row.addWidget(self.dsp_boost_btn, 0, Qt.AlignVCenter)
        lay.addLayout(dsp_row)

        lay.addWidget(self._hairline())

        # 2. 3D Sound
        s3d_row = QHBoxLayout()
        s3d_row.setSpacing(12)
        s3d_row.addWidget(self._icon_badge("3D"), 0, Qt.AlignTop)
        s3d_text = QVBoxLayout()
        s3d_text.setSpacing(2)
        self.spatial_3d_title_lbl = QLabel("3D Sound")
        self.spatial_3d_title_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        self.spatial_3d_desc_lbl = QLabel("Wider stereo image, more out-of-head.")
        self.spatial_3d_desc_lbl.setObjectName("Muted")
        self.spatial_3d_desc_lbl.setWordWrap(True)
        s3d_text.addWidget(self.spatial_3d_title_lbl)
        s3d_text.addWidget(self.spatial_3d_desc_lbl)
        s3d_row.addLayout(s3d_text, 1)
        self.spatial_3d_btn = ToggleSwitch(self.config.spatial_3d_enabled)
        self.spatial_3d_btn.toggled.connect(lambda _c: self._on_spatial_3d_toggle())
        s3d_row.addWidget(self.spatial_3d_btn, 0, Qt.AlignVCenter)
        lay.addLayout(s3d_row)

        lay.addWidget(self._hairline())

        # 3. Gaming Mode
        gm_row = QHBoxLayout()
        gm_row.setSpacing(12)
        gm_row.addWidget(self._icon_badge("GM"), 0, Qt.AlignTop)
        gm_text = QVBoxLayout()
        gm_text.setSpacing(2)
        self.gaming_mode_title_lbl = QLabel("Gaming Mode")
        self.gaming_mode_title_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        self.gaming_mode_desc_lbl = QLabel("Ultra-fast explosion & gunshot impact (20–70 Hz) with voice chat & footsteps gated out.")
        self.gaming_mode_desc_lbl.setObjectName("Muted")
        self.gaming_mode_desc_lbl.setWordWrap(True)
        gm_text.addWidget(self.gaming_mode_title_lbl)
        gm_text.addWidget(self.gaming_mode_desc_lbl)
        gm_row.addLayout(gm_text, 1)
        self.gaming_mode_btn = ToggleSwitch(self.config.gaming_mode)
        self.gaming_mode_btn.toggled.connect(lambda _c: self._on_gaming_mode_toggle())
        gm_row.addWidget(self.gaming_mode_btn, 0, Qt.AlignVCenter)
        lay.addLayout(gm_row)

        lay.addWidget(self._hairline())

        # 4. Haptic Protection / Battery Saver
        prot_row = QHBoxLayout()
        prot_row.setSpacing(10)
        prot_text = QVBoxLayout()
        prot_text.setSpacing(2)
        self.haptic_prot_title_lbl = QLabel("Haptic Protection / Battery Saver")
        self.haptic_prot_title_lbl.setStyleSheet("font-weight: 600; font-size: 12px; color: #F3F4F6; background: transparent;")
        self.haptic_prot_desc_lbl = QLabel("Soft-limits sustained 20–45 Hz peaks & scales gain on low battery.")
        self.haptic_prot_desc_lbl.setObjectName("Muted")
        self.haptic_prot_desc_lbl.setWordWrap(True)
        prot_text.addWidget(self.haptic_prot_title_lbl)
        prot_text.addWidget(self.haptic_prot_desc_lbl)
        prot_row.addLayout(prot_text, 1)
        self.haptic_prot_btn = ToggleSwitch(self.config.haptic_protection_enabled)
        self.haptic_prot_btn.toggled.connect(lambda _c: self._on_haptic_protection_toggle())
        prot_row.addWidget(self.haptic_prot_btn, 0, Qt.AlignVCenter)
        lay.addLayout(prot_row)

        lay.addWidget(self._hairline())

        # 5. Auto-Profile Switching (Media / App Context)
        ctx_hdr = QHBoxLayout()
        ctx_hdr.setSpacing(10)
        ctx_text = QVBoxLayout()
        ctx_text.setSpacing(2)
        self.auto_ctx_title_lbl = QLabel("Auto-Profile (Media Context)")
        self.auto_ctx_title_lbl.setStyleSheet("font-weight: 600; font-size: 12px; color: #F3F4F6; background: transparent;")
        self.auto_ctx_status_lbl = QLabel("Switch preset by Music / Video / Voice")
        self.auto_ctx_status_lbl.setObjectName("Muted")
        ctx_text.addWidget(self.auto_ctx_title_lbl)
        ctx_text.addWidget(self.auto_ctx_status_lbl)
        ctx_hdr.addLayout(ctx_text, 1)
        self.auto_ctx_btn = ToggleSwitch(self.config.auto_context_enabled)
        self.auto_ctx_btn.toggled.connect(lambda _c: self._on_auto_context_toggle())
        ctx_hdr.addWidget(self.auto_ctx_btn, 0, Qt.AlignVCenter)
        lay.addLayout(ctx_hdr)

        self.ctx_combos: Dict[str, QComboBox] = {}
        self.ctx_map_widget = QWidget()
        ctx_grid = QGridLayout(self.ctx_map_widget)
        ctx_grid.setContentsMargins(0, 2, 0, 2)
        ctx_grid.setSpacing(6)
        for r_i, cat in enumerate(MediaContextCategory):
            lbl = QLabel(cat.value)
            lbl.setObjectName("Muted")
            cb = QComboBox()
            cb.currentIndexChanged.connect(lambda _i, k=cat.name: self._on_context_map_changed(k))
            ctx_grid.addWidget(lbl, r_i, 0)
            ctx_grid.addWidget(cb, r_i, 1)
            self.ctx_combos[cat.name] = cb
        lay.addWidget(self.ctx_map_widget)

        return card

    def _build_extras_creators_lab_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(18, 16, 18, 16)
        lay.setSpacing(12)

        # 1. Creators: User-Profile EQ Wizard & Visual Block Plugin Builder
        creators_title = QLabel("CREATORS & AUTOMATION")
        creators_title.setObjectName("SectionTitle")
        lay.addWidget(creators_title)

        self.wizard_title_lbl = QLabel("Sound Check / Profile Wizard")
        self.wizard_title_lbl.setStyleSheet("font-weight: 600; font-size: 12px; color: #F3F4F6; background: transparent;")
        lay.addWidget(self.wizard_title_lbl)
        creators_row = QHBoxLayout()
        creators_row.setSpacing(8)
        self.wizard_btn = QPushButton("Sound Check / Profile Wizard")
        self.wizard_btn.setObjectName("PrimaryBtn")
        self.wizard_btn.clicked.connect(self._on_open_profile_wizard)
        self.plugin_builder_btn = QPushButton("Visual Block Plugin Builder")
        self.plugin_builder_btn.setObjectName("Chip")
        self.plugin_builder_btn.clicked.connect(self._on_open_plugin_builder)
        creators_row.addWidget(self.wizard_btn, 1)
        creators_row.addWidget(self.plugin_builder_btn, 1)
        lay.addLayout(creators_row)

        lay.addWidget(self._hairline())

        # 2. Haptic Lab: Resonance/L-R Tester, Metronome & Timer, CS2 GSI / Webhook Telemetry
        hl_title = QLabel("HAPTIC LAB")
        hl_title.setObjectName("SectionTitle")
        lay.addWidget(hl_title)

        self.haptic_lab_status_lbl = QLabel("Smart Priority: 45 Hz")
        self.haptic_lab_status_lbl.setObjectName("Muted")
        lay.addWidget(self.haptic_lab_status_lbl)

        # 4a. Resonance & L/R Tester
        freq_row = QHBoxLayout()
        freq_lbl = QLabel("Test Hz")
        freq_lbl.setObjectName("Muted")
        self.test_freq_val_lbl = QLabel("45 Hz")
        self.test_freq_val_lbl.setStyleSheet("font-family: Consolas; font-weight: 600; color: #E5E7EB; background: transparent;")
        freq_row.addWidget(freq_lbl, 1)
        freq_row.addWidget(self.test_freq_val_lbl)
        lay.addLayout(freq_row)

        self.test_freq_slider = QSlider(Qt.Horizontal)
        self.test_freq_slider.setRange(20, 120)
        self.test_freq_slider.setValue(45)
        self.test_freq_slider.valueChanged.connect(lambda v: self.test_freq_val_lbl.setText(f"{v} Hz"))
        lay.addWidget(self.test_freq_slider)

        test_btns = QHBoxLayout()
        test_btns.setSpacing(6)
        b_pulse = QPushButton("Pulse")
        b_pulse.setObjectName("Chip")
        b_pulse.clicked.connect(
            lambda: self.haptic_lab.trigger_pulse(
                freq_hz=self.test_freq_slider.value(),
                pan=self.config.haptic_balance,
                label=f"Pulse {self.test_freq_slider.value()} Hz",
            )
        )
        b_sweep = QPushButton("Sweep")
        b_sweep.setObjectName("Chip")
        b_sweep.setToolTip("20 -> 120 Hz sweep to locate your headset's mechanical resonance peak")
        b_sweep.clicked.connect(
            lambda: self.haptic_lab.run_resonance_sweep(
                pan=self.config.haptic_balance,
                on_sweep_freq=lambda hz: self.signals.haptic_sweep_freq.emit(hz),
            )
        )
        b_lr = QPushButton("L / R")
        b_lr.setObjectName("Chip")
        b_lr.setToolTip("Tests Left then Right earcup at the selected frequency")
        b_lr.clicked.connect(lambda: self.haptic_lab.run_lr_stereo_test(freq_hz=self.test_freq_slider.value()))
        test_btns.addWidget(b_pulse, 1)
        test_btns.addWidget(b_sweep, 1)
        test_btns.addWidget(b_lr, 1)
        lay.addLayout(test_btns)

        # Live Sweep Frequency Bar (visible while sweep is running)
        self.sweep_live_lbl = QLabel("")
        self.sweep_live_lbl.setStyleSheet("font-family: Consolas; font-size: 13px; font-weight: 700; color: #F59E0B; background: transparent;")
        self.sweep_live_lbl.hide()
        lay.addWidget(self.sweep_live_lbl)
        self.sweep_bar = QProgressBar()
        self.sweep_bar.setRange(20, 120)
        self.sweep_bar.setValue(20)
        self.sweep_bar.setTextVisible(False)
        self.sweep_bar.setFixedHeight(6)
        self.sweep_bar.hide()
        lay.addWidget(self.sweep_bar)

        # Left / Right Haptic Bass Balance (-100 L .. 0 Center .. +100 R)
        bal_row = QHBoxLayout()
        bal_lbl = QLabel("L / R Haptic Balance")
        bal_lbl.setObjectName("Muted")
        self.haptic_bal_val_lbl = QLabel("Center")
        self.haptic_bal_val_lbl.setStyleSheet("font-family: Consolas; font-size: 11.5px; font-weight: 600; color: #E5E7EB; background: transparent;")
        bal_row.addWidget(bal_lbl, 1)
        bal_row.addWidget(self.haptic_bal_val_lbl)
        lay.addLayout(bal_row)

        self.haptic_bal_slider = QSlider(Qt.Horizontal)
        self.haptic_bal_slider.setRange(-100, 100)
        self.haptic_bal_slider.setValue(int(round(self.config.haptic_balance * 100)))
        self.haptic_bal_slider.valueChanged.connect(self._on_haptic_balance_changed)
        lay.addWidget(self.haptic_bal_slider)

        # 4b. Haptic Metronome & Countdown Timer
        metro_row = QHBoxLayout()
        metro_row.setSpacing(6)
        self.metro_bpm_lbl = QLabel("100 BPM")
        self.metro_bpm_lbl.setStyleSheet("font-family: Consolas; font-size: 11.5px; color: #D1D5DB; background: transparent;")
        self.metro_slider = QSlider(Qt.Horizontal)
        self.metro_slider.setRange(40, 180)
        self.metro_slider.setValue(100)
        self.metro_slider.valueChanged.connect(lambda v: self.metro_bpm_lbl.setText(f"{v} BPM"))
        self.metro_btn = QPushButton("Metronome")
        self.metro_btn.setObjectName("Chip")
        self.metro_btn.clicked.connect(self._on_metronome_toggle)
        metro_row.addWidget(self.metro_bpm_lbl)
        metro_row.addWidget(self.metro_slider, 1)
        metro_row.addWidget(self.metro_btn)
        lay.addLayout(metro_row)

        timer_row = QHBoxLayout()
        timer_row.setSpacing(5)
        self.timer_lbl = QLabel("Timer:")
        self.timer_lbl.setObjectName("Muted")
        timer_row.addWidget(self.timer_lbl)
        for mins in (1, 5, 10, 25):
            tb = QPushButton(f"{mins}m")
            tb.setObjectName("Chip")
            tb.clicked.connect(lambda _=False, m=mins: self.haptic_lab.start_timer(m, on_tick=lambda rem: self.signals.haptic_timer_tick.emit(rem)))
            timer_row.addWidget(tb)
        tb_stop = QPushButton("×")
        tb_stop.setObjectName("Chip")
        tb_stop.setToolTip("Stop timer")
        tb_stop.clicked.connect(self._on_stop_haptic_timer)
        timer_row.addWidget(tb_stop)
        lay.addLayout(timer_row)

        lay.addWidget(self._hairline())

        # 4c. Game Telemetry (CS2 GSI + Generic Local Webhook)
        tel_row = QHBoxLayout()
        tel_row.setSpacing(10)
        tel_text = QVBoxLayout()
        tel_text.setSpacing(2)
        tel_title = QLabel("Game Telemetry (CS2 / Webhook)")
        tel_title.setStyleSheet("font-weight: 600; font-size: 12px; color: #F3F4F6; background: transparent;")
        tel_desc = QLabel(f"http://{TELEMETRY_HOST}:{TELEMETRY_PORT} (/cs2, /haptic/pulse)")
        tel_desc.setObjectName("Muted")
        tel_desc.setWordWrap(True)
        tel_text.addWidget(tel_title)
        tel_text.addWidget(tel_desc)
        tel_row.addLayout(tel_text, 1)
        self.telemetry_btn = ToggleSwitch(self.config.game_telemetry_enabled)
        self.telemetry_btn.toggled.connect(lambda _c: self._on_telemetry_toggle())
        tel_row.addWidget(self.telemetry_btn, 0, Qt.AlignVCenter)
        lay.addLayout(tel_row)

        copy_cfg_btn = QPushButton("Copy CS2 GSI .cfg")
        copy_cfg_btn.setObjectName("Chip")
        copy_cfg_btn.clicked.connect(self._on_copy_cs2_cfg)
        lay.addWidget(copy_cfg_btn)

        return card

    def _build_app_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(18, 16, 18, 16)
        lay.setSpacing(12)

        self.app_card_title_lbl = QLabel("APP")
        self.app_card_title_lbl.setObjectName("SectionTitle")
        lay.addWidget(self.app_card_title_lbl)

        # 1. Start at Launch
        l_row = QHBoxLayout()
        l_row.setSpacing(10)
        l_text = QVBoxLayout()
        l_text.setSpacing(2)
        self.start_launch_title_lbl = QLabel("Start at Launch")
        self.start_launch_title_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        self.start_launch_desc_lbl = QLabel("Launches automatically when you sign in.")
        self.start_launch_desc_lbl.setObjectName("Muted")
        self.start_launch_desc_lbl.setWordWrap(True)
        l_text.addWidget(self.start_launch_title_lbl)
        l_text.addWidget(self.start_launch_desc_lbl)
        l_row.addLayout(l_text, 1)
        self.start_launch_btn = ToggleSwitch(self.config.start_at_launch)
        self.start_launch_btn.toggled.connect(lambda _c: self._on_start_at_launch_toggle())
        l_row.addWidget(self.start_launch_btn, 0, Qt.AlignVCenter)
        lay.addLayout(l_row)

        # 2. Open minimized
        m_row = QHBoxLayout()
        m_row.setSpacing(10)
        m_text = QVBoxLayout()
        m_text.setSpacing(2)
        self.start_min_title_lbl = QLabel("Open minimized")
        self.start_min_title_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        self.start_min_desc_lbl = QLabel("Skip this window at launch — lives quietly in the tray.")
        self.start_min_desc_lbl.setObjectName("Muted")
        self.start_min_desc_lbl.setWordWrap(True)
        m_text.addWidget(self.start_min_title_lbl)
        m_text.addWidget(self.start_min_desc_lbl)
        m_row.addLayout(m_text, 1)
        self.start_min_btn = ToggleSwitch(self.config.start_minimized)
        self.start_min_btn.toggled.connect(lambda _c: self._on_start_minimized_toggle())
        m_row.addWidget(self.start_min_btn, 0, Qt.AlignVCenter)
        lay.addLayout(m_row)

        # 3. Minimize to tray on close
        t_row = QHBoxLayout()
        t_row.setSpacing(10)
        t_text = QVBoxLayout()
        t_text.setSpacing(2)
        self.min_tray_title_lbl = QLabel("Minimize to tray on close")
        self.min_tray_title_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        self.min_tray_desc_lbl = QLabel("Keep live DSP, voice control & wheel running in background.")
        self.min_tray_desc_lbl.setObjectName("Muted")
        self.min_tray_desc_lbl.setWordWrap(True)
        t_text.addWidget(self.min_tray_title_lbl)
        t_text.addWidget(self.min_tray_desc_lbl)
        t_row.addLayout(t_text, 1)
        self.min_tray_btn = ToggleSwitch(self.config.minimize_to_tray_on_close)
        self.min_tray_btn.toggled.connect(lambda _c: self._on_minimize_to_tray_toggle())
        t_row.addWidget(self.min_tray_btn, 0, Qt.AlignVCenter)
        lay.addLayout(t_row)

        lay.addWidget(self._hairline())

        # Hardware metadata footer (matching EVO Companion bottom-right card)
        meta_grid = QGridLayout()
        meta_grid.setContentsMargins(0, 2, 0, 0)
        meta_grid.setVerticalSpacing(4)
        for row_i, (k_txt, v_txt) in enumerate((
            ("MODEL", "S6CAW"),
            ("CHIP", "AB1568 • FW 5.1.0"),
        )):
            kl = QLabel(k_txt)
            kl.setObjectName("MetaKey")
            vl = QLabel(v_txt)
            vl.setObjectName("MetaVal")
            vl.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
            meta_grid.addWidget(kl, row_i, 0)
            meta_grid.addWidget(vl, row_i, 1)

        addr_k = QLabel("ADDRESS")
        addr_k.setObjectName("MetaKey")
        self.meta_addr_val = QLabel(self.storage.load_last_mac() or "30:E1:AA:…")
        self.meta_addr_val.setObjectName("MetaVal")
        self.meta_addr_val.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
        meta_grid.addWidget(addr_k, 2, 0)
        meta_grid.addWidget(self.meta_addr_val, 2, 1)
        lay.addLayout(meta_grid)

        return card

    def _setup_tray(self) -> None:
        if not QSystemTrayIcon.isSystemTrayAvailable():
            return
        tray = QSystemTrayIcon(self)
        tray.setIcon(self.app_icon)
        tray.setToolTip("Crusher ANC 2 Companion")
        menu = QMenu(self)
        self.tray_bass_action = QAction("Bass: ON (Pause)", self)
        self.tray_bass_action.triggered.connect(self._on_pause_toggle)
        menu.addAction(self.tray_bass_action)

        self.tray_presets_menu = menu.addMenu("Switch Preset")
        menu.addSeparator()

        self.tray_show_action = QAction("Open Window", self)
        self.tray_show_action.triggered.connect(self._restore_from_tray)
        self.tray_quit_action = QAction("Quit", self)
        self.tray_quit_action.triggered.connect(self._quit_app)
        menu.addAction(self.tray_show_action)
        menu.addSeparator()
        menu.addAction(self.tray_quit_action)
        tray.setContextMenu(menu)
        tray.activated.connect(self._on_tray_activated)
        tray.show()
        self.tray_icon = tray
        self._rebuild_tray_presets_menu()

    def _rebuild_tray_presets_menu(self) -> None:
        if not hasattr(self, "tray_presets_menu") or self.tray_presets_menu is None:
            return
        self.tray_presets_menu.clear()
        for preset in self.storage.list_presets():
            act = QAction(preset.name, self)
            act.setCheckable(True)
            act.setChecked(preset.id == self.active_preset_id)
            act.triggered.connect(lambda _=False, p=preset: self._select_preset(p))
            self.tray_presets_menu.addAction(act)

    def _restore_from_tray(self) -> None:
        self.showNormal()
        self.raise_()
        self.activateWindow()

    def _on_tray_activated(self, reason: QSystemTrayIcon.ActivationReason) -> None:
        if reason in (QSystemTrayIcon.Trigger, QSystemTrayIcon.DoubleClick):
            if self.isVisible() and not self.isMinimized():
                self.hide()
            else:
                self._restore_from_tray()

    def _quit_app(self) -> None:
        self._force_quit = True
        self.close()

    def _build_on_device_eq_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(18, 16, 18, 16)
        lay.setSpacing(12)

        self.device_eq_lbl = QLabel("ON-DEVICE EQ")
        self.device_eq_lbl.setObjectName("SectionTitle")
        lay.addWidget(self.device_eq_lbl)

        eq_row = QHBoxLayout()
        eq_row.setSpacing(8)
        self.device_eq_buttons: Dict[int, QPushButton] = {}
        for idx, label in DEVICE_EQ_PRESETS:
            b = QPushButton(label)
            b.setObjectName("ModeTile")
            b.clicked.connect(lambda _=False, i=idx: self._on_device_eq_clicked(i))
            eq_row.addWidget(b, 1)
            self.device_eq_buttons[idx] = b
        lay.addLayout(eq_row)

        # Dedicated 5-Band Custom Hardware PEQ Studio + Custom EQ Presets
        self.custom_eq_box = QFrame()
        self.custom_eq_box.setObjectName("InnerBox")
        ceq_lay = QVBoxLayout(self.custom_eq_box)
        ceq_lay.setContentsMargins(14, 12, 14, 12)
        ceq_lay.setSpacing(10)

        ceq_hdr = QHBoxLayout()
        self.custom_eq_title_lbl = QLabel("Custom EQ (5-Band Headset DSP)")
        self.custom_eq_title_lbl.setStyleSheet("font-weight: 600; font-size: 12px; color: #E5E7EB; background: transparent;")
        ceq_hdr.addWidget(self.custom_eq_title_lbl, 1)

        self.custom_eq_flat_btn = QPushButton("Flatten")
        self.custom_eq_flat_btn.setObjectName("Chip")
        self.custom_eq_flat_btn.clicked.connect(self._on_flatten_custom_eq)
        ceq_hdr.addWidget(self.custom_eq_flat_btn)

        self.custom_eq_save_btn = QPushButton("+ Save")
        self.custom_eq_save_btn.setObjectName("Chip")
        self.custom_eq_save_btn.clicked.connect(self._on_save_custom_eq_preset)
        ceq_hdr.addWidget(self.custom_eq_save_btn)
        ceq_lay.addLayout(ceq_hdr)

        self.custom_eq_sliders: List[QSlider] = []
        self.custom_eq_val_labels: List[QLabel] = []
        for b_idx, b_lbl in enumerate(("60 Hz", "250 Hz", "1 kHz", "4 kHz", "12 kHz")):
            r = QHBoxLayout()
            r.setSpacing(10)
            fl = QLabel(b_lbl)
            fl.setFixedWidth(48)
            fl.setStyleSheet("font-family: Consolas; font-size: 11.5px; color: #7D828F; background: transparent;")
            sl = QSlider(Qt.Horizontal)
            sl.setRange(-24, 24)
            sl.setValue(int(round(self.custom_eq_gains[b_idx] * 2.0)))
            sl.valueChanged.connect(lambda val, i=b_idx: self._on_custom_eq_slider_moved(i, val / 2.0))
            sl.sliderReleased.connect(self._on_custom_eq_commit_to_headset)
            vl = QLabel(f"{self.custom_eq_gains[b_idx]:+.1f} dB")
            vl.setFixedWidth(56)
            vl.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
            vl.setStyleSheet("font-family: Consolas; font-size: 11.5px; font-weight: 600; color: #E5E7EB; background: transparent;")
            r.addWidget(fl)
            r.addWidget(sl, 1)
            r.addWidget(vl)
            ceq_lay.addLayout(r)
            self.custom_eq_sliders.append(sl)
            self.custom_eq_val_labels.append(vl)

        ceq_lay.addWidget(self._hairline())

        self.custom_eq_presets_grid = QGridLayout()
        self.custom_eq_presets_grid.setSpacing(6)
        ceq_lay.addLayout(self.custom_eq_presets_grid)
        self._rebuild_custom_eq_preset_buttons()

        lay.addWidget(self.custom_eq_box)
        return card

    def _build_headset_settings_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(16, 14, 16, 14)
        lay.setSpacing(10)

        self.headset_title_lbl = QLabel("Headset-Einstellungen")
        self.headset_title_lbl.setObjectName("SectionTitle")
        lay.addWidget(self.headset_title_lbl)

        self.headset_hint_lbl = QLabel("Mit Crusher ANC 2 verbinden, um ANC, EQ, Multipoint & Tasten zu steuern")
        self.headset_hint_lbl.setObjectName("Muted")
        self.headset_hint_lbl.setWordWrap(True)
        lay.addWidget(self.headset_hint_lbl)

        self.headset_body = QWidget()
        body = QVBoxLayout(self.headset_body)
        body.setContentsMargins(0, 0, 0, 0)
        body.setSpacing(10)

        # 1. ANC / Stay-Aware / Off + Level slider
        self.anc_section_lbl = QLabel("ANC & Stay-Aware (Talk-Through)")
        self.anc_section_lbl.setStyleSheet("font-weight: bold; font-size: 12px; background: transparent;")
        body.addWidget(self.anc_section_lbl)

        anc_row = QHBoxLayout()
        anc_row.setSpacing(6)
        self.anc_buttons: Dict[str, QPushButton] = {}
        for key, label in (("anc", "ANC"), ("stay_aware", "Stay-Aware"), ("off", "Off")):
            b = QPushButton(label)
            b.setObjectName("Chip")
            b.clicked.connect(lambda _=False, m=key: self._on_anc_mode_clicked(m))
            anc_row.addWidget(b, 1)
            self.anc_buttons[key] = b
        body.addLayout(anc_row)

        self.anc_level_container = QWidget()
        al_lay = QVBoxLayout(self.anc_level_container)
        al_lay.setContentsMargins(0, 0, 0, 0)
        al_lay.setSpacing(4)
        al_hdr = QHBoxLayout()
        self.anc_level_lbl = QLabel("ANC-Stärke")
        self.anc_level_val = QLabel("100%")
        self.anc_level_val.setStyleSheet("font-family: Consolas; color: #E5E7EB; font-weight: 600; background: transparent;")
        al_hdr.addWidget(self.anc_level_lbl, 1)
        al_hdr.addWidget(self.anc_level_val)
        al_lay.addLayout(al_hdr)
        self.anc_level_slider = QSlider(Qt.Horizontal)
        self.anc_level_slider.setObjectName("BlueSlider")
        self.anc_level_slider.setRange(0, 100)
        self.anc_level_slider.setValue(100)
        self.anc_level_slider.valueChanged.connect(self._on_anc_level_changed)
        al_lay.addWidget(self.anc_level_slider)
        body.addWidget(self.anc_level_container)

        # 2. Multipoint Pairing Toggle
        mp_box = QFrame()
        mp_box.setObjectName("InnerBox")
        mp_row = QHBoxLayout(mp_box)
        mp_row.setContentsMargins(12, 8, 12, 8)
        self.multipoint_lbl = QLabel("Multipoint-Verbindung (2 Geräte)")
        self.multipoint_lbl.setStyleSheet("font-weight: 600; font-size: 12px; color: #E5E7EB; background: transparent;")
        mp_row.addWidget(self.multipoint_lbl, 1)
        self.multipoint_btn = ToggleSwitch(self.multipoint_enabled)
        self.multipoint_btn.toggled.connect(lambda _c: self._on_multipoint_toggle())
        mp_row.addWidget(self.multipoint_btn)
        body.addWidget(mp_box)

        # 4. Button Mapping (Collapsible 12-Gesture Editor)
        bm_box = QFrame()
        bm_box.setObjectName("InnerBox")
        bm_lay = QVBoxLayout(bm_box)
        bm_lay.setContentsMargins(12, 8, 12, 8)
        bm_lay.setSpacing(6)
        bm_hdr = QHBoxLayout()
        self.button_map_lbl = QLabel("Tastenbelegung (12 Gesten)")
        self.button_map_lbl.setStyleSheet("font-weight: bold; font-size: 12px; background: transparent;")
        bm_hdr.addWidget(self.button_map_lbl, 1)
        self.button_map_toggle_btn = QPushButton("Anzeigen")
        self.button_map_toggle_btn.setObjectName("Chip")
        self.button_map_toggle_btn.clicked.connect(self._on_toggle_button_mapping)
        bm_hdr.addWidget(self.button_map_toggle_btn)
        bm_lay.addLayout(bm_hdr)

        self.button_map_container = QWidget()
        bm_grid = QGridLayout(self.button_map_container)
        bm_grid.setContentsMargins(0, 4, 0, 0)
        bm_grid.setSpacing(6)
        self.button_combos: Dict[str, QComboBox] = {}
        for row_idx, (btn_id, btn_label) in enumerate(HEADSET_BUTTONS):
            lbl = QLabel(btn_label)
            lbl.setObjectName("Muted")
            cb = QComboBox()
            cb.setStyleSheet(
                "QComboBox { background-color: #0E0F12; color: #E5E7EB; border: 1px solid #242730; "
                "border-radius: 6px; padding: 3px 8px; font-size: 11.5px; } "
                "QComboBox QAbstractItemView { background-color: #131417; color: #F3F4F6; "
                "selection-background-color: #2A2D35; }"
            )
            for act_id, act_label in HEADSET_BUTTON_ACTIONS:
                cb.addItem(act_label, act_id)
            cb.setCurrentIndex(len(HEADSET_BUTTON_ACTIONS) - 1)
            cb.currentIndexChanged.connect(lambda _idx, bid=btn_id, box=cb: self._on_button_mapping_changed(bid, box))
            bm_grid.addWidget(lbl, row_idx, 0)
            bm_grid.addWidget(cb, row_idx, 1)
            self.button_combos[btn_id] = cb
        self.button_map_container.hide()
        bm_lay.addWidget(self.button_map_container)
        body.addWidget(bm_box)

        self.headset_body.hide()
        lay.addWidget(self.headset_body)
        return card

    def _build_voice_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(18, 16, 18, 16)
        lay.setSpacing(10)

        hdr = QHBoxLayout()
        hdr.setSpacing(10)
        hdr.addWidget(self._icon_badge("♪"), 0, Qt.AlignTop)
        left = QVBoxLayout()
        left.setSpacing(2)
        self.voice_title_lbl = QLabel("Voice Control")
        self.voice_title_lbl.setStyleSheet("font-weight: 600; font-size: 12.5px; color: #F3F4F6; background: transparent;")
        self.voice_status_lbl = QLabel(
            "Deaktiviert (100 % offline über Ch. 11)"
            if self.vosk_manager.is_ready()
            else "Offline-Sprachmodell (~45 MB) einmalig laden"
        )
        self.voice_status_lbl.setObjectName("Muted")
        self.voice_status_lbl.setWordWrap(True)
        left.addWidget(self.voice_title_lbl)
        left.addWidget(self.voice_status_lbl)
        hdr.addLayout(left, 1)

        self.voice_toggle_btn = ToggleSwitch(self.voice_enabled)
        self.voice_toggle_btn.toggled.connect(lambda _c: self._on_voice_toggle())
        hdr.addWidget(self.voice_toggle_btn, 0, Qt.AlignVCenter)
        lay.addLayout(hdr)

        self.voice_dl_bar = QProgressBar()
        self.voice_dl_bar.setObjectName("BlueBar")
        self.voice_dl_bar.setRange(0, 100)
        self.voice_dl_bar.setTextVisible(False)
        self.voice_dl_bar.hide()
        lay.addWidget(self.voice_dl_bar)

        # Collapsible Command list (keeps right column calm like EVO Companion)
        self.voice_cmds_toggle = QPushButton("Show")
        self.voice_cmds_toggle.setObjectName("Chip")
        self.voice_cmds_toggle.clicked.connect(self._toggle_voice_cmds)
        lay.addWidget(self.voice_cmds_toggle)

        self.voice_cmd_box = QFrame()
        self.voice_cmd_box.setObjectName("InnerBox")
        cl = QVBoxLayout(self.voice_cmd_box)
        cl.setContentsMargins(12, 10, 12, 10)
        cl.setSpacing(4)
        self.voice_h1_lbl = QLabel("Direkt (ohne Wakeword)")
        self.voice_h1_lbl.setStyleSheet("color: #E5E7EB; font-weight: 600; font-size: 11.5px; background: transparent;")
        cl.addWidget(self.voice_h1_lbl)
        self.voice_d1_lbl = QLabel("„Pause“ / „Stopp“ • „Weiter“ • „Zurück“ • „Lauter“ / „Leiser“")
        self.voice_d1_lbl.setWordWrap(True)
        self.voice_d1_lbl.setObjectName("Muted")
        cl.addWidget(self.voice_d1_lbl)

        self.voice_h2_lbl = QLabel("Nach „Computer“ + Ding (5 s Fenster)")
        self.voice_h2_lbl.setStyleSheet("color: #C8CDD6; font-weight: 600; font-size: 11.5px; margin-top: 4px; background: transparent;")
        cl.addWidget(self.voice_h2_lbl)
        self.voice_d2_lbl = QLabel(
            "„Bass aus“ / „Bass an“ • „Auto EQ“ • „Full-Auto“ • „Only Subbass“ • „Tiefbass“ • "
            "„Kick-Bass“ • „Kick-Punch“ • „Mid-Bass“ • „Warm“ • „Balanced“ • „Spotify“"
        )
        self.voice_d2_lbl.setWordWrap(True)
        self.voice_d2_lbl.setObjectName("Muted")
        cl.addWidget(self.voice_d2_lbl)
        self.voice_cmd_box.hide()
        lay.addWidget(self.voice_cmd_box)

        return card

    def _toggle_voice_cmds(self) -> None:
        s = get_strings(self.config.language)
        vis = not self.voice_cmd_box.isVisible()
        self.voice_cmd_box.setVisible(vis)
        self.voice_cmds_toggle.setText(s["btn_hide"] if vis else s["btn_show"])

    def _build_presets_card(self) -> QFrame:
        card = self._card()
        lay = QVBoxLayout(card)
        lay.setContentsMargins(16, 14, 16, 14)
        lay.setSpacing(8)

        hdr = QHBoxLayout()
        self.presets_title_lbl = QLabel("Presets")
        self.presets_title_lbl.setObjectName("SectionTitle")
        hdr.addWidget(self.presets_title_lbl, 1)

        self.save_preset_btn = QPushButton("+ Speichern")
        self.save_preset_btn.setObjectName("Chip")
        self.save_preset_btn.clicked.connect(self._on_save_preset)
        hdr.addWidget(self.save_preset_btn)
        lay.addLayout(hdr)

        # Preset Import / Export row (Profile Wizard is exclusively in Extras)
        io_row = QHBoxLayout()
        io_row.setSpacing(6)
        self.export_preset_btn = QPushButton("Export")
        self.export_preset_btn.setObjectName("Chip")
        self.export_preset_btn.clicked.connect(self._on_export_preset_dialog)
        self.import_preset_btn = QPushButton("Import")
        self.import_preset_btn.setObjectName("Chip")
        self.import_preset_btn.clicked.connect(self._on_import_preset_dialog)
        io_row.addWidget(self.export_preset_btn, 1)
        io_row.addWidget(self.import_preset_btn, 1)
        lay.addLayout(io_row)

        self.presets_grid = QGridLayout()
        self.presets_grid.setSpacing(6)
        lay.addLayout(self.presets_grid)
        self._rebuild_preset_buttons()

        return card

    # ------------------------------------------------------------------ Actions
    def _on_language_changed(self, index: int) -> None:
        raw = self.lang_combo.itemData(index)
        try:
            lang = raw if isinstance(raw, AppLanguage) else AppLanguage[str(raw)]
        except KeyError:
            return
        if lang == self.config.language:
            return
        self.config.language = lang
        self._commit_config()
        self._apply_language()

    def _apply_language(self) -> None:
        s = get_strings(self.config.language)
        if not self.bt.is_connected:
            self.status_label.setText(s["status_disconnected"])
            self.connect_btn.setText(s["btn_connect"])
        else:
            self.connect_btn.setText(s["btn_disconnect"])
        self.mac_input.setPlaceholderText(s["mac_placeholder"])
        self.scan_btn.setText(s["btn_scan"])
        self.bass_control_toggle.setChecked(not self.is_paused)
        self.spectrum_title_lbl.setText(s["spectrum_title"])
        self.edit_boost_btn.setText(s["btn_boost"])
        self.edit_thr_btn.setText(s["btn_threshold"])
        self.sliders_toggle_btn.setText(
            s["btn_sliders_hide"] if self.eq_sliders_container.isVisible() else s["btn_sliders"]
        )
        self.tuning_title_lbl.setText(s["tuning_title"])
        self.recal_btn.setText(s["btn_recalibrate"])
        self.mode_buttons[BassControlMode.FULL_AUTO].setText(s["mode_full_auto"])
        self.mode_buttons[BassControlMode.AUTO_THRESHOLD].setText(s["mode_auto_thr"])
        self.mode_buttons[BassControlMode.MANUAL].setText(s["mode_manual"])
        self.thr_mode_hint_lbl.setText(s["thr_mode_hint"])
        self.atk_title_lbl.setText(s["attack_label"])
        self.rel_title_lbl.setText(s["release_label"])
        self.wheel_title_lbl.setText(s["wheel_title"])
        self.wheel_toggle_btn.setChecked(self.config.wheel_control_enabled)
        self.wheel_buttons[CrusherWheelAction.CYCLE_AUTO_PROFILES].setText(s["wheel_modes"])
        self.wheel_buttons[CrusherWheelAction.VOLUME].setText(s["wheel_volume"])
        self.wheel_buttons[CrusherWheelAction.AUTO_SENSITIVITY].setText(s["wheel_sens"])
        self.wheel_hint_lbl.setText(
            s["wheel_manual_hint"]
            if self.config.control_mode == BassControlMode.MANUAL
            else s["wheel_auto_hint"]
        )
        self.voice_title_lbl.setText(s["voice_title"])
        self.voice_toggle_btn.setChecked(self.voice_enabled)
        self.voice_cmds_toggle.setText(
            s["btn_hide"] if self.voice_cmd_box.isVisible() else s["btn_show"]
        )
        if not self.voice_enabled:
            self.voice_status_lbl.setText(
                s["voice_disabled"] if self.vosk_manager.is_ready() else s["voice_missing"]
            )
        else:
            if not self.bt.is_connected:
                self.voice_status_lbl.setText(s["voice_waiting_bt"])
        self.voice_h1_lbl.setText(s["voice_cat_direct"])
        self.voice_d1_lbl.setText(s["voice_cat_direct_desc"])
        self.voice_h2_lbl.setText(s["voice_cat_wake"])
        self.voice_d2_lbl.setText(s["voice_cat_wake_desc"])
        self.presets_title_lbl.setText(s["presets_title"])
        self.save_preset_btn.setText(s["btn_save_preset"])
        self.headset_title_lbl.setText(s["headset_title"])
        self.headset_hint_lbl.setText(s["headset_connect_hint"])
        self.anc_section_lbl.setText(s["anc_section"])
        self.anc_level_lbl.setText(
            s["stay_aware_level"] if self.anc_mode == "stay_aware" else s["anc_level"]
        )
        self.device_eq_lbl.setText(s["device_eq"])
        self.custom_eq_title_lbl.setText(s["custom_eq_title"])
        self.custom_eq_flat_btn.setText(s["btn_flatten"])
        self.custom_eq_save_btn.setText(s["btn_save_preset"])
        self.multipoint_lbl.setText(s["multipoint_label"])
        self.multipoint_btn.setChecked(self.multipoint_enabled)
        self.button_map_lbl.setText(s["button_mapping"])
        self.button_map_toggle_btn.setText(
            s["btn_hide"] if self.button_map_container.isVisible() else s["btn_show"]
        )
        self.extras_title_lbl.setText(s["extras_title"])
        self.dsp_boost_title_lbl.setText(s["dsp_bass_boost_title"])
        self.dsp_boost_desc_lbl.setText(s["dsp_bass_boost_desc"])
        self.spatial_3d_title_lbl.setText(s["spatial_3d_title"])
        if self.config.spatial_3d_enabled and self.spatial_backend_label:
            self.spatial_3d_desc_lbl.setText(f"{s['spatial_3d_desc']} ({self.spatial_backend_label})")
        else:
            self.spatial_3d_desc_lbl.setText(s["spatial_3d_desc"])
        self.gaming_mode_title_lbl.setText(s["gaming_mode_title"])
        self.gaming_mode_desc_lbl.setText(s["gaming_mode_desc"])
        self.app_card_title_lbl.setText(s["app_card_title"])
        self.start_launch_title_lbl.setText(s["start_at_launch_title"])
        self.start_launch_desc_lbl.setText(s["start_at_launch_desc"])
        self.start_min_title_lbl.setText(s["start_minimized_title"])
        self.start_min_desc_lbl.setText(s["start_minimized_desc"])
        if hasattr(self, "plugin_builder_btn"):
            self.plugin_builder_btn.setText(
                f"{s['plugin_builder_title']} ({sum(1 for r in self.plugins if r.enabled)}/{len(self.plugins)})"
            )
        if self.tray_icon is not None:
            self.tray_show_action.setText(s["tray_show"])
            self.tray_quit_action.setText(s["tray_quit"])

    def _on_scan_clicked(self) -> None:
        s = get_strings(self.config.language)
        self.status_label.setText(s["status_scanning"])
        def _scan():
            found = discover_paired_crusher_devices()
            if found:
                self.signals.bt_state.emit("found", f"{found[0].name}|{found[0].mac}")
            else:
                self.signals.bt_state.emit("error", s["status_not_found"])
        threading.Thread(target=_scan, daemon=True).start()

    def _try_auto_connect(self) -> None:
        if self._user_manually_disconnected or self.bt.is_connected or self._auto_connect_busy:
            return
        self._auto_connect_busy = True
        saved_mac = self.mac_input.text().strip()

        def _worker():
            try:
                target_mac = saved_mac
                if not target_mac:
                    found = discover_paired_crusher_devices()
                    if found:
                        target_mac = found[0].mac
                if target_mac and not self.bt.is_connected and not self._user_manually_disconnected:
                    self.bt.connect(target_mac)
            finally:
                self._auto_connect_busy = False

        threading.Thread(target=_worker, daemon=True).start()

    def _on_connect_toggle(self) -> None:
        if self.bt.is_connected:
            self._user_manually_disconnected = True
            threading.Thread(target=self.bt.disconnect, daemon=True).start()
            return
        self._user_manually_disconnected = False
        mac = self.mac_input.text().strip()
        if mac:
            self.storage.save_last_mac(mac)
        threading.Thread(target=self.bt.connect, args=(mac or None,), daemon=True).start()

    def _set_bass_control_enabled(self, enabled: bool) -> None:
        self.is_paused = not bool(enabled)
        self.bass_control_toggle.setChecked(not self.is_paused)
        if self.is_paused:
            self.engine.reset_envelope()
            self.bt.set_crusher_enabled(False)
        else:
            self.bt.set_crusher_enabled(True)
        if hasattr(self, "tray_bass_action"):
            self.tray_bass_action.setText("Bass Control: Off" if self.is_paused else "Bass Control: On")

    def _on_pause_toggle(self) -> None:
        self._set_bass_control_enabled(self.is_paused)

    def _toggle_eq_sliders(self) -> None:
        s = get_strings(self.config.language)
        vis = not self.eq_sliders_container.isVisible()
        self.eq_sliders_container.setVisible(vis)
        self.sliders_toggle_btn.setText(s["btn_sliders_hide"] if vis else s["btn_sliders"])

    def _set_canvas_edit_target(self, target: str) -> None:
        self._canvas_edit_target = "threshold" if target == "threshold" else "boost"
        self.canvas.set_edit_target(self._canvas_edit_target)
        self._refresh_all_controls()
        self._tick_ui()

    def _on_curve_point_dragged(self, idx: int, boost: float) -> None:
        if self.config.is_full_auto_active and self.latest_frame is not None:
            pts = [FrequencyControlPoint(p.frequency_hz, p.boost_percent) for p in self.latest_frame.effective_control_points]
            self.config.control_mode = BassControlMode.AUTO_THRESHOLD
        else:
            pts = list(self.config.control_points)
        if 0 <= idx < len(pts):
            pts[idx] = FrequencyControlPoint(pts[idx].frequency_hz, boost)
            self.config.control_points = pts
            self.active_preset_id = None
            self._commit_config()

    def _on_threshold_point_dragged(self, idx: int, thr_db: float) -> None:
        if self.config.is_auto_threshold_active and self.latest_frame is not None:
            pts = [FrequencyControlPoint(p.frequency_hz, p.boost_percent) for p in self.latest_frame.effective_threshold_points]
            self.config.control_mode = BassControlMode.MANUAL
        else:
            pts = list(self.config.threshold_points)
        if 0 <= idx < len(pts):
            clamped = max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, thr_db))
            pts[idx] = FrequencyControlPoint(pts[idx].frequency_hz, clamped)
            self.config.threshold_points = pts
            self.config.threshold_db = sum(p.boost_percent for p in pts) / len(pts)
            self.active_preset_id = None
            self._commit_config()

    def _on_eq_slider_changed(self, idx: int, boost: float) -> None:
        if self.sender() is not None and not self.sender().hasFocus():
            return
        self._on_curve_point_dragged(idx, boost)

    def _select_mode(self, mode: BassControlMode) -> None:
        self.config.control_mode = mode
        if mode == BassControlMode.FULL_AUTO:
            self.engine.on_new_song_detected()
        self.active_preset_id = None
        self._commit_config()

    def _select_auto_profile(self, profile: AutoBassProfile) -> None:
        self.config.control_mode = BassControlMode.FULL_AUTO
        self.config.auto_profile = profile
        self.active_preset_id = None
        self._commit_config()

    def _select_threshold_mode(self, thr_mode: ThresholdMode) -> None:
        self.config.threshold_mode = thr_mode
        if not self.config.is_auto_threshold_active:
            self.config.control_mode = BassControlMode.AUTO_THRESHOLD
        self.active_preset_id = None
        self._commit_config()

    def _on_wheel_toggle(self) -> None:
        self.config.wheel_control_enabled = not self.config.wheel_control_enabled
        self._commit_config()
        self._apply_language()

    def _select_wheel_action(self, action: CrusherWheelAction) -> None:
        self.config.wheel_action = action
        self._commit_config()

    def _on_thr_slider_changed(self, val: int) -> None:
        if self.config.is_auto_threshold_active:
            self.config.auto_threshold_sensitivity = val / 100.0
        else:
            # Shift all 10 multipoint threshold points uniformly by the master delta
            delta = float(val) - self.config.threshold_db
            self.config.threshold_points = [
                FrequencyControlPoint(
                    p.frequency_hz,
                    max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, p.boost_percent + delta)),
                )
                for p in self.config.threshold_points
            ]
            self.config.threshold_db = float(val)
        self.active_preset_id = None
        self._commit_config()

    def _on_attack_changed(self, val: int) -> None:
        self.config.attack_ms = float(val)
        self.active_preset_id = None
        self._commit_config()

    def _on_release_changed(self, val: int) -> None:
        self.config.release_ms = float(val)
        self.active_preset_id = None
        self._commit_config()

    def _on_save_preset(self) -> None:
        s = get_strings(self.config.language)
        name, ok = QInputDialog.getText(self, s["save_preset_title"], s["save_preset_prompt"])
        if ok and name.strip():
            saved = self.storage.add_custom_preset(name.strip(), self.config)
            self.active_preset_id = saved.id
            self._rebuild_preset_buttons()

    def _on_open_profile_wizard(self) -> None:
        s = get_strings(self.config.language)
        dlg = ProfileWizardDialog(
            base_config=self.config,
            haptic_lab=self.haptic_lab,
            on_preview_config=lambda cfg: self.engine.update_config(cfg),
            on_save_preset=self._on_wizard_save_preset,
            get_live_level=lambda: self._last_sent_level,
            strings=s,
            parent=self,
        )
        dlg.exec()

    def _on_wizard_save_preset(self, name: str, cfg: BassEngineConfig) -> None:
        merged = self.config.applying_preset_tuning(cfg)
        saved = self.storage.add_custom_preset(name, merged)
        self.config = merged
        self.active_preset_id = saved.id
        self._commit_config()

    def _on_export_preset_dialog(self) -> None:
        s = get_strings(self.config.language)
        presets = self.storage.list_presets()
        dlg = QDialog(self)
        dlg.setWindowTitle(s.get("preset_export_title", "Export Presets"))
        dlg.setMinimumWidth(520)
        lay = QVBoxLayout(dlg)
        lay.setSpacing(10)

        sel_row = QHBoxLayout()
        sel_row.addWidget(QLabel(s.get("preset_select_export", "Select presets to export:")), 1)
        b_all = QPushButton(s.get("btn_select_all", "Select All"))
        b_all.setObjectName("Chip")
        b_none = QPushButton(s.get("btn_clear", "Clear"))
        b_none.setObjectName("Chip")
        sel_row.addWidget(b_all)
        sel_row.addWidget(b_none)
        lay.addLayout(sel_row)

        checks: List[Tuple[QCheckBox, BassPreset]] = []
        chk_container = QWidget()
        chk_lay = QVBoxLayout(chk_container)
        chk_lay.setContentsMargins(0, 0, 0, 0)
        chk_lay.setSpacing(4)
        for p in presets:
            cb = QCheckBox(p.name)
            cb.setChecked(p.id == self.active_preset_id or (self.active_preset_id is None and len(checks) == 0))
            chk_lay.addWidget(cb)
            checks.append((cb, p))
        lay.addWidget(chk_container)

        lay.addWidget(QLabel(s.get("preset_share_code_lbl", "Share Code (Base64):")))
        code_box = QPlainTextEdit()
        code_box.setReadOnly(True)
        code_box.setFixedHeight(84)
        lay.addWidget(code_box)

        qr_lbl = QLabel("")
        qr_lbl.setAlignment(Qt.AlignCenter)
        qr_lbl.hide()
        lay.addWidget(qr_lbl)

        state_holder = {"code": "", "json": "", "chosen": []}

        def _refresh_export() -> None:
            chosen = [p for cb, p in checks if cb.isChecked()]
            state_holder["chosen"] = chosen
            if not chosen:
                state_holder["code"] = ""
                state_holder["json"] = ""
                code_box.setPlainText("")
                qr_lbl.hide()
                return
            code = export_presets_share_code(chosen)
            jtxt = export_presets_json(chosen)
            state_holder["code"] = code
            state_holder["json"] = jtxt
            code_box.setPlainText(code)
            if qr_lbl.isVisible():
                try:
                    qr_lbl.setPixmap(render_qr_pixmap(code, 230))
                except Exception as exc:
                    qr_lbl.setText(str(exc))

        for cb, _p in checks:
            cb.toggled.connect(lambda _c: _refresh_export())
        b_all.clicked.connect(lambda: [cb.setChecked(True) for cb, _ in checks])
        b_none.clicked.connect(lambda: [cb.setChecked(False) for cb, _ in checks])
        _refresh_export()

        row = QHBoxLayout()
        b_copy = QPushButton(s.get("btn_copy_code", "Copy Share Code"))
        b_copy.setObjectName("PrimaryBtn")
        b_copy.clicked.connect(lambda: QApplication.clipboard().setText(state_holder["code"]) if state_holder["code"] else None)
        b_json = QPushButton(s.get("btn_save_json", "Save .json"))
        b_json.setObjectName("Chip")

        def _save_json() -> None:
            if not state_holder["json"]:
                return
            chosen = state_holder["chosen"]
            base = chosen[0].name.replace(" ", "_") if len(chosen) == 1 else "crusher_presets_pack"
            path, _ = QFileDialog.getSaveFileName(dlg, s.get("btn_save_json", "Save .json"), f"{base}.json", "JSON (*.json)")
            if path:
                Path(path).write_text(state_holder["json"], encoding="utf-8")

        b_json.clicked.connect(_save_json)

        b_qr = QPushButton(s.get("btn_show_qr", "QR Code"))
        b_qr.setObjectName("Chip")

        def _toggle_qr() -> None:
            if qr_lbl.isVisible():
                qr_lbl.hide()
                b_qr.setText(s.get("btn_show_qr", "QR Code"))
            else:
                code = state_holder["code"]
                if not code:
                    return
                try:
                    qr_lbl.setPixmap(render_qr_pixmap(code, 230))
                except Exception as exc:
                    qr_lbl.setText(str(exc))
                qr_lbl.show()
                b_qr.setText(s.get("btn_hide_qr", "Hide QR"))

        b_qr.clicked.connect(_toggle_qr)
        b_close = QPushButton(s.get("btn_close", "Close"))
        b_close.setObjectName("Chip")
        b_close.clicked.connect(dlg.accept)
        row.addWidget(b_copy)
        row.addWidget(b_json)
        row.addWidget(b_qr)
        row.addStretch(1)
        row.addWidget(b_close)
        lay.addLayout(row)
        dlg.exec()

    def _on_import_preset_dialog(self) -> None:
        s = get_strings(self.config.language)
        dlg = QDialog(self)
        dlg.setWindowTitle(s.get("preset_import_title", "Import Preset (Share Code or JSON)"))
        dlg.setMinimumWidth(500)
        lay = QVBoxLayout(dlg)
        lay.setSpacing(10)
        lay.addWidget(QLabel(s.get("preset_import_hint", "Paste a CRUSHER1 / CRUSHER_PACK1 share code or load a .json file:")))
        inp = QPlainTextEdit()
        inp.setFixedHeight(110)
        lay.addWidget(inp)

        preview_lbl = QLabel("")
        preview_lbl.setObjectName("Muted")
        preview_lbl.setWordWrap(True)
        lay.addWidget(preview_lbl)

        parsed_holder: List[Optional[List[BassPreset]]] = [None]
        b_apply = QPushButton(s.get("btn_import_apply", "Import & Apply"))
        b_apply.setObjectName("PrimaryBtn")
        b_apply.setEnabled(False)

        def _validate() -> None:
            presets, err = import_presets_from_string(inp.toPlainText())
            parsed_holder[0] = presets
            if presets:
                preview_lbl.setStyleSheet("color: #34D399; font-family: Consolas; font-size: 11.5px;")
                lines = [
                    f"{p.name} | THR {p.config.threshold_db:.1f} dB | ATK {p.config.attack_ms:.0f} ms | REL {p.config.release_ms:.0f} ms"
                    for p in presets[:6]
                ]
                if len(presets) > 6:
                    lines.append(f"+{len(presets) - 6} more presets")
                preview_lbl.setText("\n".join(lines))
                b_apply.setEnabled(True)
            else:
                preview_lbl.setStyleSheet("color: #F87171; font-size: 11.5px;")
                preview_lbl.setText(err or "Invalid preset")
                b_apply.setEnabled(False)

        inp.textChanged.connect(_validate)

        def _load_file() -> None:
            path, _ = QFileDialog.getOpenFileName(dlg, "Open Preset JSON", "", "JSON (*.json);;All Files (*)")
            if path:
                inp.setPlainText(Path(path).read_text(encoding="utf-8"))

        def _do_import() -> None:
            plist = parsed_holder[0]
            if plist:
                first_saved = None
                for p in plist:
                    saved = self.storage.add_custom_preset(p.name, p.config)
                    if first_saved is None:
                        first_saved = saved
                if first_saved is not None:
                    self._select_preset(first_saved)
                dlg.accept()

        b_apply.clicked.connect(_do_import)
        row = QHBoxLayout()
        b_file = QPushButton(s.get("btn_load_json", "Load .json"))
        b_file.setObjectName("Chip")
        b_file.clicked.connect(_load_file)
        b_cancel = QPushButton(s.get("btn_cancel", "Cancel"))
        b_cancel.setObjectName("Chip")
        b_cancel.clicked.connect(dlg.reject)
        row.addWidget(b_file)
        row.addStretch(1)
        row.addWidget(b_cancel)
        row.addWidget(b_apply)
        lay.addLayout(row)
        dlg.exec()

    def _on_haptic_protection_toggle(self) -> None:
        self.config.haptic_protection_enabled = not self.config.haptic_protection_enabled
        self._commit_config()

    def _on_auto_context_toggle(self) -> None:
        self.config.auto_context_enabled = not self.config.auto_context_enabled
        self._last_auto_context_cat = None
        self._commit_config()

    def _on_context_map_changed(self, cat_key: str) -> None:
        cb = self.ctx_combos.get(cat_key)
        if cb is None:
            return
        val = str(cb.currentData() or "")
        if val:
            self.config.context_preset_map[cat_key] = val
        else:
            self.config.context_preset_map.pop(cat_key, None)
        self._commit_config()

    def _poll_media_context(self) -> None:
        if not self.config.auto_context_enabled:
            return
        cat = self.media.detect_active_media_category()
        if not cat:
            return
        self.auto_ctx_status_lbl.setText(f"Active: {cat}")
        if cat == self._last_auto_context_cat:
            return
        mapped_id = self.config.context_preset_map.get(cat)
        if not mapped_id:
            return
        self._last_auto_context_cat = cat
        if mapped_id == BASS_OFF_PRESET_ID:
            if not self.is_paused:
                self._on_pause_toggle()
            return
        presets = self.storage.list_presets()
        target = next((p for p in presets if p.id == mapped_id), None)
        if target is not None:
            if self.is_paused:
                self._on_pause_toggle()
            self._select_preset(target)

    def _on_minimize_to_tray_toggle(self) -> None:
        self.config.minimize_to_tray_on_close = not self.config.minimize_to_tray_on_close
        self._commit_config()

    def _select_preset(self, preset: BassPreset) -> None:
        self.config = self.config.applying_preset_tuning(preset.config)
        self.active_preset_id = preset.id
        self._commit_config()

    def _on_dsp_bass_boost_toggle(self) -> None:
        new_state = not self.config.dsp_bass_boost
        self.config.dsp_bass_boost = new_state
        if new_state:
            if self.device_eq_idx != 2:
                self._prev_eq_before_dsp = self.device_eq_idx
            self.device_eq_idx = 2
            if self.bt.is_connected:
                self.bt.set_device_eq(2)
        else:
            restore_eq = self._prev_eq_before_dsp if self._prev_eq_before_dsp != 2 else 1
            self.device_eq_idx = restore_eq
            if self.bt.is_connected:
                self.bt.set_device_eq(restore_eq)
        self._refresh_headset_controls()
        self._commit_config()

    def _on_spatial_3d_toggle(self) -> None:
        new_state = not self.config.spatial_3d_enabled
        self.config.spatial_3d_enabled = new_state
        status = self.spatial_audio.set_enabled(new_state)
        self.spatial_backend_label = status.backend if status.enabled else ""
        self._apply_language()
        self._commit_config()

    def _on_gaming_mode_toggle(self) -> None:
        self.config.gaming_mode = not self.config.gaming_mode
        self._commit_config()

    def _on_onset_boost_toggle(self) -> None:
        self.config.onset_drop_boost = not self.config.onset_drop_boost
        self._commit_config()

    def _on_stabilizer_toggle(self) -> None:
        self.config.haptic_stabilizer = not self.config.haptic_stabilizer
        self._commit_config()

    def _on_aftershock_toggle(self) -> None:
        self.config.explosion_aftershock = not self.config.explosion_aftershock
        self._commit_config()

    def _on_toggle_smart_adv_panel(self) -> None:
        vis = not self.smart_adv_panel.isVisible()
        self.smart_adv_panel.setVisible(vis)
        self.smart_adv_btn.setProperty("selectedBlue", vis)
        self.smart_adv_btn.style().unpolish(self.smart_adv_btn)
        self.smart_adv_btn.style().polish(self.smart_adv_btn)

    def _on_adv_smart_changed(self) -> None:
        self.config.onset_sensitivity = self.adv_onset_sens_sl.value() / 10.0
        self.config.onset_boost_strength = float(self.adv_onset_str_sl.value())
        self.config.stabilizer_target = float(self.adv_stab_tgt_sl.value())
        self.config.stabilizer_max_gain = self.adv_stab_gain_sl.value() / 100.0
        self.config.aftershock_threshold = float(self.adv_after_thr_sl.value())
        self.config.aftershock_decay_ms = float(self.adv_after_dec_sl.value())
        self.adv_onset_sens_lbl.setText(f"{self.config.onset_sensitivity:.1f}")
        self.adv_onset_str_lbl.setText(f"+{int(round(self.config.onset_boost_strength))}%")
        self.adv_stab_tgt_lbl.setText(f"{int(round(self.config.stabilizer_target))}%")
        self.adv_stab_gain_lbl.setText(f"{self.config.stabilizer_max_gain:.2f}×")
        self.adv_after_thr_lbl.setText(f"{int(round(self.config.aftershock_threshold))}%")
        self.adv_after_dec_lbl.setText(f"{int(round(self.config.aftershock_decay_ms))} ms")
        self._commit_config()

    def _on_reset_smart_defaults(self) -> None:
        self.config.onset_sensitivity = 1.8
        self.config.onset_boost_strength = 22.0
        self.config.stabilizer_target = 88.0
        self.config.stabilizer_max_gain = 1.45
        self.config.aftershock_threshold = 76.0
        self.config.aftershock_decay_ms = 420.0
        self._commit_config()

    def _on_haptic_balance_changed(self, value: int) -> None:
        bal = max(-1.0, min(1.0, value / 100.0))
        self.config.haptic_balance = bal
        self.audio.set_stereo_balance(bal)
        if abs(value) <= 3:
            self.haptic_bal_val_lbl.setText("Center")
        elif value < 0:
            self.haptic_bal_val_lbl.setText(f"L {abs(value)}%")
        else:
            self.haptic_bal_val_lbl.setText(f"R {value}%")
        self._commit_config()

    def _on_haptic_sweep_freq(self, hz: int) -> None:
        if hz <= 0:
            self.sweep_live_lbl.hide()
            self.sweep_bar.hide()
        else:
            self.sweep_live_lbl.setText(f"Sweep: {hz} Hz")
            self.sweep_live_lbl.show()
            self.sweep_bar.setValue(max(20, min(120, hz)))
            self.sweep_bar.show()

    def _on_metronome_toggle(self) -> None:
        if self.haptic_lab.is_metronome_running:
            self.haptic_lab.stop_metronome()
            self.metro_btn.setProperty("selectedOrange", False)
        else:
            self.haptic_lab.start_metronome(
                bpm=self.metro_slider.value(),
                freq_hz=self.test_freq_slider.value(),
                pan=self.config.haptic_balance,
            )
            self.metro_btn.setProperty("selectedOrange", True)
        self.metro_btn.style().unpolish(self.metro_btn)
        self.metro_btn.style().polish(self.metro_btn)

    def _on_stop_haptic_timer(self) -> None:
        self.haptic_lab.stop_timer()
        self.timer_lbl.setText("Timer:")

    def _on_haptic_timer_tick(self, remaining_sec: int) -> None:
        if remaining_sec <= 0:
            self.timer_lbl.setText("Timer: 0:00")
        else:
            m, sec = divmod(remaining_sec, 60)
            self.timer_lbl.setText(f"{m}:{sec:02d}")

    def _on_haptic_lab_status(self, msg: str) -> None:
        self.haptic_lab_status_lbl.setText(msg)

    def _on_telemetry_toggle(self) -> None:
        desired = not self.config.game_telemetry_enabled
        if desired:
            ok = self.haptic_lab.start_telemetry_server()
            self.config.game_telemetry_enabled = ok
        else:
            self.haptic_lab.stop_telemetry_server()
            self.config.game_telemetry_enabled = False
            self.haptic_lab_status_lbl.setText("Telemetry gestoppt")
        self._commit_config()

    def _on_copy_cs2_cfg(self) -> None:
        QApplication.clipboard().setText(CS2_GSI_CFG)
        self.haptic_lab_status_lbl.setText("gamestate_integration_crusher.cfg kopiert!")

    def _on_start_at_launch_toggle(self) -> None:
        desired = not self.config.start_at_launch
        ok = set_autostart(desired, minimized=self.config.start_minimized)
        if ok:
            self.config.start_at_launch = desired
        self._commit_config()

    def _on_start_minimized_toggle(self) -> None:
        self.config.start_minimized = not self.config.start_minimized
        if self.config.start_at_launch:
            set_autostart(True, minimized=self.config.start_minimized)
        self._commit_config()

    def _commit_config(self) -> None:
        self.engine.update_config(self.config)
        self.storage.save_active_config(self.config, self.active_preset_id)
        self._refresh_all_controls()
        self._tick_ui()

    # ------------------------------------------------------------------ Voice Control
    def _on_voice_toggle(self) -> None:
        if self.voice_enabled:
            self.storage.save_voice_control_enabled(False)
            self._stop_voice_pipeline()
            return

        self.storage.save_voice_control_enabled(True)
        if not self.vosk_manager.is_ready():
            self.voice_dl_bar.show()
            self.voice_toggle_btn.setEnabled(False)

            def _dl():
                try:
                    self.vosk_manager.download_and_extract(
                        on_progress=lambda p: self.signals.voice_download_progress.emit(p)
                    )
                    self.signals.voice_status.emit("model_ready", "Modell geladen!")
                except Exception as exc:
                    self.signals.voice_status.emit("error", f"Download-Fehler: {exc}")

            threading.Thread(target=_dl, daemon=True).start()
            return

        self._start_voice_pipeline()

    def _start_voice_pipeline(self) -> None:
        s = get_strings(self.config.language)
        self.voice_enabled = True
        self.storage.save_voice_control_enabled(True)
        self.voice_toggle_btn.setChecked(True)
        self._voice_generation += 1
        gen = self._voice_generation
        self.voice_status_lbl.setText(s.get("voice_starting", "Starte Sprachsteuerung…"))

        def _boot():
            with self._voice_boot_lock:
                if gen != self._voice_generation or not self.voice_enabled:
                    return

                # Tear down any previous capture cleanly
                self.bt.stop_voice_stream()
                if self.mic_voice_capture:
                    self.mic_voice_capture.stop()
                    self.mic_voice_capture = None
                if self.voice_engine:
                    self.voice_engine.release()
                    self.voice_engine = None
                if self.opus_decoder:
                    self.opus_decoder.release()
                    self.opus_decoder = None

                eng = SkullVoiceEngine(
                    on_status=lambda k, m: self.signals.voice_status.emit(k, m),
                    on_wake_word=self._on_voice_wake_word,
                    on_timeout=lambda: self.media.resume_if_paused_for_wake_word(),
                    on_command=lambda c: self.signals.voice_command.emit(c),
                    on_custom_transcript=self._on_plugin_voice_transcript,
                )
                if not eng.start(self.vosk_manager.model_dir):
                    return
                self.voice_engine = eng

                # 1. Try Headset RFCOMM Channel 11 Opus stream if connected
                ch11_ok = False
                received_frames = [0]
                if self.bt.is_connected:
                    dec = OpusFrameDecoder()
                    if dec.start():
                        self.opus_decoder = dec

                        def _on_opus(frame: bytes):
                            received_frames[0] += 1
                            pcm = dec.decode_frame(frame)
                            if pcm and self.voice_engine is eng:
                                eng.accept_pcm_16k(pcm)

                        def _on_ch11_closed(reason: Optional[str]):
                            if gen != self._voice_generation or not self.voice_enabled:
                                return
                            # Auto-fallback to system microphone if Channel 11 drops
                            if self.mic_voice_capture is None:
                                mic = SystemMicVoiceCapture(lambda pcm: eng.accept_pcm_16k(pcm) if self.voice_engine is eng else None)
                                if mic.start():
                                    self.mic_voice_capture = mic
                                    self.signals.voice_status.emit("listening_wake", "Aktiv (PC-Mikrofon) • Sage „Computer“ oder Direktbefehl")
                                    return
                            self.signals.voice_status.emit(
                                "disabled", f"Channel 11 beendet ({reason})" if reason else "Deaktiviert"
                            )

                        ch11_ok = self.bt.start_voice_stream(
                            on_opus_frame=_on_opus,
                            on_closed=_on_ch11_closed,
                        )
                        if ch11_ok:
                            # Wait up to 2.5s to verify Opus frames actually arrive on Windows BT
                            for _ in range(25):
                                if received_frames[0] > 0 or gen != self._voice_generation or not self.voice_enabled:
                                    break
                                time.sleep(0.1)
                            if received_frames[0] == 0 and gen == self._voice_generation and self.voice_enabled:
                                logger.info("RFCOMM Ch. 11 opened but delivered 0 Opus frames; falling back to system mic")
                                self.bt.stop_voice_stream()
                                ch11_ok = False

                # 2. Automatic System/Headset Microphone fallback (works even if Windows BT blocks Ch. 11)
                if not ch11_ok and gen == self._voice_generation and self.voice_enabled:
                    mic = SystemMicVoiceCapture(
                        lambda pcm: eng.accept_pcm_16k(pcm) if self.voice_engine is eng else None
                    )
                    if mic.start():
                        self.mic_voice_capture = mic
                        self.signals.voice_status.emit(
                            "listening_wake",
                            "Aktiv (Mikrofon) • Sage „Computer“ oder Direktbefehl",
                        )
                    else:
                        self.signals.voice_status.emit(
                            "error",
                            "Weder Channel 11 noch Mikrofon verfügbar",
                        )

        threading.Thread(target=_boot, daemon=True).start()

    def _stop_voice_pipeline(self) -> None:
        s = get_strings(self.config.language)
        self.voice_enabled = False
        self._voice_generation += 1
        self.storage.save_voice_control_enabled(False)
        self.voice_toggle_btn.setChecked(False)
        self.bt.stop_voice_stream()
        if self.mic_voice_capture:
            self.mic_voice_capture.stop()
            self.mic_voice_capture = None
        if self.voice_engine:
            self.voice_engine.release()
            self.voice_engine = None
        if self.opus_decoder:
            self.opus_decoder.release()
            self.opus_decoder = None
        self.voice_status_lbl.setText(s["voice_disabled"])

    def _on_voice_wake_word(self) -> None:
        self.media.pause_for_wake_word()
        self.bt.send_zero_level()
        play_wake_ding()

    def _on_voice_command(self, cmd: VoiceCommand) -> None:
        self.last_voice_cmd = cmd.label
        was_paused_by_wake = self.media.consume_wake_pause_flag()

        if cmd.kind == "media_pause":
            if not was_paused_by_wake:
                self.media.media_pause()
        elif cmd.kind == "media_play":
            self.media.media_play()
        elif cmd.kind == "media_next":
            if not was_paused_by_wake and self.media.is_playing() is False:
                self.media.media_play()
            else:
                self.media.media_next()
                if was_paused_by_wake:
                    self.media.media_play()
        elif cmd.kind == "media_prev":
            self.media.media_previous()
            if was_paused_by_wake:
                self.media.media_play()
        elif cmd.kind == "volume_up":
            self.media.volume_up()
            if was_paused_by_wake:
                self.media.media_play()
        elif cmd.kind == "volume_down":
            self.media.volume_down()
            if was_paused_by_wake:
                self.media.media_play()
        elif cmd.kind == "open_spotify":
            self.media.open_spotify()
        elif cmd.kind == "bass_pause":
            if not self.is_paused:
                self._on_pause_toggle()
            if was_paused_by_wake:
                self.media.media_play()
        elif cmd.kind == "bass_resume":
            if self.is_paused:
                self._on_pause_toggle()
            if was_paused_by_wake:
                self.media.media_play()
        elif cmd.kind == "bass_full_auto":
            self._select_mode(BassControlMode.FULL_AUTO)
            if was_paused_by_wake:
                self.media.media_play()
        elif cmd.kind == "set_profile" and cmd.profile is not None:
            self._select_auto_profile(cmd.profile)
            if was_paused_by_wake:
                self.media.media_play()

    # ------------------------------------------------------------------ Callbacks / Signals
    def _on_audio_pcm(self, mono_samples, sample_rate: int, ts_ms: float) -> None:
        frame = self.engine.process_pcm(mono_samples, sample_rate, ts_ms)
        self.latest_frame = frame
        if not self.is_paused and self.bt.is_connected and not self.haptic_lab.is_override_active:
            self.bt.enqueue_level(frame.target_level)

    def _on_bt_state(self, status: str, detail: str) -> None:
        s = get_strings(self.config.language)
        if status == "found":
            name, mac = detail.split("|", 1)
            self.mac_input.setText(mac)
            self.storage.save_last_mac(mac)
            self.status_label.setText(f"{s['status_found']} {name} ({mac})")
            return

        if status == "connected":
            mac = self.bt._connected_mac or detail
            self.status_label.setText(f"{s['status_connected']} • {mac}")
            self.meta_addr_val.setText(mac)
            self.headset_visual.set_connected(True)
            self.connect_btn.setText(s["btn_disconnect"])
            self.top_status_pill.setText("● CONNECTED")
            self.top_status_pill.setProperty("connected", True)
            self.top_status_pill.style().unpolish(self.top_status_pill)
            self.top_status_pill.style().polish(self.top_status_pill)
            self.headset_hint_lbl.hide()
            self.headset_body.show()
            self._refresh_headset_controls()
            self.audio.request_rebind()
            if self.voice_enabled:
                self._start_voice_pipeline()
            for rule in self.plugin_runtime.match_event_rules(self.plugins, "ON_CONNECT"):
                self.plugin_runtime.execute_rule_async(rule)
        elif status == "connecting":
            self.status_label.setText(s["status_connecting"])
            self.top_status_pill.setText("● CONNECTING")
            self.top_status_pill.setProperty("connected", False)
            self.top_status_pill.style().unpolish(self.top_status_pill)
            self.top_status_pill.style().polish(self.top_status_pill)
        elif status == "disconnected":
            self.status_label.setText(s["status_disconnected"])
            self.connect_btn.setText(s["btn_connect"])
            self.top_status_pill.setText("● DISCONNECTED")
            self.top_status_pill.setProperty("connected", False)
            self.top_status_pill.style().unpolish(self.top_status_pill)
            self.top_status_pill.style().polish(self.top_status_pill)
            self.headset_battery = None
            self.engine.set_battery_percent(None)
            self.haptic_ring.set_battery(None, connected=False)
            self.headset_visual.set_connected(False)
            self.headset_body.hide()
            self.headset_hint_lbl.show()
        elif status == "error":
            self.status_label.setText(detail)
            self.connect_btn.setText(s["btn_connect"])
            self.top_status_pill.setText("● DISCONNECTED")
            self.top_status_pill.setProperty("connected", False)
            self.top_status_pill.style().unpolish(self.top_status_pill)
            self.top_status_pill.style().polish(self.top_status_pill)
            self.headset_body.hide()
            self.headset_hint_lbl.show()

    def _on_anc_mode_clicked(self, mode: str) -> None:
        self.anc_mode = mode
        self.bt.set_anc_mode(mode)
        self._refresh_headset_controls()

    def _on_anc_level_changed(self, val: int) -> None:
        if self.anc_mode == "stay_aware":
            self.stay_aware_level_pct = val
        else:
            self.anc_level_pct = val
        self.anc_level_val.setText(f"{val}%")
        self.bt.set_anc_level(self.anc_mode, val)

    def _on_device_eq_clicked(self, idx: int) -> None:
        self.device_eq_idx = idx
        if idx != 2:
            self._prev_eq_before_dsp = idx
        self.config.dsp_bass_boost = (idx == 2)
        if idx == 4:
            self.bt.set_custom_eq(self.custom_eq_gains)
        else:
            self.bt.set_device_eq(idx)
        self._refresh_headset_controls()
        self._commit_config()

    def _on_custom_eq_slider_moved(self, band_idx: int, gain_db: float) -> None:
        if 0 <= band_idx < 5:
            self.custom_eq_gains[band_idx] = gain_db
            self.custom_eq_val_labels[band_idx].setText(f"{gain_db:+.1f} dB")
            self.active_custom_eq_preset_id = None

    def _on_custom_eq_commit_to_headset(self) -> None:
        self.device_eq_idx = 4
        self.config.dsp_bass_boost = False
        self.storage.save_custom_eq_gains(self.custom_eq_gains, self.active_custom_eq_preset_id)
        self.bt.set_custom_eq(self.custom_eq_gains)
        self._rebuild_custom_eq_preset_buttons()
        self._refresh_headset_controls()
        self._commit_config()

    def _on_flatten_custom_eq(self) -> None:
        self.custom_eq_gains = [0.0, 0.0, 0.0, 0.0, 0.0]
        self.active_custom_eq_preset_id = "eq_flat"
        self._sync_custom_eq_sliders()
        self._on_custom_eq_commit_to_headset()

    def _on_select_custom_eq_preset(self, preset: CustomEqPreset) -> None:
        self.custom_eq_gains = list(preset.gains_db)
        self.active_custom_eq_preset_id = preset.id
        self._sync_custom_eq_sliders()
        self._on_custom_eq_commit_to_headset()

    def _on_save_custom_eq_preset(self) -> None:
        s = get_strings(self.config.language)
        name, ok = QInputDialog.getText(self, s["save_eq_preset_title"], s["save_eq_preset_prompt"])
        if ok and name.strip():
            saved = self.storage.add_custom_eq_preset(name.strip(), self.custom_eq_gains)
            self.active_custom_eq_preset_id = saved.id
            self._rebuild_custom_eq_preset_buttons()

    def _on_delete_custom_eq_preset(self, preset_id: str) -> None:
        self.storage.delete_custom_eq_preset(preset_id)
        if self.active_custom_eq_preset_id == preset_id:
            self.active_custom_eq_preset_id = None
        self._rebuild_custom_eq_preset_buttons()

    def _sync_custom_eq_sliders(self) -> None:
        for i, sl in enumerate(self.custom_eq_sliders):
            g = self.custom_eq_gains[i]
            sl.blockSignals(True)
            sl.setValue(int(round(g * 2.0)))
            sl.blockSignals(False)
            self.custom_eq_val_labels[i].setText(f"{g:+.1f} dB")

    def _rebuild_custom_eq_preset_buttons(self) -> None:
        while self.custom_eq_presets_grid.count():
            item = self.custom_eq_presets_grid.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
        presets = self.storage.list_custom_eq_presets()
        for i, preset in enumerate(presets):
            row_w = QWidget()
            rl = QHBoxLayout(row_w)
            rl.setContentsMargins(0, 0, 0, 0)
            rl.setSpacing(3)
            btn = QPushButton(preset.name)
            btn.setObjectName("Chip")
            btn.setProperty("selectedOrange", preset.id == self.active_custom_eq_preset_id)
            btn.clicked.connect(lambda _=False, p=preset: self._on_select_custom_eq_preset(p))
            rl.addWidget(btn, 1)
            if not preset.is_built_in:
                del_btn = QPushButton("×")
                del_btn.setObjectName("Chip")
                del_btn.setFixedWidth(26)
                del_btn.clicked.connect(lambda _=False, pid=preset.id: self._on_delete_custom_eq_preset(pid))
                rl.addWidget(del_btn)
            self.custom_eq_presets_grid.addWidget(row_w, i // 2, i % 2)

    def _on_multipoint_toggle(self) -> None:
        self.multipoint_enabled = not self.multipoint_enabled
        self.bt.set_multipoint(self.multipoint_enabled)
        self._refresh_headset_controls()

    def _on_toggle_button_mapping(self) -> None:
        s = get_strings(self.config.language)
        vis = not self.button_map_container.isVisible()
        self.button_map_container.setVisible(vis)
        self.button_map_toggle_btn.setText(s["btn_hide"] if vis else s["btn_show"])
        if vis:
            self.bt.query_button_mappings()

    def _on_button_mapping_changed(self, btn_id: str, combo: QComboBox) -> None:
        act_id = str(combo.currentData() or "device.no_action")
        self.bt.set_button_mapping(btn_id, act_id)

    def _on_headset_update(self, kind: str, value: object) -> None:
        if kind == "anc_mode" and isinstance(value, str):
            self.anc_mode = value
            self._refresh_headset_controls()
        elif kind == "eq" and isinstance(value, int):
            self.device_eq_idx = value
            if value != 2:
                self._prev_eq_before_dsp = value
            if self.config.dsp_bass_boost != (value == 2):
                self.config.dsp_bass_boost = (value == 2)
                self.engine.update_config(self.config)
            self._refresh_headset_controls()
            self._refresh_all_controls()
        elif kind == "custom_eq" and isinstance(value, list) and len(value) == 5:
            self.custom_eq_gains = [float(v) for v in value]
            self._sync_custom_eq_sliders()
        elif kind == "multipoint" and isinstance(value, bool):
            self.multipoint_enabled = value
            self._refresh_headset_controls()
        elif kind == "battery" and isinstance(value, int):
            prev_bat = self._last_battery_for_plugins
            self._last_battery_for_plugins = value
            self.headset_battery = value
            self.engine.set_battery_percent(value)
            self.haptic_ring.set_battery(value, connected=self.bt.is_connected)
            for rule in self.plugin_runtime.match_battery_drop_rules(self.plugins, prev_bat, value):
                self.plugin_runtime.execute_rule_async(rule)
        elif kind == "model" and isinstance(value, str):
            self.headset_model = value
            self.status_label.setText(f"firmware {self.headset_fwv} • {self.headset_model}")
        elif kind == "fwv" and isinstance(value, str):
            self.headset_fwv = value
            self.status_label.setText(f"firmware {self.headset_fwv} • {self.headset_model}")
        elif kind == "chip" and isinstance(value, str):
            self.headset_chip = value
        elif kind == "button" and isinstance(value, tuple) and len(value) == 2:
            btn_id, act_id = value
            cb = self.button_combos.get(btn_id)
            if cb is not None:
                cb.blockSignals(True)
                for i in range(cb.count()):
                    if str(cb.itemData(i)) == act_id:
                        cb.setCurrentIndex(i)
                        break
                cb.blockSignals(False)
            low_btn = btn_id.lower()
            btn_kind = (
                "BUTTON_TRIPLE" if ("3x" in low_btn or "triple" in low_btn)
                else "BUTTON_DOUBLE" if ("2x" in low_btn or "double" in low_btn)
                else "BUTTON_LONG" if ("hold" in low_btn or "long" in low_btn)
                else "BUTTON_SINGLE" if ("1x" in low_btn or "single" in low_btn or "press" in low_btn)
                else None
            )
            if btn_kind:
                for rule in self.plugin_runtime.match_event_rules(self.plugins, btn_kind):
                    self.plugin_runtime.execute_rule_async(rule)

    def _refresh_headset_controls(self) -> None:
        s = get_strings(self.config.language)
        for key, btn in self.anc_buttons.items():
            sel = self.anc_mode == key
            btn.setProperty("selectedOrange", sel and key == "stay_aware")
            btn.setProperty("selectedBlue", sel and key != "stay_aware")
            btn.style().unpolish(btn)
            btn.style().polish(btn)
        self.anc_level_container.setVisible(self.anc_mode != "off")
        pct = self.stay_aware_level_pct if self.anc_mode == "stay_aware" else self.anc_level_pct
        self.anc_level_lbl.setText(
            s["stay_aware_level"] if self.anc_mode == "stay_aware" else s["anc_level"]
        )
        self.anc_level_slider.blockSignals(True)
        self.anc_level_slider.setValue(pct)
        self.anc_level_slider.blockSignals(False)
        self.anc_level_val.setText(f"{pct}%")

        for idx, btn in self.device_eq_buttons.items():
            sel = self.device_eq_idx == idx
            btn.setProperty("selectedOrange", sel)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

        self.multipoint_btn.setChecked(self.multipoint_enabled)

    def _poll_headset_battery(self) -> None:
        if self.bt.is_connected:
            threading.Thread(target=self.bt.query_battery, daemon=True).start()

    def _on_level_sent(self, level: int) -> None:
        self._last_sent_level = level
        self.level_badge.setText(f"{level} / 100")
        self.level_bar.setValue(level)

    def _on_wheel_scroll(self, direction: int) -> None:
        wheel_kind = "WHEEL_UP" if direction > 0 else "WHEEL_DOWN"
        for rule in self.plugin_runtime.match_event_rules(self.plugins, wheel_kind):
            self.plugin_runtime.execute_rule_async(rule)
        if not self.config.wheel_control_enabled:
            return
        if self.config.control_mode == BassControlMode.MANUAL:
            delta = -2.0 if direction > 0 else +2.0
            self.config.threshold_points = [
                FrequencyControlPoint(
                    p.frequency_hz,
                    max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, p.boost_percent + delta)),
                )
                for p in self.config.threshold_points
            ]
            self.config.threshold_db = sum(p.boost_percent for p in self.config.threshold_points) / len(self.config.threshold_points)
            self._commit_config()
            return

        if self.config.wheel_action == CrusherWheelAction.VOLUME:
            if direction > 0:
                self.media.volume_up()
            else:
                self.media.volume_down()
        elif self.config.wheel_action == CrusherWheelAction.AUTO_SENSITIVITY:
            delta = -0.05 if direction > 0 else +0.05
            self.config.auto_threshold_sensitivity = max(0.0, min(1.0, self.config.auto_threshold_sensitivity + delta))
            self._commit_config()
        elif self.config.wheel_action == CrusherWheelAction.CYCLE_AUTO_PROFILES:
            if self.config.is_full_auto_active:
                profiles = list(AutoBassProfile)
                idx = profiles.index(self.config.auto_profile)
                nxt = profiles[(idx + direction) % len(profiles)]
                self._select_auto_profile(nxt)
                self.tts.speak(nxt.value)
            else:
                presets = self.storage.list_presets()
                if presets:
                    cur = next((i for i, p in enumerate(presets) if p.id == self.active_preset_id), 0)
                    nxt = presets[(cur + direction) % len(presets)]
                    kept_action = self.config.wheel_action
                    self.config = BassEngineConfig.from_dict(nxt.config.to_dict())
                    self.config.control_mode = BassControlMode.AUTO_THRESHOLD
                    self.config.wheel_action = kept_action
                    self.active_preset_id = nxt.id
                    self._commit_config()
                    self.tts.speak(nxt.name.split(" (")[0])

    def _on_audio_error(self, msg: str) -> None:
        if not msg:
            self.audio_err_label.hide()
            return
        self.audio_err_label.setText(msg)
        self.audio_err_label.show()

    def _on_voice_download_progress(self, progress: float) -> None:
        s = get_strings(self.config.language)
        self.voice_dl_bar.setValue(int(progress * 100))
        self.voice_status_lbl.setText(f"{s['voice_downloading']} {int(progress * 100)}%")

    def _on_voice_status(self, kind: str, msg: str) -> None:
        if kind == "model_ready":
            self.voice_dl_bar.hide()
            self.voice_toggle_btn.setEnabled(True)
            self._start_voice_pipeline()
            return
        if kind == "error":
            self.voice_dl_bar.hide()
            self.voice_toggle_btn.setEnabled(True)
        self.voice_status_lbl.setText(msg)

    # ------------------------------------------------------------------ UI Refresh
    def _tick_ui(self) -> None:
        frame = self.latest_frame
        if frame is None:
            pts = self.config.control_points
            thr_pts = self.config.threshold_points
            self.canvas.update_data([], pts, thr_pts, self.config.threshold_db, self.config.is_auto_threshold_active, self.config.is_full_auto_active, None)
            return

        active_thr_avg = frame.effective_threshold_db if self.config.is_auto_threshold_active else self.config.threshold_db
        active_thr_pts = frame.effective_threshold_points if self.config.is_auto_threshold_active else self.config.threshold_points
        active_pts = frame.effective_control_points if self.config.is_full_auto_active else self.config.control_points

        self.canvas.update_data(
            spectrum=frame.display_spectrum,
            control_points=active_pts,
            threshold_points=active_thr_pts,
            avg_threshold_db=active_thr_avg,
            is_auto_threshold=self.config.is_auto_threshold_active,
            is_full_auto=self.config.is_full_auto_active,
            signature_label=frame.detected_signature_label,
            thr_mode_label=frame.active_threshold_mode_label,
        )

        editing_thr = self._canvas_edit_target == "threshold"
        display_pts = active_thr_pts if editing_thr else active_pts
        for idx, pt in enumerate(display_pts[: len(self.band_value_labels)]):
            if editing_thr:
                db_val = int(round(pt.boost_percent))
                self.band_value_labels[idx].setText(f"{db_val}dB")
                self.band_slider_readouts[idx].setText(f"{db_val}dB")
            else:
                pct = int(round(pt.boost_percent))
                self.band_value_labels[idx].setText(f"{pct}%")
                self.band_slider_readouts[idx].setText(f"{pct}%")
                if not self.band_sliders[idx].hasFocus():
                    self.band_sliders[idx].blockSignals(True)
                    self.band_sliders[idx].setValue(pct)
                    self.band_sliders[idx].blockSignals(False)

        if self.config.is_auto_threshold_active:
            s = get_strings(self.config.language)
            self.thr_title_lbl.setText(f"{s['auto_sens_label']} (Live: {round(frame.effective_threshold_db)} dB)")
        if self.config.is_full_auto_active:
            sig = frame.detected_signature_label or "Full-Auto"
            self.full_auto_env_lbl.setText(
                f"{sig}   •   ATK {round(frame.effective_attack_ms)} ms • REL {round(frame.effective_release_ms)} ms"
            )

    def _refresh_all_controls(self) -> None:
        self.edit_boost_btn.setProperty("selectedOrange", self._canvas_edit_target == "boost")
        self.edit_boost_btn.style().unpolish(self.edit_boost_btn)
        self.edit_boost_btn.style().polish(self.edit_boost_btn)

        self.edit_thr_btn.setProperty("selectedBlue", self._canvas_edit_target == "threshold")
        self.edit_thr_btn.style().unpolish(self.edit_thr_btn)
        self.edit_thr_btn.style().polish(self.edit_thr_btn)

        for mode, btn in self.mode_buttons.items():
            sel = self.config.control_mode == mode
            btn.setProperty("selectedBlue", sel and mode == BassControlMode.FULL_AUTO)
            btn.setProperty("selectedOrange", sel and mode != BassControlMode.FULL_AUTO)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

        self.profile_container.setVisible(self.config.is_full_auto_active)
        for prof, btn in self.profile_buttons.items():
            sel = self.config.auto_profile == prof
            btn.setProperty("selectedBlue", sel)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

        self.thr_mode_container.setVisible(self.config.is_auto_threshold_active)
        for tm, btn in self.thr_mode_buttons.items():
            sel = self.config.threshold_mode == tm
            btn.setProperty("selectedBlue", sel and tm == ThresholdMode.AUTO)
            btn.setProperty("selectedOrange", sel and tm != ThresholdMode.AUTO)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

        s = get_strings(self.config.language)
        self.thr_slider.blockSignals(True)
        if self.config.is_auto_threshold_active:
            self.thr_title_lbl.setText(s["auto_sens_label"])
            self.thr_slider.setRange(0, 100)
            pct = int(round(self.config.auto_threshold_sensitivity * 100))
            self.thr_slider.setValue(pct)
            self.thr_val_lbl.setText(f"{pct}%")
        else:
            self.thr_title_lbl.setText(s["threshold_label"])
            self.thr_slider.setRange(int(MIN_THRESHOLD_DB), int(MAX_THRESHOLD_DB))
            db = int(round(self.config.threshold_db))
            self.thr_slider.setValue(db)
            self.thr_val_lbl.setText(f"{db} dB")
        self.thr_slider.blockSignals(False)

        self.full_auto_env_lbl.setVisible(self.config.is_full_auto_active)
        self.env_sliders_container.setVisible(not self.config.is_full_auto_active)

        self.atk_slider.blockSignals(True)
        self.atk_slider.setValue(int(round(self.config.attack_ms)))
        self.atk_val_lbl.setText(f"{int(round(self.config.attack_ms))} ms")
        self.atk_slider.blockSignals(False)

        self.rel_slider.blockSignals(True)
        self.rel_slider.setValue(int(round(self.config.release_ms)))
        self.rel_val_lbl.setText(f"{int(round(self.config.release_ms))} ms")
        self.rel_slider.blockSignals(False)

        is_manual = self.config.control_mode == BassControlMode.MANUAL
        wheel_on = self.config.wheel_control_enabled
        self.wheel_toggle_btn.setChecked(wheel_on)
        self.wheel_hint_lbl.setVisible(wheel_on)
        self.wheel_btn_container.setVisible(wheel_on and not is_manual)
        self.wheel_hint_lbl.setText(
            s["wheel_manual_hint"] if is_manual else s["wheel_auto_hint"]
        )
        for act, btn in self.wheel_buttons.items():
            sel = self.config.wheel_action == act
            btn.setProperty("selectedOrange", sel)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

        # Update left-column mode readout
        if self.config.gaming_mode:
            self.meta_mode_val.setText("GAMING • IMPACT")
        elif self.config.control_mode == BassControlMode.FULL_AUTO:
            self.meta_mode_val.setText(self.config.auto_profile.value)
        elif self.config.control_mode == BassControlMode.AUTO_THRESHOLD:
            self.meta_mode_val.setText(f"THR • {self.config.threshold_mode.value}")
        else:
            self.meta_mode_val.setText("Manual")

        # Extras toggles (DSP Bass Boost, 3D Sound, Gaming Mode, Telemetry, Protection & Auto-Context)
        self.dsp_boost_btn.setChecked(self.config.dsp_bass_boost)
        self.spatial_3d_btn.setChecked(self.config.spatial_3d_enabled)
        self.gaming_mode_btn.setChecked(self.config.gaming_mode)
        self.telemetry_btn.setChecked(self.config.game_telemetry_enabled)
        self.haptic_prot_btn.setChecked(self.config.haptic_protection_enabled)
        self.auto_ctx_btn.setChecked(self.config.auto_context_enabled)
        self.ctx_map_widget.setVisible(self.config.auto_context_enabled)
        self.min_tray_btn.setChecked(self.config.minimize_to_tray_on_close)

        if hasattr(self, "tray_bass_action") and self.tray_bass_action is not None:
            self.tray_bass_action.setText("Bass: OFF (Resume)" if self.is_paused else "Bass: ON (Pause)")

        # Smart Haptics DSP chips & Advanced sliders
        for btn, active in (
            (self.onset_boost_btn, self.config.onset_drop_boost),
            (self.stabilizer_btn, self.config.haptic_stabilizer),
            (self.aftershock_btn, self.config.explosion_aftershock),
        ):
            btn.setProperty("selectedOrange", active)
            btn.style().unpolish(btn)
            btn.style().polish(btn)

        for sl, val in (
            (self.adv_onset_sens_sl, int(round(self.config.onset_sensitivity * 10))),
            (self.adv_onset_str_sl, int(round(self.config.onset_boost_strength))),
            (self.adv_stab_tgt_sl, int(round(self.config.stabilizer_target))),
            (self.adv_stab_gain_sl, int(round(self.config.stabilizer_max_gain * 100))),
            (self.adv_after_thr_sl, int(round(self.config.aftershock_threshold))),
            (self.adv_after_dec_sl, int(round(self.config.aftershock_decay_ms))),
            (self.haptic_bal_slider, int(round(self.config.haptic_balance * 100))),
        ):
            sl.blockSignals(True)
            sl.setValue(val)
            sl.blockSignals(False)
        bal_pct = int(round(self.config.haptic_balance * 100))
        self.haptic_bal_val_lbl.setText(
            "Center" if abs(bal_pct) <= 3 else (f"L {abs(bal_pct)}%" if bal_pct < 0 else f"R {bal_pct}%")
        )

        # App toggles (Start at Launch & Open Minimized)
        self.start_launch_btn.setChecked(self.config.start_at_launch)
        self.start_min_btn.setChecked(self.config.start_minimized)

        self._rebuild_preset_buttons()

    def _rebuild_preset_buttons(self) -> None:
        while self.presets_grid.count():
            item = self.presets_grid.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
        presets = self.storage.list_presets()
        for i, preset in enumerate(presets):
            btn = QPushButton(preset.name)
            btn.setObjectName("Chip")
            sel = preset.id == self.active_preset_id
            btn.setProperty("selectedOrange", sel)
            btn.clicked.connect(lambda _=False, p=preset: self._select_preset(p))
            self.presets_grid.addWidget(btn, i // 2, i % 2)
        self._rebuild_tray_presets_menu()
        self._refresh_context_combos()

    # ------------------------------------------------------------------ Visual Block Plugin Builder
    def _create_plugin_runtime(self) -> PluginRuntimeEngine:
        win = self

        class _DesktopHost(PluginActionHost):
            def get_state(self) -> PluginRuntimeState:
                active_name = None
                for p in win.storage.list_presets():
                    if p.id == win.active_preset_id:
                        active_name = p.name
                        break
                sys_info = win.media.get_host_system_info()
                return PluginRuntimeState(
                    active_preset_name=active_name,
                    is_bass_active=not win.is_paused,
                    battery_percent=win.headset_battery,
                    media_category=win._last_auto_context_cat,
                    current_time=str(sys_info.get("time", "")),
                    current_date=str(sys_info.get("date", "")),
                    device_battery_percent=sys_info.get("device_battery"),
                    is_device_charging=bool(sys_info.get("device_charging", False)),
                    foreground_app=sys_info.get("foreground_app"),
                )

            def apply_preset_by_name(self, preset_name: str) -> None:
                def _run() -> None:
                    presets = win.storage.list_presets()
                    target = next((p for p in presets if p.name.lower() == preset_name.lower()), None)
                    if target is None:
                        target = next((p for p in presets if preset_name.lower() in p.name.lower()), None)
                    if target is not None:
                        win.is_paused = False
                        win._select_preset(target)

                QTimer.singleShot(0, _run)

            def set_bass_state(self, action: str) -> None:
                def _run() -> None:
                    act = action.upper()
                    if act == "ON":
                        win._set_bass_control_enabled(True)
                    elif act == "OFF":
                        win._set_bass_control_enabled(False)
                    else:
                        win._on_pause_toggle()

                QTimer.singleShot(0, _run)

            def adjust_parameter(self, param_target: str, delta: float) -> None:
                def _run() -> None:
                    pt = param_target.upper()
                    if pt == "THRESHOLD_DB":
                        win.config.threshold_db = max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, win.config.threshold_db + delta))
                        win.config.threshold_points = [
                            FrequencyControlPoint(
                                p.frequency_hz,
                                max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, p.boost_percent + delta)),
                            )
                            for p in win.config.threshold_points
                        ]
                    elif pt == "ATTACK_MS":
                        win.config.attack_ms = max(MIN_ATTACK_MS, min(MAX_ATTACK_MS, win.config.attack_ms + delta))
                    elif pt == "RELEASE_MS":
                        win.config.release_ms = max(MIN_RELEASE_MS, min(MAX_RELEASE_MS, win.config.release_ms + delta))
                    elif pt.startswith("BAND_"):
                        try:
                            idx = int(pt.replace("BAND_", ""))
                            if 0 <= idx < len(win.config.control_points):
                                cur = win.config.control_points[idx]
                                win.config.control_points[idx] = FrequencyControlPoint(
                                    cur.frequency_hz,
                                    max(0.0, min(100.0, cur.boost_percent + delta)),
                                )
                        except ValueError:
                            pass
                    win._commit_config()

                QTimer.singleShot(0, _run)

            def perform_media_control(self, media_action: str) -> None:
                act = media_action.upper()
                if act == "NEXT":
                    win.media.media_next()
                elif act == "PREVIOUS":
                    win.media.media_previous()
                elif act == "VOLUME_UP":
                    win.media.volume_up()
                elif act == "VOLUME_DOWN":
                    win.media.volume_down()
                else:
                    win.media.media_play_pause()

            def launch_target(self, target_uri: str) -> None:
                import webbrowser
                import subprocess
                u = target_uri.strip()
                if not u:
                    return
                if u.lower().startswith(("http://", "https://")):
                    webbrowser.open(u)
                else:
                    try:
                        subprocess.Popen(u, shell=False)
                    except Exception:
                        webbrowser.open(u)

            def show_notification(self, title: str, message: str) -> None:
                def _run() -> None:
                    if win.tray_icon is not None:
                        win.tray_icon.showMessage(title, message, QSystemTrayIcon.Information, 3500)

                QTimer.singleShot(0, _run)

            def play_audio_feedback(self, feedback_kind: str, message: str) -> None:
                if feedback_kind.upper() == "TTS" and message.strip():
                    win.tts.speak(message.strip())
                else:
                    play_wake_ding()

        return PluginRuntimeEngine(_DesktopHost())

    def _on_plugin_voice_transcript(self, transcript: str) -> bool:
        matched = self.plugin_runtime.match_voice_rules(self.plugins, transcript)
        if not matched:
            return False
        for rule in matched:
            self.plugin_runtime.execute_rule_async(rule)
        return True

    def _save_plugins_list(self, rules: List[PluginRule]) -> None:
        self.plugins = list(rules)
        self.storage.save_plugins(self.plugins)
        self._apply_language()

    def _on_open_plugin_builder(self) -> None:
        dlg = PluginBuilderDialog(
            plugins=self.plugins,
            presets=self.storage.list_presets(),
            strings=get_strings(self.config.language),
            on_save_plugins=self._save_plugins_list,
            on_test_run=lambda rule: self.plugin_runtime.execute_rule_async(rule),
            parent=self,
        )
        dlg.exec()

    def _refresh_context_combos(self) -> None:
        if not hasattr(self, "ctx_combos"):
            return
        presets = self.storage.list_presets()
        for cat_key, cb in self.ctx_combos.items():
            cb.blockSignals(True)
            cb.clear()
            cb.addItem("— No Change —", "")
            cb.addItem("Bass Off", BASS_OFF_PRESET_ID)
            for p in presets:
                cb.addItem(p.name, p.id)
            cur = self.config.context_preset_map.get(cat_key, "")
            idx = cb.findData(cur)
            cb.setCurrentIndex(idx if idx >= 0 else 0)
            cb.blockSignals(False)

    def closeEvent(self, event) -> None:
        if (
            not self._force_quit
            and self.config.minimize_to_tray_on_close
            and self.tray_icon is not None
            and self.tray_icon.isVisible()
        ):
            event.ignore()
            self.hide()
            return
        self._ui_timer.stop()
        self._auto_connect_timer.stop()
        self._battery_timer.stop()
        self._context_timer.stop()
        self.haptic_lab.shutdown()
        self.audio.stop()
        self._stop_voice_pipeline()
        self.spatial_audio.cleanup()
        self.bt.disconnect()
        self.tts.stop()
        if self.tray_icon is not None:
            self.tray_icon.hide()
        super().closeEvent(event)


def main() -> None:
    from PySide6.QtNetwork import QLocalServer, QLocalSocket

    start_minimized_arg = "--minimized" in sys.argv
    app = QApplication(sys.argv)
    app.setStyleSheet(STYLESHEET)

    # Single-instance guard: prevents duplicate tray/window processes from fighting over RFCOMM Ch. 9 (WinError 10048)
    instance_key = "CrusherBassControlDesktopSingleInstance"
    probe = QLocalSocket()
    probe.connectToServer(instance_key)
    if probe.waitForConnected(250):
        if not start_minimized_arg:
            probe.write(b"SHOW")
            probe.flush()
            probe.waitForBytesWritten(250)
        probe.disconnectFromServer()
        sys.exit(0)

    QLocalServer.removeServer(instance_key)
    ipc_server = QLocalServer()
    ipc_server.listen(instance_key)

    win = CrusherDesktopWindow()
    app.setWindowIcon(win.app_icon)

    def _on_ipc_connection() -> None:
        conn = ipc_server.nextPendingConnection()
        if conn is None:
            return
        if conn.waitForReadyRead(200):
            msg = bytes(conn.readAll()).decode("utf-8", errors="ignore").strip().upper()
            if msg == "SHOW":
                win._restore_from_tray()
        conn.disconnectFromServer()
        conn.deleteLater()

    ipc_server.newConnection.connect(_on_ipc_connection)

    if start_minimized_arg:
        if win.tray_icon is not None and win.tray_icon.isVisible():
            win.hide()
        else:
            win.showMinimized()
    else:
        win.show()
    try:
        sys.exit(app.exec())
    finally:
        ipc_server.close()


if __name__ == "__main__":
    main()
