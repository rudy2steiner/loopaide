# Loop Aide

本机主 agent + subagent 监督器。CLI 命令是 `loopaide`。长期跑的是 Spring Boot **daemon**（只绑 `127.0.0.1`），CLI 和 Web 都连它。

## 依赖

- JDK 21
- 本机至少装一种 agent CLI：Cursor（`agent` 或 `cursor-agent`）和/或 Codex（`codex`）
- 要编前端时需要 Node.js（构建 `web/dist`）

## 启动服务

在仓库根目录：

```bash
# 1. （可选，但 Web 控制台需要）构建前端
npm --prefix web ci
npm --prefix web run build

# 2. 打包
./mvnw -q -DskipTests package

# 3. 拉起 daemon（未运行时任意 loopaide 命令都会自动启动）
./bin/loopaide
```

浏览器打开 [http://127.0.0.1:8787/](http://127.0.0.1:8787/)。

也可以显式前台跑 daemon：

```bash
java -jar target/loopaide-0.1.0-SNAPSHOT.jar --daemon
```

或从源码跑（不经过 fat jar，仍会读仓库里的 `web/dist`）：

```bash
./mvnw -q -DskipTests spring-boot:run -Dspring-boot.run.arguments=--daemon
```

关掉终端 **不会** 停 daemon。要停：

```bash
./bin/loopaide stop
```

改过提示词或 Java 代码后，先 `stop`，再重新 package / 启动。

## 开发时热更新前端

daemon 已在 8787 之后，另开一个终端：

```bash
npm --prefix web run dev
```

Vite 会把 `/api` 和 `/ws` 代理到 daemon。

## 环境变量

| 变量 | 默认 | 作用 |
| --- | --- | --- |
| `PORT` | `8787` | daemon HTTP 端口（仍只绑 127.0.0.1） |
| `LOOP_HOME` | `~/.loopaide` | 状态目录（pid、日志、loop 索引） |

日志：`$LOOP_HOME/daemon.log`  
pid：`$LOOP_HOME/loopaide.pid`

启动超时或连不上时，先看 `daemon.log`。

## 常用 CLI

```bash
./bin/loopaide                  # 列出 loop；daemon 未起则先启动
./bin/loopaide agents           # 看本机发现的 Cursor / Codex
./bin/loopaide status           # 当前 loop 状态
./bin/loopaide apply            # Loop Apply（spec 过闸后才 kick）
./bin/loopaide stop             # 停止 daemon
./bin/loopaide --help
```

新建 loop 建议走 Web 控制台（需要 Loop name、工作区、goal、主 agent）。`loopaide plan "<目标>"` 只续跑当前 loop，不会带 name/workspace 新建。
