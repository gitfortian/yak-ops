import { useEffect, useRef, useState } from "react";
import { Bot, LoaderCircle, Maximize2, Minimize2, RefreshCw, Sparkles, X } from "lucide-react";

import { Alert, Button, toast } from "@yak-ops/yak-ui";
import { useDataAgentConversation } from "@/hooks/useDataAgentConversation";
import { handleAuthenticationFailure } from "@/service/http/request";
import {
  DataAgentApiError,
  type AgentFormProposal,
  type AgentPageContext,
} from "@/service/data-agent";

import { DataAgentPromptComposer } from "../components/DataAgentPromptComposer";
import { ProposalList } from "../components/proposals/ProposalList";
import { MessageList } from "../components/workspace/conversation/MessageList";
import { agentErrorMessage } from "../utils/message-formatters";
import {
  agentPageContextKey,
  agentPageContextSignature,
  agentPageTabLabel,
  agentPageTitle,
  defaultPagePrompts,
} from "./page-context-labels";
import type { PageAssistantProposalTarget } from "./proposal-card";
import "./page-assistant.css";

export type PageAssistantProps = {
  context: AgentPageContext | null;
  suggestedPrompts?: string[];
  proposalTarget?: PageAssistantProposalTarget;
  initialPrompt?: string;
  onInitialPromptConsumed?: () => void;
  handoff?: {
    label: string;
    onHandoff: (summary: string) => void;
  };
};

function PageAssistantPanel({
  context,
  suggestedPrompts,
  proposalTarget,
  initialPrompt,
  onInitialPromptConsumed,
  handoff,
  expanded,
  onToggleExpanded,
  onClose,
}: PageAssistantProps & {
  context: AgentPageContext;
  expanded: boolean;
  onToggleExpanded: () => void;
  onClose: () => void;
}) {
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [initLoading, setInitLoading] = useState(true);
  const [initError, setInitError] = useState("");
  const [contextNotice, setContextNotice] = useState("");
  const [reloadToken, setReloadToken] = useState(0);
  const [draft, setDraft] = useState(initialPrompt ?? "");
  const [composerKey, setComposerKey] = useState(0);
  const contextRef = useRef(context);
  contextRef.current = context;
  const activeKeyRef = useRef("");
  const ensuredSignatureRef = useRef("");
  const initialPromptSentRef = useRef(false);
  const panelRef = useRef<HTMLElement>(null);
  const proposalListRef = useRef<HTMLDivElement>(null);
  const scrollRef = useRef<HTMLDivElement>(null);

  const contextKey = agentPageContextKey(context);
  const contextSignature = agentPageContextSignature(context);

  const agent = useDataAgentConversation({
    sessionId,
    pageScoped: true,
    pageContext: context,
    onSessionCreated: setSessionId,
  });

  useEffect(() => {
    const current = contextRef.current;
    const controller = new AbortController();
    activeKeyRef.current = contextKey;
    ensuredSignatureRef.current = "";
    setSessionId(null);
    setInitLoading(true);
    setInitError("");
    setContextNotice("");
    const sent = current;
    const sentSignature = agentPageContextSignature(sent);

    agent
      .ensurePageSession(sent, controller.signal)
      .then((result) => {
        if (controller.signal.aborted) return;
        ensuredSignatureRef.current = sentSignature;
        setSessionId(result.sessionId);
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        if (error instanceof DataAgentApiError && error.status === 401) {
          handleAuthenticationFailure("Data Agent 无法验证当前 Yak-OPS 登录状态，请重新登录。");
        }
        setInitError(agentErrorMessage(error));
      })
      .finally(() => {
        if (!controller.signal.aborted) setInitLoading(false);
      });

    return () => controller.abort();
  }, [agent.ensurePageSession, contextKey, reloadToken]);

  useEffect(() => {
    if (!sessionId || activeKeyRef.current !== contextKey) return;
    if (!ensuredSignatureRef.current) return;
    if (ensuredSignatureRef.current === contextSignature) {
      setContextNotice("");
      return;
    }
    if (agent.isSending) {
      setContextNotice("当前会话正在处理，页面上下文将在回答结束后更新。");
      return;
    }

    const sent = contextRef.current;
    const sentSignature = agentPageContextSignature(sent);
    const controller = new AbortController();
    const timer = window.setTimeout(() => {
      setContextNotice("正在更新页面上下文...");
      void agent
        .syncPageContext(sent, controller.signal)
        .then(() => {
          if (controller.signal.aborted) return;
          ensuredSignatureRef.current = sentSignature;
          setContextNotice("");
        })
        .catch((error: unknown) => {
          if (controller.signal.aborted) return;
          if (error instanceof DataAgentApiError && error.status === 409) {
            setContextNotice("当前会话正在处理，页面上下文将在回答结束后更新。");
            return;
          }
          setContextNotice(agentErrorMessage(error));
        });
    }, 300);

    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [agent.isSending, agent.syncPageContext, contextKey, contextSignature, sessionId]);

  useEffect(() => {
    const element = scrollRef.current;
    if (!element) return;
    element.scrollTop = element.scrollHeight;
  }, [agent.messages, agent.proposals.length]);

  useEffect(() => {
    const element = proposalListRef.current?.lastElementChild;
    if (element instanceof HTMLElement) {
      element.scrollIntoView({ block: "nearest" });
    }
  }, [agent.proposals.length]);

  useEffect(() => {
    const panel = panelRef.current;
    if (!panel) return;
    const applyOffset = () => {
      document.documentElement.style.setProperty(
        "--yak-page-assistant-offset",
        `${Math.ceil(panel.getBoundingClientRect().width) + 24}px`,
      );
    };
    applyOffset();
    const observer = typeof ResizeObserver !== "undefined" ? new ResizeObserver(applyOffset) : null;
    observer?.observe(panel);
    return () => {
      observer?.disconnect();
    };
  }, []);

  const sessionLoading =
    initLoading || Boolean(initError) || !sessionId || agent.isLoading || agent.isRestoringSession;

  useEffect(() => {
    if (!initialPrompt || sessionLoading || initialPromptSentRef.current) return;
    initialPromptSentRef.current = true;
    onInitialPromptConsumed?.();
    setDraft("");
    setComposerKey((current) => current + 1);
    void agent.sendMessage(initialPrompt).then((result) => {
      if (!result.restoreDraft) return;
      setDraft(initialPrompt);
      setComposerKey((current) => current + 1);
    });
  }, [agent.sendMessage, initialPrompt, onInitialPromptConsumed, sessionLoading]);
  const prompts =
    suggestedPrompts && suggestedPrompts.length > 0
      ? suggestedPrompts
      : defaultPagePrompts(context.page);
  const effectiveProposalTarget =
    proposalTarget && (context.objectId ?? "") === proposalTarget.objectId
      ? proposalTarget
      : proposalTarget
        ? {
            ...proposalTarget,
            editable: false,
            disabledReason: "当前任务与修改建议对象不匹配",
          }
        : undefined;
  const lastAssistantSummary =
    [...agent.messages]
      .reverse()
      .find((message) => message.role === "assistant" && message.content.trim())
      ?.content.trim() ?? "";

  const handleSuggestion = (prompt: string) => {
    setDraft(prompt);
    setComposerKey((current) => current + 1);
  };

  const handleSubmit = (content: string) => {
    if (sessionLoading) return false;
    setDraft("");
    void agent.sendMessage(content).then((result) => {
      if (!result.restoreDraft) return;
      setDraft(content);
      setComposerKey((current) => current + 1);
    });
    return true;
  };

  const handleApplyProposal = async (proposal: AgentFormProposal) => {
    if (!effectiveProposalTarget) throw new Error("当前页面不支持应用修改建议");
    effectiveProposalTarget.applyProposal(proposal);
    try {
      await agent.resolveProposal(proposal.proposalId, "applied");
      toast.success("AI 建议已应用到表单草稿，请检查后手动保存或发布");
    } catch {
      toast.warning("建议已应用到表单，但建议状态同步失败");
    }
  };

  const handleDismissProposal = async (proposalId: string) => {
    await agent.resolveProposal(proposalId, "dismissed");
  };

  return (
    <section
      ref={panelRef}
      aria-label="Data Agent 页面助手"
      className={[
        "fixed bottom-4 right-4 top-16 z-[90] flex flex-col overflow-hidden rounded-2xl border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] text-[var(--yak-components-panel-text)] shadow-[0_18px_60px_rgba(18,31,28,0.2)]",
        expanded ? "w-[min(640px,calc(100vw-32px))]" : "w-[min(440px,calc(100vw-32px))]",
        "max-lg:inset-x-2 max-lg:top-16 max-lg:bottom-2 max-lg:w-auto max-sm:top-14",
      ].join(" ")}
    >
      <header className="flex min-h-12 shrink-0 items-center gap-2.5 border-b border-[var(--yak-components-panel-border)] px-3.5 py-2.5">
        <span className="flex size-8 shrink-0 items-center justify-center rounded-xl bg-[var(--yak-color-hover)] text-[var(--yak-color-primary)]">
          <Bot size={17} />
        </span>
        <div className="min-w-0 flex-1">
          <div className="text-sm font-semibold leading-5">Data Agent</div>
          <div className="truncate text-[11px] text-[var(--yak-components-muted-text)]">
            {agentPageTitle(context.page)}
          </div>
        </div>
        <button
          type="button"
          aria-label={expanded ? "缩小页面助手" : "放大页面助手"}
          title={expanded ? "缩小" : "放大"}
          className="flex size-7 shrink-0 cursor-pointer items-center justify-center rounded-md text-[var(--yak-components-muted-text)] hover:bg-[var(--yak-color-hover)] hover:text-[var(--yak-components-panel-text)] max-lg:hidden"
          onClick={onToggleExpanded}
        >
          {expanded ? <Minimize2 size={15} /> : <Maximize2 size={15} />}
        </button>
        <button
          type="button"
          aria-label="关闭 Data Agent 页面助手"
          title="关闭"
          className="flex size-7 shrink-0 cursor-pointer items-center justify-center rounded-md text-[var(--yak-components-muted-text)] hover:bg-[var(--yak-color-hover)] hover:text-[var(--yak-components-panel-text)]"
          onClick={onClose}
        >
          <X size={16} />
        </button>
      </header>

      <div className="flex shrink-0 flex-wrap items-center gap-x-1.5 gap-y-1 border-b border-[var(--yak-components-panel-border)] bg-[var(--yak-color-hover)] px-3.5 py-1.5 text-[11px] text-[var(--yak-components-muted-text)]">
        <span className="inline-flex shrink-0 items-center gap-1">
          <span className="size-1.5 shrink-0 rounded-full bg-[var(--yak-color-success)]" />
          已绑定当前页面
        </span>
        {context.objectName || context.objectId ? (
          <>
            <span>·</span>
            <span className="min-w-0 max-w-[180px] truncate font-medium text-[var(--yak-components-panel-text)]">
              {context.objectName || `#${context.objectId}`}
            </span>
          </>
        ) : null}
        {context.tab ? (
          <>
            <span>·</span>
            <span className="shrink-0">{agentPageTabLabel(context.tab)}</span>
          </>
        ) : null}
      </div>

      <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
        {initError ? (
          <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-3 px-4 text-center">
            <Alert className="w-full">{initError}</Alert>
            <Button
              size="sm"
              variant="secondary"
              onClick={() => setReloadToken((current) => current + 1)}
            >
              <RefreshCw size={13} />
              重试
            </Button>
          </div>
        ) : sessionLoading ? (
          <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-2 text-xs text-[var(--yak-components-muted-text)]">
            <LoaderCircle size={18} className="animate-spin" />
            正在连接 Data Agent...
          </div>
        ) : (
          <>
            <div className="relative flex min-h-0 flex-1 flex-col overflow-hidden">
              {agent.messages.length === 0 ? (
                <div className="flex min-h-0 flex-1 flex-col items-center justify-center overflow-y-auto px-4 py-6 text-center">
                  <span className="mb-2.5 flex size-10 items-center justify-center rounded-2xl bg-[var(--yak-color-hover)] text-[var(--yak-color-primary)]">
                    <Sparkles size={18} />
                  </span>
                  <div className="text-sm font-semibold">我可以基于当前页面协助你</div>
                  <p className="mb-0 mt-1 max-w-[300px] text-xs leading-5 text-[var(--yak-components-muted-text)]">
                    回答只基于当前页面上下文和只读数据，不会自动保存或修改任务。
                  </p>
                  {prompts.length > 0 ? (
                    <div className="mt-4 flex w-full max-w-[340px] flex-col gap-1.5">
                      {prompts.map((prompt) => (
                        <button
                          key={prompt}
                          type="button"
                          className="w-full cursor-pointer rounded-lg border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] px-3 py-2 text-left text-xs leading-5 text-[var(--yak-components-panel-text)] transition-colors hover:bg-[var(--yak-color-hover)]"
                          onClick={() => handleSuggestion(prompt)}
                        >
                          {prompt}
                        </button>
                      ))}
                    </div>
                  ) : null}
                </div>
              ) : (
                <MessageList
                  messages={agent.messages}
                  pendingConfirmation={agent.pendingConfirmation}
                  onResolveConfirmation={agent.resolveConfirmation}
                  scrollRef={scrollRef}
                  compact
                />
              )}
            </div>

            {agent.proposals.length > 0 ? (
              <div
                ref={proposalListRef}
                className="max-h-[min(45vh,380px)] shrink-0 overflow-y-auto border-t border-[var(--yak-components-panel-border)] bg-[var(--yak-color-hover)] p-2.5"
              >
                <ProposalList
                  proposals={agent.proposals}
                  context={{
                    onResolve: agent.resolveProposal,
                    onSendPrompt: (prompt) =>
                      agent.sendMessage(prompt).then((result) => !result.restoreDraft),
                    isSending: agent.isSending,
                    form: {
                      target: effectiveProposalTarget,
                      onApply: handleApplyProposal,
                      onDismiss: handleDismissProposal,
                    },
                  }}
                />
              </div>
            ) : null}

            <div className="shrink-0 border-t border-[var(--yak-components-panel-border)] px-3 pb-3 pt-2.5">
              {agent.connectionError ? (
                <div
                  role="alert"
                  className="mb-2 rounded-md border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-badge-danger-bg)] px-2.5 py-1.5 text-[11px] leading-5 text-[var(--yak-components-badge-danger-text)]"
                >
                  {agent.connectionError}
                </div>
              ) : null}
              {agent.sessionNotice || contextNotice ? (
                <div className="mb-2 rounded-md border border-[var(--yak-components-alert-warning-border)] bg-[var(--yak-components-alert-warning-bg)] px-2.5 py-1.5 text-[11px] leading-5 text-[var(--yak-components-alert-warning-text)]">
                  {contextNotice || agent.sessionNotice}
                </div>
              ) : null}
              {handoff && lastAssistantSummary ? (
                <div className="mb-2 flex justify-end">
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => handoff.onHandoff(lastAssistantSummary)}
                  >
                    {handoff.label}
                  </Button>
                </div>
              ) : null}
              <DataAgentPromptComposer
                key={composerKey}
                initialValue={draft}
                onSubmit={handleSubmit}
                isSubmitting={agent.isSending}
                onStop={() => void agent.stopCurrentTurn()}
                placeholder="基于当前页面提问..."
              />
              <p className="mb-0 mt-1.5 text-center text-[10px] text-[var(--yak-components-muted-text)]">
                AI 生成内容仅供参考，保存和发布仍由你确认
              </p>
            </div>
          </>
        )}
      </div>
    </section>
  );
}

export function PageAssistant({
  context,
  suggestedPrompts,
  proposalTarget,
  initialPrompt,
  onInitialPromptConsumed,
  handoff,
}: PageAssistantProps) {
  const [open, setOpen] = useState(Boolean(initialPrompt));
  const [expanded, setExpanded] = useState(false);

  useEffect(() => {
    if (!open) return;
    document.body.dataset.yakPageAssistant = "open";
    return () => {
      delete document.body.dataset.yakPageAssistant;
      document.documentElement.style.removeProperty("--yak-page-assistant-offset");
    };
  }, [open]);

  if (!context) return null;

  return (
    <>
      {!open ? (
        <button
          type="button"
          aria-label="打开 Data Agent 页面助手"
          title="Data Agent"
          className="fixed bottom-6 right-6 z-[80] flex size-12 cursor-pointer items-center justify-center rounded-full border border-[var(--yak-components-panel-border)] bg-[var(--yak-color-primary)] text-white shadow-[0_8px_28px_rgba(27,47,91,0.24)] transition-transform hover:-translate-y-0.5 hover:shadow-[0_12px_32px_rgba(27,47,91,0.3)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--yak-color-primary)] focus-visible:ring-offset-2"
          onClick={() => setOpen(true)}
        >
          <Sparkles size={20} />
        </button>
      ) : null}
      {open ? (
        <PageAssistantPanel
          context={context}
          suggestedPrompts={suggestedPrompts}
          proposalTarget={proposalTarget}
          initialPrompt={initialPrompt}
          onInitialPromptConsumed={onInitialPromptConsumed}
          handoff={handoff}
          expanded={expanded}
          onToggleExpanded={() => setExpanded((value) => !value)}
          onClose={() => setOpen(false)}
        />
      ) : null}
    </>
  );
}

export type { PageAssistantProposalTarget } from "./proposal-card";
