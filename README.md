# banking-payments-platform
A production-style banking and payments platform built with Java and Spring Boot, showcasing microservices, secure transactions, event-driven architecture, and cloud deployment.

## Customer service

The first Gradle module is `services/customer-service`. It uses Java 25 and
Spring Boot with Spring MVC, Bean Validation, and Actuator.

With JDK 25 on your path or set as `JAVA_HOME`, run from the repository root:

```sh
./gradlew :services:customer-service:check
./gradlew :services:customer-service:bootRun
```

Once the service starts, check its health:

```sh
curl --fail http://localhost:8080/actuator/health
```
