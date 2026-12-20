package xyz.kongjing.techmomo.translate;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.URLDecoder;

/**
 * 免费网页翻译接口链,无需申请 key。
 * 依次尝试:MyMemory -> 有道 aidemo -> Google(gtx),某个源成功后会被记住并优先使用;
 * 默认从 MyMemory 开始(有道演示接口已停服,Google 国内网络通常不通),全部失败时返回 null,
 * 调用方保留原文即可。
 */
public class Translator {

    private static final int CONNECT_TIMEOUT = 8000;
    private static final int READ_TIMEOUT = 15000;
    private static final int MAX_URL_TEXT = 1200;     // 超长文本先分段,避免单条请求过长被拒
    private static final int MAX_MYMEMORY_TEXT = 450; // MyMemory 单次请求的长度上限

    /** 共享实例:翻译缓存跨文章复用,同一句原文不会重复请求。 */
    private static final Translator SHARED = new Translator();

    public static Translator getInstance() {
        return SHARED;
    }

    private final ConcurrentHashMap<String, String> mCache = new ConcurrentHashMap<String, String>();
    private volatile String mPreferred = "mymemory";

    // 磁盘持久化:重启后命中缓存不再联网,省时也省免费接口配额
    private volatile File mCacheFile;                       // null = 未启用持久化
    private final ExecutorService mSavePool = Executors.newSingleThreadExecutor();
    private final AtomicBoolean mSavePending = new AtomicBoolean(false);

    /** 应用启动时调用一次:同步载入磁盘缓存(文件通常百余 KB,毫秒级),之后的新增自动落盘。 */
    public synchronized void attach(File cacheDir) {
        if (mCacheFile != null) {
            return;
        }
        mCacheFile = new File(cacheDir, "trans_cache.txt");
        File file = mCacheFile;
        if (!file.exists()) {
            return;
        }
        InputStreamReader in = null;
        try {
            in = new InputStreamReader(new FileInputStream(file), "UTF-8");
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int len;
            while ((len = in.read(buf)) != -1) {
                sb.append(buf, 0, len);
            }
            for (String line : sb.toString().split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                mCache.put(URLDecoder.decode(line.substring(0, eq), "UTF-8"),
                        URLDecoder.decode(line.substring(eq + 1), "UTF-8"));
            }
        } catch (Exception ignored) {
            // 缓存损坏不影响功能,当作空缓存
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** 只查缓存不联网:列表冷启动时用它补齐标题译文。 */
    public String peekCached(String text) {
        if (text == null || text.trim().length() == 0) {
            return null;
        }
        return mCache.get(text.trim());
    }

    /**
     * 翻译一段英文文本到中文,失败返回 null。
     */
    public String translate(String text) {
        return translate(text, "en");
    }

    /**
     * 把源语言(srcLang 为 ISO 码,如 en/de/ja/es/ko)的文本翻译成中文,失败返回 null。
     * 译文缓存按原文文本记,同一句原文不会因方向不同重复请求。
     */
    public String translate(String text, String srcLang) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.length() == 0) {
            return null;
        }
        String lang = normalizeLang(srcLang);
        String cached = mCache.get(trimmed);
        if (cached != null) {
            return cached;
        }
        String result = translateChunked(trimmed, lang);
        if (result != null) {
            if (mCache.size() > 1000) {
                mCache.clear();
            }
            mCache.put(trimmed, result);
            persistLater(trimmed, result);
        }
        return result;
    }

    /** 只认我们登记过的新闻源语言,其余按英语处理(各接口对未知码会直接报错)。 */
    private static String normalizeLang(String srcLang) {
        if (srcLang == null) {
            return "en";
        }
        String lang = srcLang.trim().toLowerCase();
        if ("de".equals(lang) || "ja".equals(lang) || "es".equals(lang) || "ko".equals(lang)) {
            return lang;
        }
        return "en";
    }

    /** 本地模型提示词用的语种中文名。 */
    static String langNameZh(String lang) {
        if ("de".equals(lang)) {
            return "德语";
        }
        if ("ja".equals(lang)) {
            return "日语";
        }
        if ("es".equals(lang)) {
            return "西班牙语";
        }
        if ("ko".equals(lang)) {
            return "韩语";
        }
        return "英语";
    }

    /** 新增译文防抖落盘:一次突发只排一个写任务,3 秒后全量快照写入(缓存上限 1000 条,写入量很小)。 */
    private void persistLater(final String key, final String value) {
        if (!mSavePending.compareAndSet(false, true)) {
            return; // 已有待写的任务,这次合并进去
        }
        mSavePool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException ignored) {
                    mSavePending.set(false);
                    return;
                }
                if (!mSavePending.compareAndSet(true, false) || mCacheFile == null) {
                    return;
                }
                StringBuilder sb = new StringBuilder();
                for (java.util.Map.Entry<String, String> e : mCache.entrySet()) {
                    sb.append(encode(e.getKey())).append('=')
                            .append(encode(e.getValue())).append('\n');
                }
                File tmp = new File(mCacheFile.getAbsolutePath() + ".tmp");
                BufferedWriter out = null;
                try {
                    out = new BufferedWriter(new OutputStreamWriter(
                            new FileOutputStream(tmp), "UTF-8"));
                    out.write(sb.toString());
                    out.flush();
                } catch (IOException ignored) {
                    return;
                } finally {
                    if (out != null) {
                        try {
                            out.close();
                        } catch (IOException ignored) {
                        }
                    }
                }
                if (!tmp.renameTo(mCacheFile)) {
                    mCacheFile.delete();
                    tmp.renameTo(mCacheFile);
                }
            }
        });
    }

    private String translateChunked(String text, String lang) {
        if (text.length() <= MAX_URL_TEXT) {
            return translateOnce(text, lang);
        }
        int cut = lastBreak(text, MAX_URL_TEXT);
        String head = translateOnce(text.substring(0, cut), lang);
        if (head == null) {
            return null;
        }
        String rest = text.substring(cut).trim();
        if (rest.length() == 0) {
            return head;
        }
        String tail = translateChunked(rest, lang);
        if (tail == null) {
            return null;
        }
        return head + " " + tail;
    }

    /**
     * 按记住的优先级依次尝试各翻译源,某个源成功后会被记住。
     * 端侧 Qwen3(LocalLLM)就绪时:短文本直接本地优先(不限量、可离线);
     * 长文本先走在线接口保速度,在线全挂时再回落本地兜底。
     */
    private String translateOnce(String text, String lang) {
        String langZh = langNameZh(lang);
        if (LocalLLM.isReady()) {
            if (text.length() <= LocalLLM.PREFER_LOCAL_MAX_CHARS) {
                String local = LocalLLM.translate(text, langZh);
                if (local != null && local.trim().length() > 0) {
                    return local;
                }
                // 本地偶发失败,继续走在线
            }
        }
        String preferred = mPreferred;
        String[] order;
        if ("google".equals(preferred)) {
            order = new String[]{"google", "mymemory", "youdao"};
        } else if ("youdao".equals(preferred)) {
            order = new String[]{"youdao", "mymemory", "google"};
        } else {
            order = new String[]{"mymemory", "youdao", "google"};
        }
        for (int i = 0; i < order.length; i++) {
            String name = order[i];
            try {
                String result;
                if ("youdao".equals(name)) {
                    result = translateByYoudao(text);
                } else if ("google".equals(name)) {
                    result = translateByGoogle(text, lang);
                } else {
                    result = translateByMyMemory(text, lang);
                }
                if (result != null && result.trim().length() > 0) {
                    mPreferred = name;
                    return result;
                }
            } catch (Throwable t) {
                // 单个翻译源失败,继续尝试下一个
            }
        }
        // 在线接口全部失败:长文本也回落到本地模型兜底
        if (LocalLLM.isReady()) {
            String local = LocalLLM.translate(text, langZh);
            if (local != null && local.trim().length() > 0) {
                return local;
            }
        }
        return null;
    }

    // 有道 aidemo 演示接口,无需签名。POST 表单 q/from/to,返回示例:
    // {"errorCode":"0","query":"hello","translation":["你好"],"l":"en2zh-CHS"}
    private static String translateByYoudao(String text) throws Exception {
        String form = "q=" + encode(text) + "&from=auto&to=zh-CHS";
        JSONObject json = new JSONObject(httpPostForm("https://aidemo.youdao.com/trans", form));
        if (!"0".equals(json.optString("errorCode"))) {
            return null;
        }
        JSONArray translations = json.optJSONArray("translation");
        if (translations == null || translations.length() == 0) {
            return null;
        }
        return translations.getString(0);
    }

    // Google 翻译 gtx 公开接口(国内网络可能不通,失败会自动切换其他源)
    private static String translateByGoogle(String text, String lang) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=" + lang
                + "&tl=zh-CN&dt=t&q=" + encode(text);
        JSONArray root = new JSONArray(httpGet(url));
        JSONArray segments = root.getJSONArray(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.length(); i++) {
            sb.append(segments.getJSONArray(i).getString(0));
        }
        return sb.toString();
    }

    // MyMemory 免费接口,单次请求约 500 字符上限,超长文本递归分段
    private static String translateByMyMemory(String text, String lang) throws Exception {
        if (text.length() <= MAX_MYMEMORY_TEXT) {
            return myMemoryOnce(text, lang);
        }
        int cut = lastBreak(text, MAX_MYMEMORY_TEXT);
        String head = myMemoryOnce(text.substring(0, cut), lang);
        if (head == null) {
            return null;
        }
        String rest = text.substring(cut).trim();
        if (rest.length() == 0) {
            return head;
        }
        String tail = translateByMyMemory(rest, lang);
        if (tail == null) {
            return null;
        }
        return head + " " + tail;
    }

    private static String myMemoryOnce(String text, String lang) throws Exception {
        String url = "https://api.mymemory.translated.net/get?q=" + encode(text)
                + "&langpair=" + lang + "%7Czh-CN";
        JSONObject json = new JSONObject(httpGet(url));
        if (json.optInt("responseStatus", -1) != 200) {
            return null;
        }
        JSONObject data = json.optJSONObject("responseData");
        if (data == null) {
            return null;
        }
        String result = data.optString("translatedText", "");
        // 配额超限时接口会返回带警告前缀的文本,视为失败
        if (result.startsWith("MYMEMORY WARNING") || result.startsWith("QUERY LENGTH LIMIT")) {
            return null;
        }
        return result;
    }

    /**
     * 在 limit 附近找一个空格边界作为切分点,找不到就硬切。
     */
    private static int lastBreak(String text, int limit) {
        int cut = text.lastIndexOf(' ', limit);
        if (cut < limit / 2) {
            cut = limit;
        }
        return cut;
    }

    private static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String httpPostForm(String url, String form) throws IOException {
        byte[] body = form.getBytes("UTF-8");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 7.0; MI 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/55.0.2883.91 Mobile Safari/537.36");
            java.io.OutputStream os = conn.getOutputStream();
            try {
                os.write(body);
                os.flush();
            } finally {
                os.close();
            }
            return readBody(conn);
        } finally {
            conn.disconnect();
        }
    }

    private static String httpGet(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 7.0; MI 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/55.0.2883.91 Mobile Safari/537.36");
            return readBody(conn);
        } finally {
            conn.disconnect();
        }
    }

    private static String readBody(HttpURLConnection conn) throws IOException {
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) {
            throw new IOException("HTTP " + code);
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int len;
            while ((len = in.read(buffer)) != -1) {
                bos.write(buffer, 0, len);
                if (bos.size() > 1024 * 1024) {
                    break; // 响应超过 1MB 视为异常,直接截断
                }
            }
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }
}
