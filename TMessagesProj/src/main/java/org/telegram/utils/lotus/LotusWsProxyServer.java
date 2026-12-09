package org.telegram.utils.lotus;

import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;
import org.telegram.utils.settings.SharedSettings;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Built-in TG WS Proxy (MTProto-over-WebSocket bridge, compatible with Flowseal/tg-ws-proxy).
 *
 * Runs a local MTProto proxy on 127.0.0.1:<port> with obfuscated2 re-encryption,
 * MTProto packet framing (MsgSplitter), direct Telegram WebSocket edge IP routing
 * (149.154.167.220 with SNI kws{dc}.web.telegram.org), automatic Cloudflare WS fallback,
 * and direct TCP MTProto fallback.
 */
public final class LotusWsProxyServer {

    private static final String LOCAL_MTPROTO_SECRET_HEX = java.util.UUID.randomUUID().toString().replace("-", "");
    private static final byte[] LOCAL_MTPROTO_SECRET_BYTES = hexToBytes(LOCAL_MTPROTO_SECRET_HEX);

    private static final int HANDSHAKE_LEN = 64;
    private static final int SKIP_LEN = 8;
    private static final int KEY_LEN = 32;
    private static final int IV_LEN = 16;
    private static final int PROTO_TAG_POS = 56;
    private static final int DC_IDX_POS = 60;

    private static final int PROTO_ABRIDGED = 0xEFEFEFEF;
    private static final int PROTO_INTERMEDIATE = 0xEEEEEEEE;
    private static final int PROTO_PADDED_INTERMEDIATE = 0xDDDDDDDD;

    // Flowseal/tg-ws-proxy encoded Cloudflare proxy domain pool (decoded at runtime)
    private static final String[] CFPROXY_ENC = {
            "virkgj.com", "vmmzovy.com", "mkuosckvso.com", "zaewayzmplad.com",
            "twdmbzcm.com", "awzwsldi.com", "clngqrflngqin.com", "tjacxbqtj.com",
            "bxaxtxmrw.com", "dmohrsgmohcrwb.com", "vwbmtmoi.com", "khgrre.com",
            "ulihssf.com", "tmhqsdqmfpmk.com", "xwuwoqbm.com", "orgcnunpj.com",
            "zhkuldz.com", "zypoljnslxa.com", "efabnxaowuzs.com", "zaftuzsftqdq.com"
    };
    private static final List<String> CFPROXY_DOMAINS = decodeCfDomains();

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final ThreadLocal<SimpleDateFormat> LOG_TIME_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("HH:mm:ss", Locale.US);
        }
    };
    private static volatile LotusWsProxyServer instance;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger activeTunnels = new AtomicInteger(0);
    private final AtomicInteger wsTunnels = new AtomicInteger(0);
    private final AtomicInteger fallbackTunnels = new AtomicInteger(0);
    private final ArrayDeque<String> logBuffer = new ArrayDeque<>(80);
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile ExecutorService pool;
    private volatile int boundPort = 1443;

    private LotusWsProxyServer() {
    }

    public static LotusWsProxyServer getInstance() {
        if (instance == null) {
            synchronized (LotusWsProxyServer.class) {
                if (instance == null) {
                    instance = new LotusWsProxyServer();
                }
            }
        }
        return instance;
    }

    public boolean isRunning() {
        return running.get();
    }

    public int getBoundPort() {
        return boundPort;
    }

    public int getActiveTunnels() {
        return activeTunnels.get();
    }

    public int getWsTunnels() {
        return wsTunnels.get();
    }

    public int getFallbackTunnels() {
        return fallbackTunnels.get();
    }

    public void addLog(String line) {
        SimpleDateFormat fmt = LOG_TIME_FMT.get();
        String ts = fmt != null ? fmt.format(new Date()) : "";
        synchronized (logBuffer) {
            if (logBuffer.size() >= 80) {
                logBuffer.removeFirst();
            }
            logBuffer.addLast("[" + ts + "] " + line);
        }
    }

    public String getLogsText() {
        StringBuilder sb = new StringBuilder();
        synchronized (logBuffer) {
            for (String s : logBuffer) {
                sb.append(s).append("\n");
            }
        }
        return sb.length() == 0 ? "(empty)" : sb.toString().trim();
    }

    public void clearLogs() {
        synchronized (logBuffer) {
            logBuffer.clear();
        }
    }

    public void reapplyProxyNow() {
        if (running.get()) {
            applyTelegramProxy(true, boundPort);
            addLog("Re-applied MTProto WS proxy 127.0.0.1:" + boundPort);
        }
    }

    public static final class PingReport {
        public final int okCount;
        public final int avgMs;
        public final String details;

        public PingReport(int okCount, int avgMs, String details) {
            this.okCount = okCount;
            this.avgMs = avgMs;
            this.details = details;
        }
    }

    public void runPingTestAsync(org.telegram.messenger.Utilities.Callback<PingReport> callback) {
        Thread t = new Thread(() -> {
            final String[] lines = new String[5];
            final int[] latencies = new int[5];
            Thread[] workers = new Thread[5];
            for (int i = 0; i < 5; i++) {
                final int dc = i + 1;
                final int idx = i;
                workers[i] = new Thread(() -> {
                    long t0 = android.os.SystemClock.elapsedRealtime();
                    String route = null;
                    RawWsClient ws = null;
                    try {
                        String customHost = SharedSettings.lotusWsProxyCustomHost.get();
                        if (!TextUtils.isEmpty(customHost)) {
                            String clean = customHost.trim()
                                    .replace("https://", "").replace("http://", "")
                                    .replace("wss://", "").replace("ws://", "");
                            int slash = clean.indexOf('/');
                            if (slash > 0) clean = clean.substring(0, slash);
                            if (!clean.isEmpty()) {
                                try {
                                    ws = RawWsClient.connect(clean, clean, clean, "/apiws", true, 3500);
                                    route = "Custom WSS";
                                } catch (Throwable ignore) {
                                    ws = RawWsClient.connect(clean, clean, clean, "/apiws", false, 3000);
                                    route = "Custom WS";
                                }
                            }
                        }
                        if (ws == null) {
                            String dom = "kws" + dc + ".web.telegram.org";
                            String edgeIp = getWsRedirectIp(dc, false);
                            try {
                                ws = RawWsClient.connect(edgeIp, dom, dom, "/apiws", true, 3500);
                                route = "Edge WSS";
                            } catch (Throwable ignore) {
                                try {
                                    ws = RawWsClient.connect(dom, dom, dom, "/apiws", true, 3500);
                                    route = "Direct WSS";
                                } catch (Throwable ignore2) {
                                    if (!CFPROXY_DOMAINS.isEmpty()) {
                                        String cfDom = CFPROXY_DOMAINS.get(idx % CFPROXY_DOMAINS.size());
                                        try {
                                            ws = RawWsClient.connect(cfDom, cfDom, cfDom, "/apiws", true, 3000);
                                            route = "CF WSS";
                                        } catch (Throwable ignore3) {
                                            ws = RawWsClient.connect(cfDom, cfDom, cfDom, "/apiws", false, 3000);
                                            route = "CF WS";
                                        }
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignore) {
                    } finally {
                        if (ws != null) {
                            ws.closeQuietly();
                        }
                    }
                    int ms = (int) (android.os.SystemClock.elapsedRealtime() - t0);
                    if (route != null) {
                        latencies[idx] = ms;
                        lines[idx] = "✅ DC" + dc + " (" + route + "): " + ms + " ms";
                    } else {
                        latencies[idx] = -1;
                        lines[idx] = "❌ DC" + dc + ": недоступен / таймаут";
                    }
                }, "LotusWsPingDC" + dc);
                workers[i].setDaemon(true);
                workers[i].start();
            }
            for (Thread w : workers) {
                try {
                    w.join(12000);
                } catch (InterruptedException ignore) {
                }
            }
            int ok = 0;
            int sum = 0;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 5; i++) {
                if (latencies[i] >= 0) {
                    ok++;
                    sum += latencies[i];
                }
                sb.append(lines[i] != null ? lines[i] : ("❌ DC" + (i + 1) + ": таймаут")).append("\n");
            }
            int avg = ok > 0 ? (sum / ok) : -1;
            sb.append("\n");
            if (ok >= 4) {
                sb.append("Итог: ").append(ok).append("/5 DC доступны (ср. ").append(avg).append(" мс) — обход работает отлично!");
            } else if (ok > 0) {
                sb.append("Итог: ").append(ok).append("/5 DC доступны (ср. ").append(avg).append(" мс). Можно указать свой CF Worker для лучшей стабильности.");
            } else {
                sb.append("Итог: 0/5 DC не ответили. Укажите свой Cloudflare Worker хост или проверьте сеть.");
            }
            addLog("Ping test: " + ok + "/5 OK" + (avg >= 0 ? (" avg=" + avg + "ms") : ""));
            PingReport report = new PingReport(ok, avg, sb.toString().trim());
            AndroidUtilities.runOnUIThread(() -> {
                if (callback != null) {
                    callback.run(report);
                }
            });
        }, "LotusWsPingRunner");
        t.setDaemon(true);
        t.start();
    }

    public void syncWithSetting() {
        if (SharedSettings.lotusWsProxyEnabled.get()) {
            start();
        } else {
            stop();
        }
    }

    public synchronized void start() {
        if (running.get()) {
            return;
        }
        int port = SharedSettings.lotusWsProxyPort.get();
        if (port < 1024 || port > 65535) {
            port = 1443;
        }
        try {
            serverSocket = new ServerSocket(port, 64, InetAddress.getByName("127.0.0.1"));
            boundPort = serverSocket.getLocalPort();
            ThreadPoolExecutor exec = new ThreadPoolExecutor(
                    4, 48, 30L, TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(128),
                    r -> {
                        Thread t = new Thread(r, "LotusWsProxyWorker");
                        t.setDaemon(true);
                        return t;
                    },
                    new ThreadPoolExecutor.DiscardOldestPolicy()
            );
            exec.allowCoreThreadTimeOut(true);
            pool = exec;
            running.set(true);

            acceptThread = new Thread(this::acceptLoop, "LotusWsProxyAccept");
            acceptThread.setDaemon(true);
            acceptThread.start();

            applyTelegramProxy(true, boundPort);
            addLog("Started MTProto WS Proxy on 127.0.0.1:" + boundPort);
            FileLog.d("LotusWsProxyServer started on 127.0.0.1:" + boundPort);
        } catch (Throwable t) {
            addLog("Start failed: " + t.getMessage());
            FileLog.e("LotusWsProxyServer.start", t);
            stop();
        }
    }

    public synchronized void stop() {
        boolean wasRunning = running.getAndSet(false);
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (Throwable ignore) {
        }
        serverSocket = null;
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
        activeTunnels.set(0);
        if (wasRunning) {
            applyTelegramProxy(false, boundPort);
            addLog("Stopped WS Proxy");
            FileLog.d("LotusWsProxyServer stopped");
        }
    }

    private void applyTelegramProxy(boolean enable, int port) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                SharedConfig.loadProxyList();
                SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
                if (enable) {
                    // Clean up any stale SOCKS5 127.0.0.1 entry from older LotusGram builds on the same port
                    for (int i = SharedConfig.proxyList.size() - 1; i >= 0; i--) {
                        SharedConfig.ProxyInfo existing = SharedConfig.proxyList.get(i);
                        if (existing != null
                                && existing.settings.getType() == ProxySettings.Type.SOCKS5
                                && "127.0.0.1".equals(existing.settings.getAddress())
                                && existing.settings.getPort() == port) {
                            SharedConfig.proxyList.remove(i);
                        }
                    }
                    ProxySettings ps = ProxySettings.builder()
                            .setType(ProxySettings.Type.MTPROTO)
                            .setAddress("127.0.0.1")
                            .setPort(port)
                            .setSecret(LOCAL_MTPROTO_SECRET_HEX)
                            .build();
                    SharedConfig.ProxyInfo local = new SharedConfig.ProxyInfo(ps);
                    SharedConfig.ProxyInfo added = SharedConfig.addProxy(local);
                    SharedConfig.currentProxy = added;
                    SharedConfig.saveProxyList();

                    added.settings.toSharedPreferences(editor);
                    editor.putBoolean("proxy_enabled", true);
                    editor.commit();

                    ConnectionsManager.setProxySettings(true, added.settings);
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
                    ConnectionsManager.getInstance(UserConfig.selectedAccount).checkConnection();
                } else {
                    if (SharedConfig.currentProxy != null
                            && "127.0.0.1".equals(SharedConfig.currentProxy.settings.getAddress())
                            && SharedConfig.currentProxy.settings.getPort() == port) {
                        editor.putBoolean("proxy_enabled", false);
                        editor.commit();
                        ConnectionsManager.setProxySettings(false, null);
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
                    }
                }
            } catch (Throwable t) {
                addLog("applyTelegramProxy error: " + t.getMessage());
                FileLog.e("LotusWsProxyServer.applyTelegramProxy", t);
            }
        });
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                ServerSocket ss = serverSocket;
                if (ss == null || ss.isClosed()) break;
                Socket client = ss.accept();
                client.setTcpNoDelay(true);
                client.setSoTimeout(0);
                ExecutorService ex = pool;
                if (ex != null && !ex.isShutdown()) {
                    ex.execute(() -> handleMtprotoClient(client));
                } else {
                    client.close();
                }
            } catch (Throwable t) {
                if (running.get()) {
                    FileLog.e("LotusWsProxyServer.acceptLoop", t);
                }
            }
        }
    }

    private void handleMtprotoClient(Socket client) {
        activeTunnels.incrementAndGet();
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(client.getInputStream(), 32768));
            OutputStream out = client.getOutputStream();

            byte[] handshake = new byte[HANDSHAKE_LEN];
            in.readFully(handshake);

            // Decrypt 64-byte MTProto obfuscated2 handshake with SHA256(prekey + secret)
            byte[] decPrekeyAndIv = Arrays.copyOfRange(handshake, SKIP_LEN, SKIP_LEN + KEY_LEN + IV_LEN);
            byte[] decPrekey = Arrays.copyOfRange(decPrekeyAndIv, 0, KEY_LEN);
            byte[] decIv = Arrays.copyOfRange(decPrekeyAndIv, KEY_LEN, KEY_LEN + IV_LEN);
            byte[] cltDecKey = sha256Concat(decPrekey, LOCAL_MTPROTO_SECRET_BYTES);

            Cipher cltDec = createAesCtr(cltDecKey, decIv);
            byte[] decrypted = cltDec.update(handshake);
            if (decrypted == null || decrypted.length < HANDSHAKE_LEN) {
                return;
            }

            int protoInt = ((decrypted[PROTO_TAG_POS] & 0xFF) << 24)
                    | ((decrypted[PROTO_TAG_POS + 1] & 0xFF) << 16)
                    | ((decrypted[PROTO_TAG_POS + 2] & 0xFF) << 8)
                    | (decrypted[PROTO_TAG_POS + 3] & 0xFF);
            if (protoInt != PROTO_ABRIDGED && protoInt != PROTO_INTERMEDIATE && protoInt != PROTO_PADDED_INTERMEDIATE) {
                addLog("Ignored non-MTProto handshake (tag=0x" + Integer.toHexString(protoInt) + ")");
                return;
            }
            byte[] protoTag = Arrays.copyOfRange(decrypted, PROTO_TAG_POS, PROTO_TAG_POS + 4);

            short dcIdx = (short) ((decrypted[DC_IDX_POS] & 0xFF) | ((decrypted[DC_IDX_POS + 1] & 0xFF) << 8));
            int rawDc = Math.abs((int) dcIdx);
            boolean isMedia = dcIdx < 0;
            boolean isTestDc = rawDc >= 10000;
            int dc = isTestDc ? (rawDc - 10000) : rawDc;
            if (dc <= 0) {
                dc = 2;
            }
            short relayDcIdx = (short) (isMedia ? -dc : dc);

            // Build client encryptor (reversing prekey+iv, starts at offset 0)
            byte[] cltEncPrekeyIv = reverseBytes(decPrekeyAndIv);
            byte[] cltEncKey = sha256Concat(Arrays.copyOfRange(cltEncPrekeyIv, 0, KEY_LEN), LOCAL_MTPROTO_SECRET_BYTES);
            byte[] cltEncIv = Arrays.copyOfRange(cltEncPrekeyIv, KEY_LEN, KEY_LEN + IV_LEN);
            Cipher cltEnc = createAesCtr(cltEncKey, cltEncIv);

            // Build relay_init + Telegram-side AES-256-CTR ciphers
            byte[] relayInit = generateRelayInit(protoTag, relayDcIdx);
            byte[] tgEncKey = Arrays.copyOfRange(relayInit, SKIP_LEN, SKIP_LEN + KEY_LEN);
            byte[] tgEncIv = Arrays.copyOfRange(relayInit, SKIP_LEN + KEY_LEN, SKIP_LEN + KEY_LEN + IV_LEN);
            Cipher tgEnc = createAesCtr(tgEncKey, tgEncIv);
            tgEnc.update(new byte[HANDSHAKE_LEN]); // fast-forward 64 bytes

            byte[] tgDecPrekeyIv = reverseBytes(Arrays.copyOfRange(relayInit, SKIP_LEN, SKIP_LEN + KEY_LEN + IV_LEN));
            byte[] tgDecKey = Arrays.copyOfRange(tgDecPrekeyIv, 0, KEY_LEN);
            byte[] tgDecIv = Arrays.copyOfRange(tgDecPrekeyIv, KEY_LEN, KEY_LEN + IV_LEN);
            Cipher tgDec = createAesCtr(tgDecKey, tgDecIv);

            // Try WebSocket routes first (Custom CF Worker -> Edge IP 149.154.167.220 -> Direct DNS -> CF Pool)
            RawWsClient ws = connectBestWebSocket(dc, isMedia, isTestDc);
            if (ws != null) {
                wsTunnels.incrementAndGet();
                try {
                    bridgeOverWebSocket(client, in, out, ws, relayInit, protoInt, cltDec, cltEnc, tgEnc, tgDec);
                } finally {
                    ws.closeQuietly();
                }
                return;
            }

            // Last resort: direct TCP MTProto fallback with re-encryption
            String directIp = getDefaultDcIp(dc, isTestDc);
            addLog("DC" + dc + (isMedia ? "m" : "") + " all WS failed -> direct TCP " + directIp + ":443");
            bridgeOverDirectTcp(client, in, out, directIp, 443, relayInit, cltDec, cltEnc, tgEnc, tgDec);
        } catch (Throwable t) {
            if (running.get() && !(t instanceof EOFException)) {
                FileLog.e("LotusWsProxyServer.handleMtprotoClient", t);
            }
        } finally {
            activeTunnels.decrementAndGet();
            try {
                client.close();
            } catch (Throwable ignore) {
            }
        }
    }

    private RawWsClient connectBestWebSocket(int dc, boolean isMedia, boolean isTestDc) {
        String wsPath = isTestDc ? "/apiws_test" : "/apiws";
        int wsDc = (dc == 203) ? 2 : dc;
        String primaryDomain = isMedia ? ("kws" + wsDc + "-1.web.telegram.org") : ("kws" + wsDc + ".web.telegram.org");
        String fallbackDomain = "kws" + wsDc + ".web.telegram.org";

        // 1. User-configured Cloudflare Worker host (highest priority if set)
        String customHost = SharedSettings.lotusWsProxyCustomHost.get();
        if (!TextUtils.isEmpty(customHost)) {
            String clean = customHost.trim()
                    .replace("https://", "")
                    .replace("http://", "")
                    .replace("wss://", "")
                    .replace("ws://", "");
            int slash = clean.indexOf('/');
            if (slash > 0) clean = clean.substring(0, slash);
            if (!clean.isEmpty()) {
                for (boolean tls : new boolean[]{true, false}) {
                    try {
                        RawWsClient ws = RawWsClient.connect(clean, clean, clean, wsPath, tls, 5000);
                        addLog("DC" + dc + (isMedia ? "m" : "") + " -> Custom CF " + (tls ? "WSS" : "WS") + " (" + clean + ")");
                        return ws;
                    } catch (Throwable e) {
                        addLog("Custom CF " + (tls ? "WSS" : "WS") + " fail: " + e.getMessage());
                    }
                }
            }
        }

        // 2. Direct Telegram WebSocket Edge IP (Flowseal/tg-ws-proxy dc_redirects: 149.154.167.220 for DC2/DC4!)
        String edgeIp = getWsRedirectIp(dc, isTestDc);
        if (!TextUtils.isEmpty(edgeIp)) {
            String[] domains = isMedia ? new String[]{primaryDomain, fallbackDomain} : new String[]{fallbackDomain};
            for (String dom : domains) {
                try {
                    RawWsClient ws = RawWsClient.connect(edgeIp, dom, dom, wsPath, true, 4500);
                    addLog("DC" + dc + (isMedia ? "m" : "") + " -> Edge WSS " + edgeIp + " (" + dom + ")");
                    return ws;
                } catch (Throwable e) {
                    addLog("Edge WSS DC" + dc + " (" + edgeIp + ") fail: " + e.getMessage());
                }
            }
        }

        // 3. Direct DNS kws{dc}.web.telegram.org
        try {
            RawWsClient ws = RawWsClient.connect(primaryDomain, primaryDomain, primaryDomain, wsPath, true, 4500);
            addLog("DC" + dc + (isMedia ? "m" : "") + " -> Direct WSS (" + primaryDomain + ")");
            return ws;
        } catch (Throwable e) {
            addLog("Direct WSS DC" + dc + " fail: " + e.getMessage());
        }

        // 4. Built-in Cloudflare Proxy pool (both TLS 443 and non-TLS 80 to bypass SNI DPI)
        if (!isTestDc && !CFPROXY_DOMAINS.isEmpty()) {
            List<String> shuffled = new ArrayList<>(CFPROXY_DOMAINS);
            Collections.shuffle(shuffled, SECURE_RANDOM);
            int maxTries = Math.min(4, shuffled.size());
            for (int i = 0; i < maxTries; i++) {
                String cfDom = shuffled.get(i);
                boolean useTls = (i % 2 == 0);
                try {
                    RawWsClient ws = RawWsClient.connect(cfDom, cfDom, cfDom, wsPath, useTls, 3500);
                    addLog("DC" + dc + (isMedia ? "m" : "") + " -> CF " + (useTls ? "WSS" : "WS") + " (" + cfDom + ")");
                    return ws;
                } catch (Throwable e) {
                    addLog("CF " + (useTls ? "WSS" : "WS") + " fail (" + cfDom + "): " + e.getMessage());
                }
            }
        }

        return null;
    }

    private void bridgeOverWebSocket(
            Socket client,
            InputStream clientIn,
            OutputStream clientOut,
            RawWsClient ws,
            byte[] relayInit,
            int protoInt,
            Cipher cltDec,
            Cipher cltEnc,
            Cipher tgEnc,
            Cipher tgDec
    ) throws IOException {
        // Send 64-byte relay_init as first WS binary frame
        ws.sendBinary(relayInit);

        final AtomicBoolean closed = new AtomicBoolean(false);
        ExecutorService ex = pool;
        if (ex == null || ex.isShutdown()) {
            return;
        }

        // Telegram WS -> Client TCP thread
        ex.execute(() -> {
            try {
                while (!closed.get() && running.get()) {
                    byte[] payload = ws.readBinaryMessage();
                    if (payload == null) {
                        break;
                    }
                    if (payload.length == 0) {
                        continue;
                    }
                    byte[] plain = tgDec.update(payload);
                    if (plain != null && plain.length > 0) {
                        byte[] toClient = cltEnc.update(plain);
                        if (toClient != null && toClient.length > 0) {
                            clientOut.write(toClient);
                            clientOut.flush();
                        }
                    }
                }
            } catch (Throwable ignore) {
            } finally {
                closed.set(true);
                ws.closeQuietly();
                try {
                    client.close();
                } catch (Throwable ignore) {
                }
            }
        });

        // Client TCP -> Telegram WS (with MTProto packet boundary splitting!)
        MsgSplitter splitter = new MsgSplitter(protoInt);
        byte[] buf = new byte[32768];
        int n;
        while (!closed.get() && running.get() && (n = clientIn.read(buf)) != -1) {
            if (n <= 0) continue;
            byte[] plain = cltDec.update(buf, 0, n);
            if (plain == null || plain.length == 0) continue;
            byte[] tgCipher = tgEnc.update(plain);
            if (tgCipher == null || tgCipher.length == 0) continue;

            List<byte[]> frames = splitter.split(tgCipher, plain);
            for (int i = 0; i < frames.size(); i++) {
                ws.sendBinary(frames.get(i));
            }
        }
        closed.set(true);
    }

    private void bridgeOverDirectTcp(
            Socket client,
            InputStream clientIn,
            OutputStream clientOut,
            String host,
            int port,
            byte[] relayInit,
            Cipher cltDec,
            Cipher cltEnc,
            Cipher tgEnc,
            Cipher tgDec
    ) {
        fallbackTunnels.incrementAndGet();
        try (Socket remote = new Socket()) {
            remote.setTcpNoDelay(true);
            remote.connect(new InetSocketAddress(host, port), 6000);
            InputStream remoteIn = remote.getInputStream();
            OutputStream remoteOut = remote.getOutputStream();

            remoteOut.write(relayInit);
            remoteOut.flush();

            ExecutorService ex = pool;
            if (ex != null && !ex.isShutdown()) {
                ex.execute(() -> {
                    try {
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = remoteIn.read(buf)) != -1) {
                            if (n <= 0) continue;
                            byte[] plain = tgDec.update(buf, 0, n);
                            if (plain != null && plain.length > 0) {
                                byte[] toClient = cltEnc.update(plain);
                                if (toClient != null && toClient.length > 0) {
                                    clientOut.write(toClient);
                                    clientOut.flush();
                                }
                            }
                        }
                    } catch (Throwable ignore) {
                    } finally {
                        try {
                            client.close();
                        } catch (Throwable ignore) {
                        }
                    }
                });
            }
            byte[] buf = new byte[32768];
            int n;
            while ((n = clientIn.read(buf)) != -1) {
                if (n <= 0) continue;
                byte[] plain = cltDec.update(buf, 0, n);
                if (plain != null && plain.length > 0) {
                    byte[] toTg = tgEnc.update(plain);
                    if (toTg != null && toTg.length > 0) {
                        remoteOut.write(toTg);
                        remoteOut.flush();
                    }
                }
            }
        } catch (Throwable e) {
            addLog("Direct TCP " + host + ":" + port + " fail: " + e.getMessage());
        }
    }

    // --- MTProto Obfuscated2 Helpers ---

    private static byte[] generateRelayInit(byte[] protoTag, short dcIdx) throws Exception {
        byte[] rnd = new byte[HANDSHAKE_LEN];
        while (true) {
            SECURE_RANDOM.nextBytes(rnd);
            if ((rnd[0] & 0xFF) == 0xEF) continue;
            int first4 = ((rnd[0] & 0xFF) << 24) | ((rnd[1] & 0xFF) << 16) | ((rnd[2] & 0xFF) << 8) | (rnd[3] & 0xFF);
            if (first4 == 0x48454144 || first4 == 0x504F5354 || first4 == 0x47455420
                    || first4 == 0xEEEEEEEE || first4 == 0xDDDDDDDD || first4 == 0x16030102 || first4 == 0x4F505449) {
                continue;
            }
            int next4 = ((rnd[4] & 0xFF) << 24) | ((rnd[5] & 0xFF) << 16) | ((rnd[6] & 0xFF) << 8) | (rnd[7] & 0xFF);
            if (next4 == 0) continue;
            break;
        }
        byte[] encKey = Arrays.copyOfRange(rnd, SKIP_LEN, SKIP_LEN + KEY_LEN);
        byte[] encIv = Arrays.copyOfRange(rnd, SKIP_LEN + KEY_LEN, SKIP_LEN + KEY_LEN + IV_LEN);
        Cipher enc = createAesCtr(encKey, encIv);
        byte[] encFull = enc.update(rnd);

        byte[] tailPlain = new byte[8];
        System.arraycopy(protoTag, 0, tailPlain, 0, 4);
        tailPlain[4] = (byte) (dcIdx & 0xFF);
        tailPlain[5] = (byte) ((dcIdx >>> 8) & 0xFF);
        byte[] pad2 = new byte[2];
        SECURE_RANDOM.nextBytes(pad2);
        tailPlain[6] = pad2[0];
        tailPlain[7] = pad2[1];

        for (int i = 0; i < 8; i++) {
            byte ks = (byte) (encFull[PROTO_TAG_POS + i] ^ rnd[PROTO_TAG_POS + i]);
            rnd[PROTO_TAG_POS + i] = (byte) (tailPlain[i] ^ ks);
        }
        return rnd;
    }

    private static Cipher createAesCtr(byte[] key, byte[] iv) throws Exception {
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return c;
    }

    private static byte[] sha256Concat(byte[] a, byte[] b) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(a);
        md.update(b);
        return md.digest();
    }

    private static byte[] reverseBytes(byte[] src) {
        byte[] dst = new byte[src.length];
        for (int i = 0; i < src.length; i++) {
            dst[i] = src[src.length - 1 - i];
        }
        return dst;
    }

    private static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) ((Character.digit(hex.charAt(i * 2), 16) << 4)
                    | Character.digit(hex.charAt(i * 2 + 1), 16));
        }
        return out;
    }

    private static String getWsRedirectIp(int dc, boolean isTestDc) {
        if (isTestDc) return getDefaultDcIp(dc, true);
        // Flowseal/tg-ws-proxy: DC2 & DC4 route through Telegram's unthrottled WS edge IP 149.154.167.220
        if (dc == 2 || dc == 4 || dc == 203) return "149.154.167.220";
        return getDefaultDcIp(dc, false);
    }

    private static String getDefaultDcIp(int dc, boolean isTestDc) {
        if (isTestDc) {
            switch (dc) {
                case 1: return "149.154.175.10";
                case 3: return "149.154.175.117";
                default: return "149.154.167.40";
            }
        }
        switch (dc) {
            case 1: return "149.154.175.50";
            case 2: return "149.154.167.51";
            case 3: return "149.154.175.100";
            case 4: return "149.154.167.91";
            case 5: return "149.154.171.5";
            case 203: return "91.105.192.100";
            default: return "149.154.167.51";
        }
    }

    private static List<String> decodeCfDomains() {
        List<String> out = new ArrayList<>(CFPROXY_ENC.length);
        for (String enc : CFPROXY_ENC) {
            if (!enc.endsWith(".com")) {
                out.add(enc);
                continue;
            }
            String p = enc.substring(0, enc.length() - 4);
            int n = 0;
            for (int i = 0; i < p.length(); i++) {
                if (Character.isLetter(p.charAt(i))) n++;
            }
            StringBuilder sb = new StringBuilder(p.length() + 6);
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c >= 'a' && c <= 'z') {
                    int shifted = ((c - 'a' - n) % 26 + 26) % 26;
                    sb.append((char) ('a' + shifted));
                } else if (c >= 'A' && c <= 'Z') {
                    int shifted = ((c - 'A' - n) % 26 + 26) % 26;
                    sb.append((char) ('A' + shifted));
                } else {
                    sb.append(c);
                }
            }
            sb.append(".co.uk");
            out.add(sb.toString());
        }
        return out;
    }

    // --- MTProto Packet Boundary Splitter (required by kws*.web.telegram.org/apiws) ---

    private static final class MsgSplitter {
        private final int proto;
        private final ByteArrayOutputStream cipherBuf = new ByteArrayOutputStream();
        private final ByteArrayOutputStream plainBuf = new ByteArrayOutputStream();
        private boolean disabled;

        MsgSplitter(int proto) {
            this.proto = proto;
        }

        List<byte[]> split(byte[] cipherChunk, byte[] plainChunk) {
            List<byte[]> parts = new ArrayList<>(2);
            if (cipherChunk.length == 0) return parts;
            if (disabled) {
                parts.add(cipherChunk);
                return parts;
            }
            // Fast path: empty buffer + single complete packet (zero ByteArrayOutputStream copy)
            if (cipherBuf.size() == 0) {
                int singleLen = nextPacketLen(plainChunk, 0, plainChunk.length);
                if (singleLen == plainChunk.length) {
                    parts.add(cipherChunk);
                    return parts;
                }
            }
            cipherBuf.write(cipherChunk, 0, cipherChunk.length);
            plainBuf.write(plainChunk, 0, plainChunk.length);

            byte[] cAll = cipherBuf.toByteArray();
            byte[] pAll = plainBuf.toByteArray();
            int offset = 0;
            int total = cAll.length;

            while (offset < total) {
                int pktLen = nextPacketLen(pAll, offset, total - offset);
                if (pktLen < 0) {
                    break; // need more bytes
                }
                if (pktLen == 0) {
                    parts.add(Arrays.copyOfRange(cAll, offset, total));
                    offset = total;
                    disabled = true;
                    break;
                }
                parts.add(Arrays.copyOfRange(cAll, offset, offset + pktLen));
                offset += pktLen;
            }

            if (offset > 0) {
                cipherBuf.reset();
                plainBuf.reset();
                if (offset < total) {
                    cipherBuf.write(cAll, offset, total - offset);
                    plainBuf.write(pAll, offset, total - offset);
                }
            }
            return parts;
        }

        private int nextPacketLen(byte[] p, int off, int avail) {
            if (avail <= 0) return -1;
            if (proto == PROTO_ABRIDGED) {
                int first = p[off] & 0xFF;
                int headerLen;
                int payloadLen;
                if (first == 0x7F || first == 0xFF) {
                    if (avail < 4) return -1;
                    payloadLen = ((p[off + 1] & 0xFF)
                            | ((p[off + 2] & 0xFF) << 8)
                            | ((p[off + 3] & 0xFF) << 16)) * 4;
                    headerLen = 4;
                } else {
                    payloadLen = (first & 0x7F) * 4;
                    headerLen = 1;
                }
                if (payloadLen <= 0) return 0;
                int total = headerLen + payloadLen;
                return avail < total ? -1 : total;
            }
            if (proto == PROTO_INTERMEDIATE || proto == PROTO_PADDED_INTERMEDIATE) {
                if (avail < 4) return -1;
                int payloadLen = ((p[off] & 0xFF)
                        | ((p[off + 1] & 0xFF) << 8)
                        | ((p[off + 2] & 0xFF) << 16)
                        | ((p[off + 3] & 0xFF) << 24)) & 0x7FFFFFFF;
                if (payloadLen <= 0) return 0;
                int total = 4 + payloadLen;
                return avail < total ? -1 : total;
            }
            return 0;
        }
    }

    // --- Minimal RFC 6455 Raw WebSocket Client with Custom IP + SNI + Host Support ---

    private static final class RawWsClient {
        private static final int OP_CONT = 0x0;
        private static final int OP_BINARY = 0x2;
        private static final int OP_CLOSE = 0x8;
        private static final int OP_PING = 0x9;
        private static final int OP_PONG = 0xA;

        private final Socket socket;
        private final DataInputStream in;
        private final OutputStream out;
        private final Object writeLock = new Object();
        private final byte[] maskBuf = new byte[4];
        private byte[] sendScratch = new byte[4096];

        private RawWsClient(Socket socket, DataInputStream in, OutputStream out) {
            this.socket = socket;
            this.in = in;
            this.out = out;
        }

        static RawWsClient connect(String connectHost, String httpHost, String sniHost, String path, boolean useTls, int timeoutMs) throws IOException {
            Socket raw = new Socket();
            Socket sock = raw;
            try {
                raw.setTcpNoDelay(true);
                raw.connect(new InetSocketAddress(connectHost, useTls ? 443 : 80), timeoutMs);
                raw.setSoTimeout(timeoutMs);

                if (useTls) {
                    SSLSocketFactory sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
                    SSLSocket ssl = (SSLSocket) sf.createSocket(raw, sniHost, 443, true);
                    if (Build.VERSION.SDK_INT >= 24 && !TextUtils.isEmpty(sniHost)) {
                        SSLParameters params = ssl.getSSLParameters();
                        params.setServerNames(Collections.singletonList(new SNIHostName(sniHost)));
                        ssl.setSSLParameters(params);
                    }
                    ssl.startHandshake();
                    sock = ssl;
                }

                DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream(), 32768));
                OutputStream out = sock.getOutputStream();

                byte[] keyBytes = new byte[16];
                SECURE_RANDOM.nextBytes(keyBytes);
                String wsKey = android.util.Base64.encodeToString(keyBytes, android.util.Base64.NO_WRAP);

                String req = "GET " + path + " HTTP/1.1\r\n"
                        + "Host: " + httpHost + "\r\n"
                        + "Upgrade: websocket\r\n"
                        + "Connection: Upgrade\r\n"
                        + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                        + "Sec-WebSocket-Version: 13\r\n"
                        + "Sec-WebSocket-Protocol: binary\r\n"
                        + "Origin: https://web.telegram.org\r\n"
                        + "User-Agent: Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36\r\n"
                        + "\r\n";
                out.write(req.getBytes(StandardCharsets.US_ASCII));
                out.flush();

                String statusLine = readHttpLine(in);
                if (statusLine == null || !statusLine.contains("101")) {
                    throw new IOException("WS handshake rejected: " + statusLine);
                }
                while (true) {
                    String line = readHttpLine(in);
                    if (line == null || line.isEmpty()) break;
                }

                sock.setSoTimeout(0);
                return new RawWsClient(sock, in, out);
            } catch (IOException | RuntimeException e) {
                try {
                    sock.close();
                } catch (Throwable ignore) {
                }
                if (sock != raw) {
                    try {
                        raw.close();
                    } catch (Throwable ignore) {
                    }
                }
                throw e;
            }
        }

        private static String readHttpLine(InputStream in) throws IOException {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
            int prev = -1;
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') {
                    byte[] arr = baos.toByteArray();
                    int len = arr.length;
                    if (prev == '\r' && len > 0) len--;
                    return new String(arr, 0, len, StandardCharsets.US_ASCII);
                }
                baos.write(b);
                prev = b;
            }
            return baos.size() == 0 ? null : new String(baos.toByteArray(), StandardCharsets.US_ASCII);
        }

        void sendBinary(byte[] data) throws IOException {
            sendFrame(OP_BINARY, data);
        }

        private void sendFrame(int opcode, byte[] data) throws IOException {
            int len = data.length;
            synchronized (writeLock) {
                SECURE_RANDOM.nextBytes(maskBuf);
                out.write(0x80 | (opcode & 0x0F));
                if (len < 126) {
                    out.write(0x80 | len);
                } else if (len < 65536) {
                    out.write(0x80 | 126);
                    out.write((len >>> 8) & 0xFF);
                    out.write(len & 0xFF);
                } else {
                    out.write(0x80 | 127);
                    out.write(0);
                    out.write(0);
                    out.write(0);
                    out.write(0);
                    out.write((len >>> 24) & 0xFF);
                    out.write((len >>> 16) & 0xFF);
                    out.write((len >>> 8) & 0xFF);
                    out.write(len & 0xFF);
                }
                out.write(maskBuf);
                if (len > 0) {
                    if (sendScratch.length < len) {
                        sendScratch = new byte[Math.max(len, sendScratch.length * 2)];
                    }
                    for (int i = 0; i < len; i++) {
                        sendScratch[i] = (byte) (data[i] ^ maskBuf[i & 3]);
                    }
                    out.write(sendScratch, 0, len);
                }
                out.flush();
            }
        }

        byte[] readBinaryMessage() throws IOException {
            ByteArrayOutputStream frag = null;
            while (true) {
                int b0;
                try {
                    b0 = in.readUnsignedByte();
                } catch (EOFException e) {
                    return null;
                }
                int b1 = in.readUnsignedByte();
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long payloadLen = b1 & 0x7F;
                if (payloadLen == 126) {
                    payloadLen = in.readUnsignedShort();
                } else if (payloadLen == 127) {
                    payloadLen = in.readLong();
                }
                if (payloadLen < 0 || payloadLen > 16 * 1024 * 1024) {
                    throw new IOException("WS frame too large: " + payloadLen);
                }
                byte[] maskKey = null;
                if (masked) {
                    maskKey = new byte[4];
                    in.readFully(maskKey);
                }
                byte[] payload = new byte[(int) payloadLen];
                if (payload.length > 0) {
                    in.readFully(payload);
                    if (maskKey != null) {
                        for (int i = 0; i < payload.length; i++) {
                            payload[i] ^= maskKey[i & 3];
                        }
                    }
                }

                if (opcode == OP_PING) {
                    sendFrame(OP_PONG, payload);
                    continue;
                }
                if (opcode == OP_PONG) {
                    continue;
                }
                if (opcode == OP_CLOSE) {
                    return null;
                }
                if (opcode == OP_BINARY || opcode == OP_CONT) {
                    if (fin && frag == null) {
                        return payload;
                    }
                    if (frag == null) {
                        frag = new ByteArrayOutputStream(payload.length * 2);
                    }
                    frag.write(payload);
                    if (fin) {
                        return frag.toByteArray();
                    }
                }
            }
        }

        void closeQuietly() {
            try {
                socket.close();
            } catch (Throwable ignore) {
            }
        }
    }
}
