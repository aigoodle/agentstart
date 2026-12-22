import { getOperation } from '@agentstart/sdk/operation-history';
import { readHostSession } from '@agentstart/client/host-session-storage';
import { useCallback, useEffect, useRef, useState } from 'react';
import { createProject, editProject, restoreProject, undoProject, redoProject, generationSeconds, isSpeaker, subtitleStyles } from './model';
import type { DigitalHumanProject, ProjectHistory } from './model';
import { templates } from './catalog';
import { useVideoModels } from './useVideoModels';
const draftKey = 'agentstart.digital-human.v1';
export function templateProject(id: string): DigitalHumanProject {
    const template = templates.find(item => item.id === id) ?? templates[0];
    const style = subtitleStyles.find(style => style.id === template.style) ?? subtitleStyles[0];
    return { ...createProject(), title: template.name, actorId: template.actorId, script: template.script,
        subtitle: { ...createProject().subtitle, ...style } };
}
export function useEditor(preset: string | null, input?: URLSearchParams) {
    const userId = readHostSession()?.user_id;
    const key = userId ? draftKey + '.' + userId : draftKey;
    const [resume] = useState(() => {
        const record = getOperation(input?.get('record'));
        return record?.moduleId === 'digital-human' && record.pageId === 'digital-human' && record.resumable ? record.snapshot : undefined;
    });
    const initialTake = typeof resume?.takeIndex === 'number' && Number.isInteger(resume.takeIndex) && resume.takeIndex > 0 ? resume.takeIndex : 0;
    const [history, setHistory] = useState<ProjectHistory>(() => {
        let present = createProject();
        try { present = preset ? templateProject(preset) : restoreProject(JSON.parse(localStorage.getItem(key) ?? 'null')); } catch { /* A missing or outdated local draft starts a new project. */ }
        if (resume?.project) {
            try {
                present = restoreProject(resume.project);
                if (typeof resume.fullScript === 'string' && resume.fullScript.length <= 2000) present.script = resume.fullScript;
            } catch { /* Fall back to a validated local draft. */ }
        }
        if (!resume && input) {
            if (input.has('script')) present.script = input.get('script') ?? '';
            const ratio = input.get('ratio');
            if (ratio === '9:16' || ratio === '16:9' || ratio === '1:1') present.ratio = ratio;
            const speaker = input.get('speaker');
            if (speaker && isSpeaker(speaker)) present.speaker = speaker;
            const videoModelId = input.get('videoModelId');
            if (videoModelId === '') delete present.videoModelId;
            if (videoModelId && /^[a-zA-Z0-9_-]{1,128}$/.test(videoModelId)) present.videoModelId = videoModelId;
        }
        return { past: [], present, future: [] };
    });
    const [saveStatus, setSaveStatus] = useState('本地草稿');
    const [playing, setPlaying] = useState(false);
    const [playhead, setPlayhead] = useState(0);
    const playFrom = useRef(0);
    const project = history.present;
    const [voiceGroup, setVoiceGroup] = useState<string | null>(null);
    const [pendingModel, setPendingModel] = useState<string>();
    const video = useVideoModels('editor', pendingModel ?? project.videoModelId ?? '', project.speaker, voiceGroup !== null);
    const duration = generationSeconds(project, video.limits.minSeconds);
    const position = Math.min(playhead, duration);
    const save = useCallback((draft: DigitalHumanProject) => {
        try { localStorage.setItem(key, JSON.stringify(draft)); setSaveStatus('草稿已保存'); }
        catch { setSaveStatus('草稿未能保存，请导出方案备份'); }
    }, [key]);
    useEffect(() => {
        const timer = window.setTimeout(() => save(project), 400);
        return () => window.clearTimeout(timer);
    }, [project, save]);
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
    return { project, history, initialTake, save, update, replace, saveStatus, playing, position, duration, seek, togglePlay, stop,
        voiceGroup, setVoiceGroup, setPendingModel, video,
        undo: () => { stop(); setPlayhead(0); setHistory(undoProject); },
        redo: () => { stop(); setPlayhead(0); setHistory(redoProject); } };
}
