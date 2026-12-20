package com.kongjing.techmomo.util;

import java.util.List;

import com.kongjing.techmomo.model.NewsItem;

/**
 * 新闻源列表解析器的统一接口:输入列表页 HTML(或 feed XML),输出新闻条目。
 * 各站点实现保持纯 Java,便于用 JDK 对活页单独测试。
 */
public interface ListParser {

    List<NewsItem> parse(String content);
}
