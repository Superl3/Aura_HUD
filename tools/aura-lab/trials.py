import cv2 as c,numpy as np,secrets,json,datetime
from pathlib import Path
d=Path('trials')/datetime.datetime.now().strftime('%Y%m%d-%H%M%S')
d.mkdir(parents=True)
key={}
for n in range(1,7):
    im=np.full((1080,1920,3),245,np.uint8)
    ids={}
    for name,x,y in [('L2',83,540),('L1',272,540),('C',960,540),('R1',1648,540),('R2',1837,540),('T',960,68),('B',960,1012)]:
        v=str(10+secrets.randbelow(90))
        while v in ids.values():v=str(10+secrets.randbelow(90))
        ids[name]=v
        c.rectangle(im,(x-76,y-62),(x+76,y+62),(170,90,10),4)
        c.putText(im,v,(x-59,y+32),c.FONT_HERSHEY_SIMPLEX,3,(0,0,0),6,c.LINE_AA)
    key[n]=ids
    c.imwrite(str(d/f'{n}.png'),im)
(d/'answers.json').write_text(json.dumps(key,indent=2))
print(d)
