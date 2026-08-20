#!/usr/bin/env python3
import subprocess, sys, threading, queue, time, os, json

CWD = "/Users/xuandu/mywsp/loop"
MODEL = os.environ.get("MODEL", "claude-3-5-sonnet-20241022")
INCLUDE_PARTIAL = os.environ.get("INCLUDE_PARTIAL", "1") == "1"

cmd = [
    "qodercli",
    "--output-format", "stream-json",
    "--input-format", "stream-json",
    "--permission-mode", "bypass_permissions",
    "-w", CWD,
    "-m", MODEL,
]
if INCLUDE_PARTIAL:
    cmd.append("--include-partial-messages")

print("CMD:", " ".join(cmd))
proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, bufsize=1)

out_q = queue.Queue()
err_q = queue.Queue()

def reader(stream, q):
    try:
        for line in iter(stream.readline, ""):
            q.put(line.rstrip())
    finally:
        q.put(None)

t1 = threading.Thread(target=reader, args=(proc.stdout, out_q))
t2 = threading.Thread(target=reader, args=(proc.stderr, err_q))
t1.start(); t2.start()

def drain(q, label, timeout=0.5):
    items = []
    while True:
        try:
            item = q.get(timeout=timeout)
            if item is None:
                break
            items.append(item)
            print(f"{label}: {item}")
            sys.stdout.flush()
        except queue.Empty:
            break
    return items

def send(text):
    msg = json.dumps({"type": "user", "text": text}, ensure_ascii=False)
    print("SEND:", msg)
    sys.stdout.flush()
    proc.stdin.write(msg + "\n")
    proc.stdin.flush()

try:
    # Wait for startup (hooks/init) before sending first turn
    time.sleep(6)
    drain(out_q, "OUT", 1.0)
    send("what is 2+3? answer with one number.")
    # Read first turn response (allow up to ~25s idle after last line)
    drain(out_q, "OUT", 25.0)
    time.sleep(1)
    send("now multiply that by 4.")
    drain(out_q, "OUT", 25.0)
finally:
    proc.stdin.close()
    # Drain anything remaining until process exits
    while t1.is_alive() or t2.is_alive():
        drain(out_q, "OUT", 1.0)
        drain(err_q, "ERR", 1.0)
        time.sleep(0.2)
    proc.wait(timeout=10)
print("EXIT", proc.returncode)
