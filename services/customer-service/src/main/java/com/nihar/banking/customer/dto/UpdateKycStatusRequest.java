package com.nihar.banking.customer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class UpdateKycStatusRequest {
  @NotBlank
  @Pattern(regexp = "(?i)VERIFIED|REJECTED", message = "Use VERIFIED or REJECTED")
  private String kycStatus;
}
