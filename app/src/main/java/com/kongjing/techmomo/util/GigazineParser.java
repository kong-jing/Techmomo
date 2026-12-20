package com.kongjing.techmomo.util;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.kongjing.techmomo.model.NewsItem;

/**
 * 解析 gigazine.net 首页 HTML:每条是
 * &lt;div class="card"&gt; 内的 &lt;h2&gt;&lt;a href=... title=...&gt;&lt;span&gt;标题&lt;/span&gt;&lt;/a&gt;&lt;/h2&gt;,
 * 时间在紧随其后的 &lt;time datetime="ISO"&gt; 属性里。
 * 不依赖 Android,便于单独测试。
 */
public final class GigazineParser implements ListParser {

    private static final Pattern CARD_TITLE = Pattern.compile(
            "<h2>\\s*<a href=\"(https://gigazine\\.net/news/[^\"]+)\"[^>]*>\\s*<span>(.*?)</span>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TIME_ATTR =
            Pattern.compile("<time[^>]*datetime=\"(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2})[^\"]*\"");

    @Override
    public List<NewsItem> parse(String html) {
        List<NewsItem> items = new ArrayList<NewsItem>();
        if (html == null) {
            return items;
        }
        Set<String> seen = new HashSet<String>();
        Matcher m = CARD_TITLE.matcher(html);
        while (m.find()) {
            String url = m.group(1).trim();
            if (!seen.add(url)) {
                continue;
            }
            String title = ParserUtil.clean(m.group(2));
            if (title.length() == 0) {
                continue;
            }
            // 时间在标题之后同卡片的 time 标签里,向后探测一小段
            String after = html.substring(m.end(), Math.min(html.length(), m.end() + 600));
            items.add(new NewsItem(title, url, "Gigazine",
                    ParserUtil.formatTime(ParserUtil.group(TIME_ATTR, after)), ""));
        }
        return items;
    }
}
