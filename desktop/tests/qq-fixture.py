"""Isolated QQ management RPC fixture. The server test suite supplies its database and fake transports."""
import base64
import json
import sys
from unittest.mock import patch

sys.path.insert(0, sys.argv[1])
import test_proactive as fixtures

t = fixtures.QqReminderTests()
t.setUp()
s = fixtures.server
try:
    t.enable()
    pixel = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/r8sAAAAASUVORK5CYII=")
    for label in ("A", "B"):
        data = base64.b64encode(pixel + label.encode()).decode()
        s.qq_rpc(dict(action="sticker-save", routeId="route", revision=2, label=label,
                      mood="happy", enabled=False, data=data))
    proposal = dict(caption="挥手问候", tags=["见面"], visible_text="你好", mood="happy")
    with patch.object(s, "qq_analyze_sticker", return_value=proposal):
        for line in sys.stdin:
            try:
                body = json.loads(line)
                if body["action"] == "fixture-expire":
                    t.f.clock.return_value += 86400
                    result = {}
                elif body["action"] == "fixture-analyze":
                    s.qq_sticker_review_tick()
                    s.qq_sticker_review_tick()
                    result = {}
                else:
                    result = s.qq_rpc(body)
                print(json.dumps(result), flush=True)
            except Exception as exc:
                print(json.dumps({"fixtureError": repr(exc)}), flush=True)
finally:
    t.tearDown()
