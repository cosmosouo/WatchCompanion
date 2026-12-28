package cn.watchcompanion.toolbox;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox")
public class DiagnosticReportTest {
    @Test public void exportsBoundedUtf8ReportToSelectedDocument() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        Uri destination = Uri.parse("content://documents/report.txt");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        shadowOf(context.getContentResolver()).registerOutputStream(destination, output);
        for (int index = 0; index <= 80; index++) DiagnosticReport.record(context, "测试 #" + index);
        DiagnosticReport.save(context, destination);
        String saved = output.toString(StandardCharsets.UTF_8.name());
        assertEquals(DiagnosticReport.text(context), saved);
        assertTrue(saved.contains(BuildConfig.VERSION_NAME));
        assertTrue(saved.contains("测试 #80"));
        assertFalse(saved.contains("测试 #0"));
        assertThrows(IOException.class, () -> DiagnosticReport.save(context, null));
        assertThrows(IOException.class, () -> DiagnosticReport.save(context, Uri.parse("file:///test")));
    }
}
