package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.Payment;
import com.example.cineone_admin.entity.Booking;
import com.example.cineone_admin.enums.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;

import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {

    @Override
    @EntityGraph(attributePaths = "booking")
    Optional<Payment> findById(Long id);

    Optional<Payment> findByOrderCode(String orderCode);

    @Query("SELECT p.booking.bookingId FROM Payment p WHERE p.paymentId = :id")
    Optional<Long> findBookingIdByPaymentId(@Param("id") Long id);

    @Query("SELECT p.booking.bookingId FROM Payment p WHERE p.orderCode = :orderCode")
    Optional<Long> findBookingIdByOrderCode(@Param("orderCode") String orderCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.booking = :booking")
    Optional<Payment> findByBookingForUpdate(@Param("booking") Booking booking);

    @Query("SELECT p FROM Payment p WHERE " +
           "(:keyword IS NULL OR :keyword = '' OR LOWER(p.orderCode) LIKE LOWER(CONCAT('%', :keyword, '%'))) " +
           "AND (:status IS NULL OR p.status = :status)")
    Page<Payment> searchPayments(@Param("keyword") String keyword, @Param("status") PaymentStatus status, Pageable pageable);

    java.util.Optional<Payment> findByBooking(com.example.cineone_admin.entity.Booking booking);
    List<Payment> findByStatusAndCreatedAtBefore(PaymentStatus status, LocalDateTime time);
}
