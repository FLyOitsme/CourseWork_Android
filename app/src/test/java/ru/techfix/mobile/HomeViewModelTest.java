package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Looper;
import androidx.test.core.app.ApplicationProvider;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import ru.techfix.mobile.data.FakeTechFixRepository;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.vm.HomeViewModel;

/**
 * Тесты загрузки главного экрана {@link HomeViewModel}: начальное состояние,
 * успех, ошибка и повторная загрузка. Подмена репозитория проверяется в
 * {@link AppContainerTest}.
 */
@RunWith(RobolectricTestRunner.class)
public class HomeViewModelTest {

    private Application application;
    private FakeRepository repository;

    /** Счётчики вызовов источников для проверки параллельной загрузки. */
    private final AtomicInteger userCalls = new AtomicInteger();
    private final AtomicInteger deviceCalls = new AtomicInteger();
    private final AtomicInteger activeRequestCalls = new AtomicInteger();

    /**
     * Подменяет репозиторий тестовой реализацией перед проверкой загрузки.
     */
    @Before public void setUp() {
        application = ApplicationProvider.getApplicationContext();
        repository = new FakeRepository();
        ((TechFixApplication) application).replaceRepository(repository);
    }

    /**
     * Восстанавливает демонстрационный репозиторий после проверки.
     */
    @After public void tearDown() {
        // Возвращаем рабочий демо-репозиторий для следующих тестов. Закрывать
        // его нельзя: контейнер общий для процесса, и закрытый пул потоков
        // сломал бы любые последующие загрузки.
        ((TechFixApplication) application).replaceRepository(new FakeTechFixRepository());
    }

    /**
     * Читает текущее состояние главного экрана из ViewModel.
     * @param viewModel проверяемая модель представления
     * @return опубликованное состояние экрана
     */
    private HomeViewModel.UiState ui(HomeViewModel viewModel) {
        return viewModel.getUi().getValue();
    }

    /**
     * Проверяет публикацию состояния загрузки до получения данных.
     */
    @Test public void load_publishesLoadingFirst() {
        repository.pendAll();
        HomeViewModel viewModel = new HomeViewModel(application);

        assertEquals(HomeViewModel.UiState.Status.LOADING, ui(viewModel).status);
        assertNull(ui(viewModel).user);
        assertNull(ui(viewModel).devices);
        assertNull(ui(viewModel).activeRequest);
        assertNull(ui(viewModel).error);
    }

    /**
     * Проверяет состав состояния после успешной загрузки трёх источников.
     */
    @Test public void load_onSuccess_publishesUserDevicesAndActiveRequest() {
        HomeViewModel viewModel = new HomeViewModel(application);
        shadowOf(Looper.getMainLooper()).idle();

        HomeViewModel.UiState state = ui(viewModel);
        assertEquals(HomeViewModel.UiState.Status.SUCCESS, state.status);
        assertNotNull(state.user);
        assertNotNull(state.devices);
        assertEquals(3, state.devices.size());
        assertNull(state.error);
        assertNotNull("В демо-данных есть заявка в работе", state.activeRequest);
        assertEquals(Models.RequestStatus.IN_PROGRESS, state.activeRequest.status);
    }

    /**
     * Проверяет показ сообщения об ошибке репозитория.
     */
    @Test public void load_onFailure_publishesErrorMessage() {
        repository.failAll();
        HomeViewModel viewModel = new HomeViewModel(application);
        shadowOf(Looper.getMainLooper()).idle();

        HomeViewModel.UiState state = ui(viewModel);
        assertEquals(HomeViewModel.UiState.Status.ERROR, state.status);
        assertEquals("backend unavailable", state.error);
        assertNull(state.user);
        assertNull(state.devices);
    }

    /**
     * Проверяет запасной текст при ошибке без сообщения.
     */
    @Test public void load_withoutErrorMessage_usesDefaultText() {
        FakeRepository silent = new FakeRepository() {

            /**
             * Возвращает заранее завершённый результат для проверки обработки ошибки или числа запросов.
             * @return настроенная future клиента
             */
            @Override public CompletableFuture<Models.User> getUser() {
                CompletableFuture<Models.User> failed = new CompletableFuture<>();
                failed.completeExceptionally(new IllegalStateException());
                return failed;
            }
        };
        ((TechFixApplication) application).replaceRepository(silent);

        HomeViewModel viewModel = new HomeViewModel(application);
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(HomeViewModel.UiState.Status.ERROR, ui(viewModel).status);
        assertEquals(application.getString(R.string.home_loading_error), ui(viewModel).error);
    }

    /**
     * Проверяет повторный переход через состояние загрузки.
     */
    @Test public void reload_goesThroughLoadingAgain() {
        repository.failAll();
        HomeViewModel viewModel = new HomeViewModel(application);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(HomeViewModel.UiState.Status.ERROR, ui(viewModel).status);

        repository.pendAll();
        viewModel.load();

        assertEquals("Повторная загрузка начинается с LOADING",
                HomeViewModel.UiState.Status.LOADING, ui(viewModel).status);
        assertNull(ui(viewModel).error);
    }

    /**
     * Проверяет обращение к профилю, устройствам и активной заявке.
     */
    @Test public void load_requestsAllThreeSources() {
        FakeRepository counting = new FakeRepository() {

            /**
             * Возвращает заранее завершённый результат для проверки обработки ошибки или числа запросов.
             * @return настроенная future клиента
             */
            @Override public CompletableFuture<Models.User> getUser() {
                userCalls.incrementAndGet();
                return super.getUser();
            }

            /**
             * Подсчитывает запрос устройств и возвращает тестовый результат.
             * @return future со списком устройств
             */
            @Override public CompletableFuture<List<Models.Device>> getDevices() {
                deviceCalls.incrementAndGet();
                return super.getDevices();
            }

            /**
             * Подсчитывает запрос активной заявки и возвращает тестовый результат.
             * @return future с заявкой или {@code null}
             */
            @Override public CompletableFuture<Models.RepairRequest> getActiveRequest() {
                activeRequestCalls.incrementAndGet();
                return super.getActiveRequest();
            }
        };
        ((TechFixApplication) application).replaceRepository(counting);

        new HomeViewModel(application);
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals("Профиль запрашивается один раз", 1, userCalls.get());
        assertEquals("Устройства запрашиваются один раз", 1, deviceCalls.get());
        assertEquals("Активная заявка запрашивается один раз", 1, activeRequestCalls.get());
    }
}
