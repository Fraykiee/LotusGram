# Гайд по созданию иконпаков для Telegram / LotusGram (`.lotusicons` / `.zip`)

LotusGram поддерживает **встроенные и пользовательские иконпаки для интерфейса Telegram** — вы можете полностью переопределить иконки чатов, меню, вкладок, настроек и кнопок без пересборки APK.

---

## 1. Структура архива иконпака

Иконпак — это обычный ZIP-архив с расширением **`.lotusicons`** или **`.zip`**:

```text
my_pack.lotusicons
├── manifest.json
└── icons/
    ├── msg_send.png
    ├── msg_reply.png
    ├── msg_forward.png
    ├── msg_delete.png
    ├── msg_copy.png
    ├── msg_edit.png
    ├── msg_search.png
    ├── msg_settings.png
    ├── msg_translate.png
    └── ...
```

---

## 2. Формат `manifest.json`

```json
{
  "id": "my_awesome_pack",
  "name": "My Awesome Pack",
  "author": "@your_username",
  "version": "1.0.0",
  "description": "Минималистичные иконки для Telegram",
  "accentColor": "#9C5BFF",
  "tintColor": ""
}
```

### Поля манифеста
- `id` — уникальный идентификатор (`a-z0-9_-`).
- `name` — отображаемое название в **Настройки → LotusGram → Иконпаки**.
- `author` — имя или `@username` автора.
- `version` — версия пака.
- `description` — короткое описание.
- `accentColor` — цвет карточки пака в списке (HEX).
- `tintColor` — *(опционально)* если оставить `""`, иконки отображаются со своими исходными цветами (полноцветные/градиентные). Если указать HEX (например `#7DD3FC`), все иконки пака будут тонироваться этим цветом.

---

## 3. Требования к графике (размеры и формат)

Чтобы иконки выглядели чётко на всех экранах (включая `xxxhdpi` 4x):
- **Формат**: **PNG** или **WebP** с прозрачным фоном.
- **Рекомендуемый размер**: **96×96 px** (эквивалент `24dp` на `xxxhdpi`) с внутренними отступами (padding) **8–12 px** со всех сторон.
- **Цвет монохромных иконок**: рисуйте **белым (`#FFFFFF`)**, чтобы клиент мог корректно применять цвета светлой/тёмной/Monet темы.
- **Толщина линий (stroke)**: для стиля Outline оптимально `6–8 px` на холсте `96×96 px` со скруглёнными концами (`round cap` / `round join`).

---

## 4. Таблица основных имён иконок Telegram (`icons/<name>.png`)

Имя файла в папке `icons/` должно **точно совпадать** с именем drawable-ресурса Telegram (`R.drawable.<name>`):

| Категория | Имена файлов (без `.png`) |
|---|---|
| **Меню сообщений** | `msg_reply`, `msg_copy`, `msg_forward`, `msg_edit`, `msg_delete`, `msg_pin`, `msg_unpin`, `msg_translate`, `msg_fave`, `msg_download`, `msg_share`, `msg_info`, `msg_select`, `msg_report` |
| **Панель ввода и чат** | `msg_send`, `msg_attach`, `msg_smile`, `msg_voice_muted`, `msg_mic`, `msg_camera`, `msg_search`, `msg_mute`, `msg_unmute`, `msg_call`, `msg_videocall` |
| **Навигация и настройки** | `msg_settings`, `msg_folders`, `msg_groups`, `msg_channel`, `msg_contacts`, `msg_saved`, `msg_palette`, `msg_language`, `msg_notifications`, `msg_secret`, `msg_data`, `msg_help`, `msg_bots` |
| **Специальные LotusGram** | `ic_lotus_ghost`, `ic_lotus_spy`, `ic_lotus_filter`, `ic_lotus_camera`, `ic_lotus_deleted_trash` |

> Совет: не обязательно рисовать все 500+ иконок сразу — любые отсутствующие в архиве иконки автоматически берутся из стандартного набора Telegram.

---

## 5. Установка и тестирование иконпака

1. Упакуйте `manifest.json` и папку `icons/` в корень ZIP-архива (не во вложенную папку!) и переименуйте в `my_pack.lotusicons` (или оставьте `.zip`).
2. Скопируйте файл в папку на устройстве:
   ```text
   /sdcard/Android/data/org.fraykiee.lotusgram/files/iconpacks/
   ```
   (или `Documents/LotusGram/IconPacks/`).
3. Откройте **Настройки → LotusGram → Иконпаки → Обновить список**, выберите ваш иконпак — интерфейс обновится мгновенно!

---

## 6. Как сделать иконку лаунчера (дополнительно)

Если вы также хотите добавить новую **иконку приложения на рабочий стол** в исходники LotusGram:
1. Подготовьте PNG-файлы для `mipmap-mdpi` (48px), `hdpi` (72px), `xhdpi` (96px), `xxhdpi` (144px), `xxxhdpi` (192px) + adaptive foreground (`108dp`).
2. Зарегистрируйте новый `<activity-alias>` в `TMessagesProj/config/release/AndroidManifest.xml` и `debug/AndroidManifest.xml`.
3. Добавьте новый элемент в `LauncherIconController.LauncherIcon` — он автоматически появится в выборе иконок приложения.
