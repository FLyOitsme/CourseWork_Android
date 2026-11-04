# TechFix backend

Начальный backend для Android-приложения TechFix: три самостоятельных сервиса на Java 17 и Spring Boot 4.0.9. У каждого свой процесс, порт и H2-база в каталоге `data`. Демонстрационные данные повторяют основные справочники приложения.

| Сервис | Порт | Ответственность |
| --- | ---: | --- |
| `customer-service` | 8081 | Клиенты и принадлежащие им устройства |
| `catalog-service` | 8082 | Услуги и филиалы |
| `request-service` | 8083 | Запись на ремонт и статусы заявок |

## Запуск

Из каталога `backend` запустите в трёх отдельных терминалах:

```powershell
.\gradlew.bat :customer-service:bootRun
.\gradlew.bat :catalog-service:bootRun
.\gradlew.bat :request-service:bootRun
```

Требуется JDK 17–27. Backend имеет собственный Gradle Wrapper 9.8.2; Gradle Wrapper Android-проекта здесь не используется. Порт каждого сервиса меняется переменной `PORT`. Для сервиса заявок адреса соседних сервисов задаются `CUSTOMER_SERVICE_URL` и `CATALOG_SERVICE_URL`.

Проверка доступности: `http://localhost:8081/actuator/health`, аналогично для портов 8082 и 8083.

## API v1

| Метод | Путь | Результат |
| --- | --- | --- |
| GET | `:8081/api/v1/customers/demo` | Профиль демонстрационного клиента |
| POST | `:8081/api/v1/customers` | Создать клиента |
| GET | `:8081/api/v1/customers/demo/devices` | Устройства клиента |
| GET | `:8081/api/v1/customers/demo/devices/mac` | Одно устройство |
| POST | `:8081/api/v1/customers/{id}/devices` | Добавить устройство |
| GET | `:8082/api/v1/services` | Услуги |
| GET | `:8082/api/v1/services/{id}` | Одна услуга |
| GET | `:8082/api/v1/branches` | Филиалы |
| GET | `:8082/api/v1/branches/{id}` | Один филиал |
| POST | `:8083/api/v1/requests` | Создать заявку |
| GET | `:8083/api/v1/requests?customerId=demo` | Заявки клиента |
| GET | `:8083/api/v1/requests/active?customerId=demo` | Заявка в работе; `204`, если её нет |
| GET | `:8083/api/v1/requests/{id}` | Одна заявка |
| PATCH | `:8083/api/v1/requests/{id}/status` | Сменить статус |

Пример создания заявки (все три сервиса должны быть запущены):

```powershell
$body = @{
  customerId = 'demo'
  deviceId = 'mac'
  serviceId = 'battery'
  branchId = 'lenina'
  visitAt = (Get-Date).AddDays(2).ToString('yyyy-MM-ddTHH:mm:sszzz')
  note = 'Не держит заряд'
} | ConvertTo-Json
Invoke-RestMethod -Uri http://localhost:8083/api/v1/requests -Method Post -ContentType 'application/json' -Body $body
```

При создании заявки `request-service` проверяет клиента и устройство через `customer-service`, услугу и филиал через `catalog-service`, затем сохраняет названия как снимок. Допустимые переходы статусов: `CONFIRMED → IN_PROGRESS → DONE` и `CONFIRMED → CANCELLED`. Например, тело запроса смены статуса: `{"status":"IN_PROGRESS"}`.

## Границы текущего этапа

Это локальный прототип API. H2 сохраняет данные между запусками, но схема пока обновляется через Hibernate (`ddl-auto: update`). Android-приложение в debug-сборке использует `ApiTechFixRepository` и демонстрационного клиента `demo`. Эндпоинты пока открыты, поэтому backend нужно запускать только в доверенной среде разработки.

Для Android Emulator адрес хоста `http://10.0.2.2` задан по умолчанию. Все три сервиса должны быть запущены на портах 8081–8083. Для физического устройства, находящегося в той же сети, укажите адрес компьютера без порта: `-PtechfixApiHost=http://192.168.1.100`. HTTP разрешён только в debug-манифесте; для release нужен HTTPS API. При локальных JVM-тестах репозиторий подменяется на `FakeTechFixRepository`.

Даты на ближайшую неделю и варианты времени пока формируются клиентом; сервер принимает указанное будущее время, но не резервирует свободный интервал. Проверка занятости оставлена в `schedule-service` из [TODO.md](TODO.md).
