package ru.techfix.mobile.ui.common;

import android.view.View;
import android.widget.AdapterView;

/** Адаптер события выбора элемента для компактных форм Android. */
public class SimpleSelect implements AdapterView.OnItemSelectedListener {

    /** Обработчик позиции, выбранной пользователем в списке. */
    public interface OnPick {

        /**
         * Сообщает обработчику индекс выбранного элемента.
         * @param position позиция элемента в адаптере
         */
        void onPick(int position);
    }

    private final OnPick onPick;

    /**
     * Сохраняет обработчик выбора элемента выпадающего списка.
     * @param onPick обработчик, получающий индекс выбранного элемента
     */
    public SimpleSelect(OnPick onPick) {
        this.onPick = onPick;
    }

    /**
     * Передаёт позицию выбранного элемента зарегистрированному обработчику.
     * @param parent список, в котором сделан выбор
     * @param view представление выбранного элемента или {@code null}
     * @param position индекс элемента в адаптере
     * @param id стабильный идентификатор элемента, не используемый этим адаптером
     */
    @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
        onPick.onPick(position);
    }

    /**
     * Игнорирует отсутствие выбора, не меняя состояние формы.
     * @param parent список, в котором сброшен выбор
     */
    @Override public void onNothingSelected(AdapterView<?> parent) { }
}
