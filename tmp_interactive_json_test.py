import pty, os, sys, select, time, signal

argv = ["/Users/xuandu/.local/bin/qodercli", "-i", "hi", "--output-format", "json", "--permission-mode", "bypass_permissions", "--no-session-persistence", "-m", "__invalid_model_test__"]
master_fd, slave_fd = pty.openpty()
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

try:
    end = time.time() + 3
    out = b""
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
            sys.stdout.buffer.write(chunk)
            sys.stdout.flush()
    print("\n--- killing ---")
    os.kill(pid, signal.SIGTERM)
    try:
        os.waitpid(pid, 0)
    except ChildProcessError:
        pass
    print("--- captured bytes:", len(out), "---")
    print(out.decode("utf-8", "replace")[:2000])
finally:
    os.close(master_fd)
