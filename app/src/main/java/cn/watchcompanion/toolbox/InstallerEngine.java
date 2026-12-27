package cn.watchcompanion.toolbox;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Process;
import com.rosan.dhizuku.api.Dhizuku;
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.lsposed.hiddenapibypass.HiddenApiBypass;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;

/**
 * All-scenario installer engine ported from Trove:
 * - Standard system PackageInstaller
 * - Shizuku silent install (no root)
 * - Dhizuku silent install (no root, Device/Profile Owner)
 * - Root silent install (su pm install-create/write/commit)
 * - Third-party installer handoff with installed installer discovery
 */
final class InstallerEngine {
    static final String PREF_MODE = "installer.mode";
    static final String PREF_THIRD_PARTY = "installer.thirdPartyPackage";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String ACTION_INSTALL_PACKAGE = "android.intent.action.INSTALL_PACKAGE";
    private static final int INSTALL_ALLOW_DOWNGRADE = 0x00000080;
    private static final int INSTALL_REPLACE_EXISTING = 0x00000002;
    private static volatile boolean hiddenApiExempted;

    enum Mode {
        STANDARD("standard", "系统标准安装器", "使用 Android 系统 PackageInstaller 确认安装"),
        SHIZUKU("shizuku", "Shizuku 静默安装", "免 Root，通过 Shizuku 权限后台安装与回退"),
        DHIZUKU("dhizuku", "Dhizuku 静默安装", "免 Root，通过 Dhizuku 设备所有者静默安装"),
        ROOT("root", "Root 静默安装", "通过 su 调用 pm install 静默安装与降级回退"),
        THIRD_PARTY("third_party", "第三方安装器交接", "将校验后的 APK 交由已安装的第三方安装器打开");

        final String key;
        final String labelZh;
        final String summaryZh;

        Mode(String key, String labelZh, String summaryZh) {
            this.key = key;
            this.labelZh = labelZh;
            this.summaryZh = summaryZh;
        }

        static Mode fromKey(String key) {
            for (Mode mode : values()) {
                if (mode.key.equals(key)) return mode;
            }
            return STANDARD;
        }
    }

    static final class Candidate {
        final String packageName;
        final String label;
        Candidate(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    interface BinderWrapper {
        IBinder wrap(IBinder binder);
    }

    private InstallerEngine() {}

    static List<Mode> availableModes() {
        List<Mode> list = new ArrayList<>();
        for (Mode mode : Mode.values()) {
            if (mode == Mode.ROOT && !EditionCapabilities.isRootInstallerSupported()) continue;
            list.add(mode);
        }
        return list;
    }

    static Mode savedMode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE);
        Mode mode = Mode.fromKey(prefs.getString(PREF_MODE, Mode.STANDARD.key));
        if (mode == Mode.ROOT && !EditionCapabilities.isRootInstallerSupported()) {
            return Mode.STANDARD;
        }
        return mode;
    }

    static void saveMode(Context context, Mode mode) {
        Mode effective = (mode == null || (mode == Mode.ROOT && !EditionCapabilities.isRootInstallerSupported()))
                ? Mode.STANDARD : mode;
        context.getSharedPreferences("watch", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_MODE, effective.key)
                .apply();
    }

    static String savedThirdPartyPackage(Context context) {
        return context.getSharedPreferences("watch", Context.MODE_PRIVATE).getString(PREF_THIRD_PARTY, "");
    }

    static void saveThirdPartyPackage(Context context, String pkg) {
        context.getSharedPreferences("watch", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_THIRD_PARTY, pkg == null ? "" : pkg)
                .apply();
    }

    static String modeStatus(Context context, Mode mode) {
        switch (mode) {
            case STANDARD:
                return "可用";
            case SHIZUKU:
                try {
                    if (!Shizuku.pingBinder()) return "未运行";
                    if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return "已就绪";
                    return "待授权";
                } catch (Throwable ignored) {
                    return "不可用";
                }
            case DHIZUKU:
                try {
                    if (!Dhizuku.init(context.getApplicationContext())) return "未激活";
                    return Dhizuku.isPermissionGranted() ? "已就绪" : "待授权";
                } catch (Throwable ignored) {
                    return "未安装";
                }
            case ROOT:
                return EditionCapabilities.isRootInstallerSupported()
                        ? (isRootAvailable() ? "已检测到 su" : "未检测到 su")
                        : "仅 Root 版支持";
            case THIRD_PARTY:
                String selected = savedThirdPartyPackage(context);
                return selected.isEmpty() ? "未选择安装器" : selected;
            default:
                return "";
        }
    }

    static boolean isRootAvailable() {
        return EditionCapabilities.isRootAvailable();
    }

    static List<Candidate> discoverThirdPartyInstallers(Context context) {
        PackageManager pm = context.getPackageManager();
        Uri contentProbe = Uri.parse("content://" + ApkProvider.AUTH + "/installer_probe.apk");
        Uri fileProbe = Uri.parse("file:///sdcard/Download/installer_probe.apk");
        List<Intent> intents = new ArrayList<>();
        Intent genericView = new Intent(Intent.ACTION_VIEW);
        genericView.addCategory(Intent.CATEGORY_DEFAULT);
        genericView.setType(APK_MIME);
        intents.add(genericView);
        for (Uri probe : new Uri[]{contentProbe, fileProbe}) {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.addCategory(Intent.CATEGORY_DEFAULT);
            view.setDataAndType(probe, APK_MIME);
            intents.add(view);
            Intent install = new Intent(ACTION_INSTALL_PACKAGE);
            install.addCategory(Intent.CATEGORY_DEFAULT);
            install.setDataAndType(probe, APK_MIME);
            intents.add(install);
        }
        Map<String, Candidate> found = new LinkedHashMap<>();
        String self = context.getPackageName();
        for (Intent intent : intents) {
            List<ResolveInfo> resolved = queryActivities(pm, intent);
            for (ResolveInfo info : resolved) {
                if (info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || pkg.isEmpty() || self.equals(pkg) || found.containsKey(pkg)) continue;
                CharSequence labelSeq = info.loadLabel(pm);
                String label = labelSeq == null ? "" : labelSeq.toString().trim();
                found.put(pkg, new Candidate(pkg, label.isEmpty() ? pkg : label));
            }
        }
        List<Candidate> list = new ArrayList<>(found.values());
        Collections.sort(list, Comparator.comparing(c -> c.label, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    @SuppressWarnings("deprecation")
    private static List<ResolveInfo> queryActivities(PackageManager pm, Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL));
        }
        return pm.queryIntentActivities(intent, PackageManager.MATCH_ALL);
    }

    static void install(Context context, File staged, String packageId, Mode mode, boolean allowDowngrade) throws Exception {
        List<File> apks = collectApks(staged);
        switch (mode) {
            case STANDARD:
                installWithPackageInstaller(context, context.getPackageManager().getPackageInstaller(), apks, packageId, false, allowDowngrade);
                return;
            case SHIZUKU:
                installWithShizuku(context, apks, packageId, allowDowngrade);
                return;
            case DHIZUKU:
                installWithDhizuku(context, apks, packageId, allowDowngrade);
                return;
            case ROOT:
                installWithRoot(apks, allowDowngrade);
                return;
            case THIRD_PARTY:
                launchThirdPartyInstaller(context, staged, apks);
                return;
            default:
                throw new IOException("不支持的安装器模式");
        }
    }

    static List<File> collectApks(File staged) throws IOException {
        if (staged == null || !staged.exists()) throw new IOException("待安装文件不存在，请重新下载");
        if (staged.isFile()) {
            return Collections.singletonList(staged);
        }
        File[] children = staged.listFiles();
        if (children == null || children.length < 2) throw new IOException("分包暂存文件不完整，请重新下载");
        List<File> apks = new ArrayList<>();
        for (File part : children) {
            if (!part.isFile() || !part.getName().endsWith(".apk")) throw new IOException("分包暂存文件无效");
            apks.add(part);
        }
        return apks;
    }

    static void launchThirdPartyInstaller(Context context, File staged, List<File> apks) throws IOException {
        String targetPackage = savedThirdPartyPackage(context);
        if (targetPackage.isEmpty()) {
            throw new IOException("尚未选择第三方安装器，请先在安装器设置中指定");
        }
        List<Uri> uris = new ArrayList<>();
        if (staged.isFile()) {
            uris.add(ApkProvider.uri(staged.getName()));
        } else {
            for (File apk : apks) {
                uris.add(ApkProvider.splitUri(staged.getName(), apk.getName()));
            }
        }
        for (Uri uri : uris) {
            context.grantUriPermission(targetPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        if (uris.size() == 1) {
            Uri uri = uris.get(0);
            Intent[] attempts = {
                    new Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME),
                    new Intent(ACTION_INSTALL_PACKAGE).setDataAndType(uri, APK_MIME)
            };
            RuntimeException last = null;
            for (Intent intent : attempts) {
                prepareExternalIntent(context, intent, targetPackage, uris);
                try {
                    context.startActivity(intent);
                    return;
                } catch (RuntimeException e) {
                    last = e;
                }
            }
            throw new IOException(last == null ? "所选第三方安装器无法打开此 APK" : last.getMessage());
        }
        Intent splitIntent = new Intent(Intent.ACTION_SEND_MULTIPLE);
        splitIntent.setType(APK_MIME);
        splitIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));
        splitIntent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{APK_MIME});
        prepareExternalIntent(context, splitIntent, targetPackage, uris);
        try {
            context.startActivity(splitIntent);
        } catch (RuntimeException e) {
            throw new IOException("所选第三方安装器不支持分包交接：" + e.getMessage());
        }
    }

    private static void prepareExternalIntent(Context context, Intent intent, String targetPackage, List<Uri> uris) {
        intent.setPackage(targetPackage);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData clip = ClipData.newUri(context.getContentResolver(), "APK", uris.get(0));
        for (int i = 1; i < uris.size(); i++) {
            clip.addItem(new ClipData.Item(uris.get(i)));
        }
        intent.setClipData(clip);
    }

    private static void installWithShizuku(Context context, List<File> apks, String packageId, boolean allowDowngrade) throws Exception {
        if (!Shizuku.pingBinder()) {
            throw new IOException("Shizuku 服务未运行，请先启动 Shizuku");
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            CountDownLatch latch = new CountDownLatch(1);
            AtomicInteger grant = new AtomicInteger(PackageManager.PERMISSION_DENIED);
            int reqCode = 7401;
            Shizuku.OnRequestPermissionResultListener listener = (code, result) -> {
                if (code == reqCode) {
                    grant.set(result);
                    latch.countDown();
                }
            };
            Shizuku.addRequestPermissionResultListener(listener);
            try {
                Shizuku.requestPermission(reqCode);
                if (!latch.await(30, TimeUnit.SECONDS) || grant.get() != PackageManager.PERMISSION_GRANTED) {
                    throw new IOException("Shizuku 未授予静默安装权限");
                }
            } finally {
                Shizuku.removeRequestPermissionResultListener(listener);
            }
        }
        PackageInstaller privileged = createPrivilegedInstaller(ShizukuBinderWrapper::new, "com.android.shell");
        installWithPackageInstaller(context, privileged, apks, packageId, true, allowDowngrade);
    }

    private static void installWithDhizuku(Context context, List<File> apks, String packageId, boolean allowDowngrade) throws Exception {
        Context app = context.getApplicationContext();
        boolean initialized;
        try {
            initialized = Dhizuku.init(app);
        } catch (Throwable e) {
            throw new IOException("Dhizuku 不可用，请先激活其设备所有者服务");
        }
        if (!initialized) {
            throw new IOException("Dhizuku 不可用，请先激活其设备所有者服务");
        }
        if (!Dhizuku.isPermissionGranted()) {
            CountDownLatch latch = new CountDownLatch(1);
            AtomicInteger grant = new AtomicInteger(PackageManager.PERMISSION_DENIED);
            Dhizuku.requestPermission(new DhizukuRequestPermissionListener() {
                @Override public void onRequestPermission(int grantResult) {
                    grant.set(grantResult);
                    latch.countDown();
                }
            });
            if (!latch.await(20, TimeUnit.SECONDS) || grant.get() != PackageManager.PERMISSION_GRANTED) {
                throw new IOException("Dhizuku 未授权，请在 Dhizuku 中允许星表互联后重试");
            }
        }
        String owner = Dhizuku.getOwnerPackageName();
        if (owner == null || owner.isEmpty()) owner = context.getPackageName();
        PackageInstaller privileged = createPrivilegedInstaller(Dhizuku::binderWrapper, owner);
        installWithPackageInstaller(context, privileged, apks, packageId, true, allowDowngrade);
    }

    static void installWithRoot(List<File> apks, boolean allowDowngrade) throws Exception {
        EditionCapabilities.installWithRoot(apks, allowDowngrade);
    }

    private static void installWithPackageInstaller(Context context, PackageInstaller installer, List<File> apks,
                                                    String packageId, boolean silent, boolean allowDowngrade) throws Exception {
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (packageId != null && !packageId.isEmpty()) params.setAppPackageName(packageId);
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(silent
                    ? PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                    : PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        if (silent) {
            applyPrivilegedInstallFlags(params, allowDowngrade);
        }
        int sessionId = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            byte[] buffer = new byte[65536];
            for (File part : apks) {
                try (InputStream in = new FileInputStream(part);
                     OutputStream out = session.openWrite(part.getName(), 0, part.length())) {
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已中止安装准备");
                        out.write(buffer, 0, n);
                    }
                    session.fsync(out);
                }
            }
            File staged = apks.size() == 1 ? apks.get(0) : apks.get(0).getParentFile();
            Intent result = InstallResultReceiver.resultIntent(context, staged, packageId, silent);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(context, sessionId, result, flags).getIntentSender());
            committed = true;
        } finally {
            if (!committed) installer.abandonSession(sessionId);
        }
    }

    private static void ensureHiddenApiExempted() {
        if (hiddenApiExempted || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        try {
            HiddenApiBypass.addHiddenApiExemptions("");
            hiddenApiExempted = true;
        } catch (Throwable ignored) {}
    }

    @SuppressLint("PrivateApi")
    private static void applyPrivilegedInstallFlags(PackageInstaller.SessionParams params, boolean allowDowngrade) {
        ensureHiddenApiExempted();
        try {
            Field field = PackageInstaller.SessionParams.class.getDeclaredField("installFlags");
            field.setAccessible(true);
            int flags = field.getInt(params) | INSTALL_REPLACE_EXISTING;
            if (allowDowngrade) flags |= INSTALL_ALLOW_DOWNGRADE;
            field.setInt(params, flags);
        } catch (Throwable ignored) {}
    }

    @SuppressLint("PrivateApi")
    private static PackageInstaller createPrivilegedInstaller(BinderWrapper wrapper, String callerPackageName) throws Exception {
        ensureHiddenApiExempted();
        Class<?> serviceManager = Class.forName("android.os.ServiceManager");
        IBinder pmBinder = (IBinder) serviceManager.getDeclaredMethod("getService", String.class).invoke(null, "package");
        IInterface pm = asInterface("android.content.pm.IPackageManager", wrapper.wrap(pmBinder));
        Method getPi = pm.getClass().getMethod("getPackageInstaller");
        IInterface rawPi = (IInterface) getPi.invoke(pm);
        Class<?> piClass = Class.forName("android.content.pm.IPackageInstaller");
        IInterface installer = asInterface(piClass.getName(), wrapper.wrap(rawPi.asBinder()));
        IInterface wrappedPi = delegateSessions(piClass, installer, wrapper);
        int userId = Process.myUid() / 100000;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Constructor<PackageInstaller> ctor = PackageInstaller.class.getDeclaredConstructor(piClass, String.class, String.class, int.class);
            ctor.setAccessible(true);
            return ctor.newInstance(wrappedPi, callerPackageName, null, userId);
        }
        Constructor<PackageInstaller> ctor = PackageInstaller.class.getDeclaredConstructor(piClass, String.class, int.class);
        ctor.setAccessible(true);
        return ctor.newInstance(wrappedPi, callerPackageName, userId);
    }

    static IInterface delegateSessions(Class<?> installerType, IInterface installer, BinderWrapper wrapper) {
        return (IInterface) Proxy.newProxyInstance(InstallerEngine.class.getClassLoader(), new Class<?>[]{installerType},
                (proxy, method, args) -> {
                    Object result;
                    try {
                        result = method.invoke(installer, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                    if (!"openSession".equals(method.getName())) return result;
                    if (!(result instanceof IInterface session)) throw new IllegalStateException("无法打开安装会话");
                    IBinder delegated = wrapper.wrap(session.asBinder());
                    if (delegated == null) throw new IllegalStateException("安装授权已失效，请检查安装器");
                    return asInterface(method.getReturnType().getName(), delegated);
                });
    }

    private static IInterface asInterface(String interfaceName, IBinder binder) throws Exception {
        Class<?> stub = Class.forName(interfaceName + "$Stub");
        return (IInterface) stub.getDeclaredMethod("asInterface", IBinder.class).invoke(null, binder);
    }
}
