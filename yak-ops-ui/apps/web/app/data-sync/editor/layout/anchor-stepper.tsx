import { useEffect, useRef, useState, type RefObject } from "react";
import { resolveAnchorId } from "./anchor-state";

export interface EditorAnchorItem {
  id: string;
  label: string;
}

interface EditorAnchorStepperProps {
  items: EditorAnchorItem[];
  scrollRootRef?: RefObject<HTMLElement | null>;
  onActiveIdChange?: (id: string) => void;
}

const STEP_HEIGHT = 64;
const ACTIVATION_OFFSET = 24;

function isScrollRootAtBottom(root?: HTMLElement | null) {
  if (root) {
    if (root.scrollHeight <= root.clientHeight + 2) return false;
    return root.scrollTop + root.clientHeight >= root.scrollHeight - 2;
  }

  if (document.documentElement.scrollHeight <= window.innerHeight + 2) return false;
  return window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 2;
}

function isScrollRootScrollable(root?: HTMLElement | null) {
  if (root) return root.scrollHeight > root.clientHeight + 2;
  return document.documentElement.scrollHeight > window.innerHeight + 2;
}

export function EditorAnchorStepper({
  items,
  scrollRootRef,
  onActiveIdChange,
}: EditorAnchorStepperProps) {
  const [activeId, setActiveId] = useState(items[0]?.id ?? "");
  const userScrolled = useRef(false);

  useEffect(() => {
    const scrollRoot = scrollRootRef?.current;
    const scrollTarget = scrollRoot ?? window;
    let frame: number | undefined;
    const applyActive = (nextId: string) => {
      setActiveId(nextId);
      onActiveIdChange?.(nextId);
    };

    const updateActive = () => {
      const rootTop = scrollRoot?.getBoundingClientRect().top ?? 0;
      const sections = items
        .map((item) => {
          const section = document.getElementById(item.id);
          return section ? { id: item.id, top: section.getBoundingClientRect().top } : null;
        })
        .filter((section): section is { id: string; top: number } => section !== null);
      applyActive(
        resolveAnchorId(sections, rootTop + ACTIVATION_OFFSET, {
          userScrolled: userScrolled.current,
          scrollable: isScrollRootScrollable(scrollRoot),
          atBottom: isScrollRootAtBottom(scrollRoot),
        }),
      );
    };

    const scheduleUpdate = () => {
      if (frame !== undefined) return;
      frame = window.requestAnimationFrame(() => {
        frame = undefined;
        updateActive();
      });
    };

    const handleScroll = () => {
      userScrolled.current = true;
      scheduleUpdate();
    };

    scheduleUpdate();
    scrollTarget.addEventListener("scroll", handleScroll, { passive: true });
    window.addEventListener("resize", scheduleUpdate);

    const resizeObserver =
      typeof ResizeObserver !== "undefined" ? new ResizeObserver(scheduleUpdate) : null;
    if (resizeObserver) {
      const observed = scrollRoot ?? document.documentElement;
      resizeObserver.observe(observed);
      for (const item of items) {
        const section = document.getElementById(item.id);
        if (section) resizeObserver.observe(section);
      }
    }

    return () => {
      if (frame !== undefined) window.cancelAnimationFrame(frame);
      scrollTarget.removeEventListener("scroll", handleScroll);
      window.removeEventListener("resize", scheduleUpdate);
      resizeObserver?.disconnect();
    };
  }, [items, onActiveIdChange, scrollRootRef]);

  const scrollToSection = (id: string) => {
    const section = document.getElementById(id);

    if (!section) {
      return;
    }

    userScrolled.current = true;
    setActiveId(id);
    onActiveIdChange?.(id);

    section.scrollIntoView({
      behavior: "smooth",
      block: "start",
    });
  };

  return (
    <nav aria-label="任务配置导航" className="w-[150px]">
      <ol className="m-0 list-none p-0">
        {items.map((item, index) => {
          const active = item.id === activeId;
          const last = index === items.length - 1;

          return (
            <li
              key={item.id}
              className="relative"
              style={{
                minHeight: last ? 24 : STEP_HEIGHT,
              }}
            >
              {!last && (
                <span
                  aria-hidden="true"
                  className="
                    absolute
                    left-[3.5px]
                    top-[28px]
                    bottom-[12px]
                    w-px
                    bg-[#E5E7EB]
                  "
                />
              )}

              <button
                type="button"
                aria-current={active ? "step" : undefined}
                onClick={() => scrollToSection(item.id)}
                className="
                  group
                  relative
                  flex
                  min-h-6
                  w-full
                  cursor-pointer
                  items-center
                  gap-4
                  border-0
                  bg-transparent
                  p-0
                  text-left
                "
              >
                <span
                  aria-hidden="true"
                  className={[
                    "relative",
                    "z-10",
                    "size-2",
                    "shrink-0",
                    "rounded-full",
                    active ? "bg-[#155EEF]" : "bg-[#8B9098]",
                  ].join(" ")}
                />

                <span
                  className={[
                    "min-w-0",
                    "flex-1",
                    "text-sm",
                    "font-normal",
                    "leading-6",
                    "break-words",
                    "transition-colors",
                    active ? "text-[#155EEF]" : "text-[#8B9098] group-hover:text-[#4E5969]",
                  ].join(" ")}
                >
                  {item.label}
                </span>
              </button>
            </li>
          );
        })}
      </ol>
    </nav>
  );
}

export default EditorAnchorStepper;
