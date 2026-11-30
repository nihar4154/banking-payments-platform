package com.nihar.banking.customer.dto;

import com.nihar.banking.commons.dto.KycStatus;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomerCreatedResponse {
  private String externalId;
  private KycStatus kycStatus;
  private Integer version;
  private LocalDateTime createdAt;
}
