package com.example.cineone_admin.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;

@Order(Ordered.LOWEST_PRECEDENCE)
@ControllerAdvice(basePackages = "com.example.cineone_admin.controller")
public class WebExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ModelAndView handleResponseStatus(ResponseStatusException ex, HttpServletRequest request) {
        int code = ex.getStatusCode().value();
        HttpStatus status = HttpStatus.resolve(code);
        if (status == null) {
            status = HttpStatus.BAD_REQUEST;
        }
        String message = (ex.getReason() != null && !ex.getReason().isBlank())
                ? ex.getReason()
                : defaultMessage(status);
        return buildErrorView(status, message, request);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ModelAndView handleNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        String message = (ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Không tìm thấy dữ liệu yêu cầu.";
        return buildErrorView(HttpStatus.NOT_FOUND, message, request);
    }

    @ExceptionHandler(BusinessException.class)
    public ModelAndView handleBusiness(BusinessException ex, HttpServletRequest request) {
        String message = (ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Yêu cầu không hợp lệ.";
        return buildErrorView(HttpStatus.BAD_REQUEST, message, request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ModelAndView handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        return buildErrorView(HttpStatus.BAD_REQUEST, "Tham số truy vấn không hợp lệ.", request);
    }

    private ModelAndView buildErrorView(HttpStatus status, String message, HttpServletRequest request) {
        String uri = request != null ? request.getRequestURI() : "";
        ModelAndView mav = new ModelAndView("error/error");
        mav.setStatus(status);
        mav.addObject("statusCode", status.value());
        mav.addObject("errorTitle", titleFor(status));
        mav.addObject("errorMessage", message);
        mav.addObject("backUrl", backUrlFor(uri));
        mav.addObject("activeMenu", activeMenuFor(uri));
        return mav;
    }

    private String titleFor(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "Không tìm thấy dữ liệu";
            case FORBIDDEN -> "Không có quyền truy cập";
            case BAD_REQUEST -> "Yêu cầu không hợp lệ";
            default -> "Đã xảy ra lỗi";
        };
    }

    private String defaultMessage(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "Không tìm thấy dữ liệu yêu cầu.";
            case FORBIDDEN -> "Bạn không có quyền truy cập trang này.";
            case BAD_REQUEST -> "Tham số hoặc dữ liệu gửi lên không hợp lệ.";
            default -> "Hệ thống gặp sự cố trong quá trình xử lý.";
        };
    }

    private String backUrlFor(String uri) {
        if (uri == null || uri.isBlank()) {
            return "/dashboard";
        }
        if (uri.startsWith("/movies")) return "/movies";
        if (uri.startsWith("/cinemas")) return "/cinemas";
        if (uri.startsWith("/showtimes")) return "/showtimes";
        if (uri.startsWith("/fnb")) return "/fnb";
        if (uri.startsWith("/bookings")) return "/bookings";
        if (uri.startsWith("/payments")) return "/payments";
        if (uri.startsWith("/vouchers")) return "/vouchers";
        if (uri.startsWith("/users")) return "/users";
        return "/dashboard";
    }

    private String activeMenuFor(String uri) {
        if (uri == null || uri.isBlank()) {
            return "dashboard";
        }
        if (uri.startsWith("/movies")) return "movies";
        if (uri.startsWith("/cinemas")) return "cinemas";
        if (uri.startsWith("/showtimes")) return "showtimes";
        if (uri.startsWith("/fnb")) return "fnb";
        if (uri.startsWith("/bookings")) return "bookings";
        if (uri.startsWith("/payments")) return "payments";
        if (uri.startsWith("/vouchers")) return "vouchers";
        if (uri.startsWith("/users")) return "users";
        return "dashboard";
    }
}
