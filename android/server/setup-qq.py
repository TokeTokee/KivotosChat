"""Prepare one owned, loopback-only NapCat container. Never send a QQ message."""
from pathlib import Path
import argparse,hashlib,json,os,re,secrets,shutil,socket,stat,subprocess,time

ROOT=Path('/var/lib/kivotos-qq')
CONFIG=Path('/etc/kivotos/qq.json')
NAME='kivotos-qq-napcat'
HUB_IMAGE='mlikiowa/napcat-docker:v4.18.41'
NODE_IMAGE='ghcr.io/napneko/nodenapcat:v4.18.41@sha256:fa4f3cda11e79e3d5c0d8d271565ed4b12e79826ee04b78982484e49348841b7'
IMAGE=HUB_IMAGE
LABEL='io.kivotos.component=qq-onebot-v1'

def image_reference(source):
    if source=='dockerhub':return HUB_IMAGE
    if source=='ghcr':return NODE_IMAGE
    raise RuntimeError('Unknown source; only the two reviewed upstream image references are accepted')

def command_phase(args):
    if args[:2]==['apt-get','update']:return 'apt-index'
    if args[:3]==['apt-get','install','-y']:return 'docker-package-install'
    if args[:2]==['docker','pull']:return 'docker-image-download'
    if args[:2]==['docker','load']:return 'docker-image-import'
    if args[:2]==['docker','run']:return 'qq-container-create'
    if args[:2]==['docker','start']:return 'qq-container-start'
    return 'dependency-operation'

def failure_reason(output):
    # Return static categories only; proxy URLs, authorization and QR data stay private.
    text=output.lower()
    for reason,patterns in [
        ('disk-full',('no space left on device',)),
        ('daemon-unavailable',('cannot connect to the docker daemon','is the docker daemon running')),
        ('dns-failed',('no such host','temporary failure in name resolution','could not resolve')),
        ('registry-timeout',('i/o timeout','client.timeout','context deadline exceeded','tls handshake timeout','connection timed out','net/http: request canceled')),
        ('tls-verification-failed',('x509:','certificate verify failed')),
        ('registry-rate-limit',('toomanyrequests','too many requests')),
        ('image-tag-unavailable',('manifest unknown','manifest for','no matching manifest')),
        ('registry-authentication-failed',('unauthorized:','pull access denied')),
        ('apt-lock-held',('could not get lock','unable to acquire the dpkg')),
        ('connection-refused',('connection refused',)),
    ]:
        if any(p in text for p in patterns):return reason
    return 'unclassified-command-failure'

def save_failure_log(phase,raw):
    folder=ROOT/'install-logs'
    if folder.exists() and (folder.is_symlink() or not folder.is_dir()):raise RuntimeError('Unexpected installer log directory')
    folder.mkdir(mode=0o700,exist_ok=True)
    path=folder/(phase+'-'+str(time.time_ns())+'.log')
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'wb') as handle:handle.write(raw)
    return path

def command(args,timeout=120):
    # Keep raw output in a root-private failure log, while reporting useful static stages.
    import tempfile
    phase=command_phase(args)
    with tempfile.TemporaryFile() as output:
        process=subprocess.Popen(args,stdout=output,stderr=output)
        started=time.monotonic()
        timed_out=False
        while process.poll() is None:
            if time.monotonic()-started>timeout:
                process.terminate()
                try:process.wait(timeout=10)
                except subprocess.TimeoutExpired:process.kill();process.wait()
                timed_out=True;break
            print(json.dumps({'stage':phase,'elapsedSeconds':round(time.monotonic()-started),'credentialsPrinted':False}),flush=True)
            time.sleep(5)
        if timed_out or process.returncode:
            output.seek(0,2);size=output.tell();output.seek(max(0,size-65536))
            raw=output.read(65536);path=save_failure_log(phase,raw)
            reason='step-timeout' if timed_out else failure_reason(raw.decode('utf-8',errors='replace'))
            raise RuntimeError('Step failed: '+phase+'; reason='+reason+'; exit='+str(process.returncode)+'; privateLog='+str(path)+' (do not paste raw log; credentials may be present)')
        print(json.dumps(dict(stage=phase,completed=True,elapsedSeconds=round(time.monotonic()-started),credentialsPrinted=False)),flush=True)

def inspect_container(image=None):
    result=subprocess.run(['docker','container','inspect',NAME],capture_output=True,timeout=20)
    if result.returncode:
        if b'no such container' in result.stderr.lower() or b'no such object' in result.stderr.lower():return None
        raise RuntimeError('Docker container inspection failed: '+failure_reason(result.stderr.decode(errors='replace')))
    value=json.loads(result.stdout)[0]
    if value.get('Config',{}).get('Labels',{}).get('io.kivotos.component')!='qq-onebot-v1':raise RuntimeError('Existing container name belongs to another installation; untouched')
    expected_images=(image,) if image else (HUB_IMAGE,NODE_IMAGE)
    if value['Config'].get('Image') not in expected_images:raise RuntimeError('Existing container image differs; untouched')
    assert value['HostConfig']['NetworkMode']=='host' and not value['HostConfig'].get('Privileged')
    expected={str(ROOT/'config'):'/app/napcat/config',str(ROOT/'qq'):'/app/.config/QQ',str(ROOT/'plugins'):'/app/napcat/plugins'}
    actual={m['Source']:m['Destination'] for m in value.get('Mounts',[]) if m['Type']=='bind'}
    if actual!=expected:raise RuntimeError('Unexpected container mounts; untouched')
    return value


def verify_archive(path,expected):
    if not re.fullmatch('[a-fA-F0-9]{64}',expected or ''):
        raise RuntimeError('Provide the trusted archive SHA256 with --archive-sha256')
    if path.is_symlink() or not path.is_file():raise RuntimeError('Local image archive unavailable')
    digest=hashlib.sha256()
    with path.open('rb') as handle:
        for block in iter(lambda:handle.read(1024*1024),b''):digest.update(block)
    if digest.hexdigest()!=expected.lower():raise RuntimeError('Local image archive SHA256 mismatch')


def prepare_image(archive,expected,cache_only):
    def cached():
        return subprocess.run(['docker','image','inspect',IMAGE],capture_output=True,timeout=20).returncode==0
    if archive:
        verify_archive(archive,expected)
        if cached():raise RuntimeError('The selected image reference already exists; use --cache-only to retain it')
        command(['docker','load','-i',str(archive.resolve())],900)
        if not cached():raise RuntimeError('Archive did not provide the exact selected image reference')
    elif not cached():
        if cache_only:raise RuntimeError('Exact image missing from the local Docker cache; no registry requested')
        command(['docker','pull',IMAGE],900)


def login_probe(config):
    import urllib.error,urllib.request
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self,*args,**kwargs):return None
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    def read(method):
        request=urllib.request.Request('http://127.0.0.1:3000/'+method,data=b'{}',
            headers={'Authorization':'Bearer '+config['apiToken'],'Content-Type':'application/json'})
        with opener.open(request,timeout=4) as result:
            response=json.loads(result.read(65537))
        if response.get('status')!='ok' or response.get('retcode')!=0 or not isinstance(response.get('data'),dict):
            return {}
        return response['data']
    try:
        status=read('get_status')
        if status.get('online') is False:return 'qq-offline'
        login=read('get_login_info')
        if not login.get('user_id'):return 'login-unconfirmed'
        if str(login['user_id'])!=config['selfId']:return 'account-mismatch'
        return 'online' if status.get('online') is True else 'login-unconfirmed'
    except urllib.error.HTTPError as error:
        return 'api-auth-rejected' if error.code in (401,403) else 'api-unavailable'
    except (OSError,ValueError):return 'api-unavailable'


def runtime_status():
    if not CONFIG.exists():return 'not-configured'
    config=prepare_config(None)
    verify_private_binds()
    if not shutil.which('docker'):return 'docker-missing'
    current=inspect_container()
    if not current:return 'container-missing'
    if not current['State']['Running']:return 'container-stopped'
    try:
        with socket.create_connection(('127.0.0.1',6099),timeout=2):pass
        webui=True
    except OSError:webui=False
    status=login_probe(config)
    return dict(status=status,webuiReachable=webui,needsLogin=status in ('qq-offline','login-unconfirmed','account-mismatch')
                or status=='api-unavailable' and webui,containerRunning=True)

def verify_private_binds():
    web=json.loads((ROOT/'config/webui.json').read_text())
    if web.get('host')!='127.0.0.1' or web.get('port')!=6099:raise RuntimeError('WebUI loopback binding changed; no automatic overwrite')
    for path in (ROOT/'config').glob('onebot11*.json'):
        network=json.loads(path.read_text()).get('network',{})
        for kind in ('httpServers','httpSseServers','websocketServers'):
            for listener in network.get(kind,[]):
                if listener.get('enable') and listener.get('host')!='127.0.0.1':raise RuntimeError('OneBot listener is not loopback-only; no automatic overwrite')

def owned_file(path):
    info=path.lstat()
    if not stat.S_ISREG(info.st_mode) or path.is_symlink() or info.st_uid!=0 or info.st_nlink!=1:raise RuntimeError('Unexpected private installer file ownership')

def write_private(path,value,uid=0,gid=0):
    raw=(json.dumps(value,ensure_ascii=False,indent=2)+'\n').encode()
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'wb') as f:f.write(raw);f.flush();os.fsync(f.fileno())
    os.chown(path,uid,gid)

def set_social_owner(owner):
    import tempfile
    owned_file(CONFIG)
    config=json.loads(CONFIG.read_text(encoding='utf-8'))
    account=config.get('selfId')
    if (config.get('schema')!='kivotos-qq-local-v1' or not isinstance(account,str) or
            not re.fullmatch('[1-9][0-9]{4,14}',account)):
        raise RuntimeError('Existing QQ configuration could not be verified')
    if owner!='off' and (not re.fullmatch('[1-9][0-9]{4,14}',owner) or owner==account):
        raise RuntimeError('Enter your own QQ number, not the logged-in robot number, or off')
    path=CONFIG.with_name('qq-social-owner.json')
    if path.exists() or path.is_symlink():owned_file(path)
    with tempfile.TemporaryDirectory(dir=CONFIG.parent) as folder:
        staged=Path(folder)/path.name
        write_private(staged,dict(schema='kivotos-qq-social-owner-v1',selfId=account,
                                  owner='' if owner=='off' else owner),0,CONFIG.stat().st_gid)
        staged.chmod(0o640)
        os.replace(staged,path)
    print(json.dumps(dict(ownerConfigured=owner!='off',messageSent=False,credentialsPrinted=False)),flush=True)

def prepare_config(account):
    import grp
    marker=ROOT/'installation.json'
    if CONFIG.exists() or ROOT.exists():
        if not CONFIG.exists() or not marker.exists():raise RuntimeError('Incomplete or unknown existing setup; data retained, do not delete login files')
        owned_file(CONFIG);owned_file(marker)
        value=json.loads(CONFIG.read_text());proof=json.loads(marker.read_text())
        if proof.get('schema')!='kivotos-qq-install-v1' or proof.get('selfId')!=value.get('selfId') or proof.get('configHash')!=hashlib.sha256(CONFIG.read_bytes()).hexdigest():raise RuntimeError('Existing setup identity differs; untouched')
        if account and value['selfId']!=account:raise RuntimeError('Different QQ account requested; old installation retained')
        return value
    if not account:account=input('Robot QQ number (digits only, do not enter a password): ').strip()
    if not re.fullmatch('[1-9][0-9]{4,14}',account):raise RuntimeError('Invalid QQ number')
    available=int(next(line.split()[1] for line in Path('/proc/meminfo').read_text().splitlines() if line.startswith('MemAvailable:')))//1024
    if available<768:raise RuntimeError('Less than768MB available RAM; server updater is usable but NapCat was not installed')
    if shutil.disk_usage('/var/lib').free<3*1024**3:raise RuntimeError('Need at least3GB free disk space for the QQ runtime')
    for port in (3000,6099):
        with socket.socket() as probe:
            try:probe.bind(('127.0.0.1',port))
            except OSError:raise RuntimeError('Required loopback port is already occupied; no process stopped')
    ROOT.mkdir(mode=0o700)
    for name in ('config','qq','plugins'):
        (ROOT/name).mkdir(mode=0o700);os.chown(ROOT/name,1000,1000)
    value=dict(schema='kivotos-qq-local-v1',selfId=account,apiToken=secrets.token_urlsafe(40),eventSecret=secrets.token_urlsafe(40),webuiToken=secrets.token_urlsafe(40))
    write_private(CONFIG,value,0,grp.getgrnam('kivotos').gr_gid);CONFIG.chmod(0o640)
    network=dict(httpServers=[dict(name='kivotos-private-api',enable=True,host='127.0.0.1',port=3000,token=value['apiToken'],messagePostFormat='array',debug=False,enableCors=False,enableWebsocket=False)],httpClients=[dict(name='kivotos-events',enable=True,url='http://127.0.0.1:8090/cloud/messaging/onebot',token=value['eventSecret'],messagePostFormat='array',reportSelfMessage=False,debug=False)],websocketServers=[],websocketClients=[],httpSseServers=[],plugins=[])
    for filename in ('onebot11.json','onebot11_'+account+'.json'):write_private(ROOT/'config'/filename,dict(network=network),1000,1000)
    write_private(ROOT/'config/webui.json',dict(host='127.0.0.1',port=6099,token=value['webuiToken'],loginRate=3),1000,1000)
    write_private(marker,dict(schema='kivotos-qq-install-v1',selfId=account,configHash=hashlib.sha256(CONFIG.read_bytes()).hexdigest(),container=NAME,image=IMAGE))
    return value

def main():
    global IMAGE
    parser=argparse.ArgumentParser()
    parser.add_argument('--qq');parser.add_argument('--install-docker',action='store_true')
    parser.add_argument('--source',choices=('dockerhub','ghcr'),default='dockerhub')
    modes=parser.add_mutually_exclusive_group()
    modes.add_argument('--social-owner',metavar='QQ_OR_OFF');modes.add_argument('--status',action='store_true')
    modes.add_argument('--cache-only',action='store_true');modes.add_argument('--image-archive',type=Path)
    parser.add_argument('--archive-sha256')
    args=parser.parse_args()
    if bool(args.image_archive)!=bool(args.archive_sha256):parser.error('--image-archive and --archive-sha256 must be used together')
    if args.image_archive and args.source!='dockerhub':
        parser.error('Offline archives use the tagged Docker Hub reference; docker save/load may omit registry digests')
    IMAGE=image_reference(args.source)
    if os.name!='posix' or os.geteuid()!=0:raise RuntimeError('Run in the original Linux server root terminal')
    # Verify the reviewed package before root-level installation.
    folder=Path(__file__).resolve().parent
    manifest=json.loads((folder/'server-manifest.json').read_text())
    for name in ('setup-qq.py','server.py','update-proactive.py'):
        if hashlib.sha256((folder/name).read_bytes()).hexdigest()!=manifest['files'][name]:raise RuntimeError('Package integrity mismatch')
    if args.social_owner is not None:
        set_social_owner(args.social_owner)
        return
    if args.status:
        status=runtime_status()
        print(json.dumps(dict(status if isinstance(status,dict) else dict(status=status),
                              schema='kivotos-qq-install-status-v1',readOnly=True,credentialsPrinted=False)))
        return
    print('Prepare private QQ runtime. No message or model test will be sent. Existing OpenClaw/SSH/VM services are retained.',flush=True)
    print(json.dumps(dict(stage='upstream-image-selected',source=args.source,image=IMAGE,daemonConfigurationChanged=False,credentialsPrinted=False)),flush=True)
    if CONFIG.exists() or ROOT.exists():
        prepare_config(args.qq)
        verify_private_binds()
    if not shutil.which('docker'):
        if not args.install_docker:raise RuntimeError('Docker missing; rerun with --install-docker to install distro docker.io')
        if not shutil.which('apt-get'):raise RuntimeError('Automatic Docker installation requires apt-get; install Docker using your distro instructions')
        command(['apt-get','update'],300);command(['apt-get','install','-y','docker.io'],600)
    current=inspect_container(IMAGE)
    if current:
        if args.image_archive:raise RuntimeError('Existing container retained; offline import is for a new container')
        config=prepare_config(args.qq)
        if not current['State']['Running']:command(['docker','start',NAME],60)
        print(json.dumps(dict(schema='kivotos-qq-runtime-v2',runtimeRunning=True,alreadyPrepared=True,loginVerified=False,qqAccount=config['selfId'],image=IMAGE,portsPublic=False,messageSent=False,credentialsPrinted=False)));return
    prepare_image(args.image_archive,args.archive_sha256,args.cache_only)
    config=prepare_config(args.qq)
    verify_private_binds()
    args=['docker','run','-d','--name',NAME,'--label',LABEL,'--network','host','--restart','unless-stopped','--memory','1536m','--pids-limit','256','--ulimit','core=0:0','-e','NAPCAT_UID=1000','-e','NAPCAT_GID=1000','-e','ACCOUNT='+config['selfId']]
    for src,dest in [('config','/app/napcat/config'),('qq','/app/.config/QQ'),('plugins','/app/napcat/plugins')]:args.extend(['-v',str(ROOT/src)+':'+dest])
    args.append(IMAGE);command(args,90)
    time.sleep(2)
    verified=inspect_container(IMAGE)
    if not verified or not verified['State']['Running']:raise RuntimeError('Owned container is not running yet; account data retained')
    print(json.dumps(dict(schema='kivotos-qq-runtime-v2',runtimeRunning=True,loginVerified=False,qqAccount=config['selfId'],image=IMAGE,portsPublic=False,messageSent=False,credentialsPrinted=False)))
    print('Next: SSH-forward6099 to this server; open http://127.0.0.1:6099/webui ; view the management password in the phone QQ connection page, then scan QQ login yourself.',flush=True)

if __name__=='__main__':
    try:main()
    except Exception as error:
        print(json.dumps(dict(schema='kivotos-qq-runtime-error-v2',ready=False,error=str(error) if isinstance(error,RuntimeError) else type(error).__name__,credentialsPrinted=False,messageSent=False)),flush=True)
        raise SystemExit(1)
