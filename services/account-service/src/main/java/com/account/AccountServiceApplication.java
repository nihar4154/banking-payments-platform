package com.account;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;


@org.springframework.context.annotation.Import({com.commons.security.BankingResourceServer.class, com.commons.exception.GlobalExceptionHandler.class})
@SpringBootApplication
public class AccountServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(AccountServiceApplication.class, args);
	}

}
