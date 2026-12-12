package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.LotusIconPackManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Telegram UI Icon Packs selector & custom .lotusicons/.zip pack loader.
 */
public class LotusIconPacksActivity extends UniversalFragment {

    private static final int ID_IMPORT_FILE = 3;
    private static final int ID_RESCAN = 1;
    private static final int ID_COPY_PATH = 2;
    private static final int ID_PACK_BASE = 100;
    private static final int REQ_IMPORT_PACK = 47291;

    private List<LotusIconPackManager.IconPackInfo> packs = new ArrayList<>();

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        packs = LotusIconPackManager.getInstance().getAllPacks(true);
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
        return getString(R.string.LotusIconPacksTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        LotusIconPackManager mgr = LotusIconPackManager.getInstance();
        String activeId = mgr.getActivePackId();

        items.add(UItem.asHeader(getString(R.string.LotusIconPacksBuiltinSection)));
        for (int i = 0; i < packs.size(); i++) {
            LotusIconPackManager.IconPackInfo p = packs.get(i);
            if (!p.builtIn) continue;
            boolean selected = p.id.equals(activeId);
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_PACK_BASE + i,
                    R.drawable.ic_lotus_logo_round,
                    p.accentColor,
                    p.name,
                    p.description,
                    selected ? "✓" : ""));
        }

        boolean hasCustom = false;
        for (int i = 0; i < packs.size(); i++) {
            if (!packs.get(i).builtIn) {
                hasCustom = true;
                break;
            }
        }
        if (hasCustom) {
            items.add(UItem.asHeader(getString(R.string.LotusIconPacksCustomSection)));
            for (int i = 0; i < packs.size(); i++) {
                LotusIconPackManager.IconPackInfo p = packs.get(i);
                if (p.builtIn) continue;
                boolean selected = p.id.equals(activeId);
                items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                        ID_PACK_BASE + i,
                        R.drawable.msg_folders,
                        p.accentColor,
                        p.name + " · v" + p.version,
                        p.author + " — " + p.description,
                        selected ? "✓" : ""));
            }
        }

        items.add(UItem.asHeader(getString(R.string.LotusIconPacksImportSection)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_IMPORT_FILE, R.drawable.msg_openin, 0,
                getString(R.string.LotusIconPacksImportFile),
                ".lotusicons / .zip",
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_RESCAN, R.drawable.msg_retry, 0xFF2EB88B,
                getString(R.string.LotusIconPacksRescan),
                mgr.getIconPacksDirDisplayPath(),
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_COPY_PATH, R.drawable.msg_copy, 0xFF5D7DF5,
                getString(R.string.LotusIconPacksCopyPath),
                getString(R.string.LotusIconPacksCopyPathInfo),
                null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        LotusIconPackManager mgr = LotusIconPackManager.getInstance();
        if (item.id == ID_IMPORT_FILE) {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                startActivityForResult(intent, REQ_IMPORT_PACK);
            } catch (Throwable ignore) {
            }
            return;
        }
        if (item.id == ID_RESCAN) {
            packs = mgr.getAllPacks(true);
            listView.adapter.update(true);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusIconPacksRescanned)).show();
            return;
        }
        if (item.id == ID_COPY_PATH) {
            AndroidUtilities.addToClipboard(mgr.getIconPacksDirDisplayPath());
            BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
            return;
        }
        if (item.id >= ID_PACK_BASE) {
            int idx = item.id - ID_PACK_BASE;
            if (idx >= 0 && idx < packs.size()) {
                LotusIconPackManager.IconPackInfo chosen = packs.get(idx);
                mgr.setActivePackId(chosen.id);
                if (parentLayout != null) {
                    parentLayout.rebuildAllFragmentViews(false, false);
                }
                listView.adapter.update(true);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, chosen.name).show();
            }
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_IMPORT_PACK && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            Context ctx = getParentActivity();
            if (ctx == null) return;
            Uri uri = data.getData();
            LotusIconPackManager mgr = LotusIconPackManager.getInstance();
            LotusIconPackManager.IconPackInfo imported = mgr.importPackFromUri(ctx, uri);
            if (imported != null) {
                packs = mgr.getAllPacks(true);
                mgr.setActivePackId(imported.id);
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, imported.name).show();
            } else {
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusIconPacksImportFailed)).show();
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
