# Chat 验收用 coding 题（现成测试集抽样）

不要自造算法题。本目录只抽了公开基准里最短的几道，给一级「聊天」做真实干活验收。

| id | 来源 | 用途 |
|---|---|---|
| `HumanEval/2` `truncate_number` | [openai/human-eval](https://github.com/openai/human-eval) MIT | 最快冒烟（一行实现） |
| `HumanEval/0` `has_close_elements` | 同上 | 稍长一点的实现 |
| `Java/2` `truncateNumber` | [THUDM/CodeGeeX HumanEval-X](https://github.com/THUDM/CodeGeeX) Apache-2.0 | Java 工作区冒烟 |
| `Java/0` `hasCloseElements` | 同上 | Java 工作区正经题 |

`tasks.json` 里：

- `chat`：发给 Web Chat 的用户句（不要把 `canonical_solution` 发给 agent）
- `test`：隐藏断言，agent 交卷后本地跑

发题时 cwd 用当前仓库或临时目录均可；Agent 应把实现写进工作区文件，而不是只在气泡里贴代码。
