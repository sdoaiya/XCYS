package com.fongmi.android.tv.server.process;

import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.SpiderDebug;

import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;
import fi.iki.elonen.NanoHTTPD.Response.Status;

public class Proxy implements Process {

    @Override
    public boolean isRequest(IHTTPSession session, String url) {
        return url.startsWith("/proxy");
    }

    private static final String[] SENSITIVE_HEADERS = {"authorization", "cookie", "x-fongmi-token", "token", "set-cookie"};

    private static boolean isSensitive(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase();
        for (String s : SENSITIVE_HEADERS) if (lower.contains(s)) return true;
        return false;
    }

    @Override
    public Response doResponse(IHTTPSession session, String url, Map<String, String> files) {
        try {
            Response forwarded = forwardLoopback(session);
            if (forwarded != null) return forwarded;
            Map<String, String> params = session.getParms();
            for (Map.Entry<String, String> entry : session.getHeaders().entrySet()) {
                if (!isSensitive(entry.getKey())) params.put(entry.getKey(), entry.getValue());
            }
            params.putAll(files);
            SpiderDebug.log("proxy", "request uri=%s method=%s do=%s keys=%s", url, session.getMethod(), params.get("do"), params.keySet());
            // spider.proxy 可能耗时无界（jar/JS 卡死），而 NanoHTTPD 每连接占一线程会无限堆积；统一限时兜底。
            Object[] rs = Task.call(() -> BaseLoader.get().proxy(params), 15, TimeUnit.SECONDS);
            if (rs == null) {
                SpiderDebug.log("proxy", "response null do=%s uri=%s", params.get("do"), url);
                return Nano.error("Proxy response is null");
            }
            if (rs[0] instanceof Response) {
                SpiderDebug.log("proxy", "response object do=%s type=%s", params.get("do"), rs[0].getClass().getName());
                return (Response) rs[0];
            }
            SpiderDebug.log("proxy", "response do=%s status=%s mime=%s body=%s headerKeys=%s", params.get("do"), rs.length > 0 ? rs[0] : null, rs.length > 1 ? rs[1] : null, rs.length > 2 && rs[2] != null ? rs[2].getClass().getName() : null, rs.length > 3 && rs[3] instanceof Map ? ((Map<String, String>) rs[3]).keySet() : null);
            Response response = NanoHTTPD.newChunkedResponse(Status.lookup((Integer) rs[0]), (String) rs[1], (InputStream) rs[2]);
            if (rs.length > 3 && rs[3] != null) for (Map.Entry<String, String> entry : ((Map<String, String>) rs[3]).entrySet()) response.addHeader(entry.getKey(), entry.getValue());
            return response;
        } catch (Throwable e) {
            SpiderDebug.log("proxy", e);
            return Nano.error(e.getMessage());
        }
    }

    /**
     * Spiders hand out danmaku urls as proxy://<url> and rely on the shell to fetch them
     * (UrlUtil.convert turns that into /proxy?<url>). Forward the loopback target as-is;
     * anything non-loopback stays with the jar do= routing below.
     */
    private Response forwardLoopback(IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            if (query == null) return null;
            if (!query.startsWith("http://") && !query.startsWith("https://")) return null;
            String host = okhttp3.HttpUrl.parse(query) == null ? "" : okhttp3.HttpUrl.parse(query).host();
            if (!"127.0.0.1".equals(host) && !"localhost".equalsIgnoreCase(host) && !"::1".equals(host)) return null;
            okhttp3.Response response = com.github.catvod.net.OkHttp.newCall(query).execute();
            Response result = NanoHTTPD.newChunkedResponse(Status.lookup(response.code()), response.header("Content-Type", "application/octet-stream"), response.body().byteStream());
            result.addHeader("Access-Control-Allow-Origin", "*");
            return result;
        } catch (Throwable e) {
            SpiderDebug.log("proxy", e);
            return null;
        }
    }
}
