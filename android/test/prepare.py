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
# 유튜브: 같은 글을 손글씨 글꼴로 띄운 영상을, 흉내 낸 시청 페이지(yt.py)로 보여 준다
import os
os.makedirs('/tmp/yt', exist_ok=True); pen = open('/tmp/s.ass').read().replace('S,Noto Sans CJK KR,50,', 'S,Nanum Pen,84,'); open('/tmp/p.ass', 'w').write(pen)
subprocess.run('ffmpeg -y -v error -f lavfi -i gradients=s=720x1280:r=30:speed=0.05:c0=0x806040:c1=0x406080:c2=0xa0a090:n=3 -i app/t_voice.mp4 -map 0:v -map 1:a -vf ass=/tmp/p.ass -t 40 -c:a aac -c:v libx264 -pix_fmt yuv420p -preset ultrafast -crf 26 -g 30 -movflags +faststart /tmp/yt/v.mp4', shell=True, check=True)
edit('app/index.html', "y.key,'https://www.youtube.com/watch?v='", "y.key,'http://localhost:8000/watch?v='")
edit('app/index.html', "const v=r.value||{};", "const v=r.value||{};console.log('SELFTEST film '+Object.keys(r)+' '+(r.ko||[]).length+' parts='+r.parts+' '+JSON.stringify(v));if(r.ko)console.log('SELFTEST caps yt '+JSON.stringify(captions(r.ko).slice(0,60).map(c=>[Math.round(c.a),Math.round(c.b),c.n,c.t])));")
edit('app/index.html', "  if(last)return give({end:true,", "  if(v&&(!S.dt||Date.now()-S.dt>900)){S.dt=Date.now();(S.dbg=S.dbg||[]).push([S.dt-S.t0,+v.currentTime.toFixed(1),v.readyState,+v.paused,busy,S.ctx?S.ctx.state[0]+S.ctx.currentTime.toFixed(1):'-',S.len,v.playbackRate].join('/'))}info.dbg=S.dbg;info.ev=S.ev||0;\n  if(last)return give({end:true,")
edit('app/index.html', "s.onaudioprocess=e=>{", "s.onaudioprocess=e=>{S.ev=(S.ev||0)+1;")
edit('android/AndroidManifest.xml', 'usesCleartextTraffic="false"', 'usesCleartextTraffic="true"')
edit(J, '    @JavascriptInterface public void mute(', """    @JavascriptInterface public void voiceTest(String id, String key) { pool.execute(() -> { try {
      File f = new File(getCacheDir(), "t_voice.mp4"); try (InputStream in = getAssets().open("t_voice.mp4"); OutputStream o = new FileOutputStream(f)) { in.transferTo(o); }
      long at = System.currentTimeMillis(); JSONObject r = voice(key, f, null, null); android.util.Log.i("Voice", "parts " + r + " ms " + (System.currentTimeMillis() - at)); emit(id, r);
    } catch (Throwable e) { android.util.Log.w("Voice", e); emit(id, obj("error", msg(e))); } }); }
    @JavascriptInterface public void mute(""")
edit('app/index.html', "put({pct:got.eyes?65:86,why:'자막 확인하는 중'});", "put({pct:got.eyes?65:86,why:'자막 확인하는 중'});const te=Date.now();console.log('SELFTEST eyes +'+(Date.now()-te)+'ms '+Object.keys(eyes).map(k=>k+':'+(eyes[k].length||0)));for(const k of ['ko','zh'])if(eyes[k])console.log('SELFTEST caps '+k+' '+JSON.stringify(captions(eyes[k]).slice(0,60).map(c=>[Math.round(c.a),Math.round(c.b),Math.round(c.mid),c.h,c.n,c.t])));")
edit('app/index.html', 'got=await call(id=>N.speech(', "got=y.url.includes('TESTVOICE')?await call(id=>N.voiceTest(id,y.key)):await call(id=>N.speech(")
edit('app/index.html', "async function insta(url){\n", "async function insta(url){\n  if(url.includes('TESTVOICE'))return {author:'test',groups:[['x']]};\n")
edit('app/index.html', '/* 진행 */', """setTimeout(async()=>{if(parse().length!==1)return;tab(2);await listen([{url:'https://youtu.be/TEST_aaaaaa'},{url:parse()[0]}]);
for(const y of said)console.log('SELFTEST said '+JSON.stringify([y.s,y.why||y.how,y.lang,y.text,y.chk]));setTimeout(()=>tab(1),12000)},1500);
/* 진행 */""")

edit('app/index.html', "  const out=[];\n  for(const r of rows){\n", "  console.log('SELFTEST film sheets '+ok+'/'+all);for(const r of rows)console.log('SELFTEST film row '+JSON.stringify([Math.round(r.a),Math.round(r.b),r.gap||0,r.t,r.got]));\n  const out=[];\n  for(const r of rows){\n")

# 자막 읽기만 견줄 때(android/test/look): 밝고 흰 배경 위의 작은 흰 글자 자막. 읽은 그대로를 적어 내보낸다
if os.path.exists('android/test/look'):
    T = '매일 입는 속옷이랑 양말|매번 빨래하기 귀찮았는데|이거 하나로|삶의 질이 올라갔어요|위아래 두 개로|분리되어 있어서|따로 세탁할 수 있고|힘들게 손빨래할 필요 없이|소량의 빨래를|세탁할 수 있으니까|너무 편하더라고요|게다가 잘 지워지지|않는 생활오염도|깨끗하게 지워지면서|건조까지 되는데|정보는 나도 남겨주세요|손 씻을 때마다 벽에 닿아서|이걸 끼워보라는 거예요|찬공기를 막아 주니까|난방비도 아낄 수 있고|심지어 암막 기능까지|뚫을 필요가 없으니까|그냥 슥 빼 가면 되는데|전셋집에도 부담 없더라구요'.split('|')
    a = open('/tmp/s.ass').read().split('[Events]')[0].replace('S,Noto Sans CJK KR,50,&H00FFFFFF,&H00000000,1,4,2,40,40,300', 'S,NanumSquareRound ExtraBold,50,&H00FFFFFF,&H00101010,1,3.5,8,40,40,385') + '[Events]\nFormat: Layer, Start, End, Style, Text\n'
    a += '\n'.join(f'Dialogue: 0,{clock(i * .8)},{clock(i * .8 + .8)},S,{{\\blur1.2}}{x}' for i, x in enumerate(T)) + '\n'
    open('/tmp/l.ass', 'w').write(a); n = len(T) * .8
    box = "color=0xeef0fa:s=420x560:r=30,drawbox=x=60:y=60:w=300:h=240:color=0x555a66:t=14[b];[0:v][b]overlay=x='110+50*sin(t)':y='370+30*cos(t*0.7)':shortest=1,noise=alls=6:allf=t,ass=/tmp/l.ass[v]"
    subprocess.run(f'ffmpeg -y -v error -f lavfi -i gradients=s=720x1280:r=30:speed=0.03:c0=0xd8d5c8:c1=0xf4f5fb:c2=0xb9bcc8:n=3 -i app/t_voice.mp4 -filter_complex "{box}" -map "[v]" -map 1:a -t {n} -c:v libx264 -pix_fmt yuv420p -preset veryfast -b:v 1300k -c:a aac /tmp/l.mp4 && cp /tmp/l.mp4 app/t_voice.mp4', shell=True, check=True)
    open('/tmp/voice_ref.txt', 'w').write('|'.join(T))
    S = 'android/src/io/github/tiktokdown7/app/Screen.java'
    edit(S, 'boolean useKo = true, useZh = true;', 'boolean useKo = true, useZh = false;'); edit(S, '    if (seen < 5) return gap;', '    if (seen >= 0) return gap;')
    edit(S, '    int bw = b.getWidth()', '    android.util.Log.i("Raw", String.valueOf(kos.get(kos.length() - 1))); int bw = b.getWidth()')
    edit(S, 'if (spent > 300_000) break;', '')
    edit('app/index.html', "await listen([{url:'https://youtu.be/TEST_aaaaaa'},{url:parse()[0]}]", "await listen([{url:'https://www.instagram.com/reel/TESTVOICE12/'}]")
