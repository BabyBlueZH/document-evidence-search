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
    status.textContent = '处理中…';
    try {
      status.textContent = await operation(new FormData(form));
    } catch (error) {
      status.textContent = error.message;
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
  const hits = await fetchJson('/api/search?' + new URLSearchParams(data));
  for (const hit of hits) {
    const row = document.createElement('li');
    const title = document.createElement('strong');
    const evidence = document.createElement('p');
    const version = document.createElement('small');
    title.textContent = hit.file + ' · 提取片段 ' + hit.segment;
    evidence.textContent = hit.excerpt;
    version.textContent = hit.source + ' · SHA-256 ' + hit.revision;
    row.append(title, evidence, version);
    results.append(row);
  }
  return hits.length ? '返回 ' + hits.length + ' 条证据片段。' : '没有匹配片段。';
});
