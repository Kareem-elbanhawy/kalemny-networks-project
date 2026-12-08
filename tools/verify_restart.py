"""Check crash/restart persistence using the packaged app and a disposable database.
Usage: python tools/verify_restart.py --java PATH_TO_JAVA
Uses only Python's standard library. Never touches data/link.
"""
import argparse
import json
from pathlib import Path
import socket
import subprocess
import tempfile
import time
import urllib.request


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--java', default='java')
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent
    (root / 'tmp').mkdir(exist_ok=True)
    with socket.socket() as reservation:
        reservation.bind(('127.0.0.1', 0))
        port = reservation.getsockname()[1]
    base = f'http://127.0.0.1:{port}'

    def call(path, data, cookie=''):
        request = urllib.request.Request(base + '/api' + path,
            data=None if data is None else json.dumps(data).encode(),
            headers={'Content-Type': 'application/json', 'Cookie': cookie})
        with urllib.request.urlopen(request, timeout=8) as response:
            return json.load(response), response.headers.get('Set-Cookie', '').split(';')[0]

    with tempfile.TemporaryDirectory(prefix='restart-', dir=root / 'tmp') as directory:
        database = Path(directory) / 'database'
        log_path = root / 'tmp' / 'restart-verification.log'
        with log_path.open('w') as log:
            def start():
                process = subprocess.Popen([args.java, '-jar', str(root / 'target/kalemny-chat-1.0.0.jar'),
                    f'--server.port={port}', f'--spring.datasource.url=jdbc:h2:file:{database.as_posix()}'],
                    cwd=root, stdout=log, stderr=subprocess.STDOUT,
                    creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
                try:
                    for _ in range(100):
                        if process.poll() is not None:
                            raise RuntimeError(f'Server failed; see {log_path}')
                        try:
                            with urllib.request.urlopen(base, timeout=1):
                                return process
                        except Exception:
                            time.sleep(.2)
                    raise TimeoutError('Server startup timed out')
                except Exception:
                    process.terminate(); process.wait(timeout=10); raise

            process = start()
            try:
                alice, cookie_a = call('/register', {'username': 'restart_alice', 'displayName': 'Alice', 'password': 'restart-test-123'})
                bob, _ = call('/register', {'username': 'restart_bob', 'displayName': 'Bob', 'password': 'restart-test-123'})
                chat, _ = call('/conversations', {'memberIds': [bob['id']], 'group': False}, cookie_a)
                payload = {'conversationId': chat['id'], 'clientMessageId': 'durable-message-001', 'body': 'Survives a process restart'}
                saved, _ = call('/messages', payload, cookie_a)
            finally:
                process.terminate(); process.wait(timeout=10)
            process = start()
            try:
                _, cookie_b = call('/login', {'username': 'restart_bob', 'password': 'restart-test-123'})
                events, _ = call('/events?waitSeconds=0', None, cookie_b)
                received = [e['data']['message'] for e in events['events'] if e['data']['type'] == 'MESSAGE']
                assert len(received) == 1 and received[0]['id'] == saved['id']
                _, cookie_a = call('/login', {'username': 'restart_alice', 'password': 'restart-test-123'})
                retried, _ = call('/messages', payload, cookie_a)
                assert retried['id'] == saved['id']
                print('PASS: accounts, conversation, message and events survive process restart; retry retains original message ID.')
            finally:
                process.terminate(); process.wait(timeout=10)


if __name__ == '__main__':
    main()
