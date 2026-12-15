// YaBS on the go (unterwegs): shared code of the pages (page "app.js" in the database)
(function () {
  // the token comes once in the link of the QR code (#t=...) and is kept on the phone
  var m = location.hash.match(/t=([A-Za-z0-9_-]+)/);
  if (m) {
    localStorage.setItem('yabs_token', m[1]);
    history.replaceState(null, '', location.pathname);
  }
})();

var TOKEN = localStorage.getItem('yabs_token') || '';

var TEXT = {
  de: {
    title: 'YaBS unterwegs', denied: 'Zugang ung\u00fcltig oder gesperrt. Bitte den QR-Code in YaBS neu scannen.',
    nouser: 'Kein Zugang auf diesem Gerät. Bitte den QR-Code in YaBS scannen.',
    saved: 'Gespeichert.', back: 'Menü', lager: 'Lager', zeit: 'Projektzeiten',
    search: 'Artikel suchen (Nr., EAN, Name)', location: 'Lagerort', order: 'Auftrag (optional)', none: '– kein Auftrag –',
    qty: 'Menge', note: 'Notiz', out: 'Entnehmen', in: 'Zugang buchen', mine: 'Meine letzten Buchungen',
    project: 'Projekt', date: 'Datum', hours: 'Stunden', activity: 'Tätigkeit', add: 'Eintragen',
    mineTimes: 'Meine letzten Einträge', pickProduct: 'Bitte einen Artikel wählen.', notFound: 'Nichts gefunden.',
    stock: 'Bestand', noAction: 'Diese Funktion ist in YaBS nicht eingerichtet (Plugin fehlt?).', forget: 'Zugang auf diesem Gerät löschen'
  },
  en: {
    title: 'YaBS on the go', denied: 'Access invalid or revoked. Please scan the QR code in YaBS again.',
    nouser: 'No access on this device. Please scan the QR code in YaBS.',
    saved: 'Saved.', back: 'Menu', lager: 'Warehouse', zeit: 'Project times',
    search: 'Search product (no., EAN, name)', location: 'Location', order: 'Order (optional)', none: '– no order –',
    qty: 'Quantity', note: 'Note', out: 'Withdraw', in: 'Book in', mine: 'My last bookings',
    project: 'Project', date: 'Date', hours: 'Hours', activity: 'Activity', add: 'Add',
    mineTimes: 'My last entries', pickProduct: 'Please choose a product.', notFound: 'Nothing found.',
    stock: 'Stock', noAction: 'This function is not set up in YaBS (plugin missing?).', forget: 'Remove access from this device'
  }
};
var L = TEXT[(navigator.language || 'en').slice(0, 2)] || TEXT.en;

function t(key) { return L[key] || key; }

// fills every element with data-t="key"
function translate() {
  document.querySelectorAll('[data-t]').forEach(function (el) {
    if (el.tagName === 'INPUT') { el.placeholder = t(el.dataset.t); } else { el.textContent = t(el.dataset.t); }
  });
}

// runs an action of YaBS; values: object of form values
function api(action, values) {
  return fetch('../api/' + action, {
    method: 'POST',
    headers: { 'Authorization': 'Bearer ' + TOKEN, 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams(values || {})
  }).then(function (r) {
    return r.json().then(function (j) {
      if (r.status === 401) { throw new Error(t('denied')); }
      if (r.status === 404 && !j.rows) { throw new Error(t('noAction')); }
      if (!r.ok) { throw new Error(j.error || ('HTTP ' + r.status)); }
      return j;
    });
  });
}

function msg(text, ok) {
  var el = document.getElementById('msg');
  el.textContent = text;
  el.className = ok ? 'ok' : 'err';
  if (ok) { setTimeout(function () { el.className = ''; }, 2500); }
}

function fail(e) { msg(e.message || String(e), false); }

function esc(s) {
  return String(s == null ? '' : s).replace(/[&<>"]/g, function (c) {
    return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c];
  });
}

// a table of rows (objects) with the given columns
function table(el, rows, cols) {
  el.innerHTML = rows.slice(0, 20).map(function (r) {
    return '<tr>' + cols.map(function (c) { return '<td>' + esc(r[c]) + '</td>'; }).join('') + '</tr>';
  }).join('');
}

function options(el, rows, value, text, first) {
  el.innerHTML = (first ? '<option value="0">' + esc(first) + '</option>' : '') + rows.map(function (r) {
    return '<option value="' + esc(r[value]) + '">' + esc(text(r)) + '</option>';
  }).join('');
}

// checks the access and shows the user in the header
function start(then) {
  translate();
  if (!TOKEN) { msg(t('nouser'), false); return; }
  api('me').then(function (j) {
    document.getElementById('user').textContent = j.user;
    if (then) { then(); }
  }).catch(fail);
}
