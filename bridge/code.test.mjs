// Runs Code.gs against a small in-memory copy of the Google services: node --test bridge
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { gzipSync, gunzipSync } from 'node:zlib';
import { test } from 'node:test';
import vm from 'node:vm';

const SECRET = 'test-secret';
const sha = (text) => createHash('sha256').update(text).digest();
const source = readFileSync(new URL('./Code.gs', import.meta.url), 'utf8')
  .replace('__SECRET_SHA256__', sha(SECRET).toString('hex'));

function start({ code = source, broken = false, grid = 1000 } = {}) {
  const sheets = new Map();
  const written = [];
  const calls = [];
  const store = (value) => {
    written.push(value);
    if (typeof value === 'string' && value.startsWith("'")) return value.slice(1);
    if (typeof value === 'string' && value.startsWith('=')) return '#FORMULA#';
    return value;
  };
  const makeSheet = () => {
    const rows = [];
    let maxRows = grid;
    return {
      getMaxRows: () => maxRows, insertRowsAfter: (_, n) => { maxRows += n; },
      rows, setFrozenRows() {}, appendRow: (row) => rows.push(row.map(store)), clear: () => { rows.length = 0; },
      getLastRow: () => { let n = rows.length; while (n > 0 && (!rows[n - 1] || rows[n - 1].every((v) => v === '' || v === undefined))) n--; return n; },
      getRange: (r, c, n, w) => ({
        clearContent: () => { for (let i = 0; i < n; i++) rows[r - 1 + i] = []; },
        getValues: () => rows.slice(r - 1, r - 1 + n).map((row) => row.slice(c - 1, c - 1 + w)),
        setValues: (values) => { calls.push(n); if (r + n - 1 > maxRows) throw new Error('out of the grid'); values.forEach((row, i) => { rows[r - 1 + i] = row.map(store); }); },
      }),
    };
  };
  const book = {
    getSheetByName: (name) => sheets.get(name) ?? null,
    insertSheet: (name) => { if (broken) throw new Error('Sheet 1keK3 owned by ana@example.com'); sheets.set(name, makeSheet()); return sheets.get(name); },
  };
  const context = vm.createContext({
    SpreadsheetApp: { getActiveSpreadsheet: () => book, flush() {} },
    LockService: { getScriptLock: () => ({ tryLock: () => true, releaseLock() {} }) },
    Utilities: {
      base64Decode: (text) => [...Buffer.from(text, 'base64')], newBlob: (bytes) => ({ bytes }),
      ungzip: (blob) => ({ getDataAsString: () => gunzipSync(Buffer.from(blob.bytes)).toString() }),
      DigestAlgorithm: { SHA_256: 1 }, computeDigest: (_, text) => [...sha(text)].map((b) => (b > 127 ? b - 256 : b)) },
    ContentService: { MimeType: { JSON: 1 }, createTextOutput: (body) => ({ setMimeType: () => JSON.parse(body) }) },
  });
  vm.runInContext(code, context);
  const post = (body) => context.doPost({ postData: { contents: typeof body === 'string' ? body : JSON.stringify(body) } });
  return { post, call: (action, rest) => post({ secret: SECRET, action, ...rest }), rows: (name = 'Movimientos') => sheets.get(name)?.rows ?? [], written, calls };
}

const change = (uid, rest = {}) => ({
  uid, changedAt: 1, deleted: false, date: '2026-12-13', concept: 'Tienda', category: 'Otros', type: 'Gasto',
  amountMinor: -1234, account: 'B100', internal: false, ...rest,
});

test('a wrong or missing secret changes nothing', () => {
  const { post, rows } = start();
  for (const secret of ['nope', '', undefined, null, 5, {}]) {
    assert.deepEqual(post({ secret, action: 'push', changes: [change('a')] }), { ok: false, error: 'denied' });
  }
  assert.equal(post('not json').ok, false);
  assert.equal(rows().length, 0);
});

test('sending the same change twice keeps one row', () => {
  const { call, rows } = start();
  call('push', { changes: [change('a'), change('a')] });
  call('push', { changes: [change('a')] });
  assert.equal(rows().length, 2);
});

test('new rows are written together, also past the end of the grid', () => {
  const { call, rows, calls } = start({ grid: 120 });
  const batch = (from) => Array.from({ length: 100 }, (_, i) => change(`n${from + i}`, { amountMinor: from + i }));
  assert.equal(call('push', { changes: batch(0) }).ok, true);
  assert.equal(call('push', { changes: batch(100) }).ok, true);
  assert.deepEqual(calls, [100, 100]);
  assert.equal(rows().length, 201);
  assert.deepEqual(call('pull', { since: 0 }).changes.map((c) => c.amountMinor), Array.from({ length: 200 }, (_, i) => i));
});

test('a movement created and corrected in the same batch keeps the correction', () => {
  const { call, rows } = start();
  call('push', { changes: [change('old')] });
  call('push', { changes: [change('a'), change('b'), change('a', { changedAt: 2, concept: 'Bien' }), change('old', { changedAt: 2, concept: 'Mejor' })] });
  assert.deepEqual(rows().slice(1).map((row) => [row[0], row[4]]), [['old', 'Mejor'], ['a', 'Bien'], ['b', 'Tienda']]);
});

test('a late older change does not overwrite a newer one', () => {
  const { call } = start();
  call('push', { changes: [change('a', { changedAt: 5, concept: 'Nuevo' })] });
  call('push', { changes: [change('a', { changedAt: 3, concept: 'Viejo' })] });
  assert.equal(call('pull', { since: 0 }).changes[0].concept, 'Nuevo');
});

test('pull returns only what changed since the last time, in order', () => {
  const { call } = start();
  call('push', { changes: [change('a'), change('b')] });
  const first = call('pull', { since: 0 });
  assert.deepEqual(first.changes.map((c) => c.uid), ['a', 'b']);
  call('push', { changes: [change('a', { changedAt: 9, deleted: true })] });
  const second = call('pull', { since: first.changes.at(-1).order });
  assert.deepEqual(second.changes.map((c) => [c.uid, c.deleted]), [['a', true]]);
});

test('amounts survive the round trip to the cent', () => {
  const { call } = start();
  const amounts = [-1, 29, -1005, 8_057, 123_456_789];
  call('push', { changes: amounts.map((amountMinor, i) => change(`n${i}`, { amountMinor })) });
  assert.deepEqual(call('pull', { since: 0 }).changes.map((c) => c.amountMinor), amounts);
});

test('text is never written as a formula', () => {
  const { call, rows } = start();
  const concept = '=IMPORTXML("http://example.com")';
  call('push', { changes: [change('a', { concept })] });
  assert.equal(rows()[1][4], concept);
});

test('one invalid change rejects the whole batch', () => {
  const { call, rows } = start();
  const bad = [{ uid: '../x' }, { amountMinor: 1.5 }, { date: '13/12/2026' }, { concept: 'x'.repeat(301) }, { deleted: 'no' }];
  for (const rest of bad) assert.equal(call('push', { changes: [change('ok'), change('b', rest)] }).ok, false);
  assert.ok(rows().length <= 1);
  assert.equal(call('push', { changes: Array.from({ length: 201 }, (_, i) => change(`x${i}`)) }).ok, false);
});

test('no text of a change can become a formula', () => {
  const { call, rows } = start();
  const texts = { category: '=1+1', type: '+1', account: '@SUM(A1)' };
  call('push', { changes: [change('007', texts)] });
  assert.deepEqual([rows()[1][0], rows()[1][5], rows()[1][6], rows()[1][8]], ['007', '=1+1', '+1', '@SUM(A1)']);
  for (const uid of ['-1', '', '=a', 'a b']) assert.equal(call('push', { changes: [change(uid)] }).error, 'bad change');
});

test('a script without its hash answers nobody', () => {
  const { post } = start({ code: readFileSync(new URL('./Code.gs', import.meta.url), 'utf8') });
  for (const secret of [SECRET, '__SECRET_SHA256__', '']) assert.equal(post({ secret, action: 'ping' }).error, 'denied');
});

test('unexpected failures do not tell internal details', () => {
  const { call } = start({ broken: true });
  assert.deepEqual(call('pull', { since: 0 }), { ok: false, error: 'internal error' });
  assert.equal(call('push', { changes: 'x' }).error, 'bad changes');
});

test('long lists come in pages', () => {
  const { call } = start();
  for (let i = 0; i < 3; i++) call('push', { changes: Array.from({ length: 200 }, (_, j) => change(`m${i}-${j}`)) });
  const first = call('pull', { since: 0 });
  assert.equal(first.more, true);
  const second = call('pull', { since: first.changes.at(-1).order });
  assert.equal(second.more, false);
  assert.equal(first.changes.length + second.changes.length, 600);
});

test('notes travel, can be deleted and never become a formula', () => {
  const { call, rows } = start();
  const note = () => call('pull', { since: 0 }).changes[0].note;
  call('push', { changes: [change('a', { note: '=HYPERLINK("http://example.com")' })] });
  assert.equal(rows()[1][11], '=HYPERLINK("http://example.com")');
  assert.equal(note(), '=HYPERLINK("http://example.com")');
  call('push', { changes: [change('a', { changedAt: 2 })] });
  assert.equal(note(), '=HYPERLINK("http://example.com")', 'an app without notes does not delete it');
  call('push', { changes: [change('a', { changedAt: 3, note: '' })] });
  assert.equal(note(), '');
  for (const bad of ['x'.repeat(301), 5, null]) assert.equal(call('push', { changes: [change('b', { note: bad })] }).error, 'bad change');
});

test('a sheet from before the notes keeps its rows and gains the column', () => {
  const { call, rows } = start();
  call('push', { changes: [change('a')] });
  rows().forEach((row) => { row.length = 11; });
  assert.equal(call('pull', { since: 0 }).changes[0].note, '');
  assert.equal(rows()[0][11], 'Nota');
  call('push', { changes: [change('b', { note: 'con Ana' })] });
  assert.deepEqual(call('pull', { since: 0 }).changes.map((c) => [c.uid, c.note]), [['a', ''], ['b', 'con Ana']]);
});

test('a compressed list is accepted and checked like a plain one', () => {
  const { post, call, rows } = start();
  const pack = (value) => gzipSync(Buffer.from(JSON.stringify(value))).toString('base64');
  assert.equal(post({ secret: SECRET, action: 'push', gz: pack([change('a'), change('b')]) }).ok, true);
  assert.equal(rows().length, 3);
  assert.equal(post({ secret: SECRET, action: 'push', gz: pack([change('=x')]) }).error, 'bad change');
  assert.equal(post({ secret: SECRET, action: 'push', gz: pack(Array.from({ length: 201 }, (_, i) => change(`m${i}`))) }).error, 'bad changes');
  assert.equal(post({ secret: SECRET, action: 'push', gz: 'no es gzip' }).error, 'bad request');
  assert.equal(post({ secret: SECRET, action: 'push', gz: pack('x'.repeat(1_100_000)) }).error, 'bad request');
  assert.equal(post({ secret: 'nope', action: 'push', gz: pack([change('c')]) }).error, 'denied');
  assert.equal(call('pull', { since: 0 }).changes.length, 2);
});

test('an oversized compressed body is refused before unpacking', () => {
  const { post, rows } = start();
  assert.equal(post({ secret: SECRET, action: 'push', gz: 'A'.repeat(250_001) }).error, 'bad request');
  assert.equal(rows().length, 0);
});

test('ping tells the version of the script', () => {
  const { call } = start();
  assert.deepEqual(call('ping'), { ok: true, version: 2 });
});

test('control characters are replaced, tabs and line breaks stay', () => {
  const { call, rows } = start();
  call('push', { changes: [change('a', { concept: 'Ti\u0000e\u0007nda', note: 'línea 1\nlínea\t2\u007f' })] });
  assert.equal(rows()[1][4], 'Ti e nda');
  assert.equal(rows()[1][11], 'línea 1\nlínea\t2 ');
});

const edit = (uid, rest = {}) => ({ uid, editedAt: 10, ...rest });

test('after an edit from the workbook a formula-like shop and the date stay text', () => {
  const { call, rows, written } = start();
  call('push', { changes: [change('a', { concept: '=SUM(1,1)', account: '+cuenta' })] });
  const before = written.length;
  assert.equal(call('edits', { edits: [edit('a', { category: '@Otra', note: '=1+1' })] }).applied, 1);
  const rewritten = written.slice(before);
  for (const value of ['2026-12-13', '=SUM(1,1)', '@Otra', '+cuenta', '=1+1']) assert.ok(rewritten.includes(`'${value}`), value);
  assert.ok(!rewritten.some((value) => typeof value === 'string' && value.startsWith("''")), 'no doubled apostrophe');
  assert.deepEqual([rows()[1][3], rows()[1][4], rows()[1][5], rows()[1][12]], ['2026-12-13', '=SUM(1,1)', '@Otra', '=1+1']);
});

test('an edit from the workbook changes the category and keeps its own note apart from the phone note', () => {
  const { call, rows } = start();
  call('push', { changes: [change('a', { note: 'de la app' })] });
  assert.deepEqual(call('edits', { edits: [edit('a', { category: 'Comida/Ocio', note: 'del Excel' })] }), { ok: true, applied: 1 });
  assert.deepEqual([rows()[1][5], rows()[1][11], rows()[1][12], rows()[1][13]], ['Comida/Ocio', 'de la app', 'del Excel', 10]);
  assert.deepEqual(call('pullEdits', { since: 0 }).edits, [{ uid: 'a', category: 'Comida/Ocio', note: 'del Excel', editedAt: 10 }]);
  assert.deepEqual(call('pullEdits', { since: 10 }).edits, []);
});

test('the workbook never overwrites a newer change of the phone, and the phone keeps the notes of the workbook', () => {
  const { call, rows } = start();
  call('push', { changes: [change('a', { changedAt: 20, category: 'Otros' })] });
  assert.equal(call('edits', { edits: [edit('a', { category: 'Gaming' })] }).applied, 0);
  assert.equal(rows()[1][5], 'Otros');
  call('push', { changes: [change('b', { changedAt: 1 })] });
  call('edits', { edits: [edit('b', { note: 'mía' })] });
  call('push', { changes: [change('b', { changedAt: 30, concept: 'Nuevo' })] });
  assert.deepEqual([rows()[2][4], rows()[2][12], rows()[2][13]], ['Nuevo', 'mía', 10]);
  assert.equal(call('edits', { edits: [edit('zzz', { category: 'Gaming' })] }).applied, 0);
});

test('invalid edits are rejected whole', () => {
  const { call } = start();
  call('push', { changes: [change('a')] });
  for (const bad of [{ uid: '=x' }, { editedAt: 1.5 }, { category: 5 }, { note: 'x'.repeat(301) }]) assert.equal(call('edits', { edits: [edit('a'), edit('a', bad)] }).error, 'bad edits');
  assert.equal(call('edits', { edits: Array.from({ length: 201 }, () => edit('a')) }).error, 'bad edits');
});

test('the investments tab is written whole, with a total, and read back', () => {
  const { call, rows } = start();
  const row = (name, invested, value) => ({ name, type: 'Fondo', account: 'MyInvestor', symbol: '', investedMinor: invested, valueMinor: value, units: 2.5 });
  assert.equal(call('investments', { rows: [row('Uno', 100_00, 120_00), row('=Dos', 50_00, 40_00)], at: Date.UTC(2026, 11, 14) }).ok, true);
  assert.deepEqual(rows('Inversiones').map((r) => r[0]), ['Nombre', 'Uno', '=Dos', 'Total']);
  assert.deepEqual([rows('Inversiones')[3][3], rows('Inversiones')[3][4]], [150, 160]);
  call('investments', { rows: [row('Solo', 1_00, 2_00)], at: 1 });
  assert.equal(rows('Inversiones').length, 3);
  assert.deepEqual(call('pullInvestments').rows.map((r) => [r.name, r.valueMinor]), [['Solo', 200]]);
  for (const bad of [[{ name: 'x' }], [{ ...row('a', 1.5, 1) }], 'x']) assert.equal(call('investments', { rows: bad, at: 1 }).error, 'bad rows');
});

test('old rows move to the archive and the rest stays, as text', () => {
  const { call, rows } = start();
  call('push', { changes: [change('old', { date: '2020-01-05' }), change('new', { date: '2026-05-05' }), change('mid', { date: '2021-03-03' })] });
  assert.equal(call('archive', { before: '2024-12-14' }).moved, 2);
  assert.deepEqual(rows().slice(1).filter((r) => r.length).map((r) => [r[0], r[3]]), [['new', '2026-05-05']]);
  assert.deepEqual(rows('Archivo').slice(1).map((r) => r[0]), ['old', 'mid']);
  assert.equal(call('archive', { before: '2024-12-14' }).moved, 0);
  assert.equal(call('archive', { before: 'ayer' }).error, 'bad date');
  assert.equal(call('stats').rows, 1);
});

test('stats counts live rows and their sum', () => {
  const { call } = start();
  call('push', { changes: [change('a', { amountMinor: -1000 }), change('b', { amountMinor: 250 }), change('c', { deleted: true })] });
  assert.deepEqual(call('stats'), { ok: true, rows: 2, deleted: 1, sumMinor: -750, maxOrder: 3, version: 2 });
});
