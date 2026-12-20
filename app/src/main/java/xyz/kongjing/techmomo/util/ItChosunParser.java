package xyz.kongjing.techmomo.util;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import xyz.kongjing.techmomo.model.NewsItem;

/**
 * 解析 it.chosun.com 首页 HTML:每条是
 * &lt;a href="/news/articleView.html?idxno=..."&gt;,内部 strong 是标题、em.auto-sums 是摘要。
 * 不依赖 Android,便于单独测试。
 */
public final class ItChosunParser implements ListParser {

    private static final String BASE_URL = "https://it.chosun.com";

    private static final Pattern ITEM_LINK = Pattern.compile(
            "<a href=\"(/news/articleView\\.html\\?idxno=\\d+)\"[^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern STRONG =
            Pattern.compile("<strong[^>]*>(.*?)</strong>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SUMS = Pattern.compile(
            "<em[^>]*class=\"[^\"]*auto-sums[^\"]*\"[^>]*>(.*?)</em>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    @Override
    public List<NewsItem> parse(String html) {
        List<NewsItem> items = new ArrayList<NewsItem>();
        if (html == null) {
            return items;
        }
        Set<String> seen = new HashSet<String>();
        Matcher m = ITEM_LINK.matcher(html);
        while (m.find()) {
            String url = ParserUtil.resolveUrl(m.group(1), BASE_URL);
            if (!seen.add(url)) {
                continue;
            }
            String title = ParserUtil.clean(ParserUtil.group(STRONG, m.group(2)));
            if (title.length() == 0) {
                continue;
            }
            String summary = ParserUtil.clamp(ParserUtil.clean(ParserUtil.group(SUMS, m.group(2))), 220);
            items.add(new NewsItem(title, url, "IT Chosun", "", summary));
        }
        return items;
    }
}
