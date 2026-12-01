package ru.techfix.mobile.ui.profile;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.List;
import ru.techfix.mobile.ui.common.AddDeviceDialog;

import ru.techfix.mobile.AppTheme;
import ru.techfix.mobile.notifications.OrderNotifications;
import ru.techfix.mobile.R;
import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.data.ApiTechFixRepository;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.data.TechFixRepository;
import ru.techfix.mobile.databinding.FragmentScrollBinding;
import ru.techfix.mobile.databinding.ViewProfileItemBinding;
import ru.techfix.mobile.databinding.ViewProfileVisitsBinding;

/** Профиль клиента с контактами и сведениями о мастерской. */
public class ProfileFragment extends Fragment {
    private static final String WEEK_EXPANDED = "week_expanded";
    private FragmentScrollBinding binding;
    private ProfileSchedule schedule;
    private ViewProfileItemBinding themeRow;
    private ViewProfileItemBinding deviceRow;
    private TextView deviceCount;
    private TechFixRepository repository;
    private List<Models.Device> devices;
    private boolean devicesLoading;
    private boolean devicesFailed;

    private ViewProfileItemBinding notificationRow;
    private final ActivityResultLauncher<String> notificationPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                updateNotificationRow();
                if (granted) notifications().refresh();
                else if (isResumed()) showNotificationSettings();
            });

    /** Предоставляет общую подписку на события заказов. */
    private OrderNotifications notifications() {
        return ((TechFixApplication) requireActivity().getApplication()).notifications();
    }

    /** Обновляет подпись при возвращении из системных настроек. */
    @Override public void onResume() {
        super.onResume();
        updateNotificationRow();
        schedule.start();
    }

    /** Приостанавливает обновления, когда профиль скрыт. */
    @Override public void onPause() {
        schedule.stop();
        super.onPause();
    }

    /** Сохраняет раскрытие графика при повороте и смене темы. */
    @Override public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (schedule != null) outState.putBoolean(WEEK_EXPANDED, schedule.isExpanded());
    }

    /** Отображает предпочтение клиента и возможную системную блокировку канала. */
    private void updateNotificationRow() {
        if (notificationRow == null) return;
        OrderNotifications alerts = notifications();
        int label = R.string.notifications_off;
        if (alerts.isEnabled()) {
            label = alerts.canPost() ? R.string.profile_notifications_enabled : R.string.notifications_blocked;
        }
        notificationRow.subtitle.setText(label);
    }

    /** Показывает доступные действия для текущего состояния подписки. */
    private void showNotificationSettings() {
        OrderNotifications alerts = notifications();
        boolean enabled = alerts.isEnabled();
        boolean blocked = enabled && !alerts.canPost();
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.profile_notifications)
                .setMessage(blocked ? R.string.notifications_permission_help : R.string.notifications_explanation)
                .setNegativeButton(android.R.string.cancel, null);
        if (blocked) {
            dialog.setPositiveButton(R.string.notifications_settings, (d, w) -> openAndroidSettings())
                    .setNeutralButton(R.string.notifications_disable, (d, w) -> changeNotifications(false));
        } else {
            dialog.setPositiveButton(enabled ? R.string.notifications_disable : R.string.notifications_enable,
                    (d, w) -> changeNotifications(!enabled));
        }
        dialog.show();
    }

    /** Сохраняет настройку и при первом включении запрашивает разрешение Android. */
    private void changeNotifications(boolean enabled) {
        notifications().setEnabled(enabled);
        updateNotificationRow();
        if (!enabled || notifications().canPost()) return;
        if (Build.VERSION.SDK_INT >= 33 && requireContext().checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            openAndroidSettings();
        }
    }

    /** Открывает настройки канала, всего приложения или страницу приложения на Android 7. */
    private void openAndroidSettings() {
        String pkg = requireContext().getPackageName();
        if (Build.VERSION.SDK_INT < 26) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
            return;
        }
        boolean appAllowed = requireContext().getSystemService(NotificationManager.class).areNotificationsEnabled();
        Intent intent = new Intent(appAllowed ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                : Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
        if (appAllowed) intent.putExtra(Settings.EXTRA_CHANNEL_ID, OrderNotifications.CHANNEL);
        startActivity(intent);
    }

    /** Показывает текущий режим и применяет выбор сразу после нажатия. */
    private void chooseTheme() {
        AppTheme[] themes = AppTheme.values();
        String[] labels = new String[themes.length];
        for (int i = 0; i < themes.length; i++) labels[i] = getString(themes[i].label);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.profile_theme)
                .setSingleChoiceItems(labels, AppTheme.current(requireContext()).ordinal(), (dialog, index) -> {
                    dialog.dismiss();
                    themeRow.subtitle.setText(themes[index].label);
                    themes[index].select(requireContext());
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Создаёт представление профиля из XML и сохраняет привязку {@link FragmentScrollBinding}.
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
     * Размещает статистику и пункты профиля с действиями для контактов и информации.
     * Действия открывают диалог, карту либо приложение для набора номера.
     * @param view корневое представление профиля
     * @param state сохранённое состояние фрагмента или {@code null}
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        binding.title.setVisibility(View.GONE);
        View stats = getLayoutInflater().inflate(R.layout.view_profile_stats, binding.container, false);
        LinearLayout.LayoutParams statsLayout = (LinearLayout.LayoutParams) stats.getLayoutParams();
        statsLayout.topMargin = dp(12);
        statsLayout.bottomMargin = dp(24);
        binding.container.addView(stats, statsLayout);

        ViewProfileVisitsBinding visits = ViewProfileVisitsBinding.inflate(getLayoutInflater(), binding.container, false);
        binding.container.addView(visits.getRoot());
        deviceRow = item(R.drawable.ic_device, R.string.profile_devices, R.string.api_loading,
                this::showDevices);
        deviceCount = stats.findViewById(R.id.profileDeviceCount);
        themeRow = item(R.drawable.ic_theme, R.string.profile_theme, AppTheme.current(requireContext()).label,
                this::chooseTheme);
        notificationRow = item(R.drawable.ic_bell, R.string.profile_notifications,
                R.string.notifications_off, this::showNotificationSettings);
        item(R.drawable.ic_pin, R.string.profile_workshop_address, R.string.profile_address_value, () ->
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("geo:0,0?q=ул.+Ленина,+45"))));
        ViewProfileItemBinding hours = ViewProfileItemBinding.inflate(getLayoutInflater(), binding.container, false);
        hours.icon.setImageResource(R.drawable.ic_clock);
        hours.title.setText(R.string.profile_hours);
        binding.container.addView(hours.getRoot());
        item(R.drawable.ic_phone, R.string.profile_call, R.string.profile_phone, () ->
                startActivity(new Intent(Intent.ACTION_DIAL,
                        Uri.parse("tel:+78001005077"))));
        item(R.drawable.ic_message, R.string.profile_chat, R.string.profile_chat_channels, () ->
                dialog(R.string.profile_chat, R.string.profile_chat_dialog));

        repository = ((TechFixApplication) requireActivity().getApplication())
                .getContainer().getRepository();
        boolean fromApi = repository instanceof ApiTechFixRepository;
        schedule = new ProfileSchedule(this, repository, visits, hours,
                fromApi ? stats.findViewById(R.id.profileRequestCount) : null,
                state != null && state.getBoolean(WEEK_EXPANDED));
        if (fromApi) {
            binding.title.setVisibility(View.VISIBLE);
            binding.title.setText(R.string.api_loading);
            ((TextView) stats.findViewById(R.id.profileRequestCount)).setText("…");
            ((TextView) stats.findViewById(R.id.profileBalance)).setText("…");
            android.app.Activity activity = requireActivity();
            repository.getUser().whenComplete((user, error) -> activity.runOnUiThread(() -> {
                if (binding == null) return;
                binding.title.setText(error == null ? user.name : getString(R.string.api_load_error));
                if (error == null)
                    ((TextView) stats.findViewById(R.id.profileBalance)).setText(user.balance + " ₽");
            }));
        }
        loadDevices();
    }

    /** Загружает актуальный список после открытия профиля и сохранения устройства. */
    private void loadDevices() {
        devicesLoading = true;
        devicesFailed = false;
        deviceRow.subtitle.setText(R.string.api_loading);
        deviceCount.setText("…");
        View currentView = binding.getRoot();
        android.app.Activity activity = requireActivity();
        repository.getDevices().whenComplete((result, error) -> activity.runOnUiThread(() -> {
            if (binding == null || binding.getRoot() != currentView) return;
            devicesLoading = false;
            devicesFailed = error != null;
            if (error != null) {
                deviceRow.subtitle.setText(R.string.device_list_error);
                deviceCount.setText("—");
                return;
            }
            devices = result;
            deviceRow.subtitle.setText(getResources().getQuantityString(R.plurals.device_count,
                    result.size(), result.size()));
            deviceCount.setText(String.valueOf(result.size()));
        }));
    }

    /** Показывает устройства и открывает форму добавления. */
    private void showDevices() {
        if (devicesLoading) {
            new MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.profile_devices)
                    .setMessage(R.string.api_loading).setPositiveButton(R.string.close, null).show();
            return;
        }
        if (devicesFailed) {
            new MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.profile_devices)
                    .setMessage(R.string.device_list_error)
                    .setPositiveButton(R.string.profile_visits_retry, (dialog, which) -> loadDevices())
                    .setNeutralButton(R.string.device_add, (dialog, which) -> showAddDevice()).show();
            return;
        }
        String[] labels = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++)
            labels[i] = devices.get(i).displayName();
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.profile_devices)
                .setPositiveButton(R.string.device_add, (window, which) -> showAddDevice())
                .setNegativeButton(R.string.close, null);
        if (labels.length == 0) dialog.setMessage(R.string.device_list_empty);
        else dialog.setItems(labels, (window, which) -> {});
        dialog.show();
    }

    /** Открывает общую форму и обновляет список после сохранения. */
    private void showAddDevice() {
        AddDeviceDialog.show(this, repository::createDevice, created -> {
            if (binding != null) loadDevices();
        });
    }

    /**
     * Создаёт строку профиля с иконкой, заголовком, подписью и действием по нажатию.
     * @param icon ресурс иконки
     * @param title ресурс заголовка строки
     * @param subtitle ресурс дополнительного текста
     * @param action действие, выполняемое при нажатии
     */
    private ViewProfileItemBinding item(int icon, int title, int subtitle, Runnable action) {
        ViewProfileItemBinding row = ViewProfileItemBinding.inflate(
                getLayoutInflater(), binding.container, false);
        row.icon.setImageResource(icon);
        row.title.setText(title);
        row.subtitle.setText(subtitle);
        row.row.setOnClickListener(ignored -> action.run());
        binding.container.addView(row.getRoot());
        return row;
    }

    /**
     * Показывает информационный диалог с кнопкой закрытия.
     * @param title ресурс заголовка окна
     * @param message ресурс текста сообщения
     */
    private void dialog(int title, int message) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title).setMessage(message).setPositiveButton(R.string.close, null).show();
    }

    /**
     * Переводит размер из dp в физические пиксели с учётом плотности экрана.
     * @param value размер в dp
     * @return округлённый размер в пикселях
     */
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * Освобождает ссылку на привязку разметки профиля после уничтожения View.
     * Это предотвращает удержание старого представления при повторном создании экрана.
     */
    @Override
    public void onDestroyView() {
        super.onDestroyView();
        schedule = null;
        notificationRow = null;
        themeRow = null;
        deviceRow = null;
        deviceCount = null;
        devices = null;
        repository = null;
        binding = null;
    }
}
