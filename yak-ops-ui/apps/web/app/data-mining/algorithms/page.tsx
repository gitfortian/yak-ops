import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router-dom";

import { listMiningAlgorithms } from "@/service/data-mining";
import { requireActiveProjectCode } from "@/service/workspace/project-scope";

export function DataMiningAlgorithmsPage() {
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
    <div className="flex h-full flex-col overflow-auto p-6">
      <div className="mb-4 flex items-center justify-between">
        <div>
          <h1 className="text-lg font-semibold">数据挖掘算法</h1>
          <p className="mt-1 text-xs text-[var(--yak-components-muted-text)]">
            选择预装算法，通过界面配置输入表、字段、参数与输出表即可运行分析任务。
          </p>
        </div>
        <Link
          className="rounded-sm border border-[var(--yak-components-control-border)] px-3 py-1.5 text-xs hover:border-[var(--yak-color-primary)]"
          to="/data-mining/tasks"
        >
          任务列表
        </Link>
      </div>
      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
        {(query.data ?? []).map((algorithm) => (
          <div
            key={algorithm.code}
            className="flex flex-col rounded-sm border border-[var(--yak-components-panel-border)] bg-[var(--yak-components-panel-bg)] p-4"
          >
            <div className="flex items-start justify-between gap-2">
              <div>
                <div className="text-sm font-semibold">{algorithm.name}</div>
                <div className="mt-0.5 text-[11px] text-[var(--yak-components-muted-text)]">
                  {algorithm.code} · {algorithm.category}
                </div>
              </div>
              <Link
                className="rounded-sm bg-[var(--yak-color-primary)] px-2.5 py-1 text-xs text-white"
                to={`/data-mining/tasks/new?algorithm=${encodeURIComponent(algorithm.code)}`}
              >
                新建任务
              </Link>
            </div>
            <p className="mt-3 text-xs leading-5 text-[var(--yak-components-panel-text)]">
              {algorithm.description}
            </p>
            <div className="mt-3 text-[11px] text-[var(--yak-components-muted-text)]">
              字段角色：{algorithm.fieldRoles.map((role) => role.label).join("、")}
            </div>
            <div className="mt-1 text-[11px] text-[var(--yak-components-muted-text)]">
              参数：
              {algorithm.params
                .map((param) => `${param.label}${param.required ? "*" : ""}`)
                .join("、")}
            </div>
            <div className="mt-2 text-[11px] text-[var(--yak-components-muted-text)]">
              输出数据集：{algorithm.outputs.map((output) => output.dataset).join("、")}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}
