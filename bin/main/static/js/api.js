/* バックエンド(/api)との連携。app.js の画面ロジックを、サーバー保存版の関数で上書きします。 */
const TK = 'hairia_token';
async function api(path, method = 'GET', body) {
  const h = {'Content-Type': 'application/json'}, t = localStorage.getItem(TK);
  if (t) h.Authorization = 'Bearer ' + t;
  const r = await fetch('/api' + path, {method, headers: h, body: body === undefined ? undefined : JSON.stringify(body)});
  let d = null; try { d = await r.json(); } catch (e) {}
  if (r.status == 401 && t && !path.startsWith('/auth')) { localStorage.removeItem(TK); S.role = null; go('wc'); }
  if (!r.ok) throw new Error((d && d.message) || 'エラーが発生しました');
  return d;
}
const run = async f => { try { await f(); } catch (e) { T(e.message); } };
const esc = s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
const un = s => String(s ?? '').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&');
const IMGRE = /^data:image\/(jpeg|png|gif|webp);base64,[A-Za-z0-9+/=]+$/;
/* サーバーから受け取った文字列はHTMLとして解釈されないよう無害化する（画像は安全な形式のみ通す）。保存時は un() で元に戻す。 */
const E = o => typeof o == 'string' ? esc(o) : Array.isArray(o) ? o.map(E)
  : o && typeof o == 'object' ? Object.fromEntries(Object.entries(o).map(([k, v]) => [k, k == 'av' || k == 'img' ? (typeof v == 'string' && IMGRE.test(v) ? v : (k == 'img' ? null : '')) : E(v)])) : o;
async function load() {
  const me = await api('/me');
  S.me = E(me);
  S.uid = me.id; S.role = me.role == 'SALON' ? 'z' : me.role == 'STYLIST' ? 's' : 'c';
  if (S.role == 'z') {
    const [stylists, customers, charts, reservations, log] = await Promise.all([
      api('/salon/stylists'), api('/salon/customers'), api('/charts'), api('/reservations'), api('/audit')
    ]);
    S.me = E(me); S.stylists = E(stylists); S.cust = E(customers); S.kt = E(charts);
    S.log = E(log);
    const bookings = E(reservations);
    S.rs = bookings.filter(r => r.st != 'キャンセル');
    S.bk = bookings.map(r => ({...r, s: r.st, n: r.customerName, stylist: r.stylistName}));
    return;
  }
  const st = S.role == 's', none = Promise.resolve([]);
  const [cust, sy, kt, msg, rs, rms, log, nf, pr, sl] = await Promise.all(
    ['/customers', '/hairdressers', '/charts', '/chat/messages', '/reservations', '/roadmaps', '/audit', '/notifications'].map(p => api(p)).concat(st ? [api('/products'), api('/salons')] : [none, none]));
  S.cust = E(cust); SY = E(sy); S.kt = E(kt); S.msg = E(msg); S.products = E(pr); S.salons = E(sl);
  if (S.role == 'c') {
    S.customerHistories = E(await api(`/customers/${S.uid}/treatment-histories`));
    S.historyCustomerId = S.uid;
  }
  S.rs = E(rs).filter(r => r.st != 'キャンセル'); S.bk = rs.map(r => E({id: r.id, d: r.d, s: r.st, menu: r.menu}));
  S.rms = E(rms); S.log = E(log); S.nf = E(nf); S.ai_ok = me.aiOk !== false; S.ext = !!me.ext;
  if (S.role == 's' && !C(S.cur)) S.cur = S.cust[0] ? S.cust[0].id : 0;
  syncRm();
}
function syncRm() { const r = S.rms[S.role == 's' ? S.cur : S.uid]; S.rm = r ? r.steps : []; S.rmSh = r ? r.shared : false; }
function go(p, a) {
  S.page = p; S.arg = a; syncRm(); render();
  if ((p == 'ci' && S.role == 's') || (p == 'th' && S.role == 'c')) {
    const customerId = p == 'th' ? S.uid : S.cur;
    api(`/customers/${customerId}/treatment-histories`).then(rows => {
      if (S.page == p && (p == 'th' ? S.uid : S.cur) == customerId) {
        S.customerHistories = E(rows); S.historyCustomerId = customerId; render();
      }
    }).catch(e => T(e.message));
  }
  if (p == 'ch' && a) api('/chat/read', 'POST', {withId: a}).then(load).then(() => { if (S.page == 'ch' && S.arg == a) render(); }).catch(() => {});
}
async function enter() {
  await load(); go(S.role == 'z' ? 'zh' : S.role == 's' ? 'dash' : 'hm');
  const pl = sessionStorage.getItem('pendingLink');
  if (pl) { sessionStorage.removeItem('pendingLink'); if (S.role == 'c') await redeemCode(pl); else T('連携コードはお客様のアカウントで読み取ってください'); }
}
async function login() {
  await run(async () => {
    const d = await api('/auth/login', 'POST', {email: $('#le').value, password: $('#lp').value});
    localStorage.setItem(TK, d.token); await enter();
  });
}
async function signup() {
  await run(async () => {
    const d = await api('/auth/signup', 'POST', {name: $('#rn').value, email: $('#re').value, password: $('#rp').value});
    localStorage.setItem(TK, d.token); await enter();
  });
}
function out() { api('/auth/logout', 'POST').catch(() => {}); localStorage.removeItem(TK); S.role = null; S.cust = []; S.kt = []; S.msg = []; go('wc'); }
const saveFields = async i => {
  const k = K(i); await api('/charts/' + i, 'PUT', {plan: un(k.plan), act: un(k.act), dr: un(k.dr), memo: un(k.memo)});
  if (k.st < 3) await api('/charts/' + i + '/mixtures', 'PUT', (k.mix || []).filter(x => x.pid).map(x => ({pid: x.pid, amount: +x.amount || 0, unit: x.unit || 'g', ratio: x.ratio === '' || x.ratio == null ? null : +x.ratio, notes: ''})));
};
async function saveK(i, toast) { await run(async () => { await saveFields(i); await load(); if (toast) T('下書きを保存しました'); render(); }); }
async function adv(i) { await run(async () => { await saveFields(i); await api('/charts/' + i + '/advance', 'POST'); await load(); render(); }); }
function fin(i) { return adv(i); }
async function knew() {
  await run(async () => {
    const hair = S.ct == 'hair', result = S.ai || {};
    const menu = hair ? '髪質ケア' : 'カラー';
    const plan = hair
      ? `髪質分析：ランク ${result.rank || '-'}（${result.rankLabel || '未入力'}）・ダメージ ${Number(S.in.dm) || '-'} / 5`
      : `希望カラー ${S.in.col}（実現可能性 ${result.lv || '-'}）`;
    const d = await api('/charts', 'POST', {customerId: S.cur, menu, plan});
    await load(); go('ke', d.id);
  });
}
async function share(i) {
  await run(async () => {
    const s1 = $('#s1'), s2 = $('#s2'), cid = i ? K(i).c : S.cur;
    if (i && s1 && s1.checked) await api('/charts/' + i + '/share', 'POST');
    if (s2 && s2.checked) await api('/roadmaps/' + cid + '/share', 'POST');
    await load(); T('お客様の画面に反映されました'); go('cd', cid);
  });
}
async function ana() {
  const form = S.in && typeof S.in == 'object' ? S.in : {};
  const histories = Array.isArray(form.histories) ? form.histories : [];
  if (S.ct == 'hair' && histories.some(h =>
    !h.type || !h.date || !Number.isInteger(+h.count) || +h.count < 1 || +h.count > 100)) {
    return T('施術履歴を追加する場合は、施術内容・施術日・回数を正しく入力してください');
  }
  if (S.ct == 'color') {
    const customer = C(S.cur);
    if (!customer || +customer.hairAnalysisCount < 1) return T('先に髪の毛分析を1回以上完了してください');
  } else {
    const customer = C(S.cur);
    if (!customer || !customer.aiOk) return T('髪の状態分析には、お客様のAI利用への同意が必要です');
  }
  await run(async () => {
    T('分析中…');
    if (S.ct == 'hair') {
      S.ai = await api('/counselings/hair-analysis', 'POST', {
        customerId: S.cur,
        photoText: form.note,
        th: form.th,
        cu: form.cu,
        dm: Number(form.dm),
        histories: histories.map(h => ({...h, count: Number(h.count)}))
      });
    } else {
      const input = {...form};
      S.ai = await api('/counselings/analysis', 'POST', {customerId: S.cur, type: S.ct, ...input});
    }
    S.draft = null; await load(); go('ai');
  });
}
async function send(t) {
  const v = t || $('#mi').value.trim(); if (!v) return;
  await run(async () => { await api('/chat/messages', 'POST', {withId: S.arg, body: v}); await load(); render(); });
}
function shrink(f, max, cb) {
  const r = new FileReader();
  r.onload = () => { const i = new Image(); i.onload = () => { const k = Math.min(1, max / Math.max(i.width, i.height)), c = document.createElement('canvas');
    c.width = i.width * k; c.height = i.height * k; c.getContext('2d').drawImage(i, 0, 0, c.width, c.height); cb(c.toDataURL('image/jpeg', .8)); }; i.src = r.result; };
  r.readAsDataURL(f);
}
function sendImg(el) {
  const f = el.files[0]; if (!f) return;
  shrink(f, 900, u => run(async () => { await api('/chat/messages', 'POST', {withId: S.arg, image: u}); await load(); render(); }));
}
function pick(el, o) { const f = el.files[0]; if (f) shrink(f, 300, u => { o.av = u; render(); if (o !== S.myDraft) saveMe(1); }); }
function setHairPhoto(el) {
  const f = el.files[0]; if (!f) return;
  if (!f.type.startsWith('image/')) return T('画像ファイルを選択してください');
  if (f.size > 20 * 1024 * 1024) return T('20MB以下の画像を選択してください');
  shrink(f, 1000, u => {
    if (u.length > 1500000) return T('画像を圧縮できませんでした。別の写真をお試しください');
    S.in.photo = u; render();
  });
}
function removeHairPhoto() { S.in.photo = ''; render(); }
async function describeHairPhoto() {
  const customer = C(S.cur), photo = S.in && S.in.photo, customerId = S.cur;
  if (!customer || !customer.aiOk) return T('写真のAI分析には、お客様の同意が必要です');
  if (!photo) return T('先に髪の写真を選択してください');
  S.photoAnalyzing = true; render();
  try {
    const result = await api('/counselings/photo-analysis', 'POST', {customerId, image: photo});
    if (S.page == 'ci' && S.ct == 'hair' && S.cur == customerId && S.in.photo == photo) {
      S.in.note = result.text || '';
      T('写真の観察文を追加しました。内容を確認・編集してください');
    }
  } catch (e) {
    T(e && e.message ? e.message : '写真分析に失敗しました');
  } finally {
    S.photoAnalyzing = false;
    if (S.page == 'ci') render();
  }
}
async function addCustomerHistory() {
  const body = {
    type: $('#customer-history-type').value,
    date: $('#customer-history-date').value,
    count: Number($('#customer-history-count').value),
    notes: $('#customer-history-notes').value
  };
  if (!body.date) return T('施術日を入力してください');
  await run(async () => {
    await api(`/customers/${S.uid}/treatment-histories`, 'POST', body);
    await load(); S.page = 'th'; render(); T('髪の履歴を登録しました');
  });
}
async function deleteCustomerHistory(id) {
  await run(async () => {
    await api(`/treatment-histories/${id}`, 'DELETE');
    await load(); S.page = 'th'; render(); T('髪の履歴を削除しました');
  });
}
async function book() {
  if (!S.bookingDate || !S.slot) return T('日付と時間を選択してください');
  if (!S.bookingMenu) return T('予約内容を選択してください');
  const sid = Object.keys(SY)[0]; if (!sid) return T('先に美容師と連携してください');
  await run(async () => {
    await api('/reservations', 'POST', {stylistId: +sid, slot: S.slot, menu: S.bookingMenu, note: S.bookingNote});
    S.slot = ''; S.bookingDate = ''; S.bookingMenu = ''; S.bookingNote = ''; await load(); render();
  });
}
async function cancelRs(id) { await run(async () => { await api('/reservations/' + id + '/cancel', 'POST'); await load(); render(); }); }

async function saveMe(toast) {
  const m = S.role == 'z' ? S.me : S.role == 's' ? SY[S.uid] : C(S.uid);
  const body = S.role == 'z' ? {name: un(m.n), addr: un(m.addr), tel: un(m.tel), av: m.av}
    : S.role == 's' ? {name: un(m.n), gender: m.g, av: m.av, salonId: m.salonId ?? null}
    : {name: un(m.n), gender: m.g, birthDate: m.birthDate, av: m.av, cons: m.cons, aiOk: S.ai_ok, ext: S.ext};
  await run(async () => { await api('/me', 'PUT', body); await load(); if (toast) T('保存しました'); render(); });
}
/* ---- QRコード表示（美容師）・読み取り（お客様） ---- */
let qrTimer = 0, scanStream = null, scanRaf = 0;
const qrUrl = c => location.origin + '/?link=' + c;
function qrm() {
  let svg = ''; try { const q = qrcode(0, 'M'); q.addData(qrUrl(S.tok)); q.make(); svg = q.createSvgTag(5, 0); } catch (e) {}
  return `<div class="mo" onclick="closeQr()"><div class="card ct qc" onclick="event.stopPropagation()"><a class="x" onclick="closeQr()">✕</a><h2>お客様連携QR</h2><div class="qrs">${svg}</div><small>連携コード　<b style="letter-spacing:3px">${S.tok}</b><br>有効期限 <span id="qct">--:--</span>・1回のみ使用可<br>（QRに個人情報は含まれません）</small><button class="btn ol" onclick="newQr()">QRを更新</button></div></div>`;
}
function closeQr() { S.qr = 0; clearInterval(qrTimer); render(); }
function qrTick() { const e = $('#qct'); if (!e) return; const s = Math.max(0, Math.round((S.qrExp - Date.now()) / 1000)); e.textContent = s ? `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}` : '期限切れ（更新してください）'; }
async function newQr() {
  await run(async () => { const d = await api('/qr', 'POST'); S.tok = d.token; S.qrExp = Date.now() + (d.expiresIn || 600) * 1000; S.qr = 1; render(); clearInterval(qrTimer); qrTimer = setInterval(qrTick, 1000); qrTick(); });
}
const scm = () => `<div class="mo" onclick="stopScan()"><div class="card ct qc" onclick="event.stopPropagation()"><a class="x" onclick="stopScan()">✕</a><h2>QRを読み取る</h2><video id="sv" playsinline muted></video><canvas id="sc" hidden></canvas><small id="sm">美容師のQRコードを枠に合わせてください</small><label class="fl" style="margin-top:12px">画像から読み取る<input type="file" accept="image/*" hidden onchange="scanFile(this)"></label></div></div>`;
async function startScan() {
  S.scan = 1; render();
  try { scanStream = await navigator.mediaDevices.getUserMedia({video: {facingMode: 'environment'}}); const v = $('#sv'); v.srcObject = scanStream; await v.play(); scanLoop(); }
  catch (e) { const m = $('#sm'); if (m) m.textContent = 'カメラを使えません。下の「画像から読み取る」をお使いください。'; }
}
function scanLoop() {
  const v = $('#sv'), c = $('#sc'); if (!S.scan || !v) return;
  if (v.readyState >= 2 && v.videoWidth) {
    c.width = v.videoWidth; c.height = v.videoHeight; const x = c.getContext('2d', {willReadFrequently: true}); x.drawImage(v, 0, 0);
    const d = x.getImageData(0, 0, c.width, c.height), r = jsQR(d.data, d.width, d.height);
    if (r && r.data) { gotCode(r.data); return; }
  }
  scanRaf = requestAnimationFrame(scanLoop);
}
function stopScan() { S.scan = 0; cancelAnimationFrame(scanRaf); if (scanStream) { scanStream.getTracks().forEach(t => t.stop()); scanStream = null; } render(); }
function codeFrom(t) { try { return new URL(t).searchParams.get('link') || t; } catch (e) { return t; } }
async function gotCode(t) { stopScan(); await redeemCode(codeFrom(t)); }
function scanFile(el) {
  const f = el.files[0]; if (!f) return; const i = new Image(), r = new FileReader();
  r.onload = () => { i.onload = () => { const k = Math.min(1, 1400 / Math.max(i.width, i.height)), c = document.createElement('canvas'); c.width = i.width * k; c.height = i.height * k;
    const x = c.getContext('2d'); x.drawImage(i, 0, 0, c.width, c.height); const d = x.getImageData(0, 0, c.width, c.height), q = jsQR(d.data, d.width, d.height);
    if (q && q.data) gotCode(q.data); else T('QRコードを読み取れませんでした'); }; i.src = r.result; };
  r.readAsDataURL(f);
}
async function redeemCode(code) { await run(async () => { await api('/qr/redeem', 'POST', {token: code}); await load(); T('美容師と連携しました'); render(); }); }
function redeem() { return redeemCode($('#qc').value); }
async function unlink(id) { if (!confirm('この美容師との連携を解除しますか？')) return; await run(async () => { await api('/links/' + id + '/end', 'POST'); await load(); T('連携を解除しました'); render(); }); }
async function withdraw() { if (!confirm('退会するとログインできなくなります。よろしいですか？')) return; await run(async () => { await api('/me/withdraw', 'POST'); localStorage.removeItem(TK); S.role = null; T('退会しました'); go('wc'); }); }

/* ---- 通知 ---- */
I.bell = '<path d="M6 9a6 6 0 0 1 12 0c0 6 2 7 2 7H4s2-1 2-7M10 20a2 2 0 0 0 4 0"/>';
const bellh = () => { const n = (S.nf || []).filter(x => !x.read).length; return `<a class="bell" onclick="openNf()">${ic('bell', 22)}${n ? `<i>${n}</i>` : ''}</a>`; };
const NFGO = {CHAT: 'ch', CHART_SHARED: 'kl', ROADMAP_SHARED: 'rm', RESERVATION: 'dash', SURVEY: 'cl', LINK: 'cl'};
function nfGo(t) { let p = NFGO[t] || 'dash'; if (S.role == 'c' && (p == 'dash' || p == 'cl')) p = 'hm'; go(p); }
async function openNf() {
  S.nfNew = (S.nf || []).filter(x => !x.read).map(x => x.id); go('nf');
  try { await api('/notifications/read', 'POST'); (S.nf || []).forEach(x => x.read = true); render(); } catch (e) {}
}
P.nf = () => hd('通知', [S.role == 's' ? 'dash' : 'hm']) + `<div class="card">${(S.nf || []).map(x => `<div class="li" onclick="nfGo('${x.t}')"><div><b style="font-weight:${(S.nfNew || []).includes(x.id) ? 700 : 400}">${x.title}</b><small>${x.body ? x.body + '　' : ''}${x.tm}</small></div></div>`).join('') || '<small>通知はありません</small>'}</div>`;

/* ---- パスワード再設定 ---- */
P.reset = () => hd('パスワード再設定', ['login']) + `<div class="card"><label style="margin-top:0">登録メールアドレス</label><input id="rs1" placeholder="hairia@example.com"></div>${S.rr ? `<div class="nt">開発モードのため、メールの代わりにここへ再設定リンクを表示します。<br><a onclick="S.rt='${S.rr}';go('reset2')">新しいパスワードを設定する</a></div>` : ''}<button class="btn" onclick="resetReq()">再設定の案内を送る</button>`;
P.reset2 = () => hd('新しいパスワード', ['login']) + `<div class="card"><label style="margin-top:0">新しいパスワード（8文字以上）</label><input id="np" type="password"><label>確認</label><input id="np2" type="password"></div><button class="btn" onclick="resetDo()">変更する</button>`;
async function resetReq() { await run(async () => { const d = await api('/auth/password-reset/request', 'POST', {email: $('#rs1').value}); S.rr = d.token || ''; T('再設定の手続きを受け付けました'); render(); }); }
async function resetDo() {
  if ($('#np').value != $('#np2').value) return T('パスワードが一致しません');
  await run(async () => { await api('/auth/password-reset/confirm', 'POST', {token: S.rt, password: $('#np').value}); S.rt = ''; T('パスワードを変更しました。ログインしてください'); go('login'); });
}

/* ---- ロードマップ（美容師は修正可能） ---- */
P.rm = () => {
  const s = S.role == 's', st = S.rm, v = x => x == null ? '' : x;
  const view = `<div class="card tl">${st.map(x => `<div><b>${v(x.w)}　${v(x.t)}</b><small>期待される変化：${v(x.e)}<br>注意：${v(x.n)}</small></div>`).join('')}</div>`;
  if (!s) return hd('髪質改善ロードマップ', ['hm']) + (S.rmSh ? view + `<button class="btn" onclick="go('rv')">次回予約へ</button><button class="btn ol" onclick="go('sim')">髪色シミュレーション</button>` : '<div class="card"><small>ロードマップはまだ共有されていません。</small></div>');
  return hd('ロードマップ', ['cd', S.cur]) + '<div class="nt">ロードマップは提案です。内容を確認・修正してから共有してください。修正すると、再共有するまでお客様には表示されません。</div>'
    + (st.length ? st.map((x, i) => `<div class="card"><label style="margin-top:0">時期</label><input value="${v(x.w)}" oninput="S.rm[${i}].w=this.value"><label>内容</label><input value="${v(x.t)}" oninput="S.rm[${i}].t=this.value"><label>期待される変化</label><input value="${v(x.e)}" oninput="S.rm[${i}].e=this.value"><label>注意</label><input value="${v(x.n)}" oninput="S.rm[${i}].n=this.value"></div>`).join('')
      + `<button class="btn ol" onclick="saveRm()">修正を保存</button><button class="btn" onclick="go('sh','rm')">共有内容の確認へ</button>`
      : '<div class="card"><small>ロードマップがありません。カウンセリングの分析を実行してください。</small></div>')
    + `<button class="btn ol" onclick="go('sim')">シミュレーション</button>`;
};
async function saveRm() {
  await run(async () => { await api('/roadmaps/' + S.cur + '/steps', 'PUT', S.rm.map(x => ({w: un(x.w), t: un(x.t), e: un(x.e), n: un(x.n)}))); await load(); T('修正を保存しました（再共有が必要です）'); render(); });
}

/* ---- アイコン（追加分）・初期アイコンの選択 ---- */
Object.assign(I, {
  link: '<path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"/>',
  store: '<path d="M4 9l1.5-5h13L20 9M4 9v11h16V9M4 9c0 2 2 3 4 3s4-1 4-3c0 2 2 3 4 3s4-1 4-3M10 20v-5h4v5"/>',
  palette: '<path d="M12 3a9 9 0 1 0 0 18c1.7 0 2-1 1.5-2-.6-1.2.3-2.5 1.7-2.5H17a4 4 0 0 0 4-4c0-5-4-9.5-9-9.5z"/><circle cx="8" cy="11" r="1"/><circle cx="12" cy="7.5" r="1"/><circle cx="16" cy="11" r="1"/>'});
const PRESETS = [['#f2c6cc', '✂️'], ['#e8d4f0', '🌸'], ['#cfe3f5', '💇'], ['#d4ecd9', '🌿'], ['#fbe3b8', '✨'], ['#f5d0e6', '🎀'], ['#d9d4f5', '🌙'], ['#ffd9c7', '🧴']];
const presetRow = () => `<div class="pre">${PRESETS.map((p, i) => `<b style="background:${p[0]}" onclick="setPreset(${i})">${p[1]}</b>`).join('')}</div>`;
function setPreset(i) {
  const c = document.createElement('canvas'); c.width = c.height = 160; const x = c.getContext('2d');
  x.fillStyle = PRESETS[i][0]; x.fillRect(0, 0, 160, 160); x.font = '84px serif'; x.textAlign = 'center'; x.textBaseline = 'middle'; x.fillText(PRESETS[i][1], 80, 90);
  const o = S.role == 'c' && S.profileEditing ? S.myDraft : S.role == 'z' ? S.me : S.role == 's' ? SY[S.uid] : C(S.uid); o.av = c.toDataURL('image/png'); render(); if (o !== S.myDraft) saveMe(1);
}
const selfAv = () => { const m = S.role == 's' ? SY[S.uid] : C(S.uid); return m ? `<a onclick="go('${S.role == 's' ? 'pv' : 'my'}')">${av(m)}</a>` : ''; };
const shopSel = s => `<select onchange="SY[S.uid].salonId=this.value?+this.value:null"><option value="">（未所属）</option>${(S.salons || []).map(x => `<option value="${x.id}" ${x.id == s.salonId ? 'selected' : ''}>${x.n}</option>`).join('')}</select>`;
const tabOn = k => k == 'cs' ? (S.page == 'cs' || S.page == 'ci' || (S.page == 'cl' && S.arg == 'cs')) : k == 'cl' ? (S.page == 'cl' && S.arg != 'cs') : k == 'zk' ? (S.page == 'zk' || S.page == 'zke') : S.page == k;

/* ---- カラー剤情報（カルテに使用薬剤を記録） ---- */
const PT = {COLOR: 'カラー剤', OXIDIZER: '酸化剤（オキシ）', BLEACH: 'ブリーチ剤', TREATMENT: 'トリートメント・ケア剤', OTHER: 'その他'};
const mixView = k => (k.mix || []).length ? k.mix.map(x => `<div class="rw"><span>${x.name}<small>${PT[x.type] || ''}</small></span><b>${x.amount}${x.unit}${x.ratio != null ? `（比率 ${x.ratio}）` : ''}</b></div>`).join('') : '<small>登録なし</small>';
function mixEd(k) {
  if (k.st >= 3) return `<label>カラー剤情報</label>${mixView(k)}`;
  const opts = sel => (S.products || []).map(p => `<option value="${p.id}" ${p.id == sel ? 'selected' : ''}>${p.name}</option>`).join('');
  return `<label>カラー剤情報（使用薬剤）</label>${(k.mix || []).map((x, i) => `<div class="mx"><select onchange="K(${k.id}).mix[${i}].pid=+this.value">${opts(x.pid)}</select><input type="number" min="0" step="0.1" value="${x.amount}" placeholder="量" oninput="K(${k.id}).mix[${i}].amount=this.value"><select onchange="K(${k.id}).mix[${i}].unit=this.value">${['g', 'ml', '%'].map(u => `<option ${x.unit == u ? 'selected' : ''}>${u}</option>`).join('')}</select><input type="number" min="0" step="0.1" value="${x.ratio ?? ''}" placeholder="比率" oninput="K(${k.id}).mix[${i}].ratio=this.value"><a onclick="mixDel(${k.id},${i})">✕</a></div>`).join('')}<button class="btn ol" onclick="mixAdd(${k.id})">＋ カラー剤を追加</button><small style="text-align:center;margin-top:6px"><a onclick="go('pr',${k.id})">一覧にないカラー剤を登録する</a></small>`;
}
function mixAdd(id) { const k = K(id); if (!(S.products || []).length) return T('カラー剤が登録されていません'); (k.mix = k.mix || []).push({pid: S.products[0].id, amount: '', unit: 'g', ratio: ''}); render(); }
function mixDel(id, i) { K(id).mix.splice(i, 1); render(); }
P.pr = () => hd('カラー剤を登録', ['ke', S.arg]) + `<div class="card"><label style="margin-top:0">製品名</label><input id="pn"><label>メーカー（任意）</label><input id="pm"><label>種類</label><select id="pt">${Object.entries(PT).map(([k, v]) => `<option value="${k}">${v}</option>`).join('')}</select></div><button class="btn" onclick="addProduct()">登録する</button>`;
async function addProduct() { const back = S.arg; await run(async () => { await api('/products', 'POST', {name: $('#pn').value, maker: $('#pm').value, type: $('#pt').value}); await load(); T('カラー剤を登録しました'); go('ke', back); }); }

/* ---- 連携中の美容室（お客様） ---- */
P.lk = () => hd('連携中の美容室', ['my']) + `<div class="card">${Object.entries(SY).map(([k, v]) => `<div class="li">${av(v)}<div onclick="go('ch',${k})"><b>${v.n}</b><small>${v.shop || '店舗未設定'}</small></div><a onclick="unlink(${k})">解除</a></div>`).join('') || '<small>連携中の美容室はありません</small>'}</div><h3>新しく連携する</h3><div class="card"><button class="btn" style="margin-top:0" onclick="startScan()">${ic('qr', 18)} QRコードを読み取る</button><label>連携コード（QR画面の英数字8文字）</label><input id="qc" placeholder="例：A1B2C3D4"><button class="btn ol" onclick="redeem()">連携する</button></div>`;

/* ---- 店舗アカウント ---- */
P.zh = () => { const m = S.me || {}; return `<div class="hdr"><div class="logo sm">Hairia</div></div><div class="card ct" style="margin-top:12px">${av(m, 'lg')}<h2>${m.n || ''}</h2><small>${m.addr || '住所未設定'}${m.tel ? '　' + m.tel : ''}</small></div><div class="sc"><div class="card"><b>美容師</b><div class="big">${(S.stylists || []).length}</div><small>所属アカウント</small></div><div class="card"><b>お客様</b><div class="big">${(S.cust || []).length}</div><small>連携中アカウント</small></div></div><div class="sc"><div class="card"><b>カルテ</b><div class="big">${(S.kt || []).length}</div><small>店舗全体</small></div><div class="card"><b>予約</b><div class="big">${(S.bk || []).filter(r => r.s != 'キャンセル').length}</div><small>有効な予約</small></div></div>`; };
function openSalonUser(id, type) { const users = type == 'stylist' ? S.stylists : S.cust; const user = (users || []).find(x => x.id == id); if (user) { S.salonUserDetail = {...user, type}; render(); } }
function closeSalonUser() { S.salonUserDetail = null; render(); }
function salonAccountModal() {
  const user = S.salonUserDetail;
  if (!user) return '';
  const stylist = user.type == 'stylist';
  return `<div class="mo salon-modal" onclick="closeSalonUser()"><div class="card salon-account-modal" role="dialog" aria-modal="true" aria-label="アカウント詳細" onclick="event.stopPropagation()"><button class="salon-modal-close" aria-label="閉じる" onclick="closeSalonUser()">×</button>${av(user, 'lg')}<h2>${user.n}</h2><div class="salon-account-details">${row('アカウント種別', stylist ? '美容師' : 'お客様')}${stylist ? row('メールアドレス', user.email || '未登録') + row('所属店舗', (S.me || {}).n || '店舗') : row('性別', user.g || '未設定') + row('担当美容師', user.stylistNames || '未設定')}</div></div></div>`;
}
P.zu = () => {
  const customerTab = S.salonUserTab == 'customers';
  const staffRows = (S.stylists || []).map(x => `<div class="li salon-account-row" onclick="openSalonUser(${x.id},'stylist')">${av(x)}<div><b>${x.n}</b><small>${x.email}</small></div><button class="salon-unlink-btn" onclick="event.stopPropagation();rmStylist(${x.id})">所属解除</button></div>`).join('') || '<small>所属している美容師はいません</small>';
  const customerRows = (S.cust || []).map(c => `<div class="li salon-account-row" onclick="openSalonUser(${c.id},'customer')">${av(c)}<div><b>${c.n}</b><small>${c.g || '性別未設定'} ・ 担当美容師：${c.stylistNames || '未設定'}</small></div><span class="salon-account-arrow">›</span></div>`).join('') || '<small>連携中のお客様はいません</small>';
  return hd('ユーザー管理') + `<div class="seg salon-user-tabs"><b class="${customerTab ? '' : 'on'}" onclick="S.salonUserTab='stylists';render()">美容師（${(S.stylists || []).length}）</b><b class="${customerTab ? 'on' : ''}" onclick="S.salonUserTab='customers';render()">お客様（${(S.cust || []).length}）</b></div>${customerTab ? `<div class="card">${customerRows}</div>` : `<div class="card">${staffRows}</div><div class="card"><h3>美容師アカウントを追加</h3><label>表示名</label><input id="ns1"><label>メールアドレス</label><input id="ns2"><label>初期パスワード（8文字以上）</label><input id="ns3" type="password"><button class="btn" onclick="addStylist()">追加する</button></div>`}${salonAccountModal()}`;
};
function salonChartMatches(query) {
  const q = un(String(query || '')).trim().toLocaleLowerCase();
  return (S.kt || []).filter(k => !q || [k.customerName, k.stylistName, k.menu, k.d, ST[k.st]]
    .some(value => un(String(value || '')).toLocaleLowerCase().includes(q)));
}
function salonChartRows(charts) { return charts.map(k => `<div class="li" onclick="go('zke',${k.id})"><div><b>${k.customerName || 'お客様'} ・ ${k.menu}</b><small>${k.d} ・ 担当：${k.stylistName || '美容師'}</small></div>${bd(k.st)}</div>`).join('') || '<small>該当するカルテはありません</small>'; }
function filterSalonCharts(query) { S.salonChartQuery = query; const list = $('#salon-chart-list'); if (list) list.innerHTML = salonChartRows(salonChartMatches(query)); }
P.zk = () => hd('カルテ管理') + `<input class="salon-chart-search" type="search" placeholder="お客様・美容師・メニューで検索" value="${esc(S.salonChartQuery || '')}" oninput="filterSalonCharts(this.value)"><div class="card" id="salon-chart-list">${salonChartRows(salonChartMatches(S.salonChartQuery))}</div>`;
P.zke = a => { const k = K(a); if (!k) return hd('カルテ管理', ['zk']) + '<div class="card"><small>カルテが見つかりません。</small></div>'; const st = k.st, planDisabled = st >= 2 ? 'disabled' : '', resultDisabled = st < 2 || st >= 3 ? 'disabled' : ''; const action = st == 0 ? `<button class="btn" onclick="advanceSalonChart(${k.id})">施術予定にする</button>` : st == 1 ? `<button class="btn" onclick="advanceSalonChart(${k.id})">施術を開始する</button>` : st == 2 ? `<button class="btn" onclick="advanceSalonChart(${k.id})">実績を確定する</button>` : st == 3 ? `<button class="btn" onclick="shareSalonChart(${k.id})">お客様に共有する</button>` : '<div class="nt">共有済みのカルテです。</div>'; return hd('カルテ詳細', ['zk']) + `<div class="card">${bd(st)}${row('お客様', k.customerName || 'お客様')}${row('担当美容師', k.stylistName || '美容師')}${row('施術日', k.d)}${row('メニュー', k.menu)}<label>施術予定</label><textarea rows="3" ${planDisabled} oninput="K(${k.id}).plan=this.value">${k.plan || ''}</textarea><label>施術実績</label><textarea rows="3" ${resultDisabled} oninput="K(${k.id}).act=this.value">${k.act || ''}</textarea><label>薬剤メモ</label><textarea rows="2" ${resultDisabled} oninput="K(${k.id}).dr=this.value">${k.dr || ''}</textarea><label>美容師メモ（お客様には非表示）</label><textarea rows="2" oninput="K(${k.id}).memo=this.value">${k.memo || ''}</textarea></div><button class="btn ol" onclick="saveSalonChart(${k.id})">変更を保存</button>${action}`; };
P.zr = () => hd('予約管理') + `<div class="card">${(S.bk || []).map(b => `<div class="reservation-item"><div><b>${b.d}</b><small>${b.menu || ''}</small><small>お客様：${b.customerName || b.n || 'お客様'} ・ 担当：${b.stylistName || b.stylist || '美容師'}</small><small>${b.s}</small></div>${b.s != 'キャンセル' ? `<button onclick="cancelSalonReservation(${b.id})">キャンセル</button>` : ''}</div>`).join('') || '<small>予約はありません</small>'}</div>`;
P.zs = () => { const m = S.me || {}; return hd('店舗設定') + `<div class="card ct">${av(m, 'lg')}<label class="fl">${ic('cam', 16)} 店舗アイコンを変更<input type="file" accept="image/*" hidden onchange="pick(this,S.me)"></label>${presetRow()}<label>店舗名</label><input value="${m.n || ''}" oninput="S.me.n=this.value"><label>住所</label><input value="${m.addr || ''}" oninput="S.me.addr=this.value"><label>電話番号</label><input value="${m.tel || ''}" oninput="S.me.tel=this.value"><button class="btn" onclick="saveMe(1)">保存する</button></div><h3>美容師の操作履歴</h3><div class="card">${(S.log || []).map(x => `<div class="rw"><span>${x}</span></div>`).join('') || '<small>操作履歴はありません</small>'}</div><button class="btn ol" onclick="out()">ログアウト</button>`; };
async function addStylist() { await run(async () => { await api('/salon/stylists', 'POST', {name: $('#ns1').value, email: $('#ns2').value, password: $('#ns3').value}); await load(); T('美容師アカウントを追加しました'); render(); }); }
async function rmStylist(id) { if (!confirm('この美容師を所属から外しますか？')) return; await run(async () => { await api('/salon/stylists/' + id + '/remove', 'POST'); await load(); T('所属から外しました'); render(); }); }
async function saveSalonChart(id) { await run(async () => { const k = K(id); await api('/charts/' + id, 'PUT', {plan: un(k.plan), act: un(k.act), dr: un(k.dr), memo: un(k.memo)}); await load(); T('カルテを保存しました'); go('zke', id); }); }
async function advanceSalonChart(id) { await run(async () => { const k = K(id); if (k.st == 2 && !String(k.act || '').trim()) return T('施術実績を入力してください'); await api('/charts/' + id, 'PUT', {plan: un(k.plan), act: un(k.act), dr: un(k.dr), memo: un(k.memo)}); await api('/charts/' + id + '/advance', 'POST'); await load(); go('zke', id); }); }
async function shareSalonChart(id) { await run(async () => { await api('/charts/' + id + '/share', 'POST'); await load(); T('お客様にカルテを共有しました'); go('zke', id); }); }
function cancelSalonReservation(id) { if (confirm('この予約をキャンセルしますか？')) cancelRs(id); }

(function () {
  const p = new URLSearchParams(location.search), l = p.get('link'), r = p.get('reset');
  if (l) sessionStorage.setItem('pendingLink', l.toUpperCase().slice(0, 16));
  if (r) { S.rt = r; S.page = 'reset2'; }
  if (l || r) history.replaceState(null, '', location.pathname);
  if (!localStorage.getItem(TK) && l) { S.page = 'login'; setTimeout(() => T('ログインまたは新規登録すると、美容師と連携できます'), 300); }
  render();
})();
(async () => { if (localStorage.getItem(TK)) { try { await enter(); } catch (e) {} } })();
setInterval(async () => { if (S.role && !S.scan && !S.qr && (S.page == 'dash' || S.page == 'hm' || (S.page == 'ch' && !S.arg))) { try { await load(); render(); } catch (e) {} } }, 10000);
