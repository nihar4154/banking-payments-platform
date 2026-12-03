package com.nihar.banking.customer.controller;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
public class CustomerAccess {
  public boolean allowed(String externalId) {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return staff()
        || (auth.getPrincipal() instanceof Jwt jwt
            && externalId.equals(jwt.getClaimAsString("customer_id")));
  }

  public boolean staff() {
    return has("SCOPE_admin:users.write") || has("SCOPE_admin:customers.support");
  }

  public boolean canReadContact() {
    return has("SCOPE_admin:customers.contact");
  }

  private boolean has(String authority) {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return auth.getAuthorities().stream().anyMatch(a -> authority.equals(a.getAuthority()));
  }
}
