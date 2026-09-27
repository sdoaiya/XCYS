package com.fongmi.android.tv.download;

import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.offline.Downloader;
import androidx.media3.exoplayer.dash.offline.DashDownloader;
import androidx.media3.exoplayer.hls.offline.HlsDownloader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class AdaptiveDownloadTransfer {
    static final String HLS = "application/vnd.apple.mpegurl";
    static final String DASH = "application/dash+xml";
    // ponytail: bounds preflight to 1 MiB per manifest and 32 HLS playlists; raise only for real sources that exceed it.
    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final int MAX_HLS_PLAYLISTS = 32;
    private static final Pattern HLS_ATTRIBUTE = Pattern.compile("(?:^|,)\\s*%s\\s*=\\s*(?:\"([^\"]*)\"|([^,]*))", Pattern.CASE_INSENSITIVE);
    private static final Pattern HLS_URI_ATTRIBUTE = Pattern.compile("(?:^|,)\\s*URI\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);

    private AdaptiveDownloadTransfer() {
    }

    static String type(String url, String format) {
        String address = url == null ? "" : url.toLowerCase(Locale.ROOT);
        String kind = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        if (address.contains("m3u8") || address.contains("mpegurl") || kind.equals("hls") || kind.equals("m3u8") || kind.contains("mpegurl")) return HLS;
        if (address.contains(".mpd") || address.contains("type=mpd") || address.contains("format=mpd") || kind.equals("dash") || kind.equals("mpd") || kind.contains("dash+xml")) return DASH;
        return "";
    }

    static String detectType(String url, Map<String, String> headers) {
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null || !("http".equals(parsed.scheme()) || "https".equals(parsed.scheme()))) return "";
        Request.Builder request = new Request.Builder().url(parsed).tag(HttpUrl.class, parsed)
                .header("Range", "bytes=0-8191").header("Accept-Encoding", "identity");
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !DownloadTransfer.ownedHeader(entry.getKey())) request.header(entry.getKey(), entry.getValue());
        }
        try (Response response = DownloadTransfer.client().newCall(request.build()).execute()) {
            if (response.body() == null) return "";
            String mime = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
            if (mime.contains("mpegurl") || mime.contains("m3u8")) return HLS;
            if (mime.contains("dash+xml")) return DASH;
            if (!response.isSuccessful()) return "";
            byte[] prefix = readPrefix(response.body().byteStream());
            String text = new String(prefix, java.nio.charset.StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
            if (text.startsWith("\ufeff")) text = text.substring(1).trim();
            if (text.startsWith("#extm3u")) return HLS;
            if (text.contains("<mpd")) return DASH;
        } catch (IOException ignored) {
        }
        return "";
    }

    private static byte[] readPrefix(InputStream input) throws IOException {
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int remaining = 8192;
            while (remaining > 0) {
                int count = stream.read(buffer, 0, Math.min(buffer.length, remaining));
                if (count < 0) break;
                output.write(buffer, 0, count);
                remaining -= count;
            }
            return output.toByteArray();
        }
    }

    static void run(DownloadTask task, String url, Map<String, String> headers, String type,
                    DownloadTransfer.Progress progress, BooleanSupplier cancelled) throws Exception {
        checkCancelled(cancelled);
        HttpUrl origin = HttpUrl.parse(url);
        checkManifest(origin, headers, type, cancelled);
        MediaItem item = MediaItem.fromUri(url);
        var dataSource = AdaptiveDownloadCache.downloading(task.id, task.title, headers, origin);
        Downloader downloader = HLS.equals(type)
                ? new HlsDownloader.Factory(dataSource).create(item)
                : new DashDownloader.Factory(dataSource).create(item);
        AtomicBoolean finished = new AtomicBoolean();
        Thread caller = Thread.currentThread();
        Thread watcher = new Thread(() -> {
            try {
                while (!finished.get()) {
                    if (cancelled.getAsBoolean() || caller.isInterrupted()) {
                        downloader.cancel();
                        return;
                    }
                    Thread.sleep(200);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "adaptive-download-cancel");
        watcher.setDaemon(true);
        watcher.start();
        try {
            task.mime = type;
            task.state = "DOWNLOADING";
            task.downloaded = 0;
            task.total = -1;
            progress.update(task);
            downloader.download((contentLength, bytesDownloaded, percentDownloaded) -> {
                if (cancelled.getAsBoolean()) downloader.cancel();
                task.downloaded = bytesDownloaded;
                if (contentLength > 0) task.total = contentLength;
                else if (percentDownloaded > 0f && percentDownloaded < 100f) {
                    double estimate = bytesDownloaded * 100d / percentDownloaded;
                    task.total = Double.isFinite(estimate) && estimate > bytesDownloaded && estimate < Long.MAX_VALUE
                            ? Math.round(estimate) : -1;
                } else if (task.total > 0 && task.total <= bytesDownloaded) task.total = -1;
                progress.update(task);
            });
            checkCancelled(cancelled);
            if (task.downloaded <= 0) throw new DownloadTransfer.Failure("分段流下载结果为空");
        } finally {
            finished.set(true);
            watcher.interrupt();
        }
    }

    private static void checkManifest(HttpUrl parsed, Map<String, String> headers, String type, BooleanSupplier cancelled) throws IOException {
        if (parsed == null || !("http".equals(parsed.scheme()) || "https".equals(parsed.scheme())))
            throw new DownloadTransfer.Failure("自适应流只支持 HTTP/HTTPS");
        if (HLS.equals(type)) {
            inspectHls(parsed, parsed, headers, new HashSet<>(), cancelled);
            return;
        }
        checkCancelled(cancelled);
        Request.Builder request = new Request.Builder().url(parsed).tag(HttpUrl.class, parsed)
                .header("Range", "bytes=0-" + (MAX_MANIFEST_BYTES - 1)).header("Accept-Encoding", "identity");
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !DownloadTransfer.ownedHeader(entry.getKey())) request.header(entry.getKey(), entry.getValue());
        }
        try (Response response = DownloadTransfer.client().newCall(request.build()).execute()) {
            if (!response.isSuccessful() || response.body() == null)
                throw new DownloadTransfer.Failure("读取流清单失败，HTTP " + response.code());
            byte[] bytes = readManifest(response.body());
            String manifest = new String(bytes, java.nio.charset.StandardCharsets.UTF_8).trim();
            if (HLS.equals(type)) requireHls(manifest);
            else requireDash(manifest);
        }
    }

    private static void inspectHls(HttpUrl url, HttpUrl origin, Map<String, String> headers, Set<String> visited, BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        if (!visited.add(url.toString())) return;
        if (visited.size() > MAX_HLS_PLAYLISTS) throw new DownloadTransfer.Failure("HLS 播放清单数量超出限制");
        Request.Builder request = new Request.Builder().url(url).tag(HttpUrl.class, origin)
                .header("Range", "bytes=0-" + (MAX_MANIFEST_BYTES - 1)).header("Accept-Encoding", "identity");
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !DownloadTransfer.ownedHeader(entry.getKey())) request.header(entry.getKey(), entry.getValue());
        }
        String manifest;
        HttpUrl baseUrl;
        try (Response response = DownloadTransfer.client().newCall(request.build()).execute()) {
            if (!response.isSuccessful() || response.body() == null)
                throw new DownloadTransfer.Failure("读取 HLS 清单失败，HTTP " + response.code());
            manifest = new String(readManifest(response.body()), java.nio.charset.StandardCharsets.UTF_8);
            requireHls(manifest);
            baseUrl = response.request().url();
        }
        for (String reference : childPlaylists(manifest)) {
            HttpUrl child = baseUrl.resolve(reference);
            if (child != null && ("http".equals(child.scheme()) || "https".equals(child.scheme()))) inspectHls(child, origin, headers, visited, cancelled);
        }
    }

    private static Set<String> childPlaylists(String manifest) {
        Set<String> children = new HashSet<>();
        boolean nextVariant = false;
        for (String line : manifest.split("\\r?\\n")) {
            String value = line.trim();
            String tag = value.toUpperCase(Locale.ROOT);
            if (tag.startsWith("#EXT-X-STREAM-INF:")) {
                nextVariant = true;
            } else if (tag.startsWith("#EXT-X-I-FRAME-STREAM-INF:") || tag.startsWith("#EXT-X-MEDIA:")) {
                Matcher matcher = HLS_URI_ATTRIBUTE.matcher(value.substring(value.indexOf(':') + 1));
                if (matcher.find()) children.add(matcher.group(1));
            } else if (nextVariant && !value.isEmpty() && !value.startsWith("#")) {
                children.add(value);
                nextVariant = false;
            }
        }
        return children;
    }

    private static byte[] readManifest(ResponseBody body) throws IOException {
        try (InputStream input = body.byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int remaining = MAX_MANIFEST_BYTES;
            while (remaining > 0) {
                int count = input.read(buffer, 0, Math.min(buffer.length, remaining));
                if (count < 0) break;
                output.write(buffer, 0, count);
                remaining -= count;
            }
            return output.toByteArray();
        }
    }

    private static void requireHls(String manifest) throws IOException {
        String value = manifest.startsWith("\ufeff") ? manifest.substring(1).trim() : manifest;
        if (!value.startsWith("#EXTM3U")) throw new DownloadTransfer.Failure("响应不是 HLS 播放清单");
        for (String line : value.split("\\r?\\n")) {
            String tag = line.trim().toUpperCase(Locale.ROOT);
            if (!tag.startsWith("#EXT-X-KEY:") && !tag.startsWith("#EXT-X-SESSION-KEY:")) continue;
            String method = attribute(tag, "METHOD");
            String keyFormat = attribute(tag, "KEYFORMAT");
            if ("AES-128".equals(method) && (keyFormat.isEmpty() || "IDENTITY".equals(keyFormat))) continue;
            if ("NONE".equals(method)) continue;
            throw new DownloadTransfer.Failure("不支持 DRM 或非 AES-128 加密的 HLS");
        }
    }

    private static String attribute(String tag, String name) {
        Pattern pattern = Pattern.compile(HLS_ATTRIBUTE.pattern().replace("%s", name));
        Matcher matcher = pattern.matcher(tag.substring(tag.indexOf(':') + 1));
        if (!matcher.find()) return "";
        return (matcher.group(1) == null ? matcher.group(2) : matcher.group(1)).trim().toUpperCase(Locale.ROOT);
    }

    private static void requireDash(String manifest) throws IOException {
        String value = manifest.toLowerCase(Locale.ROOT);
        if (!value.contains("<mpd") && !value.contains(":mpd ") && !value.contains(":mpd>")) throw new DownloadTransfer.Failure("响应不是 DASH 清单");
        if (value.contains("<contentprotection") || value.contains(":contentprotection") || value.contains(":pssh") || value.contains("<pssh"))
            throw new DownloadTransfer.Failure("不支持 DRM 保护的 DASH");
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws java.io.InterruptedIOException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("下载已暂停");
    }
}
