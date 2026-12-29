const DATA_SYNC_TASK_EDIT = /^\/data-sync\/[1-9][0-9]*\/edit$/;

export function isAllowedPlanRoute(route: string, pageAssistant = false): boolean {
  const value = route.trim();
  if (!value || !value.startsWith("/") || value.startsWith("//")) return false;
  if (
    value.includes("\\") ||
    Array.from(value).some((char) => {
      const code = char.charCodeAt(0);
      return code < 32 || code === 127;
    })
  ) {
    return false;
  }
  if (pageAssistant) return DATA_SYNC_TASK_EDIT.test(value);
  if (value === "/data-sync" || value === "/data-sync?create=1") return true;
  if (/^\/data-sync\/[1-9][0-9]*\/(edit|detail)$/.test(value)) return true;
  if (value === "/kimball/models/positive") return true;
  return /^\/kimball\/models\/positive\?modelId=[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(value);
}
