package com.example.cineone_admin.service;

import com.example.cineone_admin.exception.CatalogFilterException;
import com.example.cineone_admin.entity.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.example.cineone_admin.util.GenreNames;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CatalogService {
    private final EntityManager em;
    private static final int PAGE_SIZE = 10;

    private static String visible(String type, String id) {
        String match = "m.entityType = '" + type + "' and m.internalId = " + id;
        return " (not exists (select m.mappingId from ProviderMapping m where " + match + ")"
                + " or exists (select m.mappingId from ProviderMapping m where " + match
                + " and m.provider.status <> 'INACTIVE' and m.status = 'ACTIVE')) ";
    }

    public Page<MovieRow> movies(String q, String status, Long genreId, int page) {
        return movies(q, status, genreId, page, PAGE_SIZE);
    }

    public Page<MovieRow> movies(String q, String status, Long genreId, int page, int size) {
        validateStatus(status, "COMING_SOON", "SNEAK_SHOW", "NOW_SHOWING", "END");
        var params = new HashMap<String, Object>();
        String where = " where " + visible("MOVIE", "x.movieId") + search("x.title", "q", q, params)
                + equals("x.status", "status", status, params);
        if (genreId != null) {
            params.put("genreIds", equivalentGenreIds(genreId));

            where += " and exists (select g.id from MovieGenre g"
                    + " where g.movie = x"
                    + " and g.genre.genreId in :genreIds)";
        }
        Page<Movie> result = page(Movie.class, "select x from Movie x", "select count(x) from Movie x",
                where, "x.title, x.movieId", params, page, size);
        var genres = genresFor(result.getContent().stream().map(Movie::getMovieId).toList());
        return result.map(m -> new MovieRow(m, genres.getOrDefault(m.getMovieId(), "—")));
    }

    public MovieRow movie(Long id) {
        Movie movie = one(Movie.class, "select x from Movie x where x.movieId = :id and "
                + visible("MOVIE", "x.movieId"), id);
        return new MovieRow(movie, genresFor(List.of(id)).getOrDefault(id, "—"));
    }

    public Map<Long, Double> ratingsFor(List<Long> ids) {
        Map<Long, Double> result = new HashMap<>();
        if (ids != null && !ids.isEmpty()) {
            for (Object[] row : em.createQuery(
                    "select r.movie.movieId, avg(r.rating) from Review r where r.movie.movieId in :ids and r.status = 'VISIBLE' group by r.movie.movieId",
                    Object[].class).setParameter("ids", ids).getResultList()) {
                if (row[1] != null) {
                    double avg = ((Number) row[1]).doubleValue();
                    result.put((Long) row[0], Math.round(avg * 10.0) / 10.0);
                }
            }
        }
        return result;
    }

    private List<Genre> allGenres() {
        return em.createQuery(
                "select g from Genre g order by g.genreId",
                Genre.class
        ).getResultList();
    }

    public List<Genre> genres() {
        Map<String, Genre> grouped = new LinkedHashMap<>();

        for (Genre source : allGenres()) {
            String key = GenreNames.key(source.getName());

            if (key.isBlank() || grouped.containsKey(key)) {
                continue;
            }

            // Tạo đối tượng hiển thị riêng, không đổi Entity trong Database.
            Genre option = new Genre();
            option.setGenreId(source.getGenreId());
            option.setName(GenreNames.display(source.getName()));

            grouped.put(key, option);
        }

        return grouped.values().stream()
                .sorted(Comparator.comparing(Genre::getName))
                .toList();
    }

    private List<Long> equivalentGenreIds(Long selectedId) {
        List<Genre> all = allGenres();

        Genre selected = all.stream()
                .filter(g -> Objects.equals(g.getGenreId(), selectedId))
                .findFirst()
                .orElse(null);

        if (selected == null) {
            return List.of(selectedId);
        }

        String selectedKey = GenreNames.key(selected.getName());

        return all.stream()
                .filter(g -> Objects.equals(g.getGenreId(), selectedId)
                        || (!selectedKey.isBlank()
                        && selectedKey.equals(GenreNames.key(g.getName()))))
                .map(Genre::getGenreId)
                .toList();
    }

    public List<DataProvider> providers() {
        return em.createQuery("select p from DataProvider p where p.providerType = 'CINEMA'"
                + " and p.status <> 'INACTIVE' order by p.name", DataProvider.class).getResultList();
    }

    public Page<CinemaRow> cinemas(String q, Long providerId, String status, int page) {
        return cinemas(q, null, providerId, status, page);
    }

    public Page<CinemaRow> cinemas(String q, String city, Long providerId, String status, int page) {
        validateStatus(status, "ACTIVE", "INACTIVE");
        var params = new HashMap<String, Object>();
        String where = " where " + visible("CINEMA", "x.cinemaId") + search("x.name", "q", q, params)
                + search("x.address", "city", city, params)
                + equals("x.status", "status", status, params);
        if (providerId != null) {
            params.put("providerId", providerId);
            where += " and exists (select m.mappingId from ProviderMapping m where m.entityType = 'CINEMA'"
                    + " and m.internalId = x.cinemaId and m.provider.providerId = :providerId"
                    + " and m.provider.status <> 'INACTIVE' and m.status = 'ACTIVE')";
        }
        Page<Cinema> result = page(Cinema.class, "select x from Cinema x join fetch x.brand",
                "select count(x) from Cinema x", where, "x.name, x.cinemaId", params, page);
        Map<Long, Long> counts = counts("select r.cinema.cinemaId, count(r) from Room r where r.cinema.cinemaId in :ids and "
                + visible("ROOM", "r.roomId") + " group by r.cinema.cinemaId",
                result.stream().map(Cinema::getCinemaId).toList());
        return result.map(c -> new CinemaRow(c, counts.getOrDefault(c.getCinemaId(), 0L)));
    }

    public Cinema cinema(Long id) {
        return one(Cinema.class, "select x from Cinema x join fetch x.brand where x.cinemaId = :id and "
                + visible("CINEMA", "x.cinemaId"), id);
    }

    public CinemaRow cinemaWithRoomCount(Long id) {
        Cinema c = cinema(id);
        Map<Long, Long> counts = counts("select r.cinema.cinemaId, count(r) from Room r where r.cinema.cinemaId in :ids and "
                + visible("ROOM", "r.roomId") + " group by r.cinema.cinemaId", List.of(id));
        return new CinemaRow(c, counts.getOrDefault(id, 0L));
    }

    public Page<RoomRow> rooms(Long cinemaId, int page) {
        cinema(cinemaId);
        Page<Room> result = page(Room.class, "select x from Room x", "select count(x) from Room x",
                " where x.cinema.cinemaId = :cinemaId and " + visible("ROOM", "x.roomId"),
                "x.name, x.roomId", Map.of("cinemaId", cinemaId), page);
        Map<Long, Long> counts = counts("select s.room.roomId, count(s) from Seat s where s.room.roomId in :ids and "
                + visible("SEAT", "s.seatId") + " group by s.room.roomId", result.stream().map(Room::getRoomId).toList());
        return result.map(r -> new RoomRow(r, counts.getOrDefault(r.getRoomId(), 0L)));
    }

    public RoomDetail room(Long cinemaId, Long roomId) {
        Cinema cinema = cinema(cinemaId);
        Room room = one(Room.class, "select x from Room x where x.roomId = :id and "
                + visible("ROOM", "x.roomId"), roomId);
        if (!room.getCinema().getCinemaId().equals(cinemaId)) throw missing();
        List<Seat> seats = em.createQuery("select s from Seat s where s.room.roomId = :id and "
                + visible("SEAT", "s.seatId") + " order by length(s.seatRow), s.seatRow, s.seatNumber", Seat.class)
                .setParameter("id", roomId).getResultList();
        Map<String, List<Seat>> rows = new LinkedHashMap<>();
        for (Seat seat : seats) rows.computeIfAbsent(seat.getSeatRow(), ignored -> new ArrayList<>()).add(seat);
        int columns = seats.stream().mapToInt(Seat::getSeatNumber).max().orElse(0);
        return new RoomDetail(cinema, room, rows, seats.size(), columns);
    }

    public Page<Showtime> showtimes(String cinema, String movie, LocalDate date, String status, int page) {
        return showtimes(null, null, cinema, movie, date, status, false, page);
    }

    public Page<Showtime> showtimes(Long movieId, Long cinemaId, String cinema, String movie, LocalDate date, String status, int page) {
        return showtimes(movieId, cinemaId, cinema, movie, date, status, false, page);
    }

    public Page<Showtime> showtimes(Long movieId, Long cinemaId, String cinema, String movie, LocalDate date, String status, boolean upcomingOnly, int page) {
        validateStatus(status, "OPEN", "CLOSED", "CANCELLED", "ENDED");
        var params = new HashMap<String, Object>();
        String where = " where " + visible("SHOWTIME", "x.showtimeId")
                + " and " + visible("CINEMA", "x.room.cinema.cinemaId")
                + " and " + visible("ROOM", "x.room.roomId")
                + " and " + visible("MOVIE", "x.movie.movieId")
                + search("x.room.cinema.name", "cinema", cinema, params)
                + search("x.movie.title", "movie", movie, params) + equals("x.status", "status", status, params);
        if (movieId != null) {
            params.put("movieId", movieId);
            where += " and x.movie.movieId = :movieId";
        }
        if (cinemaId != null) {
            params.put("cinemaId", cinemaId);
            where += " and x.room.cinema.cinemaId = :cinemaId";
        }
        if (date != null) {
            params.put("from", date.atStartOfDay()); params.put("to", date.plusDays(1).atStartOfDay());
            where += " and x.startTime >= :from and x.startTime < :to";
        }
        if (upcomingOnly) {
            params.put("now", ShowtimeBookingRules.now());
            where += " and x.startTime > :now";
            if (status == null || status.isBlank()) {
                where += " and x.status = 'OPEN'";
            }
        }
        String order = upcomingOnly ? "x.startTime asc, x.showtimeId asc" : "x.startTime desc, x.showtimeId desc";
        return page(Showtime.class, "select x from Showtime x join fetch x.movie join fetch x.room r"
                        + " join fetch r.cinema c join fetch c.brand", "select count(x) from Showtime x",
                where, order, params, page);
    }

    public Page<FnbItem> fnb(String q, String cinema, Long cinemaId, String status, int page) {
        validateStatus(status, "ACTIVE", "INACTIVE", "OUT_OF_STOCK");
        var params = new HashMap<String, Object>();
        String where = " where " + visible("FNB_ITEM", "x.fnbId") + " and " + visible("CINEMA", "x.cinema.cinemaId")
                + search("x.name", "q", q, params) + search("x.cinema.name", "cinema", cinema, params)
                + equals("x.status", "status", status, params);
        if (cinemaId != null) {
            cinema(cinemaId); params.put("cinemaId", cinemaId); where += " and x.cinema.cinemaId = :cinemaId";
        }
        return page(FnbItem.class, "select x from FnbItem x join fetch x.cinema c join fetch c.brand join fetch x.brand",
                "select count(x) from FnbItem x", where, "x.cinema.name, x.name, x.fnbId", params, page);
    }

    private Map<Long, String> genresFor(List<Long> ids) {
        Map<Long, Set<String>> result = new HashMap<>();

        if (!ids.isEmpty()) {
            List<MovieGenre> links = em.createQuery(
                    "select g from MovieGenre g join fetch g.genre"
                            + " where g.movie.movieId in :ids"
                            + " order by g.genre.name",
                    MovieGenre.class
            ).setParameter("ids", ids).getResultList();

            for (MovieGenre link : links) {
                String name = GenreNames.display(link.getGenre().getName());

                if (!name.isBlank()) {
                    result.computeIfAbsent(
                            link.getMovie().getMovieId(),
                            ignored -> new TreeSet<>()
                    ).add(name);
                }
            }
        }

        Map<Long, String> names = new HashMap<>();

        result.forEach((id, values) ->
                names.put(id, String.join(", ", values)));

        return names;
    }

    private Map<Long, Long> counts(String jpql, List<Long> ids) {
        Map<Long, Long> result = new HashMap<>();
        if (!ids.isEmpty()) for (Object[] row : em.createQuery(jpql, Object[].class).setParameter("ids", ids).getResultList())
            result.put((Long) row[0], (Long) row[1]);
        return result;
    }

    private <T> Page<T> page(Class<T> type, String select, String count, String where, String order,
                              Map<String, ?> params, int requestedPage) {
        return page(type, select, count, where, order, params, requestedPage, PAGE_SIZE);
    }

    private <T> Page<T> page(Class<T> type, String select, String count, String where, String order,
                              Map<String, ?> params, int requestedPage, int requestedSize) {
        int number = Math.max(0, Math.min(requestedPage, 100_000));
        int pageSize = Math.max(1, Math.min(requestedSize, 100));
        TypedQuery<T> query = em.createQuery(select + where + " order by " + order, type);
        TypedQuery<Long> total = em.createQuery(count + where, Long.class);
        params.forEach((key, value) -> { query.setParameter(key, value); total.setParameter(key, value); });
        return new PageImpl<>(query.setFirstResult(number * pageSize).setMaxResults(pageSize).getResultList(),
                PageRequest.of(number, pageSize), total.getSingleResult());
    }

    private <T> T one(Class<T> type, String query, Long id) {
        return em.createQuery(query, type).setParameter("id", id).getResultStream().findFirst().orElseThrow(CatalogService::missing);
    }
    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy dữ liệu hoặc nhà cung cấp đã ngừng đồng bộ.");
    }
    private static void validateStatus(String status, String... allowed) {
        if (status != null && !status.isBlank() && !List.of(allowed).contains(status))
            throw new CatalogFilterException("status", "Trạng thái không hợp lệ.");
    }
    private static String search(String field, String key, String value, Map<String, Object> params) {
        if (value == null || value.isBlank()) return "";
        String term = value.strip();
        if (term.length() > 255)
            throw new CatalogFilterException(key, "Từ khóa tối đa 255 ký tự.");
        params.put(key, "%" + term.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        return " and lower(" + field + ") like :" + key + " escape '\\'";
    }
    private static String equals(String field, String key, String value, Map<String, Object> params) {
        if (value == null || value.isBlank()) return "";
        params.put(key, value); return " and " + field + " = :" + key;
    }
    public record MovieRow(Movie movie, String genres) {}
    public record CinemaRow(Cinema cinema, long roomCount) {}
    public record RoomRow(Room room, long seatCount) {}
    public record RoomDetail(Cinema cinema, Room room, Map<String, List<Seat>> rows, int seatCount, int columns) {}

    public List<Seat> seatsForShowtime(Long showtimeId) {
        Showtime showtime = one(Showtime.class, "select x from Showtime x where x.showtimeId = :id and "
                + visible("SHOWTIME", "x.showtimeId"), showtimeId);
        ShowtimeBookingRules.assertBookable(showtime);
        if (showtime.getRoom() == null) {
            return Collections.emptyList();
        }
        return em.createQuery("select s from Seat s where s.room.roomId = :roomId and "
                + visible("SEAT", "s.seatId") + " order by length(s.seatRow), s.seatRow, s.seatNumber", Seat.class)
                .setParameter("roomId", showtime.getRoom().getRoomId())
                .getResultList();
    }
}
