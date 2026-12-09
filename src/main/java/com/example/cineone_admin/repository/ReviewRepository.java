package com.example.cineone_admin.repository;

import com.example.cineone_admin.entity.Review;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

@Repository
public interface ReviewRepository extends JpaRepository<Review, Long>, JpaSpecificationExecutor<Review> {
    List<Review> findByMovie_MovieIdAndStatusOrderByCreatedAtDescReviewIdDesc(Long movieId, String status);
    List<Review> findByUser_UserIdOrderByCreatedAtDescReviewIdDesc(Long userId);
    Optional<Review> findFirstByUser_UserIdAndMovie_MovieId(Long userId, Long movieId);
        @Query("""
            select r from Review r
            join fetch r.user
            join fetch r.movie
            where r.status = 'VISIBLE'
              and r.content is not null
              and trim(r.content) <> ''
            order by r.rating desc, r.createdAt desc, r.reviewId desc
            """)
    List<Review> findFeaturedVisibleReviews(Pageable pageable);
}
