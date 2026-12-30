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
edit('app/index.html', '/* 진행 */', """setTimeout(async()=>{if(parse().length>5)return;for(const [n,ms] of [['t_qhd.mp4',0],['t_turn.mp4',0],['t_fhd.mp4',0],['t_qhd.mp4',700]])console.log('SELFTEST shrink '+n+' '+ms+' '+JSON.stringify(await call(id=>N.shrinkTest(id,n,ms))))},4000);
/* 진행 */""")
