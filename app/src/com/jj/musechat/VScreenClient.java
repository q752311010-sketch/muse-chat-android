package com.jj.musechat;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.UUID;

// Agent-VScreen A-route integration: Muse隧道 is the local brain,
// Agent-VScreen (com.kilon.agentvscreen, unmodified) is the background
// virtual-screen executor. Loopback HTTP per its API.md:
//   GET  /v2/ping   (no token)
//   GET  /v2/ready  (Bearer token)
//   POST /v2/run    {"cmd":"launch X","session":"muse-tunnel","request_id":"..."}
// Port 18765, auto-advances to 18774 when occupied. Same request_id is
// idempotent for 10 minutes, so one retry is safe.
// Token lives only in private SharedPreferences; never logged.
final class VScreenClient {
    static final String PREFS = "vscreen";
    static final int PORT_MIN = 18765, PORT_MAX = 18774;
    static final String SESSION = "muse-tunnel";

    private VScreenClient() { }

    static final class Result {
        boolean ok;
        String code = "", next = "", text = "";
        int port = 0;
        // Structured act/look/spots payload (API.md 2.3): per-step
        // outcomes, numbered screen elements, notes.
        String stepsText = "", notesText = "";
        JSONArray elements = null;
        int screenW = 0, screenH = 0;
        String summary() {
            String s = (ok ? "副屏完成" : "副屏未完成");
            if (code.length() > 0) s += " [" + code + "]";
            if (next.length() > 0 && !"none".equals(next)) s += " 下一步:" + next;
            if (text.length() > 0) s += "\n" + (text.length() > 600 ? text.substring(0, 600) + "…" : text);
            return s;
        }
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String token(Context ctx) { return sp(ctx).getString("token", ""); }
    static boolean configured(Context ctx) { return token(ctx).length() > 0; }
    static int savedPort(Context ctx) { return sp(ctx).getInt("port", PORT_MIN); }

    static void save(Context ctx, String token, int port) {
        sp(ctx).edit().putString("token", token == null ? "" : token.trim())
                .putInt("port", port).apply();
    }

    // Channel rule (JJ 2026-12-13): phone calls / WeChat voice / WeChat
    // video calls run on the main screen only; everything else may use
    // the virtual screen. Existing local flows are unchanged.
    static boolean isCall(String cmd) {
        return cmd != null && (cmd.contains("拨打") || cmd.contains("打电话")
                || cmd.contains("语音通话") || cmd.contains("视频通话")
                || cmd.contains("打视频") || cmd.contains("打语音"));
    }

    // Payment/transfer never goes to the virtual screen (JJ rule).
    static boolean isPayment(String cmd) {
        return cmd != null && (cmd.contains("支付") || cmd.contains("转账")
                || cmd.contains("红包") || cmd.contains("付款") || cmd.contains("提现"));
    }

    // Find the live port: saved first, then 18765..18774. -1 = offline.
    static int discoverPort(Context ctx) {
        int saved = savedPort(ctx);
        if (ping(saved)) return saved;
        for (int p = PORT_MIN; p <= PORT_MAX; p++) {
            if (p != saved && ping(p)) {
                sp(ctx).edit().putInt("port", p).apply();
                return p;
            }
        }
        return -1;
    }

    private static boolean ping(int port) {
        try {
            Util.getString("http://127.0.0.1:" + port + "/v2/ping", 1500, null);
            return true;
        } catch (Exception e) { return false; }
    }

    // Health: "未配置令牌" / "离线" / "在线（端口 N）" / ready detail.
    static String health(Context ctx) {
        if (!configured(ctx)) return "未配置令牌";
        int port = discoverPort(ctx);
        if (port < 0) return "离线（Agent-VScreen 未运行或被冻结，先打开它）";
        try {
            JSONObject j = new JSONObject(Util.getString(
                    "http://127.0.0.1:" + port + "/v2/ready", 5000, token(ctx)));
            boolean ready = j.optBoolean("ready", j.optBoolean("ok", false));
            return (ready ? "在线·就绪" : "在线·未就绪") + "（端口 " + port + "）";
        } catch (Exception e) {
            return "在线但令牌校验失败（端口 " + port + "），重新填令牌";
        }
    }

    static Result run(Context ctx, String cmd) {
        Result r = new Result();
        if (isCall(cmd)) {
            r.code = "CALL_MAIN_SCREEN"; r.next = "user_on_phone";
            r.text = "拨打电话/微信语音/微信视频通话只在主屏操作，不走副屏。";
            return r;
        }
        if (isPayment(cmd)) {
            r.code = "PAYMENT_BLOCKED"; r.next = "user_on_phone";
            r.text = "支付/转账/红包不走副屏，请在主屏确认操作。";
            return r;
        }
        if (!configured(ctx)) {
            r.code = "NOT_CONFIGURED"; r.next = "user_on_phone";
            r.text = "副屏引擎未配置令牌：设置→副屏引擎填入 Agent-VScreen 发的令牌。";
            return r;
        }
        int port = discoverPort(ctx);
        if (port < 0) {
            r.code = "OFFLINE"; r.next = "retry_later";
            r.text = "副屏引擎离线（Agent-VScreen 未运行或被冻结），已降级：请打开 Agent-VScreen 后重试，或改用本地指令。";
            return r;
        }
        r.port = port;
        String requestId = UUID.randomUUID().toString();
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                JSONObject body = new JSONObject();
                body.put("cmd", cmd);
                body.put("session", SESSION);
                body.put("request_id", requestId);
                JSONObject j = Util.postJson("http://127.0.0.1:" + port + "/v2/run",
                        body, 120000, token(ctx));
                r.ok = j.optBoolean("ok", false);
                r.code = j.optString("code", r.ok ? "OK" : "");
                r.next = j.optString("next", "");
                r.text = j.optString("text", "");
                JSONArray steps = j.optJSONArray("steps");
                if (steps != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < steps.length(); i++) {
                        JSONObject st = steps.optJSONObject(i);
                        if (st == null) continue;
                        if (sb.length() > 0) sb.append("; ");
                        sb.append(st.optString("step")).append("=")
                          .append(st.optString("status"));
                        String sc = st.optString("code");
                        if (sc.length() > 0) sb.append("[").append(sc).append("]");
                    }
                    r.stepsText = sb.toString();
                }
                JSONObject screen = j.optJSONObject("screen");
                if (screen != null) {
                    r.screenW = screen.optInt("width", 0);
                    r.screenH = screen.optInt("height", 0);
                    r.elements = screen.optJSONArray("elements");
                }
                JSONArray notes = j.optJSONArray("notes");
                if (notes != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < notes.length(); i++) {
                        JSONObject n = notes.optJSONObject(i);
                        if (n == null) continue;
                        if (sb.length() > 0) sb.append("; ");
                        sb.append(n.optString("code"));
                    }
                    r.notesText = sb.toString();
                }
                return r;
            } catch (Exception e) {
                last = e; // same request_id: server dedupes, safe to retry once
            }
        }
        r.code = "CONNECTION_LOST"; r.next = "retry_later";
        r.text = "副屏连接中断，结果未知（request_id 已保留防重复执行）：" + last;
        return r;
    }

    // Multi-step semantic execution: act "tap 发送; type hi until text:hi"
    // Steps locate targets by on-screen text (OCR/accessibility), by
    // numbered element (tap #3, incl. textless icons), or coordinates.
    // A missed step stops the segment with code/next (API.md 3.1).
    static Result act(Context ctx, String... steps) {
        StringBuilder sb = new StringBuilder();
        for (String st : steps) {
            if (st == null || st.trim().length() == 0) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(st.trim());
        }
        String inner = sb.toString().replace("\\", "\\\\").replace("\"", "\\\"");
        return run(ctx, "act \"" + inner + "\"");
    }

    // Look at the current virtual screen: numbered elements + size.
    static Result look(Context ctx) { return run(ctx, "look"); }

    // Find tappable colour blocks (textless icons / canvas areas).
    static Result spots(Context ctx) { return run(ctx, "spots"); }
}
