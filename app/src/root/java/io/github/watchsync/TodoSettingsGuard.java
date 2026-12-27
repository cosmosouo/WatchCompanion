package io.github.watchsync;

final class TodoSettingsGuard {
    private final ThreadLocal<Boolean> handlingNotesSettings = new ThreadLocal<>();

    interface Handler {
        Object proceed() throws Throwable;
    }

    Object receive(boolean notes, Object message, Handler handler) throws Throwable {
        Boolean previous = handlingNotesSettings.get();
        handlingNotesSettings.set(notes && "setting_item".equals(message));
        try {
            return handler.proceed();
        } finally {
            if (previous == null) handlingNotesSettings.remove();
            else handlingNotesSettings.set(previous);
        }
    }

    boolean isEcho(Object targets) {
        return targets == null && Boolean.TRUE.equals(handlingNotesSettings.get());
    }
}
