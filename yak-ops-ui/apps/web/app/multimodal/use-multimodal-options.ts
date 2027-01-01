import { useQuery } from "@tanstack/react-query";
import { useMemo } from "react";

import { listDataSources } from "@/service/datasource";
import { listDatasets, listProviders } from "@/service/multimodal";

export function useDorisDataSources(scope: string) {
  const query = useQuery({
    queryKey: ["multimodal", scope, "options", "doris-datasources"],
    queryFn: ({ signal }) => listDataSources({ pageNo: 1, pageSize: 200, dbType: "DORIS" }, signal),
    enabled: Boolean(scope),
    staleTime: 60_000,
  });
  const options = useMemo(
    () =>
      (query.data?.totalList ?? [])
        .filter((item) => item.dbType === "DORIS")
        .map((item) => ({
          id: Number(item.id),
          name: item.name || `数据源 #${item.id}`,
        }))
        .filter((item) => Number.isSafeInteger(item.id) && item.id > 0),
    [query.data],
  );
  return { query, options };
}

export function useMultimodalProviders(scope: string) {
  const query = useQuery({
    queryKey: ["multimodal", scope, "providers"],
    queryFn: ({ signal }) => listProviders(signal),
    enabled: Boolean(scope),
    staleTime: 30_000,
  });
  return { query, providers: query.data ?? [] };
}

export function useMultimodalDatasets(scope: string, enabled = true) {
  const query = useQuery({
    queryKey: ["multimodal", scope, "datasets", "options"],
    queryFn: ({ signal }) => listDatasets({ pageNo: 1, pageSize: 200 }, signal),
    enabled: Boolean(scope) && enabled,
    staleTime: 30_000,
  });
  return { query, datasets: query.data?.totalList ?? [] };
}
