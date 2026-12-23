import { frameSize } from './model';
import { useState, type PointerEvent } from 'react';
import type { Box, Frame } from './model';
import sheet from './assets/assembly.png';

export function FrameView({ frame }: { frame: Frame }) {
    if (frame.src) return <img className="sop-photo" src={frame.src} alt="作业关键帧" draggable={false} />;
    const n = frame.shot ?? 0;
    return (
        <span
            className="sop-shot"
            role="img"
            aria-label="工控盒装配示例"
            style={{
                backgroundImage: 'url(' + sheet + ')',
                backgroundPosition: (n % 2 ? 'right' : 'left') + ' ' + (n > 1 ? 'bottom' : 'top'),
            }}
        />
    );
}

export function Mark({ box, target }: { box: Box; target: string }) {
    return (
        <span
            className="sop-box"
            style={{
                top: box.y * 100 + '%',
                left: box.x * 100 + '%',
                width: box.w * 100 + '%',
                height: box.h * 100 + '%',
            }}
        >
            <span style={box.y < 0.15 ? { top: 0 } : { bottom: '100%' }}>{target}</span>
        </span>
    );
}

const position = (e: PointerEvent<HTMLDivElement>) => {
    const rect = e.currentTarget.getBoundingClientRect();
    const clamp = (v: number) => Math.min(1, Math.max(0, v));
    return [clamp((e.clientX - rect.left) / rect.width), clamp((e.clientY - rect.top) / rect.height)];
};
export function Annotator({
    frame,
    box,
    target,
    change,
}: {
    frame: Frame;
    box?: Box;
    target: string;
    change: (box: Box) => void;
}) {
    const [start, setStart] = useState<number[]>();
    const [draft, setDraft] = useState<Box>();
    const shown = draft ?? box;
    function draw(e: PointerEvent<HTMLDivElement>) {
        const [x, y] = position(e);
        const [a, b] = start!;
        return { x: Math.min(x, a), y: Math.min(y, b), w: Math.abs(x - a), h: Math.abs(y - b) };
    }
    function cancel() {
        setStart(undefined);
        setDraft(undefined);
    }
    return (
        <div
            className="sop-frame sop-draw"
            style={frameSize(frame)}
            onPointerDown={(e) => {
                if (e.button !== 0 || !e.isPrimary) return;
                e.currentTarget.setPointerCapture(e.pointerId);
                setStart(position(e));
            }}
            onPointerMove={(e) => {
                if (start && e.isPrimary) setDraft(draw(e));
            }}
            onPointerCancel={cancel}
            onPointerUp={(e) => {
                if (!start || !e.isPrimary) return;
                const next = draw(e);
                if (next.w > 0.01 && next.h > 0.01) change(next);
                cancel();
            }}
        >
            <FrameView frame={frame} />
            {shown && <Mark box={shown} target={target || '目标'} />}
        </div>
    );
}
