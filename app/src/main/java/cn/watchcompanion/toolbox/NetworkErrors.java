package cn.watchcompanion.toolbox;

import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;

final class NetworkErrors {
    private static final Pattern PRIVATE_DETAIL = Pattern.compile(
            "://|%3a%2f%2f|(?:token|signature|authorization|cookie|password|api[_-]?key)\\s*[:=]|[?&][^\\s=]+=",
            Pattern.CASE_INSENSITIVE);

    private NetworkErrors() {}

    static final class HttpFailure extends IOException {
        final int status;
        HttpFailure(int status) {
            super("HTTP " + status);
            this.status = status;
        }
    }

    static String message(Throwable failure, I18n.Language language) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 8; depth++, cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof TimeoutException) {
                return I18n.t(language, "网络请求超时，请重试");
            }
            if (cause instanceof UnknownHostException || cause instanceof SocketException) {
                return I18n.t(language, "无法连接来源，请检查网络或切换来源");
            }
            if (cause instanceof SSLException) return I18n.t(language, "无法建立安全连接，请检查网络和系统时间");
            if (cause instanceof HttpFailure http) {
                String reason = switch (http.status) {
                    case 408, 504 -> "网络请求超时，请重试";
                    case 429 -> "请求过于频繁，请稍后重试";
                    case 403, 404, 410 -> "资源不可用，请重新检查或切换来源";
                    default -> http.status >= 500 ? "来源暂时不可用，请稍后重试" : "请求失败，请重试或切换来源";
                };
                return I18n.t(language, reason) + " (HTTP " + http.status + ")";
            }
        }
        String detail = failure.getMessage();
        if (detail == null || detail.trim().isEmpty() || PRIVATE_DETAIL.matcher(detail).find()
                || failure instanceof org.json.JSONException) {
            return I18n.t(language, "请求失败，请重试或切换来源");
        }
        return I18n.t(language, detail);
    }
}
