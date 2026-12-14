/**
 * PiggyBank bridge. Lives inside one private Google Sheet and can only touch that sheet.
 * The address is reachable from the Internet, so every request must carry the secret, whose hash is below.
 * @OnlyCurrentDoc
 */
const SECRET_SHA256 = '__SECRET_SHA256__';
const SHEET_NAME = 'Movimientos';
const HEADER = ['ID', 'Orden', 'Borrado', 'Fecha', 'Concepto', 'Categoría', 'Tipo', 'Importe', 'Cuenta', 'Interno', 'Cambio', 'Nota'];
const MAX_CHANGES = 200;
const PAGE = 500;
const MAX_UNPACKED = 1000000;
const KNOWN_ERRORS = ['bad changes', 'bad change'];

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
    if (request.action === 'ping') return reply({ ok: true });
    if (request.action === 'push') return reply(push(request.changes));
    if (request.action === 'pull') return reply(pull(Number(request.since) || 0));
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
    const row = [
      text(change.uid), order, change.deleted, text(change.date), text(change.concept), text(change.category),
      text(change.type), change.amountMinor / 100, text(change.account), change.internal, change.changedAt, note ? text(note) : '',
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
  return "'" + value;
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
