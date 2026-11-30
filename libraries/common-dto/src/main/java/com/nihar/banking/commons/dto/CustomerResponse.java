package com.nihar.banking.commons.dto;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomerResponse {
  private String id;
  private String firstName;
  private String lastName;
  private String email;
  private String phone;
  private String address;
  private String externalId;
  private Boolean active;
  private KycStatus kycStatus;
  private LocalDateTime createdAt;
  private LocalDateTime updatedAt;
  private Integer version;
}
