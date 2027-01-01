import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Badge, Button, PageHeader, Table, toast, type TableColumns } from "@yak-ops/yak-ui";
import { Plus, RefreshCw } from "lucide-react";
import { useState } from "react";

import { useAuth } from "@/hooks/use-auth";
import { useWorkspace } from "@/hooks/use-workspace";
import {
  createProvider,
  deleteProvider,
  listProviders,
  testProvider,
  updateProvider,
  type ProviderRequest,
  type ProviderVO,
} from "@/service/multimodal";
import { providerTypeLabel } from "@/service/multimodal/format";
import { formatApiTime } from "@/utils/time";

import { ConfirmModal } from "../components/confirm-modal";
import { ProviderEditorModal } from "./provider-editor-modal";

export function MultimodalProvidersPage() {
  const queryClient = useQueryClient();
  const { currentUser } = useAuth();
  const { currentWorkspace } = useWorkspace();
  const scope =
    currentUser?.id && currentWorkspace?.id ? `${currentUser.id}:${currentWorkspace.id}` : "";
  const [editorTarget, setEditorTarget] = useState<ProviderVO | "new" | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<ProviderVO | null>(null);

  const query = useQuery({
    queryKey: ["multimodal", scope, "providers"],
    queryFn: ({ signal }) => listProviders(signal),
    enabled: Boolean(scope),
  });
  const editingProvider = editorTarget && editorTarget !== "new" ? editorTarget : undefined;
  const saveMutation = useMutation({
    mutationFn: (payload: ProviderRequest) =>
      editingProvider ? updateProvider(editingProvider.id, payload) : createProvider(payload),
    onSuccess: async () => {
      toast.success(editingProvider ? "模型服务已更新" : "模型服务已创建");
      setEditorTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const deleteMutation = useMutation({
    mutationFn: (provider: ProviderVO) => deleteProvider(provider.id),
    onSuccess: async () => {
      toast.success("模型服务已删除");
      setDeleteTarget(null);
      await queryClient.invalidateQueries({ queryKey: ["multimodal", scope] });
    },
  });
  const testMutation = useMutation({
    mutationFn: (provider: ProviderVO) => testProvider(provider.id),
    onSuccess: (result) => {
      if (result.ok === false) {
        toast.error(result.message || "连接测试失败");
        return;
      }
      if (result.message) {
        toast.success(String(result.message));
      } else if (result.dimensions != null) {
        toast.success(`连接测试通过（${result.dimensions} 维）`);
      } else {
        toast.success("连接测试通过");
      }
    },
  });

  const columns: TableColumns<ProviderVO> = [
    { key: "id", title: "ID", width: 72, render: (_value, record) => record.id },
    {
      key: "name",
      title: "名称 / 描述",
      minWidth: 190,
      render: (_value, record) => (
        <div className="min-w-0">
          <div className="truncate text-sm font-medium">{record.name}</div>
          {record.description ? (
            <div className="truncate text-xs text-black/45">{record.description}</div>
          ) : null}
        </div>
      ),
    },
    {
      key: "type",
      title: "类型",
      width: 140,
      render: (_value, record) => <Badge tone="info">{providerTypeLabel(record.type)}</Badge>,
    },
    {
      key: "baseUrl",
      title: "Base URL / 模型",
      minWidth: 230,
      render: (_value, record) => (
        <div className="min-w-0 text-xs">
          <div className="truncate font-mono" title={record.baseUrl ?? undefined}>
            {record.baseUrl || "-"}
          </div>
          <div className="truncate text-black/45">{record.model || "-"}</div>
        </div>
      ),
    },
    {
      key: "apiKey",
      title: "API Key",
      width: 170,
      render: (_value, record) => (
        <span className="block truncate font-mono text-[11px]">{record.apiKeyMasked || "-"}</span>
      ),
    },
    {
      key: "dimensions",
      title: "向量维度",
      width: 90,
      render: (_value, record) => record.dimensions ?? "-",
    },
    {
      key: "owner",
      title: "负责人",
      width: 110,
      render: (_value, record) => record.owner || "-",
    },
    {
      key: "updateTime",
      title: "更新时间",
      width: 156,
      render: (_value, record) => formatApiTime(record.updateTime),
    },
    {
      key: "actions",
      title: "操作",
      width: 210,
      fixed: "right",
      align: "center",
      render: (_value, record) => (
        <div className="flex items-center justify-center gap-0.5 whitespace-nowrap">
          <Button
            size="sm"
            variant="ghost"
            isPending={testMutation.isPending && testMutation.variables?.id === record.id}
            onClick={() => testMutation.mutate(record)}
          >
            测试
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setEditorTarget(record)}>
            编辑
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setDeleteTarget(record)}>
            删除
          </Button>
        </div>
      ),
    },
  ];

  return (
    <div className="flex min-h-full flex-col bg-white">
      <PageHeader
        title="模型服务"
        bordered
        className="px-6 max-md:px-4"
        extra={
          <Button size="sm" onClick={() => setEditorTarget("new")}>
            <Plus size={14} />
            新建模型服务
          </Button>
        }
      />
      <div className="flex min-h-0 flex-1 flex-col gap-3 p-6 max-md:p-4">
        <div className="flex items-center justify-end gap-2">
          <Button
            size="sm"
            variant="secondary"
            isPending={query.isFetching}
            onClick={() => void query.refetch()}
          >
            <RefreshCw size={14} />
            刷新
          </Button>
          <span className="text-xs text-black/45">共 {query.data?.length ?? 0} 个模型服务</span>
        </div>
        {query.isError ? (
          <Alert>
            <span>模型服务加载失败：{query.error.message}</span>
            <Button size="sm" variant="ghost" onClick={() => void query.refetch()}>
              重试
            </Button>
          </Alert>
        ) : null}
        <Table
          columns={columns}
          dataSource={query.data ?? []}
          rowKey="id"
          loading={query.isPending}
          bordered
          scroll={{ x: 1260 }}
          emptyText="暂无模型服务，点击右上角「新建模型服务」开始"
          pagination={false}
        />
      </div>
      {editorTarget ? (
        <ProviderEditorModal
          key={editingProvider?.id ?? "new"}
          open
          provider={editingProvider}
          saving={saveMutation.isPending}
          onClose={() => setEditorTarget(null)}
          onSubmit={(payload) => saveMutation.mutate(payload)}
        />
      ) : null}
      <ConfirmModal
        open={Boolean(deleteTarget)}
        title="删除模型服务"
        description={`确认删除模型服务「${deleteTarget?.name ?? ""}」？`}
        pending={deleteMutation.isPending}
        onCancel={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (deleteTarget) deleteMutation.mutate(deleteTarget);
        }}
      />
    </div>
  );
}
