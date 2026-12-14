package com.example.cineone_admin.sync;

import com.example.cineone_admin.dto.sync.SyncRequestDTO;
import com.example.cineone_admin.enums.*;
import com.example.cineone_admin.service.ProviderService;

import java.util.*;

import org.springframework.beans.factory.annotation.*;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ManualSyncService {

    private final ProviderService providers;
    private final CinemaSyncAdapterFactory adapters;
    private final SyncLogService logs;
    private final CinemaSyncService sync;
    private final TaskExecutor executor;

    @Autowired
    private CloudSyncRuntime runtime;

    @Autowired(required = false)
    private SyncStartupRecovery recovery;

    public ManualSyncService(
            ProviderService providers,
            CinemaSyncAdapterFactory adapters,
            SyncLogService logs,
            CinemaSyncService sync,
            @Qualifier("manualSyncExecutor") TaskExecutor executor) {

        this.providers = providers;
        this.adapters = adapters;
        this.logs = logs;
        this.sync = sync;
        this.executor = executor;
    }

    public record Start(Long id, boolean created) {
    }

    public boolean cloudQueueEnabled() { return runtime.enabled(); }

    public Map<String,Object> enqueue(Long providerId,String requestKey) {
        var provider=providers.get(providerId);
        if(!"ACTIVE".equals(provider.getStatus()) || !adapters.supports(provider.getCode()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Nhà cung cấp chưa hỗ trợ đồng bộ.");
        if(requestKey==null || !requestKey.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mã yêu cầu không hợp lệ.");
        try { return runtime.enqueue(providerId,Objects.requireNonNullElse(provider.getName(),"Nhà cung cấp"),requestKey); }
        catch(IllegalStateException e){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Chưa xác nhận được hàng đợi. Hãy thử lại cùng yêu cầu.");}
    }

    public Map<String,Object> queueSnapshot() {
        if(!runtime.enabled())return Map.of("enabled",false,"items",List.of());
        try{return runtime.queueSnapshot();}
        catch(IllegalStateException e){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Tạm thời chưa đọc được hàng đợi.");}
    }

    public Long start(Long providerId) {
        return startForWorker(
                providerId,
                "manual:" + UUID.randomUUID(),
                System.currentTimeMillis() + 7200000
        ).id();
    }

    public Start startForWorker(
            Long providerId,
            String key,
            long deadline) {

        if (recovery != null && !recovery.ready()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Đang phục hồi trạng thái đồng bộ.");
        }

        var provider = providers.get(providerId);

        if (!"ACTIVE".equals(provider.getStatus())
                || !adapters.supports(provider.getCode())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Nhà cung cấp chưa hỗ trợ đồng bộ.");
        }

        SyncLogService.Reservation reservation;

        try {
            reservation = logs.reserve(providerId, key);

        } catch (SyncAlreadyRunningException e) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Đang có một lượt đồng bộ. Vui lòng chờ.");
        }

        Long id = reservation.id();

        if (!reservation.created()) {
            return new Start(id, false);
        }

        var request = new SyncRequestDTO(
                Set.of(
                        ProviderEntityType.CINEMA_BRAND,
                        ProviderEntityType.CINEMA,
                        ProviderEntityType.ROOM,
                        ProviderEntityType.SEAT,
                        ProviderEntityType.FNB_ITEM,
                        ProviderEntityType.SHOWTIME
                ),
                SyncMode.FULL,
                null,
                null,
                null
        );

        try {
            runtime.protect(id, deadline);

            executor.execute(() -> {
                try {
                    runtime.run(id, () -> {
                        if (logs.claim(
                                id, reservation.attempt())) {

                            sync.syncStarted(
                                    provider.getCode(),
                                    request,
                                    id);
                        }
                    });

                } catch (RuntimeException e) {
                    Thread.interrupted();
                    logs.failUnfinished(id);
                }
            });

        } catch (RuntimeException e) {
            runtime.discard(id);
            Thread.interrupted();

            logs.preparationFailed(
                    id, reservation.attempt());

            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Chưa khởi chạy được đồng bộ. Vui lòng thử lại.");
        }

        return new Start(id, true);
    }
}
