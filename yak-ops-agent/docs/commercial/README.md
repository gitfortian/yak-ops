# 商业版文档

Status: 商业版预研/设计

Last updated: 2026-11-24

本目录只存放**商业化版本**的预研、设计和演进方案，与开源版文档物理隔离：

- 不进入开源版排期；
- 不作为开源版验收依据；
- 开源版文档索引不展开本目录内容，只保留入口。

## 文档列表

- [Agent 数据分析能力（Skill + 沙箱）方案](analysis-capability-plan.md)
- [数据同步领域包（Domain Pack）范本](data-sync-domain-pack-plan.md)
- [数据治理平台 Agent 业务融合方案](agent-business-integration-plan.md)
- [需求规划与交付闭环（S0）方案](requirement-planning-plan.md)
- [智能建模外部调研：需求 → 完整模型设计](intelligent-modeling-research.md)
- [Agent 结构化交互（Generative UI / 交互式卡片）方案](structured-interaction-plan.md)（v1 背景）
- [Agent 结构化交互 v2：协议与数据同步创建流程（详细设计）](structured-interaction-v2-plan.md)
- [ToolGroup 与领域 profile 方案](tool-group-plan.md)
- [Agent 文件与图片输入方案](file-image-input-plan.md)

## 能力范围

- **多域工具分组与领域 profile**：按 data-sync / modeling / workflow /
  datasource / alert 拆分 ToolGroup，按租户/工作空间启用领域包；
- **平台化与规模化**：多副本、共享状态（Redis/DB）、K8s、多租户部署；
- **企业身份**：SSO/IdP、集中式身份校验与全局限流；
- **进阶交互**：队列 UI、Generative UI、交互式卡片与结构化输入；
- **文件与图片输入**：租户隔离存储、上传配额、vision 路由、文档抽取/OCR、
  预览与工具文件；
- **平台可观测性与合规**：指标、追踪、SLA 看板、集中审计；
- **数据分析**：Skill 标准包、统一沙箱、recipe、subagent 与领域评估。

## 约定

- 新增商业化能力方案统一放入本目录；
- 每份文档写明 `Status: 商业版预研/设计`；
- 商业版方案独立描述目标、方案和验收，不混入开源版计划；
- 商业版方案中的代码、版本、权限、租户和评估要求，不在开源版实现。