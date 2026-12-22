import { useState } from 'react';
import { Button, Dropdown } from 'antd';
import { MoreOutlined, ReloadOutlined } from '@ant-design/icons';
import { normalizeArtifactFile } from '@agentstart/sdk/artifacts';
import { useCreationConversation } from '@agentstart/sdk/conversation-execution';
import { downloadText } from '@agentstart/sdk/download';
import type { ConversationResultProps } from '@agentstart/sdk/conversations';
import { openArtifact } from '@agentstart/client/artifacts';
import { MediaResult } from '@agentstart/ui/ArtifactMedia';
import { portraitSource } from './materials';
import { actors } from './catalog';
import { timedCaptions, exportSrt, restoreProject } from './model';
import './conversation-result.css';

export function Result(props: ConversationResultProps) {
    if (props.data.discussion || props.task) return null;
    return <VideoResult {...props} />;
}

function VideoResult({ data, onEdit, onReuse, disabled }: ConversationResultProps) {
    const submit = useCreationConversation('digital-human', 'digital-human');
    const project = restoreProject(data.project);
    const video = normalizeArtifactFile(Array.isArray(data.files) ? data.files[0] : undefined);
    const original = normalizeArtifactFile(data.original);
    const [time, setTime] = useState(0);
    const [length, setLength] = useState(0);
    const [problem, setProblem] = useState('');
    const { subtitle, headline } = project;
    const edited = !!data.detail && (data.detail as { action?: string }).action !== 'GENERATE';
    const preview = !edited && (!data.captionMode || data.captionMode === 'fallback') && (subtitle.enabled || !!headline);
    const caption = preview && subtitle.enabled ? timedCaptions(project, length).find(line => line.start <= time && time < line.end) : undefined;
    const overlay = preview && <>
        {headline && <strong className="dh-video-title">{headline}</strong>}
        {caption && <span className="dh-video-caption" style={{ color: subtitle.color, background: subtitle.background,
            bottom: 'max(60px, ' + subtitle.bottom + '%)', fontSize: subtitle.fontSize / 7.2 + 'cqw',
            textShadow: subtitle.stroke ? '0 1px 3px #111, 1px 0 #111' : undefined }}>{caption.text}</span>}
    </>;
    const retry = () => {
        try { submit(project.title, '仅重新合成标题和字幕', { ...data, captionOnly: true }); }
        catch (error) { setProblem(error instanceof Error ? error.message : '暂时无法合成，请稍后重试。'); }
    };
    const more = [
        ...(original?.kind === 'video' ? [{ key: 'original', label: '下载原片',
            onClick: () => void openArtifact(portraitSource(original.artifactId), true).catch(() => setProblem('原片下载失败。')) }] : []),
        ...(!edited && project.script ? [{ key: 'subtitle', label: '下载字幕（SRT）',
            onClick: () => downloadText(project.title + '.srt', exportSrt(project, length)) }] : []),
        { key: 'project', label: '下载创作方案', onClick: () => downloadText(project.title + '.json', JSON.stringify(project, null, 2), 'application/json') },
    ];
    const actions = <>
        {video && preview && <Button size="small" type="text" icon={<ReloadOutlined />} disabled={disabled} onClick={retry}>
            {data.captionMode === 'fallback' ? '重试合成' : '合成字幕'}
        </Button>}
        <Dropdown trigger={['click']} menu={{ items: more }}>
            <Button type="text" size="small" aria-label="更多操作" icon={<MoreOutlined />} />
        </Dropdown>
    </>;
    if (video?.kind !== 'video') {
        const actor = actors.find(item => item.id === project.actorId);
        return <>
            {actor && <img className="dh-plan-preview" src={actor.image} alt={actor.name} />}
            <span className="media-progress">方案预览</span>
            <span className="media-actions"><Button type="text" disabled={disabled} onClick={onEdit}>编辑</Button>
                <Button type="text" disabled={disabled} onClick={onReuse}>沿用参数</Button>{actions}</span>
        </>;
    }
    return <>
        <MediaResult files={[{ kind: 'video', url: portraitSource(video.artifactId), alt: project.title }]}
            downloadLabel={preview ? '下载原片' : '下载视频'} onTime={preview ? setTime : undefined} onDuration={setLength}
            onEdit={onEdit} onReuse={onReuse} disabled={disabled} actions={actions} overlay={overlay} />
        {preview && <span className="media-progress">文字仅供预览，原片不含文字。</span>}
        {problem && <span className="media-warning" role="alert">{problem}</span>}
    </>;
}
