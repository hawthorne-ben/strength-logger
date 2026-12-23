"""The watchapp in an emulator, after `pebble install --emulator PLATFORM`. Needs the Python of pebble-tool."""
import json, os, subprocess, tempfile, time, uuid, warnings
warnings.filterwarnings("ignore")
from libpebble2.communication import PebbleConnection
from libpebble2.communication.transports.websocket import WebsocketTransport
from libpebble2.communication.transports.qemu.protocol import QemuButton
from libpebble2.protocol.apps import AppRunState, AppRunStateStart, AppRunStateStop
from libpebble2.services.appmessage import AppMessageService, CString, Int32, Uint8, Uint16, Uint32
from pebble_tool.commands.emucontrol import send_data_to_qemu

APP = uuid.UUID("436f93b1-8204-4e78-be48-cb7a03910060")
KINDS = {"str": CString, "i32": Int32, "u8": Uint8, "u16": Uint16, "u32": Uint32}


class Emulator:
    real = True
    now = staticmethod(time.time)
    sleep = staticmethod(time.sleep)

    def __init__(self, pictures, platform):
        self.pictures, self.platform, self.inbox, self.closed = pictures, platform, [], []
        state = json.load(open(os.path.join(tempfile.gettempdir(), "pb-emulator.json")))
        port = next(iter(state[platform].values()))["pypkjs"]["port"]
        self.pebble = PebbleConnection(WebsocketTransport("ws://localhost:%d/" % port))
        self.pebble.connect()
        self.pebble.run_async()
        self.messages = AppMessageService(self.pebble)
        self.messages.register_handler("appmessage", lambda tx, app, data: self.inbox.append(data))
        self.pebble.register_endpoint(AppRunState, self.run_state)

    def run_state(self, packet):
        if isinstance(packet.data, AppRunStateStop) and packet.data.uuid == APP: self.closed.append(time.time())

    def start(self):
        self.pebble.send_packet(AppRunState(data=AppRunStateStart(uuid=APP)))

    def stop(self):
        self.pebble.send_packet(AppRunState(data=AppRunStateStop(uuid=APP)))

    def send(self, message):
        self.messages.send_message(APP, {key: KINDS[kind](value) for key, (kind, value) in message.items()})

    def button(self, name, down):
        send_data_to_qemu(self.pebble.transport, QemuButton(state=getattr(QemuButton.Button, name.capitalize()) if down else 0))

    def shot(self, name):
        subprocess.run(["pebble", "screenshot", "--no-open", os.path.join(self.pictures, name + ".png"), "--emulator", self.platform],
                       env=dict(os.environ, PYTHONWARNINGS="ignore"), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def close(self):
        os._exit(1 if self.failed else 0)  # its threads would keep going
