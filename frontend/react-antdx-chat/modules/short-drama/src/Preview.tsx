import { Button, Slider } from 'antd';
import { useEffect, useState } from 'react';
import type { DramaProject, Episode } from './model';
import { episodeDuration } from './model';
export default function Preview({ episode: e, project: p }: { episode: Episode; project: DramaProject }) {
    const [position, setPosition] = useState(0);
    const [playing, setPlaying] = useState(false);
    const total = episodeDuration(e);
    useEffect(() => {
        if (!playing) return;
        const timer = setInterval(
            () =>
                setPosition((v) => {
                    if (v + 0.1 >= total) clearInterval(timer);
                    return Math.min(total, v + 0.1);
                }),
            100,
        );
        return () => clearInterval(timer);
    }, [playing, total]);
    const shot =
        e.shots.find((_, i) => position < e.shots.slice(0, i + 1).reduce((sum, s) => sum + s.duration, 0)) ??
        e.shots.at(-1);
    return (
        <div className="sd-preview">
            <p>按镜头时长播放静态参考画面与对白，用于检查节奏。无视频渲染与音轨。</p>
            <div className="sd-preview-frame" style={{ aspectRatio: p.ratio.replace(':', '/') }}>
                {shot?.image ? (
                    <img src={shot.image} alt={shot.title} />
                ) : (
                    <div>
                        <span>{shot?.framing}</span>
                        <strong>{shot?.title}</strong>
                        <p>{shot?.action}</p>
                    </div>
                )}
                {shot?.dialogue && <span className="sd-preview-dialogue">{shot.dialogue}</span>}
            </div>
            <div className="sd-preview-controls">
                <Button
                    type="primary"
                    className="sd-primary"
                    disabled={!total}
                    onClick={() => {
                        if (position >= total) setPosition(0);
                        setPlaying(!playing || position >= total);
                    }}
                >
                    {playing && position < total ? '暂停' : '播放分镜'}
                </Button>
                <span>
                    {position.toFixed(1)} / {total} 秒
                </span>
            </div>
            <Slider
                aria-label="分镜预览进度"
                min={0}
                max={total || 1}
                step={0.1}
                value={position}
                onChange={setPosition}
            />
        </div>
    );
}
