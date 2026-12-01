package ru.techfix.mobile.vm;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import ru.techfix.mobile.R;
import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.data.ApiTechFixRepository;
import ru.techfix.mobile.data.TechFixRepository;

/** Управляет данными записи, загрузкой справочников и отправкой заявки. */
public class BookingViewModel extends AndroidViewModel {

    public static final String KEY = "booking_state";

    private static final long CATALOG_TIMEOUT_MS = 5000;

    private final TechFixRepository repository;
    private final SavedStateHandle handle;
    private final MutableLiveData<BookingState> state = new MutableLiveData<>();
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile List<Models.Device> cachedDevices;
    private volatile List<Models.Service> cachedServices;
    private volatile List<String> cachedBranches;
    private final boolean remote;

    /**
     * Восстанавливает сохранённое состояние мастера и заранее загружает каталоги устройств и услуг.
     * @param application приложение, предоставляющее репозиторий
     * @param handle хранилище состояния формы при пересоздании экрана
     * @throws IllegalStateException если загрузка справочника прервана, завершилась ошибкой или превысила таймаут
     */
    public BookingViewModel(Application application, SavedStateHandle handle) {
        super(application);
        repository = ((TechFixApplication) application).getContainer().getRepository();
        remote = repository instanceof ApiTechFixRepository;
        this.handle = handle;
        BookingState restored = handle.get(KEY);
        state.setValue(restored != null ? restored : new BookingState());
        // Справочники прогреваются заранее, чтобы методы devices()/services()
        // никогда не блокировали главный поток в обработчиках ввода.
        if (remote) {
            CompletableFuture<List<Models.Device>> devices = repository.getDevices();
            CompletableFuture<List<Models.Service>> services = repository.getServices();
            CompletableFuture<List<String>> branches = repository.getBranches();
            CompletableFuture.allOf(devices, services, branches).whenComplete((ignored, error) ->
                    main.post(() -> {
                        if (error == null) {
                            cachedDevices = List.copyOf(devices.join());
                            cachedServices = List.copyOf(services.join());
                            cachedBranches = List.copyOf(branches.join());
                            BookingState current = current();
                            if (current != null) update(current.withError(null));
                        } else {
                            BookingState current = current();
                            if (current != null) update(current.withError(
                                    getApplication().getString(R.string.api_load_error)));
                        }
                    }));
        } else {
            devices();
            services();
        }
    }

    /**
     * Открывает состояние формы для наблюдения экраном.
     * @return LiveData с текущим шагом, введёнными полями и состоянием отправки
     */
    public LiveData<BookingState> getState() {
        return state;
    }

    /**
     * Возвращает кэшированный неизменяемый список устройств, загружая его при первом обращении.
     * @return список устройств из репозитория
     * @throws IllegalStateException если загрузка не удалась за установленное время
     */
    public List<Models.Device> devices() {
        if (remote && cachedDevices == null) return List.of();
        if (cachedDevices == null) {
            cachedDevices = loadAll(repository.getDevices());
        }
        return cachedDevices;
    }

    /** Сохраняет устройство через тот же репозиторий, что и профиль. */
    public CompletableFuture<Models.Device> createDevice(String model, String serial) {
        return repository.createDevice(model, serial);
    }

    /** Добавляет сохранённое устройство в список формы без повторной загрузки всех справочников. */
    public void addCreatedDevice(Models.Device device) {
        List<Models.Device> updated = new ArrayList<>(devices());
        updated.add(device);
        cachedDevices = List.copyOf(updated);
    }

    /**
     * Возвращает кэшированный неизменяемый список услуг, загружая его при первом обращении.
     * @return список услуг из репозитория
     * @throws IllegalStateException если загрузка не удалась за установленное время
     */
    public List<Models.Service> services() {
        if (remote && cachedServices == null) return List.of();
        if (cachedServices == null) {
            cachedServices = loadAll(repository.getServices());
        }
        return cachedServices;
    }

    /**
     * Ожидает завершения загрузки справочника не дольше пяти секунд и копирует результат.
     * При прерывании восстанавливает флаг текущего потока.
     * @param future асинхронная загрузка списка
     * @param <T> тип элемента справочника
     * @return неизменяемая копия загруженного списка
     * @throws IllegalStateException если ожидание прервано, истёк таймаут или загрузка завершилась ошибкой
     */
    private static <T> List<T> loadAll(CompletableFuture<List<T>> future) {
        try {
            return List.copyOf(future.get(CATALOG_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Загрузка справочника прервана", interrupted);
        } catch (ExecutionException | TimeoutException error) {
            throw new IllegalStateException("Не удалось загрузить справочник", error);
        }
    }

    /**
     * Читает доступный список филиалов непосредственно из репозитория.
     * @return значения для соответствующего поля формы
     */
    public List<String> branches() {
        return remote ? (cachedBranches == null ? List.of() : cachedBranches) : repository.branches();
    }

    /** Проверяет, загружены ли все справочники, необходимые форме записи. */
    public boolean isCatalogReady() {
        return cachedDevices != null && cachedServices != null && (!remote || cachedBranches != null);
    }

    /**
     * Читает доступный список дат непосредственно из репозитория.
     * @return значения для соответствующего поля формы
     */
    public List<String> dates() {
        return repository.dates();
    }

    /**
     * Читает доступный список времени непосредственно из репозитория.
     * @return значения для соответствующего поля формы
     */
    public List<String> times() {
        return repository.times();
    }

    /**
     * Публикует новый снимок формы и сохраняет его для восстановления после пересоздания.
     * @param next следующее состояние формы
     */
    private void update(BookingState next) {
        state.setValue(next);
        handle.set(KEY, next);
    }

    /**
     * Читает последнее опубликованное состояние формы.
     * @return текущий снимок или {@code null}, если значение ещё не установлено
     */
    private BookingState current() {
        return state.getValue();
    }

    /**
     * Подставляет идентификаторы из аргументов навигации, сохраняя прежние значения вместо {@code null}.
     * @param deviceId идентификатор устройства или {@code null}, чтобы оставить текущий
     * @param serviceId идентификатор услуги или {@code null}, чтобы оставить текущую
     */
    public void prefill(String deviceId, String serviceId) {
        BookingState value = current();
        if (value == null) return;
        update(value.withDeviceId(deviceId != null ? deviceId : value.deviceId)
                .withServiceId(serviceId != null ? serviceId : value.serviceId));
    }

    /**
     * Создаёт и сохраняет состояние формы с новым значением устройства.
     * Если состояние ещё не опубликовано, вызов не меняет форму.
     * @param id идентификатор выбранного устройства
     */
    public void selectDevice(String id) {
        BookingState s = current();
        if (s != null) update(s.withDeviceId(id));
    }

    /**
     * Создаёт и сохраняет состояние формы с новым значением услуги.
     * Если состояние ещё не опубликовано, вызов не меняет форму.
     * @param id идентификатор выбранной услуги
     */
    public void selectService(String id) {
        BookingState s = current();
        if (s != null) update(s.withServiceId(id));
    }

    /**
     * Создаёт и сохраняет состояние формы с новым значением филиала.
     * Если состояние ещё не опубликовано, вызов не меняет форму.
     * @param branch название выбранного филиала
     */
    public void setBranch(String branch) {
        BookingState s = current();
        if (s != null) update(s.withBranch(branch));
    }

    /**
     * Создаёт и сохраняет состояние формы с новым значением комментария.
     * Если состояние ещё не опубликовано, вызов не меняет форму.
     * @param note текст для мастера
     */
    public void setNote(String note) {
        BookingState s = current();
        if (s != null) update(s.withNote(note));
    }

    /**
     * Создаёт и сохраняет состояние формы с новым значением даты.
     * Если состояние ещё не опубликовано, вызов не меняет форму.
     * @param date отображаемая дата визита
     */
    public void setDate(String date) {
        BookingState s = current();
        if (s != null) update(s.withDate(date));
    }

    /**
     * Создаёт и сохраняет состояние формы с новым значением времени.
     * Если состояние ещё не опубликовано, вызов не меняет форму.
     * @param time отображаемое время визита
     */
    public void setTime(String time) {
        BookingState s = current();
        if (s != null) update(s.withTime(time));
    }

    /**
     * Переходит от выбора устройства к филиалу или от филиала к времени при заполнении обязательных полей.
     * На последнем шаге и при неполном текущем шаге состояние не меняется.
     */
    public void next() {
        BookingState s = current();
        if (s == null) return;
        switch (s.step) {
            case DEVICE -> { if (s.canGoNextFromDevice()) update(s.withStep(BookingState.Step.PLACE)); }
            case PLACE -> { if (s.canGoNextFromPlace()) update(s.withStep(BookingState.Step.TIME)); }
            case TIME -> { }
        }
    }

    /**
     * Возвращает мастера записи на предыдущий шаг без потери введённых значений.
     * @return {@code true}, если шаг изменился; {@code false} на первом шаге или без состояния
     */
    public boolean back() {
        BookingState s = current();
        if (s == null) return false;
        return switch (s.step) {
            case DEVICE -> false;
            case PLACE -> { update(s.withStep(BookingState.Step.DEVICE)); yield true; }
            case TIME -> { update(s.withStep(BookingState.Step.PLACE)); yield true; }
        };
    }

    /**
     * Проверяет обязательные поля и существование выбранных устройства и услуги, затем создаёт запись.
     * При ошибке публикует сообщение и снимает флаг отправки; при успехе удаляет сохранённое состояние и вызывает обработчик в главном потоке.
     * @param onSuccess обработчик успешно сохранённой записи; при невалидной форме или ошибке не вызывается
     */
    public void confirm(Consumer<Models.Booking> onSuccess) {
        BookingState s = current();
        if (s == null || s.deviceId == null || s.serviceId == null || s.time == null
                || s.branch.isEmpty() || s.date.isEmpty()) return;
        Models.Device device = null;
        for (Models.Device item : devices()) if (item.id.equals(s.deviceId)) { device = item; break; }
        Models.Service service = null;
        for (Models.Service item : services()) if (item.id.equals(s.serviceId)) { service = item; break; }
        if (device == null || service == null) return;

        update(s.withSubmitting(true).withError(null));
        Models.Booking booking = new Models.Booking(device.id, device.model, service.name,
                s.branch, s.note, s.date, s.time);
        repository.createBooking(booking).whenComplete((created, error) -> main.post(() -> {
            if (error != null) {
                BookingState latest = current();
                if (latest != null) update(latest.withSubmitting(false)
                        .withError(getApplication().getString(R.string.booking_submit_error)));
            } else {
                handle.remove(KEY);
                onSuccess.accept(created);
            }
        }));
    }

}
