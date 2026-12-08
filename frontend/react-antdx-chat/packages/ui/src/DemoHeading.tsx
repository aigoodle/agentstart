import type { ReactNode } from "react";
import { subtle } from "./demo-styles";
export default function DemoHeading({
    title,
    description,
    category,
    actions,
}: {
    title: string;
    description: string;
    category: string;
    actions?: ReactNode;
}) {
    return (
        <div className="business-heading mb-6 flex flex-wrap items-start justify-between gap-4">
            <div>
                <p className={`mb-2 text-[11px] ${subtle}`}>
                    应用工作空间 / {category}
                </p>
                <h1 className="text-2xl font-semibold tracking-tight">
                    {title}
                </h1>
                <p className={`mt-2 text-xs leading-6 ${subtle}`}>
                    {description}
                </p>
            </div>
            <div className="flex items-center gap-3">
                <span className="rounded-md bg-amber-500/10 px-2 py-1 text-[10px] text-amber-700 dark:text-amber-300">
                    交互演示
                </span>
                {actions}
            </div>
        </div>
    );
}
