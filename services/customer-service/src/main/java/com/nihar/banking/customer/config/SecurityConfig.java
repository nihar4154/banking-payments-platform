package com.nihar.banking.customer.config;

import com.commons.security.DefaultSecurityConfig;
import com.commons.security.JwtToAuthConverter;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  private static final PathPatternRequestMatcher CUSTOMER_CREATION =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/customers");

  private static HttpSecurity authorize(HttpSecurity http) throws Exception {
    return http.authorizeHttpRequests(
        authorize ->
            authorize
                .dispatcherTypeMatchers(DispatcherType.ERROR)
                .permitAll()
                .requestMatchers(HttpMethod.GET, "/actuator/health", "/api/v1/customers/health")
                .permitAll()
                .requestMatchers(CUSTOMER_CREATION)
                .permitAll()
                .anyRequest()
                .authenticated());
  }

  @Bean
  @Profile("!prod & !auth0")
  SecurityFilterChain localSecurity(HttpSecurity http) throws Exception {
    authorize(http)
        .csrf(csrf -> csrf.ignoringRequestMatchers(CUSTOMER_CREATION))
        .httpBasic(Customizer.withDefaults())
        .formLogin(Customizer.withDefaults());
    return http.build();
  }

  @Configuration(proxyBeanMethods = false)
  @Profile({"prod", "auth0"})
  @Import(DefaultSecurityConfig.class)
  static class BearerSecurity {
    @Bean
    SecurityFilterChain bearerSecurity(
        HttpSecurity http, JwtDecoder decoder, JwtToAuthConverter converter) throws Exception {
      return authorize(http)
          .csrf(csrf -> csrf.disable())
          .sessionManagement(
              session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
          .oauth2ResourceServer(
              oauth -> oauth.jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(converter)))
          .build();
    }
  }
}
