export function resolveEditorRedirect({
  id,
  hasDraft,
  createdTaskId,
}: {
  id?: string;
  hasDraft: boolean;
  createdTaskId?: string;
}): string | undefined {
  if (id || hasDraft) return undefined;
  if (createdTaskId) return `/data-sync/${encodeURIComponent(createdTaskId)}/edit`;
  return "/data-sync?create=1";
}
