"""Update only the known Kivotos companion service; never print configuration."""
import hashlib
import hmac
import http.client
import json
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time

UPDATE_STAGE='package-verification'
SERVICE_STOP_SUBMITTED=False
PREFLIGHT_STATS={}
TEST_TOTAL_TIMEOUT=600
TEST_SINGLE_TIMEOUT=90
TEST_IMPORT_TIMEOUT=120
TEST_EVENT_PREFIX='KIVOTOS_TEST_EVENT '

BASELINE = 'db267cb8841a7c827b90e86e05904a363ef6797b431cd30adbd1d68de50784c9'
PREVIOUS = '4e2810156cd0d678a1d28a320d1cc319f0be7a15a8c5c23906f18001c05c83fe'
ROLE_BASELINE='97a6f46814e8f28c0656b802b00808700ac7a03cbd252b72645b1c4b8aeec25e'
CARD_ROUTING_BASELINE='b347de28c29bccc6c79f13d2dda33c4a74ffc0057de46571c7689a39b8e64464'

WORLDBOOK_BASELINE='6d8437912c2070fab8255bae066232a9f4f76d701332949ad9f7b678ca5d6923'

SHARED_KNOWLEDGE_BASELINE='ff7a1727fad46cda62dcc84eadbda691c83527efcfcdb0a2df546a022bb88bdb'

AUTO_RECALL_BASELINE='09ca0c9c4d9e258b7e925bc5baf3ee59f739d33bddc9bb75e0c1454cfc56bf74'

CLOUD_KNOWLEDGE_BASELINE='ea3bbd5f652cb0ba1da1122ef55c79fb13db26e82e0626b98e022f87c0129f64'

QQ_MESSAGING_BASELINE='e22ff640db23bfcc28028f0aee4d6dd0adb2d36fe5129fd3c40b32dac634bfbc'
QQ_CALLBACK_BASELINE='5aaef74b95fa9deb799076148f84674122ead0985d49cad7b870c19a0f913d95'
QQ_MEDIA_BASELINE='98e4ad878f92223868f149e01ceaf41d89cf091100130b7c3a68fd2eb5187e35'
QQ_STICKER_BASELINE='8cd66ae4889811697e722799413612839b9a71eebba368e60da6f76cc02a4158'
QQ_PROACTIVE_BASELINE='aee142cc2bd9bbe556c1c05a8848de5d64086fe5873a9a6b9d8559a5690e4e34'
QQ_CONTEXT_BASELINE='3886804754191c07350b1f5ab3575ceea4de88082ff8c72c4b9ed2ce6b500aa9'
QQ_CONTINUOUS_BASELINE='131df6f6a365a7dbcbfb1aadbe6976b69f573fe27e3a44bea89879b21c0474e1'
QQ_MEMORY_BASELINE='cae7a7af861836f2e32706433a026dc5229c5e3bf4f26090eb86f9f70b0372c2'
QQ_LONGCHAT_BASELINE='b9aba7a15761f853dcda367f34fb443eb601f967764ffd2662064d2a98b3817a'
QQ_REMINDERS_BASELINE='7f9bae9f3e8799cac9179b7e1f06ebb87d11b8d9b3046245148e67229035de1d'
QQ_CONVENIENCE_BASELINE='ea72e6c3bf15b453270b7ee64176d79d132fcddc4f79ba3127804c4cdccbe110'
QQ_LIVELINESS_BASELINE='e5151c205032963a1932edad1f1fdee5b8c125e4864c6e6aedf080ce52d77c7c'
QQ_DAILY_LIFE_BASELINE='b8aa7597a5d83b12c937d1d1409afa296e65f82d0994889cf4186936048ae4f2'
QQ_QUICK_CONTROLS_BASELINE='1fd47b866e2e8b4c031e24150ff6b0691f6d56ac18a44996eb0124e9e9e8b7f1'
CONNECTION_OUTREACH_BASELINE='b227fe975a469efba9cbdea556fc6bf2fbf7665f18f71a3cee18b2db5335052d'
PYTHON_WORKSHOP_BASELINE='d256313fca29eb8624b8000e9b315624dc28533223bda24dbda4e33a3f23734c'
QQ_AUTO_TOOLS_BASELINE='6a03a1a2730c5e40eaf5b42cdc9e08e598675db5c491b684f6f3aaa982ff82a1'
QQ_CONFIG=Path('/etc/kivotos/qq.json')
QQ_CALLBACK_VERIFIED=None

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def verify_package(folder):
    manifest = json.loads((folder/'server-manifest.json').read_text(encoding='utf-8'))
    expected = {'server.py', 'test_server.py', 'test_proactive.py', 'test_presence.py', 'update-proactive.py', 'update.sh', 'setup-qq.py'}
    if set(manifest['files']) != expected:
        raise RuntimeError('Package file list does not match this release')
    for name, digest in manifest['files'].items():
        path = folder/name
        if path.is_symlink() or not path.is_file() or sha(path) != digest:
            raise RuntimeError('Package integrity check failed: '+name)
    return manifest

QQ_TOOL_LOOP_BASELINE='2d005ea6251e518f2a2dd2354c2483245acffc2a904153f2979a2370882a1fd1'

MOBILE_RESULT_BASELINE='a1f06408573e71cf5180668adb3c2c47c9b9fa75402275a328fbd77ad4b7bfb4'
ROUTING_RECOVERY_BASELINE='b321845c6ace89af7a456bcaf43e2418ca4ea8a3b55b401fc45094f7cbeabce2'
MOBILE_COMPANION_BASELINE='12ba3affd5ff0317f6fb0a44141e6cebc314571655d6975a0d9137c1e2890a63'

# Hashes verified against the published presence bundles or exact newline conversions of those bundles.
PRESENCE_RELEASE_HASHES = {
    'f1a2f821960d80f55e28aa6dabd087b59b91b9e7b7a38b260a44a61678c01e2c',  # kivotos-server-autosync.zip
    'c94fbc89c08003695d6daa04ac60a3bfcc0bb1cbc942809b9b8da787d3634ad8',  # kivotos-server-links.zip
    '529af33b96f01236eb5a9d79434393a1b85d399b1aaec6b2423f45901c50f9a8',  # kivotos-server-modes.zip
    '5568b54fd7a1473373a0eac138433491f060b023e9af0b31d1107e23a5362844',  # kivotos-server.zip
    'eb31b4d8c1e6c5af6c6e270f540b654dcd6838cfbe901d7c715b6c7220e46260',  # Android 1.0.40 cumulative server
    '7febdb2b2dbec8ce974d6236bfea94ea559d6f590d824e382149c9c5e3f217f6',  # mobile 1.0.36–1.0.39 server
    'eb8e0c580323a562285e301ce2cbd157ba9b9e790859086f50235941602691d6',  # integrated presence
    'cb2489c68f1b1201401246e152a5df52757baf990fc59edf49559ef1d99524ab',  # integrated presence, LF
    '20c52026f8d8fdc871ee6c96471ea5a7093f3e11e7a7bca91cb73eb14f022198',  # 1.0.29, LF
    '55e3abe39451a2e9fcd09a4d980390173ca0f2064e585f14c45f31f2b9f3c030',  # 1.0.35, CRLF
    'c9ae4b96381022f1c413af33f2d315d39ca688e350936d061d89a6d04bf58787',  # 1.0.36, CRLF
}

def verify_installed(path, new_digest, *, expected_digest=None):
    if path.is_symlink() or not path.is_file() or path.stat().st_nlink != 1:
        raise RuntimeError('Unexpected installed server path; no service action submitted')
    digest = sha(path)
    if expected_digest is not None and digest != expected_digest:
        raise RuntimeError('Installed code changed during preparation; no service action submitted')
    if digest in PRESENCE_RELEASE_HASHES:
        return digest
    if digest == '5d46459269053937fcea0a664ee70bb6574f71c939756321d1250f08fe6065a2': return digest
    if digest == 'ac85a7e6f66ab41e63f3f879c95637958be4f488cf7166465bfb5ce0584884c6': return digest
    if digest == 'ff7847e8832139311612c33be7bf602ba20fb2e5f61834c4923da972e51a8a2a': return digest
    if digest == '3375299153d045cea7ad845fe4cc2fd448624b51060a53ba482176bace3fff52': return digest
    if digest == '6ca6651c14a1dc818a132dd891aec976952b65d74a063182fd33067647e5c4fa': return digest
    if digest == 'c9cff854530915ac8ece2af82a339717c608c4f611e54f665f2a1d8178153859': return digest
    if digest == 'c4b07b02b1f66282a73ec71edf27f6694310d36974a0a6e8a103e2814f295b7f': return digest
    if digest == 'f271cde2be015c21dae785156f90bb9a3c39d85074480202c49b0ff3dcbb254e': return digest
    if digest == '8a1850a9e6947d2ac5b9fc86da1d73997a2e72716ecdbed2f95e74cbe813ee7f': return digest
    if digest == '2b0e4790415fd9e1b5f178daa920d4e599a541d3632aac6fd2173b9dbd201cd4': return digest
    if digest == '2fe317833e04a4bb8157ad895e358a46474b227c32fe01badf8a7a4375c9a362': return digest
    if digest == '45a32406d73e688d69306046f2e4f4f6e1300df969f786c30fc9a3a31233c8c0': return digest
    if digest == '3e15e38f9158e1b1a275b11e0e299db027d521fbc6b69ec9d31de4035662fa32': return digest
    if digest == '2d9500c3efdfdd4da99387d0533d27e15d0723db92913287d1b68fba68766646': return digest
    if digest == 'e02fcbf802c9070f0d0f4481660510bfdfc815f3458880fe7f36676f190c4e1c': return digest
    if digest == '4e76497918897ea8fc1c94220b6a0b4f6251afc55d7defeffcac5f07bf507d1b': return digest
    if digest == '6387b2038b5449c45c9cd20ed4c9f1348cf868e2f38005df4ba8803137cb65e0': return digest
    if digest == 'd5680b08f7417f24c0f4b33dc7ff96e56bc9038e853633f650b6c12aa7514863': return digest
    if digest == '64458e14754c8327118658028ee2cfbb4ab26c5877f125cc78f3902b81c0f014': return digest
    if digest == '696158ace6346a03e1b214982bb75d5932e350591f9afd6d98146c000e5ab048': return digest
    if digest == 'ae37c7f197c8732163f625a5e89eee07544e2761a0f576e0c159d1fafa69536c': return digest
    if digest == 'b50e5b8341dd9250693f62966e003ef79d5da452415ca9f901ff0f4bc661fbcb': return digest
    if digest == '7034f434597b5fa6d86c2c1d3e00e79eff6fa61333d497ba1ce2b87a37c2feeb': return digest
    if digest == '2c2e110562c0e4c1f1c4bc0ceebe05ff411149e6dd73b55799c642b4ab08daa1': return digest
    if digest == '79573e775ae7829c72898b08b2c02c3dd20abb1ee5775906136943952442ca6a': return digest
    if digest == '954035d3db95a133226ff3cf7868c205dfb7cc1583b79bd6cdd7fea63ca8c81f': return digest
    if digest == '51357006ad000a7ef28857abe28264edb05f211864884bf1d29b3fa6ca97ef26': return digest
    if digest == '85d22055f79db49457399acbe2eb20c4f3ae11e94a5ac2164ac9f4803a8ff3a1': return digest
    if digest == '6198cceccca654c1dacdd06a4b54e48c0fc82c60aa530a3532b64ce30e44c734': return digest
    if digest == '20932121b8ab70f809422d4aa00dd0866857994da09bfd5315455ac6389b7562': return digest
    if digest == 'bea697ff2a97e9f93cab3a2a8f6fa3b2b369661dbf147c3fd7245f157470e058': return digest
    if digest == '3f85d6f6b09db6b2cd64972cefe9512896945cc091734034e56c43d0590d3687':return digest
    if digest == '4b7bc9008d3119ad4990038276b246acd36b87fbc39b5e22f2e0ce867dd3787e':return digest
    if digest == 'd06b97fe48f0f330c7cbc433fb8dcf3dbe2768f813d4bf44fb57ae29f55605c2':return digest
    if digest=='9a4513180bf82f5b7d22183ce3d8b42a2c74143f2efc56f97332a482aabbc2a9':return digest
    if digest in ('52a27fd027efeec28a1edf96393703247bd9c57710955ed3d652b5657de5bc3d','8892dc8923e7fbf1139da69fb1daae0bdcdb84cab536a8fbb1cfa786acffa100'):return digest
    if digest == '7b4f74246aa55a3a1e7a5885b19a6858ab37835ac8eed98a2dcd34e21589055f':return digest
    if digest == '34a8c414361104b3b4c7a5a614c24575344449ba627537be51066106cdfb96b4':return digest
    if digest in ('5a24cbdc99a11a92beefd625c28d082921cfdb69d4c5da458ce93bc9955f69ca','0daecc76f0709751f62fab5fb216fdad74208507175e65b0636389af5f719301'):return digest
    if digest == '537d9ead95bdb25f0d2bce45c82c762e0a6c13d21c6dbbbb5e0b0761d7e28b06':return digest
    if digest == 'ea380df2630c1638e9707c86c9a03c6c45d0c80ef2daef10050cbdc58a60b1ad':return digest
    if digest == 'e5c6685ef96a3c884a6069aad5670da1ee72ed9506014c87d5db87d4be12c23f': return digest
    if digest not in {'f5c5bcfe92e2984dacefb65d81b05905e127ec8a4908ce9afa47bec2962d91d7','88eaf745d3f53f8e74b29c6eac63337b60e4c395e6ca96f04a42a70c1ba5a54b','067796655dc1b545bacffc327d5be17f136920a64a1d9d46829e04a454cbcdfa','bba2d7194558261c1bfc647acce2668137e2776d2bd156fe084b84468944bebe',BASELINE, PREVIOUS, ROLE_BASELINE, CARD_ROUTING_BASELINE, WORLDBOOK_BASELINE, SHARED_KNOWLEDGE_BASELINE, AUTO_RECALL_BASELINE, CLOUD_KNOWLEDGE_BASELINE, QQ_MESSAGING_BASELINE, QQ_CALLBACK_BASELINE, QQ_MEDIA_BASELINE, QQ_STICKER_BASELINE, QQ_PROACTIVE_BASELINE, QQ_CONTEXT_BASELINE, QQ_CONTINUOUS_BASELINE, QQ_MEMORY_BASELINE, QQ_LONGCHAT_BASELINE, QQ_REMINDERS_BASELINE, QQ_CONVENIENCE_BASELINE, QQ_LIVELINESS_BASELINE, QQ_DAILY_LIFE_BASELINE, PYTHON_WORKSHOP_BASELINE, CONNECTION_OUTREACH_BASELINE, QQ_QUICK_CONTROLS_BASELINE, QQ_AUTO_TOOLS_BASELINE, QQ_TOOL_LOOP_BASELINE, MOBILE_COMPANION_BASELINE, ROUTING_RECOVERY_BASELINE, MOBILE_RESULT_BASELINE, '30b2558a95ddb4b5b725cbe3c1c143d296487000bb0411f6a3272b5b9f1b2a62', '928508811732fbfbd2eb76771f85359049d21ad5fcad8a42202b70e723782f15', '905dc2772a7563ac5c4967151b06614f51a052dfec41816b347277d88b7a21ef', 'c210218310a696afa3eb2c4ac8f1e22ab83ea60536b4f8cccf0482268b7959e3', 'd67b6758355cd4f402eafa1e59ac0d0f72e5077875ab5b38a0c7e97c7ba103aa', '8cef000fcce4fb275af6626595b2b4c334ac31d8d8c65c2d5cbc46749fd97b2f', '7c62588a34eae33cbba7638a8719a86bb781cc1019aba155b8cbf95a99a5f224', '0db0ecc165bcb728b43b533138820a3b90942c0f87279792bed62713e6b1e966', 'df37eb91effaabce4b78a41f34ef15938c05647d3631a7b34bf1d3391f52412f', new_digest}:
        raise RuntimeError(f'Installed server SHA-256 {digest} does not match a known release; no service action submitted')
    return digest

def command(args, timeout=30, check=True):
    return subprocess.run(args, text=True, capture_output=True, timeout=timeout, check=check)

def isolated_tests_worker(loader=None):
    """Explicit test allowlist. This entry point never starts the deployment flow."""
    import io
    import unittest
    def emit(event,**values):print(TEST_EVENT_PREFIX+json.dumps(dict(event=event,**values)),flush=True)
    emit('collecting')
    suite=(loader or unittest.defaultTestLoader).loadTestsFromNames(['test_server','test_proactive','test_presence'])
    total=suite.countTestCases();emit('ready',total=total)
    class Result(unittest.TextTestResult):
        def startTest(self,test):
            super().startTest(test);emit('start',test=test.id(),completed=self.testsRun-1,total=total)
        def stopTest(self,test):
            super().stopTest(test);emit('complete',test=test.id(),completed=self.testsRun,total=total,failures=len(self.failures),errors=len(self.errors))
        def addFailure(self,test,error):
            super().addFailure(test,error);emit('failed',test=test.id(),category='assertion-failed')
        def addError(self,test,error):
            super().addError(test,error);emit('failed',test=test.id(),category='test-error')
    # Tracebacks stay out of the terminal; only bounded test IDs and counts are emitted.
    result=unittest.TextTestRunner(stream=io.StringIO(),verbosity=0,failfast=True,resultclass=Result).run(suite)
    ok=result.wasSuccessful() and result.testsRun==total and not result.skipped and total>0
    emit('finished',ok=ok,completed=result.testsRun,total=total,failures=len(result.failures),errors=len(result.errors),skipped=len(result.skipped))
    return 0 if ok else 1

def safe_test_id(value):
    import re
    return value if isinstance(value,str) and re.fullmatch(r'(?:test_server|test_proactive|test_presence)\.[A-Za-z0-9_.]{1,190}',value) else 'test-module-loading'

def test_timeout_reason(stats,now,started):
    if now-started>=TEST_TOTAL_TIMEOUT:return 'suite-deadline'
    if stats.get('activeSince') is not None and now-stats['activeSince']>=TEST_SINGLE_TIMEOUT:return 'single-test-deadline'
    if not stats.get('total') and now-started>=TEST_IMPORT_TIMEOUT:return 'test-import-deadline'
    return ''

def run_isolated_tests(folder):
    import queue
    import threading
    global PREFLIGHT_STATS
    stats=dict(completed=0,total=0,currentTest='test-module-loading',activeSince=None,phase='collecting-tests')
    PREFLIGHT_STATS=stats
    process=subprocess.Popen([sys.executable,'-u',str(Path(__file__).resolve()),'--isolated-tests-worker'],cwd=str(folder),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding='utf-8',errors='replace',bufsize=1)
    events=queue.Queue();started=time.monotonic();last_report=started-5;finished=None;eof=False
    def read_events():
        try:
            for line in process.stdout:
                if line.startswith(TEST_EVENT_PREFIX):
                    try:events.put(json.loads(line[len(TEST_EVENT_PREFIX):]))
                    except ValueError:pass
        finally:events.put(None)
    reader=threading.Thread(target=read_events,daemon=True);reader.start()
    try:
        while not eof or process.poll() is None:
            now=time.monotonic();reason=test_timeout_reason(stats,now,started)
            if reason:raise RuntimeError('Isolated tests stopped: '+reason+'; current='+stats['currentTest']+'; completed='+str(stats['completed'])+'/'+str(stats['total'])+'. No service action submitted.')
            if now-last_report>=5:
                print(json.dumps(dict(stage='isolated-tests',completed=stats['completed'],total=stats['total'],currentTest=stats['currentTest'],phase=stats['phase'],elapsedSeconds=int(now-started),serviceStopSubmitted=False,modelCalled=False)),flush=True)
                last_report=now
            try:event=events.get(timeout=0.25)
            except queue.Empty:continue
            if event is None:eof=True;continue
            kind=event.get('event')
            if isinstance(event.get('total'),int) and 0<event['total']<=5000:stats['total']=event['total']
            if isinstance(event.get('completed'),int) and 0<=event['completed']<=stats['total']:stats['completed']=event['completed']
            if kind=='start':stats.update(currentTest=safe_test_id(event.get('test')),activeSince=time.monotonic(),phase='running-tests')
            elif kind=='complete':stats['activeSince']=None
            elif kind=='failed':stats.update(currentTest=safe_test_id(event.get('test')),phase='test-failed')
            elif kind=='finished':finished=event;stats['phase']='tests-finished';stats['activeSince']=None
        code=process.wait(timeout=5)
        if code!=0 or not finished or finished.get('ok') is not True or stats['completed']!=stats['total'] or not stats['total']:
            raise RuntimeError('Isolated tests did not pass; current='+stats['currentTest']+'; completed='+str(stats['completed'])+'/'+str(stats['total'])+'. No service action submitted.')
        print(json.dumps(dict(stage='isolated-tests-passed',completed=stats['completed'],total=stats['total'],elapsedSeconds=int(time.monotonic()-started),serviceStopSubmitted=False,modelCalled=False)),flush=True)
    finally:
        if process.poll() is None:process.kill();process.wait(timeout=10)
        reader.join(timeout=1)
        process.stdout.close()

def verify_qq_chunked_callback():
    global QQ_CALLBACK_VERIFIED
    if not QQ_CONFIG.exists():return True
    value=json.loads(QQ_CONFIG.read_text(encoding='utf-8'))
    assert value.get('schema')=='kivotos-qq-local-v1'
    raw=json.dumps({'self_id':int(value['selfId']),'post_type':'meta_event','meta_event_type':'heartbeat'},separators=(',',':')).encode()
    signature='sha1='+hmac.new(value['eventSecret'].encode(),raw,hashlib.sha1).hexdigest()
    connection=http.client.HTTPConnection('127.0.0.1',8090,timeout=3)
    try:
        connection.request('POST','/cloud/messaging/onebot',body=iter([raw[:15],raw[15:]]),encode_chunked=True,
                           headers={'Content-Type':'application/json','X-Self-ID':value['selfId'],'X-Signature':signature})
        response=connection.getresponse();body=response.read(2048)
        QQ_CALLBACK_VERIFIED=response.status==200 and json.loads(body)=={}
        return QQ_CALLBACK_VERIFIED
    finally:connection.close()

def readiness():
    config = json.loads(Path('/etc/kivotos/config.json').read_text(encoding='utf-8'))
    token = config['KIVOTOS_TOKEN']
    deadline = time.monotonic()+30
    while time.monotonic() < deadline:
        connection = http.client.HTTPConnection('127.0.0.1',8090,timeout=3)
        try:
            connection.request('POST','/cloud/status',body=b'{}',headers={'Authorization':'Bearer '+token,'Content-Type':'application/json'})
            response = connection.getresponse()
            data = json.loads(response.read(2048))
            if response.status == 200 and data.get('deviceSyncVersion') == 1 and data.get('presenceVersion') == 1 and data.get('smartOutreachVersion') == 1 and data.get('proactiveVersion') == 9 and data.get('messagingTransportVersion') == 2 and data.get('messagingVersion',0)>=6 and data.get('qqReliabilityVersion')==1 and data.get('qqStickerVersion',0)>=2 and data.get('qqProactiveVersion')==1 and data.get('qqIntelligenceVersion')==1 and data.get('qqTurnsVersion')==1 and data.get('qqMemoryVersion')==1 and data.get('qqContextVersion')==1 and data.get('qqRemindersVersion')==2 and data.get('pythonWorkshopVersion',0)>=5 and data.get('mobileCompanionVersion',0)>=1 and data.get('replyRecoveryVersion')==1 and data.get('mobileTaskStatusVersion')==1 and data.get('groupEventRecoveryVersion')==1 and data.get('companionDiscoveryVersion')==2 and data.get('qqToolLoopVersion')==1 and data.get('qqAutoToolVersion')==1 and data.get('connectionControlVersion')==1 and data.get('outreachStatusVersion')==1 and data.get('qqQuickControlsVersion')==1 and data.get('quotaResetVersion')==1 and data.get('qqEventDiagnosticsVersion')==1:
                if verify_qq_chunked_callback():return True
        except (OSError, ValueError, http.client.HTTPException):
            pass
        finally:
            connection.close()
        time.sleep(1)
    return False

def cancel_qq_proactive_before_rollback(database):
    from contextlib import closing
    with closing(sqlite3.connect(database,timeout=10)) as connection:
        columns={row[1] for row in connection.execute('PRAGMA table_info(im_events)')}
        if 'job_type' in columns:
            connection.execute("UPDATE im_events SET state='cancelled',error='主动联系升级回滚，未自动补发。' WHERE job_type='proactive' AND state IN ('queued','retrying','processing')")
        if 'batch_root' in columns:
            connection.execute("UPDATE im_events SET state='cancelled',error='连续消息更新已回滚，原消息保留但不会自动重做。' WHERE batch_root<>'' AND state IN ('queued','retrying','processing')")
        tables={r[0] for r in connection.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        if 'im_qq_reminders' in tables:
            connection.execute("UPDATE im_qq_reminders SET state=CASE WHEN state='sending' THEN 'unknown' ELSE 'cancelled' END,error='提醒更新已回滚，未自动重做；请核对后重新安排。',revision=revision+1 WHERE state IN ('draft','scheduled','sending')")
        if 'im_qq_delivery_parts' in tables:
            connection.execute("UPDATE im_events SET state='unknown',error='分条发送更新已回滚，请核对已发部分，不自动补发。' WHERE state='delivering' AND key IN (SELECT event FROM im_qq_delivery_parts)")
            connection.execute("UPDATE im_qq_delivery_parts SET state=CASE WHEN state='sending' THEN 'unknown' ELSE 'cancelled' END WHERE state IN ('pending','sending')")
        connection.commit()

def restore_legacy_workshop_shape(database):
    """Keep live jobs/history while restoring the previous worker INSERT contract."""
    from contextlib import closing
    with closing(sqlite3.connect(database,timeout=10)) as connection, connection:
        fields={r[1] for r in connection.execute('PRAGMA table_info(ws_workers)')}
        if 'kind' in fields:
            connection.execute("CREATE TABLE ws_workers_compat(id TEXT PRIMARY KEY,secret TEXT NOT NULL,enabled INTEGER NOT NULL,last_seen REAL NOT NULL,name TEXT NOT NULL)")
            connection.execute("INSERT INTO ws_workers_compat SELECT id,secret,CASE WHEN kind='host' THEN enabled ELSE 0 END,last_seen,name FROM ws_workers")
            connection.execute('DROP TABLE ws_workers');connection.execute('ALTER TABLE ws_workers_compat RENAME TO ws_workers')
        fields={r[1] for r in connection.execute('PRAGMA table_info(ws_pairs)')}
        if 'kind' in fields:
            connection.execute("CREATE TABLE ws_pairs_compat(code TEXT PRIMARY KEY,expires REAL NOT NULL)")
            connection.execute("INSERT INTO ws_pairs_compat SELECT code,expires FROM ws_pairs WHERE kind='host'")
            connection.execute('DROP TABLE ws_pairs');connection.execute('ALTER TABLE ws_pairs_compat RENAME TO ws_pairs')
        if connection.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='connection_requests'").fetchone():
            connection.execute("UPDATE connection_requests SET state=CASE WHEN state='running' THEN 'unknown' ELSE 'expired' END WHERE state IN ('queued','running')")


def workshop_nginx_plan(text):
    import re
    marker='    location /cloud/ {'
    if text.count(marker)!=1:raise RuntimeError('Known cloud nginx route not found; retained')
    body=re.search(r'(?m)^    location /cloud/ \{\s*([^{}]*)^    \}',text)
    if not body or 'proxy_pass http://127.0.0.1:8090;' not in body[1]:raise RuntimeError('Cloud proxy ownership differs; retained')
    for route, wanted in (
        ('location /cloud/workshop/', 'client_max_body_size 13m; proxy_pass http://127.0.0.1:8090; proxy_read_timeout 30s;'),
        ('location = /cloud/messaging/onebot','return 403;'),
    ):
        block = '    '+route+' { '+wanted+' }'
        pattern=r'(?m)^    '+re.escape(route)+r'\s*\{([^{}]*)\}'
        found=list(re.finditer(pattern,text))
        if not found:
            text=text.replace(marker,block+'\n\n'+marker,1)
        else:
            current=' '.join(found[0][1].split())
            if len(found)!=1 or current not in (wanted,wanted.replace('13m;', '1m;')):
                raise RuntimeError('Existing nginx route differs; retained')
            if current!=wanted:
                text=text[:found[0].start()]+block+text[found[0].end():]
    return text

def ensure_workshop_nginx():
    path=Path('/etc/nginx/sites-available/kivotos-ntfy')
    if path.is_symlink() or not path.is_file() or path.stat().st_uid!=0:raise RuntimeError('Known nginx site ownership unavailable')
    original=path.read_text();updated=workshop_nginx_plan(original)
    if updated==original:return False
    command(['nginx','-t'])
    backup=path.with_name(path.name+'.before-python-workshop-'+str(int(time.time())))
    fd=os.open(backup,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w') as f:f.write(original)
    try:
        path.write_text(updated);command(['nginx','-t']);command(['systemctl','reload','nginx'])
    except Exception:
        path.write_text(original);command(['nginx','-t'],check=False);command(['systemctl','reload','nginx'],check=False);raise
    print(json.dumps(dict(stage='workshop-proxy-ready',bodyLimitBytes=13*1024*1024,existingCloudLimitUnchanged=True,nginxReloaded=True)),flush=True)
    return True


def main():
    global UPDATE_STAGE,SERVICE_STOP_SUBMITTED
    UPDATE_STAGE='package-verification';SERVICE_STOP_SUBMITTED=False
    folder=Path(__file__).resolve().parent
    manifest=verify_package(folder)
    print('1/4 Package verified; run isolated tests (no model requests).',flush=True)
    UPDATE_STAGE='isolated-tests'
    run_isolated_tests(folder)
    if '--check-package' in sys.argv:
        print(json.dumps({'packageVerified':True,'testsPassed':True,'serviceChanged':False})); return
    UPDATE_STAGE='installed-service-verification'
    if os.geteuid()!=0:
        raise RuntimeError('Run this updater in the original server root terminal')
    installed=Path('/opt/kivotos/server.py')
    # Capture the exact version that will be backed up, then require it again before stopping.
    previous_digest=verify_installed(installed,manifest['files']['server.py'])
    already=previous_digest==manifest['files']['server.py']
    if command(['systemctl','is-active','--quiet','kivotos'],check=False).returncode:
        raise RuntimeError('Kivotos service is not active; no automatic start submitted')
    user=command(['systemctl','show','kivotos','--property=User','--value']).stdout.strip()
    executable=command(['systemctl','show','kivotos','--property=ExecStart','--value']).stdout
    if user!='kivotos' or '/opt/kivotos/server.py' not in executable:
        raise RuntimeError('Unexpected service identity; no service action submitted')
    ensure_workshop_nginx()
    if already:
        if not readiness(): raise RuntimeError('Installed version matches but readiness is not confirmed; no restart submitted')
        print(json.dumps({'schema':'kivotos-proactive-updated-v9','ready':True,'presenceVersion':1,'deviceSyncVersion':1,'alreadyUpdated':True,'serviceRestarted':False,'qqChunkedCallbackVerified':QQ_CALLBACK_VERIFIED}));return
    database=Path('/var/lib/kivotos/state.db')
    if database.is_symlink() or not database.is_file():
        raise RuntimeError('Expected existing database not found; no service action submitted')
    backup=Path(tempfile.mkdtemp(prefix='proactive-backup-',dir='/var/lib/kivotos'))
    os.chmod(backup,0o700)
    shutil.copy2(installed,backup/'server.py')
    stat=installed.stat()
    print('2/4 Back up the current code and database; stop only kivotos.',flush=True)
    stopped=False
    try:
        with sqlite3.connect('file:'+str(database)+'?mode=ro',uri=True) as source, sqlite3.connect(backup/'state.db') as target:
            source.backup(target)
        os.chmod(backup/'state.db',0o600)
        verify_installed(installed,manifest['files']['server.py'],expected_digest=previous_digest)
        stopped=True
        UPDATE_STAGE='stop-current-service';SERVICE_STOP_SUBMITTED=True
        command(['systemctl','stop','kivotos'])
        UPDATE_STAGE='install-server-code'
        print('3/4 Install companion scheduler; preserve keys, history, nginx, SSH and OpenClaw.',flush=True)
        fd,name=tempfile.mkstemp(prefix='.kivotos-server-',dir=installed.parent)
        temp=Path(name)
        try:
            with os.fdopen(fd,'wb') as handle:
                handle.write((folder/'server.py').read_bytes())
            os.chmod(temp,stat.st_mode & 0o777)
            os.chown(temp,stat.st_uid,stat.st_gid)
            os.replace(temp,installed)
        finally:
            temp.unlink(missing_ok=True)
        UPDATE_STAGE='start-updated-service'
        command(['systemctl','start','kivotos'])
        print('4/4 Verify authenticated local scheduler status.',flush=True)
        UPDATE_STAGE='updated-service-readiness'
        if not readiness(): raise RuntimeError('Updated scheduler did not confirm readiness')
        stopped=False
        print(json.dumps({'schema':'kivotos-proactive-updated-v9','ready':True,'presenceVersion':1,'deviceSyncVersion':1,'serviceRestarted':True,
                          'databasePreserved':True,'backup':str(backup),'openclawRestarted':False,'credentialsChanged':False,
                          'qqChunkedCallbackVerified':QQ_CALLBACK_VERIFIED,'qqContainerRestarted':False,'messageSent':False,'modelCalled':False}))
    except Exception:
        if stopped:
            command(['systemctl','stop','kivotos'],check=False)
            cancel_qq_proactive_before_rollback(database)
            if previous_digest==PYTHON_WORKSHOP_BASELINE:restore_legacy_workshop_shape(database)
            shutil.copy2(backup/'server.py',installed)
            command(['systemctl','start','kivotos'],check=False)
            print('Previous server code restored; live message database retained. No automatic task retry submitted.',flush=True)
        raise

if __name__=='__main__':
    try:
        os.chdir(Path(__file__).resolve().parent)
        if '--isolated-tests-worker' in sys.argv:sys.exit(isolated_tests_worker())
        main()
    except Exception as error:
        print(json.dumps({'schema':'kivotos-proactive-update-error-v9','ready':False,'errorType':type(error).__name__,
                          'stage':UPDATE_STAGE,'serviceStopSubmitted':SERVICE_STOP_SUBMITTED,
                          'testCompleted':PREFLIGHT_STATS.get('completed',0),'testTotal':PREFLIGHT_STATS.get('total',0),'currentTest':PREFLIGHT_STATS.get('currentTest'),
                          'message':str(error) if isinstance(error,RuntimeError) else 'Update not confirmed; retain this output.'}),flush=True)
        sys.exit(1)
