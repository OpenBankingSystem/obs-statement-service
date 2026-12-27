# Події для виписок

Обидва топіки отримують UTF-8 protobuf JSON (`JsonFormat.printer()`) розміром до 64 KiB з `schemaVersion: 1`. Ключ запису — `account_id`. Виробники публікують з transactional outbox із `acks=all`. Невідомі поля ігноруються, тож нові поля можна додавати раніше, ніж оновиться statement-service.

## `obs.payment.account-operations.v1`

Власник — obs-payment-service. Подія [`AccountOperationEvent`](../src/main/proto/obs/payment/v1/account_operation_events.proto) публікується в тій самій транзакції, де `RecordAccountOperation` вперше зберігає проведений банком рух. Повторний ідентичний replay від банку нової події не створює.

| Поле | Правило |
| --- | --- |
| `eventId` | Канонічний UUIDv7, не змінюється між повторами outbox |
| `operationId`, `clientId`, `accountId`, `paymentId` | Канонічні UUID |
| `bankOperationId` | До 255 друкованих символів без пробілів; унікальний у межах рахунку |
| `direction` | `POSTED_DIRECTION_INCOMING` (кредит) або `POSTED_DIRECTION_OUTGOING` (дебет) |
| `amountMinor` | Додатне число в мінорних одиницях |
| `currency` | Код ISO 4217 рахунку |
| `occurredAt`, `recordedAt` | Час проведення в банку та час запису; точність — мікросекунди. `occurredAt` не може випереджати поточний час більш ніж на 5 хвилин |
| `bookingDate`, `valueDate` | `YYYY-MM-DD`. Без `bookingDate` використовується київська дата `occurredAt` |
| `counterpartyIban` | До 34 символів `A-Z0-9` |
| `counterpartyName` | До 255 символів без керівних символів |
| `counterpartyTaxId` | ЄДРПОУ, РНОКПП або іноземний код, `[A-Za-z0-9]{1,20}` |
| `purpose` | До 2048 символів |
| `documentNumber` | До 64 символів |

payment-service відхиляє нові операції, які не відповідають цим правилам, тому вони не потрапляють у карантин. `bookingDate`, `valueDate`, `counterpartyTaxId` і `documentNumber` передаються, якщо їх надав банківський конектор. Операції, збережені до появи подій, публікуються один раз без цих полів.

## `obs.account.day-balances.v1`

Власника треба визначити (bank sync в Account або bank-connector). [`AccountDayBalanceEvent`](../src/main/proto/obs/account/v1/account_balance_events.proto) публікується, коли банк закриває операційний день рахунку.

- `openingBalanceMinor` і `closingBalanceMinor` — знакові числа; `debitTurnoverMinor` і `creditTurnoverMinor` — невід'ємні. Має виконуватися `opening + credit − debit = closing`.
- `balanceDate` — операційний день, не пізніше за сьогодні в Europe/Kyiv.
- Повторне закриття того самого дня з пізнішим `closedAt` замінює попереднє. Так банк виправляє залишки після проводок заднім числом.

## Карантин

Невалідні записи потрапляють у `obs.statement.quarantine.v1` без змін, з заголовками `obs-statement-rejection` (код), `obs-statement-origin` (`topic-partition@offset`) і `obs-statement-tier`. Можливі коди:

- формат запису: `EMPTY_RECORD`, `RECORD_TOO_LARGE`, `INVALID_ENCODING`, `INVALID_JSON`, `UNSUPPORTED_SCHEMA_VERSION`;
- ідентифікатори: `INVALID_EVENT_ID`, `INVALID_OPERATION_ID`, `INVALID_CLIENT_ID`, `INVALID_ACCOUNT_ID`, `INVALID_BANK_OPERATION_ID`, `INVALID_PAYMENT_ID`;
- сума й валюта: `MISSING_DIRECTION`, `INVALID_AMOUNT`, `INVALID_CURRENCY`;
- час і дати: `INVALID_OCCURRED_AT`, `INVALID_RECORDED_AT`, `INVALID_BOOKING_DATE`, `INVALID_VALUE_DATE`, `OCCURRED_AT_IN_FUTURE`;
- контрагент і реквізити: `INVALID_COUNTERPARTY_IBAN`, `INVALID_COUNTERPARTY_NAME`, `INVALID_COUNTERPARTY_TAX_ID`, `INVALID_PURPOSE`, `INVALID_DOCUMENT_NUMBER`;
- денні залишки: `INVALID_BALANCE_DATE`, `INVALID_TURNOVER`, `INCONSISTENT_DAY_BALANCE`, `INVALID_CLOSED_AT`, `BALANCE_DATE_IN_FUTURE`, `CLOSED_AT_IN_FUTURE`;
- `UNEXPECTED_TOPIC`.
