package io.github.watchsync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import java.io.FileNotFoundException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WatchDeviceImageTest {
    static class Detail {
        String did;
        String name;
        String icon;
        public void setDid(String value) { did = value; }
        public void setName(String value) { name = value; }
        public void setIcon(String value) { icon = value; }
    }

    @Test public void listIdentityHasStableImageWithoutBluetoothSuffix() throws Exception {
        Detail detail = new Detail();
        var state = new XiaomiHealthDeviceList.WatchDeviceState(true, true, "Galaxy Watch7 (ABCD)", 100, "已连接");
        XiaomiHealthDeviceList.setDeviceIdentity(detail, state);
        assertEquals(XiaomiHealthDeviceList.WATCH_DID, detail.did);
        assertEquals(state.name(), detail.name);
        assertEquals(SyncProvider.URI + "/watch-image/watch7.png", detail.icon);
        assertEquals(Uri.parse(detail.icon), WatchDeviceImage.uriFor("Galaxy Watch 7"));
        assertEquals(Uri.parse(detail.icon), WatchDeviceImage.uriFor("SM-L3150"));
        assertNotEquals(Uri.parse(detail.icon), WatchDeviceImage.uriFor("Galaxy Watch6"));
    }

    @Test public void missingPluginAndUnknownModelsRenderOnTransparentBackground() {
        for (String name : new String[]{"Galaxy Watch7", "Galaxy Watch", null}) {
            Bitmap bitmap = WatchDeviceImage.load(RuntimeEnvironment.getApplication(), WatchDeviceImage.uriFor(name));
            assertEquals(bitmap.getWidth(), bitmap.getHeight());
            assertEquals(Color.TRANSPARENT, bitmap.getPixel(0, 0));
            int center = bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
            assertEquals(255, Color.alpha(center));
            assertTrue(Color.luminance(center) < 0.85f);
        }
    }

    @Test public void onlyFixedImageUrisHaveMimeTypeAndWritesAreRejected() {
        SyncProvider provider = new SyncProvider();
        Uri uri = WatchDeviceImage.uriFor("Galaxy Watch7");
        assertEquals("image/png", provider.getType(uri));
        assertEquals("image/png", provider.getType(WatchDeviceImage.uriFor(null)));
        assertNull(provider.getType(SyncProvider.WATCH_STATE_EVENT));
        assertNull(provider.getType(Uri.withAppendedPath(uri, "anything")));
        assertThrows(FileNotFoundException.class, () -> provider.openFile(uri, "rw"));
        assertThrows(FileNotFoundException.class, () -> provider.openFile(SyncProvider.URI, "r"));
    }

    @Test public void renewsOnlyRevokedReadAccessForCurrentImage() {
        var context = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            int grants;
            Uri readable;

            @Override public int checkUriPermission(Uri uri, int pid, int uid, int flags) {
                assertEquals(100, pid);
                assertEquals(10001, uid);
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, flags);
                return uri.equals(readable) ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
            }

            @Override public void grantUriPermission(String target, Uri uri, int flags) {
                assertEquals("com.mi.health", target);
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, flags);
                assertEquals(WatchDeviceImage.uriFor("Galaxy Watch7"), uri);
                readable = uri;
                grants++;
            }
        };
        WatchDeviceImage.ensureReadable(context, "Galaxy Watch7", 100, 10001);
        WatchDeviceImage.ensureReadable(context, "Galaxy Watch7 (ABCD)", 100, 10001);
        assertEquals(1, context.grants);
        context.readable = null;
        WatchDeviceImage.ensureReadable(context, "Galaxy Watch7", 100, 10001);
        assertEquals(2, context.grants);
    }
}
