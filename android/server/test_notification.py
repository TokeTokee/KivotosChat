"""Send a routing test notification without calling DeepSeek or changing schedules."""
import json
import urllib.request
import urllib.parse
import server

def main():
    with open('/etc/kivotos/config.json', encoding='utf-8') as f:
        config = json.load(f)
    with server.db() as c:
        roles = c.execute('SELECT id,body FROM roles ORDER BY id').fetchall()
    if not roles:
        raise SystemExit('No synced roles. Sync a role from the app first.')
    for i, role in enumerate(roles, 1):
        print(i, json.loads(role['body'])['name'])
    index = int(input('Choose role number: ')) - 1
    if not 0 <= index < len(roles):
        raise SystemExit('Invalid role number')
    link = 'kivotoschat://chat/' + urllib.parse.quote(roles[index]['id'], safe='')
    server.post('http://127.0.0.1:8080/kivotos-chat', '点击测试通知，打开对应角色聊天。'.encode(),
                {'Authorization': 'Bearer ' + config['NTFY_TOKEN'], 'Title': 'KivotosChat', 'Click': link})
    print('Test notification sent. No AI call or chat message was created.')


if __name__ == '__main__':
    main()
