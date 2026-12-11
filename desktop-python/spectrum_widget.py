"""Interactive 10-Band EQ Live-Spectrum, Boost-Curve, and 10-Point Multipoint Threshold Canvas (PySide6)."""

from __future__ import annotations

import math
from typing import Callable, List, Optional

from PySide6.QtCore import QPointF, QRectF, Qt
from PySide6.QtGui import (
    QBrush,
    QColor,
    QFont,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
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

BG_CANVAS = QColor("#0C0D10")
GRID_COLOR = QColor("#1A1C21")
ACCENT_SILVER = QColor("#ECEEF2")
ACCENT_SILVER_DIM = QColor("#8D93A0")
ACCENT_EMERALD = QColor("#34D399")
THRESHOLD_AMBER = QColor("#D4A359")


class HapticRingGauge(QWidget):
    """Circular metallic ring gauge (inspired by EVO Companion battery ring) showing live 0..100% haptic output."""

    def __init__(self, parent: Optional[QWidget] = None) -> None:
        super().__init__(parent)
        self.setFixedSize(96, 96)
        self._level: int = 0
        self._connected: bool = False

    def set_level(self, level: int, connected: bool = True) -> None:
        self._level = max(0, min(100, int(level)))
        self._connected = connected
        self.update()

    def paintEvent(self, event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        margin = 8.0
        rect = QRectF(margin, margin, self.width() - 2 * margin, self.height() - 2 * margin)

        # Background track ring
        p.setPen(QPen(QColor("#23262C"), 6.0, Qt.SolidLine, Qt.RoundCap))
        p.setBrush(Qt.NoBrush)
        p.drawEllipse(rect)

        # Active metallic arc
        if self._level > 0:
            span = -int(round((self._level / 100.0) * 360.0 * 16.0))
            arc_color = QColor("#ECEEF2") if self._connected else QColor("#6B7280")
            p.setPen(QPen(QColor(236, 238, 242, 48), 11.0, Qt.SolidLine, Qt.RoundCap))
            p.drawArc(rect, 90 * 16, span)
            p.setPen(QPen(arc_color, 6.0, Qt.SolidLine, Qt.RoundCap))
            p.drawArc(rect, 90 * 16, span)

        # Center text
        p.setPen(QColor("#F3F4F6"))
        f_val = QFont("Segoe UI", 16, QFont.Bold)
        p.setFont(f_val)
        p.drawText(QRectF(0, 22, self.width(), 28), Qt.AlignCenter, f"{self._level}%")

        p.setPen(QColor("#717682"))
        f_sub = QFont("Segoe UI", 7, QFont.DemiBold)
        f_sub.setLetterSpacing(QFont.AbsoluteSpacing, 1.2)
        p.setFont(f_sub)
        p.drawText(QRectF(0, 52, self.width(), 16), Qt.AlignCenter, "HAPTIC")


class SpectrumCurveCanvas(QWidget):
    """Custom QPainter canvas displaying live 20–200 Hz FFT bars, draggable 10-band boost curve,
    and draggable 10-point multipoint threshold curve.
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
        self.setMinimumHeight(235)
        self.setMouseTracking(True)

        self._spectrum: List[SpectrumBin] = []
        self._control_points: List[FrequencyControlPoint] = []
        self._threshold_points: List[FrequencyControlPoint] = []
        self._avg_threshold_db: float = -32.0
        self._thr_mode_label: Optional[str] = None
        self._is_auto_threshold: bool = True
        self._is_full_auto: bool = True
        self._signature_label: Optional[str] = None
        self._edit_target: str = "boost"  # "boost" or "threshold"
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
        return QRectF(18.0, 18.0, max(1.0, self.width() - 36.0), max(1.0, self.height() - 40.0))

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

        bg_rect = QRectF(0.5, 0.5, self.width() - 1.0, self.height() - 1.0)
        painter.setBrush(BG_CANVAS)
        painter.setPen(QPen(QColor("#23252A"), 1.0))
        painter.drawRoundedRect(bg_rect, 12.0, 12.0)

        rect = self._plot_rect()
        plot_bottom = rect.bottom()

        # 1. Horizontal grid lines
        painter.setPen(QPen(GRID_COLOR, 1.0))
        for step in range(5):
            y = rect.top() + rect.height() * (step / 4.0)
            painter.drawLine(QPointF(rect.left(), y), QPointF(rect.right(), y))

        # 2. Vertical frequency grid lines
        for pt in self._control_points:
            x = self._freq_to_x(pt.frequency_hz, rect)
            painter.drawLine(QPointF(x, rect.top()), QPointF(x, plot_bottom))

        # 3. Real-time FFT spectrum bars (Muted slate below threshold, glowing Platinum when triggering)
        if self._spectrum:
            count = len(self._spectrum)
            for i, b in enumerate(self._spectrum):
                x = self._freq_to_x(b.frequency_hz, rect)
                next_x = (
                    self._freq_to_x(self._spectrum[i + 1].frequency_hz, rect)
                    if i < count - 1
                    else rect.right()
                )
                bar_w = max(2.5, min(12.0, (next_x - x) * 0.72))
                bar_h = max(1.5, b.normalized_level * rect.height())
                bar_top = plot_bottom - bar_h

                grad = QLinearGradient(0, bar_top, 0, plot_bottom)
                if b.is_triggering:
                    grad.setColorAt(0.0, QColor(244, 245, 247, 215))
                    grad.setColorAt(1.0, QColor(200, 206, 216, 28))
                else:
                    grad.setColorAt(0.0, QColor(113, 118, 130, 115))
                    grad.setColorAt(1.0, QColor(113, 118, 130, 18))

                painter.setPen(Qt.NoPen)
                painter.setBrush(QBrush(grad))
                painter.drawRoundedRect(QRectF(x - bar_w / 2.0, bar_top, bar_w, bar_h), 2.5, 2.5)

        # 4. 10-Band Boost Curve (Glowing Silver-White Platinum curve matching EVO Companion)
        editing_boost = self._edit_target == "boost"
        if self._control_points:
            curve = QPainterPath()
            fill = QPainterPath()

            start_x = self._freq_to_x(SPECTRUM_MIN_HZ, rect)
            first_y = self._boost_to_y(self._control_points[0].boost_percent, rect)
            curve.moveTo(start_x, first_y)
            fill.moveTo(start_x, plot_bottom)
            fill.lineTo(start_x, first_y)

            for pt in self._control_points:
                px = self._freq_to_x(pt.frequency_hz, rect)
                py = self._boost_to_y(pt.boost_percent, rect)
                curve.lineTo(px, py)
                fill.lineTo(px, py)

            end_x = self._freq_to_x(SPECTRUM_MAX_HZ, rect)
            curve.lineTo(end_x, plot_bottom)
            fill.lineTo(end_x, plot_bottom)
            fill.closeSubpath()

            fill_grad = QLinearGradient(0, rect.top(), 0, plot_bottom)
            fill_grad.setColorAt(0.0, QColor(235, 238, 244, 48 if editing_boost else 20))
            fill_grad.setColorAt(1.0, QColor(235, 238, 244, 2))
            painter.setPen(Qt.NoPen)
            painter.setBrush(QBrush(fill_grad))
            painter.drawPath(fill)

            painter.setBrush(Qt.NoBrush)
            if editing_boost:
                # Outer soft white glow
                painter.setPen(QPen(QColor(255, 255, 255, 42), 7.0, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
                painter.drawPath(curve)
            boost_pen_color = ACCENT_SILVER if editing_boost else QColor(220, 224, 232, 110)
            painter.setPen(QPen(boost_pen_color, 2.2 if editing_boost else 1.5, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
            painter.drawPath(curve)

            if editing_boost:
                for idx, pt in enumerate(self._control_points):
                    px = self._freq_to_x(pt.frequency_hz, rect)
                    py = self._boost_to_y(pt.boost_percent, rect)
                    active = idx == self._active_idx

                    painter.setPen(Qt.NoPen)
                    if active:
                        painter.setBrush(QColor(255, 255, 255, 65))
                        painter.drawEllipse(QPointF(px, py), 12.0, 12.0)
                        painter.setBrush(QColor("#F4F5F7"))
                        painter.drawEllipse(QPointF(px, py), 6.5, 6.5)
                    else:
                        painter.setBrush(QColor("#1F2127"))
                        painter.setPen(QPen(QColor("#8D93A0"), 1.3))
                        painter.drawEllipse(QPointF(px, py), 5.0, 5.0)

        # 5. 10-Point Multipoint Threshold Curve (Dashed Amber/Blue with handles in Threshold-Edit mode)
        editing_thr = self._edit_target == "threshold"
        if self._threshold_points:
            thr_path = QPainterPath()
            start_x = self._freq_to_x(SPECTRUM_MIN_HZ, rect)
            first_ty = self._db_to_y(self._threshold_points[0].boost_percent, rect)
            thr_path.moveTo(start_x, first_ty)

            for pt in self._threshold_points:
                px = self._freq_to_x(pt.frequency_hz, rect)
                py = self._db_to_y(pt.boost_percent, rect)
                thr_path.lineTo(px, py)

            end_x = self._freq_to_x(SPECTRUM_MAX_HZ, rect)
            last_ty = self._db_to_y(self._threshold_points[-1].boost_percent, rect)
            thr_path.lineTo(end_x, last_ty)

            thr_color = ACCENT_SILVER if editing_thr else THRESHOLD_AMBER
            painter.setBrush(Qt.NoBrush)
            painter.setPen(QPen(thr_color, 2.2 if editing_thr else 1.6, Qt.DashLine, Qt.RoundCap, Qt.RoundJoin))
            painter.drawPath(thr_path)

            for idx, pt in enumerate(self._threshold_points):
                px = self._freq_to_x(pt.frequency_hz, rect)
                py = self._db_to_y(pt.boost_percent, rect)
                active = editing_thr and idx == self._active_idx

                if editing_thr:
                    painter.setPen(Qt.NoPen)
                    if active:
                        painter.setBrush(QColor(255, 255, 255, 70))
                        painter.drawEllipse(QPointF(px, py), 12.0, 12.0)
                        painter.setBrush(QColor("#F4F5F7"))
                        painter.drawEllipse(QPointF(px, py), 6.2, 6.2)
                    else:
                        painter.setBrush(QColor("#1F2127"))
                        painter.setPen(QPen(THRESHOLD_AMBER, 1.4))
                        painter.drawEllipse(QPointF(px, py), 5.0, 5.0)
                else:
                    painter.setPen(Qt.NoPen)
                    painter.setBrush(THRESHOLD_AMBER)
                    painter.drawEllipse(QPointF(px, py), 2.5, 2.5)

        # 6. Top-left badges
        badge_font = QFont("Consolas", 9, QFont.Bold)
        painter.setFont(badge_font)
        if self._is_auto_threshold and self._thr_mode_label:
            thr_text = f"{self._thr_mode_label} ({round(self._avg_threshold_db)} dB)"
        elif self._is_auto_threshold:
            thr_text = f"AUTO {round(self._avg_threshold_db)} dB"
        else:
            thr_text = f"THR {round(self._avg_threshold_db)} dB"
        thr_w = painter.fontMetrics().horizontalAdvance(thr_text) + 14.0
        self._draw_pill(painter, 12.0, 10.0, thr_text, THRESHOLD_AMBER, QColor(14, 15, 18, 225))

        if self._is_full_auto and self._signature_label:
            self._draw_pill(painter, 18.0 + thr_w, 10.0, self._signature_label, ACCENT_SILVER, QColor(24, 26, 32, 230))

        # Active drag tooltip top-right
        active_pts = self._active_points()
        if 0 <= self._active_idx < len(active_pts):
            pt = active_pts[self._active_idx]
            if editing_thr:
                tip = f"THR {round(pt.frequency_hz)} Hz → {round(pt.boost_percent)} dB"
                self._draw_pill(painter, self.width() - painter.fontMetrics().horizontalAdvance(tip) - 30.0, 10.0, tip, QColor("#0A0B0D"), THRESHOLD_AMBER)
            else:
                tip = f"{round(pt.frequency_hz)} Hz → {round(pt.boost_percent)}%"
                self._draw_pill(painter, self.width() - painter.fontMetrics().horizontalAdvance(tip) - 30.0, 10.0, tip, QColor("#0A0B0D"), ACCENT_SILVER)

    def _draw_pill(
        self,
        painter: QPainter,
        x: float,
        y: float,
        text: str,
        fg: QColor,
        bg: QColor,
    ) -> None:
        fm = painter.fontMetrics()
        w = fm.horizontalAdvance(text) + 14.0
        h = 22.0
        r = QRectF(x, y, w, h)
        painter.setBrush(bg)
        painter.setPen(QPen(fg, 1.0))
        painter.drawRoundedRect(r, 6.0, 6.0)
        painter.setPen(fg)
        painter.drawText(r, Qt.AlignCenter, text)
