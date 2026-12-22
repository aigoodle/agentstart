import { useEffect, useRef, useState } from 'react';
import type { PointerEvent as ReactPointerEvent } from 'react';
import { AimOutlined, MinusOutlined, PlusOutlined, DragOutlined } from '@ant-design/icons';
import MediaThumbnail from './MediaThumbnail';
import { hasMedia } from './production';
import { statusLabel } from './model';
import type { DramaProject, Episode, Shot } from './model';
interface Props {
    project: DramaProject;
    episode: Episode;
    selectedId: string;
    onSelect: (id: string) => void;
    onMove: (id: string, x: number, y: number) => void;
}
function fittedView(shots: Shot[], width: number, height: number) {
    if (!shots.length) return { x: 0, y: 0, zoom: 0.8 };
    const left = Math.min(...shots.map((s) => s.x)),
        top = Math.min(...shots.map((s) => s.y));
    const w = Math.max(...shots.map((s) => s.x)) - left + 268,
        h = Math.max(...shots.map((s) => s.y)) - top + 300;
    const zoom = Math.min(1, Math.max(0.25, Math.min((width - 64) / w, (height - 64) / h)));
    return { x: (width - w * zoom) / 2 - left * zoom, y: (height - h * zoom) / 2 - top * zoom, zoom };
}
export default function Canvas({ project, episode, selectedId, onSelect, onMove }: Props) {
    const [view, setView] = useState({ x: 0, y: 0, zoom: 0.8 });
    const [preview, setPreview] = useState<{ id: string; x: number; y: number } | null>(null);
    const drag = useRef<{ id: string; startX: number; startY: number; x: number; y: number; moved: boolean } | null>(
        null,
    );
    const container = useRef<HTMLDivElement>(null);
    const initialShots = useRef(episode.shots);
    useEffect(() => {
        const node = container.current;
        if (!node) return;
        let initialized = false;
        const observer = new ResizeObserver(() => {
            if (!initialized && node.clientWidth > 0) {
                initialized = true;
                setView(fittedView(initialShots.current, node.clientWidth, node.clientHeight));
            }
        });
        observer.observe(node);
        return () => observer.disconnect();
    }, []);
    const shots = episode.shots.map((s) => (preview?.id === s.id ? { ...s, ...preview } : s));
    const start = (e: ReactPointerEvent, shot?: Shot) => {
        if (e.button !== 0 || (e.target as HTMLElement).closest('.sd-canvas-tools')) return;
        if (!shot && (e.target as HTMLElement).closest('.sd-node')) return;
        e.preventDefault();
        e.currentTarget.setPointerCapture(e.pointerId);
        drag.current = {
            id: shot?.id ?? '',
            startX: e.clientX,
            startY: e.clientY,
            x: shot?.x ?? view.x,
            y: shot?.y ?? view.y,
            moved: false,
        };
        if (shot) onSelect(shot.id);
    };
    const move = (e: ReactPointerEvent) => {
        const d = drag.current;
        if (!d) return;
        const dx = e.clientX - d.startX,
            dy = e.clientY - d.startY;
        d.moved ||= Math.abs(dx) + Math.abs(dy) > 3;
        if (d.id)
            setPreview({
                id: d.id,
                x: Math.round(Math.max(0, Math.min(20000, d.x + dx / view.zoom))),
                y: Math.round(Math.max(0, Math.min(20000, d.y + dy / view.zoom))),
            });
        else setView((v) => ({ ...v, x: d.x + dx, y: d.y + dy }));
    };
    const end = () => {
        const d = drag.current;
        if (d?.id && preview && d.moved) onMove(d.id, preview.x, preview.y);
        drag.current = null;
        setPreview(null);
    };
    const fit = () => {
        if (container.current)
            setView(fittedView(shots, container.current.clientWidth, container.current.clientHeight));
    };
    const zoomBy = (delta: number) =>
        setView((v) => {
            const zoom = Math.max(0.25, Math.min(1.5, Math.round((v.zoom + delta) * 100) / 100));
            const cx = (container.current?.clientWidth ?? 800) / 2,
                cy = (container.current?.clientHeight ?? 500) / 2;
            return { zoom, x: cx - ((cx - v.x) * zoom) / v.zoom, y: cy - ((cy - v.y) * zoom) / v.zoom };
        });
    return (
        <div
            className="sd-canvas"
            ref={container}
            onPointerDown={(e) => start(e)}
            onPointerMove={move}
            onPointerUp={end}
            onPointerCancel={() => {
                drag.current = null;
                setPreview(null);
            }}
            aria-label="分镜画布"
        >
            <div className="sd-canvas-caption">
                <DragOutlined /> 拖动空白处平移 · 拖动镜头编排空间
            </div>
            <div
                className="sd-canvas-world"
                style={{ transform: `translate(${view.x}px, ${view.y}px) scale(${view.zoom})` }}
            >
                <svg className="sd-connections" aria-hidden="true">
                    <defs>
                        <marker
                            id="sd-arrow"
                            viewBox="0 0 10 10"
                            refX="9"
                            refY="5"
                            markerWidth="7"
                            markerHeight="7"
                            orient="auto-start-reverse"
                        >
                            <path d="M 0 0 L 10 5 L 0 10 z" fill="#8b9eb8" />
                        </marker>
                    </defs>
                    {shots.slice(1).map((s, i) => {
                        const a = shots[i],
                            x = a.x + 268,
                            y = a.y + 145,
                            endY = s.y + 145;
                        return (
                            <path
                                key={s.id}
                                d={`M ${x} ${y} C ${x + 40} ${y}, ${s.x - 40} ${endY}, ${s.x} ${endY}`}
                                stroke="#8b9eb8"
                                strokeWidth="2"
                                fill="none"
                                markerEnd="url(#sd-arrow)"
                            />
                        );
                    })}
                </svg>
                {shots.map((s, i) => (
                    <button
                        key={s.id}
                        className={`sd-node ${selectedId === s.id ? 'is-selected' : ''}`}
                        style={{ left: s.x, top: s.y }}
                        onPointerDown={(e) => {
                            e.stopPropagation();
                            start(e, s);
                        }}
                        onClick={() => onSelect(s.id)}
                        onKeyDown={(e) => {
                            const delta: Record<string, [number, number]> = {
                                ArrowLeft: [-10, 0],
                                ArrowRight: [10, 0],
                                ArrowUp: [0, -10],
                                ArrowDown: [0, 10],
                            };
                            if (delta[e.key]) {
                                e.preventDefault();
                                const [dx, dy] = delta[e.key];
                                onMove(
                                    s.id,
                                    Math.max(0, Math.min(20000, s.x + dx)),
                                    Math.max(0, Math.min(20000, s.y + dy)),
                                );
                            }
                        }}
                        aria-label={`镜头 ${i + 1} ${s.title}`}
                        aria-pressed={selectedId === s.id}
                    >
                        <div className="sd-node-header">
                            <span>镜头 {String(i + 1).padStart(2, '0')}</span>
                            <span className={`sd-status ${s.status}`}>{statusLabel[s.status]}</span>
                        </div>
                        <div className="sd-node-image">
                            {hasMedia(s) ? (
                                <MediaThumbnail shot={s} />
                            ) : (
                                <>
                                    <span className="sd-frame-corner" />
                                    <span>
                                        {s.framing}
                                        <small>{s.camera}</small>
                                    </span>
                                    <span className="sd-frame-corner" />
                                </>
                            )}
                            <b>{s.duration}s</b>
                        </div>
                        <div className="sd-node-body">
                            <strong>{s.title || '未命名镜头'}</strong>
                            <p>{s.action || '选择镜头，写下画面里发生的事'}</p>
                            <div className="sd-node-tags">
                                <span>{project.scenes.find((a) => a.id === s.sceneId)?.name || '未绑定场景'}</span>
                                <span>
                                    {s.characterIds
                                        .map((id) => project.characters.find((c) => c.id === id)?.name)
                                        .join('、') || '无出镜人物'}
                                </span>
                            </div>
                        </div>
                    </button>
                ))}
            </div>
            {!shots.length && (
                <div className="sd-canvas-empty">
                    <strong>第一帧，从这里开始</strong>
                    <p>添加一个镜头，为这集编排场景、人物和动作。</p>
                </div>
            )}
            <div className="sd-canvas-tools">
                <button onClick={() => zoomBy(-0.1)} aria-label="缩小画布">
                    <MinusOutlined />
                </button>
                <span>{Math.round(view.zoom * 100)}%</span>
                <button onClick={() => zoomBy(0.1)} aria-label="放大画布">
                    <PlusOutlined />
                </button>
                <i />
                <button onClick={fit}>
                    <AimOutlined />
                    适应全部
                </button>
            </div>
        </div>
    );
}
