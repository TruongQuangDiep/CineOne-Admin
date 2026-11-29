package com.example.cineone_admin.controller;

import com.example.cineone_admin.enums.BookingStatus;
import com.example.cineone_admin.exception.BusinessException;
import com.example.cineone_admin.service.BookingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
@RequestMapping("/bookings")
@RequiredArgsConstructor
@Slf4j
public class BookingController {

    private static final List<BookingStatus> ALLOWED_STATUSES = List.of(
            BookingStatus.HELD,
            BookingStatus.CONFIRMED,
            BookingStatus.CANCELLED,
            BookingStatus.EXPIRED
    );

    private final BookingService bookingService;

    @GetMapping
    public String listBookings(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "10") int size,
            Model model) {

        var pageable = PageRequest.of(page, size, Sort.by("createdAt").descending());
        var bookingsPage = bookingService.getBookings(keyword, status, pageable);

        model.addAttribute("activeMenu", "bookings");
        model.addAttribute("bookingsPage", bookingsPage);
        model.addAttribute("keyword", keyword);
        model.addAttribute("status", status);
        model.addAttribute("statuses", ALLOWED_STATUSES);
        return "bookings/list";
    }

    @GetMapping("/{id}")
    public String bookingDetail(
            @PathVariable("id") Long id,
            @RequestParam(name = "supportId", required = false) Long supportId,
            Model model) {
        var booking = bookingService.getBookingEntity(id);
        var bookingResponse = bookingService.mapToResponse(booking);

        model.addAttribute("activeMenu", supportId != null ? "support" : "bookings");
        model.addAttribute("booking", bookingResponse);
        model.addAttribute("bookingEntity", booking);
        int lineSubtotalComparison = bookingService.compareLineSubtotal(booking);
        model.addAttribute("hasSubtotalMismatch", lineSubtotalComparison != 0);
        model.addAttribute("hasUnverifiedSeatPrices", bookingService.hasUnverifiedSeatPrices(booking, lineSubtotalComparison));
        model.addAttribute("statuses", bookingService.allowedStatusChanges(booking));
        model.addAttribute("supportId", supportId);
        return "bookings/detail";
    }

    @PostMapping("/{id}/status")
    public String updateStatus(
            @PathVariable("id") Long id,
            @RequestParam(name = "supportId", required = false) Long supportId,
            @RequestParam(name = "status", required = false) BookingStatus status,
            RedirectAttributes redirectAttributes) {
        try {
            bookingService.updateBookingStatus(id, status);
            redirectAttributes.addFlashAttribute("successMessage", "Cập nhật trạng thái đơn vé thành công!");
        } catch (BusinessException e) {
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        } catch (Exception e) {
            log.error("Không thể cập nhật đơn vé {} sang {}", id, status, e);
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể lưu trạng thái đơn vé. Vui lòng thử lại.");
        }
        if (supportId != null) {
            return "redirect:/bookings/" + id + "?supportId=" + supportId;
        }
        return "redirect:/bookings/" + id;
    }
}
