package com.kongjing.techmomo.util;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.kongjing.techmomo.model.NewsItem;

/**
 * 解析 xataka.com 首页 HTML:每条是 &lt;article&gt; 块内的
 * h2.poster-title &gt; a(链接与标题),摘要在 div.poster-summary &gt; p。
 * 首页卡片不带发布时间,留空。
 * 不依赖 Android,便于单独测试。
 */
public final class XatakaParser implements ListParser {

    private static final String BASE_URL = "https://www.xataka.com";

    private static final Pattern ARTICLE_BLOCK =
            Pattern.compile("<article\\b.*?</article>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TITLE_LINK = Pattern.compile(
            "<h[1-6][^>]*class=\"[^\"]*title[^\"]*\"[^>]*>\\s*<a href=\"([^\"]+)\"[^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SUMMARY = Pattern.compile(
            "<div[^>]*class=\"[^\"]*(?:poster-summary|abstract-excerpt)[^\"]*\"[^>]*>\\s*<p>(.*?)</p>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    @Override
    public List<NewsItem> parse(String html) {
        List<NewsItem> items = new ArrayList<NewsItem>();
        if (html == null) {
            return items;
        }
        Set<String> seen = new HashSet<String>();
        Matcher block = ARTICLE_BLOCK.matcher(html);
        while (block.find()) {
            Matcher t = TITLE_LINK.matcher(block.group());
            if (!t.find()) {
                continue;
            }
            String url = ParserUtil.resolveUrl(t.group(1), BASE_URL);
            if (!seen.add(url)) {
                continue;
            }
            String title = ParserUtil.clean(t.group(2));
            if (title.length() == 0) {
                continue;
            }
            String summary = ParserUtil.clamp(ParserUtil.clean(ParserUtil.group(SUMMARY, block.group())), 220);
            items.add(new NewsItem(title, url, "Xataka", "", summary));
        }
        return items;
    }
}
