package xyz.kongjing.techmomo.activity;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.util.Log;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import xyz.kongjing.techmomo.R;
import xyz.kongjing.techmomo.model.NewsItem;
import xyz.kongjing.techmomo.model.NewsSource;
import xyz.kongjing.techmomo.translate.LocalLLM;
import xyz.kongjing.techmomo.translate.Translator;
import xyz.kongjing.techmomo.util.NightMode;
import xyz.kongjing.techmomo.util.NewsCache;
import xyz.kongjing.techmomo.util.NewsSources;
import xyz.kongjing.techmomo.util.PageFetcher;

/**
 * 原生展示 Techmeme 新闻列表(不用 WebView):后台抓取 techmeme.com/m 的 HTML,
 * 解析出标题/来源/时间,点某一条时进入 ArticleActivity 单独加载该文章并翻译。
 * 列表加载完成后会在后台逐条翻译标题,译完一条浮现一条。
 * 支持下拉刷新;加载/错误态有独立视图。
 */
public class NewsActivity extends AppCompatActivity {

    private static final String TAG = "NewsActivity";

    private SwipeRefreshLayout mSwipeRefresh;
    private ListView mListView;
    private View mLoadingView;
    private View mErrorView;
    private NewsAdapter mAdapter;
    private ExecutorService mPool;
    private ExecutorService mTransPool; // 标题翻译并发池,与列表加载互不挤占
    private long mLoadToken;       // 轮次标记,刷新时递增,丢弃迟到的旧结果
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());
    private boolean mNotifyPending; // 合并翻译过程中的多次列表刷新
    private DrawerLayout mDrawer;
    private NewsSource mSource;    // 当前新闻源(列表地址/解析器/语言都从这拿)

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        NightMode.apply(this); // 必须在 setContentView 前应用日/夜偏好
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_news);
        Translator.getInstance().attach(getCacheDir()); // 载入持久化翻译缓存
        LocalLLM.init(this); // 端侧 Qwen3 后台加载(没放模型文件则静默跳过)
        mPool = Executors.newFixedThreadPool(2);
        mTransPool = Executors.newFixedThreadPool(3); // 免费接口扛不住更高并发,3 路已提速 3 倍
        mAdapter = new NewsAdapter(this);
        mSource = NewsSources.current(this);
        mDrawer = (DrawerLayout) findViewById(R.id.drawer_layout);
        setupSourceDrawer();
        mSwipeRefresh = (SwipeRefreshLayout) findViewById(R.id.swipe_refresh);
        mListView = (ListView) findViewById(R.id.news_list);
        mLoadingView = findViewById(R.id.news_loading);
        mErrorView = findViewById(R.id.news_error);
        mSwipeRefresh.setColorSchemeResources(R.color.accentBlue);
        mSwipeRefresh.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
            @Override
            public void onRefresh() {
                loadList();
            }
        });
        mListView.setAdapter(mAdapter);
        hydrateCache(); // 冷启动秒开:先渲染上次内容,loadList 再后台刷新
        mListView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                NewsItem item = mAdapter.getItem(position);
                if (item != null) {
                    ArticleActivity.start(NewsActivity.this, item.title, item.source, item.url,
                            mSource.langCode);
                }
            }
        });
        mErrorView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadList();
            }
        });
        TextView tvTitle = (TextView) findViewById(R.id.tv_title);
        tvTitle.setText(mSource.name);
        tvTitle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mDrawer.openDrawer(findViewById(R.id.drawer_sources));
            }
        });
        TextView btnSources = (TextView) findViewById(R.id.btn_sources);
        btnSources.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mDrawer.openDrawer(findViewById(R.id.drawer_sources));
            }
        });
        final TextView btnMode = (TextView) findViewById(R.id.btn_mode);
        btnMode.setText(isNightMode() ? R.string.news_mode_day : R.string.news_mode_night);
        btnMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean toDark = !isNightMode();
                NightMode.set(NewsActivity.this, toDark ? NightMode.DARK : NightMode.LIGHT);
                AppCompatDelegate.setDefaultNightMode(toDark
                        ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
                // 委托会自动重建两个页面,onCreate 里重新设置按钮文案
            }
        });
        btnMode.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                NightMode.set(NewsActivity.this, NightMode.SYSTEM);
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                Toast.makeText(NewsActivity.this, R.string.news_mode_system, Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        TextView btnBriefing = (TextView) findViewById(R.id.btn_briefing);
        btnBriefing.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                MorningBriefingActivity.start(NewsActivity.this);
            }
        });
        TextView btnRefresh = (TextView) findViewById(R.id.btn_refresh);
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!mSwipeRefresh.isRefreshing()) {
                    loadList();
                }
            }
        });
        loadList();
    }

    /**
     * 抽屉:列出全部可选新闻源,点选立即切换并记忆;当前源高亮加粗。
     */
    private void setupSourceDrawer() {
        final List<NewsSource> sources = NewsSources.all();
        ListView list = (ListView) findViewById(R.id.source_list);
        ArrayAdapter<NewsSource> adapter = new ArrayAdapter<NewsSource>(this,
                R.layout.item_source, R.id.source_name, sources) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                TextView name = (TextView) view.findViewById(R.id.source_name);
                NewsSource s = getItem(position);
                boolean selected = s.id.equals(mSource.id);
                name.setText(s.name + "（" + s.langZh + "）");
                name.setTextColor(ContextCompat.getColor(NewsActivity.this,
                        selected ? R.color.accentBlue : R.color.ink));
                name.setTypeface(selected ? Typeface.create(name.getTypeface(), Typeface.BOLD)
                        : name.getTypeface()); // 用回自身字体,避免把主题宋体换成系统默认
                return view;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                NewsSource s = sources.get(position);
                mDrawer.closeDrawers();
                if (s.id.equals(mSource.id)) {
                    return; // 选的就是当前源,不动
                }
                switchSource(s);
            }
        });
    }

    /** 切换新闻源:记忆选择、清空旧列表、渲染该源缓存并立即刷新。 */
    private void switchSource(NewsSource s) {
        mSource = s;
        NewsSources.setCurrent(this, s.id);
        TextView tvTitle = (TextView) findViewById(R.id.tv_title);
        tvTitle.setText(s.name);
        ((ArrayAdapter<?>) ((ListView) findViewById(R.id.source_list)).getAdapter())
                .notifyDataSetChanged(); // 让选中高亮跟着走
        mAdapter.clear();
        hydrateCache();
        Toast.makeText(this, getString(R.string.news_source_switched, s.name), Toast.LENGTH_SHORT).show();
        loadList();
    }

    /**
     * 冷启动秒开:读上次的列表缓存立即渲染,并用持久化译文补齐标题翻译;
     * 随后 loadList() 会正常走网络刷新。
     */
    private void hydrateCache() {
        List<NewsItem> cached = NewsCache.read(this, mSource.id);
        if (cached.isEmpty()) {
            return; // 首次启动无缓存,维持居中 loading
        }
        Translator translator = Translator.getInstance();
        for (NewsItem item : cached) {
            item.titleZh = translator.peekCached(item.title);
        }
        mAdapter.addAll(cached);
        showState(false, false);
    }

    private boolean isNightMode() {
        int mask = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    private void showState(boolean loading, boolean error) {
        mLoadingView.setVisibility(loading ? View.VISIBLE : View.GONE);
        mErrorView.setVisibility(error ? View.VISIBLE : View.GONE);
        if (!loading) {
            mSwipeRefresh.setRefreshing(false);
        }
    }

    private void loadList() {
        mLoadToken++;
        final long token = mLoadToken;
        if (mAdapter.isEmpty()) {
            showState(true, false); // 首次无内容:居中 loading
        } else {
            showState(false, false);
            mSwipeRefresh.setRefreshing(true); // 已有内容:保留旧列表,只显示下拉圈
        }
        mPool.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                final List<NewsItem> items = new ArrayList<NewsItem>();
                try {
                    items.addAll(mSource.parser.parse(PageFetcher.fetchHtml(mSource.listUrl)));
                    if (items.isEmpty()) {
                        error = "empty";
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                    Log.w(TAG, "列表加载失败: " + error, e);
                }
                final String finalError = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != mLoadToken) {
                            return; // 已经发起了新的加载,丢弃旧结果
                        }
                        if (finalError == null) {
                            mAdapter.clear();
                            mAdapter.addAll(items);
                            showState(false, false);
                            NewsCache.write(NewsActivity.this, items, mSource.id); // 供下次冷启动秒开
                            translateTitles(items, token, mSource.langCode);
                        } else if (mAdapter.isEmpty()) {
                            showState(false, true); // 没有可展示的内容才显示错误态
                        } else {
                            showState(false, false); // 刷新失败时保留旧内容
                        }
                    }
                });
            }
        });
    }

    /**
     * 后台逐条翻译标题(单线程排队,免费接口扛不住并发),译完一条刷一条进列表;
     * 翻译器自带缓存,刷新时重复标题不会重复请求。轮次过期立即放弃。
     */
    private void translateTitles(List<NewsItem> items, final long token, final String langCode) {
        for (final NewsItem item : items) {
            if (token != mLoadToken) {
                return; // 期间又发起了刷新,剩余的不用翻了
            }
            mTransPool.execute(new Runnable() {
                @Override
                public void run() {
                    if (token != mLoadToken || item.titleZh != null) {
                        return;
                    }
                    final String zh = Translator.getInstance().translate(item.title, langCode);
                    if (zh == null) {
                        return; // 翻译失败,卡片保持原文
                    }
                    item.titleZh = zh;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (token != mLoadToken || mNotifyPending) {
                                return; // 已有排定的刷新,这次合并进去
                            }
                            mNotifyPending = true;
                            mUiHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    mNotifyPending = false;
                                    if (token == mLoadToken) {
                                        mAdapter.notifyDataSetChanged();
                                    }
                                }
                            }, 350); // 3 路并发下译成频率高,合并刷新避免频繁整表重排
                        }
                    });
                }
            });
        }
    }

    @Override
    public void onBackPressed() {
        if (mDrawer != null && mDrawer.isDrawerOpen(findViewById(R.id.drawer_sources))) {
            mDrawer.closeDrawers(); // 抽屉开着先收抽屉,不退出页面
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        mUiHandler.removeCallbacksAndMessages(null); // 清掉挂起的合并刷新,避免持有已销毁的页面
        if (mPool != null) {
            mPool.shutdownNow();
        }
        if (mTransPool != null) {
            mTransPool.shutdownNow();
        }
        super.onDestroy();
    }

    private static class NewsAdapter extends ArrayAdapter<NewsItem> {

        private final LayoutInflater mInflater;

        NewsAdapter(Context context) {
            super(context, 0);
            mInflater = LayoutInflater.from(context);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                convertView = mInflater.inflate(R.layout.item_news, parent, false);
                holder = new ViewHolder();
                holder.title = (TextView) convertView.findViewById(R.id.item_title);
                holder.titleZh = (TextView) convertView.findViewById(R.id.item_title_zh);
                holder.sub = (TextView) convertView.findViewById(R.id.item_sub);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }
            NewsItem item = getItem(position);
            if (item != null) {
                holder.title.setText(item.title);
                if (item.titleZh != null && item.titleZh.length() > 0) {
                    holder.titleZh.setText(item.titleZh);
                    holder.titleZh.setVisibility(View.VISIBLE);
                } else {
                    holder.titleZh.setVisibility(View.GONE); // 回收视图要复位
                }
                StringBuilder sub = new StringBuilder();
                if (item.source.length() > 0) {
                    sub.append(item.source);
                }
                if (item.time.length() > 0) {
                    if (sub.length() > 0) {
                        sub.append("  ·  ");
                    }
                    sub.append(item.time);
                }
                holder.sub.setText(sub);
                holder.sub.setVisibility(sub.length() > 0 ? View.VISIBLE : View.GONE);
            }
            return convertView;
        }
    }

    private static class ViewHolder {
        TextView title;
        TextView titleZh;
        TextView sub;
    }
}
