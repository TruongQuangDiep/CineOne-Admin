package com.example.cineone_admin.service;

import com.example.cineone_admin.dto.booking.BookingResponse;
import com.example.cineone_admin.dto.booking.CreateBookingRequest;
import com.example.cineone_admin.entity.Booking;
import com.example.cineone_admin.entity.BookingFnb;
import com.example.cineone_admin.entity.BookingSeat;
import com.example.cineone_admin.entity.FnbItem;
import com.example.cineone_admin.entity.Seat;
import com.example.cineone_admin.entity.Showtime;
import com.example.cineone_admin.entity.User;
import com.example.cineone_admin.entity.VoucherUsage;
import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.enums.SeatStatus;
import com.example.cineone_admin.enums.SeatType;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.exception.ResourceNotFoundException;
import com.example.cineone_admin.repository.BookingFnbRepository;
import com.example.cineone_admin.repository.BookingRepository;
import com.example.cineone_admin.repository.BookingSeatRepository;
import com.example.cineone_admin.repository.FnbItemRepository;
import com.example.cineone_admin.repository.SeatRepository;
import com.example.cineone_admin.repository.ShowtimeRepository;
import com.example.cineone_admin.repository.UserRepository;
import com.example.cineone_admin.repository.VoucherUsageRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BookingService {

    private static final BigDecimal VIP_SURCHARGE = BigDecimal.valueOf(20_000);

    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final UserRepository userRepository;
    private final SeatRepository seatRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final BookingFnbRepository bookingFnbRepository;
    private final FnbItemRepository fnbItemRepository;
    private final VoucherService voucherService;
    private final VoucherUsageRepository voucherUsageRepository;
    private final SeatHoldService seatHoldService;

    @Transactional(readOnly = true)
    public Page<BookingResponse> getBookings(String keyword, String status, Pageable pageable) {
        BookingStatus parsedStatus = parseStatus(status);
        return bookingRepository.searchBookings(keyword, parsedStatus, pageable).map(this::mapToResponse);
    }

    @Transactional(readOnly = true)
    public Booking getBookingEntity(Long id) {
        Booking booking = bookingRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn đặt vé ID: " + id));
        if (booking.getBookingSeats() != null) {
            booking.getBookingSeats().forEach(bs -> {
                if (bs.getSeat() != null) {
                    bs.getSeat().getSeatRow();
                }
            });
        }
        if (booking.getBookingFnbs() != null) {
            booking.getBookingFnbs().forEach(bf -> {
                if (bf.getFnbItem() != null) {
                    bf.getFnbItem().getName();
                }
            });
        }
        return booking;
    }

    @Transactional(readOnly = true)
    public BookingResponse getBookingById(Long id) {
        return mapToResponse(getBookingEntity(id));
    }

    public List<BookingStatus> allowedStatusChanges(Booking booking) {
        return List.of(
                BookingStatus.HELD,
                BookingStatus.CONFIRMED,
                BookingStatus.CANCELLED,
                BookingStatus.EXPIRED
        );
    }

    @Transactional
    public void updateBookingStatus(Long id, BookingStatus target) {
        Booking booking = getBookingEntity(id);
        if (target == null || !allowedStatusChanges(booking).contains(target)) {
            throw new BusinessException("Không thể chuyển đơn vé sang trạng thái đã chọn.");
        }
        if (booking.getStatus() == target) {
            return;
        }
        if (bookingRepository.changeStatus(id, booking.getStatus(), target) != 1) {
            throw new BusinessException("Trạng thái đơn đã thay đổi. Vui lòng kiểm tra lại.");
        }
    }

    public BookingResponse mapToResponse(Booking booking) {
        BookingResponse res = new BookingResponse();
        res.setBookingId(booking.getBookingId());
        res.setBookingCode(booking.getBookingCode());
        res.setSubtotal(booking.getSubtotal());
        res.setDiscountAmount(booking.getDiscountAmount());
        res.setTotalAmount(booking.getTotalAmount());
        res.setHoldExpiresAt(booking.getHoldExpiresAt());
        res.setCreatedAt(booking.getCreatedAt());

        if (booking.getStatus() != null) {
            res.setStatus(booking.getStatus());
        }

        if (booking.getUser() != null) {
            res.setUserId(booking.getUser().getUserId());
            res.setCustomerName(booking.getUser().getFullName());
            res.setCustomerPhone(booking.getUser().getPhone());
        }

        if (booking.getShowtime() != null) {
            res.setShowtimeId(booking.getShowtime().getShowtimeId());
            res.setShowtimeStart(booking.getShowtime().getStartTime());
            if (booking.getShowtime().getMovie() != null) {
                res.setMovieTitle(booking.getShowtime().getMovie().getTitle());
            }
            if (booking.getShowtime().getRoom() != null) {
                res.setRoomName(booking.getShowtime().getRoom().getName());
                if (booking.getShowtime().getRoom().getCinema() != null) {
                    res.setCinemaName(booking.getShowtime().getRoom().getCinema().getName());
                }
            }
        }
        return res;
    }

    private BookingStatus parseStatus(String status) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) {
            return null;
        }

        try {
            return BookingStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> createBookingFromMobile(CreateBookingRequest request, Authentication authentication) {
        User user = bookingUser(authentication);
        PaymentAuthorization.requireVerifiedPhone(user);
        Long showtimeId = request.showtimeId();

        Showtime showtime = showtimeRepository.findForBookingUpdate(showtimeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu ID: " + showtimeId));

        ShowtimeBookingRules.assertBookable(showtime);

        seatHoldService.validateHoldsForBooking(
                showtimeId,
                user.getUserId(),
                request.seatIds());

        long conflictingSeats = bookingSeatRepository.countConflictingSeats(
                showtimeId,
                request.seatIds(),
                List.of(BookingStatus.CANCELLED, BookingStatus.EXPIRED));

        if (conflictingSeats > 0) {
            throw new BusinessException(
                    "Có ghế đã thuộc đơn đặt vé khác. Vui lòng chọn lại ghế.");
        }

        List<BookingSeat> seats = priceSeats(request.seatIds(), showtime);
        List<BookingFnb> food = priceFnb(request.fnbItems(), showtime.getRoom().getCinema().getCinemaId());
        BigDecimal subtotal = seats.stream().map(BookingSeat::getSeatPrice).reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(food.stream().map(BookingService::lineAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        if (request.subtotal() != null && request.subtotal().compareTo(subtotal) != 0) {
            String message = request.fnbItems() == null
                    ? "Không thể đối chiếu giá giỏ hàng. Vui lòng cập nhật ứng dụng và chọn lại ghế, bắp nước."
                    : "Giá giỏ hàng đã thay đổi. Vui lòng chọn lại ghế và bắp nước.";
            throw new BusinessException(message);
        }
        VoucherUsage usage = request.voucherCode() == null || request.voucherCode().isBlank() ? null
                : voucherService.prepareVoucherUsage(request.voucherCode(), subtotal.longValue(), user);
        BigDecimal discount = usage == null ? BigDecimal.ZERO : usage.getDiscountAmount();
        if (request.discountAmount() != null && request.discountAmount().compareTo(discount) != 0) {
            throw new BusinessException("Mức giảm giá đã thay đổi. Vui lòng áp dụng lại voucher.");
        }


        Instant paymentExpiresAt = Instant.now()
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .plusSeconds(10 * 60);

        seatHoldService.validateAndExtendHoldsForBooking(
                showtimeId,
                user.getUserId(),
                request.seatIds(),
                paymentExpiresAt);
        Booking booking = new Booking();
        booking.setUser(user);
        booking.setShowtime(showtime);
        booking.setBookingCode("CNE" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        booking.setStatus(BookingStatus.HELD);
        booking.setHoldExpiresAt(
            LocalDateTime.ofInstant(
                    paymentExpiresAt,
                    ZoneId.systemDefault()));
        booking.setSubtotal(subtotal);
        booking.setDiscountAmount(discount);
        booking.setTotalAmount(subtotal.subtract(discount));
        Booking saved = bookingRepository.save(booking);
        seats.forEach(seat -> seat.setBooking(saved));
        bookingSeatRepository.saveAll(seats);
        if (!food.isEmpty()) {
            food.forEach(item -> item.setBooking(saved));
            bookingFnbRepository.saveAll(food);
        }
        if (usage != null && discount.signum() > 0) {
            usage.setBooking(saved);
            voucherUsageRepository.save(usage);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("bookingId", saved.getBookingId());
        result.put("bookingCode", saved.getBookingCode());
        result.put("status", saved.getStatus().name());
        result.put("totalAmount", saved.getTotalAmount());
        result.put("holdExpiresAt", saved.getHoldExpiresAt().toString());
        result.put("discountAmount", discount);
        result.put("showtimeId", showtimeId);
        return result;
    }

    private User bookingUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            throw new BusinessException("Vui lòng đăng nhập để đặt vé.");
        }
        String principal = authentication.getName();
        Optional<User> user;
        try {
            user = userRepository.findById(Long.parseLong(principal));
        } catch (NumberFormatException e) {
            user = userRepository.findByEmail(principal).or(() -> userRepository.findByPhone(principal));
        }
        return user.orElseThrow(() -> new BusinessException("Không tìm thấy tài khoản đặt vé."));
    }

    private List<BookingSeat> priceSeats(List<Long> ids, Showtime showtime) {
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new BusinessException("Danh sách ghế có ghế bị trùng.");
        }
        List<Seat> seats = seatRepository.findAllById(ids);
        Long roomId = showtime.getRoom().getRoomId();
        if (seats.size() != ids.size() || seats.stream().anyMatch(seat ->
                !Objects.equals(roomId, seat.getRoom().getRoomId()) || seat.getStatus() != SeatStatus.ACTIVE)) {
            throw new BusinessException("Có ghế không còn hoạt động hoặc không thuộc phòng chiếu này.");
        }
        BigDecimal basePrice = showtime.getBasePrice();
        if (basePrice == null || basePrice.signum() < 0) {
            throw new BusinessException("Suất chiếu chưa có giá vé hợp lệ.");
        }
        return seats.stream().map(seat -> {
            BookingSeat line = new BookingSeat();
            line.setSeat(seat);
            line.setSeatType(seat.getSeatType().name());
            line.setSeatPrice(seat.getSeatType() == SeatType.VIP ? basePrice.add(VIP_SURCHARGE) : basePrice);
            return line;
        }).toList();
    }

    private List<BookingFnb> priceFnb(List<CreateBookingRequest.FnbLine> items, Long cinemaId) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        Map<Long, Integer> quantities = new HashMap<>();
        for (var item : items) {
            if (quantities.putIfAbsent(item.fnbId(), item.quantity()) != null) {
                throw new BusinessException("Danh sách đồ ăn và nước uống có món bị trùng.");
            }
        }
        List<FnbItem> products = fnbItemRepository.findAllById(quantities.keySet());
        if (products.size() != quantities.size()) {
            throw new BusinessException("Có món đồ ăn hoặc nước uống không tồn tại.");
        }
        List<BookingFnb> lines = new ArrayList<>();
        for (FnbItem product : products) {
            if (!Objects.equals(cinemaId, product.getCinema().getCinemaId()) || !"ACTIVE".equals(product.getStatus())
                    || product.getPrice() == null || product.getPrice().signum() < 0) {
                throw new BusinessException("Có món không còn bán hoặc không thuộc rạp của suất chiếu.");
            }
            BookingFnb line = new BookingFnb();
            line.setFnbItem(product);
            line.setQuantity(quantities.get(product.getFnbId()));
            line.setUnitPrice(product.getPrice());
            lines.add(line);
        }
        return lines;
    }

    public int compareLineSubtotal(Booking booking) {
        BigDecimal seats = booking.getBookingSeats().stream().map(BookingSeat::getSeatPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal food = booking.getBookingFnbs().stream().map(BookingService::lineAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return seats.add(food).compareTo(booking.getSubtotal());
    }

    public boolean hasUnverifiedSeatPrices(Booking booking, int subtotalComparison) {
        return subtotalComparison > 0
                || (subtotalComparison != 0 && booking.getBookingSeats().size() > 1
                && booking.getBookingSeats().stream().allMatch(seat ->
                        seat.getSeatPrice().compareTo(booking.getTotalAmount()) == 0));
    }

    private static BigDecimal lineAmount(BookingFnb food) {
        return food.getUnitPrice().multiply(BigDecimal.valueOf(food.getQuantity()));
    }

}
