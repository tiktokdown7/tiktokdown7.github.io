"""시험용 앱만 바꾼다: 내장 화면을 쓰고, 페이지 읽기와 영상 주소 잡기를 내장 페이지로 확인한다."""
import shutil
def edit(p, a, b):
    s = open(p, encoding='utf8').read(); assert s.count(a) == 1, (p, s.count(a), a)
    open(p, 'w', encoding='utf8').write(s.replace(a, b))
J = 'android/src/io/github/tiktokdown7/app/MainActivity.java'
edit(J, 'web.loadUrl(HOME)', 'web.loadUrl(LOCAL)')
edit(J, r'|tiktokv)\\.com/', r'|tiktokv)\\.com(?:\\.invalid)?/')
shutil.copy('android/test/page.html', 'app/page.html')
edit('android/build.sh', 'cp ../app/index.html build/assets/', 'cp ../app/index.html ../app/page.html build/assets/')
edit('app/index.html', '/* 주소 찾기 */', '''setTimeout(async()=>{const P='file:///android_asset/page.html';
let r=await call(id=>N.page3(id,P,false,9000,'playAddr',false));console.log('SELFTEST page '+JSON.stringify([r.title,(r.body||'').length,r.media]));
r=await call(id=>N.page3(id,P,true,9000,'x',true));console.log('SELFTEST play '+JSON.stringify([(r.ua||'').slice(0,40),r.media]))},1500);
/* 주소 찾기 */''')
