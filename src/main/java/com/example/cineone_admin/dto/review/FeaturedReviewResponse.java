package com.example.cineone_admin.dto.review;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FeaturedReviewResponse {
    private Long reviewId;
    private Long movieId;
    private String movieTitle;
    private String userName;
    private int rating;
    private String content;
    private String createdAt;
}