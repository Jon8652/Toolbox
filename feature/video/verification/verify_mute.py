"""Independently verify an MP4 exported by muting the bundled tone-chart.mp4.

Run with Python 3.10+ and FFmpeg on PATH:
    python feature/video/verification/verify_mute.py path/to/muted.mp4
Use --ffmpeg PATH to select a particular FFmpeg executable.
"""

import argparse
import hashlib
import re
import struct
import subprocess
import sys
from fractions import Fraction
from pathlib import Path


FIXTURE = Path(__file__).resolve().parents[1] / "src/androidTest/assets/tone-chart.mp4"
FIXTURE_SHA256 = "6717ed316225badec2063837be30e014e644f2571f30fdfc595bac777ede4557"


def boxes(data):
    """Read ordinary ISO BMFF boxes from this small, non-fragmented witness."""
    pos = 0
    while pos < len(data):
        size, kind = struct.unpack_from(">I4s", data, pos)
        if size < 8 or pos + size > len(data):
            raise ValueError(f"Unexpected size of {kind!r} box")
        yield kind, data[pos + 8:pos + size]
        pos += size


def child(data, kind):
    matches = [payload for name, payload in boxes(data) if name == kind]
    if len(matches) != 1:
        raise ValueError(f"Expected one {kind!r} box, found {len(matches)}")
    return matches[0]


def verify_container(path):
    # The export is the five-packet chart. Reject unrelated large files before reading.
    if path.stat().st_size > 1024 * 1024:
        raise ValueError("The supplied export is larger than the chart fixture")
    moov = child(path.read_bytes(), b"moov")
    trak = child(moov, b"trak")  # Muting must remove every audio track.
    mdia = child(trak, b"mdia")
    table = child(child(mdia, b"minf"), b"stbl")
    if child(mdia, b"hdlr")[8:12] != b"vide" or child(table, b"stsd")[12:16] != b"avc1":
        raise ValueError("Expected one AVC video track")
    mvhd = child(moov, b"mvhd")
    tkhd = child(trak, b"tkhd")
    mdhd = child(mdia, b"mdhd")
    elst = child(child(trak, b"edts"), b"elst")
    if any(header[0] != 0 for header in (mvhd, tkhd, mdhd, elst)):
        raise ValueError("Unexpected time-header versions for this fixture")
    source_movie = child(FIXTURE.read_bytes(), b"moov")
    source_track = next(track for kind, track in boxes(source_movie)
                        if kind == b"trak" and child(child(track, b"mdia"), b"hdlr")[8:12] == b"vide")
    fields = {
        "movie timescale and duration": (struct.unpack_from(">II", mvhd, 12), (1000, 1000)),
        "track duration in movie ticks": (struct.unpack_from(">I", tkhd, 20)[0], 1000),
        "media timescale and duration": (struct.unpack_from(">II", mdhd, 12), (10240, 9585)),
        "display matrix and dimensions": (tkhd[-44:], child(source_track, b"tkhd")[-44:]),
        "edits (movie ticks, media start, rate)": (list(struct.iter_unpack(">IiI", elst[8:])),
                                                   [(63, -1, 65536), (937, 0, 65536)]),
        "decode durations (count, media ticks)": (list(struct.iter_unpack(">II", child(table, b"stts")[8:])),
                                                  [(4, 2048), (1, 1393)]),
    }
    return [f"{key}: expected {expected!r}, found {actual!r}"
            for key, (actual, expected) in fields.items() if actual != expected]


def packets(ffmpeg, path, raw):
    args = [ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-copyts",
            "-protocol_whitelist", "file", "-f", "mov", "-enable_drefs", "0",
            "-ignore_editlist", "1" if raw else "0", "-i", str(path),
            "-map", "0:v:0", "-c", "copy", "-f", "framehash", "-hash", "sha256", "-"]
    output = subprocess.check_output(args, text=True)
    match = re.search(r"^#tb 0:\s*(\d+/\d+)\s*$", output, re.MULTILINE)
    if not match:
        raise ValueError("Missing FFmpeg framehash time base")
    time_base = Fraction(match[1])
    result = []
    for line in output.splitlines():
        if line and not line.startswith("#"):
            stream, dts, pts, duration, size, digest = (field.strip() for field in line.split(","))
            if stream != "0" or not re.fullmatch("[0-9a-f]{64}", digest):
                raise ValueError(f"Unexpected FFmpeg framehash record {line!r}")
            result.append((int(dts) * time_base, int(pts) * time_base, int(duration) * time_base,
                           int(size), digest))
    return result


def verify(ffmpeg, export):
    if hashlib.sha256(FIXTURE.read_bytes()).hexdigest() != FIXTURE_SHA256:
        raise ValueError("The original tone-chart.mp4 fixture has changed")
    errors = verify_container(export)
    for raw, label in [(True, "Stored"), (False, "Presented")]:
        reference = packets(ffmpeg, FIXTURE, raw)
        actual = packets(ffmpeg, export, raw)
        if len(reference) != 5 or len(actual) != len(reference):
            errors.append(f"{label} packet count: source {len(reference)}, export {len(actual)}")
        for i, (source, output) in enumerate(zip(reference, actual), start=1):
            for name, expected, found in zip(["DTS", "PTS", "duration", "size", "SHA-256"], source, output):
                if expected != found:
                    errors.append(f"{label} packet {i} {name}: expected {expected}, found {found}")
        if reference == actual and reference:
            print(f"{label}: {len(reference)} packets match; final packet duration {reference[-1][2]} s")
    if errors:
        raise ValueError("\n".join(errors))
    print("Verified one silent AVC track, original display matrix, 63 + 937 ms edits and a 1 s movie.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("export", type=Path, help="MP4 exported by Toolbox's Mute video tool")
    parser.add_argument("--ffmpeg", default="ffmpeg", help="FFmpeg executable (default: ffmpeg on PATH)")
    args = parser.parse_args()
    try:
        verify(args.ffmpeg, args.export)
    except (OSError, ValueError, struct.error, subprocess.CalledProcessError) as error:
        sys.exit(f"Mute verification failed: {error}")
