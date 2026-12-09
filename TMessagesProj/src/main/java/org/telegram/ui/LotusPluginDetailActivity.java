package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusPluginCell;
import org.telegram.ui.Components.lotus.LotusPluginInstallSheet;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.plugins.LotusPluginEngine;
import org.telegram.utils.lotus.plugins.LotusPluginIconManager;
import org.telegram.utils.lotus.plugins.LotusPluginModels;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PermissionInfo;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginLanguage;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginRecord;
import org.telegram.utils.lotus.plugins.LotusPluginModels.SettingSpec;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Detail, declarative Settings DSL, Editor, Profiler Console, Share & Uninstall screen
 * for a single installed LotusPlugin.
 */
public class LotusPluginDetailActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int REQUEST_PICK_ICON_IMAGE = 4918;

    private static final int ID_TOGGLE = 1;
    private static final int ID_EDIT_CODE = 2;
    private static final int ID_CONSOLE = 3;
    private static final int ID_RELOAD = 4;
    private static final int ID_SHARE = 5;
    private static final int ID_DELETE = 6;
    private static final int ID_PICK_ICON = 7;
    private static final int ID_RESET_ICON = 8;
    private static final int ID_SETTING_BASE = 1000;

    private final String pluginId;
    private List<SettingSpec> currentSpecs = new ArrayList<>();

    public LotusPluginDetailActivity(@NonNull String pluginId) {
        this.pluginId = pluginId;
    }

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusPluginsUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusPluginsUpdated);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.lotusPluginsUpdated && listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawingMode(RecyclerListView.SectionsDrawingMode.FULL_BACKGROUND);
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        PluginRecord rec = LotusPluginEngine.getInstance().getPlugin(pluginId);
        return rec != null ? rec.meta.name : getString(R.string.LotusPluginsTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        LotusPluginEngine engine = LotusPluginEngine.getInstance();
        PluginRecord rec = engine.getPlugin(pluginId);
        if (rec == null) {
            return;
        }
        int accent = rec.meta.accentColor != 0 ? rec.meta.accentColor : 0xFF9C5BFF;
        String statusLine;
        if (rec.autoDisabledByCrash) {
            statusLine = "⚠ " + getString(R.string.LotusPluginCrashGuardPaused);
        } else if (rec.enabled && !rec.loaded) {
            statusLine = "⚠ " + (!TextUtils.isEmpty(rec.lastError) ? rec.lastError : getString(R.string.LotusPluginLoadError));
        } else if (rec.enabled && rec.loaded) {
            statusLine = !TextUtils.isEmpty(rec.getPerfSummary())
                    ? ("● " + getString(R.string.LotusPluginActiveBadge) + " · v" + rec.meta.version + " · @" + rec.meta.author + " · " + rec.getPerfSummary())
                    : ("● " + getString(R.string.LotusPluginActiveBadge) + " · v" + rec.meta.version + " · @" + rec.meta.author);
        } else {
            statusLine = getString(R.string.LotusStatusOff) + " · v" + rec.meta.version + " · @" + rec.meta.author;
        }

        items.add(UItem.asHeader(rec.meta.name));
        LotusPluginCell.Data heroData = new LotusPluginCell.Data(
                rec.meta,
                true,
                rec.enabled,
                rec.loaded,
                rec.autoDisabledByCrash || (rec.enabled && !rec.loaded),
                statusLine,
                null,
                0,
                next -> {
                    boolean ok = engine.setPluginEnabled(pluginId, next);
                    if (next && !ok && !TextUtils.isEmpty(rec.lastError)) {
                        BulletinFactory.of(LotusPluginDetailActivity.this).createErrorBulletin(rec.lastError).show();
                    }
                    listView.adapter.update(true);
                }
        );
        items.add(LotusPluginCell.Factory.of(ID_TOGGLE, heroData));

        // Dynamic declarative settings from plugin's settings() method
        currentSpecs = new ArrayList<>(rec.settings);
        if (!currentSpecs.isEmpty()) {
            SharedPreferences cfg = engine.getPluginSettingsPrefs(pluginId);
            for (int i = 0; i < currentSpecs.size(); i++) {
                SettingSpec spec = currentSpecs.get(i);
                int itemId = ID_SETTING_BASE + i;
                switch (spec.type) {
                    case "header":
                        items.add(UItem.asHeader(spec.title));
                        break;
                    case "divider":
                        items.add(UItem.asShadow(spec.subtitle));
                        break;
                    case "switch": {
                        boolean defBool = "true".equalsIgnoreCase(spec.defaultValue) || "1".equals(spec.defaultValue);
                        String raw = cfg.getString(spec.key, null);
                        boolean checked = raw == null ? defBool : ("true".equalsIgnoreCase(raw) || "1".equals(raw));
                        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                                itemId, R.drawable.msg_settings, accent,
                                spec.title,
                                TextUtils.isEmpty(spec.subtitle) ? null : spec.subtitle,
                                checked));
                        break;
                    }
                    case "input": {
                        String val = cfg.contains(spec.key) ? cfg.getString(spec.key, spec.defaultValue) : spec.defaultValue;
                        String preview = !TextUtils.isEmpty(val) ? (val.length() > 24 ? val.substring(0, 24) + "…" : val) : "—";
                        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                                itemId, R.drawable.msg_edit, accent,
                                spec.title,
                                TextUtils.isEmpty(spec.subtitle) ? null : spec.subtitle,
                                preview));
                        break;
                    }
                    case "selector": {
                        String val = cfg.contains(spec.key) ? cfg.getString(spec.key, spec.defaultValue) : spec.defaultValue;
                        int idx = 0;
                        try {
                            idx = Integer.parseInt(val);
                        } catch (Throwable ignore) {
                            int found = spec.options.indexOf(val);
                            if (found >= 0) idx = found;
                        }
                        String label = (idx >= 0 && idx < spec.options.size()) ? spec.options.get(idx) : val;
                        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                                itemId, R.drawable.msg_list, accent,
                                spec.title,
                                TextUtils.isEmpty(spec.subtitle) ? null : spec.subtitle,
                                label));
                        break;
                    }
                    case "button":
                        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                                itemId, R.drawable.msg_instant, accent,
                                spec.title,
                                TextUtils.isEmpty(spec.subtitle) ? null : spec.subtitle,
                                null));
                        break;
                    case "text":
                    default:
                        items.add(UItem.asShadow(
                                TextUtils.isEmpty(spec.subtitle) ? spec.title : (spec.title + ": " + spec.subtitle)
                        ));
                        break;
                }
            }
        }

        // Permissions summary
        if (!rec.meta.permissions.isEmpty()) {
            StringBuilder permSummary = new StringBuilder();
            for (int i = 0; i < rec.meta.permissions.size(); i++) {
                PermissionInfo pi = LotusPluginModels.describePermission(rec.meta.permissions.get(i));
                if (i > 0) permSummary.append(" · ");
                permSummary.append(pi.title);
            }
            items.add(UItem.asHeader(getString(R.string.LotusPluginPermissionsTitle)));
            items.add(UItem.asShadow(permSummary.toString()));
        }

        // Developer & Management tools
        items.add(UItem.asHeader(getString(R.string.LotusPluginToolsSection)));
        boolean hasCustomImg = LotusPluginIconManager.getInstance().hasCustomOverride(pluginId);
        String iconCodeHint = rec.meta.language == PluginLanguage.PYTHON
                ? getString(R.string.LotusPluginIconCodeHintPy)
                : getString(R.string.LotusPluginIconCodeHintJs);
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_PICK_ICON, R.drawable.msg_gallery, 0,
                getString(R.string.LotusPluginSetCustomIcon),
                iconCodeHint,
                hasCustomImg ? getString(R.string.LotusPluginCustomIconBadge) : null));
        if (hasCustomImg) {
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_RESET_ICON, R.drawable.msg_reset, 0xFF8A96A6,
                    getString(R.string.LotusPluginResetCustomIcon),
                    null,
                    null));
        }
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_EDIT_CODE, R.drawable.msg_edit, 0xFF5D7DF5,
                getString(R.string.LotusPluginEditCode),
                getString(R.string.LotusPluginEditCodeInfo),
                rec.meta.language.badge));
        String perfBadge = TextUtils.isEmpty(rec.getPerfSummary()) ? String.valueOf(rec.getLogsSnapshot().size()) : rec.getPerfSummary();
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CONSOLE, R.drawable.msg_info, 0xFF2FA8E0,
                getString(R.string.LotusPluginConsole),
                getString(R.string.LotusPluginConsoleInfo),
                perfBadge));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_RELOAD, R.drawable.msg_retry, 0xFF2EB88B,
                getString(R.string.LotusPluginReload),
                null,
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_SHARE, R.drawable.msg_share, 0xFF9C5BFF,
                getString(R.string.LotusPluginShareFile),
                rec.meta.id + rec.meta.language.extension,
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_DELETE, R.drawable.msg_delete, 0xFFEF4444,
                getString(R.string.LotusPluginUninstall),
                null,
                null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        LotusPluginEngine engine = LotusPluginEngine.getInstance();
        PluginRecord rec = engine.getPlugin(pluginId);
        if (rec == null) {
            finishFragment();
            return;
        }
        if (item.id == ID_TOGGLE) {
            boolean next = !rec.enabled;
            engine.setPluginEnabled(pluginId, next);
            if (next && !rec.loaded && !TextUtils.isEmpty(rec.lastError)) {
                BulletinFactory.of(this).createErrorBulletin(rec.lastError).show();
            }
            listView.adapter.update(true);
            return;
        }
        if (item.id == ID_PICK_ICON) {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                startActivityForResult(intent, REQUEST_PICK_ICON_IMAGE);
            } catch (Throwable t) {
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
            }
            return;
        }
        if (item.id == ID_RESET_ICON) {
            LotusPluginIconManager.getInstance().clearCustomIcon(pluginId);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusPluginCustomIconReset)).show();
            listView.adapter.update(true);
            return;
        }
        if (item.id == ID_EDIT_CODE) {
            String src = engine.readPluginSource(pluginId);
            if (src != null) {
                LotusPluginInstallSheet.showCodeEditorSheet(this, pluginId, src, () -> {
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                });
            }
            return;
        }
        if (item.id == ID_CONSOLE) {
            LotusPluginInstallSheet.showConsoleSheet(this, rec);
            return;
        }
        if (item.id == ID_RELOAD) {
            boolean ok = engine.reloadPlugin(pluginId);
            if (ok) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusPluginReloaded)).show();
            } else {
                BulletinFactory.of(this).createErrorBulletin(rec.lastError != null ? rec.lastError : getString(R.string.LotusPluginLoadError)).show();
            }
            listView.adapter.update(true);
            return;
        }
        if (item.id == ID_SHARE) {
            sharePluginFile(rec);
            return;
        }
        if (item.id == ID_DELETE) {
            AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
            builder.setTitle(getString(R.string.LotusPluginUninstall));
            builder.setMessage(getString(R.string.LotusPluginUninstallConfirm) + " «" + rec.meta.name + "»?");
            builder.setNegativeButton(getString(R.string.Cancel), null);
            builder.setPositiveButton(getString(R.string.Delete), (d, w) -> {
                engine.deletePlugin(pluginId);
                finishFragment();
            });
            showDialog(builder.create());
            return;
        }

        if (item.id >= ID_SETTING_BASE && item.id < ID_SETTING_BASE + currentSpecs.size()) {
            SettingSpec spec = currentSpecs.get(item.id - ID_SETTING_BASE);
            handleSettingClick(engine, spec);
        }
    }

    private void handleSettingClick(LotusPluginEngine engine, SettingSpec spec) {
        SharedPreferences cfg = engine.getPluginSettingsPrefs(pluginId);
        switch (spec.type) {
            case "switch": {
                boolean defBool = "true".equalsIgnoreCase(spec.defaultValue) || "1".equals(spec.defaultValue);
                String raw = cfg.getString(spec.key, null);
                boolean current = raw == null ? defBool : ("true".equalsIgnoreCase(raw) || "1".equals(raw));
                boolean next = !current;
                cfg.edit().putString(spec.key, String.valueOf(next)).apply();
                if (!TextUtils.isEmpty(spec.onChangeCallbackId)) {
                    engine.invokePluginCallback(pluginId, spec.onChangeCallbackId, next);
                }
                listView.adapter.update(true);
                break;
            }
            case "input": {
                Context ctx = getParentActivity();
                if (ctx == null) return;
                String currentVal = cfg.contains(spec.key) ? cfg.getString(spec.key, spec.defaultValue) : spec.defaultValue;
                EditText input = new EditText(ctx);
                input.setText(currentVal);
                input.setSelection(input.getText().length());
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
                input.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
                FrameLayout wrap = new FrameLayout(ctx);
                wrap.setPadding(dp(22), dp(8), dp(22), dp(4));
                wrap.addView(input);

                AlertDialog.Builder b = new AlertDialog.Builder(ctx, getResourceProvider());
                b.setTitle(spec.title);
                if (!TextUtils.isEmpty(spec.subtitle)) {
                    b.setMessage(spec.subtitle);
                }
                b.setView(wrap);
                b.setNegativeButton(getString(R.string.Cancel), null);
                b.setPositiveButton(getString(R.string.Save), (d, w) -> {
                    String nextVal = input.getText() != null ? input.getText().toString() : "";
                    cfg.edit().putString(spec.key, nextVal).apply();
                    if (!TextUtils.isEmpty(spec.onChangeCallbackId)) {
                        engine.invokePluginCallback(pluginId, spec.onChangeCallbackId, nextVal);
                    }
                    listView.adapter.update(true);
                });
                showDialog(b.create());
                break;
            }
            case "selector": {
                if (spec.options.isEmpty()) return;
                String val = cfg.contains(spec.key) ? cfg.getString(spec.key, spec.defaultValue) : spec.defaultValue;
                int selIdx = 0;
                try {
                    selIdx = Integer.parseInt(val);
                } catch (Throwable ignore) {
                    int found = spec.options.indexOf(val);
                    if (found >= 0) selIdx = found;
                }
                CharSequence[] labels = spec.options.toArray(new CharSequence[0]);
                LotusSettingsActivity.showRadioChoiceDialog(this, spec.title, labels, selIdx, picked -> {
                    cfg.edit().putString(spec.key, String.valueOf(picked)).apply();
                    listView.adapter.update(true);
                });
                break;
            }
            case "button": {
                engine.invokeSettingsButtonAction(pluginId, spec.actionName);
                break;
            }
        }
    }

    private void sharePluginFile(PluginRecord rec) {
        if (getParentActivity() == null) return;
        File exported = LotusPluginEngine.getInstance().exportPluginForSharing(rec.meta.id);
        if (exported == null || !exported.isFile()) {
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(getParentActivity(), ApplicationLoader.getApplicationId() + ".provider", exported);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/octet-stream");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getParentActivity().startActivity(Intent.createChooser(share, rec.meta.name));
        } catch (Throwable t) {
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode == REQUEST_PICK_ICON_IMAGE && resultCode == Activity.RESULT_OK && data != null && data.getData() != null && getParentActivity() != null) {
            boolean saved = LotusPluginIconManager.getInstance().saveCustomIconFromUri(getParentActivity(), pluginId, data.getData());
            if (saved) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusPluginCustomIconSaved)).show();
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
            } else {
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
