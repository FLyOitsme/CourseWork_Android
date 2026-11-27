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

import ru.techfix.mobile.AppTheme;
import ru.techfix.mobile.notifications.OrderNotifications;
import ru.techfix.mobile.R;
import ru.techfix.mobile.TechFixApplication;
import ru.techfix.mobile.data.ApiTechFixRepository;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.data.TechFixRepository;
import ru.techfix.mobile.databinding.FragmentScrollBinding;
import ru.techfix.mobile.databinding.ViewProfileItemBinding;

/** Профиль клиента с контактами и сведениями о мастерской. */
public class ProfileFragment extends Fragment {
    private FragmentScrollBinding binding;
    private ViewProfileItemBinding themeRow;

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

        ViewProfileItemBinding deviceRow = item(R.drawable.ic_device, R.string.profile_devices, R.string.profile_devices_subtitle, () ->
                dialog(R.string.profile_devices, R.string.profile_devices_dialog));
        themeRow = item(R.drawable.ic_theme, R.string.profile_theme, AppTheme.current(requireContext()).label,
                this::chooseTheme);
        notificationRow = item(R.drawable.ic_bell, R.string.profile_notifications,
                R.string.notifications_off, this::showNotificationSettings);
        item(R.drawable.ic_pin, R.string.profile_workshop_address, R.string.profile_address_value, () ->
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("geo:0,0?q=ул.+Ленина,+45"))));
        item(R.drawable.ic_clock, R.string.profile_hours, R.string.profile_hours_value, () ->
                dialog(R.string.profile_hours, R.string.profile_hours_dialog));
        item(R.drawable.ic_phone, R.string.profile_call, R.string.profile_phone, () ->
                startActivity(new Intent(Intent.ACTION_DIAL,
                        Uri.parse("tel:+78001005077"))));
        item(R.drawable.ic_message, R.string.profile_chat, R.string.profile_chat_channels, () ->
                dialog(R.string.profile_chat, R.string.profile_chat_dialog));

        TechFixRepository repository = ((TechFixApplication) requireActivity().getApplication())
                .getContainer().getRepository();
        if (repository instanceof ApiTechFixRepository) {
            binding.title.setVisibility(View.VISIBLE);
            binding.title.setText(R.string.api_loading);
            deviceRow.subtitle.setText(R.string.api_loading);
            ((TextView) stats.findViewById(R.id.profileRequestCount)).setText("…");
            ((TextView) stats.findViewById(R.id.profileDeviceCount)).setText("…");
            ((TextView) stats.findViewById(R.id.profileBalance)).setText("…");
            android.app.Activity activity = requireActivity();
            repository.getUser().whenComplete((user, error) -> activity.runOnUiThread(() -> {
                if (binding == null) return;
                binding.title.setText(error == null ? user.name : getString(R.string.api_load_error));
                if (error == null)
                    ((TextView) stats.findViewById(R.id.profileBalance)).setText(user.balance + " ₽");
            }));
            repository.getDevices().whenComplete((devices, error) -> activity.runOnUiThread(() -> {
                if (binding == null) return;
                deviceRow.subtitle.setText(error == null ? devices.size() + " устройства" :
                        getString(R.string.api_load_error));
                if (error == null) {
                    ((TextView) stats.findViewById(R.id.profileDeviceCount)).setText(String.valueOf(devices.size()));
                    StringBuilder names = new StringBuilder();
                    for (Models.Device device : devices) {
                        if (names.length() > 0) names.append('\n');
                        names.append(device.model);
                    }
                    deviceRow.row.setOnClickListener(ignored -> new MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.profile_devices).setMessage(names.toString())
                            .setPositiveButton(R.string.close, null).show());
                }
            }));
            repository.getRequests().whenComplete((requests, error) -> activity.runOnUiThread(() -> {
                if (binding != null && error == null)
                    ((TextView) stats.findViewById(R.id.profileRequestCount)).setText(String.valueOf(requests.size()));
            }));
        }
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
        notificationRow = null;
        themeRow = null;
        binding = null;
    }
}
