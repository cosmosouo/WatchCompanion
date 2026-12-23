package io.github.watchsync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class PairingBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        try { BridgeAccess.grant(context); } catch (Throwable ignored) {}
        try { PhoneDnd.restoreDeadline(context); } catch (Throwable ignored) {}
        PairingSetup.scheduleBoot(context);
    }
}
