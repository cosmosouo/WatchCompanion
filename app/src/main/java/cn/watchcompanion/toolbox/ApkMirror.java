package cn.watchcompanion.toolbox;

import android.app.Dialog;
import android.net.Uri;
import android.view.Gravity;
import android.view.Window;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiChrome;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.function.Consumer;

/** Manual selection only. The site handles its own version picker and any browser verification. */
final class ApkMirror {
    static String path(String id) {
        String samsung = "samsung-electronics-co-ltd/";
        switch (id) {
            case Catalog.WEAR: return samsung + "samsung-gear/";
            case Catalog.HEALTH: return samsung + "s-health/";
            case Catalog.OS: return "google-inc/wear-os-by-google-china/";
            case Catalog.HEALTH_SERVICE: return samsung + Uri.encode("三星健康数据同步插件").toLowerCase(Locale.ROOT) + "/";
            case Catalog.MONITOR: return samsung + "samsung-health-monitor-2/";
            case Catalog.SMART_SWITCH: return samsung + "smart-switch/";
            case Catalog.SAMSUNG_PAY: return samsung + "samsung-pay-watch-plug-in/";
            default: throw new IllegalArgumentException("未收录此应用");
        }
    }

    static boolean allowed(String address) {
        if (address == null || address.length() > 8192) return false;
        try {
            URI uri = URI.create(address);
            String host = uri.getHost();
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getRawUserInfo() == null
                    && (uri.getPort() == -1 || uri.getPort() == 443) && host != null
                    && (host.equalsIgnoreCase("apkmirror.com") || host.toLowerCase(Locale.ROOT).endsWith(".apkmirror.com"));
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    static boolean singleApk(String url, String disposition, String type) {
        if (!allowed(url)) return false;
        String path = URI.create(url).getPath().toLowerCase(Locale.ROOT);
        String header = disposition == null ? "" : disposition.toLowerCase(Locale.ROOT);
        String mime = type == null ? "" : type.toLowerCase(Locale.ROOT).split(";", 2)[0].trim();
        if (path.matches(".*\\.(apkm|xapk|apks|zip)$") || header.matches(".*\\.(apkm|xapk|apks|zip)\\b.*")) return false;
        if (ApkProvider.TYPE.equals(mime)) return true;
        if (!mime.isEmpty() && !"application/octet-stream".equals(mime)) return false;
        return path.endsWith(".apk") || header.matches(".*\\.apk(?:[\"';\\s]|$).*");
    }

    static Dialog show(CompanionUi ui, String id, Consumer<Catalog.Release> download, Runnable pickFile) {
        Dialog dialog = new Dialog(ui.context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout body = ui.column();
        body.setBackgroundColor(ui.elevated);
        UiChrome.applySafeInsets(body, 0, 0, 0, 0);
        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        ui.controls.pad(header, DesignTokens.SPACE_3, DesignTokens.SPACE_2, DesignTokens.SPACE_2, DesignTokens.SPACE_2);
        body.addView(header);
        WebView browser = new WebView(ui.context);
        Runnable back = () -> {
            if (browser.canGoBack()) browser.goBack();
            else dialog.dismiss();
        };
        header.addView(ui.button("返回", 0, false, back));
        ui.gap(header, DesignTokens.SPACE_3);
        ui.weight(header, ui.type("APKMirror · " + Catalog.title(id), 16, ui.ink, 600));
        header.addView(ui.iconButton(R.drawable.ic_close, "关闭", dialog::dismiss));
        ui.rule(body);
        LinearLayout hintWrap = ui.column();
        hintWrap.setBackgroundColor(ui.subtle);
        ui.pad(hintWrap, DesignTokens.SPACE_4, DesignTokens.SPACE_2);
        TextView hint = ui.type("选择手机版的 Download APK。网页验证由网站提供，支持单个完整 APK。", 13, ui.muted, 400);
        hintWrap.addView(hint);
        body.addView(hintWrap);
        ui.rule(body);
        body.addView(browser, new LinearLayout.LayoutParams(CompanionUi.MATCH, 0, 1));
        ui.rule(body);
        LinearLayout actions = ui.row();
        ui.pad(actions, DesignTokens.SPACE_4, DesignTokens.SPACE_2);
        actions.addView(ui.button("刷新", 0, false, browser::reload));
        ui.gap(actions, DesignTokens.SPACE_3);
        actions.addView(ui.button("从文件选择 APK", R.drawable.ic_file, false, () -> {
            dialog.dismiss();
            pickFile.run();
        }));
        body.addView(actions);
        dialog.setContentView(body);
        dialog.setOnKeyListener((d, key, event) -> {
            if (key != android.view.KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) back.run();
            return true;
        });
        WebSettings settings = browser.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame() && !allowed(request.getUrl().toString());
            }
        });
        browser.setDownloadListener((url, agent, disposition, type, size) -> {
            if (!dialog.isShowing()) return;
            if (!singleApk(url, disposition, type)) {
                hint.setText("请选择 Download APK。APKM、XAPK 和其他分包需要专用安装流程。");
                hint.setTextColor(ui.warning);
                hintWrap.setBackgroundColor(ui.warningSoft);
                return;
            }
            try {
                Catalog.Release file = Catalog.Release.fromApkMirror(id, url, size);
                String sizeLabel = size > 0 ? "（" + Math.round(size / 1048576.0) + " MB）" : "";
                ui.modal("从 APKMirror 下载" + sizeLabel,
                                Catalog.title(id) + "\n" + id + "\n\n下载后由助手核对包名、版本和签名。")
                        .negative("取消", null)
                        .positive("下载", () -> {
                            if (!dialog.isShowing()) return;
                            dialog.dismiss();
                            download.accept(file);
                        })
                        .show();
            } catch (IOException invalid) {
                hint.setText(invalid.getMessage());
                hint.setTextColor(ui.warning);
                hintWrap.setBackgroundColor(ui.warningSoft);
            }
        });
        dialog.setOnDismissListener(ignored -> {
            browser.stopLoading();
            body.removeView(browser);
            browser.destroy();
        });
        dialog.show();
        dialog.getWindow().setLayout(CompanionUi.MATCH, CompanionUi.MATCH);
        browser.loadUrl(Catalog.Store.APKMIRROR.page(id));
        return dialog;
    }
}
