"""유튜브 시청 페이지를 흉내 낸 시험 서버. 영상 /tmp/yt/v.mp4, 자막 /tmp/yt/cap.json. 처음 3초는 광고인 척한다"""
import http.server, os, re
PAGE = '''<!doctype html><meta charset=utf-8><body><div id=movie_player class="ad-showing" style="width:640px;height:640px"><video style="width:100%;height:100%"></video></div><script>
const v=new URLSearchParams(location.search).get('v'),P=document.getElementById('movie_player'),V=P.querySelector('video');
const R={playabilityStatus:{status:'OK'},videoDetails:{title:'시험 영상',author:'채널',videoId:v},captions:v.startsWith('NOCAP')?undefined:{playerCaptionsTracklistRenderer:{captionTracks:[{languageCode:'ko',vssId:'.ko',name:{}}]}}};
Object.assign(P,{getPlayerResponse:()=>R,mute(){V.muted=true},playVideo(){V.play().catch(()=>{})},loadModule(){},setOption(a,b,t){if(t.languageCode)fetch('/api/timedtext?v='+v+'&lang='+t.languageCode)}});
setTimeout(()=>{P.className='';V.src='/v.mp4'},3000)</script>'''
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        if self.path.startswith('/watch'): b, t = PAGE.encode(), 'text/html; charset=utf-8'
        elif 'timedtext' in self.path: b, t = open('/tmp/yt/cap.json', 'rb').read(), 'application/json'
        elif self.path.startswith('/v.mp4'): b, t = open('/tmp/yt/v.mp4', 'rb').read(), 'video/mp4'
        else: self.send_error(404); return
        m = re.match(r'bytes=(\d+)-(\d*)', self.headers.get('Range', '')); n = len(b)
        if m: a = int(m[1]); e = min(int(m[2] or n - 1), n - 1); self.send_response(206); self.send_header('Content-Range', f'bytes {a}-{e}/{n}'); b = b[a:e + 1]
        else: self.send_response(200)
        self.send_header('Content-Type', t); self.send_header('Accept-Ranges', 'bytes'); self.send_header('Content-Length', str(len(b))); self.end_headers()
        try: self.wfile.write(b)
        except (BrokenPipeError, ConnectionResetError): pass
http.server.ThreadingHTTPServer(('127.0.0.1', 8000), H).serve_forever()
