// 도우인 전용 중계 서버 (Cloudflare Workers)
//   GET /info?url=<도우인 주소>  -> 영상 정보
//   GET /file?u=<영상 파일 주소> -> 영상 파일 전달
const UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1';
const ORIGINS = ['https://tiktokdown7.github.io'];
const LINK = /^(?:v|www|m)\.(?:douyin|iesdouyin)\.com$|^(?:ies)?douyin\.com$/;
const MEDIA = /(?:^|\.)(?:douyinvod\.com|zjcdn\.com|snssdk\.com|amemv\.com|iesdouyin\.com|ixigua\.com|bytecdn\.cn|bytecdn\.com)$/;

const get = (url, opt = {}) => fetch(url, {
  ...opt,
  headers: { 'User-Agent': UA, Referer: 'https://www.douyin.com/', ...opt.headers },
  signal: AbortSignal.timeout(opt.ms || 8000),
});

const idOf = u => (u.pathname.match(/\/(?:video|note|slides)\/(\d{15,20})/) || [])[1]
  || ['modal_id', 'aweme_id', 'vid'].map(k => u.searchParams.get(k)).find(v => /^\d{15,20}$/.test(v || ''));

async function findId(raw) {
  let u = new URL(raw);
  for (let hop = 0; hop < 6; hop++) {
    if (!LINK.test(u.hostname)) break;
    const id = idOf(u);
    if (id) return id;
    const r = await get(u, { redirect: 'manual' });
    const to = r.headers.get('Location');
    await r.body?.cancel();
    if (!to) break;
    u = new URL(to, u);
  }
  return null;
}

async function viaDetail(id) {
  const q = new URLSearchParams({ aweme_id: id, aid: '6383', device_platform: 'web', version_code: '190500', version_name: '19.5.0' });
  const r = await get('https://api.amemv.com/aweme/v1/aweme/detail/?' + q);
  return (await r.json()).aweme_detail;
}
async function viaPage(host, id) {
  const html = await (await get(`https://${host}/share/video/${id}/`)).text();
  const at = html.indexOf('window._ROUTER_DATA');
  if (at < 0) throw new Error('no page data');
  const from = html.indexOf('{', at), end = html.indexOf('</script>', from);
  const data = JSON.parse(html.slice(from, end).trim().replace(/;$/, ''));
  for (const v of Object.values(data.loaderData || {})) {
    const item = v?.videoInfoRes?.item_list?.[0];
    if (item) return item;
  }
  throw new Error('empty page data');
}
async function viaFeed(host, id) {
  const q = new URLSearchParams({ aweme_id: id, aid: '6383', channel: 'douyin', device_platform: 'android', version_code: '110000', version_name: '11.0.0', os_api: '29', os_version: '10' });
  const r = await get(`https://${host}/aweme/v1/feed/?${q}`);
  return ((await r.json()).aweme_list || []).find(x => String(x.aweme_id) === id);
}

const okMedia = s => { try { const u = new URL(s); return /^https?:$/.test(u.protocol) && MEDIA.test(u.hostname); } catch { return false; } };

function shape(id, it) {
  const v = it.video || {};
  const images = (it.images || []).map(x => (x.url_list || []).at(-1)).filter(Boolean);
  // 휴대폰에서 바로 재생되도록 H.264만 고른다 (화질 높은 순)
  const rates = (v.bit_rate || [])
    .filter(b => !b.is_h265 && !b.is_bytevc1 && (b.format || 'mp4') === 'mp4')
    .sort((a, b) => (b.bit_rate || 0) - (a.bit_rate || 0))
    .map(b => b.play_addr?.url_list || []);
  const base = [v.play_addr_h264?.url_list || [], v.play_addr?.url_list || []];
  const clean = l => [...new Set(l.map(s => s.replace('/playwm/', '/play/').replace(/^http:/, 'https:')).filter(okMedia))].slice(0, 6);
  const groups = l => l.map(clean).filter(g => g.length).slice(0, 4);
  return {
    id, title: it.desc || '', author: it.author?.unique_id || it.author?.nickname || 'douyin',
    images, hd: clean([...rates, ...base].flat()), sd: clean([...base, ...[...rates].reverse()].flat()),
    // 같은 파일을 가진 주소끼리 묶은 목록
    hdg: groups([...rates, ...base]), sdg: groups([...base, ...[...rates].reverse()]),
  };
}

async function info(raw) {
  const id = await findId(raw);
  if (!id) return { error: 'link' };
  const tried = [];
  for (const [name, run] of [
    ['detail', () => viaDetail(id)],
    ['page', () => viaPage('www.iesdouyin.com', id)],
    ['mpage', () => viaPage('m.douyin.com', id)],
    ['feed', () => viaFeed('api.amemv.com', id)],
    ['feed2', () => viaFeed('aweme.snssdk.com', id)],
  ]) {
    try {
      const it = await run();
      if (!it || String(it.aweme_id) !== id) throw new Error('no item');
      const d = shape(id, it);
      if (!d.hd.length && !d.images.length) throw new Error('no media');
      return { ...d, via: name };
    } catch (e) { tried.push(`${name}: ${e.message}`); }
  }
  return { error: 'blocked', id, tried };
}

// range: "시작-끝" 이면 그 구간만 전달한다. 시간 제한은 응답이 시작될 때까지만 건다.
async function file(target, range) {
  if (!okMedia(target)) return new Response('bad url', { status: 400 });
  const stop = new AbortController(), timer = setTimeout(() => stop.abort(), 7000);
  const headers = { 'User-Agent': UA, Referer: 'https://www.douyin.com/' };
  if (/^\d+-\d*$/.test(range)) headers.Range = 'bytes=' + range;
  let r;
  try { r = await fetch(target, { headers, signal: stop.signal }); } finally { clearTimeout(timer); }
  const type = r.headers.get('Content-Type') || '';
  if (!r.ok || !/^(video\/|application\/octet-stream|binary\/)/.test(type)) {
    await r.body?.cancel();
    return new Response('upstream ' + r.status, { status: 502 });
  }
  const h = new Headers({ 'Content-Type': 'video/mp4' });
  for (const k of ['Content-Length', 'Content-Range']) if (r.headers.get(k)) h.set(k, r.headers.get(k));
  return new Response(r.body, { status: r.status, headers: h });
}

// 틱톡 짧은 주소가 가리키는 긴 주소만 알려준다
async function resolve(raw) {
  let u = new URL(raw);
  for (let hop = 0; hop < 4; hop++) {
    if (!/^(vt|vm|www|m)\.tiktok\.com$/.test(u.hostname) || /\/(video|photo)\/\d+/.test(u.pathname)) break;
    const r = await fetch(u, { redirect: 'manual', signal: AbortSignal.timeout(8000), headers: { 'User-Agent': UA } });
    const to = r.headers.get('Location');
    await r.body?.cancel();
    if (!to) break;
    u = new URL(to, u);
  }
  return { url: /(^|\.)tiktok\.com$/.test(u.hostname) ? u.origin + u.pathname : '' };
}

// 말소리 받아쓰기. 앱이 1분 이하로 잘라 base64 로 보낸 WAV 를 Workers AI 의 Whisper 에 그대로 넘긴다. 저장하지 않는다
//   POST /speech?lang=ko  본문: base64  -> {lang, segments:[{start,end,text,p}]}
async function speech(req, env, q) {
  if (req.method !== 'POST') return Response.json({ error: 'method' }, { status: 405 });
  if (+(req.headers.get('Content-Length') || 0) > 4e6) return Response.json({ error: 'big' }, { status: 413 });
  const audio = await req.text(), lang = q.get('lang') || '';
  if (audio.length < 1000 || audio.length > 4e6 || !audio.startsWith('UklGR')) return Response.json({ error: 'audio' }, { status: 400 });
  const opt = { audio, task: 'transcribe', vad_filter: q.get('vad') !== '0', condition_on_previous_text: false, beam_size: 5 };
  if (/^[a-z]{2,3}$/.test(lang)) opt.language = lang;
  try {
    const r = await env.AI.run('@cf/openai/whisper-large-v3-turbo', opt), i = r.transcription_info || {};
    const segments = (r.segments || []).map(x => ({ start: x.start, end: x.end, text: (x.text || '').trim(), p: x.avg_logprob, n: x.no_speech_prob, c: x.compression_ratio })).filter(x => x.text);
    return Response.json({ lang: i.language || lang, sure: i.language_probability, segments: segments.length ? segments : r.text ? [{ start: 0, end: 0, text: r.text.trim() }] : [] });
  } catch (e) {
    const m = String(e.message || e);
    return Response.json({ error: /neuron|quota|limit|4006|3036/i.test(m) ? 'quota' : 'ai', message: m.slice(0, 200) }, { status: 502 });
  }
}

// 화면에서 읽은 자막과 소리로 들은 말이 다를 때, 둘 가운데 어느 쪽이 맞는 말인지 번호로만 고른다. 새 글을 지어낼 수 없다. 저장하지 않는다
//   POST /pick  본문: {heard, lines:[[화면 글, ..., 들은 글], ...]}  -> {pick:[번호, ...]}
const MODELS = { g: '@cf/google/gemma-4-26b-a4b-it', o: '@cf/openai/gpt-oss-120b', s: '@cf/openai/gpt-oss-20b' };
async function pick(req, env, q) {
  if (req.method !== 'POST') return Response.json({ error: 'method' }, { status: 405 });
  const text = await req.text(); if (text.length > 60000) return Response.json({ error: 'big' }, { status: 413 });
  const { heard = '', lines } = JSON.parse(text);
  if (!Array.isArray(lines) || !lines.length || lines.length > 60 || lines.some(l => !Array.isArray(l) || l.length < 2 || l.length > 8 || l.some(t => typeof t !== 'string' || t.length > 120))) return Response.json({ error: 'lines' }, { status: 400 });
  const system = `You decide what a burned-in video subtitle really says. For each line you get candidates for the same moment. "S" candidates were read from the screen by OCR: wording is the real subtitle, but letters can be misread as similar-looking ones (Korean 가 as 7 or 1아, ㄲ as ㄱ, 워 as 위, 도 as 로). The "H" candidate was heard by speech recognition: it can contain similar-sounding wrong words or spelling.
Pick the candidate that the subtitle most likely shows. Rules: prefer an S candidate whenever it is a real, meaningful expression that fits the context, even if it is colloquial or nonstandard (없더라구요, 슥). Pick H only when every S candidate contains a misspelled or meaningless word, or a word that makes no sense in the context, which H has right. Among S candidates pick the one that makes sense in the context.
Answer with only a JSON array of the chosen numbers, one per line, in order.`;
  const user = 'Speech recognition of the whole video (context): ' + String(heard).slice(0, 6000) + '\n\n' + lines.map((l, i) => `Line ${i + 1}\n` + l.map((t, k) => ` ${k} ${k === l.length - 1 ? 'H' : 'S'}: ${t}`).join('\n')).join('\n');
  try {
    const r = await env.AI.run(MODELS[q.get('m')] || MODELS.o, { messages: [{ role: 'system', content: system }, { role: 'user', content: user }], max_tokens: 4000, temperature: 0, reasoning_effort: 'low' });
    const out = r.response || r.choices?.[0]?.message?.content || '', a = JSON.parse((String(typeof out === 'string' ? out : JSON.stringify(out)).match(/\[[\d,\s]*\](?![\s\S]*\[)/) || ['null'])[0]);
    if (!Array.isArray(a) || a.length !== lines.length || a.some((n, i) => !(n >= 0 && n < lines[i].length))) return Response.json({ error: 'answer', message: String(out).slice(0, 300) }, { status: 502 });
    return Response.json({ pick: a, usage: r.usage });
  } catch (e) {
    const m = String(e.message || e);
    return Response.json({ error: /neuron|quota|limit|4006|3036/i.test(m) ? 'quota' : 'ai', message: m.slice(0, 200) }, { status: 502 });
  }
}

export default {
  async fetch(req, env) {
    const u = new URL(req.url), origin = req.headers.get('Origin') || '';
    if (u.pathname === '/') return new Response('douyin relay ok');
    let res;
    try {
      if (origin && !ORIGINS.includes(origin)) res = new Response('forbidden', { status: 403 });
      else if (u.pathname === '/info') res = Response.json(await info(u.searchParams.get('url') || ''));
      else if (u.pathname === '/resolve') res = Response.json(await resolve(u.searchParams.get('url') || ''));
      else if (u.pathname === '/speech') res = await speech(req, env, u.searchParams);
      else if (u.pathname === '/pick') res = await pick(req, env, u.searchParams);
      else if (u.pathname === '/file') res = await file(u.searchParams.get('u') || '', u.searchParams.get('r') || '');
      else res = new Response('not found', { status: 404 });
    } catch (e) { res = Response.json({ error: 'server', message: e.message }, { status: 502 }); }
    res = new Response(res.body, res);
    res.headers.set('Access-Control-Allow-Origin', ORIGINS.includes(origin) ? origin : ORIGINS[0]);
    res.headers.set('Access-Control-Expose-Headers', 'Content-Length, Content-Range');
    res.headers.set('Cache-Control', 'no-store');
    return res;
  },
};
