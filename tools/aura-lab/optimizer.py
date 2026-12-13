"""PC controller for Android per-package compatibility scaling."""
import re,json,hashlib,os
from pathlib import Path
import aura
BASE=Path(__file__).resolve().parent
INV='DOWNSCALED_INVERSE'
FACTORS={f'{100/i:.2f}×':f'DOWNSCALE_{i}' for i in range(90,49,-5)}
ALL=[INV,'DOWNSCALED']+[f'DOWNSCALE_{i}' for i in range(90,29,-5)]
def parse(dump,pkg):
    rows={}
    for line in dump.splitlines():
        hit=re.search(r'\bname=(DOWNSCALE\w*)[;)]',line)
        if not hit or hit[1] not in ALL:continue
        name=hit[1]
        if name in rows:raise ValueError('중복 항목 '+name)
        values=re.search(r'packageOverrides=\{([^}]*)\}',line)
        key=r'(?:^|,\s*)'+re.escape(pkg)+r'=(true|false)(?=,|$)'
        m=re.search(key,values[1]) if values else None
        if not m and re.search(r'[{,]\s*'+re.escape(pkg)+'=',line):
            raise ValueError('미평가된 기존 설정 '+name)
        rows[name]=m[1] if m else None
    if set(rows)!=set(ALL):raise ValueError('platform_compat 형식을 확인할 수 없어 변경 중단')
    return {k:v for k,v in rows.items() if v}
def store(path,data):
    path.parent.mkdir(exist_ok=True,parents=True)
    tmp=path.with_suffix('.tmp')
    tmp.write_text(json.dumps(data,indent=2),encoding='utf8');os.replace(tmp,path)
def change(read,write,path,want):
    actual=read()
    prior=json.loads(path.read_text()) if path.exists() else {'last':{}}
    if actual!=prior['last'] and actual!=prior.get('pending'):
        raise ValueError('기존 또는 외부 설정 발견. 변경하지 않음 '+str(actual))
    if want and want not in FACTORS.values(): raise ValueError(want)
    desired={INV:'true',want:'true'} if want else {}
    state=actual.copy()
    def transition(goal):
        for k in [INV]+ALL[2:]+[INV]:
            if k==INV and k in goal and any(state.get(x)!=goal.get(x) for x in ALL[2:]):continue
            if state.get(k)==goal.get(k):continue
            pending=state.copy()
            if k in goal:pending[k]='true'
            else:pending.pop(k,None)
            store(path,dict(last=state,pending=pending))
            write('enable' if k in goal else 'reset',k)
            state.clear();state.update(read())
            if state!=pending:raise RuntimeError('적용값 불일치 '+str(state))
            store(path,dict(last=state))
    try:transition(desired)
    except Exception as exc:
        current=read()
        saved=json.loads(path.read_text())
        if current not in (saved['last'],saved.get('pending')):raise RuntimeError('외부 변경 감지. 수동 확인 '+str(path)) from exc
        state.clear();state.update(current)
        transition(actual)
        store(path,dict(last=state))
        raise RuntimeError('실패 후 이전 상태 확인 '+str(exc)) from exc
    store(path,dict(last=state))
    return state

class Device:
    def __init__(self,serial=None):
        self.s=aura.target(serial)
        serial=self.shell('getprop','ro.serialno')
        if not serial or serial=='unknown':serial=self.s
        self.root=BASE/'profiles'/hashlib.sha256(serial.encode()).hexdigest()[:16]
    def shell(self,*cmd):
        return aura.adb('-s',self.s,'shell',*cmd,timeout=35)
    def apps(self):
        rows=self.shell('cmd','package','query-activities','--brief','--components','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER')
        return sorted(set(re.findall(r'(?m)^([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/',rows))-{'local.aura.flat'})
    def read(self,pkg):return parse(self.shell('dumpsys','platform_compat'),pkg)
    def apply(self,pkg,scale):
        if pkg not in self.apps():raise ValueError('실행 가능한 패키지를 선택하세요.')
        def write(op,name):
            if aura.target(self.s)!=self.s:raise RuntimeError('device')
            reply=self.shell('am','compat',op,name,pkg)
            if re.search('exception|error|denied|unknown|not allowed',reply,re.I):raise RuntimeError(reply[:240])
        return change(lambda:self.read(pkg),write,self.root/(pkg+'.json'),scale)
    def evidence(self,pkg):
        if pkg not in self.apps():raise ValueError('앱 선택 필요')
        import datetime
        rows=[]
        for service in ['window','SurfaceFlinger']:
            lines=self.shell('dumpsys',service).splitlines()
            rows.append('## '+service)
            for i,line in enumerate(lines):
                if pkg in line:
                    rows.append(line.strip()[:320])
                    rows.extend(x.strip()[:320] for x in lines[i+1:i+40] if re.search(r'bufferSize|activeBuffer|mGlobalScale|mCompatScale|mOverrideScale|mFrame=|mRequestedWidth|sourceCrop',x,re.I))
        dest=self.root/(pkg+datetime.datetime.now().strftime('-%Y%m%d-%H%M%S.txt'))
        dest.parent.mkdir(parents=True,exist_ok=True)
        dest.write_text('\n'.join(rows),encoding='utf8')
        return dest
    def display(self):
        lines=self.shell('dumpsys','display').splitlines()
        ids=set()
        for line in lines:
            if 'AuraFlat' in line and 'local.aura.flat' in line and 'VIRTUAL' in line:
                m=re.search(r'displayId[= :]+(\d+)',line)
                if m and int(m[1])>0:ids.add(m[1])
        if len(ids)!=1:raise ValueError('활성 AuraFlat 가상 화면을 하나만 확인할 수 있어야 합니다.')
        return ids.pop()
    def launch(self,pkg):
        if pkg not in self.apps():raise ValueError('실행 가능한 앱을 선택하세요.')
        return self.shell('am','start','--display',self.display(),'-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-p',pkg)
    def send(self,event,*args):
        return self.shell('input','-d',self.display(),event,*map(str,args))

def gui():
    import tkinter as tk
    from tkinter import ttk,messagebox
    root=tk.Tk();root.title('Aura  /  앱 프로필');root.geometry('735x625')
    box=ttk.Frame(root,padding=20);box.pack(fill='both',expand=True)
    log=tk.Text(box,height=7,wrap='word')
    def run(fn):
        try:result=fn()
        except Exception as e:messagebox.showerror('작업 중단',str(e)[:800]);return
        if result is not None:log.insert('end',str(result)+'\n');log.see('end')
    def btn(row,name,fn):ttk.Button(row,text=name,command=lambda:run(fn)).pack(side='left',padx=3)
    def bar():
        r=ttk.Frame(box);r.pack(fill='x',pady=7);return r
    def connect():
        nonlocal dev
        dev=Device();items=dev.apps();app['values']=items;app.set('')
        return f'axrpuck 연결 · 실행 앱 {len(items)}개'
    dev=None
    def device():
        if dev is None:raise ValueError('먼저 퍽 연결을 누르세요.')
        return dev
    def apply(reset=False):
        p=app.get()
        if not p:raise ValueError('앱을 선택하세요.')
        if messagebox.askokcancel('적용 확인',p+' 앱이 종료될 수 있습니다. 저장하지 않은 작업을 확인하세요.'):
            return p+' '+str(device().apply(p,None if reset else FACTORS[scale.get()]))
    ttk.Label(box,text='AURA    /    앱별 렌더링',font=('Malgun Gothic',17,'bold')).pack(anchor='w')
    row=bar();btn(row,'퍽 연결',connect)
    app=ttk.Combobox(row,width=40,state='readonly');app.pack(side='left',padx=6)
    scale=ttk.Combobox(row,values=list(FACTORS),width=7,state='readonly');scale.current(2);scale.pack(side='left')
    row=bar();btn(row,'현재값',lambda:device().read(app.get()));btn(row,'배율 적용',apply);btn(row,'원복',lambda:apply(True));btn(row,'버퍼 단서 저장',lambda:device().evidence(app.get()))
    ttk.Separator(box).pack(fill='x',pady=6)
    ttk.Label(box,text='Aura Flat   ·   가상 화면 터치패드',font=('Malgun Gothic',12,'bold')).pack(anchor='w')
    row=bar()
    def install():
        if messagebox.askyesno('APK','디버그 APK를 퍽에 설치하거나 업데이트할까요?'):
            return aura.adb('-s',device().s,'install','-r',str(BASE/'AuraFlat.apk'),timeout=90)
    btn(row,'APK 설치',install);btn(row,'Flat 열기',lambda:device().shell('am','start','-n','local.aura.flat/.Main'))
    btn(row,'창에 앱 실행',lambda:device().launch(app.get()));btn(row,'뒤로',lambda:device().send('keyevent','4'))
    ttk.Label(row,text=' 가상 화면 가로 px ').pack(side='left')
    width=ttk.Combobox(row,values=(1920,2400,2560,2880,3840),state='readonly',width=7);width.current(0);width.pack(side='left')
    pad=tk.Canvas(box,width=256,height=160,bg='#102133',highlightthickness=0);pad.pack()
    pad.create_text(128,80,text='클릭 또는 드래그',fill='#ace9dd')
    def pos(e):return [min(n-1,max(0,v*int(width.get())//256)) for v,n in zip((e.x,e.y),(int(width.get()),int(width.get())*5//8))]
    def down(e):pad.start=pos(e)
    def up(e):
        p=pos(e);s=pad.start
        return device().send('tap',*p) if max(abs(a-b) for a,b in zip(p,s))<25 else device().send('swipe',*s,*p,350)
    pad.bind('<Button-1>',down);pad.bind('<ButtonRelease-1>',lambda e:run(lambda:up(e)))
    log.pack(fill='both',expand=True,pady=8)
    log.insert('end','실기 검증 전 · 프로필은 PC에 저장하고 Android 호환성 설정으로 적용합니다.\n')
    root.mainloop()
if __name__=='__main__':gui()
