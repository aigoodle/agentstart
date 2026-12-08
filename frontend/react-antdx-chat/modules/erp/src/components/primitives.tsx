import type { ReactNode } from "react";
import type { Tone } from "../types";

const colors: Record<Tone, string> = {
    cyan: "bg-cyan-500/10 text-cyan-700 dark:text-cyan-300",
    amber: "bg-amber-500/10 text-amber-700 dark:text-amber-300",
    green: "bg-emerald-500/10 text-emerald-700 dark:text-emerald-300",
    slate: "bg-slate-500/10 text-slate-500 dark:text-slate-300",
    red: "bg-rose-500/10 text-rose-700 dark:text-rose-300",
};
export function Status({
    children,
    tone = "cyan",
}: {
    children: ReactNode;
    tone?: Tone;
}) {
    return (
        <span
            className={`inline-flex items-center gap-1.5 whitespace-nowrap rounded-md px-2 py-1 text-[11px] font-medium ${colors[tone]}`}
        >
            <span className="h-1 w-1 rounded-full bg-current" />
            {children}
        </span>
    );
}
