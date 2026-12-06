const { invoke, convertFileSrc } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;

const $ = (s) => document.querySelector(s);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const when = (ms) => new Date(ms).toLocaleString('th-TH', { dateStyle: 'medium', timeStyle: 'short' });
const size = (b) => (b >= 1073741824 ? (b / 1073741824).toFixed(2) + ' GB' : b >= 1048576 ? (b / 1048576).toFixed(1) + ' MB' : Math.max(1, Math.round(b / 1024)) + ' KB');
const extOf = (n) => (String(n).split('.').pop() || '').toUpperCase();
const icon = (id) => `<svg><use href="#i-${id}"/></svg>`;

const CAT_COLORS = ['#007aff', '#ff9500', '#34c759', '#ff2d55', '#af52de'];
const KINDS = [
  { v: 'all', n: 'ทั้งหมด', ic: 'all' },
  { v: 'image', n: 'รูปภาพ', ic: 'image' },
  { v: 'video', n: 'วิดีโอ', ic: 'video' },
  { v: 'audio', n: 'เสียง', ic: 'audio' },
  { v: 'pdf', n: 'เอกสาร PDF', ic: 'pdf' },
];
const KIND_ICON = { image: 'image', video: 'video', audio: 'audio', pdf: 'pdf' };

let cats = [];
let photos = [];
let view = 'all';
let query = '';
let unread = 0;
const fresh = new Set();
const selected = new Set(); // paths
let selecting = false;
let anchor = null; // last clicked path, for shift-range
let visible = []; // current filtered list, in display order
let current = null; // item open in the viewer

const color = (c) => CAT_COLORS[Math.max(0, cats.indexOf(c)) % CAT_COLORS.length];
const byPath = (p) => photos.find((x) => x.path === p);

// ---------- navigation ----------

function renderNav() {
  const count = (fn) => photos.filter(fn).length;
  const item = (v, label, lead, n, extra = '') =>
    `<button class="nav ${view === v ? 'on' : ''}" data-v="${esc(v)}">${lead}<span>${esc(label)}</span>${extra || `<span class="ct">${n}</span>`}</button>`;
  $('#nav').innerHTML =
    `<div class="grp">คลัง</div>` +
    KINDS.map((k) =>
      item(k.v, k.n, icon(k.ic), k.v === 'all' ? photos.length : count((p) => p.kind === k.v), k.v === 'all' && unread ? `<span class="badge">${unread}</span>` : '')
    ).join('') +
    `<div class="grp">หมวดหมู่</div>` +
    cats.map((c) => item(c, c, `<span class="dot" style="background:${color(c)}"></span>`, count((p) => p.category === c))).join('') +
    `<div class="grp">เครื่องมือ</div>` +
    item('convert', 'แปลงไฟล์', icon('wheel'), 0, jobsRunning() ? `<span class="badge">${jobsRunning()}</span>` : '<span class="ct"></span>') +
    item('pdf', 'จัดการ PDF', icon('pages'), 0, org.pages.length ? `<span class="ct">${org.pages.length} หน้า</span>` : '<span class="ct"></span>');
}

function filtered() {
  let list = photos;
  if (KINDS.some((k) => k.v === view) && view !== 'all') list = list.filter((p) => p.kind === view);
  else if (cats.includes(view)) list = list.filter((p) => p.category === view);
  if (query) list = list.filter((p) => p.name.toLowerCase().includes(query));
  return list;
}

function viewTitle() {
  return KINDS.find((k) => k.v === view)?.n ?? (view === 'convert' ? 'แปลงไฟล์' : view === 'pdf' ? 'จัดการ PDF' : view);
}

// ---------- grid ----------

function dayLabel(ms) {
  const d = new Date(ms);
  const today = new Date();
  const y = new Date(); y.setDate(today.getDate() - 1);
  if (d.toDateString() === today.toDateString()) return 'วันนี้';
  if (d.toDateString() === y.toDateString()) return 'เมื่อวาน';
  return d.toLocaleDateString('th-TH', { weekday: 'long', day: 'numeric', month: 'long', ...(d.getFullYear() !== today.getFullYear() ? { year: 'numeric' } : {}) });
}

function tileHtml(p) {
  const k = p.kind;
  const media =
    k === 'image'
      ? `<img loading="lazy" data-src="${convertFileSrc(p.path)}" alt="">`
      : k === 'video'
      ? `<video muted preload="none" data-src="${convertFileSrc(p.path)}#t=0.5"></video>`
      : '';
  const glyph = `<span class="glyph">${icon(KIND_ICON[k] || 'pdf')}<b>${esc(extOf(p.name))}</b></span>`;
  const tag = k === 'video' ? `<span class="tag"><svg><use href="#i-play"/></svg>${esc(extOf(p.name))}</span>` : '';
  return `<button class="tile k-${k} ${selected.has(p.path) ? 'sel' : ''} ${fresh.has(p.path) ? 'new' : ''}" data-p="${esc(p.path)}" title="${esc(p.name)}">
    ${media}${glyph}${tag}<span class="cap">${esc(p.name)}</span><span class="chk" data-chk>${icon('check')}</span></button>`;
}

const lazy = new IntersectionObserver(
  (entries) => {
    for (const e of entries) {
      if (!e.isIntersecting) continue;
      const el = e.target;
      lazy.unobserve(el);
      el.src = el.dataset.src;
      el.onerror = () => { el.hidden = true; };
    }
  },
  { root: $('#main'), rootMargin: '400px' }
);

function renderContent() {
  $('#title').textContent = viewTitle();
  document.body.classList.toggle('selecting', selecting || selected.size > 0);
  $('#selectMode').classList.toggle('on', selecting);
  $('#selectMode span').textContent = selecting ? 'เสร็จ' : 'เลือก';
  $('#pdfbar').hidden = view !== 'pdf';
  if (view === 'convert') return renderConvert();
  if (view === 'pdf') return renderOrganizer();
  $('#openFolder').hidden = false;
  $('#selectMode').hidden = false;
  $('.search').hidden = false;
  visible = filtered();
  $('#sub').textContent = `${visible.length} รายการ` + (query ? ` ที่ตรงกับ “${query}”` : ' · Pictures\\Relay');
  if (!visible.length) {
    $('#content').innerHTML = photos.length
      ? `<div class="empty"><span class="em-ic">${icon('search')}</span><h2>ไม่มีไฟล์ในส่วนนี้</h2><p>${query ? 'ลองค้นหาด้วยคำอื่น' : `ส่งไฟล์จากโทรศัพท์โดยเลือกหมวด “${esc(view)}”`}</p></div>`
      : `<div class="empty"><span class="em-ic">${icon('phone')}</span><h2>พร้อมรับไฟล์แล้ว</h2><p>จับคู่โทรศัพท์ครั้งแรก แล้วรูป วิดีโอ เสียง และ PDF ที่ส่งมาจะแสดงตรงนี้</p><button class="btn pri" data-act="pair">จับคู่โทรศัพท์</button></div>`;
    renderSelbar();
    return;
  }
  const groups = [];
  for (const p of visible) {
    const label = dayLabel(p.received_ms);
    const last = groups[groups.length - 1];
    if (last && last.label === label) last.items.push(p);
    else groups.push({ label, items: [p] });
  }
  $('#content').innerHTML = groups
    .map((g) => `<section class="day"><h3>${esc(g.label)}<small>${g.items.length} รายการ</small></h3><div class="grid">${g.items.map(tileHtml).join('')}</div></section>`)
    .join('');
  document.querySelectorAll('#content [data-src]').forEach((el) => lazy.observe(el));
  renderSelbar();
}

function render() {
  renderNav();
  renderContent();
}

// ---------- selection ----------

function setSel(paths) {
  selected.clear();
  paths.forEach((p) => selected.add(p));
  syncSelection();
}

function syncSelection() {
  document.querySelectorAll('.tile').forEach((t) => t.classList.toggle('sel', selected.has(t.dataset.p)));
  document.body.classList.toggle('selecting', selecting || selected.size > 0);
  renderSelbar();
}

function renderSelbar() {
  const n = selected.size;
  $('#selbar').hidden = n === 0 || view === 'convert';
  if (!n) return;
  const items = [...selected].map(byPath).filter(Boolean);
  $('#selCount').textContent = `เลือก ${n} รายการ`;
  $('#selCopy').disabled = !(n === 1 && items[0]?.kind === 'image');
  $('#selOrganize').hidden = !items.length || !items.every((p) => p.kind === 'pdf');
  $('#selMove').innerHTML = `<option value="" selected disabled>ย้ายไปหมวด…</option>` + cats.map((c) => `<option>${esc(c)}</option>`).join('');
}

function clickTile(path, e) {
  if (e.shiftKey && anchor) {
    const ids = visible.map((p) => p.path);
    const [a, b] = [ids.indexOf(anchor), ids.indexOf(path)].sort((x, y) => x - y);
    if (a >= 0 && b >= 0) ids.slice(a, b + 1).forEach((p) => selected.add(p));
    syncSelection();
    return;
  }
  if (e.ctrlKey || e.metaKey || selecting || e.target.closest('[data-chk]') || selected.size) {
    selected.has(path) ? selected.delete(path) : selected.add(path);
    anchor = path;
    syncSelection();
    return;
  }
  anchor = path;
  openViewer(byPath(path));
}

$('#content').addEventListener('click', (e) => {
  if (e.target.closest('[data-act=pair]')) return showPairing();
  const d = e.target.closest('[data-d]');
  if (d) return invoke('reveal', { path: doneList[+d.dataset.d].output });
  const t = e.target.closest('.tile');
  if (t) clickTile(t.dataset.p, e);
});

$('#content').addEventListener('contextmenu', (e) => {
  e.preventDefault();
  const t = e.target.closest('.tile');
  if (!t) return;
  if (!selected.has(t.dataset.p)) setSel([t.dataset.p]);
  openWheel([...selected], e.clientX, e.clientY);
});

$('#selectMode').onclick = () => {
  selecting = !selecting;
  if (!selecting) selected.clear();
  renderContent();
};
$('#selClear').onclick = () => { selecting = false; setSel([]); renderContent(); };
$('#selConvert').onclick = () => {
  const r = $('#selbar').getBoundingClientRect();
  openWheel([...selected], r.left + r.width / 2, r.top - 200);
};
$('#selCopy').onclick = () => copyImage([...selected][0]);
$('#selReveal').onclick = () => invoke('reveal', { path: [...selected][0] });
$('#selOrganize').onclick = () => openOrganizer([...selected]);
$('#selMove').onchange = async (e) => {
  const cat = e.target.value;
  let moved = 0;
  for (const p of [...selected]) {
    try {
      const m = await invoke('move_photo', { path: p, category: cat });
      photos = photos.map((x) => (x.path === p ? m : x));
      selected.delete(p);
      selected.add(m.path);
      moved++;
    } catch (err) {
      toast('ย้ายไม่ได้', String(err));
    }
  }
  if (moved) toast(`ย้าย ${moved} รายการไปหมวด “${cat}” แล้ว`);
  render();
};

// ---------- viewer ----------

function openViewer(p) {
  if (!p) return;
  current = p;
  fresh.delete(p.path);
  const src = convertFileSrc(p.path);
  const stage = $('#vStage');
  stage.innerHTML =
    p.kind === 'image'
      ? `<img src="${src}" alt="">`
      : p.kind === 'video'
      ? `<video src="${src}" controls autoplay></video>`
      : p.kind === 'audio'
      ? `<div class="v-audio"><span class="glyph-big">${icon('audio')}</span><b>${esc(p.name)}</b><audio src="${src}" controls autoplay></audio></div>`
      : `<iframe src="${src}" title="${esc(p.name)}"></iframe>`;
  $('#vName').textContent = p.name;
  $('#vMeta').innerHTML = `<dt>ได้รับ</dt><dd>${when(p.received_ms)}</dd><dt>ขนาด</dt><dd>${size(p.size)}</dd><dt>ชนิด</dt><dd>${esc(extOf(p.name))}</dd>`;
  $('#vMove').innerHTML = cats.map((c) => `<option ${c === p.category ? 'selected' : ''}>${esc(c)}</option>`).join('');
  $('#vCopy').hidden = p.kind !== 'image';
  $('#vOrganize').hidden = p.kind !== 'pdf';
  $('#viewer').hidden = false;
  $('#vConvert').focus();
}

function closeViewer() {
  $('#vStage').innerHTML = '';
  $('#viewer').hidden = true;
  current = null;
  renderContent();
}

async function copyImage(path) {
  try {
    await invoke('copy_image', { path });
    toast('คัดลอกรูปแล้ว', 'วางใน LINE, Word หรือ Excel ได้เลย');
  } catch (e) {
    toast('คัดลอกไม่ได้', String(e));
  }
}

$('#vClose').onclick = closeViewer;
$('#vOrganize').onclick = () => { const p = current; closeViewer(); openOrganizer([p.path]); };
$('#vCopy').onclick = () => current && copyImage(current.path);
$('#vReveal').onclick = () => current && invoke('reveal', { path: current.path });
$('#vConvert').onclick = () => current && openWheel([current.path], innerWidth / 2 - 150, innerHeight / 2);
$('#vMove').onchange = async (e) => {
  try {
    const m = await invoke('move_photo', { path: current.path, category: e.target.value });
    photos = photos.map((p) => (p.path === current.path ? m : p));
    current = m;
    renderNav();
    toast(`ย้ายไปหมวด “${m.category}” แล้ว`);
  } catch (err) {
    toast('ย้ายไม่ได้', String(err));
  }
};

// ---------- toasts ----------

function toast(title, text, img, actions = []) {
  const t = document.createElement('div');
  t.className = 'toast' + (actions.length ? ' has-actions' : '');
  t.innerHTML = `${img ? `<img src="${img}" alt="">` : `<span class="tick">${icon('check')}</span>`}<div class="toast-t"><b>${esc(title)}</b>${text ? `<span>${esc(text)}</span>` : ''}${
    actions.length ? `<div class="toast-a">${actions.map((a, i) => `<button class="${i === 0 ? 'pri' : ''}" data-i="${i}">${esc(a.label)}</button>`).join('')}</div>` : ''
  }</div>`;
  t.onclick = (e) => {
    const b = e.target.closest('[data-i]');
    if (b) actions[+b.dataset.i].run();
    t.remove();
  };
  $('#toasts').prepend(t);
  setTimeout(() => t.remove(), actions.length ? 12000 : 4500);
  return t;
}

const folderOf = (p) => String(p).replace(/[\\/][^\\/]*$/, '');
const shortFolder = (p) => folderOf(p).split(/[\\/]/).slice(-2).join('\\');
/** Toast for a file Relay just wrote: open it, or show it in Explorer. */
function fileToast(title, path, detail) {
  return toast(title, `${detail ? detail + ' · ' : ''}อยู่ในโฟลเดอร์ ${shortFolder(path)}`, null, [
    { label: 'เปิดไฟล์', run: () => invoke('open_file', { path }).catch((e) => toast('เปิดไม่ได้', String(e))) },
    { label: 'แสดงในโฟลเดอร์', run: () => invoke('reveal', { path }).catch((e) => toast('เปิดโฟลเดอร์ไม่ได้', String(e))) },
  ]);
}

// ---------- pairing + status ----------

async function showPairing() {
  const p = await invoke('pairing');
  $('#qr').innerHTML = p.svg;
  $('#pairMeta').innerHTML = `<dt>PC</dt><dd>${esc(p.pc_name)}</dd><dt>ที่อยู่</dt><dd>${esc(p.hosts.join(', ') || '-')}</dd><dt>พอร์ต</dt><dd>${p.port}</dd>`;
  const warn = p.server_error || '';
  renderAnywhere();
  $('#pairWarn').hidden = !warn;
  $('#pairWarn').textContent = warn;
  $('#copyLink').onclick = async () => {
    try {
      await navigator.clipboard.writeText(p.uri);
      toast('คัดลอกลิงก์แล้ว', 'วางในช่อง “วางลิงก์จับคู่” บนโทรศัพท์');
    } catch {
      toast('คัดลอกไม่ได้', p.uri);
    }
  };
  $('#pair').hidden = false;
}

async function refreshStatus() {
  const p = await invoke('pairing');
  const n = await invoke('network_status').catch(() => null);
  const anywhere = n && n.tailscale_ip && n.firewall_rule;
  $('#pcName').textContent = p.pc_name;
  $('#pairBtn').classList.toggle('err', !!p.server_error || !anywhere);
  $('#status').textContent = p.server_error
    ? 'ไม่ได้รับไฟล์: พอร์ตถูกใช้'
    : anywhere
    ? 'พร้อมรับไฟล์จากทุกที่'
    : 'เฉพาะ Wi‑Fi เดียวกัน · กดเพื่อตั้งค่า';
}

// "Connect from anywhere" checklist: Tailscale on this PC, the firewall, then the phone.
async function renderAnywhere() {
  const box = $('#anywhere');
  const n = await invoke('network_status').catch(() => null);
  if (!n) { box.innerHTML = ''; return; }
  const row = (state, title, text, action = '') =>
    `<div class="aw-row ${state}"><span class="aw-dot">${state === 'ok' ? icon('check') : state === 'warn' ? '!' : '•'}</span><div><b>${title}</b><p>${text}</p>${action}</div></div>`;
  const ts = n.tailscale_ip
    ? row('ok', 'Tailscale บน PC เชื่อมต่อแล้ว', `ที่อยู่ ${esc(n.tailscale_ip)}`)
    : n.tailscale_installed
    ? row('warn', 'Tailscale บน PC ยังไม่ได้ล็อกอิน', 'คลิกไอคอน Tailscale ข้างนาฬิกา แล้วกด Log in ด้วยบัญชีเดียวกับโทรศัพท์')
    : row('warn', 'ยังไม่ได้ติดตั้ง Tailscale บน PC', 'ฟรี ใช้เวลาไม่ถึง 2 นาที ติดตั้งแล้วล็อกอินด้วยบัญชีเดียวกับโทรศัพท์',
        `<button class="btn" data-aw="download">ดาวน์โหลด Tailscale</button>`);
  const fw = n.firewall_rule
    ? row('ok', 'Firewall อนุญาตแล้ว', 'รับไฟล์ผ่าน Tailscale และ Wi‑Fi ได้ทุกเครือข่าย')
    : row('warn', 'Firewall ยังไม่อนุญาตทุกเครือข่าย', 'Windows มักบล็อกเครือข่าย Tailscale กดปุ่มนี้แล้วกด “ใช่” ที่หน้าต่างขอสิทธิ์',
        `<button class="btn pri" data-aw="firewall">อนุญาตใน Firewall</button>`);
  const phone = row(n.tailscale_ip && n.firewall_rule ? 'next' : 'todo', 'บนโทรศัพท์',
    'ติดตั้ง Tailscale ล็อกอินบัญชีเดียวกัน เปิดให้ขึ้น Connected แล้วสแกน QR นี้อีกครั้ง จากนั้นใน YeetFlip บนโทรศัพท์ไปที่ ตั้งค่า › ทดสอบการเชื่อมต่อ');
  box.innerHTML = `<h3>ส่งได้จากทุกที่ (ไม่ต้องใช้ Wi‑Fi เดียวกัน)</h3>${ts}${fw}${phone}
    <button class="later" data-aw="recheck">ตรวจอีกครั้ง</button>`;
}

$('#anywhere').addEventListener('click', async (e) => {
  const b = e.target.closest('[data-aw]');
  if (!b) return;
  if (b.dataset.aw === 'download') invoke('open_url', { url: 'https://tailscale.com/download/windows' }).catch((err) => toast('เปิดไม่ได้', String(err)));
  if (b.dataset.aw === 'firewall') {
    b.disabled = true;
    b.textContent = 'รอการอนุญาต…';
    try {
      const ok = await invoke('allow_firewall');
      toast(ok ? 'อนุญาตใน Firewall แล้ว' : 'ยังไม่ได้อนุญาต', ok ? 'รับไฟล์ได้ทุกเครือข่าย' : 'ลองอีกครั้งแล้วกด “ใช่”');
    } catch (err) {
      toast('ยังไม่ได้อนุญาต', String(err));
    }
  }
  if (b.dataset.aw === 'recheck' || b.dataset.aw === 'firewall') {
    const p = await invoke('pairing');
    $('#qr').innerHTML = p.svg; // the QR now carries the Tailscale address too
    renderAnywhere();
    refreshStatus();
  }
});

$('#pairBtn').onclick = showPairing;
$('#pairDone').onclick = () => { $('#pair').hidden = true; refreshStatus(); };
$('#pair').addEventListener('click', (e) => { if (e.target === $('#pair')) $('#pair').hidden = true; });
$('#openFolder').onclick = () => invoke('reveal', { path: null });
$('#q').addEventListener('input', (e) => { query = e.target.value.trim().toLowerCase(); renderContent(); });

$('#nav').addEventListener('click', (e) => {
  const b = e.target.closest('.nav');
  if (!b) return;
  view = b.dataset.v;
  if (view === 'all') unread = 0;
  setSel([]);
  selecting = false;
  $('#main').scrollTop = 0;
  render();
});

document.addEventListener('keydown', (e) => {
  if (e.target.matches('input, select') && e.key !== 'Escape') return;
  if (view === 'pdf' && $('#viewer').hidden && !wheel && organizerKey(e)) return;
  if (e.key === 'Escape') {
    if (wheel) closeWheel();
    else if (!$('#viewer').hidden) closeViewer();
    else if (!$('#pair').hidden) $('#pair').hidden = true;
    else if (selected.size || selecting) { selecting = false; setSel([]); renderContent(); }
    return;
  }
  const mod = e.ctrlKey || e.metaKey;
  if (mod && e.key.toLowerCase() === 'a' && view !== 'convert') {
    e.preventDefault();
    setSel(visible.map((p) => p.path));
  }
  if (mod && e.key.toLowerCase() === 'c' && !window.getSelection().toString()) {
    const p = current || (selected.size === 1 ? byPath([...selected][0]) : null);
    if (p && p.kind === 'image') { e.preventDefault(); copyImage(p.path); }
  }
});

listen('photo-received', (e) => {
  const p = e.payload;
  photos = [p, ...photos.filter((x) => x.path !== p.path)];
  fresh.add(p.path);
  if (view !== 'all' || document.hidden) unread++;
  render();
  const t = toast('ได้รับไฟล์ใหม่จากโทรศัพท์', `${p.name} · ${p.category}`, p.kind === 'image' ? convertFileSrc(p.path) : null);
  t.onclick = () => { t.remove(); openViewer(p); };
});
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && view === 'all') { unread = 0; renderNav(); }
});

// ---------- conversion wheel ----------

const R_IN = 66;
const R_OUT = 172;
let wheel = null; // { paths, targets, source, count, cx, cy, hover, dragging }
const jobs = new Map();
const doneList = [];

const jobsRunning = () => [...jobs.values()].filter((j) => !j.done).length;
const BADGE = { MP3: '#ff2d55', M4A: '#ff2d55', WAV: '#ff2d55', MP4: '#007aff', MOV: '#5856d6', WEBM: '#34c759', GIF: '#ff9500', PNG: '#007aff', JPG: '#34c759', PDF: '#ff3b30', ICO: '#8e8e93' };
const badge = (n) => `<span class="fmt" style="background:${BADGE[extOf(n)] || '#8e8e93'}">${esc(extOf(n))}</span>`;

function sector(i, n) {
  const a0 = -Math.PI / 2 - Math.PI / n + (i * 2 * Math.PI) / n;
  const a1 = a0 + (2 * Math.PI) / n;
  const p = (r, a) => `${(r * Math.cos(a)).toFixed(2)} ${(r * Math.sin(a)).toFixed(2)}`;
  return `M ${p(R_OUT, a0)} A ${R_OUT} ${R_OUT} 0 0 1 ${p(R_OUT, a1)} L ${p(R_IN, a1)} A ${R_IN} ${R_IN} 0 0 0 ${p(R_IN, a0)} Z`;
}

// Pastel wheel (YeetFlip design): sky cyan at the top, through periwinkle and lavender, to pink.
const WHEEL_STOPS = [[0x9e, 0xdc, 0xf8], [0xb4, 0xc4, 0xf6], [0xc4, 0xbb, 0xf5], [0xd8, 0xbf, 0xf3], [0xf0, 0xc6, 0xf1]];
function wheelColor(i, n) {
  const t = n <= 1 ? 0 : i / (n - 1);
  const f = t * (WHEEL_STOPS.length - 1);
  const k = Math.min(Math.floor(f), WHEEL_STOPS.length - 2);
  const u = f - k;
  return WHEEL_STOPS[k].map((c, j) => Math.round(c + (WHEEL_STOPS[k + 1][j] - c) * u));
}
const rgb = (c) => `rgb(${c.join(',')})`;

const GAP = 7;      // white gap between slices
const CORNER = 12;  // corner radius of each slice

/** A ring sector shrunk by GAP/2 + CORNER; stroking it CORNER*2 wide with round joins gives rounded corners. */
function roundedSector(i, n) {
  const a0 = -Math.PI / 2 - Math.PI / n + (i * 2 * Math.PI) / n;
  const a1 = a0 + (2 * Math.PI) / n;
  const d = GAP / 2 + CORNER;
  const ro = R_OUT - CORNER;
  const ri = R_IN + CORNER;
  // point at radius r on the line parallel to the edge at angle a, offset by d into the slice
  const at = (a, r, side) => {
    const ux = Math.cos(a), uy = Math.sin(a);
    const nx = -uy * side, ny = ux * side;
    const t = Math.sqrt(Math.max(r * r - d * d, 0));
    return [(d * nx + t * ux).toFixed(2), (d * ny + t * uy).toFixed(2)];
  };
  const [is, os, oe, ie] = [at(a0, ri, 1), at(a0, ro, 1), at(a1, ro, -1), at(a1, ri, -1)];
  return `M ${is} L ${os} A ${ro} ${ro} 0 0 1 ${oe} L ${ie} A ${ri} ${ri} 0 0 0 ${is} Z`;
}

function renderWheel() {
  const w = wheel;
  const n = w.targets.length;
  const slices = w.targets
    .map((t, i) => {
      const mid = -Math.PI / 2 + (i * 2 * Math.PI) / n;
      const r = (R_IN + R_OUT) / 2 + 2;
      const x = (r * Math.cos(mid)).toFixed(1);
      const y = (r * Math.sin(mid)).toFixed(1);
      const c = rgb(wheelColor(i, n));
      const hot = w.hover === i;
      const d = roundedSector(i, n);
      return `<g class="slice ${hot ? 'hot' : ''}">
        ${hot ? `<path d="${d}" class="ring" style="stroke-width:${CORNER * 2 + 6}px"></path>` : ''}
        <path d="${d}" style="fill:${c};stroke:${c};stroke-width:${CORNER * 2}px"></path>
        <text x="${x}" y="${t.sub ? +y - 2 : +y + 7}" class="lb">${esc(t.label)}</text>
        ${t.sub ? `<text x="${x}" y="${+y + 17}" class="sb2">${esc(t.sub)}</text>` : ''}
      </g>`;
    })
    .join('');
  const hov = w.hover >= 0 ? w.targets[w.hover] : null;
  $('#wheel').innerHTML = `<svg viewBox="-190 -190 380 380" role="menu" aria-label="แปลงไฟล์เป็น">
    <defs>
      <linearGradient id="arrow" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#4a6cf0"/><stop offset="1" stop-color="#8a5ce8"/></linearGradient>
      <radialGradient id="hubFill" cx=".5" cy=".35" r=".7"><stop offset="0" stop-color="#ffffff"/><stop offset="1" stop-color="#f3f1fb"/></radialGradient>
    </defs>
    <circle r="${R_OUT + 8}" class="rim"></circle>
    ${slices}
    <circle r="${R_IN - 2}" class="hub"></circle>
    <image href="mark.png" x="-34" y="-46" width="68" height="39"></image>
    <text y="20" class="c1">${w.count} ${esc(w.source)}</text>
    <text y="42" class="c2">${hov ? '→ ' + esc(hov.label + (hov.sub ? ' ' + hov.sub : '')) : w.dragging ? 'วางบนรูปแบบ' : 'เลือกรูปแบบ'}</text>
  </svg>`;
  $('#wheel').style.left = w.cx + 'px';
  $('#wheel').style.top = w.cy + 'px';
}

async function openWheel(paths, x, y, dragging = false) {
  const info = await invoke('conversion_targets', { paths });
  if (!info.count) {
    toast('ไฟล์ชนิดนี้ยังแปลงไม่ได้', 'รองรับรูป วิดีโอ เสียง และ PDF');
    return false;
  }
  const m = R_OUT + 8;
  wheel = {
    paths,
    targets: info.targets,
    source: info.source,
    count: info.count,
    cx: Math.min(Math.max(x, m), innerWidth - m),
    cy: Math.min(Math.max(y, m), innerHeight - m),
    hover: -1,
    dragging,
  };
  if (info.count < paths.length) toast(`แปลงได้ ${info.count} จาก ${paths.length} ไฟล์`, `วงล้อนี้ใช้กับไฟล์ ${info.source} ที่เลือก ไฟล์ชนิดอื่นให้แปลงแยก`);
  $('#wheel').hidden = false;
  $('#wheelScrim').hidden = false;
  renderWheel();
  return true;
}

function closeWheel() {
  wheel = null;
  $('#wheel').hidden = true;
  $('#wheelScrim').hidden = true;
}

function pick(x, y) {
  if (!wheel) return -1;
  const dx = x - wheel.cx;
  const dy = y - wheel.cy;
  const d = Math.hypot(dx, dy);
  if (d < R_IN || d > R_OUT + 12) return -1;
  const n = wheel.targets.length;
  let a = Math.atan2(dy, dx) + Math.PI / 2 + Math.PI / n;
  a = ((a % (2 * Math.PI)) + 2 * Math.PI) % (2 * Math.PI);
  return Math.floor(a / ((2 * Math.PI) / n));
}

function hoverAt(x, y) {
  const h = pick(x, y);
  if (wheel && h !== wheel.hover) {
    wheel.hover = h;
    renderWheel();
  }
}

async function startConvert(i) {
  const w = wheel;
  const t = w.targets[i];
  closeWheel();
  try {
    await invoke('convert_files', { paths: w.paths, target: t.id });
  } catch (e) {
    toast('แปลงไม่ได้', String(e));
  }
}

$('#wheel').addEventListener('pointermove', (e) => hoverAt(e.clientX, e.clientY));
$('#wheel').addEventListener('click', (e) => {
  const i = pick(e.clientX, e.clientY);
  if (i >= 0) startConvert(i);
  else if (Math.hypot(e.clientX - wheel.cx, e.clientY - wheel.cy) > R_OUT + 12) closeWheel();
});
$('#wheel').addEventListener('contextmenu', (e) => e.preventDefault());
$('#wheelScrim').addEventListener('pointerdown', closeWheel);
$('#wheelScrim').addEventListener('contextmenu', (e) => e.preventDefault());

// Drag files from Explorer: the wheel opens under the cursor; drop on a slice.
const dpr = () => window.devicePixelRatio || 1;
const pos = (p) => ({ x: p.x / dpr(), y: p.y / dpr() });
let dragPaths = null;
listen('tauri://drag-enter', async (e) => {
  dragPaths = e.payload.paths || [];
  document.body.classList.add('dropping');
  if (view === 'pdf') return;
  const { x, y } = pos(e.payload.position);
  if (dragPaths.length) await openWheel(dragPaths, x, y, true);
});
listen('tauri://drag-over', (e) => {
  const { x, y } = pos(e.payload.position);
  hoverAt(x, y);
});
listen('tauri://drag-leave', () => {
  document.body.classList.remove('dropping');
  if (wheel && wheel.dragging) closeWheel();
});
listen('tauri://drag-drop', async (e) => {
  document.body.classList.remove('dropping');
  if (view === 'pdf') return addPdfs(e.payload.paths || dragPaths || []);
  const { x, y } = pos(e.payload.position);
  if (!wheel) await openWheel(e.payload.paths || dragPaths || [], x, y);
  if (!wheel) return;
  wheel.dragging = false;
  const i = pick(x, y);
  if (i >= 0) startConvert(i);
  else renderWheel();
});

listen('convert', (e) => {
  const j = e.payload;
  jobs.set(j.job, j);
  if (j.done) {
    jobs.delete(j.job);
    if (j.error) {
      toast(`แปลง ${j.name} ไม่สำเร็จ`, j.error);
    } else {
      doneList.unshift(j);
      const many = j.outputs.length > 1;
      fileToast(many ? `แปลงเสร็จ ${j.outputs.length} ไฟล์` : 'แปลงเสร็จแล้ว', j.output, many ? `${j.name} → ${extOf(j.output_name)} หน้าละไฟล์` : j.output_name);
      if (j.in_library) invoke('list_photos').then((p) => { photos = p; render(); });
    }
  }
  renderProgress();
  renderNav();
  if (view === 'convert') renderConvert();
});

function renderProgress() {
  const running = [...jobs.values()];
  $('#progress').hidden = !running.length;
  $('#progress').innerHTML = running
    .map((j) => `<div class="job"><div class="job-t"><b>${esc(j.name)}</b><span>→ ${esc(extOf(j.output_name || ''))} · ${Math.round(j.progress * 100)}%</span></div><i style="--p:${j.progress}"></i></div>`)
    .join('');
}

function renderConvert() {
  $('#title').textContent = 'แปลงไฟล์';
  $('#sub').textContent = 'ไฟล์ใหม่จะอยู่ในโฟลเดอร์เดียวกับไฟล์ต้นฉบับ และไม่เขียนทับของเดิม';
  $('#openFolder').hidden = true;
  $('#selectMode').hidden = true;
  $('.search').hidden = true;
  $('#selbar').hidden = true;
  $('#content').innerHTML = `<div class="stage">
      <div class="stage-ring"></div>
      <h2>ลากไฟล์มาวางตรงนี้</h2>
      <p>วงล้อจะเปิดใต้เมาส์ ปล่อยไฟล์บนรูปแบบที่ต้องการ ระบบจะแปลงให้ทันที ลากหลายไฟล์พร้อมกันได้<br>หรือคลิกขวาที่ไฟล์ใดก็ได้ในคลัง</p>
      <div class="formats">
        <div><b>${icon('image')}รูปภาพ</b>JPG · PNG · HEIC · WEBP → PNG · JPG · WEBP · PDF · TIFF · BMP · ICO</div>
        <div><b>${icon('pdf')}PDF</b>→ JPG · PNG · WEBP · TIFF · BMP (หน้าละ 1 รูป)</div>
        <div><b>${icon('video')}วิดีโอ</b>MP4 · MOV · MKV · AVI … → MP4 · 720p · WEBM · MOV · GIF · MP3</div>
        <div><b>${icon('audio')}เสียง</b>MP3 · M4A · WAV · FLAC … → MP3 · M4A · WAV · OGG · FLAC · OPUS</div>
      </div>
    </div>
    <div class="done">
      <h3>ไฟล์ที่แปลงแล้ว</h3>
      ${doneList.length
        ? `<div class="chips">${doneList.map((j, i) => `<button class="chip" data-d="${i}" title="${esc(j.output)}">${badge(j.output_name)}<span>${esc(j.outputs.length > 1 ? `${j.name} (${j.outputs.length} หน้า)` : j.output_name)}</span><small>${esc(shortFolder(j.output))}</small></button>`).join('')}</div>
           <p class="muted small">คลิกเพื่อแสดงไฟล์ในโฟลเดอร์ ไฟล์ที่แปลงจะอยู่ในโฟลเดอร์เดียวกับไฟล์ต้นฉบับ</p>`
        : '<p class="muted">ไฟล์ที่แปลงเสร็จจะแสดงตรงนี้</p>'}
    </div>`;
}

// ---------- in-app updates ----------

let pendingUpdate = null;

function renderUpdate(state, extra = {}) {
  const box = $('#update');
  const u = pendingUpdate;
  if (!u || state === 'hidden') { box.hidden = true; return; }
  box.hidden = false;
  if (state === 'ready') {
    const notes = (u.notes || '').trim();
    box.innerHTML = `<h3>มีอัปเดตใหม่</h3>
      <p>เวอร์ชัน ${esc(u.version)} · ตอนนี้ใช้ ${esc(u.current)}</p>
      ${notes ? `<p class="notes">${esc(notes)}</p>` : ''}
      <button class="btn pri" id="updNow">อัปเดตเลย</button>
      <button class="later" id="updLater">ไว้ทีหลัง</button>`;
    $('#updNow').onclick = installUpdate;
    $('#updLater').onclick = () => renderUpdate('hidden');
  } else if (state === 'downloading') {
    const pct = extra.total ? Math.round((extra.got / extra.total) * 100) : null;
    box.innerHTML = `<h3>กำลังอัปเดต</h3><p>${pct === null ? 'กำลังดาวน์โหลด…' : `ดาวน์โหลด ${pct}%`}</p><i style="--p:${pct === null ? 0.1 : pct / 100}"></i>`;
  } else if (state === 'installing') {
    box.innerHTML = `<h3>กำลังติดตั้ง</h3><p>YeetFlip จะปิดแล้วเปิดใหม่เองในไม่กี่วินาที</p><i style="--p:1"></i>`;
  } else if (state === 'error') {
    box.innerHTML = `<h3>อัปเดตไม่สำเร็จ</h3><p>${esc(extra.message || '')}</p><button class="btn" id="updNow">ลองอีกครั้ง</button>`;
    $('#updNow').onclick = installUpdate;
  }
}

async function checkUpdate(manual = false) {
  const btn = $('#checkUpd');
  if (manual) { btn.disabled = true; btn.textContent = 'กำลังตรวจ…'; }
  try {
    const u = await invoke('check_update');
    if (u) {
      if (!pendingUpdate || pendingUpdate.version !== u.version) pendingUpdate = u;
      renderUpdate('ready');
    } else if (manual) {
      toast('เป็นเวอร์ชันล่าสุดแล้ว', `YeetFlip ${$('#ver').dataset.v || ''}`);
    }
  } catch (e) {
    // automatic checks stay quiet when offline; a manual check says what went wrong
    if (manual) toast('ตรวจหาอัปเดตไม่ได้', `${e} · ตรวจว่าเครื่องนี้เปิดเว็บ github.com ได้`);
  } finally {
    if (manual) { btn.disabled = false; btn.textContent = 'ตรวจหาอัปเดต'; }
  }
}
$('#checkUpd').onclick = () => checkUpdate(true);

async function installUpdate() {
  renderUpdate('downloading', {});
  try {
    await invoke('install_update');
  } catch (e) {
    renderUpdate('error', { message: String(e) });
  }
}

listen('update-progress', (e) => {
  const [got, total] = e.payload;
  if (total && got >= total) renderUpdate('installing');
  else renderUpdate('downloading', { got, total });
});

// ---------- start ----------

(async () => {
  cats = await invoke('categories');
  photos = await invoke('list_photos');
  render();
  refreshStatus();
  invoke('app_version').then((v) => { if (v) { $('#ver').textContent = `YeetFlip ${v}`; $('#ver').dataset.v = v; } }).catch(() => {});
  if (!photos.length) showPairing();
  setTimeout(checkUpdate, 4000);
  setInterval(checkUpdate, 6 * 60 * 60 * 1000);
})();


// ---------- PDF organiser: merge, delete, rotate, reorder, extract ----------
// The page list is the whole model; saving writes it out as a new PDF.

const SRC_COLORS = ['#9edcf8', '#c4bbf5', '#f0c6f1', '#b4c4f6', '#d8bff3', '#a9e5d6'];
const org = { sources: [], pages: [], sel: new Set(), history: [], anchor: null, nextId: 1 };
const thumbs = new Map(); // "path#page" -> blob URL

function orgSnapshot() {
  org.history.push(JSON.stringify(org.pages));
  if (org.history.length > 60) org.history.shift();
}
function orgUndo() {
  const prev = org.history.pop();
  if (!prev) return;
  org.pages = JSON.parse(prev);
  org.sel.clear();
  renderOrganizer();
}

async function addPdfs(paths) {
  const fresh = paths.filter((p) => /\.pdf$/i.test(p) && !org.sources.some((s) => s.path === p));
  if (!fresh.length) {
    if (paths.length) toast('เพิ่มได้เฉพาะไฟล์ PDF', 'หรือไฟล์นี้อยู่ในรายการแล้ว');
    return;
  }
  try {
    const added = await invoke('pdf_open', { paths: fresh });
    orgSnapshot();
    for (const src of added) {
      const file = org.sources.length;
      org.sources.push({ ...src, color: SRC_COLORS[file % SRC_COLORS.length] });
      src.pages.forEach((pg) => org.pages.push({ id: org.nextId++, file, page: pg.index, rotate: 0 }));
    }
    renderOrganizer();
    renderNav();
  } catch (e) {
    toast('เปิด PDF ไม่ได้', String(e));
  }
}

function openOrganizer(paths) {
  view = 'pdf';
  setSel([]);
  selecting = false;
  render();
  addPdfs(paths);
}

function removeSource(file) {
  orgSnapshot();
  org.pages = org.pages.filter((p) => p.file !== file);
  org.sources[file].removed = true;
  org.sel.clear();
  if (org.sources.every((s) => s.removed)) { org.sources = []; org.pages = []; org.history = []; }
  renderOrganizer();
  renderNav();
}

function rotatePages(ids, by) {
  orgSnapshot();
  org.pages.forEach((p) => { if (ids.has(p.id)) p.rotate = (((p.rotate + by) % 360) + 360) % 360; });
  renderOrganizer();
}

function deletePages(ids) {
  if (!ids.size) return;
  orgSnapshot();
  org.pages = org.pages.filter((p) => !ids.has(p.id));
  org.sel.clear();
  renderOrganizer();
  renderNav();
  toast(`ลบ ${ids.size} หน้าแล้ว`, 'กด Ctrl+Z เพื่อย้อนกลับ');
}

async function savePdf(pages, label) {
  const used = [...new Set(pages.map((p) => p.file))].sort((a, b) => a - b);
  const remap = new Map(used.map((f, i) => [f, i]));
  try {
    const out = await invoke('pdf_save', {
      sources: used.map((f) => org.sources[f].path),
      pages: pages.map((p) => ({ file: remap.get(p.file), page: p.page, rotate: p.rotate })),
    });
    fileToast(label, out.path, `${out.name} · ${pages.length} หน้า`);
    if (out.in_library) invoke('list_photos').then((p) => { photos = p; renderNav(); });
    doneList.unshift({ name: out.name, output: out.path, output_name: out.name, outputs: [out.path] });
  } catch (e) {
    toast('บันทึกไม่สำเร็จ', String(e));
  }
}

// Fit a page (after its extra rotation) into the card's preview box.
const BOX_W = 150, BOX_H = 196;
function fitStyle(p, natural) {
  const info = org.sources[p.file].pages[p.page];
  const [w0, h0] = natural || [info.width, info.height];
  const turned = p.rotate % 180 !== 0;
  const [ew, eh] = turned ? [h0, w0] : [w0, h0];
  const k = Math.min(BOX_W / ew, BOX_H / eh);
  const [dw, dh] = [ew * k, eh * k];
  const [iw, ih] = turned ? [dh, dw] : [dw, dh];
  return `width:${iw.toFixed(1)}px;height:${ih.toFixed(1)}px;transform:translate(-50%,-50%) rotate(${p.rotate}deg)`;
}

const thumbObserver = new IntersectionObserver(
  (entries) => {
    for (const e of entries) {
      if (!e.isIntersecting) continue;
      thumbObserver.unobserve(e.target);
      loadThumb(e.target);
    }
  },
  { root: $('#main'), rootMargin: '600px' }
);

async function loadThumb(img) {
  const key = img.dataset.k;
  let url = thumbs.get(key);
  if (!url) {
    const [path, page] = [img.dataset.path, +img.dataset.page];
    try {
      const buf = await invoke('pdf_thumb', { path, page, width: 300 });
      url = URL.createObjectURL(new Blob([buf], { type: 'image/png' }));
      thumbs.set(key, url);
    } catch {
      return;
    }
  }
  img.onload = () => {
    const p = org.pages.find((x) => x.id === +img.closest('.pg')?.dataset.id);
    if (p) img.style.cssText = fitStyle(p, [img.naturalWidth, img.naturalHeight]);
    img.classList.add('in');
  };
  img.src = url;
}

function renderOrganizer() {
  $('#title').textContent = 'จัดการ PDF';
  $('#openFolder').hidden = true;
  $('#selectMode').hidden = true;
  $('.search').hidden = true;
  $('#selbar').hidden = true;
  const live = org.sources.filter((s) => !s.removed);
  if (!org.pages.length && !live.length) {
    $('#sub').textContent = 'รวมไฟล์ ลบหน้า หมุน และจัดเรียงหน้าใหม่ ไฟล์เดิมไม่ถูกแก้ไข';
    $('#content').innerHTML = `<div class="stage">
        <span class="em-ic big">${icon('pages')}</span>
        <h2>ลากไฟล์ PDF มาวางตรงนี้</h2>
        <p>รวมหลายไฟล์เป็นไฟล์เดียว ลบหน้าที่ไม่ต้องการ หมุนหน้า ลากเพื่อเรียงหน้าใหม่ แยกบางหน้าเป็นไฟล์ใหม่ หรือ<b>แยกทุกหน้าเป็นรูป</b> ตั้งชื่อเรียงกัน 001, 002, 003 …</p>
        <div class="row"><button class="btn pri" data-org="pick">${icon('plus')}เลือกไฟล์ PDF</button></div>
        <p class="muted small">หรือเลือกไฟล์ PDF ในคลัง แล้วกด “จัดการ PDF” ที่แถบด้านล่าง</p>
      </div>`;
    $('#pdfbar').hidden = true;
    return;
  }
  $('#sub').textContent = `${org.pages.length} หน้า จาก ${live.length} ไฟล์ · คลิกเพื่อเลือก ลากเพื่อจัดลำดับ`;
  const chips = org.sources
    .map((s, i) => (s.removed ? '' : `<span class="src-chip"><i style="background:${s.color}"></i><b>${esc(s.name)}</b><small>${s.pages.length} หน้า</small><button data-org="rmsrc" data-f="${i}" aria-label="เอาไฟล์นี้ออก">${icon('close')}</button></span>`))
    .join('');
  const cards = org.pages
    .map((p, i) => {
      const src = org.sources[p.file];
      const k = `${src.path}#${p.page}`;
      return `<div class="pg ${org.sel.has(p.id) ? 'sel' : ''}" data-id="${p.id}" style="--src:${src.color}">
        <div class="pg-box"><img data-k="${esc(k)}" data-path="${esc(src.path)}" data-page="${p.page}" style="${fitStyle(p)}" alt=""></div>
        <div class="pg-actions">
          <button data-org="rotl" title="หมุนซ้าย">${icon('rotl')}</button>
          <button data-org="rotr" title="หมุนขวา">${icon('rotr')}</button>
          <button data-org="del" title="ลบหน้า">${icon('trash')}</button>
        </div>
        <div class="pg-foot"><span class="pg-n">${i + 1}</span><span class="pg-src">${live.length > 1 ? esc(src.name.replace(/\.pdf$/i, '')) + ' · ' : ''}หน้า ${p.page + 1}</span></div>
      </div>`;
    })
    .join('');
  $('#content').innerHTML = `<div class="src-row">${chips}<button class="src-add" data-org="pick">${icon('plus')}เพิ่ม PDF</button></div>
    <div class="pages" id="pages">${cards || '<p class="muted">ลบทุกหน้าแล้ว กด Ctrl+Z เพื่อย้อนกลับ</p>'}</div>`;
  document.querySelectorAll('#pages img[data-k]').forEach((img) => {
    if (thumbs.has(img.dataset.k)) loadThumb(img);
    else thumbObserver.observe(img);
  });
  renderPdfBar();
}

function renderPdfBar() {
  const bar = $('#pdfbar');
  bar.hidden = view !== 'pdf' || !org.pages.length;
  if (bar.hidden) return;
  const n = org.sel.size;
  bar.innerHTML = n
    ? `<span class="sel-count">เลือก ${n} หน้า</span>
       <button class="sb" data-org="rotl-sel">${icon('rotl')}หมุนซ้าย</button>
       <button class="sb" data-org="rotr-sel">${icon('rotr')}หมุนขวา</button>
       <button class="sb" data-org="del-sel">${icon('trash')}ลบ</button>
       <button class="sb" data-org="extract">${icon('extract')}แยกเป็น PDF</button>
       <button class="sb pri" data-org="split">${icon('split')}แยกเป็นรูป</button>
       <button class="sb icon" data-org="clearsel" aria-label="ยกเลิกการเลือก">${icon('close')}</button>`
    : `<span class="sel-count">${org.pages.length} หน้า</span>
       <button class="sb" data-org="undo" ${org.history.length ? '' : 'disabled'}>${icon('undo')}ย้อนกลับ</button>
       <button class="sb" data-org="reset">เริ่มใหม่</button>
       ${org.sources.filter((s) => !s.removed).length > 1
         ? `<button class="sb" data-org="split">${icon('split')}แยกเป็นรูป</button>
            <button class="sb pri" data-org="save">${icon('pages')}รวมและบันทึกเป็น PDF ใหม่</button>`
         : `<button class="sb" data-org="save">${icon('pages')}บันทึกเป็น PDF ใหม่</button>
            <button class="sb pri" data-org="split">${icon('split')}แยกเป็นรูป</button>`}`;
}

function selectPage(id, e) {
  const ids = org.pages.map((p) => p.id);
  if (e.shiftKey && org.anchor != null) {
    const [a, b] = [ids.indexOf(org.anchor), ids.indexOf(id)].sort((x, y) => x - y);
    ids.slice(a, b + 1).forEach((x) => org.sel.add(x));
  } else if (e.ctrlKey || e.metaKey || org.sel.size) {
    org.sel.has(id) ? org.sel.delete(id) : org.sel.add(id);
    org.anchor = id;
  } else {
    org.sel.add(id);
    org.anchor = id;
  }
  document.querySelectorAll('.pg').forEach((c) => c.classList.toggle('sel', org.sel.has(+c.dataset.id)));
  renderPdfBar();
}

async function orgAction(act, el) {
  const card = el.closest('.pg');
  const id = card ? +card.dataset.id : null;
  switch (act) {
    case 'pick': return addPdfs(await invoke('pick_pdfs'));
    case 'rmsrc': return removeSource(+el.dataset.f);
    case 'rotl': return rotatePages(new Set([id]), -90);
    case 'rotr': return rotatePages(new Set([id]), 90);
    case 'del': return deletePages(new Set([id]));
    case 'rotl-sel': return rotatePages(org.sel, -90);
    case 'rotr-sel': return rotatePages(org.sel, 90);
    case 'del-sel': return deletePages(new Set(org.sel));
    case 'clearsel': org.sel.clear(); return renderOrganizer();
    case 'undo': return orgUndo();
    case 'reset': org.sources = []; org.pages = []; org.sel.clear(); org.history = []; renderOrganizer(); return renderNav();
    case 'extract': return savePdf(org.pages.filter((p) => org.sel.has(p.id)), `แยก ${org.sel.size} หน้าเป็นไฟล์ใหม่แล้ว`);
    case 'save': return savePdf(org.pages, 'บันทึก PDF แล้ว');
    case 'split': return openExport(org.sel.size ? org.pages.filter((p) => org.sel.has(p.id)) : org.pages);
  }
}

$('#pdfbar').addEventListener('click', (e) => {
  const b = e.target.closest('[data-org]');
  if (b && !b.disabled) orgAction(b.dataset.org, b);
});

// Reorder by dragging (pointer events: the webview's HTML drag-and-drop is taken by file drops).
let drag = null;
$('#content').addEventListener('pointerdown', (e) => {
  if (view !== 'pdf' || e.button !== 0) return;
  const b = e.target.closest('[data-org]');
  if (b) return; // buttons handle their own click
  const card = e.target.closest('.pg');
  if (!card) return;
  drag = { id: +card.dataset.id, x: e.clientX, y: e.clientY, moving: false, card, target: null, after: false, e };
  card.setPointerCapture(e.pointerId);
});
$('#content').addEventListener('pointermove', (e) => {
  if (!drag) return;
  if (!drag.moving && Math.hypot(e.clientX - drag.x, e.clientY - drag.y) < 6) return;
  if (!drag.moving) {
    drag.moving = true;
    if (!org.sel.has(drag.id)) { org.sel.clear(); org.sel.add(drag.id); }
    document.querySelectorAll('.pg').forEach((c) => c.classList.toggle('sel', org.sel.has(+c.dataset.id)));
    const ghost = drag.card.cloneNode(true);
    ghost.classList.add('ghost');
    if (org.sel.size > 1) ghost.dataset.count = org.sel.size;
    document.body.appendChild(ghost);
    drag.ghost = ghost;
    document.body.classList.add('reordering');
  }
  drag.ghost.style.left = e.clientX - 75 + 'px';
  drag.ghost.style.top = e.clientY - 110 + 'px';
  drag.ghost.hidden = true;
  const under = document.elementFromPoint(e.clientX, e.clientY)?.closest('.pg');
  drag.ghost.hidden = false;
  document.querySelectorAll('.pg.drop-before, .pg.drop-after').forEach((c) => c.classList.remove('drop-before', 'drop-after'));
  if (under && !org.sel.has(+under.dataset.id)) {
    const r = under.getBoundingClientRect();
    drag.after = e.clientX > r.left + r.width / 2;
    drag.target = +under.dataset.id;
    under.classList.add(drag.after ? 'drop-after' : 'drop-before');
  } else {
    drag.target = null;
  }
  // scroll near the edges
  const m = $('#main').getBoundingClientRect();
  if (e.clientY > m.bottom - 60) $('#main').scrollTop += 14;
  if (e.clientY < m.top + 140) $('#main').scrollTop -= 14;
});
function endDrag(e) {
  if (!drag) return;
  const d = drag;
  drag = null;
  document.body.classList.remove('reordering');
  d.ghost?.remove();
  document.querySelectorAll('.pg.drop-before, .pg.drop-after').forEach((c) => c.classList.remove('drop-before', 'drop-after'));
  if (!d.moving) return selectPage(d.id, d.e);
  if (d.target == null) return;
  orgSnapshot();
  const moving = org.pages.filter((p) => org.sel.has(p.id));
  const rest = org.pages.filter((p) => !org.sel.has(p.id));
  let at = rest.findIndex((p) => p.id === d.target) + (d.after ? 1 : 0);
  rest.splice(at, 0, ...moving);
  org.pages = rest;
  renderOrganizer();
}
$('#content').addEventListener('pointerup', endDrag);
$('#content').addEventListener('pointercancel', endDrag);
$('#content').addEventListener('click', (e) => {
  if (view !== 'pdf') return;
  const b = e.target.closest('[data-org]');
  if (b) { e.stopPropagation(); orgAction(b.dataset.org, b); }
}, true);

function organizerKey(e) {
  const mod = e.ctrlKey || e.metaKey;
  if (mod && e.key.toLowerCase() === 'z') { e.preventDefault(); orgUndo(); return true; }
  if (mod && e.key.toLowerCase() === 'a') { e.preventDefault(); org.pages.forEach((p) => org.sel.add(p.id)); renderOrganizer(); return true; }
  if ((e.key === 'Delete' || e.key === 'Backspace') && org.sel.size) { e.preventDefault(); deletePages(new Set(org.sel)); return true; }
  if (e.key === 'Escape' && org.sel.size) { org.sel.clear(); renderOrganizer(); return true; }
  return false;
}


// ---------- split pages into numbered images ----------

const EX_KEY = 'yeetflip.export';
const exPrefs = (() => { try { return JSON.parse(localStorage.getItem(EX_KEY)) || {}; } catch { return {}; } })();
let ex = null; // { pages, prefix, start, pad, format, dpi, folder, running, done, total }

function exNames() {
  const n = ex.pages.length;
  const last = ex.start + n - 1;
  const w = ex.pad ? String(last).length : 0;
  const ext = ex.format === 'jpg70' ? 'jpg' : ex.format;
  const clean = ex.prefix.replace(/[<>:"/\\|?*\u0000-\u001f]/g, '');
  const name = (k) => `${clean}${String(ex.start + k).padStart(w, '0')}.${ext}`;
  return n <= 3 ? [...Array(n).keys()].map(name) : [name(0), name(1), name(2), '…', name(n - 1)];
}

function openExport(pages) {
  if (!pages.length) return;
  const first = org.sources[pages[0].file];
  const stem = first.name.replace(/\.pdf$/i, '');
  ex = {
    pages,
    prefix: `${stem}_`,
    start: 1,
    pad: exPrefs.pad ?? true,
    format: exPrefs.format || 'jpg',
    dpi: exPrefs.dpi || 200,
    folder: null,
    stem,
    running: false,
  };
  renderExport();
  $('#exportSheet').hidden = false;
  setTimeout(() => $('#exPrefix')?.select(), 50);
}

function seg(name, options, value) {
  return `<div class="seg" role="radiogroup">${options
    .map(([v, label]) => `<button type="button" data-seg="${name}" data-v="${v}" class="${String(v) === String(value) ? 'on' : ''}">${label}</button>`)
    .join('')}</div>`;
}

function renderExport() {
  const n = ex.pages.length;
  const body = $('#exportBody');
  if (ex.running) {
    const pct = ex.total ? Math.round((ex.done / ex.total) * 100) : 0;
    body.innerHTML = `<div class="ex">
      <h2>กำลังแยกเป็นรูป</h2>
      <p class="muted">${ex.done || 0} จาก ${n} หน้า</p>
      <div class="ex-bar"><i style="--p:${pct / 100}"></i></div>
      <p class="muted small">${esc(exNames()[0])} …</p>
    </div>`;
    return;
  }
  body.innerHTML = `<div class="ex">
    <div class="ex-title"><span class="em-ic">${icon('split')}</span><div><h2>แยกเป็นรูป</h2><p class="muted">${n} หน้า → ${n} รูป ตามลำดับที่จัดไว้</p></div></div>

    <label class="field" for="exPrefix">ชื่อไฟล์</label>
    <div class="ex-name">
      <input id="exPrefix" value="${esc(ex.prefix)}" placeholder="เช่น ใบงาน_" spellcheck="false">
      <span class="ex-plus">+ เลขเริ่มที่</span>
      <input id="exStart" type="number" min="0" value="${ex.start}">
    </div>
    <label class="check"><input type="checkbox" id="exPad" ${ex.pad ? 'checked' : ''}> เติม 0 หน้าเลข (001, 002 … ${String(ex.start + n - 1)}) ให้เรียงถูกทุกโปรแกรม</label>
    <div class="ex-preview">${exNames().map((x) => `<span>${esc(x)}</span>`).join('')}</div>

    <div class="ex-grid">
      <div><label class="field">รูปแบบ</label>${seg('format', [['jpg', 'JPG'], ['png', 'PNG'], ['webp', 'WEBP']], ex.format)}</div>
      <div><label class="field">ความละเอียด</label>${seg('dpi', [[150, 'ปกติ'], [200, 'คมชัด'], [300, 'พิมพ์']], ex.dpi)}<small class="muted">${ex.dpi} dpi${ex.dpi >= 300 ? ' · ไฟล์ใหญ่ ใช้เวลานานขึ้น' : ''}</small></div>
    </div>

    <label class="field">บันทึกที่</label>
    <div class="ex-folder">
      <span>${icon('folder')}${esc(ex.folder ? ex.folder : `โฟลเดอร์ใหม่ “${ex.stem} (รูป)” ข้างไฟล์ PDF`)}</span>
      <button type="button" class="btn" data-ex="folder">${ex.folder ? 'เปลี่ยน' : 'เลือกโฟลเดอร์อื่น'}</button>
      ${ex.folder ? '<button type="button" class="btn" data-ex="nofolder">ใช้โฟลเดอร์ใหม่</button>' : ''}
    </div>

    <div class="row ex-actions">
      <button type="button" class="btn" data-ex="cancel">ยกเลิก</button>
      <button type="button" class="btn pri" data-ex="go">${icon('split')}แยกเป็น ${n} รูป</button>
    </div>
  </div>`;
}

function exSavePrefs() {
  try { localStorage.setItem(EX_KEY, JSON.stringify({ pad: ex.pad, format: ex.format, dpi: ex.dpi })); } catch {}
}

$('#exportBody').addEventListener('input', (e) => {
  if (!ex || ex.running) return;
  if (e.target.id === 'exPrefix') ex.prefix = e.target.value;
  if (e.target.id === 'exStart') ex.start = Math.max(0, parseInt(e.target.value || '0', 10) || 0);
  if (e.target.id === 'exPad') ex.pad = e.target.checked;
  $('#exportBody .ex-preview').innerHTML = exNames().map((x) => `<span>${esc(x)}</span>`).join('');
  const lab = $('#exportBody .check');
  if (lab && e.target.id !== 'exPad') lab.lastChild.textContent = ` เติม 0 หน้าเลข (001, 002 … ${ex.start + ex.pages.length - 1}) ให้เรียงถูกทุกโปรแกรม`;
});

$('#exportBody').addEventListener('click', async (e) => {
  if (!ex || ex.running) return;
  const sg = e.target.closest('[data-seg]');
  if (sg) {
    ex[sg.dataset.seg] = sg.dataset.seg === 'dpi' ? +sg.dataset.v : sg.dataset.v;
    exSavePrefs();
    return renderExport();
  }
  const b = e.target.closest('[data-ex]');
  if (!b) return;
  if (b.dataset.ex === 'cancel') { $('#exportSheet').hidden = true; ex = null; return; }
  if (b.dataset.ex === 'folder') { const f = await invoke('pick_folder'); if (f) { ex.folder = f; renderExport(); } return; }
  if (b.dataset.ex === 'nofolder') { ex.folder = null; return renderExport(); }
  if (b.dataset.ex === 'go') runExport();
});

async function runExport() {
  exSavePrefs();
  const used = [...new Set(ex.pages.map((p) => p.file))].sort((a, b) => a - b);
  const remap = new Map(used.map((f, i) => [f, i]));
  ex.running = true;
  ex.done = 0;
  ex.total = ex.pages.length;
  renderExport();
  try {
    const res = await invoke('pdf_export_images', {
      sources: used.map((f) => org.sources[f].path),
      pages: ex.pages.map((p) => ({ file: remap.get(p.file), page: p.page, rotate: p.rotate })),
      opts: { format: ex.format, dpi: ex.dpi, prefix: ex.prefix, start: ex.start, pad: ex.pad, folder: ex.folder },
    });
    $('#exportSheet').hidden = true;
    const n = res.files.length;
    const name = (f) => f.split(/[\\/]/).pop();
    toast(`แยกเป็นรูปเสร็จ ${n} รูป`, `${name(res.files[0])} … ${name(res.files[n - 1])} · โฟลเดอร์ ${name(res.folder)}`, null, [
      { label: 'เปิดโฟลเดอร์', run: () => invoke('open_file', { path: res.folder }).catch((err) => toast('เปิดไม่ได้', String(err))) },
      { label: 'แสดงในโฟลเดอร์', run: () => invoke('reveal', { path: res.files[0] }).catch((err) => toast('เปิดไม่ได้', String(err))) },
    ]);
    doneList.unshift({ name: `${n} รูป`, output: res.files[0], output_name: name(res.files[0]), outputs: res.files });
  } catch (err) {
    ex.running = false;
    renderExport();
    toast('แยกเป็นรูปไม่สำเร็จ', String(err));
    return;
  }
  ex = null;
}

listen('pdf-export', (e) => {
  if (!ex || !ex.running) return;
  [ex.done, ex.total] = e.payload;
  renderExport();
});
$('#exportSheet').addEventListener('click', (e) => {
  if (e.target === $('#exportSheet') && ex && !ex.running) { $('#exportSheet').hidden = true; ex = null; }
});
