import { frameSize } from './model';
import { useState, useEffect } from 'react';
import { Button, Select, Input } from 'antd';
import { DesktopOutlined, PlayCircleOutlined, CheckCircleFilled, CloseCircleFilled } from '@ant-design/icons';
import { type Project, type Scenario, simulate, inspect } from './model';
import { FrameView, Mark } from './FrameView';

export default function Terminal({
    project: p,
    trained,
    train,
}: {
    project: Project;
    trained: boolean;
    train: () => void;
}) {
    const [scenario, setScenario] = useState<Scenario>('normal');
    const [station, setStation] = useState('装配工位 01');
    const [count, setCount] = useState<number | null>(null);
    const events = simulate(p, scenario);
    const results = inspect(p, events);
    const running = count !== null && count < events.length;
    const done = count === events.length;
    useEffect(() => {
        if (!running) return;
        const timer = setTimeout(() => setCount((n) => (n === null ? null : n + 1)), 1100);
        return () => clearTimeout(timer);
    }, [running, count]);
    const active = events[Math.max(0, (count ?? 0) - 1)]?.index ?? 0;
    const step = p.steps[active];
    const exceptions = results.filter((r) => r !== '通过').length;
    return (
        <div className="sop-grid">
            <section className="sop-panel sop-monitor">
                <header className="sop-row">
                    <h2>
                        <DesktopOutlined /> {station}
                    </h2>
                    <span>模拟终端</span>
                </header>
                <div className="sop-view">
                    <div className="sop-frame" style={frameSize(step.frame)}>
                        <FrameView frame={step.frame} />
                        {step.box && <Mark box={step.box} target={step.target} />}
                    </div>
                    <span className="sop-caption">
                        {running ? '检测中' : done ? '演练结束' : '待检测'} {step.name}
                    </span>
                </div>
                <div className="sop-fields">
                    <label>
                        终端名称
                        <Input
                            value={station}
                            onChange={(e) => {
                                setStation(e.target.value);
                                setCount(null);
                            }}
                            disabled={running}
                            maxLength={32}
                        />
                    </label>
                    <label>
                        演练场景
                        <Select
                            value={scenario}
                            disabled={running}
                            onChange={(v) => {
                                setScenario(v);
                                setCount(null);
                            }}
                            options={[
                                { value: 'normal', label: '按顺序作业' },
                                { value: 'miss', label: '遗漏最后一步' },
                                { value: 'order', label: '前两步错序', disabled: p.steps.length < 2 },
                                { value: 'late', label: '首步超时' },
                            ]}
                        />
                    </label>
                </div>
                <p className="sop-note">根据模拟事件检查顺序与时限。画面为参考帧，未连接摄像头或下发模型。</p>
            </section>
            <section className="sop-panel sop-stack">
                <header className="sop-row">
                    <h2>检测记录</h2>
                    <span>共 {p.steps.length} 步</span>
                </header>
                <div className="sop-list">
                    {p.steps.map((s, i) => {
                        const event = events.slice(0, count ?? 0).find((e) => e.index === i);
                        const status = event || done ? results[i] : '待检测';
                        return (
                            <div className="sop-event" key={s.start}>
                                <div className="sop-row">
                                    <b>
                                        {i + 1}. {s.name}
                                    </b>
                                    <span
                                        className={
                                            status === '通过'
                                                ? 'sop-pass'
                                                : status === '待检测'
                                                  ? ''
                                                  : 'sop-fail'
                                        }
                                    >
                                        {status === '通过' ? (
                                            <CheckCircleFilled />
                                        ) : status !== '待检测' ? (
                                            <CloseCircleFilled />
                                        ) : null}{' '}
                                        {status}
                                    </span>
                                </div>
                                <small>
                                    限时 {s.limit} 秒{' '}
                                    {event &&
                                        ' · 实际 ' +
                                            event.seconds +
                                            ' 秒 · 第 ' +
                                            (events.indexOf(event) + 1) +
                                            ' 个事件'}
                                </small>
                            </div>
                        );
                    })}
                </div>
                <footer>
                    <p role="status">
                        {!trained
                            ? '请先完成素材标注与模拟训练。'
                            : done
                              ? exceptions
                                  ? '发现 ' + exceptions + ' 步异常，请复核作业记录。'
                                  : '本轮全部步骤通过。'
                              : running
                                ? '正在回放检测事件…'
                                : '就绪，选择场景后开始演练。'}
                    </p>
                    {!trained ? (
                        <Button type="primary" block onClick={train}>
                            前往素材与训练
                        </Button>
                    ) : (
                        <Button
                            type="primary"
                            block
                            icon={<PlayCircleOutlined />}
                            disabled={!station.trim()}
                            onClick={() => setCount(running ? null : 0)}
                        >
                            {running ? '停止演练' : done ? '重新演练' : '开始检测演练'}
                        </Button>
                    )}
                </footer>
            </section>
        </div>
    );
}
