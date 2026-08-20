#!/usr/bin/env python3
"""带指数退避的重试装饰器 + 使用示例。

用法:
    python3 retry_demo.py
"""

import functools
import random
import time


def retry(max_attempts: int = 3, base_delay: float = 0.5, backoff: float = 2.0):
    """失败自动重试，指数退避。重试之间等待 base_delay * backoff^n 秒。"""

    def decorator(func):
        @functools.wraps(func)
        def wrapper(*args, **kwargs):
            last_error = None
            for attempt in range(1, max_attempts + 1):
                try:
                    return func(*args, **kwargs)
                except Exception as e:
                    last_error = e
                    if attempt == max_attempts:
                        break
                    delay = base_delay * (backoff ** (attempt - 1))
                    print(f"  第 {attempt} 次失败: {e}，{delay:.1f}s 后重试...")
                    time.sleep(delay)
            raise last_error

        return wrapper

    return decorator


@retry(max_attempts=3)
def flaky_call() -> str:
    """固定失败两次后成功的模拟接口。"""
    if not hasattr(flaky_call, "calls"):
        flaky_call.calls = 0
    flaky_call.calls += 1
    if flaky_call.calls <= 2:
        raise ConnectionError("模拟网络抖动")
    return "成功拿到数据"


if __name__ == "__main__":
    result = flaky_call()
    print(f"结果: {result}")
