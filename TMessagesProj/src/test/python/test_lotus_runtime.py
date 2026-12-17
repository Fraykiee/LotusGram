import json
import re
import sys
import unittest
from types import SimpleNamespace
from unittest.mock import patch
from pathlib import Path

SRC = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(SRC / "main/python"))
from lotus_runtime import Guest


class Host:
    def __init__(self):
        self.calls = []

    def request(self, data):
        method, args = json.loads(data)
        self.calls.append((method, args))
        if method in ("getSetting", "getBoolSetting", "getIntSetting"):
            return json.dumps({"value": args[1]})
        if method == "selectedAccount":
            return '{"value":0}'
        return "{}"


class Plugins(unittest.TestCase):
    def load(self, source):
        host = Host()
        guest = Guest(host, "test")
        self.addCleanup(guest.release)
        guest.load(source, 1500)

        def call(name, *args):
            return json.loads(guest.invoke(json.dumps([name, args]), 220))

        hooks = call("@hooks")
        if "onLoad" in hooks:
            call("onLoad")
        if "settings" in hooks:
            self.assertIsInstance(call("settings"), list)
        return guest, call

    def test_echo(self):
        source = (SRC.parents[1] / "Tools/ExteraEcho.plugin").read_text("utf8")
        guest, call = self.load(source)
        msg = dict(account=0, dialogId=1, text=".echo hello", isCaption=False)
        result = call("onSendMessage", msg)
        self.assertEqual(result["text"], "Echo · hello")
        self.assertEqual(result["action"], "modify_final")
        self.assertEqual(call("onSendMessage", dict(msg, text="ignored"))["action"], "pass")
        guest.release()
        self.assertNotIn(guest.name, sys.modules)

    def test_extera_java_send(self):
        class Pre:
            def getClass(self):
                return SimpleNamespace(getSimpleName=lambda: "TL_messageEntityPre")

        classes = {
            "org.telegram.messenger.BuildVars": SimpleNamespace(BUILD_VERSION_STRING="1"),
            "org.telegram.tgnet.TLRPC$TL_messageEntityPre": Pre,
        }
        with patch.dict(sys.modules, {"java": SimpleNamespace(jclass=classes.__getitem__)}):
            guest, call = self.load("""
from base_plugin import BasePlugin, HookResult, HookStrategy
from org.telegram.messenger import BuildVars
from hook_utils import find_class

class Fetch(BasePlugin):
    def on_plugin_load(self):
        self.add_on_send_message_hook()

    def on_send_message_hook(self, account, params):
        params.message = "📱 " + BuildVars.BUILD_VERSION_STRING
        pre = find_class("org.telegram.tgnet.TLRPC$TL_messageEntityPre")()
        pre.offset, pre.length, pre.language = 0, len(params.message), ""
        params.entities = [pre]
        return HookResult(strategy=HookStrategy.SEND, params=params)
""")
            result = call("onSendMessage", dict(account=0, dialogId=1, text=".kfetch", isCaption=False))
            self.assertEqual(result["action"], "modify_final")
            self.assertEqual(result["text"], "📱 1")
            self.assertEqual(result["entities"], [dict(type="pre", offset=0, length=4, language="")])
            self.assertFalse(any(method.startswith("sendMessage") for method, _ in guest.host.calls))

    def test_catalog(self):
        catalog = (SRC / "main/java/org/telegram/utils/lotus/plugins/LotusPluginCatalog.java").read_text("utf8")
        parts = catalog.split('"from base_plugin import ')[1:]
        self.assertGreaterEqual(len(parts), 4)
        for part in parts:
            raw = '"from base_plugin import ' + part.split('";\n', 1)[0] + '"'
            source = ''.join(json.loads(m) for m in re.findall(r'"(?:\\.|[^"\\])*"', raw))
            self.load(source)

    def test_stdlib_and_callback(self):
        guest, call = self.load("""
from base_plugin import BasePlugin
from client_utils import send_text, run_on_queue
import statistics
class Sample(BasePlugin):
    def on_command(self, cmd):
        values = [len(x) for x in cmd['args'].split()]
        run_on_queue(lambda: send_text(42, str(statistics.median(values))))
        return {'action': 'cancel'}
""")
        self.assertEqual(call("onCommand", dict(account=0, args="a bbb ccccc"))["action"], "cancel")
        token = guest.host.calls[-1][1][0]
        call("@callback", token, None)
        self.assertEqual(guest.host.calls[-1][1][:2], [42, "3"])
        self.assertNotIn(token, guest.callbacks)

    def test_trace_restored_after_timeout(self):
        guest = Guest(Host(), "timeout")
        self.addCleanup(guest.release)
        old = sys.gettrace()
        with self.assertRaises(TimeoutError):
            guest.load("while True:\n    x = 1", 10)
        self.assertIs(sys.gettrace(), old)


if __name__ == "__main__":
    unittest.main()
