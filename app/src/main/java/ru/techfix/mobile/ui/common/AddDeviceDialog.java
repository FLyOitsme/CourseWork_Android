package ru.techfix.mobile.ui.common;

import android.app.Activity;
import android.view.View;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import ru.techfix.mobile.R;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.databinding.DialogAddDeviceBinding;

/** Общая форма добавления устройства из профиля и записи на ремонт. */
public final class AddDeviceDialog {
    /** Запрещает создание экземпляра утилитарного класса. */
    private AddDeviceDialog() {}

    /**
     * Открывает форму и передаёт введённые данные в асинхронную операцию создания.
     * @param fragment экран, к которому привязаны диалог и сообщения об ошибке
     * @param create операция сохранения модели и серийного номера устройства
     * @param onCreated действие после успешного сохранения устройства
     */
    public static void show(Fragment fragment,
            BiFunction<String, String, CompletableFuture<Models.Device>> create,
            Consumer<Models.Device> onCreated) {
        DialogAddDeviceBinding form = DialogAddDeviceBinding.inflate(fragment.getLayoutInflater());
        AlertDialog dialog = new MaterialAlertDialogBuilder(fragment.requireContext())
                .setTitle(R.string.device_add).setView(form.getRoot())
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.device_add, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(button -> {
                    String model = form.model.getText() == null ? "" : form.model.getText().toString().trim();
                    String serial = form.serial.getText() == null ? "" : form.serial.getText().toString().trim();
                    form.modelLayout.setError(model.isEmpty()
                            ? fragment.getString(R.string.device_required) : null);
                    if (model.isEmpty()) return;
                    form.error.setVisibility(View.GONE);
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(R.string.device_saving);
                    Activity activity = fragment.requireActivity();
                    create.apply(model, serial).whenComplete((created, error) ->
                            activity.runOnUiThread(() -> {
                                if (!fragment.isAdded() || !dialog.isShowing()) return;
                                if (error == null) {
                                    dialog.dismiss();
                                    onCreated.accept(created);
                                } else {
                                    form.error.setText(R.string.device_save_error);
                                    form.error.setVisibility(View.VISIBLE);
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(R.string.device_add);
                                }
                            }));
                }));
        dialog.show();
    }
}
