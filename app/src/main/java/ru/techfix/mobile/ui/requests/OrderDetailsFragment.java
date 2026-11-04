package ru.techfix.mobile.ui.requests;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import ru.techfix.mobile.R;
import ru.techfix.mobile.R;
import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.data.ApiTechFixRepository;
import ru.techfix.mobile.data.RepairOrder;
import ru.techfix.mobile.data.TechFixRepository;
import ru.techfix.mobile.databinding.FragmentScrollBinding;
import ru.techfix.mobile.databinding.ViewHistoryRowBinding;
import ru.techfix.mobile.databinding.ViewOrderHeadingBinding;
import ru.techfix.mobile.databinding.ViewOrderProgressBinding;
import ru.techfix.mobile.databinding.ViewOrderSummaryBinding;

/** Подробности ремонта и хронология выполненных работ. */
public class OrderDetailsFragment extends Fragment {
    private FragmentScrollBinding binding;

    /**
     * Создаёт представление подробностей заказа из XML и сохраняет привязку {@link FragmentScrollBinding}.
     * @param inflater загрузчик XML-разметки
     * @param container родительское представление или {@code null}
     * @param state сохранённое состояние фрагмента или {@code null}
     * @return корневое представление экрана
     */
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent,
            @Nullable Bundle state) {
        binding = FragmentScrollBinding.inflate(inflater, parent, false);
        return binding.getRoot();
    }

    /**
     * Находит заказ по аргументу навигации и строит карточки статуса, прогресса и истории.
     * Если номер не найден, каталог возвращает первый демонстрационный заказ.
     * @param view корневое представление экрана
     * @param state сохранённое состояние фрагмента или {@code null}
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        String id = requireArguments().getString("orderId", "REP-2847");
        binding.title.setText(R.string.api_loading);
        android.app.Activity activity = requireActivity();
        TechFixRepository repository = ((TechFixApplication) requireActivity().getApplication())
                .getContainer().getRepository();
        repository.getOrder(id).whenComplete((order, error) -> activity.runOnUiThread(() -> {
            if (binding == null) return;
            if (error != null || order == null) binding.title.setText(R.string.api_load_error);
            else renderOrder(order, repository instanceof ApiTechFixRepository);
        }));
    }

    /** Заполняет подробности заказа и его историю после загрузки. */
    private void renderOrder(RepairOrder order, boolean fromApi) {
        LinearLayout content = binding.container;
        content.setPadding(content.getPaddingLeft(), 0,
                content.getPaddingRight(), content.getPaddingBottom());

        binding.title.setText(order.device);
        binding.title.setTextSize(18);
        binding.title.setPadding(dp(22), 0, 0, 0);
        LinearLayout.LayoutParams titleLayout =
                (LinearLayout.LayoutParams) binding.title.getLayoutParams();
        titleLayout.bottomMargin = dp(6);
        binding.title.setLayoutParams(titleLayout);

        ViewOrderHeadingBinding heading = ViewOrderHeadingBinding.inflate(
                getLayoutInflater(), content, false);
        heading.orderId.setText(order.id);
        heading.getRoot().setOnClickListener(ignored ->
                NavHostFragment.findNavController(this).popBackStack());
        content.addView(heading.getRoot(), 0);

        ViewOrderSummaryBinding summary = ViewOrderSummaryBinding.inflate(
                getLayoutInflater(), content, false);
        summary.status.setText("●  " + order.status);
        summary.status.setTextColor(OrderViews.statusColor(requireContext(), order));
        summary.master.setText(getString(R.string.order_master, order.master));
        summary.received.setText(order.received);
        summary.ready.setText(order.ready);
        summary.price.setText(order.price);
        summary.progressText.setText(order.progress + "%");
        content.addView(summary.getRoot());

        ViewOrderProgressBinding progress = ViewOrderProgressBinding.inflate(
                getLayoutInflater(), content, false);
        progress.problem.setText(order.problem);
        progress.progressValue.setText(order.progress + "%");
        progress.progressValue.setTextColor(OrderViews.statusColor(requireContext(), order));
        progress.progress.setProgress(order.progress);
        content.addView(progress.getRoot());

        if (fromApi) {
            history("Заявка создана", order.received, true, 37);
            if (order.progress > 0) history(order.status, order.ready, true, 10);
            return;
        }

        if (order.progress == 0) {
            history("Запись подтверждена", "Ожидаем вас " + order.ready, true, 37);
            return;
        }
        history("Принято в работу", "20 сент, 11:32", true, 37);
        history("Диагностика завершена", "20 сент, 14:15", true, 10);
        history("Заказаны запчасти", "21 сент, 09:00", order.progress > 20, 10);
        history("Ремонт", order.progress == 100 ? "Завершён" : "в процессе",
                order.progress >= 65, 10);
        history("Тестирование", "—", order.progress == 100, 10);
        history("Готово к выдаче", "—", order.progress == 100, 10);
    }

    /**
     * Добавляет строку истории с цветом и маркером выполненного либо будущего этапа.
     * @param title название этапа
     * @param date дата или пояснение этапа
     * @param done признак завершённого этапа
     * @param top верхний отступ строки в dp
     */
    private void history(String title, String date, boolean done, int top) {
        ViewHistoryRowBinding row = ViewHistoryRowBinding.inflate(
                getLayoutInflater(), binding.container, false);
        row.marker.setText(done ? "✓" : "");
        row.title.setText(title);
        row.title.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                requireContext(), done
                        ? com.google.android.material.R.attr.colorOnSurface
                        : com.google.android.material.R.attr.colorOnSurfaceVariant,
                "OrderDetailsFragment"));
        row.title.setContentDescription(title);
        row.date.setText(date);
        LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) row.getRoot().getLayoutParams();
        layout.topMargin = dp(top);
        binding.container.addView(row.getRoot(), layout);
    }

    /**
     * Переводит отступ из dp в физические пиксели с учётом плотности экрана.
     * @param value отступ в dp
     * @return округлённый отступ в пикселях
     */
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * Освобождает ссылку на привязку разметки подробностей заказа после уничтожения View.
     * Это предотвращает удержание старого представления при повторном создании экрана.
     */
    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
