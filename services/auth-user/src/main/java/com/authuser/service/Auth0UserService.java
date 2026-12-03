package com.authuser.service;

import com.authuser.dto.CreateUserRequest;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
public class Auth0UserService {
  private final RestClient client;
  private final ManagementTokenService tokens;
  private final String connection;
  private final String loginClientId;
  private final String customerRoleId;

  public Auth0UserService(
      RestClient client,
      ManagementTokenService tokens,
      @Value("${AUTH0_LOGIN_CLIENT_ID}") String loginClientId,
      @Value("${auth0.connection}") String connection,
      @Value("${auth0.customer-role-id}") String customerRoleId) {
    this.client = client;
    this.tokens = tokens;
    this.connection = connection;
    this.loginClientId = loginClientId;
    this.customerRoleId = customerRoleId;
  }

  public JsonNode createDbUser(CreateUserRequest request) {
    try {
      var token = tokens.accessToken();
      JsonNode user;
      try {
        user =
            client
                .post()
                .uri("/api/v2/users")
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(
                    Map.of(
                        "email",
                        request.email(),
                        "password",
                        request.password(),
                        "connection",
                        connection,
                        "app_metadata",
                        Map.of("customer_id", request.customerId())))
                .retrieve()
                .body(JsonNode.class);
      } catch (HttpClientErrorException.Conflict duplicate) {
        user = existingCustomer(request, token);
      }
      if (user == null
          || !user.path("user_id").isString()
          || user.path("user_id").asString().isBlank()) {
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Auth0 returned no user ID");
      }
      client
          .post()
          .uri("/api/v2/users/{id}/roles", user.path("user_id").asString())
          .headers(h -> h.setBearerAuth(token))
          .contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("roles", List.of(customerRoleId)))
          .retrieve()
          .toBodilessEntity();
      client
          .post()
          .uri("/dbconnections/change_password")
          .contentType(MediaType.APPLICATION_JSON)
          .body(
              Map.of(
                  "client_id", loginClientId, "email", request.email(), "connection", connection))
          .retrieve()
          .toBodilessEntity();
      return user;
    } catch (RestClientException failure) {
      throw new ResponseStatusException(
          HttpStatus.BAD_GATEWAY, "Auth0 provisioning request failed");
    }
  }

  // A retry after a successful creation can complete a previously failed role assignment.
  private JsonNode existingCustomer(CreateUserRequest request, String token) {
    var users =
        client
            .get()
            .uri("/api/v2/users-by-email?email={email}", request.email())
            .headers(h -> h.setBearerAuth(token))
            .retrieve()
            .body(JsonNode.class);
    if (users != null && users.isArray()) {
      for (var user : users) {
        if (request.customerId().equals(user.path("app_metadata").path("customer_id").asString(""))
            && user.path("identities")
                .valueStream()
                .anyMatch(
                    identity -> connection.equals(identity.path("connection").asString("")))) {
          return user;
        }
      }
    }
    throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
  }
}
