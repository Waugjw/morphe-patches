"""Run with python3 test.py /path/to/ecj.jar. Requires Java and FFmpeg."""
import http.server
from io import BytesIO
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import threading
import wave

with BytesIO() as buffer:
    with wave.open(buffer, "wb") as audio:
        audio.setparams((1, 2, 8000, 8000, "NONE", "not compressed"))
        audio.writeframes(struct.pack("<8000h", *([1000, -1000] * 4000)))
    fixture = buffer.getvalue()


class AudioServer(http.server.BaseHTTPRequestHandler):
    def log_message(self, *unused):
        pass

    def do_GET(self):
        if self.path == "/denied":
            self.send_error(403)
            return
        if self.path == "/redirect":
            self.send_response(302)
            self.send_header("Location", "/complete")
            self.end_headers()
            return
        payload = b"invalid audio" if self.path == "/invalid" else fixture
        declared = len(payload) + 100 if self.path == "/truncated" else len(payload)
        self.send_response(200)
        self.send_header("Content-Type", "audio/wav")
        self.send_header("Content-Length", str(declared))
        self.end_headers()
        self.wfile.write(payload)


with tempfile.TemporaryDirectory() as temporary:
    root = Path(temporary)
    source = Path(__file__).with_name("PrivateTrack.java")
    core = source.resolve().parents[3] / (
        "extensions/music/src/main/java/app/morphe/extension/music/patches/smartdownloads/PrivateTrackStore.java"
    )
    subprocess.run(["java", "-jar", sys.argv[1], "-17", "-d", str(root), str(source), str(core)], check=True)
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), AudioServer)
    thread = threading.Thread(target=server.serve_forever)
    thread.start()
    try:
        base = f"http://127.0.0.1:{server.server_port}"

        def request(directory, route, *options):
            return subprocess.run(
                ["java", "-cp", str(root), "app.morphe.extension.music.patches.smartdownloads.PrivateTrack",
                 str(directory), base + route, *options],
                capture_output=True, text=True, timeout=25,
            )

        slot = root / "private"
        result = request(slot, "/complete")
        assert result.returncode == 0, result.stderr
        track = slot / "track.audio"
        assert track.read_bytes() == fixture
        for route, reason in [
            ("/denied", "HTTP 403"),
            ("/redirect", "HTTP 302"),
            ("/truncated", "Incomplete audio transfer"),
            ("/invalid", "Audio decode failed"),
        ]:
            other = root / route[1:]
            result = request(other, route)
            assert result.returncode != 0 and reason in result.stderr, result.stderr
            assert not list(other.iterdir()), route
            print(f"PASS {route} left no saved file")
        ended = root / "ended-session"
        result = request(ended, "/complete", "end-session")
        assert result.returncode != 0 and "session ended" in result.stderr, result.stderr
        assert not list(ended.iterdir())
        print("PASS a session ending before publication left no saved file")
        result = request(slot, "/complete")
        assert result.returncode != 0 and "already contains a track" in result.stderr
        assert list(slot.iterdir()) == [track] and track.read_bytes() == fixture
        print("PASS an existing track was preserved")
    finally:
        server.shutdown()
        thread.join()
        server.server_close()

    pcm = subprocess.check_output([
        "ffmpeg", "-nostdin", "-v", "error", "-protocol_whitelist", "file",
        "-i", str(track), "-map", "0:a:0", "-f", "s16le", "-",
    ])
    with wave.open(BytesIO(fixture)) as original:
        assert pcm == original.readframes(original.getnframes())
    print(f"PASS complete HTTP transfer and offline decode of {len(pcm) // 2} samples after server shutdown")
