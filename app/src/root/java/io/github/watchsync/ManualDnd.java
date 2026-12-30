package io.github.watchsync;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class ManualDnd {
    enum Source { MANUAL, PROTECTED, UNKNOWN }

    private static final String CURRENT_RULES = "dumpsys notification zen | "
        + "sed -n '/^ *mConfig=ZenModeConfig/,/^manualRule=/p' | cut -c1-384 | head -c 16384";

    private ManualDnd() {}

    static boolean fresh(long sent, long now) {
        return sent > 0 && sent >= now - 15_000 && sent <= now + 5_000;
    }

    static Source inspect() {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", CURRENT_RULES).redirectErrorStream(true).start();
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) return Source.UNKNOWN;
            try (var input = process.getInputStream()) {
                return classify(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException unavailable) {
            return Source.UNKNOWN;
        } finally {
            if (process != null) process.destroyForcibly();
        }
        return Source.UNKNOWN;
    }

    static Source classify(String snapshot) {
        String[] lines = snapshot.trim().split("\n");
        if (!lines[0].equals("mConfig=ZenModeConfig[user=0")) return Source.UNKNOWN;
        boolean automaticRules = false;
        for (int index = 1; index < lines.length; index++) {
            String line = lines[index].trim();
            if (!automaticRules) {
                if (line.startsWith("hasPriorityChannels=")) continue;
                if (!line.equals("automaticRules={") && !line.equals("automaticRules={},")) return Source.UNKNOWN;
                automaticRules = true;
            } else if (line.startsWith("ZenRule[")) {
                if (!line.matches("ZenRule\\[id=[^,]+,state=STATE_FALSE,enabled=(TRUE|FALSE),conditionOverride=OVERRIDE_NONE,.*")) {
                    return Source.PROTECTED;
                }
            } else if (line.startsWith("manualRule=") && index == lines.length - 1) {
                if (!line.startsWith("manualRule=ZenRule[id=MANUAL_RULE,state=STATE_TRUE,enabled=TRUE,conditionOverride=OVERRIDE_NONE,")) {
                    return Source.PROTECTED;
                }
                return line.contains(",zenMode=ZEN_MODE_IMPORTANT_INTERRUPTIONS,conditionId=,pkg=android,")
                    && line.contains(",enabler=null,") ? Source.MANUAL : Source.PROTECTED;
            } else {
                return Source.UNKNOWN;
            }
        }
        return Source.UNKNOWN;
    }
}
