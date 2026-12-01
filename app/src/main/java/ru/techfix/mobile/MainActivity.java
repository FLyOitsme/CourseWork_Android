package ru.techfix.mobile;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.TimeUnit;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.navigation.ui.NavigationUI;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.navigation.NavigationBarView;
import ru.techfix.mobile.databinding.ActivityMainBinding;

/** Главная Activity с навигацией между пользовательскими разделами TechFix. */
public class MainActivity extends AppCompatActivity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable checkOrders = new Runnable() {
        /** Обновляет уведомления, пока пользователь работает с приложением. */
        @Override public void run() {
            ((TechFixApplication) getApplication()).notifications().refresh();
            handler.postDelayed(this, TimeUnit.SECONDS.toMillis(30));
        }
    };

    /** Проверяет накопившиеся изменения сразу при возвращении в приложение. */
    @Override protected void onStart() {
        super.onStart();
        checkOrders.run();
    }

    /** Передаёт фоновые проверки системному планировщику. */
    @Override protected void onStop() {
        handler.removeCallbacks(checkOrders);
        super.onStop();
    }

    /**
     * Создаёт главный экран приложения и связывает нижнюю панель с графом навигации.
     * Системные отступы применяются к корневой разметке, чтобы содержимое не перекрывалось системными панелями.
     * @param savedInstanceState состояние активности после пересоздания или {@code null} при первом запуске
     * @throws IllegalStateException если в разметке отсутствует навигационный хост
     */
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityMainBinding binding = ActivityMainBinding.inflate(getLayoutInflater());
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (view, insets) -> {
            Insets safeArea = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        NavHostFragment host = (NavHostFragment) getSupportFragmentManager().findFragmentById(R.id.nav_host);
        if (host == null) throw new IllegalStateException(getString(R.string.nav_host_missing));
        NavController navController = host.getNavController();
        NavigationUI.setupWithNavController(binding.bottomNav, navController);
        binding.bottomNav.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) updateNavigationLabels(binding.bottomNav);
        });
    }

    /** На тесной панели оставляет подпись выбранного раздела и все пять кнопок. */
    private void updateNavigationLabels(BottomNavigationView nav) {
        TextView label = new TextView(this);
        label.setTextAppearance(nav.getItemTextAppearanceActive());
        int count = nav.getMenu().size();
        float widest = 0;
        for (int i = 0; i < count; i++) {
            String title = nav.getMenu().getItem(i).getTitle().toString();
            widest = Math.max(widest, label.getPaint().measureText(title));
        }
        float gap = 8 * getResources().getDisplayMetrics().density;
        int available = nav.getWidth() - nav.getPaddingLeft() - nav.getPaddingRight();
        nav.setLabelVisibilityMode((widest + gap) * count > available
                ? NavigationBarView.LABEL_VISIBILITY_SELECTED : NavigationBarView.LABEL_VISIBILITY_LABELED);
    }
}
