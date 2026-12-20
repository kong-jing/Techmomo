package xyz.kongjing.techmomo.model;

import xyz.kongjing.techmomo.util.ListParser;

/**
 * 一个可切换的新闻源:列表页地址 + 对应解析器 + 源语言(供翻译链使用)。
 */
public final class NewsSource {

    public final String id;        // 稳定标识,如 "techmeme",用于偏好与缓存文件名
    public final String name;      // 展示名,如 "Techmeme"
    public final String langZh;    // 源语言中文名,如 "英语"(本地模型提示词用)
    public final String langCode;  // 源语言 ISO 码,如 "en"(在线翻译接口用)
    public final String listUrl;   // 列表页/feed 地址
    public final ListParser parser;

    public NewsSource(String id, String name, String langZh, String langCode,
                      String listUrl, ListParser parser) {
        this.id = id;
        this.name = name;
        this.langZh = langZh;
        this.langCode = langCode;
        this.listUrl = listUrl;
        this.parser = parser;
    }
}
