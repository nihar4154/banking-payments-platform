package com.authuser.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record CreateUserRequest(
    @Email @NotBlank String email,
    @NotBlank String password,
    @NotBlank String customerId,
    @Pattern(regexp = "ROLE_CUSTOMER") String role) {
  @Override
  public String toString() {
    return "CreateUserRequest[customerId=" + customerId + "]";
  }
}
