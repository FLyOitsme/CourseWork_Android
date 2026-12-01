"""Regenerate the per-line source atlas embedded in backend/README.md."""

from __future__ import annotations

import html
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
README = ROOT / "README.md"
START = "<!-- BEGIN GENERATED LINE ATLAS -->"
END = "<!-- END GENERATED LINE ATLAS -->"

MODULES = [
    "security-common",
    "api-gateway",
    "admin-cli",
    "auth-service",
    "customer-service",
    "catalog-service",
    "request-service",
    "schedule-service",
    "notification-service",
    "payment-service",
]

ANNOTATIONS = {
    "@SpringBootApplication": "Включает автоконфигурацию Spring Boot и поиск компонентов приложения.",
    "@EnableScheduling": "Включает планировщик для методов с @Scheduled.",
    "@Import": "Явно добавляет компонент из другого пакета в контекст Spring.",
    "@RestController": "Объявляет HTTP-контроллер; возвращаемые объекты сериализуются в ответ.",
    "@RequestMapping": "Задаёт общий маршрут контроллера или универсальный маршрут метода.",
    "@GetMapping": "Связывает метод с HTTP GET указанного пути.",
    "@PostMapping": "Связывает метод с HTTP POST указанного пути.",
    "@PatchMapping": "Связывает метод с HTTP PATCH указанного пути.",
    "@DeleteMapping": "Связывает метод с HTTP DELETE указанного пути.",
    "@Transactional": "Выполняет изменения этого метода в одной транзакции его базы.",
    "@Scheduled": "Периодически запускает фоновый обработчик после указанной задержки.",
    "@Entity": "Отображает Java-класс на таблицу базы данных через JPA.",
    "@Table": "Указывает имя таблицы для JPA-сущности.",
    "@Id": "Обозначает первичный ключ сущности.",
    "@Version": "Включает контроль версии при конкурентном обновлении JPA-сущности.",
    "@Enumerated": "Сохраняет enum в текстовом представлении, а не числом.",
    "@Column": "Уточняет ограничение или размер столбца БД.",
    "@Lock": "Запрашивает блокировку строки на время транзакции.",
    "@Query": "Задаёт явный JPQL-запрос для метода репозитория.",
    "@Bean": "Регистрирует возвращаемый объект как компонент Spring.",
    "@Value": "Подставляет значение из конфигурации Spring.",
    "@Valid": "Запускает проверку ограничений входного DTO.",
    "@NotBlank": "Требует непустую строку, состоящую не только из пробелов.",
    "@NotNull": "Требует значение, отличное от null.",
    "@Future": "Требует момент времени в будущем.",
    "@PositiveOrZero": "Требует неотрицательное число.",
    "@Positive": "Требует положительное число.",
    "@Min": "Ограничивает минимальное значение числа.",
    "@Size": "Ограничивает длину строки или коллекции.",
    "@Test": "JUnit запускает следующий метод как отдельный тестовый случай.",
    "@BeforeEach": "JUnit выполняет подготовку перед каждым тестовым методом.",
    "@SpringBootTest": "Поднимает Spring-контекст для интеграционной проверки сервиса.",
    "@Autowired": "Внедряет тестируемый компонент из Spring-контекста.",
    "@MockitoBean": "Подменяет зависимость Spring тестовым Mockito-объектом.",
}

IMPORT_ROLES = {
    "jakarta.persistence": "JPA-отображения сущностей и транзакций",
    "jakarta.validation": "проверки входных данных",
    "jakarta.servlet": "доступа к текущему HTTP-запросу",
    "org.springframework.web": "обработки HTTP-запросов и ответов",
    "org.springframework.data": "репозиториев Spring Data",
    "org.springframework.boot": "запуска и настройки Spring Boot",
    "org.springframework.scheduling": "фоновых задач по расписанию",
    "org.springframework.http": "HTTP-статусов, заголовков и тела",
    "java.time": "дат и времени",
    "java.util": "коллекций и служебных Java-типов",
    "javax.crypto": "криптографических операций",
    "ru.techfix.security": "общей проверки токенов и ролей",
}


def files_for(module: str) -> list[Path]:
    base = ROOT / module
    files: list[Path] = []
    build = base / "build.gradle"
    if build.exists():
        files.append(build)
    files.extend(sorted((base / "src/main/java").rglob("*.java")))
    files.extend(sorted((base / "src/main/resources").rglob("*.yml")))
    files.extend(sorted((base / "src/main/resources").rglob("*.sql")))
    files.extend(sorted(p for p in (base / "src/main/resources/static").rglob("*")
                        if p.is_file() and p.suffix in {".html", ".js", ".css"}))
    files.extend(sorted((base / "src/test/java").rglob("*.java")))
    files.extend(sorted((base / "src/test/js").rglob("*.js")))
    return files


def describe_java(line: str) -> str:
    s = line.strip()
    if s.startswith("package "):
        return "Объявляет пакет: он задаёт пространство имён и область поиска компонентов Spring."
    if s.startswith("import "):
        imported = s.removeprefix("import ").removeprefix("static ").rstrip(";").rsplit(".", 1)[-1]
        for prefix, role in IMPORT_ROLES.items():
            if prefix in s:
                return f"Подключает `{imported}` для {role}."
        return f"Подключает `{imported}` для вызова или проверки ниже."
    if s.startswith("/**"):
        return "Начало JavaDoc для следующего класса, метода или типа данных."
    if s.startswith("*/"):
        return "Конец блока JavaDoc; далее идёт описанный элемент программы."
    if s.startswith("*"):
        if s.startswith("* @param"):
            return "JavaDoc описывает назначение входного параметра."
        if s.startswith("* @return"):
            return "JavaDoc описывает возвращаемое значение."
        if s.startswith("* @throws"):
            return "JavaDoc указывает исключение и условие ошибки."
        return "Пояснение поведения или ограничения следующего элемента в JavaDoc."
    for annotation, explanation in ANNOTATIONS.items():
        if s.startswith(annotation):
            return explanation
    if "assertEquals(" in s:
        return "JUnit сравнивает ожидаемое и полученное значение; несовпадение провалит тест."
    if "assertTrue(" in s or "assertFalse(" in s:
        return "JUnit проверяет логическое условие; неверный результат провалит тест."
    if "assertThrows(" in s:
        return "JUnit проверяет, что указанная операция отклоняется ожидаемым исключением."
    if "verify(" in s and "Mockito" in s:
        return "Mockito проверяет факт вызова зависимого компонента."
    if s.startswith("public static void main"):
        return "Точка входа JVM; передаёт аргументы в запуск Spring Boot."
    if "SpringApplication.run" in s:
        return "Создаёт контекст Spring, HTTP-сервер и компоненты приложения."
    if s.startswith("public record ") or s.startswith("record ") or s.startswith("private record "):
        return "Объявляет неизменяемую структуру данных; параметры становятся полями и JSON-свойствами."
    if re.search(r"\b(enum)\b", s) and "{" in s:
        return "Перечисляет допустимые состояния или роли, используемые в бизнес-логике."
    if re.search(r"\b(class|interface)\b", s) and "{" in s:
        if "Repository" in s or "JpaRepository" in s:
            return "Объявляет интерфейс хранилища; Spring Data создаёт его реализацию."
        return "Начинает объявление типа; поля и методы ниже определяют его ответственность."
    if s.startswith("return "):
        if "ResponseEntity" in s:
            return "Возвращает явно сформированный HTTP-ответ; статус, заголовки и тело определяются выражением."
        if "new " in s:
            return "Создаёт новый объект ответа или модели и возвращает его вызывающему коду."
        return "Возвращает результат указанного выражения из текущего метода."
    if s.startswith("throw ") or " throw new " in s:
        return "Прерывает текущую операцию указанной ошибкой или HTTP-статусом."
    if s.startswith("catch ") or s.startswith("} catch"):
        return "Обрабатывает исключение, возникшее в предыдущем блоке try."
    if s.startswith("try ") or s == "try {":
        return "Начинает блок операции, ошибки которой обрабатываются ниже."
    if s.startswith("if ") or s.startswith("if("):
        return "Проверяет условие перед выполнением следующего действия или возвратом ошибки."
    if s.startswith("for "):
        return "Перебирает элементы выборки или коллекции по одному."
    if s.startswith("case "):
        return "Задаёт правило для данного варианта состояния в switch."
    if "@Override" in s:
        return "Помечает переопределение метода базового типа или интерфейса."
    if "saveAndFlush" in s:
        return "Сохраняет сущность и сразу отправляет SQL в БД для обнаружения ограничения."
    if ".save(" in s or ".saveAll(" in s:
        return "Передаёт объект или коллекцию в JPA-репозиторий для сохранения."
    if ".delete" in s:
        return "Удаляет обработанную запись или бронирование через репозиторий."
    if "findBy" in s or "findAll" in s or "existsBy" in s:
        return "Обращается к методу поиска Spring Data с указанными фильтрами."
    if "ResponseEntity." in s:
        return "Собирает HTTP-ответ с явным статусом и при необходимости телом или Location."
    if "RestClient" in s or "client." in s or "notifications.post()" in s:
        return "Настраивает или выполняет HTTP-вызов соседнего сервиса."
    if "tokens.issue" in s:
        return "Создаёт подписанный токен с указанной ролью и сроком действия."
    if "access.require" in s:
        return "Проверяет роль или владение ресурсом перед доступом к данным."
    if "@Id " in s or s.startswith("@Id"):
        return "Обозначает первичный ключ записи JPA."
    if s in ("}", "};", "}"):
        return "Закрывает предыдущий блок кода."
    if s.startswith("private ") or s.startswith("final "):
        if "(" in s:
            name = re.search(r"([A-Za-z_]\w*)\s*\(", s)
            if name:
                return f"Объявляет внутренний метод `{name.group(1)}` для использования внутри этого типа."
        field = re.search(r"\b([A-Za-z_]\w*)\s*(?:=|;)", s)
        if field:
            return f"Объявляет внутреннее поле `{field.group(1)}`; его тип и начальное значение указаны слева и справа."
        return "Объявляет внутреннее поле или вспомогательный метод данного типа."
    if s.startswith("public ") or s.startswith("static ") or s.startswith("void "):
        name = re.search(r"([A-Za-z_]\w*)\s*\(", s)
        if name:
            return f"Объявляет метод `{name.group(1)}`; аргументы и возвращаемый тип заданы в сигнатуре."
        return "Объявляет открытый тип, константу или часть сигнатуры метода."
    assigned = re.match(r"(?:this\.)?([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)?)\s*=", s)
    if assigned:
        if s.startswith("this."):
            return f"Сохраняет полученную зависимость или значение в поле `{assigned.group(1)}` объекта."
        return f"Обновляет `{assigned.group(1)}` результатом выражения справа."
    if " = new " in s:
        return "Создаёт объект и присваивает его переменной или полю."
    if " = " in s:
        return "Присваивает вычисленное значение переменной или полю."
    if s.endswith(");"):
        return "Выполняет вызов метода с аргументами, показанными в исходной строке."
    if s.endswith("{"):
        return "Начинает блок метода, условия, цикла или настройки."
    return "Продолжает объявление или выражение соседних строк; читается вместе с ними."


def describe_config(line: str, suffix: str) -> str:
    s = line.strip()
    if suffix == ".html":
        if s.startswith("<form"):
            return "Открывает форму; её отправку обрабатывает сценарий панели."
        if s.startswith("<input") or "<input" in s or "<select" in s:
            return "Задаёт поле ввода с типом и браузерной проверкой значения."
        if "<button" in s:
            return "Добавляет доступное с клавиатуры действие панели."
        if "<table" in s or "<thead" in s or "<tbody" in s or "<th" in s:
            return "Задаёт структуру таблицы; строки данных создаёт JavaScript."
        if "<script" in s or "<link" in s:
            return "Подключает локальный ресурс панели без внешнего CDN."
        if "<section" in s or "<nav" in s:
            return "Отделяет логическую область интерфейса и задаёт её доступное имя."
        return "Задаёт элемент HTML-документа панели или закрывает его контейнер."
    if suffix == ".js":
        if s.startswith("/*") or s.startswith("/**") or s.startswith("*") or s.startswith("//"):
            return "Поясняет цель функции или ограничение работы панели."
        if "addEventListener" in s:
            return "Подключает обработчик пользовательского действия к DOM-элементу."
        if "await api(" in s:
            return "Вызывает backend API через gateway с текущим Bearer-токеном."
        if "textContent" in s:
            return "Записывает текст в DOM без интерпретации пользовательских данных как HTML."
        if "createElement" in s or "insertRow" in s:
            return "Создаёт DOM-элемент таблицы или формы для ответа API."
        if "token" in s:
            return "Читает или обновляет токен только в памяти текущей вкладки."
        if "function " in s:
            return "Объявляет функцию интерфейса для загрузки, отображения или изменения данных."
        return "Продолжает выражение JavaScript или завершает его блок."
    if suffix == ".css":
        return "Определяет внешний вид элемента панели; правило действует только на статическую страницу gateway."
    if suffix == ".py":
        if s.startswith('"""') or s.startswith("#"):
            return "Поясняет назначение приёмника, теста или следующей функции."
        if s.startswith("import ") or s.startswith("from "):
            return "Подключает модуль стандартной библиотеки или локальный код приёмника."
        if s.startswith("def ") or s.startswith("class "):
            return "Объявляет функцию или класс для проверки, хранения либо обработки HTTP-запроса."
        if "hmac." in s or "hashlib." in s:
            return "Вычисляет или проверяет HMAC-SHA256 по времени и исходному телу запроса."
        if "connection.execute" in s or "sqlite3.connect" in s:
            return "Выполняет операцию SQLite с параметрами, сохраняя события по уникальному ID."
        if "send_error" in s or "send_response" in s:
            return "Задаёт HTTP-статус подтверждения или отказа приёмника."
        if s.startswith("if ") or s.startswith("elif "):
            return "Проверяет входные данные или выбирает следующую ветку обработки."
        if s.startswith("return "):
            return "Возвращает результат проверки или обработки вызывающему коду."
        return "Продолжает выражение Python или завершает текущий блок."
    if suffix == ".sql":
        if s.upper().startswith("CREATE TABLE"):
            return "Создаёт таблицу в базе данного сервиса."
        if s.upper().startswith("CREATE INDEX"):
            return "Создаёт индекс для ускорения указанного запроса."
        if "PRIMARY KEY" in s.upper():
            return "Задаёт первичный ключ записи."
        if "FOREIGN KEY" in s.upper():
            return "Связывает запись с таблицей внутри той же базы."
        if "UNIQUE" in s.upper():
            return "Запрещает дублирование указанного значения или набора полей."
        if s.startswith(")"):
            return "Завершает объявление таблицы и её ограничений."
        column = s.split(" ", 1)[0]
        return f"Объявляет столбец `{column}`; SQL-тип и ограничение NULL записаны рядом."
    if suffix in (".yml", ".yaml"):
        if s.startswith("#"):
            return "Поясняющий комментарий конфигурации."
        if s.startswith("-"):
            return "Элемент YAML-списка или команда healthcheck."
        if ":" in s:
            key, value = s.split(":", 1)
            if not value.strip():
                return f"Открывает вложенную группу настройки «{key}»."
            if "${" in value:
                return "Берёт значение из переменной окружения; после двоеточия внутри ${...} указан локальный вариант."
            return f"Задаёт значение параметра «{key}» для контейнера или Spring."
        return "Продолжает настройку YAML, начатую выше."
    if suffix == ".gradle":
        if "implementation " in s or "runtimeOnly " in s or "testImplementation " in s:
            artifact = re.search(r"['\"]([^'\"]+:[^'\"]+)['\"]", s)
            if artifact:
                return f"Подключает `{artifact.group(1)}` для соответствующего этапа сборки."
            return "Подключает платформу версий или библиотеку для указанного этапа сборки."
        if "plugin" in s or "apply" in s:
            return "Подключает или настраивает Gradle-плагин модуля."
        if "include " in s:
            return "Добавляет названный модуль в многомодульную сборку."
        if s == "}":
            return "Закрывает блок конфигурации Gradle."
        return "Задаёт параметр сборки или продолжает выражение Gradle."
    if suffix == "Dockerfile":
        return {
            "FROM": "Выбирает базовый образ или этап многослойной сборки.",
            "WORKDIR": "Задаёт рабочий каталог для следующих команд контейнера.",
            "COPY": "Копирует файлы в текущий этап образа.",
            "RUN": "Выполняет команду сборки и сохраняет результат в образе.",
            "ENTRYPOINT": "Задаёт команду запуска процесса внутри контейнера.",
        }.get(s.split(" ", 1)[0], "Продолжает команду сборки предыдущей строки.")
    if suffix == ".env":
        return "Показывает имя переменной окружения и пример локального значения."
    return "Задаёт имя или значение настройки проекта."


def render_file(path: Path) -> str:
    relative = path.relative_to(ROOT).as_posix()
    lines = path.read_text(encoding="utf-8").splitlines()
    nonempty = [(number, line) for number, line in enumerate(lines, 1) if line.strip()]
    result = [
        f"<details><summary><code>{html.escape(relative)}</code> — {len(nonempty)} непустых строк</summary>",
        "",
        "| Строка | Исходный текст | Пояснение |",
        "| ---: | --- | --- |",
    ]
    suffix = ".env" if path.name == ".env.example" else path.name if path.name == "Dockerfile" else path.suffix
    for number, source in nonempty:
        explanation = describe_java(source) if suffix == ".java" else describe_config(source, suffix)
        escaped = html.escape(source).replace("|", "&#124;")
        result.append(f"| [L{number}]({relative}#L{number}) | <code>{escaped}</code> | {explanation} |")
    result.extend(["", "</details>", ""])
    return "\n".join(result)


def main() -> None:
    files = [ROOT / "settings.gradle", ROOT / "build.gradle", ROOT / "Dockerfile",
             ROOT / "compose.yaml", ROOT / "compose.webhook.yaml", ROOT / ".env.example",
             ROOT / "docker/postgres-init.sql", ROOT / "docker/Healthcheck.java",
             ROOT / "tools/webhook_receiver.py", ROOT / "tools/test_webhook_receiver.py",
             ROOT / "tools/audit_javadoc.py"]
    for module in MODULES:
        files.extend(files_for(module))
    body = [
        "## Построчный атлас файлов",
        "",
        "Каждая **непустая физическая строка** исходников, тестов, миграций и конфигурации перечислена ниже отдельно с номером, точной записью и пояснением. Пустые строки лишь разделяют блоки и не меняют поведение. Таблицы свёрнуты по файлам, чтобы сначала можно было прочитать архитектуру и сценарии выше. Для понимания нескольких строк, составляющих одно выражение, читайте соседние строки вместе с подробной картой методов в предыдущем разделе.",
        "",
        "Атлас генерируется командой `python tools/generate_line_guide.py` из каталога `backend`; после изменения исходников её нужно повторить, чтобы номера и текст оставались точными.",
        "",
    ]
    body.extend(render_file(path) for path in files)
    generated = "\n".join(body).rstrip() + "\n"
    original = README.read_text(encoding="utf-8")
    if START in original and END in original:
        before, rest = original.split(START, 1)
        _, after = rest.split(END, 1)
        updated = before.rstrip() + "\n\n" + START + "\n" + generated + END + after
    else:
        updated = original.rstrip() + "\n\n" + START + "\n" + generated + END + "\n"
    README.write_text(updated, encoding="utf-8")
    print(f"Updated {README}: {len(files)} files, {sum(1 for p in files for line in p.read_text(encoding='utf-8').splitlines() if line.strip())} source lines")


if __name__ == "__main__":
    main()
