/*
 * Hyphanet "Modern" theme helpers. Optional: the theme works fully without JavaScript.
 *  - light / dark / system switch (remembered)
 *  - quick search over every menu entry: Ctrl+K or "/" (Escape closes)
 *  - sidebar collapses to an icon rail (remembered); drawer on small screens
 *  - section name above the page title
 *  - fold long cards, filter long tables, copy buttons next to keys
 */
(function () {
  'use strict';
  var root = document.documentElement;

  function ready(fn) {
    if (document.readyState !== 'loading') fn(); else document.addEventListener('DOMContentLoaded', fn);
  }
  function el(tag, attrs, text) {
    var e = document.createElement(tag);
    for (var k in attrs) if (Object.prototype.hasOwnProperty.call(attrs, k)) e.setAttribute(k, attrs[k]);
    if (text) e.textContent = text;
    return e;
  }
  function icon(name) { return el('span', { 'class': 'i i-' + name, 'aria-hidden': 'true' }); }
  function stored(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }
  function store(k, v) { try { localStorage.setItem(k, v); } catch (e) { /* private mode */ } }
  function each(list, fn) { Array.prototype.forEach.call(list, fn); }

  // Apply saved choices before the first paint (this script is loaded in <head>).
  var saved = stored('hmodern-theme');
  if (saved === 'light' || saved === 'dark') root.setAttribute('data-theme', saved);
  if (stored('hmodern-rail') === '1') root.classList.add('nav-rail');

  /* ---------- toast */
  var toastTimer;
  function toast(msg) {
    var t = document.getElementById('toast');
    if (!t) { t = el('div', { id: 'toast', role: 'status' }); document.body.appendChild(t); }
    t.textContent = ''; t.appendChild(icon('check')); t.appendChild(document.createTextNode(msg));
    t.classList.add('show'); clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.classList.remove('show'); }, 1600);
  }

  /* ---------- theme: system -> light -> dark */
  var MODES = ['system', 'light', 'dark'];
  var MODE_ICON = { system: 'monitor', light: 'sun', dark: 'moon' };
  var MODE_LABEL = { system: 'System', light: 'Light', dark: 'Dark' };
  function mode() { return root.getAttribute('data-theme') || 'system'; }
  function themeButton() {
    var b = el('button', { id: 'theme-toggle', type: 'button' });
    function draw() {
      var m = mode();
      b.textContent = ''; b.appendChild(icon(MODE_ICON[m])); b.appendChild(el('span', {}, MODE_LABEL[m]));
      b.title = 'Appearance: ' + MODE_LABEL[m] + ' (click to change)';
    }
    b.addEventListener('click', function () {
      var next = MODES[(MODES.indexOf(mode()) + 1) % MODES.length];
      if (next === 'system') root.removeAttribute('data-theme'); else root.setAttribute('data-theme', next);
      store('hmodern-theme', next); draw();
    });
    draw();
    return b;
  }

  /* ---------- menu entries (for search and the section name) */
  function menuEntries() {
    var out = [];
    each(document.querySelectorAll('#navlist > li'), function (cat) {
      var head = cat.querySelector(':scope > a');
      var section = head ? head.textContent.trim() : '';
      each(cat.querySelectorAll(':scope > ul > li > a'), function (a) {
        out.push({ section: section, label: a.textContent.trim(), href: a.getAttribute('href'),
                   title: a.getAttribute('title') || '', li: a.parentNode });
      });
    });
    return out;
  }

  function crumb() {
    var sel = document.querySelector('#navlist > li.navlist-selected > a');
    var h1 = document.querySelector('#topbar h1');
    if (!sel || !h1) return;
    h1.parentNode.insertBefore(el('span', { 'class': 'crumb' }, sel.textContent.trim()), h1);
  }

  /* ---------- quick search palette */
  var palette, input, list, items = [], active = 0;
  function buildPalette(entries) {
    var back = el('div', { id: 'palette-backdrop' });
    palette = el('div', { id: 'palette', role: 'dialog', 'aria-label': 'Go to page' });
    var bar = el('div', { 'class': 'p-search' });
    bar.appendChild(icon('search'));
    input = el('input', { type: 'text', placeholder: 'Go to a page, or paste a key (CHK@, SSK@, USK@)\u2026', 'aria-label': 'Search', autocomplete: 'off', spellcheck: 'false' });
    bar.appendChild(input);
    bar.appendChild(el('kbd', {}, 'Esc'));
    list = el('ul', { 'class': 'p-list', role: 'listbox' });
    var foot = el('div', { 'class': 'p-foot' });
    foot.innerHTML = '<span><kbd>\u2191</kbd> <kbd>\u2193</kbd> move</span><span><kbd>Enter</kbd> open</span><span><kbd>Ctrl</kbd> <kbd>K</kbd> toggle</span>';
    palette.appendChild(bar); palette.appendChild(list); palette.appendChild(foot);
    back.appendChild(palette); document.body.appendChild(back);

    function render() {
      var q = input.value.trim().toLowerCase();
      list.textContent = ''; items = [];
      var isKey = /^(?:freenet:|hyphanet:)?(?:CHK|SSK|USK|KSK)@/i.test(input.value.trim());
      if (isKey) {
        var k = input.value.trim().replace(/^(?:freenet:|hyphanet:)/i, '');
        items.push({ label: 'Open this key', href: '/' + k, section: 'Key', iconName: 'key' });
      }
      var group = null;
      entries.forEach(function (e) {
        var hay = (e.label + ' ' + e.section + ' ' + e.title).toLowerCase();
        if (q && !isKey && hay.indexOf(q) === -1) return;
        if (isKey) return;
        items.push(e);
      });
      if (!items.length) { list.appendChild(el('li', { 'class': 'p-empty' }, 'Nothing found')); return; }
      active = Math.min(active, items.length - 1);
      items.forEach(function (e, i) {
        if (e.section !== group) { group = e.section; list.appendChild(el('li', { 'class': 'p-group' }, group)); }
        var li = el('li', { 'class': 'p-item' + (i === active ? ' active' : ''), role: 'option' });
        var ic = el('span', { 'class': 'i', 'aria-hidden': 'true' });
        if (e.iconName) ic.className = 'i i-' + e.iconName;
        else if (e.li) ic.style.setProperty('--icon', getComputedStyle(e.li).getPropertyValue('--icon') || 'url("icons/dot.svg")');
        li.appendChild(ic); li.appendChild(document.createTextNode(e.label));
        if (e.title && e.title !== e.label) li.appendChild(el('small', {}, e.title.length > 48 ? e.title.slice(0, 47) + '\u2026' : e.title));
        li.addEventListener('mousemove', function () { if (active !== i) { active = i; mark(); } });
        li.addEventListener('click', function () { go(i); });
        list.appendChild(li);
      });
    }
    function mark() {
      var els = list.querySelectorAll('.p-item');
      each(els, function (n, i) { n.classList.toggle('active', i === active); });
      if (els[active]) els[active].scrollIntoView({ block: 'nearest' });
    }
    function go(i) { var e = items[i]; if (e) location.href = e.href; }

    input.addEventListener('input', function () { active = 0; render(); });
    input.addEventListener('keydown', function (ev) {
      if (ev.key === 'ArrowDown') { ev.preventDefault(); active = (active + 1) % Math.max(items.length, 1); mark(); }
      else if (ev.key === 'ArrowUp') { ev.preventDefault(); active = (active - 1 + items.length) % Math.max(items.length, 1); mark(); }
      else if (ev.key === 'Enter') { ev.preventDefault(); go(active); }
    });
    back.addEventListener('click', function (ev) { if (ev.target === back) closePalette(); });
    render();
  }
  function openPalette() {
    var back = document.getElementById('palette-backdrop');
    if (!back) return;
    back.classList.add('open'); input.value = ''; input.dispatchEvent(new Event('input')); input.focus();
  }
  function closePalette() {
    var back = document.getElementById('palette-backdrop');
    if (back) back.classList.remove('open');
  }
  function paletteOpen() {
    var back = document.getElementById('palette-backdrop');
    return back && back.classList.contains('open');
  }

  /* ---------- top bar tools and sidebar */
  function chrome(entries) {
    var tools = el('div', { id: 'top-tools' });
    var nav = document.getElementById('navbar');
    if (nav) {
      var menuBtn = el('button', { id: 'nav-toggle', type: 'button', 'aria-label': 'Menu' });
      menuBtn.appendChild(icon('menu'));
      menuBtn.addEventListener('click', function () { document.body.classList.toggle('nav-open'); });
      tools.appendChild(menuBtn);
      document.addEventListener('click', function (ev) {
        if (document.body.classList.contains('nav-open') && !nav.contains(ev.target) && !menuBtn.contains(ev.target))
          document.body.classList.remove('nav-open');
      });

      var foot = el('div', { 'class': 'nav-foot' });
      var rail = el('button', { type: 'button', 'class': 'rail-btn', title: 'Collapse or expand the menu' });
      rail.appendChild(icon('sidebar')); rail.appendChild(el('span', {}, 'Collapse'));
      rail.addEventListener('click', function () {
        var on = root.classList.toggle('nav-rail');
        store('hmodern-rail', on ? '1' : '0');
      });
      foot.appendChild(rail);
      nav.appendChild(foot);

      // Tooltips in rail mode
      each(nav.querySelectorAll('#navlist ul li a'), function (a) { if (!a.title) a.title = a.textContent.trim(); });
    }
    var right = el('div', { 'class': 't-right' });
    if (entries.length) {
      var search = el('button', { id: 'open-palette', type: 'button', title: 'Go to a page (Ctrl+K)' });
      search.appendChild(icon('search')); search.appendChild(el('span', {}, 'Search\u2026'));
      search.appendChild(el('kbd', {}, /Mac|iPhone|iPad/.test(navigator.platform) ? '\u2318K' : 'Ctrl K'));
      search.addEventListener('click', openPalette);
      right.appendChild(search);
      buildPalette(entries);
    }
    right.appendChild(themeButton());
    tools.appendChild(right);
    document.body.appendChild(tools);
  }

  /* ---------- keyboard */
  function keys() {
    document.addEventListener('keydown', function (e) {
      var tag = (e.target.tagName || '').toLowerCase();
      var typing = tag === 'input' || tag === 'textarea' || tag === 'select' || e.target.isContentEditable;
      if ((e.ctrlKey || e.metaKey) && (e.key === 'k' || e.key === 'K')) {
        e.preventDefault(); if (paletteOpen()) closePalette(); else openPalette();
      } else if (e.key === 'Escape') {
        if (paletteOpen()) closePalette(); else if (typing) e.target.blur();
        document.body.classList.remove('nav-open');
      } else if (e.key === '/' && !typing && !e.ctrlKey && !e.metaKey && !e.altKey) {
        var f = document.querySelector('#keyfetchbox input[name=key]');
        e.preventDefault();
        if (f) { f.focus(); f.select(); } else openPalette();
      }
    });
  }

  /* ---------- fold long cards (state kept per page + card title) */
  function folding() {
    each(document.querySelectorAll('#content .infobox'), function (box) {
      var head = box.querySelector(':scope > .infobox-header');
      var body = box.querySelector(':scope > .infobox-content');
      if (!head || !body || body.scrollHeight < 420) return;
      var key = 'hmodern-fold:' + location.pathname + ':' + head.textContent.trim().slice(0, 60);
      var btn = el('button', { type: 'button', 'class': 'fold-toggle', 'aria-expanded': 'true' });
      function set(folded) {
        box.classList.toggle('folded', folded);
        btn.textContent = ''; btn.appendChild(icon('chevron'));
        btn.appendChild(document.createTextNode(folded ? 'Show' : 'Hide'));
        btn.setAttribute('aria-expanded', String(!folded));
        store(key, folded ? '1' : '0');
      }
      btn.addEventListener('click', function () { set(!box.classList.contains('folded')); });
      head.appendChild(btn);
      set(stored(key) === '1');
    });
  }

  /* ---------- filter box above tables with more than 8 rows */
  function tableFilters() {
    each(document.querySelectorAll('#content table'), function (table) {
      if (table.closest('#bookmarks') || table.querySelector('table') || table.parentNode.closest('table')) return;
      var rows = table.querySelectorAll(':scope > tbody > tr, :scope > tr');
      if (rows.length < 9) return;
      var input = el('input', { type: 'search', 'class': 'table-filter', placeholder: 'Filter ' + (rows.length - 1) + ' rows\u2026', 'aria-label': 'Filter rows' });
      input.addEventListener('input', function () {
        var q = input.value.toLowerCase();
        each(rows, function (r) {
          if (r.querySelector('th')) return;
          r.style.display = r.textContent.toLowerCase().indexOf(q) === -1 ? 'none' : '';
        });
      });
      table.parentNode.insertBefore(input, table);
    });
  }

  /* ---------- copy button next to Hyphanet keys */
  var KEY_RE = /\b(?:CHK|SSK|USK)@[A-Za-z0-9~\-]{20,}(?:,[A-Za-z0-9~\-]+)*(?:\/[^\s<"]*)?/;
  function copyText(text, done) {
    if (navigator.clipboard && window.isSecureContext) { navigator.clipboard.writeText(text).then(done); return; }
    var t = el('textarea'); t.value = text; t.style.position = 'fixed'; t.style.opacity = '0';
    document.body.appendChild(t); t.select();
    try { document.execCommand('copy'); } catch (e) { /* ignore */ }
    t.remove(); done();
  }
  function copyButtons() {
    var nodes = document.querySelectorAll('#content code, #content pre, #content input[type=text], #content textarea, #content a');
    each(nodes, function (n) {
      if (n.closest('#bookmarks') || n.closest('#keyfetchbox')) return;
      var text = ('value' in n && n.value) ? n.value : n.textContent;
      var m = KEY_RE.exec(text || '');
      if (!m || (n.tagName === 'A' && n.textContent.length > 300)) return;
      if (n.nextSibling && n.nextSibling.className === 'copy-btn') return;
      var key = m[0];
      var b = el('button', { type: 'button', 'class': 'copy-btn', title: 'Copy the key' });
      b.appendChild(icon('copy')); b.appendChild(document.createTextNode('Copy'));
      b.addEventListener('click', function (ev) {
        ev.preventDefault();
        copyText(key, function () { toast('Key copied to the clipboard'); });
      });
      n.parentNode.insertBefore(b, n.nextSibling);
    });
  }

  ready(function () {
    var entries = menuEntries();
    crumb(); chrome(entries); keys(); folding(); tableFilters(); copyButtons();
  });
})();
