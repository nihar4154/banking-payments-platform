package com.nihar.banking.customer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
@SpringBootTest(properties = "auth.service.url=http://localhost:8081")
class CustomerServiceApplicationTests {
  @Test
  void feignPropagatesTheCurrentRequestId(
      @Autowired @Qualifier("cidFeignInterceptor") RequestInterceptor interceptor) {
    var template = new RequestTemplate();
    try (var ignored = MDC.putCloseable("cid", "registration-request")) {
      interceptor.apply(template);
    }
    assertEquals(
        List.of("registration-request"), List.copyOf(template.headers().get("X-Request-Id")));
  }
}
