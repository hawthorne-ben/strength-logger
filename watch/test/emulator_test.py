"""Plays the phone's part against the watchapp running in the gabbro emulator.

Run after `pebble install --emulator gabbro`:
  ~/.local/share/uv/tools/pebble-tool/bin/python test/emulator_test.py <screenshot dir>
"""
import json, os, subprocess, sys, tempfile, time, uuid, warnings
warnings.filterwarnings("ignore")
from libpebble2.communication import PebbleConnection
from libpebble2.communication.transports.websocket import WebsocketTransport
from libpebble2.protocol.apps import AppRunState, AppRunStateStart, AppRunStateStop
from libpebble2.communication.transports.qemu.protocol import QemuButton
from pebble_tool.commands.emucontrol import send_data_to_qemu
from libpebble2.services.appmessage import AppMessageService, CString, Int32, Uint8, Uint16, Uint32

APP = uuid.UUID("436f93b1-8204-4e78-be48-cb7a03910060")
PUSH, DONE, ACK, HELLO, UPDATE, UPDATE_ACK = 1, 2, 3, 4, 5, 6
REPS_DONE, REST_START, REST_TARGET, STARTED = 4, 5, 6, 7
TYPE, SEQ, COUNT, TS, SET_ID, NAME, LABEL, TARGET, REST, WEIGHT, REPS = 0, 1, 2, 3, 10, 20, 30, 40, 50, 60, 70
OUT = sys.argv[1]
ENV = dict(os.environ, PYTHONWARNINGS="ignore")

state = json.load(open(os.path.join(tempfile.gettempdir(), "pb-emulator.json")))
port = next(iter(state["gabbro"].values()))["pypkjs"]["port"]
pebble = PebbleConnection(WebsocketTransport("ws://localhost:%d/" % port))
pebble.connect()
pebble.run_async()
messages = AppMessageService(pebble)
inbox = []
messages.register_handler("appmessage", lambda tx, app, data: inbox.append(data))

def tool(*args):
    subprocess.run(["pebble", *args, "--emulator", "gabbro"], env=ENV, check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

def shot(name):
    tool("screenshot", "--no-open", os.path.join(OUT, name + ".png"))

def tap(button="select"):
    key = getattr(QemuButton.Button, button.capitalize())
    send_data_to_qemu(pebble.transport, QemuButton(state=key))
    time.sleep(0.1)
    send_data_to_qemu(pebble.transport, QemuButton(state=0))

def press(button="select"):
    time.sleep(1.8)  # longer than the app's input cooldown
    tap(button)
    time.sleep(0.8)

def finish():
    press(); press()  # stop the clock, then confirm the reps

def launch():
    pebble.send_packet(AppRunState(data=AppRunStateStart(uuid=APP)))
    time.sleep(2)

def quit_app():
    pebble.send_packet(AppRunState(data=AppRunStateStop(uuid=APP)))
    time.sleep(2)

def make(name, n, total, weight, reps, rest):
    return (str(uuid.uuid4()), name, "Set %d of %d" % (n, total), weight, reps, rest)

seq = int(time.time())
def push(sets, headline="", detail="", at=None, rest_start=0, target=0, started=0):
    global seq
    if at is None:
        seq += 1
    msg = {TYPE: Uint8(PUSH), SEQ: Int32(at or seq), COUNT: Uint8(len(sets[:4])),
           REST_START: Uint32(rest_start), REST_TARGET: Uint16(target), STARTED: Uint32(started)}
    for i, (sid, name, label, weight, reps, rest) in enumerate(sets[:4]):
        msg.update({SET_ID + i: CString(sid), NAME + i: CString(name), LABEL + i: CString(label),
                    WEIGHT + i: Int32(round(weight * 100)), REPS + i: Int32(reps), REST + i: Uint16(rest)})
    if not sets:
        msg.update({NAME: CString(headline), TARGET: CString(detail)})
    messages.send_message(APP, msg)
    time.sleep(1)

def ack(sid):
    messages.send_message(APP, {TYPE: Uint8(ACK), SET_ID: CString(sid)})
    time.sleep(0.7)

def ack_start(sid, started):
    messages.send_message(APP, {TYPE: Uint8(UPDATE_ACK), SET_ID: CString(sid), STARTED: Uint32(started)})
    time.sleep(0.7)

def ack_edit(sid, weight, reps):
    messages.send_message(APP, {TYPE: Uint8(UPDATE_ACK), SET_ID: CString(sid),
                                WEIGHT: Int32(round(weight * 100)), REPS: Int32(reps)})
    time.sleep(0.7)

def starts():
    return [(m[SET_ID], m[STARTED]) for m in inbox if m.get(TYPE) == UPDATE and STARTED in m]

def numbers(m):
    return (m[WEIGHT] / 100, m[REPS]) if REPS in m else None

def edits():
    return [(m[SET_ID],) + numbers(m) for m in inbox if m.get(TYPE) == UPDATE and REPS in m]

def done(sid):
    return [m for m in inbox if m.get(TYPE) == DONE and m[SET_ID] == sid][0]

def done_ids():
    return [m[SET_ID] for m in inbox if m.get(TYPE) == DONE]

def check(label, ok):
    print(("PASS  " if ok else "FAIL  ") + label, flush=True)
    if not ok:
        check.failed += 1
check.failed = 0

# Clear out anything an interrupted run left behind. Opening the app makes it resend.
for _ in range(8):
    quit_app(); inbox.clear(); launch()
    left = [m for m in inbox if m.get(TYPE) in (DONE, UPDATE)]
    if not left: break
    for m in left:
        if m[TYPE] == DONE: ack(m[SET_ID])
        if STARTED in m and m[TYPE] == UPDATE: ack_start(m[SET_ID], m[STARTED])
        if REPS in m and m[TYPE] == UPDATE: ack_edit(m[SET_ID], *numbers(m))
push([]); quit_app(); inbox.clear(); launch()
check("sends HELLO on launch", any(m.get(TYPE) == HELLO for m in inbox))

a = make("Bench Press", 3, 4, 135, 8, 90)
b = make("Bench Press", 4, 4, 135, 8, 5)
c = make("Romanian Deadlift", 1, 3, 185, 10, 60)
d = make("Incline DB Press", 1, 3, 50, 12, 60)
e = make("Pull-up", 1, 3, 0, 8, 60)
push([a, b, c, d, e]); shot("1_ready")

press(); shot("2_lifting")
check("the first press starts the set and logs nothing", [i for i, _ in starts()][:1] == [a[0]] and not done_ids())
began = starts()[0][1]
check("the start is timed", abs(began - time.time()) < 8)
time.sleep(5)
check("an unacknowledged start is resent", starts().count((a[0], began)) >= 2)
push([a, b, c, d, e])  # sent before the phone heard about the start
ack_start(a[0], began); n = len(inbox); push([a, b, c, d, e], started=began); time.sleep(8)
check("radio is silent once acknowledged", len(inbox) == n)

press(); stopped = time.time(); shot("2b_check")
check("the second press asks for the reps before logging", not done_ids())
push([a, b, c, d, e], started=began)
press("back"); shot("2c_resumed"); time.sleep(1); press(); stopped = time.time()
press("down"); press("down"); shot("2d_missed"); press("up"); time.sleep(2); press(); shot("3_rest")
check("the third press logs it, with both times",
      done(a[0])[STARTED] == began and abs(done(a[0])[TS] - stopped) < 3)
check("a missed rep is logged without changing the plan", done(a[0])[REPS_DONE] == 7 and numbers(done(a[0])) is None)
time.sleep(6)
check("unacknowledged set is resent", done_ids().count(a[0]) >= 2)
ack(a[0]); edited = (b[0], b[1], b[2], 145, 6, b[5])
rest = dict(rest_start=done(a[0])[TS], target=90)
push([edited, c, d, e], **rest); push([a], at=seq - 1); shot("4_edited")

# A start by mistake.
inbox.clear(); press(); press("back"); shot("5_cancelled")
check("Back cancels a start", [t > 0 for _, t in starts()][-1:] == [False] and not done_ids())
ack_start(b[0], 0)

# The phone goes quiet: it receives messages but never acknowledges them. (The
# emulator's emu-bt-connection does not reach the app, so a real loss of
# Bluetooth can only be tested on a watch.)
press(); finish(); time.sleep(6); shot("6_overtime")
press(); finish(); press(); finish(); time.sleep(1); shot("7_unanswered")
check("later sets wait behind the unacknowledged one", not {c[0], d[0]} & set(done_ids()))
time.sleep(8)
for x in (b, c, d):
    if x[0] in done_ids(): ack(x[0])
    time.sleep(1.5)
ids = [i for k, i in enumerate(done_ids()) if i not in done_ids()[:k]]
check("queued sets arrive in order once the phone answers", ids == [b[0], c[0], d[0]])
check("every queued set has its own start and finish",
      all(0 < done(x[0])[STARTED] < done(x[0])[TS] for x in (b, c, d)) and
      done(b[0])[TS] + 5 < done(c[0])[STARTED])

# Persistence: quit in the middle of a set, then finish it and quit again.
push([e]); inbox.clear(); press(); quit_app(); launch(); press()
press("down"); quit_app(); launch(); shot("8b_check_after_restart"); press()
check("a set survives leaving the app", starts()[0][1] == done(e[0])[STARTED] > 0 and done(e[0])[REPS_DONE] == 7)
inbox.clear(); quit_app(); launch(); time.sleep(1)
check("queued set survives an app restart", e[0] in done_ids())
ack(e[0]); push([], "Workout done", "12,480 lb"); shot("8_over")

f, g = make("Squat", 1, 2, 225, 5, 60), make("Squat", 2, 2, 225, 5, 60)
push([f, g]); time.sleep(1.8); inbox.clear()
tap(); time.sleep(0.3); tap(); time.sleep(1)
check("a double press starts a set without finishing it", starts() and not done_ids())
ack_start(*starts()[0])

# Sets can be started and stopped on the phone too.
now = int(time.time())
push([f, g], started=now - 30); inbox.clear(); finish()
check("a set started on the phone can be finished on the watch", done(f[0])[STARTED] == now - 30)
push([f, g], started=now - 30); time.sleep(0.5)
ack(f[0]); push([g], rest_start=now - 100, target=60); shot("9_late_rest_from_phone")
inbox.clear(); press(); finish(); ack_start(g[0], starts()[0][1])
check("a push sent before the phone saw the set doesn't bring it back", starts()[0][0] == g[0] and done_ids()[:1] == [g[0]])
ack(g[0]); push([g], rest_start=now - 3000, target=60); shot("10_long_ago")

# A phone that moves on while the reps are being checked.
m = make("Squat", 1, 2, 225, 5, 60); push([m]); inbox.clear(); press(); press(); press("down"); push([], "Workout done")
check("a set still being checked is logged if the phone moves on", done(m[0])[REPS_DONE] == 4)
ack(m[0])

# Changing the plan, like setting a stove clock.
h, i, j, k = make("Overhead Press", 1, 3, 95, 10, 90), make("Overhead Press", 2, 3, 95, 10, 90), make("Overhead Press", 3, 3, 85, 10, 90), make("Dip", 1, 1, 0, 8, 60)
sets = [h, i, j, k]
push(sets); inbox.clear()
press("down"); check("Down does nothing before a set", not inbox)
press("up"); shot("11_edit_weight")
for _ in range(3): tap("up"); time.sleep(0.4)
tap("down"); time.sleep(0.5)
check("nothing is sent until it is saved", not inbox)
press(); shot("12_edit_reps")
check("Select saves the weight and moves to the reps", edits()[-1] == (h[0], 105, 10))
push(sets); press("down"); shot("13_after_older_push"); press(); shot("14_edited")
check("Select again saves the reps, without starting the set", edits()[-1] == (h[0], 105, 9) and not starts())
n = len(edits()); time.sleep(16)
check("an unacknowledged edit is resent, despite an older push", len(edits()) > n)
ack_edit(h[0], 95, 10); time.sleep(1); n = len(inbox); time.sleep(16)
check("an ack for older numbers doesn't settle it", len(inbox) > n)
ack_edit(h[0], 105, 9); time.sleep(1); n = len(inbox); time.sleep(16)
check("the right ack does", len(inbox) == n)
press("up"); tap("up"); time.sleep(0.4); press("back"); time.sleep(6)
check("Back leaves without saving", len(inbox) == n)
press("up"); tap("up"); time.sleep(0.4); press(); press("back"); press("back")
check("a saved weight stays saved", edits()[-1] == (h[0], 110, 9))
press(); finish()
check("the finished set carries an unconfirmed plan", numbers(done(h[0])) == (110, 9))
ack(h[0]); shot("16_followed"); press("up"); shot("16b_edit_resting"); press("back"); press(); finish()
check("the next set follows, as it does on the phone, with nothing extra sent", numbers(done(i[0])) is None and done(i[0])[REPS_DONE] == 9)
ack(i[0]); inbox.clear(); press("up"); tap("up"); time.sleep(0.5); press()
check("a different weight doesn't follow", edits()[-1] == (j[0], 90, 9))
press("back"); press("back"); quit_app(); inbox.clear(); launch()
check("an edit survives leaving the app", edits()[-1:] == [(j[0], 90, 9)])
push([k]); shot("17_bodyweight"); press("up"); shot("19_bodyweight_weight"); tap("down"); time.sleep(0.4); tap("up"); time.sleep(0.5); press()
check("the weight stops at zero", edits()[-1] == (k[0], 5, 8))
ack_edit(k[0], 5, 8)
push([make("Romanian Deadlift", 1, 3, 122.5, 10, 90)]); shot("20_wide"); press("up"); shot("20b_wide_edit"); press("back")
push([make("Single Arm Cable Row Wide", 10, 10, 1002.5, 12, 90)]); shot("21_widest"); press(); press(); press("down"); shot("21b_widest_check")
push([], "Workout done", "12,480 lb")
print("%d failed" % check.failed, flush=True)
os._exit(1 if check.failed else 0)
