"""Trusted CPython plugins. The import adapter is for compatibility, not isolation."""
import builtins
import inspect
import json
import sys
import time
from dataclasses import dataclass
from enum import Enum
from types import ModuleType, SimpleNamespace
from uuid import uuid4


class HookStrategy(Enum):
    DEFAULT = "pass"
    MODIFY = "modify"
    MODIFY_FINAL = "modify_final"
    SEND = "modify_final"  # Send the edited message through the original pipeline once.
    CANCEL = "cancel"


@dataclass
class HookResult:
    strategy: HookStrategy = HookStrategy.DEFAULT
    request: object = None
    response: object = None
    update: object = None
    updates: object = None
    params: object = None


class MenuItemType:
    MESSAGE_ACTION_MENU = "MESSAGE_ACTION_MENU"
    CHAT_ACTION_MENU = "CHAT_ACTION_MENU"
    PROFILE_ACTION_MENU = "PROFILE_ACTION_MENU"


@dataclass
class MenuItemData:
    menu_type: str
    text: str
    on_click: object
    icon: str = ""
    item_id: str = ""
    subtext: str = ""
    color: str = ""
    priority: int = 0


def module(name, **values):
    obj = ModuleType(name)
    vars(obj).update(values)
    return obj


def _find_class(name):
    # The trusted CPython runtime already has Chaquopy's Java bridge.
    from java import jclass
    return jclass(name)


def _entities(entities, text):
    if entities is None:
        return None
    result = []
    for entity in entities:
        if isinstance(entity, dict):
            result.append(entity)
            continue
        name = str(entity.getClass().getSimpleName())
        kind = {"Pre": "pre", "Code": "code", "Bold": "bold", "Italic": "italic",
                "Underline": "underline", "Strike": "strike", "Spoiler": "spoiler",
                "Blockquote": "blockquote", "TextUrl": "text_url", "Url": "url",
                "CustomEmoji": "custom_emoji"}.get(name.removeprefix("TL_messageEntity"))
        if not kind:
            raise ValueError(f"Unsupported Telegram entity: {name}")
        offset, length = int(entity.offset), int(entity.length)
        # Some Python plugins use len(text) for a whole-message code block.
        if offset == 0 and length == len(text) and kind == "pre":
            length = len(text.encode("utf-16-le")) // 2
        item = dict(type=kind, offset=offset, length=length)
        if kind == "pre":
            item["language"] = str(entity.language or "")
        elif kind == "text_url":
            item["url"] = str(entity.url or "")
        elif kind == "custom_emoji":
            item["document_id"] = str(entity.document_id)
        elif kind == "blockquote":
            item["collapsed"] = bool(entity.collapsed)
        result.append(item)
    return result


class Guest:
    def __init__(self, host, plugin_id):
        self.host = host
        self.id = plugin_id
        self.name = "_lotus_" + uuid4().hex
        self.hooks = {}
        self.callbacks = {}
        self.cleanups = []
        self.account = None
        self.seq = 0
        self.menu = {}
        self.modules = self._modules()

    def sdk(self, method, *args):
        if self.host is None:
            raise RuntimeError("Plugin has been unloaded")
        response = json.loads(str(self.host.request(json.dumps([method, args]))))
        if "error" in response:
            raise RuntimeError(response["error"])
        return response.get("value")

    def callback(self, fn, once=False):
        if not callable(fn):
            return ""
        self.seq += 1
        key = "__cb_" + self.name + "_" + str(self.seq)
        self.callbacks[key] = (fn, once)
        return key

    def send(self, params, parse_mode=None, *, account=None):
        target = self.account if account is None else account
        if target is not None and target != self.sdk("selectedAccount"):
            raise ValueError("Inactive Telegram account")
        if any(params.get(k) for k in ("photo", "document", "file_path")):
            raise ValueError("Local media paths are unsupported")
        options = dict(parseMode=parse_mode or params.get("parse_mode") or "",
                       replyToMsgId=params.get("reply_to_msg_id") or params.get("replyToMsgId", 0))
        text = params.get("message") or params.get("text", "")
        if params.get("entities") is not None:
            options["entities"] = _entities(params["entities"], text)
        self.sdk("sendMessageEx", params.get("peer", 0), text,
                 not params.get("notify", True) or params.get("silent", False), json.dumps(options))

    def _modules(self):
        guest = self
        sdk = self.sdk

        class BasePlugin:
            id = guest.id

            def log(self, message):
                sdk("log", str(message))

            def get_setting(self, key, default=None):
                method = {bool: "getBoolSetting", int: "getIntSetting"}.get(type(default), "getSetting")
                return sdk(method, key, default)

            def set_setting(self, key, value, reload_settings=False):
                sdk("setSetting", key, value)
                if reload_settings:
                    sdk("reloadPluginSettings")

            def append_draft(self, text):
                sdk("appendDraft", text)

            def copy_text(self, text):
                sdk("copy", text)

            def show_prompt(self, title, hint, default, on_submit):
                sdk("showPrompt", title, hint, default, guest.callback(on_submit, once=True))

            def show_sheet(self, title, body, actions):
                sdk("showActionSheet", title, body, json.dumps(actions))

            def register_cleanup(self, fn):
                guest.cleanups.append(fn)

            def add_on_send_message_hook(self, *args, **kwargs):
                guest.hooks["onSendMessage"] = self.on_send_message_hook

            def add_menu_item(self, item):
                cb = guest.callback(item.on_click)
                result = sdk("addMenuItem", item.menu_type, item.item_id or "", item.text,
                             item.icon or "", item.subtext or "", item.color or "", cb)
                guest.menu[result] = cb
                return result

            def remove_menu_item(self, item_id):
                sdk("removeMenuItem", item_id)
                guest.callbacks.pop(guest.menu.pop(item_id, None), None)

            def add_chat_button(self, text, on_click, icon="", item_id="", color="", **kwargs):
                return sdk("addChatButton", item_id, text, icon, color, guest.callback(on_click))

        def setting(kind):
            def make(*args, **kwargs):
                keys = ["text", "subtext"] if kind in ("text", "header", "divider") else ["key", "text", "default"]
                data = dict(zip(keys, args))
                data.update(kwargs)
                result = dict(type=kind, title=data.get("text", ""), subtitle=data.get("subtext", ""),
                              key=data.get("key", ""), options=data.get("items", []),
                              onChange=guest.callback(data.get("on_change")))
                result["default"] = data.get("default", "")
                if data.get("on_click"):
                    result.update(type="button", action=guest.callback(data["on_click"]))
                return result
            return make

        def send_text(peer, text, *, account=None, parse_mode=None, **kwargs):
            guest.send(dict(kwargs, peer=peer, message=text), parse_mode, account=account)

        def schedule(fn, queue_name="plugins", delay=0):
            cb = guest.callback(lambda _: fn(), once=True)
            return sdk("scheduleTimer", cb, delay, False)

        def log(message):
            sdk("log", str(message))

        bulletin = SimpleNamespace(show_info=lambda m: sdk("bulletinInfo", str(m)),
                                   show_success=lambda m: sdk("bulletinSuccess", str(m)),
                                   show_error=lambda m: sdk("bulletinError", str(m)))
        settings = module("ui.settings", Button=setting("button"), Switch=setting("switch"), Input=setting("input"),
                          Header=setting("header"), Divider=setting("divider"), Text=setting("text"),
                          EditText=setting("input"), Selector=setting("selector"))
        notifications = module("ui.bulletin", BulletinHelper=bulletin)
        client = module("client_utils", send_message=guest.send, send_text=send_text,
                        get_selected_account=lambda: sdk("selectedAccount"),
                        get_hook_account=lambda: guest.account if guest.account is not None else sdk("selectedAccount"),
                        run_on_queue=schedule, PLUGINS_QUEUE="plugins")
        lotus = module("lotus", getDeviceInfo=lambda: json.loads(sdk("getDeviceInfo")),
                       getNetworkInfo=lambda: json.loads(sdk("getNetworkInfo")),
                       get_draft=lambda: sdk("getDraft"), set_draft=lambda text: sdk("setDraft", text),
                       append_draft=lambda text: sdk("appendDraft", text),
                       get_current_chat=lambda: json.loads(sdk("getCurrentChatJson")),
                       send_message=guest.send, log=log, format_date=lambda ts: sdk("formatDate", ts),
                       base64_encode=lambda data: sdk("base64Encode", data),
                       app_info=lambda: json.loads(sdk("getAppInfoJson")),
                       show_sheet_with_copy=lambda title, body, text: sdk("showActionSheet", title, body,
                           json.dumps([{"text": "Copy", "copy": text}])))
        return {"base_plugin": module("base_plugin", BasePlugin=BasePlugin, HookResult=HookResult,
                                      HookStrategy=HookStrategy, MenuItemType=MenuItemType, MenuItemData=MenuItemData),
                "ui.settings": settings, "ui.bulletin": notifications,
                "hook_utils": module("hook_utils", find_class=_find_class),
                "ui": module("ui", settings=settings, bulletin=notifications),
                "client_utils": client, "lotus": lotus, "log_utils": module("log_utils", log=log),
                "android_utils": module("android_utils", log=log,
                                        run_on_ui_thread=lambda fn, delay=0: schedule(fn, delay=delay))}

    def _import(self, name, globals=None, locals=None, fromlist=(), level=0):
        if not level and fromlist and name.startswith("org.telegram."):
            # App packages are not Python packages. Resolve only the requested
            # classes, without registering a process-wide org module.
            package = module(name)
            for attr in fromlist:
                if attr == "*":
                    raise ImportError(f"Import explicit Java classes from {name}")
                if not hasattr(package, attr):
                    try:
                        setattr(package, attr, _find_class(f"{name}.{attr}"))
                    except TimeoutError:
                        raise
                    except Exception as exc:
                        raise ImportError(f"Cannot load Java class {name}.{attr}") from exc
            return package
        if not level and name in self.modules:
            return self.modules[name if fromlist else name.split(".")[0]]
        return builtins.__import__(name, globals, locals, fromlist, level)

    def _timed(self, ms, fn, *args):
        end = time.monotonic() + ms / 1000
        previous = sys.gettrace()

        def trace(frame, event, arg):
            if time.monotonic() > end:
                raise TimeoutError("Python hook exceeded its time budget")
            return trace

        sys.settrace(trace)
        try:
            return fn(*args)
        finally:
            sys.settrace(previous)

    def load(self, source, budget):
        self._timed(budget, self._load, source)

    def _load(self, source):
        plugin = module(self.name, __builtins__=dict(vars(builtins), __import__=self._import),
                        lotus=self.modules["lotus"], time=time, __file__=self.id + ".plugin",
                        BulletinHelper=self.modules["ui.bulletin"].BulletinHelper)
        sys.modules[self.name] = plugin
        exec(compile(source, plugin.__file__, "exec", dont_inherit=True), vars(plugin))
        base = self.modules["base_plugin"].BasePlugin
        classes = [v for v in vars(plugin).values() if isinstance(v, type) and
                   v is not base and issubclass(v, base)]
        obj = classes[-1]() if classes else plugin
        self.send_hook = getattr(obj, "on_send_message_hook", None)
        for key, names in {
            "onLoad": ("on_plugin_load", "on_load"), "onUnload": ("on_plugin_unload", "on_unload"),
            "settings": ("create_settings", "settings"), "onCommand": ("on_command",),
            "onSendMessage": ("on_send_message_hook", "on_send_message"),
            "onReceiveMessage": ("on_receive_message",), "onMessageMenu": ("on_message_menu",),
            "onMessageMenuClick": ("on_message_menu_click",), "onSettingsAction": ("on_settings_action",)
        }.items():
            for name in names:
                fn = getattr(obj, name, None)
                if callable(fn):
                    self.hooks[key] = fn
                    break
        if not self.hooks:
            raise ValueError("No compatible BasePlugin hooks")

    def invoke(self, payload, budget):
        key, args = json.loads(payload)
        if key == "@hooks":
            return json.dumps(list(self.hooks))
        before = self.account
        if args and isinstance(args[0], dict):
            self.account = args[0].get("account")
        try:
            return json.dumps(self._timed(budget, self._call, key, args))
        finally:
            self.account = before

    def _call(self, key, args):
        if key == "@callback":
            token, payload = args
            fn, once = self.callbacks[token]
            if once:
                del self.callbacks[token]
            if inspect.signature(fn).parameters:
                fn(payload)
            else:
                fn()
            return
        fn = self.hooks[key]
        if key == "onSendMessage" and self.send_hook:
            msg = args[0]
            text = msg["text"]
            params = SimpleNamespace(message=text, peer=msg["dialogId"], isCaption=msg["isCaption"],
                                     caption=text if msg["isCaption"] else None, entities=None)
            result = fn(msg["account"], params)
            if isinstance(result, HookResult):
                if result.strategy in (HookStrategy.MODIFY, HookStrategy.MODIFY_FINAL):
                    p = result.params or params
                    body = p.caption if msg["isCaption"] and getattr(p, "caption", text) != text else p.message
                    return dict(action=result.strategy.value, text=body, entities=_entities(getattr(p, "entities", None), body),
                                parseMode=getattr(p, "parse_mode", "") or "")
                return dict(action=result.strategy.value)
            return result
        if key == "onCommand" and len(inspect.signature(fn).parameters) >= 2:
            cmd = args[0]
            args = [cmd["name"], cmd["args"], cmd][:len(inspect.signature(fn).parameters)]
        result = fn(*args)
        if key not in ("onLoad", "onUnload", "onReceiveMessage"):
            return result

    def release(self):
        try:
            for fn in reversed(self.cleanups):
                try:
                    self._timed(220, fn)
                except Exception as error:
                    self.sdk("warn", str(error))
        finally:
            sys.modules.pop(self.name, None)
            self.host = self.send_hook = None
            self.cleanups.clear()
            self.hooks.clear()
            self.callbacks.clear()
            self.modules.clear()
