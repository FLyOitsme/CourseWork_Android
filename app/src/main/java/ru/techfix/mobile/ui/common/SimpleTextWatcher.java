package ru.techfix.mobile.ui.common;

import android.text.Editable;
import android.text.TextWatcher;

/** Передаёт изменение текста формы в один пользовательский обработчик. */
public class SimpleTextWatcher implements TextWatcher {

    /** Получает актуальную строку после изменения поля ввода. */
    public interface OnText {

        /**
         * Принимает текущее содержимое редактируемого поля.
         * @param value текст после изменения
         */
        void onText(CharSequence value);
    }

    private final OnText onText;

    /**
     * Сохраняет обработчик изменения текста.
     * @param onText обработчик, вызываемый при изменении содержимого поля
     */
    public SimpleTextWatcher(OnText onText) {
        this.onText = onText;
    }

    /**
     * Оставляет событие перед изменением текста без обработки.
     * @param s прежнее содержимое поля
     * @param start начальная позиция изменения
     * @param count число заменяемых символов
     * @param after число добавляемых символов
     */
    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

    /**
     * Передаёт новое содержимое поля зарегистрированному обработчику.
     * @param s текущее содержимое поля
     * @param start начальная позиция изменения
     * @param before число удалённых символов
     * @param count число добавленных символов
     */
    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
        onText.onText(s);
    }

    /**
     * Оставляет событие после изменения текста без обработки.
     * @param s редактируемое содержимое после изменения
     */
    @Override public void afterTextChanged(Editable s) { }
}
