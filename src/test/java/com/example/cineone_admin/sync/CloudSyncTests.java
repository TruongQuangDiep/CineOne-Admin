package com.example.cineone_admin.sync;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CloudSyncTests {

    @Test
    void onlyOneFlightCanBeAdmitted() {
        var runtime = new CloudSyncRuntime(false, "", "");

        runtime.protect(
                1L, System.currentTimeMillis() + 60000);

        assertThrows(
                IllegalStateException.class,
                () -> runtime.protect(
                        2L,
                        System.currentTimeMillis() + 60000));

        runtime.run(
                1L,
                () -> assertTrue(runtime.busy(1L)));

        assertFalse(runtime.busy(1L));
    }

    @Test
    void cancellationDoesNotRunWorkOrLeaveSlotOccupied() {
        var runtime = new CloudSyncRuntime(false, "", "");

        runtime.protect(
                1L, System.currentTimeMillis() + 60000);

        runtime.cancel(1L);

        assertThrows(
                CancellationException.class,
                () -> runtime.run(
                        1L,
                        () -> fail("Must not execute")));

        assertFalse(runtime.busy(1L));

        runtime.protect(
                2L, System.currentTimeMillis() + 60000);

        runtime.discard(2L);
    }

    @Test
    void cancelledFlagSurvivesInterruptBeingCleared() {
        var runtime = new CloudSyncRuntime(false, "", "");

        runtime.protect(
                1L, System.currentTimeMillis() + 60000);

        assertThrows(
                CancellationException.class,
                () -> runtime.run(1L, () -> {
                    runtime.cancel(1L);
                    Thread.interrupted();
                    SyncExecutionGuard.check();
                }));
    }

    @Test
    void cloudModeRejectsMissingSecret() {
        assertThrows(
                IllegalStateException.class,
                () -> new CloudSyncRuntime(
                        true, "", "https://example.com"));
    }

    @Test
    void settingsDefaultOffAndReturnCopies() {
        var runtime = mock(CloudSyncRuntime.class);

        when(runtime.settings(null)).thenReturn("null");

        var store = new CloudSettingsStore(runtime);

        assertFalse(store.load().isAutoSyncEnabled());

        var copy = store.load();
        copy.setAutoSyncEnabled(true);

        assertFalse(store.load().isAutoSyncEnabled());
        verify(runtime, times(1)).settings(null);
    }

    @Test
    void failedRemoteSaveDoesNotChangeCachedSettings() {
        var runtime = mock(CloudSyncRuntime.class);

        when(runtime.settings(null)).thenReturn("null");

        var store = new CloudSettingsStore(runtime);

        var dto = store.load();
        dto.setAutoSyncEnabled(true);

        when(runtime.settings(argThat(s -> s != null)))
                .thenThrow(new IllegalStateException());

        assertThrows(
                IllegalStateException.class,
                () -> store.save(dto));

        assertFalse(store.load().isAutoSyncEnabled());
    }
}
