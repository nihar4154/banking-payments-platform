# Banking Payments Platform

A Java and Spring Boot backend for customer onboarding, bank accounts, and Canadian-dollar bill payments. A customer can register, complete identity verification, open an account, and pay a registered biller. The platform tracks the payment from the first request to the debit on the account. Bank file generation and upload are simulated locally.

For a first run, [register a customer](#quick-start-register-a-customer). To explore how the services work together, [follow a bill payment](#how-a-bill-payment-works) or [run the payment services locally](#run-the-payment-services-locally). For a new tenant, start with [Auth0 setup](#2-set-up-auth0) and the [role and permission list](#banking-api-roles-and-permissions).

## Quick start: register a customer

You need **JDK 25**, **Docker** with Compose, and **curl**. Run these commands from the repository root in a Bash or Zsh shell. The Gradle wrapper supplies Gradle. This example uses the customer service and PostgreSQL and works without an Auth0 tenant or Kafka broker.

**1. Build the project.** Set `JAVA_HOME` to your JDK 25 installation if the wrapper selects a different Java version.

```sh
./gradlew --version
./gradlew build
```

**2. Start PostgreSQL.** These local development credentials and port match the customer service's default `local` profile.

```sh
docker run -d --name banking-postgres-local \
  -e POSTGRES_DB=banking_customer -e POSTGRES_USER=banking -e POSTGRES_PASSWORD=banking \
  -p 127.0.0.1:5433:5432 -v banking_pgdata:/var/lib/postgresql/data postgres:15
docker exec banking-postgres-local pg_isready -U banking -d banking_customer
```

Wait for `accepting connections`. On subsequent runs, use `docker start banking-postgres-local`. The named volume retains your data.

**3. Start the API.** Flyway creates the customer tables on first startup. Hibernate checks the schema against the entity mappings.

```sh
./gradlew :services:customer-service:bootRun
```

**4. Register a customer.** From a second terminal, check for health status `UP`, then send the request.

```sh
curl -fsS http://localhost:8080/actuator/health

curl -i http://localhost:8080/api/v1/customers \
  -H 'Content-Type: application/json' \
  -d '{"externalId":"demo-001","firstName":"Alex","lastName":"Chen","email":"alex@example.test","address":"12 Bay Street"}'
```

Expect `201 Created`, a `Location` header ending in `/customers/demo-001`, and a body with `kycStatus: "PENDING"` and `version: 0`. Run the same POST again. You get the same customer and creation timestamp. Change just the address and retry with `demo-001` to see `409 Conflict`. This lets a client retry after a lost response without creating a second customer. That property is called **idempotency**.

## Services and technology

| Service | Local port | Responsibility |
| --- | ---: | --- |
| [Customer](services/customer-service) | 8080 | Registers customers, maintains profiles, and manages know-your-customer (KYC) decisions. |
| [Identity provisioning](services/auth-user) | 8094 | Creates the Auth0 login on KYC approval, assigns the customer role, and requests a password-setup email. |
| [Account](services/account-service) | 8084 | Owns accounts, posted balances, holds, and transaction history. |
| [Biller](services/biller-service) | 8088 | Maintains customers' billers and answers active-reference lookups. |
| [Payment orchestrator](services/payment-orchestrator) | 8086 | Accepts payment instructions, reserves funds, and tracks payment state. |
| [Bill-pay worker](services/bill-pay-worker) | 8090 | Groups payments into batches and hosts the optional settlement-response simulator. |
| [Settlement](services/settlement-service) | 8092 | Records batch submissions and translates settlement responses into per-payment outcomes. |

The Gradle multi-project build uses **Java 25** and **Spring Boot 4.2**. Spring MVC serves the REST APIs. Spring Cloud OpenFeign handles service-to-service HTTP calls, and Spring Kafka carries batch and settlement events. Each data-owning service has its own PostgreSQL database, accessed through Spring Data JPA and Hibernate and migrated by Flyway. Spring Security validates OAuth 2.0 bearer tokens issued by Auth0. The [shared libraries](libraries) contain API and event types, error handling, JWT support, and HTTP request tracing via `X-Request-Id`.

## How a bill payment works

Suppose an account has CAD 100 available and the customer pays a CAD 25 bill. Once the account service places a **hold**, the posted balance is still CAD 100, but only CAD 75 is available to spend. On successful settlement, the orchestrator asks the account service to release the hold and post a CAD 25 debit in two calls. A rejected payment **releases** an active hold, restoring the CAD 25 to the available balance.

```mermaid
sequenceDiagram
    actor Client
    participant P as Payment orchestrator
    participant A as Account service
    participant B as Biller service
    participant W as Bill-pay worker
    participant S as Settlement service
    Client->>P: Submit bill payment with Idempotency-Key
    P->>B: Check active biller reference
    P->>A: Reserve funds using the customer token
    P->>P: Save FUNDS_HELD and outbox event
    P-->>Client: 202 Accepted with payment ID and status URL
    P--)W: billpay.requested via Kafka
    W--)P: billpay.enqueued
    W--)S: bill.batch.ready
    S--)P: bill.batch.submitted
    W--)S: central1.pain002 on simulator request
    S--)P: billpay.status
    P->>A: Release hold and debit on success, or release on rejection
```

The client polls `GET /api/v1/payments/{paymentId}` for the outcome. An HTTP `202` acknowledges the instruction while processing continues. The intended success path is `FUNDS_HELD → BATCHED → SUBMITTED → POSTED`. On the current main branch, the worker's batch-ready message can leave the payment at `BATCHED` because settlement expects a field the worker omits. [Settlement event-contract fix (PR #12)](https://github.com/nihar4154/banking-payments-platform/pull/12)

## Reliability and design patterns

| What can happen | How the platform handles it |
| --- | --- |
| A posting fails halfway through. | The account service writes each credit, debit, hold, or release and its transaction-history entry in one database transaction. If saving the entry fails, the balance or hold change rolls back too. [Account posting logic](services/account-service/src/main/java/com/account/service/AccountService.java) |
| The client times out while submitting a payment. | Retry with the same `Idempotency-Key` and payment fields. The orchestrator looks up the existing payment, checks ownership, and returns its ID and current state. Use a new key for a different instruction. The current replay path looks up the key without comparing the submitted fields. [Payment acceptance](services/payment-orchestrator/src/main/java/com/payments/orch/service/BillPayOrchestrator.java) |
| Two clients edit the same customer profile. | **Optimistic locking** lets both read the profile. If both receive `ETag: "3"`, each sends `If-Match: "3"` on its PATCH. Once the first edit advances the version, the second gets `409` and must fetch the latest profile before merging its change. A missing precondition returns `428`. JPA's `@Version` also detects a competing write between the check and the database update. [Customer service](services/customer-service/src/main/java/com/nihar/banking/customer/service/CustomerService.java) · [Jakarta Persistence version semantics](https://jakarta.ee/specifications/persistence/3.2/apidocs/jakarta.persistence/jakarta/persistence/Version.html) |
| Two staff requests try to approve the same customer. | **Pessimistic locking** serializes KYC decisions on the customer row. The second request reads the committed status after the first finishes, so an already verified customer skips provisioning. [Customer repository](services/customer-service/src/main/java/com/nihar/banking/customer/repository/CustomerRepository.java) |
| Kafka is unavailable after funds are reserved. | The orchestrator uses a **transactional outbox**. It commits the local `FUNDS_HELD` state and the pending `billpay.requested` message together. A scheduled publisher marks each row `PUBLISHED` after Kafka acknowledges it. On a send error it marks the row `FAILED`. Its current polling query selects `PENDING` rows. [Publisher](services/payment-orchestrator/src/main/java/com/payments/orch/service/OutboxPublisher.java) · [Transactional outbox pattern](https://microservices.io/patterns/data/transactional-outbox.html) |
| Kafka redelivers a settlement status. | The status consumer checks the handler name and event ID before applying the result. Its processed-event record and payment state share a local transaction. The calls that release funds and debit the account use separate account-service transactions. [Status consumer](services/payment-orchestrator/src/main/java/com/payments/orch/service/StatusConsumer.java) |

**Payment changes under review** include a dedicated `admin:accounts.fund` permission, idempotent funding references, account-row locks, and atomic hold capture ([PR #13](https://github.com/nihar4154/banking-payments-platform/pull/13)), durable payment intents, conflicting-key detection, and scheduled reservations ([PR #14](https://github.com/nihar4154/banking-payments-platform/pull/14)), and outbox retries, duplicate batch protection, and out-of-order event handling ([PR #15](https://github.com/nihar4154/banking-payments-platform/pull/15)).

**Versioning has several scopes.** The `v1` in `/api/v1` identifies the HTTP contract. A customer's `ETag` identifies the current revision of one profile. Events such as `BillPayRequested` carry `schemaVersion` for their payload shape. Flyway's numbered SQL migrations track which database changes each service has applied. [Event contracts](libraries/common-dto/src/main/java/com/events/billpay) · [Payment migrations](services/payment-orchestrator/src/main/resources/db/migration) · [HTTP conditional requests](https://www.rfc-editor.org/rfc/rfc9110.html#section-13.1.1)

## Run the payment services locally

### 1. Prepare the databases and Kafka

Keep the quick-start PostgreSQL container running. Create the five additional databases once. Each service runs its own Flyway migrations on startup.

```sh
for db in banking_account banking_biller banking_payment banking_worker banking_settlement; do
  docker exec banking-postgres-local createdb -U banking "$db"
done
docker compose up -d
docker compose ps
```

The [Compose file](docker-compose.yml) starts Kafka, ZooKeeper, and Kafka UI. Applications run on the host and reach Kafka at `localhost:9092`. Once Kafka is healthy, inspect topics and messages in [Kafka UI](http://localhost:18080).

### 2. Set up Auth0

The local bill-payment flow uses one **banking API**, one **interactive login application**, and two **machine-to-machine (M2M) applications**. Customers and staff sign in through the login application. Each backend client has its own credentials and API audience.

1. **Register the banking API.** In **Applications → APIs**, create an API with an identifier such as `https://mockbank/api` and select RS256 signing. Use this identifier wherever the project asks for `AUTH0_AUDIENCE`. Under **Settings**, enable **Enable RBAC** and **Add Permissions in the Access Token**. Add the banking permissions below under **Permissions**, then create the human roles under **User Management → Roles**. [Auth0 RBAC setup](https://developer.auth0.com/resources/code-samples/api/standard-library/basic-role-based-access-control)
2. **Register the login application.** For a browser client, choose **Single Page Application** and configure the callback URL and web origin of the client you will use. Use Universal Login with Authorization Code + PKCE, passing the banking API identifier as `audience`. Enable the Auth0 database connection for this application and configure password-reset email delivery. Save its client ID as `AUTH0_LOGIN_CLIENT_ID`. [Auth0 PKCE flow](https://auth0.com/docs/get-started/authentication-and-authorization-flow/authorization-code-flow-with-pkce)
3. **Authorize the two M2M clients.** Create two applications of type **Machine to Machine** and give each the client grant shown below. Enable the same database connection for the identity-provisioning client so it can create users there. [Auth0 database connection setup](https://support.auth0.com/center/s/article/Error-Connection-must-be-enabled-for-this-client-to-perform-single-user-creation-and-signup-operations)
4. **Connect a login to a banking customer.** Create a **Post Login** Action using the supplied script. Set its `BANKING_AUDIENCE` secret to the banking API identifier, deploy the Action, attach it to the Login trigger, and apply the change. After KYC approval, identity provisioning stores the customer's external ID in `app_metadata.customer_id`. At sign-in the Action copies it into the banking access token as `customer_id`, which the services use for ownership checks. [Post Login Action](services/auth-user/auth0/post-login.js)

#### Banking API roles and permissions

Enter each permission below exactly as written. Spring adds the `SCOPE_` prefix internally when reading the JWT's `scope` and `permissions` claims. Roles group permissions for people. The services authorize requests by permission, and customer-owned resources also check the `customer_id` claim. [JWT authority mapping](libraries/commons-security/src/main/java/com/commons/security/JwtToAuthConverter.java)

| Assign to | Banking API permissions | What they allow |
| --- | --- | --- |
| `ROLE_CUSTOMER` | `fdx:customers.read`, `fdx:customers.write` | Read and edit the customer's active profile. Read also permits checking whether a customer exists by email or external ID. |
| `ROLE_CUSTOMER` | `fdx:accounts.read`, `fdx:accounts.write`, `fdx:transactions.read` | Open and use an owned account, read its balance and transaction history, and submit a bill payment. |
| `ROLE_CUSTOMER` | `fdx:bill.read`, `fdx:bill.write` | Look up active biller references and manage the customer's biller list. |
| `ROLE_OPS` for the local walkthrough | `admin:users.write` | Approve or reject KYC and call the provisioning endpoint. |
| Staff handling profile support | `admin:customers.support` plus `fdx:customers.read` or `fdx:customers.write` as needed. Add `admin:customers.contact` for contact details. | Work across customer profiles. Staff reads omit email, phone, and address unless the contact permission is present. |
| Staff handling account administration | `admin:accounts.read` for the account list. Changing another customer's account status requires both `admin:accounts.write` and `admin:accounts`. | List accounts or change an account's status. The broad `admin:accounts` permission also authorizes account debits and bypasses account ownership checks. |
| Payment orchestrator M2M client | `admin:accounts` | Release holds and post settlement debits as the service, including when the customer is offline. |

Create `ROLE_CUSTOMER` with the seven customer permissions above and copy its Auth0 **role ID** (`rol_…`) into `AUTH0_CUSTOMER_ROLE_ID`. KYC approval assigns this role automatically. For the walkthrough, create a staff test user and assign `ROLE_OPS` manually. The support and account-administration grants are optional bundles for staff who perform those jobs. The service identity sometimes called `ROLE_SERVICE` uses the orchestrator's M2M client grant directly. Creating a tenant role with that name is optional. [Customer provisioning](services/auth-user/src/main/java/com/authuser/service/Auth0UserService.java) · [Staff profile checks](services/customer-service/src/main/java/com/nihar/banking/customer/controller/CustomerAccess.java)

#### Machine-to-machine client grants

| Application | API audience | Permissions to authorize |
| --- | --- | --- |
| Payment orchestrator | Banking API identifier, e.g. `https://mockbank/api` | `admin:accounts`. The orchestrator requests this scope when it obtains its own account-service access token. |
| Identity provisioning | Auth0 Management API, `https://YOUR_TENANT/api/v2/` | `create:users` for provisioning, `read:users` to find an existing user by email on retry, and the role-assignment endpoint's scopes `update:users` and `create:role_members`. [Create user](https://auth0.com/docs/api/management/v2/users/post-users) · [Search by email](https://auth0.com/docs/api/management/v2/users-by-email/get-users-by-email) · [Assign roles](https://auth0.com/docs/api/management/v2/users/post-user-roles) |

#### Local service configuration

Set the following environment variables in the terminal or IDE run configuration for the service that uses them. Replace tenant and application values with your own.

| Applies to | Environment variables |
| --- | --- |
| All services in the protected flow | `AUTH0_ISSUER_URI=https://YOUR_TENANT/` (include the trailing slash), `AUTH0_AUDIENCE` = banking API identifier |
| Data-owning services | `DB_USER=banking`, `DB_PASSWORD=banking`. Each launch command below selects a different `DB_URL`. |
| Kafka clients and biller service | `KAFKA_BOOTSTRAP_SERVERS=localhost:9092` |
| Payment orchestrator | `ACCOUNT_SERVICE_URL=http://localhost:8084`, `BILLER_SERVICE_URL=http://localhost:8088`, `AUTH0_TOKEN_URI=https://YOUR_TENANT/oauth/token`, `ACCOUNT_M2M_CLIENT_ID`, `ACCOUNT_M2M_CLIENT_SECRET`. |
| Identity provisioning | `AUTH0_MGMT_CLIENT_ID`, `AUTH0_MGMT_CLIENT_SECRET`, `AUTH0_MGMT_AUDIENCE=https://YOUR_TENANT/api/v2/`, `AUTH0_LOGIN_CLIENT_ID`, `AUTH0_CUSTOMER_ROLE_ID`. `AUTH0_DB_CONNECTION` defaults to `Username-Password-Authentication`. |
| Customer | The `local,auth0` profiles combine local database settings with bearer authentication. `AUTH_SERVICE_URL` defaults to `http://localhost:8094` in the local profile. KYC approval requires a staff banking token with `admin:users.write`. |

### 3. Launch the services

Run each command in its own terminal from the repository root, with the applicable variables above **exported**. If the quick-start customer service is still running, stop it with Ctrl-C before restarting it with bearer authentication. The worker's `simulation` profile enables the local settlement-response endpoint.

```sh
./gradlew :services:auth-user:bootRun
./gradlew :services:customer-service:bootRun --args='--spring.profiles.active=local,auth0'
DB_URL=jdbc:postgresql://localhost:5433/banking_account ./gradlew :services:account-service:bootRun
DB_URL=jdbc:postgresql://localhost:5433/banking_biller ./gradlew :services:biller-service:bootRun
DB_URL=jdbc:postgresql://localhost:5433/banking_worker ./gradlew :services:bill-pay-worker:bootRun --args='--spring.profiles.active=simulation'
DB_URL=jdbc:postgresql://localhost:5433/banking_settlement ./gradlew :services:settlement-service:bootRun
DB_URL=jdbc:postgresql://localhost:5433/banking_payment ./gradlew :services:payment-orchestrator:bootRun
```

### 4. Submit a bill and observe settlement

Use a banking access token for the customer who owns the account. Use `fdx:accounts.write` for the hold, `fdx:bill.read` for biller validation, and `fdx:accounts.read` when polling the payment. On a fresh database, prepare these records first:

| Record | How to prepare it |
| --- | --- |
| Verified customer | Register with a test inbox you can receive email at. If you already used `demo-001` with the quick-start address, choose a fresh external ID and use it as the account’s `customerId` below. With a staff token, PATCH `/api/v1/customers/{externalId}/kyc-status` on port 8080 with `{"kycStatus":"VERIFIED"}`. Complete password setup and sign in as the customer. |
| Funded account | With the customer token, POST `{"customerId":"demo-001","accountType":"CHEQUING","accountSubType":"PERSONAL","status":"ACTIVE","currency":"CAD","openingBalance":0}` to `/api/v1/accounts` on port 8084. Using the same customer token, POST `{"amount":100,"reason":"Demo funding"}` once to `/api/v1/accounts/{id}/credit`. |
| Active biller | With `fdx:bill.write`, POST `{"name":"City Power","referenceNumber":"CITY-POWER","category":"Electricity"}` to `/api/v1/billers` on port 8088. Use the reference number in the payment. |

After the customer signs in, check the login with `curl -fsS -H "Authorization: Bearer $TOKEN" http://localhost:8094/api/v1/test/secure`, using their banking access token as `TOKEN`. Expect `secure-ok` for a token with `fdx:accounts.read`. If account ownership checks fail, confirm the token's `customer_id` matches the account's `customerId`. Sign in again after changing a role or the Action to obtain a fresh token.

Set `ACCOUNT_ID` to the funded account's UUID. Keep the execution date and key together when retrying the same instruction.

```sh
execution_date=$(date -u +%F)
curl -i http://localhost:8086/api/v1/payments/billpay \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: demo-city-power-001' \
  -d "{
    \"debtorAccountId\": \"$ACCOUNT_ID\",
    \"billerReferenceNumber\": \"CITY-POWER\",
    \"invoiceReference\": \"INV-001\",
    \"executionDate\": \"$execution_date\",
    \"amount\": {\"value\": 25.00, \"currency\": \"CAD\"}
  }"
```

Copy `paymentId` from the `202` response into `PAYMENT_ID`. Poll until the worker assigns a `batchId`, then copy it into `BATCH_ID`. The worker batches one payment by default. To exercise the status handler locally, the simulator can emit a positive settlement response for that batch even while the batch-ready contract fix is pending.

```sh
curl -fsS -H "Authorization: Bearer $TOKEN" "http://localhost:8086/api/v1/payments/$PAYMENT_ID"
curl -i -X POST -H "Authorization: Bearer $TOKEN" "http://localhost:8090/api/mock/central1/pain002/$BATCH_ID"
```

Poll the payment again for `POSTED`. Check `GET /api/v1/accounts/{id}/balance` on port 8084 to see the posted debit. For the sample amounts, both posted and available balances should now be CAD 75. With `fdx:transactions.read`, call `GET /api/v1/accounts/{id}/transactions` on the same port to see the funding credit, hold placement, hold release, and final debit. Add `?type=DEBIT` to see just the posting.

Stop the applications with Ctrl-C. Run `docker compose down` to stop Kafka and `docker stop banking-postgres-local` to stop PostgreSQL. Both retain their named volumes.

## Explore the code

- [Customer service tests](services/customer-service/src/test/java/com/nihar/banking/customer) cover registration retries, conflicting edits, and bearer-token access. Run them with `./gradlew :services:customer-service:test`.
- [Identity provisioning tests](services/auth-user/src/test/java/com/authuser/ProvisioningTests.java) exercise how the service creates a login and recovers when an identity already exists.
- [Postman collections](reference/POSTMAN_COLLECTION) and the [account API specification](reference/APISpecs/accounts-api.yaml) provide more request examples. The service controllers define the routes in this checkout.
