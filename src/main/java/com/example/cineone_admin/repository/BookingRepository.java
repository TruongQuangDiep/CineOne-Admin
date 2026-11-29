package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.Booking;
import jakarta.persistence.LockModeType;
import com.example.cineone_admin.enums.BookingStatus;

import java.math.BigDecimal;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface BookingRepository extends JpaRepository<Booking, Long> {

    @Override
    @EntityGraph(attributePaths = {"user", "showtime.movie", "showtime.room.cinema"})
    Optional<Booking> findById(Long id);

    @Query("SELECT b FROM Booking b WHERE " +
           "(:keyword IS NULL OR :keyword = '' OR LOWER(b.bookingCode) LIKE LOWER(CONCAT('%', :keyword, '%'))) " +
           "AND (:status IS NULL OR b.status = :status)")
    Page<Booking> searchBookings(@Param("keyword") String keyword, @Param("status") BookingStatus status, Pageable pageable);

    @Query("SELECT COALESCE(SUM(b.totalAmount), 0) FROM Booking b WHERE b.user.userId = :userId AND b.status IN (CONFIRMED, COMPLETED)")
    BigDecimal calculateTotalSpendingByUserId(@Param("userId") Long userId);

    @Modifying
    @Query("UPDATE Booking b SET b.status = :target WHERE b.bookingId = :id AND b.status = :current")
    int changeStatus(@Param("id") Long id, @Param("current") BookingStatus current, @Param("target") BookingStatus target);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.bookingId = :id")
    java.util.Optional<Booking> findForPaymentUpdate(@Param("id") Long id);

    java.util.Optional<Booking> findByBookingCodeIgnoreCase(String bookingCode);
    List<Booking> findByStatusInAndHoldExpiresAtBefore(List<BookingStatus> statuses, LocalDateTime time);
}
