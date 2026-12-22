import { useEffect, useState } from 'react';
import { defaultSpeaker, speakers } from './model';
import { loadVideoModels, speechOptions, type Entry, type ModelCatalog } from './videoModels';

export function useVideoModels(entry: Entry, id: string, speaker: string, open: boolean) {
    const [catalog, setCatalog] = useState<ModelCatalog>();
    const [status, setStatus] = useState('正在读取视频模型…');
    useEffect(() => {
        const controller = new AbortController();
        loadVideoModels(controller.signal).then(value => {
            if (controller.signal.aborted) return;
            setCatalog(value);
            setStatus('');
        }).catch(() => {
            if (!controller.signal.aborted) setStatus('无法核对模型能力，请检查网络后重新打开。');
        });
        return () => controller.abort();
    }, [open]);
    const options = speechOptions(catalog, entry, id, speaker);
    const smart = speechOptions(catalog, entry, id, defaultSpeaker);
    const fixed = speechOptions(catalog, entry, id, options.voices?.[0] || speakers[0].id);
    return { ...options, issue: status || options.issue, smartIssue: status || smart.issue, fixedIssue: status || fixed.issue };
}
