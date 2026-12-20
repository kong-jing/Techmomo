package com.kongjing.techmomo.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 各站点解析器共用的小工具:实体解码/去标签/清洗空白/时间格式化。
 * 实体解码复用 TechmemeListParser 里的实现(同包可见)。
 */
final class ParserUtil {

    private static final Pattern TAG = Pattern.compile("<[^>]+>");

    // ISO8601:2026-09-20T23:10:00+09:00 -> 09-20 23:10
    private static final Pattern ISO_TIME =
            Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})[T ](\\d{2}):(\\d{2})");

    private static final String[] MONTHS = {
            "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    };

    private ParserUtil() {
    }

    /** 去掉内联 HTML 标签(描述/摘要字段里常有)。 */
    static String stripTags(String raw) {
        if (raw == null) {
            return "";
        }
        return TAG.matcher(raw).replaceAll(" ");
    }

    /** 解码实体 + 去标签 + 压缩空白,一次性清洗成纯文本。 */
    static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String text = stripTags(TechmemeListParser.decodeEntities(raw));
        return text.replaceAll("\\s+", " ").trim();
    }

    /** 去掉 CDATA 包裹(feed 字段常用)。 */
    static String stripCdata(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.startsWith("<![CDATA[")) {
            text = text.substring(9);
        }
        if (text.endsWith("]]>")) {
            text = text.substring(0, text.length() - 3);
        }
        return text.trim();
    }

    /**
     * 时间显示统一成 "MM-dd HH:mm":认得 ISO8601 与 RFC822 两种,
     * 认不出返回空串(条目就不显示时间)。
     */
    static String formatTime(String raw) {
        if (raw == null) {
            return "";
        }
        String text = stripCdata(raw).trim();
        Matcher iso = ISO_TIME.matcher(text);
        if (iso.find()) {
            return iso.group(2) + "-" + iso.group(3) + " " + iso.group(4) + ":" + iso.group(5);
        }
        // RFC822:Sat, 20 Sep 2026 12:00:00 +0200
        Matcher rfc = Pattern.compile("(\\d{1,2})\\s+([A-Za-z]{3})\\s+(\\d{4})\\s+(\\d{2}):(\\d{2})")
                .matcher(text);
        if (rfc.find()) {
            int month = monthIndex(rfc.group(2));
            if (month > 0) {
                return String.format("%02d-%s %s:%s", month, rfc.group(1), rfc.group(4), rfc.group(5));
            }
        }
        return "";
    }

    private static int monthIndex(String abbrev) {
        for (int i = 0; i < MONTHS.length; i++) {
            if (MONTHS[i].equalsIgnoreCase(abbrev)) {
                return i + 1;
            }
        }
        return 0;
    }

    /** 在 block 里取 pattern 的第一捕获组,取不到返回空串。 */
    static String group(Pattern pattern, String block) {
        Matcher m = pattern.matcher(block);
        return m.find() ? m.group(1) : "";
    }

    /** 相对地址拼上站点域名。 */
    static String resolveUrl(String href, String baseUrl) {
        String url = href.trim();
        if (url.startsWith("//")) {
            return "https:" + url;
        }
        if (url.startsWith("/")) {
            return baseUrl + url;
        }
        return url;
    }

    /** 摘要截断:列表页只给一行,太长没有意义。 */
    static String clamp(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxChars) + "…";
    }
}
