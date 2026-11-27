# TechFix backend

Backend состоит из восьми сервисов на Java 17 и Spring Boot 4.0.9, общей библиотеки безопасности и консоли сотрудника `admin-cli`. Каждый сервис с данными имеет собственную базу и миграции Flyway. В локальном режиме используется H2, в Compose — семь отдельных баз PostgreSQL.

## Содержание

1. [Состав системы](#состав-системы)
2. [Запуск](#запуск)
3. [Авторизация](#авторизация)
4. [Безопасность идентификаторов](#безопасность-идентификаторов)
5. [API](#api)
6. [Консоль сотрудника](#консоль-сотрудника)
7. [Android](#android)
8. [Проверка](#проверка)
9. [Как устроена реализация на Spring Boot](#как-устроена-реализация-на-spring-boot)
10. [Подробный разбор исходников по строкам](#подробный-разбор-исходников-по-строкам)
11. [Архитектура по шагам](#архитектура-по-шагам)
12. [Конфигурация и Docker по шагам](#конфигурация-и-docker-по-шагам)
13. [Модель данных и миграции](#модель-данных-и-миграции)
14. [Сценарий работы с API](#сценарий-работы-с-api)
15. [Обработка ошибок и границы реализации](#обработка-ошибок-и-границы-реализации)
16. [Построчный атлас файлов](#построчный-атлас-файлов)

## Состав системы

| Модуль | Порт | Назначение |
| --- | ---: | --- |
| `api-gateway` | 8079 | Маршрутизация `/api/v1/**` и CORS |
| `auth-service` | 8080 | Регистрация, вход и подписанные токены |
| `customer-service` | 8081 | Профили и устройства |
| `catalog-service` | 8082 | Услуги и филиалы |
| `request-service` | 8083 | Заявки, статусы и очередь событий |
| `schedule-service` | 8084 | Свободные слоты и бронирование |
| `notification-service` | 8085 | Входящие уведомления и повторная доставка |
| `payment-service` | 8086 | Окончательная стоимость, счета и платёжный адаптер |
| `admin-cli` | — | Интерактивная консоль сотрудника через gateway; собственного порта и БД нет |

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

## Безопасность идентификаторов

Поле `id` в ответах заявок и счетов теперь является **публичным UUID**, а не первичным ключом таблицы. Внутри `repair_requests` и `invoices` используется отдельный числовой `internal_id`. Аналогично `NotificationView.id` — публичный ID события, а таблица `notifications` хранит отдельный `internal_id`. JPA-сущности не возвращаются из контроллеров напрямую: методы `view` собирают DTO только с полями API. Клиенту по-прежнему нужен публичный ID, чтобы открыть свою заявку или счёт по ссылке; сам по себе ID не даёт права доступа.

Миграции переносят прежний UUID из столбца `id` в `public_id` (`event_id` для уведомлений), поэтому уже выданные ссылки продолжают работать. Новые строки получают внутренний числовой ключ автоматически. При запросе одной заявки или счёта без токена ответ всегда HTTP 401. Для клиента чужой публичный ID и несуществующий ID оба возвращают HTTP 404; сотрудник и доверенный внутренний сервис могут читать объекты по своим ролям. Списки всех клиентов, заявок и счетов требуют `STAFF`.

Остальные ID в API имеют предметное назначение: `customerId` идентифицирует владельца токена, `deviceId` — устройство, `serviceId` и `branchId` — элементы справочника. Их нельзя использовать как секрет или замену проверке прав. Для входа также ограничена длина логина и пароля до запуска дорогого PBKDF2-хеширования.

## API

| Метод | Путь | Доступ и результат |
| --- | --- | --- |
| POST | `/api/v1/auth/register`, `/api/v1/auth/login` | Публичные вход и регистрация |
| POST / GET | `/api/v1/customers` / `/api/v1/customers/{id}` | Создать профиль клиента / прочитать профиль по ID |
| GET | `/api/v1/customers` | Все профили, только сотруднику |
| GET/POST | `/api/v1/customers/{id}/devices`, `.../devices/{deviceId}` | Устройства клиента |
| GET | `/api/v1/services`, `/api/v1/services/{id}` | Каталог услуг |
| GET | `/api/v1/branches`, `/api/v1/branches/{id}` | Филиалы |
| POST/GET | `/api/v1/requests` | Создать заявку / список с `customerId` |
| GET | `/api/v1/requests/all` | Все заявки, только сотруднику |
| GET | `/api/v1/requests/active?customerId=...` | Заявка в работе или 204 |
| GET/PATCH | `/api/v1/requests/{id}`, `.../{id}/status` | Детали / статус сотрудником |
| GET | `/api/v1/schedule/slots?branchId=...&date=YYYY-MM-DD` | Свободные слоты на ближайшую неделю |
| GET | `/api/v1/notifications?customerId=...` | Входящие уведомления клиента |
| POST / GET | `/api/v1/payments/invoices` / `/api/v1/payments/invoices/{id}` | Создать счёт сотрудником / прочитать по ID |
| GET | `/api/v1/payments/invoices` | Все счета, только сотруднику |
| POST | `/api/v1/payments/invoices/{id}/pay` | Оплатить счёт |

Все пути работают через gateway. Порты сервисов тоже принимают эти пути напрямую.

Заявка создаётся с `customerId`, `deviceId`, `serviceId`, `branchId`, `visitAt` в ISO 8601 с часовым поясом и необязательным `note`. Ссылки проверяются через соседние сервисы. Время бронируется до сохранения заявки; уникальное ограничение БД запрещает двойную запись в один филиал и интервал. Демонстрационное расписание: один мастер на филиал, время 11:00, 13:00, 15:30 и 17:00 по `SCHEDULE_ZONE` (`Europe/Moscow` по умолчанию). Свободные интервалы доступны на семь дней вперёд. Статусы: `CONFIRMED → IN_PROGRESS → DONE` или `CONFIRMED → CANCELLED`. При отмене слот освобождается через очередь повторных попыток.

`request-service` сохраняет события в outbox в той же транзакции, что и заявку, и повторяет отправку в `notification-service`. Тот хранит уведомления клиента и, если задан `NOTIFICATION_WEBHOOK_URL`, отправляет их туда с `X-Webhook-Key`; при ошибке повторяет доставку с растущей задержкой. Без URL уведомления остаются во внутреннем списке и отмечаются доставленными локально.

Сотрудник создаёт счёт после статуса `DONE`: `{"requestId":"...","customerId":"demo","laborCents":400000,"partsCents":20000}`. Сумма вычисляется как труд плюс запчасти в копейках. Повторный счёт для одной заявки запрещён. По умолчанию платёжный адаптер работает локально и возвращает `local-<invoiceId>`; это тестовый режим без списания денег. Если заданы `PAYMENT_PROVIDER_URL` и `PAYMENT_PROVIDER_KEY`, сервис отправляет провайдеру `POST` с `X-Api-Key`, `Idempotency-Key` и JSON `{"amountCents":420000,"currency":"RUB"}`. Успешный ответ: `{"status":"PAID","reference":"..."}`. Повторная оплата уже оплаченного счёта не вызывает провайдера.

## Консоль сотрудника

Модуль [`admin-cli`](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java) — интерактивное приложение для сотрудника. Он использует gateway и Bearer-токен роли `STAFF`, не подключается напрямую к PostgreSQL и не требует общего секрета `TECHFIX_TOKEN_SECRET`. Поэтому права на каждую операцию проверяет тот же backend, что обслуживает Android и HTTP-клиентов. После входа меню позволяет:

| Команда | Действие |
| ---: | --- |
| 1–2 | Список клиентов, профиль и устройства клиента. |
| 3–4 | Каталог услуг, филиалы и свободные интервалы на дату. |
| 5–7 | Все заявки, детали заявки, переход статуса по допустимой схеме. |
| 8–10 | Все счета, выставление счёта для завершённой заявки, чтение счёта. |
| 11 | Уведомления указанного клиента. |
| 12 | Оплата счёта после явного ввода `ДА`; при внешнем провайдере это может инициировать реальное списание. |
| 0 | Выход. |

Для запуска на компьютере сначала поднимите backend, затем выполните:

```powershell
cd backend
.\gradlew.bat :admin-cli:bootJar
java -jar admin-cli/build/libs/admin-cli-0.1.0.jar
```

По умолчанию консоль обращается к `http://localhost:8079`. Другой адрес можно передать первым аргументом: `java -jar admin-cli/build/libs/admin-cli-0.1.0.jar https://api.example.org`. Вместо аргумента можно задать `TECHFIX_API_URL`. Запуск в Compose выполняется отдельной интерактивной командой, поскольку консоль не является постоянным сервером:

```powershell
docker compose --profile admin run --rm admin-cli
```

При входе укажите логин `staff` и пароль из `STAFF_PASSWORD`, который был задан **при первом создании** аккаунта в базе. Если терминал поддерживает `System.console()`, ввод пароля скрыт; при запуске без полноценного терминала приложение предупреждает, что ввод виден. Сеанс с ролью `CUSTOMER` отклоняется. Если токен истёк, консоль предлагает войти снова. Для сумм счёта вводятся **рубли**, например `4200,50`; клиент переводит их в целое число копеек без округления. Данные передаются в API как `laborCents` и `partsCents`.

Три дополнительных маршрута чтения предназначены для администратора: `GET /api/v1/customers`, `GET /api/v1/requests/all`, `GET /api/v1/payments/invoices`. Все три требуют `STAFF`; существующие маршруты клиента по-прежнему проверяют владельца. Полный разбор консоли по строкам находится в построчном атласе ниже.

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

Файл [`settings.gradle`](settings.gradle) перечисляет восемь серверных приложений, общий модуль `security-common` и консоль `admin-cli`. Корневой [`build.gradle`](build.gradle) задаёт Java 17, Spring Boot 4.0.9, зависимости MVC, JPA, Bean Validation, Actuator и JUnit. Для сервисов с собственными данными подключены Flyway, драйвер PostgreSQL и H2 для локального запуска. `security-common` собирается как обычная библиотека; исполняемый JAR для него не нужен. `admin-cli` собирается в исполняемый JAR, но запускает обычный Java `main` без Spring-контекста и HTTP-сервера.

У каждого серверного приложения есть класс `*Application` с `@SpringBootApplication` и методом `main`. При вызове `SpringApplication.run(...)` Spring создаёт контекст приложения: находит контроллеры, компоненты и конфигурацию в пакете сервиса, внедряет зависимости через конструкторы, создаёт HTTP-сервер и JPA-репозитории. Общий `AccessControl` находится в другом пакете, поэтому сервисы, которым он нужен, подключают его через `@Import`. `request-service` и `notification-service` дополнительно включают `@EnableScheduling` для фоновой обработки очередей.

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
| 71–90 | [`view`, `Credentials`, `AuthView`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L71) | Ответ содержит ID, роль, токен на 3600 секунд и срок действия. Входной `record` ограничивает логин 64 символами, а пароль диапазоном 8–128 до PBKDF2. |
| 95–109 | [`Account`, `AccountRepository`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L95) | JPA-сущность хранит телефон, хеш и роль; телефон уникален. Spring Data создаёт запросы `findByPhone` и `existsByPhone` по именам методов. |
| 122–152 | [`Passwords`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L122) | Для каждого пароля создаётся случайная соль. PBKDF2-HMAC-SHA256 с 120 тысячами итераций выдаёт хеш; соль и хеш сохраняются вместе. Проверка декодирует их и сравнивает результат через `MessageDigest.isEqual`. |
| 156–169 | [`AuthSeed`](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L156) | `CommandLineRunner` создаёт аккаунты `demo` и `staff`, только если этих ID ещё нет. Поэтому смена переменной окружения после первого запуска не меняет уже сохранённый пароль. |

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
| 50–53 | [`allCustomers`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L50) | Только сотрудник получает все профили, отсортированные по имени. Консоль использует маршрут для поиска клиентов без заранее известного ID. |
| 61–64 | [`customer`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L61) | До чтения профиля проверяется владелец или служебная роль. Неизвестный ID возвращает HTTP 404. |
| 72–83 | [`createCustomer`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L72) | Новый ID не берётся из тела запроса: его определяет токен зарегистрированного клиента. Повторное создание профиля даёт HTTP 409; успешный ответ содержит `Location`. |
| 90–94 | [`devices`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L90) | Проверяет доступ и существование профиля, затем возвращает принадлежащие клиенту устройства по названию модели. |
| 103–108 | [`device`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L103) | Запрос `findByIdAndCustomerId` не позволяет получить чужое устройство даже по известному ID. |
| 117–124 | [`createDevice`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L117) | После проверки доступа создаётся UUID устройства, сохраняются модель, серийный номер и флаг основного устройства; ответ имеет HTTP 201. |
| 128–174 | [`findCustomer`, DTO](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L128) | Вспомогательные методы переводят сущности в ответы API. Входные `record` проверяют обязательные строки и нижнюю границу года обслуживания. |
| 179–216 | [`CustomerEntity`, `DeviceEntity`, репозитории](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L179) | Две таблицы разделяют профиль и устройства. Репозиторий профилей сортирует список для администратора, репозиторий устройств фильтрует по владельцу; схема содержит внешний ключ на клиента. |
| 219–231 | [`CustomerSeed`](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L219) | На первом запуске добавляет профиль `demo` и три демонстрационных устройства, не заменяя уже сохранённые записи. |

### `request-service`: заявки, проверки ссылок и outbox

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 10–18 | [`RequestApplication`](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L10) | `@Import` подключает общий контроль доступа; `@EnableScheduling` включает вызов фонового диспетчера событий. |
| 42–54 | [`RepairRequestController`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L42) | Через конструктор получает репозиторий заявок, HTTP-клиенты справочников и расписания, проверку доступа и outbox. Путь контроллера — `/api/v1/requests`. |
| 64–71 | [`create`: проверки и бронь](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L64) | Владелец определяется токеном. HTTP-вызовы подтверждают клиента, устройство, услугу и филиал. Резервирование использует публичный UUID, а не внутренний ключ таблицы заявок. |
| 72–84 | [`create`: транзакция](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L72) | `saveAndFlush` записывает заявку и событие `NOTIFY` в одной локальной транзакции. HTTP 201 содержит `Location` с публичным UUID; внутренний `internal_id` остаётся в БД. |
| 92–97 | [`list`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L92) | Владелец или сотрудник получает заявки клиента, отсортированные от новых к старым. |
| 106–110 | [`all`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L106) | Только сотрудник получает общий список заявок от новых к старым. |
| 118–124 | [`active`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L118) | Ищется последняя заявка `IN_PROGRESS`; если её нет, возвращается HTTP 204. |
| 132–137 | [`get`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L132) | Токен проверяется до поиска. Для клиента чужой и несуществующий публичные ID оба дают HTTP 404. |
| 148–171 | [`changeStatus`](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L148) | Только сотрудник применяет допустимый переход статуса. Оптимистическая версия обнаруживает конкурентную запись; уведомление и освобождение слота ставятся в outbox. |
| 174–234 | [`find`, `requireVisible`, `view` и DTO](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L174) | Поиск идёт по `public_id`, проверка скрывает чужую запись, а ответ собирается из разрешённых полей без `internalId`. |
| 236–270 | [`RepairRequestEntity` и репозиторий](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L236) | `internalId` — первичный ключ БД; `publicId` — уникальный UUID API. Репозиторий ищет по публичному ID и выбирает списки. |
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
| 35–42 | [`NotificationController`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L35) | Контроллер получает репозиторий и `AccessControl`; маршруты находятся под `/api/v1/notifications`. |
| 50–60 | [`enqueue`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L50) | Событие принимает только роль `SERVICE`. Публичный `eventId` защищает от повторной отправки; внутренний числовой ключ не возвращается. |
| 68–72 | [`list`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L68) | Владелец, сотрудник или внутренний сервис читает уведомления данного клиента от новых к старым. |
| 75–101 | [`view` и DTO](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L75) | Ответ содержит публичный ID события, текст, тип, состояние доставки, число попыток и время создания. |
| 105–133 | [`DeliveryStatus`, сущность и репозиторий](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L105) | `internalId` — первичный ключ БД, `eventId` — уникальный внешний ID; новая запись получает `PENDING`. |
| 137–151 | [`NotificationDispatcher`: настройка](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L137) | Адрес и ключ webhook читаются из конфигурации; пустой адрес включает локальный режим. |
| 155–174 | [`NotificationDispatcher.dispatch`](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L155) | Планировщик доставляет готовые записи, затем отмечает успех или переносит повтор с растущей задержкой. |

### `payment-service`: счёт и платёжный адаптер

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 12–20 | [`PaymentApplication`](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L12) | Создаёт контекст платёжного сервиса и импортирует общий контроль доступа. |
| 47–63 | [`PaymentController`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L47) | Через конструктор получает репозиторий счетов, проверку прав, провайдера и HTTP-клиент заявок. |
| 73–88 | [`create`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L73) | Только сотрудник создаёт счёт для завершённой заявки; сумма вычисляется через `Math.addExact`, а уникальный `request_id` запрещает дубликат. |
| 96–101 | [`get`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L96) | Токен проверяется до поиска. Чужой и несуществующий публичные ID оба дают клиенту HTTP 404. |
| 108–112 | [`allInvoices`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L108) | Только сотрудник получает все счета, упорядоченные по ID заявки. |
| 123–133 | [`pay`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L123) | Транзакция блокирует строку счёта; провайдер получает публичный UUID как ключ идемпотентности, внутренний ключ БД не покидает сервис. |
| 137–175 | [`find`, `requireVisible`, `view` и DTO](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L137) | Поиск идёт по `public_id`, ответ собирается без `internalId`. Суммы в DTO выражены в копейках. |
| 179–212 | [`InvoiceStatus`, `Invoice`, `InvoiceRepository`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L179) | `internalId` — первичный ключ БД, `publicId` — уникальный UUID API. `findLocked` ищет по публичному ID и удерживает блокировку. |
| 216–234 | [`PaymentProvider` и настройка адаптера](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L216) | Интерфейс отделяет контроллер от конкретной оплаты; адаптер читает URL и ключ провайдера из конфигурации. |
| 242–260 | [`ConfiguredPaymentProvider.charge`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L242) | Без URL результат локальный. Внешний API получает сумму, валюту `RUB`, `X-Api-Key` и `Idempotency-Key`; ошибка даёт HTTP 502/503. |
| 265–294 | [`RequestLookup`](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L265) | Перед выставлением счёта читает публичный ID, клиента и статус заявки через HTTP с коротким токеном `SERVICE`. |

### `admin-cli`: консоль сотрудника

| Строки | Реализация | Что происходит |
| --- | --- | --- |
| 13–31 | [`AdminCliApplication`](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L13) | Читает URL gateway из аргумента или `TECHFIX_API_URL`, создаёт HTTP-клиент и меню с UTF-8-выводом. Базу и внутренние токены приложение не открывает. |
| 22–40 | [`AdminApi`: адрес](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L22) | Проверяет HTTP(S)-адрес, создаёт `HttpClient` с таймаутом соединения. |
| 48–57 | [`AdminApi.login`](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L48) | Отправляет логин и пароль в auth-service через gateway; сохраняет токен только после проверки роли `STAFF`. |
| 59–72 | [`AdminApi`: запросы чтения](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L59) | Собирает маршруты клиентов, каталога, расписания, заявок, счетов и уведомлений. ID пути ограничивается допустимыми символами, параметры строки запроса URL-кодируются. |
| 76–91 | [`AdminApi`: команды изменения](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L76) | PATCH меняет статус, POST выставляет счёт в копейках и после подтверждения инициирует оплату. |
| 99–140 | [`AdminApi.exchange`](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L99) | Добавляет Bearer-токен, сериализует JSON, ждёт HTTP-ответ, превращает ошибочный статус в понятное исключение и не включает секреты в сообщения об ошибках. |
| 29–52 | [`AdminConsole.run`](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L29) | После входа показывает меню, выполняет команды до выхода или конца ввода; HTTP 401 запускает повторный вход. |
| 54–72 | [`AdminConsole.authenticate`](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L54) | Запрашивает аккаунт сотрудника и пароль. В системном терминале пароль скрыт; при ошибке вход можно повторить. |
| 80–116 | [`AdminConsole.execute`](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L80) | Сопоставляет номера меню с методами API, проверяет формат даты и выводит списки или карточки. |
| 118–160 | [`AdminConsole`: операции](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L118) | Смена статуса ограничена допустимыми переходами, счёт создаётся только после `DONE`, а оплата требует точного подтверждения `ДА`. |
| 163–173 | [`moneyCents`](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L163) | `BigDecimal` переводит рубли в копейки без округления; отрицательные суммы и лишние дробные знаки отклоняются. |
| 175–211 | [`вывод и ввод`](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L175) | Списки печатаются по полям, обязательные значения проверяются, пароль очищается из временного `char[]`. |

### Как читать и проверять эту карту

Номера строк позволяют открыть конкретное место реализации, а JavaDoc в исходниках описывает назначение класса, входные параметры, возвращаемое значение и важные ограничения публичных методов. После изменения исходников номера в этой карте нужно обновлять. Для локальной проверки выполните `./gradlew.bat javadoc test` из `backend` в PowerShell; HTML-документация появится в `*/build/docs/javadoc` каждого модуля.

## Архитектура по шагам

### Что является отдельным сервисом

Каждый `*-service` и `api-gateway` — отдельное Spring Boot приложение, которое собирается в собственный исполняемый JAR и запускается в отдельном Java-процессе. Процессы не делят память, Spring-контекст, JPA-сущности или транзакции. Общий модуль `security-common` — библиотека с кодом проверки токена; он включается в JAR зависимых приложений, но сам не слушает порт. Семь сервисов с данными подключаются каждый к своей базе PostgreSQL. Gateway базы не имеет.

В этом проекте слово «микросервис» означает самостоятельный процесс с конкретной ответственностью и собственным хранилищем. Например, `request-service` хранит ID услуги и её название на момент записи, но не получает доступ к таблице `repair_services` каталога. Чтобы узнать актуальную услугу до создания заявки, он отправляет HTTP-запрос в `catalog-service`. Это сохраняет границу владения данными: изменение схемы каталога не требует прямого SQL-доступа из сервиса заявок.

### Что создаёт Spring при запуске процесса

1. JVM вызывает `main` класса `*Application`, затем `SpringApplication.run`. Аннотация `@SpringBootApplication` включает автоконфигурацию и поиск компонентов в пакете приложения.
2. Spring читает `application.yml`, подставляет переменные окружения и создаёт зависимости. Например, `@Value("${techfix.customer-url}")` получает адрес клиентского сервиса, а контроллер получает репозиторий через конструктор.
3. Для сервиса с базой создаётся `DataSource`. Flyway применяет ещё не выполненные SQL-миграции. Затем Hibernate при `ddl-auto: validate` сверяет отображение JPA-сущностей со схемой. `open-in-view: false` не удерживает JPA-сессию до конца формирования HTTP-ответа.
4. Spring Data создаёт реализации интерфейсов `JpaRepository`. Методы вида `findByCustomerIdOrderByCreatedAtDesc` превращаются в запросы по названию метода. `@Entity` и `@Table` связывают Java-класс с таблицей, а `@Id` определяет ключ.
5. Spring MVC регистрирует контроллеры и их `@GetMapping`, `@PostMapping`, `@PatchMapping`, `@DeleteMapping`. Встроенный HTTP-сервер начинает слушать `server.port`.
6. `CommandLineRunner` добавляет демонстрационные данные после инициализации приложения. В `request-service` и `notification-service` аннотация `@EnableScheduling` включает методы `@Scheduled` для обработки отложенных событий.

`@Import(AccessControl.class)` в сервисах нужен потому, что `AccessControl` находится в пакете `ru.techfix.security`, за пределами обычного поиска компонентов `ru.techfix.request`, `ru.techfix.customer` и других пакетов приложений. Для HTTP-запроса Spring внедряет текущий servlet-контекст, а `AccessControl` извлекает из него Bearer-токен.

### Что происходит при входящем HTTP-запросе

1. Клиент отправляет запрос на порт 8079 либо напрямую на порт сервиса. Gateway выбирает адрес по первому сегменту пути после `/api/v1/`, переносит метод, тело, `Authorization` и `Content-Type`, а также сохраняет строку запроса.
2. Spring MVC выбирает метод контроллера. Jackson десериализует JSON в `record` входных данных. `@Valid` и ограничения полей отклоняют некорректное тело до выполнения бизнес-логики.
3. Метод контроллера проверяет права через `AccessControl`. Роль и ID владельца извлекаются из токена; сервисы используют один секрет для локальной проверки подписи. При внутреннем вызове отправитель выдаёт краткоживущий токен роли `SERVICE`.
4. Контроллер обращается к репозиторию и, где необходимо, к другим сервисам через `RestClient`. Если метод помечен `@Transactional`, связанные изменения **в одной базе** фиксируются или откатываются вместе.
5. Контроллер превращает JPA-сущность в выходной `record`. Spring сериализует его в JSON. `ResponseEntity` задаёт HTTP 201/204 и `Location`; `ResponseStatusException` задаёт 400/401/403/404/409/502/503 в соответствующих ветках.

### Почему здесь есть outbox

Создание заявки задействует две базы: расписание резервирует время, а сервис заявок сохраняет заявку. Одной общей транзакции PostgreSQL между двумя процессами здесь нет. После бронирования `request-service` сохраняет заявку и событие `NOTIFY` вместе в своей базе. Если сохранение падает внутри метода, он пытается компенсировать бронь командой `DELETE`. Фоновый `RequestOutboxDispatcher` затем читает события из `request_outbox`, доставляет уведомления и удаляет успешно обработанные записи. При временной ошибке событие остаётся и получает новое время попытки. Отмена заявки аналогично кладёт в outbox команду освобождения слота.

Доставка выполняется **как минимум один раз**: после успешного HTTP-вызова процесс может остановиться до удаления записи из outbox. Поэтому `notification-service` использует ID события как первичный ключ и возвращает уже существующее уведомление при повторе. Повторная команда освобождения брони в `schedule-service` также безопасна: отсутствие брони возвращает HTTP 204. Это не означает мгновенной согласованности: некоторое время после изменения статуса уведомление может ещё не появиться, а отменённый слот может оставаться занятым до успешной фоновой попытки.

### Почему в оплате есть блокировка

`payment-service` сначала проверяет через HTTP, что заявка завершена и принадлежит указанному клиенту, затем создаёт счёт с уникальным `request_id`. При `POST .../pay` транзакция читает счёт с `PESSIMISTIC_WRITE`: два одновременных запроса к одному счёту не должны параллельно вызвать провайдера. ID счёта передаётся провайдеру как `Idempotency-Key`, чтобы повтор после сетевой неопределённости можно было распознать на стороне провайдера. Локальный адаптер возвращает демонстрационную ссылку `local-...` и не списывает деньги.

## Конфигурация и Docker по шагам

### Gradle и сборка образа

[`settings.gradle`](settings.gradle) объявляет десять модулей: восемь серверных приложений, библиотеку безопасности и консоль. Корневой [`build.gradle`](build.gradle) задаёт Spring Boot 4.0.9, Java 17 для исходников и JUnit Platform для тестов. Семь модулей с базой получают Flyway и драйвер PostgreSQL; H2 находится в runtime-зависимостях для локального режима и тестов. `security-common` собирается как библиотека. Команда `./gradlew.bat test javadoc bootJar` выполняет тесты, создаёт HTML JavaDoc и JAR приложений, включая консоль.

[`Dockerfile`](Dockerfile) использует два этапа. На этапе `eclipse-temurin:21-jdk` копируются исходники, Gradle собирает исполняемые JAR и компилирует маленький [`Healthcheck`](docker/Healthcheck.java). На этапе `eclipse-temurin:21-jre` в образ переносятся только JAR и проверка здоровья. Переменная `SERVICE` выбирает нужный файл `${SERVICE}-0.1.0.jar` в общей для сервисов сборке образа. Все процессы используют один образ, но разные переменные окружения и базы.

[`compose.yaml`](compose.yaml) сначала запускает PostgreSQL 17. SQL-файл [`docker/postgres-init.sql`](docker/postgres-init.sql) создаёт семь баз внутри одного контейнера. Скрипт инициализации PostgreSQL исполняется только при первом создании пустого тома `postgres-data`; обычный `docker compose down` данные не удаляет. Общий шаблон `x-service` задаёт сборку образа, перезапуск и healthcheck. `request-service` ждёт здоровье клиента, каталога, расписания и уведомлений, `payment-service` ждёт заявки, а gateway ждёт все API. Это порядок старта контейнеров, а не гарантия, что все будущие межсервисные вызовы будут успешны: временные сетевые отказы всё равно обрабатываются кодом.

### Переменные окружения

| Переменная | Где используется | Значение и влияние |
| --- | --- | --- |
| `DB_PASSWORD` | Compose и семь DataSource | Пароль пользователя `techfix` в PostgreSQL. В чистом локальном H2-режиме пароль по умолчанию пустой. |
| `DB_URL`, `DB_USER` | Каждый сервис с данными | JDBC-адрес и логин конкретной базы. Compose задаёт `jdbc:postgresql://postgres:5432/techfix_<service>`. |
| `TECHFIX_TOKEN_SECRET` | Auth и сервисы с защищёнными маршрутами | Общий секрет HMAC длиной не менее 32 символов. Его значение должно совпадать во всех сервисах, выдающих или проверяющих токены. |
| `DEMO_PASSWORD`, `STAFF_PASSWORD` | `auth-service` | Пароли стартовых записей `demo` и `staff`; используются только при первом создании этих записей. |
| `CUSTOMER_SERVICE_URL`, `CATALOG_SERVICE_URL` | Заявки и gateway | Адреса проверки профиля, устройства, услуги и филиала либо маршрутизации. |
| `SCHEDULE_SERVICE_URL`, `NOTIFICATION_SERVICE_URL` | Заявки и gateway | Адреса бронирования и доставки событий. |
| `REQUEST_SERVICE_URL`, `AUTH_SERVICE_URL`, `PAYMENT_SERVICE_URL` | Платежи и/или gateway | Адреса зависимых API. |
| `SCHEDULE_ZONE` | Расписание | Часовой пояс слотов; по умолчанию `Europe/Moscow`. |
| `NOTIFICATION_WEBHOOK_URL`, `NOTIFICATION_WEBHOOK_KEY` | Уведомления | Внешняя доставка через `POST` с `X-Webhook-Key`. Пустой URL включает локальную отметку `DELIVERED` без внешнего вызова. |
| `PAYMENT_PROVIDER_URL`, `PAYMENT_PROVIDER_KEY` | Платежи | Внешний провайдер `POST` с `X-Api-Key` и `Idempotency-Key`. Пустой URL включает тестовую оплату. |
| `GATEWAY_ALLOWED_ORIGINS` | Gateway | Разрешённые браузерные источники CORS, по умолчанию `http://localhost:3000`. |
| `PORT` | Каждый контейнер | HTTP-порт процесса; Compose задаёт его отдельно для каждого сервиса. |

Файл [`.env.example`](.env.example) показывает требуемые имена без рабочих секретов. Скопируйте его в `.env` и замените значения перед запуском на новой машине. Compose подставляет значения из `.env` в окружение контейнеров; сам `.env` исключён из Git. `application.yml` определяет локальные значения по умолчанию, поэтому отдельный `bootRun` использует файловый H2 и адреса `localhost`. При запуске нескольких сервисов вне Compose им нужен одинаковый `TECHFIX_TOKEN_SECRET`.

### Команды для проверки окружения

```powershell
cd backend
docker compose config --quiet
docker compose up --build -d
docker compose ps
docker compose logs --tail=100 request-service
Invoke-RestMethod http://localhost:8079/actuator/health
docker compose down
```

`docker compose config --quiet` проверяет подстановку и синтаксис; `up` строит образ и запускает БД и сервисы; `ps` показывает состояние; `logs` помогает увидеть ошибки; `down` останавливает процессы, сохраняя том БД. Если меняется уже применённая SQL-миграция, Flyway обнаружит несовпадение контрольной суммы. Для существующей базы создавайте **новую** миграцию `V2__...sql`, `V3__...sql` и так далее, не переписывая применённую. Удаление тома уничтожит данные; это не обычный способ обновления схемы.

## Модель данных и миграции

### Базы и ответственность

| База PostgreSQL | Миграция | Таблицы и важные ограничения |
| --- | --- | --- |
| `techfix_auth` | [`auth/V1`](auth-service/src/main/resources/db/migration/V1__init.sql) | `accounts`: ID, уникальный телефон, PBKDF2-хеш, роль. |
| `techfix_customer` | [`customer/V1`](customer-service/src/main/resources/db/migration/V1__init.sql) | `customers`, `devices`; внешний ключ `devices.customer_id` и индекс по владельцу. |
| `techfix_catalog` | [`catalog/V1`](catalog-service/src/main/resources/db/migration/V1__init.sql) | `repair_services` и `branches`; справочные ID используются другими API, но межсервисных внешних ключей нет. |
| `techfix_request` | [`request/V1`](request-service/src/main/resources/db/migration/V1__init.sql), [`request/V2`](request-service/src/main/resources/db/migration/V2__outbox.sql), [`request/V3`](request-service/src/main/resources/db/migration/V3__separate_request_keys.sql) | `repair_requests` с внутренним `internal_id`, уникальным `public_id`, версией и индексом по клиенту/времени; `request_outbox` с индексом повтора. |
| `techfix_schedule` | [`schedule/V1`](schedule-service/src/main/resources/db/migration/V1__init.sql) | `masters`, `reservations`; уникальны филиал мастера и пара `branch_id, visit_at`; бронь ссылается на мастера. |
| `techfix_notification` | [`notification/V1`](notification-service/src/main/resources/db/migration/V1__init.sql), [`notification/V2`](notification-service/src/main/resources/db/migration/V2__separate_notification_keys.sql) | `notifications`; внутренний `internal_id`, уникальный публичный `event_id`, индексы истории клиента и очереди. |
| `techfix_payment` | [`payment/V1`](payment-service/src/main/resources/db/migration/V1__init.sql), [`payment/V2`](payment-service/src/main/resources/db/migration/V2__separate_invoice_keys.sql) | `invoices`; внутренний `internal_id`, уникальные `public_id` и `request_id`, суммы в копейках и версия записи. |

Схема каждой базы принадлежит одному приложению. Между `techfix_request` и `techfix_catalog` нет SQL-внешнего ключа: идентификаторы проверяются HTTP-вызовом в момент создания заявки. После создания сохраняются снимки `device_model`, `service_name` и `branch_name`, поэтому старые заявки сохраняют понятные названия после изменения справочника. Время визита и создания хранится как `TIMESTAMP WITH TIME ZONE`; клиент передаёт `visitAt` в ISO 8601 с UTC-смещением.

У трёх ранее существовавших H2-баз (`customer`, `catalog`, `requests`) включён `baseline-on-migrate`. Это позволяет Flyway принять уже созданную старую схему за исходную версию при первом подключении миграций. Для чистой PostgreSQL-базы миграции создают таблицы с нуля. Hibernate ничего не создаёт, потому что используется `ddl-auto: validate`.

### Как читать поля таблиц

`accounts.password_hash` хранит строку `Base64(salt):Base64(hash)`, а не пароль. `repair_requests.version` и `invoices.version` служат для контроля конкурентных изменений JPA. `request_outbox.attempts` и `notifications.attempts` считают неудачные попытки, а `next_attempt_at` определяет, когда запись снова попадёт в выборку фонового обработчика. `reservations.id` равен **публичному** ID заявки: это делает повторное бронирование с тем же ID распознаваемым. `invoices.request_id` уникален: один ремонт получает максимум один счёт. Поля `labor_cents`, `parts_cents` и `amount_cents` выражены в копейках и имеют тип `BIGINT`, чтобы не хранить денежные суммы в двоичной дроби.

## Сценарий работы с API

Ниже команды PowerShell выполняются после `docker compose up --build -d`. Пример использует демонстрационные ID, которые создаются при первом старте чистых баз. В уже изменённой базе проверьте актуальные ID через API. Укажите значения `DEMO_PASSWORD` и `STAFF_PASSWORD` из своей конфигурации; пароль сотрудника не печатайте в логах.

```powershell
$api = 'http://localhost:8079'
$demoPassword = '<значение DEMO_PASSWORD>'
$staffPassword = '<значение STAFF_PASSWORD>'

$customerLogin = Invoke-RestMethod -Method Post -Uri "$api/api/v1/auth/login" `
  -ContentType 'application/json' `
  -Body (@{ phone = '+7 (999) 000-00-00'; password = $demoPassword } | ConvertTo-Json)
$customerHeaders = @{ Authorization = "Bearer $($customerLogin.accessToken)" }

$staffLogin = Invoke-RestMethod -Method Post -Uri "$api/api/v1/auth/login" `
  -ContentType 'application/json' `
  -Body (@{ phone = 'staff'; password = $staffPassword } | ConvertTo-Json)
$staffHeaders = @{ Authorization = "Bearer $($staffLogin.accessToken)" }
```

Ответ входа содержит `customerId`, `role`, `accessToken` и `expiresIn: 3600`. Каждый защищённый запрос использует заголовок `Authorization: Bearer ...`. `auth-service` хранит соль и PBKDF2-хеш пароля, а остальные сервисы проверяют подпись токена локально, без запроса к базе учётных записей.

```powershell
$profile = Invoke-RestMethod -Headers $customerHeaders -Uri "$api/api/v1/customers/demo"
$devices = Invoke-RestMethod -Headers $customerHeaders -Uri "$api/api/v1/customers/demo/devices"
$services = Invoke-RestMethod -Uri "$api/api/v1/services"
$branches = Invoke-RestMethod -Uri "$api/api/v1/branches"

$date = (Get-Date).AddDays(1).ToString('yyyy-MM-dd')
$slots = Invoke-RestMethod -Uri "$api/api/v1/schedule/slots?branchId=lenina&date=$date"
$slot = $slots | Where-Object available | Select-Object -First 1
$slot
```

Справочники открыты без токена; профиль и устройства доступны владельцу, сотруднику и служебному вызову. Слоты строятся на семь дней вперёд в `SCHEDULE_ZONE`. Если `$slot` пуст, выберите другую дату или филиал. Проверка уникальности в БД защищает бронирование даже при одновременных запросах.

```powershell
$requestBody = @{
  customerId = 'demo'
  deviceId = 'mac'
  serviceId = 'diag'
  branchId = 'lenina'
  visitAt = $slot.visitAt
  note = 'Проверить устройство перед ремонтом'
} | ConvertTo-Json
$request = Invoke-RestMethod -Method Post -Uri "$api/api/v1/requests" `
  -Headers $customerHeaders -ContentType 'application/json' -Body $requestBody
$request.id
```

При создании сервис заявок последовательно проверяет клиента и устройство в `customer-service`, услугу и филиал в `catalog-service`, а затем резервирует время в `schedule-service`. В ответе находятся ID, снимки модели и названий, `visitAt`, статус `CONFIRMED`, `createdAt` и `closedAt: null`. HTTP-ответ имеет код 201 и `Location: /api/v1/requests/<id>`. Фоновая обработка позже создаёт уведомление `CONFIRMED`.

```powershell
$requests = Invoke-RestMethod -Headers $customerHeaders -Uri "$api/api/v1/requests?customerId=demo"
$activeBeforeWork = Invoke-WebRequest -Headers $customerHeaders `
  -Uri "$api/api/v1/requests/active?customerId=demo" -SkipHttpErrorCheck

$inProgress = Invoke-RestMethod -Method Patch `
  -Uri "$api/api/v1/requests/$($request.id)/status" -Headers $staffHeaders `
  -ContentType 'application/json' -Body '{"status":"IN_PROGRESS"}'
$activeDuringWork = Invoke-RestMethod -Headers $customerHeaders `
  -Uri "$api/api/v1/requests/active?customerId=demo"
$done = Invoke-RestMethod -Method Patch `
  -Uri "$api/api/v1/requests/$($request.id)/status" -Headers $staffHeaders `
  -ContentType 'application/json' -Body '{"status":"DONE"}'
```

До перехода в `IN_PROGRESS` маршрут `/active` возвращает HTTP 204. Статус меняет только `STAFF`; допустимы `CONFIRMED → IN_PROGRESS → DONE` и `CONFIRMED → CANCELLED`. При завершении или отмене проставляется `closedAt`. Повторный или обратный переход отклоняется HTTP 409. Уведомления после смены статуса также обрабатываются асинхронно.

```powershell
$invoiceBody = @{
  requestId = $request.id
  customerId = 'demo'
  laborCents = 400000
  partsCents = 20000
} | ConvertTo-Json
$invoice = Invoke-RestMethod -Method Post -Uri "$api/api/v1/payments/invoices" `
  -Headers $staffHeaders -ContentType 'application/json' -Body $invoiceBody
$paid = Invoke-RestMethod -Method Post `
  -Uri "$api/api/v1/payments/invoices/$($invoice.id)/pay" -Headers $customerHeaders
$notifications = Invoke-RestMethod -Headers $customerHeaders `
  -Uri "$api/api/v1/notifications?customerId=demo"
```

Счёт создаётся только для `DONE` и только сотрудником. `amountCents` равен `laborCents + partsCents`, в примере `420000` копеек. При пустом `PAYMENT_PROVIDER_URL` результат оплаты локальный и содержит `providerReference: local-<invoiceId>`; настоящего списания нет. Если URL настроен, адаптер отправляет провайдеру сумму, валюту `RUB`, ключ API и ID счёта как ключ идемпотентности. Повторный `pay` для оплаченного счёта возвращает сохранённый результат.

## Обработка ошибок и границы реализации

| Код | Типичный источник | Что проверять |
| ---: | --- | --- |
| 400 | `@Valid`, неизвестный ID в ссылках заявки, неподходящее время или переполнение суммы | JSON, обязательные поля, ID справочников, `visitAt`, сумму в копейках. |
| 401 | Отсутствующий, испорченный или просроченный Bearer-токен | Заголовок `Authorization`, срок действия и общий секрет сервисов. |
| 403 | Валидный токен с недостаточной ролью или несовпадающим владельцем | Роль `CUSTOMER`/`STAFF`/`SERVICE` и `customerId`. |
| 404 | Неизвестный ID при прямом чтении или неизвестный маршрут gateway | Путь и существование объекта. |
| 409 | Повторный профиль/счёт, занятый слот, неверный переход статуса или конкурентное изменение | Текущий статус и ограничения уникальности БД. |
| 502 | Ошибка ответа платёжного провайдера или чтения заявки перед выставлением счёта | URL провайдера, его ответ и доступность `request-service`. |
| 503 | Недоступный соседний сервис, gateway или отсутствующий ключ внешнего провайдера | Healthcheck, сетевые адреса и переменные окружения. |

Gateway пересылает статус и тело ответа зависимого сервиса. Прямой порт и путь через gateway ведут к одной бизнес-логике. Межсервисные вызовы имеют короткие сетевые таймауты. Отложенная доставка уведомлений и освобождение слота после отмены требуют времени; проверяйте `request_outbox` и `notifications`, если событие не появилось сразу. Стартовые данные нужны для демонстрации; пользовательский вход в Android UI, реальное списание без настроенного провайдера, HTTPS-терминация и полноценное централизованное наблюдение за распределёнными запросами в этом репозитории не реализованы.

<!-- BEGIN GENERATED LINE ATLAS -->
## Построчный атлас файлов

Каждая **непустая физическая строка** исходников, тестов, миграций и конфигурации перечислена ниже отдельно с номером, точной записью и пояснением. Пустые строки лишь разделяют блоки и не меняют поведение. Таблицы свёрнуты по файлам, чтобы сначала можно было прочитать архитектуру и сценарии выше. Для понимания нескольких строк, составляющих одно выражение, читайте соседние строки вместе с подробной картой методов в предыдущем разделе.

Атлас генерируется командой `python tools/generate_line_guide.py` из каталога `backend`; после изменения исходников её нужно повторить, чтобы номера и текст оставались точными.

<details><summary><code>settings.gradle</code> — 5 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](settings.gradle#L1) | <code>pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }</code> | Подключает или настраивает Gradle-плагин модуля. |
| [L2](settings.gradle#L2) | <code>dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { mavenCentral() } }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L3](settings.gradle#L3) | <code>rootProject.name = &#x27;techfix-backend&#x27;</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L4](settings.gradle#L4) | <code>include &#x27;security-common&#x27;, &#x27;auth-service&#x27;, &#x27;customer-service&#x27;, &#x27;catalog-service&#x27;,</code> | Добавляет названный модуль в многомодульную сборку. |
| [L5](settings.gradle#L5) | <code>        &#x27;request-service&#x27;, &#x27;schedule-service&#x27;, &#x27;notification-service&#x27;, &#x27;payment-service&#x27;, &#x27;api-gateway&#x27;, &#x27;admin-cli&#x27;</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>build.gradle</code> — 30 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](build.gradle#L1) | <code>plugins { id &#x27;org.springframework.boot&#x27; version &#x27;4.0.9&#x27; apply false }</code> | Подключает или настраивает Gradle-плагин модуля. |
| [L3](build.gradle#L3) | <code>subprojects {</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L4](build.gradle#L4) | <code>    apply plugin: &#x27;java&#x27;</code> | Подключает или настраивает Gradle-плагин модуля. |
| [L5](build.gradle#L5) | <code>    if (project.name != &#x27;security-common&#x27;) apply plugin: &#x27;org.springframework.boot&#x27;</code> | Подключает или настраивает Gradle-плагин модуля. |
| [L7](build.gradle#L7) | <code>    group = &#x27;ru.techfix&#x27;</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L8](build.gradle#L8) | <code>    version = &#x27;0.1.0&#x27;</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L10](build.gradle#L10) | <code>    tasks.withType(JavaCompile).configureEach { options.release = 17 }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L12](build.gradle#L12) | <code>    dependencies {</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L13](build.gradle#L13) | <code>        implementation platform(&#x27;org.springframework.boot:spring-boot-dependencies:4.0.9&#x27;)</code> | Подключает `org.springframework.boot:spring-boot-dependencies:4.0.9` для соответствующего этапа сборки. |
| [L14](build.gradle#L14) | <code>        implementation &#x27;org.springframework.boot:spring-boot-starter-webmvc&#x27;</code> | Подключает `org.springframework.boot:spring-boot-starter-webmvc` для соответствующего этапа сборки. |
| [L15](build.gradle#L15) | <code>        implementation &#x27;org.springframework.boot:spring-boot-starter-data-jpa&#x27;</code> | Подключает `org.springframework.boot:spring-boot-starter-data-jpa` для соответствующего этапа сборки. |
| [L16](build.gradle#L16) | <code>        implementation &#x27;org.springframework.boot:spring-boot-starter-validation&#x27;</code> | Подключает `org.springframework.boot:spring-boot-starter-validation` для соответствующего этапа сборки. |
| [L17](build.gradle#L17) | <code>        implementation &#x27;org.springframework.boot:spring-boot-starter-actuator&#x27;</code> | Подключает `org.springframework.boot:spring-boot-starter-actuator` для соответствующего этапа сборки. |
| [L18](build.gradle#L18) | <code>        runtimeOnly &#x27;com.h2database:h2&#x27;</code> | Подключает `com.h2database:h2` для соответствующего этапа сборки. |
| [L20](build.gradle#L20) | <code>        testImplementation platform(&#x27;org.springframework.boot:spring-boot-dependencies:4.0.9&#x27;)</code> | Подключает `org.springframework.boot:spring-boot-dependencies:4.0.9` для соответствующего этапа сборки. |
| [L21](build.gradle#L21) | <code>        testImplementation &#x27;org.springframework.boot:spring-boot-starter-test&#x27;</code> | Подключает `org.springframework.boot:spring-boot-starter-test` для соответствующего этапа сборки. |
| [L22](build.gradle#L22) | <code>        testRuntimeOnly &#x27;org.junit.platform:junit-platform-launcher&#x27;</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L23](build.gradle#L23) | <code>    }</code> | Закрывает блок конфигурации Gradle. |
| [L25](build.gradle#L25) | <code>    tasks.withType(Test).configureEach { useJUnitPlatform() }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L26](build.gradle#L26) | <code>}</code> | Закрывает блок конфигурации Gradle. |
| [L28](build.gradle#L28) | <code>configure(subprojects.findAll { it.name in [&#x27;auth-service&#x27;, &#x27;customer-service&#x27;,</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L29](build.gradle#L29) | <code>        &#x27;catalog-service&#x27;, &#x27;request-service&#x27;, &#x27;schedule-service&#x27;,</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L30](build.gradle#L30) | <code>        &#x27;notification-service&#x27;, &#x27;payment-service&#x27;] }) {</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L31](build.gradle#L31) | <code>    dependencies {</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L32](build.gradle#L32) | <code>        implementation &#x27;org.springframework.boot:spring-boot-starter-flyway&#x27;</code> | Подключает `org.springframework.boot:spring-boot-starter-flyway` для соответствующего этапа сборки. |
| [L33](build.gradle#L33) | <code>        implementation &#x27;org.flywaydb:flyway-core&#x27;</code> | Подключает `org.flywaydb:flyway-core` для соответствующего этапа сборки. |
| [L34](build.gradle#L34) | <code>        implementation &#x27;org.flywaydb:flyway-database-postgresql&#x27;</code> | Подключает `org.flywaydb:flyway-database-postgresql` для соответствующего этапа сборки. |
| [L35](build.gradle#L35) | <code>        runtimeOnly &#x27;org.postgresql:postgresql&#x27;</code> | Подключает `org.postgresql:postgresql` для соответствующего этапа сборки. |
| [L36](build.gradle#L36) | <code>    }</code> | Закрывает блок конфигурации Gradle. |
| [L37](build.gradle#L37) | <code>}</code> | Закрывает блок конфигурации Gradle. |

</details>

<details><summary><code>Dockerfile</code> — 10 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](Dockerfile#L1) | <code>FROM eclipse-temurin:21-jdk AS build</code> | Выбирает базовый образ или этап многослойной сборки. |
| [L2](Dockerfile#L2) | <code>WORKDIR /src</code> | Задаёт рабочий каталог для следующих команд контейнера. |
| [L3](Dockerfile#L3) | <code>COPY . .</code> | Копирует файлы в текущий этап образа. |
| [L4](Dockerfile#L4) | <code>RUN chmod +x gradlew &amp;&amp; ./gradlew bootJar --no-daemon</code> | Выполняет команду сборки и сохраняет результат в образе. |
| [L5](Dockerfile#L5) | <code>RUN mkdir /jars &amp;&amp; find . -path &#x27;*/build/libs/*-0.1.0.jar&#x27; -exec cp {} /jars/ \; \</code> | Выполняет команду сборки и сохраняет результат в образе. |
| [L6](Dockerfile#L6) | <code>    &amp;&amp; javac -d /jars docker/Healthcheck.java</code> | Продолжает команду сборки предыдущей строки. |
| [L8](Dockerfile#L8) | <code>FROM eclipse-temurin:21-jre</code> | Выбирает базовый образ или этап многослойной сборки. |
| [L9](Dockerfile#L9) | <code>WORKDIR /app</code> | Задаёт рабочий каталог для следующих команд контейнера. |
| [L10](Dockerfile#L10) | <code>COPY --from=build /jars/ /app/</code> | Копирует файлы в текущий этап образа. |
| [L11](Dockerfile#L11) | <code>ENTRYPOINT [&quot;sh&quot;, &quot;-c&quot;, &quot;exec java -jar /app/${SERVICE}-0.1.0.jar&quot;]</code> | Задаёт команду запуска процесса внутри контейнера. |

</details>

<details><summary><code>compose.yaml</code> — 153 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](compose.yaml#L1) | <code>x-service: &amp;service</code> | Задаёт значение параметра «x-service» для контейнера или Spring. |
| [L2](compose.yaml#L2) | <code>  build: .</code> | Задаёт значение параметра «build» для контейнера или Spring. |
| [L3](compose.yaml#L3) | <code>  image: techfix/backend:local</code> | Задаёт значение параметра «image» для контейнера или Spring. |
| [L4](compose.yaml#L4) | <code>  restart: unless-stopped</code> | Задаёт значение параметра «restart» для контейнера или Spring. |
| [L5](compose.yaml#L5) | <code>  depends_on:</code> | Открывает вложенную группу настройки «depends_on». |
| [L6](compose.yaml#L6) | <code>    postgres:</code> | Открывает вложенную группу настройки «postgres». |
| [L7](compose.yaml#L7) | <code>      condition: service_healthy</code> | Задаёт значение параметра «condition» для контейнера или Spring. |
| [L8](compose.yaml#L8) | <code>  healthcheck:</code> | Открывает вложенную группу настройки «healthcheck». |
| [L9](compose.yaml#L9) | <code>    test: [&quot;CMD-SHELL&quot;, &quot;java -cp /app Healthcheck http://localhost:$${PORT}/actuator/health&quot;]</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](compose.yaml#L10) | <code>    interval: 10s</code> | Задаёт значение параметра «interval» для контейнера или Spring. |
| [L11](compose.yaml#L11) | <code>    timeout: 5s</code> | Задаёт значение параметра «timeout» для контейнера или Spring. |
| [L12](compose.yaml#L12) | <code>    start_period: 60s</code> | Задаёт значение параметра «start_period» для контейнера или Spring. |
| [L13](compose.yaml#L13) | <code>    retries: 12</code> | Задаёт значение параметра «retries» для контейнера или Spring. |
| [L15](compose.yaml#L15) | <code>services:</code> | Открывает вложенную группу настройки «services». |
| [L16](compose.yaml#L16) | <code>  postgres:</code> | Открывает вложенную группу настройки «postgres». |
| [L17](compose.yaml#L17) | <code>    image: postgres:17</code> | Задаёт значение параметра «image» для контейнера или Spring. |
| [L18](compose.yaml#L18) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L19](compose.yaml#L19) | <code>      POSTGRES_USER: techfix</code> | Задаёт значение параметра «POSTGRES_USER» для контейнера или Spring. |
| [L20](compose.yaml#L20) | <code>      POSTGRES_PASSWORD: ${DB_PASSWORD:?Set DB_PASSWORD in .env}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L21](compose.yaml#L21) | <code>      POSTGRES_DB: postgres</code> | Задаёт значение параметра «POSTGRES_DB» для контейнера или Spring. |
| [L22](compose.yaml#L22) | <code>    volumes:</code> | Открывает вложенную группу настройки «volumes». |
| [L23](compose.yaml#L23) | <code>      - postgres-data:/var/lib/postgresql/data</code> | Элемент YAML-списка или команда healthcheck. |
| [L24](compose.yaml#L24) | <code>      - ./docker/postgres-init.sql:/docker-entrypoint-initdb.d/01-databases.sql:ro</code> | Элемент YAML-списка или команда healthcheck. |
| [L25](compose.yaml#L25) | <code>    healthcheck:</code> | Открывает вложенную группу настройки «healthcheck». |
| [L26](compose.yaml#L26) | <code>      test: [&quot;CMD-SHELL&quot;, &quot;pg_isready -h 127.0.0.1 -U techfix -d postgres&quot;]</code> | Задаёт значение параметра «test» для контейнера или Spring. |
| [L27](compose.yaml#L27) | <code>      interval: 5s</code> | Задаёт значение параметра «interval» для контейнера или Spring. |
| [L28](compose.yaml#L28) | <code>      retries: 20</code> | Задаёт значение параметра «retries» для контейнера или Spring. |
| [L30](compose.yaml#L30) | <code>  auth-service:</code> | Открывает вложенную группу настройки «auth-service». |
| [L31](compose.yaml#L31) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L32](compose.yaml#L32) | <code>    ports: [&quot;8080:8080&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L33](compose.yaml#L33) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L34](compose.yaml#L34) | <code>      SERVICE: auth-service</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L35](compose.yaml#L35) | <code>      PORT: &quot;8080&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L36](compose.yaml#L36) | <code>      DB_URL: jdbc:postgresql://postgres:5432/techfix_auth</code> | Задаёт значение параметра «DB_URL» для контейнера или Spring. |
| [L37](compose.yaml#L37) | <code>      DB_USER: techfix</code> | Задаёт значение параметра «DB_USER» для контейнера или Spring. |
| [L38](compose.yaml#L38) | <code>      DB_PASSWORD: ${DB_PASSWORD}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L39](compose.yaml#L39) | <code>      TECHFIX_TOKEN_SECRET: ${TECHFIX_TOKEN_SECRET:?Set TECHFIX_TOKEN_SECRET in .env}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L40](compose.yaml#L40) | <code>      DEMO_PASSWORD: ${DEMO_PASSWORD:?Set DEMO_PASSWORD in .env}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L41](compose.yaml#L41) | <code>      STAFF_PASSWORD: ${STAFF_PASSWORD:?Set STAFF_PASSWORD in .env}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L43](compose.yaml#L43) | <code>  customer-service:</code> | Открывает вложенную группу настройки «customer-service». |
| [L44](compose.yaml#L44) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L45](compose.yaml#L45) | <code>    ports: [&quot;8081:8081&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L46](compose.yaml#L46) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L47](compose.yaml#L47) | <code>      SERVICE: customer-service</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L48](compose.yaml#L48) | <code>      PORT: &quot;8081&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L49](compose.yaml#L49) | <code>      DB_URL: jdbc:postgresql://postgres:5432/techfix_customer</code> | Задаёт значение параметра «DB_URL» для контейнера или Spring. |
| [L50](compose.yaml#L50) | <code>      DB_USER: techfix</code> | Задаёт значение параметра «DB_USER» для контейнера или Spring. |
| [L51](compose.yaml#L51) | <code>      DB_PASSWORD: ${DB_PASSWORD}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L52](compose.yaml#L52) | <code>      TECHFIX_TOKEN_SECRET: ${TECHFIX_TOKEN_SECRET}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L54](compose.yaml#L54) | <code>  catalog-service:</code> | Открывает вложенную группу настройки «catalog-service». |
| [L55](compose.yaml#L55) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L56](compose.yaml#L56) | <code>    ports: [&quot;8082:8082&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L57](compose.yaml#L57) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L58](compose.yaml#L58) | <code>      SERVICE: catalog-service</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L59](compose.yaml#L59) | <code>      PORT: &quot;8082&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L60](compose.yaml#L60) | <code>      DB_URL: jdbc:postgresql://postgres:5432/techfix_catalog</code> | Задаёт значение параметра «DB_URL» для контейнера или Spring. |
| [L61](compose.yaml#L61) | <code>      DB_USER: techfix</code> | Задаёт значение параметра «DB_USER» для контейнера или Spring. |
| [L62](compose.yaml#L62) | <code>      DB_PASSWORD: ${DB_PASSWORD}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L64](compose.yaml#L64) | <code>  schedule-service:</code> | Открывает вложенную группу настройки «schedule-service». |
| [L65](compose.yaml#L65) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L66](compose.yaml#L66) | <code>    ports: [&quot;8084:8084&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L67](compose.yaml#L67) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L68](compose.yaml#L68) | <code>      SERVICE: schedule-service</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L69](compose.yaml#L69) | <code>      PORT: &quot;8084&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L70](compose.yaml#L70) | <code>      DB_URL: jdbc:postgresql://postgres:5432/techfix_schedule</code> | Задаёт значение параметра «DB_URL» для контейнера или Spring. |
| [L71](compose.yaml#L71) | <code>      DB_USER: techfix</code> | Задаёт значение параметра «DB_USER» для контейнера или Spring. |
| [L72](compose.yaml#L72) | <code>      DB_PASSWORD: ${DB_PASSWORD}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L73](compose.yaml#L73) | <code>      TECHFIX_TOKEN_SECRET: ${TECHFIX_TOKEN_SECRET}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L75](compose.yaml#L75) | <code>  notification-service:</code> | Открывает вложенную группу настройки «notification-service». |
| [L76](compose.yaml#L76) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L77](compose.yaml#L77) | <code>    ports: [&quot;8085:8085&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L78](compose.yaml#L78) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L79](compose.yaml#L79) | <code>      SERVICE: notification-service</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L80](compose.yaml#L80) | <code>      PORT: &quot;8085&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L81](compose.yaml#L81) | <code>      DB_URL: jdbc:postgresql://postgres:5432/techfix_notification</code> | Задаёт значение параметра «DB_URL» для контейнера или Spring. |
| [L82](compose.yaml#L82) | <code>      DB_USER: techfix</code> | Задаёт значение параметра «DB_USER» для контейнера или Spring. |
| [L83](compose.yaml#L83) | <code>      DB_PASSWORD: ${DB_PASSWORD}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L84](compose.yaml#L84) | <code>      TECHFIX_TOKEN_SECRET: ${TECHFIX_TOKEN_SECRET}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L85](compose.yaml#L85) | <code>      NOTIFICATION_WEBHOOK_URL: ${NOTIFICATION_WEBHOOK_URL:-}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L86](compose.yaml#L86) | <code>      NOTIFICATION_WEBHOOK_KEY: ${NOTIFICATION_WEBHOOK_KEY:-}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L88](compose.yaml#L88) | <code>  request-service:</code> | Открывает вложенную группу настройки «request-service». |
| [L89](compose.yaml#L89) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L90](compose.yaml#L90) | <code>    depends_on:</code> | Открывает вложенную группу настройки «depends_on». |
| [L91](compose.yaml#L91) | <code>      postgres: {condition: service_healthy}</code> | Задаёт значение параметра «postgres» для контейнера или Spring. |
| [L92](compose.yaml#L92) | <code>      customer-service: {condition: service_healthy}</code> | Задаёт значение параметра «customer-service» для контейнера или Spring. |
| [L93](compose.yaml#L93) | <code>      catalog-service: {condition: service_healthy}</code> | Задаёт значение параметра «catalog-service» для контейнера или Spring. |
| [L94](compose.yaml#L94) | <code>      schedule-service: {condition: service_healthy}</code> | Задаёт значение параметра «schedule-service» для контейнера или Spring. |
| [L95](compose.yaml#L95) | <code>      notification-service: {condition: service_healthy}</code> | Задаёт значение параметра «notification-service» для контейнера или Spring. |
| [L96](compose.yaml#L96) | <code>    ports: [&quot;8083:8083&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L97](compose.yaml#L97) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L98](compose.yaml#L98) | <code>      SERVICE: request-service</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L99](compose.yaml#L99) | <code>      PORT: &quot;8083&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L100](compose.yaml#L100) | <code>      DB_URL: jdbc:postgresql://postgres:5432/techfix_request</code> | Задаёт значение параметра «DB_URL» для контейнера или Spring. |
| [L101](compose.yaml#L101) | <code>      DB_USER: techfix</code> | Задаёт значение параметра «DB_USER» для контейнера или Spring. |
| [L102](compose.yaml#L102) | <code>      DB_PASSWORD: ${DB_PASSWORD}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L103](compose.yaml#L103) | <code>      TECHFIX_TOKEN_SECRET: ${TECHFIX_TOKEN_SECRET}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L104](compose.yaml#L104) | <code>      CUSTOMER_SERVICE_URL: http://customer-service:8081</code> | Задаёт значение параметра «CUSTOMER_SERVICE_URL» для контейнера или Spring. |
| [L105](compose.yaml#L105) | <code>      CATALOG_SERVICE_URL: http://catalog-service:8082</code> | Задаёт значение параметра «CATALOG_SERVICE_URL» для контейнера или Spring. |
| [L106](compose.yaml#L106) | <code>      SCHEDULE_SERVICE_URL: http://schedule-service:8084</code> | Задаёт значение параметра «SCHEDULE_SERVICE_URL» для контейнера или Spring. |
| [L107](compose.yaml#L107) | <code>      NOTIFICATION_SERVICE_URL: http://notification-service:8085</code> | Задаёт значение параметра «NOTIFICATION_SERVICE_URL» для контейнера или Spring. |
| [L109](compose.yaml#L109) | <code>  payment-service:</code> | Открывает вложенную группу настройки «payment-service». |
| [L110](compose.yaml#L110) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L111](compose.yaml#L111) | <code>    depends_on:</code> | Открывает вложенную группу настройки «depends_on». |
| [L112](compose.yaml#L112) | <code>      postgres: {condition: service_healthy}</code> | Задаёт значение параметра «postgres» для контейнера или Spring. |
| [L113](compose.yaml#L113) | <code>      request-service: {condition: service_healthy}</code> | Задаёт значение параметра «request-service» для контейнера или Spring. |
| [L114](compose.yaml#L114) | <code>    ports: [&quot;8086:8086&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L115](compose.yaml#L115) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L116](compose.yaml#L116) | <code>      SERVICE: payment-service</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L117](compose.yaml#L117) | <code>      PORT: &quot;8086&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L118](compose.yaml#L118) | <code>      DB_URL: jdbc:postgresql://postgres:5432/techfix_payment</code> | Задаёт значение параметра «DB_URL» для контейнера или Spring. |
| [L119](compose.yaml#L119) | <code>      DB_USER: techfix</code> | Задаёт значение параметра «DB_USER» для контейнера или Spring. |
| [L120](compose.yaml#L120) | <code>      DB_PASSWORD: ${DB_PASSWORD}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L121](compose.yaml#L121) | <code>      TECHFIX_TOKEN_SECRET: ${TECHFIX_TOKEN_SECRET}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L122](compose.yaml#L122) | <code>      REQUEST_SERVICE_URL: http://request-service:8083</code> | Задаёт значение параметра «REQUEST_SERVICE_URL» для контейнера или Spring. |
| [L123](compose.yaml#L123) | <code>      PAYMENT_PROVIDER_URL: ${PAYMENT_PROVIDER_URL:-}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L124](compose.yaml#L124) | <code>      PAYMENT_PROVIDER_KEY: ${PAYMENT_PROVIDER_KEY:-}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L126](compose.yaml#L126) | <code>  api-gateway:</code> | Открывает вложенную группу настройки «api-gateway». |
| [L127](compose.yaml#L127) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L128](compose.yaml#L128) | <code>    depends_on:</code> | Открывает вложенную группу настройки «depends_on». |
| [L129](compose.yaml#L129) | <code>      auth-service: {condition: service_healthy}</code> | Задаёт значение параметра «auth-service» для контейнера или Spring. |
| [L130](compose.yaml#L130) | <code>      customer-service: {condition: service_healthy}</code> | Задаёт значение параметра «customer-service» для контейнера или Spring. |
| [L131](compose.yaml#L131) | <code>      catalog-service: {condition: service_healthy}</code> | Задаёт значение параметра «catalog-service» для контейнера или Spring. |
| [L132](compose.yaml#L132) | <code>      request-service: {condition: service_healthy}</code> | Задаёт значение параметра «request-service» для контейнера или Spring. |
| [L133](compose.yaml#L133) | <code>      schedule-service: {condition: service_healthy}</code> | Задаёт значение параметра «schedule-service» для контейнера или Spring. |
| [L134](compose.yaml#L134) | <code>      notification-service: {condition: service_healthy}</code> | Задаёт значение параметра «notification-service» для контейнера или Spring. |
| [L135](compose.yaml#L135) | <code>      payment-service: {condition: service_healthy}</code> | Задаёт значение параметра «payment-service» для контейнера или Spring. |
| [L136](compose.yaml#L136) | <code>    ports: [&quot;8079:8079&quot;]</code> | Задаёт значение параметра «ports» для контейнера или Spring. |
| [L137](compose.yaml#L137) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L138](compose.yaml#L138) | <code>      SERVICE: api-gateway</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L139](compose.yaml#L139) | <code>      PORT: &quot;8079&quot;</code> | Задаёт значение параметра «PORT» для контейнера или Spring. |
| [L140](compose.yaml#L140) | <code>      AUTH_SERVICE_URL: http://auth-service:8080</code> | Задаёт значение параметра «AUTH_SERVICE_URL» для контейнера или Spring. |
| [L141](compose.yaml#L141) | <code>      CUSTOMER_SERVICE_URL: http://customer-service:8081</code> | Задаёт значение параметра «CUSTOMER_SERVICE_URL» для контейнера или Spring. |
| [L142](compose.yaml#L142) | <code>      CATALOG_SERVICE_URL: http://catalog-service:8082</code> | Задаёт значение параметра «CATALOG_SERVICE_URL» для контейнера или Spring. |
| [L143](compose.yaml#L143) | <code>      REQUEST_SERVICE_URL: http://request-service:8083</code> | Задаёт значение параметра «REQUEST_SERVICE_URL» для контейнера или Spring. |
| [L144](compose.yaml#L144) | <code>      SCHEDULE_SERVICE_URL: http://schedule-service:8084</code> | Задаёт значение параметра «SCHEDULE_SERVICE_URL» для контейнера или Spring. |
| [L145](compose.yaml#L145) | <code>      NOTIFICATION_SERVICE_URL: http://notification-service:8085</code> | Задаёт значение параметра «NOTIFICATION_SERVICE_URL» для контейнера или Spring. |
| [L146](compose.yaml#L146) | <code>      PAYMENT_SERVICE_URL: http://payment-service:8086</code> | Задаёт значение параметра «PAYMENT_SERVICE_URL» для контейнера или Spring. |
| [L147](compose.yaml#L147) | <code>      GATEWAY_ALLOWED_ORIGINS: ${GATEWAY_ALLOWED_ORIGINS:-http://localhost:3000}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L149](compose.yaml#L149) | <code>  admin-cli:</code> | Открывает вложенную группу настройки «admin-cli». |
| [L150](compose.yaml#L150) | <code>    &lt;&lt;: *service</code> | Задаёт значение параметра «<<» для контейнера или Spring. |
| [L151](compose.yaml#L151) | <code>    profiles: [admin]</code> | Задаёт значение параметра «profiles» для контейнера или Spring. |
| [L152](compose.yaml#L152) | <code>    restart: &quot;no&quot;</code> | Задаёт значение параметра «restart» для контейнера или Spring. |
| [L153](compose.yaml#L153) | <code>    stdin_open: true</code> | Задаёт значение параметра «stdin_open» для контейнера или Spring. |
| [L154](compose.yaml#L154) | <code>    tty: true</code> | Задаёт значение параметра «tty» для контейнера или Spring. |
| [L155](compose.yaml#L155) | <code>    depends_on:</code> | Открывает вложенную группу настройки «depends_on». |
| [L156](compose.yaml#L156) | <code>      api-gateway: {condition: service_healthy}</code> | Задаёт значение параметра «api-gateway» для контейнера или Spring. |
| [L157](compose.yaml#L157) | <code>    healthcheck:</code> | Открывает вложенную группу настройки «healthcheck». |
| [L158](compose.yaml#L158) | <code>      disable: true</code> | Задаёт значение параметра «disable» для контейнера или Spring. |
| [L159](compose.yaml#L159) | <code>    environment:</code> | Открывает вложенную группу настройки «environment». |
| [L160](compose.yaml#L160) | <code>      SERVICE: admin-cli</code> | Задаёт значение параметра «SERVICE» для контейнера или Spring. |
| [L161](compose.yaml#L161) | <code>      TECHFIX_API_URL: http://api-gateway:8079</code> | Задаёт значение параметра «TECHFIX_API_URL» для контейнера или Spring. |
| [L163](compose.yaml#L163) | <code>volumes:</code> | Открывает вложенную группу настройки «volumes». |
| [L164](compose.yaml#L164) | <code>  postgres-data:</code> | Открывает вложенную группу настройки «postgres-data». |

</details>

<details><summary><code>.env.example</code> — 9 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](.env.example#L1) | <code>DB_PASSWORD=replace-with-local-password</code> | Показывает имя переменной окружения и пример локального значения. |
| [L2](.env.example#L2) | <code>TECHFIX_TOKEN_SECRET=replace-with-at-least-32-random-characters</code> | Показывает имя переменной окружения и пример локального значения. |
| [L3](.env.example#L3) | <code>DEMO_PASSWORD=demo-password</code> | Показывает имя переменной окружения и пример локального значения. |
| [L4](.env.example#L4) | <code>STAFF_PASSWORD=replace-with-staff-password</code> | Показывает имя переменной окружения и пример локального значения. |
| [L5](.env.example#L5) | <code>GATEWAY_ALLOWED_ORIGINS=http://localhost:3000</code> | Показывает имя переменной окружения и пример локального значения. |
| [L6](.env.example#L6) | <code>NOTIFICATION_WEBHOOK_URL=</code> | Показывает имя переменной окружения и пример локального значения. |
| [L7](.env.example#L7) | <code>NOTIFICATION_WEBHOOK_KEY=</code> | Показывает имя переменной окружения и пример локального значения. |
| [L8](.env.example#L8) | <code>PAYMENT_PROVIDER_URL=</code> | Показывает имя переменной окружения и пример локального значения. |
| [L9](.env.example#L9) | <code>PAYMENT_PROVIDER_KEY=</code> | Показывает имя переменной окружения и пример локального значения. |

</details>

<details><summary><code>docker/postgres-init.sql</code> — 7 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](docker/postgres-init.sql#L1) | <code>CREATE DATABASE techfix_auth;</code> | Объявляет столбец `CREATE`; SQL-тип и ограничение NULL записаны рядом. |
| [L2](docker/postgres-init.sql#L2) | <code>CREATE DATABASE techfix_customer;</code> | Объявляет столбец `CREATE`; SQL-тип и ограничение NULL записаны рядом. |
| [L3](docker/postgres-init.sql#L3) | <code>CREATE DATABASE techfix_catalog;</code> | Объявляет столбец `CREATE`; SQL-тип и ограничение NULL записаны рядом. |
| [L4](docker/postgres-init.sql#L4) | <code>CREATE DATABASE techfix_request;</code> | Объявляет столбец `CREATE`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](docker/postgres-init.sql#L5) | <code>CREATE DATABASE techfix_schedule;</code> | Объявляет столбец `CREATE`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](docker/postgres-init.sql#L6) | <code>CREATE DATABASE techfix_notification;</code> | Объявляет столбец `CREATE`; SQL-тип и ограничение NULL записаны рядом. |
| [L7](docker/postgres-init.sql#L7) | <code>CREATE DATABASE techfix_payment;</code> | Объявляет столбец `CREATE`; SQL-тип и ограничение NULL записаны рядом. |

</details>

<details><summary><code>docker/Healthcheck.java</code> — 17 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](docker/Healthcheck.java#L1) | <code>import java.net.HttpURLConnection;</code> | Подключает `HttpURLConnection` для вызова или проверки ниже. |
| [L2](docker/Healthcheck.java#L2) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L4](docker/Healthcheck.java#L4) | <code>/** Проверяет HTTP-эндпоинт здоровья контейнера без внешних утилит. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L5](docker/Healthcheck.java#L5) | <code>public final class Healthcheck {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L6](docker/Healthcheck.java#L6) | <code>    /** Завершает процесс с ошибкой, если эндпоинт не вернул HTTP 200. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](docker/Healthcheck.java#L7) | <code>    public static void main(String[] args) throws Exception {</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L8](docker/Healthcheck.java#L8) | <code>        if (args.length != 1) System.exit(2);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L9](docker/Healthcheck.java#L9) | <code>        HttpURLConnection connection = (HttpURLConnection) URI.create(args[0]).toURL().openConnection();</code> | Присваивает вычисленное значение переменной или полю. |
| [L10](docker/Healthcheck.java#L10) | <code>        connection.setConnectTimeout(2000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L11](docker/Healthcheck.java#L11) | <code>        connection.setReadTimeout(2000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L12](docker/Healthcheck.java#L12) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L13](docker/Healthcheck.java#L13) | <code>            if (connection.getResponseCode() != 200) System.exit(1);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L14](docker/Healthcheck.java#L14) | <code>        } finally {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L15](docker/Healthcheck.java#L15) | <code>            connection.disconnect();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L16](docker/Healthcheck.java#L16) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L17](docker/Healthcheck.java#L17) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L18](docker/Healthcheck.java#L18) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>security-common/build.gradle</code> — 6 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](security-common/build.gradle#L1) | <code>plugins { id &#x27;java-library&#x27; }</code> | Подключает или настраивает Gradle-плагин модуля. |
| [L2](security-common/build.gradle#L2) | <code>dependencies {</code> | Задаёт параметр сборки или продолжает выражение Gradle. |
| [L3](security-common/build.gradle#L3) | <code>    implementation &#x27;org.springframework:spring-web&#x27;</code> | Подключает `org.springframework:spring-web` для соответствующего этапа сборки. |
| [L4](security-common/build.gradle#L4) | <code>    implementation &#x27;jakarta.servlet:jakarta.servlet-api&#x27;</code> | Подключает `jakarta.servlet:jakarta.servlet-api` для соответствующего этапа сборки. |
| [L5](security-common/build.gradle#L5) | <code>    implementation &#x27;org.springframework:spring-context&#x27;</code> | Подключает `org.springframework:spring-context` для соответствующего этапа сборки. |
| [L6](security-common/build.gradle#L6) | <code>}</code> | Закрывает блок конфигурации Gradle. |

</details>

<details><summary><code>security-common/src/main/java/ru/techfix/security/AccessControl.java</code> — 58 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](security-common/src/main/java/ru/techfix/security/AccessControl.java#L1) | <code>package ru.techfix.security;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](security-common/src/main/java/ru/techfix/security/AccessControl.java#L3) | <code>import jakarta.servlet.http.HttpServletRequest;</code> | Подключает `HttpServletRequest` для доступа к текущему HTTP-запросу. |
| [L4](security-common/src/main/java/ru/techfix/security/AccessControl.java#L4) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L5](security-common/src/main/java/ru/techfix/security/AccessControl.java#L5) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L6](security-common/src/main/java/ru/techfix/security/AccessControl.java#L6) | <code>import org.springframework.stereotype.Component;</code> | Подключает `Component` для вызова или проверки ниже. |
| [L7](security-common/src/main/java/ru/techfix/security/AccessControl.java#L7) | <code>import org.springframework.web.context.request.RequestContextHolder;</code> | Подключает `RequestContextHolder` для обработки HTTP-запросов и ответов. |
| [L8](security-common/src/main/java/ru/techfix/security/AccessControl.java#L8) | <code>import org.springframework.web.context.request.ServletRequestAttributes;</code> | Подключает `ServletRequestAttributes` для обработки HTTP-запросов и ответов. |
| [L9](security-common/src/main/java/ru/techfix/security/AccessControl.java#L9) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L11](security-common/src/main/java/ru/techfix/security/AccessControl.java#L11) | <code>/** Проверяет Bearer-токен текущего HTTP-запроса и права на клиентские данные. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L12](security-common/src/main/java/ru/techfix/security/AccessControl.java#L12) | <code>@Component</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L13](security-common/src/main/java/ru/techfix/security/AccessControl.java#L13) | <code>public class AccessControl {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L14](security-common/src/main/java/ru/techfix/security/AccessControl.java#L14) | <code>    private final TokenCodec tokens;</code> | Объявляет внутреннее поле `tokens`; его тип и начальное значение указаны слева и справа. |
| [L16](security-common/src/main/java/ru/techfix/security/AccessControl.java#L16) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L17](security-common/src/main/java/ru/techfix/security/AccessControl.java#L17) | <code>     * Создаёт проверку доступа с общим секретом сервисов.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L18](security-common/src/main/java/ru/techfix/security/AccessControl.java#L18) | <code>     * @param secret секрет проверки подписи Bearer-токенов</code> | JavaDoc описывает назначение входного параметра. |
| [L19](security-common/src/main/java/ru/techfix/security/AccessControl.java#L19) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L20](security-common/src/main/java/ru/techfix/security/AccessControl.java#L20) | <code>    public AccessControl(@Value(&quot;${techfix.token-secret}&quot;) String secret) {</code> | Объявляет метод `AccessControl`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L21](security-common/src/main/java/ru/techfix/security/AccessControl.java#L21) | <code>        tokens = new TokenCodec(secret);</code> | Обновляет `tokens` результатом выражения справа. |
| [L22](security-common/src/main/java/ru/techfix/security/AccessControl.java#L22) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L24](security-common/src/main/java/ru/techfix/security/AccessControl.java#L24) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L25](security-common/src/main/java/ru/techfix/security/AccessControl.java#L25) | <code>     * Требует указанную роль.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L26](security-common/src/main/java/ru/techfix/security/AccessControl.java#L26) | <code>     * @param role необходимая роль</code> | JavaDoc описывает назначение входного параметра. |
| [L27](security-common/src/main/java/ru/techfix/security/AccessControl.java#L27) | <code>     * @return проверенная идентичность</code> | JavaDoc описывает возвращаемое значение. |
| [L28](security-common/src/main/java/ru/techfix/security/AccessControl.java#L28) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L29](security-common/src/main/java/ru/techfix/security/AccessControl.java#L29) | <code>    public TokenCodec.Principal require(TokenCodec.Role role) {</code> | Объявляет метод `require`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L30](security-common/src/main/java/ru/techfix/security/AccessControl.java#L30) | <code>        TokenCodec.Principal principal = principal();</code> | Присваивает вычисленное значение переменной или полю. |
| [L31](security-common/src/main/java/ru/techfix/security/AccessControl.java#L31) | <code>        if (principal.role() != role) throw new ResponseStatusException(HttpStatus.FORBIDDEN);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L32](security-common/src/main/java/ru/techfix/security/AccessControl.java#L32) | <code>        return principal;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L33](security-common/src/main/java/ru/techfix/security/AccessControl.java#L33) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L35](security-common/src/main/java/ru/techfix/security/AccessControl.java#L35) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L36](security-common/src/main/java/ru/techfix/security/AccessControl.java#L36) | <code>     * Разрешает доступ владельцу данных, сотруднику или внутреннему сервису.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L37](security-common/src/main/java/ru/techfix/security/AccessControl.java#L37) | <code>     * @param customerId идентификатор клиента, чьи данные запрашиваются</code> | JavaDoc описывает назначение входного параметра. |
| [L38](security-common/src/main/java/ru/techfix/security/AccessControl.java#L38) | <code>     * @return проверенная идентичность</code> | JavaDoc описывает возвращаемое значение. |
| [L39](security-common/src/main/java/ru/techfix/security/AccessControl.java#L39) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L40](security-common/src/main/java/ru/techfix/security/AccessControl.java#L40) | <code>    public TokenCodec.Principal requireOwnerOrStaff(String customerId) {</code> | Объявляет метод `requireOwnerOrStaff`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L41](security-common/src/main/java/ru/techfix/security/AccessControl.java#L41) | <code>        TokenCodec.Principal principal = principal();</code> | Присваивает вычисленное значение переменной или полю. |
| [L42](security-common/src/main/java/ru/techfix/security/AccessControl.java#L42) | <code>        if (principal.role() != TokenCodec.Role.STAFF &amp;&amp; principal.role() != TokenCodec.Role.SERVICE &amp;&amp;</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L43](security-common/src/main/java/ru/techfix/security/AccessControl.java#L43) | <code>                !(principal.role() == TokenCodec.Role.CUSTOMER &amp;&amp; principal.subject().equals(customerId)))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L44](security-common/src/main/java/ru/techfix/security/AccessControl.java#L44) | <code>            throw new ResponseStatusException(HttpStatus.FORBIDDEN);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L45](security-common/src/main/java/ru/techfix/security/AccessControl.java#L45) | <code>        return principal;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L46](security-common/src/main/java/ru/techfix/security/AccessControl.java#L46) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L48](security-common/src/main/java/ru/techfix/security/AccessControl.java#L48) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L49](security-common/src/main/java/ru/techfix/security/AccessControl.java#L49) | <code>     * Читает и проверяет токен из текущего HTTP-запроса.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L50](security-common/src/main/java/ru/techfix/security/AccessControl.java#L50) | <code>     * @return проверенная идентичность</code> | JavaDoc описывает возвращаемое значение. |
| [L51](security-common/src/main/java/ru/techfix/security/AccessControl.java#L51) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L52](security-common/src/main/java/ru/techfix/security/AccessControl.java#L52) | <code>    public TokenCodec.Principal principal() {</code> | Объявляет метод `principal`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L53](security-common/src/main/java/ru/techfix/security/AccessControl.java#L53) | <code>        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L54](security-common/src/main/java/ru/techfix/security/AccessControl.java#L54) | <code>            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L55](security-common/src/main/java/ru/techfix/security/AccessControl.java#L55) | <code>        HttpServletRequest request = attributes.getRequest();</code> | Присваивает вычисленное значение переменной или полю. |
| [L56](security-common/src/main/java/ru/techfix/security/AccessControl.java#L56) | <code>        String header = request.getHeader(&quot;Authorization&quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L57](security-common/src/main/java/ru/techfix/security/AccessControl.java#L57) | <code>        if (header == null &#124;&#124; !header.startsWith(&quot;Bearer &quot;))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L58](security-common/src/main/java/ru/techfix/security/AccessControl.java#L58) | <code>            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L59](security-common/src/main/java/ru/techfix/security/AccessControl.java#L59) | <code>        try { return tokens.verify(header.substring(7)); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L60](security-common/src/main/java/ru/techfix/security/AccessControl.java#L60) | <code>        catch (IllegalArgumentException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L61](security-common/src/main/java/ru/techfix/security/AccessControl.java#L61) | <code>            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, &quot;Invalid bearer token&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L62](security-common/src/main/java/ru/techfix/security/AccessControl.java#L62) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L63](security-common/src/main/java/ru/techfix/security/AccessControl.java#L63) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L64](security-common/src/main/java/ru/techfix/security/AccessControl.java#L64) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>security-common/src/main/java/ru/techfix/security/TokenCodec.java</code> — 88 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L1) | <code>package ru.techfix.security;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L3) | <code>import java.nio.charset.StandardCharsets;</code> | Подключает `StandardCharsets` для вызова или проверки ниже. |
| [L4](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L4) | <code>import java.security.MessageDigest;</code> | Подключает `MessageDigest` для вызова или проверки ниже. |
| [L5](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L5) | <code>import java.time.Clock;</code> | Подключает `Clock` для дат и времени. |
| [L6](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L6) | <code>import java.time.Instant;</code> | Подключает `Instant` для дат и времени. |
| [L7](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L7) | <code>import java.util.Base64;</code> | Подключает `Base64` для коллекций и служебных Java-типов. |
| [L8](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L8) | <code>import javax.crypto.Mac;</code> | Подключает `Mac` для криптографических операций. |
| [L9](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L9) | <code>import javax.crypto.spec.SecretKeySpec;</code> | Подключает `SecretKeySpec` для криптографических операций. |
| [L11](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L11) | <code>/** Выдаёт и проверяет короткие токены доступа с подписью HMAC-SHA256. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L12](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L12) | <code>public final class TokenCodec {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L13](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L13) | <code>    private final byte[] secret;</code> | Объявляет внутреннее поле `secret`; его тип и начальное значение указаны слева и справа. |
| [L14](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L14) | <code>    private final Clock clock;</code> | Объявляет внутреннее поле `clock`; его тип и начальное значение указаны слева и справа. |
| [L16](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L16) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L17](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L17) | <code>     * Создаёт кодек с системными часами.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L18](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L18) | <code>     * @param secret общий секрет сервисов длиной не менее 32 символов</code> | JavaDoc описывает назначение входного параметра. |
| [L19](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L19) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L20](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L20) | <code>    public TokenCodec(String secret) { this(secret, Clock.systemUTC()); }</code> | Объявляет метод `TokenCodec`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L22](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L22) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L23](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L23) | <code>     * Создаёт кодек с заданными часами для воспроизводимой проверки срока действия.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L24](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L24) | <code>     * @param secret общий секрет сервисов длиной не менее 32 символов</code> | JavaDoc описывает назначение входного параметра. |
| [L25](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L25) | <code>     * @param clock источник текущего времени</code> | JavaDoc описывает назначение входного параметра. |
| [L26](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L26) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L27](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L27) | <code>    public TokenCodec(String secret, Clock clock) {</code> | Объявляет метод `TokenCodec`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L28](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L28) | <code>        if (secret == null &#124;&#124; secret.length() &lt; 32)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L29](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L29) | <code>            throw new IllegalArgumentException(&quot;TECHFIX_TOKEN_SECRET must contain at least 32 characters&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L30](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L30) | <code>        this.secret = secret.getBytes(StandardCharsets.UTF_8);</code> | Сохраняет полученную зависимость или значение в поле `secret` объекта. |
| [L31](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L31) | <code>        this.clock = clock;</code> | Сохраняет полученную зависимость или значение в поле `clock` объекта. |
| [L32](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L32) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L34](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L34) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L35](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L35) | <code>     * Подписывает токен для пользователя или внутреннего сервиса.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L36](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L36) | <code>     * @param subject идентификатор владельца токена</code> | JavaDoc описывает назначение входного параметра. |
| [L37](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L37) | <code>     * @param role роль владельца</code> | JavaDoc описывает назначение входного параметра. |
| [L38](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L38) | <code>     * @param lifetimeSeconds срок действия в секундах</code> | JavaDoc описывает назначение входного параметра. |
| [L39](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L39) | <code>     * @return строка для заголовка Bearer</code> | JavaDoc описывает возвращаемое значение. |
| [L40](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L40) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L41](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L41) | <code>    public String issue(String subject, Role role, long lifetimeSeconds) {</code> | Объявляет метод `issue`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L42](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L42) | <code>        if (subject == null &#124;&#124; subject.isBlank() &#124;&#124; subject.contains(&quot;:&quot;))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L43](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L43) | <code>            throw new IllegalArgumentException(&quot;Invalid subject&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L44](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L44) | <code>        if (lifetimeSeconds &lt;= 0) throw new IllegalArgumentException(&quot;Invalid lifetime&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L45](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L45) | <code>        String payload = &quot;v1:&quot; + subject + &quot;:&quot; + role.name() + &quot;:&quot;</code> | Присваивает вычисленное значение переменной или полю. |
| [L46](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L46) | <code>                + clock.instant().plusSeconds(lifetimeSeconds).getEpochSecond();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L47](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L47) | <code>        String encoded = Base64.getUrlEncoder().withoutPadding()</code> | Присваивает вычисленное значение переменной или полю. |
| [L48](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L48) | <code>                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L49](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L49) | <code>        return encoded + &quot;.&quot; + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(encoded));</code> | Возвращает результат указанного выражения из текущего метода. |
| [L50](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L50) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L52](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L52) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L53](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L53) | <code>     * Проверяет подпись, формат и срок действия токена.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L54](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L54) | <code>     * @param token строка токена без префикса Bearer</code> | JavaDoc описывает назначение входного параметра. |
| [L55](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L55) | <code>     * @return идентификатор и роль владельца</code> | JavaDoc описывает возвращаемое значение. |
| [L56](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L56) | <code>     * @throws IllegalArgumentException если токен повреждён или просрочен</code> | JavaDoc указывает исключение и условие ошибки. |
| [L57](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L57) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L58](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L58) | <code>    public Principal verify(String token) {</code> | Объявляет метод `verify`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L59](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L59) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L60](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L60) | <code>            String[] parts = token.split(&quot;\\.&quot;, -1);</code> | Присваивает вычисленное значение переменной или полю. |
| [L61](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L61) | <code>            if (parts.length != 2 &#124;&#124; !MessageDigest.isEqual(sign(parts[0]),</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L62](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L62) | <code>                    Base64.getUrlDecoder().decode(parts[1]))) throw new IllegalArgumentException();</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L63](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L63) | <code>            String[] fields = new String(Base64.getUrlDecoder().decode(parts[0]),</code> | Создаёт объект и присваивает его переменной или полю. |
| [L64](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L64) | <code>                    StandardCharsets.UTF_8).split(&quot;:&quot;, -1);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L65](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L65) | <code>            if (fields.length != 4 &#124;&#124; !fields[0].equals(&quot;v1&quot;) &#124;&#124; fields[1].isBlank()</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L66](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L66) | <code>                    &#124;&#124; Instant.ofEpochSecond(Long.parseLong(fields[3])).isBefore(clock.instant())</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L67](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L67) | <code>                    &#124;&#124; Instant.ofEpochSecond(Long.parseLong(fields[3])).equals(clock.instant()))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L68](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L68) | <code>                throw new IllegalArgumentException();</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L69](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L69) | <code>            return new Principal(fields[1], Role.valueOf(fields[2]));</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L70](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L70) | <code>        } catch (RuntimeException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L71](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L71) | <code>            throw new IllegalArgumentException(&quot;Invalid or expired bearer token&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L72](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L72) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L73](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L73) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L75](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L75) | <code>    /** Вычисляет подпись закодированной полезной нагрузки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L76](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L76) | <code>    private byte[] sign(String value) {</code> | Объявляет внутренний метод `sign` для использования внутри этого типа. |
| [L77](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L77) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L78](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L78) | <code>            Mac mac = Mac.getInstance(&quot;HmacSHA256&quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L79](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L79) | <code>            mac.init(new SecretKeySpec(secret, &quot;HmacSHA256&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L80](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L80) | <code>            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));</code> | Возвращает результат указанного выражения из текущего метода. |
| [L81](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L81) | <code>        } catch (Exception error) { throw new IllegalStateException(&quot;HMAC unavailable&quot;, error); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L82](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L82) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L84](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L84) | <code>    /** Роли, которые могут быть записаны в токен. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L85](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L85) | <code>    public enum Role {</code> | Перечисляет допустимые состояния или роли, используемые в бизнес-логике. |
| [L86](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L86) | <code>        /** Владелец собственных клиентских данных. */ CUSTOMER,</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L87](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L87) | <code>        /** Сотрудник, управляющий заявками и счетами. */ STAFF,</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L88](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L88) | <code>        /** Доверенный вызов между сервисами. */ SERVICE</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L89](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L89) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L90](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L90) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L91](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L91) | <code>     * Проверенная идентичность из токена.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L92](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L92) | <code>     * @param subject идентификатор клиента или сервиса</code> | JavaDoc описывает назначение входного параметра. |
| [L93](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L93) | <code>     * @param role выданная роль</code> | JavaDoc описывает назначение входного параметра. |
| [L94](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L94) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L95](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L95) | <code>    public record Principal(String subject, Role role) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L96](security-common/src/main/java/ru/techfix/security/TokenCodec.java#L96) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>security-common/src/test/java/ru/techfix/security/TokenCodecTest.java</code> — 24 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L1) | <code>package ru.techfix.security;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L3) | <code>import java.time.Clock;</code> | Подключает `Clock` для дат и времени. |
| [L4](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L4) | <code>import java.time.Instant;</code> | Подключает `Instant` для дат и времени. |
| [L5](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L5) | <code>import java.time.ZoneOffset;</code> | Подключает `ZoneOffset` для дат и времени. |
| [L6](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L6) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L7](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L7) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L9](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L9) | <code>class TokenCodecTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L10](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L10) | <code>    private static final String SECRET = &quot;0123456789abcdef0123456789abcdef&quot;;</code> | Объявляет внутреннее поле `SECRET`; его тип и начальное значение указаны слева и справа. |
| [L11](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L11) | <code>    @Test void issuesAndVerifiesOwnerAndRole() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L12](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L12) | <code>        TokenCodec codec = new TokenCodec(SECRET);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L13](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L13) | <code>        String token = codec.issue(&quot;demo&quot;, TokenCodec.Role.CUSTOMER, 60);</code> | Присваивает вычисленное значение переменной или полю. |
| [L14](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L14) | <code>        assertEquals(new TokenCodec.Principal(&quot;demo&quot;, TokenCodec.Role.CUSTOMER), codec.verify(token));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L15](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L15) | <code>        assertThrows(IllegalArgumentException.class, () -&gt; codec.verify(token + &quot;x&quot;));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L16](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L16) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L17](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L17) | <code>    @Test void expiresAtDeadline() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L18](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L18) | <code>        Clock start = Clock.fixed(Instant.parse(&quot;2026-01-01T00:00:00Z&quot;), ZoneOffset.UTC);</code> | Присваивает вычисленное значение переменной или полю. |
| [L19](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L19) | <code>        String token = new TokenCodec(SECRET, start).issue(&quot;demo&quot;, TokenCodec.Role.CUSTOMER, 60);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L20](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L20) | <code>        Clock deadline = Clock.fixed(Instant.parse(&quot;2026-01-01T00:01:00Z&quot;), ZoneOffset.UTC);</code> | Присваивает вычисленное значение переменной или полю. |
| [L21](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L21) | <code>        assertThrows(IllegalArgumentException.class, () -&gt; new TokenCodec(SECRET, deadline).verify(token));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L22](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L22) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L23](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L23) | <code>    @Test void rejectsShortSecret() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L24](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L24) | <code>        assertThrows(IllegalArgumentException.class, () -&gt; new TokenCodec(&quot;short&quot;));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L25](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L25) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L26](security-common/src/test/java/ru/techfix/security/TokenCodecTest.java#L26) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>api-gateway/build.gradle</code> — 2 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](api-gateway/build.gradle#L1) | <code>dependencies { implementation project(&#x27;:security-common&#x27;) }</code> | Подключает платформу версий или библиотеку для указанного этапа сборки. |
| [L2](api-gateway/build.gradle#L2) | <code>springBoot { mainClass = &#x27;ru.techfix.gateway.GatewayApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java</code> — 20 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L1) | <code>package ru.techfix.gateway;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L3) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L4](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L4) | <code>import org.springframework.context.annotation.Configuration;</code> | Подключает `Configuration` для вызова или проверки ниже. |
| [L5](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L5) | <code>import org.springframework.web.servlet.config.annotation.CorsRegistry;</code> | Подключает `CorsRegistry` для обработки HTTP-запросов и ответов. |
| [L6](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L6) | <code>import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;</code> | Подключает `WebMvcConfigurer` для обработки HTTP-запросов и ответов. |
| [L8](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L8) | <code>/** Разрешает браузерные запросы API только с настроенных источников. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L9](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L9) | <code>@Configuration</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L10](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L10) | <code>class CorsConfiguration implements WebMvcConfigurer {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L11](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L11) | <code>    private final String[] origins;</code> | Объявляет внутреннее поле `origins`; его тип и начальное значение указаны слева и справа. |
| [L12](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L12) | <code>    /** Разбивает заданный через запятую список разрешённых источников. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L13](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L13) | <code>    CorsConfiguration(@Value(&quot;${techfix.allowed-origins}&quot;) String origins) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L14](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L14) | <code>        this.origins = origins.split(&quot;,&quot;);</code> | Сохраняет полученную зависимость или значение в поле `origins` объекта. |
| [L15](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L15) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L16](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L16) | <code>    /** Применяет правила CORS ко всем маршрутам API. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L17](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L17) | <code>    @Override public void addCorsMappings(CorsRegistry registry) {</code> | Помечает переопределение метода базового типа или интерфейса. |
| [L18](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L18) | <code>        registry.addMapping(&quot;/api/v1/**&quot;).allowedOrigins(origins)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L19](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L19) | <code>                .allowedMethods(&quot;GET&quot;, &quot;POST&quot;, &quot;PATCH&quot;, &quot;DELETE&quot;, &quot;OPTIONS&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L20](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L20) | <code>                .allowedHeaders(&quot;Authorization&quot;, &quot;Content-Type&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L21](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L21) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L22](api-gateway/src/main/java/ru/techfix/gateway/CorsConfiguration.java#L22) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java</code> — 14 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L1) | <code>package ru.techfix.gateway;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L6](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L6) | <code>/** Запускает gateway без подключения к базе данных. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L7) | <code>@SpringBootApplication(exclude = org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class)</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L8](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L8) | <code>public class GatewayApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L9](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L9) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L10](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L10) | <code>    public GatewayApplication() {}</code> | Объявляет метод `GatewayApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L12](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L12) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L13](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L13) | <code>     * Запускает Spring Boot gateway.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L14](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L14) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L15](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L15) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L16](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L16) | <code>    public static void main(String[] args) { SpringApplication.run(GatewayApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L17](api-gateway/src/main/java/ru/techfix/gateway/GatewayApplication.java#L17) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java</code> — 71 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L1) | <code>package ru.techfix.gateway;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L3) | <code>import jakarta.servlet.http.HttpServletRequest;</code> | Подключает `HttpServletRequest` для доступа к текущему HTTP-запросу. |
| [L4](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L4) | <code>import java.io.IOException;</code> | Подключает `IOException` для вызова или проверки ниже. |
| [L5](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L5) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L6](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L6) | <code>import java.net.http.HttpClient;</code> | Подключает `HttpClient` для вызова или проверки ниже. |
| [L7](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L7) | <code>import java.net.http.HttpRequest;</code> | Подключает `HttpRequest` для вызова или проверки ниже. |
| [L8](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L8) | <code>import java.net.http.HttpResponse;</code> | Подключает `HttpResponse` для вызова или проверки ниже. |
| [L9](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L9) | <code>import java.time.Duration;</code> | Подключает `Duration` для дат и времени. |
| [L10](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L10) | <code>import java.util.Map;</code> | Подключает `Map` для коллекций и служебных Java-типов. |
| [L11](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L11) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L12](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L12) | <code>import org.springframework.http.HttpHeaders;</code> | Подключает `HttpHeaders` для HTTP-статусов, заголовков и тела. |
| [L13](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L13) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L14](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L14) | <code>import org.springframework.http.ResponseEntity;</code> | Подключает `ResponseEntity` для HTTP-статусов, заголовков и тела. |
| [L15](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L15) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L16](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L16) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L17](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L17) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L19](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L19) | <code>/** Направляет запросы API в соответствующие backend-сервисы. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L20](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L20) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L21](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L21) | <code>public class GatewayController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L22](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L22) | <code>    private final Map&lt;String, String&gt; targets;</code> | Объявляет внутреннее поле `targets`; его тип и начальное значение указаны слева и справа. |
| [L23](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L23) | <code>    private final HttpClient client = HttpClient.newBuilder()</code> | Объявляет внутренний метод `newBuilder` для использования внутри этого типа. |
| [L24](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L24) | <code>            .connectTimeout(Duration.ofSeconds(3)).build();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L26](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L26) | <code>    /** Создаёт фиксированную таблицу маршрутов по первому сегменту API-пути. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L27](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L27) | <code>    GatewayController(@Value(&quot;${techfix.auth-url}&quot;) String auth,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L28](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L28) | <code>            @Value(&quot;${techfix.customer-url}&quot;) String customer,</code> | Подставляет значение из конфигурации Spring. |
| [L29](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L29) | <code>            @Value(&quot;${techfix.catalog-url}&quot;) String catalog,</code> | Подставляет значение из конфигурации Spring. |
| [L30](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L30) | <code>            @Value(&quot;${techfix.request-url}&quot;) String request,</code> | Подставляет значение из конфигурации Spring. |
| [L31](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L31) | <code>            @Value(&quot;${techfix.schedule-url}&quot;) String schedule,</code> | Подставляет значение из конфигурации Spring. |
| [L32](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L32) | <code>            @Value(&quot;${techfix.notification-url}&quot;) String notification,</code> | Подставляет значение из конфигурации Spring. |
| [L33](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L33) | <code>            @Value(&quot;${techfix.payment-url}&quot;) String payment) {</code> | Подставляет значение из конфигурации Spring. |
| [L34](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L34) | <code>        targets = Map.of(&quot;auth&quot;, auth, &quot;customers&quot;, customer, &quot;services&quot;, catalog,</code> | Обновляет `targets` результатом выражения справа. |
| [L35](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L35) | <code>                &quot;branches&quot;, catalog, &quot;requests&quot;, request, &quot;schedule&quot;, schedule,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L36](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L36) | <code>                &quot;notifications&quot;, notification, &quot;payments&quot;, payment);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L37](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L37) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L39](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L39) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L40](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L40) | <code>     * Передаёт метод, тело и заголовок авторизации в выбранный сервис.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L41](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L41) | <code>     * @param incoming входящий HTTP-запрос</code> | JavaDoc описывает назначение входного параметра. |
| [L42](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L42) | <code>     * @return статус, тело и значимые заголовки ответа сервиса</code> | JavaDoc описывает возвращаемое значение. |
| [L43](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L43) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L44](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L44) | <code>    @RequestMapping(&quot;/api/v1/**&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L45](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L45) | <code>    ResponseEntity&lt;byte[]&gt; forward(HttpServletRequest incoming) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L46](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L46) | <code>        String path = incoming.getRequestURI();</code> | Присваивает вычисленное значение переменной или полю. |
| [L47](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L47) | <code>        String[] sections = path.split(&quot;/&quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L48](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L48) | <code>        if (sections.length &lt; 4 &#124;&#124; !targets.containsKey(sections[3]))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L49](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L49) | <code>            throw new ResponseStatusException(HttpStatus.NOT_FOUND);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L50](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L50) | <code>        String base = targets.get(sections[3]).replaceAll(&quot;/+$&quot;, &quot;&quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L51](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L51) | <code>        String target = base + path + (incoming.getQueryString() == null ? &quot;&quot; : &quot;?&quot; + incoming.getQueryString());</code> | Присваивает вычисленное значение переменной или полю. |
| [L52](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L52) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L53](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L53) | <code>            byte[] body = incoming.getInputStream().readAllBytes();</code> | Присваивает вычисленное значение переменной или полю. |
| [L54](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L54) | <code>            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(target))</code> | Присваивает вычисленное значение переменной или полю. |
| [L55](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L55) | <code>                    .timeout(Duration.ofSeconds(8))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L56](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L56) | <code>                    .method(incoming.getMethod(), HttpRequest.BodyPublishers.ofByteArray(body));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L57](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L57) | <code>            String authorization = incoming.getHeader(HttpHeaders.AUTHORIZATION);</code> | Присваивает вычисленное значение переменной или полю. |
| [L58](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L58) | <code>            if (authorization != null) request.header(HttpHeaders.AUTHORIZATION, authorization);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L59](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L59) | <code>            String contentType = incoming.getContentType();</code> | Присваивает вычисленное значение переменной или полю. |
| [L60](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L60) | <code>            if (contentType != null) request.header(HttpHeaders.CONTENT_TYPE, contentType);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L61](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L61) | <code>            HttpResponse&lt;byte[]&gt; response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L62](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L62) | <code>            ResponseEntity.BodyBuilder result = ResponseEntity.status(response.statusCode());</code> | Собирает HTTP-ответ с явным статусом и при необходимости телом или Location. |
| [L63](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L63) | <code>            response.headers().firstValue(HttpHeaders.CONTENT_TYPE)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L64](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L64) | <code>                    .ifPresent(value -&gt; result.header(HttpHeaders.CONTENT_TYPE, value));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L65](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L65) | <code>            response.headers().firstValue(HttpHeaders.LOCATION)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L66](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L66) | <code>                    .ifPresent(value -&gt; result.header(HttpHeaders.LOCATION, value));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L67](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L67) | <code>            return result.body(response.body());</code> | Возвращает результат указанного выражения из текущего метода. |
| [L68](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L68) | <code>        } catch (InterruptedException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L69](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L69) | <code>            Thread.currentThread().interrupt();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L70](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L70) | <code>            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, &quot;Gateway interrupted&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L71](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L71) | <code>        } catch (IOException &#124; IllegalArgumentException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L72](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L72) | <code>            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, &quot;Service unavailable&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L73](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L73) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L74](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L74) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L75](api-gateway/src/main/java/ru/techfix/gateway/GatewayController.java#L75) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>api-gateway/src/main/resources/application.yml</code> — 19 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](api-gateway/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](api-gateway/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8079}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](api-gateway/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](api-gateway/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](api-gateway/src/main/resources/application.yml#L5) | <code>    name: api-gateway</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](api-gateway/src/main/resources/application.yml#L6) | <code>techfix:</code> | Открывает вложенную группу настройки «techfix». |
| [L7](api-gateway/src/main/resources/application.yml#L7) | <code>  auth-url: ${AUTH_SERVICE_URL:http://localhost:8080}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](api-gateway/src/main/resources/application.yml#L8) | <code>  customer-url: ${CUSTOMER_SERVICE_URL:http://localhost:8081}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](api-gateway/src/main/resources/application.yml#L9) | <code>  catalog-url: ${CATALOG_SERVICE_URL:http://localhost:8082}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](api-gateway/src/main/resources/application.yml#L10) | <code>  request-url: ${REQUEST_SERVICE_URL:http://localhost:8083}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L11](api-gateway/src/main/resources/application.yml#L11) | <code>  schedule-url: ${SCHEDULE_SERVICE_URL:http://localhost:8084}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L12](api-gateway/src/main/resources/application.yml#L12) | <code>  notification-url: ${NOTIFICATION_SERVICE_URL:http://localhost:8085}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L13](api-gateway/src/main/resources/application.yml#L13) | <code>  payment-url: ${PAYMENT_SERVICE_URL:http://localhost:8086}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L14](api-gateway/src/main/resources/application.yml#L14) | <code>  allowed-origins: ${GATEWAY_ALLOWED_ORIGINS:http://localhost:3000}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L15](api-gateway/src/main/resources/application.yml#L15) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L16](api-gateway/src/main/resources/application.yml#L16) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L17](api-gateway/src/main/resources/application.yml#L17) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L18](api-gateway/src/main/resources/application.yml#L18) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L19](api-gateway/src/main/resources/application.yml#L19) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java</code> — 41 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L1) | <code>package ru.techfix.gateway;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L3) | <code>import com.sun.net.httpserver.HttpServer;</code> | Подключает `HttpServer` для вызова или проверки ниже. |
| [L4](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L4) | <code>import java.net.InetSocketAddress;</code> | Подключает `InetSocketAddress` для вызова или проверки ниже. |
| [L5](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L5) | <code>import java.nio.charset.StandardCharsets;</code> | Подключает `StandardCharsets` для вызова или проверки ниже. |
| [L6](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L6) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L7](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L7) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L8](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L8) | <code>import org.springframework.mock.web.MockHttpServletRequest;</code> | Подключает `MockHttpServletRequest` для вызова или проверки ниже. |
| [L9](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L9) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L10](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L10) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L12](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L12) | <code>class GatewayTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L13](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L13) | <code>    @Test void forwardsRequestAndAuthorizationToSelectedService() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L14](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L14) | <code>        HttpServer server = HttpServer.create(new InetSocketAddress(&quot;localhost&quot;, 0), 0);</code> | Присваивает вычисленное значение переменной или полю. |
| [L15](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L15) | <code>        server.createContext(&quot;/api/v1/customers/demo&quot;, exchange -&gt; {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L16](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L16) | <code>            assertEquals(&quot;Bearer test-token&quot;, exchange.getRequestHeaders().getFirst(&quot;Authorization&quot;));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L17](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L17) | <code>            byte[] body = &quot;{\&quot;id\&quot;:\&quot;demo\&quot;}&quot;.getBytes(StandardCharsets.UTF_8);</code> | Присваивает вычисленное значение переменной или полю. |
| [L18](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L18) | <code>            exchange.getResponseHeaders().set(&quot;Content-Type&quot;, &quot;application/json&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L19](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L19) | <code>            exchange.sendResponseHeaders(200, body.length);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L20](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L20) | <code>            exchange.getResponseBody().write(body);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L21](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L21) | <code>            exchange.close();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L22](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L22) | <code>        });</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L23](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L23) | <code>        server.start();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L24](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L24) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L25](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L25) | <code>            String url = &quot;http://localhost:&quot; + server.getAddress().getPort();</code> | Присваивает вычисленное значение переменной или полю. |
| [L26](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L26) | <code>            GatewayController gateway = new GatewayController(url, url, url, url, url, url, url);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L27](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L27) | <code>            MockHttpServletRequest request = new MockHttpServletRequest(&quot;GET&quot;, &quot;/api/v1/customers/demo&quot;);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L28](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L28) | <code>            request.addHeader(&quot;Authorization&quot;, &quot;Bearer test-token&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L29](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L29) | <code>            var response = gateway.forward(request);</code> | Присваивает вычисленное значение переменной или полю. |
| [L30](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L30) | <code>            assertEquals(200, response.getStatusCode().value());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L31](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L31) | <code>            assertEquals(&quot;{\&quot;id\&quot;:\&quot;demo\&quot;}&quot;, new String(response.getBody(), StandardCharsets.UTF_8));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L32](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L32) | <code>            assertEquals(&quot;application/json&quot;, response.getHeaders().getFirst(&quot;Content-Type&quot;));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L33](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L33) | <code>        } finally { server.stop(0); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L34](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L34) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L36](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L36) | <code>    @Test void rejectsUnknownRoute() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L37](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L37) | <code>        GatewayController gateway = new GatewayController(&quot;http://localhost:1&quot;, &quot;http://localhost:1&quot;,</code> | Создаёт объект и присваивает его переменной или полю. |
| [L38](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L38) | <code>                &quot;http://localhost:1&quot;, &quot;http://localhost:1&quot;, &quot;http://localhost:1&quot;,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L39](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L39) | <code>                &quot;http://localhost:1&quot;, &quot;http://localhost:1&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L40](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L40) | <code>        ResponseStatusException error = assertThrows(ResponseStatusException.class,</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L41](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L41) | <code>                () -&gt; gateway.forward(new MockHttpServletRequest(&quot;GET&quot;, &quot;/api/v1/unknown&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L42](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L42) | <code>        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L43](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L43) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L44](api-gateway/src/test/java/ru/techfix/gateway/GatewayTest.java#L44) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>admin-cli/build.gradle</code> — 1 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](admin-cli/build.gradle#L1) | <code>springBoot { mainClass = &#x27;ru.techfix.admin.AdminCliApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>admin-cli/src/main/java/ru/techfix/admin/AdminApi.java</code> — 134 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L1) | <code>package ru.techfix.admin;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L3) | <code>import java.io.IOException;</code> | Подключает `IOException` для вызова или проверки ниже. |
| [L4](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L4) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L5](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L5) | <code>import java.net.URLEncoder;</code> | Подключает `URLEncoder` для вызова или проверки ниже. |
| [L6](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L6) | <code>import java.net.http.HttpClient;</code> | Подключает `HttpClient` для вызова или проверки ниже. |
| [L7](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L7) | <code>import java.net.http.HttpRequest;</code> | Подключает `HttpRequest` для вызова или проверки ниже. |
| [L8](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L8) | <code>import java.net.http.HttpResponse;</code> | Подключает `HttpResponse` для вызова или проверки ниже. |
| [L9](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L9) | <code>import java.nio.charset.StandardCharsets;</code> | Подключает `StandardCharsets` для вызова или проверки ниже. |
| [L10](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L10) | <code>import java.time.Duration;</code> | Подключает `Duration` для дат и времени. |
| [L11](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L11) | <code>import java.time.LocalDate;</code> | Подключает `LocalDate` для дат и времени. |
| [L12](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L12) | <code>import java.util.Objects;</code> | Подключает `Objects` для коллекций и служебных Java-типов. |
| [L13](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L13) | <code>import tools.jackson.databind.JsonNode;</code> | Подключает `JsonNode` для вызова или проверки ниже. |
| [L14](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L14) | <code>import tools.jackson.databind.ObjectMapper;</code> | Подключает `ObjectMapper` для вызова или проверки ниже. |
| [L15](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L15) | <code>import tools.jackson.databind.node.ObjectNode;</code> | Подключает `ObjectNode` для вызова или проверки ниже. |
| [L17](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L17) | <code>/**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L18](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L18) | <code> * HTTP-адаптер административной консоли к публичному API через gateway.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L19](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L19) | <code> * Компонент хранит только токен текущего сеанса, не читает БД и не создаёт</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L20](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L20) | <code> * служебные токены: все операции выполняются с ролью авторизованного STAFF.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L21](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L21) | <code> */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L22](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L22) | <code>final class AdminApi {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L23](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L23) | <code>    private final String baseUrl;</code> | Объявляет внутреннее поле `baseUrl`; его тип и начальное значение указаны слева и справа. |
| [L24](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L24) | <code>    private final HttpClient client;</code> | Объявляет внутреннее поле `client`; его тип и начальное значение указаны слева и справа. |
| [L25](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L25) | <code>    private final ObjectMapper mapper = new ObjectMapper();</code> | Объявляет внутренний метод `ObjectMapper` для использования внутри этого типа. |
| [L26](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L26) | <code>    private String token;</code> | Объявляет внутреннее поле `token`; его тип и начальное значение указаны слева и справа. |
| [L28](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L28) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L29](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L29) | <code>     * Проверяет адрес gateway и настраивает сетевые таймауты.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L30](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L30) | <code>     * @param baseUrl HTTP- или HTTPS-адрес gateway без API-пути</code> | JavaDoc описывает назначение входного параметра. |
| [L31](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L31) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L32](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L32) | <code>    AdminApi(String baseUrl) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L33](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L33) | <code>        String normalized = Objects.requireNonNull(baseUrl, &quot;baseUrl&quot;).strip().replaceAll(&quot;/+$&quot;, &quot;&quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L34](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L34) | <code>        URI uri = URI.create(normalized);</code> | Присваивает вычисленное значение переменной или полю. |
| [L35](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L35) | <code>        if (!(&quot;http&quot;.equalsIgnoreCase(uri.getScheme()) &#124;&#124; &quot;https&quot;.equalsIgnoreCase(uri.getScheme()))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L36](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L36) | <code>                &#124;&#124; uri.getHost() == null &#124;&#124; uri.getRawQuery() != null &#124;&#124; uri.getRawFragment() != null</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L37](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L37) | <code>                &#124;&#124; (uri.getPath() != null &amp;&amp; !uri.getPath().isEmpty()))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L38](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L38) | <code>            throw new IllegalArgumentException(&quot;Укажите HTTP(S)-адрес gateway, например http://localhost:8079&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L39](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L39) | <code>        this.baseUrl = normalized;</code> | Сохраняет полученную зависимость или значение в поле `baseUrl` объекта. |
| [L40](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L40) | <code>        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();</code> | Сохраняет полученную зависимость или значение в поле `client` объекта. |
| [L41](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L41) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L43](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L43) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L44](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L44) | <code>     * Выполняет вход и принимает сеанс только для роли сотрудника.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L45](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L45) | <code>     * @param phone логин сотрудника, обычно {@code staff}</code> | JavaDoc описывает назначение входного параметра. |
| [L46](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L46) | <code>     * @param password пароль сотрудника</code> | JavaDoc описывает назначение входного параметра. |
| [L47](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L47) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L48](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L48) | <code>    void login(String phone, String password) {</code> | Объявляет метод `login`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L49](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L49) | <code>        token = null;</code> | Обновляет `token` результатом выражения справа. |
| [L50](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L50) | <code>        ObjectNode body = mapper.createObjectNode().put(&quot;phone&quot;, phone).put(&quot;password&quot;, password);</code> | Присваивает вычисленное значение переменной или полю. |
| [L51](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L51) | <code>        JsonNode response = exchange(&quot;POST&quot;, &quot;/api/v1/auth/login&quot;, body, false);</code> | Присваивает вычисленное значение переменной или полю. |
| [L52](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L52) | <code>        if (!&quot;STAFF&quot;.equals(response.path(&quot;role&quot;).asText()))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L53](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L53) | <code>            throw new ApiException(403, &quot;Для консоли требуется учётная запись сотрудника (STAFF)&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L54](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L54) | <code>        String received = response.path(&quot;accessToken&quot;).asText(&quot;&quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L55](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L55) | <code>        if (received.isBlank()) throw new IllegalStateException(&quot;Сервис входа не вернул токен&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L56](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L56) | <code>        token = received;</code> | Обновляет `token` результатом выражения справа. |
| [L57](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L57) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L59](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L59) | <code>    JsonNode customers() { return get(&quot;/api/v1/customers&quot;); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L60](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L60) | <code>    JsonNode customer(String id) { return get(&quot;/api/v1/customers/&quot; + segment(id)); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L61](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L61) | <code>    JsonNode devices(String customerId) { return get(&quot;/api/v1/customers/&quot; + segment(customerId) + &quot;/devices&quot;); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L62](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L62) | <code>    JsonNode services() { return get(&quot;/api/v1/services&quot;); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L63](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L63) | <code>    JsonNode branches() { return get(&quot;/api/v1/branches&quot;); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L64](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L64) | <code>    JsonNode slots(String branchId, LocalDate date) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L65](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L65) | <code>        return get(&quot;/api/v1/schedule/slots?branchId=&quot; + query(branchId) + &quot;&amp;date=&quot; + date);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L66](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L66) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L67](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L67) | <code>    JsonNode requests() { return get(&quot;/api/v1/requests/all&quot;); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L68](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L68) | <code>    JsonNode request(String id) { return get(&quot;/api/v1/requests/&quot; + segment(id)); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L69](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L69) | <code>    JsonNode invoices() { return get(&quot;/api/v1/payments/invoices&quot;); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L70](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L70) | <code>    JsonNode invoice(String id) { return get(&quot;/api/v1/payments/invoices/&quot; + segment(id)); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L71](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L71) | <code>    JsonNode notifications(String customerId) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L72](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L72) | <code>        return get(&quot;/api/v1/notifications?customerId=&quot; + query(customerId));</code> | Возвращает результат указанного выражения из текущего метода. |
| [L73](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L73) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L75](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L75) | <code>    /** Обновляет статус заявки через защищённый маршрут сотрудника. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L76](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L76) | <code>    JsonNode changeStatus(String requestId, String status) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L77](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L77) | <code>        ObjectNode body = mapper.createObjectNode().put(&quot;status&quot;, status);</code> | Присваивает вычисленное значение переменной или полю. |
| [L78](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L78) | <code>        return exchange(&quot;PATCH&quot;, &quot;/api/v1/requests/&quot; + segment(requestId) + &quot;/status&quot;, body, true);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L79](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L79) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L81](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L81) | <code>    /** Создаёт счёт на завершённую заявку с суммами в копейках. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L82](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L82) | <code>    JsonNode createInvoice(String requestId, String customerId, long laborCents, long partsCents) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L83](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L83) | <code>        ObjectNode body = mapper.createObjectNode().put(&quot;requestId&quot;, requestId)</code> | Присваивает вычисленное значение переменной или полю. |
| [L84](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L84) | <code>                .put(&quot;customerId&quot;, customerId).put(&quot;laborCents&quot;, laborCents).put(&quot;partsCents&quot;, partsCents);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L85](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L85) | <code>        return exchange(&quot;POST&quot;, &quot;/api/v1/payments/invoices&quot;, body, true);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L86](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L86) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L88](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L88) | <code>    /** Инициирует оплату существующего счёта после подтверждения в меню. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L89](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L89) | <code>    JsonNode payInvoice(String id) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L90](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L90) | <code>        return exchange(&quot;POST&quot;, &quot;/api/v1/payments/invoices/&quot; + segment(id) + &quot;/pay&quot;, null, true);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L91](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L91) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L93](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L93) | <code>    private JsonNode get(String path) { return exchange(&quot;GET&quot;, path, null, true); }</code> | Объявляет внутренний метод `get` для использования внутри этого типа. |
| [L95](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L95) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L96](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L96) | <code>     * Выполняет запрос, передаёт токен и переводит HTTP-ошибку в читаемое исключение.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L97](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L97) | <code>     * Пароль и токен никогда не добавляются в текст исключения.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L98](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L98) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L99](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L99) | <code>    private JsonNode exchange(String method, String path, JsonNode body, boolean authenticated) {</code> | Объявляет внутренний метод `exchange` для использования внутри этого типа. |
| [L100](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L100) | <code>        if (authenticated &amp;&amp; token == null) throw new IllegalStateException(&quot;Сначала выполните вход&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L101](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L101) | <code>        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))</code> | Присваивает вычисленное значение переменной или полю. |
| [L102](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L102) | <code>                .timeout(Duration.ofSeconds(8));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L103](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L103) | <code>        if (authenticated) request.header(&quot;Authorization&quot;, &quot;Bearer &quot; + token);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L104](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L104) | <code>        String json;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L105](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L105) | <code>        try { json = body == null ? null : mapper.writeValueAsString(body); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L106](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L106) | <code>        catch (Exception error) { throw new IllegalStateException(&quot;Не удалось сформировать JSON&quot;, error); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L107](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L107) | <code>        if (json != null) request.header(&quot;Content-Type&quot;, &quot;application/json&quot;);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L108](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L108) | <code>        request.method(method, json == null ? HttpRequest.BodyPublishers.noBody()</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L109](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L109) | <code>                : HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L110](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L110) | <code>        HttpResponse&lt;String&gt; response;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L111](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L111) | <code>        try { response = client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L112](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L112) | <code>        catch (InterruptedException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L113](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L113) | <code>            Thread.currentThread().interrupt();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L114](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L114) | <code>            throw new IllegalStateException(&quot;HTTP-запрос прерван&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L115](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L115) | <code>        } catch (IOException error) { throw new IllegalStateException(&quot;Gateway недоступен: &quot; + error.getMessage(), error); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L116](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L116) | <code>        if (response.statusCode() &gt;= 400)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L117](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L117) | <code>            throw new ApiException(response.statusCode(), errorMessage(response.body()));</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L118](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L118) | <code>        if (response.body().isBlank()) return mapper.nullNode();</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L119](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L119) | <code>        try { return mapper.readTree(response.body()); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L120](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L120) | <code>        catch (Exception error) { throw new IllegalStateException(&quot;Сервис вернул неверный JSON&quot;, error); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L121](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L121) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L123](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L123) | <code>    private String errorMessage(String body) {</code> | Объявляет внутренний метод `errorMessage` для использования внутри этого типа. |
| [L124](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L124) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L125](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L125) | <code>            JsonNode error = mapper.readTree(body);</code> | Присваивает вычисленное значение переменной или полю. |
| [L126](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L126) | <code>            for (String field : new String[] {&quot;detail&quot;, &quot;message&quot;, &quot;error&quot;, &quot;title&quot;}) {</code> | Перебирает элементы выборки или коллекции по одному. |
| [L127](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L127) | <code>                String value = error.path(field).asText(&quot;&quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L128](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L128) | <code>                if (!value.isBlank()) return value;</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L129](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L129) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L130](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L130) | <code>        } catch (Exception ignored) { /* Пустое или не-JSON тело: достаточно HTTP-кода. */ }</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L131](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L131) | <code>        return &quot;Запрос отклонён сервисом&quot;;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L132](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L132) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L134](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L134) | <code>    private static String segment(String value) {</code> | Объявляет внутренний метод `segment` для использования внутри этого типа. |
| [L135](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L135) | <code>        if (value == null &#124;&#124; !value.matches(&quot;[A-Za-z0-9_-]+&quot;))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L136](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L136) | <code>            throw new IllegalArgumentException(&quot;ID должен содержать только буквы, цифры, &#x27;-&#x27; или &#x27;_&#x27;&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L137](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L137) | <code>        return value;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L138](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L138) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L140](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L140) | <code>    private static String query(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }</code> | Объявляет внутренний метод `query` для использования внутри этого типа. |
| [L142](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L142) | <code>    /** HTTP-ошибка зависимого API с кодом без секретов запроса. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L143](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L143) | <code>    static final class ApiException extends RuntimeException {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L144](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L144) | <code>        private final int status;</code> | Объявляет внутреннее поле `status`; его тип и начальное значение указаны слева и справа. |
| [L145](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L145) | <code>        ApiException(int status, String message) { super(&quot;HTTP &quot; + status + &quot;: &quot; + message); this.status = status; }</code> | Присваивает вычисленное значение переменной или полю. |
| [L146](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L146) | <code>        int status() { return status; }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L147](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L147) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L148](admin-cli/src/main/java/ru/techfix/admin/AdminApi.java#L148) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java</code> — 28 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L1) | <code>package ru.techfix.admin;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L3) | <code>import java.io.BufferedReader;</code> | Подключает `BufferedReader` для вызова или проверки ниже. |
| [L4](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L4) | <code>import java.io.InputStreamReader;</code> | Подключает `InputStreamReader` для вызова или проверки ниже. |
| [L5](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L5) | <code>import java.io.PrintStream;</code> | Подключает `PrintStream` для вызова или проверки ниже. |
| [L6](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L6) | <code>import java.nio.charset.StandardCharsets;</code> | Подключает `StandardCharsets` для вызова или проверки ниже. |
| [L8](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L8) | <code>/**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L9](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L9) | <code> * Точка входа консоли сотрудника для работы с запущенным TechFix API.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L10](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L10) | <code> * Приложение не открывает собственный HTTP-порт и не обращается к базе напрямую:</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L11](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L11) | <code> * все действия проходят через gateway и те же проверки прав, что у других клиентов.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L12](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L12) | <code> */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L13](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L13) | <code>public final class AdminCliApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L14](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L14) | <code>    private AdminCliApplication() {}</code> | Объявляет внутренний метод `AdminCliApplication` для использования внутри этого типа. |
| [L16](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L16) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L17](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L17) | <code>     * Создаёт HTTP-клиент и запускает интерактивное меню.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L18](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L18) | <code>     * Первый аргумент задаёт адрес gateway; иначе используется переменная</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L19](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L19) | <code>     * {@code TECHFIX_API_URL} или локальный порт 8079.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L20](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L20) | <code>     * @param args необязательный адрес gateway</code> | JavaDoc описывает назначение входного параметра. |
| [L21](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L21) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L22](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L22) | <code>    public static void main(String[] args) {</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L23](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L23) | <code>        String url = args.length &gt; 0 ? args[0]</code> | Присваивает вычисленное значение переменной или полю. |
| [L24](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L24) | <code>                : System.getenv().getOrDefault(&quot;TECHFIX_API_URL&quot;, &quot;http://localhost:8079&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L25](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L25) | <code>        AdminApi api = new AdminApi(url);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L26](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L26) | <code>        AdminConsole console = new AdminConsole(api,</code> | Создаёт объект и присваивает его переменной или полю. |
| [L27](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L27) | <code>                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L28](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L28) | <code>                new PrintStream(System.out, true, StandardCharsets.UTF_8), System.console());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L29](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L29) | <code>        console.run();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L30](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L30) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L31](admin-cli/src/main/java/ru/techfix/admin/AdminCliApplication.java#L31) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java</code> — 199 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L1) | <code>package ru.techfix.admin;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L3) | <code>import java.io.BufferedReader;</code> | Подключает `BufferedReader` для вызова или проверки ниже. |
| [L4](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L4) | <code>import java.io.Console;</code> | Подключает `Console` для вызова или проверки ниже. |
| [L5](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L5) | <code>import java.io.IOException;</code> | Подключает `IOException` для вызова или проверки ниже. |
| [L6](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L6) | <code>import java.io.PrintStream;</code> | Подключает `PrintStream` для вызова или проверки ниже. |
| [L7](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L7) | <code>import java.math.BigDecimal;</code> | Подключает `BigDecimal` для вызова или проверки ниже. |
| [L8](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L8) | <code>import java.math.RoundingMode;</code> | Подключает `RoundingMode` для вызова или проверки ниже. |
| [L9](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L9) | <code>import java.time.LocalDate;</code> | Подключает `LocalDate` для дат и времени. |
| [L10](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L10) | <code>import java.time.format.DateTimeParseException;</code> | Подключает `DateTimeParseException` для дат и времени. |
| [L11](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L11) | <code>import tools.jackson.databind.JsonNode;</code> | Подключает `JsonNode` для вызова или проверки ниже. |
| [L13](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L13) | <code>/**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L14](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L14) | <code> * Интерактивное текстовое меню сотрудника сервисного центра.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L15](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L15) | <code> * Ввод, вывод и HTTP-клиент передаются в конструктор: меню можно проверять</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L16](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L16) | <code> * без реального терминала, а пароль скрывается, если доступен системный Console.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L17](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L17) | <code> */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L18](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L18) | <code>final class AdminConsole {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L19](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L19) | <code>    private final AdminApi api;</code> | Объявляет внутреннее поле `api`; его тип и начальное значение указаны слева и справа. |
| [L20](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L20) | <code>    private final BufferedReader input;</code> | Объявляет внутреннее поле `input`; его тип и начальное значение указаны слева и справа. |
| [L21](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L21) | <code>    private final PrintStream out;</code> | Объявляет внутреннее поле `out`; его тип и начальное значение указаны слева и справа. |
| [L22](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L22) | <code>    private final Console terminal;</code> | Объявляет внутреннее поле `terminal`; его тип и начальное значение указаны слева и справа. |
| [L24](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L24) | <code>    AdminConsole(AdminApi api, BufferedReader input, PrintStream out, Console terminal) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L25](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L25) | <code>        this.api = api; this.input = input; this.out = out; this.terminal = terminal;</code> | Сохраняет полученную зависимость или значение в поле `api` объекта. |
| [L26](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L26) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L28](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L28) | <code>    /** Запрашивает вход, затем выполняет выбранные действия до команды выхода или EOF. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L29](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L29) | <code>    void run() {</code> | Объявляет метод `run`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L30](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L30) | <code>        out.println(&quot;TechFix — консоль сотрудника&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L31](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L31) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L32](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L32) | <code>            authenticate();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L33](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L33) | <code>            while (true) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L34](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L34) | <code>                menu();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L35](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L35) | <code>                String choice = ask(&quot;Действие: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L36](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L36) | <code>                if (choice.equals(&quot;0&quot;)) { out.println(&quot;До свидания.&quot;); return; }</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L37](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L37) | <code>                try { execute(choice); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L38](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L38) | <code>                catch (AdminApi.ApiException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L39](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L39) | <code>                    out.println(&quot;Ошибка: &quot; + error.getMessage());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L40](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L40) | <code>                    if (error.status() == 401) {</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L41](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L41) | <code>                        out.println(&quot;Сеанс завершён. Войдите снова.&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L42](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L42) | <code>                        authenticate();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L43](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L43) | <code>                    }</code> | Закрывает предыдущий блок кода. |
| [L44](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L44) | <code>                } catch (IllegalArgumentException &#124; IllegalStateException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L45](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L45) | <code>                    out.println(&quot;Ошибка: &quot; + error.getMessage());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L46](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L46) | <code>                }</code> | Закрывает предыдущий блок кода. |
| [L47](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L47) | <code>                out.println();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L48](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L48) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L49](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L49) | <code>        } catch (EndOfInput ignored) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L50](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L50) | <code>            out.println(&quot;\nВвод завершён.&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L51](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L51) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L52](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L52) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L54](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L54) | <code>    private void authenticate() {</code> | Объявляет внутренний метод `authenticate` для использования внутри этого типа. |
| [L55](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L55) | <code>        while (true) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L56](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L56) | <code>            String phone = ask(&quot;Логин сотрудника [staff]: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L57](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L57) | <code>            if (phone.isBlank()) phone = &quot;staff&quot;;</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L58](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L58) | <code>            String password = password();</code> | Присваивает вычисленное значение переменной или полю. |
| [L59](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L59) | <code>            try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L60](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L60) | <code>                api.login(phone, password);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L61](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L61) | <code>                out.println(&quot;Вход выполнен.\n&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L62](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L62) | <code>                return;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L63](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L63) | <code>            } catch (AdminApi.ApiException &#124; IllegalStateException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L64](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L64) | <code>                out.println(&quot;Ошибка входа: &quot; + error.getMessage());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L65](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L65) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L66](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L66) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L67](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L67) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L69](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L69) | <code>    private void menu() {</code> | Объявляет внутренний метод `menu` для использования внутри этого типа. |
| [L70](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L70) | <code>        out.println(&quot;1  Клиенты                  2  Профиль и устройства&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L71](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L71) | <code>        out.println(&quot;3  Каталог и филиалы        4  Свободные интервалы&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L72](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L72) | <code>        out.println(&quot;5  Все заявки               6  Заявка по ID&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L73](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L73) | <code>        out.println(&quot;7  Изменить статус          8  Все счета&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L74](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L74) | <code>        out.println(&quot;9  Выставить счёт          10  Счёт по ID&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L75](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L75) | <code>        out.println(&quot;11 Уведомления клиента     12  Оплатить счёт&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L76](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L76) | <code>        out.println(&quot;0  Выход&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L77](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L77) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L79](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L79) | <code>    /** Вызывает только маршруты, доступные роли STAFF, и печатает результат. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L80](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L80) | <code>    private void execute(String choice) {</code> | Объявляет внутренний метод `execute` для использования внутри этого типа. |
| [L81](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L81) | <code>        switch (choice) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L82](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L82) | <code>            case &quot;1&quot; -&gt; printRows(api.customers(), &quot;id&quot;, &quot;name&quot;, &quot;phone&quot;, &quot;balance&quot;);</code> | Задаёт правило для данного варианта состояния в switch. |
| [L83](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L83) | <code>            case &quot;2&quot; -&gt; {</code> | Задаёт правило для данного варианта состояния в switch. |
| [L84](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L84) | <code>                String id = required(&quot;ID клиента: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L85](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L85) | <code>                print(api.customer(id));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L86](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L86) | <code>                out.println(&quot;Устройства:&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L87](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L87) | <code>                printRows(api.devices(id), &quot;id&quot;, &quot;model&quot;, &quot;serial&quot;, &quot;primary&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L88](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L88) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L89](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L89) | <code>            case &quot;3&quot; -&gt; {</code> | Задаёт правило для данного варианта состояния в switch. |
| [L90](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L90) | <code>                out.println(&quot;Услуги:&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L91](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L91) | <code>                printRows(api.services(), &quot;id&quot;, &quot;name&quot;, &quot;priceFrom&quot;, &quot;description&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L92](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L92) | <code>                out.println(&quot;Филиалы:&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L93](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L93) | <code>                printRows(api.branches(), &quot;id&quot;, &quot;name&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L94](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L94) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L95](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L95) | <code>            case &quot;4&quot; -&gt; {</code> | Задаёт правило для данного варианта состояния в switch. |
| [L96](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L96) | <code>                String branch = required(&quot;ID филиала: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L97](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L97) | <code>                LocalDate date;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L98](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L98) | <code>                try { date = LocalDate.parse(required(&quot;Дата (ГГГГ-ММ-ДД): &quot;)); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L99](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L99) | <code>                catch (DateTimeParseException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L100](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L100) | <code>                    throw new IllegalArgumentException(&quot;Дата должна иметь формат ГГГГ-ММ-ДД&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L101](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L101) | <code>                }</code> | Закрывает предыдущий блок кода. |
| [L102](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L102) | <code>                printRows(api.slots(branch, date), &quot;masterId&quot;, &quot;visitAt&quot;, &quot;available&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L103](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L103) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L104](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L104) | <code>            case &quot;5&quot; -&gt; printRows(api.requests(), &quot;id&quot;, &quot;customerId&quot;, &quot;deviceModel&quot;, &quot;serviceName&quot;,</code> | Задаёт правило для данного варианта состояния в switch. |
| [L105](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L105) | <code>                    &quot;branchName&quot;, &quot;visitAt&quot;, &quot;status&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L106](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L106) | <code>            case &quot;6&quot; -&gt; print(api.request(required(&quot;ID заявки: &quot;)));</code> | Задаёт правило для данного варианта состояния в switch. |
| [L107](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L107) | <code>            case &quot;7&quot; -&gt; changeStatus();</code> | Задаёт правило для данного варианта состояния в switch. |
| [L108](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L108) | <code>            case &quot;8&quot; -&gt; printRows(api.invoices(), &quot;id&quot;, &quot;requestId&quot;, &quot;customerId&quot;, &quot;amountCents&quot;, &quot;status&quot;);</code> | Задаёт правило для данного варианта состояния в switch. |
| [L109](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L109) | <code>            case &quot;9&quot; -&gt; createInvoice();</code> | Задаёт правило для данного варианта состояния в switch. |
| [L110](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L110) | <code>            case &quot;10&quot; -&gt; print(api.invoice(required(&quot;ID счёта: &quot;)));</code> | Задаёт правило для данного варианта состояния в switch. |
| [L111](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L111) | <code>            case &quot;11&quot; -&gt; printRows(api.notifications(required(&quot;ID клиента: &quot;)),</code> | Задаёт правило для данного варианта состояния в switch. |
| [L112](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L112) | <code>                    &quot;id&quot;, &quot;requestId&quot;, &quot;type&quot;, &quot;message&quot;, &quot;status&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L113](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L113) | <code>            case &quot;12&quot; -&gt; payInvoice();</code> | Задаёт правило для данного варианта состояния в switch. |
| [L114](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L114) | <code>            default -&gt; out.println(&quot;Неизвестная команда. Выберите номер из меню.&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L115](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L115) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L116](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L116) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L118](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L118) | <code>    private void changeStatus() {</code> | Объявляет внутренний метод `changeStatus` для использования внутри этого типа. |
| [L119](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L119) | <code>        String id = required(&quot;ID заявки: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L120](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L120) | <code>        String current = api.request(id).path(&quot;status&quot;).asText();</code> | Присваивает вычисленное значение переменной или полю. |
| [L121](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L121) | <code>        out.println(&quot;Текущий статус: &quot; + current);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L122](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L122) | <code>        String target = switch (current) {</code> | Присваивает вычисленное значение переменной или полю. |
| [L123](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L123) | <code>            case &quot;CONFIRMED&quot; -&gt; switch (required(&quot;1 — IN_PROGRESS, 2 — CANCELLED: &quot;)) {</code> | Задаёт правило для данного варианта состояния в switch. |
| [L124](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L124) | <code>                case &quot;1&quot; -&gt; &quot;IN_PROGRESS&quot;;</code> | Задаёт правило для данного варианта состояния в switch. |
| [L125](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L125) | <code>                case &quot;2&quot; -&gt; &quot;CANCELLED&quot;;</code> | Задаёт правило для данного варианта состояния в switch. |
| [L126](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L126) | <code>                default -&gt; throw new IllegalArgumentException(&quot;Выберите 1 или 2&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L127](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L127) | <code>            };</code> | Закрывает предыдущий блок кода. |
| [L128](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L128) | <code>            case &quot;IN_PROGRESS&quot; -&gt; &quot;DONE&quot;;</code> | Задаёт правило для данного варианта состояния в switch. |
| [L129](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L129) | <code>            default -&gt; throw new IllegalArgumentException(&quot;Заявка уже закрыта&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L130](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L130) | <code>        };</code> | Закрывает предыдущий блок кода. |
| [L131](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L131) | <code>        if (&quot;DONE&quot;.equals(target)) out.println(&quot;Заявка будет завершена.&quot;);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L132](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L132) | <code>        print(api.changeStatus(id, target));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L133](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L133) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L135](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L135) | <code>    private void createInvoice() {</code> | Объявляет внутренний метод `createInvoice` для использования внутри этого типа. |
| [L136](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L136) | <code>        String requestId = required(&quot;ID завершённой заявки: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L137](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L137) | <code>        JsonNode request = api.request(requestId);</code> | Присваивает вычисленное значение переменной или полю. |
| [L138](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L138) | <code>        if (!&quot;DONE&quot;.equals(request.path(&quot;status&quot;).asText()))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L139](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L139) | <code>            throw new IllegalArgumentException(&quot;Счёт можно выставить только для заявки DONE&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L140](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L140) | <code>        String customerId = request.path(&quot;customerId&quot;).asText();</code> | Присваивает вычисленное значение переменной или полю. |
| [L141](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L141) | <code>        out.println(&quot;Клиент: &quot; + customerId);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L142](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L142) | <code>        long labor = moneyCents(required(&quot;Стоимость работы, ₽: &quot;), false);</code> | Присваивает вычисленное значение переменной или полю. |
| [L143](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L143) | <code>        long parts = moneyCents(required(&quot;Стоимость запчастей, ₽: &quot;), true);</code> | Присваивает вычисленное значение переменной или полю. |
| [L144](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L144) | <code>        print(api.createInvoice(requestId, customerId, labor, parts));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L145](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L145) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L147](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L147) | <code>    private void payInvoice() {</code> | Объявляет внутренний метод `payInvoice` для использования внутри этого типа. |
| [L148](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L148) | <code>        String id = required(&quot;ID счёта: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L149](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L149) | <code>        JsonNode invoice = api.invoice(id);</code> | Присваивает вычисленное значение переменной или полю. |
| [L150](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L150) | <code>        print(invoice);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L151](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L151) | <code>        if (&quot;PAID&quot;.equals(invoice.path(&quot;status&quot;).asText())) {</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L152](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L152) | <code>            out.println(&quot;Счёт уже оплачен.&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L153](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L153) | <code>            return;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L154](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L154) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L155](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L155) | <code>        if (!&quot;ДА&quot;.equals(ask(&quot;Инициировать оплату у настроенного провайдера? Введите ДА: &quot;))) {</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L156](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L156) | <code>            out.println(&quot;Оплата отменена.&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L157](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L157) | <code>            return;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L158](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L158) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L159](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L159) | <code>        print(api.payInvoice(id));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L160](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L160) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L162](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L162) | <code>    /** Преобразует введённую сумму рублей в целое количество копеек без округления. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L163](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L163) | <code>    static long moneyCents(String value, boolean allowZero) {</code> | Объявляет метод `moneyCents`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L164](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L164) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L165](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L165) | <code>            long cents = new BigDecimal(value.replace(&#x27;,&#x27;, &#x27;.&#x27;)).setScale(2, RoundingMode.UNNECESSARY)</code> | Создаёт объект и присваивает его переменной или полю. |
| [L166](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L166) | <code>                    .movePointRight(2).longValueExact();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L167](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L167) | <code>            if (cents &lt; 0 &#124;&#124; (!allowZero &amp;&amp; cents == 0))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L168](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L168) | <code>                throw new IllegalArgumentException(&quot;Стоимость должна быть положительной; запчасти могут стоить 0 ₽&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L169](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L169) | <code>            return cents;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L170](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L170) | <code>        } catch (NumberFormatException &#124; ArithmeticException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L171](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L171) | <code>            throw new IllegalArgumentException(&quot;Введите неотрицательную сумму с точностью до копейки&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L172](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L172) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L173](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L173) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L175](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L175) | <code>    private void printRows(JsonNode rows, String... fields) {</code> | Объявляет внутренний метод `printRows` для использования внутри этого типа. |
| [L176](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L176) | <code>        if (!rows.isArray() &#124;&#124; rows.isEmpty()) { out.println(&quot;Записей нет.&quot;); return; }</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L177](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L177) | <code>        for (JsonNode row : rows) {</code> | Перебирает элементы выборки или коллекции по одному. |
| [L178](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L178) | <code>            StringBuilder line = new StringBuilder();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L179](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L179) | <code>            for (String field : fields) {</code> | Перебирает элементы выборки или коллекции по одному. |
| [L180](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L180) | <code>                if (!line.isEmpty()) line.append(&quot; &#124; &quot;);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L181](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L181) | <code>                line.append(field).append(&quot;: &quot;).append(row.path(field).asText(&quot;—&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L182](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L182) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L183](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L183) | <code>            out.println(line);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L184](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L184) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L185](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L185) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L187](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L187) | <code>    private void print(JsonNode value) { out.println(value.toPrettyString()); }</code> | Объявляет внутренний метод `print` для использования внутри этого типа. |
| [L189](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L189) | <code>    private String required(String prompt) {</code> | Объявляет внутренний метод `required` для использования внутри этого типа. |
| [L190](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L190) | <code>        String value = ask(prompt).strip();</code> | Присваивает вычисленное значение переменной или полю. |
| [L191](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L191) | <code>        if (value.isEmpty()) throw new IllegalArgumentException(&quot;Поле обязательно&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L192](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L192) | <code>        return value;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L193](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L193) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L195](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L195) | <code>    private String password() {</code> | Объявляет внутренний метод `password` для использования внутри этого типа. |
| [L196](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L196) | <code>        if (terminal != null) {</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L197](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L197) | <code>            char[] chars = terminal.readPassword(&quot;Пароль: &quot;);</code> | Присваивает вычисленное значение переменной или полю. |
| [L198](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L198) | <code>            if (chars == null) throw new EndOfInput();</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L199](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L199) | <code>            try { return new String(chars); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L200](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L200) | <code>            finally { java.util.Arrays.fill(chars, &#x27;\0&#x27;); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L201](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L201) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L202](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L202) | <code>        return ask(&quot;Пароль (ввод виден): &quot;);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L203](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L203) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L205](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L205) | <code>    private String ask(String prompt) {</code> | Объявляет внутренний метод `ask` для использования внутри этого типа. |
| [L206](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L206) | <code>        out.print(prompt);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L207](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L207) | <code>        out.flush();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L208](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L208) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L209](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L209) | <code>            String value = input.readLine();</code> | Присваивает вычисленное значение переменной или полю. |
| [L210](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L210) | <code>            if (value == null) throw new EndOfInput();</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L211](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L211) | <code>            return value;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L212](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L212) | <code>        } catch (IOException error) { throw new IllegalStateException(&quot;Ошибка чтения консоли&quot;, error); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L213](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L213) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L215](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L215) | <code>    private static final class EndOfInput extends RuntimeException {}</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L216](admin-cli/src/main/java/ru/techfix/admin/AdminConsole.java#L216) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java</code> — 91 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L1) | <code>package ru.techfix.admin;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L3) | <code>import com.sun.net.httpserver.HttpExchange;</code> | Подключает `HttpExchange` для вызова или проверки ниже. |
| [L4](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L4) | <code>import com.sun.net.httpserver.HttpServer;</code> | Подключает `HttpServer` для вызова или проверки ниже. |
| [L5](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L5) | <code>import java.io.BufferedReader;</code> | Подключает `BufferedReader` для вызова или проверки ниже. |
| [L6](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L6) | <code>import java.io.ByteArrayOutputStream;</code> | Подключает `ByteArrayOutputStream` для вызова или проверки ниже. |
| [L7](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L7) | <code>import java.io.PrintStream;</code> | Подключает `PrintStream` для вызова или проверки ниже. |
| [L8](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L8) | <code>import java.io.StringReader;</code> | Подключает `StringReader` для вызова или проверки ниже. |
| [L9](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L9) | <code>import java.net.InetSocketAddress;</code> | Подключает `InetSocketAddress` для вызова или проверки ниже. |
| [L10](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L10) | <code>import java.nio.charset.StandardCharsets;</code> | Подключает `StandardCharsets` для вызова или проверки ниже. |
| [L11](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L11) | <code>import java.util.concurrent.atomic.AtomicReference;</code> | Подключает `AtomicReference` для коллекций и служебных Java-типов. |
| [L12](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L12) | <code>import org.junit.jupiter.api.AfterEach;</code> | Подключает `AfterEach` для вызова или проверки ниже. |
| [L13](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L13) | <code>import org.junit.jupiter.api.BeforeEach;</code> | Подключает `BeforeEach` для вызова или проверки ниже. |
| [L14](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L14) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L15](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L15) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L17](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L17) | <code>/** Проверяет реальный HTTP-обмен и сценарий интерактивного меню без backend-процессов. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L18](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L18) | <code>class AdminCliTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L19](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L19) | <code>    private HttpServer server;</code> | Объявляет внутреннее поле `server`; его тип и начальное значение указаны слева и справа. |
| [L20](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L20) | <code>    private String baseUrl;</code> | Объявляет внутреннее поле `baseUrl`; его тип и начальное значение указаны слева и справа. |
| [L21](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L21) | <code>    private final AtomicReference&lt;String&gt; authorization = new AtomicReference&lt;&gt;();</code> | Объявляет внутреннее поле `authorization`; его тип и начальное значение указаны слева и справа. |
| [L22](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L22) | <code>    private final AtomicReference&lt;String&gt; requestBody = new AtomicReference&lt;&gt;();</code> | Объявляет внутреннее поле `requestBody`; его тип и начальное значение указаны слева и справа. |
| [L24](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L24) | <code>    @BeforeEach void startServer() throws Exception {</code> | JUnit выполняет подготовку перед каждым тестовым методом. |
| [L25](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L25) | <code>        server = HttpServer.create(new InetSocketAddress(&quot;127.0.0.1&quot;, 0), 0);</code> | Обновляет `server` результатом выражения справа. |
| [L26](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L26) | <code>        baseUrl = &quot;http://127.0.0.1:&quot; + server.getAddress().getPort();</code> | Обновляет `baseUrl` результатом выражения справа. |
| [L27](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L27) | <code>        server.createContext(&quot;/api/v1/auth/login&quot;, exchange -&gt; {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L28](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L28) | <code>            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L29](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L29) | <code>            send(exchange, 200, body.contains(&quot;customer&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L30](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L30) | <code>                    ? &quot;{\&quot;role\&quot;:\&quot;CUSTOMER\&quot;,\&quot;accessToken\&quot;:\&quot;customer-token\&quot;}&quot;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L31](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L31) | <code>                    : &quot;{\&quot;role\&quot;:\&quot;STAFF\&quot;,\&quot;accessToken\&quot;:\&quot;staff-token\&quot;}&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L32](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L32) | <code>        });</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L33](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L33) | <code>        server.createContext(&quot;/api/v1/customers&quot;, exchange -&gt; {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L34](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L34) | <code>            authorization.set(exchange.getRequestHeaders().getFirst(&quot;Authorization&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L35](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L35) | <code>            send(exchange, 200, &quot;[{\&quot;id\&quot;:\&quot;demo\&quot;,\&quot;name\&quot;:\&quot;Сергей Иванов\&quot;}]&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L36](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L36) | <code>        });</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L37](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L37) | <code>        server.createContext(&quot;/api/v1/requests/r1/status&quot;, exchange -&gt; {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L38](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L38) | <code>            authorization.set(exchange.getRequestHeaders().getFirst(&quot;Authorization&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L39](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L39) | <code>            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L40](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L40) | <code>            send(exchange, 200, &quot;{\&quot;id\&quot;:\&quot;r1\&quot;,\&quot;status\&quot;:\&quot;IN_PROGRESS\&quot;}&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L41](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L41) | <code>        });</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L42](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L42) | <code>        server.createContext(&quot;/api/v1/payments/invoices&quot;, exchange -&gt; {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L43](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L43) | <code>            authorization.set(exchange.getRequestHeaders().getFirst(&quot;Authorization&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L44](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L44) | <code>            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L45](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L45) | <code>            send(exchange, 200, &quot;{\&quot;id\&quot;:\&quot;invoice-1\&quot;,\&quot;amountCents\&quot;:420000}&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L46](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L46) | <code>        });</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L47](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L47) | <code>        server.start();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L48](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L48) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L50](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L50) | <code>    @AfterEach void stopServer() { server.stop(0); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L52](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L52) | <code>    @Test void staffLoginCarriesTokenAndSendsStructuredCommands() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L53](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L53) | <code>        AdminApi api = new AdminApi(baseUrl);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L54](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L54) | <code>        assertEquals(&quot;demo&quot;, apiAfterLogin(api).path(0).path(&quot;id&quot;).asText());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L55](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L55) | <code>        assertEquals(&quot;Bearer staff-token&quot;, authorization.get());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L56](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L56) | <code>        assertEquals(&quot;IN_PROGRESS&quot;, api.changeStatus(&quot;r1&quot;, &quot;IN_PROGRESS&quot;).path(&quot;status&quot;).asText());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L57](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L57) | <code>        assertTrue(requestBody.get().contains(&quot;\&quot;status\&quot;:\&quot;IN_PROGRESS\&quot;&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L58](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L58) | <code>        assertEquals(420000, api.createInvoice(&quot;r1&quot;, &quot;demo&quot;, 400000, 20000)</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L59](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L59) | <code>                .path(&quot;amountCents&quot;).asLong());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L60](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L60) | <code>        assertTrue(requestBody.get().contains(&quot;\&quot;partsCents\&quot;:20000&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L61](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L61) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L63](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L63) | <code>    private tools.jackson.databind.JsonNode apiAfterLogin(AdminApi api) {</code> | Объявляет внутренний метод `apiAfterLogin` для использования внутри этого типа. |
| [L64](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L64) | <code>        api.login(&quot;staff&quot;, &quot;secret-pass&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L65](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L65) | <code>        return api.customers();</code> | Возвращает результат указанного выражения из текущего метода. |
| [L66](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L66) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L68](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L68) | <code>    @Test void customerRoleCannotOpenAdminSession() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L69](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L69) | <code>        AdminApi api = new AdminApi(baseUrl);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L70](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L70) | <code>        AdminApi.ApiException error = assertThrows(AdminApi.ApiException.class,</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L71](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L71) | <code>                () -&gt; api.login(&quot;customer&quot;, &quot;secret-pass&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L72](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L72) | <code>        assertEquals(403, error.status());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L73](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L73) | <code>        assertThrows(IllegalStateException.class, api::customers);</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L74](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L74) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L76](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L76) | <code>    @Test void interactiveMenuListsCustomersAndExits() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L77](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L77) | <code>        AdminApi api = new AdminApi(baseUrl);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L78](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L78) | <code>        ByteArrayOutputStream bytes = new ByteArrayOutputStream();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L79](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L79) | <code>        AdminConsole console = new AdminConsole(api,</code> | Создаёт объект и присваивает его переменной или полю. |
| [L80](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L80) | <code>                new BufferedReader(new StringReader(&quot;staff\nsecret-pass\n1\n0\n&quot;)),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L81](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L81) | <code>                new PrintStream(bytes, true, StandardCharsets.UTF_8), null);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L82](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L82) | <code>        console.run();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L83](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L83) | <code>        String output = bytes.toString(StandardCharsets.UTF_8);</code> | Присваивает вычисленное значение переменной или полю. |
| [L84](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L84) | <code>        assertTrue(output.contains(&quot;Сергей Иванов&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L85](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L85) | <code>        assertTrue(output.contains(&quot;До свидания&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L86](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L86) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L88](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L88) | <code>    @Test void rublesConvertToExactKopecks() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L89](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L89) | <code>        assertEquals(420000, AdminConsole.moneyCents(&quot;4 200,00&quot;.replace(&quot; &quot;, &quot;&quot;), false));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L90](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L90) | <code>        assertEquals(0, AdminConsole.moneyCents(&quot;0&quot;, true));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L91](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L91) | <code>        assertThrows(IllegalArgumentException.class, () -&gt; AdminConsole.moneyCents(&quot;0&quot;, false));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L92](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L92) | <code>        assertThrows(IllegalArgumentException.class, () -&gt; AdminConsole.moneyCents(&quot;1.001&quot;, false));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L93](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L93) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L95](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L95) | <code>    private static void send(HttpExchange exchange, int status, String body) throws java.io.IOException {</code> | Объявляет внутренний метод `send` для использования внутри этого типа. |
| [L96](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L96) | <code>        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);</code> | Присваивает вычисленное значение переменной или полю. |
| [L97](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L97) | <code>        exchange.getResponseHeaders().set(&quot;Content-Type&quot;, &quot;application/json; charset=UTF-8&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L98](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L98) | <code>        exchange.sendResponseHeaders(status, bytes.length);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L99](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L99) | <code>        try (var output = exchange.getResponseBody()) { output.write(bytes); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L100](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L100) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L101](admin-cli/src/test/java/ru/techfix/admin/AdminCliTest.java#L101) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>auth-service/build.gradle</code> — 2 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](auth-service/build.gradle#L1) | <code>dependencies { implementation project(&#x27;:security-common&#x27;) }</code> | Подключает платформу версий или библиотеку для указанного этапа сборки. |
| [L2](auth-service/build.gradle#L2) | <code>springBoot { mainClass = &#x27;ru.techfix.auth.AuthApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>auth-service/src/main/java/ru/techfix/auth/AuthApplication.java</code> — 14 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L1) | <code>package ru.techfix.auth;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L6](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L6) | <code>/** Запускает сервис регистрации и выдачи токенов. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L7) | <code>@SpringBootApplication</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L8](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L8) | <code>public class AuthApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L9](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L9) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L10](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L10) | <code>    public AuthApplication() {}</code> | Объявляет метод `AuthApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L12](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L12) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L13](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L13) | <code>     * Запускает Spring Boot сервис авторизации.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L14](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L14) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L15](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L15) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L16](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L16) | <code>    public static void main(String[] args) { SpringApplication.run(AuthApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L17](auth-service/src/main/java/ru/techfix/auth/AuthApplication.java#L17) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>auth-service/src/main/java/ru/techfix/auth/AuthController.java</code> — 153 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L1) | <code>package ru.techfix.auth;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L3) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L4](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L4) | <code>import jakarta.persistence.EnumType;</code> | Подключает `EnumType` для JPA-отображения сущностей и транзакций. |
| [L5](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L5) | <code>import jakarta.persistence.Enumerated;</code> | Подключает `Enumerated` для JPA-отображения сущностей и транзакций. |
| [L6](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L6) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L7](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L7) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L8](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L8) | <code>import jakarta.validation.Valid;</code> | Подключает `Valid` для проверки входных данных. |
| [L9](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L9) | <code>import jakarta.validation.constraints.NotBlank;</code> | Подключает `NotBlank` для проверки входных данных. |
| [L10](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L10) | <code>import jakarta.validation.constraints.Size;</code> | Подключает `Size` для проверки входных данных. |
| [L11](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L11) | <code>import java.security.SecureRandom;</code> | Подключает `SecureRandom` для вызова или проверки ниже. |
| [L12](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L12) | <code>import java.util.Base64;</code> | Подключает `Base64` для коллекций и служебных Java-типов. |
| [L13](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L13) | <code>import java.util.UUID;</code> | Подключает `UUID` для коллекций и служебных Java-типов. |
| [L14](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L14) | <code>import javax.crypto.SecretKeyFactory;</code> | Подключает `SecretKeyFactory` для криптографических операций. |
| [L15](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L15) | <code>import javax.crypto.spec.PBEKeySpec;</code> | Подключает `PBEKeySpec` для криптографических операций. |
| [L16](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L16) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L17](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L17) | <code>import org.springframework.boot.CommandLineRunner;</code> | Подключает `CommandLineRunner` для запуска и настройки Spring Boot. |
| [L18](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L18) | <code>import org.springframework.context.annotation.Bean;</code> | Подключает `Bean` для вызова или проверки ниже. |
| [L19](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L19) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L20](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L20) | <code>import org.springframework.dao.DataIntegrityViolationException;</code> | Подключает `DataIntegrityViolationException` для вызова или проверки ниже. |
| [L21](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L21) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L22](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L22) | <code>import org.springframework.web.bind.annotation.PostMapping;</code> | Подключает `PostMapping` для обработки HTTP-запросов и ответов. |
| [L23](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L23) | <code>import org.springframework.web.bind.annotation.RequestBody;</code> | Подключает `RequestBody` для обработки HTTP-запросов и ответов. |
| [L24](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L24) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L25](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L25) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L26](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L26) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L27](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L27) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L29](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L29) | <code>/** Предоставляет регистрацию и вход с выдачей подписанного токена. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L30](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L30) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L31](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L31) | <code>@RequestMapping(&quot;/api/v1/auth&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L32](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L32) | <code>public class AuthController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L33](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L33) | <code>    private final AccountRepository accounts;</code> | Объявляет внутреннее поле `accounts`; его тип и начальное значение указаны слева и справа. |
| [L34](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L34) | <code>    private final TokenCodec tokens;</code> | Объявляет внутреннее поле `tokens`; его тип и начальное значение указаны слева и справа. |
| [L36](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L36) | <code>    /** Настраивает хранилище учётных записей и подпись токенов. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L37](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L37) | <code>    AuthController(AccountRepository accounts, @Value(&quot;${techfix.token-secret}&quot;) String secret) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L38](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L38) | <code>        this.accounts = accounts;</code> | Сохраняет полученную зависимость или значение в поле `accounts` объекта. |
| [L39](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L39) | <code>        this.tokens = new TokenCodec(secret);</code> | Сохраняет полученную зависимость или значение в поле `tokens` объекта. |
| [L40](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L40) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L42](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L42) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L43](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L43) | <code>     * Регистрирует клиента с уникальным телефоном и хешированным паролем.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L44](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L44) | <code>     * @param input телефон и пароль нового клиента</code> | JavaDoc описывает назначение входного параметра. |
| [L45](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L45) | <code>     * @return идентификатор, роль и токен зарегистрированного клиента</code> | JavaDoc описывает возвращаемое значение. |
| [L46](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L46) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L47](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L47) | <code>    @PostMapping(&quot;/register&quot;)</code> | Связывает метод с HTTP POST указанного пути. |
| [L48](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L48) | <code>    public AuthView register(@Valid @RequestBody Credentials input) {</code> | Объявляет метод `register`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L49](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L49) | <code>        if (accounts.existsByPhone(input.phone())) throw new ResponseStatusException(HttpStatus.CONFLICT);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L50](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L50) | <code>        Account account = new Account(UUID.randomUUID().toString(), input.phone(),</code> | Создаёт объект и присваивает его переменной или полю. |
| [L51](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L51) | <code>                Passwords.hash(input.password()), TokenCodec.Role.CUSTOMER);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L52](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L52) | <code>        try { accounts.saveAndFlush(account); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L53](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L53) | <code>        catch (DataIntegrityViolationException error) { throw new ResponseStatusException(HttpStatus.CONFLICT); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L54](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L54) | <code>        return view(account);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L55](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L55) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L57](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L57) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L58](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L58) | <code>     * Проверяет пароль и выдаёт токен на один час.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L59](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L59) | <code>     * @param input телефон и пароль учётной записи</code> | JavaDoc описывает назначение входного параметра. |
| [L60](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L60) | <code>     * @return данные входа и токен доступа</code> | JavaDoc описывает возвращаемое значение. |
| [L61](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L61) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L62](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L62) | <code>    @PostMapping(&quot;/login&quot;)</code> | Связывает метод с HTTP POST указанного пути. |
| [L63](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L63) | <code>    public AuthView login(@Valid @RequestBody Credentials input) {</code> | Объявляет метод `login`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L64](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L64) | <code>        Account account = accounts.findByPhone(input.phone()).orElse(null);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L65](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L65) | <code>        if (account == null &#124;&#124; !Passwords.matches(input.password(), account.passwordHash))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L66](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L66) | <code>            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, &quot;Invalid credentials&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L67](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L67) | <code>        return view(account);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L68](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L68) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L70](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L70) | <code>    /** Формирует ответ с токеном для найденной учётной записи. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L71](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L71) | <code>    private AuthView view(Account account) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L72](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L72) | <code>        return new AuthView(account.id, account.role,</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L73](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L73) | <code>                tokens.issue(account.id, account.role, 3600), 3600);</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L74](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L74) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L76](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L76) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L77](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L77) | <code>     * Проверяемые данные регистрации или входа.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L78](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L78) | <code>     * @param phone телефон, который служит логином</code> | JavaDoc описывает назначение входного параметра. |
| [L79](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L79) | <code>     * @param password пароль длиной не менее восьми символов</code> | JavaDoc описывает назначение входного параметра. |
| [L80](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L80) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L81](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L81) | <code>    public record Credentials(@NotBlank String phone, @NotBlank @Size(min = 8) String password) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L82](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L82) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L83](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L83) | <code>     * Результат успешной регистрации или входа.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L84](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L84) | <code>     * @param customerId идентификатор учётной записи</code> | JavaDoc описывает назначение входного параметра. |
| [L85](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L85) | <code>     * @param role роль клиента или сотрудника</code> | JavaDoc описывает назначение входного параметра. |
| [L86](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L86) | <code>     * @param accessToken подписанный токен для заголовка Bearer</code> | JavaDoc описывает назначение входного параметра. |
| [L87](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L87) | <code>     * @param expiresIn срок действия токена в секундах</code> | JavaDoc описывает назначение входного параметра. |
| [L88](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L88) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L89](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L89) | <code>    public record AuthView(String customerId, TokenCodec.Role role, String accessToken, long expiresIn) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L90](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L90) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L92](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L92) | <code>/** Учётная запись с сохранённым хешем пароля и ролью. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L93](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L93) | <code>@Entity @Table(name = &quot;accounts&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L94](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L94) | <code>class Account {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L95](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L95) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L96](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L96) | <code>    @jakarta.persistence.Column(unique = true, nullable = false) String phone;</code> | Присваивает вычисленное значение переменной или полю. |
| [L97](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L97) | <code>    @jakarta.persistence.Column(nullable = false) String passwordHash;</code> | Присваивает вычисленное значение переменной или полю. |
| [L98](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L98) | <code>    @Enumerated(EnumType.STRING) TokenCodec.Role role;</code> | Сохраняет enum в текстовом представлении, а не числом. |
| [L99](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L99) | <code>    protected Account() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L100](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L100) | <code>    Account(String id, String phone, String passwordHash, TokenCodec.Role role) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L101](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L101) | <code>        this.id = id; this.phone = phone; this.passwordHash = passwordHash; this.role = role;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L102](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L102) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L103](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L103) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L105](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L105) | <code>/** Операции поиска учётной записи по телефону. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L106](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L106) | <code>interface AccountRepository extends JpaRepository&lt;Account, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L107](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L107) | <code>    java.util.Optional&lt;Account&gt; findByPhone(String phone);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L108](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L108) | <code>    boolean existsByPhone(String phone);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L109](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L109) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L111](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L111) | <code>/** Создаёт и проверяет хеш пароля PBKDF2 с индивидуальной солью. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L112](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L112) | <code>final class Passwords {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L113](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L113) | <code>    private static final SecureRandom RANDOM = new SecureRandom();</code> | Объявляет внутренний метод `SecureRandom` для использования внутри этого типа. |
| [L114](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L114) | <code>    private Passwords() {}</code> | Объявляет внутренний метод `Passwords` для использования внутри этого типа. |
| [L116](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L116) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L117](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L117) | <code>     * Создаёт соль и хеш для хранения вместо исходного пароля.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L118](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L118) | <code>     * @param password исходный пароль</code> | JavaDoc описывает назначение входного параметра. |
| [L119](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L119) | <code>     * @return соль и хеш в строковом формате</code> | JavaDoc описывает возвращаемое значение. |
| [L120](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L120) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L121](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L121) | <code>    static String hash(String password) {</code> | Объявляет метод `hash`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L122](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L122) | <code>        byte[] salt = new byte[16];</code> | Создаёт объект и присваивает его переменной или полю. |
| [L123](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L123) | <code>        RANDOM.nextBytes(salt);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L124](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L124) | <code>        return Base64.getEncoder().encodeToString(salt) + &quot;:&quot; +</code> | Возвращает результат указанного выражения из текущего метода. |
| [L125](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L125) | <code>                Base64.getEncoder().encodeToString(derive(password, salt));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L126](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L126) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L128](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L128) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L129](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L129) | <code>     * Сравнивает введённый пароль с сохранённым хешем.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L130](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L130) | <code>     * @param password введённый пароль</code> | JavaDoc описывает назначение входного параметра. |
| [L131](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L131) | <code>     * @param encoded сохранённая соль и хеш</code> | JavaDoc описывает назначение входного параметра. |
| [L132](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L132) | <code>     * @return {@code true}, если пароль совпал</code> | JavaDoc описывает возвращаемое значение. |
| [L133](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L133) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L134](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L134) | <code>    static boolean matches(String password, String encoded) {</code> | Объявляет метод `matches`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L135](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L135) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L136](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L136) | <code>            String[] parts = encoded.split(&quot;:&quot;, -1);</code> | Присваивает вычисленное значение переменной или полю. |
| [L137](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L137) | <code>            if (parts.length != 2) return false;</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L138](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L138) | <code>            byte[] salt = Base64.getDecoder().decode(parts[0]);</code> | Присваивает вычисленное значение переменной или полю. |
| [L139](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L139) | <code>            byte[] expected = Base64.getDecoder().decode(parts[1]);</code> | Присваивает вычисленное значение переменной или полю. |
| [L140](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L140) | <code>            return java.security.MessageDigest.isEqual(expected, derive(password, salt));</code> | Возвращает результат указанного выражения из текущего метода. |
| [L141](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L141) | <code>        } catch (IllegalArgumentException error) { return false; }</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L142](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L142) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L144](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L144) | <code>    /** Вычисляет PBKDF2-HMAC-SHA256 с заданной солью. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L145](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L145) | <code>    private static byte[] derive(String password, byte[] salt) {</code> | Объявляет внутренний метод `derive` для использования внутри этого типа. |
| [L146](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L146) | <code>        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 120_000, 256);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L147](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L147) | <code>        try { return SecretKeyFactory.getInstance(&quot;PBKDF2WithHmacSHA256&quot;).generateSecret(spec).getEncoded(); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L148](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L148) | <code>        catch (Exception error) { throw new IllegalStateException(error); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L149](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L149) | <code>        finally { spec.clearPassword(); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L150](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L150) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L151](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L151) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L153](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L153) | <code>/** Добавляет демонстрационного клиента и сотрудника при первом запуске. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L154](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L154) | <code>@org.springframework.context.annotation.Configuration</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L155](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L155) | <code>class AuthSeed {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L156](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L156) | <code>    /** Создаёт стартовые записи, не заменяя уже сохранённые пароли. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L157](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L157) | <code>    @Bean CommandLineRunner seedAccounts(AccountRepository accounts,</code> | Регистрирует возвращаемый объект как компонент Spring. |
| [L158](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L158) | <code>            @Value(&quot;${techfix.demo-password}&quot;) String demoPassword,</code> | Подставляет значение из конфигурации Spring. |
| [L159](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L159) | <code>            @Value(&quot;${techfix.staff-password}&quot;) String staffPassword) {</code> | Подставляет значение из конфигурации Spring. |
| [L160](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L160) | <code>        return args -&gt; {</code> | Возвращает результат указанного выражения из текущего метода. |
| [L161](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L161) | <code>            if (!accounts.existsById(&quot;demo&quot;)) accounts.save(new Account(&quot;demo&quot;, &quot;+7 (999) 000-00-00&quot;,</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L162](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L162) | <code>                    Passwords.hash(demoPassword), TokenCodec.Role.CUSTOMER));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L163](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L163) | <code>            if (!accounts.existsById(&quot;staff&quot;)) accounts.save(new Account(&quot;staff&quot;, &quot;staff&quot;,</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L164](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L164) | <code>                    Passwords.hash(staffPassword), TokenCodec.Role.STAFF));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L165](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L165) | <code>        };</code> | Закрывает предыдущий блок кода. |
| [L166](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L166) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L167](auth-service/src/main/java/ru/techfix/auth/AuthController.java#L167) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>auth-service/src/main/resources/application.yml</code> — 24 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](auth-service/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](auth-service/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8080}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](auth-service/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](auth-service/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](auth-service/src/main/resources/application.yml#L5) | <code>    name: auth-service</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](auth-service/src/main/resources/application.yml#L6) | <code>  datasource:</code> | Открывает вложенную группу настройки «datasource». |
| [L7](auth-service/src/main/resources/application.yml#L7) | <code>    url: ${DB_URL:jdbc:h2:file:./data/auth;DB_CLOSE_ON_EXIT=FALSE}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](auth-service/src/main/resources/application.yml#L8) | <code>    username: ${DB_USER:sa}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](auth-service/src/main/resources/application.yml#L9) | <code>    password: ${DB_PASSWORD:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](auth-service/src/main/resources/application.yml#L10) | <code>  jpa:</code> | Открывает вложенную группу настройки «jpa». |
| [L11](auth-service/src/main/resources/application.yml#L11) | <code>    hibernate:</code> | Открывает вложенную группу настройки «hibernate». |
| [L12](auth-service/src/main/resources/application.yml#L12) | <code>      ddl-auto: validate</code> | Задаёт значение параметра «ddl-auto» для контейнера или Spring. |
| [L13](auth-service/src/main/resources/application.yml#L13) | <code>    open-in-view: false</code> | Задаёт значение параметра «open-in-view» для контейнера или Spring. |
| [L14](auth-service/src/main/resources/application.yml#L14) | <code>  flyway:</code> | Открывает вложенную группу настройки «flyway». |
| [L15](auth-service/src/main/resources/application.yml#L15) | <code>    enabled: true</code> | Задаёт значение параметра «enabled» для контейнера или Spring. |
| [L16](auth-service/src/main/resources/application.yml#L16) | <code>techfix:</code> | Открывает вложенную группу настройки «techfix». |
| [L17](auth-service/src/main/resources/application.yml#L17) | <code>  token-secret: ${TECHFIX_TOKEN_SECRET:local-development-secret-change-before-deployment}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L18](auth-service/src/main/resources/application.yml#L18) | <code>  demo-password: ${DEMO_PASSWORD:demo-password}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L19](auth-service/src/main/resources/application.yml#L19) | <code>  staff-password: ${STAFF_PASSWORD:staff-password}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L20](auth-service/src/main/resources/application.yml#L20) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L21](auth-service/src/main/resources/application.yml#L21) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L22](auth-service/src/main/resources/application.yml#L22) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L23](auth-service/src/main/resources/application.yml#L23) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L24](auth-service/src/main/resources/application.yml#L24) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>auth-service/src/main/resources/db/migration/V1__init.sql</code> — 6 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](auth-service/src/main/resources/db/migration/V1__init.sql#L1) | <code>CREATE TABLE accounts (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](auth-service/src/main/resources/db/migration/V1__init.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](auth-service/src/main/resources/db/migration/V1__init.sql#L3) | <code>  phone VARCHAR(255) NOT NULL UNIQUE,</code> | Запрещает дублирование указанного значения или набора полей. |
| [L4](auth-service/src/main/resources/db/migration/V1__init.sql#L4) | <code>  password_hash VARCHAR(255) NOT NULL,</code> | Объявляет столбец `password_hash`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](auth-service/src/main/resources/db/migration/V1__init.sql#L5) | <code>  role VARCHAR(32) NOT NULL</code> | Объявляет столбец `role`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](auth-service/src/main/resources/db/migration/V1__init.sql#L6) | <code>);</code> | Завершает объявление таблицы и её ограничений. |

</details>

<details><summary><code>auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java</code> — 29 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L1) | <code>package ru.techfix.auth;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L3) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L4](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L4) | <code>import org.springframework.beans.factory.annotation.Autowired;</code> | Подключает `Autowired` для вызова или проверки ниже. |
| [L5](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L5) | <code>import org.springframework.boot.test.context.SpringBootTest;</code> | Подключает `SpringBootTest` для запуска и настройки Spring Boot. |
| [L6](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L6) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L7](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L7) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L8](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L8) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L10](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L10) | <code>@SpringBootTest(properties = &quot;spring.datasource.url=jdbc:h2:mem:auth-test;DB_CLOSE_DELAY=-1&quot;)</code> | Поднимает Spring-контекст для интеграционной проверки сервиса. |
| [L11](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L11) | <code>class AuthControllerTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L12](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L12) | <code>    @Autowired AuthController controller;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L13](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L13) | <code>    @Autowired AccountRepository accounts;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L15](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L15) | <code>    @Test void loginIssuesOwnerTokenAndRejectsWrongPassword() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L16](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L16) | <code>        AuthController.AuthView login = controller.login(</code> | Присваивает вычисленное значение переменной или полю. |
| [L17](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L17) | <code>                new AuthController.Credentials(&quot;+7 (999) 000-00-00&quot;, &quot;demo-password&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L18](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L18) | <code>        assertEquals(&quot;demo&quot;, login.customerId());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L19](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L19) | <code>        assertEquals(TokenCodec.Role.CUSTOMER, login.role());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L20](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L20) | <code>        assertEquals(&quot;demo&quot;, new TokenCodec(&quot;local-development-secret-change-before-deployment&quot;)</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L21](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L21) | <code>                .verify(login.accessToken()).subject());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L22](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L22) | <code>        assertThrows(ResponseStatusException.class, () -&gt; controller.login(</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L23](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L23) | <code>                new AuthController.Credentials(&quot;+7 (999) 000-00-00&quot;, &quot;wrong-password&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L24](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L24) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L26](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L26) | <code>    @Test void registrationHashesPasswordAndRejectsDuplicatePhone() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L27](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L27) | <code>        AuthController.Credentials input = new AuthController.Credentials(&quot;+70001234567&quot;, &quot;strong-password&quot;);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L28](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L28) | <code>        AuthController.AuthView result = controller.register(input);</code> | Присваивает вычисленное значение переменной или полю. |
| [L29](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L29) | <code>        assertNotEquals(&quot;strong-password&quot;, accounts.findById(result.customerId()).orElseThrow().passwordHash);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L30](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L30) | <code>        assertEquals(result.customerId(), controller.login(input).customerId());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L31](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L31) | <code>        assertThrows(ResponseStatusException.class, () -&gt; controller.register(input));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L32](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L32) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L33](auth-service/src/test/java/ru/techfix/auth/AuthControllerTest.java#L33) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>customer-service/build.gradle</code> — 2 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](customer-service/build.gradle#L1) | <code>dependencies { implementation project(&#x27;:security-common&#x27;) }</code> | Подключает платформу версий или библиотеку для указанного этапа сборки. |
| [L2](customer-service/build.gradle#L2) | <code>springBoot { mainClass = &#x27;ru.techfix.customer.CustomerApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java</code> — 15 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L1) | <code>package ru.techfix.customer;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L6](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L6) | <code>/** Запускает сервис профилей клиентов и их устройств. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L7) | <code>@SpringBootApplication</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L8](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L8) | <code>@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L9](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L9) | <code>public class CustomerApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L10](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L10) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L11](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L11) | <code>    public CustomerApplication() {}</code> | Объявляет метод `CustomerApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L13](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L13) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L14](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L14) | <code>     * Запускает Spring Boot сервис клиентов.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L15](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L15) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L16](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L16) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L17](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L17) | <code>    public static void main(String[] args) { SpringApplication.run(CustomerApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L18](customer-service/src/main/java/ru/techfix/customer/CustomerApplication.java#L18) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>customer-service/src/main/java/ru/techfix/customer/CustomerController.java</code> — 214 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L1) | <code>package ru.techfix.customer;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L3) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L4](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L4) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L5](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L5) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L6](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L6) | <code>import jakarta.validation.Valid;</code> | Подключает `Valid` для проверки входных данных. |
| [L7](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L7) | <code>import jakarta.validation.constraints.Min;</code> | Подключает `Min` для проверки входных данных. |
| [L8](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L8) | <code>import jakarta.validation.constraints.NotBlank;</code> | Подключает `NotBlank` для проверки входных данных. |
| [L9](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L9) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L10](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L10) | <code>import java.util.List;</code> | Подключает `List` для коллекций и служебных Java-типов. |
| [L11](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L11) | <code>import java.util.UUID;</code> | Подключает `UUID` для коллекций и служебных Java-типов. |
| [L12](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L12) | <code>import org.springframework.boot.CommandLineRunner;</code> | Подключает `CommandLineRunner` для запуска и настройки Spring Boot. |
| [L13](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L13) | <code>import org.springframework.context.annotation.Bean;</code> | Подключает `Bean` для вызова или проверки ниже. |
| [L14](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L14) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L15](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L15) | <code>import org.springframework.dao.DataIntegrityViolationException;</code> | Подключает `DataIntegrityViolationException` для вызова или проверки ниже. |
| [L16](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L16) | <code>import org.springframework.http.ResponseEntity;</code> | Подключает `ResponseEntity` для HTTP-статусов, заголовков и тела. |
| [L17](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L17) | <code>import org.springframework.web.bind.annotation.GetMapping;</code> | Подключает `GetMapping` для обработки HTTP-запросов и ответов. |
| [L18](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L18) | <code>import org.springframework.web.bind.annotation.PathVariable;</code> | Подключает `PathVariable` для обработки HTTP-запросов и ответов. |
| [L19](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L19) | <code>import org.springframework.web.bind.annotation.PostMapping;</code> | Подключает `PostMapping` для обработки HTTP-запросов и ответов. |
| [L20](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L20) | <code>import org.springframework.web.bind.annotation.RequestBody;</code> | Подключает `RequestBody` для обработки HTTP-запросов и ответов. |
| [L21](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L21) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L22](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L22) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L23](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L23) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L24](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L24) | <code>import static org.springframework.http.HttpStatus.NOT_FOUND;</code> | Подключает `NOT_FOUND` для HTTP-статусов, заголовков и тела. |
| [L25](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L25) | <code>import static org.springframework.http.HttpStatus.CONFLICT;</code> | Подключает `CONFLICT` для HTTP-статусов, заголовков и тела. |
| [L26](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L26) | <code>import ru.techfix.security.AccessControl;</code> | Подключает `AccessControl` для общей проверки токенов и ролей. |
| [L27](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L27) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L29](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L29) | <code>/** Управляет профилями клиентов и принадлежащими им устройствами. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L30](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L30) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L31](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L31) | <code>@RequestMapping(&quot;/api/v1/customers&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L32](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L32) | <code>public class CustomerController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L33](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L33) | <code>    private final CustomerRepository customers;</code> | Объявляет внутреннее поле `customers`; его тип и начальное значение указаны слева и справа. |
| [L34](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L34) | <code>    private final DeviceRepository devices;</code> | Объявляет внутреннее поле `devices`; его тип и начальное значение указаны слева и справа. |
| [L35](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L35) | <code>    private final AccessControl access;</code> | Объявляет внутреннее поле `access`; его тип и начальное значение указаны слева и справа. |
| [L37](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L37) | <code>    /** Подключает хранилища и проверку прав доступа. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L38](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L38) | <code>    CustomerController(CustomerRepository customers, DeviceRepository devices, AccessControl access) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L39](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L39) | <code>        this.customers = customers;</code> | Сохраняет полученную зависимость или значение в поле `customers` объекта. |
| [L40](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L40) | <code>        this.devices = devices;</code> | Сохраняет полученную зависимость или значение в поле `devices` объекта. |
| [L41](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L41) | <code>        this.access = access;</code> | Сохраняет полученную зависимость или значение в поле `access` объекта. |
| [L42](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L42) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L44](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L44) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L45](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L45) | <code>     * Возвращает все профили сотруднику для административного поиска клиента.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L46](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L46) | <code>     * Сортировка по имени делает вывод консольного приложения предсказуемым.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L47](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L47) | <code>     * @return профили клиентов по алфавиту</code> | JavaDoc описывает возвращаемое значение. |
| [L48](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L48) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L49](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L49) | <code>    @GetMapping</code> | Связывает метод с HTTP GET указанного пути. |
| [L50](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L50) | <code>    public List&lt;CustomerView&gt; allCustomers() {</code> | Объявляет метод `allCustomers`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L51](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L51) | <code>        access.require(TokenCodec.Role.STAFF);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L52](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L52) | <code>        return customers.findAllByOrderByNameAsc().stream().map(CustomerController::view).toList();</code> | Возвращает результат указанного выражения из текущего метода. |
| [L53](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L53) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L55](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L55) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L56](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L56) | <code>     * Возвращает профиль владельцу, сотруднику или внутреннему сервису.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L57](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L57) | <code>     * @param customerId идентификатор клиента</code> | JavaDoc описывает назначение входного параметра. |
| [L58](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L58) | <code>     * @return данные профиля</code> | JavaDoc описывает возвращаемое значение. |
| [L59](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L59) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L60](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L60) | <code>    @GetMapping(&quot;/{customerId}&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L61](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L61) | <code>    public CustomerView customer(@PathVariable String customerId) {</code> | Объявляет метод `customer`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L62](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L62) | <code>        access.requireOwnerOrStaff(customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L63](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L63) | <code>        return view(findCustomer(customerId));</code> | Возвращает результат указанного выражения из текущего метода. |
| [L64](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L64) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L66](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L66) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L67](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L67) | <code>     * Создаёт профиль с идентификатором из токена клиента.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L68](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L68) | <code>     * @param input данные нового профиля</code> | JavaDoc описывает назначение входного параметра. |
| [L69](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L69) | <code>     * @return ответ HTTP 201 с созданным профилем</code> | JavaDoc описывает возвращаемое значение. |
| [L70](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L70) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L71](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L71) | <code>    @PostMapping</code> | Связывает метод с HTTP POST указанного пути. |
| [L72](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L72) | <code>    public ResponseEntity&lt;CustomerView&gt; createCustomer(@Valid @RequestBody NewCustomer input) {</code> | Объявляет метод `createCustomer`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L73](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L73) | <code>        String id = access.require(TokenCodec.Role.CUSTOMER).subject();</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L74](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L74) | <code>        if (customers.existsById(id)) throw new ResponseStatusException(CONFLICT, &quot;Profile exists&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L75](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L75) | <code>        CustomerEntity saved;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L76](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L76) | <code>        try { saved = customers.saveAndFlush(new CustomerEntity(id,</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L77](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L77) | <code>                input.name(), input.phone(), input.clientSince(), 0)); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L78](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L78) | <code>        catch (DataIntegrityViolationException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L79](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L79) | <code>            throw new ResponseStatusException(CONFLICT, &quot;Profile exists&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L80](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L80) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L81](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L81) | <code>        return ResponseEntity.created(URI.create(&quot;/api/v1/customers/&quot; + saved.id)).body(view(saved));</code> | Возвращает явно сформированный HTTP-ответ; статус, заголовки и тело определяются выражением. |
| [L82](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L82) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L84](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L84) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L85](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L85) | <code>     * Возвращает устройства указанного клиента по названию модели.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L86](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L86) | <code>     * @param customerId идентификатор владельца</code> | JavaDoc описывает назначение входного параметра. |
| [L87](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L87) | <code>     * @return список его устройств</code> | JavaDoc описывает возвращаемое значение. |
| [L88](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L88) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L89](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L89) | <code>    @GetMapping(&quot;/{customerId}/devices&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L90](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L90) | <code>    public List&lt;DeviceView&gt; devices(@PathVariable String customerId) {</code> | Объявляет метод `devices`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L91](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L91) | <code>        access.requireOwnerOrStaff(customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L92](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L92) | <code>        findCustomer(customerId);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L93](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L93) | <code>        return devices.findByCustomerIdOrderByModelAsc(customerId).stream().map(CustomerController::view).toList();</code> | Возвращает результат указанного выражения из текущего метода. |
| [L94](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L94) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L96](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L96) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L97](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L97) | <code>     * Возвращает устройство только в пределах профиля его владельца.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L98](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L98) | <code>     * @param customerId идентификатор владельца</code> | JavaDoc описывает назначение входного параметра. |
| [L99](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L99) | <code>     * @param deviceId идентификатор устройства</code> | JavaDoc описывает назначение входного параметра. |
| [L100](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L100) | <code>     * @return найденное устройство</code> | JavaDoc описывает возвращаемое значение. |
| [L101](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L101) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L102](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L102) | <code>    @GetMapping(&quot;/{customerId}/devices/{deviceId}&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L103](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L103) | <code>    public DeviceView device(@PathVariable String customerId, @PathVariable String deviceId) {</code> | Объявляет метод `device`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L104](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L104) | <code>        access.requireOwnerOrStaff(customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L105](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L105) | <code>        findCustomer(customerId);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L106](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L106) | <code>        return view(devices.findByIdAndCustomerId(deviceId, customerId)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L107](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L107) | <code>                .orElseThrow(() -&gt; new ResponseStatusException(NOT_FOUND, &quot;Device not found&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L108](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L108) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L110](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L110) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L111](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L111) | <code>     * Добавляет устройство к существующему профилю клиента.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L112](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L112) | <code>     * @param customerId идентификатор владельца</code> | JavaDoc описывает назначение входного параметра. |
| [L113](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L113) | <code>     * @param input модель, серийный номер и признак основного устройства</code> | JavaDoc описывает назначение входного параметра. |
| [L114](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L114) | <code>     * @return HTTP 201 и сохранённое устройство</code> | JavaDoc описывает возвращаемое значение. |
| [L115](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L115) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L116](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L116) | <code>    @PostMapping(&quot;/{customerId}/devices&quot;)</code> | Связывает метод с HTTP POST указанного пути. |
| [L117](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L117) | <code>    public ResponseEntity&lt;DeviceView&gt; createDevice(@PathVariable String customerId,</code> | Объявляет метод `createDevice`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L118](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L118) | <code>            @Valid @RequestBody NewDevice input) {</code> | Запускает проверку ограничений входного DTO. |
| [L119](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L119) | <code>        access.requireOwnerOrStaff(customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L120](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L120) | <code>        findCustomer(customerId);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L121](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L121) | <code>        DeviceEntity saved = devices.save(new DeviceEntity(UUID.randomUUID().toString(), customerId,</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L122](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L122) | <code>                input.model(), input.serial(), input.primary()));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L123](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L123) | <code>        return ResponseEntity.created(URI.create(&quot;/api/v1/customers/&quot; + customerId + &quot;/devices/&quot; + saved.id))</code> | Возвращает явно сформированный HTTP-ответ; статус, заголовки и тело определяются выражением. |
| [L124](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L124) | <code>                .body(view(saved));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L125](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L125) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L127](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L127) | <code>    /** Находит профиль или возвращает HTTP 404. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L128](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L128) | <code>    private CustomerEntity findCustomer(String id) {</code> | Объявляет внутренний метод `findCustomer` для использования внутри этого типа. |
| [L129](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L129) | <code>        return customers.findById(id)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L130](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L130) | <code>                .orElseThrow(() -&gt; new ResponseStatusException(NOT_FOUND, &quot;Customer not found&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L131](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L131) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L133](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L133) | <code>    /** Создаёт ответ API из сущности клиента. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L134](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L134) | <code>    private static CustomerView view(CustomerEntity value) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L135](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L135) | <code>        return new CustomerView(value.id, value.name, value.phone, value.clientSince, value.balance);</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L136](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L136) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L138](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L138) | <code>    /** Создаёт ответ API из сущности устройства. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L139](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L139) | <code>    private static DeviceView view(DeviceEntity value) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L140](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L140) | <code>        return new DeviceView(value.id, value.customerId, value.model, value.serial, value.primaryDevice);</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L141](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L141) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L143](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L143) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L144](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L144) | <code>     * Сведения о клиенте, доступные в API.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L145](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L145) | <code>     * @param id идентификатор клиента</code> | JavaDoc описывает назначение входного параметра. |
| [L146](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L146) | <code>     * @param name отображаемое имя</code> | JavaDoc описывает назначение входного параметра. |
| [L147](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L147) | <code>     * @param phone контактный телефон</code> | JavaDoc описывает назначение входного параметра. |
| [L148](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L148) | <code>     * @param clientSince год начала обслуживания</code> | JavaDoc описывает назначение входного параметра. |
| [L149](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L149) | <code>     * @param balance бонусный баланс</code> | JavaDoc описывает назначение входного параметра. |
| [L150](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L150) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L151](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L151) | <code>    public record CustomerView(String id, String name, String phone, int clientSince, int balance) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L152](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L152) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L153](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L153) | <code>     * Устройство с признаком основного устройства.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L154](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L154) | <code>     * @param id идентификатор устройства</code> | JavaDoc описывает назначение входного параметра. |
| [L155](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L155) | <code>     * @param customerId идентификатор владельца</code> | JavaDoc описывает назначение входного параметра. |
| [L156](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L156) | <code>     * @param model название модели</code> | JavaDoc описывает назначение входного параметра. |
| [L157](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L157) | <code>     * @param serial серийный номер</code> | JavaDoc описывает назначение входного параметра. |
| [L158](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L158) | <code>     * @param primary признак основного устройства</code> | JavaDoc описывает назначение входного параметра. |
| [L159](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L159) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L160](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L160) | <code>    public record DeviceView(String id, String customerId, String model, String serial, boolean primary) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L161](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L161) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L162](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L162) | <code>     * Данные для создания профиля клиента.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L163](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L163) | <code>     * @param name имя клиента</code> | JavaDoc описывает назначение входного параметра. |
| [L164](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L164) | <code>     * @param phone контактный телефон</code> | JavaDoc описывает назначение входного параметра. |
| [L165](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L165) | <code>     * @param clientSince год начала обслуживания</code> | JavaDoc описывает назначение входного параметра. |
| [L166](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L166) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L167](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L167) | <code>    public record NewCustomer(@NotBlank String name, @NotBlank String phone, @Min(2000) int clientSince) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L168](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L168) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L169](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L169) | <code>     * Данные для добавления устройства.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L170](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L170) | <code>     * @param model название модели</code> | JavaDoc описывает назначение входного параметра. |
| [L171](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L171) | <code>     * @param serial серийный номер</code> | JavaDoc описывает назначение входного параметра. |
| [L172](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L172) | <code>     * @param primary признак основного устройства</code> | JavaDoc описывает назначение входного параметра. |
| [L173](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L173) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L174](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L174) | <code>    public record NewDevice(@NotBlank String model, @NotBlank String serial, boolean primary) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L175](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L175) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L177](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L177) | <code>/** Профиль клиента в базе данных. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L178](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L178) | <code>@Entity @Table(name = &quot;customers&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L179](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L179) | <code>class CustomerEntity {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L180](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L180) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L181](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L181) | <code>    String name;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L182](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L182) | <code>    String phone;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L183](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L183) | <code>    int clientSince;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L184](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L184) | <code>    int balance;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L185](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L185) | <code>    protected CustomerEntity() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L186](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L186) | <code>    CustomerEntity(String id, String name, String phone, int clientSince, int balance) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L187](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L187) | <code>        this.id = id; this.name = name; this.phone = phone;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L188](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L188) | <code>        this.clientSince = clientSince; this.balance = balance;</code> | Сохраняет полученную зависимость или значение в поле `clientSince` объекта. |
| [L189](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L189) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L190](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L190) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L192](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L192) | <code>/** Устройство, привязанное к профилю клиента. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L193](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L193) | <code>@Entity @Table(name = &quot;devices&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L194](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L194) | <code>class DeviceEntity {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L195](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L195) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L196](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L196) | <code>    String customerId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L197](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L197) | <code>    String model;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L198](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L198) | <code>    String serial;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L199](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L199) | <code>    boolean primaryDevice;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L200](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L200) | <code>    protected DeviceEntity() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L201](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L201) | <code>    DeviceEntity(String id, String customerId, String model, String serial, boolean primaryDevice) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L202](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L202) | <code>        this.id = id; this.customerId = customerId; this.model = model;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L203](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L203) | <code>        this.serial = serial; this.primaryDevice = primaryDevice;</code> | Сохраняет полученную зависимость или значение в поле `serial` объекта. |
| [L204](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L204) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L205](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L205) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L207](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L207) | <code>/** Операции чтения и сохранения профилей. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L208](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L208) | <code>interface CustomerRepository extends JpaRepository&lt;CustomerEntity, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L209](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L209) | <code>    List&lt;CustomerEntity&gt; findAllByOrderByNameAsc();</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L210](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L210) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L211](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L211) | <code>/** Запросы устройств с ограничением по владельцу. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L212](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L212) | <code>interface DeviceRepository extends JpaRepository&lt;DeviceEntity, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L213](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L213) | <code>    List&lt;DeviceEntity&gt; findByCustomerIdOrderByModelAsc(String customerId);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L214](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L214) | <code>    java.util.Optional&lt;DeviceEntity&gt; findByIdAndCustomerId(String id, String customerId);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L215](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L215) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L217](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L217) | <code>/** Добавляет демонстрационный профиль и устройства, если их ещё нет. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L218](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L218) | <code>@org.springframework.context.annotation.Configuration</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L219](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L219) | <code>class CustomerSeed {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L220](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L220) | <code>    /** Создаёт стартовые данные без замены существующих записей. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L221](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L221) | <code>    @Bean CommandLineRunner seedCustomers(CustomerRepository customers, DeviceRepository devices) {</code> | Регистрирует возвращаемый объект как компонент Spring. |
| [L222](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L222) | <code>        return args -&gt; {</code> | Возвращает результат указанного выражения из текущего метода. |
| [L223](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L223) | <code>            if (!customers.existsById(&quot;demo&quot;)) {</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L224](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L224) | <code>                customers.save(new CustomerEntity(&quot;demo&quot;, &quot;Сергей Иванов&quot;, &quot;+7 (999) 000-00-00&quot;, 2025, 640));</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L225](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L225) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L226](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L226) | <code>            if (!devices.existsById(&quot;mac&quot;)) devices.save(new DeviceEntity(&quot;mac&quot;, &quot;demo&quot;, &quot;MacBook Pro 14\&quot;&quot;, &quot;C02X1234&quot;, true));</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L227](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L227) | <code>            if (!devices.existsById(&quot;iphone&quot;)) devices.save(new DeviceEntity(&quot;iphone&quot;, &quot;demo&quot;, &quot;iPhone 14 Pro&quot;, &quot;F2LQ9876&quot;, false));</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L228](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L228) | <code>            if (!devices.existsById(&quot;asus&quot;)) devices.save(new DeviceEntity(&quot;asus&quot;, &quot;demo&quot;, &quot;ASUS ROG G15&quot;, &quot;ROG2025&quot;, false));</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L229](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L229) | <code>        };</code> | Закрывает предыдущий блок кода. |
| [L230](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L230) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L231](customer-service/src/main/java/ru/techfix/customer/CustomerController.java#L231) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>customer-service/src/main/resources/application.yml</code> — 23 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](customer-service/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](customer-service/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8081}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](customer-service/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](customer-service/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](customer-service/src/main/resources/application.yml#L5) | <code>    name: customer-service</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](customer-service/src/main/resources/application.yml#L6) | <code>  datasource:</code> | Открывает вложенную группу настройки «datasource». |
| [L7](customer-service/src/main/resources/application.yml#L7) | <code>    url: ${DB_URL:jdbc:h2:file:./data/customer;DB_CLOSE_ON_EXIT=FALSE}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](customer-service/src/main/resources/application.yml#L8) | <code>    username: ${DB_USER:sa}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](customer-service/src/main/resources/application.yml#L9) | <code>    password: ${DB_PASSWORD:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](customer-service/src/main/resources/application.yml#L10) | <code>  jpa:</code> | Открывает вложенную группу настройки «jpa». |
| [L11](customer-service/src/main/resources/application.yml#L11) | <code>    hibernate:</code> | Открывает вложенную группу настройки «hibernate». |
| [L12](customer-service/src/main/resources/application.yml#L12) | <code>      ddl-auto: validate</code> | Задаёт значение параметра «ddl-auto» для контейнера или Spring. |
| [L13](customer-service/src/main/resources/application.yml#L13) | <code>    open-in-view: false</code> | Задаёт значение параметра «open-in-view» для контейнера или Spring. |
| [L14](customer-service/src/main/resources/application.yml#L14) | <code>  flyway:</code> | Открывает вложенную группу настройки «flyway». |
| [L15](customer-service/src/main/resources/application.yml#L15) | <code>    enabled: true</code> | Задаёт значение параметра «enabled» для контейнера или Spring. |
| [L16](customer-service/src/main/resources/application.yml#L16) | <code>    baseline-on-migrate: true</code> | Задаёт значение параметра «baseline-on-migrate» для контейнера или Spring. |
| [L17](customer-service/src/main/resources/application.yml#L17) | <code>techfix:</code> | Открывает вложенную группу настройки «techfix». |
| [L18](customer-service/src/main/resources/application.yml#L18) | <code>  token-secret: ${TECHFIX_TOKEN_SECRET:local-development-secret-change-before-deployment}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L19](customer-service/src/main/resources/application.yml#L19) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L20](customer-service/src/main/resources/application.yml#L20) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L21](customer-service/src/main/resources/application.yml#L21) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L22](customer-service/src/main/resources/application.yml#L22) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L23](customer-service/src/main/resources/application.yml#L23) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>customer-service/src/main/resources/db/migration/V1__init.sql</code> — 16 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](customer-service/src/main/resources/db/migration/V1__init.sql#L1) | <code>CREATE TABLE customers (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](customer-service/src/main/resources/db/migration/V1__init.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](customer-service/src/main/resources/db/migration/V1__init.sql#L3) | <code>  name VARCHAR(255),</code> | Объявляет столбец `name`; SQL-тип и ограничение NULL записаны рядом. |
| [L4](customer-service/src/main/resources/db/migration/V1__init.sql#L4) | <code>  phone VARCHAR(255),</code> | Объявляет столбец `phone`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](customer-service/src/main/resources/db/migration/V1__init.sql#L5) | <code>  client_since INTEGER NOT NULL,</code> | Объявляет столбец `client_since`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](customer-service/src/main/resources/db/migration/V1__init.sql#L6) | <code>  balance INTEGER NOT NULL</code> | Объявляет столбец `balance`; SQL-тип и ограничение NULL записаны рядом. |
| [L7](customer-service/src/main/resources/db/migration/V1__init.sql#L7) | <code>);</code> | Завершает объявление таблицы и её ограничений. |
| [L8](customer-service/src/main/resources/db/migration/V1__init.sql#L8) | <code>CREATE TABLE devices (</code> | Создаёт таблицу в базе данного сервиса. |
| [L9](customer-service/src/main/resources/db/migration/V1__init.sql#L9) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L10](customer-service/src/main/resources/db/migration/V1__init.sql#L10) | <code>  customer_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `customer_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L11](customer-service/src/main/resources/db/migration/V1__init.sql#L11) | <code>  model VARCHAR(255),</code> | Объявляет столбец `model`; SQL-тип и ограничение NULL записаны рядом. |
| [L12](customer-service/src/main/resources/db/migration/V1__init.sql#L12) | <code>  serial VARCHAR(255),</code> | Объявляет столбец `serial`; SQL-тип и ограничение NULL записаны рядом. |
| [L13](customer-service/src/main/resources/db/migration/V1__init.sql#L13) | <code>  primary_device BOOLEAN NOT NULL,</code> | Объявляет столбец `primary_device`; SQL-тип и ограничение NULL записаны рядом. |
| [L14](customer-service/src/main/resources/db/migration/V1__init.sql#L14) | <code>  CONSTRAINT fk_device_customer FOREIGN KEY (customer_id) REFERENCES customers(id)</code> | Связывает запись с таблицей внутри той же базы. |
| [L15](customer-service/src/main/resources/db/migration/V1__init.sql#L15) | <code>);</code> | Завершает объявление таблицы и её ограничений. |
| [L16](customer-service/src/main/resources/db/migration/V1__init.sql#L16) | <code>CREATE INDEX ix_devices_customer ON devices(customer_id);</code> | Создаёт индекс для ускорения указанного запроса. |

</details>

<details><summary><code>customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java</code> — 49 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L1) | <code>package ru.techfix.customer;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L3) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L4](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L4) | <code>import java.net.http.HttpClient;</code> | Подключает `HttpClient` для вызова или проверки ниже. |
| [L5](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L5) | <code>import java.net.http.HttpRequest;</code> | Подключает `HttpRequest` для вызова или проверки ниже. |
| [L6](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L6) | <code>import java.net.http.HttpResponse;</code> | Подключает `HttpResponse` для вызова или проверки ниже. |
| [L7](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L7) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L8](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L8) | <code>import org.springframework.beans.factory.annotation.Autowired;</code> | Подключает `Autowired` для вызова или проверки ниже. |
| [L9](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L9) | <code>import org.springframework.boot.test.context.SpringBootTest;</code> | Подключает `SpringBootTest` для запуска и настройки Spring Boot. |
| [L10](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L10) | <code>import org.springframework.core.env.Environment;</code> | Подключает `Environment` для вызова или проверки ниже. |
| [L11](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L11) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L12](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L12) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L14](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L14) | <code>@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,</code> | Поднимает Spring-контекст для интеграционной проверки сервиса. |
| [L15](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L15) | <code>        properties = &quot;spring.datasource.url=jdbc:h2:mem:customer-test;DB_CLOSE_DELAY=-1&quot;)</code> | Обновляет `properties` результатом выражения справа. |
| [L16](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L16) | <code>class CustomerApiTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L17](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L17) | <code>    @Autowired Environment environment;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L18](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L18) | <code>    private final HttpClient client = HttpClient.newHttpClient();</code> | Объявляет внутренний метод `newHttpClient` для использования внутри этого типа. |
| [L19](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L19) | <code>    private final TokenCodec tokens = new TokenCodec(&quot;local-development-secret-change-before-deployment&quot;);</code> | Объявляет внутренний метод `TokenCodec` для использования внутри этого типа. |
| [L21](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L21) | <code>    @Test void demoProfileRequiresOwnerOrStaff() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L22](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L22) | <code>        assertEquals(401, get(&quot;/api/v1/customers/demo&quot;, null).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L23](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L23) | <code>        assertEquals(403, get(&quot;/api/v1/customers/demo&quot;, token(&quot;other&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L24](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L24) | <code>        HttpResponse&lt;String&gt; own = get(&quot;/api/v1/customers/demo&quot;, token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER));</code> | Присваивает вычисленное значение переменной или полю. |
| [L25](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L25) | <code>        assertEquals(200, own.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L26](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L26) | <code>        assertTrue(own.body().contains(&quot;Сергей Иванов&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L27](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L27) | <code>        assertEquals(200, get(&quot;/api/v1/customers/demo/devices/mac&quot;,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L28](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L28) | <code>                token(&quot;staff&quot;, TokenCodec.Role.STAFF)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L29](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L29) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L31](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L31) | <code>    @Test void cannotReadAnotherCustomersDevice() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L32](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L32) | <code>        assertEquals(403, get(&quot;/api/v1/customers/demo/devices/mac&quot;,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L33](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L33) | <code>                token(&quot;other&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L34](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L34) | <code>        assertEquals(404, get(&quot;/api/v1/customers/demo/devices/unknown&quot;,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L35](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L35) | <code>                token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L36](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L36) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L38](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L38) | <code>    @Test void onlyStaffCanListAllCustomers() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L39](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L39) | <code>        assertEquals(401, get(&quot;/api/v1/customers&quot;, null).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L40](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L40) | <code>        assertEquals(403, get(&quot;/api/v1/customers&quot;, token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L41](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L41) | <code>        HttpResponse&lt;String&gt; response = get(&quot;/api/v1/customers&quot;, token(&quot;staff&quot;, TokenCodec.Role.STAFF));</code> | Присваивает вычисленное значение переменной или полю. |
| [L42](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L42) | <code>        assertEquals(200, response.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L43](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L43) | <code>        assertTrue(response.body().contains(&quot;Сергей Иванов&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L44](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L44) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L46](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L46) | <code>    private HttpResponse&lt;String&gt; get(String path, String token) throws Exception {</code> | Объявляет внутренний метод `get` для использования внутри этого типа. |
| [L47](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L47) | <code>        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).GET();</code> | Присваивает вычисленное значение переменной или полю. |
| [L48](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L48) | <code>        if (token != null) request.header(&quot;Authorization&quot;, &quot;Bearer &quot; + token);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L49](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L49) | <code>        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());</code> | Возвращает результат указанного выражения из текущего метода. |
| [L50](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L50) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L51](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L51) | <code>    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 60); }</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L52](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L52) | <code>    private URI uri(String path) {</code> | Объявляет внутренний метод `uri` для использования внутри этого типа. |
| [L53](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L53) | <code>        return URI.create(&quot;http://localhost:&quot; + environment.getProperty(&quot;local.server.port&quot;) + path);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L54](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L54) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L55](customer-service/src/test/java/ru/techfix/customer/CustomerApiTest.java#L55) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>catalog-service/build.gradle</code> — 1 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](catalog-service/build.gradle#L1) | <code>springBoot { mainClass = &#x27;ru.techfix.catalog.CatalogApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java</code> — 14 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L1) | <code>package ru.techfix.catalog;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L6](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L6) | <code>/** Запускает сервис справочников услуг и филиалов. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L7) | <code>@SpringBootApplication</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L8](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L8) | <code>public class CatalogApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L9](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L9) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L10](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L10) | <code>    public CatalogApplication() {}</code> | Объявляет метод `CatalogApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L12](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L12) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L13](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L13) | <code>     * Запускает Spring Boot сервис каталога.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L14](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L14) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L15](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L15) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L16](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L16) | <code>    public static void main(String[] args) { SpringApplication.run(CatalogApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L17](catalog-service/src/main/java/ru/techfix/catalog/CatalogApplication.java#L17) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java</code> — 127 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L1) | <code>package ru.techfix.catalog;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L3) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L4](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L4) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L5](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L5) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L6](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L6) | <code>import java.util.List;</code> | Подключает `List` для коллекций и служебных Java-типов. |
| [L7](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L7) | <code>import org.springframework.boot.CommandLineRunner;</code> | Подключает `CommandLineRunner` для запуска и настройки Spring Boot. |
| [L8](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L8) | <code>import org.springframework.context.annotation.Bean;</code> | Подключает `Bean` для вызова или проверки ниже. |
| [L9](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L9) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L10](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L10) | <code>import org.springframework.web.bind.annotation.GetMapping;</code> | Подключает `GetMapping` для обработки HTTP-запросов и ответов. |
| [L11](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L11) | <code>import org.springframework.web.bind.annotation.PathVariable;</code> | Подключает `PathVariable` для обработки HTTP-запросов и ответов. |
| [L12](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L12) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L13](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L13) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L14](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L14) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L15](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L15) | <code>import static org.springframework.http.HttpStatus.NOT_FOUND;</code> | Подключает `NOT_FOUND` для HTTP-статусов, заголовков и тела. |
| [L17](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L17) | <code>/** Отдаёт справочники услуг и филиалов для формы записи. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L18](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L18) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L19](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L19) | <code>@RequestMapping(&quot;/api/v1&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L20](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L20) | <code>public class CatalogController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L21](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L21) | <code>    private final ServiceRepository services;</code> | Объявляет внутреннее поле `services`; его тип и начальное значение указаны слева и справа. |
| [L22](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L22) | <code>    private final BranchRepository branches;</code> | Объявляет внутреннее поле `branches`; его тип и начальное значение указаны слева и справа. |
| [L24](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L24) | <code>    /** Подключает хранилища услуг и филиалов. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L25](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L25) | <code>    CatalogController(ServiceRepository services, BranchRepository branches) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L26](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L26) | <code>        this.services = services; this.branches = branches;</code> | Сохраняет полученную зависимость или значение в поле `services` объекта. |
| [L27](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L27) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L29](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L29) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L30](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L30) | <code>     * Возвращает услуги в алфавитном порядке названий.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L31](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L31) | <code>     * @return список доступных услуг</code> | JavaDoc описывает возвращаемое значение. |
| [L32](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L32) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L33](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L33) | <code>    @GetMapping(&quot;/services&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L34](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L34) | <code>    public List&lt;ServiceView&gt; services() {</code> | Объявляет метод `services`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L35](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L35) | <code>        return services.findAllByOrderByNameAsc().stream().map(CatalogController::view).toList();</code> | Возвращает результат указанного выражения из текущего метода. |
| [L36](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L36) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L38](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L38) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L39](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L39) | <code>     * Находит услугу по идентификатору.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L40](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L40) | <code>     * @param id идентификатор услуги</code> | JavaDoc описывает назначение входного параметра. |
| [L41](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L41) | <code>     * @return сведения об услуге</code> | JavaDoc описывает возвращаемое значение. |
| [L42](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L42) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L43](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L43) | <code>    @GetMapping(&quot;/services/{id}&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L44](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L44) | <code>    public ServiceView service(@PathVariable String id) {</code> | Объявляет метод `service`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L45](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L45) | <code>        return view(services.findById(id)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L46](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L46) | <code>                .orElseThrow(() -&gt; new ResponseStatusException(NOT_FOUND, &quot;Service not found&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L47](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L47) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L49](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L49) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L50](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L50) | <code>     * Возвращает филиалы в алфавитном порядке названий.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L51](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L51) | <code>     * @return список доступных филиалов</code> | JavaDoc описывает возвращаемое значение. |
| [L52](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L52) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L53](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L53) | <code>    @GetMapping(&quot;/branches&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L54](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L54) | <code>    public List&lt;BranchView&gt; branches() {</code> | Объявляет метод `branches`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L55](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L55) | <code>        return branches.findAllByOrderByNameAsc().stream().map(CatalogController::view).toList();</code> | Возвращает результат указанного выражения из текущего метода. |
| [L56](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L56) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L58](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L58) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L59](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L59) | <code>     * Находит филиал по идентификатору.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L60](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L60) | <code>     * @param id идентификатор филиала</code> | JavaDoc описывает назначение входного параметра. |
| [L61](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L61) | <code>     * @return сведения о филиале</code> | JavaDoc описывает возвращаемое значение. |
| [L62](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L62) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L63](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L63) | <code>    @GetMapping(&quot;/branches/{id}&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L64](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L64) | <code>    public BranchView branch(@PathVariable String id) {</code> | Объявляет метод `branch`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L65](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L65) | <code>        return view(branches.findById(id)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L66](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L66) | <code>                .orElseThrow(() -&gt; new ResponseStatusException(NOT_FOUND, &quot;Branch not found&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L67](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L67) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L69](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L69) | <code>    /** Преобразует запись БД в ответ API услуги. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L70](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L70) | <code>    private static ServiceView view(ServiceEntity value) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L71](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L71) | <code>        return new ServiceView(value.id, value.name, value.priceFrom, value.description);</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L72](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L72) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L73](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L73) | <code>    /** Преобразует запись БД в ответ API филиала. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L74](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L74) | <code>    private static BranchView view(BranchEntity value) { return new BranchView(value.id, value.name); }</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L76](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L76) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L77](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L77) | <code>     * Услуга с минимальной стоимостью в рублях.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L78](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L78) | <code>     * @param id идентификатор услуги для создания заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L79](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L79) | <code>     * @param name название для интерфейса клиента</code> | JavaDoc описывает назначение входного параметра. |
| [L80](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L80) | <code>     * @param priceFrom начальная стоимость в рублях</code> | JavaDoc описывает назначение входного параметра. |
| [L81](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L81) | <code>     * @param description краткое описание работ</code> | JavaDoc описывает назначение входного параметра. |
| [L82](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L82) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L83](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L83) | <code>    public record ServiceView(String id, String name, int priceFrom, String description) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L84](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L84) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L85](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L85) | <code>     * Филиал, доступный для записи.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L86](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L86) | <code>     * @param id идентификатор филиала</code> | JavaDoc описывает назначение входного параметра. |
| [L87](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L87) | <code>     * @param name отображаемое название филиала</code> | JavaDoc описывает назначение входного параметра. |
| [L88](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L88) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L89](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L89) | <code>    public record BranchView(String id, String name) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L90](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L90) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L92](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L92) | <code>/** Сохранённая услуга ремонта. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L93](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L93) | <code>@Entity @Table(name = &quot;repair_services&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L94](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L94) | <code>class ServiceEntity {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L95](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L95) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L96](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L96) | <code>    String name;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L97](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L97) | <code>    int priceFrom;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L98](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L98) | <code>    String description;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L99](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L99) | <code>    protected ServiceEntity() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L100](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L100) | <code>    ServiceEntity(String id, String name, int priceFrom, String description) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L101](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L101) | <code>        this.id = id; this.name = name; this.priceFrom = priceFrom; this.description = description;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L102](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L102) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L103](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L103) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L105](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L105) | <code>/** Сохранённый филиал. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L106](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L106) | <code>@Entity @Table(name = &quot;branches&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L107](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L107) | <code>class BranchEntity {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L108](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L108) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L109](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L109) | <code>    String name;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L110](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L110) | <code>    protected BranchEntity() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L111](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L111) | <code>    BranchEntity(String id, String name) { this.id = id; this.name = name; }</code> | Присваивает вычисленное значение переменной или полю. |
| [L112](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L112) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L114](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L114) | <code>/** Запросы услуг с сортировкой по названию. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L115](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L115) | <code>interface ServiceRepository extends JpaRepository&lt;ServiceEntity, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L116](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L116) | <code>    List&lt;ServiceEntity&gt; findAllByOrderByNameAsc();</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L117](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L117) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L118](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L118) | <code>/** Запросы филиалов с сортировкой по названию. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L119](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L119) | <code>interface BranchRepository extends JpaRepository&lt;BranchEntity, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L120](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L120) | <code>    List&lt;BranchEntity&gt; findAllByOrderByNameAsc();</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L121](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L121) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L123](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L123) | <code>/** Наполняет пустой каталог демонстрационными данными. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L124](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L124) | <code>@org.springframework.context.annotation.Configuration</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L125](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L125) | <code>class CatalogSeed {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L126](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L126) | <code>    /** Создаёт услуги и филиалы только в пустых справочниках. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L127](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L127) | <code>    @Bean CommandLineRunner seedCatalog(ServiceRepository services, BranchRepository branches) {</code> | Регистрирует возвращаемый объект как компонент Spring. |
| [L128](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L128) | <code>        return args -&gt; {</code> | Возвращает результат указанного выражения из текущего метода. |
| [L129](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L129) | <code>            if (services.count() == 0) services.saveAll(List.of(</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L130](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L130) | <code>                    new ServiceEntity(&quot;diag&quot;, &quot;Диагностика устройства&quot;, 1500, &quot;Проверка основных узлов и поиск неисправности&quot;),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L131](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L131) | <code>                    new ServiceEntity(&quot;battery&quot;, &quot;Замена аккумулятора&quot;, 4200, &quot;Установка новой батареи&quot;),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L132](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L132) | <code>                    new ServiceEntity(&quot;clean&quot;, &quot;Чистка системы охлаждения&quot;, 2500, &quot;Удаление пыли и профилактика перегрева&quot;),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L133](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L133) | <code>                    new ServiceEntity(&quot;screen&quot;, &quot;Ремонт экрана&quot;, 6900, &quot;Замена повреждённого дисплея&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L134](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L134) | <code>            if (branches.count() == 0) branches.saveAll(List.of(</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L135](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L135) | <code>                    new BranchEntity(&quot;lenina&quot;, &quot;Сервисный центр на Ленина&quot;),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L136](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L136) | <code>                    new BranchEntity(&quot;sovetskaya&quot;, &quot;Филиал на Советской&quot;),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L137](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L137) | <code>                    new BranchEntity(&quot;visit&quot;, &quot;Выездной мастер&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L138](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L138) | <code>        };</code> | Закрывает предыдущий блок кода. |
| [L139](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L139) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L140](catalog-service/src/main/java/ru/techfix/catalog/CatalogController.java#L140) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>catalog-service/src/main/resources/application.yml</code> — 21 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](catalog-service/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](catalog-service/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8082}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](catalog-service/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](catalog-service/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](catalog-service/src/main/resources/application.yml#L5) | <code>    name: catalog-service</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](catalog-service/src/main/resources/application.yml#L6) | <code>  datasource:</code> | Открывает вложенную группу настройки «datasource». |
| [L7](catalog-service/src/main/resources/application.yml#L7) | <code>    url: ${DB_URL:jdbc:h2:file:./data/catalog;DB_CLOSE_ON_EXIT=FALSE}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](catalog-service/src/main/resources/application.yml#L8) | <code>    username: ${DB_USER:sa}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](catalog-service/src/main/resources/application.yml#L9) | <code>    password: ${DB_PASSWORD:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](catalog-service/src/main/resources/application.yml#L10) | <code>  jpa:</code> | Открывает вложенную группу настройки «jpa». |
| [L11](catalog-service/src/main/resources/application.yml#L11) | <code>    hibernate:</code> | Открывает вложенную группу настройки «hibernate». |
| [L12](catalog-service/src/main/resources/application.yml#L12) | <code>      ddl-auto: validate</code> | Задаёт значение параметра «ddl-auto» для контейнера или Spring. |
| [L13](catalog-service/src/main/resources/application.yml#L13) | <code>    open-in-view: false</code> | Задаёт значение параметра «open-in-view» для контейнера или Spring. |
| [L14](catalog-service/src/main/resources/application.yml#L14) | <code>  flyway:</code> | Открывает вложенную группу настройки «flyway». |
| [L15](catalog-service/src/main/resources/application.yml#L15) | <code>    enabled: true</code> | Задаёт значение параметра «enabled» для контейнера или Spring. |
| [L16](catalog-service/src/main/resources/application.yml#L16) | <code>    baseline-on-migrate: true</code> | Задаёт значение параметра «baseline-on-migrate» для контейнера или Spring. |
| [L17](catalog-service/src/main/resources/application.yml#L17) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L18](catalog-service/src/main/resources/application.yml#L18) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L19](catalog-service/src/main/resources/application.yml#L19) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L20](catalog-service/src/main/resources/application.yml#L20) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L21](catalog-service/src/main/resources/application.yml#L21) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>catalog-service/src/main/resources/db/migration/V1__init.sql</code> — 10 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](catalog-service/src/main/resources/db/migration/V1__init.sql#L1) | <code>CREATE TABLE repair_services (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](catalog-service/src/main/resources/db/migration/V1__init.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](catalog-service/src/main/resources/db/migration/V1__init.sql#L3) | <code>  name VARCHAR(255),</code> | Объявляет столбец `name`; SQL-тип и ограничение NULL записаны рядом. |
| [L4](catalog-service/src/main/resources/db/migration/V1__init.sql#L4) | <code>  price_from INTEGER NOT NULL,</code> | Объявляет столбец `price_from`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](catalog-service/src/main/resources/db/migration/V1__init.sql#L5) | <code>  description VARCHAR(255)</code> | Объявляет столбец `description`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](catalog-service/src/main/resources/db/migration/V1__init.sql#L6) | <code>);</code> | Завершает объявление таблицы и её ограничений. |
| [L7](catalog-service/src/main/resources/db/migration/V1__init.sql#L7) | <code>CREATE TABLE branches (</code> | Создаёт таблицу в базе данного сервиса. |
| [L8](catalog-service/src/main/resources/db/migration/V1__init.sql#L8) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L9](catalog-service/src/main/resources/db/migration/V1__init.sql#L9) | <code>  name VARCHAR(255)</code> | Объявляет столбец `name`; SQL-тип и ограничение NULL записаны рядом. |
| [L10](catalog-service/src/main/resources/db/migration/V1__init.sql#L10) | <code>);</code> | Завершает объявление таблицы и её ограничений. |

</details>

<details><summary><code>catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java</code> — 20 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L1) | <code>package ru.techfix.catalog;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L3) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L4](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L4) | <code>import org.springframework.beans.factory.annotation.Autowired;</code> | Подключает `Autowired` для вызова или проверки ниже. |
| [L5](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L5) | <code>import org.springframework.boot.test.context.SpringBootTest;</code> | Подключает `SpringBootTest` для запуска и настройки Spring Boot. |
| [L6](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L6) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L7](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L7) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L9](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L9) | <code>@SpringBootTest(properties = &quot;spring.datasource.url=jdbc:h2:mem:catalog-test;DB_CLOSE_DELAY=-1&quot;)</code> | Поднимает Spring-контекст для интеграционной проверки сервиса. |
| [L10](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L10) | <code>class CatalogControllerTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L11](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L11) | <code>    @Autowired CatalogController catalog;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L13](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L13) | <code>    @Test void seededCatalogIsSortedAndContainsBookingReferences() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L14](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L14) | <code>        assertEquals(4, catalog.services().size());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L15](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L15) | <code>        assertEquals(&quot;Замена аккумулятора&quot;, catalog.service(&quot;battery&quot;).name());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L16](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L16) | <code>        assertEquals(&quot;Сервисный центр на Ленина&quot;, catalog.branch(&quot;lenina&quot;).name());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L17](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L17) | <code>        assertEquals(3, catalog.branches().size());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L18](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L18) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L20](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L20) | <code>    @Test void unknownReferenceIsNotFound() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L21](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L21) | <code>        assertThrows(ResponseStatusException.class, () -&gt; catalog.service(&quot;unknown&quot;));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L22](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L22) | <code>        assertThrows(ResponseStatusException.class, () -&gt; catalog.branch(&quot;unknown&quot;));</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L23](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L23) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L24](catalog-service/src/test/java/ru/techfix/catalog/CatalogControllerTest.java#L24) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>request-service/build.gradle</code> — 2 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/build.gradle#L1) | <code>dependencies { implementation project(&#x27;:security-common&#x27;) }</code> | Подключает платформу версий или библиотеку для указанного этапа сборки. |
| [L2](request-service/build.gradle#L2) | <code>springBoot { mainClass = &#x27;ru.techfix.request.RequestApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>request-service/src/main/java/ru/techfix/request/ReferenceClient.java</code> — 70 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L1) | <code>package ru.techfix.request;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L3) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L4](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L4) | <code>import org.springframework.stereotype.Component;</code> | Подключает `Component` для вызова или проверки ниже. |
| [L5](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L5) | <code>import org.springframework.web.client.RestClient;</code> | Подключает `RestClient` для обработки HTTP-запросов и ответов. |
| [L6](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L6) | <code>import org.springframework.web.client.RestClientException;</code> | Подключает `RestClientException` для обработки HTTP-запросов и ответов. |
| [L7](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L7) | <code>import org.springframework.web.client.RestClientResponseException;</code> | Подключает `RestClientResponseException` для обработки HTTP-запросов и ответов. |
| [L8](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L8) | <code>import org.springframework.http.client.SimpleClientHttpRequestFactory;</code> | Подключает `SimpleClientHttpRequestFactory` для HTTP-статусов, заголовков и тела. |
| [L9](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L9) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L10](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L10) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L11](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L11) | <code>import static org.springframework.http.HttpStatus.BAD_REQUEST;</code> | Подключает `BAD_REQUEST` для HTTP-статусов, заголовков и тела. |
| [L12](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L12) | <code>import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;</code> | Подключает `SERVICE_UNAVAILABLE` для HTTP-статусов, заголовков и тела. |
| [L14](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L14) | <code>/** Проверяет клиента, устройство, услугу и филиал в соседних сервисах. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L15](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L15) | <code>@Component</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L16](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L16) | <code>class ReferenceClient {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L17](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L17) | <code>    private final RestClient customers;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L18](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L18) | <code>    private final RestClient catalog;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L19](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L19) | <code>    private final TokenCodec tokens;</code> | Объявляет внутреннее поле `tokens`; его тип и начальное значение указаны слева и справа. |
| [L21](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L21) | <code>    /** Настраивает HTTP-клиенты с таймаутами и токеном внутреннего сервиса. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L22](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L22) | <code>    ReferenceClient(@Value(&quot;${techfix.customer-url}&quot;) String customerUrl,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L23](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L23) | <code>            @Value(&quot;${techfix.catalog-url}&quot;) String catalogUrl,</code> | Подставляет значение из конфигурации Spring. |
| [L24](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L24) | <code>            @Value(&quot;${techfix.token-secret}&quot;) String secret) {</code> | Подставляет значение из конфигурации Spring. |
| [L25](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L25) | <code>        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L26](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L26) | <code>        factory.setConnectTimeout(3000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L27](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L27) | <code>        factory.setReadTimeout(3000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L28](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L28) | <code>        this.customers = RestClient.builder().baseUrl(customerUrl).requestFactory(factory).build();</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L29](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L29) | <code>        this.catalog = RestClient.builder().baseUrl(catalogUrl).requestFactory(factory).build();</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L30](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L30) | <code>        this.tokens = new TokenCodec(secret);</code> | Сохраняет полученную зависимость или значение в поле `tokens` объекта. |
| [L31](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L31) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L33](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L33) | <code>    /** Проверяет существование клиента. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L34](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L34) | <code>    void requireCustomer(String id) {</code> | Объявляет метод `requireCustomer`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L35](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L35) | <code>        read(customers, &quot;/api/v1/customers/{id}&quot;, CustomerRef.class, id);</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L36](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L36) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L38](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L38) | <code>    /** Проверяет, что устройство принадлежит указанному клиенту. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L39](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L39) | <code>    DeviceRef requireDevice(String customerId, String deviceId) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L40](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L40) | <code>        return read(customers, &quot;/api/v1/customers/{customerId}/devices/{deviceId}&quot;,</code> | Возвращает результат указанного выражения из текущего метода. |
| [L41](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L41) | <code>                DeviceRef.class, customerId, deviceId);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L42](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L42) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L44](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L44) | <code>    /** Возвращает проверенную услугу для снимка заявки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L45](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L45) | <code>    ServiceRef requireService(String id) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L46](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L46) | <code>        return read(catalog, &quot;/api/v1/services/{id}&quot;, ServiceRef.class, id);</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L47](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L47) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L49](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L49) | <code>    /** Возвращает проверенный филиал для снимка заявки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L50](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L50) | <code>    BranchRef requireBranch(String id) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L51](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L51) | <code>        return read(catalog, &quot;/api/v1/branches/{id}&quot;, BranchRef.class, id);</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L52](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L52) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L54](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L54) | <code>    /** Преобразует отсутствие ссылки в HTTP 400, а недоступность сервиса — в HTTP 503. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L55](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L55) | <code>    private &lt;T&gt; T read(RestClient client, String path, Class&lt;T&gt; type, Object... ids) {</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L56](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L56) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L57](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L57) | <code>            T value = client.get().uri(path, ids).headers(headers -&gt;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L58](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L58) | <code>                    headers.setBearerAuth(tokens.issue(&quot;request-service&quot;, TokenCodec.Role.SERVICE, 60)))</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L59](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L59) | <code>                    .retrieve().body(type);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L60](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L60) | <code>            if (value == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, &quot;Empty reference response&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L61](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L61) | <code>            return value;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L62](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L62) | <code>        } catch (RestClientResponseException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L63](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L63) | <code>            if (error.getStatusCode().value() == 404)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L64](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L64) | <code>                throw new ResponseStatusException(BAD_REQUEST, &quot;Unknown customer, device, service or branch&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L65](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L65) | <code>            throw new ResponseStatusException(SERVICE_UNAVAILABLE, &quot;Reference service unavailable&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L66](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L66) | <code>        } catch (RestClientException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L67](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L67) | <code>            throw new ResponseStatusException(SERVICE_UNAVAILABLE, &quot;Reference service unavailable&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L68](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L68) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L69](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L69) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L71](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L71) | <code>    /** Минимальные данные клиента для проверки существования. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L72](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L72) | <code>    record CustomerRef(String id) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L73](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L73) | <code>    /** Идентификатор и название устройства владельца. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L74](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L74) | <code>    record DeviceRef(String id, String model) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L75](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L75) | <code>    /** Идентификатор и название услуги. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L76](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L76) | <code>    record ServiceRef(String id, String name) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L77](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L77) | <code>    /** Идентификатор и название филиала. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L78](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L78) | <code>    record BranchRef(String id, String name) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L79](request-service/src/main/java/ru/techfix/request/ReferenceClient.java#L79) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>request-service/src/main/java/ru/techfix/request/RepairRequestController.java</code> — 245 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L1) | <code>package ru.techfix.request;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L3) | <code>import jakarta.persistence.Column;</code> | Подключает `Column` для JPA-отображения сущностей и транзакций. |
| [L4](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L4) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L5](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L5) | <code>import jakarta.persistence.EnumType;</code> | Подключает `EnumType` для JPA-отображения сущностей и транзакций. |
| [L6](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L6) | <code>import jakarta.persistence.Enumerated;</code> | Подключает `Enumerated` для JPA-отображения сущностей и транзакций. |
| [L7](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L7) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L8](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L8) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L9](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L9) | <code>import jakarta.persistence.Version;</code> | Подключает `Version` для JPA-отображения сущностей и транзакций. |
| [L10](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L10) | <code>import jakarta.validation.Valid;</code> | Подключает `Valid` для проверки входных данных. |
| [L11](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L11) | <code>import jakarta.validation.constraints.Future;</code> | Подключает `Future` для проверки входных данных. |
| [L12](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L12) | <code>import jakarta.validation.constraints.NotBlank;</code> | Подключает `NotBlank` для проверки входных данных. |
| [L13](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L13) | <code>import jakarta.validation.constraints.NotNull;</code> | Подключает `NotNull` для проверки входных данных. |
| [L14](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L14) | <code>import jakarta.validation.constraints.Size;</code> | Подключает `Size` для проверки входных данных. |
| [L15](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L15) | <code>import jakarta.transaction.Transactional;</code> | Подключает `Transactional` для вызова или проверки ниже. |
| [L16](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L16) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L17](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L17) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L18](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L18) | <code>import java.util.List;</code> | Подключает `List` для коллекций и служебных Java-типов. |
| [L19](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L19) | <code>import java.util.UUID;</code> | Подключает `UUID` для коллекций и служебных Java-типов. |
| [L20](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L20) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L21](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L21) | <code>import org.springframework.orm.ObjectOptimisticLockingFailureException;</code> | Подключает `ObjectOptimisticLockingFailureException` для вызова или проверки ниже. |
| [L22](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L22) | <code>import org.springframework.http.ResponseEntity;</code> | Подключает `ResponseEntity` для HTTP-статусов, заголовков и тела. |
| [L23](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L23) | <code>import org.springframework.web.bind.annotation.GetMapping;</code> | Подключает `GetMapping` для обработки HTTP-запросов и ответов. |
| [L24](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L24) | <code>import org.springframework.web.bind.annotation.PatchMapping;</code> | Подключает `PatchMapping` для обработки HTTP-запросов и ответов. |
| [L25](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L25) | <code>import org.springframework.web.bind.annotation.PathVariable;</code> | Подключает `PathVariable` для обработки HTTP-запросов и ответов. |
| [L26](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L26) | <code>import org.springframework.web.bind.annotation.PostMapping;</code> | Подключает `PostMapping` для обработки HTTP-запросов и ответов. |
| [L27](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L27) | <code>import org.springframework.web.bind.annotation.RequestBody;</code> | Подключает `RequestBody` для обработки HTTP-запросов и ответов. |
| [L28](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L28) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L29](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L29) | <code>import org.springframework.web.bind.annotation.RequestParam;</code> | Подключает `RequestParam` для обработки HTTP-запросов и ответов. |
| [L30](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L30) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L31](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L31) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L32](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L32) | <code>import static org.springframework.http.HttpStatus.CONFLICT;</code> | Подключает `CONFLICT` для HTTP-статусов, заголовков и тела. |
| [L33](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L33) | <code>import static org.springframework.http.HttpStatus.NOT_FOUND;</code> | Подключает `NOT_FOUND` для HTTP-статусов, заголовков и тела. |
| [L34](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L34) | <code>import ru.techfix.security.AccessControl;</code> | Подключает `AccessControl` для общей проверки токенов и ролей. |
| [L35](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L35) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L37](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L37) | <code>/** Создаёт заявки, выдаёт их клиенту и управляет переходами статусов. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L38](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L38) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L39](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L39) | <code>@RequestMapping(&quot;/api/v1/requests&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L40](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L40) | <code>public class RepairRequestController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L41](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L41) | <code>    private final RepairRequestRepository requests;</code> | Объявляет внутреннее поле `requests`; его тип и начальное значение указаны слева и справа. |
| [L42](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L42) | <code>    private final ReferenceClient references;</code> | Объявляет внутреннее поле `references`; его тип и начальное значение указаны слева и справа. |
| [L43](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L43) | <code>    private final AccessControl access;</code> | Объявляет внутреннее поле `access`; его тип и начальное значение указаны слева и справа. |
| [L44](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L44) | <code>    private final ScheduleClient schedule;</code> | Объявляет внутреннее поле `schedule`; его тип и начальное значение указаны слева и справа. |
| [L45](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L45) | <code>    private final RequestOutboxRepository outbox;</code> | Объявляет внутреннее поле `outbox`; его тип и начальное значение указаны слева и справа. |
| [L47](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L47) | <code>    /** Подключает хранилище, справочники, расписание и очередь событий. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L48](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L48) | <code>    RepairRequestController(RepairRequestRepository requests, ReferenceClient references,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L49](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L49) | <code>            AccessControl access, ScheduleClient schedule, RequestOutboxRepository outbox) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L50](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L50) | <code>        this.requests = requests; this.references = references; this.access = access;</code> | Сохраняет полученную зависимость или значение в поле `requests` объекта. |
| [L51](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L51) | <code>        this.schedule = schedule; this.outbox = outbox;</code> | Сохраняет полученную зависимость или значение в поле `schedule` объекта. |
| [L52](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L52) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L54](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L54) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L55](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L55) | <code>     * Проверяет ссылки, резервирует интервал и сохраняет подтверждённую заявку.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L56](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L56) | <code>     * При ошибке сохранения пытается освободить созданную бронь.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L57](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L57) | <code>     * @param input устройство, услуга, филиал и время визита</code> | JavaDoc описывает назначение входного параметра. |
| [L58](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L58) | <code>     * @return HTTP 201 и созданная заявка</code> | JavaDoc описывает возвращаемое значение. |
| [L59](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L59) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L60](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L60) | <code>    @PostMapping</code> | Связывает метод с HTTP POST указанного пути. |
| [L61](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L61) | <code>    @Transactional</code> | Выполняет изменения этого метода в одной транзакции его базы. |
| [L62](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L62) | <code>    public ResponseEntity&lt;RequestView&gt; create(@Valid @RequestBody NewRequest input) {</code> | Объявляет метод `create`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L63](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L63) | <code>        access.requireOwnerOrStaff(input.customerId());</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L64](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L64) | <code>        references.requireCustomer(input.customerId());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L65](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L65) | <code>        ReferenceClient.DeviceRef device = references.requireDevice(input.customerId(), input.deviceId());</code> | Присваивает вычисленное значение переменной или полю. |
| [L66](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L66) | <code>        ReferenceClient.ServiceRef service = references.requireService(input.serviceId());</code> | Присваивает вычисленное значение переменной или полю. |
| [L67](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L67) | <code>        ReferenceClient.BranchRef branch = references.requireBranch(input.branchId());</code> | Присваивает вычисленное значение переменной или полю. |
| [L68](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L68) | <code>        String id = UUID.randomUUID().toString();</code> | Присваивает вычисленное значение переменной или полю. |
| [L69](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L69) | <code>        schedule.reserve(id, branch.id(), input.visitAt());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L70](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L70) | <code>        RepairRequestEntity saved;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L71](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L71) | <code>        try { saved = requests.saveAndFlush(new RepairRequestEntity(id,</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L72](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L72) | <code>                input.customerId(), device.id(), device.model(), service.id(), service.name(),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L73](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L73) | <code>                branch.id(), branch.name(), input.visitAt(), input.note()));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L74](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L74) | <code>            outbox.saveAndFlush(new RequestOutbox(id, input.customerId(), OutboxKind.NOTIFY,</code> | Сохраняет сущность и сразу отправляет SQL в БД для обнаружения ограничения. |
| [L75](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L75) | <code>                    &quot;CONFIRMED&quot;, &quot;Запись на ремонт подтверждена&quot;)); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L76](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L76) | <code>        catch (RuntimeException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L77](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L77) | <code>            try { schedule.release(id); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L78](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L78) | <code>            catch (RuntimeException releaseError) { error.addSuppressed(releaseError); }</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L79](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L79) | <code>            throw error;</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L80](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L80) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L81](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L81) | <code>        return ResponseEntity.created(URI.create(&quot;/api/v1/requests/&quot; + saved.id)).body(view(saved));</code> | Возвращает явно сформированный HTTP-ответ; статус, заголовки и тело определяются выражением. |
| [L82](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L82) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L84](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L84) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L85](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L85) | <code>     * Возвращает заявки клиента от новых к старым.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L86](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L86) | <code>     * @param customerId идентификатор владельца заявок</code> | JavaDoc описывает назначение входного параметра. |
| [L87](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L87) | <code>     * @return список принадлежащих ему заявок</code> | JavaDoc описывает возвращаемое значение. |
| [L88](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L88) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L89](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L89) | <code>    @GetMapping</code> | Связывает метод с HTTP GET указанного пути. |
| [L90](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L90) | <code>    public List&lt;RequestView&gt; list(@RequestParam String customerId) {</code> | Объявляет метод `list`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L91](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L91) | <code>        access.requireOwnerOrStaff(customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L92](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L92) | <code>        references.requireCustomer(customerId);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L93](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L93) | <code>        return requests.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()</code> | Возвращает результат указанного выражения из текущего метода. |
| [L94](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L94) | <code>                .map(RepairRequestController::view).toList();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L95](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L95) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L97](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L97) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L98](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L98) | <code>     * Возвращает все заявки сотруднику от новых к старым.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L99](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L99) | <code>     * Маршрут отделён от списка конкретного клиента, чтобы не ослаблять его</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L100](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L100) | <code>     * проверку владельца и не делать параметр {@code customerId} неоднозначным.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L101](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L101) | <code>     * @return полный список заявок для административной консоли</code> | JavaDoc описывает возвращаемое значение. |
| [L102](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L102) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L103](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L103) | <code>    @GetMapping(&quot;/all&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L104](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L104) | <code>    public List&lt;RequestView&gt; all() {</code> | Объявляет метод `all`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L105](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L105) | <code>        access.require(TokenCodec.Role.STAFF);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L106](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L106) | <code>        return requests.findAllByOrderByCreatedAtDesc().stream()</code> | Возвращает результат указанного выражения из текущего метода. |
| [L107](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L107) | <code>                .map(RepairRequestController::view).toList();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L108](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L108) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L110](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L110) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L111](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L111) | <code>     * Возвращает последнюю заявку в работе или HTTP 204.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L112](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L112) | <code>     * @param customerId идентификатор владельца заявок</code> | JavaDoc описывает назначение входного параметра. |
| [L113](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L113) | <code>     * @return активная заявка либо пустой ответ</code> | JavaDoc описывает возвращаемое значение. |
| [L114](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L114) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L115](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L115) | <code>    @GetMapping(&quot;/active&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L116](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L116) | <code>    public ResponseEntity&lt;RequestView&gt; active(@RequestParam String customerId) {</code> | Объявляет метод `active`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L117](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L117) | <code>        access.requireOwnerOrStaff(customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L118](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L118) | <code>        references.requireCustomer(customerId);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L119](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L119) | <code>        return requests.findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(customerId, RequestStatus.IN_PROGRESS)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L120](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L120) | <code>                .map(RepairRequestController::view).map(ResponseEntity::ok)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L121](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L121) | <code>                .orElseGet(() -&gt; ResponseEntity.noContent().build());</code> | Собирает HTTP-ответ с явным статусом и при необходимости телом или Location. |
| [L122](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L122) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L124](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L124) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L125](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L125) | <code>     * Возвращает заявку после проверки доступа к данным её владельца.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L126](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L126) | <code>     * @param id идентификатор заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L127](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L127) | <code>     * @return данные найденной заявки</code> | JavaDoc описывает возвращаемое значение. |
| [L128](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L128) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L129](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L129) | <code>    @GetMapping(&quot;/{id}&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L130](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L130) | <code>    public RequestView get(@PathVariable String id) {</code> | Объявляет метод `get`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L131](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L131) | <code>        RepairRequestEntity value = find(id);</code> | Присваивает вычисленное значение переменной или полю. |
| [L132](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L132) | <code>        access.requireOwnerOrStaff(value.customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L133](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L133) | <code>        return view(value);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L134](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L134) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L136](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L136) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L137](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L137) | <code>     * Применяет допустимый переход статуса и записывает события в outbox.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L138](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L138) | <code>     * Отмена заявки также ставит освобождение брони в очередь.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L139](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L139) | <code>     * @param id идентификатор заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L140](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L140) | <code>     * @param input целевой статус</code> | JavaDoc описывает назначение входного параметра. |
| [L141](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L141) | <code>     * @return обновлённая заявка</code> | JavaDoc описывает возвращаемое значение. |
| [L142](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L142) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L143](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L143) | <code>    @PatchMapping(&quot;/{id}/status&quot;)</code> | Связывает метод с HTTP PATCH указанного пути. |
| [L144](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L144) | <code>    @Transactional</code> | Выполняет изменения этого метода в одной транзакции его базы. |
| [L145](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L145) | <code>    public RequestView changeStatus(@PathVariable String id, @Valid @RequestBody StatusChange input) {</code> | Объявляет метод `changeStatus`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L146](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L146) | <code>        access.require(TokenCodec.Role.STAFF);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L147](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L147) | <code>        RepairRequestEntity value = find(id);</code> | Присваивает вычисленное значение переменной или полю. |
| [L148](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L148) | <code>        boolean valid = switch (value.status) {</code> | Присваивает вычисленное значение переменной или полю. |
| [L149](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L149) | <code>            case CONFIRMED -&gt; input.status() == RequestStatus.IN_PROGRESS &#124;&#124; input.status() == RequestStatus.CANCELLED;</code> | Задаёт правило для данного варианта состояния в switch. |
| [L150](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L150) | <code>            case IN_PROGRESS -&gt; input.status() == RequestStatus.DONE;</code> | Задаёт правило для данного варианта состояния в switch. |
| [L151](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L151) | <code>            case DONE, CANCELLED -&gt; false;</code> | Задаёт правило для данного варианта состояния в switch. |
| [L152](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L152) | <code>        };</code> | Закрывает предыдущий блок кода. |
| [L153](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L153) | <code>        if (!valid) throw new ResponseStatusException(CONFLICT, &quot;Invalid status transition&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L154](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L154) | <code>        value.status = input.status();</code> | Обновляет `value.status` результатом выражения справа. |
| [L155](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L155) | <code>        if (value.status == RequestStatus.DONE &#124;&#124; value.status == RequestStatus.CANCELLED)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L156](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L156) | <code>            value.closedAt = OffsetDateTime.now();</code> | Обновляет `value.closedAt` результатом выражения справа. |
| [L157](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L157) | <code>        RequestView updated;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L158](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L158) | <code>        try { updated = view(requests.saveAndFlush(value)); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L159](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L159) | <code>        catch (ObjectOptimisticLockingFailureException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L160](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L160) | <code>            throw new ResponseStatusException(CONFLICT, &quot;Request changed concurrently&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L161](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L161) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L162](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L162) | <code>        outbox.save(new RequestOutbox(id, value.customerId, OutboxKind.NOTIFY,</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L163](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L163) | <code>                value.status.name(), &quot;Статус заявки: &quot; + value.status.name()));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L164](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L164) | <code>        if (value.status == RequestStatus.CANCELLED)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L165](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L165) | <code>            outbox.save(new RequestOutbox(id, value.customerId, OutboxKind.RELEASE_SLOT,</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L166](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L166) | <code>                    &quot;CANCELLED&quot;, &quot;Release reservation&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L167](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L167) | <code>        return updated;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L168](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L168) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L170](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L170) | <code>    /** Находит заявку или возвращает HTTP 404. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L171](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L171) | <code>    private RepairRequestEntity find(String id) {</code> | Объявляет внутренний метод `find` для использования внутри этого типа. |
| [L172](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L172) | <code>        return requests.findById(id)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L173](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L173) | <code>                .orElseThrow(() -&gt; new ResponseStatusException(NOT_FOUND, &quot;Request not found&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L174](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L174) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L176](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L176) | <code>    /** Формирует снимок заявки для API. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L177](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L177) | <code>    private static RequestView view(RepairRequestEntity value) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L178](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L178) | <code>        return new RequestView(value.id, value.customerId, value.deviceId, value.deviceModel,</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L179](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L179) | <code>                value.serviceId, value.serviceName, value.branchId, value.branchName,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L180](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L180) | <code>                value.visitAt, value.note, value.status, value.createdAt, value.closedAt);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L181](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L181) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L183](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L183) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L184](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L184) | <code>     * Проверяемые данные записи на ремонт.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L185](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L185) | <code>     * @param customerId клиент, который делает запись</code> | JavaDoc описывает назначение входного параметра. |
| [L186](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L186) | <code>     * @param deviceId принадлежащее ему устройство</code> | JavaDoc описывает назначение входного параметра. |
| [L187](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L187) | <code>     * @param serviceId выбранная услуга</code> | JavaDoc описывает назначение входного параметра. |
| [L188](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L188) | <code>     * @param branchId выбранный филиал</code> | JavaDoc описывает назначение входного параметра. |
| [L189](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L189) | <code>     * @param visitAt будущее время визита с часовым поясом</code> | JavaDoc описывает назначение входного параметра. |
| [L190](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L190) | <code>     * @param note необязательный комментарий длиной до 1000 символов</code> | JavaDoc описывает назначение входного параметра. |
| [L191](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L191) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L192](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L192) | <code>    public record NewRequest(@NotBlank String customerId, @NotBlank String deviceId,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L193](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L193) | <code>            @NotBlank String serviceId, @NotBlank String branchId,</code> | Требует непустую строку, состоящую не только из пробелов. |
| [L194](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L194) | <code>            @NotNull @Future OffsetDateTime visitAt, @Size(max = 1000) String note) {}</code> | Требует значение, отличное от null. |
| [L195](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L195) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L196](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L196) | <code>     * Новый статус заявки, заданный сотрудником.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L197](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L197) | <code>     * @param status целевое состояние</code> | JavaDoc описывает назначение входного параметра. |
| [L198](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L198) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L199](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L199) | <code>    public record StatusChange(@NotNull RequestStatus status) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L200](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L200) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L201](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L201) | <code>     * Данные заявки, включая названия справочников на момент записи.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L202](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L202) | <code>     * @param id идентификатор заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L203](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L203) | <code>     * @param customerId владелец заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L204](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L204) | <code>     * @param deviceId идентификатор устройства</code> | JavaDoc описывает назначение входного параметра. |
| [L205](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L205) | <code>     * @param deviceModel модель устройства на момент записи</code> | JavaDoc описывает назначение входного параметра. |
| [L206](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L206) | <code>     * @param serviceId идентификатор услуги</code> | JavaDoc описывает назначение входного параметра. |
| [L207](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L207) | <code>     * @param serviceName название услуги на момент записи</code> | JavaDoc описывает назначение входного параметра. |
| [L208](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L208) | <code>     * @param branchId идентификатор филиала</code> | JavaDoc описывает назначение входного параметра. |
| [L209](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L209) | <code>     * @param branchName название филиала на момент записи</code> | JavaDoc описывает назначение входного параметра. |
| [L210](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L210) | <code>     * @param visitAt время назначенного визита</code> | JavaDoc описывает назначение входного параметра. |
| [L211](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L211) | <code>     * @param note комментарий клиента</code> | JavaDoc описывает назначение входного параметра. |
| [L212](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L212) | <code>     * @param status текущее состояние заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L213](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L213) | <code>     * @param createdAt время создания заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L214](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L214) | <code>     * @param closedAt время завершения или отмены; {@code null} для открытой заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L215](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L215) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L216](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L216) | <code>    public record RequestView(String id, String customerId, String deviceId, String deviceModel,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L217](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L217) | <code>            String serviceId, String serviceName, String branchId, String branchName,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L218](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L218) | <code>            OffsetDateTime visitAt, String note, RequestStatus status,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L219](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L219) | <code>            OffsetDateTime createdAt, OffsetDateTime closedAt) {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L220](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L220) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L222](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L222) | <code>/** Допустимые состояния заявки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L223](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L223) | <code>enum RequestStatus { CONFIRMED, IN_PROGRESS, DONE, CANCELLED }</code> | Перечисляет допустимые состояния или роли, используемые в бизнес-логике. |
| [L225](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L225) | <code>/** Заявка с версией для обнаружения конкурентных изменений. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L226](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L226) | <code>@Entity @Table(name = &quot;repair_requests&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L227](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L227) | <code>class RepairRequestEntity {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L228](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L228) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L229](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L229) | <code>    String customerId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L230](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L230) | <code>    String deviceId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L231](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L231) | <code>    String deviceModel;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L232](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L232) | <code>    String serviceId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L233](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L233) | <code>    String serviceName;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L234](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L234) | <code>    String branchId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L235](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L235) | <code>    String branchName;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L236](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L236) | <code>    OffsetDateTime visitAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L237](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L237) | <code>    @Column(length = 1000) String note;</code> | Уточняет ограничение или размер столбца БД. |
| [L238](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L238) | <code>    @Enumerated(EnumType.STRING) RequestStatus status;</code> | Сохраняет enum в текстовом представлении, а не числом. |
| [L239](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L239) | <code>    OffsetDateTime createdAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L240](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L240) | <code>    OffsetDateTime closedAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L241](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L241) | <code>    @Version long version;</code> | Включает контроль версии при конкурентном обновлении JPA-сущности. |
| [L242](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L242) | <code>    protected RepairRequestEntity() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L243](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L243) | <code>    RepairRequestEntity(String id, String customerId, String deviceId, String deviceModel,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L244](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L244) | <code>            String serviceId, String serviceName, String branchId, String branchName,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L245](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L245) | <code>            OffsetDateTime visitAt, String note) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L246](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L246) | <code>        this.id = id; this.customerId = customerId; this.deviceId = deviceId; this.deviceModel = deviceModel;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L247](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L247) | <code>        this.serviceId = serviceId; this.serviceName = serviceName;</code> | Сохраняет полученную зависимость или значение в поле `serviceId` объекта. |
| [L248](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L248) | <code>        this.branchId = branchId; this.branchName = branchName;</code> | Сохраняет полученную зависимость или значение в поле `branchId` объекта. |
| [L249](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L249) | <code>        this.visitAt = visitAt; this.note = note; this.status = RequestStatus.CONFIRMED;</code> | Сохраняет полученную зависимость или значение в поле `visitAt` объекта. |
| [L250](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L250) | <code>        this.createdAt = OffsetDateTime.now();</code> | Сохраняет полученную зависимость или значение в поле `createdAt` объекта. |
| [L251](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L251) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L252](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L252) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L254](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L254) | <code>/** Запросы списка и активной заявки по владельцу. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L255](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L255) | <code>interface RepairRequestRepository extends JpaRepository&lt;RepairRequestEntity, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L256](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L256) | <code>    List&lt;RepairRequestEntity&gt; findAllByOrderByCreatedAtDesc();</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L257](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L257) | <code>    List&lt;RepairRequestEntity&gt; findByCustomerIdOrderByCreatedAtDesc(String customerId);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L258](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L258) | <code>    java.util.Optional&lt;RepairRequestEntity&gt; findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L259](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L259) | <code>            String customerId, RequestStatus status);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L260](request-service/src/main/java/ru/techfix/request/RepairRequestController.java#L260) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>request-service/src/main/java/ru/techfix/request/RequestApplication.java</code> — 16 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L1) | <code>package ru.techfix.request;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L6](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L6) | <code>/** Запускает сервис заявок и фоновую доставку событий. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L7) | <code>@SpringBootApplication</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L8](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L8) | <code>@org.springframework.scheduling.annotation.EnableScheduling</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L9](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L9) | <code>@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L10](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L10) | <code>public class RequestApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L11](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L11) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L12](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L12) | <code>    public RequestApplication() {}</code> | Объявляет метод `RequestApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L14](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L14) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L15](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L15) | <code>     * Запускает Spring Boot сервис заявок.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L16](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L16) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L17](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L17) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L18](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L18) | <code>    public static void main(String[] args) { SpringApplication.run(RequestApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L19](request-service/src/main/java/ru/techfix/request/RequestApplication.java#L19) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>request-service/src/main/java/ru/techfix/request/RequestOutbox.java</code> — 81 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L1) | <code>package ru.techfix.request;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L3) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L4](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L4) | <code>import jakarta.persistence.EnumType;</code> | Подключает `EnumType` для JPA-отображения сущностей и транзакций. |
| [L5](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L5) | <code>import jakarta.persistence.Enumerated;</code> | Подключает `Enumerated` для JPA-отображения сущностей и транзакций. |
| [L6](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L6) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L7](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L7) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L8](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L8) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L9](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L9) | <code>import java.util.List;</code> | Подключает `List` для коллекций и служебных Java-типов. |
| [L10](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L10) | <code>import java.util.UUID;</code> | Подключает `UUID` для коллекций и служебных Java-типов. |
| [L11](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L11) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L12](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L12) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L13](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L13) | <code>import org.springframework.http.client.SimpleClientHttpRequestFactory;</code> | Подключает `SimpleClientHttpRequestFactory` для HTTP-статусов, заголовков и тела. |
| [L14](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L14) | <code>import org.springframework.scheduling.annotation.Scheduled;</code> | Подключает `Scheduled` для фоновых задач по расписанию. |
| [L15](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L15) | <code>import org.springframework.stereotype.Component;</code> | Подключает `Component` для вызова или проверки ниже. |
| [L16](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L16) | <code>import org.springframework.web.client.RestClient;</code> | Подключает `RestClient` для обработки HTTP-запросов и ответов. |
| [L17](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L17) | <code>import org.springframework.web.client.RestClientException;</code> | Подключает `RestClientException` для обработки HTTP-запросов и ответов. |
| [L18](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L18) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L20](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L20) | <code>/** Событие, которое должно быть доставлено после сохранения заявки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L21](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L21) | <code>@Entity @Table(name = &quot;request_outbox&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L22](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L22) | <code>class RequestOutbox {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L23](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L23) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L24](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L24) | <code>    String requestId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L25](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L25) | <code>    String customerId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L26](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L26) | <code>    @Enumerated(EnumType.STRING) OutboxKind kind;</code> | Сохраняет enum в текстовом представлении, а не числом. |
| [L27](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L27) | <code>    String type;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L28](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L28) | <code>    String message;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L29](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L29) | <code>    int attempts;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L30](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L30) | <code>    OffsetDateTime nextAttemptAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L31](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L31) | <code>    protected RequestOutbox() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L32](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L32) | <code>    RequestOutbox(String requestId, String customerId, OutboxKind kind, String type, String message) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L33](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L33) | <code>        this.id = UUID.randomUUID().toString(); this.requestId = requestId;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L34](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L34) | <code>        this.customerId = customerId; this.kind = kind; this.type = type; this.message = message;</code> | Сохраняет полученную зависимость или значение в поле `customerId` объекта. |
| [L35](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L35) | <code>        this.nextAttemptAt = OffsetDateTime.now();</code> | Сохраняет полученную зависимость или значение в поле `nextAttemptAt` объекта. |
| [L36](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L36) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L37](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L37) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L39](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L39) | <code>/** Тип фоновой операции над заявкой. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L40](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L40) | <code>enum OutboxKind { NOTIFY, RELEASE_SLOT }</code> | Перечисляет допустимые состояния или роли, используемые в бизнес-логике. |
| [L42](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L42) | <code>/** Выбирает события, время повторной попытки которых наступило. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L43](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L43) | <code>interface RequestOutboxRepository extends JpaRepository&lt;RequestOutbox, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L44](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L44) | <code>    List&lt;RequestOutbox&gt; findByNextAttemptAtBefore(OffsetDateTime before);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L45](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L45) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L47](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L47) | <code>/** Доставляет уведомления и освобождает бронь с повторными попытками. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L48](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L48) | <code>@Component</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L49](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L49) | <code>class RequestOutboxDispatcher {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L50](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L50) | <code>    private final RequestOutboxRepository outbox;</code> | Объявляет внутреннее поле `outbox`; его тип и начальное значение указаны слева и справа. |
| [L51](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L51) | <code>    private final ScheduleClient schedule;</code> | Объявляет внутреннее поле `schedule`; его тип и начальное значение указаны слева и справа. |
| [L52](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L52) | <code>    private final RestClient notifications;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L53](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L53) | <code>    private final TokenCodec tokens;</code> | Объявляет внутреннее поле `tokens`; его тип и начальное значение указаны слева и справа. |
| [L55](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L55) | <code>    /** Настраивает очередь, расписание и HTTP-клиент уведомлений. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L56](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L56) | <code>    RequestOutboxDispatcher(RequestOutboxRepository outbox, ScheduleClient schedule,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L57](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L57) | <code>            @Value(&quot;${techfix.notification-url}&quot;) String notificationUrl,</code> | Подставляет значение из конфигурации Spring. |
| [L58](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L58) | <code>            @Value(&quot;${techfix.token-secret}&quot;) String secret) {</code> | Подставляет значение из конфигурации Spring. |
| [L59](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L59) | <code>        this.outbox = outbox; this.schedule = schedule; this.tokens = new TokenCodec(secret);</code> | Сохраняет полученную зависимость или значение в поле `outbox` объекта. |
| [L60](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L60) | <code>        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L61](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L61) | <code>        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L62](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L62) | <code>        notifications = RestClient.builder().baseUrl(notificationUrl).requestFactory(factory).build();</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L63](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L63) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L65](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L65) | <code>    /** Обрабатывает готовые события и переносит неудачные на следующую попытку. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L66](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L66) | <code>    @Scheduled(fixedDelayString = &quot;${techfix.outbox-delay-ms:5000}&quot;)</code> | Периодически запускает фоновый обработчик после указанной задержки. |
| [L67](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L67) | <code>    void dispatch() {</code> | Объявляет метод `dispatch`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L68](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L68) | <code>        for (RequestOutbox event : outbox.findByNextAttemptAtBefore(OffsetDateTime.now().plusNanos(1))) {</code> | Перебирает элементы выборки или коллекции по одному. |
| [L69](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L69) | <code>            try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L70](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L70) | <code>                if (event.kind == OutboxKind.RELEASE_SLOT) schedule.release(event.requestId);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L71](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L71) | <code>                else notifications.post().uri(&quot;/api/v1/notifications&quot;)</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L72](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L72) | <code>                        .headers(headers -&gt; headers.setBearerAuth(</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L73](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L73) | <code>                                tokens.issue(&quot;request-service&quot;, TokenCodec.Role.SERVICE, 60)))</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L74](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L74) | <code>                        .body(new NotificationEvent(event.id, event.customerId, event.requestId,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L75](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L75) | <code>                                event.type, event.message)).retrieve().toBodilessEntity();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L76](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L76) | <code>                outbox.delete(event);</code> | Удаляет обработанную запись или бронирование через репозиторий. |
| [L77](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L77) | <code>            } catch (RestClientException &#124; org.springframework.web.server.ResponseStatusException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L78](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L78) | <code>                event.attempts++;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L79](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L79) | <code>                event.nextAttemptAt = OffsetDateTime.now().plusSeconds(</code> | Обновляет `event.nextAttemptAt` результатом выражения справа. |
| [L80](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L80) | <code>                        Math.min(3600, 5L &lt;&lt; Math.min(event.attempts, 9)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L81](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L81) | <code>                outbox.save(event);</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L82](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L82) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L83](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L83) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L84](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L84) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L86](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L86) | <code>    /** Тело события для сервиса уведомлений. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L87](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L87) | <code>    private record NotificationEvent(String id, String customerId, String requestId,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L88](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L88) | <code>            String type, String message) {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L89](request-service/src/main/java/ru/techfix/request/RequestOutbox.java#L89) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>request-service/src/main/java/ru/techfix/request/ScheduleClient.java</code> — 56 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L1) | <code>package ru.techfix.request;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L3) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L4](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L4) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L5](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L5) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L6](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L6) | <code>import org.springframework.http.client.SimpleClientHttpRequestFactory;</code> | Подключает `SimpleClientHttpRequestFactory` для HTTP-статусов, заголовков и тела. |
| [L7](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L7) | <code>import org.springframework.stereotype.Component;</code> | Подключает `Component` для вызова или проверки ниже. |
| [L8](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L8) | <code>import org.springframework.web.client.RestClient;</code> | Подключает `RestClient` для обработки HTTP-запросов и ответов. |
| [L9](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L9) | <code>import org.springframework.web.client.RestClientException;</code> | Подключает `RestClientException` для обработки HTTP-запросов и ответов. |
| [L10](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L10) | <code>import org.springframework.web.client.RestClientResponseException;</code> | Подключает `RestClientResponseException` для обработки HTTP-запросов и ответов. |
| [L11](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L11) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L12](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L12) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L14](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L14) | <code>/** Отправляет команды бронирования в сервис расписания. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L15](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L15) | <code>@Component</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L16](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L16) | <code>class ScheduleClient {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L17](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L17) | <code>    private final RestClient client;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L18](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L18) | <code>    private final TokenCodec tokens;</code> | Объявляет внутреннее поле `tokens`; его тип и начальное значение указаны слева и справа. |
| [L20](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L20) | <code>    /** Настраивает HTTP-клиент расписания и подпись служебных токенов. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L21](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L21) | <code>    ScheduleClient(@Value(&quot;${techfix.schedule-url}&quot;) String url,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L22](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L22) | <code>            @Value(&quot;${techfix.token-secret}&quot;) String secret) {</code> | Подставляет значение из конфигурации Spring. |
| [L23](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L23) | <code>        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L24](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L24) | <code>        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L25](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L25) | <code>        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L26](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L26) | <code>        tokens = new TokenCodec(secret);</code> | Обновляет `tokens` результатом выражения справа. |
| [L27](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L27) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L29](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L29) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L30](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L30) | <code>     * Бронирует интервал для заявки.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L31](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L31) | <code>     * @throws ResponseStatusException с HTTP 409 для занятого интервала</code> | JavaDoc указывает исключение и условие ошибки. |
| [L32](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L32) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L33](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L33) | <code>    void reserve(String requestId, String branchId, OffsetDateTime visitAt) {</code> | Объявляет метод `reserve`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L34](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L34) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L35](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L35) | <code>            client.post().uri(&quot;/api/v1/schedule/reservations&quot;)</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L36](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L36) | <code>                    .headers(headers -&gt; headers.setBearerAuth(serviceToken()))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L37](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L37) | <code>                    .body(new Reservation(requestId, branchId, visitAt)).retrieve().toBodilessEntity();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L38](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L38) | <code>        } catch (RestClientResponseException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L39](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L39) | <code>            if (error.getStatusCode().value() == 409)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L40](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L40) | <code>                throw new ResponseStatusException(HttpStatus.CONFLICT, &quot;Slot already booked&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L41](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L41) | <code>            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, &quot;Schedule unavailable&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L42](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L42) | <code>        } catch (RestClientException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L43](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L43) | <code>            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, &quot;Schedule unavailable&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L44](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L44) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L45](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L45) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L47](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L47) | <code>    /** Освобождает интервал при отмене заявки или компенсации ошибки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L48](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L48) | <code>    void release(String requestId) {</code> | Объявляет метод `release`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L49](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L49) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L50](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L50) | <code>            client.delete().uri(&quot;/api/v1/schedule/reservations/{id}&quot;, requestId)</code> | Удаляет обработанную запись или бронирование через репозиторий. |
| [L51](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L51) | <code>                    .headers(headers -&gt; headers.setBearerAuth(serviceToken()))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L52](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L52) | <code>                    .retrieve().toBodilessEntity();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L53](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L53) | <code>        } catch (RestClientException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L54](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L54) | <code>            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, &quot;Schedule unavailable&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L55](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L55) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L56](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L56) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L58](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L58) | <code>    /** Выдаёт короткий токен роли внутреннего сервиса. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L59](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L59) | <code>    private String serviceToken() { return tokens.issue(&quot;request-service&quot;, TokenCodec.Role.SERVICE, 60); }</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L60](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L60) | <code>    /** Данные команды бронирования для API расписания. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L61](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L61) | <code>    private record Reservation(String requestId, String branchId, OffsetDateTime visitAt) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L62](request-service/src/main/java/ru/techfix/request/ScheduleClient.java#L62) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>request-service/src/main/resources/application.yml</code> — 27 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](request-service/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8083}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](request-service/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](request-service/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](request-service/src/main/resources/application.yml#L5) | <code>    name: request-service</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](request-service/src/main/resources/application.yml#L6) | <code>  datasource:</code> | Открывает вложенную группу настройки «datasource». |
| [L7](request-service/src/main/resources/application.yml#L7) | <code>    url: ${DB_URL:jdbc:h2:file:./data/requests;DB_CLOSE_ON_EXIT=FALSE}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](request-service/src/main/resources/application.yml#L8) | <code>    username: ${DB_USER:sa}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](request-service/src/main/resources/application.yml#L9) | <code>    password: ${DB_PASSWORD:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](request-service/src/main/resources/application.yml#L10) | <code>  jpa:</code> | Открывает вложенную группу настройки «jpa». |
| [L11](request-service/src/main/resources/application.yml#L11) | <code>    hibernate:</code> | Открывает вложенную группу настройки «hibernate». |
| [L12](request-service/src/main/resources/application.yml#L12) | <code>      ddl-auto: validate</code> | Задаёт значение параметра «ddl-auto» для контейнера или Spring. |
| [L13](request-service/src/main/resources/application.yml#L13) | <code>    open-in-view: false</code> | Задаёт значение параметра «open-in-view» для контейнера или Spring. |
| [L14](request-service/src/main/resources/application.yml#L14) | <code>  flyway:</code> | Открывает вложенную группу настройки «flyway». |
| [L15](request-service/src/main/resources/application.yml#L15) | <code>    enabled: true</code> | Задаёт значение параметра «enabled» для контейнера или Spring. |
| [L16](request-service/src/main/resources/application.yml#L16) | <code>    baseline-on-migrate: true</code> | Задаёт значение параметра «baseline-on-migrate» для контейнера или Spring. |
| [L17](request-service/src/main/resources/application.yml#L17) | <code>techfix:</code> | Открывает вложенную группу настройки «techfix». |
| [L18](request-service/src/main/resources/application.yml#L18) | <code>  token-secret: ${TECHFIX_TOKEN_SECRET:local-development-secret-change-before-deployment}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L19](request-service/src/main/resources/application.yml#L19) | <code>  customer-url: ${CUSTOMER_SERVICE_URL:http://localhost:8081}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L20](request-service/src/main/resources/application.yml#L20) | <code>  catalog-url: ${CATALOG_SERVICE_URL:http://localhost:8082}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L21](request-service/src/main/resources/application.yml#L21) | <code>  schedule-url: ${SCHEDULE_SERVICE_URL:http://localhost:8084}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L22](request-service/src/main/resources/application.yml#L22) | <code>  notification-url: ${NOTIFICATION_SERVICE_URL:http://localhost:8085}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L23](request-service/src/main/resources/application.yml#L23) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L24](request-service/src/main/resources/application.yml#L24) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L25](request-service/src/main/resources/application.yml#L25) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L26](request-service/src/main/resources/application.yml#L26) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L27](request-service/src/main/resources/application.yml#L27) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>request-service/src/main/resources/db/migration/V1__init.sql</code> — 17 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/resources/db/migration/V1__init.sql#L1) | <code>CREATE TABLE repair_requests (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](request-service/src/main/resources/db/migration/V1__init.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](request-service/src/main/resources/db/migration/V1__init.sql#L3) | <code>  customer_id VARCHAR(64),</code> | Объявляет столбец `customer_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L4](request-service/src/main/resources/db/migration/V1__init.sql#L4) | <code>  device_id VARCHAR(64),</code> | Объявляет столбец `device_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](request-service/src/main/resources/db/migration/V1__init.sql#L5) | <code>  device_model VARCHAR(255),</code> | Объявляет столбец `device_model`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](request-service/src/main/resources/db/migration/V1__init.sql#L6) | <code>  service_id VARCHAR(64),</code> | Объявляет столбец `service_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L7](request-service/src/main/resources/db/migration/V1__init.sql#L7) | <code>  service_name VARCHAR(255),</code> | Объявляет столбец `service_name`; SQL-тип и ограничение NULL записаны рядом. |
| [L8](request-service/src/main/resources/db/migration/V1__init.sql#L8) | <code>  branch_id VARCHAR(64),</code> | Объявляет столбец `branch_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L9](request-service/src/main/resources/db/migration/V1__init.sql#L9) | <code>  branch_name VARCHAR(255),</code> | Объявляет столбец `branch_name`; SQL-тип и ограничение NULL записаны рядом. |
| [L10](request-service/src/main/resources/db/migration/V1__init.sql#L10) | <code>  visit_at TIMESTAMP WITH TIME ZONE,</code> | Объявляет столбец `visit_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L11](request-service/src/main/resources/db/migration/V1__init.sql#L11) | <code>  note VARCHAR(1000),</code> | Объявляет столбец `note`; SQL-тип и ограничение NULL записаны рядом. |
| [L12](request-service/src/main/resources/db/migration/V1__init.sql#L12) | <code>  status VARCHAR(32),</code> | Объявляет столбец `status`; SQL-тип и ограничение NULL записаны рядом. |
| [L13](request-service/src/main/resources/db/migration/V1__init.sql#L13) | <code>  created_at TIMESTAMP WITH TIME ZONE,</code> | Объявляет столбец `created_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L14](request-service/src/main/resources/db/migration/V1__init.sql#L14) | <code>  closed_at TIMESTAMP WITH TIME ZONE,</code> | Объявляет столбец `closed_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L15](request-service/src/main/resources/db/migration/V1__init.sql#L15) | <code>  version BIGINT NOT NULL</code> | Объявляет столбец `version`; SQL-тип и ограничение NULL записаны рядом. |
| [L16](request-service/src/main/resources/db/migration/V1__init.sql#L16) | <code>);</code> | Завершает объявление таблицы и её ограничений. |
| [L17](request-service/src/main/resources/db/migration/V1__init.sql#L17) | <code>CREATE INDEX ix_requests_customer_created ON repair_requests(customer_id, created_at);</code> | Создаёт индекс для ускорения указанного запроса. |

</details>

<details><summary><code>request-service/src/main/resources/db/migration/V2__outbox.sql</code> — 11 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/main/resources/db/migration/V2__outbox.sql#L1) | <code>CREATE TABLE request_outbox (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](request-service/src/main/resources/db/migration/V2__outbox.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](request-service/src/main/resources/db/migration/V2__outbox.sql#L3) | <code>  request_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `request_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L4](request-service/src/main/resources/db/migration/V2__outbox.sql#L4) | <code>  customer_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `customer_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](request-service/src/main/resources/db/migration/V2__outbox.sql#L5) | <code>  kind VARCHAR(32) NOT NULL,</code> | Объявляет столбец `kind`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](request-service/src/main/resources/db/migration/V2__outbox.sql#L6) | <code>  type VARCHAR(255),</code> | Объявляет столбец `type`; SQL-тип и ограничение NULL записаны рядом. |
| [L7](request-service/src/main/resources/db/migration/V2__outbox.sql#L7) | <code>  message VARCHAR(255),</code> | Объявляет столбец `message`; SQL-тип и ограничение NULL записаны рядом. |
| [L8](request-service/src/main/resources/db/migration/V2__outbox.sql#L8) | <code>  attempts INTEGER NOT NULL,</code> | Объявляет столбец `attempts`; SQL-тип и ограничение NULL записаны рядом. |
| [L9](request-service/src/main/resources/db/migration/V2__outbox.sql#L9) | <code>  next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL</code> | Объявляет столбец `next_attempt_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L10](request-service/src/main/resources/db/migration/V2__outbox.sql#L10) | <code>);</code> | Завершает объявление таблицы и её ограничений. |
| [L11](request-service/src/main/resources/db/migration/V2__outbox.sql#L11) | <code>CREATE INDEX ix_request_outbox_retry ON request_outbox(next_attempt_at);</code> | Создаёт индекс для ускорения указанного запроса. |

</details>

<details><summary><code>request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java</code> — 78 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L1) | <code>package ru.techfix.request;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L3) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L4](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L4) | <code>import java.net.http.HttpClient;</code> | Подключает `HttpClient` для вызова или проверки ниже. |
| [L5](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L5) | <code>import java.net.http.HttpRequest;</code> | Подключает `HttpRequest` для вызова или проверки ниже. |
| [L6](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L6) | <code>import java.net.http.HttpResponse;</code> | Подключает `HttpResponse` для вызова или проверки ниже. |
| [L7](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L7) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L8](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L8) | <code>import java.util.regex.Matcher;</code> | Подключает `Matcher` для коллекций и служебных Java-типов. |
| [L9](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L9) | <code>import java.util.regex.Pattern;</code> | Подключает `Pattern` для коллекций и служебных Java-типов. |
| [L10](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L10) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L11](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L11) | <code>import org.springframework.beans.factory.annotation.Autowired;</code> | Подключает `Autowired` для вызова или проверки ниже. |
| [L12](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L12) | <code>import org.springframework.boot.test.context.SpringBootTest;</code> | Подключает `SpringBootTest` для запуска и настройки Spring Boot. |
| [L13](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L13) | <code>import org.springframework.core.env.Environment;</code> | Подключает `Environment` для вызова или проверки ниже. |
| [L14](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L14) | <code>import org.springframework.test.context.bean.override.mockito.MockitoBean;</code> | Подключает `MockitoBean` для вызова или проверки ниже. |
| [L15](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L15) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L16](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L16) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L17](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L17) | <code>import static org.mockito.Mockito.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L19](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L19) | <code>@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,</code> | Поднимает Spring-контекст для интеграционной проверки сервиса. |
| [L20](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L20) | <code>        properties = {&quot;spring.datasource.url=jdbc:h2:mem:request-test;DB_CLOSE_DELAY=-1&quot;,</code> | Обновляет `properties` результатом выражения справа. |
| [L21](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L21) | <code>                &quot;techfix.outbox-delay-ms=3600000&quot;})</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L22](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L22) | <code>class RepairRequestApiTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L23](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L23) | <code>    @Autowired Environment environment;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L24](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L24) | <code>    @Autowired RequestOutboxRepository outbox;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L25](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L25) | <code>    @MockitoBean ReferenceClient references;</code> | Подменяет зависимость Spring тестовым Mockito-объектом. |
| [L26](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L26) | <code>    @MockitoBean ScheduleClient schedule;</code> | Подменяет зависимость Spring тестовым Mockito-объектом. |
| [L27](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L27) | <code>    private final HttpClient client = HttpClient.newHttpClient();</code> | Объявляет внутренний метод `newHttpClient` для использования внутри этого типа. |
| [L28](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L28) | <code>    private final TokenCodec tokens = new TokenCodec(&quot;local-development-secret-change-before-deployment&quot;);</code> | Объявляет внутренний метод `TokenCodec` для использования внутри этого типа. |
| [L30](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L30) | <code>    @Test void createsRequestAndEnforcesOwnershipAndStatusTransitions() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L31](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L31) | <code>        when(references.requireDevice(&quot;demo&quot;, &quot;mac&quot;))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L32](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L32) | <code>                .thenReturn(new ReferenceClient.DeviceRef(&quot;mac&quot;, &quot;MacBook&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L33](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L33) | <code>        when(references.requireService(&quot;battery&quot;))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L34](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L34) | <code>                .thenReturn(new ReferenceClient.ServiceRef(&quot;battery&quot;, &quot;Замена аккумулятора&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L35](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L35) | <code>        when(references.requireBranch(&quot;lenina&quot;))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L36](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L36) | <code>                .thenReturn(new ReferenceClient.BranchRef(&quot;lenina&quot;, &quot;Филиал&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L37](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L37) | <code>        String at = OffsetDateTime.now().plusDays(2).toString();</code> | Присваивает вычисленное значение переменной или полю. |
| [L38](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L38) | <code>        String body = &quot;{\&quot;customerId\&quot;:\&quot;demo\&quot;,\&quot;deviceId\&quot;:\&quot;mac\&quot;,\&quot;serviceId\&quot;:\&quot;battery\&quot;,&quot;</code> | Присваивает вычисленное значение переменной или полю. |
| [L39](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L39) | <code>                + &quot;\&quot;branchId\&quot;:\&quot;lenina\&quot;,\&quot;visitAt\&quot;:\&quot;&quot; + at + &quot;\&quot;}&quot;;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L40](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L40) | <code>        assertEquals(403, post(&quot;/api/v1/requests&quot;, body,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L41](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L41) | <code>                token(&quot;other&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L42](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L42) | <code>        HttpResponse&lt;String&gt; created = post(&quot;/api/v1/requests&quot;, body,</code> | Присваивает вычисленное значение переменной или полю. |
| [L43](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L43) | <code>                token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L44](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L44) | <code>        assertEquals(201, created.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L45](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L45) | <code>        Matcher matcher = Pattern.compile(&quot;\\\&quot;id\\\&quot;:\\\&quot;([^\\\&quot;]+)&quot;).matcher(created.body());</code> | Присваивает вычисленное значение переменной или полю. |
| [L46](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L46) | <code>        assertTrue(matcher.find());</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L47](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L47) | <code>        String id = matcher.group(1);</code> | Присваивает вычисленное значение переменной или полю. |
| [L48](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L48) | <code>        assertEquals(403, get(&quot;/api/v1/requests/all&quot;, token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L49](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L49) | <code>        HttpResponse&lt;String&gt; all = get(&quot;/api/v1/requests/all&quot;, token(&quot;staff&quot;, TokenCodec.Role.STAFF));</code> | Присваивает вычисленное значение переменной или полю. |
| [L50](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L50) | <code>        assertEquals(200, all.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L51](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L51) | <code>        assertTrue(all.body().contains(id));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L52](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L52) | <code>        verify(schedule).reserve(eq(id), eq(&quot;lenina&quot;), any());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L53](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L53) | <code>        assertEquals(1, outbox.count());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L54](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L54) | <code>        assertEquals(403, get(&quot;/api/v1/requests/&quot; + id,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L55](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L55) | <code>                token(&quot;other&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L56](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L56) | <code>        assertEquals(403, patch(id, &quot;IN_PROGRESS&quot;, token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L57](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L57) | <code>        assertEquals(409, patch(id, &quot;DONE&quot;, token(&quot;staff&quot;, TokenCodec.Role.STAFF)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L58](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L58) | <code>        assertEquals(200, patch(id, &quot;IN_PROGRESS&quot;, token(&quot;staff&quot;, TokenCodec.Role.STAFF)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L59](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L59) | <code>        assertEquals(200, patch(id, &quot;DONE&quot;, token(&quot;staff&quot;, TokenCodec.Role.STAFF)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L60](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L60) | <code>        assertEquals(409, patch(id, &quot;CANCELLED&quot;, token(&quot;staff&quot;, TokenCodec.Role.STAFF)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L61](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L61) | <code>        assertEquals(3, outbox.count());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L62](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L62) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L64](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L64) | <code>    private HttpResponse&lt;String&gt; post(String path, String body, String token) throws Exception {</code> | Объявляет внутренний метод `post` для использования внутри этого типа. |
| [L65](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L65) | <code>        return client.send(HttpRequest.newBuilder(uri(path)).header(&quot;Authorization&quot;, &quot;Bearer &quot; + token)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L66](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L66) | <code>                .header(&quot;Content-Type&quot;, &quot;application/json&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L67](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L67) | <code>                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L68](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L68) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L69](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L69) | <code>    private HttpResponse&lt;String&gt; get(String path, String token) throws Exception {</code> | Объявляет внутренний метод `get` для использования внутри этого типа. |
| [L70](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L70) | <code>        return client.send(HttpRequest.newBuilder(uri(path)).header(&quot;Authorization&quot;, &quot;Bearer &quot; + token)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L71](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L71) | <code>                .GET().build(), HttpResponse.BodyHandlers.ofString());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L72](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L72) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L73](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L73) | <code>    private HttpResponse&lt;String&gt; patch(String id, String status, String token) throws Exception {</code> | Объявляет внутренний метод `patch` для использования внутри этого типа. |
| [L74](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L74) | <code>        return client.send(HttpRequest.newBuilder(uri(&quot;/api/v1/requests/&quot; + id + &quot;/status&quot;))</code> | Возвращает результат указанного выражения из текущего метода. |
| [L75](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L75) | <code>                .header(&quot;Authorization&quot;, &quot;Bearer &quot; + token).header(&quot;Content-Type&quot;, &quot;application/json&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L76](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L76) | <code>                .method(&quot;PATCH&quot;, HttpRequest.BodyPublishers.ofString(&quot;{\&quot;status\&quot;:\&quot;&quot; + status + &quot;\&quot;}&quot;))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L77](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L77) | <code>                .build(), HttpResponse.BodyHandlers.ofString());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L78](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L78) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L79](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L79) | <code>    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 300); }</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L80](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L80) | <code>    private URI uri(String path) { return URI.create(&quot;http://localhost:&quot;</code> | Объявляет внутренний метод `uri` для использования внутри этого типа. |
| [L81](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L81) | <code>            + environment.getProperty(&quot;local.server.port&quot;) + path); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L82](request-service/src/test/java/ru/techfix/request/RepairRequestApiTest.java#L82) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java</code> — 47 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L1) | <code>package ru.techfix.request;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L3) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L4](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L4) | <code>import java.util.Optional;</code> | Подключает `Optional` для коллекций и служебных Java-типов. |
| [L5](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L5) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L6](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L6) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L7](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L7) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L8](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L8) | <code>import static org.junit.jupiter.api.Assertions.assertEquals;</code> | Подключает `assertEquals` для вызова или проверки ниже. |
| [L9](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L9) | <code>import static org.junit.jupiter.api.Assertions.assertNotNull;</code> | Подключает `assertNotNull` для вызова или проверки ниже. |
| [L10](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L10) | <code>import static org.junit.jupiter.api.Assertions.assertThrows;</code> | Подключает `assertThrows` для вызова или проверки ниже. |
| [L11](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L11) | <code>import static org.mockito.ArgumentMatchers.any;</code> | Подключает `any` для вызова или проверки ниже. |
| [L12](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L12) | <code>import static org.mockito.Mockito.mock;</code> | Подключает `mock` для вызова или проверки ниже. |
| [L13](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L13) | <code>import static org.mockito.Mockito.never;</code> | Подключает `never` для вызова или проверки ниже. |
| [L14](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L14) | <code>import static org.mockito.Mockito.verify;</code> | Подключает `verify` для вызова или проверки ниже. |
| [L15](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L15) | <code>import static org.mockito.Mockito.when;</code> | Подключает `when` для вызова или проверки ниже. |
| [L17](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L17) | <code>class RepairRequestControllerTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L18](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L18) | <code>    private final RepairRequestRepository repository = mock(RepairRequestRepository.class);</code> | Объявляет внутренний метод `mock` для использования внутри этого типа. |
| [L19](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L19) | <code>    private final RepairRequestController controller =</code> | Объявляет внутреннее поле `controller`; его тип и начальное значение указаны слева и справа. |
| [L20](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L20) | <code>            new RepairRequestController(repository, mock(ReferenceClient.class),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L21](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L21) | <code>                    mock(ru.techfix.security.AccessControl.class), mock(ScheduleClient.class),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L22](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L22) | <code>                    mock(RequestOutboxRepository.class));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L24](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L24) | <code>    @Test</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L25](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L25) | <code>    void cannotCompleteARequestBeforeWorkStarts() {</code> | Объявляет метод `cannotCompleteARequestBeforeWorkStarts`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L26](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L26) | <code>        RepairRequestEntity value = request();</code> | Присваивает вычисленное значение переменной или полю. |
| [L27](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L27) | <code>        when(repository.findById(value.id)).thenReturn(Optional.of(value));</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L29](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L29) | <code>        ResponseStatusException error = assertThrows(ResponseStatusException.class,</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L30](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L30) | <code>                () -&gt; controller.changeStatus(value.id,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L31](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L31) | <code>                        new RepairRequestController.StatusChange(RequestStatus.DONE)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L33](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L33) | <code>        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L34](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L34) | <code>        assertEquals(RequestStatus.CONFIRMED, value.status);</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L35](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L35) | <code>        verify(repository, never()).save(any());</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L36](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L36) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L38](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L38) | <code>    @Test</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L39](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L39) | <code>    void completingWorkRecordsClosureTime() {</code> | Объявляет метод `completingWorkRecordsClosureTime`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L40](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L40) | <code>        RepairRequestEntity value = request();</code> | Присваивает вычисленное значение переменной или полю. |
| [L41](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L41) | <code>        value.status = RequestStatus.IN_PROGRESS;</code> | Обновляет `value.status` результатом выражения справа. |
| [L42](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L42) | <code>        when(repository.findById(value.id)).thenReturn(Optional.of(value));</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L43](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L43) | <code>        when(repository.saveAndFlush(any())).thenAnswer(call -&gt; call.getArgument(0));</code> | Сохраняет сущность и сразу отправляет SQL в БД для обнаружения ограничения. |
| [L45](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L45) | <code>        RepairRequestController.RequestView result = controller.changeStatus(value.id,</code> | Присваивает вычисленное значение переменной или полю. |
| [L46](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L46) | <code>                new RepairRequestController.StatusChange(RequestStatus.DONE));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L48](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L48) | <code>        assertEquals(RequestStatus.DONE, result.status());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L49](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L49) | <code>        assertNotNull(result.closedAt());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L50](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L50) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L52](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L52) | <code>    private static RepairRequestEntity request() {</code> | Объявляет внутренний метод `request` для использования внутри этого типа. |
| [L53](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L53) | <code>        return new RepairRequestEntity(&quot;request-1&quot;, &quot;demo&quot;, &quot;mac&quot;, &quot;MacBook&quot;, &quot;battery&quot;,</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L54](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L54) | <code>                &quot;Замена аккумулятора&quot;, &quot;lenina&quot;, &quot;Филиал&quot;, OffsetDateTime.now().plusDays(1), null);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L55](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L55) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L56](request-service/src/test/java/ru/techfix/request/RepairRequestControllerTest.java#L56) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>schedule-service/build.gradle</code> — 2 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](schedule-service/build.gradle#L1) | <code>dependencies { implementation project(&#x27;:security-common&#x27;) }</code> | Подключает платформу версий или библиотеку для указанного этапа сборки. |
| [L2](schedule-service/build.gradle#L2) | <code>springBoot { mainClass = &#x27;ru.techfix.schedule.ScheduleApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java</code> — 15 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L1) | <code>package ru.techfix.schedule;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L6](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L6) | <code>/** Запускает сервис доступных интервалов и бронирований. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L7) | <code>@SpringBootApplication</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L8](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L8) | <code>@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L9](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L9) | <code>public class ScheduleApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L10](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L10) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L11](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L11) | <code>    public ScheduleApplication() {}</code> | Объявляет метод `ScheduleApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L13](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L13) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L14](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L14) | <code>     * Запускает Spring Boot сервис расписания.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L15](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L15) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L16](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L16) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L17](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L17) | <code>    public static void main(String[] args) { SpringApplication.run(ScheduleApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L18](schedule-service/src/main/java/ru/techfix/schedule/ScheduleApplication.java#L18) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java</code> — 177 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L1) | <code>package ru.techfix.schedule;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L3) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L4](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L4) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L5](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L5) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L6](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L6) | <code>import jakarta.validation.Valid;</code> | Подключает `Valid` для проверки входных данных. |
| [L7](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L7) | <code>import jakarta.validation.constraints.Future;</code> | Подключает `Future` для проверки входных данных. |
| [L8](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L8) | <code>import jakarta.validation.constraints.NotBlank;</code> | Подключает `NotBlank` для проверки входных данных. |
| [L9](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L9) | <code>import jakarta.validation.constraints.NotNull;</code> | Подключает `NotNull` для проверки входных данных. |
| [L10](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L10) | <code>import java.time.LocalDate;</code> | Подключает `LocalDate` для дат и времени. |
| [L11](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L11) | <code>import java.time.LocalTime;</code> | Подключает `LocalTime` для дат и времени. |
| [L12](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L12) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L13](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L13) | <code>import java.time.ZoneId;</code> | Подключает `ZoneId` для дат и времени. |
| [L14](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L14) | <code>import java.util.List;</code> | Подключает `List` для коллекций и служебных Java-типов. |
| [L15](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L15) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L16](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L16) | <code>import org.springframework.boot.CommandLineRunner;</code> | Подключает `CommandLineRunner` для запуска и настройки Spring Boot. |
| [L17](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L17) | <code>import org.springframework.context.annotation.Bean;</code> | Подключает `Bean` для вызова или проверки ниже. |
| [L18](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L18) | <code>import org.springframework.dao.DataIntegrityViolationException;</code> | Подключает `DataIntegrityViolationException` для вызова или проверки ниже. |
| [L19](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L19) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L20](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L20) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L21](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L21) | <code>import org.springframework.http.ResponseEntity;</code> | Подключает `ResponseEntity` для HTTP-статусов, заголовков и тела. |
| [L22](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L22) | <code>import org.springframework.web.bind.annotation.DeleteMapping;</code> | Подключает `DeleteMapping` для обработки HTTP-запросов и ответов. |
| [L23](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L23) | <code>import org.springframework.web.bind.annotation.GetMapping;</code> | Подключает `GetMapping` для обработки HTTP-запросов и ответов. |
| [L24](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L24) | <code>import org.springframework.web.bind.annotation.PathVariable;</code> | Подключает `PathVariable` для обработки HTTP-запросов и ответов. |
| [L25](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L25) | <code>import org.springframework.web.bind.annotation.PostMapping;</code> | Подключает `PostMapping` для обработки HTTP-запросов и ответов. |
| [L26](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L26) | <code>import org.springframework.web.bind.annotation.RequestBody;</code> | Подключает `RequestBody` для обработки HTTP-запросов и ответов. |
| [L27](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L27) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L28](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L28) | <code>import org.springframework.web.bind.annotation.RequestParam;</code> | Подключает `RequestParam` для обработки HTTP-запросов и ответов. |
| [L29](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L29) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L30](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L30) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L31](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L31) | <code>import ru.techfix.security.AccessControl;</code> | Подключает `AccessControl` для общей проверки токенов и ролей. |
| [L32](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L32) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L34](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L34) | <code>/** Показывает свободные интервалы и резервирует время мастера. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L35](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L35) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L36](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L36) | <code>@RequestMapping(&quot;/api/v1/schedule&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L37](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L37) | <code>public class ScheduleController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L38](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L38) | <code>    static final List&lt;LocalTime&gt; TIMES = List.of(LocalTime.of(11, 0), LocalTime.of(13, 0),</code> | Объявляет метод `of`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L39](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L39) | <code>            LocalTime.of(15, 30), LocalTime.of(17, 0));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L40](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L40) | <code>    private final MasterRepository masters;</code> | Объявляет внутреннее поле `masters`; его тип и начальное значение указаны слева и справа. |
| [L41](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L41) | <code>    private final ReservationRepository reservations;</code> | Объявляет внутреннее поле `reservations`; его тип и начальное значение указаны слева и справа. |
| [L42](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L42) | <code>    private final AccessControl access;</code> | Объявляет внутреннее поле `access`; его тип и начальное значение указаны слева и справа. |
| [L43](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L43) | <code>    private final ZoneId zone;</code> | Объявляет внутреннее поле `zone`; его тип и начальное значение указаны слева и справа. |
| [L45](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L45) | <code>    /** Настраивает хранилища, доступ и часовой пояс расписания. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L46](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L46) | <code>    ScheduleController(MasterRepository masters, ReservationRepository reservations,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L47](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L47) | <code>            AccessControl access, @Value(&quot;${techfix.schedule-zone:Europe/Moscow}&quot;) String zone) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L48](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L48) | <code>        this.masters = masters; this.reservations = reservations;</code> | Сохраняет полученную зависимость или значение в поле `masters` объекта. |
| [L49](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L49) | <code>        this.access = access; this.zone = ZoneId.of(zone);</code> | Сохраняет полученную зависимость или значение в поле `access` объекта. |
| [L50](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L50) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L52](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L52) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L53](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L53) | <code>     * Показывает занятость интервалов филиала на дату в ближайшие семь дней.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L54](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L54) | <code>     * @param branchId идентификатор филиала</code> | JavaDoc описывает назначение входного параметра. |
| [L55](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L55) | <code>     * @param date дата визита в часовом поясе расписания</code> | JavaDoc описывает назначение входного параметра. |
| [L56](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L56) | <code>     * @return интервалы с признаком доступности</code> | JavaDoc описывает возвращаемое значение. |
| [L57](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L57) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L58](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L58) | <code>    @GetMapping(&quot;/slots&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L59](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L59) | <code>    public List&lt;SlotView&gt; slots(@RequestParam String branchId, @RequestParam LocalDate date) {</code> | Объявляет метод `slots`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L60](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L60) | <code>        Master master = masters.findByBranchId(branchId).orElseThrow(() -&gt;</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L61](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L61) | <code>                new ResponseStatusException(HttpStatus.NOT_FOUND, &quot;Unknown branch&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L62](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L62) | <code>        if (date.isBefore(LocalDate.now(zone)) &#124;&#124; date.isAfter(LocalDate.now(zone).plusDays(7)))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L63](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L63) | <code>            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, &quot;Date must be within seven days&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L64](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L64) | <code>        return TIMES.stream().map(time -&gt; {</code> | Возвращает результат указанного выражения из текущего метода. |
| [L65](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L65) | <code>            OffsetDateTime at = date.atTime(time).atZone(zone).toOffsetDateTime();</code> | Присваивает вычисленное значение переменной или полю. |
| [L66](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L66) | <code>            return new SlotView(master.id, at, at.isAfter(OffsetDateTime.now())</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L67](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L67) | <code>                    &amp;&amp; !reservations.existsByBranchIdAndVisitAt(branchId, at));</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L68](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L68) | <code>        }).toList();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L69](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L69) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L71](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L71) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L72](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L72) | <code>     * Резервирует свободный интервал для заявки от внутреннего сервиса.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L73](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L73) | <code>     * Повтор команды с тем же идентификатором заявки возвращает существующую бронь.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L74](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L74) | <code>     * @param input идентификатор заявки, филиал и время визита</code> | JavaDoc описывает назначение входного параметра. |
| [L75](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L75) | <code>     * @return созданная или уже существующая бронь</code> | JavaDoc описывает возвращаемое значение. |
| [L76](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L76) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L77](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L77) | <code>    @PostMapping(&quot;/reservations&quot;)</code> | Связывает метод с HTTP POST указанного пути. |
| [L78](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L78) | <code>    public ResponseEntity&lt;ReservationView&gt; reserve(@Valid @RequestBody NewReservation input) {</code> | Объявляет метод `reserve`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L79](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L79) | <code>        access.require(TokenCodec.Role.SERVICE);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L80](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L80) | <code>        Master master = masters.findByBranchId(input.branchId()).orElseThrow(() -&gt;</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L81](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L81) | <code>                new ResponseStatusException(HttpStatus.BAD_REQUEST, &quot;Unknown branch&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L82](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L82) | <code>        if (!TIMES.contains(input.visitAt().atZoneSameInstant(zone).toLocalTime())</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L83](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L83) | <code>                &#124;&#124; input.visitAt().atZoneSameInstant(zone).toLocalDate().isAfter(LocalDate.now(zone).plusDays(7)))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L84](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L84) | <code>            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, &quot;Unsupported slot&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L85](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L85) | <code>        Reservation existing = reservations.findById(input.requestId()).orElse(null);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L86](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L86) | <code>        if (existing != null) {</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L87](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L87) | <code>            if (existing.branchId.equals(input.branchId()) &amp;&amp; existing.visitAt.isEqual(input.visitAt()))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L88](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L88) | <code>                return ResponseEntity.ok(view(existing));</code> | Возвращает явно сформированный HTTP-ответ; статус, заголовки и тело определяются выражением. |
| [L89](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L89) | <code>            throw new ResponseStatusException(HttpStatus.CONFLICT, &quot;Request has another reservation&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L90](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L90) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L91](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L91) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L92](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L92) | <code>            Reservation saved = reservations.saveAndFlush(new Reservation(input.requestId(),</code> | Сохраняет сущность и сразу отправляет SQL в БД для обнаружения ограничения. |
| [L93](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L93) | <code>                    input.branchId(), master.id, input.visitAt()));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L94](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L94) | <code>            return ResponseEntity.status(HttpStatus.CREATED).body(view(saved));</code> | Возвращает явно сформированный HTTP-ответ; статус, заголовки и тело определяются выражением. |
| [L95](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L95) | <code>        } catch (DataIntegrityViolationException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L96](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L96) | <code>            throw new ResponseStatusException(HttpStatus.CONFLICT, &quot;Slot already booked&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L97](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L97) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L98](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L98) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L100](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L100) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L101](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L101) | <code>     * Освобождает бронь заявки; повторное удаление тоже возвращает HTTP 204.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L102](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L102) | <code>     * @param requestId идентификатор заявки, для которой удаляется бронь</code> | JavaDoc описывает назначение входного параметра. |
| [L103](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L103) | <code>     * @return пустой ответ HTTP 204</code> | JavaDoc описывает возвращаемое значение. |
| [L104](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L104) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L105](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L105) | <code>    @DeleteMapping(&quot;/reservations/{requestId}&quot;)</code> | Связывает метод с HTTP DELETE указанного пути. |
| [L106](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L106) | <code>    public ResponseEntity&lt;Void&gt; release(@PathVariable String requestId) {</code> | Объявляет метод `release`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L107](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L107) | <code>        access.require(TokenCodec.Role.SERVICE);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L108](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L108) | <code>        if (!reservations.existsById(requestId)) return ResponseEntity.noContent().build();</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L109](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L109) | <code>        reservations.deleteById(requestId);</code> | Удаляет обработанную запись или бронирование через репозиторий. |
| [L110](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L110) | <code>        return ResponseEntity.noContent().build();</code> | Возвращает явно сформированный HTTP-ответ; статус, заголовки и тело определяются выражением. |
| [L111](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L111) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L113](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L113) | <code>    /** Преобразует сохранённую бронь в ответ API. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L114](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L114) | <code>    private static ReservationView view(Reservation value) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L115](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L115) | <code>        return new ReservationView(value.id, value.branchId, value.masterId, value.visitAt);</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L116](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L116) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L118](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L118) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L119](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L119) | <code>     * Проверяемые данные запроса на бронирование.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L120](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L120) | <code>     * @param requestId идентификатор заявки и будущей брони</code> | JavaDoc описывает назначение входного параметра. |
| [L121](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L121) | <code>     * @param branchId филиал визита</code> | JavaDoc описывает назначение входного параметра. |
| [L122](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L122) | <code>     * @param visitAt будущее время визита с часовым поясом</code> | JavaDoc описывает назначение входного параметра. |
| [L123](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L123) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L124](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L124) | <code>    public record NewReservation(@NotBlank String requestId, @NotBlank String branchId,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L125](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L125) | <code>            @NotNull @Future OffsetDateTime visitAt) {}</code> | Требует значение, отличное от null. |
| [L126](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L126) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L127](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L127) | <code>     * Подтверждённое бронирование с назначенным мастером.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L128](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L128) | <code>     * @param requestId идентификатор заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L129](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L129) | <code>     * @param branchId филиал визита</code> | JavaDoc описывает назначение входного параметра. |
| [L130](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L130) | <code>     * @param masterId назначенный мастер</code> | JavaDoc описывает назначение входного параметра. |
| [L131](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L131) | <code>     * @param visitAt время визита с часовым поясом</code> | JavaDoc описывает назначение входного параметра. |
| [L132](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L132) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L133](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L133) | <code>    public record ReservationView(String requestId, String branchId, String masterId, OffsetDateTime visitAt) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L134](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L134) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L135](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L135) | <code>     * Интервал расписания и его доступность.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L136](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L136) | <code>     * @param masterId мастер интервала</code> | JavaDoc описывает назначение входного параметра. |
| [L137](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L137) | <code>     * @param visitAt время начала</code> | JavaDoc описывает назначение входного параметра. |
| [L138](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L138) | <code>     * @param available {@code true}, если интервал можно забронировать</code> | JavaDoc описывает назначение входного параметра. |
| [L139](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L139) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L140](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L140) | <code>    public record SlotView(String masterId, OffsetDateTime visitAt, boolean available) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L141](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L141) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L143](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L143) | <code>/** Мастер, закреплённый за филиалом. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L144](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L144) | <code>@Entity @Table(name = &quot;masters&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L145](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L145) | <code>class Master {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L146](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L146) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L147](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L147) | <code>    String branchId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L148](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L148) | <code>    String name;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L149](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L149) | <code>    protected Master() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L150](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L150) | <code>    Master(String id, String branchId, String name) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L151](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L151) | <code>        this.id = id; this.branchId = branchId; this.name = name;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L152](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L152) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L153](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L153) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L155](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L155) | <code>/** Занятый интервал филиала и мастера. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L156](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L156) | <code>@Entity @Table(name = &quot;reservations&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L157](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L157) | <code>class Reservation {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L158](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L158) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L159](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L159) | <code>    String branchId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L160](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L160) | <code>    String masterId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L161](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L161) | <code>    OffsetDateTime visitAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L162](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L162) | <code>    protected Reservation() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L163](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L163) | <code>    Reservation(String id, String branchId, String masterId, OffsetDateTime visitAt) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L164](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L164) | <code>        this.id = id; this.branchId = branchId; this.masterId = masterId; this.visitAt = visitAt;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L165](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L165) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L166](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L166) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L168](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L168) | <code>/** Находит мастера по филиалу. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L169](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L169) | <code>interface MasterRepository extends JpaRepository&lt;Master, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L170](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L170) | <code>    java.util.Optional&lt;Master&gt; findByBranchId(String branchId);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L171](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L171) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L173](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L173) | <code>/** Проверяет занятость интервала и хранит бронирования. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L174](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L174) | <code>interface ReservationRepository extends JpaRepository&lt;Reservation, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L175](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L175) | <code>    boolean existsByBranchIdAndVisitAt(String branchId, OffsetDateTime visitAt);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L176](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L176) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L178](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L178) | <code>/** Добавляет демонстрационных мастеров при первом запуске. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L179](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L179) | <code>@org.springframework.context.annotation.Configuration</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L180](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L180) | <code>class ScheduleSeed {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L181](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L181) | <code>    /** Создаёт по одному мастеру на филиал в пустом справочнике. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L182](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L182) | <code>    @Bean CommandLineRunner seedMasters(MasterRepository masters) {</code> | Регистрирует возвращаемый объект как компонент Spring. |
| [L183](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L183) | <code>        return args -&gt; {</code> | Возвращает результат указанного выражения из текущего метода. |
| [L184](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L184) | <code>            if (masters.count() == 0) masters.saveAll(List.of(</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L185](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L185) | <code>                    new Master(&quot;master-lenina&quot;, &quot;lenina&quot;, &quot;Мастер на Ленина&quot;),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L186](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L186) | <code>                    new Master(&quot;master-sovetskaya&quot;, &quot;sovetskaya&quot;, &quot;Мастер на Советской&quot;),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L187](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L187) | <code>                    new Master(&quot;master-visit&quot;, &quot;visit&quot;, &quot;Выездной мастер&quot;)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L188](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L188) | <code>        };</code> | Закрывает предыдущий блок кода. |
| [L189](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L189) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L190](schedule-service/src/main/java/ru/techfix/schedule/ScheduleController.java#L190) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>schedule-service/src/main/resources/application.yml</code> — 23 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](schedule-service/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](schedule-service/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8084}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](schedule-service/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](schedule-service/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](schedule-service/src/main/resources/application.yml#L5) | <code>    name: schedule-service</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](schedule-service/src/main/resources/application.yml#L6) | <code>  datasource:</code> | Открывает вложенную группу настройки «datasource». |
| [L7](schedule-service/src/main/resources/application.yml#L7) | <code>    url: ${DB_URL:jdbc:h2:file:./data/schedule;DB_CLOSE_ON_EXIT=FALSE}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](schedule-service/src/main/resources/application.yml#L8) | <code>    username: ${DB_USER:sa}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](schedule-service/src/main/resources/application.yml#L9) | <code>    password: ${DB_PASSWORD:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](schedule-service/src/main/resources/application.yml#L10) | <code>  jpa:</code> | Открывает вложенную группу настройки «jpa». |
| [L11](schedule-service/src/main/resources/application.yml#L11) | <code>    hibernate:</code> | Открывает вложенную группу настройки «hibernate». |
| [L12](schedule-service/src/main/resources/application.yml#L12) | <code>      ddl-auto: validate</code> | Задаёт значение параметра «ddl-auto» для контейнера или Spring. |
| [L13](schedule-service/src/main/resources/application.yml#L13) | <code>    open-in-view: false</code> | Задаёт значение параметра «open-in-view» для контейнера или Spring. |
| [L14](schedule-service/src/main/resources/application.yml#L14) | <code>  flyway:</code> | Открывает вложенную группу настройки «flyway». |
| [L15](schedule-service/src/main/resources/application.yml#L15) | <code>    enabled: true</code> | Задаёт значение параметра «enabled» для контейнера или Spring. |
| [L16](schedule-service/src/main/resources/application.yml#L16) | <code>techfix:</code> | Открывает вложенную группу настройки «techfix». |
| [L17](schedule-service/src/main/resources/application.yml#L17) | <code>  token-secret: ${TECHFIX_TOKEN_SECRET:local-development-secret-change-before-deployment}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L18](schedule-service/src/main/resources/application.yml#L18) | <code>  schedule-zone: ${SCHEDULE_ZONE:Europe/Moscow}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L19](schedule-service/src/main/resources/application.yml#L19) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L20](schedule-service/src/main/resources/application.yml#L20) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L21](schedule-service/src/main/resources/application.yml#L21) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L22](schedule-service/src/main/resources/application.yml#L22) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L23](schedule-service/src/main/resources/application.yml#L23) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>schedule-service/src/main/resources/db/migration/V1__init.sql</code> — 13 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](schedule-service/src/main/resources/db/migration/V1__init.sql#L1) | <code>CREATE TABLE masters (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](schedule-service/src/main/resources/db/migration/V1__init.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](schedule-service/src/main/resources/db/migration/V1__init.sql#L3) | <code>  branch_id VARCHAR(64) NOT NULL UNIQUE,</code> | Запрещает дублирование указанного значения или набора полей. |
| [L4](schedule-service/src/main/resources/db/migration/V1__init.sql#L4) | <code>  name VARCHAR(255) NOT NULL</code> | Объявляет столбец `name`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](schedule-service/src/main/resources/db/migration/V1__init.sql#L5) | <code>);</code> | Завершает объявление таблицы и её ограничений. |
| [L6](schedule-service/src/main/resources/db/migration/V1__init.sql#L6) | <code>CREATE TABLE reservations (</code> | Создаёт таблицу в базе данного сервиса. |
| [L7](schedule-service/src/main/resources/db/migration/V1__init.sql#L7) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L8](schedule-service/src/main/resources/db/migration/V1__init.sql#L8) | <code>  branch_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `branch_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L9](schedule-service/src/main/resources/db/migration/V1__init.sql#L9) | <code>  master_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `master_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L10](schedule-service/src/main/resources/db/migration/V1__init.sql#L10) | <code>  visit_at TIMESTAMP WITH TIME ZONE NOT NULL,</code> | Объявляет столбец `visit_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L11](schedule-service/src/main/resources/db/migration/V1__init.sql#L11) | <code>  CONSTRAINT fk_reservation_master FOREIGN KEY (master_id) REFERENCES masters(id),</code> | Связывает запись с таблицей внутри той же базы. |
| [L12](schedule-service/src/main/resources/db/migration/V1__init.sql#L12) | <code>  CONSTRAINT uq_branch_slot UNIQUE (branch_id, visit_at)</code> | Запрещает дублирование указанного значения или набора полей. |
| [L13](schedule-service/src/main/resources/db/migration/V1__init.sql#L13) | <code>);</code> | Завершает объявление таблицы и её ограничений. |

</details>

<details><summary><code>schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java</code> — 55 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L1) | <code>package ru.techfix.schedule;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L3) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L4](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L4) | <code>import java.net.http.HttpClient;</code> | Подключает `HttpClient` для вызова или проверки ниже. |
| [L5](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L5) | <code>import java.net.http.HttpRequest;</code> | Подключает `HttpRequest` для вызова или проверки ниже. |
| [L6](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L6) | <code>import java.net.http.HttpResponse;</code> | Подключает `HttpResponse` для вызова или проверки ниже. |
| [L7](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L7) | <code>import java.time.LocalDate;</code> | Подключает `LocalDate` для дат и времени. |
| [L8](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L8) | <code>import java.time.ZoneId;</code> | Подключает `ZoneId` для дат и времени. |
| [L9](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L9) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L10](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L10) | <code>import org.springframework.beans.factory.annotation.Autowired;</code> | Подключает `Autowired` для вызова или проверки ниже. |
| [L11](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L11) | <code>import org.springframework.boot.test.context.SpringBootTest;</code> | Подключает `SpringBootTest` для запуска и настройки Spring Boot. |
| [L12](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L12) | <code>import org.springframework.core.env.Environment;</code> | Подключает `Environment` для вызова или проверки ниже. |
| [L13](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L13) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L14](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L14) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L16](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L16) | <code>@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,</code> | Поднимает Spring-контекст для интеграционной проверки сервиса. |
| [L17](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L17) | <code>        properties = &quot;spring.datasource.url=jdbc:h2:mem:schedule-test;DB_CLOSE_DELAY=-1&quot;)</code> | Обновляет `properties` результатом выражения справа. |
| [L18](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L18) | <code>class ScheduleApiTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L19](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L19) | <code>    @Autowired Environment environment;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L20](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L20) | <code>    private final HttpClient client = HttpClient.newHttpClient();</code> | Объявляет внутренний метод `newHttpClient` для использования внутри этого типа. |
| [L21](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L21) | <code>    private final String token = new TokenCodec(&quot;local-development-secret-change-before-deployment&quot;)</code> | Объявляет внутренний метод `TokenCodec` для использования внутри этого типа. |
| [L22](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L22) | <code>            .issue(&quot;request-service&quot;, TokenCodec.Role.SERVICE, 300);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L24](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L24) | <code>    @Test void reservesOnceAndReleasesSlot() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L25](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L25) | <code>        String date = LocalDate.now(ZoneId.of(&quot;Europe/Moscow&quot;)).plusDays(2).toString();</code> | Присваивает вычисленное значение переменной или полю. |
| [L26](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L26) | <code>        String at = date + &quot;T11:00:00+03:00&quot;;</code> | Присваивает вычисленное значение переменной или полю. |
| [L27](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L27) | <code>        String body = &quot;{\&quot;requestId\&quot;:\&quot;r1\&quot;,\&quot;branchId\&quot;:\&quot;lenina\&quot;,\&quot;visitAt\&quot;:\&quot;&quot; + at + &quot;\&quot;}&quot;;</code> | Присваивает вычисленное значение переменной или полю. |
| [L28](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L28) | <code>        assertEquals(201, post(body, token).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L29](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L29) | <code>        assertEquals(409, post(body.replace(&quot;r1&quot;, &quot;r2&quot;), token).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L30](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L30) | <code>        assertEquals(200, post(body, token).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L31](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L31) | <code>        HttpResponse&lt;String&gt; slots = get(&quot;/api/v1/schedule/slots?branchId=lenina&amp;date=&quot; + date);</code> | Присваивает вычисленное значение переменной или полю. |
| [L32](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L32) | <code>        assertEquals(200, slots.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L33](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L33) | <code>        assertTrue(slots.body().contains(&quot;\&quot;available\&quot;:false&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L34](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L34) | <code>        assertEquals(204, client.send(HttpRequest.newBuilder(uri(&quot;/api/v1/schedule/reservations/r1&quot;))</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L35](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L35) | <code>                .header(&quot;Authorization&quot;, &quot;Bearer &quot; + token).DELETE().build(),</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L36](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L36) | <code>                HttpResponse.BodyHandlers.ofString()).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L37](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L37) | <code>        assertEquals(201, post(body.replace(&quot;r1&quot;, &quot;r2&quot;), token).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L38](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L38) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L40](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L40) | <code>    @Test void rejectsUnauthenticatedAndUnsupportedTime() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L41](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L41) | <code>        String date = LocalDate.now(ZoneId.of(&quot;Europe/Moscow&quot;)).plusDays(2).toString();</code> | Присваивает вычисленное значение переменной или полю. |
| [L42](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L42) | <code>        String body = &quot;{\&quot;requestId\&quot;:\&quot;bad\&quot;,\&quot;branchId\&quot;:\&quot;lenina\&quot;,\&quot;visitAt\&quot;:\&quot;&quot;</code> | Присваивает вычисленное значение переменной или полю. |
| [L43](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L43) | <code>                + date + &quot;T12:00:00+03:00\&quot;}&quot;;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L44](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L44) | <code>        assertEquals(401, post(body, null).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L45](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L45) | <code>        assertEquals(400, post(body, token).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L46](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L46) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L48](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L48) | <code>    private HttpResponse&lt;String&gt; post(String body, String bearer) throws Exception {</code> | Объявляет внутренний метод `post` для использования внутри этого типа. |
| [L49](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L49) | <code>        HttpRequest.Builder request = HttpRequest.newBuilder(uri(&quot;/api/v1/schedule/reservations&quot;))</code> | Присваивает вычисленное значение переменной или полю. |
| [L50](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L50) | <code>                .header(&quot;Content-Type&quot;, &quot;application/json&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L51](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L51) | <code>                .POST(HttpRequest.BodyPublishers.ofString(body));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L52](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L52) | <code>        if (bearer != null) request.header(&quot;Authorization&quot;, &quot;Bearer &quot; + bearer);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L53](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L53) | <code>        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());</code> | Возвращает результат указанного выражения из текущего метода. |
| [L54](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L54) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L55](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L55) | <code>    private HttpResponse&lt;String&gt; get(String path) throws Exception {</code> | Объявляет внутренний метод `get` для использования внутри этого типа. |
| [L56](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L56) | <code>        return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());</code> | Возвращает результат указанного выражения из текущего метода. |
| [L57](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L57) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L58](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L58) | <code>    private URI uri(String path) { return URI.create(&quot;http://localhost:&quot;</code> | Объявляет внутренний метод `uri` для использования внутри этого типа. |
| [L59](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L59) | <code>            + environment.getProperty(&quot;local.server.port&quot;) + path); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L60](schedule-service/src/test/java/ru/techfix/schedule/ScheduleApiTest.java#L60) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>notification-service/build.gradle</code> — 2 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](notification-service/build.gradle#L1) | <code>dependencies { implementation project(&#x27;:security-common&#x27;) }</code> | Подключает платформу версий или библиотеку для указанного этапа сборки. |
| [L2](notification-service/build.gradle#L2) | <code>springBoot { mainClass = &#x27;ru.techfix.notification.NotificationApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java</code> — 17 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L1) | <code>package ru.techfix.notification;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L5](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L5) | <code>import org.springframework.scheduling.annotation.EnableScheduling;</code> | Подключает `EnableScheduling` для фоновых задач по расписанию. |
| [L7](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L7) | <code>/** Запускает сервис уведомлений и фоновую доставку на webhook. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L8](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L8) | <code>@SpringBootApplication</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L9](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L9) | <code>@EnableScheduling</code> | Включает планировщик для методов с @Scheduled. |
| [L10](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L10) | <code>@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L11](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L11) | <code>public class NotificationApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L12](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L12) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L13](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L13) | <code>    public NotificationApplication() {}</code> | Объявляет метод `NotificationApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L15](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L15) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L16](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L16) | <code>     * Запускает Spring Boot сервис уведомлений.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L17](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L17) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L18](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L18) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L19](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L19) | <code>    public static void main(String[] args) { SpringApplication.run(NotificationApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L20](notification-service/src/main/java/ru/techfix/notification/NotificationApplication.java#L20) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>notification-service/src/main/java/ru/techfix/notification/NotificationController.java</code> — 157 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L1) | <code>package ru.techfix.notification;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L3) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L4](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L4) | <code>import jakarta.persistence.EnumType;</code> | Подключает `EnumType` для JPA-отображения сущностей и транзакций. |
| [L5](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L5) | <code>import jakarta.persistence.Enumerated;</code> | Подключает `Enumerated` для JPA-отображения сущностей и транзакций. |
| [L6](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L6) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L7](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L7) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L8](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L8) | <code>import jakarta.validation.Valid;</code> | Подключает `Valid` для проверки входных данных. |
| [L9](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L9) | <code>import jakarta.validation.constraints.NotBlank;</code> | Подключает `NotBlank` для проверки входных данных. |
| [L10](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L10) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L11](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L11) | <code>import java.util.List;</code> | Подключает `List` для коллекций и служебных Java-типов. |
| [L12](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L12) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L13](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L13) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L14](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L14) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L15](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L15) | <code>import org.springframework.scheduling.annotation.Scheduled;</code> | Подключает `Scheduled` для фоновых задач по расписанию. |
| [L16](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L16) | <code>import org.springframework.stereotype.Component;</code> | Подключает `Component` для вызова или проверки ниже. |
| [L17](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L17) | <code>import org.springframework.web.bind.annotation.GetMapping;</code> | Подключает `GetMapping` для обработки HTTP-запросов и ответов. |
| [L18](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L18) | <code>import org.springframework.web.bind.annotation.PostMapping;</code> | Подключает `PostMapping` для обработки HTTP-запросов и ответов. |
| [L19](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L19) | <code>import org.springframework.web.bind.annotation.RequestBody;</code> | Подключает `RequestBody` для обработки HTTP-запросов и ответов. |
| [L20](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L20) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L21](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L21) | <code>import org.springframework.web.bind.annotation.RequestParam;</code> | Подключает `RequestParam` для обработки HTTP-запросов и ответов. |
| [L22](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L22) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L23](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L23) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L24](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L24) | <code>import org.springframework.web.client.RestClient;</code> | Подключает `RestClient` для обработки HTTP-запросов и ответов. |
| [L25](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L25) | <code>import org.springframework.web.client.RestClientException;</code> | Подключает `RestClientException` для обработки HTTP-запросов и ответов. |
| [L26](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L26) | <code>import org.springframework.http.client.SimpleClientHttpRequestFactory;</code> | Подключает `SimpleClientHttpRequestFactory` для HTTP-статусов, заголовков и тела. |
| [L27](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L27) | <code>import ru.techfix.security.AccessControl;</code> | Подключает `AccessControl` для общей проверки токенов и ролей. |
| [L28](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L28) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L30](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L30) | <code>/** Принимает события заявок и выдаёт уведомления их владельцу. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L31](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L31) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L32](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L32) | <code>@RequestMapping(&quot;/api/v1/notifications&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L33](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L33) | <code>public class NotificationController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L34](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L34) | <code>    private final NotificationRepository notifications;</code> | Объявляет внутреннее поле `notifications`; его тип и начальное значение указаны слева и справа. |
| [L35](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L35) | <code>    private final AccessControl access;</code> | Объявляет внутреннее поле `access`; его тип и начальное значение указаны слева и справа. |
| [L37](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L37) | <code>    /** Подключает хранилище уведомлений и проверку доступа. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L38](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L38) | <code>    NotificationController(NotificationRepository notifications, AccessControl access) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L39](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L39) | <code>        this.notifications = notifications; this.access = access;</code> | Сохраняет полученную зависимость или значение в поле `notifications` объекта. |
| [L40](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L40) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L42](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L42) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L43](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L43) | <code>     * Сохраняет событие от внутреннего сервиса с защитой от повторной отправки.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L44](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L44) | <code>     * @param input идентификатор события, адресат и текст</code> | JavaDoc описывает назначение входного параметра. |
| [L45](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L45) | <code>     * @return сохранённое уведомление</code> | JavaDoc описывает возвращаемое значение. |
| [L46](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L46) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L47](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L47) | <code>    @PostMapping</code> | Связывает метод с HTTP POST указанного пути. |
| [L48](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L48) | <code>    public NotificationView enqueue(@Valid @RequestBody NewNotification input) {</code> | Объявляет метод `enqueue`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L49](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L49) | <code>        access.require(TokenCodec.Role.SERVICE);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L50](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L50) | <code>        Notification existing = notifications.findById(input.id()).orElse(null);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L51](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L51) | <code>        if (existing != null) {</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L52](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L52) | <code>            if (!existing.customerId.equals(input.customerId()) &#124;&#124; !existing.requestId.equals(input.requestId()))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L53](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L53) | <code>                throw new ResponseStatusException(HttpStatus.CONFLICT, &quot;Event id reused&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L54](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L54) | <code>            return view(existing);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L55](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L55) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L56](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L56) | <code>        return view(notifications.save(new Notification(input.id(), input.customerId(),</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L57](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L57) | <code>                input.requestId(), input.type(), input.message())));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L58](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L58) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L60](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L60) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L61](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L61) | <code>     * Возвращает уведомления клиента от новых к старым.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L62](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L62) | <code>     * @param customerId идентификатор владельца уведомлений</code> | JavaDoc описывает назначение входного параметра. |
| [L63](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L63) | <code>     * @return сохранённые уведомления клиента</code> | JavaDoc описывает возвращаемое значение. |
| [L64](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L64) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L65](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L65) | <code>    @GetMapping</code> | Связывает метод с HTTP GET указанного пути. |
| [L66](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L66) | <code>    public List&lt;NotificationView&gt; list(@RequestParam String customerId) {</code> | Объявляет метод `list`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L67](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L67) | <code>        access.requireOwnerOrStaff(customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L68](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L68) | <code>        return notifications.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()</code> | Возвращает результат указанного выражения из текущего метода. |
| [L69](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L69) | <code>                .map(NotificationController::view).toList();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L70](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L70) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L72](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L72) | <code>    /** Создаёт ответ API из сохранённого уведомления. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L73](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L73) | <code>    private static NotificationView view(Notification n) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L74](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L74) | <code>        return new NotificationView(n.id, n.requestId, n.type, n.message, n.status,</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L75](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L75) | <code>                n.attempts, n.createdAt);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L76](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L76) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L78](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L78) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L79](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L79) | <code>     * Проверяемое событие для добавления в очередь доставки.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L80](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L80) | <code>     * @param id уникальный идентификатор события для идемпотентности</code> | JavaDoc описывает назначение входного параметра. |
| [L81](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L81) | <code>     * @param customerId идентификатор адресата</code> | JavaDoc описывает назначение входного параметра. |
| [L82](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L82) | <code>     * @param requestId идентификатор заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L83](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L83) | <code>     * @param type тип события, например {@code CONFIRMED}</code> | JavaDoc описывает назначение входного параметра. |
| [L84](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L84) | <code>     * @param message текст уведомления</code> | JavaDoc описывает назначение входного параметра. |
| [L85](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L85) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L86](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L86) | <code>    public record NewNotification(@NotBlank String id, @NotBlank String customerId,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L87](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L87) | <code>            @NotBlank String requestId, @NotBlank String type, @NotBlank String message) {}</code> | Требует непустую строку, состоящую не только из пробелов. |
| [L88](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L88) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L89](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L89) | <code>     * Уведомление со статусом и числом неудачных попыток доставки.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L90](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L90) | <code>     * @param id идентификатор события</code> | JavaDoc описывает назначение входного параметра. |
| [L91](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L91) | <code>     * @param requestId связанная заявка</code> | JavaDoc описывает назначение входного параметра. |
| [L92](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L92) | <code>     * @param type тип изменения заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L93](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L93) | <code>     * @param message текст для клиента</code> | JavaDoc описывает назначение входного параметра. |
| [L94](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L94) | <code>     * @param status состояние внешней доставки</code> | JavaDoc описывает назначение входного параметра. |
| [L95](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L95) | <code>     * @param attempts число неудачных попыток</code> | JavaDoc описывает назначение входного параметра. |
| [L96](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L96) | <code>     * @param createdAt время получения события</code> | JavaDoc описывает назначение входного параметра. |
| [L97](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L97) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L98](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L98) | <code>    public record NotificationView(String id, String requestId, String type, String message,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L99](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L99) | <code>            DeliveryStatus status, int attempts, OffsetDateTime createdAt) {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L100](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L100) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L102](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L102) | <code>/** Состояние внешней доставки уведомления. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L103](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L103) | <code>enum DeliveryStatus { PENDING, DELIVERED }</code> | Перечисляет допустимые состояния или роли, используемые в бизнес-логике. |
| [L105](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L105) | <code>/** Уведомление, сохранённое до успешной доставки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L106](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L106) | <code>@Entity @Table(name = &quot;notifications&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L107](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L107) | <code>class Notification {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L108](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L108) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L109](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L109) | <code>    String customerId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L110](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L110) | <code>    String requestId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L111](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L111) | <code>    String type;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L112](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L112) | <code>    String message;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L113](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L113) | <code>    @Enumerated(EnumType.STRING) DeliveryStatus status;</code> | Сохраняет enum в текстовом представлении, а не числом. |
| [L114](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L114) | <code>    int attempts;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L115](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L115) | <code>    OffsetDateTime createdAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L116](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L116) | <code>    OffsetDateTime nextAttemptAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L117](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L117) | <code>    protected Notification() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L118](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L118) | <code>    Notification(String id, String customerId, String requestId, String type, String message) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L119](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L119) | <code>        this.id = id; this.customerId = customerId; this.requestId = requestId;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L120](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L120) | <code>        this.type = type; this.message = message; this.status = DeliveryStatus.PENDING;</code> | Сохраняет полученную зависимость или значение в поле `type` объекта. |
| [L121](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L121) | <code>        this.createdAt = OffsetDateTime.now(); this.nextAttemptAt = createdAt;</code> | Сохраняет полученную зависимость или значение в поле `createdAt` объекта. |
| [L122](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L122) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L123](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L123) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L125](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L125) | <code>/** Запросы уведомлений клиента и очереди повторной доставки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L126](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L126) | <code>interface NotificationRepository extends JpaRepository&lt;Notification, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L127](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L127) | <code>    List&lt;Notification&gt; findByCustomerIdOrderByCreatedAtDesc(String customerId);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L128](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L128) | <code>    List&lt;Notification&gt; findByStatusAndNextAttemptAtBefore(DeliveryStatus status, OffsetDateTime before);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L129](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L129) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L131](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L131) | <code>/** Отправляет ожидающие уведомления на настроенный webhook. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L132](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L132) | <code>@Component</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L133](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L133) | <code>class NotificationDispatcher {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L134](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L134) | <code>    private final NotificationRepository notifications;</code> | Объявляет внутреннее поле `notifications`; его тип и начальное значение указаны слева и справа. |
| [L135](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L135) | <code>    private final String webhookUrl;</code> | Объявляет внутреннее поле `webhookUrl`; его тип и начальное значение указаны слева и справа. |
| [L136](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L136) | <code>    private final String webhookKey;</code> | Объявляет внутреннее поле `webhookKey`; его тип и начальное значение указаны слева и справа. |
| [L137](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L137) | <code>    private final RestClient client;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L139](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L139) | <code>    /** Настраивает адрес и ключ webhook; пустой адрес включает локальный режим. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L140](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L140) | <code>    NotificationDispatcher(NotificationRepository notifications,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L141](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L141) | <code>            @Value(&quot;${techfix.webhook-url:}&quot;) String webhookUrl,</code> | Подставляет значение из конфигурации Spring. |
| [L142](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L142) | <code>            @Value(&quot;${techfix.webhook-key:}&quot;) String webhookKey) {</code> | Подставляет значение из конфигурации Spring. |
| [L143](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L143) | <code>        this.notifications = notifications; this.webhookUrl = webhookUrl; this.webhookKey = webhookKey;</code> | Сохраняет полученную зависимость или значение в поле `notifications` объекта. |
| [L144](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L144) | <code>        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L145](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L145) | <code>        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L146](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L146) | <code>        this.client = RestClient.builder().requestFactory(factory).build();</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L147](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L147) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L149](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L149) | <code>    /** Доставляет готовые уведомления или назначает повтор с растущей задержкой. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L150](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L150) | <code>    @Scheduled(fixedDelayString = &quot;${techfix.dispatch-delay-ms:5000}&quot;)</code> | Периодически запускает фоновый обработчик после указанной задержки. |
| [L151](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L151) | <code>    void dispatch() {</code> | Объявляет метод `dispatch`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L152](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L152) | <code>        for (Notification n : notifications.findByStatusAndNextAttemptAtBefore(</code> | Перебирает элементы выборки или коллекции по одному. |
| [L153](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L153) | <code>                DeliveryStatus.PENDING, OffsetDateTime.now().plusNanos(1))) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L154](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L154) | <code>            try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L155](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L155) | <code>                if (!webhookUrl.isBlank()) client.post().uri(webhookUrl)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L156](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L156) | <code>                        .header(&quot;X-Webhook-Key&quot;, webhookKey)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L157](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L157) | <code>                        .body(new Delivery(n.id, n.customerId, n.requestId, n.type, n.message))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L158](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L158) | <code>                        .retrieve().toBodilessEntity();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L159](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L159) | <code>                n.status = DeliveryStatus.DELIVERED;</code> | Обновляет `n.status` результатом выражения справа. |
| [L160](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L160) | <code>            } catch (RestClientException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L161](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L161) | <code>                n.attempts++;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L162](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L162) | <code>                n.nextAttemptAt = OffsetDateTime.now().plusSeconds(</code> | Обновляет `n.nextAttemptAt` результатом выражения справа. |
| [L163](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L163) | <code>                        Math.min(3600, 5L &lt;&lt; Math.min(n.attempts, 9)));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L164](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L164) | <code>            }</code> | Закрывает предыдущий блок кода. |
| [L165](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L165) | <code>            notifications.save(n);</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L166](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L166) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L167](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L167) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L169](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L169) | <code>    /** Тело HTTP-запроса внешней доставки. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L170](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L170) | <code>    private record Delivery(String id, String customerId, String requestId, String type, String message) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L171](notification-service/src/main/java/ru/techfix/notification/NotificationController.java#L171) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>notification-service/src/main/resources/application.yml</code> — 24 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](notification-service/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](notification-service/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8085}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](notification-service/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](notification-service/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](notification-service/src/main/resources/application.yml#L5) | <code>    name: notification-service</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](notification-service/src/main/resources/application.yml#L6) | <code>  datasource:</code> | Открывает вложенную группу настройки «datasource». |
| [L7](notification-service/src/main/resources/application.yml#L7) | <code>    url: ${DB_URL:jdbc:h2:file:./data/notification;DB_CLOSE_ON_EXIT=FALSE}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](notification-service/src/main/resources/application.yml#L8) | <code>    username: ${DB_USER:sa}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](notification-service/src/main/resources/application.yml#L9) | <code>    password: ${DB_PASSWORD:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](notification-service/src/main/resources/application.yml#L10) | <code>  jpa:</code> | Открывает вложенную группу настройки «jpa». |
| [L11](notification-service/src/main/resources/application.yml#L11) | <code>    hibernate:</code> | Открывает вложенную группу настройки «hibernate». |
| [L12](notification-service/src/main/resources/application.yml#L12) | <code>      ddl-auto: validate</code> | Задаёт значение параметра «ddl-auto» для контейнера или Spring. |
| [L13](notification-service/src/main/resources/application.yml#L13) | <code>    open-in-view: false</code> | Задаёт значение параметра «open-in-view» для контейнера или Spring. |
| [L14](notification-service/src/main/resources/application.yml#L14) | <code>  flyway:</code> | Открывает вложенную группу настройки «flyway». |
| [L15](notification-service/src/main/resources/application.yml#L15) | <code>    enabled: true</code> | Задаёт значение параметра «enabled» для контейнера или Spring. |
| [L16](notification-service/src/main/resources/application.yml#L16) | <code>techfix:</code> | Открывает вложенную группу настройки «techfix». |
| [L17](notification-service/src/main/resources/application.yml#L17) | <code>  token-secret: ${TECHFIX_TOKEN_SECRET:local-development-secret-change-before-deployment}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L18](notification-service/src/main/resources/application.yml#L18) | <code>  webhook-url: ${NOTIFICATION_WEBHOOK_URL:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L19](notification-service/src/main/resources/application.yml#L19) | <code>  webhook-key: ${NOTIFICATION_WEBHOOK_KEY:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L20](notification-service/src/main/resources/application.yml#L20) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L21](notification-service/src/main/resources/application.yml#L21) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L22](notification-service/src/main/resources/application.yml#L22) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L23](notification-service/src/main/resources/application.yml#L23) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L24](notification-service/src/main/resources/application.yml#L24) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>notification-service/src/main/resources/db/migration/V1__init.sql</code> — 13 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](notification-service/src/main/resources/db/migration/V1__init.sql#L1) | <code>CREATE TABLE notifications (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](notification-service/src/main/resources/db/migration/V1__init.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](notification-service/src/main/resources/db/migration/V1__init.sql#L3) | <code>  customer_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `customer_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L4](notification-service/src/main/resources/db/migration/V1__init.sql#L4) | <code>  request_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `request_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](notification-service/src/main/resources/db/migration/V1__init.sql#L5) | <code>  type VARCHAR(255) NOT NULL,</code> | Объявляет столбец `type`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](notification-service/src/main/resources/db/migration/V1__init.sql#L6) | <code>  message VARCHAR(255) NOT NULL,</code> | Объявляет столбец `message`; SQL-тип и ограничение NULL записаны рядом. |
| [L7](notification-service/src/main/resources/db/migration/V1__init.sql#L7) | <code>  status VARCHAR(32) NOT NULL,</code> | Объявляет столбец `status`; SQL-тип и ограничение NULL записаны рядом. |
| [L8](notification-service/src/main/resources/db/migration/V1__init.sql#L8) | <code>  attempts INTEGER NOT NULL,</code> | Объявляет столбец `attempts`; SQL-тип и ограничение NULL записаны рядом. |
| [L9](notification-service/src/main/resources/db/migration/V1__init.sql#L9) | <code>  created_at TIMESTAMP WITH TIME ZONE NOT NULL,</code> | Объявляет столбец `created_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L10](notification-service/src/main/resources/db/migration/V1__init.sql#L10) | <code>  next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL</code> | Объявляет столбец `next_attempt_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L11](notification-service/src/main/resources/db/migration/V1__init.sql#L11) | <code>);</code> | Завершает объявление таблицы и её ограничений. |
| [L12](notification-service/src/main/resources/db/migration/V1__init.sql#L12) | <code>CREATE INDEX ix_notifications_customer ON notifications(customer_id, created_at);</code> | Создаёт индекс для ускорения указанного запроса. |
| [L13](notification-service/src/main/resources/db/migration/V1__init.sql#L13) | <code>CREATE INDEX ix_notifications_retry ON notifications(status, next_attempt_at);</code> | Создаёт индекс для ускорения указанного запроса. |

</details>

<details><summary><code>notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java</code> — 79 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L1) | <code>package ru.techfix.notification;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L3) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L4](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L4) | <code>import java.net.InetSocketAddress;</code> | Подключает `InetSocketAddress` для вызова или проверки ниже. |
| [L5](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L5) | <code>import java.net.http.HttpClient;</code> | Подключает `HttpClient` для вызова или проверки ниже. |
| [L6](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L6) | <code>import java.net.http.HttpRequest;</code> | Подключает `HttpRequest` для вызова или проверки ниже. |
| [L7](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L7) | <code>import java.net.http.HttpResponse;</code> | Подключает `HttpResponse` для вызова или проверки ниже. |
| [L8](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L8) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L9](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L9) | <code>import java.util.concurrent.atomic.AtomicInteger;</code> | Подключает `AtomicInteger` для коллекций и служебных Java-типов. |
| [L10](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L10) | <code>import com.sun.net.httpserver.HttpServer;</code> | Подключает `HttpServer` для вызова или проверки ниже. |
| [L11](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L11) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L12](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L12) | <code>import org.junit.jupiter.api.BeforeEach;</code> | Подключает `BeforeEach` для вызова или проверки ниже. |
| [L13](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L13) | <code>import org.springframework.beans.factory.annotation.Autowired;</code> | Подключает `Autowired` для вызова или проверки ниже. |
| [L14](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L14) | <code>import org.springframework.boot.test.context.SpringBootTest;</code> | Подключает `SpringBootTest` для запуска и настройки Spring Boot. |
| [L15](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L15) | <code>import org.springframework.core.env.Environment;</code> | Подключает `Environment` для вызова или проверки ниже. |
| [L16](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L16) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L17](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L17) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L19](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L19) | <code>@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,</code> | Поднимает Spring-контекст для интеграционной проверки сервиса. |
| [L20](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L20) | <code>        properties = {&quot;spring.datasource.url=jdbc:h2:mem:notification-test;DB_CLOSE_DELAY=-1&quot;,</code> | Обновляет `properties` результатом выражения справа. |
| [L21](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L21) | <code>                &quot;techfix.dispatch-delay-ms=3600000&quot;})</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L22](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L22) | <code>class NotificationApiTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L23](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L23) | <code>    @Autowired Environment environment;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L24](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L24) | <code>    @Autowired NotificationRepository repository;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L25](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L25) | <code>    @Autowired NotificationDispatcher dispatcher;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L26](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L26) | <code>    private final HttpClient client = HttpClient.newHttpClient();</code> | Объявляет внутренний метод `newHttpClient` для использования внутри этого типа. |
| [L27](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L27) | <code>    private final TokenCodec tokens = new TokenCodec(&quot;local-development-secret-change-before-deployment&quot;);</code> | Объявляет внутренний метод `TokenCodec` для использования внутри этого типа. |
| [L29](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L29) | <code>    @BeforeEach void clearNotifications() { repository.deleteAll(); }</code> | JUnit выполняет подготовку перед каждым тестовым методом. |
| [L31](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L31) | <code>    @Test void queueIsIdempotentAndDeliveredToLocalInbox() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L32](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L32) | <code>        String body = &quot;{\&quot;id\&quot;:\&quot;event-1\&quot;,\&quot;customerId\&quot;:\&quot;demo\&quot;,\&quot;requestId\&quot;:\&quot;r1\&quot;,&quot;</code> | Присваивает вычисленное значение переменной или полю. |
| [L33](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L33) | <code>                + &quot;\&quot;type\&quot;:\&quot;CONFIRMED\&quot;,\&quot;message\&quot;:\&quot;Запись подтверждена\&quot;}&quot;;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L34](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L34) | <code>        assertEquals(200, post(body, token(&quot;request-service&quot;, TokenCodec.Role.SERVICE)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L35](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L35) | <code>        assertEquals(200, post(body, token(&quot;request-service&quot;, TokenCodec.Role.SERVICE)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L36](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L36) | <code>        assertEquals(1, repository.count());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L37](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L37) | <code>        assertEquals(403, get(&quot;/api/v1/notifications?customerId=demo&quot;,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L38](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L38) | <code>                token(&quot;other&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L39](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L39) | <code>        dispatcher.dispatch();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L40](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L40) | <code>        assertEquals(DeliveryStatus.DELIVERED, repository.findById(&quot;event-1&quot;).orElseThrow().status);</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L41](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L41) | <code>        HttpResponse&lt;String&gt; inbox = get(&quot;/api/v1/notifications?customerId=demo&quot;,</code> | Присваивает вычисленное значение переменной или полю. |
| [L42](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L42) | <code>                token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L43](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L43) | <code>        assertEquals(200, inbox.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L44](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L44) | <code>        assertTrue(inbox.body().contains(&quot;Запись подтверждена&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L45](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L45) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L47](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L47) | <code>    @Test void failedWebhookDeliveryIsRetried() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L48](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L48) | <code>        AtomicInteger calls = new AtomicInteger();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L49](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L49) | <code>        HttpServer webhook = HttpServer.create(new InetSocketAddress(&quot;localhost&quot;, 0), 0);</code> | Присваивает вычисленное значение переменной или полю. |
| [L50](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L50) | <code>        webhook.createContext(&quot;/deliver&quot;, exchange -&gt; {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L51](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L51) | <code>            int status = calls.incrementAndGet() == 1 ? 500 : 200;</code> | Присваивает вычисленное значение переменной или полю. |
| [L52](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L52) | <code>            exchange.sendResponseHeaders(status, -1);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L53](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L53) | <code>            exchange.close();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L54](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L54) | <code>        });</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L55](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L55) | <code>        webhook.start();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L56](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L56) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L57](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L57) | <code>            String url = &quot;http://localhost:&quot; + webhook.getAddress().getPort() + &quot;/deliver&quot;;</code> | Присваивает вычисленное значение переменной или полю. |
| [L58](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L58) | <code>            NotificationDispatcher retrying = new NotificationDispatcher(repository, url, &quot;test-key&quot;);</code> | Создаёт объект и присваивает его переменной или полю. |
| [L59](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L59) | <code>            repository.save(new Notification(&quot;retry-event&quot;, &quot;demo&quot;, &quot;r2&quot;, &quot;DONE&quot;, &quot;Готово&quot;));</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L60](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L60) | <code>            retrying.dispatch();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L61](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L61) | <code>            Notification failed = repository.findById(&quot;retry-event&quot;).orElseThrow();</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L62](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L62) | <code>            assertEquals(DeliveryStatus.PENDING, failed.status);</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L63](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L63) | <code>            assertEquals(1, failed.attempts);</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L64](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L64) | <code>            failed.nextAttemptAt = OffsetDateTime.now().minusSeconds(1);</code> | Обновляет `failed.nextAttemptAt` результатом выражения справа. |
| [L65](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L65) | <code>            repository.save(failed);</code> | Передаёт объект или коллекцию в JPA-репозиторий для сохранения. |
| [L66](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L66) | <code>            retrying.dispatch();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L67](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L67) | <code>            assertEquals(DeliveryStatus.DELIVERED,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L68](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L68) | <code>                    repository.findById(&quot;retry-event&quot;).orElseThrow().status);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L69](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L69) | <code>            assertEquals(2, calls.get());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L70](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L70) | <code>        } finally { webhook.stop(0); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L71](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L71) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L73](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L73) | <code>    private HttpResponse&lt;String&gt; post(String body, String token) throws Exception {</code> | Объявляет внутренний метод `post` для использования внутри этого типа. |
| [L74](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L74) | <code>        return client.send(HttpRequest.newBuilder(uri(&quot;/api/v1/notifications&quot;))</code> | Возвращает результат указанного выражения из текущего метода. |
| [L75](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L75) | <code>                .header(&quot;Authorization&quot;, &quot;Bearer &quot; + token).header(&quot;Content-Type&quot;, &quot;application/json&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L76](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L76) | <code>                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L77](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L77) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L78](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L78) | <code>    private HttpResponse&lt;String&gt; get(String path, String token) throws Exception {</code> | Объявляет внутренний метод `get` для использования внутри этого типа. |
| [L79](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L79) | <code>        return client.send(HttpRequest.newBuilder(uri(path)).header(&quot;Authorization&quot;, &quot;Bearer &quot; + token)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L80](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L80) | <code>                .GET().build(), HttpResponse.BodyHandlers.ofString());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L81](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L81) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L82](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L82) | <code>    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 300); }</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L83](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L83) | <code>    private URI uri(String path) { return URI.create(&quot;http://localhost:&quot;</code> | Объявляет внутренний метод `uri` для использования внутри этого типа. |
| [L84](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L84) | <code>            + environment.getProperty(&quot;local.server.port&quot;) + path); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L85](notification-service/src/test/java/ru/techfix/notification/NotificationApiTest.java#L85) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>payment-service/build.gradle</code> — 2 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](payment-service/build.gradle#L1) | <code>dependencies { implementation project(&#x27;:security-common&#x27;) }</code> | Подключает платформу версий или библиотеку для указанного этапа сборки. |
| [L2](payment-service/build.gradle#L2) | <code>springBoot { mainClass = &#x27;ru.techfix.payment.PaymentApplication&#x27; }</code> | Задаёт параметр сборки или продолжает выражение Gradle. |

</details>

<details><summary><code>payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java</code> — 18 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L1) | <code>package ru.techfix.payment;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L3) | <code>import org.springframework.boot.SpringApplication;</code> | Подключает `SpringApplication` для запуска и настройки Spring Boot. |
| [L4](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L4) | <code>import org.springframework.boot.autoconfigure.SpringBootApplication;</code> | Подключает `SpringBootApplication` для запуска и настройки Spring Boot. |
| [L6](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L6) | <code>/**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L7](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L7) | <code> * Точка входа сервиса счетов и оплаты.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L8](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L8) | <code> * Spring Boot создаёт HTTP-контроллер, JPA-репозиторий и адаптер провайдера.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L9](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L9) | <code> */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L10](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L10) | <code>@SpringBootApplication</code> | Включает автоконфигурацию Spring Boot и поиск компонентов приложения. |
| [L11](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L11) | <code>@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L12](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L12) | <code>public class PaymentApplication {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L13](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L13) | <code>    /** Создаёт конфигурацию приложения для Spring Boot. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L14](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L14) | <code>    public PaymentApplication() {}</code> | Объявляет метод `PaymentApplication`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L16](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L16) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L17](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L17) | <code>     * Запускает Spring Boot и применяет миграции до приёма запросов.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L18](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L18) | <code>     * @param args аргументы командной строки Spring Boot</code> | JavaDoc описывает назначение входного параметра. |
| [L19](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L19) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L20](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L20) | <code>    public static void main(String[] args) { SpringApplication.run(PaymentApplication.class, args); }</code> | Точка входа JVM; передаёт аргументы в запуск Spring Boot. |
| [L21](payment-service/src/main/java/ru/techfix/payment/PaymentApplication.java#L21) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>payment-service/src/main/java/ru/techfix/payment/PaymentController.java</code> — 269 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L1) | <code>package ru.techfix.payment;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L3) | <code>import jakarta.persistence.Entity;</code> | Подключает `Entity` для JPA-отображения сущностей и транзакций. |
| [L4](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L4) | <code>import jakarta.persistence.EnumType;</code> | Подключает `EnumType` для JPA-отображения сущностей и транзакций. |
| [L5](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L5) | <code>import jakarta.persistence.Enumerated;</code> | Подключает `Enumerated` для JPA-отображения сущностей и транзакций. |
| [L6](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L6) | <code>import jakarta.persistence.Id;</code> | Подключает `Id` для JPA-отображения сущностей и транзакций. |
| [L7](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L7) | <code>import jakarta.persistence.LockModeType;</code> | Подключает `LockModeType` для JPA-отображения сущностей и транзакций. |
| [L8](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L8) | <code>import jakarta.persistence.Table;</code> | Подключает `Table` для JPA-отображения сущностей и транзакций. |
| [L9](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L9) | <code>import jakarta.persistence.Version;</code> | Подключает `Version` для JPA-отображения сущностей и транзакций. |
| [L10](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L10) | <code>import jakarta.transaction.Transactional;</code> | Подключает `Transactional` для вызова или проверки ниже. |
| [L11](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L11) | <code>import jakarta.validation.Valid;</code> | Подключает `Valid` для проверки входных данных. |
| [L12](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L12) | <code>import jakarta.validation.constraints.NotBlank;</code> | Подключает `NotBlank` для проверки входных данных. |
| [L13](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L13) | <code>import jakarta.validation.constraints.Positive;</code> | Подключает `Positive` для проверки входных данных. |
| [L14](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L14) | <code>import jakarta.validation.constraints.PositiveOrZero;</code> | Подключает `PositiveOrZero` для проверки входных данных. |
| [L15](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L15) | <code>import java.time.OffsetDateTime;</code> | Подключает `OffsetDateTime` для дат и времени. |
| [L16](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L16) | <code>import java.util.List;</code> | Подключает `List` для коллекций и служебных Java-типов. |
| [L17](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L17) | <code>import java.util.UUID;</code> | Подключает `UUID` для коллекций и служебных Java-типов. |
| [L18](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L18) | <code>import org.springframework.beans.factory.annotation.Value;</code> | Подключает `Value` для вызова или проверки ниже. |
| [L19](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L19) | <code>import org.springframework.data.jpa.repository.JpaRepository;</code> | Подключает `JpaRepository` для репозиториев Spring Data. |
| [L20](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L20) | <code>import org.springframework.dao.DataIntegrityViolationException;</code> | Подключает `DataIntegrityViolationException` для вызова или проверки ниже. |
| [L21](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L21) | <code>import org.springframework.data.jpa.repository.Lock;</code> | Подключает `Lock` для репозиториев Spring Data. |
| [L22](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L22) | <code>import org.springframework.data.jpa.repository.Query;</code> | Подключает `Query` для репозиториев Spring Data. |
| [L23](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L23) | <code>import org.springframework.http.HttpStatus;</code> | Подключает `HttpStatus` для HTTP-статусов, заголовков и тела. |
| [L24](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L24) | <code>import org.springframework.http.client.SimpleClientHttpRequestFactory;</code> | Подключает `SimpleClientHttpRequestFactory` для HTTP-статусов, заголовков и тела. |
| [L25](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L25) | <code>import org.springframework.stereotype.Component;</code> | Подключает `Component` для вызова или проверки ниже. |
| [L26](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L26) | <code>import org.springframework.web.bind.annotation.GetMapping;</code> | Подключает `GetMapping` для обработки HTTP-запросов и ответов. |
| [L27](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L27) | <code>import org.springframework.web.bind.annotation.PathVariable;</code> | Подключает `PathVariable` для обработки HTTP-запросов и ответов. |
| [L28](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L28) | <code>import org.springframework.web.bind.annotation.PostMapping;</code> | Подключает `PostMapping` для обработки HTTP-запросов и ответов. |
| [L29](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L29) | <code>import org.springframework.web.bind.annotation.RequestBody;</code> | Подключает `RequestBody` для обработки HTTP-запросов и ответов. |
| [L30](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L30) | <code>import org.springframework.web.bind.annotation.RequestMapping;</code> | Подключает `RequestMapping` для обработки HTTP-запросов и ответов. |
| [L31](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L31) | <code>import org.springframework.web.bind.annotation.RestController;</code> | Подключает `RestController` для обработки HTTP-запросов и ответов. |
| [L32](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L32) | <code>import org.springframework.web.client.RestClient;</code> | Подключает `RestClient` для обработки HTTP-запросов и ответов. |
| [L33](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L33) | <code>import org.springframework.web.client.RestClientException;</code> | Подключает `RestClientException` для обработки HTTP-запросов и ответов. |
| [L34](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L34) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L35](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L35) | <code>import ru.techfix.security.AccessControl;</code> | Подключает `AccessControl` для общей проверки токенов и ролей. |
| [L36](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L36) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L38](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L38) | <code>/**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L39](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L39) | <code> * Управляет окончательной стоимостью ремонта и оплатой счёта.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L40](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L40) | <code> * Счёт создаёт сотрудник после завершения заявки; читать и оплачивать его</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L41](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L41) | <code> * могут владелец, сотрудник и доверенный внутренний сервис.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L42](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L42) | <code> */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L43](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L43) | <code>@RestController</code> | Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ. |
| [L44](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L44) | <code>@RequestMapping(&quot;/api/v1/payments&quot;)</code> | Задаёт общий маршрут контроллера или универсальный маршрут метода. |
| [L45](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L45) | <code>public class PaymentController {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L46](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L46) | <code>    private final InvoiceRepository invoices;</code> | Объявляет внутреннее поле `invoices`; его тип и начальное значение указаны слева и справа. |
| [L47](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L47) | <code>    private final AccessControl access;</code> | Объявляет внутреннее поле `access`; его тип и начальное значение указаны слева и справа. |
| [L48](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L48) | <code>    private final PaymentProvider provider;</code> | Объявляет внутреннее поле `provider`; его тип и начальное значение указаны слева и справа. |
| [L49](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L49) | <code>    private final RequestLookup requests;</code> | Объявляет внутреннее поле `requests`; его тип и начальное значение указаны слева и справа. |
| [L51](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L51) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L52](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L52) | <code>     * Подключает хранилище, проверку прав, провайдера и клиента заявок.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L53](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L53) | <code>     * @param invoices хранилище счетов</code> | JavaDoc описывает назначение входного параметра. |
| [L54](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L54) | <code>     * @param access проверка Bearer-токена</code> | JavaDoc описывает назначение входного параметра. |
| [L55](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L55) | <code>     * @param provider локальный или внешний платёжный адаптер</code> | JavaDoc описывает назначение входного параметра. |
| [L56](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L56) | <code>     * @param requests клиент сервиса заявок</code> | JavaDoc описывает назначение входного параметра. |
| [L57](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L57) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L58](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L58) | <code>    PaymentController(InvoiceRepository invoices, AccessControl access,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L59](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L59) | <code>            PaymentProvider provider, RequestLookup requests) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L60](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L60) | <code>        this.invoices = invoices; this.access = access; this.provider = provider; this.requests = requests;</code> | Сохраняет полученную зависимость или значение в поле `invoices` объекта. |
| [L61](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L61) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L63](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L63) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L64](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L64) | <code>     * Создаёт один счёт для завершённой заявки.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L65](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L65) | <code>     * Проверяет владельца заявки и складывает стоимость работы и запчастей</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L66](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L66) | <code>     * через {@link Math#addExact(long, long)}, чтобы исключить переполнение.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L67](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L67) | <code>     * @param input идентификаторы и составляющие стоимости в копейках</code> | JavaDoc описывает назначение входного параметра. |
| [L68](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L68) | <code>     * @return сохранённый счёт со статусом {@code PENDING}</code> | JavaDoc описывает возвращаемое значение. |
| [L69](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L69) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L70](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L70) | <code>    @PostMapping(&quot;/invoices&quot;)</code> | Связывает метод с HTTP POST указанного пути. |
| [L71](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L71) | <code>    public InvoiceView create(@Valid @RequestBody NewInvoice input) {</code> | Объявляет метод `create`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L72](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L72) | <code>        access.require(TokenCodec.Role.STAFF);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L73](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L73) | <code>        RequestLookup.RequestRef request = requests.get(input.requestId());</code> | Присваивает вычисленное значение переменной или полю. |
| [L74](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L74) | <code>        if (!request.customerId().equals(input.customerId()) &#124;&#124; !request.status().equals(&quot;DONE&quot;))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L75](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L75) | <code>            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, &quot;Request must be completed and owned by customer&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L76](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L76) | <code>        if (invoices.existsByRequestId(input.requestId()))</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L77](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L77) | <code>            throw new ResponseStatusException(HttpStatus.CONFLICT, &quot;Invoice already exists&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L78](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L78) | <code>        long total;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L79](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L79) | <code>        try { total = Math.addExact(input.laborCents(), input.partsCents()); }</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L80](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L80) | <code>        catch (ArithmeticException error) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, &quot;Amount overflow&quot;); }</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L81](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L81) | <code>        try { return view(invoices.saveAndFlush(new Invoice(UUID.randomUUID().toString(), input.requestId(),</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L82](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L82) | <code>                input.customerId(), input.laborCents(), input.partsCents(), total))); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L83](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L83) | <code>        catch (DataIntegrityViolationException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L84](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L84) | <code>            throw new ResponseStatusException(HttpStatus.CONFLICT, &quot;Invoice already exists&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L85](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L85) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L86](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L86) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L88](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L88) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L89](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L89) | <code>     * Возвращает счёт после проверки прав на данные клиента.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L90](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L90) | <code>     * @param id идентификатор счёта</code> | JavaDoc описывает назначение входного параметра. |
| [L91](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L91) | <code>     * @return счёт и его состояние</code> | JavaDoc описывает возвращаемое значение. |
| [L92](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L92) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L93](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L93) | <code>    @GetMapping(&quot;/invoices/{id}&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L94](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L94) | <code>    public InvoiceView get(@PathVariable String id) {</code> | Объявляет метод `get`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L95](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L95) | <code>        Invoice invoice = find(id);</code> | Присваивает вычисленное значение переменной или полю. |
| [L96](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L96) | <code>        access.requireOwnerOrStaff(invoice.customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L97](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L97) | <code>        return view(invoice);</code> | Возвращает результат указанного выражения из текущего метода. |
| [L98](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L98) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L100](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L100) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L101](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L101) | <code>     * Показывает все счета сотруднику для контроля выставления и оплаты.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L102](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L102) | <code>     * @return счета, упорядоченные по идентификатору заявки</code> | JavaDoc описывает возвращаемое значение. |
| [L103](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L103) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L104](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L104) | <code>    @GetMapping(&quot;/invoices&quot;)</code> | Связывает метод с HTTP GET указанного пути. |
| [L105](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L105) | <code>    public List&lt;InvoiceView&gt; allInvoices() {</code> | Объявляет метод `allInvoices`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L106](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L106) | <code>        access.require(TokenCodec.Role.STAFF);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L107](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L107) | <code>        return invoices.findAllByOrderByRequestIdAsc().stream()</code> | Возвращает результат указанного выражения из текущего метода. |
| [L108](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L108) | <code>                .map(PaymentController::view).toList();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L109](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L109) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L111](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L111) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L112](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L112) | <code>     * Выполняет оплату и фиксирует ссылку провайдера в одной транзакции.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L113](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L113) | <code>     * Пессимистическая блокировка не даёт двум запросам одновременно вызвать</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L114](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L114) | <code>     * провайдера для одного счёта; повтор для оплаченного счёта идемпотентен.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L115](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L115) | <code>     * @param id идентификатор счёта</code> | JavaDoc описывает назначение входного параметра. |
| [L116](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L116) | <code>     * @return оплаченный счёт</code> | JavaDoc описывает возвращаемое значение. |
| [L117](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L117) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L118](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L118) | <code>    @PostMapping(&quot;/invoices/{id}/pay&quot;)</code> | Связывает метод с HTTP POST указанного пути. |
| [L119](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L119) | <code>    @Transactional</code> | Выполняет изменения этого метода в одной транзакции его базы. |
| [L120](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L120) | <code>    public InvoiceView pay(@PathVariable String id) {</code> | Объявляет метод `pay`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L121](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L121) | <code>        Invoice invoice = invoices.findLocked(id).orElseThrow(() -&gt;</code> | Присваивает вычисленное значение переменной или полю. |
| [L122](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L122) | <code>                new ResponseStatusException(HttpStatus.NOT_FOUND, &quot;Invoice not found&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L123](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L123) | <code>        access.requireOwnerOrStaff(invoice.customerId);</code> | Проверяет роль или владение ресурсом перед доступом к данным. |
| [L124](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L124) | <code>        if (invoice.status == InvoiceStatus.PAID) return view(invoice);</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L125](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L125) | <code>        String reference = provider.charge(invoice.id, invoice.amountCents);</code> | Присваивает вычисленное значение переменной или полю. |
| [L126](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L126) | <code>        invoice.providerReference = reference;</code> | Обновляет `invoice.providerReference` результатом выражения справа. |
| [L127](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L127) | <code>        invoice.status = InvoiceStatus.PAID;</code> | Обновляет `invoice.status` результатом выражения справа. |
| [L128](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L128) | <code>        invoice.paidAt = OffsetDateTime.now();</code> | Обновляет `invoice.paidAt` результатом выражения справа. |
| [L129](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L129) | <code>        return view(invoices.saveAndFlush(invoice));</code> | Возвращает результат указанного выражения из текущего метода. |
| [L130](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L130) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L132](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L132) | <code>    /** Находит счёт или возвращает HTTP 404. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L133](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L133) | <code>    private Invoice find(String id) {</code> | Объявляет внутренний метод `find` для использования внутри этого типа. |
| [L134](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L134) | <code>        return invoices.findById(id).orElseThrow(() -&gt;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L135](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L135) | <code>                new ResponseStatusException(HttpStatus.NOT_FOUND, &quot;Invoice not found&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L136](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L136) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L137](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L137) | <code>    /** Преобразует сущность счёта в ответ API. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L138](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L138) | <code>    private static InvoiceView view(Invoice n) {</code> | Объявляет внутренний метод `view` для использования внутри этого типа. |
| [L139](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L139) | <code>        return new InvoiceView(n.id, n.requestId, n.customerId, n.laborCents, n.partsCents, n.amountCents,</code> | Создаёт новый объект ответа или модели и возвращает его вызывающему коду. |
| [L140](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L140) | <code>                n.status, n.providerReference, n.paidAt);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L141](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L141) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L143](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L143) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L144](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L144) | <code>     * Составляющие итоговой стоимости ремонта в копейках.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L145](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L145) | <code>     * @param requestId идентификатор завершённой заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L146](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L146) | <code>     * @param customerId идентификатор владельца заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L147](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L147) | <code>     * @param laborCents стоимость работ в копейках</code> | JavaDoc описывает назначение входного параметра. |
| [L148](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L148) | <code>     * @param partsCents стоимость запчастей в копейках</code> | JavaDoc описывает назначение входного параметра. |
| [L149](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L149) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L150](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L150) | <code>    public record NewInvoice(@NotBlank String requestId, @NotBlank String customerId,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L151](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L151) | <code>            @Positive long laborCents, @PositiveOrZero long partsCents) {}</code> | Требует положительное число. |
| [L152](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L152) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L153](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L153) | <code>     * Счёт с рассчитанной суммой, статусом и ссылкой провайдера.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L154](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L154) | <code>     * @param id идентификатор счёта</code> | JavaDoc описывает назначение входного параметра. |
| [L155](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L155) | <code>     * @param requestId заявка, для которой выставлен счёт</code> | JavaDoc описывает назначение входного параметра. |
| [L156](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L156) | <code>     * @param customerId владелец заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L157](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L157) | <code>     * @param laborCents стоимость работ в копейках</code> | JavaDoc описывает назначение входного параметра. |
| [L158](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L158) | <code>     * @param partsCents стоимость запчастей в копейках</code> | JavaDoc описывает назначение входного параметра. |
| [L159](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L159) | <code>     * @param amountCents итоговая стоимость в копейках</code> | JavaDoc описывает назначение входного параметра. |
| [L160](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L160) | <code>     * @param status состояние оплаты</code> | JavaDoc описывает назначение входного параметра. |
| [L161](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L161) | <code>     * @param providerReference ссылка внешнего или локального провайдера</code> | JavaDoc описывает назначение входного параметра. |
| [L162](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L162) | <code>     * @param paidAt время успешной оплаты или {@code null}</code> | JavaDoc описывает назначение входного параметра. |
| [L163](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L163) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L164](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L164) | <code>    public record InvoiceView(String id, String requestId, String customerId,</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L165](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L165) | <code>            long laborCents, long partsCents, long amountCents,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L166](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L166) | <code>            InvoiceStatus status, String providerReference, OffsetDateTime paidAt) {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L167](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L167) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L169](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L169) | <code>/** Состояния жизненного цикла счёта. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L170](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L170) | <code>enum InvoiceStatus { PENDING, PAID }</code> | Перечисляет допустимые состояния или роли, используемые в бизнес-логике. |
| [L172](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L172) | <code>/** Сохранённый счёт с версией для обнаружения конкурентной записи. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L173](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L173) | <code>@Entity @Table(name = &quot;invoices&quot;)</code> | Отображает Java-класс на таблицу базы данных через JPA. |
| [L174](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L174) | <code>class Invoice {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L175](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L175) | <code>    @Id String id;</code> | Обозначает первичный ключ сущности. |
| [L176](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L176) | <code>    String requestId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L177](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L177) | <code>    String customerId;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L178](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L178) | <code>    long laborCents;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L179](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L179) | <code>    long partsCents;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L180](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L180) | <code>    long amountCents;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L181](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L181) | <code>    @Enumerated(EnumType.STRING) InvoiceStatus status;</code> | Сохраняет enum в текстовом представлении, а не числом. |
| [L182](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L182) | <code>    String providerReference;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L183](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L183) | <code>    OffsetDateTime paidAt;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L184](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L184) | <code>    @Version long version;</code> | Включает контроль версии при конкурентном обновлении JPA-сущности. |
| [L185](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L185) | <code>    protected Invoice() {}</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L186](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L186) | <code>    Invoice(String id, String requestId, String customerId,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L187](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L187) | <code>            long laborCents, long partsCents, long amountCents) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L188](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L188) | <code>        this.id = id; this.requestId = requestId; this.customerId = customerId;</code> | Сохраняет полученную зависимость или значение в поле `id` объекта. |
| [L189](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L189) | <code>        this.laborCents = laborCents; this.partsCents = partsCents;</code> | Сохраняет полученную зависимость или значение в поле `laborCents` объекта. |
| [L190](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L190) | <code>        this.amountCents = amountCents; this.status = InvoiceStatus.PENDING;</code> | Сохраняет полученную зависимость или значение в поле `amountCents` объекта. |
| [L191](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L191) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L192](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L192) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L194](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L194) | <code>/** Запросы счетов, включая чтение с блокировкой перед оплатой. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L195](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L195) | <code>interface InvoiceRepository extends JpaRepository&lt;Invoice, String&gt; {</code> | Объявляет интерфейс хранилища; Spring Data создаёт его реализацию. |
| [L196](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L196) | <code>    List&lt;Invoice&gt; findAllByOrderByRequestIdAsc();</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L197](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L197) | <code>    boolean existsByRequestId(String requestId);</code> | Обращается к методу поиска Spring Data с указанными фильтрами. |
| [L198](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L198) | <code>    /** Загружает счёт с блокировкой строки до завершения транзакции. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L199](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L199) | <code>    @Lock(LockModeType.PESSIMISTIC_WRITE)</code> | Запрашивает блокировку строки на время транзакции. |
| [L200](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L200) | <code>    @Query(&quot;select i from Invoice i where i.id = :id&quot;)</code> | Задаёт явный JPQL-запрос для метода репозитория. |
| [L201](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L201) | <code>    java.util.Optional&lt;Invoice&gt; findLocked(String id);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L202](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L202) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L204](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L204) | <code>/** Контракт списания денег с идемпотентным ключом счёта. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L205](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L205) | <code>interface PaymentProvider { String charge(String idempotencyKey, long amountCents); }</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L207](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L207) | <code>/**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L208](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L208) | <code> * Выбирает локальный тестовый режим либо отправку во внешний HTTP API.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L209](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L209) | <code> * Адрес и ключ провайдера задаются конфигурацией сервиса.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L210](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L210) | <code> */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L211](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L211) | <code>@Component</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L212](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L212) | <code>class ConfiguredPaymentProvider implements PaymentProvider {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L213](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L213) | <code>    private final String url;</code> | Объявляет внутреннее поле `url`; его тип и начальное значение указаны слева и справа. |
| [L214](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L214) | <code>    private final String key;</code> | Объявляет внутреннее поле `key`; его тип и начальное значение указаны слева и справа. |
| [L215](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L215) | <code>    private final RestClient client;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L216](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L216) | <code>    /** Настраивает провайдера и сетевые таймауты. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L217](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L217) | <code>    ConfiguredPaymentProvider(@Value(&quot;${techfix.provider-url:}&quot;) String url,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L218](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L218) | <code>            @Value(&quot;${techfix.provider-key:}&quot;) String key) {</code> | Подставляет значение из конфигурации Spring. |
| [L219](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L219) | <code>        this.url = url; this.key = key;</code> | Сохраняет полученную зависимость или значение в поле `url` объекта. |
| [L220](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L220) | <code>        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L221](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L221) | <code>        factory.setConnectTimeout(3000); factory.setReadTimeout(5000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L222](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L222) | <code>        client = RestClient.builder().requestFactory(factory).build();</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L223](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L223) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L224](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L224) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L225](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L225) | <code>     * Отправляет сумму в копейках с ключом идемпотентности.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L226](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L226) | <code>     * Пустой URL включает локальный режим без реального списания.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L227](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L227) | <code>     * @param idempotencyKey идентификатор счёта</code> | JavaDoc описывает назначение входного параметра. |
| [L228](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L228) | <code>     * @param amountCents сумма в копейках</code> | JavaDoc описывает назначение входного параметра. |
| [L229](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L229) | <code>     * @return ссылка провайдера на успешную операцию</code> | JavaDoc описывает возвращаемое значение. |
| [L230](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L230) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L231](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L231) | <code>    public String charge(String idempotencyKey, long amountCents) {</code> | Объявляет метод `charge`; аргументы и возвращаемый тип заданы в сигнатуре. |
| [L232](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L232) | <code>        if (url.isBlank()) return &quot;local-&quot; + idempotencyKey;</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L233](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L233) | <code>        if (key.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L234](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L234) | <code>                &quot;Payment provider key is missing&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L235](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L235) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L236](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L236) | <code>            ProviderResult result = client.post().uri(url).header(&quot;X-Api-Key&quot;, key)</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L237](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L237) | <code>                    .header(&quot;Idempotency-Key&quot;, idempotencyKey)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L238](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L238) | <code>                    .body(new Charge(amountCents, &quot;RUB&quot;)).retrieve().body(ProviderResult.class);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L239](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L239) | <code>            if (result == null &#124;&#124; !&quot;PAID&quot;.equals(result.status()) &#124;&#124; result.reference() == null)</code> | Проверяет условие перед выполнением следующего действия или возвратом ошибки. |
| [L240](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L240) | <code>                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, &quot;Provider did not confirm payment&quot;);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L241](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L241) | <code>            return result.reference();</code> | Возвращает результат указанного выражения из текущего метода. |
| [L242](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L242) | <code>        } catch (RestClientException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L243](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L243) | <code>            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, &quot;Payment provider failed&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L244](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L244) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L245](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L245) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L246](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L246) | <code>    /** Тело запроса внешнего провайдера. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L247](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L247) | <code>    private record Charge(long amountCents, String currency) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L248](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L248) | <code>    /** Подтверждение операции внешним провайдером. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L249](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L249) | <code>    private record ProviderResult(String status, String reference) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L250](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L250) | <code>}</code> | Закрывает предыдущий блок кода. |
| [L252](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L252) | <code>/** Проверяет заявку через HTTP перед выставлением счёта. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L253](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L253) | <code>@Component</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L254](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L254) | <code>class RequestLookup {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L255](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L255) | <code>    private final RestClient client;</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L256](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L256) | <code>    private final TokenCodec tokens;</code> | Объявляет внутреннее поле `tokens`; его тип и начальное значение указаны слева и справа. |
| [L257](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L257) | <code>    /** Настраивает адрес сервиса заявок и подпись служебного токена. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L258](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L258) | <code>    RequestLookup(@Value(&quot;${techfix.request-url}&quot;) String url,</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L259](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L259) | <code>            @Value(&quot;${techfix.token-secret}&quot;) String secret) {</code> | Подставляет значение из конфигурации Spring. |
| [L260](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L260) | <code>        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();</code> | Создаёт объект и присваивает его переменной или полю. |
| [L261](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L261) | <code>        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L262](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L262) | <code>        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L263](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L263) | <code>        tokens = new TokenCodec(secret);</code> | Обновляет `tokens` результатом выражения справа. |
| [L264](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L264) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L265](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L265) | <code>    /**</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L266](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L266) | <code>     * Загружает клиента и статус заявки.</code> | Пояснение поведения или ограничения следующего элемента в JavaDoc. |
| [L267](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L267) | <code>     * @param id идентификатор заявки</code> | JavaDoc описывает назначение входного параметра. |
| [L268](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L268) | <code>     * @return минимальные данные для проверки счёта</code> | JavaDoc описывает возвращаемое значение. |
| [L269](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L269) | <code>     */</code> | Конец блока JavaDoc; далее идёт описанный элемент программы. |
| [L270](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L270) | <code>    RequestRef get(String id) {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L271](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L271) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L272](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L272) | <code>            RequestRef result = client.get().uri(&quot;/api/v1/requests/{id}&quot;, id)</code> | Настраивает или выполняет HTTP-вызов соседнего сервиса. |
| [L273](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L273) | <code>                    .headers(headers -&gt; headers.setBearerAuth(tokens.issue(</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L274](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L274) | <code>                            &quot;payment-service&quot;, TokenCodec.Role.SERVICE, 60)))</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L275](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L275) | <code>                    .retrieve().body(RequestRef.class);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L276](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L276) | <code>            if (result == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L277](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L277) | <code>            return result;</code> | Возвращает результат указанного выражения из текущего метода. |
| [L278](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L278) | <code>        } catch (RestClientException error) {</code> | Обрабатывает исключение, возникшее в предыдущем блоке try. |
| [L279](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L279) | <code>            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, &quot;Request lookup failed&quot;, error);</code> | Прерывает текущую операцию указанной ошибкой или HTTP-статусом. |
| [L280](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L280) | <code>        }</code> | Закрывает предыдущий блок кода. |
| [L281](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L281) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L282](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L282) | <code>    /** Поля заявки, необходимые для проверки владельца и завершения. */</code> | Начало JavaDoc для следующего класса, метода или типа данных. |
| [L283](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L283) | <code>    record RequestRef(String id, String customerId, String status) {}</code> | Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами. |
| [L284](payment-service/src/main/java/ru/techfix/payment/PaymentController.java#L284) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>payment-service/src/main/resources/application.yml</code> — 25 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](payment-service/src/main/resources/application.yml#L1) | <code>server:</code> | Открывает вложенную группу настройки «server». |
| [L2](payment-service/src/main/resources/application.yml#L2) | <code>  port: ${PORT:8086}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L3](payment-service/src/main/resources/application.yml#L3) | <code>spring:</code> | Открывает вложенную группу настройки «spring». |
| [L4](payment-service/src/main/resources/application.yml#L4) | <code>  application:</code> | Открывает вложенную группу настройки «application». |
| [L5](payment-service/src/main/resources/application.yml#L5) | <code>    name: payment-service</code> | Задаёт значение параметра «name» для контейнера или Spring. |
| [L6](payment-service/src/main/resources/application.yml#L6) | <code>  datasource:</code> | Открывает вложенную группу настройки «datasource». |
| [L7](payment-service/src/main/resources/application.yml#L7) | <code>    url: ${DB_URL:jdbc:h2:file:./data/payment;DB_CLOSE_ON_EXIT=FALSE}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L8](payment-service/src/main/resources/application.yml#L8) | <code>    username: ${DB_USER:sa}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L9](payment-service/src/main/resources/application.yml#L9) | <code>    password: ${DB_PASSWORD:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L10](payment-service/src/main/resources/application.yml#L10) | <code>  jpa:</code> | Открывает вложенную группу настройки «jpa». |
| [L11](payment-service/src/main/resources/application.yml#L11) | <code>    hibernate:</code> | Открывает вложенную группу настройки «hibernate». |
| [L12](payment-service/src/main/resources/application.yml#L12) | <code>      ddl-auto: validate</code> | Задаёт значение параметра «ddl-auto» для контейнера или Spring. |
| [L13](payment-service/src/main/resources/application.yml#L13) | <code>    open-in-view: false</code> | Задаёт значение параметра «open-in-view» для контейнера или Spring. |
| [L14](payment-service/src/main/resources/application.yml#L14) | <code>  flyway:</code> | Открывает вложенную группу настройки «flyway». |
| [L15](payment-service/src/main/resources/application.yml#L15) | <code>    enabled: true</code> | Задаёт значение параметра «enabled» для контейнера или Spring. |
| [L16](payment-service/src/main/resources/application.yml#L16) | <code>techfix:</code> | Открывает вложенную группу настройки «techfix». |
| [L17](payment-service/src/main/resources/application.yml#L17) | <code>  token-secret: ${TECHFIX_TOKEN_SECRET:local-development-secret-change-before-deployment}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L18](payment-service/src/main/resources/application.yml#L18) | <code>  request-url: ${REQUEST_SERVICE_URL:http://localhost:8083}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L19](payment-service/src/main/resources/application.yml#L19) | <code>  provider-url: ${PAYMENT_PROVIDER_URL:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L20](payment-service/src/main/resources/application.yml#L20) | <code>  provider-key: ${PAYMENT_PROVIDER_KEY:}</code> | Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант. |
| [L21](payment-service/src/main/resources/application.yml#L21) | <code>management:</code> | Открывает вложенную группу настройки «management». |
| [L22](payment-service/src/main/resources/application.yml#L22) | <code>  endpoints:</code> | Открывает вложенную группу настройки «endpoints». |
| [L23](payment-service/src/main/resources/application.yml#L23) | <code>    web:</code> | Открывает вложенную группу настройки «web». |
| [L24](payment-service/src/main/resources/application.yml#L24) | <code>      exposure:</code> | Открывает вложенную группу настройки «exposure». |
| [L25](payment-service/src/main/resources/application.yml#L25) | <code>        include: health,info,metrics</code> | Задаёт значение параметра «include» для контейнера или Spring. |

</details>

<details><summary><code>payment-service/src/main/resources/db/migration/V1__init.sql</code> — 12 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](payment-service/src/main/resources/db/migration/V1__init.sql#L1) | <code>CREATE TABLE invoices (</code> | Создаёт таблицу в базе данного сервиса. |
| [L2](payment-service/src/main/resources/db/migration/V1__init.sql#L2) | <code>  id VARCHAR(64) PRIMARY KEY,</code> | Задаёт первичный ключ записи. |
| [L3](payment-service/src/main/resources/db/migration/V1__init.sql#L3) | <code>  request_id VARCHAR(64) NOT NULL UNIQUE,</code> | Запрещает дублирование указанного значения или набора полей. |
| [L4](payment-service/src/main/resources/db/migration/V1__init.sql#L4) | <code>  customer_id VARCHAR(64) NOT NULL,</code> | Объявляет столбец `customer_id`; SQL-тип и ограничение NULL записаны рядом. |
| [L5](payment-service/src/main/resources/db/migration/V1__init.sql#L5) | <code>  labor_cents BIGINT NOT NULL,</code> | Объявляет столбец `labor_cents`; SQL-тип и ограничение NULL записаны рядом. |
| [L6](payment-service/src/main/resources/db/migration/V1__init.sql#L6) | <code>  parts_cents BIGINT NOT NULL,</code> | Объявляет столбец `parts_cents`; SQL-тип и ограничение NULL записаны рядом. |
| [L7](payment-service/src/main/resources/db/migration/V1__init.sql#L7) | <code>  amount_cents BIGINT NOT NULL,</code> | Объявляет столбец `amount_cents`; SQL-тип и ограничение NULL записаны рядом. |
| [L8](payment-service/src/main/resources/db/migration/V1__init.sql#L8) | <code>  status VARCHAR(32) NOT NULL,</code> | Объявляет столбец `status`; SQL-тип и ограничение NULL записаны рядом. |
| [L9](payment-service/src/main/resources/db/migration/V1__init.sql#L9) | <code>  provider_reference VARCHAR(255),</code> | Объявляет столбец `provider_reference`; SQL-тип и ограничение NULL записаны рядом. |
| [L10](payment-service/src/main/resources/db/migration/V1__init.sql#L10) | <code>  paid_at TIMESTAMP WITH TIME ZONE,</code> | Объявляет столбец `paid_at`; SQL-тип и ограничение NULL записаны рядом. |
| [L11](payment-service/src/main/resources/db/migration/V1__init.sql#L11) | <code>  version BIGINT NOT NULL</code> | Объявляет столбец `version`; SQL-тип и ограничение NULL записаны рядом. |
| [L12](payment-service/src/main/resources/db/migration/V1__init.sql#L12) | <code>);</code> | Завершает объявление таблицы и её ограничений. |

</details>

<details><summary><code>payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java</code> — 37 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L1) | <code>package ru.techfix.payment;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L3) | <code>import com.sun.net.httpserver.HttpServer;</code> | Подключает `HttpServer` для вызова или проверки ниже. |
| [L4](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L4) | <code>import java.net.InetSocketAddress;</code> | Подключает `InetSocketAddress` для вызова или проверки ниже. |
| [L5](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L5) | <code>import java.nio.charset.StandardCharsets;</code> | Подключает `StandardCharsets` для вызова или проверки ниже. |
| [L6](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L6) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L7](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L7) | <code>import org.springframework.web.server.ResponseStatusException;</code> | Подключает `ResponseStatusException` для обработки HTTP-запросов и ответов. |
| [L8](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L8) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L10](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L10) | <code>class ConfiguredPaymentProviderTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L11](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L11) | <code>    @Test void localModeDoesNotCallExternalProvider() {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L12](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L12) | <code>        assertEquals(&quot;local-invoice-1&quot;, new ConfiguredPaymentProvider(&quot;&quot;, &quot;&quot;)</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L13](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L13) | <code>                .charge(&quot;invoice-1&quot;, 420000));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L14](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L14) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L16](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L16) | <code>    @Test void sendsIdempotentChargeAndRequiresConfirmedResponse() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L17](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L17) | <code>        HttpServer server = HttpServer.create(new InetSocketAddress(&quot;localhost&quot;, 0), 0);</code> | Присваивает вычисленное значение переменной или полю. |
| [L18](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L18) | <code>        server.createContext(&quot;/charge&quot;, exchange -&gt; {</code> | Начинает блок метода, условия, цикла или настройки. |
| [L19](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L19) | <code>            assertEquals(&quot;invoice-1&quot;, exchange.getRequestHeaders().getFirst(&quot;Idempotency-Key&quot;));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L20](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L20) | <code>            assertEquals(&quot;key-1&quot;, exchange.getRequestHeaders().getFirst(&quot;X-Api-Key&quot;));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L21](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L21) | <code>            assertTrue(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L22](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L22) | <code>                    .contains(&quot;\&quot;amountCents\&quot;:420000&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L23](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L23) | <code>            byte[] body = &quot;{\&quot;status\&quot;:\&quot;PAID\&quot;,\&quot;reference\&quot;:\&quot;external-1\&quot;}&quot;</code> | Присваивает вычисленное значение переменной или полю. |
| [L24](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L24) | <code>                    .getBytes(StandardCharsets.UTF_8);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L25](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L25) | <code>            exchange.getResponseHeaders().set(&quot;Content-Type&quot;, &quot;application/json&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L26](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L26) | <code>            exchange.sendResponseHeaders(200, body.length);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L27](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L27) | <code>            exchange.getResponseBody().write(body);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L28](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L28) | <code>            exchange.close();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L29](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L29) | <code>        });</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L30](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L30) | <code>        server.start();</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L31](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L31) | <code>        try {</code> | Начинает блок операции, ошибки которой обрабатываются ниже. |
| [L32](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L32) | <code>            ConfiguredPaymentProvider provider = new ConfiguredPaymentProvider(</code> | Создаёт объект и присваивает его переменной или полю. |
| [L33](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L33) | <code>                    &quot;http://localhost:&quot; + server.getAddress().getPort() + &quot;/charge&quot;, &quot;key-1&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L34](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L34) | <code>            assertEquals(&quot;external-1&quot;, provider.charge(&quot;invoice-1&quot;, 420000));</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L35](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L35) | <code>        } finally { server.stop(0); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L36](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L36) | <code>        assertThrows(ResponseStatusException.class, () -&gt;</code> | JUnit проверяет, что указанная операция отклоняется ожидаемым исключением. |
| [L37](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L37) | <code>                new ConfiguredPaymentProvider(&quot;http://localhost:1&quot;, &quot;&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L38](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L38) | <code>                        .charge(&quot;invoice-1&quot;, 420000));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L39](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L39) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L40](payment-service/src/test/java/ru/techfix/payment/ConfiguredPaymentProviderTest.java#L40) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>

<details><summary><code>payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java</code> — 64 непустых строк</summary>

| Строка | Исходный текст | Пояснение |
| ---: | --- | --- |
| [L1](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L1) | <code>package ru.techfix.payment;</code> | Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring. |
| [L3](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L3) | <code>import java.net.URI;</code> | Подключает `URI` для вызова или проверки ниже. |
| [L4](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L4) | <code>import java.net.http.HttpClient;</code> | Подключает `HttpClient` для вызова или проверки ниже. |
| [L5](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L5) | <code>import java.net.http.HttpRequest;</code> | Подключает `HttpRequest` для вызова или проверки ниже. |
| [L6](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L6) | <code>import java.net.http.HttpResponse;</code> | Подключает `HttpResponse` для вызова или проверки ниже. |
| [L7](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L7) | <code>import java.util.regex.Matcher;</code> | Подключает `Matcher` для коллекций и служебных Java-типов. |
| [L8](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L8) | <code>import java.util.regex.Pattern;</code> | Подключает `Pattern` для коллекций и служебных Java-типов. |
| [L9](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L9) | <code>import org.junit.jupiter.api.Test;</code> | Подключает `Test` для вызова или проверки ниже. |
| [L10](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L10) | <code>import org.springframework.beans.factory.annotation.Autowired;</code> | Подключает `Autowired` для вызова или проверки ниже. |
| [L11](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L11) | <code>import org.springframework.boot.test.context.SpringBootTest;</code> | Подключает `SpringBootTest` для запуска и настройки Spring Boot. |
| [L12](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L12) | <code>import org.springframework.core.env.Environment;</code> | Подключает `Environment` для вызова или проверки ниже. |
| [L13](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L13) | <code>import org.springframework.test.context.bean.override.mockito.MockitoBean;</code> | Подключает `MockitoBean` для вызова или проверки ниже. |
| [L14](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L14) | <code>import ru.techfix.security.TokenCodec;</code> | Подключает `TokenCodec` для общей проверки токенов и ролей. |
| [L15](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L15) | <code>import static org.junit.jupiter.api.Assertions.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L16](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L16) | <code>import static org.mockito.Mockito.*;</code> | Подключает `*` для вызова или проверки ниже. |
| [L18](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L18) | <code>@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,</code> | Поднимает Spring-контекст для интеграционной проверки сервиса. |
| [L19](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L19) | <code>        properties = &quot;spring.datasource.url=jdbc:h2:mem:payment-test;DB_CLOSE_DELAY=-1&quot;)</code> | Обновляет `properties` результатом выражения справа. |
| [L20](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L20) | <code>class PaymentApiTest {</code> | Начинает объявление типа; поля и методы ниже определяют его ответственность. |
| [L21](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L21) | <code>    @Autowired Environment environment;</code> | Внедряет тестируемый компонент из Spring-контекста. |
| [L22](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L22) | <code>    @MockitoBean RequestLookup requests;</code> | Подменяет зависимость Spring тестовым Mockito-объектом. |
| [L23](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L23) | <code>    @MockitoBean PaymentProvider provider;</code> | Подменяет зависимость Spring тестовым Mockito-объектом. |
| [L24](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L24) | <code>    private final HttpClient client = HttpClient.newHttpClient();</code> | Объявляет внутренний метод `newHttpClient` для использования внутри этого типа. |
| [L25](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L25) | <code>    private final TokenCodec tokens = new TokenCodec(&quot;local-development-secret-change-before-deployment&quot;);</code> | Объявляет внутренний метод `TokenCodec` для использования внутри этого типа. |
| [L27](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L27) | <code>    @Test void onlyStaffCanInvoiceAndOwnerCanPayOnce() throws Exception {</code> | JUnit запускает следующий метод как отдельный тестовый случай. |
| [L28](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L28) | <code>        when(requests.get(&quot;r1&quot;)).thenReturn(new RequestLookup.RequestRef(&quot;r1&quot;, &quot;demo&quot;, &quot;DONE&quot;));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L29](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L29) | <code>        String body = &quot;{\&quot;requestId\&quot;:\&quot;r1\&quot;,\&quot;customerId\&quot;:\&quot;demo\&quot;,&quot;</code> | Присваивает вычисленное значение переменной или полю. |
| [L30](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L30) | <code>                + &quot;\&quot;laborCents\&quot;:400000,\&quot;partsCents\&quot;:20000}&quot;;</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L31](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L31) | <code>        assertEquals(403, post(&quot;/api/v1/payments/invoices&quot;, body,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L32](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L32) | <code>                token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L33](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L33) | <code>        HttpResponse&lt;String&gt; created = post(&quot;/api/v1/payments/invoices&quot;, body,</code> | Присваивает вычисленное значение переменной или полю. |
| [L34](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L34) | <code>                token(&quot;staff&quot;, TokenCodec.Role.STAFF));</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L35](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L35) | <code>        assertEquals(200, created.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L36](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L36) | <code>        assertTrue(created.body().contains(&quot;\&quot;amountCents\&quot;:420000&quot;));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L37](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L37) | <code>        Matcher matcher = Pattern.compile(&quot;\\\&quot;id\\\&quot;:\\\&quot;([^\\\&quot;]+)&quot;).matcher(created.body());</code> | Присваивает вычисленное значение переменной или полю. |
| [L38](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L38) | <code>        assertTrue(matcher.find());</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L39](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L39) | <code>        String id = matcher.group(1);</code> | Присваивает вычисленное значение переменной или полю. |
| [L40](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L40) | <code>        assertEquals(403, get(&quot;/api/v1/payments/invoices&quot;, token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L41](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L41) | <code>        HttpResponse&lt;String&gt; all = get(&quot;/api/v1/payments/invoices&quot;, token(&quot;staff&quot;, TokenCodec.Role.STAFF));</code> | Присваивает вычисленное значение переменной или полю. |
| [L42](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L42) | <code>        assertEquals(200, all.statusCode());</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L43](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L43) | <code>        assertTrue(all.body().contains(id));</code> | JUnit проверяет логическое условие; неверный результат провалит тест. |
| [L44](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L44) | <code>        assertEquals(403, post(&quot;/api/v1/payments/invoices/&quot; + id + &quot;/pay&quot;, &quot;&quot;,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L45](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L45) | <code>                token(&quot;other&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L46](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L46) | <code>        when(provider.charge(id, 420000)).thenReturn(&quot;provider-1&quot;);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L47](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L47) | <code>        assertEquals(200, post(&quot;/api/v1/payments/invoices/&quot; + id + &quot;/pay&quot;, &quot;&quot;,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L48](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L48) | <code>                token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L49](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L49) | <code>        assertEquals(200, post(&quot;/api/v1/payments/invoices/&quot; + id + &quot;/pay&quot;, &quot;&quot;,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L50](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L50) | <code>                token(&quot;demo&quot;, TokenCodec.Role.CUSTOMER)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L51](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L51) | <code>        verify(provider, times(1)).charge(id, 420000);</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L52](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L52) | <code>        assertEquals(409, post(&quot;/api/v1/payments/invoices&quot;, body,</code> | JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест. |
| [L53](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L53) | <code>                token(&quot;staff&quot;, TokenCodec.Role.STAFF)).statusCode());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L54](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L54) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L56](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L56) | <code>    private HttpResponse&lt;String&gt; post(String path, String body, String token) throws Exception {</code> | Объявляет внутренний метод `post` для использования внутри этого типа. |
| [L57](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L57) | <code>        return client.send(HttpRequest.newBuilder(uri(path)).header(&quot;Authorization&quot;, &quot;Bearer &quot; + token)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L58](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L58) | <code>                .header(&quot;Content-Type&quot;, &quot;application/json&quot;)</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L59](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L59) | <code>                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L60](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L60) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L61](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L61) | <code>    private HttpResponse&lt;String&gt; get(String path, String token) throws Exception {</code> | Объявляет внутренний метод `get` для использования внутри этого типа. |
| [L62](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L62) | <code>        return client.send(HttpRequest.newBuilder(uri(path)).header(&quot;Authorization&quot;, &quot;Bearer &quot; + token)</code> | Возвращает результат указанного выражения из текущего метода. |
| [L63](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L63) | <code>                .GET().build(), HttpResponse.BodyHandlers.ofString());</code> | Выполняет вызов метода с аргументами, показанными в исходной строке. |
| [L64](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L64) | <code>    }</code> | Закрывает предыдущий блок кода. |
| [L65](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L65) | <code>    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 300); }</code> | Создаёт подписанный токен с указанной ролью и сроком действия. |
| [L66](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L66) | <code>    private URI uri(String path) { return URI.create(&quot;http://localhost:&quot;</code> | Объявляет внутренний метод `uri` для использования внутри этого типа. |
| [L67](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L67) | <code>            + environment.getProperty(&quot;local.server.port&quot;) + path); }</code> | Продолжает объявление или выражение соседних строк; читается вместе с ними. |
| [L68](payment-service/src/test/java/ru/techfix/payment/PaymentApiTest.java#L68) | <code>}</code> | Закрывает предыдущий блок кода. |

</details>
<!-- END GENERATED LINE ATLAS -->
