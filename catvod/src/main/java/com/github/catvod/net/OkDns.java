package com.github.catvod.net;

import androidx.annotation.NonNull;

import com.github.catvod.bean.Doh;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Util;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.dnsoverhttps.DnsOverHttps;

public class OkDns implements Dns {

    public interface Listener {
        void onDohUnavailable(Doh doh, String hostname, Exception error);
    }

    private final ConcurrentHashMap<String, String> map;
    private DnsOverHttps doh;
    private Doh dohItem;
    private Listener listener;
    private volatile boolean dohReported;

    public OkDns() {
        this.map = new ConcurrentHashMap<>();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setDoh(Doh item) {
        if (item.getUrl().isEmpty()) return;
        this.dohItem = item;
        this.dohReported = false;
        this.doh = new DnsOverHttps.Builder().client(new OkHttpClient()).url(HttpUrl.get(item.getUrl())).bootstrapDnsHosts(item.getHosts()).build();
    }

    public void clear() {
        map.clear();
    }

    public void addAll(List<String> hosts) {
        map.putAll(hosts.stream().filter(Objects::nonNull).map(host -> host.split("=", 2)).filter(splits -> splits.length == 2).collect(Collectors.toMap(s -> s[0].trim(), s -> s[1].trim(), (oldHost, newHost) -> newHost)));
    }

    private String get(String hostname) {
        String target = map.get(hostname);
        if (target != null) return target;
        for (Map.Entry<String, String> entry : map.entrySet()) if (Util.containOrMatch(hostname, entry.getKey())) return entry.getValue();
        return hostname;
    }

    @NonNull
    @Override
    public List<InetAddress> lookup(@NonNull String hostname) throws UnknownHostException {
        List<InetAddress> list;
        if (doh == null) {
            list = Dns.SYSTEM.lookup(get(hostname));
        } else {
            try {
                list = doh.lookup(get(hostname));
            } catch (Exception error) {
                reportDohFailure(hostname, error);
                throw rethrow(error);
            }
            // 解析恢复后重置，下一轮故障才能再次提示；整个 DoH 不可用期间只提示一次。
            dohReported = false;
        }
        // IPv4 优先：盒子/模拟器等环境 IPv6 路由经常不可用，v6 排前会让每个连接
        // 空等完整 connect 超时（实测 30s/地址）造成播放卡顿；v4 可达时直接连上。
        return list.stream().sorted(Comparator.comparingInt(OkDns::v6Last)).collect(Collectors.toList());
    }

    // DnsOverHttps 是 Kotlin 实现，没有受检异常约束：DNS 服务器连不上时抛的是
    // SocketTimeoutException 而不是 UnknownHostException。必须原样重抛，否则 OkHttp
    // 会把连接超时当成解析失败，换掉原有的异常类型。
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException rethrow(Throwable error) throws T {
        throw (T) error;
    }

    private void reportDohFailure(String hostname, Exception error) {
        if (dohReported || listener == null || dohItem == null) return;
        dohReported = true;
        SpiderDebug.log("dns", "doh unavailable host=%s error=%s", hostname, error);
        try {
            listener.onDohUnavailable(dohItem, hostname, error);
        } catch (Exception ignored) {
        }
    }

    private static int v6Last(InetAddress address) {
        return address instanceof Inet6Address ? 1 : 0;
    }
}
