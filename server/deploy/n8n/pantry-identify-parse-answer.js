// Normalized answer for the pantry server. All keys always present.
const out = { ok: false, error: '', mode: '', barcode: '', known: false, name: '', brand: '', size: '', category: '', loose: false, count: 0, unit: '', confidence: 0, reason: '', source_url: '', image_url: '', model: 'N/A', duration_ms: 0 };
try {
  let built = {};
  try { built = $('Build Request').item.json || {}; } catch (e) { built = {}; }
  out.mode = built.mode || ''; out.barcode = built.barcode || '';
  if (!built.ok) { out.error = built.error || 'input error'; return { json: out }; }
  const r = $json || {};
  const stdout = typeof r.stdout === 'string' ? r.stdout.trim() : '';
  const stderr = typeof r.stderr === 'string' ? r.stderr.trim() : '';
  if (r.error) { out.error = 'ssh error: ' + (r.error.message || JSON.stringify(r.error)); return { json: out }; }
  if (!stdout) { out.error = 'no output from claude. exit=' + r.code + ' stderr=' + stderr.slice(0, 300); return { json: out }; }
  let res;
  try { res = JSON.parse(stdout.split('\n').filter(Boolean).pop()); }
  catch (e) { out.error = 'claude output was not JSON: ' + stdout.slice(0, 300); return { json: out }; }
  out.duration_ms = Number(res.duration_ms) || 0;
  if (res.modelUsage && typeof res.modelUsage === 'object') { const n = Object.keys(res.modelUsage); if (n.length) out.model = n.join(','); }
  const text = typeof res.result === 'string' ? res.result : '';
  if (res.is_error) { out.error = 'claude error: ' + (text || res.subtype || 'unknown'); return { json: out }; }
  let p;
  try {
    let t = text.trim().replace(/^```(?:json)?\s*/i, '').replace(/\s*```$/, '');
    if (t[0] !== '{') { const a = t.indexOf('{'), z = t.lastIndexOf('}'); if (a >= 0 && z > a) t = t.slice(a, z + 1); }
    p = JSON.parse(t);
  }
  catch (e) { out.error = 'answer was not valid JSON: ' + text.slice(0, 200); return { json: out }; }
  const s = (v, n) => (typeof v === 'string' ? v.trim().slice(0, n) : '');
  out.known = p && p.known === true;
  out.name = s(p.name, 120); out.brand = s(p.brand, 80); out.size = s(p.size, 40);
  out.category = s(p.category, 60); out.reason = s(p.reason, 240);
  const c = Number(p.confidence);
  out.confidence = isFinite(c) ? Math.max(0, Math.min(1, c)) : 0;
  if (out.mode === 'item') {
    out.loose = p.loose === true;
    const k = Number(p.count);
    out.count = isFinite(k) ? Math.max(0, Math.min(99, Math.round(k))) : 0;
    out.unit = s(p.unit, 20).toLowerCase().replace(/[^a-z ]/g, '');
  }
  const okUrl = (u) => /^https:\/\/[A-Za-z0-9.-]+(?:[\/?#][^\s"'<>]*)?$/.test(u);
  const u = s(p.source_url, 300);
  out.source_url = okUrl(u) ? u : '';
  const im = s(p.image_url, 1000);
  out.image_url = okUrl(im) ? im : '';
  if (out.mode === 'item') { out.source_url = ''; out.image_url = ''; }
  if (!out.name) out.known = false;
  if (out.mode === 'barcode' && !out.source_url) out.known = false;
  if (!out.known) { out.source_url = ''; out.image_url = ''; out.loose = false; out.count = 0; out.unit = ''; }
  out.ok = true;
} catch (e) {
  out.error = 'parse failed: ' + (e && e.message ? e.message : String(e));
}
return { json: out };
