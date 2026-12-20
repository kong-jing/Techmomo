package xyz.kongjing.techmomo.activity;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.content.ContextCompat;

import xyz.kongjing.techmomo.R;
import xyz.kongjing.techmomo.model.NewsItem;
import xyz.kongjing.techmomo.translate.LocalLLM;
import xyz.kongjing.techmomo.translate.Translator;
import xyz.kongjing.techmomo.util.BriefingGenerator;
import xyz.kongjing.techmomo.util.NightMode;
import xyz.kongjing.techmomo.util.NewsCache;
import xyz.kongjing.techmomo.util.NewsSources;

/**
 * 每日早报页:把当天要闻交给免费 AI 接口整理成中文早报(【头条】点评/【要点】清单/
 * 【趋势】一句话),生成结果当日落盘缓存,秒开;AI 不通时回落本地整理。
 * 页头"播报"按钮用系统 TTS 以中文朗读早报,再点一次停止。
 */
public class MorningBriefingActivity extends AppCompatActivity {

    private static final String UTTERANCE = "briefing";

    private ScrollView mScroll;
    private LinearLayout mContainer;
    private TextView mDateLine;
    private View mLoading;
    private TextView mError;
    private TextView mBtnSpeak;

    private ExecutorService mPool;
    private TextToSpeech mTts;
    private boolean mTtsReady;
    private boolean mSpeaking;
    private boolean mSpeakWhenReady; // TTS 还在初始化时用户已按下播报,记下来待初始化完成后播
    private String mDigest;
    private final long mCreatedAt = SystemClock.uptimeMillis(); // 挡住页面切换时穿透进来的误触

    public static void start(Context ctx) {
        ctx.startActivity(new Intent(ctx, MorningBriefingActivity.class));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        NightMode.apply(this); // 必须在 setContentView 前应用日/夜偏好
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_briefing);
        Translator.getInstance().attach(getCacheDir());
        LocalLLM.init(this); // 端侧 Qwen3 后台加载(没放模型文件则静默跳过)
        mPool = Executors.newSingleThreadExecutor();
        mScroll = (ScrollView) findViewById(R.id.briefing_scroll);
        mContainer = (LinearLayout) findViewById(R.id.briefing_container);
        mDateLine = (TextView) findViewById(R.id.briefing_date);
        mLoading = findViewById(R.id.briefing_loading);
        mError = (TextView) findViewById(R.id.briefing_error);
        mBtnSpeak = (TextView) findViewById(R.id.btn_speak);
        TextView btnBack = (TextView) findViewById(R.id.btn_back);
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        mError.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadBriefing();
            }
        });
        mBtnSpeak.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSpeak();
            }
        });
        loadBriefing();
    }

    /** 当日缓存直接秒开;否则拿列表缓存后台生成。 */
    private void loadBriefing() {
        String cached = BriefingGenerator.readToday(this);
        if (cached != null) {
            render(cached);
            return;
        }
        final List<NewsItem> items = NewsCache.read(this, NewsSources.current(this).id);
        if (items.isEmpty()) {
            mError.setText(R.string.briefing_empty);
            showState(false, false, true);
            return;
        }
        mError.setText(R.string.briefing_failed);
        showState(true, false, false);
        final String lang = NewsSources.current(this).langCode;
        mPool.execute(new Runnable() {
            @Override
            public void run() {
                final String text = BriefingGenerator.generate(items, lang);
                if (text != null) {
                    BriefingGenerator.writeToday(MorningBriefingActivity.this, text);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed()) {
                            return;
                        }
                        if (text == null) {
                            showState(false, false, true);
                        } else {
                            render(text);
                        }
                    }
                });
            }
        });
    }

    /** 按"段落 = 一行"排版:【小节】行加粗突出,括号开头的尾注弱化。 */
    private void render(String digest) {
        mDigest = digest;
        mDateLine.setText(new SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(new Date())
                + " · 基于今日 Techmeme 要闻");
        mContainer.removeAllViews();
        boolean first = true;
        for (String line : digest.split("\n")) {
            String text = line.trim();
            if (text.length() == 0) {
                continue;
            }
            mContainer.addView(makeLine(text, first));
            first = false;
        }
        showState(false, true, false);
    }

    private TextView makeLine(String text, boolean first) {
        boolean header = text.startsWith("【");
        boolean footnote = !header && (text.startsWith("(") || text.startsWith("（"));
        AppCompatTextView tv = new AppCompatTextView(MorningBriefingActivity.this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, header ? 16 : (footnote ? 13 : 15));
        tv.setTextColor(ContextCompat.getColor(MorningBriefingActivity.this,
                header ? R.color.accentBlue : (footnote ? R.color.inkTertiary : R.color.ink)));
        if (header) {
            tv.setTypeface(tv.getTypeface(), Typeface.BOLD); // 不能传 null,否则字体回落系统默认
        }
        tv.setLineSpacing(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 3, getResources().getDisplayMetrics()), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = first ? 0 : (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, header ? 16 : 8, getResources().getDisplayMetrics());
        tv.setLayoutParams(lp);
        tv.setText(text);
        return tv;
    }

    private void showState(boolean loading, boolean content, boolean error) {
        mLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
        mScroll.setVisibility(content ? View.VISIBLE : View.GONE);
        mError.setVisibility(error ? View.VISIBLE : View.GONE);
    }

    // ---------------- 语音播报(系统 TTS,按需懒初始化) ----------------

    private void toggleSpeak() {
        if (SystemClock.uptimeMillis() - mCreatedAt < 600) {
            return; // 进页面瞬间的穿透点击不算数,否则会突然自己朗读
        }
        if (mSpeaking) {
            if (mTts != null) {
                mTts.stop();
            }
            setSpeaking(false);
            return;
        }
        if (mDigest == null || mDigest.length() == 0) {
            Toast.makeText(this, R.string.briefing_not_ready, Toast.LENGTH_SHORT).show();
            return;
        }
        ensureAudible();
        if (mTts == null) {
            mSpeakWhenReady = true;
            mTts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    mTtsReady = status == TextToSpeech.SUCCESS;
                    if (!mTtsReady) {
                        mSpeakWhenReady = false;
                        Toast.makeText(MorningBriefingActivity.this,
                                R.string.briefing_tts_missing, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (mSpeakWhenReady) {
                        mSpeakWhenReady = false;
                        speakNow();
                    }
                }
            });
            return;
        }
        speakNow();
    }

    /** 媒体音量为 0 时自动调到中档,避免"播报了却听不见"。 */
    private void ensureAudible() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null || am.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
            return;
        }
        int raise = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 2 / 5);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, raise, 0);
        Toast.makeText(this, R.string.briefing_volume_raised, Toast.LENGTH_SHORT).show();
    }

    private void speakNow() {
        if (!mTtsReady) {
            Toast.makeText(this, R.string.briefing_tts_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        int available = mTts.isLanguageAvailable(Locale.SIMPLIFIED_CHINESE);
        if (available == TextToSpeech.LANG_MISSING_DATA
                || available == TextToSpeech.LANG_NOT_SUPPORTED) {
            Toast.makeText(this, R.string.briefing_tts_missing, Toast.LENGTH_LONG).show();
            installVoiceData();
            return;
        }
        mTts.setLanguage(Locale.SIMPLIFIED_CHINESE); // 可用性已确认,再真正设为中文
        mTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
            }

            @Override
            public void onDone(String utteranceId) {
                onSpeakEnded(false);
            }

            @Override
            public void onError(String utteranceId) {
                onSpeakEnded(true);
            }
        });
        mTts.speak(toSpeechText(mDigest), TextToSpeech.QUEUE_FLUSH, null, UTTERANCE);
        setSpeaking(true);
    }

    /** 跳去系统的中文语音包安装页;没有该入口时退到 TTS 设置页。 */
    private void installVoiceData() {
        Intent install = new Intent("android.speech.tts.engine.INSTALL_TTS_DATA")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(install);
        } catch (Exception ignored) {
            try {
                startActivity(new Intent("com.android.settings.TTS_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignoredAgain) {
                // 连设置页都没有,只能靠 toast 提示了
            }
        }
    }

    private void onSpeakEnded(final boolean failed) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isDestroyed()) {
                    return;
                }
                boolean wasSpeaking = mSpeaking;
                setSpeaking(false);
                // 用户手动停止时 mSpeaking 已被复位,不弹错误提示
                if (failed && wasSpeaking) {
                    Toast.makeText(MorningBriefingActivity.this,
                            R.string.briefing_tts_error, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void setSpeaking(boolean speaking) {
        mSpeaking = speaking;
        mBtnSpeak.setText(speaking ? R.string.briefing_stop : R.string.briefing_speak);
    }

    /** 播报用的纯文本:去掉排版用的【】,小节名后断句,读起来自然。 */
    private static String toSpeechText(String digest) {
        return digest.replace("【", "").replace("】", "。")
                .replace("#", "").replace("*", "").replace("\n", " ");
    }

    @Override
    protected void onDestroy() {
        if (mPool != null) {
            mPool.shutdownNow();
        }
        if (mTts != null) {
            mTts.stop();
            mTts.shutdown();
            mTts = null;
        }
        super.onDestroy();
    }
}
