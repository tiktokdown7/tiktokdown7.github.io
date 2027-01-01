const fs=require('fs');const s=fs.readFileSync(process.argv[2],'utf8'),a=s.indexOf('const bare='),b=s.indexOf('/* 유튜브: 영상을'),c=s.indexOf('/* 화면에 자막이 있는 영상'),d=s.indexOf('async function hear(');
const http=async(u,o)=>{const r=await fetch(u,{method:'POST',body:o.body,headers:{'User-Agent':'ilgwal-test'}});const body=await r.text();const q=JSON.parse(o.body).lines,p=JSON.parse(body);if(!p.fix)console.log('ERR',body.slice(0,300));else{console.log('   neurons',p.n);q.forEach((l,i)=>{if(p.fix[i]!==l[0])console.log('   ',l[0],'->',p.fix[i],allow(l,p.fix[i])?'':'  (안 받음)')})}return {body}};
const {allow,screenOnly,dotted,lines,bare}=new Function('http','RELAY',s.slice(a,b)+s.slice(c,d)+';return {allow,screenOnly,dotted,lines,bare}')(http,'https://douyin-down7.vanillas2ky7.workers.dev');
function film(rows,step=400){const f=[];const end=rows[rows.length-1][1];for(let t=0;t<end;t+=step){const l=[t,[700,80,90,20,80,'광고'],[380,540,240,22,70,'HOMESTORY']];rows.forEach(([x,y,...r],i)=>{if(t>=x&&t<y){const n=Math.floor((t-x)/step);l.push([200,300,600,40,85,r[n%r.length]])}});f.push(l)}return f}
const seg=l=>l.map(([start,end,text])=>({start,end,text}));
(async()=>{
 const R=JSON.parse(fs.readFileSync('raw1.json','utf8'));{const o=await screenOnly({ko:R.f});const A=bare(o.text),B=bare(R.ref.join(''));let p=[...B].map((_,i)=>i+1);p.unshift(0);[...A].forEach((x,i)=>{const q=[i+1];[...B].forEach((y,j)=>q[j+1]=Math.min(p[j+1]+1,q[j]+1,p[j]+(x!==y)));p=q});console.log('실제 읽기 자료\n'+o.text+'\n틀린 글자',p[B.length],'/',B.length)}
 // 커튼 영상: 화면 글을 그대로 적은 정답
 const T=['와 2만 원대로 이게 된다구요?','현관에 중문 하나','설치하려면 100만 원은 훌쩍 넘는데','이건 2만 원대로','공간을 깔끔하게 분리할 수 있어요','찬공기를 막아 주니까','난방비도 아낄 수 있고','심지어 암막 기능까지 있어서','집안이 아늑해지는데','벽에 구멍을','뚫을 필요가 없으니까','전셋집에도 부담 없더라구요','이사 갈 때는','그냥 슥 빼 가면 되는데','댓글에 "나도" 남겨 주세요'];
 const bad={6:['난방비도 아길 수 있고'],7:['심지어 암막 기능까지 있어서','심지어 안막 기능까지 있어서'],10:['뚫을 필요1아 없으니까','뚫을 필요1아 없으니'],12:['이사 갈 때는']};
 let t=0;const rows=T.map((x,i)=>{const d=i===12?400:Math.max(900,x.length*130),r=[t,t+d,...(bad[i]||[x])];t+=d;return r});
 const h=seg([[0,8,'와 2만 원대로 이게 된다고요? 현관에 중문 하나 설치하려면 100만 원은 훌쩍 넘는데 이건 2만 원대로 공간을 깔끔하게 분리할 수 있어요.'],[8,16,'찬공기를 막아주니까 난방비도 아낄 수 있고 심지어 안 막 기능까지 있어서 집안이 아늑해지는데 벽에 구멍을 뚫을 필요가 없으니까 전세집에도 부담 없더라고요.'],[16,t/1000,'이사 갈 때는 그냥 쓱 빼가면 되는데 댓글에 나도 남겨주세요.']]);
 const go=async(name,h,f,want)=>{const o=await screenOnly({ko:f});if(!o)return console.log(name,'자막 없음으로 봄');console.log(name+'\n'+o.text);const A=bare(o.text),B=bare(want);let p=[...B].map((_,i)=>i+1);p.unshift(0);[...A].forEach((x,i)=>{const q=[i+1];[...B].forEach((y,j)=>q[j+1]=Math.min(p[j+1]+1,q[j]+1,p[j]+(x!==y)));p=q});console.log('틀린 글자',p[B.length],'/',B.length)};
 await go('커튼',h,film(rows),T.join(' '));await go('커튼, 이사 자막을 통째로 놓침',h,film(rows.filter((_,i)=>i!==12)),T.join(' '));
 const U=['매일 입는 속옷이랑 양말','매번 빨래하기 귀찮았는데','이거하나로','삶의 질이올라갔어요.','위아래두개로','분리되어 있어서','속옷이랑 양말을','따로 세탁할수 있고','게다가 잘지워지지','않는 생활오염도','깨끗하게 지워지면서','건조까지 되는데','정보는 나도 남겨주세요'],W={1:'매번 발래하기 귀찮았는데',2:'이게하나로',3:'삶의 질이음라갔어요.',5:'분리뢰어있어서',8:'게다가 잘지위지지',9:'않는 생활오영로',10:'깨끗하게 지위지면서',12:'정보는 나로 남겨주세요'};
 t=0;const r2=U.map((x,i)=>{const d=Math.max(900,x.length*130),r=[t,t+d,W[i]||x];t+=d;return r});
 await go('세탁기',seg([[0,6,'매일 입는 속옷이랑 양말 매번 빨래하기 귀찮았는데 이거 하나로 삶의 질이 올라갔어요.'],[6,11,'위아래 두 개로 분리되어 있어서 양말을 속옷이랑 양말을 따로 세탁할 수 있고'],[11,t/1000,'게다가 잘 지워지지 않는 생활오염도 깨끗하게 지워지면서 건조까지 되는데 정보는 나도 남겨주세요.']]),film(r2),U.join(' '));
 // 잘못 읽은 적이 없는 자막은 그대로 두는가, 처음 보는 오류는 고치는가
 const X=['저희집 수도꼭지가 너무 짧아서','손 씻을때마다','세면대 벽에 손이 다 닿았거든요','근데 인테리어 하는 사촌 오빠가','바꾸지 말고 이걸 끼워보라는 거예요!!','야 이걸로 된다고?','했는데 원래 수도꼭지에','돌려 끼우기만 했더니','이게 대박인게','팔처럼 원하는 방향으로 꺾여서','물이 손 앞까지 쭉 나오는 거 있죠..','심지어 위로 꺾으면 양치할때 컵도 필요 없는데?'],Y={1:'손 씻을대마다',3:'근데 인테리어 하는 사촌 오빠7가',4:'바꾸지 말고 이걸 끼위보라는 거예요!!',7:'돌려 끼우7만 했더니',8:'이게 대박인계',9:'팔처럼 원하는 방항으로 꺾여서'};
 t=0;const r3=X.map((x,i)=>{const d=Math.max(900,x.length*130),r=[t,t+d,Y[i]||x];t+=d;return r});await go('수도꼭지',null,film(r3),X.join(' '));
 const Z=['오늘의 할인 정보','무료배송 이벤트'];await go('자막이 드문 영상',null,film([[0,2000,Z[0]],[9000,11000,Z[1]],[30000,30400,'끝']]),Z.join(''));
})();
