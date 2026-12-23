package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.booking.BookingResponse;
import com.example.cineone_admin.dto.booking.CreateBookingRequest;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.entity.*;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.exception.ResourceNotFoundException;
import com.example.cineone_admin.repository.BookingSeatRepository;
import com.example.cineone_admin.repository.BookingRepository;
import com.example.cineone_admin.repository.SeatRepository;
import com.example.cineone_admin.repository.ShowtimeRepository;
import com.example.cineone_admin.repository.UserRepository;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BookingServiceTests {

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private ShowtimeRepository showtimeRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private SeatRepository seatRepository;

    @Mock
    private BookingSeatRepository bookingSeatRepository;

    @Mock
    private SeatHoldService seatHoldService;

    @InjectMocks
    private BookingService bookingService;

    private Booking mockBooking;

    @BeforeEach
    void setUp() {
        mockBooking = new Booking();
        mockBooking.setBookingId(1L);
        mockBooking.setBookingCode("BK-TEST01");
        mockBooking.setSubtotal(BigDecimal.valueOf(100000));
        mockBooking.setDiscountAmount(BigDecimal.ZERO);
        mockBooking.setTotalAmount(BigDecimal.valueOf(100000));
        mockBooking.setStatus(BookingStatus.CONFIRMED);
        mockBooking.setCreatedAt(LocalDateTime.now());

        User user = new User();
        user.setUserId(10L);
        user.setFullName("Nguyễn Văn A");
        user.setPhone("0901234567");
        user.setPhoneVerified(true);
        mockBooking.setUser(user);

        Cinema cinema = new Cinema();
        cinema.setName("CGV Landmark 81");

        Room room = new Room();
        room.setName("Cinema 01");
        room.setCinema(cinema);

        Movie movie = new Movie();
        movie.setTitle("Mai");

        Showtime showtime = new Showtime();
        showtime.setShowtimeId(20L);
        showtime.setStartTime(LocalDateTime.now().plusDays(1));
        showtime.setMovie(movie);
        showtime.setRoom(room);
        mockBooking.setShowtime(showtime);
    }

    @Test
    void getBookings_ReturnsMappedPageSuccessfully() {
        var pageable = PageRequest.of(0, 10);
        when(bookingRepository.searchBookings(eq("BK-TEST"), eq(BookingStatus.CONFIRMED), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(mockBooking)));

                Page<BookingResponse> result = bookingService.getBookings("BK-TEST", BookingStatus.CONFIRMED.name(), pageable);

        assertNotNull(result);
        assertEquals(1, result.getTotalElements());
        BookingResponse dto = result.getContent().get(0);
        assertEquals("BK-TEST01", dto.getBookingCode());
        assertEquals("Nguyễn Văn A", dto.getCustomerName());
        assertEquals("Mai", dto.getMovieTitle());
        assertEquals("CGV Landmark 81", dto.getCinemaName());
        assertEquals("Cinema 01", dto.getRoomName());
        assertEquals(BookingStatus.CONFIRMED, dto.getStatus());
    }

    @Test
    void getBookingById_ThrowsExceptionWhenNotFound() {
        when(bookingRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> bookingService.getBookingById(999L));
    }

    @Test
    void updateBookingStatus_UpdatesEntitySuccessfully() {
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(mockBooking));
        when(bookingRepository.changeStatus(1L, BookingStatus.CONFIRMED, BookingStatus.CANCELLED)).thenReturn(1);

        bookingService.updateBookingStatus(1L, BookingStatus.CANCELLED);

        verify(bookingRepository).changeStatus(1L, BookingStatus.CONFIRMED, BookingStatus.CANCELLED);
    }

    @Test
    void updateBookingStatus_RejectsDirectPaidStatus() {
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(mockBooking));
        assertThrows(BusinessException.class, () -> bookingService.updateBookingStatus(1L, BookingStatus.PAID));
        verify(bookingRepository, never()).changeStatus(any(), any(), any());
    }

    @Test
    void mapToResponse_HandlesNullRelationsWithoutNPE() {
        Booking orphan = new Booking();
        orphan.setBookingId(2L);
        orphan.setBookingCode("BK-ORPHAN");
        orphan.setStatus(BookingStatus.PENDING); 

        BookingResponse dto = bookingService.mapToResponse(orphan);

        assertNotNull(dto);
        assertEquals("BK-ORPHAN", dto.getBookingCode());
        assertNull(dto.getCustomerName());
        assertNull(dto.getMovieTitle());
        assertEquals(BookingStatus.PENDING, dto.getStatus()); // Fallback thành công
    }

    @Test
    void createBookingFromMobile_RequiresPhoneVerificationBeforePricingOrSaving() {
        User user = mockBooking.getUser();
        user.setPhoneVerified(false);
        when(userRepository.findById(10L)).thenReturn(Optional.of(user));
        Authentication auth = new UsernamePasswordAuthenticationToken("10", null, List.of());
        CreateBookingRequest request = new CreateBookingRequest(
                20L, List.of(1L), List.of(), null, null, "VOUCHER");

        var error = assertThrows(ResponseStatusException.class,
                () -> bookingService.createBookingFromMobile(request, auth));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
        verifyNoInteractions(showtimeRepository, bookingRepository);
    }

    @Test
    void createBookingFromMobile_RejectsWhenShowtimeAlreadyStarted() {
        User user = mockBooking.getUser();
        Authentication auth = new UsernamePasswordAuthenticationToken("10", "N/A", List.of());
        Showtime pastShowtime = new Showtime();
        pastShowtime.setShowtimeId(20L);
        pastShowtime.setStatus("OPEN");
        pastShowtime.setStartTime(ShowtimeBookingRules.now().minusMinutes(1));

        when(userRepository.findById(10L)).thenReturn(Optional.of(user));
        when(showtimeRepository.findForBookingUpdate(20L)).thenReturn(Optional.of(pastShowtime));

        CreateBookingRequest request = new CreateBookingRequest(
                20L, List.of(1L), List.of(), BigDecimal.valueOf(85000), BigDecimal.ZERO, null
        );

        BusinessException ex = assertThrows(BusinessException.class,
                () -> bookingService.createBookingFromMobile(request, auth));
        assertEquals(ShowtimeBookingRules.MSG_SHOWTIME_STARTED, ex.getMessage());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void createBookingFromMobile_RejectsWhenShowtimeIsNotOpen() {
        User user = mockBooking.getUser();
        Authentication auth = new UsernamePasswordAuthenticationToken("10", "N/A", List.of());
        Showtime closedShowtime = new Showtime();
        closedShowtime.setShowtimeId(20L);
        closedShowtime.setStatus("CLOSED");
        closedShowtime.setStartTime(ShowtimeBookingRules.now().plusHours(2));

        when(userRepository.findById(10L)).thenReturn(Optional.of(user));
        when(showtimeRepository.findForBookingUpdate(20L)).thenReturn(Optional.of(closedShowtime));

        CreateBookingRequest request = new CreateBookingRequest(
                20L, List.of(1L), List.of(), BigDecimal.valueOf(85000), BigDecimal.ZERO, null
        );

        BusinessException ex = assertThrows(BusinessException.class,
                () -> bookingService.createBookingFromMobile(request, auth));
        assertEquals(ShowtimeBookingRules.MSG_SHOWTIME_CLOSED, ex.getMessage());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void createBooking_ShouldUseSameDeadlineForBookingAndFirestore() {
        prepareValidBookingRequest();

        Authentication auth =
                new UsernamePasswordAuthenticationToken(
                        "10", "N/A", List.of());

        CreateBookingRequest request = new CreateBookingRequest(
                20L,
                List.of(1L),
                List.of(),
                BigDecimal.valueOf(85000),
                BigDecimal.ZERO,
                null);

        when(bookingRepository.save(any(Booking.class)))
                .thenAnswer(invocation -> {
                    Booking booking = invocation.getArgument(0);
                    booking.setBookingId(55L);
                    return booking;
                });

        Instant before = Instant.now();

        var result = bookingService.createBookingFromMobile(request, auth);

        Instant after = Instant.now();

        ArgumentCaptor<Instant> deadlineCaptor =
                ArgumentCaptor.forClass(Instant.class);

        verify(seatHoldService).validateAndExtendHoldsForBooking(
                eq(20L),
                eq(10L),
                eq(List.of(1L)),
                deadlineCaptor.capture());

        ArgumentCaptor<Booking> bookingCaptor =
                ArgumentCaptor.forClass(Booking.class);

        verify(bookingRepository).save(bookingCaptor.capture());

        Instant firestoreDeadline = deadlineCaptor.getValue();
        Booking saved = bookingCaptor.getValue();

        // Hạn mới khoảng 10 phút từ lúc tạo đơn.
        // Cho phép chênh dưới một giây do code làm tròn xuống giây.
        assertFalse(firestoreDeadline.isBefore(before.plusSeconds(599)));
        assertFalse(firestoreDeadline.isAfter(after.plusSeconds(600)));

        // Hạn lưu vào đơn phải chính xác bằng hạn gửi sang Firestore.
        assertEquals(
                LocalDateTime.ofInstant(
                        firestoreDeadline, ZoneId.systemDefault()),
                saved.getHoldExpiresAt());

        assertEquals(BookingStatus.HELD, saved.getStatus());
        assertEquals(55L, result.get("bookingId"));
        assertEquals(
                saved.getHoldExpiresAt().toString(),
                result.get("holdExpiresAt"));

        verify(bookingSeatRepository).countConflictingSeats(
                20L,
                List.of(1L),
                List.of(BookingStatus.CANCELLED, BookingStatus.EXPIRED));

        verify(bookingSeatRepository).saveAll(any());
    }

    @Test
    void createBooking_ShouldNotSave_WhenFinalHoldValidationFails() {
        prepareValidBookingRequest();

        Authentication auth =
                new UsernamePasswordAuthenticationToken(
                        "10", "N/A", List.of());

        CreateBookingRequest request = new CreateBookingRequest(
                20L,
                List.of(1L),
                List.of(),
                BigDecimal.valueOf(85000),
                BigDecimal.ZERO,
                null);

        BusinessException failure =
                new BusinessException("Lượt giữ ghế đã hết hạn.");

        when(seatHoldService.validateAndExtendHoldsForBooking(
                eq(20L),
                eq(10L),
                eq(List.of(1L)),
                any(Instant.class)))
                .thenThrow(failure);

        BusinessException actual = assertThrows(
                BusinessException.class,
                () -> bookingService.createBookingFromMobile(request, auth));

        assertSame(failure, actual);

        verify(bookingRepository, never()).save(any());
        verify(bookingSeatRepository, never()).saveAll(any());
    }

    private void prepareValidBookingRequest() {
        User user = mockBooking.getUser();
        Showtime showtime = mockBooking.getShowtime();

        showtime.setStatus("OPEN");
        showtime.setStartTime(ShowtimeBookingRules.now().plusHours(2));
        showtime.setBasePrice(BigDecimal.valueOf(85000));
        showtime.getRoom().setRoomId(30L);

        Seat seat = new Seat();
        seat.setSeatId(1L);
        seat.setRoom(showtime.getRoom());

        when(userRepository.findById(10L))
                .thenReturn(Optional.of(user));

        when(showtimeRepository.findForBookingUpdate(20L))
                .thenReturn(Optional.of(showtime));

        // Lượt chọn ghế ban đầu chỉ còn khoảng hai phút.
        when(seatHoldService.validateHoldsForBooking(
                20L, 10L, List.of(1L)))
                .thenReturn(Instant.now().plusSeconds(120));

        when(seatRepository.findAllById(List.of(1L)))
                .thenReturn(List.of(seat));
    }
}
