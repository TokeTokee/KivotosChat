"""Isolated phone-presence lease tests. Run: python -m unittest test_presence -v."""
import copy
import http.client
import json
import os
import tempfile
import threading
import unittest
from unittest.mock import patch

import server


class PresenceTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        db = patch.object(server, 'DB', os.path.join(tmp.name, 'presence.db'))
        db.start()
        self.addCleanup(db.stop)
        clock = patch.object(server.time, 'time', return_value=server.dt.datetime(
            2026, 10, 25, 12, tzinfo=server.TZ).timestamp())
        self.clock = clock.start()
        self.addCleanup(clock.stop)
        env = patch.dict(os.environ, {'NTFY_TOKEN': 'test', 'KIVOTOS_TOKEN': 'test-presence-token'})
        env.start()
        self.addCleanup(env.stop)
        post = patch.object(server, 'post', return_value=b'{}')
        self.post = post.start()
        self.addCleanup(post.stop)
        generate = patch.object(server, 'generate', return_value='A fresh greeting')
        self.generate = generate.start()
        self.addCleanup(generate.stop)
        server.init()
        self.role = dict(id='role', name='Role', persona='', memories='', enabled=True,
                         mode='dialogue', messages=[], settings=dict(
                             min=1, max=1, start=0, end=23, limit=2, maxUnanswered=2))
        server.save_role(self.role)
        with server.db() as c:
            c.execute('UPDATE roles SET next=0')

    def presence(self, online=True, ids=None):
        return server.phone_presence(dict(ids=ids if ids is not None else ['role'], online=online))

    def test_release_only_clears_own_device_lease(self):
        for device in ('phone','desktop'):
            server.phone_presence(dict(ids=['role'],online=True,deviceId=device))
        server.phone_presence(dict(ids=['role'],online=False,deviceId='phone'))
        self.presence(False)
        with server.db() as c:
            self.assertGreater(server.presence_until(c,'role',server.time.time()),0)
        server.phone_presence(dict(ids=['role'],online=False,deviceId='desktop'))
        with server.db() as c:
            self.assertEqual(server.presence_until(c,'role',server.time.time()),0)

    def status(self, role='role'):
        with server.db() as c:
            return server.role_status(c, role)

    def scheduling_state(self):
        with server.db() as c:
            return ([tuple(r) for r in c.execute('SELECT * FROM roles ORDER BY id')],
                    [tuple(r) for r in c.execute('SELECT * FROM outreach_state ORDER BY role')])

    def messages(self):
        with server.db() as c:
            return [dict(r) for r in c.execute('SELECT * FROM messages')]

    def test_old_client_without_presence_runs_unchanged(self):
        self.assertEqual(self.status()['presenceVersion'], 1)
        self.assertEqual(self.status()['presenceUntil'], 0)
        self.assertFalse(self.status()['presenceOnline'])
        server.tick()
        self.generate.assert_called_once()
        self.assertEqual(len(self.messages()), 1)
        self.assertEqual(self.status()['attemptsToday'], 1)

    def test_online_skips_generation_without_touching_schedule_or_quota(self):
        before = self.scheduling_state()
        result = self.presence()
        self.assertEqual(result['until'], self.clock.return_value + 90)
        self.assertEqual(result['leaseSeconds'], 90)
        server.tick()
        self.generate.assert_not_called()
        self.assertEqual(self.scheduling_state(), before)
        self.assertEqual(self.status()['presenceUntil'], result['until'])
        self.assertTrue(self.status()['presenceOnline'])

    def test_expiry_restores_original_due_behavior_without_offline_notice(self):
        until = self.presence()['until']
        self.clock.return_value = until - 0.001
        server.tick()
        self.generate.assert_not_called()
        self.clock.return_value = until
        self.assertFalse(self.status()['presenceOnline'])
        self.assertEqual(self.status()['presenceUntil'], 0)
        server.tick()
        self.generate.assert_called_once()
        self.assertEqual(len(self.messages()), 1)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT count(*) FROM phone_presence').fetchone()[0], 0)

    def test_renewal_extends_lease_and_initialization_preserves_it(self):
        old_until = self.presence()['until']
        self.clock.return_value += 30
        new_until = self.presence()['until']
        self.assertEqual(new_until, old_until + 30)
        # init() is the restart migration path; each db() opens a fresh SQLite connection.
        server.init()
        self.clock.return_value = old_until
        server.tick()
        self.generate.assert_not_called()
        self.assertEqual(self.status()['presenceUntil'], new_until)
        self.clock.return_value = new_until
        server.tick()
        self.generate.assert_called_once()

    def test_offline_releases_only_listed_ids_and_keeps_settings(self):
        self.presence(ids=['role', 'other'])
        before = self.scheduling_state()
        result = self.presence(False)
        self.assertFalse(result['online'])
        self.assertEqual(result['until'], 0)
        self.assertEqual(self.scheduling_state(), before)
        with server.db() as c:
            self.assertGreater(server.presence_until(c, 'other', self.clock.return_value), 0)
        server.tick()
        self.generate.assert_called_once()

    def test_lease_before_first_sync_prevents_first_tick_generation(self):
        self.presence(ids=['new'])
        new_role = dict(self.role, id='new')
        server.save_role(new_role)
        self.presence()
        with server.db() as c:
            c.execute('UPDATE roles SET next=0')
        server.tick()
        self.generate.assert_not_called()
        self.assertTrue(self.status('new')['presenceOnline'])

    def test_online_one_role_does_not_pause_other_roles(self):
        server.save_role(dict(self.role, id='other'))
        with server.db() as c:
            c.execute('UPDATE roles SET next=0')
        self.presence()
        server.tick()
        self.generate.assert_called_once()
        self.assertEqual(self.generate.call_args.args[0]['id'], 'other')

    def test_expiry_does_not_bypass_existing_daily_limit(self):
        with server.db() as c:
            c.execute('UPDATE roles SET attempts=2,day=?', ('2026-10-25',))
        self.clock.return_value = self.presence()['until']
        before = self.scheduling_state()
        server.tick()
        self.generate.assert_not_called()
        self.assertEqual(self.scheduling_state(), before)
        self.assertEqual(self.status()['remainingAttempts'], 0)

    def test_expiry_does_not_enable_disabled_role(self):
        server.save_role(dict(self.role, enabled=False))
        self.clock.return_value = self.presence()['until']
        server.tick()
        self.generate.assert_not_called()
        self.assertFalse(self.status()['enabled'])

    def test_due_appointment_runs_once_while_online(self):
        self.presence()
        with server.db() as c:
            c.execute("INSERT INTO events VALUES('appointment','role','Dinner',?,'story','pending')",
                      (self.clock.return_value,))
        server.tick()
        server.tick()
        self.generate.assert_called_once()
        self.assertTrue(self.generate.call_args.args[0]['_appointment'])
        self.assertEqual(self.messages()[0]['mode'], 'story')
        self.assertEqual(self.status()['attemptsToday'], 0)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT state FROM events').fetchone()[0], 'sent')

    def test_phone_takeover_discards_inflight_random_reply(self):
        def generate(p):
            self.presence()
            return 'Already generating when phone opened'
        self.generate.side_effect = generate
        server.tick()
        self.assertEqual(self.messages(), [])
        self.assertEqual(self.status()['attemptsToday'], 1)
        self.assertEqual(self.status()['unanswered'], 0)
        self.post.assert_not_called()

    def test_phone_takeover_does_not_discard_inflight_appointment(self):
        with server.db() as c:
            c.execute("INSERT INTO events VALUES('appointment','role','Dinner',?,'dialogue','pending')",
                      (self.clock.return_value,))
        def generate(p):
            self.presence()
            return 'The appointment is due'
        self.generate.side_effect = generate
        server.tick()
        self.assertEqual(len(self.messages()), 1)
        with server.db() as c:
            self.assertEqual(c.execute('SELECT state FROM events').fetchone()[0], 'sent')

    def test_online_does_not_stop_notifications_for_saved_messages(self):
        with server.db() as c:
            c.execute("INSERT INTO messages(id,role,text,time,mode) VALUES('saved','role','Existing',1000,'dialogue')")
        self.presence()
        server.tick()
        self.generate.assert_not_called()
        self.post.assert_called_once()
        self.assertEqual(self.messages()[0]['notified'], 1)

    def test_validation_is_atomic_and_requires_real_boolean_and_bounded_ids(self):
        self.presence()
        before = self.status()['presenceUntil']
        invalid = [None, [], {}, dict(ids=['role']), dict(ids=['role'], online=1),
                   dict(ids=['role'], online='true'), dict(ids='role', online=True),
                   dict(ids=[], online=True), dict(ids=['role'] * 101, online=True),
                   dict(ids=['role', 'role'], online=True), dict(ids=[''], online=True),
                   dict(ids=['x' * 101], online=True), dict(ids=['role', 2], online=False),
                   dict(ids=[{}], online=True)]
        for payload in invalid:
            with self.subTest(payload=payload):
                with self.assertRaises(ValueError):
                    server.phone_presence(payload)
                self.assertEqual(self.status()['presenceUntil'], before)
        ids = ['r' + str(i) for i in range(100)]
        self.assertEqual(self.presence(ids=ids)['ids'], ids)


# HTTP coverage shares helpers but deliberately uses a separate TestCase base.
class PresenceHttpTests(unittest.TestCase):
    setUp = PresenceTests.setUp
    status = PresenceTests.status

    def start_http(self):
        httpd = server.ThreadingHTTPServer(('127.0.0.1', 0), server.Handler)
        thread = threading.Thread(target=httpd.serve_forever, kwargs={'poll_interval': 0.01}, daemon=True)
        thread.start()
        def close():
            httpd.shutdown()
            httpd.server_close()
            thread.join(timeout=2)
        self.addCleanup(close)
        self.port = httpd.server_address[1]

    def request(self, path, payload, token='test-presence-token'):
        conn = http.client.HTTPConnection('127.0.0.1', self.port, timeout=5)
        try:
            headers = {'Content-Type': 'application/json'}
            if token is not None:
                headers['Authorization'] = 'Bearer ' + token
            conn.request('POST', path, json.dumps(payload), headers)
            response = conn.getresponse()
            return response.status, json.loads(response.read())
        finally:
            conn.close()

    def test_authentication_rejects_missing_or_wrong_token_before_mutation(self):
        self.start_http()
        for token in (None, 'wrong'):
            code, _ = self.request('/cloud/presence', dict(ids=['role'], online=True), token)
            self.assertEqual(code, 401)
        self.assertFalse(self.status()['presenceOnline'])

    def test_http_protocol_status_and_inbox_state(self):
        self.start_http()
        code, result = self.request('/cloud/status', {})
        self.assertEqual(code, 200)
        self.assertEqual(result['presenceVersion'], 1)
        code, result = self.request('/cloud/presence', dict(ids=['role'], online=True))
        self.assertEqual(code, 200)
        self.assertEqual(result, dict(presenceVersion=1, ids=['role'], online=True,
                                     until=self.clock.return_value + 90, leaseSeconds=90))
        code, inbox = self.request('/cloud/inbox', dict(id='role'))
        self.assertEqual(code, 200)
        self.assertEqual(inbox['state']['presenceVersion'], 1)
        self.assertEqual(inbox['state']['presenceUntil'], result['until'])
        code, synced = self.request('/cloud/sync', copy.deepcopy(self.role))
        self.assertEqual(code, 200)
        self.assertTrue(synced['state']['presenceOnline'])
        code, released = self.request('/cloud/presence', dict(ids=['role'], online=False))
        self.assertEqual(code, 200)
        self.assertEqual(released['until'], 0)
        self.assertFalse(self.status()['presenceOnline'])

    def test_invalid_http_request_returns_400_without_partial_write(self):
        self.start_http()
        for payload in (None, dict(ids=['role'], online=1), dict(ids=['role', {}], online=True)):
            code, _ = self.request('/cloud/presence', payload)
            self.assertEqual(code, 400)
        self.assertFalse(self.status()['presenceOnline'])


if __name__ == '__main__':
    unittest.main()
