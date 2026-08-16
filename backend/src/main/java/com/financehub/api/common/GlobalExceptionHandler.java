package com.financehub.api.common;

import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest().body(ApiError.of("validation_error", message));
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ApiError> handleBadCredentials(BadCredentialsException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiError.of("invalid_credentials", ex.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(ApiError.of("invalid_request", ex.getMessage()));
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(EntityNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiError.of("not_found", ex.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiError.of("forbidden", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.imports.UnsupportedFormatException.class)
    public ResponseEntity<ApiError> handleUnsupportedFormat(
            com.financehub.application.imports.UnsupportedFormatException ex) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiError.of("unsupported_format", ex.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiError> handleConflict(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("conflict", ex.getMessage()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrity(DataIntegrityViolationException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("duplicate_entry", "Resource already exists"));
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handlePayloadTooLarge(
            org.springframework.web.multipart.MaxUploadSizeExceededException ex,
            HttpServletRequest request) {
        String code = request.getRequestURI().startsWith("/api/v1/receipts")
                ? "file_too_large"
                : "payload_too_large";
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ApiError.of(code, "File exceeds maximum size"));
    }

    @ExceptionHandler(com.financehub.application.imports.OkRowNotEditableException.class)
    public ResponseEntity<ApiError> handleOkRowNotEditable(
            com.financehub.application.imports.OkRowNotEditableException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiError.of("ok_row_not_editable", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.imports.JobNotPendingException.class)
    public ResponseEntity<ApiError> handleJobNotPending(
            com.financehub.application.imports.JobNotPendingException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("job_not_pending", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.OcrUnavailableException.class)
    public ResponseEntity<ApiError> handleOcrUnavailable(
            com.financehub.application.receipts.OcrUnavailableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(ApiError.of("ocr_unavailable", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.UnsupportedReceiptMediaTypeException.class)
    public ResponseEntity<ApiError> handleUnsupportedReceiptMedia(
            com.financehub.application.receipts.UnsupportedReceiptMediaTypeException ex) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiError.of("unsupported_media_type", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ReceiptFileTooLargeException.class)
    public ResponseEntity<ApiError> handleReceiptFileTooLarge(
            com.financehub.application.receipts.ReceiptFileTooLargeException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ApiError.of("file_too_large", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.AccountNotOwnedException.class)
    public ResponseEntity<ApiError> handleAccountNotOwned(
            com.financehub.application.receipts.AccountNotOwnedException ex) {
        return ResponseEntity.badRequest()
                .body(ApiError.of("account_not_owned", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.CategoryNotOwnedException.class)
    public ResponseEntity<ApiError> handleCategoryNotOwned(
            com.financehub.application.receipts.CategoryNotOwnedException ex) {
        return ResponseEntity.badRequest()
                .body(ApiError.of("category_not_owned", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ReceiptJobNotPendingException.class)
    public ResponseEntity<ApiError> handleReceiptJobNotPending(
            com.financehub.application.receipts.ReceiptJobNotPendingException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("job_not_pending", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ReceiptItemNotEditableException.class)
    public ResponseEntity<ApiError> handleReceiptItemNotEditable(
            com.financehub.application.receipts.ReceiptItemNotEditableException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("item_already_committed", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.IncompleteReceiptItemException.class)
    public ResponseEntity<ApiError> handleIncompleteReceiptItem(
            com.financehub.application.receipts.IncompleteReceiptItemException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("incomplete_item", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ErrorItemSelectedException.class)
    public ResponseEntity<ApiError> handleErrorItemSelected(
            com.financehub.application.receipts.ErrorItemSelectedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("error_item_selected", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.NothingToCommitException.class)
    public ResponseEntity<ApiError> handleNothingToCommit(
            com.financehub.application.receipts.NothingToCommitException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("nothing_to_commit", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ReceiptJobExpiredException.class)
    public ResponseEntity<ApiError> handleReceiptJobExpired(
            com.financehub.application.receipts.ReceiptJobExpiredException ex) {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(ApiError.of("job_expired", ex.getMessage()));
    }
}
