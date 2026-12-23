package cn.watchcompanion.toolbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.util.LruCache;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Loads official app icons for the App Updates screen:
 * 1. Installed packages: directly from Android PackageManager (instant, offline, exact).
 * 2. Uninstalled packages: cached official store icons (captured during checks or quietly prefetched).
 * 3. Fallback: keeps the existing vector tile when offline or unavailable.
 */
final class AppIcons {
    private static final String PREF_ICON_URL_PREFIX = "iconUrl.";
    private static final String CACHE_DIR_NAME = "app_icons";
    private static final long CACHE_TTL_MS = 14L * 24L * 60L * 60L * 1000L;
    private static final int MAX_ICON_BYTES = 512 * 1024;
    private static final int MAX_CACHED_PX = 192;
    private static final int MAX_META_BYTES = 2 * 1024 * 1024;

    private static final Pattern META_TAG = Pattern.compile("<meta\\b[^>]{0,4096}>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile("([\\w:-]+)\\s*=\\s*([\"'])(.*?)\\2", Pattern.DOTALL);
    private static final Pattern JSON_LD = Pattern.compile(
            "<script\\b[^>]{0,512}type\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script\\s*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final LruCache<String, Bitmap> MEMORY_CACHE = new LruCache<String, Bitmap>(4 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getAllocationByteCount() / 1024);
        }
    };
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<String, CopyOnWriteArrayList<WeakReference<IconTarget>>> ACTIVE_TARGETS = new ConcurrentHashMap<>();

    private static final class IconTarget {
        final FrameLayout host;
        final String packageId;
        final int cornerRadiusPx;
        final int borderColor;

        IconTarget(FrameLayout host, String packageId, int cornerRadiusPx, int borderColor) {
            this.host = host;
            this.packageId = packageId;
            this.cornerRadiusPx = cornerRadiusPx;
            this.borderColor = borderColor;
        }
    }

    private AppIcons() {}

    static void clearMemoryCache() {
        MEMORY_CACHE.evictAll();
        IN_FLIGHT.clear();
        ACTIVE_TARGETS.clear();
    }

    static String normalizeHttpsUrl(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        if (trimmed.startsWith("//")) trimmed = "https:" + trimmed;
        else if (trimmed.regionMatches(true, 0, "http://", 0, 7)) trimmed = "https://" + trimmed.substring(7);
        try {
            URL parsed = new URL(trimmed);
            if (!"https".equalsIgnoreCase(parsed.getProtocol()) || parsed.getHost().isEmpty() || parsed.getUserInfo() != null) {
                return "";
            }
            return parsed.toString();
        } catch (IOException ignored) {
            return "";
        }
    }

    static void rememberIconUrl(Context context, String packageId, String rawUrl) {
        if (context == null || packageId == null || packageId.isEmpty()) return;
        String normalized = normalizeHttpsUrl(rawUrl);
        if (normalized.isEmpty()) return;
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences("watch", Context.MODE_PRIVATE);
        String key = PREF_ICON_URL_PREFIX + packageId;
        if (!normalized.equals(prefs.getString(key, ""))) {
            prefs.edit().putString(key, normalized).apply();
        }
    }

    static void bind(Context context, PackageManager pm, FrameLayout host, String packageId,
                     PackageInfo local, int sizePx, int cornerRadiusPx, int borderColor,
                     ExecutorService workers, Handler main) {
        if (host == null || packageId == null || packageId.isEmpty()) return;
        host.setTag(packageId);
        IconTarget target = new IconTarget(host, packageId, cornerRadiusPx, borderColor);
        CopyOnWriteArrayList<WeakReference<IconTarget>> list =
                ACTIVE_TARGETS.computeIfAbsent(packageId, ignored -> new CopyOnWriteArrayList<>());
        list.removeIf(ref -> {
            IconTarget existing = ref.get();
            return existing == null || existing.host == null || existing.host == host;
        });
        list.add(new WeakReference<>(target));

        if (local != null && local.applicationInfo != null && pm != null) {
            Bitmap installedBitmap = loadInstalledBitmap(pm, local, sizePx);
            if (installedBitmap != null) {
                applyBitmap(host, installedBitmap, cornerRadiusPx, borderColor, false);
                return;
            }
        }

        Bitmap cached = MEMORY_CACHE.get(remoteKey(packageId));
        if (cached != null) {
            applyBitmap(host, cached, cornerRadiusPx, borderColor, false);
            return;
        }

        if (context == null || workers == null || main == null) return;
        Context appContext = context.getApplicationContext();
        File diskFile = cacheFile(appContext, packageId);
        if (diskFile.isFile() && diskFile.length() > 0) {
            workers.execute(() -> {
                Bitmap diskBitmap = decodeDiskFile(diskFile);
                if (diskBitmap != null) {
                    MEMORY_CACHE.put(remoteKey(packageId), diskBitmap);
                    deliverToTarget(packageId, diskBitmap, main);
                }
                if (diskBitmap == null || isExpired(diskFile)) {
                    scheduleRemoteFetch(appContext, packageId, workers, main);
                }
            });
            return;
        }
        scheduleRemoteFetch(appContext, packageId, workers, main);
    }

    static void refreshFromRememberedUrl(Context context, String packageId, PackageInfo local,
                                         ExecutorService workers, Handler main) {
        if (local != null || context == null || packageId == null || packageId.isEmpty() || workers == null || main == null) {
            return;
        }
        if (MEMORY_CACHE.get(remoteKey(packageId)) != null) return;
        scheduleRemoteFetch(context.getApplicationContext(), packageId, workers, main);
    }

    static Bitmap loadInstalledBitmap(PackageManager pm, PackageInfo local, int targetPx) {
        if (pm == null || local == null || local.applicationInfo == null) return null;
        int px = Math.max(48, Math.min(targetPx, MAX_CACHED_PX));
        String key = local.packageName + "@" + local.getLongVersionCode() + ":" + px;
        Bitmap cached = MEMORY_CACHE.get(key);
        if (cached != null) return cached;
        try {
            Drawable icon = local.applicationInfo.loadIcon(pm);
            if (icon == null) return null;
            Bitmap rendered = renderDrawableToSquareBitmap(icon, px);
            if (rendered != null) {
                MEMORY_CACHE.put(key, rendered);
            }
            return rendered;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static Bitmap renderDrawableToSquareBitmap(Drawable drawable, int sizePx) {
        if (drawable == null || sizePx <= 0) return null;
        Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) drawable;
            Drawable bg = adaptive.getBackground();
            Drawable fg = adaptive.getForeground();
            if (bg != null && fg != null) {
                // Adaptive icons use a 108dp canvas with a 72dp visible viewport (18dp bleed each side = size/4).
                int bleed = Math.round(sizePx * 0.25f);
                int left = -bleed;
                int top = -bleed;
                int right = sizePx + bleed;
                int bottom = sizePx + bleed;
                drawWithRestoredBounds(bg, canvas, left, top, right, bottom);
                drawWithRestoredBounds(fg, canvas, left, top, right, bottom);
                return bitmap;
            }
        }
        drawWithRestoredBounds(drawable, canvas, 0, 0, sizePx, sizePx);
        return bitmap;
    }

    private static void drawWithRestoredBounds(Drawable drawable, Canvas canvas, int left, int top, int right, int bottom) {
        Rect previous = new Rect(drawable.getBounds());
        try {
            drawable.setBounds(left, top, right, bottom);
            drawable.draw(canvas);
        } finally {
            drawable.setBounds(previous);
        }
    }

    private static void applyBitmap(FrameLayout host, Bitmap bitmap, int cornerRadiusPx, int borderColor, boolean animate) {
        if (host == null || bitmap == null) return;
        host.removeAllViews();
        host.setBackground(null);
        host.setClipToOutline(true);
        host.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadiusPx);
            }
        });
        ImageView image = new ImageView(host.getContext());
        image.setImageBitmap(bitmap);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (animate) {
            image.setAlpha(0f);
        }
        host.addView(image, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (borderColor != 0) {
            GradientDrawable frame = new GradientDrawable();
            frame.setColor(Color.TRANSPARENT);
            frame.setCornerRadius(cornerRadiusPx);
            frame.setStroke(1, borderColor);
            host.setForeground(frame);
        } else {
            host.setForeground(null);
        }
        if (animate) {
            image.animate().alpha(1f).setDuration(150).start();
        }
    }

    private static void scheduleRemoteFetch(Context appContext, String packageId, ExecutorService workers, Handler main) {
        if (isUnitTestEnvironment()) return;
        if (!IN_FLIGHT.add(packageId)) return;
        workers.execute(() -> {
            try {
                Bitmap fetched = fetchRemoteIcon(appContext, packageId);
                if (fetched != null) {
                    MEMORY_CACHE.put(remoteKey(packageId), fetched);
                    saveDiskFile(cacheFile(appContext, packageId), fetched);
                    deliverToTarget(packageId, fetched, main);
                }
            } catch (Throwable ignored) {
                // Fallback vector tile stays visible when offline or store metadata is unavailable.
            } finally {
                IN_FLIGHT.remove(packageId);
            }
        });
    }

    private static void deliverToTarget(String packageId, Bitmap bitmap, Handler main) {
        main.post(() -> {
            CopyOnWriteArrayList<WeakReference<IconTarget>> list = ACTIVE_TARGETS.get(packageId);
            if (list == null) return;
            for (WeakReference<IconTarget> ref : list) {
                IconTarget target = ref.get();
                if (target == null || target.host == null) {
                    list.remove(ref);
                    continue;
                }
                if (!packageId.equals(target.host.getTag()) || !target.host.isAttachedToWindow()) {
                    continue;
                }
                applyBitmap(target.host, bitmap, target.cornerRadiusPx, target.borderColor, true);
            }
        });
    }

    private static Bitmap fetchRemoteIcon(Context appContext, String packageId) {
        SharedPreferences prefs = appContext.getSharedPreferences("watch", Context.MODE_PRIVATE);
        String remembered = normalizeHttpsUrl(prefs.getString(PREF_ICON_URL_PREFIX + packageId, ""));
        if (!remembered.isEmpty()) {
            Bitmap fromSaved = downloadBitmap(remembered);
            if (fromSaved != null) return fromSaved;
        }

        String tencentIcon = resolveTencentIconUrl(packageId);
        if (!tencentIcon.isEmpty()) {
            rememberIconUrl(appContext, packageId, tencentIcon);
            Bitmap bitmap = downloadBitmap(tencentIcon);
            if (bitmap != null) return bitmap;
        }

        String galaxyIcon = resolveGalaxyListingIconUrl(packageId);
        if (!galaxyIcon.isEmpty()) {
            rememberIconUrl(appContext, packageId, galaxyIcon);
            Bitmap bitmap = downloadBitmap(galaxyIcon);
            if (bitmap != null) return bitmap;
        }

        if (AptoideStore.supports(packageId)) {
            String aptoideIcon = resolveAptoideIconUrl(packageId);
            if (!aptoideIcon.isEmpty()) {
                rememberIconUrl(appContext, packageId, aptoideIcon);
                Bitmap bitmap = downloadBitmap(aptoideIcon);
                if (bitmap != null) return bitmap;
            }
        }
        return null;
    }

    private static String resolveTencentIconUrl(String packageId) {
        try {
            String payload = new JSONObject().put("packagename", packageId).toString();
            String body = httpPost(TencentStore.DETAIL, "application/json", payload, MAX_META_BYTES);
            JSONObject root = new JSONObject(body);
            if (root.optInt("ret", -1) != 0) return "";
            JSONObject records = root.optJSONObject("app_detail_records");
            JSONObject item = records == null ? null : records.optJSONObject(packageId);
            if (item == null) return "";
            JSONObject appInfo = item.optJSONObject("app_info");
            JSONObject apkData = item.optJSONObject("apk_all_data");
            String url = extractJsonIcon(appInfo, "icon_url", "icon", "app_icon");
            if (url.isEmpty()) url = extractJsonIcon(apkData, "icon_url", "icon");
            return normalizeHttpsUrl(url);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String resolveGalaxyListingIconUrl(String packageId) {
        try {
            String html = httpGetText(Catalog.Store.GALAXY.page(packageId), MAX_META_BYTES);
            return extractListingIconUrl(html);
        } catch (Exception ignored) {
            return "";
        }
    }

    static String extractListingIconUrl(String html) {
        if (html == null || html.isEmpty()) return "";
        Matcher meta = META_TAG.matcher(html);
        while (meta.find()) {
            String tag = meta.group();
            String property = htmlAttribute(tag, "property");
            if ("og:image".equalsIgnoreCase(property)) {
                String candidate = normalizeHttpsUrl(htmlAttribute(tag, "content"));
                if (!candidate.isEmpty()) return candidate;
            }
        }
        Matcher schemas = JSON_LD.matcher(html);
        while (schemas.find()) {
            try {
                JSONObject schema = new JSONObject(schemas.group(1));
                String type = schema.optString("@type", "");
                if (!"SoftwareApplication".equalsIgnoreCase(type) && !"MobileApplication".equalsIgnoreCase(type)) continue;
                String image = schema.optString("image", "");
                String candidate = normalizeHttpsUrl(image);
                if (!candidate.isEmpty()) return candidate;
            } catch (JSONException ignored) {
            }
        }
        return "";
    }

    private static String htmlAttribute(String tag, String key) {
        Matcher matcher = ATTR.matcher(tag);
        while (matcher.find()) {
            if (key.equalsIgnoreCase(matcher.group(1))) {
                return StoreListing.decode(matcher.group(3)).trim();
            }
        }
        return "";
    }

    private static String resolveAptoideIconUrl(String packageId) {
        try {
            String body = httpGetText(Catalog.Store.APTOIDE.page(packageId), MAX_META_BYTES);
            JSONObject root = new JSONObject(body);
            JSONObject data = root.getJSONObject("nodes").getJSONObject("meta").getJSONObject("data");
            if (!packageId.equals(data.optString("package"))) return "";
            return normalizeHttpsUrl(data.optString("icon", ""));
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String extractJsonIcon(JSONObject obj, String... fields) {
        if (obj == null) return "";
        for (String field : fields) {
            if (!obj.isNull(field)) {
                String value = obj.optString(field, "").trim();
                if (!value.isEmpty()) return value;
            }
        }
        return "";
    }

    private static Bitmap downloadBitmap(String rawUrl) {
        String url = normalizeHttpsUrl(rawUrl);
        if (url.isEmpty()) return null;
        try {
            byte[] bytes = httpGetBytes(url, MAX_ICON_BYTES);
            Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) return null;
            if (decoded.getWidth() > MAX_CACHED_PX || decoded.getHeight() > MAX_CACHED_PX) {
                float scale = Math.min((float) MAX_CACHED_PX / decoded.getWidth(), (float) MAX_CACHED_PX / decoded.getHeight());
                int targetW = Math.max(1, Math.round(decoded.getWidth() * scale));
                int targetH = Math.max(1, Math.round(decoded.getHeight() * scale));
                Bitmap scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true);
                if (scaled != decoded) decoded.recycle();
                return scaled;
            }
            return decoded;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] httpGetBytes(String address, int limit) throws IOException {
        URL url = new URL(address);
        for (int redirect = 0; redirect < 5; redirect++) {
            if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("HTTPS required");
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/135.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            try {
                int status = conn.getResponseCode();
                if (status == 200) return readBytes(conn, limit);
                String next = conn.getHeaderField("Location");
                if (status < 300 || status >= 400 || next == null) throw new IOException("HTTP " + status);
                url = new URL(url, next);
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    private static String httpGetText(String address, int limit) throws IOException {
        return new String(httpGetBytes(address, limit), StandardCharsets.UTF_8);
    }

    private static String httpPost(String address, String contentType, String body, int limit) throws IOException {
        URL url = new URL(address);
        if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("HTTPS required");
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", contentType + "; charset=UTF-8");
            conn.setRequestProperty("User-Agent", "WatchCompanion/2.0 (Android)");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bytes);
            }
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("HTTP " + status);
            return new String(readBytes(conn, limit), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readBytes(HttpsURLConnection conn, int limit) throws IOException {
        try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (out.size() + read > limit) throw new IOException("Response too large");
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static Bitmap decodeDiskFile(File file) {
        try {
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            return bitmap != null && bitmap.getWidth() > 0 && bitmap.getHeight() > 0 ? bitmap : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static void saveDiskFile(File target, Bitmap bitmap) {
        File dir = target.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
        File temp = new File(dir, target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                out.flush();
                if (!temp.renameTo(target)) {
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                    //noinspection ResultOfMethodCallIgnored
                    temp.renameTo(target);
                }
            } else {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        } catch (IOException ignored) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    private static File cacheFile(Context appContext, String packageId) {
        String safeName = packageId.replaceAll("[^a-zA-Z0-9._-]", "_");
        return new File(new File(appContext.getCacheDir(), CACHE_DIR_NAME), safeName + ".png");
    }

    private static boolean isExpired(File file) {
        long age = System.currentTimeMillis() - file.lastModified();
        return age < 0 || age > CACHE_TTL_MS;
    }

    private static String remoteKey(String packageId) {
        return packageId + "@remote";
    }

    private static boolean isUnitTestEnvironment() {
        String fingerprint = Build.FINGERPRINT;
        return fingerprint != null && fingerprint.toLowerCase(Locale.ROOT).contains("robolectric");
    }
}
