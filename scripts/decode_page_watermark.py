#!/usr/bin/env python3
"""Decode FolderSpan page-identity watermarks from a screenshot.

Mirrors core/.../PageIdentityWatermark.kt.

Usage:
    python3 scripts/decode_page_watermark.py screenshot.png
    python3 scripts/decode_page_watermark.py screenshot.jpg
"""

from __future__ import annotations

import argparse
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable

import numpy as np

CELL_PX = 4
LEGACY_CELL_PX = 8
TILE = 32
MIN_CELLS = 12
MIN_CELL_COUNT = 256
MIN_DECODE_CELL_PX = 4
MIN_SIZE_PX = MIN_DECODE_CELL_PX * MIN_CELLS
PAYLOAD_MAGIC = b"FS"
PAYLOAD_VERSION = 1
PAYLOAD_MAX_IDENTITY_BYTES = 60
HEADER_BITS = 32
HEADER_CELLS = 96
TILE_CELLS = TILE * TILE
LEGACY_MAX_BITS = (PAYLOAD_MAX_IDENTITY_BYTES + 8) * 8
DECODE_CELL_PX = (4, 3, 5, 6, 7, 8, 9, 10, 11, 12)
GATED_CELL_PX = (4, 8, 5, 6, 7, 9, 10)
RESAMPLE_SCALES = (0.75, 0.8, 2 / 3, 1.25, 4 / 3, 1.5, 2.0)
SMALL_CAPTURE_PIXELS = 1_200_000
BUSY_CELL_STD = 6.0 / 255.0
BUSY_CELL_VAR = BUSY_CELL_STD * BUSY_CELL_STD
NEIGHBOR_SPREAD = 2.5 / 255.0
RESIDUAL_CAP = 2.0 / 255.0
MIN_FLAT_NEIGHBORS = 3
CRC32_POLY = 0xEDB88320  # Kotlin -306674912


def _u32(value: int) -> int:
    return value & 0xFFFFFFFF


def _mix(col: int, row: int, salt: int) -> int:
    x = _u32(col * _u32(-1640531527)) ^ _u32(row * _u32(-2048144789)) ^ salt
    x = _u32(x)
    x ^= x >> 16
    x = _u32(x * 0x7FEB352D)
    x ^= x >> 15
    x = _u32(x * _u32(-2073254261))
    return _u32(x ^ (x >> 16))


def _cell_polarity(col: int, row: int) -> bool:
    return (_mix(col, row, 0x51ED) >> 31) == 1


TILE_POLARITY = np.array(
    [_cell_polarity(index % TILE, index // TILE) for index in range(TILE * TILE)],
    dtype=bool,
).reshape(TILE, TILE)
TILE_SIGN = np.where(TILE_POLARITY, -1.0, 1.0)
PERMUTED_RANK = ((np.arange(TILE_CELLS) * 607 + 191) % TILE_CELLS).reshape(TILE, TILE)
RANKED_FLAT_INDEX = np.argsort(PERMUTED_RANK, axis=None)
HEADER_FLAT_INDEX = RANKED_FLAT_INDEX[:HEADER_CELLS]
HEADER_ROWS, HEADER_COLS = np.unravel_index(HEADER_FLAT_INDEX, (TILE, TILE))
HEADER_SIGN = TILE_SIGN.ravel()[HEADER_FLAT_INDEX]
BODY_FLAT_INDEX = RANKED_FLAT_INDEX[HEADER_CELLS:]
LEGACY_TILE_BIT_INDEX = np.arange(TILE_CELLS, dtype=np.int32) % LEGACY_MAX_BITS


@dataclass(frozen=True)
class CellGrid:
    cols: int
    rows: int
    residuals: np.ndarray
    kept: int = 0


class IntegralLuma:
    def __init__(self, pixels: np.ndarray) -> None:
        luma = np.asarray(pixels, dtype=np.float64)
        self.height, self.width = luma.shape
        self._sum = np.pad(luma, ((1, 0), (1, 0)), mode="constant")
        np.cumsum(self._sum, axis=0, out=self._sum)
        np.cumsum(self._sum, axis=1, out=self._sum)
        self._sum_sq = np.pad(luma * luma, ((1, 0), (1, 0)), mode="constant")
        np.cumsum(self._sum_sq, axis=0, out=self._sum_sq)
        np.cumsum(self._sum_sq, axis=1, out=self._sum_sq)

    def rect_mean(self, left: int, top: int, right: int, bottom: int) -> float:
        mean, _ = self._rect_stats_scalar(left, top, right, bottom)
        return mean

    def _rect_stats_scalar(
        self, left: int, top: int, right: int, bottom: int
    ) -> tuple[float, float]:
        inset_x = max(1, (right - left) // 6)
        inset_y = max(1, (bottom - top) // 6)
        x0 = _clamp(left + inset_x, 0, self.width)
        y0 = _clamp(top + inset_y, 0, self.height)
        x1 = _clamp(right - inset_x, x0, self.width)
        y1 = _clamp(bottom - inset_y, y0, self.height)
        area = (x1 - x0) * (y1 - y0)
        if area <= 0:
            return 0.0, 0.0
        total = (
            self._sum[y1, x1]
            - self._sum[y0, x1]
            - self._sum[y1, x0]
            + self._sum[y0, x0]
        )
        total_sq = (
            self._sum_sq[y1, x1]
            - self._sum_sq[y0, x1]
            - self._sum_sq[y1, x0]
            + self._sum_sq[y0, x0]
        )
        mean = float(total / area)
        variance = max(0.0, float(total_sq / area - mean * mean))
        return mean, variance

    def grid_stats(
        self, cell_px: int, phase_x: int, phase_y: int, cols: int, rows: int
    ) -> tuple[np.ndarray, np.ndarray]:
        inset_x = max(1, cell_px // 6)
        inset_y = max(1, cell_px // 6)
        inner_w = cell_px - 2 * inset_x
        inner_h = cell_px - 2 * inset_y
        if inner_w <= 0 or inner_h <= 0:
            return np.zeros((rows, cols)), np.zeros((rows, cols))
        box_sum, box_sum_sq = self._inner_box_maps(inner_w, inner_h)
        y0 = phase_y + inset_y
        x0 = phase_x + inset_x
        mean = box_sum[y0 : y0 + rows * cell_px : cell_px, x0 : x0 + cols * cell_px : cell_px]
        total_sq = box_sum_sq[y0 : y0 + rows * cell_px : cell_px, x0 : x0 + cols * cell_px : cell_px]
        if mean.shape != (rows, cols):
            padded_mean = np.zeros((rows, cols), dtype=np.float64)
            padded_sq = np.zeros((rows, cols), dtype=np.float64)
            padded_mean[: mean.shape[0], : mean.shape[1]] = mean
            padded_sq[: total_sq.shape[0], : total_sq.shape[1]] = total_sq
            mean = padded_mean
            total_sq = padded_sq
        area = float(inner_w * inner_h)
        mean = mean / area
        variance = np.maximum(total_sq / area - mean * mean, 0.0)
        return mean, variance

    def _inner_box_maps(self, inner_w: int, inner_h: int) -> tuple[np.ndarray, np.ndarray]:
        key = (inner_w, inner_h)
        cached = getattr(self, "_box_cache", None)
        if cached is None:
            cached = {}
            self._box_cache = cached
        hit = cached.get(key)
        if hit is not None:
            return hit
        total = (
            self._sum[inner_h:, inner_w:]
            - self._sum[:-inner_h, inner_w:]
            - self._sum[inner_h:, :-inner_w]
            + self._sum[:-inner_h, :-inner_w]
        )
        total_sq = (
            self._sum_sq[inner_h:, inner_w:]
            - self._sum_sq[:-inner_h, inner_w:]
            - self._sum_sq[inner_h:, :-inner_w]
            + self._sum_sq[:-inner_h, :-inner_w]
        )
        cached[key] = (total, total_sq)
        return total, total_sq


def decode_page_watermark(path: str | Path) -> str | None:
    return _decode_pixels(_load_luma(Path(path)))


def _decode_pixels(pixels: np.ndarray, resample: bool = True) -> str | None:
    height, width = pixels.shape
    if width < MIN_SIZE_PX or height < MIN_SIZE_PX:
        return None
    integral = IntegralLuma(pixels)
    aligned = _extract_fixed_cells(integral, CELL_PX, 0, 0, gated=False)
    if aligned is not None:
        identity = _recover_tiled(aligned, origin_zero_only=True)
        if identity:
            return identity
    legacy_aligned = _extract_fixed_cells(integral, LEGACY_CELL_PX, 0, 0, gated=False)
    if legacy_aligned is not None:
        identity = _recover_tiled(legacy_aligned, origin_zero_only=True)
        if identity:
            return identity
    if _is_small_capture(width, height):
        identity = _decode_cropped(integral, gated=True, cell_px=MIN_DECODE_CELL_PX)
        if identity:
            return identity
        identity = _decode_cropped(integral, gated=False, cell_px=CELL_PX)
        if identity:
            return identity
        identity = _decode_cropped(integral, gated=False, cell_px=LEGACY_CELL_PX)
        if identity:
            return identity
        if resample:
            identity = _decode_resampled(pixels)
            if identity:
                return identity
        identity = _decode_cropped(integral, gated=True, cell_px=CELL_PX)
        if identity:
            return identity
        return _decode_cropped(integral, gated=True, cell_px=LEGACY_CELL_PX)
    cropped = _decode_cropped(integral, gated=False)
    if cropped:
        return cropped
    scaled = _decode_scaled_full_frame(integral)
    if scaled:
        return scaled
    return _decode_gated(integral)


def _decode_gated(integral: IntegralLuma) -> str | None:
    for cell_px in GATED_CELL_PX:
        identity = _decode_cropped(integral, gated=True, cell_px=cell_px)
        if identity:
            return identity
    return None


def _decode_resampled(pixels: np.ndarray) -> str | None:
    height, width = pixels.shape
    if not _is_small_capture(width, height):
        return None
    for scale in RESAMPLE_SCALES:
        new_width = _snap_decode_width(round(width * scale))
        new_height = _snap_decode_width(round(height * scale))
        if new_width < MIN_SIZE_PX or new_height < MIN_SIZE_PX:
            continue
        if new_width == width and new_height == height:
            continue
        scaled = _resize_nn(pixels, new_width, new_height)
        integral = IntegralLuma(scaled)
        identity = _decode_cropped(integral, gated=True, cell_px=MIN_DECODE_CELL_PX)
        if identity:
            return identity
        identity = _decode_cropped(integral, gated=True, cell_px=LEGACY_CELL_PX)
        if identity:
            return identity
    return None


def _is_small_capture(width: int, height: int) -> bool:
    return width * height <= SMALL_CAPTURE_PIXELS


def _snap_decode_width(length: int) -> int:
    return max(0, length - length % MIN_DECODE_CELL_PX)


def _resize_nn(pixels: np.ndarray, new_width: int, new_height: int) -> np.ndarray:
    height, width = pixels.shape
    source_y = np.minimum(height - 1, np.arange(new_height) * height // new_height)
    source_x = np.minimum(width - 1, np.arange(new_width) * width // new_width)
    return pixels[source_y[:, None], source_x]


def _decode_cropped(
    integral: IntegralLuma,
    gated: bool,
    cell_px: int | None = None,
) -> str | None:
    cell_sizes = (cell_px,) if cell_px is not None else DECODE_CELL_PX
    for size in cell_sizes:
        ranked: list[CellGrid] = []
        for phase_y in range(size):
            for phase_x in range(size):
                grid = _extract_fixed_cells(integral, size, phase_x, phase_y, gated=gated)
                if grid is not None:
                    ranked.append(grid)
        if gated:
            ranked.sort(key=lambda grid: grid.kept, reverse=True)
        else:
            ranked.sort(key=_residual_energy, reverse=True)
        preferred = size in (CELL_PX, MIN_DECODE_CELL_PX)
        limit = min(len(ranked), 8 if preferred else 3)
        for grid in ranked[:limit]:
            if not gated or grid.kept >= MIN_CELL_COUNT:
                identity = _recover_tiled(grid)
                if identity:
                    return identity
    return None


def _decode_scaled_full_frame(integral: IntegralLuma) -> str | None:
    min_cols = max(TILE, integral.width // 16)
    max_cols = max(min_cols, integral.width // 4)
    for cols in range(min_cols, max_cols + 1):
        rows = max(MIN_CELLS, (cols * integral.height + integral.width // 2) // integral.width)
        if rows >= MIN_CELLS and cols * rows >= MIN_CELL_COUNT and integral.height >= rows:
            grid = _extract_proportional_cells(integral, cols, rows)
            if grid is None:
                continue
            identity = _recover_tiled(grid, origin_zero_only=True)
            if identity:
                return identity
    return None


def _extract_fixed_cells(
    integral: IntegralLuma,
    cell_px: int,
    phase_x: int,
    phase_y: int,
    gated: bool = False,
) -> CellGrid | None:
    cols = (integral.width - phase_x) // cell_px
    rows = (integral.height - phase_y) // cell_px
    if not _has_enough_cells(cols, rows):
        return None
    luma, variance = integral.grid_stats(cell_px, phase_x, phase_y, cols, rows)
    if gated:
        return _gated_residuals(luma, variance)
    residuals = _local_residuals(luma)
    return CellGrid(cols, rows, residuals, kept=residuals.size)


def _extract_proportional_cells(integral: IntegralLuma, cols: int, rows: int) -> CellGrid | None:
    if not _has_enough_cells(cols, rows):
        return None
    x_left = np.arange(cols, dtype=np.int64) * integral.width // cols
    x_right = np.arange(1, cols + 1, dtype=np.int64) * integral.width // cols
    y_top = np.arange(rows, dtype=np.int64) * integral.height // rows
    y_bottom = np.arange(1, rows + 1, dtype=np.int64) * integral.height // rows

    x_inset = np.maximum(1, (x_right - x_left) // 6)
    y_inset = np.maximum(1, (y_bottom - y_top) // 6)
    x0 = np.clip(x_left + x_inset, 0, integral.width)
    x1 = np.minimum(
        integral.width,
        np.maximum(x0, x_right - x_inset),
    )
    y0 = np.clip(y_top + y_inset, 0, integral.height)
    y1 = np.minimum(
        integral.height,
        np.maximum(y0, y_bottom - y_inset),
    )

    # Broadcast all rectangle lookups through the integral image at once. This is
    # equivalent to calling rect_mean for every cell, without the Python nested
    # loop that dominates full-frame scale detection on large screenshots.
    total = (
        integral._sum[y1[:, None], x1[None, :]]
        - integral._sum[y0[:, None], x1[None, :]]
        - integral._sum[y1[:, None], x0[None, :]]
        + integral._sum[y0[:, None], x0[None, :]]
    )
    area = (y1 - y0)[:, None] * (x1 - x0)[None, :]
    luma = np.divide(
        total,
        area,
        out=np.zeros_like(total, dtype=np.float64),
        where=area > 0,
    )
    residuals = _local_residuals(luma)
    return CellGrid(cols, rows, residuals, kept=residuals.size)


def _has_enough_cells(cols: int, rows: int) -> bool:
    return cols >= MIN_CELLS and rows >= MIN_CELLS and cols * rows >= MIN_CELL_COUNT


def _recover_tiled(grid: CellGrid, origin_zero_only: bool = False) -> str | None:
    residuals = np.asarray(grid.residuals, dtype=np.float64).reshape(grid.rows, grid.cols)
    pad_rows = (TILE - grid.rows % TILE) % TILE
    pad_cols = (TILE - grid.cols % TILE) % TILE
    padded = np.pad(residuals, ((0, pad_rows), (0, pad_cols)))
    tile_rows = padded.shape[0] // TILE
    tile_cols = padded.shape[1] // TILE
    buckets = padded.reshape(tile_rows, TILE, tile_cols, TILE).sum(axis=(0, 2))
    origin_limit = 1 if origin_zero_only else TILE

    # Check the fixed 32-bit header ("FS", version, length) for all possible
    # tile origins in one vectorized pass, then score the length-dependent body
    # only for origins whose repeated header is valid.
    origins = np.arange(origin_limit, dtype=np.intp)
    origin_y = origins[:, None, None]
    origin_x = origins[None, :, None]
    header_values = (
        buckets[
            (HEADER_ROWS[None, None, :] - origin_y) % TILE,
            (HEADER_COLS[None, None, :] - origin_x) % TILE,
        ]
        * HEADER_SIGN[None, None, :]
    )
    header_scores = header_values.reshape(origin_limit, origin_limit, -1, HEADER_BITS).sum(axis=2)
    positive_header = np.packbits(header_scores > 0.0, axis=-1, bitorder="big")
    negative_header = np.packbits(header_scores < 0.0, axis=-1, bitorder="big")
    candidate_origins = _matching_header_origins(positive_header) | _matching_header_origins(
        negative_header
    )

    for candidate_y, candidate_x in np.argwhere(candidate_origins):
        src = np.roll(buckets, (int(candidate_y), int(candidate_x)), axis=(0, 1))
        signed = (src * TILE_SIGN).ravel()
        for header, positive_scores_are_one in (
            (positive_header[candidate_y, candidate_x], True),
            (negative_header[candidate_y, candidate_x], False),
        ):
            if not _header_matches(header):
                continue
            identity_bytes = int(header[3])
            body_bits = (identity_bytes + 4) * 8
            body_scores = np.bincount(
                np.arange(TILE_CELLS - HEADER_CELLS, dtype=np.int32) % body_bits,
                weights=signed[BODY_FLAT_INDEX],
                minlength=body_bits,
            )
            body = _bits_to_bytes(
                body_scores > 0.0 if positive_scores_are_one else body_scores < 0.0
            )
            identity = unpack_page_identity_payload(bytes(header) + body)
            if identity:
                return identity
    return _recover_legacy_tiled(buckets, origin_limit)


def _matching_header_origins(headers: np.ndarray) -> np.ndarray:
    return (
        (headers[..., 0] == PAYLOAD_MAGIC[0])
        & (headers[..., 1] == PAYLOAD_MAGIC[1])
        & (headers[..., 2] == PAYLOAD_VERSION)
        & (headers[..., 3] <= PAYLOAD_MAX_IDENTITY_BYTES)
    )


def _header_matches(header: np.ndarray) -> bool:
    return bool(
        header[0] == PAYLOAD_MAGIC[0]
        and header[1] == PAYLOAD_MAGIC[1]
        and header[2] == PAYLOAD_VERSION
        and header[3] <= PAYLOAD_MAX_IDENTITY_BYTES
    )


def _recover_legacy_tiled(buckets: np.ndarray, origin_limit: int) -> str | None:
    origins = np.arange(origin_limit, dtype=np.intp)
    origin_y = origins[:, None, None]
    origin_x = origins[None, :, None]
    header_cols = (np.arange(HEADER_BITS, dtype=np.intp)[None, None, :] - origin_x) % TILE
    first_rows = (-origin_y) % TILE
    second_rows = (17 - origin_y) % TILE
    header_scores = (
        buckets[first_rows, header_cols] * TILE_SIGN[0, :][None, None, :]
        + buckets[second_rows, header_cols] * TILE_SIGN[17, :][None, None, :]
    )
    positive_header = np.packbits(header_scores > 0.0, axis=-1, bitorder="big")
    negative_header = np.packbits(header_scores < 0.0, axis=-1, bitorder="big")
    candidate_origins = _matching_header_origins(positive_header) | _matching_header_origins(
        negative_header
    )
    for candidate_y, candidate_x in np.argwhere(candidate_origins):
        src = np.roll(buckets, (int(candidate_y), int(candidate_x)), axis=(0, 1))
        scores = np.bincount(
            LEGACY_TILE_BIT_INDEX,
            weights=(src * TILE_SIGN).ravel(),
            minlength=LEGACY_MAX_BITS,
        )
        values = np.asarray(scores, dtype=np.float64)
        identity = unpack_page_identity_payload(_bits_to_bytes(values > 0.0))
        if identity:
            return identity
        identity = unpack_page_identity_payload(_bits_to_bytes(values < 0.0))
        if identity:
            return identity
    return None


def _residual_energy(grid: CellGrid) -> float:
    return float(np.abs(grid.residuals).sum())


def _local_residuals(luma: np.ndarray) -> np.ndarray:
    rows, cols = luma.shape
    neighbor_sum = np.zeros_like(luma)
    neighbor_count = np.zeros(luma.shape, dtype=np.int32)
    for dy in (-1, 0, 1):
        for dx in (-1, 0, 1):
            if dx == 0 and dy == 0:
                continue
            src = (
                slice(max(0, dy), rows + min(0, dy)),
                slice(max(0, dx), cols + min(0, dx)),
            )
            dst = (
                slice(max(0, -dy), rows + min(0, -dy)),
                slice(max(0, -dx), cols + min(0, -dx)),
            )
            neighbor_sum[dst] += luma[src]
            neighbor_count[dst] += 1
    mean = np.where(neighbor_count == 0, luma, neighbor_sum / np.maximum(neighbor_count, 1))
    return luma - mean


def _gated_residuals(luma: np.ndarray, variance: np.ndarray) -> CellGrid:
    rows, cols = luma.shape
    flat = variance <= BUSY_CELL_VAR
    neighbor_sum = np.zeros_like(luma)
    neighbor_count = np.zeros(luma.shape, dtype=np.int32)
    neighbor_min = np.full_like(luma, np.inf)
    neighbor_max = np.full_like(luma, -np.inf)
    for dy in (-1, 0, 1):
        for dx in (-1, 0, 1):
            if dx == 0 and dy == 0:
                continue
            src = (
                slice(max(0, dy), rows + min(0, dy)),
                slice(max(0, dx), cols + min(0, dx)),
            )
            dst = (
                slice(max(0, -dy), rows + min(0, -dy)),
                slice(max(0, -dx), cols + min(0, -dx)),
            )
            mask = flat[src]
            values = luma[src]
            neighbor_sum[dst] += np.where(mask, values, 0.0)
            neighbor_count[dst] += mask
            neighbor_min[dst] = np.minimum(
                neighbor_min[dst], np.where(mask, values, np.inf)
            )
            neighbor_max[dst] = np.maximum(
                neighbor_max[dst], np.where(mask, values, -np.inf)
            )
    keep = (
        flat
        & (neighbor_count >= MIN_FLAT_NEIGHBORS)
        & ((neighbor_max - neighbor_min) <= NEIGHBOR_SPREAD)
    )
    value = luma - neighbor_sum / np.maximum(neighbor_count, 1)
    np.clip(value, -RESIDUAL_CAP, RESIDUAL_CAP, out=value)
    residual = np.where(keep & (value != 0.0), value, 0.0)
    return CellGrid(cols, rows, residual, kept=int(np.count_nonzero(residual)))


def unpack_page_identity_payload(data: bytes) -> str | None:
    if len(data) < 8:
        return None
    if data[0:2] != PAYLOAD_MAGIC or data[2] != PAYLOAD_VERSION:
        return None
    length = data[3]
    if length > PAYLOAD_MAX_IDENTITY_BYTES:
        return None
    body_end = 4 + length
    if len(data) < body_end + 4:
        return None
    body = data[:body_end]
    expected = int.from_bytes(data[body_end : body_end + 4], "big", signed=False)
    if _crc32(body) != expected:
        return None
    identity = body[4:].decode("utf-8", errors="strict")
    return identity or None


def _bits_to_bytes(bits: Iterable[bool]) -> bytes:
    values = np.asarray(list(bits) if not isinstance(bits, np.ndarray) else bits, dtype=bool)
    return np.packbits(values, bitorder="big").tobytes()


def _crc32(data: bytes) -> int:
    crc = 0xFFFFFFFF
    for byte in data:
        crc ^= byte
        for _ in range(8):
            if crc & 1:
                crc = (crc >> 1) ^ CRC32_POLY
            else:
                crc >>= 1
            crc &= 0xFFFFFFFF
    return (crc ^ 0xFFFFFFFF) & 0xFFFFFFFF


def _load_luma(path: Path) -> np.ndarray:
    try:
        from PIL import Image  # type: ignore
    except ImportError:
        Image = None
    if Image is not None:
        with Image.open(path) as image:
            rgb = np.asarray(image.convert("RGB"), dtype=np.float64)
        return (0.2126 * rgb[:, :, 0] + 0.7152 * rgb[:, :, 1] + 0.0722 * rgb[:, :, 2]) / 255.0

    import tkinter as tk

    root = tk.Tk()
    root.withdraw()
    photo = tk.PhotoImage(file=str(path))
    width = photo.width()
    height = photo.height()
    pixels = np.empty((height, width), dtype=np.float64)
    for y in range(height):
        for x in range(width):
            red, green, blue = photo.get(x, y)
            pixels[y, x] = (0.2126 * red + 0.7152 * green + 0.0722 * blue) / 255.0
    photo = None
    root.destroy()
    return pixels


def _clamp(value: int, low: int, high: int) -> int:
    return max(low, min(high, value))


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Decode a FolderSpan page-identity watermark.")
    parser.add_argument("image", help="Screenshot path (PNG/JPEG).")
    args = parser.parse_args(argv)
    path = Path(args.image)
    if not path.is_file():
        print(f"file not found: {path}", file=sys.stderr)
        return 2
    identity = decode_page_watermark(path)
    if identity is None:
        print("no page identity found", file=sys.stderr)
        return 1
    print(identity)
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
