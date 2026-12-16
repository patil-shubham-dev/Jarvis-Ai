"use client";

import { usePathname } from "next/navigation";
import Link from "next/link";
import { MessageSquare, Database, ListChecks, Settings } from "lucide-react";
import { cn } from "@/lib/utils";

const navItems = [
  { href: "/", label: "Chat", icon: MessageSquare },
  { href: "/memory", label: "Memory", icon: Database },
  { href: "/timeline", label: "Timeline", icon: ListChecks },
  { href: "/settings", label: "Settings", icon: Settings },
];

export function Navigation() {
  const pathname = usePathname();

  return (
    <nav
      aria-label="Primary"
      className="fixed bottom-4 left-1/2 z-50 -translate-x-1/2"
    >
      <div className="flex items-center gap-0.5 rounded-[12px] border border-line bg-raised px-1 py-1 shadow-[0_2px_12px_rgba(32,29,24,0.08)] sm:gap-1 sm:px-1.5">
        {navItems.map((item) => {
          const Icon = item.icon;
          const isActive = pathname === item.href;
          return (
            <Link
              key={item.href}
              href={item.href}
              aria-label={item.label}
              aria-current={isActive ? "page" : undefined}
              className={cn(
                "relative flex min-h-12 items-center gap-1.5 rounded-[7px] px-2.5 text-[11px] font-medium transition-colors sm:gap-2 sm:px-4 sm:text-[13px]",
                isActive
                  ? "bg-card text-ink"
                  : "text-sub hover:bg-surface hover:text-ink"
              )}
            >
              <Icon className="h-4 w-4 flex-shrink-0" aria-hidden="true" />
              <span>{item.label}</span>
              {isActive && (
                <span
                  className="absolute bottom-1 left-1/2 h-0.5 w-3 -translate-x-1/2 rounded-full bg-accent"
                  aria-hidden="true"
                />
              )}
            </Link>
          );
        })}
      </div>
    </nav>
  );
}
