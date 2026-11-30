'use strict';
const id = name => document.getElementById(name);

async function fetchJson(url, options) {
  const response = await fetch(url, { cache: 'no-store', ...options });
  if (!response.ok) {
    const error = await response.json().catch(() => ({}));
    throw new Error(error.detail || '请求失败（HTTP ' + response.status + '）');
  }
  return response.json();
}

function runForm(formId, operation) {
  const form = id(formId);
  const status = id(formId + '-status');
  form.addEventListener('submit', async event => {
    event.preventDefault();
    const button = form.querySelector('button');
    button.disabled = true;
    status.classList.remove('error');
    status.textContent = '处理中…';
    try {
      status.textContent = await operation(new FormData(form));
    } catch (error) {
      status.textContent = error.message;
      status.classList.add('error');
    } finally {
      button.disabled = false;
    }
  });
}

runForm('import', async data => {
  const item = await fetchJson('/api/documents', { method: 'POST', body: data });
  return (item.unchanged ? '内容相同，保留已有索引。' : '已建立索引。') +
    item.file + ' · ' + item.segments + ' 段 · 版本 ' + item.revision.slice(0, 12);
});

runForm('search', async data => {
  const results = id('results');
  results.replaceChildren();
  const empty = id('empty-results');
  empty.hidden = true;
  const term = String(data.get('q')).trim();
  const hits = await fetchJson('/api/search?' + new URLSearchParams({ q: term }));
  for (const hit of hits) {
    const row = document.createElement('li');
    const title = document.createElement('h3');
    const position = document.createElement('span');
    const evidence = document.createElement('blockquote');
    const version = document.createElement('details');
    const versionLabel = document.createElement('summary');
    const versionValue = document.createElement('code');
    title.textContent = hit.file;
    position.className = 'position';
    position.textContent = '片段 ' + hit.segment;
    const exact = hit.excerpt.indexOf(term);
    if (exact >= 0 && term) {
      const highlight = document.createElement('mark');
      highlight.textContent = hit.excerpt.slice(exact, exact + term.length);
      evidence.append(hit.excerpt.slice(0, exact), highlight, hit.excerpt.slice(exact + term.length));
    } else {
      evidence.textContent = hit.excerpt;
    }
    versionLabel.textContent = hit.source + ' / 版本 ' + hit.revision.slice(0, 12);
    versionValue.textContent = 'SHA-256 ' + hit.revision;
    version.append(versionLabel, versionValue);
    row.append(title, position, evidence, version);
    results.append(row);
  }
  if (!hits.length) {
    empty.textContent = '没有匹配片段。可以换一个关键词，或检查相关文件是否已导入。';
    empty.hidden = false;
  }
  return hits.length ? hits.length + ' 条片段' : '0 条片段';
});
