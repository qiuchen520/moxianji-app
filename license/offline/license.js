/* 墨线机 · 离线授权模块
   依赖：core.js（HMAC 实现）必须先加载
   用法：<script src="core.js"></script><script src="license.js"></script>
*/
(function () {
  // 密钥按字节异或后存成 hex，避免明文出现在源码里被直接搜到
  var _H = '79006D5E6279465261074E647372005E47045972470076075A6F525B597B0F43';
  function _secret() {
    var s = '';
    for (var i = 0; i < _H.length; i += 2) {
      s += String.fromCharCode(parseInt(_H.substr(i, 2), 16) ^ 0x37);
    }
    return s;
  }
  var SECRET = _secret();
  var LS = 'moxianji_license_v1';

  function read() {
    try { return JSON.parse(localStorage.getItem(LS) || 'null'); } catch (e) { return null; }
  }
  function write(o) {
    try { localStorage.setItem(LS, JSON.stringify(o)); return true; } catch (e) { return false; }
  }

  function parse(key) {
    var m = String(key || '').trim().toUpperCase().split('-');
    if (m.length !== 4 || m[0] !== 'MX') return { ok: false, err: '卡密格式不对' };
    var days = parseInt(m[1], 10);
    if (!(days >= 0)) return { ok: false, err: '卡密格式不对' };
    return { ok: true, days: days, rand: m[2], sig: m[3] };
  }

  function verify(key) {
    var p = parse(key);
    if (!p.ok) return p;
    var want = MX_SHA.hmac(SECRET, p.days + '-' + p.rand).slice(0, 8).toUpperCase();
    if (want !== p.sig) return { ok: false, err: '卡密无效' };
    return { ok: true, days: p.days };
  }

  function state() {
    var o = read();
    if (!o || !o.key) return { activated: false };
    var v = verify(o.key);
    if (!v.ok) return { activated: false, err: v.err };
    var expired = o.expireAt && Date.now() > o.expireAt;
    return {
      activated: !expired,
      expired: !!expired,
      key: o.key,
      days: v.days,
      activatedAt: o.activatedAt || 0,
      expireAt: o.expireAt || 0
    };
  }

  function activate(key) {
    var r = verify(key);
    if (!r.ok) return r;
    var k = String(key).trim().toUpperCase();
    var expireAt = r.days === 0 ? 0 : Date.now() + r.days * 86400000;
    write({ key: k, days: r.days, activatedAt: Date.now(), expireAt: expireAt });
    return { ok: true, days: r.days, expireAt: expireAt };
  }

  window.MXLicense = { verify: verify, activate: activate, state: state, parse: parse };

  /* ---------- 未激活拦截 ---------- */
  var CSS = ''
    + '#mxlock{position:fixed;inset:0;z-index:2147483000;background:#0d0d14;display:flex;'
    + 'align-items:center;justify-content:center;padding:24px;font-family:-apple-system,"PingFang SC",sans-serif}'
    + '#mxlock .bx{width:100%;max-width:330px;text-align:center}'
    + '#mxlock .lg{font-size:26px;font-weight:800;letter-spacing:.16em;'
    + 'background:linear-gradient(135deg,#f0c06a,#e76d6a);-webkit-background-clip:text;background-clip:text;color:transparent;margin-bottom:6px}'
    + '#mxlock .sb{font-size:12px;color:#6b6b80;margin-bottom:26px;letter-spacing:.1em}'
    + '#mxlock input{width:100%;background:#171722;border:1px solid #2a2a3c;color:#e8e8f0;'
    + 'border-radius:10px;padding:13px 14px;font-size:15px;text-align:center;letter-spacing:.08em;outline:none;font-family:ui-monospace,monospace}'
    + '#mxlock input:focus{border-color:#3f6fff}'
    + '#mxlock button{width:100%;margin-top:12px;border:none;border-radius:10px;padding:13px;'
    + 'font-size:15px;font-weight:600;color:#fff;background:#2f6df6;cursor:pointer}'
    + '#mxlock button:active{opacity:.85}'
    + '#mxlock .tip{margin-top:14px;font-size:12px;color:#f07070;min-height:16px;line-height:1.6}'
    + '#mxlock .ft{margin-top:22px;font-size:11px;color:#3f3f52;letter-spacing:.06em}';

  function build(errText) {
    if (document.getElementById('mxlock')) {
      var tip = document.getElementById('mxlock-tip');
      if (tip && errText) tip.textContent = errText;
      return;
    }
    var st = document.createElement('style');
    st.textContent = CSS;
    document.head.appendChild(st);

    var d = document.createElement('div');
    d.id = 'mxlock';
    d.innerHTML = ''
      + '<div class="bx">'
      + '  <div class="lg">墨线机</div>'
      + '  <div class="sb">输入卡密开始使用</div>'
      + '  <input id="mxlock-in" placeholder="MX-30-XXXXXXXX-XXXXXXXX" autocomplete="off" spellcheck="false">'
      + '  <button id="mxlock-btn">激活</button>'
      + '  <div class="tip" id="mxlock-tip"></div>'
      + '  <div class="ft">卡密在购买后单独发送</div>'
      + '</div>';
    document.body.appendChild(d);
    if (errText) document.getElementById('mxlock-tip').textContent = errText;

    var go = function () {
      var v = document.getElementById('mxlock-in').value;
      var r = activate(v);
      var tip = document.getElementById('mxlock-tip');
      if (!r.ok) { tip.textContent = r.err; return; }
      d.remove();
      setTimeout(function () { location.reload(); }, 200);
    };
    document.getElementById('mxlock-btn').onclick = go;
    document.getElementById('mxlock-in').addEventListener('keydown', function (e) {
      if (e.key === 'Enter') go();
    });
    document.getElementById('mxlock-in').focus();
  }

  function boot() {
    var s = state();
    if (!s.activated) {
      build(s.expired ? '卡密已过期，请输入新的' : (s.err || ''));
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
