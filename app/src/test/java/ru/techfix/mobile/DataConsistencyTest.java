package ru.techfix.mobile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import ru.techfix.mobile.data.FakeData;

/**
 * Проверяет согласованность строковых ресурсов и демо-данных без запуска
 * Android.
 *
 * <p>Тест читает {@code src/main/res/values/strings.xml} напрямую через DOM,
 * поэтому выполняется как обычный JVM-тест (без Robolectric). Это позволяет
 * быстро ловить регрессии ресурсов: дубликаты имён, битые плейсхолдеры
 * форматирования и рассинхронизацию со справочниками {@link FakeData}.
 */
public class DataConsistencyTest {

    /** Путь к строковым ресурсам относительно модуля. */
    private static final File STRINGS = new File("src/main/res/values/strings.xml");

    private static Document strings;

    /**
     * Загружает XML-ресурсы строк один раз перед тестами согласованности.
     * @throws Exception если файл ресурсов отсутствует или не разбирается
     */
    @BeforeClass public static void loadStrings() throws Exception {
        assertTrue("Не найден файл ресурсов: " + STRINGS.getAbsolutePath(), STRINGS.isFile());
        // Файл UTF-8; читаем через InputStream, чтобы не зависеть от локальной
        // кодировки JVM и системных настроек платформы.
        try (java.io.InputStream input = new java.io.FileInputStream(STRINGS)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            strings = factory.newDocumentBuilder().parse(input);
        }
    }

    /**
     * Находит текстовый ресурс по имени в загруженном XML-документе.
     * @param resourceName имя ресурса без префикса
     * @return значение ресурса
     */
    private static String string(String resourceName) {
        NodeList nodes = strings.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (resourceName.equals(element.getAttribute("name"))) return element.getTextContent();
        }
        throw new AssertionError("Нет строкового ресурса @" + resourceName);
    }

    /**
     * Читает именованное поле демонстрационных данных через отражение.
     * @param name имя поля
     * @return значение поля
     * @throws Exception если поле отсутствует или недоступно
     */
    private static Object field(String name) throws Exception {
        Field found = FakeData.class.getField(name);
        return found.get(null);
    }

    /**
     * Проверяет отсутствие повторяющихся имён строковых ресурсов.
     */
    @Test public void stringNamesAreUnique() {
        NodeList nodes = strings.getElementsByTagName("string");
        List<String> names = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            names.add(((Element) nodes.item(i)).getAttribute("name"));
        }
        assertEquals("Имена строковых ресурсов должны быть уникальны",
                names.size(), names.stream().distinct().count());
    }

    /**
     * Проверяет число форматных заполнителей в строках интерфейса.
     */
    @Test public void formattedStringsContainExpectedPlaceholderCount() {
        // Ресурс -> количество аргументов в порядке появления.
        String[][] expectations = {
                {"home_greeting", "1"},
                {"home_error", "1"},
                {"home_serial", "1"},
                {"home_request_subtitle", "1"},
                {"home_ready_at", "1"},
                {"booking_step", "1"},
                {"booking_service_option", "2"},
                {"booking_confirmed_body", "2"},
                {"booking_details", "3"},
                {"services_price_from", "1"},
                {"request_subtitle", "2"},
                {"request_number", "2"},
                {"request_visit_at", "1"},
                {"request_ready_at", "1"},
                {"request_closed_at", "1"},
                {"profile_subtitle", "2"},
                {"profile_stats_values", "1"},
        };
        for (String[] expectation : expectations) {
            String value = string(expectation[0]);
            assertFalse(expectation[0] + " не должен быть пустым", value.isBlank());
            assertEquals(expectation[0] + " содержит неверное число плейсхолдеров",
                    expectation[1], String.valueOf(countOrderedPlaceholders(value)));
        }
    }

    /**
     * Подсчитывает упорядоченные форматные заполнители в строковом ресурсе.
     * @param value текст формата Android
     * @return число найденных заполнителей
     */
    private static int countOrderedPlaceholders(String value) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("%(\\d+)\\$[sd]").matcher(value);
        int max = 0;
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            assertEquals("Нумерация аргументов должна идти подряд с 1: " + value, max + 1, index);
            max = index;
        }
        return max;
    }

    /**
     * Проверяет согласованность названия бренда и приложения.
     */
    @Test public void brandMatchesAppName() {
        assertEquals(string("app_name"), string("brand"));
    }

    /**
     * Проверяет наличие строки для каждого статуса заявки.
     */
    @Test public void everyRequestStatusHasString() {
        for (ru.techfix.mobile.data.Models.RequestStatus status
                : ru.techfix.mobile.data.Models.RequestStatus.values()) {
            String resourceName = "request_status_" + status.name().toLowerCase(java.util.Locale.ROOT);
            assertNotNull(status + " без ресурса @" + resourceName, string(resourceName));
        }
    }

    /**
     * Проверяет размеры демонстрационных справочников.
     * @throws Exception если поле данных недоступно
     */
    @Test public void fakeDataCatalogMatchesDemoScope() throws Exception {
        List<?> services = (List<?>) field("SERVICES");
        List<?> devices = (List<?>) field("DEVICES");
        List<?> branches = (List<?>) field("BRANCHES");
        List<?> dates = (List<?>) field("DATES");
        List<?> times = (List<?>) field("TIMES");
        assertEquals("Четыре услуги в демо-каталоге", 4, services.size());
        assertEquals("Три филиала, включая выездного мастера", 3, branches.size());
        assertEquals(3, dates.size());
        assertEquals(4, times.size());
        assertTrue("Устройств должно быть не меньше трёх", devices.size() >= 3);
    }

    /**
     * Проверяет форматирование подписи профиля из демонстрационных данных.
     */
    @Test public void profileSubtitleFormatsDemoUser() {
        // Убеждаемся, что формат профиля принимает телефон и год из демо-профиля.
        String formatted = String.format(java.util.Locale.ROOT,
                string("profile_subtitle"), FakeData.USER.phone, FakeData.USER.clientSince);
        assertTrue(formatted, formatted.contains(FakeData.USER.phone));
        assertTrue(formatted, formatted.contains(String.valueOf(FakeData.USER.clientSince)));
    }
}
