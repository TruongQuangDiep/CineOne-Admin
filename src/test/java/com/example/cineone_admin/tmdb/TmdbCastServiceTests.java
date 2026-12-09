package com.example.cineone_admin.tmdb;

import com.example.cineone_admin.dto.catalog.MovieDetailResponse.CastMemberResponse;
import com.example.cineone_admin.entity.DataProvider;
import com.example.cineone_admin.entity.Movie;
import com.example.cineone_admin.entity.ProviderMapping;
import com.example.cineone_admin.enums.ProviderEntityType;
import com.example.cineone_admin.repository.DataProviderRepository;
import com.example.cineone_admin.repository.ProviderMappingRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TmdbCastServiceTests {

    private TmdbClient tmdbClient;
    private TmdbProperties tmdbProperties;
    private DataProviderRepository dataProviderRepository;
    private ProviderMappingRepository providerMappingRepository;
    private TmdbCastService service;

    @BeforeEach
    void setUp() {
        tmdbClient = mock(TmdbClient.class);
        tmdbProperties = new TmdbProperties();
        tmdbProperties.setAccessToken("test-token");
        dataProviderRepository = mock(DataProviderRepository.class);
        providerMappingRepository = mock(ProviderMappingRepository.class);
        service = new TmdbCastService(tmdbClient, tmdbProperties, dataProviderRepository, providerMappingRepository);
        service.clearCache();
    }

    @Test
    void resolvesOrderedCastWithW185AvatarsViaProviderMappingAndCachesResult() {
        Movie movie = new Movie();
        movie.setMovieId(10L);
        movie.setTitle("Mai");
        movie.setCastInfo("Phương Anh Đào, Tuấn Trần");

        DataProvider tmdbProvider = new DataProvider();
        tmdbProvider.setProviderId(3L);
        tmdbProvider.setCode("TMDB");

        ProviderMapping mapping = new ProviderMapping();
        mapping.setInternalId(10L);
        mapping.setExternalId("123456");

        when(dataProviderRepository.findByCode("TMDB")).thenReturn(Optional.of(tmdbProvider));
        when(providerMappingRepository.findByProviderProviderIdAndEntityTypeAndInternalId(
                3L, ProviderEntityType.MOVIE.name(), 10L))
                .thenReturn(Optional.of(mapping));

        TmdbDtos.MovieDetail detail = new TmdbDtos.MovieDetail(
                123456L, "Mai", null, 131, "2024-02-10", "/mai.jpg",
                List.of(), List.of(),
                new TmdbDtos.Credits(
                        List.of(
                                new TmdbDtos.Cast("Tuấn Trần", 1, "/tuan.jpg", "Sâu"),
                                new TmdbDtos.Cast("Phương Anh Đào", 0, "/dao.jpg", "Mai"),
                                new TmdbDtos.Cast("Phương Anh Đào", 2, "/dup.jpg", "Dup"),
                                new TmdbDtos.Cast("Diễn viên phụ", 3, "/../bad.jpg", "Khách")
                        ),
                        List.of()),
                null);
        when(tmdbClient.details(123456L)).thenReturn(detail);

        List<CastMemberResponse> first = service.resolveCastMembers(movie);
        List<CastMemberResponse> second = service.resolveCastMembers(movie);

        assertEquals(3, first.size());
        assertEquals("Phương Anh Đào", first.get(0).name());
        assertEquals("https://image.tmdb.org/t/p/w185/dao.jpg", first.get(0).avatarUrl());
        assertEquals("Mai", first.get(0).character());

        assertEquals("Tuấn Trần", first.get(1).name());
        assertEquals("https://image.tmdb.org/t/p/w185/tuan.jpg", first.get(1).avatarUrl());
        assertEquals("Sâu", first.get(1).character());

        assertEquals("Diễn viên phụ", first.get(2).name());
        assertNull(first.get(2).avatarUrl());

        assertEquals(first, second);
        verify(tmdbClient, times(1)).details(123456L);
    }

    @Test
    void fallsBackToTitleSearchAndPrefersMatchingReleaseYearWhenMappingMissing() {
        Movie movie = new Movie();
        movie.setMovieId(20L);
        movie.setTitle("Dune");
        movie.setReleaseDate(LocalDate.of(2021, 10, 22));

        when(dataProviderRepository.findByCode("TMDB")).thenReturn(Optional.empty());
        when(tmdbClient.search("Dune", 1)).thenReturn(new TmdbDtos.Page(
                1, 1, 2L,
                List.of(
                        new TmdbDtos.MovieSummary(841L, "Dune", null, null, "1984-12-14", List.of()),
                        new TmdbDtos.MovieSummary(438631L, "Dune", null, null, "2021-09-15", List.of())
                )));
        when(tmdbClient.details(438631L)).thenReturn(new TmdbDtos.MovieDetail(
                438631L, "Dune", null, 155, "2021-09-15", "/dune.jpg",
                List.of(), List.of(),
                new TmdbDtos.Credits(
                        List.of(new TmdbDtos.Cast("Timothée Chalamet", 0, "/tim.jpg", "Paul Atreides")),
                        List.of()),
                null));

        List<CastMemberResponse> result = service.resolveCastMembers(movie);

        assertEquals(1, result.size());
        assertEquals("Timothée Chalamet", result.get(0).name());
        assertEquals("https://image.tmdb.org/t/p/w185/tim.jpg", result.get(0).avatarUrl());
        assertEquals("Paul Atreides", result.get(0).character());
        verify(tmdbClient, times(1)).details(438631L);
    }

    @Test
    void fallsBackToCastInfoWithoutHttpWhenAccessTokenBlankOrTmdbFails() {
        Movie movie = new Movie();
        movie.setMovieId(30L);
        movie.setTitle("Local Movie");
        movie.setCastInfo("Diễn viên A, Diễn viên B; Diễn viên A");

        tmdbProperties.setAccessToken("");
        List<CastMemberResponse> offlineResult = service.resolveCastMembers(movie);
        assertEquals(2, offlineResult.size());
        assertEquals("Diễn viên A", offlineResult.get(0).name());
        assertNull(offlineResult.get(0).avatarUrl());
        assertEquals("Diễn viên B", offlineResult.get(1).name());
        verifyNoInteractions(tmdbClient);

        service.clearCache();
        tmdbProperties.setAccessToken("test-token");
        when(dataProviderRepository.findByCode("TMDB")).thenReturn(Optional.empty());
        when(tmdbClient.search("Local Movie", 1)).thenThrow(new TmdbException(TmdbException.Kind.TIMEOUT, "Timeout"));

        List<CastMemberResponse> errorFallback = service.resolveCastMembers(movie);
        assertEquals(2, errorFallback.size());
        assertEquals("Diễn viên A", errorFallback.get(0).name());
        assertNull(errorFallback.get(0).avatarUrl());
    }
}
