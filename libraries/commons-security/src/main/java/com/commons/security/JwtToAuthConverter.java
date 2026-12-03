package com.commons.security;

import java.util.LinkedHashSet;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

public class JwtToAuthConverter implements Converter<Jwt, AbstractAuthenticationToken> {
  private final JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter();

  @Override
  public AbstractAuthenticationToken convert(Jwt jwt) {
    var authorities = new LinkedHashSet<>(scopes.convert(jwt));
    if (jwt.getClaims().get("permissions") instanceof java.util.Collection<?> permissions) {
      for (Object permission : permissions) {
        if (permission instanceof String name && !name.isBlank()) {
          authorities.add(new SimpleGrantedAuthority("SCOPE_" + name));
        }
      }
    }
    return new JwtAuthenticationToken(jwt, authorities);
  }
}
