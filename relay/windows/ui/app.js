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
    item('convert', 'แปลงไฟล์', icon('wheel'), 0, jobsRunning() ? `<span class="badge">${jobsRunning()}</span>` : '<span class="ct"></span>');
}

function filtered() {
  let list = photos;
  if (KINDS.some((k) => k.v === view) && view !== 'all') list = list.filter((p) => p.kind === view);
  else if (cats.includes(view)) list = list.filter((p) => p.category === view);
  if (query) list = list.filter((p) => p.name.toLowerCase().includes(query));
  return list;
}

function viewTitle() {
  return KINDS.find((k) => k.v === view)?.n ?? (view === 'convert' ? 'แปลงไฟล์' : view);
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
  if (view === 'convert') return renderConvert();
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

function toast(title, text, img) {
  const t = document.createElement('div');
  t.className = 'toast';
  t.innerHTML = `${img ? `<img src="${img}" alt="">` : `<span class="tick">${icon('check')}</span>`}<div><b>${esc(title)}</b>${text ? `<span>${esc(text)}</span>` : ''}</div>`;
  t.onclick = () => t.remove();
  $('#toasts').prepend(t);
  setTimeout(() => t.remove(), 4500);
  return t;
}

// ---------- pairing + status ----------

async function showPairing() {
  const p = await invoke('pairing');
  $('#qr').innerHTML = p.svg;
  $('#pairMeta').innerHTML = `<dt>PC</dt><dd>${esc(p.pc_name)}</dd><dt>ที่อยู่</dt><dd>${esc(p.hosts.join(', ') || '-')}</dd><dt>พอร์ต</dt><dd>${p.port}</dd>`;
  const warn = p.server_error || (!p.has_tailscale ? 'ยังไม่พบ Tailscale บนเครื่องนี้ ตอนนี้ส่งได้เฉพาะ Wi‑Fi เดียวกัน ติดตั้งและล็อกอิน Tailscale แล้วเปิดหน้านี้ใหม่' : '');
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
  $('#pcName').textContent = p.pc_name;
  $('#pairBtn').classList.toggle('err', !!p.server_error || !p.has_tailscale);
  $('#status').textContent = p.server_error ? 'ไม่ได้รับไฟล์: พอร์ตถูกใช้' : p.has_tailscale ? 'พร้อมรับไฟล์จากทุกที่' : 'รับได้เฉพาะ Wi‑Fi เดียวกัน';
}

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
      const t = toast(many ? `แปลงเสร็จ ${j.outputs.length} ไฟล์` : 'แปลงเสร็จแล้ว', `${many ? j.name + ' → ' + extOf(j.output_name) + ' ทีละหน้า' : j.output_name} · คลิกเพื่อดูไฟล์`);
      t.onclick = () => { t.remove(); invoke('reveal', { path: j.output }); };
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
        ? `<div class="chips">${doneList.map((j, i) => `<button class="chip" data-d="${i}" title="แสดงใน Explorer">${badge(j.output_name)}<span>${esc(j.outputs.length > 1 ? `${j.name} (${j.outputs.length} หน้า)` : j.output_name)}</span></button>`).join('')}</div>`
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

async function checkUpdate() {
  try {
    const u = await invoke('check_update');
    if (u && (!pendingUpdate || pendingUpdate.version !== u.version)) {
      pendingUpdate = u;
      renderUpdate('ready');
    }
  } catch {
    // offline or no release yet: try again later, quietly
  }
}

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
  if (!photos.length) showPairing();
  setTimeout(checkUpdate, 4000);
  setInterval(checkUpdate, 6 * 60 * 60 * 1000);
})();
