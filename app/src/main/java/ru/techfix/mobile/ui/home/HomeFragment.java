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
        View card = activeCard(content, active, getString(R.string.home_magsafe));
        LinearLayout.LayoutParams cardLayout = (LinearLayout.LayoutParams) card.getLayoutParams();
        cardLayout.topMargin = dp(18);
        content.addView(card, cardLayout);

        addBookingButton(content);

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
        binding.title.setText(R.string.home_title);
        TextView message = new TextView(requireContext());
        message.setText(R.string.api_loading);
        content.addView(message);
        repository.getUser().whenComplete((user, error) -> activity.runOnUiThread(() -> {
            if (binding != null && binding.container == content && error == null)
                binding.title.setText(getString(R.string.home_greeting, user.name.split(" ")[0]));
        }));
        addBookingButton(content);
        repository.getOrders().whenComplete((orders, error) -> activity.runOnUiThread(() -> {
            if (binding == null || binding.container != content) return;
            if (error != null || orders == null || orders.isEmpty()) {
                message.setText(error == null ? R.string.api_empty_orders : R.string.api_load_error);
                return;
            }
            RepairOrder latest = orders.get(0);
            View card = activeCard(content, latest, latest.problem);
            int position = content.indexOfChild(message);
            content.removeViewAt(position);
            content.addView(card, position);
            if (orders.size() > 1) {
                label(content, R.string.home_other_orders, 19,
                        com.google.android.material.R.attr.colorOnSurface, 32);
                for (int i = 1; i < orders.size(); i++)
                    OrderViews.addCompactRow(this, content, orders.get(i));
            }
        }));
    }

    /** Заполняет карточку ремонта и связывает её с полным номером заказа. */
    private View activeCard(LinearLayout content, RepairOrder order, String problem) {
        View card = getLayoutInflater().inflate(R.layout.view_active_order, content, false);
        ((TextView) card.findViewById(R.id.device)).setText(order.device);
        ((TextView) card.findViewById(R.id.problem)).setText(problem);
        ((TextView) card.findViewById(R.id.status)).setText("●  " + order.status);
        ((TextView) card.findViewById(R.id.orderId)).setText(OrderViews.displayNumber(order.id));
        ((ProgressBar) card.findViewById(R.id.progress)).setProgress(order.progress);
        card.setOnClickListener(ignored -> OrderViews.openDetails(this, order));
        return card;
    }

    /** Добавляет кнопку записи под текущим заказом или сообщением о загрузке. */
    private void addBookingButton(LinearLayout content) {
        MaterialButton booking = new MaterialButton(requireContext());
        booking.setText(R.string.home_book_repair);
        LinearLayout.LayoutParams buttonLayout = new LinearLayout.LayoutParams(-1, -2);
        buttonLayout.topMargin = dp(16);
        content.addView(booking, buttonLayout);
        booking.setOnClickListener(ignored ->
                NavHostFragment.findNavController(this).navigate(R.id.bookingFragment));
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
