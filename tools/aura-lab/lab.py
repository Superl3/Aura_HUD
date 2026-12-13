"""Run from this directory. No changes except the explicit scale experiment."""
import argparse
import datetime
import json
import re
import statistics
import time
from pathlib import Path

import aura
from optimizer import Device, FACTORS, INV

EXTRA = {
    'thermal': ['dumpsys', 'thermalservice'],
    'battery': ['dumpsys', 'battery'],
    'features': ['pm', 'list', 'features'],
    'window-state': ['dumpsys', 'window', 'windows'],
}
GUARD = {'local.aura.flat', 'io.github.superl3.aurahud', 'com.android.systemui',
         'com.android.settings', 'com.google.android.googlequicksearchbox'}

def window_rows(text,pkg):
    # Keep multiple windows separate, never borrow a size from an adjacent window.
    for section in re.split(r'(?m)^\s*Window #\d+ Window\{',text)[1:]:
        name=section.split('}',1)[0]
        if not re.search(r'(?<![\w.])'+re.escape(pkg)+r'(?=/|\s|$)',name):
            continue
        size=re.search(r'(?:mRequestedWidth=|Requested w=)(\d+)\s+(?:mRequestedHeight=|h=)(\d+)',section)
        scale=re.search(r'mGlobalScale=([\d.]+)',section)
        if size:
            yield (name.split()[-1],size[1],size[2],scale[1] if scale else '?')



def report(root, line):
    print(line, flush=True)
    with (root / 'REPORT.md').open('a', encoding='utf8') as out:
        print(line, file=out)


def metrics(d):
    def find(key, pattern):
        return next((m[1] for line in d.get(key, [])
                     if (m := re.search(pattern, line, re.I))), '-')
    return [
        find('thermal', r'thermal status\s*[:=]\s*(\d+)'),
        find('battery', r'level:\s*(\d+)'),
        find('gfx', r'Total frames rendered:\s*(\d+)'),
        find('gfx', r'Janky frames:\s*([\d.]+\s*\([\d.]+%\))'),
        find('gfx', r'95th percentile:\s*([\d.]+ms)'),
        find('cpm', r'Compositor Frames:\s*(.{1,90})').replace('|','/'),
    ]


def collect(dev, root, tag, pkg=None):
    if aura.target(dev.s) != dev.s:
        raise RuntimeError('연결 변경')
    jobs = EXTRA.copy()
    if pkg:
        jobs['gfx'] = ['dumpsys','gfxinfo',pkg]
    d = aura.snapshot(dev.shell, jobs)
    aura.save(root / (tag+'.json'), d)
    missing = [k for k,v in d.items() if not v or v[0].startswith(('ERROR','UNAVAILABLE'))]
    report(root, '| '+' | '.join([tag]+metrics(d)+[','.join(missing) or '-'])+' |')
    if pkg:
        try:
            rows=list(window_rows(dev.shell('dumpsys','window','windows'),pkg))
            with (root/'windows.tsv').open('a',encoding='utf8') as log:
                if log.tell()==0:
                    print('stage','window','requested_width','requested_height','global_scale',sep='\t',file=log)
                for row in rows or [('unknown','?','?','?')]:
                    print(tag,*row,sep='\t',file=log)
        except Exception as exc:
            (root/(tag+'-window-error.txt')).write_text(str(exc),encoding='utf8')
        evidence = dev.evidence(pkg)
        (root/(tag+'-window.txt')).write_bytes(evidence.read_bytes())
    return d


def cool(dev):
    text = dev.shell('dumpsys','thermalservice')
    m = re.search(r'thermal status\s*[:=]\s*(\d+)', text, re.I)
    if not m or int(m[1]) >= 3:
        raise RuntimeError('열 상태 미확인 또는 SEVERE 이상. 배율 실험 중지')


def sweep(dev, root, pkg, levels, wait):
    if pkg in GUARD or pkg not in dev.apps():
        raise ValueError('테스트할 일반 앱을 지정하세요.')
    if dev.read(pkg):
        raise ValueError('기존 배율 설정이 있어 중지합니다. 이 도구가 적용한 설정은 GUI에서 먼저 원복하세요.')
    cool(dev)
    def observe(tag):
        reply = dev.shell('am','start','-W','-a','android.intent.action.MAIN',
                          '-c','android.intent.category.LAUNCHER','-p',pkg)
        if not re.search(r'Status:\s*ok\b',reply,re.I) or re.search(r'Error:|Exception',reply):
            raise RuntimeError('앱 실행 실패 '+reply[:250])
        print(tag,'같은 화면을 유지하세요.',flush=True)
        time.sleep(wait)
        collect(dev,root,tag,pkg)
    observe('baseline')
    try:
        for label in levels:
            cool(dev)
            actual = dev.apply(pkg,FACTORS[label])
            if actual != {INV:'true',FACTORS[label]:'true'}:
                raise RuntimeError('배율 재조회 실패')
            aura.save(root/(label[:-1]+'-compat.json'),actual)
            observe('scale-'+label[:-1])
    finally:
        try:
            dev.apply(pkg,None)
            if dev.read(pkg):
                raise RuntimeError('교정값 남음')
        except BaseException:
            report(root,'\n**원복 미확인** 같은 퍽을 재연결하고 Start.cmd에서 해당 패키지를 원복하세요.')
            raise
        report(root,'\n호환성 설정 원복 확인. 아래는 재실행 후 측정입니다.\n')
    heading(root)
    observe('restored')


def heading(root):
    report(root,'\n| 상태 | 열 단계 | 배터리 | 앱 frames | jank | 앱 p95 | CPM 원문 | 미확인 |')
    report(root,'|---|---|---|---|---|---|---|---|')


def media(root, ref, tests, seconds):
    report(root,'\n| 파일 번호 | 초 | 폭 비율 | 높이 비율 | 면적 비율 | 중앙 오차 px |')
    report(root,'|---|---|---|---|---|---|')
    for idx, path in enumerate(tests,1):
        valid=[]
        for t in seconds:
            try:
                d=aura.measure(aura.frame(ref,t),aura.frame(path,t),root/f'clip-{idx}-{t}')
                values=[d[k] for k in ('width_ratio','height_ratio','area_ratio','median_px')]
                valid.append(values[2])
                report(root,f'| {idx} | {t} | '+' | '.join(f'{x:.4f}' for x in values)+' |')
            except Exception as err:
                report(root,f'| {idx} | {t} | 측정 실패 | - | - | {str(err)[:120]} |')
        if valid:
            report(root,f'| {idx} | 성공 {len(valid)}/{len(seconds)} | - | - | 중앙값 {statistics.median(valid):.4f} | - |')
        else:
            report(root,f'| {idx} | 유효 표본 없음 | - | - | - | - |')


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=['survey','scale','flat','media'])
    p.add_argument('--serial')
    p.add_argument('--package')
    p.add_argument('--wait',type=int,default=8,choices=range(3,61),metavar='3..60')
    p.add_argument('--levels',nargs='+',default=['1.25','1.33'],choices=[x[:-1] for x in FACTORS])
    p.add_argument('--apply-and-restore',action='store_true')
    p.add_argument('--ref')
    p.add_argument('--test',nargs='+')
    p.add_argument('--seconds',type=float,nargs='+',default=[2,4,6])
    a=p.parse_args()
    if a.mode=='scale' and not (a.package and a.apply_and_restore):
        p.error('scale requires --package and --apply-and-restore')
    if a.mode=='media' and not (a.ref and a.test):
        p.error('media requires --ref and --test')
    root=Path('results')/datetime.datetime.now().strftime('%Y%m%d-%H%M%S-%f')
    root.mkdir(parents=True)
    print(root.resolve())
    report(root,'# Aura Lab · '+a.mode)
    try:
        if a.mode=='media':
            media(root,a.ref,a.test,a.seconds)
            return
        dev=Device(a.serial)
        if a.package and a.package not in dev.apps():
            raise ValueError('런처 앱 목록에 없는 패키지')
        info={k:dev.shell('getprop',k) for k in ['ro.product.device','ro.build.version.sdk','ro.build.fingerprint']}
        info['package']=a.package
        info['wm']=[dev.shell('wm',k) for k in ['size','density']]
        aura.save(root/'device.json', info)
        report(root,'\n기기 '+info['ro.product.device']+' · API '+info['ro.build.version.sdk']+' · '+(a.package or '전체'))
        report(root,'\n빈 필드는 미확인입니다. gfxinfo는 앱 누적치이며 XR 출력 FPS와 다릅니다.')
        heading(root)
        if a.mode=='scale':
            sweep(dev,root,a.package,[x+'×' for x in a.levels],a.wait)
        elif a.mode=='survey':
            for i in range(3):
                if i:time.sleep(a.wait)
                collect(dev,root,'sample-'+str(i+1),a.package)
        else:
            for phase in ('panel-1920','panel-3840','head-1920','head-3840'):
                if input(phase+' 화면을 열고 Enter, 건너뛰려면 s > ').lower()=='s':
                    report(root,'| '+phase+' | 건너뜀 | - | - | - | - | - | - |')
                    continue
                time.sleep(a.wait)
                collect(dev,root,phase,a.package)
    except BaseException as e:
        report(root,'\n중단 · '+type(e).__name__+' '+str(e)[:300])
        raise

if __name__=='__main__':
    main()
