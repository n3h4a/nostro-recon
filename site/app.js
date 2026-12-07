// Dashboard for the reconciliation engine. All the reconciling is done by recon.js (the Java engine
// compiled to JavaScript); this file only reads files, calls it, and draws the result.
(() => {
  main([]);
  const recon = window.nostroRecon;
  const $ = (id) => document.getElementById(id);
  const SVG = 'http://www.w3.org/2000/svg';

  let current = null; // { statement, ledger }
  let result = null;
  let matchLimit = 150;
  let openBreak = null;

  const SHORT = {
    CHARGES_DIFFERENCE: 'Charges deducted', DUPLICATE_ON_STATEMENT: 'Duplicate on statement',
    UNEXPECTED_DEBIT: 'Unexpected debit', UNIDENTIFIED_RECEIPT: 'Unidentified receipt',
    UNBOOKED_CHARGE: 'Unbooked bank charge', UNBOOKED_INTEREST: 'Unbooked interest',
    MISSING_ON_STATEMENT: 'Missing on statement', IN_TRANSIT: 'In transit (timing)',
    DUPLICATE_IN_LEDGER: 'Duplicate in ledger', AMBIGUOUS: 'Ambiguous match',
  };
  const short = (b) => SHORT[b.type] || b.label;

  // ---------- formatting ----------
  function fmt(v) {
    const neg = v.startsWith('-');
    const [int, dec] = (neg ? v.slice(1) : v).split('.');
    const grouped = int.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    return (neg ? '-' : '') + grouped + (dec ? '.' + dec : '');
  }
  function compact(minor, decimals) {
    const v = minor / Math.pow(10, decimals);
    const a = Math.abs(v);
    const s = a >= 1e9 ? (a / 1e9).toFixed(2) + 'bn' : a >= 1e6 ? (a / 1e6).toFixed(2) + 'm'
      : a >= 1e4 ? (a / 1e3).toFixed(1) + 'k' : a.toFixed(decimals);
    return (v < 0 ? '-' : '') + s;
  }
  const decimalsOf = (amt) => (amt.value.split('.')[1] || '').length;
  function el(tag, attrs = {}, text) {
    const n = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) n.setAttribute(k, v);
    if (text !== undefined) n.textContent = text;
    return n;
  }
  function svg(tag, attrs = {}, text) {
    const n = document.createElementNS(SVG, tag);
    for (const [k, v] of Object.entries(attrs)) n.setAttribute(k, v);
    if (text !== undefined) n.textContent = text;
    return n;
  }

  // ---------- inputs ----------
  function settings() {
    return [Math.max(0, parseInt($('win').value, 10) || 0), $('tol').value.trim(),
      Math.max(0, parseInt($('aged').value, 10) || 0)];
  }

  function runSample() {
    const seed = parseInt($('seed').value, 10) || 1;
    const cases = parseInt($('cases').value, 10);
    const ccy = $('ccy').value;
    busy(true);
    setTimeout(() => {
      const files = JSON.parse(recon.generate(seed, cases, ccy));
      const fmtChoice = $('fmt').value;
      current = { statement: files[fmtChoice], ledger: files.ledger };
      const links = $('sample-files');
      links.textContent = 'This sample as files: ';
      const stamp = `seed${seed}-${ccy}`;
      links.append(download(`statement-${stamp}.camt053.xml`, files.camt053, 'camt.053'),
        download(`statement-${stamp}.mt940.txt`, files.mt940, 'MT940'),
        download(`ledger-${stamp}.csv`, files.ledger, 'ledger CSV'));
      reconcile();
    }, 20);
  }

  function download(name, text, label) {
    const a = el('a', { download: name }, label);
    a.href = URL.createObjectURL(new Blob([text], { type: 'text/plain' }));
    return a;
  }

  async function runUpload() {
    const st = $('st-file').files[0];
    const led = $('led-file').files[0];
    if (!st || !led) return;
    busy(true);
    current = { statement: await st.text(), ledger: await led.text() };
    reconcile();
  }

  function busy(on) {
    for (const id of ['run-sample', 'run-upload', 'new-seed']) $(id).disabled = on || (id === 'run-upload' && !uploadReady());
    $('run-sample').textContent = on ? 'Reconciling…' : 'Reconcile';
  }
  const uploadReady = () => $('st-file').files.length > 0 && $('led-file').files.length > 0;

  function reconcile() {
    const t0 = performance.now();
    const json = JSON.parse(recon.reconcile(current.statement, current.ledger, ...settings()));
    const ms = Math.round(performance.now() - t0);
    busy(false);
    if (json.error) {
      $('error').textContent = 'Could not reconcile: ' + json.error;
      $('error').hidden = false;
      $('out').hidden = true;
      return;
    }
    $('error').hidden = true;
    result = json;
    result.ms = ms;
    matchLimit = 150;
    openBreak = null;
    render();
  }

  // ---------- render ----------
  function render() {
    const r = result;
    const s = r.statement;
    const sum = r.summary;
    const c = r.controls;
    const ccy = s.currency;
    $('out').hidden = false;

    const line = $('st-line');
    line.replaceChildren();
    const item = (label, value) => { const sp = el('span'); sp.append(label + ' '); sp.append(el('b', {}, value)); line.append(sp); };
    item('Account', s.account);
    item('Statement', s.id);
    item('Closing', `${fmt(s.closing.value)} ${ccy} on ${s.date}`);
    item('Entries', `${s.entries} statement · ${r.ledger.entries} ledger`);
    item('Reconciled in', `${r.ms} ms`);

    $('k-rate').textContent = sum.autoMatchRate.toFixed(1) + '%';
    $('k-rate-note').textContent = `${sum.statementMatched} of ${s.entries} statement entries`;
    $('k-breaks').textContent = sum.openBreaks;
    $('k-sev').textContent = `${sum.high} high · ${sum.medium} medium · ${sum.low} low`;
    const unexplainedMinor = c.difference.minor - c.explainedByBreaks.minor;
    const dec = decimalsOf(c.difference);
    $('k-unexpl').textContent = (unexplainedMinor / Math.pow(10, dec)).toFixed(dec) + ' ' + ccy;
    $('k-unexpl').className = 'k-value ' + (unexplainedMinor === 0 ? 'ok' : 'bad');
    $('k-diff').textContent = `difference ${fmt(c.difference.value)}, all of it traced to breaks`;
    if (unexplainedMinor !== 0) $('k-diff').textContent = `difference ${fmt(c.difference.value)}, only ${fmt(c.explainedByBreaks.value)} traced`;
    $('k-high').textContent = compact(sum.highValueAtRisk.minor, dec) + ' ' + ccy;
    $('k-aged').textContent = `${sum.agedOverLimit} breaks older than ${r.config.agedDays} business days`;

    renderProofs(r);
    renderBridge(r);
    renderAging(r);
    renderRules(r);
    fillFilters(r);
    renderBreaks();
    renderMatches();
  }

  function renderProofs(r) {
    const c = r.controls;
    const s = r.statement;
    const box = $('proofs');
    box.replaceChildren();
    const proof = (ok, title, eq) => {
      const d = el('div', { class: 'proof' });
      d.append(el('span', { class: 'badge ' + (ok ? 'pass' : 'fail') }, ok ? 'PASS' : 'FAIL'));
      const t = el('div');
      t.append(el('b', {}, title), el('span', { class: 'eq' }, eq));
      d.append(t);
      box.append(d);
    };
    proof(c.statementAddsUp, 'The statement adds up',
      `opening ${fmt(s.opening.value)} + entries ${fmt(c.statementMovement.value)} = closing ${fmt(s.closing.value)}` +
      (c.statementAddsUp ? '' : `  (off by ${fmt(c.statementIntegrityDifference.value)})`));
    proof(c.differenceExplained, 'Every difference is explained',
      `statement ${fmt(c.statementMovement.value)} − ledger ${fmt(c.ledgerMovement.value)} = ${fmt(c.difference.value)} = sum of open breaks ${fmt(c.explainedByBreaks.value)}`);
  }

  // Waterfall: ledger movement, then each break type's net effect, landing on the statement movement.
  function renderBridge(r) {
    const c = r.controls;
    const dec = decimalsOf(c.difference);
    const byType = new Map();
    for (const b of r.breaks) {
      const e = byType.get(b.type) || { label: short(b), minor: 0, n: 0 };
      e.minor += b.amount.minor; e.n++;
      byType.set(b.type, e);
    }
    const steps = [...byType.values()].filter((e) => e.minor !== 0).sort((a, b) => Math.abs(b.minor) - Math.abs(a.minor));
    const rows = [{ label: 'Ledger movement', total: c.ledgerMovement.minor }];
    let cum = c.ledgerMovement.minor;
    for (const st of steps) { rows.push({ label: `${st.label} (${st.n})`, from: cum, to: cum + st.minor, delta: st.minor }); cum += st.minor; }
    rows.push({ label: 'Statement movement', total: c.statementMovement.minor });

    const values = rows.flatMap((x) => x.total !== undefined ? [x.total] : [x.from, x.to]);
    let lo = Math.min(...values), hi = Math.max(...values);
    const pad = (hi - lo) * 0.06 || Math.abs(hi) * 0.1 || 1;
    lo -= pad; hi += pad;

    const box = $('bridge');
    const W = Math.max(320, box.clientWidth || 900);
    const narrow = W < 640;
    const labelW = narrow ? 0 : Math.min(220, W * 0.3);
    const rowH = narrow ? 44 : 26;
    const plotL = labelW + 8, plotR = W - 86;
    const H = rows.length * rowH + 26;
    const x = (v) => plotL + (v - lo) / (hi - lo) * (plotR - plotL);
    const g = svg('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': 'Bridge from ledger movement to statement movement by break type' });

    // ticks
    const ticks = 4;
    for (let i = 0; i <= ticks; i++) {
      const v = lo + (hi - lo) * i / ticks;
      g.append(svg('line', { x1: x(v), x2: x(v), y1: 0, y2: H - 20, class: 'grid' }));
      g.append(svg('text', { x: x(v), y: H - 6, 'text-anchor': 'middle' }, compact(v, dec)));
    }
    if (lo < 0 && hi > 0) g.append(svg('line', { x1: x(0), x2: x(0), y1: 0, y2: H - 20, class: 'axis' }));
    // the target line: the statement movement
    const target = x(c.statementMovement.minor);
    g.append(svg('line', { x1: target, x2: target, y1: 0, y2: H - 20, class: 'link' }));

    rows.forEach((row, i) => {
      const top = i * rowH;
      const barY = narrow ? top + 20 : top + 5;
      const barH = narrow ? 16 : 16;
      const labelX = narrow ? plotL : labelW;
      g.append(svg('text', { x: labelX, y: narrow ? top + 13 : top + 17, 'text-anchor': narrow ? 'start' : 'end', class: 'lbl' }, row.label));
      if (row.total !== undefined) {
        const xv = x(row.total);
        g.append(svg('rect', { x: xv - 2, y: barY - 2, width: 4, height: barH + 4, rx: 1, fill: 'var(--ink)' }));
        g.append(svg('text', { x: plotR + 6, y: barY + 12, class: 'val' }, compact(row.total, dec)));
      } else {
        const a = x(Math.min(row.from, row.to)), b = x(Math.max(row.from, row.to));
        const w = Math.max(2, b - a);
        const fill = row.delta > 0 ? 'var(--pos)' : 'var(--neg)';
        g.append(svg('rect', { x: a, y: barY, width: w, height: barH, rx: 2, fill }));
        g.append(svg('text', { x: plotR + 6, y: barY + 12, class: 'val' }, (row.delta > 0 ? '+' : '') + compact(row.delta, dec)));
      }
      if (i < rows.length - 1) {
        const end = row.total !== undefined ? row.total : row.to;
        g.append(svg('line', { x1: x(end), x2: x(end), y1: barY + barH, y2: (i + 1) * rowH + (narrow ? 20 : 5), class: 'link' }));
      }
    });
    box.replaceChildren(g);
  }

  function renderAging(r) {
    const buckets = ['0-2 days', '3-5 days', '6-10 days', 'over 10 days'];
    const colours = ['var(--good)', 'var(--warning)', 'var(--serious)', 'var(--critical)'];
    const types = new Map();
    for (const b of r.breaks) {
      if (!types.has(b.type)) types.set(b.type, { label: short(b), counts: [0, 0, 0, 0], total: 0 });
      const t = types.get(b.type);
      t.counts[Math.max(0, buckets.indexOf(b.aging))]++;
      t.total++;
    }
    const max = Math.max(1, ...[...types.values()].flatMap((t) => t.counts));
    const table = el('table', { class: 'heat' });
    const head = el('tr');
    head.append(el('th', {}, ''));
    buckets.forEach((b) => head.append(el('th', { class: 'c' }, b)));
    head.append(el('th', { class: 'c' }, 'Total'));
    const thead = el('thead'); thead.append(head); table.append(thead);
    const body = el('tbody');
    for (const [type, t] of [...types.entries()].sort((a, b) => b[1].total - a[1].total)) {
      const tr = el('tr');
      tr.append(el('td', { class: 'name' }, t.label));
      t.counts.forEach((n, i) => {
        const td = el('td', { class: 'cell' }, n ? String(n) : '');
        const pct = n ? Math.round(18 + 62 * n / max) : 0;
        td.style.background = n ? `color-mix(in srgb, ${colours[i]} ${pct}%, var(--heat-0))` : 'var(--heat-0)';
        td.title = `${n} ${t.label.toLowerCase()} aged ${buckets[i]}`;
        td.dataset.type = type;
        tr.append(td);
      });
      tr.append(el('td', { class: 'total' }, String(t.total)));
      body.append(tr);
    }
    if (!types.size) {
      const tr = el('tr');
      tr.append(el('td', { colspan: 6 }, 'No open breaks.'));
      body.append(tr);
    }
    table.append(body);
    $('aging').replaceChildren(table);
  }

  function renderRules(r) {
    const names = {
      EXACT_REFERENCE: 'Exact reference', FUZZY_REFERENCE: 'Reference with typos', CHARGES_DEDUCTED: 'Charges deducted',
      AMOUNT_AND_DATE: 'Amount and value date', SPLIT_SETTLEMENT: 'Split / bulk settlement',
    };
    const counts = Object.entries(r.summary.matchesByRule);
    const box = $('rules');
    const W = Math.max(300, box.clientWidth || 420);
    const labelW = 150, rowH = 30, plotR = W - 44;
    const H = counts.length * rowH + 4;
    const max = Math.max(1, ...counts.map((c) => c[1]));
    const g = svg('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': 'Matches by rule' });
    counts.forEach(([rule, n], i) => {
      const y = i * rowH;
      g.append(svg('text', { x: 0, y: y + 19, class: 'lbl' }, names[rule] || rule));
      const w = Math.max(n ? 2 : 0, (plotR - labelW) * n / max);
      g.append(svg('rect', { x: labelW, y: y + 6, width: w, height: 18, rx: 3, fill: 'var(--series-1)' }));
      g.append(svg('text', { x: labelW + w + 6, y: y + 19, class: 'val' }, String(n)));
    });
    box.replaceChildren(g);
  }

  function fillFilters(r) {
    const types = [...new Map(r.breaks.map((b) => [b.type, b.label])).entries()];
    const sel = $('f-type');
    const keep = sel.value;
    sel.replaceChildren(el('option', { value: '' }, 'All types'));
    for (const [t, label] of types) sel.append(el('option', { value: t }, label));
    sel.value = types.some(([t]) => t === keep) ? keep : '';
    const rules = $('f-rule');
    const keepRule = rules.value;
    rules.replaceChildren(el('option', { value: '' }, 'All rules'));
    for (const rule of Object.keys(r.summary.matchesByRule)) rules.append(el('option', { value: rule }, rule.replace(/_/g, ' ').toLowerCase()));
    rules.value = keepRule in r.summary.matchesByRule ? keepRule : '';
  }

  const sevRank = { HIGH: 0, MEDIUM: 1, LOW: 2 };

  function renderBreaks() {
    const sev = $('f-sev').value, type = $('f-type').value, q = $('f-q').value.trim().toLowerCase();
    const list = result.breaks
      .filter((b) => (!sev || b.severity === sev) && (!type || b.type === type))
      .filter((b) => !q || [b.id, b.reference, b.counterparty, ...b.statementIds, ...b.ledgerIds].join(' ').toLowerCase().includes(q))
      .sort((a, b) => sevRank[a.severity] - sevRank[b.severity] || b.ageDays - a.ageDays || Math.abs(b.amount.minor) - Math.abs(a.amount.minor));
    $('b-count').textContent = list.length === result.breaks.length ? `${list.length}` : `${list.length} of ${result.breaks.length}`;
    const body = $('b-body');
    body.replaceChildren();
    for (const b of list) {
      const tr = el('tr', { class: 'row', tabindex: '0', 'aria-expanded': String(openBreak === b.id) });
      tr.append(el('td', { class: 'mono' }, b.id));
      const sv = el('td'); sv.append(el('span', { class: 'sev ' + b.severity }, b.severity.toLowerCase())); tr.append(sv);
      tr.append(el('td', {}, b.label));
      tr.append(el('td', { class: 'num' + (b.amount.minor < 0 ? ' neg' : '') }, fmt(b.amount.value)));
      tr.append(el('td', { class: 'mono' }, b.valueDate));
      tr.append(el('td', { class: 'num' }, b.ageDays + 'd'));
      tr.append(el('td', {}, b.owner));
      const toggle = () => { openBreak = openBreak === b.id ? null : b.id; renderBreaks(); };
      tr.addEventListener('click', toggle);
      tr.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); toggle(); } });
      body.append(tr);
      if (openBreak === b.id) body.append(detailRow(b));
    }
    if (!list.length) {
      const tr = el('tr'); tr.append(el('td', { colspan: 7 }, result.breaks.length ? 'No breaks match the filters.' : 'Nothing open: statement and ledger agree.'));
      body.append(tr);
    }
  }

  function detailRow(b) {
    const tr = el('tr', { class: 'detail' });
    const td = el('td', { colspan: 7 });
    const dl = el('dl');
    const add = (k, v) => { if (v) { dl.append(el('dt', {}, k), el('dd', {}, v)); } };
    add('Why', b.reason);
    add('Next step', b.action);
    add('Reference', b.reference);
    add('Counterparty', b.counterparty);
    add('Statement entries', b.statementIds.join(', '));
    add('Ledger entries', b.ledgerIds.join(', '));
    add('Possible matches', b.candidates.join(', '));
    add('Aging', `${b.aging} (${b.ageDays} business days since value date)`);
    td.append(dl);
    tr.append(td);
    return tr;
  }

  function renderMatches() {
    const rule = $('f-rule').value;
    const list = result.matches.filter((m) => !rule || m.rule === rule)
      .sort((a, b) => a.confidence - b.confidence || a.id.localeCompare(b.id));
    $('m-count').textContent = rule ? `${list.length} of ${result.matches.length}` : `${list.length}`;
    const body = $('m-body');
    body.replaceChildren();
    for (const m of list.slice(0, matchLimit)) {
      const tr = el('tr');
      tr.append(el('td', { class: 'mono' }, m.id));
      tr.append(el('td', { class: 'nowrap' }, m.rule.replace(/_/g, ' ').toLowerCase()));
      tr.append(el('td', { class: 'num' }, m.confidence + '%'));
      tr.append(el('td', { class: 'mono' }, m.statementIds.join(' ')));
      tr.append(el('td', { class: 'mono' }, m.ledgerIds.join(' ')));
      tr.append(el('td', { class: 'num' + (m.difference.minor !== 0 ? ' neg' : '') }, m.difference.minor ? fmt(m.difference.value) : '–'));
      tr.append(el('td', {}, m.explanation));
      body.append(tr);
    }
    $('m-more').hidden = list.length <= matchLimit;
    $('m-more').textContent = `Show more (${list.length - matchLimit} hidden)`;
  }

  function exportCsv() {
    const csv = recon.breaksCsv(current.statement, current.ledger, ...settings());
    const a = download(`breaks-${result.statement.date}.csv`, csv, '');
    document.body.append(a); a.click(); a.remove();
  }

  // ---------- wiring ----------
  document.querySelectorAll('.tabs button').forEach((t) => t.addEventListener('click', () => {
    document.querySelectorAll('.tabs button').forEach((x) => x.setAttribute('aria-selected', String(x === t)));
    document.querySelectorAll('.tab-body').forEach((b) => { b.hidden = b.dataset.body !== t.dataset.tab; });
  }));
  $('run-sample').addEventListener('click', runSample);
  $('new-seed').addEventListener('click', () => { $('seed').value = 1 + Math.floor(Math.random() * 99999); runSample(); });
  $('run-upload').addEventListener('click', runUpload);
  for (const id of ['st-file', 'led-file']) $(id).addEventListener('change', () => { $('run-upload').disabled = !uploadReady(); });
  for (const id of ['win', 'tol', 'aged']) $(id).addEventListener('change', () => { if (current) reconcile(); });
  for (const id of ['f-sev', 'f-type']) $(id).addEventListener('change', renderBreaks);
  $('f-q').addEventListener('input', renderBreaks);
  $('f-rule').addEventListener('change', () => { matchLimit = 150; renderMatches(); });
  $('m-more').addEventListener('click', () => { matchLimit += 300; renderMatches(); });
  $('csv').addEventListener('click', exportCsv);
  $('theme').addEventListener('click', () => {
    const dark = document.documentElement.dataset.theme
      ? document.documentElement.dataset.theme === 'dark'
      : matchMedia('(prefers-color-scheme: dark)').matches;
    document.documentElement.dataset.theme = dark ? 'light' : 'dark';
    try { localStorage.setItem('theme', dark ? 'light' : 'dark'); } catch (e) {}
  });
  let resizeTimer;
  addEventListener('resize', () => {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(() => { if (result) { renderBridge(result); renderRules(result); } }, 150);
  });

  runSample();
})();
