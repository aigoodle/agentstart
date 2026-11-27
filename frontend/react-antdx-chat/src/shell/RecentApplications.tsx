import { useApplications } from "../platform/applications";
import { useApplicationState } from "../platform/application-state";
import { useWorkspaceNavigation } from "../platform/navigation";
export default function RecentApplications({
    onNavigate,
}: {
    onNavigate?: () => void;
}) {
    const { recent } = useApplicationState();
    const applications = useApplications();
    const { navigate, location } = useWorkspaceNavigation();
    const items = recent
        .map((id) => applications.find((item) => item.id === id))
        .filter((item) => !!item)
        .slice(0, 4);
    if (!items.length) return null;
    return (
        <div className="mt-5">
            <div className="workspace-recent-heading">
                <span>最近应用</span>
            </div>
            <div className="workspace-recent">
                {items.map((item) => (
                    <button
                        key={item.id}
                        title={item.label}
                        className={
                            location.path === item.path ? "is-current" : ""
                        }
                        onClick={() => {
                            navigate(item.id);
                            onNavigate?.();
                        }}
                    >
                        {item.icon}
                        <span>{item.label}</span>
                    </button>
                ))}
            </div>
        </div>
    );
}
