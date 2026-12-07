/**
 * 墨线机 · 授权服务
 * Cloudflare Workers
 *
 * 绑定：
 *   KV 变量名 CARDS
 * 环境变量：
 *   ADMIN_TOKEN  （后台密码，自己定一串）
 *   DEFAULT_DAYS （新卡默认天数，可空，默认 30）
 */

const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'Content-Type',
  'Access-Control-Allow-Methods': 'GET,POST,OPTIONS'
};

const json = (data, status = 200) =>
  new Response(JSON.stringify(data), {
    status,
    headers: { 'Content-Type': 'application/json; charset=utf-8', ...CORS }
  });

const now = () => Math.floor(Date.now() / 1000);

const ALPHA = '23456789ABCDEFGHJKLMNPQRSTUVWXYZ';
function genKey() {
  const pick = () => {
    let s = '';
    for (let i = 0; i < 4; i++) s += ALPHA[Math.floor(Math.random() * ALPHA.length)];
    return s;
  };
  return `MX-${pick()}-${pick()}`;
}

const cardKey = k => 'card:' + String(k || '').trim().toUpperCase();
const tokKey = t => 'token:' + String(t || '').trim();

async function getCard(env, key) {
  const raw = await env.CARDS.get(cardKey(key));
  return raw ? JSON.parse(raw) : null;
}
const putCard = (env, key, obj) => env.CARDS.put(cardKey(key), JSON.stringify(obj));

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === 'OPTIONS') return new Response(null, { headers: CORS });

    const p = url.pathname;

    if (p === '/activate' && request.method === 'POST') return activate(request, env);
    if (p === '/status' && request.method === 'GET') return status(url, env);

    if (p === '/admin') return adminPage(env, url);
    if (p.startsWith('/admin/api/') && request.method === 'POST') return adminApi(request, env, url, p);

    if (p === '/' || p === '/health') return json({ ok: true, service: 'moxianji-license', t: now() });

    return json({ ok: false, err: 'not found' }, 404);
  }
};

async function activate(request, env) {
  let body;
  try { body = await request.json(); } catch (e) { return json({ ok: false, err: 'bad json' }, 400); }

  const key = String(body.key || '').trim().toUpperCase();
  const device = String(body.deviceId || '').trim();
  if (!key || !device) return json({ ok: false, err: '缺少卡密或设备号' }, 400);

  const card = await getCard(env, key);
  if (!card) return json({ ok: false, err: '卡密不存在' }, 404);
  if (card.status === 'revoked') return json({ ok: false, err: '该卡密已被停用' }, 403);

  if (card.status === 'active') {
    if (card.device !== device) return json({ ok: false, err: '该卡密已绑定其他设备' }, 403);
    if (card.expireAt && card.expireAt < now()) return json({ ok: false, err: '已过期' }, 403);
    await env.CARDS.put(tokKey(card.token), key);
    return json({ ok: true, token: card.token, expireAt: card.expireAt, plan: card.plan || '' });
  }

  const days = Number(env.DEFAULT_DAYS || 30);
  const token = crypto.randomUUID().replace(/-/g, '');
  const expireAt = days > 0 ? now() + days * 86400 : 0;

  card.status = 'active';
  card.device = device;
  card.token = token;
  card.activatedAt = now();
  card.expireAt = expireAt;
  await putCard(env, key, card);
  await env.CARDS.put(tokKey(token), key);

  return json({ ok: true, token, expireAt, plan: card.plan || '' });
}

async function status(url, env) {
  const token = url.searchParams.get('token') || '';
  if (!token) return json({ ok: false, err: '缺少 token' }, 400);

  const key = await env.CARDS.get(tokKey(token));
  if (!key) return json({ ok: false, err: 'token 无效', revoked: true }, 403);

  const card = await getCard(env, key);
  if (!card) return json({ ok: false, err: '卡密已删除', revoked: true }, 403);

  const notice = (await env.CARDS.get('notice')) || '';
  const expired = card.expireAt && card.expireAt < now();

  if (card.status === 'revoked') {
    return json({ ok: false, revoked: true, err: '账号已停用', notice }, 403);
  }
  if (expired) {
    return json({ ok: false, revoked: true, expired: true, err: '已过期', expireAt: card.expireAt, notice }, 403);
  }
  return json({ ok: true, revoked: false, expireAt: card.expireAt || 0, plan: card.plan || '', notice });
}

async function adminApi(request, env, url, path) {
  if (url.searchParams.get('t') !== env.ADMIN_TOKEN) return json({ ok: false, err: '无权限' }, 401);

  let body = {};
  try { body = await request.json(); } catch (e) {}

  if (path === '/admin/api/gen') {
    const count = Math.min(Number(body.count || 1), 200);
    const days = Number(body.days || env.DEFAULT_DAYS || 30);
    const plan = String(body.plan || '');
    const made = [];
    for (let i = 0; i < count; i++) {
      let key = genKey();
      while (await getCard(env, key)) key = genKey();
      await putCard(env, key, { status: 'unused', plan, days, createdAt: now() });
      made.push(key);
    }
    return json({ ok: true, keys: made });
  }

  if (path === '/admin/api/list') {
    const list = await env.CARDS.list({ prefix: 'card:' });
    const out = [];
    for (const k of list.keys) {
      const c = await getCard(env, k.name.slice(5));
      if (c) out.push({ key: k.name.slice(5), ...c });
    }
    out.sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
    return json({ ok: true, cards: out });
  }

  if (path === '/admin/api/revoke') {
    const c = await getCard(env, body.key);
    if (!c) return json({ ok: false, err: '不存在' }, 404);
    c.status = body.undo ? (c.device ? 'active' : 'unused') : 'revoked';
    await putCard(env, body.key, c);
    return json({ ok: true });
  }

  if (path === '/admin/api/extend') {
    const c = await getCard(env, body.key);
    if (!c) return json({ ok: false, err: '不存在' }, 404);
    const base = c.expireAt && c.expireAt > now() ? c.expireAt : now();
    c.expireAt = base + Number(body.days || 30) * 86400;
    if (c.status === 'unused') c.status = c.device ? 'active' : 'unused';
    await putCard(env, body.key, c);
    return json({ ok: true, expireAt: c.expireAt });
  }

  if (path === '/admin/api/notice') {
    await env.CARDS.put('notice', String(body.notice || ''));
    return json({ ok: true });
  }

  return json({ ok: false, err: 'unknown' }, 404);
}

function adminPage(env, url) {
  const t = url.searchParams.get('t') || '';
  const html = `<!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>墨线机 · 授权后台</title>
<style>
*{margin:0;padding:0;box-sizing:border-box}
body{font-family:-apple-system,"PingFang SC",sans-serif;background:#0f0f16;color:#e8e8f0;padding:16px;font-size:14px}
h1{font-size:17px;margin-bottom:14px;letter-spacing:.06em}
.card{background:#171722;border:1px solid #262636;border-radius:12px;padding:14px;margin-bottom:12px}
.row{display:flex;gap:8px;margin-bottom:8px;flex-wrap:wrap}
input,button,select{font-family:inherit;font-size:14px;border-radius:8px;border:1px solid #2a2a3c;background:#1e1e2b;color:#e8e8f0;padding:9px 11px;outline:none}
input{flex:1;min-width:80px}
button{background:#2f6df6;border:none;font-weight:600;cursor:pointer;padding:9px 16px}
button:active{opacity:.8}
button.ghost{background:#262636}
table{width:100%;border-collapse:collapse;font-size:12px}
th,td{padding:7px 4px;text-align:left;border-bottom:1px solid #22222f}
th{color:#7b7b90;font-weight:500;font-size:11px}
.tag{display:inline-block;padding:2px 7px;border-radius:5px;font-size:11px}
.unused{background:#2a2a3c;color:#9a9ab0}
.active{background:#16351f;color:#5ddc86}
.revoked{background:#3a1a1a;color:#f07070}
.keys{font-family:ui-monospace,monospace;font-size:13px;line-height:2;word-break:break-all}
.hint{color:#6b6b80;font-size:12px;margin-top:6px}
</style></head><body>
<h1>墨线机 · 授权后台</h1>

<div class="card">
  <div class="row">
    <input id="count" type="number" value="10" min="1" max="200" style="max-width:80px">
    <input id="days" type="number" value="30" min="0" style="max-width:80px">
    <input id="plan" placeholder="备注/套餐" style="min-width:110px">
    <button onclick="gen()">生成卡密</button>
  </div>
  <div class="hint">天数填 0 = 永久卡</div>
</div>

<div class="card">
  <div class="keys" id="out"></div>
</div>

<div class="card">
  <div class="row">
    <input id="notice" placeholder="全局公告，所有人打开都能看到">
    <button class="ghost" onclick="setNotice()">推送</button>
  </div>
</div>

<div class="card">
  <div class="row">
    <button class="ghost" onclick="load()">刷新列表</button>
  </div>
  <table id="tbl"><thead><tr><th>卡密</th><th>状态</th><th>设备</th><th>到期</th><th>操作</th></tr></thead><tbody></tbody></table>
</div>

<script>
const T = ${JSON.stringify(t)};
const api = (p, b) => fetch('/admin/api/' + p + '?t=' + encodeURIComponent(T), {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(b || {})
}).then(r => r.json());

const fmt = ts => {
  if (!ts) return '—';
  const d = new Date(ts * 1000);
  const p = n => String(n).padStart(2, '0');
  return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate());
};

async function gen() {
  const r = await api('gen', {
    count: +document.getElementById('count').value,
    days: +document.getElementById('days').value,
    plan: document.getElementById('plan').value
  });
  if (!r.ok) return alert(r.err || '失败');
  document.getElementById('out').textContent = r.keys.join('\\n');
  load();
}

async function load() {
  const r = await api('list');
  if (!r.ok) return alert(r.err || '失败');
  const tb = document.querySelector('#tbl tbody');
  tb.innerHTML = '';
  for (const c of r.cards.slice(0, 300)) {
    const tr = document.createElement('tr');
    tr.innerHTML = '<td style="font-family:monospace">' + c.key + '</td>' +
      '<td><span class="tag ' + c.status + '">' + ({unused:'未用',active:'在用',revoked:'停用'}[c.status] || c.status) + '</span></td>' +
      '<td style="font-size:11px;color:#7b7b90">' + (c.device ? c.device.slice(0, 8) : '—') + '</td>' +
      '<td style="font-size:11px">' + fmt(c.expireAt) + '</td>';
    const td = document.createElement('td');
    const b1 = document.createElement('button');
    b1.className = 'ghost'; b1.textContent = '停用'; b1.style.padding = '4px 8px'; b1.style.fontSize = '11px';
    b1.onclick = async () => { await api('revoke', { key: c.key }); load(); };
    const b2 = document.createElement('button');
    b2.className = 'ghost'; b2.textContent = '+30天'; b2.style.padding = '4px 8px'; b2.style.fontSize = '11px'; b2.style.marginLeft = '4px';
    b2.onclick = async () => { await api('extend', { key: c.key, days: 30 }); load(); };
    td.appendChild(b1); td.appendChild(b2);
    tr.appendChild(td);
    tb.appendChild(tr);
  }
}

async function setNotice() {
  await api('notice', { notice: document.getElementById('notice').value });
  alert('已推送');
}

if (T) load();
</script></body></html>`;
  return new Response(html, { headers: { 'Content-Type': 'text/html; charset=utf-8' } });
}
