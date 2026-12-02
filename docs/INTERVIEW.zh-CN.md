# CloudScaleTrade 面试讲解

## 30 秒介绍

CloudScaleTrade 是一个事件驱动的模拟交易平台。用户从 React 页面提交订单，Spring Boot 先把订单和 outbox 写入同一个 PostgreSQL 事务，再通过 Kafka 把订单交给校验、模拟执行和持仓结算三个消费组。项目重点是重复消息、并发请求和部分故障发生时，如何避免重复扣款、超支和持仓不一致。

## 简历两条描述对应的代码

第一条：基于 Spring Boot 和 Kafka 的订单流水线，按账户分区，独立消费组处理校验、执行和持仓更新。

- `src/main/java/com/cloudscaletrade/KafkaConfiguration.java`：topic 和错误处理配置。
- `OrderConsumers.java`：三个阶段的独立 consumer group，每阶段 3 个消费者。
- `EventStore.java`：统一事件封装，包含 eventId、accountId、orderId、type、version。
- `OutboxRelay.java`：Kafka key 使用 accountId。
- `TradingPipeline.java`：校验、预留、模拟成交和组合结算逻辑。

第二条：幂等消费、事务 outbox、重试与死信、PostgreSQL 事务和 Redis 缓存。

- `OrderService.java`：账户范围内的请求幂等与订单/outbox 原子提交。
- `TradingPipeline.java`：事务 inbox 去重、状态机保护、账户锁、资金和股数预留。
- `OutboxRelay.java`：等待 Kafka 确认后标记发布；失败回滚后重试。
- `KafkaConfiguration.java` / `DltConfiguration.java`：消费重试和死信处理。
- `OrderLifecycle.java` / `RecoveryWatchdog.java`：显式重放、补偿与超时隔离。
- `TradingController.java`：报价 Redis TTL 缓存及数据库回退。
- `src/test/java/com/cloudscaletrade/TradingScenarios.java`：真实依赖上的并发、重复投递和恢复测试。

## 你需要能讲清楚的取舍

**为什么需要 outbox？**

如果分别写 PostgreSQL 和 Kafka，两次操作之间宕机会留下“有订单没消息”或“有消息没订单”。把业务状态和待发布事件放在同一个数据库事务里，再由 relay 发送，可以避免这个双写窗口。relay 发送成功后、更新发布状态前仍可能宕机，所以消费者必须接受重复消息。

**是不是 exactly once？**

消息投递是 at least once。通过事务 inbox、状态机和数据库唯一约束，使订单处理在已覆盖的重复投递场景中只产生一次业务效果。不要把这个说成 Kafka 提供端到端 exactly-once，也不要承诺所有外部系统都能自动得到同样保证。

**为什么按 accountId 分区还需要行锁？**

Kafka 的分区顺序只约束该分区的消费。HTTP 请求、不同 topic 的阶段、撤单和恢复仍可能同时碰到账户。所有资金和持仓决策在数据库里统一按 account → order 加锁，并预留资金/股数，才能覆盖这些并发路径。

**为什么 Redis 不能决定能不能下单？**

缓存可以过期或不可用。Redis 只缓存展示报价；资金、可用持仓和执行阶段捕获的价格以 PostgreSQL 为准。Redis 停机时，报价接口回退数据库。缓存性能与结算正确性之间有明确边界。

**为什么有成交记录后不能直接退款补偿？**

已执行的交易尚未结算，简单释放预留可能让用户再次花掉已经用于成交的资金。此时必须恢复组合结算。只有尚未执行的失败订单可以补偿释放资源；所有恢复操作记录操作者和原因。

**能不能无限水平扩展？**

不能。当前 relay 使用单一 advisory-lock leader 串行发送，单账户行锁也会限制热点账户吞吐。不同账户有并发空间，但实际扩展仍需要压测。后续可以研究按账户分片 relay 或 CDC，同时重新设计顺序和所有权；这些不是当前已完成的功能。

**是不是微服务？**

当前是一个模块化 Spring Boot 应用，内部有三个独立 Kafka 消费组。它展示异步阶段与事务边界，但没有把每阶段部署成独立微服务。这样本地运行简单，关键一致性问题仍可测试和讨论。

## 3 分钟展示顺序

1. 打开 GitHub 首页，指出技术栈和架构图，再展示 transaction / delivery boundary。
2. 打开公网前端，说明顶部标注的浏览器演示模式：这是交互展示，Java/Kafka 后端没有运行在该公开网页后面。
3. 在前端买入 1 股 AAPL，查看 Orders 与 Activity，展示资金、持仓和流水更新。
4. 如需展示真实后端，在本机打开 `http://localhost:8080`，注册自己的测试账户，完成一次买入和卖出；正常新账户 $100,000，买 10 股、卖 2 股 AAPL 后为 $98,400 现金和 8 股。
5. 展示 `TradingPipeline.process()` 的事务 inbox 和锁顺序，以及 `OutboxRelay.publish()` 的发送确认窗口。
6. 展示最新验证报告和 Actions 的实际状态。报告里的历史基准是本地单账户实验，不是生产 SLA。

## 已验证与未完成边界

2026-12-02 本地后端 26 项测试通过，包括真实 PostgreSQL/Kafka 集成测试；HTTP 买卖流程、Redis 停机回退和 Kafka 停机恢复通过。新增前端演示逻辑的 5 项测试通过。详细原始结果见 `reports/`；远程 CI 状态以 GitHub Actions 为准。

固定演示行情意味着收益展示来自模拟资金流水与固定估值，没有真实市场收益。系统没有真实券商接入、部分成交、跨区域容灾或生产级身份生命周期。无需在面试中补充简历没有写的规模或性能承诺。
