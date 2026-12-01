package ru.techfix.mobile.ui.booking;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.navigation.NavOptions;
import androidx.navigation.fragment.NavHostFragment;
import ru.techfix.mobile.R;
import ru.techfix.mobile.databinding.FragmentBookingSuccessBinding;

/** Показывает подтверждение после успешного создания заявки. */
public class BookingSuccessFragment extends androidx.fragment.app.Fragment {

    private FragmentBookingSuccessBinding binding;

    /**
     * Создаёт представление подтверждения записи из XML и сохраняет привязку {@link FragmentBookingSuccessBinding}.
     * @param inflater загрузчик XML-разметки
     * @param container родительское представление или {@code null}
     * @param state сохранённое состояние фрагмента или {@code null}
     * @return корневое представление экрана
     */
    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater,
            @Nullable ViewGroup container, @Nullable Bundle state) {
        binding = FragmentBookingSuccessBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    /**
     * Показывает дату, время и филиал подтверждённой записи из аргументов навигации.
     * При отсутствии аргументов использует пустые строки; кнопка возвращает на главный экран.
     * @param view корневое представление подтверждения
     * @param state сохранённое состояние фрагмента или {@code null}
     */
    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        Bundle args = getArguments();
        String date = args == null ? "" : args.getString("date", "");
        String time = args == null ? "" : args.getString("time", "");
        String branch = args == null ? "" : args.getString("branch", "");
        binding.body.setText(getString(R.string.booking_confirmed_body, date, time));
        binding.details.setText(getString(R.string.booking_details, branch, date, time));
        binding.home.setOnClickListener(ignored -> {
            NavOptions options = new NavOptions.Builder().setPopUpTo(R.id.nav_graph, false).build();
            NavHostFragment.findNavController(this).navigate(R.id.homeFragment, null, options);
        });
    }

    /**
     * Освобождает ссылку на привязку разметки подтверждения записи после уничтожения View.
     * Это предотвращает удержание старого представления при повторном создании экрана.
     */
    @Override public void onDestroyView() { super.onDestroyView(); binding = null; }
}
