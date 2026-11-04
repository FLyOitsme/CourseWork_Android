package ru.techfix.mobile.ui.home;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;

import ru.techfix.mobile.R;
import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.data.ApiTechFixRepository;
import ru.techfix.mobile.data.OrderCatalog;
import ru.techfix.mobile.data.RepairOrder;
import ru.techfix.mobile.data.TechFixRepository;
import ru.techfix.mobile.databinding.FragmentScrollBinding;
import ru.techfix.mobile.ui.requests.OrderViews;

/** Главный экран с активным ремонтом и остальными заказами. */
public class HomeFragment extends Fragment {
    private FragmentScrollBinding binding;

    /**
     * Создаёт прокручиваемую область главного экрана.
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
     * Показывает активный ремонт, кнопку записи и другие заказы.
     * @param view корневое представление
     * @param state сохранённое состояние
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        TechFixRepository repository = ((TechFixApplication) requireActivity().getApplication())
                .getContainer().getRepository();
        if (repository instanceof ApiTechFixRepository) {
            renderApiHome(repository);
            return;
        }
        binding.title.setText(R.string.home_greeting_demo);
        LinearLayout content = binding.container;
        label(content, R.string.home_active_demo, 15,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0);

        RepairOrder active = OrderCatalog.ORDERS.get(0);
        View card = getLayoutInflater().inflate(R.layout.view_active_order, content, false);
        ((TextView) card.findViewById(R.id.device)).setText(active.device);
        ((TextView) card.findViewById(R.id.problem)).setText(R.string.home_magsafe);
        ((TextView) card.findViewById(R.id.status)).setText("●  " + active.status);
        ((TextView) card.findViewById(R.id.orderId)).setText(active.id);
        ((ProgressBar) card.findViewById(R.id.progress)).setProgress(active.progress);
        card.setOnClickListener(ignored -> OrderViews.openDetails(this, active));
        LinearLayout.LayoutParams cardLayout = (LinearLayout.LayoutParams) card.getLayoutParams();
        cardLayout.topMargin = dp(18);
        content.addView(card, cardLayout);

        MaterialButton booking = new MaterialButton(requireContext());
        booking.setText(R.string.home_book_repair);
        LinearLayout.LayoutParams buttonLayout = new LinearLayout.LayoutParams(-1, dp(48));
        buttonLayout.topMargin = dp(20);
        content.addView(booking, buttonLayout);
        booking.setOnClickListener(ignored ->
                NavHostFragment.findNavController(this).navigate(R.id.bookingFragment));

        label(content, R.string.home_other_orders, 19,
                com.google.android.material.R.attr.colorOnSurface, 38);
        LinearLayout orders = new LinearLayout(requireContext());
        orders.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ordersLayout = new LinearLayout.LayoutParams(-1, -2);
        ordersLayout.topMargin = dp(10);
        content.addView(orders, ordersLayout);
        for (RepairOrder order : OrderCatalog.all()) {
            if (!order.id.equals(active.id)) OrderViews.addCompactRow(this, orders, order);
        }

        label(content, R.string.home_promo_title, 16,
                com.google.android.material.R.attr.colorOnSurface, 35);
        label(content, R.string.home_promo_subtitle, 14,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 6);
    }

    /** Загружает главную страницу из подключённого API. */
    private void renderApiHome(TechFixRepository repository) {
        LinearLayout content = binding.container;
        android.app.Activity activity = requireActivity();
        TextView message = new TextView(requireContext());
        message.setText(R.string.api_loading);
        content.addView(message);
        repository.getUser().whenComplete((user, error) -> activity.runOnUiThread(() -> {
            if (binding != null && error == null)
                binding.title.setText(getString(R.string.home_greeting, user.name.split(" ")[0]));
        }));
        MaterialButton booking = new MaterialButton(requireContext());
        booking.setText(R.string.home_book_repair);
        content.addView(booking);
        booking.setOnClickListener(ignored ->
                NavHostFragment.findNavController(this).navigate(R.id.bookingFragment));
        repository.getOrders().whenComplete((orders, error) -> activity.runOnUiThread(() -> {
            if (binding == null) return;
            content.removeView(message);
            if (error != null || orders == null || orders.isEmpty()) {
                message.setText(error == null ? R.string.api_empty_orders : R.string.api_load_error);
                content.addView(message, 0);
                return;
            }
            RepairOrder latest = orders.get(0);
            View card = getLayoutInflater().inflate(R.layout.view_active_order, content, false);
            ((TextView) card.findViewById(R.id.device)).setText(latest.device);
            ((TextView) card.findViewById(R.id.problem)).setText(latest.problem);
            ((TextView) card.findViewById(R.id.status)).setText("●  " + latest.status);
            ((TextView) card.findViewById(R.id.orderId)).setText(latest.id);
            ((ProgressBar) card.findViewById(R.id.progress)).setProgress(latest.progress);
            card.setOnClickListener(ignored -> OrderViews.openDetails(this, latest));
            content.addView(card, 0);
            if (orders.size() > 1) {
                label(content, R.string.home_other_orders, 19,
                        com.google.android.material.R.attr.colorOnSurface, 32);
                for (int i = 1; i < orders.size(); i++)
                    OrderViews.addCompactRow(this, content, orders.get(i));
            }
        }));
    }

    /** Добавляет текстовую строку с отступом и размером из ресурсов. */
    private void label(LinearLayout parent, int text, int size, int color, int top) {
        TextView label = new TextView(requireContext());
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(MaterialColors.getColor(requireContext(), color, "HomeFragment"));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(top);
        parent.addView(label, layout);
    }

    /** Переводит dp в пиксели текущего экрана. */
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Освобождает привязку после уничтожения представления. */
    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
