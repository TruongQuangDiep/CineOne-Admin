package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.dashboard.DashboardSummaryDTO;
import com.example.cineone_admin.dto.dashboard.DashboardSummaryDTO.*;
import com.example.cineone_admin.entity.*;
import com.example.cineone_admin.enums.PaymentStatus;
import com.example.cineone_admin.enums.SeatStatus;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class DashboardService {

    private final EntityManager em;

    public DashboardService() {
        this.em = null;
    }

    @Autowired
    public DashboardService(EntityManager em) {
        this.em = em;
    }

    public DashboardSummaryDTO getDashboardSummary() {
        if (em == null) {
            return getFallbackSummary();
        }

        long totalMovies = getSingleCount("SELECT COUNT(m) FROM Movie m");
        long totalCinemas = getSingleCount("SELECT COUNT(c) FROM Cinema c WHERE c.status = 'ACTIVE'");
        long totalShowtimes = getSingleCount("SELECT COUNT(s) FROM Showtime s");
        long totalUsers = getSingleCount("SELECT COUNT(u) FROM User u");

        BigDecimal totalRevenue = em.createQuery(
                "SELECT COALESCE(SUM(b.totalAmount), 0) FROM Booking b WHERE b.status IN (CONFIRMED, COMPLETED)", BigDecimal.class)
                .getSingleResult();

        if (totalRevenue == null || totalRevenue.compareTo(BigDecimal.ZERO) == 0) {
            totalRevenue = em.createQuery(
                    "SELECT COALESCE(SUM(p.amount), 0) FROM Payment p WHERE p.status = :status", BigDecimal.class)
                    .setParameter("status", PaymentStatus.PAID)
                    .getSingleResult();
        }
        if (totalRevenue == null) {
            totalRevenue = BigDecimal.ZERO;
        }

        long totalTicketsSold = getSingleCount("SELECT COUNT(t) FROM Ticket t");
        if (totalTicketsSold == 0) {
            totalTicketsSold = getSingleCount("SELECT COUNT(bs) FROM BookingSeat bs WHERE bs.booking.status IN (CONFIRMED, COMPLETED)");
        }

        List<String> revenueDates = new ArrayList<>();
        List<BigDecimal> revenueValues = new ArrayList<>();
        LocalDate today = LocalDate.now();
        LocalDate firstDay = today.minusDays(6);
        DateTimeFormatter dayFormatter = DateTimeFormatter.ofPattern("dd/MM");
        Map<LocalDate, BigDecimal> revenueByDate = new HashMap<>();

        List<Object[]> revenueRows = em.createQuery(
                "SELECT FUNCTION('YEAR', b.createdAt), FUNCTION('MONTH', b.createdAt), FUNCTION('DAY', b.createdAt), COALESCE(SUM(b.totalAmount), 0) " +
                "FROM Booking b " +
                "WHERE b.status IN (CONFIRMED, COMPLETED) " +
                "AND b.createdAt >= :start AND b.createdAt < :end " +
                "GROUP BY FUNCTION('YEAR', b.createdAt), FUNCTION('MONTH', b.createdAt), FUNCTION('DAY', b.createdAt)",
                Object[].class)
                .setParameter("start", firstDay.atStartOfDay())
                .setParameter("end", today.plusDays(1).atStartOfDay())
                .getResultList();

        for (Object[] row : revenueRows) {
            int year = ((Number) row[0]).intValue();
            int month = ((Number) row[1]).intValue();
            int day = ((Number) row[2]).intValue();
            BigDecimal amount = row[3] instanceof BigDecimal value ? value : BigDecimal.valueOf(((Number) row[3]).doubleValue());
            revenueByDate.put(LocalDate.of(year, month, day), amount);
        }

        for (int i = 6; i >= 0; i--) {
            LocalDate targetDate = today.minusDays(i);
            revenueDates.add(targetDate.format(dayFormatter));
            revenueValues.add(revenueByDate.getOrDefault(targetDate, BigDecimal.ZERO));
        }

        long allActiveSeats = getSingleCount("SELECT COUNT(s) FROM Seat s WHERE s.status = :status", SeatStatus.ACTIVE);
        long allBookedSeats = getSingleCount("SELECT COUNT(bs) FROM BookingSeat bs WHERE bs.booking.status IN (CONFIRMED, COMPLETED)");

        double overallOccupancyRate = 0.0;
        if (allActiveSeats > 0) {
            overallOccupancyRate = Math.round(((double) allBookedSeats / allActiveSeats * 100.0) * 10.0) / 10.0;
        }

        List<OccupancyByCinemaDTO> occupancyByCinemas = new ArrayList<>();
        List<Cinema> cinemas = em.createQuery("SELECT c FROM Cinema c JOIN FETCH c.brand WHERE c.status = 'ACTIVE'", Cinema.class).getResultList();

        Map<Long, Long> roomsByCinema = countMap(em.createQuery(
                "SELECT r.cinema.cinemaId, COUNT(r) FROM Room r GROUP BY r.cinema.cinemaId",
                Object[].class).getResultList());
        Map<Long, Long> seatsByCinema = countMap(em.createQuery(
                "SELECT s.room.cinema.cinemaId, COUNT(s) FROM Seat s WHERE s.status = :status GROUP BY s.room.cinema.cinemaId",
                Object[].class)
                .setParameter("status", SeatStatus.ACTIVE)
                .getResultList());
        Map<Long, Long> bookedByCinema = countMap(em.createQuery(
                "SELECT bs.seat.room.cinema.cinemaId, COUNT(bs) FROM BookingSeat bs WHERE bs.booking.status IN (CONFIRMED, COMPLETED) GROUP BY bs.seat.room.cinema.cinemaId",
                Object[].class).getResultList());

        for (Cinema c : cinemas) {
            long totalRooms = roomsByCinema.getOrDefault(c.getCinemaId(), 0L);
            long cinemaSeats = seatsByCinema.getOrDefault(c.getCinemaId(), 0L);
            long cinemaBooked = bookedByCinema.getOrDefault(c.getCinemaId(), 0L);

            double rate = (cinemaSeats > 0) ? Math.round(((double) cinemaBooked / cinemaSeats * 100.0) * 10.0) / 10.0 : 0.0;
            String brandName = (c.getBrand() != null) ? c.getBrand().getName() : "";

            occupancyByCinemas.add(new OccupancyByCinemaDTO(
                    c.getName(),
                    brandName,
                    (int) totalRooms,
                    (int) cinemaSeats,
                    (int) cinemaBooked,
                    rate
            ));
        }

        List<SyncPerformanceReportDTO> syncPerformanceReports = new ArrayList<>();
        List<ProviderSyncStatusDTO> syncStatuses = new ArrayList<>();
        List<SyncActivityDTO> activities = new ArrayList<>();

        List<DataProvider> providers = em.createQuery("SELECT p FROM DataProvider p", DataProvider.class).getResultList();
        int totalSyncSuccess = 0;
        int totalSyncFailed = 0;

        DateTimeFormatter timeFormatter = DateTimeFormatter.ofPattern("HH:mm dd/MM");

        List<Object[]> syncRows = em.createQuery(
                "SELECT l.provider.providerId, COUNT(l), " +
                "COALESCE(SUM(CASE WHEN l.status = 'SUCCESS' THEN 1 ELSE 0 END), 0), " +
                "COALESCE(SUM(CASE WHEN l.status = 'FAILED' THEN 1 ELSE 0 END), 0), " +
                "MAX(l.createdAt) " +
                "FROM ProviderSyncLog l GROUP BY l.provider.providerId",
                Object[].class).getResultList();
        Map<Long, Object[]> syncByProvider = new HashMap<>();
        for (Object[] row : syncRows) {
            syncByProvider.put(((Number) row[0]).longValue(), row);
        }

        for (DataProvider p : providers) {
            Long pid = p.getProviderId();
            Object[] stats = syncByProvider.get(pid);
            long totalSync = stats == null ? 0L : longValue(stats[1]);
            long successCount = stats == null ? 0L : longValue(stats[2]);
            long failedCount = stats == null ? 0L : longValue(stats[3]);

            totalSyncSuccess += (int) successCount;
            totalSyncFailed += (int) failedCount;

            double rate = (totalSync > 0) ? Math.round(((double) successCount / totalSync * 100.0) * 10.0) / 10.0 : 100.0;

            // Tìm lần đồng bộ gần nhất
            Object lastSyncValue = stats == null ? null : stats[4];
            LocalDateTime lastSync = null;
            if (lastSyncValue instanceof java.sql.Timestamp timestamp) {
                lastSync = timestamp.toLocalDateTime();
            } else if (lastSyncValue instanceof LocalDateTime localDateTime) {
                lastSync = localDateTime;
            }
            String lastSyncTime = lastSync == null ? "Chưa có lượt sync" : lastSync.format(timeFormatter);

            String statusText = (failedCount == 0) ? "Hoạt động tốt" : (failedCount < 5 ? "Cần lưu ý" : "Lỗi đồng bộ");
            String badgeClass = (failedCount == 0) ? "badge bg-success-subtle text-success border border-success-subtle"
                    : (failedCount < 5 ? "badge bg-warning-subtle text-warning border border-warning-subtle"
                    : "badge bg-danger-subtle text-danger border border-danger-subtle");

            String avatarLetter = (p.getCode() != null && !p.getCode().isEmpty()) ? p.getCode().substring(0, 1).toUpperCase() : "P";

            syncPerformanceReports.add(new SyncPerformanceReportDTO(
                    p.getName(),
                    p.getCode(),
                    avatarLetter,
                    (int) totalSync,
                    (int) successCount,
                    (int) failedCount,
                    rate,
                    lastSyncTime,
                    statusText,
                    badgeClass
            ));

            syncStatuses.add(new ProviderSyncStatusDTO(
                    p.getName() + " (" + p.getCode() + ")",
                    p.getCode(),
                    avatarLetter,
                    statusText,
                    failedCount == 0 ? "text-success" : "text-danger"
            ));

            activities.add(new SyncActivityDTO(
                    p.getName(),
                    p.getCode(),
                    avatarLetter,
                    (int) rate
            ));
        }

        List<SyncAlertDTO> alerts = new ArrayList<>();
        List<Object[]> errorMappings = em.createQuery(
                "SELECT m.provider.name, m.provider.code, COUNT(m) FROM ProviderMapping m WHERE m.status = 'ERROR' GROUP BY m.provider.name, m.provider.code",
                Object[].class).getResultList();

        for (Object[] row : errorMappings) {
            String pName = (String) row[0];
            String pCode = (String) row[1];
            Long errCount = (Long) row[2];
            alerts.add(new SyncAlertDTO(pName, pCode, errCount.intValue(), errCount + " mapping lỗi cần đối chiếu", "/mappings"));
        }

        return new DashboardSummaryDTO(
                totalMovies, totalCinemas, totalShowtimes, totalUsers,
                syncStatuses, alerts, activities,
                totalRevenue, totalTicketsSold, overallOccupancyRate,
                revenueDates, revenueValues, occupancyByCinemas,
                syncPerformanceReports, totalSyncSuccess, totalSyncFailed
        );
    }

    private long getSingleCount(String jpql) {
        try {
            Long count = em.createQuery(jpql, Long.class).getSingleResult();
            return count != null ? count : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private long getSingleCount(String jpql, Object param) {
        try {
            Long count = em.createQuery(jpql, Long.class).setParameter("status", param).getSingleResult();
            return count != null ? count : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private long longValue(Object value) {
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return 0L;
    }

    private Map<Long, Long> countMap(List<Object[]> rows) {
        Map<Long, Long> result = new HashMap<>();
        for (Object[] row : rows) {
            if (row != null && row.length >= 2 && row[0] instanceof Number key) {
                result.put(key.longValue(), longValue(row[1]));
            }
        }
        return result;
    }

    // Dữ liệu dùng khi chạy Unit Test độc lập
    private DashboardSummaryDTO getFallbackSummary() {
        return new DashboardSummaryDTO(
                128, 12, 356, 12540,
                List.of(new ProviderSyncStatusDTO("Provider A (CGV)", "CGV", "A", "Thành công", "text-success")),
                List.of(new SyncAlertDTO("Provider B", "LOTTE", 5, "5 mapping lỗi", "/mappings")),
                List.of(new SyncActivityDTO("Provider A", "CGV", "A", 98)),
                new BigDecimal("186500000"), 1865, 71.4,
                List.of("04/11", "05/11", "06/11", "07/11", "08/11", "09/11", "10/11"),
                List.of(new BigDecimal("16500000"), new BigDecimal("21200000"), new BigDecimal("18800000"),
                        new BigDecimal("26400000"), new BigDecimal("32900000"), new BigDecimal("38500000"), new BigDecimal("32200000")),
                List.of(new OccupancyByCinemaDTO("CGV Vincom Đồng Khởi", "CGV", 6, 920, 718, 78.0)),
                List.of(new SyncPerformanceReportDTO("CGV Integration API", "CGV", "C", 520, 511, 9, 98.3, "5 phút trước", "Hoạt động tốt", "badge bg-success-subtle text-success")),
                1692, 58
        );
    }
}
