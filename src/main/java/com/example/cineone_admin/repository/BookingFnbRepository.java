package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.BookingFnb;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BookingFnbRepository extends JpaRepository<BookingFnb, Long> {
}
