package com.fongmi.android.tv.web;

import android.net.Uri;
import android.text.TextUtils;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.google.common.net.HttpHeaders;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.Cache;
import okhttp3.CacheControl;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class WebHomeRawAdapter {

    private static final long CACHE_BYTES = 128L * 1024L * 1024L;
    private static final long MAX_TEXT_BYTES = 10L * 1024L * 1024L;
    private static final long RELOAD_WINDOW_MS = TimeUnit.SECONDS.toMillis(15);

    private static volatile OkHttpClient client;

    private final Map<String, String> siteHeaders;
    private final GitRawUrlResolver.RawUrl home;
    private volatile long noCacheUntil;

    private WebHomeRawAdapter(GitRawUrlResolver.RawUrl home, Map<String, String> siteHeaders) {
        this.home = home;
        this.siteHeaders = siteHeaders == null ? new HashMap<>() : new HashMap<>(siteHeaders);
    }

    public static WebHomeRawAdapter create(String homePage, Map<String, String> siteHeaders) {
        GitRawUrlResolver.RawUrl home = GitRawUrlResolver.resolve(homePage);
        if (home == null) return null;
        SpiderDebug.log("webhome-raw", "enabled scope=%s url=%s upstream=%s", home.scope, home.original, home.upstream);
        return new WebHomeRawAdapter(home, siteHeaders);
    }

    public WebResourceResponse intercept(WebResourceRequest request) {
        if (request == null || request.getUrl() == null) return null;
        String method = request.getMethod();
        if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) return null;
        GitRawUrlResolver.RawUrl target = GitRawUrlResolver.resolve(request.getUrl().toString());
        if (target == null || !home.sameScope(target)) return null;
        long now = System.currentTimeMillis();
        boolean explicitReload = hasInternalReload(request.getUrl());
        if (request.isForMainFrame()) noCacheUntil = explicitReload ? now + RELOAD_WINDOW_MS : 0;
        boolean noCache = explicitReload || now < noCacheUntil;
        return fetch(request, target, noCache);
    }

    private WebResourceResponse fetch(WebResourceRequest webRequest, GitRawUrlResolver.RawUrl target, boolean noCache) {
        Response response = null;
        try {
            Request request = buildRequest(webRequest, target, noCache);
            long start = System.currentTimeMillis();
            SpiderDebug.log("webhome-raw", "%s %s upstream=%s noCache=%s", request.method(), webRequest.getUrl(), target.upstream, noCache);
            response = client().newCall(request).execute();
            CookieBridge.set(target.upstream, response.headers());
            WebResourceResponse result = toWebResponse(webRequest, target, response);
            SpiderDebug.log("webhome-raw", "%s -> %s in %sms cache=%s", target.upstream, response.code(), System.currentTimeMillis() - start, response.cacheResponse() != null);
            return result;
        } catch (Throwable e) {
            if (response != null) response.close();
            SpiderDebug.log("webhome-raw", e);
            return error("Raw XCTV load failed: " + e.getMessage());
        }
    }

    private Request buildRequest(WebResourceRequest webRequest, GitRawUrlResolver.RawUrl target, boolean noCache) {
        Map<String, String> headers = buildHeaders(webRequest.getRequestHeaders());
        Request.Builder builder = new Request.Builder().url(target.upstream).headers(HeaderPolicy.of(headers));
        HttpUrl url = HttpUrl.parse(target.upstream);
        if (url != null) CookieBridge.apply(url, builder, true, HeaderPolicy.hasCookie(headers));
        if (noCache) {
            builder.cacheControl(CacheControl.FORCE_NETWORK);
            builder.header(HttpHeaders.CACHE_CONTROL, "no-cache");
            builder.header(HttpHeaders.PRAGMA, "no-cache");
        }
        if ("HEAD".equalsIgnoreCase(webRequest.getMethod())) builder.head();
        else builder.get();
        return builder.build();
    }

    private Map<String, String> buildHeaders(Map<String, String> requestHeaders) {
        Map<String, String> headers = new HashMap<>();
        if (requestHeaders != null) {
            for (Map.Entry<String, String> entry : requestHeaders.entrySet()) {
                if (copyRequestHeader(entry.getKey(), entry.getValue())) headers.put(entry.getKey(), entry.getValue());
            }
        }
        for (Map.Entry<String, String> entry : siteHeaders.entrySet()) {
            if (copyRequestHeader(entry.getKey(), entry.getValue())) headers.put(entry.getKey(), entry.getValue());
        }
        return HeaderPolicy.withDefaultUa(headers);
    }

    private boolean copyRequestHeader(String name, String value) {
        if (TextUtils.isEmpty(name) || value == null) return false;
        return !"Host".equalsIgnoreCase(name)
                && !"Connection".equalsIgnoreCase(name)
                && !"Content-Length".equalsIgnoreCase(name)
                && !"Content-Encoding".equalsIgnoreCase(name)
                && !"Accept-Encoding".equalsIgnoreCase(name)
                && !"If-None-Match".equalsIgnoreCase(name)
                && !"If-Modified-Since".equalsIgnoreCase(name);
    }

    private WebResourceResponse toWebResponse(WebResourceRequest request, GitRawUrlResolver.RawUrl target, Response response) {
        ResponseBody body = response.body();
        ContentType contentType = getContentType(target, body, request.isForMainFrame());
        if (body != null && contentType.text && body.contentLength() > MAX_TEXT_BYTES) {
            closeQuietly(response);
            return error(413, "Payload Too Large", "Raw XCTV text resource is too large");
        }
        int rawCode = response.code();
        int code = statusCode(rawCode);
        String reason = reasonPhrase(code, rawCode == code ? response.message() : "");
        Map<String, String> headers = responseHeaders(response, contentType);
        InputStream stream = body == null ? emptyStream() : body.byteStream();
        return new WebResourceResponse(contentType.mime, contentType.encoding, code, reason, headers, stream);
    }

    private ContentType getContentType(GitRawUrlResolver.RawUrl target, ResponseBody body, boolean mainFrame) {
        ContentType type = byExtension(target.path, mainFrame);
        if (type != null) return type;
        MediaType mediaType = body == null ? null : body.contentType();
        if (mediaType == null) return mainFrame ? ContentType.html() : ContentType.binary("application/octet-stream");
        String mime = (mediaType.type() + "/" + mediaType.subtype()).toLowerCase(Locale.ROOT);
        String encoding = mediaType.charset() == null ? null : mediaType.charset().name();
        if (mainFrame && ("text/plain".equals(mime) || "application/octet-stream".equals(mime))) return ContentType.html();
        return new ContentType(mime, encoding, isTextMime(mime));
    }

    private ContentType byExtension(String path, boolean mainFrame) {
        String lower = path == null ? "" : path.toLowerCase(Locale.ROOT);
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        if (mainFrame || lower.endsWith(".html") || lower.endsWith(".htm")) return ContentType.html();
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return ContentType.text("application/javascript");
        if (lower.endsWith(".css")) return ContentType.text("text/css");
        if (lower.endsWith(".json") || lower.endsWith(".map")) return ContentType.text("application/json");
        if (lower.endsWith(".xml")) return ContentType.text("application/xml");
        if (lower.endsWith(".txt") || lower.endsWith(".md")) return ContentType.text("text/plain");
        if (lower.endsWith(".svg")) return ContentType.text("image/svg+xml");
        if (lower.endsWith(".wasm")) return ContentType.binary("application/wasm");
        if (lower.endsWith(".png")) return ContentType.binary("image/png");
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return ContentType.binary("image/jpeg");
        if (lower.endsWith(".gif")) return ContentType.binary("image/gif");
        if (lower.endsWith(".webp")) return ContentType.binary("image/webp");
        if (lower.endsWith(".avif")) return ContentType.binary("image/avif");
        if (lower.endsWith(".ico")) return ContentType.binary("image/x-icon");
        if (lower.endsWith(".woff")) return ContentType.binary("font/woff");
        if (lower.endsWith(".woff2")) return ContentType.binary("font/woff2");
        if (lower.endsWith(".ttf")) return ContentType.binary("font/ttf");
        if (lower.endsWith(".otf")) return ContentType.binary("font/otf");
        if (lower.endsWith(".eot")) return ContentType.binary("application/vnd.ms-fontobject");
        return null;
    }

    private boolean isTextMime(String mime) {
        return mime.startsWith("text/")
                || "application/javascript".equals(mime)
                || "application/json".equals(mime)
                || "application/xml".equals(mime)
                || "image/svg+xml".equals(mime);
    }

    private Map<String, String> responseHeaders(Response response, ContentType contentType) {
        Map<String, String> headers = new HashMap<>();
        for (String name : response.headers().names()) {
            if (!copyResponseHeader(name)) continue;
            List<String> values = response.headers(name);
            if (!values.isEmpty()) headers.put(name, TextUtils.join(", ", values));
        }
        headers.put(HttpHeaders.CONTENT_TYPE, contentType.header());
        return headers;
    }

    private boolean copyResponseHeader(String name) {
        return !"Connection".equalsIgnoreCase(name)
                && !"Transfer-Encoding".equalsIgnoreCase(name)
                && !"Keep-Alive".equalsIgnoreCase(name)
                && !"Content-Length".equalsIgnoreCase(name)
                && !"Content-Encoding".equalsIgnoreCase(name)
                && !"Content-Type".equalsIgnoreCase(name)
                && !"Content-Disposition".equalsIgnoreCase(name)
                && !"Set-Cookie".equalsIgnoreCase(name)
                && !"Set-Cookie2".equalsIgnoreCase(name)
                && !"Content-Security-Policy".equalsIgnoreCase(name)
                && !"Content-Security-Policy-Report-Only".equalsIgnoreCase(name)
                && !"X-Content-Type-Options".equalsIgnoreCase(name)
                && !"X-Frame-Options".equalsIgnoreCase(name)
                && !"Cross-Origin-Embedder-Policy".equalsIgnoreCase(name)
                && !"Cross-Origin-Opener-Policy".equalsIgnoreCase(name)
                && !"Cross-Origin-Resource-Policy".equalsIgnoreCase(name);
    }

    private int statusCode(int code) {
        if (code < 100 || code > 599) return 502;
        return code >= 300 && code < 400 ? 200 : code;
    }

    private String reasonPhrase(int code, String message) {
        if (!TextUtils.isEmpty(message)) return message;
        return switch (code) {
            case 200 -> "OK";
            case 206 -> "Partial Content";
            case 400 -> "Bad Request";
            case 404 -> "Not Found";
            case 413 -> "Payload Too Large";
            case 502 -> "Bad Gateway";
            default -> code >= 500 ? "Server Error" : "HTTP " + code;
        };
    }

    private WebResourceResponse error(String message) {
        return error(502, "Bad Gateway", message);
    }

    private WebResourceResponse error(int code, String reason, String message) {
        Map<String, String> headers = new HashMap<>();
        headers.put(HttpHeaders.CACHE_CONTROL, "no-store");
        byte[] bytes = (message == null ? "" : message).getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse("text/plain", "utf-8", code, reason, headers, new ByteArrayInputStream(bytes));
    }

    private static OkHttpClient client() {
        if (client != null) return client;
        synchronized (WebHomeRawAdapter.class) {
            if (client != null) return client;
            OkHttpClient.Builder builder = OkHttp.client().newBuilder();
            try {
                File dir = Path.cache("webhome_raw");
                if (dir.exists() || dir.mkdirs()) builder.cache(new Cache(dir, CACHE_BYTES));
            } catch (Throwable e) {
                SpiderDebug.log("webhome-raw", "cache init failed error=%s", e.getMessage());
            }
            return client = builder.build();
        }
    }

    private static boolean hasInternalReload(Uri uri) {
        try {
            return !TextUtils.isEmpty(uri.getQueryParameter("_fm_reload"));
        } catch (Throwable e) {
            return uri.toString().contains("_fm_reload=");
        }
    }

    private static InputStream emptyStream() {
        return new ByteArrayInputStream(new byte[0]);
    }

    private static void closeQuietly(Response response) {
        try {
            response.close();
        } catch (Throwable ignored) {
        }
    }

    private static class ContentType {
        final String mime;
        final String encoding;
        final boolean text;

        ContentType(String mime, String encoding, boolean text) {
            this.mime = mime;
            this.encoding = encoding;
            this.text = text;
        }

        static ContentType html() {
            return text("text/html");
        }

        static ContentType text(String mime) {
            return new ContentType(mime, "utf-8", true);
        }

        static ContentType binary(String mime) {
            return new ContentType(mime, null, false);
        }

        String header() {
            return TextUtils.isEmpty(encoding) ? mime : mime + "; charset=" + encoding;
        }
    }
}
