# TechFix backend

Backend состоит из восьми сервисов на Java 17 и Spring Boot 4.0.9. Каждый сервис с данными имеет собственную базу и миграции Flyway. В локальном режиме используется H2, в Compose — семь отдельных баз PostgreSQL.

| Сервис | Порт | Назначение |
| --- | ---: | --- |
| `api-gateway` | 8079 | Маршрутизация `/api/v1/**` и CORS |
| `auth-service` | 8080 | Регистрация, вход и подписанные токены |
| `customer-service` | 8081 | Профили и устройства |
| `catalog-service` | 8082 | Услуги и филиалы |
| `request-service` | 8083 | Заявки, статусы и очередь событий |
| `schedule-service` | 8084 | Свободные слоты и бронирование |
| `notification-service` | 8085 | Входящие уведомления и повторная доставка |
| `payment-service` | 8086 | Окончательная стоимость, счета и платёжный адаптер |

## Запуск

Нужен JDK 17–27. Для локального запуска из каталога `backend` выполните `./gradlew test`, затем запустите каждый сервис отдельной командой `./gradlew :имя-сервиса:bootRun`. На Windows используйте `gradlew.bat`. H2-файлы создаются в `data` соответствующего сервиса. Сначала запустите справочники, расписание и уведомления, затем заявки; gateway можно запустить в любой момент.

Для этой рабочей копии файл `.env` уже создан со случайными паролями БД и сотрудника и секретом токенов. Он исключён из Git. На другой машине скопируйте `.env.example` в `.env` и замените значения секретов. Затем выполните из каталога `backend`:

```sh
docker compose up --build -d
docker compose ps
```

Compose ждёт готовности PostgreSQL и зависимых сервисов перед запуском gateway. Gateway доступен на `http://localhost:8079`. Проверка здоровья: `/actuator/health` на каждом порту. Метрики: `/actuator/metrics`. Остановка: `docker compose down`; том с базами при обычной остановке сохраняется.

Три существовавшие H2-базы (`customer`, `catalog`, `requests`) используют `baseline-on-migrate`, чтобы Flyway принял прежнюю схему за V1. Перед обновлением сохраните копию каталога `data`; для чистой установки можно удалить старые локальные H2-файлы. В PostgreSQL миграции выполняются с V1.

## Авторизация

`POST /api/v1/auth/login` принимает `{"phone":"+7 (999) 000-00-00","password":"demo-password"}` и возвращает `accessToken`, `customerId`, `role`, `expiresIn` (секунды). Клиент передаёт `Authorization: Bearer <accessToken>`. Токен действует один час. У сотрудника телефон `staff`, пароль берётся из `STAFF_PASSWORD` в `.env` (при отдельном запуске без Compose по умолчанию `staff-password`). После первого запуска пароли хешируются в БД, и переменные окружения больше не меняют сохранённые учётные записи.

`POST /api/v1/auth/register` создаёт учётную запись клиента и возвращает токен. Затем клиент создаёт профиль через `POST /api/v1/customers` с этим токеном. Идентификатор профиля берётся из токена. Клиент читает свой профиль, устройства, заявки, уведомления и счета. Сотрудник может читать клиентские данные, выставлять счета и менять статусы. Внутренние вызовы сервисов используют короткие токены роли `SERVICE`, подписанные общим `TECHFIX_TOKEN_SECRET`.

Прямые порты сервисов оставлены для Android-приложения и локальной разработки. За пределами доверенной сети открывайте только gateway и actuator по своим правилам сети. Для продакшена замените локальные демонстрационные пароли и используйте HTTPS.

## API

| Метод | Путь | Доступ и результат |
| --- | --- | --- |
| POST | `/api/v1/auth/register`, `/api/v1/auth/login` | Публичные вход и регистрация |
| GET/POST | `/api/v1/customers`, `/api/v1/customers/{id}` | Профиль; `GET` по ID |
| GET/POST | `/api/v1/customers/{id}/devices`, `.../devices/{deviceId}` | Устройства клиента |
| GET | `/api/v1/services`, `/api/v1/services/{id}` | Каталог услуг |
| GET | `/api/v1/branches`, `/api/v1/branches/{id}` | Филиалы |
| POST/GET | `/api/v1/requests` | Создать заявку / список с `customerId` |
| GET | `/api/v1/requests/active?customerId=...` | Заявка в работе или 204 |
| GET/PATCH | `/api/v1/requests/{id}`, `.../{id}/status` | Детали / статус сотрудником |
| GET | `/api/v1/schedule/slots?branchId=...&date=YYYY-MM-DD` | Свободные слоты на ближайшую неделю |
| GET | `/api/v1/notifications?customerId=...` | Входящие уведомления клиента |
| POST/GET | `/api/v1/payments/invoices`, `.../invoices/{id}` | Создать счёт сотрудником / прочитать |
| POST | `/api/v1/payments/invoices/{id}/pay` | Оплатить счёт |

Все пути работают через gateway. Порты сервисов тоже принимают эти пути напрямую.

Заявка создаётся с `customerId`, `deviceId`, `serviceId`, `branchId`, `visitAt` в ISO 8601 с часовым поясом и необязательным `note`. Ссылки проверяются через соседние сервисы. Время бронируется до сохранения заявки; уникальное ограничение БД запрещает двойную запись в один филиал и интервал. Демонстрационное расписание: один мастер на филиал, время 11:00, 13:00, 15:30 и 17:00 по `SCHEDULE_ZONE` (`Europe/Moscow` по умолчанию). Свободные интервалы доступны на семь дней вперёд. Статусы: `CONFIRMED → IN_PROGRESS → DONE` или `CONFIRMED → CANCELLED`. При отмене слот освобождается через очередь повторных попыток.

`request-service` сохраняет события в outbox в той же транзакции, что и заявку, и повторяет отправку в `notification-service`. Тот хранит уведомления клиента и, если задан `NOTIFICATION_WEBHOOK_URL`, отправляет их туда с `X-Webhook-Key`; при ошибке повторяет доставку с растущей задержкой. Без URL уведомления остаются во внутреннем списке и отмечаются доставленными локально.

Сотрудник создаёт счёт после статуса `DONE`: `{"requestId":"...","customerId":"demo","laborCents":400000,"partsCents":20000}`. Сумма вычисляется как труд плюс запчасти в копейках. Повторный счёт для одной заявки запрещён. По умолчанию платёжный адаптер работает локально и возвращает `local-<invoiceId>`; это тестовый режим без списания денег. Если заданы `PAYMENT_PROVIDER_URL` и `PAYMENT_PROVIDER_KEY`, сервис отправляет провайдеру `POST` с `X-Api-Key`, `Idempotency-Key` и JSON `{"amountCents":420000,"currency":"RUB"}`. Успешный ответ: `{"status":"PAID","reference":"..."}`. Повторная оплата уже оплаченного счёта не вызывает провайдера.

## Android

Debug-приложение получает токен демонстрационного клиента у `auth-service` и обновляет его перед истечением. Адрес хоста задаётся `-PtechfixApiHost=http://192.168.1.100` для физического устройства; эмулятор использует `http://10.0.2.2`. При изменении демонстрационного пароля в backend передайте `-PtechfixDemoPassword=...` при сборке приложения. Дата записи и часовой пояс согласованы с расписанием сервера. Для реальных пользователей приложению понадобится экран входа и хранение их учётных данных; текущий UI остаётся демонстрационным.

## Проверка

```powershell
cd backend
.\gradlew.bat test
```

JUnit проверяет токены, миграции и API клиентов, каталога, заявок, слотов, уведомлений, счетов и gateway. В тестах используется отдельная H2-база в памяти; платёжный провайдер и межсервисные вызовы подменяются там, где проверяется логика одного сервиса.

## Как устроена реализация на Spring Boot

### Модули и запуск

Файл [`settings.gradle`](settings.gradle) перечисляет восемь приложений и общий модуль `security-common`. Корневой [`build.gradle`](build.gradle) задаёт Java 17, Spring Boot 4.0.9, зависимости MVC, JPA, Bean Validation, Actuator и JUnit. Для сервисов с собственными данными подключены Flyway, драйвер PostgreSQL и H2 для локального запуска. `security-common` собирается как обычная библиотека; исполняемый JAR для него не нужен.

У каждого приложения есть класс `*Application` с `@SpringBootApplication` и методом `main`. При вызове `SpringApplication.run(...)` Spring создаёт контекст приложения: находит контроллеры, компоненты и конфигурацию в пакете сервиса, внедряет зависимости через конструкторы, создаёт HTTP-сервер и JPA-репозитории. Общий `AccessControl` находится в другом пакете, поэтому сервисы, которым он нужен, подключают его через `@Import`. `request-service` и `notification-service` дополнительно включают `@EnableScheduling` для фоновой обработки очередей.

Каждый процесс читает свой [`application.yml`](auth-service/src/main/resources/application.yml). Выражения вида `${DB_URL:...}` берут переменную окружения, а после двоеточия содержат локальное значение по умолчанию. В Compose сервис получает адрес своей базы PostgreSQL; без Compose он использует H2-файл в собственном каталоге `data`. `ddl-auto: validate` заставляет Hibernate проверять схему, но не менять её. Изменения схемы выполняет Flyway из `src/main/resources/db/migration` до создания JPA-модели. Actuator публикует `/actuator/health` и `/actuator/metrics`.

### Путь одного HTTP-запроса

1. Клиент отправляет запрос на gateway (порт 8079) либо напрямую в нужный сервис. `GatewayController` определяет адрес по первому сегменту `/api/v1/...`, пересылает метод, тело и заголовок `Authorization`, затем возвращает статус и тело ответа. CORS применяется на gateway к браузерным запросам.
2. Spring MVC сопоставляет путь с `@GetMapping`, `@PostMapping` или `@PatchMapping` контроллера. JSON преобразуется в `record` запроса. `@Valid` запускает проверки `@NotBlank`, `@Future`, `@Positive` и других ограничений до основной логики метода.
3. `AccessControl` получает Bearer-токен из текущего `HttpServletRequest`. `TokenCodec` проверяет HMAC-подпись и срок действия, затем контроллер сравнивает роль и владельца ресурса. Отсутствующий токен даёт HTTP 401, недостаточные права — HTTP 403.
4. Контроллер обращается к Spring Data `JpaRepository`. Spring создаёт реализацию интерфейса репозитория автоматически, а Hibernate преобразует сущности в строки БД. Методы `findBy...` и `existsBy...` образуют запросы по своим именам. Там, где требуется атомарность нескольких записей, `@Transactional` объединяет их в одну транзакцию.
5. Если нужны данные другого сервиса, компонент с `RestClient` отправляет HTTP-запрос с коротким токеном роли `SERVICE`. Каждый сервис владеет своей базой: заявка хранит идентификаторы и снимки названий, но не читает таблицы каталога напрямую.
6. Spring сериализует ответный `record` в JSON. `ResponseEntity` позволяет явно задать HTTP 201, 204 и заголовок `Location`; `ResponseStatusException` превращает ошибки проверки в соответствующие HTTP-статусы.

### Границы данных и согласованность

| Владелец данных | Таблицы | Другие сервисы получают данные через |
| --- | --- | --- |
| auth-service | `accounts` | токен и публичный API входа |
| customer-service | `customers`, `devices` | HTTP API клиентов |
| catalog-service | `repair_services`, `branches` | HTTP API справочников |
| request-service | `repair_requests`, `request_outbox` | HTTP API заявок |
| schedule-service | `masters`, `reservations` | HTTP API расписания |
| notification-service | `notifications` | HTTP API уведомлений |
| payment-service | `invoices` | HTTP API счетов |

При создании заявки `request-service` сначала проверяет ссылки и резервирует интервал в `schedule-service`. Затем он сохраняет заявку и событие уведомления в одной локальной транзакции. Если сохранение не удалось, он пытается освободить бронь. Это не распределённая транзакция: две базы не коммитятся одной командой. Для событий используется **outbox**: фоновый процесс повторяет отправку уведомления или освобождение слота после временного отказа соседнего сервиса. Получатель уведомлений узнаёт повтор по постоянному ID события и не создаёт дубликат.

Compose запускает один контейнер PostgreSQL с семью отдельными базами и постоянным томом. Сервисы стартуют после проверки готовности БД, а gateway ждёт здоровья зависимых сервисов. Секрет токенов и пароли передаются через переменные окружения из локального `.env`; этот файл исключён из Git. Порты 8080–8086 опубликованы для демонстрационного Android-клиента, который пока обращается к сервисам напрямую.

## Подробный разбор исходников по строкам

Ниже номера относятся к текущей версии Java-файлов. Каждая строка таблицы объясняет связанный участок реализации; пустые строки, импорты и закрывающие скобки не дублируются. Ссылки ведут к началу соответствующего участка кода.

### Общий модуль безопасности `security-common`

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 12–31 | [`TokenCodec`](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L12) | Конструктор получает общий секрет и часы. Минимальная длина секрета проверяется сразу, чтобы сервис не начал принимать слабоподписанные токены. Второй конструктор позволяет зафиксировать время в тестах. |
| 41–55 | [`issue`](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L41) | Проверяется ID владельца и положительный срок. Версия, ID, роль и момент окончания кодируются Base64URL; к закодированной строке добавляется HMAC-SHA256. Токен не хранится в БД, поэтому любой сервис с тем же секретом может проверить его локально. |
| 58–73 | [`verify`](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L58) | Разделяются полезная нагрузка и подпись. `MessageDigest.isEqual` сравнивает подписи без обычного раннего выхода. Затем проверяются версия формата, роль и срок; неверный токен даёт исключение. |
| 76–95 | [`sign`, `Role`, `Principal`](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L76) | `Mac` вычисляет подпись; enum различает клиента, сотрудника и внутренний сервис; `Principal` передаёт проверенные ID и роль в контроллер. |
| 20–29 | [`AccessControl`](security-common/src/main/java/ru/techfix/security/AccessControl.java#L20) | Spring внедряет секрет через `@Value`; `require(role)` сравнивает роль токена с требуемой и возвращает HTTP 403 при несовпадении. |
| 40–49 | [`requireOwnerOrStaff`](security-common/src/main/java/ru/techfix/security/AccessControl.java#L40) | Доступ к клиентским данным есть у самого клиента с совпадающим `customerId`, сотрудника и внутреннего сервиса. Это правило вызывается непосредственно перед чтением данных. |
| 52–66 | [`principal`](security-common/src/main/java/ru/techfix/security/AccessControl.java#L52) | `RequestContextHolder` даёт текущий servlet-запрос. Метод извлекает `Authorization: Bearer ...`, вызывает `verify` и преобразует отсутствие или порчу токена в HTTP 401. |

### `api-gateway`: маршрутизация и CORS

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 8–16 | [`GatewayApplication`](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L8) | `@SpringBootApplication` поднимает отдельный HTTP-процесс. Автоконфигурация DataSource исключена: gateway не владеет таблицами и не открывает соединение с БД. |
| 21–37 | [`GatewayController`](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L21) | В конструктор приходят адреса сервисов из конфигурации. `Map.of` закрепляет первый сегмент API-пути за конкретным сервисом, так что клиент не может сам указать произвольный адрес назначения. |
| 45–51 | [`forward`: выбор маршрута](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L45) | Берутся URI и первый сегмент после `/api/v1/`. Неизвестный сегмент даёт HTTP 404. Исходный путь и строка запроса добавляются к адресу найденного сервиса. |
| 52–68 | [`forward`: HTTP-обмен](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L52) | Читается тело входящего запроса, сохраняются метод, `Authorization` и `Content-Type`; ответ соседнего сервиса возвращается с его статусом, телом, типом содержимого и `Location`. Для соединения и запроса установлены таймауты. |
| 69–76 | [`forward`: ошибки](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L69) | Прерывание восстанавливает флаг потока; сетевые ошибки превращаются в HTTP 503. Gateway не подменяет ответ авторизации, который вернул сам сервис. |
| 10–21 | [`CorsConfiguration`](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L10) | Spring MVC получает разрешённые источники из настройки `techfix.allowed-origins`. Для `/api/v1/**` явно заданы методы и заголовки браузерных запросов. |

### `auth-service`: учётные записи и токены

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 8–16 | [`AuthApplication`](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L8) | Точка входа в собственный Spring-контекст сервиса. При старте создаются контроллер, JPA-репозиторий и команда заполнения демонстрационных аккаунтов. |
| 32–40 | [`AuthController`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L32) | Контроллер получает `AccountRepository` через конструктор и создаёт `TokenCodec` из общего секрета. Маршруты начинаются с `/api/v1/auth`. |
| 48–55 | [`register`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L48) | Проверяется уникальность телефона, создаётся UUID, пароль хешируется через `Passwords.hash`, роль фиксируется как `CUSTOMER`. `saveAndFlush` сразу выявляет конфликт уникального индекса, чтобы ответить HTTP 409. |
| 63–68 | [`login`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L63) | Репозиторий ищет запись по телефону, `Passwords.matches` сравнивает пароль с хешем. Неизвестный телефон и неправильный пароль дают одинаковый HTTP 401, не раскрывая существование аккаунта. |
| 71–89 | [`view`, `Credentials`, `AuthView`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L71) | Ответ содержит ID, роль, токен на 3600 секунд и срок действия. Входной `record` ограничивает пустые поля и длину пароля через Bean Validation. |
| 94–108 | [`Account`, `AccountRepository`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L94) | JPA-сущность хранит телефон, хеш и роль; телефон уникален. Spring Data создаёт запросы `findByPhone` и `existsByPhone` по именам методов. |
| 121–151 | [`Passwords`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L121) | Для каждого пароля создаётся случайная соль. PBKDF2-HMAC-SHA256 с 120 тысячами итераций выдаёт хеш; соль и хеш сохраняются вместе. Проверка декодирует их и сравнивает результат через `MessageDigest.isEqual`. |
| 155–168 | [`AuthSeed`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L155) | `CommandLineRunner` создаёт аккаунты `demo` и `staff`, только если этих ID ещё нет. Поэтому смена переменной окружения после первого запуска не меняет уже сохранённый пароль. |

### `catalog-service`: услуги и филиалы

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 8–16 | [`CatalogApplication`](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L8) | Запускает отдельный Spring-контекст каталога. Доступ к чтению справочников открыт без токена. |
| 20–27 | [`CatalogController`](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L20) | В контроллер внедряются два независимых JPA-репозитория: услуг и филиалов. Общий префикс путей — `/api/v1`. |
| 34–47 | [`services`, `service`](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L34) | Список сортируется по названию и преобразуется в `ServiceView`. Поиск одного ID использует `findById`; отсутствие услуги даёт HTTP 404. |
| 54–67 | [`branches`, `branch`](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L54) | Аналогично выдаются филиалы. ID филиала затем используется заявкой и расписанием, а название сохраняется в заявке как снимок. |
| 70–89 | [`view`, `ServiceView`, `BranchView`](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L70) | Методы `view` отделяют формат JSON от JPA-сущностей. `priceFrom` означает начальную стоимость услуги в рублях. |
| 94–121 | [`ServiceEntity`, `BranchEntity`, репозитории](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L94) | Сущности отображаются на таблицы `repair_services` и `branches`; репозитории добавляют выборку с сортировкой. |
| 125–139 | [`CatalogSeed`](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L125) | При пустых таблицах создаются демонстрационные услуги и филиалы; существующие справочники не перезаписываются. |

### `customer-service`: профили и устройства

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 9–17 | [`CustomerApplication`](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L9) | Поднимает сервис и через `@Import` добавляет проверку токенов из `security-common`. |
| 32–42 | [`CustomerController`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L32) | Через конструктор получает репозитории профилей и устройств, а также `AccessControl`. Все маршруты имеют префикс `/api/v1/customers`. |
| 50–53 | [`customer`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L50) | До чтения профиля проверяется владелец или служебная роль. Неизвестный ID возвращает HTTP 404. |
| 61–72 | [`createCustomer`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L61) | Новый ID не берётся из тела запроса: его определяет токен зарегистрированного клиента. Повторное создание профиля даёт HTTP 409; успешный ответ содержит `Location`. |
| 79–83 | [`devices`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L79) | Проверяет доступ и существование профиля, затем возвращает принадлежащие клиенту устройства по названию модели. |
| 92–97 | [`device`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L92) | Запрос `findByIdAndCustomerId` не позволяет получить чужое устройство даже по известному ID. |
| 106–113 | [`createDevice`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L106) | После проверки доступа создаётся UUID устройства, сохраняются модель, серийный номер и флаг основного устройства; ответ имеет HTTP 201. |
| 117–163 | [`findCustomer`, DTO](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L117) | Вспомогательные методы переводят сущности в ответы API. Входные `record` проверяют обязательные строки и нижнюю границу года обслуживания. |
| 168–202 | [`CustomerEntity`, `DeviceEntity`, репозитории](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L168) | Две таблицы разделяют профиль и устройства. Репозиторий устройств умеет фильтровать по владельцу; схема содержит внешний ключ на клиента. |
| 206–218 | [`CustomerSeed`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L206) | На первом запуске добавляет профиль `demo` и три демонстрационных устройства, не заменяя уже сохранённые записи. |

### `request-service`: заявки, проверки ссылок и outbox

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 10–18 | [`RequestApplication`](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L10) | `@Import` подключает общий контроль доступа; `@EnableScheduling` включает вызов фонового диспетчера событий. |
| 40–52 | [`RepairRequestController`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L40) | Через конструктор получает репозиторий заявок, HTTP-клиенты справочников и расписания, проверку доступа и outbox. Путь контроллера — `/api/v1/requests`. |
| 62–69 | [`create`: проверки и бронь](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L62) | Владелец определяется токеном. Отдельные HTTP-вызовы подтверждают существование клиента, принадлежность устройства, услугу и филиал. После этого создаётся ID заявки и резервируется время. |
| 70–82 | [`create`: транзакция](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L70) | `saveAndFlush` записывает заявку со снимками модели и названий, а затем событие `NOTIFY` в той же локальной транзакции. При исключении во время этих записей выполняется попытка освободить бронь. HTTP 201 содержит `Location` новой заявки. |
| 90–95 | [`list`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L90) | Владелец или сотрудник получает заявки клиента, отсортированные по времени создания от новых к старым. |
| 103–109 | [`active`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L103) | Ищется последняя заявка со статусом `IN_PROGRESS`; если её нет, возвращается HTTP 204 без тела. |
| 117–121 | [`get`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L117) | Заявка сначала ищется по ID, затем проверяется доступ к данным её владельца. |
| 132–155 | [`changeStatus`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L132) | Только сотрудник переводит `CONFIRMED` в `IN_PROGRESS` или `CANCELLED`, а `IN_PROGRESS` — в `DONE`. Недопустимый переход даёт HTTP 409. Закрытие ставит `closedAt`; `@Version` обнаруживает конкурирующее изменение. Событие уведомления сохраняется в outbox; отмена добавляет отдельное событие освобождения слота. |
| 158–206 | [`find`, `view`, входные и выходные DTO](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L158) | `find` переводит отсутствие ID в HTTP 404; `view` собирает ответ без выдачи JPA-сущности. `NewRequest` требует будущего времени и ограничивает комментарий 1000 символами; `StatusChange` требует статус. |
| 210–245 | [`RequestStatus`, сущность и репозиторий](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L210) | Сущность содержит владельца, время, статус, снимки названий и версию для оптимистической блокировки. Методы репозитория выбирают список и активную заявку по клиенту. |
| 22–31 | [`ReferenceClient`: настройка](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L22) | Два `RestClient` направлены в `customer-service` и `catalog-service`; соединение и чтение ограничены тремя секундами. Общий секрет используется для служебного токена. |
| 34–52 | [`ReferenceClient`: четыре проверки](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L34) | Клиент, устройство, услуга и филиал читаются через публичные API соседних сервисов. Для устройства используется URL, включающий ID владельца. Ответы содержат минимум полей для проверки и снимка заявки. |
| 55–78 | [`ReferenceClient`: обмен и ошибки](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L55) | Каждый запрос получает короткий Bearer-токен роли `SERVICE`. Чужой HTTP 404 превращается в HTTP 400 для некорректной ссылки; сетевые сбои и другие ошибки — в HTTP 503. Пустой ответ тоже считается недоступностью зависимости. |
| 21–27 | [`ScheduleClient`: настройка](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L21) | `RestClient` адресует сервис расписания с таймаутами и подписывает внутренние команды тем же секретом. |
| 33–45 | [`ScheduleClient.reserve`](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L33) | Отправляет `POST` с ID заявки, филиалом и временем. Конфликт занятого интервала сохраняется как HTTP 409; прочие ошибки зависимости возвращаются как HTTP 503. |
| 48–61 | [`ScheduleClient.release`](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L48) | `DELETE` освобождает резерв по ID заявки. Метод вызывается при компенсации ошибки создания и фоновым диспетчером после отмены. |
| 22–45 | [`RequestOutbox`, тип и репозиторий](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L22) | Таблица `request_outbox` хранит уникальный ID события, вид `NOTIFY` или `RELEASE_SLOT`, число попыток и время следующей обработки. Репозиторий выбирает события, срок которых наступил. |
| 49–63 | [`RequestOutboxDispatcher`: настройка](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L49) | Компонент получает outbox и клиент расписания; отдельный `RestClient` доставляет уведомления с таймаутами и служебным токеном. |
| 67–88 | [`RequestOutboxDispatcher.dispatch`](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L67) | Планировщик каждые пять секунд просматривает готовые события. Успешное событие удаляется; после сетевой ошибки число попыток растёт, а задержка увеличивается до часа. Для уведомления передаётся постоянный ID события, позволяющий получателю распознать повтор. |

### `schedule-service`: доступные интервалы и бронирования

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 9–17 | [`ScheduleApplication`](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L9) | Запускает приложение расписания и явно подключает `AccessControl` из общего модуля. |
| 37–50 | [`ScheduleController`: зависимости](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L37) | Репозитории мастеров и броней внедряются через конструктор. Часовой пояс берётся из `techfix.schedule-zone`; четыре времени дня объявлены в `TIMES`. |
| 59–69 | [`slots`](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L59) | Для филиала находится мастер. Дата допускается от текущего дня до семи дней вперёд по настроенному часовому поясу. Для каждого времени `available` истинно, если момент ещё не прошёл и бронь филиала на него отсутствует. |
| 78–90 | [`reserve`: доступ и повторы](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L78) | Только роль `SERVICE` может бронировать. Проверяются филиал, допустимое время и семидневное окно. Повтор той же команды с тем же ID заявки возвращает существующую бронь; несовпадающий повтор даёт HTTP 409. |
| 91–98 | [`reserve`: сохранение](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L91) | Бронь сразу сбрасывается в БД через `saveAndFlush`. Уникальное ограничение пары филиал/время защищает от конкурентной записи; нарушение превращается в HTTP 409. |
| 106–111 | [`release`](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L106) | Внутренний сервис удаляет бронь заявки. Отсутствующая бронь тоже возвращает HTTP 204, поэтому повтор освобождения безопасен. |
| 114–140 | [`view` и DTO](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L114) | `NewReservation` проверяет непустые ID и будущее время; `ReservationView` содержит назначенного мастера, `SlotView` — признак доступности. |
| 145–176 | [`Master`, `Reservation`, репозитории](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L145) | Две JPA-сущности разделяют справочник мастеров и занятые интервалы. Spring Data находит мастера по филиалу и проверяет существование брони на конкретное время. |
| 180–190 | [`ScheduleSeed`](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L180) | При пустом справочнике добавляет по одному демонстрационному мастеру для трёх филиалов. Повторный старт не заменяет данные. |

### `notification-service`: приём событий и доставка

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 11–19 | [`NotificationApplication`](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L11) | Включает планировщик `@EnableScheduling` для фоновой отправки и импортирует общий контроль доступа. |
| 33–40 | [`NotificationController`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L33) | Контроллер получает репозиторий и `AccessControl`; маршруты находятся под `/api/v1/notifications`. |
| 48–58 | [`enqueue`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L48) | Событие принимает только роль `SERVICE`. ID события служит ключом идемпотентности: повтор с тем же владельцем и заявкой возвращает уже сохранённую запись, а попытка переиспользовать ID для другой пары даёт HTTP 409. |
| 66–70 | [`list`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L66) | Владелец, сотрудник или внутренний сервис читает уведомления данного клиента от новых к старым. |
| 73–99 | [`view` и DTO](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L73) | `NewNotification` проверяет обязательные поля. Ответ содержит текст, тип, состояние доставки, число неудачных попыток и время создания. |
| 103–129 | [`DeliveryStatus`, сущность и репозиторий](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L103) | Новая запись получает статус `PENDING` и ближайшее время отправки. Репозиторий отдельно выбирает историю клиента и ожидающие события, доступные к обработке. |
| 133–147 | [`NotificationDispatcher`: настройка](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L133) | Адрес и ключ внешнего webhook читаются из конфигурации. HTTP-клиент ограничивает время соединения и ожидания ответа. Пустой адрес включает локальный режим. |
| 151–170 | [`NotificationDispatcher.dispatch`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L151) | Планировщик выбирает готовые `PENDING` записи. С заданным URL посылает JSON и `X-Webhook-Key`; без URL помечает запись доставленной локально. Ошибка оставляет `PENDING`, увеличивает число попыток и переносит следующую отправку с задержкой до часа. |

### `payment-service`: счёт и платёжный адаптер

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 12–20 | [`PaymentApplication`](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L12) | Создаёт контекст платёжного сервиса и импортирует общий контроль доступа. |
| 44–60 | [`PaymentController`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L44) | Через конструктор получает репозиторий счетов, проверку прав, реализацию `PaymentProvider` и HTTP-клиент заявок. |
| 70–85 | [`create`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L70) | Счёт создаёт сотрудник. Сервис заявок подтверждает, что заявка имеет статус `DONE` и принадлежит переданному клиенту. Сумма работ и запчастей складывается через `Math.addExact`; переполнение даёт HTTP 400. Предварительная проверка и уникальный индекс не позволяют завести второй счёт на ту же заявку. |
| 93–97 | [`get`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L93) | Сначала загружается счёт, затем проверяется право читать данные его клиента. |
| 108–118 | [`pay`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L108) | `@Transactional` держит блокировку строки счёта. Оплаченный счёт возвращается без нового вызова провайдера; иначе адаптер получает ID счёта как ключ идемпотентности, а сервис сохраняет ссылку операции, статус `PAID` и время оплаты. |
| 121–154 | [`find`, `view` и DTO](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L121) | Ненайденный счёт даёт HTTP 404. Входной `record` требует положительную стоимость работ и неотрицательную стоимость запчастей; ответ показывает рассчитанный итог и результат оплаты. Все суммы выражены в копейках. |
| 158–189 | [`InvoiceStatus`, `Invoice`, `InvoiceRepository`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L158) | Сущность хранит состав стоимости, итог, статус и ссылку провайдера; `@Version` добавляет контроль версии. `findLocked` использует `PESSIMISTIC_WRITE`, удерживая блокировку в транзакции оплаты. |
| 192–210 | [`PaymentProvider` и настройка адаптера](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L192) | Интерфейс отделяет контроллер от конкретной оплаты. `ConfiguredPaymentProvider` читает URL и ключ провайдера из конфигурации и создаёт HTTP-клиент с таймаутами. |
| 218–236 | [`ConfiguredPaymentProvider.charge`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L218) | Без URL возвращается локальный демонстрационный `reference`, реальные деньги не списываются. Для внешнего API требуются ключ и URL; отправляются сумма в копейках, валюта `RUB`, `X-Api-Key` и `Idempotency-Key`. Принимается только подтверждение `PAID` со ссылкой, отличной от `null`; ошибки зависимости дают HTTP 502 или 503. |
| 241–270 | [`RequestLookup`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L241) | Перед выставлением счёта читает минимальные поля заявки через HTTP с коротким токеном роли `SERVICE`. Сбой чтения или пустой ответ превращается в HTTP 502. |

### Как читать и проверять эту карту

Номера строк позволяют открыть конкретное место реализации, а JavaDoc в исходниках описывает назначение класса, входные параметры, возвращаемое значение и важные ограничения публичных методов. После изменения исходников номера в этой карте нужно обновлять. Для локальной проверки выполните `./gradlew.bat javadoc test` из `backend` в PowerShell; HTML-документация появится в `*/build/docs/javadoc` каждого модуля.
