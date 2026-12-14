package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.settings.SyncNotificationDTO;
import com.example.cineone_admin.dto.settings.SystemSettingsDTO;
import com.example.cineone_admin.entity.ProviderSyncLog;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.exception.ResourceNotFoundException;
import com.example.cineone_admin.repository.ProviderSyncLogRepository;
import com.example.cineone_admin.repository.UserRepository;
import com.example.cineone_admin.sync.SyncRunResult;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class SystemSettingsService {

    public static final int BCRYPT_MAX_BYTES = 72;

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Set<Integer> ALLOWED_INTERVALS = Set.of(15, 30, 60, 120, 360, SystemSettingsDTO.DAILY_AT_2AM_MODE);

    private final ProviderSyncLogRepository providerSyncLogRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .enable(SerializationFeature.INDENT_OUTPUT);

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.cineone_admin.sync.CloudSettingsStore cloudSettings;

    @Value("${cineone.settings.file:data/system-settings.json}")
    private String settingsFilePath;

    private final Object fileLock = new Object();
    private final AtomicReference<SyncNotificationDTO> latestSyncNotification = new AtomicReference<>();

    public SystemSettingsDTO getSettings() {
        if (cloudSettings != null && cloudSettings.enabled()) {
            return normalize(cloudSettings.load());
        }
        synchronized (fileLock) {
            Path path = resolveSettingsPath();
            if (!Files.exists(path)) {
                return new SystemSettingsDTO();
            }
            try {
                SystemSettingsDTO loaded = objectMapper.readValue(path.toFile(), SystemSettingsDTO.class);
                if (loaded == null) {
                    log.warn("File cấu hình {} rỗng hoặc không hợp lệ; trả về trạng thái an toàn (tắt tự động đồng bộ).", path);
                    return safeCorruptedFallback();
                }
                return normalize(loaded);
            } catch (IOException ex) {
                log.warn("Không thể đọc file cấu hình {}; tắt tự động đồng bộ để tránh tự bật lại ngoài ý muốn: {}",
                        path, ex.getMessage());
                return safeCorruptedFallback();
            }
        }
    }

    public SystemSettingsDTO saveSettings(SystemSettingsDTO incoming) {
        if (incoming == null) {
            throw new BusinessException("Dữ liệu cài đặt không hợp lệ.");
        }
        String contactEmail = incoming.getContactEmail() != null ? incoming.getContactEmail().trim() : "";
        if (contactEmail.isEmpty() || !EMAIL_PATTERN.matcher(contactEmail).matches()) {
            throw new BusinessException("Email liên hệ không đúng định dạng.");
        }
        int interval = incoming.getSyncIntervalMinutes();
        if (cloudSettings != null
                && cloudSettings.enabled()
                && interval != SystemSettingsDTO.DAILY_AT_2AM_MODE) {

            throw new BusinessException(
                    "Môi trường online chỉ hỗ trợ đồng bộ hằng ngày lúc 02:00.");
        }
        if (!ALLOWED_INTERVALS.contains(interval)) {
            throw new BusinessException("Chu kỳ đồng bộ không hợp lệ.");
        }

        synchronized (fileLock) {
            SystemSettingsDTO current = getSettings();
            current.setContactEmail(contactEmail);
            current.setAutoSyncEnabled(incoming.isAutoSyncEnabled());
            current.setSyncIntervalMinutes(interval);
            current.setNotifyOnSync(incoming.isNotifyOnSync());
            writeSettingsAtomic(current);
            return current;
        }
    }

    public void recordAutoSyncRun(LocalDateTime runAt) {
        if (cloudSettings != null && cloudSettings.enabled()) {
            if (runAt != null) {
                synchronized (fileLock) {
                    var current = getSettings();
                    current.setLastAutoSyncAt(runAt.toString());
                    writeSettingsAtomic(current);
                }
            }
            return;
        }
        if (runAt == null) {
            return;
        }
        synchronized (fileLock) {
            Path path = resolveSettingsPath();
            SystemSettingsDTO current;
            if (Files.exists(path)) {
                try {
                    current = objectMapper.readValue(path.toFile(), SystemSettingsDTO.class);
                    if (current == null) {
                        log.warn("Không thể ghi lastAutoSyncAt vì file cấu hình {} bị rỗng/hỏng.", path);
                        throw new BusinessException("File cấu hình hệ thống rỗng hoặc không hợp lệ.");
                    }
                    current = normalize(current);
                } catch (IOException ex) {
                    log.warn("Không thể ghi lastAutoSyncAt vì file cấu hình {} bị hỏng: {}", path, ex.getMessage());
                    throw new BusinessException("Không thể đọc file cấu hình hệ thống bị hỏng: " + ex.getMessage());
                }
            } else {
                current = new SystemSettingsDTO();
            }
            current.setLastAutoSyncAt(runAt.toString());
            writeSettingsAtomic(current);
        }
    }

    public void recordSyncResult(SyncRunResult result) {
        if (result == null) {
            return;
        }
        boolean success = "SUCCESS".equalsIgnoreCase(result.status());
        String title = success
                ? "Đồng bộ nhà cung cấp " + result.providerCode() + " thành công"
                : "Đồng bộ nhà cung cấp " + result.providerCode() + " thất bại";
        String summary = String.format("Thành công: %d/%d bản ghi, lỗi: %d (thời lượng %s).",
                result.success(), result.total(), result.failed(), formatDuration(result.durationMs()));
        this.latestSyncNotification.set(new SyncNotificationDTO(
                UUID.randomUUID().toString(),
                title,
                summary,
                success ? "SUCCESS" : "FAILED",
                LocalDateTime.now()
        ));
    }

    public void recordSyncFailure(String providerLabel, String reason) {
        String label = (providerLabel != null && !providerLabel.isBlank()) ? providerLabel : "hệ thống";
        String detail = (reason != null && !reason.isBlank())
                ? reason
                : "Lượt đồng bộ bị gián đoạn. Hãy kiểm tra lịch sử đồng bộ.";
        this.latestSyncNotification.set(new SyncNotificationDTO(
                UUID.randomUUID().toString(),
                "Đồng bộ " + label + " thất bại",
                detail,
                "FAILED",
                LocalDateTime.now()
        ));
    }

    public void recordBatchSyncNotification(List<SyncRunResult> results, int failedWithoutResult, int skippedCount) {
        int completedCount = results != null ? results.size() : 0;
        int safeFailedWithoutResult = Math.max(0, failedWithoutResult);
        int safeSkipped = Math.max(0, skippedCount);
        int totalProviders = completedCount + safeFailedWithoutResult + safeSkipped;
        if (totalProviders == 0) {
            return;
        }
        long succeeded = results == null ? 0 : results.stream()
                .filter(r -> "SUCCESS".equalsIgnoreCase(r.status()))
                .count();
        long failedFromResults = completedCount - succeeded;
        long failed = failedFromResults + safeFailedWithoutResult;

        String status;
        String title;
        if (failed > 0 && succeeded == 0) {
            status = "FAILED";
            title = "Đồng bộ tự động thất bại";
        } else if (failed > 0) {
            status = "PARTIAL";
            title = "Đồng bộ tự động hoàn tất có lỗi";
        } else if (succeeded == 0) {
            status = "PARTIAL";
            title = "Đồng bộ tự động bị bỏ qua";
        } else if (safeSkipped > 0) {
            status = "PARTIAL";
            title = "Đồng bộ tự động hoàn tất (có nhà cung cấp bị bỏ qua)";
        } else {
            status = "SUCCESS";
            title = "Đồng bộ tự động hoàn tất thành công";
        }
        String summary = String.format("Đã xử lý %d nhà cung cấp: %d thành công, %d thất bại, %d bị bỏ qua.",
                totalProviders, succeeded, failed, safeSkipped);
        this.latestSyncNotification.set(new SyncNotificationDTO(
                UUID.randomUUID().toString(),
                title,
                summary,
                status,
                LocalDateTime.now()
        ));
    }

    public SyncNotificationDTO getVisibleSyncNotification() {
        if (!getSettings().isNotifyOnSync()) {
            return null;
        }
        return latestSyncNotification.get();
    }

    public boolean dismissSyncNotification(String notificationId) {
        if (notificationId == null || notificationId.isBlank()) {
            return false;
        }
        SyncNotificationDTO current = latestSyncNotification.get();
        if (current != null && notificationId.equals(current.getId())) {
            return latestSyncNotification.compareAndSet(current, null);
        }
        return false;
    }

    public ProviderSyncLog getLatestSyncLog() {
        List<ProviderSyncLog> logs = providerSyncLogRepository.findAll(
                PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "createdAt", "syncLogId"))
        ).getContent();
        return logs.isEmpty() ? null : logs.get(0);
    }

    public User getAdminByEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new ResourceNotFoundException("Không xác định được tài khoản quản trị đang đăng nhập.");
        }
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản quản trị: " + email));
    }

    @Transactional
    public User updateAdminProfile(String email, String fullName) {
        String trimmedName = fullName != null ? fullName.trim() : "";
        if (trimmedName.isEmpty() || trimmedName.length() > 150) {
            throw new BusinessException("Họ tên quản trị viên phải từ 1 đến 150 ký tự.");
        }
        User admin = getAdminByEmail(email);
        admin.setFullName(trimmedName);
        return userRepository.save(admin);
    }

    @Transactional
    public void changeAdminPassword(String email, String currentPassword, String newPassword, String confirmPassword) {
        if (currentPassword == null || currentPassword.isEmpty()) {
            throw new BusinessException("Vui lòng nhập mật khẩu hiện tại.");
        }
        if (newPassword == null || newPassword.length() < 6) {
            throw new BusinessException("Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        int newPasswordBytes = newPassword.getBytes(StandardCharsets.UTF_8).length;
        if (newPasswordBytes > BCRYPT_MAX_BYTES) {
            throw new BusinessException(
                    "Mật khẩu mới không được vượt quá 72 byte UTF-8 (hiện tại " + newPasswordBytes
                            + " byte; ký tự tiếng Việt có dấu chiếm nhiều hơn 1 byte).");
        }
        if (!newPassword.equals(confirmPassword)) {
            throw new BusinessException("Xác nhận mật khẩu mới không khớp.");
        }

        User admin = getAdminByEmail(email);
        if (currentPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES
                || !passwordEncoder.matches(currentPassword, admin.getPasswordHash())) {
            throw new BusinessException("Mật khẩu hiện tại không chính xác.");
        }
        if (passwordEncoder.matches(newPassword, admin.getPasswordHash())) {
            throw new BusinessException("Mật khẩu mới không được trùng với mật khẩu hiện tại.");
        }

        admin.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(admin);
    }

    private String formatDuration(long durationMs) {
        if (durationMs < 1000) {
            return "< 1 giây";
        }
        long totalSeconds = durationMs / 1000;
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        if (minutes == 0) {
            return seconds + " giây";
        }
        if (seconds == 0) {
            return minutes + " phút";
        }
        return minutes + " phút " + seconds + " giây";
    }

    private SystemSettingsDTO safeCorruptedFallback() {
        SystemSettingsDTO fallback = new SystemSettingsDTO();
        fallback.setAutoSyncEnabled(false);
        return fallback;
    }

    private SystemSettingsDTO normalize(SystemSettingsDTO dto) {
        if (dto == null) {
            return new SystemSettingsDTO();
        }
        if (dto.getContactEmail() == null || dto.getContactEmail().isBlank()) {
            dto.setContactEmail("hotro@cineone.com");
        }
        if (!ALLOWED_INTERVALS.contains(dto.getSyncIntervalMinutes())) {
            dto.setSyncIntervalMinutes(SystemSettingsDTO.DAILY_AT_2AM_MODE);
        }
        return dto;
    }

    private Path resolveSettingsPath() {
        return Paths.get(settingsFilePath).toAbsolutePath().normalize();
    }

    private void writeSettingsAtomic(SystemSettingsDTO dto) {
        if (cloudSettings != null && cloudSettings.enabled()) {
            cloudSettings.save(dto);
            return;
        }
        Path path = resolveSettingsPath();
        Path parent = path.getParent();
        Path tempFile = null;
        try {
            Path targetDir = parent != null ? parent : Paths.get(".").toAbsolutePath().normalize();
            Files.createDirectories(targetDir);
            tempFile = Files.createTempFile(targetDir, "system-settings-", ".tmp");
            objectMapper.writeValue(tempFile.toFile(), dto);
            try {
                Files.move(tempFile, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, path, StandardCopyOption.REPLACE_EXISTING);
            }
            tempFile = null;
        } catch (IOException ex) {
            log.error("Lỗi khi lưu file cấu hình hệ thống {}", path, ex);
            throw new BusinessException("Không thể lưu cấu hình hệ thống: " + ex.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp file
                }
            }
        }
    }
}
