package ru.techfix.mobile;

import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Общие утилиты для тестов: ожидание асинхронных результатов и прокрутка
 * главного {@link Looper}'а Robolectric.
 */
final class TestSupport {

    /** Таймаут ожидания future, секунды. */
    static final long TIMEOUT_SECONDS = 5;

    /**
     * Запрещает создание экземпляра служебного класса тестовых ожиданий.
     */
    private TestSupport() {}

    /**
     * Ожидает результат асинхронной операции не дольше общего тестового таймаута.
     * @param future ожидаемая операция
     * @param <T> тип результата
     * @return результат успешно завершившейся операции
     * @throws AssertionError если операция завершилась ошибкой или не уложилась в таймаут
     */
    static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception error) {
            throw new AssertionError("Future не завершилась за " + TIMEOUT_SECONDS + " с", error);
        }
    }

    /**
     * Выполняет задачи, уже поставленные в очередь главного Looper в Robolectric.
     */
    static void drainMainLooper() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /**
     * Прокручивает главный Looper, пока условие не выполнится или не истечёт таймаут.
     * @param condition условие завершения ожидания
     * @param message текст ошибки при превышении таймаута
     * @throws AssertionError если ожидание прервано или условие не выполнено вовремя
     */
    static void awaitMainLoop(Supplier<Boolean> condition, String message) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        do {
            drainMainLooper();
            if (condition.get()) return;
            try {
                Thread.sleep(10);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AssertionError(error);
            }
        } while (System.nanoTime() < deadline);
        fail(message);
    }
}
