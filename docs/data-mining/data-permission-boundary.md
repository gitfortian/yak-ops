# 数据挖掘与数据权限边界说明

Status: Confirmed（M2-04）
Baseline: `feature/data-mining`（基于 `commercial/2.1.0` `17f306527b`）

## 1. 现状确认

`commercial/2.1.0` 基线不包含独立的 `data-permission` 模块，也没有行过滤/列脱敏查询网关。数据挖掘当前的数据访问边界为：

1. **项目隔离**：所有数据挖掘 API 必须携带 `projectCode`，Service 通过 `ProjectService.checkProjectAndAuthThrowException` / `checkHasProjectWritePermissionThrowException` 校验项目权限；任务、执行记录、调度均按 `project_code` 查询，禁止跨项目访问或修改。
2. **数据源归属**：任务创建/更新、执行快照构建和 Worker 执行均校验输入/输出数据源属于当前项目；数据源连接参数只存在于 Worker 内存，不进入执行快照、API 响应或审计日志。
3. **资源边界**：Worker 只执行受控的 `MiningPlan`（算法描述符校验、输入列白名单、过滤条件安全性校验、行数/字节/内存/超时上限），不接受用户脚本或任意 SQL。
4. **审计**：任务创建/更新/删除/运行/调度/取消/重跑均通过 `@OperatorLog` 记录操作日志；默认审计只记录对象标识与操作类型，不复制请求参数，避免连接凭证或任务配置进入审计明细。

## 2. 与数据权限模块衔接方案（后续合并时）

当前分支（`feature/data-permission-control`）正在独立开发数据权限能力。两条分支合并后，按以下边界接入，不改动挖掘算法与执行计划：

| 环节 | 接入点 | 期望行为 |
| --- | --- | --- |
| 输入数据读取 | `MiningDataAccess.exportInput` 生成 SELECT 前 | 通过数据权限 PDP / 查询网关获取当前执行人的行过滤条件与列脱敏策略，拼接到输入查询；无策略时保持现状 |
| 字段角色选择 | Worker 导出输入列 | 若某列因脱敏不可读，返回 `INPUT_EXPORT_FAILED` 并携带明确列名，不静默替换数据 |
| 输出表写入 | `MiningDataAccess.writeOutputs` | 输出数据源写入前校验项目/用户对目标表的写权限；拒绝写入无权限目标表 |
| 调度触发执行 | `TaskExecutionContextFactory.resolveMiningTaskParams` | 调度使用的是调度创建人的用户上下文；合并后需在快照中记录执行主体（operator）以便 PDP 判定 |
| 审计 | `DataMiningExecutionAuditOperatorImpl` | 合并后补充策略命中/拒绝信息，不记录原始数据行 |

## 3. 配置开关建议

合并数据权限模块时建议增加（默认关闭，保持当前行为）：

```yaml
yak-ops:
  mining:
    data-permission:
      enabled: false
      gateway: ""
```

- `enabled=false`：不调用数据权限网关，行为与当前版本一致。
- `enabled=true`：输入导出、输出写入前调用权限网关；网关不可用时任务明确失败（`INPUT_EXPORT_FAILED` / `OUTPUT_WRITE_FAILED`），不绕过策略。

## 4. 当前版本结论

M2 范围内不引入数据权限依赖；通过项目隔离、数据源归属校验、受控执行计划与审计日志保证边界清晰，并在合并数据权限分支时按上表接入。
