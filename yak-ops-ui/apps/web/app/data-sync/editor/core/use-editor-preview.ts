import { useState } from "react";
import { toast } from "@yak-ops/yak-ui";
import { copyTextToClipboard } from "@/utils/clipboard";
import {
  preflightNativeTask,
  previewNativeTask,
  type NativeTaskWrite,
} from "@/service/data-sync/native-definition";
import type { DataSyncPreflight } from "@/service/data-sync/types";

export function useEditorPreview() {
  const [previewing, setPreviewing] = useState(false);
  const [previewYaml, setPreviewYaml] = useState<string>();
  const [previewPreflight, setPreviewPreflight] = useState<DataSyncPreflight>();
  const preview = async (value: NativeTaskWrite) => {
    setPreviewing(true);
    try {
      const [yaml, preflight] = await Promise.all([
        previewNativeTask(value),
        preflightNativeTask(value),
      ]);
      setPreviewYaml(yaml);
      setPreviewPreflight(preflight);
    } finally {
      setPreviewing(false);
    }
  };
  const copyPreviewYaml = async () => {
    if (!previewYaml) return;
    try {
      await copyTextToClipboard(previewYaml);
      toast.success("YAML 已复制");
    } catch {
      toast.error("复制失败");
    }
  };

  return {
    preview,
    previewing,
    previewYaml,
    previewPreflight,
    setPreviewYaml,
    copyPreviewYaml,
  };
}
