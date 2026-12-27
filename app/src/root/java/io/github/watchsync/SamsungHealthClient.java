package io.github.watchsync;

import java.lang.reflect.Method;
import java.util.concurrent.CancellationException;

final class SamsungHealthClient {
    private static final String[] CLIENTS = {"y56", "n46"};

    private SamsungHealthClient() { }

    static Method read(ClassLoader loader, Class<?> request) throws Exception {
        ReflectiveOperationException failure = null;
        for (String client : CLIENTS) {
            try {
                return Reflect.method(Reflect.type(loader, client), "f", request, String.class);
            } catch (ReflectiveOperationException unavailable) {
                failure = unavailable;
            }
        }
        throw new NoSuchMethodException("Samsung Health read client unavailable: " + failure);
    }

    static Method insert(ClassLoader loader, Class<?> request) throws Exception {
        ReflectiveOperationException failure = null;
        for (String client : CLIENTS) {
            try {
                return Reflect.method(Reflect.type(loader, client), "e", request);
            } catch (ReflectiveOperationException unavailable) {
                failure = unavailable;
            }
        }
        throw new NoSuchMethodException("Samsung Health insert client unavailable: " + failure);
    }

    static Iterable<?> checkedRows(Object result, Method getStatus) throws ReflectiveOperationException {
        Object status = getStatus.invoke(result);
        if (Integer.valueOf(2).equals(status)) throw new CancellationException("Samsung Health read cancelled");
        if (!Integer.valueOf(1).equals(status) || !(result instanceof Iterable<?> rows)) {
            throw new IllegalStateException("Samsung Health read not available");
        }
        return rows;
    }
}
