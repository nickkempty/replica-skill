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
      .join('');
}

function renderGrid() {
  const list = view === 'all' ? photos : photos.filter((p) => p.category === view);
  $('#title').textContent = view === 'all' ? 'ทั้งหมด' : view;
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
    if (!$('#pair').hidden) $('#pair').hidden = true;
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
