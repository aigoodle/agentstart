import { useEffect, useRef, useState } from 'react';
import { InboxOutlined, DeleteOutlined } from '@ant-design/icons';
import { Button, Input, InputNumber, Modal, Progress, Popconfirm, Upload } from 'antd';
import { analyze } from './media';
import { precise, type Project, type Step } from './model';

export function ImportVideo({ load, close }: { load: (p: Project) => void; close: () => void }) {
    const [file, setFile] = useState<File>();
    const [name, setName] = useState('');
    const [progress, setProgress] = useState<number>();
    const [error, setError] = useState('');
    const task = useRef<AbortController | null>(null);
    useEffect(() => () => task.current?.abort(), []);
    async function start() {
        if (!file || !name.trim()) return;
        const controller = (task.current = new AbortController());
        setProgress(0);
        setError('');
        try {
            const p = await analyze(file, controller.signal, setProgress);
            if (!controller.signal.aborted) load({ ...p, name: name.trim() });
        } catch (e) {
            if (!controller.signal.aborted) {
                setProgress(undefined);
                setError(e instanceof Error ? e.message : '读取失败，请更换文件。');
            }
        }
    }
    return (
        <Modal
            open
            title="上传作业视频"
            okText="开始拆解"
            cancelText="取消"
            onCancel={() => {
                task.current?.abort();
                close();
            }}
            onOk={start}
            okButtonProps={{ disabled: !file || !name.trim(), loading: progress !== undefined }}
        >
            <div className="sop-form">
                <Upload.Dragger
                    accept="video/*"
                    disabled={progress !== undefined}
                    multiple={false}
                    showUploadList={false}
                    beforeUpload={(f) => {
                        setFile(f);
                        setName(f.name.replace(/\.[^.]+$/, '').slice(0, 80));
                        setError('');
                        return false;
                    }}
                >
                    <InboxOutlined style={{ fontSize: 35, color: 'var(--wb-accent)' }} />
                    <p>{file?.name || '点击选择或拖入一段作业视频'}</p>
                    <small>推荐固定机位拍摄的 H.264 MP4 或 VP9 WebM</small>
                </Upload.Dragger>
                <label>
                    流程名称
                    <Input
                        maxLength={80}
                        value={name}
                        disabled={progress !== undefined}
                        onChange={(e) => setName(e.target.value)}
                    />
                </label>
                <p>
                    视频仅在本页处理。系统按画面变化切分，需手动核对步骤名称与检测要求。导入成功将替换当前流程，离开应用前请导出。
                </p>
                {progress !== undefined && (
                    <div role="status">
                        正在分析画面并提取关键帧…
                        <Progress percent={progress} />
                    </div>
                )}
                {error && <div role="alert">{error}</div>}
            </div>
        </Modal>
    );
}

export function EditStep({
    step,
    end,
    save,
    remove,
    close,
}: {
    step: Step;
    end: number;
    save: (s: Step) => void;
    remove?: () => void;
    close: () => void;
}) {
    const [name, setName] = useState(step.name);
    const [target, setTarget] = useState(step.target);
    const [rule, setRule] = useState(step.rule);
    const [limit, setLimit] = useState<number | null>(step.limit);
    const valid = !!(name.trim() && target.trim() && rule.trim() && limit && limit >= 1);
    return (
        <Modal
            open
            title={'复核步骤 ' + precise(step.start) + ' – ' + precise(end)}
            onCancel={close}
            footer={
                <div className="sop-row">
                    {remove && (
                        <Popconfirm
                            title="删除此步骤？"
                            description="这段时间将并入相邻步骤，对应标注也会删除。"
                            onConfirm={remove}
                            okText="删除"
                            cancelText="取消"
                        >
                            <Button danger icon={<DeleteOutlined />}>
                                删除
                            </Button>
                        </Popconfirm>
                    )}
                    <Button style={{ marginLeft: 'auto' }} onClick={close}>
                        取消
                    </Button>
                    <Button
                        type="primary"
                        disabled={!valid}
                        onClick={() =>
                            save({
                                ...step,
                                name: name.trim(),
                                rule: rule.trim(),
                                target: target.trim(),
                                limit: limit!,
                                box: step.target === target.trim() ? step.box : undefined,
                            })
                        }
                    >
                        保存步骤
                    </Button>
                </div>
            }
        >
            <div className="sop-form">
                <label>
                    步骤名称
                    <Input maxLength={40} value={name} onChange={(e) => setName(e.target.value)} />
                </label>
                <label>
                    检测目标
                    <Input
                        maxLength={30}
                        value={target}
                        placeholder="填写画面中可见的物体，如主板"
                        onChange={(e) => setTarget(e.target.value)}
                    />
                </label>
                <label>
                    判定标准
                    <Input.TextArea
                        rows={3}
                        maxLength={200}
                        value={rule}
                        placeholder="描述如何确认该动作已完成"
                        onChange={(e) => setRule(e.target.value)}
                    />
                </label>
                <label>
                    超时阈值（秒）
                    <InputNumber
                        min={1}
                        precision={0}
                        value={limit}
                        onChange={(v) => setLimit(v)}
                        style={{ width: '100%' }}
                    />
                </label>
                <p>更换目标需重新框选。修改步骤后，需重新演示训练。</p>
            </div>
        </Modal>
    );
}
