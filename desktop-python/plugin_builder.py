"""Visual Block Plugin Builder dialog for Desktop (PySide6).

Fixes & Features:
- Strict Companion Obsidian/Aluminum dark design system (zero emojis).
- Deferred canvas rebuilds via QTimer.singleShot(0, ...) so Qt never destroys a
  QComboBox, QPushButton, or QDrag source/target synchronously inside its own signal/dropEvent.
- Safe non-throwing persistence with live inline validation feedback (clearing a voice
  phrase or switching trigger types while editing never throws in a Qt slot).
- True Qt Drag-and-Drop (QDrag/QMimeData with drag pixmap, generous drop slots,
  full IF/ELSE branch drop containers, accurate same-list index adjustment, and
  ancestor-drop recursion guard) plus one-click Up/Down reorder buttons.
- Compact 2x4 grid for System Info variable chips ({time}, {date}, {device_battery}, ...).
"""

from __future__ import annotations

import copy
import json
import uuid
from typing import Callable, Dict, List, Optional, Tuple

from PySide6.QtCore import QMimeData, QPoint, Qt, QTimer
from PySide6.QtGui import QColor, QDrag, QFont, QPainter, QPixmap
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
    PLUGIN_MAX_DEPTH,
    BassPreset,
    PluginBlock,
    PluginRule,
    PluginTrigger,
    export_plugin_json,
    export_plugin_share_code,
    import_plugin_from_string,
    validate_plugin_rule,
)
from plugin_engine import AVAILABLE_PLUGIN_VARIABLES

MIME_CRUSHER_BLOCK = "application/x-crusher-block"

TRIGGER_ITEMS = [
    ("VOICE_PHRASE", "Voice Phrase"),
    ("BUTTON_SINGLE", "Button 1x"),
    ("BUTTON_DOUBLE", "Button 2x"),
    ("BUTTON_TRIPLE", "Button 3x"),
    ("BUTTON_LONG", "Button Hold"),
    ("WHEEL_UP", "Wheel Up"),
    ("WHEEL_DOWN", "Wheel Down"),
    ("ON_CONNECT", "On Connect"),
    ("BATTERY_BELOW", "Headset Battery < %"),
]

CONDITION_ITEMS = [
    ("BASS_IS_ON", "Bass Is On"),
    ("ACTIVE_PRESET_IS", "Active Preset"),
    ("BATTERY_BELOW", "Headset Battery < %"),
    ("MEDIA_CATEGORY_IS", "Media Category"),
    ("DEVICE_BATTERY_BELOW", "Laptop Battery < %"),
    ("DEVICE_CHARGING", "Laptop Charging"),
    ("FOREGROUND_APP_IS", "Foreground App"),
    ("TIME_BETWEEN", "Time Between (HH:mm)"),
]

BLOCK_PALETTE = [
    ("IF_ELSE", "IF / ELSE", "#9CA3AF"),
    ("WAIT_DELAY", "WAIT (MS)", "#9CA3AF"),
    ("CYCLE_PRESETS", "CYCLE PRESETS", "#9CA3AF"),
    ("APPLY_PRESET", "APPLY PRESET", "#ECEEF2"),
    ("TOGGLE_BASS", "BASS ON / OFF", "#ECEEF2"),
    ("ADJUST_PARAMETER", "ADJUST +/-", "#ECEEF2"),
    ("MEDIA_CONTROL", "MEDIA / VOL", "#34D399"),
    ("LAUNCH_TARGET", "LAUNCH APP / URL", "#34D399"),
    ("SHOW_NOTIFICATION", "NOTIFICATION", "#34D399"),
    ("AUDIO_FEEDBACK", "CHIME / TTS", "#34D399"),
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
        condition_value_2="07:00",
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
        message="Time is {time}, battery {device_battery}%",
        feedback_kind="CHIME",
    )


def _render_drag_badge(text: str, accent_hex: str) -> QPixmap:
    pix = QPixmap(180, 28)
    pix.fill(Qt.transparent)
    p = QPainter(pix)
    p.setRenderHint(QPainter.Antialiasing)
    p.setBrush(QColor("#1C1E23"))
    p.setPen(QColor(accent_hex))
    p.drawRoundedRect(1, 1, 178, 26, 7, 7)
    p.setPen(QColor("#F3F4F6"))
    p.setFont(QFont("Segoe UI", 9, QFont.Bold))
    p.drawText(10, 18, text[:22])
    p.end()
    return pix


def _contains_block_id(blk: PluginBlock, target_id: str) -> bool:
    if blk.id == target_id:
        return True
    return any(_contains_block_id(c, target_id) for c in blk.then_blocks) or any(
        _contains_block_id(c, target_id) for c in blk.else_blocks
    )


def _find_block_location(
    blocks: List[PluginBlock],
    target_id: str,
    parent_id: Optional[str] = None,
    branch: str = "ROOT",
) -> Optional[Tuple[Optional[str], str, int]]:
    for idx, b in enumerate(blocks):
        if b.id == target_id:
            return (parent_id, branch, idx)
        loc = _find_block_location(b.then_blocks, target_id, b.id, "THEN")
        if loc is not None:
            return loc
        loc = _find_block_location(b.else_blocks, target_id, b.id, "ELSE")
        if loc is not None:
            return loc
    return None


def _extract_block_by_id(blocks: List[PluginBlock], target_id: str) -> Tuple[Optional[PluginBlock], List[PluginBlock]]:
    found: Optional[PluginBlock] = None
    out: List[PluginBlock] = []
    for b in blocks:
        if b.id == target_id:
            found = b
            continue
        f_then, new_then = _extract_block_by_id(b.then_blocks, target_id)
        if f_then is not None:
            found = f_then
        f_else, new_else = _extract_block_by_id(b.else_blocks, target_id)
        if f_else is not None:
            found = f_else
        b.then_blocks = new_then
        b.else_blocks = new_else
        out.append(b)
    return found, out


def _insert_block_at(
    blocks: List[PluginBlock],
    parent_id: Optional[str],
    branch: str,
    index: int,
    blk: PluginBlock,
) -> List[PluginBlock]:
    if parent_id is None:
        out = list(blocks)
        idx = max(0, min(len(out), index))
        out.insert(idx, blk)
        return out
    for b in blocks:
        if b.id == parent_id and b.type == "IF_ELSE":
            target_lst = b.then_blocks if branch == "THEN" else b.else_blocks
            idx = max(0, min(len(target_lst), index))
            target_lst.insert(idx, blk)
            return blocks
        _insert_block_at(b.then_blocks, parent_id, branch, index, blk)
        _insert_block_at(b.else_blocks, parent_id, branch, index, blk)
    return blocks


class _DropZoneWidget(QFrame):
    """Generous snap slot that accepts dragged blocks from the canvas or palette."""

    def __init__(
        self,
        parent_id: Optional[str],
        branch: str,
        index: int,
        on_drop_payload: Callable[[dict, Optional[str], str, int], None],
        empty_placeholder: bool = False,
    ) -> None:
        super().__init__()
        self._parent_id = parent_id
        self._branch = branch
        self._index = index
        self._on_drop_payload = on_drop_payload
        self._empty_placeholder = empty_placeholder
        self.setAcceptDrops(True)
        self.setFixedHeight(26 if empty_placeholder else 14)

        if empty_placeholder:
            lay = QHBoxLayout(self)
            lay.setContentsMargins(6, 0, 6, 0)
            lbl = QLabel("Drop any block here")
            lbl.setAlignment(Qt.AlignCenter)
            lbl.setStyleSheet("color: #606572; font-size: 10.5px; border: none; background: transparent;")
            lay.addWidget(lbl)

        self._set_active(False)

    def _set_active(self, active: bool) -> None:
        if active:
            self.setStyleSheet(
                "QFrame { background-color: rgba(212, 163, 89, 0.35); border: 1.5px solid #D4A359; border-radius: 5px; }"
            )
        elif self._empty_placeholder:
            self.setStyleSheet(
                "QFrame { background-color: #0E1014; border: 1px dashed #252830; border-radius: 6px; }"
            )
        else:
            self.setStyleSheet("QFrame { background-color: transparent; border: none; }")

    def dragEnterEvent(self, event) -> None:
        if event.mimeData().hasFormat(MIME_CRUSHER_BLOCK):
            self._set_active(True)
            event.acceptProposedAction()
        else:
            event.ignore()

    def dragLeaveEvent(self, event) -> None:
        self._set_active(False)

    def dropEvent(self, event) -> None:
        self._set_active(False)
        if not event.mimeData().hasFormat(MIME_CRUSHER_BLOCK):
            event.ignore()
            return
        try:
            raw = bytes(event.mimeData().data(MIME_CRUSHER_BLOCK)).decode("utf-8")
            payload = json.loads(raw)
            # Accept first, then defer tree mutation & UI rebuild outside dropEvent C++ stack
            event.acceptProposedAction()
            QTimer.singleShot(
                0,
                lambda p=payload, pid=self._parent_id, br=self._branch, idx=self._index: self._on_drop_payload(
                    p, pid, br, idx
                ),
            )
        except Exception:
            event.ignore()


class _BranchDropFrame(QFrame):
    """IF/ELSE branch container that also accepts drops anywhere on its border/header."""

    def __init__(
        self,
        parent_id: str,
        branch: str,
        on_drop_payload: Callable[[dict, Optional[str], str, int], None],
    ) -> None:
        super().__init__()
        self._parent_id = parent_id
        self._branch = branch
        self._on_drop_payload = on_drop_payload
        self.setAcceptDrops(True)
        self._set_highlight(False)

    def _set_highlight(self, active: bool) -> None:
        if active:
            self.setStyleSheet(
                "QFrame { background-color: #111319; border: 1.5px solid #D4A359; border-radius: 7px; }"
            )
        else:
            self.setStyleSheet(
                "QFrame { background-color: #0A0B0D; border: 1px dashed #2E333E; border-radius: 7px; }"
            )

    def dragEnterEvent(self, event) -> None:
        if event.mimeData().hasFormat(MIME_CRUSHER_BLOCK):
            self._set_highlight(True)
            event.acceptProposedAction()
        else:
            event.ignore()

    def dragLeaveEvent(self, event) -> None:
        self._set_highlight(False)

    def dropEvent(self, event) -> None:
        self._set_highlight(False)
        if not event.mimeData().hasFormat(MIME_CRUSHER_BLOCK):
            event.ignore()
            return
        try:
            raw = bytes(event.mimeData().data(MIME_CRUSHER_BLOCK)).decode("utf-8")
            payload = json.loads(raw)
            event.acceptProposedAction()
            QTimer.singleShot(
                0,
                lambda p=payload, pid=self._parent_id, br=self._branch: self._on_drop_payload(p, pid, br, 999),
            )
        except Exception:
            event.ignore()


class _DragHandleLabel(QLabel):
    """Drag handle on a block card that initiates a safe QDrag operation with a visual badge."""

    def __init__(self, block_id: str, label_text: str, accent_hex: str) -> None:
        super().__init__("::")
        self._block_id = block_id
        self._label_text = label_text
        self._accent_hex = accent_hex
        self._press_pos: Optional[QPoint] = None
        self.setCursor(Qt.OpenHandCursor)
        self.setToolTip("Drag to reorder or move into/out of IF/ELSE branches")
        self.setStyleSheet(
            "color: #8B909C; font-family: Consolas; font-weight: 700; padding: 2px 6px; border: none;"
        )

    def mousePressEvent(self, event) -> None:
        if event.button() == Qt.LeftButton:
            self._press_pos = event.position().toPoint()
        super().mousePressEvent(event)

    def mouseReleaseEvent(self, event) -> None:
        self._press_pos = None
        super().mouseReleaseEvent(event)

    def mouseMoveEvent(self, event) -> None:
        if (
            self._press_pos is not None
            and (event.buttons() & Qt.LeftButton)
            and (event.position().toPoint() - self._press_pos).manhattanLength() >= 6
        ):
            self._press_pos = None
            drag = QDrag(self)
            mime = QMimeData()
            payload = json.dumps({"kind": "move", "block_id": self._block_id}).encode("utf-8")
            mime.setData(MIME_CRUSHER_BLOCK, payload)
            drag.setMimeData(mime)
            drag.setPixmap(_render_drag_badge(self._label_text, self._accent_hex))
            drag.exec(Qt.MoveAction)
            return
        super().mouseMoveEvent(event)


class _PaletteBlockButton(QPushButton):
    """Block palette button supporting both click-to-snap and drag-and-drop onto any slot."""

    def __init__(self, btype: str, label: str, color: str, on_click: Callable[[str], None]) -> None:
        super().__init__(f"+ {label}")
        self._btype = btype
        self._label = label
        self._color = color
        self._press_pos: Optional[QPoint] = None
        self._dragged = False
        self.setStyleSheet(
            f"background-color: #141518; color: {color}; "
            f"border: 1px solid #252830; border-radius: 8px; font-weight: 600; padding: 6px;"
        )
        self.clicked.connect(self._handle_click)
        self._on_click = on_click

    def _handle_click(self) -> None:
        if not self._dragged:
            self._on_click(self._btype)
        self._dragged = False

    def mousePressEvent(self, event) -> None:
        if event.button() == Qt.LeftButton:
            self._press_pos = event.position().toPoint()
            self._dragged = False
        super().mousePressEvent(event)

    def mouseReleaseEvent(self, event) -> None:
        self._press_pos = None
        super().mouseReleaseEvent(event)

    def mouseMoveEvent(self, event) -> None:
        if (
            self._press_pos is not None
            and (event.buttons() & Qt.LeftButton)
            and (event.position().toPoint() - self._press_pos).manhattanLength() >= 8
        ):
            self._press_pos = None
            self._dragged = True
            drag = QDrag(self)
            mime = QMimeData()
            payload = json.dumps({"kind": "new", "block_type": self._btype}).encode("utf-8")
            mime.setData(MIME_CRUSHER_BLOCK, payload)
            drag.setMimeData(mime)
            drag.setPixmap(_render_drag_badge(self._label, self._color))
            drag.exec(Qt.CopyAction)
            return
        super().mouseMoveEvent(event)


class PluginBuilderDialog(QDialog):
    """Snap-together visual block editor with safe Qt lifecycle, DnD, & arbitrary nested IF/ELSE."""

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
        self._rebuild_pending: bool = False

        self.setWindowTitle(strings.get("plugin_builder_title", "Visual Block Plugin Builder"))
        self.resize(1020, 720)
        self.setStyleSheet(
            """
            QDialog { background-color: #0A0B0D; color: #F3F4F6; }
            QLabel { color: #E5E7EB; }
            QLineEdit, QComboBox, QSpinBox, QDoubleSpinBox, QTextEdit {
                background-color: #141518; color: #F3F4F6;
                border: 1px solid #252830; border-radius: 7px; padding: 4px 7px;
            }
            QComboBox QAbstractItemView {
                background-color: #141518; color: #F3F4F6;
                selection-background-color: #252830; border: 1px solid #252830;
            }
            QLineEdit:focus, QComboBox:focus, QSpinBox:focus { border-color: #D4A359; }
            QPushButton {
                background-color: #1C1E23; color: #F3F4F6;
                border: 1px solid #252830; border-radius: 8px; padding: 5px 10px;
            }
            QPushButton:hover { border-color: #ECEEF2; }
            QListWidget {
                background-color: #141518; color: #F3F4F6;
                border: 1px solid #252830; border-radius: 10px;
            }
            QListWidget::item:selected {
                background-color: #1C1E23; color: #D4A359;
            }
            """
        )

        root = QHBoxLayout(self)
        root.setSpacing(12)

        # LEFT PANE: Rules List + Management + Import/Export
        left = QVBoxLayout()
        left.setSpacing(8)
        lbl_rules = QLabel(strings.get("plugin_builder_title", "Visual Block Plugin Builder"))
        lbl_rules.setStyleSheet("font-size: 14px; font-weight: 700; color: #F3F4F6;")
        left.addWidget(lbl_rules)

        self.rule_list = QListWidget()
        self.rule_list.setFixedWidth(245)
        self.rule_list.currentRowChanged.connect(self._on_rule_selected)
        left.addWidget(self.rule_list, 1)

        btn_new = QPushButton(strings.get("plugin_new_rule", "+ New Rule"))
        btn_new.setStyleSheet("background-color: #ECEEF2; color: #0A0B0D; font-weight: 700;")
        btn_new.clicked.connect(self._create_rule)
        left.addWidget(btn_new)

        row_dup_del = QHBoxLayout()
        btn_dup = QPushButton(strings.get("plugin_duplicate", "Duplicate"))
        btn_dup.clicked.connect(self._duplicate_rule)
        btn_del = QPushButton("Delete")
        btn_del.setStyleSheet("color: #F87171;")
        btn_del.clicked.connect(self._delete_rule)
        row_dup_del.addWidget(btn_dup, 1)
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

        # RIGHT PANE: Visual Block Canvas + Status + Draggable Block Palette
        right = QVBoxLayout()
        right.setSpacing(8)

        top_bar = QHBoxLayout()
        self.edit_name = QLineEdit()
        self.edit_name.setPlaceholderText("Automation Name")
        self.edit_name.textEdited.connect(self._on_name_edited)
        self.chk_enabled = QCheckBox("Enabled")
        self.chk_enabled.toggled.connect(self._on_enabled_toggled)
        self.btn_test = QPushButton(strings.get("plugin_test_run", "Test Run"))
        self.btn_test.setStyleSheet("color: #34D399; font-weight: 700;")
        self.btn_test.clicked.connect(self._test_current_rule)
        top_bar.addWidget(self.edit_name, 1)
        top_bar.addWidget(self.chk_enabled)
        top_bar.addWidget(self.btn_test)
        right.addLayout(top_bar)

        self.status_lbl = QLabel("")
        self.status_lbl.setStyleSheet("color: #D4A359; font-size: 11px;")
        self.status_lbl.hide()
        right.addWidget(self.status_lbl)

        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.canvas_host = QWidget()
        self.canvas_layout = QVBoxLayout(self.canvas_host)
        self.canvas_layout.setAlignment(Qt.AlignTop)
        self.canvas_layout.setSpacing(2)
        self.scroll.setWidget(self.canvas_host)
        right.addWidget(self.scroll, 1)

        pal_lbl = QLabel(
            f"{strings.get('plugin_add_block', 'Snap Block')}  (Click to append or drag into any slot / IF / ELSE branch)"
        )
        pal_lbl.setStyleSheet("font-size: 11.5px; font-weight: 600; color: #8B909C;")
        right.addWidget(pal_lbl)

        pal_grid = QGridLayout()
        pal_grid.setSpacing(6)
        for idx, (btype, lbl, color) in enumerate(BLOCK_PALETTE):
            b = _PaletteBlockButton(btype, lbl, color, self._snap_block_to_root)
            pal_grid.addWidget(b, idx // 5, idx % 5)
        right.addLayout(pal_grid)

        root.addLayout(right, 1)

        self._refresh_rule_list()
        self._rebuild_canvas()

    def _persist(self) -> None:
        """Persists all valid rules safely without ever raising an uncaught exception in a Qt slot."""
        valid_rules: List[PluginRule] = []
        warning_msg = ""
        for r in self._plugins:
            try:
                valid_rules.append(validate_plugin_rule(copy.deepcopy(r)))
            except Exception as exc:
                if r is self._current_rule():
                    warning_msg = f"Draft not saved yet: {exc}"
        if warning_msg:
            self.status_lbl.setText(warning_msg)
            self.status_lbl.show()
        else:
            self.status_lbl.hide()
        try:
            self._on_save_plugins(valid_rules)
        except Exception as exc:
            self.status_lbl.setText(f"Save warning: {exc}")
            self.status_lbl.show()

    def _schedule_rebuild(self) -> None:
        """Defers canvas reconstruction to the next event-loop tick so active Qt widgets aren't destroyed mid-signal."""
        if self._rebuild_pending:
            return
        self._rebuild_pending = True
        QTimer.singleShot(0, self._run_scheduled_rebuild)

    def _run_scheduled_rebuild(self) -> None:
        self._rebuild_pending = False
        self._refresh_rule_list()
        self._rebuild_canvas()

    def _current_rule(self) -> Optional[PluginRule]:
        if 0 <= self._selected_idx < len(self._plugins):
            return self._plugins[self._selected_idx]
        return None

    def _refresh_rule_list(self) -> None:
        self.rule_list.blockSignals(True)
        self.rule_list.clear()
        for r in self._plugins:
            prefix = "ON " if r.enabled else "OFF"
            item = QListWidgetItem(f"[{prefix}]  {r.name}  ({len(r.blocks)})")
            self.rule_list.addItem(item)
        if 0 <= self._selected_idx < len(self._plugins):
            self.rule_list.setCurrentRow(self._selected_idx)
        self.rule_list.blockSignals(False)

    def _on_rule_selected(self, row: int) -> None:
        self._selected_idx = row
        self._schedule_rebuild()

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
        self._schedule_rebuild()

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
        self._schedule_rebuild()

    def _delete_rule(self) -> None:
        if not (0 <= self._selected_idx < len(self._plugins)):
            return
        self._plugins.pop(self._selected_idx)
        self._selected_idx = min(self._selected_idx, len(self._plugins) - 1)
        self._persist()
        self._schedule_rebuild()

    def _on_name_edited(self, text: str) -> None:
        r = self._current_rule()
        if not r:
            return
        r.name = text[:64]
        self._persist()
        item = self.rule_list.item(self._selected_idx)
        if item is not None:
            prefix = "ON " if r.enabled else "OFF"
            item.setText(f"[{prefix}]  {r.name or 'Untitled'}  ({len(r.blocks)})")

    def _on_enabled_toggled(self, checked: bool) -> None:
        r = self._current_rule()
        if not r:
            return
        r.enabled = checked
        self._persist()
        item = self.rule_list.item(self._selected_idx)
        if item is not None:
            prefix = "ON " if r.enabled else "OFF"
            item.setText(f"[{prefix}]  {r.name or 'Untitled'}  ({len(r.blocks)})")

    def _test_current_rule(self) -> None:
        r = self._current_rule()
        if not r:
            return
        try:
            validated = validate_plugin_rule(copy.deepcopy(r))
            self.status_lbl.hide()
            self._on_test_run(validated)
        except Exception as exc:
            self.status_lbl.setText(f"Cannot test rule: {exc}")
            self.status_lbl.show()

    def _snap_block_to_root(self, btype: str) -> None:
        r = self._current_rule()
        if not r:
            self._create_rule()
            r = self._current_rule()
            if not r:
                return
        r.blocks.append(_default_block(btype, self._presets))
        self._persist()
        self._schedule_rebuild()

    def _handle_drop_payload(
        self,
        payload: dict,
        parent_id: Optional[str],
        branch: str,
        index: int,
    ) -> None:
        r = self._current_rule()
        if not r:
            return
        kind = payload.get("kind")
        if kind == "new":
            btype = str(payload.get("block_type", "TOGGLE_BASS"))
            blk = _default_block(btype, self._presets)
            r.blocks = _insert_block_at(r.blocks, parent_id, branch, index, blk)
        elif kind == "move":
            bid = str(payload.get("block_id", ""))
            old_loc = _find_block_location(r.blocks, bid)
            extracted, remaining = _extract_block_by_id(r.blocks, bid)
            if extracted is None:
                return
            if parent_id is not None and _contains_block_id(extracted, parent_id):
                return  # Prevent dropping an IF/ELSE container inside itself
            adj_index = index
            if old_loc is not None and old_loc[0] == parent_id and old_loc[1] == branch and old_loc[2] < index:
                adj_index = max(0, index - 1)
            r.blocks = _insert_block_at(remaining, parent_id, branch, adj_index, extracted)
        else:
            return
        self._persist()
        self._schedule_rebuild()

    def _rebuild_canvas(self) -> None:
        v_scroll = self.scroll.verticalScrollBar().value()
        while self.canvas_layout.count():
            item = self.canvas_layout.takeAt(0)
            w = item.widget()
            if w is not None:
                w.setParent(None)
                w.deleteLater()

        r = self._current_rule()
        self.edit_name.setEnabled(r is not None)
        self.chk_enabled.setEnabled(r is not None)
        self.btn_test.setEnabled(r is not None)
        if not r:
            lbl = QLabel("Click '+ New Rule' or 'Import' to build a visual automation.")
            lbl.setStyleSheet("color: #606572; padding: 20px;")
            self.canvas_layout.addWidget(lbl)
            return

        self.edit_name.blockSignals(True)
        self.edit_name.setText(r.name)
        self.edit_name.blockSignals(False)
        self.chk_enabled.blockSignals(True)
        self.chk_enabled.setChecked(r.enabled)
        self.chk_enabled.blockSignals(False)

        # 1. TRIGGER HAT BLOCK
        hat = QFrame()
        hat.setStyleSheet(
            "QFrame { background-color: #141518; border: 1.5px solid #D4A359; "
            "border-top-left-radius: 16px; border-top-right-radius: 16px; "
            "border-bottom-left-radius: 8px; border-bottom-right-radius: 8px; }"
        )
        hat_lay = QVBoxLayout(hat)
        hat_lay.setContentsMargins(12, 10, 12, 10)
        hat_title = QLabel(self._strings.get("plugin_trigger_label", "WHEN TRIGGER"))
        hat_title.setStyleSheet("color: #D4A359; font-weight: 700; letter-spacing: 0.8px; border: none;")
        hat_lay.addWidget(hat_title)

        trig_row = QHBoxLayout()
        cmb_trig = QComboBox()
        for code, lbl in TRIGGER_ITEMS:
            cmb_trig.addItem(lbl, code)
        idx = max(0, next((i for i, (c, _) in enumerate(TRIGGER_ITEMS) if c == r.trigger.kind), 0))
        cmb_trig.setCurrentIndex(idx)

        def _on_trig_changed(i: int, box: QComboBox = cmb_trig, rule: PluginRule = r) -> None:
            new_kind = str(box.itemData(i))
            rule.trigger.kind = new_kind
            if new_kind == "VOICE_PHRASE" and not rule.trigger.phrase.strip():
                rule.trigger.phrase = "my command"
            self._persist()
            self._schedule_rebuild()

        cmb_trig.currentIndexChanged.connect(_on_trig_changed)
        trig_row.addWidget(cmb_trig)

        if r.trigger.kind == "VOICE_PHRASE":
            edit_phrase = QLineEdit(r.trigger.phrase)
            edit_phrase.setPlaceholderText("Spoken phrase (e.g. 'party mode')")
            edit_phrase.textEdited.connect(lambda t, rule=r: self._set_trigger_phrase(rule, t))
            trig_row.addWidget(edit_phrase, 1)
        elif r.trigger.kind == "BATTERY_BELOW":
            sp_bat = QSpinBox()
            sp_bat.setRange(1, 99)
            sp_bat.setSuffix("%")
            sp_bat.setValue(r.trigger.threshold_percent)
            sp_bat.valueChanged.connect(lambda v, rule=r: self._set_trigger_battery(rule, v))
            trig_row.addWidget(QLabel("below"))
            trig_row.addWidget(sp_bat)
        hat_lay.addLayout(trig_row)
        self.canvas_layout.addWidget(hat)

        # 2. DRAGGABLE & NESTABLE BLOCK STACK
        self._render_block_list(self.canvas_layout, r.blocks, parent_id=None, branch="ROOT", depth=0)
        QTimer.singleShot(0, lambda pos=v_scroll: self.scroll.verticalScrollBar().setValue(pos))

    def _set_trigger_phrase(self, r: PluginRule, text: str) -> None:
        r.trigger.phrase = text[:64]
        self._persist()

    def _set_trigger_battery(self, r: PluginRule, val: int) -> None:
        r.trigger.threshold_percent = val
        self._persist()

    def _render_block_list(
        self,
        parent_layout: QVBoxLayout,
        blocks: List[PluginBlock],
        parent_id: Optional[str],
        branch: str,
        depth: int,
    ) -> None:
        if not blocks:
            parent_layout.addWidget(
                _DropZoneWidget(parent_id, branch, 0, self._handle_drop_payload, empty_placeholder=True)
            )
            return

        parent_layout.addWidget(_DropZoneWidget(parent_id, branch, 0, self._handle_drop_payload))

        for idx, blk in enumerate(blocks):
            color = BLOCK_COLORS.get(blk.type, "#ECEEF2")
            card = QFrame()
            card.setStyleSheet(
                f"QFrame {{ background-color: #141518; border: 1px solid #252830; "
                f"border-left: 3px solid {color}; border-radius: 9px; }}"
            )
            lay = QVBoxLayout(card)
            lay.setContentsMargins(10, 8, 10, 8)
            lay.setSpacing(6)

            hdr = QHBoxLayout()
            hdr.addWidget(_DragHandleLabel(blk.id, BLOCK_LABELS.get(blk.type, blk.type), color))
            lbl = QLabel(BLOCK_LABELS.get(blk.type, blk.type))
            lbl.setStyleSheet(f"color: {color}; font-weight: 700; letter-spacing: 0.5px; border: none;")
            hdr.addWidget(lbl)
            hdr.addStretch(1)

            if idx > 0:
                b_up = QPushButton("Up")
                b_up.setStyleSheet("padding: 2px 6px; font-size: 10.5px;")
                b_up.clicked.connect(lambda _=False, lst=blocks, i=idx: self._swap_block(lst, i, i - 1))
                hdr.addWidget(b_up)
            if idx < len(blocks) - 1:
                b_dn = QPushButton("Down")
                b_dn.setStyleSheet("padding: 2px 6px; font-size: 10.5px;")
                b_dn.clicked.connect(lambda _=False, lst=blocks, i=idx: self._swap_block(lst, i, i + 1))
                hdr.addWidget(b_dn)

            b_rm = QPushButton("Remove")
            b_rm.setStyleSheet("color: #F87171; padding: 2px 8px; font-size: 10.5px;")
            b_rm.clicked.connect(lambda _=False, lst=blocks, bid=blk.id: self._remove_block(lst, bid))
            hdr.addWidget(b_rm)
            lay.addLayout(hdr)

            self._build_block_controls(lay, blk, depth)
            parent_layout.addWidget(card)
            parent_layout.addWidget(_DropZoneWidget(parent_id, branch, idx + 1, self._handle_drop_payload))

    def _swap_block(self, lst: List[PluginBlock], i: int, j: int) -> None:
        if 0 <= i < len(lst) and 0 <= j < len(lst):
            lst[i], lst[j] = lst[j], lst[i]
            self._persist()
            self._schedule_rebuild()

    def _remove_block(self, lst: List[PluginBlock], block_id: str) -> None:
        for i, b in enumerate(lst):
            if b.id == block_id:
                lst.pop(i)
                break
        self._persist()
        self._schedule_rebuild()

    def _add_variable_chips(self, parent_lay: QVBoxLayout, target_edit: QLineEdit) -> None:
        grid = QGridLayout()
        grid.setSpacing(4)
        for i, tok in enumerate(AVAILABLE_PLUGIN_VARIABLES):
            btn = QPushButton(tok)
            btn.setStyleSheet(
                "background-color: #0A0B0D; color: #D4A359; border: 1px solid #252830; "
                "border-radius: 5px; font-family: Consolas; font-size: 10px; padding: 2px 5px;"
            )

            def _insert(_=False, t=tok, ed=target_edit) -> None:
                ed.insert(t)
                ed.textEdited.emit(ed.text())

            btn.clicked.connect(_insert)
            grid.addWidget(btn, i // 4, i % 4)
        parent_lay.addLayout(grid)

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
            ed.setPlaceholderText("https://... or application command")
            ed.textEdited.connect(lambda t, b=blk: self._update_attr(b, "target_uri", t))
            row.addWidget(ed, 1)

        elif btype == "SHOW_NOTIFICATION":
            ed_t = QLineEdit(blk.title)
            ed_t.setPlaceholderText("Title")
            ed_t.textEdited.connect(lambda t, b=blk: self._update_attr(b, "title", t))
            ed_m = QLineEdit(blk.message)
            ed_m.setPlaceholderText("Message (supports {time}, {device_battery}, ...)")
            ed_m.textEdited.connect(lambda t, b=blk: self._update_attr(b, "message", t))
            row.addWidget(ed_t, 1)
            row.addWidget(ed_m, 2)
            lay.addLayout(row)
            self._add_variable_chips(lay, ed_m)
            return

        elif btype == "AUDIO_FEEDBACK":
            cmb = QComboBox()
            for k in ("CHIME", "TTS"):
                cmb.addItem(k)
            cmb.setCurrentText(blk.feedback_kind)
            cmb.currentTextChanged.connect(lambda t, b=blk: self._update_attr(b, "feedback_kind", t))
            ed = QLineEdit(blk.message)
            ed.setPlaceholderText("TTS message (supports {time}, {device_battery}, ...)")
            ed.textEdited.connect(lambda t, b=blk: self._update_attr(b, "message", t))
            row.addWidget(cmb)
            row.addWidget(ed, 1)
            lay.addLayout(row)
            self._add_variable_chips(lay, ed)
            return

        elif btype == "IF_ELSE":
            cmb = QComboBox()
            for code, lbl in CONDITION_ITEMS:
                cmb.addItem(lbl, code)
            c_idx = max(0, next((i for i, (c, _) in enumerate(CONDITION_ITEMS) if c == blk.condition_kind), 0))
            cmb.setCurrentIndex(c_idx)

            def _on_ck(i: int, b: PluginBlock = blk, box: QComboBox = cmb) -> None:
                b.condition_kind = str(box.itemData(i))
                self._persist()
                self._schedule_rebuild()

            cmb.currentIndexChanged.connect(_on_ck)
            row.addWidget(cmb)
            if blk.condition_kind in ("ACTIVE_PRESET_IS", "MEDIA_CATEGORY_IS", "FOREGROUND_APP_IS"):
                ed = QLineEdit(blk.condition_value)
                placeholder = (
                    "MUSIC / VIDEO / VOICE"
                    if blk.condition_kind == "MEDIA_CATEGORY_IS"
                    else ("Spotify, Chrome, VLC..." if blk.condition_kind == "FOREGROUND_APP_IS" else "Preset Name")
                )
                ed.setPlaceholderText(placeholder)
                ed.textEdited.connect(lambda t, b=blk: self._update_attr(b, "condition_value", t))
                row.addWidget(ed, 1)
            elif blk.condition_kind == "TIME_BETWEEN":
                ed1 = QLineEdit(blk.condition_value or "22:00")
                ed1.setPlaceholderText("Start HH:mm")
                ed1.setFixedWidth(90)
                ed1.textEdited.connect(lambda t, b=blk: self._update_attr(b, "condition_value", t[:5]))
                ed2 = QLineEdit(blk.condition_value_2 or "07:00")
                ed2.setPlaceholderText("End HH:mm")
                ed2.setFixedWidth(90)
                ed2.textEdited.connect(lambda t, b=blk: self._update_attr(b, "condition_value_2", t[:5]))
                row.addWidget(ed1)
                row.addWidget(QLabel("to"))
                row.addWidget(ed2)
            elif blk.condition_kind in ("BATTERY_BELOW", "DEVICE_BATTERY_BELOW"):
                sp = QSpinBox()
                sp.setRange(1, 100)
                sp.setSuffix("%")
                sp.setValue(blk.condition_int)
                sp.valueChanged.connect(lambda v, b=blk: self._update_attr(b, "condition_int", int(v)))
                row.addWidget(sp)

        lay.addLayout(row)

        if btype == "IF_ELSE" and depth < PLUGIN_MAX_DEPTH:
            for branch_key, branch_label, branch_list in (
                ("THEN", "IF BODY (THEN)", blk.then_blocks),
                ("ELSE", "ELSE BODY", blk.else_blocks),
            ):
                box = _BranchDropFrame(blk.id, branch_key, self._handle_drop_payload)
                bl = QVBoxLayout(box)
                bl.setContentsMargins(8, 6, 8, 6)
                bl.setSpacing(2)
                tl = QLabel(branch_label)
                tl.setStyleSheet("color: #8B909C; font-size: 10.5px; font-weight: 700; border: none;")
                bl.addWidget(tl)
                self._render_block_list(bl, branch_list, parent_id=blk.id, branch=branch_key, depth=depth + 1)
                lay.addWidget(box)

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
                preview_lbl.setStyleSheet("color: #34D399;")
                preview_lbl.setText(f"Valid Plugin: {rule.name} | Trigger: {rule.trigger.kind} | {len(rule.blocks)} blocks")
                b_apply.setEnabled(True)
            except Exception as exc:
                parsed_holder[0] = None
                preview_lbl.setStyleSheet("color: #F87171;")
                preview_lbl.setText(str(exc))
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
            self._schedule_rebuild()
