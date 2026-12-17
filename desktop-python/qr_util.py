"""Zero-dependency QR Code encoder (ISO/IEC 18004 Byte Mode, EC Level L) with PySide6 QPixmap output."""

from __future__ import annotations

from typing import List, Optional, Tuple

# Reed-Solomon GF(256) with primitive polynomial 0x11D
_GF_EXP = [0] * 512
_GF_LOG = [0] * 256
_x = 1
for _i in range(255):
    _GF_EXP[_i] = _x
    _GF_LOG[_x] = _i
    _x <<= 1
    if _x & 0x100:
        _x ^= 0x11D
for _i in range(255, 512):
    _GF_EXP[_i] = _GF_EXP[_i - 255]


def _gf_mul(a: int, b: int) -> int:
    if a == 0 or b == 0:
        return 0
    return _GF_EXP[_GF_LOG[a] + _GF_LOG[b]]


def _rs_gen_poly(degree: int) -> List[int]:
    poly = [1]
    for i in range(degree):
        nxt = [0] * (len(poly) + 1)
        factor = _GF_EXP[i]
        for j, coeff in enumerate(poly):
            nxt[j] ^= coeff
            nxt[j + 1] ^= _gf_mul(coeff, factor)
        poly = nxt
    return poly


def _rs_encode(data: List[int], ec_len: int) -> List[int]:
    gen = _rs_gen_poly(ec_len)
    rem = list(data) + [0] * ec_len
    for i in range(len(data)):
        coef = rem[i]
        if coef != 0:
            for j in range(1, len(gen)):
                rem[i + j] ^= _gf_mul(gen[j], coef)
    return rem[len(data):]


# Version table for EC Level L: (version, total_codewords, ec_per_block, g1_blocks, g1_data, g2_blocks, g2_data)
_VERSION_L = [
    (1, 26, 7, 1, 19, 0, 0),
    (2, 44, 10, 1, 34, 0, 0),
    (3, 70, 15, 1, 55, 0, 0),
    (4, 100, 20, 1, 80, 0, 0),
    (5, 134, 26, 1, 108, 0, 0),
    (6, 172, 18, 2, 68, 0, 0),
    (7, 196, 20, 2, 78, 0, 0),
    (8, 242, 24, 2, 97, 0, 0),
    (9, 292, 30, 2, 116, 0, 0),
    (10, 346, 18, 2, 68, 2, 69),
    (11, 404, 20, 4, 81, 0, 0),
    (12, 466, 24, 2, 92, 2, 93),
    (13, 532, 26, 4, 107, 0, 0),
    (14, 581, 30, 3, 115, 1, 116),
    (15, 655, 22, 5, 87, 1, 88),
    (16, 733, 24, 5, 98, 1, 99),
    (17, 815, 28, 1, 107, 5, 108),
    (18, 901, 30, 5, 120, 1, 121),
    (19, 991, 28, 3, 113, 4, 114),
    (20, 1085, 28, 3, 107, 5, 108),
    (21, 1156, 28, 4, 116, 4, 117),
    (22, 1258, 28, 2, 111, 7, 112),
    (23, 1364, 30, 4, 121, 5, 122),
    (24, 1474, 30, 6, 117, 4, 118),
    (25, 1588, 26, 8, 106, 4, 107),
    (26, 1706, 28, 10, 114, 2, 115),
    (27, 1828, 30, 8, 122, 4, 123),
    (28, 1921, 30, 3, 117, 10, 118),
    (29, 2051, 30, 7, 116, 7, 117),
    (30, 2185, 30, 5, 115, 10, 116),
    (31, 2323, 30, 13, 115, 3, 116),
    (32, 2465, 30, 17, 115, 0, 0),
    (33, 2611, 30, 17, 115, 1, 116),
    (34, 2761, 30, 13, 115, 6, 116),
    (35, 2876, 30, 12, 121, 7, 122),
    (36, 3034, 30, 6, 121, 14, 122),
    (37, 3196, 30, 17, 122, 4, 123),
    (38, 3362, 30, 4, 122, 18, 123),
    (39, 3532, 30, 20, 117, 4, 118),
    (40, 3706, 30, 19, 118, 6, 119),
]

_ALIGN_POS = {
    1: [],
    2: [6, 18],
    3: [6, 22],
    4: [6, 26],
    5: [6, 30],
    6: [6, 34],
    7: [6, 22, 38],
    8: [6, 24, 42],
    9: [6, 26, 46],
    10: [6, 28, 50],
    11: [6, 30, 54],
    12: [6, 32, 58],
    13: [6, 34, 62],
    14: [6, 26, 46, 66],
    15: [6, 26, 48, 70],
    16: [6, 26, 50, 74],
    17: [6, 30, 54, 78],
    18: [6, 30, 56, 82],
    19: [6, 30, 58, 86],
    20: [6, 34, 62, 90],
    21: [6, 28, 50, 72, 94],
    22: [6, 26, 50, 74, 98],
    23: [6, 30, 54, 78, 102],
    24: [6, 28, 54, 80, 106],
    25: [6, 32, 58, 84, 110],
    26: [6, 30, 58, 86, 114],
    27: [6, 34, 62, 90, 118],
    28: [6, 26, 50, 74, 98, 122],
    29: [6, 30, 54, 78, 102, 126],
    30: [6, 26, 52, 78, 104, 130],
    31: [6, 30, 56, 82, 108, 134],
    32: [6, 34, 60, 86, 112, 138],
    33: [6, 30, 58, 86, 114, 142],
    34: [6, 34, 62, 90, 118, 146],
    35: [6, 30, 54, 78, 102, 126, 150],
    36: [6, 24, 50, 76, 102, 128, 154],
    37: [6, 28, 54, 80, 106, 132, 158],
    38: [6, 32, 58, 84, 110, 136, 162],
    39: [6, 26, 54, 82, 110, 138, 166],
    40: [6, 30, 58, 86, 114, 142, 170],
}


def _bch_format_bits(mask: int) -> int:
    # EC Level L = 01
    data = (0b01 << 3) | (mask & 0x7)
    rem = data << 10
    for i in range(4, -1, -1):
        if rem & (1 << (i + 10)):
            rem ^= 0x537 << i
    return ((data << 10) | rem) ^ 0x5412


def _bch_version_bits(ver: int) -> int:
    rem = ver << 12
    for i in range(5, -1, -1):
        if rem & (1 << (i + 12)):
            rem ^= 0x1F25 << i
    return (ver << 12) | rem


def encode_qr_matrix(text: str) -> List[List[bool]]:
    """Encodes UTF-8 text into a 2D boolean QR matrix (True = dark module)."""
    # Prefer installed `qrcode` library if available for even larger payloads
    try:
        import qrcode  # type: ignore

        qr = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_L, border=2)
        qr.add_data(text)
        qr.make(fit=True)
        return qr.get_matrix()
    except Exception:
        pass

    raw = text.encode("utf-8")
    chosen = None
    for spec in _VERSION_L:
        ver, _tot, _ec, g1b, g1d, g2b, g2d = spec
        data_cap = g1b * g1d + g2b * g2d
        len_bits = 8 if ver <= 9 else 16
        if 4 + len_bits + len(raw) * 8 <= data_cap * 8:
            chosen = spec
            break
    if chosen is None:
        raise ValueError("Payload too large for QR code (use .json export instead)")

    ver, _tot, ec_len, g1b, g1d, g2b, g2d = chosen
    data_cap = g1b * g1d + g2b * g2d
    len_bits = 8 if ver <= 9 else 16

    bits: List[int] = []
    def _push(val: int, width: int) -> None:
        for i in range(width - 1, -1, -1):
            bits.append((val >> i) & 1)

    _push(0b0100, 4)  # Byte mode
    _push(len(raw), len_bits)
    for b in raw:
        _push(b, 8)
    rem_bits = data_cap * 8 - len(bits)
    _push(0, min(4, rem_bits))
    while len(bits) % 8 != 0:
        bits.append(0)
    codewords = [int("".join(str(b) for b in bits[i:i + 8]), 2) for i in range(0, len(bits), 8)]
    pad_bytes = (0xEC, 0x11)
    pidx = 0
    while len(codewords) < data_cap:
        codewords.append(pad_bytes[pidx & 1])
        pidx += 1

    # Split into blocks and compute RS EC codewords
    data_blocks: List[List[int]] = []
    ec_blocks: List[List[int]] = []
    offset = 0
    for count, length in ((g1b, g1d), (g2b, g2d)):
        for _ in range(count):
            blk = codewords[offset:offset + length]
            offset += length
            data_blocks.append(blk)
            ec_blocks.append(_rs_encode(blk, ec_len))

    # Interleave
    interleaved: List[int] = []
    max_d = max(len(b) for b in data_blocks)
    for i in range(max_d):
        for blk in data_blocks:
            if i < len(blk):
                interleaved.append(blk[i])
    for i in range(ec_len):
        for blk in ec_blocks:
            interleaved.append(blk[i])

    stream: List[int] = []
    for cw in interleaved:
        for i in range(7, -1, -1):
            stream.append((cw >> i) & 1)

    size = ver * 4 + 17
    grid: List[List[Optional[bool]]] = [[None] * size for _ in range(size)]
    is_func: List[List[bool]] = [[False] * size for _ in range(size)]

    def _set_func(x: int, y: int, val: bool) -> None:
        if 0 <= x < size and 0 <= y < size:
            grid[y][x] = val
            is_func[y][x] = True

    # Finder patterns + separators
    for fx, fy in ((0, 0), (size - 7, 0), (0, size - 7)):
        for dy in range(-1, 8):
            for dx in range(-1, 8):
                nx, ny = fx + dx, fy + dy
                if 0 <= nx < size and 0 <= ny < size:
                    in_outer = 0 <= dx <= 6 and 0 <= dy <= 6
                    on_border = dx in (0, 6) or dy in (0, 6)
                    in_center = 2 <= dx <= 4 and 2 <= dy <= 4
                    _set_func(nx, ny, in_outer and (on_border or in_center))

    # Timing patterns
    for i in range(8, size - 8):
        _set_func(i, 6, (i % 2) == 0)
        _set_func(6, i, (i % 2) == 0)

    # Alignment patterns
    pos = _ALIGN_POS.get(ver, [])
    for ay in pos:
        for ax in pos:
            if is_func[ay][ax]:
                continue
            for dy in range(-2, 3):
                for dx in range(-2, 3):
                    _set_func(ax + dx, ay + dy, max(abs(dx), abs(dy)) != 1)

    # Dark module & reserve format info
    _set_func(8, size - 8, True)
    for i in range(9):
        if not is_func[8][i]:
            _set_func(i, 8, False)
        if not is_func[i][8]:
            _set_func(8, i, False)
    for i in range(size - 8, size):
        _set_func(i, 8, False)
        _set_func(8, i, False)

    # Version info for ver >= 7
    if ver >= 7:
        vbits = _bch_version_bits(ver)
        for i in range(18):
            bit = bool((vbits >> i) & 1)
            a = size - 11 + (i % 3)
            b = i // 3
            _set_func(a, b, bit)
            _set_func(b, a, bit)

    # Place data bits (mask 0: (x + y) % 2 == 0)
    mask = 0
    bit_idx = 0
    upward = True
    x = size - 1
    while x > 0:
        if x == 6:
            x -= 1
        y_range = range(size - 1, -1, -1) if upward else range(size)
        for y in y_range:
            for dx in (0, -1):
                cx = x + dx
                if not is_func[y][cx]:
                    b = bool(stream[bit_idx]) if bit_idx < len(stream) else False
                    bit_idx += 1
                    if (cx + y) % 2 == 0:
                        b = not b
                    grid[y][cx] = b
        upward = not upward
        x -= 2

    # Write format info bits
    fbits = _bch_format_bits(mask)
    for i in range(6):
        _set_func(8, i, bool((fbits >> i) & 1))
    _set_func(8, 7, bool((fbits >> 6) & 1))
    _set_func(8, 8, bool((fbits >> 7) & 1))
    _set_func(7, 8, bool((fbits >> 8) & 1))
    for i in range(9, 15):
        _set_func(14 - i, 8, bool((fbits >> i) & 1))
    for i in range(8):
        _set_func(size - 1 - i, 8, bool((fbits >> i) & 1))
    for i in range(8, 15):
        _set_func(8, size - 15 + i, bool((fbits >> i) & 1))

    # Add 2-module quiet zone
    border = 2
    full = size + border * 2
    out = [[False] * full for _ in range(full)]
    for y in range(size):
        for x in range(size):
            out[y + border][x + border] = bool(grid[y][x])
    return out


def render_qr_pixmap(text: str, pixel_size: int = 260):
    """Renders a crisp PySide6 QPixmap for the given text."""
    from PySide6.QtGui import QColor, QImage, QPainter, QPixmap

    matrix = encode_qr_matrix(text)
    n = len(matrix)
    scale = max(2, pixel_size // n)
    dim = n * scale
    img = QImage(dim, dim, QImage.Format_RGB32)
    img.fill(QColor(255, 255, 255))
    painter = QPainter(img)
    painter.setPen(QColor(0, 0, 0))
    painter.setBrush(QColor(0, 0, 0))
    for y, row in enumerate(matrix):
        for x, dark in enumerate(row):
            if dark:
                painter.fillRect(x * scale, y * scale, scale, scale, QColor(0, 0, 0))
    painter.end()
    return QPixmap.fromImage(img)
