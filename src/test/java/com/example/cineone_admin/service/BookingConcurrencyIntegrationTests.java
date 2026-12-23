package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.booking.CreateBookingRequest;
import com.example.cineone_admin.entity.*;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.model.RoomType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest(
        properties = {
                "spring.datasource.url=jdbc:mysql://127.0.0.1:3308/cineone_booking_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Ho_Chi_Minh",
                "spring.datasource.username=root",
                "spring.datasource.password=",
                "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.MySQLDialect",
                "spring.sql.init.mode=never"
        },
        showSql = false
)
@AutoConfigureTestDatabase(
        replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(BookingService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfSystemProperty(
        named = "cineone.mysql.tests",
        matches = "true")
class BookingConcurrencyIntegrationTests {

    @Autowired
    private BookingService bookingService;

    @Autowired
    private EntityManager em;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private SeatHoldService seatHoldService;

    @MockitoBean
    private VoucherService voucherService;

    private Long userId;
    private Long showtimeId;
    private Long seatId;

    @BeforeEach
    void prepareDatabase() {
        TransactionTemplate tx =
                new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> {
            String suffix = UUID.randomUUID()
                    .toString().substring(0, 8);

            MembershipTier tier = new MembershipTier();
            tier.setName("TEST_" + suffix);
            em.persist(tier);

            User user = new User();
            user.setEmail("booking-" + suffix + "@example.invalid");
            user.setFullName("Booking concurrency test");
            user.setPasswordHash("test-fixture-unused");
            user.setPhone("090" + Math.abs(
                    UUID.randomUUID().getLeastSignificantBits()
                            % 10000000L));
            user.setPhoneVerified(true);
            user.setEmailVerified(true);
            user.setStatus("ACTIVE");
            user.setMembershipTier(tier);
            em.persist(user);

            CinemaBrand brand = new CinemaBrand();
            brand.setName("TEST_BRAND_" + suffix);
            em.persist(brand);

            Cinema cinema = new Cinema();
            cinema.setName("Test cinema");
            cinema.setAddress("Test address");
            cinema.setBrand(brand);
            em.persist(cinema);

            String roomTypeCode =
                    RoomType.STANDARD.getDatabaseValue();

            if (em.find(RoomTypeCatalog.class, roomTypeCode) == null) {
                em.persist(new RoomTypeCatalog(RoomType.STANDARD));
                em.flush();
            }

            Room room = new Room();
            room.setName("Test room");
            room.setCinema(cinema);
            room.setRoomType(RoomType.STANDARD);
            em.persist(room);

            Movie movie = new Movie();
            movie.setTitle("Test movie");
            movie.setDuration(120);
            em.persist(movie);

            Showtime showtime = new Showtime();
            showtime.setMovie(movie);
            showtime.setRoom(room);
            showtime.setStatus("OPEN");
            showtime.setStartTime(
                    ShowtimeBookingRules.now().plusHours(2));
            showtime.setEndTime(
                    showtime.getStartTime().plusHours(2));
            showtime.setBasePrice(BigDecimal.valueOf(85000));
            em.persist(showtime);

            Seat seat = new Seat();
            seat.setRoom(room);
            seat.setSeatRow("A");
            seat.setSeatNumber(1);
            em.persist(seat);

            em.flush();

            userId = user.getUserId();
            showtimeId = showtime.getShowtimeId();
            seatId = seat.getSeatId();
        });
    }

    @Test
    void concurrentRequests_ShouldCreateOnlyOneBooking()
            throws Exception {

        CountDownLatch firstHasLock = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        AtomicInteger validationCalls = new AtomicInteger();

        // Giữ yêu cầu thứ nhất lại sau khi đã khóa suất chiếu.
        when(seatHoldService.validateHoldsForBooking(
                eq(showtimeId), eq(userId), eq(List.of(seatId))))
                .thenAnswer(invocation -> {
                    if (validationCalls.incrementAndGet() == 1) {
                        firstHasLock.countDown();

                        if (!releaseFirst.await(15, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to release first request");
                        }
                    }

                    return Instant.now().plusSeconds(120);
                });

        CreateBookingRequest request = new CreateBookingRequest(
                showtimeId,
                List.of(seatId),
                List.of(),
                BigDecimal.valueOf(85000),
                BigDecimal.ZERO,
                null);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        try {
            Future<String> first = executor.submit(
                    () -> createBooking(request));

            assertTrue(
                    firstHasLock.await(10, TimeUnit.SECONDS),
                    "Yêu cầu thứ nhất chưa đến bước giữ khóa");

            Future<String> second = executor.submit(() -> {
                secondStarted.countDown();
                return createBooking(request);
            });

            assertTrue(
                    secondStarted.await(5, TimeUnit.SECONDS),
                    "Yêu cầu thứ hai chưa bắt đầu");

            // Yêu cầu thứ hai phải chờ khóa của yêu cầu thứ nhất.
            assertThrows(
                    TimeoutException.class,
                    () -> second.get(500, TimeUnit.MILLISECONDS));

            releaseFirst.countDown();

            assertEquals(
                    "CREATED",
                    first.get(15, TimeUnit.SECONDS));

            assertEquals(
                    "CONFLICT",
                    second.get(15, TimeUnit.SECONDS));

            TransactionTemplate tx =
                    new TransactionTemplate(transactionManager);

            Long bookingCount = tx.execute(status ->
                    em.createQuery("""
                            select count(b)
                            from Booking b
                            where b.showtime.showtimeId = :id
                            """, Long.class)
                            .setParameter("id", showtimeId)
                            .getSingleResult());

            Long seatCount = tx.execute(status ->
                    em.createQuery("""
                            select count(bs)
                            from BookingSeat bs
                            where bs.booking.showtime.showtimeId = :id
                              and bs.seat.seatId = :seatId
                            """, Long.class)
                            .setParameter("id", showtimeId)
                            .setParameter("seatId", seatId)
                            .getSingleResult());

            assertEquals(Long.valueOf(1), bookingCount);
            assertEquals(Long.valueOf(1), seatCount);

            // Chỉ yêu cầu thành công mới được gia hạn ghế.
            verify(seatHoldService, times(1))
                    .validateAndExtendHoldsForBooking(
                            eq(showtimeId),
                            eq(userId),
                            eq(List.of(seatId)),
                            any(Instant.class));

        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private String createBooking(CreateBookingRequest request) {
        var authentication =
                new UsernamePasswordAuthenticationToken(
                        userId.toString(), "N/A", List.of());

        try {
            bookingService.createBookingFromMobile(
                    request, authentication);
            return "CREATED";

        } catch (BusinessException e) {
            if (Optional.ofNullable(e.getMessage())
                    .orElse("")
                    .contains("Có ghế đã thuộc đơn đặt vé khác")) {
                return "CONFLICT";
            }

            // Các lỗi khác phải làm test thất bại.
            throw e;
        }
    }
}