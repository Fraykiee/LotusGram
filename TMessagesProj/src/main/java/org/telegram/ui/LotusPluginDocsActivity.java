package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.lotus.LotusPluginInstallSheet;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.plugins.LotusPluginCatalog;
import org.telegram.utils.lotus.plugins.LotusPluginEngine;

/**
 * Complete built-in Developer Guide & API Reference for LotusGram Plugins
 * (Python .plugin/.py + JavaScript .lplugin, metadata, custom icons, client UI buttons & hooks).
 */
public class LotusPluginDocsActivity extends BaseFragment {

    private boolean isRu() {
        try {
            String lang = LocaleController.getInstance().getCurrentLocale().getLanguage();
            return lang != null && lang.toLowerCase().startsWith("ru");
        } catch (Throwable ignore) {
            return true;
        }
    }

    @Override
    public View createView(Context context) {
        final boolean ru = isRu();
        Theme.ResourcesProvider rp = getResourceProvider();
        int bgColor = Theme.getColor(Theme.key_windowBackgroundGray, rp);
        int cardBgColor = Theme.getColor(Theme.key_windowBackgroundWhite, rp);
        int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, rp);
        int textSecondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, rp);
        int accent = LotusSettingsUI.resolveAccent(rp);
        boolean isDark = ColorUtils.calculateLuminance(cardBgColor) < 0.45;

        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(getString(R.string.LotusPluginDocsTitle));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FrameLayout container = new FrameLayout(context);
        container.setBackgroundColor(bgColor);

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(14), dp(14), dp(28));

        String dropInPath = LotusPluginEngine.getInstance().getDropInDirDisplayPath();

        // Hero Banner
        LinearLayout hero = makeCard(context, ColorUtils.blendARGB(cardBgColor, accent, isDark ? 0.16f : 0.10f), accent);
        TextView heroBadge = new TextView(context);
        heroBadge.setText("BasePlugin  ·  QuickJS-NG");
        heroBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        heroBadge.setTypeface(AndroidUtilities.bold());
        heroBadge.setTextColor(accent);
        hero.addView(heroBadge);

        TextView heroTitle = new TextView(context);
        heroTitle.setText(ru ? "Полный гайд по плагинам" : "Complete Plugin Developer Guide");
        heroTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        heroTitle.setTypeface(AndroidUtilities.bold());
        heroTitle.setTextColor(textPrimary);
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        htLp.topMargin = dp(4);
        hero.addView(heroTitle, htLp);

        TextView heroSub = new TextView(context);
        heroSub.setText(ru
                ? "JS-плагины работают на QuickJS-NG с async/await. Для доверенных .plugin доступен CPython 3.11 с частью API exteraGram. У него полные права клиента. В ограниченном режиме Python переводится в JS. "
                + "Плагины могут задавать свою картинку/логотип, добавлять кнопки в шапку чата, пункты в меню чата, "
                + "сообщений и профиля, менять текст в поле ввода, показывать окна и перехватывать отправку сообщений."
                : "JS plugins run on QuickJS-NG with async/await. Trusted .plugin files can run on CPython 3.11 with partial exteraGram support and full app privileges. Limited mode translates Python to JS. "
                + "Plugins can set custom images/logos, add buttons to the chat top bar, inject chat/message/profile menu items, "
                + "edit the chat input field, show interactive dialogs, and hook outgoing/incoming messages.");
        heroSub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        heroSub.setTextColor(textSecondary);
        heroSub.setLineSpacing(dp(2.5f), 1f);
        LinearLayout.LayoutParams hsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hsLp.topMargin = dp(6);
        hero.addView(heroSub, hsLp);

        LinearLayout heroBtns = new LinearLayout(context);
        heroBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hbLp.topMargin = dp(12);
        TextView createPyBtn = makePillButton(context, ru ? "Создать .plugin" : "Create .plugin", accent, Color.WHITE);
        createPyBtn.setOnClickListener(v -> LotusPluginInstallSheet.showCodeEditorSheet(
                this, null, LotusPluginCatalog.getBlankPythonStarterTemplate(), null));
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        b1Lp.rightMargin = dp(8);
        heroBtns.addView(createPyBtn, b1Lp);

        TextView copyPathBtn = makePillButton(context, ru ? "Путь папки" : "Copy folder path",
                ColorUtils.setAlphaComponent(accent, isDark ? 45 : 28), accent);
        copyPathBtn.setOnClickListener(v -> {
            AndroidUtilities.addToClipboard(dropInPath);
            BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
        });
        heroBtns.addView(copyPathBtn, new LinearLayout.LayoutParams(0, dp(40), 1f));
        hero.addView(heroBtns, hbLp);
        addCard(content, hero);

        // 1. Direct Install & Drop-In Folder
        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "1. Как загрузить свой .plugin файл" : "1. How to Load a .plugin File",
                ru
                        ? "• Способ 1 (самый быстрый): в разделе «Плагины» нажмите «Загрузить файл (.plugin / .py / .lplugin)» и выберите файл с телефона и проверьте запрошенные разрешения.\n\n"
                        + "• Способ 2 (через папку — просто закинул и перезашёл): скопируйте файл .plugin в папку:\n"
                        + dropInPath + "\n"
                        + "Затем перезапустите клиент (или откройте «Плагины») — плагин автоматически подхватится и заработает!\n\n"
                        + "• Способ 3: встроенный редактор кода с мгновенной горячей перезагрузкой (Hot Reload) или тап по файлу .plugin в любом чате."
                        : "• Method 1 (instant): in Plugins tap «Upload File (.plugin / .py / .lplugin)» and pick your file and review the permissions.\n\n"
                        + "• Method 2 (auto-load drop-in folder): copy your .plugin file into:\n"
                        + dropInPath + "\n"
                        + "Restart the app (or open Plugins) — it is discovered, imported, and activated automatically!\n\n"
                        + "• Method 3: built-in editor with Hot Reload, or tap any .plugin file in a chat.",
                dropInPath,
                ru ? "Скопировать путь" : "Copy path",
                null);

        // 2. Metadata: Name, Description, Icon / Logo
        String metaCode =
                "__id__ = \"my_super_plugin\"            # Уникальный ID (латиница, _)\n"
                + "__name__ = \"Мой крутой плагин\"        # Название в списке плагинов\n"
                + "__description__ = \"Краткое описание\"  # Описание под названием (2 строки)\n"
                + "__version__ = \"1.0.0\"                 # Версия (бейдж v1.0.0)\n"
                + "__author__ = \"YourNick\"               # Автор (@YourNick)\n"
                + "__color__ = \"#E974B4\"                 # Акцентный цвет (HEX)\n"
                + "\n"
                + "# КАРТИНКА / ЛОГОТИП ПЛАГИНА (выберите 1 вариант):\n"
                + "__icon__ = \"https://site.com/logo.png\"            # 1) URL картинки\n"
                + "# __image__ = \"data:image/png;base64,iVBOR...\"    # 2) Base64 в коде\n"
                + "# __icon__ = \"🚀\"                                 # 3) Любой эмодзи\n"
                + "# __icon__ = \"msg_instant\"                        # 4) Иконка клиента\n"
                + "\n"
                + "# Разрешения (опционально — для Python локальные выдаются сами,\n"
                + "# а \"network\" нужно явно указать для HTTP-запросов):\n"
                + "__permissions__ = [\"commands\", \"send_messages\", \"message_menu\", \"ui\", \"toast\", \"clipboard\"]";

        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "2. Название, описание, цвет и картинка в коде" : "2. Name, Description, Color & Custom Image",
                ru
                        ? "Всё оформление плагина в списке задаётся в самом верху файла:\n"
                        + "• Python (.plugin / .py): переменные __id__, __name__, __description__, __author__, __version__, __icon__ (или __image__), __color__, __permissions__.\n"
                        + "• JS (.lplugin): комментарии // @id, // @name, // @description, // @author, // @version, // @icon, // @image, // @color, // @permissions.\n\n"
                        + "Логотип / картинка:\n"
                        + "1) Прямая ссылка https://... — асинхронно скачивается и кешируется на диск.\n"
                        + "2) Base64 (data:image/png;base64,...) — работает полностью офлайн.\n"
                        + "3) Любой эмодзи (\"🐍\", \"⚡\", \"🔥\").\n"
                        + "4) Встроенная иконка: msg_instant, msg_edit, msg_info, msg_palette, msg_fave, msg_forward, msg_copy, msg_send, msg_pin, msg_search, msg_translate, msg_bots, ghost, spy, filter.\n"
                        + "Также картинку любого установленного плагина можно поменять вручную из галереи телефона прямо внутри его настроек!"
                        : "Plugin appearance in the list is declared at the top of the file:\n"
                        + "• Python (.plugin / .py): __id__, __name__, __description__, __author__, __version__, __icon__ (or __image__), __color__, __permissions__.\n"
                        + "• JS (.lplugin): // @id, // @name, // @description, // @author, // @version, // @icon, // @image, // @color, // @permissions.\n\n"
                        + "Custom logo / image options:\n"
                        + "1) Direct https:// URL (async download + disk cache).\n"
                        + "2) Inline Base64 (data:image/png;base64,...) — works offline.\n"
                        + "3) Any Unicode emoji (\"🐍\", \"⚡\", \"🔥\").\n"
                        + "4) Built-in icon name (msg_instant, msg_edit, msg_info, msg_palette, msg_fave, msg_forward, msg_copy, msg_send, msg_pin, msg_bots, ghost, spy...).\n"
                        + "You can also pick any local photo from your phone gallery inside a plugin's detail page!",
                metaCode,
                ru ? "Скопировать шапку" : "Copy header",
                null);

        // 3. UI & Client Buttons Interaction
        String uiButtonsCode =
                "from base_plugin import BasePlugin, MenuItemData, MenuItemType\n"
                + "from ui.bulletin import BulletinHelper\n"
                + "\n"
                + "class MyUiPlugin(BasePlugin):\n"
                + "    def on_plugin_load(self):\n"
                + "        # 1) Быстрая кнопка прямо в шапке открытого чата!\n"
                + "        self.add_chat_button(\n"
                + "            text=\"Вставить шаблон\",\n"
                + "            icon=\"msg_instant\",\n"
                + "            on_click=self.on_top_button\n"
                + "        )\n"
                + "\n"
                + "        # 2) Пункт в меню чата (⋮ справа сверху)\n"
                + "        self.add_menu_item(MenuItemData(\n"
                + "            menu_type=MenuItemType.CHAT_ACTION_MENU,\n"
                + "            text=\"Диалог ввода\",\n"
                + "            icon=\"msg_edit\",\n"
                + "            on_click=self.on_chat_menu\n"
                + "        ))\n"
                + "\n"
                + "        # 3) Пункт в контекстном меню любого сообщения\n"
                + "        self.add_menu_item(MenuItemData(\n"
                + "            menu_type=MenuItemType.MESSAGE_ACTION_MENU,\n"
                + "            text=\"Вставить в черновик\",\n"
                + "            icon=\"msg_copy\",\n"
                + "            on_click=self.on_msg_menu\n"
                + "        ))\n"
                + "\n"
                + "        # 4) Пункт в меню профиля пользователя/канала (⋮)\n"
                + "        self.add_menu_item(MenuItemData(\n"
                + "            menu_type=MenuItemType.PROFILE_ACTION_MENU,\n"
                + "            text=\"Показать ID профиля\",\n"
                + "            icon=\"msg_info\",\n"
                + "            on_click=lambda ctx: BulletinHelper.show_info(f\"ID: {int(ctx.get('dialog_id', 0))}\")\n"
                + "        ))\n"
                + "\n"
                + "    def on_top_button(self, ctx):\n"
                + "        self.append_draft(\"🔥 Привет! \")\n"
                + "        BulletinHelper.show_success(\"Добавлено в поле ввода\")\n"
                + "\n"
                + "    def on_chat_menu(self, ctx):\n"
                + "        self.show_prompt(\"Быстрое сообщение\", \"Текст...\", \"\", lambda txt: self.send_message(txt) if txt else None)\n"
                + "\n"
                + "    def on_msg_menu(self, ctx):\n"
                + "        self.append_draft(f\"«{ctx.get('text', '')}»\\n\")\n"
                + "        BulletinHelper.show_success(\"Скопировано в поле ввода!\")";

        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "3. Взаимодействие с кнопками и UI клиента" : "3. Client Buttons & UI Interaction API",
                ru
                        ? "Плагины могут напрямую добавлять свои кнопки в интерфейс клиента (совместимо с MenuItemData / BulletinHelper из exteraGram + фирменные кнопки шапки чата):\n"
                        + "• self.add_chat_button(text, icon, on_click) — кнопка в верхней панели чата.\n"
                        + "• self.add_menu_item(MenuItemData(menu_type, text, icon, on_click)):\n"
                        + "   - MenuItemType.MESSAGE_ACTION_MENU (меню сообщения)\n"
                        + "   - MenuItemType.CHAT_ACTION_MENU (меню чата ⋮)\n"
                        + "   - MenuItemType.PROFILE_ACTION_MENU (меню профиля ⋮)\n"
                        + "• Поле ввода и отправка: self.get_draft(), self.set_draft(txt), self.append_draft(txt), self.get_current_chat(), self.send_message(txt).\n"
                        + "• Окна и уведомления: BulletinHelper.show_info / show_success / show_error, self.show_alert(...), self.show_prompt(...), self.show_sheet(title, body, actions), self.copy_text(...), self.open_url(...)."
                        : "Plugins can inject interactive buttons directly into the client UI (exteraGram-compatible MenuItemData / BulletinHelper + Lotus Chat ActionBar buttons):\n"
                        + "• self.add_chat_button(text, icon, on_click) — quick button in the chat top bar.\n"
                        + "• self.add_menu_item(MenuItemData(menu_type, text, icon, on_click)):\n"
                        + "   - MenuItemType.MESSAGE_ACTION_MENU\n"
                        + "   - MenuItemType.CHAT_ACTION_MENU\n"
                        + "   - MenuItemType.PROFILE_ACTION_MENU\n"
                        + "• Chat input & sending: self.get_draft(), self.set_draft(txt), self.append_draft(txt), self.get_current_chat(), self.send_message(txt).\n"
                        + "• Dialogs & bulletins: BulletinHelper.show_info / show_success / show_error, self.show_alert(...), self.show_prompt(...), self.show_sheet(title, body, actions), self.copy_text(...), self.open_url(...).",
                uiButtonsCode,
                ru ? "Скопировать пример UI" : "Copy UI example",
                null);

        // 4. Settings DSL & Message Hooks
        String hooksCode =
                "from base_plugin import BasePlugin, HookResult, HookStrategy\n"
                + "from ui.settings import Header, Switch, Input, Selector, Text, Divider, Button\n"
                + "\n"
                + "class HooksExample(BasePlugin):\n"
                + "    def create_settings(self):\n"
                + "        return [\n"
                + "            Header(text=\"Параметры\"),\n"
                + "            Switch(key=\"enabled\", text=\"Добавлять подпись\", default=True),\n"
                + "            Input(key=\"tag\", text=\"Текст подписи\", default=\" [Lotus]\"),\n"
                + "            Selector(key=\"mode\", text=\"Режим\", default=0, items=[\"Обычный\", \"CAPS\"]),\n"
                + "            Button(text=\"Тест кнопки в настройках\", on_click=self.on_settings_btn),\n"
                + "            Divider(text=\"Настройки сохраняются автоматически\")\n"
                + "        ]\n"
                + "\n"
                + "    def on_settings_btn(self, _):\n"
                + "        self.show_success(\"Кнопка в настройках нажата!\")\n"
                + "\n"
                + "    # Перехват исходящих сообщений (формат exteraGram)\n"
                + "    def on_send_message_hook(self, account, params):\n"
                + "        if not self.get_setting(\"enabled\", True) or not params.message:\n"
                + "            return HookResult()\n"
                + "        txt = params.message\n"
                + "        if str(self.get_setting(\"mode\", \"0\")) == \"1\":\n"
                + "            txt = txt.upper()\n"
                + "        params.message = txt + self.get_setting(\"tag\", \"\")\n"
                + "        return HookResult(strategy=HookStrategy.MODIFY, params=params)\n"
                + "\n"
                + "    # Команда в чате (.echo привет)\n"
                + "    def on_command(self, cmd):\n"
                + "        if cmd[\"name\"] == \"echo\":\n"
                + "            return {\"action\": \"modify\", \"text\": f\"🔊 {cmd['args']}\"}\n"
                + "\n"
                + "    # Входящие сообщения (в фоне, нужно разрешение \"read_messages\")\n"
                + "    def on_receive_message(self, msg):\n"
                + "        self.log(f\"Входящее: {msg.get('text', '')}\")";

        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "4. Настройки плагина, хуки отправки и команды" : "4. Plugin Settings, Hooks & Commands",
                ru
                        ? "• create_settings(self) — возвращает список UI-элементов (Header, Switch, Input, Selector, Text, Divider, Button). Клиент сам рисует экран настроек!\n"
                        + "• self.get_setting(key, default) / self.set_setting(key, value) — чтение и сохранение значений.\n"
                        + "• on_send_message_hook(self, account, params) — изменение (HookStrategy.MODIFY) или отмена (HookStrategy.CANCEL) любого отправляемого сообщения.\n"
                        + "• on_command(self, cmd) — обработка чат-команд вида .имя аргументы.\n"
                        + "• on_receive_message(self, msg) — фоновый обработчик входящих сообщений."
                        : "• create_settings(self) — returns native settings UI widgets (Header, Switch, Input, Selector, Text, Divider, Button).\n"
                        + "• self.get_setting(key, default) / self.set_setting(key, value) — persistent config storage.\n"
                        + "• on_send_message_hook(self, account, params) — modify (HookStrategy.MODIFY) or cancel (HookStrategy.CANCEL) outgoing messages.\n"
                        + "• on_command(self, cmd) — handle .cmd args chat commands.\n"
                        + "• on_receive_message(self, msg) — background incoming message hook.",
                hooksCode,
                ru ? "Скопировать хуки" : "Copy hooks",
                null);

        // 5. Ready-to-run full Python template
        String fullPy = LotusPluginCatalog.getBlankPythonStarterTemplate();
        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "5. Готовый шаблон Python (.plugin)" : "5. Full Starter Template (Python .plugin)",
                ru
                        ? "Сохраните этот код в файл с расширением .plugin (например my_plugin.plugin) и загрузите в «Плагины» — заработает сразу с первого раза!"
                        : "Save this code as a .plugin file (e.g. my_plugin.plugin) and upload it in Plugins — works immediately!",
                fullPy,
                ru ? "Скопировать код" : "Copy code",
                () -> LotusPluginInstallSheet.showCodeEditorSheet(this, null, fullPy, null));

        // 6. Ready-to-run JS template
        String fullJs = LotusPluginCatalog.getBlankStarterTemplate();
        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "6. Готовый шаблон JavaScript (.lplugin)" : "6. Full Starter Template (JS .lplugin)",
                ru
                        ? "В JS доступны те же возможности через глобальный объект lotus: lotus.addChatButton({...}), lotus.addMenuItem({...}), lotus.appendDraft(...), lotus.prompt(...), lotus.actionSheet(...), lotus.bulletinSuccess(...)."
                        : "In JS the exact same UI & button capabilities are available via global lotus: lotus.addChatButton({...}), lotus.addMenuItem({...}), lotus.appendDraft(...), lotus.prompt(...), lotus.actionSheet(...), lotus.bulletinSuccess(...).",
                fullJs,
                ru ? "Скопировать JS" : "Copy JS",
                () -> LotusPluginInstallSheet.showCodeEditorSheet(this, null, fullJs, null));

        // 7. Permissions & Sandbox
        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "7. Разрешения, песочница и Crash-Guard" : "7. Permissions, Sandbox & Crash-Guard",
                ru
                        ? "Доступные разрешения (__permissions__ / @permissions):\n"
                        + "• commands — команды в чате (.cmd)\n"
                        + "• send_messages — отправка и изменение исходящих сообщений\n"
                        + "• read_messages — чтение входящих сообщений в фоне\n"
                        + "• message_menu — кнопки в меню сообщений, чата, профиля и шапке\n"
                        + "• ui — окна BottomSheet, Alert, Prompt и работа с полем ввода\n"
                        + "• toast — уведомления (Bulletins)\n"
                        + "• clipboard — копирование в буфер обмена\n"
                        + "• storage — изолированное key-value хранилище\n"
                        + "• network — HTTP/HTTPS запросы (всегда запрашивается явно!)\n\n"
                        + "Безопасность: доступ к ключам сессии Telegram и файловой системе жёстко заблокирован. "
                        + "Crash-Guard автоматически остановит плагин, если он зависнет (>220 мс в UI) или упадёт 3 раза подряд."
                        : "Available permissions (__permissions__ / @permissions):\n"
                        + "• commands — chat commands (.cmd)\n"
                        + "• send_messages — send & transform outgoing messages\n"
                        + "• read_messages — background incoming messages\n"
                        + "• message_menu — message, chat, profile menu & top bar buttons\n"
                        + "• ui — BottomSheets, Alerts, Prompts & chat draft access\n"
                        + "• toast — on-screen Bulletins\n"
                        + "• clipboard — clipboard copy\n"
                        + "• storage — isolated key-value storage\n"
                        + "• network — HTTP/HTTPS requests (never auto-granted!)\n\n"
                        + "Safety: Telegram auth keys and filesystem access are strictly blocked. "
                        + "Crash-Guard automatically disables any plugin that hangs (>220ms on UI) or throws 3 errors in a row.",
                null, null, null);

        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                "Plugin API v3",
                ru ? "Для .xfetch достаточно commands и device_info. В onCommand поле cmd.name содержит имя без точки. Команда выполняется до onSendMessage.\n"
                        + "В modify, sendMessage и editMessage доступны parseMode (markdown или html) и entities с позициями UTF-16. Для ответа укажи replyToMsgId.\n"
                        + "getNetworkInfo() требует network_info. Для editMessage и deleteMessage нужно manage_messages. forwardMessage и sendMedia работают с сообщениями из кэша и требуют read_messages и send_messages. HTTP без колбэка возвращает Promise."
                        : "For .xfetch declare commands and device_info. onCommand runs before onSendMessage and cmd.name omits the dot.\n"
                        + "Use parseMode (markdown or html) or UTF-16 entities in modify, sendMessage and editMessage. Use replyToMsgId to reply.\n"
                        + "getNetworkInfo() requires network_info. editMessage and deleteMessage require manage_messages. forwardMessage and sendMedia use cached messages with read_messages and send_messages. HTTP without a callback returns a Promise.",
                "// @id lotus_xfetch_example\n// @name XFetch Example\n// @minApi 3\n// @targetApi 3\n"
                        + "// @permissions commands, device_info\n"
                        + "registerPlugin({\n  onCommand: function(cmd) {\n"
                        + "    if (cmd.name !== 'xfetch') return;\n"
                        + "    var d = lotus.getDeviceInfo();\n"
                        + "    return {action:'modify', parseMode:'markdown', text: '> ' + d.manufacturer + ' ' + d.model + '\\n```text\\nAndroid ' + d.androidVersion + '\\nRAM ' + d.ramUsedMb + '/' + d.ramTotalMb + ' MiB\\n```'};\n  }\n});",
                ru ? "Копировать пример .xfetch" : "Copy .xfetch example", null);

        // API v2 Additions Card
        addSectionCard(content, context, cardBgColor, textPrimary, textSecondary, accent, isDark,
                ru ? "Новое в Plugin API v2" : "What's New in Plugin API v2",
                ru
                        ? "• HTTP v2: lotus.httpGet / lotus.httpPost / lotus.httpRequest (GET/POST/PUT/PATCH/DELETE, до 512 КБ, inline-коллбэки и res.json())\n"
                        + "• Таймеры: lotus.setTimeout / clearTimeout / setInterval / clearInterval (автоочистка при выгрузке)\n"
                        + "• Шина событий: lotus.on(event, fn) / lotus.off(event) / lotus.emit(event, data)\n"
                        + "• Контекст и навигация: lotus.getMe(), расширенный getCurrentChat(), openChat(id), openUsername('@user'), sendMessage(id, text, { silent: true })\n"
                        + "• Хранилище и буфер: getStorageJson / setStorageJson / getStorageKeys / clearStorage / getClipboard()\n"
                        + "• Криптография: lotus.sha256(s), lotus.md5(s), lotus.uuid()"
                        : "• HTTP v2: lotus.httpGet / lotus.httpPost / lotus.httpRequest (GET/POST/PUT/PATCH/DELETE, up to 512 KB, inline callbacks & res.json())\n"
                        + "• Timers: lotus.setTimeout / clearTimeout / setInterval / clearInterval (auto-cleaned on unload)\n"
                        + "• Event Bus: lotus.on(event, fn) / lotus.off(event) / lotus.emit(event, data)\n"
                        + "• Context & Navigation: lotus.getMe(), richer getCurrentChat(), openChat(id), openUsername('@user'), sendMessage(id, text, { silent: true })\n"
                        + "• Storage & Clipboard: getStorageJson / setStorageJson / getStorageKeys / clearStorage / getClipboard()\n"
                        + "• Crypto: lotus.sha256(s), lotus.md5(s), lotus.uuid()",
                "lotus.httpPost('https://api.example.com/v1', { q: 'hi' }, function(res) {\n"
                        + "  if (res.ok) lotus.toast(JSON.stringify(res.json()));\n"
                        + "});\n"
                        + "lotus.setTimeout(function() { lotus.emit('ping', { ok: true }); }, 1500);",
                ru ? "Копировать пример v2" : "Copy v2 snippet",
                null);

        scroll.addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        fragmentView = container;
        return fragmentView;
    }

    private LinearLayout makeCard(Context ctx, int bgColor, int strokeColor) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(bgColor);
        if (strokeColor != 0) {
            bg.setStroke(dp(1), ColorUtils.setAlphaComponent(strokeColor, 65));
        }
        card.setBackground(bg);
        return card;
    }

    private void addCard(LinearLayout parent, View card) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        parent.addView(card, lp);
    }

    private void addSectionCard(
            LinearLayout parent,
            Context ctx,
            int cardBg,
            int textPrimary,
            int textSecondary,
            int accent,
            boolean isDark,
            String title,
            String body,
            String codeSnippet,
            String copyLabel,
            Runnable onOpenInEditor
    ) {
        LinearLayout card = makeCard(ctx, cardBg, 0);

        TextView titleTv = new TextView(ctx);
        titleTv.setText(title);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16.5f);
        titleTv.setTypeface(AndroidUtilities.bold());
        titleTv.setTextColor(textPrimary);
        card.addView(titleTv);

        TextView bodyTv = new TextView(ctx);
        bodyTv.setText(body);
        bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        bodyTv.setTextColor(textSecondary);
        bodyTv.setLineSpacing(dp(2.5f), 1f);
        bodyTv.setTextIsSelectable(true);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(6);
        card.addView(bodyTv, bLp);

        if (codeSnippet != null && !codeSnippet.isEmpty()) {
            HorizontalScrollView hScroll = new HorizontalScrollView(ctx);
            hScroll.setHorizontalScrollBarEnabled(false);
            GradientDrawable codeBg = new GradientDrawable();
            codeBg.setCornerRadius(dp(12));
            codeBg.setColor(ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 16 : 10));
            hScroll.setBackground(codeBg);

            TextView codeTv = new TextView(ctx);
            codeTv.setText(codeSnippet);
            codeTv.setTypeface(Typeface.MONOSPACE);
            codeTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            codeTv.setTextColor(textPrimary);
            codeTv.setLineSpacing(dp(2), 1f);
            codeTv.setPadding(dp(12), dp(10), dp(12), dp(10));
            codeTv.setTextIsSelectable(true);
            hScroll.addView(codeTv);

            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cLp.topMargin = dp(10);
            card.addView(hScroll, cLp);

            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(10);

            TextView copyBtn = makePillButton(ctx, copyLabel != null ? copyLabel : getString(R.string.Copy),
                    ColorUtils.setAlphaComponent(accent, isDark ? 45 : 26), accent);
            copyBtn.setOnClickListener(v -> {
                AndroidUtilities.addToClipboard(codeSnippet);
                BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
            });
            LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            if (onOpenInEditor != null) {
                cpLp.rightMargin = dp(8);
            }
            btnRow.addView(copyBtn, cpLp);

            if (onOpenInEditor != null) {
                TextView editBtn = makePillButton(ctx, isRu() ? "Открыть в редакторе" : "Open in Editor", accent, Color.WHITE);
                editBtn.setOnClickListener(v -> onOpenInEditor.run());
                btnRow.addView(editBtn, new LinearLayout.LayoutParams(0, dp(38), 1f));
            }
            card.addView(btnRow, rLp);
        }

        addCard(parent, card);
    }

    private static TextView makePillButton(Context ctx, String label, int bgColor, int fgColor) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setGravity(Gravity.CENTER);
        btn.setTextColor(fgColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(bgColor);
        btn.setBackground(bg);
        btn.setClickable(true);
        return btn;
    }
}
