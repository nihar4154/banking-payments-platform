package com.commons.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.util.Assert;

@Configuration(proxyBeanMethods = false)
@Import({JwtToAuthConverter.class, CurrentUser.class})
public class DefaultSecurityConfig {
  @Bean
  JwtDecoder jwtDecoder(
      @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
      @Value("${auth0.audience}") String audience) {
    Assert.hasText(issuer, "JWT issuer is required");
    Assert.hasText(audience, "JWT audience is required");
    return new SupplierJwtDecoder(() -> {
      var decoder = NimbusJwtDecoder.withIssuerLocation(issuer).build();
      decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
          JwtValidators.createDefaultWithIssuer(issuer),
          new JwtClaimValidator<java.util.List<String>>("aud",
              audiences -> audiences != null && audiences.contains(audience))));
      return decoder;
    });
  }
}
