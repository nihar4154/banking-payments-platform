package com.commons.exception;

import com.nihar.banking.commons.dto.ErrorResponse;
import com.nihar.banking.commons.exception.ConflictException;
import com.nihar.banking.commons.exception.PreconditionRequiredException;
import com.nihar.banking.commons.exception.ResourceNotFoundException;
import com.nihar.banking.commons.exception.VersionMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
  @ExceptionHandler(ConflictException.class)
  ResponseEntity<ErrorResponse> handleConflict(ConflictException exception) {
    return error(HttpStatus.CONFLICT, exception);
  }

  @ExceptionHandler(ResourceNotFoundException.class)
  ResponseEntity<ErrorResponse> handleNotFound(ResourceNotFoundException exception) {
    return error(HttpStatus.NOT_FOUND, exception);
  }

  @ExceptionHandler(PreconditionRequiredException.class)
  ResponseEntity<ErrorResponse> handlePreconditionRequired(PreconditionRequiredException exception) {
    return error(HttpStatus.PRECONDITION_REQUIRED, exception);
  }

  @ExceptionHandler(VersionMismatchException.class)
  ResponseEntity<ErrorResponse> handleVersionMismatch(VersionMismatchException exception) {
    return error(HttpStatus.PRECONDITION_FAILED, exception);
  }

  private ResponseEntity<ErrorResponse> error(HttpStatus status, RuntimeException exception) {
    String message = exception.getMessage();
    ErrorResponse.ErrorDetail detail =
        ErrorResponse.ErrorDetail.builder()
            .code(status.name())
            .message(message)
            .details(message)
            .build();
    return ResponseEntity.status(status)
        .body(ErrorResponse.builder().error(detail).build());
  }
}
