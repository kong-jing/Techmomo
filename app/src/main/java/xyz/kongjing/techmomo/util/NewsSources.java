package xyz.kongjing.techmomo.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

import xyz.kongjing.techmomo.model.NewsSource;

/**
 * 全部可选新闻源与"当前源"的存取(SharedPreferences ui/news_source,记忆在本地)。
 * 新增站点在这里登记一行即可。
 */
public final class NewsSources {

    private static final String PREFS = "ui";
    private static final String KEY = "news_source";

    private static final NewsSource[] ALL = new NewsSource[]{
            new NewsSource("techmeme", "Techmeme", "英语", "en",
                    "https://www.techmeme.com/m/", TechmemeListParser.INSTANCE),
            new NewsSource("golem", "Golem", "德语", "de",
                    "https://rss.golem.de/rss.php?feed=RSS2.0", FeedParser.rss("Golem")),
            new NewsSource("gigazine", "Gigazine", "日语", "ja",
                    "https://gigazine.net/", new GigazineParser()),
            new NewsSource("xataka", "Xataka", "西班牙语", "es",
                    "https://www.xataka.com/", new XatakaParser()),
            new NewsSource("itchosun", "IT Chosun", "韩语", "ko",
                    "https://it.chosun.com/", new ItChosunParser()),
            new NewsSource("cnbc", "CNBC", "英语", "en",
                    "https://www.cnbc.com/id/100003114/device/rss/rss.html", FeedParser.rss("CNBC")),
            new NewsSource("yonhap", "韩联社经济", "韩语", "ko",
                    "https://www.yna.co.kr/rss/economy.xml", FeedParser.rss("韩联社经济")),
            new NewsSource("yahoojp", "Yahoo日本财经", "日语", "ja",
                    "https://news.yahoo.co.jp/rss/categories/business.xml", FeedParser.rss("Yahoo日本财经")),
            new NewsSource("wsonline", "华尔街在线", "德语", "de",
                    "https://www.wallstreet-online.de/rss/nachrichten-unternehmen.xml",
                    FeedParser.rss("华尔街在线")),
            // 海外主流金融资讯(2026-10-07 实测可达且 feed 每日更新;WSJ 的 feed 停在 2025-01 已弃,
            // FT/Bloomberg/Forbes/Economist/Yahoo财经 国内均不可达)
            new NewsSource("marketwatch", "MarketWatch", "英语", "en",
                    "https://feeds.marketwatch.com/marketwatch/topstories/",
                    FeedParser.rss("MarketWatch")),
            new NewsSource("seekingalpha", "Seeking Alpha", "英语", "en",
                    "https://seekingalpha.com/market_currents.xml",
                    FeedParser.rss("Seeking Alpha")),
            new NewsSource("fortune", "Fortune", "英语", "en",
                    "https://fortune.com/feed/", FeedParser.rss("Fortune")),
            new NewsSource("fool", "Motley Fool", "英语", "en",
                    "https://www.fool.com/feeds/index.aspx?id=foolwatch&format=rss",
                    FeedParser.rss("Motley Fool")),
            new NewsSource("financialpost", "Financial Post", "英语", "en",
                    "https://financialpost.com/feed/", FeedParser.rss("Financial Post")),
    };

    private static final String DEFAULT_ID = "techmeme";

    private NewsSources() {
    }

    public static List<NewsSource> all() {
        List<NewsSource> list = new ArrayList<NewsSource>();
        for (NewsSource s : ALL) {
            list.add(s);
        }
        return list;
    }

    public static NewsSource byId(String id) {
        for (NewsSource s : ALL) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        return byId(DEFAULT_ID);
    }

    public static NewsSource current(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return byId(prefs.getString(KEY, DEFAULT_ID));
    }

    public static void setCurrent(Context ctx, String id) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, id).apply();
    }
}
