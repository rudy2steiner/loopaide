#!/usr/bin/env python3
import subprocess, sys, os, select, time

CWD = "/Users/xuandu/mywsp/loop"
MODEL = os.environ.get("MODEL", "claude-3-5-sonnet-20241022")

cmd = [
    "qodercli", "-p",
    "--output-format", "stream-json",
    "--input-format", "stream-json",
    "--permission-mode", "bypass_permissions",
    "-w", CWD,
    "-m", MODEL,
]

proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, bufsize=1)
proc.stdin.write('{"type":"user","text":"what is 2+3? answer with a single number."}\n')
proc.stdin.flush()
proc.stdin.close()

start = time.time()
while True:
    r, _, _ = select.select([proc.stdout], [], [], 30)
    if not r:
        print("TIMEOUT")
        break
    line = proc.stdout.readline()
    if not line:
        break
    print("OUT:", line.rstrip())
    sys.stdout.flush()

proc.wait(timeout=5)
print("EXIT", proc.returncode, "time", round(time.time()-start,1))
err = proc.stderr.read()
if err:
    print("ERR:", err[:2000])
