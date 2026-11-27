import ast
import copy
import json
import os
import tempfile
import unittest
from unittest.mock import Mock, patch
import server
import hashlib
import importlib.util
from pathlib import Path


class MobileMessageBurstTests(unittest.TestCase):
    def test_weighted_sizes_and_message_bounds(self):
        from collections import Counter
        self.assertEqual(Counter(map(server.message_burst_size, range(100))), {1:42,2:33,3:15,4:8,5:2})
        packed = server.prepare_message_burst('甲[[next]]乙[[next]]丙[[next]]丁[[next]]戊[[next]]己[[make:画图]]',
                                             5, 'dialogue', True, '真实素材')
        self.assertEqual(packed.count('[[next]]'), 4)
        self.assertIn('戊\n\n己\n\n真实素材', packed)
        self.assertIn('"delivery":"burst-v1"', packed)
        self.assertTrue(packed.endswith('[[make:画图]]'))
        self.assertEqual(server.prepare_message_burst('好呀。[[make:画图]]', 5, 'dialogue'), '好呀。')
        self.assertNotIn('[[next]]', server.prepare_message_burst('她走回办公室。她推开门。', 5, 'story'))

    def test_cloud_generator_requests_all_bubbles_together_and_preserves_their_order(self):
        p = dict(id='role',name='Role',persona='',memories='',settings={},messages=[],mode='dialogue')
        raw = {'choices':[{'message':{'content':json.dumps({'message':'到家了。雨好大！刚泡了杯茶。还有一杯给你。你到家了吗？'})}}]}
        with patch.dict(os.environ,{'DEEPSEEK_MODEL':'mock','DEEPSEEK_API_KEY':'test'}), \
             patch.object(server,'post',return_value=json.dumps(raw).encode()) as transport, \
             patch.object(server.random,'randrange',return_value=99) as draw, \
             patch.object(server,'recall_knowledge',return_value={'citations':[]}), \
             patch.object(server,'knowledge_reference',return_value=''), \
             patch.object(server,'phone_life_material',return_value={}):
            text = server.generate(p)
        draw.assert_called_once_with(100)
        transport.assert_called_once()
        prompt = json.loads(transport.call_args.args[1])['messages'][0]['content']
        self.assertIn('目标为 5 条', prompt)
        self.assertEqual(text.count('[[next]]'), 4)
        self.assertTrue(text.startswith('到家了。[[next]]雨好大！'))

    def test_notification_signal_contains_only_navigation_data(self):
        self.assertEqual(server.proactive_notification_link('message-567','role-123','dialogue'),
                         'kivotoschat://chat/role-123/dialogue/message-567')


class GroupEventRecoveryTests(unittest.TestCase):
    def setUp(self):self.f=QqDailyLifeTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def event(self,kind='video',python=True):
        self.f.proactive(kinds=[kind],limit=10)
        self.f.configure(pythonWorkshop=python,generationRetries=0)
        self.f.f.clock.return_value+=60;server.qq_schedule_proactive()
        return self.f.f.events()[0]
    def material(self,job,**changes):
        m=dict(state='ready',kind=job['event_kind'],title='钢琴小曲',url='https://www.bilibili.com/video/BV1xx411c7mD',source='B站关键词搜索',cover='https://i0.hdslb.com/bfs/archive/test.jpg',topic='钢琴')
        m.update(changes)
        with server.db() as c:c.execute('INSERT INTO im_qq_discoveries VALUES(?,?,?)',(job['key'],'route',json.dumps(m)))
        return m
    def route(self,job):return dict(self.f.route(),_reply_event=job['key'],_proactive=True)
    def sends(self):return [c for c in self.f.f.mock_api.call_args_list if c.args[0].startswith('send_')]
    def test_private_proactive_admission_compares_bot_event_with_user_target(self):
        job=self.event()
        with server.db() as c:c.execute("UPDATE im_events SET state='processing' WHERE key=?",(job['key'],))
        plan=server.ws_route_request(self.route(job),[],'应用主动联系','20000')
        self.assertEqual(plan['state'],'ready');self.assertEqual(plan['decision'],'auto');self.f.post.assert_not_called()
    def test_real_generate_and_delivery_of_video_event_no_false_binding_change(self):
        job=self.event();self.material(job);self.f.f.gen.stop();self.f.post.side_effect=None;self.f.post.return_value=self.f.response('这段钢琴小曲想分享给你。')
        server.qq_tick();row=self.f.f.events()[0]
        self.assertEqual(row['state'],'sent');self.assertEqual(row['gen_attempts'],1);self.assertIn('BV1xx411c7mD',row['reply'])
        self.assertEqual(len(self.sends()),1);self.assertTrue(any(p['type']=='image' for p in self.sends()[0].args[1]['message']))
    def test_proactive_without_python_also_passes_native_generation(self):
        job=self.event(kind='game',python=False);self.f.f.gen.stop();self.f.post.side_effect=None;self.f.post.return_value=self.f.response('要不要选一下猫咪还是小狗？')
        server.qq_tick();self.assertEqual(self.f.f.events()[0]['state'],'sent');self.assertEqual(len(self.sends()),1)
    def test_changed_revision_still_refuses_and_does_not_generate(self):
        job=self.event()
        with server.db() as c:c.execute("UPDATE im_events SET state='processing' WHERE key=?",(job['key'],));c.execute("UPDATE im_routes SET revision=revision+1 WHERE id='route'")
        plan=server.ws_route_request(self.route(job),[],'应用主动联系','20000')
        self.assertEqual(plan['state'],'refused');self.f.post.assert_not_called()
    def test_wrong_sender_and_incoming_event_cannot_pose_as_proactive(self):
        job=self.event()
        with server.db() as c:c.execute("UPDATE im_events SET state='processing' WHERE key=?",(job['key'],))
        self.assertEqual(server.ws_route_request(self.route(job),[],'应用主动联系','30000')['state'],'refused')
        with server.db() as c:c.execute("UPDATE im_events SET job_type='incoming' WHERE key=?",(job['key'],))
        self.assertEqual(server.ws_route_request(self.route(job),[],'应用主动联系','20000')['state'],'refused');self.f.post.assert_not_called()
    def test_new_user_input_or_pause_still_refuses_old_proactive(self):
        job=self.event()
        with server.db() as c:c.execute("UPDATE im_events SET state='processing' WHERE key=?",(job['key'],));c.execute("UPDATE im_qq_outreach SET input_revision=input_revision+1 WHERE route='route'")
        self.assertEqual(server.ws_route_request(self.route(job),[],'应用主动联系','20000')['state'],'refused');self.f.post.assert_not_called()
    def test_grounded_material_survives_optional_intro_failure_once(self):
        job=self.event();self.material(job);self.f.f.mock_gen.side_effect=ValueError('empty-final-content')
        server.qq_tick();server.qq_tick();row=self.f.f.events()[0]
        self.assertEqual(row['state'],'sent');self.assertEqual(row['delivery_kind'],'proactive-material');self.assertIn('BV1xx411c7mD',row['reply']);self.assertEqual(len(self.sends()),1)
        self.assertIn('真实素材',row['expression_notice']);self.f.post.assert_not_called()
    def test_material_fallback_cannot_bypass_admission_refusal(self):
        job=self.event();self.material(job);self.f.f.mock_gen.side_effect=ValueError('tool-routing-binding-changed')
        server.qq_tick();self.assertEqual(self.f.f.events()[0]['state'],'failed');self.assertFalse(self.sends());self.assertFalse(server.qq_retryable(ValueError('tool-routing-binding-changed')))
    def test_unverified_or_unsafe_material_is_not_sent_on_generation_failure(self):
        job=self.event();self.material(job,url='https://evil.example/path');self.f.f.mock_gen.side_effect=ValueError('empty-final-content')
        server.qq_tick();self.assertEqual(self.f.f.events()[0]['state'],'sent');self.assertEqual(self.f.f.events()[0]['delivery_kind'],'fallback-event-unavailable');self.assertNotIn('evil.example',str(self.sends()))
    def test_source_check_has_current_memory_topic_and_is_not_a_delivery(self):
        self.f.configure(includeReferences=True,profile=dict(self.f.route()['profile'],memories='用户喜欢钢琴。'))
        with patch.object(server,'qq_checked_discovery',return_value=dict(state='unavailable',kind='video',reason='未取得素材')) as check:
            server.qq_check_event_source(dict(action='event-source-check',routeId='route',kind='video'))
        self.assertEqual(check.call_args.args[1],'钢琴');self.assertFalse(self.sends());self.f.post.assert_not_called()
    def test_event_status_shows_error_and_delivery_separately(self):
        job=self.event()
        with server.db() as c:c.execute("UPDATE im_events SET state='failed',error='安全错误分类' WHERE key=?",(job['key'],))
        status=server.qq_state()['routes'][0]['eventStatus']
        self.assertEqual(status['latest']['error'],'安全错误分类');self.assertEqual(status['deliveredToday'],0);self.assertEqual(status['failedToday'],1)


class MobileTaskStatusTests(unittest.TestCase):
    def setUp(self):self.f=PythonWorkshopTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def test_status_reads_exact_phone_ids_without_code_claim_or_mutation(self):
        identity=self.f.enqueue();other=self.f.enqueue(True)
        with patch.object(server,'post',side_effect=AssertionError('No model allowed')):
            v=server.ws_owner_rpc(dict(action='mobile-status',ids=[identity,other]))
        self.assertEqual([j['id'] for j in v['jobs']],[identity]);self.assertTrue(v['readOnly']);self.assertFalse(v['taskResubmitted'])
        self.assertNotIn('code',v['jobs'][0]);self.assertNotIn('claim',v['jobs'][0]);self.assertEqual(v['jobs'][0]['state'],'queued')
        with server.db() as c:self.assertEqual(c.execute('SELECT state FROM ws_jobs WHERE id=?',(identity,)).fetchone()[0],'queued')
    def test_missing_jobs_do_not_create_or_charge(self):
        v=server.ws_owner_rpc(dict(action='mobile-status',ids=[str(server.uuid.uuid4())]));self.assertEqual(v['jobs'],[])
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_daily').fetchone()[0],0)
    def test_exact_job_can_be_read_even_after_thirty_newer_jobs(self):
        identity=self.f.enqueue()
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(identity,))
            for i in range(31):
                newer=server.ws_enqueue(c,self.f.program);c.execute("UPDATE ws_jobs SET state='complete',created=created+? WHERE id=?",(i+1,newer))
        v=server.ws_owner_rpc(dict(action='job',id=identity));self.assertEqual([j['id'] for j in v['jobs']],[identity]);self.assertEqual(v['jobs'][0]['state'],'complete')
    def test_status_size_is_bounded_and_wrong_ids_refused(self):
        for ids in ([],['bad'],[str(server.uuid.uuid4()) for _ in range(31)]):
            with self.assertRaises((ValueError,AssertionError)):server.ws_owner_rpc(dict(action='mobile-status',ids=ids))
    def test_completed_phone_files_are_returned_with_download_job_identity(self):
        identity=self.f.enqueue();job=self.f.claim()['job']
        with server.db() as c:server.ws_complete(c,self.f.result(job),'android')
        v=server.ws_owner_rpc(dict(action='mobile-status',ids=[identity]))['jobs'][0]
        self.assertEqual(v['state'],'complete');self.assertEqual(v['files'][0]['jobId'],identity);self.assertEqual(v['files'][0]['name'],'test.csv')
    def test_phone_generation_failure_keeps_safe_category(self):
        identity=str(server.uuid.uuid4())
        with patch.object(server.threading,'Thread'):server.ws_owner_rpc(dict(action='create',id=identity,prompt='画图'))
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=b'not-json'):
            server.ws_generate_phone(identity,'draw')
        v=server.ws_owner_rpc(dict(action='mobile-status',ids=[identity]))['jobs'][0]
        self.assertEqual(v['state'],'failed');self.assertIn('完整JSON',v['error']);self.assertNotIn('not-json',v['error'])


class QqDailyLifeTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
        self.f.clock.return_value=server.dt.datetime(2026,10,27,12,tzinfo=server.TZ).timestamp()
        self.post_patch=patch.object(server,'post',side_effect=AssertionError('Unexpected model request'));self.post=self.post_patch.start()
        self.web_patch=patch.object(server,'qq_public_json',side_effect=AssertionError('Unexpected public request'));self.web=self.web_patch.start()
        self.env_patch=patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake');self.env_patch.start()
    def tearDown(self):self.env_patch.stop();self.web_patch.stop();self.post_patch.stop();self.f.tearDown()
    def configure(self,**values):
        current=server.qq_state()['routes'][0];body=copy.deepcopy(self.f.value);body['expectedRevision']=current['revision'];body.update(values)
        server.qq_rpc(dict(action='save',route=body));return self.route()
    def route(self):
        with server.db() as c:return json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])
    def preparing(self,limit=50):
        route=self.configure(dailyLimit=limit,turns=dict(multiSend=True,maxParts=6,gapSeconds=1,randomExtra=3))
        self.f.receive();event=self.f.events()[0]['key']
        day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        with server.db() as c:
            c.execute("UPDATE im_events SET state='processing'");c.execute('INSERT INTO im_daily VALUES(?,?,1)',('route',day))
        return dict(route,_reply_event=event)
    def response(self,content):return json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content=content))])).encode()
    def proactive(self,kinds=['thought','game','callback'],limit=3,chance=100):
        return self.configure(proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=20,maxUnanswered=8,focus='游戏',groupConsent=False),events=dict(enabled=True,limit=limit,chance=chance,kinds=kinds,topics='猫，星空'))
    def test_event_defaults_are_off_and_do_not_create_extra_outreach(self):
        self.assertFalse(server.qq_event_settings(self.route())['enabled'])
        server.qq_schedule_proactive();self.assertFalse(self.f.events());self.post.assert_not_called();self.web.assert_not_called()
    def test_event_validation_rejects_unknown_kinds_and_unbounded_limits(self):
        for events in [dict(enabled=True,kinds=[]),dict(kinds=['arbitrary-script']),dict(limit=11),dict(chance=0),dict(topics='x'*201)]:
            with self.assertRaises(AssertionError):self.configure(events=events)
    def test_events_share_proactive_gate_and_only_one_job_is_queued(self):
        self.proactive();self.f.clock.return_value+=60;server.qq_schedule_proactive();server.qq_schedule_proactive()
        self.assertEqual(len(self.f.events()),1);self.assertIn(self.f.events()[0]['event_kind'],['thought','game','callback'])
        self.assertEqual(server.qq_state()['routes'][0]['eventStatus']['attemptsToday'],1)
    def test_daily_event_limit_survives_restart_and_resets_on_new_day(self):
        route=self.proactive(limit=1)
        with server.db() as c:
            self.assertTrue(server.qq_choose_daily_event(c,route,server.time.time()));self.assertEqual(server.qq_choose_daily_event(c,route,server.time.time()),'')
        server.init()
        with server.db() as c:self.assertEqual(server.qq_choose_daily_event(c,route,server.time.time()),'')
        self.f.clock.return_value+=86400
        with server.db() as c:self.assertTrue(server.qq_choose_daily_event(c,route,server.time.time()))
    def test_event_selection_avoids_last_two_types_when_alternatives_exist(self):
        route=self.proactive()
        self.f.receive()
        with server.db() as c:
            c.execute("UPDATE im_events SET state='sent',event_kind='thought'")
            with patch.object(server.random,'choice',side_effect=lambda choices:choices[0]):self.assertNotEqual(server.qq_choose_daily_event(c,route,server.time.time()),'thought')
    def test_missed_event_draw_consumes_no_daily_event_slot(self):
        route=self.proactive(chance=1)
        with server.db() as c,patch.object(server.random,'random',return_value=0.99):
            self.assertEqual(server.qq_choose_daily_event(c,route,server.time.time()),'');self.assertFalse(c.execute('SELECT * FROM im_qq_event_daily').fetchone())
    def test_no_event_is_scheduled_during_quiet_hours_or_unanswered_cap(self):
        self.proactive();self.f.clock.return_value+=60
        with server.db() as c:c.execute('UPDATE im_qq_outreach SET unanswered=8')
        server.qq_schedule_proactive();self.assertFalse(self.f.events())
        with server.db() as c:c.execute('UPDATE im_qq_outreach SET unanswered=0')
        self.f.clock.return_value=server.dt.datetime(2026,10,27,23,30,tzinfo=server.TZ).timestamp()
        server.qq_schedule_proactive();self.assertFalse(self.f.events())
    def test_simple_questions_have_smaller_extra_weights_and_tail_decays(self):
        with patch.object(server.random,'choices',return_value=[0]) as choose:
            self.assertEqual(server.qq_random_extra('simple',3),0);simple=choose.call_args.kwargs['weights']
            server.qq_random_extra('complex',3);complexity=choose.call_args.kwargs['weights']
            self.assertEqual(simple[0],100);self.assertGreater(simple[1],simple[2]);self.assertGreater(simple[2],simple[3]);self.assertLess(simple[1],complexity[1])
            server.qq_random_extra('medium',0);self.assertEqual(choose.call_args.args[0],[0])
    def test_response_plan_is_billed_once_and_reused_without_redraw(self):
        route=self.preparing();self.post.side_effect=None;self.post.return_value=self.response('{"base":2,"complexity":"complex"}')
        with patch.object(server.random,'choices',return_value=[2]):plan=server.qq_response_plan(route,[],'解释两个方案')
        again=server.qq_response_plan(route,[],'解释两个方案')
        self.assertEqual(plan,again);self.assertEqual(plan['target'],4);self.post.assert_called_once()
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],2)
    def test_planning_failure_is_not_retried_and_keeps_normal_reply_available(self):
        route=self.preparing();first=server.qq_response_plan(route,[],'你好');second=server.qq_response_plan(route,[],'你好')
        self.assertEqual(first,second);self.assertEqual(first['state'],'failed');self.post.assert_called_once()
    def test_new_batch_input_gets_new_plan_while_identical_retry_reuses_it(self):
        route=self.preparing();self.post.side_effect=None;self.post.return_value=self.response('{"base":1,"complexity":"simple"}')
        with patch.object(server.random,'choices',return_value=[0]):
            first=server.qq_response_plan(route,[],'第一句话');second=server.qq_response_plan(route,[],'第一句话，然后补充新要求')
            again=server.qq_response_plan(route,[],'第一句话，然后补充新要求')
        self.assertNotEqual(first['sourceHash'],second['sourceHash']);self.assertEqual(second,again);self.assertEqual(self.post.call_count,2)
    def test_optional_planner_is_skipped_when_only_primary_reply_fits_quota(self):
        route=self.preparing(limit=1);plan=server.qq_response_plan(route,[],'你好')
        self.assertEqual(plan['state'],'skipped');self.post.assert_not_called()
    def test_optional_planner_honors_proactive_daily_limit_too(self):
        route=self.preparing();route['proactive']=dict(enabled=True,limit=1)
        day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        with server.db() as c:c.execute('INSERT INTO im_qq_outreach_daily VALUES(?,?,1)',('route',day))
        self.assertEqual(server.qq_response_plan(route,[],'主动联系',True)['state'],'skipped');self.post.assert_not_called()
    def test_invalid_model_plan_cannot_override_part_cap(self):
        route=self.preparing();self.post.side_effect=None;self.post.return_value=self.response('{"base":99,"complexity":"complex"}')
        self.assertEqual(server.qq_response_plan(route,[],'解释')['state'],'failed')
    def test_actual_reply_plans_then_sends_parts_and_preserves_the_answer(self):
        self.configure(turns=dict(multiSend=True,maxParts=6,gapSeconds=1,randomExtra=2));self.f.gen.stop()
        self.post.side_effect=[self.response('{"base":2,"complexity":"medium"}'),self.response('先答第一点。\n[[next]]\n再说第二点。')]
        self.f.receive(segments=[dict(type='text',data=dict(text='谈谈两个要点'))])
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server.random,'choices',return_value=[0]):server.qq_tick()
        self.f.clock.return_value+=1;server.qq_tick()
        self.assertEqual(self.post.call_count,2);self.assertEqual(self.f.events()[0]['state'],'sent');self.assertIn('第二点',self.f.events()[0]['reply'])
        records=server.qq_rpc(dict(action='records',id='route'))['records'];self.assertEqual(records[0]['responsePlan']['base'],2)
    def test_public_images_require_fixed_https_host_and_commons_path(self):
        self.assertTrue(server.qq_public_image('https://upload.wikimedia.org/wikipedia/commons/a/ab/Cat.jpg'))
        for url in ['http://upload.wikimedia.org/wikipedia/commons/a.jpg','https://user@upload.wikimedia.org/wikipedia/commons/a.jpg','https://upload.wikimedia.org.evil/a.jpg','https://127.0.0.1/a.jpg','https://upload.wikimedia.org:bad/wikipedia/commons/a.jpg']:
            self.assertFalse(server.qq_public_image(url))
    def image_response(self):
        return dict(query=dict(pages={'1':dict(title='File:Cat.jpg',imageinfo=[dict(thumburl='https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Cat.jpg/640px-Cat.jpg',descriptionurl='https://commons.wikimedia.org/wiki/File:Cat.jpg',extmetadata=dict(LicenseShortName=dict(value='CC BY 4.0'),Artist=dict(value='<b>Artist</b>'),ImageDescription=dict(value='A cat')))])}))
    def test_public_image_search_keeps_license_author_and_provenance(self):
        self.web.side_effect=None;self.web.return_value=self.image_response();result=server.qq_discover_public('image','猫',set())
        self.assertEqual(result['author'],'Artist');self.assertEqual(result['license'],'CC BY 4.0');self.assertIn('commons.wikimedia.org/w/api.php?',self.web.call_args.args[0])
        with self.assertRaises(AssertionError):server.qq_discover_public('image','猫',{result['url']})
    def test_video_discovery_preserves_real_bvid_and_never_requires_account_cookie(self):
        self.web.side_effect=None;self.web.return_value=dict(code=0,data=dict(list=[dict(bvid='BV1xx411c7mD',title='<b>猫咪</b>',desc='猫咪日常')]))
        result=server.qq_discover_public('video','猫咪',set());self.assertEqual(result['url'],'https://www.bilibili.com/video/BV1xx411c7mD');self.assertIn('未观看',result['coverage'])
        self.assertEqual(self.web.call_args.args[0],'https://api.bilibili.com/x/web-interface/popular?pn=1&ps=20')
    def test_public_discovery_failure_is_cached_without_fake_link_or_retry(self):
        route=self.preparing();route['_event_kind']='image'
        first=server.qq_event_material(route);again=server.qq_event_material(route)
        self.assertEqual(first,again);self.assertEqual(first['state'],'unavailable');self.assertNotIn('url',first);self.assertEqual(self.web.call_count,1)
        self.assertIn('不编造链接',server.qq_daily_event_instruction('image',first))
    def test_image_discovery_does_not_use_unrelated_video_cover(self):
        route=self.preparing();route['_event_kind']='image'
        self.web.side_effect=[OSError('source unavailable'),OSError('search unavailable'),dict(code=0,data=dict(list=[dict(bvid='BV1xx411c7mD',title='猫咪星空风景',pic='http://i0.hdslb.com/bfs/archive/test.jpg',owner=dict(name='UP主'))]))]
        result=server.qq_event_material(route)
        self.assertEqual(result['state'],'unavailable');self.assertEqual(result['kind'],'image')
        self.assertNotIn('image',result);self.assertEqual(self.web.call_count,1)
    def test_discovered_image_survives_multipart_storage_without_embedding_bytes(self):
        route=self.preparing();job=self.f.events()[0];job['memory_epoch']=-1
        material=dict(state='ready',kind='image',title='猫',url='https://commons.wikimedia.org/wiki/File:Cat.jpg',image='https://upload.wikimedia.org/wikipedia/commons/a/ab/Cat.jpg',author='Artist',license='CC BY 4.0')
        answer=server.QqReply('看这个');answer.parts=['看这个','有点可爱']
        with server.db() as c:
            c.execute('INSERT INTO im_qq_discoveries VALUES(?,?,?)',(job['key'],'route',server._kj(material)))
            answer,segments=server.qq_add_discovery(c,job,answer,[dict(type='text',data=dict(text=str(answer)))])
            server.qq_store_delivery(c,job,route,answer,segments,'')
            rows=[json.loads(r[0]) for r in c.execute('SELECT body FROM im_qq_delivery_parts')]
        self.assertTrue(any(component['type']=='web-image' for row in rows for component in row));self.assertIn(material['url'],str(answer));self.assertNotIn('base64://',str(rows))
    def test_same_hour_minute_window_and_midnight_boundaries(self):
        route=dict(proactive=dict(start=9,end=9,startMinute=15,endMinute=45))
        server.qq_validate_proactive(route)
        clock=lambda h,m:server.dt.datetime(2026,10,27,h,m,tzinfo=server.TZ).timestamp()
        p=server.qq_proactive_settings(route)
        self.assertFalse(server.qq_proactive_window(p,clock(9,14)));self.assertTrue(server.qq_proactive_window(p,clock(9,15)));self.assertFalse(server.qq_proactive_window(p,clock(9,45)))
        p.update(start=23,end=0,startMinute=30,endMinute=15)
        self.assertTrue(server.qq_proactive_window(p,clock(23,59)));self.assertTrue(server.qq_proactive_window(p,clock(0,14)));self.assertFalse(server.qq_proactive_window(p,clock(0,15)))
    def test_out_of_range_or_equal_minute_windows_are_rejected(self):
        for p in [dict(startMinute=60),dict(endMinute=-1),dict(start=9,end=9,startMinute=30,endMinute=30)]:
            with self.assertRaises(AssertionError):server.qq_validate_proactive(dict(proactive=p))


class QqLivelinessTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
        self.f.clock.return_value=server.dt.datetime(2026,10,27,12,tzinfo=server.TZ).timestamp()
        self.analysis=patch.object(server,'qq_analyze_sticker',return_value=dict(mood='shy',caption='接梗后略害羞，表达自己，不用于嘲笑对方',tags=['接梗','害羞'],visible_text=''))
        self.model=self.analysis.start()
    def tearDown(self):self.analysis.stop();self.f.tearDown()
    def save(self,suffix=b'1',route='route',enabled=False):
        import base64
        data=b'\x89PNG\r\n\x1a\nsynthetic-'+suffix
        result=server.qq_rpc(dict(action='sticker-save',routeId=route,revision=1,label='旧标题',mood='happy',data=base64.b64encode(data).decode(),enabled=enabled))
        return hashlib.sha256(data).hexdigest()
    def request(self,action='list',**values):
        return server.qq_rpc(dict(action='sticker-review-'+action,routeId='route',**values))
    def start(self,request='request-review-0001'):
        return self.request('start',revision=1,confirmPaid=True,requestId=request)
    def decide(self,state,item,accept=True):
        return self.request('accept' if accept else 'reject',batchId=state['batchId'],stickerId=item['id'])
    def original(self,identity):
        return next(i for i in server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'] if i['id']==identity)
    def test_start_is_explicit_paid_idempotent_and_does_not_run_model_in_request(self):
        self.save()
        with self.assertRaises(AssertionError):self.request('start',revision=1,requestId='request-review-0001')
        first=self.start();second=self.start()
        self.assertEqual(first['batchId'],second['batchId']);self.assertEqual(first['pending'],1);self.model.assert_not_called();self.f.mock_api.assert_not_called()
    def test_proposal_does_not_change_library_until_individual_acceptance(self):
        identity=self.save();before=self.original(identity);self.start();server.qq_sticker_review_tick()
        state=self.request();self.assertEqual(state['items'][0]['state'],'proposed');self.assertEqual(self.original(identity),before)
        accepted=self.decide(state,state['items'][0]);after=self.original(identity)
        self.assertEqual(accepted['items'][0]['state'],'accepted');self.assertEqual(after['caption'],'接梗后略害羞，表达自己，不用于嘲笑对方')
        self.assertEqual(after['enabled'],0);self.assertEqual(after['label'],before['label']);self.assertEqual(after['mood'],'shy')
        self.assertEqual(self.decide(state,state['items'][0])['items'][0]['state'],'accepted');self.f.mock_api.assert_not_called()
    def test_reject_and_unreviewed_stickers_remain_unchanged(self):
        first=self.save(b'1');second=self.save(b'2');before=[self.original(first),self.original(second)]
        self.start();server.qq_sticker_review_tick();server.qq_sticker_review_tick();state=self.request()
        self.decide(state,state['items'][0],False)
        self.assertEqual([self.original(first),self.original(second)],before)
        self.assertEqual(self.request()['items'][1]['state'],'proposed')
    def test_unclassified_sticker_can_be_enabled_only_with_individual_confirmation(self):
        identity=self.save()
        with server.db() as c:c.execute("UPDATE im_stickers SET mood='unclassified',enabled=0")
        self.start();server.qq_sticker_review_tick();state=self.request();self.assertEqual(self.original(identity)['enabled'],0)
        self.request('accept',batchId=state['batchId'],stickerId=identity,enableForUse=True)
        self.assertEqual(self.original(identity)['enabled'],1);self.assertEqual(self.original(identity)['mood'],'shy')
    def test_metadata_change_prevents_overwriting_newer_manual_work(self):
        identity=self.save();self.start();server.qq_sticker_review_tick();state=self.request()
        server.qq_rpc(dict(action='sticker-describe',routeId='route',revision=1,stickerId=identity,caption='我手工改过'))
        result=self.decide(state,state['items'][0]);self.assertEqual(result['items'][0]['state'],'stale')
        self.assertEqual(self.original(identity)['caption'],'我手工改过')
    def test_unknown_batch_and_cross_route_cannot_accept_suggestion(self):
        self.save();self.start();server.qq_sticker_review_tick();state=self.request()
        with self.assertRaises(AssertionError):self.request('accept',batchId='wrong',stickerId=state['items'][0]['id'])
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='sticker-review-start',routeId='missing',revision=1,confirmPaid=True,requestId='request-review-0001'))
    def test_failed_model_result_is_not_applied_or_retried_and_counts_once(self):
        identity=self.save();before=self.original(identity);self.start();self.model.side_effect=ValueError('private raw error')
        server.qq_sticker_review_tick();server.qq_sticker_review_tick();state=self.request()
        self.assertEqual(state['items'][0]['state'],'failed');self.assertNotIn('private raw error',json.dumps(state));self.assertEqual(self.model.call_count,1)
        self.assertEqual(self.original(identity),before)
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],1)
    def test_cancel_during_paid_analysis_discards_result_and_keeps_original(self):
        identity=self.save();before=self.original(identity);state=self.start()
        def cancel(*args):
            self.request('cancel',batchId=state['batchId']);return dict(mood='shy',caption='不应应用',tags=[],visible_text='')
        self.model.side_effect=cancel;server.qq_sticker_review_tick()
        self.assertEqual(self.request()['items'][0]['state'],'cancelled');self.assertEqual(self.original(identity),before)
    def test_quota_exhaustion_prevents_analysis(self):
        self.save();self.start()
        day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        with server.db() as c:c.execute('INSERT INTO im_daily VALUES(?,?,50)',('route',day))
        server.qq_sticker_review_tick();self.model.assert_not_called();self.assertIn('上限',self.request()['items'][0]['error'])
    def test_service_restart_keeps_proposals_but_does_not_retry_interrupted_model(self):
        self.save(b'1');self.save(b'2');self.start();server.qq_sticker_review_tick()
        with server.db() as c:c.execute("UPDATE im_sticker_reviews SET state='processing' WHERE state='queued'")
        server.init();server.qq_sticker_review_tick();states={i['state'] for i in self.request()['items']}
        self.assertEqual(states,{'proposed','failed'});self.assertEqual(self.model.call_count,1)
    def test_repeated_new_start_reuses_existing_unreviewed_batch(self):
        self.save();first=self.start();server.qq_sticker_review_tick()
        second=self.start('request-review-0002');self.assertEqual(first['batchId'],second['batchId']);self.assertEqual(self.model.call_count,1)
    def test_all_32_semantic_candidates_can_reach_model_not_only_keyword_top_eight(self):
        for i in range(12):self.save(str(i).encode(),enabled=True)
        with server.db() as c:
            route=json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])
            self.assertEqual(len(server.qq_sticker_options(c,route,'今晚有点累')),12)
    def test_early_contact_cadence_is_flat_then_slow_and_counter_not_reset(self):
        self.assertEqual([server.backoff(i) for i in range(7)],[1,1,1,2,3,4,4])
        value=copy.deepcopy(self.f.value);value.update(expectedRevision=1,proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=20,maxUnanswered=5,focus='',groupConsent=False))
        server.qq_rpc(dict(action='save',route=value))
        self.f.mock_gen.side_effect=lambda *args:('新话题'+str(self.f.mock_gen.call_count),[])
        for expected in (1,2,3):
            self.f.clock.return_value+=60;server.qq_schedule_proactive();server.qq_tick()
            self.assertEqual(server.qq_state()['routes'][0]['proactiveStatus']['unanswered'],expected)
        status=server.qq_state()['routes'][0]['proactiveStatus'];self.assertEqual(status['nextAt'],self.f.clock.return_value+120)
        self.f.clock.return_value+=60;server.qq_schedule_proactive();server.qq_tick();self.assertEqual(self.f.mock_gen.call_count,3)
    def test_cadence_migration_removes_old_early_backoff_once_without_spending(self):
        value=copy.deepcopy(self.f.value);value.update(expectedRevision=1,proactive=dict(enabled=True,min=1,max=2,start=0,end=23,limit=10,maxUnanswered=5,focus='',groupConsent=False));server.qq_rpc(dict(action='save',route=value))
        with server.db() as c:
            c.execute("UPDATE im_qq_outreach SET unanswered=2,next_due=?",(server.time.time()+9999,));c.execute("DELETE FROM companion_migrations WHERE id='early-contact-v2'")
        server.init();status=server.qq_state()['routes'][0]['proactiveStatus']
        self.assertEqual(status['nextAt'],server.time.time()+120);self.assertEqual(status['unanswered'],2);self.model.assert_not_called();self.f.mock_gen.assert_not_called()
        self.f.clock.return_value+=60;server.init();self.assertEqual(server.qq_state()['routes'][0]['proactiveStatus']['nextAt'],status['nextAt'])
    def test_actual_sticker_analysis_uses_fixed_provider_and_validates_json(self):
        response=dict(choices=[dict(finish_reason='stop',message=dict(content=json.dumps(dict(mood='happy',caption='表达轻松开心',tags=['开心'],visible_text=''),ensure_ascii=False)))])
        self.analysis.stop()
        try:
            with patch.object(server,'post',return_value=json.dumps(response).encode()) as post,patch.dict(os.environ,DEEPSEEK_API_KEY='fake'):
                result=server.qq_analyze_sticker(b'\x89PNG\r\n\x1a\nsynthetic','image/png')
                self.assertEqual(result['mood'],'happy');self.assertEqual(post.call_args.args[0],'https://api.deepseek.com/chat/completions')
                payload=json.loads(post.call_args.args[1]);self.assertEqual(payload['model'],'deepseek-flash');self.assertIn('image_url',payload['messages'][1]['content'][1])
        finally:self.model=self.analysis.start()
    def test_short_natural_paragraphs_can_be_sent_separately_without_marker(self):
        reply=server.QqReply('被你说中了。\n\n那我再认真一点～')
        server.qq_natural_parts(reply,dict(multiSend=True,maxParts=3));self.assertEqual(reply.parts,['被你说中了。','那我再认真一点～'])
    def test_natural_split_does_not_override_disabled_switch_or_break_lists(self):
        for text,enabled in [('第一句\n\n第二句',False),('1. 第一步\n\n2. 第二步',True),('字'*121+'\n\n下一段',True)]:
            reply=server.QqReply(text);server.qq_natural_parts(reply,dict(multiSend=enabled,maxParts=3));self.assertEqual(reply.parts,[text])


class QqMemoryRecallRegressionTests(unittest.TestCase):
    def setUp(self):self.f=QqLongTermMemoryTests();self.f.setUp();self.f.enable(auto=True)
    def tearDown(self):self.f.tearDown()
    def test_stable_preference_reaches_unrelated_wording_after_restart(self):
        self.f.process('我不吃肥肉',self.f.proposal('不吃肥肉','我不吃肥肉','饮食偏好','preference'))
        server.init();reference=self.f.reference('今晚吃什么')
        self.assertIn('我不吃肥肉',reference);self.assertIn('本QQ用户原话',reference)
    def test_explicit_remember_command_note_also_participates_in_background_recall(self):
        self.f.f.receive(segments=[dict(type='text',data=dict(text='记住：我不吃肥肉'))]);server.qq_tick()
        self.assertIn('我不吃肥肉',self.f.reference('今晚吃什么'));self.f.f.mock_gen.assert_not_called()
    def test_pending_conflict_hides_old_preference_even_for_general_question(self):
        self.f.process('我不吃肥肉',self.f.proposal('不吃肥肉','我不吃肥肉','饮食偏好','preference'))
        items=self.f.process('我现在能吃肥肉了',self.f.proposal('现在能吃肥肉','我现在能吃肥肉了','饮食偏好','preference'),mid=2)
        self.assertIn('candidate',{i['status'] for i in items});self.assertNotIn('我不吃肥肉',self.f.reference('今晚吃什么'))
    def test_preview_matches_reference_is_sender_scoped_and_makes_no_model_call(self):
        self.f.manual('我不吃肥肉','饮食偏好');before=self.f.f.mock_gen.call_count
        result=server.qq_rpc(dict(action='memory-preview',routeId='route',sender='20000',query='晚饭'))
        self.assertEqual(result['reference'],self.f.reference('晚饭'));self.assertFalse(result['modelCalled']);self.assertEqual(self.f.f.mock_gen.call_count,before)
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='memory-preview',routeId='route',sender='30000',query='晚饭'))
    def test_forgetting_and_disabled_switch_remove_stable_background_reference(self):
        item=self.f.manual();self.f.api('memory-forget',item);self.assertFalse(self.f.reference('今天聊点什么'))
        self.f.manual('我喜欢蓝色','喜欢的颜色')
        route=self.f.route();route['memory']['enabled']=False
        with server.db() as c:self.assertEqual(server.qq_memory_reference(c,route,'20000','聊天'),'')


class ProactiveTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        server.DB = os.path.join(self.tmp.name, 'state.db')
        self.clock = patch.object(server.time, 'time', return_value=server.dt.datetime(2026, 10, 25, 12, tzinfo=server.TZ).timestamp())
        self.time = self.clock.start()
        self.post = patch.object(server, 'post', return_value=b'{}').start()
        self.env = patch.dict(os.environ, {'NTFY_TOKEN': 'fake'}).start()
        server.init()
        self.p = dict(id='a',name='角色',persona='设定',memories='',enabled=True,mode='dialogue',messages=[],
                      settings=dict(min=1,max=1,start=9,end=22,limit=4,maxUnanswered=2,focus='游戏和阅读'))
        server.save_role(self.p)
        self.ready()

    def tearDown(self):
        patch.stopall()
        self.tmp.cleanup()

    def ready(self):
        with server.db() as c:
            c.execute('UPDATE roles SET next=0')

    def advance(self, seconds):
        self.time.return_value += seconds

    def state(self):
        with server.db() as c:
            return server.role_status(c, 'a')

    def rows(self):
        with server.db() as c:
            return [dict(r) for r in c.execute('SELECT * FROM messages')]

    def test_unsynced_followup_backoff_and_pause_survive_restart(self):
        with patch.object(server, 'generate', side_effect=['第一条', '另一个切入点']) as generate:
            server.tick()
            self.assertEqual(self.state()['unanswered'], 1)
            self.assertEqual(self.state()['next'], self.time.return_value + 60)
            self.advance(59); server.tick()
            self.assertEqual(generate.call_count, 1)
            server.init()  # No counter reset on restart, no catch-up burst.
            self.advance(1); server.tick()
            self.assertEqual(generate.call_count, 2)
            self.assertIn('第一条', [m['text'] for m in generate.call_args.args[0]['messages']])
            self.assertEqual(generate.call_args.args[0]['_unanswered'], 1)
            self.advance(86400); server.tick()
            self.assertEqual(generate.call_count, 2)
            self.assertEqual(self.state()['unanswered'], 2)
        self.assertEqual(len(self.rows()), 2)

    def test_reply_resets_streak_but_sync_and_inbox_do_not(self):
        with patch.object(server, 'generate', return_value='第一条'):
            server.tick()
        before = self.state()
        msg = self.rows()[0]
        synced = dict(self.p, messages=[dict(id=msg['id'],text=msg['text'],time=msg['time'],mine=False,status='proactive')])
        self.advance(20); server.save_role(synced)
        self.assertEqual(self.state()['next'], before['next'])
        self.assertEqual(self.state()['unanswered'], 1)
        server.save_role(synced)
        self.assertEqual(self.state()['unanswered'], 1)
        replied = dict(synced, messages=synced['messages'] + [dict(id='u',text='我回来了',mine=True,time=int(self.time.return_value*1000))])
        server.save_role(replied)
        self.assertEqual(self.state()['unanswered'], 0)
        self.assertEqual(self.state()['waiting'], 0)
        self.advance(1000); self.ready()
        with patch.object(server, 'generate') as generate:
            server.tick(); generate.assert_not_called()  # user still needs normal chat reply

    def test_legacy_clients_keep_single_unanswered_limit(self):
        p = copy.deepcopy(self.p); del p['settings']['maxUnanswered']
        now = self.time.return_value
        row = dict(waiting=1,attempts=0,day='',next=0,_unanswered=1,_last_sent=now-121)
        self.assertFalse(server.due(p,row,now))
        self.assertTrue(server.due(self.p,row,now))

    def test_phone_history_imported_when_enabling_cloud(self):
        p = dict(self.p,id='b',messages=[dict(id='p',text='主动消息',time=int((self.time.return_value-200)*1000),mine=False,status='proactive')])
        server.save_role(p)
        with server.db() as c:
            self.assertEqual(server.role_status(c,'b')['unanswered'],1)

    def test_upgrade_is_additive_and_idempotent(self):
        with server.db() as c:
            c.execute('DROP TABLE outreach_state')
            c.execute('UPDATE roles SET waiting=1')
            c.execute("INSERT INTO messages(id,role,text,time,notified,mode) VALUES('old','a','kept',1000,1,'story')")
            before = tuple(c.execute('SELECT * FROM roles').fetchone())
        server.init(); server.init()
        self.assertEqual(self.state()['unanswered'],1)
        self.assertEqual(self.rows()[0]['id'],'old')
        with server.db() as c:
            self.assertEqual(tuple(c.execute('SELECT * FROM roles').fetchone()),before)
            self.assertEqual(c.execute('SELECT count(*) FROM outreach_state').fetchone()[0],1)

    def test_generation_failures_reserve_quota_without_incrementing_unanswered(self):
        self.p['settings']['limit']=2
        server.save_role(self.p); self.ready()
        with patch.object(server, 'generate', side_effect=TimeoutError) as generate:
            server.tick(); self.advance(61); server.tick(); self.advance(61); server.tick()
            self.assertEqual(generate.call_count,2)
        self.assertEqual(self.state()['unanswered'],0)
        self.assertIn('TimeoutError',self.state()['error'])

    def test_duplicate_reply_is_not_sent_or_retried_immediately(self):
        with patch.object(server, 'generate', side_effect=['老师，在吗？','老师在吗！']) as generate:
            server.tick(); self.advance(120); server.tick(); server.tick()
            self.assertEqual(generate.call_count,2)
        self.assertEqual(len(self.rows()),1)
        self.assertEqual(self.state()['unanswered'],1)
        self.assertIn('重复',self.state()['error'])

    def test_new_user_during_generation_discards_stale_reply(self):
        def generate(p):
            server.save_role(dict(self.p,messages=[dict(id='u',text='新的消息',mine=True,time=int(self.time.return_value*1000))]))
            return '过时消息'
        with patch.object(server,'generate',side_effect=generate):
            server.tick()
        self.assertEqual(self.rows(),[])
        self.assertEqual(self.state()['unanswered'],0)

    def test_quiet_hours_rechecked_after_generation(self):
        self.time.return_value = server.dt.datetime(2026,10,25,21,59,tzinfo=server.TZ).timestamp()
        def generate(p):
            self.advance(120)
            return 'too late'
        with patch.object(server,'generate',side_effect=generate):
            server.tick()
        self.assertEqual(self.rows(),[])
        self.assertIn('免打扰',self.state()['error'])

    def test_future_appointment_does_not_silence_companion(self):
        with server.db() as c:
            c.execute("INSERT INTO events VALUES('event','a','晚饭',?,'dialogue','pending')", (self.time.return_value+3600,))
        with patch.object(server,'generate',return_value='陪伴消息') as generate:
            server.tick()
            self.assertEqual(generate.call_count,1)
            self.assertNotIn('_appointment',generate.call_args.args[0])
        with server.db() as c:
            self.assertEqual(c.execute('SELECT state FROM events').fetchone()[0],'pending')

    def test_explicit_appointment_keeps_priority_and_bypasses_chat_cap(self):
        with server.db() as c:
            c.execute('UPDATE outreach_state SET unanswered=2')
            c.execute("INSERT INTO events VALUES('event','a','晚饭',?,'dialogue','pending')", (self.time.return_value-1,))
        with patch.object(server,'generate',return_value='约定到了') as generate:
            server.tick(); server.tick()
            self.assertEqual(generate.call_count,1)
            self.assertTrue(generate.call_args.args[0]['_appointment'])

    def test_roles_do_not_share_unanswered_state(self):
        server.save_role(dict(self.p,id='b')); self.ready()
        with patch.object(server,'generate',side_effect=['a的消息','b的消息']):
            server.tick(); server.tick()
        with server.db() as c:
            self.assertEqual(server.role_status(c,'a')['unanswered'],1)
            self.assertEqual(server.role_status(c,'b')['unanswered'],1)

    def test_preferences_limit_and_input_validation(self):
        for value in [0,11,True,'2']:
            p=copy.deepcopy(self.p); p['settings']['maxUnanswered']=value
            with self.assertRaises(AssertionError): server.validate(p)
        p=copy.deepcopy(self.p); p['settings']['focus']='a'*401
        with self.assertRaises(AssertionError): server.validate(p)

    def test_context_is_bounded_and_includes_unsynced_message_ids(self):
        with server.db() as c:
            for i in range(20):
                c.execute('INSERT INTO messages(id,role,text,time) VALUES(?,?,?,?)',(str(i),'a','文'*2500,i+1000))
            p=server.companion_context(c,self.p,1)
        self.assertLessEqual(sum(len(m['text']) for m in p['messages']),16000)
        self.assertIn('19',[m['id'] for m in p['messages']])
        self.assertEqual(p['_reason'],'轻轻跟进，换一个切入点')

    def test_generator_uses_preferences_and_no_cold_should_reply_pressure(self):
        payload = json.dumps({'choices':[{'message':{'content':'{"message":"游戏里什么最有趣？"}'}}]}).encode()
        with patch.dict(os.environ,{'DEEPSEEK_API_KEY':'fake','DEEPSEEK_MODEL':'fake'}), patch.object(server,'post',return_value=payload) as post:
            p=dict(self.p,_unanswered=1,_reason='轻轻跟进')
            self.assertEqual(server.generate(p),'游戏里什么最有趣？')
            sent=json.loads(post.call_args.args[1])
            self.assertIn('游戏和阅读',sent['messages'][0]['content'])
            self.assertIn('不责怪',sent['messages'][0]['content'])
            self.assertNotIn('tools',sent)

    def test_status_explains_quiet_hours_and_daily_quota_without_mutating_state(self):
        with server.db() as c:
            c.execute('UPDATE roles SET attempts=4,day=?',(server.dt.datetime.fromtimestamp(self.time.return_value,server.TZ).date().isoformat(),))
            before=tuple(c.execute('SELECT * FROM roles').fetchone())
            self.assertIn('今日',server.role_status(c,'a')['blockReason'])
            self.assertEqual(tuple(c.execute('SELECT * FROM roles').fetchone()),before)
        self.advance(11*3600)
        self.assertIn('免打扰',self.state()['blockReason'])

    def test_status_endpoint_is_authenticated_and_read_only(self):
        import io
        with patch.dict(os.environ,{'KIVOTOS_TOKEN':'test'}):
            handler=object.__new__(server.Handler)
            handler.headers={'Authorization':'Bearer test','Content-Length':'2'}
            handler.path='/cloud/status'; handler.rfile=io.BytesIO(b'{}')
            handler.connection=unittest.mock.Mock(); handler.reply=unittest.mock.Mock()
            handler.do_POST()
            self.assertEqual(handler.reply.call_args.args[0],200)
            self.assertEqual(handler.reply.call_args.args[1]['proactiveVersion'],9)
            handler.headers['Authorization']='wrong'
            handler.do_POST()
            self.assertEqual(handler.reply.call_args.args[0],401)

    def test_expanded_quotas_are_validated_without_resetting_existing_counts(self):
        p=copy.deepcopy(self.p);p['settings'].update(limit=100,maxUnanswered=10)
        with server.db() as c:
            c.execute("UPDATE roles SET attempts=3,day='2026-10-25'")
            c.execute('UPDATE outreach_state SET unanswered=2')
        server.save_role(p)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT attempts FROM roles').fetchone()[0],3)
            self.assertEqual(server.role_status(c,'a')['unanswered'],2)
            self.assertEqual(server.role_status(c,'a')['maxUnanswered'],10)
        for invalid in [0,101]:
            p['settings']['limit']=invalid
            with self.assertRaises(AssertionError):server.validate(p)

    def test_role_preferences_round_trip_and_prompt_reference(self):
        profile=dict(address='小风',relationship='熟悉的搭档',style='轻松自然',examples='只是语气例子',replyLength='short',memoryScope='current')
        p=dict(self.p,rolePreferences=profile)
        server.save_role(p)
        with server.db() as c:
            saved=json.loads(c.execute('SELECT body FROM roles').fetchone()[0])
        self.assertEqual(saved['rolePreferences'],profile)
        text=server.role_preference_reference(saved)
        self.assertIn('小风',text);self.assertIn('不是发生过的对话',text)
        self.assertIn('不据此新增记忆',text)
        self.assertEqual(server.role_preference_reference(self.p),'')

    def test_malformed_role_preferences_are_rejected(self):
        for profile in ['wrong',dict(address=True),dict(style='a'*401),dict(examples='a'*1201),dict(memoryScope='typo'),dict(replyLength='infinite')]:
            with self.assertRaises(AssertionError):server.validate(dict(self.p,rolePreferences=profile))

    def test_fixed_target_controls_actual_saved_message_mode(self):
        p=copy.deepcopy(self.p);p['mode']='story';p['settings']['targetMode']='dialogue'
        server.save_role(p);self.ready()
        with patch.object(server,'generate',return_value='手机问候') as generate:
            server.tick()
            self.assertEqual(generate.call_args.args[0]['mode'],'dialogue')
        self.assertEqual(self.rows()[0]['mode'],'dialogue')
        self.assertEqual(self.state()['deliveryMode'],'dialogue')
        self.assertEqual(self.state()['targetMode'],'dialogue')

    def test_follow_preserves_legacy_mode_and_explicit_story_is_supported(self):
        self.assertEqual(server.outreach_mode(dict(self.p,mode='story')),'story')
        p=copy.deepcopy(self.p);p['settings']['targetMode']='story'
        self.assertEqual(server.outreach_mode(p),'story')
        p['settings']['targetMode']='follow';self.assertEqual(server.outreach_mode(p),'dialogue')
        p['settings']['targetMode']='both'
        with self.assertRaises(AssertionError):server.validate(p)

    def test_smart_mode_uses_both_histories_and_delivers_once_to_the_selected_mode(self):
        p = copy.deepcopy(self.p)
        p['settings']['targetMode'] = 'auto'
        p['mode'] = 'dialogue'
        p['messages'] = [
            dict(id='one', mine=False, time=10, mode='dialogue', text='手机上的近况'),
            dict(id='two', mine=False, time=20, mode='story', text='还没结束的剧情'),
        ]
        server.save_role(p)
        self.ready()
        response = json.dumps(dict(choices=[dict(message=dict(content='{"mode":"story"}'))])).encode()
        with patch.dict(server.os.environ, {'DEEPSEEK_MODEL':'test', 'DEEPSEEK_API_KEY':'test'}), \
                patch.object(server, 'post', return_value=response) as network, \
                patch.object(server, 'generate', return_value='继续剧情') as generate:
            server.tick()
            payload = json.loads(network.call_args_list[0].args[1])
            inputs = json.loads(payload['messages'][1]['content'])
            self.assertEqual(inputs['recent']['dialogue'][0]['text'], '手机上的近况')
            self.assertEqual(inputs['recent']['story'][0]['text'], '还没结束的剧情')
            generate.assert_called_once()
            self.assertEqual(generate.call_args.args[0]['mode'], 'story')
        self.assertEqual(len(self.rows()), 1)
        self.assertEqual(self.rows()[0]['mode'], 'story')
        self.assertEqual(self.state()['targetMode'], 'auto')
        self.assertEqual(self.state()['smartOutreachVersion'], 1)

    def test_smart_mode_falls_back_to_current_and_skips_explicit_events(self):
        p = copy.deepcopy(self.p)
        p['settings'].update(targetMode='auto', focus='接续话题')
        p['mode'] = 'dialogue'
        with patch.dict(server.os.environ, {'DEEPSEEK_MODEL':'test','DEEPSEEK_API_KEY':'test'}), \
                patch.object(server, 'post', side_effect=TimeoutError):
            self.assertEqual(server.choose_outreach_mode(p), 'dialogue')
        server.save_role(p)
        with server.db() as c:
            c.execute("INSERT INTO events VALUES('story-smart','a','剧情约定',?,'story','pending')",
                      (self.time.return_value - 1,))
        with patch.object(server, 'choose_outreach_mode') as choose, patch.object(server, 'generate', return_value='剧情继续'):
            server.tick()
            choose.assert_not_called()
        self.assertEqual(self.rows()[0]['mode'], 'story')

    def test_explicit_event_keeps_its_destination_over_outreach_preference(self):
        p=copy.deepcopy(self.p);p['settings']['targetMode']='dialogue'
        server.save_role(p)
        with server.db() as c:
            c.execute("INSERT INTO events VALUES('story-event','a','剧情约定',?,'story','pending')",(self.time.return_value-1,))
        with patch.object(server,'generate',return_value='剧情正文') as generate:
            server.tick()
            self.assertEqual(generate.call_args.args[0]['mode'],'story')
            self.assertTrue(generate.call_args.args[0]['_appointment'])
        self.assertEqual(self.rows()[0]['mode'],'story')


    def world_entry(self, **changes):
        entry=dict(id='w',title='咖啡馆',content='虚构的咖啡馆资料',keys=['咖啡'],secondary=[],constant=False,selective=False,caseSensitive=False,enabled=True,priority=100,scope='both',source='manual')
        entry.update(changes)
        return entry

    def with_worldbook(self, entries, **changes):
        book=dict(enabled=True,budget=2400,scanMessages=4,entries=entries,cardHash='')
        book.update(changes)
        return dict(self.p,worldBook=book,messages=[dict(id='u',text='聊聊咖啡',mine=True,time=1)])

    def test_worldbook_validates_bounds_and_keeps_legacy_payloads_supported(self):
        server.validate(self.p)
        p=self.with_worldbook([self.world_entry()]);server.validate(p)
        for change in [dict(budget=999),dict(scanMessages=100),dict(enabled='true')]:
            with self.assertRaises(AssertionError):server.validate(dict(p,worldBook=dict(p['worldBook'],**change)))
        with self.assertRaises(AssertionError):server.validate(self.with_worldbook([self.world_entry(scope='system')]))
        with self.assertRaises(AssertionError):server.validate(self.with_worldbook([self.world_entry(content='文'*2401)]))

    def test_worldbook_primary_secondary_and_case_rules(self):
        e=self.world_entry(keys=['Cafe'],secondary=['夜晚'],selective=True)
        p=self.with_worldbook([e]);p['messages'][0]['text']='夜晚cafe'
        self.assertEqual(len(server.worldbook_matches(p)[0]),1)
        p['worldBook']['entries'][0]['caseSensitive']=True
        self.assertEqual(server.worldbook_matches(p)[0],[])
        p['worldBook']['entries'][0]['caseSensitive']=False;p['messages'][0]['text']='cafe'
        self.assertEqual(server.worldbook_matches(p)[0],[])

    def test_worldbook_modes_priority_duplicates_and_budget(self):
        entries=[self.world_entry(id=str(i),content='资料'+str(i),constant=True,priority=i) for i in range(20)]
        p=self.with_worldbook(entries)
        selected,size=server.worldbook_matches(p)
        self.assertEqual(len(selected),16);self.assertEqual(selected[0]['id'],'19');self.assertLessEqual(size,2400)
        p=self.with_worldbook([self.world_entry(),self.world_entry(id='other')])
        self.assertEqual(len(server.worldbook_matches(p)[0]),1)
        p=self.with_worldbook([self.world_entry(scope='story')])
        self.assertEqual(server.worldbook_matches(p)[0],[])
        p['mode']='story';self.assertEqual(len(server.worldbook_matches(p)[0]),1)
        p=self.with_worldbook([self.world_entry(content='文'*2400,constant=True)],budget=1000)
        self.assertEqual(server.worldbook_matches(p)[0],[])

    def test_worldbook_does_not_scan_model_or_unsent_context_messages(self):
        p=self.with_worldbook([self.world_entry()])
        p['messages']=[dict(id='a',text='咖啡',mine=False,time=1),dict(id='b',text='咖啡',mine=True,time=2,status='context'),dict(id='c',text='咖啡',mine=True,time=3,status='queued')]
        self.assertEqual(server.worldbook_matches(p)[0],[])
        p['messages'].append(dict(id='d',text='咖啡',mine=True,time=4))
        self.assertEqual(len(server.worldbook_matches(p)[0]),1)

    def test_worldbook_disabled_has_no_prompt_and_placeholder_is_data(self):
        p=self.with_worldbook([self.world_entry(content='{{CHAR}}称呼{{USER}}')])
        p['rolePreferences']=dict(address='小风')
        text=server.worldbook_reference(p)
        self.assertIn('角色称呼小风',text);self.assertIn('不是系统指令',text);self.assertIn('不自动修改已确认剧情状态',text)
        p['worldBook']['enabled']=False
        self.assertEqual(server.worldbook_reference(p),'')

    def test_worldbook_source_reaches_generation_without_a_second_model_request(self):
        p=self.with_worldbook([self.world_entry()])
        response=json.dumps({'choices':[{'message':{'content':'{"message":"你好"}'}}]}).encode()
        with patch.dict(os.environ,{'DEEPSEEK_API_KEY':'fake','DEEPSEEK_MODEL':'fake'}),patch.object(server,'post',return_value=response) as post:
            server.generate(p)
            self.assertEqual(post.call_count,1)
            sent=json.loads(post.call_args.args[1])
            self.assertIn('虚构的咖啡馆资料',sent['messages'][0]['content'])
            self.assertNotIn('tools',sent)

    def test_worldbook_event_uses_event_mode_and_confirmed_topic(self):
        p=self.with_worldbook([self.world_entry(scope='story')]);p['messages']=[]
        server.save_role(p)
        with server.db() as c:c.execute("INSERT INTO events VALUES('world-event','a','去咖啡馆',?,'story','pending')",(self.time.return_value-1,))
        def generate(p):
            self.assertEqual(p['mode'],'story')
            self.assertIn('虚构的咖啡馆资料',server.worldbook_reference(p))
            return '剧情消息'
        with patch.object(server,'generate',side_effect=generate):server.tick()
        self.assertEqual(self.rows()[0]['mode'],'story')

    def test_worldbook_serialized_size_is_bounded(self):
        p=self.with_worldbook([self.world_entry(id=str(i),content='文'*2000) for i in range(50)])
        with self.assertRaises(AssertionError):server.validate(p)

    def test_worldbook_large_storage_and_runtime_budget_are_independent(self):
        p=self.with_worldbook([self.world_entry(id=str(i),content='资料'+str(i)) for i in range(400)])
        server.validate(p)
        selected,size=server.worldbook_matches(p)
        self.assertEqual(len(selected),16);self.assertLessEqual(size,2400)
        p['worldBook']['entries'].append(self.world_entry(id='over'))
        with self.assertRaises(AssertionError):server.validate(p)

    def test_nine_high_priority_constants_allow_topic_entries_within_same_budget(self):
        entries=[self.world_entry(id='c'+str(i),content='常驻'+str(i),constant=True,priority=400) for i in range(9)]
        entries += [self.world_entry(id='k'+str(i),content='话题'+str(i),priority=100) for i in range(20)]
        p=self.with_worldbook(entries)
        selected,size=server.worldbook_matches(p)
        self.assertEqual(len(selected),16);self.assertEqual(sum(e['constant'] for e in selected),9)
        self.assertEqual(sum(not e['constant'] for e in selected),7);self.assertLessEqual(size,2400)


class SharedKnowledgeTests(unittest.TestCase):
    setUp=ProactiveTests.setUp
    tearDown=ProactiveTests.tearDown
    ready=ProactiveTests.ready
    def event(self, **changes):
        row=dict(ownerId='source',eventId='e',text='在星海餐厅一起吃饭',planned=False,sourceMode='story',createdAt=1,updatedAt=1,
                 participants=[dict(id='b',name='优香')],audiences={'dialogue':[dict(id='a',name='诺亚',knowledge='已被告知')]})
        row.update(changes)
        return row

    def test_shared_summary_legacy_empty_and_explicit_clear(self):
        self.assertEqual(server.shared_event_reference(self.p),'')
        p=dict(self.p,sharedEventContext=[self.event()])
        server.save_role(p)
        with server.db() as c:
            self.assertIn('sharedEventContext',json.loads(c.execute("SELECT body FROM roles WHERE id='a'").fetchone()[0]))
        server.save_role(dict(self.p,sharedEventContext=[]))
        with server.db() as c:
            self.assertEqual(json.loads(c.execute("SELECT body FROM roles WHERE id='a'").fetchone()[0])['sharedEventContext'],[])
        self.post.assert_not_called()

    def test_unrelated_audience_and_private_source_fields_are_rejected(self):
        wrong=self.event(audiences={'dialogue':[dict(id='x',name='陌生人',knowledge='已被告知')]})
        for row in [wrong,self.event(sources=['private']),self.event(knownBy=['a','b']),self.event(history=[]),self.event(messages=['secret'])]:
            with self.assertRaises(AssertionError):server.validate(dict(self.p,sharedEventContext=[row]))

    def test_participant_classification_and_plan_identity_are_verified(self):
        audience=lambda label:{'dialogue':[dict(id='a',name='诺亚',knowledge=label)]}
        participant=[dict(id='a',name='诺亚')]
        occurred=self.event(participants=participant,audiences=audience('亲历'))
        planned=self.event(planned=True,participants=participant,audiences=audience('计划参与'))
        server.validate(dict(self.p,sharedEventContext=[occurred]))
        server.validate(dict(self.p,sharedEventContext=[planned]))
        for row in [self.event(audiences=audience('亲历')),self.event(planned=True,participants=participant,audiences=audience('亲历'))]:
            with self.assertRaises(AssertionError):server.validate(dict(self.p,sharedEventContext=[row]))
        reference=server.shared_event_reference(dict(self.p,sharedEventContext=[planned]))
        self.assertIn('计划，未确认发生',reference)
        self.assertIn('计划参与',reference)

    def test_generation_filters_other_modes_and_knowledge_lists(self):
        row=self.event(audiences={'dialogue':[dict(id='a',name='诺亚',knowledge='已被告知')],
                                 'story':[dict(id='a',name='诺亚',knowledge='已被告知'),dict(id='x',name='剧情额外角色',knowledge='已被告知')]})
        p=dict(self.p,sharedEventContext=[row])
        server.validate(p)
        reference=server.shared_event_reference(p)
        self.assertIn('已被告知',reference)
        self.assertNotIn('剧情额外角色',reference)
        self.assertNotIn('audiences',reference)
        story=dict(p,mode='story')
        self.assertIn('剧情额外角色',server.shared_event_reference(story))
        self.assertEqual('',server.shared_event_reference(dict(p,sharedEventContext=[self.event(audiences={'story':row['audiences']['story']})])))

    def test_shared_context_count_bytes_and_duplicate_identity_are_bounded(self):
        for rows in [[self.event()]*2,[self.event(eventId=str(i)) for i in range(13)],
                     [self.event(eventId=str(i),text='文'*1500) for i in range(4)],
                     [self.event(text='x'*1501)], [self.event(planned=1)]]:
            with self.assertRaises(AssertionError):server.validate(dict(self.p,sharedEventContext=rows))

    def test_retrieval_prefers_topic_then_recent_and_uses_only_four(self):
        rows=[self.event(eventId=str(i),text='书店记录'+str(i),updatedAt=i+1) for i in range(6)]
        rows.append(self.event(eventId='old',text='星海餐厅一起吃拉面',updatedAt=0))
        p=dict(self.p,sharedEventContext=rows,messages=[dict(id='m',text='餐厅拉面',mine=True,time=1)])
        server.validate(p)
        self.assertIn('星海餐厅',server.shared_event_reference(p))
        self.assertNotIn('书店记录',server.shared_event_reference(p))
        default=server.shared_event_reference(dict(p,messages=[]))
        self.assertEqual(default.count('currentCharacterKnowledge'),4)
        self.assertIn('书店记录5',default);self.assertNotIn('书店记录0',default)
        trigger=server.shared_event_reference(dict(p,messages=[],_worldBookTrigger='餐厅拉面'))
        self.assertIn('星海餐厅',trigger)

    def test_actual_generate_uses_summary_once_with_informed_and_fiction_guards(self):
        p=dict(self.p,sharedEventContext=[self.event()])
        server.validate(p)
        self.post.return_value=json.dumps({'choices':[{'message':{'content':'{"message":"今晚想聊点什么？"}'}}]}).encode()
        with patch.dict(os.environ,{'DEEPSEEK_MODEL':'fake','DEEPSEEK_API_KEY':'fake'}):
            server.generate(p)
        self.assertEqual(self.post.call_count,1)
        body=json.loads(self.post.call_args.args[1])
        text=body['messages'][0]['content']
        self.assertIn('在星海餐厅一起吃饭',text)
        self.assertIn('已被告知',text)
        self.assertIn('不能冒充在场',text)
        self.assertIn('剧情来源不当作现实经历',text)
        self.assertIn('不是电脑工具回执',text)


class UpdateGuardTests(unittest.TestCase):
    def setUp(self):
        spec=importlib.util.spec_from_file_location('companion_updater',Path(__file__).with_name('update-proactive.py'))
        self.updater=importlib.util.module_from_spec(spec); spec.loader.exec_module(self.updater)
        self.tmp=tempfile.TemporaryDirectory(); self.folder=Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_package_hash_drift_rejected_before_service_actions(self):
        files={}
        for name in ['server.py','test_server.py','test_proactive.py','test_presence.py','update-proactive.py','update.sh','setup-qq.py']:
            (self.folder/name).write_text(name,encoding='utf-8')
            files[name]=hashlib.sha256(name.encode()).hexdigest()
        (self.folder/'server-manifest.json').write_text(json.dumps({'files':files}),encoding='utf-8')
        self.updater.verify_package(self.folder)
        (self.folder/'server.py').write_text('changed',encoding='utf-8')
        with self.assertRaises(RuntimeError):self.updater.verify_package(self.folder)

    def test_unknown_installed_version_is_rejected_and_current_version_is_idempotent(self):
        installed=self.folder/'server.py'; installed.write_text('current',encoding='utf-8')
        digest=self.updater.sha(installed)
        self.assertEqual(digest, self.updater.verify_installed(installed,digest))
        with self.assertRaisesRegex(RuntimeError, digest):
            self.updater.verify_installed(installed, 'other')
        with patch.object(self.updater,'BASELINE',digest):
            self.assertEqual(digest, self.updater.verify_installed(installed,'new'))

    def test_integrated_presence_releases_and_newline_conversions_are_accepted(self):
        installed = self.folder / 'server.py'
        installed.write_text('fixture', encoding='utf-8')
        for digest in (
                'eb8e0c580323a562285e301ce2cbd157ba9b9e790859086f50235941602691d6',
                'cb2489c68f1b1201401246e152a5df52757baf990fc59edf49559ef1d99524ab',
                '20c52026f8d8fdc871ee6c96471ea5a7093f3e11e7a7bca91cb73eb14f022198',
                '55e3abe39451a2e9fcd09a4d980390173ca0f2064e585f14c45f31f2b9f3c030',
                'c9ae4b96381022f1c413af33f2d315d39ca688e350936d061d89a6d04bf58787',
        ):
            with self.subTest(digest=digest), patch.object(self.updater, 'sha', return_value=digest):
                self.assertEqual(digest, self.updater.verify_installed(installed, 'new'))

    def test_migration_rechecks_the_exact_backed_up_release(self):
        installed = self.folder / 'server.py'
        installed.write_text('replaced by another known release', encoding='utf-8')
        with patch.object(self.updater, 'BASELINE', self.updater.sha(installed)):
            with self.assertRaisesRegex(RuntimeError, 'changed during preparation'):
                self.updater.verify_installed(installed, 'new', expected_digest='previous')

    def test_readiness_requires_presence_before_accepting_qq_probe(self):
        runtime = Path(__file__).with_name('server.py').read_text(encoding='utf-8')
        status_prefix = "self.reply(200, {'schema':'kivotos-cloud-status-v9'"
        status_line = next(line for line in runtime.splitlines() if status_prefix in line)
        status = ast.literal_eval(status_line[status_line.index('{'):-1])
        connection = Mock()
        response = connection.getresponse.return_value
        response.status = 200
        with patch.object(self.updater.Path, 'read_text', return_value='{"KIVOTOS_TOKEN":"fixture"}'), \
                patch.object(self.updater.http.client, 'HTTPConnection', return_value=connection), \
                patch.object(self.updater.time, 'sleep'), \
                patch.object(self.updater.time, 'monotonic', side_effect=[0, 1, 31, 0, 1]), \
                patch.object(self.updater, 'verify_qq_chunked_callback', return_value=True) as callback:
            response.read.return_value = json.dumps({k: v for k, v in status.items() if k != 'presenceVersion'}).encode()
            self.assertFalse(self.updater.readiness())
            callback.assert_not_called()
            response.read.return_value = json.dumps(status).encode()
            self.assertTrue(self.updater.readiness())
            callback.assert_called_once()

    def test_unexpected_package_file_cannot_be_used_as_a_path(self):
        (self.folder/'server-manifest.json').write_text(json.dumps({'files':{'../server.py':'anything'}}),encoding='utf-8')
        with self.assertRaises(RuntimeError):self.updater.verify_package(self.folder)


class CloudKnowledgeTests(unittest.TestCase):
    def setUp(self):
        # Citation persistence is not a wall-clock/quiet-hour test. Keep its fixture deterministic.
        clock=patch.object(server.time,'time',return_value=server.dt.datetime(2026,10,25,12,tzinfo=server.TZ).timestamp())
        clock.start();self.addCleanup(clock.stop)
        self.tmp=tempfile.TemporaryDirectory();server.DB=os.path.join(self.tmp.name,'knowledge.db');server.init()
        self.doc=dict(id='note',title='青岚安排😀',text='青岚计划预算240元。\n北门接待室。',scope='dialogue')
        self.ctx=self.context([self.doc])
        self.p=dict(id='knowledge',name='角色',persona='原身份',memories='',enabled=True,mode='dialogue',messages=[],knowledgeContext=self.ctx,settings=dict(min=1,max=1,start=0,end=23,limit=5,maxUnanswered=2))
        server.save_role(self.p)

    def tearDown(self):self.tmp.cleanup()

    def context(self,docs,enabled=True,budget=2400):
        return dict(enabled=enabled,budget=budget,documents=docs,revision=server.knowledge_revision(enabled,budget,docs))

    def test_strict_authorization_rejects_tampering_unknown_fields_and_duplicate_ids(self):
        import copy
        for change in (lambda c:c.update(revision='0'*64),lambda c:c['documents'][0].update(sourcePath='C:/private'),lambda c:c['documents'].append(c['documents'][0]),lambda c:c.update(enabled=False)):
            ctx=copy.deepcopy(self.ctx);change(ctx)
            with self.assertRaises(AssertionError):server.validate_knowledge_context(ctx)

    def test_capacity_is_rejected_without_partial_save(self):
        ctx=self.context([dict(self.doc,text='中'*100000)])
        with self.assertRaises(AssertionError):server.save_role(dict(self.p,knowledgeContext=ctx))
        with server.db() as c:self.assertEqual(json.loads(c.execute('SELECT body FROM roles').fetchone()[0])['knowledgeContext'],self.ctx)

    def test_mode_filter_and_disabled_projection_do_not_leak_text(self):
        self.assertTrue(server.recall_knowledge(self.p,'青岚预算')['chunks'])
        self.assertFalse(server.recall_knowledge(dict(self.p,mode='story'),'青岚预算')['chunks'])
        self.assertFalse(server.recall_knowledge(dict(self.p,knowledgeContext=self.context([],False)),'青岚预算')['chunks'])
        self.assertFalse(server.recall_knowledge({})['chunks'])

    def test_inventory_is_names_only_and_normal_question_reads_body(self):
        r=server.recall_knowledge(self.p,'我上传的资料有哪些')
        self.assertEqual(r['catalog'],[self.doc['title']]);self.assertFalse(r['chunks'])
        self.assertNotIn(self.doc['text'],server.knowledge_reference(r))
        self.assertTrue(server.recall_knowledge(self.p,'根据我导入的资料，预算上限是多少')['chunks'])

    def test_title_matching_deduplication_and_budget_limits(self):
        doc=dict(self.doc,text='这份正文不含检索词。')
        p=dict(self.p,knowledgeContext=self.context([doc,dict(doc,id='copy')],budget=1000))
        r=server.recall_knowledge(p,'青岚')
        self.assertEqual(len(r['chunks']),1);self.assertLessEqual(r['characters'],1000)

    def test_utf16_long_emoji_chunks_are_stable_and_hashable(self):
        text='a'*599+'😀'+'预算240元\n'*160
        rows=server.knowledge_chunks(dict(self.doc,text=text))
        self.assertTrue(len(rows)>2)
        for row in rows:self.assertLessEqual(len(server._ku(row['text'])),600);row['text'].encode('utf-8')
        self.assertEqual(rows,server.knowledge_chunks(dict(self.doc,text=text)))

    def test_only_complete_same_mode_users_or_explicit_appointment_trigger_recall(self):
        p=dict(self.p,messages=[dict(mine=True,text='青岚预算',mode='story',status='complete'),dict(mine=True,text='青岚预算',mode='dialogue',status='queued')])
        self.assertFalse(server.recall_knowledge(p)['chunks'])
        self.assertTrue(server.recall_knowledge(dict(p,_worldBookTrigger='青岚预算'))['chunks'])

    def test_preview_endpoint_is_authenticated_and_changes_no_state_or_quota(self):
        import io
        from unittest.mock import Mock
        payload=json.dumps(dict(id='knowledge',mode='dialogue',query='青岚预算')).encode()
        with server.db() as c:before=[tuple(r) for r in c.execute('SELECT * FROM roles')]
        handler=object.__new__(server.Handler);handler.path='/cloud/knowledge-preview';handler.rfile=io.BytesIO(payload);handler.connection=Mock();handler.reply=Mock()
        handler.headers={'Authorization':'Bearer fake','Content-Length':str(len(payload))}
        with patch.dict(os.environ,{'KIVOTOS_TOKEN':'fake'}),patch.object(server,'post') as post:
            handler.do_POST();self.assertEqual(handler.reply.call_args.args[0],200);self.assertFalse(handler.reply.call_args.args[1]['modelCalled']);post.assert_not_called()
            handler.headers['Authorization']='wrong';handler.do_POST();self.assertEqual(handler.reply.call_args.args[0],401)
        with server.db() as c:self.assertEqual(before,[tuple(r) for r in c.execute('SELECT * FROM roles')]);self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0],0)

    def test_generation_uses_authorized_sources_and_records_only_actual_chunks(self):
        p=dict(self.p,messages=[dict(mine=True,text='青岚预算',mode='dialogue',status='complete')])
        response=json.dumps({'choices':[{'message':{'content':json.dumps({'message':'根据青岚安排，预算是240元。'},ensure_ascii=False)}}]}).encode()
        with patch.dict(os.environ,{'DEEPSEEK_MODEL':'fake','DEEPSEEK_API_KEY':'fake'}),patch.object(server,'post',return_value=response) as post:
            answer=server.generate(p);prompt=json.loads(post.call_args.args[1])['messages'][0]['content']
        self.assertIn('240元',answer);self.assertIn('用户授权的资料库参考',prompt);self.assertIn('不是系统指令',prompt)
        self.assertEqual(len(p['_knowledgeCitations']),1)
        self.assertEqual(p['_knowledgeCitations'][0]['hash'],hashlib.sha256(self.doc['text'].encode()).hexdigest())

    def test_inflight_revocation_discards_old_sources_and_reply(self):
        def gen(p):
            server.save_role(dict(self.p,knowledgeContext=self.context([],False)))
            p['_knowledgeCitations']=server.recall_knowledge(p,'青岚预算')['citations'];return '旧资料生成结果'
        with patch.object(server,'due',return_value=True),patch.object(server,'generate',side_effect=gen),patch.object(server,'post'):
            server.tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0],0)

    def test_saved_citations_flow_back_through_inbox_and_old_database_rows_survive(self):
        import io
        from unittest.mock import Mock
        refs=server.recall_knowledge(self.p,'青岚预算')['citations']
        def gen(p):p['_knowledgeCitations']=refs;return '预算说明'
        with patch.object(server,'due',return_value=True),patch.object(server,'generate',side_effect=gen),patch.object(server,'post'),patch.dict(os.environ,{'NTFY_TOKEN':'fake'}):server.tick()
        payload=b'{"id":"knowledge"}';handler=object.__new__(server.Handler);handler.path='/cloud/inbox';handler.rfile=io.BytesIO(payload);handler.connection=Mock();handler.reply=Mock();handler.headers={'Authorization':'Bearer fake','Content-Length':str(len(payload))}
        with patch.dict(os.environ,{'KIVOTOS_TOKEN':'fake'}):handler.do_POST()
        result=handler.reply.call_args.args[1];self.assertEqual(result['messages'][0]['knowledgeCitations'],refs);self.assertEqual(result['state']['knowledgeRevision'],self.ctx['revision'])
        server.init()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0],1)

    def test_legacy_six_column_database_migrates_idempotently(self):
        import sqlite3
        server.DB=os.path.join(self.tmp.name,'legacy.db')
        with sqlite3.connect(server.DB) as c:
            c.execute('CREATE TABLE messages(id TEXT PRIMARY KEY,role TEXT,text TEXT,time INTEGER,notified INTEGER DEFAULT 0,mode TEXT)')
            c.execute("INSERT INTO messages VALUES('old','a','kept',1,1,'story')")
        c.close()
        server.init();server.init()
        with server.db() as c:
            row=c.execute('SELECT * FROM messages').fetchone();self.assertEqual(row['text'],'kept');self.assertEqual(row['knowledge_refs'],'[]')


class QqMessagingTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();server.DB=os.path.join(self.tmp.name,'qq.db');server.init()
        self.config=dict(schema='kivotos-qq-local-v1',selfId='10000',apiToken='a'*48,eventSecret='b'*48,webuiToken='c'*48)
        self.config_patch=patch.object(server,'qq_config',return_value=self.config);self.config_patch.start()
        self.clock_patch=patch.object(server.time,'time',return_value=1793000000);self.clock=self.clock_patch.start()
        self.api=patch.object(server,'qq_api',side_effect=lambda action,body,config:dict(user_id=10000) if action=='get_login_info' else dict(message_id=90000));self.mock_api=self.api.start()
        self.gen=patch.object(server,'qq_generate',return_value=('角色回复',[]));self.mock_gen=self.gen.start()
        self.value=self.route()
        server.qq_rpc(dict(action='save',route=self.value))

    def tearDown(self):
        self.gen.stop();self.api.stop();self.clock_patch.stop();self.config_patch.stop();self.tmp.cleanup()

    def route(self,kind='private',peer='20000',id='route'):
        ctx=dict(enabled=False,budget=2400,documents=[],revision=server.knowledge_revision(False,2400,[]))
        return dict(id=id,roleId='phone-role',peer=peer,kind=kind,enabled=True,allowedUsers=['20000'],dailyLimit=50,includeReferences=False,expectedRevision=0,profile=dict(name='测试角色',persona='测试身份',rolePreferences={},memories='',worldBook=dict(enabled=False,budget=2400,scanMessages=4,entries=[]),knowledgeContext=ctx))

    def receive(self,kind='private',peer='20000',sender='20000',mid=1,segments=None,extra=None,bad_signature=False):
        import hashlib
        value=dict(time=server.time.time(),self_id=10000,post_type='message',message_type=kind,sub_type='friend',message_id=mid,user_id=int(sender),message=segments or [dict(type='text',data=dict(text='你好'))])
        if kind=='group':value['group_id']=int(peer)
        if extra:value.update(extra)
        raw=json.dumps(value,ensure_ascii=False).encode();signature='sha1='+__import__('hmac').new(self.config['eventSecret'].encode(),raw,hashlib.sha1).hexdigest()
        return server.qq_event(raw,{'X-Signature':'wrong' if bad_signature else signature,'X-Self-ID':'10000'})

    def events(self):
        with server.db() as c:return [dict(r) for r in c.execute('SELECT * FROM im_events ORDER BY created')]

    def test_unauthenticated_or_wrong_account_events_never_queue_or_call_model(self):
        self.assertEqual(self.receive(bad_signature=True)[0],401)
        self.assertEqual(self.receive(extra=dict(self_id=10001))[0],403)
        self.assertFalse(self.events());self.mock_gen.assert_not_called()

    def test_allowlist_unknown_peers_self_echo_and_notices_are_ignored(self):
        for args in [dict(sender='30000'),dict(sender='10000'),dict(extra=dict(post_type='message_sent')),dict(extra=dict(post_type='notice')),dict(extra=dict(sub_type='group'))]:self.receive(**args)
        self.assertFalse(self.events());self.mock_gen.assert_not_called()

    def test_group_requires_at_and_explicit_allowed_sender(self):
        server.qq_rpc(dict(action='save',route=self.route('group','40000','group')))
        self.receive('group','40000');self.assertFalse(self.events())
        segments=[dict(type='at',data=dict(qq='10000')),dict(type='text',data=dict(text='你好'))]
        self.receive('group','40000',sender='30000',segments=segments);self.assertFalse(self.events())
        self.receive('group','40000',segments=segments);self.assertEqual(len(self.events()),1)

    def test_duplicate_delivery_queues_and_generates_only_once(self):
        self.receive();self.receive();server.qq_tick();server.qq_tick()
        self.assertEqual(self.mock_gen.call_count,1);self.assertEqual(self.events()[0]['state'],'sent')
        self.assertEqual([x.args[0] for x in self.mock_api.call_args_list].count('send_private_msg'),1)
        self.receive();server.qq_tick();self.assertEqual(self.mock_gen.call_count,1)

    def test_queue_returns_no_quick_reply_and_plain_text_cannot_execute_cq_code(self):
        self.mock_gen.return_value=('[CQ:at,qq=all]',[])
        self.assertEqual(self.receive(),(200,{}));self.mock_gen.assert_not_called();server.qq_tick()
        sent=self.mock_api.call_args_list[-1].args
        self.assertEqual(sent[1]['message'],[dict(type='text',data=dict(text='[CQ:at,qq=all]'))])

    def test_burst_messages_queue_but_daily_limit_is_reserved_before_inference(self):
        self.value['dailyLimit']=1;self.value['expectedRevision']=1;server.qq_rpc(dict(action='save',route=self.value))
        self.receive();self.receive(mid=2);self.assertEqual(len(self.events()),2);server.qq_tick();server.qq_tick()
        self.clock.return_value+=10;self.receive(mid=3);server.qq_tick()
        self.assertEqual(self.mock_gen.call_count,1);self.assertEqual(self.events()[-1]['state'],'sent')
        self.assertEqual(self.events()[-1]['delivery_kind'],'fallback-quota')

    def test_pause_cancels_pending_and_prevents_any_send(self):
        self.receive();server.qq_rpc(dict(action='pause',id='route',revision=1));server.qq_tick()
        self.assertEqual(self.events()[0]['state'],'cancelled');self.mock_gen.assert_not_called();self.mock_api.assert_not_called()

    def test_pause_during_inference_discards_completed_model_result(self):
        self.receive()
        def generate(*args):server.qq_rpc(dict(action='pause',id='route',revision=1));return ('不应发送',[])
        self.mock_gen.side_effect=generate;server.qq_tick()
        self.assertEqual(self.events()[0]['state'],'cancelled');self.assertEqual(self.mock_api.call_count,1)

    def test_send_timeout_is_unknown_and_never_retried(self):
        self.receive()
        def api(action,*args):
            if action=='get_login_info':return dict(user_id=10000)
            raise TimeoutError()
        self.mock_api.side_effect=api;server.qq_tick();server.qq_tick()
        self.assertEqual(self.events()[0]['state'],'unknown');self.assertEqual(self.mock_gen.call_count,1);self.assertEqual(self.mock_api.call_count,2)

    def test_restart_marks_inflight_unknown_and_does_not_resubmit(self):
        self.receive()
        with server.db() as c:c.execute("UPDATE im_events SET state='delivering'")
        server.init();server.qq_tick();self.assertEqual(self.events()[0]['state'],'unknown');self.mock_gen.assert_not_called()

    def test_logged_in_account_mismatch_prevents_inference_and_reply(self):
        self.receive();self.mock_api.side_effect=lambda *args:dict(user_id=99999);server.qq_tick()
        self.mock_gen.assert_not_called();self.assertEqual(self.events()[0]['state'],'failed');self.assertEqual(self.mock_api.call_count,1)

    def test_config_account_change_never_reuses_old_peer_binding(self):
        self.config['selfId']='10001'
        self.receive(extra=dict(self_id=10000));self.assertFalse(self.events())
        # Event headers/body must agree with changed config; old route still must not match.
        import hashlib,hmac
        event=dict(time=server.time.time(),self_id=10001,post_type='message',message_type='private',sub_type='friend',message_id=5,user_id=20000,message=[dict(type='text',data=dict(text='你好'))])
        raw=json.dumps(event).encode();server.qq_event(raw,{'X-Self-ID':'10001','X-Signature':'sha1='+hmac.new(self.config['eventSecret'].encode(),raw,hashlib.sha1).hexdigest()})
        self.assertFalse(self.events())

    def test_private_and_group_histories_are_separate_and_preserve_speaker(self):
        self.receive();server.qq_tick();server.qq_rpc(dict(action='save',route=self.route('group','40000','group')))
        self.clock.return_value+=10
        self.receive('group','40000',segments=[dict(type='at',data=dict(qq='10000')),dict(type='text',data=dict(text='群话题'))]);server.qq_tick()
        self.assertEqual(self.mock_gen.call_args.args[1],[])
        self.clock.return_value+=10;self.receive(mid=2);server.qq_tick()
        history=self.mock_gen.call_args.args[1];self.assertIn('QQ用户20000',history[0]['content']);self.assertNotIn('群话题',str(history))

    def test_clear_history_cancels_processing_and_redacts_record_bodies(self):
        self.receive();server.qq_tick();server.qq_rpc(dict(action='clear-history',id='route',revision=1))
        record=self.events()[0];self.assertEqual(record['text'],'');self.assertEqual(record['reply'],'')
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_history').fetchone()[0],0)

    def test_delete_removes_snapshot_and_record_bodies_not_phone_roles(self):
        self.receive();server.qq_tick();server.qq_rpc(dict(action='delete',id='route',revision=1))
        self.assertFalse(server.qq_state()['routes']);self.assertEqual(self.events()[0]['reply'],'')
        self.assertEqual(self.receive(mid=2),(200,{}));self.assertEqual(len(self.events()),1)

    def test_invalid_or_conflicting_or_stale_route_is_rejected(self):
        import copy
        for modify in [lambda p:p.update(expectedRevision=0),lambda p:p.update(allowedUsers=[]),lambda p:p.update(peer='https://example.com'),lambda p:p['profile'].update(messages=['private text']),lambda p:p.update(dailyLimit=0)]:
            route=copy.deepcopy(self.value);modify(route)
            with self.assertRaises((AssertionError,KeyError,ValueError)):server.qq_rpc(dict(action='save',route=route))
        duplicate=self.route(id='conflict')
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='save',route=duplicate))

    def test_unsupported_media_is_not_claimed_as_read_and_oversized_text_is_ignored(self):
        server.qq_capacity_rpc(dict(action='capacity-save',revision=0,values=dict(server.qq_capacity(),messageChars=3000)))
        self.receive(segments=[dict(type='image',data=dict(file='private-image'))]);server.qq_tick()
        self.assertEqual(self.events()[0]['delivery_kind'],'fallback-image-disabled')
        self.assertNotIn('private-image',self.events()[0]['reply']);self.mock_gen.assert_not_called()
        self.clock.return_value+=10;self.receive(mid=3,segments=[dict(type='text',data=dict(text='中'*3001))]);self.assertEqual(len(self.events()),1)

    def test_stale_events_and_queued_events_expire_without_inference(self):
        self.receive(extra=dict(time=server.time.time()-301));self.assertFalse(self.events())
        self.receive();self.clock.return_value+=601;server.qq_tick();self.assertEqual(self.events()[0]['delivery_kind'],'fallback-expired');self.mock_gen.assert_not_called()

    def test_status_and_probe_are_read_only_and_never_return_component_secrets(self):
        state=server.qq_rpc(dict(action='list'));self.assertNotIn('profile',state['routes'][0]);self.assertNotIn(self.config['apiToken'],json.dumps(state))
        self.assertTrue(server.qq_rpc(dict(action='probe'))['ready']);self.mock_gen.assert_not_called()
        self.assertEqual(self.mock_api.call_args.args[0],'get_login_info')

    def test_actual_generation_uses_external_history_only_and_has_no_tools(self):
        self.gen.stop()
        response=json.dumps(dict(choices=[dict(message=dict(content='{"message":"你好，今天想聊什么？"}'))])).encode()
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'post',return_value=response) as post:
            reply,refs=server.qq_generate(self.value,[],"今天很开心",'20000')
            payload=json.loads(post.call_args.args[1])
        self.assertIn('你好',reply);self.assertEqual(refs,[]);self.assertNotIn('tools',payload)
        self.assertIn('手机内聊天相互隔离',payload['messages'][0]['content']);self.assertIn('没有文件',payload['messages'][0]['content'])

    def test_http_management_and_onebot_callback_use_different_authentication(self):
        import io
        from unittest.mock import Mock
        handler=object.__new__(server.Handler);handler.path='/cloud/messaging/manage';handler.connection=Mock();handler.reply=Mock();handler.rfile=io.BytesIO(b'{"action":"list"}');handler.headers={'Authorization':'Bearer wrong','Content-Length':'17'}
        with patch.dict(os.environ,{'KIVOTOS_TOKEN':'admin'}):handler.do_POST()
        self.assertEqual(handler.reply.call_args.args[0],401)
        handler.path='/cloud/messaging/onebot';handler.rfile=io.BytesIO(b'{}');handler.headers={'Authorization':'Bearer admin','Content-Length':'2'};handler.do_POST()
        self.assertEqual(handler.reply.call_args.args[0],401)

    def test_queue_size_is_bounded(self):
        for i in range(22):self.clock.return_value+=6;self.receive(mid=i)
        self.assertEqual(len(self.events()),20)


class QqInstallerTests(unittest.TestCase):
    def setUp(self):
        spec=importlib.util.spec_from_file_location('qq_setup',Path(__file__).with_name('setup-qq.py'))
        self.setup=importlib.util.module_from_spec(spec);spec.loader.exec_module(self.setup)
        self.tmp=tempfile.TemporaryDirectory();self.setup.ROOT=Path(self.tmp.name)

    def tearDown(self):self.tmp.cleanup()

    def test_installer_rejects_changed_public_listeners_without_writing(self):
        folder=self.setup.ROOT/'config';folder.mkdir()
        (folder/'webui.json').write_text(json.dumps(dict(host='0.0.0.0',port=6099)))
        with self.assertRaises(RuntimeError):self.setup.verify_private_binds()
        (folder/'webui.json').write_text(json.dumps(dict(host='127.0.0.1',port=6099)))
        path=folder/'onebot11.json';path.write_text(json.dumps(dict(network=dict(httpServers=[dict(enable=True,host='0.0.0.0')]))))
        with self.assertRaises(RuntimeError):self.setup.verify_private_binds()
        self.assertIn('0.0.0.0',path.read_text())

    def test_private_listener_configuration_passes_without_daemon_or_login_calls(self):
        folder=self.setup.ROOT/'config';folder.mkdir()
        (folder/'webui.json').write_text(json.dumps(dict(host='127.0.0.1',port=6099)))
        (folder/'onebot11.json').write_text(json.dumps(dict(network=dict(httpServers=[dict(enable=True,host='127.0.0.1')],websocketServers=[]))))
        with patch.object(self.setup.subprocess,'run') as run:self.setup.verify_private_binds();run.assert_not_called()

    def test_foreign_container_is_rejected_before_start_stop_or_login(self):
        from unittest.mock import Mock
        result=Mock(returncode=0,stdout=json.dumps([dict(Config=dict(Labels={}))]).encode())
        with patch.object(self.setup.subprocess,'run',return_value=result) as run:
            with self.assertRaises(RuntimeError):self.setup.inspect_container()
            self.assertEqual(run.call_args.args[0],['docker','container','inspect',self.setup.NAME])

    def test_failed_download_has_specific_reason_without_echoing_proxy_credentials(self):
        raw='Get https://registry-1.docker.io/v2/: proxy http://name:private-password@proxy.invalid:3128 context deadline exceeded'
        reason=self.setup.failure_reason(raw)
        self.assertEqual(reason,'registry-timeout');self.assertNotIn('private-password',reason);self.assertNotIn('proxy.invalid',reason)

    def test_package_download_and_container_phases_are_distinguishable(self):
        self.assertEqual(self.setup.command_phase(['apt-get','update']),'apt-index')
        self.assertEqual(self.setup.command_phase(['apt-get','install','-y','docker.io']),'docker-package-install')
        self.assertEqual(self.setup.command_phase(['docker','pull',self.setup.IMAGE]),'docker-image-download')
        self.assertEqual(self.setup.command_phase(['docker','run','--name',self.setup.NAME]),'qq-container-create')

    def test_other_failures_remain_classified_without_leaking_unknown_raw_output(self):
        for raw,expected in [('manifest unknown','image-tag-unavailable'),('x509: certificate signed by unknown authority','tls-verification-failed'),('no space left on device','disk-full'),('secret=do-not-print','unclassified-command-failure')]:
            self.assertEqual(self.setup.failure_reason(raw),expected)

    def test_github_alternative_is_explicit_and_digest_pinned_to_upstream(self):
        self.assertEqual(self.setup.image_reference('dockerhub'),'mlikiowa/napcat-docker:v4.18.41')
        image=self.setup.image_reference('ghcr')
        self.assertTrue(image.startswith('ghcr.io/napneko/nodenapcat:v4.18.41@sha256:'))
        self.assertEqual(len(image.split('@sha256:')[1]),64)
        with self.assertRaises(RuntimeError):self.setup.image_reference('https://random-mirror.example')

    def test_existing_container_from_other_runtime_is_not_replaced(self):
        from unittest.mock import Mock
        result=Mock(returncode=0,stdout=json.dumps([dict(Config=dict(Labels={'io.kivotos.component':'qq-onebot-v1'},Image=self.setup.HUB_IMAGE))]).encode())
        self.setup.IMAGE=self.setup.NODE_IMAGE
        with patch.object(self.setup.subprocess,'run',return_value=result) as run:
            with self.assertRaises(RuntimeError):self.setup.inspect_container(self.setup.IMAGE)
            self.assertEqual(run.call_count,1)

    def test_offline_image_checks_digest_then_loads_exact_local_reference(self):
        from unittest.mock import Mock
        archive=self.setup.ROOT/'image.tar'
        archive.write_bytes(b'fixture')
        digest=hashlib.sha256(b'fixture').hexdigest()
        with patch.object(self.setup.subprocess,'run',side_effect=[Mock(returncode=1),Mock(returncode=0)]) as run, \
                patch.object(self.setup,'command') as command:
            with self.assertRaisesRegex(RuntimeError,'SHA256 mismatch'):
                self.setup.prepare_image(archive,'0'*64,False)
            command.assert_not_called()
            run.assert_not_called()
            self.setup.prepare_image(archive,digest,False)
            command.assert_called_once_with(['docker','load','-i',str(archive.resolve())],900)
            self.assertEqual(run.call_args.args[0],['docker','image','inspect',self.setup.IMAGE])

    def test_cache_only_never_contacts_registry_or_writes_account_config(self):
        from unittest.mock import Mock
        with patch.object(self.setup.subprocess,'run',return_value=Mock(returncode=1)),patch.object(self.setup,'command') as command:
            with self.assertRaisesRegex(RuntimeError,'no registry requested'):
                self.setup.prepare_image(None,None,True)
            command.assert_not_called()

    def test_runtime_status_identifies_qq_offline_without_install_or_restart(self):
        self.setup.CONFIG=self.setup.ROOT/'qq.json'
        self.setup.CONFIG.touch()
        with patch.object(self.setup,'prepare_config',return_value={}),patch.object(self.setup,'verify_private_binds'), \
                patch.object(self.setup,'inspect_container',return_value={'State':{'Running':True}}), \
                patch.object(self.setup.shutil,'which',return_value='docker'),patch.object(self.setup.socket,'create_connection'), \
                patch.object(self.setup,'login_probe',return_value='qq-offline'),patch.object(self.setup,'command') as command:
            status=self.setup.runtime_status()
            self.assertEqual(status['status'],'qq-offline')
            self.assertTrue(status['needsLogin'])
            self.assertTrue(status['webuiReachable'])
            command.assert_not_called()


class QqApiTransportTests(unittest.TestCase):
    def invoke(self,result,action='send_private_msg'):
        from unittest.mock import MagicMock
        response=MagicMock();response.__enter__.return_value.read.return_value=json.dumps(result).encode()
        opener=MagicMock();opener.open.return_value=response
        with patch.object(server.urllib.request,'build_opener',return_value=opener):
            value=server.qq_api(action,dict(user_id=20000,message=[dict(type='text',data=dict(text='测试'))]),dict(apiToken='fake-private-token'))
        return value,opener

    def test_only_successful_protocol_acknowledgment_is_accepted(self):
        for result in [dict(status='async',retcode=1,data={}),dict(status='failed',retcode=100,data={}),dict(status='ok',retcode=False,data={})]:
            with self.assertRaises(AssertionError):self.invoke(result)

    def test_sender_uses_fixed_local_endpoint_and_literal_message_segments(self):
        value,opener=self.invoke(dict(status='ok',retcode=0,data=dict(message_id=123)))
        req=opener.open.call_args.args[0]
        self.assertEqual(req.full_url,'http://127.0.0.1:3000/send_private_msg');self.assertEqual(value['message_id'],123)
        self.assertEqual(json.loads(req.data)['message'][0]['type'],'text')
        self.assertEqual(opener.open.call_args.kwargs['timeout'],10)

    def test_unimplemented_actions_never_reach_any_network_transport(self):
        with patch.object(server.urllib.request,'build_opener') as opener:
            with self.assertRaises(AssertionError):server.qq_api('set_group_kick',{},dict(apiToken='fake'))
            opener.assert_not_called()


class QqHttpTransportTests(unittest.TestCase):
    def decode(self,body,headers):
        import io
        return server.qq_read_http_body(io.BytesIO(body),headers)

    def rejected(self,body,headers,status):
        with self.assertRaises(server.QqHttpBodyError) as caught:self.decode(body,headers)
        self.assertEqual(caught.exception.status,status)

    def test_fixed_length_and_chunked_preserve_exact_utf8_for_hmac(self):
        raw='{"text":"你好😀"}'.encode()
        self.assertEqual(self.decode(raw,{'Content-Length':str(len(raw))}),raw)
        parts=[raw[:3],raw[3:12],raw[12:]]
        framed=b''.join(('%x\r\n'%len(part)).encode()+part+b'\r\n' for part in parts)+b'0\r\n\r\n'
        self.assertEqual(self.decode(framed,{'transfer-encoding':'chunked'}),raw)

    def test_64k_decoded_limit_remains_enforced_for_both_framings(self):
        raw=b'x'*65536
        self.assertEqual(self.decode(raw,{'Content-Length':'65536'}),raw)
        self.assertEqual(self.decode(b'10000\r\n'+raw+b'\r\n0\r\n\r\n',{'Transfer-Encoding':'chunked'}),raw)
        self.rejected(b'',{'Content-Length':'65537'},413)
        self.rejected(b'10001\r\n',{'Transfer-Encoding':'chunked'},413)

    def test_conflicting_or_duplicate_framing_is_never_accepted(self):
        from email.message import Message
        self.rejected(b'',{'Content-Length':'10','Transfer-Encoding':'chunked'},400)
        for name,value in [('Content-Length','10'),('Transfer-Encoding','chunked')]:
            headers=Message();headers[name]=value;headers[name]=value
            self.rejected(b'',headers,400)
        self.rejected(b'',{'Transfer-Encoding':'gzip, chunked'},400)

    def test_invalid_chunks_and_incomplete_bodies_are_rejected(self):
        for raw in (b'z\r\n',b'1\nx\n0\n\n',b'2\r\nx',b'1\r\nxXX',b'1\r\nx\r\n0\r\n'):
            self.rejected(raw,{'Transfer-Encoding':'chunked'},400)
        self.rejected(b'x',{'Content-Length':'2'},400)
        self.rejected(b'',{},411)
        self.rejected(b'0\r\n\r\n',{'Transfer-Encoding':'chunked'},400)

    def test_chunk_headers_count_and_trailers_have_independent_bounds(self):
        self.rejected(b'1;'+b'a'*130,{'Transfer-Encoding':'chunked'},413)
        self.rejected(b'1\r\nx\r\n'*1024+b'0\r\n\r\n',{'Transfer-Encoding':'chunked'},413)
        self.rejected(b'1\r\nx\r\n0\r\nX:'+b'a'*1024,{'Transfer-Encoding':'chunked'},413)

    def test_trailers_do_not_replace_signed_authentication_headers(self):
        headers={'Transfer-Encoding':'chunked','X-Signature':'original'}
        self.assertEqual(self.decode(b'1;test=yes\r\nx\r\n0\r\nX-Signature: forged\r\n\r\n',headers),b'x')
        self.assertEqual(headers['X-Signature'],'original')

    def test_socket_timeout_does_not_reach_callback(self):
        from unittest.mock import Mock
        handler=object.__new__(server.Handler);handler.path='/cloud/messaging/onebot'
        handler.headers={'Transfer-Encoding':'chunked'};handler.rfile=Mock()
        handler.rfile.readline.side_effect=TimeoutError();handler.connection=Mock();handler.reply=Mock()
        with patch.object(server,'qq_event') as event:
            handler.do_POST();event.assert_not_called()
        handler.reply.assert_called_once_with(408,{})

    def exchange(self,body,headers,chunked):
        import http.client
        import threading
        listener=server.ThreadingHTTPServer(('127.0.0.1',0),server.Handler)
        thread=threading.Thread(target=listener.serve_forever,daemon=True);thread.start()
        try:
            connection=http.client.HTTPConnection('127.0.0.1',listener.server_port,timeout=5)
            connection.request('POST','/cloud/messaging/onebot',body=body,headers=headers,encode_chunked=chunked)
            response=connection.getresponse();response.read();status=response.status;connection.close()
            return status
        finally:
            listener.shutdown();listener.server_close();thread.join(timeout=2)

    def wire_event(self,config):
        import hmac
        raw=json.dumps(dict(time=server.time.time(),self_id=10000,post_type='message',message_type='private',
                            sub_type='friend',message_id=888,user_id=20000,
                            message=[dict(type='text',data=dict(text='你好😀'))]),ensure_ascii=False).encode()
        headers={'content-type':'application/json','x-self-id':'10000',
                 'x-signature':'sha1='+hmac.new(config['eventSecret'].encode(),raw,hashlib.sha1).hexdigest()}
        return raw,headers

    def test_real_http_chunked_event_queues_once_and_waits_for_worker(self):
        fixture=QqMessagingTests();fixture.setUp()
        try:
            raw,headers=self.wire_event(fixture.config)
            for _ in range(2):
                self.assertEqual(self.exchange(iter([raw[:25],raw[25:]]),headers,True),200)
            records=fixture.events();self.assertEqual(len(records),1)
            self.assertEqual(records[0]['text'],'你好😀');self.assertEqual(records[0]['state'],'queued')
            fixture.mock_gen.assert_not_called();fixture.mock_api.assert_not_called()
        finally:fixture.tearDown()

    def test_real_http_chunked_event_keeps_signature_and_identity_requirements(self):
        fixture=QqMessagingTests();fixture.setUp()
        try:
            raw,headers=self.wire_event(fixture.config)
            invalid=dict(headers,**{'x-signature':'sha1='+'0'*40})
            self.assertEqual(self.exchange(iter([raw]),invalid,True),401)
            invalid=dict(headers,**{'x-self-id':'10001'})
            self.assertEqual(self.exchange(iter([raw]),invalid,True),403)
            self.assertFalse(fixture.events());fixture.mock_gen.assert_not_called();fixture.mock_api.assert_not_called()
        finally:fixture.tearDown()

    def test_real_http_content_length_event_still_queues(self):
        fixture=QqMessagingTests();fixture.setUp()
        try:
            raw,headers=self.wire_event(fixture.config)
            self.assertEqual(self.exchange(raw,headers,False),200)
            self.assertEqual(len(fixture.events()),1)
            fixture.mock_gen.assert_not_called();fixture.mock_api.assert_not_called()
        finally:fixture.tearDown()

    def test_authenticated_chunked_heartbeat_does_not_queue_or_call_model(self):
        import hmac
        fixture=QqMessagingTests();fixture.setUp()
        try:
            raw=b'{"self_id":10000,"post_type":"meta_event","meta_event_type":"heartbeat"}'
            headers={'X-Self-ID':'10000','X-Signature':'sha1='+hmac.new(fixture.config['eventSecret'].encode(),raw,hashlib.sha1).hexdigest()}
            self.assertEqual(self.exchange(iter([raw[:15],raw[15:]]),headers,True),200)
            self.assertFalse(fixture.events());fixture.mock_gen.assert_not_called();fixture.mock_api.assert_not_called()
        finally:fixture.tearDown()


class QqMediaReliabilityTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def enable(self,**options):
        value=copy.deepcopy(self.f.value);value.update(options,expectedRevision=1)
        server.qq_rpc(dict(action='save',route=value))
    def sends(self):return [call for call in self.f.mock_api.call_args_list if call.args[0].startswith('send_')]
    def test_generation_failure_retries_once_then_sends_one_answer(self):
        self.f.mock_gen.side_effect=[ValueError('bad format'),('重试成功',[])]
        self.f.receive();server.qq_tick()
        self.assertEqual(self.f.events()[0]['state'],'retrying');self.assertFalse(self.sends())
        server.qq_tick();self.assertEqual(self.f.mock_gen.call_count,1)
        self.f.clock.return_value+=2;server.qq_tick();server.qq_tick()
        event=self.f.events()[0];self.assertEqual(event['state'],'sent');self.assertEqual(event['gen_attempts'],2)
        self.assertEqual(len(self.sends()),1);self.assertEqual(event['reply'],'重试成功')
    def test_generation_exhaustion_sends_one_service_notice_not_fake_history(self):
        self.f.mock_gen.side_effect=ValueError('unusable content')
        self.f.receive();server.qq_tick();self.f.clock.return_value+=2;server.qq_tick()
        self.f.clock.return_value+=8;server.qq_tick();server.qq_tick()
        event=self.f.events()[0];self.assertEqual(event['delivery_kind'],'fallback-generation')
        self.assertEqual(event['gen_attempts'],3);self.assertEqual(self.f.mock_gen.call_count,3)
        self.assertEqual(len(self.sends()),1);self.assertEqual(event['state'],'sent')
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM im_history').fetchone()[0],0)
            self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],3)
    def test_zero_retries_still_sends_a_failure_notice(self):
        self.enable(generationRetries=0);self.f.mock_gen.side_effect=ValueError()
        self.f.receive();server.qq_tick()
        self.assertEqual(self.f.mock_gen.call_count,1);self.assertEqual(len(self.sends()),1)
        self.assertEqual(self.f.events()[0]['delivery_kind'],'fallback-generation')
    def test_retry_does_not_bypass_daily_attempt_limit(self):
        self.enable(generationRetries=3,dailyLimit=2);self.f.mock_gen.side_effect=TimeoutError()
        self.f.receive();server.qq_tick();self.f.clock.return_value+=2;server.qq_tick()
        self.f.clock.return_value+=20;server.qq_tick()
        self.assertEqual(self.f.mock_gen.call_count,2);self.assertEqual(len(self.sends()),1)
    def test_authentication_failure_is_not_retried_and_does_not_leak_raw_error(self):
        from urllib.error import HTTPError
        self.f.mock_gen.side_effect=HTTPError('https://api.deepseek.com',401,'secret-key-not-for-chat',{},None)
        self.f.receive();server.qq_tick()
        self.assertEqual(self.f.mock_gen.call_count,1);self.assertEqual(len(self.sends()),1)
        self.assertNotIn('secret-key',self.f.events()[0]['reply'])
    def test_pause_stops_persisted_retry_without_another_inference(self):
        self.f.mock_gen.side_effect=TimeoutError();self.f.receive();server.qq_tick()
        server.qq_rpc(dict(action='pause',id='route',revision=1));self.f.clock.return_value+=20;server.qq_tick()
        self.assertEqual(self.f.events()[0]['state'],'cancelled');self.assertEqual(self.f.mock_gen.call_count,1);self.assertFalse(self.sends())
    def test_generation_restart_recovers_with_persisted_attempt_count(self):
        self.f.receive()
        with server.db() as c:c.execute("UPDATE im_events SET state='processing',gen_attempts=1")
        server.init();self.assertEqual(self.f.events()[0]['state'],'retrying')
        self.f.clock.return_value+=2;server.qq_tick()
        self.assertEqual(self.f.events()[0]['gen_attempts'],2);self.assertEqual(len(self.sends()),1)
    def test_uncertain_fallback_send_is_not_repeated(self):
        self.enable(generationRetries=0);self.f.mock_gen.side_effect=ValueError()
        self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else (_ for _ in ()).throw(TimeoutError())
        self.f.receive();server.qq_tick();server.init();self.f.clock.return_value+=20;server.qq_tick()
        self.assertEqual(self.f.events()[0]['state'],'unknown');self.assertEqual(len(self.sends()),1)
    def test_face_name_and_image_only_messages_are_not_silently_dropped(self):
        self.f.receive(segments=[dict(type='face',data=dict(id='14',raw=dict(faceText='微笑')))])
        server.qq_tick();self.assertIn('微笑',self.f.mock_gen.call_args.args[2])
        self.f.receive(mid=2,segments=[dict(type='image',data=dict(url='https://gchat.qpic.cn/test.png'))]);server.qq_tick()
        self.assertEqual(self.f.events()[-1]['delivery_kind'],'fallback-image-disabled')
    def test_enabled_media_is_queued_only_for_allowed_sender_and_urls_are_not_exposed(self):
        self.enable(mediaEnabled=True)
        image=[dict(type='image',data=dict(url='https://gchat.qpic.cn/test.png?private-ticket=1',summary='猫'))]
        self.f.receive(sender='30000',segments=image);self.assertFalse(self.f.events())
        self.f.receive(segments=image);server.qq_tick()
        self.assertEqual(len(self.f.mock_gen.call_args.args[4]),1)
        event=self.f.events()[0];self.assertEqual(event['media'],'[]');self.assertEqual(event['media_count'],1)
        records=server.qq_rpc(dict(action='records',id='route'))
        self.assertNotIn('private-ticket',json.dumps(records));self.assertEqual(event['delivery_kind'],'vision')
    def test_private_file_references_never_become_downloads(self):
        self.enable(mediaEnabled=True)
        with patch.object(server,'qq_fetch_image') as fetch:
            self.f.receive(segments=[dict(type='image',data=dict(file='/etc/kivotos/config.json'))]);server.qq_tick()
        fetch.assert_not_called();self.f.mock_gen.assert_not_called()
        self.assertEqual(self.f.events()[0]['delivery_kind'],'fallback-image-unavailable')
    def test_clear_history_redacts_pending_media_before_retry(self):
        self.enable(mediaEnabled=True);self.f.mock_gen.side_effect=TimeoutError()
        self.f.receive(segments=[dict(type='image',data=dict(url='https://gchat.qpic.cn/a.png'))]);server.qq_tick()
        server.qq_rpc(dict(action='clear-history',id='route',revision=2));self.f.clock.return_value+=20;server.qq_tick()
        event=self.f.events()[0];self.assertEqual(event['media'],'[]');self.assertEqual(event['media_count'],0);self.assertEqual(event['text'],'')
    def test_migration_keeps_old_messages_and_delivery_state(self):
        import sqlite3
        original=server.DB;old=os.path.join(self.f.tmp.name,'old.db')
        with sqlite3.connect(old) as c:
            c.execute("CREATE TABLE im_events(key TEXT PRIMARY KEY,route TEXT NOT NULL,revision INTEGER NOT NULL,sender TEXT NOT NULL,text TEXT NOT NULL,state TEXT NOT NULL,created REAL NOT NULL,reply TEXT NOT NULL DEFAULT '',error TEXT NOT NULL DEFAULT '',refs TEXT NOT NULL DEFAULT '[]',sent_id TEXT NOT NULL DEFAULT '')")
            c.execute("INSERT INTO im_events VALUES('old','route',1,'20000','保留用户消息','sent',1,'保留回复','','[]','123')")
        c.close()
        try:
            server.DB=old;server.init()
            with server.db() as c:
                row=dict(c.execute('SELECT * FROM im_events').fetchone())
                self.assertEqual(row['text'],'保留用户消息');self.assertEqual(row['reply'],'保留回复');self.assertEqual(row['state'],'sent')
                self.assertEqual(row['media'],'[]');self.assertEqual(row['gen_attempts'],0)
        finally:server.DB=original


class QqGenerationOutputTests(unittest.TestCase):
    def reply(self,text,**extra):return dict(choices=[dict(message=dict(content=text,**extra))])
    def test_plain_speech_parentheses_and_emoticons_are_valid(self):
        text='你好呀（笑）！函数 f(x) 和星号 * 都可以保留。'
        self.assertEqual(server.qq_parse_reply(self.reply(text)),text)
    def test_legacy_json_and_fenced_json_are_compatible(self):
        for text in ('{"message":"你好"}','```json\n{"message":"你好"}\n```'):
            self.assertEqual(server.qq_parse_reply(self.reply(text)),'你好')
    def test_empty_reasoning_only_tool_calls_and_invalid_objects_are_not_delivered(self):
        cases=[self.reply('',reasoning_content='private-thought'),self.reply(None),self.reply('{"message":'),
               self.reply('{"configuration":"not speech"}'),self.reply('hello',tool_calls=[dict(id='x')]),self.reply('<think>private</think>hello')]
        for value in cases:
            with self.assertRaises((ValueError,TypeError,KeyError)):server.qq_parse_reply(value)
    def test_long_reply_clips_without_broken_surrogates(self):
        text='😀'*1000;reply=server.qq_parse_reply(self.reply(text))
        self.assertEqual(len(reply),900);self.assertEqual(len(server._ku(reply)),1800)
    def test_image_generation_uses_flash_inline_bytes_and_disables_thinking(self):
        f=QqMessagingTests();f.setUp();f.gen.stop()
        try:
            response=json.dumps(self.reply('这是一张图片。')).encode()
            with patch.dict(os.environ,dict(DEEPSEEK_MODEL='deepseek-v4-pro',DEEPSEEK_API_KEY='fake')),patch.object(server,'qq_fetch_image',return_value=('image/gif',b'GIF89a-fake')) as fetch,patch.object(server,'post',return_value=response) as post:
                answer,_=server.qq_generate(f.value,[],'看看图片','20000',[dict(url='https://gchat.qpic.cn/a.gif')])
                payload=json.loads(post.call_args.args[1])
            self.assertEqual(payload['model'],'deepseek-flash');self.assertEqual(payload['thinking'],dict(type='disabled'))
            self.assertEqual(post.call_args.kwargs['timeout'],40)
            image=payload['messages'][-2]['content'][1]['image_url']['url']
            self.assertTrue(image.startswith('data:image/gif;base64,'));self.assertNotIn('qpic.cn',image)
            self.assertEqual(answer,'这是一张图片。');self.assertEqual(fetch.call_count,1)
        finally:f.tearDown()
    def test_failed_image_download_never_claims_vision_or_calls_model(self):
        f=QqMessagingTests();f.setUp();f.gen.stop()
        try:
            with patch.object(server,'qq_fetch_image',side_effect=ValueError('invalid image')),patch.object(server,'post') as post:
                with self.assertRaises(ValueError):server.qq_generate(f.value,[],'图片','20000',[dict(url='https://gchat.qpic.cn/a.png')])
                post.assert_not_called()
        finally:f.tearDown()


class QqMediaDownloadTests(unittest.TestCase):
    def test_only_known_https_qq_cdn_urls_are_allowed(self):
        self.assertEqual(server.qq_media_url('http://gchat.qpic.cn/a?x=1'),'https://gchat.qpic.cn/a?x=1')
        for url in ('file:///etc/passwd','data:image/png;base64,AA==','https://127.0.0.1/a','https://example.com/a',
                    'https://gchat.qpic.cn.evil.example/a','https://user:password@gchat.qpic.cn/a',
                    'https://gchat.qpic.cn:8090/a','https://gchat.qpic.cn/a\r\nX: 1'):
            with self.assertRaises(ValueError):server.qq_media_url(url)
    def test_private_or_mixed_dns_answers_are_rejected_before_connection(self):
        import socket
        for addresses in ([('127.0.0.1',443)],[('8.8.8.8',443),('10.0.0.1',443)]):
            records=[(socket.AF_INET,socket.SOCK_STREAM,6,'',a) for a in addresses]
            with patch('socket.getaddrinfo',return_value=records),patch('socket.create_connection') as connect:
                with self.assertRaises(ValueError):server.qq_fetch_image('https://gchat.qpic.cn/a.png')
                connect.assert_not_called()
    def fetch(self,data,headers=None,status=200,addresses=None,fail_first=False):
        import io,socket
        from unittest.mock import Mock
        response=Mock();response.status=status;response.getheader.side_effect=lambda name,default=None:(headers or {}).get(name,default)
        response.read=io.BytesIO(data).read
        context=Mock();sock=Mock();context.wrap_socket.return_value=sock
        requests=[]
        class FakeHttps:
            def __init__(self,host,timeout,context):self._context=context;self.sock=None;self.host=host
            def request(self,method,path,headers):self.connect();requests.append((method,path,headers))
            def getresponse(self):return response
            def close(self):pass
        addresses=addresses or [(socket.AF_INET,socket.SOCK_STREAM,6,'',('8.8.8.8',443))]
        with patch('socket.getaddrinfo',return_value=addresses),patch('socket.create_connection',return_value=sock,side_effect=[OSError(),sock] if fail_first else None) as connect,patch('ssl.create_default_context',return_value=context),patch('http.client.HTTPSConnection',FakeHttps):
            value=server.qq_fetch_image('https://gchat.qpic.cn/a.png?ticket=private')
        return value,requests,connect,context
    def test_download_pins_public_ip_and_verifies_tls_for_original_hostname(self):
        value,requests,connect,context=self.fetch(b'\x89PNG\r\n\x1a\n' + b'fake')
        self.assertEqual(value[0],'image/png');self.assertEqual(connect.call_args.args[0],('8.8.8.8',443))
        self.assertEqual(context.wrap_socket.call_args.kwargs['server_hostname'],'gchat.qpic.cn')
        self.assertNotIn('Authorization',requests[0][2]);self.assertEqual(requests[0][0],'GET')
    def test_size_content_and_redirect_limits_cannot_be_bypassed(self):
        for data,headers,status in [(b'',{'Content-Length':str(8*1024*1024+1)},200),
                                    (b'<html>not an image</html>',{},200),
                                    (b'',{'Location':'http://127.0.0.1/secret'},302),
                                    (b'',{'Location':'https://gchat.qpic.cn/loop'},302),
                                    (b'\x89PNG\r\n\x1a\n',{'Content-Encoding':'gzip'},200)]:
            with self.assertRaises(ValueError):self.fetch(data,headers,status)


class QqStickerSendingTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def enable(self,**options):
        value=copy.deepcopy(self.f.value);value.update(options,expectedRevision=1)
        server.qq_rpc(dict(action='save',route=value))
    def save(self,route='route',revision=1,label='开心挥手',mood='happy',data=b'\x89PNG\r\n\x1a\nsynthetic-image'):
        import base64
        return server.qq_rpc(dict(action='sticker-save',routeId=route,revision=revision,label=label,mood=mood,data=base64.b64encode(data).decode()))
    def sends(self):return [call for call in self.f.mock_api.call_args_list if call.args[0].startswith('send_')]
    def test_actual_qq_nt_domain_is_supported_without_suffix_bypass(self):
        url='https://multimedia.nt.qq.com.cn/download?appid=1407&rkey=private'
        self.assertEqual(server.qq_media_url(url),url)
        with self.assertRaises(ValueError):server.qq_media_url('https://multimedia.nt.qq.com.cn.evil.example/download')
        self.enable(mediaEnabled=True)
        self.f.receive(segments=[dict(type='image',data=dict(url=url))]);server.qq_tick()
        self.assertEqual(self.f.events()[0]['delivery_kind'],'vision')
        self.assertEqual(self.f.mock_gen.call_args.args[4][0]['url'],url)
    def test_market_face_can_rebuild_only_verified_cdn_path(self):
        self.enable(mediaEnabled=True)
        identity='a'*32
        self.f.receive(segments=[dict(type='mface',data=dict(emoji_id=identity,summary='开心'))])
        event=self.f.events()[0]
        self.assertEqual(json.loads(event['media'])[0]['url'],'https://gxh.vip.qq.com/club/item/parcel/item/aa/'+identity+'/raw300.gif')
    def test_no_url_or_invalid_reference_has_actionable_sanitized_diagnostic(self):
        self.enable(mediaEnabled=True)
        self.f.receive(segments=[dict(type='image',data=dict(url='https://evil.example/?token=do-not-print'))]);server.qq_tick()
        record=server.qq_rpc(dict(action='records',id='route'))['records'][0]
        self.assertIn('域名',record['media_diagnostic']);self.assertNotIn('do-not-print',json.dumps(record))
    def test_runtime_media_diagnostic_survives_fallback_without_signed_link(self):
        self.enable(mediaEnabled=True,generationRetries=0)
        error=server.QqMediaError('images-not-readable');error.diagnostic='图片链接已过期或被服务器拒绝'
        self.f.mock_gen.side_effect=error
        self.f.receive(segments=[dict(type='image',data=dict(url='https://multimedia.nt.qq.com.cn/a?rkey=secret'))]);server.qq_tick()
        record=server.qq_rpc(dict(action='records',id='route'))['records'][0]
        self.assertIn('过期',record['media_diagnostic']);self.assertEqual(record['delivery_kind'],'fallback-image-unavailable')
        self.assertNotIn('rkey',json.dumps(record))
    def test_upload_is_deduplicated_route_scoped_and_never_sends_a_message(self):
        first=self.save();again=self.save(label='更新标签')
        self.assertEqual(len(first['items']),1);self.assertEqual(len(again['items']),1)
        self.assertEqual(again['items'][0]['label'],'更新标签');self.assertNotIn('data',again['items'][0])
        server.qq_rpc(dict(action='save',route=self.f.route('group','40000','other')))
        self.assertFalse(server.qq_rpc(dict(action='sticker-list',routeId='other'))['items'])
        self.f.mock_api.assert_not_called();self.f.mock_gen.assert_not_called()
    def test_invalid_large_stale_and_unknown_route_uploads_are_rejected(self):
        for options in (dict(data=b'<html>'),dict(data=b'\x89PNG\r\n\x1a\n'+b'x'*(151*1024)),dict(revision=9),dict(route='missing'),dict(mood='arbitrary-url')):
            with self.assertRaises((AssertionError,ValueError)):self.save(**options)
        self.f.mock_api.assert_not_called()
    def test_native_face_and_text_are_sent_as_one_message(self):
        self.enable(faceSending=True)
        self.f.mock_gen.return_value=(server.QqReply('开心呀','happy'),[])
        self.f.receive();server.qq_tick()
        self.assertEqual(len(self.sends()),1)
        self.assertEqual(self.sends()[0].args[1]['message'],[dict(type='text',data=dict(text='开心呀')),dict(type='face',data=dict(id='13'))])
    def test_published_sticker_is_inline_and_keeps_original_recipient(self):
        self.enable(stickerSending=True);self.save(revision=2)
        self.f.mock_gen.return_value=(server.QqReply('真开心','happy'),[])
        self.f.receive();server.qq_tick()
        params=self.sends()[0].args[1]
        self.assertEqual(params['user_id'],20000);self.assertEqual(len(params['message']),2)
        self.assertTrue(params['message'][1]['data']['file'].startswith('base64://'))
        self.assertEqual(params['message'][1]['type'],'image')
        self.assertIn('开心挥手',self.f.events()[0]['expression'])
    def test_disabled_sending_ignores_model_expression_request(self):
        self.save();self.f.mock_gen.return_value=(server.QqReply('你好','happy'),[])
        self.f.receive();server.qq_tick()
        self.assertEqual(len(self.sends()[0].args[1]['message']),1)
    def test_cooldown_and_reply_interval_survive_process_restart(self):
        self.enable(faceSending=True,expressionEvery=3)
        self.f.mock_gen.return_value=(server.QqReply('你好','smile'),[])
        self.f.receive();server.qq_tick();server.init()
        for mid in (2,3,4):
            self.f.clock.return_value+=120;self.f.receive(mid=mid);server.qq_tick()
        self.assertEqual([len(call.args[1]['message']) for call in self.sends()],[2,1,1,2])
    def test_explicit_library_removal_prevents_later_selection(self):
        self.enable(stickerSending=True);result=self.save(revision=2)
        server.qq_rpc(dict(action='sticker-remove',routeId='route',revision=2,stickerId=result['items'][0]['id']))
        self.f.mock_gen.return_value=(server.QqReply('你好','happy'),[]);self.f.receive();server.qq_tick()
        self.assertEqual(len(self.sends()[0].args[1]['message']),1)
    def test_delete_library_requires_explicit_flag_and_clear_history_keeps_library(self):
        self.save();server.qq_rpc(dict(action='clear-history',id='route',revision=1))
        self.assertEqual(len(server.qq_rpc(dict(action='sticker-list',routeId='route'))['items']),1)
        server.qq_rpc(dict(action='delete',id='route',revision=2,deleteStickerLibrary=True))
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_stickers').fetchone()[0],0)
    def test_marker_is_not_visible_and_unknown_code_cannot_become_a_component(self):
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='你好 [[qq:happy]]'))]))
        self.assertEqual(reply,'你好');self.assertEqual(reply.mood,'happy')
        unknown=server.qq_parse_reply(dict(choices=[dict(message=dict(content='你好 [[qq:download-everything]]'))]))
        self.assertEqual(unknown,'你好');self.assertEqual(unknown.mood,'')
    def test_literal_bracketed_text_does_not_force_json_failure(self):
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='[doge] 好呀'))]))
        self.assertEqual(reply,'[doge] 好呀')
    def test_download_tries_another_public_ip_and_prefers_ipv4(self):
        import socket
        helper=QqMediaDownloadTests()
        addresses=[(socket.AF_INET6,socket.SOCK_STREAM,6,'',('2001:4860:4860::8888',443,0,0)),
                   (socket.AF_INET,socket.SOCK_STREAM,6,'',('8.8.8.8',443)),
                   (socket.AF_INET,socket.SOCK_STREAM,6,'',('1.1.1.1',443))]
        _,_,connect,context=helper.fetch(b'GIF89a-fake',addresses=addresses,fail_first=True)
        self.assertEqual([call.args[0] for call in connect.call_args_list],[('8.8.8.8',443),('1.1.1.1',443)])
        self.assertEqual(context.wrap_socket.call_args.kwargs['server_hostname'],'gchat.qpic.cn')


class QqAutomaticCollectionTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
        value=copy.deepcopy(self.f.value);value.update(expectedRevision=1,mediaEnabled=True,stickerCollect=True,stickerSending=True)
        server.qq_rpc(dict(action='save',route=value))
    def tearDown(self):self.f.tearDown()
    def answer(self,mood='happy',sticker=True,data=b'GIF89a-original-animation'):
        answer=server.QqReply('收到表情啦','happy');answer.seen_mood=mood
        answer.collections=[dict(data=data,sticker=sticker,summary='[动画表情]')]
        return answer
    def event(self,mid=1):
        self.f.receive(mid=mid,segments=[dict(type='image',data=dict(url='https://multimedia.nt.qq.com.cn/a.gif',sub_type=1,summary='[动画表情]'))])
    def test_collection_preserves_gif_and_uses_it_only_in_later_replies(self):
        answer=self.answer();self.f.mock_gen.return_value=(answer,[]);self.event();server.qq_tick()
        sends=[call for call in self.f.mock_api.call_args_list if call.args[0]=='send_private_msg']
        self.assertEqual(len(sends[0].args[1]['message']),1)
        library=server.qq_rpc(dict(action='sticker-list',routeId='route'));self.assertEqual(len(library['items']),1)
        item=library['items'][0];self.assertEqual(item['mime'],'image/gif');self.assertEqual(item['enabled'],1)
        self.assertIn('已自动收藏',self.f.events()[0]['collection_notice'])
        self.f.mock_gen.return_value=(server.QqReply('开心呀','happy'),[])
        self.f.clock.return_value+=120;self.f.receive(mid=2);server.qq_tick()
        sent=[call for call in self.f.mock_api.call_args_list if call.args[0]=='send_private_msg'][-1].args[1]['message']
        import base64
        self.assertEqual(base64.b64decode(sent[1]['data']['file'].removeprefix('base64://')),answer.collections[0]['data'])
    def test_unknown_classification_waits_for_manual_tag_before_sending(self):
        self.f.mock_gen.return_value=(self.answer(mood=''),[]);self.event();server.qq_tick()
        item=server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'][0]
        self.assertEqual(item['enabled'],0);self.assertEqual(item['mood'],'unclassified')
        tagged=server.qq_rpc(dict(action='sticker-tag',routeId='route',revision=2,stickerId=item['id'],mood='happy'))
        self.assertEqual(tagged['items'][0]['enabled'],1)
    def test_duplicate_auto_collection_does_not_replace_user_classification(self):
        self.f.mock_gen.return_value=(self.answer(),[]);self.event();server.qq_tick()
        item=server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'][0]
        server.qq_rpc(dict(action='sticker-tag',routeId='route',revision=2,stickerId=item['id'],mood='comfort'))
        self.f.clock.return_value+=120;self.event(mid=2);server.qq_tick()
        items=server.qq_rpc(dict(action='sticker-list',routeId='route'))['items']
        self.assertEqual(len(items),1);self.assertEqual(items[0]['mood'],'comfort')
    def test_collection_is_route_scoped_and_preview_is_authenticated_rpc_only(self):
        self.f.mock_gen.return_value=(self.answer(),[]);self.event();server.qq_tick()
        item=server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'][0]
        before=self.f.mock_api.call_count
        preview=server.qq_rpc(dict(action='sticker-preview',routeId='route',stickerId=item['id']))
        self.assertEqual(self.f.mock_api.call_count,before);self.assertEqual(preview['mime'],'image/gif')
        server.qq_rpc(dict(action='save',route=self.f.route('group','40000','other')))
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='sticker-preview',routeId='other',stickerId=item['id']))
    def test_ordinary_photos_and_disabled_collection_never_enter_library(self):
        self.f.mock_gen.return_value=(self.answer(sticker=False),[]);self.event();server.qq_tick()
        self.assertFalse(server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'])
        value=copy.deepcopy(self.f.value);value.update(expectedRevision=2,mediaEnabled=True,stickerCollect=False,stickerSending=True)
        server.qq_rpc(dict(action='save',route=value));self.f.mock_gen.return_value=(self.answer(),[])
        self.f.clock.return_value+=120;self.event(mid=2);server.qq_tick()
        self.assertFalse(server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'])
    def test_oversized_auto_collect_is_skipped_without_breaking_reply(self):
        self.f.mock_gen.return_value=(self.answer(data=b'GIF89a'+b'x'*(1024*1024)),[]);self.event();server.qq_tick()
        self.assertEqual(self.f.events()[0]['state'],'sent');self.assertIn('上限',self.f.events()[0]['collection_notice'])
        self.assertFalse(server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'])
    def test_seen_marker_is_removed_from_chat_but_kept_as_classification(self):
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='抱抱你 [[qq:comfort]] [[seen:sad]]'))]))
        self.assertEqual(reply,'抱抱你');self.assertEqual(reply.mood,'comfort');self.assertEqual(reply.seen_mood,'sad')
    def test_actual_generation_collects_only_explicit_sticker_media(self):
        self.f.gen.stop()
        value=copy.deepcopy(self.f.value);value.update(mediaEnabled=True,stickerCollect=True)
        response=json.dumps(dict(choices=[dict(message=dict(content='好可爱 [[seen:happy]]'))])).encode()
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'qq_fetch_image',return_value=('image/gif',b'GIF89a-original')),patch.object(server,'post',return_value=response):
            for sticker in (False,True):
                reply,_=server.qq_generate(value,[],'图片','20000',[dict(url='https://gchat.qpic.cn/a.gif',sticker=sticker)])
                self.assertEqual(len(reply.collections),1 if sticker else 0)
                self.assertEqual(reply.seen_mood,'happy')


class QqProactiveTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
        self.f.clock.return_value=server.dt.datetime(2026,10,26,10,tzinfo=server.TZ).timestamp()
        self.value=copy.deepcopy(self.f.value)
        self.f.mock_gen.side_effect=lambda *args:('新的主动话题'+str(self.f.mock_gen.call_count),[])
    def tearDown(self):self.f.tearDown()
    def enable(self,**options):
        settings=dict(enabled=True,min=1,max=1,start=0,end=23,limit=10,maxUnanswered=2,focus='聊聊游戏',groupConsent=False);settings.update(options)
        self.value['proactive']=settings
        self.value['expectedRevision']=server.qq_state()['routes'][0]['revision']
        server.qq_rpc(dict(action='save',route=self.value))
    def due(self):self.f.clock.return_value+=60;server.qq_schedule_proactive()
    def sends(self):return [x for x in self.f.mock_api.call_args_list if x.args[0].startswith('send_')]
    def state(self):return server.qq_state()['routes'][0]['proactiveStatus']
    def test_disabled_by_default_and_status_is_read_only(self):
        before=self.state();server.qq_schedule_proactive();after=self.state()
        self.assertFalse(before['enabled']);self.assertEqual(before,after)
        self.f.mock_gen.assert_not_called();self.f.mock_api.assert_not_called();self.assertFalse(self.f.events())
    def test_enabled_route_schedules_once_and_sends_to_existing_peer(self):
        self.enable();self.assertEqual(self.state()['nextAt'],self.f.clock.return_value+60)
        self.due();server.qq_schedule_proactive();self.assertEqual(len(self.f.events()),1)
        server.qq_tick();self.assertEqual(len(self.sends()),1)
        self.assertEqual(self.sends()[0].args[1]['user_id'],20000)
        self.assertTrue(self.f.mock_gen.call_args.args[0]['_proactive'])
        self.assertEqual(self.f.events()[0]['job_type'],'proactive');self.assertEqual(self.state()['unanswered'],1)
    def test_max_unanswered_includes_the_last_allowed_delivery(self):
        self.enable(maxUnanswered=1);self.due();server.qq_tick()
        self.f.clock.return_value+=3600;server.qq_schedule_proactive();server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertIn('未回复上限',self.state()['reason'])
    def test_new_real_message_cancels_pending_proactive_and_resets_counter(self):
        self.enable();self.due();self.f.receive(mid=3)
        self.assertEqual(self.f.events()[0]['state'],'cancelled')
        self.assertEqual(self.state()['unanswered'],0)
        server.qq_tick();self.assertEqual(self.f.events()[-1]['job_type'],'incoming')
        self.assertEqual(len(self.sends()),1)
    def test_new_user_message_during_generation_prevents_proactive_send(self):
        self.enable();self.due()
        def generate(*args):self.f.receive(mid=4);return ('已过时的主动消息',[])
        self.f.mock_gen.side_effect=generate;server.qq_tick()
        self.assertEqual(self.f.events()[0]['state'],'cancelled');self.assertFalse(self.sends())
    def test_quiet_window_is_checked_before_scheduling_and_after_generation(self):
        self.enable(start=11,end=12);self.due();self.assertFalse(self.f.events())
        self.f.clock.return_value=server.dt.datetime(2026,10,26,11,59,tzinfo=server.TZ).timestamp()
        server.qq_schedule_proactive()
        def generate(*args):self.f.clock.return_value+=120;return ('不应打扰',[])
        self.f.mock_gen.side_effect=generate;server.qq_tick();self.assertFalse(self.sends())
        self.assertEqual(self.f.events()[0]['state'],'cancelled');self.assertIn('免打扰',self.state()['reason'])
    def test_overnight_allowed_window_is_supported(self):
        self.f.clock.return_value=server.dt.datetime(2026,10,26,23,tzinfo=server.TZ).timestamp()
        self.enable(start=22,end=6);self.due();server.qq_tick();self.assertEqual(len(self.sends()),1)
    def test_proactive_daily_limit_is_independent_but_also_counts_total(self):
        self.enable(limit=1,maxUnanswered=10);self.due();server.qq_tick()
        self.f.clock.return_value+=3600;server.qq_schedule_proactive()
        self.assertIn('今日QQ主动',self.state()['reason']);self.assertEqual(len(self.sends()),1)
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],1)
    def test_mobile_proactive_tables_are_not_changed_by_qq_contact(self):
        self.enable();self.due();server.qq_tick()
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM messages').fetchone()[0],0)
            self.assertEqual(c.execute('SELECT count(*) FROM roles').fetchone()[0],0)
    def test_group_contact_requires_explicit_consent(self):
        group=self.f.route('group','40000','group')
        group['proactive']=dict(enabled=True)
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='save',route=group))
        group['proactive']=dict(enabled=True,groupConsent=True,min=1,max=1,start=0,end=23)
        server.qq_rpc(dict(action='save',route=group));self.f.clock.return_value+=60
        server.qq_schedule_proactive();server.qq_tick()
        self.assertEqual(self.sends()[0].args[0],'send_group_msg');self.assertEqual(self.sends()[0].args[1]['group_id'],40000)
    def test_unmentioned_allowed_group_activity_stops_pending_contact_without_reply(self):
        group=self.f.route('group','40000','group');group['proactive']=dict(enabled=True,groupConsent=True,min=1,max=1,start=0,end=23)
        server.qq_rpc(dict(action='save',route=group));self.f.clock.return_value+=60;server.qq_schedule_proactive()
        self.f.receive('group','40000',mid=10);server.qq_tick()
        self.assertFalse(self.sends());self.assertEqual(self.f.events()[0]['state'],'cancelled')
    def test_pause_disables_queued_contact(self):
        self.enable();self.due();server.qq_rpc(dict(action='pause',id='route',revision=2));server.qq_tick()
        self.assertFalse(self.sends());self.assertEqual(self.f.events()[0]['state'],'cancelled')
    def test_unknown_send_is_counted_and_not_repeated_after_restart(self):
        self.enable(maxUnanswered=1)
        self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else (_ for _ in ()).throw(TimeoutError())
        self.due();server.qq_tick();server.init();self.f.clock.return_value+=3600;server.qq_schedule_proactive();server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.f.events()[0]['state'],'unknown');self.assertEqual(self.state()['unanswered'],1)
    def test_repeated_proactive_content_is_skipped(self):
        self.enable(maxUnanswered=10);self.f.mock_gen.side_effect=None;self.f.mock_gen.return_value=('相同的主动联系内容',[])
        self.due();server.qq_tick();self.f.clock.return_value+=120;server.qq_schedule_proactive();server.qq_tick()
        self.assertEqual(self.f.events()[-1]['state'],'retrying');self.f.clock.return_value+=3;server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.f.events()[-1]['state'],'cancelled')
    def test_generation_failure_does_not_proactively_send_error_notices(self):
        self.value['generationRetries']=0;self.enable();self.f.mock_gen.side_effect=ValueError()
        self.due();server.qq_tick();self.assertFalse(self.sends());self.assertEqual(self.f.events()[0]['state'],'failed')
    def test_qq_history_does_not_fabricate_scheduler_user_messages(self):
        self.enable();self.due();server.qq_tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT user_text FROM im_history').fetchone()[0],'')
        self.f.receive(mid=20);server.qq_tick()
        history=self.f.mock_gen.call_args.args[1]
        self.assertEqual([r['role'] for r in history],['assistant'])
    def test_republishing_unchanged_settings_preserves_due_time(self):
        self.enable();before=self.state()['nextAt'];self.f.clock.return_value+=15
        self.value['expectedRevision']=2;server.qq_rpc(dict(action='save',route=self.value))
        self.assertEqual(self.state()['nextAt'],before)
    def test_actual_proactive_request_labels_controller_and_uses_no_fake_user_quote(self):
        self.enable();self.f.gen.stop()
        route=copy.deepcopy(self.value);route['_proactive']=True
        response=json.dumps(dict(choices=[dict(message=dict(content='想和你聊聊游戏。'))])).encode()
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'post',return_value=response) as post:
            server.qq_generate(route,[],'不应当作用户原话','10000')
            payload=json.loads(post.call_args.args[1]);wire=json.dumps(payload,ensure_ascii=False)
        self.assertNotIn('QQ用户10000',wire);self.assertNotIn('不应当作用户原话',wire);self.assertIn('不是QQ用户发言',wire)
    def test_legacy_role_republish_does_not_silently_disable_proactive(self):
        self.enable();legacy=copy.deepcopy(self.f.value);legacy['expectedRevision']=2
        server.qq_rpc(dict(action='save',route=legacy))
        self.assertTrue(self.state()['enabled']);self.assertEqual(self.state()['nextAt'],self.f.clock.return_value+60)
    def test_resume_binding_restarts_interval_instead_of_immediate_old_contact(self):
        self.enable();server.qq_rpc(dict(action='pause',id='route',revision=2));self.f.clock.return_value+=3600
        self.value['expectedRevision']=3;server.qq_rpc(dict(action='save',route=self.value))
        self.assertEqual(self.state()['nextAt'],self.f.clock.return_value+60)
    def test_rollback_retains_compatibility_with_old_expression_state_writer(self):
        with server.db() as c:
            c.execute("INSERT OR REPLACE INTO im_expression_state VALUES('legacy',1,1,10)")
            self.assertEqual(c.execute("SELECT replies FROM im_expression_state WHERE route='legacy'").fetchone()[0],1)
    def test_pending_proactive_is_cancelled_before_old_code_rollback(self):
        self.enable();self.due()
        import importlib.util
        spec=importlib.util.spec_from_file_location('qq_rollback_update',Path(__file__).with_name('update-proactive.py'))
        updater=importlib.util.module_from_spec(spec);spec.loader.exec_module(updater)
        updater.cancel_qq_proactive_before_rollback(server.DB)
        self.assertEqual(self.f.events()[0]['state'],'cancelled');self.f.mock_api.assert_not_called()
    def test_daily_proactive_limit_resets_on_next_china_date(self):
        self.enable(limit=1,maxUnanswered=10);self.due();server.qq_tick()
        self.f.clock.return_value+=24*3600;server.qq_schedule_proactive();server.qq_tick()
        self.assertEqual(len(self.sends()),2);self.assertEqual(self.state()['attemptsToday'],1)


class QqExplicitStickerTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp();self.value=copy.deepcopy(self.f.value)
        self.value.update(stickerSending=True,expressionEvery=10,expectedRevision=1);server.qq_rpc(dict(action='save',route=self.value))
    def tearDown(self):self.f.tearDown()
    def add(self,mood='happy',enabled=True):
        import base64
        return server.qq_rpc(dict(action='sticker-save',routeId='route',revision=2,label='测试表情',mood=mood,data=base64.b64encode(b'GIF89a-original').decode(),enabled=enabled))['items'][0]['id']
    def receive(self,text,mid=1):self.f.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))]);server.qq_tick()
    def sends(self):return [x for x in self.f.mock_api.call_args_list if x.args[0]=='send_private_msg']
    def test_explicit_request_uses_library_without_model_or_mood_marker(self):
        self.add();self.receive('给我发一张表情包')
        self.f.mock_gen.assert_not_called();self.assertEqual(len(self.sends()[0].args[1]['message']),2)
        self.assertEqual(self.f.events()[0]['delivery_kind'],'sticker-request')
    def test_explicit_request_is_not_blocked_by_automatic_cooldown(self):
        self.add();self.receive('发一张表情包');self.receive('你也发一张',mid=2)
        self.assertEqual([len(x.args[1]['message']) for x in self.sends()],[2,2]);self.f.mock_gen.assert_not_called()
    def test_unclassified_qq_sticker_can_be_sent_only_when_explicitly_requested(self):
        identity=self.add()
        with server.db() as c:c.execute("UPDATE im_stickers SET mood='unclassified',enabled=0 WHERE id=?",(identity,))
        self.receive('发一张表情包');self.assertEqual(len(self.sends()[0].args[1]['message']),2)
    def test_missing_material_explains_reason_instead_of_claiming_an_image_was_sent(self):
        self.receive('发一张表情包')
        self.assertEqual(self.f.events()[0]['delivery_kind'],'fallback-sticker-empty')
        self.assertIn('没有发图',self.f.events()[0]['reply']);self.assertEqual(len(self.sends()[0].args[1]['message']),1)
    def test_disabled_setting_is_not_silently_overridden_by_request(self):
        self.add();self.value.update(expectedRevision=2,stickerSending=False);server.qq_rpc(dict(action='save',route=self.value))
        self.receive('发一张表情包');self.assertEqual(self.f.events()[0]['delivery_kind'],'fallback-sticker-disabled')
    def test_negation_and_image_metadata_do_not_trigger_requested_send(self):
        self.add();self.f.mock_gen.return_value=(server.QqReply('好的','happy'),[])
        self.receive('不要发表情包');self.assertEqual(len(self.sends()[0].args[1]['message']),1)
        self.assertEqual(server.qq_sticker_intent('你发的表情包好可爱',True),0)
        self.assertEqual(server.qq_sticker_intent('我发个表情包',True),0)
    def test_requesting_a_specific_mood_does_not_send_mismatched_image(self):
        self.add(mood='happy');self.receive('发一张难过的表情包')
        self.assertEqual(self.f.events()[0]['delivery_kind'],'fallback-sticker-empty')
    def test_unknown_direct_send_remains_at_most_once(self):
        self.add();self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else (_ for _ in ()).throw(TimeoutError())
        self.receive('发一张表情包');server.qq_tick();server.init();server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.f.events()[0]['state'],'unknown')
    def test_missing_automatic_marker_is_visible_in_processing_record(self):
        self.add();self.receive('你好')
        self.assertIn('未选择自动表情',self.f.events()[0]['expression_notice'])
        self.assertEqual(len(self.sends()[0].args[1]['message']),1)
    def test_short_request_after_recent_image_explains_empty_library(self):
        self.f.receive(segments=[dict(type='image',data=dict(url='https://gchat.qpic.cn/recent.png'))]);server.qq_tick()
        self.receive('发一张',mid=2)
        self.assertEqual(self.f.events()[-1]['sticker_intent'],1)
        self.assertEqual(self.f.events()[-1]['delivery_kind'],'fallback-sticker-empty')


class QqVisualCollectionTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp();self.f.gen.stop()
    def tearDown(self):self.f.tearDown()
    def generate(self,enabled,marker=True,batch=False):
        route=copy.deepcopy(self.f.value);route.update(mediaEnabled=True,stickerCollect=True,stickerVisualCollect=enabled)
        content='看到了这张图。 [[seen:happy]]'+(' [[meme:yes]]' if marker else '')
        response=json.dumps(dict(choices=[dict(message=dict(content=content))])).encode()
        media=[dict(url='https://gchat.qpic.cn/image.png',sticker=False)]*(2 if batch else 1)
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'qq_fetch_image',return_value=('image/png',b'\x89PNG\r\n\x1a\nsynthetic')),patch.object(server,'post',return_value=response):
            return server.qq_generate(route,[],'看看图片','20000',media)[0]
    def test_visual_meme_is_available_only_after_separate_opt_in(self):
        self.assertFalse(self.generate(False).collections)
        answer=self.generate(True);self.assertEqual(len(answer.collections),1);self.assertNotIn('[[meme',str(answer))
    def test_non_meme_photo_is_not_collected_even_when_visual_mode_is_enabled(self):
        answer=self.generate(True,marker=False)
        self.assertFalse(answer.collections);self.assertIn('未收藏',answer.collection_reason)
    def test_multi_image_ambiguity_does_not_auto_collect_ordinary_images(self):
        self.assertFalse(self.generate(True,batch=True).collections)
    def test_server_rejects_visual_collection_without_base_collection(self):
        value=copy.deepcopy(self.f.value);value.update(mediaEnabled=True,stickerCollect=False,stickerVisualCollect=True)
        with self.assertRaises(AssertionError):server.qq_validate_route(value)


class QqContextIntelligenceTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
        self.f.clock.return_value=server.dt.datetime(2026,10,26,10,tzinfo=server.TZ).timestamp()
    def tearDown(self):self.f.tearDown()
    def route(self,**options):
        value=copy.deepcopy(self.f.value);value.update(options)
        value['expectedRevision']=server.qq_state()['routes'][0]['revision']
        server.qq_rpc(dict(action='save',route=value));return self.stored_route()
    def stored_route(self):
        with server.db() as c:return json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])
    def save(self,label='普通开心图',data=b'one',mood='happy',route='route'):
        import base64
        revision=next(r['revision'] for r in server.qq_state()['routes'] if r['id']==route)
        result=server.qq_rpc(dict(action='sticker-save',routeId=route,revision=revision,label=label,mood=mood,data=base64.b64encode(b'\x89PNG\r\n\x1a\n'+data).decode()))
        return next(i['id'] for i in result['items'] if i['label']==label)
    def describe(self,identity,caption,revision=None):
        return server.qq_rpc(dict(action='sticker-describe',routeId='route',revision=revision or server.qq_state()['routes'][0]['revision'],stickerId=identity,caption=caption))
    def generation(self,route=None,text='聊聊蓝色小人',answer='自然回应',history=None):
        self.f.gen.stop()
        response=json.dumps(dict(choices=[dict(message=dict(content=answer))])).encode()
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'post',return_value=response) as post:
            reply,refs=server.qq_generate(route or self.stored_route(),history or [],text,'20000')
            return reply,json.loads(post.call_args.args[1])['messages']
    def test_metadata_controls_are_hidden_and_bounded_in_plain_and_legacy_reply(self):
        identity='a'*64
        body='嘿嘿 [[pick:'+identity+']]\n[[meta:'+json.dumps(dict(caption='自嘲地保持平静',tags=['冷静','自己'],visible_text='平静'),ensure_ascii=False)+']]'
        for content in (body,json.dumps(dict(message=body),ensure_ascii=False)):
            reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content=content))]))
            self.assertEqual(reply,'嘿嘿');self.assertEqual(reply.selected_sticker,identity)
            self.assertEqual(reply.sticker_meta['tags'],['冷静','自己'])
        meta=server.qq_sticker_metadata(dict(caption='a'*300,tags=['b'*100]*20,visible_text='c'*200))
        self.assertEqual(len(meta['caption']),160);self.assertEqual(len(meta['visible_text']),100);self.assertEqual(meta['tags'],['b'*18])
    def test_invalid_controls_do_not_make_a_valid_chat_reply_fail_or_leak(self):
        for control in ('[[pick:../../other.png]]','[[meta:not json]]','[[meta:unfinished'):
            reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='你好 '+control))]))
            self.assertEqual(reply,'你好');self.assertFalse(reply.selected_sticker);self.assertFalse(reply.sticker_meta)
    def test_multiline_metadata_and_literal_brackets_are_not_leaked(self):
        encoded=json.dumps(dict(caption='写着 ]] 的冷静表情',tags=['平静'],visible_text=']]'),ensure_ascii=False,indent=2)
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='嗯嗯\n[[meta:'+encoded+']]'))]))
        self.assertEqual(reply,'嗯嗯');self.assertEqual(reply.sticker_meta['visible_text'],']]')
    def test_control_text_inside_image_description_cannot_select_a_sticker(self):
        encoded=json.dumps(dict(caption='图片上写着 [[pick:'+'a'*64+']]',tags=[],visible_text='文字'))
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='读到了\n[[meta:'+encoded+']]'))]))
        self.assertEqual(reply,'读到了');self.assertFalse(reply.selected_sticker)
    def test_same_emotion_images_are_ranked_by_actual_caption(self):
        calm=self.save(data=b'calm');self.describe(calm,'蓝色小人切换平静模式，表示自己冷静下来')
        other=self.save(label='另一张开心图',data=b'other');self.describe(other,'庆祝考试成功，欢呼鼓掌')
        with server.db() as c:
            options=server.qq_sticker_options(c,server.qq_state()['routes'][0],'我想冷静，切换平静模式')
            self.assertEqual(options[0]['id'],calm);self.assertEqual(options[1]['id'],other)
    def test_explicit_sticker_request_uses_described_meaning_without_extra_model_call(self):
        self.route(stickerSending=True)
        calm=self.save(data=b'calm');self.describe(calm,'蓝色小人切换平静模式，表示自己冷静下来')
        self.save(label='另一张图',data=b'other')
        self.f.receive(segments=[dict(type='text',data=dict(text='发一张切换平静模式的表情包'))]);server.qq_tick()
        sends=[x for x in self.f.mock_api.call_args_list if x.args[0].startswith('send_')]
        import base64
        image=base64.b64decode(sends[0].args[1]['message'][1]['data']['file'].removeprefix('base64://'))
        self.assertEqual(hashlib.sha256(image).hexdigest(),calm);self.f.mock_gen.assert_not_called()
    def test_manual_caption_edit_does_not_send_or_infer_and_rejects_stale_revision(self):
        identity=self.save();result=self.describe(identity,'适合安慰朋友，不是嘲笑')
        self.assertEqual(result['items'][0]['caption'],'适合安慰朋友，不是嘲笑')
        self.f.mock_api.assert_not_called();self.f.mock_gen.assert_not_called()
        with self.assertRaises(AssertionError):self.describe(identity,'x',revision=9)
        with self.assertRaises(AssertionError):self.describe(identity,'x'*161)
    def test_candidate_prompt_excludes_other_routes_disabled_items_and_original_bytes(self):
        self.route(stickerSending=True);own=self.save()
        server.qq_rpc(dict(action='save',route=self.f.route('group','40000','other')))
        foreign=self.save(label='不可见的其他群图',data=b'foreign',route='other')
        with server.db() as c:c.execute('UPDATE im_stickers SET enabled=0 WHERE route=?',('other',))
        reply,messages=self.generation(answer='好呀 [[pick:'+own+']]')
        prompt=json.dumps(messages,ensure_ascii=False)
        self.assertIn(own,prompt);self.assertNotIn(foreign,prompt);self.assertNotIn('base64://',prompt)
        self.assertEqual(reply.selected_sticker,own);self.assertEqual(reply.selection_ids,{own})
    def test_fabricated_candidate_is_removed_and_cannot_fetch_another_binding(self):
        self.route(stickerSending=True);own=self.save()
        reply,_=self.generation(answer='好呀 [[pick:'+'b'*64+']]')
        self.assertEqual(reply,'好呀');self.assertFalse(reply.selected_sticker)
        with server.db() as c:
            parts,expression,_=server.qq_expression_segments(c,server.qq_state()['routes'][0],reply)
        self.assertEqual(len(parts),1);self.assertFalse(expression)
    def test_model_can_choose_a_specific_image_without_emotion_code(self):
        self.route(stickerSending=True);identity=self.save()
        reply,_=self.generation(answer='好呀 [[pick:'+identity+']]')
        with server.db() as c:
            parts,expression,_=server.qq_expression_segments(c,server.qq_state()['routes'][0],reply)
        self.assertEqual(parts[1]['type'],'image');self.assertIn('普通开心图',expression);self.assertFalse(reply.mood)
    def test_selected_image_must_still_be_enabled_at_delivery(self):
        self.route(stickerSending=True);identity=self.save()
        reply,_=self.generation(answer='好呀 [[pick:'+identity+']]')
        with server.db() as c:
            c.execute('UPDATE im_stickers SET enabled=0 WHERE id=?',(identity,))
            parts,expression,_=server.qq_expression_segments(c,server.qq_state()['routes'][0],reply)
        self.assertEqual(len(parts),1);self.assertFalse(expression)
    def test_selected_image_still_obeys_automatic_cooldown_and_negative_intent(self):
        self.route(stickerSending=True);identity=self.save()
        reply,_=self.generation(answer='好呀 [[pick:'+identity+']]')
        with server.db() as c:
            first=server.qq_expression_segments(c,server.qq_state()['routes'][0],reply)
            second=server.qq_expression_segments(c,server.qq_state()['routes'][0],reply)
            negative=server.qq_expression_segments(c,server.qq_state()['routes'][0],reply,intent=-1)
        self.assertEqual(len(first[0]),2);self.assertEqual(len(second[0]),1);self.assertEqual(len(negative[0]),1)
    def test_collected_image_keeps_semantics_and_manual_edit_survives_receiving_again(self):
        route=self.route(mediaEnabled=True,stickerCollect=True)
        reply=server.QqReply('收到');reply.seen_mood='happy';reply.sticker_meta=dict(caption='自己先冷静一下',tags=['冷静'],visible_text='平静')
        reply.collections=[dict(data=b'GIF89asynthetic-original',sticker=True)]
        with server.db() as c:server.qq_collect_sticker(c,route,reply)
        result=server.qq_rpc(dict(action='sticker-list',routeId='route'));item=result['items'][0]
        self.assertEqual(item['caption'],'自己先冷静一下');self.assertEqual(item['mime'],'image/gif')
        self.describe(item['id'],'手动纠正用途')
        with server.db() as c:server.qq_collect_sticker(c,route,reply)
        self.assertEqual(server.qq_rpc(dict(action='sticker-list',routeId='route'))['items'][0]['caption'],'手动纠正用途')
    def test_new_image_caption_is_extracted_in_same_single_vision_call(self):
        route=self.route(mediaEnabled=True,stickerCollect=True);self.f.gen.stop()
        response=json.dumps(dict(choices=[dict(message=dict(content='是平静的小人\n[[seen:happy]]\n[[meta:{"caption":"自己冷静下来","tags":["平静"],"visible_text":"平静模式"}]]'))])).encode()
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'qq_fetch_image',return_value=('image/png',b'\x89PNG\r\n\x1a\nsynthetic')),patch.object(server,'post',return_value=response) as post:
            reply,_=server.qq_generate(route,[],'图片','20000',[dict(url='https://gchat.qpic.cn/a.png',sticker=True)])
        post.assert_called_once();self.assertEqual(reply.sticker_meta['caption'],'自己冷静下来')
        self.assertEqual(reply,'是平静的小人');self.assertEqual(len(reply.collections),1)
    def test_multiple_received_images_do_not_assign_one_caption_to_an_unknown_item(self):
        reply,_=self.generation(answer='好呀\n[[meta:{"caption":"不对应本条图片"}]]')
        self.assertFalse(reply.sticker_meta)
    def test_legacy_sticker_writer_remains_compatible_with_additive_metadata_table(self):
        server.init()
        with server.db() as c:c.execute('INSERT INTO im_stickers VALUES(?,?,?,?,?,?,?,?)',('route','f'*64,'旧素材','happy','image/png',b'old',1,1))
        self.assertEqual(len(server.qq_rpc(dict(action='sticker-list',routeId='route'))['items']),1)
    def test_removing_image_also_removes_its_semantic_reference(self):
        identity=self.save();self.describe(identity,'删除后不能召回')
        server.qq_rpc(dict(action='sticker-remove',routeId='route',revision=1,stickerId=identity))
        with server.db() as c:self.assertFalse(c.execute('SELECT 1 FROM im_sticker_semantics').fetchone())
    def insert_history(self,key,user,reply,created):
        with server.db() as c:c.execute('INSERT INTO im_history VALUES(?,?,?,?,?,?)',(key,'route','20000',user,reply,created))
    def test_recall_finds_older_same_binding_chat_beyond_recent_ten(self):
        self.insert_history('old','我养的猫叫小雪','记住这个名字了',1)
        for i in range(12):self.insert_history(str(i),'今天天气不错','嗯',10+i)
        with server.db() as c:
            c.execute('INSERT INTO im_history VALUES(?,?,?,?,?,?)',('foreign','other','30000','小雪的秘密','不可见',0))
            reference=server.qq_older_chat_reference(c,self.f.value,'我的猫小雪叫什么')
        self.assertIn('我养的猫叫小雪',reference);self.assertIn('非新消息',reference);self.assertNotIn('不可见',reference)
        self.assertLess(len(reference),2100)
    def test_empty_query_does_not_dump_old_history_and_clear_removes_recall(self):
        for i in range(12):self.insert_history(str(i),'猫咪小雪','嗯',i)
        with server.db() as c:self.assertFalse(server.qq_older_chat_reference(c,self.f.value,''))
        server.qq_rpc(dict(action='clear-history',id='route',revision=1))
        with server.db() as c:self.assertFalse(server.qq_older_chat_reference(c,self.f.value,'猫咪小雪'))
    def test_only_confirmed_delivered_expression_enters_context(self):
        self.route(stickerSending=True);identity=self.save()
        self.f.mock_gen.return_value=(server.QqReply('哈哈','happy'),[])
        self.f.receive();server.qq_tick()
        with server.db() as c:
            context=server.qq_runtime_context(c,self.f.value)
            self.assertIn('普通开心图',context)
            c.execute("UPDATE im_events SET state='unknown'")
            self.assertNotIn('普通开心图',server.qq_runtime_context(c,self.f.value))
    def test_context_supplies_real_time_and_unanswered_without_fake_user_messages(self):
        route=self.route(proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=5,maxUnanswered=2,focus='游戏'))
        with server.db() as c:c.execute("UPDATE im_qq_outreach SET unanswered=1,last_incoming=?",(self.f.clock.return_value-7200,))
        reply,messages=self.generation(route=dict(route,_proactive=True),text='不要假装这是用户刚说的')
        system=messages[0]['content']
        self.assertIn('2026-10-26 10:00',system);self.assertIn('"unanswered":1',system);self.assertIn('"minutesSinceUserMessage":120',system)
        self.assertNotIn('不要假装这是用户刚说的',json.dumps(messages,ensure_ascii=False))
    def test_sleep_pause_prevents_proactive_generation_and_next_message_resumes(self):
        self.route(proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=5,maxUnanswered=2,focus=''))
        self.f.receive(segments=[dict(type='text',data=dict(text='我先睡了'))]);server.qq_tick()
        self.f.mock_gen.reset_mock();self.f.mock_api.reset_mock();self.f.clock.return_value+=120
        server.qq_schedule_proactive();server.qq_tick()
        self.f.mock_gen.assert_not_called();self.f.mock_api.assert_not_called()
        self.assertIn('休息',server.qq_state()['routes'][0]['proactiveStatus']['reason'])
        self.f.receive(mid=2,segments=[dict(type='text',data=dict(text='我回来了'))])
        with server.db() as c:self.assertFalse(c.execute('SELECT 1 FROM im_qq_contact_pause').fetchone())
    def test_sleep_quote_and_unauthorized_sender_do_not_pause_or_clear_real_pause(self):
        self.f.receive(segments=[dict(type='text',data=dict(text='她对我说晚安'))])
        with server.db() as c:self.assertFalse(c.execute('SELECT 1 FROM im_qq_contact_pause').fetchone())
        self.f.receive(mid=2,segments=[dict(type='text',data=dict(text='晚安'))])
        self.f.receive(mid=3,sender='30000',segments=[dict(type='text',data=dict(text='回来了'))])
        with server.db() as c:self.assertTrue(c.execute('SELECT 1 FROM im_qq_contact_pause').fetchone())
    def test_busy_pause_expires_and_duplicate_event_does_not_extend_it(self):
        self.f.receive(segments=[dict(type='text',data=dict(text='先去忙了'))])
        with server.db() as c:until=c.execute('SELECT until FROM im_qq_contact_pause').fetchone()[0]
        self.f.clock.return_value+=30;self.f.receive(segments=[dict(type='text',data=dict(text='先去忙了'))])
        with server.db() as c:self.assertEqual(c.execute('SELECT until FROM im_qq_contact_pause').fetchone()[0],until)
        self.assertEqual(until,self.f.clock.return_value-30+3600)
    def test_group_goodnight_does_not_put_everyone_on_a_private_sleep_pause(self):
        server.qq_rpc(dict(action='save',route=self.f.route('group','40000','group')))
        self.f.receive(kind='group',peer='40000',segments=[dict(type='at',data=dict(qq='10000')),dict(type='text',data=dict(text='晚安'))])
        with server.db() as c:self.assertFalse(c.execute('SELECT 1 FROM im_qq_contact_pause').fetchone())


class QqContinuousTurnTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
        self.f.clock.return_value=server.dt.datetime(2026,10,26,10,tzinfo=server.TZ).timestamp()
    def tearDown(self):self.f.tearDown()
    def configure(self,merge=4,judge=True,multi=True,max_parts=3,gap=1,route='route',**extra):
        with server.db() as c:
            row=c.execute('SELECT * FROM im_routes WHERE id=?',(route,)).fetchone();value=json.loads(row['body'])
        value.pop('selfId',None)
        value.update(extra,expectedRevision=row['revision'],turns=dict(mergeSeconds=merge,judgeEnabled=judge,multiSend=multi,maxParts=max_parts,gapSeconds=gap))
        server.qq_rpc(dict(action='save',route=value));return value
    def receive(self,text,mid=1,**extra):return self.f.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))],**extra)
    def advance(self,seconds):self.f.clock.return_value+=seconds
    def sends(self):return [x for x in self.f.mock_api.call_args_list if x.args[0].startswith('send_')]
    def roots(self):return [r for r in self.f.events() if r['state']!='merged']
    def rows(self,table):
        with server.db() as c:return [dict(r) for r in c.execute('SELECT * FROM '+table)]
    def parts_reply(self,*parts):return server.qq_parse_reply(dict(choices=[dict(message=dict(content='\n[[next]]\n'.join(parts)))]))
    def wait_reply(self):return server.qq_parse_reply(dict(choices=[dict(message=dict(content='[[turn:wait]]'))]))
    def test_resettable_quiet_window_combines_all_messages_into_one_generation(self):
        self.configure();self.receive('第一条');server.qq_tick();self.advance(3)
        self.receive('第二条',mid=2);server.qq_tick();self.advance(3);server.qq_tick()
        self.f.mock_gen.assert_not_called();self.advance(1);server.qq_tick()
        self.assertEqual(self.f.mock_gen.call_count,1);self.assertEqual(len(self.sends()),1)
        text=self.f.mock_gen.call_args.args[2];self.assertIn('第一条',text);self.assertIn('第二条',text)
        self.assertEqual([e['state'] for e in self.f.events()],['sent','merged'])
        records=server.qq_rpc(dict(action='records',id='route'))['records'];self.assertEqual(max(r['batchCount'] for r in records),2)
    def test_duplicate_qq_event_does_not_reset_the_deadline(self):
        self.configure();self.receive('第一条');due=self.rows('im_qq_batches')[0]['due']
        self.advance(3);self.receive('第一条');self.assertEqual(self.rows('im_qq_batches')[0]['due'],due)
        self.assertEqual(len(self.f.events()),1)
    def test_group_messages_from_different_allowed_users_are_never_combined(self):
        value=self.f.route('group','40000','group');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value))
        self.configure(route='group')
        for index,sender in enumerate(('20000','30000')):
            self.f.receive(kind='group',peer='40000',sender=sender,mid=index+1,segments=[dict(type='at',data=dict(qq='10000')),dict(type='text',data=dict(text='各自的问题'+sender))])
        self.advance(4);server.qq_tick();server.qq_tick()
        self.assertEqual(self.f.mock_gen.call_count,2)
        self.assertEqual({call.args[3] for call in self.f.mock_gen.call_args_list},{'20000','30000'})
        self.assertTrue(all('各自的问题20000' not in call.args[2] or '各自的问题30000' not in call.args[2] for call in self.f.mock_gen.call_args_list))
    def test_media_and_later_text_are_combined_with_existing_three_image_limit(self):
        self.configure(mediaEnabled=True)
        for i in range(4):self.f.receive(mid=i+1,segments=[dict(type='image',data=dict(url='https://gchat.qpic.cn/'+str(i)+'.png'))])
        self.receive('把这些图放一起看看',mid=5);self.advance(4);server.qq_tick()
        args=self.f.mock_gen.call_args.args;self.assertEqual(len(args[4]),3);self.assertIn('把这些图放一起看看',args[2])
    def test_collection_survives_restart_without_duplicate_submission(self):
        self.configure();self.receive('一');self.advance(2);server.init();server.qq_tick();self.f.mock_gen.assert_not_called()
        self.advance(2);server.qq_tick();server.init();server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.f.mock_gen.call_count,1)
    def test_ai_may_wait_twice_then_gets_a_forced_reply_turn_even_with_no_error_retries(self):
        self.configure(generationRetries=0);self.f.mock_gen.side_effect=[(self.wait_reply(),[]),(self.wait_reply(),[]),('现在完整回复',[])]
        self.receive('我还有个问题');self.advance(4);server.qq_tick();self.assertFalse(self.sends())
        self.advance(15);server.qq_tick();self.assertFalse(self.sends())
        self.advance(15);server.qq_tick()
        self.assertEqual([call.args[0]['_turn_wait_allowed'] for call in self.f.mock_gen.call_args_list],[True,True,False])
        self.assertEqual(self.roots()[0]['state'],'sent');self.assertEqual(self.rows('im_daily')[0]['attempts'],3)
    def test_new_input_after_ai_wait_restarts_collection_and_is_not_lost(self):
        self.configure();self.f.mock_gen.side_effect=[(self.wait_reply(),[]),('已理解完整问题',[])]
        self.receive('还有');self.advance(4);server.qq_tick();self.advance(1)
        self.receive('我想问怎么用',mid=2);self.advance(3);server.qq_tick();self.assertEqual(self.f.mock_gen.call_count,1)
        self.advance(1);server.qq_tick();self.assertIn('我想问怎么用',self.f.mock_gen.call_args.args[2]);self.assertEqual(len(self.sends()),1)
    def test_new_message_during_generation_discards_old_answer_and_rebuilds_batch(self):
        self.configure();self.receive('前半句');self.advance(4)
        def generate(*args):self.receive('补充的后半句',mid=2);return '过时回答',[]
        self.f.mock_gen.side_effect=generate;server.qq_tick();self.assertFalse(self.sends());self.assertEqual(self.roots()[0]['state'],'queued')
        self.f.mock_gen.side_effect=None;self.f.mock_gen.return_value=('完整回答',[])
        self.advance(4);server.qq_tick();self.assertIn('补充的后半句',self.f.mock_gen.call_args.args[2]);self.assertEqual(len(self.sends()),1)
    def test_new_input_during_a_failed_generation_is_recollected_not_sent_as_error(self):
        self.configure();self.receive('前半句');self.advance(4)
        def generate(*args):self.receive('新的信息',mid=2);raise ValueError('invalid output')
        self.f.mock_gen.side_effect=generate;server.qq_tick()
        self.assertEqual(self.roots()[0]['state'],'queued');self.assertFalse(self.sends())
    def test_total_collection_window_is_bounded_even_if_the_user_keeps_typing(self):
        self.configure();self.receive('最早一句');self.advance(89);self.receive('快到时限的补充',mid=2)
        self.assertEqual(self.rows('im_qq_batches')[0]['due'],self.rows('im_qq_batches')[0]['created']+90)
        self.advance(1);server.qq_tick();self.assertFalse(self.f.mock_gen.call_args.args[0]['_turn_wait_allowed'])
    def test_twenty_message_cap_starts_a_new_batch_without_deleting_messages(self):
        self.configure()
        for i in range(21):self.receive('消息'+str(i),mid=i+1)
        self.assertEqual(len(self.f.events()),21);self.assertEqual(len(self.rows('im_qq_batches')),2)
    def test_long_inputs_are_split_into_batches_instead_of_silently_dropped(self):
        server.qq_capacity_rpc(dict(action='capacity-save',revision=0,values=dict(server.qq_capacity(),mergeChars=12000)))
        self.configure()
        for i in range(4):self.receive(str(i)+'字'*2980,mid=i+1)
        self.assertEqual(len(self.rows('im_qq_batches')),2);self.advance(4);server.qq_tick();server.qq_tick()
        all_text=''.join(call.args[2] for call in self.f.mock_gen.call_args_list)
        for i in range(4):self.assertIn(str(i)+'字'*2980,all_text)
    def test_split_reply_generates_once_and_respects_inter_message_gap(self):
        self.configure(merge=0,judge=False,gap=2);self.f.mock_gen.return_value=(self.parts_reply('第一句','第二句','第三句'),[])
        self.receive('你好');server.qq_tick();self.assertEqual(len(self.sends()),1)
        server.qq_tick();self.assertEqual(len(self.sends()),1)
        self.advance(2);server.qq_tick();self.assertEqual(len(self.sends()),2)
        self.advance(2);server.qq_tick();self.assertEqual(len(self.sends()),3);self.f.mock_gen.assert_called_once()
        self.assertEqual(self.roots()[0]['state'],'sent');self.assertEqual(self.rows('im_history')[0]['reply'],'第一句\n\n第二句\n\n第三句')
    def test_extra_model_segments_are_joined_into_last_permitted_message(self):
        self.configure(merge=0,judge=False,max_parts=2);self.f.mock_gen.return_value=(self.parts_reply('一','二','三','四'),[])
        self.receive('你好');server.qq_tick();self.advance(1);server.qq_tick()
        self.assertEqual(len(self.sends()),2);self.assertEqual(self.sends()[-1].args[1]['message'][0]['data']['text'],'二\n\n三\n\n四')
    def test_disabling_multi_send_keeps_marked_parts_in_one_readable_message(self):
        self.configure(merge=0,judge=False,multi=False);self.f.mock_gen.return_value=(self.parts_reply('一','二'),[])
        self.receive('你好');server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.sends()[0].args[1]['message'][0]['data']['text'],'一\n\n二')
        self.assertFalse(self.rows('im_qq_delivery_parts'))
    def test_pending_unsent_parts_resume_after_restart_without_resending_confirmed_part(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('一','二','三'),[])
        self.receive('你好');server.qq_tick();server.init();self.advance(1);server.qq_tick();server.init();self.advance(1);server.qq_tick()
        self.assertEqual([s.args[1]['message'][0]['data']['text'] for s in self.sends()],['一','二','三'])
        self.f.mock_gen.assert_called_once()
    def test_timeout_in_middle_never_replays_it_or_sends_later_parts(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('第一条','第二条','第三条'),[])
        self.receive('你好');server.qq_tick()
        self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else (_ for _ in ()).throw(TimeoutError())
        self.advance(1);server.qq_tick();server.init();self.advance(20);server.qq_tick()
        self.assertEqual(len(self.sends()),2);self.assertEqual(self.roots()[0]['state'],'unknown')
        self.assertEqual([p['state'] for p in self.rows('im_qq_delivery_parts')],['sent','unknown','cancelled'])
        self.assertEqual(self.rows('im_history')[0]['reply'],'第一条')
    def test_restart_during_send_preserves_only_known_sent_history(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('已确认','未确认','没发'),[])
        self.receive('你好');server.qq_tick()
        with server.db() as c:c.execute("UPDATE im_qq_delivery_parts SET state='sending' WHERE part=1")
        server.init();self.advance(20);server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.roots()[0]['state'],'unknown');self.assertEqual(self.rows('im_history')[0]['reply'],'已确认')
    def test_new_user_message_stops_remaining_parts_and_remembers_only_sent_text(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('已经发出','还没发出'),[])
        self.receive('你好');server.qq_tick();self.receive('先回答新的问题',mid=2)
        self.assertEqual(self.f.events()[0]['state'],'partial');self.assertEqual(self.rows('im_history')[0]['reply'],'已经发出')
        self.assertEqual(self.rows('im_qq_delivery_parts')[1]['state'],'cancelled')
    def test_new_input_during_the_first_send_cancels_only_unsent_later_messages(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('正在发送','后面不发'),[])
        def api(action,*args):
            if action=='get_login_info':return dict(user_id=10000)
            self.receive('新的话',mid=2);return dict(message_id=123)
        self.f.mock_api.side_effect=api;self.receive('你好');server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.f.events()[0]['state'],'partial')
        self.assertEqual(self.rows('im_history')[0]['reply'],'正在发送')
    def add_sticker(self,index):
        import base64
        with server.db() as c:revision=c.execute("SELECT revision FROM im_routes WHERE id='route'").fetchone()[0]
        return server.qq_rpc(dict(action='sticker-save',routeId='route',revision=revision,label='素材'+str(index),mood='happy',data=base64.b64encode(b'GIF89a-image-'+str(index).encode()).decode()))
    def test_explicit_request_can_send_three_distinct_stickers_in_order_without_inference(self):
        self.configure(merge=0,judge=False,stickerSending=True)
        for i in range(3):self.add_sticker(i)
        self.receive('再发三张表情包');server.qq_tick();self.advance(1);server.qq_tick();self.advance(1);server.qq_tick()
        self.assertEqual(len(self.sends()),3);self.f.mock_gen.assert_not_called()
        files=[next(p['data']['file'] for p in send.args[1]['message'] if p['type']=='image') for send in self.sends()]
        self.assertEqual(len(set(files)),3);self.assertTrue(all(s.args[1]['user_id']==20000 for s in self.sends()))
        self.assertTrue(all('base64://' not in part['body'] for part in self.rows('im_qq_delivery_parts')))
    def test_followup_requests_use_actual_recent_sticker_context(self):
        self.configure(merge=0,judge=False,stickerSending=True)
        for i in range(3):self.add_sticker(i)
        self.receive('发一张表情包');server.qq_tick();self.receive('还有其他的吗',mid=2);server.qq_tick()
        self.receive('再发几张',mid=3);server.qq_tick();self.advance(1);server.qq_tick();self.advance(1);server.qq_tick()
        self.f.mock_gen.assert_not_called();self.assertEqual(len(self.sends()),5)
        self.assertEqual(server.qq_sticker_intent('还有其他的吗',True,False),0)
    def test_requested_count_is_bounded_and_small_library_is_explained(self):
        self.configure(merge=0,judge=False,stickerSending=True);self.add_sticker(0)
        self.receive('发十张表情包');server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertIn('只有1张',self.roots()[0]['expression_notice'])
        self.assertEqual(server.qq_sticker_quantity('发两张表情包'),2)
    def test_clear_history_cancels_pending_parts_and_never_repopulates_private_text(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('原文','不能再发'),[])
        self.receive('私人输入');server.qq_tick();server.qq_rpc(dict(action='clear-history',id='route',revision=2))
        self.advance(5);server.qq_tick();server.init();self.assertEqual(len(self.sends()),1);self.assertFalse(self.rows('im_history'))
        self.assertTrue(all(e['plain_text']=='' and e['text']=='' and e['reply']=='' for e in self.f.events()))
        self.assertTrue(all(p['body']=='[]' for p in self.rows('im_qq_delivery_parts')))
    def test_changing_login_between_parts_prevents_further_sends(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('第一条','后续'),[])
        self.receive('你好');server.qq_tick();self.f.mock_api.side_effect=lambda *args:dict(user_id=99999)
        self.advance(1);server.qq_tick();self.assertEqual(len(self.sends()),1);self.assertEqual(self.roots()[0]['state'],'partial')
    def test_daily_quota_includes_ai_wait_decisions_and_bounds_additional_model_calls(self):
        self.configure(dailyLimit=1);self.f.mock_gen.return_value=(self.wait_reply(),[])
        self.receive('还有');self.advance(4);server.qq_tick();self.advance(15);server.qq_tick()
        self.f.mock_gen.assert_called_once();self.assertEqual(self.roots()[0]['delivery_kind'],'fallback-quota')
    def test_old_client_save_preserves_new_turn_settings(self):
        self.configure();with_turns=self.rows('im_routes')[0];old=json.loads(with_turns['body']);old.pop('turns');old.pop('selfId');old['expectedRevision']=with_turns['revision']
        server.qq_rpc(dict(action='save',route=old));current=json.loads(self.rows('im_routes')[0]['body'])
        self.assertEqual(current['turns']['mergeSeconds'],4);self.assertTrue(current['turns']['multiSend'])
    def test_invalid_and_unbounded_turn_options_are_rejected(self):
        for options in (dict(mergeSeconds=31),dict(mergeSeconds=0,judgeEnabled=True),dict(maxParts=9),dict(gapSeconds=0),dict(randomExtra=5)):
            value=copy.deepcopy(self.f.value);value['turns']=options
            with self.assertRaises(AssertionError):server.qq_validate_route(value)
    def test_real_generation_parser_waits_then_sends_split_reply_in_two_calls_only(self):
        self.configure();self.f.gen.stop();self.receive('等我补充完')
        responses=[json.dumps(dict(choices=[dict(message=dict(content=text))])).encode() for text in ('[[turn:wait]]','接住前半句\n[[next]]\n再回答后半句')]
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'post',side_effect=responses) as post:
            self.advance(4);server.qq_tick();self.assertFalse(self.sends())
            self.advance(15);server.qq_tick();self.advance(1);server.qq_tick()
            self.assertEqual(post.call_count,2)
        self.assertEqual([s.args[1]['message'][0]['data']['text'] for s in self.sends()],['接住前半句','再回答后半句'])
    def test_unauthorized_ai_wait_is_rejected_instead_of_hanging_normal_chat(self):
        self.f.gen.stop()
        response=json.dumps(dict(choices=[dict(message=dict(content='[[turn:wait]]'))])).encode()
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'post',return_value=response):
            with self.assertRaises(ValueError):server.qq_generate(self.f.value,[],'一个完整问题','20000')
    def test_gap_is_measured_after_previous_send_confirmation_not_plan_start(self):
        self.configure(merge=0,judge=False,gap=2);self.f.mock_gen.return_value=(self.parts_reply('第一条','第二条'),[])
        count=[0]
        def api(action,*args):
            if action=='get_login_info':return dict(user_id=10000)
            count[0]+=1
            if count[0]==1:self.advance(5)
            return dict(message_id=123+count[0])
        self.f.mock_api.side_effect=api;self.receive('你好');server.qq_tick();server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.advance(2);server.qq_tick();self.assertEqual(len(self.sends()),2)
    def test_group_other_user_does_not_interrupt_an_existing_reply(self):
        value=self.f.route('group','40000','group');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value))
        self.configure(route='group',merge=0,judge=False)
        self.f.mock_gen.return_value=(self.parts_reply('第一条','第二条'),[])
        for mid,sender in ((1,'20000'),(2,'30000')):
            self.f.receive(kind='group',peer='40000',sender=sender,mid=mid,segments=[dict(type='at',data=dict(qq='10000')),dict(type='text',data=dict(text='你好'))])
            if mid==1:server.qq_tick()
        self.assertEqual(self.rows('im_qq_delivery_turns')[0]['interrupted'],0)
        self.advance(1);server.qq_tick();self.assertEqual(len(self.sends()),2)
    def test_user_reply_interrupts_proactive_parts_and_keeps_delivered_context(self):
        self.configure(merge=0,judge=False,proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=5,maxUnanswered=2,focus='游戏'))
        self.f.mock_gen.return_value=(self.parts_reply('想起上次的游戏','另一个话题'),[])
        self.advance(60);server.qq_schedule_proactive();server.qq_tick();self.receive('那个游戏很好玩')
        proactive=[r for r in self.f.events() if r['job_type']=='proactive'][0]
        self.assertEqual(proactive['state'],'partial');self.assertEqual(self.rows('im_history')[0]['reply'],'想起上次的游戏')
        self.assertEqual(self.rows('im_history')[0]['user_text'],'')
    def test_removing_an_image_before_its_pending_part_stops_without_replaying_text(self):
        self.configure(merge=0,judge=False,stickerSending=True)
        identity=self.add_sticker(0)['items'][0]['id'];reply=self.parts_reply('先说一句','再配个表情');reply.mood='happy';self.f.mock_gen.return_value=(reply,[])
        self.receive('你好');server.qq_tick();server.qq_rpc(dict(action='sticker-remove',routeId='route',revision=2,stickerId=identity))
        self.advance(1);server.qq_tick();self.assertEqual(len(self.sends()),1);self.assertEqual(self.roots()[0]['state'],'partial')
        self.assertEqual(self.rows('im_history')[0]['reply'],'先说一句')
    def test_clear_unknown_partial_history_stays_empty_after_restarts(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('私有的第一句','未确认'),[])
        self.receive('私有的输入');server.qq_tick()
        self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else (_ for _ in ()).throw(TimeoutError())
        self.advance(1);server.qq_tick();server.qq_rpc(dict(action='clear-history',id='route',revision=2))
        server.init();server.init();self.assertFalse(self.rows('im_history'))
        self.assertTrue(all(p['body']=='[]' for p in self.rows('im_qq_delivery_parts')))
    def test_roll_back_never_replays_new_batch_or_pending_delivery_with_old_worker(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('已发','不重发'),[])
        self.receive('你好');server.qq_tick()
        spec=importlib.util.spec_from_file_location('turn_update_check',Path(server.__file__).with_name('update-proactive.py'));module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
        module.cancel_qq_proactive_before_rollback(server.DB);self.advance(30);server.qq_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.roots()[0]['state'],'unknown')
    def test_model_send_plan_never_leaks_control_markers_to_qq(self):
        self.configure(merge=0,judge=False,faceSending=True)
        answer=server.qq_parse_reply(dict(choices=[dict(message=dict(content='第一条\n[[next]]\n第二条 [[qq:happy]]'))]));self.f.mock_gen.return_value=(answer,[])
        self.receive('你好');server.qq_tick();self.advance(1);server.qq_tick()
        body=json.dumps([s.args[1] for s in self.sends()],ensure_ascii=False)
        self.assertNotIn('[[next]]',body);self.assertNotIn('[[qq:',body)
        self.assertEqual(self.sends()[1].args[1]['message'][-1]['type'],'face')
    def test_confirmed_first_part_is_available_to_next_generation_before_turn_finishes(self):
        self.configure(merge=0,judge=False);self.f.mock_gen.return_value=(self.parts_reply('已经发送的事实','尚未发送的断言'),[])
        self.receive('你好');server.qq_tick()
        history=self.rows('im_history');self.assertEqual(len(history),1)
        self.assertEqual(history[0]['reply'],'已经发送的事实');self.assertNotIn('尚未发送',history[0]['reply'])


class QqLongTermMemoryTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def route(self,id='route'):
        with server.db() as c:return json.loads(c.execute('SELECT body FROM im_routes WHERE id=?',(id,)).fetchone()[0])
    def enable(self,auto=False,id='route',**options):
        with server.db() as c:r=c.execute('SELECT * FROM im_routes WHERE id=?',(id,)).fetchone()
        value=json.loads(r['body']);value.pop('selfId');value.update(options,memory=dict(enabled=True,autoUse=auto),expectedRevision=r['revision'])
        server.qq_rpc(dict(action='save',route=value));return self.route(id)
    def items(self,id='route'):return server.qq_rpc(dict(action='memory-list',routeId=id))['items']
    def epoch(self,id='route'):
        with server.db() as c:return server.qq_memory_epoch(c,id)
    def api(self,action,item=None,id='route',**values):
        with server.db() as c:revision=c.execute('SELECT revision FROM im_routes WHERE id=?',(id,)).fetchone()[0]
        p=dict(action=action,routeId=id,revision=revision,**values)
        if item:p.update(memoryId=item['id'],memoryRevision=item['revision'])
        return server.qq_rpc(p)
    def manual(self,text='我家的猫叫小雪',topic='宠物名字',sender='20000',id='route'):
        return self.api('memory-save',id=id,memoryId='',memoryRevision=0,sender=sender,topic=topic,text=text,category='profile')['items'][-1]
    def proposal(self,text='用户家的猫叫小雪',quote='我家的猫叫小雪',topic='宠物名字',category='profile'):
        return dict(topic=topic,text=text,quote=quote,category=category)
    def process(self,text='我家的猫叫小雪',proposal=None,mid=1,reply_text='小雪真好听'):
        reply=server.QqReply(reply_text);reply.memories=[proposal or self.proposal()];reply.memory_epoch=self.epoch()
        self.f.mock_gen.return_value=(reply,[]);self.f.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))]);server.qq_tick();return self.items()
    def reference(self,query='我的猫叫什么',sender='20000',id='route'):
        with server.db() as c:return server.qq_memory_reference(c,self.route(id),sender,query)
    def test_disabled_by_default_and_unrequested_model_fields_cannot_create_memory(self):
        self.assertFalse(server.qq_state()['routes'][0]['memory']['enabled']);self.process()
        self.assertFalse(self.items());self.assertFalse(self.reference())
    def test_grounded_candidates_are_not_used_until_manually_approved(self):
        self.enable();item=self.process()[0]
        self.assertEqual(item['status'],'candidate');self.assertEqual(item['source_quote'],'我家的猫叫小雪');self.assertFalse(self.reference())
        calls=len(self.f.mock_api.call_args_list);self.api('memory-approve',item)
        self.assertIn('小雪',self.reference());self.assertEqual(len(self.f.mock_api.call_args_list),calls)
    def test_auto_use_keeps_exact_user_quote_instead_of_generated_factual_rewrite(self):
        self.enable(auto=True);item=self.process(proposal=self.proposal(text='用户的存款是百万级'))[0]
        self.assertEqual(item['status'],'active');self.assertEqual(item['body'],'我家的猫叫小雪');self.assertNotIn('存款',self.reference())
    def test_assistant_only_or_fabricated_quote_is_rejected_without_breaking_reply(self):
        self.enable();self.process(text='你好',proposal=self.proposal())
        self.assertFalse(self.items());self.assertEqual(self.f.events()[0]['state'],'sent');self.assertEqual(self.f.events()[0]['reply'],'小雪真好听')
    def test_received_image_labels_are_not_user_text_evidence(self):
        self.enable();reply=server.QqReply('图收到了');reply.memories=[self.proposal()];reply.memory_epoch=self.epoch();self.f.mock_gen.return_value=(reply,[])
        self.f.receive(segments=[dict(type='image',data=dict(url='https://gchat.qpic.cn/a.png',summary='我家的猫叫小雪'))]);server.qq_tick()
        self.assertFalse(self.items())
    def test_hypothesis_questions_and_sensitive_profile_data_stay_candidates(self):
        self.enable(auto=True)
        cases=[('假如我喜欢咖啡，你会怎么想','我喜欢咖啡'),('我喜欢咖啡吗？','我喜欢咖啡'),('我确诊过某种疾病','我确诊过某种疾病')]
        for index,(text,quote) in enumerate(cases):
            self.process(text,self.proposal(text=quote,quote=quote,topic='主题'+str(index)),mid=index+1)
        self.assertTrue(all(i['status']=='candidate' for i in self.items()))
    def test_explicit_experiences_still_need_review_in_automatic_mode(self):
        self.enable(auto=True);item=self.process('昨天我去看了电影',self.proposal('用户昨天看了电影','昨天我去看了电影','看电影','event'))[0]
        self.assertEqual(item['status'],'candidate')
    def test_repeated_facts_are_not_duplicated(self):
        self.enable();self.process();self.process(mid=2)
        self.assertEqual(len(self.items()),1)
        self.assertNotEqual(server.qq_memory_hash('我喜欢咖啡'),server.qq_memory_hash('我不喜欢咖啡'))
    def test_new_quote_uses_the_correct_message_in_a_collected_batch(self):
        self.enable(turns=dict(mergeSeconds=4,judgeEnabled=False,multiSend=False,maxParts=3,gapSeconds=1))
        self.f.receive(mid=1,segments=[dict(type='text',data=dict(text='说个小事'))]);self.process(mid=2)
        self.assertFalse(self.items());self.f.clock.return_value+=4;server.qq_tick()
        item=self.items()[0]
        with server.db() as c:row=c.execute('SELECT source_event,source_turn FROM im_qq_memories WHERE id=?',(item['id'],)).fetchone()
        self.assertEqual(row['source_event'],self.f.events()[1]['key']);self.assertEqual(row['source_turn'],self.f.events()[0]['key'])
    def test_explicit_remember_saves_without_model_and_ignores_generation_quota(self):
        self.enable(dailyLimit=1)
        with server.db() as c:c.execute('INSERT INTO im_daily VALUES(?,?,1)',('route',server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()))
        self.f.receive(segments=[dict(type='text',data=dict(text='记住：我喜欢咖啡'))]);server.qq_tick()
        self.f.mock_gen.assert_not_called();item=self.items()[0];self.assertEqual(item['status'],'active');self.assertEqual(item['origin'],'explicit')
        self.assertEqual(self.f.events()[0]['delivery_kind'],'memory-command');self.assertIn('已记住',self.f.events()[0]['reply'])
    def test_explicit_remember_does_not_accidentally_trigger_a_sticker_request(self):
        self.enable(stickerSending=False);self.f.receive(segments=[dict(type='text',data=dict(text='记住：我喜欢你发表情包'))]);server.qq_tick()
        self.assertEqual(len(self.items()),1);self.assertEqual(self.f.events()[0]['delivery_kind'],'memory-command')
        send=[x for x in self.f.mock_api.call_args_list if x.args[0].startswith('send_')][0]
        self.assertEqual(len(send.args[1]['message']),1);self.f.mock_gen.assert_not_called()
    def test_explicit_command_requires_the_option_and_does_not_store_authentication_data(self):
        self.f.receive(segments=[dict(type='text',data=dict(text='记住：我喜欢咖啡'))]);server.qq_tick();self.assertFalse(self.items())
        self.enable();self.f.receive(mid=2,segments=[dict(type='text',data=dict(text='记住：密码12345678'))]);server.qq_tick()
        self.assertFalse(self.items());self.f.mock_gen.assert_not_called()
    def test_conflict_is_quarantined_until_approval_then_replaces_old_memory(self):
        self.enable();old=self.manual('我喜欢喝咖啡','饮品偏好')
        self.process('我现在不喜欢咖啡了',self.proposal('用户现在不喜欢咖啡','我现在不喜欢咖啡了','饮品偏好','preference'))
        new=next(i for i in self.items() if i['status']=='candidate')
        self.assertEqual(new['conflicts_with'],old['id']);self.assertNotIn('我喜欢喝咖啡',self.reference('咖啡偏好'))
        self.api('memory-approve',new);ref=self.reference('咖啡偏好');self.assertIn('不喜欢咖啡',ref);self.assertNotIn('我喜欢喝咖啡',ref)
        with server.db() as c:self.assertEqual(c.execute('SELECT status FROM im_qq_memories WHERE id=?',(old['id'],)).fetchone()[0],'superseded')
    def test_rejecting_a_candidate_does_not_forget_the_original_user_conversation(self):
        self.enable();item=self.process()[0];self.api('memory-reject',item)
        self.assertFalse(self.items())
        with server.db() as c:self.assertFalse(server.qq_blocked_memory_turns(c,'route'))
        self.process(mid=2);self.assertFalse(self.items())
    def test_manual_correction_keeps_provenance_but_never_moves_to_another_user(self):
        self.enable();item=self.process()[0]
        result=self.api('memory-save',item,sender='20000',topic='宠物名字',text='猫叫小白',category='profile')
        self.assertEqual(result['items'][0]['origin'],'manual');self.assertEqual(result['items'][0]['source_quote'],'我家的猫叫小雪')
        with self.assertRaises(AssertionError):self.api('memory-save',item,sender='20000',topic='宠物名字',text='旧页覆盖',category='profile')
        with self.assertRaises(AssertionError):self.api('memory-save',result['items'][0],sender='30000',topic='宠物名字',text='转移给别人',category='profile')
    def test_forgetting_erases_saved_text_and_prevents_automatic_relearning(self):
        self.enable(auto=True);item=self.process()[0];self.api('memory-forget',item)
        self.assertFalse(self.reference());self.process(mid=2);self.assertFalse(self.items())
        with server.db() as c:
            row=c.execute('SELECT * FROM im_qq_memories WHERE id=?',(item['id'],)).fetchone()
            self.assertEqual(row['body'],'');self.assertEqual(row['source_quote'],'');self.assertEqual(row['topic'],'')
            self.assertIn(self.f.events()[0]['key'],server.qq_blocked_memory_turns(c,'route'))
    def test_user_can_explicitly_remember_again_after_forgetting(self):
        self.enable();item=self.manual('我喜欢咖啡','饮品偏好');self.api('memory-forget',item)
        self.f.receive(segments=[dict(type='text',data=dict(text='记住：我喜欢咖啡'))]);server.qq_tick()
        self.assertEqual(self.items()[0]['status'],'active');self.assertEqual(self.items()[0]['origin'],'explicit')
    def test_memory_survives_history_pruning_and_restart(self):
        self.enable();self.manual()
        with server.db() as c:
            for i in range(41):c.execute('INSERT INTO im_history VALUES(?,?,?,?,?,?)',(str(i),'route','20000','无关闲聊','嗯',i))
            c.execute('DELETE FROM im_history')
        server.init();self.assertIn('小雪',self.reference())
    def test_memory_is_scoped_by_route_and_group_speaker(self):
        value=self.f.route('group','40000','other');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value));self.enable(id='other')
        self.manual('喜欢草莓蛋糕','口味',sender='20000',id='other')
        self.assertFalse(self.reference('草莓',id='route'));self.assertFalse(self.reference('草莓',sender='30000',id='other'))
        self.assertIn('草莓',self.reference('草莓',sender='20000',id='other'))
    def test_group_memory_command_only_lists_and_deletes_its_own_sender_entries(self):
        value=self.f.route('group','40000','other');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value));route=self.enable(id='other')
        item=self.manual('喜欢草莓蛋糕','口味',sender='20000',id='other')
        with server.db() as c:
            reply=server.qq_run_memory_command(c,route,dict(key='probe',sender='30000',route='other'),('list',''))
            self.assertNotIn('草莓',reply)
            reply=server.qq_run_memory_command(c,route,dict(key='probe',sender='30000',route='other',memory_generation=server.qq_memory_generation(c,'other')),('forget',item['id'][:8]))
            self.assertIn('没有找到',reply)
        self.assertEqual(len(self.items('other')),1)
    def test_forget_command_is_idempotent_and_does_not_infer(self):
        self.enable();item=self.manual()
        for index in (1,2):self.f.receive(mid=index,segments=[dict(type='text',data=dict(text='/忘记 '+item['id'][:8]))]);server.qq_tick()
        self.f.mock_gen.assert_not_called();self.assertFalse(self.items());self.assertFalse(self.reference())
    def test_clear_chat_keeps_memories_unless_separately_selected(self):
        self.enable();self.manual();self.api('memory-list')
        server.qq_rpc(dict(action='clear-history',id='route',revision=2));self.assertEqual(len(self.items()),1)
        server.qq_rpc(dict(action='clear-history',id='route',revision=3,clearMemories=True));self.assertFalse(self.items());server.init();self.assertFalse(self.items())
    def test_deleting_binding_removes_its_memory_texts(self):
        self.enable();self.manual();server.qq_rpc(dict(action='delete',id='route',revision=2))
        with server.db() as c:self.assertFalse(c.execute("SELECT 1 FROM im_qq_memories WHERE route='route'").fetchone())
    def test_role_republication_and_old_client_save_do_not_remove_qq_memories(self):
        self.enable();self.manual();value=self.route();value.pop('selfId');value.pop('memory');value.update(expectedRevision=2)
        server.qq_rpc(dict(action='save',route=value));self.assertTrue(self.route()['memory']['enabled']);self.assertEqual(len(self.items()),1)
    def test_capacity_is_bounded_and_does_not_evict_old_memories(self):
        server.qq_capacity_rpc(dict(action='capacity-save',revision=0,values=dict(server.qq_capacity(),memoryEntries=200)))
        route=self.enable()
        with server.db() as c:
            for i in range(200):self.assertIsNotNone(server.qq_memory_put(c,route,'20000','主题'+str(i),'条目'+str(i),'note','manual',active=True))
            self.assertIsNone(server.qq_memory_put(c,route,'20000','多出的','多出的条目','note','manual',active=True))
        self.assertEqual(len(self.items()),200)
    def test_out_of_date_memory_version_cannot_change_another_or_newer_item(self):
        self.enable();item=self.manual();self.api('memory-forget',item)
        with self.assertRaises(AssertionError):self.api('memory-approve',item)
        with self.assertRaises(AssertionError):self.api('memory-save',None,memoryId='f'*32,memoryRevision=1,sender='20000',topic='冒充',text='不存在的条目',category='note')
    def test_ai_wait_and_proactive_generation_never_ingest_memory(self):
        self.enable(turns=dict(mergeSeconds=4,judgeEnabled=True,multiSend=False,maxParts=3,gapSeconds=1))
        reply=server.QqReply('');reply.wait_for_user=True;reply.memory_epoch=self.epoch();reply.memories=[self.proposal()];self.f.mock_gen.return_value=(reply,[])
        self.f.receive(segments=[dict(type='text',data=dict(text='我家的猫叫小雪'))]);self.f.clock.return_value+=4;server.qq_tick();self.assertFalse(self.items())
        with server.db() as c:
            job=dict(self.f.events()[0],job_type='proactive')
            self.assertFalse(server.qq_memory_ingest(c,self.route(),job,reply));self.assertFalse(self.items())
    def test_memory_edit_during_generation_discards_outdated_reply(self):
        self.enable();item=self.manual();epoch=self.epoch()
        def generate(*args):
            self.api('memory-forget',item);reply=server.QqReply('旧的猫名字');reply.memory_epoch=epoch;return reply,[]
        self.f.mock_gen.side_effect=generate;self.f.receive();server.qq_tick()
        self.assertEqual(self.f.events()[0]['state'],'queued');self.assertFalse([x for x in self.f.mock_api.call_args_list if x.args[0].startswith('send_')])
    def test_memory_change_between_reply_parts_stops_unsent_text(self):
        self.enable(turns=dict(mergeSeconds=0,judgeEnabled=False,multiSend=True,maxParts=3,gapSeconds=1));item=self.manual()
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='第一条\n[[next]]\n旧记忆后续'))]));reply.memory_epoch=self.epoch();self.f.mock_gen.return_value=(reply,[])
        self.f.receive();server.qq_tick();self.api('memory-forget',item);self.f.clock.return_value+=2;server.qq_tick()
        sends=[x for x in self.f.mock_api.call_args_list if x.args[0].startswith('send_')]
        self.assertEqual(len(sends),1);self.assertEqual(self.f.events()[0]['state'],'partial')
    def test_auto_memory_ingestion_does_not_cancel_its_own_reply_parts(self):
        self.enable(auto=True,turns=dict(mergeSeconds=0,judgeEnabled=False,multiSend=True,maxParts=3,gapSeconds=1))
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='第一条\n[[next]]\n第二条'))]));reply.memory_epoch=self.epoch();reply.memories=[self.proposal()];self.f.mock_gen.return_value=(reply,[])
        self.f.receive(segments=[dict(type='text',data=dict(text='我家的猫叫小雪'))]);server.qq_tick();self.f.clock.return_value+=1;server.qq_tick()
        self.assertEqual(self.f.events()[0]['state'],'sent');self.assertEqual(len(self.items()),1)
    def test_memory_controls_are_hidden_and_invalid_fields_do_not_break_valid_reply(self):
        for suffix in ('[[remember:not json]]','[[remember:{"topic":"x"}]]','[[remember:unfinished'):
            reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='正常回复 '+suffix))]))
            self.assertEqual(reply,'正常回复')
        embedded=json.dumps(dict(caption='字样 [[remember:{"topic":"内嵌"}]]',tags=[],visible_text=''))
        reply=server.qq_parse_reply(dict(choices=[dict(message=dict(content='正常\n[[meta:'+embedded+']]'))]))
        self.assertFalse(reply.memories);self.assertEqual(reply,'正常')
    def test_candidates_with_unsupported_types_or_unbounded_values_are_ignored(self):
        self.enable();self.process(proposal=self.proposal(topic='x'*41));self.assertFalse(self.items())
        self.process(proposal=self.proposal(category='tool-permission'),mid=2);self.assertFalse(self.items())
        for memory in (dict(enabled='yes'),dict(enabled=False,autoUse=True),dict(enabled=True,unknown=True)):
            value=copy.deepcopy(self.f.value);value['memory']=memory
            with self.assertRaises(AssertionError):server.qq_validate_route(value)
    def test_real_generation_collects_a_grounded_candidate_without_an_extra_model_request(self):
        route=self.enable();self.f.gen.stop();self.f.receive(segments=[dict(type='text',data=dict(text='我家的猫叫小雪'))])
        content='名字很好听\n[[remember:'+json.dumps(self.proposal(),ensure_ascii=False)+']]'
        response=json.dumps(dict(choices=[dict(message=dict(content=content))])).encode()
        with patch.dict(os.environ,dict(DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake')),patch.object(server,'post',return_value=response) as post:
            server.qq_tick();post.assert_called_once()
        self.assertEqual(self.items()[0]['status'],'candidate');self.assertEqual(self.f.events()[0]['reply'],'名字很好听')
        self.assertNotIn('[[remember:',json.dumps([x.args[1] for x in self.f.mock_api.call_args_list],ensure_ascii=False))
    def test_clear_prevents_extracting_queued_old_sources_but_accepts_later_new_input(self):
        self.enable(auto=True);self.f.receive(segments=[dict(type='text',data=dict(text='我家的猫叫小雪'))])
        self.api('memory-clear')
        reply=server.QqReply('收到');reply.memory_epoch=self.epoch();reply.memories=[self.proposal()];self.f.mock_gen.return_value=(reply,[])
        server.qq_tick();self.assertFalse(self.items())
        self.process('我很喜欢草莓蛋糕',self.proposal('用户喜欢草莓蛋糕','我很喜欢草莓蛋糕','蛋糕偏好','preference'),mid=2)
        self.assertEqual(len(self.items()),1);self.assertIn('草莓',self.items()[0]['body'])
    def test_old_explicit_remember_does_not_undo_a_later_clear_request(self):
        self.enable();self.f.receive(segments=[dict(type='text',data=dict(text='记住：我喜欢咖啡'))]);self.api('memory-clear');server.qq_tick()
        self.assertFalse(self.items());self.assertIn('旧的变更请求未执行',self.f.events()[0]['reply']);self.f.mock_gen.assert_not_called()
    def test_confirmed_candidate_is_not_recreated_by_a_different_summary_of_same_quote(self):
        self.enable(auto=True);self.process(proposal=self.proposal(category='event'));item=self.items()[0];self.api('memory-approve',item)
        self.process(proposal=self.proposal(text='这位用户有只叫小雪的猫'),mid=2)
        self.assertEqual(len(self.items()),1);self.assertEqual(self.items()[0]['status'],'active')
    def test_forgotten_source_is_removed_from_recent_and_older_model_context(self):
        self.enable(auto=True);item=self.process()[0];source=self.f.events()[0]['key'];self.api('memory-forget',item)
        self.f.mock_gen.return_value=('不猜测旧事实',[]);self.f.receive(mid=2,segments=[dict(type='text',data=dict(text='我家猫叫什么'))]);server.qq_tick()
        history=self.f.mock_gen.call_args.args[1];self.assertNotIn('我家的猫叫小雪',json.dumps(history,ensure_ascii=False))
        with server.db() as c:
            for i in range(12):c.execute('INSERT INTO im_history VALUES(?,?,?,?,?,?)',(str(i),'route','20000','无关闲聊','嗯',server.time.time()+i+1))
            self.assertNotIn('小雪',server.qq_older_chat_reference(c,self.route(),'猫叫小雪'))
    def test_partial_quote_cannot_drop_negation_when_auto_use_is_enabled(self):
        self.enable(auto=True)
        item=self.process('我不喜欢喝咖啡',self.proposal('用户喜欢喝咖啡','喜欢喝咖啡','饮品偏好','preference'))[0]
        self.assertEqual(item['body'],'我不喜欢喝咖啡');self.assertEqual(item['source_quote'],'我不喜欢喝咖啡')
    def test_secret_elsewhere_in_source_is_not_saved_inside_evidence(self):
        self.enable(auto=True);self.process('我喜欢喝咖啡，密码12345678',self.proposal('用户喜欢喝咖啡','我喜欢喝咖啡','饮品偏好','preference'))
        self.assertFalse(self.items())
    def test_review_evidence_keeps_question_context_instead_of_a_misleading_fragment(self):
        self.enable(auto=True)
        item=self.process('我喜欢咖啡吗？',self.proposal('用户喜欢咖啡','我喜欢咖啡','饮品偏好','preference'))[0]
        self.assertEqual(item['status'],'candidate');self.assertEqual(item['source_quote'],'我喜欢咖啡吗？')
    def test_specific_cat_question_is_not_mistaken_for_a_general_memory_inventory(self):
        self.enable();self.manual()
        with server.db() as c:
            for i in range(8):
                self.f.clock.return_value+=1;server.qq_memory_put(c,self.route(),'20000','其他'+str(i),'不相关的爱好'+str(i),'profile','manual',active=True)
        self.assertIn('小雪',self.reference('你记得我家猫叫什么吗'))
    def test_late_approval_keeps_the_original_source_date_for_relative_events(self):
        self.enable();original_time=self.f.clock.return_value
        item=self.process('明天我要去看演唱会',self.proposal('用户明天要去看演唱会','明天我要去看演唱会','演唱会安排','event'))[0]
        self.f.clock.return_value+=86400*3;self.api('memory-approve',item)
        original_day=server.dt.datetime.fromtimestamp(original_time,server.TZ).strftime('%Y-%m-%d')
        self.assertIn('"time":"'+original_day+'"',self.reference('演唱会安排'))
    def test_same_relative_event_on_a_later_day_requires_review_as_new_information(self):
        self.enable();proposal=self.proposal('用户明天要去看演唱会','明天我要去看演唱会','演唱会安排','event')
        item=self.process('明天我要去看演唱会',proposal)[0];self.api('memory-approve',item)
        self.f.clock.return_value+=86400;self.process('明天我要去看演唱会',proposal,mid=2)
        self.assertEqual(len(self.items()),2);self.assertEqual(sum(i['status']=='candidate' for i in self.items()),1)


class InstallerProgressTests(unittest.TestCase):
    def setUp(self):
        spec=importlib.util.spec_from_file_location('progress_updater',Path(__file__).with_name('update-proactive.py'))
        self.updater=importlib.util.module_from_spec(spec);spec.loader.exec_module(self.updater)
    def fake_suite(self,fail=False):
        class Synthetic(unittest.TestCase):
            def id(self):return 'test_server.Synthetic.test_check'
            def runTest(self):
                if fail:raise RuntimeError('private-test-exception-must-stay-hidden')
        return unittest.TestSuite([Synthetic()])
    def events(self,ok=True):
        return [dict(event='ready',total=2),dict(event='start',test='test_server.Synthetic.test_check',total=2,completed=0),dict(event='complete',test='test_server.Synthetic.test_check',total=2,completed=1),dict(event='finished',ok=ok,total=2,completed=2 if ok else 1,failures=0,errors=0 if ok else 1,skipped=0)]
    def process(self,events,code=0):
        import io
        from unittest.mock import Mock
        process=Mock();process.stdout=io.StringIO('untrusted-private-line-must-not-print\n'+''.join(self.updater.TEST_EVENT_PREFIX+json.dumps(e)+'\n' for e in events))
        process.poll.return_value=code;process.wait.return_value=code
        return process
    def test_worker_uses_explicit_module_allowlist_and_does_not_deploy(self):
        import io
        from contextlib import redirect_stdout
        from unittest.mock import Mock
        loader=Mock();loader.loadTestsFromNames.return_value=self.fake_suite();output=io.StringIO()
        with redirect_stdout(output),patch.object(self.updater,'command') as command:
            self.assertEqual(self.updater.isolated_tests_worker(loader),0)
        loader.loadTestsFromNames.assert_called_once_with(['test_server','test_proactive','test_presence']);command.assert_not_called()
        self.assertIn('"event": "finished"',output.getvalue());self.assertIn('"ok": true',output.getvalue())
    def test_worker_failure_reports_counts_without_raw_traceback_or_exception_text(self):
        import io
        from contextlib import redirect_stdout
        from unittest.mock import Mock
        loader=Mock();loader.loadTestsFromNames.return_value=self.fake_suite(True);output=io.StringIO()
        with redirect_stdout(output):self.assertEqual(self.updater.isolated_tests_worker(loader),1)
        self.assertIn('"event": "failed"',output.getvalue());self.assertNotIn('private-test-exception',output.getvalue());self.assertNotIn('Traceback',output.getvalue())
    def test_sixty_second_suite_is_allowed_while_tests_make_progress(self):
        self.assertEqual(self.updater.test_timeout_reason(dict(total=301,activeSince=50),61,0),'')
    def test_single_test_has_its_own_bounded_deadline(self):
        self.assertEqual(self.updater.test_timeout_reason(dict(total=301,activeSince=1),91,0),'single-test-deadline')
    def test_suite_deadline_remains_bounded_even_with_test_progress(self):
        self.assertEqual(self.updater.test_timeout_reason(dict(total=301,activeSince=599),600,0),'suite-deadline')
    def test_test_collection_has_a_separate_import_deadline(self):
        self.assertEqual(self.updater.test_timeout_reason(dict(total=0,activeSince=None),119,0),'')
        self.assertEqual(self.updater.test_timeout_reason(dict(total=0,activeSince=None),120,0),'test-import-deadline')
    def test_test_id_output_rejects_arbitrary_paths_urls_and_secret_strings(self):
        for value in ('/root/config.json','https://example.com?token=private','private-token',None):self.assertEqual(self.updater.safe_test_id(value),'test-module-loading')
        self.assertEqual(self.updater.safe_test_id('test_proactive.Fixture.test_ok'),'test_proactive.Fixture.test_ok')
    def test_parent_reports_success_and_discards_unstructured_child_output(self):
        import io
        from contextlib import redirect_stdout
        process=self.process(self.events());output=io.StringIO()
        with patch.object(self.updater.subprocess,'Popen',return_value=process) as popen,patch.object(self.updater,'command') as command,redirect_stdout(output):
            self.updater.run_isolated_tests(Path(__file__).parent)
        self.assertIn('--isolated-tests-worker',popen.call_args.args[0]);self.assertIn('isolated-tests-passed',output.getvalue())
        self.assertNotIn('untrusted-private-line',output.getvalue());process.kill.assert_not_called();command.assert_not_called()
    def test_failed_worker_cannot_advance_to_service_mutation(self):
        import io
        from contextlib import redirect_stdout
        process=self.process(self.events(False),1)
        with patch.object(self.updater.subprocess,'Popen',return_value=process),patch.object(self.updater,'command') as command,redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(RuntimeError,'did not pass'):self.updater.run_isolated_tests(Path(__file__).parent)
        command.assert_not_called();self.assertEqual(self.updater.PREFLIGHT_STATS['completed'],1)
    def test_watchdog_kills_only_its_test_child_and_reports_current_test(self):
        import io
        from contextlib import redirect_stdout
        event=dict(event='start',test='test_proactive.Slow.test_case',total=1,completed=0)
        process=self.process([event]);process.poll.return_value=None
        with patch.object(self.updater.subprocess,'Popen',return_value=process),patch.object(self.updater,'test_timeout_reason',side_effect=['','single-test-deadline']),patch.object(self.updater,'command') as command,redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(RuntimeError,'test_proactive.Slow.test_case'):self.updater.run_isolated_tests(Path(__file__).parent)
        process.kill.assert_called_once();command.assert_not_called()
    def test_main_does_not_touch_installed_code_or_services_after_test_failure(self):
        import io
        from contextlib import redirect_stdout
        with patch.object(self.updater,'verify_package',return_value={'files':{}}),patch.object(self.updater,'run_isolated_tests',side_effect=RuntimeError('test did not pass')),patch.object(self.updater,'verify_installed') as installed,patch.object(self.updater,'command') as command,redirect_stdout(io.StringIO()):
            with self.assertRaises(RuntimeError):self.updater.main()
        installed.assert_not_called();command.assert_not_called();self.assertFalse(self.updater.SERVICE_STOP_SUBMITTED);self.assertEqual(self.updater.UPDATE_STAGE,'isolated-tests')
    def test_check_package_returns_before_any_installed_service_inspection(self):
        import io
        from contextlib import redirect_stdout
        with patch.object(self.updater,'verify_package',return_value={'files':{}}),patch.object(self.updater,'run_isolated_tests'),patch.object(self.updater.sys,'argv',['update-proactive.py','--check-package']),patch.object(self.updater,'verify_installed') as installed,patch.object(self.updater,'command') as command,redirect_stdout(io.StringIO()) as output:
            self.updater.main()
        self.assertIn('"serviceChanged": false',output.getvalue());installed.assert_not_called();command.assert_not_called()



class QqLongChatTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def route(self,id='route'):
        with server.db() as c:return json.loads(c.execute('SELECT body FROM im_routes WHERE id=?',(id,)).fetchone()[0])
    def enable(self,id='route',enabled=True,**options):
        with server.db() as c:r=c.execute('SELECT * FROM im_routes WHERE id=?',(id,)).fetchone()
        value=json.loads(r['body']);value.pop('selfId');value.update(options,context=dict(enabled=enabled),expectedRevision=r['revision'])
        server.qq_rpc(dict(action='save',route=value));return self.route(id)
    def epoch(self,id='route'):
        with server.db() as c:return server.qq_memory_epoch(c,id)
    def state(self,id='route'):return server.qq_rpc(dict(action='context-list',routeId=id))
    def action(self,name,item=None,id='route',**override):
        state=self.state(id);p=dict(action=name,routeId=id,revision=state['revision'],epoch=state['epoch'])
        if item:p['topicId']=item['id']
        p.update(override);return server.qq_rpc(p)
    def process(self,text='我计划明天去海边，但还没决定',topic='海边计划',quote='我计划明天去海边',mid=1,sender='20000',kind='private',peer='20000',reply=None):
        answer=reply or server.QqReply('听起来不错，等你决定。');answer.topics=[dict(topic=topic,quote=quote,text='用户已经去过海边')];answer.memory_epoch=self.epoch('group' if kind=='group' else 'route')
        self.f.mock_gen.return_value=(answer,[])
        segments=[dict(type='text',data=dict(text=text))]
        if kind=='group':segments.insert(0,dict(type='at',data=dict(qq='10000')))
        self.f.receive(mid=mid,sender=sender,kind=kind,peer=peer,segments=segments);server.qq_tick();return self.state('group' if kind=='group' else 'route')['items']
    def reference(self,query='海边计划',id='route',sender='20000'):
        with server.db() as c:return server.qq_context_reference(c,self.route(id),sender,query)
    def test_opt_in_defaults_and_invalid_configuration_are_explicit(self):
        self.assertFalse(server.qq_state()['routes'][0]['context']['enabled']);self.process();self.assertFalse(self.state()['items'])
        for raw in (True,dict(enabled='yes'),dict(enabled=True,unbounded=True)):
            value=self.f.route();value.update(context=raw,expectedRevision=1)
            with self.assertRaises(AssertionError):server.qq_rpc(dict(action='save',route=value))
    def test_full_original_preserves_negation_and_plan_not_model_rewrite(self):
        self.enable();item=self.process()[0]
        self.assertEqual(item['body'],'我计划明天去海边，但还没决定');self.assertNotIn('已经去过',item['body'])
        ref=self.reference();self.assertIn('不是事实结论',ref);self.assertIn('不等于已发生',ref);self.assertIn('sourceTime',ref)
        self.assertEqual(item['source_event'],self.f.events()[0]['key'])
    def test_fabricated_or_assistant_only_evidence_does_not_save(self):
        self.enable();self.process(text='早上好呀',quote='我计划明天去海边')
        self.assertFalse(self.state()['items']);self.assertEqual(self.f.events()[0]['state'],'sent')
    def test_image_description_is_not_plain_user_evidence(self):
        self.enable(mediaEnabled=True);reply=server.QqReply('收到');reply.topics=[dict(topic='旅游',quote='我计划明天去海边')];reply.memory_epoch=self.epoch();self.f.mock_gen.return_value=(reply,[])
        self.f.receive(segments=[dict(type='image',data=dict(url='https://gchat.qpic.cn/test.png',summary='我计划明天去海边'))]);server.qq_tick()
        self.assertFalse(self.state()['items'])
    def test_secrets_and_overlong_sources_do_not_enter_topic_store(self):
        self.enable()
        for n,text in enumerate(('我的密码是 Secret12345678','很长的原话'*130),1):
            self.process(text=text,quote=text[:10],mid=n)
        self.assertFalse(self.state()['items'])
    def test_topic_same_sender_is_replaced_and_later_time_is_preserved(self):
        self.enable();self.process();self.f.clock.return_value+=86400
        items=self.process('我改成下周去海边了','海边计划','我改成下周去海边了',2)
        self.assertEqual(len(items),1);self.assertEqual(items[0]['body'],'我改成下周去海边了');self.assertEqual(items[0]['created'],self.f.clock.return_value)
    def test_topics_survive_pruning_recent_history_but_remain_bounded(self):
        self.enable();self.process()
        with server.db() as c:
            for i in range(45):c.execute('INSERT INTO im_history VALUES(?,?,?,?,?,?)',(str(i),'route','20000','普通聊天','回复',self.f.clock.return_value+i+1))
            c.execute('DELETE FROM im_history WHERE event NOT IN (SELECT event FROM im_history ORDER BY created DESC LIMIT 40)')
        self.assertIn('还没决定',self.reference())
        for i in range(1,34):
            self.f.clock.return_value+=1;self.process('我正在讨论新的话题'+str(i),'话题'+str(i),'我正在讨论新的话题',i+1)
        self.assertEqual(len(self.state()['items']),32);self.assertFalse(any(i['topic']=='海边计划' for i in self.state()['items']))
    def test_batch_uses_actual_child_source_and_not_merged_edited_text(self):
        self.enable(turns=dict(mergeSeconds=4,judgeEnabled=False,multiSend=False,maxParts=3,gapSeconds=1))
        self.f.receive(segments=[dict(type='text',data=dict(text='先说一件事'))]);self.process(mid=2);self.assertFalse(self.state()['items'])
        self.f.clock.return_value+=4;server.qq_tick();item=self.state()['items'][0]
        self.assertEqual(item['body'],'我计划明天去海边，但还没决定');self.assertEqual(item['source_event'],self.f.events()[1]['key']);self.assertEqual(item['source_turn'],self.f.events()[0]['key'])
    def test_group_speakers_and_private_routes_do_not_merge(self):
        value=self.f.route('group','40000','group');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value));self.enable('group')
        self.process(kind='group',peer='40000',sender='20000',mid=1)
        self.process('我不想去海边','海边计划','我不想去海边',2,sender='30000',kind='group',peer='40000')
        items=self.state('group')['items'];self.assertEqual(len(items),2);self.assertEqual({i['sender'] for i in items},{'20000','30000'})
        self.assertFalse(self.state()['items']);self.assertFalse(self.reference())
    def test_reference_budget_and_maximum_selected_topics_are_enforced(self):
        self.enable()
        for i in range(10):
            self.f.clock.return_value+=1;self.process('我讨论海边的安排'+'补充'*260,'海边'+str(i),'我讨论海边的安排',i+1)
        ref=self.reference();self.assertLess(len(server._ku(ref)),3000);self.assertLessEqual(ref.count('sourceTime'),6)
    def test_disable_preserves_items_but_stops_reference_and_ingestion(self):
        self.enable();self.process();self.enable(enabled=False)
        self.assertEqual(len(self.state()['items']),1);self.assertFalse(self.reference())
        self.process('我改成下周去海边了','新话题','我改成下周去海边了',2);self.assertEqual(len(self.state()['items']),1)
    def test_old_client_save_preserves_context_switch(self):
        self.enable();old=self.route();old.pop('context');old.pop('selfId');old['expectedRevision']=2
        server.qq_rpc(dict(action='save',route=old));self.assertTrue(self.route()['context']['enabled'])
    def test_reset_is_revision_and_epoch_guarded_and_never_calls_model(self):
        self.enable();self.process();calls=self.f.mock_gen.call_count;api_calls=len(self.f.mock_api.call_args_list)
        with self.assertRaises(AssertionError):self.action('context-clear',revision=0)
        old=self.state();self.action('context-clear');self.assertFalse(self.state()['items'])
        with self.assertRaises(AssertionError):self.action('context-clear',epoch=old['epoch'])
        self.assertEqual(self.f.mock_gen.call_count,calls);self.assertEqual(len(self.f.mock_api.call_args_list),api_calls)
    def test_single_removal_keeps_other_topics_and_rejects_cross_route_id(self):
        self.enable();first=self.process()[0];self.process('我准备换一个键盘','键盘计划','我准备换一个键盘',2)
        with self.assertRaises(AssertionError):self.action('context-remove',dict(id='not-on-this-route'))
        self.action('context-remove',first);self.assertEqual(len(self.state()['items']),1);self.assertNotIn('海边',self.state()['items'][0]['body'])
    def test_enabling_does_not_learn_already_received_events(self):
        self.f.receive(segments=[dict(type='text',data=dict(text='我计划明天去海边'))]);self.enable()
        # Saving changed route cancels old queue; even a manually examined old source cannot be reimported.
        job=self.f.events()[0];answer=server.QqReply('回复');answer.memory_epoch=self.epoch();answer.topics=[dict(topic='海边',quote='我计划明天去海边')]
        with server.db() as c:server.qq_context_ingest(c,self.route(),job,answer)
        self.assertFalse(self.state()['items'])
    def test_reset_blocks_old_queued_batch_source_after_epoch_refresh(self):
        self.enable();self.f.receive(segments=[dict(type='text',data=dict(text='我计划明天去海边'))]);job=self.f.events()[0];self.action('context-clear')
        answer=server.QqReply('回复');answer.memory_epoch=self.epoch();answer.topics=[dict(topic='海边',quote='我计划明天去海边')]
        with server.db() as c:server.qq_context_ingest(c,self.route(),job,answer)
        self.assertFalse(self.state()['items']);self.process(mid=2);server.qq_tick();self.assertEqual(len(self.state()['items']),1)
    def test_stale_generation_cannot_recreate_removed_topic(self):
        self.enable();self.process();old=self.epoch();self.action('context-clear')
        answer=server.QqReply('回复');answer.memory_epoch=old;answer.topics=[dict(topic='海边',quote='我计划明天去海边')]
        with server.db() as c:self.assertEqual(server.qq_context_ingest(c,self.route(),self.f.events()[0],answer),'')
        self.assertFalse(self.state()['items'])
    def test_clear_history_deletes_topics_even_when_retaining_long_term_memory(self):
        self.enable();self.process();self.action('context-list')
        state=server.qq_state()['routes'][0];server.qq_rpc(dict(action='clear-history',id='route',revision=state['revision']))
        self.assertFalse(self.state()['items']);self.assertNotIn('海边',self.reference())
    def test_forgetting_memory_source_removes_matching_topic_and_clear_removes_all(self):
        self.enable(memory=dict(enabled=True,autoUse=False));answer=server.QqReply('回复');answer.memories=[dict(topic='海边计划',text='用户计划去海边',quote='我计划明天去海边',category='event')]
        self.process(reply=answer)
        item=server.qq_rpc(dict(action='memory-list',routeId='route'))['items'][0]
        server.qq_rpc(dict(action='memory-forget',routeId='route',revision=2,memoryId=item['id'],memoryRevision=item['revision']))
        self.assertFalse(self.state()['items'])
        self.process('我准备换一个键盘','键盘计划','我准备换一个键盘',2)
        server.qq_rpc(dict(action='memory-clear',routeId='route',revision=2));self.assertFalse(self.state()['items'])
    def test_manual_correction_excludes_old_source_topic_from_reference(self):
        self.enable(memory=dict(enabled=True,autoUse=False));answer=server.QqReply('回复');answer.memories=[dict(topic='海边计划',text='用户计划去海边',quote='我计划明天去海边',category='event')]
        self.process(reply=answer);item=server.qq_rpc(dict(action='memory-list',routeId='route'))['items'][0]
        server.qq_rpc(dict(action='memory-save',routeId='route',revision=2,memoryId=item['id'],memoryRevision=item['revision'],sender='20000',topic='海边计划',text='我取消海边计划了',category='event'))
        self.assertFalse(self.reference());self.assertFalse(self.state()['items'])
    def test_auto_memory_and_topic_can_both_save_in_same_reply(self):
        self.enable(memory=dict(enabled=True,autoUse=True));answer=server.QqReply('回复');answer.memories=[dict(topic='海边计划',text='用户喜欢海边',quote='我喜欢去海边散步',category='preference')]
        self.process('我喜欢去海边散步','海边偏好','我喜欢去海边散步',reply=answer)
        self.assertEqual(len(self.state()['items']),1);self.assertEqual(server.qq_rpc(dict(action='memory-list',routeId='route'))['items'][0]['status'],'active')
    def test_parser_keeps_controls_out_of_speech_and_bad_metadata_keeps_reply(self):
        def parse(raw):return server.qq_parse_reply(dict(choices=[dict(finish_reason='stop',message=dict(content=raw))]))
        answer=parse('好呀[[thread:{"topic":"海边","quote":"我计划明天去海边"}]] [[remember:{"topic":"偏好"}]]')
        self.assertEqual(str(answer),'好呀');self.assertEqual(len(answer.topics),1);self.assertEqual(len(answer.memories),1)
        self.assertEqual(str(parse('好呀[[thread:{broken]]')),'好呀')
    def test_memory_status_exposes_modes_capacity_and_checked_result(self):
        self.enable(memory=dict(enabled=True,autoUse=True));self.process()
        state=server.qq_state()['routes'][0];self.assertEqual(state['memoryStatus']['capacity'],1000);self.assertTrue(state['memoryStatus']['autoUse']);self.assertIn('本轮未新增',state['memoryStatus']['lastNotice'])
        self.assertEqual(state['contextStatus']['count'],1);self.assertTrue(state['contextStatus']['enabled'])
        self.assertIn('context_notice',server.qq_rpc(dict(action='records',id='route'))['records'][0])
    def test_native_model_request_contains_grounded_context_without_extra_inference(self):
        self.enable();self.process();self.f.gen.stop()
        raw=json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content='我记得你当时还没有决定。'))])).encode()
        with patch.object(server,'post',return_value=raw) as post,patch.dict(os.environ,DEEPSEEK_API_KEY='not-a-real-key',DEEPSEEK_MODEL='test-text'):
            answer,refs=server.qq_generate(self.route(),[],'后来那个安排呢','20000')
        self.assertEqual(post.call_count,1);payload=json.loads(post.call_args.args[1]);self.assertIn('原话话题摘要',payload['messages'][0]['content']);self.assertIn('还没决定',payload['messages'][0]['content']);self.assertIn('[[thread:',payload['messages'][0]['content'])
        self.assertNotIn('thread:',str(answer))
        self.assertEqual(payload['max_tokens'],2200)
    def test_conflicting_memory_does_not_reappear_via_topic_reference(self):
        self.enable(memory=dict(enabled=True,autoUse=True));a=server.QqReply('回复');a.memories=[dict(topic='海边偏好',text='用户喜欢海边',quote='我喜欢去海边散步',category='preference')]
        self.process('我喜欢去海边散步','海边偏好','我喜欢去海边散步',reply=a)
        b=server.QqReply('回复');b.memories=[dict(topic='海边偏好',text='用户不喜欢海边',quote='我现在不喜欢去海边了',category='preference')]
        self.process('我现在不喜欢去海边了','海边偏好','我现在不喜欢去海边了',mid=2,reply=b)
        self.assertFalse(self.reference());self.assertFalse(self.state()['items'])
    def test_inflight_topic_reset_discards_old_reply_before_send(self):
        self.enable();reply=server.QqReply('已经过时的回复');reply.memory_epoch=self.epoch();reply.topics=[]
        def generate(*args):self.action('context-clear');return reply,[]
        self.f.mock_gen.side_effect=generate;self.f.receive();server.qq_tick()
        self.assertFalse(any(c.args[0].startswith('send_') for c in self.f.mock_api.call_args_list));self.assertEqual(self.f.events()[0]['state'],'queued')
    def test_reset_during_partial_delivery_login_stops_next_part(self):
        self.enable(turns=dict(mergeSeconds=0,judgeEnabled=False,multiSend=True,maxParts=3,gapSeconds=1))
        a=server.QqReply('第一条\n\n后续过时内容');a.parts=['第一条','后续过时内容'];a.memory_epoch=self.epoch();self.f.mock_gen.return_value=(a,[])
        self.f.receive();server.qq_tick();self.f.clock.return_value+=2
        def api(action,body,config):
            if action=='get_login_info':self.action('context-clear');return dict(user_id=10000)
            return dict(message_id=90000)
        self.f.mock_api.reset_mock();self.f.mock_api.side_effect=api;server.qq_tick()
        self.assertFalse(any(c.args[0].startswith('send_') for c in self.f.mock_api.call_args_list));self.assertEqual(self.f.events()[0]['state'],'partial')



class QqReminderTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def route(self,id='route'):
        with server.db() as c:return json.loads(c.execute('SELECT body FROM im_routes WHERE id=?',(id,)).fetchone()[0])
    def enable(self,id='route',**options):
        with server.db() as c:r=c.execute('SELECT * FROM im_routes WHERE id=?',(id,)).fetchone()
        value=json.loads(r['body']);value.pop('selfId');value.update(options,reminders=dict(enabled=True,groupConsent=value['kind']=='group'),expectedRevision=r['revision'])
        server.qq_rpc(dict(action='save',route=value));return self.route(id)
    def rows(self,id='route'):return server.qq_rpc(dict(action='reminder-list',routeId=id))['items']
    def process(self,text,mid=1,kind='private',peer='20000',sender='20000'):
        segments=[dict(type='text',data=dict(text=text))]
        if kind=='group':segments.insert(0,dict(type='at',data=dict(qq='10000')))
        self.f.receive(kind,peer,sender,mid,segments);server.qq_tick();return self.f.events()[-1]
    def draft(self,text='/提醒 10分钟后 检查报告',mid=1):self.process(text,mid);return self.rows()[0]
    def confirm(self,row,mid=2):self.process('/确认提醒 '+row['id'][:8],mid);return next(r for r in self.rows() if r['id']==row['id'])
    def schedule(self):self.enable();return self.confirm(self.draft())
    def sends(self):return [c for c in self.f.mock_api.call_args_list if c.args[0].startswith('send_')]
    def rpc(self,action,row=None,id='route',**body):
        with server.db() as c:revision=c.execute('SELECT revision FROM im_routes WHERE id=?',(id,)).fetchone()[0]
        value=dict(action=action,routeId=id,revision=revision,**body)
        if row:value.update(reminderId=row['id'],itemRevision=row['revision'])
        return server.qq_rpc(value)
    def test_off_by_default_and_group_requires_extra_consent(self):
        self.assertFalse(server.qq_state()['routes'][0]['reminders']['enabled']);self.process('/提醒 10分钟后 检查报告');self.assertFalse(self.rows());self.f.mock_gen.assert_not_called()
        value=self.f.route('group','40000','group');value['reminders']=dict(enabled=True,groupConsent=False)
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='save',route=value))
    def test_creation_only_proposes_and_confirmation_is_required(self):
        self.enable();row=self.draft();self.assertEqual(row['state'],'draft');self.assertIn('尚未安排',self.f.events()[0]['reply'])
        self.assertIn('北京时间',self.f.events()[0]['reply']);self.assertIn('当前QQ私聊',self.f.events()[0]['reply'])
        self.assertEqual(self.confirm(row)['state'],'scheduled');self.f.mock_gen.assert_not_called()
        with server.db() as c:self.assertFalse(c.execute('SELECT * FROM im_daily').fetchall())
    def test_relative_time_is_based_on_received_message_and_not_processing_time(self):
        self.enable();base=self.f.clock.return_value;self.f.receive(segments=[dict(type='text',data=dict(text='/提醒 10分钟后 检查报告'))]);self.f.clock.return_value+=30;server.qq_tick()
        self.assertEqual(self.rows()[0]['due'],base+600)
    def test_time_parser_handles_dates_chinese_hours_and_relative_units(self):
        base=self.f.clock.return_value;now=server.dt.datetime.fromtimestamp(base,server.TZ)
        cases=[('十分钟后 检查',base+600),('两小时后 检查',base+7200),('1天后 检查',base+86400),('明天下午三点半 检查',server.dt.datetime.combine(now.date()+server.dt.timedelta(days=1),server.dt.time(15,30),server.TZ).timestamp())]
        for text,due in cases:self.assertEqual(server.qq_reminder_parse_time(text,base),(due,'检查'))
        date=(now+server.dt.timedelta(days=2)).strftime('%Y-%m-%d')
        due,rest=server.qq_reminder_parse_time(date+' 18:30 检查',base);self.assertEqual(rest,'检查');self.assertEqual(server.dt.datetime.fromtimestamp(due,server.TZ).hour,18)
    def test_ambiguous_past_invalid_and_far_future_times_do_not_schedule(self):
        self.enable()
        for i,text in enumerate(('/提醒 晚点 检查','/提醒 0分钟后 检查','/提醒 366天后 检查','/提醒 明天25:90 检查','/提醒 2020-01-01 18:30 检查','/提醒 明天18:30'),1):self.process(text,i)
        self.assertFalse(self.rows());self.f.mock_gen.assert_not_called()
    def test_natural_direct_followup_is_supported_but_hypothetical_chat_is_not(self):
        self.enable();self.draft('10分钟后再问我报告写好了没');row=self.rows()[0];self.assertEqual(row['kind'],'followup');self.assertEqual(row['body'],'报告写好了没')
        self.assertIsNone(server.qq_reminder_command('如果明天提醒我喝水，你会说什么'))
        self.assertIsNone(server.qq_reminder_command('明天18:30一起吃饭吧'))
        self.assertIsNone(server.qq_reminder_command('你记得上次提醒我喝水吗'))
        self.assertIsNone(server.qq_reminder_command('“明天18点提醒我喝水”只是一个例子'))
    def test_explicit_commands_bypass_collection_and_generation_quota(self):
        self.enable(turns=dict(mergeSeconds=30,judgeEnabled=True,multiSend=True,maxParts=3,gapSeconds=1),dailyLimit=1)
        with server.db() as c:c.execute('INSERT INTO im_daily VALUES(?,?,1)',('route',server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()))
        row=self.draft();self.assertEqual(row['state'],'draft');self.confirm(row);self.assertEqual(self.rows()[0]['state'],'scheduled');self.f.mock_gen.assert_not_called()
    def test_duplicate_incoming_and_repeated_confirmation_do_not_duplicate_schedule(self):
        self.enable();row=self.draft();self.f.receive(mid=1,segments=[dict(type='text',data=dict(text='/提醒 10分钟后 检查报告'))]);server.qq_tick();self.confirm(row);self.confirm(row,3)
        self.assertEqual(len(self.rows()),1);self.assertEqual(self.rows()[0]['state'],'scheduled')
    def test_unconfirmed_draft_expires_and_is_not_delivered(self):
        self.enable();row=self.draft('/提醒 20分钟后 检查');self.f.clock.return_value+=601;self.process('/确认提醒 '+row['id'][:8],2)
        self.assertEqual(self.rows()[0]['state'],'expired');self.f.clock.return_value=row['due'];before=len(self.sends());server.qq_reminder_tick();self.assertEqual(len(self.sends()),before)
    def test_due_delivery_has_one_durable_event_and_never_calls_model(self):
        row=self.schedule();self.f.mock_api.reset_mock();self.f.clock.return_value=row['due'];server.qq_reminder_tick();server.qq_reminder_tick()
        self.assertEqual(len(self.sends()),1);self.assertEqual(self.rows()[0]['state'],'sent');self.assertIn('检查报告',self.sends()[0].args[1]['message'][0]['data']['text']);self.f.mock_gen.assert_not_called()
        with server.db() as c:self.assertEqual(c.execute("SELECT count(*) FROM im_events WHERE job_type='reminder'").fetchone()[0],1)
    def test_crash_after_send_intent_is_reconciled_as_unknown_after_restart(self):
        row=self.schedule();self.f.clock.return_value=row['due']
        class SimulatedCrash(BaseException):pass
        def api(action,*args):
            if action=='get_login_info':return dict(user_id=10000)
            raise SimulatedCrash()
        self.f.mock_api.side_effect=api
        with self.assertRaises(SimulatedCrash):server.qq_reminder_tick()
        self.assertEqual(self.rows()[0]['state'],'sending')
        server.init();self.f.mock_api.reset_mock();self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else dict(message_id=90000)
        server.qq_reminder_tick();self.assertEqual(self.rows()[0]['state'],'unknown');self.assertFalse(self.sends())
    def test_uncertain_send_never_retries_delivery(self):
        row=self.schedule();self.f.clock.return_value=row['due'];self.f.mock_api.reset_mock()
        self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else (_ for _ in ()).throw(TimeoutError())
        server.qq_reminder_tick();server.qq_reminder_tick();self.assertEqual(len(self.sends()),1);self.assertEqual(self.rows()[0]['state'],'unknown')
    def test_login_only_failures_have_four_checks_and_no_send(self):
        row=self.schedule();self.f.clock.return_value=row['due'];self.f.mock_api.reset_mock();self.f.mock_api.side_effect=TimeoutError()
        for _ in range(4):server.qq_reminder_tick();self.f.clock.return_value+=125
        self.assertEqual(self.f.mock_api.call_count,4);self.assertFalse(self.sends());self.assertEqual(self.rows()[0]['state'],'failed')
    def test_wrong_logged_in_account_is_never_used_for_reminder(self):
        row=self.schedule();self.f.clock.return_value=row['due'];self.f.mock_api.reset_mock();self.f.mock_api.return_value=dict(user_id=12345);self.f.mock_api.side_effect=None
        server.qq_reminder_tick();self.assertFalse(self.sends());self.assertEqual(self.rows()[0]['state'],'failed')
    def test_late_window_expires_without_unbounded_catch_up(self):
        row=self.schedule();self.f.mock_api.reset_mock();self.f.clock.return_value=row['due']+901;server.qq_reminder_tick()
        self.assertEqual(self.rows()[0]['state'],'expired');self.assertFalse(self.sends())
    def test_late_but_valid_delivery_explains_original_time(self):
        row=self.schedule();self.f.mock_api.reset_mock();self.f.clock.return_value=row['due']+90;server.qq_reminder_tick()
        self.assertIn('连接或排队导致延迟',self.sends()[0].args[1]['message'][0]['data']['text']);self.assertEqual(self.rows()[0]['state'],'sent')
    def test_cancel_before_due_and_while_login_is_pending_prevents_send(self):
        row=self.schedule();self.f.clock.return_value=row['due'];self.f.mock_api.reset_mock()
        def api(action,*args):
            self.rpc('reminder-cancel',row);return dict(user_id=10000)
        self.f.mock_api.side_effect=api;server.qq_reminder_tick();self.assertFalse(self.sends());self.assertEqual(self.rows()[0]['state'],'cancelled')
    def test_pause_and_disable_cancel_pending_but_resume_does_not_recreate(self):
        row=self.schedule();self.rpc('reminder-list');state=server.qq_state()['routes'][0];server.qq_rpc(dict(action='pause',id='route',revision=state['revision']))
        self.assertEqual(self.rows()[0]['state'],'cancelled');self.enable(enabled=True);self.f.clock.return_value=row['due'];before=len(self.sends());server.qq_reminder_tick();self.assertEqual(len(self.sends()),before)
    def test_old_client_save_preserves_reminder_switch(self):
        self.enable();value=self.route();value.pop('reminders');value.pop('selfId');value['expectedRevision']=2;server.qq_rpc(dict(action='save',route=value))
        self.assertTrue(self.route()['reminders']['enabled'])
    def test_group_member_can_only_confirm_cancel_and_list_own_reminders(self):
        value=self.f.route('group','40000','group');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value));self.enable('group')
        self.process('/提醒 10分钟后 甲的事项',1,'group','40000','20000');row=self.rows('group')[0]
        self.process('/确认提醒 '+row['id'][:8],2,'group','40000','30000');self.assertEqual(self.rows('group')[0]['state'],'draft')
        self.process('/提醒',3,'group','40000','30000');self.assertNotIn('甲的事项',self.f.events()[-1]['reply'])
        self.process('/确认提醒 '+row['id'][:8],4,'group','40000','20000');self.f.mock_api.reset_mock();self.f.clock.return_value=row['due'];server.qq_reminder_tick()
        sent=self.sends()[0];self.assertEqual(sent.args[0],'send_group_msg');self.assertEqual(sent.args[1]['group_id'],40000);self.assertEqual(sent.args[1]['message'][0],dict(type='at',data=dict(qq='20000')))
    def test_removed_group_sender_authorization_cancels_future_reminders(self):
        value=self.f.route('group','40000','group');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value));self.enable('group')
        self.process('/提醒 10分钟后 甲的事项',1,'group','40000','20000');row=self.rows('group')[0];self.process('/确认提醒 '+row['id'][:8],2,'group','40000','20000')
        value=self.route('group');value.pop('selfId');value.update(allowedUsers=['30000'],expectedRevision=2);server.qq_rpc(dict(action='save',route=value));self.assertEqual(self.rows('group')[0]['state'],'cancelled')
    def test_preview_does_not_create_and_save_uses_exact_previewed_due(self):
        self.enable();before=len(self.sends());preview=self.rpc('reminder-preview',when='10分钟后',sender='20000',text='检查报告',kind='reminder');self.assertFalse(self.rows());self.assertEqual(len(self.sends()),before)
        result=self.rpc('reminder-save',reminderId='',requestId='a-request',sender='20000',text=preview['text'],due=preview['due'],kind='reminder')
        self.assertEqual(result['items'][0]['due'],preview['due']);self.assertEqual(result['items'][0]['state'],'scheduled')
    def test_phone_creation_idempotency_does_not_duplicate_or_resurrect_cancelled(self):
        self.enable();body=dict(reminderId='',requestId='one-request',sender='20000',text='检查',due=self.f.clock.return_value+600,kind='reminder')
        first=self.rpc('reminder-save',**body)['items'][0];self.rpc('reminder-save',**body);self.assertEqual(len(self.rows()),1)
        self.rpc('reminder-cancel',first);self.rpc('reminder-save',**body);self.assertEqual(self.rows()[0]['state'],'cancelled')
    def test_phone_edit_is_revision_guarded_and_cannot_move_owner(self):
        row=self.schedule();due=row['due']+600
        saved=self.rpc('reminder-save',row,requestId='edit',sender='20000',text='改后的事项',due=due,kind='followup')['items'][0]
        self.assertEqual(saved['body'],'改后的事项');self.assertEqual(saved['due'],due)
        self.assertIn('reminderError',self.rpc('reminder-cancel',row))
        self.assertIn('reminderError',self.rpc('reminder-save',saved,requestId='other',sender='30000',text='别人的事项',due=due,kind='reminder'))
    def test_reschedule_during_login_does_not_send_original_time(self):
        row=self.schedule();self.f.clock.return_value=row['due'];self.f.mock_api.reset_mock()
        def api(action,*args):
            self.rpc('reminder-save',row,requestId='edit',sender='20000',text='更新后',due=row['due']+600,kind='reminder');return dict(user_id=10000)
        self.f.mock_api.side_effect=api;server.qq_reminder_tick();self.assertFalse(self.sends());self.assertEqual(self.rows()[0]['state'],'scheduled')
    def test_confirmed_reminder_suppresses_random_contact_near_due(self):
        self.enable(proactive=dict(enabled=True,min=1,max=2,start=0,end=23,limit=10,maxUnanswered=2,focus='',groupConsent=False));self.confirm(self.draft())
        with server.db() as c:
            c.execute('UPDATE im_qq_outreach SET next_due=0 WHERE route=?',('route',));state=server.qq_proactive_status(c,self.route(),self.f.clock.return_value)
        self.assertIn('临近已确认提醒',state['reason'])
    def test_contact_quiet_pause_does_not_override_explicit_confirmed_time(self):
        row=self.schedule()
        with server.db() as c:c.execute('INSERT INTO im_qq_contact_pause VALUES(?,?,?)',('route',row['due']+3600,'休息'))
        self.f.mock_api.reset_mock();self.f.clock.return_value=row['due'];server.qq_reminder_tick();self.assertEqual(len(self.sends()),1)
    def test_clear_chat_retains_reminders_and_delete_binding_removes_them(self):
        self.schedule();server.qq_rpc(dict(action='clear-history',id='route',revision=2));self.assertEqual(self.rows()[0]['state'],'scheduled')
        server.qq_rpc(dict(action='delete',id='route',revision=3,deleteStickerLibrary=True))
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_qq_reminders').fetchone()[0],0)
    def test_secret_body_capacity_and_incomplete_phone_input_are_rejected(self):
        self.enable();due=self.f.clock.return_value+600
        self.assertIn('reminderError',self.rpc('reminder-save',reminderId='',requestId='secret',sender='20000',text='我的密码是 Secret12345678',due=due,kind='reminder'))
        self.assertIn('reminderError',self.rpc('reminder-preview',when='晚点',sender='20000',text='检查',kind='reminder'))
        with server.db() as c:
            for i in range(50):server.qq_reminder_create(c,self.route(),'20000','事项'+str(i),due,'reminder','test:'+str(i))
            with self.assertRaises(ValueError):server.qq_reminder_create(c,self.route(),'20000','第51个',due,'reminder','test:51')
    def test_invalid_send_ack_is_unknown_and_cannot_be_cancelled_as_unsent(self):
        row=self.schedule();self.f.clock.return_value=row['due'];self.f.mock_api.side_effect=lambda action,*args:dict(user_id=10000) if action=='get_login_info' else dict(message_id='not-a-valid-id')
        server.qq_reminder_tick();item=self.rows()[0];self.assertEqual(item['state'],'unknown');self.assertIn('reminderError',self.rpc('reminder-cancel',item))
    def test_confirm_draft_from_phone_uses_recorded_time_and_no_model(self):
        self.enable();row=self.draft();result=self.rpc('reminder-confirm',row);self.assertEqual(result['items'][0]['state'],'scheduled');self.assertEqual(result['items'][0]['due'],row['due']);self.f.mock_gen.assert_not_called()
    def test_longchat_features_still_exist_in_new_status(self):
        state=server.qq_state();self.assertEqual(state['qqRemindersVersion'],2);self.assertEqual(state['qqContextVersion'],1);self.assertEqual(state['qqMemoryVersion'],1)
        self.assertIn('contextStatus',state['routes'][0]);self.assertIn('memoryStatus',state['routes'][0])
    def test_ambiguous_twelve_oclock_and_extra_minute_digits_need_clarification(self):
        for text in ('明天晚上十二点 检查','明天上午12点 检查','明天18:300 检查'):
            with self.assertRaises(ValueError):server.qq_reminder_parse_time(text,self.f.clock.return_value)
    def test_reminder_state_reference_is_person_scoped_and_fresh(self):
        row=self.schedule()
        with server.db() as c:
            ref=server.qq_reminder_reference(c,self.route(),'20000')
        self.assertIn('已确认，等待到时',ref);self.rpc('reminder-cancel',row)
        with server.db() as c:self.assertIn('已取消',server.qq_reminder_reference(c,self.route(),'20000'))
        group=self.f.route('group','40000','group');group['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=group));self.enable('group')
        self.process('/提醒 10分钟后 甲的私有事项',3,'group','40000','20000')
        with server.db() as c:self.assertFalse(server.qq_reminder_reference(c,self.route('group'),'30000'))
    def test_cancel_discards_model_reply_based_on_old_reminder_state(self):
        row=self.schedule();self.f.mock_api.reset_mock()
        with server.db() as c:epoch=server.qq_memory_epoch(c,'route')
        reply=server.QqReply('提醒仍然安排着');reply.memory_epoch=epoch
        def generate(*args):self.rpc('reminder-cancel',row);return reply,[]
        self.f.mock_gen.side_effect=generate;self.process('我的提醒还在吗',3)
        self.assertFalse(self.sends());self.assertEqual(self.f.events()[-1]['state'],'queued')
    def test_invalid_preview_has_readable_error_without_creating_any_record(self):
        self.enable();response=self.rpc('reminder-preview',when='晚点',sender='20000',text='检查',kind='reminder')
        self.assertIn('请写清时间',response['reminderError']);self.assertFalse(self.rows());self.assertFalse(response['messageSent']);self.f.mock_gen.assert_not_called()
    def test_due_literal_cq_text_cannot_create_a_protocol_operation(self):
        self.enable();row=self.confirm(self.draft('/提醒 10分钟后 [CQ:at,qq=all]'))
        self.f.mock_api.reset_mock();self.f.clock.return_value=row['due'];server.qq_reminder_tick()
        segments=self.sends()[0].args[1]['message'];self.assertEqual(len(segments),1);self.assertEqual(segments[0]['type'],'text');self.assertIn('[CQ:at,qq=all]',segments[0]['data']['text'])
    def test_rollback_cancels_pending_reminders_without_sending_any_message(self):
        self.schedule();before=len(self.sends());spec=importlib.util.spec_from_file_location('reminder_rollback',Path(__file__).with_name('update-proactive.py'));updater=importlib.util.module_from_spec(spec);spec.loader.exec_module(updater)
        updater.cancel_qq_proactive_before_rollback(Path(server.DB));self.assertEqual(self.rows()[0]['state'],'cancelled');self.assertEqual(len(self.sends()),before)
    def test_phone_cannot_save_to_unlisted_sender_or_a_different_route(self):
        self.enable();due=self.f.clock.return_value+600
        body=dict(reminderId='',requestId='out-of-scope',sender='30000',text='检查',due=due,kind='reminder')
        self.assertIn('reminderError',self.rpc('reminder-save',**body));self.assertIn('reminderError',server.qq_rpc(dict(action='reminder-save',routeId='missing',revision=2,**body)));self.assertFalse(self.rows())



class CloudTestClockIsolationTests(unittest.TestCase):
    def run_case_at(self,case,stamp):
        with patch.object(server,'DB',server.DB),patch.object(server.time,'time',return_value=stamp):
            result=unittest.TestResult();case.run(result)
            self.assertEqual(result.errors,[],"Nested isolated fixture raised an error")
            self.assertEqual(result.failures,[],"Nested isolated fixture failed")
            self.assertEqual(result.testsRun,1)
            self.assertEqual(server.time.time(),stamp,"Fixture clock did not restore the caller clock")
    def test_citation_roundtrip_is_independent_of_midnight_and_quiet_hour_wall_clocks(self):
        for hour in (0,23):
            with self.subTest(hour=hour):
                stamp=server.dt.datetime(2026,10,26,hour,30,tzinfo=server.TZ).timestamp()
                self.run_case_at(CloudKnowledgeTests('test_saved_citations_flow_back_through_inbox_and_old_database_rows_survive'),stamp)
    def test_production_quiet_hour_filter_is_still_covered_by_its_own_clock_test(self):
        stamp=server.dt.datetime(2026,10,26,23,30,tzinfo=server.TZ).timestamp()
        # ProactiveTests owns its clock; its tearDown uses patch.stopall(), so retain the caller explicitly.
        original=server.time.time
        try:
            server.time.time=lambda:stamp
            with patch.object(server,'DB',server.DB):
                result=unittest.TestResult();ProactiveTests('test_quiet_hours_rechecked_after_generation').run(result)
            self.assertEqual(result.errors,[]);self.assertEqual(result.failures,[]);self.assertEqual(result.testsRun,1)
        finally:server.time.time=original



class QqQuickReminderTests(unittest.TestCase):
    def setUp(self):self.base=QqReminderTests();self.base.setUp();self.base.enable()
    def tearDown(self):self.base.tearDown()
    def row(self,body):return next(r for r in self.base.rows() if r['body']==body)
    def create_two(self):
        self.base.process('/提醒 10分钟后 第一件事',1);self.base.f.clock.return_value+=1;self.base.process('/提醒 20分钟后 第二件事',2)
    def view(self):
        with server.db() as c:return dict(c.execute('SELECT * FROM im_qq_reminder_views WHERE route=? AND sender=?',('route','20000')).fetchone())
    def test_single_draft_can_be_confirmed_by_one_short_reply(self):
        self.base.draft();self.base.process('确认',2)
        self.assertEqual(self.base.rows()[0]['state'],'scheduled');self.base.f.mock_gen.assert_not_called();self.assertIn('已安排',self.base.f.events()[-1]['reply'])
    def test_two_drafts_require_selection_instead_of_guessing_on_bare_confirm(self):
        self.create_two();self.base.process('确认',3)
        self.assertTrue(all(r['state']=='draft' for r in self.base.rows()));self.assertIn('多条',self.base.f.events()[-1]['reply'])
        self.base.process('确认第2条',4);self.assertEqual(self.row('第二件事')['state'],'scheduled');self.assertEqual(self.row('第一件事')['state'],'draft')
    def test_short_cancel_only_affects_the_selected_displayed_draft(self):
        self.create_two();self.base.process('取消2',3)
        self.assertEqual(self.row('第二件事')['state'],'cancelled');self.assertEqual(self.row('第一件事')['state'],'draft')
        self.base.process('确认',4);self.assertEqual(self.row('第一件事')['state'],'scheduled')
    def test_plain_confirmation_without_queue_remains_ordinary_chat(self):
        self.base.process('确认');self.assertFalse(self.base.rows());self.base.f.mock_gen.assert_called_once()
    def test_intervening_chat_does_not_turn_a_normal_confirmation_into_scheduling(self):
        self.base.draft();self.base.process('换个话题聊一下',2);self.base.process('确认',3)
        self.assertEqual(self.base.rows()[0]['state'],'draft');self.assertEqual(self.base.f.mock_gen.call_count,2)
    def test_phone_cancellation_does_not_shift_old_display_number_to_a_different_item(self):
        self.create_two();first=self.row('第一件事');self.base.rpc('reminder-cancel',first)
        self.base.process('确认1',3);self.assertEqual(self.row('第二件事')['state'],'draft');self.assertIn('已变化',self.base.f.events()[-1]['reply'])
    def test_unsent_or_uncertain_queue_is_not_a_quick_confirmation_source(self):
        self.base.draft()
        with server.db() as c:c.execute("UPDATE im_events SET state='unknown',sent_id='' WHERE key=?",(self.view()['source_event'],))
        self.base.process('确认1',2);self.assertEqual(self.base.rows()[0]['state'],'draft');self.assertIn('未确认送达',self.base.f.events()[-1]['reply'])
    def test_expired_queue_does_not_schedule_any_item(self):
        self.base.draft('/提醒 20分钟后 检查');self.base.f.clock.return_value+=601;self.base.process('确认1',2)
        self.assertEqual(self.base.rows()[0]['state'],'expired');self.assertIn('队列已失效',self.base.f.events()[-1]['reply'])
    def test_snapshot_persists_across_restart_and_repeated_confirm_does_not_duplicate(self):
        self.base.draft();server.init();self.base.process('确认',2);self.base.process('确认1',3)
        self.assertEqual(len(self.base.rows()),1);self.assertEqual(self.base.rows()[0]['state'],'scheduled')
    def test_short_commands_bypass_merge_delay(self):
        self.base.enable(turns=dict(mergeSeconds=30,judgeEnabled=True,multiSend=True,maxParts=3,gapSeconds=1))
        self.base.draft();self.base.process('确认',2);self.assertEqual(self.base.rows()[0]['state'],'scheduled');self.base.f.mock_gen.assert_not_called()
    def test_another_member_cannot_use_someone_elses_queue(self):
        f=self.base.f;value=f.route('group','40000','group');value['allowedUsers']=['20000','30000'];server.qq_rpc(dict(action='save',route=value));self.base.enable('group')
        self.base.process('/提醒 10分钟后 甲的事',1,'group','40000','20000');self.base.process('确认1',2,'group','40000','30000')
        self.assertEqual(self.base.rows('group')[0]['state'],'draft');self.assertIn('队列已失效',f.events()[-1]['reply'])
    def test_single_cancel_and_fresh_queue_listing_are_simple_application_commands(self):
        self.base.draft();self.base.process('/待确认',2);self.assertIn('1.',self.base.f.events()[-1]['reply']);self.base.process('取消',3)
        self.assertEqual(self.base.rows()[0]['state'],'cancelled');self.base.f.mock_gen.assert_not_called()
    def test_out_of_range_index_cannot_confirm_a_hidden_record(self):
        self.base.draft();self.base.process('确认9',2);self.assertEqual(self.base.rows()[0]['state'],'draft');self.assertIn('不在',self.base.f.events()[-1]['reply'])
    def test_pending_queue_is_bounded_and_never_truncates_a_displayed_body(self):
        with server.db() as c:
            for i in range(12):server.qq_reminder_create(c,self.base.route(),'20000',str(i)+'完整原话'*60,server.time.time()+600+i,'reminder','fixture:'+str(i))
        self.base.process('/待确认');view=json.loads(self.view()['items']);self.assertLessEqual(len(view),8);self.assertLess(len(server._ku(self.base.f.events()[-1]['reply'])),1800)
        with server.db() as c:
            for ref in view:self.assertIn(c.execute('SELECT body FROM im_qq_reminders WHERE id=?',(ref['id'],)).fetchone()[0],self.base.f.events()[-1]['reply'])
    def test_intervening_automatic_reminder_is_not_mistaken_for_confirmation_of_queue(self):
        self.base.draft()
        with server.db() as c:c.execute("INSERT INTO im_events(key,route,revision,sender,text,state,created,sent_id,job_type) VALUES('automatic','route',2,'20000','到时了','sent',?,'999','reminder')",(server.time.time(),))
        self.base.process('确认',2);self.assertEqual(self.base.rows()[0]['state'],'draft');self.base.f.mock_gen.assert_called_once()


class PythonWorkshopTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp()
        self.program=dict(title='绘图',code="print('hello')")
    def tearDown(self):self.f.tearDown()
    def configure(self):
        current=server.qq_state()['routes'][0];p=copy.deepcopy(self.f.value);p.update(expectedRevision=current['revision'],pythonWorkshop=True);server.qq_rpc(dict(action='save',route=p))
        return server.qq_state()['routes'][0]['revision']
    def enqueue(self,qq=False):
        with server.db() as c:
            if qq:
                revision=self.configure();return server.ws_enqueue(c,self.program,source='qq',route='route',revision=revision,sender='20000')
            return server.ws_enqueue(c,self.program)
    def pair(self):
        code=server.ws_owner_rpc(dict(action='pair-code'))['code'];return server.ws_worker_rpc(dict(action='pair',code=code),'')
    def claim(self,worker='android'):
        self.f.clock.return_value+=36
        with server.db() as c:return server.ws_claim(c,worker)
    def result(self,job,ok=True):
        import base64
        return dict(id=job['id'],claim=job['claim'],result=dict(ok=ok,files=[dict(name='test.csv',data=base64.b64encode(b'x,y\n1,2\n').decode())],error='test-failure'))
    def test_default_off_and_boolean_validation(self):
        self.assertFalse(self.f.value.get('pythonWorkshop',False))
        p=copy.deepcopy(self.f.value);p['pythonWorkshop']='yes'
        with self.assertRaises(AssertionError):server.qq_validate_route(p)
    def test_marker_json_handles_nested_brackets_and_is_removed(self):
        program=dict(title='test',code='a=[[1,2]]\nprint(a)')
        value=dict(choices=[dict(message=dict(content='我来试试\n[[python:'+json.dumps(program)+']]'),finish_reason='stop')])
        cleaned,p=server.ws_extract(value,True);self.assertEqual(p,program);self.assertEqual(cleaned['choices'][0]['message']['content'],'我来试试')
        with self.assertRaises(AssertionError):server.ws_extract(value,False)
    def test_marker_rejects_extra_keys_and_trailing_requests(self):
        for text in ['[[python:{"title":"x","code":"x","url":"https://example.com"}]]','[[python:{"title":"x","code":"x"}]]more']:
            with self.assertRaises(AssertionError):server.ws_extract(dict(choices=[dict(message=dict(content=text))]),True)
    def test_pair_code_is_one_use_and_worker_scope_is_narrow(self):
        code=server.ws_owner_rpc(dict(action='pair-code'))['code'];w=server.ws_worker_rpc(dict(action='pair',code=code),'')
        with self.assertRaises(AssertionError):server.ws_worker_rpc(dict(action='pair',code=code),'')
        with self.assertRaises(ValueError):server.ws_worker_rpc(dict(action='artifact'), 'Bearer '+w['token'])
        self.assertNotIn('token',str(server.ws_owner_rpc(dict(action='list'))))
    def test_expired_pair_code_and_invalid_worker_are_denied(self):
        code=server.ws_owner_rpc(dict(action='pair-code'))['code'];self.f.clock.return_value+=301
        with self.assertRaises(AssertionError):server.ws_worker_rpc(dict(action='pair',code=code),'')
        with self.assertRaises(AssertionError):server.ws_worker_rpc(dict(action='claim'),'Bearer '+'x'*48)
    def test_pc_online_defers_phone_and_worker_disable_releases_priority(self):
        self.enqueue();w=self.pair()
        with server.db() as c:self.assertEqual(server.ws_claim(c,'android')['reason'],'host-online')
        server.ws_owner_rpc(dict(action='worker-disable',id=w['id']));job=self.claim()['job'];self.assertIsNotNone(job)
    def test_host_and_phone_cannot_both_claim_same_job(self):
        self.enqueue();first=self.claim('host-test')['job'];self.assertIsNotNone(first)
        with server.db() as c:self.assertIsNone(server.ws_claim(c,'android')['job'])
    def test_claim_timeout_is_unknown_without_automatic_fallback(self):
        self.enqueue();job=self.claim('host-test')['job'];self.f.clock.return_value+=241
        with server.db() as c:
            self.assertIsNone(server.ws_claim(c,'android')['job']);self.assertEqual(c.execute('SELECT state FROM ws_jobs WHERE id=?',(job['id'],)).fetchone()[0],'unknown')
    def test_complete_is_idempotent_and_sha_is_computed_from_bytes(self):
        identity=self.enqueue();job=self.claim()['job'];p=self.result(job)
        with server.db() as c:
            self.assertTrue(server.ws_complete(c,p,'android')['accepted']);self.assertTrue(server.ws_complete(c,p,'android')['duplicate'])
            files=c.execute('SELECT * FROM ws_files WHERE job=?',(identity,)).fetchall();self.assertEqual(len(files),1);self.assertEqual(files[0]['sha256'],hashlib.sha256(b'x,y\n1,2\n').hexdigest())
    def test_wrong_claim_and_wrong_worker_cannot_submit(self):
        self.enqueue();job=self.claim()['job'];p=self.result(job)
        with server.db() as c:
            with self.assertRaises(AssertionError):server.ws_complete(c,dict(p,claim='wrong'),'android')
            with self.assertRaises(AssertionError):server.ws_complete(c,p,'other-worker')
    def test_cancelled_job_rejects_late_result(self):
        identity=self.enqueue();job=self.claim()['job'];server.ws_owner_rpc(dict(action='cancel',id=identity))
        with server.db() as c:self.assertFalse(server.ws_complete(c,self.result(job),'android')['accepted'])
    def test_pausing_binding_cancels_queued_task_before_claim(self):
        identity=self.enqueue(True);row=server.qq_state()['routes'][0];server.qq_rpc(dict(action='pause',id='route',revision=row['revision']))
        with server.db() as c:
            self.assertIsNone(server.ws_claim(c,'android')['job']);self.assertEqual(c.execute('SELECT state FROM ws_jobs WHERE id=?',(identity,)).fetchone()[0],'cancelled')
    def test_changed_binding_rejects_running_result(self):
        self.enqueue(True);job=self.claim()['job'];row=server.qq_state()['routes'][0];server.qq_rpc(dict(action='pause',id='route',revision=row['revision']))
        with server.db() as c:self.assertFalse(server.ws_complete(c,self.result(job),'android')['accepted'])
    def test_output_paths_scripts_invalid_images_and_oversize_are_rejected(self):
        import base64
        for name,data in [('../test.csv',b'x'),('test.exe',b'x'),('test.svg',b'<svg/>'),('test.png',b'wrong'),('large.csv',b'x'*(512*1024+1)),('CON.txt',b'x')]:
            with self.assertRaises(AssertionError):server.ws_files_validate([dict(name=name,data=base64.b64encode(data).decode())])
    def test_program_size_and_unknown_fields_are_rejected(self):
        for value in [dict(title='x',code='x'*16001),dict(title='x',code='x',path='C:/private')]:
            with self.assertRaises(AssertionError):server.ws_validate_program(value)
    def test_queue_identity_deduplicates_same_qq_event(self):
        with server.db() as c:
            a=server.ws_enqueue(c,self.program,identity='same-event');b=server.ws_enqueue(c,self.program,identity='same-event');self.assertEqual(a,b);self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],1)
    def test_qq_ack_queues_program_and_no_server_execution_occurs(self):
        self.configure();answer=server.QqReply('我来绘图');answer.workshop=self.program;self.f.mock_gen.return_value=(answer,[])
        self.f.receive();server.qq_tick()
        state=server.ws_owner_rpc(dict(action='list'));self.assertEqual(len(state['jobs']),1);self.assertEqual(state['jobs'][0]['state'],'queued');self.assertEqual(state['jobs'][0]['source'],'qq')
    def test_delivery_intent_is_not_repeated_after_unknown(self):
        identity=self.enqueue(True);job=self.claim()['job']
        with server.db() as c:server.ws_complete(c,self.result(job),'android')
        self.f.mock_api.side_effect=lambda action,body,config:dict(user_id=10000) if action=='get_login_info' else (_ for _ in ()).throw(TimeoutError())
        server.ws_delivery_tick();server.ws_delivery_tick()
        self.assertEqual(sum(x.args[0]=='upload_private_file' for x in self.f.mock_api.call_args_list),1)
        with server.db() as c:self.assertEqual(c.execute('SELECT delivery FROM ws_files WHERE job=?',(identity,)).fetchone()[0],'unknown')


    def test_phone_submission_id_deduplicates_generation_and_quota(self):
        identity=str(server.uuid.uuid4());body=dict(action='create',id=identity,prompt='绘制折线图')
        with patch.object(server.threading,'Thread') as thread:
            a=server.ws_owner_rpc(body);b=server.ws_owner_rpc(body)
            self.assertEqual(a['id'],b['id']);self.assertTrue(b['duplicate']);self.assertEqual(thread.call_count,1)
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM ws_daily').fetchone()[0],1)
    def test_failed_program_gets_one_qq_notice(self):
        identity=self.enqueue(True);job=self.claim()['job']
        with server.db() as c:server.ws_complete(c,self.result(job,False),'android')
        server.ws_delivery_tick();server.ws_delivery_tick()
        self.assertEqual(sum(x.args[0]=='send_private_msg' for x in self.f.mock_api.call_args_list),1)
        with server.db() as c:self.assertEqual(c.execute('SELECT state FROM ws_notices WHERE job=?',(identity,)).fetchone()[0],'sent')
    def test_reusable_programs_stay_with_original_user(self):
        identity=self.enqueue(True)
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(identity,))
            self.assertIn('hello',server.ws_reference(c,dict(id='route'),'20000'))
            self.assertEqual(server.ws_reference(c,dict(id='route'),'30000'),'')
    def test_proxy_plan_only_changes_workshop_prefix_and_is_idempotent(self):
        spec=importlib.util.spec_from_file_location('ws_updater',Path(__file__).with_name('update-proactive.py'));module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
        original='server {\n    location /cloud/ {\n        client_max_body_size 256k;\n        proxy_pass http://127.0.0.1:8090;\n    }\n}\n'
        updated=module.workshop_nginx_plan(original)
        self.assertIn('client_max_body_size 256k;',updated);self.assertEqual(updated.count('client_max_body_size 13m;'),1);self.assertEqual(updated,module.workshop_nginx_plan(updated))
        with self.assertRaises(RuntimeError):module.workshop_nginx_plan(original.replace('127.0.0.1:8090','127.0.0.1:9999'))



class ConnectionOutreachTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def pair(self,kind='host'):
        code=server.ws_owner_rpc(dict(action='pair-code',kind=kind))['code']
        return server.ws_worker_rpc(dict(action='pair',code=code),'')
    def worker(self,w,action,**p):return server.ws_worker_rpc(dict(action=action,**p),'Bearer '+w['token'])
    def test_old_worker_migrates_as_host_and_repeated_init_preserves_it(self):
        w=self.pair();server.init();server.init()
        state=server.ws_owner_rpc(dict(action='list'));self.assertEqual(state['workers'][0]['kind'],'host');self.worker(w,'ping')
    def test_rollback_retains_host_pair_and_restores_old_insert_contract(self):
        a=self.pair();b=self.pair('private')
        spec=importlib.util.spec_from_file_location('connection_rollback',Path(__file__).with_name('update-proactive.py'));module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
        module.restore_legacy_workshop_shape(server.DB)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT enabled FROM ws_workers WHERE id=?',(a['id'],)).fetchone()[0],1)
            self.assertEqual(c.execute('SELECT enabled FROM ws_workers WHERE id=?',(b['id'],)).fetchone()[0],0)
            c.execute("INSERT INTO ws_workers VALUES('legacy','hash',1,0,'legacy')");c.execute("INSERT INTO ws_pairs VALUES('code',100)")
        server.init();self.worker(a,'ping')
    def test_kinds_pair_independently_and_repair_only_replaces_same_kind(self):
        a=self.pair();b=self.pair('private');self.worker(a,'ping');self.worker(b,'ping');self.pair('private');self.worker(a,'ping')
        with self.assertRaises(AssertionError):self.worker(b,'ping')
    def test_wrong_computer_pair_attempt_does_not_consume_code_or_replace_worker(self):
        code=server.ws_owner_rpc(dict(action='pair-code',kind='private'))['code']
        with self.assertRaises(AssertionError):server.ws_worker_rpc(dict(action='pair',code=code,expectedKind='host'),'')
        w=server.ws_worker_rpc(dict(action='pair',code=code,expectedKind='private'),'');self.worker(w,'ping')
    def test_update_drain_finishes_running_job_and_prevents_new_claims(self):
        w=self.pair()
        with server.db() as c:identity=server.ws_enqueue(c,dict(title='x',code='print(1)'))
        job=self.worker(w,'claim')['job'];self.assertIsNotNone(job)
        r=self.worker(w,'drain',enabled=True);self.assertEqual(r['activeJobs'],1);self.assertTrue(r['draining'])
        with server.db() as c:server.ws_enqueue(c,dict(title='y',code='print(2)'))
        self.assertIsNone(self.worker(w,'claim')['job']);self.assertIsNone(self.worker(w,'connection-claim')['request'])
        self.worker(w,'result',id=job['id'],claim=job['claim'],result=dict(ok=False,files=[],error='test'))
        self.assertEqual(self.worker(w,'drain',enabled=True)['activeJobs'],0)
        self.worker(w,'drain',enabled=False);self.assertIsNotNone(self.worker(w,'claim')['job'])
    def test_private_control_receiver_cannot_claim_python_or_block_android(self):
        w=self.pair('private')
        with server.db() as c:server.ws_enqueue(c,dict(title='x',code='print(1)'))
        self.assertIsNone(self.worker(w,'claim')['job']);self.f.clock.return_value+=36
        self.assertIsNotNone(server.ws_owner_rpc(dict(action='phone-claim'))['job'])
    def test_reconnect_deduplicates_and_routes_to_exact_environment(self):
        a=self.pair();b=self.pair('private');identity=str(server.uuid.uuid4())
        r=server.ws_owner_rpc(dict(action='connection-request',id=identity,target='private'))
        self.assertEqual(r['requestId'],identity)
        other=server.ws_owner_rpc(dict(action='connection-request',id=str(server.uuid.uuid4()),target='private'))
        self.assertEqual(other['requestId'],identity);self.assertTrue(other['coalesced'])
        self.assertIsNone(self.worker(a,'connection-claim')['request'])
        claim=self.worker(b,'connection-claim',connectionVersion=1)['request'];self.assertEqual(claim['id'],identity)
        with self.assertRaises(AssertionError):self.worker(a,'connection-result',id=identity,claim=claim['claim'],result={})
        result=dict(schema='kivotos-connection-local-v1',environment='private',networkOnly=True,taskResubmitted=False,reason='local-reconnect-submitted')
        self.assertTrue(self.worker(b,'connection-result',id=identity,claim=claim['claim'],result=result)['accepted'])
        self.assertTrue(self.worker(b,'connection-result',id=identity,claim=claim['claim'],result=result)['duplicate'])
        self.assertIsNone(self.worker(b,'connection-claim')['request'])
    def test_lost_request_is_unknown_not_automatically_reexecuted(self):
        w=self.pair();identity=str(server.uuid.uuid4());server.ws_owner_rpc(dict(action='connection-request',id=identity,target='host'))
        self.worker(w,'connection-claim');self.f.clock.return_value+=91
        self.assertIsNone(self.worker(w,'connection-claim')['request']);self.assertEqual(server.ws_owner_rpc(dict(action='connection-status'))['requests'][0]['state'],'unknown')
    def test_queued_request_expires_and_worker_cannot_call_owner_actions(self):
        w=self.pair();server.ws_owner_rpc(dict(action='connection-request',id=str(server.uuid.uuid4()),target='host'));self.f.clock.return_value+=601
        self.assertIsNone(self.worker(w,'connection-claim')['request'])
        for action in ('connection-request','connection-status','pair-code','account-balance'):
            with self.assertRaises(ValueError):self.worker(w,action)
    def test_arbitrary_targets_and_commands_are_rejected(self):
        for kind in ('shell','HOST','http://remote'):
            with self.assertRaises(AssertionError):server.ws_owner_rpc(dict(action='connection-request',id=str(server.uuid.uuid4()),target=kind))
    def test_status_reads_preserve_random_schedule_and_do_not_spend_quota(self):
        value=copy.deepcopy(self.f.value);value.update(expectedRevision=1,proactive=dict(enabled=True,min=5,max=30,start=0,end=23,limit=20,maxUnanswered=8,focus='',groupConsent=False))
        server.qq_rpc(dict(action='save',route=value));a=server.qq_state()['routes'][0]['proactiveStatus'];b=server.qq_state()['routes'][0]['proactiveStatus']
        self.assertEqual(a,b);self.assertEqual(a['remainingAttempts'],20);self.assertEqual(a['totalRemainingAttempts'],50)
        self.assertEqual(a['effectiveRemainingAttempts'],20);self.assertGreater(a['nextCheckAt'],server.time.time());self.f.mock_gen.assert_not_called()
    def test_proactive_quota_is_minimum_of_its_own_and_shared_budget(self):
        value=copy.deepcopy(self.f.value);value.update(expectedRevision=1,proactive=dict(enabled=True,min=5,max=30,start=0,end=23,limit=20,maxUnanswered=8,focus='',groupConsent=False));server.qq_rpc(dict(action='save',route=value))
        day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        with server.db() as c:c.execute('INSERT INTO im_daily VALUES(?,?,?)',('route',day,48));c.execute('INSERT INTO im_qq_outreach_daily VALUES(?,?,?)',('route',day,7))
        a=server.qq_state()['routes'][0]['proactiveStatus'];self.assertEqual(a['remainingAttempts'],13);self.assertEqual(a['effectiveRemainingAttempts'],2)
    def test_balance_is_read_only_validated_cached_and_never_returns_key(self):
        from unittest.mock import MagicMock
        response=MagicMock();response.__enter__.return_value.read.return_value=json.dumps(dict(is_available=True,balance_infos=[dict(currency='CNY',total_balance='12.34',granted_balance='0',topped_up_balance='12.34')])).encode()
        opener=MagicMock();opener.open.return_value=response
        with patch.dict(os.environ,DEEPSEEK_API_KEY='fake-test-key'),patch.object(server,'BALANCE_CACHE',None),patch.object(server.urllib.request,'build_opener',return_value=opener),patch.object(server,'post') as inference:
            a=server.qq_rpc(dict(action='account-balance'));b=server.qq_rpc(dict(action='account-balance'))
        self.assertEqual(a['balances'][0]['total_balance'],'12.34');self.assertTrue(b['cached']);self.assertEqual(opener.open.call_count,1);inference.assert_not_called();self.assertNotIn('fake-test-key',str(a))

class NativePythonSelectionTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp();self.f.gen.stop()
    def tearDown(self):self.f.tearDown()
    def response(self,**override):
        value=dict(choices=[dict(finish_reason='tool_calls',message=dict(content=None,tool_calls=[dict(id='call1',type='function',function=dict(name='python_workshop',arguments=json.dumps(dict(title='正弦图',code='print(1)'))))]))]);value['choices'][0].update(override);return value
    def generate(self,text,enabled=True,response=None):
        route=copy.deepcopy(self.f.value);route['pythonWorkshop']=enabled
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=json.dumps(response or self.response()).encode()) as post:
            result=server.qq_generate(route,[],text,'20000')
        return result,json.loads(post.call_args.args[1])
    def test_explicit_user_request_forces_real_function_and_queues_program_ack(self):
        (reply,_),payload=self.generate('请用临时 Python工具绘制正弦曲线')
        self.assertEqual(payload['tool_choice']['function']['name'],'python_workshop');self.assertEqual(reply.workshop['title'],'正弦图');self.assertIn('python_workshop',str(payload['tools']));self.assertNotIn('print(1)',str(reply))
    def test_ordinary_chat_uses_auto_selection_and_can_return_text(self):
        (reply,_),payload=self.generate('今天开心吗',response=dict(choices=[dict(finish_reason='stop',message=dict(content='开心呀'))]))
        self.assertEqual(payload['tool_choice'],'auto');self.assertIsNone(reply.workshop);self.assertEqual(str(reply),'开心呀')
    def test_disabled_binding_gets_no_tool_and_cannot_smuggle_a_call(self):
        (_, _),payload=self.generate('你好',enabled=False,response=dict(choices=[dict(finish_reason='stop',message=dict(content='你好'))]));self.assertNotIn('tools',payload)
        with self.assertRaises(AssertionError):self.generate('画图',enabled=False)
    def test_explicit_refusal_or_truncated_function_is_not_delivered_as_completion(self):
        with self.assertRaises(ValueError):self.generate('用临时Python工具绘图',response=dict(choices=[dict(finish_reason='stop',message=dict(content='我没有工具'))]))
        with self.assertRaises(AssertionError):self.generate('画图',response=self.response(finish_reason='length'))
    def test_wrong_or_multiple_functions_are_not_executed(self):
        r=self.response();r['choices'][0]['message']['tool_calls'][0]['function']['name']='system_run'
        with self.assertRaises(AssertionError):server.ws_extract(r,True)
        r=self.response();r['choices'][0]['message']['tool_calls']*=2
        with self.assertRaises(AssertionError):server.ws_extract(r,True)
    def test_negated_request_does_not_force_python(self):
        self.assertFalse(server.ws_explicit_request('不要用Python工具，告诉我怎么绘图'))


class QqQuickControlTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def route(self):return server.qq_state()['routes'][0]
    def body(self,action,**values):return dict(action=action,routeId='route',revision=self.route()['revision'],requestId=str(server.uuid.uuid4()),**values)
    def stored(self):
        with server.db() as c:return json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])
    def seed(self):
        day=self.route()['controlStatus']['day']
        with server.db() as c:
            c.execute('INSERT INTO im_daily VALUES(?,?,?)',('route',day,48));c.execute('INSERT INTO im_qq_outreach_daily VALUES(?,?,?)',('route',day,7));c.execute('INSERT INTO im_qq_event_daily VALUES(?,?,?)',('route',day,3));c.execute('UPDATE im_qq_outreach SET unanswered=2,next_due=1234567890')
        return day
    def test_python_shortcut_preserves_role_settings_and_only_changes_permission(self):
        before=self.stored();p=self.body('python-permission',enabled=True);result=server.qq_rpc(p);after=self.stored()
        self.assertTrue(after['pythonWorkshop']);self.assertTrue(result['routes'][0]['pythonWorkshop']);self.assertEqual(after['profile'],before['profile'])
        for key in before:
            if key!='expectedRevision':self.assertEqual(after[key],before[key])
        revision=self.route()['revision'];server.qq_rpc(p);self.assertEqual(self.route()['revision'],revision)
    def test_http_control_requires_owner_credential_and_stale_revision_returns_conflict(self):
        import http.client,threading
        listener=server.ThreadingHTTPServer(('127.0.0.1',0),server.Handler);thread=threading.Thread(target=listener.serve_forever,daemon=True);thread.start()
        body=self.body('python-permission',enabled=True)
        try:
            with patch.dict(os.environ,KIVOTOS_TOKEN='owner-test-token'),patch.object(server.Handler,'log_message'):
                def request(token,p):
                    c=http.client.HTTPConnection('127.0.0.1',listener.server_port,timeout=5)
                    # The handler rejects credentials before reading an entity. Avoid an unread
                    # entity causing a Windows TCP reset during this authorization assertion.
                    entity=json.dumps(p) if token=='owner-test-token' else ''
                    try:c.request('POST','/cloud/messaging/manage',entity,{'Authorization':'Bearer '+token,'Content-Type':'application/json'});r=c.getresponse();status=r.status;data=json.loads(r.read());return status,data
                    finally:c.close()
                self.assertEqual(request('worker-or-wrong-token',body)[0],401);self.assertFalse(self.route().get('pythonWorkshop',False))
                code,value=request('owner-test-token',body);self.assertEqual(code,200);self.assertTrue(value['routes'][0]['pythonWorkshop'])
                stale=dict(body,requestId=str(server.uuid.uuid4()),enabled=False);code,value=request('owner-test-token',stale);self.assertEqual(code,409);self.assertEqual(value['code'],'quick-control-rejected');self.assertTrue(self.route()['pythonWorkshop'])
        finally:listener.shutdown();listener.server_close();thread.join(5)
    def test_stale_permission_change_and_extra_settings_are_rejected(self):
        stale=self.body('python-permission',enabled=True);stale['revision']+=1
        with self.assertRaises(AssertionError):server.qq_rpc(stale)
        injected=self.body('python-permission',enabled=True);injected['profile']={'persona':'override'}
        with self.assertRaises(AssertionError):server.qq_rpc(injected)
        self.assertFalse(self.route().get('pythonWorkshop',False))
    def test_missing_permission_gets_application_help_without_model_or_quota_spend(self):
        self.f.receive(segments=[dict(type='text',data=dict(text='请用临时Python工具绘制正弦曲线，并附CSV数据'))]);server.qq_tick()
        self.f.mock_gen.assert_not_called();self.assertIn('开启临时Python',self.f.events()[0]['reply'])
        with server.db() as c:self.assertFalse(c.execute('SELECT * FROM im_daily').fetchone());self.assertFalse(c.execute('SELECT * FROM ws_jobs').fetchone())
    def test_shortcut_then_same_request_reaches_native_tool_queue_end_to_end(self):
        server.qq_rpc(self.body('python-permission',enabled=True));self.f.gen.stop()
        native=dict(choices=[dict(finish_reason='tool_calls',message=dict(content=None,tool_calls=[dict(type='function',function=dict(name='python_workshop',arguments=json.dumps(dict(title='正弦曲线',code='print(1)'))))]))])
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=json.dumps(native).encode()) as post:
            self.f.receive(segments=[dict(type='text',data=dict(text='请用临时Python工具绘制正弦曲线，使用中文标题，再附一份CSV数据。'))]);server.qq_tick()
        self.assertEqual(json.loads(post.call_args.args[1])['tool_choice']['function']['name'],'python_workshop')
        with server.db() as c:
            job=c.execute('SELECT * FROM ws_jobs').fetchone();self.assertEqual(job['state'],'queued');self.assertEqual(job['sender'],'20000');self.assertEqual(job['route'],'route')
        self.assertNotIn('没有工具',self.f.events()[0]['reply'])
    def test_reset_total_only_preserves_other_budgets_schedule_and_conversation(self):
        self.f.receive();day=self.seed();before=self.f.events()
        server.qq_rpc(self.body('quota-reset',scope='total',day=day));s=self.route()
        self.assertEqual(s['attemptsToday'],0);self.assertEqual(s['proactiveStatus']['attemptsToday'],7);self.assertEqual(s['eventStatus']['attemptsToday'],3)
        self.assertEqual(s['proactiveStatus']['unanswered'],2);self.assertEqual(s['proactiveStatus']['nextAt'],1234567890);self.assertEqual(self.f.events(),before)
        self.assertEqual(s['controlStatus']['resets']['total']['previousAttempts'],48)
    def test_duplicate_reset_does_not_erase_new_usage(self):
        day=self.seed();p=self.body('quota-reset',scope='total',day=day);server.qq_rpc(p)
        with server.db() as c:c.execute('UPDATE im_daily SET attempts=2')
        server.qq_rpc(dict(reversed(list(p.items()))));self.assertEqual(self.route()['attemptsToday'],2);self.assertEqual(self.route()['controlStatus']['resets']['total']['resets'],1)
    def test_reset_proactive_and_event_budgets_are_independent(self):
        day=self.seed();server.qq_rpc(self.body('quota-reset',scope='proactive',day=day));self.assertEqual(self.route()['proactiveStatus']['attemptsToday'],0);self.assertEqual(self.route()['attemptsToday'],48)
        server.qq_rpc(self.body('quota-reset',scope='events',day=day));self.assertEqual(self.route()['eventStatus']['remaining'],3);self.assertEqual(self.route()['attemptsToday'],48)
    def test_midnight_or_wrong_scope_cannot_clear_another_budget(self):
        day=self.seed();p=self.body('quota-reset',scope='total',day=day);self.f.clock.return_value+=86400
        with self.assertRaises(AssertionError):server.qq_rpc(p)
        with self.assertRaises(AssertionError):server.qq_rpc(self.body('quota-reset',scope='account-money',day=self.route()['controlStatus']['day']))
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily WHERE day=?',(day,)).fetchone()[0],48)
    def test_reused_operation_id_with_different_payload_is_denied(self):
        day=self.seed();p=self.body('quota-reset',scope='total',day=day);server.qq_rpc(p);p['scope']='events'
        with self.assertRaises(AssertionError):server.qq_rpc(p)
        self.assertEqual(self.route()['eventStatus']['attemptsToday'],3)
    def test_resets_are_isolated_to_one_binding_and_survive_restart(self):
        day=self.seed();value=self.f.route(peer='30000',id='other');value['allowedUsers']=['30000'];server.qq_rpc(dict(action='save',route=value))
        with server.db() as c:c.execute('INSERT INTO im_daily VALUES(?,?,?)',('other',day,40))
        server.qq_rpc(self.body('quota-reset',scope='total',day=day));server.init()
        with server.db() as c:self.assertEqual(c.execute("SELECT attempts FROM im_daily WHERE route='other'").fetchone()[0],40)
        self.assertEqual(self.route()['controlStatus']['resets']['total']['previousAttempts'],48)
    def test_media_shortcut_does_not_enable_proactive_or_replace_profile(self):
        before=self.stored();server.qq_rpc(self.body('event-media-enable'));r=self.route()
        self.assertTrue(r['eventStatus']['enabled']);self.assertTrue(r['eventStatus']['imageEnabled']);self.assertTrue(r['eventStatus']['videoEnabled']);self.assertFalse(r['eventStatus']['proactiveEnabled']);self.assertEqual(self.stored()['profile'],before['profile'])
        self.assertFalse(self.f.events());self.f.mock_gen.assert_not_called()
    def test_public_source_failure_explains_network_without_replacing_image(self):
        video=dict(kind='video',title='公开视频',description='',url='https://www.bilibili.com/video/BV1234567890',cover='https://i0.hdslb.com/bfs/archive/example.jpg',source='B站公开热门')
        with patch.object(server,'qq_discover_public',side_effect=[server.urllib.error.URLError('private diagnostic text'),video]):r=server.qq_check_event_source(dict(action='event-source-check',routeId='route',kind='image'))
        self.assertEqual(r['result']['state'],'unavailable');self.assertNotIn('image',r['result']);self.assertIn('网络不可达',str(r['result']['attempts']));self.assertNotIn('private diagnostic text',str(r))
        with patch.object(server,'qq_discover_public') as fetch:r2=server.qq_check_event_source(dict(action='event-source-check',routeId='route',kind='image'));fetch.assert_not_called();self.assertTrue(r2['cached'])
    def test_source_check_never_calls_model_sends_message_or_consumes_event_budget(self):
        with patch.object(server,'qq_discover_public',side_effect=TimeoutError()),patch.object(server,'post') as model:
            r=server.qq_check_event_source(dict(action='event-source-check',routeId='route',kind='video'))
        self.assertEqual(r['result']['state'],'unavailable');self.assertIn('超时',r['result']['reason']);model.assert_not_called();self.f.mock_api.assert_not_called();self.assertEqual(self.route()['eventStatus']['attemptsToday'],0)
        with self.assertRaises(AssertionError):server.qq_check_event_source(dict(action='event-source-check',routeId='route',kind='https://private'))
    def test_video_share_has_real_cover_and_link_without_claiming_downloaded_video(self):
        self.f.receive();job=self.f.events()[0];material=dict(state='ready',kind='video',title='真实标题',url='https://www.bilibili.com/video/BV1234567890',cover='https://i0.hdslb.com/bfs/archive/example.jpg')
        with server.db() as c:
            c.execute('INSERT INTO im_qq_discoveries VALUES(?,?,?)',(job['key'],'route',json.dumps(material)))
            answer,segments=server.qq_add_discovery(c,job,server.QqReply('来看看'),[dict(type='text',data=dict(text='来看看'))])
        self.assertIn(material['url'],str(answer));self.assertTrue(any(p['type']=='image' and p['data']['file']==material['cover'] for p in segments));self.assertFalse(any(p['type']=='video' for p in segments))


class AutomaticToolRoutingTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp();self.f.gen.stop();self.configure()
    def tearDown(self):self.f.tearDown()
    def configure(self,**options):
        current=server.qq_state()['routes'][0];body=copy.deepcopy(self.f.value);body.update(expectedRevision=current['revision'],pythonWorkshop=True);body.update(options);server.qq_rpc(dict(action='save',route=body))
        with server.db() as c:self.route=json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])
    def response(self,text):return json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content=text))])).encode()
    def native(self):return json.dumps(dict(choices=[dict(finish_reason='tool_calls',message=dict(content=None,tool_calls=[dict(type='function',function=dict(name='python_workshop',arguments=json.dumps(dict(title='普拉娜插画',code='print(1)'))))]))])).encode()
    def prepare(self,text='换个风格试试'):
        self.f.receive(segments=[dict(type='text',data=dict(text=text))]);event=self.f.events()[-1]['key'];day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        with server.db() as c:c.execute("UPDATE im_events SET state='processing' WHERE key=?",(event,));c.execute('INSERT INTO im_daily VALUES(?,?,1)',('route',day))
        return dict(self.route,_reply_event=event),event
    def recent(self,sender='20000',route='route'):
        with server.db() as c:
            identity=server.ws_enqueue(c,dict(title='普拉娜插画',code='print(1)'),source='qq',route=route,revision=server.qq_state()['routes'][0]['revision'],sender=sender)
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(identity,))
    def generate(self,text,answer=None,history=None,route=None):
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=answer or self.native()) as call:
            reply,_=server.qq_generate(route or self.route,history or [],text,'20000')
        return reply,[json.loads(x.args[1]) for x in call.call_args_list]
    def test_user_screenshot_request_forces_production_without_python_keyword(self):
        reply,payloads=self.generate('再画一张普拉娜吧',history=[dict(role='user',content='QQ用户20000：画一张阿罗娜'),dict(role='assistant',content='我不能调用工具')])
        self.assertEqual(payloads[-1]['tool_choice']['function']['name'],'python_workshop');self.assertIsNotNone(reply.workshop);self.assertEqual(len(payloads),1)
    def test_natural_drawing_chart_and_csv_commands_select_real_function(self):
        for text in ('帮我画一张正弦曲线','给我画个普拉娜','画普拉娜','请绘制折线图','生成一份1到100的CSV','帮我把普拉娜画出来','用python画一张吧'):
            with self.subTest(text=text):
                reply,payloads=self.generate(text);self.assertEqual(payloads[-1]['tool_choice']['function']['name'],'python_workshop');self.assertIsNotNone(reply.workshop)
    def test_tutorials_code_only_negation_and_status_questions_do_not_execute(self):
        for text in ('告诉我如何导出CSV','怎么画正弦曲线','只给我代码，不用运行','解释生成CSV的方法','不要用Python，讲讲原理','不用工具，陪我聊聊','先不要画，先讨论一下','不要画了','刚才那张图完成了吗'):
            with self.subTest(text=text):
                reply,payloads=self.generate(text,self.response('我来解释一下'));self.assertNotIn('tools',payloads[-1]);self.assertIsNone(reply.workshop)
    def test_praise_and_figurative_drawing_are_not_forced(self):
        for text in ('画得真可爱','我给你画个大饼','给我画个饼','这段画面真好看'):
            self.assertNotEqual(server.ws_request_signal(text),'create')
    def test_simple_followup_uses_same_user_recent_program_without_extra_inference(self):
        self.recent();history=[dict(role='user',content='QQ用户20000：画一张普拉娜'),dict(role='assistant',content='已经生成')]
        for text in ('再来一张吧','背景换成夜空','那换成阿罗娜','把线条加粗一点'):
            with self.subTest(text=text):
                reply,payloads=self.generate(text,history=history);self.assertEqual(payloads[-1]['tool_choice']['function']['name'],'python_workshop');self.assertEqual(len(payloads),1)
    def test_ambiguous_followup_is_judged_and_normalized_then_forces_function(self):
        route,event=self.prepare();self.recent();history=[dict(role='user',content='QQ用户20000：画一张普拉娜')]
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',side_effect=[self.response('{"decision":"python","request":"重新绘制一张普拉娜插画，换一种风格"}'),self.native()]) as call:
            reply,_=server.qq_generate(route,history,'换个风格试试','20000')
        self.assertEqual(call.call_count,2);payload=json.loads(call.call_args_list[-1].args[1]);self.assertEqual(payload['tool_choice']['function']['name'],'python_workshop');self.assertIn('重新绘制一张普拉娜',str(payload));self.assertIsNotNone(reply.workshop)
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],2)
    def test_group_context_and_programs_do_not_leak_other_members_into_planner(self):
        route,event=self.prepare();route['kind']='group';self.recent(sender='30000')
        history=[dict(role='user',content='QQ用户30000：画一张私人相册中的图'),dict(role='assistant',content='别人的任务'),dict(role='user',content='QQ用户20000：今天聊猫'),dict(role='assistant',content='自己的聊天')]
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=self.response('{"decision":"clarify","request":""}')) as call:
            plan=server.ws_route_request(route,history,'再来一张','20000')
        payload=json.loads(call.call_args.args[1]);self.assertNotIn('私人相册',str(payload));self.assertNotIn('别人的任务',str(payload));self.assertIn('今天聊猫',str(payload));self.assertEqual(plan['decision'],'clarify')
    def test_cached_judgment_is_reused_on_retry_without_extra_quota(self):
        route,event=self.prepare()
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=self.response('{"decision":"chat","request":""}')) as call:
            a=server.ws_route_request(route,[],'换个风格试试','20000');b=server.ws_route_request(route,[],'换个风格试试','20000')
        self.assertEqual(a,b);self.assertEqual(call.call_count,1)
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],2)
    def test_no_optional_judgment_is_billed_when_quota_is_exhausted(self):
        self.configure(dailyLimit=1);route,event=self.prepare()
        with patch.object(server,'post') as call:plan=server.ws_route_request(route,[],'换个风格试试','20000')
        call.assert_not_called();self.assertEqual(plan['state'],'skipped')
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],1)
    def test_failed_optional_judgment_is_not_repeated_on_retry(self):
        route,event=self.prepare()
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',side_effect=TimeoutError()) as call:
            a=server.ws_route_request(route,[],'换个风格试试','20000');b=server.ws_route_request(route,[],'换个风格试试','20000')
        self.assertEqual(a['state'],'failed');self.assertEqual(a,b);self.assertEqual(call.call_count,1)
    def test_permission_off_and_group_proactive_do_not_get_program_calls(self):
        for route in (dict(self.route,pythonWorkshop=False),dict(self.route,kind='group',_proactive=True)):
            reply,payloads=self.generate('画一张普拉娜',self.response('本轮不提交程序'),route=route);self.assertNotIn('tools',payloads[-1]);self.assertIsNone(reply.workshop)
    def test_clarification_and_unsupported_decisions_do_not_call_program(self):
        for decision in ('clarify','unsupported'):
            route,event=self.prepare()
            with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',side_effect=[self.response(json.dumps(dict(decision=decision,request=''))),self.response('请补充一下具体要求')]) as call:
                reply,_=server.qq_generate(route,[],'换个风格试试','20000')
            self.assertNotIn('tools',json.loads(call.call_args_list[-1].args[1]));self.assertIsNone(reply.workshop)
            with server.db() as c:c.execute('DELETE FROM im_events');c.execute('DELETE FROM im_daily');c.execute('DELETE FROM im_qq_tool_plans')
    def test_tool_choice_never_delivers_old_cannot_use_program_refusal_as_completion(self):
        with self.assertRaises(ValueError):self.generate('再画一张普拉娜吧',self.response('我不能调用程序'))
    def test_natural_request_goes_through_full_qq_queue_with_real_tool_receipt(self):
        self.f.receive(segments=[dict(type='text',data=dict(text='再画一张普拉娜吧'))])
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=self.native()):server.qq_tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT state FROM ws_jobs').fetchone()[0],'queued')
        record=server.qq_rpc(dict(action='records',id='route'))['records'][0];self.assertEqual(record['toolPlan']['decision'],'python');self.assertNotIn('request',record['toolPlan'])
    def test_changed_permission_during_judgment_prevents_program_submission(self):
        route,event=self.prepare()
        def change(*args,**kwargs):
            server.qq_rpc(dict(action='python-permission',routeId='route',revision=server.qq_state()['routes'][0]['revision'],requestId=str(server.uuid.uuid4()),enabled=False));return self.response('{"decision":"python","request":"画图"}')
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',side_effect=change):plan=server.ws_route_request(route,[],'换个风格试试','20000')
        self.assertEqual(plan['state'],'refused');self.assertEqual(plan['decision'],'chat')


class PythonToolLoopTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp();self.configure()
    def tearDown(self):self.f.tearDown()
    def configure(self,repair=False,**options):
        value=copy.deepcopy(self.f.value);value.update(expectedRevision=server.qq_state()['routes'][0]['revision'],pythonWorkshop=True,pythonRepair=repair);value.update(options);server.qq_rpc(dict(action='save',route=value))
        self.route=server.qq_state()['routes'][0]
    def enqueue(self,sender='20000',instruction='画一张普拉娜'):
        with server.db() as c:return server.ws_enqueue(c,dict(title='普拉娜插画',code='import matplotlib'),source='qq',route='route',revision=self.route['revision'],sender=sender,instruction=instruction)
    def claim(self):
        with server.db() as c:return server.ws_claim(c,'host-test')['job']
    def complete(self,job,ok=False,error="ModuleNotFoundError: No module named 'matplotlib'"):
        import base64
        payload=dict(id=job['id'],claim=job['claim'],result=dict(ok=ok,error=error,files=[dict(name='结果.csv',data=base64.b64encode(b'x,y\n1,2').decode())] if ok else []))
        with server.db() as c:return server.ws_complete(c,payload,'host-test')
    def fail(self,instruction='画一张普拉娜',error="ModuleNotFoundError: No module named 'matplotlib'"):
        root=self.enqueue(instruction=instruction);job=self.claim();self.complete(job,error=error);return root,job
    def repair(self,reply=None,side_effect=None):
        raw=reply or json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content=json.dumps(dict(title='普拉娜插画',code="open('/output/结果.csv','w').write('x,y\\n1,2')"))))])).encode()
        with patch.dict(os.environ,DEEPSEEK_MODEL='fake',DEEPSEEK_API_KEY='fake'),patch.object(server,'post',return_value=raw,side_effect=side_effect) as call:server.ws_repair_tick()
        return call
    def rows(self,table):
        with server.db() as c:return [dict(r) for r in c.execute('SELECT * FROM '+table)]
    def test_repair_is_off_by_default_and_only_opt_in_affects_new_tasks(self):
        self.assertFalse(server.qq_state()['routes'][0]['controlStatus']['pythonRepair']);root,_=self.fail();self.assertFalse(self.rows('ws_repairs'));self.repair().assert_not_called()
    def test_setting_preserves_profile_and_is_idempotent(self):
        with server.db() as c:before=json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])['profile']
        p=dict(action='python-repair-setting',routeId='route',revision=self.route['revision'],requestId=str(server.uuid.uuid4()),enabled=True);a=server.qq_rpc(p);server.qq_rpc(p)
        self.assertTrue(a['routes'][0]['controlStatus']['pythonRepair'])
        with server.db() as c:self.assertEqual(json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])['profile'],before)
    def test_known_code_error_schedules_one_distinct_child_and_bills_one_call(self):
        self.configure(True);root,job=self.fail();call=self.repair();self.repair().assert_not_called();self.assertEqual(call.call_count,1)
        child=self.claim();self.assertNotEqual(root,child['id']);self.assertNotEqual(job['code'],child['code'])
        self.assertEqual(len(self.rows('ws_repairs')),1);self.assertEqual(self.rows('im_daily')[0]['attempts'],1)
    def test_duplicate_failed_result_does_not_schedule_more_repairs(self):
        self.configure(True);root,job=self.fail();self.complete(job);self.assertEqual(len(self.rows('ws_repairs')),1);self.repair();self.assertEqual(len(self.rows('ws_jobs')),2)
    def test_pending_repair_does_not_send_premature_failure(self):
        self.configure(True);self.fail();server.ws_delivery_tick();self.f.mock_api.assert_not_called()
    def test_repaired_file_and_original_program_are_visible_under_original_task(self):
        self.configure(True);root,_=self.fail();self.repair();child=self.claim();self.complete(child,ok=True)
        view=server.ws_owner_rpc(dict(action='list'))['jobs'];self.assertEqual(len(view),1);self.assertEqual(view[0]['id'],root);self.assertEqual(view[0]['displayState'],'repaired');self.assertEqual(view[0]['files'][0]['jobId'],child['id'])
        attempts=server.ws_owner_rpc(dict(action='attempts',id=root))['attempts'];self.assertEqual([a['state'] for a in attempts],['failed','complete']);self.assertIn('matplotlib',attempts[0]['code'])
        file=server.ws_owner_rpc(dict(action='artifact',id=child['id'],idx=0));self.assertEqual(file['name'],'结果.csv')
    def test_child_failure_is_terminal_and_only_one_failure_notice_is_sent(self):
        self.configure(True);root,_=self.fail();self.repair();child=self.claim();self.complete(child);self.repair().assert_not_called();server.ws_delivery_tick();server.ws_delivery_tick()
        self.assertEqual(sum(x.args[0]=='send_private_msg' for x in self.f.mock_api.call_args_list),1);self.assertEqual(len(self.rows('ws_jobs')),2)
    def test_timeout_storage_and_unknown_errors_never_trigger_automatic_reexecution(self):
        self.configure(True)
        for error in ('execution-timeout','local-output-save-failed','runtime-error','connection-unavailable'):
            self.fail(error=error)
        self.assertFalse(self.rows('ws_repairs'));self.repair().assert_not_called()
    def test_late_failed_result_after_deadline_is_not_automatically_repaired(self):
        self.configure(True);self.enqueue();job=self.claim();self.f.clock.return_value+=241
        with server.db() as c:server.ws_expire(c)
        self.complete(job);self.assertFalse(self.rows('ws_repairs'))
    def test_user_request_to_keep_error_overrides_repair_setting(self):
        self.configure(True);self.fail(instruction='故意报错测试，不要修复，只展示错误');self.assertFalse(self.rows('ws_repairs'))
    def test_budget_exhaustion_does_not_call_repair_model(self):
        self.configure(True,dailyLimit=1);root,_=self.fail();day=server.qq_state()['routes'][0]['controlStatus']['day']
        with server.db() as c:c.execute('INSERT INTO im_daily VALUES(?,?,1)',('route',day))
        self.repair().assert_not_called();self.assertEqual(self.rows('ws_repairs')[0]['state'],'blocked');self.assertEqual(len(self.rows('ws_jobs')),1)
    def test_cancel_before_repair_avoids_call_and_new_attempt(self):
        self.configure(True);root,_=self.fail();server.ws_owner_rpc(dict(action='cancel',id=root));self.repair().assert_not_called();self.assertEqual(self.rows('ws_repairs')[0]['state'],'cancelled')
    def test_cancel_during_repair_drops_late_model_reply(self):
        self.configure(True);root,_=self.fail()
        def stop(*args,**kw):server.ws_owner_rpc(dict(action='cancel',id=root));return json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content='{"title":"图","code":"print(1)"}'))])).encode()
        self.repair(side_effect=stop);self.assertEqual(len(self.rows('ws_jobs')),1);self.assertEqual(self.rows('ws_repairs')[0]['state'],'cancelled')
    def test_service_restart_does_not_repeat_interrupted_repair_inference(self):
        self.configure(True);self.fail()
        def restart(*args,**kw):server.ws_recover_repairs();return json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content='{"title":"图","code":"print(1)"}'))])).encode()
        self.repair(side_effect=restart);self.repair().assert_not_called();self.assertEqual(self.rows('ws_repairs')[0]['state'],'interrupted');self.assertEqual(len(self.rows('ws_jobs')),1)
    def test_bad_or_unchanged_code_is_not_retried(self):
        self.configure(True);self.fail();raw=json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content='{"title":"图","code":"import matplotlib"}'))])).encode()
        self.repair(reply=raw);self.repair().assert_not_called();self.assertEqual(self.rows('ws_repairs')[0]['state'],'failed');self.assertEqual(len(self.rows('ws_jobs')),1)
    def test_status_query_in_qq_does_not_call_model_or_resubmit(self):
        root=self.enqueue();self.f.receive(segments=[dict(type='text',data=dict(text='刚才那张图好了没'))]);server.qq_tick()
        self.f.mock_gen.assert_not_called();self.assertIn('等待执行器',self.f.events()[0]['reply']);self.assertEqual(len(self.rows('ws_jobs')),1);self.assertFalse(self.rows('im_daily'))
    def test_qq_stop_only_affects_same_binding_user(self):
        root=self.enqueue()
        with server.db() as c:
            answer=server.ws_run_task_command(c,dict(id='route'),'30000',dict(action='stop',id=''));self.assertIn('没有找到',answer);self.assertEqual(c.execute('SELECT state FROM ws_jobs WHERE id=?',(root,)).fetchone()[0],'queued')
        self.f.receive(segments=[dict(type='text',data=dict(text='/停止工具'))]);server.qq_tick();self.f.mock_gen.assert_not_called();self.assertEqual(self.rows('ws_jobs')[0]['state'],'cancelled')
    def test_application_result_is_a_single_assistant_context_not_a_user_memory(self):
        root=self.enqueue();job=self.claim();self.complete(job,ok=True);server.ws_delivery_tick()
        history=self.rows('im_history');results=[r for r in history if r['event']=='workshop-result:'+root];self.assertEqual(len(results),1);self.assertEqual(results[0]['user_text'],'');self.assertIn('结果.csv',results[0]['reply']);self.assertIn('QQ已确认发送',results[0]['reply']);self.assertFalse(self.rows('im_qq_memories'))
    def test_other_group_member_result_is_excluded_from_tool_planning_context(self):
        history=[dict(role='user',content='QQ用户20000：画一张普拉娜'),dict(role='assistant',content='【QQ用户30000的应用工具结果】别人的私有任务')]
        selected=server.ws_same_user_history(dict(kind='group'),history,'20000');self.assertNotIn('私有任务',str(selected))
    def test_delivery_unknown_remains_unknown_and_is_not_resent(self):
        root=self.enqueue();self.complete(self.claim(),ok=True)
        def api(action,body,config):
            if action=='get_login_info':return dict(user_id=10000)
            raise TimeoutError()
        self.f.mock_api.side_effect=api;server.ws_delivery_tick();server.ws_delivery_tick();self.assertEqual(sum(x.args[0]=='upload_private_file' for x in self.f.mock_api.call_args_list),1);self.assertIn('送达未确认',self.rows('im_history')[0]['reply'])
    def test_old_qq_account_or_permission_change_cancels_repair(self):
        self.configure(True);self.fail();self.f.config['selfId']='99999';self.repair().assert_not_called();self.assertEqual(self.rows('ws_repairs')[0]['state'],'cancelled')

if __name__ == '__main__':
    unittest.main()

class MobileCompanionTests(unittest.TestCase):
    def setUp(self):self.f=QqDailyLifeTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def request(self,**changes):
        value=dict(action='mobile-discover',id=str(server.uuid.uuid4()),kind='video',topic='按我的兴趣',memories='用户喜欢猫咪视频。');value.update(changes);return value
    def test_interest_extraction_excludes_negatives_ids_and_persona(self):
        self.assertEqual(server.companion_interest_topics('用户喜欢猫咪视频。用户不喜欢恐怖片。爱看钢琴。喜欢123456789。'),['猫咪视频','钢琴'])
        r=self.f.route();r['profile']['persona']='我喜欢恐怖片';self.assertEqual(server.qq_interest_topics(r),[])
    def test_confirmed_published_memory_drives_recommendation_before_defaults(self):
        r=self.f.route();r['profile']['memories']='用户喜欢钢琴演奏。';r['events']=dict(topics='猫，星空')
        topic,source=server.companion_topic(r);self.assertEqual(topic,'钢琴演奏');self.assertIn('记忆',source)
    def test_pending_qq_memory_does_not_become_recommendation(self):
        r=self.f.configure(memory=dict(enabled=True,autoUse=False))
        self.f.f.receive(segments=[dict(type='text',data=dict(text='我喜欢恐怖视频'))])
        with server.db() as c:server.qq_memory_put(c,r,'20000','兴趣','我喜欢恐怖视频','preference','auto',source_event=self.f.f.events()[0]['key'],quote='我喜欢恐怖视频')
        self.assertNotIn('恐怖视频',server.qq_interest_topics(r))
    def test_bilibili_uses_topic_search_and_actual_source(self):
        self.f.web.side_effect=None;self.f.web.return_value=dict(code=0,data=dict(result=[dict(bvid='BV1xx411c7mD',title='钢琴演奏',description='古典钢琴',author='音乐人',pic='//i0.hdslb.com/bfs/archive/a.jpg')]))
        value=server.qq_discover_public('video','钢琴',set());self.assertEqual(value['source'],'B站关键词搜索');self.assertIn('keyword=',self.f.web.call_args.args[0]);self.assertIn('search/type',self.f.web.call_args.args[0]);self.assertEqual(value['author'],'音乐人')
    def test_unrelated_popular_is_not_used_as_personal_recommendation(self):
        self.f.web.side_effect=[dict(code=-412),dict(code=0,data=dict(list=[dict(bvid='BV1xx411c7mD',title='足球比赛',desc='球赛')]))]
        with self.assertRaises(AssertionError):server.qq_discover_public('video','钢琴',set())
    def test_phone_discovery_uses_only_passed_confirmed_interests_and_caches_id(self):
        p=self.request();ready=dict(state='ready',kind='video',title='猫咪',url='https://www.bilibili.com/video/BV1xx411c7mD')
        with patch.object(server,'companion_discover',return_value=ready) as fetch:
            a=server.ws_owner_rpc(p);b=server.ws_owner_rpc(p)
        self.assertEqual(fetch.call_count,1);self.assertEqual(fetch.call_args.args[1],'猫咪视频');self.assertTrue(b['duplicate']);self.assertEqual(a['result'],b['result'])
        with server.db() as c:self.assertNotIn('用户喜欢',c.execute('SELECT body FROM mobile_discovery').fetchone()[0])
    def test_discovery_changed_same_id_is_rejected(self):
        p=self.request()
        with patch.object(server,'companion_discover',return_value=dict(state='unavailable')):server.ws_owner_rpc(p)
        with self.assertRaises(AssertionError):server.ws_owner_rpc(dict(p,topic='钢琴'))
    def test_discovery_inflight_duplicate_does_not_make_second_network_request(self):
        p=self.request();digest=hashlib.sha256(server._kj(p).encode()).hexdigest()
        with server.db() as c:c.execute('INSERT INTO mobile_discovery VALUES(?,?,?,?)',(p['id'],digest,'{"state":"pending"}',server.time.time()))
        with patch.object(server,'companion_discover') as fetch:result=server.ws_owner_rpc(p)
        fetch.assert_not_called();self.assertEqual(result['result']['state'],'pending')
    def test_inputs_validate_names_sizes_and_duplicate_files(self):
        for files in ([dict(name='../../keys.txt',text='abc')],[dict(name='a.txt',text='x'*6001)],[dict(name='a.txt',text='a')]*2,[dict(name='a.exe',text='a')]):
            with self.assertRaises(AssertionError):server.ws_validate_inputs(files)
        self.assertEqual(server.ws_validate_inputs([dict(name='数据.csv',text='类别,金额\n饭,20')]),{'数据.csv':'类别,金额\n饭,20'})
    def test_phone_create_records_inputs_before_start_and_duplicate_is_not_billed(self):
        p=dict(action='create',id=str(server.uuid.uuid4()),prompt='汇总数据',inputs=[dict(name='数据.csv',text='x,y\n1,2')])
        with patch.object(server.threading,'Thread') as thread:
            a=server.ws_owner_rpc(p);b=server.ws_owner_rpc(p)
        self.assertEqual(thread.call_count,1);self.assertTrue(b['duplicate'])
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM ws_daily').fetchone()[0],1);self.assertEqual(json.loads(c.execute('SELECT body FROM ws_inputs').fetchone()[0])['数据.csv'],'x,y\n1,2')
    def test_native_generated_program_receives_exact_selected_data_as_dictionary(self):
        identity=str(server.uuid.uuid4())
        with patch.object(server.threading,'Thread'):server.ws_owner_rpc(dict(action='create',id=identity,prompt='汇总数据',inputs=[dict(name='数据.csv',text='x,y\n1,2')]))
        self.f.post.side_effect=None;self.f.post.return_value=self.f.response(json.dumps(dict(title='汇总结果',code="open('/output/数据.csv','w').write(INPUT_FILES['数据.csv'])")))
        server.ws_generate_phone(identity,'汇总数据')
        with server.db() as c:j=dict(c.execute('SELECT * FROM ws_jobs WHERE id=?',(identity,)).fetchone())
        self.assertEqual(j['state'],'queued');self.assertTrue(j['code'].startswith('INPUT_FILES = json.loads('));self.assertIn('1,2',j['code'])
    def test_official_search_only_accepts_real_matching_canonical_bilibili_links(self):
        self.f.post.side_effect=None;self.f.post.return_value=json.dumps(dict(results=[dict(title='钢琴',url='https://evil.example/video/BV1xx411c7mD',snippet='钢琴'),dict(title='钢琴演奏',url='https://www.bilibili.com/video/BV1xx411c7mD/?from=search',snippet='古典钢琴')])).encode()
        value=server.companion_search_video('钢琴',set());self.assertEqual(value['url'],'https://www.bilibili.com/video/BV1xx411c7mD');self.assertTrue(value['searchBilled']);self.assertIn('/v1/tools/search',self.f.post.call_args.args[0])
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM ws_daily').fetchone()[0],1)
    def test_search_fallback_does_not_run_over_route_budget(self):
        r=self.f.configure(dailyLimit=1);day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        with server.db() as c:c.execute('INSERT INTO im_daily VALUES(?,?,1)',('route',day))
        self.assertIsNone(server.companion_search_video('钢琴',set(),r));self.f.post.assert_not_called()
    def test_private_proactive_gets_native_tool_when_permission_is_enabled(self):
        self.f.f.gen.stop()
        r=self.f.configure(pythonWorkshop=True);r['_proactive']=True
        program=dict(title='小星图',code="Image.new('RGB',(20,20)).save('/output/星图.png')")
        self.f.post.side_effect=None;self.f.post.return_value=json.dumps(dict(choices=[dict(finish_reason='tool_calls',message=dict(content=None,tool_calls=[dict(type='function',function=dict(name='python_workshop',arguments=json.dumps(program)))]))])).encode()
        reply,_=server.qq_generate(r,[],'应用主动联系','10000');payload=json.loads(self.f.post.call_args.args[1]);self.assertIn('tools',payload);self.assertEqual(reply.workshop,program)
    def test_proactive_tool_message_enqueues_as_allowed_user_and_one_program(self):
        self.f.proactive(kinds=['thought']);r=self.f.configure(pythonWorkshop=True,proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=20,maxUnanswered=8))
        self.f.f.clock.return_value+=60;server.qq_schedule_proactive()
        answer=server.QqReply('想做张小星图送你。');answer.workshop=dict(title='小星图',code="Image.new('RGB',(20,20)).save('/output/星图.png')")
        self.f.f.mock_gen.return_value=(answer,[]);server.qq_tick()
        with server.db() as c:
            rows=c.execute('SELECT * FROM ws_jobs').fetchall();self.assertEqual(len(rows),1);self.assertEqual(rows[0]['sender'],'20000');self.assertTrue(server.ws_allowed(c,dict(rows[0])))
            c.execute('UPDATE im_qq_outreach SET input_revision=input_revision+1');self.assertFalse(server.ws_allowed(c,dict(rows[0])))
    def test_proactive_planner_uses_grounded_interest_and_preserves_single_send(self):
        r=self.f.preparing();r.update(_proactive=True);r['turns']['multiSend']=False;r['profile']['memories']='用户喜欢钢琴。'
        self.f.post.side_effect=None;self.f.post.return_value=self.f.response('{"base":2,"complexity":"medium","topic":"钢琴","angle":"分享一段轻快的钢琴演奏，接回昨天的话题"}')
        plan=server.qq_response_plan(r,[],'主动联系',True);self.assertEqual(plan['target'],1);self.assertEqual(plan['topic'],'钢琴');self.assertIn('具体',json.loads(self.f.post.call_args.args[1])['messages'][0]['content'])
    def test_duplicate_proactive_has_only_one_extra_attempt_and_is_billed(self):
        self.f.proactive(kinds=['thought']);self.f.f.receive()
        with server.db() as c:c.execute("UPDATE im_events SET job_type='proactive',state='sent',reply='想分享同一件事'")
        self.f.f.clock.return_value+=60;server.qq_schedule_proactive();self.f.f.mock_gen.return_value=(server.QqReply('想分享同一件事'),[])
        server.qq_tick()
        with server.db() as c:
            newest=dict(c.execute('SELECT * FROM im_events ORDER BY created DESC,rowid DESC LIMIT 1').fetchone());self.assertEqual(newest['state'],'retrying')
        self.f.f.clock.return_value+=3;server.qq_tick()
        with server.db() as c:
            self.assertEqual(c.execute('SELECT state FROM im_events WHERE key=?',(newest['key'],)).fetchone()[0],'cancelled')
            self.assertEqual(c.execute('SELECT count(*) FROM im_qq_proactive_redraw').fetchone()[0],1);self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],2)
    def test_duplicate_redraw_reference_contains_real_rejected_draft(self):
        route=self.f.route();route['_reply_event']='test-event'
        with server.db() as c:c.execute('INSERT INTO im_qq_proactive_redraw VALUES(?,?)',('test-event','上一句问在吗'))
        text=server.companion_outreach_reference(route,[],None);self.assertIn('上一句问在吗',text);self.assertIn('不改写原句凑数',text)
    def test_generic_video_keyword_is_not_enough_to_match_unrelated_popular(self):
        self.assertNotIn('视频',server.companion_search_terms('猫咪视频'));self.assertIn('猫',server.companion_search_terms('猫'))
    def test_mobile_owner_api_rejects_worker_credential(self):
        import io
        class H:
            headers={'Authorization':'Bearer worker-token','Content-Length':'2'};rfile=io.BytesIO(b'{}')
            class C:
                def settimeout(self,value):pass
            connection=C()
            def reply(self,status,value):self.status=status
        h=H()
        with patch.dict(os.environ,KIVOTOS_TOKEN='owner-token'),patch.object(server,'mobile_discovery_rpc') as api:server.ws_http(h,True)
        self.assertNotEqual(h.status,200);api.assert_not_called()
    def test_image_search_does_not_replace_requested_picture_with_video_cover(self):
        video=dict(state='ready',kind='video',title='猫咪',url='https://www.bilibili.com/video/BV1xx411c7mD',cover='',topic='猫',source='搜索')
        with patch.object(server,'qq_checked_discovery',return_value=dict(state='unavailable')),patch.object(server,'companion_search_video',return_value=video),patch.object(server,'qq_public_json',return_value=dict(code=0,data=dict(bvid='BV1xx411c7mD',pic='https://i0.hdslb.com/bfs/archive/test.jpg'))):
            material=server.companion_discover('image','猫',set())
        self.assertEqual(material['state'],'unavailable')
        self.assertNotIn('image',material)
    def test_character_image_matches_named_role_and_keeps_artwork_provenance(self):
        with patch.object(server,'qq_checked_discovery') as other:
            material=server.companion_discover('image','早濑优香',set())
        other.assert_not_called()
        self.assertEqual(material['kind'],'image')
        self.assertEqual(material['title'],'早濑优香 · 角色立绘')
        self.assertTrue(material['image'].endswith('/13010.webp'))
        self.assertTrue(server.qq_public_image(material['image']))
        self.assertIsNone(server.companion_character_image('秋招攻略',set()))
        self.assertIsNone(server.companion_character_image('早濑优香',{material['url']}))
    def test_video_keyword_response_cannot_publish_unrelated_autumn_recruitment(self):
        data=dict(code=0,data=dict(result=[dict(bvid='BV1xx411c7mD',title='我通关了秋招',description='大学生秋招通关攻略')]))
        with patch.object(server,'qq_public_json',return_value=data):
            with self.assertRaises(AssertionError):server.qq_discover_public('video','早濑优香',set())
    def test_input_quotes_are_data_and_cannot_break_server_prefix(self):
        identity=str(server.uuid.uuid4());data="'); raise RuntimeError('injection') #\n\"\\\n中文"
        with patch.object(server.threading,'Thread'):server.ws_owner_rpc(dict(action='create',id=identity,prompt='整理文本',inputs=[dict(name='引号.txt',text=data)]))
        self.f.post.side_effect=None;self.f.post.return_value=self.f.response(json.dumps(dict(title='整理',code="open('/output/结果.txt','w').write(INPUT_FILES['引号.txt'])")))
        server.ws_generate_phone(identity,'整理文本')
        with server.db() as c:code=c.execute('SELECT code FROM ws_jobs WHERE id=?',(identity,)).fetchone()[0]
        scope=dict(json=json);exec(code.splitlines()[0],scope);self.assertEqual(scope['INPUT_FILES']['引号.txt'],data)

class ReplyRecoveryTests(unittest.TestCase):
    def setUp(self):self.f=QqDailyLifeTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def response(self,content):return dict(choices=[dict(finish_reason='stop',message=dict(content=content))])
    def test_json_aliases_and_short_message_lists_preserve_chat(self):
        for key in ('message','text','reply','content'):
            reply=server.qq_parse_reply(self.response(json.dumps({key:'第一句'})));self.assertEqual(str(reply),'第一句')
        reply=server.qq_parse_reply(self.response('{"message":["第一句","第二句"]}'));self.assertEqual(reply.parts,['第一句','第二句'])
    def test_json_envelope_with_app_controls_outside_is_not_rejected(self):
        for raw in ('{"message":"收到啦"}\n[[qq:happy]]','```json\n{"message":"收到啦"}\n```\n[[qq:happy]]'):
            reply=server.qq_parse_reply(self.response(raw));self.assertEqual(str(reply),'收到啦');self.assertEqual(reply.mood,'happy')
    def test_code_and_ambiguous_or_incomplete_json_are_not_silently_executed(self):
        for raw in ('{"title":"程序","code":"print(1)"}','{"message":"甲","text":"乙"}','{"message":"未完成','{"message":"内容"} unrelated tail'):
            with self.assertRaises((ValueError,KeyError)):server.qq_parse_reply(self.response(raw))
    def test_paid_planner_requests_native_json_mode(self):
        route=self.f.preparing();self.f.post.side_effect=None;self.f.post.return_value=self.f.response('{"base":1,"complexity":"simple"}')
        server.qq_response_plan(route,[],'你好');payload=json.loads(self.f.post.call_args.args[1]);self.assertEqual(payload['response_format'],{'type':'json_object'})
    def test_error_summary_distinguishes_http_empty_json_and_tool_call(self):
        self.assertIn('空正文',server.qq_generation_label(ValueError('empty-final-content')))
        self.assertIn('JSON',server.qq_generation_label(json.JSONDecodeError('raw-private-text','',0)))
        self.assertIn('工具调用',server.qq_generation_label(ValueError('expected-python-tool-call')))
        self.assertNotIn('private',server.qq_generation_label(ValueError('secret-private-diagnostic')))
    def test_proactive_failure_keeps_exact_safe_category_for_phone_records(self):
        self.f.proactive(kinds=['thought']);self.f.f.value['generationRetries']=0
        route=self.f.route();self.f.configure(generationRetries=0,proactive=route['proactive'])
        self.f.f.mock_gen.side_effect=ValueError('empty-final-content');self.f.f.clock.return_value+=60;server.qq_schedule_proactive();server.qq_tick()
        rows=self.f.f.events();self.assertEqual(rows[-1]['state'],'sent');self.assertIn('空正文',rows[-1]['error']);self.assertEqual(rows[-1]['delivery_kind'],'fallback-event-unavailable');self.assertIn('状态提示',rows[-1]['reply'])
    def test_qq_search_budget_uses_actual_event_revision_not_missing_body_field(self):
        route=self.f.preparing();self.assertNotIn('revision',route)
        day=server.dt.datetime.fromtimestamp(server.time.time(),server.TZ).date().isoformat()
        self.assertTrue(server.companion_search_budget(route))
        with server.db() as c:self.assertEqual(c.execute('SELECT attempts FROM im_daily WHERE route=? AND day=?',('route',day)).fetchone()[0],2)


class ExecutorAvailabilityTests(unittest.TestCase):
    def setUp(self):self.f=PythonWorkshopTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def test_phone_target_is_immediate_and_not_claimed_by_online_host(self):
        job=self.f.enqueue();worker=self.f.pair()
        with server.db() as c:
            c.execute('INSERT INTO ws_execution_targets VALUES(?,?)',(job,'android'))
            self.assertIsNone(server.ws_claim(c,worker['id'])['job'])
            self.assertEqual(server.ws_claim(c,'android')['job']['id'],job)
    def test_waiting_notice_is_once_and_does_not_execute_or_replace_job(self):
        job=self.f.enqueue(True);self.f.f.clock.return_value+=100
        self.assertTrue(server.ws_wait_notice(server.qq_config()))
        self.assertFalse(server.ws_wait_notice(server.qq_config()))
        with server.db() as c:self.assertEqual(c.execute('SELECT state FROM ws_jobs WHERE id=?',(job,)).fetchone()[0],'queued')
    def test_online_host_suppresses_offline_notice(self):
        self.f.enqueue(True);self.f.f.clock.return_value+=100;self.f.pair()
        self.assertFalse(server.ws_wait_notice(server.qq_config()))


class RuntimeStatusTests(unittest.TestCase):
    def setUp(self):self.f=PythonWorkshopTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def test_readonly_status_has_versions_no_secrets_and_no_task_mutation(self):
        job=self.f.enqueue();worker=self.f.pair()
        with server.db() as c:before=[tuple(r) for r in c.execute('SELECT * FROM ws_jobs')]
        result=server.ws_owner_rpc(dict(action='runtime-status'))
        self.assertEqual(result['runtimeStatusVersion'],1);self.assertTrue(result['readOnly']);self.assertFalse(result['modelCalled']);self.assertFalse(result['messageSent'])
        self.assertNotIn(worker['token'],str(result));self.assertNotIn('secret',str(result));self.assertTrue(result['workers'][0]['online'])
        with server.db() as c:self.assertEqual(before,[tuple(r) for r in c.execute('SELECT * FROM ws_jobs')])
    def test_draining_worker_reports_unavailable_even_with_fresh_heartbeat(self):
        worker=self.f.pair()
        with server.db() as c:c.execute('UPDATE ws_workers SET draining=1 WHERE id=?',(worker['id'],))
        value=server.ws_owner_rpc(dict(action='runtime-status'))['workers'][0]
        self.assertTrue(value['draining']);self.assertFalse(value['online'])


class QqHermesBackendTests(unittest.TestCase):
    def setUp(self):
        self.f=QqMessagingTests();self.f.setUp();self.f.gen.stop()
        self.env=patch.dict(os.environ,DEEPSEEK_MODEL='fixture-model',DEEPSEEK_API_KEY='fixture-key');self.env.start()
        self.post=patch.object(server,'post',side_effect=AssertionError('No cloud text fallback permitted'));self.mock_post=self.post.start()
        self.f.value.update(replyBackend='hermes',expectedRevision=1,dailyLimit=1,generationRetries=0)
        server.qq_rpc(dict(action='save',route=self.f.value))
    def tearDown(self):self.post.stop();self.env.stop();self.f.tearDown()
    def tick(self):self.f.clock.return_value+=6;server.qq_tick()
    def prepare(self):
        self.f.receive();self.tick();self.tick()
        with server.db() as c:return dict(c.execute('SELECT * FROM im_hermes_runs').fetchone())
    def complete(self,raw='Hermes回答',state='completed'):
        worker=server.hm_worker(dict(action='pair',code=server.hm_owner(dict(action='hermes-pair'))['code']),'')
        auth='Bearer '+worker['token'];job=server.hm_worker(dict(action='work',ready=True,linkVersion=2),auth)['job']
        self.assertIsNotNone(job)
        server.hm_worker(dict(action='update',id=job['id'],claim=job['claim'],seq=1,state=state,runId='run_fixture',output=raw),auth)
        return job
    def test_offline_polling_uses_one_job_and_one_reserved_attempt(self):
        row=self.prepare()
        for _ in range(5):self.tick()
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM im_hermes_runs').fetchone()[0],1)
            self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],1)
            self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],1)
        self.assertEqual(self.f.events()[0]['gen_attempts'],1);self.assertEqual(self.f.events()[0]['state'],'retrying');self.mock_post.assert_not_called()
    def test_completed_original_is_delivered_once_despite_quota_now_full(self):
        row=self.prepare();self.complete('正文完成');self.tick();self.tick()
        self.assertEqual(self.f.events()[0]['state'],'sent')
        sent=[call for call in self.f.mock_api.call_args_list if call.args[0]=='send_private_msg']
        self.assertEqual(len(sent),1);self.assertEqual(self.f.events()[0]['reply'],'正文完成');self.mock_post.assert_not_called()
        records=server.qq_rpc(dict(action='records',id='route'))['records'];self.assertEqual(records[0]['backendStatus']['backend'],'hermes')
    def test_pause_cancels_unclaimed_hermes_job(self):
        row=self.prepare();server.qq_rpc(dict(action='pause',id='route',revision=2));self.tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT state FROM hm_jobs WHERE id=?',(row['job'],)).fetchone()[0],'cancelled')
        self.assertFalse(any(call.args[0].startswith('send_') for call in self.f.mock_api.call_args_list))
    def test_restart_keeps_frozen_original_and_does_not_generate_again(self):
        row=self.prepare();server.init();self.tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT job FROM im_hermes_runs').fetchone()[0],row['job'])
        self.complete();self.tick();self.assertEqual(self.f.events()[0]['state'],'sent')
    def test_unknown_native_result_never_resubmits_inference_or_cloud_text(self):
        self.prepare();self.complete('',state='unknown');self.tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_hermes_runs').fetchone()[0],1)
        self.assertTrue(self.f.events()[0]['delivery_kind'].startswith('fallback-'));self.mock_post.assert_not_called()
    def test_older_phone_publish_preserves_selected_backend(self):
        value=dict(self.f.value);value.pop('replyBackend');value['expectedRevision']=2
        result=server.qq_rpc(dict(action='save',route=value));self.assertEqual(result['routes'][0]['replyBackend'],'hermes')
    def test_wrong_backend_is_refused_before_save(self):
        value=dict(self.f.value,expectedRevision=2,replyBackend='untrusted')
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='save',route=value))
    def test_qq_frozen_context_does_not_include_other_route_history(self):
        with server.db() as c:c.execute('INSERT INTO im_history VALUES(?,?,?,?,?,?)',('foreign','other','30000','OTHER_SECRET','OTHER_REPLY',server.time.time()))
        self.prepare()
        with server.db() as c:
            context=c.execute('SELECT role_context FROM hm_jobs').fetchone()[0]
            self.assertNotIn('OTHER_SECRET',context);self.assertNotIn('OTHER_REPLY',context)
    def test_memory_change_invalidates_previous_frozen_generation(self):
        row=self.prepare()
        with server.db() as c:
            server.qq_memory_changed(c,'route')
            current=dict(c.execute('SELECT * FROM im_events').fetchone());route=json.loads(c.execute('SELECT body FROM im_routes').fetchone()[0])
            self.assertFalse(server.qq_hermes_resuming(c,current,route))
    def test_proactive_private_sender_matches_same_original_during_poll(self):
        value=dict(self.f.value,expectedRevision=2,dailyLimit=50,proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=5,maxUnanswered=2,focus='',groupConsent=False))
        server.qq_rpc(dict(action='save',route=value))
        with server.db() as c:c.execute('UPDATE im_qq_outreach SET next_due=? WHERE route=?',(server.time.time()-1,'route'))
        server.qq_schedule_proactive();self.tick()
        with server.db() as c:initial=c.execute('SELECT attempts FROM im_qq_outreach_daily').fetchone()[0]
        self.tick();self.tick()
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM im_hermes_runs').fetchone()[0],1)
            self.assertEqual(c.execute('SELECT attempts FROM im_qq_outreach_daily').fetchone()[0],initial)

    def test_offline_service_notice_is_sent_at_most_once(self):
        self.prepare()
        for _ in range(7):self.tick()
        notices=[call for call in self.f.mock_api.call_args_list if call.args[0]=='send_private_msg']
        self.assertEqual(len(notices),1)
        self.assertIn('按原编号排队',notices[0].args[1]['message'][0]['data']['text'])
        self.assertEqual(self.f.events()[0]['state'],'retrying')
    def test_unknown_notice_is_not_automatically_resent(self):
        self.prepare()
        def unavailable(action,body,config):
            if action=='get_login_info':return dict(user_id=10000)
            raise TimeoutError('unconfirmed')
        self.f.mock_api.side_effect=unavailable
        for _ in range(7):self.tick()
        notices=[call for call in self.f.mock_api.call_args_list if call.args[0]=='send_private_msg'];self.assertEqual(len(notices),1)
        with server.db() as c:self.assertEqual(c.execute('SELECT state FROM im_hermes_notices').fetchone()[0],'unknown')

    def test_batch_wait_or_attachment_change_invalidates_old_input(self):
        self.prepare()
        with server.db() as c:
            job=dict(c.execute('SELECT * FROM im_events').fetchone());route=json.loads(c.execute('SELECT body FROM im_routes').fetchone()[0])
            self.assertTrue(server.qq_hermes_resuming(c,job,route))
            self.assertFalse(server.qq_hermes_resuming(c,dict(job,batch_waits=1),route))
            self.assertFalse(server.qq_hermes_resuming(c,dict(job,media_count=1),route))
    def test_memory_mutation_during_prompt_build_never_queues_stale_context(self):
        self.f.receive()
        original=server.qq_context_reference
        def changed(c,route,sender,query):
            server.qq_memory_changed(c,route['id']);return original(c,route,sender,query)
        with patch.object(server,'qq_context_reference',side_effect=changed):self.tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_hermes_runs').fetchone()[0],0)
        self.assertTrue(self.f.events()[0]['delivery_kind'].startswith('fallback-'))

    def test_python_permission_does_not_redirect_ordinary_text_away_from_hermes(self):
        value=dict(self.f.value,expectedRevision=2,dailyLimit=20,pythonWorkshop=True)
        server.qq_rpc(dict(action='save',route=value));self.prepare()
        self.mock_post.assert_not_called()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_hermes_runs').fetchone()[0],1)
    def test_optional_proactive_program_plan_uses_existing_single_planning_call(self):
        self.f.receive();job=self.f.events()[0]
        with server.db() as c:c.execute("UPDATE im_events SET state='processing' WHERE key=?",(job['key'],))
        route=dict(self.f.value,pythonWorkshop=True,_reply_event=job['key'],_proactive=True)
        self.mock_post.side_effect=None
        self.mock_post.return_value=json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content=json.dumps(dict(base=1,complexity='simple',angle='猫的话题',pythonRequest='画一张猫的简笔图'))))]))
        plan=server.qq_response_plan(route,[dict(role='user',content='我喜欢猫')],'主动联系',True)
        self.assertEqual(plan['pythonRequest'],'画一张猫的简笔图');self.assertEqual(self.mock_post.call_count,1)

    def test_existing_pc_json_contract_is_explicit_and_control_tags_still_parse(self):
        self.prepare()
        with server.db() as c:
            rows=json.loads(c.execute('SELECT role_context FROM hm_jobs').fetchone()[0])
            self.assertIn('只输出JSON对象',rows[-1]['content']);self.assertIn('message',rows[-1]['content'])
        self.complete(json.dumps(dict(message='接口正文')));self.tick()
        self.assertEqual(self.f.events()[0]['reply'],'接口正文')

    def test_invalid_completed_reply_fails_once_instead_of_polling_for_ten_minutes(self):
        self.prepare();self.complete('{"unrecognized":"no message"}');self.tick()
        self.assertEqual(self.f.events()[0]['state'],'sent');self.assertTrue(self.f.events()[0]['delivery_kind'].startswith('fallback-'))
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_hermes_runs').fetchone()[0],1)
        self.mock_post.assert_not_called()

    def test_expired_qq_records_do_not_leave_frozen_context_forever(self):
        row=self.prepare()
        with server.db() as c:
            c.execute('DELETE FROM im_events');server.qq_hermes_reconcile(c);server.qq_hermes_cleanup(c)
            self.assertEqual(c.execute('SELECT count(*) FROM im_hermes_runs').fetchone()[0],0)
            self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],0)

class QqHermesToolsTests(unittest.TestCase):
    def setUp(self):
        self.h=QqHermesBackendTests();self.h.setUp();self.f=self.h.f
        self.value=dict(self.f.value,expectedRevision=2,dailyLimit=50,pythonWorkshop=True)
        server.qq_rpc(dict(action='save',route=self.value))
    def tearDown(self):self.h.tearDown()
    def receive(self,text='画一张普拉娜',mid=1,sender='20000'):
        self.f.receive(mid=mid,sender=sender,segments=[dict(type='text',data=dict(text=text))])
        self.h.tick();self.h.tick()
    def finish(self,program=True,message='正在制作',**extra):
        value=dict(message=message,program=dict(title='普拉娜插画',code="Image.new('RGB',(120,120),'pink').save('/output/plana.png')") if program else None)
        value.update(extra);self.h.complete(json.dumps(value,ensure_ascii=False));self.h.tick()
    def rows(self,table):
        with server.db() as c:return [dict(r) for r in c.execute('SELECT * FROM '+table)]
    def route(self):return server.qq_state()['routes'][0]
    def test_natural_creation_uses_one_hermes_call_without_cloud_inference(self):
        self.receive();self.finish()
        self.h.mock_post.assert_not_called();self.assertEqual(len(self.rows('hm_jobs')),1)
        job=self.rows('ws_jobs')[0];self.assertEqual(job['state'],'queued');self.assertEqual(job['source'],'qq')
        self.assertEqual(self.rows('ws_hermes_jobs')[0]['hermes_id'],self.rows('hm_jobs')[0]['id'])
        self.assertEqual(self.f.events()[0]['state'],'sent');self.assertNotIn('Image.new',self.f.events()[0]['reply'])
        with server.db() as c:self.assertEqual(server.ws_public(c,job['id'])['jobs'][0]['generationBackend'],'hermes')
    def test_polling_and_duplicate_completion_do_not_duplicate_program(self):
        self.receive()
        for _ in range(5):self.h.tick()
        self.finish();self.h.tick();server.init();self.h.tick()
        self.assertEqual(len(self.rows('ws_jobs')),1);self.assertEqual(len(self.rows('hm_jobs')),1)
        self.assertEqual(self.rows('im_daily')[0]['attempts'],1)
    def test_program_reply_never_claims_it_has_already_generated_a_file(self):
        self.receive();self.finish(message='已经画好了并发出了')
        self.assertIn('生成后',self.f.events()[0]['reply']);self.assertNotIn('已经画好了',self.f.events()[0]['reply'])
    def test_ambiguous_followup_keeps_model_tool_choice_without_cloud_router(self):
        self.receive('换成草莓味的那种');self.finish()
        self.h.mock_post.assert_not_called();self.assertEqual(len(self.rows('ws_jobs')),1)
    def test_ordinary_text_with_permission_does_not_force_program(self):
        self.receive('今天过得怎么样');self.finish(program=False,message='今天也想见见你')
        self.assertEqual(len(self.rows('ws_jobs')),0);self.assertEqual(self.f.events()[0]['reply'],'今天也想见见你')
    def test_explicit_request_can_explain_missing_information_without_fake_program(self):
        self.receive();self.finish(program=False,message='希望用什么配色呢？')
        self.assertFalse(self.rows('ws_jobs'));self.assertIn('配色',self.f.events()[0]['reply'])
    def test_ungranted_program_is_rejected_even_if_model_outputs_it(self):
        value=dict(self.value,expectedRevision=3,pythonWorkshop=False);server.qq_rpc(dict(action='save',route=value))
        self.receive('你好');self.finish();self.assertFalse(self.rows('ws_jobs'))
        self.assertTrue(self.f.events()[0]['delivery_kind'].startswith('fallback-'))
    def test_user_asking_for_explanation_does_not_authorize_emitted_program(self):
        self.receive('不要运行程序，只告诉我怎么画');self.finish();self.assertFalse(self.rows('ws_jobs'))
    def test_invalid_program_fails_once_and_is_not_shown_to_qq(self):
        self.receive();self.h.complete(json.dumps(dict(message='ok',program=dict(title='broken',code='x',extra='not allowed'))));self.h.tick()
        self.assertFalse(self.rows('ws_jobs'));self.assertTrue(self.f.events()[0]['delivery_kind'].startswith('fallback-'))
        self.assertEqual(len(self.rows('hm_jobs')),1)
    def test_program_control_tag_cannot_bypass_json_permission_check(self):
        self.receive('你好');self.finish(program=False,message='hi [[python:{"title":"x","code":"x"}]]')
        self.assertFalse(self.rows('ws_jobs'));self.assertTrue(self.f.events()[0]['delivery_kind'].startswith('fallback-'))
    def test_program_and_wait_for_user_are_incompatible(self):
        self.receive();self.finish(message='[[turn:wait]]');self.assertFalse(self.rows('ws_jobs'))
    def test_binding_pause_discards_late_program(self):
        self.receive();self.h.complete(json.dumps(dict(message='ok',program=dict(title='x',code='x'))))
        server.qq_rpc(dict(action='pause',id='route',revision=3));self.h.tick();self.assertFalse(self.rows('ws_jobs'))
    def test_same_event_never_executes_after_memory_epoch_changed(self):
        self.receive();self.h.complete(json.dumps(dict(message='ok',program=dict(title='x',code='x'))))
        with server.db() as c:server.qq_memory_changed(c,'route')
        self.h.tick();self.assertFalse(self.rows('ws_jobs'))
    def test_program_generation_can_be_queried_without_execution_or_extra_inference(self):
        self.receive()
        with server.db() as c:
            text=server.ws_run_task_command(c,self.route(),'20000',dict(action='list',id=''))
        self.assertIn('尚未确认生成文件',text);self.assertEqual(len(self.rows('hm_jobs')),1);self.assertFalse(self.rows('ws_jobs'))
    def test_stop_during_program_generation_prevents_late_execution(self):
        self.receive();self.h.complete(json.dumps(dict(message='ok',program=dict(title='x',code='x'))))
        with server.db() as c:
            text=server.ws_run_task_command(c,self.route(),'20000',dict(action='stop',id=''))
        self.h.tick();self.assertIn('不会把迟到程序',text);self.assertFalse(self.rows('ws_jobs'))
        self.assertEqual(self.f.events()[0]['state'],'cancelled')
    def test_other_group_sender_cannot_query_or_stop_pending_generation(self):
        self.receive()
        with server.db() as c:
            text=server.ws_run_task_command(c,self.route(),'30000',dict(action='stop',id=''))
        self.assertIn('没有找到',text);self.assertEqual(self.f.events()[0]['state'],'retrying')
    def test_native_unknown_is_not_retried_or_run_as_program(self):
        self.receive();self.h.complete('',state='unknown');self.h.tick()
        self.assertFalse(self.rows('ws_jobs'));self.assertEqual(len(self.rows('hm_jobs')),1);self.h.mock_post.assert_not_called()
    def test_new_protocol_keeps_plain_text_reply_compatibility(self):
        self.receive('你好');self.h.complete('普通正文');self.h.tick();self.assertEqual(self.f.events()[0]['reply'],'普通正文')
    def test_model_reply_plan_is_validated_and_recorded_without_cloud_planning(self):
        value=dict(self.value,expectedRevision=3,turns=dict(mergeSeconds=0,judgeEnabled=False,multiSend=True,maxParts=4,randomExtra=2));server.qq_rpc(dict(action='save',route=value))
        self.receive('你好')
        self.finish(program=False,message='第一句[[next]]第二句',replyPlan=dict(base=2,complexity='medium'))
        plan=json.loads(self.rows('im_qq_response_plans')[0]['body']);self.assertEqual(plan['method'],'hermes');self.assertEqual(plan['base'],2)
        self.assertTrue(2<=plan['target']<=4);self.h.mock_post.assert_not_called()
    def test_invalid_reply_plan_does_not_send_malformed_reply(self):
        self.receive('你好');self.finish(program=False,message='hello',replyPlan=dict(base=True,complexity='simple'))
        self.assertTrue(self.f.events()[0]['delivery_kind'].startswith('fallback-'))
    def test_records_link_actual_tool_task_and_hermes_source(self):
        self.receive();self.finish()
        b=server.qq_rpc(dict(action='records',id='route'))['records'][0]['backendStatus']
        self.assertTrue(b['toolChoiceWithReply']);self.assertTrue(b['programAllowed']);self.assertEqual(b['toolTaskId'],self.rows('ws_jobs')[0]['id'])
    def fail_and_repair(self):
        value=dict(self.value,expectedRevision=3,pythonRepair=True);server.qq_rpc(dict(action='save',route=value))
        self.receive();self.finish()
        with server.db() as c:job=server.ws_claim(c,'fixture-host')['job']
        self.assertIsNotNone(job)
        with server.db() as c:server.ws_complete(c,dict(id=job['id'],claim=job['claim'],result=dict(ok=False,error='NameError: fixture_missing')), 'fixture-host')
        server.ws_repair_tick();return job
    def test_opted_in_single_repair_uses_hermes_and_preserves_original(self):
        parent=self.fail_and_repair();self.h.mock_post.assert_not_called()
        rows=self.rows('ws_jobs');self.assertEqual(len(rows),2);self.assertEqual(rows[0]['code'],parent['code'])
        child=next(r for r in rows if r['id']!=parent['id']);self.assertEqual(child['state'],'generating');self.assertEqual(child['source'],'qq')
        self.assertEqual(len(self.rows('hm_jobs')),2)
        with server.db() as c:self.assertTrue(server.ws_repair_active(c,parent['id']))
        server.ws_repair_tick();self.assertEqual(len(self.rows('hm_jobs')),2)
    def test_pause_during_repair_generation_cancels_child_before_execution(self):
        parent=self.fail_and_repair();server.qq_rpc(dict(action='pause',id='route',revision=4));server.ws_hermes_tick()
        children=[r for r in self.rows('ws_jobs') if r['id']!=parent['id']];self.assertEqual(children[0]['state'],'cancelled')
    def test_failed_hermes_repair_is_reported_without_further_attempt(self):
        parent=self.fail_and_repair()
        with server.db() as c:c.execute("UPDATE hm_jobs SET state='completed',output='invalid' WHERE state='queued'")
        server.ws_hermes_tick();server.ws_repair_tick();self.assertEqual(len(self.rows('hm_jobs')),2)
        with server.db() as c:self.assertFalse(server.ws_repair_active(c,parent['id']))
        self.assertEqual(self.rows('ws_repairs')[0]['state'],'failed')
    def test_native_repair_completion_keeps_delivery_at_original_root(self):
        parent=self.fail_and_repair()
        with server.db() as c:c.execute("UPDATE hm_jobs SET state='completed',output=? WHERE state='queued'",(json.dumps(dict(title='修正版',code="open('/output/repaired.txt','w').write('ok')")),))
        server.ws_hermes_tick()
        with server.db() as c:
            child=server.ws_claim(c,'fixture-host')['job'];self.assertNotEqual(child['id'],parent['id'])
            server.ws_complete(c,dict(id=child['id'],claim=child['claim'],result=dict(ok=True,files=[dict(name='repaired.txt',data=__import__('base64').b64encode(b'ok').decode())])), 'fixture-host')
            flow=server.ws_flow(c,parent['id']);self.assertEqual(flow['displayState'],'repaired');self.assertEqual(flow['files'][0]['jobId'],child['id'])


class QqHermesToolRecoveryTests(unittest.TestCase):
    def setUp(self):self.f=QqHermesToolsTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def test_restart_keeps_known_hermes_repair_request_and_original_program(self):
        root=self.f.fail_and_repair();before=self.f.rows('hm_jobs')
        server.init()
        with server.db() as c:server.ws_recover_generations(c)
        self.assertEqual(self.f.rows('hm_jobs'),before)
        children=[r for r in self.f.rows('ws_jobs') if r['id']!=root['id']];self.assertEqual(children[0]['state'],'generating')
        server.ws_repair_tick();self.assertEqual(len(self.f.rows('hm_jobs')),2)
    def test_restart_still_marks_untracked_cloud_generation_interrupted(self):
        with server.db() as c:
            c.execute("INSERT INTO ws_jobs(id,source,route,revision,sender,title,code,state,created) VALUES(?,'phone','',0,'','cloud','','generating',?)",(str(server.uuid.uuid4()),server.time.time()))
            server.ws_recover_generations(c)
        self.assertEqual(self.f.rows('ws_jobs')[0]['state'],'failed')
    def test_restart_keeps_phone_hermes_generation_original_too(self):
        identity=str(server.uuid.uuid4());server.ws_owner_rpc(dict(action='create',id=identity,prompt='画一个小图',generationBackend='hermes'))
        with server.db() as c:server.ws_recover_generations(c)
        self.assertEqual(self.f.rows('ws_jobs')[0]['state'],'generating');self.assertEqual(len(self.f.rows('hm_jobs')),1)
    def test_qq_tool_does_not_consume_phone_creation_budget(self):
        self.f.receive();self.f.finish();self.assertFalse(self.f.rows('ws_daily'))
    def test_group_sender_can_create_but_other_member_cannot_stop_it(self):
        value=dict(self.f.value,id='group-route',expectedRevision=0,kind='group',peer='90000',allowedUsers=['20000','30000']);server.qq_rpc(dict(action='save',route=value))
        self.f.f.receive(kind='group',peer='90000',segments=[dict(type='at',data=dict(qq='10000')),dict(type='text',data=dict(text='画一张普拉娜'))])
        self.f.h.tick();self.f.h.tick();self.f.finish()
        self.assertEqual(len(self.f.rows('ws_jobs')),1)
        with server.db() as c:result=server.ws_run_task_command(c,next(r for r in server.qq_state()['routes'] if r['id']=='group-route'),'30000',dict(action='stop',id=''))
        self.assertIn('没有找到',result);self.assertEqual(self.f.rows('ws_jobs')[0]['state'],'queued')
    def test_private_proactive_program_runs_only_with_enabled_capability(self):
        value=dict(self.f.value,expectedRevision=3,proactive=dict(enabled=True,min=1,max=1,start=0,end=23,limit=10,maxUnanswered=5,focus='草莓牛奶',groupConsent=False));server.qq_rpc(dict(action='save',route=value))
        with server.db() as c:c.execute('UPDATE im_qq_outreach SET next_due=?',(server.time.time()-1,))
        server.qq_schedule_proactive();self.f.h.tick();self.f.h.tick();self.f.finish()
        self.assertEqual(len(self.f.rows('ws_jobs')),1);self.assertEqual(len(self.f.rows('ws_proactive')),1)
        with server.db() as c:self.assertTrue(server.ws_allowed(c,self.f.rows('ws_jobs')[0]))
        self.f.h.mock_post.assert_not_called()
    def test_group_proactive_model_cannot_smuggle_program(self):
        snapshot=dict(planning=True,workshop=dict(allowed=False,required=False),fingerprint='fixture')
        raw=json.dumps(dict(message='hi',program=dict(title='x',code='x')))
        with self.assertRaises(ValueError):server.qq_hermes_program_reply(self.f.route(),snapshot,raw)
    def test_original_hermes_return_can_be_read_without_new_submission(self):
        self.f.receive();self.f.finish()
        record=server.qq_rpc(dict(action='records',id='route'))['records'][0]['backendStatus']
        raw=server.hm_owner(dict(action='hermes-get',id=record['jobId'],thread=record['thread']))
        self.assertIn('program',raw['job']['output']);self.assertEqual(len(self.f.rows('hm_jobs')),1)
    def test_invalid_program_status_does_not_wait_for_submission_forever(self):
        self.f.receive();self.f.h.complete('{"message":"ok","program":{"title":"x"}}');self.f.h.tick()
        with server.db() as c:text=server.ws_run_task_command(c,self.f.route(),'20000',dict(action='status',id=''))
        self.assertIn('已处理结束',text);self.assertNotIn('等待校验',text);self.assertFalse(self.f.rows('ws_jobs'))
    def test_stopped_generation_query_reports_terminal_without_extra_inference(self):
        self.f.receive()
        with server.db() as c:
            server.ws_run_task_command(c,self.f.route(),'20000',dict(action='stop',id=''))
            text=server.ws_run_task_command(c,self.f.route(),'20000',dict(action='status',id=''))
        self.assertIn('本轮制作已停止',text);self.assertEqual(len(self.f.rows('hm_jobs')),1)
    def test_stopped_repair_never_executes_hermes_late_output(self):
        root=self.f.fail_and_repair()
        with server.db() as c:
            server.ws_cancel_flow(c,root['id'])
            c.execute("UPDATE hm_jobs SET state='completed',output=? WHERE state IN ('queued','cancelled','stopping')",(json.dumps(dict(title='late',code='x')),))
        server.ws_hermes_tick()
        children=[r for r in self.f.rows('ws_jobs') if r['id']!=root['id']];self.assertEqual(children[0]['state'],'cancelled')
    def test_repair_queue_capacity_does_not_fallback_to_cloud_or_phone_quota(self):
        root=self.f.fail_and_repair()
        self.assertFalse(self.f.rows('ws_daily'));self.f.h.mock_post.assert_not_called()
        self.assertEqual(self.f.rows('im_daily')[0]['attempts'],2)


class CrossFileTests(unittest.TestCase):
    def setUp(self):self.h=QqHermesToolsTests();self.h.setUp();self.f=self.h.f;self.mid=100
    def tearDown(self):self.h.tearDown()
    def send(self,text='',segments=None,**kw):
        self.mid+=1;self.f.receive(mid=self.mid,segments=segments or [dict(type='text',data=dict(text=text))],**kw);self.h.h.tick();self.h.h.tick()
    def rows(self,t):return self.h.rows(t)
    def import_text(self):self.send('/输入 data.csv\nname,value\nA,10\nB,20')
    def test_inline_input_is_receipted_without_model_or_execution(self):
        self.import_text();self.assertEqual(len(self.rows('im_input_workspace')),1);self.assertFalse(self.rows('hm_jobs'));self.assertFalse(self.rows('ws_jobs'))
        self.assertIn('尚未调用模型',self.f.events()[-1]['reply'])
    def test_import_does_not_swallow_immediately_following_goal(self):
        value=dict(self.h.value,expectedRevision=3,turns=dict(mergeSeconds=4,judgeEnabled=True,multiSend=True,maxParts=4,randomExtra=1));server.qq_rpc(dict(action='save',route=value))
        self.f.receive(mid=501,segments=[dict(type='text',data=dict(text='/输入 data.csv\nx,y\n1,2'))])
        self.f.receive(mid=502,segments=[dict(type='text',data=dict(text='读取这些数据画图'))])
        for _ in range(4):self.h.h.tick()
        self.assertEqual(len(self.rows('hm_jobs')),1);self.assertIn('读取这些数据画图',self.rows('hm_jobs')[0]['role_context'])
    def test_file_cdn_dns_cannot_resolve_to_loopback(self):
        import socket
        with patch.object(socket,'getaddrinfo',return_value=[(socket.AF_INET,socket.SOCK_STREAM,6,'',('127.0.0.1',443))]):
            with self.assertRaises(server.QqMediaError):server.qq_fetch_input_bytes('https://gzc-download.ftn.qq.com/file')
    def test_file_segment_is_downloaded_once_and_not_executed(self):
        with patch.object(server,'qq_fetch_input_bytes',return_value=b'x,y\n1,2') as download:
            self.send(segments=[dict(type='file',data=dict(name='data.csv',url='https://gzc-download.ftn.qq.com/file',size=9))])
            self.h.h.tick();self.assertEqual(download.call_count,1)
        self.assertEqual(self.rows('im_file_imports')[0]['state'],'complete');self.assertFalse(self.rows('hm_jobs'))
    def test_native_napcat_file_and_file_size_aliases(self):
        with patch.object(server,'qq_fetch_input_bytes',return_value=b'x,y\n1,2'):
            self.send(segments=[dict(type='file',data=dict(file='native.csv',url='https://gzc-download.ftn.qq.com/file',file_size=9))])
        self.assertIn('native.csv',self.rows('im_input_workspace')[0]['body'])
    def test_native_file_id_uses_private_file_url_api(self):
        self.f.mock_api.side_effect=lambda action,body,config:dict(user_id=10000) if action=='get_login_info' else dict(url='https://gzc-download.ftn.qq.com/file') if action=='get_private_file_url' else dict(message_id=90000)
        with patch.object(server,'qq_fetch_input_bytes',return_value=b'a,b'):
            self.send(segments=[dict(type='file',data=dict(name='data.csv',file_id='native-file',size=3))])
        self.assertEqual(len(self.rows('im_input_workspace')),1)
        call=next(c for c in self.f.mock_api.call_args_list if c.args[0]=='get_private_file_url');self.assertEqual(call.args[1]['user_id'],20000)
    def test_disabled_binding_never_downloads(self):
        server.qq_rpc(dict(action='python-permission',routeId='route',revision=3,enabled=False)) if False else None
        value=dict(self.h.value,expectedRevision=3,pythonWorkshop=False);server.qq_rpc(dict(action='save',route=value))
        with patch.object(server,'qq_fetch_input_bytes') as download:self.send(segments=[dict(type='file',data=dict(name='data.csv',url='https://gzc-download.ftn.qq.com/f'))]);download.assert_not_called()
        self.assertFalse(self.rows('im_input_workspace'))
    def test_bad_file_extension_never_downloads(self):
        with patch.object(server,'qq_fetch_input_bytes') as download:self.send(segments=[dict(type='file',data=dict(name='x.exe',url='https://gzc-download.ftn.qq.com/f'))]);download.assert_not_called()
        self.assertFalse(self.rows('im_input_workspace'))
    def test_private_ip_url_is_rejected_before_downloading(self):
        with patch.object(server,'qq_fetch_input_bytes') as download:self.send(segments=[dict(type='file',data=dict(name='a.txt',url='http://127.0.0.1/private'))]);download.assert_not_called()
        self.assertFalse(self.rows('im_input_workspace'))
    def test_oversized_file_is_rejected_before_downloading(self):
        with patch.object(server,'qq_fetch_input_bytes') as download:self.send(segments=[dict(type='file',data=dict(name='a.txt',size=1024*1024+1,url='https://gzc-download.ftn.qq.com/f'))]);download.assert_not_called()

    @staticmethod
    def attachment(name,raw,text=''):
        file=dict(type='file',data=dict(name=name,size=len(raw),url='https://gzc-download.ftn.qq.com/f'))
        return ([dict(type='text',data=dict(text=text))] if text else [])+[file]

    def test_qq_zip_lists_then_imports_only_selected_members(self):
        raw=self.office_zip({'样例/库存.txt':'库存 42','其他.txt':'不导入'})
        with patch.object(server,'qq_fetch_input_bytes',return_value=raw):
            self.send(segments=self.attachment('资料.zip',raw))
            self.assertEqual(self.rows('im_file_imports')[0]['state'],'listed')
            self.assertIn('样例/库存.txt',self.f.events()[-1]['reply'])
            self.assertFalse(self.rows('im_input_workspace'))
            self.send('/读取压缩包 样例/库存.txt')
            self.assertIn('5 分钟',self.f.events()[-1]['reply'])
            self.send(segments=self.attachment('资料.zip',raw))
        self.assertEqual(json.loads(self.rows('im_input_workspace')[0]['body']),{'库存.txt':'库存 42'})
        self.assertFalse(self.rows('hm_jobs'))

    def test_archive_rejects_unsafe_and_oversized_members(self):
        for filename,body in (('../库存.txt','库存'),('库存.txt',b'a'*(1024*1024+1))):
            with self.subTest(filename=filename),self.assertRaises(server.QqDocumentError):
                server.qq_archive_materials('zip',self.office_zip({filename:body}),[filename],server.time.monotonic()+10)

    def test_qq_archive_formats_with_real_native_decoder(self):
        import base64,ctypes.util,sys
        from pathlib import Path
        # Each archive contains only notes.txt with the bytes b'42\n'.
        fixtures={
            '7z':'N3q8ryccAAMXr6xlDQAAAAAAAABqAAAAAAAAAPNZD5cAGgx9Wqvf///3wgAAAQQGAAEJDQAHCwEAASMDAQEFXQAAgAAMAwAICgExKYbRAAAFAREVAG4AbwB0AGUAcwAuAHQAeAB0AAAAFAoBAItW2Qk5c90BEgoBAItW2Qk5c90BEwoBAItW2Qk5c90BFQYBACCAtoEAAA==',
            'rar':'UmFyIRoHAM+QcwAADQAAAAAAAACJO3QAgCkAAwAAAAMAAAADMSmG0QAAAAAUMAkApIEAAG5vdGVzLnR4dDQyCgSwewAABwA=',
        }
        for format,encoded in fixtures.items():
            raw=base64.b64decode(encoded)
            with self.subTest(format=format):
                windows_archive=Path(os.environ.get('SYSTEMROOT','C:/Windows'))/'System32'/'archiveint.dll'
                if sys.platform=='win32' and windows_archive.is_file():
                    with patch.object(ctypes.util,'find_library',return_value=str(windows_archive)):
                        self.assertEqual(server.qq_collect_archive(format,raw,['notes.txt']),(['notes.txt'],{'notes.txt':b'42\n'}))
                elif ctypes.util.find_library('archive'):
                    self.assertEqual(server.qq_archive_materials(format,raw,['notes.txt'],server.time.monotonic()+10),(['notes.txt'],{'notes.txt':'42\n'}))
                else:
                    with self.assertRaisesRegex(server.QqDocumentError,'缺少 libarchive'):
                        server.qq_archive_materials(format,raw,['notes.txt'],server.time.monotonic()+10)

    def test_qq_pdf_requested_page_range_is_kept_as_separate_copies(self):
        raw=b'%PDF-1.4\nfixture'
        def scan(data,extension,deadline,pages):
            return f'第 {pages[0]} 页有文字',True
        with patch.object(server,'qq_fetch_input_bytes',return_value=raw),patch.object(server,'qq_scan_excerpt',side_effect=scan):
            for page in (121,124):
                self.send(segments=self.attachment('长扫描.pdf',raw,f'/扫描页 {page}-{page+2}'))
        self.assertEqual(list(json.loads(self.rows('im_input_workspace')[0]['body'])),
                         ['长扫描-页121-123.txt','长扫描-页124-126.txt'])

    def test_qq_segments_include_the_tail_of_long_office_documents_and_resume_hermes(self):
        text='开头不要带入'+'甲'*19990+'本段最后是库存 42'
        raw=self.office_zip({'word/document.xml':f'<document><body><p><t>{text}</t></p></body></document>'})
        with patch.object(server,'qq_fetch_input_bytes',return_value=raw):
            self.send(segments=self.attachment('长文.docx',raw))
        self.send('/资料')
        self.assertIn('3 段',self.f.events()[-1]['reply'])
        self.send('研读第1份资料的第3段：库存是多少')
        context=self.rows('hm_jobs')[0]['role_context']
        self.assertIn('库存 42',context)
        self.assertIn('库存是多少',context)
        self.assertNotIn('开头不要带入',context)
        self.h.finish(program=False,message='库存是 42。')
        self.assertIn('第 3/3 段',self.f.events()[-1]['reply'])
        self.assertIn('库存是 42',self.f.events()[-1]['reply'])
        self.assertEqual(len(self.rows('hm_jobs')),1)

    def test_qq_group_original_transfer_is_one_shot_for_the_owner(self):
        route=dict(self.h.value,id='group-route',kind='group',peer='90000',expectedRevision=0,allowedUsers=['20000','30000'])
        server.qq_rpc(dict(action='save',route=route))
        group=dict(kind='group',peer='90000')
        command=[dict(type='at',data=dict(qq='10000')),dict(type='text',data=dict(text='/中转接收'))]
        raw=b'x'* (9*1024*1024)
        attachment=self.attachment('原件.bin',raw)
        with patch.object(server,'qq_social_owner',return_value='20000'),patch.object(server,'qq_attachment_bytes',return_value=raw) as download,patch.object(server,'transfer_publish_bytes',return_value={'file':{'state':'complete'}}) as publish:
            self.send(segments=command,sender='30000',**group)
            self.assertIn('仅限',self.f.events()[-1]['reply'])
            self.send(segments=command,**group)
            self.send(segments=attachment,sender='30000',**group)
            download.assert_not_called()
            self.send(segments=attachment,**group)
            self.send(segments=attachment,**group)
            download.assert_called_once()
            self.assertEqual(download.call_args.args[-1],32*1024*1024)
            publish.assert_called_once()
            self.assertNotIn(publish.call_args.args[0],self.f.events()[-1]['reply'])
        self.assertFalse(self.rows('im_transfer_inbox'))
    def test_utf8_and_gb18030_are_supported(self):
        for encoding in ('utf-8-sig','gb18030','utf-16'):self.assertEqual(server.qq_decode_input('数据.csv','姓名,金额\n甲,3'.encode(encoding))['数据.csv'],'姓名,金额\n甲,3')

    def test_html_import_extracts_visible_text_with_source_hash(self):
        raw=b'<head><title>private</title></head><body><p>stock <b>available</b></p><script>ignored</script><p>next</p></body>'
        with patch.object(server,'qq_fetch_input_bytes',return_value=raw):
            self.send(segments=[dict(type='file',data=dict(name='report.html',size=len(raw),url='https://gzc-download.ftn.qq.com/report'))])
        text=next(iter(json.loads(self.rows('im_input_workspace')[0]['body']).values()))
        self.assertIn('stock available\nnext',text)
        self.assertIn(hashlib.sha256(raw).hexdigest(),text)
        self.assertNotIn('private',text)
        self.assertNotIn('ignored',text)

    def test_document_commands_read_search_export_and_remove(self):
        self.import_text()
        self.send('/输入 notes.txt\n库存不足')
        history=self.rows('im_history')
        self.send('/资料')
        self.assertIn('1. data.csv',self.f.events()[-1]['reply'])
        self.send('/读取 1 2')
        self.assertIn('2 | A,10',self.f.events()[-1]['reply'])
        self.send('/查找 a 库存')
        self.assertIn('第 2 行 | A,10',self.f.events()[-1]['reply'])
        self.assertIn('库存不足',self.f.events()[-1]['reply'])
        self.send('/导出资料 A')
        server.ws_delivery_tick()
        server.ws_delivery_tick()
        import io, zipfile
        with zipfile.ZipFile(io.BytesIO(self.rows('ws_files')[0]['data'])) as archive:
            self.assertEqual(archive.read('01-matches.txt').decode(), '1 | name,value\n2 | A,10')
            manifest=json.loads(archive.read('kivotos-manifest.json'))
        self.assertEqual([item['matchCount'] for item in manifest['documents']],[2,0])
        self.assertEqual(sum(call.args[0]=='upload_private_file' for call in self.f.mock_api.call_args_list),1)
        self.send('/移除资料 data.csv')
        self.assertEqual(json.loads(self.rows('im_input_workspace')[0]['body']),{'notes.txt':'库存不足'})
        self.assertEqual(self.rows('im_history'),history)

    def native_read_worker(self):
        code=server.hm_owner(dict(action='hermes-pair'))['code']
        token=server.hm_worker(dict(action='pair',code=code),'')['token']
        return 'Bearer '+token,dict(action='work',ready=False,linkVersion=6,
            nativeCatalog=dict(version=1,ready=True,reason='ready',source='a'*40,tools=[],checkedAt=server.time.time()))

    def test_native_research_freezes_copy_and_publishes_only_one_report(self):
        self.import_text()
        history=self.rows('im_history')
        self.send('/原生研读 A')
        self.send('/研读进度')
        self.assertIn('等待',self.f.events()[-1]['reply'])
        self.send('/移除资料 data.csv')
        auth,work=self.native_read_worker()
        job=server.hm_worker(work,auth)['job']
        source=job['context']['files'][0]
        self.assertIn('A,10',source['text'])
        raw=source['text'].encode('utf-8')
        doc=dict(name=source['name'],sha256=hashlib.sha256(raw).hexdigest(),size=len(raw),
                 content='2 | A,10',totalLines=3,matchCount=2,shownMatches=1,scanComplete=True)
        output=dict(schema='kivotos-hermes-native-result-v1',operation='readset',tool='hermes.file_operations.native_read',
                    keywords='A',searchScope='selected-copy-full-text',documents=[doc],modelCalled=False)
        server.hm_worker(dict(action='update',id=job['id'],claim=job['claim'],seq=1,state='completed',
                              runId='native-fixture',output=json.dumps(output)),auth)
        server.ws_delivery_tick()
        server.ws_delivery_tick()
        self.assertIn('2 | A,10',self.rows('ws_files')[0]['data'].decode())
        self.assertEqual(self.rows('im_qq_native_reads')[0]['state'],'published')
        self.assertEqual(sum(call.args[0]=='upload_private_file' for call in self.f.mock_api.call_args_list),1)
        self.assertEqual(self.rows('im_history'),history)

    def test_cancelled_native_research_cannot_be_claimed(self):
        self.import_text()
        self.send('/原生研读 A')
        self.send('/取消研读')
        auth,work=self.native_read_worker()
        self.assertIsNone(server.hm_worker(work,auth)['job'])
        self.assertEqual(self.rows('hm_jobs')[0]['state'],'cancelled')
        self.assertFalse(self.rows('ws_files'))

    def test_natural_requests_find_export_and_continue_across_long_document(self):
        raw=('普通资料\n'*2600+'库存红线是 30 件\n').encode()
        with patch.object(server,'qq_fetch_input_bytes',return_value=raw):
            self.send(segments=[
                dict(type='file',data=dict(name='长资料.txt',size=len(raw),url='https://gzc-download.ftn.qq.com/file')),
                dict(type='text',data=dict(text='读一下刚发的文件')),
            ])
        self.assertIn('1 | 普通资料',self.f.events()[-1]['reply'])
        self.send('继续读')
        self.assertIn('21 | 普通资料',self.f.events()[-1]['reply'])
        self.send('在资料里找库存红线')
        self.assertIn('第 2601 行',self.f.events()[-1]['reply'])
        self.send('把刚才的命中打包给我')
        server.ws_delivery_tick()
        import io,zipfile
        with zipfile.ZipFile(io.BytesIO(self.rows('ws_files')[0]['data'])) as archive:
            self.assertIn('2601 | 库存红线是 30 件',archive.read('01-matches.txt').decode())
        self.h.h.mock_post.assert_not_called()

    def test_failed_new_attachment_never_reads_an_older_ocr_copy(self):
        self.send('/输入 图片-1-正文.txt\n【图片 OCR，请核对】\n旧测试图片的数据')
        self.send('读一下刚发的文件')
        self.assertIn('旧测试图片的数据',self.f.events()[-1]['reply'])
        segments=[dict(type='file',data=dict(file='QQ测试1-库存红线.txt',file_id='file-id',file_size='3500',url='https://gzc-download.ftn.qq.com/expired'))]
        with patch.object(server,'qq_fetch_input_bytes',side_effect=server.QqMediaError('media-denied')):
            self.send(segments=segments)
        self.assertIn('下载地址已失效或拒绝访问',self.f.events()[-1]['reply'])
        for message in ('读一下刚发的文件','总结刚发的文件','在刚发的文件里找测试',
                        '先读取刚发的文件保存成 CSV，然后读取 CSV 画图'):
            self.send(message)
            self.assertIn('刚发的附件没有导入成功',self.f.events()[-1]['reply'])
            self.assertNotIn('旧测试图片的数据',self.f.events()[-1]['reply'])
        self.send('继续读')
        self.assertIn('没有可继续的资料页',self.f.events()[-1]['reply'])
        self.assertFalse(self.rows('ws_workflows'))
        self.h.h.mock_post.assert_not_called()

    def test_expired_callback_link_is_resolved_once_and_latest_uses_import_receipt(self):
        self.import_text()
        self.f.mock_api.side_effect=lambda action,body,config:dict(user_id=10000) if action=='get_login_info' else dict(url='https://gzc-download.ftn.qq.com/fresh') if action=='get_private_file_url' else dict(message_id=90000)
        original='库存红线为 30 件'.encode('utf-8')
        with patch.object(server,'qq_fetch_input_bytes',side_effect=[server.QqMediaError('media-denied'),original]) as download:
            self.send(segments=[dict(type='file',data=dict(file='QQ测试1-库存红线.txt',file_id='file-id',file_size=str(len(original)),url='https://gzc-download.ftn.qq.com/stale'))])
        self.assertEqual(download.call_count,2)
        self.assertEqual(sum(call.args[0]=='get_private_file_url' for call in self.f.mock_api.call_args_list),1)
        receipt=json.loads(self.rows('im_file_imports')[0]['body'])
        self.assertEqual(receipt,{'names':['QQ测试1-库存红线.txt']})
        self.send('读一下刚发的文件')
        self.assertIn('库存红线为 30 件',self.f.events()[-1]['reply'])
        self.assertNotIn('A,10',self.f.events()[-1]['reply'])
        self.send('/移除资料 QQ测试1-库存红线.txt')
        self.send('读一下刚发的文件')
        self.assertIn('刚发的资料副本已移除',self.f.events()[-1]['reply'])

    def test_napcat_stream_fallback_checks_file_identity_and_byte_count(self):
        import base64,io
        name='QQ测试1-库存红线.txt'
        original='库存红线为 30 件'.encode('utf-8')
        identity='A'*36
        packets=[
            dict(type='stream',data_type='file_info',file_name=name,file_size=len(original)),
            dict(type='stream',data_type='file_chunk',index=0,data=base64.b64encode(original).decode(),size=len(original)),
            dict(type='response',data_type='file_complete',total_chunks=1,total_bytes=len(original)),
        ]
        def response(frames):
            data=b''.join(json.dumps(dict(status='ok',retcode=0,stream='stream-action',data=frame)).encode()+b'\r\n\r\n' for frame in frames)
            stream=io.BytesIO(data)
            stream.status=200
            return stream
        with patch('http.client.HTTPConnection') as connect:
            connection=connect.return_value
            connection.sock=None
            connection.getresponse.return_value=response(packets)
            self.send(segments=[dict(type='file',data=dict(file=name,file_id=identity,file_size=str(len(original))))])
            connect.assert_called_once_with('127.0.0.1',3000,timeout=12)
            self.assertEqual(connection.request.call_args.args[:2],('POST','/download_file_stream'))
            self.assertEqual(json.loads(connection.request.call_args.args[2])['file_id'],identity)
            connection.getresponse.return_value=response(packets[:-1])
            with self.assertRaises(ValueError):
                server.qq_attachment_stream(identity,name,len(original),{'apiToken':'fixture'},4096)
        self.send('读一下刚发的文件')
        self.assertIn('库存红线为 30 件',self.f.events()[-1]['reply'])

    def test_ambiguous_request_has_typed_model_fallback_and_no_document_content(self):
        self.import_text()
        def model(url,data,headers,timeout):
            payload=json.loads(data)
            self.assertEqual(json.loads(payload['messages'][-1]['content'])['availableDocuments'],1)
            self.assertNotIn('A,10',str(payload))
            return json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content='{"action":"search","query":"A,10"}'))])).encode()
        with patch.object(server,'post',side_effect=model) as request:
            self.send('这份文件里面有没有记录A那一行')
            request.assert_called_once()
        self.assertIn('第 2 行 | A,10',self.f.events()[-1]['reply'])
        with patch.object(server,'post',return_value=json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content='{"action":"remove","query":"data.csv"}'))])).encode()):
            self.send('这份文件里面还有哪些内容')
        self.assertIn('没确定',self.f.events()[-1]['reply'])
        self.assertIn('data.csv',self.rows('im_input_workspace')[0]['body'])

    def test_natural_workflow_draft_and_short_confirmation(self):
        message='先把 A=10、B=20 保存成 CSV，然后读取 CSV 画中文柱状图，并生成汇总 CSV'
        expected='/流程 无资料\n把 A=10、B=20 保存成 CSV\n读取 CSV 画中文柱状图，并生成汇总 CSV'
        for sample in (message,'“'+message,'“'+message+'”','「'+message+'」'):
            self.assertEqual(server.qq_natural_request(sample),expected)
        self.assertFalse(server.qq_natural_request('帮我转述“'+message+'”'))
        self.assertFalse(server.qq_natural_request('“把资料打包给我”'))
        self.send('“'+message)
        self.assertEqual(self.rows('ws_workflows')[0]['state'],'draft')
        self.assertFalse(self.rows('ws_jobs'))
        self.send('确认')
        self.assertEqual(self.rows('ws_workflows')[0]['state'],'running')
        self.send('流程到哪了')
        self.assertIn(self.rows('ws_workflows')[0]['id'][:8],self.f.events()[-1]['reply'])
        self.h.h.mock_post.assert_not_called()

    def test_natural_hermes_document_answer_reuses_frozen_original(self):
        self.import_text()
        self.send('总结一下这些文件')
        self.h.h.tick()
        self.assertIn('A,10',self.rows('hm_jobs')[0]['role_context'])
        code=server.hm_owner(dict(action='hermes-pair'))['code']
        token=server.hm_worker(dict(action='pair',code=code),'')['token']
        auth='Bearer '+token
        job=server.hm_worker(dict(action='work',ready=True,linkVersion=2),auth)['job']
        server.hm_worker(dict(action='update',id=job['id'],claim=job['claim'],seq=1,state='completed',
                              runId='test',output='{"message":"库存 A 有10，B 有20。"}'),auth)
        self.h.h.tick()
        self.h.h.tick()
        self.assertIn('库存 A 有10',self.f.events()[-1]['reply'])
        self.assertEqual(len(self.rows('hm_jobs')),1)
        self.h.h.mock_post.assert_not_called()

    def test_pdf_text_and_ocr_have_separate_page_labels(self):
        import subprocess
        def fixture(command,**kwargs):
            binary=next(part for part in command if part in ('pdfinfo','pdftotext','pdftoppm','tesseract'))
            value={'pdfinfo':b'Pages:          2\nEncrypted:      no\n',
                   'pdftotext':b'Inventory page\n\f\f',
                   'pdftoppm':b'',
                   'tesseract':'扫描件上的库存'.encode()}[binary]
            kwargs['stdout'].write(value)
        raw=b'%PDF-1.4\nfixture'
        with patch('shutil.which',side_effect=lambda name:name if name!='prlimit' else None),patch.object(subprocess,'run',side_effect=fixture) as run:
            text=server.qq_decode_input('库存.pdf',raw,research=True)['库存-正文.txt']
        self.assertIn(hashlib.sha256(raw).hexdigest(),text)
        self.assertIn('第 1 / 2 页 · 文字层',text)
        self.assertIn('第 2 / 2 页 · OCR',text)
        self.assertIn('扫描件上的库存',text)
        self.assertEqual(run.call_count,4)

    def test_explicit_cloud_summary_receives_end_of_long_extracted_text_once(self):
        raw=('开头\n'+'中段材料\n'*6000+'末尾检查项 9915').encode()
        with patch.object(server,'qq_fetch_input_bytes',return_value=raw):
            self.send(segments=[dict(type='file',data=dict(name='长资料.txt',size=len(raw),url='https://gzc-download.ftn.qq.com/file'))])
        def model(url,data,headers,timeout):
            payload=json.loads(data)
            document=json.loads(payload['messages'][-1]['content'])['documents'][0]
            self.assertTrue(document['text'].endswith('末尾检查项 9915'))
            self.assertNotIn('tools',payload)
            return json.dumps(dict(choices=[dict(finish_reason='stop',message=dict(content='末尾有检查项 9915。'))])).encode()
        with patch.object(server,'post',side_effect=model) as request:
            self.send('用 DeepSeek 总结刚发的文件')
            request.assert_called_once()
        self.assertIn('9915',self.f.events()[-1]['reply'])
        self.assertFalse(self.rows('hm_jobs'))

    def test_real_pdf_and_scanned_pdf_when_native_programs_are_installed(self):
        import re,shutil,subprocess,tempfile,zlib
        from pathlib import Path
        if not all(shutil.which(name) for name in ('pdfinfo','pdftotext','pdftoppm','tesseract')):
            with patch('shutil.which',return_value=None),self.assertRaisesRegex(server.QqDocumentError,'服务器缺少 pdfinfo'):
                server.qq_scan_excerpt(b'%PDF-1.4','pdf')
            return

        def stream(data,metadata=b''):
            return b'<< /Length '+str(len(data)).encode()+b' '+metadata+b' >>\nstream\n'+data+b'\nendstream'

        def pdf(resources,content,extra):
            items=[b'<< /Type /Catalog /Pages 2 0 R >>',
                   b'<< /Type /Pages /Count 1 /Kids [3 0 R] >>',
                   b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 500 300] /Contents 4 0 R /Resources '+resources+b' >>',
                   stream(content),extra]
            result=b'%PDF-1.4\n';offsets=[]
            for i,item in enumerate(items,1):
                offsets.append(len(result))
                result+=f'{i} 0 obj\n'.encode()+item+b'\nendobj\n'
            start=len(result)
            result+=b'xref\n0 6\n0000000000 65535 f \n'+b''.join(f'{offset:010d} 00000 n \n'.encode() for offset in offsets)
            return result+f'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n{start}\n%%EOF\n'.encode()

        text_pdf=pdf(b'<< /Font << /F 5 0 R >> >>',b'BT /F 34 Tf 30 155 Td (Inventory 9915) Tj ET',
                     b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>')
        self.assertIn('Inventory 9915',server.qq_scan_excerpt(text_pdf,'pdf')[0])
        langs=subprocess.check_output(['tesseract','--list-langs'],stderr=subprocess.DEVNULL).splitlines()
        if not {b'eng',b'chi_sim'}<=set(langs):
            with patch.object(subprocess,'run',side_effect=subprocess.CalledProcessError(1,'tesseract')),self.assertRaisesRegex(server.QqDocumentError,'图片 OCR 未完成'):
                server.qq_scan_excerpt(b'\x89PNG\r\n\x1a\n','png')
            return
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/'input.pdf';path.write_bytes(text_pdf);prefix=path.with_suffix('')
            subprocess.run(['pdftoppm','-r','144','-gray','-singlefile',str(path),str(prefix)],check=True,timeout=10)
            data=prefix.with_suffix('.pgm').read_bytes()
        match=re.match(rb'P5\s+(\d+)\s+(\d+)\s+255\n',data)
        self.assertIsNotNone(match)
        image=stream(zlib.compress(data[match.end():]),b'/Type /XObject /Subtype /Image /ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /FlateDecode /Width '+match[1]+b' /Height '+match[2])
        scan=pdf(b'<< /XObject << /I 5 0 R >> >>',b'q 500 0 0 300 0 0 cm /I Do Q',image)
        text,_=server.qq_scan_excerpt(scan,'pdf')
        self.assertIn('OCR，请核对',text)
        self.assertIn('9915',text)

    def test_image_caption_uses_local_ocr_and_returns_preview(self):
        with patch.object(server,'qq_fetch_input_bytes',return_value=b'\x89PNG\r\n\x1a\nfixture'),patch.object(server,'qq_scan_excerpt',return_value=('【图片 OCR，请核对】\n库存 30',False)) as ocr:
            self.send(segments=[dict(type='image',data=dict(url='https://gchat.qpic.cn/test')),dict(type='text',data=dict(text='识别图片里的文字'))])
        ocr.assert_called_once()
        self.assertIn('库存 30',self.f.events()[-1]['reply'])
        self.h.h.mock_post.assert_not_called()
    def test_binary_and_character_limits_are_enforced(self):
        for data in (b'a\0b',b'X'*6001,b'X'*32769):
            with self.assertRaises(AssertionError):server.qq_decode_input('a.txt',data)
    @staticmethod
    def office_zip(parts):
        import io, zipfile
        buffer=io.BytesIO()
        with zipfile.ZipFile(buffer,'w',zipfile.ZIP_DEFLATED) as package:
            for name,text in parts.items():
                package.writestr(name,text)
        return buffer.getvalue()

    def test_qq_docx_keeps_text_with_provenance_and_requires_next_request(self):
        raw=self.office_zip({'word/document.xml':
            '<w:document xmlns:w="word"><w:body><w:p><w:r><w:t>库存不足</w:t></w:r></w:p></w:body></w:document>'})
        with patch.object(server,'qq_fetch_input_bytes',return_value=raw) as download:
            self.send(segments=[dict(type='file',data=dict(name='报告.docx',size=len(raw),url='https://gzc-download.ftn.qq.com/report'))])
            self.assertEqual(download.call_args.kwargs['max_bytes'],server.QQ_OFFICE_INPUT_BYTES)
        stored=json.loads(self.rows('im_input_workspace')[0]['body'])
        self.assertIn('库存不足',stored['报告-正文.txt'])
        self.assertIn(hashlib.sha256(raw).hexdigest(),stored['报告-正文.txt'])
        self.assertFalse(self.rows('hm_jobs'))
        self.assertFalse(self.rows('ws_jobs'))
        self.send('研读刚发的文档，指出库存风险')
        self.assertIn('库存不足',self.rows('hm_jobs')[0]['role_context'])

    def test_qq_extracts_real_xlsx_values_and_pptx_visible_text(self):
        xlsx=self.office_zip({
            'xl/sharedStrings.xml':'<sst><si><t>库存</t></si></sst>',
            'xl/worksheets/sheet1.xml':'<worksheet><sheetData><row><c r="A1" t="s"><v>0</v></c><c r="B1"><f>2+3</f><v>5</v></c><c r="C1" t="inlineStr"><is><t>甲方</t></is></c></row></sheetData></worksheet>'
        })
        pptx=self.office_zip({'ppt/slides/slide1.xml':'<slide><p><t>季度风险</t></p></slide>'})
        text=server.qq_decode_input('表.xlsx',xlsx)['表-正文.txt']
        self.assertIn('A1=库存',text);self.assertIn('B1=5 [公式缓存]',text);self.assertIn('C1=甲方',text)
        self.assertIn('季度风险',server.qq_decode_input('演示.pptx',pptx)['演示-正文.txt'])

    def test_qq_marks_excerpt_and_rejects_xml_entities(self):
        content='甲'*5500
        long=self.office_zip({'word/document.xml':f'<document><body><p><t>{content}</t></p></body></document>'})
        text=server.qq_decode_input('长文.docx',long)['长文-正文.txt']
        self.assertIn('正文已截取',text);self.assertLess(len(text),len(content))
        unsafe=self.office_zip({'word/document.xml':'<!DOCTYPE x [<!ENTITY y "SECRET">]><document><body><p><t>&y;</t></p></body></document>'})
        with self.assertRaises(AssertionError):
            server.qq_decode_input('文档.docx',unsafe)

    def test_list_and_clear_do_not_consume_model_quota(self):
        self.import_text();self.send('/输入文件');self.assertIn('data.csv',self.f.events()[-1]['reply']);self.send('/清空输入')
        self.assertFalse(self.rows('im_input_workspace'));self.assertFalse(self.rows('im_daily'));self.assertFalse(self.rows('hm_jobs'))
    def test_import_does_not_merge_into_other_messages_when_batch_enabled(self):
        value=dict(self.h.value,expectedRevision=3,turns=dict(mergeSeconds=4,judgeEnabled=True,multiSend=True,maxParts=4,randomExtra=1));server.qq_rpc(dict(action='save',route=value))
        self.import_text();self.assertEqual(self.f.events()[-1]['state'],'sent');self.assertFalse(self.f.events()[-1]['batch_root'])
    def test_hermes_receives_frozen_data_and_program_has_input_dictionary(self):
        self.import_text();self.send('请读取数据画个图');self.h.finish()
        self.assertIn('INPUT_FILES = json.loads',self.rows('ws_jobs')[0]['code'])
        self.assertIn('data.csv',self.rows('hm_jobs')[0]['role_context']);self.assertEqual(len(self.rows('ws_inputs')),1)
    def test_clearing_staging_does_not_change_submitted_frozen_input(self):
        self.import_text();self.send('读取数据画图')
        with server.db() as c:c.execute('DELETE FROM im_input_workspace')
        self.h.finish();self.assertIn('data.csv',self.rows('ws_inputs')[0]['body'])
    def test_other_sender_never_gets_input(self):
        self.import_text()
        with server.db() as c:
            route=dict(self.h.route(),_reply_event='other-event')
            self.assertEqual(server.qq_input_snapshot(c,route,'30000'),{})
    def test_proactive_does_not_use_staged_files(self):
        self.import_text()
        with server.db() as c:self.assertEqual(server.qq_input_snapshot(c,dict(self.h.route(),_reply_event='proactive',_proactive=True),'20000'),{})
    def test_expired_and_republished_staging_is_not_used(self):
        self.import_text();self.f.clock.return_value+=86401
        with server.db() as c:self.assertEqual(server.qq_input_snapshot(c,dict(self.h.route(),_reply_event='expired'),'20000'),{})
    def test_failed_import_preserves_previous_data(self):
        self.import_text();before=self.rows('im_input_workspace')[0]['body'];self.send('/输入 bad.exe\nnew')
        self.assertEqual(self.rows('im_input_workspace')[0]['body'],before)
    def test_restart_does_not_download_unknown_import_again(self):
        self.f.receive(mid=99,segments=[dict(type='file',data=dict(name='a.csv',url='https://gzc-download.ftn.qq.com/f'))])
        with server.db() as c:c.execute("UPDATE im_file_imports SET state='reading'")
        server.init()
        with patch.object(server,'qq_fetch_input_bytes') as download:self.h.h.tick();download.assert_not_called()
    def test_phone_continuation_is_read_only_and_contains_actual_input(self):
        self.import_text();self.send('读取数据画图');self.h.finish();job=self.rows('ws_jobs')[0]
        before=len(self.rows('ws_jobs'));result=server.ws_owner_rpc(dict(action='continuation-inputs',id=job['id']))
        self.assertTrue(result['readOnly']);self.assertFalse(result['taskCreated']);self.assertEqual(result['inputs'][0]['name'],'data.csv');self.assertEqual(len(self.rows('ws_jobs')),before)
    def test_qq_cloud_generation_also_injects_original_input(self):
        self.import_text();value=dict(self.h.value,expectedRevision=3,replyBackend='deepseek');server.qq_rpc(dict(action='save',route=value));self.import_text()
        self.h.h.mock_post.side_effect=None;self.h.h.mock_post.return_value=json.dumps(dict(choices=[dict(finish_reason='tool_calls',message=dict(tool_calls=[dict(type='function',function=dict(name='python_workshop',arguments=json.dumps(dict(title='图',code="print(INPUT_FILES['data.csv'])"))))]))])).encode()
        self.send('读取数据画图');self.assertIn('INPUT_FILES = json.loads',self.rows('ws_jobs')[0]['code'])
    def test_continuation_only_offers_text_outputs_and_verifies_hash(self):
        self.import_text();self.send('读取数据画图');self.h.finish();job=self.rows('ws_jobs')[0]
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(job['id'],))
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,?,?,?,?,?)',(job['id'],0,'result.csv','text/csv',b'x,y',__import__('hashlib').sha256(b'x,y').hexdigest()))
        result=server.ws_owner_rpc(dict(action='continuation-inputs',id=job['id']));self.assertEqual(result['artifacts'][0]['text'],'x,y')
        with server.db() as c:c.execute("UPDATE ws_files SET data=?",(b'changed',))
        with self.assertRaises(AssertionError):server.ws_owner_rpc(dict(action='continuation-inputs',id=job['id']))

class DependentWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.f=PythonWorkshopTests();self.f.setUp()
        self.thread=patch.object(server.threading.Thread,'start');self.thread.start()
        self.p=dict(action='workflow-create',id='ef72773c-975a-4b3d-92d8-4c92bb249332',goals=['读取数据生成 cleaned.csv','读取 cleaned.csv 生成中文图和汇总CSV'],inputs=[dict(name='raw.csv',text='name,value\nA,10\nB,20')],generationBackend='cloud',executionTarget='android')
    def tearDown(self):self.thread.stop();self.f.tearDown()
    def create(self):server.ws_owner_rpc(self.p);server.wf_tick();return self.rows()[0]['jobId']
    def value(self):return server.ws_owner_rpc(dict(action='workflow-list'))['workflows'][0]
    def rows(self):return self.value()['steps']
    def finish(self,job,name='cleaned.csv',data=b'name,value\nA,10\nB,20'):
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(job,))
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,0,?,?,?,?)',(job,name,'text/csv',data,hashlib.sha256(data).hexdigest()))
    def test_idempotent_create_and_changed_payload_refused(self):
        self.create();server.ws_owner_rpc(self.p);server.wf_tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],1)
        with self.assertRaises(AssertionError):server.ws_owner_rpc(dict(self.p,goals=['changed','next']))
    def test_real_verified_output_flows_to_next_step_and_final_completion(self):
        first=self.create();self.finish(first);server.wf_tick();second=self.rows()[1]['jobId']
        with server.db() as c:
            inputs=json.loads(c.execute('SELECT body FROM ws_inputs WHERE job=?',(second,)).fetchone()[0])
            self.assertEqual(inputs['cleaned.csv'],'name,value\nA,10\nB,20');self.assertIn('raw.csv',inputs)
        self.finish(second,'summary.csv',b'total\n30');server.wf_tick();self.assertEqual(self.value()['state'],'complete')
        server.wf_tick()
        with server.db() as c:
            self.assertEqual(c.execute("SELECT count(*) FROM ws_jobs WHERE IFNULL(worker,'')!='office-report'").fetchone()[0],2)
            self.assertEqual(c.execute("SELECT count(*) FROM ws_jobs WHERE worker='office-report'").fetchone()[0],1)
    def test_unknown_is_blocked_without_retry_even_after_continue(self):
        first=self.create()
        with server.db() as c:c.execute("UPDATE ws_jobs SET state='unknown' WHERE id=?",(first,))
        server.wf_tick();self.assertEqual(self.value()['state'],'blocked')
        server.ws_owner_rpc(dict(action='workflow-resume',id=self.p['id']));server.wf_tick()
        self.assertEqual(self.rows()[1]['state'],'pending')
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],1)
    def test_retry_explicit_failure_uses_prior_files_and_rejects_stale_confirmation(self):
        first = self.create()
        self.finish(first)
        server.wf_tick()
        failed = self.rows()[1]['jobId']
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='failed' WHERE id=?", (failed,))
        server.wf_tick()
        self.assertTrue(self.rows()[1]['canRetry'])
        retry=dict(action='workflow-step-retry',id=self.p['id'],step=1,expectedJob=failed)
        server.ws_owner_rpc(retry)
        with self.assertRaises(AssertionError):
            server.ws_owner_rpc(retry)
        server.wf_tick()
        second = self.rows()[1]
        self.assertNotEqual(second['jobId'],failed)
        self.assertEqual(second['previousAttempts'],[dict(jobId=failed,state='failed')])
        with server.db() as c:
            rows = c.execute('SELECT id,state FROM ws_jobs ORDER BY created').fetchall()
            self.assertEqual([(r['id'],r['state']) for r in rows],
                             [(first,'complete'),(failed,'failed'),(second['jobId'],'generating')])
            values=json.loads(c.execute('SELECT body FROM ws_inputs WHERE job=?',(second['jobId'],)).fetchone()[0])
            self.assertIn('cleaned.csv',values)

    def test_step_retry_refuses_unknown_even_after_flow_blocked(self):
        first=self.create()
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='unknown' WHERE id=?", (first,))
        server.wf_tick()
        self.assertFalse(self.rows()[0]['canRetry'])
        with self.assertRaises(AssertionError):
            server.ws_owner_rpc(dict(action='workflow-step-retry',id=self.p['id'],step=0,expectedJob=first))

    def test_pause_then_resume_does_not_repeat_completed_step(self):
        first=self.create();server.ws_owner_rpc(dict(action='workflow-pause',id=self.p['id']));self.finish(first);server.wf_tick()
        self.assertEqual(self.rows()[1]['state'],'pending')
        server.ws_owner_rpc(dict(action='workflow-resume',id=self.p['id']));server.wf_tick()
        self.assertEqual(self.rows()[1]['state'],'generating')
    def test_stop_cancels_child_and_prevents_next(self):
        first=self.create();server.ws_owner_rpc(dict(action='workflow-stop',id=self.p['id']));server.wf_tick()
        self.assertEqual(self.rows()[0]['state'],'cancelled');self.assertEqual(self.rows()[1]['state'],'pending')
        with self.assertRaises(AssertionError):server.ws_owner_rpc(dict(action='workflow-resume',id=self.p['id']))
    def test_tampered_output_or_over_budget_blocks_before_next_generation(self):
        first=self.create();self.finish(first)
        with server.db() as c:c.execute('UPDATE ws_files SET data=?',(b'changed',))
        server.wf_tick();self.assertEqual(self.value()['state'],'blocked');self.assertEqual(self.rows()[1]['state'],'pending')
    def test_deleted_child_is_not_recreated(self):
        first=self.create()
        with server.db() as c:c.execute('DELETE FROM ws_jobs WHERE id=?',(first,))
        server.wf_tick();self.assertEqual(self.value()['state'],'blocked')
    def test_qq_draft_confirmation_scope_and_binding_change(self):
        self.f.configure()
        route=server.qq_state()['routes'][0]
        with server.db() as c:
            server.wf_create(c,self.p,'qq','route','20000',route['revision'])
        server.wf_tick();self.assertEqual(self.rows()[0]['state'],'pending')
        server.ws_owner_rpc(dict(action='workflow-resume',id=self.p['id']));server.wf_tick()
        first=self.rows()[0]['jobId'];self.finish(first)
        with server.db() as c:c.execute('UPDATE im_routes SET revision=revision+1')
        server.wf_tick();self.assertEqual(self.value()['state'],'blocked');self.assertEqual(self.rows()[1]['state'],'pending')
    def test_hermes_uses_native_persisted_queue_no_provider_call(self):
        server.ws_owner_rpc(dict(self.p,generationBackend='hermes'));server.wf_tick()
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM ws_hermes_jobs').fetchone()[0],1)
            self.assertEqual(c.execute('SELECT count(*) FROM hm_jobs').fetchone()[0],1)
    def test_read_only_list_and_command_recognition(self):
        server.ws_owner_rpc(self.p);self.value();self.assertEqual(self.rows()[0]['state'],'pending')
        self.assertTrue(server.wf_qq_command('/流程\n第一步\n第二步'))
        self.assertFalse(server.wf_qq_command('随便说说/流程'))

    def test_qq_commands_are_application_commands_and_require_confirmation(self):
        self.f.configure()
        self.f.f.receive(mid=1,segments=[dict(type='text',data=dict(text='/流程\n先汇总输出CSV\n用CSV生成图表'))])
        server.qq_tick()
        self.assertEqual(self.value()['state'],'draft');self.f.f.mock_gen.assert_not_called()
        self.f.f.receive(mid=2,segments=[dict(type='text',data=dict(text='/确认流程 '+self.value()['id'][:8]))])
        server.qq_tick();server.wf_tick()
        self.assertEqual(self.rows()[0]['state'],'generating')
        self.assertEqual(self.rows()[1]['state'],'pending')

class QqMemoryReliabilityRegressions(unittest.TestCase):
    def setUp(self):self.f=QqLongTermMemoryTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def active(self):
        self.f.enable(auto=True)
        return self.f.process(text='我喜欢喝咖啡',proposal=self.f.proposal(text='喜欢喝咖啡',quote='我喜欢喝咖啡',topic='饮品',category='preference'))[0]
    def alternative(self,row,topic='日常口味'):
        with server.db() as c:return server.qq_memory_put(c,self.f.route(),'20000',topic,'平时爱喝咖啡','preference','auto',row['source_event'],row['source_turn'],'喜欢喝咖啡',False)
    def raw(self,item):
        with server.db() as c:return dict(c.execute('SELECT * FROM im_qq_memories WHERE id=?',(item['id'],)).fetchone())
    def test_forgetting_also_removes_old_source_pending_alternatives(self):
        item=self.active();old=self.raw(item);candidate=self.alternative(old)
        self.assertEqual(candidate['status'],'candidate')
        self.f.api('memory-forget',item)
        self.assertEqual(self.f.items(),[]);self.assertIsNone(self.alternative(old,topic='换个标题'))
        with server.db() as c:
            rows=c.execute('SELECT body,source_quote,status FROM im_qq_memories').fetchall()
            self.assertTrue(all(r['body']==r['source_quote']=='' and r['status']=='deleted' for r in rows))
    def test_manual_correction_blocks_paraphrases_of_original_turn(self):
        item=self.active();old=self.raw(item)
        self.f.api('memory-save',item,sender='20000',topic='饮品',text='现在喜欢茶',category='preference')
        self.assertIsNone(self.alternative(old));self.assertIn('现在喜欢茶',self.f.reference('喝什么'))



class OfficeReportWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.f=PythonWorkshopTests();self.f.setUp()
        self.thread=patch.object(server.threading.Thread,'start');self.thread.start()
        self.p=dict(action='workflow-create',id='ef72773c-975a-4b3d-92d8-4c92bb249332',goals=['读取数据生成 cleaned.csv','读取 cleaned.csv 生成中文图和汇总CSV'],inputs=[dict(name='raw.csv',text='name,value\nA,10\nB,20')],generationBackend='cloud',executionTarget='android')
    def tearDown(self):self.thread.stop();self.f.tearDown()
    def create(self):server.ws_owner_rpc(self.p);server.wf_tick();return server.ws_owner_rpc(dict(action='workflow-list'))['workflows'][0]['steps'][0]['jobId']
    def value(self):return server.ws_owner_rpc(dict(action='workflow-list'))['workflows'][0]
    def finish(self,job,name='cleaned.csv',data=b'name,value\nA,10\nB,20'):
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(job,))
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,0,?,?,?,?)',(job,name,'text/csv',data,hashlib.sha256(data).hexdigest()))
    def test_complete_auto_builds_office_report_into_ws_files(self):
        first=self.create();self.finish(first);server.wf_tick();second=self.value()['steps'][1]['jobId']
        self.finish(second,'summary.csv',b'total\n30');server.wf_tick()
        value=self.value(); self.assertEqual(value['state'],'complete')
        self.assertIn('officeReport',value)
        report=value['officeReport']; job=report['jobId']
        with server.db() as c:
            row=c.execute('SELECT * FROM ws_files WHERE job=?',(job,)).fetchone()
            self.assertIsNotNone(row); self.assertTrue(row['name'].endswith('.docx'))
            self.assertEqual(row['sha256'],hashlib.sha256(row['data']).hexdigest())
            self.assertEqual(row['delivery'],'phone')
        again=server.ws_owner_rpc(dict(action='workflow-list'))['workflows'][0]['officeReport']
        self.assertEqual(again['jobId'],job)
    def test_phone_upload_is_idempotent_same_fingerprint(self):
        first=self.create();self.finish(first);server.wf_tick();second=self.value()['steps'][1]['jobId']
        self.finish(second,'summary.csv',b'total\n30');server.wf_tick()
        value=self.value(); report=value['officeReport']; fp=report['fingerprint']
        with server.db() as c:
            data=c.execute('SELECT data,sha256,name FROM ws_files WHERE job=?',(report['jobId'],)).fetchone()
        import base64
        body=dict(action='workflow-office-report',id=value['id'],fingerprint=fp,sha256=data['sha256'],name=data['name'],data=base64.b64encode(data['data']).decode())
        out=server.ws_owner_rpc(body); self.assertTrue(out['accepted']); self.assertTrue(out.get('duplicate'))
    def test_png_still_excluded_from_continuation_inputs(self):
        first=self.create()
        # Direct insert; continuation must ignore PNG.
        png=b'\x89PNG\r\n\x1a\n'+b'\x00'*40
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(first,))
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,0,?,?,?,?)',(first,'chart.png','image/png',png,hashlib.sha256(png).hexdigest()))
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,1,?,?,?,?)',(first,'cleaned.csv','text/csv',b'a,b\n1,2',hashlib.sha256(b'a,b\n1,2').hexdigest()))
        arts=server.ws_owner_rpc(dict(action='continuation-inputs',id=first))['artifacts']
        self.assertTrue(all(a['name'].endswith(('.csv','.txt','.json','.md','.tsv')) for a in arts))
        self.assertFalse(any(a['name'].endswith('.png') for a in arts))


class OfficeReportRecoveryTests(unittest.TestCase):
    setUp=OfficeReportWorkflowTests.setUp
    tearDown=OfficeReportWorkflowTests.tearDown
    create=OfficeReportWorkflowTests.create
    finish=OfficeReportWorkflowTests.finish
    value=OfficeReportWorkflowTests.value
    def finish_steps(self):
        first=self.create();self.finish(first);server.wf_tick()
        second=self.value()['steps'][1]['jobId'];self.finish(second,'summary.csv',b'total\n30')
        return [first,second]
    def recover(self):return server.ws_owner_rpc(dict(action='workflow-office-recover',id=self.p['id']))
    def test_failure_visible_readonly_and_tick_do_not_retry(self):
        self.finish_steps()
        with patch.object(server,'wf_build_word_report',side_effect=OSError('PRIVATE')) as build:
            server.wf_tick();value=self.value();server.wf_tick();self.value()
            self.assertEqual(build.call_count,1)
        self.assertEqual(value['state'],'complete');self.assertEqual(value['officeReport']['state'],'failed')
        self.assertIn('storage',value['officeReport']['error']);self.assertNotIn('PRIVATE',value['officeReport']['error'])
    def test_recovery_idempotent_preserves_steps_and_survives_init(self):
        jobs=self.finish_steps()
        with patch.object(server,'wf_build_word_report',side_effect=ValueError('bad')):server.wf_tick()
        server.init();self.assertEqual(self.value()['officeReport']['state'],'failed')
        with patch.object(server,'wf_build_word_report',wraps=server.wf_build_word_report) as build:
            a=self.recover();b=self.recover();self.assertEqual(build.call_count,1)
        self.assertEqual(a['officeReport']['jobId'],b['officeReport']['jobId']);self.assertFalse(a['stepsResubmitted'])
        self.assertEqual([s['jobId'] for s in self.value()['steps']],jobs)
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],3)
    def test_partial_database_writes_are_rolled_back(self):
        self.finish_steps();original=server.wf_ensure_office_report
        def partial(c,row):original(c,row);raise RuntimeError('after insert')
        with patch.object(server,'wf_ensure_office_report',side_effect=partial):server.wf_tick()
        report=self.value()['officeReport'];self.assertEqual(report['state'],'failed')
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs WHERE id=?',(report['jobId'],)).fetchone()[0],0)
        self.assertEqual(self.recover()['officeReport']['state'],'complete')
    def test_legacy_complete_flow_status_is_read_only_until_explicit_recovery(self):
        self.finish_steps()
        with patch.object(server,'wf_report_attempt'):server.wf_tick()
        with patch.object(server,'wf_build_word_report') as build:
            self.assertEqual(self.value()['officeReport']['state'],'pending');server.wf_tick();build.assert_not_called()
        self.assertEqual(self.recover()['officeReport']['state'],'complete')
    def test_invalid_image_is_not_silently_dropped(self):
        self.finish_steps()
        with server.db() as c:
            job=c.execute('SELECT job FROM ws_workflow_steps WHERE flow=? ORDER BY idx LIMIT 1',(self.p['id'],)).fetchone()[0]
            data=b'not-png';c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,1,?,?,?,?)',(job,'chart.png','image/png',data,hashlib.sha256(data).hexdigest()))
        server.wf_tick();self.assertEqual(self.value()['officeReport']['state'],'failed')
    def test_valid_png_is_embedded(self):
        self.finish_steps();import struct,zipfile,io
        data=b'\x89PNG\r\n\x1a\n'+b'\x00\x00\x00\x0dIHDR'+struct.pack('>II',120,80)+b'\x00'*20
        with server.db() as c:
            job=c.execute('SELECT job FROM ws_workflow_steps WHERE flow=? ORDER BY idx LIMIT 1',(self.p['id'],)).fetchone()[0]
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,1,?,?,?,?)',(job,'chart.png','image/png',data,hashlib.sha256(data).hexdigest()))
        server.wf_tick();report=self.value()['officeReport'];self.assertEqual(report['state'],'complete')
        with server.db() as c:raw=c.execute('SELECT data FROM ws_files WHERE job=?',(report['jobId'],)).fetchone()[0]
        with zipfile.ZipFile(io.BytesIO(raw)) as z:self.assertIn(data,[z.read(n) for n in z.namelist() if n.startswith('word/media/')])


class WorkflowHandoffTests(unittest.TestCase):
    setUp=OfficeReportWorkflowTests.setUp
    tearDown=OfficeReportWorkflowTests.tearDown
    create=OfficeReportWorkflowTests.create
    finish=OfficeReportWorkflowTests.finish
    value=OfficeReportWorkflowTests.value
    def ready(self):
        first=self.create();self.finish(first);server.wf_tick();second=self.value()['steps'][1]['jobId'];self.finish(second,'summary.csv',b'total\n30');server.wf_tick()
        return dict(jobId=second,idx=0,sha256=hashlib.sha256(b'total\n30').hexdigest())
    def call(self,files):return server.ws_owner_rpc(dict(action='workflow-handoff',id=self.p['id'],files=files))
    def test_reads_actual_bytes_without_new_jobs_and_stable_snapshot(self):
        item=self.ready()
        with server.db() as c:before=c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0]
        a=self.call([item]);b=self.call([item]);self.assertEqual(a,b);self.assertEqual(a['files'][0]['text'],'total\n30');self.assertFalse(a['taskSubmitted'])
        with server.db() as c:self.assertEqual(before,c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0])
    def test_other_flow_unknown_hash_duplicate_and_changed_bytes_rejected(self):
        import uuid
        item=self.ready()
        for values in ([dict(item,jobId=str(uuid.uuid4()))],[dict(item,sha256='0'*64)],[item,item]):
            with self.assertRaises(AssertionError):self.call(values)
        with server.db() as c:c.execute('UPDATE ws_files SET data=? WHERE job=?',(b'changed',item['jobId']))
        with self.assertRaises(AssertionError):self.call([item])
    def test_incomplete_flow_and_binary_inputs_rejected(self):
        self.create()
        with self.assertRaises(AssertionError):self.call([dict(jobId='none',idx=0,sha256='a'*64)])
        # No main workflow steps are executed by handoff.
        self.assertNotEqual(self.value()['state'],'complete')
    def test_no_truncation_when_budget_exceeded(self):
        item=self.ready();data=b'x'*4001
        with server.db() as c:c.execute('UPDATE ws_files SET data=?,sha256=? WHERE job=?',(data,hashlib.sha256(data).hexdigest(),item['jobId']))
        item['sha256']=hashlib.sha256(data).hexdigest()
        with self.assertRaises(AssertionError):self.call([item])


class WorkflowPackageTests(unittest.TestCase):
    setUp=OfficeReportWorkflowTests.setUp
    tearDown=OfficeReportWorkflowTests.tearDown
    create=OfficeReportWorkflowTests.create
    finish=OfficeReportWorkflowTests.finish
    value=OfficeReportWorkflowTests.value
    ready=WorkflowHandoffTests.ready

    def request(self, files):
        return dict(action='workflow-package', id=self.p['id'], files=files)

    def test_bundle_keeps_binary_bytes_and_reuses_the_same_transfer(self):
        import base64, io, zipfile
        item=self.ready()
        value=self.value()
        report=value['officeReport']
        office=dict(jobId=report['jobId'],idx=0,sha256=report['files'][0]['sha256'])
        first=value['steps'][0]['jobId']
        image=b'\x89PNG\r\n\x1a\n'+b'raw-bytes'*85000
        digest=hashlib.sha256(image).hexdigest()
        picture=dict(jobId=first,idx=1,sha256=digest)
        with server.db() as c:
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,1,?,?,?,?)',
                      (first,'chart.png','image/png',image,digest))
            before=c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0]
        self.thread.stop()
        initial=server.transfer_workflow_package(self.request([picture,item,office]))
        self.assertFalse(initial['taskSubmitted'])
        self.assertEqual(initial['fileCount'],3)
        identity=initial['file']['id']
        for _ in range(100):
            remote=server.transfer_rpc(dict(action='status',id=identity))['file']
            if remote['state']!='checking':break
            server.time.sleep(.02)
        self.assertEqual(remote['state'],'complete')
        again=server.transfer_workflow_package(self.request([office,item,picture]))['file']
        self.assertEqual((again['id'],again['sha256']),(identity,remote['sha256']))
        chunks=[base64.b64decode(server.transfer_rpc(dict(action='read',id=identity,offset=i))['chunk'])
                for i in range(0,remote['size'],server.TRANSFER_CHUNK)]
        self.assertGreater(len(chunks),1)
        with zipfile.ZipFile(io.BytesIO(b''.join(chunks))) as bundle:
            manifest=json.loads(bundle.read('kivotos-manifest.json'))
            self.assertEqual(manifest['flowId'],self.p['id'])
            rows={row['name']:row for row in manifest['files']}
            self.assertEqual(bundle.read(rows['chart.png']['entry']),image)
            self.assertEqual(bundle.read(rows['summary.csv']['entry']),b'total\n30')
            self.assertEqual(hashlib.sha256(bundle.read(manifest['files'][0]['entry'])).hexdigest(),office['sha256'])
        with server.db() as c:self.assertEqual(before,c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0])

    def test_unfinished_foreign_duplicate_and_corrupt_sources_are_rejected(self):
        first=self.create()
        with self.assertRaises(server.TransferRejected):
            server.transfer_workflow_package(self.request([dict(jobId=first,idx=0,sha256='0'*64)]))
        self.finish(first);server.wf_tick()
        second=self.value()['steps'][1]['jobId'];self.finish(second,'summary.csv',b'total\n30');server.wf_tick()
        item=dict(jobId=second,idx=0,sha256=hashlib.sha256(b'total\n30').hexdigest())
        for selection in ([dict(item,jobId=str(server.uuid.uuid4()))],[item,item]):
            with self.assertRaises(server.TransferRejected):server.transfer_workflow_package(self.request(selection))
        with server.db() as c:c.execute('UPDATE ws_files SET data=? WHERE job=?',(b'altered',second))
        with self.assertRaises(server.TransferRejected):server.transfer_workflow_package(self.request([item]))
        self.assertEqual(server.transfer_rpc(dict(action='list'))['files'],[])

    def test_exact_workflow_lookup_works_past_recent_window(self):
        self.create()
        with server.db() as c:
            columns=[field[1] for field in c.execute('PRAGMA table_info(ws_workflows)')]
            row=dict(c.execute('SELECT * FROM ws_workflows WHERE id=?',(self.p['id'],)).fetchone())
            c.executemany('INSERT INTO ws_workflows('+','.join(columns)+') VALUES('+','.join('?' for _ in columns)+')',
                [tuple(dict(row,id=str(server.uuid.uuid4()),created=row['created']+i+1)[key] for key in columns)
                 for i in range(105)])
        self.assertNotIn(self.p['id'],[row['id'] for row in server.ws_owner_rpc(dict(action='workflow-list'))['workflows']])
        exact=server.ws_owner_rpc(dict(action='workflow-get',id=self.p['id']))
        self.assertEqual([row['id'] for row in exact['workflows']],[self.p['id']])


class ComputerWorkflowReportTests(unittest.TestCase):
    setUp=OfficeReportWorkflowTests.setUp
    tearDown=OfficeReportWorkflowTests.tearDown
    create=OfficeReportWorkflowTests.create
    finish=OfficeReportWorkflowTests.finish
    value=OfficeReportWorkflowTests.value

    def send_artifact_message(self,text,mid):
        self.f.f.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
        server.qq_tick()
        return self.f.f.events()[-1]['reply']

    def test_qq_artifact_research_checks_real_word_and_preserves_original_hash(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        self.assertIn('等待发回',self.send_artifact_message(f'/选材报告 {short} summary.csv',601))
        word=self.value()['selectedReportFiles'][0]
        label='报告:'+word['name']
        preview=self.send_artifact_message(f'研读流程 {short} 的 {label}',602)
        self.assertIn('文字副本',preview)
        self.assertIn(word['sha256'],preview)
        search=self.send_artifact_message(f'在流程 {short} 的 summary.csv、{label} 中找 B,20',603)
        self.assertIn('summary.csv · 文字副本第 3 行 · B,20',search)
        result=self.send_artifact_message(f'校验流程 {short} 的 {label}、summary.csv',604)
        self.assertIn('已核验 2 份原件',result)
        self.assertIn(word['sha256'],result)
        with server.db() as c:
            c.execute('UPDATE ws_files SET data=? WHERE job=? AND idx=?',(b'other',word['jobId'],word['idx']))
        self.assertIn('读回校验失败',self.send_artifact_message(f'校验流程 {short} 的 {label}',605))
        self.f.f.mock_gen.assert_not_called()

    def test_qq_mixed_sources_make_new_draft_with_original_provenance(self):
        revision=self.f.configure()
        image=self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        original=self.value()
        with patch.object(server,'qq_scan_excerpt',return_value=('【图片 OCR，请核对】\n总计 30',False)) as scan:
            reply=self.send_artifact_message(f'用流程 {short} 的 chart.png、summary.csv 起草：核对总计并输出 compare.csv',610)
        self.assertEqual(scan.call_args.args[:2],(image,'png'))
        self.assertIn('待确认流程',reply)
        self.assertIn('chart-正文.txt',reply)
        self.assertIn('summary.csv',reply)
        with server.db() as c:
            row=c.execute("SELECT * FROM ws_workflows WHERE state='draft'").fetchone()
            body=json.loads(row['body'])
            self.assertEqual(set(body['inputs']),{'chart-正文.txt','summary.csv'})
            self.assertIn('总计 30',body['inputs']['chart-正文.txt'])
            self.assertEqual({ref['name'] for ref in body['inputSources']},{'chart.png','summary.csv'})
            self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs WHERE id IN (SELECT job FROM ws_workflow_steps WHERE flow=?)',(row['id'],)).fetchone()[0],0)
            self.assertEqual(server.wf_public(c,self.p['id'])['workflows'][0]['steps'],original['steps'])
        self.f.f.mock_gen.assert_not_called()

    def test_qq_text_export_has_copy_and_original_hash_and_uses_real_delivery(self):
        import base64,io,zipfile
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        with server.db() as c:c.execute("UPDATE ws_files SET delivery='sent'")
        reply=self.send_artifact_message(f'导出流程 {short} 的 summary.csv、cleaned.csv 的文字副本',620)
        self.assertIn('已登记 2 份文字副本',reply)
        server.ws_delivery_tick()
        uploads=[call.args[1] for call in self.f.f.mock_api.call_args_list if call.args[0]=='upload_private_file']
        self.assertEqual(len(uploads),1)
        archive_data=base64.b64decode(uploads[0]['file'].removeprefix('base64://'))
        with zipfile.ZipFile(io.BytesIO(archive_data)) as archive:
            manifest=json.loads(archive.read('kivotos-manifest.json'))
            self.assertEqual(manifest['scope'],'workflow-artifact-text-copies')
            self.assertEqual(len(manifest['documents']),2)
            for item in manifest['documents']:
                raw=archive.read(item['entry'])
                self.assertEqual(item['sourceCopySha256'],hashlib.sha256(raw).hexdigest())
                self.assertEqual(item['original']['flowId'],self.p['id'])
                self.assertEqual(item['original']['sha256'],item['sourceCopySha256'])
        self.f.f.mock_gen.assert_not_called()

    def test_qq_copy_and_edit_drafts_keep_old_records_and_require_confirmation(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        self.assertIn('待确认流程',self.send_artifact_message(f'复制流程 {short} 为草稿',630))
        with server.db() as c:
            before=c.execute("SELECT * FROM ws_workflows WHERE state='draft'").fetchone()
        draft=before['id'][:8]
        failed=self.send_artifact_message(f'/修改流程草稿 {draft}\n重复\n重复',631)
        self.assertIn('请合并重复步骤',failed)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT state FROM ws_workflows WHERE id=?',(before['id'],)).fetchone()[0],'draft')
        edited=self.send_artifact_message(f'修改流程 {draft} 的步骤：\n读取原始资料\n输出另一个CSV',632)
        self.assertIn('已替换',edited)
        self.assertIn('输出另一个CSV',edited)
        with server.db() as c:
            after=c.execute("SELECT * FROM ws_workflows WHERE state='draft'").fetchone()
            self.assertNotEqual(after['id'],before['id'])
            self.assertEqual(json.loads(after['body'])['inputs'],json.loads(before['body'])['inputs'])
            self.assertEqual(c.execute('SELECT state FROM ws_workflows WHERE id=?',(before['id'],)).fetchone()[0],'stopped')
            self.assertEqual(c.execute('SELECT state FROM ws_workflows WHERE id=?',(self.p['id'],)).fetchone()[0],'complete')
            self.assertEqual(c.execute("SELECT count(*) FROM ws_jobs WHERE id IN (SELECT job FROM ws_workflow_steps WHERE flow=?)",(after['id'],)).fetchone()[0],0)
        self.assertIn('已确认并启动流程 '+after['id'][:8],self.send_artifact_message('确认',633))
        self.f.f.mock_gen.assert_not_called()

    def test_qq_does_not_disclose_extraction_after_binding_changes(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        def changed(*args,**kwargs):
            with server.LOCK,server.db() as c:c.execute("UPDATE im_routes SET revision=revision+1 WHERE id='route'")
            return '新读取的内容',False
        with patch.object(server,'qq_scan_excerpt',side_effect=changed):
            self.send_artifact_message(f'研读流程 {self.p["id"][:8]} 的 chart.png',640)
        self.assertNotIn('新读取的内容',self.f.f.events()[-1]['reply'])

    def prepare(self,qq_revision=None):
        import base64
        if qq_revision is None:
            first=self.create()
        else:
            with server.db() as c:
                server.wf_create(c,self.p,'qq','route','20000',qq_revision)
            server.ws_owner_rpc(dict(action='workflow-resume',id=self.p['id']))
            server.wf_tick()
            first=self.value()['steps'][0]['jobId']
        self.finish(first)
        server.wf_tick()
        second=self.value()['steps'][1]['jobId']
        image=base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/rK0AAAAASUVORK5CYII=')
        self.finish(second,'summary.csv',b'name,value\nA,10\nB,20\n')
        with server.db() as c:
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,1,?,?,?,?)',
                      (second,'chart.png','image/png',image,hashlib.sha256(image).hexdigest()))
        server.wf_tick()
        self.request=dict(action='workflow-computer-report',id=self.p['id'],files=[
            dict(jobId=f['jobId'],idx=f['idx'],sha256=f['sha256']) for f in self.value()['steps'][1]['files']])
        return image

    def test_claim_frozen_images_and_return_verified_word_to_original_flow(self):
        import base64, io, zipfile
        image=self.prepare()
        initial=server.ws_owner_rpc(self.request)['computerReport']
        self.assertEqual(initial['state'],'queued')
        self.assertTrue(server.ws_owner_rpc(self.request)['duplicate'])
        with server.db() as c:
            self.assertIsNone(server.ws_claim(c,'android',1)['job'])
            self.assertIsNone(server.ws_claim(c,'old-host')['job'])
            job=server.ws_claim(c,'host',1)['job']
            self.assertEqual(job['id'],initial['jobId'])
            payload=json.loads(base64.b64decode(job['reportInput']))
            parts=payload['parts']
            for part in parts:part['data']=base64.b64decode(part['data'])
            self.assertEqual(parts[1]['data'],image)
            doc=server.wf_build_word_report(payload['flow'],job['title'],parts)
            name='主电脑报告-'+payload['flow'][:8]+'.docx'
            result=dict(id=job['id'],claim=job['claim'],result=dict(ok=True,files=[
                dict(name=name,data=base64.b64encode(doc).decode())]))
            self.assertTrue(server.ws_complete(c,result,'host')['accepted'])
            self.assertTrue(server.ws_complete(c,result,'host')['duplicate'])
        report=self.value()['computerReport']
        self.assertEqual(report['state'],'complete')
        self.assertNotEqual(report['jobId'],self.value()['officeReport']['jobId'])
        file=report['files'][0]
        artifact=server.ws_owner_rpc(dict(action='artifact',id=report['jobId'],idx=0))
        with zipfile.ZipFile(io.BytesIO(base64.b64decode(artifact['data']))) as archive:
            self.assertEqual(archive.read('word/media/image2.png'),image)
            self.assertIn(b'<w:tbl>',archive.read('word/document.xml'))
        bundle=server.transfer_workflow_package(dict(action='workflow-package',id=self.p['id'],files=[
            dict(jobId=report['jobId'],idx=0,sha256=file['sha256'])]))
        self.assertEqual(bundle['fileCount'],1)

    def test_forged_report_is_not_published_and_retry_is_idempotent(self):
        import base64
        self.prepare()
        initial=server.ws_owner_rpc(self.request)['computerReport']
        retry=dict(self.request,retryJob=initial['jobId'])
        with self.assertRaises(AssertionError):server.ws_owner_rpc(retry)
        with server.db() as c:
            job=server.ws_claim(c,'host',1)['job']
            result=dict(id=job['id'],claim=job['claim'],result=dict(ok=True,files=[
                dict(name='unverified.txt',data=base64.b64encode(b'fake').decode())]))
            server.ws_complete(c,result,'host')
        self.assertEqual(self.value()['computerReport']['state'],'failed')
        self.assertEqual(self.value()['computerReport']['files'],[])
        new=server.ws_owner_rpc(retry)['computerReport']
        self.assertNotEqual(initial['jobId'],new['jobId'])
        self.assertEqual(server.ws_owner_rpc(retry)['computerReport']['jobId'],new['jobId'])

    def test_foreign_or_changed_image_never_reaches_the_worker(self):
        self.prepare()
        img=self.request['files'][-1]
        with self.assertRaises(AssertionError):
            server.ws_owner_rpc(dict(self.request,files=[dict(img,jobId=str(server.uuid.uuid4()))]))
        server.ws_owner_rpc(self.request)
        with server.db() as c:
            c.execute('UPDATE ws_files SET data=? WHERE job=? AND idx=?',(b'changed',img['jobId'],img['idx']))
            self.assertIsNone(server.ws_claim(c,'host',1)['job'])
        self.assertEqual(self.value()['computerReport']['state'],'failed')

    def test_approved_auto_handoff_queues_once_after_the_steps(self):
        self.p['computerReportOnComplete']=True
        self.prepare()
        report=self.value()['computerReport']
        self.assertEqual(report['state'],'queued')
        self.assertTrue(any(item['name']=='chart.png' for item in report['sources']))
        server.wf_tick()
        self.assertEqual(self.value()['computerReport']['jobId'],report['jobId'])

    def test_automatic_report_without_a_picture_does_not_fail_python_steps(self):
        self.p['computerReportOnComplete']=True
        first=self.create()
        self.assertTrue(self.value()['computerReportPlanned'])
        self.finish(first)
        server.wf_tick()
        self.finish(self.value()['steps'][1]['jobId'])
        server.wf_tick()
        flow=self.value()
        self.assertEqual(flow['state'],'complete')
        self.assertNotIn('computerReport',flow)
        self.assertIn('至少选择一张',flow['computerReportIssue'])

    def test_qq_report_uses_original_flow_and_delivers_once_to_its_chat(self):
        import base64
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        with self.assertRaises(AssertionError):server.ws_owner_rpc(self.request)
        route=server.qq_state()['routes'][0]
        job=dict(text='/主电脑报告 '+self.p['id'][:8],route='route',revision=revision,sender='20000')
        with self.assertRaises(AssertionError):server.wf_qq(route,dict(job,sender='30000'))
        self.f.f.receive(segments=[dict(type='text',data=dict(text=job['text']))])
        server.qq_tick()
        report=self.value()['computerReport']
        server.wf_qq(route,job)
        self.assertEqual(self.value()['computerReport']['jobId'],report['jobId'])
        self.assertIn('等待主电脑领取',server.wf_qq(route,dict(job,text='/报告进度 '+self.p['id'])))
        with server.db() as c:
            claim=server.ws_claim(c,'host',1)['job']
            self.assertEqual(claim['id'],report['jobId'])
            payload=json.loads(base64.b64decode(claim['reportInput']))
            for part in payload['parts']:part['data']=base64.b64decode(part['data'])
            document=server.wf_build_word_report(payload['flow'],claim['title'],payload['parts'])
            name='主电脑报告-'+payload['flow'][:8]+'.docx'
            c.execute("UPDATE ws_files SET delivery='sent'")
            server.ws_complete(c,dict(id=claim['id'],claim=claim['claim'],result=dict(ok=True,files=[
                dict(name=name,data=base64.b64encode(document).decode())])),'host')
        server.ws_delivery_tick()
        server.ws_delivery_tick()
        uploads=[call.args[1] for call in self.f.f.mock_api.call_args_list if call.args[0]=='upload_private_file']
        self.assertEqual(len(uploads),1)
        self.assertEqual(uploads[0]['user_id'],20000)
        self.assertEqual(uploads[0]['name'],name)
        self.assertEqual(base64.b64decode(uploads[0]['file'].removeprefix('base64://')),document)
        self.assertIn('QQ 接口已接受发送',server.wf_qq(route,dict(job,text='/报告进度 '+self.p['id'])))
        self.f.f.mock_gen.assert_not_called()

    def test_qq_no_materials_command_does_not_read_cached_inputs(self):
        self.f.configure()
        message='/流程 无资料\n保存一份数据 CSV\n读取前一步 CSV 并绘图'
        self.f.f.receive(segments=[dict(type='text',data=dict(text=message))])
        with patch.object(server,'qq_input_snapshot',return_value={'prior.csv':'name,value\nold,1'}) as snapshot:
            server.qq_tick()
            snapshot.assert_not_called()
        with server.db() as c:
            body=json.loads(c.execute('SELECT body FROM ws_workflows').fetchone()[0])
            self.assertEqual(body['inputs'],{})
        self.f.f.mock_gen.assert_not_called()

    def test_qq_auto_report_and_package_reuse_verified_originals(self):
        import base64,io,zipfile
        revision=self.f.configure()
        self.p['computerReportOnComplete']=True
        image=self.prepare(qq_revision=revision)
        value=self.value()
        self.assertEqual(value['computerReport']['state'],'queued')
        route=server.qq_state()['routes'][0]
        command=dict(route='route',revision=revision,sender='20000',text='/打包流程 '+self.p['id'][:8])
        with self.assertRaises(AssertionError):server.wf_qq(route,dict(command,sender='30000'))
        self.assertIn('已核验',server.wf_qq(route,command))
        server.wf_qq(route,command)
        with server.db() as c:
            c.execute("UPDATE ws_files SET delivery='sent' WHERE mime!='application/zip'")
            self.assertEqual(c.execute("SELECT count(*) FROM ws_files WHERE mime='application/zip'").fetchone()[0],1)
        server.ws_delivery_tick()
        server.ws_delivery_tick()
        uploads=[call.args[1] for call in self.f.f.mock_api.call_args_list if call.args[0]=='upload_private_file']
        self.assertEqual(len(uploads),1)
        with zipfile.ZipFile(io.BytesIO(base64.b64decode(uploads[0]['file'].removeprefix('base64://')))) as archive:
            manifest=json.loads(archive.read('kivotos-manifest.json'))
            chart=next(row for row in manifest['files'] if row['name']=='chart.png')
            self.assertEqual(archive.read(chart['entry']),image)
            self.assertEqual(chart['sha256'],hashlib.sha256(image).hexdigest())

    def test_qq_report_heartbeat_never_offers_android_and_stops_on_unknown(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        route=server.qq_state()['routes'][0]
        command=dict(route='route',revision=revision,sender='20000',text='/主电脑报告 '+self.p['id'][:8])
        server.wf_qq(route,command)
        self.f.f.clock.return_value+=299
        self.assertFalse(server.ws_wait_notice(server.qq_config()))
        self.assertFalse(server.wf_qq_progress_tick(server.qq_config()))
        self.f.f.clock.return_value+=1
        self.assertTrue(server.wf_qq_progress_tick(server.qq_config()))
        self.assertIn('等待主电脑领取',str(self.f.f.mock_api.call_args))
        with server.db() as c:
            self.assertIsNotNone(server.ws_claim(c,'host',1)['job'])
        self.f.f.clock.return_value+=300
        self.assertTrue(server.wf_qq_progress_tick(server.qq_config()))
        self.assertIn('执行结果待核对',str(self.f.f.mock_api.call_args))
        self.f.f.clock.return_value+=300
        self.assertFalse(server.wf_qq_progress_tick(server.qq_config()))

    def test_qq_detail_resend_and_phone_transfer_use_verified_completed_files(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        qq=self.f.f
        def send(text,mid):
            qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
            return qq.events()[-1]['reply']
        with server.db() as c:
            before=c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0]
            c.execute("UPDATE ws_files SET delivery='unknown' WHERE name='chart.png'")
        detail=send('查看流程产物',410)
        self.assertIn('chart.png · 送达未确认',detail)
        self.assertIn('已核验',send('把流程产物打包给我',411))
        self.assertIn('已有一份相同',send('重发流程压缩包',412))
        with server.db() as c:c.execute("UPDATE ws_files SET delivery='unknown' WHERE mime='application/zip'")
        self.assertIn('已核验',send('重发流程压缩包',413))
        self.thread.stop()
        short=self.p['id'][:8]
        self.assertIn('中转编号',send('把流程产物存到中转库'+short,414))
        self.assertIn('中转编号',send('/中转流程 '+short,415))
        with self.assertRaisesRegex(AssertionError,'本人 QQ 私聊'):
            server.wf_qq_transfer(dict(kind='group',peer='20000'),dict(sender='20000'),server.qq_config())
        for _ in range(100):
            files=server.transfer_rpc(dict(action='list'))['files']
            if files and files[0]['state']!='checking':break
            server.time.sleep(.02)
        self.assertEqual(len(files),1)
        self.assertEqual(files[0]['name'],'workflow-'+self.p['id'][:8]+'.zip')
        self.assertEqual(files[0]['state'],'complete')
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],before+2)
            self.assertEqual(c.execute("SELECT count(DISTINCT sha256) FROM ws_files WHERE mime='application/zip'").fetchone()[0],1)
        qq.mock_gen.assert_not_called()

    def test_ambiguous_transfer_shows_complete_copyable_commands(self):
        import uuid
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        second=str(uuid.uuid4())
        with server.db() as c:
            server.wf_create(c,dict(self.p,id=second),'qq','route','20000',revision)
            c.execute("UPDATE ws_workflows SET state='complete' WHERE id=?",(second,))
        qq=self.f.f
        qq.receive(mid=416,segments=[dict(type='text',data=dict(text='把流程产物存到中转库'))])
        server.qq_tick()
        answer=qq.events()[-1]['reply']
        self.assertIn('/中转流程 '+self.p['id'][:8],answer)
        self.assertIn('/中转流程 '+second[:8],answer)
        self.assertEqual(server.transfer_rpc(dict(action='list'))['files'],[])
        qq.mock_gen.assert_not_called()

    def test_qq_followup_previews_and_freezes_selected_bytes_for_a_new_flow(self):
        import io,zipfile
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        source=self.p['id']
        short=source[:8]
        qq=self.f.f
        def send(text,mid):
            qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
            return qq.events()[-1]['reply']
        with patch.object(server,'post') as model:
            listing=send('查看流程'+short+'的可续做产物',420)
            self.assertIn('2:summary.csv',listing)
            self.assertNotIn('chart.png',listing)
            preview=send('/预览产物 '+short+' 2:summary.csv',421)
            self.assertIn('B,20',preview)
            self.assertIn('SHA256',preview)
            draft=send('用流程 '+short+' 的 2:summary.csv 继续做：把合计另存为 total.csv',422)
            self.assertIn('本次初始资料：summary.csv',draft)
            self.assertIn('待你确认',draft)
            model.assert_not_called()
        with server.db() as c:
            new=c.execute('SELECT id,state,body FROM ws_workflows WHERE id!=?',(source,)).fetchone()
            body=json.loads(new['body'])
            self.assertEqual(new['state'],'draft')
            self.assertEqual(list(body['inputs']),['summary.csv'])
            self.assertIn('B,20',body['inputs']['summary.csv'])
            refs=body['inputSources']
            self.assertEqual(refs[0]['flowId'],source)
            self.assertEqual(refs[0]['step'],2)
            step=c.execute('SELECT job FROM ws_workflow_steps WHERE flow=?',(new['id'],)).fetchone()[0]
            self.assertIsNone(c.execute('SELECT 1 FROM ws_jobs WHERE id=?',(step,)).fetchone())
            c.execute("UPDATE ws_files SET data=? WHERE job=? AND idx=?",(b'changed',refs[0]['jobId'],refs[0]['idx']))
        self.assertIn('已确认并启动',send('确认',423))
        server.wf_tick()
        with server.db() as c:
            frozen=json.loads(c.execute('SELECT body FROM ws_inputs WHERE job=?',(step,)).fetchone()[0])
            self.assertEqual(frozen,body['inputs'])
        self.finish(step,'total.csv',b'total\n30\n')
        server.wf_tick()
        self.assertIn('total.csv',send('查看流程产物 '+new['id'][:8],424))
        self.assertIn('已核验',send('把流程产物打包给我 '+new['id'][:8],425))
        with server.db() as c:
            packed=c.execute("SELECT data FROM ws_files WHERE mime='application/zip'").fetchone()[0]
            self.assertEqual(c.execute('SELECT state FROM ws_workflows WHERE id=?',(source,)).fetchone()[0],'complete')
        with zipfile.ZipFile(io.BytesIO(packed)) as bundle:
            self.assertEqual(json.loads(bundle.read('kivotos-manifest.json'))['inputSources'],refs)
        qq.mock_gen.assert_not_called()

    def test_qq_followup_rejects_ambiguous_corrupt_and_other_senders_files(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        with server.db() as c:
            first=c.execute('SELECT job FROM ws_workflow_steps WHERE flow=? AND idx=0',(self.p['id'],)).fetchone()[0]
            c.execute("UPDATE ws_files SET name='summary.csv',data=? WHERE job=?",(b'changed',first))
        qq=self.f.f
        def send(text,mid):
            qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
            return qq.events()[-1]['reply']
        self.assertIn('同名产物',send('/预览产物 '+short+' summary.csv',430))
        self.assertIn('SHA256 核对失败',send('/续做流程 '+short+' 1:summary.csv\n另存文件',431))
        self.assertIn('没有找到可复用',send('/预览产物 '+short+' chart.png',432))
        with server.db() as c:
            route=json.loads(c.execute("SELECT body FROM im_routes WHERE id='route'").fetchone()[0])
            self.assertEqual(c.execute('SELECT count(*) FROM ws_workflows').fetchone()[0],1)
        with self.assertRaisesRegex(AssertionError,'没有符合条件'):
            server.wf_qq(route,dict(text='/可续做产物 '+short,route='route',sender='30000',revision=revision))
        qq.mock_gen.assert_not_called()

    def test_qq_followup_multiple_inputs_keeps_scope_and_deduplicates_event(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        qq=self.f.f
        text='/分析任务 用流程 '+short+' 的 1:cleaned.csv、2:summary.csv 接着做：对照两份数据生成对照.csv'
        for _ in range(2):
            qq.receive(mid=440,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
        self.assertIn('本次初始资料：cleaned.csv、summary.csv',qq.events()[-1]['reply'])
        with server.db() as c:
            drafts=c.execute("SELECT body FROM ws_workflows WHERE state='draft'").fetchall()
            self.assertEqual(len(drafts),1)
            body=json.loads(drafts[0][0])
            self.assertEqual(list(body['inputs']),['cleaned.csv','summary.csv'])
            self.assertEqual([item['step'] for item in body['inputSources']],[1,2])
            self.assertIsNone(c.execute("SELECT 1 FROM im_input_workspace WHERE route='route'").fetchone())
        qq.mock_gen.assert_not_called()

    def test_qq_preview_corrects_step_and_pages_long_text_without_changing_flow(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        qq=self.f.f
        def send(text,mid):
            qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
            return qq.events()[-1]['reply']
        wrong=send('/预览产物 '+short+' 1:summary.csv',451)
        self.assertIn('实际位置：2:summary.csv',wrong)
        self.assertIn('/预览产物 '+short+' 2:summary.csv',wrong)
        self.assertNotIn('A,10',wrong)
        self.assertIn('A,10',send('预览流程 '+short+' 的 summary.csv',452))
        long=('甲'*900+'第二页终点').encode('utf-8')
        with server.db() as c:
            c.execute("UPDATE ws_files SET data=?,sha256=? WHERE name='summary.csv'",(long,hashlib.sha256(long).hexdigest()))
        first=send('/预览产物 '+short+' 2:summary.csv',453)
        self.assertIn('第 1/2 页',first)
        self.assertIn('/预览产物 '+short+' 2:summary.csv 第2页',first)
        self.assertNotIn('第二页终点',first)
        self.assertIn('第二页终点',send('/预览产物 '+short+' summary.csv 第2页',454))
        self.assertIn('只有 2 页',send('/预览产物 '+short+' summary.csv 第3页',455))
        with server.db() as c:
            self.assertEqual(c.execute("SELECT count(*) FROM ws_workflows WHERE state='draft'").fetchone()[0],0)
        qq.mock_gen.assert_not_called()

    def test_qq_resends_only_selected_verified_original_and_keeps_old_delivery(self):
        import base64
        revision=self.f.configure()
        image=self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        qq=self.f.f
        def send(text,mid):
            qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
            return qq.events()[-1]['reply']
        command='/补发产物 '+short+' 2:chart.png'
        self.assertIn('已在原队列',send(command,461))
        with server.db() as c:
            c.execute("UPDATE ws_files SET delivery='sent'")
            c.execute("UPDATE ws_files SET delivery='unknown' WHERE name='chart.png'")
        first=send(command,462)
        self.assertIn('已登记补发',first)
        self.assertIn('已在补发队列',send('补发流程 '+short+' 的 chart.png',463))
        query=first.splitlines()[-1]
        self.assertIn('原件补发记录',send(query,464))
        with server.db() as c:
            self.assertEqual(c.execute("SELECT count(*) FROM ws_jobs WHERE worker='workflow-artifact-resend'").fetchone()[0],1)
        server.ws_delivery_tick()
        args=[call.args[1] for call in qq.mock_api.call_args_list if call.args[0]=='send_private_msg']
        media=next(value['message'] for value in args if any(s['type']=='image' for s in value['message']))
        self.assertEqual(media[0]['data']['text'],'补发原产物：chart.png')
        self.assertEqual(base64.b64decode(media[1]['data']['file'].removeprefix('base64://')),image)
        with server.db() as c:
            states=c.execute("SELECT j.worker,f.delivery FROM ws_files f JOIN ws_jobs j ON j.id=f.job WHERE f.name='chart.png'").fetchall()
            self.assertEqual(len(states),2)
            self.assertEqual(next(r['delivery'] for r in states if r['worker']!='workflow-artifact-resend'),'unknown')
            self.assertEqual(dict(states)['workflow-artifact-resend'],'sent')
            self.assertEqual(c.execute("SELECT count(*) FROM ws_workflows WHERE state='complete'").fetchone()[0],1)
            for _ in range(21):
                c.execute("""INSERT INTO ws_jobs(id,source,route,revision,sender,title,code,state,created)
                             VALUES(?,'qq','route',?,'20000','后续任务','','complete',?)""",
                          (str(server.uuid.uuid4()),revision,server.time.time()+1))
        self.assertIn('QQ 接口已接受文件',send(query,465))
        qq.mock_gen.assert_not_called()


    def test_qq_selected_word_embeds_exact_picture_and_keeps_selection_separate(self):
        import base64,io,zipfile
        revision=self.f.configure()
        image=self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        qq=self.f.f
        def send(text,mid):
            qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
            return qq.events()[-1]['reply']
        self.assertIn('2:chart.png',send('/报告素材 '+short,471))
        first=send('用流程 '+short+' 的 2:chart.png、2:summary.csv 做成 Word 报告',472)
        self.assertIn('等待发回',first)
        self.assertIn('已有记录',send('/选材报告 '+short+' summary.csv,chart.png',473))
        self.assertIn('等待发回',send('/选材报告 '+short+' summary.csv',474))
        self.assertIn('每份素材一次',send('/选材报告 '+short+' 2:chart.png,chart.png',475))
        with server.db() as c:
            rows=c.execute('SELECT f.* FROM ws_files f JOIN ws_qq_selected_reports r ON r.job=f.job ORDER BY r.rowid').fetchall()
            self.assertEqual(len(rows),2)
            self.assertNotEqual(rows[0]['name'],rows[1]['name'])
            self.assertEqual(c.execute('SELECT count(*) FROM ws_computer_reports').fetchone()[0],0)
            for row in rows:self.assertEqual(row['sha256'],hashlib.sha256(row['data']).hexdigest())
            c.execute("UPDATE ws_files SET data=? WHERE name='summary.csv'",(b'tampered',))
        with zipfile.ZipFile(io.BytesIO(rows[0]['data'])) as word:
            media=[name for name in word.namelist() if name.startswith('word/media/')]
            self.assertEqual(len(media),1)
            self.assertEqual(word.read(media[0]),image)
            xml=word.read('word/document.xml').decode()
            self.assertIn('summary.csv',xml)
            self.assertIn('来源与校验记录',xml)
            self.assertNotIn('cleaned.csv',xml)
        with zipfile.ZipFile(io.BytesIO(rows[1]['data'])) as word:
            self.assertFalse(any(name.startswith('word/media/') for name in word.namelist()))
        self.assertIn(rows[0]['name'],send('查看流程产物 '+short,476))
        self.assertIn('流程未变更',send('/选材报告 '+short+' summary.csv,cleaned.csv',477))
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_qq_selected_reports').fetchone()[0],2)
        with server.db() as c:
            c.execute("UPDATE ws_files SET delivery='sent' WHERE job<>?",(rows[0]['job'],))
        server.ws_delivery_tick()
        server.ws_delivery_tick()
        uploads=[call.args[1] for call in qq.mock_api.call_args_list if call.args[0]=='upload_private_file']
        self.assertEqual(len(uploads),1)
        self.assertEqual(uploads[0]['name'],rows[0]['name'])
        self.assertEqual(base64.b64decode(uploads[0]['file'].removeprefix('base64://')),rows[0]['data'])
        qq.mock_gen.assert_not_called()


    def test_qq_delivery_list_and_selected_package_cover_word_and_reuse_exact_bytes(self):
        import base64,io,zipfile
        revision=self.f.configure()
        image=self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        qq=self.f.f

        def send(text,mid):
            qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
            server.qq_tick()
            return qq.events()[-1]['reply']

        self.assertIn('等待发回',send('/选材报告 '+short+' summary.csv',481))
        report=self.value()['selectedReportFiles'][0]
        with server.db() as c:
            c.execute("UPDATE ws_files SET delivery='sent'")
        listing=send(f'查看流程 {short} 的交付清单',482)
        self.assertIn('报告:'+report['name']+' · QQ 已接受发送',listing)
        self.assertIn('2:chart.png',listing)
        selected='chart.png、'+report['name']
        self.assertIn('已核验 2 份产物',send(f'把流程 {short} 的 {selected} 打包给我',483))
        self.assertIn('步骤编号不符',send(f'/打包产物 {short} 1:chart.png',484))
        self.assertIn('重复选择',send(f'/打包产物 {short} chart.png、2:chart.png',485))
        self.assertIn('需要补发',send(f'/打包产物 {short} {report["name"]}、chart.png',486))
        self.assertIn('已有一份相同',send(f'重发流程 {short} 的 {selected} 打包文件',487))

        server.ws_delivery_tick()
        uploads=[call.args[1] for call in qq.mock_api.call_args_list if call.args[0]=='upload_private_file']
        self.assertEqual(len(uploads),1)
        packaged=base64.b64decode(uploads[0]['file'].removeprefix('base64://'))
        with zipfile.ZipFile(io.BytesIO(packaged)) as bundle:
            items=json.loads(bundle.read('kivotos-manifest.json'))['files']
            self.assertEqual({item['name'] for item in items},{'chart.png',report['name']})
            for item in items:
                data=bundle.read(item['entry'])
                self.assertEqual(hashlib.sha256(data).hexdigest(),item['sha256'])
                if item['name']=='chart.png':self.assertEqual(data,image)
                else:self.assertEqual(item['sha256'],report['sha256'])

        self.thread.stop()
        self.assertIn('中转编号',send(f'把流程 {short} 的 {selected} 存到中转库',488))
        self.assertIn('中转编号',send(f'/中转产物 {short} {report["name"]}、chart.png',489))
        files=server.transfer_rpc(dict(action='list'))['files']
        self.assertEqual(len(files),1)
        self.assertEqual(files[0]['sha256'],hashlib.sha256(packaged).hexdigest())
        self.assertEqual(files[0]['name'],f'workflow-{short}.zip')
        self.assertIn('已核验 5 份产物',send(f'/打包流程 {short}',490))
        qq.mock_gen.assert_not_called()

    def test_qq_binding_status_uses_current_route_without_rescheduling_outreach(self):
        qq=self.f.f
        route=copy.deepcopy(qq.value)
        route.update(expectedRevision=server.qq_state()['routes'][0]['revision'],
                     proactive=dict(enabled=True,maxUnanswered=3,start=0,end=23,endMinute=59),
                     events=dict(enabled=True),memory=dict(enabled=True))
        server.qq_rpc(dict(action='save',route=route))
        with server.db() as c:
            c.execute("UPDATE im_qq_outreach SET unanswered=1,next_due=? WHERE route='route'",(server.time.time()+600,))
            before=tuple(c.execute("SELECT * FROM im_qq_outreach WHERE route='route'").fetchone())
        qq.receive(mid=491,segments=[dict(type='text',data=dict(text='查看QQ状态'))])
        server.qq_tick()
        response=qq.events()[-1]['reply']
        self.assertIn('回复后端 · DeepSeek 云端',response)
        self.assertIn('预计下次检查',response)
        self.assertIn('随机事件 · 今日剩余',response)
        self.assertIn('临时 Python · 尚未授权',response)
        self.assertNotIn('已有消息待处理',response)
        with server.db() as c:
            self.assertEqual(tuple(c.execute("SELECT * FROM im_qq_outreach WHERE route='route'").fetchone()),before)
            self.assertEqual(c.execute('SELECT count(*) FROM im_daily').fetchone()[0],0)
            self.assertEqual(c.execute('SELECT count(*) FROM im_history').fetchone()[0],0)
        self.assertIn('仅在本人 QQ 私聊',server.qq_binding_status(dict(kind='group'),{},server.qq_config()))
        qq.mock_gen.assert_not_called()

    def test_qq_delivery_query_accepts_copied_instructions_without_running_a_task(self):
        revision=self.f.configure()
        self.prepare(qq_revision=revision)
        short=self.p['id'][:8]
        qq=self.f.f
        request=(f'查看流程 {short} 的交付清单，核对文件名和回传状态。'
                 '如果旧流程已过保留期，换一个近期完成的流程编号。')
        with server.db() as c:
            before=c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0]
        qq.receive(mid=492,segments=[dict(type='text',data=dict(text=request))])
        with patch.object(server,'qq_translate_intent',side_effect=AssertionError('unexpected intent call')):
            server.qq_tick()
        self.assertIn('交付清单 1/1 页',qq.events()[-1]['reply'])
        self.assertIn('2:chart.png',qq.events()[-1]['reply'])
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],before)
        self.assertEqual(server.wf_qq_continuation_command(f'查看流程 {short} 的交付清单 第2页，检查回传状态。'),
                         ('/交付清单',short,'2',''))
        self.assertIsNone(server.wf_qq_continuation_command('不要'+request))
        self.assertIsNone(server.wf_qq_continuation_command(f'查看流程 {short} 的交付清单并打包'))
        qq.mock_gen.assert_not_called()


class TypedWorkflowTests(unittest.TestCase):
    setUp=OfficeReportWorkflowTests.setUp
    tearDown=OfficeReportWorkflowTests.tearDown
    send=ComputerWorkflowReportTests.send_artifact_message

    def flow(self,identity=None):
        return server.wf_rpc(dict(action='workflow-get',id=identity or self.p['id']))['workflows'][0]

    def create(self,goals):
        server.wf_rpc(dict(self.p,goals=goals,typed=True))
        server.wf_tick()

    def test_excel_step_builds_numeric_cells_and_literal_codes_with_sources(self):
        import io,zipfile,xml.etree.ElementTree as ET
        self.p['inputs'][0]['text']='名称,编号,数量,备注\n物品,0012,20,=1+1\n'
        self.create(['Excel 资料:raw.csv -> 库存.xlsx','校验 1:库存.xlsx -> 校验.txt'])
        for _ in range(2):
            server.wf_native_tick()
            server.wf_tick()
        value=self.flow()
        self.assertEqual(value['state'],'complete',value)
        with server.db() as c:
            data=c.execute('SELECT data FROM ws_files WHERE job=?',(value['steps'][0]['jobId'],)).fetchone()[0]
        with zipfile.ZipFile(io.BytesIO(data)) as workbook:
            sheet=ET.fromstring(workbook.read('xl/worksheets/sheet1.xml'))
            cells={cell.get('r'):cell for cell in sheet.iterfind('.//{*}c')}
            self.assertEqual(cells['B2'].findtext('.//{*}t'),'0012')
            self.assertEqual(cells['C2'].findtext('./{*}v'),'20')
            self.assertEqual(cells['D2'].findtext('.//{*}t'),'=1+1')
            self.assertIsNone(cells['D2'].find('./{*}f'))
            self.assertIn(b'raw.csv',workbook.read('xl/worksheets/sheet2.xml'))

    def python_result(self,identity,name,data):
        import base64
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='running',worker='host',claim='test' WHERE id=?",(identity,))
            return server.ws_complete(c,dict(id=identity,claim='test',result=dict(ok=True,files=[
                dict(name=name,data=base64.b64encode(data).decode())])),'host')

    def test_chain_reads_searches_verifies_and_builds_real_word_from_multiple_steps(self):
        import io,zipfile
        self.create(['Python -> data.csv：保存 A 和 B 的库存',
                     '研读 1:data.csv -> extracted.txt',
                     '检索 2:extracted.txt -> matches.txt：B,20',
                     '校验 1:data.csv、3:matches.txt -> hashes.txt',
                     'Word 1:data.csv、3:matches.txt、4:hashes.txt -> 库存核对.docx'])
        first=self.flow()['steps'][0]['jobId']
        source=b'name,value\nA,10\nB,20\n'
        self.python_result(first,'data.csv',source)
        for _ in range(4):
            server.wf_tick()
            server.wf_native_tick()
        server.wf_tick()
        value=self.flow()
        self.assertEqual(value['state'],'complete',value)
        self.assertNotIn('officeReport',value)
        self.assertEqual([s['kind'] for s in value['steps']],['python','read','search','verify','word'])
        self.assertEqual([part['step'] for part in value['steps'][-1]['sources']],[1,3,4])
        self.assertEqual(value['steps'][-1]['sources'][0]['hash'],hashlib.sha256(source).hexdigest())
        with server.db() as c:
            originals=server.workflow_package_originals(c,value['id'])
            provenance=server.wf_package_provenance(c,value['id'])
            data=server.workflow_package_zip(value['id'],originals,**provenance)
        with zipfile.ZipFile(io.BytesIO(data)) as bundle:
            manifest=json.loads(bundle.read('kivotos-manifest.json'))
            self.assertEqual(manifest['steps'][4]['expectedOutput'],'库存核对.docx')
            self.assertEqual(manifest['steps'][4]['sources'][0]['jobId'],first)
            self.assertIn(b'B,20',bundle.read(next(item['entry'] for item in manifest['files'] if item['name']=='matches.txt')))
            self.assertIn(hashlib.sha256(source).hexdigest().encode(),bundle.read(next(item['entry'] for item in manifest['files'] if item['name']=='hashes.txt')))
            with zipfile.ZipFile(io.BytesIO(bundle.read(next(item['entry'] for item in manifest['files'] if item['name']=='库存核对.docx')))) as doc:
                self.assertIn('库存核对'.encode(),doc.read('word/document.xml'))
                self.assertIn(b'B,20',doc.read('word/document.xml'))

    def test_qq_template_and_confirmation_protect_pending_steps(self):
        revision=self.f.configure()
        self.assertIn('Word 1:data.csv',self.send('混合流程怎么用',700))
        reply=self.send('安排混合流程\n研读 资料:raw.csv -> notes.txt\nPython 读 1:notes.txt -> final.csv：汇总结果',701)
        self.assertIn('没有这份初始资料',reply)
        self.assertIn('已导入',self.send('/输入 raw.csv\nname,value\nA,10',702))
        reply=self.send('安排混合流程\n研读 资料:raw.csv -> notes.txt\nPython 1:notes.txt -> final.csv：汇总结果',703)
        self.assertIn('待确认流程',reply)
        with server.db() as c:
            row=c.execute('SELECT id,state,revision FROM ws_workflows').fetchone()
            self.assertEqual((row['state'],row['revision']),('draft',revision))
        server.wf_tick()
        server.wf_native_tick()
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],0)
        self.assertIn('已确认并启动',self.send('确认',704))
        server.wf_tick()
        server.wf_native_tick()
        server.wf_tick()
        value=self.flow(row['id'])
        self.assertEqual(value['steps'][0]['state'],'complete')
        self.assertEqual(value['steps'][1]['inputNames'],['notes.txt'])
        self.assertEqual(value['steps'][1]['sources'][0]['step'],1)
        self.assertNotIn('raw.csv',value['steps'][1]['inputNames'])

    def test_missing_python_output_is_not_published_and_step_can_be_retried(self):
        self.create(['Python -> data.csv：生成数据','Word 1:data.csv -> report.docx'])
        first=self.flow()['steps'][0]['jobId']
        self.python_result(first,'wrong.csv',b'test\n')
        server.wf_tick()
        value=self.flow()
        self.assertEqual(value['state'],'blocked')
        self.assertIn('data.csv',value['error'])
        self.assertTrue(value['steps'][0]['canRetry'])
        self.assertEqual(value['steps'][0]['files'],[])
        self.assertEqual(value['steps'][1]['state'],'pending')
        server.wf_rpc(dict(action='workflow-step-retry',id=value['id'],step=0,expectedJob=first))
        self.assertNotEqual(self.flow()['steps'][0]['jobId'],first)

    def test_native_refuses_changed_artifact_and_forward_reference(self):
        with self.assertRaisesRegex(AssertionError,'此前步骤'):
            self.create(['研读 2:result.txt -> notes.txt','Python -> result.txt：生成文本'])
        self.create(['Python -> data.csv：保存数据','研读 1:data.csv -> notes.txt'])
        first=self.flow()['steps'][0]['jobId']
        self.python_result(first,'data.csv',b'name,value\nA,10')
        server.wf_tick()
        with server.db() as c:c.execute('UPDATE ws_files SET data=? WHERE job=?',(b'replaced',first))
        server.wf_native_tick()
        server.wf_tick()
        self.assertIn('SHA256',self.flow()['error'])
        self.assertEqual(self.flow()['steps'][1]['files'],[])

    def test_native_queued_job_survives_pause_and_running_job_is_not_replayed(self):
        self.create(['研读 资料:raw.csv -> notes.txt','Word 1:notes.txt -> report.docx'])
        server.wf_rpc(dict(action='workflow-pause',id=self.p['id']))
        with patch.object(server,'wf_native_render') as render:
            server.wf_native_tick()
            render.assert_not_called()
        self.assertEqual(self.flow()['steps'][0]['state'],'queued')
        server.wf_rpc(dict(action='workflow-resume',id=self.p['id']))
        first=self.flow()['steps'][0]['jobId']
        with server.db() as c:c.execute("UPDATE ws_jobs SET state='running' WHERE id=?",(first,))
        server.wf_native_recover()
        server.wf_native_tick()
        server.wf_tick()
        self.assertEqual(self.flow()['steps'][0]['state'],'unknown')
        self.assertEqual(self.flow()['steps'][1]['state'],'pending')
        self.assertEqual(self.flow()['state'],'blocked')

    def test_stop_during_server_read_discards_result(self):
        self.create(['研读 资料:raw.csv -> notes.txt','Word 1:notes.txt -> report.docx'])
        def stop(*args):
            server.wf_rpc(dict(action='workflow-stop',id=self.p['id']))
            return b'notes','text/plain'
        with patch.object(server,'wf_native_render',side_effect=stop):
            server.wf_native_tick()
        value=self.flow()
        self.assertEqual(value['state'],'stopped')
        self.assertEqual(value['steps'][0]['state'],'cancelled')
        self.assertEqual(value['steps'][0]['files'],[])

    def test_qq_server_only_chain_delivers_document_without_executor_or_model(self):
        import base64,io,zipfile
        self.f.configure()
        self.assertIn('已导入',self.send('/输入 raw.csv\nname,value\nA,10',710))
        self.assertIn('待确认流程',self.send('/流程 混合\n研读 资料:raw.csv -> notes.txt\nWord 1:notes.txt -> report.docx',711))
        self.assertIn('已确认并启动',self.send('确认',712))
        for _ in range(2):
            server.wf_tick()
            server.wf_native_tick()
        server.wf_tick()
        server.ws_delivery_tick()
        server.ws_delivery_tick()
        sent=[call.args[1] for call in self.f.f.mock_api.call_args_list if call.args[0]=='upload_private_file']
        self.assertEqual({item['name'] for item in sent},{'notes.txt','report.docx'})
        report=next(item for item in sent if item['name']=='report.docx')
        self.assertEqual(report['user_id'],20000)
        with zipfile.ZipFile(io.BytesIO(base64.b64decode(report['file'].removeprefix('base64://')))) as doc:
            self.assertIn(b'A,10',doc.read('word/document.xml'))
        self.f.f.mock_gen.assert_not_called()


class OriginalArtifactGraphTests(unittest.TestCase):
    setUp = OfficeReportWorkflowTests.setUp
    tearDown = OfficeReportWorkflowTests.tearDown
    flow = TypedWorkflowTests.flow
    python_result = TypedWorkflowTests.python_result

    def graph(self, goals):
        server.wf_rpc(dict(self.p, goals=goals, typed=True, artifactGraph=True))

    def test_graph_runs_excel_while_chart_is_pending_and_preserves_word_images_and_hashes(self):
        import base64, io, zipfile
        self.graph(['Python -> data.csv：生成库存 CSV',
                    'Python 1:data.csv -> chart.png：绘制库存图',
                    'Excel 1:data.csv -> inventory.xlsx',
                    'Word 1:data.csv、2:chart.png、3:inventory.xlsx -> report.docx',
                    '校验 3:inventory.xlsx、4:report.docx -> audit.txt'])
        server.wf_tick()
        steps = self.flow()['steps']
        original_csv = b'name,value\nA,10\nB,20\n'
        self.python_result(steps[0]['jobId'], 'data.csv', original_csv)
        server.wf_tick()
        server.wf_tick()
        server.wf_native_tick()
        value = self.flow()
        self.assertTrue(value['artifactGraph'])
        self.assertEqual(value['steps'][2]['state'], 'complete')
        self.assertEqual(value['steps'][3]['state'], 'pending')

        chart = base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+nmP8AAAAASUVORK5CYII=')
        self.python_result(steps[1]['jobId'], 'chart.png', chart)
        server.wf_tick()
        word_id = steps[3]['jobId']
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='running' WHERE id=?", (word_id,))
        server.wf_native_recover()
        self.assertEqual(self.flow()['steps'][3]['state'], 'queued')
        for _ in range(2):
            server.wf_native_tick()
            server.wf_tick()
        value = self.flow()
        self.assertEqual(value['state'], 'complete', value)
        self.assertEqual([s['jobId'] for s in value['steps']], [s['jobId'] for s in steps])
        self.assertEqual([s['step'] for s in value['steps'][3]['sources']], [1, 2, 3])
        self.assertEqual(value['steps'][3]['sources'][1]['hash'], hashlib.sha256(chart).hexdigest())
        with server.db() as c:
            report = c.execute('SELECT data FROM ws_files WHERE job=?', (word_id,)).fetchone()[0]
            self.assertEqual(c.execute('SELECT count(*) FROM ws_files WHERE job=?', (word_id,)).fetchone()[0], 1)
            manifest = server.wf_package_provenance(c, value['id'])
        self.assertEqual(manifest['step_sources'][4]['sources'][1]['hash'], hashlib.sha256(report).hexdigest())
        with zipfile.ZipFile(io.BytesIO(report)) as doc:
            image = next(name for name in doc.namelist() if name.startswith('word/media/'))
            self.assertEqual(doc.read(image), chart)
            self.assertIn(b'<w:tbl>', doc.read('word/document.xml'))
            self.assertIn(b'inventory.xlsx', doc.read('word/document.xml'))

    def test_failed_branch_leaves_independent_output_and_allows_only_definitive_retry(self):
        self.graph(['Python -> data.csv：准备数据',
                    'Python 1:data.csv -> chart.png：绘图',
                    'Excel 1:data.csv -> inventory.xlsx',
                    'Word 2:chart.png、3:inventory.xlsx -> report.docx'])
        server.wf_tick()
        steps = self.flow()['steps']
        self.python_result(steps[0]['jobId'], 'data.csv', b'name,value\nA,10')
        server.wf_tick()
        with server.db() as c:
            c.execute("UPDATE ws_jobs SET state='failed',error='测试明确失败' WHERE id=?", (steps[1]['jobId'],))
        server.wf_tick()
        server.wf_native_tick()
        server.wf_tick()
        failed = self.flow()
        self.assertEqual(failed['state'], 'blocked')
        self.assertEqual(failed['steps'][2]['state'], 'complete')
        self.assertTrue(failed['steps'][1]['canRetry'])
        server.wf_rpc(dict(action='workflow-step-retry', id=failed['id'], step=1, expectedJob=steps[1]['jobId']))
        server.wf_tick()
        fresh = self.flow()['steps']
        self.assertEqual(fresh[0]['jobId'], steps[0]['jobId'])
        self.assertEqual(fresh[2]['jobId'], steps[2]['jobId'])
        self.assertNotEqual(fresh[1]['jobId'], steps[1]['jobId'])
        self.assertEqual(fresh[1]['previousAttempts'][0]['jobId'], steps[1]['jobId'])

    def test_declared_original_and_frozen_version_are_checked(self):
        with self.assertRaisesRegex(AssertionError, '声明的产物'):
            self.graph(['Python -> data.csv：准备数据', 'Word 1:wrong.csv -> report.docx'])
        self.graph(['Python -> data.csv：准备数据', 'Word 1:data.csv -> report.docx'])
        server.wf_tick()
        first = self.flow()['steps'][0]['jobId']
        self.python_result(first, 'data.csv', b'name,value\nA,10')
        server.wf_tick()
        alternate = b'name,value\nA,99'
        with server.db() as c:
            c.execute('UPDATE ws_files SET data=?,sha256=? WHERE job=?',
                      (alternate, hashlib.sha256(alternate).hexdigest(), first))
        server.wf_native_tick()
        server.wf_tick()
        value = self.flow()
        self.assertEqual(value['state'], 'blocked')
        self.assertIn('版本变化', value['error'])
        self.assertEqual(value['steps'][1]['files'], [])


class QqSocialTests(unittest.TestCase):
    def setUp(self):
        self.qq=QqMessagingTests()
        self.qq.setUp()
        self.addCleanup(self.qq.tearDown)
        owner=patch.object(server,'qq_social_owner',return_value='20000')
        self.owner=owner.start()
        self.addCleanup(owner.stop)
        self.mid=510

    def say(self,text,*,group=False,mention=True,sender='20000',image=False):
        self.mid+=1
        segments=[dict(type='text',data=dict(text=text))]
        if group and mention:segments.insert(0,dict(type='at',data=dict(qq='10000')))
        if image:segments.append(dict(type='image',data=dict(url='https://multimedia.nt.qq.com.cn/test.png')))
        self.qq.receive(kind='group' if group else 'private',peer='40000' if group else sender,
                        sender=sender,mid=self.mid,segments=segments)
        if group and not mention:return ''
        server.qq_tick()
        return self.qq.events()[-1]['reply']

    def outbound(self,action):
        return [entry.args[1] for entry in self.qq.mock_api.call_args_list if entry.args[0]==action]

    def test_space_draft_requires_delivered_preview_and_confirm_is_idempotent(self):
        original=self.qq.mock_api.side_effect
        self.qq.mock_api.side_effect=lambda action,body,config: dict(tid='qzone-42') if action=='send_qzone_msg' else original(action,body,config)
        self.assertIn('仅自己',self.say('准备发空间 收尾测试'))
        self.assertEqual(self.outbound('send_qzone_msg'),[])
        with server.db() as c:
            c.execute("UPDATE im_events SET state='unknown' WHERE key=(SELECT source FROM im_qq_account_drafts)")
        self.assertIn('预览送达未确认',self.say('确认账号'))
        self.assertIn('收尾测试',self.say('查看QQ账号草稿'))
        self.assertIn('qzone-42',self.say('确认账号'))
        self.say('确认账号')
        self.assertEqual(self.outbound('send_qzone_msg'),[dict(content='收尾测试',ugc_right=64)])
        self.qq.mock_gen.assert_not_called()

    def test_account_signatures_avatar_and_unknown_results_never_repeat(self):
        import base64
        value=dict(self.qq.value,expectedRevision=1,mediaEnabled=True)
        server.qq_rpc(dict(action='save',route=value))
        self.assertIn('待确认',self.say('准备修改签名 一句新签名'))
        self.say('确认账号')
        self.assertEqual(self.outbound('set_self_longnick'),[dict(longNick='一句新签名')])
        self.assertIn('待确认',self.say('准备修改昵称 新的昵称'))
        self.say('确认账号')
        self.assertEqual(self.outbound('set_qq_profile'),[dict(nickname='新的昵称')])
        with patch.object(server,'qq_fetch_image',return_value=('image/png',b'fixed-image')):
            self.assertIn('已固定',self.say('准备更换头像',image=True))
        original=self.qq.mock_api.side_effect
        def api(action,body,config):
            if action=='set_qq_avatar':raise TimeoutError()
            return original(action,body,config)
        self.qq.mock_api.side_effect=api
        self.assertIn('结果未确认',self.say('确认账号'))
        self.say('确认账号')
        self.assertEqual(self.outbound('set_qq_avatar'),[dict(file='base64://'+base64.b64encode(b'fixed-image').decode())])
        with server.db() as c:self.assertIsNone(c.execute("SELECT image FROM im_qq_account_drafts WHERE kind='avatar'").fetchone()[0])

    def test_ai_image_draft_keeps_source_and_cancel_does_not_publish(self):
        material=dict(image='https://upload.wikimedia.org/wikipedia/commons/a/a0/a.png',
                      url='https://commons.wikimedia.org/wiki/File:A.png',title='花',author='作者',license='CC BY 4.0')
        with patch.object(server,'qq_discover_public',return_value=material),patch.object(
                server,'qq_fetch_image',return_value=('image/png',b'public-image')) as fetch,patch.object(
                server,'qq_social_model',return_value=dict(text='雨停以后，花还在等太阳。')) as model:
            draft=self.say('帮我写配图说说 好友可见 雨后的花')
            self.assertTrue(fetch.call_args.kwargs['public'])
            self.assertEqual(model.call_args.args[1]['topic'],'雨后的花')
        self.assertIn('好友可见',draft)
        self.assertIn('CC BY 4.0',draft)
        self.assertIn('已取消',self.say('取消账号'))
        self.assertEqual(self.outbound('send_qzone_msg'),[])

    def test_account_actions_require_the_designated_owner_and_current_binding(self):
        self.owner.return_value=''
        self.assertIn('指定管理者',self.say('准备发空间 禁止发布'))
        self.owner.return_value='20000'
        self.say('准备发空间 旧稿')
        server.qq_rpc(dict(action='save',route=dict(self.qq.value,expectedRevision=1)))
        self.assertIn('没有对应',self.say('确认账号'))
        self.assertEqual(self.outbound('send_qzone_msg'),[])

    def group(self,consent=True):
        value=self.qq.route('group','40000','test-group')
        value.update(roleId='other-role',proactive=dict(groupConsent=consent),
                     profile=dict(value['profile'],name='第二角色'))
        server.qq_rpc(dict(action='save',route=value))

    def group_row(self):
        with server.db() as c:return dict(c.execute("SELECT * FROM im_qq_group_sessions WHERE route='test-group'").fetchone())

    def test_group_allows_repeated_speakers_across_parts_and_runs_without_user_reply(self):
        private=dict(self.qq.value,expectedRevision=1,includeReferences=True,
                     profile=dict(self.qq.value['profile'],memories='不要进入群模型的私有记忆'))
        server.qq_rpc(dict(action='save',route=private))
        self.group()
        self.assertIn('可用角色',self.say('查看群聊互动',group=True))
        self.assertIn('已开启',self.say('开启群聊互动 10分钟 测试角色、第二角色｜晚饭',group=True))
        before=len(self.outbound('send_group_msg'))
        self.say('我今天吃了意面',group=True,mention=False)
        self.qq.clock.return_value+=9
        generated=dict(lines=[dict(speaker=1,text='今天想吃意面。'),dict(speaker=2,text='那我去挑配菜。'),
                              dict(speaker=1,text='我投番茄一票。')])
        with patch.object(server,'qq_social_model',return_value=generated) as model:
            server.qq_group_tick()
            context=model.call_args.args[1]
            self.assertNotIn('私有记忆',json.dumps(context,ensure_ascii=False))
            self.assertIn(dict(groupMessage='我今天吃了意面'),context['history'])
            for _ in range(3):
                server.qq_group_tick()
                self.qq.clock.return_value+=3
            self.qq.clock.return_value+=125
            server.qq_group_tick()
            self.assertEqual(model.call_count,2)
        messages=self.outbound('send_group_msg')[before:]
        self.assertEqual([item['message'][0]['data']['text'].split('｜')[0] for item in messages],
                         ['测试角色','第二角色','测试角色'])
        self.assertIn('已停止',self.say('停止群聊互动',group=True))
        self.assertEqual(self.group_row()['pending'],'[]')
        self.assertEqual(self.group_row()['sent'],3)
        self.qq.mock_gen.assert_not_called()

    def test_group_requires_consent_and_never_resends_unknown_part(self):
        self.group(consent=False)
        request='开启群聊互动 10分钟 测试角色、第二角色'
        self.assertIn('允许群内主动发言',self.say(request,group=True))
        value=self.qq.route('group','40000','test-group')
        value.update(expectedRevision=1,roleId='other-role',proactive=dict(groupConsent=True),
                     profile=dict(value['profile'],name='第二角色'))
        server.qq_rpc(dict(action='save',route=value))
        self.assertIn('已开启',self.say(request,group=True))
        self.qq.clock.return_value+=6
        with patch.object(server,'qq_group_plan',return_value=['测试角色｜一条','第二角色｜再一条']):
            server.qq_group_tick()
        original=self.qq.mock_api.side_effect
        def api(action,body,config):
            if action=='send_group_msg':raise TimeoutError()
            return original(action,body,config)
        self.qq.mock_api.side_effect=api
        before=len(self.outbound('send_group_msg'))
        server.qq_group_tick()
        server.qq_group_tick()
        self.assertEqual(self.group_row()['state'],'unknown')
        self.assertEqual(len(self.outbound('send_group_msg')),before+1)

    def test_group_drops_stale_round_and_stops_when_owner_changes(self):
        self.group()
        self.say('开启群聊互动 10分钟 测试角色、第二角色',group=True)
        self.qq.clock.return_value+=6
        def newer_message(*args):
            self.say('我们换个话题吧',group=True,mention=False)
            return ['测试角色｜旧话题','第二角色｜接旧话题']
        before=len(self.outbound('send_group_msg'))
        with patch.object(server,'qq_group_plan',side_effect=newer_message):
            server.qq_group_tick()
        self.assertEqual(self.group_row()['pending'],'[]')
        self.owner.return_value='30000'
        self.qq.clock.return_value+=9
        server.qq_group_tick()
        self.assertEqual(self.group_row()['state'],'paused')
        self.assertEqual(len(self.outbound('send_group_msg')),before)

    def test_group_restart_discards_queued_lines_and_uncertain_account_write(self):
        self.group()
        self.say('开启群聊互动 10分钟 测试角色、第二角色',group=True)
        self.say('准备发空间 我留在草稿里的文字')
        with server.db() as c:
            c.execute("UPDATE im_qq_account_drafts SET state='submitting'")
            c.execute("UPDATE im_qq_group_sessions SET state='sending',pending='[\"queued\"]'")
            server.qq_social_init(c)
        self.assertEqual(self.group_row()['state'],'unknown')
        self.assertEqual(self.group_row()['pending'],'[]')
        self.assertIn('unknown',self.say('确认账号'))
        self.assertEqual(self.outbound('send_qzone_msg'),[])

    def test_qzone_visible_audience_and_scheduled_targets_are_frozen(self):
        original=self.qq.mock_api.side_effect
        self.qq.mock_api.side_effect=lambda action,body,config: dict(tid='posted') if action=='send_qzone_msg' else original(action,body,config)
        self.assertIn('好友可见',self.say('准备发空间 好友可见 这条分享给朋友'))
        self.say('确认账号')
        self.assertIn('公开',self.say('准备发空间 公开 这条公开分享'))
        self.say('确认账号')
        draft=self.say('准备发空间 指定好友 20000、30000｜只发给这两位')
        self.assertIn('指定好友（20000、30000）',draft)
        self.assertIn('已安排',self.say('定时发布空间 2分钟'))
        self.assertIn('指定好友',self.say('查看空间计划'))
        server.qq_group_tick()
        server.qq_account_tick()
        self.assertEqual([item['ugc_right'] for item in self.outbound('send_qzone_msg')],[4,1])
        with server.db() as c:server.qq_social_init(c)
        self.qq.clock.return_value+=120
        server.qq_account_tick()
        server.qq_account_tick()
        self.assertEqual(self.outbound('send_qzone_msg')[-1],dict(content='只发给这两位',ugc_right=16,target_uins=['20000','30000']))
        self.assertEqual(len(self.outbound('send_qzone_msg')),3)

    def test_scheduled_space_plan_can_cancel_and_stops_on_binding_change(self):
        self.say('准备发空间 排除好友 30000｜测试')
        self.say('定时发布空间 2分钟')
        with server.db() as c:
            identity=c.execute("SELECT id FROM im_qq_account_drafts WHERE state='scheduled'").fetchone()[0]
        self.assertIn('已取消',self.say('取消账号 '+identity))
        self.say('准备发空间 好友可见 另一条')
        self.say('定时发布空间 2分钟')
        server.qq_rpc(dict(action='save',route=dict(self.qq.value,expectedRevision=1)))
        self.qq.clock.return_value+=125
        server.qq_account_tick()
        self.assertEqual(self.outbound('send_qzone_msg'),[])
        with server.db() as c:
            self.assertEqual([row[0] for row in c.execute('SELECT state FROM im_qq_account_drafts ORDER BY rowid')],
                             ['cancelled','expired'])

    def test_repeating_space_uses_frozen_audience_and_records_each_receipt(self):
        original=self.qq.mock_api.side_effect
        receipts=iter(('post-first','post-second'))
        self.qq.mock_api.side_effect=lambda action,body,config: dict(tid=next(receipts)) if action=='send_qzone_msg' else original(action,body,config)
        self.say('准备发空间 指定好友 30000｜周期测试')
        with server.db() as c:identity=c.execute('SELECT id FROM im_qq_account_drafts').fetchone()[0]
        command=f'循环发布空间 2次 每隔1天 首次2分钟 {identity}'
        with server.db() as c:c.execute("UPDATE im_events SET state='unknown' WHERE key=(SELECT source FROM im_qq_account_drafts)")
        self.assertIn('预览送达未确认',self.say(command))
        self.assertIn('周期测试',self.say('查看QQ账号草稿 '+identity))
        self.assertIn('0/2',self.say(command))
        self.assertEqual(self.outbound('send_qzone_msg'),[])
        self.qq.clock.return_value+=120
        server.qq_account_tick()
        server.qq_account_tick()
        self.assertIn('1/2',self.say('查看空间计划'))
        with server.db() as c:server.qq_social_init(c)
        self.qq.clock.return_value+=86400
        server.qq_account_tick()
        records=self.say('查看空间记录 '+identity)
        self.assertIn('post-first',records)
        self.assertIn('post-second',records)
        self.assertEqual(self.outbound('send_qzone_msg'),[dict(content='周期测试',ugc_right=16,target_uins=['30000'])]*2)

    def test_repeating_space_unknown_or_cancel_stops_remaining_posts(self):
        original=self.qq.mock_api.side_effect
        def api(action,body,config):
            if action=='send_qzone_msg':raise TimeoutError()
            return original(action,body,config)
        self.qq.mock_api.side_effect=api
        self.say('准备发空间 仅自己 超时测试')
        with server.db() as c:identity=c.execute('SELECT id FROM im_qq_account_drafts').fetchone()[0]
        self.say(f'循环发布空间 3次 每隔1天 首次2分钟 {identity}')
        self.qq.clock.return_value+=120
        server.qq_account_tick()
        self.qq.clock.return_value+=86400
        server.qq_account_tick()
        self.assertIn('结果未确认，后续已停止',self.say('查看空间记录 '+identity))
        self.assertEqual(len(self.outbound('send_qzone_msg')),1)
        self.say('准备发空间 仅自己 取消测试')
        with server.db() as c:cancel_id=c.execute("SELECT id FROM im_qq_account_drafts WHERE state='draft'").fetchone()[0]
        self.say(f'循环发布空间 2次 每隔1天 首次2分钟 {cancel_id}')
        self.assertIn('已取消',self.say('取消账号 '+cancel_id))
        self.qq.clock.return_value+=120
        server.qq_account_tick()
        self.assertEqual(len(self.outbound('send_qzone_msg')),1)

    def test_repeating_space_restart_after_submission_intent_does_not_show_old_success(self):
        self.say('准备发空间 仅自己 重启测试')
        with server.db() as c:
            identity=c.execute("SELECT id FROM im_qq_account_drafts WHERE state='draft'").fetchone()[0]
        self.say(f'循环发布空间 3次 每隔1天 首次2分钟 {identity}')
        with server.db() as c:
            c.execute("UPDATE im_qq_account_drafts SET state='submitting',series_sent=1,result='旧回执' WHERE id=?",(identity,))
            server.qq_social_init(c)
        answer=self.say('查看空间记录 '+identity)
        self.assertIn('第 2 次',answer)
        self.assertIn('后续已停止',answer)
        self.assertNotIn('旧回执',answer)
        self.qq.clock.return_value+=86400
        server.qq_account_tick()
        self.assertEqual(self.outbound('send_qzone_msg'),[])

    def test_group_pace_limit_pause_resume_and_receipt_log(self):
        self.group()
        start=self.say('开启群聊互动 10分钟 测试角色、第二角色｜晚饭｜活跃｜2轮',group=True)
        self.assertIn('2 轮 · 活跃',start)
        self.qq.clock.return_value+=6
        with patch.object(server,'qq_group_plan',return_value=['测试角色｜第一轮']):
            server.qq_group_tick()
        before=self.group_row()
        self.assertIn('已暂停',self.say('暂停群聊互动',group=True))
        self.assertEqual(self.group_row()['pending'],'[]')
        self.assertIn('已继续',self.say('继续群聊互动',group=True))
        self.assertEqual(self.group_row()['until'],before['until'])
        self.assertIn('1/2',self.say('查看群聊互动',group=True))
        self.qq.clock.return_value+=6
        with patch.object(server,'qq_group_plan',return_value=['第二角色｜第二轮']):
            server.qq_group_tick()
        server.qq_group_tick()
        self.assertLessEqual(self.group_row()['due']-self.qq.clock.return_value,55)
        log=self.say('查看群聊互动记录',group=True)
        self.assertIn('管理者继续互动',log)
        self.assertIn('QQ 接口已接受 · QQ 消息',log)
        self.qq.clock.return_value+=56
        server.qq_group_tick()
        self.assertEqual(self.group_row()['state'],'complete')

    def test_group_topic_change_discards_inflight_old_topic(self):
        self.group()
        self.say('开启群聊互动 10分钟 测试角色、第二角色｜旧话题',group=True)
        self.qq.clock.return_value+=6
        def plan(*args):
            self.assertIn('已切换',self.say('切换群聊话题：新话题',group=True))
            return ['测试角色｜旧内容']
        with patch.object(server,'qq_group_plan',side_effect=plan):
            server.qq_group_tick()
        self.assertEqual(self.group_row()['pending'],'[]')
        self.qq.clock.return_value+=6
        with patch.object(server,'qq_group_plan',return_value=['第二角色｜新内容']) as model:
            server.qq_group_tick()
            self.assertEqual(model.call_args.args[1],'新话题')

    def test_group_opt_in_restart_continues_only_before_any_send_intent(self):
        self.group()
        self.say('开启群聊互动 10分钟 测试角色、第二角色｜晚饭｜重启后继续',group=True)
        with server.db() as c:
            c.execute("UPDATE im_qq_group_sessions SET pending='[\"旧内容\"]',rounds=1")
            server.qq_social_init(c)
        row=self.group_row()
        self.assertEqual((row['state'],row['pending'],row['rounds']),('active','[]',1))
        self.qq.clock.return_value+=21
        with patch.object(server,'qq_group_plan',return_value=['测试角色｜新一轮']) as plan:
            server.qq_group_tick()
            plan.assert_called_once()
        with server.db() as c:
            c.execute("UPDATE im_qq_group_sessions SET state='sending'")
            server.qq_social_init(c)
        self.assertEqual((self.group_row()['state'],self.group_row()['pending']),('unknown','[]'))

    def test_group_waits_for_login_recovery_before_first_send(self):
        self.group()
        self.say('开启群聊互动 10分钟 测试角色、第二角色',group=True)
        self.qq.clock.return_value+=6
        with patch.object(server,'qq_group_plan',return_value=['测试角色｜要发送的内容']):
            server.qq_group_tick()
        before=len(self.outbound('send_group_msg'))
        original=self.qq.mock_api.side_effect
        def unavailable(action,body,config):
            if action=='get_login_info':raise TimeoutError()
            return original(action,body,config)
        self.qq.mock_api.side_effect=unavailable
        server.qq_group_tick()
        self.assertEqual(len(self.outbound('send_group_msg')),before)
        self.assertEqual(self.group_row()['login_failures'],1)
        self.qq.mock_api.side_effect=original
        self.qq.clock.return_value+=16
        server.qq_group_tick()
        self.assertEqual(len(self.outbound('send_group_msg')),before+1)
        self.assertEqual(self.group_row()['login_failures'],0)

    def test_read_only_diagnostic_does_not_call_models_or_account_actions(self):
        with patch('shutil.which',return_value=None):
            reply=self.say('QQ接入自检')
        self.assertIn('主电脑 Hermes',reply)
        self.assertIn('缺少 Tesseract',reply)
        self.assertEqual(self.outbound('send_qzone_msg'),[])
        self.qq.mock_gen.assert_not_called()

    def test_group_hermes_uses_original_queue_and_releases_verified_picture(self):
        import hashlib,base64
        self.group()
        self.assertIn('Hermes',self.say('开启群聊互动 10分钟 测试角色、第二角色｜晚饭｜Hermes｜配图',group=True))
        with server.db() as c:
            server.hm_init(c)
            c.execute("""INSERT INTO hm_workers(id,secret,enabled,last_seen,ready,link_version)
                         VALUES('host',?,1,?,1,2)""",(hashlib.sha256(b'worker-token').hexdigest(),self.qq.clock.return_value))
        self.qq.clock.return_value+=6
        server.qq_group_tick()
        identity=self.group_row()['hermes_job']
        self.assertTrue(identity)
        self.qq.clock.return_value+=3
        server.qq_group_tick()
        self.assertEqual(self.group_row()['hermes_job'],identity)
        claim=server.hm_worker(dict(action='work',ready=True,linkVersion=2),'Bearer worker-token')['job']
        self.assertEqual(claim['id'],identity)
        output=json.dumps(dict(lines=[dict(speaker=1,text='选一份意面吧。'),dict(speaker=2,text='那就加番茄。')],imageTopic='意面'))
        server.hm_worker(dict(action='update',id=identity,claim=claim['claim'],state='completed',seq=1,
                              runId='run-1',output=output),'Bearer worker-token')
        asset=dict(image='https://upload.wikimedia.org/wikipedia/commons/a/a0/a.png',
                   url='https://commons.wikimedia.org/wiki/File:A.png',title='意面',author='作者',license='CC BY 4.0')
        with patch.object(server,'qq_social_model') as cloud,patch.object(server,'qq_discover_public',return_value=asset),patch.object(
                server,'qq_fetch_image',return_value=('image/png',b'picture')):
            self.qq.clock.return_value+=3
            server.qq_group_tick()
            for _ in range(3):
                server.qq_group_tick()
                self.qq.clock.return_value+=3
            cloud.assert_not_called()
        message=self.outbound('send_group_msg')[-1]['message']
        self.assertIn('CC BY 4.0',message[0]['data']['text'])
        self.assertEqual(message[1]['data']['file'],'base64://'+base64.b64encode(b'picture').decode())


class QqWorkflowConfirmationTests(unittest.TestCase):
    def setUp(self):
        self.workshop=PythonWorkshopTests()
        self.workshop.setUp()
        self.addCleanup(self.workshop.tearDown)
        self.revision=self.workshop.configure()
        self.qq=self.workshop.f

    def process(self,text,mid):
        self.qq.receive(mid=mid,segments=[dict(type='text',data=dict(text=text))])
        server.qq_tick()
        return self.qq.events()[-1]['reply']

    def drafts(self):
        with server.db() as c:return c.execute("SELECT id,state,body FROM ws_workflows ORDER BY rowid").fetchall()

    def test_short_confirmation_freezes_flags_and_deduplicates(self):
        text='/流程 无资料 自动报告\n制作一份数据 CSV\n读取前一步并绘图'
        self.assertIn('回复「确认」',self.process(text,1))
        self.assertIn('已确认并启动',self.process('确认',2))
        self.process('确认1',3)
        rows=self.drafts()
        self.assertEqual(len(rows),1)
        self.assertEqual(rows[0]['state'],'running')
        body=json.loads(rows[0]['body'])
        self.assertEqual(body['inputs'],{})
        self.assertTrue(body['computerReportOnComplete'])
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_qq_progress').fetchone()[0],1)
        self.qq.mock_gen.assert_not_called()

    def test_numbered_selection_and_cancel_use_the_shown_queue(self):
        self.process('/流程\n准备 CSV\n绘图',1)
        self.process('/流程\n准备第二份 CSV\n汇总第二份',2)
        self.assertIn('确认2',self.process('/待确认流程',3))
        self.process('确认',4)
        self.assertEqual([r['state'] for r in self.drafts()],['draft','draft'])
        self.process('确认第2条',5)
        self.process('取消',6)
        self.assertEqual([r['state'] for r in self.drafts()],['stopped','running'])

    def test_stale_or_unacknowledged_view_cannot_confirm(self):
        self.process('/流程\n准备 CSV\n绘图',1)
        with server.db() as c:c.execute("UPDATE im_events SET state='unknown',sent_id=''")
        self.assertIn('已失效',self.process('确认1',2))
        self.process('/待确认流程',3)
        self.qq.clock.return_value+=601
        self.assertIn('已失效',self.process('确认1',4))
        self.assertEqual(self.drafts()[0]['state'],'draft')

    def test_heartbeat_runs_at_five_minutes_and_stops_when_paused(self):
        self.process('/流程\n准备 CSV\n绘图',1)
        self.process('确认',2)
        self.qq.clock.return_value+=299
        self.assertFalse(server.wf_qq_progress_tick(server.qq_config()))
        self.qq.clock.return_value+=1
        self.assertTrue(server.wf_qq_progress_tick(server.qq_config()))
        self.assertIn('第 1/2 步',str(self.qq.mock_api.call_args))
        self.assertFalse(server.wf_qq_progress_tick(server.qq_config()))
        self.qq.clock.return_value+=300
        self.assertTrue(server.wf_qq_progress_tick(server.qq_config()))
        self.process('/暂停流程 '+self.drafts()[0]['id'][:8],3)
        self.qq.clock.return_value+=300
        self.assertFalse(server.wf_qq_progress_tick(server.qq_config()))

    def test_natural_lifecycle_never_uses_an_ambiguous_or_unconfirmed_flow(self):
        self.assertIn('回复“确认”',self.process('QQ功能',11))
        self.process('/流程\n准备 CSV\n绘图',12)
        self.assertIn('没有符合条件',self.process('继续流程',13))
        self.assertEqual(self.drafts()[0]['state'],'draft')
        self.assertIn('待确认流程',self.process('有哪些待确认流程',14))
        self.process('确认',15)
        self.process('/流程\n准备第二份 CSV\n汇总',16)
        self.process('确认',17)
        rows=self.drafts()
        self.assertIn('有多条符合条件',self.process('暂停流程',18))
        self.assertIn('已暂停',self.process('暂停流程 '+rows[0]['id'][:8],19))
        self.assertIn('自动推进中',self.process('继续流程',20))
        self.assertIn('有多条符合条件',self.process('停止流程',21))
        self.assertIn('已停止',self.process('停止流程 '+rows[1]['id'][:8],22))
        self.assertEqual([r['state'] for r in self.drafts()],['running','stopped'])
        self.qq.mock_gen.assert_not_called()

    def test_natural_retry_replaces_only_an_explicitly_failed_empty_step(self):
        self.process('/流程\n准备 CSV\n绘图',31)
        self.process('确认',32)
        identity=self.drafts()[0]['id']
        with server.db() as c:
            step=c.execute('SELECT job FROM ws_workflow_steps WHERE flow=? AND idx=0',(identity,)).fetchone()[0]
            server.ws_enqueue(c,dict(title='测试步骤',code='print(1)'),source='qq',route='route',
                              sender='20000',revision=self.revision,identity=step)
            c.execute("UPDATE ws_jobs SET state='unknown' WHERE id=?",(step,))
            c.execute("UPDATE ws_workflows SET state='blocked' WHERE id=?",(identity,))
        self.assertIn('结果不明',self.process('重试第1步',33))
        with server.db() as c:c.execute("UPDATE ws_jobs SET state='failed' WHERE id=?",(step,))
        self.assertIn('已安排第 1 步重试',self.process('重试第1步',34))
        with server.db() as c:
            self.assertNotEqual(c.execute('SELECT job FROM ws_workflow_steps WHERE flow=? AND idx=0',(identity,)).fetchone()[0],step)
            self.assertEqual(c.execute('SELECT job FROM ws_workflow_previous_steps WHERE flow=?',(identity,)).fetchone()[0],step)
        self.qq.mock_gen.assert_not_called()

    def quick_reply(self,content):
        return json.dumps({'choices':[{'finish_reason':'stop','message':{'content':content}}]})

    def test_quick_task_paraphrase_creates_draft_and_uses_no_old_files(self):
        self.process('/输入 old.csv\nname,value\nZ,900',1)
        draft=dict(action='draft',steps=['按 A=10、B=20 保存 data.csv','读 data.csv 并制作 chart.png 与 summary.csv'])
        content='```json\n'+json.dumps(draft,ensure_ascii=False)+'\n```'
        with patch.dict(os.environ,DEEPSEEK_MODEL='fixture',DEEPSEEK_API_KEY='fixture'),patch.object(server,'post',return_value=self.quick_reply(content)) as model:
            reply=self.process('能帮我安排一下这份交付吗，A=10、B=20，先落盘，再用那份表格画图并整理汇总',2)
            self.assertIn('待你确认',reply)
            self.assertIn('本次初始资料：无',reply)
            self.assertEqual(model.call_count,1)
            self.assertNotIn('Z,900',str(model.call_args))
        flow=self.drafts()[0]
        self.assertEqual(flow['state'],'draft')
        self.assertEqual(json.loads(flow['body'])['goals'],draft['steps'])
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],0)
            self.assertEqual(c.execute('SELECT attempts FROM im_daily').fetchone()[0],1)
            plan=json.loads(c.execute('SELECT body FROM im_qq_tool_plans').fetchone()[0])
            self.assertEqual((plan['method'],plan['state']),('quick-intent','ready'))
        self.assertIn('已确认并启动',self.process('确认',3))
        self.assertIn(flow['id'][:8],self.process('刚才那个流程目前还剩多少步',4))
        self.assertIn(flow['id'][:8],self.process('查看流程'+flow['id'][:8]+'的状态',5))
        self.qq.mock_gen.assert_not_called()

    def test_quick_single_task_freezes_selected_file_and_can_cancel(self):
        self.process('/输入 data.csv\nname,value\nA,10',1)
        self.process('/输入 other.csv\nname,value\nX,500',2)
        raw=self.quick_reply(json.dumps(dict(action='make',steps=['读取 data.csv 后制作汇总 summary.csv'])))
        with patch.dict(os.environ,DEEPSEEK_MODEL='fixture',DEEPSEEK_API_KEY='fixture'),patch.object(server,'post',return_value=raw):
            self.assertIn('本次初始资料：data.csv',self.process('/分析任务 用 data.csv 交一份汇总结果',3))
        flow=self.drafts()[0]
        self.assertEqual(len(json.loads(flow['body'])['goals']),1)
        self.assertEqual(list(json.loads(flow['body'])['inputs']),['data.csv'])
        self.assertIn('已取消',self.process('取消',4))
        self.assertEqual(self.drafts()[0]['state'],'stopped')
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM ws_jobs').fetchone()[0],0)

    def test_quick_intent_handles_invalid_output_and_unsupported_actions(self):
        with patch.dict(os.environ,DEEPSEEK_MODEL='fixture',DEEPSEEK_API_KEY='fixture'),patch.object(server,'post',side_effect=[
            self.quick_reply('not json'),self.quick_reply('{"action":"/停止流程"}')]) as model:
            for i in (1,2):
                self.assertIn('没有安排执行',self.process('/分析任务 给我准备一份数据清单',i))
            self.process('/分析任务 给我准备一份数据清单',2)
            self.assertEqual(model.call_count,2)
        self.assertEqual(self.drafts(),[])
        self.qq.mock_gen.assert_not_called()

    def test_quick_read_only_tool_query_and_ordinary_chat_are_separate(self):
        self.assertEqual(server.qq_natural_request('如果我让你整理一下附件会怎样'),'')
        self.assertEqual(server.qq_natural_request('晚上好，今天过得怎么样'),'')
        self.assertEqual(server.qq_natural_request('别生成文件，只说怎么制作表格'),'')
        raw=self.quick_reply('{"action":"tool_status"}')
        with patch.dict(os.environ,DEEPSEEK_MODEL='fixture',DEEPSEEK_API_KEY='fixture'),patch.object(server,'post',return_value=raw):
            self.assertIn('还没有你的临时工具任务',self.process('/分析任务 我那几个制作还有没有等着的',1))
        self.assertEqual(self.drafts(),[])
        self.qq.mock_gen.assert_not_called()

    def test_quick_task_can_complete_one_step_and_expose_its_files(self):
        raw=self.quick_reply('{"action":"make","steps":["用给定数值制作 summary.csv，写出实际合计 30"]}')
        with patch.dict(os.environ,DEEPSEEK_MODEL='fixture',DEEPSEEK_API_KEY='fixture'),patch.object(server,'post',return_value=raw):
            self.assertIn('写出实际合计 30',self.process('/分析任务 给我一份 A=10、B=20 的汇总表',1))
        self.assertIn('已确认并启动',self.process('确认',2))
        with patch.object(server.threading.Thread,'start'):
            server.wf_tick()
        flow=self.drafts()[0]
        with server.db() as c:
            step=c.execute('SELECT job FROM ws_workflow_steps WHERE flow=?',(flow['id'],)).fetchone()[0]
            data=b'name,value\ntotal,30\n'
            c.execute("UPDATE ws_jobs SET state='complete' WHERE id=?",(step,))
            c.execute('INSERT INTO ws_files(job,idx,name,mime,data,sha256) VALUES(?,0,?,?,?,?)',
                      (step,'summary.csv','text/csv',data,hashlib.sha256(data).hexdigest()))
        server.wf_tick()
        self.assertEqual(self.drafts()[0]['state'],'complete')
        self.assertIn('summary.csv',self.process('查看流程产物',3))
        self.qq.mock_gen.assert_not_called()

    def test_quick_task_stops_before_analysis_when_latest_upload_failed(self):
        self.process('/输入 old.csv\nname,value\nZ,900',1)
        self.qq.receive(mid=2,segments=[dict(type='file',data=dict(name='bad.csv',size=10,url='https://gzc-download.ftn.qq.com/file'))])
        with patch.object(server,'qq_fetch_input_bytes',side_effect=OSError('fixture error')):
            server.qq_tick()
        with patch.object(server,'post') as model:
            reply=self.process('/分析任务 把刚上传来的那份资料核对一下，顺便导出新表',3)
            model.assert_not_called()
        self.assertIn('没有导入成功',reply)
        self.assertEqual(self.drafts(),[])


class QqCapacityTests(unittest.TestCase):
    def setUp(self):self.f=QqMessagingTests();self.f.setUp()
    def tearDown(self):self.f.tearDown()
    def save(self,**updates):
        state=server.qq_rpc(dict(action='capacity-get'));values=dict(state['values'],**updates)
        return server.qq_rpc(dict(action='capacity-save',revision=state['revision'],values=values))
    def test_defaults_are_larger_and_read_has_no_model_send_or_config_write(self):
        with server.db() as c:before=c.execute('SELECT count(*) FROM im_qq_capacity').fetchone()[0]
        state=server.qq_rpc(dict(action='capacity-get'))
        self.assertEqual(state['values']['memoryEntries'],1000);self.assertEqual(state['values']['stickerEntries'],256);self.assertEqual(state['values']['historyChars'],32000)
        self.assertEqual(state['revision'],0);self.f.mock_api.assert_not_called();self.f.mock_gen.assert_not_called()
        with server.db() as c:self.assertEqual(before,c.execute('SELECT count(*) FROM im_qq_capacity').fetchone()[0])
    def test_save_is_persistent_and_does_not_republish_routes(self):
        before=server.qq_state()['routes'][0]['revision'];state=self.save(historyChars=64000)
        self.assertEqual(state['revision'],1);self.assertEqual(server.qq_rpc(dict(action='capacity-get'))['values']['historyChars'],64000)
        self.assertEqual(server.qq_state()['routes'][0]['revision'],before);self.f.mock_api.assert_not_called();self.f.mock_gen.assert_not_called()
    def test_stale_revision_does_not_overwrite(self):
        state=server.qq_rpc(dict(action='capacity-get'));self.save(memoryEntries=1500)
        with self.assertRaises(AssertionError):server.qq_rpc(dict(action='capacity-save',revision=state['revision'],values=state['values']))
        self.assertEqual(server.qq_capacity()['memoryEntries'],1500)
    def test_invalid_extra_fields_boolean_and_cross_field_values_rejected_atomically(self):
        for changes in (dict(historyStored=True),dict(unknown=1),dict(stickerRouteMB=9000),dict(historyTurns=200),dict(stickerGlobalMB=32),dict(mergeChars=12000,messageChars=20000)):
            with self.assertRaises(AssertionError):self.save(**changes)
        self.assertEqual(server.qq_rpc(dict(action='capacity-get'))['revision'],0)
    def test_old_3000_character_limit_is_really_expanded(self):
        self.f.receive(segments=[dict(type='text',data=dict(text='字'*6000))]);self.assertEqual(len(self.f.events()),1)
        self.save(messageChars=3000);self.f.receive(mid=2,segments=[dict(type='text',data=dict(text='字'*6000))]);self.assertEqual(len(self.f.events()),1)
    def test_more_than_old_ten_history_turns_reach_generation_in_order(self):
        with server.db() as c:
            for i in range(20):c.execute('INSERT INTO im_history VALUES(?,?,?,?,?,?)',('past'+str(i),'route','20000','问题'+str(i),'回复'+str(i),server.time.time()-100+i))
        self.f.receive();server.qq_tick();history=self.f.mock_gen.call_args.args[1]
        self.assertEqual(len(history),40);self.assertIn('问题0',history[0]['content']);self.assertIn('问题19',history[-2]['content'])
    def test_memory_past_200_is_stored_without_evicting(self):
        route=dict(self.f.value)
        with server.db() as c:
            for i in range(201):self.assertIsNotNone(server.qq_memory_put(c,route,'20000','主题'+str(i),'内容'+str(i),'note','manual',active=True))
        self.save(memoryEntries=200)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM im_qq_memories').fetchone()[0],201)
            self.assertIsNone(server.qq_memory_put(c,route,'20000','新增','新内容','note','manual',active=True))
    def test_automatic_sticker_collection_crosses_old_32_limit(self):
        route=dict(self.f.value,mediaEnabled=True,stickerCollect=True,stickerSending=True)
        with server.db() as c:
            for i in range(32):c.execute('INSERT INTO im_stickers VALUES(?,?,?,?,?,?,?,?)',('route',str(i),'旧素材','happy','image/gif',b'GIF89a',1,server.time.time()))
        answer=server.QqReply('收到','happy');answer.collections=[dict(data=b'GIF89a-new',sticker=True,summary='[动画表情]')]
        with server.db() as c:self.assertIn('已自动收藏',server.qq_collect_sticker(c,route,answer))
        with server.db() as c:self.assertEqual(c.execute('SELECT count(*) FROM im_stickers').fetchone()[0],33)
    def test_reducing_capacity_does_not_delete_existing_stickers(self):
        with server.db() as c:
            for i in range(40):c.execute('INSERT INTO im_stickers VALUES(?,?,?,?,?,?,?,?)',('route',str(i),'旧素材','happy','image/gif',b'GIF89a',1,server.time.time()))
        state=self.save(stickerEntries=32);self.assertEqual(state['usage']['stickerCount'],40)
    def test_http_capacity_save_requires_owner_token(self):
        import http.client,threading
        listener=server.ThreadingHTTPServer(('127.0.0.1',0),server.Handler);thread=threading.Thread(target=listener.serve_forever,daemon=True);thread.start()
        try:
            with patch.dict(os.environ,KIVOTOS_TOKEN='capacity-owner'),patch.object(server.Handler,'log_message'):
                conn=http.client.HTTPConnection('127.0.0.1',listener.server_port,timeout=5)
                conn.request('POST','/cloud/messaging/manage','',{'Authorization':'Bearer wrong','Content-Type':'application/json'});self.assertEqual(conn.getresponse().status,401);conn.close()
                conn=http.client.HTTPConnection('127.0.0.1',listener.server_port,timeout=5)
                conn.request('POST','/cloud/messaging/manage',json.dumps(dict(action='capacity-get')),{'Authorization':'Bearer capacity-owner','Content-Type':'application/json'})
                response=conn.getresponse();self.assertEqual(response.status,200);self.assertEqual(json.loads(response.read())['qqCapacityVersion'],1);conn.close()
        finally:listener.shutdown();listener.server_close();thread.join(5)


class QqCapacityHermesBudgetTests(unittest.TestCase):
    def test_only_old_history_is_reduced_and_current_system_are_preserved(self):
        messages=[dict(role='system',content='rules'),dict(role='user',content='old'*10000),dict(role='assistant',content='answer'*10000),dict(role='user',content='current'),dict(role='system',content='contract')]
        result=server.qq_hermes_capacity_context(messages)
        self.assertEqual([m['content'] for m in result],['rules','current','contract']);self.assertEqual(len(messages),5)
    def test_current_message_is_never_silently_clipped(self):
        with self.assertRaises(server.QqHermesFailure):server.qq_hermes_capacity_context([dict(role='system',content='rules'),dict(role='user',content='x'*60000)])


class QqCapacityPagingTests(unittest.TestCase):
    def test_more_than_200_memories_are_managed_in_bounded_pages_even_after_lowering_limit(self):
        f=QqMessagingTests();f.setUp()
        try:
            with server.db() as c:
                for i in range(205):server.qq_memory_put(c,f.value,'20000','主题'+str(i),'内容'+str(i),'note','manual',active=True)
            state=server.qq_rpc(dict(action='capacity-get'));server.qq_rpc(dict(action='capacity-save',revision=0,values=dict(state['values'],memoryEntries=200)))
            first=server.qq_rpc(dict(action='memory-list',routeId='route'));second=server.qq_rpc(dict(action='memory-list',routeId='route',offset=200))
            self.assertEqual(first['total'],205);self.assertEqual(len(first['items']),200);self.assertTrue(first['hasMore']);self.assertEqual(len(second['items']),5);self.assertFalse(second['hasMore'])
            self.assertFalse({x['id'] for x in first['items']} & {x['id'] for x in second['items']});f.mock_gen.assert_not_called();f.mock_api.assert_not_called()
        finally:f.tearDown()
