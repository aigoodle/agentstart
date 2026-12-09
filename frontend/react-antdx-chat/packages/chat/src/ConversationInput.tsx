import { Sender } from '@ant-design/x';
import type { SenderProps } from '@ant-design/x';
import type { GetRef } from 'antd';
import type { ReactNode, Ref } from 'react';
import './conversation.css';
/** One input surface; modules contribute only the controls inside its toolbar. */
export default function ConversationInput({ toolbar, context, senderRef, allowEmpty, ...props }: Omit<SenderProps, 'footer' | 'suffix' | 'className'> & { allowEmpty?: boolean; toolbar?: ReactNode; context?: ReactNode; senderRef?: Ref<GetRef<typeof Sender>> }) {
    return <Sender {...props} ref={senderRef} suffix={false} submitType="enter" className="conversation-input" autoSize={props.autoSize ?? { minRows: 2, maxRows: 6 }} footer={(actions, { components }) => <div className="conversation-input-footer">{context}<div className="conversation-input-toolbar"><div className="conversation-input-options">{toolbar}</div><div className="conversation-input-send">{allowEmpty && !props.loading ? <components.SendButton aria-label="发送" disabled={!!props.disabled} /> : actions}</div></div></div>} />;
}
