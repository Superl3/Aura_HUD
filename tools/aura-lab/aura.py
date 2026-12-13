"""Local AURA diagnostics. No device writes or video upload."""
import argparse, subprocess, re, json, datetime, pathlib, concurrent.futures
P=pathlib.Path
def adb(*args,timeout=15):
    r=subprocess.run(['adb',*args],capture_output=True,timeout=timeout,encoding='utf8',errors='replace')
    if r.returncode: raise RuntimeError(r.stderr or r.stdout)
    return r.stdout.strip()
def target(serial):
    rows=[l.split() for l in adb('devices','-l').splitlines() if 'device:axrpuck' in l.split() and len(l.split())>1 and l.split()[1]=='device']
    ids=[l[0] for l in rows if not serial or serial==l[0]]
    if len(ids)!=1: raise RuntimeError('Exactly one authorized device:axrpuck required. Check adb devices -l or use --serial.')
    s=ids[0]
    if adb('-s',s,'shell','getprop','ro.product.device')!='axrpuck': raise RuntimeError('Unexpected device')
    return s
def save(path,data):
    path.write_text(json.dumps(data,indent=2,ensure_ascii=False),encoding='utf8')
def snapshot(shell,extra=None):
    jobs={k:['dumpsys','-t','8',k] for k in ['cpm','display','media.camera','media_projection','SurfaceFlinger','media.codec']}
    jobs['layers']=['dumpsys','SurfaceFlinger','--list']
    jobs['window-displays']=['dumpsys','-t','8','window','displays']
    jobs['properties']=['getprop']
    jobs['services']=['dumpsys','-l']
    jobs['xr-config']=['cat','/vendor/etc/xr/niobe_device_config.json']
    jobs['policy']=['cat','/product/etc/xr/runtime_policy_config.json']
    jobs.update(extra or {})
    pat=r'compatScale|globalScale|activeBuffer|bufferSize|thermal status|temperature:|level:|janky frames|total frames|percentile|android.software.xr|vulkan|compositor frames|gpu time|refreshRate|client package|package name|active clients|device [0-9]|physicalcamera|camera|capture|cropp?|cast\b|mirror|virtualdisplay|virtual display|projection|recorder|screenrecord|recording|passthrough|fov|viewport|frustum|zoom|stabiliz|spaceflinger|\bcpm\b|xr[._-]|\.xr\b|surfaceflinger|gemini|googlequicksearchbox|bard|encoder|output size|active array|stream [0-9]|\d{3,5}\s*x\s*\d{3,5}'
    def read(k):
        try:
            t=shell(*jobs[k])
            if not t or re.search('Permission Denial|Permission denied|not found|timed out|no such file|Can.t find service',t,re.I):
                return k,['UNAVAILABLE '+t[:180]]
            if k in ('policy','xr-config'):
                try:t=json.dumps(json.loads(t),indent=2)
                except ValueError:pass
            rows=t.splitlines()
            hits={i for i,x in enumerate(rows) if re.search(pat,x,re.I)}
            if k in ('media.camera','cpm','media_projection','display','policy','xr-config'):
                hits={i+j for i in hits for j in (-1,0,1) if 0<=i+j<len(rows)}
            return k,[rows[i].strip()[:500] for i in sorted(hits) if rows[i].strip()]
        except Exception as e:return k,['ERROR '+str(e)[:180]]
    with concurrent.futures.ThreadPoolExecutor(4) as ex:
        return dict(ex.map(read,jobs))

def scan(a):
    s=target(a.serial)
    root=P(a.out)/datetime.datetime.now().strftime('%Y%m%d-%H%M%S')
    root.mkdir(parents=True)
    def shell(*args):return adb('-s',s,'shell',*args)
    save(root/'device.json',{k:shell('getprop',k) for k in ('ro.product.device','ro.build.fingerprint','ro.build.version.sdk')})
    print(root.resolve())

    for name,msg in [('idle','대기 · 녹화 및 Gemini 종료'),('record','기본 화면 녹화만 시작'),('after','녹화 종료 후 대기'),('live','Gemini Live 음성만 시작'),('view','Gemini 시야 공유 켜기 · 디밍 끄기'),('end','공유와 Live 종료')]:
        input(msg+' 후 5초 기다리고 Enter > ')
        if target(s)!=s:raise RuntimeError('Disconnected')
        d=snapshot(shell)
        save(root/(name+'.json'),d)

        print('Saved',name,'unavailable:',[k for k,v in d.items() if v and v[0].startswith(('ERROR','UNAVAILABLE'))])
    compare(root)
def compare(root):
    def get(name):return json.loads((root/(name+'.json')).read_text(encoding='utf8'))
    def lines(data):return {k+' | '+x for k,v in data.items() for x in v}
    i,r,a,l,v,e=[lines(get(n)) for n in 'idle record after live view end'.split()]
    rec=r-(i|a); view=v-(l|e)
    groups={'COMMON candidates':rec&view,'RECORD candidates':rec-view,'VIEW candidates':view-rec,'LIVE incl. voice':l-a,'Removed on record':i-r,'Removed on view':l-v}
    (root/'diff.txt').write_text('\n'.join('\n## '+k+'\n'+'\n'.join(sorted(w)) for k,w in groups.items()),encoding='utf8')
    print(root/'diff.txt')
def board():
    import cv2 as c,numpy as np
    b=np.full((1080,1920),255,np.uint8)
    for i in range(60):
        y,x=divmod(i,10); y=y*180+22;x=x*192+28
        b[y:y+136,x:x+136]=c.aruco.generateImageMarker(c.aruco.getPredefinedDictionary(c.aruco.DICT_5X5_100),i,136)
        c.putText(b,str(i),(x+46,y+17+136),c.FONT_HERSHEY_SIMPLEX,.54,0,1,c.LINE_AA)
    return b
def frame(path,sec):
    import cv2 as c,numpy as np
    if P(path).suffix.lower() in ['.jpg','.jpeg','.png','.webp']: im=c.imdecode(np.fromfile(path,dtype=np.uint8),1)
    else:
        cap=c.VideoCapture(str(path)); cap.set(c.CAP_PROP_POS_MSEC,sec*1000); ok,im=cap.read();cap.release()
    if im is None:raise ValueError('Cannot read frame '+str(path))
    return im
def measure(ref,test,out):
    import cv2 as c,numpy as np
    det=c.aruco.ArucoDetector(c.aruco.getPredefinedDictionary(c.aruco.DICT_5X5_100))
    def points(im):
        corners,ids,_=det.detectMarkers(im)
        return {} if ids is None else {int(i):x.reshape(4,2).mean(0) for i,x in zip(ids.flatten(),corners)}
    a,b=points(ref),points(test); common=sorted(a.keys()&b.keys())
    if len(common)<9: raise ValueError('Need >=9 common markers')
    h,w=ref.shape[:2]; H,W=test.shape[:2]
    x,y=[np.float32([d[i] for i in common]) for d in (b,a)]
    mat,mask=c.estimateAffine2D(x,y,ransacReprojThreshold=max(3,w*.004))
    if mat is None: raise ValueError('Alignment failed')
    keep=mask.ravel()==1
    if keep.sum()<9 or keep.mean()<.75 or min(np.ptp(x[keep],axis=0)/[W,H])<.45 or np.linalg.det(mat[:,:2])<=0:raise ValueError('Weak fit. Check pose, coverage and orientation.')
    quad=c.transform(np.float32([[[0,0],[W,0],[W,H],[0,H]]]),mat)[0]
    err=np.linalg.norm(c.transform(x[None],mat)[0]-y,axis=1)
    data=dict(reference_wh=[w,h],test_wh=[W,H],common=len(common),inliers=int(keep.sum()),median_px=float(np.median(err)),width_ratio=float(np.linalg.norm(quad[1]-quad[0])/w),height_ratio=float(np.linalg.norm(quad[2]-quad[1])/h),area_ratio=float(c.contourArea(quad)/(w*h)),corners_in_reference=quad.tolist())
    out.mkdir(exist_ok=True,parents=True)
    c.polylines(ref,[np.int32(quad)],True,(0,70,255),4)
    c.imencode('.png',ref)[1].tofile(out/'coverage.png');save(out/'coverage.json',data);print(data)
    return data
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('mode',choices=['scan','compare','board','measure']);p.add_argument('--serial');p.add_argument('--out',default='results');p.add_argument('--ref');p.add_argument('--test');p.add_argument('--ref-sec',type=float,default=2);p.add_argument('--sec',type=float,default=2);a=p.parse_args()
    if a.mode=='scan':scan(a)
    elif a.mode=='compare':compare(P(a.out))
    elif a.mode=='board':
        import cv2
        cv2.imwrite('board.png',board())
    else:measure(frame(a.ref,a.ref_sec),frame(a.test,a.sec),P(a.out))
