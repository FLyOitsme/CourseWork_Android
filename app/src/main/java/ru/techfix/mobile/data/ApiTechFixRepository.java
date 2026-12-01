package ru.techfix.mobile.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;

/** HTTP-реализация репозитория для локальных сервисов TechFix. */
public final class ApiTechFixRepository implements TechFixRepository, AutoCloseable {
    private static final DateTimeFormatter DISPLAY_DATE =
            DateTimeFormatter.ofPattern("d MMMM yyyy", new Locale("ru"));
    private final String host;
    private final String customerId;
    private final String password;
    private volatile String accessToken;
    private volatile long tokenExpiresAt;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private volatile List<Models.Device> deviceCache = List.of();
    private volatile List<Models.Service> serviceCache = List.of();
    private volatile List<Branch> branchCache = List.of();

    /** Настраивает адрес локальных сервисов и идентификатор клиента. */
    public ApiTechFixRepository(String host, String customerId) {
        this(host, customerId, "demo-password");
    }

    /** Настраивает пароль демонстрационного клиента для получения короткого токена. */
    public ApiTechFixRepository(String host, String customerId, String password) {
        this.host = Objects.requireNonNull(host).replaceAll("/+$", "");
        this.customerId = Objects.requireNonNull(customerId);
        this.password = Objects.requireNonNull(password);
    }

    /** Операция разбора ответа, выполняемая в общем обработчике ошибок репозитория. */
    private interface Operation<T> {
        /** Выполняет операцию, которая может разобрать JSON-ответ. */
        T run() throws JSONException;
    }

    /** Выполняет сетевую операцию в пуле потоков репозитория. */
    private <T> CompletableFuture<T> async(Operation<T> operation) {
        return CompletableFuture.supplyAsync(() -> {
            try { return operation.run(); }
            catch (JSONException error) { throw new CompletionException(error); }
        }, executor);
    }

    /** Загружает профиль клиента из сервиса клиентов. */
    @Override public CompletableFuture<Models.User> getUser() {
        return async(() -> {
            JSONObject data = object(8081, "/api/v1/customers/" + encode(customerId));
            return new Models.User(data.getString("name"), data.getString("phone"),
                    data.getInt("clientSince"), data.getInt("balance"));
        });
    }

    /** Загружает устройства клиента и сохраняет их для отправки записи. */
    @Override public CompletableFuture<List<Models.Device>> getDevices() {
        return async(() -> {
            JSONArray data = array(8081, "/api/v1/customers/" + encode(customerId) + "/devices");
            List<Models.Device> result = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.getJSONObject(i);
                result.add(new Models.Device(item.getString("id"), item.getString("model"),
                        item.getString("serial"), item.getBoolean("primary")));
            }
            deviceCache = List.copyOf(result);
            return deviceCache;
        });
    }

    /** Создаёт устройство в сервисе клиентов и обновляет локальный список. */
    @Override public CompletableFuture<Models.Device> createDevice(String model, String serial) {
        return async(() -> {
            JSONObject body = new JSONObject();
            body.put("model", model.trim());
            body.put("serial", serial.trim());
            body.put("primary", false);
            JSONObject item = new JSONObject(call(8081, "POST", "/api/v1/customers/"
                    + encode(customerId) + "/devices", body.toString()));
            Models.Device device = new Models.Device(item.getString("id"), item.getString("model"),
                    item.getString("serial"), item.getBoolean("primary"));
            List<Models.Device> updated = new ArrayList<>(deviceCache);
            updated.add(device);
            deviceCache = List.copyOf(updated);
            return device;
        });
    }

    /** Загружает каталог услуг и сохраняет соответствие названий идентификаторам. */
    @Override public CompletableFuture<List<Models.Service>> getServices() {
        return async(() -> {
            JSONArray data = array(8082, "/api/v1/services");
            List<Models.Service> result = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.getJSONObject(i);
                result.add(new Models.Service(item.getString("id"), item.getString("name"),
                        item.getInt("priceFrom"), item.getString("description")));
            }
            serviceCache = List.copyOf(result);
            return serviceCache;
        });
    }

    /** Загружает филиалы и сохраняет их идентификаторы для записи. */
    @Override public CompletableFuture<List<String>> getBranches() {
        return async(() -> {
            JSONArray data = array(8082, "/api/v1/branches");
            List<Branch> result = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.getJSONObject(i);
                result.add(new Branch(item.getString("id"), item.getString("name")));
            }
            branchCache = List.copyOf(result);
            return branches();
        });
    }

    /** Возвращает названия загруженных филиалов. */
    @Override public List<String> branches() {
        return branchCache.stream().map(Branch::name).collect(Collectors.toList());
    }

    /** Предлагает семь ближайших дат для визита. */
    @Override public List<String> dates() {
        List<String> result = new ArrayList<>();
        for (int i = 1; i <= 7; i++) result.add(LocalDate.now(Models.WORKSHOP_ZONE).plusDays(i).toString());
        return result;
    }

    /** Возвращает доступные интервалы времени. */
    @Override public List<String> times() {
        return List.of("11:00", "13:00", "15:30", "17:00");
    }

    /** Загружает заявки клиента в формате модели приложения. */
    @Override public CompletableFuture<List<Models.RepairRequest>> getRequests() {
        return async(() -> {
            JSONArray data = array(8083, "/api/v1/requests?customerId=" + encode(customerId));
            List<Models.RepairRequest> result = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) result.add(toRequest(data.getJSONObject(i)));
            return List.copyOf(result);
        });
    }

    /** Загружает активную заявку клиента, если она есть. */
    @Override public CompletableFuture<Models.RepairRequest> getActiveRequest() {
        return async(() -> {
            String data = call(8083, "GET", "/api/v1/requests/active?customerId=" + encode(customerId), null);
            return data == null ? null : toRequest(new JSONObject(data));
        });
    }

    /** Читает личную ленту уведомлений с тем же токеном, что и заказы. */
    @Override public CompletableFuture<List<Models.OrderEvent>> getOrderEvents() {
        return async(() -> {
            JSONArray data = array(8085, "/api/v1/notifications?customerId=" + encode(customerId));
            List<Models.OrderEvent> events = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.getJSONObject(i);
                long createdAt = OffsetDateTime.parse(item.getString("createdAt")).toInstant().toEpochMilli();
                events.add(new Models.OrderEvent(item.getString("id"), item.getString("requestId"),
                        item.getString("type"), item.getString("message"), createdAt));
            }
            return events;
        });
    }

    /** Загружает заказы для главного экрана и списка заказов. */
    @Override public CompletableFuture<List<RepairOrder>> getOrders() {
        return async(() -> {
            JSONArray data = array(8083, "/api/v1/requests?customerId=" + encode(customerId));
            List<RepairOrder> result = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) result.add(toOrder(data.getJSONObject(i)));
            return List.copyOf(result);
        });
    }

    /** Загружает подробности заказа по его номеру. */
    @Override public CompletableFuture<RepairOrder> getOrder(String id) {
        return async(() -> toOrder(object(8083, "/api/v1/requests/" + encode(id))));
    }

    /** Преобразует выбранные поля формы в идентификаторы API и создаёт запись. */
    @Override public CompletableFuture<Models.Booking> createBooking(Models.Booking booking) {
        return async(() -> {
            Objects.requireNonNull(booking);
            String deviceId = deviceCache.stream().filter(d -> booking.deviceId != null
                            ? d.id.equals(booking.deviceId) : d.model.equals(booking.deviceModel))
                    .map(d -> d.id).findFirst().orElseThrow(() ->
                            new IllegalArgumentException("Выбранное устройство не найдено"));
            String serviceId = serviceCache.stream().filter(s -> s.name.equals(booking.serviceName))
                    .map(s -> s.id).findFirst().orElseThrow(() ->
                            new IllegalArgumentException("Выбранная услуга не найдена"));
            String branchId = branchCache.stream().filter(b -> b.name.equals(booking.branch))
                    .map(Branch::id).findFirst().orElseThrow(() ->
                            new IllegalArgumentException("Выбранный филиал не найден"));
            String visitAt = LocalDate.parse(booking.date).atTime(LocalTime.parse(booking.time))
                    .atZone(Models.WORKSHOP_ZONE).toOffsetDateTime().toString();
            JSONObject body = new JSONObject();
            body.put("customerId", customerId);
            body.put("deviceId", deviceId);
            body.put("serviceId", serviceId);
            body.put("branchId", branchId);
            body.put("visitAt", visitAt);
            body.put("note", booking.note);
            call(8083, "POST", "/api/v1/requests", body.toString());
            return booking;
        });
    }

    /** Преобразует JSON заявки в модель, используемую формой и ViewModel. */
    private static Models.RepairRequest toRequest(JSONObject item) throws JSONException {
        Models.RequestStatus status = Models.RequestStatus.valueOf(item.getString("status"));
        return new Models.RepairRequest(item.getString("id"), item.getString("serviceName"),
                item.getString("deviceModel"), status, displayDate(item, "visitAt"),
                displayDate(item, "closedAt"), item.isNull("visitAt") ? null
                        : OffsetDateTime.parse(item.getString("visitAt")), item.optString("branchName", ""));
    }

    /** Преобразует JSON заявки в карточку заказа с текстом статуса. */
    private static RepairOrder toOrder(JSONObject item) throws JSONException {
        Models.RequestStatus status = Models.RequestStatus.valueOf(item.getString("status"));
        String label = switch (status) {
            case CONFIRMED -> "Подтверждено";
            case IN_PROGRESS -> "В работе";
            case DONE -> "Готово";
            case CANCELLED -> "Отменено";
        };
        int progress = switch (status) {
            case CONFIRMED, CANCELLED -> 0;
            case IN_PROGRESS -> 65;
            case DONE -> 100;
        };
        return new RepairOrder(item.getString("id"), item.getString("deviceModel"),
                item.getString("serviceName"), label, "Уточняется", "Назначается",
                displayDate(item, "createdAt"), displayDate(item, "visitAt"), progress);
    }

    /** Форматирует дату из ответа API для показа на экране. */
    private static String displayDate(JSONObject item, String key) throws JSONException {
        if (item.isNull(key) || !item.has(key)) return "—";
        return OffsetDateTime.parse(item.getString(key)).format(DISPLAY_DATE);
    }

    /** Получает объект JSON с указанного локального сервиса. */
    private JSONObject object(int port, String path) throws JSONException {
        String body = call(port, "GET", path, null);
        if (body == null) throw new IllegalStateException("Пустой ответ API");
        return new JSONObject(body);
    }

    /** Получает массив JSON с указанного локального сервиса. */
    private JSONArray array(int port, String path) throws JSONException {
        return new JSONArray(call(port, "GET", path, null));
    }

    /** Отправляет HTTP-запрос и возвращает тело ответа или сообщает об ошибке. */
    private String call(int port, String method, String path, String body) {
        HttpURLConnection connection = null;
        try {
            String bearer = port == 8080 ? null : token();
            connection = (HttpURLConnection) new URL(host + ":" + port + path).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("Accept", "application/json");
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = connection.getResponseCode();
            if (status == 204) return null;
            InputStream stream = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            String response;
            try (InputStream input = stream) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                if (input != null) {
                    byte[] chunk = new byte[4096];
                    for (int count; (count = input.read(chunk)) != -1; ) bytes.write(chunk, 0, count);
                }
                response = bytes.toString(StandardCharsets.UTF_8.name());
            }
            if (status >= 400) throw new IOException("API " + port + " вернул HTTP " + status + ": " + response);
            return response;
        } catch (IOException error) {
            throw new IllegalStateException("Не удалось обратиться к API " + port, error);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Обновляет токен до истечения срока действия; вход выполняется вне главного потока. */
    private synchronized String token() {
        if (accessToken != null && System.currentTimeMillis() < tokenExpiresAt) return accessToken;
        try {
            JSONObject credentials = new JSONObject();
            credentials.put("phone", "+7 (999) 000-00-00");
            credentials.put("password", password);
            JSONObject result = new JSONObject(call(8080, "POST", "/api/v1/auth/login", credentials.toString()));
            accessToken = result.getString("accessToken");
            tokenExpiresAt = System.currentTimeMillis() +
                    Math.max(1, result.getLong("expiresIn") - 60) * 1000;
            return accessToken;
        } catch (JSONException error) {
            throw new IllegalStateException("Некорректный ответ сервиса авторизации", error);
        }
    }

    /** Кодирует значение для безопасной передачи в URL. */
    private static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    /** Останавливает сетевой пул потоков. */
    @Override public void close() { executor.shutdown(); }

    /** Пара идентификатора и названия филиала из API. */
    private record Branch(String id, String name) {}
}
