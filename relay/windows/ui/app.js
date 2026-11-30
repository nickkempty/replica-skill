const { invoke, convertFileSrc } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;

const COLORS = ['#0a6cff', '#e08a00', '#1f9d55', '#c2417a', '#7c5cff'];
const $ = (s) => document.querySelector(s);
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const when = (ms) => new Date(ms).toLocaleString('th-TH', { dateStyle: 'medium', timeStyle: 'short' });
const size = (b) => (b >= 1048576 ? (b / 1048576).toFixed(1) + ' MB' : Math.max(1, Math.round(b / 1024)) + ' KB');

let cats = [];
let photos = [];
let view = 'all';
let unread = 0;
const fresh = new Set();
let current = null;

const color = (c) => COLORS[Math.max(0, cats.indexOf(c)) % COLORS.length];

function renderNav() {
  const count = (c) => photos.filter((p) => p.category === c).length;
  $('#nav').innerHTML =
    `<button class="nav ${view === 'all' ? 'on' : ''}" data-v="all"><span class="sw"></span>ทั้งหมด${
      unread ? `<span class="badge">${unread}</span>` : `<span class="ct">${photos.length}</span>`
    }</button><div class="grp">หมวดหมู่</div>` +
    cats
      .map(
        (c) =>
          `<button class="nav ${view === c ? 'on' : ''}" data-v="${esc(c)}"><span class="sw" style="background:${color(c)}"></span>${esc(c)}<span class="ct">${count(c)}</span></button>`
      )
      .join('') +
    `<div class="grp">เครื่องมือ</div><button class="nav ${view === 'convert' ? 'on' : ''}" data-v="convert"><span class="sw sw-conv"></span>แปลงไฟล์${
      jobsRunning() ? `<span class="badge">${jobsRunning()}</span>` : ''
    }</button>`;
}

function renderGrid() {
  if (view === 'convert') return renderConvert();
  const list = view === 'all' ? photos : photos.filter((p) => p.category === view);
  $('#title').textContent = view === 'all' ? 'ทั้งหมด' : view;
  $('#openFolder').hidden = false;
  $('#sub').textContent = `${list.length} รูป · เก็บไว้ในโฟลเดอร์ Pictures\\Relay`;
  if (!list.length) {
    $('#grid').innerHTML = photos.length
      ? `<div class="empty"><h2>ยังไม่มีรูปในหมวดนี้</h2><p>เลือกหมวด “${esc(view)}” บนโทรศัพท์ก่อนกดส่ง</p></div>`
      : `<div class="empty"><h2>พร้อมรับรูปแล้ว</h2><p>จับคู่โทรศัพท์ครั้งแรก แล้วรูปที่ส่งมาจะแสดงตรงนี้</p><button class="btn pri" data-act="pair">จับคู่โทรศัพท์</button></div>`;
    return;
  }
  $('#grid').innerHTML = list
    .map(
      (p, i) => `<button class="card ${fresh.has(p.path) ? 'new' : ''}" data-i="${i}">
      <span class="img"><img loading="lazy" src="${convertFileSrc(p.path)}" alt=""></span>
      <span class="meta"><b>${esc(p.name)}</b></span>
      <span class="meta"><span>${when(p.received_ms)}</span><span style="color:${color(p.category)}">${esc(p.category)}</span></span>
    </button>`
    )
    .join('');
  $('#grid').dataset.view = view;
  $('#openFolder').hidden = false;
  $('#grid')._list = list;
}

function render() {
  renderNav();
  renderGrid();
}

function toast(title, text, img) {
  const t = document.createElement('div');
  t.className = 'toast';
  t.innerHTML = `${img ? `<img src="${img}" alt="">` : '<span class="tick">✓</span>'}<div><b>${esc(title)}</b>${text ? `<span>${esc(text)}</span>` : ''}</div>`;
  t.onclick = () => t.remove();
  $('#toasts').prepend(t);
  setTimeout(() => t.remove(), 4500);
  return t;
}

function openPreview(p) {
  current = p;
  fresh.delete(p.path);
  $('#pvImg').src = convertFileSrc(p.path);
  $('#pvName').textContent = p.name;
  $('#pvMeta').innerHTML = `<dt>ได้รับ</dt><dd>${when(p.received_ms)}</dd><dt>ขนาด</dt><dd>${size(p.size)}</dd><dt>หมวด</dt><dd>${esc(p.category)}</dd>`;
  $('#pvMove').innerHTML = cats.map((c) => `<option ${c === p.category ? 'selected' : ''}>${esc(c)}</option>`).join('');
  $('#preview').hidden = false;
  $('#pvCopy').focus();
}

function closePreview() {
  $('#preview').hidden = true;
  current = null;
  renderGrid();
}

async function copyCurrent() {
  if (!current) return;
  try {
    await invoke('copy_image', { path: current.path });
    toast('คัดลอกรูปแล้ว', 'วางใน LINE, Word หรือ Excel ได้เลย');
  } catch (e) {
    toast('คัดลอกไม่ได้', String(e));
  }
}

async function showPairing() {
  const p = await invoke('pairing');
  $('#qr').innerHTML = p.svg;
  $('#pairMeta').innerHTML = `<dt>PC</dt><dd>${esc(p.pc_name)}</dd><dt>ที่อยู่</dt><dd>${esc(p.hosts.join(', ') || '-')}</dd><dt>พอร์ต</dt><dd>${p.port}</dd>`;
  const warn = p.server_error || (!p.has_tailscale ? 'ยังไม่พบ Tailscale บนเครื่องนี้ ตอนนี้ส่งได้เฉพาะตอนอยู่ Wi‑Fi เดียวกัน ติดตั้งและล็อกอิน Tailscale แล้วเปิดหน้านี้ใหม่' : '');
  $('#pairWarn').hidden = !warn;
  $('#pairWarn').textContent = warn;
  $('#copyLink').onclick = async () => {
    try {
      await navigator.clipboard.writeText(p.uri);
      toast('คัดลอกลิงก์แล้ว', 'วางในช่อง “ใส่ลิงก์เอง” บนโทรศัพท์');
    } catch {
      toast('คัดลอกไม่ได้', p.uri);
    }
  };
  $('#pair').hidden = false;
}

async function refreshStatus() {
  const p = await invoke('pairing');
  const s = $('#status');
  s.classList.toggle('err', !!p.server_error || !p.has_tailscale);
  s.textContent = p.server_error ? 'ไม่ได้รับรูป: พอร์ตถูกใช้' : p.has_tailscale ? 'พร้อมรับรูปจากทุกที่' : 'รับได้เฉพาะ Wi‑Fi เดียวกัน';
}

$('#nav').addEventListener('click', (e) => {
  const b = e.target.closest('.nav');
  if (!b) return;
  view = b.dataset.v;
  if (view === 'all') unread = 0;
  render();
});
$('#grid').addEventListener('click', (e) => {
  if (e.target.closest('[data-act=pair]')) return showPairing();
  const c = e.target.closest('.card');
  if (c) openPreview($('#grid')._list[+c.dataset.i]);
});
$('#grid').addEventListener('contextmenu', (e) => {
  const c = e.target.closest('.card');
  e.preventDefault();
  if (c) openWheel([$('#grid')._list[+c.dataset.i].path], e.clientX, e.clientY);
});
$('#pairBtn').onclick = showPairing;
$('#pairDone').onclick = () => { $('#pair').hidden = true; refreshStatus(); };
$('#openFolder').onclick = () => invoke('reveal', { path: null });
$('#pvClose').onclick = closePreview;
$('#pvCopy').onclick = copyCurrent;
$('#pvReveal').onclick = () => current && invoke('reveal', { path: current.path });
$('#pvMove').onchange = async (e) => {
  try {
    const moved = await invoke('move_photo', { path: current.path, category: e.target.value });
    photos = photos.map((p) => (p.path === current.path ? moved : p));
    current = moved;
    renderNav();
    toast(`ย้ายไปหมวด “${moved.category}” แล้ว`);
  } catch (err) {
    toast('ย้ายไม่ได้', String(err));
  }
};
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    if (wheel) closeWheel();
    else if (!$('#pair').hidden) $('#pair').hidden = true;
    else if (!$('#preview').hidden) closePreview();
  }
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'c' && current && !window.getSelection().toString()) {
    e.preventDefault();
    copyCurrent();
  }
});

listen('photo-received', (e) => {
  const p = e.payload;
  photos = [p, ...photos.filter((x) => x.path !== p.path)];
  fresh.add(p.path);
  if (view !== 'all' || document.hidden) unread++;
  render();
  const t = toast('ได้รับรูปใหม่จากโทรศัพท์', `${p.name} · ${p.category}`, convertFileSrc(p.path));
  t.onclick = () => { t.remove(); openPreview(p); };
});
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && view === 'all') { unread = 0; renderNav(); }
});

(async () => {
  cats = await invoke('categories');
  photos = await invoke('list_photos');
  render();
  refreshStatus();
  if (!photos.length) showPairing();
})();


// ---------- file conversion: the wheel ----------

const R_IN = 66;
const R_OUT = 172;
let wheel = null; // { paths, targets, source, count, cx, cy, hover, dragging }
const jobs = new Map(); // job id -> last convert event
const doneList = []; // finished conversions this session, newest first

const jobsRunning = () => [...jobs.values()].filter((j) => !j.done).length;
const extOf = (n) => (n.split('.').pop() || '').toUpperCase();
const BADGE = { MP3: '#7c5cff', MP4: '#0a6cff', MOV: '#c2417a', WEBM: '#1f9d55', GIF: '#e08a00', PNG: '#0a6cff', JPG: '#1f9d55', PDF: '#d93025', ICO: '#5a8f29' };
const badge = (n) => `<span class="fmt" style="background:${BADGE[extOf(n)] || '#6e6e76'}">${esc(extOf(n))}</span>`;

function sector(i, n) {
  const a0 = -Math.PI / 2 - Math.PI / n + (i * 2 * Math.PI) / n;
  const a1 = a0 + (2 * Math.PI) / n;
  const p = (r, a) => `${(r * Math.cos(a)).toFixed(2)} ${(r * Math.sin(a)).toFixed(2)}`;
  return `M ${p(R_OUT, a0)} A ${R_OUT} ${R_OUT} 0 0 1 ${p(R_OUT, a1)} L ${p(R_IN, a1)} A ${R_IN} ${R_IN} 0 0 0 ${p(R_IN, a0)} Z`;
}

function renderWheel() {
  const w = wheel;
  const n = w.targets.length;
  const slices = w.targets
    .map((t, i) => {
      const mid = -Math.PI / 2 + (i * 2 * Math.PI) / n;
      const r = (R_IN + R_OUT) / 2 + 4;
      const x = (r * Math.cos(mid)).toFixed(1);
      const y = (r * Math.sin(mid)).toFixed(1);
      return `<g class="slice ${w.hover === i ? 'hot' : ''}" data-i="${i}">
        <path d="${sector(i, n)}"></path>
        <text x="${x}" y="${t.sub ? +y - 4 : +y + 6}" class="lb">${esc(t.label)}</text>
        ${t.sub ? `<text x="${x}" y="${+y + 14}" class="sb">${esc(t.sub)}</text>` : ''}
      </g>`;
    })
    .join('');
  const hov = w.hover >= 0 ? w.targets[w.hover] : null;
  $('#wheel').innerHTML = `<svg viewBox="-180 -180 360 360" width="360" height="360" role="menu" aria-label="แปลงไฟล์เป็น">
    ${slices}
    <circle r="${R_IN - 6}" class="hub"></circle>
    <text y="2" class="c1">${w.count} ${esc(w.source)}</text>
    <text y="24" class="c2">${hov ? '→ ' + esc(hov.label + (hov.sub ? ' ' + hov.sub : '')) : w.dragging ? 'วางบนรูปแบบที่ต้องการ' : 'เลือกรูปแบบ'}</text>
  </svg>`;
  $('#wheel').style.left = w.cx + 'px';
  $('#wheel').style.top = w.cy + 'px';
}

async function openWheel(paths, x, y, dragging = false) {
  const info = await invoke('conversion_targets', { paths });
  if (!info.count) {
    toast('ไฟล์ชนิดนี้ยังแปลงไม่ได้', 'รองรับรูปภาพ วิดีโอ และไฟล์เสียง');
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

/** Which slice is under the pointer (-1 for none). */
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

// Drag a file from Explorer: the wheel opens under the cursor, drop it on a slice.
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
  else renderWheel(); // dropped elsewhere: keep the wheel open to click a format
});

// Progress and results
listen('convert', (e) => {
  const j = e.payload;
  jobs.set(j.job, j);
  if (j.done) {
    jobs.delete(j.job);
    if (j.error) {
      toast(`แปลง ${j.name} ไม่สำเร็จ`, j.error);
    } else {
      doneList.unshift(j);
      const t = toast('แปลงเสร็จแล้ว', `${j.output_name} · คลิกเพื่อดูไฟล์`);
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
  $('#sub').textContent = 'รูปภาพ วิดีโอ และเสียง · ไฟล์ใหม่จะอยู่โฟลเดอร์เดียวกับไฟล์ต้นฉบับ';
  $('#openFolder').hidden = true;
  $('#grid').innerHTML = `<div class="stage">
      <div class="stage-ring"></div>
      <h2>ลากไฟล์มาวางตรงนี้</h2>
      <p>วงล้อจะเปิดขึ้นใต้เมาส์ ปล่อยไฟล์บนรูปแบบที่ต้องการ แล้วระบบจะแปลงให้ทันที<br>หรือคลิกขวาที่รูปใดก็ได้ในคลัง</p>
    </div>
    <div class="done">
      <div class="grp">ไฟล์ที่แปลงแล้ว</div>
      ${doneList.length
        ? `<div class="chips">${doneList.map((j, i) => `<button class="chip" data-d="${i}" title="แสดงใน Explorer">${badge(j.output_name)}<span>${esc(j.output_name)}</span></button>`).join('')}</div>`
        : '<p class="muted">ไฟล์ที่แปลงเสร็จจะแสดงตรงนี้</p>'}
    </div>`;
}

$('#grid').addEventListener('click', (e) => {
  const d = e.target.closest('[data-d]');
  if (d) invoke('reveal', { path: doneList[+d.dataset.d].output });
});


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
    box.innerHTML = `<h3>กำลังติดตั้ง</h3><p>Relay จะปิดแล้วเปิดใหม่เองในไม่กี่วินาที</p><i style="--p:1"></i>`;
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

setTimeout(checkUpdate, 4000);
setInterval(checkUpdate, 6 * 60 * 60 * 1000);
