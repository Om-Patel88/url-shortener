const SVG_NS = 'http://www.w3.org/2000/svg';
const RANGES = [7, 30, 90];
const CHART_HEIGHT = 220;
const MARGIN = { top: 12, right: 8, bottom: 28, left: 40 };
const LABEL_SPACING = 58;

const lookupForm = document.getElementById('lookup');
const codeInput = document.getElementById('code');
const statusLine = document.getElementById('status');
const statsView = document.getElementById('stats');
const shortLink = document.getElementById('short');
const targetLink = document.getElementById('target');
const copyButton = document.getElementById('copy');
const refreshButton = document.getElementById('refresh');
const chartBox = document.getElementById('chart');
const rangeButtons = document.querySelectorAll('[data-days]');

const dayLabelFormat = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric', timeZone: 'UTC' });
const dayTitleFormat = new Intl.DateTimeFormat(undefined, { weekday: 'short', month: 'short', day: 'numeric', year: 'numeric', timeZone: 'UTC' });
const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });
const dateTimeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

const params = new URLSearchParams(window.location.search);
const code = (params.get('code') || '').trim();
let days = RANGES.includes(Number(params.get('days'))) ? Number(params.get('days')) : 30;
let latestDaily = [];
let requestCount = 0;

function say(message, kind = '') {
  statusLine.textContent = message;
  statusLine.className = kind ? `status ${kind}` : 'status';
}

async function callApi(path) {
  let response;
  try {
    response = await fetch(path, { headers: { Accept: 'application/json' } });
  } catch {
    throw new Error('Could not reach the server. Check your connection and try again.');
  }
  const body = await readJson(response);
  if (!response.ok) {
    const error = new Error(errorMessage(response, body));
    error.status = response.status;
    throw error;
  }
  if (!body) {
    throw new Error('The server sent an unexpected answer. Please try again.');
  }
  return body;
}

async function readJson(response) {
  try {
    return await response.json();
  } catch {
    return null;
  }
}

function errorMessage(response, body) {
  const serverMessage = body && typeof body.message === 'string' ? body.message : '';
  if (response.status === 404) {
    return 'No link with that code.';
  }
  if (response.status === 429) {
    const seconds = Number(response.headers.get('Retry-After'));
    const wait = seconds > 0 ? `in ${seconds} ${seconds === 1 ? 'second' : 'seconds'}` : 'in a little while';
    return `${serverMessage || 'Too many requests.'} Try again ${wait}.`;
  }
  return serverMessage || `Something went wrong (HTTP ${response.status}). Please try again.`;
}

async function copyText(text) {
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // fall through to the textarea trick below
    }
  }
  const area = document.createElement('textarea');
  area.value = text;
  area.setAttribute('readonly', '');
  area.style.position = 'fixed';
  area.style.opacity = '0';
  document.body.append(area);
  area.select();
  let copied = false;
  try {
    copied = document.execCommand('copy');
  } catch {
    copied = false;
  }
  area.remove();
  return copied;
}

function formatDate(iso, format = dateFormat) {
  const time = Date.parse(iso);
  return Number.isNaN(time) ? 'Unknown' : format.format(time);
}

function formatCount(value) {
  return Number(value || 0).toLocaleString();
}

function codeFromInput(value) {
  const trimmed = value.trim().replace(/\/+$/, '');
  return trimmed.slice(trimmed.lastIndexOf('/') + 1);
}

async function loadStats() {
  const thisRequest = ++requestCount;
  refreshButton.disabled = true;
  statsView.setAttribute('aria-busy', 'true');
  say('Loading stats...');
  try {
    const stats = await callApi(`/api/links/${encodeURIComponent(code)}/stats?days=${days}`);
    if (thisRequest !== requestCount) {
      return;
    }
    showStats(stats);
    say(`Updated ${new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.`);
  } catch (error) {
    if (thisRequest !== requestCount) {
      return;
    }
    if (error.status === 404) {
      statsView.classList.add('hidden');
      showLookup(code);
    }
    say(error.message, 'error');
  } finally {
    if (thisRequest === requestCount) {
      refreshButton.disabled = false;
      statsView.removeAttribute('aria-busy');
    }
  }
}

function showStats(stats) {
  shortLink.textContent = stats.shortUrl;
  shortLink.href = stats.shortUrl;
  targetLink.textContent = stats.targetUrl;
  targetLink.href = stats.targetUrl;
  targetLink.title = stats.targetUrl;

  document.getElementById('created').textContent = formatDate(stats.createdAt);
  document.getElementById('expires').textContent = expiryText(stats.expiresAt);
  document.getElementById('total').textContent = formatCount(stats.totalClicks);
  document.getElementById('unique').textContent = formatCount(stats.uniqueVisitors);
  document.getElementById('unique-label').textContent = `Unique visitors, ${days} days`;

  statsView.classList.remove('hidden');
  latestDaily = Array.isArray(stats.daily) ? stats.daily : [];
  drawChart();
  showBreakdown('referrers', stats.referrers);
  showBreakdown('browsers', stats.browsers);
  showBreakdown('devices', stats.devices);
}

function expiryText(expiresAt) {
  if (!expiresAt) {
    return 'Never';
  }
  const text = formatDate(expiresAt, dateTimeFormat);
  return Date.parse(expiresAt) <= Date.now() ? `Expired ${text}` : text;
}

function showBreakdown(id, rows) {
  const list = document.getElementById(id);
  const items = Array.isArray(rows) ? rows.filter((row) => row.clicks > 0) : [];
  const total = items.reduce((sum, row) => sum + row.clicks, 0);
  list.replaceChildren(...items.map((row) => breakdownRow(row, total)));
  list.nextElementSibling.classList.toggle('hidden', items.length > 0);
}

function breakdownRow(row, total) {
  const share = Math.round((row.clicks / total) * 100);
  const name = row.name || 'Unknown';

  const item = document.createElement('li');
  const line = document.createElement('div');
  line.className = 'line';

  const label = document.createElement('span');
  label.className = 'name';
  label.textContent = name;
  label.title = name;

  const count = document.createElement('span');
  count.className = 'count';
  count.textContent = formatCount(row.clicks);
  count.title = `${share}% of clicks`;

  const meter = document.createElement('div');
  meter.className = 'meter';
  const fill = document.createElement('span');
  fill.style.width = `${(row.clicks / total) * 100}%`;
  meter.append(fill);

  line.append(label, count);
  item.append(line, meter);
  return item;
}

function svg(tag, attributes = {}) {
  const element = document.createElementNS(SVG_NS, tag);
  for (const [name, value] of Object.entries(attributes)) {
    element.setAttribute(name, value);
  }
  return element;
}

function dayFromDate(date) {
  return new Date(`${date}T00:00:00Z`);
}

// Picks a step of 1, 2 or 5 times a power of ten so the axis gets about four integer ticks.
function tickStep(max) {
  const rough = Math.max(1, max / 4);
  const power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 5, 10].map((m) => m * power).find((candidate) => candidate >= rough);
  return Math.max(1, step);
}

function drawChart() {
  const total = latestDaily.reduce((sum, day) => sum + (day.clicks || 0), 0);
  if (total === 0) {
    const empty = document.createElement('p');
    empty.className = 'chart-empty';
    empty.textContent = `No clicks in the last ${days} days. Share the link and check back later.`;
    chartBox.replaceChildren(empty);
    return;
  }

  const width = Math.max(300, Math.round(chartBox.clientWidth) || 640);
  const plotWidth = width - MARGIN.left - MARGIN.right;
  const plotHeight = CHART_HEIGHT - MARGIN.top - MARGIN.bottom;
  const max = Math.max(...latestDaily.map((day) => day.clicks || 0));
  const step = tickStep(max);
  const top = Math.ceil(max / step) * step;

  const chart = svg('svg', {
    viewBox: `0 0 ${width} ${CHART_HEIGHT}`,
    role: 'img',
    'aria-label': `Daily clicks over the last ${days} days, ${formatCount(total)} in total, busiest day ${formatCount(max)}.`,
  });
  chart.append(
    yAxis(top, step, plotWidth, plotHeight),
    bars(plotWidth, plotHeight, top),
    xAxis(plotWidth, plotHeight),
  );
  chartBox.replaceChildren(chart);
}

function yAxis(top, step, plotWidth, plotHeight) {
  const group = svg('g', { class: 'grid axis' });
  for (let value = 0; value <= top; value += step) {
    const y = MARGIN.top + plotHeight - (value / top) * plotHeight;
    group.append(svg('line', { x1: MARGIN.left, x2: MARGIN.left + plotWidth, y1: y, y2: y }));
    const label = svg('text', { x: MARGIN.left - 8, y: y + 4, 'text-anchor': 'end' });
    label.textContent = formatCount(value);
    group.append(label);
  }
  return group;
}

function bars(plotWidth, plotHeight, top) {
  const group = svg('g', { class: 'bars' });
  const slot = plotWidth / latestDaily.length;
  const barWidth = Math.max(1, Math.min(slot * 0.7, 36));

  latestDaily.forEach((day, index) => {
    const clicks = day.clicks || 0;
    const x = MARGIN.left + index * slot;
    const height = clicks > 0 ? Math.max(2, (clicks / top) * plotHeight) : 0;

    const bar = svg('g');
    const title = svg('title');
    title.textContent = `${dayTitleFormat.format(dayFromDate(day.date))}: ${clicks} ${clicks === 1 ? 'click' : 'clicks'}`;
    bar.append(
      title,
      svg('rect', { class: 'hit', x, y: MARGIN.top, width: slot, height: plotHeight }),
      svg('rect', { x: x + (slot - barWidth) / 2, y: MARGIN.top + plotHeight - height, width: barWidth, height, rx: Math.min(2, barWidth / 2) }),
    );
    group.append(bar);
  });
  return group;
}

// Labels are placed counting back from today so the most recent day always gets one.
function xAxis(plotWidth, plotHeight) {
  const group = svg('g', { class: 'axis' });
  const count = latestDaily.length;
  const slot = plotWidth / count;
  const maxLabels = Math.max(2, Math.floor(plotWidth / LABEL_SPACING));
  const every = Math.ceil(count / maxLabels);
  const y = MARGIN.top + plotHeight + 18;

  for (let index = count - 1; index >= 0; index -= every) {
    const label = svg('text', { x: MARGIN.left + index * slot + slot / 2, y, 'text-anchor': 'middle' });
    label.textContent = dayLabelFormat.format(dayFromDate(latestDaily[index].date));
    group.append(label);
  }
  return group;
}

function setRange(newDays) {
  if (newDays === days) {
    return;
  }
  days = newDays;
  markRange();
  const url = new URL(window.location.href);
  url.searchParams.set('days', String(days));
  window.history.replaceState(null, '', url);
  loadStats();
}

function markRange() {
  rangeButtons.forEach((button) => {
    button.setAttribute('aria-pressed', String(Number(button.dataset.days) === days));
  });
}

function showLookup(prefill = '') {
  lookupForm.classList.remove('hidden');
  codeInput.value = prefill;
}

function handleLookup(event) {
  event.preventDefault();
  const wanted = codeFromInput(codeInput.value);
  if (!wanted) {
    codeInput.setAttribute('aria-invalid', 'true');
    codeInput.focus();
    say('Enter a short code, like abc1234, or paste the whole short link.', 'error');
    return;
  }
  window.location.search = `?code=${encodeURIComponent(wanted)}`;
}

async function handleCopy() {
  const copied = await copyText(shortLink.textContent);
  if (copied) {
    copyButton.textContent = 'Copied';
    say(`Copied ${shortLink.textContent}`, 'ok');
    setTimeout(() => { copyButton.textContent = 'Copy'; }, 1500);
  } else {
    say('Could not copy automatically. Select the link and copy it by hand.', 'error');
  }
}

function redrawOnResize() {
  let lastWidth = chartBox.clientWidth;
  new ResizeObserver(() => {
    const width = chartBox.clientWidth;
    if (width !== lastWidth && latestDaily.length > 0) {
      lastWidth = width;
      drawChart();
    }
  }).observe(chartBox);
}

lookupForm.addEventListener('submit', handleLookup);
codeInput.addEventListener('input', () => codeInput.removeAttribute('aria-invalid'));
copyButton.addEventListener('click', handleCopy);
refreshButton.addEventListener('click', loadStats);
rangeButtons.forEach((button) => {
  button.addEventListener('click', () => setRange(Number(button.dataset.days)));
});

markRange();
if (code) {
  redrawOnResize();
  loadStats();
} else {
  showLookup();
  codeInput.focus();
}
