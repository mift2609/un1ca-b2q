#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fetch pinned public SDK artifacts into a caller-owned build directory."""
from pathlib import Path
import hashlib,json,os,shutil,sys,time,urllib.error,urllib.request
root=Path(__file__).resolve().parent
dest=Path(sys.argv[1]);dest.mkdir(parents=True,exist_ok=True)
cache=Path(sys.argv[2]) if len(sys.argv)>2 else None
MAVEN_PREFIXES=('https://repo.maven.apache.org/maven2/','https://repo1.maven.org/maven2/')
MAVEN_MIRRORS=('https://repo.maven.apache.org/maven2/',
               'https://maven-central.storage-download.googleapis.com/maven2/',
               'https://repo1.maven.org/maven2/')
RETRY_CODES={429,500,502,503,504}
ATTEMPTS=int(os.environ.get('SDK_FETCH_ATTEMPTS','5'))
UA='UN1CA-CI (+https://github.com/ssch71/UN1CA)'

def urls(url):
    for p in MAVEN_PREFIXES:
        if url.startswith(p):return [m+url[len(p):] for m in MAVEN_MIRRORS]
    return [url]

def verify(path,entry):
    if not path.is_file() or path.stat().st_size!=entry['size']:return False
    with path.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()==entry['sha256']

def download(entry,target):
    tmp=target.with_name(target.name+'.part')
    last=None
    for attempt in range(ATTEMPTS):
        wait=0;retryable=False
        for url in urls(entry['url']):
            tmp.unlink(missing_ok=True)
            try:
                req=urllib.request.Request(url,headers={'User-Agent':UA})
                with urllib.request.urlopen(req,timeout=120) as src,tmp.open('xb') as dst:
                    shutil.copyfileobj(src,dst,1024*1024)
                if verify(tmp,entry):tmp.replace(target);return
                last='integrity mismatch from '+url;retryable=True
            except urllib.error.HTTPError as e:
                last='%s: %s'%(url,e)
                if e.code in RETRY_CODES:
                    retryable=True
                    try:wait=max(wait,int(e.headers.get('Retry-After') or 0))
                    except ValueError:pass
            except (urllib.error.URLError,TimeoutError,OSError) as e:
                last='%s: %s'%(url,e);retryable=True
        tmp.unlink(missing_ok=True)
        if not retryable or attempt+1>=ATTEMPTS:break
        delay=min(max(wait,5*2**attempt),120)
        print('  retry %d/%d for %s in %ds (%s)'%(attempt+1,ATTEMPTS-1,entry['file'],delay,last),file=sys.stderr)
        time.sleep(delay)
    raise SystemExit('SDK artifact download failed: %s (%s): %s'%(entry['file'],entry['url'],last))

for entry in json.loads((root/'runtime-lock.json').read_text()):
    target=dest/entry['file']
    if not target.exists():
        candidates=[] if cache is None else [cache/entry['file'],cache/'deps'/entry['file'],cache/'libs'/entry['file']]
        source=next((p for p in candidates if verify(p,entry)),None)
        if source:shutil.copy2(source,target)
        else:
            download(entry,target)
            if cache is not None:
                try:cache.mkdir(parents=True,exist_ok=True);shutil.copy2(target,cache/entry['file'])
                except OSError:pass
    if not verify(target,entry):raise SystemExit('SDK artifact integrity failure: '+entry['file'])
print('Pinned runtime artifacts verified')
