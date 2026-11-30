package com.nihar.banking.commons.exception;

public class PreconditionRequiredException extends RuntimeException {
  public PreconditionRequiredException(String message) {
    super(message);
  }

  public PreconditionRequiredException(String message, Throwable cause) {
    super(message, cause);
  }
}
