import { DurableObject } from 'cloudflare:workers';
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
    const r = await env.AI.run('@cf/openai/whisper-large-v3-turbo', opt); await meter(env, opt.audio.length * .75 / 32000 / 60 * 46.63); const i = r.transcription_info || {};
    const segments = (r.segments || []).map(x => ({ start: x.start, end: x.end, text: (x.text || '').trim(), p: x.avg_logprob, n: x.no_speech_prob, c: x.compression_ratio })).filter(x => x.text);
    return Response.json({ lang: i.language || lang, sure: i.language_probability, segments: segments.length ? segments : r.text ? [{ start: 0, end: 0, text: r.text.trim() }] : [] });
  } catch (e) {
    const m = String(e.message || e);
    return Response.json({ error: /neuron|quota|limit|4006|3036/i.test(m) ? 'quota' : 'ai', message: m.slice(0, 200) }, { status: 502 });
  }
}

// 화면 자막을 읽은 글에서 모양이 비슷해 잘못 읽은 글자만 바로잡는다. 고친 글을 그대로 믿지 않고, 앱이 글자마다 모양을 견줘 보고 받아들인다. 저장하지 않는다
//   POST /fix  본문: {all: 자막 전체, lines:[[읽은 글, 다르게 읽은 글, ...], ...]}  -> {fix:[고친 글 또는 "", ...]}
async function fix(req, env) {
  if (req.method !== 'POST') return Response.json({ error: 'method' }, { status: 405 });
  const text = await req.text(); if (text.length > 60000) return Response.json({ error: 'big' }, { status: 413 });
  const { all = '', lines } = JSON.parse(text);
  if (!Array.isArray(lines) || !lines.length || lines.length > 40 || lines.some(l => !Array.isArray(l) || !l.length || l.length > 12 || l.some(t => typeof t !== 'string' || t.length > 150))) return Response.json({ error: 'lines' }, { status: 400 });
  const system = `You restore subtitles that were burned into a video, mostly Korean shopping and lifestyle shorts. Each line is one subtitle. It was read by a noisy OCR several times; the readings are separated by " | ", the first one is a letter-by-letter vote of the others. The OCR confuses syllables that look alike (거/게/커, 빨/발/딸, 닿/당, 올/음, 되/뢰, 염도/영로, 암/안, 가/7/1아, 도/로, 때/대, 낄/길/킬), and sometimes drops a syllable.
Work out what the subtitle really says: combine the readings syllable by syllable and choose natural, correctly spelled Korean that fits the neighbouring lines. The result must look like the readings.
Rules:
- Never rephrase or replace a word by a synonym. Do not add words that no reading supports. If a line already makes sense, copy it.
- Keep colloquial wording that the readings show (없더라구요, 된다구요, 슥) and the punctuation.
- Use correct spacing between Korean words.
- A sentence often continues over several lines; use the whole text as context.
Answer with every requested line as "number: text", nothing else.`;
  const user = 'Whole text:\n' + String(all).slice(0, 6000) + '\n\nLines to check:\n' + lines.map((l, i) => `${i + 1}: ${l.join(' | ')}`).join('\n');
  try {
    const r = await env.AI.run('@cf/openai/gpt-oss-120b', { messages: [{ role: 'system', content: system }, { role: 'user', content: user }], max_tokens: 4000, temperature: 0, reasoning_effort: 'low' });
    const out = String(r.response || r.choices?.[0]?.message?.content || ''), a = lines.map(() => '');
    for (const [, n, t] of out.matchAll(/^\s*(\d+)\s*:\s*(.+?)\s*$/gm)) if (lines[n - 1]) a[n - 1] = t.split(' | ')[0];
    await meter(env, r.usage?.neurons ?? 30); return Response.json({ fix: a });
  } catch (e) {
    const m = String(e.message || e);
    return Response.json({ error: /neuron|quota|limit|4006|3036/i.test(m) ? 'quota' : 'ai', message: m.slice(0, 200) }, { status: 502 });
  }
}

// 자막에 원래 있던 확실한 맞춤법 오타만 고친다. 저장하지 않는다
//   POST /spell  본문: {lines:[글, ...]}  -> {fix:[고친 글 또는 "", ...]}
async function spell(req, env, q) {
  if (req.method !== 'POST') return Response.json({ error: 'method' }, { status: 405 });
  const text = await req.text(); if (text.length > 40000) return Response.json({ error: 'big' }, { status: 413 });
  const { lines } = JSON.parse(text);
  if (!Array.isArray(lines) || !lines.length || lines.length > 80 || lines.some(t => typeof t !== 'string' || t.length > 200)) return Response.json({ error: 'lines' }, { status: 400 });
  const ask = `아래는 한국어 짧은 영상의 자막이다. 한 문장이 여러 줄에 걸쳐 이어지기도 한다. 누가 봐도 틀린 맞춤법만 고쳐라.
고치는 것: 몇일→며칠, 됬어요→됐어요, 안되요→안 돼요, 할께요→할게요, 설겆이→설거지, 어떻해→어떡해, 금새→금세, 오랫만→오랜만, 웬지→왠지, 깨끗히→깨끗이, 더이상→더 이상 같은 명백한 오타와 붙여 쓴 말.
고치지 않는 것: 말투와 입말(없더라구요, 된다구요, 하더라구요, 요거, 이거, 슥, 쓱, 쏙, 쫙), 상품 이름과 상표, 유행어와 줄임말(찐템, 꿀템, 스텐), 영어와 숫자, 문장 부호. 낱말을 바꾸거나 더하거나 빼지 마라. 확실하지 않으면 그대로 둔다.
모든 줄을 "번호: 글" 꼴로 차례대로 적고 다른 말은 쓰지 마라.

` + lines.map((t, i) => `${i + 1}: ${t}`).join('\n');
  try {
    const r = await env.AI.run(q.get('m') === 'o' ? '@cf/openai/gpt-oss-120b' : '@cf/google/gemma-4-26b-a4b-it', { messages: [{ role: 'user', content: ask }], max_tokens: 4000, temperature: 0, ...(q.get('m') === 'o' ? { reasoning_effort: 'low' } : { chat_template_kwargs: { enable_thinking: false } }) });
    await meter(env, r.usage?.neurons ?? 6);
    const out = String(r.response || r.choices?.[0]?.message?.content || ''), a = lines.map(() => '');
    for (const [, n, t] of out.matchAll(/^\s*(\d+)\s*:\s*(.+?)\s*$/gm)) if (lines[n - 1]) a[n - 1] = t;
    return Response.json({ fix: a, n: r.usage?.neurons });
  } catch (e) {
    const m = String(e.message || e);
    return Response.json({ error: /neuron|quota|4006|3036/i.test(m) ? 'quota' : 'ai', message: m.slice(0, 200) }, { status: 502 });
  }
}

// 영상에서 잘라 낸 자막 띠 그림을 읽는다. 저장하지 않는다
//   POST /read  본문: {image: base64 JPEG, n: 띠 개수}  -> {read:[글 또는 "", ...]}
async function read(req, env) {
  if (req.method !== 'POST') return Response.json({ error: 'method' }, { status: 405 });
  const text = await req.text(); if (text.length > 2e6) return Response.json({ error: 'big' }, { status: 413 });
  const { image, n } = JSON.parse(text);
  if (typeof image !== 'string' || !image.startsWith('/9j/') || !(n >= 1 && n <= 12)) return Response.json({ error: 'image' }, { status: 400 });
  const ask = `The picture shows ${n} numbered strips cut from a video. Each strip contains one burned-in subtitle, mostly Korean (sometimes Chinese or English), usually light letters with a dark outline near the middle of the strip. Transcribe each subtitle exactly as written, letter by letter, with its spacing and punctuation. Ignore small labels on objects in the background, logos and watermarks. Do not correct colloquial wording or spelling: 없더라구요 stays 없더라구요. Look closely at the strokes of short words, because these are all different and all common: 슥 (vowel is one flat line with nothing above or below it), 쓱, 속, 쏙 (short stroke above the flat line), 숙, 쑥 (short stroke below the flat line), 쭉, 쪽, 싹, 쫙; likewise 거/게, 되/돼, 고/구, 도/로, 뚫/뜰. Answer with one line per strip as "number: text" and nothing else. If a subtitle is broken into two lines, join them with a space on the same answer line. If a strip has no subtitle, or the letters are cut off or blurred beyond reading, write "number: -".`;
  let last = 'ai', note = '';
  for (const model of ['@cf/google/gemma-4-26b-a4b-it', '@cf/meta/llama-4-scout-17b-16e-instruct']) {
    try {
      const r = await env.AI.run(model, { messages: [{ role: 'user', content: [{ type: 'image_url', image_url: { url: 'data:image/jpeg;base64,' + image } }, { type: 'text', text: ask }] }], max_tokens: 1500, temperature: 0, chat_template_kwargs: { enable_thinking: false } });
      await meter(env, r.usage?.neurons ?? (model.includes('gemma') ? 6 : 45));
      const out = String(r.response || r.choices?.[0]?.message?.content || ''), a = Array(n).fill('');
      let hit = 0, at = 0;
      for (const line of out.split('\n')) {   // 두 줄짜리 자막은 번호 없는 다음 줄로 이어서 답하기도 한다
        const m = /^\W*(\d+)\W*[:.]\s*(.*?)\s*$/.exec(line), k = m && +m[1];
        if (m && k > at && k <= n) { hit++; at = k; a[k - 1] = /^[-–—]?$/.test(m[2]) ? '' : m[2].slice(0, 200); }
        else if (at && line.trim() && !/^```/.test(line.trim())) a[at - 1] = (a[at - 1] + ' ' + line.trim()).trim().slice(0, 200);
      }
      if (hit) return Response.json({ read: a, by: model.split('/').pop() });
      note = out.slice(0, 200);
    } catch (e) { note = String(e.message || e).slice(0, 200); if (/neuron|quota|4006|3036/i.test(note)) { last = 'quota'; break; } }
  }
  return Response.json({ error: last, message: note }, { status: 502 });
}

// 오늘 쓴 무료 사용량을 센다. 하루 10,000뉴런, 한국 시각 오전 9시(UTC 0시)에 새로 채워진다. 쓴 양만 적고 내용은 적지 않는다
const LIMIT = 10000, today = () => new Date().toISOString().slice(0, 10);
export class Meter extends DurableObject {
  async get() { const v = await this.ctx.storage.get('day'); return v && v.day === today() ? v : { day: today(), used: 0, out: false }; }
  async add(n, out) { const v = await this.get(); v.used += n; if (out) v.out = true; await this.ctx.storage.put('day', v); return v; }
}
const book = env => env.METER.get(env.METER.idFromName('all'));
async function meter(env, n, out = false) { try { await book(env).add(n > 0 ? n : 0, out); } catch (e) { console.warn('meter', e.message); } }
//   GET /usage -> {used, limit, left, reset: 다시 채워지는 시각(밀리초)}
async function usage(env) {
  const v = await book(env).get(), used = v.out ? LIMIT : Math.min(LIMIT, Math.round(v.used));
  return Response.json({ used, limit: LIMIT, left: LIMIT - used, reset: Date.parse(today() + 'T00:00:00Z') + 864e5 });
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
      else if (u.pathname === '/fix') res = await fix(req, env);
      else if (u.pathname === '/read') res = await read(req, env);
      else if (u.pathname === '/usage') res = await usage(env);
      else if (u.pathname === '/spell') res = await spell(req, env, u.searchParams);
      else if (u.pathname === '/file') res = await file(u.searchParams.get('u') || '', u.searchParams.get('r') || '');
      else res = new Response('not found', { status: 404 });
      if (res.status === 502 && ['/speech', '/fix', '/read', '/spell'].includes(u.pathname) && (await res.clone().json().catch(() => ({}))).error === 'quota') await meter(env, 0, true);
    } catch (e) { res = Response.json({ error: 'server', message: e.message }, { status: 502 }); }
    res = new Response(res.body, res);
    res.headers.set('Access-Control-Allow-Origin', ORIGINS.includes(origin) ? origin : ORIGINS[0]);
    res.headers.set('Access-Control-Expose-Headers', 'Content-Length, Content-Range');
    res.headers.set('Cache-Control', 'no-store');
    return res;
  },
};
