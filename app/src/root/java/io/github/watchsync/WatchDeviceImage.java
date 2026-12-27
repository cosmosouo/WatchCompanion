package io.github.watchsync;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import cn.watchcompanion.toolbox.R;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Pattern;

final class WatchDeviceImage {
    static final String REQUEST = "device-list-image";
    private static final Uri BASE = Uri.withAppendedPath(SyncProvider.URI, "watch-image");
    private static final Uri WATCH7 = Uri.withAppendedPath(BASE, "watch7.png");
    private static final Uri PRODUCT_IMAGE = new Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
            .authority(WatchPlugins.WATCH7).appendPath("drawable").appendPath("watch7_silver_zs").build();
    private static final Uri GENERIC = Uri.withAppendedPath(BASE, "round.png");
    private static final Pattern SERIES_7 = Pattern.compile("^(?:Galaxy Watch *7(?![0-9])|SM-L3[01][05])",
        Pattern.CASE_INSENSITIVE);
    private static final int SIZE = 330;

    private WatchDeviceImage() { }

    static Uri uriFor(String name) {
        return name != null && SERIES_7.matcher(name.trim()).find() ? WATCH7 : GENERIC;
    }

    static boolean supports(Uri uri) {
        return WATCH7.equals(uri) || GENERIC.equals(uri);
    }

    static void ensureReadable(Context context, String name, int pid, int uid) {
        Uri uri = uriFor(name);
        int read = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        try {
            if (context.checkUriPermission(uri, pid, uid, read) != PackageManager.PERMISSION_GRANTED) {
                context.grantUriPermission(Config.XIAOMI_HEALTH, uri, read);
            }
        } catch (RuntimeException failure) {
            Log.w("WatchSync", "Unable to renew watch device image access", failure);
        }
    }

    static Bitmap load(Context context, Uri uri) {
        if (WATCH7.equals(uri) && Config.trustedForSync(Config.info(context, WatchPlugins.WATCH7), WatchPlugins.WATCH7)) {
            try (InputStream stream = context.getContentResolver().openInputStream(PRODUCT_IMAGE)) {
                Bitmap product = BitmapFactory.decodeStream(stream);
                if (product != null) return product;
            } catch (IOException | RuntimeException ignored) { }
        }
        Drawable watch = context.getDrawable(R.drawable.watch_device);
        Bitmap fallback = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        watch.setBounds(0, 0, SIZE, SIZE);
        watch.draw(new Canvas(fallback));
        return fallback;
    }

    static void write(Context context, Uri uri, ParcelFileDescriptor pipe) {
        try (var output = new ParcelFileDescriptor.AutoCloseOutputStream(pipe)) {
            load(context, uri).compress(Bitmap.CompressFormat.PNG, 100, output);
        } catch (IOException | RuntimeException failure) {
            Log.d("WatchSync", "Unable to deliver watch device image", failure);
        }
    }
}
