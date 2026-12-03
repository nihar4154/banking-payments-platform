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
  @ExceptionHandler({com.commons.exception.ConflictException.class, com.commons.exception.VersionMismatchException.class})
  ResponseEntity<ErrorResponse> handleConflict(RuntimeException exception) {
    return error(HttpStatus.CONFLICT, exception);
  }

  @ExceptionHandler({com.commons.exception.ForbiddenException.class, com.commons.exception.OwnerAccessDeniedException.class, com.commons.exception.UnauthorizedAccessException.class})
  ResponseEntity<ErrorResponse> handleForbidden(RuntimeException exception) {
    return error(HttpStatus.FORBIDDEN, exception);
  }

  @ExceptionHandler({com.commons.exception.BadRequestException.class, com.commons.exception.InvalidTransitionException.class, com.commons.exception.ValidationException.class})
  ResponseEntity<ErrorResponse> handleBadRequest(RuntimeException exception) {
    return error(HttpStatus.BAD_REQUEST, exception);
  }

  @ExceptionHandler({com.commons.exception.AccountNotFoundException.class, com.commons.exception.CustomerNotFoundException.class, com.commons.exception.ConsentNotFoundException.class, com.commons.exception.ResourceNotFoundException.class})
  ResponseEntity<ErrorResponse> handleNotFound(RuntimeException exception) {
    return error(HttpStatus.NOT_FOUND, exception);
  }

  @ExceptionHandler({com.commons.exception.JwtAuthenticationException.class})
  ResponseEntity<ErrorResponse> handleUnauthorized(RuntimeException exception) {
    return error(HttpStatus.UNAUTHORIZED, exception);
  }

  @ExceptionHandler({com.commons.exception.UpstreamException.class})
  ResponseEntity<ErrorResponse> handleBadGateway(RuntimeException exception) {
    return error(HttpStatus.BAD_GATEWAY, exception);
  }

  @ExceptionHandler({com.commons.exception.PreconditionRequiredException.class})
  ResponseEntity<ErrorResponse> handlePreconditionRequired(RuntimeException exception) {
    return error(HttpStatus.PRECONDITION_REQUIRED, exception);
  }

  @ExceptionHandler({com.commons.exception.InsufficientFundsException.class})
  ResponseEntity<ErrorResponse> handleUnprocessableEntity(RuntimeException exception) {
    return error(HttpStatus.UNPROCESSABLE_ENTITY, exception);
  }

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
