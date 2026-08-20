#!/usr/bin/env python3
import subprocess
import sys
import time
import select
import os

CWD = "/Users/xuandu/mywsp/loop"
MODEL = os.environ.get("MODEL", "claude-3-5-sonnet-20241022")

cmd = [
    "qodercli",
    "--output-format", "stream-json",
    "--input-format", "stream-json",
    "--permission-mode", "bypass_permissions",
    "-w", CWD,
    "-m", MODEL,
]

proc = subprocess.Popen(
    cmd,
    stdin=subprocess.PIPE,
    stdout=subprocess.PIPE,
    stderr=subprocess.PIPE,
    text=True,
    bufsize=1,
)

def drain(timeout=0.2):
    out = []
    while True:
        r, _, _ = select.select([proc.stdout], [], [], timeout)
        if not r:
            break
        line = proc.stdout.readline()
        if not line:
            break
        out.append(line.rstrip())
        print("OUT:", line.rstrip())
        sys.stdout.flush()
    return out

def send(msg):
    print("SEND:", msg)
    sys.stdout.flush()
    proc.stdin.write(msg + "\n")
    proc.stdin.flush()

print("START", proc.pid)
try:
    send('{"type":"user","text":"hi, what is 2+3?"}')
    time.sleep(1)
    drain(8.0)
    time.sleep(1)
    send('{"type":"user","text":"now multiply that by 4"}')
    time.sleep(1)
    drain(8.0)
finally:
    proc.stdin.close()
    try:
        proc.wait(timeout=5)
    except subprocess.TimeoutExpired:
        proc.terminate()
        proc.wait(timeout=5)
print("EXIT", proc.returncode)
err = proc.stderr.read()
if err:
    print("ERR:", err[:2000])
