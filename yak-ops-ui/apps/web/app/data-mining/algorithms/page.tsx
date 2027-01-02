import { useQuery } from "@tanstack/react-query";
import { useNavigate } from "react-router-dom";
import { Badge, Button, Card, CardContent, CardHeader } from "@yak-ops/yak-ui";

import { listMiningAlgorithms } from "@/service/data-mining";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

export function DataMiningAlgorithmsPage() {
  const navigate = useNavigate();
  const projectCode = requireActiveProjectCode();
  const query = useQuery({
    queryKey: ["data-mining", projectCode, "algorithms"],
    queryFn: ({ signal }) => listMiningAlgorithms(signal),
  });

  if (query.isLoading) {
    return (
      <div className="p-6 text-sm text-[var(--yak-components-muted-text)]">加载算法目录...</div>
    );
  }
  if (query.isError) {
    return <div className="p-6 text-sm text-red-600">加载失败：{String(query.error)}</div>;
  }

  return (
    <div className="flex h-full min-h-0 flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <div>
          <h1 className="text-lg font-semibold">数据挖掘算法</h1>
          <p className="mt-1 text-xs text-[var(--yak-components-muted-text)]">
            选择预装算法，通过界面配置输入表、字段、参数与输出表即可运行分析任务。
          </p>
        </div>
        <Button size="sm" variant="secondary" onClick={() => navigate("/data-mining/tasks")}>
          任务列表
        </Button>
      </div>
      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
        {(query.data ?? []).map((algorithm) => (
          <Card key={algorithm.code} className="flex flex-col">
            <CardHeader
              title={algorithm.name}
              description={`${algorithm.code} · ${algorithm.category}`}
              extra={
                <Button
                  size="sm"
                  variant="primary"
                  onClick={() =>
                    navigate(`/data-mining/tasks/new?algorithm=${encodeURIComponent(algorithm.code)}`)
                  }
                >
                  新建任务
                </Button>
              }
            />
            <CardContent className="flex flex-1 flex-col gap-3 text-xs">
              <p className="leading-5 text-[var(--yak-components-panel-text)]">
                {algorithm.description}
              </p>
              <div className="space-y-1.5 text-[11px] text-[var(--yak-components-muted-text)]">
                <div className="flex flex-wrap items-center gap-1">
                  字段角色：
                  {algorithm.fieldRoles.map((role) => (
                    <Badge key={role.name} tone="neutral">
                      {role.label}
                      {role.required ? "*" : ""}
                    </Badge>
                  ))}
                </div>
                <div className="flex flex-wrap items-center gap-1">
                  参数：
                  {algorithm.params.map((param) => (
                    <Badge key={param.name} tone="neutral">
                      {param.label}
                      {param.required ? "*" : ""}
                    </Badge>
                  ))}
                </div>
                <div className="flex flex-wrap items-center gap-1">
                  输出数据集：
                  {algorithm.outputs.map((output) => (
                    <Badge key={output.dataset} tone="neutral">
                      {output.dataset}
                    </Badge>
                  ))}
                </div>
              </div>
            </CardContent>
          </Card>
        ))}
      </div>
    </div>
  );
}
