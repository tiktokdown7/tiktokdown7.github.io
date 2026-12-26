// 도우인·샤오홍슈 중계 서버 (Cloudflare Workers)
//   GET /info?url=<영상 주소>  -> 영상 정보
//   GET /file?u=<영상 파일 주소> -> 영상 파일 전달
const UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1';
const ORIGINS = ['https://tiktokdown7.github.io'];
const LINK = /^(?:v|www|m)\.(?:douyin|iesdouyin)\.com$|^(?:ies)?douyin\.com$/;
const MEDIA = /(?:^|\.)(?:douyinvod\.com|zjcdn\.com|snssdk\.com|amemv\.com|iesdouyin\.com|ixigua\.com|bytecdn\.cn|bytecdn\.com|xhscdn\.com|xhscdn\.net)$/;
const XHS = /(?:^|\.)(?:xhslink\.(?:com|cn)|xiaohongshu\.com|rednote\.com)$/;
const refer = host => /xhscdn/.test(host) ? 'https://www.xiaohongshu.com/' : 'https://www.douyin.com/';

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

const clean = l => [...new Set(l.filter(Boolean).map(s => s.replace('/playwm/', '/play/').replace(/^http:/, 'https:')).filter(okMedia))].slice(0, 6);

function shape(id, it) {
  const v = it.video || {};
  const images = (it.images || []).map(x => (x.url_list || []).at(-1)).filter(Boolean);
  // 휴대폰에서 바로 재생되도록 H.264만 고른다 (화질 높은 순)
  const rates = (v.bit_rate || [])
    .filter(b => !b.is_h265 && !b.is_bytevc1 && (b.format || 'mp4') === 'mp4')
    .sort((a, b) => (b.bit_rate || 0) - (a.bit_rate || 0))
    .map(b => b.play_addr?.url_list || []);
  const base = [v.play_addr_h264?.url_list || [], v.play_addr?.url_list || []];
  const groups = l => l.map(clean).filter(g => g.length).slice(0, 4);
  return {
    id, title: it.desc || '', author: it.author?.unique_id || it.author?.nickname || 'douyin',
    images, hd: clean([...rates, ...base].flat()), sd: clean([...base, ...[...rates].reverse()].flat()),
    // 같은 파일을 가진 주소끼리 묶은 목록
    hdg: groups([...rates, ...base]), sdg: groups([...base, ...[...rates].reverse()]),
  };
}

// 샤오홍슈: 휴대폰용 공유 페이지에 들어 있는 정보를 읽는다. 주소의 xsec_token 이 없으면 열리지 않는다
async function xhsPage(raw) {
  let u = new URL(raw);
  for (let hop = 0; hop < 6; hop++) {
    if (!XHS.test(u.hostname)) throw new Error('left site: ' + u.hostname);
    if (/^\/(login|404|website-login)/.test(u.pathname)) throw new Error('sent to ' + u.pathname);
    u.protocol = 'https:';
    const r = await fetch(u, {
      redirect: 'manual', signal: AbortSignal.timeout(9000),
      headers: { 'User-Agent': UA, Accept: 'text/html,application/xhtml+xml', 'Accept-Language': 'zh-CN,zh;q=0.9' },
    });
    const to = r.headers.get('Location');
    if (!to) return { status: r.status, url: u, html: await r.text() };
    await r.body?.cancel();
    u = new URL(to, u);
  }
  throw new Error('too many redirects');
}
function xhsNote(html) {
  const at = html.indexOf('window.__INITIAL_STATE__');
  if (at < 0) return null;
  const from = html.indexOf('{', at), end = html.indexOf('</script>', from);
  const text = html.slice(from, end).trim().replace(/;$/, '')
    .replace(/([:,[]\s*)(?:undefined|NaN|new (?:Map|Set)\((?:\[\])?\))(?=\s*[,}\]])/g, '$1null');
  const s = JSON.parse(text);
  const m = s.noteData?.data?.noteData;
  if (m?.user || m?.video || m?.imageList) return m;
  return Object.values(s.note?.noteDetailMap || {}).map(x => x?.note).find(n => n && (n.video || n.imageList?.length)) || null;
}
async function xhs(raw) {
  const tried = [];
  for (let a = 0; a < 3; a++) {
    try {
      const p = await xhsPage(raw), n = xhsNote(p.html);
      if (!n) throw new Error(`no note (${p.status}, ${p.html.length}b, ${p.url.pathname})`);
      const id = n.noteId || (p.url.pathname.match(/[0-9a-f]{24}/) || [''])[0];
      const st = n.video?.media?.stream || {};
      const sort = l => [...(l || [])].sort((x, y) => (y.avgBitrate || y.size || 0) - (x.avgBitrate || x.size || 0));
      const urls = x => [x.masterUrl, ...(x.backupUrls || [])];
      const key = n.video?.consumer?.originVideoKey;
      // h264 공유용에는 워터마크가 박혀 있을 수 있어 원본, h265 순으로 먼저 고른다
      const rank = [
        ...(key ? [['bd', 'hw', 'qc'].map(h => `https://sns-video-${h}.xhscdn.com/${key}`)] : []),
        ...sort(st.h265).map(urls), ...sort(st.h264).map(urls),
      ];
      const g = rank.map(clean).filter(x => x.length).slice(0, 5);
      const images = n.type === 'video' || g.length ? [] : (n.imageList || []).map(i => i.urlDefault || i.url || i.infoList?.at(-1)?.url).filter(Boolean).map(s => s.replace(/^http:/, 'https:'));
      if (!g.length && !images.length) throw new Error('no media');
      const lite = key && g.length > 1 ? [...g.slice(1), g[0]] : g;
      return {
        id, title: n.title || n.desc || '', author: n.user?.nickName || n.user?.nickname || 'xiaohongshu',
        images, hd: g.flat(), sd: lite.flat(), hdg: g, sdg: lite, via: 'xhs', origin: !!key,
      };
    } catch (e) { tried.push(e.message); if (/sent to|left site/.test(e.message)) break; }
  }
  return { error: 'blocked', tried };
}

async function info(raw) {
  try { if (XHS.test(new URL(raw).hostname)) return xhs(raw); } catch { return { error: 'link' }; }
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
  const headers = { 'User-Agent': UA, Referer: refer(new URL(target).hostname) };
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

export default {
  async fetch(req) {
    const u = new URL(req.url), origin = req.headers.get('Origin') || '';
    if (u.pathname === '/') return new Response('douyin relay ok');
    let res;
    try {
      if (origin && !ORIGINS.includes(origin)) res = new Response('forbidden', { status: 403 });
      else if (u.pathname === '/info') res = Response.json(await info(u.searchParams.get('url') || ''));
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
