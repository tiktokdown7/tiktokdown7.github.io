import json,urllib.request,urllib.parse,subprocess,base64,re,unicodedata,time,traceback
W='https://douyin-down7.vanillas2ky7.workers.dev'
def get(u,data=None,h={}):
    r=urllib.request.Request(u,data=data,headers={'User-Agent':'ilgwal-test',**h})
    try:
        with urllib.request.urlopen(r,timeout=120) as x:return x.status,x.read()
    except urllib.error.HTTPError as e:return e.code,e.read()
norm=lambda t:''.join(c for c in unicodedata.normalize('NFKC',t).lower() if unicodedata.category(c)[0] in 'LN')
def lev(a,b):
    p=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        q=[i]
        for j,y in enumerate(b,1):q.append(min(p[j]+1,q[-1]+1,p[j-1]+(x!=y)))
        p=q
    return p[-1]
for cfg in ('ko_kr','en_us','cmn_hans_cn','ja_jp'):
    try:
        s,b=get('https://datasets-server.huggingface.co/rows?'+urllib.parse.urlencode(dict(dataset='google/fleurs',config=cfg,split='test',offset=0,length=24)))
        if s!=200:print(cfg,s,b[:300]);continue
        rows=[r['row'] for r in json.loads(b)['rows']];refs=[];n=0;seen=set()
        for r in rows:
            if r['transcription'] in seen:continue
            seen.add(r['transcription']);open(f'/tmp/{n}.src','wb').write(get(r['audio'][0]['src'])[1]);refs.append(r.get('raw_transcription') or r['transcription']);n+=1
            if n==9:break
        E=N=0
        for k in range(0,n,3):
            part=[i for i in range(k,min(n,k+3))]
            f=' '.join(f'-i /tmp/{i}.src' for i in part)
            subprocess.run(f"ffmpeg -v error -y {f} -filter_complex concat=n={len(part)}:v=0:a=1 -t 60 -ar 16000 -ac 1 -c:a pcm_s16le /tmp/c.wav",shell=True,check=True)
            w=open('/tmp/c.wav','rb').read();t=time.time();s,b=get(W+'/speech',base64.b64encode(w));dt=time.time()-t
            if s!=200:print(cfg,'HTTP',s,b[:300]);continue
            j=json.loads(b);ref=' '.join(refs[i] for i in part);hyp=' '.join(x['text'] for x in j['segments']);a,c=norm(ref),norm(hyp);e=lev(a,c);E+=e;N+=len(a)
            print(f"\n## {cfg} {len(w)/32000:.0f}s in {dt:.1f}s lang={j['lang']} {j.get('sure')} CER={e/len(a):.3f}\nREF {ref}\nHYP {hyp}\n",[(x['p'],x['n']) for x in j['segments']])
        print('TOTAL',cfg,round(E/max(1,N),4))
    except Exception:traceback.print_exc()
