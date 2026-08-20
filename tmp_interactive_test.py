import pty, os, sys, select, time, termios, tty, json

argv = ["qodercli", "-i", "hi", "--output-format", "stream-json", "--permission-mode", "bypass_permissions", "-w", "/tmp"]
master_fd, slave_fd = pty.openpty()
# set raw so chars pass through
# tty.setraw(master_fd)
pid = os.fork()
if pid == 0:
    os.close(master_fd)
    os.setsid()
    os.dup2(slave_fd, 0)
    os.dup2(slave_fd, 1)
    os.dup2(slave_fd, 2)
    os.close(slave_fd)
    os.execvp(argv[0], argv)
    sys.exit(1)
os.close(slave_fd)

def read_until(timeout_sec=20):
    out = b""
    end = time.time() + timeout_sec
    while time.time() < end:
        r, _, _ = select.select([master_fd], [], [], 0.5)
        if r:
            try:
                chunk = os.read(master_fd, 4096)
            except OSError:
                break
            if not chunk:
                break
            out += chunk
            # print raw
            sys.stdout.buffer.write(chunk)
            sys.stdout.flush()
    return out

print("--- initial output ---")
read_until(15)
time.sleep(1)
print("\n--- sending second prompt ---")
os.write(master_fd, b"what is 2+2\n")
read_until(15)
print("\n--- done ---")
os.close(master_fd)
try:
    os.waitpid(pid, 0)
except ChildProcessError:
    pass
