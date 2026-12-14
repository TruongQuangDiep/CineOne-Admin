package com.example.cineone_admin.sync;

import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

@Service
public class CloudSettingsStore {

    private final CloudSyncRuntime runtime;
    private final ObjectMapper json = new ObjectMapper();

    private SystemSettingsDTO cached;

    public CloudSettingsStore(CloudSyncRuntime runtime) {
        this.runtime = runtime;
    }

    public boolean enabled() {
        return runtime.enabled();
    }

    public synchronized SystemSettingsDTO load() {
        try {
            if (cached == null) {
                cached = json.readValue(
                        runtime.settings(null),
                        SystemSettingsDTO.class);

                if (cached == null) {
                    cached = new SystemSettingsDTO();
                    cached.setAutoSyncEnabled(false);
                }
            }

            return json.convertValue(
                    cached, SystemSettingsDTO.class);

        } catch (java.io.IOException e) {
            throw new IllegalStateException(
                    "Cannot read cloud settings");
        }
    }

    public synchronized void save(SystemSettingsDTO dto) {
        try {
            runtime.settings(json.writeValueAsString(dto));

            cached = json.convertValue(
                    dto, SystemSettingsDTO.class);

        } catch (java.io.IOException e) {
            throw new IllegalStateException(
                    "Cannot save cloud settings");
        }
    }
}