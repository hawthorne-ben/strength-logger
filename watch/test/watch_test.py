"""Plays the phone's part against the watchapp.

  python3 test/watch_test.py [section...]        compiled for this computer, in seconds, for every watch at once
  python3 test/watch_test.py --on PLATFORM [section...]        for one of them
  ~/.local/share/uv/tools/pebble-tool/bin/python test/watch_test.py --emulator PLATFORM DIR [section...]

The last runs on the real firmware and puts pictures in DIR, but in real time, so it does only `smoke` unless told
otherwise. The others compare what each screen says with screens.txt, which --update writes again. All watches say
the same, except for lines there that start with "bw", which are for black and white.
"""
import os, random, re, subprocess, sys, uuid
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "host"))
sys.dont_write_bytecode = True

PUSH, DONE, ACK, HELLO, UPDATE, UPDATE_ACK, FINISH = 1, 2, 3, 4, 5, 6, 7
REPS_DONE, REST_START, REST_TARGET, STARTED, LEFT, WORKOUT, USUAL = 4, 5, 6, 7, 8, 9, 90
TYPE, SEQ, COUNT, TS, SET_ID, NAME, LABEL, TARGET, REST, WEIGHT, REPS, BEST, CLIMB = 0, 1, 2, 3, 10, 20, 30, 40, 50, 60, 70, 80, 100

args = sys.argv[1:]
if args[:1] == ["--emulator"]:
    from emulator import Emulator
    watch, args = Emulator(args[2], args[1]), args[3:] or ["smoke"]
elif args[:1] == ["--on"]:
    from host import Host
    PLATFORM, args = args[1], args[2:]
    watch = Host(PLATFORM)
else:
    # Each on its own, and all of the output only for the first and for those that fail.
    from host import PLATFORMS
    def run(platform): return subprocess.Popen([sys.executable, __file__, "--on", platform, *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    runs, failed = {} if "--update" in args else {p: run(p) for p in PLATFORMS}, False
    for i, platform in enumerate(PLATFORMS):
        process = runs.get(platform) or run(platform)  # one after the other if they write screens.txt
        out = process.communicate()[0]
        if i == 0 or process.returncode: print(out, end="")
        print("%s: %s" % (platform, "failed" if process.returncode else "passed"), flush=True)
        failed |= process.returncode != 0
    sys.exit(failed)
UPDATE_SCREENS = "--update" in args
SECTIONS = [a for a in args if a != "--update"]
SCREENS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "screens.txt")
screens = dict(line.rstrip("\n").split(": ", 1) for line in open(SCREENS)) if os.path.exists(SCREENS) else {}
sleep = watch.sleep
inbox = watch.inbox

def now():
    return int(watch.now())

def shot(name):
    says = watch.shot(name)
    if watch.real: return
    own = "bw " + name if watch.black_and_white else name
    if UPDATE_SCREENS and own != name: screens.pop(own, None)
    expected = screens.get(own, screens.get(name))
    if UPDATE_SCREENS and (PLATFORM == "gabbro" or own != name and not same(expected, says)): screens[own] = says
    elif not same(expected, says): check("the screen %s says\n        %s\n  not   %s" % (name, says, expected), False)

def same(a, b):
    """A bar has fewer pixels than a ring has degrees, so it can be a percent off."""
    if not a or not b: return a == b
    ring = r"ring (\d+)%"
    x, y = re.search(ring, a), re.search(ring, b)
    close = abs(int(x[1]) - int(y[1])) <= (PLATFORM != "gabbro") if x and y else x == y
    return close and re.sub(ring, "", a) == re.sub(ring, "", b)

def tap(button="select", held=0.1):
    watch.button(button, True)
    sleep(held)
    watch.button(button, False)

def press(button="select"):
    sleep(1.8)  # longer than the app's input cooldown
    tap(button)
    sleep(0.8)

def hold(button):
    sleep(1.8); tap(button, held=1.5); sleep(0.8)

def finish():
    hold("select"); press(); press()  # stop the clock, confirm the reps, skip how many were left

def launch():
    watch.start()
    sleep(2)

def quit_app():
    watch.stop()
    sleep(2)

def make(name, n, total, weight, reps, rest):
    return (str(uuid.uuid4()), name, "Set %d of %d" % (n, total), weight, reps, rest)

seq = now()
def push(sets, headline="", detail="", at=None, rest_start=0, target=0, started=0, best=0, workout=0, usual=0, climb=0):
    global seq
    if at is None:
        seq += 1
    msg = {TYPE: ("u8", PUSH), SEQ: ("i32", at or seq), COUNT: ("u8", len(sets[:4])),
           REST_START: ("u32", rest_start), REST_TARGET: ("u16", target), STARTED: ("u32", started),
           WORKOUT: ("u32", workout), USUAL: ("u16", usual)}
    for i, (sid, name, label, weight, reps, rest) in enumerate(sets[:4]):
        msg.update({SET_ID + i: ("str", sid), NAME + i: ("str", name), LABEL + i: ("str", label),
                    WEIGHT + i: ("i32", round(weight * 100)), REPS + i: ("i32", reps), REST + i: ("u16", rest),
                    BEST + i: ("i32", round(best * 100) if weight else -best),
                    CLIMB + i: ("u8", climb if label.startswith(("Climb", "Practice")) else 0)})
    if not sets:
        msg.update({NAME: ("str", headline), TARGET: ("str", detail)})
    watch.send(msg)
    sleep(1)

def ack(sid):
    watch.send({TYPE: ("u8", ACK), SET_ID: ("str", sid)})
    sleep(0.7)

def ack_start(sid, started):
    watch.send({TYPE: ("u8", UPDATE_ACK), SET_ID: ("str", sid), STARTED: ("u32", started)})
    sleep(0.7)

def ack_edit(sid, weight, reps):
    watch.send({TYPE: ("u8", UPDATE_ACK), SET_ID: ("str", sid),
                                WEIGHT: ("i32", round(weight * 100)), REPS: ("i32", reps)})
    sleep(0.7)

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

def wanted(section):
    """Whether to run it. Each starts without a workout, whatever the one before left behind."""
    if SECTIONS and section not in SECTIONS: return False
    print(section, flush=True)
    if not watch.real:
        watch.fresh()
        globals()["inbox"] = watch.inbox
        launch()
        return True
    for _ in range(8):  # opening the app makes it resend
        quit_app(); inbox.clear(); launch()
        left = [m for m in inbox if m.get(TYPE) in (DONE, UPDATE)]
        if not left: break
        for m in left:
            if m[TYPE] == DONE: ack(m[SET_ID])
            if STARTED in m and m[TYPE] == UPDATE: ack_start(m[SET_ID], m[STARTED])
            if REPS in m and m[TYPE] == UPDATE: ack_edit(m[SET_ID], *numbers(m))
    push([]); quit_app(); inbox.clear(); launch()
    return True

if wanted("smoke"):
    # What only the real firmware can show: that it runs there, and that the stand-in is right about messages,
    # buttons, timers and storage.
    check("sends HELLO on launch", any(m.get(TYPE) == HELLO for m in inbox))
    a, b = make("Bench Press", 1, 2, 135, 8, 60), make("Bench Press", 2, 2, 135, 8, 60)
    push([a, b], best=220); inbox.clear(); shot("smoke_1_ready"); press(); shot("smoke_2_lifting")
    tap(held=0.7); sleep(0.5); quit_app(); launch(); hold("select"); press("down"); shot("smoke_3_check")
    tap("up", held=0.9); shot("smoke_4_repeated"); press("down"); press(); shot("smoke_5_left"); press(); shot("smoke_6_rest")
    check("a set is logged, with its reps", done(a[0])[STARTED] == starts()[0][1] > 0 and done(a[0])[REPS_DONE] > 7)
    sleep(6); check("and resent", done_ids().count(a[0]) >= 2)
    ack(a[0]); n = len(watch.closed); push([]); sleep(2); check("it closes when the workout ends", len(watch.closed) == n + 1)
    launch()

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
    check("the start is timed", abs(began - now()) < 8)
    sleep(5)
    check("an unacknowledged start is resent", starts().count((a[0], began)) >= 2)
    push([a, b, c, d, e])  # sent before the phone heard about the start
    ack_start(a[0], began); n = len(inbox); push([a, b, c, d, e], started=began); sleep(8)
    check("radio is silent once acknowledged", len(inbox) == n)

    hold("select"); shot("2b_check")
    check("holding Select asks for the reps before logging", not done_ids())
    push([a, b, c, d, e], started=began)
    press("back"); hold("down"); shot("2c_resumed"); sleep(1); hold("select"); stopped = now() - 1.3
    press("down"); press("down"); shot("2d_missed"); press("up"); sleep(2); press(); shot("2e_left")
    press("up"); press("up"); shot("2f_left_3"); hold("down"); shot("2g_back_to_reps")
    press(); press("down"); press("down"); check("nothing is logged until it is all answered", not done_ids())
    press(); shot("3_rest")
    check("the last press logs it, with both times, after undoing the first finish",
          done(a[0])[STARTED] == began and abs(done(a[0])[TS] - stopped) < 3)
    check("a missed rep is logged without changing the plan", done(a[0])[REPS_DONE] == 7 and numbers(done(a[0])) is None)
    check("so are the reps left, forgetting an undone answer", done(a[0])[LEFT] == 1)
    sleep(6)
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
    press(); finish(); sleep(6); shot("6_overtime")
    press(); finish(); press(); finish(); sleep(1); shot("7_unanswered")
    check("later sets wait behind the unacknowledged one", not {c[0], d[0]} & set(done_ids()))
    sleep(8)
    for x in (b, c, d):
        if x[0] in done_ids(): ack(x[0])
        sleep(1.5)
    ids = [i for k, i in enumerate(done_ids()) if i not in done_ids()[:k]]
    check("queued sets arrive in order once the phone answers", ids == [b[0], c[0], d[0]])
    check("every queued set has its own start and finish",
          all(0 < done(x[0])[STARTED] < done(x[0])[TS] for x in (b, c, d)) and
          done(b[0])[TS] + 5 < done(c[0])[STARTED])

if wanted("hold"):
    # During a set, Select and Down only count once held for a second.
    o, p = make("Bench Press", 1, 2, 135, 8, 60), make("Bench Press", 2, 2, 135, 8, 60)
    push([o, p]); inbox.clear(); sleep(1.8); tap(held=1.5); sleep(0.8)
    check("holding the press that starts a set doesn't finish it", len(starts()) == 1 and starts()[0][1] > 0)
    ack_start(*starts()[0])
    inbox.clear()
    for button in ("select", "down"):
        tap(button); sleep(0.5); tap(button, held=0.7); sleep(0.5)
    sleep(1); shot("23_still_lifting"); check("letting go early does nothing", not inbox)
    hold("down"); check("holding Down takes the start back", [t for _, t in starts()][-1:] == [0])
    ack_start(o[0], 0); press(); inbox.clear()
    tap(held=3); sleep(0.8); shot("23_held_on")
    check("holding Select on doesn't confirm the reps as well", not done_ids())
    press(); press(); check("then the set is logged as usual", done_ids()[:1] == [o[0]]); ack(o[0])

if wanted("restart"):
    # Persistence: quit in the middle of a set, then finish it and quit again.
    e = make("Pull-up", 1, 3, 0, 8, 60); push([e]); inbox.clear(); press(); quit_app(); launch(); hold("select")
    press("down"); quit_app(); launch(); shot("8b_check_after_restart"); press(); press()
    check("a set survives leaving the app", starts()[0][1] == done(e[0])[STARTED] > 0 and done(e[0])[REPS_DONE] == 7)
    check("how many were left can be skipped", LEFT not in done(e[0]))
    inbox.clear(); quit_app(); launch(); sleep(1)
    check("queued set survives an app restart", e[0] in done_ids())
    ack(e[0]); push([], "Workout done", "12,480 lb"); shot("8_over")

if wanted("phone"):
    f, g = make("Squat", 1, 2, 225, 5, 60), make("Squat", 2, 2, 225, 5, 60)
    push([f, g]); sleep(1.8); inbox.clear()
    tap(); sleep(0.3); tap(); sleep(1)
    check("a double press starts a set without finishing it", starts() and not done_ids())
    ack_start(*starts()[0])

    # Sets can be started and stopped on the phone too.
    at = now()
    push([f, g], started=at - 30); inbox.clear(); finish()
    check("a set started on the phone can be finished on the watch", done(f[0])[STARTED] == at - 30)
    push([f, g], started=at - 30); sleep(0.5)
    ack(f[0]); push([g], rest_start=at - 100, target=60); shot("9_late_rest_from_phone")
    inbox.clear(); press(); finish(); ack_start(g[0], starts()[0][1])
    check("a push sent before the phone saw the set doesn't bring it back", starts()[0][0] == g[0] and done_ids()[:1] == [g[0]])
    ack(g[0]); push([g], rest_start=at - 3000, target=60); shot("10_long_ago")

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
    for _ in range(4): tap("up"); sleep(0.4)
    tap("down"); sleep(0.5)
    check("nothing is sent until it is saved", not inbox)
    press(); shot("12_edit_reps")
    check("Select saves the weight and moves to the reps", edits()[-1] == (h[0], 105, 10))
    push(sets); press("down"); shot("13_after_older_push"); press(); shot("14_edited")
    check("Select again saves the reps, without starting the set", edits()[-1] == (h[0], 105, 9) and not starts())
    n = len(edits()); sleep(16)
    check("an unacknowledged edit is resent, despite an older push", len(edits()) > n)
    ack_edit(h[0], 95, 10); sleep(1); n = len(inbox); sleep(16)
    check("an ack for older numbers doesn't settle it", len(inbox) > n)
    ack_edit(h[0], 105, 9); sleep(1); n = len(inbox); sleep(16)
    check("the right ack does", len(inbox) == n)
    press("up"); tap("up"); sleep(0.4); press("back"); sleep(1)
    check("Back does nothing while editing", len(inbox) == n)
    press(); press()
    check("so Select still saves", edits()[-1] == (h[0], 110, 9))
    press(); finish()
    check("the finished set carries an unconfirmed plan", numbers(done(h[0])) == (110, 9))
    ack(h[0]); shot("16_next_set"); press("up"); shot("16b_edit_resting"); press(); press(); press(); finish()
    check("the next set keeps its own numbers", numbers(done(i[0])) is None and done(i[0])[REPS_DONE] == 10)
    ack(i[0]); inbox.clear(); press("up"); tap("up"); sleep(0.5); press()
    check("nor do the ones after it change", edits()[-1] == (j[0], 87.5, 10))
    press(); press("back"); quit_app(); inbox.clear(); launch()
    check("an edit survives leaving the app", edits()[-1:] == [(j[0], 87.5, 10)])
    push([k]); shot("17_bodyweight"); press("up"); shot("19_bodyweight_weight"); tap("down"); sleep(0.4); tap("up"); sleep(0.5); press()
    check("the weight stops at zero", edits()[-1] == (k[0], 1, 8))
    press(); ack_edit(k[0], 1, 8)
    push([make("Romanian Deadlift", 1, 3, 122.5, 10, 90)]); shot("20_wide"); press("up"); shot("20b_wide_edit"); press(); press()

if wanted("steps"):
    def stepped(weight, *buttons):
        s = make("Curl", 1, 1, weight, 10, 60); push([s]); press("up")
        for x in buttons: tap(x); sleep(0.4)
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

    push([make("Single Arm Cable Row Wide", 10, 10, 1002.5, 12, 90)]); shot("21_widest"); press(); hold("select"); press("down"); shot("21b_widest_check")

if wanted("close"):
    stopped = watch.closed
    q, r = make("Squat", 1, 2, 225, 5, 8), make("Squat", 2, 2, 225, 5, 8)
    push([q, r]); sleep(1); push([], "All sets done"); sleep(1)
    check("the app stays open while the workout does", not stopped)
    push([]); sleep(2); check("it closes when the workout ends", len(stopped) == 1)
    inbox.clear(); launch(); push([]); sleep(2)
    check("it can be opened without a workout", any(m.get(TYPE) == HELLO for m in inbox) and len(stopped) == 1)
    push([q, r]); inbox.clear(); press(); hold("select"); push([]); sleep(2)
    check("a set the phone hasn't got keeps it open", done_ids()[:1] == [q[0]] and len(stopped) == 1)
    ack(q[0]); sleep(2); check("until it has", len(stopped) == 2)
    inbox.clear(); sleep(12); check("the rest doesn't open it again", not inbox)
    launch()

if wanted("ends"):
    # The warm-up before the first set and the cooldown after the last.
    t, u = make("Bench Press", 1, 2, 135, 8, 60), make("Bench Press", 2, 2, 135, 8, 60)
    def finishes():
        return [(m[WORKOUT], m[TS]) for m in inbox if m.get(TYPE) == FINISH]

    began = now() - 300
    push([t, u]); shot("29_before")
    if not watch.real: sleep(60); shot("29b_a_minute_later")
    push([t, u], workout=began, usual=480); shot("30_warmup")
    push([t, u], workout=began - 400, usual=480); shot("31_past_usual")
    push([t, u], workout=began); shot("32_no_usual")
    push([make("Single Arm Cable Row Wide", 1, 2, 102.5, 12, 60)], workout=began, usual=1200); shot("33_wide")
    push([t, u], workout=began, usual=480); press("up"); shot("34_edit"); press(); press()
    inbox.clear(); press(); check("the first set ends the warm-up", len(starts()) >= 1); shot("35_lifting")
    hold("down"); shot("36_warmup_again"); ack_start(t[0], 0)
    press(); finish(); ack(t[0]); press(); finish(); shot("37_waiting")
    push([], "All sets done", "Finish on your phone", rest_start=done(u[0])[TS], workout=began)
    ack(u[0]); shot("38_cooldown")
    inbox.clear(); press(); press("down"); hold("down"); press("back")
    check("only holding Select ends the workout", not inbox)
    hold("select"); shot("39_finishing")
    check("which tells the phone which one and when", finishes()[0][0] == began and abs(finishes()[0][1] - now()) < 8)
    push([], "All sets done", "Finish on your phone", rest_start=now() - 60, workout=began)
    sleep(6); check("it keeps asking", len(finishes()) >= 2)
    push([u], rest_start=now() - 60, target=90, workout=began); inbox.clear(); sleep(14)
    check("unless there is a set to do again", not finishes()); shot("40_set_added")
    push([], "All sets done", "Finish on your phone", rest_start=now() - 600, workout=now() - 46200); shot("41_widest_cooldown")
    push([], "All sets done", "Finish on your phone", rest_start=now() - 1900, workout=now() - 5000); shot("42_long_over")

if wanted("climb"):
    def climb(name, rank, n=1):
        return (str(uuid.uuid4())[:-2] + "f9", name, "Climb %d" % n, 0, rank, 180)
    def after(sid, steps=1):
        return sid[:-12] + "%012x" % ((int(sid[-12:], 16) + steps) % 16 ** 12)
    a, lift = climb("Bouldering", 5), make("Pull-Up", 1, 2, 0, 8, 60)
    push([a, lift], climb=1); inbox.clear(); shot("50_climb")
    press("up"); shot("51_grade"); tap("up"); sleep(0.5); press()
    check("Up goes straight to the grade", edits()[-1] == (a[0], 0, 6) and not starts())
    ack_edit(a[0], 0, 6)
    press(); shot("52_climbing"); hold("select"); shot("53_sent")
    press("up"); press("down"); shot("54_far_90"); press("down"); press("down"); shot("55_far_50"); press(); shot("55b_moderate"); press("down"); press("down"); shot("55c_hard"); press()
    check("how far, then how hard, with lists that end", (done(a[0])[LEFT], done(a[0])[REPS_DONE]) == (3 * 3 + 2, 6))
    b = after(a[0]); shot("56_next")
    press(); hold("select"); press("down"); press(); press("up"); shot("57_easy"); hold("down"); shot("57b_back_to_far"); press(); shot("57c_still_easy"); hold("down"); hold("down"); shot("58_step_back"); press("down"); press(); press(); press()
    press(); ack(a[0]); sleep(6)
    check("it goes on to the next climb by itself, at the same grade", (done(b)[LEFT], done(b)[REPS_DONE]) == (1, 5))

    # The third climb is under way, and the phone still has to hear about the second.
    c = after(a[0], 2)
    push([(b, "Bouldering", "Climb 2", 0, 6, 180), lift], climb=1); shot("59_still_climbing")
    inbox.clear(); ack(b); sleep(1)
    push([(c, "Bouldering", "Climb 3", 0, 5, 180), lift], climb=1); hold("select"); press(); press()
    check("an older push doesn't take it away", done(c)[STARTED] > 0 and done(c)[LEFT] == 1)
    ack(c); push([lift], climb=1); shot("60_lift"); inbox.clear(); press(); finish()
    check("the phone has the last word, and a lift is asked as ever", done(lift[0])[REPS_DONE] == 8)
    ack(lift[0])
    d = climb("Lead Climbing", 24); push([d], climb=2); shot("61_highest"); press("up"); tap("up"); sleep(0.5); press()
    press(); hold("select"); press(); press(); check("5.14d is the highest", done(d[0])[REPS_DONE] == 24); ack(d[0])
    push([climb("Top Rope", 0)], climb=2); shot("62_lowest"); push([climb("Top Rope", 12)], climb=2); press("up"); shot("63_rope_grade"); press()
    # The phone sends one more than the rank of the hardest hard send.
    def guess(name, kind, rank, best):
        x = climb(name, rank); push([x], climb=kind, best=-best); inbox.clear(); press(); hold("select"); press(); press(); ack(x[0]); return done(x[0])[LEFT]
    if not watch.real: check("the guess goes by how far under your limit it is", [guess("Bouldering", 1, r, 6) for r in (6, 5, 4, 3)] + [guess("Top Rope", 2, r, 17) for r in (15, 14, 12, 11)] == [2, 2, 1, 0] + [2, 1, 1, 0])

if wanted("yoga"):
    y, lift = (str(uuid.uuid4()), "Yoga", "Practice", 0, 45, 60), make("Pull-Up", 1, 2, 0, 8, 60)
    push([y], climb=3, started=now() - 4000, workout=now() - 4000); inbox.clear(); shot("64_yoga")
    hold("select"); shot("65_moderate"); press("up"); shot("66_easy")
    for _ in range(3): tap("down"); sleep(0.2)
    shot("67_hard"); press()
    check("one question after yoga, with a list that ends", done(y[0])[LEFT] == 2 and done(y[0])[TS] - done(y[0])[STARTED] >= 4000)
    shot("68_yoga_sent"); ack(y[0]); sleep(1)
    push([], "All sets done", "Finish on your phone", rest_start=now(), workout=now() - 4000); shot("69_yoga_done")
    z = (str(uuid.uuid4()), "Yoga", "Practice", 0, 45, 60)
    push([z, lift], climb=3); inbox.clear(); press("up"); tap("up"); sleep(0.5); press(); shot("6a_yoga_waiting")
    check("the minutes change by five", edits()[-1] == (z[0], 0, 50)); ack_edit(z[0], 0, 50)
    press(); hold("select"); press(); check("without more, it is moderate, and no other practice follows", done(z[0])[LEFT] == 1); shot("6b_after_yoga")
    ack(z[0])

# What follows needs a watch that can lose its phone, crash or be picked apart.

if not watch.real and wanted("away"):
    sets = [make("Squat", n, 8, 225, 5, 60) for n in range(1, 9)]
    push(sets); inbox.clear(); watch.connect(False); sleep(1); shot("70_no_phone")
    for _ in range(4): press(); finish()
    shot("71_four_to_sync"); check("nothing is sent without a phone", not inbox)
    watch.connect(True); sleep(1)
    got = []
    for x in sets[:4]: got += done_ids()[-1:]; ack(x[0])
    check("the sets arrive in order once it is back", got == [x[0] for x in sets[:4]])
    sleep(1); check("and then it asks for news", inbox[-1][TYPE] == HELLO)
    inbox.clear(); climbs = [(str(uuid.uuid4()), "Bouldering", "Climb 1", 0, 3, 60)]
    push(climbs, climb=1); watch.connect(False)
    for _ in range(5): press(); hold("select"); press(); press()
    watch.buzzes.clear(); press(); hold("select"); shot("72_full")
    check("a sixth set has to wait, and four buzzes say so", watch.buzzes[-1:] == [[45, 60, 45, 60, 45, 60, 45]] and not inbox)

if not watch.real and wanted("rest"):
    a, b = make("Squat", 1, 2, 225, 5, 60), make("Squat", 2, 2, 225, 5, 60)
    push([a, b]); press(); finish(); ack(a[0]); watch.buzzes.clear()
    sleep(50); check("no buzz before the rest is up", not watch.buzzes)
    sleep(10); check("two at the end", watch.buzzes == [[220, 130, 220]])
    sleep(300); check("and no more after", len(watch.buzzes) == 1); shot("73_late")
    press(); finish(); push([b]); press(); finish(); ack(b[0]); ack(a[0])
    c = make("Squat", 3, 3, 225, 5, 60); push([c], rest_start=now(), target=60); quit_app(); watch.buzzes.clear()
    sleep(50); check("leaving the app in a rest", not watch.process)
    sleep(10); check("opens it again at the end, with the buzz", watch.process and watch.buzzes == [[220, 130, 220]])
    tap("back", held=0.1); press(); tap("select", held=0.5); watch.button("select", True); sleep(0.5); watch.command("focus 0"); sleep(2)
    watch.button("select", False); shot("74_notification")

class Phone:
    """Knows a workout, and answers as the real one does, if it hears the watch at all."""
    def __init__(self, chance, climbing):
        self.chance, self.seen, self.logged = chance, 0, {}
        names = ["Bouldering"] if climbing else ["Squat", "Bench Press"]
        self.climb = climbing
        self.sets = [(str(uuid.UUID(int=chance.getrandbits(128))), name, "Climb 1" if climbing else "Set %d of 3" % n, 0 if climbing else 135, 5, 60)
                     for name in names for n in ((1,) if climbing else (1, 2, 3))]
        self.started = {}

    def push(self):
        left = [s for s in self.sets if s[0] not in self.logged]
        last = max((m[TS] for m in self.logged.values()), default=0)
        push(left, *([] if left else ["Workout done"]), rest_start=last, target=60 if left and last else 0, workout=1,
             started=self.started.get(left[0][0], 0) if left else 0, climb=self.climb)

    def listen(self):
        heard, self.seen = watch.inbox[self.seen:], len(watch.inbox)
        for m in heard:
            if not watch.connected or self.chance.random() < 0.2: continue  # lost
            if m[TYPE] == DONE:
                before = self.logged.setdefault(m[SET_ID], m)
                if before != m: check("a set is logged once, as it was: %s, then %s" % (before, m), False)
                if self.climb and len(self.logged) == len(self.sets):
                    last = self.sets[-1]; self.sets.append((next_climb(last[0]), last[1], "Climb %d" % (len(self.sets) + 1)) + last[3:])
                ack(m[SET_ID])
            elif m[TYPE] == UPDATE:
                if STARTED in m: self.started[m[SET_ID]] = m[STARTED]; ack_start(m[SET_ID], m[STARTED])
                if REPS in m: ack_edit(m[SET_ID], *numbers(m))
            if self.chance.random() < 0.8: self.push()

def next_climb(sid):
    return sid[:-12] + "%012x" % ((int(sid[-12:], 16) + 1) % 16 ** 12)

if not watch.real and wanted("random"):
    # A wrist that presses anything, a phone that comes and goes, and an app that is killed at any write. Whatever
    # happens, what was logged on the watch arrives once, and then it goes quiet.
    runs = 100
    logged = 0
    answers = ("] | left", "[Easy]", "[Moderate]", "[Hard]")
    for seed in range(runs):
        chance = random.Random(seed)
        watch.fresh(); inbox = watch.inbox; watch.start()
        phone = Phone(chance, climbing=seed % 3 == 0); phone.push()
        failed, answered = check.failed, 0
        for _ in range(60):
            what = chance.random()
            if not watch.process: watch.start()
            if what < 0.45:
                asked = any(x in watch.shot("") for x in answers)
                tap("select", chance.choice([0.1, 0.1, 1.3]))
                # The screen moving on is the watch's word that it has the set.
                if asked and watch.process and not any(x in watch.shot("") for x in answers): answered += 1
            elif what < 0.55: tap("down", chance.choice([0.1, 0.1, 1.3]))
            elif what < 0.62: tap("up", chance.choice([0.1, 0.9]))
            elif what < 0.65: tap("back")
            elif what < 0.69: watch.connect(not watch.connected)
            elif what < 0.72: watch.stop()
            elif what < 0.76: watch.command("die %d" % chance.randint(1, 8))
            elif what < 0.8: phone.push()
            else: sleep(chance.choice([0.3, 2, 2, 30]))
            sleep(chance.choice([0, 0.2, 0.6, 2]))
            phone.listen()
        if not watch.process: watch.start()
        watch.command("die 0"); watch.connect(True)
        for _ in range(80): sleep(15); phone.listen()
        phone.push(); sleep(1); n = len(watch.inbox); sleep(300)
        if len(phone.logged) < answered: check("%d sets were logged on the watch, and %d arrived" % (answered, len(phone.logged)), False)
        ok = len(watch.inbox) == n and all(m[STARTED] <= m[TS] for m in phone.logged.values()) and len(phone.logged) <= len(phone.sets)
        if not ok or check.failed > failed: check("random run %d" % seed, False); break
        logged += len(phone.logged)
    check("%d random workouts, %d sets: each arrives once, then it goes quiet" % (runs, logged), logged > runs)

if UPDATE_SCREENS:
    with open(SCREENS, "w") as f: f.writelines("%s: %s\n" % x for x in screens.items())
print("%d failed" % check.failed, flush=True)
watch.failed = check.failed
watch.close()
sys.exit(1 if check.failed else 0)
