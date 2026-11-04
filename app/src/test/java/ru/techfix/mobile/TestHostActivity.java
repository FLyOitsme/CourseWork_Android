package ru.techfix.mobile;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;

/**
 * Минимальная хост-активити для Robolectric-тестов экранов.
 *
 * <p>Заменяет {@code FragmentScenario.launchInContainer()}. Тот использует
 * артефакт {@code androidx.fragment:fragment-testing-manifest}, в чьём
 * {@code classes.jar} отсутствует класс
 * {@code androidx.fragment.testing.manifest.R}; Robolectric не может его
 * загрузить, и тест падает с {@link NoClassDefFoundError}. Собственная
 * активити обходит это ограничение и не требует дополнительных тестовых
 * зависимостей.
 *
 * <p>Наследует {@link AppCompatActivity}, чтобы контекст, тема и
 * {@code FragmentManager} совпадали с реальным приложением.
 *
 * <p>Использование в тесте:
 * <pre>{@code
 * ActivityController<TestHostActivity> controller = TestHostActivity.launch();
 * HomeFragment fragment = TestHostActivity.show(controller.get(), new HomeFragment());
 * // ... проверки ...
 * controller.close();
 * }</pre>
 */
public class TestHostActivity extends AppCompatActivity {

    /**
     * Запускает тестовую активити без собственной разметки: контейнером служит {@code android.R.id.content}.
     * @param savedInstanceState сохранённое состояние или {@code null}
     */
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Собственный layout не нужен: контейнером служит android.R.id.content.
    }

    /**
     * Помещает фрагмент в контейнер хост-активити и синхронно завершает транзакцию.
     * Если аргументы переданы, они устанавливаются до создания представления.
     * @param activity запущенная хост-активити
     * @param fragment фрагмент для отображения
     * @param args аргументы фрагмента или {@code null}
     * @param <F> тип фрагмента
     * @return тот же экземпляр фрагмента после создания его представления
     */
    public static <F extends Fragment> F show(AppCompatActivity activity, F fragment, Bundle args) {
        if (args != null) fragment.setArguments(args);
        activity.getSupportFragmentManager()
                .beginTransaction()
                .replace(android.R.id.content, fragment)
                .commitNow();
        return fragment;
    }

    /**
     * Помещает фрагмент без аргументов в контейнер хост-активити.
     * Транзакция завершается синхронно, поэтому представление доступно сразу после возврата.
     * @param activity запущенная хост-активити
     * @param fragment фрагмент для отображения
     * @param <F> тип фрагмента
     * @return тот же экземпляр фрагмента после создания его представления
     */
    public static <F extends Fragment> F show(AppCompatActivity activity, F fragment) {
        return show(activity, fragment, null);
    }

    /**
     * Создаёт и переводит хост-активити в состояние RESUMED через Robolectric.
     * @return контроллер активити для теста и последующего закрытия
     */
    public static ActivityController<TestHostActivity> launch() {
        return Robolectric.buildActivity(TestHostActivity.class).setup();
    }
}
