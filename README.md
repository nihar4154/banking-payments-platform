# banking-payments-platform
A production-style banking and payments platform built with Java and Spring Boot, showcasing microservices, secure transactions, event-driven architecture, and cloud deployment.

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

The service listens on `SERVER_PORT` (default `8080`). An authenticated
`GET /actuator/health` checks application health. Use a banking API access token
in the `Authorization: Bearer` header. Flyway migrations run on startup and
Hibernate validates the resulting schema.
