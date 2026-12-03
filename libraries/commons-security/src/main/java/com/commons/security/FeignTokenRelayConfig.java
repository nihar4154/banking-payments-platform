package com.commons.security;

import feign.RequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

// Register on an individual Feign client to limit which services receive caller tokens.
public class FeignTokenRelayConfig {
  @Bean
  RequestInterceptor relayUserJwt(@Value("${auth0.audience:}") String audience) {
    return template -> {
      var auth = SecurityContextHolder.getContext().getAuthentication();
      if (auth instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()
          && jwt.getToken().getAudience() != null && jwt.getToken().getAudience().contains(audience)) {
        template.header("Authorization", "Bearer " + jwt.getToken().getTokenValue());
      }
    };
  }
}
