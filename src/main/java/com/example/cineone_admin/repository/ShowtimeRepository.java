package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.Showtime;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT s
            FROM Showtime s
            WHERE s.showtimeId = :showtimeId
            """)
    Optional<Showtime> findForBookingUpdate(
            @Param("showtimeId") Long showtimeId);
}