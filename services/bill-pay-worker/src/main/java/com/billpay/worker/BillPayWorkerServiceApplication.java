package com.billpay.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.scheduling.annotation.EnableScheduling;

@org.springframework.context.annotation.Import({com.commons.security.BankingResourceServer.class, com.commons.exception.GlobalExceptionHandler.class})
@SpringBootApplication
@EnableKafka
@EnableScheduling
public class BillPayWorkerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BillPayWorkerServiceApplication.class, args);
    }
}