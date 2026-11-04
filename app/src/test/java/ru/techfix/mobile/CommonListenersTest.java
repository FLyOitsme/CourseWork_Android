package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import android.widget.EditText;
import android.widget.Spinner;
import androidx.test.core.app.ApplicationProvider;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import ru.techfix.mobile.ui.common.SimpleSelect;
import ru.techfix.mobile.ui.common.SimpleTextWatcher;

/** Тесты вспомогательных слушателей UI. */
@RunWith(RobolectricTestRunner.class)
public class CommonListenersTest {

    /**
     * Проверяет передачу актуального текста при каждом изменении.
     */
    @Test public void textWatcher_forwardsCurrentTextOnEveryChange() {
        StringBuilder captured = new StringBuilder();
        SimpleTextWatcher watcher = new SimpleTextWatcher(captured::append);

        watcher.onTextChanged("abc", 0, 0, 3);
        watcher.onTextChanged("abcd", 3, 0, 1);

        assertEquals("abcabcd", captured.toString());
    }

    /**
     * Проверяет передачу пустой строки после очистки поля.
     */
    @Test public void textWatcher_reportsEmptyText() {

        AtomicReference<CharSequence> captured = new AtomicReference<>("initial");
        SimpleTextWatcher watcher = new SimpleTextWatcher(captured::set);

        watcher.onTextChanged("", 0, 1, 0);

        assertEquals("", captured.get().toString());
    }

    /**
     * Проверяет работу текстового обработчика с реальным EditText.
     */
    @Test public void textWatcher_attachedToEditTextObservesTyping() {
        EditText field = new EditText(ApplicationProvider.getApplicationContext());
        StringBuilder captured = new StringBuilder();
        field.addTextChangedListener(new SimpleTextWatcher(value -> captured.append(value)));

        field.setText("Проблема с экраном");

        assertEquals("Проблема с экраном", captured.toString());
    }

    /**
     * Проверяет передачу индекса выбранного элемента.
     */
    @Test public void select_reportsChosenPosition() {
        int[] picked = {-1};
        SimpleSelect listener = new SimpleSelect(position -> picked[0] = position);

        listener.onItemSelected(null, null, 2, 2L);

        assertEquals(2, picked[0]);
    }

    /**
     * Проверяет работу обработчика выбора с Spinner.
     */
    @Test public void select_attachedToSpinnerDeliversSelection() {
        Spinner spinner = new Spinner(ApplicationProvider.getApplicationContext());
        spinner.setAdapter(new android.widget.ArrayAdapter<>(
                spinner.getContext(), android.R.layout.simple_spinner_item,
                new String[]{"первый", "второй", "третий"}));
        int[] picked = {-1};
        spinner.setOnItemSelectedListener(new SimpleSelect(position -> picked[0] = position));

        // Robolectric не выполняет layout, поэтому Spinner сам не присылает
        // событие выбора при установке адаптера. Вызываем callback явно — так
        // проверяется связка «Spinner -> SimpleSelect -> OnPick».
        spinner.setSelection(1);
        spinner.getOnItemSelectedListener()
                .onItemSelected(spinner, null, spinner.getSelectedItemPosition(), 1L);

        assertEquals(1, picked[0]);
        assertEquals("второй", spinner.getSelectedItem().toString());
    }

    /**
     * Проверяет отсутствие события при сбросе выбора.
     */
    @Test public void select_onNothingSelected_doesNothing() {
        int[] picked = {-1};
        new SimpleSelect(position -> picked[0] = position).onNothingSelected(null);

        assertEquals(-1, picked[0]);
    }

    /**
     * Проверяет, что неиспользуемые хуки изменения текста не меняют результат.
     */
    @Test public void textWatcher_beforeAndAfterHooksAreNoOps() {
        boolean[] called = {false};
        SimpleTextWatcher watcher = new SimpleTextWatcher(value -> called[0] = true);

        watcher.beforeTextChanged("text", 0, 0, 4);
        watcher.afterTextChanged(null);

        assertFalse("Колбэк вызывается только из onTextChanged", called[0]);
        assertNotNull(watcher);
    }
}
