# Domain Patrol

读取同目录 `domains.txt`（每行一个域名），用 [python-whois](https://pypi.org/project/python-whois/) 查询到期日与注册商，写出到期预警报告。

## 安装

```bash
cd tools/domain-patrol
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

## 准备域名列表

在本目录创建 `domains.txt`，每行一个域名。空行和 `#` 开头的注释会被忽略。

```text
# one domain per line
example.com
soon-to-expire.example
```

文件不存在、去掉空行/注释后没有域名、或某一行不是合法域名时，进程以退出码 `1` 结束。

## 运行

```bash
python patrol.py
```

成功完成时退出码为 `0`，并在同目录生成：

| 文件 | 内容 |
| --- | --- |
| `result.json` | 记录数组，字段：`domain`、`expiry_date`、`registrar`、`days_left`、`status` |
| `result.csv` | 同上，带表头 |
| `summary.md` | ALERT 列表、UNKNOWN 列表、总计数 |

`status` 规则：

- 无法解析 `expiry_date`（含 WHOIS 失败）→ `UNKNOWN`，`days_left` 为空
- `days_left <= 30` → `ALERT`
- 其余 → `OK`

## 查询间隔

默认每个域名查询间隔 `1.5` 秒，避免 WHOIS 限速。可用环境变量覆盖：

```bash
WHOIS_SLEEP_SECONDS=3 python patrol.py
```

## 测试

```bash
pytest
```
