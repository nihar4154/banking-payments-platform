package com.nihar.banking.customer.client;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.ToString;

@Data
@AllArgsConstructor
public class CustomerRegistrationRequest {
  private String email;
  @ToString.Exclude private String password;
  private String customerId; // Link to customer-service record
  private String role; // Auth0 role name; AuthUser rejects unknown values
}
