package cn.watchcompanion.toolbox;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLHandshakeException;
import org.junit.Test;
import static cn.watchcompanion.toolbox.I18n.Language.*;
import static cn.watchcompanion.toolbox.NetworkErrors.message;
import static org.junit.Assert.*;

public class NetworkErrorsTest {
    @Test public void networkExceptionsAreRecognizedInsideSafeWrappers() {
        IOException wrapped = new IOException("Google Play 文件不可用", new SocketTimeoutException("https://cdn.example.org/?token=private"));
        assertEquals("网络请求超时，请重试", message(wrapped, ZH_CN));
        assertEquals(message(new UnknownHostException(), ZH_CN), message(new ConnectException(), ZH_CN));
        assertTrue(message(new SSLHandshakeException("failed"), ZH_CN).contains("安全连接"));
        assertTrue(message(wrapped, EN).contains("timed out"));
        assertTrue(message(wrapped, ZH_TW).contains("網路"));
        assertTrue(message(wrapped, ZH_HK).contains("網絡"));
    }

    @Test public void distinguishesServerErrorsRateLimitsAndUnavailableFiles() {
        assertTrue(message(new NetworkErrors.HttpFailure(503), ZH_CN).contains("来源暂时不可用"));
        assertTrue(message(new NetworkErrors.HttpFailure(429), ZH_CN).contains("频繁"));
        assertTrue(message(new NetworkErrors.HttpFailure(404), ZH_CN).contains("切换来源"));
        assertTrue(message(new NetworkErrors.HttpFailure(504), EN).contains("HTTP 504"));
    }

    @Test public void hidesTemporaryAddressesAndPreservesVerificationErrors() {
        String expected = "文件摘要不匹配，请重新检查更新";
        assertEquals(expected, message(new IOException(expected), ZH_CN));
        for (String detail : new String[]{"GET https://example.org/private", "Authorization: private",
                "Cookie: private", "access_token=private", "path?signature=private", "https%3A%2F%2Fprivate"}) {
            assertFalse(message(new IOException(detail), ZH_CN).contains("private"));
        }
        assertEquals("请求失败，请重试或切换来源", message(new IOException(), ZH_CN));
    }
}
