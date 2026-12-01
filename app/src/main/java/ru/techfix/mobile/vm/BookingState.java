package ru.techfix.mobile.vm;

import java.io.Serializable;
import java.util.Objects;

/** Сохраняемое состояние мастера записи между пересозданиями экрана. */
public class BookingState implements Serializable {

    /** Шаг мастера, определяющий текущий набор полей и доступные переходы. */
    public enum Step {
        DEVICE,
        PLACE,
        TIME
    }

    public final Step step;
    public final String deviceId;
    public final String serviceId;
    public final String branch;
    public final String note;
    public final String date;
    public final String time;
    public final boolean submitting;
    public final String error;

    /**
     * Создаёт начальное состояние формы на шаге выбора устройства.
     * Поля выбора пусты, отправка не выполняется и сообщения об ошибке нет.
     */
    public BookingState() {
        this(Step.DEVICE, null, null, "", "", "", null, false, null);
    }

    /**
     * Создаёт новый снимок состояния формы для методов {@code with...}.
     * @param step текущий шаг формы
     * @param deviceId идентификатор устройства или {@code null}
     * @param serviceId идентификатор услуги или {@code null}
     * @param branch выбранный филиал
     * @param note комментарий клиента
     * @param date выбранная дата
     * @param time выбранное время или {@code null}
     * @param submitting признак отправки записи
     * @param error сообщение об ошибке или {@code null}
     */
    private BookingState(Step step, String deviceId, String serviceId, String branch,
                         String note, String date, String time, boolean submitting, String error) {
        this.step = step;
        this.deviceId = deviceId;
        this.serviceId = serviceId;
        this.branch = branch;
        this.note = note;
        this.date = date;
        this.time = time;
        this.submitting = submitting;
        this.error = error;
    }

    /**
     * Создаёт копию состояния, изменяя только идентификатор устройства; исходный объект не меняется.
     * @param value идентификатор устройства или {@code null}
     * @return новое состояние с обновлённым полем
     */
    public BookingState withDeviceId(String value) {
        return new BookingState(step, value, serviceId, branch, note, date, time, submitting, error);
    }

    /**
     * Создаёт копию состояния, изменяя только идентификатор услуги; исходный объект не меняется.
     * @param value идентификатор услуги или {@code null}
     * @return новое состояние с обновлённым полем
     */
    public BookingState withServiceId(String value) {
        return new BookingState(step, deviceId, value, branch, note, date, time, submitting, error);
    }

    /**
     * Создаёт копию состояния, изменяя только филиал; исходный объект не меняется.
     * @param value название филиала или {@code null}
     * @return новое состояние с обновлённым полем
     */
    public BookingState withBranch(String value) {
        return new BookingState(step, deviceId, serviceId, value, note, date, time, submitting, error);
    }

    /**
     * Создаёт копию состояния, изменяя только комментарий; исходный объект не меняется.
     * @param value текст комментария
     * @return новое состояние с обновлённым полем
     */
    public BookingState withNote(String value) {
        return new BookingState(step, deviceId, serviceId, branch, value, date, time, submitting, error);
    }

    /**
     * Создаёт копию состояния, изменяя только дату; исходный объект не меняется.
     * @param value отображаемую дату визита
     * @return новое состояние с обновлённым полем
     */
    public BookingState withDate(String value) {
        return new BookingState(step, deviceId, serviceId, branch, note, value, time, submitting, error);
    }

    /**
     * Создаёт копию состояния, изменяя только время; исходный объект не меняется.
     * @param value отображаемое время или {@code null}
     * @return новое состояние с обновлённым полем
     */
    public BookingState withTime(String value) {
        return new BookingState(step, deviceId, serviceId, branch, note, date, value, submitting, error);
    }

    /**
     * Создаёт копию состояния, изменяя только шаг; исходный объект не меняется.
     * @param value новый шаг мастера записи
     * @return новое состояние с обновлённым полем
     */
    public BookingState withStep(Step value) {
        return new BookingState(value, deviceId, serviceId, branch, note, date, time, submitting, error);
    }

    /**
     * Создаёт копию состояния, изменяя только признак отправки; исходный объект не меняется.
     * @param value {@code true} во время сохранения
     * @return новое состояние с обновлённым полем
     */
    public BookingState withSubmitting(boolean value) {
        return new BookingState(step, deviceId, serviceId, branch, note, date, time, value, error);
    }

    /**
     * Создаёт копию состояния, изменяя только сообщение об ошибке; исходный объект не меняется.
     * @param value текст ошибки или {@code null} для очистки
     * @return новое состояние с обновлённым полем
     */
    public BookingState withError(String value) {
        return new BookingState(step, deviceId, serviceId, branch, note, date, time, submitting, value);
    }

    /**
     * Проверяет наличие выбранных идентификаторов устройства и услуги.
     * @return {@code true}, если оба идентификатора не равны {@code null}
     */
    public boolean canGoNextFromDevice() {
        return deviceId != null && serviceId != null;
    }

    /**
     * Проверяет, выбран ли непустой филиал для следующего шага.
     * @return {@code true}, если название филиала задано и не пусто
     */
    public boolean canGoNextFromPlace() {
        return branch != null && !branch.isEmpty();
    }

    /**
     * Проверяет выбор непустого времени визита.
     * Остальные обязательные поля проверяются при подтверждении записи.
     * @return {@code true}, если время задано и не пусто
     */
    public boolean canConfirm() {
        return time != null && !time.isEmpty();
    }

    /**
     * Сравнивает шаг, все поля формы, флаг отправки и сообщение об ошибке.
     * @param other объект для сравнения
     * @return {@code true}, если объект также является {@link BookingState} и все поля равны
     */
    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof BookingState that)) return false;
        return submitting == that.submitting
                && step == that.step
                && Objects.equals(deviceId, that.deviceId)
                && Objects.equals(serviceId, that.serviceId)
                && Objects.equals(branch, that.branch)
                && Objects.equals(note, that.note)
                && Objects.equals(date, that.date)
                && Objects.equals(time, that.time)
                && Objects.equals(error, that.error);
    }

    /**
     * Вычисляет хеш по тем же полям, которые участвуют в {@link #equals(Object)}.
     * @return хеш состояния формы
     */
    @Override public int hashCode() {
        return Objects.hash(step, deviceId, serviceId, branch, note, date, time, submitting, error);
    }

    /**
     * Формирует диагностическую строку со всеми полями состояния.
     * @return текстовое представление шага, выбора, флага отправки и ошибки
     */
    @Override public String toString() {
        return "BookingState{step=" + step + ", deviceId=" + deviceId + ", serviceId=" + serviceId
                + ", branch='" + branch + "', note='" + note + "', date='" + date + "', time=" + time
                + ", submitting=" + submitting + ", error='" + error + "'}";
    }
}
