package com.kongjing.techmomo.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从新闻文章页 HTML 里提取标题和正文段落(启发式,无第三方库)。
 * 做法:去掉 script/style/导航等噪声标签后,按文档顺序收集 p/h1/h2/h3 的文本,
 * 再按长度和常见样板文案过滤。提取质量取决于源页面,失败时调用方展示原文链接即可。
 * 不依赖 Android,便于单独测试。
 */
public final class ArticleTextExtractor {

    /** 一篇文章的结果:标题 + 按顺序排列的段落。 */
    public static class ArticlePage {
        public final String title;
        public final List<String> paragraphs;

        ArticlePage(String title, List<String> paragraphs) {
            this.title = title;
            this.paragraphs = paragraphs;
        }
    }

    private static final int MAX_PARAGRAPHS = 300;
    private static final int MAX_PARA_CHARS = 8000;

    private static final Pattern COMMENTS = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern SCRIPT_BLOCK = Pattern.compile(
            "<(script|style|noscript|svg|iframe|form|select|textarea|button)\\b[^>]*>.*?</\\1>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern NOISE_CONTAINER = Pattern.compile(
            "<(header|footer|nav|aside)\\b[^>]*>.*?</\\1\\s*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern OG_TITLE = Pattern.compile(
            "<meta[^>]*property\\s*=\\s*[\"']og:title[\"'][^>]*content\\s*=\\s*[\"']([^\"']*)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE_TAG = Pattern.compile(
            "<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    // 按文档顺序收集段落级标签的文本;p 是正文,h1-h3 是标题/小节
    private static final Pattern PARAGRAPH = Pattern.compile(
            "<(p|h1|h2|h3)\\b[^>]*>(.*?)</\\1\\s*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    // 常见样板文案,命中即丢弃
    private static final String[] BOILERPLATE = {
            "cookie", "all rights reserved", "©", "copyright ", "sign in", "sign up",
            "subscribe", "newsletter", "privacy policy", "terms of service",
            "advertisement", "log in", "accept all"
    };

    private ArticleTextExtractor() {
    }

    public static ArticlePage extract(String html) {
        String cleaned = COMMENTS.matcher(html).replaceAll(" ");
        cleaned = SCRIPT_BLOCK.matcher(cleaned).replaceAll(" ");
        cleaned = NOISE_CONTAINER.matcher(cleaned).replaceAll(" ");

        String title = extractTitle(html, cleaned);
        List<String> paragraphs = collect(cleaned, 40);
        if (countLongText(paragraphs) < 3) {
            paragraphs = collect(cleaned, 20);
        }
        if (countLongText(paragraphs) < 2) {
            paragraphs = collect(cleaned, 10);
        }
        return new ArticlePage(title, paragraphs);
    }

    private static String extractTitle(String originalHtml, String cleaned) {
        Matcher m = OG_TITLE.matcher(originalHtml);
        if (m.find()) {
            String t = clean(m.group(1));
            if (t.length() > 0) {
                return t;
            }
        }
        m = TITLE_TAG.matcher(cleaned);
        if (m.find()) {
            String t = clean(m.group(1));
            if (t.length() > 0) {
                return t;
            }
        }
        return "";
    }

    private static List<String> collect(String cleaned, int minTextChars) {
        List<String> result = new ArrayList<String>();
        Matcher m = PARAGRAPH.matcher(cleaned);
        while (m.find() && result.size() < MAX_PARAGRAPHS) {
            boolean isHeading = m.group(1).charAt(0) == 'h';
            String text = clean(m.group(2));
            if (text.length() == 0 || text.length() > MAX_PARA_CHARS) {
                continue;
            }
            if (isHeading) {
                if (text.length() >= 8) {
                    result.add(text);
                }
                continue;
            }
            if (text.length() < minTextChars || isBoilerplate(text)) {
                continue;
            }
            result.add(text);
        }
        return result;
    }

    private static int countLongText(List<String> paragraphs) {
        int count = 0;
        for (String p : paragraphs) {
            if (p.length() >= 40) {
                count++;
            }
        }
        return count;
    }

    private static boolean isBoilerplate(String text) {
        String lower = text.toLowerCase();
        for (int i = 0; i < BOILERPLATE.length; i++) {
            if (lower.contains(BOILERPLATE[i])) {
                return true;
            }
        }
        return false;
    }

    /**
     * 去掉段内标签、解码实体、压缩空白。
     */
    private static String clean(String rawHtml) {
        String noTags = rawHtml.replaceAll("<[^>]+>", " ");
        return TechmemeListParser.normalizeTypo(
                TechmemeListParser.decodeEntities(noTags).replaceAll("\\s+", " ").trim());
    }
}
