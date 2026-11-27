package ru.techfix.mobile.ui.services;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Locale;
import java.util.List;

import ru.techfix.mobile.R;
import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.data.ApiTechFixRepository;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.data.TechFixRepository;
import ru.techfix.mobile.databinding.FragmentScrollBinding;
import ru.techfix.mobile.databinding.ViewServiceCategoryBinding;
import ru.techfix.mobile.databinding.ViewServiceRowBinding;
import ru.techfix.mobile.ui.common.SimpleTextWatcher;

/** Каталог услуг с поиском и раскрывающимися категориями. */
public class ServicesFragment extends Fragment {
    private static final String[] CATEGORIES = {
            "Ноутбуки", "Смартфоны", "ПК / Комплектующие"
    };
    private static final String[][] SERVICES = {
            {"Диагностика|1 ч|от 1 500 ₽", "Замена аккумулятора|1–2 ч|от 4 200 ₽",
                    "Чистка системы охлаждения|2 ч|от 2 500 ₽"},
            {"Замена дисплея|1–2 ч|от 2 500 ₽", "Замена аккумулятора|30 мин|от 1 200 ₽",
                    "Замена стекла|1 ч|от 800 ₽", "Ремонт разъёма|1 ч|от 900 ₽"},
            {"Диагностика|1 ч|от 1 500 ₽", "Сборка ПК|1 день|от 3 000 ₽",
                    "Замена комплектующих|1–2 ч|от 1 000 ₽"}
    };

    private FragmentScrollBinding binding;
    private EditText search;
    private LinearLayout results;
    private int expanded = 1;
    private boolean remote;
    private boolean remoteError;
    private List<Models.Service> remoteServices = List.of();

    /**
     * Создаёт прокручиваемый контейнер каталога.
     * @param inflater загрузчик разметки
     * @param container родительский контейнер
     * @param state сохранённое состояние
     * @return корневое представление
     */
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle state) {
        binding = FragmentScrollBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    /**
     * Размещает поиск, каталог услуг и кнопку записи.
     * @param view корневое представление
     * @param state сохранённое состояние
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        LinearLayout content = binding.container;
        content.setPadding(content.getPaddingLeft(), dp(3),
                content.getPaddingRight(), content.getPaddingBottom());
        binding.title.setText(R.string.services_title);
        binding.title.setTextSize(20);
        LinearLayout.LayoutParams titleLayout =
                (LinearLayout.LayoutParams) binding.title.getLayoutParams();
        titleLayout.bottomMargin = dp(6);
        binding.title.setLayoutParams(titleLayout);

        TextView subtitle = new TextView(requireContext());
        subtitle.setText(R.string.services_subtitle);
        subtitle.setTextSize(15);
        subtitle.setTextColor(MaterialColors.getColor(requireContext(),
                com.google.android.material.R.attr.colorOnSurfaceVariant, "ServicesFragment"));
        content.addView(subtitle);

        TextInputLayout searchField = new TextInputLayout(requireContext());
        searchField.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        searchField.setHint(R.string.services_search_hint);
        searchField.setEndIconMode(TextInputLayout.END_ICON_CLEAR_TEXT);
        search = new TextInputEditText(searchField.getContext());
        search.setSingleLine(true);
        search.setTextSize(15);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        searchField.addView(search, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams searchLayout = new LinearLayout.LayoutParams(-1, -2);
        searchLayout.topMargin = dp(15);
        content.addView(searchField, searchLayout);

        results = new LinearLayout(requireContext());
        results.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams resultsLayout = new LinearLayout.LayoutParams(-1, -2);
        resultsLayout.topMargin = dp(9);
        content.addView(results, resultsLayout);

        TextView hint = new TextView(requireContext());
        hint.setText(R.string.services_not_found);
        hint.setTextSize(14);
        hint.setTextColor(MaterialColors.getColor(requireContext(),
                com.google.android.material.R.attr.colorOnSurfaceVariant, "ServicesFragment"));
        hint.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams hintLayout = new LinearLayout.LayoutParams(-1, -2);
        hintLayout.topMargin = dp(28);
        content.addView(hint, hintLayout);

        MaterialButton diagnosis = new MaterialButton(requireContext());
        diagnosis.setText(R.string.services_diagnosis);
        LinearLayout.LayoutParams buttonLayout = new LinearLayout.LayoutParams(-1, -2);
        buttonLayout.topMargin = dp(12);
        content.addView(diagnosis, buttonLayout);
        diagnosis.setOnClickListener(ignored ->
                NavHostFragment.findNavController(this).navigate(R.id.bookingFragment));

        search.addTextChangedListener(new SimpleTextWatcher(text ->
                renderCategories(text.toString().trim().toLowerCase(Locale.ROOT))));
        TechFixRepository repository = ((TechFixApplication) requireActivity().getApplication())
                .getContainer().getRepository();
        remote = repository instanceof ApiTechFixRepository;
        if (remote) {
            TextView loading = new TextView(requireContext());
            loading.setText(R.string.api_loading);
            results.addView(loading);
            android.app.Activity activity = requireActivity();
            repository.getServices().whenComplete((services, error) -> activity.runOnUiThread(() -> {
                if (binding == null) return;
                remoteError = error != null;
                if (!remoteError) remoteServices = services;
                renderCategories(search.getText().toString().trim().toLowerCase(Locale.ROOT));
            }));
        } else renderCategories("");
    }

    /**
     * Обновляет категории и строки услуг при раскрытии и поиске.
     * @param query запрос в нижнем регистре
     */
    private void renderCategories(String query) {
        results.removeAllViews();
        if (remote) {
            if (remoteError) {
                TextView error = new TextView(requireContext());
                error.setText(R.string.api_load_error);
                results.addView(error);
            } else {
                for (Models.Service service : remoteServices) {
                    if (service.name.toLowerCase(Locale.ROOT).contains(query))
                        addService(service.name, service.description,
                                getString(R.string.services_price_from, service.priceFrom));
                }
            }
            return;
        }
        for (int i = 0; i < CATEGORIES.length; i++) {
            int category = i;
            boolean open = !query.isEmpty() || expanded == i;
            ViewServiceCategoryBinding header = ViewServiceCategoryBinding.inflate(
                    getLayoutInflater(), results, false);
            header.title.setText(CATEGORIES[i]);
            header.expand.setText(open ? "−" : "+");
            header.header.setOnClickListener(ignored -> {
                expanded = expanded == category ? -1 : category;
                renderCategories(search.getText().toString().trim().toLowerCase(Locale.ROOT));
            });
            results.addView(header.getRoot());
            if (!open) continue;

            for (String entry : SERVICES[i]) {
                String[] parts = entry.split("\\|");
                if (!query.isEmpty() && !parts[0].toLowerCase(Locale.ROOT).contains(query)) {
                    continue;
                }
                addService(parts[0], parts[1], parts[2]);
            }
        }
    }

    /** Добавляет один компонент услуги из XML в список. */
    private void addService(String name, String duration, String price) {
        ViewServiceRowBinding row = ViewServiceRowBinding.inflate(getLayoutInflater(), results, false);
        row.name.setText(name);
        row.duration.setText(duration);
        row.price.setText(price);
        results.addView(row.getRoot());
    }

    /** Переводит dp в пиксели текущего экрана. */
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Освобождает ссылки на представления каталога. */
    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
        search = null;
        results = null;
    }
}
