"""Procedural high-DPI Matte-Obsidian & Brushed-Silver Crusher ANC 2 app & tray icon."""

from __future__ import annotations

from pathlib import Path
from typing import Optional

from PySide6.QtCore import QPointF, QRectF, Qt
from PySide6.QtGui import (
    QBrush,
    QColor,
    QIcon,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
    QPixmap,
    QRadialGradient,
)


def render_crusher_pixmap(size: int = 256) -> QPixmap:
    """Renders the Matte-Obsidian + Brushed-Silver Crusher ANC 2 headphones & bass-wave icon."""
    pm = QPixmap(size, size)
    pm.fill(Qt.transparent)

    p = QPainter(pm)
    p.setRenderHint(QPainter.Antialiasing)
    s = float(size)
    scale = s / 108.0
    p.scale(scale, scale)

    # 1. Rounded-square matte obsidian tile with subtle radial lighting
    tile = QRectF(4.0, 4.0, 100.0, 100.0)
    bg_grad = QRadialGradient(54.0, 44.0, 62.0)
    bg_grad.setColorAt(0.0, QColor("#1D2028"))
    bg_grad.setColorAt(0.55, QColor("#111318"))
    bg_grad.setColorAt(1.0, QColor("#08090B"))
    p.setBrush(QBrush(bg_grad))
    p.setPen(QPen(QColor("#292D37"), 1.6))
    p.drawRoundedRect(tile, 24.0, 24.0)

    # 2. Soft ambient glow behind center bass wave
    glow = QRadialGradient(54.0, 61.0, 18.0)
    glow.setColorAt(0.0, QColor(236, 238, 242, 48))
    glow.setColorAt(1.0, QColor(236, 238, 242, 0))
    p.setPen(Qt.NoPen)
    p.setBrush(QBrush(glow))
    p.drawEllipse(QPointF(54.0, 61.0), 18.0, 18.0)

    # 3. Brushed-silver headband arch
    arch = QPainterPath()
    arch.moveTo(28.0, 57.0)
    arch.cubicTo(28.0, 36.0, 39.0, 25.0, 54.0, 25.0)
    arch.cubicTo(69.0, 25.0, 80.0, 36.0, 80.0, 57.0)
    hb_grad = QLinearGradient(28.0, 25.0, 80.0, 57.0)
    hb_grad.setColorAt(0.0, QColor("#F3F4F8"))
    hb_grad.setColorAt(0.48, QColor("#A5ABB8"))
    hb_grad.setColorAt(1.0, QColor("#DCE0E8"))
    p.setBrush(Qt.NoBrush)
    p.setPen(QPen(QBrush(hb_grad), 5.6, Qt.SolidLine, Qt.RoundCap))
    p.drawPath(arch)

    # 4. Metallic brushed yoke hinges
    p.setPen(Qt.NoPen)
    p.setBrush(QColor("#D4D8E1"))
    p.drawRoundedRect(QRectF(25.8, 51.0, 4.8, 10.5), 2.0, 2.0)
    p.drawRoundedRect(QRectF(77.4, 51.0, 4.8, 10.5), 2.0, 2.0)

    # 5. Sculpted matte-obsidian earcups
    for x0 in (22.0, 71.0):
        cup_grad = QLinearGradient(x0, 55.0, x0 + 15.0, 80.0)
        cup_grad.setColorAt(0.0, QColor("#3D424E"))
        cup_grad.setColorAt(1.0, QColor("#16181D"))
        p.setBrush(QBrush(cup_grad))
        p.setPen(QPen(QColor("#9CA3B2"), 1.3))
        p.drawRoundedRect(QRectF(x0, 55.0, 15.0, 25.0), 6.5, 6.5)

    # 6. Glowing platinum haptic bass wave pulse
    wave = QPainterPath()
    wave.moveTo(41.5, 65.0)
    wave.cubicTo(45.0, 65.0, 46.5, 51.0, 50.0, 51.0)
    wave.cubicTo(53.5, 51.0, 54.5, 73.0, 58.0, 73.0)
    wave.cubicTo(61.5, 73.0, 63.0, 65.0, 66.5, 65.0)
    p.setBrush(Qt.NoBrush)
    p.setPen(QPen(QColor(255, 255, 255, 72), 5.4, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
    p.drawPath(wave)
    p.setPen(QPen(QColor("#F4F5F8"), 2.6, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
    p.drawPath(wave)

    # 7. Subtle emerald live status LED on right earcup
    p.setPen(Qt.NoPen)
    p.setBrush(QColor("#34D399"))
    p.drawEllipse(QPointF(80.5, 73.5), 1.8, 1.8)

    p.end()
    return pm


def build_crusher_icon(export_dir: Optional[Path] = None) -> QIcon:
    """Returns a multi-resolution QIcon for window, taskbar, and system tray.
    Optionally exports crusher_icon.png for Linux .desktop launchers."""
    icon = QIcon()
    for sz in (16, 24, 32, 48, 64, 128, 256):
        icon.addPixmap(render_crusher_pixmap(sz))
    if export_dir is not None:
        png_path = export_dir / "crusher_icon.png"
        if not png_path.exists():
            try:
                render_crusher_pixmap(256).save(str(png_path), "PNG")
            except Exception:
                pass
    return icon
