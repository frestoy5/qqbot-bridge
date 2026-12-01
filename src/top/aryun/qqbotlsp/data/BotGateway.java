package top.aryun.qqbotlsp.data;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * 「内置机器人群」：模块自己连 QQ 机器人网关，谁在这个群里说话就记谁的 openid。
 *
 * 文档「WebSocket 方式」：
 *   GET /gateway/bot 取 wss 地址（2 QPM，只取一次）
 *   Hello(op10) → Identify(op2, intents, shard [0,1]) → 心跳(op1) → 断线 Resume(op6)
 *   收到 GROUP_AT_MESSAGE_CREATE / GROUP_MESSAGE_CREATE 就交给 MsgIdIndex 落盘
 *
 * 全部在模块 App 进程里跑，QQ 进程读的是同一个文件。
 */
public final class BotGateway {

    private static final String TAG = "QQBotLSPGateway";
    private static final String FALLBACK_URL = "wss://api.bot.qq.com/websocket";
    /** GROUP_AND_C2C_EVENT(1<<25) | PUBLIC_GUILD_MESSAGES(1<<30)。 */
    private static final int INTENTS = (1 << 25) | (1 << 30);

    public interface Listener {
        void onState(String text, boolean online);
    }

    private static volatile BotGateway sInstance;

    private final Context context;
    private final Prefs prefs;
    private final OkHttpClient http = new OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger attempts = new AtomicInteger();
    private final AtomicReference<String> state = new AtomicReference<>("未启动");

    private WebSocket socket;
    private String gatewayUrl;
    private String sessionId;
    private Integer seq;
    private volatile Listener listener;

    private BotGateway(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new Prefs(this.context);
    }

    public static BotGateway get(Context context) {
        BotGateway existing = sInstance;
        if (existing != null) {
            return existing;
        }
        synchronized (BotGateway.class) {
            if (sInstance == null) {
                sInstance = new BotGateway(context);
            }
            return sInstance;
        }
    }

    public String stateText() {
        return state.get();
    }

    public boolean isRunning() {
        return running.get();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        updateState("正在连接…", false);
        attempts.set(0);
        scheduler.execute(this::open);
    }

    public void stop() {
        running.set(false);
        WebSocket current = socket;
        socket = null;
        if (current != null) {
            current.close(1000, "stop");
        }
        updateState("已停止", false);
    }

    private void open() {
        if (!running.get()) {
            return;
        }
        try {
            String appId = prefs.appId().trim();
            String secret = prefs.appSecret().trim();
            if (appId.isEmpty() || secret.isEmpty()) {
                updateState("缺少 AppID / AppSecret", false);
                running.set(false);
                return;
            }
            BotApi.Token token = BotApi.fetchToken(appId, secret);
            if (gatewayUrl == null) {
                gatewayUrl = fetchGatewayUrl(token.accessToken);
            }
            socket = http.newWebSocket(new Request.Builder().url(gatewayUrl).build(),
                    new SocketListener(token.accessToken));
        } catch (Throwable t) {
            updateState("连接失败：" + t.getMessage(), false);
            scheduleReconnect("open 失败");
        }
    }

    private String fetchGatewayUrl(String token) throws Exception {
        JSONObject json = BotApi.get(token, BotApi.BASE + "/gateway/bot");
        String url = json.optString("url", "");
        return url.isEmpty() ? FALLBACK_URL : url;
    }

    private void scheduleReconnect(String reason) {
        if (!running.get()) {
            return;
        }
        int round = attempts.incrementAndGet();
        long delay = Math.min(30_000L, (1L << Math.min(round - 1, 5)) * 1000L);
        updateState("重连中（第 " + round + " 次）：" + reason, false);
        WebSocket current = socket;
        socket = null;
        if (current != null) {
            current.cancel();
        }
        scheduler.schedule(this::open, delay, TimeUnit.MILLISECONDS);
    }

    private final class SocketListener extends WebSocketListener {
        private final String token;

        SocketListener(String token) {
            this.token = token;
        }

        @Override
        public void onMessage(WebSocket webSocket, String text) {
            handle(text);
        }

        @Override
        public void onFailure(WebSocket webSocket, Throwable t, Response response) {
            if (!running.get()) {
                return;
            }
            scheduleReconnect(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
        }

        @Override
        public void onClosed(WebSocket webSocket, int code, String reason) {
            if (!running.get()) {
                return;
            }
            if (code == 4006 || code == 4007) {
                sessionId = null;
                seq = null;
            }
            scheduleReconnect("关闭 " + code);
        }

        private void handle(String text) {
            try {
                JSONObject json = new JSONObject(text);
                int op = json.optInt("op", -1);
                if (json.has("s")) {
                    seq = json.optInt("s");
                }
                switch (op) {
                    case 10: {
                        JSONObject d = json.optJSONObject("d");
                        long interval = d == null ? 45000 : d.optLong("heartbeat_interval", 45000);
                        if (sessionId != null) {
                            resume(token);
                        } else {
                            identify(token);
                        }
                        heartbeat(interval);
                        break;
                    }
                    case 0: {
                        String type = json.optString("t", "");
                        if ("READY".equals(type)) {
                            JSONObject d = json.optJSONObject("d");
                            sessionId = d == null ? null : d.optString("session_id", null);
                            attempts.set(0);
                            updateState("在线（群消息会记进索引）", true);
                        } else if ("RESUMED".equals(type)) {
                            attempts.set(0);
                            updateState("在线（已恢复）", true);
                        }
                        if (!type.isEmpty()) {
                            Log.i(TAG, "event t=" + type);
                        }
                        if (!type.isEmpty() && !"READY".equals(type) && !"RESUMED".equals(type)) {
                            MsgIdIndex.record(context, text);
                        }
                        break;
                    }
                    case 7:
                        scheduleReconnect("服务端要求重连");
                        break;
                    case 9:
                        sessionId = null;
                        seq = null;
                        scheduleReconnect("会话失效");
                        break;
                    default:
                        break;
                }
            } catch (Throwable t) {
                Log.w(TAG, "handle frame failed: " + t);
            }
        }
    }

    private void identify(String token) {
        try {
            JSONObject d = new JSONObject()
                    .put("token", "QQBot " + token)
                    .put("intents", INTENTS)
                    .put("shard", new JSONArray().put(0).put(1))
                    .put("properties", new JSONObject()
                            .put("$os", "android")
                            .put("$browser", "android")
                            .put("$device", "android"));
            send(new JSONObject().put("op", 2).put("d", d));
        } catch (Throwable ignored) {
        }
    }

    private void resume(String token) {
        try {
            JSONObject d = new JSONObject()
                    .put("token", "QQBot " + token)
                    .put("session_id", sessionId)
                    .put("seq", seq == null ? 0 : seq);
            send(new JSONObject().put("op", 6).put("d", d));
        } catch (Throwable ignored) {
        }
    }

    private void heartbeat(long intervalMs) {
        scheduler.scheduleAtFixedRate(() -> {
            if (!running.get()) {
                return;
            }
            try {
                send(new JSONObject().put("op", 1)
                        .put("d", seq == null ? JSONObject.NULL : seq));
            } catch (Throwable ignored) {
            }
        }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    private void send(JSONObject payload) {
        WebSocket current = socket;
        if (current != null) {
            current.send(payload.toString());
        }
    }

    private void updateState(String text, boolean online) {
        state.set(text);
        Log.i(TAG, text);
        Listener current = listener;
        if (current != null) {
            current.onState(text, online);
        }
    }
}
