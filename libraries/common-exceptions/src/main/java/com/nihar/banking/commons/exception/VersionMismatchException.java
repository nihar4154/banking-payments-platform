package com.nihar.banking.commons.exception;

public class VersionMismatchException extends RuntimeException {
  public VersionMismatchException(String message) {
    super(message);
  }

  public VersionMismatchException(String message, Throwable cause) {
    super(message, cause);
  }
}
