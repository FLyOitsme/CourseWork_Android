package ru.techfix.mobile.ui.requests;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.R;
import ru.techfix.mobile.data.RepairOrder;
import ru.techfix.mobile.databinding.FragmentScrollBinding;

/** Список текущих и завершённых заказов. */
public class RequestsFragment extends Fragment {
    private FragmentScrollBinding binding;

    /**
     * Создаёт стандартную прокручиваемую область списка.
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
     * Заполняет список заказами из каталога.
     * @param view корневое представление
     * @param state сохранённое состояние
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        int left = binding.container.getPaddingLeft();
        int right = binding.container.getPaddingRight();
        int bottom = binding.container.getPaddingBottom();
        int top = Math.round(10 * getResources().getDisplayMetrics().density);
        binding.container.setPadding(left, top, right, bottom);
        binding.title.setText(R.string.requests_title);
        TextView message = new TextView(requireContext());
        message.setText(R.string.api_loading);
        binding.container.addView(message);
        android.app.Activity activity = requireActivity();
        ((TechFixApplication) requireActivity().getApplication()).getContainer().getRepository()
                .getOrders().whenComplete((orders, error) -> activity.runOnUiThread(() -> {
                    if (binding == null) return;
                    binding.container.removeView(message);
                    if (error != null || orders == null || orders.isEmpty()) {
                        message.setText(error == null ? R.string.api_empty_orders : R.string.api_load_error);
                        binding.container.addView(message);
                    } else {
                        for (RepairOrder order : orders) OrderViews.addRow(this, binding.container, order);
                    }
                }));
    }

    /** Освобождает привязку после уничтожения представления. */
    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
