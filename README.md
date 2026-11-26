# TechFix — нативное Android-приложение на Java

TechFix показывает заказы сервисной мастерской, каталог услуг, профиль клиента и форму записи на ремонт. Клиентская часть написана на Java с AndroidX и Material 3. В каталоге `backend` находятся восемь сервисов Spring Boot и общий модуль безопасности; подробная карта их исходников и архитектуры приведена в [`backend/README.md`](backend/README.md).

Этот README рассчитан на разработчика, который уже знает Java. Он объясняет прежде всего Android-часть: кто создаёт экраны, как они получают данные, почему интерфейс обновляется в главном потоке и как добавить новую функцию.

## Содержание

1. [Что умеет приложение](#что-умеет-приложение)
2. [Быстрый запуск](#быстрый-запуск)
3. [Структура проекта](#структура-проекта)
4. [Как запускается и рисуется Android-приложение](#как-запускается-и-рисуется-android-приложение)
5. [Навигация и экраны](#навигация-и-экраны)
6. [Данные и локальный backend](#данные-и-локальный-backend)
7. [Запись на ремонт: полный путь события](#запись-на-ремонт-полный-путь-события)
8. [Асинхронность и жизненный цикл](#асинхронность-и-жизненный-цикл)
9. [Как развивать проект](#как-развивать-проект)
10. [Сборка, тесты и ограничения](#сборка-тесты-и-ограничения)

## Что умеет приложение

| Экран | Возможности | Основной класс |
| --- | --- | --- |
| Главная | Приветствие, текущий ремонт, другие заказы, переход к записи и подробностям ремонта | [`HomeFragment`](app/src/main/java/ru/techfix/mobile/ui/home/HomeFragment.java) |
| Заказы | Список заказов и состояния загрузки, пустого списка или ошибки | [`RequestsFragment`](app/src/main/java/ru/techfix/mobile/ui/requests/RequestsFragment.java) |
| Подробности заказа | Устройство, статус, мастер, стоимость, прогресс и история, отображаемая на экране | [`OrderDetailsFragment`](app/src/main/java/ru/techfix/mobile/ui/requests/OrderDetailsFragment.java) |
| Услуги | Поиск по названию и переход к записи на диагностику | [`ServicesFragment`](app/src/main/java/ru/techfix/mobile/ui/services/ServicesFragment.java) |
| Запись | Выбор устройства и услуги, филиала, даты и времени, комментарий, проверка полей и отправка | [`BookingFragment`](app/src/main/java/ru/techfix/mobile/ui/booking/BookingFragment.java) |
| Профиль | Статистика, устройства, контакты мастерской, звонок и открытие адреса | [`ProfileFragment`](app/src/main/java/ru/techfix/mobile/ui/profile/ProfileFragment.java) |

После успешной отправки формы открывается [`BookingSuccessFragment`](app/src/main/java/ru/techfix/mobile/ui/booking/BookingSuccessFragment.java) с данными визита.

## Быстрый запуск

### Что потребуется

- JDK 17 или 21 для Android-сборки (текущая сборка проверена с JDK 21). Backend поддерживает JDK 17–27.
- Android SDK с платформой API 35 и Android Studio либо установленный Android SDK с настроенным `local.properties`/`ANDROID_HOME`.
- Эмулятор Android или устройство с Android 7.0 (API 24) и выше.
- Docker с Compose для запуска всего backend; нужны свободные порты 8079 и 8080–8086.

У Android-приложения и backend **разные Gradle Wrapper**. Команды для приложения выполняются из корня проекта, команды сервисов — из `backend`.

### 1. Запустите backend

Из корня проекта запустите все сервисы и PostgreSQL:

```powershell
cd backend
docker compose up --build -d
docker compose ps
Invoke-RestMethod http://localhost:8079/actuator/health
```

Для этой рабочей копии `backend/.env` уже создан. На другой машине скопируйте `backend/.env.example` в `backend/.env` и задайте секреты перед запуском. Сервисам нужны авторизация, справочники, расписание и хранение заявок, поэтому для обычного запуска приложения поднимайте весь Compose. Отдельный запуск через `backend/gradlew.bat :имя-сервиса:bootRun` описан в [`backend/README.md`](backend/README.md).

### 2. Соберите и запустите Android-приложение

Вернитесь в корень проекта и выполните:

```powershell
.\gradlew.bat :app:assembleDebug
```

APK появится по пути `app/build/outputs/apk/debug/app-debug.apk`. Его можно запустить из Android Studio или установить через `adb`:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n ru.techfix.mobile/.MainActivity
```

По умолчанию адрес хост-компьютера в debug-сборке — `http://10.0.2.2`. Это специальный адрес **для Android Emulator**, а не адрес самого эмулятора. На физическом устройстве укажите IP компьютера в той же сети при сборке, без номера порта:

```powershell
.\gradlew.bat :app:assembleDebug -PtechfixApiHost=http://192.168.1.100
```

Замените пример IP на адрес своего компьютера. Приложение само добавляет порты нужных сервисов. Если сервисы недоступны, экран покажет сообщение о загрузке или ошибке; автоматического перехода на демонстрационные данные в обычном запуске нет.

## Структура проекта

```text
app/src/main/
├── AndroidManifest.xml             разрешения, Application, стартовая Activity
├── java/ru/techfix/mobile/
│   ├── MainActivity.java            окно и нижняя навигация
│   ├── TechFixApplication.java      создание репозитория API
│   ├── data/                        модели и источники данных
│   ├── di/AppContainer.java         общий доступ к репозиторию
│   ├── ui/                           фрагменты и элементы экранов
│   └── vm/                           состояние и логика формы записи
└── res/
    ├── layout/                     разметка экрана и отдельных компонентов
    ├── navigation/nav_graph.xml     граф переходов
    ├── menu/bottom_nav_menu.xml     пункты нижней панели
    ├── values/strings.xml          надписи интерфейса
    └── values/themes.xml           тема Material 3

app/src/test/java/                  JUnit- и Robolectric-тесты
backend/                            восемь Spring Boot-сервисов, общий модуль, Docker и миграции
```

Основные настройки Android находятся в [`app/build.gradle`](app/build.gradle): `minSdk 24`, `compileSdk 35`, Java 17 для исходников, ViewBinding и поддержка современных Java API через desugaring. JDK, которым запускается Gradle, может отличаться от языка исходников; текущая сборка проверялась с JDK 21.

## Как запускается и рисуется Android-приложение

### Вход в приложение

В Android нет метода `public static void main()` у приложения. Система читает [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml), создаёт [`TechFixApplication`](app/src/main/java/ru/techfix/mobile/TechFixApplication.java), затем запускает [`MainActivity`](app/src/main/java/ru/techfix/mobile/MainActivity.java).

`TechFixApplication.onCreate()` устанавливает `ApiTechFixRepository` для демонстрационного клиента `demo`. `MainActivity.onCreate()` загружает [`activity_main.xml`](app/src/main/res/layout/activity_main.xml), находит `NavHostFragment` и связывает его с нижней панелью через `NavigationUI.setupWithNavController(...)`. Тема [`Theme.TechFix`](app/src/main/res/values/themes.xml) наследует стандартный Material 3 и следует системному светлому или тёмному режиму.

### Activity, Fragment и View

`Activity` — окно приложения. Здесь одна основная Activity, а содержимое меняется фрагментами. У каждого `Fragment` есть собственный жизненный цикл:

1. `onCreateView()` создаёт корневой `View` из XML через ViewBinding.
2. `onViewCreated()` заполняет экран данными и подключает обработчики кнопок, поиска и списков.
3. `onDestroyView()` обнуляет ссылку на binding, когда представление уничтожено. Сам объект фрагмента при этом может ещё существовать.

Например, имя `FragmentBookingBinding` генерируется из `fragment_booking.xml`. Поле `binding.next` указывает на кнопку с `android:id="@+id/next"`. `R.string.booking_next` — идентификатор текста из `strings.xml`, а `R.layout.view_booking_time` — идентификатор XML-компонента. **XML описывает внешний вид и ресурсы; Java задаёт поведение и данные.** Часть экранов собирает нативные `View` в Java и добавляет в них отдельные XML-компоненты.

### Навигация

[`nav_graph.xml`](app/src/main/res/navigation/nav_graph.xml) содержит идентификаторы фрагментов и аргументы переходов. Идентификаторы пяти пунктов [`bottom_nav_menu.xml`](app/src/main/res/menu/bottom_nav_menu.xml) совпадают с идентификаторами верхнеуровневых экранов. Поэтому `NavigationUI` может переключать их без отдельного обработчика для каждого пункта.

Переход из карточки заказа выглядит так: [`OrderViews.openDetails(...)`](app/src/main/java/ru/techfix/mobile/ui/requests/OrderViews.java) кладёт `orderId` в `Bundle` и вызывает `NavController.navigate(...)`. Экран подробностей читает этот аргумент и запрашивает соответствующий заказ.

## Данные и локальный backend

[`TechFixRepository`](app/src/main/java/ru/techfix/mobile/data/TechFixRepository.java) — Java-интерфейс операций над клиентом, устройствами, услугами, филиалами и заявками. Экрану не нужно знать детали HTTP-запроса: он вызывает метод интерфейса и получает `CompletableFuture`.

```mermaid
flowchart LR
    Activity[MainActivity] --> Nav[NavHostFragment]
    Nav --> Screens[Фрагменты экранов]
    Screens -->|главная, услуги, заказы, профиль| Repo[TechFixRepository]
    Screens -->|форма записи| VM[BookingViewModel]
    VM --> Repo
    Repo --> Impl[ApiTechFixRepository]
    Impl --> Auth[Авторизация :8080]
    Impl --> Customer[Клиенты :8081]
    Impl --> Catalog[Услуги :8082]
    Impl --> Requests[Заявки :8083]
```

| Класс | Назначение |
| --- | --- |
| [`ApiTechFixRepository`](app/src/main/java/ru/techfix/mobile/data/ApiTechFixRepository.java) | Отправляет HTTP-запросы, разбирает JSON, преобразует ответы в модели приложения. Используется при обычном запуске. |
| [`FakeTechFixRepository`](app/src/main/java/ru/techfix/mobile/data/FakeTechFixRepository.java) | Возвращает демонстрационные данные без сети. Используется в локальных тестах. |
| [`AppContainer`](app/src/main/java/ru/techfix/mobile/di/AppContainer.java) | Хранит текущую реализацию репозитория и позволяет заменить её, например в тесте. |
| [`Models`](app/src/main/java/ru/techfix/mobile/data/Models.java), [`RepairOrder`](app/src/main/java/ru/techfix/mobile/data/RepairOrder.java) | Типы данных, которые получает интерфейс. |

`ApiTechFixRepository` обращается к четырём процессам напрямую; остальные сервисы участвуют в обработке запросов на сервере:

| Сервис | Порт | Что отдаёт приложению |
| --- | ---: | --- |
| `auth-service` | 8080 | Токен демонстрационного клиента |
| `customer-service` | 8081 | Клиента и устройства |
| `catalog-service` | 8082 | Услуги и филиалы |
| `request-service` | 8083 | Заявки, подробности заказа и результат создания записи |

Вызовы выполняются через `ExecutorService` и `CompletableFuture`; `HttpURLConnection` отправляет запрос с Bearer-токеном, а `JSONObject`/`JSONArray` разбирают ответ. При создании записи репозиторий сопоставляет выбранные в форме названия устройства, услуги и филиала с идентификаторами API. Backend проверяет их через соседние сервисы, резервирует время и сохраняет заявку в своей базе PostgreSQL при запуске через Compose.

**В проекте используются два способа работы экрана с данными.** Форма записи обращается к репозиторию через `BookingViewModel`. Главная, услуги, профиль и список заказов вызывают репозиторий из фрагментов и обновляют интерфейс после ответа. [`HomeViewModel`](app/src/main/java/ru/techfix/mobile/vm/HomeViewModel.java) существует в проекте, но текущий `HomeFragment` его не использует. Это важно учитывать, если вы меняете загрузку главной страницы.

## Запись на ремонт: полный путь события

Форма — пример разделения отображения и состояния:

1. [`BookingFragment`](app/src/main/java/ru/techfix/mobile/ui/booking/BookingFragment.java) получает `BookingViewModel` через `ViewModelProvider`. Аргументы `deviceId` и `serviceId` могут заранее выбрать поля.
2. ViewModel загружает устройства, услуги и филиалы. Пока удалённые справочники не готовы, подтверждение недоступно.
3. Пользователь выбирает значение в `Spinner` или вводит комментарий. `SimpleSelect` и `SimpleTextWatcher` передают событие в методы `selectDevice()`, `selectService()`, `setBranch()` и другие.
4. [`BookingState`](app/src/main/java/ru/techfix/mobile/vm/BookingState.java) содержит текущий шаг и значения полей. Его методы `withDeviceId()`, `withStep()` и подобные создают **новый** объект состояния, сохраняя остальные поля.
5. ViewModel публикует новое состояние через `LiveData`. Фрагмент наблюдает его с `getViewLifecycleOwner()` и вызывает `render(...)`: показывает нужный шаг, значения полей, прогресс и доступность кнопки. Флаг `suppress` не даёт программному обновлению `Spinner` повторно вызвать обработчик выбора.
6. `next()` пропускает на следующий шаг только после проверки текущих обязательных полей. `back()` возвращает на предыдущий шаг без потери выбора. `SavedStateHandle` сохраняет состояние формы для восстановления при пересоздании.
7. На последнем шаге `confirm(...)` проверяет всю форму, собирает `Models.Booking` и вызывает `repository.createBooking(...)`. При ошибке ViewModel публикует сообщение; при успехе фрагмент открывает экран подтверждения и передаёт дату, время и филиал через `Bundle`.

Шаги формы: **устройство и услуга → филиал и комментарий → дата и время → подтверждение**. Варианты времени создаются из отдельного XML-компонента `view_booking_time.xml`. Длинные названия услуг отображаются компонентом `view_booking_spinner_item.xml` в две строки.

## Асинхронность и жизненный цикл

Android рисует интерфейс в **главном потоке**. Долгий HTTP-запрос в нём остановил бы нажатия и перерисовку. Поэтому методы репозитория возвращают `CompletableFuture`, а фрагменты обрабатывают результат через `whenComplete(...)` и переходят в главный поток перед изменением `View`:

```java
repository.getOrders().whenComplete((orders, error) ->
        activity.runOnUiThread(() -> {
            if (binding == null) return; // экран уже мог быть закрыт
            // Показать список либо сообщение об ошибке.
        }));
```

`binding == null` защищает от обновления уже уничтоженного представления. Для `LiveData` в форме используется `getViewLifecycleOwner()`: наблюдатель связан именно с жизнью `View` фрагмента. Репозиторий при замене закрывается через `AutoCloseable`, чтобы не оставлять прежний пул потоков.

## Как развивать проект

### Добавить новый экран

1. Создайте класс `Fragment` в `ui/` и его разметку или отдельные XML-компоненты в `res/layout/`.
2. Добавьте тексты в `res/values/strings.xml`, а не в обработчики нажатий.
3. Зарегистрируйте фрагмент и нужные аргументы в `res/navigation/nav_graph.xml`.
4. Если экран должен быть пунктом нижней панели, добавьте элемент с тем же `id` в `res/menu/bottom_nav_menu.xml`.
5. Получайте данные через `TechFixRepository`, показывайте загрузку и ошибку, обновляйте `View` только в главном потоке.
6. Проверьте поведение экрана тестом на Robolectric или устройстве.

### Добавить поле в запись

Измените компонент формы, поле в `BookingState`, обработчик во `BookingFragment`, метод обновления и проверку в `BookingViewModel`, а также создание запроса в `ApiTechFixRepository`. Если поле должно сохраняться сервером, обновите контракт `request-service`. Один только новый `EditText` не добавит значение в заявку.

### Изменить данные или API

Контракт клиента находится в `TechFixRepository`, преобразование JSON — в `ApiTechFixRepository`, модель — в `Models`. Серверные маршруты и запуск описаны в [`backend/README.md`](backend/README.md). При изменении API обновляйте соответствующие тесты и демонстрационный репозиторий, чтобы проверять экран без запущенного сервера.

## Сборка, тесты и ограничения

Из корня проекта:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

Отчёт локальных тестов создаётся в `app/build/reports/tests/testDebugUnitTest/index.html`. Тесты используют JUnit и Robolectric: они проверяют состояние записи, репозитории, навигацию и содержимое экранов. Для тестов экраны получают `FakeTechFixRepository`, поэтому локальные сервисы им не нужны.

Текущие границы проекта:

- Backend состоит из восьми сервисов с авторизацией и разграничением ролей; Android-клиент пока автоматически входит под демонстрационным аккаунтом без экрана входа пользователя.
- Даты на ближайшую неделю и варианты времени формируются клиентом. Сервер проверяет выбранное время, резервирует интервал и защищает его уникальным ограничением БД.
- Полная история ремонта не загружается отдельным журналом событий: экран подробностей формирует отображаемые этапы из имеющихся данных заказа.
- В API-каталоге отображается список услуг. Раскрывающиеся категории «Ноутбуки», «Смартфоны» и «ПК / Комплектующие» относятся к демонстрационным данным клиента.
- Для локальной debug-сборки разрешён HTTP. Перед выпуском приложения нужен HTTPS API и пересмотр настроек безопасности.
- Постоянного офлайн-кэша на устройстве нет: без доступного backend данные API не загрузятся.

Подробности о сервисах, конфигурации, Docker и карте исходников находятся в [`backend/README.md`](backend/README.md). Исторический список задач сохранён в [`backend/TODO.md`](backend/TODO.md).

### Если запуск не удался

| Симптом | Что проверить |
| --- | --- |
| Gradle не находит Android SDK | Откройте проект в Android Studio либо настройте путь к SDK через `local.properties` или `ANDROID_HOME`. |
| Эмулятор показывает ошибку загрузки данных | Проверьте `docker compose ps`, здоровье сервисов на портах 8080–8086 и адрес `10.0.2.2`. `localhost` внутри эмулятора указывает на сам эмулятор. |
| Физическое устройство не видит backend | Проверьте IP в `-PtechfixApiHost`, доступность компьютера из той же сети и правила локального файрвола. После смены адреса пересоберите и переустановите APK. |
| Форма записи не даёт продолжить | Дождитесь загрузки устройств, услуг и филиалов; проверьте выбранные обязательные поля и доступность сервисов. |
| Тесты прошли, но приложение без backend не показывает заказы | Локальные тесты используют подменный репозиторий; обычная debug-сборка использует HTTP API. |
