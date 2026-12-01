const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

/** Reproduces the browser clearing currentTarget while an async login waits. */
test('staff login survives currentTarget becoming null after submit', async () => {
  const elements = new Map();
  const element = id => {
    if (!elements.has(id)) {
      elements.set(id, {
        id, hidden: true, textContent: '', handlers: {},
        classList: { toggle() {} },
        addEventListener(name, callback) { this.handlers[name] = callback; },
        reset() { this.resetCount = (this.resetCount || 0) + 1; },
        replaceChildren() { this.children = []; },
        insertRow() {
          const row = { insertCell() { return {}; } };
          this.children.push(row);
          return row;
        }
      });
    }
    return elements.get(id);
  };
  const form = element('login-form');
  form.values = { phone: 'staff', password: 'secret-password' };
  const document = {
    getElementById: element,
    querySelectorAll() { return []; },
    addEventListener() {}
  };
  const context = {
    document,
    FormData: class { constructor(source) { this.values = source.values; } get(name) { return this.values[name]; } },
    fetch: async url => ({
      ok: true, status: 200,
      json: async () => url.endsWith('/auth/login')
        ? { role: 'STAFF', accessToken: 'test-token' } : []
    }),
    confirm: () => false
  };
  const script = fs.readFileSync(path.join(__dirname, '../../main/resources/static/admin/app.js'), 'utf8');
  vm.runInNewContext(script, context);
  const event = { currentTarget: form, preventDefault() {} };
  const pending = form.handlers.submit(event);
  event.currentTarget = null;
  await pending;
  assert.equal(form.resetCount, 1);
  assert.equal(element('workspace').hidden, false);
  assert.equal(element('login-view').hidden, true);
  assert.equal(element('notice').hidden, true);
});
