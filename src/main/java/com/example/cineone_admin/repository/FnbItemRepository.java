package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.FnbItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface FnbItemRepository extends JpaRepository<FnbItem, Long> {
}
