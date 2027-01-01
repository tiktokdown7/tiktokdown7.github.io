import json,urllib.request,base64
def use():
    try: print('usage',urllib.request.urlopen(urllib.request.Request('https://douyin-down7.vanillas2ky7.workers.dev/usage',headers={'User-Agent':'ilgwal-test'}),timeout=30).read().decode())
    except urllib.error.HTTPError as e: print('usage',e.code,e.read().decode()[:300])
use()
for path,body in [('read',{'image':base64.b64encode(open('x.jpg','rb').read()).decode(),'n':1})]:
    try: print(path,urllib.request.urlopen(urllib.request.Request('https://douyin-down7.vanillas2ky7.workers.dev/'+path,data=json.dumps(body).encode(),headers={'User-Agent':'ilgwal-test'}),timeout=60).read().decode()[:400])
    except urllib.error.HTTPError as e: print(path,e.code,e.read().decode()[:400])
use()
