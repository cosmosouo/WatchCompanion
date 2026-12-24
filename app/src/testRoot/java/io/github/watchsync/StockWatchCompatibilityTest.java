package io.github.watchsync;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StockWatchCompatibilityTest {
    @Test public void groupsOnlyPhotosWithAUsableBucketAndKeepsNewestCover() {
        var index = new GalleryAlbums.Index();
        index.add("42", "Camera", "/DCIM/Camera/a.jpg", 13, 4);
        index.add("42", "Camera", "/DCIM/Camera/b.jpg", 10, 5);
        index.add("42", "Camera", "/DCIM/Camera/c.jpg", 11, 5);
        index.add("-8", null, "/Pictures/Screenshots/a.png", 20, 3);
        index.add(null, "Unknown", null, 24, 8);
        var albums = index.albums();
        assertEquals(2, albums.size());
        assertEquals("SAGalleryLocalAlbum:42", albums.get(0).id());
        assertEquals("/DCIM/Camera/c.jpg", albums.get(0).cover());
        assertEquals(11L, albums.get(0).imageId());
        assertEquals(3, albums.get(0).count());
        assertEquals("Screenshots", albums.get(1).title());
    }

    @Test public void requestsPhotoAccessOnlyWhenNoAuthorizedPhotosAreAvailable() {
        String images = "android.permission.READ_MEDIA_IMAGES";
        String selected = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED";
        assertArrayEquals(new String[]{images}, GalleryAlbums.photoPermissionRequest(33, permission -> false));
        assertArrayEquals(new String[]{images, selected}, GalleryAlbums.photoPermissionRequest(34, permission -> false));
        assertArrayEquals(new String[0], GalleryAlbums.photoPermissionRequest(34, images::equals));
        assertArrayEquals(new String[0], GalleryAlbums.photoPermissionRequest(34, selected::equals));
    }

    @Test public void publishesWeatherOnlyToOneWatchAndKeepsTheExistingOwner() {
        assertEquals("watch-a", WeatherBridge.weatherTarget(java.util.Set.of("watch-a"), null, null));
        assertNull(WeatherBridge.weatherTarget(java.util.Set.of(), null, null));
        assertNull(WeatherBridge.weatherTarget(java.util.Set.of("watch-a", "watch-b"), null, "watch-a"));
        assertNull(WeatherBridge.weatherTarget(java.util.Set.of("watch-b"), "watch-a", null));
        assertNull(WeatherBridge.weatherTarget(java.util.Set.of("watch-a"), "watch-a", "watch-b"));
    }

    @Test public void unchangedForecastRenewsQueuedStatusWithoutResending() {
        var reports = new java.util.ArrayList<String>();
        assertTrue(WeatherBridge.reportUnchangedForecast("same", "same", false, reports::add));
        assertEquals(java.util.List.of("weather_queued"), reports);
        assertFalse(WeatherBridge.reportUnchangedForecast("same", "old", false, reports::add));
        assertFalse(WeatherBridge.reportUnchangedForecast("same", null, false, reports::add));
        assertFalse(WeatherBridge.reportUnchangedForecast("same", "same", true, reports::add));
        assertEquals(1, reports.size());
    }

    @Test public void returnsWeatherFallbackOnlyForCurrentLocationWithoutPhoneWeather() {
        String location = "weather_message_add_current_location";
        assertTrue(WeatherBridge.needsLocationFallback(false, false, location, ""));
        assertFalse(WeatherBridge.needsLocationFallback(false, true, location, ""));
        assertFalse(WeatherBridge.needsLocationFallback(true, false, location, ""));
        assertFalse(WeatherBridge.needsLocationFallback(false, false, location, "city"));
        assertFalse(WeatherBridge.needsLocationFallback(false, false, "weather_message_refresh", ""));
    }

    @Test public void matchesHyperOsWeatherProviderByNameOrAuthority() {
        assertTrue(XiaomiWeather.matchesWeatherProvider("com.miui.weather2.providers.WeatherProvider", null));
        assertTrue(XiaomiWeather.matchesWeatherProvider("miui.hyperos.NativeContentProvider", "weather;weatherinfo"));
        assertTrue(XiaomiWeather.matchesWeatherProvider("miui.hyperos.NativeContentProvider", "weather"));
        assertFalse(XiaomiWeather.matchesWeatherProvider("com.miui.weather2.providers.LocationProvider", "weather.location"));
        assertFalse(XiaomiWeather.matchesWeatherProvider(null, null));
    }

    @Test public void watchExitOnlyClosesTheCameraOpenedByThatSession() {
        assertTrue(CameraShutterBridge.isWatchCameraClose(52, 52));
        assertFalse(CameraShutterBridge.isWatchCameraClose(0, 52));
        assertFalse(CameraShutterBridge.isWatchCameraClose(52, 51));
        assertFalse(CameraShutterBridge.isWatchCameraClose(52, 0));

        assertEquals(101L, CameraShutterBridge.resolveWatchOpenedSession(0L, false, 101L, false));
        assertEquals(0L, CameraShutterBridge.resolveWatchOpenedSession(0L, false, 0L, false));
        assertEquals(0L, CameraShutterBridge.resolveWatchOpenedSession(0L, false, 101L, true));
        assertEquals(202L, CameraShutterBridge.resolveWatchOpenedSession(101L, true, 202L, true));
        assertEquals(0L, CameraShutterBridge.resolveWatchOpenedSession(101L, true, 0L, true));

        assertTrue(StockWatchCamera.shouldCloseRecentlyEndedSession("watch-1", "watch-1", 52L, 1_000L, 1_500L));
        assertFalse(StockWatchCamera.shouldCloseRecentlyEndedSession("watch-2", "watch-1", 52L, 1_000L, 1_500L));
        assertFalse(StockWatchCamera.shouldCloseRecentlyEndedSession("watch-1", "watch-1", 0L, 1_000L, 1_500L));
        assertFalse(StockWatchCamera.shouldCloseRecentlyEndedSession(
            "watch-1", "watch-1", 52L, 1_000L, 1_000L + StockWatchCamera.RECENT_TERMINATE_WINDOW_MS + 1L));
    }

    @Test public void transientCaptureInterruptionsDoNotTerminateActiveStreamingPreview() {
        assertFalse(BluetoothCameraPreview.shouldTerminateOnTransientCaptureError(true, true, 100, 15));
        assertTrue(BluetoothCameraPreview.shouldTerminateOnTransientCaptureError(true, false, 15, 15));
        assertFalse(BluetoothCameraPreview.shouldTerminateOnTransientCaptureError(true, false, 14, 15));
        assertTrue(BluetoothCameraPreview.shouldTerminateOnTransientCaptureError(false, true, 15, 15));
        assertFalse(BluetoothCameraPreview.shouldTerminateOnTransientCaptureError(false, true, 14, 15));

        assertEquals(0L, BluetoothCameraPreview.nextFrameTimestampUs(-1L, 1_000L, 0L));
        assertEquals(500L, BluetoothCameraPreview.nextFrameTimestampUs(1_000L, 1_500L, 0L));
        assertEquals(501L, BluetoothCameraPreview.nextFrameTimestampUs(1_000L, 1_200L, 500L));

        assertEquals(30L, BluetoothCameraPreview.nextSampleDelayMs(1_000L, 1_020L, 50L));
        assertEquals(0L, BluetoothCameraPreview.nextSampleDelayMs(1_000L, 1_080L, 50L));
        assertEquals(50L, BluetoothCameraPreview.nextSampleDelayMs(0L, 1_020L, 50L));

        byte[] payload = new byte[]{0x00, 0x00, 0x00, 0x01, 0x65, 0x11, 0x22};
        byte[] header = CameraPreviewWire.frameHeader(payload, true, 123_456L, 7);
        byte[] packet = CameraPreviewWire.framePacket(payload, true, 123_456L, 7);
        assertEquals(header.length + payload.length, packet.length);
        assertArrayEquals(header, java.util.Arrays.copyOfRange(packet, 0, header.length));
        assertArrayEquals(payload, java.util.Arrays.copyOfRange(packet, header.length, packet.length));
    }

    @Test public void enablesWatchCameraControllerWhenCameraCategoryIsActiveWithoutBluetoothPreview() throws Exception {
        assertTrue(StockWatchCamera.shouldEnableWatchController(true));
        assertFalse(StockWatchCamera.shouldEnableWatchController(false));
        assertEquals("watch-1", StockWatchCamera.selectAdvertiseTarget(
            java.util.Set.of("watch-1"), java.util.Set.of(), java.util.Set.of()));
        assertEquals("watch-1", StockWatchCamera.selectAdvertiseTarget(
            java.util.Set.of("watch-1"), java.util.Set.of("watch-1"), java.util.Set.of()));
        assertEquals("watch-2", StockWatchCamera.selectAdvertiseTarget(
            java.util.Set.of("watch-1", "watch-2"), java.util.Set.of(), java.util.Set.of("watch-2")));
        assertNull(StockWatchCamera.selectAdvertiseTarget(
            java.util.Set.of("watch-1", "watch-2"), java.util.Set.of(), java.util.Set.of()));

        assertTrue(StockWatchCamera.shouldBlockStockDisable(false));
        assertFalse(StockWatchCamera.shouldBlockStockDisable(true));

        org.json.JSONObject enablePayload = new org.json.JSONObject(
            StockWatchCamera.buildWatchAppEnablePayload(StockWatchCamera.WATCH_CAMERA_PACKAGE));
        assertEquals("app_enable", enablePayload.getString("msgId"));
        assertEquals(1, enablePayload.getInt("msgType"));
        org.json.JSONObject data = enablePayload.getJSONObject("data");
        assertTrue(data.getBoolean("requestEnableStatus"));
        assertEquals(StockWatchCamera.WATCH_CAMERA_PACKAGE, data.getString("packageName"));
        assertEquals("", data.getString("className"));

        org.json.JSONObject withClass = new org.json.JSONObject(
            StockWatchCamera.buildWatchAppEnablePayload(
                StockWatchCamera.WATCH_CAMERA_PACKAGE,
                "com.samsung.android.watch.cameracontroller.ui.preview.PreviewActivity"));
        assertEquals("com.samsung.android.watch.cameracontroller.ui.preview.PreviewActivity",
            withClass.getJSONObject("data").getString("className"));

        org.json.JSONObject listReq = new org.json.JSONObject(StockWatchCamera.buildWatchAppsListRequestPayload());
        assertEquals("wappslist", listReq.getString("msgId"));
        assertEquals(0, listReq.getInt("msgType"));

        String appsJson = "[{\"packageName\":\"com.samsung.android.watch.cameracontroller\","
            + "\"className\":\"com.samsung.android.watch.cameracontroller.CameraControllerActivity\"},"
            + "{\"packageName\":\"com.samsung.android.messaging\","
            + "\"className\":\"com.samsung.android.messaging.ui.MainActivity\"}]";
        assertEquals("com.samsung.android.watch.cameracontroller.CameraControllerActivity",
            StockWatchCamera.findWatchAppClassName(appsJson, StockWatchCamera.WATCH_CAMERA_PACKAGE));
        assertEquals("com.samsung.android.messaging.ui.MainActivity",
            StockWatchCamera.findWatchAppClassName(appsJson, ShmCompat.SAMSUNG_MESSAGES_PACKAGE));
        assertNull(StockWatchCamera.findWatchAppClassName(appsJson, "com.example.missing"));

        assertEquals(
            java.util.List.of("com.samsung.android.watch.cameracontroller.PreviewActivity"),
            StockWatchCamera.enableClassNamesForPackage(
                StockWatchCamera.WATCH_CAMERA_PACKAGE,
                "com.samsung.android.watch.cameracontroller.PreviewActivity"));
        assertTrue(StockWatchCamera.enableClassNamesForPackage(StockWatchCamera.WATCH_CAMERA_PACKAGE, null)
            .contains("com.samsung.android.watch.cameracontroller.PreviewActivity"));
        assertEquals(
            java.util.List.of("com.samsung.android.messaging.ui.MainActivity"),
            StockWatchCamera.enableClassNamesForPackage(
                ShmCompat.SAMSUNG_MESSAGES_PACKAGE, "com.samsung.android.messaging.ui.MainActivity"));
        assertEquals(
            java.util.List.of("com.samsung.android.messaging.ui.MainActivity"),
            StockWatchCamera.enableClassNamesForPackage(ShmCompat.SAMSUNG_MESSAGES_PACKAGE, null));

        String enabledResp = "{\"msgId\":\"app_enable\",\"msgType\":3,\"data\":"
            + "{\"packageName\":\"com.samsung.android.watch.cameracontroller\",\"isEnabled\":true}}";
        String disabledResp = "{\"msgId\":\"app_enable\",\"msgType\":3,\"data\":"
            + "{\"packageName\":\"com.samsung.android.watch.cameracontroller\",\"isEnabled\":false}}";
        assertTrue(StockWatchCamera.isWatchAppEnabledResponse(enabledResp, StockWatchCamera.WATCH_CAMERA_PACKAGE));
        assertFalse(StockWatchCamera.isWatchAppEnabledResponse(disabledResp, StockWatchCamera.WATCH_CAMERA_PACKAGE));
        assertFalse(StockWatchCamera.isWatchAppEnabledResponse(enabledResp, ShmCompat.SAMSUNG_MESSAGES_PACKAGE));
    }

    @Test public void patchesShmSleepCapabilityAndPluginCapabilityExchangeForCameraAndMessages() throws Exception {
        assertEquals(ShmCompat.CAPABILITY_ECG, ShmCompat.remapSleepCapability(ShmCompat.CAPABILITY_SLEEP));
        assertEquals("capability_bp", ShmCompat.remapSleepCapability("capability_bp"));
        assertEquals(ShmCompat.CAPABILITY_ECG, ShmCompat.remapSleepCapability(ShmCompat.CAPABILITY_ECG));
        assertNull(ShmCompat.remapSleepCapability(null));

        assertTrue(ShmCompat.isNonSamsungHost("Xiaomi"));
        assertTrue(ShmCompat.isNonSamsungHost(""));
        assertTrue(ShmCompat.isNonSamsungHost(null));
        assertFalse(ShmCompat.isNonSamsungHost("samsung"));
        assertFalse(ShmCompat.isNonSamsungHost("Samsung"));

        assertFalse(ShmCompat.shouldSpoofPluginVendor(false, false, false));
        assertTrue(ShmCompat.shouldSpoofPluginVendor(true, false, false));
        assertTrue(ShmCompat.shouldSpoofPluginVendor(false, true, false));
        assertTrue(ShmCompat.shouldSpoofPluginVendor(false, false, true));
        assertTrue(ShmCompat.shouldSpoofPluginVendor(false, false, false, true));
        assertFalse(ShmCompat.shouldSpoofPluginVendor(false, false, false, false));
        assertTrue(ShmCompat.shouldSpoofDefaultSmsCapability(true));
        assertFalse(ShmCompat.shouldSpoofDefaultSmsCapability(false));
        assertTrue(ShmCompat.shouldSpoofDefaultSmsCapability(false, true));
        assertFalse(ShmCompat.shouldSpoofDefaultSmsCapability(false, false));

        assertTrue(MessagesBridge.shouldProtectWatchMessagesApp(true, false));
        assertTrue(MessagesBridge.shouldProtectWatchMessagesApp(false, true));
        assertFalse(MessagesBridge.shouldProtectWatchMessagesApp(false, false));

        long now = 1_796_600_000_000L;
        long sevenDaysAgo = now - MessagesBridge.INITIAL_SMS_BACKFILL_MS;
        assertEquals(sevenDaysAgo, MessagesBridge.resolveSmsQueryTime(now - 60_000L, now));
        assertEquals(sevenDaysAgo, MessagesBridge.resolveSmsQueryTime(0L, now));
        assertEquals(sevenDaysAgo - 86_400_000L,
            MessagesBridge.resolveSmsQueryTime(sevenDaysAgo - 86_400_000L, now));

        assertFalse(StockWatchCamera.shouldRestartStaleSession("request-camera-start", "", 500L));
        assertTrue(StockWatchCamera.shouldRestartStaleSession("request-camera-start", "", 3_000L));
        assertFalse(StockWatchCamera.shouldRestartStaleSession("request-camera-start", "streaming", 10_000L));
        assertTrue(StockWatchCamera.shouldStartPreviewOnCommand("notify-camera-controller-app-resumed"));
        assertTrue(StockWatchCamera.shouldStartPreviewOnCommand("notify-camera-controller-app-launched"));
        assertTrue(StockWatchCamera.shouldStartPreviewOnCommand("request-camera-start"));
        assertFalse(StockWatchCamera.shouldStartPreviewOnCommand("notify-camera-controller-app-paused"));
        assertFalse(StockWatchCamera.shouldRestartStaleSession("notify-app-version", "", 500L));
        assertTrue(StockWatchCamera.shouldRestartStaleSession("notify-app-version", "streaming", 4_000L));

        var data = new java.util.HashMap<Object, Object>();
        data.put("vender", "Xiaomi");
        data.put("csc", "null");
        data.put("modelNumber", "M610BB");
        data.put("defaultAppMessage", "com.android.mms");
        ShmCompat.patchCapabilityExchangeData(data, true, false);
        assertEquals("samsung", data.get("vender"));
        assertEquals("CHC", data.get("csc"));
        assertEquals("SM-S928B", data.get("modelNumber"));
        assertEquals("com.android.mms", data.get("defaultAppMessage"));

        ShmCompat.patchCapabilityExchangeData(data, true, true);
        assertEquals("samsung", data.get("vender"));
        assertEquals("CHC", data.get("csc"));
        assertEquals(ShmCompat.SAMSUNG_MESSAGES_PACKAGE, data.get("defaultAppMessage"));

        org.json.JSONObject smsReq = new org.json.JSONObject()
            .put("status", false)
            .put("preloaded", false)
            .put("enable", false)
            .put("packageName", "com.android.mms")
            .put("isNeedToChangeAppTray", false);
        MessagesBridge.patchDefaultSmsRequestJson(smsReq, false);
        assertFalse(smsReq.getBoolean("preloaded"));
        assertEquals("com.android.mms", smsReq.getString("packageName"));

        MessagesBridge.patchDefaultSmsRequestJson(smsReq, true);
        assertTrue(smsReq.getBoolean("status"));
        assertTrue(smsReq.getBoolean("preloaded"));
        assertTrue(smsReq.getBoolean("enable"));
        assertEquals(ShmCompat.SAMSUNG_MESSAGES_PACKAGE, smsReq.getString("packageName"));
        assertTrue(smsReq.getBoolean("isNeedToChangeAppTray"));
    }

    @Test public void detectsWatchAppEnableRejectionAndKeystoreFailuresAndFallbackRows() throws Exception {
        String rejectedTopLevel = "{\"msgId\":\"app_enable\",\"msgType\":3,\"result\":-1,\"reason\":-2,\"data\":"
            + "{\"packageName\":\"com.samsung.android.watch.cameracontroller\",\"isEnabled\":false}}";
        String rejectedNested = "{\"msgId\":\"app_enable\",\"msgType\":3,\"data\":"
            + "{\"packageName\":\"com.samsung.android.watch.cameracontroller\",\"result\":-1,\"reason\":-2}}";
        String accepted = "{\"msgId\":\"app_enable\",\"msgType\":3,\"data\":"
            + "{\"packageName\":\"com.samsung.android.watch.cameracontroller\",\"isEnabled\":true,\"result\":0}}";
        assertTrue(StockWatchCamera.isWatchAppEnableRejectedResponse(rejectedTopLevel, StockWatchCamera.WATCH_CAMERA_PACKAGE));
        assertTrue(StockWatchCamera.isWatchAppEnableRejectedResponse(rejectedNested, StockWatchCamera.WATCH_CAMERA_PACKAGE));
        assertFalse(StockWatchCamera.isWatchAppEnableRejectedResponse(accepted, StockWatchCamera.WATCH_CAMERA_PACKAGE));
        assertFalse(StockWatchCamera.isWatchAppEnableRejectedResponse(rejectedTopLevel, ShmCompat.SAMSUNG_MESSAGES_PACKAGE));

        assertTrue(ShmCompat.isKeystoreDecryptFailure(new javax.crypto.AEADBadTagException("MAC failed")));
        assertTrue(ShmCompat.isKeystoreDecryptFailure(
            new RuntimeException("wrap", new javax.crypto.AEADBadTagException("Keystore code: -30"))));
        assertFalse(ShmCompat.isKeystoreDecryptFailure(new IllegalStateException("unrelated error")));

        java.io.File tempRoot = java.nio.file.Files.createTempDirectory("shm-keystore-test").toFile();
        java.io.File dbDir = new java.io.File(tempRoot, "databases");
        assertTrue(dbDir.mkdirs());
        java.io.File mainDb = new java.io.File(dbDir, "RoomSHealthMonitor.db");
        java.io.File walDb = new java.io.File(dbDir, "RoomSHealthMonitor.db-wal");
        java.io.File otherFile = new java.io.File(dbDir, "other.db");
        assertTrue(mainDb.createNewFile());
        assertTrue(walDb.createNewFile());
        assertTrue(otherFile.createNewFile());
        assertTrue(ShmCompat.quarantineUnreadableDatabases(dbDir, 123456L));
        java.io.File backupDir = new java.io.File(tempRoot, "databases_keystore_backup_123456");
        assertFalse(mainDb.exists());
        assertFalse(walDb.exists());
        assertTrue(new java.io.File(backupDir, "RoomSHealthMonitor.db").exists());
        assertTrue(new java.io.File(backupDir, "RoomSHealthMonitor.db-wal").exists());
        assertTrue(otherFile.exists());
    }
}
