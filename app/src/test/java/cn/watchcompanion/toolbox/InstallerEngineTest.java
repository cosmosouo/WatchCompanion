package cn.watchcompanion.toolbox;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;
import com.rosan.dhizuku.api.Dhizuku;
import com.rosan.dhizuku.api.DhizukuBinderWrapper;
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class InstallerEngineTest {
    private final Class<?> installerType = Class.forName("android.content.pm.IPackageInstaller");

    public InstallerEngineTest() throws ClassNotFoundException { }

    private IInterface delegate(InvocationHandler service, InstallerEngine.BinderWrapper wrapper) {
        IInterface installer = (IInterface) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{installerType}, service);
        return InstallerEngine.delegateSessions(installerType, installer, wrapper);
    }

    private IInterface open(IInterface installer) throws Exception {
        return (IInterface) installerType.getMethod("openSession", int.class).invoke(installer, 17);
    }

    @Test public void authorizedInstallersDelegateOnlyTheOpenedSession() throws Exception {
        Binder endpoint = new Binder();
        Binder session = new Binder();
        InvocationHandler service = (proxy, method, args) -> {
            if (method.getName().equals("asBinder")) return endpoint;
            assertEquals("openSession", method.getName());
            assertEquals(17, args[0]);
            return Class.forName("android.content.pm.IPackageInstallerSession$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, session);
        };
        IInterface shizuku = delegate(service, ShizukuBinderWrapper::new);
        IInterface dhizuku = delegate(service, Dhizuku::binderWrapper);
        assertSame(endpoint, shizuku.asBinder());
        assertSame(endpoint, dhizuku.asBinder());
        assertTrue(open(shizuku).asBinder() instanceof ShizukuBinderWrapper);
        assertTrue(open(dhizuku).asBinder() instanceof DhizukuBinderWrapper);
        InvocationTargetException lost = assertThrows(InvocationTargetException.class,
                () -> open(delegate(service, binder -> null)));
        assertTrue(lost.getCause() instanceof IllegalStateException);
    }

    @Test public void permissionFailureAndDisconnectAreNotRewrappedOrRetried() {
        for (Exception reason : new Exception[]{new SecurityException(), new RemoteException()}) {
            IInterface installer = delegate((proxy, method, args) -> { throw reason; },
                    binder -> { throw new AssertionError("no session after failure"); });
            InvocationTargetException failure = assertThrows(InvocationTargetException.class, () -> open(installer));
            assertSame(reason, failure.getCause());
        }
    }

    @Test public void standardInstallerStillAcceptsSingleAndSplitFiles() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File set = Files.createTempDirectory(context.getCacheDir().toPath(), "splits").toFile();
        File base = new File(set, "base.apk");
        Files.write(base.toPath(), new byte[]{1});
        InstallerEngine.install(context, base, "sample.single", InstallerEngine.Mode.STANDARD, false);
        Files.write(new File(set, "config.en.apk").toPath(), new byte[]{2});
        InstallerEngine.install(context, set, "sample.split", InstallerEngine.Mode.STANDARD, false);
        var sessions = context.getPackageManager().getPackageInstaller().getMySessions();
        assertEquals(2, sessions.size());
        assertTrue(sessions.stream().anyMatch(info -> "sample.single".equals(info.getAppPackageName())));
        assertTrue(sessions.stream().anyMatch(info -> "sample.split".equals(info.getAppPackageName())));
    }

    @Implements(value = Shizuku.class, isInAndroidSdk = false)
    public static class ShizukuDenied {
        static Shizuku.OnRequestPermissionResultListener listener;
        @Implementation protected static boolean pingBinder() { return true; }
        @Implementation protected static int checkSelfPermission() { return PackageManager.PERMISSION_DENIED; }
        @Implementation protected static void addRequestPermissionResultListener(Shizuku.OnRequestPermissionResultListener value) {
            listener = value;
        }
        @Implementation protected static boolean removeRequestPermissionResultListener(Shizuku.OnRequestPermissionResultListener value) {
            assertSame(listener, value);
            listener = null;
            return true;
        }
        @Implementation protected static void requestPermission(int code) {
            listener.onRequestPermissionResult(code, PackageManager.PERMISSION_DENIED);
        }
    }

    @Implements(value = Dhizuku.class, isInAndroidSdk = false)
    public static class DhizukuDenied {
        @Implementation protected static boolean init(Context context) { return true; }
        @Implementation protected static boolean isPermissionGranted() { return false; }
        @Implementation protected static void requestPermission(DhizukuRequestPermissionListener listener) throws RemoteException {
            listener.onRequestPermission(PackageManager.PERMISSION_DENIED);
        }
    }

    @Test
    @Config(instrumentedPackages = {"rikka.shizuku", "com.rosan.dhizuku.api"},
            shadows = {ShizukuDenied.class, DhizukuDenied.class})
    public void denialPreservesStagingAndNeverSwitchesInstaller() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File staged = File.createTempFile("verified", ".apk", context.getCacheDir());
        for (var mode : new InstallerEngine.Mode[]{InstallerEngine.Mode.SHIZUKU, InstallerEngine.Mode.DHIZUKU}) {
            InstallerEngine.saveMode(context, mode);
            IOException denial = assertThrows(IOException.class,
                    () -> InstallerEngine.install(context, staged, "sample.denied", mode, false));
            assertTrue(denial.getMessage(), denial.getMessage().contains("未授"));
            assertSame(mode, InstallerEngine.savedMode(context));
            assertTrue(staged.isFile());
            assertTrue(context.getPackageManager().getPackageInstaller().getMySessions().isEmpty());
        }
        assertNull(ShizukuDenied.listener);
    }
}
