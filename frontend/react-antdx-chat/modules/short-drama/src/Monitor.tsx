import { useEffect, useEffectEvent, useRef, useState } from 'react';
import { Button, Tooltip } from 'antd';
import {
    CaretRightFilled,
    PauseOutlined,
    StepBackwardOutlined,
    StepForwardOutlined,
    FullscreenOutlined,
    PlusOutlined,
    HolderOutlined,
    SoundOutlined,
    AudioMutedOutlined,
} from '@ant-design/icons';
import type { DramaProject, Episode, Shot } from './model';
import { episodeDuration } from './model';
import { clock } from './production';
import { useShotUrl } from './media';
import MediaThumbnail from './MediaThumbnail';

function Frame({
    shot,
    playing,
    offset,
    muted,
    subtitles,
    ratio,
}: {
    shot: Shot;
    playing: boolean;
    offset: number;
    muted: boolean;
    subtitles: boolean;
    ratio: DramaProject['ratio'];
}) {
    const { url, error } = useShotUrl(shot);
    const ref = useRef<HTMLVideoElement>(null);
    const [failed, setFailed] = useState('');
    const video = shot.media?.kind === 'video';
    useEffect(() => {
        const el = ref.current;
        if (!el || !url) return;
        if (playing) void el.play().catch(() => {});
        else el.pause();
    }, [playing, url]);
    useEffect(() => {
        const el = ref.current;
        if (!el || !Number.isFinite(el.duration)) return;
        const target = Math.min(el.duration, offset);
        if (Math.abs(el.currentTime - target) > (playing ? 0.25 : 0.03)) el.currentTime = target;
    }, [offset, playing, url]);
    const chars = Array.from(shot.dialogue.trim());
    const pages = Math.max(1, Math.ceil(chars.length / 28));
    const page = Math.min(pages - 1, Math.floor((offset / shot.duration) * pages));
    const caption = chars
        .slice(Math.floor((page * chars.length) / pages), Math.floor(((page + 1) * chars.length) / pages))
        .join('');
    const unavailable = error || (url && url === failed);
    const [w, h] = ratio.split(':').map(Number);
    return (
        <div className="sd-screen">
            {!video && url && !unavailable && <img className="sd-matte" src={url} alt="" />}
            <div className="sd-frame" style={{ aspectRatio: w / h, width: 'min(100%, ' + (100 * w) / h + 'cqh)' }}>
                {unavailable || !url ? (
                    <div className="sd-frame-placeholder">
                        <b>{unavailable ? '画面不可用，请重新选择' : shot.media ? '正在载入画面…' : '待添加画面'}</b>
                        <p>{shot.action || shot.title}</p>
                    </div>
                ) : video ? (
                    <video
                        src={url}
                        ref={ref}
                        playsInline
                        muted={muted}
                        preload="auto"
                        onError={() => setFailed(url)}
                        onLoadedMetadata={(event) => {
                            const el = event.currentTarget;
                            el.currentTime = Math.min(offset, el.duration || 0);
                        }}
                    />
                ) : (
                    <img src={url} alt={shot.title} onError={() => setFailed(url)} />
                )}
                {subtitles && caption && <span className="sd-burn">{caption}</span>}
            </div>
            <span className="sd-screen-tag">{shot.sample && !shot.media ? '示例画面' : '分镜预览'}</span>
            <span className="sd-screen-tag sd-screen-ratio">{ratio}</span>
        </div>
    );
}

interface Props {
    episode: Episode;
    ratio: DramaProject['ratio'];
    selected: Shot;
    select: (id: string) => void;
    subtitles: boolean;
    muted: boolean;
    paused?: boolean;
    toggleMute?: () => void;
    add?: () => void;
    move?: (from: number, to: number) => void;
}

export default function Monitor({
    episode,
    ratio,
    selected,
    select,
    muted,
    subtitles,
    toggleMute,
    add,
    move,
    paused,
}: Props) {
    const { shots } = episode;
    const index = shots.indexOf(selected);
    const total = episodeDuration(episode);
    const [cursor, setCursor] = useState({ id: selected.id, time: 0 });
    const offset = cursor.id === selected.id ? Math.min(selected.duration, cursor.time) : 0;
    const [requested, setPlaying] = useState(false);
    const playing = requested && !paused;
    const [drag, setDrag] = useState(-1);
    const viewer = useRef<HTMLDivElement>(null);
    const strip = useRef<HTMLDivElement>(null);
    const start = shots.slice(0, index).reduce((sum, s) => sum + s.duration, 0);
    const position = start + offset;
    const seek = (time: number) => {
        let local = time;
        const shot = shots.find((s, i) => {
            if (local < s.duration || i === shots.length - 1) return true;
            local -= s.duration;
            return false;
        })!;
        if (shot.id !== selected.id) select(shot.id);
        setCursor({ id: shot.id, time: local });
    };
    const advance = useEffectEvent((delta: number) => {
        seek(Math.min(total, position + delta));
        if (position + delta >= total) setPlaying(false);
    });
    useEffect(() => {
        if (!playing) return;
        let previous = performance.now();
        const timer = window.setInterval(() => {
            const now = performance.now();
            advance((now - previous) / 1000);
            previous = now;
        }, 80);
        return () => clearInterval(timer);
    }, [playing]);
    useEffect(() => {
        const row = strip.current;
        const target = row?.children[index] as HTMLElement | undefined;
        if (
            row &&
            target &&
            (target.offsetLeft < row.scrollLeft ||
                target.offsetLeft + target.offsetWidth > row.scrollLeft + row.clientWidth)
        )
            row.scrollLeft = target.offsetLeft;
    }, [index]);
    const jump = (shot: Shot) => {
        setPlaying(false);
        setCursor({ id: shot.id, time: 0 });
        select(shot.id);
    };
    const playingLabel = playing ? '暂停' : '播放分镜';
    return (
        <section className="sd-monitor" aria-label="分镜监看">
            <div ref={viewer} className="sd-viewer">
                <Frame
                    key={selected.id}
                    shot={selected}
                    playing={playing}
                    offset={offset}
                    muted={muted}
                    ratio={ratio}
                    subtitles={subtitles}
                />
                <div className="sd-transport">
                    <button aria-label="上一镜" disabled={!index} onClick={() => jump(shots[index - 1])}>
                        <StepBackwardOutlined />
                    </button>
                    <button
                        aria-label={playingLabel}
                        title={playingLabel}
                        className="sd-play"
                        onClick={() => {
                            if (position >= total) seek(0);
                            setPlaying(!playing);
                        }}
                    >
                        {playing ? <PauseOutlined /> : <CaretRightFilled />}
                    </button>
                    <button
                        aria-label="下一镜"
                        disabled={index === shots.length - 1}
                        onClick={() => jump(shots[index + 1])}
                    >
                        <StepForwardOutlined />
                    </button>
                    <time>
                        {clock(position)} <span>/ {clock(total)}</span>
                    </time>
                    <input
                        aria-label="分镜预览进度"
                        type="range"
                        min={0}
                        max={total}
                        step={0.05}
                        style={{ backgroundSize: (position * 100) / total + '% 100%' }}
                        value={position}
                        onChange={(e) => seek(e.currentTarget.valueAsNumber)}
                    />
                    {toggleMute && (
                        <button
                            title={muted ? '开启原声' : '关闭原声'}
                            aria-label="视频原声"
                            aria-pressed={!muted}
                            onClick={toggleMute}
                        >
                            {muted ? <AudioMutedOutlined /> : <SoundOutlined />}
                        </button>
                    )}
                    {document.fullscreenEnabled && (
                        <button
                            title="切换全屏"
                            aria-label="切换全屏"
                            onClick={() =>
                                void (document.fullscreenElement
                                    ? document.exitFullscreen()
                                    : viewer.current?.requestFullscreen())
                            }
                        >
                            <FullscreenOutlined />
                        </button>
                    )}
                </div>
            </div>
            <div className="sd-sequence">
                <div className="sd-sequence-title">
                    <strong>镜头时间轴</strong>
                    <span>
                        {shots.length} 镜 · {total} 秒
                    </span>
                    {add && (
                        <Button type="text" icon={<PlusOutlined />} onClick={add}>
                            添加镜头
                        </Button>
                    )}
                </div>
                <div className="sd-strip" ref={strip} role="group" aria-label="按播放顺序排列的镜头">
                    {shots.map((shot, i) => (
                        <button
                            key={shot.id}
                            className="sd-take"
                            aria-pressed={index === i}
                            aria-label={'镜头 ' + (i + 1) + ' ' + shot.title}
                            draggable={!!move}
                            onDragStart={() => {
                                setPlaying(false);
                                setDrag(i);
                            }}
                            onDragEnd={() => setDrag(-1)}
                            onDragOver={(ev) => {
                                if (drag >= 0) ev.preventDefault();
                            }}
                            onDrop={(ev) => {
                                ev.preventDefault();
                                if (drag >= 0 && drag !== i) {
                                    move?.(drag, i);
                                    jump(shots[drag]);
                                }
                                setDrag(-1);
                            }}
                            onClick={() => jump(shot)}
                        >
                            <div className="sd-take-still">
                                <MediaThumbnail shot={shot} />
                                <span>{String(i + 1).padStart(2, '0')}</span>
                                <time>{shot.duration}s</time>
                                {index === i && <i style={{ width: (offset * 100) / shot.duration + '%' }} />}
                            </div>
                            <span>
                                {move && (
                                    <Tooltip title="拖动调整顺序">
                                        <HolderOutlined />
                                    </Tooltip>
                                )}
                                {shot.title || '未命名镜头'}
                            </span>
                        </button>
                    ))}
                </div>
            </div>
        </section>
    );
}
