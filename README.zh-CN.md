# 中文运行说明

[English / 最新验证与公网演示](README.md) · [中文面试讲解](docs/INTERVIEW.zh-CN.md)

以下保留完整后端的使用和设计说明。2026-10-27 的性能与安全审计结果是历史记录；最新验证见 `reports/verification-2026-12-02.json`。

# CloudScaleTrade

**全栈事件驱动模拟交易平台** · React + TypeScript · Java 17 / Spring Boot · Kafka · PostgreSQL · Redis

从浏览器注册、下单、成交到持仓结算，包含账户隔离、资金流水、失败恢复、运维监控和可重复测试。所有资金与交易均为模拟，行情固定为 AAPL $200 / MSFT $400 / NVDA $150，不连接真实券商。

## 一条命令启动

要求 Docker Desktop / Engine 正常运行。首次构建需要下载 Node、Java 和 Maven 依赖。

```bash
docker compose --profile app up -d --build
```

打开 **http://localhost:8080**。点击 Create an account，使用自己的邮箱格式和至少 12 位密码注册，即获得独立模拟账户和 $100,000。无需真实邮箱验证；这是本地演示系统。

默认没有管理员、默认密码或共享登录账号。历史版本的种子账户不会自动归属新用户。

```bash
# 健康检查
curl http://localhost:8080/actuator/health
# 查看应用日志
docker compose logs -f app
# 停止服务，保留 PostgreSQL 数据
docker compose --profile app --profile monitoring down
```

不要使用 `down -v`，除非确定需要删除本项目的 PostgreSQL 数据。

## 在浏览器里可以做什么

- 注册／登录：BCrypt 密码哈希、JWT HttpOnly Cookie、SameSite、CSRF 校验和登录限流。
- Overview：现金、可用资金、持仓市值、未实现收益和实际资金流水图表。
- 交易：整数股市价买卖、提交前确认、SSE 状态更新、幂等下单、成交前撤单。
- Portfolio：持仓股数、预留股数、平均成本、模拟估值和未实现盈亏。
- Orders：分页订单历史、状态、拒绝原因、允许时撤单。
- Activity：分页成交记录、已实现盈亏、不可重复写入的结算资金流水。
- Operations（管理员）：失败订单、死信、重放／补偿和恢复审计。

图表依据账户的真实模拟资金流水绘制；不生成虚假的历史行情或收益曲线。成交采用校验阶段捕获的固定报价，无部分成交、手续费或外部撮合。

## 事件流与一致性

```mermaid
flowchart LR
  UI[React workspace] --> API[Spring Boot API]
  API --> TX[Order + transactional outbox]
  TX --> K1[orders.submitted]
  K1 --> V[Validation + reservations]
  V --> K2[orders.validated]
  K2 --> E[Paper execution + trade]
  E --> K3[orders.executed]
  K3 --> P[Portfolio + cash ledger]
  P --> SSE[Account-scoped SSE]
  SSE --> UI
```

每个 topic 6 个分区，key 是 accountId。校验、执行、组合更新由独立 consumer group 处理，每实例每阶段 3 个消费者。

- **At-least-once 投递 + 幂等业务更新**：inbox 唯一约束、业务状态与余额更新在同一数据库事务内；trade 和 cash ledger 对 order_id 有唯一约束。
- **Transactional outbox**：订单／阶段变更与待发布事件同事务提交，relay 等待 Kafka 确认后标记发布。崩溃窗口仍可能导致重复事件，消费者负责去重。
- **并发一致性**：统一按 account → order 加锁。买单预留现金，卖单预留股数；约束防止资金或股数变为负数。
- **有序 relay**：单个 PostgreSQL advisory lock leader 串行发布批次，以吞吐量换取账户内的发布顺序。跨 topic 不承诺全局顺序。
- **缓存边界**：Redis 仅缓存展示报价，TTL 10 秒；故障回退 PostgreSQL，资金决策不依赖缓存。
- **资金审计**：结算现金变更、成本基础、已实现盈亏与唯一 ledger entry 同事务提交。

## 订单状态与恢复

正常流程：`SUBMITTED → VALIDATED → EXECUTED → SETTLED`。校验业务失败为 `REJECTED`。

- `SUBMITTED` / `VALIDATED` 可以撤单，成为 `CANCELLED`，释放尚未执行的预留。
- 消费失败阻塞重试 3 次，每次间隔 1 秒；耗尽后写入原 topic 的 `.DLT`，死信落库。
- 关联合法订单的死信使订单进入 `FAILED`，保留原阶段 `recovery_status`。无法解析的消息仍保存供调查。
- watchdog 每 30 秒检查 5 分钟无进展的活跃订单，在账户锁内再次确认时间后隔离为 `FAILED`。
- `FAILED → REPLAY`：恢复原阶段，并在 outbox 中产生新 eventId；状态机保护晚到／重复事件。
- `FAILED → COMPENSATE`：仅允许尚未成交的订单释放预留并进入 `COMPENSATED`。已有 trade 的订单拒绝补偿，必须恢复结算。
- 每次失败、撤单、重放和补偿记录审计。普通用户不能访问管理员恢复接口。

进入死信后分区继续处理，因此重放不恢复原始业务顺序。长时间依赖故障会触发超时隔离，需要管理员检查后恢复；不盲目自动退款。

### 管理员启用

先在网页注册普通账户，然后由本机操作者显式授权：

```bash
python3 scripts/promote_admin.py your-registered-email@example.com
```

退出并重新登录后，侧栏出现 Operations。角色在一小时 JWT 中，修改数据库角色后必须重新登录才能更新当前 token。

CLI 重放同样走受保护并带审计的恢复 API，不直接写入 Kafka：

```bash
# 使用环境变量提供管理员凭据，脚本不会输出或保存密码
export CST_EMAIL='your-registered-email@example.com'
# 在终端安全地设置 CST_PASSWORD，勿提交到代码库
python3 scripts/replay_dlt.py ORDER_UUID 'Dependency repaired; checked order and reservation'
```

## 监控

```bash
docker compose --profile monitoring up -d
```

- Grafana：http://localhost:3000/d/cloudscaletrade ，只读匿名查看，仅绑定 localhost。
- Prometheus：http://localhost:9090 。
- 应用指标：http://localhost:8080/actuator/prometheus 。

预置面板包括 outbox 积压、最老待发布事件年龄、失败订单、死信、结算 p95 和 consumer lag。结算计时在 PostgreSQL 事务成功提交后记录。Prometheus 只暴露聚合指标，不包含账户余额或用户信息。

## 当前验证结果（2026-10-27）

本机完整 `mvn verify`：26 项测试，0 失败、0 错误、0 跳过。React / TypeScript 生产构建通过，npm 审计 0 个已知漏洞。已在实际浏览器验证注册、登录、买入 10 股 AAPL 和卖出 2 股后的现金／持仓更新。Redis / Kafka 真实停机恢复演示通过，Prometheus target 为 up，Grafana 已加载 6 个面板。

本机单账户 100 笔订单、8 并发实测：接受约 172.90 笔/秒，结算完成约 9.63 笔/秒，总耗时 10.383 秒；接受请求 p95 66.90ms，余额、持仓和 101 条流水一致。完整原始结果见 `reports/`。单账户锁与 relay 设计限制吞吐，结算延迟包括轮询误差。

## 测试、故障演示与压测

完整测试必须有运行中的 Docker；环境不可用直接失败，不静默跳过。

```bash
# 前端类型检查与生产构建
cd frontend
npm ci
npm audit --audit-level=high
npm run build
cd ..
# 后端 + 真实 PostgreSQL / Kafka Testcontainers
mvn verify
# 完整 HTTP 功能验证：自动创建独立模拟账户
python3 scripts/smoke.py
# 暂时停止并恢复本项目 Redis / Kafka，验证缓存回退、outbox 恢复
python3 scripts/reliability_smoke.py
# 并发 HTTP 下单与异步结算；创建独立账户并核对余额、股数和流水
python3 scripts/benchmark.py --orders 100 --concurrency 8
```

测试覆盖鉴权、跨账户隔离、Cookie CSRF、并发幂等、防超支／超卖、重复消息、撤单资源释放、失败补偿、已成交恢复结算、超时隔离、分页查询和 poison message → DLT。CI 同时执行 npm 审计、前端构建和 Maven 集成测试。

压测报告输出真实的接受吞吐量、完成吞吐量、HTTP p50/p95/p99、观察到的结算延迟，以及资金／持仓／流水核对结果。结算延迟含轮询误差；单账户压测受账户行锁限制，不等价于跨账户容量或生产 SLA。不要把本地演示数字直接写成生产性能。

## 本地开发

```bash
# 只启动依赖
docker compose up -d --wait
# Java 服务（若容器 app 正在运行，先 docker compose stop app）
mvn spring-boot:run
# 另一个终端运行前端，Vite 将 /api 代理到 :8080
cd frontend && npm ci && npm run dev
```

前端开发入口是 http://localhost:5173。`npm run build` 后 Maven 会将 frontend/dist 打包进静态资源；Docker 构建自动完成前后端打包。SSE 连接每两分钟重建并重新鉴权；浏览器在事件变化时更新，另每 15 秒兜底刷新。

## 配置与边界

- `JWT_SECRET`：至少 32 字节的强随机密钥。未配置时每次启动生成临时密钥，应用重启后需重新登录；多实例必须共享安全配置的密钥。
- `SECURE_COOKIES=true`：通过 HTTPS 部署时启用；localhost HTTP 演示默认 false。
- `STALLED_AFTER_SECONDS`：默认 300。
- `DB_URL`、`DB_USER`、`DB_PASSWORD`、`KAFKA_BOOTSTRAP_SERVERS`、`REDIS_HOST`、`REDIS_PORT`、`PORT`。

项目是可演示的全栈模拟交易平台，不是生产券商系统。尚不包含邮件验证、密码找回、刷新 token／服务端撤销、交易所撮合、部分成交、真实行情、外部充值或生产容灾。JWT 有效期一小时；退出清除当前浏览器 Cookie，已泄露的 token 在有效期内仍可能使用。登录限流按直连来源地址计算，生产代理应另配置受信转发和统一限流。

Compose 端口均绑定 localhost，Kafka 为单节点非持久化演示配置，不能用作生产日志存储。生产还需要 HTTPS、密钥轮换、多 broker 持久化、访问隔离、备份与恢复演练。指标端点与匿名 Grafana 为本地演示设计，应在公网部署前隔离。

## 目录

- `frontend/`：React / TypeScript 界面、SSE、Cookie + CSRF 客户端。
- `src/main/java/com/cloudscaletrade/`：安全、交易状态机、outbox、恢复、指标。
- `src/main/resources/db/migration/`：版本化 Flyway 数据库迁移。
- `src/test/`：单元、HTTP 与真实依赖集成测试。
- `monitoring/`：Prometheus 配置与 Grafana 预置面板。
- `scripts/`：功能验证、故障注入、管理员授权、审计重放、压测。
- `docs/`：接口与设计说明。
- `reports/`：本机验证结果；远程 CI 以 GitHub Actions 的运行结果为准。

## 官方参考

[Spring Security JWT](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/resource-server/jwt.html) · [CSRF](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html) · [Kafka 重试与顺序](https://docs.spring.io/spring-kafka/reference/retrytopic/how-the-pattern-works.html)
