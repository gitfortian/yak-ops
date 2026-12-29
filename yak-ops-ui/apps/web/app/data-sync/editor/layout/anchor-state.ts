export interface AnchorSection {
  id: string;
  top: number;
}

export function resolveAnchorId(
  sections: AnchorSection[],
  activationLine: number,
  options: { userScrolled: boolean; scrollable: boolean; atBottom: boolean },
): string {
  if (!sections.length) return "";
  if (options.userScrolled && options.scrollable && options.atBottom) {
    return sections[sections.length - 1].id;
  }
  let active = sections[0].id;
  for (const section of sections) {
    if (section.top <= activationLine) active = section.id;
    else break;
  }
  return active;
}

export function agentTabForAnchor(anchorId: string): string {
  switch (anchorId) {
    case "source":
      return "source";
    case "target":
      return "sink";
    case "field-mapping":
      return "transform";
    default:
      return "basic";
  }
}
