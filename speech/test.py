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
        import tarfile,io
        B='https://huggingface.co/datasets/google/fleurs/resolve/main/data/'+cfg+'/'
        tsv={l.split('\t')[1]:l.split('\t')[2] for l in get(B+'test.tsv')[1].decode().splitlines() if l.count('\t')>2}
        refs=[];n=0;seen=set()
        with urllib.request.urlopen(urllib.request.Request(B+'audio/test.tar.gz',headers={'User-Agent':'ilgwal-test'}),timeout=120) as x:
            T=tarfile.open(fileobj=x,mode='r|gz')
            for m in T:
                f=m.name.split('/')[-1]
                if f not in tsv or tsv[f] in seen:continue
                open(f'/tmp/{n}.src','wb').write(T.extractfile(m).read());seen.add(tsv[f]);refs.append(tsv[f]);n+=1
                if n==15:break
        E=N=0
        for k in range(0,n,5):
            part=[i for i in range(k,min(n,k+5))]
            f=' '.join(f'-i /tmp/{i}.src' for i in part)
            subprocess.run(f"ffmpeg -v error -y {f} -filter_complex concat=n={len(part)}:v=0:a=1 -t 88 -ar 16000 -ac 1 -c:a pcm_s16le /tmp/c.wav",shell=True,check=True)
            w=open('/tmp/c.wav','rb').read();t=time.time();s,b=get(W+'/speech',base64.b64encode(w));dt=time.time()-t
            if s!=200:print(cfg,'HTTP',s,b[:300]);continue
            j=json.loads(b);ref=' '.join(refs[i] for i in part);hyp=' '.join(x['text'] for x in j['segments']);a,c=norm(ref),norm(hyp);e=lev(a,c);E+=e;N+=len(a)
            print(f"\n## {cfg} {len(w)/32000:.0f}s in {dt:.1f}s lang={j['lang']} {j.get('sure')} CER={e/len(a):.3f}\nREF {ref}\nHYP {hyp}\n",[(x['p'],x['n']) for x in j['segments']])
        print('TOTAL',cfg,round(E/max(1,N),4))
    except Exception:traceback.print_exc()
