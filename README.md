# OBS Statement Service

Виписки по рахунках корпоративних клієнтів. Сервіс будує їх із власної read-моделі й не звертається до банку на кожен запит. Java 25, Spring Boot 4.0.11, Spring Kafka, Spring MVC + Security, ClickHouse (client-v2). Віртуальні потоки використовуються для HTTP, Kafka-консюмерів і блокуючих gRPC-викликів до Auth/Account.

## Джерела даних

Виписка складається лише з **проведених банком рухів** і **денних залишків банку**. Платіжні інструкції сюди не потрапляють: платіж `EXECUTED` ще не означає проводку. Вхідні платежі, комісії та сторно надходять від банку як окремі проводки.

```text
bank-updater ─► payment-service: RecordAccountOperation ─outbox─► obs.payment.account-operations.v1 ─┐
bank sync (закриття операційного дня) ─────────────────────────► obs.account.day-balances.v1 ──────┤
                                                                                                   ├─► група obs-statement-hot-v1  ─► ClickHouse HOT  (TTL 6 міс)
                                                                                                   ├─► група obs-statement-cold-v1 ─► ClickHouse COLD (уся історія)
                                                                                                   └─► невалідні записи ─► obs.statement.quarantine.v1
```

[Контракти подій для виробників](docs/events.md). Проводки публікує payment-service через outbox. Контракт денних залишків поки що є пропозицією: їх джерело (bank sync / Account) не визначено. Proto в `src/main/proto` — копії контрактів на боці споживача, як і для Auth та Account.

Hot і cold — дві незалежні consumer groups. Hot видаляє дані через TTL `booking_date + INTERVAL 6 MONTH` з `ttl_only_drop_parts`, у cold TTL немає. Конфігурацію, де обидва tiers вказують на ту саму базу, сервіс відхиляє. Offset батча комітиться лише після запису валідних фактів і копіювання невалідних у карантин (заголовки `obs-statement-rejection`, `obs-statement-origin`, `obs-statement-tier`). Будь-який збій повторює батч з експоненційною затримкою до 60 с. Дублікати схлопує `ReplacingMergeTree`:

- для проводок — за `(client_id, account_id, booking_date, bank_operation_id)`;
- для залишків — за `(client_id, account_id, balance_date)`, причому пізніший `closed_at` (повторне закриття дня після виправлення) замінює попередній.

Метрики: `obs.statement.operations.stored`, `obs.statement.balances.stored`, `obs.statement.records.quarantined{code}`.

## Модель

DDD-шари:

- `domain`:
  - `AccountOperation`, `DayBalance` (власні цифри банку мають сходитися: `opening + credit − debit = closing`);
  - агрегат `AccountStatement`;
  - `StatementPeriod`, `OperationCursor`, `RetentionPolicy`;
  - порти `StatementStore` і `AccountAccess`;
- `application` — `StatementIngestion`, `StatementQueries`;
- `interfaces` — REST, Kafka, proto-маппер;
- `infrastructure` — ClickHouse, gRPC до Auth/Account.

Звідки беруться цифри виписки:

- **Вхідний залишок** — `opening` банку за перший день періоду, або `closing` попереднього дня, якщо першого немає.
- **Вихідний залишок** — `closing` банку за останній день періоду.
- **Обороти** — точні суми (Int128 → `BigInteger`) проводок у мінорних одиницях валюти.

Статус і звірка:

- `status` = `FINAL`, коли банк закрив останній день періоду, інакше `PRELIMINARY`.
- `reconciliation` порівнює `opening + credit − debit` з `closing` банку:
  - `RECONCILED` — збігається;
  - `DISCREPANCY` — не збігається;
  - `PENDING_DAY_CLOSE` — день ще не закрито;
  - `BALANCES_UNAVAILABLE` — немає залишку на початок періоду.

Розрахунок ніколи не підміняє цифру банку. Розбіжність просто показується.

Дні проведення визначаються за календарем Europe/Kyiv. Якщо подія не містить `booking_date`, береться київська дата `occurred_at`. Якщо день перед початком періоду виходить за межу hot-retention мінус 1 день, запит обслуговує cold.

## REST API

Bearer-токен корпоративного користувача перевіряється в Auth (`ResolveAccessContext`, audience `obs-corporate-api`). На кожен запит Account перевіряє `CheckAccessForUser(ACCOUNTS_READ, READ)` і читає рахунок через `ReadAccountForUser`. Рахунок іншої компанії отримує `403`. Відповіді мають `Cache-Control: no-store`.

| Метод і шлях | Призначення |
| --- | --- |
| `GET /api/v1/statements/accounts/{accountId}/statement?from&to` | Заголовок виписки: залишки, обороти, `status`, `reconciliation` |
| `GET /api/v1/statements/accounts/{accountId}/statement/operations?from&to&direction&size&pageToken` | Рухи в порядку виписки (дата проведення, час, ідентифікатор банку). `direction`: `ALL`, `INCOMING`, `OUTGOING`; size 1–500, за замовчуванням 50. Токен прив'язаний до рахунку, періоду й напряму |
| `GET /api/v1/statements/accounts/{accountId}/statement.csv?from&to` | Потоковий CSV (UTF-8 з BOM, `;`, CRLF) |

Період — дати `YYYY-MM-DD` включно, не довше 366 днів (`STATEMENT_MAX_DAYS`). Кінець періоду не може бути пізніше за сьогодні. Суми передаються цілими числами в мінорних одиницях.

Особливості CSV:

- текстові клітинки, що починаються з `= + - @`, отримують апостроф (захист від formula injection);
- обороти в підсумку рахуються з тих самих рядків, що були записані;
- заголовок і залишки обчислюються до початку стрімінгу, тому помилки доступу чи сховища повертаються звичайним JSON.

Коди помилок: `INVALID_PERIOD`, `PERIOD_TOO_LONG`, `PERIOD_IN_FUTURE`, `INVALID_PAGE_SIZE`, `INVALID_PAGE_TOKEN`, `INVALID_DIRECTION`, `INVALID_REQUEST`, `AUTHENTICATION_REQUIRED`, `INVALID_ACCESS_TOKEN`, `ACCOUNT_DENIED`, `STATEMENT_STORAGE_UNAVAILABLE`, `AUTHENTICATION_UNAVAILABLE`, `ACCOUNT_SERVICE_UNAVAILABLE`.

### Виписка за всіма компаніями

| Метод і шлях | Призначення |
| --- | --- |
| `GET /api/v1/statements/companies/summary?from&to&companyIds` | Надходження й витрати за валютами: разом і за компаніями |
| `GET /api/v1/statements/companies/operations?from&to&companyIds&direction&internal&size&pageToken` | Рухи всіх рахунків в одному порядку; `direction`: `INCOMING`, `OUTGOING`; `internal`: `true` або `false` |

- Показано рахунки всіх компаній, доступних людині зараз, хоч яку з них обрано в сесії. Права перевіряє Account на кожен запит.
- **Перекази між показаними рахунками** — не дохід і не витрата: вони окремо в `internalIncoming` та `internalOutgoing`. Визначаються за IBAN контрагента. Якщо компанії немає у вибірці або банк не передав IBAN, рух рахується звичайним.
- Дві внутрішні суми можуть різнитися, коли банк провів лише одну сторону або друга потрапила в інший період.
- Якщо склад рахунків змінився, старий `pageToken` дає `INVALID_PAGE_TOKEN`: почніть читання спочатку.

Identity сервісу має бути в `ACCOUNT_COMPANIES_READERS`.

## Запуск

Для запуску потрібен SunJSSE з `X25519MLKEM768` (перевірено на Temurin 25.0.5.1). [Спільна політика TLS 1.3](../obs-tls/README.md) забороняє класичний обмін ключами. Перед прямим викликом Maven виконайте `mvn -f ../obs-tls/pom.xml install`.

```bash
export STATEMENT_HOT_CLICKHOUSE_PASSWORD=... STATEMENT_COLD_CLICKHOUSE_PASSWORD=...
docker compose up -d
KAFKA_TOPICS_CLI="docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh" KAFKA_BOOTSTRAP_SERVERS=localhost:9094 \
  STATEMENT_TOPIC_REPLICAS=1 STATEMENT_TOPIC_MIN_ISR=1 STATEMENT_TOPIC_PARTITIONS=3 scripts/create-kafka-topics.sh
```

Застосунку потрібні такі змінні:

- `KAFKA_BOOTSTRAP_SERVERS` (локально `localhost:9094` і `SPRING_PROFILES_ACTIVE=dev`: брокер із compose без TLS дозволяють лише профілі розробки, див. [політику Kafka](../obs-tls/README.md#kafka));
- `STATEMENT_HOT_CLICKHOUSE_URL` (локально `http://localhost:18133`)/`_USERNAME`/`_PASSWORD`/`_DATABASE` і такі ж для `COLD` (`http://localhost:18134`);
- `STATEMENT_AUTH_ADDRESS`, `STATEMENT_ACCOUNT_ADDRESS`;
- `STATEMENT_DEPENDENCY_TLS_CERTIFICATE`, `STATEMENT_DEPENDENCY_TLS_PRIVATE_KEY`, `STATEMENT_DEPENDENCY_TLS_CA`.

Workload сервісу треба додати до allowlists Auth (`AUTH_SESSION_READERS`) і Account (delegated readers). HTTP порт `8080` (`STATEMENT_HTTP_PORT`); `obs-api-gateway` за замовчуванням шукає сервіс на `http://127.0.0.1:18100`. Readiness перевіряє обидва ClickHouse.

```bash
scripts/verify.sh
```

Тести працюють на справжніх Kafka і ClickHouse (hot і cold — окремі бази одного сервера) через REST. Auth/Account у них підмінені. Тести перевіряють:

- звірку залишків і повторне закриття дня;
- дедуплікацію;
- порядок і пагінацію;
- CSV і захист від formula injection;
- `DISCREPANCY` і `PRELIMINARY`;
- маршрутизацію старих періодів у cold;
- карантин;
- 401/403/400.

Adapter `GrpcAccountAccess` проти справжніх Auth/Account тестами не покритий.
