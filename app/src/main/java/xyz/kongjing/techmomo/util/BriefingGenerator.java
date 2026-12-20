package xyz.kongjing.techmomo.util;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import xyz.kongjing.techmomo.model.NewsItem;
import xyz.kongjing.techmomo.translate.LocalLLM;
import xyz.kongjing.techmomo.translate.Translator;

/**
 * 早报生成器:优先把当天要闻交给免费无 key 的 AI 接口(Pollinations OpenAI 兼容 POST),
 * 让它以新闻编辑的口吻写出中文早报(【头条】点评 + 【要点】清单 + 【趋势】一句话)。
 * 实测 2026-09 其匿名配额按请求成本计,真实尺寸的请求基本都会被 402 拒掉,
 * 因此 AI 只作机会性尝试;失败时回落到本地整理:头条摘要走免费翻译接口,
 * 趋势做关键词主题分析,保证功能永远有产出且结构一致。
 * 当日结果落盘缓存(briefing_日期.txt),当天内重复进入不再重新生成。
 */
public final class BriefingGenerator {

    private static final int MAX_ITEMS = 10;    // 喂给 AI 的新闻条数,控制请求体积与端侧生成时长
    private static final int MAX_SUMMARY = 120; // 单条摘要截断长度
    private static final String AI_POST_URL = "https://text.pollinations.ai/openai";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 7.0; MI 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/55.0.2883.91 Mobile Safari/537.36";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private BriefingGenerator() {
    }

    private static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    private static File todayFile(Context ctx) {
        return new File(ctx.getFilesDir(), "briefing_" + todayKey() + ".txt");
    }

    /** 读当天的早报缓存,不存在/已过期返回 null。 */
    public static String readToday(Context ctx) {
        File file = todayFile(ctx);
        if (!file.exists()) {
            return null;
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
            String text = sb.toString().trim();
            return text.length() > 0 ? text : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** 早报生成后落盘,失败静默(大不了当天内重新生成一次)。 */
    public static void writeToday(Context ctx, String text) {
        if (text == null || text.trim().length() == 0) {
            return;
        }
        Writer out = null;
        try {
            File tmp = new File(ctx.getFilesDir(), todayFile(ctx).getName() + ".tmp");
            out = new OutputStreamWriter(new FileOutputStream(tmp), UTF8);
            out.write(text);
            out.flush();
            out.close();
            out = null;
            File dst = todayFile(ctx);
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

    /**
     * 生成早报(阻塞式,必须在后台线程调用):端侧 Qwen3 优先,Pollinations 机会性尝试,
     * 都不行回落本地整理;items 为空返回 null。langCode 为源语言(在线兜底翻译用)。
     */
    public static String generate(List<NewsItem> items, String langCode) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        String prompt = buildPrompt(items);
        String local = LocalLLM.complete(
                "你是资深科技新闻编辑,用简体中文写作,只输出用户要求格式的正文,"
                        + "不要任何解释或思考过程。/no_think",
                prompt, 640);
        if (local != null) {
            return tidy(local) + "\n\n(由端侧 Qwen3 模型离线生成)";
        }
        String ai = tryAiPost(prompt);
        if (ai != null) {
            return tidy(ai);
        }
        return localDigest(items, langCode);
    }

    /** 组装给 AI 的编辑指令 + 精选要闻列表。 */
    private static String buildPrompt(List<NewsItem> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是资深科技新闻编辑。今天是")
                .append(new SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(new Date()))
                .append("。请根据下面的 Techmeme 科技要闻,用简体中文写一份 300 字以内的晨间速览," +
                        "所有新闻标题都必须译成简体中文,输出里不允许出现英文句子;" +
                        "严格按照如下格式输出,【】小节标记各自独占一行,正文里不要再重复这些标记," +
                        "不要任何额外说明:\n")
                .append("【头条】\n1-2 条最重磅的新闻,每条一句话概括并附一句简短点评\n")
                .append("【要点】\n其余重要新闻,每条一行、中文一句话\n")
                .append("【趋势】\n一句话点评今日科技行业整体动向\n")
                .append("新闻列表:\n");
        int n = Math.min(items.size(), MAX_ITEMS);
        for (int i = 0; i < n; i++) {
            NewsItem item = items.get(i);
            sb.append(i + 1).append(". ").append(item.title);
            if (item.summary != null && item.summary.length() > 0) {
                String summary = item.summary;
                if (summary.length() > MAX_SUMMARY) {
                    summary = summary.substring(0, MAX_SUMMARY) + "...";
                }
                sb.append(" - ").append(summary);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    // Pollinations 的 OpenAI 兼容接口,匿名可用但限流严格(402 时几乎瞬时返回),失败返回 null
    private static String tryAiPost(String prompt) {
        try {
            JSONObject body = new JSONObject()
                    .put("model", "openai")
                    .put("max_tokens", 700)
                    .put("messages", new JSONArray().put(
                            new JSONObject().put("role", "user").put("content", prompt)));
            byte[] data = body.toString().getBytes("UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(AI_POST_URL).openConnection();
            try {
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(60000); // 大模型生成需要时间,放宽读超时
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("User-Agent", UA);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(data);
                    os.flush();
                } finally {
                    os.close();
                }
                JSONObject json = new JSONObject(readBody(conn));
                JSONArray choices = json.optJSONArray("choices");
                if (choices == null || choices.length() == 0) {
                    return null;
                }
                JSONObject first = choices.optJSONObject(0);
                if (first == null) {
                    return null;
                }
                JSONObject message = first.optJSONObject("message");
                String content = message != null
                        ? message.optString("content", "") : first.optString("text", "");
                return content.trim().length() > 0 ? content : null;
            } finally {
                conn.disconnect();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    // AI 不可用时的兜底:结构与 AI 版一致(头条/要点/趋势),
    // 头条摘要用免费翻译接口补内容,趋势做关键词主题分析,保证点开永远有实质内容
    private static String localDigest(List<NewsItem> items, String langCode) {
        Translator translator = Translator.getInstance();
        StringBuilder sb = new StringBuilder();

        NewsItem top = items.get(0);
        String topZh = translator.peekCached(top.title);
        sb.append("【头条】\n").append(topZh != null ? topZh : top.title);
        if (top.source.length() > 0) {
            sb.append(" — ").append(top.source);
        }
        sb.append('\n');
        if (top.summary.length() > 0) {
            String summary = top.summary.length() > 160
                    ? top.summary.substring(0, 160) + "..." : top.summary;
            String summaryZh = translator.translate(summary, langCode); // 后台线程,允许联网翻译
            sb.append(summaryZh != null ? "摘要:" + summaryZh : "摘要:" + summary).append('\n');
        }

        sb.append("\n【要点】\n");
        int n = Math.min(items.size(), MAX_ITEMS);
        for (int i = 1; i < n; i++) {
            NewsItem item = items.get(i);
            String zh = translator.peekCached(item.title);
            sb.append(i + 1).append(". ").append(zh != null ? zh : item.title).append('\n');
        }

        sb.append("\n【趋势】\n").append(topicTrend(items)).append('\n');
        sb.append("\n(AI 接口暂不可用,以上由本地引擎整理分析)");
        return sb.toString();
    }

    /** 关键词主题分析:数一数今日要闻集中落在哪个议题上,给出一句趋势判断。 */
    private static String topicTrend(List<NewsItem> items) {
        String[][] topics = {
                {"AI 与大模型", "AI", "artificial intelligence", "OpenAI", "Anthropic", "GPT",
                        "Gemini", "Copilot", "chatbot", "LLM", "Claude"},
                {"芯片与硬件", "chip", "Chip", "Nvidia", "TSMC", "semiconductor", "iPhone",
                        "Apple", "data center", "hardware", "robotaxi", "Tesla"},
                {"政策与监管", "lawsuit", "sues", "antitrust", "regulator", "policy",
                        "Trump", "court", "judge", "privacy", "ban"},
                {"网络安全", "hack", "breach", "ransomware", "security", "cyber",
                        "malware", "phishing"},
        };
        int n = Math.min(items.size(), MAX_ITEMS);
        int[] hits = new int[topics.length];
        for (int i = 0; i < n; i++) {
            NewsItem item = items.get(i);
            String text = item.title + " " + item.summary;
            for (int t = 0; t < topics.length; t++) {
                for (int k = 1; k < topics[t].length; k++) {
                    if (text.contains(topics[t][k])) {
                        hits[t]++;
                        break;
                    }
                }
            }
        }
        int best = 0;
        for (int t = 1; t < hits.length; t++) {
            if (hits[t] > hits[best]) {
                best = t;
            }
        }
        if (hits[best] >= 3) {
            return "今日 " + n + " 条要闻中 " + hits[best] + " 条集中于" + topics[best][0]
                    + "领域,该议题主导今日科技头条。";
        }
        return "今日要闻主题较为分散,各领域均有覆盖,尚无单一主导议题。";
    }

    // 清理 AI 输出里的 Markdown 痕迹和开场白,保持版面干净
    private static String tidy(String text) {
        String t = text.replace("\r\n", "\n").trim()
                .replace("**", "").replace("###", "").replace("##", "");
        int start = t.indexOf('【');
        if (start > 0 && start < 60) { // 截掉"好的,以下是早报:"之类的引导语
            t = t.substring(start);
        }
        t = stripInlineSectionMarks(t); // 小模型爱把【头条】标记复读进正文,剥掉
        if (t.length() > 2200) {
            t = t.substring(0, 2200);
        }
        return t;
    }

    /** 只保留独占一行的小节标记,行内出现的【头条】/【要点】/【趋势】一律删掉。 */
    private static String stripInlineSectionMarks(String text) {
        StringBuilder sb = new StringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            boolean header = line.length() > 2 && line.charAt(0) == '【'
                    && line.charAt(line.length() - 1) == '】'
                    && line.indexOf('】', 1) == line.length() - 1
                    && line.indexOf('【', 1) < 0;
            if (!header) {
                line = line.replace("【头条】", "").replace("【要点】", "")
                        .replace("【趋势】", "").trim();
            }
            sb.append(line);
            if (i < lines.length - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static String readBody(HttpURLConnection conn) throws IOException {
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) {
            throw new IOException("HTTP " + code);
        }
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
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
