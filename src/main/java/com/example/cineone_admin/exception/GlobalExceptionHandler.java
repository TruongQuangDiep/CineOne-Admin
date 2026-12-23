package com.example.cineone_admin.exception;

import com.example.cineone_admin.dto.common.ApiResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(annotations = RestController.class)
public class GlobalExceptionHandler {

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<ApiResponse<Void>> handleInvalidInput() {
        return ResponseEntity.badRequest().body(ApiResponse.error(400, "Dữ liệu gửi lên không hợp lệ."));
    }

    @ExceptionHandler(PhoneVerificationRequiredException.class)
    public ResponseEntity<ApiResponse<Void>> handlePhoneVerification(PhoneVerificationRequiredException ex) {
        ApiResponse<Void> response = ApiResponse.error(ex.getStatusCode().value(), ex.getReason());
        response.setErrorCode("PHONE_VERIFICATION_REQUIRED");
        return ResponseEntity.status(ex.getStatusCode()).body(response);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<Void>> handleResponseStatusException(ResponseStatusException ex) {
        int code = ex.getStatusCode().value();
        String msg = ex.getReason() != null && !ex.getReason().isBlank()
                ? ex.getReason()
                : "Yêu cầu không hợp lệ.";
        return ResponseEntity.status(ex.getStatusCode())
                .body(ApiResponse.error(code, msg));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(BusinessException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(400, ex.getMessage()));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(404, ex.getMessage()));
    }

    @ExceptionHandler(AiExtractionException.class)
    public ResponseEntity<ApiResponse<Void>> handleAiException(AiExtractionException ex) {
        HttpStatus status = switch (ex.getKind()) {
            case INVALID_INPUT, PRIVACY_REJECTED -> HttpStatus.BAD_REQUEST;
            case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case CONFIGURATION, PROVIDER_ERROR -> HttpStatus.SERVICE_UNAVAILABLE;
            case INVALID_RESPONSE, BLOCKED -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status)
                .body(ApiResponse.error(status.value(), ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String errorMsg = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .findFirst()
                .orElse("Dữ liệu không hợp lệ");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(400, errorMsg));
    }
}
