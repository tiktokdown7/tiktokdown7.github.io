"""시험용 앱만 바꾼다: 내장 화면을 쓰고, 페이지 읽기와 영상 주소 잡기를 내장 페이지로 확인한다."""
import shutil
def edit(p, a, b):
    s = open(p, encoding='utf8').read(); assert s.count(a) == 1, (p, s.count(a), a)
    open(p, 'w', encoding='utf8').write(s.replace(a, b))
J = 'android/src/io/github/tiktokdown7/app/MainActivity.java'
edit(J, 'web.loadUrl(HOME)', 'web.loadUrl(LOCAL)')
edit(J, r'|tiktokv)\\.com/', r'|tiktokv)\\.com(?:\\.invalid)?/')
shutil.copy('android/test/page.html', 'app/page.html'); shutil.copy('android/test/note.html', 'app/note.html')
edit('android/build.sh', 'cp ../app/index.html build/assets/', 'cp ../app/index.html ../app/page.html ../app/note.html build/assets/')
edit('app/index.html', '/* 주소 찾기 */', '''setTimeout(async()=>{const r=await call(id=>N.page4(id,'file:///android_asset/note.html',PC,16000,watchNote));console.log('SELFTEST note '+JSON.stringify(r).slice(0,900))},2500);
setTimeout(async()=>{const P='file:///android_asset/page.html';
let r=await call(id=>N.page3(id,P,false,9000,'playAddr',false));console.log('SELFTEST page '+JSON.stringify([r.title,(r.body||'').length,r.media]));
r=await call(id=>N.page3(id,P,true,9000,'x',true));console.log('SELFTEST play '+JSON.stringify([(r.ua||'').slice(0,40),r.media]))},1500);
/* 주소 찾기 */''')
# 화면이 꺼진 채 오래 있어도 멈추지 않는지 본다: 하나씩 받고, 5분 동안 켜 둔 채 5초마다 시계와 접속, 페이지 읽기를 적는다
edit('app/index.html', '<option value="1">1개씩</option><option value="3" selected>', '<option value="1" selected>1개씩</option><option value="3">')
edit('app/index.html', 'const work=!!live().length', 'const work=HOLD||!!live().length')
edit('app/index.html', '/* 진행 */', """let HOLD=true,tick=0;const tk=setInterval(async()=>{const i=++tick;
if(i>60){clearInterval(tk);HOLD=false;sum();return console.log('SELFTEST tick end')}
const h=await http(RELAY+'/'),p=i%4?'':(await call(id=>N.page3(id,'file:///android_asset/page.html',false,9000,'playAddr',false))).title;
console.log('SELFTEST tick '+i+' '+document.visibilityState+' http='+(h.status||h.error)+' page='+p)},5000);
/* 진행 */""")

# 원본 줄이기: 시험 영상 네 개를 앱 안에 넣어 두고 차례로 줄여 갤러리에 저장한다
import subprocess
def make(name, size, *more, src='testsrc2'):
    subprocess.run(['ffmpeg', '-y', '-v', 'error', '-f', 'lavfi', '-i', f'{src}=s={size}:r=30:d=8', '-f', 'lavfi', '-i', 'sine=440:d=8', '-c:v', 'libx264', '-preset', 'veryfast', '-b:v', '12M', '-pix_fmt', 'yuv420p', '-colorspace', 'bt709', '-color_primaries', 'bt709', '-color_trc', 'bt709', '-c:a', 'aac', *more, 'app/' + name], check=True)
make('t_qhd.mp4', '1440x2560'); make('t_fhd.mp4', '1080x1920')
make('t0.mp4', '2560x1440'); subprocess.run(['ffmpeg', '-y', '-v', 'error', '-display_rotation', '90', '-i', 'app/t0.mp4', '-c', 'copy', 'app/t_turn.mp4'], check=True)
edit('android/build.sh', '../app/note.html build/assets/', '../app/note.html ../app/t_*.mp4 build/assets/')
edit(J, '    @JavascriptInterface public void halt(', """    @JavascriptInterface public void shrinkTest(String id, String name, int stopAt) { pool.execute(() -> { try {
      File f = new File(getCacheDir(), name); try (InputStream in = getAssets().open(name); OutputStream o = new FileOutputStream(f)) { in.transferTo(o); }
      Getter t = new Getter(f, pool); long at = System.currentTimeMillis(); int[] top = {-1};
      if (stopAt > 0) pool.execute(() -> { try { Thread.sleep(stopAt); } catch (InterruptedException e) { } t.stop = true; });
      JSONObject r; try { r = small("none", t, "SHRINK_" + name); } catch (InterruptedException e) { r = obj("stopped", true); }
      emit(id, r.put("ms", System.currentTimeMillis() - at).put("done", true)); } catch (Throwable e) { emit(id, obj("error", msg(e))); } }); }
    @JavascriptInterface public void halt(""")
edit('app/index.html', '/* 진행 */', """setTimeout(async()=>{if(parse().length>5||parse().length===1)return;for(const [n,ms] of [['t_qhd.mp4',0],['t_turn.mp4',0],['t_fhd.mp4',0],['t_qhd.mp4',700]])console.log('SELFTEST shrink '+n+' '+ms+' '+JSON.stringify(await call(id=>N.shrinkTest(id,n,ms))))},4000);
/* 진행 */""")

# 받아쓰기: 정답 글이 있는 공개 음성(FLEURS)으로 44.1kHz 두 줄 소리 영상을 만들어 실제 서버까지 보내 본다
import urllib.request, tarfile
B = 'https://huggingface.co/datasets/google/fleurs/resolve/main/data/ko_kr/'
ask = lambda u: urllib.request.urlopen(urllib.request.Request(u, headers={'User-Agent': 'ilgwal-test'}), timeout=60)
tsv = {l.split('\t')[1]: l.split('\t')[2] for l in ask(B + 'test.tsv').read().decode().splitlines() if l.count('\t') > 2}
ref, old, k = [], [], 0
with ask(B + 'audio/test.tar.gz') as x:
    T = tarfile.open(fileobj=x, mode='r|gz')
    for m in T:
        f = m.name.split('/')[-1]
        if f in tsv and tsv[f] not in ref and tsv[f] not in old:
            if len(old) < 6: old.append(tsv[f]); continue   # 규칙을 만들 때 쓴 문장은 빼고 처음 보는 문장으로 잰다
            open(f'/tmp/v{k}.wav', 'wb').write(T.extractfile(m).read()); ref.append(tsv[f]); k += 1
            if k == 6: break
# 화면에는 정답 글을 짧게 나눠 자막으로 띄우고, 자막이 아닌 제목과 아이디도 함께 띄운다. 네 번째 문장은 자막 없이 소리만 둔다
import re
def clock(t): return f'0:{int(t // 60):02d}:{t % 60:05.2f}'
ass, now = ['[Script Info]\nPlayResX: 720\nPlayResY: 1280\n\n[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, OutlineColour, BorderStyle, Outline, Alignment, MarginL, MarginR, MarginV\nStyle: S,Noto Sans CJK KR,50,&H00FFFFFF,&H00000000,1,4,2,40,40,300\nStyle: T,Noto Sans CJK KR,70,&H0000FFFF,&H00000000,1,4,8,20,20,120\nStyle: U,Noto Sans CJK KR,28,&H00FFFFFF,&H00000000,1,1,1,20,20,40\n\n[Events]\nFormat: Layer, Start, End, Style, Text'], 0
for i in range(k):
    d = float(subprocess.check_output(['ffprobe', '-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', f'/tmp/v{i}.wav'])); parts = ['']
    for x in re.sub(r'[.,]', '', ref[i]).split():
        if len(parts[-1]) + len(x) > 13 and parts[-1]: parts.append('')
        parts[-1] = (parts[-1] + ' ' + x).strip()
    n, t = sum(map(len, parts)), now
    for x in parts:
        e = t + d * len(x) / n
        if i != 3: ass.append(f'Dialogue: 0,{clock(t)},{clock(e)},S,{x}')
        t = e
    now += d
ass += [f'Dialogue: 0,0:00:00.00,{clock(now)},T,오늘의 상식 모음', f'Dialogue: 0,0:00:00.00,{clock(now)},U,@test_channel']
open('/tmp/s.ass', 'w').write('\n'.join(ass) + '\n')
subprocess.run('ffmpeg -y -v error ' + ' '.join(f'-i /tmp/v{i}.wav' for i in range(k)) + f' -f lavfi -i gradients=s=720x1280:r=30:speed=0.05:c0=0x806040:c1=0x406080:c2=0xa0a090:n=3 -filter_complex "concat=n={k}:v=0:a=1[a];[{k}:v]ass=/tmp/s.ass[v]" -map "[v]" -map "[a]" -shortest -c:v libx264 -pix_fmt yuv420p -preset ultrafast -crf 26 -c:a aac -ar 44100 -ac 2 app/t_voice.mp4', shell=True, check=True)
open('/tmp/voice_ref.txt', 'w').write(' '.join(ref))
# 유튜브: 같은 글을 손글씨 글꼴로 띄운 영상과, 군데군데 잘못 들은 것처럼 바꾼 자막을 흉내 낸 페이지(yt.py)로 보여 준다
import json, os
os.makedirs('/tmp/yt', exist_ok=True); pen = open('/tmp/s.ass').read().replace('S,Noto Sans CJK KR,50,', 'S,Nanum Pen,84,'); open('/tmp/p.ass', 'w').write(pen)
subprocess.run('ffmpeg -y -v error -f lavfi -i gradients=s=720x1280:r=30:speed=0.05:c0=0x806040:c1=0x406080:c2=0xa0a090:n=3 -vf ass=/tmp/p.ass -t 40 -c:v libx264 -pix_fmt yuv420p -preset ultrafast -crf 26 -g 30 -movflags +faststart /tmp/yt/v.mp4', shell=True, check=True)
ev, at = [], 0
for i in range(k):
    d = float(subprocess.check_output(['ffprobe', '-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', f'/tmp/v{i}.wav'])); t = re.sub(r'[.,]', '', ref[i]).replace('프랑스', '프랑쓰').replace('침략', '침낙').replace('안내', '안네').replace('경고', '견고')
    if at < 40: ev.append({'tStartMs': int(at * 1000), 'dDurationMs': int(d * 1000), 'segs': [{'utf8': t}]})
    at += d
json.dump({'events': ev}, open('/tmp/yt/cap.json', 'w'))
edit('app/index.html', "const at='https://www.youtube.com/watch?v='", "const at='http://localhost:8000/watch?v='")
edit('app/index.html', "v=(r.value||{}).cap||{err:'read'};eyes=r}", "v=(r.value||{}).cap||{err:'read'};eyes=r;console.log('SELFTEST film '+Object.keys(r)+' '+(r.ko||[]).length+' err='+(v.err||r.error));if(r.ko)console.log('SELFTEST caps yt '+JSON.stringify(captions(r.ko).slice(0,60).map(c=>[Math.round(c.a),Math.round(c.b),c.n,c.t])))}")
edit('android/AndroidManifest.xml', 'usesCleartextTraffic="false"', 'usesCleartextTraffic="true"')
edit(J, '    @JavascriptInterface public void mute(', """    @JavascriptInterface public void voiceTest(String id, String key) { pool.execute(() -> { try {
      File f = new File(getCacheDir(), "t_voice.mp4"); try (InputStream in = getAssets().open("t_voice.mp4"); OutputStream o = new FileOutputStream(f)) { in.transferTo(o); }
      long at = System.currentTimeMillis(); JSONObject r = voice(key, f, null, null); android.util.Log.i("Voice", "parts " + r + " ms " + (System.currentTimeMillis() - at)); emit(id, r);
    } catch (Throwable e) { android.util.Log.w("Voice", e); emit(id, obj("error", msg(e))); } }); }
    @JavascriptInterface public void mute(""")
edit('app/index.html', 'const eyes=await eye;', "const te=Date.now(),eyes=await eye;console.log('SELFTEST eyes +'+(Date.now()-te)+'ms '+Object.keys(eyes).map(k=>k+':'+(eyes[k].length||0)));for(const k of ['ko','zh'])if(eyes[k])console.log('SELFTEST caps '+k+' '+JSON.stringify(captions(eyes[k]).slice(0,60).map(c=>[Math.round(c.a),Math.round(c.b),Math.round(c.mid),c.h,c.n,c.t])));")
edit('app/index.html', 'got=await call(id=>N.speech(', "got=y.url.includes('TESTVOICE')?await call(id=>N.voiceTest(id,y.key)):await call(id=>N.speech(")
edit('app/index.html', "async function insta(url){\n", "async function insta(url){\n  if(url.includes('TESTVOICE'))return {author:'test',groups:[['x']]};\n")
edit('app/index.html', '/* 진행 */', """setTimeout(async()=>{if(parse().length!==1)return;tab(2);await listen([{url:'https://youtu.be/TEST_aaaaaa'},{url:'https://youtu.be/NOCAP_aaaaa'},{url:'https://www.instagram.com/reel/TESTVOICE12/'},{url:parse()[0]}]);
for(const y of said)console.log('SELFTEST said '+JSON.stringify([y.s,y.why||y.how,y.lang,y.text,y.chk]));setTimeout(()=>tab(1),12000)},1500);
/* 진행 */""")
