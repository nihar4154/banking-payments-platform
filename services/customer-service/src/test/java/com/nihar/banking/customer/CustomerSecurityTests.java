package com.nihar.banking.customer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.http.HttpHeaders.CONTENT_TYPE;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles("test")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "auth.service.url=http://localhost:8081")
class CustomerSecurityTests {
  @LocalServerPort private int port;

  @TestConfiguration
  static class Accounts {
    @Bean
    UserDetailsService testUsers() {
      return new InMemoryUserDetailsManager(
          User.withUsername("reader")
              .password("{noop}test-password")
              .authorities("SCOPE_fdx:customers.read", "SCOPE_admin:customers.support")
              .build(),
          User.withUsername("test-user").password("{noop}test-password").roles("USER").build());
    }
  }

  private String authorization(String user) {
    return "Basic "
        + Base64.getEncoder()
            .encodeToString((user + ":test-password").getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void healthIsPublicAndActuatorInfoRequiresAuthentication() throws Exception {
    try (HttpClient client = HttpClient.newHttpClient()) {
      String baseUrl = "http://localhost:" + port;
      for (String path : java.util.List.of("/actuator/health", "/api/v1/customers/health")) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path)).build();
        assertEquals(
            200, client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
      }
      HttpRequest info = HttpRequest.newBuilder(URI.create(baseUrl + "/actuator/info")).build();
      assertEquals(401, client.send(info, HttpResponse.BodyHandlers.discarding()).statusCode());
    }
  }

  @Test
  void customerCreationIsPublicAndOtherEndpointsRequireAuthentication() throws Exception {
    try (HttpClient client = HttpClient.newHttpClient()) {
      String baseUrl = "http://localhost:" + port;
      String body =
          """
        {"firstName":"Jane","lastName":"Doe","email":"jane@example.com",
         "phone":"+14155550123","address":"123 Main Street","externalId":"customer-test-1"}
        """;
      HttpRequest create =
          HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/customers"))
              .header(CONTENT_TYPE, APPLICATION_JSON_VALUE)
              .POST(HttpRequest.BodyPublishers.ofString(body))
              .build();
      var first = client.sendAsync(create, HttpResponse.BodyHandlers.ofString());
      var retry = client.sendAsync(create, HttpResponse.BodyHandlers.ofString());
      assertEquals(201, first.join().statusCode());
      assertEquals(201, retry.join().statusCode());
      assertEquals(first.join().body(), retry.join().body());
      assertEquals(201, client.send(create, HttpResponse.BodyHandlers.discarding()).statusCode());

      HttpRequest conflictingCreate =
          HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/customers"))
              .header(CONTENT_TYPE, APPLICATION_JSON_VALUE)
              .POST(HttpRequest.BodyPublishers.ofString(body.replace("Jane", "Janet")))
              .build();
      HttpResponse<String> conflict =
          client.send(conflictingCreate, HttpResponse.BodyHandlers.ofString());
      assertEquals(409, conflict.statusCode());
      var error = JsonMapper.builder().build().readTree(conflict.body()).required("error");
      String conflictMessage = "Same externalId used with different data";
      assertEquals("CONFLICT", error.required("code").asString());
      assertEquals(conflictMessage, error.required("message").asString());
      assertEquals(conflictMessage, error.required("details").asString());

      HttpRequest duplicateEmail =
          HttpRequest.newBuilder(create.uri())
              .header(CONTENT_TYPE, APPLICATION_JSON_VALUE)
              .POST(
                  HttpRequest.BodyPublishers.ofString(
                      body.replace("customer-test-1", "customer-test-2")))
              .build();
      assertEquals(
          409, client.send(duplicateEmail, HttpResponse.BodyHandlers.discarding()).statusCode());

      String delimited =
          body.replace("Jane", "Ada|Mary")
              .replace("Doe", "Jones")
              .replace("jane@example.com", "ada@example.com")
              .replace("customer-test-1", "customer-delimited");
      HttpRequest.Builder registration =
          HttpRequest.newBuilder(create.uri()).header(CONTENT_TYPE, APPLICATION_JSON_VALUE);
      var created = registration.POST(HttpRequest.BodyPublishers.ofString(delimited)).build();
      assertEquals(201, client.send(created, HttpResponse.BodyHandlers.discarding()).statusCode());
      String shifted = delimited.replace("Ada|Mary", "Ada").replace("Jones", "Mary|Jones");
      var changed = registration.POST(HttpRequest.BodyPublishers.ofString(shifted)).build();
      assertEquals(409, client.send(changed, HttpResponse.BodyHandlers.discarding()).statusCode());

      URI customerUri = URI.create(baseUrl + "/api/v1/customers/customer-test-1");
      HttpRequest anonymousGet =
          HttpRequest.newBuilder(customerUri)
              .header("X-Request-Id", "customer-lookup")
              .GET()
              .build();
      var denied = client.send(anonymousGet, HttpResponse.BodyHandlers.discarding());
      assertEquals(401, denied.statusCode());
      assertEquals("customer-lookup", denied.headers().firstValue("X-Request-Id").orElseThrow());

      HttpRequest authenticatedGet =
          HttpRequest.newBuilder(customerUri)
              .header("Authorization", authorization("test-user"))
              .GET()
              .build();
      assertEquals(
          403, client.send(authenticatedGet, HttpResponse.BodyHandlers.discarding()).statusCode());
      HttpRequest authorizedGet =
          HttpRequest.newBuilder(customerUri)
              .header("Authorization", authorization("reader"))
              .GET()
              .build();
      assertEquals(
          200, client.send(authorizedGet, HttpResponse.BodyHandlers.discarding()).statusCode());

      HttpRequest patchWithoutCsrf =
          HttpRequest.newBuilder(customerUri)
              .header("Authorization", authorization("test-user"))
              .header(CONTENT_TYPE, APPLICATION_JSON_VALUE)
              .method("PATCH", HttpRequest.BodyPublishers.ofString("{}"))
              .build();
      assertEquals(
          403, client.send(patchWithoutCsrf, HttpResponse.BodyHandlers.discarding()).statusCode());
    }
  }
}
