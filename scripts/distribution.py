"""Entrega única. A fase anterior à janela é somente leitura."""
import concurrent.futures as workers
import hashlib, json, os, pathlib, re, subprocess, tempfile, time, urllib.request
from pathlib import Path

OPEN = 1797159600  # 2026-12-13 11:00 UTC
ORIGIN = 'https://lume-music-enq.pages.dev/'
EXPECTED = '88afc5db036afaf22f666eeda2c7c96897643a2eccf918ae76a2b003914f6a53'
REPO = 'Drill23/lume-music'
def check(condition, message):
    if not condition:
        raise RuntimeError(message)

def run(*args):
    return subprocess.check_output(args, text=True).strip()

def api(*args):
    return json.loads(run('gh', 'api', *args))

def download(name, digest):
    check(re.fullmatch(r'(?:[\w-]+/)?[\w.-]+', name) and '..' not in name, 'Caminho inválido')
    for attempt in range(4):
        try:
            req = urllib.request.Request(ORIGIN + name, headers={'User-Agent': 'Lume-Distribution', 'Accept-Encoding': 'identity'})
            with urllib.request.urlopen(req, timeout=55) as res:
                check(res.url.startswith(ORIGIN) and res.status == 200, 'Origem inválida')
                data = res.read(25 * 1024 * 1024)
                check(hashlib.sha256(data).hexdigest() == digest, 'SHA-256 inválido em ' + name)
                return data
        except Exception:
            if attempt == 3:
                raise
            time.sleep(4 * (1 + attempt))

def load_plan():
    plan = json.loads(download('release/info.json', EXPECTED))
    check(re.fullmatch(r'v\d+\.\d+\.\d+', plan['tag']) and re.fullmatch(r'v\d+\.\d+\.\d+',plan['prior']), 'Tag inválida')
    check(re.fullmatch('[a-f0-9]{40}',plan['rev']), 'Revisão inválida')
    return plan

def retrieve(plan, folder, packages=True):
    def copy(name):
        path=folder/name
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_bytes(download(name, plan['files'][name]))
    with workers.ThreadPoolExecutor(max_workers=5) as pool:
        list(pool.map(copy,[k for k in plan['files'] if k.startswith(('downloads/','release/')) == packages]))

def check_files(folder):
    pkg = folder/'downloads'
    listing = {name:sha for sha,name in (line.split() for line in (pkg/'SHA256.txt').read_text().splitlines() if line.strip())}
    check(len(listing)==8 and set(listing)=={x.name for x in pkg.iterdir()}-{'SHA256.txt'},'Conjunto incompleto')
    for name, sha in listing.items():
        check(hashlib.sha256((pkg/name).read_bytes()).hexdigest()==sha,'Pacote divergente')
    return sorted(pkg.iterdir())

def still_open():
    check(OPEN <= time.time() < OPEN+12*3600,'Fora da janela de entrega')
    check(os.environ['GITHUB_REPOSITORY']==REPO and os.environ['GITHUB_REF']=='refs/heads/main' and os.environ['GITHUB_EVENT_NAME']=='schedule','Origem não autorizada')

def ship(plan, folder):
    paths=check_files(folder)
    tag,prev,rev=plan['tag'],plan['prior'],plan['rev']
    root='repos/'+REPO+'/releases'
    still_open()
    latest=api(root+'/latest')['tag_name']
    check(latest in (tag,prev),'Há outra versão em produção')
    if latest == tag:
        return
    run('git','fetch','--no-tags','origin','refs/tags/'+prev)
    base=run('git','rev-parse','FETCH_HEAD^{commit}')
    bundle=folder/'release/source.bundle'
    run('git','bundle','verify',str(bundle))
    run('git','bundle','unbundle',str(bundle))
    check(run('git','rev-parse',rev+'^')==base and run('git','rev-parse',rev+'^{tree}')==plan['tree'],'Origem do código divergente')
    existing=run('git','ls-remote','origin','refs/tags/'+tag)
    check(not existing or existing.split()[0]==rev,'A tag já aponta para outra versão')
    still_open()
    if not existing:
        run('git','push','origin',rev+':refs/tags/'+tag)
    def current():
        return next((x for x in api(root+'?per_page=100') if x['tag_name']==tag),None)
    item=current()
    if not item:
        notes=folder/'notas.md'
        notes.write_text(plan['notes'])
        run('gh','release','create',tag,'--repo',REPO,'--verify-tag','--draft','--title',plan['title'],'--notes-file',str(notes))
        item=current()
    check(item and item['draft'] and not item['prerelease'] and item['name']==plan['title'],'Conferir rascunho')
    rid=root+'/'+str(item['id'])
    digests={p.name:'sha256:'+plan['files']['downloads/'+p.name] for p in paths}
    def assets():
        return {x['name']:x['digest'] for x in api(rid)['assets'] if x['state']=='uploaded'}
    have=assets()
    check(all(k in digests and v==digests[k] for k,v in have.items()),'Arquivo já existente divergente')
    files=[str(p) for p in paths if p.name not in have]
    if files:
        run('gh','release','upload',tag,'--repo',REPO,*files)
    check(assets()==digests,'Assinaturas divergentes no GitHub')
    still_open()
    check(api(root+'/latest')['tag_name']==prev,'Outra versão entrou na fila')
    result=api('-X','PATCH',rid,'-F','draft=false','-f','make_latest=true')
    check(not result['draft'] and result['tag_name']==tag,'A publicação falhou')
    print('Entrega publicada e verificada.',flush=True)

def sync_docs(plan, folder):
    # O site primário abre sozinho. Este espelho só é atualizado após o GitHub.
    still_open()
    latest=api('repos/'+REPO+'/releases/latest')
    check(latest['tag_name']==plan['tag'],'Outro lançamento está ativo')
    target=Path('docs')
    current=json.loads((target/'version.json').read_text())
    if 'v'+current['versionName']==plan['tag'] and (target/'lume.js').exists():
        print('Espelho em dia.')
        return
    check('v'+current['versionName']==plan['prior'],'Manifesto do espelho mudou')
    retrieve(plan,folder,False)
    for name in plan['files']:
        if name.startswith(('downloads/','release/')):
            continue
        dest=target/name
        dest.parent.mkdir(parents=True,exist_ok=True)
        dest.write_bytes((folder/name).read_bytes())
    gh='https://github.com/'+REPO+'/releases/download/'+plan['tag']+'/'
    tv=gh+'Lume-Music-FireStick.apk'
    (target/'_redirects').write_text(''.join(p+' '+tv+' 302\n' for p in ['/tv','/tv/','/TV','/TV/'])+'/downloads/* '+gh+':splat 302\n')
    (target/'tv').mkdir(exist_ok=True)
    (target/'tv/index.html').write_text('<!doctype html><html lang="pt-BR"><meta charset="utf-8"><title>Lume Music para TV</title><meta http-equiv="refresh" content="0;url='+tv+'"><a href="'+tv+'">Baixar para TV</a></html>')
    run('git','add','--','docs')
    run('git','-c','user.name=github-actions[bot]','-c','user.email=41898282+github-actions[bot]@users.noreply.github.com','commit','-m','Atualiza site e manifesto '+plan['tag'])
    still_open()
    run('git','push','origin','HEAD:main')

def main():
    if os.getenv('GITHUB_EVENT_NAME')!='schedule':
        check(time.time()<OPEN,'Validação de manutenção encerrada')
        for path in ['','tv','version.json','release/info.json']:
            check(run('curl','-sS','-o','/dev/null','-w','%{http_code}',ORIGIN+path)=='503','Conferir manutenção')
        print('Manutenção confirmada. Nenhuma publicação.')
        return
    delta=OPEN-time.time()
    if delta>3600 or delta<=-43200:
        return
    if delta>0:
        print('Aguardando a abertura pelo relógio UTC.',flush=True)
        time.sleep(delta+0.25)
    still_open()
    if Path('docs/version.json').exists() and hashlib.sha256(Path('docs/version.json').read_bytes()).hexdigest()=='ffbdbd6f741798df51a01886bb972bb4affc0746634f8ac4f377a8f61455a4f2':
        print('Entrega já concluída.')
        return
    plan=load_plan()
    with tempfile.TemporaryDirectory() as name:
        base=Path(name)
        retrieve(plan,base)
        ship(plan,base)
        sync_docs(plan,base)
if __name__=='__main__':
    main()
