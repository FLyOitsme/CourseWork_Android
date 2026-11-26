package ru.techfix.mobile;

import android.app.Application;
import ru.techfix.mobile.data.TechFixRepository;
import ru.techfix.mobile.data.ApiTechFixRepository;
import ru.techfix.mobile.di.AppContainer;

public class TechFixApplication extends Application {

    private AppContainer container;

    /** Подключает HTTP-репозиторий при запуске приложения. */
    @Override public void onCreate() {
        super.onCreate();
        getContainer().replaceRepository(new ApiTechFixRepository(
                BuildConfig.API_HOST, "demo", BuildConfig.DEMO_PASSWORD));
    }

    /**
     * Предоставляет общий контейнер зависимостей приложения, создавая его при первом обращении.
     * @return тот же экземпляр {@link AppContainer} при последующих вызовах
     */
    public AppContainer getContainer() {
        if (container == null) container = new AppContainer();
        return container;
    }

    /**
     * Заменяет источник данных в общем контейнере, например для изоляции тестов.
     * Предыдущий источник закрывается контейнером, если поддерживает {@link AutoCloseable}.
     * @param repository новый источник данных; {@code null} недопустим
     * @throws NullPointerException если передан {@code null}
     * @throws IllegalStateException если прежний источник не удалось закрыть
     */
    public void replaceRepository(TechFixRepository repository) {
        getContainer().replaceRepository(repository);
    }
}
