import json,urllib.request,time
L=[(["심지어 암막 기능까지 있어서","심지어 안막 기능까지 있어서","심지어 안 맡기는까지 있어서"],[0]),(["뚫을 필요1아 없으니까","뚫을 필요가 없으니까"],[1]),(["난방비도 아길 수 있고","난방비도 아낄 수 있고"],[1]),(["그냥 슥 빼 가면 되는데","그냥 쓱 빼 가면 되는데"],[0]),(["전셋집에도 부담 없더라구요","전세집에도 부담 없더라고요"],[0]),(["와 2만 원대로 이게 된다구요?","와, 2만 원대로 이게 된다고요?"],[0]),(["집안이 아늑해지는데","집안이 안늑해지는데"],[0]),
(["매번 발래하기 귀찮았는데","매번 빨래하기 귀찮았는데"],[1]),(["삶의 질이음라갔어요","삶의 질이 올라갔어요"],[1]),(["분리뢰어 있어서","분리되어 있어서"],[1]),(["않는 생활오영로","않는 생활오염도"],[1]),(["게다가 잘지위지지","게다가 잘 지워지지"],[1]),(["정보는 나로 남겨주세요","정보는 나도 남겨주세요"],[1]),(["먼저 어드밴티지를 얻었지만","먼저 어드벤티즈를 얻었지만"],[0]),(["빌딩 행렬은 빅로리아","빌딩 행렬은 빅토리아"],[1]),(["냉장고 냄새 때문에","냉장고 냄세 때문에"],[0]),(["손 씻을대마다","손 씻을 때마다"],[1]),(["사촌 오빠7가 바꾸지 말고","사촌 오빠가 바꾸지 말고"],[1]),(["베이킹소다 한 컵이면","배이킹 소다 한 컵이면"],[0]),(["都会在你的卫生间用冰","都会在你的卫生间用水"],[1]),(["什么美缝也粘不牢固","什么美缝也沾不熬固"],[0])]
heard=' '.join(l[-1] for l,_ in L)
for m in 'gos':
  for rep in range(2):
    t=time.time()
    try:
      r=json.load(urllib.request.urlopen(urllib.request.Request('https://douyin-down7.vanillas2ky7.workers.dev/pick?m='+m,data=json.dumps({'heard':heard,'lines':[l for l,_ in L]}).encode(),headers={'User-Agent':'ilgwal-test'}),timeout=100))
      bad=[(L[i][0],p) for i,p in enumerate(r['pick']) if p not in L[i][1]]
      print(m,round(time.time()-t,1),'s',r.get('usage'),'wrong',len(bad),json.dumps(bad,ensure_ascii=False))
    except urllib.error.HTTPError as e: print(m,round(time.time()-t,1),e.code,e.read()[:400].decode())
