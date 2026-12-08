import { useEffect, useState } from 'react';
import { createProject, restoreProject, uid } from './model';
import type { DramaProject } from './model';
const KEY = 'agentstart.short-drama.v1';
interface Library {
    projects: DramaProject[];
    activeId: string;
}
function load(): { library: Library; recovery: string | null } {
    let raw: string | null = null;
    try {
        raw = localStorage.getItem(KEY);
        if (raw) {
            const data = JSON.parse(raw);
            if (!Array.isArray(data.projects) || !data.projects.length || data.projects.length > 20)
                throw Error('项目库格式错误');
            const projects = data.projects.map(restoreProject) as DramaProject[];
            if (new Set(projects.map((p) => p.id)).size !== projects.length) throw Error('重复的项目 ID');
            return {
                library: {
                    projects,
                    activeId: projects.some((p) => p.id === data.activeId) ? data.activeId : projects[0].id,
                },
                recovery: null,
            };
        }
    } catch {
        const p = createProject(true);
        return { library: { projects: [p], activeId: p.id }, recovery: raw ?? '' };
    }
    const p = createProject(true);
    return { library: { projects: [p], activeId: p.id }, recovery: null };
}
export function useStudio() {
    const [initial] = useState(load);
    const [library, setLibrary] = useState(initial.library);
    const [recovery, setRecovery] = useState(initial.recovery);
    const [past, setPast] = useState<Library[]>([]);
    const [future, setFuture] = useState<Library[]>([]);
    const [saveError, setSaveError] = useState('');
    const [savedAt, setSavedAt] = useState('');
    const [saving, setSaving] = useState(true);
    useEffect(() => {
        if (recovery !== null) return;
        const timer = setTimeout(() => {
            try {
                localStorage.setItem(KEY, JSON.stringify(library));
                setSaveError('');
                setSavedAt(new Date().toLocaleTimeString('zh-CN', { hour12: false }));
            } catch {
                setSaveError('浏览器空间不足或存储不可用，请下载 JSON 备份。');
            }
            setSaving(false);
        }, 500);
        return () => clearTimeout(timer);
    }, [library, recovery]);
    // Persist at the edit boundary so reload/navigation cannot outrun a delayed effect.
    const writeNow = (next: Library) => {
        if (recovery !== null) return;
        try {
            localStorage.setItem(KEY, JSON.stringify(next));
            setSaveError('');
        } catch {
            setSaveError('浏览器空间不足或存储不可用，请下载 JSON 备份。');
        }
    };
    const commit = (next: Library) => {
        setPast((p) => [...p.slice(-29), library]);
        setFuture([]);
        setSaving(true);
        writeNow(next);
        setLibrary(next);
    };
    const project = library.projects.find((p) => p.id === library.activeId)!;
    const update = (next: DramaProject) =>
        commit({ ...library, projects: library.projects.map((p) => (p.id === project.id ? next : p)) });
    const add = (p: DramaProject) => {
        if (library.projects.length >= 20) throw Error('最多保存 20 个项目，请先备份并删除不再使用的项目。');
        const next = { ...p, id: uid() };
        commit({ projects: [...library.projects, next], activeId: next.id });
    };
    return {
        project,
        projects: library.projects,
        update,
        add,
        recovery,
        saveError,
        savedAt,
        saving,
        resumeSaving: () => {
            setRecovery(null);
            setSaving(true);
        },
        select: (id: string) => {
            const next = { ...library, activeId: id };
            writeNow(next);
            setLibrary(next);
            setSaving(true);
        },
        remove: () => {
            const projects = library.projects.filter((p) => p.id !== project.id);
            if (!projects.length) projects.push(createProject());
            commit({ projects, activeId: projects[0].id });
        },
        undo: () => {
            if (!past.length) return;
            setFuture((f) => [library, ...f]);
            writeNow(past[past.length - 1]);
            setLibrary(past[past.length - 1]);
            setPast(past.slice(0, -1));
            setSaving(true);
        },
        redo: () => {
            if (!future.length) return;
            setPast((p) => [...p.slice(-29), library]);
            writeNow(future[0]);
            setLibrary(future[0]);
            setFuture(future.slice(1));
            setSaving(true);
        },
        canUndo: past.length > 0,
        canRedo: future.length > 0,
    };
}
