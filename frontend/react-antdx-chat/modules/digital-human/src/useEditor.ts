import { getOperation } from '@agentstart/sdk/operation-history';
import { useEffect, useRef, useState } from 'react';
import { createProject, editProject, restoreProject, undoProject, redoProject, projectDuration, subtitleStyles } from './model';
import type { DigitalHumanProject, ProjectHistory } from './model';
import { templates } from './catalog';
const key = 'agentstart.digital-human.v1';
export function templateProject(id: string): DigitalHumanProject {
    const template = templates.find(item => item.id === id) ?? templates[0];
    const style = subtitleStyles.find(style => style.id === template.style) ?? subtitleStyles[0];
    return { ...createProject(), title: template.name, actorId: template.actorId, script: template.script,
        subtitle: { ...createProject().subtitle, ...style } };
}
export function useEditor(preset: string | null, input?: URLSearchParams) {
    const [history, setHistory] = useState<ProjectHistory>(() => {
        let present = createProject();
        try { present = preset ? templateProject(preset) : restoreProject(JSON.parse(localStorage.getItem(key) ?? 'null')); } catch { /* A missing or outdated local draft starts a new project. */ }
        const record = getOperation(input?.get('record'));
        if (record?.moduleId === 'digital-human' && record.pageId === 'digital-human' && record.resumable && record.snapshot?.project) { try { present = restoreProject(record.snapshot.project); } catch { /* Fall back to a validated local draft. */ } }
        if (!record && input?.has('script')) {
            present.script = input.get('script') ?? '';
            const ratio = input.get('ratio');
            if (ratio === '9:16' || ratio === '16:9' || ratio === '1:1') present.ratio = ratio;
        }
        return { past: [], present, future: [] };
    });
    const [saveStatus, setSaveStatus] = useState('本地草稿');
    const [playing, setPlaying] = useState(false);
    const [playhead, setPlayhead] = useState(0);
    const playFrom = useRef(0);
    const project = history.present;
    const duration = projectDuration(project);
    const position = Math.min(playhead, duration);
    useEffect(() => {
        const timer = window.setTimeout(() => {
            try { localStorage.setItem(key, JSON.stringify(project)); setSaveStatus('草稿已保存'); }
            catch { setSaveStatus('草稿未能保存，请导出方案备份'); }
        }, 400);
        return () => window.clearTimeout(timer);
    }, [project]);
    useEffect(() => {
        if (!playing) return;
        const start = performance.now() - playFrom.current * 1000;
        const timer = window.setInterval(() => {
            const next = Math.min(duration, (performance.now() - start) / 1000);
            setPlayhead(next);
            if (next >= duration) setPlaying(false);
        }, 80);
        return () => { window.clearInterval(timer); window.speechSynthesis?.cancel(); };
    }, [playing, duration]);
    const stop = () => { setPlaying(false); window.speechSynthesis?.cancel(); };
    const replace = (next: DigitalHumanProject) => { stop(); setPlayhead(0); setHistory(h => editProject(h, next)); };
    const update = (patch: Partial<DigitalHumanProject>) => { stop(); setPlayhead(0); setHistory(h => editProject(h, { ...h.present, ...patch })); };
    const seek = (time: number) => { stop(); setPlayhead(Math.max(0, Math.min(time, duration))); };
    const togglePlay = () => {
        if (playing) { stop(); return; }
        if (!duration) return;
        const from = position >= duration ? 0 : position;
        playFrom.current = from;
        setPlayhead(from);
        setPlaying(true);
    };
    return { project, history, update, replace, saveStatus, playing, position, duration, seek, togglePlay, stop,
        undo: () => { stop(); setPlayhead(0); setHistory(undoProject); },
        redo: () => { stop(); setPlayhead(0); setHistory(redoProject); } };
}
