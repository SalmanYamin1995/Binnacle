'use strict';
// Item, player and account names come from people, so text is only ever set with textContent.
const $ = id => document.getElementById(id);
let data = null;
let selected = null;
let picked = null;          // inventory slot shown in the readout
let drawn = '';             // what the panels currently show
let timer = null;
let pending = null;         // the request in flight, so a newer refresh can replace it
let claimToken = location.pathname === '/claim' ? location.hash.slice(1) || null : null;
const profileName = location.pathname.startsWith('/player/') ? location.pathname.slice('/player/'.length) : null;
let shared = false;         // whether the map includes what others share
let mode = claimToken ? 'register' : 'login';
const view = { x: 0, z: 0, scale: 3, follow: true };
const noIcon = new Set();

function el(tag, text, cls) {
  const node = document.createElement(tag);
  if (text !== undefined && text !== null) node.textContent = text;
  if (cls) node.className = cls;
  return node;
}

function button(text, onclick, cls) {
  const b = el('button', text, cls);
  b.type = 'button';
  b.onclick = onclick;
  return b;
}

const post = (path, body) => fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body || {}) });
const pretty = s => s.toLowerCase().replace(/_/g, ' ').replace(/^./, c => c.toUpperCase());
const worldName = w => pretty(w.replace(/^world_?/, '') || 'overworld');

function ago(ms) {
  const s = Math.max(0, Math.round((Date.now() - ms) / 1000));
  if (s < 60) return s + 's ago';
  if (s < 3600) return Math.round(s / 60) + 'm ago';
  if (s < 86400) return Math.round(s / 3600) + 'h ago';
  return Math.round(s / 86400) + 'd ago';
}

function avatar(p) {
  const a = el('span', p.name.charAt(0).toUpperCase(), 'avatar');
  a.setAttribute('aria-hidden', 'true');
  return a;
}

/* ---------- The game's bitmap font, for the inventory ---------- */
let font = null;
let fontAsked = false;
const sheets = new Map();

function loadFont() {
  if (fontAsked) return;
  fontAsked = true;
  const img = new Image();
  img.onload = () => {
    const cell = img.width / 16;
    const sheet = el('canvas');
    sheet.width = img.width;
    sheet.height = img.height;
    const ctx = sheet.getContext('2d', { willReadFrequently: true });
    ctx.drawImage(img, 0, 0);
    const widths = [];
    for (let code = 0; code < 127; code++) {
      const pixels = ctx.getImageData(code % 16 * cell, Math.floor(code / 16) * cell, cell, cell).data;
      let last = -1;
      for (let i = 3; i < pixels.length; i += 4) if (pixels[i]) last = Math.max(last, (i >> 2) % cell);
      // Advance in font pixels (cells are 8 of them wide).
      widths[code] = code === 32 ? 4 : (last + 1) * 8 / cell + 1;
    }
    font = { sheet, cell, widths };
    drawn = '';
    if (data) render();
  };
  img.src = '/icons/_font.png';
}

function sheetIn(color) {
  if (!sheets.has(color)) {
    const c = el('canvas');
    c.width = font.sheet.width;
    c.height = font.sheet.height;
    const ctx = c.getContext('2d');
    ctx.drawImage(font.sheet, 0, 0);
    ctx.globalCompositeOperation = 'source-in';
    ctx.fillStyle = color;
    ctx.fillRect(0, 0, c.width, c.height);
    sheets.set(color, c);
  }
  return sheets.get(color);
}

// Text in Minecraft's font, with its drop shadow. Falls back to ordinary text.
function mc(text, color = '#ffffff', scale = 2) {
  text = String(text);
  if (!font || !/^[ -~]*$/.test(text)) {
    const span = el('span', text, 'mc');
    span.style.color = color;
    return span;
  }
  const { cell, widths } = font;
  const canvas = el('canvas', null, 'mc');
  canvas.width = ([...text].reduce((w, ch) => w + widths[ch.charCodeAt(0)], 0) + 1) * scale;
  canvas.height = 9 * scale;
  canvas.setAttribute('role', 'img');
  canvas.setAttribute('aria-label', text);
  const ctx = canvas.getContext('2d');
  ctx.imageSmoothingEnabled = false;
  for (const [sheet, offset] of [[sheetIn('rgba(0,0,0,.75)'), 1], [sheetIn(color), 0]]) {
    let x = offset;
    for (const ch of text) {
      const code = ch.charCodeAt(0);
      ctx.drawImage(sheet, code % 16 * cell, Math.floor(code / 16) * cell, cell, cell,
        x * scale, offset * scale, 8 * scale, 8 * scale);
      x += widths[code];
    }
  }
  return canvas;
}

/* ---------- Item icons: the game's textures if extracted, otherwise drawn glyphs ---------- */
const SHAPES = {
  sword: 'M19 2h3v3L11 16l-3-3zM6 12l6 6-2 2-2-2-3 3-2-2 3-3-2-2z',
  tool: 'M3 7C8 2 16 2 21 7l-2 2c-2-2-4-3-6-3v16h-2V6C9 6 7 7 5 9z',
  armor: 'M3 5l5-2 1 2h6l1-2 5 2-1 6h-2v10H6V11H4z',
  shield: 'M4 3h16v9c0 5-4 8-8 10-4-2-8-5-8-10z',
  block: 'M12 2l9 5v10l-9 5-9-5V7z',
  other: 'M8 3h8l-2 5c5 3 7 13-2 13S5 11 10 8z',
};

function glyph(type) {
  const shape = /sword|trident|mace|spear/.test(type) ? 'sword'
    : /pickaxe|_axe$|shovel|_hoe$/.test(type) ? 'tool'
    : /helmet|chestplate|leggings|boots|elytra/.test(type) ? 'armor'
    : /shield/.test(type) ? 'shield'
    : /chest|shulker|bed$|banner|head$|skull/.test(type) ? 'block' : 'other';
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  const path = document.createElementNS(ns, 'path');
  path.setAttribute('d', SHAPES[shape]);
  path.setAttribute('fill', /shulker|ender/.test(type) ? '#b492ea' : '#c9a46a');
  svg.append(path);
  return svg;
}

function icon(type) {
  if (noIcon.has(type)) return glyph(type);
  const img = el('img');
  img.alt = '';
  img.onerror = () => { noIcon.add(type); img.replaceWith(glyph(type)); };
  img.src = '/icons/' + encodeURIComponent(type) + '.png';
  return img;
}

/* ---------- Inspector ---------- */
function showPicked(item) {
  const out = $('readout');
  if (!out) return;
  if (!item) return out.replaceChildren(mc('Point at an item to read it.', '#a1a1aa'));
  const name = item.name || pretty(item.type);
  const lines = [mc(name + (item.count > 1 ? ' x' + item.count : ''), item.enchants.length ? '#55ffff' : '#ffffff')];
  for (const e of item.enchants) lines.push(mc(pretty(e), '#aaaaaa'));
  if (item.maxDamage > 0) lines.push(mc('Durability: ' + (item.maxDamage - item.damage) + ' / ' + item.maxDamage, '#aaaaaa'));
  out.replaceChildren(...lines);
}

function slot(item, key) {
  if (!item) return el('div', null, 'slot');
  const cell = button(null, null, 'slot full');
  cell.dataset.key = key;
  cell.setAttribute('aria-label', (item.name || pretty(item.type)) + ', ' + item.count);
  cell.append(icon(item.type));
  if (item.count > 1) cell.append(mc(item.count));
  if (item.maxDamage > 0 && item.damage > 0) {
    const left = 1 - item.damage / item.maxDamage;
    const bar = el('span', null, 'wear');
    const fill = el('i');
    fill.style.width = left * 100 + '%';
    fill.style.background = 'hsl(' + left * 120 + ' 80% 55%)';
    bar.append(fill);
    cell.append(bar);
  }
  if (item.enchants.length) cell.classList.add('enchanted');
  cell.onmouseenter = cell.onfocus = cell.onclick = () => { picked = key; showPicked(item); };
  if (picked === key) queueMicrotask(() => showPicked(item));
  return cell;
}

function grid(box, items, slots) {
  const bySlot = new Map(items.map(i => [i.slot, i]));
  return slots.map(n => slot(bySlot.get(n), box + n));
}

const range = (from, to) => Array.from({ length: to - from }, (_, i) => from + i);

function row(children, cls) {
  const g = el('div', null, 'grid ' + (cls || ''));
  g.append(...children);
  return g;
}

function heading(text, items) {
  const h = el('h3');
  h.append(text);
  if (items && !items.length) h.append(el('span', '  Empty', 'empty'));
  return h;
}

function gauge(label, text, fraction, tone) {
  const box = el('div', null, 'gauge');
  const bar = el('i');
  bar.style.setProperty('--fill', Math.max(0, Math.min(1, fraction)) * 100 + '%');
  bar.style.setProperty('--tone', 'var(' + tone + ')');
  box.append(el('span', label), el('b', text), bar);
  return box;
}

/* ---------- Statistics ---------- */
// Which heading each stat from the plugin goes under. A stat not listed here lands in Other.
const STAT_GROUPS = {
  General: ['play-time', 'first-joined', 'time-since-death', 'time-since-rest', 'jumps'],
  Combat: ['deaths', 'player-kills', 'mob-kills', 'damage-dealt', 'damage-taken', 'damage-blocked', 'damage-absorbed',
    'damage-resisted', 'targets-hit', 'raids-triggered', 'raids-won'],
  Travel: ['walk-distance', 'sprint-distance', 'crouch-distance', 'swim-distance', 'walk-on-water-distance',
    'walk-under-water-distance', 'climb-distance', 'fall-distance', 'fly-distance', 'elytra-distance', 'boat-distance',
    'minecart-distance', 'horse-distance', 'pig-distance', 'strider-distance', 'happy-ghast-distance', 'nautilus-distance'],
  'Blocks and items': ['blocks-mined', 'blocks-placed', 'items-used', 'items-crafted', 'items-broken', 'items-picked-up',
    'items-dropped', 'items-enchanted', 'fish-caught', 'animals-bred', 'cake-slices-eaten', 'flowers-potted',
    'cauldrons-filled', 'cauldrons-used', 'armor-cleaned', 'banners-cleaned', 'shulker-boxes-cleaned'],
  Interactions: ['villagers-talked-to', 'villager-trades', 'chests-opened', 'trapped-chests-triggered',
    'ender-chests-opened', 'shulker-boxes-opened', 'barrels-opened', 'crafting-table-uses', 'furnace-uses',
    'blast-furnace-uses', 'smoker-uses', 'campfire-uses', 'anvil-uses', 'grindstone-uses', 'smithing-table-uses',
    'stonecutter-uses', 'loom-uses', 'cartography-table-uses', 'brewing-stand-uses', 'beacon-uses', 'lectern-uses',
    'bells-rung', 'note-blocks-played', 'note-blocks-tuned', 'music-discs-played', 'dispensers-inspected',
    'droppers-inspected', 'hoppers-inspected'],
};
const openGroups = new Set(['General', 'Combat']); // remembered, because the panel is rebuilt while open
const statName = key => pretty(key.replace(/-/g, ' '));

function statValue(key, value) {
  if (key === 'first-joined') return value ? new Date(value).toLocaleDateString() : 'Unknown';
  if (/(^|-)time($|-)/.test(key)) { // the game counts ticks, 20 to a second
    const minutes = Math.floor(value / 1200), hours = Math.floor(minutes / 60);
    return hours ? hours.toLocaleString() + 'h ' + minutes % 60 + 'm' : minutes + 'm';
  }
  if (key === 'distance' || key.endsWith('-distance')) // centimetres
    return value < 100000 ? Math.round(value / 100).toLocaleString() + ' m' : (value / 100000).toFixed(1) + ' km';
  if (key.startsWith('damage-')) return (value / 20).toLocaleString(undefined, { maximumFractionDigits: 1 }) + ' hearts'; // tenths of a health point
  return value.toLocaleString();
}

function statGroups(stats) {
  const left = new Set(Object.keys(stats));
  const groups = Object.entries(STAT_GROUPS).map(([name, keys]) => [name, keys.filter(k => left.delete(k))]);
  groups.push(['Other', [...left]]);
  return groups.filter(([, keys]) => keys.length);
}

// The values are filled in afterwards, so a counter ticking up does not replace the group.
function statGroup(name, keys) {
  const box = el('details');
  box.open = openGroups.has(name);
  box.ontoggle = () => box.open ? openGroups.add(name) : openGroups.delete(name);
  const summary = el('summary', name);
  summary.dataset.key = 'stats' + name;
  const list = el('dl');
  for (const key of keys) {
    const d = el('div');
    const value = el('dd');
    value.dataset.stat = key;
    d.append(el('dt', statName(key)), value);
    list.append(d);
  }
  box.append(summary, list);
  return box;
}

// Each part is [key, build]. Only parts whose key changed are rebuilt, so that updates arriving
// many times a second do not swap out what is being clicked.
function patch(parent, parts) {
  parts.forEach(([key, build], i) => {
    const old = parent.children[i];
    if (old?.dataset.part === key) return;
    const node = build();
    node.dataset.part = key;
    if (old) old.replaceWith(node);
    else parent.append(node);
  });
  while (parent.children.length > parts.length) parent.lastElementChild.remove();
}

function renderDetail(p) {
  const panel = $('detail');
  if (!p) return panel.replaceChildren(el('p', 'No player data yet. Join the server once to appear here.'));
  const part = (name, shown, build) => [JSON.stringify([name, p.uuid, !!font, shown]), build];
  const status = p.online ? 'Online, ' + p.ping + ' ms' : 'Offline, last seen ' + ago(p.lastSeen);
  const effects = p.effects.map(e => pretty(e.type) + ' ' + e.level + (e.seconds < 0 ? '' : ' (' + e.seconds + 's)')).join(', ') || 'None';
  const facts = [['Position (x, y, z)', [p.x, p.y, p.z].map(Math.floor).join(', ')], ['Biome', pretty(p.biome)],
    ['Game mode', pretty(p.gameMode)], ['Effects', effects]];
  const inventory = (name, items, build) => part(name, items, build);
  const title = (text, items) => part(text, items && !items.length, () => heading(text, items));

  patch(panel, [
    part('who', [p.name, status], () => {
      const who = el('div', null, 'who');
      const name = el('div');
      name.append(el('h2', p.name), el('p', status, p.online ? 'on' : ''));
      who.append(avatar(p), name);
      return who;
    }),
    part('gauges', [p.health, p.maxHealth, p.food, p.level, p.xpProgress], () => {
      const gauges = el('div', null, 'gauges');
      gauges.append(
        gauge('Health', Math.ceil(p.health) + ' / ' + Math.round(p.maxHealth), p.health / p.maxHealth, '--health'),
        gauge('Hunger', p.food + ' / 20', p.food / 20, '--hunger'),
        gauge('Level ' + p.level, Math.round(p.xpProgress * 100) + '%', p.xpProgress, '--xp'));
      return gauges;
    }),
    part('facts', facts, () => {
      const list = el('dl');
      for (const [k, v] of facts) { const d = el('div'); d.append(el('dt', k), el('dd', v)); list.append(d); }
      return list;
    }),
    title('Armor and off hand'),
    inventory('gear', [p.armor, p.offhand],
      () => row([...grid('armor', p.armor, [3, 2, 1, 0]), el('span'), ...grid('off', p.offhand ? [p.offhand] : [], [0])], 'gear')),
    title('Inventory', p.inventory),
    inventory('main', p.inventory.filter(i => i.slot >= 9), () => row(grid('inv', p.inventory, range(9, 36)))),
    title('Hotbar'),
    inventory('hotbar', p.inventory.filter(i => i.slot < 9), () => row(grid('inv', p.inventory, range(0, 9)))),
    title('Ender chest', p.enderChest),
    inventory('ender', p.enderChest, () => row(grid('ender', p.enderChest, range(0, 27)))),
    // Absent for a player last seen by a plugin without stats, or with every stat switched off.
    ...(Object.keys(p.stats || {}).length ? [title('Statistics'),
      ...statGroups(p.stats).map(([name, keys]) => part('stats' + name, keys, () => statGroup(name, keys)))] : []),
    part('readout', null, () => { const readout = el('div'); readout.id = 'readout'; return readout; }),
  ]);
  for (const value of panel.querySelectorAll('dd[data-stat]')) {
    const text = statValue(value.dataset.stat, p.stats[value.dataset.stat]);
    if (value.textContent !== text) value.textContent = text;
  }
  if (!picked || !panel.querySelector('[data-key="' + picked + '"]')) showPicked(null);
}

function renderList() {
  const players = [...data.players].sort((a, b) => b.online - a.online || a.name.localeCompare(b.name));
  patch($('list'), players.map(p => {
    const where = p.online ? worldName(p.world) : 'Seen ' + ago(p.lastSeen);
    const you = p.uuid === data.me;
    return [JSON.stringify([p.uuid, p.name, p.online, where, you, p.uuid === selected]), () => {
      const b = button(null, () => select(p), 'person' + (p.online ? '' : ' offline'));
      const text = el('span');
      text.append(el('strong', p.name + (you ? ' (you)' : '')), el('small', where));
      b.append(avatar(p), text);
      b.dataset.key = 'who' + p.uuid;
      b.setAttribute('aria-pressed', p.uuid === selected);
      return b;
    }];
  }));
}

/* ---------- Terrain map ---------- */
const tiles = new Map();
const canvas = $('map');
let markers = [];
let pointer = null;
let drag = null;

function tile(world, rx, rz) {
  const url = '/map/' + world.replace(/[^A-Za-z0-9_-]/g, '_') + '/' + rx + '/' + rz + '.png' + (shared ? '?shared=1&' : '?');
  const version = Math.floor(Date.now() / 4000);
  let t = tiles.get(url);
  if (!t) tiles.set(url, t = { image: null, version: 0 });
  if (t.version !== version) {
    t.version = version;
    const next = new Image();
    next.onload = () => { t.image = next; drawMap(); };
    next.onerror = () => { t.image = null; drawMap(); }; // no longer visible to this viewer
    next.src = url + 'v=' + version;
  }
  return t.image;
}

// The map centre sits in the space the floating panels leave free.
function centre() {
  const w = canvas.clientWidth, h = canvas.clientHeight;
  return w > 1000 ? [(272 + w - 412) / 2, h / 2] : [w / 2, h / 2];
}

const layer = el('canvas');
const mask = el('canvas');

// Tiles go onto their own layer, which is then masked by a blurred copy of itself so that
// the edge of the mapped land fades out instead of ending in a straight line.
function drawTerrain(ctx, world, sx, sz, left, top, w, h, dpr) {
  const blur = Math.min(40, 10 * view.scale);
  const pad = Math.ceil(blur * 3); // keeps the fade away from the edges of the window
  for (const c of [layer, mask]) {
    const width = Math.round((w + pad * 2) * dpr), height = Math.round((h + pad * 2) * dpr);
    if (c.width !== width || c.height !== height) Object.assign(c, { width, height });
  }
  const paint = layer.getContext('2d');
  paint.setTransform(1, 0, 0, 1, 0, 0);
  paint.clearRect(0, 0, layer.width, layer.height);
  paint.setTransform(dpr, 0, 0, dpr, pad * dpr, pad * dpr);
  paint.imageSmoothingEnabled = false;
  const size = Math.ceil(512 * view.scale);
  for (let rx = Math.floor((left - pad / view.scale) / 512); world && sx(rx * 512) < w + pad; rx++) {
    for (let rz = Math.floor((top - pad / view.scale) / 512); sz(rz * 512) < h + pad; rz++) {
      const image = tile(world, rx, rz);
      if (image) paint.drawImage(image, Math.floor(sx(rx * 512)), Math.floor(sz(rz * 512)), size, size);
    }
  }
  const soft = mask.getContext('2d');
  soft.clearRect(0, 0, mask.width, mask.height);
  soft.filter = 'blur(' + blur * dpr + 'px)';
  soft.drawImage(layer, 0, 0);
  soft.filter = 'none';
  paint.setTransform(1, 0, 0, 1, 0, 0);
  paint.globalCompositeOperation = 'destination-in';
  paint.drawImage(mask, 0, 0);
  paint.drawImage(mask, 0, 0); // twice, so the very edge is nearly clear
  paint.globalCompositeOperation = 'source-over';
  ctx.filter = 'saturate(.8) brightness(.82)';
  ctx.drawImage(layer, -pad, -pad, layer.width / dpr, layer.height / dpr);
  ctx.filter = 'none';
}

function drawMap() {
  const w = canvas.clientWidth, h = canvas.clientHeight, dpr = window.devicePixelRatio || 1;
  if (!w || !h) return;
  if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
  }
  const ctx = canvas.getContext('2d');
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, w, h);
  if (!data) return;
  const world = $('world').value;
  const [ox, oy] = centre();
  const sx = x => ox + (x - view.x) * view.scale, sz = z => oy + (z - view.z) * view.scale;
  const left = view.x - ox / view.scale, top = view.z - oy / view.scale;

  drawTerrain(ctx, world, sx, sz, left, top, w, h, dpr);

  // Grid on round coordinates, at least 120px apart.
  let step = 16;
  while (step * view.scale < 120) step *= 2;
  ctx.lineWidth = 1;
  ctx.font = '11px system-ui';
  ctx.fillStyle = 'rgba(255,255,255,.5)';
  for (let x = Math.ceil(left / step) * step; sx(x) < w; x += step) {
    ctx.strokeStyle = x === 0 ? 'rgba(255,255,255,.22)' : 'rgba(255,255,255,.06)';
    ctx.beginPath(); ctx.moveTo(sx(x), 0); ctx.lineTo(sx(x), h); ctx.stroke();
    ctx.fillText(x, sx(x) + 4, 11);
  }
  for (let z = Math.ceil(top / step) * step; sz(z) < h; z += step) {
    ctx.strokeStyle = z === 0 ? 'rgba(255,255,255,.22)' : 'rgba(255,255,255,.06)';
    ctx.beginPath(); ctx.moveTo(0, sz(z)); ctx.lineTo(w, sz(z)); ctx.stroke();
    ctx.fillText(z, 4, sz(z) - 4);
  }

  markers = [];
  const here = data.players.filter(p => p.world === world).sort((a, b) => (a.uuid === selected) - (b.uuid === selected));
  for (const p of here) {
    const x = sx(p.x), y = sz(p.z);
    markers.push({ x, y, p });
    ctx.globalAlpha = p.online ? 1 : .5;
    if (p.uuid === selected) { // soft halo
      ctx.fillStyle = 'rgba(255,255,255,.22)';
      ctx.beginPath(); ctx.arc(x, y, 18, 0, Math.PI * 2); ctx.fill();
    }
    ctx.fillStyle = p.online ? '#4ade80' : '#a1a1aa';
    ctx.strokeStyle = '#fff';
    ctx.lineWidth = 2.5;
    ctx.beginPath(); ctx.arc(x, y, 6.5, 0, Math.PI * 2); ctx.fill(); ctx.stroke();
    ctx.font = '600 12px system-ui';
    const width = ctx.measureText(p.name).width + 16;
    ctx.fillStyle = 'rgba(9,9,11,.88)';
    ctx.beginPath(); ctx.roundRect(x - width / 2, y + 14, width, 20, 10); ctx.fill();
    ctx.fillStyle = '#fafafa';
    ctx.textAlign = 'center';
    ctx.fillText(p.name, x, y + 28);
    ctx.textAlign = 'left';
    ctx.globalAlpha = 1;
  }
  const at = pointer ? [left + pointer[0] / view.scale, top + pointer[1] / view.scale] : [view.x, view.z];
  $('coords').textContent = 'x ' + Math.floor(at[0]) + ', z ' + Math.floor(at[1]);
}

function zoom(factor, px, py) {
  const [ox, oy] = centre();
  const scale = Math.max(.25, Math.min(16, view.scale * factor));
  if (px !== undefined && !view.follow) { // keep the block under the pointer in place
    view.x += (px - ox) / view.scale - (px - ox) / scale;
    view.z += (py - oy) / view.scale - (py - oy) / scale;
  }
  view.scale = scale;
  drawMap();
}

canvas.addEventListener('wheel', e => { e.preventDefault(); zoom(e.deltaY < 0 ? 1.25 : .8, e.offsetX, e.offsetY); }, { passive: false });
canvas.addEventListener('pointerdown', e => {
  drag = { x: e.clientX, y: e.clientY, moved: false };
  canvas.setPointerCapture(e.pointerId);
});
canvas.addEventListener('pointermove', e => {
  pointer = [e.offsetX, e.offsetY];
  if (drag) {
    const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
    if (drag.moved || Math.hypot(dx, dy) > 4) {
      view.follow = false;
      view.x -= dx / view.scale;
      view.z -= dy / view.scale;
      drag = { x: e.clientX, y: e.clientY, moved: true };
      canvas.classList.add('dragging');
    }
  }
  drawMap();
});
canvas.addEventListener('pointerup', e => {
  if (drag && !drag.moved) {
    const hit = markers.find(m => Math.hypot(m.x - e.offsetX, m.y - e.offsetY) < 18);
    if (hit) select(hit.p);
  }
  drag = null;
  canvas.classList.remove('dragging');
});
canvas.addEventListener('pointerleave', () => { pointer = null; drawMap(); });
$('in').onclick = () => zoom(1.5);
$('out').onclick = () => zoom(1 / 1.5);
$('recentre').onclick = () => { view.follow = true; render(); };
$('world').onchange = () => { view.follow = false; drawMap(); };
window.addEventListener('resize', drawMap);
$('shared').onclick = () => {
  shared = !shared;
  $('shared').setAttribute('aria-pressed', shared);
  drawMap();
};

/* ---------- Putting it together ---------- */
function select(p) {
  selected = p.uuid;
  picked = null;
  view.follow = true;
  $('detail').scrollTop = 0;
  render();
}

function render() {
  if (!data.players.some(p => p.uuid === selected)) {
    selected = data.players.some(p => p.uuid === data.me) ? data.me : data.players[0]?.uuid;
    view.follow = true;
  }
  const picker = $('world');
  const worlds = [...new Set(data.players.map(p => p.world))].sort();
  if (worlds.join() !== [...picker.options].map(o => o.value).join()) {
    const current = picker.value;
    picker.replaceChildren(...worlds.map(w => new Option(worldName(w), w)));
    picker.value = worlds.includes(current) ? current : worlds[0];
  }
  const p = data.players.find(q => q.uuid === selected);
  if (p && view.follow) {
    picker.value = p.world;
    view.x = p.x;
    view.z = p.z;
  }
  // Only rebuild the panels when something visible changed, so hover and focus survive.
  const snapshot = JSON.stringify([selected, data.players.map(q => ({ ...q, lastSeen: q.online ? 0 : ago(q.lastSeen) }))]);
  if (snapshot !== drawn) {
    drawn = snapshot;
    const focused = document.activeElement?.dataset?.key;
    const scroll = $('detail').scrollTop;
    renderList();
    renderDetail(p);
    $('detail').scrollTop = scroll;
    if (focused) document.querySelector('[data-key="' + CSS.escape(focused) + '"]')?.focus({ preventScroll: true });
  }
  drawMap();
}

/* ---------- Sign in, sign up and claiming ---------- */
function card(title, ...content) {
  const box = el('div', null, 'glass card');
  box.append(el('h2', title), ...content);
  $('app').hidden = true;
  $('gate').hidden = false;
  $('gate').replaceChildren(box);
}

function dropClaim() {
  claimToken = null;
  history.replaceState(null, '', '/');
}

async function claimInfo() {
  const response = await post('/api/claim/info', { token: claimToken });
  if (response.ok) return response.json();
  return { problem: await response.text() };
}

// Reached from a claim link, which proves the visitor controls the player.
function resetCard(info) {
  const form = el('form');
  const wrap = el('label', 'New password (8 characters or more)');
  const input = el('input');
  Object.assign(input, { type: 'password', name: 'password', required: true, autocomplete: 'new-password' });
  wrap.append(input);
  const error = el('p', '', 'error');
  error.setAttribute('role', 'alert');
  form.append(wrap, el('button', 'Set password', 'primary'), error);
  form.onsubmit = async event => {
    event.preventDefault();
    const response = await post('/api/claim/reset', { token: claimToken, password: input.value });
    if (!response.ok) { error.textContent = await response.text(); return; }
    dropClaim();
    refresh();
  };
  card('New password', el('p', 'For the account "' + info.account + '", linked to ' + info.name + '.'), form,
    button('Back', () => refresh(), 'link'));
}

async function authCard() {
  let claimName = null;
  let claim = null;
  let problem = '';
  if (claimToken) {
    const info = await claimInfo();
    if (info.name) { claim = info; claimName = info.name; }
    else { problem = info.problem; dropClaim(); }
  }
  const draw = () => {
    const form = el('form');
    const tabs = el('div', null, 'tabs');
    for (const [value, label] of [['login', 'Sign in'], ['register', 'Create account']]) {
      const b = button(label, () => { mode = value; draw(); });
      b.setAttribute('aria-pressed', mode === value);
      tabs.append(b);
    }
    const field = (label, type, name, complete) => {
      const wrap = el('label', label);
      const input = el('input');
      Object.assign(input, { type, name, required: true, autocomplete: complete });
      wrap.append(input);
      return wrap;
    };
    const submit = el('button', mode === 'login' ? 'Sign in' : 'Create account', 'primary');
    const error = el('p', problem, 'error');
    error.setAttribute('role', 'alert');
    form.append(field('Username', 'text', 'username', 'username'),
      field(mode === 'login' ? 'Password' : 'Password (8 characters or more)', 'password', 'password',
        mode === 'login' ? 'current-password' : 'new-password'),
      submit, error);
    form.onsubmit = async event => {
      event.preventDefault();
      submit.disabled = true;
      try {
        const response = await post('/api/' + mode, { username: form.elements.username.value, password: form.elements.password.value });
        if (response.ok) return refresh();
        error.textContent = await response.text();
      } catch {
        error.textContent = 'The dashboard is unreachable. Try again.';
      }
      submit.disabled = false;
    };
    card(claimName ? 'Claim ' + claimName : 'Come aboard',
      el('p', claimName ? 'Sign in or create an account to link this Minecraft player to it.' : 'Your inventory, position and map, live from the server.'),
      tabs, form,
      ...(claim?.account ? [button('Forgot your password?', () => resetCard(claim), 'link')] : []),
      el('p', 'Players on this server appear on its leaderboards. Ops can see your position, inventory and ender chest. You can change what others see under Privacy.', 'note'));
  };
  draw();
}

async function claimCard(user) {
  const info = await claimInfo();
  if (!info.name) {
    dropClaim();
    return card('Link expired', el('p', info.problem), button('Continue', refresh, 'primary'));
  }
  const error = el('p', '', 'error');
  const confirm = button('Link to my account', async () => {
    confirm.disabled = true;
    const response = await post('/api/claim', { token: claimToken });
    if (!response.ok) { error.textContent = await response.text(); confirm.disabled = false; return; }
    dropClaim();
    refresh();
  }, 'primary');
  card('Claim ' + info.name, el('p', 'This links the Minecraft player ' + info.name + ' to the account "' + user + '".'),
    confirm, button('Use a different account', signOut, 'link'),
    ...(info.account && info.account !== user ? [button('Reset the password of "' + info.account + '" instead', () => resetCard(info), 'link')] : []),
    error);
}

async function signOut() {
  await post('/api/logout');
  $('dialog').close();
  data = null;
  drawn = '';
  selected = null;
  shared = false;
  $('shared').setAttribute('aria-pressed', false);
  tiles.clear();
  drawMap();
  refresh();
}
$('signout').onclick = signOut;

async function refresh() {
  clearTimeout(timer);
  pending?.abort();
  const mine = pending = new AbortController();
  let delay = 2000;
  try {
    // Once the panels are up, the server holds the request until there is something new.
    const response = await fetch('/api/players' + (data ? '?after=' + data.version : ''), { signal: mine.signal });
    if (response.status === 401) {
      data = null;
      $('dialog').close();
      $('status').textContent = 'Signed out';
      return await authCard(); // no polling while someone is typing
    }
    if (!response.ok) throw new Error(response.status);
    const next = await response.json();
    loadFont();
    if (claimToken) {
      $('status').textContent = 'Claim your player';
      return await claimCard(next.user);
    }
    if (!next.me) {
      $('status').textContent = 'No player linked';
      const how = el('p', 'Join the server and run ');
      how.append(el('code', '/claim-dashboard'), ', then open the link it gives you.');
      card('One more step', how, button('Sign out', signOut, 'link'));
    } else {
      data = next;
      $('gate').hidden = true;
      $('app').hidden = false;
      $('username').textContent = data.user;
      $('shared').hidden = data.admin; // ops already see everything
      if (data.admin) shared = false;
      const online = data.players.filter(p => p.online).length;
      $('status').textContent = data.stale ? 'Game server is not reporting'
        : data.admin ? online + (online === 1 ? ' player online' : ' players online') : 'Your player';
      render();
      delay = 0;
    }
  } catch (error) {
    if (mine.signal.aborted) return;
    console.error(error);
    $('status').textContent = 'Dashboard unreachable, retrying';
  }
  timer = setTimeout(refresh, delay);
}

/* ---------- Leaderboards, privacy and public profiles ---------- */
const BOARD_NAMES = { distance: 'Distance travelled' };

function openDialog(title, ...content) {
  $('dialog-title').textContent = title;
  $('dialog-body').replaceChildren(...content);
  if (!$('dialog').open) $('dialog').showModal();
}
$('close').onclick = () => $('dialog').close();

async function showBoards() {
  openDialog('Leaderboards', el('p', 'Loading…'));
  try {
    const response = await fetch('/api/leaderboards');
    if (!response.ok) throw new Error(response.status);
    const { boards } = await response.json();
    const sections = boards.map(board => {
      const list = el('ol');
      for (const entry of board.entries) {
        const item = el('li', null, entry.uuid === data?.me ? 'me' : '');
        item.append(el('span', entry.name), el('b', statValue(board.key, entry.value)));
        list.append(item);
      }
      const section = el('section');
      section.append(el('h3', BOARD_NAMES[board.key] || statName(board.key)), list);
      return section;
    });
    openDialog('Leaderboards', ...(sections.length ? sections : [el('p', 'Nothing to rank yet.')]));
  } catch {
    openDialog('Leaderboards', el('p', 'Could not load the leaderboards. Try again.'));
  }
}

async function showPrivacy() {
  openDialog('Privacy', el('p', 'Loading…'));
  const response = await fetch('/api/settings').catch(() => null);
  if (!response?.ok) return openDialog('Privacy', el('p', 'Could not load your settings. Try again.'));
  const chosen = await response.json();
  const name = data.players.find(p => p.uuid === data.me)?.name;
  const box = (label, help, checked) => {
    const input = el('input');
    input.type = 'checkbox';
    input.checked = checked;
    const text = el('span');
    text.append(el('strong', label), el('small', help));
    const wrap = el('label', null, 'choice');
    wrap.append(input, text);
    return [wrap, input];
  };
  const [ranked, rankedInput] = box('Show me on leaderboards', 'Your name and stat totals, to other players.',
    !chosen.hideFromLeaderboards);
  const [map, mapInput] = box('Share my explored map',
    'Adds every area you have been near to the shared map, including anything built there.', chosen.shareMap);
  const [profile, profileInput] = box('Public profile',
    'Anyone with the address sees your name and stats. No position or inventory.', chosen.publicProfile);
  const link = el('p');
  const showLink = isPublic => {
    link.replaceChildren();
    if (!isPublic || !name) return;
    const a = el('a', location.origin + '/player/' + name);
    a.href = '/player/' + encodeURIComponent(name);
    link.append(a);
  };
  showLink(chosen.publicProfile);
  const status = el('p', '', 'saved');
  status.setAttribute('role', 'status');
  const save = button('Save', async () => {
    const result = await post('/api/settings', {
      hideFromLeaderboards: !rankedInput.checked, shareMap: mapInput.checked, publicProfile: profileInput.checked,
    }).catch(() => null);
    status.textContent = result?.ok ? 'Saved' : 'Could not save. Try again.';
    if (result?.ok) showLink(profileInput.checked);
  }, 'primary');
  openDialog('Privacy', ranked, map, profile, link, save, status);
}
$('boards').onclick = showBoards;
$('privacy').onclick = showPrivacy;

async function showProfile() {
  const home = () => location.assign('/');
  try {
    const response = await fetch('/api/profile/' + profileName);
    if (response.status === 404) {
      $('status').textContent = 'No profile';
      return card('No profile here', el('p', 'This player has no public profile.'), button('Open the dashboard', home, 'primary'));
    }
    if (!response.ok) throw new Error(response.status);
    const p = await response.json();
    $('status').textContent = 'Player profile';
    const groups = statGroups(p.stats).map(([group, keys]) => statGroup(group, keys));
    card(p.name, ...groups, button('Open the dashboard', home, 'primary'));
    for (const value of $('gate').querySelectorAll('dd[data-stat]')) {
      value.textContent = statValue(value.dataset.stat, p.stats[value.dataset.stat]);
    }
  } catch {
    $('status').textContent = 'Dashboard unreachable';
    card('Profile', el('p', 'Could not load this profile. Try again.'), button('Retry', showProfile, 'primary'));
  }
}

if (profileName) showProfile();
else refresh();
