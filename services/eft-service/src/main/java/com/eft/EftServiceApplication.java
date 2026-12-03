package com.eft;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@org.springframework.context.annotation.Import(com.commons.security.BankingResourceServer.class)
@SpringBootApplication
public class EftServiceApplication {
  public static void main(String[] args) {
    SpringApplication.run(EftServiceApplication.class, args);
  }
}
