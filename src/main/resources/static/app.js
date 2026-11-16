const STORAGE_KEY = 'snip.links';
const ALIAS_PATTERN = /^[A-Za-z0-9_-]{3,32}$/;

const form = document.getElementById('shorten-form');
const urlInput = document.getElementById('url');
const aliasInput = document.getElementById('alias');
const expiresSelect = document.getElementById('expires');
const submitButton = document.getElementById('submit');
const formStatus = document.getElementById('status');

const result = document.getElementById('result');
const resultShort = document.getElementById('result-short');
const resultTarget = document.getElementById('result-target');
const resultCopy = document.getElementById('result-copy');
const resultOpen = document.getElementById('result-open');
const resultStats = document.getElementById('result-stats');

const linkList = document.getElementById('links');
const linksEmpty = document.getElementById('links-empty');
const linksStatus = document.getElementById('links-status');

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });
const dateTimeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

let links = loadLinks();
let storageWorks = true;

function say(element, message, kind = '') {
  element.textContent = message;
  element.className = kind ? `status ${kind}` : 'status';
}

async function callApi(path, options = {}) {
  let response;
  try {
    response = await fetch(path, options);
  } catch {
    throw new Error('Could not reach the server. Check your connection and try again.');
  }
  const body = await readJson(response);
  if (!response.ok) {
    const error = new Error(errorMessage(response, body));
    error.status = response.status;
    throw error;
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
  if (response.status === 429) {
    const seconds = Number(response.headers.get('Retry-After'));
    const wait = seconds > 0 ? `in ${formatWait(seconds)}` : 'in a little while';
    return `${serverMessage || 'Too many requests.'} Try again ${wait}.`;
  }
  return serverMessage || `Something went wrong (HTTP ${response.status}). Please try again.`;
}

function formatWait(seconds) {
  if (seconds < 60) {
    return seconds === 1 ? '1 second' : `${seconds} seconds`;
  }
  const minutes = Math.ceil(seconds / 60);
  return minutes === 1 ? '1 minute' : `${minutes} minutes`;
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

async function copyWithFeedback(button, text, statusElement) {
  const copied = await copyText(text);
  if (copied) {
    button.textContent = 'Copied';
    say(statusElement, `Copied ${text}`, 'ok');
    setTimeout(() => { button.textContent = 'Copy'; }, 1500);
  } else {
    say(statusElement, 'Could not copy automatically. Select the link and copy it by hand.', 'error');
  }
}

function loadLinks() {
  try {
    const saved = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]');
    return Array.isArray(saved) ? saved.filter((link) => link && link.code && link.shortUrl) : [];
  } catch {
    return [];
  }
}

function saveLinks() {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(links));
    storageWorks = true;
  } catch {
    storageWorks = false;
  }
}

function rememberLink(link) {
  const entry = {
    code: link.code,
    shortUrl: link.shortUrl,
    targetUrl: link.targetUrl,
    createdAt: link.createdAt,
    expiresAt: link.expiresAt ?? null,
    manageToken: link.manageToken,
  };
  links = [entry, ...links.filter((saved) => saved.code !== entry.code)];
  saveLinks();
  renderLinks();
}

function forgetLink(code) {
  links = links.filter((saved) => saved.code !== code);
  saveLinks();
  renderLinks();
  if (resultShort.dataset.code === code) {
    result.classList.add('hidden');
  }
}

function isExpired(link) {
  return Boolean(link.expiresAt) && Date.parse(link.expiresAt) <= Date.now();
}

function formatDate(iso, format = dateFormat) {
  const time = Date.parse(iso);
  return Number.isNaN(time) ? 'unknown date' : format.format(time);
}

function statsHref(code) {
  return `stats.html?code=${encodeURIComponent(code)}`;
}

function normalizeUrl(raw) {
  const trimmed = raw.trim();
  if (!trimmed) {
    return '';
  }
  return /^[a-z][a-z0-9+.-]*:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
}

function looksLikeWebUrl(value) {
  try {
    const url = new URL(value);
    return (url.protocol === 'http:' || url.protocol === 'https:') && url.hostname.length > 0;
  } catch {
    return false;
  }
}

function validateForm() {
  const url = normalizeUrl(urlInput.value);
  const alias = aliasInput.value.trim();
  urlInput.removeAttribute('aria-invalid');
  aliasInput.removeAttribute('aria-invalid');

  if (!url) {
    return fieldError(urlInput, 'Enter the URL you want to shorten.');
  }
  if (!looksLikeWebUrl(url)) {
    return fieldError(urlInput, 'That does not look like a web address. Try something like https://example.com/page.');
  }
  if (alias && !ALIAS_PATTERN.test(alias)) {
    return fieldError(aliasInput, 'Aliases are 3 to 32 characters: letters, digits, _ or -.');
  }
  return { url, alias };
}

function fieldError(input, message) {
  input.setAttribute('aria-invalid', 'true');
  input.focus();
  say(formStatus, message, 'error');
  return null;
}

function buildRequest({ url, alias }) {
  const payload = { url };
  if (alias) {
    payload.alias = alias;
  }
  if (expiresSelect.value) {
    payload.expiresInDays = Number(expiresSelect.value);
  }
  return payload;
}

async function handleSubmit(event) {
  event.preventDefault();
  const values = validateForm();
  if (!values) {
    return;
  }

  submitButton.disabled = true;
  submitButton.textContent = 'Shortening...';
  say(formStatus, '');
  try {
    const link = await callApi('/api/links', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(buildRequest(values)),
    });
    if (!link || !link.code || !link.shortUrl) {
      throw new Error('The server sent an unexpected answer. Please try again.');
    }
    showResult(link);
    rememberLink(link);
    form.reset();
    const savedNote = storageWorks ? '' : ' This browser is not saving your links, so copy it now.';
    say(formStatus, `Short link ready: ${link.shortUrl}.${savedNote}`, 'ok');
  } catch (error) {
    if (error.status === 409) {
      aliasInput.setAttribute('aria-invalid', 'true');
      aliasInput.focus();
    }
    say(formStatus, error.message, 'error');
  } finally {
    submitButton.disabled = false;
    submitButton.textContent = 'Shorten';
  }
}

function showResult(link) {
  resultShort.textContent = link.shortUrl;
  resultShort.href = link.shortUrl;
  resultShort.dataset.code = link.code;
  resultTarget.textContent = link.targetUrl || '';
  resultTarget.title = link.targetUrl || '';
  resultOpen.href = link.shortUrl;
  resultStats.href = statsHref(link.code);
  resultCopy.textContent = 'Copy';
  result.classList.remove('hidden');
}

function renderLinks() {
  linkList.replaceChildren(...links.map(linkItem));
  linksEmpty.classList.toggle('hidden', links.length > 0);
}

function linkItem(link) {
  const item = document.createElement('li');
  const expired = isExpired(link);
  item.classList.toggle('expired', expired);

  const info = document.createElement('div');
  info.className = 'link-info';

  const code = document.createElement('a');
  code.className = 'link-code';
  code.href = link.shortUrl;
  code.textContent = link.shortUrl;
  code.target = '_blank';
  code.rel = 'noopener noreferrer';
  info.append(code);

  if (expired) {
    const badge = document.createElement('span');
    badge.className = 'badge';
    badge.textContent = 'Expired';
    info.append(badge);
  }

  const target = document.createElement('span');
  target.className = 'target';
  target.textContent = link.targetUrl || '';
  target.title = link.targetUrl || '';

  const meta = document.createElement('div');
  meta.className = 'link-meta';
  meta.textContent = linkMeta(link, expired);

  info.append(target, meta);
  item.append(info, linkActions(link));
  return item;
}

function linkMeta(link, expired) {
  const created = `Created ${formatDate(link.createdAt)}`;
  if (!link.expiresAt) {
    return `${created} · never expires`;
  }
  const verb = expired ? 'expired' : 'expires';
  return `${created} · ${verb} ${formatDate(link.expiresAt, dateTimeFormat)}`;
}

function linkActions(link) {
  const actions = document.createElement('div');
  actions.className = 'actions';

  const copy = smallButton('Copy', `Copy ${link.shortUrl}`);
  copy.addEventListener('click', () => copyWithFeedback(copy, link.shortUrl, linksStatus));

  const stats = document.createElement('a');
  stats.className = 'button small';
  stats.href = statsHref(link.code);
  stats.textContent = 'Stats';
  stats.setAttribute('aria-label', `Stats for ${link.code}`);

  const remove = smallButton('Delete', `Delete ${link.code}`);
  remove.classList.add('danger-text');
  remove.addEventListener('click', () => deleteLink(link, remove));

  actions.append(copy, stats, remove);
  return actions;
}

function smallButton(label, ariaLabel) {
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'small';
  button.textContent = label;
  button.setAttribute('aria-label', ariaLabel);
  return button;
}

async function deleteLink(link, button) {
  if (!window.confirm(`Delete ${link.shortUrl}? It will stop working for everyone.`)) {
    return;
  }
  button.disabled = true;
  try {
    await callApi(`/api/links/${encodeURIComponent(link.code)}`, {
      method: 'DELETE',
      headers: { 'X-Manage-Token': link.manageToken || '' },
    });
    forgetLink(link.code);
    say(linksStatus, `Deleted ${link.code}.`, 'ok');
  } catch (error) {
    if (error.status === 404) {
      forgetLink(link.code);
      say(linksStatus, `${link.code} no longer exists, so it was removed from your list.`, 'ok');
      return;
    }
    button.disabled = false;
    say(linksStatus, error.message, 'error');
  }
}

function showAliasPrefix() {
  document.getElementById('alias-prefix').textContent = `${window.location.host}/`;
}

form.addEventListener('submit', handleSubmit);
resultCopy.addEventListener('click', () => copyWithFeedback(resultCopy, resultShort.textContent, formStatus));
urlInput.addEventListener('input', () => urlInput.removeAttribute('aria-invalid'));
aliasInput.addEventListener('input', () => aliasInput.removeAttribute('aria-invalid'));

showAliasPrefix();
renderLinks();
