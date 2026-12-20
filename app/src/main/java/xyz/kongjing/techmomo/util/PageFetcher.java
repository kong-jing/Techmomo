package xyz.kongjing.techmomo.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 抓取网页 HTML:带浏览器 UA、超时、大小上限,并按响应头/meta 标签识别编码。
 * 不依赖 Android,便于单独测试。
 */
public final class PageFetcher {

    private static final int CONNECT_TIMEOUT = 10000;
    private static final int READ_TIMEOUT = 20000;
    private static final int MAX_BYTES = 3 * 1024 * 1024; // 超过 3MB 视为异常,截断

    private static final Pattern META_CHARSET =
            Pattern.compile("<meta[^>]*charset\\s*=\\s*[\"']?([\\w-]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern XML_CHARSET =
            Pattern.compile("<\\?xml[^>]*encoding\\s*=\\s*[\"']([\\w-]+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0.0.0 Safari/537.36";

    private PageFetcher() {
    }

    /**
     * 下载网页并按正确编码转成字符串,HTTP 状态非 2xx 抛 IOException。
     */
    public static String fetchHtml(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " for " + url);
            }
            String contentType = conn.getContentType();
            byte[] bytes = readAll(conn.getInputStream());
            return new String(bytes, resolveCharset(contentType, bytes));
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) != -1) {
                bos.write(buffer, 0, len);
                if (bos.size() >= MAX_BYTES) {
                    break;
                }
            }
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    /**
     * 编码优先级:响应头 Content-Type > 页面 meta 标签 > UTF-8。
     */
    private static String resolveCharset(String contentType, byte[] bytes) {
        if (contentType != null) {
            Matcher m = Pattern.compile("charset\\s*=\\s*[\"']?([\\w-]+)", Pattern.CASE_INSENSITIVE)
                    .matcher(contentType);
            if (m.find()) {
                return normalizeCharset(m.group(1));
            }
        }
        if (bytes != null && bytes.length > 0) {
            int head = Math.min(bytes.length, 4096);
            String probe;
            try {
                probe = new String(bytes, 0, head, "US-ASCII");
            } catch (java.io.UnsupportedEncodingException e) {
                return "UTF-8"; // US-ASCII 必然存在,此处只是语法要求
            }
            Matcher m = XML_CHARSET.matcher(probe);
            if (m.find()) {
                return normalizeCharset(m.group(1)); // feed 常用 XML 声明声明编码(如 golem 的 ISO-8859-1)
            }
            m = META_CHARSET.matcher(probe);
            if (m.find()) {
                return normalizeCharset(m.group(1));
            }
        }
        return "UTF-8";
    }

    private static String normalizeCharset(String name) {
        String lower = name.toLowerCase();
        if ("iso-8859-1".equals(lower) || "latin1".equals(lower)) {
            return "windows-1252"; // 网页场景下两者混用,1252 覆盖更全
        }
        if ("gb2312".equals(lower) || "gbk".equals(lower)) {
            return "GBK";
        }
        return name;
    }
}
