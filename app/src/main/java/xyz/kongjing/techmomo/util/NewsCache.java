package xyz.kongjing.techmomo.util;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import xyz.kongjing.techmomo.model.NewsItem;

/**
 * 新闻列表磁盘缓存:冷启动先渲染上次内容(秒开),网络刷新成功后异步覆盖。
 * 复用 Translator 的持久化译文,重启后标题翻译也直接可见。
 */
public final class NewsCache {

    private static final String FILE = "news_cache.json";
    private static final ExecutorService SAVE_POOL = Executors.newSingleThreadExecutor();
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private NewsCache() {
    }

    /** techmeme 沿用旧文件名,升级后原有秒开缓存不丢;其余源各存一份。 */
    private static File fileFor(Context ctx, String sourceId) {
        String name = "techmeme".equals(sourceId) ? FILE : "news_cache_" + sourceId + ".json";
        return new File(ctx.getFilesDir(), name);
    }

    /** 读取上次缓存,失败返回空列表(走正常加载/错误流程)。 */
    public static List<NewsItem> read(Context ctx, String sourceId) {
        List<NewsItem> items = new ArrayList<NewsItem>();
        File file = fileFor(ctx, sourceId);
        if (!file.exists()) {
            return items;
        }
        BufferedReader in = null;
        try {
            in = new BufferedReader(new InputStreamReader(new FileInputStream(file), UTF8));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int len;
            while ((len = in.read(buf)) != -1) {
                sb.append(buf, 0, len);
            }
            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                items.add(new NewsItem(o.optString("title"), o.optString("url"),
                        o.optString("source"), o.optString("time"), o.optString("summary")));
            }
        } catch (Exception ignored) {
            items.clear(); // 缓存损坏当作没有
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
        return items;
    }

    /** 异步写入,失败静默(缓存只是加速,不值得报错)。 */
    public static void write(final Context ctx, final List<NewsItem> items, final String sourceId) {
        if (items == null || items.isEmpty()) {
            return;
        }
        SAVE_POOL.execute(new Runnable() {
            @Override
            public void run() {
                Writer out = null;
                try {
                    JSONArray arr = new JSONArray();
                    for (NewsItem item : items) {
                        arr.put(new JSONObject()
                                .put("title", item.title)
                                .put("url", item.url)
                                .put("source", item.source)
                                .put("time", item.time)
                                .put("summary", item.summary));
                    }
                    File tmp = new File(ctx.getFilesDir(), "news_cache_" + sourceId + ".json.tmp");
                    out = new OutputStreamWriter(new FileOutputStream(tmp), UTF8);
                    out.write(arr.toString());
                    out.flush();
                    out.close();
                    out = null;
                    File dst = fileFor(ctx, sourceId);
                    if (!tmp.renameTo(dst)) {
                        dst.delete();
                        tmp.renameTo(dst);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (out != null) {
                        try {
                            out.close();
                        } catch (IOException ignored) {
                        }
                    }
                }
            }
        });
    }
}
