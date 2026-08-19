## Why

当前 Loop Aide 已具备 loop 规划、七阶段产物、任务图和 agent 调度能力，但 main/sub agent 的会话协议、恢复语义和结果验收还不够稳定。MVP 先建立本地、可恢复、可验证的 Agent Runtime，再用一个软件交付验证任务和一个 SEO 只读验证任务证明 Loop 编排成立。

## What Changes

- 强化 main/sub agent runtime contract：结构化规划结果、任务结果、验证结果，以及 spawn、stream、stop、resume、retry 的生命周期语义。
- 新增通用业务 loop 的需求输入与澄清约束：需求不明确时进入澄清/阻塞状态，不得直接执行。
- 新增最小 software delivery validation loop：代码修改、项目测试、构建和 smoke test；暂不接生产部署。
- 新增最小 SEO discovery validation loop：候选发现、页面证据、相关性评分、去重和报告验证；暂不自动提交外链。
- 为两个 loop 定义可判定的 Verify、Persist、Exit 契约，并纳入现有 f1-f7 阶段和 Apply 门禁。
- 保持主 agent 只负责维护 loop 产物和调度意图；子 agent 执行具体任务；daemon 独占运行态、worker 和会话状态。
- **非目标**：MVP 不让 daemon 充当 agent，不实现多机调度、不实现任意网站的批量外链群发、不自动提交未授权渠道、不接 Cloudflare 生产部署/回滚、不提供 SEO 排名保证、不新增云端控制平面，也不替换现有 Loop Aide 的七阶段 Markdown 模型。

## Capabilities

### New Capabilities

- `agent-runtime-foundation`: main/sub agent 的结构化协议、session 生命周期、事件幂等、恢复和结果验收。
- `seo-discovery-validation`: 外链候选发现、证据采集、质量评分、去重和报告验证。
- `software-delivery-validation`: 从澄清后的软件需求到代码修改、测试、构建和 smoke test 的交付验证。
- `requirement-clarification`: 在生成可执行任务图前检测歧义、生成验收条件，并在高风险信息缺失时阻塞执行。

### Modified Capabilities

- 无

## Impact

- OpenSpec 契约：新增三个 capability spec、设计文档和任务图，复用现有 `loopspec/loops/<loop-id>/` 产物布局。
- Loop orchestration：需要让 loop 模板、需求澄清结果和运行态验证证据进入现有 f1-f7 门禁，但不改变 daemon 对 `state.json`、`trigger.json`、worker/session 状态的所有权。
- Agent prompts：新增面向澄清、SEO 机会处理和软件交付的结构化 prompt contract。
- Adapters：MVP 只需要本地命令执行和网页读取/证据采集；Cloudflare Worker 部署、健康检查、回滚以及授权外链提交留到后续 change。
- Tests：新增 spec 状态、幂等、失败恢复、验证证据和两个端到端样例的测试覆盖。
