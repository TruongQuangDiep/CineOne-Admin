package com.example.cineone_admin.tmdb;

import com.example.cineone_admin.dto.catalog.MovieDetailResponse.CastMemberResponse;
import com.example.cineone_admin.entity.Movie;
import com.example.cineone_admin.enums.ProviderEntityType;
import com.example.cineone_admin.repository.DataProviderRepository;
import com.example.cineone_admin.repository.ProviderMappingRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Lấy danh sách diễn viên kèm ảnh đại diện từ TMDB (có cache RAM và fallback từ castInfo)
 * mà không cần thay đổi cấu trúc Database.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TmdbCastService {

    private static final long POSITIVE_CACHE_TTL_MS = 6L * 60L * 60L * 1000L; // 6 giờ
    private static final long FALLBACK_CACHE_TTL_MS = 5L * 60L * 1000L;       // 5 phút
    private static final int MAX_CACHE_ENTRIES = 500;
    private static final int MAX_CAST_MEMBERS = 15;

    private record CacheEntry(List<CastMemberResponse> members, long expiresAtMillis) {}

    private final TmdbClient tmdbClient;
    private final TmdbProperties tmdbProperties;
    private final DataProviderRepository dataProviderRepository;
    private final ProviderMappingRepository providerMappingRepository;

    private final ConcurrentHashMap<Long, CacheEntry> cache = new ConcurrentHashMap<>();

    public List<CastMemberResponse> resolveCastMembers(Movie movie) {
        if (movie == null || movie.getMovieId() == null) {
            return List.of();
        }

        long now = System.currentTimeMillis();
        CacheEntry cached = cache.get(movie.getMovieId());
        if (cached != null && cached.expiresAtMillis() > now) {
            return cached.members();
        }

        if (tmdbProperties.getAccessToken() == null || tmdbProperties.getAccessToken().isBlank()) {
            return parseFallbackCastInfo(movie);
        }

        try {
            Long tmdbId = resolveTmdbMovieId(movie);
            if (tmdbId != null && tmdbId > 0) {
                TmdbDtos.MovieDetail detail = tmdbClient.details(tmdbId);
                List<CastMemberResponse> resolved = extractCastMembers(detail);
                if (!resolved.isEmpty()) {
                    putCache(movie.getMovieId(), resolved, POSITIVE_CACHE_TTL_MS);
                    return resolved;
                }
            }
        } catch (Exception ex) {
            log.warn("Không thể tải ảnh diễn viên TMDB cho movieId={} ({}): {}",
                    movie.getMovieId(), movie.getTitle(), ex.getMessage());
        }

        List<CastMemberResponse> fallback = parseFallbackCastInfo(movie);
        putCache(movie.getMovieId(), fallback, FALLBACK_CACHE_TTL_MS);
        return fallback;
    }

    void clearCache() {
        cache.clear();
    }

    private Long resolveTmdbMovieId(Movie movie) {
        Long mappedId = dataProviderRepository.findByCode("TMDB")
                .flatMap(provider -> providerMappingRepository.findByProviderProviderIdAndEntityTypeAndInternalId(
                        provider.getProviderId(),
                        ProviderEntityType.MOVIE.name(),
                        movie.getMovieId()))
                .map(mapping -> parsePositiveLong(mapping.getExternalId()))
                .orElse(null);

        if (mappedId != null) {
            return mappedId;
        }

        if (movie.getTitle() == null || movie.getTitle().isBlank()) {
            return null;
        }

        TmdbDtos.Page searchPage = tmdbClient.search(movie.getTitle().trim(), 1);
        if (searchPage == null || searchPage.results() == null || searchPage.results().isEmpty()) {
            return null;
        }

        String targetTitle = movie.getTitle().trim();
        String targetYear = movie.getReleaseDate() != null ? String.valueOf(movie.getReleaseDate().getYear()) : null;

        return searchPage.results().stream()
                .filter(Objects::nonNull)
                .filter(item -> item.id() != null && item.id() > 0)
                .sorted(Comparator
                        .<TmdbDtos.MovieSummary, Boolean>comparing(item ->
                                !(targetYear != null
                                        && item.releaseDate() != null
                                        && item.releaseDate().startsWith(targetYear)
                                        && item.title() != null
                                        && item.title().trim().equalsIgnoreCase(targetTitle)))
                        .thenComparing(item ->
                                !(targetYear != null
                                        && item.releaseDate() != null
                                        && item.releaseDate().startsWith(targetYear)))
                        .thenComparing(item ->
                                !(item.title() != null
                                        && item.title().trim().equalsIgnoreCase(targetTitle))))
                .map(TmdbDtos.MovieSummary::id)
                .findFirst()
                .orElse(null);
    }

    private List<CastMemberResponse> extractCastMembers(TmdbDtos.MovieDetail detail) {
        if (detail == null || detail.credits() == null || detail.credits().cast() == null) {
            return List.of();
        }

        List<CastMemberResponse> result = new ArrayList<>();
        Set<String> seenNames = new LinkedHashSet<>();

        List<TmdbDtos.Cast> sorted = detail.credits().cast().stream()
                .filter(Objects::nonNull)
                .filter(c -> c.name() != null && !c.name().isBlank())
                .sorted(Comparator.comparing(TmdbDtos.Cast::order, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        for (TmdbDtos.Cast cast : sorted) {
            String trimmedName = cast.name().trim();
            String key = trimmedName.toLowerCase(Locale.ROOT);
            if (!seenNames.add(key)) {
                continue;
            }
            String avatarUrl = buildProfileUrl(cast.profilePath());
            String character = blankToNull(cast.character());
            result.add(new CastMemberResponse(trimmedName, avatarUrl, character));
            if (result.size() >= MAX_CAST_MEMBERS) {
                break;
            }
        }
        return List.copyOf(result);
    }

    private String buildProfileUrl(String profilePath) {
        if (profilePath == null || profilePath.isBlank() || profilePath.contains("..")
                || !profilePath.matches("/[A-Za-z0-9._/-]+")) {
            return null;
        }
        String base = tmdbProperties.getImageBaseUrl()
                .replaceAll("/+$", "")
                .replaceFirst("/w500$", "/w185");
        return base + profilePath;
    }

    private List<CastMemberResponse> parseFallbackCastInfo(Movie movie) {
        if (movie.getCastInfo() == null || movie.getCastInfo().isBlank()) {
            return List.of();
        }
        List<CastMemberResponse> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String part : movie.getCastInfo().split("[,;|]")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && seen.add(trimmed.toLowerCase(Locale.ROOT))) {
                result.add(new CastMemberResponse(trimmed, null, null));
                if (result.size() >= MAX_CAST_MEMBERS) {
                    break;
                }
            }
        }
        return List.copyOf(result);
    }

    private void putCache(Long movieId, List<CastMemberResponse> members, long ttlMs) {
        long now = System.currentTimeMillis();
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis() <= now);
            if (cache.size() >= MAX_CACHE_ENTRIES) {
                cache.clear();
            }
        }
        cache.put(movieId, new CacheEntry(members, now + ttlMs));
    }

    private static Long parsePositiveLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long value = Long.parseLong(raw.trim());
            return value > 0 ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
