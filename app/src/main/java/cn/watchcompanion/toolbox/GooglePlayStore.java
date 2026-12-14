package cn.watchcompanion.toolbox;

import android.content.Context;
import com.aurora.gplayapi.NoopPlayLogger;
import com.aurora.gplayapi.PlayClient;
import com.aurora.gplayapi.PlayException;
import com.aurora.gplayapi.android.NativeDeviceProperties;
import com.aurora.gplayapi.device.DeviceProfile;
import com.aurora.gplayapi.device.DeviceRegistry;
import com.aurora.gplayapi.engine.OkHttpEngine;
import com.aurora.gplayapi.model.App;
import com.aurora.gplayapi.model.Delivery;
import com.aurora.gplayapi.model.ItemFields;
import com.aurora.gplayapi.session.DefaultPlaySessions;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import okhttp3.OkHttpClient;

final class GooglePlayStore {
    private static PlayClient client;
    private static Locale clientLocale;

    private static synchronized PlayClient client(Context context) throws IOException {
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        if (client != null && locale.equals(clientLocale)) return client;
        try {
            DeviceProfile device = DeviceRegistry.INSTANCE.parse("phone", NativeDeviceProperties.INSTANCE.read(context.getApplicationContext()));
            OkHttpEngine http = new OkHttpEngine(new OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).build());
            DefaultPlaySessions sessions = new DefaultPlaySessions(http, device, locale, Collections.emptyList(), null, NoopPlayLogger.INSTANCE);
            client = new PlayClient(http, sessions, NoopPlayLogger.INSTANCE);
            clientLocale = locale;
            return client;
        } catch (RuntimeException | LinkageError invalid) { throw new IOException("无法读取本机的 Google Play 设备配置"); }
    }

    static Catalog.Release lookup(Context context, String id) throws IOException {
        App app = details(context, id);
        if (!id.equals(app.getPackageName()) || app.getVersionCode() <= 0) throw new IOException("Google Play 未提供此包名的适配版本");
        if (!app.isFree() || app.getOfferType() <= 0) throw new IOException("Google Play 未提供可匿名下载的免费版本");
        long code = app.getVersionCode();
        String name = app.getVersionName();
        int offer = app.getOfferType();
        return Catalog.Release.onDownload(name, code, app.getSize(), () -> {
            Delivery delivery = files(context, id, code, offer);
            if (delivery.getVersionCode() != code) throw new IOException("Google Play 返回的版本已变化，请重新检查");
            return Catalog.Release.play(name, code, PlayFiles.from(delivery));
        });
    }
    static App details(Context context, String id) throws IOException {
        PlayClient play = client(context);
        return call(c -> play.getApps().details(id, ItemFields.Companion.getFULL(), null, c));
    }
    static Delivery files(Context context, String id, long code, int offer) throws IOException {
        PlayClient play = client(context);
        return call(c -> play.getDelivery().resolveDelivery(id, code, offer, null, null, null, Collections.emptyList(), null, null, c));
    }

    private interface Request<T> { Object invoke(Continuation<? super T> continuation); }
    private static <T> T call(Request<T> request) throws IOException {
        try { return BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) -> request.invoke(continuation)); }
        catch (Exception error) {
            if (error instanceof InterruptedException) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Google Play 请求已中止"); }
            if (error instanceof PlayException.NotFound || error instanceof PlayException.AppRemoved) throw new IOException("Google Play 未收录此包名，或该应用已下架");
            if (error instanceof PlayException.AppNotSupported) throw new IOException("Google Play 未向当前设备或地区提供此版本");
            if (error instanceof PlayException.AppNotPurchased || error instanceof PlayException.Unauthorized || error instanceof PlayException.RequiresAccount) throw new IOException("Google Play 未向本次匿名会话提供此应用");
            if (error instanceof PlayException.RateLimited) throw new IOException("Google Play 请求过于频繁，请稍后重试");
            if (error instanceof PlayException.NoFilesAvailable) throw new IOException("Google Play 暂未提供可下载的文件");
            if (error instanceof java.net.SocketTimeoutException || error instanceof java.net.UnknownHostException || error instanceof java.net.ConnectException) throw new IOException("未能连接 Google Play 官方服务器");
            throw new IOException("未能从 Google Play 取得数据，请检查网络或切换来源");
        }
    }
}
