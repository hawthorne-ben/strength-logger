"""Plays the phone's part against the watchapp running in the gabbro emulator.

Run after `pebble install --emulator gabbro`:
  ~/.local/share/uv/tools/pebble-tool/bin/python test/emulator_test.py <screenshot dir> [section...]

Sections: sets, hold, restart, phone, edit, steps, guess, close, ends. All of them take several minutes, so
name the ones a change could break.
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
PUSH, DONE, ACK, HELLO, UPDATE, UPDATE_ACK, FINISH = 1, 2, 3, 4, 5, 6, 7
REPS_DONE, REST_START, REST_TARGET, STARTED, LEFT, WORKOUT, USUAL = 4, 5, 6, 7, 8, 9, 90
TYPE, SEQ, COUNT, TS, SET_ID, NAME, LABEL, TARGET, REST, WEIGHT, REPS, BEST = 0, 1, 2, 3, 10, 20, 30, 40, 50, 60, 70, 80
OUT, SECTIONS = sys.argv[1], sys.argv[2:]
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

def tap(button="select", held=0.1):
    key = getattr(QemuButton.Button, button.capitalize())
    send_data_to_qemu(pebble.transport, QemuButton(state=key))
    time.sleep(held)
    send_data_to_qemu(pebble.transport, QemuButton(state=0))

def press(button="select"):
    time.sleep(1.8)  # longer than the app's input cooldown
    tap(button)
    time.sleep(0.8)

def hold(button):
    time.sleep(1.8); tap(button, held=1.5); time.sleep(0.8)

def finish():
    hold("select"); press(); press()  # stop the clock, confirm the reps, skip how many were left

def launch():
    pebble.send_packet(AppRunState(data=AppRunStateStart(uuid=APP)))
    time.sleep(2)

def quit_app():
    pebble.send_packet(AppRunState(data=AppRunStateStop(uuid=APP)))
    time.sleep(2)

def make(name, n, total, weight, reps, rest):
    return (str(uuid.uuid4()), name, "Set %d of %d" % (n, total), weight, reps, rest)

seq = int(time.time())
def push(sets, headline="", detail="", at=None, rest_start=0, target=0, started=0, best=0, workout=0, usual=0):
    global seq
    if at is None:
        seq += 1
    msg = {TYPE: Uint8(PUSH), SEQ: Int32(at or seq), COUNT: Uint8(len(sets[:4])),
           REST_START: Uint32(rest_start), REST_TARGET: Uint16(target), STARTED: Uint32(started),
           WORKOUT: Uint32(workout), USUAL: Uint16(usual)}
    for i, (sid, name, label, weight, reps, rest) in enumerate(sets[:4]):
        msg.update({SET_ID + i: CString(sid), NAME + i: CString(name), LABEL + i: CString(label),
                    WEIGHT + i: Int32(round(weight * 100)), REPS + i: Int32(reps), REST + i: Uint16(rest),
                    BEST + i: Int32(round(best * 100) if weight else -best)})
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

def wanted(section):
    return not SECTIONS or section in SECTIONS

if wanted("sets"):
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

    hold("select"); shot("2b_check")
    check("holding Select asks for the reps before logging", not done_ids())
    push([a, b, c, d, e], started=began)
    press("back"); hold("down"); shot("2c_resumed"); time.sleep(1); hold("select"); stopped = time.time() - 1.3
    press("down"); press("down"); shot("2d_missed"); press("up"); time.sleep(2); press(); shot("2e_left")
    press("up"); press("up"); shot("2f_left_3"); hold("down"); shot("2g_back_to_reps")
    press(); press("down"); press("down"); check("nothing is logged until it is all answered", not done_ids())
    press(); shot("3_rest")
    check("the last press logs it, with both times, after undoing the first finish",
          done(a[0])[STARTED] == began and abs(done(a[0])[TS] - stopped) < 3)
    check("a missed rep is logged without changing the plan", done(a[0])[REPS_DONE] == 7 and numbers(done(a[0])) is None)
    check("so are the reps left, forgetting an undone answer", done(a[0])[LEFT] == 1)
    time.sleep(6)
    check("unacknowledged set is resent", done_ids().count(a[0]) >= 2)
    ack(a[0]); edited = (b[0], b[1], b[2], 145, 6, b[5])
    rest = dict(rest_start=done(a[0])[TS], target=90)
    push([edited, c, d, e], **rest); push([a], at=seq - 1); shot("4_edited")

    # A start by mistake.
    inbox.clear(); press(); press("back"); check("Back does nothing while lifting", len(starts()) and all(t for _, t in starts()))
    hold("down"); shot("5_cancelled")
    check("holding Down cancels a start", [t > 0 for _, t in starts()][-1:] == [False] and not done_ids())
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

if wanted("hold"):
    # During a set, Select and Down only count once held for a second.
    o, p = make("Bench Press", 1, 2, 135, 8, 60), make("Bench Press", 2, 2, 135, 8, 60)
    push([o, p]); inbox.clear(); time.sleep(1.8); tap(held=1.5); time.sleep(0.8)
    check("holding the press that starts a set doesn't finish it", len(starts()) == 1 and starts()[0][1] > 0)
    ack_start(*starts()[0])
    inbox.clear()
    for button in ("select", "down"):
        tap(button); time.sleep(0.5); tap(button, held=0.7); time.sleep(0.5)
    time.sleep(1); shot("23_still_lifting"); check("letting go early does nothing", not inbox)
    hold("down"); check("holding Down takes the start back", [t for _, t in starts()][-1:] == [0])
    ack_start(o[0], 0); press(); inbox.clear()
    tap(held=3); time.sleep(0.8); shot("23_held_on")
    check("holding Select on doesn't confirm the reps as well", not done_ids())
    press(); press(); check("then the set is logged as usual", done_ids()[:1] == [o[0]]); ack(o[0])

if wanted("restart"):
    # Persistence: quit in the middle of a set, then finish it and quit again.
    e = make("Pull-up", 1, 3, 0, 8, 60); push([e]); inbox.clear(); press(); quit_app(); launch(); hold("select")
    press("down"); quit_app(); launch(); shot("8b_check_after_restart"); press(); press()
    check("a set survives leaving the app", starts()[0][1] == done(e[0])[STARTED] > 0 and done(e[0])[REPS_DONE] == 7)
    check("how many were left can be skipped", LEFT not in done(e[0]))
    inbox.clear(); quit_app(); launch(); time.sleep(1)
    check("queued set survives an app restart", e[0] in done_ids())
    ack(e[0]); push([], "Workout done", "12,480 lb"); shot("8_over")

if wanted("phone"):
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
    m = make("Squat", 1, 2, 225, 5, 60); push([m]); inbox.clear(); press(); hold("select"); press("down"); push([], "Workout done")
    check("a set still being checked is logged if the phone moves on", done(m[0])[REPS_DONE] == 4)
    ack(m[0])

if wanted("edit"):
    # Changing the plan, like setting a stove clock.
    h, i, j, k = make("Overhead Press", 1, 3, 95, 10, 90), make("Overhead Press", 2, 3, 95, 10, 90), make("Overhead Press", 3, 3, 85, 10, 90), make("Dip", 1, 1, 0, 8, 60)
    sets = [h, i, j, k]
    push(sets); inbox.clear()
    press("down"); check("Down does nothing before a set", not inbox)
    press("up"); shot("11_edit_weight")
    for _ in range(4): tap("up"); time.sleep(0.4)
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
    press("up"); tap("up"); time.sleep(0.4); press("back"); time.sleep(1)
    check("Back does nothing while editing", len(inbox) == n)
    press(); press()
    check("so Select still saves", edits()[-1] == (h[0], 110, 9))
    press(); finish()
    check("the finished set carries an unconfirmed plan", numbers(done(h[0])) == (110, 9))
    ack(h[0]); shot("16_next_set"); press("up"); shot("16b_edit_resting"); press(); press(); press(); finish()
    check("the next set keeps its own numbers", numbers(done(i[0])) is None and done(i[0])[REPS_DONE] == 10)
    ack(i[0]); inbox.clear(); press("up"); tap("up"); time.sleep(0.5); press()
    check("nor do the ones after it change", edits()[-1] == (j[0], 87.5, 10))
    press(); press("back"); quit_app(); inbox.clear(); launch()
    check("an edit survives leaving the app", edits()[-1:] == [(j[0], 87.5, 10)])
    push([k]); shot("17_bodyweight"); press("up"); shot("19_bodyweight_weight"); tap("down"); time.sleep(0.4); tap("up"); time.sleep(0.5); press()
    check("the weight stops at zero", edits()[-1] == (k[0], 1, 8))
    press(); ack_edit(k[0], 1, 8)
    push([make("Romanian Deadlift", 1, 3, 122.5, 10, 90)]); shot("20_wide"); press("up"); shot("20b_wide_edit"); press(); press()

if wanted("steps"):
    def stepped(weight, *buttons):
        s = make("Curl", 1, 1, weight, 10, 60); push([s]); press("up")
        for x in buttons: tap(x); time.sleep(0.4)
        press(); got = edits()[-1]; press(); ack_edit(*got)
        return got[1] if got[0] == s[0] else None
    steps = {(20, "up"): 21, (24, "up", "up"): 27.5, (25, "down"): 24, (95, "up", "up", "up"): 105, (100, "down"): 97.5,
             (185, "down"): 180, (122.5, "up", "up"): 127.5, (17.5, "up"): 20}
    got = {x: stepped(*x) for x in steps}
    check("steps follow the weight: %s" % [v for x, v in got.items() if v != steps[x]], got == steps)

if wanted("guess"):
    def guessed(weight, reps, best, *buttons):
        s = make("Row", 1, 1, weight, reps, 60); push([s], best=best); inbox.clear(); press(); hold("select")
        press(); shot("22_guess_%g_%d_%d" % (weight, reps, best))
        for x in buttons: press(x)
        press(); got = done(s[0]).get(LEFT); ack(s[0])
        return got
    guesses = {(145, 8, 193.33): 2, (165, 10, 209): 0, (165, 3, 209): 4, (165, 8, 220, "down"): 1, (165, 8, 0): None,
               (0, 18, 20): 2}
    got = {x: guessed(*x) for x in guesses}
    check("the reps left are guessed: %s" % {x: v for x, v in got.items() if v != guesses[x]}, got == guesses)
    u = make("Row", 1, 1, 165, 8, 60); push([u], best=220); inbox.clear(); press(); hold("select"); press(); push([], "Workout done")
    check("a guess nobody confirmed isn't logged", LEFT not in done(u[0])); ack(u[0])

    w = (str(uuid.uuid4()), "Squat", "Warm-up", 95, 5, 60); push([w]); inbox.clear(); press(); hold("select"); press()
    check("a warm-up isn't asked how many were left", done_ids()[:1] == [w[0]] and LEFT not in done(w[0]))
    ack(w[0])
    push([make("Single Arm Cable Row Wide", 10, 10, 1002.5, 12, 90)]); shot("21_widest"); press(); hold("select"); press("down"); shot("21b_widest_check")

if wanted("close"):
    stopped = []
    pebble.register_endpoint(AppRunState, lambda p: stopped.append(p) if isinstance(p.data, AppRunStateStop) and p.data.uuid == APP else None)
    q, r = make("Squat", 1, 2, 225, 5, 8), make("Squat", 2, 2, 225, 5, 8)
    push([q, r]); time.sleep(1); push([], "All sets done"); time.sleep(1)
    check("the app stays open while the workout does", not stopped)
    push([]); time.sleep(2); check("it closes when the workout ends", len(stopped) == 1)
    inbox.clear(); launch(); push([]); time.sleep(2)
    check("it can be opened without a workout", any(m.get(TYPE) == HELLO for m in inbox) and len(stopped) == 1)
    push([q, r]); inbox.clear(); press(); hold("select"); push([]); time.sleep(2)
    check("a set the phone hasn't got keeps it open", done_ids()[:1] == [q[0]] and len(stopped) == 1)
    ack(q[0]); time.sleep(2); check("until it has", len(stopped) == 2)
    inbox.clear(); time.sleep(12); check("the rest doesn't open it again", not inbox)
    launch()

if wanted("ends"):
    # The warm-up before the first set and the cooldown after the last.
    t, u = make("Bench Press", 1, 2, 135, 8, 60), make("Bench Press", 2, 2, 135, 8, 60)
    def finishes():
        return [(m[WORKOUT], m[TS]) for m in inbox if m.get(TYPE) == FINISH]

    began = int(time.time()) - 300
    push([t, u], workout=began, usual=480); shot("30_warmup")
    push([t, u], workout=began - 400, usual=480); shot("31_past_usual")
    push([t, u], workout=began); shot("32_no_usual")
    push([make("Single Arm Cable Row Wide", 1, 2, 102.5, 12, 60)], workout=began, usual=1200); shot("33_wide")
    push([t, u], workout=began, usual=480); press("up"); shot("34_edit"); press(); press()
    inbox.clear(); press(); check("the first set ends the warm-up", len(starts()) >= 1); shot("35_lifting")
    hold("down"); shot("36_warmup_again"); ack_start(t[0], 0)
    press(); finish(); ack(t[0]); press(); finish(); shot("37_waiting")
    push([], "12,480 lb, 52m", "last 11,860 lb, 49m", rest_start=done(u[0])[TS], workout=began)
    ack(u[0]); shot("38_cooldown")
    inbox.clear(); press(); press("down"); hold("down"); press("back")
    check("only holding Select ends the workout", not inbox)
    hold("select"); shot("39_finishing")
    check("which tells the phone which one and when", finishes()[0][0] == began and abs(finishes()[0][1] - time.time()) < 8)
    push([], "12,480 lb, 52m", "last 11,860 lb, 49m", rest_start=int(time.time()) - 60, workout=began)
    time.sleep(6); check("it keeps asking", len(finishes()) >= 2)
    push([u], rest_start=int(time.time()) - 60, target=90, workout=began); inbox.clear(); time.sleep(14)
    check("unless there is a set to do again", not finishes()); shot("40_set_added")
    push([], "112,480 lb, 1h 52m", "last 111,860 lb, 1h 49m", rest_start=int(time.time()) - 600, workout=began); shot("41_widest_cooldown")
    push([], "12,480 lb, 52m", "", rest_start=int(time.time()) - 600, workout=began); shot("42_first_time")

push([], "Workout done", "12,480 lb")
print("%d failed" % check.failed, flush=True)
os._exit(1 if check.failed else 0)
