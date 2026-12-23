<div align="center">

<img src="src/main/resources/assets/soul_return/icon.png" width="96" alt="魂归来兮">

# 投影：魂归来兮 · Litematica: Soul Return

**我热爱建造，但我不一定热爱重复十万次的右键。**

</div>

## 01 / 执行状态机

~~~mermaid
stateDiagram-v2
    IDLE --> VALIDATING
    VALIDATING --> WARMUP : 生存预热
    VALIDATING --> PRINTING : 跳过预热
    WARMUP --> PRINTING
    PRINTING --> LAYER_VERIFY : 主体与告示牌完成
    LAYER_VERIFY --> RETRY : 存在可补目标
    LAYER_VERIFY --> PRINTING : 下一层
    RETRY --> PRINTING : 下一层
    LAYER_VERIFY --> FINAL_VERIFY : 末层无补漏
    RETRY --> FINAL_VERIFY : 末层补漏结束
    FINAL_VERIFY --> RETURN
    RETURN --> IDLE
~~~

[SoulReturnController](src/main/java/com/soulreturn/print/SoulReturnController.java) 以客户端 tick 推进。外层 `Phase` 控制任务生命周期，内层 `Stage` 控制工作点规划、移动、放置和等待世界更新。图示为正常路径。执行中取消会中止新放置，已发送的交互不回滚。

## 02 / 目标集与工作点

~~~mermaid
flowchart LR
    A[启用的子区域] --> B[坐标与状态变换]
    B --> C{世界差分}
    C -->|正确| D[计入完成]
    C -->|占用或不支持| E[记录差异]
    C -->|可放置| F[按 Y 升序分层]
    F --> G[工作点覆盖集]
    G --> H[批量放置]
    H --> I[普通告示牌]
    I --> J[层内复核]
    J --> K[逐格单次补漏]
~~~

- [目标分类](src/main/java/com/soulreturn/print/TargetClassifier.java) 排除空气和结构空位，区分可放置差异、占用冲突与不可处理状态。默认保留已有方块。
- 工作点候选位于目标层上方 2 或 3 格。按交互距离构造覆盖集，优先覆盖更多未完成目标。片内依次考虑支撑、同材连续性和蛇形原序。
- [SignPass](src/main/java/com/soulreturn/print/SignPass.java) 延迟处理依赖支撑面的立式、墙面告示牌。牌体与文本分别验证，不写入文字。
- 层内补漏仅对仍满足放置条件的目标独立寻路一次。最终统计以世界回读为准。

## 03 / 路径搜索

~~~mermaid
flowchart LR
    A[候选工作点] --> B{轴向直连}
    B -->|可达| C[移动]
    B -->|阻塞| D[双向 A∗]
    D -->|预算耗尽| E[保存两侧搜索状态]
    E -->|下一 tick| D
    D -->|相遇| F[拼接路径]
    F --> C
    D -->|搜索失败| G[切换候选点]
~~~

[PathFinder](src/main/java/com/soulreturn/path/PathFinder.java) 优先扩展较小的搜索前沿，首次相遇即返回可行路径，不保证全局最短。返程独立执行三维 A*。

| 搜索阶段 | 每 tick 扩展预算 | 单次节点上限 |
| --- | ---: | ---: |
| 批量放置 | 1,500 | 20,000 |
| 逐格补漏 | 300 | 12,000 |

## 04 / 生存供料

~~~mermaid
flowchart TD
    A[当前目标] --> B{热栏命中}
    B -->|是| C[选槽]
    B -->|否| D{主背包命中}
    D -->|是| E[与工作手换位]
    D -->|否| F{有接收空间}
    F -->|否| G[合并或暂存旧料]
    G -->|腾位成功| H[访问外部来源]
    G -->|无安全候选| I[空间等待与保护]
    F -->|是| H
    H -->|确认到账| B
    H -->|缺料或未确认| J[记录并限制后续请求]
    C --> K[核对选槽与实物]
    E --> K
    K -->|一致| L[发送放置交互]
~~~

[MaterialRuntime](src/main/java/com/soulreturn/material/MaterialRuntime.java) 允许移动与供料重叠。打印请求可独立访问精妙背包和高级无线终端。预取未命中时直接走前台取料路径。[SurvivalHand](src/main/java/com/soulreturn/material/SurvivalHand.java) 独立跟踪选槽同步，供料完成不直接解除放置等待。

## 05 / 预取、回收与菜单复用

~~~mermaid
flowchart LR
    A[工作点与后续层需求] --> B[扣除本地库存]
    B --> C{公共格预算}
    C -->|充足| D[候选请求排序]
    C -->|不足| E[评估回收候选]
    E -->|可回收| F[归还旧料]
    D --> G[选择来源与复用菜单]
    G --> H[提交单笔操作]
    F --> I[更新库存快照]
    H --> I
    I --> B
~~~

| 模块 | 约束 |
| --- | --- |
| [SlotBudget](src/main/java/com/soulreturn/material/SlotBudget.java) | 公共格预算 = 热栏空格 + max(0, 主背包空格 − 预留数)。主背包目标预留两格，工作手随选槽变化。 |
| [DemandWindow](src/main/java/com/soulreturn/material/DemandWindow.java) | 按物品维护当前层、后续层与剩余总量。工作点顺序提供下次使用距离。 |
| [StorageQueue](src/main/java/com/soulreturn/material/StorageQueue.java) | 保留前 8 笔候选，按优先级、距离升序、评分降序排列。首要请求禁止让位，其余请求可连续让位至多 3 次以复用菜单。 |
| [CachePolicy](src/main/java/com/soulreturn/material/CachePolicy.java) | 优先回收剩余需求为零的缓存。公共格耗尽时仅允许高分需求置换低分缓存。工具与受保护物品排除在外。 |

## 06 / 终端收货与结算

[TerminalPull](src/main/java/com/soulreturn/material/TerminalPull.java) 将一次 `SHIFT_PULL` 绑定到原菜单。请求前记录玩家 36 格同类总量、空槽集合与终端库存。旧菜单更新不得跨会话复用。

~~~mermaid
sequenceDiagram
    participant R as MaterialRuntime
    participant T as TssSource
    participant M as 当前菜单
    R->>T: 提交取料
    T->>M: SHIFT_PULL × 1
    loop 等待一致证据或超时
        M-->>T: 库存更新与槽位回报
        T->>T: 比对终端扣减和玩家净增
    end
    alt 收货证据充分
        T-->>R: 核准实收量
    else 零到账或计数冲突
        T-->>R: 有限复核
        R->>R: 未确认则暂停该物品外取
    end
~~~

原菜单等待上限为 60 个来源 tick。若终端扣减小于玩家净增，额外检查原空槽、服务端槽位回报、当前实物与单组上限。正常结束时按来源核算可归还的整堆余料，包含工作手。取消不强制清仓。

[MaterialBalance](src/main/java/com/soulreturn/material/MaterialBalance.java) 独立记录两个量。取入与退回均以玩家背包为参照。

```text
玩家净耗 = 期初持有 + 确认取入 − 确认退回 − 期末持有
来源差额 = 期初库存 − 期末库存 − 确认取入 + 确认退回
```

联机快照存在采样时差和外部写入。来源差额仅作诊断，无法据此证明服务端物资守恒。
