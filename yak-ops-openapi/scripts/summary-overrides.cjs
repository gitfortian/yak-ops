/**
 * Human-written summary/description overrides, keyed by operationId.
 *
 * These replace the derived (camelCase-split) summaries at generation time.
 * Keeping them here — instead of editing @Operation on upstream-born
 * controllers — keeps the fork's merge surface with upstream at zero for
 * contract-quality improvements.
 *
 * Priority in to-openapi-31.cjs: override > controller annotation > derived fallback.
 */
module.exports = {
  // ---- data-sync (一期闭环域) ----
  overview: { summary: "查询数据同步概览", description: "返回项目的同步任务数、执行统计与健康度概览" },
  executionStats: { summary: "查询数据同步执行统计", description: "按日期区间统计同步任务执行情况（开始/成功/失败数量）" },
  listTasks: { summary: "查询数据同步任务列表", description: "分页查询任务定义，支持名称关键字、发布状态与范围过滤" },
  getTask: { summary: "查询数据同步任务详情", description: "返回任务定义、parameters 参数模板、revision（乐观锁）与 definitionVersion" },
  preview: { summary: "预览数据同步任务 YAML", description: "校验 pipeline 参数并渲染生成的 YAML，不产生任何写入" },
  createTask: { summary: "创建数据同步任务", description: "创建新任务，默认离线（OFFLINE），发布后才可执行" },
  updateTask: { summary: "修改数据同步任务", description: "更新任务定义，需携带 expectedRevision 乐观锁" },
  publish: { summary: "发布数据同步任务", description: "将指定版本上线，使其可被调度执行" },
  unpublish: { summary: "下线数据同步任务", description: "将任务下线，停止新的调度执行" },
  deleteTask: { summary: "删除数据同步任务", description: "永久删除任务，不可恢复；仅停用请使用下线" },
  version: { summary: "查询任务历史版本", description: "返回指定版本的任务定义快照" },
  instances: { summary: "查询数据同步执行实例列表", description: "分页查询执行实例，支持状态与任务编码过滤，最新在前" },
  latest: { summary: "查询任务最新执行实例", description: "批量查询指定任务的最新执行实例，可选仅活跃状态" },
  getInstance: { summary: "查询执行实例详情", description: "返回实例状态、起止时间、耗时与关联工作流实例" },
  getInstanceDefinition: { summary: "查询实例对应的任务定义", description: "返回该实例执行时使用的任务定义快照" },

  // ---- task-instance / log (白名单涉及的实例与日志操作) ----
  stopTask: { summary: "停止任务实例", description: "停止正在运行的实例" },
  forceTaskSuccess: { summary: "强制标记任务实例成功", description: "将失败的实例标记为成功，仅用于确认数据无误的场景" },
  queryLog: { summary: "查询任务实例执行日志", description: "按行读取任务实例日志，支持跳过行数与条数控制" },

  // ---- data-quality (数据质量域) ----
  overview_2: { summary: "查询数据质量概览", description: "返回质量覆盖率、规则/监控统计与最近执行问题概览，支持数据源、数据表与日期范围过滤" },
  listTables: { summary: "查询数据质量表列表", description: "分页查询已发布模型表及质量覆盖状态，可按未配置规则、未启用规则、缺少监控过滤" },
  getTable: { summary: "查询数据质量表详情", description: "返回指定维度表的质量配置、规则与监控覆盖情况" },
  listRules_1: { summary: "查询数据质量规则列表", description: "分页查询质量规则，支持关键字、表名、模板、维度、严重级别、启用状态等过滤" },
  getRule: { summary: "查询数据质量规则详情", description: "返回单条质量规则的配置、阈值与关联监控信息" },
  createRule_1: { summary: "创建数据质量规则", description: "创建质量规则；需要项目写权限并记录操作日志" },
  updateRule_1: { summary: "修改数据质量规则", description: "更新质量规则配置与阈值" },
  deleteRule_1: { summary: "删除数据质量规则", description: "删除指定质量规则，不可恢复" },
  updateRuleTags: { summary: "批量更新质量规则标签", description: "为质量规则批量添加或移除标签" },
  updateRuleStatus: { summary: "批量启停质量规则", description: "批量启用或停用质量规则" },
  batchGenerateRules: { summary: "批量生成数据质量规则", description: "按规则模板为一批目标表批量生成质量规则" },
  listMonitors: { summary: "查询数据质量监控列表", description: "分页查询质量监控，支持关键字、表名、数据源、负责人、表 id、标签过滤" },
  getMonitor: { summary: "查询数据质量监控详情", description: "返回单个质量监控的配置、关联规则与调度信息" },
  createMonitor: { summary: "创建数据质量监控", description: "创建质量监控并关联规则；需要项目写权限" },
  updateMonitor: { summary: "修改数据质量监控", description: "更新质量监控配置与关联规则" },
  deleteMonitor: { summary: "删除数据质量监控", description: "删除指定质量监控，不可恢复" },
  updateMonitorTags: { summary: "批量更新质量监控标签", description: "为质量监控批量添加或移除标签" },
  runMonitor: { summary: "手动运行数据质量监控", description: "立即触发一次质量监控执行，可选指定业务日期 yyyy-MM-dd" },
  listExecutions: { summary: "查询质量监控执行列表", description: "分页查询监控执行记录，支持监控、表、数据源、状态、检查结果、时间范围等过滤" },
  getExecution: { summary: "查询质量监控执行详情", description: "按 executionNo 返回执行状态、检查结果与规则执行摘要" },
  listRuleExecutions: { summary: "查询质量规则执行列表", description: "分页查询规则执行与问题明细，支持 problemOnly、处理状态、严重级别等过滤" },
  listRuleHistory: { summary: "查询单条规则执行历史", description: "分页查询指定质量规则的历史执行记录" },
  listHandling: { summary: "查询质量问题处理记录", description: "返回指定规则执行记录的处理历史" },
  handleIssue: { summary: "记录质量问题处理", description: "为质量规则执行问题记录处理类型、反馈类型与处理说明" },
  listTags: { summary: "查询数据质量标签列表", description: "返回项目的质量标签，用于规则/监控分类" },
  createTag: { summary: "创建数据质量标签", description: "创建质量标签" },
  deleteTag: { summary: "删除数据质量标签", description: "删除指定质量标签" },
  listRuleTemplates: { summary: "查询数据质量规则模板列表", description: "返回可用的质量规则模板及参数定义" },
  listPublishedDataSources: { summary: "查询已发布模型表的 Doris 数据源", description: "列出可用于数据质量检查的已发布模型表 Doris 数据源" },
};
