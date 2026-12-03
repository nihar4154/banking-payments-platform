package com.nihar.banking.customer.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateCustomerRequest {
  @Pattern(regexp = "(?s).*\\S.*")
  @Size(max = 80)
  private String firstName;

  @Pattern(regexp = "(?s).*\\S.*")
  @Size(max = 80)
  private String lastName;

  @jakarta.validation.constraints.Null(message = "Email is immutable")
  private String email;

  @jakarta.validation.constraints.Null(message = "External ID is immutable")
  private String externalId;

  @Pattern(regexp = "(?s).*\\S.*")
  @Size(max = 512)
  private String address;

  @Pattern(regexp = "\\S{1,80}\\s+\\S(?:.{0,79})", message = "Provide first and last name")
  private String fullName;

  @jakarta.validation.constraints.AssertTrue(message = "Use fullName or separate name fields")
  public boolean isNameUnambiguous() {
    return fullName == null || (firstName == null && lastName == null);
  }

  @Pattern(regexp = "^\\+?[1-9]\\d{1,14}$", message = "E.164 format")
  private String phone;
}
