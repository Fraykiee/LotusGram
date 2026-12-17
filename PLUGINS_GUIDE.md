# Гайд разработчика плагинов для LotusGram (API v3)

LotusGram поддерживает два формата плагинов.

- **JavaScript** (`.lplugin` / `.lotus.js`) выполняется в QuickJS-NG 0.18.0. На каждый плагин создаётся отдельный JSRuntime с лимитом 16 МиБ на выделения движка. Доступны `async/await`, Promise и Lotus SDK. Модули ОС и доступ к файлам через QuickJS не подключены. Движок работает внутри процесса клиента.
- **Python** (`.plugin` / `.py`) может выполняться в CPython 3.11 через Chaquopy 17.2.0 либо переводиться в JS для ограниченного режима Rhino. Поддерживается часть API exteraGram. Автоматической установки pip-зависимостей, LSPlant и exteraHook нет.

### Установка и доверие

Откройте один файл через «Плагины → Из файла» и нажмите «Установить». В диалоге Python выберите «Доверяю коду» для запуска CPython либо «Только JS» для ограниченного режима. Старые установки и массовый импорт не получают доверие автоматически. Чтобы перевести старый плагин в CPython, установите его повторно. Доверие связано с SHA-256 исходника. При изменении кода подтвердите выбор заново.

**CPython работает в процессе клиента с правами приложения.** Список разрешений регулирует обращения к Lotus SDK. Доверенный Python-код может обращаться к файлам, сети, Java и данным приложения в обход SDK. Отслеживание времени Python-инструкций не может остановить блокирующий нативный вызов. Проверяйте исходники до предоставления доверия.

Для сборок App и Standalone нужен Android 7.0 (API 24) или новее. Используются ARMv7 и ARM64. Сборка Python-байткода на компьютере выключена. Модуль `TMessagesProj/src/main/python/lotus_runtime.py` загружается при первом запуске доверенного плагина.

### Как выбрать движок

Существующий JS-плагин с особенностями Rhino можно запустить с заголовком `// @runtime rhino`. Выбор отображается в карточке установки и консоли. QuickJS загружает `registerPlugin({...})` и `module.exports`. Для доступа к клиенту используйте `lotus`.

Оставляйте `onCommand`, `onSendMessage`, `settings` и `onMessageMenu` синхронными. Они должны вернуть результат сразу. Долгие операции выносите в отдельную async-функцию. Если команда должна отправить сообщение позже, верните `{action: "cancel"}` и явно запросите `send_messages`.

### Совместимость с exteraGram

В доверенном режиме CPython можно импортировать Java-классы через `from org.telegram.messenger import BuildVars` или `hook_utils.find_class("org.telegram.tgnet.TLRPC$TL_messageEntityPre")`. Доступность классов и полей зависит от сборки и обфускации. В `params.entities` можно передавать словари и поддерживаемые объекты Telegram, включая блоки кода и цитаты. Указывайте смещения и длины в единицах UTF-16. Стратегия `HookStrategy.SEND` работает как `MODIFY_FINAL` и отправляет изменённое сообщение один раз через штатную очередь.

Пример `Tools/ExteraEcho.plugin` показывает `BasePlugin`, настройки, `on_send_message_hook` и `HookResult`. Поддержаны `HookStrategy.DEFAULT`, `CANCEL`, `MODIFY` и `MODIFY_FINAL`. Последний завершает цепочку обработчиков. Для `client_utils.send_text` и `send_message` укажите `send_messages`. Поддержаны текстовые поля `peer`, `message`, `parse_mode`, `notify` и `reply_to_msg_id`. Отправка через неактивный аккаунт отклоняется в обёртках client_utils. `run_on_queue` использует таймеры плагина. Обращения к интерфейсу через SDK выполняются на потоке Android UI.

---

## 1. Архитектура, песочница и лимиты

Движок спроектирован так, чтобы плагины **не тормозили и не ломали клиент**:
- **Zero-overhead**: пока ни один плагин не включён, Rhino даже не инициализируется.
- **Песочница JS (`ClassShutter`)**: нет доступа к произвольной Java-рефлексии, файловой системе Android или ключам авторизации Telegram. Все возможности доступны только через глобальный объект `lotus`.
- **Система разрешений (`@permissions`)**: в Lotus SDK каждый вызов сети, буфера обмена, отправки/чтения сообщений, хранилища или UI проверяется по списку прав, объявленному в шапке плагина.
- **Watchdog-таймауты**:
  - UI-хуки (`onCommand`, `onSendMessage`, меню, кнопки): лимит **220 мс**.
  - Фоновые хуки (`onReceiveMessage`, HTTP-коллбэки, таймеры, события): лимит **1500 мс**.
- **Crash-Guard**: после **3 подряд** ошибок или зависания плагин автоматически отключается, а ошибка попадает в его Live-консоль.
- **Автоочистка при выгрузке**: при отключении/удалении плагина автоматически удаляются его кнопки, пункты меню, активные таймеры и подписки на события.

---

## 2. Как установить и тестировать плагин

1. В чате нажмите на файл `.lplugin`, `.lotus.js` или `.plugin`. Для `.py` используйте «Плагины → Из файла». Нужен класс `BasePlugin` или идентификатор плагина и поддерживаемый хук. Плагины с `device_info`, `network_info` или `manage_messages` устанавливайте по одному через карточку разрешений.
2. **Drop-in папка (удобно для разработки)**: положите файл в:
   ```text
   /sdcard/Android/data/org.fraykiee.lotusgram/files/plugins/
   ```
   (или `Documents/LotusGram/Plugins/`), затем откройте **Настройки → LotusGram → Плагины** — плагин автоматически импортируется и перезагрузится при изменении файла.
3. **Отладка**: в карточке каждого плагина есть **Live-консоль** (`lotus.log`, `lotus.warn`, `lotus.errorLog`) и **профайлер времени выполнения** (в миллисекундах).

---

## 3. Метаданные плагина

В начале файла (в первых 90 строках) укажите теги через `// @tag value` (для JS) или `# @tag value` / `__id__ = "..."` (для Python):

| Тег | Обязателен | Описание | Пример |
|---|---|---|---|
| `@id` | Да | Уникальный ID (`a-z0-9_-`) | `// @id ai_helper` |
| `@name` | Да | Название в списке плагинов | `// @name AI Assistant` |
| `@version` | Нет | Версия (по умолчанию `1.0.0`) | `// @version 2.0.0` |
| `@author` | Нет | Автор | `// @author @username` |
| `@description` | Нет | Краткое описание | `// @description Ответы ИИ прямо в чате` |
| `@icon` | Нет | Имя встроенной иконки или эмодзи | `// @icon magic` или `// @icon 🤖` |
| `@color` | Нет | Акцентный цвет карточки (HEX) | `// @color #9C5BFF` |
| `@minApi` | Нет | Минимальная версия API от 1 до 3 | `// @minApi 3` |
| `@targetApi` | Нет | Версия, на которой проверен плагин. Более новая версия вызывает предупреждение в консоли | `// @targetApi 3` |
| `@permissions` | Нет | Список прав через запятую | `// @permissions commands, network, ui, storage` |

### Доступные разрешения (`@permissions`)
- `commands` — команды с точкой (`.cmd`) через `onCommand`
- `device_info` — модель, версия системы, память и батарея
- `network_info` — состояние соединения, дата-центр и задержка
- `manage_messages` — изменение и удаление своих исходящих сообщений
- `send_messages` — отправка сообщений (`lotus.sendMessage`) и изменение исходящих (`onSendMessage`)
- `read_messages` — чтение входящих сообщений (`onReceiveMessage`)
- `message_menu` — пункты в контекстном меню сообщений, чата, профиля и кнопки в шапке чата
- `network` — асинхронные HTTP-запросы (`httpGet`, `httpPost`, `httpRequest`, `httpGetAsync`)
- `clipboard` — чтение и запись буфера обмена (`lotus.copy`, `lotus.getClipboard`)
- `storage` — изолированное локальное KV-хранилище (`getStorage*`, `setStorage*`, `clearStorage`)
- `ui` — модальные окна (`showSheet`, `alert`, `prompt`, `actionSheet`), управление черновиком и навигация (`openChat`, `openUsername`)
- `toast` — уведомления (`lotus.toast`, `lotus.error`, `BulletinHelper`)

---

## 4. Структура плагина (JS и Python)

### JavaScript (`.lplugin`)
```javascript
// @id hello_v2
// @name Hello API v2
// @version 1.0.0
// @author You
// @description Пример плагина на JS
// @icon spark
// @color #9C5BFF
// @minApi 2
// @permissions commands, ui, toast, storage

registerPlugin({
    onLoad: function() {
        lotus.log("Плагин загружен! API v" + lotus.getAppInfo().apiVersion);
        lotus.addChatButton({
            itemId: "hello_btn",
            text: "Привет",
            icon: "spark",
            color: "#9C5BFF",
            onClick: function(ctx) {
                var me = lotus.getMe();
                lotus.toast("Привет, " + me.firstName + "!");
            }
        });
    },

    onUnload: function() {
        lotus.log("Плагин выгружен");
    },

    settings: function() {
        return [
            { type: "header", title: "Основные" },
            { type: "switch", key: "enabled_flag", title: "Включить фичу", default: true },
            { type: "input", key: "prefix", title: "Префикс", default: "✨ " },
            { type: "selector", key: "mode", title: "Режим", options: ["Быстрый", "Точный"], default: "0" },
            { type: "slider", key: "limit", title: "Лимит", min: 1, max: 100, default: "20" }
        ];
    },

    onCommand: function(cmd, args, ctx) {
        if (cmd === "hello") {
            var prefix = lotus.getSetting("prefix", "✨ ");
            return { action: "modify", text: prefix + (args || "Привет из LotusGram!") };
        }
    }
});
```

### Python (`.plugin` / `.py`, совместимо с exteraGram `BasePlugin`)
```python
__id__ = "py_hello"
__name__ = "Python Hello"
__description__ = "Пример плагина на Python"
__author__ = "@you"
__version__ = "1.0.0"
__min_version__ = "13.4.4"
# @permissions commands, toast, ui

from base_plugin import BasePlugin, HookResult, HookStrategy
from ui.settings import Header, Switch, Input

class PyHelloPlugin(BasePlugin):
    def on_plugin_load(self):
        self.log("Python plugin loaded")

    def create_settings(self):
        return [
            Header(text="Настройки"),
            Input(key="tag", text="Тег", default="[Lotus] ")
        ]

    def on_send_message_hook(self, account, params):
        if params.message and params.message.startswith(".hi"):
            tag = self.get_setting("tag", "[Lotus] ")
            params.message = tag + "Привет!"
            return HookResult(strategy=HookStrategy.MODIFY, params=params)
        return HookResult()
```

---

## 5. Полный справочник хуков жизненного цикла

| Хук | Когда вызывается | Возвращаемое значение |
|---|---|---|
| `onLoad()` | При загрузке/включении плагина | — |
| `onUnload()` | При отключении/удалении плагина | — |
| `settings()` | Формирование экрана настроек плагина | Массив объектов `SettingSpec` |
| `onCommand(cmd, args, ctx)` | При отправке `.cmd args` (нужно право `commands`) | `{ action: "modify", text: "..." }`, `{ action: "cancel" }` или `null` |
| `onSendMessage(ctx)` | Перед отправкой любого текстового сообщения (`send_messages`) | `{ action: "modify", text: "..." }`, `{ action: "cancel" }` или `null` |
| `onReceiveMessage(msg)` | Асинхронно при получении сообщения (`read_messages`) | — (`msg`: `id`, `dialogId`, `senderId`, `date`, `isOut`, `text`, `account`) |
| `onMessageMenu(msg)` | При открытии меню сообщения (`message_menu`) | Массив `{ id, title, icon }` |
| `onMessageMenuAction(actionId, msg)` | При клике по пункту из `onMessageMenu` | — |

---

## 6. Справочник SDK Lotus API v3

### Команды и разметка

`onCommand(ctx)` получает `ctx.name`, `ctx.cmd` и `ctx.command` без точки в нижнем регистре, `ctx.rawCommand` с точкой, `ctx.args`, `ctx.text`, `ctx.account` и `ctx.dialogId`. Если объявлены два или три параметра, движок передаёт `onCommand(name, args, ctx)`. Для изменения самой команды хватает `commands`. После неё `onSendMessage` получает итоговый текст. Оба хука синхронные.

```js
// @id lotus_xfetch_example
// @name XFetch Example
// @minApi 3
// @targetApi 3
// @permissions commands, device_info
registerPlugin({
  onCommand: function(cmd) {
    if (cmd.name !== 'xfetch') return;
    var d = lotus.getDeviceInfo();
    return {action:'modify', parseMode:'markdown', text: '> ' + d.manufacturer + ' ' + d.model + '\n```text\nAndroid ' + d.androidVersion + '\nRAM ' + d.ramUsedMb + '/' + d.ramTotalMb + ' MiB\n```'};
  }
});
```

`lotus.getDeviceInfo()` возвращает `manufacturer`, `model`, `androidVersion`, `kernel`, `abi`, `ramUsedMb`, `ramTotalMb`, `storageFreeGb`, `storageTotalGb`, `batteryLevel` (−1 при отсутствии данных), `isCharging` и `uptimeSec`. У `lotus.getNetworkInfo()` есть `online`, `networkType`, `dcId`, `state` и последнее измерение `pingMs`.

В `modify`, `sendMessage` и `editMessage` поддерживается базовая разметка `parseMode: "markdown"` или `"html"`. В Markdown используйте `> ` для цитаты, три обратные кавычки для кода, `**жирный**`, `__курсив__`, `~~зачёркнутый~~`, `||спойлер||`. Для всего текста можно указать `quote: true` или `code: true`.

Явные `entities` имеют приоритет над `parseMode`. Укажите `type`, `offset` и `length` в единицах UTF-16 исходного текста. Поддерживаются `bold`, `italic`, `underline`, `strike`, `spoiler`, `blockquote`, `pre` с `language`, `code`, `url`, `text_link` с `url` (HTTP/HTTPS), `custom_emoji` с `document_id` в виде десятичной строки.

- `lotus.sendMessage(dialogId, text, {replyToMsgId: 42, silent: true})` требует `send_messages`.
- `lotus.editMessage(dialogId, id, text, options)` и `lotus.deleteMessage(dialogId, id, revoke)` требуют `manage_messages`. Параметр `revoke` по умолчанию выключен.
- `lotus.forwardMessage(fromDialogId, id, toDialogId)` и `lotus.sendMedia(fromDialogId, id, toDialogId)` требуют `read_messages` и `send_messages`. Второй метод копирует фото, документ или стикер. Защищённые сообщения недоступны.
- Операции по ID используют локальную базу облачных чатов. Если исходного сообщения нет, операция пропускается с записью в консоль.
- `lotus.httpGet(url).then(function(r) { lotus.log(r.body); }).catch(function(e) { lotus.errorLog(String(e)); })` работает с правом `network`. Без колбэка HTTP-методы возвращают Promise. Для отложенного ответа отмените команду сразу и отправьте результат через `sendMessage`. В QuickJS можно использовать await внутри асинхронных функций.

### Логирование
- `lotus.log(msg)` / `lotus.warn(msg)` / `lotus.errorLog(msg)` — запись в Live-консоль плагина.

### Настройки и изолированное хранилище
- `lotus.getSetting(key, def)` / `lotus.getBoolSetting(key, def)` / `lotus.getIntSetting(key, def)` / `lotus.setSetting(key, val)`
- `lotus.getStorage(key, def)` / `lotus.setStorage(key, val)` / `lotus.removeStorage(key)` *(право `storage`)*
- **API v2**: `lotus.getStorageJson(key, defObj)` / `lotus.setStorageJson(key, obj)` — хранение произвольных JSON-объектов.
- **API v2**: `lotus.getStorageKeys()` → `string[]`, `lotus.clearStorage()` — список ключей и очистка.

### Сеть (HTTP v2, право `network`, до 512 КБ, таймаут 12 с)
- **API v2**: `lotus.httpGet(url, [headersObj], callbackFn)`
- **API v2**: `lotus.httpPost(url, bodyObjOrStr, [headersObj], callbackFn)`
- **API v2**: `lotus.httpRequest({ method, url, headers, body }, callbackFn)` — поддерживает `GET`, `POST`, `PUT`, `PATCH`, `DELETE`.
  - В `callbackFn(res)` передаётся объект `{ status, ok, body, error, json() }`.
- `lotus.httpGetAsync(url, headers, callbackMethodNameOrFn)` — обратная совместимость с API v1.

### Таймеры (API v2, до 16 активных на плагин, автоочистка при выгрузке)
- `var id = lotus.setTimeout(fn, delayMs)` / `lotus.clearTimeout(id)`
- `var id = lotus.setInterval(fn, intervalMs)` / `lotus.clearInterval(id)` *(мин. интервал 250 мс)*

### Межплагиновая шина событий (API v2)
- `lotus.on(eventName, function(ev) { /* ev.event, ev.from, ev.data */ })`
- `lotus.off(eventName)` — отписка от события (или от всех, если `""`).
- `lotus.emit(eventName, dataObj)` — отправка события всем активным плагинам.

### Чат, черновик, аккаунт и навигация
- `lotus.getCurrentChat()` → `{ dialogId, title, draft, isOpen, isUser, isGroup, isChannel, username }` *(поля `isUser`/`isGroup`/`isChannel`/`username` — API v2)*
- **API v2**: `lotus.getMe()` → `{ id, firstName, lastName, username, isPremium }`
- `lotus.getDraft()` / `lotus.setDraft(text)` / `lotus.appendDraft(text)` *(право `ui`)*
- `lotus.sendMessage(text)` / `lotus.sendMessage(dialogId, text, { silent: true })` *(право `send_messages`, опция `silent` — API v2)*
- **API v2**: `lotus.openChat(dialogId)` / `lotus.openUsername("@channel")` *(право `ui`)*
- `lotus.openUrl("https://...")`

### UI, уведомления и буфер обмена
- `lotus.toast(text)` / `lotus.error(text)` / `lotus.bulletinInfo(text)` / `BulletinHelper.show_success(text)`
- `lotus.showSheet(title, body)` / `lotus.showSheetWithCopy(title, body, copyPayload)`
- `lotus.alert(title, msg, okText, cancelText, onOkFn)`
- `lotus.prompt(title, hint, defaultValue, onSubmitFn)`
- `lotus.actionSheet(title, body, [{ text, primary, copy, onClick }])`
- `lotus.copy(text)` / **API v2**: `lotus.getClipboard()` *(право `clipboard`)*
- `lotus.addChatButton({ itemId, text, icon, color, onClick })`
- `lotus.addMenuItem({ menuType, itemId, text, icon, subtext, color, onClick })` (`MenuItemType.MESSAGE_ACTION_MENU`, `CHAT_ACTION_MENU`, `PROFILE_ACTION_MENU`, `CHAT_BUTTON`)
- `lotus.removeMenuItem(itemId)`

### Утилиты и криптография
- `lotus.getAppInfo()` → `{ name, version, apiVersion, lang }`
- `lotus.formatDate(unixSeconds)`
- `lotus.urlEncode(str)` / `lotus.base64Encode(str)` / `lotus.base64Decode(str)`
- **API v2**: `lotus.sha256(str)` / `lotus.md5(str)` / `lotus.uuid()`

---

## 7. Готовые примеры плагинов на API v2

### Пример 1: ИИ-ассистент через `httpPost` (OpenAI-совместимый API)
```javascript
// @id ai_chat_v2
// @name AI Assistant
// @version 2.0.0
// @author LotusDev
// @description Спрашивает ИИ командой .ai <вопрос> и вставляет ответ в поле ввода
// @icon spark
// @color #9C5BFF
// @minApi 2
// @permissions commands, network, ui, toast

registerPlugin({
    settings: function() {
        return [
            { type: "input", key: "api_url", title: "API URL", default: "https://api.openai.com/v1/chat/completions" },
            { type: "input", key: "api_key", title: "API Key", default: "" },
            { type: "input", key: "model", title: "Model", default: "gpt-4o-mini" }
        ];
    },
    onCommand: function(cmd, args) {
        if (cmd !== "ai" || !args) return;
        var key = lotus.getSetting("api_key", "");
        if (!key) { lotus.error("Укажите API Key в настройках плагина"); return { action: "cancel" }; }
        lotus.bulletinInfo("Думаю...");
        lotus.httpPost(
            lotus.getSetting("api_url", "https://api.openai.com/v1/chat/completions"),
            { model: lotus.getSetting("model", "gpt-4o-mini"), messages: [{ role: "user", content: args }] },
            { "Authorization": "Bearer " + key },
            function(res) {
                var data = res.json();
                var reply = data && data.choices && data.choices[0] && data.choices[0].message && data.choices[0].message.content;
                if (reply) {
                    lotus.setDraft(reply.trim());
                    lotus.toast("Ответ вставлен в поле ввода");
                } else {
                    lotus.error("Ошибка API (" + res.status + "): " + (res.error || res.body.slice(0, 120)));
                }
            }
        );
        return { action: "cancel" };
    }
});
```

### Пример 2: Напоминалка в «Избранное» через `setTimeout` + `getMe`
```javascript
// @id quick_remind
// @name Quick Remind
// @version 1.0.0
// @author LotusDev
// @description Команда .rem <минуты> <текст> присылает напоминание в Избранное
// @icon bolt
// @color #2FA8E0
// @minApi 2
// @permissions commands, send_messages, toast

registerPlugin({
    onCommand: function(cmd, args) {
        if (cmd !== "rem" || !args) return;
        var parts = args.trim().split(/\s+/);
        var mins = parseFloat(parts.shift());
        var text = parts.join(" ");
        if (!mins || mins <= 0 || !text) {
            lotus.error("Формат: .rem 10 Позвонить");
            return { action: "cancel" };
        }
        var me = lotus.getMe();
        lotus.toast("Напомню через " + mins + " мин.");
        lotus.setTimeout(function() {
            lotus.sendMessage(me.id, "⏰ Напоминание: " + text);
            lotus.bulletinInfo("⏰ " + text);
        }, mins * 60 * 1000);
        return { action: "cancel" };
    }
});
```
