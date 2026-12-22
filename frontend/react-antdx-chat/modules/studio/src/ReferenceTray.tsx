import { useRef } from 'react';
import { CloseOutlined, DownOutlined, PictureOutlined, PlusOutlined } from '@ant-design/icons';
import { Dropdown, Tooltip } from 'antd';
import { ArtifactImage } from '@agentstart/ui/ArtifactMedia';
import { maxReferences, referenceRoles } from './model';
import { frameTypes } from './reference-upload';
import type { ImageReference } from './editor';
import { useLocalMedia } from './useLocalMedia';

function Thumbnail({ image }: { image: ImageReference }) {
    const local = useLocalMedia(image.file);
    return image.file ? <img ref={local} alt="" /> : <ArtifactImage preview={false} src={image.url} alt="" />;
}

interface Props {
    images: ImageReference[];
    active: number;
    video: boolean;
    disabled: boolean;
    replaceSample: boolean;
    onAdd: (files: File[], replaceAt?: number) => void;
    onUpdate: (images: ImageReference[], index: number) => void;
    onPreview: (index: number) => void;
    onRestore?: () => void;
}

export default function ReferenceTray({ images, active, video, disabled, replaceSample, onAdd, onUpdate, onPreview, onRestore }: Props) {
    const input = useRef<HTMLInputElement>(null);
    const replaceAt = useRef<number | undefined>(undefined);
    const singleFrame = video && images.length === 1;
    function choose(index?: number) {
        if (!input.current) return;
        replaceAt.current = index;
        input.current.multiple = index === undefined;
        input.current.click();
    }
    return <div className="studio-tray" role="group" aria-label="参考图片">
        <input ref={input} type="file" hidden accept={frameTypes.join(',')} multiple disabled={disabled} onChange={event => {
            const files = Array.from(event.target.files ?? []);
            event.target.value = '';
            if (files.length) onAdd(files, replaceAt.current);
            replaceAt.current = undefined;
            event.target.multiple = true;
        }} />
        {!images.length ? <>
            <button className="studio-add" type="button" onClick={() => choose()} aria-label="上传参考图片">
                <PictureOutlined aria-hidden />
                <strong>添加参考图</strong>
                <span>最多 {maxReferences} 张，可拖入或粘贴</span>
            </button>
            {onRestore && <button type="button" className="studio-restore" onClick={onRestore}>使用内置素材</button>}
        </> : <>
            {images.map((image, index) => <div key={index} className="studio-source-item">
                <button type="button" aria-label={`查看图${index + 1}：${image.name}`} title={image.name} aria-pressed={active === index}
                    onClick={() => onPreview(index)} className="studio-source-image">
                    <Thumbnail image={image} />
                    {!singleFrame && <span className="studio-order">{index + 1}</span>}
                </button>
                <button type="button" className="studio-remove" aria-label={images.length === 1 ? '移除参考素材' : `移除图${index + 1}`}
                    onClick={() => onUpdate(images.filter((_, i) => i !== index), Math.max(0, index - 1))}>
                    <CloseOutlined />
                </button>
                {singleFrame ? <span className="studio-role">首帧</span> :
                    <Dropdown trigger={['click']} disabled={disabled} menu={{
                        selectable: true, selectedKeys: [image.role],
                        items: [...referenceRoles.map(key => ({ key, label: key })), { type: 'divider' }, { key: 'replace', label: '替换图片' }],
                        onClick: ({ key }) => {
                            if (key === 'replace') choose(index);
                            else onUpdate(images.map((item, i) => i === index
                                ? { ...item, role: referenceRoles.find(role => role === key) ?? item.role } : item), index);
                        },
                    }}>
                        <button type="button" className="studio-role" aria-label={`图${index + 1}用途：${image.role}`}>
                            {image.role}<DownOutlined />
                        </button>
                    </Dropdown>}
            </div>)}
            {images.length < maxReferences && <Tooltip title={replaceSample ? '用上传的图片替换内置首帧' : '添加参考图，可选择多张'}>
                <button type="button" className="studio-add-more" onClick={() => choose()} aria-label={replaceSample ? '更换参考图片' : '添加参考图片'}>
                    <PlusOutlined />{replaceSample ? '更换' : '添加'}
                </button>
            </Tooltip>}
        </>}
    </div>;
}
