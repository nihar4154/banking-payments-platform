package com.eftworker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@org.springframework.context.annotation.Import(com.commons.security.BankingResourceServer.class)
@SpringBootApplication
public class EftWorkerServiceApplication {
  public static void main(String[] args) {
    SpringApplication.run(EftWorkerServiceApplication.class, args);
  }
}
