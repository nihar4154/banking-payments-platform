package com.authuser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "AUTH0_ISSUER_URI=https://tenant.example/",
      "AUTH0_AUDIENCE=banking",
      "AUTH0_MGMT_AUDIENCE=https://tenant.example/api/v2/",
      "AUTH0_LOGIN_CLIENT_ID=login-app",
      "AUTH0_MGMT_CLIENT_ID=test",
      "AUTH0_MGMT_CLIENT_SECRET=test",
      "AUTH0_CUSTOMER_ROLE_ID=rol_customer"
    })
class ProvisioningTests {
  @TestConfiguration
  static class Transport {
    private final RestClient.Builder builder =
        RestClient.builder().baseUrl("https://tenant.example");

    @Bean
    MockRestServiceServer server() {
      return MockRestServiceServer.bindTo(builder).build();
    }

    @Bean
    @Primary
    RestClient mockClient(MockRestServiceServer server) {
      return builder.build();
    }
  }

  @Autowired private MockRestServiceServer upstream;
  @MockitoBean private JwtDecoder decoder;
  @LocalServerPort private int port;

  @Test
  void checksCallerAndFinishesRoleAssignmentOnRetry() throws Exception {
    var uri = URI.create("http://localhost:" + port + "/api/v1/iam/users");
    String body =
        """
        {"email":"customer@example.com","password":"test","customerId":"customer-1","role":"ROLE_CUSTOMER"}
        """;
    var request =
        HttpRequest.newBuilder(uri)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    var responses = HttpResponse.BodyHandlers.discarding();
    try (var client = HttpClient.newHttpClient()) {
      assertEquals(401, client.send(request.build(), responses).statusCode());
      when(decoder.decode("reader")).thenReturn(jwt("reader", "fdx:customers.read"));
      assertEquals(
          403,
          client
              .send(
                  request
                      .setHeader(
                          org.springframework.http.HttpHeaders.AUTHORIZATION, "Bearer reader")
                      .build(),
                  responses)
              .statusCode());
      when(decoder.decode("admin")).thenReturn(jwt("admin", "admin:users.write"));
      var admin =
          request
              .setHeader(org.springframework.http.HttpHeaders.AUTHORIZATION, "Bearer admin")
              .build();

      upstream
          .expect(requestTo("https://tenant.example/oauth/token"))
          .andExpect(method(HttpMethod.POST))
          .andExpect(jsonPath("$.audience").value("https://tenant.example/api/v2/"))
          .andRespond(
              withSuccess(
                  "{\"access_token\":\"management\",\"expires_in\":3600}",
                  MediaType.APPLICATION_JSON));
      var user =
          """
          {"user_id":"auth0|123","identities":[{"connection":"Username-Password-Authentication"}],
           "app_metadata":{"customer_id":"customer-1"}}
          """;
      upstream
          .expect(requestTo("https://tenant.example/api/v2/users"))
          .andExpect(
              header(org.springframework.http.HttpHeaders.AUTHORIZATION, "Bearer management"))
          .andExpect(jsonPath("$.username").doesNotExist())
          .andExpect(jsonPath("$.app_metadata.customer_id").value("customer-1"))
          .andRespond(withSuccess(user, MediaType.APPLICATION_JSON));
      upstream
          .expect(requestTo("https://tenant.example/api/v2/users/auth0%7C123/roles"))
          .andRespond(withServerError());
      upstream
          .expect(requestTo("https://tenant.example/api/v2/users"))
          .andRespond(withStatus(HttpStatus.CONFLICT));
      upstream
          .expect(
              requestTo(
                  "https://tenant.example/api/v2/users-by-email?email=customer%40example.com"))
          .andRespond(withSuccess("[" + user + "]", MediaType.APPLICATION_JSON));
      upstream
          .expect(requestTo("https://tenant.example/api/v2/users/auth0%7C123/roles"))
          .andExpect(
              header(org.springframework.http.HttpHeaders.AUTHORIZATION, "Bearer management"))
          .andExpect(jsonPath("$.roles[0]").value("rol_customer"))
          .andRespond(withNoContent());
      upstream
          .expect(requestTo("https://tenant.example/dbconnections/change_password"))
          .andExpect(jsonPath("$.client_id").value("login-app"))
          .andExpect(jsonPath("$.email").value("customer@example.com"))
          .andRespond(withSuccess());
      assertEquals(502, client.send(admin, responses).statusCode());
      assertEquals(200, client.send(admin, responses).statusCode());
      upstream.verify();
    }
  }

  private Jwt jwt(String value, String scope) {
    return Jwt.withTokenValue(value)
        .header("alg", "RS256")
        .subject("caller")
        .claim("scope", scope)
        .build();
  }
}
