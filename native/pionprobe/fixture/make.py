"""Generate 16 tiny numbered color bars. No device/window/file input; not a test runner."""
import hashlib
import pathlib
import subprocess

out = pathlib.Path(__file__).with_name("bars.h264")
frames = bytearray()
colors = [(255, 255, 255), (255, 255, 0), (0, 255, 255), (0, 255, 0), (255, 0, 255), (255, 0, 0), (0, 0, 255), (0, 0, 0)]
for number in range(16):
    for y in range(64):
        for x in range(96):
            frames.extend(colors[x // 12] if y < 48 else ((255,)*3 if number >> (x // 24) & 1 else (0,)*3))
subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", "96x64", "-r", "30", "-i", "pipe:0", "-an", "-c:v", "libx264", "-threads", "1", "-profile:v", "baseline", "-level:v", "1.0", "-pix_fmt", "yuv420p", "-x264-params", "keyint=1:scenecut=0:repeat-headers=1:aud=1", "-f", "h264", "-n", str(out)], input=frames, check=True)

# Only embed the canonical public synthetic fixture, never opaque input bytes.
if hashlib.sha256(out.read_bytes()).hexdigest() != "07c0061a12855d3969016243493a21a6160147f9ad4e03aa5113b2d3e338f347":
    raise SystemExit("Fixture mismatch: use FFmpeg 8.1 / libx264 r3222")
