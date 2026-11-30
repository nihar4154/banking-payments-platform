package com.nihar.banking.customer.dto;

import jakarta.validation.constraints.Email;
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

  @Email
  @Size(min = 1, max = 254)
  private String email;

  @Pattern(regexp = "^\\+?[1-9]\\d{1,14}$", message = "E.164 format")
  private String phone;
}
