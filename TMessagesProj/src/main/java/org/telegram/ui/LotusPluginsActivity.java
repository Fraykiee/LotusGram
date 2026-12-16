package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusPluginCell;
import org.telegram.ui.Components.lotus.LotusPluginInstallSheet;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.plugins.LotusPluginCatalog;
import org.telegram.utils.lotus.plugins.LotusPluginEngine;
import org.telegram.utils.lotus.plugins.LotusPluginModels;
import org.telegram.utils.lotus.plugins.LotusPluginModels.CatalogTemplate;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginMeta;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginRecord;
import org.telegram.utils.settings.SharedSettings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Modern 3-state Plugins Manager for LotusGram:
 * 1) Enabled + Installed: Master toggle card (`ic_lotus_plugins`), 3-pill segmented bar
 *    (Installed N | Catalog | From file), rounded plugin cards with version pills,
 *    inline switch & overflow `⋮`, plus a floating bottom pink CTA pill.
 * 2) Enabled + Empty: Clean unboxed centered empty state with folder illustration & dual pill CTAs.
 * 3) Disabled: Master toggle card OFF + clean muted centered disabled state with 1-tap enable pill.
 */
public class LotusPluginsActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int REQUEST_PICK_PLUGIN_FILE = 4917;

    private static final int MENU_SEARCH = 1;
    private static final int MENU_MORE = 2;

    private static final int SUB_IMPORT_FILE = 20;
    private static final int SUB_CREATE_PY = 21;
    private static final int SUB_CREATE_JS = 22;
    private static final int SUB_IMPORT_CLIPBOARD = 23;
    private static final int SUB_SCAN_FOLDER = 24;
    private static final int SUB_DOCS = 25;
    private static final int SUB_SAFE_MODE = 26;

    private static final int TAB_INSTALLED = 0;
    private static final int TAB_GALLERY = 1;
    private static final int TAB_FILE = 2;

    private static final int ID_MASTER_CARD = 1;
    private static final int ID_SEGMENTED_BAR = 2;
    private static final int ID_EMPTY_STATE = 3;
    private static final int ID_DISABLED_STATE = 4;
    private static final int ID_SAFE_MODE_BANNER = 5;
    private static final int ID_BOTTOM_SPACER = 6;

    private static final int ID_INSTALLED_BASE = 1000;
    private static final int ID_CATALOG_BASE = 2000;

    private int activeTab = TAB_INSTALLED;
    private String searchQuery = "";
    private List<PluginRecord> displayedInstalled = new ArrayList<>();
    private List<CatalogTemplate> displayedCatalog = new ArrayList<>();

    private MasterToggleCardView masterCardView;
    private SegmentedActionBarView segmentedBarView;
    private EmptyPluginsStateView emptyStateView;
    private DisabledPluginsStateView disabledStateView;
    private FrameLayout bottomCtaWrapper;
    private TextView bottomCtaButton;
    private boolean enablePromptShown = false;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusPluginsUpdated);
        if (SharedSettings.lotusPluginsEnabled.get()) {
            org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
                LotusPluginEngine engine = LotusPluginEngine.getInstance();
                engine.ensureInitializedSync();
                engine.syncDropInFolder();
                AndroidUtilities.runOnUIThread(this::refreshList);
            });
        }
        return super.onFragmentCreate();
    }

    @Override
    public void onTransitionAnimationEnd(boolean isOpen, boolean backward) {
        super.onTransitionAnimationEnd(isOpen, backward);
        if (isOpen && !backward && !enablePromptShown && !SharedSettings.lotusPluginsEnabled.get()) {
            enablePromptShown = true;
            showEnablePluginsPrompt();
        }
    }

    private void showEnablePluginsPrompt() {
        if (getParentActivity() == null) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(getString(R.string.LotusPluginsEnable));
        builder.setMessage(getString(R.string.LotusPluginsEnableInfo));
        builder.setPositiveButton(getString(R.string.LotusYes), (d, w) -> {
            SharedSettings.lotusPluginsEnabled.set(true);
            LotusPluginEngine.getInstance().onMasterToggleOrSafeModeChanged();
            org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
                LotusPluginEngine engine = LotusPluginEngine.getInstance();
                engine.ensureInitializedSync();
                engine.syncDropInFolder();
                AndroidUtilities.runOnUIThread(this::refreshList);
            });
            refreshList();
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusPluginsUpdated);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.lotusPluginsUpdated && listView != null && listView.adapter != null) {
            refreshList();
        }
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);

        masterCardView = new MasterToggleCardView(context, getResourceProvider(), () -> {
            SharedSettings.lotusPluginsEnabled.toggle();
            LotusPluginEngine.getInstance().onMasterToggleOrSafeModeChanged();
            refreshList();
        });

        segmentedBarView = new SegmentedActionBarView(
                context,
                getResourceProvider(),
                () -> selectTab(TAB_INSTALLED),
                () -> selectTab(TAB_GALLERY),
                () -> selectTab(TAB_FILE)
        );

        emptyStateView = new EmptyPluginsStateView(
                context,
                getResourceProvider(),
                () -> selectTab(TAB_GALLERY),
                this::openFilePicker
        );

        disabledStateView = new DisabledPluginsStateView(
                context,
                getResourceProvider(),
                () -> {
                    SharedSettings.lotusPluginsEnabled.set(true);
                    LotusPluginEngine.getInstance().onMasterToggleOrSafeModeChanged();
                    refreshList();
                }
        );

        fragmentView = super.createView(context);
        // Disable automatic white section boxes so cards & empty/disabled states sit cleanly on window bg
        listView.setSectionsDrawBackground(false);
        if (listView.adapter != null) {
            listView.adapter.setApplyBackground(false);
        }
        listView.setClipToPadding(false);
        attachTabSwipeGesture(listView);

        // Floating sticky bottom CTA pill (visible when plugins system is ON and plugins/catalog are shown)
        if (fragmentView instanceof FrameLayout) {
            FrameLayout rootFrame = (FrameLayout) fragmentView;
            bottomCtaWrapper = new FrameLayout(context);
            bottomCtaWrapper.setPadding(dp(16), dp(8), dp(16), dp(14));

            bottomCtaButton = new TextView(context);
            bottomCtaButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            bottomCtaButton.setTypeface(AndroidUtilities.bold());
            bottomCtaButton.setGravity(Gravity.CENTER);
            bottomCtaButton.setText(getString(R.string.LotusPluginUploadPillCta));
            bottomCtaButton.setTextColor(Color.WHITE);
            Drawable dlIcon = ContextCompat.getDrawable(context, R.drawable.msg_download);
            if (dlIcon != null) {
                dlIcon = dlIcon.mutate();
                dlIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
                dlIcon.setBounds(0, 0, dp(20), dp(20));
                bottomCtaButton.setCompoundDrawables(dlIcon, null, null, null);
                bottomCtaButton.setCompoundDrawablePadding(dp(8));
            }
            bottomCtaButton.setPadding(dp(20), 0, dp(20), 0);
            ScaleStateListAnimator.apply(bottomCtaButton, 0.015f, 1.2f);
            bottomCtaButton.setOnClickListener(v -> openFilePicker());
            bottomCtaWrapper.addView(bottomCtaButton, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 52, Gravity.CENTER));
            rootFrame.addView(bottomCtaWrapper, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));
            updateBottomCtaAppearance();
        }

        if (actionBar != null) {
            actionBar.setSubtitle(getString(R.string.LotusPluginsHeaderSubtitle));
            ActionBarMenu menu = actionBar.createMenu();
            ActionBarMenuItem searchItem = menu.addItem(MENU_SEARCH, R.drawable.outline_header_search)
                    .setIsSearchField(true)
                    .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                        @Override
                        public void onSearchCollapse() {
                            searchQuery = "";
                            refreshList();
                        }

                        @Override
                        public void onTextChanged(EditText editText) {
                            searchQuery = editText != null && editText.getText() != null
                                    ? editText.getText().toString().trim().toLowerCase(Locale.ROOT)
                                    : "";
                            refreshList();
                        }
                    });
            searchItem.setSearchFieldHint(getString(R.string.Search));

            ActionBarMenuItem moreMenu = menu.addItem(MENU_MORE, R.drawable.ic_ab_other);
            moreMenu.addSubItem(SUB_IMPORT_FILE, R.drawable.msg_openin, getString(R.string.LotusPluginImportFile));
            moreMenu.addSubItem(SUB_CREATE_PY, R.drawable.ic_lotus_python, getString(R.string.LotusPluginCreatePython));
            moreMenu.addSubItem(SUB_CREATE_JS, R.drawable.ic_lotus_js, getString(R.string.LotusPluginCreateJs));
            moreMenu.addSubItem(SUB_IMPORT_CLIPBOARD, R.drawable.msg_copy, getString(R.string.LotusPluginImportClipboard));
            moreMenu.addSubItem(SUB_SCAN_FOLDER, R.drawable.msg_folders, getString(R.string.LotusPluginScanFolder));
            moreMenu.addSubItem(SUB_SAFE_MODE, R.drawable.ic_lotus_safe_mode, getString(R.string.LotusPluginsSafeMode));
            moreMenu.addSubItem(SUB_DOCS, R.drawable.msg_info, getString(R.string.LotusPluginDocsTitle));

            actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
                @Override
                public void onItemClick(int id) {
                    if (id == -1) {
                        if (activeTab == TAB_GALLERY && LotusPluginEngine.getInstance().getAllPlugins().isEmpty() && TextUtils.isEmpty(searchQuery)) {
                            activeTab = TAB_INSTALLED;
                            refreshList();
                            return;
                        }
                        finishFragment();
                    } else if (id == SUB_DOCS) {
                        presentFragment(new LotusPluginDocsActivity());
                    } else if (id == SUB_IMPORT_FILE) {
                        openFilePicker();
                    } else if (id == SUB_CREATE_PY) {
                        openCodeEditor(LotusPluginCatalog.getBlankPythonStarterTemplate());
                    } else if (id == SUB_CREATE_JS) {
                        openCodeEditor(LotusPluginCatalog.getBlankStarterTemplate());
                    } else if (id == SUB_IMPORT_CLIPBOARD) {
                        importFromClipboard();
                    } else if (id == SUB_SCAN_FOLDER) {
                        scanDropInFolderNow();
                    } else if (id == SUB_SAFE_MODE) {
                        SharedSettings.lotusPluginsSafeMode.toggle();
                        LotusPluginEngine.getInstance().onMasterToggleOrSafeModeChanged();
                        BulletinFactory.of(LotusPluginsActivity.this).createSimpleBulletin(
                                R.raw.contact_check,
                                getString(R.string.LotusPluginsSafeMode) + ": " + getString(
                                        SharedSettings.lotusPluginsSafeMode.get() ? R.string.LotusStatusOn : R.string.LotusStatusOff)
                        ).show();
                        refreshList();
                    }
                }
            });
        }
        return fragmentView;
    }

    private void updateBottomCtaAppearance() {
        if (bottomCtaButton == null || bottomCtaWrapper == null) return;
        int accent = LotusSettingsUI.resolveAccent(getResourceProvider());
        bottomCtaButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(26), accent, ColorUtils.blendARGB(accent, Color.BLACK, 0.14f)));
        bottomCtaWrapper.setPadding(dp(16), dp(8), dp(16), dp(14) + AndroidUtilities.navigationBarHeight);
    }

    private void refreshList() {
        updateBottomCtaAppearance();
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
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
        return getString(R.string.LotusPluginsTitle);
    }

    private boolean edgeSwipe;

    @Override
    public boolean isSwipeBackEnabled(MotionEvent event) {
        if (event == null || !SharedSettings.lotusPluginsEnabled.get()) return true;
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) edgeSwipe = event.getX() <= dp(24);
        return edgeSwipe || activeTab == TAB_INSTALLED;
    }

    private void selectTab(int tab) {
        if (tab < TAB_INSTALLED || tab > TAB_FILE || tab == activeTab || listView == null) return;
        int direction = tab > activeTab ? 1 : -1;
        activeTab = tab;
        listView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
        listView.stopScroll();
        listView.adapter.update(false);
        listView.scrollToPosition(0);
        listView.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                listView.getViewTreeObserver().removeOnPreDrawListener(this);
                if (activeTab != tab) return true;
                for (int n = 0; n < listView.getChildCount(); n++) {
                    View row = listView.getChildAt(n);
                    if (listView.getChildAdapterPosition(row) < 2) continue;
                    android.view.animation.TranslateAnimation slide = new android.view.animation.TranslateAnimation(
                            direction * dp(46), 0, 0, 0);
                    slide.setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT);
                    slide.setDuration(300);
                    slide.setStartOffset(Math.min(90, n * 16));
                    slide.setFillBefore(true);
                    row.startAnimation(slide);
                }
                return true;
            }
        });
    }

    private void attachTabSwipeGesture(RecyclerListView targetList) {
        final int slop = android.view.ViewConfiguration.get(targetList.getContext()).getScaledTouchSlop();
        targetList.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            float downX, downY;
            boolean tracking;

            @Override public boolean onInterceptTouchEvent(RecyclerView rv, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getX();
                        downY = event.getY();
                        tracking = downX > dp(24) && downX < rv.getWidth() - dp(24)
                                && SharedSettings.lotusPluginsEnabled.get();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (!tracking) break;
                        float dx = Math.abs(event.getX() - downX);
                        float dy = Math.abs(event.getY() - downY);
                        if (dy > slop && dy >= dx) tracking = false;
                        else if (dx > slop && dx > dy * 1.4f) {
                            rv.getParent().requestDisallowInterceptTouchEvent(true);
                            return true;
                        }
                        break;
                    default:
                        tracking = false;
                }
                return false;
            }

            @Override public void onTouchEvent(RecyclerView rv, MotionEvent event) {
                if (event.getPointerCount() > 1 || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    tracking = false;
                }
                if (event.getActionMasked() != MotionEvent.ACTION_UP || !tracking) return;
                tracking = false;
                float dx = event.getX() - downX;
                if (Math.abs(dx) >= dp(40) && Math.abs(dx) > Math.abs(event.getY() - downY)) {
                    int next = activeTab + (dx < 0 ? 1 : -1);
                    rv.post(() -> selectTab(next));
                }
            }
        });
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        LotusPluginEngine engine = LotusPluginEngine.getInstance();
        List<PluginRecord> allInstalled = engine.getAllPlugins();
        List<CatalogTemplate> allCatalog = LotusPluginCatalog.getTemplates();
        boolean masterOn = SharedSettings.lotusPluginsEnabled.get();
        boolean safeMode = SharedSettings.lotusPluginsSafeMode.get();

        // 1. Master Toggle Card (icon + title/subtitle + switch)
        if (masterCardView != null) {
            masterCardView.bind(masterOn, true);
            items.add(UItem.asCustom(ID_MASTER_CARD, masterCardView));
        }

        // STATE 3: System Disabled
        if (!masterOn) {
            if (bottomCtaWrapper != null) {
                bottomCtaWrapper.setVisibility(View.GONE);
            }
            if (disabledStateView != null) {
                disabledStateView.updateColors();
                items.add(UItem.asCustom(ID_DISABLED_STATE, disabledStateView));
            }
            return;
        }

        if (safeMode) {
            items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                    ID_SAFE_MODE_BANNER, R.drawable.ic_lotus_safe_mode, 0xFFF59E0B,
                    getString(R.string.LotusPluginsSafeMode),
                    getString(R.string.LotusPluginsSafeModeActiveBanner),
                    true));
        }

        // 2. 3-pill segmented bar: [Installed N] | [Catalog] | [From file]
        if (segmentedBarView != null) {
            segmentedBarView.bind(activeTab, allInstalled.size());
            items.add(UItem.asCustom(ID_SEGMENTED_BAR, segmentedBarView));
        }

        if (activeTab == TAB_FILE) {
            if (bottomCtaWrapper != null) bottomCtaWrapper.setVisibility(View.GONE);
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(SUB_IMPORT_FILE, R.drawable.msg_download,
                    LotusSettingsUI.resolveAccent(getResourceProvider()), getString(R.string.LotusPluginsTabFromFile),
                    ".plugin  ·  .py  ·  .lplugin", null));
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(SUB_IMPORT_CLIPBOARD, R.drawable.msg_copy,
                    0xFF2EB88B, getString(R.string.LotusPluginImportClipboard), getString(R.string.LotusPluginImportClipboardInfo), null));
            items.add(UItem.asHeader(getString(R.string.LotusPluginToolsSection)));
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(SUB_CREATE_PY, R.drawable.ic_lotus_python,
                    0xFF5187E9, getString(R.string.LotusPluginCreatePython), null, null));
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(SUB_CREATE_JS, R.drawable.ic_lotus_js,
                    0xFFF59E0B, getString(R.string.LotusPluginCreateJs), null, null));
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(SUB_DOCS, R.drawable.msg_info,
                    0xFF9163EB, getString(R.string.LotusPluginDocsTitle), null, null));
            return;
        }

        // STATE 2: Enabled + Installed Tab + 0 Plugins (clean unboxed centered empty state)
        if (activeTab == TAB_INSTALLED && allInstalled.isEmpty() && TextUtils.isEmpty(searchQuery)) {
            if (bottomCtaWrapper != null) {
                bottomCtaWrapper.setVisibility(View.GONE);
            }
            if (emptyStateView != null) {
                emptyStateView.updateColors();
                items.add(UItem.asCustom(ID_EMPTY_STATE, emptyStateView));
            }
            return;
        }

        // STATE 1: Enabled + Installed or Catalog items
        if (bottomCtaWrapper != null) {
            bottomCtaWrapper.setVisibility(View.VISIBLE);
        }

        if (activeTab == TAB_INSTALLED) {
            displayedInstalled = new ArrayList<>();
            for (int i = 0; i < allInstalled.size(); i++) {
                PluginRecord rec = allInstalled.get(i);
                if (!matchesSearch(rec.meta.name, rec.meta.id, rec.meta.description, rec.meta.author, rec.meta.language.badge)) {
                    continue;
                }
                displayedInstalled.add(rec);
            }

            if (displayedInstalled.isEmpty()) {
                items.add(UItem.asShadow(getString(R.string.NoResult)));
            } else {
                for (int i = 0; i < displayedInstalled.size(); i++) {
                    final PluginRecord rec = displayedInstalled.get(i);
                    String footer = null;
                    if (rec.autoDisabledByCrash && rec.lastError != null && rec.lastError.startsWith("Execution timeout exceeded")) {
                        footer = getString(R.string.LotusPluginStartupTimeout);
                    } else if (rec.autoDisabledByCrash) {
                        footer = "⚠ Crash-Guard · " + (rec.lastError != null ? rec.lastError : getString(R.string.LotusPluginStatusError));
                    } else if (rec.enabled && !rec.loaded && !safeMode) {
                        footer = "⚠ " + (!TextUtils.isEmpty(rec.lastError) ? rec.lastError : getString(R.string.LotusPluginLoadError));
                    }
                    LotusPluginCell.Data cellData = new LotusPluginCell.Data(
                            rec.meta,
                            true,
                            rec.enabled,
                            rec.loaded,
                            rec.autoDisabledByCrash || (rec.enabled && !rec.loaded && !safeMode),
                            footer,
                            null,
                            0,
                            nextEnabled -> {
                                boolean ok = engine.setPluginEnabled(rec.meta.id, nextEnabled);
                                if (nextEnabled && !ok && !TextUtils.isEmpty(rec.lastError)) {
                                    BulletinFactory.of(LotusPluginsActivity.this).createErrorBulletin(rec.lastError).show();
                                }
                                refreshList();
                            },
                            anchor -> showPluginItemOptions(rec, anchor)
                    );
                    items.add(LotusPluginCell.Factory.of(ID_INSTALLED_BASE + i, cellData));
                }
            }
        } else {
            displayedCatalog = new ArrayList<>();
            for (int i = 0; i < allCatalog.size(); i++) {
                CatalogTemplate tpl = allCatalog.get(i);
                if (!matchesSearch(tpl.meta.name, tpl.meta.id, tpl.meta.description, tpl.meta.author, tpl.meta.language.badge)) {
                    continue;
                }
                displayedCatalog.add(tpl);
            }
            if (displayedCatalog.isEmpty()) {
                items.add(UItem.asShadow(getString(R.string.NoResult)));
            } else {
                for (int i = 0; i < displayedCatalog.size(); i++) {
                    CatalogTemplate tpl = displayedCatalog.get(i);
                    PluginRecord existing = engine.getPlugin(tpl.id);
                    boolean installed = existing != null;
                    boolean active = existing != null && existing.enabled && existing.loaded;
                    String pillText = active
                            ? getString(R.string.LotusPluginActiveBadge)
                            : (installed ? getString(R.string.LotusPluginInstalledBadge) : getString(R.string.LotusPluginInstall));
                    int pillColor = active ? 0xFF10B981 : (installed ? 0xFF2FA8E0 : LotusSettingsUI.resolveAccent(getResourceProvider()));
                    LotusPluginCell.Data cellData = new LotusPluginCell.Data(
                            tpl.meta,
                            false,
                            false,
                            false,
                            false,
                            "@" + tpl.meta.author + " · " + tpl.meta.language.extension,
                            pillText,
                            pillColor,
                            null,
                            null
                    );
                    items.add(LotusPluginCell.Factory.of(ID_CATALOG_BASE + i, cellData));
                }
            }
        }

        // Bottom clearance so last card clears the floating pink CTA button
        UItem bottomSpace = UItem.asSpace(dp(86));
        bottomSpace.transparent = true;
        items.add(bottomSpace);
    }

    private void showPluginItemOptions(PluginRecord rec, View anchor) {
        if (getParentActivity() == null || rec == null) return;
        ItemOptions opts = ItemOptions.makeOptions(this, anchor);
        opts.add(R.drawable.msg_settings, getString(R.string.Settings), () -> presentFragment(new LotusPluginDetailActivity(rec.meta.id)));
        if (!SharedSettings.lotusPluginsSafeMode.get() && (rec.enabled || rec.autoDisabledByCrash)) {
            opts.add(R.drawable.msg_retry, getString(R.string.LotusPluginReload), () -> {
                LotusPluginEngine engine = LotusPluginEngine.getInstance();
                boolean ok = rec.enabled ? engine.reloadPlugin(rec.meta.id) : engine.setPluginEnabled(rec.meta.id, true);
                if (ok) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusPluginReloaded)).show();
                } else {
                    BulletinFactory.of(this).createErrorBulletin(TextUtils.isEmpty(rec.lastError)
                            ? getString(R.string.LotusPluginLoadError) : rec.lastError).show();
                }
            });
        }
        opts.add(R.drawable.msg_edit, getString(R.string.LotusPluginEditCode), () -> {
            String src = LotusPluginEngine.getInstance().readPluginSource(rec.meta.id);
            if (!TextUtils.isEmpty(src)) {
                LotusPluginInstallSheet.showCodeEditorSheet(this, rec.meta.id, src, this::refreshList);
            }
        });
        opts.add(R.drawable.msg_info, getString(R.string.LotusPluginConsole), () -> LotusPluginInstallSheet.showConsoleSheet(this, rec));
        opts.add(R.drawable.msg_delete, getString(R.string.Delete), true, () -> confirmDeletePlugin(rec));
        opts.show();
    }

    private void confirmDeletePlugin(PluginRecord rec) {
        if (getParentActivity() == null) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(getString(R.string.Delete));
        builder.setMessage(rec.meta.name);
        builder.setPositiveButton(getString(R.string.Delete), (d, w) -> {
            LotusPluginEngine.getInstance().deletePlugin(rec.meta.id);
            refreshList();
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private boolean matchesSearch(String name, String id, String desc, String author, String lang) {
        if (TextUtils.isEmpty(searchQuery)) return true;
        return (name != null && name.toLowerCase(Locale.ROOT).contains(searchQuery))
                || (id != null && id.toLowerCase(Locale.ROOT).contains(searchQuery))
                || (desc != null && desc.toLowerCase(Locale.ROOT).contains(searchQuery))
                || (author != null && author.toLowerCase(Locale.ROOT).contains(searchQuery))
                || (lang != null && lang.toLowerCase(Locale.ROOT).contains(searchQuery));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        LotusPluginEngine engine = LotusPluginEngine.getInstance();
        switch (item.id) {
            case SUB_IMPORT_FILE: openFilePicker(); return;
            case SUB_IMPORT_CLIPBOARD: importFromClipboard(); return;
            case SUB_CREATE_PY: openCodeEditor(LotusPluginCatalog.getBlankPythonStarterTemplate()); return;
            case SUB_CREATE_JS: openCodeEditor(LotusPluginCatalog.getBlankStarterTemplate()); return;
            case SUB_DOCS: presentFragment(new LotusPluginDocsActivity()); return;
        }
        if (item.id == ID_SAFE_MODE_BANNER) {
            SharedSettings.lotusPluginsSafeMode.toggle();
            engine.onMasterToggleOrSafeModeChanged();
            refreshList();
            return;
        }
        if (item.id >= ID_INSTALLED_BASE && item.id < ID_INSTALLED_BASE + displayedInstalled.size()) {
            if (view instanceof LotusPluginCell && ((LotusPluginCell) view).isTouchOnControls(x)) {
                return;
            }
            PluginRecord rec = displayedInstalled.get(item.id - ID_INSTALLED_BASE);
            presentFragment(new LotusPluginDetailActivity(rec.meta.id));
            return;
        }
        if (item.id >= ID_CATALOG_BASE && item.id < ID_CATALOG_BASE + displayedCatalog.size()) {
            CatalogTemplate tpl = displayedCatalog.get(item.id - ID_CATALOG_BASE);
            if (engine.getPlugin(tpl.id) != null) {
                presentFragment(new LotusPluginDetailActivity(tpl.id));
            } else {
                LotusPluginInstallSheet.showFromSource(this, tpl.sourceCode, null, () -> {
                    activeTab = TAB_INSTALLED;
                    refreshList();
                });
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item.id >= ID_INSTALLED_BASE && item.id < ID_INSTALLED_BASE + displayedInstalled.size()) {
            PluginRecord rec = displayedInstalled.get(item.id - ID_INSTALLED_BASE);
            showPluginItemOptions(rec, view);
            return true;
        }
        return false;
    }

    private void scanDropInFolderNow() {
        LotusPluginEngine engine = LotusPluginEngine.getInstance();
        int count = engine.syncDropInFolder();
        if (count > 0) {
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.contact_check,
                    getString(R.string.LotusPluginFolderSynced) + ": " + count
            ).show();
            activeTab = TAB_INSTALLED;
            refreshList();
        } else {
            AndroidUtilities.addToClipboard(engine.getDropInDirDisplayPath());
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.info,
                    getString(R.string.LotusPluginFolderEmptyCopied)
            ).show();
        }
    }

    private void openCodeEditor(String initialSource) {
        LotusPluginInstallSheet.showCodeEditorSheet(this, null, initialSource, () -> {
            activeTab = TAB_INSTALLED;
            refreshList();
        });
    }

    private void openFilePicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, REQUEST_PICK_PLUGIN_FILE);
        } catch (Throwable t) {
            FileLog.e(t);
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_PLUGIN_FILE || resultCode != Activity.RESULT_OK || data == null) {
            return;
        }
        Context ctx = getParentActivity();
        if (ctx == null) return;

        ArrayList<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            ClipData clip = data.getClipData();
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;

        // File providers and plugin startup may block. Serialize imports away from the UI.
        Context app = ctx.getApplicationContext();
        LotusPluginEngine.getInstance().enqueueImport(() -> importFiles(app, uris));
    }

    private void importFiles(Context ctx, ArrayList<Uri> uris) {
        if (uris.size() == 1) {
            try {
                Uri uri = uris.get(0);
                String source = readUriUtf8(ctx, uri);
                String displayName = queryDisplayName(ctx, uri);
                File virtualFile = !TextUtils.isEmpty(displayName) ? new File(displayName) : null;
                AndroidUtilities.runOnUIThread(() -> {
                    if (getParentActivity() == null) return;
                    if (TextUtils.isEmpty(source)) {
                        BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
                        return;
                    }
                    LotusPluginInstallSheet.showFromSource(this, source, virtualFile, () -> {
                        activeTab = TAB_INSTALLED;
                        refreshList();
                    });
                });
            } catch (Exception ex) {
                FileLog.e(ex);
                AndroidUtilities.runOnUIThread(() -> {
                    if (getParentActivity() != null) {
                        BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
                    }
                });
            }
            return;
        }

        int installedCount = 0;
        String lastInstalledName = null;
        String lastError = null;
        LotusPluginEngine engine = LotusPluginEngine.getInstance();

        for (int i = 0; i < uris.size(); i++) {
            Uri uri = uris.get(i);
            try {
                String source = readUriUtf8(ctx, uri);
                if (TextUtils.isEmpty(source)) {
                    lastError = getString(R.string.LotusPluginReadError);
                    continue;
                }
                String displayName = queryDisplayName(ctx, uri);
                File virtualFile = !TextUtils.isEmpty(displayName) ? new File(displayName) : null;
                PluginMeta meta = LotusPluginEngine.parseMetadata(source, virtualFile);
                LotusPluginEngine.validateSource(source, meta);
                if (LotusPluginEngine.needsReview(meta)) {
                    lastError = getString(R.string.LotusPluginReviewSingle);
                    continue;
                }

                if (meta.language == LotusPluginModels.PluginLanguage.PYTHON && !source.contains("__id__") && !TextUtils.isEmpty(displayName)) {
                    source = "__id__ = \"" + meta.id + "\"\n__name__ = \"" + meta.name + "\"\n" + source;
                }
                PluginRecord rec = engine.installOrUpdateFromSource(source, true);
                if (rec.loaded || (SharedSettings.lotusPluginsSafeMode.get() && rec.lastError == null)) {
                    installedCount++;
                    lastInstalledName = rec.meta.name;
                } else {
                    lastError = rec.lastError != null ? rec.lastError : getString(R.string.LotusPluginLoadError);
                }
            } catch (Throwable t) {
                FileLog.e(t);
                lastError = t.getMessage() != null ? t.getMessage() : getString(R.string.LotusPluginReadError);
            }
        }

        final String result = installedCount == 1 && lastInstalledName != null
                ? getString(R.string.LotusPluginInstalledToast) + ": " + lastInstalledName
                : getString(R.string.LotusPluginInstalledToast) + " (" + installedCount + "/" + uris.size() + ")";
        final String error = lastError;
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() == null) return;
            if (TextUtils.isEmpty(error)) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, result).show();
            } else {
                BulletinFactory.of(this).createErrorBulletin(result + "\n" + error).show();
            }
            activeTab = TAB_INSTALLED;
            refreshList();
        });
    }

    private static String readUriUtf8(Context ctx, Uri uri) throws Exception {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (is == null) return null;
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = is.read(buf)) != -1) {
                if (total + n > 512 * 1024) return null;
                out.write(buf, 0, n);
                total += n;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String queryDisplayName(Context ctx, Uri uri) {
        try (Cursor cursor = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (Throwable ignore) {
        }
        String last = uri.getLastPathSegment();
        if (last != null) {
            int slash = last.lastIndexOf('/');
            return slash >= 0 ? last.substring(slash + 1) : last;
        }
        return null;
    }

    private void importFromClipboard() {
        Context ctx = getParentActivity();
        if (ctx == null) return;
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = cm != null ? cm.getPrimaryClip() : null;
            CharSequence text = (clip != null && clip.getItemCount() > 0) ? clip.getItemAt(0).coerceToText(ctx) : null;
            String raw = text != null ? text.toString() : "";
            boolean looksValid = raw.contains("registerPlugin")
                    || raw.contains("module.exports")
                    || raw.contains("BasePlugin")
                    || raw.contains("__id__")
                    || raw.contains("def on_");
            if (TextUtils.isEmpty(raw.trim()) || !looksValid) {
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginClipboardInvalid)).show();
                return;
            }
            LotusPluginInstallSheet.showFromSource(this, raw, null, () -> {
                activeTab = TAB_INSTALLED;
                refreshList();
            });
        } catch (Throwable t) {
            FileLog.e(t);
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusPluginClipboardInvalid)).show();
        }
    }

    // =========================================================================
    // 1. Sleek Master Toggle Card (icon squircle + title/subtitle + pill switch)
    // =========================================================================

    private static final class MasterToggleCardView extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final FrameLayout card;
        private final FrameLayout iconBox;
        private final ImageView iconView;
        private final TextView titleView;
        private final TextView subtitleView;
        private final LotusSettingsUI.LotusSwitchView switchView;
        private boolean enabledState;

        MasterToggleCardView(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onToggle) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setPadding(dp(14), dp(8), dp(14), dp(6));

            card = new FrameLayout(context);
            card.setPadding(dp(14), dp(14), dp(14), dp(14));
            ScaleStateListAnimator.apply(card, 0.012f, 1.2f);
            card.setOnClickListener(v -> {
                if (onToggle != null) onToggle.run();
            });
            addView(card, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(row, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            iconBox = new FrameLayout(context);
            iconView = new ImageView(context);
            iconView.setImageResource(R.drawable.ic_lotus_plugins);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            iconBox.addView(iconView, LayoutHelper.createFrame(24, 24, Gravity.CENTER));
            row.addView(iconBox, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setText(getString(R.string.LotusPluginsEnableSystem));
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(titleView);

            subtitleView = new TextView(context);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            subtitleView.setText(getString(R.string.LotusPluginsMasterSubtitle));
            subtitleView.setMaxLines(2);
            subtitleView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sLp.topMargin = dp(2);
            textCol.addView(subtitleView, sLp);

            row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            switchView = new LotusSettingsUI.LotusSwitchView(context);
            row.addView(switchView, LayoutHelper.createLinear(48, 28, Gravity.CENTER_VERTICAL, 10, 0, 0, 0));

            bind(SharedSettings.lotusPluginsEnabled.get(), false);
        }

        void bind(boolean enabled, boolean animated) {
            enabledState = enabled;
            boolean isDark = Theme.isCurrentThemeDark();
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);

            int cardBg = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int stroke = ColorUtils.setAlphaComponent(textColor, isDark ? 22 : 16);
            GradientDrawable cardDrawable = new GradientDrawable();
            cardDrawable.setCornerRadius(dp(18));
            cardDrawable.setColor(cardBg);
            cardDrawable.setStroke(dp(1), stroke);
            card.setBackground(cardDrawable);

            int iconTint = enabled ? accent : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);
            GradientDrawable iconBg = new GradientDrawable();
            iconBg.setCornerRadius(dp(12));
            iconBg.setColor(ColorUtils.setAlphaComponent(iconTint, isDark ? 45 : 26));
            iconBox.setBackground(iconBg);
            iconView.setColorFilter(new PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN));

            titleView.setTextColor(textColor);
            titleView.setTypeface(AndroidUtilities.bold());
            subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));

            int offTrack = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);
            switchView.setAccentColor(accent, offTrack);
            switchView.setChecked(enabled, animated);
        }

        @Override
        public void updateColors() {
            bind(enabledState, false);
        }
    }

    // =========================================================================
    // 2. 3-Pill Segmented Action Bar ([✓ Installed N] | [⊞ Catalog] | [↓ File])
    // =========================================================================

    private static final class SegmentedActionBarView extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final LinearLayout barContainer;
        private final LinearLayout installedBtn;
        private final ImageView installedIcon;
        private final TextView installedText;
        private final TextView installedCountBadge;

        private final LinearLayout catalogBtn;
        private final ImageView catalogIcon;
        private final TextView catalogText;

        private final LinearLayout fileBtn;
        private final ImageView fileIcon;
        private final TextView fileText;

        private int currentTab = TAB_INSTALLED;
        private float indicator;
        private android.animation.ValueAnimator indicatorAnimator;

        private View tabAt(int tab) {
            return tab == TAB_INSTALLED ? installedBtn : tab == TAB_GALLERY ? catalogBtn : fileBtn;
        }
        private int installedCount = 0;

        SegmentedActionBarView(
                Context context,
                Theme.ResourcesProvider resourcesProvider,
                Runnable onInstalledClick,
                Runnable onCatalogClick,
                Runnable onFileClick
        ) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setPadding(dp(14), dp(6), dp(14), dp(8));

            barContainer = new LinearLayout(context) {
                private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override protected void dispatchDraw(Canvas canvas) {
                    int index = (int) indicator;
                    View from = tabAt(index), to = tabAt(Math.min(TAB_FILE, index + 1));
                    float t = indicator - index;
                    float left = from.getLeft() + (to.getLeft() - from.getLeft()) * t;
                    float right = from.getRight() + (to.getRight() - from.getRight()) * t;
                    fill.setColor(LotusSettingsUI.resolveAccent(resourcesProvider));
                    canvas.drawRoundRect(left, from.getTop(), right, from.getBottom(), dp(20), dp(20), fill);
                    super.dispatchDraw(canvas);
                }
            };
            barContainer.setOrientation(LinearLayout.HORIZONTAL);
            barContainer.setGravity(Gravity.CENTER_VERTICAL);
            barContainer.setPadding(dp(4), dp(4), dp(4), dp(4));
            addView(barContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 46));

            // Pill 1: Installed + count badge
            installedBtn = new LinearLayout(context);
            installedBtn.setOrientation(LinearLayout.HORIZONTAL);
            installedBtn.setGravity(Gravity.CENTER);
            installedBtn.setPadding(dp(6), 0, dp(6), 0);
            installedBtn.setOnClickListener(v -> {
                if (onInstalledClick != null) onInstalledClick.run();
            });
            installedIcon = new ImageView(context);
            installedIcon.setImageResource(R.drawable.msg_select);
            installedIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            installedBtn.addView(installedIcon, LayoutHelper.createLinear(15, 15, 0, 0, 4, 0));

            installedText = new TextView(context);
            installedText.setText(getString(R.string.LotusPluginsTabInstalled));
            installedText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
            installedText.setTypeface(AndroidUtilities.bold());
            installedText.setSingleLine(true);
            installedText.setEllipsize(TextUtils.TruncateAt.END);
            installedBtn.addView(installedText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            installedCountBadge = new TextView(context);
            installedCountBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f);
            installedCountBadge.setTypeface(AndroidUtilities.bold());
            installedCountBadge.setGravity(Gravity.CENTER);
            installedCountBadge.setPadding(dp(5), dp(1), dp(5), dp(1));
            installedBtn.addView(installedCountBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 17, Gravity.CENTER_VERTICAL, 4, 0, 0, 0));

            barContainer.addView(installedBtn, new LinearLayout.LayoutParams(0, LayoutHelper.MATCH_PARENT, 1.32f));

            // Pill 2: Catalog
            catalogBtn = new LinearLayout(context);
            catalogBtn.setOrientation(LinearLayout.HORIZONTAL);
            catalogBtn.setGravity(Gravity.CENTER);
            catalogBtn.setPadding(dp(6), 0, dp(6), 0);
            catalogBtn.setOnClickListener(v -> {
                if (onCatalogClick != null) onCatalogClick.run();
            });
            catalogIcon = new ImageView(context);
            catalogIcon.setImageResource(R.drawable.msg_folders);
            catalogIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            catalogBtn.addView(catalogIcon, LayoutHelper.createLinear(15, 15, 0, 0, 4, 0));

            catalogText = new TextView(context);
            catalogText.setText(getString(R.string.LotusPluginsTabGallery));
            catalogText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
            catalogText.setTypeface(AndroidUtilities.bold());
            catalogText.setSingleLine(true);
            catalogText.setEllipsize(TextUtils.TruncateAt.END);
            catalogBtn.addView(catalogText);

            barContainer.addView(catalogBtn, new LinearLayout.LayoutParams(0, LayoutHelper.MATCH_PARENT, 0.94f));

            // Pill 3: From File
            fileBtn = new LinearLayout(context);
            fileBtn.setOrientation(LinearLayout.HORIZONTAL);
            fileBtn.setGravity(Gravity.CENTER);
            fileBtn.setPadding(dp(6), 0, dp(6), 0);
            fileBtn.setOnClickListener(v -> {
                if (onFileClick != null) onFileClick.run();
            });
            fileIcon = new ImageView(context);
            fileIcon.setImageResource(R.drawable.msg_download);
            fileIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            fileBtn.addView(fileIcon, LayoutHelper.createLinear(15, 15, 0, 0, 4, 0));

            fileText = new TextView(context);
            fileText.setText(getString(R.string.LotusPluginsTabFromFile));
            fileText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
            fileText.setTypeface(AndroidUtilities.bold());
            fileText.setSingleLine(true);
            fileText.setEllipsize(TextUtils.TruncateAt.END);
            fileBtn.addView(fileText);

            barContainer.addView(fileBtn, new LinearLayout.LayoutParams(0, LayoutHelper.MATCH_PARENT, 0.96f));

            for (View tab : new View[]{installedBtn, catalogBtn, fileBtn}) {
                ScaleStateListAnimator.apply(tab, .05f, 1.4f);
            }
            bind(TAB_INSTALLED, 0);
        }

        void bind(int tab, int count) {
            if (currentTab != tab) {
                if (indicatorAnimator != null) indicatorAnimator.cancel();
                if (isShown()) {
                    indicatorAnimator = android.animation.ValueAnimator.ofFloat(indicator, tab);
                    indicatorAnimator.setDuration(310);
                    indicatorAnimator.setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT);
                    indicatorAnimator.addUpdateListener(anim -> {
                        indicator = (float) anim.getAnimatedValue();
                        barContainer.invalidate();
                    });
                    indicatorAnimator.start();
                } else indicator = tab;
            }
            currentTab = tab;
            installedCount = count;
            updateColors();
        }

        @Override
        public void updateColors() {
            boolean isDark = Theme.isCurrentThemeDark();
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
            int containerBg = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
            int stroke = ColorUtils.setAlphaComponent(
                    Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider), isDark ? 22 : 16);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(23));
            bg.setColor(containerBg);
            bg.setStroke(dp(1), stroke);
            barContainer.setBackground(bg);

            int mutedText = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int activeText = Color.WHITE;

            boolean isInst = currentTab == TAB_INSTALLED;
            boolean isCat = currentTab == TAB_GALLERY;

            installedBtn.setSelected(isInst);
            installedIcon.setColorFilter(new PorterDuffColorFilter(isInst ? activeText : mutedText, PorterDuff.Mode.SRC_IN));
            installedText.setTextColor(isInst ? activeText : mutedText);
            installedCountBadge.setText(String.valueOf(installedCount));
            installedCountBadge.setVisibility(installedCount > 0 ? VISIBLE : GONE);
            GradientDrawable countBg = new GradientDrawable();
            countBg.setCornerRadius(dp(9));
            countBg.setColor(isInst
                    ? ColorUtils.setAlphaComponent(Color.WHITE, 55)
                    : ColorUtils.setAlphaComponent(mutedText, 24));
            installedCountBadge.setBackground(countBg);
            installedCountBadge.setTextColor(isInst ? activeText : mutedText);

            catalogBtn.setSelected(isCat);
            catalogIcon.setColorFilter(new PorterDuffColorFilter(isCat ? activeText : mutedText, PorterDuff.Mode.SRC_IN));
            catalogText.setTextColor(isCat ? activeText : mutedText);

            fileBtn.setSelected(currentTab == TAB_FILE);
            int fileColor = currentTab == TAB_FILE ? activeText : mutedText;
            fileIcon.setColorFilter(new PorterDuffColorFilter(fileColor, PorterDuff.Mode.SRC_IN));
            fileText.setTextColor(fileColor);
        }
    }

    // =========================================================================
    // 3. State 2: Unboxed Clean Centered Empty State
    // =========================================================================

    private static final class EmptyPluginsStateView extends LinearLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final FolderIllustrationView illustrationView;
        private final TextView titleView;
        private final TextView subtitleView;
        private final TextView catalogButton;
        private final TextView importButton;

        EmptyPluginsStateView(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onOpenCatalog, Runnable onImportFile) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setPadding(dp(28), dp(64), dp(28), dp(48));

            illustrationView = new FolderIllustrationView(context);
            addView(illustrationView, LayoutHelper.createLinear(112, 96, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 20));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 21);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setGravity(Gravity.CENTER);
            titleView.setText(getString(R.string.LotusPluginsEmptyTitle));
            addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 8));

            subtitleView = new TextView(context);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            subtitleView.setTypeface(AndroidUtilities.getRegularTypeface());
            subtitleView.setGravity(Gravity.CENTER);
            subtitleView.setLineSpacing(dp(2), 1f);
            subtitleView.setText(getString(R.string.LotusPluginsEmptySubtitle));
            addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 8, 0, 8, 28));

            catalogButton = new TextView(context);
            catalogButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            catalogButton.setTypeface(AndroidUtilities.bold());
            catalogButton.setGravity(Gravity.CENTER);
            catalogButton.setText(getString(R.string.LotusPluginsOpenCatalog));
            ScaleStateListAnimator.apply(catalogButton, 0.02f, 1.2f);
            catalogButton.setOnClickListener(v -> {
                if (onOpenCatalog != null) onOpenCatalog.run();
            });
            addView(catalogButton, LayoutHelper.createLinear(256, 50, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

            importButton = new TextView(context);
            importButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            importButton.setTypeface(AndroidUtilities.bold());
            importButton.setGravity(Gravity.CENTER);
            importButton.setText(getString(R.string.LotusPluginImportFile));
            ScaleStateListAnimator.apply(importButton, 0.02f, 1.2f);
            importButton.setOnClickListener(v -> {
                if (onImportFile != null) onImportFile.run();
            });
            addView(importButton, LayoutHelper.createLinear(256, 46, Gravity.CENTER_HORIZONTAL));

            updateColors();
        }

        @Override
        public void updateColors() {
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            titleView.setTypeface(AndroidUtilities.bold());
            subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            subtitleView.setTypeface(AndroidUtilities.getRegularTypeface());

            catalogButton.setTextColor(Color.WHITE);
            catalogButton.setTypeface(AndroidUtilities.bold());
            catalogButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(25), accent, ColorUtils.blendARGB(accent, Color.BLACK, 0.14f)));

            importButton.setTextColor(accent);
            importButton.setTypeface(AndroidUtilities.bold());
            importButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(23),
                    ColorUtils.setAlphaComponent(accent, 26),
                    ColorUtils.setAlphaComponent(accent, 48)));

            illustrationView.setAccentColor(accent);
        }
    }

    // =========================================================================
    // 4. State 3: Clean Centered Disabled State
    // =========================================================================

    private static final class DisabledPluginsStateView extends LinearLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final FrameLayout iconCircle;
        private final ImageView iconView;
        private final TextView titleView;
        private final TextView subtitleView;
        private final TextView enableButton;

        DisabledPluginsStateView(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onEnable) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setPadding(dp(28), dp(84), dp(28), dp(48));

            iconCircle = new FrameLayout(context);
            iconView = new ImageView(context);
            iconView.setImageResource(R.drawable.ic_lotus_plugins);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            iconCircle.addView(iconView, LayoutHelper.createFrame(42, 42, Gravity.CENTER));
            addView(iconCircle, LayoutHelper.createLinear(92, 92, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 22));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setGravity(Gravity.CENTER);
            titleView.setText(getString(R.string.LotusPluginsDisabledTitle));
            addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 8));

            subtitleView = new TextView(context);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            subtitleView.setGravity(Gravity.CENTER);
            subtitleView.setLineSpacing(dp(2), 1f);
            subtitleView.setText(getString(R.string.LotusPluginsDisabledSubtitle));
            addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 8, 0, 8, 28));

            enableButton = new TextView(context);
            enableButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            enableButton.setTypeface(AndroidUtilities.bold());
            enableButton.setGravity(Gravity.CENTER);
            enableButton.setText(getString(R.string.LotusPluginsEnableAction));
            ScaleStateListAnimator.apply(enableButton, 0.02f, 1.2f);
            enableButton.setOnClickListener(v -> {
                if (onEnable != null) onEnable.run();
            });
            addView(enableButton, LayoutHelper.createLinear(256, 50, Gravity.CENTER_HORIZONTAL));

            updateColors();
        }

        @Override
        public void updateColors() {
            boolean isDark = Theme.isCurrentThemeDark();
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
            int muted = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);

            GradientDrawable circleBg = new GradientDrawable();
            circleBg.setShape(GradientDrawable.OVAL);
            circleBg.setColor(ColorUtils.setAlphaComponent(muted, isDark ? 36 : 22));
            iconCircle.setBackground(circleBg);
            iconView.setColorFilter(new PorterDuffColorFilter(muted, PorterDuff.Mode.SRC_IN));

            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));

            enableButton.setTextColor(Color.WHITE);
            enableButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(25), accent, ColorUtils.blendARGB(accent, Color.BLACK, 0.14f)));
        }
    }

    private static final class FolderIllustrationView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path backPath = new Path();
        private final Path frontPath = new Path();
        private final RectF rect = new RectF();
        private int accentColor = Theme.getColor(Theme.key_featuredStickers_addButton);

        FolderIllustrationView(Context context) {
            super(context);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(2));
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setAccentColor(int color) {
            accentColor = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            boolean dark = Theme.isCurrentThemeDark();
            int backTop = dark ? 0xFF394252 : 0xFFDCE3EE;
            int backBot = dark ? 0xFF282F3C : 0xFFC5D0E0;
            int frontTop = dark ? 0xFF475166 : 0xFFF4F7FB;
            int frontBot = dark ? 0xFF323A4A : 0xFFE2E8F2;
            int border = dark ? 0xFF566278 : 0xFFA6B4C8;

            // Back folder body with top-left tab
            backPath.reset();
            float l = w * 0.14f;
            float r = w * 0.84f;
            float top = h * 0.16f;
            float bot = h * 0.86f;
            float tabW = w * 0.28f;
            float tabH = h * 0.11f;
            float rad = dp(8);
            backPath.moveTo(l, top + rad);
            backPath.quadTo(l, top, l + rad, top);
            backPath.lineTo(l + tabW - rad, top);
            backPath.quadTo(l + tabW, top, l + tabW + dp(4), top + tabH);
            backPath.lineTo(r - rad, top + tabH);
            backPath.quadTo(r, top + tabH, r, top + tabH + rad);
            backPath.lineTo(r, bot - rad);
            backPath.quadTo(r, bot, r - rad, bot);
            backPath.lineTo(l + rad, bot);
            backPath.quadTo(l, bot, l, bot - rad);
            backPath.close();

            paint.setShader(new LinearGradient(0, top, 0, bot, backTop, backBot, Shader.TileMode.CLAMP));
            canvas.drawPath(backPath, paint);
            strokePaint.setColor(border);
            canvas.drawPath(backPath, strokePaint);

            // Subtle accent dot / sparkle inside folder
            paint.setShader(null);
            paint.setColor(ColorUtils.setAlphaComponent(accentColor, dark ? 190 : 165));
            canvas.drawCircle(w * 0.62f, h * 0.39f, dp(5.5f), paint);
            paint.setColor(ColorUtils.setAlphaComponent(accentColor, dark ? 110 : 95));
            canvas.drawCircle(w * 0.72f, h * 0.33f, dp(2.5f), paint);

            // Tilted front flap
            frontPath.reset();
            frontPath.moveTo(l + dp(2), bot);
            frontPath.lineTo(l + w * 0.08f, h * 0.43f);
            frontPath.quadTo(l + w * 0.09f, h * 0.37f, l + w * 0.15f, h * 0.37f);
            frontPath.lineTo(r + w * 0.04f, h * 0.42f);
            frontPath.quadTo(r + w * 0.09f, h * 0.43f, r + w * 0.06f, h * 0.50f);
            frontPath.lineTo(r - dp(2), bot - dp(2));
            frontPath.close();

            paint.setShader(new LinearGradient(0, h * 0.37f, 0, bot, frontTop, frontBot, Shader.TileMode.CLAMP));
            canvas.drawPath(frontPath, paint);
            strokePaint.setColor(border);
            canvas.drawPath(frontPath, strokePaint);

            // Subtle shadow under folder
            paint.setShader(null);
            paint.setColor(ColorUtils.setAlphaComponent(Color.BLACK, dark ? 55 : 22));
            rect.set(w * 0.22f, h * 0.90f, w * 0.78f, h * 0.95f);
            canvas.drawOval(rect, paint);
        }
    }
}
