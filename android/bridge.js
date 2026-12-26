// Verbindet die Weboberfläche mit dem Bluetooth der Android-App. Sieht für die Seite aus wie Web Bluetooth.
(() => {
  const N = window.Native; if (!N) return;
  window.NATIV = true;
  let n = 0; const wait = {}, devs = {};
  window.__n = (i, ok, v) => { const p = wait[i]; delete wait[i]; if (!p) return; if (ok) p[0](v); else { const e = new Error(v.m); e.name = v.n; p[1](e); } };
  const call = (m, ...a) => new Promise((r, j) => { wait[++n] = [r, j]; N.call(n, m, JSON.stringify(a)); });
  const bytes = h => new Uint8Array((h.match(/../g) || []).map(x => parseInt(x, 16)));
  const hex = a => [...a].map(x => x.toString(16).padStart(2, '0')).join('');
  const device = (id, name) => {
    if (devs[id]) return devs[id];
    const off = []; let chars = {};
    const d = { id, name, addEventListener: (_, f) => off.push(f), _ev(t, k, v) {
      if (t === 'off') { chars = {}; off.forEach(f => f()); }
      else if (t === 'val' && chars[k]) { const value = new DataView(bytes(v).buffer); chars[k]._l.forEach(f => f({ target: { value } })); } } };
    d.gatt = {
      async connect() {
        const list = await call('connect', id); chars = {};
        const services = list.map(s => { const cs = s.c.map(c => chars[c.i] = { uuid: c.u, properties: c.p, _l: [],
          addEventListener(_, f) { this._l.push(f); },
          startNotifications: () => call('notify', id, c.i),
          writeValueWithoutResponse: v => call('write', id, c.i, hex(v), false),
          writeValueWithResponse: v => call('write', id, c.i, hex(v), true) });
          return { uuid: s.u, getCharacteristics: async () => cs }; });
        return { getPrimaryServices: async () => services };
      },
      disconnect() { call('disconnect', id).catch(() => {}); }
    };
    return devs[id] = d;
  };
  window.__ev = (id, t, k, v) => devs[id] && devs[id]._ev(t, k, v);
  const bt = {
    async requestDevice(o) { const r = await call('pick', o.acceptAllDevices ? [] : o.filters.map(f => f.namePrefix)); return device(r.id, r.name); },
    async find(id, name) { await call('find', id); return device(id, name); }
  };
  Object.defineProperty(navigator, 'bluetooth', { value: bt, configurable: true });
  Object.defineProperty(navigator, 'wakeLock', { configurable: true, value: { async request() { await call('awake', true); return { release() { call('awake', false); if (this.onrelease) this.onrelease(); } }; } } });
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: t => call('copy', t) } });
})();
