package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.Voucher;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface VoucherRepository extends JpaRepository<Voucher, Long> {

    Optional<Voucher> findByCodeIgnoreCase(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Voucher v WHERE UPPER(v.code) = UPPER(:code)")
    Optional<Voucher> findForRedemption(@Param("code") String code);

    boolean existsByCode(String code);

    boolean existsByCodeIgnoreCase(String code);

    Page<Voucher> findByCodeContainingIgnoreCaseOrDescriptionContainingIgnoreCase(String code, String description, Pageable pageable);

    @Query("SELECT v FROM Voucher v WHERE " +
           "(:keyword IS NULL OR :keyword = '' OR LOWER(v.code) LIKE LOWER(CONCAT('%', :keyword, '%'))) ")
    Page<Voucher> searchVouchers(@Param("keyword") String keyword, Pageable pageable);
}
