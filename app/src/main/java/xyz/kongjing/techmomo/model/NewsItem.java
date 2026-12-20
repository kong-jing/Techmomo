package xyz.kongjing.techmomo.model;

/**
 * Techmeme 列表里的一条新闻。
 */
public class NewsItem {

    public final String title;    // 标题(原文英文)
    public final String url;      // 文章完整地址
    public final String source;   // 来源,如 "Bloomberg"
    public final String time;     // 发布时间描述,如 "30 minutes ago"
    public final String summary;  // 摘要,可能为空
    public String titleZh;        // 标题中文翻译,列表加载后在后台补齐,可能为 null

    public NewsItem(String title, String url, String source, String time, String summary) {
        this.title = title;
        this.url = url;
        this.source = source;
        this.time = time;
        this.summary = summary;
    }
}
