package com.example.cineone_admin.sync;

import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

public final class SyncExecutionGuard implements AutoCloseable {

    private record Limit(
            long deadline,
            BooleanSupplier cancelled
    ) {
    }

    private static final ThreadLocal<Limit> CURRENT = new ThreadLocal<>();

    private SyncExecutionGuard() {
    }

    public static SyncExecutionGuard begin(
            long deadline,
            BooleanSupplier cancelled) {

        CURRENT.set(new Limit(deadline, cancelled));
        return new SyncExecutionGuard();
    }

    public static void check() {
        var limit = CURRENT.get();

        if (limit != null
                && (limit.cancelled().getAsBoolean()
                || Thread.currentThread().isInterrupted()
                || System.currentTimeMillis() >= limit.deadline())) {

            throw new CancellationException(
                    "Đồng bộ đã hết hạn hoặc bị hủy.");
        }
    }

    @Override
    public void close() {
        CURRENT.remove();
    }
}