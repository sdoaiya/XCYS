package com.fongmi.android.tv.repair;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class EasyInterfaceSourceTest {

    @Test
    public void parsesCopyableItems() {
        String html = "<div class=\"item\"><div class=\"inner copyable\" data-copy=\"https://9877.kstore.space/sun.json\"><span>潇洒</span></div></div>"
                + "<div class=\"item\"><div class=\"bg\"></div><div class=\"inner copyable\" data-copy=\"http://www.y456y.com\"><span><b>摸鱼儿</b></span></div></div>";
        List<EasyInterfaceSource.Entry> items = EasyInterfaceSource.parse(html);
        assertEquals(2, items.size());
        assertEquals("潇洒", items.get(0).getName());
        assertEquals("https://9877.kstore.space/sun.json", items.get(0).getUrl());
        assertEquals("摸鱼儿", items.get(1).getName());
        assertEquals("http://www.y456y.com", items.get(1).getUrl());
    }

    @Test
    public void dropsDuplicatesAndEmpty() {
        String html = "<div data-copy=\"https://a.example/cfg.json\"><span>A</span></div>"
                + "<div data-copy=\"https://a.example/cfg.json\"><span>A again</span></div>"
                + "<div data-copy=\"\"><span>Empty</span></div>";
        List<EasyInterfaceSource.Entry> items = EasyInterfaceSource.parse(html);
        assertEquals(1, items.size());
        assertTrue(items.get(0).getName().startsWith("A"));
    }

    @Test
    public void unescapesHtmlEntities() {
        String html = "<div data-copy=\"https://a.example/cfg.json?x=1&amp;y=2\"><span>Tom&amp;Jerry</span></div>";
        List<EasyInterfaceSource.Entry> items = EasyInterfaceSource.parse(html);
        assertEquals(1, items.size());
        assertEquals("https://a.example/cfg.json?x=1&y=2", items.get(0).getUrl());
        assertEquals("Tom&Jerry", items.get(0).getName());
    }
}