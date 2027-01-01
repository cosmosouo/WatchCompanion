package cn.watchcompanion.toolbox;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.widget.LinearLayout;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class DiagnosticReport {
    static final int CREATE_DOCUMENT = 33;
    private static final int MAX_EVENTS = 80;
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT);
    private static final DateTimeFormatter FILENAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);

    private DiagnosticReport() {}

    private static SharedPreferences log(Context context) {
        return context.getSharedPreferences("app_diagnostics", Context.MODE_PRIVATE);
    }

    static synchronized void record(Context context, String event) {
        SharedPreferences prefs = log(context);
        String previous = prefs.getString("events", "");
        if (eventCount(previous) >= MAX_EVENTS) previous = previous.substring(previous.indexOf('\n') + 1);
        String line = TIMESTAMP.format(LocalDateTime.now()) + " app/" + event + "\n";
        prefs.edit().putString("events", previous + line).apply();
    }

    private static int eventCount(String events) {
        return events.isEmpty() ? 0 : events.split("\n").length;
    }

    private static synchronized void clear(Context context) {
        log(context).edit().clear().apply();
        EditionCapabilities.clearSyncDiagnostics();
    }

    static String text(Context context) {
        String events = log(context).getString("events", "");
        return "WatchCompanion " + BuildConfig.VERSION_NAME + (BuildConfig.IS_ROOT_EDITION ? " Root" : " Lite")
                + " · Android API " + Build.VERSION.SDK_INT + "\n" + events + EditionCapabilities.syncDiagnostics(context);
    }

    static void save(Context context, Uri target) throws IOException {
        if (target == null || !ContentResolver.SCHEME_CONTENT.equals(target.getScheme())) {
            throw new IOException("Invalid document destination");
        }
        byte[] bytes = text(context).getBytes(StandardCharsets.UTF_8);
        try (OutputStream stream = context.getContentResolver().openOutputStream(target, "wt")) {
            if (stream == null) throw new IOException("Document unavailable");
            stream.write(bytes);
        }
    }

    static void addEntry(MainActivity activity, LinearLayout card, CompanionUi ui, int syncCount) {
        int count = eventCount(log(activity).getString("events", "")) + syncCount;
        String summary = count == 0 ? ui.tr("暂无诊断记录") : String.format(Locale.ROOT, ui.tr("%d 条记录 · 支持导出 TXT"), count);
        ui.linkRow(card, R.drawable.ic_file, ui.tr("诊断日志"), summary,
                () -> show(activity, ui));
    }

    static void show(MainActivity activity, CompanionUi ui) {
        UiOverlays.BottomSheet sheet = ui.sheet(ui.tr("诊断日志"));
        String report = text(activity);
        sheet.body.addView(ui.type(ui.tr("遇到问题时，可复制或导出本应用的日志。日志仅保存在本机，分享前请检查内容。"), 13, ui.muted, 400));
        ui.gap(sheet.body, DesignTokens.SPACE_3);
        sheet.body.addView(ui.button(ui.tr("导出日志"), R.drawable.ic_file, true, () -> {
            String name = "WatchCompanion-" + BuildConfig.FLAVOR + "-" + FILENAME.format(LocalDateTime.now()) + ".txt";
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/plain").putExtra(Intent.EXTRA_TITLE, name);
            try {
                activity.startActivityForResult(create, CREATE_DOCUMENT);
            } catch (RuntimeException unavailable) {
                activity.toast(ui.tr("无法打开文件选择器，请尝试复制日志"));
            }
        }), CompanionUi.MATCH, CompanionUi.WRAP);
        ui.gap(sheet.body, DesignTokens.SPACE_2);
        LinearLayout secondaryRow = ui.row();
        sheet.body.addView(secondaryRow, CompanionUi.MATCH, CompanionUi.WRAP);
        ui.weight(secondaryRow, ui.button(ui.tr("复制诊断日志"), 0, false, () -> {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("WatchCompanion Diagnostics", report));
                activity.toast(ui.tr("已复制诊断日志到剪贴板"));
            }
        }));
        ui.gap(secondaryRow, DesignTokens.SPACE_2);
        ui.weight(secondaryRow, ui.controls.ghostButton(ui.tr("清空日志"), R.drawable.ic_close, () ->
                ui.modal(ui.tr("清空诊断日志"), ui.tr("将清除本应用记录的所有诊断事件，且无法恢复。"))
                        .negative(ui.tr("取消"), null)
                        .positive(ui.tr("确认清空"), () -> {
                            clear(activity);
                            sheet.dialog.dismiss();
                            activity.refreshUi();
                            activity.toast(ui.tr("已清空诊断日志"));
                        })
                        .show()));
        ui.gap(sheet.body, DesignTokens.SPACE_3);
        LinearLayout preview = ui.panel(ui.subtle, ui.border, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
        android.widget.TextView logView = ui.mono(report, 12, ui.ink);
        logView.setTextIsSelectable(true);
        preview.addView(logView);
        sheet.body.addView(preview, CompanionUi.MATCH, CompanionUi.WRAP);
        activity.showSheet(sheet, () -> show(activity, ui));
    }
}
