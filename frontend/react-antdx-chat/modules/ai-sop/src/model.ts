export type Box = { x: number; y: number; w: number; h: number };
export interface Frame {
    time: number;
    shot?: number;
    src?: string;
    ratio?: number;
}
export interface Step {
    start: number;
    name: string;
    target: string;
    rule: string;
    limit: number;
    frame: Frame;
    box?: Box;
}
export interface Project {
    name: string;
    duration: number;
    file?: File;
    steps: Step[];
}

export const example: Project = {
    name: '工控盒装配作业',
    duration: 48,
    steps: [
        {
            start: 0,
            name: '底壳定位',
            target: '铝合金底壳',
            rule: '底壳落入治具，接口朝向操作员。',
            limit: 12,
            frame: { shot: 0, time: 4 },
            box: { x: 0.26, y: 0.19, w: 0.5, h: 0.63 },
        },
        {
            start: 8,
            name: '放置主板',
            target: '主板',
            rule: '主板平放，四角安装孔与底壳对齐。',
            limit: 18,
            frame: { shot: 1, time: 14 },
            box: { x: 0.34, y: 0.25, w: 0.36, h: 0.42 },
        },
        {
            start: 20,
            name: '锁付螺丝',
            target: '电批',
            rule: '电批依次接触四个固定点，扭矩另行核验。',
            limit: 26,
            frame: { shot: 2, time: 29 },
            box: { x: 0.31, y: 0, w: 0.13, h: 0.45 },
        },
        {
            start: 38,
            name: '合上盖板',
            target: '盖板',
            rule: '盖板覆盖底壳，四边贴合无翘起。',
            limit: 15,
            frame: { shot: 3, time: 43 },
            box: { x: 0.26, y: 0.18, w: 0.5, h: 0.55 },
        },
    ],
};

export const endAt = (p: Project, i: number) => p.steps[i + 1]?.start ?? p.duration;
export const atTime = (p: Project, t: number) =>
    p.steps.reduce((found, s, i) => (s.start <= t ? i : found), 0);
export const clock = (t: number) =>
    [Math.floor(t / 60), Math.floor(t % 60)].map((n) => String(n).padStart(2, '0')).join(':');
export const precise = (t: number) => {
    const tenths = Math.floor(t * 10 + 1e-6);
    return clock(tenths / 10) + '.' + (tenths % 10);
};
export function frameSize(frame: Frame) {
    const k = (frame.ratio ?? 16 / 9) / (16 / 9);
    return { width: Math.min(k, 1) * 100 + '%', height: Math.min(1 / k, 1) * 100 + '%' };
}
export const ready = (p: Project) => p.steps.every((s) => s.target.trim() && s.rule.trim() && s.name.trim());
export const classes = (p: Project) => [...new Set(p.steps.map((step) => step.target).filter(Boolean))];

// Select separated peaks in visual change. Silence/static scenes remain a single step.
export function boundaries(samples: { time: number; change: number }[], duration: number) {
    const spacing = Math.max(0.5, duration / 14);
    const cuts = [0];
    const mean = samples.reduce((n, s) => n + s.change, 0) / Math.max(1, samples.length);
    for (const { time, change } of [...samples].sort((a, b) => b.change - a.change)) {
        if (cuts.length >= 8 || change < Math.max(12, mean * 1.35)) break;
        if (duration - time >= spacing && cuts.every((start) => Math.abs(start - time) >= spacing))
            cuts.push(time);
    }
    return cuts.sort((a, b) => a - b);
}

export function split(p: Project, index: number, time: number, leftFrame: Frame, rightFrame: Frame): Project {
    const step = p.steps[index];
    if (time - step.start < 0.25 || endAt(p, index) - time < 0.25) return p;
    const draft = {
        name: '新增步骤',
        rule: '',
        target: '',
        limit: Math.ceil((endAt(p, index) - time) * 1.5),
        start: time,
        frame: rightFrame,
    };
    const left = step.frame.time < time ? step : { ...step, frame: leftFrame, box: undefined };
    return { ...p, steps: [...p.steps.slice(0, index), left, draft, ...p.steps.slice(index + 1)] };
}

export function yoloLabel(box: Box, id: number) {
    return [id, ...[box.x + box.w / 2, box.y + box.h / 2, box.w, box.h].map((v) => v.toFixed(6))].join(' ');
}
export function manifest(p: Project) {
    return {
        name: p.name,
        duration: p.duration,
        source: p.file?.name ?? '示例关键帧',
        classes: classes(p),
        steps: p.steps.map(({ frame, ...s }, i) => ({ ...s, end: endAt(p, i), keyframe: frame.time })),
    };
}

export type Scenario = 'normal' | 'miss' | 'order' | 'late';
export function simulate(p: Project, scenario: Scenario) {
    const events = p.steps.map((s, i) => ({ index: i, seconds: Math.ceil(endAt(p, i) - s.start) }));
    if (scenario === 'miss') events.pop();
    if (scenario === 'order' && events.length > 1) [events[0], events[1]] = [events[1], events[0]];
    if (scenario === 'late') events[0].seconds = p.steps[0].limit + 2;
    return events;
}
export function inspect(p: Project, events: ReturnType<typeof simulate>) {
    return p.steps.map((step, i) => {
        const pos = events.findIndex((event) => event.index === i);
        if (pos < 0) return '漏步';
        if (pos !== i) return '错序';
        return events[pos].seconds > step.limit ? '超时' : '通过';
    });
}
