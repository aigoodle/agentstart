import { frameSize } from './model';
import { useEffect, useRef, useState } from 'react';
import {
    CaretRightFilled,
    PauseOutlined,
    StepBackwardOutlined,
    StepForwardOutlined,
    ScissorOutlined,
    FullscreenOutlined,
    AimOutlined,
    ClockCircleOutlined,
} from '@ant-design/icons';
import { Button, Switch } from 'antd';
import { atTime, clock, endAt, example, precise, type Project } from './model';
import { FrameView, Mark } from './FrameView';

interface Props {
    project: Project;
    time: number;
    setTime: (t: number) => void;
    playing: boolean;
    setPlaying: (v: boolean) => void;
    onSplit: () => void;
    onCapture: () => void;
    busy: boolean;
}

export default function Player({
    project: p,
    time,
    setTime,
    playing,
    setPlaying,
    onSplit,
    onCapture,
    busy,
}: Props) {
    const [overlay, setOverlay] = useState(true);
    const media = useRef<HTMLVideoElement>(null);
    const player = useRef<HTMLDivElement>(null);
    const [speed, setSpeed] = useState(1);
    const [error, setError] = useState(false);
    const index = atTime(p, time);
    const step = p.steps[index];
    const seek = (t: number) => {
        setPlaying(false);
        setTime(t);
    };
    useEffect(() => {
        if (!p.file || !media.current) return;
        const el = media.current;
        const url = URL.createObjectURL(p.file);
        el.src = url;
        return () => {
            el.pause();
            el.removeAttribute('src');
            el.load();
            URL.revokeObjectURL(url);
        };
    }, [p.file]);
    useEffect(() => {
        const el = media.current;
        if (!el || playing) return;
        const sync = () => {
            el.currentTime = time;
        };
        if (el.readyState >= 1) sync();
        else el.addEventListener('loadedmetadata', sync);
        return () => el.removeEventListener('loadedmetadata', sync);
    }, [time, playing, p.file]);
    useEffect(() => {
        const el = media.current;
        if (el) {
            el.playbackRate = speed;
            if (!playing) {
                el.pause();
                return;
            }
            let active = true;
            el.play().catch(() => {
                if (active) {
                    setPlaying(false);
                    setError(true);
                }
            });
            return () => {
                active = false;
                el.pause();
            };
        }
    }, [playing, speed, setPlaying, p.file]);
    useEffect(() => {
        if (p.file || !playing) return;
        const id = setTimeout(() => {
            const next = Math.min(time + speed * 0.1, p.duration);
            setTime(next);
            if (next >= p.duration) setPlaying(false);
        }, 100);
        return () => clearTimeout(id);
    }, [playing, p.duration, time, speed, setPlaying, setTime, p.file]);
    function toggle() {
        if (!playing && time >= p.duration) {
            if (media.current) media.current.currentTime = 0;
            setTime(0);
        }
        if (playing && media.current) setTime(media.current.currentTime);
        setPlaying(!playing);
    }
    const shown = example.steps[atTime(example, time)].frame;
    return (
        <section className="sop-panel sop-player" ref={player}>
            <header className="sop-row">
                <h2>{p.file ? '作业视频' : '作业预览'}</h2>
                <label className="sop-inline">
                    <AimOutlined /> 标注框 <Switch size="small" checked={overlay} onChange={setOverlay} />
                </label>
            </header>
            <div className="sop-view">
                <div className="sop-frame" style={frameSize(step.frame)}>
                    {p.file ? (
                        <video
                            playsInline
                            muted
                            ref={media}
                            onTimeUpdate={(e) => {
                                if (!e.currentTarget.paused) setTime(e.currentTarget.currentTime);
                            }}
                            onEnded={() => {
                                setPlaying(false);
                                setTime(p.duration);
                            }}
                        />
                    ) : (
                        <FrameView frame={shown} />
                    )}
                    {overlay &&
                        step.box &&
                        (p.file
                            ? Math.abs(time - step.frame.time) < 0.08
                            : shown.shot === step.frame.shot) && <Mark box={step.box} target={step.target} />}
                </div>
                <span className="sop-camera">
                    <i />
                    {p.file ? '本地视频' : '示例关键帧'}
                </span>
                <span className="sop-caption">
                    {String(index + 1).padStart(2, '0')} {step.name}
                </span>
            </div>
            <div className="sop-transport">
                <button aria-label="上一步" disabled={!index} onClick={() => seek(p.steps[index - 1].start)}>
                    <StepBackwardOutlined />
                </button>
                <button aria-label={playing ? '暂停' : '播放'} onClick={toggle}>
                    {playing ? <PauseOutlined /> : <CaretRightFilled />}
                </button>
                <button
                    aria-label="下一步"
                    disabled={index === p.steps.length - 1}
                    onClick={() => seek(endAt(p, index))}
                >
                    <StepForwardOutlined />
                </button>
                <span>
                    {precise(time)} <em>/ {precise(p.duration)}</em>
                </span>
                <button
                    style={{ marginLeft: 'auto' }}
                    title="切换播放速度"
                    onClick={() => setSpeed(speed === 2 ? 0.5 : speed * 2)}
                >
                    {speed}×
                </button>
                {document.fullscreenEnabled && (
                    <button
                        title="切换全屏"
                        onClick={() =>
                            document.fullscreenElement
                                ? document.exitFullscreen()
                                : player.current?.requestFullscreen()
                        }
                    >
                        <FullscreenOutlined />
                    </button>
                )}
            </div>
            {error && <p role="alert">播放失败，请更换浏览器支持的视频格式。</p>}
            <div className="sop-track">
                <input
                    aria-label="播放位置"
                    type="range"
                    min={0}
                    max={p.duration}
                    step="any"
                    value={time}
                    onChange={(e) => seek(+e.target.value)}
                />
                <div className="sop-film">
                    {p.steps.map((s, i) => (
                        <span
                            key={s.start}
                            data-active={index === i}
                            style={{ width: ((endAt(p, i) - s.start) / p.duration) * 100 + '%' }}
                        >
                            <FrameView frame={s.frame} />
                        </span>
                    ))}
                </div>
                <i style={{ left: (time / p.duration) * 100 + '%' }} />
            </div>
            <div className="sop-ruler">
                {[0, 1, 2, 3, 4].map((n) => (
                    <span key={n}>{clock((n * p.duration) / 4)}</span>
                ))}
            </div>
            <div className="sop-row sop-cut">
                <span>
                    <ClockCircleOutlined /> 本步用时 {(endAt(p, index) - step.start).toFixed(1)} 秒
                </span>
                {p.file && (
                    <Button size="small" disabled={busy || time === p.duration} onClick={onCapture}>
                        设为关键帧
                    </Button>
                )}
                <Button
                    size="small"
                    icon={<ScissorOutlined />}
                    disabled={busy || time - step.start < 0.25 || endAt(p, index) - time < 0.25}
                    onClick={onSplit}
                >
                    拆分步骤
                </Button>
            </div>
        </section>
    );
}
