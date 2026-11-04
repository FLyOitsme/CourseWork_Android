package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.Test;
import ru.techfix.mobile.vm.BookingState;

/** Тесты неизменяемой модели состояния мастера записи. */
public class BookingStateTest {

    /**
     * Проверяет значения всех полей начального состояния формы.
     */
    @Test public void initial_hasDeviceStepAndNoSelection() {
        BookingState state = new BookingState();
        assertEquals(BookingState.Step.DEVICE, state.step);
        assertNull(state.deviceId);
        assertNull(state.serviceId);
        assertNull(state.time);
        assertEquals("", state.branch);
        assertEquals("", state.note);
        assertEquals("", state.date);
        assertFalse(state.submitting);
        assertNull(state.error);
    }

    /**
     * Проверяет создание нового состояния без изменения исходного.
     */
    @Test public void withers_returnNewInstanceAndKeepOtherFields() {
        BookingState initial = new BookingState();
        BookingState changed = initial.withDeviceId("mac");

        assertNotSame(initial, changed);
        assertNull("Исходный объект не меняется", initial.deviceId);
        assertEquals("mac", changed.deviceId);
        assertEquals(initial.step, changed.step);
        assertEquals(initial.branch, changed.branch);
    }

    /**
     * Проверяет изменение шага с сохранением выбранных устройства и услуги.
     */
    @Test public void withStep_changesOnlyStep() {
        BookingState state = new BookingState().withDeviceId("mac").withServiceId("diag");
        BookingState next = state.withStep(BookingState.Step.PLACE);

        assertEquals(BookingState.Step.PLACE, next.step);
        assertEquals("mac", next.deviceId);
        assertEquals("diag", next.serviceId);
        assertEquals(BookingState.Step.DEVICE, state.step);
    }

    /**
     * Проверяет необходимость двух идентификаторов для перехода с первого шага.
     */
    @Test public void canGoNextFromDevice_requiresBothDeviceAndService() {
        BookingState state = new BookingState();
        assertFalse(state.canGoNextFromDevice());
        assertFalse(state.withDeviceId("mac").canGoNextFromDevice());
        assertFalse(state.withServiceId("diag").canGoNextFromDevice());
        assertTrue(state.withDeviceId("mac").withServiceId("diag").canGoNextFromDevice());
    }

    /**
     * Проверяет отказ от пустого филиала и принятие выбранного.
     */
    @Test public void canGoNextFromPlace_requiresNonEmptyBranch() {
        BookingState state = new BookingState();
        assertFalse("Пустая строка — филиал не выбран", state.canGoNextFromPlace());
        assertFalse(state.withBranch(null).canGoNextFromPlace());
        assertTrue(state.withBranch("Филиал на Советской").canGoNextFromPlace());
    }

    /**
     * Проверяет необходимость непустого времени для подтверждения.
     */
    @Test public void canConfirm_requiresTime() {
        BookingState state = new BookingState();
        assertFalse(state.canConfirm());
        assertFalse(state.withTime("").canConfirm());
        assertTrue(state.withTime("13:00").canConfirm());
    }

    /**
     * Проверяет независимое обновление флага отправки и ошибки.
     */
    @Test public void submittingAndError_flagsAreSetIndependently() {
        BookingState state = new BookingState().withSubmitting(true).withError("boom");
        assertTrue(state.submitting);
        assertEquals("boom", state.error);

        BookingState cleared = state.withError(null);
        assertTrue("submitting сохраняется", cleared.submitting);
        assertNull(cleared.error);
    }

    /**
     * Проверяет сравнение состояний и согласованность хешей.
     */
    @Test public void equalsAndHashCode_compareAllFields() {
        BookingState first = new BookingState().withDeviceId("mac").withTime("11:00");
        BookingState second = new BookingState().withDeviceId("mac").withTime("11:00");

        assertEquals(first, first);
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, second.withTime("13:00"));
        assertNotEquals(first, null);
        assertNotEquals(first, "BookingState");
    }

    /**
     * Проверяет наличие ключевых значений в диагностической строке.
     */
    @Test public void toString_containsKeyValues() {
        String text = new BookingState().withStep(BookingState.Step.TIME)
                .withTime("17:00").withBranch("Выездной мастер").toString();
        assertTrue(text, text.contains("TIME"));
        assertTrue(text, text.contains("17:00"));
        assertTrue(text, text.contains("Выездной мастер"));
    }

    /**
     * Проверяет сохранение полей после сериализации и восстановления.
     * @throws Exception если сериализация или чтение объекта завершились ошибкой
     */
    @Test public void serialization_roundTripKeepsValues() throws Exception {
        BookingState original = new BookingState().withDeviceId("iphone").withServiceId("screen")
                .withStep(BookingState.Step.TIME).withBranch("Сервисный центр на Ленина")
                .withDate("Завтра, 23 октября").withTime("15:30").withNote("разбит экран")
                .withSubmitting(true).withError("x");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(original);
        }
        BookingState restored;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            restored = (BookingState) in.readObject();
        }

        assertEquals(original, restored);
    }
}
