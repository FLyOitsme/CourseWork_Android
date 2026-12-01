package ru.techfix.mobile.ui.requests;

import android.os.Bundle;
import android.content.res.ColorStateList;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.color.MaterialColors;

import ru.techfix.mobile.R;
import ru.techfix.mobile.data.RepairOrder;

/** Общие правила форматирования и отображения заказов на экранах заявок. */
public final class OrderViews {

    /** Короткая подпись для UUID в списке. В навигации и деталях используется полный номер. */
    public static String displayNumber(String id) {
        if (id != null && id.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
            return "№ " + id.substring(0, 8) + "…";
        }
        return id;
    }

    /**
     * Запрещает создание экземпляра класса со статическими функциями отображения заказов.
     */
    private OrderViews() {}

    /**
     * Добавляет полную строку заказа в контейнер и подключает открытие подробностей.
     * Цвет статуса вычисляется по проценту завершения ремонта.
     * @param fragment фрагмент, предоставляющий контекст и навигацию
     * @param parent контейнер для новой строки
     * @param order отображаемый заказ
     */
    public static void addRow(Fragment fragment, LinearLayout parent, RepairOrder order) {
        View row = LayoutInflater.from(fragment.requireContext())
                .inflate(R.layout.view_order_row, parent, false);
        ((TextView) row.findViewById(R.id.device)).setText(order.device);
        ((TextView) row.findViewById(R.id.problem)).setText(order.problem);
        ((TextView) row.findViewById(R.id.orderId)).setText(displayNumber(order.id));
        TextView status = row.findViewById(R.id.status);
        status.setText("●  " + order.status);
        status.setTextColor(statusColor(fragment.requireContext(), order));
        ((TextView) row.findViewById(R.id.price)).setText(order.price);
        row.setOnClickListener(view -> openDetails(fragment, order));
        parent.addView(row);
    }

    /**
     * Добавляет компактную строку заказа в контейнер и подключает открытие подробностей.
     * Цвет статуса вычисляется по проценту завершения ремонта.
     * @param fragment фрагмент, предоставляющий контекст и навигацию
     * @param parent контейнер для новой строки
     * @param order отображаемый заказ
     */
    public static void addCompactRow(Fragment fragment, LinearLayout parent, RepairOrder order) {
        View row = LayoutInflater.from(fragment.requireContext())
                .inflate(R.layout.view_compact_order, parent, false);
        ((TextView) row.findViewById(R.id.device)).setText(order.device);
        ((TextView) row.findViewById(R.id.problem)).setText(order.problem);
        ((TextView) row.findViewById(R.id.orderId)).setText(displayNumber(order.id));
        int color = statusColor(fragment.requireContext(), order);
        row.findViewById(R.id.statusDot).setBackgroundTintList(ColorStateList.valueOf(color));
        TextView status = row.findViewById(R.id.status);
        status.setText(order.status);
        status.setTextColor(color);
        row.setOnClickListener(view -> openDetails(fragment, order));
        parent.addView(row);
    }

    /**
     * Открывает экран подробностей выбранного заказа, передавая его номер через аргументы навигации.
     * @param fragment исходный фрагмент
     * @param order заказ, подробности которого нужно показать
     */
    public static void openDetails(Fragment fragment, RepairOrder order) {
        Bundle args = new Bundle();
        args.putString("orderId", order.id);
        NavHostFragment.findNavController(fragment).navigate(R.id.orderDetailsFragment, args);
    }

    /**
     * Выбирает цвет статуса по проценту выполнения заказа.
     * Полное выполнение обозначается цветом готовности, прогресс ниже 50 % — цветом диагностики, остальное — акцентным.
     * @param order заказ с текущим процентом прогресса
     * @param context контекст для получения цветов текущей темы
     * @return цвет статуса из темы Material 3
     */
    public static int statusColor(Context context, RepairOrder order) {
        int attribute = order.progress == 100
                ? com.google.android.material.R.attr.colorTertiary
                : order.progress < 50
                ? com.google.android.material.R.attr.colorSecondary
                : com.google.android.material.R.attr.colorPrimary;
        return MaterialColors.getColor(context, attribute, "OrderViews");
    }
}
