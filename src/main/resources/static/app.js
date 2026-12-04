'use strict';

// SalX Exchange dashboard. Plain JavaScript, no framework: REST for snapshots, a WebSocket for live updates.
// All server data is rendered with textContent, never innerHTML.

const state = {
  symbol: null,
  instruments: [],
  tickers: {},
  trades: [],
  candles: [],
  side: 'BUY',
};

const $ = (id) => document.getElementById(id);
const fmtPx = (v) => (v == null ? '—' : Number(v).toFixed(2));
const fmtQty = (v) => Number(v).toLocaleString('en-US');
const fmtTime = (ms) => new Date(ms).toLocaleTimeString('en-US', { hour12: false });

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text != null) node.textContent = text;
  return node;
}

async function api(path, options = {}) {
  const res = await fetch(path, {
    headers: { 'Content-Type': 'application/json' },
    ...options,
  });
  const body = res.status === 204 ? null : await res.json().catch(() => null);
  return { ok: res.ok, status: res.status, body };
}

// ---------- tickers ----------

function renderTickers() {
  const strip = $('tickerStrip');
  strip.replaceChildren();
  for (const inst of state.instruments) {
    const t = state.tickers[inst.symbol];
    const btn = el('button', 'tick' + (inst.symbol === state.symbol ? ' active' : ''));
    btn.type = 'button';
    btn.append(el('span', 'sym', inst.symbol));
    btn.append(el('span', 'px', fmtPx(t ? t.last : inst.referencePrice)));
    const chg = t ? Number(t.changePercent) : 0;
    btn.append(el('span', chg >= 0 ? 'up' : 'down', (chg >= 0 ? '+' : '') + chg.toFixed(2) + '%'));
    btn.addEventListener('click', () => selectSymbol(inst.symbol));
    strip.append(btn);
  }
  renderQuote();
}

function renderQuote() {
  const inst = state.instruments.find((i) => i.symbol === state.symbol);
  if (!inst) return;
  const t = state.tickers[state.symbol];
  $('chartTitle').textContent = inst.symbol;
  $('chartName').textContent = inst.name;
  $('lastPrice').textContent = fmtPx(t ? t.last : inst.referencePrice);
  const chg = t ? Number(t.changePercent) : 0;
  const change = $('change');
  change.textContent = (chg >= 0 ? '+' : '') + chg.toFixed(2) + '%';
  change.className = 'change ' + (chg >= 0 ? 'up' : 'down');

  const ohlc = $('ohlc');
  ohlc.replaceChildren();
  if (t && t.trades > 0) {
    for (const [label, value] of [['O', fmtPx(t.open)], ['H', fmtPx(t.high)], ['L', fmtPx(t.low)],
      ['VWAP', fmtPx(t.vwap)], ['Vol', fmtQty(t.volume)]]) {
      const item = el('span', null, label + ' ');
      item.append(el('b', null, value));
      ohlc.append(item);
    }
  }
}

// ---------- order book ----------

function renderBook(book) {
  if (book.symbol !== state.symbol) return;
  const maxQty = Math.max(1, ...book.bids.map((l) => l.quantity), ...book.asks.map((l) => l.quantity));
  const draw = (container, levels) => {
    container.replaceChildren();
    for (const level of levels) {
      const row = el('div', 'lvl');
      const bar = el('div', 'bar');
      bar.style.width = Math.round((level.quantity / maxQty) * 100) + '%';
      row.append(bar, el('span', 'price', fmtPx(level.price)), el('span', null, fmtQty(level.quantity)),
        el('span', null, String(level.orders)));
      row.addEventListener('click', () => {
        $('type').value = 'LIMIT';
        syncFormState();
        $('price').value = Number(level.price).toFixed(2);
      });
      container.append(row);
    }
  };
  draw($('asks'), [...book.asks].reverse());
  draw($('bids'), book.bids);
  $('spread').textContent = book.spread != null ? 'Spread ' + fmtPx(book.spread) : 'No spread (one side empty)';
}

// ---------- trades ----------

function addTrades(trades, fresh) {
  const mine = trades.filter((t) => t.symbol === state.symbol);
  if (!mine.length) return;
  state.trades = [...mine.slice().reverse(), ...state.trades].slice(0, 80);
  const tape = $('tape');
  const rows = mine.slice().reverse().map((t) => {
    const row = el('div', 'print' + (fresh ? ' fresh' : ''));
    row.append(el('span', 't', fmtTime(t.timestamp)),
      el('span', t.aggressor === 'BUY' ? 'up' : 'down', fmtPx(t.price)),
      el('span', null, fmtQty(t.quantity)));
    return row;
  });
  tape.prepend(...rows);
  while (tape.children.length > 80) tape.lastChild.remove();
}

// ---------- candlestick chart ----------

function drawChart() {
  const canvas = $('chart');
  const dpr = window.devicePixelRatio || 1;
  const width = canvas.clientWidth;
  const height = 300;
  canvas.width = width * dpr;
  canvas.height = height * dpr;
  const ctx = canvas.getContext('2d');
  ctx.scale(dpr, dpr);
  ctx.clearRect(0, 0, width, height);

  const candles = state.candles.slice(-60);
  const axisW = 64;
  const volH = 50;
  const plotW = width - axisW;
  const plotH = height - volH - 16;

  ctx.font = '11px ui-monospace, Consolas, monospace';
  if (!candles.length) {
    ctx.fillStyle = '#8a94a8';
    ctx.fillText('Waiting for the first trade…', 12, 24);
    return;
  }

  const highs = candles.map((c) => Number(c.high));
  const lows = candles.map((c) => Number(c.low));
  let max = Math.max(...highs);
  let min = Math.min(...lows);
  const pad = (max - min) * 0.08 || max * 0.002;
  max += pad;
  min -= pad;
  const y = (p) => 8 + ((max - Number(p)) / (max - min)) * plotH;
  const maxVol = Math.max(...candles.map((c) => c.volume));

  // grid + price axis
  ctx.strokeStyle = '#1c2537';
  ctx.fillStyle = '#8a94a8';
  ctx.lineWidth = 1;
  for (let i = 0; i <= 4; i++) {
    const price = max - ((max - min) * i) / 4;
    const yy = Math.round(y(price)) + 0.5;
    ctx.beginPath();
    ctx.moveTo(0, yy);
    ctx.lineTo(plotW, yy);
    ctx.stroke();
    ctx.fillText(price.toFixed(2), plotW + 8, yy + 4);
  }

  const slot = plotW / 60;
  const bodyW = Math.max(2, slot * 0.6);
  candles.forEach((c, i) => {
    const x = plotW - (candles.length - i) * slot + slot / 2;
    const up = Number(c.close) >= Number(c.open);
    const color = up ? '#22c55e' : '#f05252';
    ctx.strokeStyle = color;
    ctx.fillStyle = color;
    ctx.beginPath();
    ctx.moveTo(Math.round(x) + 0.5, y(c.high));
    ctx.lineTo(Math.round(x) + 0.5, y(c.low));
    ctx.stroke();
    const top = y(Math.max(Number(c.open), Number(c.close)));
    const bottom = y(Math.min(Number(c.open), Number(c.close)));
    ctx.fillRect(x - bodyW / 2, top, bodyW, Math.max(1, bottom - top));

    const vh = (c.volume / maxVol) * (volH - 6);
    ctx.globalAlpha = 0.35;
    ctx.fillRect(x - bodyW / 2, height - vh, bodyW, vh);
    ctx.globalAlpha = 1;
  });

  // last price line
  const last = Number(candles[candles.length - 1].close);
  const ly = Math.round(y(last)) + 0.5;
  ctx.setLineDash([4, 4]);
  ctx.strokeStyle = '#5b8cff';
  ctx.beginPath();
  ctx.moveTo(0, ly);
  ctx.lineTo(plotW, ly);
  ctx.stroke();
  ctx.setLineDash([]);
  ctx.fillStyle = '#5b8cff';
  ctx.fillRect(plotW + 2, ly - 9, axisW - 4, 18);
  ctx.fillStyle = '#ffffff';
  ctx.fillText(last.toFixed(2), plotW + 8, ly + 4);
}

async function loadCandles() {
  const res = await api('/api/candles/' + state.symbol);
  if (res.ok) {
    state.candles = res.body;
    drawChart();
  }
}

// ---------- symbol switching ----------

async function selectSymbol(symbol) {
  state.symbol = symbol;
  state.trades = [];
  $('bookSymbol').textContent = symbol;
  $('tape').replaceChildren();
  renderTickers();
  const [book, trades] = await Promise.all([
    api('/api/book/' + symbol + '?depth=12'),
    api('/api/trades/' + symbol + '?limit=60'),
  ]);
  if (book.ok) renderBook(book.body);
  if (trades.ok) addTrades(trades.body.slice().reverse(), false);
  const inst = state.instruments.find((i) => i.symbol === symbol);
  const t = state.tickers[symbol];
  $('price').value = fmtPx(t && t.trades > 0 ? t.last : inst.referencePrice);
  setSide(state.side);
  loadCandles();
}

// ---------- order entry ----------

function setSide(side) {
  state.side = side;
  $('buyBtn').classList.toggle('active', side === 'BUY');
  $('sellBtn').classList.toggle('active', side === 'SELL');
  const submit = $('submitBtn');
  submit.className = 'submit ' + (side === 'BUY' ? 'buy' : 'sell');
  submit.textContent = (side === 'BUY' ? 'Buy ' : 'Sell ') + (state.symbol || '');
}

function syncFormState() {
  const market = $('type').value === 'MARKET';
  $('price').disabled = market;
  if (market && $('tif').value === 'GTC') $('tif').value = 'IOC';
}

function showMessage(text, ok) {
  const msg = $('orderMsg');
  msg.textContent = text;
  msg.className = 'msg ' + (ok ? 'ok' : 'err');
}

async function placeOrder(event) {
  event.preventDefault();
  const trader = $('trader').value.trim();
  localStorage.setItem('salx.trader', trader);
  const type = $('type').value;
  const order = {
    traderId: trader,
    symbol: state.symbol,
    side: state.side,
    type,
    timeInForce: $('tif').value,
    price: type === 'LIMIT' ? $('price').value : null,
    quantity: Number($('qty').value),
  };
  const submit = $('submitBtn');
  submit.disabled = true;
  try {
    const res = await api('/api/orders', { method: 'POST', body: JSON.stringify(order) });
    const o = res.body;
    if (res.status === 201) {
      const filled = o.filledQuantity > 0 ? `filled ${fmtQty(o.filledQuantity)} of ${fmtQty(o.quantity)}` : 'no fills yet';
      showMessage(`#${o.orderId} ${o.status.replace('_', ' ').toLowerCase()}: ${filled}` + (o.reason ? `. ${o.reason}` : ''), true);
    } else if (o && o.reason) {
      showMessage('Rejected: ' + o.reason, false);
    } else if (o && o.message) {
      showMessage(o.message + (o.details && o.details.length ? ': ' + o.details.join(', ') : ''), false);
    } else {
      showMessage('Order failed (HTTP ' + res.status + ')', false);
    }
  } catch (e) {
    showMessage('Network error: ' + e.message, false);
  } finally {
    submit.disabled = false;
    loadMyOrders();
  }
}

async function loadMyOrders() {
  const trader = $('trader').value.trim();
  const body = $('myOrders');
  if (!/^[A-Za-z0-9_-]{1,32}$/.test(trader)) {
    body.replaceChildren();
    return;
  }
  const res = await api('/api/orders?traderId=' + encodeURIComponent(trader));
  if (!res.ok) return;
  body.replaceChildren();
  $('myCount').textContent = res.body.length ? res.body.length + ' open' : '';
  if (!res.body.length) {
    const tr = el('tr');
    const td = el('td', 'empty', 'No open orders');
    td.colSpan = 6;
    tr.append(td);
    body.append(tr);
    return;
  }
  for (const o of res.body) {
    const tr = el('tr');
    const cancel = el('button', 'x', '✕');
    cancel.type = 'button';
    cancel.title = 'Cancel order ' + o.orderId;
    cancel.addEventListener('click', async () => {
      const r = await api(`/api/orders/${o.symbol}/${o.orderId}?traderId=${encodeURIComponent(trader)}`, { method: 'DELETE' });
      showMessage(r.ok ? `#${o.orderId} cancelled` : `#${o.orderId} is no longer open`, r.ok);
      loadMyOrders();
    });
    const cancelCell = el('td');
    cancelCell.append(cancel);
    tr.append(el('td', null, String(o.orderId)), el('td', null, o.symbol),
      el('td', o.side === 'BUY' ? 'up' : 'down', o.side), el('td', null, fmtPx(o.price)),
      el('td', null, fmtQty(o.remainingQuantity)), cancelCell);
    body.append(tr);
  }
}

// ---------- live feed ----------

function connectFeed() {
  const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
  const ws = new WebSocket(proto + location.host + '/ws/market');
  ws.onopen = () => {
    $('feedDot').className = 'dot live';
    $('feedText').textContent = 'Live';
  };
  ws.onclose = () => {
    $('feedDot').className = 'dot down';
    $('feedText').textContent = 'Reconnecting…';
    setTimeout(connectFeed, 2000);
  };
  ws.onmessage = (event) => {
    const msg = JSON.parse(event.data);
    if (msg.type === 'book') {
      renderBook(msg.data);
    } else if (msg.type === 'trades') {
      addTrades(msg.data, true);
    } else if (msg.type === 'tickers') {
      for (const t of msg.data) state.tickers[t.symbol] = t;
      renderTickers();
    }
  };
}

async function refreshStats() {
  const res = await api('/api/stats');
  if (res.ok) {
    $('statOrders').textContent = fmtQty(res.body.ordersAccepted);
    $('statTrades').textContent = fmtQty(res.body.trades);
  }
}

// ---------- boot ----------

async function init() {
  const saved = localStorage.getItem('salx.trader');
  $('trader').value = saved || 'trader-' + Math.floor(1000 + Math.random() * 9000);

  const [instruments, tickers] = await Promise.all([api('/api/instruments'), api('/api/tickers')]);
  state.instruments = instruments.body || [];
  for (const t of tickers.body || []) state.tickers[t.symbol] = t;

  $('buyBtn').addEventListener('click', () => setSide('BUY'));
  $('sellBtn').addEventListener('click', () => setSide('SELL'));
  $('type').addEventListener('change', syncFormState);
  $('orderForm').addEventListener('submit', placeOrder);
  $('trader').addEventListener('change', loadMyOrders);
  window.addEventListener('resize', drawChart);

  await selectSymbol(state.instruments[0].symbol);
  connectFeed();
  loadMyOrders();
  refreshStats();
  setInterval(loadCandles, 3000);
  setInterval(loadMyOrders, 3000);
  setInterval(refreshStats, 2000);
}

init();
