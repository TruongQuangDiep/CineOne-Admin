package com.example.cineone_admin.sync;

import com.example.cineone_admin.controller.SyncHistoryController;
import com.example.cineone_admin.controller.api.InternalSyncController;
import com.example.cineone_admin.entity.DataProvider;
import com.example.cineone_admin.service.*;
import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ManualQueueTests {
    final String key="00000000-0000-4000-8000-000000000001";
    ProviderService providers;
    CinemaSyncAdapterFactory adapters;
    SyncLogService logs;
    CinemaSyncService sync;
    TaskExecutor executor;
    CloudSyncRuntime runtime;
    ManualSyncService manual;
    @BeforeEach void setup(){
        providers=mock(ProviderService.class);adapters=mock(CinemaSyncAdapterFactory.class);
        logs=mock(SyncLogService.class);sync=mock(CinemaSyncService.class);executor=mock(TaskExecutor.class);
        runtime=mock(CloudSyncRuntime.class);manual=new ManualSyncService(providers,adapters,logs,sync,executor);
        ReflectionTestUtils.setField(manual,"runtime",runtime);
        var provider=new DataProvider();provider.setProviderId(7L);provider.setCode("CGV");provider.setName("CGV");provider.setStatus("ACTIVE");
        when(providers.get(7L)).thenReturn(provider);when(adapters.supports("CGV")).thenReturn(true);
    }
    @Test void enqueueDoesNotReserveSqlOrExecuteImport(){
        Map<String,Object> ticket=Map.of("queueId",key,"status","QUEUED");
        when(runtime.enqueue(7L,"CGV",key)).thenReturn(ticket);
        assertEquals(ticket,manual.enqueue(7L,key));
        verifyNoInteractions(logs,sync,executor);
    }
    @Test void invalidClientKeyNeverReachesWorker(){
        assertThrows(ResponseStatusException.class,()->manual.enqueue(7L,"invalid"));
        verifyNoInteractions(runtime,logs,sync,executor);
    }
    @Test void ambiguousResponseReturnsServiceUnavailableRatherThanFalseAcceptance(){
        when(runtime.enqueue(7L,"CGV",key)).thenThrow(new IllegalStateException());
        assertEquals(503,assertThrows(ResponseStatusException.class,()->manual.enqueue(7L,key)).getStatusCode().value());
    }
    @Test void onlineControllerReturnsQueueTicketInsteadOfStartingImport(){
        var service=mock(ManualSyncService.class);when(service.cloudQueueEnabled()).thenReturn(true);
        when(service.enqueue(7L,key)).thenReturn(Map.of("queueId",key,"status","QUEUED"));
        var controller=new SyncHistoryController(mock(SyncHistoryService.class),service);
        var response=controller.start(7L,key);assertEquals(202,response.getStatusCode().value());
        assertEquals(key,response.getBody().get("queueId"));verify(service,never()).start(anyLong());
    }
    @Test void localControllerPreservesOriginalLogIdResponse(){
        var service=mock(ManualSyncService.class);when(service.start(7L)).thenReturn(99L);
        var controller=new SyncHistoryController(mock(SyncHistoryService.class),service);
        assertEquals(99L,controller.start(7L,null).getBody().get("id"));
        verify(service,never()).enqueue(anyLong(),any());
    }
    @Test void internalManualStartDoesNotCheckAutomaticSettings(){
        var service=mock(ManualSyncService.class);var settings=mock(SystemSettingsService.class);
        long deadline=System.currentTimeMillis()+60000;
        when(service.startForWorker(7L,"manual:"+key,deadline)).thenReturn(new ManualSyncService.Start(99L,true));
        var controller=new InternalSyncController(service,mock(SyncHistoryService.class),settings,runtime,logs);
        var response=controller.manualStart(new InternalSyncController.StartRequest(7L,"manual:"+key,deadline));
        assertEquals(99L,response.getBody().id());verifyNoInteractions(settings);
    }
    @Test void automaticStartStillHonorsDisabledSettings(){
        var settings=mock(SystemSettingsService.class);var config=new SystemSettingsDTO();config.setAutoSyncEnabled(false);
        when(settings.getSettings()).thenReturn(config);
        var controller=new InternalSyncController(manual,mock(SyncHistoryService.class),settings,runtime,logs);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->controller.start(
                new InternalSyncController.StartRequest(7L,"auto:2026-12-13:7",System.currentTimeMillis()+60000)))
                .getStatusCode().value());
    }
}
