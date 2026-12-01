package ru.techfix.mobile.ui.booking;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.RadioButton;
import android.widget.Spinner;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.SavedStateViewModelFactory;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.NavOptions;
import androidx.navigation.fragment.NavHostFragment;
import java.util.ArrayList;
import java.util.List;
import ru.techfix.mobile.R;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.databinding.FragmentBookingBinding;
import ru.techfix.mobile.ui.common.SimpleSelect;
import ru.techfix.mobile.ui.common.SimpleTextWatcher;
import ru.techfix.mobile.ui.common.AddDeviceDialog;
import ru.techfix.mobile.vm.BookingState;
import ru.techfix.mobile.vm.BookingViewModel;

/** Экран пошаговой записи на ремонт с сохранением введённых данных. */
public class BookingFragment extends androidx.fragment.app.Fragment {

    private FragmentBookingBinding binding;
    private BookingViewModel viewModel;
    private boolean suppress;
    private boolean spinnersReady;
    private BookingState.Step visibleStep;

    /**
     * Создаёт представление формы записи из XML и сохраняет привязку {@link FragmentBookingBinding}.
     * @param inflater загрузчик XML-разметки
     * @param container родительское представление или {@code null}
     * @param state сохранённое состояние фрагмента или {@code null}
     * @return корневое представление экрана
     */
    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater,
            @Nullable ViewGroup container, @Nullable Bundle state) {
        binding = FragmentBookingBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    /**
     * Настраивает поля мастера записи, обработчики кнопок и наблюдение за состоянием формы.
     * Аргументы навигации используются для предварительного выбора устройства и услуги.
     * @param view корневое представление уже созданной формы
     * @param state сохранённое состояние фрагмента или {@code null}
     */
    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        SavedStateViewModelFactory factory = new SavedStateViewModelFactory(
                requireActivity().getApplication(), this, getArguments());
        viewModel = new ViewModelProvider(this, factory).get(BookingViewModel.class);

        spinnersReady = false;
        if (viewModel.isCatalogReady()) {
            setupSpinners();
            spinnersReady = true;
        }
        setupTimeGroup();
        setupNote();
        Bundle args = getArguments();
        if (args != null) viewModel.prefill(args.getString("deviceId"), args.getString("serviceId"));

        binding.back.setOnClickListener(ignored -> goBack());
        binding.addDevice.setOnClickListener(ignored -> AddDeviceDialog.show(this,
                viewModel::createDevice, created -> {
                    if (binding == null) return;
                    viewModel.addCreatedDevice(created);
                    suppress = true;
                    setupDeviceSpinner();
                    binding.deviceSpinner.setSelection(viewModel.devices().size() - 1);
                    suppress = false;
                    viewModel.selectDevice(created.id);
                }));
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(),
                new OnBackPressedCallback(true) {

                    /**
                     * Обрабатывает системную кнопку «Назад» так же, как кнопку формы.
                     * Переходит на предыдущий шаг либо закрывает экран на первом шаге.
                     */
                    @Override public void handleOnBackPressed() { goBack(); }
                });

        binding.next.setOnClickListener(ignored -> {
            BookingState current = viewModel.getState().getValue();
            if (current == null) return;
            if (current.step == BookingState.Step.TIME) {
                viewModel.confirm(booking -> {
                    Bundle result = new Bundle();
                    result.putString("date", booking.date);
                    result.putString("time", booking.time);
                    result.putString("branch", booking.branch);
                    NavOptions options = new NavOptions.Builder()
                            .setPopUpTo(R.id.bookingFragment, true).build();
                    NavHostFragment.findNavController(this)
                            .navigate(R.id.bookingSuccessFragment, result, options);
                });
            } else {
                viewModel.next();
            }
        });

        viewModel.getState().observe(getViewLifecycleOwner(), value -> {
            if (!spinnersReady && viewModel.isCatalogReady()) {
                setupSpinners();
                spinnersReady = true;
            }
            render(value);
        });
    }

    /**
     * Возвращается на предыдущий шаг мастера; с первого шага извлекает экран из стека навигации.
     */
    private void goBack() {
        if (!viewModel.back()) NavHostFragment.findNavController(this).popBackStack();
    }

    /**
     * Заполняет списки устройств, услуг, филиалов и дат данными ViewModel.
     * Обработчики выбора передают идентификаторы или отображаемые значения в состояние формы.
     */
    private void setupSpinners() {
        setupDeviceSpinner();

        List<String> serviceLabels = new ArrayList<>();
        for (Models.Service service : viewModel.services())
            serviceLabels.add(getString(R.string.booking_service_option, service.name, service.priceFrom));
        binding.serviceSpinner.setAdapter(adapter(serviceLabels));
        binding.serviceSpinner.setOnItemSelectedListener(new SimpleSelect(position -> {
            if (!suppress) viewModel.selectService(viewModel.services().get(position).id);
        }));

        binding.branchSpinner.setAdapter(adapter(viewModel.branches()));
        binding.branchSpinner.setOnItemSelectedListener(new SimpleSelect(position -> {
            if (!suppress) viewModel.setBranch(viewModel.branches().get(position));
        }));
        binding.dateSpinner.setAdapter(adapter(viewModel.dates()));
        binding.dateSpinner.setOnItemSelectedListener(new SimpleSelect(position -> {
            if (!suppress) viewModel.setDate(viewModel.dates().get(position));
        }));
    }

    /** Перестраивает только список устройств, сохраняя выбор услуги и места. */
    private void setupDeviceSpinner() {
        List<String> deviceLabels = new ArrayList<>();
        for (Models.Device device : viewModel.devices())
            deviceLabels.add(device.displayName());
        binding.deviceSpinner.setAdapter(adapter(deviceLabels));
        binding.deviceSpinner.setOnItemSelectedListener(new SimpleSelect(position -> {
            if (!suppress) viewModel.selectDevice(viewModel.devices().get(position).id);
        }));
    }

    /**
     * Создаёт адаптер строк для выпадающего списка с системными макетами элемента и меню.
     * @param values значения в порядке отображения
     * @return настроенный адаптер для Spinner
     */
    private ArrayAdapter<String> adapter(List<String> values) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                R.layout.view_booking_spinner_item, values);
        adapter.setDropDownViewResource(R.layout.view_booking_spinner_item);
        return adapter;
    }

    /**
     * Создаёт отдельную радиокнопку для каждого доступного времени и подключает выбор к ViewModel.
     */
    private void setupTimeGroup() {
        for (String time : viewModel.times()) {
            RadioButton button = (RadioButton) getLayoutInflater().inflate(
                    R.layout.view_booking_time, binding.timeGroup, false);
            button.setId(View.generateViewId()); button.setTag(time); button.setText(time);
            binding.timeGroup.addView(button);
        }
        binding.timeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (suppress) return;
            View selected = group.findViewById(checkedId);
            if (selected != null) viewModel.setTime((String) selected.getTag());
        });
    }

    /**
     * Передаёт изменения текстового комментария в состояние формы, кроме программного обновления интерфейса.
     */
    private void setupNote() {
        binding.note.addTextChangedListener(new SimpleTextWatcher(value -> {
            if (!suppress) viewModel.setNote(value.toString());
        }));
    }

    /**
     * Отображает шаг, заполненные поля, доступность кнопки и итог записи по текущему состоянию.
     * Во время программного выбора элементов подавляет обратные события, чтобы не перезаписывать состояние.
     * @param state снимок состояния мастера записи
     */
    private void render(BookingState state) {
        if (visibleStep != state.step) {
            binding.getRoot().scrollTo(0, 0);
            visibleStep = state.step;
        }
        binding.stepLabel.setText(getString(R.string.booking_step, state.step.ordinal() + 1));
        binding.progress.setProgressCompat((state.step.ordinal() + 1) * 100 / 3, true);
        binding.stepDevice.setVisibility(state.step == BookingState.Step.DEVICE ? View.VISIBLE : View.GONE);
        binding.stepPlace.setVisibility(state.step == BookingState.Step.PLACE ? View.VISIBLE : View.GONE);
        binding.stepTime.setVisibility(state.step == BookingState.Step.TIME ? View.VISIBLE : View.GONE);

        suppress = true;
        select(binding.deviceSpinner, indexOfDevice(state.deviceId));
        select(binding.serviceSpinner, indexOfService(state.serviceId));
        select(binding.branchSpinner, state.branch.isEmpty() ? 0 : viewModel.branches().indexOf(state.branch));
        select(binding.dateSpinner, state.date.isEmpty() ? 0 : viewModel.dates().indexOf(state.date));
        if (!binding.note.getText().toString().equals(state.note)) {
            binding.note.setText(state.note);
            binding.note.setSelection(binding.note.length());
        }
        if (state.time != null) {
            for (int i = 0; i < binding.timeGroup.getChildCount(); i++) {
                View child = binding.timeGroup.getChildAt(i);
                if (state.time.equals(child.getTag())) ((RadioButton) child).setChecked(true);
            }
        }
        suppress = false;

        boolean enabled = switch (state.step) {
            case DEVICE -> state.canGoNextFromDevice();
            case PLACE -> state.canGoNextFromPlace();
            case TIME -> state.canConfirm() && !state.submitting;
        };
        binding.next.setEnabled(enabled && viewModel.isCatalogReady());
        binding.addDevice.setEnabled(viewModel.isCatalogReady());
        binding.error.setVisibility(state.error != null || !viewModel.isCatalogReady()
                ? View.VISIBLE : View.GONE);
        binding.error.setText(state.error != null ? state.error : getString(R.string.api_loading));
        binding.next.setText(switch (state.step) {
            case DEVICE -> getString(R.string.booking_next);
            case PLACE -> getString(R.string.booking_pick_time);
            case TIME -> state.submitting ? getString(R.string.booking_submitting) : getString(R.string.booking_confirm);
        });

        if (state.step == BookingState.Step.TIME) {
            Models.Device device = findDevice(state.deviceId);
            Models.Service service = findService(state.serviceId);
            binding.summary.setText((device == null ? "—" : device.model) + "\n"
                    + (service == null ? "—" : service.name) + "\n"
                    + state.branch + "\n" + state.date + " \u00B7 "
                    + (state.time == null ? getString(R.string.booking_time_hint) : state.time));
        }
    }

    /**
     * Переключает элемент выпадающего списка только при допустимой и новой позиции.
     * @param spinner обновляемый список
     * @param position индекс элемента; отрицательное значение игнорируется
     */
    private void select(Spinner spinner, int position) {
        if (position >= 0 && spinner.getSelectedItemPosition() != position) spinner.setSelection(position);
    }

    /**
     * Ищет позицию устройства в загруженном каталоге устройств по идентификатору.
     * @param id искомый идентификатор или {@code null}
     * @return индекс элемента либо -1, если совпадения нет
     */
    private int indexOfDevice(String id) {
        for (int i = 0; i < viewModel.devices().size(); i++)
            if (viewModel.devices().get(i).id.equals(id)) return i;
        return -1;
    }

    /**
     * Ищет позицию услуги в загруженном каталоге услуг по идентификатору.
     * @param id искомый идентификатор или {@code null}
     * @return индекс элемента либо -1, если совпадения нет
     */
    private int indexOfService(String id) {
        for (int i = 0; i < viewModel.services().size(); i++)
            if (viewModel.services().get(i).id.equals(id)) return i;
        return -1;
    }

    /**
     * Находит устройство в загруженном каталоге по идентификатору.
     * @param id искомый идентификатор или {@code null}
     * @return найденный элемент либо {@code null}
     */
    private Models.Device findDevice(String id) {
        for (Models.Device device : viewModel.devices()) if (device.id.equals(id)) return device;
        return null;
    }

    /**
     * Находит услугу в загруженном каталоге по идентификатору.
     * @param id искомый идентификатор или {@code null}
     * @return найденный элемент либо {@code null}
     */
    private Models.Service findService(String id) {
        for (Models.Service service : viewModel.services()) if (service.id.equals(id)) return service;
        return null;
    }

    /**
     * Освобождает ссылку на привязку разметки формы записи после уничтожения View.
     * Это предотвращает удержание старого представления при повторном создании экрана.
     */
    @Override public void onDestroyView() { super.onDestroyView(); binding = null; }
}
