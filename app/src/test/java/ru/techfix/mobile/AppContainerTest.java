package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import androidx.lifecycle.SavedStateHandle;
import androidx.test.core.app.ApplicationProvider;
import java.util.concurrent.CompletableFuture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import ru.techfix.mobile.data.FakeTechFixRepository;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.di.AppContainer;
import ru.techfix.mobile.vm.BookingViewModel;

/**
 * Тесты корня композиции и подмены зависимостей.
 *
 * <p>Проверяют контракт {@link AppContainer} и связку
 * {@link TechFixApplication#getContainer()} → {@link AppContainer#getRepository()}:
 * ViewModel'и получают именно ту реализацию, которая установлена в контейнере,
 * а подмена освобождает ресурсы предыдущей реализации.
 */
@RunWith(RobolectricTestRunner.class)
public class AppContainerTest {

    private Application application;
    private AppContainer container;

    /**
     * Получает приложение и общий контейнер перед проверкой зависимостей.
     */
    @Before public void setUp() {
        application = ApplicationProvider.getApplicationContext();
        container = ((TechFixApplication) application).getContainer();
        container.replaceRepository(new FakeTechFixRepository());
    }

    /**
     * Восстанавливает рабочий демонстрационный репозиторий после подмены.
     */
    @After public void tearDown() {
        // Возвращаем рабочий демо-репозиторий. Закрывать его нельзя: контейнер
        // общий для процесса, и закрытый пул сломал бы последующие тесты.
        container.replaceRepository(new FakeTechFixRepository());
    }

    /**
     * Проверяет, что приложение повторно возвращает тот же контейнер.
     */
    @Test public void application_exposesSameContainerOnEveryCall() {
        assertNotNull(container);
        assertSame("Контейнер создаётся один раз",
                container, ((TechFixApplication) application).getContainer());
    }

    /**
     * Проверяет демонстрационную реализацию репозитория по умолчанию.
     */
    @Test public void container_usesFakeRepositoryByDefault() {
        assertTrue(container.getRepository() instanceof FakeTechFixRepository);
    }

    /**
     * Проверяет доступность новой реализации сразу после подмены.
     */
    @Test public void replaceRepository_switchesToNewImplementation() {
        FakeRepository replacement = new FakeRepository();
        container.replaceRepository(replacement);

        assertSame(replacement, container.getRepository());
    }

    /**
     * Проверяет закрытие прежнего фонового пула при подмене.
     */
    @Test public void replaceRepository_closesPreviousFakeRepository() {
        FakeTechFixRepository first = new FakeTechFixRepository();
        container.replaceRepository(first);
        container.replaceRepository(new FakeRepository());

        // Закрытый репозиторий соблюдает контракт: возвращает future, которая
        // завершается исключительно (а не выбрасывает исключение из метода).
        CompletableFuture<Models.User> future = first.getUser();
        assertTrue("Ожидается завершение с исключением", future.isCompletedExceptionally());
    }

    /**
     * Проверяет отказ от {@code null} без потери текущего репозитория.
     */
    @Test public void replaceRepository_withNull_throwsAndKeepsCurrent() {
        FakeRepository replacement = new FakeRepository();
        container.replaceRepository(replacement);

        try {
            container.replaceRepository(null);
            throw new AssertionError("Ожидался NullPointerException");
        } catch (NullPointerException expected) {
            // Ожидаемо: подмена на null запрещена.
        }
        assertSame("Текущий репозиторий не изменился", replacement, container.getRepository());
    }

    /**
     * Проверяет передачу подмены из приложения в общий контейнер.
     */
    @Test public void application_replaceRepository_delegatesToContainer() {
        FakeRepository replacement = new FakeRepository();
        ((TechFixApplication) application).replaceRepository(replacement);

        assertSame(replacement, container.getRepository());
    }

    /**
     * Проверяет, что новая ViewModel читает справочники из подменённого репозитория.
     */
    @Test public void bookingViewModel_takesListsFromReplacedRepository() {
        FakeRepository replacement = new FakeRepository();
        container.replaceRepository(replacement);

        BookingViewModel viewModel = new BookingViewModel(application, new SavedStateHandle());

        assertEquals(replacement.branches().size(), viewModel.branches().size());
        assertEquals(replacement.dates().size(), viewModel.dates().size());
        assertEquals(replacement.times().size(), viewModel.times().size());
        assertEquals(0, replacement.createBookingCalls);
        assertNull("Новая ViewModel стартует без выбора",
                viewModel.getState().getValue().deviceId);
    }
}
