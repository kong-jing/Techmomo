package com.kongjing.techmomo.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.kongjing.techmomo.model.NewsItem;

/**
 * 解析 techmeme.com/m 列表页 HTML,提取每条新闻的标题、链接、来源和时间。
 * 页面结构:每条新闻是 &lt;a class="item" href=...&gt;,内部有
 * &lt;span class="recent/cite/title/summary"&gt;;广告是带 sp_post_label 的,直接过滤。
 * 不依赖 Android,便于单独测试。
 */
public final class TechmemeListParser {

    private static final String BASE_URL = "https://www.techmeme.com";

    /** 供新闻源注册表使用的实例入口。 */
    public static final ListParser INSTANCE = new ListParser() {
        @Override
        public List<NewsItem> parse(String content) {
            return TechmemeListParser.parse(content);
        }
    };

    // 匹配 <a ...>,属性整体捕获后再单独取 class 和 href,顺序无关
    private static final Pattern A_TAG = Pattern.compile("<a\\b([^>]*)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR_HREF = Pattern.compile("\\bhref\\s*=\\s*[\"']([^\"']*)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR_CLASS = Pattern.compile("\\bclass\\s*=\\s*[\"']([^\"']*)[\"']",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SPAN_TITLE = spanPattern("title");
    private static final Pattern SPAN_CITE = spanPattern("cite");
    private static final Pattern SPAN_SUMMARY = spanPattern("summary");
    private static final Pattern SPAN_RECENT = spanPattern("recent");
    private static final Pattern SPAN_SPONSOR = spanPattern("sp_post_label");

    private TechmemeListParser() {
    }

    public static List<NewsItem> parse(String html) {
        List<NewsItem> items = new ArrayList<NewsItem>();
        if (html == null) {
            return items;
        }
        Matcher m = A_TAG.matcher(html);
        while (m.find()) {
            String attrs = m.group(1);
            String clazz = attrValue(ATTR_CLASS, attrs);
            if (clazz == null || !hasWord(clazz, "item")) {
                continue;
            }
            String href = attrValue(ATTR_HREF, attrs);
            if (href == null || href.length() == 0) {
                continue;
            }
            int end = html.indexOf("</a>", m.end());
            if (end < 0) {
                break;
            }
            String block = html.substring(m.end(), end);
            if (SPAN_SPONSOR.matcher(block).find()) {
                continue; // 赞助帖,跳过
            }
            String title = cleanText(findSpan(block, SPAN_TITLE));
            if (title.length() == 0) {
                continue;
            }
            String cite = cleanText(findSpan(block, SPAN_CITE));
            if (cite.endsWith(":")) {
                cite = cite.substring(0, cite.length() - 1);
            }
            items.add(new NewsItem(normalizeTypo(title), resolveUrl(href), cite,
                    localizeTime(cleanText(findSpan(block, SPAN_RECENT))),
                    normalizeTypo(cleanText(findSpan(block, SPAN_SUMMARY)))));
        }
        return items;
    }

    private static Pattern spanPattern(String className) {
        return Pattern.compile("<span\\s+class\\s*=\\s*[\"']" + className
                + "[\"'][^>]*>(.*?)</span>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    private static String findSpan(String block, Pattern pattern) {
        Matcher m = pattern.matcher(block);
        return m.find() ? m.group(1) : "";
    }

    private static String attrValue(Pattern pattern, String attrs) {
        Matcher m = pattern.matcher(attrs);
        return m.find() ? m.group(1) : null;
    }

    private static boolean hasWord(String value, String word) {
        for (String part : value.split("\\s+")) {
            if (word.equals(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 相对地址拼上域名,协议相对地址补 https。
     */
    private static String resolveUrl(String href) {
        String url = href.trim();
        if (url.startsWith("//")) {
            return "https:" + url;
        }
        if (url.startsWith("/")) {
            return BASE_URL + url;
        }
        return url;
    }

    /**
     * 解码 HTML 实体,压缩连续空白为单个空格。
     */
    private static String cleanText(String raw) {
        if (raw == null) {
            return "";
        }
        String decoded = decodeEntities(raw);
        return decoded.replaceAll("\\s+", " ").trim();
    }

    /**
     * 英文原文排版规范:弯引号/破折号/省略号换成直型,避免思源宋体里
     * 全角弯引号带来的字距空洞(如 "Nvidia' s")。供包内解析器复用。
     */
    public static String normalizeTypo(String text) {
        if (text == null || text.length() == 0) {
            return text;
        }
        return text.replace('\u2018', '\'')
                .replace('\u2019', '\'')
                .replace('\u201C', '"')
                .replace('\u201D', '"')
                .replace("\u2026", "...")
                .replace(" \u2014 ", " - ")  // 先吃掉两侧空格,避免出现双空格
                .replace('\u2014', '-')
                .replace('\u2013', '-')
                .replace('\u00A0', ' ');
    }

    /**
     * 相对时间中文化:"30 minutes ago" → "30分钟前"。无法识别时原样返回。
     */
    private static String localizeTime(String time) {
        if (time == null || time.length() == 0) {
            return time;
        }
        String lower = time.toLowerCase();
        if (lower.matches(".*\\bjust (in|now)\\b.*") || lower.contains("moments ago")) {
            return "刚刚";
        }
        Matcher m = Pattern.compile("(\\d+)\\s+minutes? ago").matcher(lower);
        if (m.find()) {
            return m.group(1) + "分钟前";
        }
        m = Pattern.compile("(\\d+)\\s+hours? ago").matcher(lower);
        if (m.find()) {
            return m.group(1) + "小时前";
        }
        m = Pattern.compile("(\\d+)\\s+days? ago").matcher(lower);
        if (m.find()) {
            return m.group(1) + "天前";
        }
        if (lower.contains("an hour ago") || lower.contains("1 hour ago")) {
            return "1小时前";
        }
        if (lower.contains("a minute ago")) {
            return "1分钟前";
        }
        if (lower.contains("yesterday")) {
            return "昨天";
        }
        return time;
    }

    /**
     * 解码 HTML 实体,供包内其他解析器(如文章正文提取)复用。
     */
    static String decodeEntities(String text) {
        if (text.indexOf('&') < 0) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (c != '&') {
                sb.append(c);
                i++;
                continue;
            }
            int semi = text.indexOf(';', i + 1);
            int limit = Math.min(i + 12, n);
            if (semi < 0 || semi > limit) {
                sb.append(c);
                i++;
                continue;
            }
            String name = text.substring(i + 1, semi);
            String mapped = namedEntity(name);
            if (mapped != null) {
                sb.append(mapped);
                i = semi + 1;
                continue;
            }
            if (name.length() > 1 && name.charAt(0) == '#') {
                try {
                    int code = name.charAt(1) == 'x' || name.charAt(1) == 'X'
                            ? Integer.parseInt(name.substring(2), 16)
                            : Integer.parseInt(name.substring(1));
                    if (code > 0 && code < 0xFFFD) {
                        sb.append((char) code);
                        i = semi + 1;
                        continue;
                    }
                } catch (NumberFormatException ignored) {
                    // 非法数字实体,按原样输出
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    private static String namedEntity(String name) {
        if ("amp".equals(name)) {
            return "&";
        }
        if ("lt".equals(name)) {
            return "<";
        }
        if ("gt".equals(name)) {
            return ">";
        }
        if ("quot".equals(name)) {
            return "\"";
        }
        if ("apos".equals(name)) {
            return "'";
        }
        if ("nbsp".equals(name)) {
            return " ";
        }
        if ("mdash".equals(name)) {
            return "—";
        }
        if ("ndash".equals(name)) {
            return "–";
        }
        if ("hellip".equals(name)) {
            return "…";
        }
        if ("rsquo".equals(name)) {
            return "’";
        }
        if ("lsquo".equals(name)) {
            return "‘";
        }
        if ("rdquo".equals(name)) {
            return "”";
        }
        if ("ldquo".equals(name)) {
            return "“";
        }
        if ("middot".equals(name)) {
            return "·";
        }
        if ("copy".equals(name)) {
            return "©";
        }
        if ("reg".equals(name)) {
            return "®";
        }
        if ("trade".equals(name)) {
            return "™";
        }
        return null;
    }
}
