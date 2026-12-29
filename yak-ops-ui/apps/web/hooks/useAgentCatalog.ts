import { useEffect, useSyncExternalStore } from "react";

import {
  getAgentCatalogSnapshot,
  loadAgentCatalog,
  subscribeAgentCatalog,
  type AgentCatalog,
} from "@/service/data-agent/catalog";

export function useAgentCatalog(): AgentCatalog | null {
  const catalog = useSyncExternalStore(
    subscribeAgentCatalog,
    getAgentCatalogSnapshot,
    getAgentCatalogSnapshot,
  );
  useEffect(() => {
    void loadAgentCatalog();
  }, []);
  return catalog;
}
