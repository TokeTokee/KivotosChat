import os
import tempfile
import unittest
import threading
import json
import urllib.request
import urllib.error
from unittest.mock import patch
import server

class WorkshopHeaderTests(unittest.TestCase):
    def test_worker_http_authentication_with_initialized_tables(self):
        import hashlib
        import io
        from types import SimpleNamespace
        from unittest.mock import Mock

        token = "t" * 40
        digest = hashlib.sha256(token.encode()).hexdigest()
        with tempfile.TemporaryDirectory() as tmp, patch.object(server, "DB", os.path.join(tmp, "workers.db")):
            server.init()
            with server.db() as c:
                server.hm_init(c)
                c.execute("INSERT INTO ws_workers(id,secret,enabled,last_seen,name) VALUES(?,?,1,0,'worker')", ("ws", digest))
                c.execute("INSERT INTO hm_workers(id,secret,enabled,last_seen) VALUES(?,?,1,0)", ("hm", digest))
            for endpoint, action in ((server.ws_http, "ping"), (server.hm_http, "work")):
                for secret, expected in ((token, 200), ("x"*40, 401), (None, 401)):
                    with self.subTest(endpoint=endpoint.__name__, expected=expected, authenticated=secret is not None):
                        body = json.dumps(dict(action=action, ready=False)).encode()
                        headers = {"Content-Length":str(len(body))}
                        if secret is not None:
                            headers["Authorization"]="Bearer "+secret
                        stream = io.BytesIO(body)
                        handler = SimpleNamespace(headers=headers, connection=Mock(), rfile=stream, reply=Mock())
                        endpoint(handler)
                        self.assertEqual(expected, handler.reply.call_args.args[0])
                        if secret is not None and expected == 401:
                            self.assertEqual(0, stream.tell())

    def test_bad_authentication_returns_before_reading_request_body(self):
        from types import SimpleNamespace
        from unittest.mock import Mock
        for endpoint in (lambda h: server.ws_http(h, True), server.ws_http, server.hm_http):
            with self.subTest(endpoint=endpoint), patch.dict(os.environ, KIVOTOS_TOKEN='local-test'):
                handler=SimpleNamespace(headers={'Authorization':'invalid','Content-Length':'3000'},rfile=Mock(),reply=Mock())
                endpoint(handler)
                self.assertEqual(401,handler.reply.call_args.args[0])
                handler.rfile.read.assert_not_called()


class SchedulingTests(unittest.TestCase):
    def setUp(self):
        clock = patch.object(server.time, 'time', return_value=server.dt.datetime(2026,10,25,12,tzinfo=server.TZ).timestamp())
        clock.start()
        self.addCleanup(clock.stop)
        self.tmp = tempfile.TemporaryDirectory()
        server.DB = os.path.join(self.tmp.name, 'test.db')
        server.init()
        self.p = dict(id='role', name='角色', persona='设定', memories='', enabled=True,
                      messages=[], settings=dict(min=1, max=1, start=0, end=23, limit=2))
        server.save_role(self.p)

    def tearDown(self):
        self.tmp.cleanup()

    def ready(self):
        with server.db() as c:
            c.execute('UPDATE roles SET next=0')

    def test_repeated_sync_does_not_reset_deadline(self):
        self.ready()
        server.save_role(self.p)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT next FROM roles').fetchone()[0], 0)

    @patch.dict(os.environ, {'NTFY_TOKEN': 'fake'})
    def test_notification_failure_does_not_regenerate(self):
        self.ready()
        with patch.object(server, 'due', side_effect=lambda p, r, n: not r['waiting']), patch.object(server, 'generate', return_value='hello') as gen, patch.object(server, 'post', side_effect=OSError):
            server.tick(); server.tick()
            self.assertEqual(gen.call_count, 1)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0], 1)

    def test_pause_discards_inflight_reply(self):
        self.ready()
        def generate(p):
            server.save_role(dict(p, enabled=False))
            return 'stale'
        with patch.object(server, 'due', return_value=True), patch.object(server, 'generate', side_effect=generate):
            server.tick()
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0], 0)

    def test_new_user_message_releases_waiting(self):
        with server.db() as c:
            c.execute("INSERT INTO messages(id,role,text,time,notified) VALUES('m','role','hello',1000,1)")
            c.execute('UPDATE roles SET waiting=1')
        server.save_role(dict(self.p, messages=[dict(id='u',text='回复',mine=True,time=2000)]))
        with server.db() as c:
            self.assertEqual(c.execute('SELECT waiting FROM roles').fetchone()[0], 0)

    def test_limits_reject_invalid_values(self):
        with self.assertRaises(AssertionError):
            server.validate(dict(self.p, settings=dict(self.p['settings'], limit=101)))

    def test_mode_roundtrip_and_invalid_mode(self):
        server.save_role(dict(self.p, mode='dialogue'))
        with server.db() as c:
            saved = json.loads(c.execute('SELECT body FROM roles').fetchone()[0])
        self.assertEqual(saved['mode'], 'dialogue')
        self.assertEqual(saved['memories'], self.p['memories'])
        with self.assertRaises(AssertionError):
            server.validate(dict(self.p, mode='invalid'))

    def test_legacy_role_without_mode_is_accepted(self):
        self.assertNotIn('mode', server.validate(self.p))

    @patch.dict(os.environ, {'NTFY_TOKEN': 'test'})
    def test_due_event_wins_over_random_and_is_sent_once(self):
        with server.db() as c:
            c.execute("INSERT INTO events VALUES('e','role','dinner',?,'dialogue','pending')", (server.time.time()-1,))
        with patch.object(server, 'generate', return_value='Dinner time') as gen, patch.object(server, 'post', return_value=b'{}'):
            server.tick(); server.tick()
            self.assertEqual(gen.call_count, 1)
            self.assertEqual(gen.call_args.args[0]['mode'], 'dialogue')
        with server.db() as c:
            self.assertEqual(c.execute('SELECT state FROM events').fetchone()[0], 'sent')
            self.assertEqual(c.execute('SELECT mode FROM messages').fetchone()[0], 'dialogue')

    def test_future_event_suppresses_random(self):
        with server.db() as c:
            c.execute("INSERT INTO events VALUES('e','role','dinner',?,'story','pending')", (server.time.time()+3600,))
        with patch.object(server, 'due', return_value=True), patch.object(server, 'generate') as gen:
            server.tick()
            gen.assert_not_called()

    def test_quiet_hours_quota_and_awaiting_reply(self):
        now = server.dt.datetime(2026, 10, 13, 12, tzinfo=server.TZ).timestamp()
        row = dict(waiting=0, attempts=0, day='2026-10-13', next=0)
        self.assertTrue(server.due(self.p, row, now))
        self.assertFalse(server.due(self.p, dict(row, attempts=2), now))
        self.assertFalse(server.due(self.p, dict(row, waiting=1), now))
        self.assertFalse(server.due(dict(self.p, messages=[dict(mine=True,time=0)]), row, now))
        self.assertFalse(server.due(self.p, row, now + 11*3600))

    def test_failed_generation_consumes_attempt(self):
        self.ready()
        with patch.object(server, 'due', return_value=True), patch.object(server, 'generate', side_effect=TimeoutError):
            server.tick()
        with server.db() as c:
            row = c.execute('SELECT attempts,error FROM roles').fetchone()
            self.assertEqual(row['attempts'], 1)
            self.assertIn('TimeoutError', row['error'])

    @patch.dict(os.environ, {'NTFY_TOKEN': 'test-token'})
    def test_notification_routes_to_its_role_without_secrets_in_link(self):
        with server.db() as c:
            c.execute("INSERT INTO messages(id,role,text,time,notified) VALUES('m','role','hello',1000,0)")
        with patch.object(server, 'due', return_value=False), patch.object(server, 'post', return_value=b'{}') as post:
            server.tick()
            headers = post.call_args.args[2]
            self.assertEqual(headers['Click'], 'kivotoschat://chat/role/story/m')
            self.assertNotIn('test-token', headers['Click'])
            self.assertNotIn(b'hello', post.call_args.args[1])

    @patch.dict(os.environ, {'KIVOTOS_TOKEN': 'test-token'})
    def test_inbox_is_authenticated_read_only_and_repeatable(self):
        with server.db() as c:
            c.execute("INSERT INTO messages(id,role,text,time,notified) VALUES('m','role','hello',1000,1)")
            c.execute('UPDATE roles SET waiting=1')
            before = tuple(c.execute('SELECT * FROM roles').fetchone())
        # Exercise the real HTTP handler without a listening socket.
        import io
        def request(token):
            handler = object.__new__(server.Handler)
            handler.headers = {'Authorization': token, 'Content-Length': '13'}
            handler.path = '/cloud/inbox'
            handler.rfile = io.BytesIO(b'{"id":"role"}')
            handler.connection = unittest.mock.Mock()
            handler.reply = unittest.mock.Mock()
            handler.do_POST()
            return handler.reply.call_args.args
        self.assertEqual(request('wrong')[0], 401)
        for _ in range(2):
            status, result = request('Bearer test-token')
            self.assertEqual(status, 200)
            self.assertEqual(result['messages'][0]['id'], 'm')
        with server.db() as c:
            self.assertEqual(tuple(c.execute('SELECT * FROM roles').fetchone()), before)

if __name__ == '__main__':
    unittest.main()





class HermesRelayTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        server.DB=os.path.join(self.tmp.name,'hermes.db');server.init()
        self.thread='role';self.job_id='6427b4e0-946d-47e7-ab7f-51b0517c377d'
    def owner(self,action,**values):return server.ws_owner_rpc(dict(action='hermes-'+action,**values))
    def pair(self):
        code=self.owner('pair')['code'];return server.hm_worker(dict(action='pair',code=code),'')
    def submit(self,text='hello'):return self.owner('submit',id=self.job_id,thread=self.thread,text=text)['job']
    def work(self,worker,ready=True):return server.hm_worker(dict(action='work',ready=ready),'Bearer '+worker['token'])['job']
    def update(self,worker,job,state,seq=1,**values):
        return server.hm_worker(dict(action='update',id=job['id'],claim=job['claim'],state=state,seq=seq,**values),'Bearer '+worker['token'])
    def test_text_idempotency_and_changed_text_rejected(self):
        self.submit();self.submit()
        with self.assertRaises(AssertionError):self.submit('other')
        self.assertEqual(len(self.owner('list',thread=self.thread)['jobs']),1)
    def test_pair_is_one_use_and_is_not_python_worker_scope(self):
        code=self.owner('pair')['code'];worker=server.hm_worker(dict(action='pair',code=code),'')
        with self.assertRaises(AssertionError):server.hm_worker(dict(action='pair',code=code),'')
        with self.assertRaises(AssertionError):server.ws_worker_rpc(dict(action='ping'),'Bearer '+worker['token'])
        with server.db() as c:
            self.assertNotIn(worker['token'],str([tuple(r) for r in c.execute('SELECT * FROM hm_workers')]))
    def test_offline_gateway_does_not_claim_and_claim_is_stable(self):
        worker=self.pair();self.submit();self.assertIsNone(self.work(worker,False))
        a=self.work(worker);b=self.work(worker)
        self.assertEqual(a['claim'],b['claim']);self.assertEqual(a['id'],b['id'])
    def test_result_is_bound_to_worker_claim_and_remote_id(self):
        worker=self.pair();self.submit();job=self.work(worker)
        bad=dict(job,claim='other')
        with self.assertRaises(AssertionError):self.update(worker,bad,'completed',output='no')
        self.update(worker,job,'running',runId='run_original')
        with self.assertRaises(AssertionError):self.update(worker,job,'completed',seq=2,runId='run_other',output='no')
    def test_stop_before_claim_does_not_send_to_pc(self):
        worker=self.pair();self.submit();result=self.owner('stop',id=self.job_id,thread=self.thread)
        self.assertEqual(result['job']['state'],'cancelled');self.assertIsNone(self.work(worker))
    def test_stop_during_execution_waits_for_ack_and_does_not_downgrade_final(self):
        worker=self.pair();self.submit();job=self.work(worker)
        self.owner('stop',id=self.job_id,thread=self.thread)
        self.update(worker,job,'running',runId='run_1')
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['state'],'stopping')
        self.update(worker,job,'completed',seq=2,runId='run_1',output='done')
        self.update(worker,job,'running',seq=3,runId='run_1')
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['output'],'done')
    def test_repairing_connection_never_reassigns_started_task(self):
        worker=self.pair();self.submit();self.work(worker)
        other=self.pair();self.assertIsNone(self.work(other))
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['state'],'unknown')
        with self.assertRaises(AssertionError):self.work(worker)
    def test_query_cannot_cross_thread_and_has_no_claim_secret(self):
        self.submit()
        with self.assertRaises(AssertionError):self.owner('get',id=self.job_id,thread='other')
        row=self.owner('list',thread=self.thread)['jobs'][0]
        self.assertNotIn('claim',row);self.assertNotIn('worker',row)
    def test_failed_output_is_not_published(self):
        worker=self.pair();self.submit();job=self.work(worker);self.update(worker,job,'failed',output='not final')
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['output'],'')
    def test_repeated_init_and_reconnect_preserve_jobs(self):
        self.submit()
        for _ in range(3):self.owner('status')
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['prompt'],'hello')

    def test_upgrader_can_report_test_identity_after_setup(self):
        self.assertTrue(callable(self.id))
        self.assertIn("HermesRelayTests",self.id())


class HermesRoleRelayTests(unittest.TestCase):
    setUp=HermesRelayTests.setUp
    owner=HermesRelayTests.owner
    pair=HermesRelayTests.pair
    submit=HermesRelayTests.submit
    work=HermesRelayTests.work
    update=HermesRelayTests.update
    def messages(self):return [dict(role='system',content='角色A。已确认记忆：喜欢热茶。'),dict(role='user',content='喝什么？'),dict(role='system',content='只返回JSON message字段。')]
    def chat(self,messages=None):return self.owner('chat-submit',id=self.job_id,thread=self.thread,messages=messages or self.messages())['job']
    def test_role_context_is_stored_but_not_returned_in_public_list(self):
        worker=self.pair();job=self.chat();self.assertNotIn('role_context',job)
        self.assertIsNone(self.work(worker))
        claimed=server.hm_worker(dict(action='work',ready=True,linkVersion=2),'Bearer '+worker['token'])['job']
        self.assertEqual(claimed['context'],self.messages());self.assertEqual(claimed['kind'],'chat')
        self.assertNotIn('context',self.owner('list',thread=self.thread)['jobs'][0])
    def test_old_worker_does_not_consume_role_jobs(self):
        worker=self.pair();self.chat();self.assertIsNone(self.work(worker))
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['state'],'queued')
    def test_changed_role_context_cannot_reuse_original_id(self):
        self.chat();changed=self.messages();changed[0]['content']='different role'
        with self.assertRaises(AssertionError):self.chat(changed)
    def test_large_history_is_preserved_and_invalid_context_is_refused(self):
        value=self.messages();value[1]['content']='x'*5000
        self.chat(value)
        with server.db() as c:self.assertEqual(json.loads(c.execute('SELECT role_context FROM hm_jobs WHERE id=?',(self.job_id,)).fetchone()[0]),value)
        bad=self.messages();bad[0]['tools']='not allowed'
        with self.assertRaises(AssertionError):server.hm_context(bad)
    def test_drain_waits_for_existing_task_and_prevents_new_claims(self):
        worker=self.pair();self.submit();job=self.work(worker)
        result=server.hm_worker(dict(action='drain',enabled=True),'Bearer '+worker['token']);self.assertEqual(result['activeJobs'],1)
        self.update(worker,job,'completed',output='done')
        result=server.hm_worker(dict(action='drain',enabled=True),'Bearer '+worker['token']);self.assertEqual(result['activeJobs'],0)
        other='6427b4e0-946d-47e7-ab7f-51b0517c377e';self.owner('submit',id=other,thread=self.thread,text='next')
        self.assertIsNone(self.work(worker))
        server.hm_worker(dict(action='drain',enabled=False),'Bearer '+worker['token']);self.assertEqual(self.work(worker)['id'],other)

    def test_readiness_reason_is_bounded_and_survives_status_reads(self):
        worker=self.pair()
        server.hm_worker(dict(action='work',ready=False,readyReason='authentication-refused',linkVersion=2),'Bearer '+worker['token'])
        status=self.owner('status')['worker']
        self.assertTrue(status['connected']);self.assertFalse(status['ready']);self.assertEqual(status['readyReason'],'authentication-refused')
        with self.assertRaises(AssertionError):server.hm_worker(dict(action='work',ready=False,readyReason='secret raw exception',linkVersion=2),'Bearer '+worker['token'])

class HermesWorkshopTests(unittest.TestCase):
    def setUp(self):
        import uuid
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        server.DB=os.path.join(self.tmp.name,'workshop.db');server.init();self.job_id=str(uuid.uuid4())
        self.post=patch.object(server,'post',side_effect=AssertionError('No cloud inference')).start();self.addCleanup(patch.stopall)
    def create(self,**extra):
        p=dict(action='create',id=self.job_id,prompt='绘制一盒草莓牛奶，并附CSV',generationBackend='hermes',executionTarget='android',inputs=[dict(name='数据.csv',text='x,y\n1,2')],hermesContext='本角色已确认偏好：粉色')
        p.update(extra);return server.ws_owner_rpc(p)
    def job(self):return server.ws_owner_rpc(dict(action='job',id=self.job_id))['jobs'][0]
    def pair(self):
        code=server.hm_owner(dict(action='hermes-pair'))['code'];return server.hm_worker(dict(action='pair',code=code),'')
    def complete_generation(self,output=None):
        worker=self.pair();job=server.hm_worker(dict(action='work',ready=True,linkVersion=2),'Bearer '+worker['token'])['job']
        self.assertIsNotNone(job);self.assertEqual(job['kind'],'chat')
        server.hm_worker(dict(action='update',id=job['id'],claim=job['claim'],seq=1,state='completed',runId='run_test',output=output or json.dumps(dict(title='草莓牛奶',code="open('/output/result.csv','w').write(INPUT_FILES['数据.csv'])"),ensure_ascii=False)),'Bearer '+worker['token'])
        server.ws_hermes_tick();return job
    def test_creation_is_atomic_idempotent_and_never_calls_cloud(self):
        a=self.create();b=self.create();self.assertTrue(b['duplicate']);self.assertEqual(a['id'],b['id']);self.post.assert_not_called()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],1);self.assertEqual(c.execute('SELECT attempts FROM ws_daily').fetchone()[0],1)
    def test_changed_prompt_data_target_and_context_cannot_reuse_id(self):
        self.create()
        for extra in [dict(prompt='different'),dict(inputs=[]),dict(executionTarget='auto'),dict(hermesContext='changed')]:
            with self.assertRaises(AssertionError):self.create(**extra)
    def test_offline_pc_keeps_same_original_and_no_executable_program(self):
        self.create();server.ws_hermes_tick();j=self.job();self.assertEqual(j['state'],'generating');self.assertEqual(j['code'],'');self.assertFalse(j['hermesOnline'])
        with server.db() as c:self.assertIsNone(server.ws_claim(c,'android')['job']);self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],1)
    def test_current_worker_receives_frozen_goal_inputs_and_role_reference(self):
        self.create();worker=self.pair();j=server.hm_worker(dict(action='work',ready=True,linkVersion=2),'Bearer '+worker['token'])['job']
        payload=json.loads(j['context'][-1]['content']);self.assertEqual(payload['inputFiles']['数据.csv'],'x,y\n1,2');self.assertIn('粉色',payload['characterReference'])
        self.assertNotIn('context',self.job());self.assertNotIn('role_context',self.job())
    def test_only_validated_program_enters_existing_executor(self):
        self.create();self.complete_generation();j=self.job();self.assertEqual(j['state'],'queued');self.assertTrue(j['code'].startswith('INPUT_FILES = json.loads('))
        with server.db() as c:claimed=server.ws_claim(c,'android')['job']
        self.assertEqual(claimed['id'],self.job_id);self.assertIn('/output/result.csv',claimed['code'])
    def test_program_output_uses_existing_file_hash_and_artifact_flow(self):
        import base64,hashlib
        self.create();self.complete_generation()
        with server.db() as c:
            claim=server.ws_claim(c,'android')['job']
            server.ws_complete(c,dict(id=self.job_id,claim=claim['claim'],result=dict(ok=True,files=[dict(name='结果.csv',data=base64.b64encode(b'x,y\n1,2').decode())])),'android')
        j=self.job();self.assertEqual(j['state'],'complete');self.assertEqual(j['files'][0]['sha256'],hashlib.sha256(b'x,y\n1,2').hexdigest())
        raw=server.ws_owner_rpc(dict(action='artifact',id=self.job_id,idx=0));self.assertEqual(base64.b64decode(raw['data']),b'x,y\n1,2')
    def test_malformed_result_never_executes_or_regenerates(self):
        self.create();self.complete_generation('{"message":"done"}');server.ws_hermes_tick();j=self.job();self.assertEqual(j['state'],'failed');self.assertEqual(j['code'],'')
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],1)
        self.post.assert_not_called()
    def test_cancelled_before_codegen_stops_original_hermes_job(self):
        self.create();server.ws_owner_rpc(dict(action='cancel',id=self.job_id));server.ws_hermes_tick()
        self.assertEqual(self.job()['state'],'cancelled')
        with server.db() as c:self.assertEqual(c.execute('SELECT state FROM hm_jobs').fetchone()[0],'cancelled')
    def test_late_completed_generation_cannot_revive_cancelled_program(self):
        self.create();worker=self.pair();h=server.hm_worker(dict(action='work',ready=True,linkVersion=2),'Bearer '+worker['token'])['job']
        server.ws_owner_rpc(dict(action='cancel',id=self.job_id))
        server.hm_worker(dict(action='update',id=h['id'],claim=h['claim'],seq=1,state='completed',output='{"title":"x","code":"pass"}'),'Bearer '+worker['token'])
        server.ws_hermes_tick();self.assertEqual(self.job()['state'],'cancelled');self.assertEqual(self.job()['code'],'')
    def test_worker_reconnect_does_not_duplicate_codegen(self):
        self.create();server.ws_hermes_tick();server.ws_hermes_tick();self.create()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],1)
    def test_unknown_generation_never_falls_back_to_cloud_or_executes(self):
        self.create()
        with server.db() as c:c.execute("UPDATE hm_jobs SET state='unknown'")
        server.ws_hermes_tick();self.assertEqual(self.job()['state'],'failed');self.assertEqual(self.job()['hermesGenerationState'],'unknown');self.post.assert_not_called()
    def test_explicit_one_repair_keeps_old_error_and_is_idempotent(self):
        self.create();self.complete_generation()
        with server.db() as c:
            claim=server.ws_claim(c,'android')['job'];server.ws_complete(c,dict(id=self.job_id,claim=claim['claim'],result=dict(ok=False,error='NameError: a')),'android')
        a=server.ws_owner_rpc(dict(action='workshop-hermes-repair',id=self.job_id));b=server.ws_owner_rpc(dict(action='workshop-hermes-repair',id=self.job_id))
        self.assertEqual(a['childId'],b['childId']);self.assertTrue(b['duplicate'])
        with server.db() as c:
            self.assertEqual(c.execute('SELECT error FROM ws_jobs WHERE id=?',(self.job_id,)).fetchone()[0],'NameError: a')
            self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],2)
            c.execute("UPDATE ws_jobs SET state='failed',error='TypeError' WHERE id=?",(a['childId'],))
        with self.assertRaises(AssertionError):server.ws_owner_rpc(dict(action='workshop-hermes-repair',id=a['childId']))
    def test_unknown_execution_is_not_eligible_for_repair(self):
        self.create();self.complete_generation()
        with server.db() as c:c.execute("UPDATE ws_jobs SET state='unknown' WHERE id=?",(self.job_id,))
        with self.assertRaises(AssertionError):server.ws_owner_rpc(dict(action='workshop-hermes-repair',id=self.job_id))
    def test_server_restart_preserves_linked_generation_ids(self):
        self.create();hid=self.job()['hermesJobId'];server.init();server.ws_recover_repairs();server.ws_hermes_tick()
        self.assertEqual(hid,self.job()['hermesJobId']);self.assertEqual(self.job()['state'],'generating')
    def test_mobile_status_identifies_generator_and_target(self):
        self.create();result=server.ws_owner_rpc(dict(action='mobile-status',ids=[self.job_id]))['jobs'][0]
        self.assertEqual(result['generationBackend'],'hermes');self.assertEqual(result['executionTarget'],'android');self.assertEqual(result['hermesGenerationState'],'queued')
    def test_existing_deterministic_phone_child_uuid_is_supported(self):
        import uuid
        self.job_id=str(uuid.uuid3(uuid.NAMESPACE_DNS,'phone-child'));self.create();self.assertEqual(self.job()['generationBackend'],'hermes')
    def test_quota_rejection_leaves_no_half_created_program(self):
        day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        with server.db() as c:c.execute('INSERT INTO ws_daily VALUES(?,30)',(day,))
        with self.assertRaises(AssertionError):self.create()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],0)


class PhoneLifeTests(unittest.TestCase):
    def setUp(self):
        self.f=SchedulingTests();self.f.setUp();self.p=dict(self.f.p);self.p['settings']=dict(self.p['settings'],lifeEvents=True,lifeMedia=False,lifePython=False,eventLimit=2,eventChance=100,extraParts=2)
        server.save_role(self.p)
    def tearDown(self):self.f.tearDown()
    def test_legacy_settings_do_not_enable_events(self):
        p=dict(self.p,settings=self.f.p['settings']);self.assertEqual(server.phone_life_material(p),{})
    def test_event_quota_is_reserved_once_and_survives_restart(self):
        a=server.phone_life_material(self.p);b=server.phone_life_material(self.p);server.init();self.assertEqual(server.phone_life_material(self.p),{})
        self.assertIn(a['kind'],['thought','callback','game']);self.assertNotEqual(a['kind'],b['kind'])
    def test_no_draw_does_not_consume_event_quota(self):
        self.p['settings']['eventChance']=0;self.assertEqual(server.phone_life_material(self.p),{})
        with server.db() as c:self.assertEqual(server.phone_life_status(c,'role',self.p['settings'])['remainingEvents'],2)
    def test_reset_events_keeps_next_time_and_unanswered(self):
        server.phone_life_material(self.p)
        with server.db() as c:
            before=c.execute('SELECT next FROM roles').fetchone()[0];c.execute('UPDATE outreach_state SET unanswered=2')
        r=server.phone_life_reset(dict(id='role',action='reset-events'));self.assertEqual(r['state']['phoneLife']['remainingEvents'],2);self.assertEqual(r['state']['unanswered'],2);self.assertEqual(r['state']['next'],before)
    def test_reset_attempts_does_not_trigger_messages(self):
        with server.db() as c:c.execute('UPDATE roles SET day=?,attempts=2',(server.phone_life_day(),))
        r=server.phone_life_reset(dict(id='role',action='reset-attempts'));self.assertEqual(r['messages'],[]);self.assertEqual(r['state']['remainingAttempts'],2)
    def test_reset_unknown_role_refused(self):
        with self.assertRaises(AssertionError):server.phone_life_reset(dict(id='missing',action='reset-events'))
    def test_python_not_in_ungranted_options(self):
        with patch.object(server.random,'choice',side_effect=lambda choices:choices[-1]):self.assertNotEqual(server.phone_life_material(self.p)['kind'],'python')
    def test_python_only_when_explicitly_allowed(self):
        self.p['settings']['lifePython']=True
        with patch.object(server.random,'choice',side_effect=lambda choices:choices[-1]):self.assertEqual(server.phone_life_material(self.p)['kind'],'python')
    def test_material_uses_confirmed_interest_and_actual_url(self):
        self.p['memories']='我喜欢钢琴';self.p['settings']['lifeMedia']=True
        with patch.object(server.random,'choice',side_effect=lambda choices:choices[-1]),patch.object(server,'companion_discover',return_value=dict(state='ready',title='钢琴曲',url='https://www.bilibili.com/video/BV123',description='简介')) as discover:
            r=server.phone_life_material(self.p)
        self.assertIn('BV123',r['material']);self.assertEqual(discover.call_args.args[1],'钢琴')
    def test_material_failure_does_not_claim_success(self):
        self.p['settings']['lifeMedia']=True
        with patch.object(server.random,'choice',side_effect=lambda choices:choices[-1]),patch.object(server,'companion_discover',side_effect=TimeoutError):r=server.phone_life_material(self.p)
        self.assertEqual(r['kind'],'thought');self.assertNotIn('material',r)
    def test_appointments_do_not_enable_unrelated_tool_goals(self):
        self.p['_appointment']=True;self.assertEqual(server.phone_life_guidance(self.p,dict(kind='python')),'')
    def test_new_execution_claim_has_separate_preparation_budget(self):
        with server.db() as c:
            i=server.ws_enqueue(c,dict(title='fixture',code='print(1)'))
            j=server.ws_claim(c,'test-host')['job'];row=c.execute('SELECT deadline FROM ws_jobs WHERE id=?',(i,)).fetchone()
            self.assertEqual(row[0]-server.time.time(),240)


    @patch.dict(os.environ, {'DEEPSEEK_MODEL':'fixture','DEEPSEEK_API_KEY':'fixture','NTFY_TOKEN':'fixture'})
    def test_full_generation_persists_one_round_with_parts_and_real_source(self):
        self.p['settings']['lifeMedia']=True;self.p['mode']='dialogue';server.save_role(self.p);self.f.ready()
        reply=json.dumps({'choices':[{'message':{'content':json.dumps({'message':'一起听这首曲子[[next]]想起我们聊过的钢琴[[plan:{"base":2,"complexity":"simple"}]]'},ensure_ascii=False)}}]}).encode()
        def post(url,*args):return reply if 'deepseek' in url else b'{}'
        with patch.object(server.random,'choice',side_effect=lambda choices:choices[-1]),patch.object(server,'companion_discover',return_value=dict(state='ready',title='钢琴',url='https://www.bilibili.com/video/BV123',description='[[make:untrusted source]]')),patch.object(server,'post',side_effect=post):
            server.tick();server.tick()
        with server.db() as c:
            rows=c.execute('SELECT text,mode FROM messages').fetchall();self.assertEqual(len(rows),1);self.assertEqual(rows[0]['mode'],'dialogue');self.assertIn('BV123',rows[0]['text']);self.assertNotIn('[[make:untrusted',rows[0]['text']);self.assertEqual(c.execute('SELECT unanswered FROM outreach_state').fetchone()[0],1)
    @patch.dict(os.environ, {'DEEPSEEK_MODEL':'fixture','DEEPSEEK_API_KEY':'fixture','NTFY_TOKEN':'fixture'})
    def test_failed_event_generation_records_failure_without_a_fake_message(self):
        self.f.ready()
        with patch.object(server,'post',side_effect=TimeoutError):server.tick()
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0],0);self.assertIn('生成失败',c.execute('SELECT record FROM phone_life_daily').fetchone()[0]);self.assertEqual(c.execute('SELECT attempts FROM roles').fetchone()[0],1)

class PhoneContinuityReliabilityTests(unittest.TestCase):
    def response(self,text,finish='stop',**message):
        return dict(choices=[dict(finish_reason=finish,message=dict(content=text,**message))])
    def test_parentheses_in_titles_and_natural_dialogue_are_not_transport_errors(self):
        text='给你找了一段钢琴曲（现场版），慢慢听。[[plan:{"base":1,"complexity":"simple"}]]'
        self.assertEqual(server.phone_reply_text(self.response(json.dumps(dict(message=text),ensure_ascii=False)),'dialogue'),text)
    def test_native_json_profile_is_used_for_phone_generation(self):
        f=SchedulingTests();f.setUp()
        try:
            p=dict(f.p,mode='dialogue')
            with patch.dict(os.environ,DEEPSEEK_MODEL='fixture-model',DEEPSEEK_API_KEY='fixture-key'),patch.object(server,'phone_life_material',return_value={}),patch.object(server,'post',return_value=json.dumps(self.response('{"message":"你好（附一个小想法）"}')).encode()) as post:
                self.assertIn('你好',server.generate(p));payload=json.loads(post.call_args.args[1])
            self.assertEqual(payload['response_format'],dict(type='json_object'));self.assertEqual(payload['thinking'],dict(type='disabled'));self.assertEqual(payload['max_tokens'],1600)
        finally:f.tearDown()
    def test_truncation_refusal_tools_and_reasoning_never_become_sent_speech(self):
        for response in (self.response('{"message":"部分"}',finish='length'),self.response('',refusal='no'),self.response('{"message":"x"}',tool_calls=[{}]),self.response('{"message":"<think>hidden</think>"}'),self.response('{"message":3}'),dict(error='gateway')):
            with self.assertRaises(server.PhoneGenerationError):server.phone_reply_text(response,'dialogue')
    def test_json_fence_and_story_plain_text_are_compatible(self):
        self.assertEqual(server.phone_reply_text(self.response('\ufeff```json\n{"message":"你好"}\n```'),'dialogue'),'你好')
        self.assertEqual(server.phone_reply_text(self.response('（轻声）你好'),'story'),'（轻声）你好')
    def seed(self,p):
        p['_phoneLifeKind']='video';p['_phoneLifeWarning']='素材未取得，改为文字；'
        with server.db() as c:c.execute('INSERT OR REPLACE INTO phone_life_daily VALUES(?,?,1,?)',(p['id'],server.phone_life_day(),'video：处理中'))
        return '聊个小想法'
    def test_saved_event_record_has_the_actual_inbox_id(self):
        f=SchedulingTests();f.setUp()
        try:
            f.ready()
            with patch.dict(os.environ,NTFY_TOKEN='fixture'),patch.object(server,'generate',side_effect=self.seed),patch.object(server,'post',return_value=b'{}'):server.tick()
            with server.db() as c:
                message=c.execute('SELECT id FROM messages').fetchone();record=c.execute('SELECT record FROM phone_life_daily').fetchone()[0]
            self.assertIsNotNone(message);self.assertIn('已写入手机收件箱',record);self.assertIn(message[0][:8],record);self.assertNotIn('客户端已收到',record)
        finally:f.tearDown()
    def test_quiet_hour_skip_has_a_terminal_record_and_no_inbox_message(self):
        f=SchedulingTests();f.setUp()
        try:
            f.ready()
            with patch.object(server,'due',return_value=True),patch.object(server,'generate',side_effect=self.seed),patch.object(server,'contact_window',return_value=False):server.tick()
            with server.db() as c:
                self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0],0)
                self.assertIn('免打扰',c.execute('SELECT record FROM phone_life_daily').fetchone()[0])
        finally:f.tearDown()
    def test_generation_failure_records_category_without_raw_provider_text(self):
        f=SchedulingTests();f.setUp()
        try:
            f.ready()
            def failure(p):self.seed(p);raise server.PhoneGenerationError('unfinished-response')
            with patch.object(server,'generate',side_effect=failure):server.tick()
            with server.db() as c:
                self.assertIn('模型输出未完成',c.execute('SELECT error FROM roles').fetchone()[0]);self.assertIn('未投递',c.execute('SELECT record FROM phone_life_daily').fetchone()[0])
        finally:f.tearDown()



class NativeFullSearchTests(unittest.TestCase):
    setUp=HermesRelayTests.setUp
    owner=HermesRelayTests.owner
    pair=HermesRelayTests.pair
    update=HermesRelayTests.update
    def submit(self,**extra):
        p=dict(operation='searchset',files=[dict(name='a.txt',text='data\nneedle')],keywords='needle');p.update(extra)
        return self.owner('native-submit',id=self.job_id,thread=self.thread,request=p)['job']
    def work(self,w,v=6,native=True):
        return server.hm_worker(dict(action='work',ready=False,linkVersion=v,nativeCatalog=dict(version=1,ready=native,reason='ready',source='a'*40,tools=[],checkedAt=server.time.time())),'Bearer '+w['token'])['job']
    def test_old_versions_cannot_claim_search(self):
        w=self.pair();self.submit()
        for v in (3,4,5):self.assertIsNone(self.work(w,v))
        j=self.work(w);self.assertEqual(j['kind'],'native-search');self.assertEqual(j['context']['operation'],'searchset')
    def test_no_search_without_verified_native_runtime(self):
        w=self.pair();self.submit();self.assertIsNone(self.work(w,native=False))
    def test_search_requires_terms_and_exact_copy_contract(self):
        for extra in (dict(keywords=''),dict(keywords='a b c d e f g'),dict(offset=1),dict(files=[dict(name='C:/a.txt',text='x')])):
            with self.assertRaises(AssertionError):self.submit(**extra)
    def test_immutable_original_and_cancel(self):
        w=self.pair();self.submit();self.submit()
        with self.assertRaises(AssertionError):self.submit(keywords='changed')
        self.owner('stop',id=self.job_id,thread=self.thread);self.assertIsNone(self.work(w))
    def test_result_is_retrieved_under_original_without_second_job(self):
        w=self.pair();self.submit();j=self.work(w)
        self.update(w,j,'completed',output='{"modelCalled":false,"operation":"readset"}')
        for _ in range(2):self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['state'],'completed')
        self.assertEqual(len(self.owner('list',thread=self.thread)['jobs']),1)
        self.assertEqual(self.owner('status')['nativeSearchVersion'],1)

class HermesNativeReadTests(unittest.TestCase):
    setUp=HermesRelayTests.setUp
    owner=HermesRelayTests.owner
    pair=HermesRelayTests.pair
    update=HermesRelayTests.update
    def native(self,**extra):
        value=dict(operation='read',name='资料.csv',text='name,value\nA,10')
        value.update(extra)
        return self.owner('native-submit',id=self.job_id,thread=self.thread,request=value)['job']
    def work3(self,worker,ready=False,native=True):
        return server.hm_worker(dict(action='work',ready=ready,linkVersion=3,nativeCatalog=dict(version=1,ready=native,reason='ready' if native else 'runtime-unverified',source='a'*40,tools=[],checkedAt=server.time.time())),'Bearer '+worker['token'])['job']
    def test_native_identity_is_immutable_and_data_not_in_public_summary(self):
        self.native();self.native()
        with self.assertRaises(AssertionError):self.native(text='different')
        row=self.owner('get',id=self.job_id,thread=self.thread)['job']
        self.assertEqual(row['kind'],'native');self.assertNotIn('name,value',str(row))
    def test_old_relay_cannot_claim_native_job(self):
        worker=self.pair();self.native()
        for version in (1,2):
            self.assertIsNone(server.hm_worker(dict(action='work',ready=True,linkVersion=version),'Bearer '+worker['token'])['job'])
    def test_native_library_can_work_when_text_gateway_not_ready(self):
        worker=self.pair();self.native();job=self.work3(worker,ready=False)
        self.assertEqual(job['kind'],'native');self.assertEqual(job['context']['name'],'资料.csv')
    def test_native_unavailable_leaves_original_queued(self):
        worker=self.pair();self.native();self.assertIsNone(self.work3(worker,native=False))
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['state'],'queued')
    def test_unknown_operation_paths_and_extra_authority_rejected(self):
        for value in (dict(operation='shell'),dict(operation='skill',name='../secret'),dict(operation='read',name='C:/a.txt',text='data'),dict(operation='read',name='a.txt',text='data',execute=True)):
            with self.assertRaises(AssertionError):self.owner('native-submit',id=self.job_id,thread=self.thread,request=value)
    def test_worker_inventory_is_bounded_and_distinguishes_permission(self):
        worker=self.pair();self.work3(worker)
        status=self.owner('status');self.assertEqual(status['nativeReadVersion'],3)
        self.assertFalse(status['worker']['ready']);self.assertTrue(status['worker']['nativeCatalog']['ready']);self.assertFalse(status['toolsEnabled'])
        with self.assertRaises(AssertionError):
            server.hm_worker(dict(action='work',ready=True,linkVersion=3,nativeCatalog=dict(version=1,ready=True,reason='ready',source='secret',tools=[],checkedAt=1)),'Bearer '+worker['token'])
    def test_cancelled_native_request_is_never_delivered(self):
        worker=self.pair();self.native();self.owner('stop',id=self.job_id,thread=self.thread)
        self.assertIsNone(self.work3(worker))
    def test_native_failed_output_is_not_published(self):
        worker=self.pair();self.native();job=self.work3(worker)
        self.update(worker,job,'failed',output='invalid native data')
        self.assertEqual(self.owner('get',id=self.job_id,thread=self.thread)['job']['output'],'')
    def test_native_request_does_not_enable_text_or_global_tools(self):
        worker=self.pair();self.owner('submit',id=self.job_id,thread=self.thread,text='hello')
        self.assertIsNone(self.work3(worker,ready=False))
    def test_migration_keeps_old_jobs_and_requires_v3_inventory(self):
        self.native()
        for _ in range(3):self.owner('status')
        self.assertEqual(len(self.owner('list',thread=self.thread)['jobs']),1)
        worker=self.pair()
        with self.assertRaises(AssertionError):server.hm_worker(dict(action='work',ready=True,linkVersion=3),'Bearer '+worker['token'])

import unittest
import test_server as fixtures
import server
class NativeResearchTests(unittest.TestCase):
    setUp=fixtures.HermesRelayTests.setUp
    owner=fixtures.HermesRelayTests.owner
    pair=fixtures.HermesRelayTests.pair
    def request(self,**extra):
        p=dict(operation='readset',files=[dict(name='a.txt',text='甲'),dict(name='b.txt',text='乙')],keywords='甲');p.update(extra);return p
    def submit(self,**extra):return self.owner('native-submit',id=self.job_id,thread=self.thread,request=self.request(**extra))['job']
    def work(self,w,v):return server.hm_worker(dict(action='work',ready=True,linkVersion=v,nativeCatalog=dict(version=1,ready=True,reason='ready',source='a'*40,tools=[],checkedAt=server.time.time())),'Bearer '+w['token'])['job']
    def test_v3_cannot_take_new_operation_but_v4_can(self):
        w=self.pair();self.submit();self.assertIsNone(self.work(w,3));j=self.work(w,4);self.assertEqual(j['kind'],'native-set');self.assertEqual(j['context']['files'][1]['text'],'乙')
    def test_readset_payload_stays_bound_to_original_id(self):
        self.submit();self.submit()
        with self.assertRaises(AssertionError):self.submit(keywords='changed')
    def test_duplicate_and_oversize_inputs_rejected(self):
        for rows in ([dict(name='a.txt',text='a'),dict(name='A.txt',text='b')],[dict(name='a.txt',text='x'*12000),dict(name='b.txt',text='x'*12000),dict(name='c.txt',text='x')]):
            with self.assertRaises(AssertionError):self.submit(files=rows)
    def test_v4_keeps_text_and_role_paths(self):
        w=self.pair();self.owner('chat-submit',id=self.job_id,thread=self.thread,messages=[dict(role='user',content='hello')]);self.assertEqual(self.work(w,4)['kind'],'chat')


class NativePageTests(unittest.TestCase):
    setUp=HermesRelayTests.setUp
    owner=HermesRelayTests.owner
    pair=HermesRelayTests.pair
    def submit(self,offset=201):return self.owner('native-submit',id=self.job_id,thread=self.thread,request=dict(operation='readpage',files=[dict(name='a.txt',text='data')],keywords='',offset=offset))['job']
    def work(self,w,v):return server.hm_worker(dict(action='work',ready=True,linkVersion=v,nativeCatalog=dict(version=1,ready=True,reason='ready',source='a'*40,tools=[],checkedAt=server.time.time())),'Bearer '+w['token'])['job']
    def test_old_worker_cannot_receive_page_operation(self):
        w=self.pair();self.submit();self.assertIsNone(self.work(w,4));self.assertEqual(self.work(w,5)['kind'],'native-page')
    def test_offset_boundaries_are_checked(self):
        for offset in (0,20001,True,1.5):
            with self.assertRaises(AssertionError):self.submit(offset)
    def test_same_id_cannot_read_a_different_page(self):
        self.submit()
        with self.assertRaises(AssertionError):self.submit(251)
    def test_original_cancel_does_not_read_another_page(self):
        w=self.pair();self.submit();self.owner('stop',id=self.job_id,thread=self.thread);self.assertIsNone(self.work(w,5))

class NativeDeliveryTests(unittest.TestCase):
    setUp = HermesRelayTests.setUp
    owner = HermesRelayTests.owner
    pair = HermesRelayTests.pair

    def test_authorized_chain_checks_original_evidence_allows_only_v7_and_validates_readback(self):
        import hashlib
        import json
        from uuid import uuid4
        w = self.pair()
        token = 'Bearer ' + w['token']
        thread = 'native-delivery:' + str(uuid4())
        read_id, decision_id, write_id = [str(uuid4()) for _ in range(3)]
        def work(version):
            return server.hm_worker(dict(action='work', ready=True, linkVersion=version,
                nativeCatalog=dict(version=1,ready=True,reason='ready',source='a'*40,tools=[],
                                   checkedAt=server.time.time())), token)['job']
        def complete(job, output):
            return server.hm_worker(dict(action='update', id=job['id'], claim=job['claim'], seq=1,
                state='completed', output=json.dumps(output, ensure_ascii=False)), token)
        self.owner('native-submit', id=read_id, thread=thread,
                   request=dict(operation='readpage',files=[dict(name='a.txt',text='输入')],keywords='',offset=1))
        evidence = dict(name='a.txt', content='1|输入')
        complete(work(6), dict(schema='kivotos-hermes-native-result-v1', documents=[evidence]))
        self.owner('chat-submit', id=decision_id, thread=thread,
                   messages=[dict(role='user', content=json.dumps(dict(goal='整理',readEvidence=evidence)))])
        complete(work(6), dict(tool='markdown', text='# 文档\n已整理。'))
        body = dict(operation='write-delivery', readId=read_id, decisionId=decision_id,
                    name='整理报告.md', text='# 文档\n已整理。')
        with self.assertRaises(AssertionError):
            self.owner('native-submit',id=write_id,thread=thread,request={**body,'name':'../secret.txt'})
        with self.assertRaises(AssertionError):
            self.owner('native-submit',id=write_id,thread=thread,request={**body,'text':'changed'})
        self.owner('native-submit', id=write_id, thread=thread, request=body)
        self.assertIsNone(work(6))
        pending = work(7)
        output = dict(schema='kivotos-hermes-delivery-v1', name=body['name'], text=body['text'],
                      size=len(body['text'].encode()), sha256=hashlib.sha256(body['text'].encode()).hexdigest())
        with self.assertRaises(AssertionError):
            complete(pending, {**output,'sha256':'bad'})
        complete(pending, output)
        self.assertEqual(output, json.loads(self.owner('get', id=write_id, thread=thread)['job']['output']))



class DeviceSyncRelayTests(unittest.TestCase):
    def test_sync_maintenance_removes_expired_ciphertext_without_clients(self):
        import tempfile
        from pathlib import Path
        from unittest.mock import patch
        import server
        pair, identity = 'a' * 64, 'd' * 64
        with tempfile.TemporaryDirectory() as root, patch.object(server, 'DB', str(Path(root, 'state.db'))):
            with patch.object(server.time, 'time', return_value=1700000000):
                server.device_sync_rpc(dict(pair=pair, side='desktop', put=[dict(id=identity, data='T'*1000, file=True)]))
            self.assertEqual(len(list(Path(root).rglob('*.part'))), 1)
            server.device_sync_maintenance()
            self.assertFalse(list(Path(root).rglob('*.part')))
            self.assertFalse(server.device_sync_rpc(dict(pair=pair, side='android'))['received'])

    def test_sync_receipt_removes_payload_after_destination_only(self):
        import tempfile
        from pathlib import Path
        from unittest.mock import patch
        import server
        pair, identity = 'a' * 64, 'd' * 64
        packet = dict(id=identity, data='T' * 1000, file=True)
        def request(side, **body):
            return server.device_sync_rpc(dict(pair=pair, side=side, **body))
        with tempfile.TemporaryDirectory() as root, patch.object(server, 'DB', str(Path(root, 'state.db'))):
            self.assertEqual(request('desktop', put=[packet])['accepted'], [identity])
            self.assertFalse(request('desktop', ack=[identity], check=[identity])['done'])
            self.assertEqual(request('android')['received'], [packet])
            self.assertEqual(request('android')['received'], [packet])
            self.assertEqual(len(list(Path(root).rglob('*.part'))), 1)
            self.assertFalse(request('android', ack=[identity])['received'])
            self.assertEqual(request('desktop', put=[packet], check=[identity])['done'], [identity])
            self.assertFalse(request('android')['received'])
            self.assertFalse(list(Path(root).rglob('*.part')))

    def test_sync_batches_prefer_text_and_do_not_cross_pair(self):
        import tempfile
        from pathlib import Path
        from unittest.mock import patch
        import server
        pair = 'a' * 64
        first = dict(id='b' * 64, data='T' * 700000, file=True)
        second = dict(id='c' * 64, data='Y' * 70000, file=False)
        large = dict(id='d' * 64, data='T' * 950000, file=True)
        with tempfile.TemporaryDirectory() as root, patch.object(server, 'DB', str(Path(root, 'state.db'))):
            server.device_sync_rpc(dict(pair=pair, side='android', put=[first, second]))
            self.assertEqual(server.device_sync_rpc(dict(pair=pair, side='desktop'))['received'], [second, first])
            self.assertFalse(server.device_sync_rpc(dict(pair='f'*64, side='desktop'))['received'])
            with self.assertRaises(ValueError):
                server.device_sync_rpc(dict(pair=pair, side='android', put=[large, large]))

class FileTransferTests(unittest.TestCase):
    def setUp(self):
        folder=tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root=__import__('pathlib').Path(folder.name)
        self.identity=str(server.uuid.uuid4())
        state=patch.object(server,'DB',str(self.root/'state.db'))
        state.start()
        self.addCleanup(state.stop)

    def call(self,action,**fields):
        return server.transfer_rpc(dict(action=action,id=self.identity,**fields))

    def begin(self,data,digest=None):
        import hashlib
        return self.call('begin',name='book.xlsx',size=len(data),
                         sha256=digest or hashlib.sha256(data).hexdigest())['file']

    def append(self,data,offset):
        import hashlib,base64
        return self.call('append',offset=offset,sha256=hashlib.sha256(data).hexdigest(),
                         chunk=base64.b64encode(data).decode('ascii'))['file']

    def finalized(self):
        import time
        self.assertEqual(self.call('finish')['file']['state'],'checking')
        for _ in range(100):
            state=self.call('status')['file']
            if state['state']!='checking':
                return state
            time.sleep(.02)
        self.fail('file check did not finish')

    def test_interruption_resumes_from_committed_offset_and_verifies_entire_file(self):
        import base64
        first=b'A'*server.TRANSFER_CHUNK
        tail=b'last bytes'
        data=first+tail
        self.assertEqual(self.begin(data)['offset'],0)
        self.assertEqual(self.append(first,0)['offset'],len(first))
        with self.assertRaises(server.TransferRejected):
            self.append(first,0)
        blob=self.root/'file-transfer-v1'/(self.identity+'.blob')
        with blob.open('ab') as stream:
            stream.write(b'uncommitted bytes')
        self.assertEqual(self.begin(data)['offset'],len(first))
        with self.assertRaises(server.TransferRejected):
            self.call('read',offset=0)
        self.append(tail,len(first))
        self.assertEqual(self.finalized()['state'],'complete')
        self.assertEqual(base64.b64decode(self.call('read',offset=0)['chunk']),first)
        self.assertEqual(base64.b64decode(self.call('read',offset=len(first))['chunk']),tail)
        self.assertEqual(self.call('finish')['file']['state'],'complete')
        self.assertEqual(blob.read_bytes(),data)

    def test_wrong_final_digest_is_never_exposed_as_download(self):
        self.begin(b'a', '0'*64)
        self.append(b'a',0)
        self.assertEqual(self.finalized()['state'],'checksum-failed')
        with self.assertRaises(server.TransferRejected):
            self.call('read',offset=0)

    def test_storage_and_clear_preserve_recent_transfers_and_unrelated_files(self):
        self.begin(b'old')
        self.append(b'old',0)
        self.assertEqual(self.finalized()['state'],'complete')
        old=self.identity
        self.identity=str(server.uuid.uuid4())
        self.begin(b'pending')
        self.append(b'pending',0)
        with server.db() as c:
            c.execute('UPDATE file_transfers SET updated=? WHERE id=?',
                      (server.time.time()-server.TRANSFER_ACTIVE_GRACE-60,old))
        cache=self.root/'file-transfer-v1'
        (cache/(str(server.uuid.uuid4())+'.blob')).write_bytes(b'orphan')
        outside=cache/'unrelated.blob'
        outside.write_bytes(b'keep')
        stats=server.transfer_rpc(dict(action='storage'))
        self.assertEqual(stats['storedBytes'],16)
        self.assertEqual(stats['reservedBytes'],10)
        cleared=server.transfer_rpc(dict(action='clear-cache'))
        self.assertEqual((cleared['deleted'],cleared['deletedBytes'],cleared['skipped']),(2,9,1))
        self.assertEqual(cleared['storedBytes'],7)
        self.assertEqual(self.call('status')['file']['offset'],7)
        self.assertEqual(outside.read_bytes(),b'keep')
        self.assertEqual(server.transfer_rpc(dict(action='clear-cache'))['deleted'],0)

    def test_expiry_and_manual_clear_preserve_inflight_checksum(self):
        self.begin(b'test')
        self.append(b'test',0)
        now=server.time.time()
        with server.TRANSFER_LOCK, server.db() as c:
            c.execute('UPDATE file_transfers SET updated=?',(now-server.TRANSFER_LIFETIME-1,))
            root=server.transfer_root()
            server.TRANSFER_CHECKING.add(self.identity)
            self.addCleanup(server.TRANSFER_CHECKING.discard,self.identity)
            self.assertEqual(server.transfer_cleanup(c,root,now)['skipped'],1)
            self.assertEqual(server.transfer_cleanup(c,root,now,clear=True)['skipped'],1)
            server.TRANSFER_CHECKING.discard(self.identity)
            result=server.transfer_cleanup(c,root,now)
            self.assertEqual((result['deleted'],result['deletedBytes']),(1,4))

    def test_download_refreshes_clear_grace_period(self):
        self.begin(b'file')
        self.append(b'file',0)
        self.finalized()
        with server.db() as c:
            c.execute('UPDATE file_transfers SET updated=?',
                      (server.time.time()-server.TRANSFER_ACTIVE_GRACE-60,))
        self.assertEqual(self.call('read',offset=0)['next'],4)
        cleared=server.transfer_rpc(dict(action='clear-cache'))
        self.assertEqual((cleared['deleted'],cleared['skipped']),(0,1))

    def qq_route(self):
        route=dict(id=str(server.uuid.uuid4()),kind='private',peer='123456',selfId='654321',enabled=True,
                   allowedUsers=['123456'],pythonWorkshop=True)
        server.init()
        with server.db() as c:
            c.execute('INSERT INTO im_routes(id,kind,peer,revision,body,updated,role) VALUES(?,?,?,?,?,?,?)',
                      (route['id'],route['kind'],route['peer'],1,server._kj(route),server.time.time(),'test-role'))
        return route

    def test_qq_attachment_requires_one_shot_arm_and_keeps_original_bytes(self):
        import base64
        route=self.qq_route()
        data=b'%PDF-1.7\nattachment bytes\n'
        first=dict(key='arm',route=route['id'],sender=route['peer'],revision=1,text='/中转接收')
        attached=dict(first,key='file',text='file')
        with server.db() as c:
            for job in (first,attached):
                c.execute("INSERT INTO im_events(key,route,revision,sender,text,state,created) VALUES(?,?,?,?,?,'processing',?)",
                          (job['key'],route['id'],1,route['peer'],job['text'],server.time.time()))
            c.execute("INSERT INTO im_file_imports VALUES(?,?,'pending')",
                      (attached['key'],server._kj([dict(name='sample.pdf',size=len(data),url='fixture')])))
            self.assertEqual(server.qq_input_command(c,attached),'import')
        config={'selfId':route['selfId']}
        with patch.object(server,'qq_config',return_value=config),patch.object(server,'qq_attachment_bytes',return_value=data) as fetch:
            server.qq_transfer_input(route,first,'transfer-arm',config)
            with server.db() as c:self.assertEqual(server.qq_input_command(c,attached),'transfer-file')
            server.qq_transfer_input(route,attached,'transfer-file',config)
            fetch.assert_called_once()
        row=server.transfer_rpc(dict(action='list'))['files'][0]
        self.assertEqual((row['state'],row['name']),('complete','sample.pdf'))
        self.assertEqual(base64.b64decode(server.transfer_rpc(dict(action='read',id=row['id'],offset=0))['chunk']),data)
        with server.db() as c:self.assertEqual(server.qq_input_command(c,attached),'import')

    def test_qq_outbound_refuses_stale_binding_and_never_retries_uncertain_send(self):
        route=self.qq_route()
        self.begin(b'file')
        self.append(b'file',0)
        self.assertEqual(self.finalized()['state'],'complete')
        request=str(server.uuid.uuid4())
        payload=dict(action='qq-send',id=self.identity,routeId=route['id'],revision=1,requestId=request)
        def api(action,body,config):
            if action=='get_login_info':return {'user_id':int(route['selfId'])}
            raise TimeoutError()
        with patch.object(server,'qq_config',return_value={'selfId':route['selfId']}),patch.object(server,'qq_api',side_effect=api) as api_calls:
            with self.assertRaises(server.TransferRejected):
                server.transfer_qq_rpc(dict(payload,revision=0))
            api_calls.assert_not_called()
            self.assertEqual(server.transfer_qq_rpc(payload)['state'],'unknown')
            self.assertEqual(server.transfer_qq_rpc(payload)['state'],'unknown')
            self.assertEqual(server.transfer_qq_rpc(dict(action='qq-send-status',requestId=request))['state'],'unknown')
            self.assertEqual([a.args[0] for a in api_calls.call_args_list],['get_login_info','upload_private_file'])
        with patch.object(server,'qq_config',return_value=None):
            row=server.transfer_qq_rpc(dict(action='qq-send-history'))['sends'][0]
        self.assertEqual((row['requestId'],row['name'],row['peer'],row['state']),(request,'book.xlsx',route['peer'],'unknown'))

    def test_qq_history_preserves_existing_unknown_records(self):
        with server.db() as c:
            c.execute('CREATE TABLE file_transfer_qq_sends(id TEXT PRIMARY KEY,file TEXT,route TEXT,revision INTEGER,state TEXT)')
            c.execute("INSERT INTO file_transfer_qq_sends VALUES('old','file','route',1,'sending')")
        row=server.transfer_qq_rpc(dict(action='qq-send-history'))['sends'][0]
        self.assertEqual((row['requestId'],row['state'],row['name']),('old','unknown',''))

    def test_verified_workshop_original_joins_transfer_once(self):
        import base64,hashlib
        server.init()
        data=b'fixture data'
        digest=hashlib.sha256(data).hexdigest()
        job=str(server.uuid.uuid4())
        with server.db() as c:
            c.execute("INSERT INTO ws_jobs(id,source,route,revision,sender,title,code,state,created) VALUES(?,'phone','',0,'','sample','','complete',0)",(job,))
            c.execute("INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,0,'sample.txt','text/plain',?,?)",(job,data,digest))
        request=dict(action='workshop-import',job=job,index=0,sha256=digest)
        with self.assertRaises(server.TransferRejected):server.transfer_workshop_artifact(dict(request,sha256='0'*64))
        self.identity=server.transfer_workshop_artifact(request)['file']['id']
        for _ in range(100):
            if self.call('status')['file']['state']=='complete':break
            server.time.sleep(.02)
        self.assertEqual(server.transfer_workshop_artifact(request)['file']['id'],self.identity)
        self.assertEqual(base64.b64decode(self.call('read',offset=0)['chunk']),data)
        self.assertEqual(len(server.transfer_rpc(dict(action='list'))['files']),1)

    def test_group_transfer_requires_explicit_destination_and_only_sends_once(self):
        route=self.qq_route()
        group=dict(route,id=str(server.uuid.uuid4()),kind='group',peer='543210',pythonWorkshop=False)
        with server.db() as c:
            c.execute('INSERT INTO im_routes(id,kind,peer,revision,body,updated,role) VALUES(?,?,?,?,?,?,?)',
                      (group['id'],'group',group['peer'],1,server._kj(group),server.time.time(),'group-role'))
        self.begin(b'original file')
        self.append(b'original file',0)
        self.assertEqual(self.finalized()['state'],'complete')
        request=dict(action='qq-send',id=self.identity,routeId=group['id'],revision=1,
                     requestId=str(server.uuid.uuid4()))
        with patch.object(server,'qq_config',return_value={'selfId':route['selfId']}),patch.object(
                server,'qq_api',side_effect=[{'user_id':int(route['selfId'])},{}]) as api:
            listed=server.transfer_qq_rpc(dict(action='qq-destinations',includeGroups=True))['destinations']
            self.assertEqual([row['kind'] for row in listed],['private'])
            with self.assertRaises(server.TransferRejected):server.transfer_qq_rpc(dict(request,kind='group'))
            api.assert_not_called()
            group['pythonWorkshop']=True
            with server.db() as c:
                c.execute('UPDATE im_routes SET body=? WHERE id=?',(server._kj(group),group['id']))
            self.assertEqual(len(server.transfer_qq_rpc(dict(action='qq-destinations'))['destinations']),1)
            self.assertEqual(len(server.transfer_qq_rpc(dict(action='qq-destinations',includeGroups=True))['destinations']),2)
            with self.assertRaises(server.TransferRejected):server.transfer_qq_rpc(request)
            reply=server.transfer_qq_rpc(dict(request,kind='group'))
            self.assertEqual(reply['state'],'accepted')
            self.assertEqual(server.transfer_qq_rpc(dict(request,kind='group')),reply)
            self.assertEqual([call.args[0] for call in api.call_args_list],['get_login_info','upload_group_file'])
            self.assertEqual(api.call_args.args[1]['group_id'],int(group['peer']))
        history=server.transfer_qq_rpc(dict(action='qq-send-history'))['sends']
        self.assertEqual((history[0]['kind'],history[0]['peer']),('group',group['peer']))

    @patch.dict(os.environ, {'KIVOTOS_TOKEN':'test-token'})
    def test_real_http_route_requires_owner_token(self):
        import io
        def request(token):
            handler=object.__new__(server.Handler)
            body=b'{"action":"list"}'
            handler.headers={'Authorization':token,'Content-Length':str(len(body))}
            handler.path='/cloud/workshop/file-transfer'
            handler.rfile=io.BytesIO(body)
            handler.connection=unittest.mock.Mock()
            handler.reply=unittest.mock.Mock()
            handler.do_POST()
            return handler.reply.call_args.args
        self.assertEqual(request('Bearer not-owner')[0],401)
        status, body=request('Bearer test-token')
        self.assertEqual(status,200)
        self.assertEqual(body['chunkBytes'],server.TRANSFER_CHUNK)
        self.assertEqual(body['files'],[])
