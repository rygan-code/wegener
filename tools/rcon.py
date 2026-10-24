# W1 验证用最小 RCON 客户端（Source RCON 协议；用法: python rcon.py "command"）
# 输出服务器响应后退出；认证失败/超时返回非零。
import socket, struct, sys

HOST, PORT, PASSWORD = '127.0.0.1', 25575, 'w0'

def pkt(rid, ptype, body):
    data = struct.pack('<ii', rid, ptype) + body.encode('utf8') + b'\x00\x00'
    return struct.pack('<i', len(data)) + data

def read_pkt(s):
    raw = s.recv(4)
    if len(raw) < 4:
        raise EOFError('rcon closed')
    ln = struct.unpack('<i', raw)[0]
    buf = b''
    while len(buf) < ln:
        chunk = s.recv(ln - len(buf))
        if not chunk:
            raise EOFError('rcon truncated')
        buf += chunk
    rid, ptype = struct.unpack('<ii', buf[:8])
    return rid, ptype, buf[8:-2].decode('utf8', 'replace')

def main():
    cmd = sys.argv[1]
    s = socket.create_connection((HOST, PORT), timeout=15)
    s.settimeout(15)
    try:
        s.sendall(pkt(1, 3, PASSWORD))
        rid, _, _ = read_pkt(s)
        if rid == -1:
            print('AUTH_FAILED'); return 2
        s.sendall(pkt(2, 2, cmd))
        rid, _, body = read_pkt(s)
        print(body if body else '(empty response)')
        return 0
    finally:
        s.close()

if __name__ == '__main__':
    sys.exit(main())
