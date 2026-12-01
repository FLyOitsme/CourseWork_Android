package ru.techfix.mobile.di;

import ru.techfix.mobile.data.FakeTechFixRepository;
import ru.techfix.mobile.data.TechFixRepository;

/** Хранит выбранную реализацию репозитория для экранов приложения. */
public final class AppContainer {

    private volatile TechFixRepository repository = new FakeTechFixRepository();

    /**
     * Возвращает текущий источник данных для моделей представления.
     * @return установленный репозиторий, по умолчанию демонстрационный
     */
    public TechFixRepository getRepository() {
        return repository;
    }

    /**
     * Подменяет источник данных и освобождает ресурсы предыдущего.
     * @param repository новый репозиторий; {@code null} недопустим
     * @throws NullPointerException если новый репозиторий равен {@code null}
     * @throws IllegalStateException если закрытие предыдущего завершилось ошибкой
     */
    public void replaceRepository(TechFixRepository repository) {
        TechFixRepository previous = this.repository;
        this.repository = java.util.Objects.requireNonNull(repository);
        closeQuietly(previous);
    }

    /**
     * Закрывает репозиторий, если он реализует {@link AutoCloseable}.
     * @param repository прежний источник данных
     * @throws IllegalStateException если закрытие источника завершилось исключением
     */
    private static void closeQuietly(TechFixRepository repository) {
        if (repository instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception error) {
                throw new IllegalStateException("Не удалось закрыть репозиторий", error);
            }
        }
    }
}
