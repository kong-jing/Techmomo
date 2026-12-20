package com.kongjing.techmomo.translate;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 端侧 Qwen3 本地推理:llama.cpp 编译进 libqwen_jni.so(源码在仓库同级目录,不进 git)。
 * GGUF 模型不打包进 APK:启动时在 app 私有 models/ 目录找 *.gguf
 * (外部目录 getExternalFilesDir/models 优先,方便 adb push;内部 files/models 兜底),
 * 找到就后台加载。加载成功后 Translator 和早报生成优先走本地推理——不限量、可离线;
 * 模型不存在或加载失败时 isReady() 恒为 false,一切自动回落在线接口,行为与旧版完全一致。
 */
public final class LocalLLM {

    private static final String TAG = "LocalLLM";
    /** 上下文长度:翻译分段与早报摘要都够用,KV 缓存约 200MB */
    private static final int N_CTX = 2048;
    /** 不超过这个长度的文本优先本地翻译(数秒内出结果);更长的先走在线接口保速度,失败再回落本地 */
    public static final int PREFER_LOCAL_MAX_CHARS = 600;

    private static volatile boolean sLibLoaded;

    static {
        try {
            System.loadLibrary("qwen_jni");
            sLibLoaded = true;
        } catch (Throwable t) {
            Log.w(TAG, "libqwen_jni 加载失败,本地推理不可用: " + t);
        }
    }

    /** 加载在独立队列里排队;生成在调用线程上执行并持有类锁,保证底层串行 */
    private static final ExecutorService sLoadPool = Executors.newSingleThreadExecutor();
    private static volatile boolean sLoadStarted;
    private static volatile boolean sReady;

    private LocalLLM() {
    }

    /** 入口 Activity 的 onCreate 里调用(幂等):找到模型就后台加载,不碰主线程。 */
    public static void init(Context ctx) {
        if (!sLibLoaded || sLoadStarted) {
            return;
        }
        final File model = findModel(ctx);
        if (model == null) {
            return; // 没放模型,保持纯在线模式
        }
        sLoadStarted = true;
        final int threads = Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() - 2));
        sLoadPool.execute(new Runnable() {
            @Override
            public void run() {
                long t0 = System.currentTimeMillis();
                boolean ok = false;
                try {
                    ok = nativeLoad(model.getAbsolutePath(), N_CTX, threads);
                } catch (Throwable t) {
                    Log.w(TAG, "nativeLoad 抛了异常: " + t);
                }
                sReady = ok;
                Log.i(TAG, ok
                        ? "模型加载完成(" + (System.currentTimeMillis() - t0) + "ms): " + model.getName()
                        : "模型加载失败: " + model.getName());
            }
        });
    }

    public static boolean isReady() {
        return sReady;
    }

    /** 设备上是否放了模型文件(不代表已加载) */
    public static boolean hasModel(Context ctx) {
        return findModel(ctx) != null;
    }

    /** 英译中(阻塞,必须在后台线程调用);失败返回 null,调用方回落在线链。 */
    public static String translate(String text) {
        return translate(text, "英语");
    }

    /** 按源语言译中,langZh 为语种中文名(德语/日语/西班牙语/韩语…);失败返回 null。 */
    public static String translate(String text, String langZh) {
        return complete("你是科技新闻的专业译者,把用户的" + langZh
                        + "翻译成准确、流畅的简体中文,专有名词可保留原文。只输出译文本身,不要任何解释或注释。/no_think",
                text, 768);
    }

    /**
     * 通用生成(阻塞):system 为系统提示词,user 为用户消息,maxTokens 为生成上限。
     * 失败或输出为空返回 null。
     */
    public static String complete(String system, String user, int maxTokens) {
        if (!sReady) {
            return null;
        }
        long t0 = System.currentTimeMillis();
        Log.i(TAG, "推理开始 len=" + user.length() + " max=" + maxTokens
                + " thread=" + Thread.currentThread().getName());
        String out;
        synchronized (LocalLLM.class) {
            try {
                out = nativeRun(system == null ? "" : system, user == null ? "" : user, maxTokens);
            } catch (Throwable t) {
                Log.w(TAG, "nativeRun 抛了异常: " + t);
                out = null;
            }
        }
        Log.i(TAG, "推理结束 耗时=" + (System.currentTimeMillis() - t0) + "ms 结果len="
                + (out == null ? -1 : out.length()));
        if (out == null) {
            return null;
        }
        out = out.replaceAll("(?s)<think>.*?</think>", "").trim(); // 偶发的思维链残片,剥掉
        return out.length() > 0 ? out : null;
    }

    /** 模型文件:外部私有目录 models/ 优先(方便 adb push),内部 files/models/ 兜底,取最大的一个。 */
    private static File findModel(Context ctx) {
        File[] roots = new File[]{
                ctx.getExternalFilesDir(null),
                ctx.getFilesDir(),
        };
        for (int i = 0; i < roots.length; i++) {
            File dir = roots[i] == null ? null : new File(roots[i], "models");
            File[] files = dir == null ? null : dir.listFiles();
            if (files == null) {
                continue;
            }
            File best = null;
            for (int k = 0; k < files.length; k++) {
                File f = files[k];
                if (f.isFile() && f.getName().toLowerCase().endsWith(".gguf")
                        && (best == null || f.length() > best.length())) {
                    best = f;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    // ---- native 实现见 app/src/main/cpp/qwen_jni.cpp ----

    private static native boolean nativeLoad(String path, int nCtx, int nThreads);

    /** 返回生成文本,失败返回 null */
    private static native String nativeRun(String system, String user, int maxTokens);
}
