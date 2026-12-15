"""Refined EVO-Companion-style custom widgets: ToggleSwitch, HeadsetIllustrationWidget,
HapticRingGauge, and Interactive 10-Band SpectrumCurveCanvas (PySide6).
"""

from __future__ import annotations

import math
from typing import Callable, List, Optional

from PySide6.QtCore import QPointF, QRectF, Qt, Signal
from PySide6.QtGui import (
    QBrush,
    QColor,
    QFont,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
    QRadialGradient,
)
from PySide6.QtWidgets import QWidget

from boost_engine import SpectrumBin
from models import (
    FrequencyControlPoint,
    MAX_DB,
    MAX_THRESHOLD_DB,
    MIN_DB,
    MIN_THRESHOLD_DB,
    SPECTRUM_MAX_HZ,
    SPECTRUM_MIN_HZ,
)

BG_CANVAS = QColor("#0B0C0F")
GRID_COLOR = QColor("#17191E")
AXIS_TEXT = QColor("#4E535F")
ACCENT_SILVER = QColor("#ECEEF2")
ACCENT_SILVER_DIM = QColor("#8D93A0")
THRESHOLD_GOLD = QColor("#BFA16A")


class ToggleSwitch(QWidget):
    """Sleek pill toggle switch with metallic silver thumb matching the EVO Companion aesthetic."""

    toggled = Signal(bool)

    def __init__(self, checked: bool = False, parent: Optional[QWidget] = None) -> None:
        super().__init__(parent)
        self._checked = bool(checked)
        self._hovered = False
        self.setFixedSize(44, 24)
        self.setCursor(Qt.PointingHandCursor)

    def isChecked(self) -> bool:
        return self._checked

    def setChecked(self, checked: bool) -> None:
        val = bool(checked)
        if self._checked != val:
            self._checked = val
            self.update()

    def mousePressEvent(self, event) -> None:
        if event.button() == Qt.LeftButton and self.isEnabled():
            self._checked = not self._checked
            self.update()
            self.toggled.emit(self._checked)

    def enterEvent(self, event) -> None:
        self._hovered = True
        self.update()

    def leaveEvent(self, event) -> None:
        self._hovered = False
        self.update()

    def paintEvent(self, event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)

        w, h = float(self.width()), float(self.height())
        r = h / 2.0

        # Recessed track
        track_rect = QRectF(0.5, 0.5, w - 1.0, h - 1.0)
        if self._checked:
            track_grad = QLinearGradient(0, 0, w, 0)
            track_grad.setColorAt(0.0, QColor("#2D3038"))
            track_grad.setColorAt(1.0, QColor("#434854"))
            p.setBrush(QBrush(track_grad))
            p.setPen(QPen(QColor("#5C6270"), 1.0))
        else:
            p.setBrush(QColor("#17191E") if not self._hovered else QColor("#1D2026"))
            p.setPen(QPen(QColor("#2A2D35"), 1.0))
        p.drawRoundedRect(track_rect, r, r)

        # Metallic thumb
        pad = 3.0
        knob_d = h - 2.0 * pad
        knob_x = (w - pad - knob_d) if self._checked else pad
        knob_rect = QRectF(knob_x, pad, knob_d, knob_d)

        if self._checked:
            knob_grad = QRadialGradient(knob_rect.center() - QPointF(2.5, 2.5), knob_d * 0.75)
            knob_grad.setColorAt(0.0, QColor("#FFFFFF"))
            knob_grad.setColorAt(0.55, QColor("#D5D9E2"))
            knob_grad.setColorAt(1.0, QColor("#9FA5B2"))
            p.setBrush(QBrush(knob_grad))
            p.setPen(QPen(QColor(255, 255, 255, 160), 0.7))
        else:
            knob_grad = QRadialGradient(knob_rect.center() - QPointF(2.0, 2.0), knob_d * 0.75)
            knob_grad.setColorAt(0.0, QColor("#7A808E"))
            knob_grad.setColorAt(1.0, QColor("#4A4F5A"))
            p.setBrush(QBrush(knob_grad))
            p.setPen(QPen(QColor("#383C46"), 0.8))
        p.drawEllipse(knob_rect)


class HeadsetIllustrationWidget(QWidget):
    """Minimalist matte-obsidian Crusher ANC 2 headphones hero render with brushed-metal hinges."""

    def __init__(self, parent: Optional[QWidget] = None) -> None:
        super().__init__(parent)
        self.setFixedHeight(112)
        self.setMinimumWidth(180)
        self._connected = False

    def set_connected(self, connected: bool) -> None:
        if self._connected != connected:
            self._connected = connected
            self.update()

    def paintEvent(self, event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)

        cx = self.width() / 2.0
        cy = self.height() / 2.0 + 4.0

        # Subtle ambient floor glow beneath earcups
        glow = QRadialGradient(cx, cy + 36, 76)
        glow.setColorAt(0.0, QColor(236, 238, 242, 22 if self._connected else 10))
        glow.setColorAt(1.0, QColor(0, 0, 0, 0))
        p.setPen(Qt.NoPen)
        p.setBrush(QBrush(glow))
        p.drawEllipse(QPointF(cx, cy + 36), 76, 18)

        # Outer headband arch
        arch_rect = QRectF(cx - 52, cy - 48, 104, 96)
        hb_grad = QLinearGradient(cx - 52, cy - 48, cx + 52, cy)
        hb_grad.setColorAt(0.0, QColor("#2C2F36"))
        hb_grad.setColorAt(0.5, QColor("#434853"))
        hb_grad.setColorAt(1.0, QColor("#25282F"))
        p.setBrush(Qt.NoBrush)
        p.setPen(QPen(QBrush(hb_grad), 8.5, Qt.SolidLine, Qt.RoundCap))
        p.drawArc(arch_rect, 12 * 16, 156 * 16)

        # Inner headband cushion highlight
        inner_rect = QRectF(cx - 46, cy - 42, 92, 84)
        p.setPen(QPen(QColor("#1A1C21"), 4.0, Qt.SolidLine, Qt.RoundCap))
        p.drawArc(inner_rect, 18 * 16, 144 * 16)

        # Brushed-silver metallic yoke hinges (left & right)
        hinge_grad = QLinearGradient(0, cy - 10, 0, cy + 12)
        hinge_grad.setColorAt(0.0, QColor("#D2D6DF"))
        hinge_grad.setColorAt(0.5, QColor("#8D93A0"))
        hinge_grad.setColorAt(1.0, QColor("#545966"))
        p.setPen(Qt.NoPen)
        p.setBrush(QBrush(hinge_grad))
        p.drawRoundedRect(QRectF(cx - 54.5, cy - 8, 6.5, 16), 3.0, 3.0)
        p.drawRoundedRect(QRectF(cx + 48.0, cy - 8, 6.5, 16), 3.0, 3.0)

        # Matte earcups (outer shell + plush inner pad)
        for sign in (-1, 1):
            cup_cx = cx + sign * 42.0
            cup_cy = cy + 20.0
            # Outer shell
            shell_grad = QLinearGradient(cup_cx - 14, cup_cy - 22, cup_cx + 14, cup_cy + 22)
            shell_grad.setColorAt(0.0, QColor("#363A43"))
            shell_grad.setColorAt(0.5, QColor("#1F2127"))
            shell_grad.setColorAt(1.0, QColor("#121317"))
            p.setBrush(QBrush(shell_grad))
            p.setPen(QPen(QColor("#3E434E"), 1.0))
            p.drawRoundedRect(QRectF(cup_cx - 13, cup_cy - 22, 26, 44), 12.0, 12.0)

            # Inner plush cushion
            pad_x = cup_cx - 11 if sign > 0 else cup_cx + 2
            p.setBrush(QColor("#15171B"))
            p.setPen(QPen(QColor("#272A32"), 0.8))
            p.drawRoundedRect(QRectF(pad_x, cup_cy - 18, 9, 36), 4.5, 4.5)

            # Subtle Crusher status LED dot on right cup
            if sign > 0:
                led_col = QColor("#34D399") if self._connected else QColor("#5A5F6B")
                p.setBrush(led_col)
                p.setPen(Qt.NoPen)
                p.drawEllipse(QPointF(cup_cx + 4, cup_cy + 13), 2.0, 2.0)


class HapticRingGauge(QWidget):
    """Crisp thin metallic ring gauge displaying live headset BATTERY % (EVO Companion style)."""

    def __init__(self, parent: Optional[QWidget] = None) -> None:
        super().__init__(parent)
        self.setFixedSize(88, 88)
        self._battery: Optional[int] = None
        self._connected: bool = False

    def set_battery(self, percent: Optional[int], connected: bool = True) -> None:
        self._battery = None if percent is None else max(0, min(100, int(percent)))
        self._connected = connected
        self.update()

    def set_level(self, level: int, connected: bool = True) -> None:
        # Kept for backward compatibility; ring now displays live Battery %
        self._connected = connected
        self.update()

    def paintEvent(self, event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        margin = 7.0
        rect = QRectF(margin, margin, self.width() - 2 * margin, self.height() - 2 * margin)

        # Hairline dark track ring
        p.setPen(QPen(QColor("#22252C"), 4.5, Qt.SolidLine, Qt.RoundCap))
        p.setBrush(Qt.NoBrush)
        p.drawEllipse(rect)

        # Active battery arc (green >= 30%, amber 16-30%, red <= 15%)
        if self._battery is not None and self._battery > 0:
            span = -int(round((self._battery / 100.0) * 360.0 * 16.0))
            if self._battery <= 15:
                arc_color = QColor("#EF4444")
                glow_color = QColor(239, 68, 68, 48)
            elif self._battery <= 30:
                arc_color = QColor("#F59E0B")
                glow_color = QColor(245, 158, 11, 48)
            else:
                arc_color = QColor("#22C55E") if self._connected else QColor("#7B818E")
                glow_color = QColor(34, 197, 94, 42)
            p.setPen(QPen(glow_color, 9.0, Qt.SolidLine, Qt.RoundCap))
            p.drawArc(rect, 90 * 16, span)
            p.setPen(QPen(arc_color, 4.5, Qt.SolidLine, Qt.RoundCap))
            p.drawArc(rect, 90 * 16, span)

        # Center percentage
        p.setPen(QColor("#F3F4F6"))
        f_val = QFont("Segoe UI", 15, QFont.DemiBold)
        p.setFont(f_val)
        pct_text = f"{self._battery}%" if self._battery is not None else "--%"
        p.drawText(QRectF(0, 19, self.width(), 26), Qt.AlignCenter, pct_text)

        p.setPen(QColor("#6E7380"))
        f_sub = QFont("Segoe UI", 6.5, QFont.Bold)
        f_sub.setLetterSpacing(QFont.AbsoluteSpacing, 1.3)
        p.setFont(f_sub)
        p.drawText(QRectF(0, 47, self.width(), 16), Qt.AlignCenter, "BATTERY")


class SpectrumCurveCanvas(QWidget):
    """EVO-Companion-style recessed dark EQ & Live Spectrum canvas with glowing platinum spline
    and numbered silver drag nodes.
    """

    def __init__(
        self,
        on_boost_point_changed: Callable[[int, float], None],
        on_threshold_point_changed: Callable[[int, float], None],
        parent: Optional[QWidget] = None,
    ) -> None:
        super().__init__(parent)
        self.on_boost_point_changed = on_boost_point_changed
        self.on_threshold_point_changed = on_threshold_point_changed
        self.setMinimumHeight(230)
        self.setMouseTracking(True)

        self._spectrum: List[SpectrumBin] = []
        self._control_points: List[FrequencyControlPoint] = []
        self._threshold_points: List[FrequencyControlPoint] = []
        self._avg_threshold_db: float = -32.0
        self._thr_mode_label: Optional[str] = None
        self._is_auto_threshold: bool = True
        self._is_full_auto: bool = True
        self._signature_label: Optional[str] = None
        self._edit_target: str = "boost"
        self._active_idx: int = -1

    def set_edit_target(self, target: str) -> None:
        self._edit_target = "threshold" if target == "threshold" else "boost"
        self._active_idx = -1
        self.update()

    def update_data(
        self,
        spectrum: List[SpectrumBin],
        control_points: List[FrequencyControlPoint],
        threshold_points: List[FrequencyControlPoint],
        avg_threshold_db: float,
        is_auto_threshold: bool,
        is_full_auto: bool,
        signature_label: Optional[str],
        thr_mode_label: Optional[str] = None,
    ) -> None:
        self._spectrum = spectrum
        self._control_points = control_points
        self._threshold_points = threshold_points
        self._avg_threshold_db = avg_threshold_db
        self._thr_mode_label = thr_mode_label
        self._is_auto_threshold = is_auto_threshold
        self._is_full_auto = is_full_auto
        self._signature_label = signature_label
        self.update()

    def _plot_rect(self) -> QRectF:
        return QRectF(34.0, 18.0, max(1.0, self.width() - 50.0), max(1.0, self.height() - 42.0))

    def _freq_to_x(self, freq_hz: float, rect: QRectF) -> float:
        min_log = math.log(SPECTRUM_MIN_HZ)
        max_log = math.log(SPECTRUM_MAX_HZ)
        clamped = max(SPECTRUM_MIN_HZ, min(SPECTRUM_MAX_HZ, freq_hz))
        norm = (math.log(clamped) - min_log) / (max_log - min_log)
        return rect.left() + norm * rect.width()

    def _boost_to_y(self, boost: float, rect: QRectF) -> float:
        norm = max(0.0, min(1.0, boost / 100.0))
        return rect.top() + rect.height() * (1.0 - norm)

    def _y_to_boost(self, y: float, rect: QRectF) -> float:
        norm = 1.0 - max(0.0, min(1.0, (y - rect.top()) / rect.height()))
        return max(0.0, min(100.0, norm * 100.0))

    def _db_to_y(self, db: float, rect: QRectF) -> float:
        norm = max(0.0, min(1.0, (db - MIN_DB) / (MAX_DB - MIN_DB)))
        return rect.top() + rect.height() * (1.0 - norm)

    def _y_to_db(self, y: float, rect: QRectF) -> float:
        norm = 1.0 - max(0.0, min(1.0, (y - rect.top()) / rect.height()))
        db = MIN_DB + norm * (MAX_DB - MIN_DB)
        return max(MIN_THRESHOLD_DB, min(MAX_THRESHOLD_DB, db))

    def _active_points(self) -> List[FrequencyControlPoint]:
        return self._threshold_points if self._edit_target == "threshold" else self._control_points

    def _nearest_point(self, x: float, rect: QRectF) -> int:
        pts = self._active_points()
        if not pts:
            return -1
        best_idx = -1
        best_dist = 1e9
        for idx, pt in enumerate(pts):
            dist = abs(x - self._freq_to_x(pt.frequency_hz, rect))
            if dist < best_dist:
                best_dist = dist
                best_idx = idx
        return best_idx

    def _dispatch_drag(self, idx: int, y: float, rect: QRectF) -> None:
        if self._edit_target == "threshold":
            self.on_threshold_point_changed(idx, self._y_to_db(y, rect))
        else:
            self.on_boost_point_changed(idx, self._y_to_boost(y, rect))

    def mousePressEvent(self, event) -> None:
        if event.button() == Qt.LeftButton:
            rect = self._plot_rect()
            idx = self._nearest_point(event.position().x(), rect)
            if idx >= 0:
                self._active_idx = idx
                self._dispatch_drag(idx, event.position().y(), rect)
                self.update()

    def mouseMoveEvent(self, event) -> None:
        if self._active_idx >= 0 and (event.buttons() & Qt.LeftButton):
            rect = self._plot_rect()
            self._dispatch_drag(self._active_idx, event.position().y(), rect)
            self.update()

    def mouseReleaseEvent(self, event) -> None:
        self._active_idx = -1
        self.update()

    def paintEvent(self, event) -> None:
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing)

        # Recessed dark well
        bg_rect = QRectF(0.5, 0.5, self.width() - 1.0, self.height() - 1.0)
        painter.setBrush(BG_CANVAS)
        painter.setPen(QPen(QColor("#202228"), 1.0))
        painter.drawRoundedRect(bg_rect, 14.0, 14.0)

        rect = self._plot_rect()
        plot_bottom = rect.bottom()

        # 1. Subtle horizontal grid + left Y-axis labels
        axis_font = QFont("Consolas", 8)
        painter.setFont(axis_font)
        y_labels = ("100", "75", "50", "25", "0") if self._edit_target == "boost" else ("0dB", "-15", "-30", "-45", "-60")
        for step in range(5):
            y = rect.top() + rect.height() * (step / 4.0)
            pen = QPen(QColor("#262932") if step == 2 else GRID_COLOR, 1.0)
            if step == 2:
                pen.setStyle(Qt.DashLine)
            painter.setPen(pen)
            painter.drawLine(QPointF(rect.left(), y), QPointF(rect.right(), y))
            painter.setPen(AXIS_TEXT)
            painter.drawText(QRectF(4, y - 7, 26, 14), Qt.AlignRight | Qt.AlignVCenter, y_labels[step])

        # 2. Subtle vertical frequency grid lines
        painter.setPen(QPen(GRID_COLOR, 1.0))
        for pt in self._control_points:
            x = self._freq_to_x(pt.frequency_hz, rect)
            painter.drawLine(QPointF(x, rect.top()), QPointF(x, plot_bottom))

        # 3. Live FFT spectrum bars (refined translucent platinum)
        if self._spectrum:
            count = len(self._spectrum)
            for i, b in enumerate(self._spectrum):
                x = self._freq_to_x(b.frequency_hz, rect)
                next_x = (
                    self._freq_to_x(self._spectrum[i + 1].frequency_hz, rect)
                    if i < count - 1
                    else rect.right()
                )
                bar_w = max(2.5, min(10.0, (next_x - x) * 0.68))
                bar_h = max(1.5, b.normalized_level * rect.height())
                bar_top = plot_bottom - bar_h

                grad = QLinearGradient(0, bar_top, 0, plot_bottom)
                if b.is_triggering:
                    grad.setColorAt(0.0, QColor(242, 244, 248, 175))
                    grad.setColorAt(1.0, QColor(200, 206, 218, 16))
                else:
                    grad.setColorAt(0.0, QColor(110, 115, 128, 80))
                    grad.setColorAt(1.0, QColor(110, 115, 128, 10))

                painter.setPen(Qt.NoPen)
                painter.setBrush(QBrush(grad))
                painter.drawRoundedRect(QRectF(x - bar_w / 2.0, bar_top, bar_w, bar_h), 2.0, 2.0)

        # 4. Glowing Platinum 10-Band Boost Curve (matching EVO Companion's glowing white curve)
        editing_boost = self._edit_target == "boost"
        if self._control_points:
            curve = QPainterPath()
            fill = QPainterPath()
            pts_xy = [
                QPointF(self._freq_to_x(p.frequency_hz, rect), self._boost_to_y(p.boost_percent, rect))
                for p in self._control_points
            ]
            curve.moveTo(pts_xy[0])
            fill.moveTo(pts_xy[0].x(), plot_bottom)
            fill.lineTo(pts_xy[0])
            for i in range(len(pts_xy) - 1):
                p0 = pts_xy[i]
                p1 = pts_xy[i + 1]
                mid_x = (p0.x() + p1.x()) / 2.0
                curve.cubicTo(mid_x, p0.y(), mid_x, p1.y(), p1.x(), p1.y())
                fill.cubicTo(mid_x, p0.y(), mid_x, p1.y(), p1.x(), p1.y())
            fill.lineTo(pts_xy[-1].x(), plot_bottom)
            fill.closeSubpath()

            fill_grad = QLinearGradient(0, rect.top(), 0, plot_bottom)
            fill_grad.setColorAt(0.0, QColor(240, 242, 246, 48 if editing_boost else 16))
            fill_grad.setColorAt(1.0, QColor(240, 242, 246, 0))
            painter.setPen(Qt.NoPen)
            painter.setBrush(QBrush(fill_grad))
            painter.drawPath(fill)

            # Multi-pass soft white glow
            painter.setBrush(Qt.NoBrush)
            if editing_boost:
                painter.setPen(QPen(QColor(255, 255, 255, 28), 9.0, Qt.SolidLine, Qt.RoundCap))
                painter.drawPath(curve)
                painter.setPen(QPen(QColor(255, 255, 255, 65), 4.5, Qt.SolidLine, Qt.RoundCap))
                painter.drawPath(curve)

            main_pen = QPen(
                QColor(248, 249, 252, 250 if editing_boost else 100),
                2.2 if editing_boost else 1.4,
                Qt.SolidLine,
                Qt.RoundCap,
            )
            painter.setPen(main_pen)
            painter.drawPath(curve)

            # Refined dark-core silver-ringed nodes (active node gets bright metallic fill)
            for idx, pt_xy in enumerate(pts_xy):
                is_active = editing_boost and idx == self._active_idx
                rad = 7.5 if is_active else (5.0 if editing_boost else 3.2)
                if is_active:
                    painter.setPen(Qt.NoPen)
                    painter.setBrush(QColor(255, 255, 255, 55))
                    painter.drawEllipse(pt_xy, rad + 5.0, rad + 5.0)
                    painter.setBrush(QColor("#F3F4F6"))
                    painter.setPen(QPen(QColor("#FFFFFF"), 1.5))
                    painter.drawEllipse(pt_xy, rad, rad)
                else:
                    painter.setBrush(QColor("#141518"))
                    painter.setPen(QPen(QColor(236, 238, 242, 235 if editing_boost else 110), 1.6))
                    painter.drawEllipse(pt_xy, rad, rad)

        # 5. Subtle 10-Point Multipoint Threshold Curve
        editing_thr = self._edit_target == "threshold"
        if self._threshold_points:
            thr_path = QPainterPath()
            thr_xy = [
                QPointF(self._freq_to_x(p.frequency_hz, rect), self._db_to_y(p.boost_percent, rect))
                for p in self._threshold_points
            ]
            thr_path.moveTo(thr_xy[0])
            for i in range(len(thr_xy) - 1):
                p0 = thr_xy[i]
                p1 = thr_xy[i + 1]
                mid_x = (p0.x() + p1.x()) / 2.0
                thr_path.cubicTo(mid_x, p0.y(), mid_x, p1.y(), p1.x(), p1.y())

            thr_pen = QPen(
                QColor(191, 161, 106, 230 if editing_thr else 115),
                2.0 if editing_thr else 1.2,
            )
            thr_pen.setStyle(Qt.DashLine)
            painter.setBrush(Qt.NoBrush)
            painter.setPen(thr_pen)
            painter.drawPath(thr_path)

            if editing_thr:
                for idx, pt_xy in enumerate(thr_xy):
                    is_active = idx == self._active_idx
                    rad = 7.0 if is_active else 4.8
                    painter.setBrush(THRESHOLD_GOLD if is_active else QColor("#141518"))
                    painter.setPen(QPen(THRESHOLD_GOLD, 1.6))
                    painter.drawEllipse(pt_xy, rad, rad)

        # 6. Minimal top-right badge (Signature / Threshold Mode)
        if self._is_full_auto and self._signature_label:
            badge_text = self._signature_label
        elif self._is_auto_threshold and self._thr_mode_label:
            badge_text = f"{self._thr_mode_label} • {round(self._avg_threshold_db)} dB"
        else:
            badge_text = f"THR {round(self._avg_threshold_db)} dB"

        badge_font = QFont("Segoe UI", 8, QFont.DemiBold)
        painter.setFont(badge_font)
        fm = painter.fontMetrics()
        tw = fm.horizontalAdvance(badge_text) + 18
        badge_rect = QRectF(rect.right() - tw - 4, rect.top() + 2, tw, 20)
        painter.setBrush(QColor(20, 21, 24, 215))
        painter.setPen(QPen(QColor("#2A2D35"), 1.0))
        painter.drawRoundedRect(badge_rect, 10.0, 10.0)
        painter.setPen(QColor("#C8CDD6"))
        painter.drawText(badge_rect, Qt.AlignCenter, badge_text)

        # 7. Bottom frequency axis labels (clean & sparse like EVO Companion)
        painter.setFont(axis_font)
        painter.setPen(AXIS_TEXT)
        for hz in (20, 36, 55, 85, 130, 200):
            x = self._freq_to_x(float(hz), rect)
            lbl = f"{hz}Hz" if hz in (20, 200) else str(hz)
            painter.drawText(QRectF(x - 18, plot_bottom + 5, 36, 15), Qt.AlignCenter, lbl)
