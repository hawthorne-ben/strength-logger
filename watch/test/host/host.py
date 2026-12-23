"""Runs the watchapp on this computer, against pebble.c, with a clock that only moves when told to."""
import json, os, shutil, struct, subprocess, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
WATCH = os.path.dirname(os.path.dirname(HERE))
# Width, height and what else is true of it.
PLATFORMS = {
    "gabbro": (260, 260, "PBL_ROUND"), "emery": (200, 228), "flint": (144, 168, "PBL_BW"),
    "basalt": (144, 168), "diorite": (144, 168, "PBL_BW"),
}
INTS = {"u8": ("<B", 2), "u16": ("<H", 2), "u32": ("<I", 2), "i32": ("<i", 3)}


def build(out, platform):
    """Stops at undefined behaviour, which the emulator doesn't. Apple's address sanitizer would catch more, but hangs on macOS 26."""
    keys = json.load(open(os.path.join(WATCH, "package.json")))["pebble"]["messageKeys"]
    width, height, *also = PLATFORMS[platform]
    screen = ["-DPBL_DISPLAY_WIDTH=%d" % width, "-DPBL_DISPLAY_HEIGHT=%d" % height, *["-D" + x for x in also]]
    sources = [os.path.join(WATCH, "src/c", f) for f in ("main.c", "comm.c", "workout.c")] + [os.path.join(HERE, "pebble.c")]
    subprocess.run(["cc", "-std=gnu11", "-g", "-O1", "-Wall", "-Wextra", "-Werror", "-Wno-unused-parameter", "-Wno-missing-field-initializers",
                    "-fsanitize=undefined,local-bounds", "-fno-sanitize-recover=all", "-D_FORTIFY_SOURCE=2", "-fstack-protector-all", "-I", HERE,
                    *screen, *["-DMESSAGE_KEY_%s=%d" % k for k in keys.items()], *sources, "-lm", "-o", out], check=True)


def encode(message):
    out = struct.pack("<B", len(message))
    for key, (kind, value) in message.items():
        if kind == "str":
            data, code = value.encode() + b"\0", 1
        else:
            data, code = struct.pack(INTS[kind][0], value), INTS[kind][1]
        out += struct.pack("<IBH", key, code, len(data)) + data
    return out.hex()


def decode(text):
    data, at, out = bytes.fromhex(text), 1, {}
    for _ in range(data[0]):
        key, code, size = struct.unpack_from("<IBH", data, at)
        raw = data[at + 7:at + 7 + size]
        out[key] = raw[:-1].decode() if code == 1 else int.from_bytes(raw, "little", signed=code == 3)
        at += 7 + size
    return out


class Host:
    """One watch. Leaving the app keeps what it stored, and it opens again when it asked to be woken."""
    real = False

    def __init__(self, platform):
        self.dir = tempfile.mkdtemp(prefix="watch")
        self.app = os.path.join(self.dir, "app")
        build(self.app, platform)
        self.black_and_white = "PBL_BW" in PLATFORMS[platform]
        self.process = None
        self.ms = 1_800_000_000_000
        self.fresh()

    def fresh(self):
        """A watch that has never had the app on it."""
        self.stop()
        self.store = os.path.join(self.dir, "store")
        if os.path.exists(self.store): os.remove(self.store)
        self.connected, self.wakeup = True, 0
        self.inbox, self.closed, self.buzzes = [], [], []

    def close(self):
        self.stop()
        shutil.rmtree(self.dir)

    def now(self):
        return self.ms / 1000

    def command(self, text):
        if not self.process: return
        self.process.stdin.write(text + "\n")
        self.process.stdin.flush()
        self.listen()

    def listen(self):
        """Until it waits for the next command, or is gone."""
        for line in self.process.stdout:
            what, _, rest = line.strip().partition(" ")
            if what == "sent": self.inbox.append(decode(rest))
            elif what == "vibe": self.buzzes.append([int(x) for x in rest.split()])
            elif what == "wakeup": self.wakeup = int(rest)
            elif what == "screen": self.screen = rest
            elif what in ("ok", "time"): self.ms = int(rest)
            if what == "ok": return
        process, self.process = self.process, None
        process.stdin.close()
        if process.wait(): raise SystemExit("FAIL  the app crashed")
        self.closed.append(self.ms)

    def start(self):
        if self.process: return
        env = dict(os.environ, MallocScribble="1", MallocGuardEdges="1", WATCH_NOW=str(self.ms), WATCH_CONNECTED=str(int(self.connected)), WATCH_STORE=self.store)
        self.process = subprocess.Popen([self.app], env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        self.listen()

    def stop(self):
        if self.process: self.command("quit")

    def sleep(self, seconds):
        end = self.ms + round(seconds * 1000)
        while self.ms < end:
            if self.process:
                self.command("run %d" % (end - self.ms))
            elif self.ms < self.wakeup * 1000 <= end:
                self.ms = self.wakeup * 1000
                self.start()
            else:
                self.ms = end

    def send(self, message):
        if self.connected: self.command("msg " + encode(message))

    def button(self, name, down):
        self.command(("down " if down else "up ") + name)

    def shot(self, name):
        self.command("screen")
        return self.screen

    def connect(self, connected):
        self.connected = connected
        self.command("connected %d" % connected)
