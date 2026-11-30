package com.nihar.banking.customer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
@SpringBootTest(properties = "auth.service.url=http://localhost:8081")
class CustomerServiceApplicationTests {
  @Test
  void contextLoads() {}
}
