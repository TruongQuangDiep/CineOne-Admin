package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.BookingSeat;
import com.example.cineone_admin.enums.BookingStatus;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface BookingSeatRepository
        extends JpaRepository<BookingSeat, Long> {

    List<BookingSeat> findByBooking_BookingId(Long bookingId);

    @Query("""
            SELECT COUNT(bs)
            FROM BookingSeat bs
            JOIN bs.booking b
            WHERE b.showtime.showtimeId = :showtimeId
              AND bs.seat.seatId IN :seatIds
              AND (
                  b.status IS NULL
                  OR b.status NOT IN :releasedStatuses
              )
            """)
    long countConflictingSeats(
            @Param("showtimeId") Long showtimeId,
            @Param("seatIds") List<Long> seatIds,
            @Param("releasedStatuses")
            List<BookingStatus> releasedStatuses);
}