import { useId } from 'react';
import { Button, Form, Input, InputNumber, Select, Upload } from 'antd';
import { DeleteOutlined, PlusOutlined, PictureOutlined } from '@ant-design/icons';
import { readImage } from './image';
export function Field({
    label,
    value,
    onChange,
    multiline = false,
    hint,
    maxLength = 30000,
    required = false,
}: {
    label: string;
    value: string;
    onChange: (v: string) => void;
    multiline?: boolean;
    hint?: string;
    maxLength?: number;
    required?: boolean;
}) {
    const id = useId();
    return (
        <Form.Item className="sd-field" label={label} htmlFor={id} extra={hint} required={required}>
            {multiline ? (
                <Input.TextArea
                    id={id}
                    aria-label={label}
                    value={value}
                    maxLength={maxLength}
                    autoSize={{ minRows: 3, maxRows: 10 }}
                    onChange={(e) => onChange(e.target.value)}
                    placeholder={`填写${label}`}
                />
            ) : (
                <Input
                    id={id}
                    aria-label={label}
                    value={value}
                    maxLength={maxLength}
                    onChange={(e) => onChange(e.target.value)}
                    placeholder={`填写${label}`}
                />
            )}
        </Form.Item>
    );
}
export function SelectField({
    label,
    value,
    onChange,
    options,
}: {
    label: string;
    value: string;
    onChange: (v: string) => void;
    options: { label: string; value: string }[];
}) {
    const id = useId();
    return (
        <Form.Item className="sd-field" label={label} htmlFor={id}>
            <Select
                id={id}
                aria-label={label}
                value={value}
                onChange={onChange}
                options={options}
                popupMatchSelectWidth={false}
            />
        </Form.Item>
    );
}
export function NumberField({
    label,
    value,
    min,
    max,
    onChange,
}: {
    label: string;
    value: number;
    min: number;
    max: number;
    onChange: (v: number) => void;
}) {
    const id = useId();
    return (
        <Form.Item className="sd-field" label={label} htmlFor={id}>
            <InputNumber
                id={id}
                aria-label={label}
                value={value}
                min={min}
                max={max}
                precision={0}
                onChange={(v) => {
                    if (v !== null) onChange(Math.max(min, Math.min(max, v)));
                }}
            />
        </Form.Item>
    );
}
export function ReferenceImage({
    image,
    onChange,
    onError,
    label,
}: {
    image: string;
    onChange: (v: string) => void;
    onError: (s: string) => void;
    label: string;
}) {
    return (
        <Form.Item className="sd-reference" label={label} extra="PNG / JPEG / WebP，最大 2MB，仅保存在本机">
            <Upload.Dragger
                aria-label={label}
                accept="image/png,image/jpeg,image/webp"
                showUploadList={false}
                beforeUpload={async (file) => {
                    try {
                        onChange(await readImage(file));
                    } catch (error) {
                        onError((error as Error).message);
                    }
                    return false;
                }}
            >
                {image ? (
                    <img className="sd-reference-image" src={image} alt={label} />
                ) : (
                    <div className="sd-upload-empty">
                        <PictureOutlined />
                        <strong>拖入图片，建立视觉参考</strong>
                        <span>或点击选择本地图片</span>
                    </div>
                )}
            </Upload.Dragger>
            {image && (
                <div className="sd-reference-actions">
                    <Upload
                        accept="image/png,image/jpeg,image/webp"
                        showUploadList={false}
                        beforeUpload={async (file) => {
                            try {
                                onChange(await readImage(file));
                            } catch (error) {
                                onError((error as Error).message);
                            }
                            return false;
                        }}
                    >
                        <Button size="small" icon={<PlusOutlined />}>
                            替换参考图
                        </Button>
                    </Upload>
                    <Button size="small" type="text" danger icon={<DeleteOutlined />} onClick={() => onChange('')}>
                        移除
                    </Button>
                </div>
            )}
        </Form.Item>
    );
}
