package com.nihar.banking.customer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@ActiveProfiles("prod")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "AUTH0_AUDIENCE=banking-api",
      "AUTH_SERVICE_URL=http://localhost:8081",
      "DB_URL=jdbc:h2:mem:prod-profile;DB_CLOSE_DELAY=-1",
      "DB_USER=sa",
      "DB_PASSWORD=test"
    })
class BearerSecurityTests {
  private static final String BANKING_AUDIENCE = "banking-api";
  @LocalServerPort private int port;
  private static HttpServer discovery;
  private static String issuer;
  private static RSAKey key;

  @DynamicPropertySource
  static void issuerProperties(DynamicPropertyRegistry properties) throws Exception {
    key = new RSAKeyGenerator(2048).keyID("test").generate();
    discovery = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    issuer = "http://127.0.0.1:" + discovery.getAddress().getPort();
    discovery.createContext(
        "/",
        exchange -> {
          String json =
              exchange.getRequestURI().getPath().equals("/keys")
                  ? "{\"keys\":[" + key.toPublicJWK().toJSONString() + "]}"
                  : "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + issuer + "/keys\"}";
          byte[] data = json.getBytes(StandardCharsets.UTF_8);
          try (exchange) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
          }
        });
    discovery.start();
    properties.add("AUTH0_ISSUER_URI", () -> issuer);
  }

  @org.junit.jupiter.api.AfterAll
  static void stopDiscovery() {
    discovery.stop(0);
  }

  private String token(String audience, List<String> permissions) throws Exception {
    var claims =
        new JWTClaimsSet.Builder()
            .issuer(issuer)
            .audience(audience)
            .subject("customer")
            .claim("customer_id", "profile-owner")
            .expirationTime(Date.from(Instant.now().plusSeconds(300)))
            .claim("permissions", permissions)
            .build();
    var jwt =
        new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
    jwt.sign(new RSASSASigner(key));
    return jwt.serialize();
  }

  @Test
  void requiresBankingAudienceAndCustomerReadPermission() throws Exception {
    var uri =
        URI.create("http://localhost:" + port + "/api/v1/customers/exists?email=test@example.com");
    var read = List.of("fdx:customers.read");
    try (var client = HttpClient.newHttpClient()) {
      var anonymous = HttpRequest.newBuilder(uri).GET().build();
      var denied = client.send(anonymous, HttpResponse.BodyHandlers.discarding());
      assertEquals(401, denied.statusCode());
      var challenge = denied.headers().firstValue("WWW-Authenticate").orElseThrow();
      assertEquals("Bearer", challenge.split(" ", 2)[0]);
      assertEquals(401, get(client, uri, token("another-api", read)));
      assertEquals(403, get(client, uri, token(BANKING_AUDIENCE, List.of())));
      assertEquals(200, get(client, uri, token(BANKING_AUDIENCE, read)));
    }
  }

  @Test
  void enforcesProfileOwnershipKycAndPatchContracts() throws Exception {
    String root = "http://localhost:" + port + "/api/v1/customers";
    URI profile = URI.create(root + "/profile-owner");
    String read = "fdx:customers.read";
    String write = "fdx:customers.write";
    String admin = token(BANKING_AUDIENCE, List.of(read, write, "admin:users.write"));
    String owner = token(BANKING_AUDIENCE, List.of(read, write));
    try (var client = HttpClient.newHttpClient()) {
      var create =
          HttpRequest.newBuilder(URI.create(root))
              .header("Content-Type", "application/json")
              .POST(
                  HttpRequest.BodyPublishers.ofString(
                      """
              {"firstName":"Jane","lastName":"Doe","address":"1 Main St","externalId":"profile-owner","email":"owner@example.com"}
              """))
              .build();
      assertEquals(201, client.send(create, HttpResponse.BodyHandlers.discarding()).statusCode());
      assertEquals(404, get(client, profile, owner));
      assertEquals(403, get(client, URI.create(root + "/other-customer"), owner));
      assertEquals(
          403, patch(client, URI.create(root + "/other-customer"), owner, "{}", "0").statusCode());
      var rejected =
          patch(
              client,
              URI.create(profile + "/kyc-status"),
              admin,
              "{\"kycStatus\":\"REJECTED\"}",
              "0");
      assertEquals(204, rejected.statusCode());
      var details =
          client.send(
              HttpRequest.newBuilder(profile).header("Authorization", "Bearer " + admin).build(),
              HttpResponse.BodyHandlers.ofString());
      var data = tools.jackson.databind.json.JsonMapper.builder().build().readTree(details.body());
      assertEquals("REJECTED", data.required("kycStatus").asString());
      org.junit.jupiter.api.Assertions.assertFalse(data.has("id") || data.has("version"));
      org.junit.jupiter.api.Assertions.assertFalse(data.path("email").isString());
      String version = details.headers().firstValue("ETag").orElseThrow();
      assertEquals(
          400,
          patch(client, profile, admin, "{\"email\":\"change@example.com\"}", version)
              .statusCode());
      String edit = "{\"address\":\"2 Main St\",\"fullName\":\"Jane Smith\"}";
      assertEquals(200, patch(client, profile, admin, edit, version).statusCode());
      assertEquals(409, patch(client, profile, admin, edit, version).statusCode());
    }
  }

  private HttpResponse<String> patch(
      HttpClient client, URI uri, String token, String json, String version) throws Exception {
    var request =
        HttpRequest.newBuilder(uri)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token)
            .header("If-Match", version)
            .method("PATCH", HttpRequest.BodyPublishers.ofString(json))
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private int get(HttpClient client, URI uri, String token) throws Exception {
    var request = HttpRequest.newBuilder(uri).header("Authorization", "Bearer " + token).build();
    return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
  }
}
