/* Состояние сессии живёт только в памяти вкладки: токен не попадает в URL или localStorage. */
let token = null;
let selectedTab = 'requests';
const $ = id => document.getElementById(id);

/** Показывает короткое сообщение операции без HTML из ответа сервера. */
function notice(message, error = false) {
  const box = $('notice');
  box.textContent = message;
  box.classList.toggle('error', error);
  box.hidden = false;
}

/** Отправляет запрос на тот же origin через gateway и прекращает сессию при 401. */
async function api(path, options = {}) {
  const headers = { Accept: 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  let response;
  try {
    response = await fetch(`/api/v1/${path}`, {
      method: options.method || 'GET', headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      credentials: 'omit', cache: 'no-store'
    });
  } catch { throw new Error('Сервис недоступен. Проверьте соединение и повторите.'); }
  if (response.status === 401 && token) logout();
  if (!response.ok) throw new Error(`HTTP ${response.status}: ${response.status === 403 ? 'недостаточно прав' : 'операция не выполнена'}`);
  return response.status === 204 ? null : response.json();
}

/** Создаёт текстовый узел, исключая вставку HTML из пользовательских данных. */
function cell(row, value, className) {
  const td = document.createElement('td');
  if (className) td.className = className;
  td.textContent = value == null ? '—' : String(value);
  row.append(td);
  return td;
}
function button(row, label, action, id) {
  const td = document.createElement('td');
  const control = document.createElement('button');
  control.type = 'button'; control.textContent = label;
  control.dataset.action = action; control.dataset.id = id;
  td.append(control); row.append(td);
}
function status(value) {
  const span = document.createElement('span');
  span.className = `status ${value}`;
  span.textContent = value;
  return span;
}
function date(value) { return value ? new Date(value).toLocaleString('ru-RU') : '—'; }
function money(cents) { return (cents / 100).toLocaleString('ru-RU', { style: 'currency', currency: 'RUB' }); }
function empty(tbody, count, label) {
  if (tbody.children.length) return;
  const row = tbody.insertRow(); const td = row.insertCell();
  td.colSpan = count; td.textContent = label; td.className = 'subtle';
}

/** Загружает и показывает заявки с допустимым следующим действием. */
async function loadRequests() {
  const items = await api('requests/all'); const tbody = $('requests-rows'); tbody.replaceChildren();
  for (const item of items) {
    const row = tbody.insertRow();
    cell(row, item.id, 'subtle'); cell(row, item.customerId);
    cell(row, `${item.deviceModel} / ${item.serviceName}`); cell(row, date(item.visitAt));
    const state = document.createElement('td'); state.append(status(item.status)); row.append(state);
    const actions = document.createElement('td');
    const choices = item.status === 'CONFIRMED' ? ['IN_PROGRESS', 'CANCELLED'] : item.status === 'IN_PROGRESS' ? ['DONE'] : [];
    for (const next of choices) {
      const control = document.createElement('button'); control.type = 'button';
      control.textContent = next; control.dataset.action = 'status'; control.dataset.id = item.id;
      control.dataset.status = next; actions.append(control, document.createTextNode(' '));
    }
    if (item.status === 'DONE') {
      const control = document.createElement('button'); control.type = 'button';
      control.textContent = 'Создать счёт'; control.dataset.action = 'invoice';
      control.dataset.id = item.id; control.dataset.customer = item.customerId; actions.append(control);
    }
    row.append(actions);
  }
  empty(tbody, 6, 'Заявок пока нет.');
}

/** Показывает клиентов и разрешает открыть принадлежащие им устройства. */
async function loadCustomers() {
  const items = await api('customers'); const tbody = $('customers-rows'); tbody.replaceChildren();
  for (const item of items) {
    const row = tbody.insertRow(); cell(row, item.id); cell(row, item.name);
    cell(row, item.phone); cell(row, item.clientSince); button(row, 'Устройства', 'devices', item.id);
  }
  empty(tbody, 5, 'Клиентов пока нет.');
}

/** Загружает справочники и наполняет выбор филиала для поиска свободных слотов. */
async function loadCatalog() {
  const [services, branches] = await Promise.all([api('services'), api('branches')]);
  const serviceRows = $('services-rows'); serviceRows.replaceChildren();
  for (const service of services) {
    const row = serviceRows.insertRow(); cell(row, service.name);
    cell(row, Number(service.priceFrom).toLocaleString('ru-RU', { style: 'currency', currency: 'RUB' }));
    cell(row, service.description);
  }
  empty(serviceRows, 3, 'Услуг пока нет.');
  const branchRows = $('branches-rows'); branchRows.replaceChildren();
  const select = $('slots-branch'); select.replaceChildren();
  for (const branch of branches) {
    const row = branchRows.insertRow(); cell(row, branch.id); cell(row, branch.name);
    const option = document.createElement('option'); option.value = branch.id;
    option.textContent = branch.name; select.append(option);
  }
  empty(branchRows, 2, 'Филиалов пока нет.');
  $('slots-result').hidden = true;
}

/** Показывает счета и позволяет оплатить ожидающий счёт после подтверждения. */
async function loadInvoices() {
  const items = await api('payments/invoices'); const tbody = $('invoices-rows'); tbody.replaceChildren();
  for (const item of items) {
    const row = tbody.insertRow(); cell(row, item.id, 'subtle'); cell(row, item.requestId, 'subtle');
    cell(row, item.customerId); cell(row, money(item.amountCents));
    const state = document.createElement('td'); state.append(status(item.status)); row.append(state);
    if (item.status === 'PENDING') button(row, 'Оплатить', 'pay', item.id); else cell(row, date(item.paidAt));
  }
  empty(tbody, 6, 'Счетов пока нет.');
}

/** Показывает журнал webhook, число попыток и безопасный код последней ошибки. */
async function loadNotifications() {
  const [config, items] = await Promise.all([api('notifications/webhook'), api('notifications/delivery')]);
  $('webhook-state').textContent = config.configured ? 'Внешняя доставка настроена.' : 'Внешняя доставка не настроена: события остаются во входящих клиента.';
  $('webhook-test').disabled = !config.configured;
  const tbody = $('notifications-rows'); tbody.replaceChildren();
  for (const item of items) {
    const row = tbody.insertRow(); cell(row, item.id, 'subtle');
    cell(row, `${item.customerId} / ${item.requestId}`); cell(row, `${item.type}: ${item.message}`);
    const state = document.createElement('td'); state.append(status(item.status)); row.append(state);
    cell(row, `${item.attempts}${item.lastError ? ` / ${item.lastError}` : ''}`);
    if (item.status === 'FAILED' || item.status === 'PENDING') button(row, 'Повторить', 'retry', item.id);
    else cell(row, item.deliveredAt ? date(item.deliveredAt) : date(item.nextAttemptAt));
  }
  empty(tbody, 6, 'Событий пока нет.');
}

/** Переключает раздел и запрашивает актуальные данные при каждом открытии. */
async function showTab(name) {
  selectedTab = name;
  for (const tab of document.querySelectorAll('[data-tab]')) {
    if (tab.dataset.tab === name) tab.setAttribute('aria-current', 'page');
    else tab.removeAttribute('aria-current');
  }
  for (const panel of document.querySelectorAll('.panel')) panel.hidden = panel.id !== `${name}-panel`;
  $('section-title').textContent = { requests: 'Заявки', customers: 'Клиенты', catalog: 'Каталог и расписание', invoices: 'Счета', notifications: 'Уведомления' }[name];
  try { await ({ requests: loadRequests, customers: loadCustomers, catalog: loadCatalog, invoices: loadInvoices, notifications: loadNotifications })[name](); }
  catch (error) { notice(error.message, true); }
}

/** Удаляет токен из памяти страницы и возвращает форму входа. */
function logout() {
  token = null; $('workspace').hidden = true; $('logout').hidden = true;
  $('login-view').hidden = false; $('login-form').reset();
}

$('login-form').addEventListener('submit', async event => {
  event.preventDefault(); const form = event.currentTarget; const data = new FormData(form);
  try {
    const session = await api('auth/login', { method: 'POST', body: { phone: data.get('phone'), password: data.get('password') } });
    form.reset();
    if (session.role !== 'STAFF') { notice('Эта панель доступна только сотруднику.', true); return; }
    token = session.accessToken; $('login-view').hidden = true; $('workspace').hidden = false;
    $('logout').hidden = false; $('notice').hidden = true; await showTab('requests');
  } catch (error) { notice(error.message, true); }
});
$('logout').addEventListener('click', logout);
$('refresh').addEventListener('click', () => showTab(selectedTab));
for (const tab of document.querySelectorAll('[data-tab]')) tab.addEventListener('click', () => showTab(tab.dataset.tab));
$('webhook-test').addEventListener('click', async () => {
  try { const result = await api('notifications/webhook/test', { method: 'POST' });
    notice(`Тестовое событие ${result.id} создано. Обновите журнал через несколько секунд.`); await showTab('notifications'); }
  catch (error) { notice(error.message, true); }
});
$('invoice-form').addEventListener('submit', async event => {
  event.preventDefault(); const form = event.currentTarget; const data = new FormData(form);
  const cents = value => Math.round(Number(value) * 100);
  const laborCents = cents(data.get('labor')); const partsCents = cents(data.get('parts'));
  if (!Number.isSafeInteger(laborCents) || !Number.isSafeInteger(partsCents) || laborCents <= 0 || partsCents < 0) {
    notice('Проверьте суммы счёта.', true); return;
  }
  try { await api('payments/invoices', { method: 'POST', body: {
    requestId: data.get('requestId'), customerId: data.get('customerId'), laborCents, partsCents
  } }); form.reset(); notice('Счёт создан.'); await showTab('invoices'); }
  catch (error) { notice(error.message, true); }
});
$('slots-form').addEventListener('submit', async event => {
  event.preventDefault(); const data = new FormData(event.currentTarget);
  const query = new URLSearchParams({ branchId: data.get('branchId'), date: data.get('date') });
  try {
    const slots = await api(`schedule/slots?${query}`); const box = $('slots-content'); box.replaceChildren();
    for (const slot of slots) {
      const item = document.createElement('p');
      item.textContent = `${date(slot.visitAt)} · мастер ${slot.masterId} · ${slot.available ? 'свободно' : 'занято'}`;
      box.append(item);
    }
    if (!slots.length) box.textContent = 'На эту дату интервалов нет.';
    $('slots-result').hidden = false;
  } catch (error) { notice(error.message, true); }
});
document.addEventListener('click', async event => {
  const control = event.target.closest('button[data-action]'); if (!control) return;
  const id = control.dataset.id;
  try {
    switch (control.dataset.action) {
      case 'status':
        await api(`requests/${encodeURIComponent(id)}/status`, { method: 'PATCH', body: { status: control.dataset.status } });
        notice('Статус заявки обновлён.'); await showTab('requests'); break;
      case 'invoice':
        await showTab('invoices'); $('invoice-form').elements.requestId.value = id;
        $('invoice-form').elements.customerId.value = control.dataset.customer;
        $('invoice-form').elements.labor.focus(); break;
      case 'devices': {
        const devices = await api(`customers/${encodeURIComponent(id)}/devices`);
        const box = $('devices-content'); box.replaceChildren();
        for (const device of devices) {
          const item = document.createElement('p'); item.textContent = `${device.model} · ${device.serial}${device.primary ? ' · основное' : ''}`;
          box.append(item);
        }
        if (!devices.length) box.textContent = 'Устройств пока нет.';
        $('devices').hidden = false; break;
      }
      case 'pay':
        if (confirm(`Подтвердить оплату счёта ${id}?`)) {
          await api(`payments/invoices/${encodeURIComponent(id)}/pay`, { method: 'POST' });
          notice('Оплата проведена.'); await showTab('invoices');
        } break;
      case 'retry':
        await api(`notifications/${encodeURIComponent(id)}/retry`, { method: 'POST' });
        notice('Событие возвращено в очередь.'); await showTab('notifications'); break;
    }
  } catch (error) { notice(error.message, true); }
});
