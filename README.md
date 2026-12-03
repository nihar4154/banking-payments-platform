# banking-payments-platform
A production-style banking and payments platform built with Java and Spring Boot, showcasing microservices, secure transactions, event-driven architecture, and cloud deployment.

## AuthUser identity provisioning

The `services:auth-user` application adapts
[BankStack09/AuthUser](https://github.com/BankStack09/AuthUser/tree/0d7555e0673b4febfdc5281f9b60118ea1a1b5f7).
It listens on port 8094 by default. Set the customer service's `AUTH_SERVICE_URL`
to its base URL. The calling service must supply a banking token authorized for provisioning.

AuthUser validates the banking issuer and audience from `AUTH0_ISSUER_URI` and
`AUTH0_AUDIENCE` in every profile. Its provisioning endpoint,
`POST /api/v1/iam/users`, requires `admin:users.write`. Once authorized, it
uses its own Management API token to create the email/password account, store
the customer ID in `app_metadata.customer_id`, assign the configured role, and request a password-setup email.

| AuthUser environment variable | Value |
| --- | --- |
| `AUTH0_MGMT_CLIENT_ID`, `AUTH0_MGMT_CLIENT_SECRET` | Machine-to-machine application credentials |
| `AUTH0_MGMT_AUDIENCE` | Management API identifier, including the trailing `/api/v2/` |
| `AUTH0_LOGIN_CLIENT_ID` | Login application enabled for the same Auth0 database connection |
| `AUTH0_CUSTOMER_ROLE_ID` | Tenant role ID for `ROLE_CUSTOMER` |
| `AUTH0_DB_CONNECTION` | Optional database connection name, defaults to `Username-Password-Authentication` |

Grant the M2M application permission to create users, look up users by email for
retry recovery, and assign the customer role. A retry after account creation
resumes role assignment only for a matching connection and customer ID.

```sh
./gradlew :services:auth-user:bootRun --args='--spring.profiles.active=prod'
```

Enable the database connection for the login application, configure the tenant's
email provider and password-reset template, and bind the supplied Post Login
Action to the Login flow. Set the Action secret `BANKING_AUDIENCE` to the
banking API identifier. The Action copies the server-managed customer ID into
banking access tokens. Enable RBAC and permissions in access tokens for the API.

## Customer service

The first Gradle module is `services/customer-service`. It uses Java 25 and
Spring Boot with Spring MVC, Spring Security, Data JPA, Flyway, MapStruct,
and OpenFeign. The service lives under `com.nihar.banking.customer`. The
`common-dto` and `common-exceptions` libraries hold shared API contracts
and domain exceptions. The application explicitly imports the shared MVC
advice from `com.commons.exception`.

The customer service uses the shared `commons-observability` Gradle library,
adapted from [BankStack09/commons-observability at e4ff460](https://github.com/BankStack09/commons-observability/tree/e4ff460314d1048f24f56d48664eba7691282945).
Its servlet filter logs the method, path, status, and duration and returns an
`X-Request-Id` header. It reuses the incoming ID or generates one when absent.
Feign calls made during the request forward that ID to downstream services.

Customer creation (`POST /api/v1/customers`) is public. Reusing an external ID
with the same registration data replays the creation result. Changed data or
reuse of a registered email under another external ID returns HTTP 409.

Customer lookups require `SCOPE_fdx:customers.read`, profile edits require
`SCOPE_fdx:customers.write`, and KYC verification requires
`SCOPE_admin:users.write`. The generated local Basic user can access health.
Granting these authorities through Auth0 and binding customer self-service
access to the caller's identity are pending integration work.

## Local PostgreSQL setup

With Docker running, create a PostgreSQL 15 container for customer data:

```sh
docker run -d \
  --name banking-postgres-local \
  -e POSTGRES_DB=banking_customer \
  -e POSTGRES_USER=banking \
  -e POSTGRES_PASSWORD=banking \
  -p 127.0.0.1:5433:5432 \
  -v banking_pgdata:/var/lib/postgresql/data \
  postgres:15
```

The named volume retains data when the container stops. To restart the existing
container, run `docker start banking-postgres-local`. Connect on `localhost:5433`.
These credentials are for local development. PostgreSQL initializes the database
and credentials only when the volume is first created.

## Other BankStack09 services

| Gradle service under `services:` | Default port | Purpose |
| --- | --- | --- |
| `account-service` | 8084 | Accounts, balances, holds and transaction history |
| `payment-orchestrator` | 8086 | Bill-payment acceptance, outbox and status processing |
| `biller-service` | 8088 | Customer biller registry |
| `eft-service` | 8089 | Upstream EFT service skeleton |
| `bill-pay-worker` | 8090 | Bill-payment batching |
| `eft-worker` | 8091 | Upstream EFT worker skeleton |
| `settlement-service` | 8092 | Batch settlement and simulated rail responses |

Each service uses its own `DB_URL`, `DB_USER`, `DB_PASSWORD`, `AUTH0_ISSUER_URI`
and `AUTH0_AUDIENCE`. Provide a separate PostgreSQL database per service.
The five imported services with entities apply Flyway migrations on startup.
Kafka-enabled services read `KAFKA_BOOTSTRAP_SERVERS`. Payment orchestration
also reads `ACCOUNT_SERVICE_URL`, `BILLER_SERVICE_URL`, `ACCOUNT_M2M_CLIENT_ID`,
`ACCOUNT_M2M_CLIENT_SECRET`, and `AUTH0_TOKEN_URI`. The simulator endpoint on
the bill-pay worker is available with the `simulation` profile.

Run `./gradlew clean build` to build all modules. Start individual services using
`./gradlew :services:<name>:bootRun`. The integrated
worker simulator uses POST /api/mock/central1/pain002/{batchId} on port 8090. EFT processing and external bank
settlement are unfinished in the source repositories.

## Running the customer service

With JDK 25 on your path or set as `JAVA_HOME`, run from the repository root.
The default `local` profile connects to the local PostgreSQL container. Flyway
applies the SQL migrations in `services/customer-service/src/main/resources/db/migration`
when the service starts, and Hibernate validates the resulting schema. Set
`DB_URL`, `DB_USER`, `DB_PASSWORD`, or
`AUTH_SERVICE_URL` to override the local defaults. The auth service defaults to
`http://localhost:8094`.

```sh
./gradlew :services:customer-service:check
./gradlew :services:customer-service:bootRun
```

Spring Security currently requires authentication for the health endpoint.
Use the generated development password printed at startup to check it:

```sh
curl --fail --user user http://localhost:8080/actuator/health
```

The `prod` profile uses `DB_URL`, `DB_USER`, `DB_PASSWORD`, and
`AUTH_SERVICE_URL` environment variables. Tests run the migrations against an
isolated H2 database and do not require the PostgreSQL container.

For an existing database created before Flyway was added, compare its schema
with `V1__create_customers.sql` before baselining it at version 1. Back up any
data you need to preserve. Once the schema is confirmed to match, start the
service once with the command below. Flyway records the baseline without
rerunning V1. Run subsequent starts without that option.

```sh
./gradlew :services:customer-service:bootRun --args='--spring.flyway.baseline-on-migrate=true'
```
