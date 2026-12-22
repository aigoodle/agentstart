import { ControlOutlined, RightOutlined } from '@ant-design/icons';
import { Sender } from '@ant-design/x';
import type { SenderProps } from '@ant-design/x';
import { Tooltip, type GetRef } from 'antd';
import { useId, useRef, useState, type ReactNode, type Ref } from 'react';
import './conversation.css';

type ConversationInputProps = Omit<SenderProps, 'footer' | 'suffix' | 'className'> & {
    allowEmpty?: boolean;
    blockSend?: boolean;
    collapsibleOptions?: boolean;
    toolbar?: ReactNode;
    context?: ReactNode;
    senderRef?: Ref<GetRef<typeof Sender>>;
};

function ParameterStrip({ children }: { children: ReactNode }) {
    const [expanded, setExpanded] = useState(false);
    const button = useRef<HTMLButtonElement>(null);
    const panel = useId();
    const label = expanded ? '收起参数' : '展开参数';
    return <div className="conversation-parameters" data-expanded={expanded} onKeyDown={event => {
        if (event.key !== 'Escape' || !expanded || event.defaultPrevented || !event.currentTarget.contains(event.target as Node)) return;
        event.stopPropagation();
        setExpanded(false);
        button.current?.focus();
    }}>
        <Tooltip title={label} trigger="hover" placement="topLeft">
            <button type="button" ref={button} className="parameter-toggle" aria-label={label}
                aria-expanded={expanded} aria-controls={panel} onClick={() => setExpanded(open => !open)}>
                <ControlOutlined rotate={90} /><RightOutlined />
            </button>
        </Tooltip>
        <div className="parameter-panel" role="group" aria-label="消息参数" id={panel} inert={!expanded}>
            <div className="conversation-input-options">{children}</div>
        </div>
    </div>;
}

/** One input surface; modules contribute only the controls inside its toolbar. */
export default function ConversationInput({ toolbar, context, senderRef, allowEmpty, blockSend, collapsibleOptions, ...props }: ConversationInputProps) {
    const sendDisabled = blockSend ? true : allowEmpty ? !!props.disabled
        : typeof props.value === 'string' ? props.disabled || !props.value.trim() : undefined;
    return <Sender {...props} ref={senderRef} suffix={false} submitType="enter" className="conversation-input"
        autoSize={props.autoSize ?? { minRows: 2, maxRows: 6 }}
        footer={(_, { components }) => <div className="conversation-input-footer">
            {context}
            <div className="conversation-input-toolbar">
                {collapsibleOptions ? <ParameterStrip>{toolbar}</ParameterStrip> : <div className="conversation-input-options">{toolbar}</div>}
                <div className="conversation-input-send">
                    {props.allowSpeech && <components.SpeechButton aria-label="语音输入" />}
                    {props.loading ? <components.LoadingButton aria-label="停止生成" />
                        : <components.SendButton aria-label="发送" disabled={sendDisabled} />}
                </div>
            </div>
        </div>} />;
}
