import { useEffect, useState, type ReactNode } from 'react';
import { mediaFiles, normalizeArtifactFile } from '@agentstart/sdk/artifacts';
import type { MessageBlock } from '@agentstart/sdk/conversations';
import { visibleTasks, type TaskCard } from '@agentstart/sdk/task-cards';
import { FileGenerating, MediaResult, ProgressLine, StoredFileCard } from '@agentstart/ui/ArtifactMedia';
import locale from '@agentstart/sdk/locale';

function Elapsed({ start }: { start: number }) {
    const [now, setNow] = useState(Date.now);
    useEffect(() => {
        const timer = setInterval(() => setNow(Date.now()), 1000);
        return () => clearInterval(timer);
    }, []);
    const seconds = Math.floor((now - start) / 1000);
    return seconds >= 3 ? <time aria-hidden="true">{seconds}s</time> : null;
}

function mediaAnswer(text: string) {
    if (!text.trimStart().startsWith('{')) return;
    try {
        const response = JSON.parse(text);
        const answer = response.data ?? response;
        if (response.success === false || answer.success === false || answer.error) return;
        const source = answer.files ?? answer.images;
        const files = mediaFiles(source);
        if (!Array.isArray(source)) return;
        const documents = source.flatMap(item => {
            const file = normalizeArtifactFile(item);
            return file && file.kind !== 'video' && file.kind !== 'image' ? [file] : [];
        });
        if (!files.length && !documents.length) return;
        return { files, documents, text: typeof answer.text === 'string' ? answer.text : '' };
    } catch { return; }
}

const pending = { image: '正在生成图片…', video: '正在生成视频…', 'digital-human': '正在生成数字人视频…' };

type Props = {
    taskCards?: TaskCard[];
    progress?: string;
    generatingFile?: boolean;
    blocks?: MessageBlock[];
    renderBlockMedia?: boolean;
    text: string;
    streaming: boolean;
    children: (text: string) => ReactNode;
};

export default function CreationTasks({ taskCards, progress, generatingFile, blocks, renderBlockMedia, text, streaming, children }: Props) {
    const cards = visibleTasks(taskCards) ?? [];
    const answer = mediaAnswer(text);
    const body = answer?.text ?? (streaming && text === locale.noData ? '' : text);
    const active = cards.filter(card => card.status === 'RUNNING');
    const stopped = cards.filter(card => card.status !== 'RUNNING' && card.status !== 'SUCCEEDED');
    const seen = new Set<string>();
    const blockFiles = blocks?.flatMap(block => mediaFiles(block.data.files)) ?? [];
    const originals = mediaFiles(blocks?.map(block => block.data.original));
    for (const file of renderBlockMedia ? originals : [...originals, ...blockFiles]) {
        seen.add(file.artifactId);
        seen.add(file.url);
    }
    const outputs = streaming ? [] : cards.flatMap(card => card.status === 'SUCCEEDED' ? mediaFiles(card.result?.files) : []);
    const files = [...(renderBlockMedia ? blockFiles : []), ...(answer?.files ?? []), ...outputs].filter(file => {
        if (seen.has(file.artifactId) || seen.has(file.url) || body.includes(file.url)
            || body.includes('/artifacts/' + file.artifactId + '/content')) return false;
        seen.add(file.artifactId);
        seen.add(file.url);
        return true;
    });
    const documents = answer?.documents.filter(file => {
        if (seen.has(file.artifactId) || body.includes(file.url)) return false;
        seen.add(file.artifactId);
        return true;
    }) ?? [];
    const waiting = streaming && !generatingFile && !documents.length && !active.length && !stopped.length && !body.trim() && !files.length;
    const duplicateError = stopped.some(card => (card.error?.message || card.stage) === body);
    return <>
        {active.map(card => <ProgressLine key={card.cardId}>
            {card.stage || pending[card.type]}<Elapsed start={card.startedAt} />
        </ProgressLine>)}
        {waiting && <ProgressLine>{progress || (taskCards?.length ? '正在整理结果…' : '正在思考…')}</ProgressLine>}
        {stopped.map(card => card.status === 'FAILED'
            ? <span key={card.cardId} role="alert" className="media-warning">{card.error?.message || card.stage || '生成失败'}</span>
            : <span key={card.cardId} role="status" className="media-progress">{card.stage || (card.status === 'CANCELLED' ? '已取消' : '已停止等待')}</span>)}
        {!duplicateError && !!body && children(body)}
        {!!files.length && <MediaResult files={files} />}
        {documents.map(file => <StoredFileCard key={file.artifactId} file={file} />)}
        {streaming && generatingFile && <FileGenerating />}
    </>;
}
