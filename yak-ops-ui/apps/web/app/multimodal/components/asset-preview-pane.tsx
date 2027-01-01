import { useQuery } from "@tanstack/react-query";
import { Button, Empty, Spinner } from "@yak-ops/yak-ui";
import { useEffect, useState } from "react";

import { assetPreviewKind } from "@/service/multimodal/format";
import { downloadAsset, type AssetVO } from "@/service/multimodal";

const MAX_TEXT_PREVIEW_BYTES = 2 * 1024 * 1024;
const MAX_TEXT_PREVIEW_CHARS = 50_000;

export function AssetPreviewPane({
  asset,
  scope,
  enabled,
}: {
  asset: AssetVO;
  scope: string;
  enabled: boolean;
}) {
  const kind = assetPreviewKind(asset.modality, asset.extension, asset.mimeType);
  const query = useQuery({
    queryKey: ["multimodal", scope, "asset-preview", asset.id, asset.currentVersionId],
    queryFn: ({ signal }) => downloadAsset(asset.id, signal),
    enabled: enabled && Boolean(scope) && kind !== "none",
    staleTime: 60_000,
    gcTime: 60_000,
  });
  const [url, setUrl] = useState<string>();
  const [text, setText] = useState<string>();
  const [textTruncated, setTextTruncated] = useState(false);
  const [textError, setTextError] = useState<string>();
  const [textVersion, setTextVersion] = useState(0);

  useEffect(() => {
    if (!query.data) {
      setUrl(undefined);
      return;
    }
    const nextUrl = URL.createObjectURL(query.data);
    setUrl(nextUrl);
    return () => URL.revokeObjectURL(nextUrl);
  }, [query.data]);

  useEffect(() => {
    if (kind !== "text" || !query.data) {
      setText(undefined);
      setTextTruncated(false);
      setTextError(undefined);
      return;
    }
    if (query.data.size > MAX_TEXT_PREVIEW_BYTES) {
      setText("文件超过 2 MB，请下载原文件查看。");
      setTextTruncated(false);
      setTextError(undefined);
      return;
    }
    let cancelled = false;
    setTextError(undefined);
    void query.data
      .text()
      .then((value) => {
        if (cancelled) return;
        setText(value.slice(0, MAX_TEXT_PREVIEW_CHARS));
        setTextTruncated(value.length > MAX_TEXT_PREVIEW_CHARS);
      })
      .catch((error: unknown) => {
        if (cancelled) return;
        setText(undefined);
        setTextError(error instanceof Error ? error.message : "读取文本内容失败");
      });
    return () => {
      cancelled = true;
    };
  }, [kind, query.data, textVersion]);

  if (kind === "none") {
    return (
      <Empty description="当前格式暂不支持浏览器内预览，请下载原文件，或查看分块与产物信息" />
    );
  }
  if (query.isPending) {
    return (
      <div className="flex justify-center py-10">
        <Spinner label="加载原文件预览" />
      </div>
    );
  }
  if (query.isError) {
    return (
      <Empty
        title="原文件预览加载失败"
        description={query.error.message}
        action={
          <Button size="sm" variant="secondary" onClick={() => void query.refetch()}>
            重新加载
          </Button>
        }
      />
    );
  }
  if (!url) return null;

  if (kind === "image") {
    return (
      <div className="flex max-h-[480px] justify-center overflow-auto rounded border border-black/10 bg-black/[0.02] p-2">
        <img
          src={url}
          alt={asset.name}
          className="max-h-[460px] max-w-full object-contain"
        />
      </div>
    );
  }
  if (kind === "audio") {
    return (
      <div className="space-y-2 rounded border border-black/10 p-3">
        <audio controls src={url} className="w-full" />
        <p className="text-xs text-black/45">若浏览器不支持该音频编码，请下载原文件播放。</p>
      </div>
    );
  }
  if (kind === "video") {
    return (
      <div className="space-y-2">
        <video controls src={url} className="max-h-[460px] w-full rounded bg-black" />
        <p className="text-xs text-black/45">若浏览器不支持该视频编码，请下载原文件播放。</p>
      </div>
    );
  }
  if (kind === "pdf") {
    return (
      <iframe
        title={asset.name}
        src={url}
        className="h-[520px] w-full rounded border border-black/10"
      />
    );
  }
  return (
    <div className="space-y-2">
      {textError ? (
        <Empty
          title="文本内容读取失败"
          description={textError}
          action={
            <Button
              size="sm"
              variant="secondary"
              onClick={() => setTextVersion((version) => version + 1)}
            >
              重试
            </Button>
          }
        />
      ) : text === undefined ? (
        <div className="flex items-center gap-2 py-6 text-xs text-black/45">
          <Spinner label="读取文本内容" />
          读取文本内容…
        </div>
      ) : (
        <pre className="max-h-[480px] overflow-auto whitespace-pre-wrap break-words rounded border border-black/10 bg-black/[0.02] p-3 text-xs leading-5">
          {text || "（空文件）"}
        </pre>
      )}
      {textTruncated ? (
        <p className="text-xs text-black/45">
          内容过长，仅展示前 {MAX_TEXT_PREVIEW_CHARS.toLocaleString()} 个字符，完整内容请下载原文件查看。
        </p>
      ) : null}
    </div>
  );
}
