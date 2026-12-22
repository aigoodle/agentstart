import { useState } from 'react';
import { Dropdown } from 'antd';
import { CloseOutlined } from '@ant-design/icons';
import { closeApplications, useApplicationState } from '@agentstart/sdk/application-state';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { useWorkspaceRuntime } from './registry';

export default function OpenApplications({ onNavigate, onOverlayChange }: {
    onNavigate?: () => void;
    onOverlayChange?: (open: boolean) => void;
}) {
    const { workspaceRegistry } = useWorkspaceRuntime();
    const { opened } = useApplicationState();
    const { navigate, location } = useWorkspaceNavigation();
    const [openGroup, setOpenGroup] = useState<string | null>(null);
    const groups = workspaceRegistry.applicationGroups.flatMap(group => {
        const visits = opened.filter(entry => group.pages.some(page => page.id === entry.id));
        return visits.length ? [{ ...group, last: visits[visits.length - 1] }] : [];
    }).sort((a, b) => opened.findIndex(item => a.pages.some(page => page.id === item.id)) - opened.findIndex(item => b.pages.some(page => page.id === item.id)));
    const closeMenu = () => {
        setOpenGroup(null);
        onOverlayChange?.(false);
    };
    if (!groups.length) return null;
    return <nav className="workspace-rail-apps" aria-label="已打开应用">
        {groups.map((group, index) => {
            const current = group.pages.some(page => page.path === location.path);
            const defaultFunction = group.functions[0];
            const samePath = group.functions.filter(item => group.pages.find(page => page.id === item.pageId)?.path === location.path);
            const selectedFunction = samePath.find(item => Object.keys(item.search ?? {}).length > 0 && Object.entries(item.search ?? {}).every(([key, value]) => location.search.get(key) === value)) ?? samePath.find(item => !Object.keys(item.search ?? {}).length);
            return <Dropdown key={group.id}
                trigger={['hover']}
                placement="bottomLeft"
                align={{ points: ['tl', 'tr'], offset: [8, 0] }}
                mouseEnterDelay={0.1}
                mouseLeaveDelay={0.15}
                open={openGroup === group.id}
                onOpenChange={value => {
                    setOpenGroup(value ? group.id : null);
                    onOverlayChange?.(value);
                }}
                getPopupContainer={trigger => trigger.closest<HTMLElement>('.workspace-sidebar') ?? document.body}
                classNames={{ root: "workspace-app-popup" }}
                menu={{
                    'aria-label': `${group.label}功能`,
                    selectedKeys: current && selectedFunction ? [selectedFunction.id] : [],
                    items: [
                        { key: '__heading', label: group.label, disabled: true, className: 'workspace-app-popup-heading' },
                        { type: 'divider' },
                        ...group.functions.map(item => ({ key: item.id, label: item.label })),
                        { type: 'divider' },
                        { key: '__close', label: '关闭应用', icon: <CloseOutlined />, danger: true },
                    ],
                    onClick: ({ key }) => {
                        closeMenu();
                        if (key === '__close') {
                            closeApplications(group.pages.map(page => page.id));
                            if (current) {
                                const next = groups[index + 1] ?? groups[index - 1];
                                navigate(next?.last.id ?? 'home', next?.last.search);
                                onNavigate?.();
                            }
                            return;
                        }
                        const item = group.functions.find(item => item.id === key);
                        if (!item) return;
                        navigate(item.pageId, item.search ?? {});
                        onNavigate?.();
                    },
                }}>
                <button className={`workspace-rail-button ${current ? 'is-active' : ''}`}
                    aria-label={group.label} aria-haspopup="menu" aria-expanded={openGroup === group.id}
                    aria-current={current ? 'true' : undefined}
                    onClick={() => {
                        closeMenu();
                        navigate(defaultFunction?.pageId ?? group.pages[0].id, defaultFunction?.search ?? {});
                        onNavigate?.();
                    }}
                    onKeyDown={event => {
                        if (event.key === 'ArrowRight' || event.key === 'ArrowDown') {
                            event.preventDefault();
                            setOpenGroup(group.id);
                            onOverlayChange?.(true);
                        } else if (event.key === 'Escape') {
                            closeMenu();
                        }
                    }}>
                    {group.icon}
                </button>
            </Dropdown>;
        })}
    </nav>;
}
