package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.LotusWsProxyServer;

import java.util.ArrayList;

/**
 * Unified Proxy hub in LotusGram settings:
 * - TG WS Proxy (local WebSocket/Cloudflare bypass bridge)
 * - Built-in Telegram Proxy list (SOCKS5 / MTProto)
 */
public class LotusProxyActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_WS_PROXY = 1;
    private static final int ID_NATIVE_PROXY = 2;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxyCheckDone);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.reloadInterface);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxyCheckDone);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.reloadInterface);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (listView != null && listView.adapter != null) {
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
        return getString(R.string.LotusProxyTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        LotusWsProxyServer ws = LotusWsProxyServer.getInstance();
        boolean wsRunning = ws.isRunning();
        boolean nativeEnabled = SharedConfig.isProxyEnabled();
        int proxyCount = SharedConfig.proxyList != null ? SharedConfig.proxyList.size() : 0;

        items.add(UItem.asHeader(getString(R.string.LotusProxyTitle)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_WS_PROXY,
                R.drawable.ic_lotus_ws_proxy,
                0xFF2EB88B,
                getString(R.string.LotusWsProxyTitle),
                wsRunning
                        ? ("127.0.0.1:" + ws.getBoundPort() + " · WSS")
                        : getString(R.string.LotusWsProxyInfo),
                wsRunning ? getString(R.string.LotusStatusOn) : getString(R.string.LotusStatusOff)
        ));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_NATIVE_PROXY,
                R.drawable.msg_link2,
                0xFF2FA8E0,
                getString(R.string.LotusProxyTelegramBuiltin),
                getString(R.string.LotusProxyTelegramBuiltinDesc),
                nativeEnabled
                        ? getString(R.string.LotusStatusOn)
                        : (proxyCount > 0 ? String.valueOf(proxyCount) : getString(R.string.LotusStatusOff))
        ));
        items.add(UItem.asShadow(getString(R.string.LotusProxyFooterInfo)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_WS_PROXY) {
            presentFragment(new LotusWsProxyActivity());
        } else if (item.id == ID_NATIVE_PROXY) {
            presentFragment(new ProxyListActivity());
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
