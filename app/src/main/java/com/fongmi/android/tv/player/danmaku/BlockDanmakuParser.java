package com.fongmi.android.tv.player.danmaku;

import androidx.media3.ui.danmaku.Danmaku;
import androidx.media3.ui.danmaku.parser.Parser;

import com.fongmi.android.tv.utils.DanmakuBlockStore;

import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.List;

/**
 * 屏蔽词过滤 Parser：委托 JSON 解析（第三方弹幕 API），解析结果按 DanmakuBlockStore 过滤。
 * 注意：XML 内置解析器在 media3 依赖内部注册，XML 弹幕不经过本类，屏蔽词对其不生效。
 */
public final class BlockDanmakuParser implements Parser {

    private final JsonDanmakuParser delegate;

    public BlockDanmakuParser() {
        this.delegate = new JsonDanmakuParser();
    }

    @Override
    public boolean sniff(InputStream is, int sniffLength) throws IOException {
        return delegate.sniff(is, sniffLength);
    }

    @Override
    public List<Danmaku> parse(InputStream is) throws IOException {
        List<Danmaku> items = delegate.parse(is);
        if (items != null) {
            Iterator<Danmaku> iterator = items.iterator();
            while (iterator.hasNext()) if (DanmakuBlockStore.blocked(iterator.next().text)) iterator.remove();
        }
        return items;
    }
}
