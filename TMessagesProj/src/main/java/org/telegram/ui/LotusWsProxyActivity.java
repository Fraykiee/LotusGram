package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.LotusWsProxyServer;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;

/**
 * Full built-in TG WS Proxy screen inside LotusGram (inspired by amurcanov/tg-ws-proxy-android):
 * Toggle server, view live tunnel stats, configure port & Cloudflare Worker host, apply proxy,
 * and inspect live connection logs.
 */
public class LotusWsProxyActivity extends UniversalFragment {

    private static final int ID_ENABLE = 1;
    private static final int ID_STATUS = 2;
    private static final int ID_APPLY_NOW = 3;
    private static final int ID_CUSTOM_HOST = 4;
    private static final int ID_PORT = 5;
    private static final int ID_VIEW_LOGS = 6;
    private static final int ID_CLEAR_LOGS = 7;
    private static final int ID_PING_TEST = 8;

    private boolean pingTesting = false;
    private String lastPingBadge = null;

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
        return getString(R.string.LotusWsProxyTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        LotusWsProxyServer srv = LotusWsProxyServer.getInstance();
        boolean running = srv.isRunning();
        boolean enabled = SharedSettings.lotusWsProxyEnabled.get();

        items.add(UItem.asHeader(getString(R.string.LotusWsProxyTitle)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_ENABLE, R.drawable.ic_lotus_ws_proxy, 0xFF2EB88B,
                getString(R.string.LotusWsProxyTitle),
                getString(R.string.LotusWsProxyInfo),
                enabled));

        String statusSub = running
                ? ("127.0.0.1:" + srv.getBoundPort()
                + " · Active: " + srv.getActiveTunnels()
                + " · WSS: " + srv.getWsTunnels()
                + " · TCP: " + srv.getFallbackTunnels())
                : getString(R.string.LotusStatusOff);
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_STATUS, R.drawable.msg_info, running ? 0xFF22C55E : 0xFF8A96A6,
                getString(R.string.LotusWsProxyStatus),
                statusSub,
                running ? "ONLINE" : "OFF"));

        if (running) {
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_APPLY_NOW, R.drawable.msg_send, 0xFF2FA8E0,
                    getString(R.string.LotusWsProxyApplyNow),
                    "127.0.0.1:" + srv.getBoundPort(),
                    null));
        }
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_PING_TEST, R.drawable.msg_speed, 0xFFF59E0B,
                "Тест пинга DC1–DC5",
                "Проверить скорость и доступность обхода без VPN",
                pingTesting ? "Проверка..." : (lastPingBadge != null ? lastPingBadge : "Запустить")));

        items.add(UItem.asHeader(getString(R.string.LotusGeneral)));
        String host = SharedSettings.lotusWsProxyCustomHost.get();
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CUSTOM_HOST, R.drawable.msg_settings, 0xFF5D7DF5,
                getString(R.string.LotusWsProxyCustomHost),
                getString(R.string.LotusWsProxyCustomHostInfo),
                TextUtils.isEmpty(host) ? "Direct WSS" : host));

        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_PORT, R.drawable.msg_list, 0xFF9C5BFF,
                getString(R.string.LotusWsProxyPort),
                "127.0.0.1",
                String.valueOf(SharedSettings.lotusWsProxyPort.get())));

        items.add(UItem.asHeader(getString(R.string.LotusWsProxyLogs)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_VIEW_LOGS, R.drawable.msg_info, 0,
                getString(R.string.LotusWsProxyLogs),
                null,
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CLEAR_LOGS, R.drawable.msg_delete, 0xFFEF4444,
                getString(R.string.LotusWsProxyClearLogs),
                null,
                null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        LotusWsProxyServer srv = LotusWsProxyServer.getInstance();
        switch (item.id) {
            case ID_ENABLE:
                SharedSettings.lotusWsProxyEnabled.toggle();
                srv.syncWithSetting();
                listView.adapter.update(true);
                break;
            case ID_STATUS:
                listView.adapter.update(true);
                break;
            case ID_APPLY_NOW:
                srv.reapplyProxyNow();
                BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, "127.0.0.1:" + srv.getBoundPort()).show();
                break;
            case ID_CUSTOM_HOST:
                showHostDialog();
                break;
            case ID_PORT:
                showPortDialog();
                break;
            case ID_VIEW_LOGS:
                showLogsDialog();
                break;
            case ID_CLEAR_LOGS:
                srv.clearLogs();
                BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_delete, getString(R.string.LotusWsProxyClearLogs)).show();
                break;
            case ID_PING_TEST:
                runPingTest();
                break;
        }
    }

    private void runPingTest() {
        if (pingTesting) return;
        pingTesting = true;
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
        LotusWsProxyServer.getInstance().runPingTestAsync(report -> {
            pingTesting = false;
            lastPingBadge = report.okCount > 0
                    ? (report.okCount + "/5 · " + report.avgMs + " ms")
                    : "0/5 FAIL";
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
            if (getParentActivity() == null) return;
            new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setTitle("Тест TG WS Proxy (DC1–DC5)")
                    .setMessage(report.details)
                    .setPositiveButton(getString(R.string.Copy), (d, w) -> {
                        AndroidUtilities.addToClipboard(report.details);
                        BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
                    })
                    .setNeutralButton("Повторить", (d, w) -> runPingTest())
                    .setNegativeButton(getString(R.string.OK), null)
                    .show();
        });
    }

    private void showHostDialog() {
        if (getParentActivity() == null) return;
        EditText input = new EditText(getParentActivity());
        input.setText(SharedSettings.lotusWsProxyCustomHost.get());
        input.setHint("worker.example.workers.dev");
        FrameLayout wrap = new FrameLayout(getParentActivity());
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(input);
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LotusWsProxyCustomHost))
                .setMessage(getString(R.string.LotusWsProxyCustomHostInfo))
                .setView(wrap)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Save), (d, w) -> {
                    String v = input.getText() != null ? input.getText().toString().trim() : "";
                    SharedSettings.lotusWsProxyCustomHost.set(v);
                    listView.adapter.update(true);
                })
                .show();
    }

    private void showPortDialog() {
        if (getParentActivity() == null) return;
        EditText input = new EditText(getParentActivity());
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(SharedSettings.lotusWsProxyPort.get()));
        FrameLayout wrap = new FrameLayout(getParentActivity());
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(input);
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LotusWsProxyPort))
                .setView(wrap)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Save), (d, w) -> {
                    try {
                        int p = Integer.parseInt(input.getText().toString().trim());
                        if (p >= 1024 && p <= 65535) {
                            SharedSettings.lotusWsProxyPort.set(p);
                            if (SharedSettings.lotusWsProxyEnabled.get()) {
                                LotusWsProxyServer.getInstance().stop();
                                LotusWsProxyServer.getInstance().start();
                            }
                            listView.adapter.update(true);
                        }
                    } catch (Throwable ignore) {
                    }
                })
                .show();
    }

    private void showLogsDialog() {
        if (getParentActivity() == null) return;
        String logs = LotusWsProxyServer.getInstance().getLogsText();
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LotusWsProxyLogs))
                .setMessage(logs)
                .setPositiveButton(getString(R.string.Copy), (d, w) -> {
                    AndroidUtilities.addToClipboard(logs);
                    BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
                })
                .setNegativeButton(getString(R.string.OK), null)
                .show();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
