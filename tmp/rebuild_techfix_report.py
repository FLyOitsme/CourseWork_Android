from pathlib import Path
from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_CELL_VERTICAL_ALIGNMENT, WD_ROW_HEIGHT_RULE
from docx.enum.style import WD_STYLE_TYPE
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt

ROOT = Path(r'C:/Users/FLyO/Documents/CourseWork_Android')
SHOTS = sorted(Path(r'C:/Users/FLyO/Documents/Курсовой мобилки').glob('*.png'))
OUT = ROOT / 'output/docx/Итоговый отчет TechFix.docx'
assert len(SHOTS) == 12

doc = Document()
sec = doc.sections[0]
sec.page_width, sec.page_height = Cm(21), Cm(29.7)
sec.left_margin, sec.right_margin = Cm(3), Cm(1.5)
sec.top_margin, sec.bottom_margin = Cm(2), Cm(2)
sec.footer_distance = Cm(1)
sec.different_first_page_header_footer = True

def set_font(style, size=14, bold=False):
    style.font.name = 'Times New Roman'
    style.font.size = Pt(size)
    style.font.bold = bold
    style.element.rPr.rFonts.set(qn('w:eastAsia'), 'Times New Roman')

normal = doc.styles['Normal']
set_font(normal)
normal.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
normal.paragraph_format.first_line_indent = Cm(1.25)
normal.paragraph_format.line_spacing = 1.5
normal.paragraph_format.space_after = Pt(0)
for name in ('Heading 1', 'Heading 2'):
    st = doc.styles[name]
    set_font(st, 14, True)
    st.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT
    st.paragraph_format.first_line_indent = Cm(0)
    st.paragraph_format.line_spacing = 1.2
    st.paragraph_format.space_before = Pt(12)
    st.paragraph_format.space_after = Pt(10)
    st.paragraph_format.keep_with_next = True
caption = doc.styles.add_style('Подпись рисунка', WD_STYLE_TYPE.PARAGRAPH)
set_font(caption, 12)
caption.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.CENTER
caption.paragraph_format.first_line_indent = Cm(0)
caption.paragraph_format.line_spacing = 1.0
caption.paragraph_format.space_before = Pt(5)
caption.paragraph_format.space_after = Pt(10)
caption.paragraph_format.keep_with_next = False
placeholder_style = doc.styles.add_style('Подсказка для иллюстрации', WD_STYLE_TYPE.PARAGRAPH)
set_font(placeholder_style, 12)
placeholder_style.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.CENTER
placeholder_style.paragraph_format.first_line_indent = Cm(0)
placeholder_style.paragraph_format.line_spacing = 1.1

footer = sec.footer.paragraphs[0]
footer.alignment = WD_ALIGN_PARAGRAPH.CENTER
footer.paragraph_format.first_line_indent = Cm(0)
field = OxmlElement('w:fldSimple')
field.set(qn('w:instr'), 'PAGE')
footer._p.append(field)

def text(value='', bold_label=None):
    p = doc.add_paragraph(style='Normal')
    if bold_label:
        p.add_run(bold_label).bold = True
    p.add_run(value)
    return p

def heading(value):
    doc.add_heading(value, 1)

def new_page():
    doc.add_page_break()

def shade(cell, fill='F5F5F5'):
    tc_pr = cell._tc.get_or_add_tcPr()
    el = OxmlElement('w:shd')
    el.set(qn('w:fill'), fill)
    tc_pr.append(el)

def border(cell):
    tc_pr = cell._tc.get_or_add_tcPr()
    borders = OxmlElement('w:tcBorders')
    for edge in ('top','left','bottom','right'):
        e = OxmlElement('w:' + edge)
        for key,val in (('val','single'),('sz','6'),('color','AAAAAA')):
            e.set(qn('w:'+key),val)
        borders.append(e)
    tc_pr.append(borders)

def placeholder(label, width=13.8, height=12):
    t = doc.add_table(rows=1, cols=1)
    t.autofit = False
    t.columns[0].width = Cm(width)
    t.rows[0].height = Cm(height)
    t.rows[0].height_rule = WD_ROW_HEIGHT_RULE.EXACTLY
    t.rows[0]._tr.get_or_add_trPr().append(OxmlElement('w:cantSplit'))
    cell = t.cell(0,0)
    cell.width = Cm(width)
    cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER
    shade(cell)
    border(cell)
    p = cell.paragraphs[0]
    p.style = placeholder_style
    p.add_run('МЕСТО ДЛЯ СКРИНШОТА\n' + label)
    return t

def picture(index, width=7.1):
    p = doc.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    p.paragraph_format.first_line_indent = Cm(0)
    p.paragraph_format.space_after = Pt(0)
    p.add_run().add_picture(str(SHOTS[index]), width=Cm(width))

def pair(left, right, labels, placeholder_flags=(False,False), height=12, captions=None):
    t = doc.add_table(rows=1, cols=2)
    t.autofit = False
    for col in t.columns: col.width = Cm(8.15)
    row = t.rows[0]
    row._tr.get_or_add_trPr().append(OxmlElement('w:cantSplit'))
    for i, index in enumerate((left,right)):
        cell = row.cells[i]
        cell.width = Cm(8.15)
        cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER
        p = cell.paragraphs[0]
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p.paragraph_format.first_line_indent = Cm(0)
        if placeholder_flags[i]:
            row.height = Cm(height)
            row.height_rule = WD_ROW_HEIGHT_RULE.AT_LEAST
            shade(cell)
            border(cell)
            p.style = placeholder_style
            p.add_run('МЕСТО ДЛЯ СКРИНШОТА\n' + labels[i])
        else:
            p.add_run().add_picture(str(SHOTS[index]), width=Cm(5.5))
        if captions:
            cp = cell.add_paragraph(style='Подпись рисунка')
            cp.add_run(f'Рисунок {captions[i][0]} – {captions[i][1]}')
    return t

def cap(number, label):
    p = doc.add_paragraph(style='Подпись рисунка')
    p.add_run(f'Рисунок {number} – {label}')

def note(value):
    p = text(value)
    p.paragraph_format.space_before = Pt(8)

# 1. Титульная страница: персональные сведения оставлены для заполнения.
p = doc.add_paragraph()
p.alignment = WD_ALIGN_PARAGRAPH.CENTER
p.paragraph_format.first_line_indent = Cm(0)
p.paragraph_format.space_before = Pt(8)
p.add_run('________________________________________\n'
          'наименование образовательной организации\n\n'
          '________________________________________\n'
          'кафедра')
p = doc.add_paragraph()
p.alignment = WD_ALIGN_PARAGRAPH.CENTER
p.paragraph_format.first_line_indent = Cm(0)
p.paragraph_format.space_before = Pt(112)
p.add_run('ОТЧЁТ').bold = True
p.add_run('\nпо дисциплине «Разработка мобильных приложений»\n'
          'Разработка мобильного приложения «TechFix»')
p = doc.add_paragraph()
p.alignment = WD_ALIGN_PARAGRAPH.RIGHT
p.paragraph_format.first_line_indent = Cm(0)
p.paragraph_format.space_before = Pt(140)
p.add_run('Выполнил: __________________________\n'
          'Группа: ___________________________\n\n'
          'Проверил: __________________________')
p = doc.add_paragraph()
p.alignment = WD_ALIGN_PARAGRAPH.CENTER
p.paragraph_format.first_line_indent = Cm(0)
p.paragraph_format.space_before = Pt(115)
p.add_run('________________ 2026 г.')

# 2. Название, цель, проектирование.
new_page()
text('разработка мобильного приложения «TechFix» для клиента сервисной мастерской.', 'Название: ')
text('спроектировать интерфейс, реализовать клиентскую и серверную части приложения и проверить основные пользовательские сценарии.', 'Цель: ')
heading('1 Проектирование интерфейса')
text('Тема проекта — мобильное приложение для сервисной мастерской. Пользователю необходимо быстро найти услугу, выбрать устройство, записаться на ремонт и видеть ход выполнения заказа. Поэтому структура интерфейса строится вокруг последовательного сценария: главная страница, каталог услуг, форма записи, список заказов и профиль.')
text('В нижней панели находятся пять основных разделов: «Главная», «Заказы», «Запись», «Услуги» и «Профиль». Дополнительные экраны подробностей заказа и подтверждения записи открываются из соответствующих разделов. Для экрана записи предусмотрены три шага: выбор устройства и услуги, выбор филиала с комментарием, затем дата и время визита.')
text('Состояния интерфейса предусмотрены заранее: загрузка данных, пустой список, ошибка запроса и успешное выполнение действия. Клиент может выбрать светлую, тёмную или системную тему. В профиле доступны устройства, предстоящие визиты, сведения о мастерской и настройка уведомлений. Для недостающих макетов и схем в этом разделе оставлены области под иллюстрации, чтобы их можно было заменить готовыми материалами.')

# 3–9. Макеты интерфейса, как в образце: места для будущих скриншотов.
new_page(); placeholder('Компоненты: кнопки, поля, карточки, нижняя навигация',13.8,10); cap(1,'Компоненты интерфейса')
note('На рисунке 1 следует показать основные повторяемые элементы и их состояния. Из этих компонентов собираются экраны приложения.')
new_page(); pair(None,None,('Главный экран','Профиль'),(True,True),12.5); cap(2,'Главный экран и профиль')
note('На главном экране располагаются активный ремонт и переход к записи; профиль объединяет сведения клиента и настройки.')
new_page(); pair(None,None,('Каталог услуг','Карточка услуги'),(True,True),12.5); cap(3,'Каталог и карточка услуги')
note('В каталоге пользователь ищет нужную работу и переходит к записи на ремонт выбранного устройства.')
new_page(); placeholder('Список заказов с разными статусами',13.8,9); cap(4,'Заказы клиента')
note('В списке заказов отображаются активные и завершённые обращения. Нажатие на строку открывает подробности.')
placeholder('Состояние при отсутствии заказов',13.8,6); cap(5,'Пустой список заказов')
new_page(); placeholder('Три шага формы записи на ремонт',13.8,12); cap(6,'Оформление записи')
note('Перед отправкой клиент видит итог выбранных параметров. Если обязательное поле не заполнено, переход к следующему шагу недоступен.')
new_page(); placeholder('Профиль с устройствами, визитами и настройками',13.8,12); cap(7,'Профиль пользователя')
note('Список устройств можно пополнить в профиле. Достаточно указать модель; серийный номер вводится при наличии.')
new_page(); placeholder('История и подробности заказа',13.8,9); cap(8,'История заказов')
note('Карточка заказа показывает услугу, устройство, статус, прогресс и последовательность событий ремонта.')
placeholder('Ближайшие записи клиента',13.8,6); cap(9,'Предстоящие визиты')

# 10. Разработка клиентской части.
new_page(); heading('2 Разработка клиентской части')
text('Клиентская часть реализована как нативное Android-приложение на Java. Проект использует AndroidX, Material 3, XML-разметки и ViewBinding. Минимальная версия платформы — Android 7.0 (API 24), компиляция выполняется с Android API 35. Одна MainActivity содержит NavHostFragment и связывает основные разделы с нижним меню.')
text('Архитектура разделена на экранный слой, состояние формы и источник данных. Фрагменты отображают информацию и обрабатывают нажатия. BookingViewModel хранит шаг и параметры записи, а SavedStateHandle восстанавливает их после пересоздания экрана. Интерфейс TechFixRepository задаёт операции чтения и сохранения данных.')
text('ApiTechFixRepository выполняет HTTP-запросы в фоновом пуле и преобразует JSON в модели. FakeTechFixRepository возвращает демонстрационные данные без сети для локальных тестов. Обновление элементов интерфейса после запроса выполняется в главном потоке; ошибки загрузки и отправки показываются пользователю.')
text('В форме записи устройство выбирается по постоянному идентификатору. Новое устройство можно добавить прямо во время записи: общая форма запрашивает модель и необязательный серийный номер, затем список обновляется, а устройство выбирается автоматически. Каталог услуг поддерживает поиск, экран заказов — просмотр истории ремонта, а профиль показывает устройства, визиты и настройки уведомлений.')

# 11–15. Скриншоты текущего приложения.
new_page(); picture(0,7); cap(1,'Главный экран приложения')
note('Главная страница показывает активный ремонт и кнопку перехода к записи.')
new_page(); pair(8,9,('', ''),height=12.5,captions=((2,'Каталог услуг'),(3,'Поиск услуги')))
note('Строка поиска сокращает список услуг по названию. Из каталога можно перейти к записи на диагностику.')
new_page(); pair(7,1,('', ''),height=12.5,captions=((4,'Список заказов'),(5,'Выбор устройства и услуги')))
note('При открытии записи клиент сначала указывает своё устройство и работу мастерской.')
new_page(); pair(3,4,('', ''),height=12.5,captions=((6,'Комментарий к ремонту'),(7,'Выбор даты и времени')))
note('После выбора филиала пользователь добавляет пояснение мастеру, затем проверяет итог и подтверждает запись.')
new_page(); pair(5,None,('','Javadoc-комментарии в исходном коде'),(False,True),12.5,captions=((8,'Заказ в работе'),(9,'Документирование клиентской части')))
note('В исходном коде поясняются назначение методов, параметры и результаты операций. Место для снимка Javadoc оставлено для дополнения.')

# 16. Серверная часть.
new_page(); heading('3 Разработка серверной части')
text('Для хранения данных и обработки запросов реализована серверная часть на Java 17 и Spring Boot. Система состоит из восьми сервисов: api-gateway, auth-service, customer-service, catalog-service, request-service, schedule-service, notification-service и payment-service. Кроме них есть общая библиотека безопасности и консоль сотрудника.')
text('Сервисы разделены по предметным областям. Авторизация выдаёт подписанный токен, сервис клиентов хранит профили и устройства, каталог предоставляет услуги и филиалы. Сервис заявок создаёт обращения и изменяет их статусы, расписание управляет свободными интервалами, уведомления сообщают о событиях, а сервис платежей формирует счета. Gateway предоставляет общий адрес API и веб-панель сотрудника.')
text('Каждый сервис с данными использует собственную базу и миграции Flyway. Для локальной разработки применяется H2, а в Docker Compose — отдельные базы PostgreSQL. Контроллеры возвращают модели API, не открывая напрямую сущности базы. Доступ к данным клиента проверяется по владельцу токена; сотруднику разрешены административные операции.')
text('Когда клиент отправляет запись, сервер получает идентификаторы клиента, устройства, услуги и филиала, время визита и комментарий. Сервис проверяет связанные данные, бронирует время и создаёт заказ. Изменения статуса порождают события для уведомлений. Добавление устройства доступно владельцу профиля; отсутствие серийного номера допустимо. Локальный платёжный адаптер работает в демонстрационном режиме и не списывает реальные деньги.')

# 17. Тестирование с местами для подтверждающих скриншотов.
new_page(); heading('4 Тестирование')
text('Android-приложение проверялось локальными тестами JUnit и Robolectric. Тесты охватывают экраны, состояние записи, работу репозиториев, выбор и добавление устройств, уведомления и адаптацию интерфейса. Серверные тесты JUnit проверяют авторизацию, права доступа, API сервисов, миграции и операции над заявками, расписанием и счетами.')
text('При контрольном запуске 1 декабря 2026 года выполнены 91 тест Android и 38 серверных тестов; все 129 проверок завершились без ошибок. Ниже оставлены места для скриншотов результатов запуска команд Gradle.')
placeholder('Результат тестов backend: gradlew.bat test',13.8,4.7); cap(10,'Тестирование серверной части')
placeholder('Результат тестов Android: gradlew.bat :app:testDebugUnitTest',13.8,4.7); cap(11,'Тестирование приложения')
note('Далее приведены снимки экранов демонстрационного прогона и места для отсутствующих состояний. Иллюстрации интерфейса не заменяют автоматические тесты.')

# 18–26. Результаты работы приложения, как в образце.
new_page(); picture(6,7); cap(12,'Завершённый ремонт')
note('На экране подробностей виден итоговый статус заказа и ход выполненных работ.')
new_page(); picture(10,7); cap(13,'Выбор темы оформления')
note('Пользователь выбирает системную, светлую или тёмную тему в профиле.')
new_page(); picture(11,7); cap(14,'Профиль в светлой теме')
placeholder('Пустой список заказов или визитов',13.8,5); cap(15,'Пустое состояние списка')
new_page(); picture(2,7); cap(16,'Выбор филиала и комментарий')
note('Форма записи сохраняет выбранную услугу и устройство при переходе между шагами.')
new_page(); placeholder('Диалог добавления устройства во время записи',10.5,15); cap(17,'Добавление устройства')
note('Для создания устройства обязательна только модель; серийный номер можно оставить пустым.')
new_page(); placeholder('Экран успешного оформления записи',10.5,15); cap(18,'Подтверждение записи')
note('После отправки формы пользователь получает подтверждение с датой, временем и филиалом.')
new_page(); placeholder('Блок предстоящих визитов в профиле',10.5,15); cap(19,'Предстоящие визиты')
note('Профиль объединяет ближайшие записи на ремонт и контактную информацию мастерской.')
new_page(); placeholder('Системное уведомление об изменении статуса заказа',10.5,15); cap(20,'Уведомление о ремонте')
note('Получение уведомлений зависит от разрешения Android и настройки пользователя.')
new_page(); placeholder('Панель сотрудника: заявки и изменение статуса',10.5,15); cap(21,'Работа сотрудника с заказами')
note('Панель сотрудника используется для обработки заявок, просмотра клиентов и выставления счетов.')

# 27. Заключение.
new_page(); heading('Заключение')
text('В ходе работы создано нативное мобильное приложение TechFix и серверная система сервисной мастерской. Клиент может просматривать услуги и обращения, добавлять устройства, записываться на ремонт и следить за состоянием заказа. Реализованы светлая и тёмная темы, настройки уведомлений и обработка ошибок загрузки.')
text('Сервер разделён на сервисы предметной области, хранит данные клиентов и заявок, проверяет права доступа и предоставляет сотруднику инструменты для работы с ремонтами и счетами. Автоматические тесты подтвердили работу основных операций клиента и сервера.')
text('Для дальнейшего развития проекта остаются отдельный экран входа для произвольного клиента, проверка полного сценария на физическом устройстве и подключение реального платёжного провайдера при необходимости. Оставленные в отчёте места для недостающих макетов и скриншотов можно заполнить без изменения структуры документа.')

OUT.parent.mkdir(parents=True,exist_ok=True)
doc.save(OUT)
print(OUT)
