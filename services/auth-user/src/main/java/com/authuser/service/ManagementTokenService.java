package com.authuser.service;

import java.time.Instant;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Service
public class ManagementTokenService {
  private final RestClient client;
  private final Map<String, String> credentials;
  private String token;
  private long refreshAt;

  public ManagementTokenService(
      RestClient client,
      @Value("${auth0.mgmt.client-id}") String id,
      @Value("${auth0.mgmt.client-secret}") String secret,
      @Value("${auth0.mgmt.audience}") String audience) {
    this.client = client;
    credentials =
        Map.of(
            "grant_type",
            "client_credentials",
            "client_id",
            id,
            "client_secret",
            secret,
            "audience",
            audience);
  }

  public synchronized String accessToken() {
    long now = Instant.now().getEpochSecond();
    if (now >= refreshAt) {
      var response =
          client
              .post()
              .uri("/oauth/token")
              .contentType(MediaType.APPLICATION_JSON)
              .body(credentials)
              .retrieve()
              .body(JsonNode.class);
      if (response == null
          || !response.path("access_token").isString()
          || response.path("access_token").asString().isBlank()) {
        throw new IllegalStateException("Missing Auth0 Management API access token");
      }
      token = response.path("access_token").asString();
      refreshAt = now + response.path("expires_in").asLong(0) - 30;
    }
    return token;
  }
}
