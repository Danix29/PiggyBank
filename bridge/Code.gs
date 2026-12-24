/**
 * PiggyBank bridge. Lives inside one private Google Sheet and can only touch that sheet.
 * The address is reachable from the Internet, so every request must carry the secret, whose hash is below.
 * @OnlyCurrentDoc
 */
const SECRET_SHA256 = '__SECRET_SHA256__';
const VERSION = 2; // grows when the script gains an action, so the tools can tell an old script
const SHEET_NAME = 'Movimientos';
const HEADER = ['ID', 'Orden', 'Borrado', 'Fecha', 'Concepto', 'Categoría', 'Tipo', 'Importe', 'Cuenta', 'Interno', 'Cambio', 'Nota', 'NotaExcel', 'EditadoExcel'];
const INVESTMENTS_SHEET = 'Inversiones';
const INVESTMENTS_HEADER = ['Nombre', 'Tipo', 'Cuenta', 'Invertido', 'Valor', 'Participaciones', 'Símbolo', 'Actualizado'];
const ARCHIVE_SHEET = 'Archivo';
const MAX_INVESTMENTS = 200;
const MAX_EDITS = 200;
const MAX_CHANGES = 200;
const PAGE = 500;
const MAX_UNPACKED = 1000000;
const MAX_GZ = 250000; // base64 characters accepted before unpacking
const KNOWN_ERRORS = ['bad changes', 'bad change', 'bad edits', 'bad rows', 'bad date'];

function doGet() {
  return reply({ ok: false, error: 'post only' });
}

function doPost(e) {
  let request;
  try {
    request = JSON.parse(e.postData.contents);
  } catch (error) {
    return reply({ ok: false, error: 'bad request' });
  }
  if (!request || !isSecret(request.secret)) return reply({ ok: false, error: 'denied' });
  if (typeof request.gz === 'string') {
    if (request.gz.length > MAX_GZ) return reply({ ok: false, error: 'bad request' });
    // The list may come compressed and in base64. What it unpacks to is as limited as a plain one.
    try {
      const text = Utilities.ungzip(Utilities.newBlob(Utilities.base64Decode(request.gz), 'application/x-gzip')).getDataAsString();
      if (text.length > MAX_UNPACKED) return reply({ ok: false, error: 'bad request' });
      request.changes = JSON.parse(text);
    } catch (error) {
      return reply({ ok: false, error: 'bad request' });
    }
  }

  const lock = LockService.getScriptLock();
  if (!lock.tryLock(20000)) return reply({ ok: false, error: 'busy' });
  try {
    if (request.action === 'ping') return reply({ ok: true, version: VERSION });
    if (request.action === 'push') return reply(push(request.changes));
    if (request.action === 'pull') return reply(pull(Number(request.since) || 0));
    if (request.action === 'edits') return reply(edits(request.edits));
    if (request.action === 'pullEdits') return reply(pullEdits(Number(request.since) || 0));
    if (request.action === 'investments') return reply(putInvestments(request.rows, request.at));
    if (request.action === 'pullInvestments') return reply(pullInvestments());
    if (request.action === 'archive') return reply(archive(request.before));
    if (request.action === 'stats') return reply({ ...stats(), version: VERSION });
    return reply({ ok: false, error: 'unknown action' });
  } catch (error) {
    const known = KNOWN_ERRORS.includes(error.message);
    return reply({ ok: false, error: known ? error.message : 'internal error' });
  } finally {
    lock.releaseLock();
  }
}

/** One row per movement. A repeated or older change never creates a row nor overwrites a newer one. */
function push(changes) {
  if (!Array.isArray(changes) || changes.length > MAX_CHANGES) throw new Error('bad changes');
  changes.forEach(validate);
  const sheet = openSheet();
  const count = sheet.getLastRow() - 1;
  const known = count > 0 ? sheet.getRange(2, 1, count, HEADER.length).getValues() : [];
  const rowOf = new Map(known.map((row, i) => [row[0], i]));
  let order = known.reduce((max, row) => Math.max(max, Number(row[1])), 0);

  changes.forEach((change) => {
    const index = rowOf.get(change.uid);
    if (index !== undefined && Number(known[index][10]) >= change.changedAt) return;
    order += 1;
    // Versions of the app without notes do not send one, which is not the same as deleting it.
    const note = change.note === undefined ? (index === undefined ? '' : String(known[index][11] || '')) : change.note;
    // What the workbook added (its own note and its edits) is not the phone's to erase.
    const excel = index === undefined ? ['', ''] : [known[index][12] || '', known[index][13] || ''];
    const row = [
      text(change.uid), order, change.deleted, text(change.date), text(change.concept), text(change.category),
      text(change.type), change.amountMinor / 100, text(change.account), change.internal, change.changedAt, note ? text(note) : '',
      excel[0] ? text(String(excel[0])) : '', excel[1],
    ];
    if (index === undefined) {
      rowOf.set(change.uid, known.length);
      known.push(row);
    } else {
      known[index] = row;
      if (index < count) sheet.getRange(index + 2, 1, 1, HEADER.length).setValues([row]);
    }
  });
  addRows(sheet, known.slice(count));
  SpreadsheetApp.flush();
  return { ok: true };
}

/** One write for all of them. Unlike appendRow, setValues fails past the last row of the grid, so it grows first. */
function addRows(sheet, rows) {
  if (rows.length === 0) return;
  const start = sheet.getLastRow() + 1;
  const missing = start + rows.length - 1 - sheet.getMaxRows();
  if (missing > 0) sheet.insertRowsAfter(sheet.getMaxRows(), missing);
  sheet.getRange(start, 1, rows.length, HEADER.length).setValues(rows);
}

/** Rows changed after [since], oldest change first. */
function pull(since) {
  const sheet = openSheet();
  const count = sheet.getLastRow() - 1;
  const rows = count > 0 ? sheet.getRange(2, 1, count, HEADER.length).getValues() : [];
  const changed = rows.filter((row) => Number(row[1]) > since).sort((a, b) => a[1] - b[1]);
  return {
    ok: true,
    more: changed.length > PAGE,
    changes: changed.slice(0, PAGE).map((row) => ({
      uid: row[0], order: Number(row[1]), deleted: row[2] === true, date: row[3], concept: String(row[4]),
      category: row[5], type: row[6], amountMinor: Math.round(row[7] * 100), account: row[8], internal: row[9] === true, note: String(row[11] || ''),
    })),
  };
}

/** Edits made in the workbook: category and its own note. A row changed later by the phone is left as the phone has it. */
function edits(list) {
  if (!Array.isArray(list) || list.length > MAX_EDITS) throw new Error('bad edits');
  list.forEach((edit) => {
    const valid = edit && /^[A-Za-z0-9][A-Za-z0-9-]{0,63}$/.test(edit.uid) && Number.isSafeInteger(edit.editedAt) &&
      (edit.category === undefined || (typeof edit.category === 'string' && edit.category.length <= 60)) &&
      (edit.note === undefined || (typeof edit.note === 'string' && edit.note.length <= 300));
    if (!valid) throw new Error('bad edits');
  });
  const sheet = openSheet();
  const count = sheet.getLastRow() - 1;
  const known = count > 0 ? sheet.getRange(2, 1, count, HEADER.length).getValues() : [];
  const rowOf = new Map(known.map((row, i) => [row[0], i]));
  let applied = 0;
  list.forEach((edit) => {
    const index = rowOf.get(edit.uid);
    if (index === undefined) return;
    const row = known[index];
    if (row[2] === true || Number(row[10]) >= edit.editedAt || Number(row[13]) >= edit.editedAt) return;
    if (edit.category !== undefined && edit.category !== '') row[5] = edit.category;
    if (edit.note !== undefined) row[12] = edit.note;
    row[13] = edit.editedAt;
    row[10] = Math.max(Number(row[10]), edit.editedAt);
    sheet.getRange(index + 2, 1, 1, HEADER.length).setValues([asText(row)]);
    applied += 1;
  });
  SpreadsheetApp.flush();
  return { ok: true, applied };
}

/** What the workbook changed after [since], oldest first, for the phone to take if it has nothing newer. */
function pullEdits(since) {
  const sheet = openSheet();
  const count = sheet.getLastRow() - 1;
  const rows = count > 0 ? sheet.getRange(2, 1, count, HEADER.length).getValues() : [];
  const changed = rows.filter((row) => Number(row[13]) > since && row[2] !== true).sort((a, b) => a[13] - b[13]);
  return {
    ok: true,
    more: changed.length > PAGE,
    edits: changed.slice(0, PAGE).map((row) => ({ uid: row[0], category: String(row[5]), note: String(row[12] || ''), editedAt: Number(row[13]) })),
  };
}

/** The tab with the summary of the investments. Rewritten whole each time: it is a picture of the moment, not a log. */
function putInvestments(rows, at) {
  const valid = Array.isArray(rows) && rows.length <= MAX_INVESTMENTS && Number.isSafeInteger(at) && rows.every((r) => r &&
    ['name', 'type', 'account', 'symbol'].every((key) => typeof r[key] === 'string' && r[key].length <= 120) &&
    ['investedMinor', 'valueMinor'].every((key) => Number.isSafeInteger(r[key])) && typeof r.units === 'number' && isFinite(r.units));
  if (!valid) throw new Error('bad rows');
  const book = SpreadsheetApp.getActiveSpreadsheet();
  const sheet = book.getSheetByName(INVESTMENTS_SHEET) || book.insertSheet(INVESTMENTS_SHEET);
  sheet.clear();
  const stamp = new Date(at).toISOString().slice(0, 10);
  const body = rows.map((r) => [text(r.name), text(r.type), text(r.account), r.investedMinor / 100, r.valueMinor / 100, r.units, text(r.symbol), text(stamp)]);
  const total = ['Total', '', '', rows.reduce((s, r) => s + r.investedMinor, 0) / 100, rows.reduce((s, r) => s + r.valueMinor, 0) / 100, '', '', ''];
  const all = [INVESTMENTS_HEADER].concat(body, [total]);
  sheet.getRange(1, 1, all.length, INVESTMENTS_HEADER.length).setValues(all);
  sheet.setFrozenRows(1);
  SpreadsheetApp.flush();
  return { ok: true };
}

function pullInvestments() {
  const sheet = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(INVESTMENTS_SHEET);
  const count = sheet ? sheet.getLastRow() - 1 : 0;
  const rows = count > 0 ? sheet.getRange(2, 1, count, INVESTMENTS_HEADER.length).getValues() : [];
  return {
    ok: true,
    rows: rows.filter((r) => r[0] !== 'Total').map((r) => ({
      name: String(r[0]), type: String(r[1]), account: String(r[2]), investedMinor: Math.round(r[3] * 100), valueMinor: Math.round(r[4] * 100),
      units: Number(r[5]) || 0, symbol: String(r[6] || ''), updated: String(r[7] || ''),
    })),
  };
}

/** Moves the rows dated before [before] to the Archivo tab, so the working sheet stays quick. */
function archive(before) {
  if (typeof before !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(before)) throw new Error('bad date');
  const sheet = openSheet();
  const count = sheet.getLastRow() - 1;
  if (count <= 0) return { ok: true, moved: 0 };
  const rows = sheet.getRange(2, 1, count, HEADER.length).getValues();
  const old = rows.filter((row) => String(row[3]) < before);
  if (old.length === 0) return { ok: true, moved: 0 };
  const keep = rows.filter((row) => String(row[3]) >= before);
  const book = SpreadsheetApp.getActiveSpreadsheet();
  const store = book.getSheetByName(ARCHIVE_SHEET) || book.insertSheet(ARCHIVE_SHEET);
  if (store.getLastRow() === 0) store.appendRow(HEADER);
  const start = store.getLastRow() + 1;
  const missing = start + old.length - 1 - store.getMaxRows();
  if (missing > 0) store.insertRowsAfter(store.getMaxRows(), missing);
  // The archive is written before anything leaves the working sheet.
  store.getRange(start, 1, old.length, HEADER.length).setValues(old.map(asText));
  if (keep.length > 0) sheet.getRange(2, 1, keep.length, HEADER.length).setValues(keep.map(asText));
  sheet.getRange(2 + keep.length, 1, old.length, HEADER.length).clearContent();
  SpreadsheetApp.flush();
  return { ok: true, moved: old.length };
}

/** The columns that hold text go back as text, or Sheets would turn a date into a date. */
function asText(row) {
  return row.map((value, i) => ([0, 3, 4, 5, 6, 8, 11, 12].includes(i) && value !== '' ? text(String(value)) : value));
}

/** Rows and their sum, to compare with the workbook. */
function stats() {
  const sheet = openSheet();
  const count = sheet.getLastRow() - 1;
  const rows = count > 0 ? sheet.getRange(2, 1, count, HEADER.length).getValues() : [];
  const live = rows.filter((row) => row[2] !== true && row[0] !== '');
  return {
    ok: true, rows: live.length, deleted: rows.length - live.length,
    sumMinor: live.reduce((sum, row) => sum + Math.round(Number(row[7]) * 100), 0), maxOrder: rows.reduce((max, row) => Math.max(max, Number(row[1]) || 0), 0),
  };
}

function validate(change) {
  const valid = change && /^[A-Za-z0-9][A-Za-z0-9-]{0,63}$/.test(change.uid) && Number.isSafeInteger(change.changedAt) &&
    typeof change.deleted === 'boolean' && Number.isSafeInteger(change.amountMinor) &&
    typeof change.internal === 'boolean' && /^\d{4}-\d{2}-\d{2}$/.test(change.date) &&
    ['concept', 'category', 'type', 'account'].every((key) => typeof change[key] === 'string' && change[key].length <= 300) &&
    (change.note === undefined || (typeof change.note === 'string' && change.note.length <= 300));
  if (!valid) throw new Error('bad change');
}

/** The apostrophe keeps a shop called "=SUM(...)" as plain text instead of running it as a formula. */
function text(value) {
  // Control characters (except tab and line break) only come from broken or hostile text, and they confuse Sheets.
  return "'" + String(value).replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/g, ' ');
}

function openSheet() {
  const book = SpreadsheetApp.getActiveSpreadsheet();
  const sheet = book.getSheetByName(SHEET_NAME) || book.insertSheet(SHEET_NAME);
  if (sheet.getLastRow() === 0) {
    sheet.appendRow(HEADER);
    sheet.setFrozenRows(1);
    return sheet;
  }
  // A sheet from before the notes gains the title of its new column.
  const header = sheet.getRange(1, 1, 1, HEADER.length);
  if (!header.getValues()[0][HEADER.length - 1]) header.setValues([HEADER]);
  return sheet;
}

/** Compares hashes over their full length, so the time taken says nothing about the secret. */
function isSecret(secret) {
  if (typeof secret !== 'string' || !/^[0-9a-f]{64}$/.test(SECRET_SHA256)) return false;
  const bytes = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, secret);
  const hash = bytes.map((b) => ((b + 256) % 256).toString(16).padStart(2, '0')).join('');
  let difference = hash.length ^ SECRET_SHA256.length;
  for (let i = 0; i < hash.length; i++) difference |= hash.charCodeAt(i) ^ SECRET_SHA256.charCodeAt(i);
  return difference === 0;
}

function reply(body) {
  return ContentService.createTextOutput(JSON.stringify(body)).setMimeType(ContentService.MimeType.JSON);
}
