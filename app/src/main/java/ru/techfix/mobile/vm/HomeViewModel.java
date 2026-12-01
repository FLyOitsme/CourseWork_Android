package ru.techfix.mobile.vm;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import ru.techfix.mobile.R;
import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.data.TechFixRepository;

/** Готовит состояние главного экрана из асинхронных ответов репозитория. */
public class HomeViewModel extends AndroidViewModel {

    /** Данные и состояние загрузки, наблюдаемые главным экраном. */
    public static class UiState {

        /** Результат последней попытки загрузить данные главного экрана. */
        public enum Status {
            LOADING,
            SUCCESS,
            ERROR
        }

        public final Status status;
        public final Models.User user;
        public final List<Models.Device> devices;
        public final Models.RepairRequest activeRequest;
        public final String error;

        /**
         * Создаёт снимок состояния главного экрана для загрузки, успеха или ошибки.
         * @param status стадия загрузки
         * @param user данные клиента или {@code null}
         * @param devices устройства клиента или {@code null}
         * @param activeRequest текущая заявка или {@code null}
         * @param error сообщение об ошибке или {@code null}
         */
        private UiState(Status status, Models.User user, List<Models.Device> devices,
                        Models.RepairRequest activeRequest, String error) {
            this.status = status;
            this.user = user;
            this.devices = devices;
            this.activeRequest = activeRequest;
            this.error = error;
        }

        /**
         * Создаёт начальное состояние без данных клиента.
         * @return снимок со статусом {@link Status#LOADING}
         */
        static UiState loading() {
            return new UiState(Status.LOADING, null, null, null, null);
        }

        /**
         * Создаёт состояние успешной загрузки главного экрана.
         * @param user загруженный клиент
         * @param devices загруженные устройства
         * @param request активная заявка или {@code null}
         * @return снимок со статусом {@link Status#SUCCESS}
         */
        static UiState success(Models.User user, List<Models.Device> devices, Models.RepairRequest request) {
            return new UiState(Status.SUCCESS, user, devices, request, null);
        }

        /**
         * Создаёт состояние ошибки без пользовательских данных.
         * @param error текст причины загрузки
         * @return снимок со статусом {@link Status#ERROR}
         */
        static UiState error(String error) {
            return new UiState(Status.ERROR, null, null, null, error);
        }
    }

    private final TechFixRepository repository;

    private final MutableLiveData<UiState> ui = new MutableLiveData<>(UiState.loading());

    /**
     * Получает репозиторий из приложения и сразу запускает загрузку главного экрана.
     * @param application приложение, предоставляющее контейнер зависимостей
     */
    public HomeViewModel(@NonNull Application application) {
        super(application);
        repository = ((TechFixApplication) application).getContainer().getRepository();
        load();
    }

    /**
     * Предоставляет наблюдаемое состояние загрузки главного экрана.
     * @return LiveData с состоянием загрузки, данными или ошибкой
     */
    public LiveData<UiState> getUi() {
        return ui;
    }

    /**
     * Параллельно запрашивает профиль, устройства и активную заявку.
     * Сначала публикует состояние загрузки, затем результат всех запросов или текст первой ошибки.
     */
    public void load() {
        ui.setValue(UiState.loading());
        var user = repository.getUser();
        var devices = repository.getDevices();
        var request = repository.getActiveRequest();
        CompletableFuture.allOf(user, devices, request).whenComplete((unused, error) -> {
            if (error != null) {
                ui.postValue(UiState.error(messageOf(error)));
            } else {
                ui.postValue(UiState.success(user.join(), devices.join(), request.join()));
            }
        });
    }

    /**
     * Извлекает сообщение из асинхронной ошибки либо берёт стандартный текст из ресурсов.
     * @param error ошибка загрузки, возможно обёрнутая в {@link CompletionException}
     * @return непустое сообщение для отображения пользователю
     */
    private String messageOf(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null
                ? error.getCause() : error;
        String message = cause.getMessage();
        return message == null || message.isBlank()
                ? getApplication().getString(R.string.home_loading_error)
                : message;
    }
}
