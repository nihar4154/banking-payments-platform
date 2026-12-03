package com.commons.security;

import java.util.Optional;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

public class CurrentUser {
  public Optional<String> customerId() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
      return Optional.ofNullable(jwt.getClaimAsString("customer_id"));
    }
    return Optional.empty();
  }

  public boolean hasScope(String scope) {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return auth != null && auth.getAuthorities().stream()
        .anyMatch(authority -> ("SCOPE_" + scope).equals(authority.getAuthority()));
  }
}
