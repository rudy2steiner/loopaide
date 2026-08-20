#!/usr/bin/env python3
import sys
import json
import time
import argparse

def send(o):
    line = json.dumps(o, ensure_ascii=False)
    print(line, flush=True)

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("-p", action="store_true")
    parser.add_argument("--input-format", default="")
    parser.add_argument("--output-format", default="")
    parser.add_argument("--include-partial-messages", action="store_true")
    parser.add_argument("--permission-mode", default="")
    parser.add_argument("--append-system-prompt", default="")
    parser.add_argument("-w", "--cwd", default="")
    parser.add_argument("-m", "--model", default="")
    parser.add_argument("-r", "--resume", default="")
    args, _ = parser.parse_known_args()

    initialized = False
    session_id = args.resume if args.resume else "fake-session-001"
    turn = 0

    while True:
        try:
            line = sys.stdin.readline()
        except KeyboardInterrupt:
            break
        if not line:
            break
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError:
            continue

        msg_type = msg.get("type")
        if msg_type == "control_request":
            req_id = msg.get("request_id", "init-1")
            send({"type": "control_response", "request_id": req_id, "response": {"type": "initialize", "success": True}})
            initialized = True
            continue

        if msg_type != "user":
            continue

        turn += 1
        prompt = ""
        content = msg.get("message", {}).get("content", [])
        for block in content:
            if block.get("type") == "text":
                prompt += block.get("text", "")

        send({"type": "system", "subtype": "init", "session_id": session_id})
        time.sleep(0.2)

        # Emit thinking deltas
        thoughts = [
            "让我思考一下",
            "用户问的是：" + prompt[:20],
            "我需要给出一个简洁的回答",
        ]
        for piece in thoughts:
            send({
                "type": "stream_event",
                "event": {
                    "type": "content_block_delta",
                    "index": 0,
                    "delta": {"type": "thinking_delta", "thinking": piece}
                }
            })
            time.sleep(0.1)

        # Close thinking block
        send({"type": "stream_event", "event": {"type": "message_stop"}})
        time.sleep(0.1)

        # Emit text answer
        answer = f"这是第 {turn} 轮的回答。你问的是：{prompt}"
        send({
            "type": "stream_event",
            "event": {
                "type": "content_block_delta",
                "index": 1,
                "delta": {"type": "text_delta", "text": answer}
            }
        })
        time.sleep(0.1)
        send({"type": "result", "subtype": "success", "is_error": False, "result": answer})

if __name__ == "__main__":
    main()
