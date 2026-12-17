"""Scratch-style snap-together Visual Block Plugin Builder dialog for Desktop (PySide6)."""

from __future__ import annotations

import copy
import uuid
from typing import Callable, Dict, List, Optional

from PySide6.QtCore import Qt
from PySide6.QtWidgets import (
    QApplication,
    QCheckBox,
    QComboBox,
    QDialog,
    QDoubleSpinBox,
    QFileDialog,
    QFrame,
    QGridLayout,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMessageBox,
    QPushButton,
    QScrollArea,
    QSpinBox,
    QTextEdit,
    QVBoxLayout,
    QWidget,
)

from models import (
    BassPreset,
    PluginBlock,
    PluginRule,
    PluginTrigger,
    export_plugin_json,
    export_plugin_share_code,
    import_plugin_from_string,
)

TRIGGER_ITEMS = [
    ("VOICE_PHRASE", "Voice Phrase"),
    ("BUTTON_SINGLE", "Button 1×"),
    ("BUTTON_DOUBLE", "Button 2×"),
    ("BUTTON_TRIPLE", "Button 3×"),
    ("BUTTON_LONG", "Button Hold"),
    ("WHEEL_UP", "Wheel Up"),
    ("WHEEL_DOWN", "Wheel Down"),
    ("ON_CONNECT", "On Connect"),
    ("BATTERY_BELOW", "Battery < %"),
]

BLOCK_PALETTE = [
    ("IF_ELSE", "IF / ELSE", "#A855F7"),
    ("WAIT_DELAY", "WAIT (ms)", "#A855F7"),
    ("CYCLE_PRESETS", "CYCLE PRESETS", "#A855F7"),
    ("APPLY_PRESET", "APPLY PRESET", "#06B6D4"),
    ("TOGGLE_BASS", "BASS ON/OFF", "#06B6D4"),
    ("ADJUST_PARAMETER", "ADJUST +/-", "#06B6D4"),
    ("MEDIA_CONTROL", "MEDIA / VOL", "#10B981"),
    ("LAUNCH_TARGET", "LAUNCH APP/URL", "#10B981"),
    ("SHOW_NOTIFICATION", "NOTIFICATION", "#10B981"),
    ("AUDIO_FEEDBACK", "CHIME / TTS", "#10B981"),
]

BLOCK_COLORS = {k: c for k, _, c in BLOCK_PALETTE}
BLOCK_LABELS = {k: lbl for k, lbl, _ in BLOCK_PALETTE}


def _default_block(btype: str, presets: List[BassPreset]) -> PluginBlock:
    p1 = presets[0].name if presets else "Club Punch"
    p2 = presets[1].name if len(presets) > 1 else "Kinomodus"
    return PluginBlock(
        id=f"blk_{uuid.uuid4().hex[:6]}",
        type=btype,
        condition_kind="BASS_IS_ON",
        condition_value=p1,
        condition_int=25,
        delay_ms=500,
        preset_names=[p1, p2],
        preset_name=p1,
        bass_action="TOGGLE",
        param_target="THRESHOLD_DB",
        delta=-3.0,
        media_action="PLAY_PAUSE",
        target_uri="https://open.spotify.com",
        title="Crusher ANC 2",
        message="Automation triggered",
        feedback_kind="CHIME",
    )


class PluginBuilderDialog(QDialog):
    """Scratch-style snap-together visual block editor for custom automations."""

    def __init__(
        self,
        plugins: List[PluginRule],
        presets: List[BassPreset],
        strings: Dict[str, str],
        on_save_plugins: Callable[[List[PluginRule]], None],
        on_test_run: Callable[[PluginRule], None],
        parent=None,
    ) -> None:
        super().__init__(parent)
        self._plugins: List[PluginRule] = [copy.deepcopy(r) for r in plugins]
        self._presets = presets
        self._strings = strings
        self._on_save_plugins = on_save_plugins
        self._on_test_run = on_test_run
        self._selected_idx: int = 0 if self._plugins else -1

        self.setWindowTitle(strings.get("plugin_builder_title", "Visual Block Plugin Builder"))
        self.resize(960, 680)
        self.setStyleSheet(
            """
            QDialog { background-color: #0D0F12; color: #F1F5F9; }
            QLabel { color: #E2E8F0; }
            QLineEdit, QComboBox, QSpinBox, QDoubleSpinBox, QTextEdit {
                background-color: #161A20; color: #F8FAFC;
                border: 1px solid #2A313C; border-radius: 6px; padding: 4px 6px;
            }
            QPushButton {
                background-color: #1E242E; color: #F8FAFC;
                border: 1px solid #2E3744; border-radius: 7px; padding: 5px 10px;
            }
            QPushButton:hover { border-color: #FF6B2C; }
            QListWidget {
                background-color: #13161B; color: #F8FAFC;
                border: 1px solid #262C36; border-radius: 8px;
            }
            """
        )

        root = QHBoxLayout(self)
        root.setSpacing(12)

        # LEFT PANE: Rules List + Management + Import/Export
        left = QVBoxLayout()
        left.setSpacing(8)
        lbl_rules = QLabel(strings.get("plugin_builder_title", "Visual Block Plugin Builder"))
        lbl_rules.setStyleSheet("font-size: 14px; font-weight: 700; color: #F8FAFC;")
        left.addWidget(lbl_rules)

        self.rule_list = QListWidget()
        self.rule_list.setFixedWidth(240)
        self.rule_list.currentRowChanged.connect(self._on_rule_selected)
        left.addWidget(self.rule_list, 1)

        btn_new = QPushButton(strings.get("plugin_new_rule", "+ New Rule"))
        btn_new.setStyleSheet("background-color: #FF6B2C; color: #0A0B0D; font-weight: 700;")
        btn_new.clicked.connect(self._create_rule)
        left.addWidget(btn_new)

        row_dup_del = QHBoxLayout()
        btn_dup = QPushButton(strings.get("plugin_duplicate", "Duplicate"))
        btn_dup.clicked.connect(self._duplicate_rule)
        btn_del = QPushButton("✕")
        btn_del.setStyleSheet("color: #FF5252;")
        btn_del.clicked.connect(self._delete_rule)
        row_dup_del.addWidget(btn_dup, 2)
        row_dup_del.addWidget(btn_del, 1)
        left.addLayout(row_dup_del)

        row_io = QHBoxLayout()
        btn_imp = QPushButton(strings.get("btn_import", "Import"))
        btn_imp.clicked.connect(self._import_rule_dialog)
        btn_exp = QPushButton(strings.get("btn_export", "Export"))
        btn_exp.clicked.connect(self._export_rule_dialog)
        row_io.addWidget(btn_imp)
        row_io.addWidget(btn_exp)
        left.addLayout(row_io)

        btn_close = QPushButton(strings.get("btn_close", "Close"))
        btn_close.clicked.connect(self.accept)
        left.addWidget(btn_close)

        root.addLayout(left)

        # RIGHT PANE: Scratch-Style Snap Canvas + Block Palette
        right = QVBoxLayout()
        right.setSpacing(8)

        # Top rule bar
        top_bar = QHBoxLayout()
        self.edit_name = QLineEdit()
        self.edit_name.setPlaceholderText("Automation Name")
        self.edit_name.textEdited.connect(self._on_name_edited)
        self.chk_enabled = QCheckBox("Enabled")
        self.chk_enabled.toggled.connect(self._on_enabled_toggled)
        self.btn_test = QPushButton("▶ " + strings.get("plugin_test_run", "Test Run"))
        self.btn_test.setStyleSheet("color: #10B981; font-weight: 700;")
        self.btn_test.clicked.connect(self._test_current_rule)
        top_bar.addWidget(self.edit_name, 1)
        top_bar.addWidget(self.chk_enabled)
        top_bar.addWidget(self.btn_test)
        right.addLayout(top_bar)

        # Scrollable Scratch Canvas
        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.canvas_host = QWidget()
        self.canvas_layout = QVBoxLayout(self.canvas_host)
        self.canvas_layout.setAlignment(Qt.AlignTop)
        self.canvas_layout.setSpacing(6)
        self.scroll.setWidget(self.canvas_host)
        right.addWidget(self.scroll, 1)

        # Click-to-Snap Block Palette
        pal_lbl = QLabel(strings.get("plugin_add_block", "Snap Block"))
        pal_lbl.setStyleSheet("font-size: 12px; font-weight: 600; color: #94A3B8;")
        right.addWidget(pal_lbl)

        pal_grid = QGridLayout()
        pal_grid.setSpacing(6)
        for idx, (btype, lbl, color) in enumerate(BLOCK_PALETTE):
            b = QPushButton(f"+ {lbl}")
            b.setStyleSheet(
                f"background-color: #151921; color: {color}; "
                f"border: 1px solid {color}; border-radius: 8px; font-weight: 600; padding: 5px;"
            )
            b.clicked.connect(lambda _=False, bt=btype: self._snap_block_to_root(bt))
            pal_grid.addWidget(b, idx // 5, idx % 5)
        right.addLayout(pal_grid)

        root.addLayout(right, 1)

        self._refresh_rule_list()
        self._rebuild_canvas()

    def _persist(self) -> None:
        self._on_save_plugins([copy.deepcopy(r) for r in self._plugins])

    def _current_rule(self) -> Optional[PluginRule]:
        if 0 <= self._selected_idx < len(self._plugins):
            return self._plugins[self._selected_idx]
        return None

    def _refresh_rule_list(self) -> None:
        self.rule_list.blockSignals(True)
        self.rule_list.clear()
        for r in self._plugins:
            dot = "●" if r.enabled else "○"
            item = QListWidgetItem(f"{dot}  {r.name}  ({len(r.blocks)})")
            self.rule_list.addItem(item)
        if 0 <= self._selected_idx < len(self._plugins):
            self.rule_list.setCurrentRow(self._selected_idx)
        self.rule_list.blockSignals(False)

    def _on_rule_selected(self, row: int) -> None:
        self._selected_idx = row
        self._rebuild_canvas()

    def _create_rule(self) -> None:
        p1 = self._presets[0].name if self._presets else "Club Punch"
        rule = PluginRule(
            id=f"plugin_{uuid.uuid4().hex[:8]}",
            name=f"Automation {len(self._plugins) + 1}",
            enabled=True,
            trigger=PluginTrigger(kind="VOICE_PHRASE", phrase="party mode"),
            blocks=[
                PluginBlock(id=f"blk_{uuid.uuid4().hex[:6]}", type="APPLY_PRESET", preset_name=p1),
                PluginBlock(id=f"blk_{uuid.uuid4().hex[:6]}", type="AUDIO_FEEDBACK", feedback_kind="CHIME"),
            ],
        )
        self._plugins.append(rule)
        self._selected_idx = len(self._plugins) - 1
        self._persist()
        self._refresh_rule_list()
        self._rebuild_canvas()

    def _duplicate_rule(self) -> None:
        r = self._current_rule()
        if not r:
            return
        dup = copy.deepcopy(r)
        dup.id = f"plugin_{uuid.uuid4().hex[:8]}"
        dup.name = f"{r.name[:54]} (Copy)"
        self._plugins.append(dup)
        self._selected_idx = len(self._plugins) - 1
        self._persist()
        self._refresh_rule_list()
        self._rebuild_canvas()

    def _delete_rule(self) -> None:
        if not (0 <= self._selected_idx < len(self._plugins)):
            return
        self._plugins.pop(self._selected_idx)
        self._selected_idx = min(self._selected_idx, len(self._plugins) - 1)
        self._persist()
        self._refresh_rule_list()
        self._rebuild_canvas()

    def _on_name_edited(self, text: str) -> None:
        r = self._current_rule()
        if not r:
            return
        r.name = text[:64] or "Automation"
        self._persist()
        self._refresh_rule_list()

    def _on_enabled_toggled(self, checked: bool) -> None:
        r = self._current_rule()
        if not r:
            return
        r.enabled = checked
        self._persist()
        self._refresh_rule_list()

    def _test_current_rule(self) -> None:
        r = self._current_rule()
        if r:
            self._on_test_run(copy.deepcopy(r))

    def _snap_block_to_root(self, btype: str) -> None:
        r = self._current_rule()
        if not r:
            self._create_rule()
            r = self._current_rule()
            if not r:
                return
        r.blocks.append(_default_block(btype, self._presets))
        self._persist()
        self._refresh_rule_list()
        self._rebuild_canvas()

    def _rebuild_canvas(self) -> None:
        while self.canvas_layout.count():
            item = self.canvas_layout.takeAt(0)
            w = item.widget()
            if w is not None:
                w.deleteLater()

        r = self._current_rule()
        self.edit_name.setEnabled(r is not None)
        self.chk_enabled.setEnabled(r is not None)
        self.btn_test.setEnabled(r is not None)
        if not r:
            lbl = QLabel("Click '+ New Rule' or 'Import' to build a visual automation.")
            lbl.setStyleSheet("color: #64748B; padding: 20px;")
            self.canvas_layout.addWidget(lbl)
            return

        self.edit_name.blockSignals(True)
        self.edit_name.setText(r.name)
        self.edit_name.blockSignals(False)
        self.chk_enabled.blockSignals(True)
        self.chk_enabled.setChecked(r.enabled)
        self.chk_enabled.blockSignals(False)

        # 1. SCRATCH HAT BLOCK (TRIGGER)
        hat = QFrame()
        hat.setStyleSheet(
            "QFrame { background-color: #241D0F; border: 1.5px solid #F59E0B; "
            "border-top-left-radius: 18px; border-top-right-radius: 18px; "
            "border-bottom-left-radius: 6px; border-bottom-right-radius: 6px; }"
        )
        hat_lay = QVBoxLayout(hat)
        hat_lay.setContentsMargins(12, 10, 12, 10)
        hat_title = QLabel("⚡ " + self._strings.get("plugin_trigger_label", "WHEN TRIGGER"))
        hat_title.setStyleSheet("color: #F59E0B; font-weight: 700; border: none;")
        hat_lay.addWidget(hat_title)

        trig_row = QHBoxLayout()
        cmb_trig = QComboBox()
        for code, lbl in TRIGGER_ITEMS:
            cmb_trig.addItem(lbl, code)
        idx = max(0, next((i for i, (c, _) in enumerate(TRIGGER_ITEMS) if c == r.trigger.kind), 0))
        cmb_trig.setCurrentIndex(idx)

        def _on_trig_changed(i: int) -> None:
            r.trigger.kind = cmb_trig.itemData(i)
            self._persist()
            self._rebuild_canvas()

        cmb_trig.currentIndexChanged.connect(_on_trig_changed)
        trig_row.addWidget(cmb_trig)

        if r.trigger.kind == "VOICE_PHRASE":
            edit_phrase = QLineEdit(r.trigger.phrase)
            edit_phrase.setPlaceholderText("Spoken phrase (e.g. 'party mode')")
            edit_phrase.textEdited.connect(lambda t: self._set_trigger_phrase(r, t))
            trig_row.addWidget(edit_phrase, 1)
        elif r.trigger.kind == "BATTERY_BELOW":
            sp_bat = QSpinBox()
            sp_bat.setRange(1, 99)
            sp_bat.setSuffix("%")
            sp_bat.setValue(r.trigger.threshold_percent)
            sp_bat.valueChanged.connect(lambda v: self._set_trigger_battery(r, v))
            trig_row.addWidget(QLabel("below"))
            trig_row.addWidget(sp_bat)
        hat_lay.addLayout(trig_row)
        self.canvas_layout.addWidget(hat)

        # 2. SNAPPED BLOCKS
        self._render_block_list(self.canvas_layout, r.blocks, depth=0)

    def _set_trigger_phrase(self, r: PluginRule, text: str) -> None:
        r.trigger.phrase = text[:64]
        self._persist()

    def _set_trigger_battery(self, r: PluginRule, val: int) -> None:
        r.trigger.threshold_percent = val
        self._persist()

    def _render_block_list(self, parent_layout: QVBoxLayout, blocks: List[PluginBlock], depth: int) -> None:
        for idx, blk in enumerate(blocks):
            color = BLOCK_COLORS.get(blk.type, "#06B6D4")
            notch = QFrame()
            notch.setFixedSize(22, 4)
            notch.setStyleSheet(f"background-color: {color}; border-radius: 2px; margin-left: 16px;")
            parent_layout.addWidget(notch)

            card = QFrame()
            card.setStyleSheet(
                f"QFrame {{ background-color: #141820; border: 1.2px solid {color}; border-radius: 8px; }}"
            )
            lay = QVBoxLayout(card)
            lay.setContentsMargins(10, 8, 10, 8)
            lay.setSpacing(6)

            hdr = QHBoxLayout()
            lbl = QLabel(BLOCK_LABELS.get(blk.type, blk.type))
            lbl.setStyleSheet(f"color: {color}; font-weight: 700; border: none;")
            hdr.addWidget(lbl)
            hdr.addStretch(1)

            if idx > 0:
                b_up = QPushButton("▲")
                b_up.setFixedWidth(28)
                b_up.clicked.connect(lambda _=False, lst=blocks, i=idx: self._move_block(lst, i, -1))
                hdr.addWidget(b_up)
            if idx < len(blocks) - 1:
                b_dn = QPushButton("▼")
                b_dn.setFixedWidth(28)
                b_dn.clicked.connect(lambda _=False, lst=blocks, i=idx: self._move_block(lst, i, +1))
                hdr.addWidget(b_dn)
            b_rm = QPushButton("✕")
            b_rm.setFixedWidth(28)
            b_rm.setStyleSheet("color: #FF5252;")
            b_rm.clicked.connect(lambda _=False, lst=blocks, i=idx: self._remove_block(lst, i))
            hdr.addWidget(b_rm)
            lay.addLayout(hdr)

            self._build_block_controls(lay, blk, depth)
            parent_layout.addWidget(card)

    def _move_block(self, lst: List[PluginBlock], idx: int, delta: int) -> None:
        new_i = idx + delta
        if 0 <= new_i < len(lst):
            lst[idx], lst[new_i] = lst[new_i], lst[idx]
            self._persist()
            self._rebuild_canvas()

    def _remove_block(self, lst: List[PluginBlock], idx: int) -> None:
        if 0 <= idx < len(lst):
            lst.pop(idx)
            self._persist()
            self._refresh_rule_list()
            self._rebuild_canvas()

    def _build_block_controls(self, lay: QVBoxLayout, blk: PluginBlock, depth: int) -> None:
        row = QHBoxLayout()
        btype = blk.type

        if btype == "APPLY_PRESET":
            cmb = QComboBox()
            names = [p.name for p in self._presets]
            if blk.preset_name and blk.preset_name not in names:
                names.insert(0, blk.preset_name)
            for n in names:
                cmb.addItem(n)
            cmb.setCurrentText(blk.preset_name)
            cmb.currentTextChanged.connect(lambda t, b=blk: self._update_attr(b, "preset_name", t))
            row.addWidget(cmb, 1)

        elif btype == "TOGGLE_BASS":
            cmb = QComboBox()
            for act in ("TOGGLE", "ON", "OFF"):
                cmb.addItem(act)
            cmb.setCurrentText(blk.bass_action)
            cmb.currentTextChanged.connect(lambda t, b=blk: self._update_attr(b, "bass_action", t))
            row.addWidget(cmb)

        elif btype == "ADJUST_PARAMETER":
            cmb = QComboBox()
            for t in ("THRESHOLD_DB", "ATTACK_MS", "RELEASE_MS", *(f"BAND_{i}" for i in range(10))):
                cmb.addItem(t)
            cmb.setCurrentText(blk.param_target)
            cmb.currentTextChanged.connect(lambda t, b=blk: self._update_attr(b, "param_target", t))
            sp = QDoubleSpinBox()
            sp.setRange(-500.0, 500.0)
            sp.setSingleStep(1.0)
            sp.setValue(blk.delta)
            sp.valueChanged.connect(lambda v, b=blk: self._update_attr(b, "delta", float(v)))
            row.addWidget(cmb, 1)
            row.addWidget(QLabel("Delta:"))
            row.addWidget(sp)

        elif btype == "WAIT_DELAY":
            sp = QSpinBox()
            sp.setRange(50, 10000)
            sp.setSingleStep(100)
            sp.setSuffix(" ms")
            sp.setValue(blk.delay_ms)
            sp.valueChanged.connect(lambda v, b=blk: self._update_attr(b, "delay_ms", int(v)))
            row.addWidget(sp)

        elif btype == "CYCLE_PRESETS":
            ed = QLineEdit(", ".join(blk.preset_names))
            ed.setPlaceholderText("Comma-separated preset names")
            ed.textEdited.connect(
                lambda t, b=blk: self._update_attr(b, "preset_names", [x.strip() for x in t.split(",") if x.strip()])
            )
            row.addWidget(ed, 1)

        elif btype == "MEDIA_CONTROL":
            cmb = QComboBox()
            for act in ("PLAY_PAUSE", "NEXT", "PREVIOUS", "VOLUME_UP", "VOLUME_DOWN"):
                cmb.addItem(act)
            cmb.setCurrentText(blk.media_action)
            cmb.currentTextChanged.connect(lambda t, b=blk: self._update_attr(b, "media_action", t))
            row.addWidget(cmb)

        elif btype == "LAUNCH_TARGET":
            ed = QLineEdit(blk.target_uri)
            ed.setPlaceholderText("https://... or app command")
            ed.textEdited.connect(lambda t, b=blk: self._update_attr(b, "target_uri", t))
            row.addWidget(ed, 1)

        elif btype == "SHOW_NOTIFICATION":
            ed_t = QLineEdit(blk.title)
            ed_t.setPlaceholderText("Title")
            ed_t.textEdited.connect(lambda t, b=blk: self._update_attr(b, "title", t))
            ed_m = QLineEdit(blk.message)
            ed_m.setPlaceholderText("Message")
            ed_m.textEdited.connect(lambda t, b=blk: self._update_attr(b, "message", t))
            row.addWidget(ed_t, 1)
            row.addWidget(ed_m, 2)

        elif btype == "AUDIO_FEEDBACK":
            cmb = QComboBox()
            for k in ("CHIME", "TTS"):
                cmb.addItem(k)
            cmb.setCurrentText(blk.feedback_kind)
            cmb.currentTextChanged.connect(lambda t, b=blk: self._update_attr(b, "feedback_kind", t))
            ed = QLineEdit(blk.message)
            ed.setPlaceholderText("TTS message (if TTS)")
            ed.textEdited.connect(lambda t, b=blk: self._update_attr(b, "message", t))
            row.addWidget(cmb)
            row.addWidget(ed, 1)

        elif btype == "IF_ELSE":
            cmb = QComboBox()
            for ck in ("BASS_IS_ON", "ACTIVE_PRESET_IS", "BATTERY_BELOW", "MEDIA_CATEGORY_IS"):
                cmb.addItem(ck)
            cmb.setCurrentText(blk.condition_kind)

            def _on_ck(t: str, b: PluginBlock = blk) -> None:
                b.condition_kind = t
                self._persist()
                self._rebuild_canvas()

            cmb.currentTextChanged.connect(_on_ck)
            row.addWidget(cmb)
            if blk.condition_kind in ("ACTIVE_PRESET_IS", "MEDIA_CATEGORY_IS"):
                ed = QLineEdit(blk.condition_value)
                ed.setPlaceholderText("MUSIC / VIDEO / VOICE or Preset Name")
                ed.textEdited.connect(lambda t, b=blk: self._update_attr(b, "condition_value", t))
                row.addWidget(ed, 1)
            elif blk.condition_kind == "BATTERY_BELOW":
                sp = QSpinBox()
                sp.setRange(1, 100)
                sp.setSuffix("%")
                sp.setValue(blk.condition_int)
                sp.valueChanged.connect(lambda v, b=blk: self._update_attr(b, "condition_int", int(v)))
                row.addWidget(sp)

        lay.addLayout(row)

        if btype == "IF_ELSE" and depth < 2:
            for branch_label, branch_list in (("THEN", blk.then_blocks), ("ELSE", blk.else_blocks)):
                box = QFrame()
                box.setStyleSheet("QFrame { background-color: #101319; border: 1px dashed #6B21A8; border-radius: 6px; }")
                bl = QVBoxLayout(box)
                bl.setContentsMargins(8, 6, 8, 6)
                bh = QHBoxLayout()
                tl = QLabel(branch_label)
                tl.setStyleSheet("color: #C084FC; font-weight: 700; border: none;")
                b_add = QPushButton(f"+ {branch_label} Action")
                b_add.clicked.connect(
                    lambda _=False, lst=branch_list: self._add_nested_block(lst)
                )
                bh.addWidget(tl)
                bh.addStretch(1)
                bh.addWidget(b_add)
                bl.addLayout(bh)
                self._render_block_list(bl, branch_list, depth + 1)
                lay.addWidget(box)

    def _add_nested_block(self, lst: List[PluginBlock]) -> None:
        lst.append(_default_block("TOGGLE_BASS", self._presets))
        self._persist()
        self._rebuild_canvas()

    def _update_attr(self, blk: PluginBlock, attr: str, value: object) -> None:
        setattr(blk, attr, value)
        self._persist()

    def _export_rule_dialog(self) -> None:
        r = self._current_rule()
        if not r:
            return
        try:
            code = export_plugin_share_code(r)
            raw_json = export_plugin_json(r)
        except Exception as exc:
            QMessageBox.warning(self, "Validation Error", str(exc))
            return

        dlg = QDialog(self)
        dlg.setWindowTitle(f"Export Plugin: {r.name}")
        dlg.resize(520, 260)
        lay = QVBoxLayout(dlg)
        lay.addWidget(QLabel("Share Code (CRUSHER_PLUGIN1:...):"))
        txt = QTextEdit()
        txt.setReadOnly(True)
        txt.setPlainText(code)
        lay.addWidget(txt)
        row = QHBoxLayout()
        b_copy = QPushButton("Copy Share Code")
        b_copy.clicked.connect(lambda: QApplication.clipboard().setText(code))
        b_save = QPushButton("Save .json")

        def _save_file() -> None:
            path, _ = QFileDialog.getSaveFileName(
                dlg, "Save Plugin JSON", f"{r.name.replace(' ', '_')}.crusherplugin.json", "JSON (*.json)"
            )
            if path:
                with open(path, "w", encoding="utf-8") as fh:
                    fh.write(raw_json)

        b_save.clicked.connect(_save_file)
        b_ok = QPushButton("OK")
        b_ok.clicked.connect(dlg.accept)
        row.addWidget(b_copy)
        row.addWidget(b_save)
        row.addStretch(1)
        row.addWidget(b_ok)
        lay.addLayout(row)
        dlg.exec()

    def _import_rule_dialog(self) -> None:
        dlg = QDialog(self)
        dlg.setWindowTitle("Import Plugin (Share Code or .json)")
        dlg.resize(540, 320)
        lay = QVBoxLayout(dlg)
        lay.addWidget(QLabel("Paste CRUSHER_PLUGIN1:... share string or JSON, or load a .json file:"))
        txt = QTextEdit()
        lay.addWidget(txt)
        preview_lbl = QLabel("")
        preview_lbl.setWordWrap(True)
        lay.addWidget(preview_lbl)

        parsed_holder: List[Optional[PluginRule]] = [None]
        b_apply = QPushButton("Import Plugin")
        b_apply.setEnabled(False)

        def _validate() -> None:
            raw = txt.toPlainText().strip()
            if not raw:
                preview_lbl.setText("")
                parsed_holder[0] = None
                b_apply.setEnabled(False)
                return
            try:
                rule = import_plugin_from_string(raw)
                parsed_holder[0] = rule
                preview_lbl.setStyleSheet("color: #10B981;")
                preview_lbl.setText(f"✓ Valid Plugin: {rule.name} | Trigger: {rule.trigger.kind} | {len(rule.blocks)} blocks")
                b_apply.setEnabled(True)
            except Exception as exc:
                parsed_holder[0] = None
                preview_lbl.setStyleSheet("color: #FF5252;")
                preview_lbl.setText(f"✗ {exc}")
                b_apply.setEnabled(False)

        txt.textChanged.connect(_validate)

        def _load_file() -> None:
            path, _ = QFileDialog.getOpenFileName(dlg, "Open Plugin JSON", "", "JSON (*.json);;All Files (*)")
            if path:
                with open(path, "r", encoding="utf-8") as fh:
                    txt.setPlainText(fh.read())

        row = QHBoxLayout()
        b_load = QPushButton("Load .json")
        b_load.clicked.connect(_load_file)
        b_cancel = QPushButton("Cancel")
        b_cancel.clicked.connect(dlg.reject)
        b_apply.clicked.connect(dlg.accept)
        row.addWidget(b_load)
        row.addStretch(1)
        row.addWidget(b_cancel)
        row.addWidget(b_apply)
        lay.addLayout(row)

        if dlg.exec() == QDialog.Accepted and parsed_holder[0] is not None:
            imported = parsed_holder[0]
            imported.id = f"plugin_{uuid.uuid4().hex[:8]}"
            self._plugins.append(imported)
            self._selected_idx = len(self._plugins) - 1
            self._persist()
            self._refresh_rule_list()
            self._rebuild_canvas()
