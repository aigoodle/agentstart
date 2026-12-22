import { useEffect, useRef, useState } from 'react';
import { CheckOutlined, LoadingOutlined, PauseOutlined, PlayCircleOutlined, SearchOutlined } from '@ant-design/icons';
import { Input, Modal, Segmented } from 'antd';
import { aiStyles, filterSpeakers, speakerGroups, speakerName, speakers } from './model';
import type { useVideoModels } from './useVideoModels';
import './speakers.css';

interface PickerProps {
    value: string;
    video: ReturnType<typeof useVideoModels>;
    originalId?: string;
    onModel: (id: string) => void;
    group: string | null;
    onSelect: (id: string) => void;
    onClose: () => void;
}

function SpeakerList({ value, group: initialGroup, onSelect, video, onModel, originalId }: Omit<PickerProps, 'onClose'>) {
    const [group, setGroup] = useState(initialGroup ?? '');
    const [gender, setGender] = useState('');
    const [query, setQuery] = useState('');
    const [preview, setPreview] = useState<{ id: string; loading: boolean } | null>(null);
    const [error, setError] = useState('');
    const audio = useRef<HTMLAudioElement | null>(null);
    const results = filterSpeakers(query, group, gender).filter(item => !video.voices || video.voices.includes(item.id));

    useEffect(() => () => { audio.current?.pause(); audio.current = null; }, []);

    function stop() {
        audio.current?.pause();
        audio.current = null;
        setPreview(null);
        setError('');
    }

    function listen(voice: typeof speakers[number]) {
        stop();
        if (preview?.id === voice.id) return;
        const sample = video.model?.provider === 'local-avatar'
            ? new URL(`./assets/kokoro/${voice.id}.mp3`, import.meta.url).href
            : voice.sample;
        const player = new Audio(sample);
        audio.current = player;
        setPreview({ id: voice.id, loading: true });
        player.onplaying = () => {
            if (audio.current === player) setPreview({ id: voice.id, loading: false });
        };
        player.onended = () => { if (audio.current === player) stop(); };
        const failed = () => {
            if (audio.current !== player) return;
            stop();
            setError(`${voice.name}的样音暂时无法播放，请检查网络或稍后重试。`);
        };
        player.onerror = failed;
        void player.play().catch(failed);
    }

    return <div className="dh-voices" onPaste={event => event.stopPropagation()}
        onKeyDown={event => { if (event.key === 'Enter') event.stopPropagation(); }}>
        <div className="dh-model-select">
            <label>视频模型
                <select aria-label="视频模型" value={video.id} disabled={!video.switchable && !video.id}
                    onChange={event => { stop(); onModel(event.target.value); }}>
                    <option value="">跟随流程{!video.id && video.model ? ' · ' + video.model.name : ''}</option>
                    {video.id && !video.models.some(item => item.id === video.id) && <option disabled value={video.id}>原模型不可用</option>}
                    {video.switchable && video.models.map(item => <option key={item.id} value={item.id}>
                        {item.name} · {item.provider}
                    </option>)}
                </select>
            </label>
            {video.model && <span>单段 {video.limits.minSeconds}–{video.limits.maxSeconds} 秒</span>}
        </div>
        {video.issue && video.issue !== video.smartIssue && video.issue !== video.fixedIssue
            && <p className="dh-model-warning" role="status">{video.issue}</p>}
        {!video.issue && video.id !== (originalId || '') &&
            <button className="dh-use-model" type="button" onClick={() => onSelect(value)}>应用模型并保留当前配音</button>}
        <div className="dh-voice-modes" role="group" aria-label="AI 智能配音">
            <strong>AI 智能配音</strong>
            <span role="status">{video.smartIssue || (video.localOnly
                ? '本机使用 Kokoro 配音，视频模型根据音轨生成口型。'
                : '模型按台词调整语速、重音和停顿，成片请核对读音。')}</span>
            <div>{aiStyles.map(style => <button type="button" key={style.id} aria-label={style.name} aria-pressed={value === style.id}
                disabled={!!video.smartIssue} title={video.smartIssue || style.direction} onClick={() => onSelect(style.id)}>
                {value === style.id && <CheckOutlined />}{style.name}
            </button>)}</div>
        </div>
        <div className="dh-voice-fixed"><strong>指定音色</strong><span role="status">{video.fixedIssue || '固定声线 · 常速合成'}</span></div>
        {!video.fixedIssue && <>
        <div className="dh-voice-filters">
            <Input prefix={<SearchOutlined />} type="search" allowClear aria-label="搜索音色" value={query}
                placeholder="搜索名称、风格、场景或方言" onChange={event => { stop(); setQuery(event.target.value); }} />
            <Segmented aria-label="声线筛选" value={gender} onChange={next => { stop(); setGender(next); }}
                options={[{ label: '不限', value: '' }, '女声', '男声']} />
        </div>
        <div className="dh-voice-groups" role="group" aria-label="配音分类">
            {['', ...speakerGroups].map(category => <button type="button" key={category} aria-pressed={group === category}
                onClick={() => { stop(); setGroup(category); }}>{category || '全部'}</button>)}
        </div>
        <div className="dh-voice-list" key={JSON.stringify([group, gender, query])}>
            {results.map(voice => {
                const active = preview?.id === voice.id;
                const selected = value === voice.id;
                return <div className="dh-voice-row" data-selected={selected} key={voice.id}>
                    <button type="button" className="dh-voice-play" aria-label={`${active ? '停止试听' : '试听'}${voice.name}`}
                        aria-pressed={active} onClick={() => listen(voice)}>
                        {active ? preview.loading ? <LoadingOutlined /> : <PauseOutlined /> : <PlayCircleOutlined />}
                    </button>
                    <button type="button" className="dh-voice-choose" aria-label={`选用${voice.label}`} aria-pressed={selected}
                        onClick={() => onSelect(voice.id)}>
                        <strong>{voice.name}</strong><span>{voice.tone}{voice.gender}</span><span>{voice.scene}</span>
                        <b>{selected ? <><CheckOutlined /> 已选</> : '选用'}</b>
                    </button>
                </div>;
            })}
            {!results.length && <div className="dh-voice-empty">没有匹配的音色
                <button type="button" onClick={() => { setGroup(''); setGender(''); setQuery(''); }}>清除筛选</button>
            </div>}
        </div>
        <div className="dh-voice-note" role="status">
            {error || (video.model?.provider === 'local-avatar'
                ? `${results.length} 款本地音色 · 试听由 Kokoro 合成，音色名沿用原项目。`
                : `${results.length} 款音色 · 试听为百炼官方样音，不朗读你的文案。`)}
        </div>
        </>}
    </div>;
}

export default function SpeakerPicker({ value, group, onSelect, onClose, video, onModel, originalId }: PickerProps) {
    return <Modal title={`视频配音 · ${speakerName(value)}`} open={group !== null} onCancel={onClose}
        styles={{ container: { background: 'var(--ws-surface)' }, header: { background: 'transparent' } }}
        width={608} centered footer={null} destroyOnHidden>
        {group !== null && <SpeakerList value={value} group={group} video={video} onModel={onModel} originalId={originalId} onSelect={id => {
            if (id !== value || video.id !== (originalId || '')) onSelect(id);
            onClose();
        }} />}
    </Modal>;
}
