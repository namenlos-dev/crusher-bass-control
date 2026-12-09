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

BG_CANVAS = QColor("#000000")
GRID_COLOR = QColor("#161B24")
ACCENT_ORANGE = QColor("#FF7A00")
ACCENT_BLUE = QColor("#2997FF")
THRESHOLD_AMBER = QColor("#FFB732")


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
        painter.setPen(QPen(QColor("#222936"), 1.0))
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

        # 3. Real-time FFT spectrum bars (Blue below threshold, Orange when triggering)
        if self._spectrum:
            count = len(self._spectrum)
            for i, b in enumerate(self._spectrum):
                x = self._freq_to_x(b.frequency_hz, rect)
                next_x = (
                    self._freq_to_x(self._spectrum[i + 1].frequency_hz, rect)
                    if i < count - 1
                    else rect.right()
                )
                bar_w = max(2.5, min(14.0, (next_x - x) * 0.78))
                bar_h = max(1.5, b.normalized_level * rect.height())
                bar_top = plot_bottom - bar_h

                grad = QLinearGradient(0, bar_top, 0, plot_bottom)
                if b.is_triggering:
                    grad.setColorAt(0.0, ACCENT_ORANGE)
                    grad.setColorAt(1.0, QColor(255, 122, 0, 55))
                else:
                    grad.setColorAt(0.0, QColor(41, 151, 255, 210))
                    grad.setColorAt(1.0, QColor(41, 151, 255, 35))

                painter.setPen(Qt.NoPen)
                painter.setBrush(QBrush(grad))
                painter.drawRoundedRect(QRectF(x - bar_w / 2.0, bar_top, bar_w, bar_h), 3.0, 3.0)

        # 4. 10-Band Boost Curve + translucent Orange fill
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
            fill_grad.setColorAt(0.0, QColor(255, 122, 0, 68 if editing_boost else 32))
            fill_grad.setColorAt(1.0, QColor(255, 122, 0, 5))
            painter.setPen(Qt.NoPen)
            painter.setBrush(QBrush(fill_grad))
            painter.drawPath(fill)

            painter.setBrush(Qt.NoBrush)
            boost_pen_color = ACCENT_ORANGE if editing_boost else QColor(255, 122, 0, 145)
            painter.setPen(QPen(boost_pen_color, 2.4 if editing_boost else 1.7, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
            painter.drawPath(curve)

            if editing_boost:
                for idx, pt in enumerate(self._control_points):
                    px = self._freq_to_x(pt.frequency_hz, rect)
                    py = self._boost_to_y(pt.boost_percent, rect)
                    active = idx == self._active_idx

                    painter.setPen(Qt.NoPen)
                    painter.setBrush(QColor(255, 122, 0, 115 if active else 55))
                    painter.drawEllipse(QPointF(px, py), 12.0 if active else 7.5, 12.0 if active else 7.5)
                    painter.setBrush(QColor("#FFFFFF"))
                    painter.drawEllipse(QPointF(px, py), 5.2 if active else 4.0, 5.2 if active else 4.0)
                    painter.setBrush(ACCENT_ORANGE)
                    painter.drawEllipse(QPointF(px, py), 2.8 if active else 2.2, 2.8 if active else 2.2)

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

            thr_color = ACCENT_BLUE if editing_thr else THRESHOLD_AMBER
            painter.setBrush(Qt.NoBrush)
            painter.setPen(QPen(thr_color, 2.4 if editing_thr else 1.8, Qt.DashLine, Qt.RoundCap, Qt.RoundJoin))
            painter.drawPath(thr_path)

            for idx, pt in enumerate(self._threshold_points):
                px = self._freq_to_x(pt.frequency_hz, rect)
                py = self._db_to_y(pt.boost_percent, rect)
                active = editing_thr and idx == self._active_idx

                if editing_thr:
                    painter.setPen(Qt.NoPen)
                    painter.setBrush(QColor(41, 151, 255, 120 if active else 60))
                    painter.drawEllipse(QPointF(px, py), 12.0 if active else 7.5, 12.0 if active else 7.5)
                    painter.setBrush(QColor("#FFFFFF"))
                    painter.drawEllipse(QPointF(px, py), 5.2 if active else 4.0, 5.2 if active else 4.0)
                    painter.setBrush(ACCENT_BLUE)
                    painter.drawEllipse(QPointF(px, py), 2.8 if active else 2.2, 2.8 if active else 2.2)
                else:
                    painter.setPen(Qt.NoPen)
                    painter.setBrush(THRESHOLD_AMBER)
                    painter.drawEllipse(QPointF(px, py), 2.8, 2.8)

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
        self._draw_pill(painter, 12.0, 10.0, thr_text, THRESHOLD_AMBER, QColor(0, 0, 0, 210))

        if self._is_full_auto and self._signature_label:
            self._draw_pill(painter, 18.0 + thr_w, 10.0, self._signature_label, ACCENT_BLUE, QColor(6, 22, 38, 220))

        # Active drag tooltip top-right
        active_pts = self._active_points()
        if 0 <= self._active_idx < len(active_pts):
            pt = active_pts[self._active_idx]
            if editing_thr:
                tip = f"THR {round(pt.frequency_hz)} Hz → {round(pt.boost_percent)} dB"
                self._draw_pill(painter, self.width() - painter.fontMetrics().horizontalAdvance(tip) - 30.0, 10.0, tip, QColor("#000000"), ACCENT_BLUE)
            else:
                tip = f"{round(pt.frequency_hz)} Hz → {round(pt.boost_percent)}%"
                self._draw_pill(painter, self.width() - painter.fontMetrics().horizontalAdvance(tip) - 30.0, 10.0, tip, QColor("#000000"), ACCENT_ORANGE)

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
