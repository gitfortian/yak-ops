import { scopePaths } from "../../routes";
import { DataSourceSection } from "../connectors/data-source-section";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { Alert, Button, Modal } from "@yak-ops/yak-ui";
import { useLocation, useNavigate } from "react-router-dom";

import { PageAssistant, type PageAssistantProposalTarget } from "@/app/data-agent/page-assistant";
import type { AgentPageContext } from "@/service/data-agent";

import { EditorAnchorStepper, type EditorAnchorItem } from "./anchor-stepper";
import { AdvancedConfigDrawer } from "../advanced/drawer";
import {
  applyFormProposal,
  DATA_SYNC_EDITOR_PROPOSAL_CONTRACT,
  describeFormPath,
  readFormValue,
} from "../agent/form-proposal";
import { EditorFooter, EditorHeader } from "./editor-footer";
import { PropertiesDrawer } from "../components/properties-drawer";
import { YamlPreview } from "../components/yaml-preview";
import type { EditorSession } from "../core/use-editor-session";

function agentTabForAnchor(anchorId: string) {
  switch (anchorId) {
    case "source":
      return "source";
    case "target":
      return "sink";
    case "field-mapping":
      return "transform";
    default:
      return "basic";
  }
}

export function TaskEditorFrame({
  editor,
  anchorItems,
  children,
  validate,
  onSourceChange,
}: {
  editor: EditorSession;
  anchorItems: EditorAnchorItem[];
  children: ReactNode;
  validate: () => void;
  onSourceChange: (id: string) => void;
}) {
  const navigate = useNavigate();
  const location = useLocation();
  const scrollRootRef = useRef<HTMLElement | null>(null);
  const [activeAnchorId, setActiveAnchorId] = useState(anchorItems[0]?.id ?? "datasource");
  const [handoffPrompt] = useState(() => {
    const state = location.state as { pageAssistantPrompt?: string } | null;
    return typeof state?.pageAssistantPrompt === "string" ? state.pageAssistantPrompt : "";
  });

  useEffect(() => {
    const state = location.state as { pageAssistantPrompt?: string } | null;
    if (!state?.pageAssistantPrompt) return;
    navigate(location.pathname + location.search, { replace: true, state: null });
  }, [location.pathname, location.search, location.state, navigate]);
  const taskId = editor.task?.id ? String(editor.task.id) : "";
  const agentContext: AgentPageContext | null = taskId
    ? {
        page: "data-sync.task.editor",
        objectType: "data-sync-task",
        objectId: taskId,
        objectName: editor.authored.name.trim() || editor.task?.name || "",
        tab: agentTabForAnchor(activeAnchorId),
      }
    : null;
  const proposalDisabledReason =
    editor.task?.status === "ONLINE"
      ? "任务已上线，请先下线后再应用修改"
      : editor.executionLocked
        ? editor.executionLockMessage || "任务正在执行，暂不可编辑"
        : editor.locked
          ? "当前配置尚未就绪或正在保存，暂不可应用修改"
          : undefined;
  const proposalTarget: PageAssistantProposalTarget | undefined =
    taskId && agentContext
      ? {
          page: DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.page,
          formId: DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.formId,
          version: DATA_SYNC_EDITOR_PROPOSAL_CONTRACT.version,
          objectId: taskId,
          editable: !proposalDisabledReason,
          disabledReason: proposalDisabledReason,
          getCurrentValue: (path) => readFormValue(editor.definition, path).value,
          describePath: (path) => describeFormPath(path, editor.definition),
          applyProposal: (proposal) => {
            const next = applyFormProposal(editor.definition, proposal);
            editor.edit(next);
          },
        }
      : undefined;

  return (
    <div className="flex h-full min-h-0 flex-col overflow-hidden bg-[var(--yak-components-panel-bg)] text-[var(--yak-components-panel-text)]">
      <EditorHeader
        name={editor.authored.name}
        locked={editor.locked}
        onBack={() => navigate("/data-sync")}
        onAdvanced={editor.openAdvanced}
        onProperties={editor.openProperties}
      />
      <div className="flex min-h-0 flex-1 gap-4 px-4">
        <main
          ref={scrollRootRef}
          className="min-h-0 min-w-0 flex-1 space-y-3 overflow-y-auto pb-6 pt-4"
        >
          {editor.executionLocked ? (
            <Alert>{editor.executionLockMessage || "任务正在执行，暂不可编辑"}</Alert>
          ) : null}
          {editor.task?.status === "ONLINE" ? (
            <Alert>请先下线任务，再修改或重新发布配置。</Alert>
          ) : null}
          {editor.error ? (
            <Alert key={editor.error} pop>
              {editor.error}
            </Alert>
          ) : null}
          {editor.dataSourcesError ? (
            <Alert>
              {editor.dataSourcesError}
              <Button variant="secondary" size="sm" onClick={editor.loadDataSources}>
                重试
              </Button>
            </Alert>
          ) : null}
          <fieldset disabled={editor.locked} className="min-w-0 space-y-3">
            <DataSourceSection
              id={editor.task?.id}
              newTaskPath={scopePaths[editor.scope]}
              sourceType={editor.sourceType}
              targetType={editor.sinkType}
              sourceDataSources={editor.sourceDataSources}
              targetDataSources={editor.targetDataSources}
              sourceDataSourceId={editor.sourceId}
              targetDataSourceId={editor.sinkId}
              loading={editor.dataSourcesLoading}
              onRefresh={editor.loadDataSources}
              onSourceChange={onSourceChange}
              onTargetChange={editor.changeSink}
            />

            {children}
          </fieldset>
        </main>
        <aside className="hidden w-[176px] shrink-0 pt-4 lg:block">
          <EditorAnchorStepper
            items={anchorItems}
            scrollRootRef={scrollRootRef}
            onActiveIdChange={setActiveAnchorId}
          />
        </aside>
      </div>

      <EditorFooter
        task={editor.task}
        dirty={editor.dirty}
        locked={editor.locked}
        saving={editor.saving}
        previewing={editor.previewing}
        onSave={() => void editor.submit("save", validate)}
        onPreview={() => void editor.submit("preview", validate)}
        onPublish={() => void editor.submit("publish", validate)}
      />

      {editor.previewYaml !== undefined ? (
        <Modal
          open
          centered
          width={760}
          title="Pipeline 配置预览"
          onClose={() => editor.setPreviewYaml(undefined)}
          footer={
            <div className="flex items-center justify-end gap-2">
              <Button variant="secondary" size="sm" onClick={() => void editor.copyPreviewYaml()}>
                复制
              </Button>
              <Button
                variant="secondary"
                size="sm"
                onClick={() => editor.setPreviewYaml(undefined)}
              >
                关闭
              </Button>
            </div>
          }
        >
          <YamlPreview value={editor.previewYaml} />
        </Modal>
      ) : null}

      {editor.advancedOpen !== undefined ? (
        <AdvancedConfigDrawer
          value={editor.definition}
          schemaEvolution={editor.mode.schemaEvolution && Boolean(editor.source?.schemaEvolution)}
          sourceDbType={editor.sourceType}
          sinkDbType={editor.sinkType}
          open={editor.advancedOpen}
          onApply={(next) => {
            editor.edit(next);
            editor.closeAdvanced();
          }}
          onClose={editor.closeAdvanced}
          onClosed={editor.advancedClosed}
          onDirtyChange={editor.setDrawerDirty}
        />
      ) : null}

      {editor.propertiesOpen !== undefined ? (
        <PropertiesDrawer
          id={editor.task?.id}
          value={{
            name: editor.authored.name,
            remark: editor.authored.remark,
          }}
          syncPlan={editor.syncPlan}
          open={editor.propertiesOpen}
          onApply={(properties) => {
            editor.setAuthored((current) => ({ ...current, ...properties }));
            editor.closeProperties();
          }}
          onClose={editor.closeProperties}
          onClosed={editor.propertiesClosed}
          onDirtyChange={editor.setDrawerDirty}
        />
      ) : null}

      <PageAssistant
        context={agentContext}
        proposalTarget={proposalTarget}
        initialPrompt={handoffPrompt || undefined}
      />
    </div>
  );
}
