package com.fongmi.android.tv.server;

import android.text.TextUtils;

import com.github.catvod.utils.Prefers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import fi.iki.elonen.NanoHTTPD;

public class ServerAuth {

    private static final String HEADER = "x-fongmi-token";
    private static final String BEARER = "Bearer ";
    private static volatile String TOKEN = token();

    public static String tokenValue() {
        return TOKEN;
    }

    public static String tokenPreview() {
        return TOKEN.substring(0, Math.min(4, TOKEN.length())) + "****";
    }

    public static void resetToken() {
        TOKEN = token();
    }

    public static String ipMode() {
        return Prefers.getString("server_ip_allow", "all");
    }

    public static void setIpMode(String mode) {
        Prefers.put("server_ip_allow", TextUtils.isEmpty(mode) ? "all" : mode);
    }

    // Note: token in query string may leak via Referer headers and logs.
    // Prefer Authorization: Bearer header for API calls where possible.
    // This method exists because QR-code / link-based access requires URL-embedded auth.
    public static String withToken(String url) {
        return url + (url.contains("?") ? "&" : "?") + "token=" + TOKEN;
    }

    public static boolean isLocal(NanoHTTPD.IHTTPSession session) {
        return isLocalIp(remoteIp(session));
    }

    public static boolean isLocalOrLan(NanoHTTPD.IHTTPSession session) {
        String ip = remoteIp(session);
        return isLocalIp(ip) || isLanIp(ip);
    }

    private static boolean isLocalIp(String ip) {
        if (TextUtils.isEmpty(ip)) return false;
        return "127.0.0.1".equals(ip) || "::1".equals(ip) || "localhost".equalsIgnoreCase(ip);
    }

    private static boolean isLanIp(String ip) {
        if (TextUtils.isEmpty(ip)) return false;
        // 169.254.0.0/16 is link-local (cloud metadata on some platforms) and must not count as LAN.
        return ip.startsWith("10.") || ip.startsWith("192.168.") || ip.matches("172\\.(1[6-9]|2[0-9]|3[0-1])\\..*");
    }

    public static boolean allow(NanoHTTPD.IHTTPSession session, String url) {
        if (!allowIp(session)) return false;
        if (!protectedPath(url)) return true;
        if (isSensitivePath(url)) return hasToken(session) || verifySignature(session);
        if (isLocal(session) && isLoopbackHost(session)) return true;
        return hasToken(session) || verifySignature(session);
    }

    private static boolean allowIp(NanoHTTPD.IHTTPSession session) {
        String mode = ipMode();
        if ("all".equals(mode)) return true;
        String ip = remoteIp(session);
        if (isLocalIp(ip)) return true;
        return "lan".equals(mode) && isLanIp(ip);
    }

    private static boolean hasToken(NanoHTTPD.IHTTPSession session) {
        return equalsToken(TOKEN, session.getParms().get("token")) || equalsToken(TOKEN, session.getHeaders().get(HEADER)) || bearer(session);
    }

    // Constant-time comparison so response timing cannot be used to recover the token byte by byte.
    private static boolean equalsToken(String expected, String provided) {
        if (expected == null || provided == null) return false;
        return MessageDigest.isEqual(expected.getBytes(), provided.getBytes());
    }

    private static boolean protectedPath(String url) {
        return url.startsWith("/manage/") || url.startsWith("/file") || url.startsWith("/upload") || url.startsWith("/newFolder") || url.startsWith("/delFolder") || url.startsWith("/delFile") || url.startsWith("/debug/") || url.startsWith("/cache") || url.startsWith("/action") || url.startsWith("/proxy") || url.startsWith("/webResource") || url.startsWith("/pan/check") || url.startsWith("/parse") || url.startsWith("/media") || url.startsWith("/tvbus") || url.startsWith("/api/playback") || url.startsWith("/playback") || url.startsWith("/m3u8") || url.startsWith("/image/");
    }

    /**
     * State-changing or sensitive paths that must carry the server token even from loopback,
     * so a same-device malicious app/page cannot silently mutate state without the token.
     */
    private static boolean isSensitivePath(String url) {
        return url.startsWith("/manage/") || url.startsWith("/file") || url.startsWith("/upload") || url.startsWith("/newFolder") || url.startsWith("/delFolder") || url.startsWith("/delFile") || url.startsWith("/debug/") || url.startsWith("/cache") || url.startsWith("/action") || url.startsWith("/pan/check") || url.startsWith("/api/playback") || url.startsWith("/playback");
    }

    /**
     * Guards against DNS-rebinding: a loopback request is only trusted when its Host header
     * explicitly names the loopback interface, never an attacker-controlled hostname.
     */
    private static boolean isLoopbackHost(NanoHTTPD.IHTTPSession session) {
        String host = session.getHeaders().get("host");
        if (TextUtils.isEmpty(host)) return false;
        String name = host.trim();
        int colon = name.lastIndexOf(':');
        if (colon > 0) name = name.substring(0, colon);
        if (name.startsWith("[") && name.endsWith("]")) name = name.substring(1, name.length() - 1);
        return isLocalIp(name);
    }

    private static boolean bearer(NanoHTTPD.IHTTPSession session) {
        String auth = session.getHeaders().get("authorization");
        // 与 equalsToken 一致用常量时间比较，避免时序侧信道逐字节探测 token。
        return auth != null && auth.startsWith(BEARER) && MessageDigest.isEqual(TOKEN.getBytes(StandardCharsets.UTF_8), auth.substring(BEARER.length()).getBytes(StandardCharsets.UTF_8));
    }

    private static String remoteIp(NanoHTTPD.IHTTPSession session) {
        return session.getHeaders().get("remote-addr");
    }

    // nonce → 首次出现时间。用时间戳逐出而不是整表 clear：整表清空会把窗口内已用签名放出去重放。
    private static final Map<String, Long> REPLAY_NONCES = new ConcurrentHashMap<>();
    private static final long SIGN_WINDOW_MS = 300000;

    /** 生成一次性 HMAC 请求签名，替代把 token 明文放进 URL；接收端用自身 token 验签。 */
    public static String signedQuery(String peerToken) {
        long ts = System.currentTimeMillis();
        String nonce = java.util.UUID.randomUUID().toString().replace("-", "");
        return "ts=" + ts + "&nonce=" + nonce + "&sign=" + hmac(peerToken, ts, nonce);
    }

    private static String hmac(String token, long ts, String nonce) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((ts + "\n" + nonce).getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (byte b : digest) builder.append(String.format("%02x", b));
            return builder.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 验证 HMAC 签名（时间窗 + nonce 缓存防重放）。 */
    public static boolean verifySignature(NanoHTTPD.IHTTPSession session) {
        String ts = session.getParms().get("ts");
        String nonce = session.getParms().get("nonce");
        String sign = session.getParms().get("sign");
        if (TextUtils.isEmpty(ts) || TextUtils.isEmpty(nonce) || TextUtils.isEmpty(sign)) return false;
        long time;
        try {
            time = Long.parseLong(ts);
        } catch (NumberFormatException e) {
            return false;
        }
        if (Math.abs(System.currentTimeMillis() - time) > SIGN_WINDOW_MS) return false;
        // The sender keys the signature with this device's token, so the expected digest is
        // hmac(TOKEN, ts, nonce) and must be compared against the provided sign. Comparing the
        // token itself against the digest (lengths 48 vs 64) always failed and rejected every
        // signedQuery-based sync with 401.
        if (!MessageDigest.isEqual(hmac(TOKEN, time, nonce).getBytes(), sign.getBytes())) return false;
        evictNonces();
        return REPLAY_NONCES.putIfAbsent(nonce, System.currentTimeMillis()) == null;
    }

    private static void evictNonces() {
        if (REPLAY_NONCES.size() <= 8192) return;
        long now = System.currentTimeMillis();
        REPLAY_NONCES.values().removeIf(ts -> now - ts > SIGN_WINDOW_MS);
        // 恶意灌满时过期项清完仍可能超限：收紧到半个签名窗，窗口前半段的 nonce 仍然不可重放。
        if (REPLAY_NONCES.size() > 32768) REPLAY_NONCES.values().removeIf(ts -> now - ts > SIGN_WINDOW_MS / 2);
    }

    private static String token() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        StringBuilder builder = new StringBuilder();
        for (byte b : bytes) builder.append(Integer.toString((b & 0xff) + 0x100, 16).substring(1));
        return builder.toString();
    }
}
