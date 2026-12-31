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
for cfg in ('ko_kr','en_us','cmn_hans_cn'):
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
                if n==24:break
        parts=' '.join(f'-i /tmp/{i}.src' for i in range(n))
        subprocess.run(f"ffmpeg -v error -y {parts} -filter_complex concat=n={n}:v=0:a=1 -ar 16000 -ac 1 -f s16le /tmp/all.raw",shell=True,check=True)
        import array
        pcm=array.array('h',open('/tmp/all.raw','rb').read());F=320
        en=[sum(abs(x) for x in pcm[i:i+F:4])/(F/4) for i in range(0,len(pcm)-F,F)]
        cuts=[0];L=len(en)
        while L-cuts[-1]>1400:
            c=cuts[-1];cuts.append(min(range(c+700,c+1390),key=lambda i:sum(en[i-8:i+8])))
        cuts.append(L)
        def wav(x,y):
            d=pcm[x*F:y*F].tobytes();import struct
            return b'RIFF'+struct.pack('<I',36+len(d))+b'WAVEfmt '+struct.pack('<IHHIIHH',16,1,1,16000,32000,2,16)+b'data'+struct.pack('<I',len(d))+d
        A=[];B2=[]
        def ask(c,q):
            for k in range(3):
                s,b=get(W+'/speech?'+q,base64.b64encode(c))
                if s==200:return ' '.join(x['text'] for x in json.loads(b)['segments'])
                print('retry',s,b[:160]);time.sleep(2)
            return ''
        lg=cfg[:2] if cfg[:3]!='cmn' else 'zh'
        for x,y in zip(cuts,cuts[1:]):
            c=wav(x,y);A.append(ask(c,'lang='+lg));B2.append(ask(c,'vad=0&lang='+lg))
        ref=norm(' '.join(refs));sc=lambda t:round(lev(ref,norm(t))/len(ref),4)
        print('\n###',cfg,L*.02,'s chunks',len(A),'A',sc(' '.join(A)),'B',sc(' '.join(B2)))
        print('REF',' '.join(refs));print('A',' | '.join(A));print('B',' | '.join(B2))
        for m in ('gemma','oss','qwen'):
            t=time.time();o=[]
            for k in range(0,len(A),4):
                s,b=get(W+'/fix?m='+m,json.dumps({'a':'\n'.join(A[k:k+4]),'b':'\n'.join(B2[k:k+4]),'lang':lg}).encode());j=json.loads(b);o.append(j.get('text') or '')
                if s!=200 or not o[-1]:print(m,s,b[:300])
            print('==',m,sc(' '.join(o)),f'{time.time()-t:.1f}s',j.get('usage'));print(' '.join(o))
    except Exception:traceback.print_exc()
