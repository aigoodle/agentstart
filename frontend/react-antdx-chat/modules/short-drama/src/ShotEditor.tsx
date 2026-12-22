import { Button, Checkbox, Form, Popconfirm } from 'antd';
import { CopyOutlined, ArrowUpOutlined, ArrowDownOutlined } from '@ant-design/icons';
import { Field, ReferenceImage, SelectField, NumberField } from './Fields';
import { editShot, moveItem, shotErrors, shotPrompt, uid } from './model';
import type { DramaProject, Episode, Shot, ShotStatus } from './model';
export default function ShotEditor({
    project: p,
    episode: e,
    shot: s,
    update,
    select,
    onError,
    onNotice,
}: {
    project: DramaProject;
    episode: Episode;
    shot?: Shot;
    update: (e: Episode) => void;
    select: (id: string) => void;
    onError: (s: string) => void;
    onNotice: (s: string) => void;
}) {
    if (!s)
        return (
            <aside className="sd-inspector">
                <div className="sd-empty">
                    <h3>选择一个镜头</h3>
                    <p>编辑动作、对白、场景与人物引用。</p>
                </div>
            </aside>
        );
    const patch = (patch: Partial<Shot>) =>
        update({ ...e, shots: e.shots.map((a) => (a.id === s.id ? editShot(a, patch) : a)) });
    const index = e.shots.findIndex((a) => a.id === s.id);
    const status = (value: string) => {
        const errors = shotErrors(p, s);
        if (value !== 'draft' && errors.length) {
            onError(errors.join('；'));
            return;
        }
        patch({ status: value as ShotStatus });
    };
    return (
        <aside className="sd-inspector" aria-label="镜头属性">
            <div className="sd-inspector-heading">
                <strong>镜头 {String(index + 1).padStart(2, '0')} 属性</strong>
                <div>
                    <Button
                        title="前移镜头"
                        aria-label="前移镜头"
                        disabled={index === 0}
                        onClick={() => update({ ...e, shots: moveItem(e.shots, index, -1) })}
                    >
                        <ArrowUpOutlined />
                    </Button>
                    <Button
                        title="后移镜头"
                        aria-label="后移镜头"
                        disabled={index === e.shots.length - 1}
                        onClick={() => update({ ...e, shots: moveItem(e.shots, index, 1) })}
                    >
                        <ArrowDownOutlined />
                    </Button>
                    <Button
                        aria-label="复制镜头"
                        title="复制镜头"
                        onClick={() => {
                            if (e.shots.length >= 200) {
                                onError('每集最多 200 个镜头');
                                return;
                            }
                            const clone = {
                                ...s,
                                id: uid(),
                                title: `${s.title} 副本`,
                                status: 'draft' as const,
                                x: Math.min(20000, s.x + 30),
                                y: Math.min(20000, s.y + 330),
                            };
                            const shots = [...e.shots];
                            shots.splice(index + 1, 0, clone);
                            update({ ...e, shots });
                            select(clone.id);
                        }}
                    >
                        <CopyOutlined />
                    </Button>
                </div>
            </div>
            <div className="sd-inspector-fields">
                <Field label="镜头名称" value={s.title} onChange={(title) => patch({ title })} maxLength={100} />
                <div className="sd-form-grid">
                    <NumberField
                        label="时长（秒）"
                        min={1}
                        max={600}
                        value={s.duration}
                        onChange={(duration) => patch({ duration })}
                    />
                    <SelectField
                        label="制作状态"
                        value={s.status}
                        onChange={status}
                        options={[
                            { value: 'draft', label: '草稿' },
                            { value: 'ready', label: '待制作' },
                            { value: 'approved', label: '已审定' },
                        ]}
                    />
                </div>
                <small className="sd-note">审定指分镜方案确认；内容修改后会回到草稿。</small>
                <SelectField
                    label="场景"
                    value={s.sceneId}
                    onChange={(sceneId) => patch({ sceneId })}
                    options={[
                        { value: '', label: '请选择场景' },
                        ...p.scenes.map((a) => ({ value: a.id, label: a.name })),
                    ]}
                />
                <Form.Item label="出镜人物" className="sd-cast">
                    {p.characters.length ? (
                        <Checkbox.Group
                            value={s.characterIds}
                            options={p.characters.map((c) => ({ label: c.name, value: c.id }))}
                            onChange={(characterIds) => patch({ characterIds: characterIds.map(String) })}
                        />
                    ) : (
                        <small>先在「人物与场景」中新增人物。</small>
                    )}
                </Form.Item>
                <div className="sd-form-grid">
                    <SelectField
                        label="景别"
                        value={s.framing}
                        onChange={(framing) => patch({ framing })}
                        options={[...new Set(['远景', '全景', '中景', '近景', '特写', s.framing])].map((value) => ({
                            value,
                            label: value,
                        }))}
                    />
                    <Field label="运镜" value={s.camera} onChange={(camera) => patch({ camera })} />
                </div>
                <Field label="画面动作" value={s.action} onChange={(action) => patch({ action })} multiline />
                <Field label="对白 / 旁白" value={s.dialogue} onChange={(dialogue) => patch({ dialogue })} multiline />
                <Field label="音效与音乐" value={s.sound} onChange={(sound) => patch({ sound })} />
                <ReferenceImage
                    label={s.media || s.sample ? '上传参考图以替换制片台画面' : '镜头参考图'}
                    image={s.image}
                    onChange={(image) => patch({ image, media: undefined, sample: undefined })}
                    onError={onError}
                />
                <details className="sd-prompt">
                    <summary>组装提示词</summary>
                    <p>引用当前人物、场景与风格，供生成工具使用。</p>
                    <pre>{shotPrompt(p, s)}</pre>
                    <Button
                        onClick={async () => {
                            try {
                                await navigator.clipboard.writeText(shotPrompt(p, s));
                                onNotice('镜头提示词已复制');
                            } catch {
                                onError('无法访问剪贴板，请选择文本手动复制');
                            }
                        }}
                    >
                        复制提示词
                    </Button>
                </details>
                <Popconfirm
                    title="删除这个镜头？"
                    description="可以通过撤销恢复。"
                    onConfirm={() => update({ ...e, shots: e.shots.filter((a) => a.id !== s.id) })}
                    okText="删除"
                    cancelText="取消"
                >
                    <Button className="sd-danger">删除镜头</Button>
                </Popconfirm>
            </div>
        </aside>
    );
}
