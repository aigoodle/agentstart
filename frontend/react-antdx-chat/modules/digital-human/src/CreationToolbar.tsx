import { useState } from 'react';
import { DownOutlined, SoundOutlined } from '@ant-design/icons';
import { Select } from 'antd';
import type { CreationSlotProps } from '@agentstart/sdk/creation';
import type { ConversationToolbarProps } from '@agentstart/sdk/conversations';
import { actors, templates } from './catalog';
import { defaultSpeaker, restoreProject, speakerName } from './model';
import SpeakerPicker from './SpeakerPicker';
import { useVideoModels } from './useVideoModels';

function DigitalHumanControls({ identity, label, options, ratio, speaker, videoModelId, disabled, onIdentityChange, onRatioChange, onSpeakerChange }: {
    videoModelId?: string;
    identity: string; label: string; options: Array<{ value: string; label: string }>; ratio: string; disabled: boolean;
    speaker: string; onSpeakerChange: (value: string, id: string) => void; onIdentityChange: (value: string) => void; onRatioChange: (value: string) => void;
}) {
    const [pending, setPending] = useState<string | null>(null);
    const video = useVideoModels('chat', pending ?? videoModelId ?? '', speaker, pending !== null);
    return <>
        <Select aria-label={label} disabled={disabled} value={identity} onChange={onIdentityChange} options={options} style={{ width: 138 }} />
        <Select aria-label="画面比例" disabled={disabled} value={ratio} onChange={onRatioChange} options={['9:16', '16:9', '1:1'].map(value => ({ value, label: value }))} style={{ width: 88 }} />
        <button type="button" className="dh-voice-trigger" disabled={disabled} aria-label="视频配音" title={video.issue || video.model?.name}
            aria-haspopup="dialog" onClick={() => setPending(videoModelId || '')}>
            <SoundOutlined />{speakerName(speaker)}{video.issue && pending === null ? ' · 检查配置' : videoModelId && video.model ? ' · ' + video.model.name : ''}<DownOutlined />
        </button>
        <SpeakerPicker value={speaker} video={video} onModel={setPending} originalId={videoModelId}
            group={pending !== null && !disabled ? '' : null} onClose={() => setPending(null)}
            onSelect={value => onSpeakerChange(value, video.id)} />
    </>;
}
export default function CreationToolbar({ values, setValue, onChange, disabled }: CreationSlotProps) {
    return <DigitalHumanControls identity={values.preset} label="人物模板" options={templates.map(template => ({ value: template.id, label: template.name }))}
        speaker={values.speaker ?? defaultSpeaker} videoModelId={values.videoModelId}
        onSpeakerChange={(speaker, videoModelId) => onChange({ ...values, speaker, videoModelId })}
        ratio={values.ratio} disabled={disabled} onIdentityChange={value => setValue('preset', value)} onRatioChange={value => setValue('ratio', value)} />;
}
export function ConversationToolbar({ values, onChange, disabled }: ConversationToolbarProps) {
    const project = restoreProject(values.project);
    const options = actors.map(actor => ({ value: actor.id, label: actor.name }));
    if (project.portraitId) options.push({ value: 'custom', label: project.portraitName || '我的人物' });
    return <DigitalHumanControls identity={project.actorId} label="数字人角色" options={options}
        speaker={project.speaker} videoModelId={project.videoModelId} onSpeakerChange={(speaker, id) => {
            const next = { ...project, speaker };
            if (id) next.videoModelId = id;
            else delete next.videoModelId;
            onChange({ ...values, project: next });
        }}
        ratio={project.ratio} disabled={disabled} onIdentityChange={actorId => onChange({ ...values, project: { ...project, actorId } })}
        onRatioChange={ratio => onChange({ ...values, project: { ...project, ratio } })} />;
}
