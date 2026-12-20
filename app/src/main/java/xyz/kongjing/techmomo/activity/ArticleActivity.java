package xyz.kongjing.techmomo.activity;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.widget.AppCompatTextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import androidx.core.content.ContextCompat;
import xyz.kongjing.techmomo.util.NightMode;
import xyz.kongjing.techmomo.R;
import xyz.kongjing.techmomo.translate.LocalLLM;
import xyz.kongjing.techmomo.translate.Translator;
import xyz.kongjing.techmomo.util.ArticleTextExtractor;
import xyz.kongjing.techmomo.util.PageFetcher;

/**
 * 单篇文章页(原生,不用 WebView):后台抓取文章 HTML,启发式提取正文段落,
 * 点"译"后并发翻译,中文逐段显示在对应英文段落下方;再点"原文"切回,翻译中再点可取消。
 * 顶部提供分享;正文末尾可跳浏览器打开原文。
 */
public class ArticleActivity extends AppCompatActivity {

    private static final String EXTRA_TITLE = "extra_title";
    private static final String EXTRA_SOURCE = "extra_source";
    private static final String EXTRA_URL = "extra_url";
    private static final String EXTRA_LANG = "extra_lang";
    private static final int TRANSLATE_THREADS = 4;

    private TextView mBtnTranslate;
    private View mErrorView;
    private ProgressBar mProgress;
    private LinearLayout mContainer;
    private ScrollView mScrollView;
    private Translator mTranslator;
    private ExecutorService mTranslatePool;
    private final List<TextView> mZhViews = new ArrayList<TextView>(); // 与翻译条目一一对应:下标0是标题,其后是段落
    private final List<String> mTransTexts = new ArrayList<String>(); // 与翻译条目对应的原文
    private String mUrl;
    private String mLang = "en";     // 源语言 ISO 码,翻译时告诉接口原文是什么语言
    private long mToken;            // 轮次标记:重新加载/取消/销毁时递增,丢弃迟到的回调
    private boolean mTranslateOn;
    private boolean mTranslating;

    /**
     * 从列表页进入:只传标题、来源、地址和源语言,正文进入后单独加载。
     */
    public static void start(Context context, String title, String source, String url, String langCode) {
        Intent intent = new Intent(context, ArticleActivity.class);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_SOURCE, source);
        intent.putExtra(EXTRA_URL, url);
        intent.putExtra(EXTRA_LANG, langCode);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        NightMode.apply(this); // 必须在 setContentView 前应用日/夜偏好
        super.onCreate(savedInstanceState);
        Translator.getInstance().attach(getCacheDir()); // 幂等;独立入口时也能命中持久化缓存
        LocalLLM.init(this); // 端侧 Qwen3 后台加载(没放模型文件则静默跳过)
        setContentView(R.layout.activity_article);
        mTranslator = Translator.getInstance();
        mTranslatePool = Executors.newFixedThreadPool(TRANSLATE_THREADS);
        mScrollView = (ScrollView) findViewById(R.id.article_scroll);
        mContainer = (LinearLayout) findViewById(R.id.article_container);
        mProgress = (ProgressBar) findViewById(R.id.article_progress);
        mErrorView = findViewById(R.id.article_error);
        mBtnTranslate = (TextView) findViewById(R.id.btn_translate);
        mUrl = getIntent().getStringExtra(EXTRA_URL);
        String lang = getIntent().getStringExtra(EXTRA_LANG);
        if (lang != null && lang.length() > 0) {
            mLang = lang;
        }
        TextView btnBack = (TextView) findViewById(R.id.btn_back);
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        mBtnTranslate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleTranslate();
            }
        });
        TextView btnShare = (TextView) findViewById(R.id.btn_share);
        btnShare.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareArticle();
            }
        });
        mErrorView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mContainer.getChildCount() == 0) {
                    loadArticle(mUrl);
                }
            }
        });
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        TextView tvTitle = (TextView) findViewById(R.id.tv_title);
        if (title != null && title.length() > 0) {
            tvTitle.setText(title);
        }
        loadArticle(mUrl);
    }

    private void loadArticle(final String url) {
        mToken++;
        final long token = mToken;
        mTranslateOn = false;
        mTranslating = false;
        mBtnTranslate.setText(R.string.news_translate);
        mScrollView.setVisibility(View.GONE);
        mErrorView.setVisibility(View.GONE);
        mProgress.setVisibility(View.VISIBLE);
        mContainer.removeAllViews();
        mZhViews.clear();
        mTransTexts.clear();
        mTranslatePool.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                ArticleTextExtractor.ArticlePage page = null;
                try {
                    page = ArticleTextExtractor.extract(PageFetcher.fetchHtml(url));
                    if (page.paragraphs.isEmpty()) {
                        error = "empty";
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final ArticleTextExtractor.ArticlePage result = page;
                final String finalError = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != mToken) {
                            return;
                        }
                        mProgress.setVisibility(View.GONE);
                        if (finalError != null || result == null) {
                            mErrorView.setVisibility(View.VISIBLE);
                        } else {
                            renderArticle(result);
                        }
                    }
                });
            }
        });
    }

    /**
     * 渲染标题、来源和段落;标题与每段下面各预放一个隐藏的中文 TextView,翻译完成后填充显示。
     */
    private void renderArticle(ArticleTextExtractor.ArticlePage page) {
        mScrollView.setVisibility(View.VISIBLE);
        if (page.title.length() > 0) {
            TextView bigTitle = new AppCompatTextView(this);
            bigTitle.setTextSize(22);
            bigTitle.setTypeface(bigTitle.getTypeface(), Typeface.BOLD);
            bigTitle.setTextColor(ContextCompat.getColor(this, R.color.ink));
            bigTitle.setLineSpacing(dp(2), 1.15f);
            bigTitle.setText(page.title);
            mContainer.addView(bigTitle);
            // 标题译文:绿色粗体,藏在原标题下方,翻译完成后显示
            TextView titleZh = new AppCompatTextView(this);
            titleZh.setTextSize(18);
            titleZh.setTypeface(titleZh.getTypeface(), Typeface.BOLD);
            titleZh.setTextColor(ContextCompat.getColor(this, R.color.translateText));
            titleZh.setLineSpacing(dp(2), 1.2f);
            titleZh.setPadding(0, dp(8), 0, 0);
            titleZh.setVisibility(View.GONE);
            mContainer.addView(titleZh);
            mZhViews.add(titleZh);
            mTransTexts.add(page.title);
        }
        String source = getIntent().getStringExtra(EXTRA_SOURCE);
        if (source != null && source.length() > 0) {
            TextView meta = new AppCompatTextView(this);
            meta.setTextSize(13);
            meta.setTextColor(ContextCompat.getColor(this, R.color.inkTertiary));
            meta.setPadding(0, dp(10), 0, 0);
            meta.setText(source);
            mContainer.addView(meta);
        }
        boolean hasTitle = mContainer.getChildCount() > 0; // 顶部留出标题与正文的间距
        if (hasTitle) {
            View gap = new View(this);
            gap.setLayoutParams(new LinearLayout.LayoutParams(1, dp(22)));
            mContainer.addView(gap);
        }
        for (int i = 0; i < page.paragraphs.size(); i++) {
            String text = page.paragraphs.get(i);
            TextView origin = new AppCompatTextView(this);
            origin.setTextSize(17);
            origin.setLineSpacing(dp(3), 1.38f);
            origin.setTextColor(ContextCompat.getColor(this, R.color.inkSecondary));
            origin.setPadding(0, dp(16), 0, 0);
            origin.setTextIsSelectable(true);
            origin.setText(text);
            mContainer.addView(origin);
            TextView zh = new AppCompatTextView(this);
            zh.setTextSize(15);
            zh.setLineSpacing(dp(3), 1.3f);
            zh.setTextColor(ContextCompat.getColor(this, R.color.translateText));
            zh.setBackgroundResource(R.drawable.bg_translation);
            zh.setPadding(dp(14), dp(10), dp(14), dp(10));
            zh.setVisibility(View.GONE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(8);
            zh.setLayoutParams(lp);
            mContainer.addView(zh);
            mZhViews.add(zh);
            mTransTexts.add(text);
        }
        mContainer.addView(buildOpenInBrowserView());
    }

    /**
     * 正文末尾的"浏览器打开"入口:提取失败或不完整时兜底。
     */
    private TextView buildOpenInBrowserView() {
        TextView link = new AppCompatTextView(this);
        link.setTextSize(14);
        link.setTextColor(ContextCompat.getColor(this, R.color.accentBlue));
        link.setPadding(0, dp(28), 0, 0);
        link.setGravity(Gravity.CENTER);
        link.setText(R.string.news_open_browser);
        link.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(mUrl)));
                } catch (Exception ignored) {
                    // 无浏览器时忽略
                }
            }
        });
        return link;
    }

    private void shareArticle() {
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        String text = (title == null ? "" : title) + "\n" + mUrl;
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(send, getString(R.string.news_share)));
        } catch (Exception ignored) {
            // 无可分享的应用时忽略
        }
    }

    private void toggleTranslate() {
        if (mTranslating) {
            // 翻译中再点 = 取消本轮,已显示的译文保留
            mToken++;
            mTranslating = false;
            mBtnTranslate.setText(R.string.news_translate);
            return;
        }
        if (mTranslateOn) {
            mTranslateOn = false;
            mBtnTranslate.setText(R.string.news_translate);
            for (int i = 0; i < mZhViews.size(); i++) {
                mZhViews.get(i).setVisibility(View.GONE);
            }
            return;
        }
        mTranslateOn = true;
        startTranslate();
    }

    private void startTranslate() {
        final long token = mToken;
        final int total = mZhViews.size();
        if (total == 0) {
            return;
        }
        mTranslating = true;
        mBtnTranslate.setText(R.string.news_translating);
        final AtomicInteger done = new AtomicInteger(0);
        for (int i = 0; i < total; i++) {
            final int index = i;
            final String text = mTransTexts.get(i);
            mTranslatePool.execute(new Runnable() {
                @Override
                public void run() {
                    if (token != mToken) {
                        return; // 已取消或页面销毁,本轮作废
                    }
                    final String translated = mTranslator.translate(text, mLang);
                    final int finished = done.incrementAndGet();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (token != mToken || !mTranslateOn) {
                                return;
                            }
                            if (translated != null) {
                                TextView zh = mZhViews.get(index);
                                zh.setText(translated);
                                zh.setVisibility(View.VISIBLE);
                            }
                            updateProgressLabel(finished, total);
                            if (finished == total) {
                                mTranslating = false;
                                mBtnTranslate.setText(R.string.news_original);
                            }
                        }
                    });
                }
            });
        }
    }

    private void updateProgressLabel(int finished, int total) {
        if (mTranslating && total > 6) {
            mBtnTranslate.setText(getString(R.string.news_translating) + " " + finished + "/" + total);
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        mToken++; // 让所有迟到回调作废
        if (mTranslatePool != null) {
            mTranslatePool.shutdownNow();
        }
        super.onDestroy();
    }
}
