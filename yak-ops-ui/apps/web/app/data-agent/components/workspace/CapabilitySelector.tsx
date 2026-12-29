import { Check, ChevronDown, Layers3 } from "lucide-react";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@yak-ops/yak-ui";

import type { AgentCatalogProfile } from "@/service/data-agent/catalog";

type CapabilitySelectorProps = {
  value: string;
  profiles: AgentCatalogProfile[];
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onSelect: (value: string) => void;
};

export function CapabilitySelector({
  value,
  profiles,
  open,
  onOpenChange,
  onSelect,
}: CapabilitySelectorProps) {
  const selected = profiles.find((profile) => profile.id === value);
  return (
    <DropdownMenu open={open} onOpenChange={onOpenChange}>
      <DropdownMenuTrigger
        aria-label={"选择能力域，当前：" + (selected?.label ?? (value || "默认"))}
        className={
          "flex h-8 cursor-pointer items-center gap-1.5 rounded-full px-2.5 text-xs font-medium transition-colors hover:bg-black/[0.045] hover:text-[#20201e] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#fe2c55]/30 " +
          (open ? "bg-[#f4f4f2] text-[#20201e]" : "text-[#626262]")
        }
      >
        <Layers3 size={13} strokeWidth={1.8} />
        <span>{selected?.label ?? "默认能力"}</span>
        <ChevronDown
          size={13}
          className={"transition-transform duration-150 " + (open ? "rotate-180" : "")}
        />
      </DropdownMenuTrigger>

      <DropdownMenuContent
        side="bottom"
        align="end"
        sideOffset={8}
        className="w-72 rounded-[14px] border border-[#e8e8e5] bg-white p-1.5 text-[#20201e] shadow-[0_10px_30px_rgba(0,0,0,0.12)]"
      >
        {profiles.map((profile, index) => {
          const active = profile.id === value;
          return (
            <div key={profile.id}>
              {profile.builtin && index > 0 && !profiles[index - 1]?.builtin ? (
                <DropdownMenuSeparator className="my-1 bg-[#eeeeec]" />
              ) : null}
              <DropdownMenuItem
                role="menuitemradio"
                aria-checked={active}
                className="min-h-[52px] cursor-pointer items-start justify-between gap-3 rounded-[10px] px-3 py-2 data-[highlighted]:bg-[#f5f5f3]"
                onClick={() => onSelect(profile.id)}
              >
                <span className="min-w-0 flex-1">
                  <span className="block text-[13px] font-medium leading-5">
                    {profile.label}
                    {profile.default ? (
                      <span className="ml-1.5 text-[10px] font-normal text-[#999999]">推荐</span>
                    ) : null}
                  </span>
                  <span className="mt-0.5 block text-[11px] leading-4 text-[#999999]">
                    {profile.description}
                  </span>
                </span>
                {active ? <Check size={15} className="mt-0.5 shrink-0 text-[#fe2c55]" /> : null}
              </DropdownMenuItem>
            </div>
          );
        })}
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
