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
`SCOPE_admin:users.write`. Both health endpoints allow anonymous GET requests.
Self-service reads and edits require the token's `customer_id` to match the active
profile. Staff with `admin:customers.support` or `admin:users.write` can access
other profiles with the corresponding customer read/write scope. Staff also need
`admin:customers.contact` to read contact details. GET returns the version in
`ETag`. Send that value in `If-Match` when editing. A stale edit returns 409.
PATCH accepts address, phone and either separate names or a two-part fullName.
Email and externalId are immutable. Operations can reject pending KYC or approve
a pending/rejected application. Rejection after verification returns 409.

The `commons-security` library is adapted from
[BankStack09/commons-security](https://github.com/BankStack09/commons-security/tree/3b91369ea3d34075d4d979f4882b624ea04f91c7).
The `prod` profile activates `auth0` for stateless bearer authentication. To exercise it locally,
set `SPRING_PROFILES_ACTIVE=local,auth0`. Set `AUTH0_ISSUER_URI` to your
tenant issuer (including the trailing slash) and `AUTH0_AUDIENCE` to the
Identifier of your banking API. The service verifies signatures, issuer,
audience, and token timestamps, then maps OAuth scopes and Auth0 permissions
to Spring authorities. Its internal auth-service client relays the caller's
validated banking token when present. Public registration works without one.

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
| `bill-pay-worker` | 8090 | Bill-payment batching |
| `settlement-service` | 8092 | Batch settlement and simulated rail responses |

Each service uses its own `DB_URL`, `DB_USER`, `DB_PASSWORD`, `AUTH0_ISSUER_URI`
and `AUTH0_AUDIENCE`. Provide a separate PostgreSQL database per service.
The five imported services with entities apply Flyway migrations on startup.
Kafka-enabled services read `KAFKA_BOOTSTRAP_SERVERS`. Payment orchestration
also reads `ACCOUNT_SERVICE_URL`, `BILLER_SERVICE_URL`, `ACCOUNT_M2M_CLIENT_ID`,
`ACCOUNT_M2M_CLIENT_SECRET`, and `AUTH0_TOKEN_URI`. The simulator endpoint on
the bill-pay worker is available with the `simulation` profile.

From the repository root, run `docker compose up -d` to start Kafka, ZooKeeper,
and Kafka UI. Set `KAFKA_BOOTSTRAP_SERVERS=localhost:9092` for services running
on the host. Kafka UI is available at <http://localhost:18080>. The payment
orchestrator's `local` Spring profile defaults to this broker and enables SQL
logging. Set `PAYMENT_ORCH_CONSUMER_GROUP` to override the default
`payment-api` Kafka group. Run `docker compose down` to stop the stack.

Run `./gradlew clean build` to build all modules. Start individual services using
`./gradlew :services:<name>:bootRun`. The integrated
worker simulator uses POST /api/mock/central1/pain002/{batchId} on port 8090.
External bank settlement is unfinished in the source repositories.

Deploy the account service before the payment orchestrator. The publisher
protects each payment hold from expiry before dispatch. Confirm the status of
payments already dispatched by earlier versions against the ledger and settlement
records before acting on their holds.

Legacy `FAILED` outbox rows require reconciliation. A payment whose reservation
cannot be protected now reports `RECONCILE` in the payment API. A confirmed
batch assignment and its settlement outcome can advance that payment through the
usual event handlers. If reconciliation confirms that it was never submitted and
the ledger has no captured or live hold, mark the payment `FAILED` with the
reconciliation reason and retire its outbox row in the same database transaction.
Before replaying a legacy row, confirm that settlement has no submission and the
hold is still capturable.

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

Check local health with the following request.

```sh
curl --fail http://localhost:8080/actuator/health
```

Tests run the migrations against an isolated H2 database.

For an existing database created before Flyway was added, compare its schema
with `V1__create_customers.sql` before baselining it at version 1. Back up any
data you need to preserve. Once the schema is confirmed to match, start the
service once with the command below. Flyway records the baseline without
rerunning V1. Run subsequent starts without that option.

```sh
./gradlew :services:customer-service:bootRun --args='--spring.flyway.baseline-on-migrate=true'
```

## Running in production

Provide these values through the deployment environment. They are required
at runtime. The JAR can be built before the values are available.

| Variable | Value |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `DB_URL` | JDBC URL of the production PostgreSQL database |
| `DB_USER`, `DB_PASSWORD` | Database credentials with access to run Flyway migrations |
| `AUTH_SERVICE_URL` | Base URL of the internal auth service that handles KYC provisioning |
| `AUTH0_ISSUER_URI` | Auth0 token issuer, including the trailing slash |
| `AUTH0_AUDIENCE` | Identifier registered for the banking API |

Build and launch from the repository root with JDK 25 and the variables above set.

```sh
./gradlew :services:customer-service:bootJar
java -jar services/customer-service/build/libs/customer-service-0.0.1-SNAPSHOT.jar
```

The service listens on `SERVER_PORT` (default `8080`). Use `GET /actuator/health` to check
application health. For protected API routes, send a banking API access token
in the `Authorization: Bearer` header. Flyway migrations run on startup and
Hibernate validates the resulting schema.
