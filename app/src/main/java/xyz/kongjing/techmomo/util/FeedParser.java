package xyz.kongjing.techmomo.util;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import xyz.kongjing.techmomo.model.NewsItem;

/**
 * 通用 feed 解析器:RSS 2.0 与 Atom 两种标准格式(heise 用 Atom、golem 用 RSS,
 * 其余站点直接解析 HTML)。feed 是规范格式,标签结构稳定,正则足够。
 * 不依赖 Android,便于单独测试。
 */
public final class FeedParser implements ListParser {

    private static final Pattern RSS_ITEM =
            Pattern.compile("<item>(.*?)</item>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ATOM_ENTRY =
            Pattern.compile("<entry>(.*?)</entry>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern TAG_BODY(String tag) {
        return Pattern.compile("<" + tag + "(?:\\s[^>]*)?>(.*?)</" + tag + ">",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    private final String mSourceName;
    private final boolean mAtom;

    private FeedParser(String sourceName, boolean atom) {
        mSourceName = sourceName;
        mAtom = atom;
    }

    /** RSS 2.0 列表。 */
    public static FeedParser rss(String sourceName) {
        return new FeedParser(sourceName, false);
    }

    /** Atom 列表。 */
    public static FeedParser atom(String sourceName) {
        return new FeedParser(sourceName, true);
    }

    @Override
    public List<NewsItem> parse(String xml) {
        List<NewsItem> items = new ArrayList<NewsItem>();
        if (xml == null) {
            return items;
        }
        Pattern blockPattern = mAtom ? ATOM_ENTRY : RSS_ITEM;
        Set<String> seen = new HashSet<String>();
        Matcher m = blockPattern.matcher(xml);
        while (m.find()) {
            String block = m.group(1);
            String title = ParserUtil.clean(ParserUtil.stripCdata(
                    ParserUtil.group(TAG_BODY("title"), block)));
            String link = extractLink(block);
            if (title.length() == 0 || link.length() == 0 || !seen.add(link)) {
                continue;
            }
            String summaryRaw = mAtom
                    ? firstNonEmpty(ParserUtil.group(TAG_BODY("summary"), block),
                            ParserUtil.group(TAG_BODY("content"), block))
                    : ParserUtil.group(TAG_BODY("description"), block);
            String summary = ParserUtil.clamp(ParserUtil.clean(ParserUtil.stripCdata(summaryRaw)), 220);
            String time = ParserUtil.formatTime(mAtom
                    ? firstNonEmpty(ParserUtil.group(TAG_BODY("updated"), block),
                            ParserUtil.group(TAG_BODY("published"), block))
                    : firstNonEmpty(ParserUtil.group(TAG_BODY("pubDate"), block),
                            ParserUtil.group(TAG_BODY("dc:date"), block)));
            items.add(new NewsItem(title, link, mSourceName, time, summary));
        }
        return items;
    }

    /** RSS 的 link 是元素体,Atom 的 link 在 href 属性里(rel=alternate 优先)。 */
    private String extractLink(String block) {
        if (!mAtom) {
            return ParserUtil.clean(ParserUtil.stripCdata(
                    ParserUtil.group(TAG_BODY("link"), block)));
        }
        Matcher hrefs = Pattern.compile("<link\\b([^>]*)>", Pattern.CASE_INSENSITIVE).matcher(block);
        String fallback = "";
        while (hrefs.find()) {
            String attrs = hrefs.group(1);
            Matcher href = Pattern.compile("\\bhref\\s*=\\s*[\"']([^\"']+)[\"']",
                    Pattern.CASE_INSENSITIVE).matcher(attrs);
            if (href.find()) {
                String rel = ParserUtil.group(
                        Pattern.compile("\\brel\\s*=\\s*[\"']([^\"']+)[\"']",
                                Pattern.CASE_INSENSITIVE), attrs);
                if (rel.length() == 0 || "alternate".equalsIgnoreCase(rel)) {
                    return href.group(1).trim();
                }
                if (fallback.length() == 0) {
                    fallback = href.group(1).trim();
                }
            }
        }
        return fallback;
    }

    private static String firstNonEmpty(String a, String b) {
        return a != null && a.trim().length() > 0 ? a : b;
    }
}
